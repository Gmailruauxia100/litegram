package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import org.telegram.tgnet.ConnectionsManager;

import java.util.concurrent.CopyOnWriteArrayList;

/** Global traffic preference. Automatic mode uses network observations and confirmed probes. */
public final class TrafficPolicy {

    public enum Mode {
        FULL("Full"),
        ECO("Eco"),
        LITE("Lite"),
        TEXT("Text");

        public final String displayName;

        Mode(String displayName) {
            this.displayName = displayName;
        }
    }

    public interface Listener {
        void onTrafficModeChanged(Mode mode, boolean automatic);
    }

    private static final String PREF_AUTO = "litegram_traffic_auto";
    private static final String PREF_MANUAL = "litegram_traffic_manual";
    private static final long RECONNECT_LIMIT_MS = 8_000;
    private static final long PENDING_TEXT_GUARD_MS = 5_000;
    private static final long PENDING_TEXT_RETRY_INTERVAL_MS = 15_000;
    private static final int PING_TEXT_MS = 2_500;
    private static final long RECONNECT_RECOVERY_MS = 5_000;
    private static final long PROBE_TIMEOUT_RECOVERY_MS = 25_000;
    private static final long BANDWIDTH_VALID_MS = 6 * 60_000;
    private static final long PING_VALID_MS = 60_000;

    private static final TrafficPolicy INSTANCE = new TrafficPolicy();

    public static TrafficPolicy getInstance() {
        return INSTANCE;
    }

    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Signal bandwidth = new Signal(Mode.FULL, BANDWIDTH_VALID_MS);
    private final Signal ping = new Signal(Mode.FULL, PING_VALID_MS);
    private final TelegramSpeedProbe speedProbe = new TelegramSpeedProbe();

    private volatile Mode current = Mode.FULL;
    private final java.util.ArrayDeque<String> diagnostics = new java.util.ArrayDeque<>();

    public synchronized void logDiagnostic(String event) {
        if (diagnostics.size() >= 120) {
            diagnostics.removeFirst();
        }
        diagnostics.addLast(android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis()) + " " + event);
    }

    public synchronized String diagnosticReport() {
        return "Auto=" + auto + " mode=" + current + " bw=" + bandwidth.mode + " ping=" + ping.mode
                + " thresholds(kbps)=" + thresholdLiteKbps + "/" + thresholdEcoKbps + "/" + thresholdFullKbps
                + "\n" + android.text.TextUtils.join("\n", diagnostics);
    }

    private Mode manual = Mode.FULL;
    private boolean auto = true;
    private boolean initialized;
    private int thresholdFullKbps;
    private int thresholdEcoKbps;
    private int thresholdLiteKbps;
    private int generation = -1;
    private NetworkProfiler.Observation lastTransfer;
    private NetworkProfiler.Observation lastPing;
    private long connectingSince = -1;
    private long lastConnectionRetry = -RECONNECT_LIMIT_MS;
    private long reconnectGuardUntil;
    private long textGuardUntil;
    private String textReason = "";
    private int account = -1;
    private TelegramSpeedProbe.Result lastProbe;

    private TrafficPolicy() {
    }

    public synchronized void init() {
        if (initialized) {
            return;
        }
        SharedPreferences prefs = prefs();
        String savedMode = prefs.getString(PREF_MANUAL, null);
        if ("SEND_ONLY".equals(savedMode)) {
            manual = Mode.TEXT;
        } else {
            for (Mode mode : Mode.values()) {
                if (mode.name().equals(savedMode)) {
                    manual = mode;
                    break;
                }
            }
        }
        auto = savedMode == null && prefs.getBoolean(PREF_AUTO, true);
        thresholdLiteKbps = Math.max(1, prefs.getInt("litegram_traffic_th_lite", 250));
        thresholdEcoKbps = Math.max(thresholdLiteKbps, prefs.getInt("litegram_traffic_th_eco", 700));
        thresholdFullKbps = Math.max(thresholdEcoKbps, prefs.getInt("litegram_traffic_th_full", 2000));
        setCurrent(auto ? bandwidth.mode : manual);
        initialized = true;
        NetworkProfiler.getInstance().setListener(this::onNetworkSample);
        NetworkProfiler.getInstance().start();
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Context.MODE_PRIVATE);
    }

    private synchronized void onNetworkSample(NetworkProfiler profiler) {
        long now = SystemClock.elapsedRealtime();
        if (account >= 0 && account != UserConfig.selectedAccount) profiler.resetConnectionMeasurements();
        var observations = profiler.getObservations();
        if (generation != observations.generation() || account != UserConfig.selectedAccount) {
            account = UserConfig.selectedAccount;
            generation = observations.generation();
            Mode defaultBw = profiler.isMetered() ? Mode.ECO : Mode.FULL;
            logDiagnostic("route=" + generation + " network=" + profiler.getNetworkName()
                    + " metered=" + profiler.isMetered() + " default=" + defaultBw);
            bandwidth.resetTo(defaultBw);
            ping.resetTo(Mode.FULL);
            lastTransfer = null;
            lastPing = null;
            connectingSince = -1;
            reconnectGuardUntil = 0;
            textGuardUntil = 0;
        }
        bandwidth.expire(now);
        ping.expire(now);
        if (observations.transfer() != null && lastTransfer != observations.transfer()) {
            if (observations.previousTransfer() != null && lastTransfer != observations.previousTransfer()) {
                observeSpeed(observations.previousTransfer().value(), false, now);
            }
            lastTransfer = observations.transfer();
            observeSpeed(lastTransfer.value(), false, now);
        }
        if (observations.ping() != null && observations.ping() != lastPing) {
            lastPing = observations.ping();
            double pingMs = lastPing.value();
            logDiagnostic("ping=" + Math.round(pingMs) + " ms");
            if (pingMs >= PING_TEXT_MS) {
                // Require 2 consecutive severe pings before dropping to TEXT.
                ping.observe(Mode.TEXT, now);
                if (ping.mode == Mode.TEXT) {
                    guardText(now, "telegram-ping " + Math.round(pingMs) + "ms");
                }
            } else if (pingMs >= (ping.mode == Mode.LITE ? 1_100 : 1_400)) {
                ping.observe(Mode.LITE, now);
            } else if (pingMs >= (ping.mode == Mode.FULL ? 700 : 500)) {
                ping.observe(Mode.ECO, now);
            } else {
                // Fast ping (<500ms) immediately restores latency signal.
                ping.confirm(Mode.FULL, now);
            }
        }
        if (profiler.isConnected() && ConnectionsManager.isSelectedAccountConnecting()) {
            if (connectingSince < 0) {
                connectingSince = now;
            } else if (now - connectingSince >= RECONNECT_LIMIT_MS) {
                if (now - connectingSince >= 2 * RECONNECT_LIMIT_MS) guardText(now, "reconnecting");
                reconnectGuardUntil = now + RECONNECT_RECOVERY_MS;
                if (!ApplicationLoader.mainInterfacePaused && now - lastConnectionRetry >= PENDING_TEXT_RETRY_INTERVAL_MS
                        && ConnectionsManager.retryPendingTextConnection()) {
                    lastConnectionRetry = now;
                }
            }
        } else {
            connectingSince = -1;
        }
        if (account >= 0 && UserConfig.getInstance(account).isClientActivated()) {
            SendMessagesHelper helper = SendMessagesHelper.getInstance(account);
            if (helper.hasPendingTextMessages()) {
                long pendingMs = helper.oldestPendingTextAge(now);
                if (pendingMs >= PENDING_TEXT_GUARD_MS) {
                    guardText(now, "unconfirmed-text");
                }
                if (pendingMs >= RECONNECT_LIMIT_MS && !ApplicationLoader.mainInterfacePaused
                        && now - lastConnectionRetry >= PENDING_TEXT_RETRY_INTERVAL_MS
                        && ConnectionsManager.retryPendingTextConnection()) {
                    lastConnectionRetry = now;
                }
            }
        }
        speedProbe.update(profiler, auto);
        var result = speedProbe.getResult();
        if (result != lastProbe) {
            lastProbe = result;
            logDiagnostic("probe=" + result.status() + " kbps=" + result.kbps());
            if (result.status() == TelegramSpeedProbe.Status.READY) {
                observeSpeed(result.kbps(), true, now);
            } else if (result.status() == TelegramSpeedProbe.Status.TIMED_OUT) {
                guardText(now, "telegram-probe-timeout");
            }
        }
        if (auto) {
            setCurrent(automaticMode(now, profiler.isConnected()));
        }
    }

    private void observeSpeed(double kbps, boolean probe, long now) {
        Mode measured = bandwidthMode(kbps);
        logDiagnostic((probe ? "test=" : "transfer=") + Math.round(kbps) + " kbps -> " + measured);
        if (probe) {
            // A clean, successful probe is authoritative: clear stale guards & ping locks when speed is healthy.
            if (measured != Mode.TEXT) {
                textGuardUntil = 0;
                reconnectGuardUntil = 0;
                if (ping.mode == Mode.TEXT || (measured == Mode.FULL && ping.mode.ordinal() > Mode.ECO.ordinal())) {
                    ping.confirm(Mode.FULL, now);
                }
            }
            if (measured.ordinal() <= bandwidth.mode.ordinal()) {
                // Fast / equal probe immediately confirms upgrade.
                bandwidth.confirm(measured, now);
            } else if (measured == Mode.TEXT && bandwidth.mode.ordinal() < Mode.LITE.ordinal()) {
                // Never jump directly from FULL/ECO to TEXT on a single slow probe: step to LITE and confirm.
                bandwidth.confirm(Mode.LITE, now);
                bandwidth.candidate = Mode.TEXT;
                if (auto) {
                    speedProbe.scheduleConfirmation(now);
                }
            } else {
                // Require 2 consecutive slow probes to downgrade.
                bandwidth.observe(measured, now);
                if (auto && bandwidth.candidate != null) {
                    speedProbe.scheduleConfirmation(now);
                }
            }
            return;
        }
        // Passive file chunk measurements can be affected by Telegram DC throttling or concurrent downloads.
        // Allow fast transfers to upgrade, but slow passive chunks only schedule a clean probe instead of forcing TEXT.
        if (measured.ordinal() < bandwidth.mode.ordinal()) {
            bandwidth.observe(measured, now);
        } else if (measured.ordinal() > bandwidth.mode.ordinal()) {
            if (auto) {
                speedProbe.scheduleConfirmation(now);
            }
        }
    }

    private Mode bandwidthMode(double kbps) {
        if (kbps >= thresholdFullKbps) {
            return Mode.FULL;
        }
        if (kbps >= thresholdEcoKbps) {
            return Mode.ECO;
        }
        if (kbps >= thresholdLiteKbps) {
            return Mode.LITE;
        }
        return Mode.TEXT;
    }

    private void guardText(long now, String reason) {
        if (now >= textGuardUntil || !reason.equals(textReason)) logDiagnostic("text-guard=" + reason);
        textGuardUntil = now + PROBE_TIMEOUT_RECOVERY_MS;
        textReason = reason;
    }

    private Mode automaticMode(long now, boolean connected) {
        if (now < textGuardUntil) return Mode.TEXT;
        if (!connected) {
            return account >= 0 && UserConfig.getInstance(account).isClientActivated()
                    && SendMessagesHelper.getInstance(account).hasPendingTextMessages()
                    ? Mode.TEXT : Mode.ECO;
        }
        Mode connectionMode = now < reconnectGuardUntil && ping.mode.ordinal() < Mode.LITE.ordinal() ? Mode.LITE : ping.mode;
        return connectionMode.ordinal() > bandwidth.mode.ordinal() ? connectionMode : bandwidth.mode;
    }

    /**
     * Never permanently suppress automatic probes while in TEXT/LITE — recovery probes are how
     * Auto mode detects that the network is healthy again! Only pause briefly right after a timeout.
     */
    public synchronized boolean isAutomaticProbeSuppressed() {
        long now = SystemClock.elapsedRealtime();
        return now < textGuardUntil && "telegram-probe-timeout".equals(textReason);
    }

    public synchronized boolean needsRecoveryProbe() {
        return auto && (current == Mode.TEXT || current == Mode.LITE);
    }

    public synchronized void onPendingTextChanged(int targetAccount) {
        if (auto && targetAccount == UserConfig.selectedAccount) {
            account = targetAccount;
            setCurrent(automaticMode(SystemClock.elapsedRealtime(), NetworkProfiler.getInstance().isConnected()));
        }
        if (UserConfig.getInstance(targetAccount).isClientActivated()) {
            FileLoader.getInstance(targetAccount).recheckLoadingQueues();
        }
    }

    private void setCurrent(Mode mode) {
        if (mode == current) {
            return;
        }
        logDiagnostic("mode=" + current + "->" + mode + " auto=" + auto + " bandwidth=" + bandwidth.mode + " latency=" + ping.mode
                + " reason=" + (!auto ? "manual" : SystemClock.elapsedRealtime() < textGuardUntil ? textReason
                : SystemClock.elapsedRealtime() < reconnectGuardUntil ? "reconnecting" : "measurements"));
        current = mode;
        int targetAccount = account >= 0 ? account : UserConfig.selectedAccount;
        if (targetAccount >= 0 && UserConfig.getInstance(targetAccount).isClientActivated()) {
            FileLoader.getInstance(targetAccount).recheckLoadingQueues();
        }
        for (Listener listener : listeners) {
            try {
                listener.onTrafficModeChanged(mode, auto);
            } catch (RuntimeException e) {
                FileLog.e(e);
            }
        }
    }

    public TelegramSpeedProbe getSpeedProbe() {
        return speedProbe;
    }

    public Mode getMode() {
        return current;
    }

    public synchronized boolean isAutoEnabled() {
        return auto;
    }

    public synchronized void setAutoEnabled(boolean enabled) {
        if (enabled == auto) {
            return;
        }
        auto = enabled;
        if (!enabled) {
            manual = current;
        }
        saveSelection();
        setCurrent(enabled ? automaticMode(SystemClock.elapsedRealtime(), NetworkProfiler.getInstance().isConnected()) : manual);
    }

    public synchronized void setManualMode(Mode mode) {
        if (auto) {
            return;
        }
        manual = mode;
        saveSelection();
        setCurrent(mode);
    }

    private void saveSelection() {
        prefs().edit().putBoolean(PREF_AUTO, auto)
                .putString(PREF_MANUAL, auto ? null : manual.name()).apply();
    }

    public void addListener(Listener listener) {
        listeners.addIfAbsent(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public boolean mayPrefetchMedia() {
        return current == Mode.FULL;
    }

    public boolean mayAutoplayVideo() {
        return current == Mode.FULL;
    }

    public boolean mayAutoplayGifs() {
        return current == Mode.FULL || current == Mode.ECO;
    }

    public boolean maySendTypingAndFetchLinkPreviews() {
        return current == Mode.FULL || current == Mode.ECO;
    }

    /** Limits concurrent download slots based on active mode so slow networks stay responsive. */
    public int maxActiveDownloads(int queueType, int defaultMax) {
        return switch (current) {
            case FULL -> defaultMax;
            case ECO -> Math.min(defaultMax, queueType == FileLoaderPriorityQueue.TYPE_LARGE ? 1 : 2);
            case LITE, TEXT -> 1;
        };
    }

    /** Decides whether a queued download should be paused to protect text & active user requests. */
    public boolean shouldDeferDownload(int priority, boolean forceRequest, boolean hasPendingText) {
        if (hasPendingText && !forceRequest && priority < FileLoaderPriorityQueue.PRIORITY_VALUE_MAX) {
            return true;
        }
        return switch (current) {
            case FULL, ECO -> false;
            case LITE -> !forceRequest && priority <= FileLoaderPriorityQueue.PRIORITY_VALUE_LOW;
            case TEXT -> !forceRequest;
        };
    }

    public synchronized String getStatusHint() {
        long now = SystemClock.elapsedRealtime();
        if (!auto) {
            return "manual";
        }
        if (now < textGuardUntil && !textReason.isEmpty()) {
            return textReason;
        }
        if (now < reconnectGuardUntil) {
            return "reconnecting";
        }
        return "bw=" + bandwidth.mode.displayName + " · ping=" + ping.mode.displayName;
    }

    private static final class Signal {
        Mode fallback;
        final long validFor;
        Mode mode;
        Mode candidate;
        long validUntil;

        Signal(Mode fallback, long validFor) {
            this.fallback = fallback;
            this.validFor = validFor;
            mode = fallback;
        }

        void resetTo(Mode newFallback) {
            this.fallback = newFallback;
            mode = newFallback;
            candidate = null;
            validUntil = 0;
        }

        void expire(long now) {
            if (validUntil != 0 && now >= validUntil) {
                mode = fallback;
                candidate = null;
                validUntil = 0;
            }
        }

        void confirm(Mode confirmed, long now) {
            mode = confirmed;
            candidate = null;
            validUntil = now + validFor;
        }

        /** Requires 2 consecutive readings in the same new direction before switching mode. */
        void observe(Mode next, long now) {
            validUntil = now + validFor;
            if (next == mode) {
                candidate = null;
            } else if (next == candidate) {
                confirm(next, now);
            } else {
                candidate = next;
            }
        }
    }
}
