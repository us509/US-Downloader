package com.myapp.downloader;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final Pattern URL_PATTERN = Pattern.compile("https?://\\S+");

    private EditText linkBox;
    private boolean fromShare;
    private RadioButton audioButton;
    private Spinner formatSpinner;
    private Spinner qualitySpinner;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        int pad = (int) (16 * getResources().getDisplayMetrics().density);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        root.setFitsSystemWindows(true);

        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView title = new TextView(this);
        title.setText("US Downloader");
        title.setTextSize(24);
        if (Build.VERSION.SDK_INT >= 28) {
            title.setAccessibilityHeading(true);
        }
        content.addView(title);

        linkBox = new EditText(this);
        linkBox.setId(View.generateViewId());
        linkBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        addLabel(content, "Video ka link", linkBox);
        content.addView(linkBox);

        RadioGroup group = new RadioGroup(this);
        RadioButton videoButton = new RadioButton(this);
        videoButton.setId(View.generateViewId());
        videoButton.setText("Video");
        audioButton = new RadioButton(this);
        audioButton.setId(View.generateViewId());
        audioButton.setText("Audio");
        group.addView(videoButton);
        group.addView(audioButton);
        group.check(videoButton.getId());
        content.addView(group);

        formatSpinner = new Spinner(this);
        formatSpinner.setId(View.generateViewId());
        addLabel(content, "Format", formatSpinner);
        content.addView(formatSpinner);

        qualitySpinner = new Spinner(this);
        qualitySpinner.setId(View.generateViewId());
        addLabel(content, "Quality", qualitySpinner);
        content.addView(qualitySpinner);

        showChoices(false);
        group.setOnCheckedChangeListener((g, id) -> showChoices(id == audioButton.getId()));

        Button download = new Button(this);
        download.setText("Download");
        download.setOnClickListener(v -> startDownload());
        root.addView(download);

        Button settings = new Button(this);
        settings.setText("Settings");
        settings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        root.addView(settings);

        setContentView(root);
        readShare(getIntent());
        askPermissions();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readShare(intent);
    }

    private void addLabel(LinearLayout parent, String text, View target) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setLabelFor(target.getId());
        parent.addView(label);
    }

    private void showChoices(boolean audio) {
        String[] formats = audio
                ? new String[]{"MP3", "M4A", "OPUS", "WAV"}
                : new String[]{"MP4", "MKV"};
        String[] qualities = audio
                ? new String[]{"Best", "320 kbps", "256 kbps", "192 kbps",
                "128 kbps", "96 kbps", "64 kbps"}
                : new String[]{"Best", "2160p", "1440p", "1080p", "720p",
                "480p", "360p", "240p", "144p"};
        fill(formatSpinner, formats);
        fill(qualitySpinner, qualities);
        if (!audio) {
            qualitySpinner.setSelection(4);
        }
    }

    private void fill(Spinner spinner, String[] items) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
    }

    private static String findUrl(String text) {
        if (text == null) {
            return null;
        }
        Matcher matcher = URL_PATTERN.matcher(text);
        return matcher.find() ? matcher.group() : null;
    }

    private void readShare(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) {
            return;
        }
        fromShare = false;
        String url = findUrl(intent.getStringExtra(Intent.EXTRA_TEXT));
        if (url != null) {
            linkBox.setText(url);
            fromShare = true;
            SettingsActivity.mark(this, "Share se link", true, "");
        } else {
            SettingsActivity.mark(this, "Share se link", false, "link nahin mila");
            toast("Is share mein link nahin mila");
        }
    }

    private void askPermissions() {
        List<String> needed = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!hasStorage()) {
            needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
        if (!needed.isEmpty()) {
            requestPermissions(needed.toArray(new String[0]), 1);
        }
    }

    private boolean hasStorage() {
        return Build.VERSION.SDK_INT >= 30
                || checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void startDownload() {
        String url = findUrl(linkBox.getText().toString());
        if (url == null) {
            toast("Pehle sahi link dein");
            return;
        }
        if (!hasStorage()) {
            toast("Storage ki ijazat dein, phir Download dabayein");
            askPermissions();
            return;
        }
        Intent service = new Intent(this, DownloadService.class);
        service.putExtra("url", url);
        service.putExtra("audio", audioButton.isChecked());
        service.putExtra("format", formatSpinner.getSelectedItem().toString());
        service.putExtra("quality", qualitySpinner.getSelectedItem().toString());
        if (Build.VERSION.SDK_INT >= 26) {
            startForegroundService(service);
        } else {
            startService(service);
        }
        if (!fromShare) {
            SettingsActivity.mark(this, "Link paste", true, "");
        }
        toast("Download shuru ho gaya");
        finish();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
