package com.myapp.downloader;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.MediaScannerConnection;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import kotlin.Unit;
import kotlin.jvm.functions.Function3;

public class DownloadService extends Service {

    private static final String TAG = "USDownloader";
    private static final String PROGRESS_CHANNEL = "progress";
    private static final String DONE_CHANNEL = "done";
    private static final String CANCEL = "com.myapp.downloader.CANCEL";
    private static final int PROGRESS_ID = 1;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<String> cancelled = ConcurrentHashMap.newKeySet();
    private NotificationManager manager;
    private volatile String currentId;
    private int pending;
    private int lastStartId;

    @Override
    public void onCreate() {
        super.onCreate();
        manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(new NotificationChannel(
                    PROGRESS_CHANNEL, "Download jari", NotificationManager.IMPORTANCE_LOW));
            manager.createNotificationChannel(new NotificationChannel(
                    DONE_CHANNEL, "Download mukammal", NotificationManager.IMPORTANCE_DEFAULT));
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        lastStartId = startId;
        if (intent == null) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (CANCEL.equals(intent.getAction())) {
            String id = currentId;
            if (id != null) {
                cancelled.add(id);
                YoutubeDL.getInstance().destroyProcessById(id);
            }
            if (pending == 0) {
                stopSelf(startId);
            }
            return START_NOT_STICKY;
        }

        Notification notification = progressNotification("Tayyari ho rahi hai", -1);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(PROGRESS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(PROGRESS_ID, notification);
        }

        pending++;
        String url = intent.getStringExtra("url");
        boolean audio = intent.getBooleanExtra("audio", false);
        String format = intent.getStringExtra("format");
        String quality = intent.getStringExtra("quality");
        String id = "job" + System.currentTimeMillis() + "_" + startId;

        executor.execute(() -> {
            download(id, url, audio, format, quality);
            main.post(() -> {
                pending--;
                if (pending == 0) {
                    stopForeground(true);
                    stopSelf(lastStartId);
                }
            });
        });
        return START_NOT_STICKY;
    }

    private void download(String id, String url, boolean audio, String format, String quality) {
        currentId = id;
        File temp = new File(getExternalFilesDir(null), id);
        try {
            YoutubeDL.getInstance().init(getApplicationContext());
            FFmpeg.getInstance().init(getApplicationContext());
            update(false);

            try {
                run(id, url, audio, format, quality, temp);
            } catch (Exception first) {
                if (cancelled.contains(id)) {
                    throw first;
                }
                Log.w(TAG, "retrying after update", first);
                update(true);
                run(id, url, audio, format, quality, temp);
            }
            if (cancelled.contains(id)) {
                throw new IOException("cancelled");
            }
            publish(temp);
        } catch (Exception e) {
            Log.e(TAG, "download failed", e);
            if (cancelled.contains(id)) {
                showDone("Download cancel ho gaya", url, null);
            } else {
                showDone("Download nakam", String.valueOf(e.getMessage()), null);
            }
        } finally {
            delete(temp);
            currentId = null;
        }
    }

    private void run(String id, String url, boolean audio, String format, String quality, File temp)
            throws Exception {
        delete(temp);
        if (!temp.mkdirs()) {
            throw new IOException("Temporary folder nahin bana");
        }
        YoutubeDLRequest request = new YoutubeDLRequest(url);
        request.addOption("--no-playlist");
        request.addOption("--no-mtime");
        request.addOption("-o", temp.getAbsolutePath() + "/%(title).60B [%(id).40B].%(ext)s");
        String number = quality.replaceAll("[^0-9]", "");

        if (audio) {
            request.addOption("-f", "ba/b");
            request.addOption("-x");
            request.addOption("--audio-format", format.toLowerCase(java.util.Locale.US));
            request.addOption("--audio-quality", number.isEmpty() ? "0" : number + "K");
        } else {
            String container = format.toLowerCase(java.util.Locale.US);
            String sort = number.isEmpty() ? "res" : "res:" + number;
            if (container.equals("mp4")) {
                sort = sort + ",vcodec:h264,acodec:aac";
            }
            request.addOption("-f", "bv*+ba/b");
            request.addOption("-S", sort);
            request.addOption("--merge-output-format", container);
            request.addOption("--remux-video", container);
        }

        Function3<Float, Long, String, Unit> callback = new Function3<Float, Long, String, Unit>() {
            private long lastUpdate;

            @Override
            public Unit invoke(Float progress, Long eta, String line) {
                long now = System.currentTimeMillis();
                if (now - lastUpdate > 1000 && !cancelled.contains(id)) {
                    lastUpdate = now;
                    int percent = progress == null ? -1 : (int) progress.floatValue();
                    manager.notify(PROGRESS_ID, progressNotification("Download ho raha hai", percent));
                }
                return Unit.INSTANCE;
            }
        };
        if (cancelled.contains(id)) {
            throw new IOException("cancelled");
        }
        YoutubeDL.getInstance().execute(request, id, callback);
    }

    private void update(boolean force) {
        SharedPreferences prefs = getSharedPreferences("app", MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (!force && now - prefs.getLong("updated", 0) < 24L * 60 * 60 * 1000) {
            return;
        }
        try {
            manager.notify(PROGRESS_ID, progressNotification("Downloader update ho raha hai", -1));
            YoutubeDL.getInstance().updateYoutubeDL(
                    getApplicationContext(), YoutubeDL.UpdateChannel._STABLE);
            prefs.edit().putLong("updated", now).apply();
        } catch (Exception e) {
            Log.w(TAG, "update failed", e);
        }
    }

    private void publish(File temp) throws IOException {
        File folder = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "USDownloader");
        if (!folder.isDirectory() && !folder.mkdirs()) {
            throw new IOException("Download folder nahin bana");
        }
        File[] files = temp.listFiles();
        int saved = 0;
        if (files != null) {
            for (File file : files) {
                String name = file.getName();
                if (!file.isFile() || name.endsWith(".part") || name.endsWith(".ytdl")) {
                    continue;
                }
                File target = new File(folder, name);
                if (target.exists()) {
                    target = new File(folder, System.currentTimeMillis() + " " + name);
                }
                copy(file, target);
                saved++;
                String finalName = target.getName();
                MediaScannerConnection.scanFile(getApplicationContext(),
                        new String[]{target.getAbsolutePath()}, null,
                        (path, uri) -> showDone("Download mukammal", finalName, uri));
            }
        }
        if (saved == 0) {
            throw new IOException("Koi file nahin mili");
        }
    }

    private static void copy(File from, File to) throws IOException {
        try (InputStream in = new FileInputStream(from);
             OutputStream out = new FileOutputStream(to)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
    }

    private static void delete(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                delete(child);
            }
        }
        if (file.exists() && !file.delete()) {
            Log.w(TAG, "could not delete " + file);
        }
    }

    private Notification.Builder builder(String channel) {
        if (Build.VERSION.SDK_INT >= 26) {
            return new Notification.Builder(this, channel);
        }
        return new Notification.Builder(this);
    }

    private Notification progressNotification(String text, int percent) {
        Intent cancel = new Intent(this, DownloadService.class).setAction(CANCEL);
        PendingIntent pendingCancel = PendingIntent.getService(
                this, 0, cancel, PendingIntent.FLAG_IMMUTABLE);
        return builder(PROGRESS_CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(text)
                .setContentText(percent >= 0 ? percent + "%" : "Intezar karein")
                .setProgress(100, Math.max(percent, 0), percent < 0)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Cancel", pendingCancel).build())
                .build();
    }

    private void showDone(String title, String text, android.net.Uri uri) {
        int noteId = (int) (System.nanoTime() & 0x7fffffff);
        Notification.Builder note = builder(DONE_CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true);
        if (uri != null) {
            Intent open = new Intent(Intent.ACTION_VIEW, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_ACTIVITY_NEW_TASK);
            note.setContentIntent(PendingIntent.getActivity(
                    this, noteId, open, PendingIntent.FLAG_IMMUTABLE));
        }
        manager.notify(noteId, note.build());
    }

    @Override
    public void onTimeout(int startId, int fgsType) {
        String id = currentId;
        if (id != null) {
            cancelled.add(id);
            YoutubeDL.getInstance().destroyProcessById(id);
        }
        stopSelf();
    }

    @Override
    public void onDestroy() {
        executor.shutdown();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
