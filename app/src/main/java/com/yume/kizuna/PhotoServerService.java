package com.yume.kizuna;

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
 * 前台服务：保证锁屏或切到后台时，局域网照片服务仍在运行。
 */
public class PhotoServerService extends Service {

    private static final String CHANNEL_ID = "lan_photos_server";
    private static final int NOTIFICATION_ID = 1001;

    public static final String ACTION_START_SCREEN = "com.yume.kizuna.action.START_SCREEN";
    public static final String EXTRA_RESULT_CODE = "screen_result_code";
    public static final String EXTRA_RESULT_DATA = "screen_result_data";

    private ScreenCaptureManager screenCapture;

    private final ScreenCaptureManager.Listener screenListener =
            new ScreenCaptureManager.Listener() {
                @Override
                public void onScreenStateChanged() {
                    boolean active = screenCapture != null && screenCapture.isRunning();
                    goForeground(active, active ? "网页投屏已开启" : ServerManager.getUrl());
                }
            };

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        screenCapture = ScreenCaptureManager.get(this);
        screenCapture.addListener(screenListener);
        goForeground(false, "正在启动服务…");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        boolean ok;
        try {
            ok = ServerManager.start(this);
        } catch (Throwable t) {
            ok = false;
        }
        if (!ok) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_START_SCREEN.equals(intent.getAction())) {
            // Android 14+ 要求先以 mediaProjection 前台服务类型进入前台，
            // 然后才能调用 getMediaProjection()/createVirtualDisplay()。
            goForeground(true, "正在开启网页投屏…");
            int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
            Intent resultData = intent.getParcelableExtra(EXTRA_RESULT_DATA);
            boolean started = screenCapture.startFromIntent(resultCode, resultData);
            goForeground(started, started ? "网页投屏已开启" : "投屏启动失败，请在手机上重试");
        } else {
            goForeground(screenCapture.isRunning(),
                    screenCapture.isRunning() ? "网页投屏已开启" : ServerManager.getUrl());
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (screenCapture != null) {
            screenCapture.removeListener(screenListener);
            screenCapture.stop();
        }
        ServerManager.stop();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "照片共享服务",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("保持手机照片在局域网内可访问");
            channel.setShowBadge(false);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.createNotificationChannel(channel);
            }
        }
    }

    private void goForeground(boolean includeProjectionType, String text) {
        Notification notification = buildNotification(text);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                int types = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
                if (includeProjectionType) {
                    types |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
                }
                startForeground(NOTIFICATION_ID, notification, types);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (Throwable t) {
            // 个别系统在投屏刚启动时还不允许 mediaProjection 类型，退回 dataSync 保持服务存活
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    startForeground(NOTIFICATION_ID, notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
                } else {
                    startForeground(NOTIFICATION_ID, notification);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private Notification buildNotification(String text) {
        Intent intent = new Intent(this, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0, intent, flags);

        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(R.drawable.ic_stat_photo)
                .setContentTitle("Kizuna 局域网共享")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .setShowWhen(false);
        return builder.build();
    }
}
