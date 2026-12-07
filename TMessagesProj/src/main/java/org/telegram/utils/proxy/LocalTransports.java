package org.telegram.utils.proxy;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Toast;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;

import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class LocalTransports {
    public static final String WS = "tg-ws-proxy";
    public static final String XRAY = "Xray";
    private static final String HOST = "127.0.0.1";
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static String active = "";
    private static Process xray;

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("litegram_transports", Context.MODE_PRIVATE);
    }

    private static String token() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    public static String outbound() {
        return prefs().getString("outbound", "");
    }

    public static JSONObject parseOutbound(String text) throws Exception {
        JSONObject outbound = new JSONObject(text);
        // Only a single outbound is imported. The client owns the listener and credentials.
        String protocol = outbound.getString("protocol");
        if (!java.util.Arrays.asList("vless", "vmess", "trojan", "shadowsocks", "socks", "http", "wireguard").contains(protocol)) {
            throw new IllegalArgumentException("Unsupported outbound protocol");
        }
        outbound.getJSONObject("settings");
        return outbound;
    }

    public static SharedConfig.ProxyInfo profile(String kind, String config) throws Exception {
        if (XRAY.equals(kind)) parseOutbound(config);
        SharedPreferences p = prefs();
        String key = p.getString(kind + ".key", "");
        int port = p.getInt(kind + ".port", 0);
        if (port == 0 || key.isEmpty()) {
            try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName(HOST))) {
                port = socket.getLocalPort();
            }
            key = token();
        }
        SharedPreferences.Editor edit = p.edit().putString(kind + ".key", key).putInt(kind + ".port", port);
        if (XRAY.equals(kind)) edit.putString("outbound", config);
        edit.apply();
        boolean ws = WS.equals(kind);
        return new SharedConfig.ProxyInfo(HOST, port, ws ? "" : "litegram", ws ? "" : key, ws ? "dd" + key : "");
    }

    public static String kind(ProxySettings settings) {
        if (settings == null || !HOST.equals(settings.getAddress())) return "";
        SharedPreferences p = prefs();
        for (String kind : new String[]{WS, XRAY}) {
            if (settings.getPort() != p.getInt(kind + ".port", -1)) continue;
            String key = p.getString(kind + ".key", "");
            if (!key.isEmpty() && (WS.equals(kind) ? settings.getSecret().equals("dd" + key)
                    : settings.getUser().equals("litegram") && settings.getPassword().equals(key))) return kind;
        }
        return "";
    }

    public static void forget(ProxySettings settings) {
        String kind = kind(settings);
        if (kind.isEmpty()) return;
        SharedPreferences.Editor edit = prefs().edit().remove(kind + ".key").remove(kind + ".port");
        if (XRAY.equals(kind)) edit.remove("outbound");
        edit.apply();
    }

    public static void select(ProxySettings settings) {
        String kind = kind(settings);
        String config = XRAY.equals(kind) ? outbound() : "";
        worker.execute(() -> {
            String signature = kind.isEmpty() ? "" : kind + settings.getPort() + config;
            if (active.equals(signature)) return;
            try {
                if (active.startsWith(WS)) Python.getInstance().getModule("litegram_flowseal.android").callAttr("stop");
                if (xray != null) {
                    xray.getOutputStream().close();
                    xray.waitFor();
                    xray = null;
                }
                active = "";
                if (WS.equals(kind)) {
                    synchronized (Python.class) {
                        if (!Python.isStarted()) Python.start(new AndroidPlatform(ApplicationLoader.applicationContext));
                    }
                    Python.getInstance().getModule("litegram_flowseal.android").callAttr("start",
                            settings.getPort(), settings.getSecret().substring(2));
                } else if (XRAY.equals(kind)) {
                    startXray(settings, config);
                }
                active = signature;
            } catch (Exception e) {
                failed(kind, e.getClass().getSimpleName());
            }
        });
    }

    private static void failed(String kind, String reason) {
        FileLog.e("Litegram local transport failed: " + kind + " (" + reason + ")");
        AndroidUtilities.runOnUIThread(() -> Toast.makeText(ApplicationLoader.applicationContext,
                LocaleController.getString(R.string.LiteLocalTransportFailed), Toast.LENGTH_LONG).show());
    }

    private static void startXray(ProxySettings proxy, String config) throws Exception {
        Context context = ApplicationLoader.applicationContext;
        File binary = new File(context.getApplicationInfo().nativeLibraryDir, "liblitegram_xray.so");
        if (!binary.canExecute()) throw new IllegalStateException("Xray executable unavailable");
        JSONObject account = new JSONObject().put("user", proxy.getUser()).put("pass", proxy.getPassword());
        JSONObject socks = new JSONObject().put("auth", "password").put("accounts", new JSONArray().put(account));
        JSONObject inbound = new JSONObject().put("protocol", "socks").put("listen", HOST)
                .put("port", proxy.getPort()).put("settings", socks);
        JSONObject root = new JSONObject().put("inbounds", new JSONArray().put(inbound))
                .put("outbounds", new JSONArray().put(parseOutbound(config)));
        File file = File.createTempFile("litegram-xray-", ".json", context.getCacheDir());
        try {
            try (FileOutputStream stream = new FileOutputStream(file)) {
                stream.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
            // Stdin closes on deselection or Android process death. Kill and reap the child in either case.
            String supervisor = "exec 3<&0; \"$1\" run -c \"$2\" </dev/null >/dev/null 2>&1 & child=$!; "
                    + "(read line <&3; kill \"$child\" 2>/dev/null) <&3 & guard=$!; "
                    + "wait \"$child\"; status=$?; kill \"$guard\" 2>/dev/null; rm -f \"$2\"; exit $status";
            Process child = new ProcessBuilder("/system/bin/sh", "-c", supervisor, "litegram",
                    binary.getAbsolutePath(), file.getAbsolutePath()).start();
            xray = child;
            new Thread(() -> {
                try {
                    int status = child.waitFor();
                    worker.execute(() -> {
                        if (xray == child) {
                            xray = null;
                            active = "";
                            failed(XRAY, "exit " + status);
                        }
                    });
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, "LitegramXrayMonitor").start();
        } catch (Exception e) {
            file.delete();
            throw e;
        }
    }
}
