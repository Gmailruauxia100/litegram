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

    private static final TrafficPolicy INSTANCE = new TrafficPolicy();

    public static TrafficPolicy getInstance() {
        return INSTANCE;
    }

    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Signal bandwidth = new Signal();

    private volatile Mode current = Mode.FULL;
    private Mode manual = Mode.FULL;
    private boolean auto = true;
    private boolean initialized;
    private int thresholdFullKbps;
    private int thresholdEcoKbps;
    private int thresholdLiteKbps;
    private int generation = -1;
    private NetworkProfiler.Observation lastTransfer;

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
            lastTransfer = null;
        }
        if (observations.transfer() != null && lastTransfer != observations.transfer()) {
            if (observations.previousTransfer() != null && lastTransfer != observations.previousTransfer()) {
                observeBandwidth(observations.previousTransfer());
            }
            lastTransfer = observations.transfer();
            observeBandwidth(lastTransfer);
        }
        if (auto && profiler.isConnected()) {
            setCurrent(bandwidth.mode);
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
        setCurrent(enabled ? bandwidth.mode : manual);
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

        void reset() {
            mode = Mode.FULL;
            candidate = null;
        }

        void observe(Mode next) {
            if (next == mode) {
                candidate = null;
            } else if (next == candidate) {
                mode = next;
                candidate = null;
            } else {
                candidate = next;
            }
        }
    }
}
