package org.telegram.messenger;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import org.telegram.tgnet.ConnectionsManager;

import tw.nekomimi.nekogram.utils.DnsFactory;

import java.net.InetAddress;
import java.util.List;
import java.util.Objects;

/** Passive application traffic counters and separate network observations. */
public final class NetworkProfiler {

    public interface Listener {
        void onNetworkSample(NetworkProfiler profiler);
    }

    public static final int MIN_DOWNLOAD_SAMPLE_BYTES = 128 * 1024;
    private static final long SAMPLE_INTERVAL_MS = 500L;
    private static final long DNS_CHECK_INTERVAL_MS = 5_000;
    private static final double EWMA_ALPHA = 0.35;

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
    private double averageBps;

    public record Observation(double value) {}
    public record Observations(int generation, Observation transfer, Observation previousTransfer,
                               Observation ping) {}

    private record DnsRoute(List<InetAddress> servers, boolean privateDns, String hostname) {}

    private Network network;
    private boolean networkObserved;
    private DnsRoute dnsRoute;
    private long nextDnsCheckAt;
    private volatile Observations observations = new Observations(0, null, null, null);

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
        speedBps = 0;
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

    public double getSpeedBps() {
        return speedBps;
    }

    public double getAverageBps() {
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

    public Observations getObservations() {
        return observations;
    }

    public synchronized void resetConnectionMeasurements() {
        observations = new Observations(observations.generation() + 1, null, null, null);
    }

    public synchronized void noteConnectionPing(int pingMs) {
        Observations previous = observations;
        observations = new Observations(previous.generation(), previous.transfer(), previous.previousTransfer(),
                new Observation(pingMs));
    }

    public double estimateThroughputKbps(int bytes, long elapsedMs) {
        if (bytes <= 0 || elapsedMs <= 0) {
            return 0;
        }
        Observations current = observations;
        long rttMs = current.ping() != null ? Math.round(current.ping().value()) : 0;
        long transferMs = rttMs > 0
                ? Math.max(elapsedMs - Math.min(rttMs, Math.round(elapsedMs * 0.85)), 5)
                : elapsedMs;
        return bytes * 8.0 / transferMs;
    }

    /** Use file data only, timed from the native send callback. Small replies mostly measure latency. */
    public synchronized void noteDownload(int generation, int bytes, long elapsedMs) {
        Observations previous = observations;
        if (generation == previous.generation() && bytes >= MIN_DOWNLOAD_SAMPLE_BYTES && elapsedMs > 0) {
            observations = new Observations(generation, new Observation(estimateThroughputKbps(bytes, elapsedMs)),
                    previous.transfer(), previous.ping());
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
                    speedBps = (dRx + dTx) * 1000.0 / dt;
                    averageBps += EWMA_ALPHA * (speedBps - averageBps);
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
            Network activeNetwork = cm.getActiveNetwork();
            if (!Objects.equals(network, activeNetwork)) {
                network = activeNetwork;
                dnsRoute = null;
                nextDnsCheckAt = 0;
                DnsFactory.resetIpStrategy();
                resetConnectionMeasurements();
                speedBps = 0;
                averageBps = 0;
                if (networkObserved) {
                    ConnectionsManager.onLitegramNetworkChanged(activeNetwork != null);
                }
            }
            networkObserved = true;
            if (activeNetwork == null) {
                connected = false;
                networkName = "";
                linkDownKbps = 0;
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (now >= nextDnsCheckAt) {
                nextDnsCheckAt = now + DNS_CHECK_INTERVAL_MS;
                LinkProperties properties = cm.getLinkProperties(activeNetwork);
                if (properties != null) {
                    DnsRoute currentDns = new DnsRoute(properties.getDnsServers(),
                            Build.VERSION.SDK_INT >= 28 && properties.isPrivateDnsActive(),
                            Build.VERSION.SDK_INT >= 28 ? properties.getPrivateDnsServerName() : null);
                    if (dnsRoute != null && !dnsRoute.equals(currentDns)) {
                        DnsFactory.resetIpStrategy();
                        ConnectionsManager.clearDnsCache();
                        resetConnectionMeasurements();
                    }
                    dnsRoute = currentDns;
                }
            }
            NetworkCapabilities caps = cm.getNetworkCapabilities(activeNetwork);
            connected = caps != null;
            if (caps == null) {
                networkName = "";
                linkDownKbps = 0;
                return;
            }
            metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
            linkDownKbps = caps.getLinkDownstreamBandwidthKbps();
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                networkName = "VPN";
            } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                networkName = "Wi-Fi";
            } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                networkName = "Mobile";
            } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                networkName = "Ethernet";
            } else {
                networkName = "Other";
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }
}
