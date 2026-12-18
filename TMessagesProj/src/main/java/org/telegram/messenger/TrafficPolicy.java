package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import org.telegram.tgnet.ConnectionsManager;

import java.util.concurrent.CopyOnWriteArrayList;

/** Global traffic preference. Automatic mode uses network observations, not app traffic counters. */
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
    private static final long PENDING_TEXT_GUARD_MS = 3_500;
    private static final long PENDING_TEXT_RETRY_INTERVAL_MS = 15_000;
    private static final int PING_TEXT_MS = 2_500;
    private static final long RECONNECT_RECOVERY_MS = 5_000;
    private static final long PROBE_TIMEOUT_RECOVERY_MS = 30_000;
    private static final long BANDWIDTH_VALID_MS = 6 * 60_000;
    private static final long PING_VALID_MS = 60_000;

    private static final TrafficPolicy INSTANCE = new TrafficPolicy();

    public static TrafficPolicy getInstance() {
        return INSTANCE;
    }

    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Signal bandwidth = new Signal(Mode.ECO, BANDWIDTH_VALID_MS);
    private final Signal ping = new Signal(Mode.FULL, PING_VALID_MS);
    private final TelegramSpeedProbe speedProbe = new TelegramSpeedProbe();

    private volatile Mode current = Mode.ECO;
    private final java.util.ArrayDeque<String> diagnostics = new java.util.ArrayDeque<>();

    public synchronized void logDiagnostic(String event) {
        if (diagnostics.size() >= 120) {
            diagnostics.removeFirst();
        }
        diagnostics.addLast(android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis()) + " " + event);
    }

    public synchronized String diagnosticReport() {
        return "Auto=" + auto + " mode=" + current + " thresholds(kbps)=" + thresholdLiteKbps + "/"
                + thresholdEcoKbps + "/" + thresholdFullKbps + "\n" + android.text.TextUtils.join("\n", diagnostics);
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
        thresholdEcoKbps = Math.max(thresholdLiteKbps, prefs.getInt("litegram_traffic_th_eco", 900));
        thresholdFullKbps = Math.max(thresholdEcoKbps, prefs.getInt("litegram_traffic_th_full", 3000));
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
            logDiagnostic("route=" + generation + " network=" + profiler.getNetworkName());
            bandwidth.reset();
            ping.reset();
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
                guardText(now, "telegram-ping " + Math.round(pingMs) + "ms");
                ping.confirm(Mode.TEXT, now);
            } else if (pingMs >= (ping.mode == Mode.LITE ? 1_100 : 1_400)) {
                ping.observe(Mode.LITE, now);
            } else if (pingMs >= (ping.mode == Mode.FULL ? 700 : 500)) {
                ping.observe(Mode.ECO, now);
            } else {
                ping.observe(Mode.FULL, now);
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
        logDiagnostic((probe ? "test=" : "transfer=") + Math.round(kbps) + " kbps");
        if (kbps < thresholdLiteKbps * .5) {
            bandwidth.confirm(Mode.TEXT, now);
        } else if (measured == Mode.TEXT && bandwidth.mode != Mode.TEXT && bandwidth.candidate != Mode.TEXT) {
            bandwidth.confirm(Mode.LITE, now);
            bandwidth.candidate = Mode.TEXT;
            if (auto && ping.mode.ordinal() < Mode.LITE.ordinal()) {
                speedProbe.scheduleConfirmation(now);
            }
        } else if (probe && measured.ordinal() < bandwidth.mode.ordinal()) {
            bandwidth.confirm(measured, now);
        } else {
            bandwidth.observe(measured, now);
            if (auto && bandwidth.candidate != null && measured != Mode.TEXT && ping.mode.ordinal() < Mode.LITE.ordinal()) {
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

    public synchronized boolean isAutomaticProbeSuppressed() {
        return SystemClock.elapsedRealtime() < textGuardUntil
                || current == Mode.TEXT
                || ping.mode == Mode.TEXT;
    }

    public synchronized void onPendingTextChanged(int targetAccount) {
        Mode previous = current;
        if (auto && targetAccount == UserConfig.selectedAccount) {
            account = targetAccount;
            setCurrent(automaticMode(SystemClock.elapsedRealtime(), NetworkProfiler.getInstance().isConnected()));
        }
        if (current == previous || (current != Mode.TEXT && previous != Mode.TEXT)) {
            FileLoader.getInstance(targetAccount).recheckLoadingQueues();
        }
    }

    private void setCurrent(Mode mode) {
        if (mode == current) {
            return;
        }
        Mode previous = current;
        logDiagnostic("mode=" + current + "->" + mode + " auto=" + auto + " bandwidth=" + bandwidth.mode + " latency=" + ping.mode
                + " reason=" + (!auto ? "manual" : SystemClock.elapsedRealtime() < textGuardUntil ? textReason
                : SystemClock.elapsedRealtime() < reconnectGuardUntil ? "reconnecting" : "measurements"));
        current = mode;
        if (mode == Mode.TEXT || previous == Mode.TEXT) {
            int targetAccount = account >= 0 ? account : UserConfig.selectedAccount;
            if (UserConfig.getInstance(targetAccount).isClientActivated()) {
                FileLoader.getInstance(targetAccount).recheckLoadingQueues();
            }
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

    public boolean maySendTypingAndFetchLinkPreviews() {
        return current != Mode.TEXT;
    }

    private static final class Signal {
        final Mode fallback;
        final long validFor;
        Mode mode;
        Mode candidate;
        long validUntil;

        Signal(Mode fallback, long validFor) {
            this.fallback = fallback;
            this.validFor = validFor;
            mode = fallback;
        }

        void reset() {
            mode = fallback;
            candidate = null;
            validUntil = 0;
        }

        void expire(long now) {
            if (validUntil != 0 && now >= validUntil) {
                reset();
            }
        }

        void confirm(Mode confirmed, long now) {
            mode = confirmed;
            candidate = null;
            validUntil = now + validFor;
        }

        void observe(Mode next, long now) {
            validUntil = now + validFor;
            if (next == mode) {
                candidate = null;
            } else if (next.ordinal() > mode.ordinal() || next == candidate) {
                confirm(next, now);
            } else {
                candidate = next;
            }
        }
    }
}
