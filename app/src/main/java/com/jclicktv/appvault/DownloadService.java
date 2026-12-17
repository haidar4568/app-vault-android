package com.jclicktv.appvault;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * Keeps the process in the foreground while an APK is downloading, so large downloads are not killed when the user
 * presses Home. Holds no logic of its own: it mirrors the state of {@link Downloads}.
 */
public final class DownloadService extends Service implements Downloads.Observer {
    static final String CHANNEL = "downloads";
    static final int ID_PROGRESS = 1, ID_READY = 2;
    private NotificationManager nm;
    private long lastNotify;
    private boolean foreground;

    @Override public void onCreate() {
        super.onCreate();
        nm = getSystemService(NotificationManager.class);
        ensureChannel(this, nm);
        Downloads.get(this).addObserver(this);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Downloads.Task t = Downloads.get(this).current();
        Notification n = progress(t);
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID_PROGRESS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(ID_PROGRESS, n);
            foreground = true;
        } catch (RuntimeException e) {
            foreground = false;   // e.g. background start not allowed; the download continues while the app is open
        }
        if (t == null || !t.active()) finish(t);
        return START_NOT_STICKY;
    }

    @Override public void onTask(Downloads.Task t) {
        if (t.active()) {
            long now = System.currentTimeMillis();
            if (foreground && now - lastNotify > 1000) {
                lastNotify = now;
                nm.notify(ID_PROGRESS, progress(t));
            }
        } else {
            finish(t);
        }
    }

    private void finish(Downloads.Task t) {
        if (foreground) {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE);
            else stopForeground(true);
            foreground = false;
        }
        if (t != null && t.state == Downloads.State.READY && !Downloads.get(this).uiVisible) {
            Notification.Builder b = builder(this)
                    .setSmallIcon(R.drawable.ic_stat_done)
                    .setContentTitle(t.app.name + " is ready to install")
                    .setContentText("Tap to install with JC App Store")
                    .setAutoCancel(true)
                    .setContentIntent(openApp());
            nm.notify(ID_READY, b.build());
        }
        stopSelf();
    }

    private Notification progress(Downloads.Task t) {
        Notification.Builder b = builder(this)
                .setSmallIcon(R.drawable.ic_stat_download)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openApp());
        if (t == null) return b.setContentTitle(getString(R.string.app_name)).build();
        int pct = t.total > 0 ? (int) (t.done * 100 / t.total) : 0;
        String text = t.state == Downloads.State.RETRYING && t.note != null ? t.note
                : Fmt.bytes(t.done) + (t.total > 0 ? " of " + Fmt.bytes(t.total) : "") + (t.speed > 0 ? " · " + Fmt.speed(t.speed) : "");
        b.setContentTitle("Downloading " + t.app.name).setContentText(text).setProgress(100, pct, t.total <= 0);
        return b.build();
    }

    private PendingIntent openApp() {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static Notification.Builder builder(Service s) {
        return Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(s, CHANNEL) : new Notification.Builder(s);
    }

    static void ensureChannel(Service s, NotificationManager nm) {
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("JC App Store download progress");
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }

    @Override public void onDestroy() {
        Downloads.get(this).removeObserver(this);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
