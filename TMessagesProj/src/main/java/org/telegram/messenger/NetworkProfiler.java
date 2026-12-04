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
 * <p>Ничего не отправляет и не тратит трафик: раз в две секунды читает счётчики
 * Android {@link android.net.TrafficStats} для своего uid и подсказку ОС о полосе
 * канала ({@link NetworkCapabilities#getLinkDownstreamBandwidthKbps()}). Из дельты
 * байт получается сглаженная скорость (EWMA), а тип сети и признак «лимитный»
 * берутся из {@link ConnectivityManager}.
 *
 * <p>Скорость нужна только для выбора режима ({@link TrafficPolicy}) и для
 * индикатора в настройках — никаких решений по одному замеру не принимается.
 */
public final class NetworkProfiler {

    public interface Listener {
        void onNetworkSample(NetworkProfiler profiler);
    }

    private static final long SAMPLE_INTERVAL_MS = 2000L;
    private static final double EWMA_ALPHA = 0.35;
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

    private double speedBps;
    private long speedUpdatedAt;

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
        speedBps = 0;
        speedUpdatedAt = 0;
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

    /** Сглаженная скорость в байтах/с; 0, если трафика давно не было. */
    public double getSpeedBps() {
        if (SystemClock.elapsedRealtime() - speedUpdatedAt > IDLE_TIMEOUT_MS) {
            return 0;
        }
        return speedBps;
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
                        speedBps = speedBps <= 0
                                ? instant
                                : speedBps + EWMA_ALPHA * (instant - speedBps);
                        speedUpdatedAt = now;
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
