package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;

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
    private static final double HYSTERESIS = 0.2;
    private static final int ECO_LATENCY_MS = 450;
    private static final int LITE_LATENCY_MS = 900;

    private static final TrafficPolicy INSTANCE = new TrafficPolicy();

    public static TrafficPolicy getInstance() {
        return INSTANCE;
    }

    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Signal bandwidth = new Signal();
    private final Signal latency = new Signal();

    private volatile Mode current = Mode.FULL;
    private Mode manual = Mode.FULL;
    private boolean auto = true;
    private boolean initialized;
    private int thresholdFullKbps;
    private int thresholdEcoKbps;
    private int thresholdLiteKbps;
    private int generation = -1;
    private NetworkProfiler.Observation lastTransfer;
    private NetworkProfiler.Observation lastLatency;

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
        thresholdLiteKbps = Math.max(1, prefs.getInt("litegram_traffic_th_lite", 1000));
        thresholdEcoKbps = Math.max(thresholdLiteKbps, prefs.getInt("litegram_traffic_th_eco", 5000));
        thresholdFullKbps = Math.max(thresholdEcoKbps, prefs.getInt("litegram_traffic_th_full", 10000));
        setCurrent(auto ? Mode.FULL : manual);
        initialized = true;
        NetworkProfiler.getInstance().setListener(this::onNetworkSample);
        NetworkProfiler.getInstance().start();
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Context.MODE_PRIVATE);
    }

    private synchronized void onNetworkSample(NetworkProfiler profiler) {
        var observations = profiler.getObservations();
        if (generation != observations.generation()) {
            generation = observations.generation();
            bandwidth.reset();
            latency.reset();
            lastTransfer = null;
            lastLatency = null;
        }
        if (observations.transfer() != null && lastTransfer != observations.transfer()) {
            if (observations.previousTransfer() != null && lastTransfer != observations.previousTransfer()) {
                observeBandwidth(observations.previousTransfer());
            }
            lastTransfer = observations.transfer();
            observeBandwidth(lastTransfer);
        }
        if (observations.latency() != null && lastLatency != observations.latency()) {
            if (observations.previousLatency() != null && lastLatency != observations.previousLatency()) {
                observeLatency(observations.previousLatency());
            }
            lastLatency = observations.latency();
            observeLatency(lastLatency);
        }
        if (auto && profiler.isConnected()) {
            setCurrent(automaticMode());
        }
    }

    private void observeBandwidth(NetworkProfiler.Observation observation) {
        double kbps = observation.value();
        if (kbps >= thresholdFullKbps) {
            bandwidth.observe(Mode.FULL);
        } else if (kbps >= thresholdEcoKbps) {
            bandwidth.observe(Mode.ECO);
        } else if (kbps >= thresholdLiteKbps) {
            bandwidth.observe(Mode.LITE);
        } else {
            bandwidth.observe(Mode.TEXT);
        }
    }

    private void observeLatency(NetworkProfiler.Observation observation) {
        latency.observe(classify(observation.value(), ECO_LATENCY_MS, LITE_LATENCY_MS,
                Mode.FULL, Mode.LITE, latency.mode));
    }

    private Mode automaticMode() {
        return bandwidth.confirmed ? bandwidth.mode : latency.mode;
    }

    private static Mode classify(double value, double low, double high, Mode below, Mode above, Mode previous) {
        // Require a wider margin to leave the currently confirmed band.
        if (value < low * (previous == below ? 1 + HYSTERESIS : 1 - HYSTERESIS)) {
            return below;
        }
        if (value >= high * (previous == above ? 1 - HYSTERESIS : 1 + HYSTERESIS)) {
            return above;
        }
        return Mode.ECO;
    }

    private void setCurrent(Mode mode) {
        if (mode == current) {
            return;
        }
        current = mode;
        for (Listener listener : listeners) {
            try {
                listener.onTrafficModeChanged(mode, auto);
            } catch (RuntimeException e) {
                FileLog.e(e);
            }
        }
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
        setCurrent(enabled ? automaticMode() : manual);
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
        Mode mode = Mode.FULL;
        Mode candidate;
        boolean confirmed;

        void reset() {
            mode = Mode.FULL;
            candidate = null;
            confirmed = false;
        }

        void observe(Mode next) {
            if (confirmed && next == mode) {
                candidate = null;
            } else if (next == candidate) {
                mode = next;
                candidate = null;
                confirmed = true;
            } else {
                candidate = next;
            }
        }
    }
}
