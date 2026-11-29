package com.digma.edgedeck;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.audiofx.DynamicsProcessing;
import android.os.Build;
import android.os.IBinder;

public class AudioDspService extends Service {
    public static final String ACTION_SET_PROFILE = "com.digma.edgedeck.SET_DSP";
    public static final String ACTION_STOP = "com.digma.edgedeck.STOP_DSP";
    public static final String EXTRA_PROFILE = "profile";

    private static final String PREFS = "edge_deck_prefs";
    private static final String KEY_PROFILE = "audio_profile";
    private static final String KEY_CUSTOM_EQ = "audio_custom_eq";
    private static final String KEY_OUT_MODE = "audio_out_mode";
    private static final String CHANNEL_ID = "edge_deck_dsp";
    private static final int NOTIF_ID = 1301;

    private static final float[] EQ_CUTOFFS = {
        31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f
    };

    private static final float[] MBC_CUTOFFS = { 250f, 2500f, 20000f };

    // 10-band EQ curves carefully calibrated for 10.5" IPS tablet speakers & headphones (zero harshness, no clipping)
    private static final float[] EQ_VOICE  = { -1.0f,  0.0f,  1.0f, -1.5f, -0.5f,  1.5f,  3.0f,  2.5f,  1.0f,  0.5f };
    private static final float[] EQ_GAME   = {  1.0f,  2.0f,  2.5f, -1.5f,  0.0f,  1.0f,  2.5f,  3.5f,  3.0f,  1.5f };
    private static final float[] EQ_CINEMA = {  1.5f,  3.0f,  4.0f,  1.5f, -1.0f,  0.5f,  1.5f,  2.0f,  2.5f,  2.0f };

    private static volatile boolean engineActive = false;
    private static volatile String activeProfile = "off";
    private static volatile String lastError = "";

    private DynamicsProcessing dp;

    public static boolean isEngineActive() {
        return engineActive;
    }

    public static String getCurrentProfile(Context ctx) {
        if (engineActive) return activeProfile;
        return ctx.getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_PROFILE, "off");
    }

    public static String getLastError() {
        return lastError;
    }

    public static String getOutputMode(Context ctx) {
        String m = ctx.getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_OUT_MODE, "speaker");
        return "headphones".equals(m) ? "headphones" : "speaker";
    }

    public static void setOutputMode(Context ctx, String mode) {
        String clean = "headphones".equals(mode) ? "headphones" : "speaker";
        ctx.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_OUT_MODE, clean).apply();
        String cur = getCurrentProfile(ctx);
        if (!"off".equals(cur)) {
            apply(ctx, cur);
        }
    }

    public static String getCustomBandsCsv(Context ctx) {
        String raw = ctx.getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_CUSTOM_EQ, "0,0,0,0,0,0,0,0,0,0");
        float[] parsed = parseBands(raw);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parsed.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(String.format(java.util.Locale.US, "%.1f", parsed[i]));
        }
        return sb.toString();
    }

    public static void setCustomBands(Context ctx, String csv) {
        float[] parsed = parseBands(csv);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parsed.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(String.format(java.util.Locale.US, "%.1f", parsed[i]));
        }
        ctx.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_CUSTOM_EQ, sb.toString()).apply();
        apply(ctx, "custom");
    }

    private static float[] parseBands(String csv) {
        float[] out = new float[EQ_CUTOFFS.length];
        if (csv == null) return out;
        String[] parts = csv.split(",");
        for (int i = 0; i < Math.min(parts.length, out.length); i++) {
            try {
                float v = Float.parseFloat(parts[i].trim());
                if (v < -6.0f) v = -6.0f;
                if (v > 6.0f) v = 6.0f;
                out[i] = v;
            } catch (Exception ignored) {}
        }
        return out;
    }

    public static void apply(Context ctx, String profile) {
        String p = sanitize(profile);
        ctx.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_PROFILE, p).apply();
        if ("off".equals(p)) {
            Intent stop = new Intent(ctx, AudioDspService.class);
            stop.setAction(ACTION_STOP);
            try {
                ctx.startService(stop);
            } catch (Exception e) {
                ctx.stopService(new Intent(ctx, AudioDspService.class));
            }
            activeProfile = "off";
            engineActive = false;
            lastError = "";
            return;
        }
        Intent i = new Intent(ctx, AudioDspService.class);
        i.setAction(ACTION_SET_PROFILE);
        i.putExtra(EXTRA_PROFILE, p);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(i);
        } else {
            ctx.startService(i);
        }
    }

    private static String sanitize(String p) {
        if ("voice".equals(p) || "game".equals(p) || "cinema".equals(p) || "custom".equals(p)) return p;
        return "off";
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = (intent != null) ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_PROFILE, "off").apply();
            releaseDsp();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        String profile = (intent != null && intent.hasExtra(EXTRA_PROFILE))
                ? sanitize(intent.getStringExtra(EXTRA_PROFILE))
                : sanitize(getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_PROFILE, "off"));

        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_PROFILE, profile).apply();
        if ("off".equals(profile)) {
            releaseDsp();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        ensureNotificationChannel();
        Notification notif = buildNotification(profile);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIF_ID, notif);
        }

        attachAndConfigure(profile);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        releaseDsp();
        super.onDestroy();
    }

    private void releaseDsp() {
        engineActive = false;
        activeProfile = "off";
        if (dp != null) {
            try { dp.setEnabled(false); } catch (Exception ignored) {}
            try { dp.release(); } catch (Exception ignored) {}
            dp = null;
        }
    }

    private void attachAndConfigure(String profile) {
        try {
            if (dp == null) {
                DynamicsProcessing.Config cfg = new DynamicsProcessing.Config.Builder(
                        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                        2,      // stereo channels
                        false, 0, // no pre-EQ needed
                        true,  MBC_CUTOFFS.length, // 3-band MBC
                        true,  EQ_CUTOFFS.length,  // 10-band Post-EQ
                        true    // soft brickwall limiter
                ).build();
                dp = new DynamicsProcessing(0, 0, cfg); // priority 0, global output mix session 0
            }

            float[] gains;
            float mbcRatio;
            float mbcThresh;
            float mbcPostGain;
            float inputGain;
            float limiterCeiling;

            String outMode = getOutputMode(this);
            boolean isHeadphones = "headphones".equals(outMode);

            switch (profile) {
                case "voice":
                    gains = EQ_VOICE;
                    mbcRatio = isHeadphones ? 1.5f : 2.2f;
                    mbcThresh = -24f;
                    mbcPostGain = isHeadphones ? 0.8f : 2.0f;
                    inputGain = isHeadphones ? 0.0f : 0.5f;
                    limiterCeiling = isHeadphones ? -0.3f : -1.0f;
                    break;
                case "game":
                    gains = EQ_GAME;
                    mbcRatio = isHeadphones ? 1.4f : 1.8f;
                    mbcThresh = -22f;
                    mbcPostGain = isHeadphones ? 0.6f : 1.5f;
                    inputGain = isHeadphones ? 0.0f : 0.5f;
                    limiterCeiling = isHeadphones ? -0.3f : -0.8f;
                    break;
                case "custom":
                    gains = parseBands(getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_CUSTOM_EQ, "0,0,0,0,0,0,0,0,0,0"));
                    mbcRatio = isHeadphones ? 1.3f : 1.6f;
                    mbcThresh = -20f;
                    mbcPostGain = isHeadphones ? 0.0f : 1.0f;
                    inputGain = 0.0f;
                    limiterCeiling = isHeadphones ? -0.3f : -0.8f;
                    break;
                case "cinema":
                default:
                    gains = EQ_CINEMA;
                    mbcRatio = isHeadphones ? 1.6f : 2.4f;
                    mbcThresh = -26f;
                    mbcPostGain = isHeadphones ? 1.0f : 2.8f;
                    inputGain = isHeadphones ? 0.0f : 1.0f;
                    limiterCeiling = isHeadphones ? -0.3f : -1.0f;
                    break;
            }

            // Configure 10-band Post-EQ
            DynamicsProcessing.Eq postEq = new DynamicsProcessing.Eq(true, true, EQ_CUTOFFS.length);
            for (int i = 0; i < EQ_CUTOFFS.length; i++) {
                DynamicsProcessing.EqBand band = new DynamicsProcessing.EqBand(true, EQ_CUTOFFS[i], gains[i]);
                postEq.setBand(i, band);
            }

            // Configure 3-band Multiband Compressor for balanced loudness & clean dynamics
            DynamicsProcessing.Mbc mbc = new DynamicsProcessing.Mbc(true, true, MBC_CUTOFFS.length);
            for (int i = 0; i < MBC_CUTOFFS.length; i++) {
                float bandPost = (i == 0 && "cinema".equals(profile)) ? (mbcPostGain + 0.7f) : mbcPostGain;
                DynamicsProcessing.MbcBand band = new DynamicsProcessing.MbcBand(
                        true,
                        MBC_CUTOFFS[i],
                        6f,          // attack ms
                        90f,         // release ms
                        mbcRatio,
                        mbcThresh,
                        4f,          // knee width dB
                        -75f,        // noise gate threshold
                        1.0f,        // expander ratio
                        0f,          // preGain
                        bandPost     // postGain
                );
                mbc.setBand(i, band);
            }

            // Soft brickwall limiter so speakers never distort or rattle at 100% volume
            DynamicsProcessing.Limiter limiter = new DynamicsProcessing.Limiter(
                    true, true, 0, 2f, 50f, 10f, limiterCeiling, 0f);

            dp.setInputGainAllChannelsTo(inputGain);
            dp.setMbcAllChannelsTo(mbc);
            dp.setPostEqAllChannelsTo(postEq);
            dp.setLimiterAllChannelsTo(limiter);
            dp.setEnabled(true);

            activeProfile = profile;
            engineActive = dp.getEnabled();
            lastError = "";
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ": " + (t.getMessage() != null ? t.getMessage() : "DSP init failed");
            releaseDsp();
        }
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "Звук DSP (Edge Deck)", NotificationManager.IMPORTANCE_MIN);
                ch.setShowBadge(false);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification(String profile) {
        String label;
        switch (profile) {
            case "voice":  label = "YouTube / Речь"; break;
            case "game":   label = "Игры / Детали"; break;
            case "cinema": label = "Фильмы / Динамики+"; break;
            case "custom": label = "Свой 10-полосный"; break;
            default:       label = "Активен"; break;
        }

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Intent stopIntent = new Intent(this, AudioDspService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        return b.setSmallIcon(R.drawable.ic_tile_monitor)
                .setContentTitle("Edge Deck DSP · " + label)
                .setContentText("Системный эквалайзер и лимитер активны")
                .setOngoing(true)
                .setContentIntent(openPi)
                .addAction(new Notification.Action.Builder(null, "Выключить", stopPi).build())
                .build();
    }
}
