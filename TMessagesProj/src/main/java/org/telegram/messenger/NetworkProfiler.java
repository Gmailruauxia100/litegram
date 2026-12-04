package org.telegram.messenger;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import androidx.annotation.Nullable;

/**
 * Пассивный профилировщик сети Litegram.
 *
 * <p>Ничего не отправляет и не тратит трафик. Источников два:
 * <ul>
 *   <li>счётчики {@link android.net.TrafficStats} по своему uid, опрашиваемые раз
 *       в полсекунды — дают «среднюю» скорость приложения;</li>
 *   <li>{@link #noteTransfer(long, long)} — фактический размер ответа и время его
 *       получения из {@code ConnectionsManager}; это честная скорость конкретной
 *       передачи, без простоя между запросами.</li>
 * </ul>
 *
 * <p>Для индикатора и выбора режима берётся пик за последние несколько секунд:
 * именно он показывает, с какой скоростью реально качаются данные. Пропускную
 * способность канала (как у speedtest) приложение не измеряет и не должно —
 * для этого нужен отдельный тест, который тратит трафик.
 */
public final class NetworkProfiler {

    public interface Listener {
        void onNetworkSample(NetworkProfiler profiler);
    }

    private static final long SAMPLE_INTERVAL_MS = 500L;
    private static final double EWMA_ALPHA = 0.35;
    /** Пик держится столько, потом гаснет — иначе одно удачное скачивание висело бы вечно. */
    private static final long PEAK_HOLD_MS = 5000L;
    /** Если трафика не было дольше этого времени, показываем «сейчас 0». */
    private static final long IDLE_TIMEOUT_MS = 8000L;

    private static volatile NetworkProfiler instance;

    public static NetworkProfiler getInstance() {
        NetworkProfiler local = instance;
        if (local == null) {
            synchronized (NetworkProfiler.class) {
                local = instance;
                if (local == null) {
                    local = new NetworkProfiler();
                    instance = local;
                }
            }
        }
        return local;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable sampler = this::sample;

    private boolean running;
    private long lastRx = -1;
    private long lastTx = -1;
    private long lastSampleAt;
    private long sessionRx;
    private long sessionTx;

    private double averageBps;
    private long averageUpdatedAt;
    private double peakBps;
    private long peakAt;

    private int linkDownKbps;
    private boolean metered = true;
    private boolean connected;
    private String networkName = "";

    @Nullable
    private Listener listener;

    private NetworkProfiler() {
    }

    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
    }

    public synchronized void start() {
        if (running) {
            return;
        }
        running = true;
        sessionRx = 0;
        sessionTx = 0;
        averageBps = 0;
        averageUpdatedAt = 0;
        peakBps = 0;
        peakAt = 0;
        lastRx = -1;
        lastTx = -1;
        readNetworkHint();
        handler.postDelayed(sampler, SAMPLE_INTERVAL_MS);
    }

    public synchronized void stop() {
        running = false;
        handler.removeCallbacks(sampler);
    }

    public boolean isRunning() {
        return running;
    }

    /**
     * Скорость для индикатора и выбора режима: пик за последние 5 секунд,
     * иначе сглаженное среднее. 0 — трафика давно не было.
     */
    public double getSpeedBps() {
        long now = SystemClock.elapsedRealtime();
        if (now - peakAt <= PEAK_HOLD_MS) {
            return peakBps;
        }
        if (now - averageUpdatedAt > IDLE_TIMEOUT_MS) {
            return 0;
        }
        return averageBps;
    }

    /** Сглаженная скорость приложения (включая простой между запросами). */
    public double getAverageBps() {
        if (SystemClock.elapsedRealtime() - averageUpdatedAt > IDLE_TIMEOUT_MS) {
            return 0;
        }
        return averageBps;
    }

    public long getSessionRxBytes() {
        return sessionRx;
    }

    public long getSessionTxBytes() {
        return sessionTx;
    }

    /** Подсказка ОС о полосе входящего канала, кбит/с (0 — неизвестно). */
    public int getLinkDownKbps() {
        return linkDownKbps;
    }

    public boolean isMetered() {
        return metered;
    }

    public boolean isConnected() {
        return connected;
    }

    public String getNetworkName() {
        return networkName;
    }

    /**
     * Учесть реальную передачу: {@code bytes} байт за {@code millis} миллисекунд.
     * Вызывается из {@code ConnectionsManager} на каждый ответ с телом.
     */
    public void noteTransfer(long bytes, long millis) {
        if (bytes <= 0 || millis <= 0) {
            return;
        }
        double bps = bytes * 1000.0 / millis;
        long now = SystemClock.elapsedRealtime();
        synchronized (this) {
            if (bps >= peakBps || now - peakAt > PEAK_HOLD_MS) {
                peakBps = bps;
                peakAt = now;
            }
        }
    }

    private void sample() {
        if (!running) {
            return;
        }
        final long now = SystemClock.elapsedRealtime();
        final int uid = Process.myUid();
        long rx = android.net.TrafficStats.getUidRxBytes(uid);
        long tx = android.net.TrafficStats.getUidTxBytes(uid);

        if (rx != android.net.TrafficStats.UNSUPPORTED && tx != android.net.TrafficStats.UNSUPPORTED) {
            if (lastRx >= 0 && rx >= lastRx && tx >= lastTx) {
                long dRx = rx - lastRx;
                long dTx = tx - lastTx;
                long dt = now - lastSampleAt;
                sessionRx += dRx;
                sessionTx += dTx;
                if (dt > 0) {
                    double instant = (dRx + dTx) * 1000.0 / dt;
                    if (instant > 0) {
                        averageBps = averageBps <= 0
                                ? instant
                                : averageBps + EWMA_ALPHA * (instant - averageBps);
                        averageUpdatedAt = now;
                    }
                    synchronized (this) {
                        if (instant >= peakBps || now - peakAt > PEAK_HOLD_MS) {
                            peakBps = instant;
                            peakAt = now;
                        }
                    }
                }
            }
            lastRx = rx;
            lastTx = tx;
            lastSampleAt = now;
        }

        readNetworkHint();

        Listener l = listener;
        if (l != null) {
            try {
                l.onNetworkSample(this);
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
        if (running) {
            handler.postDelayed(sampler, SAMPLE_INTERVAL_MS);
        }
    }

    private void readNetworkHint() {
        try {
            ConnectivityManager cm = (ConnectivityManager) ApplicationLoader.applicationContext
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return;
            }
            Network network = cm.getActiveNetwork();
            if (network == null) {
                connected = false;
                networkName = "";
                linkDownKbps = 0;
                return;
            }
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            connected = caps != null;
            if (caps == null) {
                return;
            }
            metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
            linkDownKbps = caps.getLinkDownstreamBandwidthKbps();
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                networkName = "Wi-Fi";
            } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                networkName = "Mobile";
            } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                networkName = "Ethernet";
            } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                networkName = "VPN";
            } else {
                networkName = "Other";
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }
}
