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
        if ("voice".equals(p) || "game".equals(p) || "cinema".equals(p)) return p;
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
            releaseDsp();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        String profile = (intent != null && intent.hasExtra(EXTRA_PROFILE))
                ? sanitize(intent.getStringExtra(EXTRA_PROFILE))
                : sanitize(getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_PROFILE, "off"));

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

            switch (profile) {
                case "voice":
                    gains = EQ_VOICE;
                    mbcRatio = 2.2f;
                    mbcThresh = -24f;
                    mbcPostGain = 2.0f;
                    inputGain = 0.5f;
                    limiterCeiling = -1.0f;
                    break;
                case "game":
                    gains = EQ_GAME;
                    mbcRatio = 1.8f;
                    mbcThresh = -22f;
                    mbcPostGain = 1.5f;
                    inputGain = 0.5f;
                    limiterCeiling = -0.8f;
                    break;
                case "cinema":
                default:
                    gains = EQ_CINEMA;
                    mbcRatio = 2.4f;
                    mbcThresh = -26f;
                    mbcPostGain = 2.8f;
                    inputGain = 1.0f;
                    limiterCeiling = -1.0f;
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
