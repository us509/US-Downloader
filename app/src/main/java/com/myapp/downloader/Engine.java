package com.myapp.downloader;

import android.content.Context;
import android.content.SharedPreferences;

import com.yausername.youtubedl_android.YoutubeDL;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Keeps yt-dlp new: library updater first, then a direct download from GitHub. */
final class Engine {

    private static final String DIRECT =
            "https://github.com/yt-dlp/yt-dlp-nightly-builds/releases/latest/download/yt-dlp";

    private Engine() {
    }

    static void update(Context context, boolean force) {
        // Bahut se downloads fail hon to bhi ek ghante mein ek hi forced update.
        long since = System.currentTimeMillis()
                - SettingsActivity.prefs(context).getLong("updated", 0);
        if ((force && since < 60L * 60 * 1000) || (!force && fresh(context))) {
            return;
        }
        DownloadService.ENGINE.writeLock().lock();
        try {
            SharedPreferences prefs = SettingsActivity.prefs(context);
            if (!force && fresh(context)) {
                return;
            }
            long now = System.currentTimeMillis();
            DownloadService.initEngine(context);
            try {
                YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel._NIGHTLY);
                SettingsActivity.log(context, "Update: library se ho gaya");
            } catch (Exception first) {
                SettingsActivity.log(context, "Library update nakam: " + first.getMessage());
                direct(context);
                String date = new SimpleDateFormat("dd-MM-yyyy", Locale.US).format(new Date());
                prefs.edit().putString("direct", date).apply();
                SettingsActivity.log(context, "Update: GitHub se seedha ho gaya");
            }
            prefs.edit().putLong("updated", now).apply();
            SettingsActivity.mark(context, "Downloader update", true, "");
        } catch (Exception e) {
            SettingsActivity.mark(context, "Downloader update", false, String.valueOf(e.getMessage()));
            SettingsActivity.log(context, "Update nakam: " + e);
        } finally {
            DownloadService.ENGINE.writeLock().unlock();
        }
    }

    private static boolean fresh(Context context) {
        long last = SettingsActivity.prefs(context).getLong("updated", 0);
        return System.currentTimeMillis() - last < 24L * 60 * 60 * 1000;
    }

    private static void direct(Context context) throws IOException {
        File target = find(context.getNoBackupFilesDir());
        if (target == null) {
            throw new IOException("yt-dlp file nahin mili");
        }
        File fresh = new File(target.getParentFile(), "yt-dlp.new");
        HttpURLConnection connection = (HttpURLConnection) new URL(DIRECT).openConnection();
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(60000);
        try (InputStream in = connection.getInputStream();
             OutputStream out = new FileOutputStream(fresh)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        } finally {
            connection.disconnect();
        }
        int expected = connection.getContentLength();
        if (fresh.length() < 1000000 || (expected > 0 && fresh.length() != expected)) {
            throw new IOException("update file adhoori hai");
        }
        if (!fresh.renameTo(target)) {
            throw new IOException("update file lag nahin saki");
        }
    }

    private static File find(File folder) {
        File[] children = folder.listFiles();
        if (children == null) {
            return null;
        }
        for (File child : children) {
            if (child.isFile() && child.getName().equals("yt-dlp")) {
                return child;
            }
            if (child.isDirectory()) {
                File found = find(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
