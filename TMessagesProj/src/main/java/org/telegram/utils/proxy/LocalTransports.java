package org.telegram.utils.proxy;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.text.TextUtils;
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

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class LocalTransports {
    public static final String WS = "tg-ws-proxy";
    public static final String XRAY = "Xray";
    public static final int SNIFFING_AUTO = 0;
    public static final int SNIFFING_ALWAYS = 1;
    public static final int SNIFFING_OFF = 2;

    private static final String HOST = "127.0.0.1";
    private static final String DEFAULT_DC_REDIRECTS = "2:149.154.167.220, 4:149.154.167.220";
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final ArrayDeque<String> lastXrayLog = new ArrayDeque<>();
    private static String active = "";
    private static String activeKind = "";
    private static Process xray;

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("litegram_transports", Context.MODE_PRIVATE);
    }

    private static void ensurePython() {
        synchronized (Python.class) {
            if (!Python.isStarted()) {
                Python.start(new AndroidPlatform(ApplicationLoader.applicationContext));
            }
        }
    }

    private static String token() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    public static String outbound() {
        return prefs().getString("outbound", "");
    }

    public static String outboundLabel() {
        return prefs().getString("outbound.label", "");
    }

    public static void setOutboundLabel(String label) {
        prefs().edit().putString("outbound.label", label == null ? "" : label.trim()).apply();
    }

    public static int getXraySniffingMode() {
        int mode = prefs().getInt("xray.sniffing", SNIFFING_AUTO);
        return mode >= SNIFFING_AUTO && mode <= SNIFFING_OFF ? mode : SNIFFING_AUTO;
    }

    public static void setXraySniffingMode(int mode) {
        int clamped = mode >= SNIFFING_AUTO && mode <= SNIFFING_OFF ? mode : SNIFFING_AUTO;
        prefs().edit().putInt("xray.sniffing", clamped).apply();
        restartIfActive(XRAY);
    }

    // ---- TG-WS-Proxy settings ----

    public static boolean wsFallbackCf() {
        return prefs().getBoolean("ws.fallback_cfproxy", true);
    }

    public static void setWsFallbackCf(boolean value) {
        prefs().edit().putBoolean("ws.fallback_cfproxy", value).apply();
    }

    public static boolean wsH2Media() {
        return prefs().getBoolean("ws.h2_media", true);
    }

    public static void setWsH2Media(boolean value) {
        prefs().edit().putBoolean("ws.h2_media", value).apply();
    }

    public static int wsPoolSize() {
        int size = prefs().getInt("ws.pool_size", 2);
        return Math.max(0, Math.min(8, size));
    }

    public static void setWsPoolSize(int size) {
        prefs().edit().putInt("ws.pool_size", Math.max(0, Math.min(8, size))).apply();
    }

    public static boolean wsDisableSecure() {
        return prefs().getBoolean("ws.disable_secure", false);
    }

    public static void setWsDisableSecure(boolean value) {
        prefs().edit().putBoolean("ws.disable_secure", value).apply();
    }

    public static String wsFakeTlsDomain() {
        return prefs().getString("ws.fake_tls_domain", "");
    }

    public static void setWsFakeTlsDomain(String domain) {
        prefs().edit().putString("ws.fake_tls_domain", domain == null ? "" : domain.trim()).apply();
    }

    public static String wsCfDomains() {
        return prefs().getString("ws.cf_domains", "");
    }

    public static void setWsCfDomains(String domains) {
        prefs().edit().putString("ws.cf_domains", domains == null ? "" : domains.trim()).apply();
    }

    public static String wsCfWorkerDomains() {
        return prefs().getString("ws.cf_worker_domains", "");
    }

    public static void setWsCfWorkerDomains(String domains) {
        prefs().edit().putString("ws.cf_worker_domains", domains == null ? "" : domains.trim()).apply();
    }

    public static String wsDcRedirects() {
        return prefs().getString("ws.dc_redirects", DEFAULT_DC_REDIRECTS);
    }

    public static void setWsDcRedirects(String value) {
        String clean = value == null ? "" : value.trim();
        prefs().edit().putString("ws.dc_redirects", clean.isEmpty() ? DEFAULT_DC_REDIRECTS : clean).apply();
    }

    private static String wsOptionsJson() {
        try {
            return new JSONObject()
                    .put("fallback_cfproxy", wsFallbackCf())
                    .put("cfproxy_h2_media", wsH2Media())
                    .put("pool_size", wsPoolSize())
                    .put("disable_secure", wsDisableSecure())
                    .put("fake_tls_domain", wsFakeTlsDomain())
                    .put("cfproxy_user_domains", wsCfDomains())
                    .put("cfproxy_worker_domains", wsCfWorkerDomains())
                    .put("dc_redirects", wsDcRedirects())
                    .toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    public static JSONObject wsStatus() {
        try {
            if (!Python.isStarted()) {
                return new JSONObject().put("running", false);
            }
            String json = Python.getInstance().getModule("litegram_flowseal.android")
                    .callAttr("status_json").toJava(String.class);
            return new JSONObject(json);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    public static String getLastXrayLog() {
        synchronized (lastXrayLog) {
            if (lastXrayLog.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (String line : lastXrayLog) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
            return sb.toString();
        }
    }

    private static void appendXrayLog(String line) {
        if (TextUtils.isEmpty(line)) return;
        synchronized (lastXrayLog) {
            if (lastXrayLog.size() >= 30) {
                lastXrayLog.removeFirst();
            }
            lastXrayLog.addLast(line);
        }
    }

    private static void clearXrayLog() {
        synchronized (lastXrayLog) {
            lastXrayLog.clear();
        }
    }

    static String stripJsonComments(String text) {
        if (text == null) return "";
        StringBuilder out = new StringBuilder(text.length());
        int n = text.length();
        boolean inStr = false;
        boolean escape = false;
        for (int i = 0; i < n; i++) {
            char ch = text.charAt(i);
            if (inStr) {
                out.append(ch);
                if (escape) {
                    escape = false;
                } else if (ch == '\\') {
                    escape = true;
                } else if (ch == '"') {
                    inStr = false;
                }
            } else if (ch == '"') {
                inStr = true;
                out.append(ch);
            } else if (ch == '/' && i + 1 < n && text.charAt(i + 1) == '/') {
                i += 2;
                while (i < n && text.charAt(i) != '\n' && text.charAt(i) != '\r') {
                    i++;
                }
                i--;
            } else if (ch == '/' && i + 1 < n && text.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < n && !(text.charAt(i) == '*' && text.charAt(i + 1) == '/')) {
                    i++;
                }
                i++;
            } else {
                out.append(ch);
            }
        }
        String cleaned = out.toString();
        StringBuilder finalOut = new StringBuilder(cleaned.length());
        int m = cleaned.length();
        inStr = false;
        escape = false;
        for (int i = 0; i < m; i++) {
            char ch = cleaned.charAt(i);
            if (inStr) {
                finalOut.append(ch);
                if (escape) {
                    escape = false;
                } else if (ch == '\\') {
                    escape = true;
                } else if (ch == '"') {
                    inStr = false;
                }
            } else if (ch == '"') {
                inStr = true;
                finalOut.append(ch);
            } else if (ch == ',') {
                int j = i + 1;
                while (j < m && Character.isWhitespace(cleaned.charAt(j))) {
                    j++;
                }
                if (j < m && (cleaned.charAt(j) == '}' || cleaned.charAt(j) == ']')) {
                    continue;
                }
                finalOut.append(ch);
            } else {
                finalOut.append(ch);
            }
        }
        return finalOut.toString();
    }

    public static JSONObject parseConfig(String text) throws Exception {
        JSONObject source = new JSONObject(stripJsonComments(text));
        if (!source.has("outbounds")) {
            source.getString("protocol");
            source = new JSONObject().put("outbounds", new JSONArray().put(source));
        }
        JSONArray outbounds = source.getJSONArray("outbounds");
        if (outbounds.length() == 0) throw new IllegalArgumentException("Empty outbounds");
        JSONObject config = new JSONObject().put("outbounds", new JSONArray(outbounds.toString()));
        for (String key : new String[]{"dns", "routing", "policy", "observatory", "burstObservatory", "stats", "metrics", "reverse"}) {
            JSONObject obj = source.optJSONObject(key);
            if (obj != null) config.put(key, new JSONObject(obj.toString()));
        }
        Object fakedns = source.opt("fakedns");
        if (fakedns instanceof JSONObject) {
            config.put("fakedns", new JSONObject(fakedns.toString()));
        } else if (fakedns instanceof JSONArray) {
            config.put("fakedns", new JSONArray(fakedns.toString()));
        }
        return config;
    }

    public static boolean promoteOutbound(int index) {
        String current = outbound();
        if (TextUtils.isEmpty(current) || index <= 0) return false;
        try {
            JSONObject source = new JSONObject(stripJsonComments(current));
            if (!source.has("outbounds")) return false;
            JSONArray outbounds = source.getJSONArray("outbounds");
            if (index >= outbounds.length()) return false;
            JSONArray reordered = new JSONArray();
            reordered.put(outbounds.get(index));
            for (int i = 0; i < outbounds.length(); i++) {
                if (i != index) reordered.put(outbounds.get(i));
            }
            source.put("outbounds", reordered);
            String updated = source.toString();
            prefs().edit().putString("outbound", updated).apply();
            JSONObject chosen = reordered.optJSONObject(0);
            if (chosen != null) {
                String tag = chosen.optString("tag", "");
                if (!tag.isEmpty()) setOutboundLabel(tag);
            }
            restartIfActive(XRAY);
            return true;
        } catch (Exception e) {
            FileLog.e(e);
            return false;
        }
    }

    public static JSONObject readNodes(String input, String userAgent, String hwid) throws Exception {
        ensurePython();
        return new JSONObject(Python.getInstance().getModule("litegram_xray_import")
                .callAttr("parse", input, userAgent, hwid).toJava(String.class));
    }

    public static SharedConfig.ProxyInfo profile(String kind, String config) throws Exception {
        if (XRAY.equals(kind)) parseConfig(config);
        SharedPreferences p = prefs();
        String key = p.getString(kind + ".key", "");
        int port = p.getInt(kind + ".port", 0);
        if (port == 0 || key.isEmpty() || !isPortAvailable(port)) {
            port = allocateFreePort();
            if (key.isEmpty()) {
                key = token();
            }
        }
        SharedPreferences.Editor edit = p.edit().putString(kind + ".key", key).putInt(kind + ".port", port);
        if (XRAY.equals(kind)) edit.putString("outbound", config);
        edit.apply();
        boolean ws = WS.equals(kind);
        return new SharedConfig.ProxyInfo(HOST, port, ws ? "" : "litegram", ws ? "" : key, ws ? "dd" + key : "");
    }

    public static void activate(String kind, String config) throws Exception {
        activate(kind, config, "");
    }

    public static void activate(String kind, String config, String label) throws Exception {
        if (XRAY.equals(kind)) {
            setOutboundLabel(label);
        }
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
        if (XRAY.equals(kind)) {
            edit.remove("outbound").remove("outbound.label");
        }
        edit.apply();
    }

    public static void restartIfActive(String targetKind) {
        if (targetKind == null || targetKind.isEmpty()) return;
        SharedConfig.loadProxyList();
        SharedConfig.ProxyInfo current = SharedConfig.currentProxy;
        if (!SharedConfig.isProxyEnabled() || current == null) return;
        if (targetKind.equals(kind(current.settings))) {
            active = "";
            select(current.settings);
        }
    }

    public static void onNetworkAvailable() {
        if (!WS.equals(activeKind)) return;
        worker.execute(() -> {
            if (!WS.equals(activeKind) || !Python.isStarted()) return;
            try {
                Python.getInstance().getModule("litegram_flowseal.android").callAttr("reset_network");
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    private static boolean isTransportRunning(String kind) {
        if (WS.equals(kind)) {
            try {
                return Python.isStarted()
                        && Python.getInstance().getModule("litegram_flowseal.android")
                        .callAttr("is_running").toBoolean();
            } catch (Exception e) {
                return false;
            }
        }
        if (XRAY.equals(kind)) {
            return xray != null && xray.isAlive();
        }
        return true;
    }

    private static int allocateFreePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName(HOST))) {
            return socket.getLocalPort();
        }
    }

    private static boolean isPortAvailable(int port) {
        if (port <= 0) return false;
        try (ServerSocket socket = new ServerSocket()) {
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(InetAddress.getByName(HOST), port), 1);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static ProxySettings reallocatePort(String kind, ProxySettings current) throws Exception {
        int newPort = allocateFreePort();
        prefs().edit().putInt(kind + ".port", newPort).apply();
        ProxySettings updated = ProxySettings.builder()
                .setType(current.getType())
                .setAddress(current.getAddress())
                .setPort(newPort)
                .setUser(current.getUser())
                .setPassword(current.getPassword())
                .setSecret(current.getSecret())
                .build();
        AndroidUtilities.runOnUIThread(() -> {
            SharedConfig.loadProxyList();
            SharedConfig.ProxyInfo info = SharedConfig.currentProxy;
            if (info != null && kind.equals(kind(info.settings))) {
                info.settings = updated;
                SharedConfig.saveProxyList();
                if (SharedConfig.isProxyEnabled()) {
                    SharedPreferences.Editor editor = org.telegram.messenger.MessagesController.getGlobalMainSettings().edit();
                    updated.toSharedPreferences(editor);
                    editor.apply();
                    ConnectionsManager.setProxySettings(true, updated);
                }
            }
        });
        return updated;
    }

    private static String signatureFor(String kind, ProxySettings settings, String config) {
        if (kind.isEmpty() || settings == null) return "";
        if (WS.equals(kind)) {
            return kind + ":" + settings.getPort() + ":" + wsOptionsJson();
        }
        return kind + ":" + settings.getPort() + ":" + getXraySniffingMode() + ":" + config;
    }

    public static void select(ProxySettings settings) {
        String kind = kind(settings);
        String config = XRAY.equals(kind) ? outbound() : "";
        worker.execute(() -> {
            String signature = signatureFor(kind, settings, config);
            if (!signature.isEmpty() && active.equals(signature) && isTransportRunning(kind)) {
                return;
            }
            try {
                if (WS.equals(activeKind) && Python.isStarted()) {
                    Python.getInstance().getModule("litegram_flowseal.android").callAttr("stop");
                }
                if (xray != null) {
                    try {
                        xray.getOutputStream().close();
                    } catch (Exception ignored) {
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        if (!xray.waitFor(2, TimeUnit.SECONDS)) {
                            xray.destroyForcibly();
                            xray.waitFor(1, TimeUnit.SECONDS);
                        }
                    } else {
                        xray.destroy();
                        xray.waitFor();
                    }
                    xray = null;
                }
                active = "";
                activeKind = "";
                if (WS.equals(kind)) {
                    ensurePython();
                    ProxySettings target = settings;
                    if (!isPortAvailable(target.getPort())) {
                        target = reallocatePort(kind, target);
                        signature = signatureFor(kind, target, config);
                    }
                    Python.getInstance().getModule("litegram_flowseal.android").callAttr("start",
                            target.getPort(), target.getSecret().substring(2), wsOptionsJson());
                    ConnectionsManager.onLocalTransportReady();
                } else if (XRAY.equals(kind)) {
                    ProxySettings target = settings;
                    if (!isPortAvailable(target.getPort())) {
                        target = reallocatePort(kind, target);
                        signature = signatureFor(kind, target, config);
                    }
                    Process child = startXray(target, config);
                    waitForLocalPort(target.getPort(), child);
                    ConnectionsManager.onLocalTransportReady();
                }
                active = signature;
                activeKind = kind;
            } catch (Exception e) {
                active = "";
                activeKind = "";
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
        File base = context.getNoBackupFilesDir();
        if (base == null) base = context.getFilesDir();
        File dir = new File(base, "xray-v26.11.9");
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new java.io.IOException();
        for (String name : new String[]{"geoip.dat", "geosite.dat"}) {
            File dest = new File(dir, name);
            if (dest.isFile() && dest.length() > 0) continue;
            File temp = File.createTempFile(name, ".tmp", dir);
            try {
                try (InputStream in = context.getAssets().open("xray/" + name);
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

    static JSONObject clientConfig(ProxySettings proxy, String config) throws Exception {
        JSONObject account = new JSONObject().put("user", proxy.getUser()).put("pass", proxy.getPassword());
        JSONObject socks = new JSONObject().put("auth", "password").put("accounts", new JSONArray().put(account));
        JSONObject inbound = new JSONObject().put("protocol", "socks").put("listen", HOST)
                .put("port", proxy.getPort()).put("settings", socks);

        JSONObject source = new JSONObject(stripJsonComments(config));
        String tag = null;
        JSONObject originalSniffing = null;
        Set<String> originalInboundTags = new HashSet<>();
        JSONArray original = source.optJSONArray("inbounds");
        if (original != null) {
            String fallbackTag = null;
            JSONObject fallbackSniffing = null;
            for (int i = 0; i < original.length(); i++) {
                JSONObject entry = original.optJSONObject(i);
                if (entry == null) continue;
                String entryTag = entry.optString("tag", "").trim();
                if (!entryTag.isEmpty()) originalInboundTags.add(entryTag);
                String proto = entry.optString("protocol", "");
                JSONObject entrySniffing = entry.optJSONObject("sniffing");
                if (fallbackTag == null && !entryTag.isEmpty()) fallbackTag = entryTag;
                if (fallbackSniffing == null && entrySniffing != null) fallbackSniffing = entrySniffing;
                if ("socks".equals(proto)) {
                    if (tag == null && !entryTag.isEmpty()) tag = entryTag;
                    if (originalSniffing == null && entrySniffing != null) originalSniffing = entrySniffing;
                } else if (("mixed".equals(proto) || "http".equals(proto)) && tag == null && !entryTag.isEmpty()) {
                    tag = entryTag;
                    if (originalSniffing == null && entrySniffing != null) originalSniffing = entrySniffing;
                }
            }
            if (tag == null) tag = fallbackTag;
            if (originalSniffing == null) originalSniffing = fallbackSniffing;
        }
        if (TextUtils.isEmpty(tag)) {
            tag = "socks";
        }
        inbound.put("tag", tag);

        JSONObject parsed = parseConfig(config);
        int sniffingMode = getXraySniffingMode();
        if (sniffingMode != SNIFFING_OFF) {
            if (originalSniffing != null && sniffingMode == SNIFFING_AUTO) {
                inbound.put("sniffing", new JSONObject(originalSniffing.toString()));
            } else if (sniffingMode == SNIFFING_ALWAYS || parsed.has("routing") || parsed.has("fakedns") || parsed.has("dns")) {
                JSONArray destOverride = new JSONArray().put("http").put("tls").put("quic");
                if (parsed.has("fakedns")) destOverride.put("fakedns");
                inbound.put("sniffing", new JSONObject()
                        .put("enabled", true)
                        .put("destOverride", destOverride)
                        .put("routeOnly", true));
            }
        }

        // Remap any routing rule referencing one of the config's original inbound tags to our SOCKS inbound.
        if (!originalInboundTags.isEmpty() && parsed.has("routing")) {
            JSONObject routing = parsed.optJSONObject("routing");
            JSONArray rules = routing != null ? routing.optJSONArray("rules") : null;
            if (rules != null) {
                for (int i = 0; i < rules.length(); i++) {
                    JSONObject rule = rules.optJSONObject(i);
                    if (rule == null || !rule.has("inboundTag")) continue;
                    JSONArray inTags = rule.optJSONArray("inboundTag");
                    if (inTags == null) continue;
                    LinkedHashSet<String> mapped = new LinkedHashSet<>();
                    boolean changed = false;
                    for (int j = 0; j < inTags.length(); j++) {
                        String t = inTags.optString(j, "");
                        if (originalInboundTags.contains(t)) {
                            mapped.add(tag);
                            if (!tag.equals(t)) changed = true;
                        } else if (!t.isEmpty()) {
                            mapped.add(t);
                        }
                    }
                    if (changed) {
                        JSONArray next = new JSONArray();
                        for (String m : mapped) next.put(m);
                        rule.put("inboundTag", next);
                    }
                }
            }
        }

        return parsed.put("inbounds", new JSONArray().put(inbound));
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
        StringBuilder outputTail = new StringBuilder();
        try {
            try (java.io.OutputStream input = process.getOutputStream()) { input.write(json); }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.contains("\"pass\"") && !line.contains("litegram")) {
                        if (outputTail.length() > 1024) outputTail.delete(0, outputTail.length() - 512);
                        if (outputTail.length() > 0) outputTail.append('\n');
                        outputTail.append(line);
                    }
                }
            }
            if (process.waitFor() != 0) {
                if (outputTail.length() > 0) appendXrayLog("validate: " + outputTail);
                throw new IllegalArgumentException("Invalid Xray configuration");
            }
        } finally {
            process.destroy();
        }
    }

    private static void waitForLocalPort(int port, Process child) {
        long deadline = android.os.SystemClock.elapsedRealtime() + 2_000;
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
        clearXrayLog();
        try {
            try (FileOutputStream stream = new FileOutputStream(file)) {
                stream.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
            // Stdin closes on deselection or Android process death. Kill and reap the child in either case.
            String supervisor = "exec 3<&0; \"$1\" run -c \"$2\" </dev/null 2>&1 & child=$!; "
                    + "(read line <&3; kill \"$child\" 2>/dev/null) <&3 & guard=$!; "
                    + "wait \"$child\"; status=$?; kill \"$guard\" 2>/dev/null; rm -f \"$2\"; exit $status";
            ProcessBuilder builder = new ProcessBuilder("/system/bin/sh", "-c", supervisor, "litegram",
                    binary.getAbsolutePath(), file.getAbsolutePath());
            builder.environment().put("XRAY_LOCATION_ASSET", assets(context).getPath());
            builder.redirectErrorStream(true);
            Process child = builder.start();
            xray = child;
            new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        appendXrayLog(line);
                    }
                } catch (Exception ignored) {
                }
            }, "LitegramXrayLog").start();
            new Thread(() -> {
                try {
                    int status = child.waitFor();
                    worker.execute(() -> {
                        if (xray == child) {
                            xray = null;
                            active = "";
                            activeKind = "";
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
