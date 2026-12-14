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
import org.telegram.tgnet.ConnectionsManager;

import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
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

    public static JSONObject parseConfig(String text) throws Exception {
        JSONObject source = new JSONObject(text);
        if (!source.has("outbounds")) {
            source.getString("protocol");
            source = new JSONObject().put("outbounds", new JSONArray().put(source));
        }
        JSONArray outbounds = source.getJSONArray("outbounds");
        if (outbounds.length() == 0) throw new IllegalArgumentException("Empty outbounds");
        JSONObject config = new JSONObject().put("outbounds", outbounds);
        for (String key : new String[]{"dns", "routing", "policy", "observatory", "burstObservatory"}) {
            if (source.has(key)) config.put(key, source.getJSONObject(key));
        }
        return config;
    }

    public static JSONObject readNodes(String input, String userAgent, String hwid) throws Exception {
        synchronized (Python.class) {
            if (!Python.isStarted()) Python.start(new AndroidPlatform(ApplicationLoader.applicationContext));
        }
        return new JSONObject(Python.getInstance().getModule("litegram_xray_import")
                .callAttr("parse", input, userAgent, hwid).toJava(String.class));
    }

    public static SharedConfig.ProxyInfo profile(String kind, String config) throws Exception {
        if (XRAY.equals(kind)) parseConfig(config);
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

    public static void activate(String kind, String config) throws Exception {
        SharedConfig.ProxyInfo info = app.exteraless.proxy.ProxyController.getInstance()
                .saveProxy(profile(kind, config), null, kind);
        SharedPreferences.Editor editor = org.telegram.messenger.MessagesController.getGlobalMainSettings().edit();
        info.settings.toSharedPreferences(editor);
        editor.putBoolean("proxy_enabled", true).apply();
        SharedConfig.setCurrentProxy(info);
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
                    ConnectionsManager.onLocalTransportReady();
                } else if (XRAY.equals(kind)) {
                    Process child = startXray(settings, config);
                    waitForLocalPort(settings.getPort(), child);
                    ConnectionsManager.onLocalTransportReady();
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

    private static File assets(Context context) throws Exception {
        File dir = new File(context.getCacheDir(), "xray-v26.11.9");
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new java.io.IOException();
        for (String name : new String[]{"geoip.dat", "geosite.dat"}) {
            File dest = new File(dir, name);
            if (dest.isFile()) continue;
            File temp = File.createTempFile(name, ".tmp", dir);
            try {
                try (java.io.InputStream in = context.getAssets().open("xray/" + name);
                     FileOutputStream out = new FileOutputStream(temp)) {
                    byte[] buf = new byte[16384];
                    int count;
                    while ((count = in.read(buf)) != -1) out.write(buf, 0, count);
                }
                if (!temp.renameTo(dest) && !dest.isFile()) throw new java.io.IOException();
            } finally {
                temp.delete();
            }
        }
        return dir;
    }

    private static JSONObject clientConfig(ProxySettings proxy, String config) throws Exception {
        JSONObject account = new JSONObject().put("user", proxy.getUser()).put("pass", proxy.getPassword());
        JSONObject socks = new JSONObject().put("auth", "password").put("accounts", new JSONArray().put(account));
        JSONObject inbound = new JSONObject().put("protocol", "socks").put("listen", HOST)
                .put("port", proxy.getPort()).put("settings", socks);
        JSONObject source = new JSONObject(config);
        String tag = "socks";
        JSONArray original = source.optJSONArray("inbounds");
        if (original != null) {
            for (int i = 0; i < original.length(); i++) {
                JSONObject entry = original.optJSONObject(i);
                if (entry != null && "socks".equals(entry.optString("protocol"))) {
                    tag = entry.optString("tag", tag);
                    break;
                }
            }
        }
        return parseConfig(config).put("inbounds", new JSONArray().put(inbound.put("tag", tag)));
    }

    public static void validateXray(String config) throws Exception {
        Context context = ApplicationLoader.applicationContext;
        String executable = new File(context.getApplicationInfo().nativeLibraryDir, "liblitegram_xray.so").getPath();
        ProxySettings sample = ProxySettings.builder().setUser("litegram").setPassword("test").setPort(1080).build();
        byte[] json = clientConfig(sample, config).toString().getBytes(StandardCharsets.UTF_8);
        ProcessBuilder check = new ProcessBuilder(executable, "run", "-test", "-format", "json", "-c", "stdin:");
        check.environment().put("XRAY_LOCATION_ASSET", assets(context).getPath());
        check.redirectErrorStream(true);
        Process process = check.start();
        try {
            try (java.io.OutputStream input = process.getOutputStream()) { input.write(json); }
            try (java.io.InputStream output = process.getInputStream()) {
                byte[] buffer = new byte[4096];
                while (output.read(buffer) != -1) { /* May contain credentials. */ }
            }
            if (process.waitFor() != 0) throw new IllegalArgumentException("Invalid Xray configuration");
        } finally {
            process.destroy();
        }
    }

    private static void waitForLocalPort(int port, Process child) {
        long deadline = android.os.SystemClock.elapsedRealtime() + 1_500;
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (!child.isAlive()) {
                return;
            }
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(HOST, port), 100);
                return;
            } catch (Exception ignored) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private static Process startXray(ProxySettings proxy, String config) throws Exception {
        Context context = ApplicationLoader.applicationContext;
        File binary = new File(context.getApplicationInfo().nativeLibraryDir, "liblitegram_xray.so");
        JSONObject root = clientConfig(proxy, config);
        File file = File.createTempFile("litegram-xray-", ".json", context.getCacheDir());
        try {
            try (FileOutputStream stream = new FileOutputStream(file)) {
                stream.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
            // Stdin closes on deselection or Android process death. Kill and reap the child in either case.
            String supervisor = "exec 3<&0; \"$1\" run -c \"$2\" </dev/null >/dev/null 2>&1 & child=$!; "
                    + "(read line <&3; kill \"$child\" 2>/dev/null) <&3 & guard=$!; "
                    + "wait \"$child\"; status=$?; kill \"$guard\" 2>/dev/null; rm -f \"$2\"; exit $status";
            ProcessBuilder builder = new ProcessBuilder("/system/bin/sh", "-c", supervisor, "litegram",
                    binary.getAbsolutePath(), file.getAbsolutePath());
            builder.environment().put("XRAY_LOCATION_ASSET", assets(context).getPath());
            Process child = builder.start();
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
            return child;
        } catch (Exception e) {
            file.delete();
            throw e;
        }
    }
}
