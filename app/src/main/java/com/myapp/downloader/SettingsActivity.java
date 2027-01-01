package com.myapp.downloader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.yausername.youtubedl_android.YoutubeDL;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class SettingsActivity extends Activity {

    static final String VERSION = "1.0";

    static final String[] FEATURES = {
            "Share se link", "Link paste", "Background download", "Notification",
            "Downloader update", "Cancel", "Size ka andaza", "Pasand yaad rakhna",
            "YouTube", "TikTok", "TikTok doosra raasta", "Facebook", "Instagram", "Doosri site",
            "Audio MP3", "Audio M4A", "Audio OPUS", "Audio WAV",
            "Audio Auto (best)", "Audio 320 kbps", "Audio 256 kbps", "Audio 192 kbps",
            "Audio 128 kbps", "Audio 96 kbps", "Audio 64 kbps",
            "Video MP4", "Video MKV",
            "Video Auto (best)", "Video 2160p", "Video 1440p", "Video 1080p", "Video 720p",
            "Video 480p", "Video 360p", "Video 240p", "Video 144p"
    };

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("app", MODE_PRIVATE);
    }

    static void mark(Context context, String feature, boolean ok, String detail) {
        String value = (ok ? "KAAM KIYA" : "NAKAM") + (detail.isEmpty() ? "" : " - " + clean(detail));
        prefs(context).edit().putString("feature_" + feature, value).apply();
    }

    static synchronized void log(Context context, String line) {
        String time = new SimpleDateFormat("dd-MM HH:mm:ss", Locale.US).format(new Date());
        String all = prefs(context).getString("log", "") + time + "  " + clean(line) + "\n";
        if (all.length() > 8000) {
            all = all.substring(all.length() - 8000);
        }
        prefs(context).edit().putString("log", all).apply();
    }

    static synchronized void speed(Context context, String line) {
        String all = prefs(context).getString("speed", "") + line + "\n";
        if (all.length() > 4000) {
            all = all.substring(all.indexOf('\n', all.length() - 4000) + 1);
        }
        prefs(context).edit().putString("speed", all).apply();
    }

    static String clean(String text) {
        String safe = text.replaceAll("https?://\\S+", "[link]");
        return safe.length() > 600 ? safe.substring(safe.length() - 600) : safe;
    }

    private String report() {
        StringBuilder text = new StringBuilder("US Downloader " + VERSION + " report\n");
        text.append("Phone: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(", Android ").append(Build.VERSION.RELEASE).append('\n');
        String engine;
        try {
            engine = YoutubeDL.getInstance().versionName(getApplicationContext());
        } catch (Exception e) {
            engine = null;
        }
        String direct = prefs(this).getString("direct", null);
        if (direct != null) {
            engine = "nightly, GitHub se " + direct;
        }
        text.append("yt-dlp: ").append(engine == null ? "andar wali purani" : engine).append("\n\n");
        for (String feature : FEATURES) {
            text.append(feature).append(": ")
                    .append(prefs(this).getString("feature_" + feature, "test nahin hua"))
                    .append('\n');
        }
        text.append("\nSpeed:\n").append(prefs(this).getString("speed", "abhi koi download nahin\n"));
        text.append("\nLog:\n").append(prefs(this).getString("log", "khali"));
        return text.toString();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("Settings");
        title.setTextSize(24);
        if (Build.VERSION.SDK_INT >= 28) {
            title.setAccessibilityHeading(true);
        }
        root.addView(title);

        addButton(root, "Downloader update karein", () -> {
            Toast.makeText(this, "Update shuru", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                Engine.update(getApplicationContext(), true);
                runOnUiThread(() -> Toast.makeText(getApplicationContext(),
                        prefs(this).getString("feature_Downloader update", ""),
                        Toast.LENGTH_LONG).show());
            }).start();
        });
        addButton(root, "Error report dekhein", () -> show("Error report", report()));
        addButton(root, "Error report share karein", () -> {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_TEXT, report());
            startActivity(Intent.createChooser(send, "Report bhejein"));
        });
        addButton(root, "Report copy karein", () -> {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText("report", report()));
            Toast.makeText(this, "Report copy ho gayi", Toast.LENGTH_SHORT).show();
        });
        addButton(root, "Report saaf karein", () -> {
            SharedPreferences.Editor editor = prefs(this).edit().remove("log").remove("speed");
            for (String feature : FEATURES) {
                editor.remove("feature_" + feature);
            }
            editor.apply();
            Toast.makeText(this, "Report saaf ho gayi", Toast.LENGTH_SHORT).show();
        });
        addButton(root, "About", () -> show("About",
                "US Downloader " + VERSION + "\nVideo aur audio downloader.\n"
                        + "youtubedl-android, yt-dlp, FFmpeg istemal karta hai.\n"
                        + "License: GPL-3.0\n\nTikTok download ke liye video ka link tikwm.com ko bheja jata hai."));
        addButton(root, "Tez download ke tips", () -> show("Tips",
                "Audio ke liye M4A aur Auto chunein: MP3 mein convert karne ka waqt bachta hai.\n"
                        + "Video ke liye 720p ya 480p chunein: file chhoti hoti hai."));
        addButton(root, "Support", () -> show("Support",
                "Masla ho to Settings se Error report share karein aur app banane wale ko bhejein."));
        addButton(root, "Wapas", this::finish);
        setContentView(scroll);
    }

    private void addButton(LinearLayout root, String text, Runnable action) {
        Button button = new Button(this);
        button.setText(text);
        button.setOnClickListener(v -> action.run());
        root.addView(button);
    }

    private void show(String title, String message) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("Band karein", null)
                .show();
    }
}
