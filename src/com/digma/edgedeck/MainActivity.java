package com.digma.edgedeck;

import com.digma.edgedeck.core.EdgeEventBus;
import com.digma.edgedeck.core.EdgePlatform;
import com.digma.edgedeck.hal.AdapterRegistry;
import com.digma.edgedeck.hal.HardwareAdapter;
import com.digma.edgedeck.link.EdgeLinkService;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.service.quicksettings.TileService;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import org.json.JSONArray;
import org.json.JSONObject;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String PREFS = "edge_deck_prefs";
    private static final String KEY_THEME = "theme";
    private static final String CTRL = "/data/adb/digma-tools/digma-ctrl";

    private WebView webView;
    private FrameLayout rootContainer;
    private volatile String pendingLaunchTab = "";
    private volatile SafetyManager.SafetyReport lastSafetyReport =
            SafetyManager.evaluate(null);
    private volatile long lastStatusTsMs = 0L;
    private final ExecutorService executor = Executors.newFixedThreadPool(3);
    private volatile boolean benchRunning = false;
    private EdgePlatform edgePlatform;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        rootContainer = new FrameLayout(this);
        webView = new WebView(this);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);

        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setGeolocationEnabled(false);
        ws.setAllowFileAccessFromFileURLs(false);
        ws.setAllowUniversalAccessFromFileURLs(false);
        ws.setBuiltInZoomControls(false);
        ws.setSupportZoom(false);
        ws.setTextZoom(100);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = (request != null && request.getUrl() != null) ? request.getUrl().toString() : "";
                return !SafetyManager.isAllowedWebUrl(url);
            }
        });
        webView.addJavascriptInterface(new EdgeBridge(), "EdgeBridge");

        rootContainer.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        rootContainer.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets sys = insets.getInsets(WindowInsets.Type.systemBars());
                v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
            } else {
                v.setPadding(
                        insets.getSystemWindowInsetLeft(),
                        insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(),
                        insets.getSystemWindowInsetBottom());
            }
            return insets;
        });

        setContentView(rootContainer);

        Window win = getWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            win.setDecorFitsSystemWindows(false);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            win.setStatusBarContrastEnforced(false);
            win.setNavigationBarContrastEnforced(false);
        }

        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        handleIntentExtras(getIntent(), sp);
        applySystemBars(sp.getString(KEY_THEME, "dark"));

        // Restore active DSP profile if user had one enabled earlier
        String savedAudio = AudioDspService.getCurrentProfile(this);
        if (!"off".equals(savedAudio) && !AudioDspService.isEngineActive()) {
            AudioDspService.apply(this, savedAudio);
        }
        if (EdgeLinkService.isEnabledPref(this) && !EdgeLinkService.isRunning()) {
            Intent svc = new Intent(this, EdgeLinkService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc);
            else startService(svc);
        }

        HardwareAdapter.DeviceIdentity id = new HardwareAdapter.DeviceIdentity();
        id.model = Build.MODEL != null ? Build.MODEL : "";
        id.manufacturer = Build.MANUFACTURER != null ? Build.MANUFACTURER : "";
        id.board = Build.BOARD != null ? Build.BOARD : "";
        id.hardware = Build.HARDWARE != null ? Build.HARDWARE : "";
        id.firmwareId = Build.DISPLAY != null ? Build.DISPLAY : "";
        id.platform = Build.HARDWARE != null ? Build.HARDWARE : "";
        id.sdkInt = Build.VERSION.SDK_INT;
        edgePlatform = new EdgePlatform(new AdapterRegistry(), id, new HardwareAdapter.CommandRunner() {
            @Override
            public String readNode(String path) {
                RootShell.Result r = RootShell.exec("cat " + path + " 2>/dev/null", 3);
                return r.ok() ? r.stdout.trim() : "";
            }

            @Override
            public boolean writeNode(String path, String value) {
                String safeVal = value.replace("'", "");
                RootShell.Result r = RootShell.exec("printf '%s\\n' '" + safeVal + "' > " + path, 3);
                return r.ok();
            }
        });

        webView.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        handleIntentExtras(intent, sp);
    }

    private void handleIntentExtras(Intent intent, SharedPreferences sp) {
        if (intent == null) return;
        String reqTheme = intent.getStringExtra("set_theme");
        if (SafetyManager.isAllowedTheme(reqTheme)) {
            sp.edit().putString(KEY_THEME, reqTheme).apply();
            applySystemBars(reqTheme);
            if (webView != null) {
                final String t = reqTheme;
                runOnUiThread(() -> webView.evaluateJavascript("window.applyTheme && window.applyTheme('" + t + "')", null));
            }
        }
        String reqTab = intent.getStringExtra("set_tab");
        if (SafetyManager.isAllowedTab(reqTab) || "recorder".equals(reqTab)) {
            pendingLaunchTab = reqTab;
            if (webView != null) {
                final String tab = reqTab;
                runOnUiThread(() -> webView.evaluateJavascript("window.switchTab && window.switchTab('" + tab + "')", null));
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
            webView.resumeTimers();
            webView.evaluateJavascript("window.onNativeResume && window.onNativeResume()", null);
        }
    }

    @Override
    protected void onPause() {
        if (webView != null) {
            webView.evaluateJavascript("window.onNativePause && window.onNativePause()", null);
            webView.onPause();
            webView.pauseTimers();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }

    private void applySystemBars(String theme) {
        final boolean dark = !"light".equals(theme);
        final int bg = Color.parseColor(dark ? "#06080C" : "#DFE4EB");
        runOnUiThread(() -> {
            rootContainer.setBackgroundColor(bg);
            webView.setBackgroundColor(bg);
            Window window = getWindow();
            window.getDecorView().setBackgroundColor(bg);
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION
                    | WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.setStatusBarContrastEnforced(false);
                window.setNavigationBarContrastEnforced(false);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowInsetsController ctrl = window.getInsetsController();
                if (ctrl != null) {
                    int flags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    ctrl.setSystemBarsAppearance(dark ? 0 : flags, flags);
                }
            } else {
                View decor = window.getDecorView();
                int vis = decor.getSystemUiVisibility();
                int mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                decor.setSystemUiVisibility(dark ? (vis & ~mask) : (vis | mask));
            }
        });
    }

    private void refreshQuickTiles() {
        try {
            TileService.requestListeningState(this, new ComponentName(this, MonitorTileService.class));
            TileService.requestListeningState(this, new ComponentName(this, GamingTileService.class));
            TileService.requestListeningState(this, new ComponentName(this, ChargeLimitTileService.class));
            TileService.requestListeningState(this, new ComponentName(this, AudioDspTileService.class));
        } catch (Exception ignored) {}
    }

    private void dispatchJs(String callbackName, String jsonPayload) {
        if (callbackName == null || !callbackName.matches("[a-zA-Z0-9_]+")) return;
        final String script = "window." + callbackName + " && window." + callbackName + "(" + JSONObject.quote(jsonPayload) + ");";
        runOnUiThread(() -> {
            if (webView != null) {
                webView.evaluateJavascript(script, null);
            }
        });
    }

    private int readGlobalInt(String key, int def) {
        try { return Settings.Global.getInt(getContentResolver(), key, def); }
        catch (Exception e) { return def; }
    }

    private int readSystemInt(String key, int def) {
        try { return Settings.System.getInt(getContentResolver(), key, def); }
        catch (Exception e) { return def; }
    }

    private int readSecureInt(String key, int def) {
        try { return Settings.Secure.getInt(getContentResolver(), key, def); }
        catch (Exception e) { return def; }
    }

    public static SafetyManager.SafetyReport evaluateSafetyFromJson(JSONObject obj) {
        SafetyManager.TelemetrySnapshot snap = new SafetyManager.TelemetrySnapshot();
        snap.root = obj != null && obj.optBoolean("root", false);
        snap.telemetryValid = obj != null && obj.optInt("telemetry_valid", 1) == 1;
        snap.cap = obj != null ? obj.optInt("cap", -1) : -1;
        snap.tempDeciC = obj != null ? obj.optInt("temp_d", -9999) : -9999;
        snap.apTempDeciC = obj != null ? obj.optInt("ap_temp_d", 0) : 0;
        snap.vbatUv = obj != null ? obj.optLong("vbat_uv", 0L) : 0L;
        snap.usbOnline = obj != null && obj.optInt("usb_online", 0) == 1;
        snap.limitEnabled = obj != null && obj.optInt("limit_enabled", 0) == 1;
        snap.bypassForce = obj != null && obj.optInt("bypass_force", 0) == 1;
        snap.daemonAlive = obj != null && obj.optInt("daemon_alive", 0) == 1;
        snap.heartbeatAgeSec = obj != null ? obj.optInt("hb_age_sec", 0) : 0;
        snap.verifyOk = obj == null || obj.optInt("verify_ok", 1) == 1;
        snap.verifyErr = obj != null ? obj.optString("verify_err", "") : "";
        snap.compatLevel = obj != null ? obj.optString("compat_level", SafetyManager.COMPAT_VERIFIED) : SafetyManager.COMPAT_UNSUPPORTED;
        snap.conflictsCsv = obj != null ? obj.optString("conflicts", "") : "";
        snap.duraspeedOn = obj != null && "1".equals(obj.optString("duraspeed_on", "0"));
        snap.baselineCaptured = obj != null && obj.optInt("baseline_ok", 1) == 1;
        return SafetyManager.evaluate(snap);
    }

    private String fetchJsonStatus() {
        return fetchJsonStatus(null);
    }

    private String fetchJsonStatus(String blockedMessage) {
        RootShell.Result r = RootShell.exec(CTRL + " json-fast", 8);
        try {
            JSONObject obj;
            if (r.ok() && r.stdout.startsWith("{")) {
                obj = new JSONObject(r.stdout);
            } else {
                obj = new JSONObject();
                obj.put("root", false);
                obj.put("telemetry_valid", 0);
                obj.put("error", r.stderr.isEmpty() ? "Нет root-доступа (разрешите Edge Deck в Magisk)" : r.stderr);
            }
            SafetyManager.SafetyReport rep = evaluateSafetyFromJson(obj);
            lastSafetyReport = rep;
            if (r.ok()) lastStatusTsMs = System.currentTimeMillis();
            obj.put("safety_level", rep.level);
            obj.put("safe_fallback", rep.safeFallback ? 1 : 0);
            obj.put("telemetry_valid", rep.telemetryValid ? 1 : 0);
            obj.put("thermal_override", rep.thermalOverride ? 1 : 0);
            obj.put("thermal_throttled", rep.thermalThrottled ? 1 : 0);
            obj.put("watchdog_stale", rep.watchdogStale ? 1 : 0);
            obj.put("safety_reason", rep.reason);
            if (blockedMessage != null && !blockedMessage.isEmpty()) {
                obj.put("safety_blocked", blockedMessage);
            }

            int stayOn = readGlobalInt(Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 0);
            int timeoutMs = readSystemInt(Settings.System.SCREEN_OFF_TIMEOUT, 60000);
            int nightL = readSecureInt("night_display_activated", 0);
            int nightTemp = readSecureInt("night_display_color_temperature", 2850);
            int autoB = readSystemInt(Settings.System.SCREEN_BRIGHTNESS_MODE, 0);
            int bright = readSystemInt(Settings.System.SCREEN_BRIGHTNESS, 128);
            int autoRot = readSystemInt(Settings.System.ACCELEROMETER_ROTATION, 1);
            int userRot = readSystemInt(Settings.System.USER_ROTATION, 0);
            int grayscale = readSecureInt("accessibility_display_daltonizer_enabled", 0);
            int extraDim = readSecureInt("reduce_bright_colors_activated", 0);
            int extraDimLvl = readSecureInt("reduce_bright_colors_level", 50);
            int zen = readGlobalInt("zen_mode", 0);
            int dpi = getResources().getDisplayMetrics().densityDpi;
            obj.put("stay_on", stayOn);
            obj.put("timeout_ms", timeoutMs);
            obj.put("night_light", nightL);
            obj.put("night_temp", nightTemp);
            obj.put("auto_bright", autoB);
            obj.put("brightness", bright);
            obj.put("auto_rotate", autoRot);
            obj.put("user_rotation", userRot);
            obj.put("grayscale", grayscale);
            obj.put("extra_dim", extraDim);
            obj.put("extra_dim_level", extraDimLvl);
            obj.put("dnd", zen);
            obj.put("dpi", dpi);
            if (obj.optString("preset", "").isEmpty()) {
                if (obj.optInt("bypass_force", 0) == 1) obj.put("preset", "gaming");
                else if (stayOn == 3) obj.put("preset", "monitor");
                else if (obj.optInt("limit_enabled", 1) == 0) obj.put("preset", "travel");
                else if (timeoutMs == 300000) obj.put("preset", "media");
                else obj.put("preset", "night");
            }
            obj.put("audio_profile", AudioDspService.getCurrentProfile(this));
            obj.put("audio_active", AudioDspService.isEngineActive() ? 1 : 0);
            obj.put("audio_error", AudioDspService.getLastError());
            obj.put("audio_out_mode", AudioDspService.getOutputMode(this));
            obj.put("audio_custom_bands", AudioDspService.getCustomBandsCsv(this));
            if (edgePlatform != null) {
                HardwareAdapter ad = edgePlatform.adapter();
                obj.put("adapter_id", ad.id());
                obj.put("adapter_name", ad.displayName());
                obj.put("adapter_soc", ad.socFamily());
                obj.put("adapter_compat", ad.compatLevel(edgePlatform.identity()));
            }
            return obj.toString();
        } catch (Exception e) {
            return "{\"root\":false,\"error\":\"Status parse error\"}";
        }
    }

    private static String readFileUtf8(File f) {
        if (f == null || !f.exists()) return "";
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private static void writeFileUtf8(File f, String content) {
        if (f == null) return;
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    private List<ProfileEngine.Profile> loadProfiles() {
        String raw = readFileUtf8(new File(getFilesDir(), "profiles.json"));
        if (!raw.isEmpty()) {
            try {
                List<ProfileEngine.Profile> list = ProfileEngine.fromJsonList(raw);
                if (!list.isEmpty()) return list;
            } catch (Exception ignored) {}
        }
        List<ProfileEngine.Profile> defs = ProfileEngine.defaultProfiles();
        saveProfiles(defs);
        return defs;
    }

    private void saveProfiles(List<ProfileEngine.Profile> list) {
        writeFileUtf8(new File(getFilesDir(), "profiles.json"), ProfileEngine.toJsonArray(list));
        // Sync flat TSV copy for background daemon AutomationEngine
        StringBuilder tsv = new StringBuilder();
        for (ProfileEngine.Profile p : list) {
            tsv.append(p.id).append('\t')
               .append(p.perfMode).append('\t')
               .append(p.wifiLl ? 1 : 0).append('\t')
               .append(p.stayOn ? 3 : 0).append('\t')
               .append(p.timeoutMs).append('\t')
               .append(p.autoBright ? 1 : 0).append('\t')
               .append(p.brightness).append('\t')
               .append(p.nightLight ? 1 : 0).append('\t')
               .append(p.nightTemp).append('\t')
               .append(p.grayscale ? 1 : 0).append('\t')
               .append(p.dpi).append('\t')
               .append(p.chargeLimit).append('\t')
               .append(p.chargeSpeed).append('\t')
               .append(p.holdMode).append('\t')
               .append(p.bypassForce ? 1 : 0).append('\t')
               .append(p.audioProfile).append('\n');
        }
        String b64 = Base64.encodeToString(tsv.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        RootShell.exec("echo " + b64 + " | base64 -d > /data/adb/digma-tools/profiles_eval.tsv", 5);
    }

    private List<AutomationEngine.Rule> loadRules() {
        String raw = readFileUtf8(new File(getFilesDir(), "rules.json"));
        if (!raw.isEmpty()) {
            try {
                return AutomationEngine.fromJsonList(raw);
            } catch (Exception ignored) {}
        }
        List<AutomationEngine.Rule> defs = AutomationEngine.defaultRules();
        saveRules(defs);
        return defs;
    }

    private void saveRules(List<AutomationEngine.Rule> list) {
        writeFileUtf8(new File(getFilesDir(), "rules.json"), AutomationEngine.toJsonArray(list));
        String tsv = AutomationEngine.toTsvRules(list);
        String b64 = Base64.encodeToString(tsv.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        RootShell.exec("echo " + b64 + " | base64 -d > /data/adb/digma-tools/rules_eval.tsv", 5);
    }

    private List<StreamLab.ProbeSample> loadStreamSessions() {
        String raw = readFileUtf8(new File(getFilesDir(), "stream_sessions.json"));
        if (!raw.isEmpty()) {
            try { return StreamLab.sessionsFromJson(raw); } catch (Exception ignored) {}
        }
        return new ArrayList<>();
    }

    private void saveStreamSessions(List<StreamLab.ProbeSample> list) {
        while (list.size() > 30) list.remove(0);
        writeFileUtf8(new File(getFilesDir(), "stream_sessions.json"), StreamLab.sessionsToJson(list));
    }

    private List<BenchmarkLab.BenchRun> loadBenchRuns() {
        String raw = readFileUtf8(new File(getFilesDir(), "bench_runs.json"));
        if (!raw.isEmpty()) {
            try { return BenchmarkLab.runsFromJson(raw); } catch (Exception ignored) {}
        }
        return new ArrayList<>();
    }

    private void saveBenchRuns(List<BenchmarkLab.BenchRun> list) {
        while (list.size() > 20) list.remove(0);
        writeFileUtf8(new File(getFilesDir(), "bench_runs.json"), BenchmarkLab.runsToJson(list));
    }

    private static Double optJsonDouble(JSONObject o, String k) {
        if (o == null || o.isNull(k)) return null;
        double d = o.optDouble(k, Double.NaN);
        return Double.isNaN(d) ? null : d;
    }

    private String runStreamProbeSync(String targetIp, boolean saveSession, String modeTag) {
        String cleanIp = SafetyManager.sanitizePingHost(targetIp);
        RootShell.Result r = RootShell.exec(CTRL + " stream-probe" + (cleanIp.isEmpty() ? "" : (" " + cleanIp)), 12);
        StreamLab.ProbeSample cur = null;
        List<StreamLab.CodecStat> codecs = new ArrayList<>();
        StreamLab.GfxStat gfx = null;
        try {
            if (r.ok() && r.stdout.startsWith("{")) {
                JSONObject o = new JSONObject(r.stdout);
                cur = new StreamLab.ProbeSample();
                cur.tsEpoch = o.optLong("ts", System.currentTimeMillis() / 1000L);
                cur.targetIp = o.optString("targetIp", "");
                cur.ssid = o.optString("ssid", "");
                cur.wifiStd = o.optInt("wifiStd", 0);
                int rssi = o.optInt("rssi", -999);
                cur.rssiDbm = (rssi > -150 && rssi < 0) ? rssi : null;
                cur.freqMhz = o.optInt("freqMhz", 0);
                int link = o.optInt("linkMbps", 0);
                cur.linkMbps = link > 0 ? link : null;
                int txm = o.optInt("txMaxMbps", 0);
                cur.txMaxMbps = txm > 0 ? txm : null;
                int rxm = o.optInt("rxMbps", 0);
                cur.rxMbps = rxm > 0 ? rxm : null;
                cur.txPackets = o.optLong("txPackets", 0);
                cur.txRetried = o.optLong("txRetried", 0);
                cur.txLost = o.optLong("txLost", 0);
                cur.wifiTempDeciC = o.optInt("wifiTempDeciC", 0);
                cur.wifiLl = o.optBoolean("wifiLl", false);
                cur.duraspeedOn = o.optBoolean("duraspeedOn", false);
                cur.modeTag = ("stock".equals(modeTag) || "ll".equals(modeTag)) ? modeTag : (cur.wifiLl ? "ll" : "stock");
                cur.pingMinMs = optJsonDouble(o, "pingMinMs");
                cur.pingAvgMs = optJsonDouble(o, "pingAvgMs");
                cur.pingMaxMs = optJsonDouble(o, "pingMaxMs");
                cur.jitterMs = optJsonDouble(o, "jitterMs");
                cur.lossPct = optJsonDouble(o, "lossPct");
                StreamLab.resolveBandAndChannel(cur);

                JSONArray cArr = o.optJSONArray("codecs");
                if (cArr != null) {
                    for (int i = 0; i < cArr.length(); i++) {
                        JSONObject co = cArr.optJSONObject(i);
                        if (co == null) continue;
                        StreamLab.CodecStat cs = new StreamLab.CodecStat();
                        cs.codec = co.optString("codec", "");
                        cs.mime = co.optString("mime", "");
                        cs.width = co.optInt("width", 0);
                        cs.height = co.optInt("height", 0);
                        cs.latAvgMs = co.optDouble("latAvgMs", 0);
                        cs.latMinMs = co.optDouble("latMinMs", 0);
                        cs.latMaxMs = co.optDouble("latMaxMs", 0);
                        cs.frames = co.optLong("frames", 0);
                        cs.lowLatencyOn = co.optBoolean("lowLatencyOn", false);
                        cs.durationSec = co.optInt("durationSec", 0);
                        codecs.add(cs);
                    }
                }
                JSONObject go = o.optJSONObject("gfx");
                if (go != null) {
                    gfx = new StreamLab.GfxStat();
                    gfx.pkg = go.optString("pkg", "");
                    gfx.totalFrames = go.optInt("totalFrames", 0);
                    gfx.jankyFrames = go.optInt("jankyFrames", 0);
                    gfx.jankyPct = go.optDouble("jankyPct", 0);
                    gfx.p50Ms = go.isNull("p50Ms") ? null : go.optInt("p50Ms");
                    gfx.p90Ms = go.isNull("p90Ms") ? null : go.optInt("p90Ms");
                    gfx.p95Ms = go.isNull("p95Ms") ? null : go.optInt("p95Ms");
                    gfx.p99Ms = go.isNull("p99Ms") ? null : go.optInt("p99Ms");
                    gfx.missedVsync = go.optInt("missedVsync", 0);
                }
            }
        } catch (Exception ignored) {}

        List<StreamLab.ProbeSample> history = loadStreamSessions();
        if (saveSession && cur != null && cur.rssiDbm != null) {
            history.add(cur);
            saveStreamSessions(history);
        }
        return StreamLab.buildUiBundleJson(cur, codecs, gfx, history);
    }

    private ProfileEngine.CurrentState readCurrentStateFromObj(JSONObject obj) {
        ProfileEngine.CurrentState cur = new ProfileEngine.CurrentState();
        cur.preset = obj.optString("preset", "");
        cur.perfMode = obj.optString("perf_mode", "eco");
        cur.wifiLl = obj.optInt("wifi_ll", 0) == 1;
        cur.stayOn = obj.optInt("stay_on", 0) == 3;
        cur.timeoutMs = obj.optInt("timeout_ms", 60000);
        cur.autoBright = obj.optInt("auto_bright", 0) == 1;
        cur.brightness = obj.optInt("brightness", 128);
        cur.nightLight = obj.optInt("night_light", 0) == 1;
        cur.nightTemp = obj.optInt("night_temp", 2850);
        cur.grayscale = obj.optInt("grayscale", 0) == 1;
        cur.dpi = obj.optInt("dpi", 280);
        cur.bypassForce = obj.optInt("bypass_force", 0) == 1;
        cur.chargeLimit = obj.optInt("limit_enabled", 0) == 1 ? obj.optInt("stop_pct", 80) : 100;
        cur.chargeSpeed = obj.optString("charge_speed", "fast");
        cur.holdMode = obj.optString("hold_mode", "power_path");
        cur.audioProfile = obj.optString("audio_profile", "off");
        return cur;
    }

    private String applyProfileAtomic(ProfileEngine.Profile p, String source) {
        if (lastStatusTsMs == 0L || (System.currentTimeMillis() - lastStatusTsMs) > 8000L) {
            fetchJsonStatus(null);
        }
        SafetyManager.ActionDecision dec = ProfileEngine.checkSafety(lastSafetyReport, p);
        if (!dec.allowed) {
            return fetchJsonStatus(dec.reason);
        }
        String cmd = String.format(Locale.US,
                "%s apply-profile %s %s %d %s %d %d %d %d %d %d %d %d %d %d %s %s %d",
                CTRL, p.id, source, p.priority, p.perfMode, p.wifiLl ? 1 : 0, p.stayOn ? 3 : 0,
                p.timeoutMs, p.autoBright ? 1 : 0, p.brightness, p.nightLight ? 1 : 0, p.nightTemp,
                p.grayscale ? 1 : 0, p.dpi, p.chargeLimit, p.chargeSpeed, p.holdMode, p.bypassForce ? 1 : 0);
        RootShell.Result r = RootShell.exec(cmd, 12);
        if (!r.ok()) {
            return fetchJsonStatus("Атомарный откат профиля («" + p.name + "»): ошибка записи HAL");
        }
        AudioDspService.apply(MainActivity.this, p.audioProfile);
        refreshQuickTiles();
        return fetchJsonStatus();
    }

    private boolean launchFirstAvailable(String[] pkgs) {
        for (String pkg : pkgs) {
            Intent intent = getPackageManager().getLaunchIntentForPackage(pkg);
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
                return true;
            }
        }
        return false;
    }

    public final class EdgeBridge {
        @JavascriptInterface
        public String consumeLaunchTab() {
            String t = pendingLaunchTab;
            pendingLaunchTab = "";
            return t != null ? t : "";
        }

        @JavascriptInterface
        public String getSavedTheme() {
            return getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_THEME, "dark");
        }

        @JavascriptInterface
        public void setTheme(String theme) {
            String clean = "light".equals(theme) ? "light" : "dark";
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_THEME, clean).apply();
            applySystemBars(clean);
        }

        @JavascriptInterface
        public void getStatus(String callback) {
            executor.execute(() -> dispatchJs(callback, fetchJsonStatus()));
        }

        @JavascriptInterface
        public void getLoadStats(String callback) {
            executor.execute(() -> {
                RootShell.Result r = RootShell.exec(CTRL + " json-load", 8);
                if (r.ok() && r.stdout.startsWith("{")) {
                    dispatchJs(callback, r.stdout);
                } else {
                    dispatchJs(callback, "{\"error\":true}");
                }
            });
        }

        @JavascriptInterface
        public void getSafetyReport(String callback) {
            executor.execute(() -> {
                fetchJsonStatus(null);
                dispatchJs(callback, lastSafetyReport.toJson());
            });
        }

        @JavascriptInterface
        public void getRecorderData(long windowSec, String callback) {
            final long win = Math.max(900L, Math.min(604800L, windowSec));
            executor.execute(() -> {
                long nowSec = System.currentTimeMillis() / 1000L;
                long since = Math.max(0L, nowSec - win);
                RootShell.Result dump = RootShell.exec(CTRL + " recorder-dump " + since, 10);
                RootShell.Result bat = RootShell.exec(CTRL + " battery-health", 5);
                String rawSamples = "";
                String rawAnoms = "";
                if (dump.ok() && dump.stdout != null) {
                    int sIdx = dump.stdout.indexOf("===SAMPLES===");
                    int aIdx = dump.stdout.indexOf("===ANOMALIES===");
                    if (sIdx >= 0 && aIdx > sIdx) {
                        rawSamples = dump.stdout.substring(sIdx + 13, aIdx);
                        rawAnoms = dump.stdout.substring(aIdx + 15);
                    } else {
                        rawSamples = dump.stdout;
                    }
                }
                List<FlightRecorder.Sample> samples = FlightRecorder.parseCsvRecords(rawSamples);
                List<FlightRecorder.Anomaly> logged = FlightRecorder.parseAnomalies(rawAnoms);
                FlightRecorder.BatteryHwInfo hw = FlightRecorder.parseBatteryHwInfo(bat.ok() ? bat.stdout : "");
                FlightRecorder.WindowResult res = FlightRecorder.queryWindow(
                        samples, logged, hw, nowSec, win, FlightRecorder.DEFAULT_MAX_POINTS);
                dispatchJs(callback, FlightRecorder.toJsonResponse(res));
            });
        }

        @JavascriptInterface
        public void exportRecorder(long windowSec, String format, String callback) {
            final long win = Math.max(900L, Math.min(604800L, windowSec));
            final boolean asJson = "json".equalsIgnoreCase(format);
            executor.execute(() -> {
                try {
                    long nowSec = System.currentTimeMillis() / 1000L;
                    long since = Math.max(0L, nowSec - win);
                    RootShell.Result dump = RootShell.exec(CTRL + " recorder-dump " + since, 10);
                    RootShell.Result bat = RootShell.exec(CTRL + " battery-health", 5);
                    String rawSamples = "";
                    String rawAnoms = "";
                    if (dump.ok() && dump.stdout != null) {
                        int sIdx = dump.stdout.indexOf("===SAMPLES===");
                        int aIdx = dump.stdout.indexOf("===ANOMALIES===");
                        if (sIdx >= 0 && aIdx > sIdx) {
                            rawSamples = dump.stdout.substring(sIdx + 13, aIdx);
                            rawAnoms = dump.stdout.substring(aIdx + 15);
                        } else {
                            rawSamples = dump.stdout;
                        }
                    }
                    List<FlightRecorder.Sample> samples = FlightRecorder.parseCsvRecords(rawSamples);
                    List<FlightRecorder.Anomaly> logged = FlightRecorder.parseAnomalies(rawAnoms);
                    FlightRecorder.BatteryHwInfo hw = FlightRecorder.parseBatteryHwInfo(bat.ok() ? bat.stdout : "");
                    FlightRecorder.WindowResult res = FlightRecorder.queryWindow(
                            samples, logged, hw, nowSec, win, FlightRecorder.DEFAULT_MAX_POINTS);

                    String payload = asJson ? FlightRecorder.toJsonResponse(res) : FlightRecorder.toCsvExport(samples);
                    String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
                    String ext = asJson ? "json" : "csv";
                    File dir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS);
                    if (dir == null) dir = getFilesDir();
                    File out = new File(dir, "EdgeDeck_Recorder_" + stamp + "." + ext);
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        fos.write(payload.getBytes(StandardCharsets.UTF_8));
                    }
                    String resp = "{\"ok\":true,\"path\":" + SafetyManager.jsonQuote(out.getAbsolutePath())
                            + ",\"bytes\":" + payload.length()
                            + ",\"rows\":" + samples.size() + "}";
                    dispatchJs(callback, resp);
                } catch (Exception e) {
                    dispatchJs(callback, "{\"ok\":false,\"error\":" + SafetyManager.jsonQuote(String.valueOf(e.getMessage())) + "}");
                }
            });
        }

        @JavascriptInterface
        public void getProfiles(String callback) {
            executor.execute(() -> dispatchJs(callback, ProfileEngine.toJsonArray(loadProfiles())));
        }

        @JavascriptInterface
        public void saveProfile(String jsonProfile, String callback) {
            executor.execute(() -> {
                try {
                    ProfileEngine.Profile p = ProfileEngine.fromJsonObject(jsonProfile);
                    List<ProfileEngine.Profile> list = ProfileEngine.upsert(loadProfiles(), p);
                    saveProfiles(list);
                    dispatchJs(callback, ProfileEngine.toJsonArray(list));
                } catch (Exception e) {
                    dispatchJs(callback, ProfileEngine.toJsonArray(loadProfiles()));
                }
            });
        }

        @JavascriptInterface
        public void cloneProfile(String sourceId, String newName, String callback) {
            executor.execute(() -> {
                List<ProfileEngine.Profile> list = loadProfiles();
                ProfileEngine.Profile cloned = ProfileEngine.cloneProfile(list, sourceId, newName);
                if (cloned != null) {
                    list.add(cloned);
                    saveProfiles(list);
                }
                dispatchJs(callback, ProfileEngine.toJsonArray(list));
            });
        }

        @JavascriptInterface
        public void deleteProfile(String id, String callback) {
            executor.execute(() -> {
                List<ProfileEngine.Profile> list = loadProfiles();
                if (ProfileEngine.deleteProfile(list, id)) {
                    saveProfiles(list);
                }
                dispatchJs(callback, ProfileEngine.toJsonArray(list));
            });
        }

        @JavascriptInterface
        public void resetBuiltinProfile(String id, String callback) {
            executor.execute(() -> {
                List<ProfileEngine.Profile> list = loadProfiles();
                if (ProfileEngine.resetBuiltin(list, id)) {
                    saveProfiles(list);
                }
                dispatchJs(callback, ProfileEngine.toJsonArray(list));
            });
        }

        @JavascriptInterface
        public void importProfiles(String jsonText, String callback) {
            executor.execute(() -> {
                try {
                    List<ProfileEngine.Profile> list = loadProfiles();
                    String trimmed = jsonText != null ? jsonText.trim() : "";
                    if (trimmed.startsWith("[")) {
                        for (ProfileEngine.Profile imp : ProfileEngine.fromJsonList(trimmed)) {
                            list = ProfileEngine.upsert(list, imp);
                        }
                    } else if (trimmed.startsWith("{")) {
                        list = ProfileEngine.upsert(list, ProfileEngine.fromJsonObject(trimmed));
                    }
                    saveProfiles(list);
                    dispatchJs(callback, "{\"ok\":true,\"profiles\":" + ProfileEngine.toJsonArray(list) + "}");
                } catch (Exception e) {
                    dispatchJs(callback, "{\"ok\":false,\"error\":" + SafetyManager.jsonQuote(String.valueOf(e.getMessage())) + "}");
                }
            });
        }

        @JavascriptInterface
        public void previewProfile(String id, String callback) {
            executor.execute(() -> {
                try {
                    ProfileEngine.Profile target = ProfileEngine.findById(loadProfiles(), id);
                    if (target == null) {
                        dispatchJs(callback, "{\"diffs\":[\"Профиль не найден\"]}");
                        return;
                    }
                    String statusJson = fetchJsonStatus();
                    ProfileEngine.CurrentState cur = readCurrentStateFromObj(new JSONObject(statusJson));
                    List<String> diffs = ProfileEngine.previewDiff(cur, target);
                    StringBuilder sb = new StringBuilder("{\"id\":");
                    sb.append(SafetyManager.jsonQuote(target.id)).append(",\"diffs\":[");
                    for (int i = 0; i < diffs.size(); i++) {
                        if (i > 0) sb.append(',');
                        sb.append(SafetyManager.jsonQuote(diffs.get(i)));
                    }
                    sb.append("]}");
                    dispatchJs(callback, sb.toString());
                } catch (Exception e) {
                    dispatchJs(callback, "{\"diffs\":[\"Ошибка расчёта diff\"]}");
                }
            });
        }

        @JavascriptInterface
        public void applyProfileById(String id, String callback) {
            executor.execute(() -> {
                ProfileEngine.Profile target = ProfileEngine.findById(loadProfiles(), id);
                if (target == null) {
                    dispatchJs(callback, fetchJsonStatus("Профиль не найден"));
                    return;
                }
                dispatchJs(callback, applyProfileAtomic(target, ProfileEngine.SOURCE_USER));
            });
        }

        @JavascriptInterface
        public void getProfileHistory(String callback) {
            executor.execute(() -> {
                RootShell.Result r = RootShell.exec(CTRL + " profile-history", 6);
                dispatchJs(callback, (r.ok() && r.stdout.startsWith("{")) ? r.stdout : "{\"history\":[]}");
            });
        }

        @JavascriptInterface
        public void getRules(String callback) {
            executor.execute(() -> dispatchJs(callback, AutomationEngine.toJsonArray(loadRules())));
        }

        @JavascriptInterface
        public void saveRule(String jsonRule, String callback) {
            executor.execute(() -> {
                try {
                    AutomationEngine.Rule nr = AutomationEngine.fromJsonObject(jsonRule);
                    List<AutomationEngine.Rule> list = loadRules();
                    boolean replaced = false;
                    for (int i = 0; i < list.size(); i++) {
                        if (list.get(i).id.equals(nr.id)) {
                            list.set(i, nr);
                            replaced = true;
                            break;
                        }
                    }
                    if (!replaced) list.add(nr);
                    saveRules(list);
                    dispatchJs(callback, AutomationEngine.toJsonArray(list));
                } catch (Exception e) {
                    dispatchJs(callback, AutomationEngine.toJsonArray(loadRules()));
                }
            });
        }

        @JavascriptInterface
        public void deleteRule(String id, String callback) {
            executor.execute(() -> {
                List<AutomationEngine.Rule> list = loadRules();
                for (int i = 0; i < list.size(); i++) {
                    if (list.get(i).id.equals(id)) {
                        list.remove(i);
                        break;
                    }
                }
                saveRules(list);
                dispatchJs(callback, AutomationEngine.toJsonArray(list));
            });
        }

        @JavascriptInterface
        public void testRulesDryRun(String callback) {
            executor.execute(() -> {
                RootShell.Result r = RootShell.exec(CTRL + " eval-context", 8);
                AutomationEngine.ContextState ctx = new AutomationEngine.ContextState();
                try {
                    if (r.ok() && r.stdout.startsWith("{")) {
                        JSONObject o = new JSONObject(r.stdout);
                        ctx.usbOnline = o.optInt("usb_online", 0) == 1;
                        ctx.batteryPct = o.optInt("cap", 50);
                        ctx.batTempDeciC = o.optInt("temp_d", 300);
                        ctx.apTempDeciC = o.optInt("ap_temp_d", 350);
                        ctx.screenOn = o.optInt("screen_on", 1) == 1;
                        ctx.minuteOfDay = o.optInt("minute_of_day", 720);
                        ctx.foregroundPkg = o.optString("fg_pkg", "");
                        ctx.wifiSsid = o.optString("wifi_ssid", "");
                        ctx.wifiConnected = o.optInt("wifi_connected", 0) == 1;
                        ctx.btConnected = o.optInt("bt_connected", 0) == 1;
                        ctx.extDisplayConnected = o.optInt("ext_disp", 0) == 1;
                    }
                } catch (Exception ignored) {}
                AutomationEngine.EvalResult res = AutomationEngine.evaluate(ctx, loadRules());
                String out = "{\"matched\":" + res.matchedRules.size()
                        + ",\"conflict\":" + res.conflictDetected
                        + ",\"winner\":" + SafetyManager.jsonQuote(res.winner != null ? res.winner.name : "")
                        + ",\"summary\":" + SafetyManager.jsonQuote(res.summary)
                        + "}";
                dispatchJs(callback, out);
            });
        }

        @JavascriptInterface
        public void setDockMode(boolean enable, String role, boolean autoOnUsb, String callback) {
            final String safeRole = ("gaming".equals(role) || "dashboard".equals(role)) ? role : "monitor";
            executor.execute(() -> {
                fetchJsonStatus(null);
                if (enable && lastSafetyReport.safeFallback) {
                    dispatchJs(callback, fetchJsonStatus("Док-режим заблокирован: ошибка датчиков"));
                    return;
                }
                RootShell.exec(CTRL + " dock " + (enable ? "on " : "off ") + safeRole + " " + (autoOnUsb ? "1" : "0"), 10);
                if (enable && "gaming".equals(safeRole)) {
                    AudioDspService.apply(MainActivity.this, "game");
                } else if (!enable) {
                    AudioDspService.apply(MainActivity.this, "off");
                }
                refreshQuickTiles();
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void applyPreset(String preset, String callback) {
            final String safe = SafetyManager.sanitizePreset(preset);
            if (safe.isEmpty()) return;
            executor.execute(() -> {
                ProfileEngine.Profile p = ProfileEngine.findById(loadProfiles(), safe);
                if (p != null) {
                    dispatchJs(callback, applyProfileAtomic(p, ProfileEngine.SOURCE_USER));
                    return;
                }
                // Fallback if builtin removed
                fetchJsonStatus(null);
                SafetyManager.ActionDecision dec = SafetyManager.canApplyPreset(lastSafetyReport, safe);
                if (!dec.allowed) {
                    dispatchJs(callback, fetchJsonStatus(dec.reason));
                    return;
                }
                RootShell.exec(CTRL + " preset " + safe, 10);
                refreshQuickTiles();
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setAudioProfile(String profile, String callback) {
            final String safe = SafetyManager.sanitizeAudioProfile(profile);
            if (safe.isEmpty()) return;
            executor.execute(() -> {
                AudioDspService.apply(MainActivity.this, safe);
                try { Thread.sleep(220); } catch (InterruptedException ignored) {}
                refreshQuickTiles();
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setCustomEq(String csvBands, String callback) {
            executor.execute(() -> {
                AudioDspService.setCustomBands(MainActivity.this, csvBands);
                try { Thread.sleep(200); } catch (InterruptedException ignored) {}
                refreshQuickTiles();
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setAudioOutputMode(String mode, String callback) {
            final String safe = "headphones".equals(mode) ? "headphones" : "speaker";
            executor.execute(() -> {
                AudioDspService.setOutputMode(MainActivity.this, safe);
                try { Thread.sleep(200); } catch (InterruptedException ignored) {}
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setChargeLimit(int pct, String callback) {
            if (!SafetyManager.isValidChargeLimit(pct)) return;
            final String cmd = (pct == 100)
                    ? (CTRL + " charge off")
                    : (CTRL + " charge on " + pct + " " + Math.max(50, pct - 10));
            executor.execute(() -> {
                fetchJsonStatus(null);
                SafetyManager.ActionDecision dec = SafetyManager.canSetChargeLimit(lastSafetyReport, pct);
                if (!dec.allowed) {
                    dispatchJs(callback, fetchJsonStatus(dec.reason));
                    return;
                }
                RootShell.exec(cmd, 10);
                refreshQuickTiles();
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setChargeSpeed(String speed, String callback) {
            final String safe = "gentle".equals(speed) ? "gentle" : "fast";
            executor.execute(() -> {
                fetchJsonStatus(null);
                SafetyManager.ActionDecision dec = SafetyManager.canSetChargeSpeed(lastSafetyReport, safe);
                if (!dec.allowed) {
                    dispatchJs(callback, fetchJsonStatus(dec.reason));
                    return;
                }
                RootShell.exec(CTRL + " charge-speed " + safe, 10);
                refreshQuickTiles();
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setHoldMode(String mode, String callback) {
            final String safe = "hard_pause".equals(mode) ? "hard_pause" : "power_path";
            executor.execute(() -> {
                fetchJsonStatus(null);
                SafetyManager.ActionDecision dec = SafetyManager.canSetHoldMode(lastSafetyReport, safe);
                if (!dec.allowed) {
                    dispatchJs(callback, fetchJsonStatus(dec.reason));
                    return;
                }
                RootShell.exec(CTRL + " hold-mode " + safe, 10);
                refreshQuickTiles();
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void resetUsbDrops(String callback) {
            executor.execute(() -> {
                RootShell.exec(CTRL + " reset-usb-drops", 8);
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setWifiLowLatency(boolean enable, String callback) {
            final String arg = enable ? "on" : "off";
            executor.execute(() -> {
                RootShell.exec(CTRL + " wifi-ll " + arg, 8);
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setDpi(int dpi, String callback) {
            if (!SafetyManager.isValidDpi(dpi)) return;
            executor.execute(() -> {
                RootShell.exec(CTRL + " dpi " + dpi, 10);
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setNightLight(boolean enable, String callback) {
            final String arg = enable ? "on" : "off";
            executor.execute(() -> {
                RootShell.exec(CTRL + " nightlight " + arg, 8);
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setAutoBright(boolean enable, String callback) {
            final String arg = enable ? "on" : "off";
            executor.execute(() -> {
                RootShell.exec(CTRL + " autobright " + arg, 8);
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setBrightness(int val, String callback) {
            final int clamped = SafetyManager.clampBrightness(val);
            executor.execute(() -> {
                RootShell.exec(CTRL + " brightness " + clamped, 8);
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setScreenTimeout(int ms, String callback) {
            if (!SafetyManager.isValidScreenTimeout(ms)) return;
            executor.execute(() -> {
                RootShell.exec(CTRL + " timeout " + ms, 8);
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setAutoRotate(boolean enable, String callback) {
            final String arg = enable ? "auto" : "landscape";
            executor.execute(() -> {
                RootShell.exec(CTRL + " rotation " + arg, 8);
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setGrayscale(boolean enable, String callback) {
            final String arg = enable ? "on" : "off";
            executor.execute(() -> {
                RootShell.exec(CTRL + " grayscale " + arg, 8);
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setExtraDim(boolean enable, int level, String callback) {
            final String arg = enable ? "on" : "off";
            final int clamped = SafetyManager.clampExtraDim(level);
            executor.execute(() -> {
                RootShell.exec(CTRL + " extra-dim " + arg + (enable ? (" " + clamped) : ""), 8);
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setNightTemp(int kelvin, String callback) {
            final int clamped = SafetyManager.clampNightTemp(kelvin);
            executor.execute(() -> {
                RootShell.exec(CTRL + " night-temp " + clamped, 8);
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setPerfMode(String mode, String callback) {
            final String safe = SafetyManager.sanitizePerfMode(mode);
            if (safe.isEmpty()) return;
            executor.execute(() -> {
                fetchJsonStatus(null);
                SafetyManager.ActionDecision dec = SafetyManager.canSetPerfMode(lastSafetyReport, safe);
                if (!dec.allowed) {
                    dispatchJs(callback, fetchJsonStatus(dec.reason));
                    return;
                }
                RootShell.exec(CTRL + " perf " + safe, 8);
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void setAutoRules(boolean wifiSleep, boolean appProfiles, boolean readerGray, boolean thermGuard, String callback) {
            final String cmd = CTRL + " auto-rules "
                    + (wifiSleep ? "1" : "0") + " "
                    + (appProfiles ? "1" : "0") + " "
                    + (readerGray ? "1" : "0") + " "
                    + (thermGuard ? "1" : "0");
            executor.execute(() -> {
                RootShell.exec(cmd, 8);
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void pingHost(String targetIp, String callback) {
            final String clean = SafetyManager.sanitizePingHost(targetIp);
            if (targetIp != null && !targetIp.trim().isEmpty() && clean.isEmpty()) {
                dispatchJs(callback, "{\"target\":\"\",\"avg_ms\":0,\"jitter_ms\":0,\"loss_pct\":100,\"error\":\"Invalid host\"}");
                return;
            }
            executor.execute(() -> {
                RootShell.Result r = RootShell.exec(CTRL + " ping" + (clean.isEmpty() ? "" : (" " + clean)), 8);
                if (r.ok() && r.stdout.startsWith("{")) {
                    dispatchJs(callback, r.stdout);
                } else {
                    dispatchJs(callback, "{\"target\":\"\",\"avg_ms\":0,\"jitter_ms\":0,\"loss_pct\":100}");
                }
            });
        }

        @JavascriptInterface
        public void getPowerEvents(String callback) {
            executor.execute(() -> {
                RootShell.Result r = RootShell.exec(CTRL + " events", 6);
                if (r.ok() && r.stdout.startsWith("{")) {
                    dispatchJs(callback, r.stdout);
                } else {
                    dispatchJs(callback, "{\"events\":[]}");
                }
            });
        }

        @JavascriptInterface
        public void setWifiAdb(boolean enable, String callback) {
            final String arg = enable ? "on" : "off";
            executor.execute(() -> {
                RootShell.exec(CTRL + " wifi-adb " + arg, 10);
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void cleanRam(String callback) {
            executor.execute(() -> {
                RootShell.exec(CTRL + " clean-ram", 10);
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public void resetStock(String callback) {
            executor.execute(() -> {
                AudioDspService.apply(MainActivity.this, "off");
                RootShell.exec(CTRL + " reset-stock", 10);
                try { Thread.sleep(150); } catch (InterruptedException ignored) {}
                refreshQuickTiles();
                dispatchJs(callback, fetchJsonStatus());
            });
        }

        @JavascriptInterface
        public boolean openArtemis() {
            return launchFirstAvailable(new String[] { "com.limelight.noir", "com.limelight" });
        }

        @JavascriptInterface
        public boolean openYouTube() {
            return launchFirstAvailable(new String[] { "InfinityLoop1309.NewPipeEnhanced", "app.morphe.android.youtube", "com.google.android.youtube" });
        }

        @JavascriptInterface
        public void runStreamProbe(String targetIp, boolean saveSession, String modeTag, String callback) {
            executor.execute(() -> dispatchJs(callback, runStreamProbeSync(targetIp, saveSession, modeTag)));
        }

        @JavascriptInterface
        public void getStreamHistory(String callback) {
            executor.execute(() -> {
                List<StreamLab.ProbeSample> history = loadStreamSessions();
                StreamLab.ProbeSample last = history.isEmpty() ? null : history.get(history.size() - 1);
                dispatchJs(callback, StreamLab.buildUiBundleJson(last, new ArrayList<>(), null, history));
            });
        }

        @JavascriptInterface
        public void clearStreamHistory(String callback) {
            executor.execute(() -> {
                List<StreamLab.ProbeSample> empty = new ArrayList<>();
                saveStreamSessions(empty);
                dispatchJs(callback, StreamLab.buildUiBundleJson(null, new ArrayList<>(), null, empty));
            });
        }

        @JavascriptInterface
        public void getOverlayConfig(String callback) {
            dispatchJs(callback, PerfOverlayService.getConfigJson(MainActivity.this));
        }

        @JavascriptInterface
        public void grantOverlayPermission(String callback) {
            executor.execute(() -> {
                RootShell.exec(CTRL + " grant-overlay", 6);
                try { Thread.sleep(150); } catch (InterruptedException ignored) {}
                dispatchJs(callback, PerfOverlayService.getConfigJson(MainActivity.this));
            });
        }

        @JavascriptInterface
        public void openOverlaySettings() {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName()));
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                } catch (Exception ignored) {}
            });
        }

        @JavascriptInterface
        public void setOverlayConfig(String jsonCfg, String callback) {
            executor.execute(() -> {
                boolean enable = false;
                try {
                    java.util.Map<String, Object> m = MiniJson.parseObject(jsonCfg);
                    enable = MiniJson.bool(m, "enabled", false);
                    String metricsCsv = MiniJson.str(m, "metricsCsv", "cpu,gpu,temp,pwr,net,fps,prof");
                    String pos = MiniJson.str(m, "position", "tr");
                    int alpha = MiniJson.num(m, "alphaPct", 82);
                    String size = MiniJson.str(m, "size", "md");
                    int interval = MiniJson.num(m, "intervalMs", 2000);
                    PerfOverlayService.saveConfig(MainActivity.this, enable, metricsCsv, pos, alpha, size, interval);
                } catch (Exception ignored) {}

                if (enable && !Settings.canDrawOverlays(MainActivity.this)) {
                    RootShell.exec(CTRL + " grant-overlay", 6);
                }

                Intent svc = new Intent(MainActivity.this, PerfOverlayService.class);
                if (enable && Settings.canDrawOverlays(MainActivity.this)) {
                    startService(svc);
                } else {
                    stopService(svc);
                }
                try { Thread.sleep(120); } catch (InterruptedException ignored) {}
                dispatchJs(callback, PerfOverlayService.getConfigJson(MainActivity.this));
            });
        }

        @JavascriptInterface
        public void getBenchmarkRuns(String callback) {
            executor.execute(() -> {
                List<BenchmarkLab.BenchRun> runs = loadBenchRuns();
                dispatchJs(callback, BenchmarkLab.runsToJson(runs));
            });
        }

        @JavascriptInterface
        public void deleteBenchmarkRun(String id, String callback) {
            executor.execute(() -> {
                List<BenchmarkLab.BenchRun> runs = loadBenchRuns();
                for (int i = 0; i < runs.size(); i++) {
                    if (runs.get(i).id.equals(id)) { runs.remove(i); break; }
                }
                saveBenchRuns(runs);
                dispatchJs(callback, BenchmarkLab.runsToJson(runs));
            });
        }

        @JavascriptInterface
        public void compareBenchmarks(String idA, String idB, String callback) {
            executor.execute(() -> {
                List<BenchmarkLab.BenchRun> runs = loadBenchRuns();
                BenchmarkLab.BenchRun a = null, b = null;
                for (BenchmarkLab.BenchRun r : runs) {
                    if (r.id.equals(idA)) a = r;
                    if (r.id.equals(idB)) b = r;
                }
                dispatchJs(callback, BenchmarkLab.abRowsToJson(BenchmarkLab.abCompare(a, b)));
            });
        }

        @JavascriptInterface
        public void startBenchmark(String runName, String profileId, String targetPkg, int durationSec, String callback) {
            if (benchRunning) {
                dispatchJs(callback, "{\"error\":\"Замер уже выполняется\"}");
                return;
            }
            final int dur = Math.max(8, Math.min(30, durationSec));
            final String safePkg = targetPkg != null ? targetPkg.replaceAll("[^a-zA-Z0-9._]", "") : "";
            executor.execute(() -> {
                benchRunning = true;
                try {
                    if (profileId != null && !profileId.isEmpty() && !"current".equals(profileId)) {
                        ProfileEngine.Profile p = ProfileEngine.findById(loadProfiles(), profileId);
                        if (p != null) applyProfileAtomic(p, ProfileEngine.SOURCE_USER);
                    }
                    String statusRaw = fetchJsonStatus();
                    JSONObject st0 = new JSONObject(statusRaw);
                    String activePreset = st0.optString("preset", "custom");
                    String perfMode = st0.optString("perf_mode", "eco");
                    boolean wifiLl = st0.optInt("wifi_ll", 0) == 1;

                    List<BenchmarkLab.BenchSample> samples = new ArrayList<>();
                    long prevAct = 0, prevTot = 0;
                    int ticks = Math.max(3, dur / 2);
                    for (int i = 0; i < ticks; i++) {
                        RootShell.Result tr = RootShell.exec(CTRL + " overlay-tick", 4);
                        RootShell.Result lr = RootShell.exec(CTRL + " json-load", 5);
                        if (tr.ok() && tr.stdout.startsWith("{")) {
                            JSONObject to = new JSONObject(tr.stdout);
                            BenchmarkLab.BenchSample bs = new BenchmarkLab.BenchSample();
                            bs.offsetSec = i * 2;
                            bs.batTempDeciC = to.optInt("t_bat_d", 0);
                            bs.apTempDeciC = to.optInt("t_ap_d", 0);
                            long vbat = to.optLong("vbat_uv", 0);
                            long ibat = to.optLong("ibat_ua", 0);
                            bs.powerWatts = Math.abs((vbat / 1_000_000.0) * (ibat / 1_000_000.0));
                            bs.c6Mhz = to.optInt("c6_mhz", 0);
                            bs.gpuBusy = to.optInt("gpu_busy", 0);
                            bs.gpuMhz = to.optInt("gpu_mhz", 0);
                            long cAct = to.optLong("cpu_act", 0);
                            long cTot = to.optLong("cpu_tot", 1);
                            if (prevTot > 0 && cTot > prevTot) {
                                bs.cpuPct = (int) Math.max(0, Math.min(100, Math.round(((cAct - prevAct) * 100.0) / (cTot - prevTot))));
                            }
                            prevAct = cAct; prevTot = cTot;
                            if (lr.ok() && lr.stdout.startsWith("{")) {
                                JSONObject lo = new JSONObject(lr.stdout);
                                bs.c0Mhz = lo.optInt("c0_mhz", 0);
                            }
                            if (i == ticks - 1) {
                                RootShell.Result sp = RootShell.exec(CTRL + " stream-probe" + (safePkg.isEmpty() ? "" : (" '' " + safePkg)), 10);
                                if (sp.ok() && sp.stdout.startsWith("{")) {
                                    JSONObject so = new JSONObject(sp.stdout);
                                    bs.pingMs = optJsonDouble(so, "pingAvgMs");
                                    bs.jitterMs = optJsonDouble(so, "jitterMs");
                                    bs.lossPct = optJsonDouble(so, "lossPct");
                                    JSONObject go = so.optJSONObject("gfx");
                                    if (go != null) {
                                        bs.p50Ms = go.isNull("p50Ms") ? null : go.optInt("p50Ms");
                                        bs.p95Ms = go.isNull("p95Ms") ? null : go.optInt("p95Ms");
                                        bs.jankyPct = optJsonDouble(go, "jankyPct");
                                    }
                                }
                            }
                            samples.add(bs);
                        }
                        if (i < ticks - 1) {
                            try { Thread.sleep(2000); } catch (InterruptedException ignored) {}
                        }
                    }

                    long now = System.currentTimeMillis() / 1000L;
                    BenchmarkLab.BenchRun run = BenchmarkLab.summarize(
                            "bench_" + now, runName, activePreset, perfMode, wifiLl, safePkg, dur, now, samples);
                    List<BenchmarkLab.BenchRun> runs = loadBenchRuns();
                    runs.add(run);
                    saveBenchRuns(runs);
                    dispatchJs(callback, "{\"run\":" + BenchmarkLab.runToJson(run) + ",\"runs\":" + BenchmarkLab.runsToJson(runs) + "}");
                } catch (Exception e) {
                    dispatchJs(callback, "{\"error\":\"Ошибка бенчмарка\"}");
                } finally {
                    benchRunning = false;
                }
            });
        }

        @JavascriptInterface
        public void getHardwareAdapterInfo(String callback) {
            if (edgePlatform == null) {
                dispatchJs(callback, "{}");
                return;
            }
            dispatchJs(callback, edgePlatform.getAdapterSummaryJson());
        }

        @JavascriptInterface
        public void getCoreEvents(String callback) {
            if (edgePlatform == null) {
                dispatchJs(callback, "[]");
                return;
            }
            List<EdgeEventBus.Event> evs = edgePlatform.events().recentEvents();
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < evs.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(evs.get(i).toJson());
            }
            sb.append(']');
            dispatchJs(callback, sb.toString());
        }

        @JavascriptInterface
        public void getEdgeLinkState(String callback) {
            executor.execute(() -> dispatchJs(callback, EdgeLinkService.getStateJson(MainActivity.this)));
        }

        @JavascriptInterface
        public void setEdgeLinkEnabled(boolean enable, String callback) {
            executor.execute(() -> {
                EdgeLinkService.setEnabledPref(MainActivity.this, enable);
                Intent svc = new Intent(MainActivity.this, EdgeLinkService.class);
                if (enable) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc);
                    else startService(svc);
                } else {
                    stopService(svc);
                }
                try { Thread.sleep(160); } catch (InterruptedException ignored) {}
                dispatchJs(callback, EdgeLinkService.getStateJson(MainActivity.this));
            });
        }

        @JavascriptInterface
        public void rotateEdgeLinkToken(String callback) {
            executor.execute(() -> {
                EdgeLinkService.rotateToken(MainActivity.this);
                dispatchJs(callback, EdgeLinkService.getStateJson(MainActivity.this));
            });
        }
    }
}
