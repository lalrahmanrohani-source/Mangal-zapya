package com.rohani.offlineshare;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

public class KeepService extends Service {

    private static final String CH = "mz_conn";
    private PowerManager.WakeLock wl;

    public static void start(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                c.startForegroundService(new Intent(c, KeepService.class));
            } else {
                c.startService(new Intent(c, KeepService.class));
            }
        } catch (Exception ignored) { }
    }

    public static void stop(Context c) {
        try { c.stopService(new Intent(c, KeepService.class)); } catch (Exception ignored) { }
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        if (wl == null) {
            try {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mz:keep");
                wl.setReferenceCounted(false);
                wl.acquire();
            } catch (Exception ignored) { }
        }

        Notification n;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CH, "اتصال", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(ch);
            n = new Notification.Builder(this, CH)
                    .setContentTitle("Mangal Zapya")
                    .setContentText("اتصال فعال ساتل کېږي")
                    .setSmallIcon(R.drawable.ic_launcher)
                    .setOngoing(true)
                    .build();
        } else {
            n = new Notification.Builder(this)
                    .setContentTitle("Mangal Zapya")
                    .setContentText("اتصال فعال ساتل کېږي")
                    .setSmallIcon(R.drawable.ic_launcher)
                    .setOngoing(true)
                    .build();
        }
        startForeground(1, n);
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        Net.get().disconnect();
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        if (wl != null) {
            try { wl.release(); } catch (Exception ignored) { }
            wl = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }
}
