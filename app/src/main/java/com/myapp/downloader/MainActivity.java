package com.myapp.downloader;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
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

import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import org.json.JSONObject;

import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import kotlin.Unit;
import kotlin.jvm.functions.Function3;

public class MainActivity extends Activity {

    private static final Pattern URL_PATTERN = Pattern.compile("https?://\\S+");

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable loadInfo = this::fetchInfo;
    private EditText linkBox;
    private RadioButton audioButton;
    private Spinner formatSpinner;
    private Spinner qualitySpinner;
    private TextView sizeText;
    private JSONObject info;
    private String infoUrl;
    private volatile String infoProcess;
    private boolean fromShare;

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
        boolean audioSaved = SettingsActivity.prefs(this).getBoolean("p_audio", false);
        group.check(audioSaved ? audioButton.getId() : videoButton.getId());
        content.addView(group);

        formatSpinner = new Spinner(this);
        formatSpinner.setId(View.generateViewId());
        addLabel(content, "Format", formatSpinner);
        content.addView(formatSpinner);

        qualitySpinner = new Spinner(this);
        qualitySpinner.setId(View.generateViewId());
        addLabel(content, "Quality", qualitySpinner);
        content.addView(qualitySpinner);

        sizeText = new TextView(this);
        sizeText.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(sizeText);

        showChoices(audioSaved);
        group.setOnCheckedChangeListener((g, id) -> {
            boolean audio = id == audioButton.getId();
            SettingsActivity.prefs(this).edit().putBoolean("p_audio", audio).apply();
            showChoices(audio);
            showSize();
        });

        AdapterView.OnItemSelectedListener saver = new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                saveChoice();
                showSize();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        };
        formatSpinner.setOnItemSelectedListener(saver);
        qualitySpinner.setOnItemSelectedListener(saver);

        linkBox.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                main.removeCallbacks(loadInfo);
                main.postDelayed(loadInfo, 800);
            }
        });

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
        new Thread(() -> Engine.update(getApplicationContext(), false)).start();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readShare(intent);
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(loadInfo);
        stopInfo();
        infoUrl = null;
        super.onDestroy();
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
                ? new String[]{"Auto (best)", "320 kbps", "256 kbps", "192 kbps",
                "128 kbps", "96 kbps", "64 kbps"}
                : new String[]{"Auto (best)", "2160p", "1440p", "1080p", "720p",
                "480p", "360p", "240p", "144p"};
        String key = audio ? "p_a" : "p_v";
        SharedPreferences prefs = SettingsActivity.prefs(this);
        fill(formatSpinner, formats, prefs.getString(key + "format", formats[0]));
        fill(qualitySpinner, qualities, prefs.getString(key + "quality", qualities[0]));
    }

    private void fill(Spinner spinner, String[] items, String saved) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(Math.max(0, Arrays.asList(items).indexOf(saved)));
    }

    private void saveChoice() {
        if (formatSpinner.getSelectedItem() == null || qualitySpinner.getSelectedItem() == null) {
            return;
        }
        String key = audioButton.isChecked() ? "p_a" : "p_v";
        SettingsActivity.prefs(this).edit()
                .putString(key + "format", formatSpinner.getSelectedItem().toString())
                .putString(key + "quality", qualitySpinner.getSelectedItem().toString())
                .apply();
        SettingsActivity.mark(this, "Pasand yaad rakhna", true, "");
    }

    private static String findUrl(String text) {
        if (text == null) {
            return null;
        }
        Matcher matcher = URL_PATTERN.matcher(text);
        return matcher.find() ? matcher.group() : null;
    }

    private void readShare(Intent intent) {
        fromShare = false;
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) {
            return;
        }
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

    private void stopInfo() {
        if (infoProcess != null) {
            YoutubeDL.getInstance().destroyProcessById(infoProcess);
            infoProcess = null;
        }
    }

    private void fetchInfo() {
        String url = findUrl(linkBox.getText().toString());
        if (url == null || url.equals(infoUrl)) {
            return;
        }
        stopInfo();
        infoUrl = url;
        info = null;
        sizeText.setText("Size maloom ki ja rahi hai...");
        String process = "info" + System.nanoTime();
        infoProcess = process;
        new Thread(() -> {
            JSONObject result = null;
            String error = "";
            Engine.update(getApplicationContext(), false);
            DownloadService.ENGINE.readLock().lock();
            try {
                DownloadService.initEngine(getApplicationContext());
                YoutubeDLRequest request = new YoutubeDLRequest(url);
                request.addOption("--dump-single-json");
                request.addOption("--no-playlist");
                request.addOption("--no-update");
                Function3<Float, Long, String, Unit> silent =
                        new Function3<Float, Long, String, Unit>() {
                            @Override
                            public Unit invoke(Float progress, Long eta, String line) {
                                return Unit.INSTANCE;
                            }
                        };
                for (int attempt = 1; result == null; attempt++) {
                    // Screen band ho gayi ya link badal gaya: lookup rok dein.
                    if (!process.equals(infoProcess)) {
                        break;
                    }
                    try {
                        String json =
                                YoutubeDL.getInstance().execute(request, process, silent).getOut();
                        result = new JSONObject(json);
                        try (FileOutputStream out = new FileOutputStream(
                                DownloadService.infoFile(getApplicationContext(), url))) {
                            out.write(json.getBytes(StandardCharsets.UTF_8));
                        }
                    } catch (Exception e) {
                        if (attempt == 2) {
                            throw e;
                        }
                    }
                }
            } catch (Exception e) {
                error = String.valueOf(e.getMessage());
            } finally {
                DownloadService.ENGINE.readLock().unlock();
            }
            JSONObject found = result;
            String failure = error;
            main.post(() -> {
                if (!url.equals(infoUrl) || isDestroyed()) {
                    return;
                }
                infoProcess = null;
                info = found;
                SettingsActivity.mark(this, "Size ka andaza", found != null, failure);
                if (found == null) {
                    SettingsActivity.log(this, "Size nakam: " + failure);
                }
                showSize();
            });
        }).start();
    }

    private long currentSize() {
        if (info == null || formatSpinner.getSelectedItem() == null
                || qualitySpinner.getSelectedItem() == null) {
            return 0;
        }
        return SizeEstimate.bytes(info, audioButton.isChecked(),
                formatSpinner.getSelectedItem().toString(),
                qualitySpinner.getSelectedItem().toString());
    }

    private void showSize() {
        if (infoUrl == null || infoProcess != null) {
            return;
        }
        long bytes = currentSize();
        if (bytes <= 0) {
            sizeText.setText("Size maloom nahin ho saki. Download phir bhi try kar sakte hain.");
        } else {
            sizeText.setText(info.optString("title") + "\nAndazan size: "
                    + SizeEstimate.text(bytes));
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
        if (url.equals(infoUrl) && info != null) {
            service.putExtra("title", info.optString("title"));
            service.putExtra("size", currentSize());
        }
        startForegroundService(service);
        if (!fromShare) {
            SettingsActivity.mark(this, "Link paste", true, "");
        }
        toast("Download started");
        finish();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
