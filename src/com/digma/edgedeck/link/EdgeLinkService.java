package com.digma.edgedeck.link;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import com.digma.edgedeck.AudioDspService;
import com.digma.edgedeck.FlightRecorder;
import com.digma.edgedeck.MiniJson;
import com.digma.edgedeck.ProfileEngine;
import com.digma.edgedeck.RootShell;
import com.digma.edgedeck.SafetyManager;
import com.digma.edgedeck.StreamLab;
import com.digma.edgedeck.hal.AdapterRegistry;
import com.digma.edgedeck.hal.HardwareAdapter;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Local authenticated HTTP + UDP Discovery service for Windows Companion (EDGE LINK v5.1.0).
 * Strict command allowlist only — never accepts arbitrary shell commands.
 */
public class EdgeLinkService extends Service {
    public static final String PREFS = "edge_link_prefs";
    private static final String KEY_ENABLED = "link_enabled";
    private static final String KEY_TOKEN = "pairing_token";
    private static final String CTRL = "/data/adb/digma-tools/digma-ctrl";

    private static volatile boolean running = false;
    private static final AtomicInteger requestCount = new AtomicInteger(0);
    private static final AtomicInteger authFailCount = new AtomicInteger(0);
    private static volatile long lockoutUntilMs = 0L;

    private volatile boolean stopRequested = false;
    private ServerSocket serverSocket;
    private DatagramSocket discoverySocket;
    private ExecutorService workerPool;

    public static boolean isRunning() { return running; }

    public static boolean isEnabledPref(Context ctx) {
        return ctx.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabledPref(Context ctx, boolean en) {
        ctx.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, en).apply();
    }

    public static synchronized String getOrCreateToken(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, MODE_PRIVATE);
        String tok = sp.getString(KEY_TOKEN, "");
        if (tok == null || tok.length() < 16) {
            tok = EdgeLinkProtocol.generatePairingToken();
            sp.edit().putString(KEY_TOKEN, tok).apply();
        }
        return tok;
    }

    public static synchronized String rotateToken(Context ctx) {
        String tok = EdgeLinkProtocol.generatePairingToken();
        ctx.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_TOKEN, tok).apply();
        authFailCount.set(0);
        lockoutUntilMs = 0L;
        return tok;
    }

    public static String getLocalIpv4() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        return a.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {}
        return "";
    }

    public static String getStateJson(Context ctx) {
        String tok = getOrCreateToken(ctx);
        String ip = getLocalIpv4();
        return "{"
                + "\"running\":" + running
                + ",\"enabled\":" + isEnabledPref(ctx)
                + ",\"ip\":" + SafetyManager.jsonQuote(ip)
                + ",\"port\":" + EdgeLinkProtocol.DEFAULT_HTTP_PORT
                + ",\"discoveryPort\":" + EdgeLinkProtocol.DEFAULT_DISCOVERY_PORT
                + ",\"token\":" + SafetyManager.jsonQuote(tok)
                + ",\"requests\":" + requestCount.get()
                + ",\"authFailures\":" + authFailCount.get()
                + "}";
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startAsForeground();
        getOrCreateToken(this);
        stopRequested = false;
        workerPool = Executors.newFixedThreadPool(4);
        startHttpServer();
        startDiscoveryResponder();
        running = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startAsForeground();
        running = true;
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopRequested = true;
        running = false;
        try { if (serverSocket != null) serverSocket.close(); } catch (Exception ignored) {}
        try { if (discoverySocket != null) discoverySocket.close(); } catch (Exception ignored) {}
        if (workerPool != null) workerPool.shutdownNow();
        try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    private void startAsForeground() {
        String chId = "edge_deck_link";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(chId) == null) {
                NotificationChannel ch = new NotificationChannel(chId, "EDGE LINK API", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Локальный API для Windows Companion (:8765)");
                nm.createNotificationChannel(ch);
            }
        }
        Notification.Builder nb = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, chId)
                : new Notification.Builder(this);
        Notification n = nb.setContentTitle("EDGE LINK активен")
                .setContentText("HTTP :" + EdgeLinkProtocol.DEFAULT_HTTP_PORT + " · UDP :" + EdgeLinkProtocol.DEFAULT_DISCOVERY_PORT)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1302, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(1302, n);
        }
    }

    private void startHttpServer() {
        workerPool.execute(() -> {
            try {
                serverSocket = new ServerSocket(EdgeLinkProtocol.DEFAULT_HTTP_PORT);
                while (!stopRequested) {
                    final Socket sock = serverSocket.accept();
                    workerPool.execute(() -> handleHttpClient(sock));
                }
            } catch (Exception ignored) {
                running = false;
            }
        });
    }

    private void startDiscoveryResponder() {
        workerPool.execute(() -> {
            try {
                discoverySocket = new DatagramSocket(EdgeLinkProtocol.DEFAULT_DISCOVERY_PORT);
                discoverySocket.setBroadcast(true);
                byte[] buf = new byte[256];
                while (!stopRequested) {
                    DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                    discoverySocket.receive(pkt);
                    String msg = new String(pkt.getData(), 0, pkt.getLength(), StandardCharsets.UTF_8).trim();
                    if (EdgeLinkProtocol.DISCOVER_MAGIC.equals(msg)) {
                        String resp = EdgeLinkProtocol.buildDiscoveryPacketJson(
                                Build.MODEL != null ? Build.MODEL : "Android",
                                getLocalIpv4(),
                                EdgeLinkProtocol.DEFAULT_HTTP_PORT);
                        byte[] out = resp.getBytes(StandardCharsets.UTF_8);
                        DatagramPacket reply = new DatagramPacket(out, out.length, pkt.getAddress(), pkt.getPort());
                        discoverySocket.send(reply);
                    }
                }
            } catch (Exception ignored) {}
        });
    }

    private void handleHttpClient(Socket sock) {
        try {
            sock.setSoTimeout(5000);
            InputStream in = new BufferedInputStream(sock.getInputStream());
            OutputStream out = sock.getOutputStream();

            ByteArrayOutputStream headBuf = new ByteArrayOutputStream();
            int prev = -1, cur;
            int headerState = 0;
            while (headBuf.size() < 8192 && (cur = in.read()) != -1) {
                headBuf.write(cur);
                if (headerState == 0 && cur == '\r') headerState = 1;
                else if (headerState == 1 && cur == '\n') headerState = 2;
                else if (headerState == 2 && cur == '\r') headerState = 3;
                else if (headerState == 3 && cur == '\n') break;
                else headerState = (cur == '\r') ? 1 : 0;
                prev = cur;
            }
            String headStr = new String(headBuf.toByteArray(), StandardCharsets.ISO_8859_1);
            EdgeLinkProtocol.HttpRequest preReq = EdgeLinkProtocol.parseRequestLineAndHeaders(headStr, "");
            int contentLen = 0;
            try {
                String cl = preReq.headers.get("content-length");
                if (cl != null) contentLen = Math.max(0, Math.min(EdgeLinkProtocol.MAX_BODY_BYTES, Integer.parseInt(cl.trim())));
            } catch (Exception ignored) {}

            String bodyStr = "";
            if (contentLen > 0) {
                byte[] b = new byte[contentLen];
                int read = 0;
                while (read < contentLen) {
                    int n = in.read(b, read, contentLen - read);
                    if (n <= 0) break;
                    read += n;
                }
                bodyStr = new String(b, 0, read, StandardCharsets.UTF_8);
            }
            EdgeLinkProtocol.HttpRequest req = EdgeLinkProtocol.parseRequestLineAndHeaders(headStr, bodyStr);

            long now = System.currentTimeMillis();
            EdgeLinkProtocol.HttpResponse resp;
            if (now < lockoutUntilMs && !"/api/v1/health".equals(req.path)) {
                resp = new EdgeLinkProtocol.HttpResponse(429, "Too Many Requests", "{\"error\":\"AUTH_LOCKOUT\"}");
            } else {
                resp = EdgeLinkProtocol.route(req, getOrCreateToken(this), handler);
                if (resp.status == 401) {
                    int fails = authFailCount.incrementAndGet();
                    if (fails >= 5 && (fails % 5 == 0)) {
                        lockoutUntilMs = System.currentTimeMillis() + 10_000L;
                    }
                } else if (resp.status == 200) {
                    requestCount.incrementAndGet();
                }
            }
            out.write(resp.toWireBytes());
            out.flush();
        } catch (Exception ignored) {
        } finally {
            try { sock.close(); } catch (Exception ignored) {}
        }
    }

    private final EdgeLinkProtocol.Handler handler = new EdgeLinkProtocol.Handler() {
        @Override
        public String getHealthJson() {
            return "{"
                    + "\"service\":\"edge-link\""
                    + ",\"version\":" + SafetyManager.jsonQuote(EdgeLinkProtocol.API_VERSION)
                    + ",\"model\":" + SafetyManager.jsonQuote(Build.MODEL != null ? Build.MODEL : "Android")
                    + ",\"port\":" + EdgeLinkProtocol.DEFAULT_HTTP_PORT
                    + ",\"pairingRequired\":true"
                    + ",\"requests\":" + requestCount.get()
                    + "}";
        }

        @Override
        public String getStatusJson() {
            RootShell.Result r = RootShell.exec(CTRL + " json-fast", 8);
            if (!r.ok() || !r.stdout.startsWith("{")) return "{\"root\":false}";
            try {
                JSONObject o = new JSONObject(r.stdout);
                AdapterRegistry reg = new AdapterRegistry();
                HardwareAdapter.DeviceIdentity id = new HardwareAdapter.DeviceIdentity();
                id.model = Build.MODEL != null ? Build.MODEL : "";
                id.platform = Build.HARDWARE != null ? Build.HARDWARE : "";
                id.firmwareId = Build.DISPLAY != null ? Build.DISPLAY : "";
                HardwareAdapter ad = reg.resolve(id);
                o.put("adapter_id", ad.id());
                o.put("adapter_compat", ad.compatLevel(id));
                o.put("audio_profile", AudioDspService.getCurrentProfile(EdgeLinkService.this));
                return o.toString();
            } catch (Exception e) {
                return r.stdout;
            }
        }

        @Override
        public String getLoadJson() {
            RootShell.Result r = RootShell.exec(CTRL + " json-load", 6);
            return (r.ok() && r.stdout.startsWith("{")) ? r.stdout : "{}";
        }

        @Override
        public String getRecorderJson(int windowSec) {
            RootShell.Result dump = RootShell.exec(CTRL + " recorder-dump " + windowSec, 10);
            RootShell.Result hw = RootShell.exec(CTRL + " battery-health", 5);
            String csv = dump.ok() ? dump.stdout : "";
            String anomRaw = readSmallFile("/data/adb/digma-tools/recorder/anomalies.log");
            List<FlightRecorder.Sample> samples = FlightRecorder.parseCsvRecords(csv);
            List<FlightRecorder.Anomaly> logged = FlightRecorder.parseAnomalies(anomRaw);
            FlightRecorder.BatteryHwInfo hwInfo = FlightRecorder.parseBatteryHwInfo(hw.ok() ? hw.stdout : "");
            long now = System.currentTimeMillis() / 1000L;
            FlightRecorder.WindowResult wr = FlightRecorder.queryWindow(
                    samples, logged, hwInfo, now, windowSec, FlightRecorder.DEFAULT_MAX_POINTS);
            return FlightRecorder.toJsonResponse(wr);
        }

        @Override
        public String getProfilesJson() {
            List<ProfileEngine.Profile> list = loadProfilesFromApp();
            return ProfileEngine.toJsonArray(list);
        }

        @Override
        public String applyProfile(String id) {
            List<ProfileEngine.Profile> list = loadProfilesFromApp();
            ProfileEngine.Profile p = ProfileEngine.findById(list, id);
            if (p == null) return "{\"ok\":false,\"error\":\"PROFILE_NOT_FOUND\"}";

            String stRaw = getStatusJson();
            try {
                JSONObject o = new JSONObject(stRaw);
                SafetyManager.TelemetrySnapshot snap = new SafetyManager.TelemetrySnapshot();
                snap.root = o.optBoolean("root", false);
                snap.telemetryValid = o.optInt("telemetry_valid", 1) == 1;
                snap.cap = o.optInt("cap", -1);
                snap.tempDeciC = o.optInt("temp_d", -9999);
                snap.apTempDeciC = o.optInt("ap_temp_d", 0);
                snap.vbatUv = o.optLong("vbat_uv", 0L);
                snap.compatLevel = o.optString("compat_level", SafetyManager.COMPAT_VERIFIED);
                SafetyManager.SafetyReport rep = SafetyManager.evaluate(snap);
                SafetyManager.ActionDecision dec = ProfileEngine.checkSafety(rep, p);
                if (!dec.allowed) {
                    return "{\"ok\":false,\"error\":" + SafetyManager.jsonQuote(dec.reason) + "}";
                }
            } catch (Exception ignored) {}

            String cmd = CTRL + " apply-profile " + p.id + " user " + p.priority + " "
                    + p.perfMode + " " + (p.wifiLl ? 1 : 0) + " " + (p.stayOn ? 3 : 0) + " "
                    + p.timeoutMs + " " + (p.autoBright ? 1 : 0) + " " + p.brightness + " "
                    + (p.nightLight ? 1 : 0) + " " + p.nightTemp + " " + (p.grayscale ? 1 : 0) + " "
                    + p.dpi + " " + p.chargeLimit + " " + p.chargeSpeed + " " + p.holdMode + " "
                    + (p.bypassForce ? 1 : 0);
            RootShell.Result res = RootShell.exec(cmd, 12);
            AudioDspService.apply(EdgeLinkService.this, p.audioProfile);
            return "{\"ok\":" + (res.ok() && !res.stdout.contains("ERR_")) + ",\"profile\":" + SafetyManager.jsonQuote(p.id) + "}";
        }

        @Override
        public String setDock(boolean enable, String role, boolean autoUsb) {
            RootShell.Result r = RootShell.exec(
                    CTRL + " dock " + (enable ? "on " : "off ") + role + " " + (autoUsb ? "1" : "0"), 10);
            return "{\"ok\":" + r.ok() + ",\"dock_on\":" + enable + ",\"role\":" + SafetyManager.jsonQuote(role) + "}";
        }

        @Override
        public String runStreamProbe(String targetIp) {
            RootShell.Result r = RootShell.exec(CTRL + " stream-probe" + (targetIp.isEmpty() ? "" : (" " + targetIp)), 12);
            return (r.ok() && r.stdout.startsWith("{")) ? r.stdout : "{\"error\":\"PROBE_FAILED\"}";
        }

        @Override
        public String launchApp(String target) {
            String[] pkgs = "artemis".equals(target)
                    ? new String[] { "com.limelight.noir", "com.limelight" }
                    : new String[] { "InfinityLoop1309.NewPipeEnhanced", "app.morphe.android.youtube", "com.google.android.youtube" };
            for (String pkg : pkgs) {
                Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
                if (i != null) {
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    return "{\"ok\":true,\"launched\":" + SafetyManager.jsonQuote(pkg) + "}";
                }
            }
            return "{\"ok\":false,\"error\":\"APP_NOT_INSTALLED\"}";
        }

        @Override
        public String getDiagnosticsJson() {
            String st = getStatusJson();
            RootShell.Result ev = RootShell.exec(CTRL + " events", 5);
            RootShell.Result ph = RootShell.exec(CTRL + " profile-history", 5);
            return "{\"status\":" + st
                    + ",\"events\":" + (ev.ok() && ev.stdout.startsWith("{") ? ev.stdout : "{\"events\":[]}")
                    + ",\"profileHistory\":" + (ph.ok() && ph.stdout.startsWith("{") ? ph.stdout : "{\"history\":[]}")
                    + "}";
        }
    };

    private List<ProfileEngine.Profile> loadProfilesFromApp() {
        File f = new File(getFilesDir(), "profiles.json");
        if (f.exists()) {
            try (FileInputStream fis = new FileInputStream(f); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
                List<ProfileEngine.Profile> list = ProfileEngine.fromJsonList(new String(bos.toByteArray(), StandardCharsets.UTF_8));
                if (!list.isEmpty()) return list;
            } catch (Exception ignored) {}
        }
        return ProfileEngine.defaultProfiles();
    }

    private static String readSmallFile(String path) {
        RootShell.Result r = RootShell.exec("cat " + path + " 2>/dev/null", 4);
        return r.ok() ? r.stdout : "";
    }
}
