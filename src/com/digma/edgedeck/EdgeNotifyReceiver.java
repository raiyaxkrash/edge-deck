package com.digma.edgedeck;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * Internal receiver triggered by Edge Deck automation daemon rules for notifications.
 */
public class EdgeNotifyReceiver extends BroadcastReceiver {
    public static final String ACTION_NOTIFY = "com.digma.edgedeck.AUTO_NOTIFY";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_MSG = "msg";
    private static final String CHANNEL_ID = "edge_deck_auto";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_NOTIFY.equals(intent.getAction())) return;
        String title = intent.getStringExtra(EXTRA_TITLE);
        String msg = intent.getStringExtra(EXTRA_MSG);
        if (title == null || title.isEmpty()) title = "Edge Deck · Автоматика";
        if (msg == null || msg.isEmpty()) return;

        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Автоматика Edge Deck", NotificationManager.IMPORTANCE_DEFAULT);
            nm.createNotificationChannel(ch);
        }

        Intent openIntent = new Intent(context, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(context, 10, openIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(context, CHANNEL_ID)
                : new Notification.Builder(context);

        Notification notif = b.setSmallIcon(R.drawable.ic_tile_monitor)
                .setContentTitle(title)
                .setContentText(msg)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();
        nm.notify((int) (System.currentTimeMillis() & 0x7fff), notif);
    }
}
