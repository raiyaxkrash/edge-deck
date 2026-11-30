package com.digma.edgedeck;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Native Graphite Performance Overlay over running apps (e.g. Artemis / games).
 * Requires SYSTEM_ALERT_WINDOW permission. All unavailable metrics render as N/A.
 */
public class PerfOverlayService extends Service {
    public static final String PREFS = "edge_overlay_prefs";
    public static final String ACTION_CONFIGURE = "com.digma.edgedeck.OVERLAY_CFG";

    private static volatile boolean running = false;

    private WindowManager wm;
    private LinearLayout root;
    private TextView txtHeader;
    private TextView txtBody;
    private WindowManager.LayoutParams lp;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ScheduledExecutorService sched;
    private ScheduledFuture<?> tickTask;

    // Live CPU delta state
    private long prevCpuAct = 0;
    private long prevCpuTot = 0;

    // Config
    private String metricsCsv = "cpu,gpu,temp,pwr,net,fps,prof";
    private String position = "tr";
    private int alphaPct = 82;
    private String size = "md";
    private int intervalMs = 2000;

    public static boolean isRunning() {
        return running;
    }

    public static String getConfigJson(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, MODE_PRIVATE);
        boolean perm = Settings.canDrawOverlays(ctx);
        return "{"
                + "\"running\":" + running
                + ",\"perm\":" + perm
                + ",\"enabled\":" + sp.getBoolean("enabled", false)
                + ",\"metricsCsv\":" + SafetyManager.jsonQuote(sp.getString("metricsCsv", "cpu,gpu,temp,pwr,net,fps,prof"))
                + ",\"position\":" + SafetyManager.jsonQuote(sp.getString("position", "tr"))
                + ",\"alphaPct\":" + sp.getInt("alphaPct", 82)
                + ",\"size\":" + SafetyManager.jsonQuote(sp.getString("size", "md"))
                + ",\"intervalMs\":" + sp.getInt("intervalMs", 2000)
                + "}";
    }

    public static void saveConfig(Context ctx, boolean enabled, String metricsCsv,
                                  String position, int alphaPct, String size, int intervalMs) {
        String cleanMetrics = (metricsCsv == null || metricsCsv.trim().isEmpty())
                ? "cpu,gpu,temp,pwr,net,fps,prof"
                : metricsCsv.replaceAll("[^a-z,]", "");
        String cleanPos = ("tl".equals(position) || "bl".equals(position) || "br".equals(position)) ? position : "tr";
        int cleanAlpha = Math.max(40, Math.min(95, alphaPct));
        String cleanSize = ("sm".equals(size) || "lg".equals(size)) ? size : "md";
        int cleanInt = (intervalMs == 1000 || intervalMs == 5000) ? intervalMs : 2000;

        ctx.getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean("enabled", enabled)
                .putString("metricsCsv", cleanMetrics)
                .putString("position", cleanPos)
                .putInt("alphaPct", cleanAlpha)
                .putString("size", cleanSize)
                .putInt("intervalMs", cleanInt)
                .apply();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        sched = Executors.newSingleThreadScheduledExecutor();
        loadConfig();
        if (!Settings.canDrawOverlays(this)) {
            running = false;
            stopSelf();
            return;
        }
        createOverlayView();
        running = true;
        scheduleTicks();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        loadConfig();
        if (!Settings.canDrawOverlays(this)) {
            running = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        if (root == null) {
            createOverlayView();
        } else {
            applyVisualStyle();
            applyPositionGravity();
            wm.updateViewLayout(root, lp);
        }
        running = true;
        scheduleTicks();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (tickTask != null) tickTask.cancel(true);
        if (sched != null) sched.shutdownNow();
        if (wm != null && root != null) {
            try { wm.removeViewImmediate(root); } catch (Throwable ignored) {}
        }
        root = null;
        super.onDestroy();
    }

    private void loadConfig() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        metricsCsv = sp.getString("metricsCsv", "cpu,gpu,temp,pwr,net,fps,prof");
        position = sp.getString("position", "tr");
        alphaPct = Math.max(40, Math.min(95, sp.getInt("alphaPct", 82)));
        size = sp.getString("size", "md");
        intervalMs = sp.getInt("intervalMs", 2000);
    }

    private void createOverlayView() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        txtHeader = new TextView(this);
        txtHeader.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        txtHeader.setTextColor(Color.parseColor("#6EE7B7"));
        txtHeader.setText("EDGE HUD");

        TextView btnClose = new TextView(this);
        btnClose.setText("  ×");
        btnClose.setTextColor(Color.parseColor("#9CA3AF"));
        btnClose.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        btnClose.setOnClickListener(v -> {
            saveConfig(this, false, metricsCsv, position, alphaPct, size, intervalMs);
            stopSelf();
        });

        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        headerRow.addView(txtHeader, hLp);
        headerRow.addView(btnClose);

        txtBody = new TextView(this);
        txtBody.setTypeface(Typeface.MONOSPACE);
        txtBody.setTextColor(Color.parseColor("#E5E7EB"));
        txtBody.setText("Загрузка телеметрии...");

        root.addView(headerRow);
        root.addView(txtBody);

        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        applyPositionGravity();
        applyVisualStyle();

        // Allow dragging overlay smoothly anywhere on screen
        root.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float touchX, touchY;
            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = lp.x; startY = lp.y;
                        touchX = ev.getRawX(); touchY = ev.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(ev.getRawX() - touchX);
                        int dy = Math.round(ev.getRawY() - touchY);
                        int hSign = ((lp.gravity & Gravity.END) == Gravity.END) ? -1 : 1;
                        int vSign = ((lp.gravity & Gravity.BOTTOM) == Gravity.BOTTOM) ? -1 : 1;
                        lp.x = Math.max(0, startX + dx * hSign);
                        lp.y = Math.max(0, startY + dy * vSign);
                        try { wm.updateViewLayout(root, lp); } catch (Throwable ignored) {}
                        return true;
                }
                return false;
            }
        });

        wm.addView(root, lp);
    }

    private void applyPositionGravity() {
        if (lp == null) return;
        switch (position) {
            case "tl": lp.gravity = Gravity.TOP | Gravity.START; break;
            case "bl": lp.gravity = Gravity.BOTTOM | Gravity.START; break;
            case "br": lp.gravity = Gravity.BOTTOM | Gravity.END; break;
            default:   lp.gravity = Gravity.TOP | Gravity.END; break;
        }
        lp.x = dp(14);
        lp.y = dp(42);
    }

    private void applyVisualStyle() {
        if (root == null) return;
        float textSp = "sm".equals(size) ? 10f : ("lg".equals(size) ? 13.5f : 11.5f);
        float hdrSp = "sm".equals(size) ? 9.5f : ("lg".equals(size) ? 12f : 10.5f);
        int padH = dp("sm".equals(size) ? 8 : ("lg".equals(size) ? 13 : 10));
        int padV = dp("sm".equals(size) ? 6 : ("lg".equals(size) ? 9 : 7));

        txtHeader.setTextSize(TypedValue.COMPLEX_UNIT_SP, hdrSp);
        txtBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp);
        txtBody.setLineSpacing(dp(2), 1.0f);
        root.setPadding(padH, padV, padH, padV);

        int bgAlpha = Math.round((alphaPct / 100.0f) * 255.0f);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(bgAlpha, 13, 16, 21));
        bg.setCornerRadius(dp(9));
        bg.setStroke(dp(1), Color.argb(Math.min(255, bgAlpha + 25), 55, 65, 81));
        root.setBackground(bg);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void scheduleTicks() {
        if (tickTask != null) tickTask.cancel(false);
        tickTask = sched.scheduleAtFixedRate(this::pollOnce, 0, Math.max(1000, intervalMs), TimeUnit.MILLISECONDS);
    }

    private void pollOnce() {
        if (!running) return;
        try {
            RootShell.Result r = RootShell.exec("/data/adb/digma-tools/digma-ctrl overlay-tick", 4);
            if (!r.ok() || !r.stdout.startsWith("{")) return;
            JSONObject o = new JSONObject(r.stdout);

            long cAct = o.optLong("cpu_act", 0);
            long cTot = o.optLong("cpu_tot", 1);
            int cpuPct = 0;
            if (prevCpuTot > 0 && cTot > prevCpuTot) {
                cpuPct = (int) Math.max(0, Math.min(100, Math.round(((cAct - prevCpuAct) * 100.0) / (cTot - prevCpuTot))));
            }
            prevCpuAct = cAct;
            prevCpuTot = cTot;

            int gpuBusy = o.optInt("gpu_busy", 0);
            int gpuMhz = o.optInt("gpu_mhz", 0);
            int c6Mhz = o.optInt("c6_mhz", 0);
            int tBat = o.optInt("t_bat_d", 0);
            int tAp = o.optInt("t_ap_d", 0);
            int vbatUv = o.optInt("vbat_uv", 0);
            int ibatUa = o.optInt("ibat_ua", 0);
            double pwrW = Math.abs((vbatUv / 1_000_000.0) * (ibatUa / 1_000_000.0));
            int rssi = o.optInt("rssi", -999);
            int freq = o.optInt("freq", 0);
            String pingRaw = o.optString("ping_ms", "na");
            String p50Raw = o.optString("gfx_p50", "na");
            String jankRaw = o.optString("gfx_jank", "na");
            String preset = o.optString("preset", "--");
            int wifiLl = o.optInt("wifi_ll", 0);
            int hold = o.optInt("hold", 0);

            Set<String> want = new HashSet<>(Arrays.asList(metricsCsv.split(",")));
            StringBuilder hdr = new StringBuilder("EDGE");
            if (want.contains("prof")) {
                hdr.append(" · ").append(preset.toUpperCase(Locale.US));
                if (hold == 1) hdr.append(" [HOLD]");
                else if (wifiLl == 1) hdr.append(" [LL]");
            }

            StringBuilder body = new StringBuilder();
            if (want.contains("cpu")) {
                appendLine(body, String.format(Locale.US, "CPU  %2d%% · A75 %dMHz", cpuPct, c6Mhz));
            }
            if (want.contains("gpu")) {
                appendLine(body, String.format(Locale.US, "GPU  %2d%% · %dMHz", gpuBusy, gpuMhz));
            }
            if (want.contains("temp")) {
                appendLine(body, String.format(Locale.US, "TEMP BAT %.1f° · AP %.1f°", tBat / 10.0, tAp / 10.0));
            }
            if (want.contains("pwr")) {
                appendLine(body, String.format(Locale.US, "PWR  %.2fW · %+dmA", pwrW, Math.round(ibatUa / 1000.0)));
            }
            if (want.contains("net")) {
                String rssiTxt = (rssi > -150 && rssi < 0) ? (rssi + "dBm") : "N/A";
                String pingTxt = (!"na".equalsIgnoreCase(pingRaw) && !pingRaw.isEmpty()) ? (pingRaw + "ms") : "N/A";
                String bandTxt = freq >= 5000 ? "5G" : (freq >= 2400 ? "2.4G" : "N/A");
                appendLine(body, String.format(Locale.US, "NET  %s %s · RTT %s", bandTxt, rssiTxt, pingTxt));
            }
            if (want.contains("fps")) {
                String fTxt = (!"na".equalsIgnoreCase(p50Raw) && !p50Raw.isEmpty())
                        ? (p50Raw + "ms (jank " + jankRaw + "%)")
                        : "N/A";
                appendLine(body, "FRM  " + fTxt);
            }
            if (body.length() == 0) {
                body.append("Нет выбранных метрик");
            }

            final String fHdr = hdr.toString();
            final String fBody = body.toString();
            mainHandler.post(() -> {
                if (txtHeader != null && txtBody != null) {
                    txtHeader.setText(fHdr);
                    txtBody.setText(fBody);
                }
            });
        } catch (Throwable ignored) {}
    }

    private static void appendLine(StringBuilder sb, String line) {
        if (sb.length() > 0) sb.append('\n');
        sb.append(line);
    }
}
