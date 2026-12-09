package com.maknoon.print;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;

/** Foreground service that keeps the local print server (127.0.0.1:8765) running for the booth. */
public final class PrintService extends Service {
    private static final String CHANNEL = "print";
    private static final int NOTIFICATION_ID = 1;
    private static volatile PrintHub hub;
    private WifiManager.WifiLock wifiLock;

    static PrintHub hub() { return hub; }

    static void start(Context c) {
        Settings.prefs(c).edit().putBoolean("enabled", true).apply();
        Intent i = new Intent(c, PrintService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    static void stop(Context c) {
        Settings.prefs(c).edit().putBoolean("enabled", false).apply();
        c.stopService(new Intent(c, PrintService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        goForeground("جاهز لاستقبال الصور من البوث");
        final Context app = getApplicationContext();
        hub = new PrintHub(() -> Settings.load(app), BitmapImage::decode, text -> {
            Logbook.add(text);
            if (!text.startsWith("printer ") && !text.contains(" level ")) goForeground(text);
        });
        try {
            hub.start();
            Logbook.add("خدمة الطباعة تعمل على 127.0.0.1:" + PrintHub.PORT);
        } catch (Exception e) {
            Logbook.add("تعذّر تشغيل خدمة الطباعة: " + e.getMessage());
        }
        WifiManager wm = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
        if (wm != null) {
            int mode = Build.VERSION.SDK_INT >= 29 ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
            wifiLock = wm.createWifiLock(mode, "maknoon-print");
            wifiLock.setReferenceCounted(false);
            wifiLock.acquire();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (hub != null) hub.stop();
        hub = null;
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        Logbook.add("تم إيقاف خدمة الطباعة");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void goForeground(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null)
                nm.createNotificationChannel(new NotificationChannel(CHANNEL, "خدمة الطباعة", NotificationManager.IMPORTANCE_LOW));
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        int piFlags = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), piFlags);
        Notification n = b.setContentTitle("مكنون للطباعة")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_send)
                .setContentIntent(open)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(NOTIFICATION_ID, n);
    }
}
