package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Выбор режима экономии трафика Litegram.
 *
 * <p>Режим определяется пассивными замерами {@link NetworkProfiler}: скорость
 * сглаживается, переключение происходит только после двух подряд совпавших
 * замеров и не чаще раза в 10 секунд, с гистерезисом ±20% — чтобы режим не
 * дёргался на границе порога. Пользователь всегда может выбрать режим вручную.
 *
 * <p>Пороги по умолчанию (кбит/с): Full ≥ 10000, Eco ≥ 5000, Lite ≥ 1000,
 * ниже — Send-only.
 */
public final class TrafficPolicy {

    public enum Mode {
        FULL("Full"),
        ECO("Eco"),
        LITE("Lite"),
        SEND_ONLY("Send-only");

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
    private static final String PREF_TH_FULL = "litegram_traffic_th_full";
    private static final String PREF_TH_ECO = "litegram_traffic_th_eco";
    private static final String PREF_TH_LITE = "litegram_traffic_th_lite";

    private static final int DEFAULT_TH_FULL_KBPS = 10000;
    private static final int DEFAULT_TH_ECO_KBPS = 5000;
    private static final int DEFAULT_TH_LITE_KBPS = 1000;

    private static final long MIN_SWITCH_INTERVAL_MS = 10_000L;
    private static final double HYSTERESIS = 0.2;
    private static final int CONFIRM_SAMPLES = 2;

    private static volatile TrafficPolicy instance;

    public static TrafficPolicy getInstance() {
        TrafficPolicy local = instance;
        if (local == null) {
            synchronized (TrafficPolicy.class) {
                local = instance;
                if (local == null) {
                    local = new TrafficPolicy();
                    instance = local;
                }
            }
        }
        return local;
    }

    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private Mode current = Mode.FULL;
    @Nullable
    private Mode manual;
    private boolean auto = true;

    private int thresholdFullKbps = DEFAULT_TH_FULL_KBPS;
    private int thresholdEcoKbps = DEFAULT_TH_ECO_KBPS;
    private int thresholdLiteKbps = DEFAULT_TH_LITE_KBPS;

    @Nullable
    private Mode candidate;
    private int candidateCount;
    private long lastSwitchAt;
    private boolean initialized;

    private TrafficPolicy() {
    }

    public synchronized void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        SharedPreferences prefs = prefs();
        thresholdFullKbps = prefs.getInt(PREF_TH_FULL, DEFAULT_TH_FULL_KBPS);
        thresholdEcoKbps = prefs.getInt(PREF_TH_ECO, DEFAULT_TH_ECO_KBPS);
        thresholdLiteKbps = prefs.getInt(PREF_TH_LITE, DEFAULT_TH_LITE_KBPS);
        String manualName = prefs.getString(PREF_MANUAL, null);
        manual = parseMode(manualName);
        auto = manual == null && prefs.getBoolean(PREF_AUTO, true);
        current = manual != null ? manual : Mode.FULL;

        NetworkProfiler.getInstance().setListener(this::onNetworkSample);
        NetworkProfiler.getInstance().start();
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Context.MODE_PRIVATE);
    }

    @Nullable
    private static Mode parseMode(@Nullable String name) {
        if (name == null) {
            return null;
        }
        for (Mode mode : Mode.values()) {
            if (mode.name().equals(name)) {
                return mode;
            }
        }
        return null;
    }

    private void onNetworkSample(NetworkProfiler profiler) {
        double kbps = profiler.getSpeedBps() * 8.0 / 1000.0;
        if (kbps <= 0) {
            return;
        }
        synchronized (this) {
            if (manual != null) {
                setCurrent(manual, false);
                return;
            }
            if (!auto) {
                return;
            }
            Mode target = modeForKbps(kbps);
            if (target == current) {
                candidate = null;
                candidateCount = 0;
                return;
            }
            if (!passesHysteresis(target, kbps)) {
                candidate = null;
                candidateCount = 0;
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (target != candidate) {
                candidate = target;
                candidateCount = 1;
                return;
            }
            candidateCount++;
            if (candidateCount >= CONFIRM_SAMPLES && now - lastSwitchAt >= MIN_SWITCH_INTERVAL_MS) {
                candidate = null;
                candidateCount = 0;
                lastSwitchAt = now;
                setCurrent(target, true);
            }
        }
    }

    private boolean passesHysteresis(Mode target, double kbps) {
        if (target.ordinal() > current.ordinal()) {
            // переходим на более экономный режим — порог должен быть заметно ниже
            return kbps < lowerBoundary(current) * (1.0 - HYSTERESIS);
        }
        // возвращаемся на более быстрый режим — заметно выше
        return kbps > upperBoundary(current) * (1.0 + HYSTERESIS);
    }

    private double lowerBoundary(Mode mode) {
        switch (mode) {
            case FULL:
                return thresholdFullKbps;
            case ECO:
                return thresholdEcoKbps;
            case LITE:
                return thresholdLiteKbps;
            default:
                return 0;
        }
    }

    private double upperBoundary(Mode mode) {
        switch (mode) {
            case SEND_ONLY:
                return thresholdLiteKbps;
            case LITE:
                return thresholdEcoKbps;
            case ECO:
                return thresholdFullKbps;
            default:
                return Double.MAX_VALUE;
        }
    }

    private Mode modeForKbps(double kbps) {
        if (kbps >= thresholdFullKbps) {
            return Mode.FULL;
        }
        if (kbps >= thresholdEcoKbps) {
            return Mode.ECO;
        }
        if (kbps >= thresholdLiteKbps) {
            return Mode.LITE;
        }
        return Mode.SEND_ONLY;
    }

    private void setCurrent(Mode mode, boolean automatic) {
        if (current == mode) {
            return;
        }
        current = mode;
        for (Listener l : listeners) {
            try {
                l.onTrafficModeChanged(mode, automatic);
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
    }

    public synchronized Mode getMode() {
        return current;
    }

    @Nullable
    public synchronized Mode getManualMode() {
        return manual;
    }

    /** null — автоматический выбор по скорости. */
    public synchronized void setManualMode(@Nullable Mode mode) {
        manual = mode;
        auto = mode == null;
        prefs().edit()
                .putString(PREF_MANUAL, mode == null ? null : mode.name())
                .putBoolean(PREF_AUTO, auto)
                .apply();
        candidate = null;
        candidateCount = 0;
        if (mode != null) {
            setCurrent(mode, false);
        }
    }

    public synchronized boolean isAutoEnabled() {
        return auto;
    }

    public synchronized void setAutoEnabled(boolean enabled) {
        auto = enabled;
        prefs().edit()
                .putBoolean(PREF_AUTO, enabled)
                .apply();
        candidate = null;
        candidateCount = 0;
    }

    public synchronized int getThresholdFullKbps() {
        return thresholdFullKbps;
    }

    public synchronized int getThresholdEcoKbps() {
        return thresholdEcoKbps;
    }

    public synchronized int getThresholdLiteKbps() {
        return thresholdLiteKbps;
    }

    public void addListener(Listener listener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    // ---- точки принятия решений, которые будут использовать остальные подсистемы ----

    /** Можно ли сейчас тянуть обновления (getDifference, список чатов и т.п.). */
    public boolean maySyncNow() {
        return getMode() != Mode.SEND_ONLY;
    }

    /** Разрешена ли фоновая предзагрузка медиа. */
    public boolean mayPrefetchMedia() {
        Mode mode = getMode();
        return mode == Mode.FULL;
    }

    /** Автозагрузка превью/мелких фото. */
    public boolean mayAutoDownloadPhoto() {
        Mode mode = getMode();
        return mode == Mode.FULL || mode == Mode.ECO;
    }

    public int getDialogLimit() {
        switch (getMode()) {
            case FULL:
                return 100;
            case ECO:
                return 50;
            default:
                return 10;
        }
    }

    public int getHistoryLimit() {
        switch (getMode()) {
            case FULL:
                return 100;
            case ECO:
                return 50;
            default:
                return 20;
        }
    }
}
