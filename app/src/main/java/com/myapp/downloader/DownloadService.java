package com.myapp.downloader;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaScannerConnection;
import android.net.Uri;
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
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import kotlin.Unit;
import kotlin.jvm.functions.Function3;

public class DownloadService extends Service {

    private static final String TAG = "USDownloader";
    private static final String PROGRESS_CHANNEL = "progress";
    private static final String DONE_CHANNEL = "done";
    private static final String CANCEL = "com.myapp.downloader.CANCEL";
    private static final int SERVICE_ID = 1;
    private static final Pattern PERCENT = Pattern.compile("(\\d{1,3})(?:\\.\\d+)?%");
    private static final Pattern SPEED = Pattern.compile("at\\s+([\\d.]+[KMG]?i?B)");
    private static final Pattern TOTAL = Pattern.compile("of\\s+~?\\s*([\\d.]+[KMG]?i?B)");
    static final ReadWriteLock ENGINE = new ReentrantReadWriteLock();

    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<String> active = ConcurrentHashMap.newKeySet();
    private final Set<String> cancelled = ConcurrentHashMap.newKeySet();
    private NotificationManager manager;
    private int pending;
    private int lastStartId;

    @Override
    public void onCreate() {
        super.onCreate();
        manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        File[] old = getExternalFilesDir(null) == null ? null : getExternalFilesDir(null).listFiles();
        if (old != null) {
            for (File folder : old) {
                if (folder.getName().startsWith("job")) {
                    delete(folder);
                }
            }
        }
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
            cancel(intent.getStringExtra("id"));
            if (pending == 0) {
                stopSelf(startId);
            }
            return START_NOT_STICKY;
        }

        Notification summary = builder(PROGRESS_CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("US Downloader is running")
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(SERVICE_ID, summary, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(SERVICE_ID, summary);
        }

        pending++;
        String url = intent.getStringExtra("url");
        boolean audio = intent.getBooleanExtra("audio", false);
        String format = intent.getStringExtra("format");
        String quality = intent.getStringExtra("quality");
        int noteId = (int) (System.currentTimeMillis() & 0x7fffffff);
        String id = "job" + noteId;
        active.add(id);
        String title = intent.getStringExtra("title");
        long expected = intent.getLongExtra("size", 0);
        String name = title != null && !title.isEmpty() ? title
                : (audio ? "Audio " : "Video ") + format;
        if (expected > 0) {
            name = name + " (" + SizeEstimate.text(expected) + ")";
        }
        String label = name;
        progress(id, noteId, label, "Waiting", -1);

        executor.execute(() -> {
            download(id, noteId, url, audio, format, quality, label);
            main.post(() -> {
                active.remove(id);
                manager.cancel(noteId);
                pending--;
                if (pending == 0) {
                    stopForeground(true);
                    stopSelf(lastStartId);
                }
            });
        });
        return START_NOT_STICKY;
    }

    private void cancel(String id) {
        if (id != null && active.contains(id)) {
            cancelled.add(id);
            YoutubeDL.getInstance().destroyProcessById(id);
            SettingsActivity.mark(this, "Cancel", true, "");
        }
    }

    private static String site(String url) {
        String host = Uri.parse(url).getHost();
        host = host == null ? "" : host.toLowerCase(Locale.US);
        if (host.contains("youtu")) {
            return "YouTube";
        }
        if (host.contains("tiktok")) {
            return "TikTok";
        }
        if (host.contains("facebook") || host.contains("fb.")) {
            return "Facebook";
        }
        if (host.contains("instagram")) {
            return "Instagram";
        }
        return "Doosri site";
    }

    static synchronized void initEngine(Context context) throws Exception {
        YoutubeDL.getInstance().init(context);
        FFmpeg.getInstance().init(context);
    }

    private void download(String id, int noteId, String url, boolean audio,
                          String format, String quality, String label) {
        File temp = new File(getExternalFilesDir(null), id);
        String kind = (audio ? "Audio " : "Video ") + format + " " + quality;
        String site = site(url);
        long began = System.currentTimeMillis();
        SettingsActivity.log(this, "Shuru: " + site + ", " + kind);
        try {
            if (cancelled.contains(id)) {
                throw new IOException("cancelled");
            }
            progress(id, noteId, label, "Preparing", -1);
            initEngine(getApplicationContext());
            progress(id, noteId, label, "Checking for update", -1);
            Engine.update(getApplicationContext(), false);

            Exception last = null;
            boolean done = false;
            // 1 aam, 2 combined file, 3 android_vr, 6 tv_simply, 4 nightly update, 5 tikwm
            int[] attempts;
            if (site.equals("TikTok")) {
                attempts = new int[]{5, 1, 4};
            } else if (site.equals("YouTube")) {
                attempts = audio ? new int[]{1, 2, 3, 6, 4} : new int[]{1, 3, 6, 4};
            } else {
                attempts = audio ? new int[]{1, 2, 4} : new int[]{1, 4};
            }
            for (int attempt : attempts) {
                if (done) {
                    break;
                }
                if (cancelled.contains(id)) {
                    throw new IOException("cancelled");
                }
                if (attempt == 4) {
                    Engine.update(getApplicationContext(), true);
                }
                try {
                    run(id, noteId, url, audio, format, quality, label, temp, attempt);
                    done = true;
                    if (attempt == 5) {
                        SettingsActivity.mark(this, "TikTok doosra raasta", true, "");
                    }
                    SettingsActivity.log(this, "Tareeqa " + attempt + " kaam kiya");
                } catch (Exception e) {
                    last = e;
                    if (String.valueOf(e.getMessage()).contains("photo post")) {
                        SettingsActivity.log(this, String.valueOf(e.getMessage()));
                        break;
                    }
                    if (attempt == 5) {
                        SettingsActivity.mark(this, "TikTok doosra raasta", false,
                                String.valueOf(e.getMessage()));
                    }
                    SettingsActivity.log(this, "Tareeqa " + attempt + " nakam: " + e.getMessage());
                }
            }
            if (cancelled.contains(id)) {
                throw new IOException("cancelled");
            }
            if (!done) {
                throw last != null ? last : new IOException("Download nahin hua");
            }
            progress(id, noteId, label, "Saving file", -1);
            long bytes = publish(temp);
            long seconds = Math.max(1, (System.currentTimeMillis() - began) / 1000);
            mark(site, audio, format, quality, true, "");
            SettingsActivity.mark(this, "Background download", true, "");
            if (manager.areNotificationsEnabled()) {
                SettingsActivity.mark(this, "Notification", true, "");
            } else {
                SettingsActivity.mark(this, "Notification", false, "ijazat band hai");
            }
            SettingsActivity.log(this, "Mukammal: " + kind + ", " + SizeEstimate.text(bytes)
                    + ", " + seconds + " second");
        } catch (Exception e) {
            if (cancelled.contains(id)) {
                SettingsActivity.log(this, "Cancel: " + kind);
                showDone("Download cancelled", label, null);
            } else {
                Log.e(TAG, "download failed", e);
                String error = String.valueOf(e.getMessage());
                mark(site, audio, format, quality, false, error);
                SettingsActivity.log(this, "Nakam: " + site + ", " + kind);
                showDone("Download failed", label + "\n" + friendly(error), null);
            }
        } finally {
            delete(temp);
        }
    }

    private static String friendly(String error) {
        if (error.contains("not a bot") || error.contains("403")) {
            return "The site blocked the request. Try again later or switch network.";
        }
        if (error.contains("photo post")) {
            return "This is a photo post. Choose Audio.";
        }
        if (error.contains("Unable to download") || error.contains("resolve host")) {
            return "Check your internet connection and try again.";
        }
        return "See Settings > error report for details.";
    }

    private void mark(String site, boolean audio, String format, String quality,
                      boolean ok, String detail) {
        String type = audio ? "Audio " : "Video ";
        SettingsActivity.mark(this, site, ok, detail);
        SettingsActivity.mark(this, type + format, ok, detail);
        SettingsActivity.mark(this, type + quality, ok, detail);
    }

    private void run(String id, int noteId, String url, boolean audio, String format,
                     String quality, String label, File temp, int attempt) throws Exception {
        delete(temp);
        if (!temp.mkdirs()) {
            throw new IOException("Temporary folder nahin bana");
        }
        TikTok direct = attempt == 5 ? TikTok.find(url, audio) : null;
        YoutubeDLRequest request = new YoutubeDLRequest(direct == null ? url : direct.media);
        request.addOption("--no-update");
        request.addOption("--no-playlist");
        request.addOption("--no-mtime");
        request.addOption("--concurrent-fragments", "8");
        request.addOption("--socket-timeout", "15");
        if (site(url).equals("YouTube")) {
            request.addOption("--http-chunk-size", "10M");
        }
        if (attempt == 3) {
            request.addOption("--extractor-args", "youtube:player_client=android_vr");
        }
        if (attempt == 6) {
            request.addOption("--extractor-args", "youtube:player_client=tv_simply");
        }
        String fileName = direct == null ? "%(title).60B [%(id).40B]" : direct.name;
        request.addOption("-o", temp.getAbsolutePath() + "/" + fileName + ".%(ext)s");
        String number = quality.replaceAll("[^0-9]", "");
        String container = format.toLowerCase(Locale.US);

        if (audio) {
            if (attempt == 2) {
                request.addOption("-f", "18/b/wv*+ba");
            } else {
                request.addOption("-f", container.equals("m4a") ? "ba[ext=m4a]/ba/b" : "ba/b");
            }
            request.addOption("-x");
            request.addOption("--audio-format", container);
            request.addOption("--audio-quality", number.isEmpty() ? "0" : number + "K");
        } else {
            String sort = number.isEmpty() ? "res" : "res:" + number;
            if (container.equals("mp4")) {
                sort = sort + ",vcodec:h264,acodec:aac";
            }
            request.addOption("-f", "bv*+ba/b");
            request.addOption("-S", sort);
            request.addOption("--merge-output-format", container);
            request.addOption("--remux-video", container);
        }

        String media = audio ? "audio" : "video";
        Function3<Float, Long, String, Unit> callback = new Function3<Float, Long, String, Unit>() {
            private long lastUpdate;
            private int percent = -1;
            private String name = label;
            private String stage = "Getting " + media + " details";

            @Override
            public Unit invoke(Float value, Long eta, String line) {
                String text = line == null ? "" : line;
                if (text.startsWith("[download] Destination: ") && name.startsWith(
                        audio ? "Audio " : "Video ")) {
                    String file = new File(text.substring(24)).getName();
                    int end = file.lastIndexOf(" [");
                    if (end > 0) {
                        name = file.substring(0, end);
                    }
                }
                if (text.startsWith("[Merger]") || text.startsWith("[ExtractAudio]")
                        || text.startsWith("[VideoRemuxer]")) {
                    stage = "Converting " + media;
                    percent = -1;
                } else if (text.startsWith("[download]")) {
                    Matcher p = PERCENT.matcher(text);
                    if (p.find()) {
                        percent = Integer.parseInt(p.group(1));
                        stage = "Downloading " + media;
                        Matcher t = TOTAL.matcher(text);
                        if (t.find()) {
                            stage += " of " + t.group(1);
                        }
                        Matcher v = SPEED.matcher(text);
                        if (v.find()) {
                            stage += " at " + v.group(1) + "/s";
                        }
                    }
                }
                long now = System.currentTimeMillis();
                if (now - lastUpdate > 1000 && !cancelled.contains(id)) {
                    lastUpdate = now;
                    progress(id, noteId, name, stage, percent);
                }
                return Unit.INSTANCE;
            }
        };
        ENGINE.readLock().lock();
        try {
            if (cancelled.contains(id)) {
                throw new IOException("cancelled");
            }
            progress(id, noteId, label, "Getting " + media + " details", -1);
            YoutubeDL.getInstance().execute(request, id, callback);
        } finally {
            ENGINE.readLock().unlock();
        }
    }

    private long publish(File temp) throws IOException {
        File folder = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "USDownloader");
        if (!folder.isDirectory() && !folder.mkdirs()) {
            throw new IOException("Download folder nahin bana");
        }
        File[] files = temp.listFiles();
        int saved = 0;
        long bytes = 0;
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
                bytes += target.length();
                String finalName = target.getName();
                MediaScannerConnection.scanFile(getApplicationContext(),
                        new String[]{target.getAbsolutePath()}, null,
                        (path, uri) -> showDone("Download complete", finalName, uri));
            }
        }
        if (saved == 0) {
            throw new IOException("Koi file nahin mili");
        }
        return bytes;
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

    private void progress(String id, int noteId, String kind, String stage, int percent) {
        Intent cancel = new Intent(this, DownloadService.class)
                .setAction(CANCEL)
                .putExtra("id", id);
        PendingIntent pendingCancel = PendingIntent.getService(this, noteId, cancel,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        manager.notify(noteId, builder(PROGRESS_CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(kind)
                .setContentText(percent >= 0 ? percent + "%  " + stage : stage)
                .setProgress(100, Math.max(percent, 0), percent < 0)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Cancel", pendingCancel).build())
                .build());
    }

    private void showDone(String title, String text, Uri uri) {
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
        for (String id : active) {
            cancel(id);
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
