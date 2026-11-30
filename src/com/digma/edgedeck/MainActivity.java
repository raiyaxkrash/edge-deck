package com.digma.edgedeck;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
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
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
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
    private final ExecutorService executor = Executors.newFixedThreadPool(2);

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
            return obj.toString();
        } catch (Exception e) {
            return "{\"root\":false,\"error\":\"Status parse error\"}";
        }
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
        public void applyPreset(String preset, String callback) {
            final String safe = SafetyManager.sanitizePreset(preset);
            if (safe.isEmpty()) return;
            final String autoAudio;
            switch (safe) {
                case "gaming":  autoAudio = "game";  break;
                case "media":   autoAudio = "voice"; break;
                default:        autoAudio = "off";   break;
            }
            executor.execute(() -> {
                fetchJsonStatus(null);
                SafetyManager.ActionDecision dec = SafetyManager.canApplyPreset(lastSafetyReport, safe);
                if (!dec.allowed) {
                    dispatchJs(callback, fetchJsonStatus(dec.reason));
                    return;
                }
                RootShell.exec(CTRL + " preset " + safe, 10);
                AudioDspService.apply(MainActivity.this, autoAudio);
                try { Thread.sleep(180); } catch (InterruptedException ignored) {}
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
    }
}
