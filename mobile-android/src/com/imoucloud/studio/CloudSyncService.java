package com.imoucloud.studio;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * User-controlled Android Foreground Sync Notification Service.
 * Shows live sync progress & thread count in the status bar with Pause/Resume & Stop actions,
 * letting the user sync on-demand whenever they want.
 */
public final class CloudSyncService extends Service {
    public static final String CHANNEL_ID = "imou_cloud_sync";
    public static final int NOTIF_ID = 4110;
    public static final String ACTION_START = "com.imoucloud.studio.SYNC_START";
    public static final String ACTION_TOGGLE_PAUSE = "com.imoucloud.studio.SYNC_TOGGLE_PAUSE";
    public static final String ACTION_STOP = "com.imoucloud.studio.SYNC_STOP";
    public static final String EXTRA_THREADS = "threads";

    public static volatile boolean isRunning = false;
    public static volatile boolean isPaused = false;
    public static volatile int configuredThreads = 2;
    public static volatile String latestSummary = "Idle";

    private final AtomicBoolean active = new AtomicBoolean(false);
    private Thread workerThread;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (intent != null && intent.hasExtra(EXTRA_THREADS)) {
            configuredThreads = Math.max(1, Math.min(8, intent.getIntExtra(EXTRA_THREADS, 2)));
        }

        if (ACTION_STOP.equals(action)) {
            stopSync();
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE_PAUSE.equals(action)) {
            isPaused = !isPaused;
            updateNotification(isPaused ? "Đã tạm dừng đồng bộ" : latestSummary, 0, 0, !isPaused);
            return START_STICKY;
        }

        ensureChannel();
        isRunning = true;
        isPaused = false;
        latestSummary = "Đang đồng bộ (" + configuredThreads + " luồng)...";
        startForeground(NOTIF_ID, buildNotification(latestSummary, 0, 0, true));

        if (active.compareAndSet(false, true)) {
            workerThread = new Thread(this::syncLoop, "ImouCloudSyncWorker");
            workerThread.setDaemon(true);
            workerThread.start();
        } else {
            updateNotification(latestSummary, 0, 0, true);
        }
        return START_STICKY;
    }

    private void syncLoop() {
        SetupStore store = new SetupStore(this);
        while (active.get()) {
            if (!isPaused) {
                try {
                    String host = store.getPcHostUrl();
                    String tok = store.getPcHostToken();
                    if (!host.isEmpty()) {
                        String line = HostV1Client.fetchSystemStatusLine(host, tok);
                        if (!line.isEmpty()) {
                            latestSummary = configuredThreads + " luồng · " + line;
                        } else {
                            latestSummary = configuredThreads + " luồng · Đang chờ PC Host...";
                        }
                    } else {
                        String at = CloudApiClient.fetchDriveAccessToken(
                            store.getDriveClientId(), store.getDriveClientSecret(), store.getDriveRefreshToken());
                        if (!at.isEmpty()) {
                            CloudApiClient.DriveQuotaState q = CloudApiClient.fetchDriveQuota(at);
                            latestSummary = String.format(java.util.Locale.US,
                                "%d luồng · Drive %.1f/%.1f GB (%.1f%%)",
                                configuredThreads, q.usageBytes / 1e9, q.limitBytes / 1e9, q.usagePercent);
                        } else {
                            latestSummary = configuredThreads + " luồng · Sẵn sàng (chưa kết nối PC/Drive)";
                        }
                    }
                    updateNotification(latestSummary, 0, 0, true);
                } catch (Throwable ignored) {}
            }
            try { Thread.sleep(10_000L); } catch (InterruptedException e) { break; }
        }
    }

    private void stopSync() {
        active.set(false);
        isRunning = false;
        isPaused = false;
        latestSummary = "Đã tắt đồng bộ";
        if (workerThread != null) workerThread.interrupt();
        try { stopForeground(true); } catch (Throwable ignored) {}
        stopSelf();
    }

    @Override
    public void onDestroy() {
        active.set(false);
        isRunning = false;
        super.onDestroy();
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Cloud Sync Progress", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Live Google Drive & PC Host sync status");
                nm.createNotificationChannel(ch);
            }
        }
    }

    private void updateNotification(String text, int progress, int max, boolean indeterminate) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, buildNotification(text, progress, max, indeterminate));
    }

    private Notification buildNotification(String text, int progress, int max, boolean indeterminate) {
        int piFlags = Build.VERSION.SDK_INT >= 23
            ? (PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
            : PendingIntent.FLAG_UPDATE_CURRENT;

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, openIntent, piFlags);

        Intent pauseIntent = new Intent(this, CloudSyncService.class);
        pauseIntent.setAction(ACTION_TOGGLE_PAUSE);
        PendingIntent pausePi = PendingIntent.getService(this, 1, pauseIntent, piFlags);

        Intent stopIntent = new Intent(this, CloudSyncService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 2, stopIntent, piFlags);

        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);

        b.setContentTitle("Imou Cloud Studio · " + (isPaused ? "Tạm dừng" : "Đang đồng bộ"))
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentIntent(openPi)
            .setOngoing(true)
            .addAction(0, isPaused ? "Tiếp tục" : "Tạm dừng", pausePi)
            .addAction(0, "Tắt", stopPi);

        if (!isPaused) {
            b.setProgress(max, progress, indeterminate);
        }
        return b.build();
    }
}
