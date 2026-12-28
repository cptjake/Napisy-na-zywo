package org.vosk.livesubtitle;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.RadioButton;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.IOException;

/** Start screen: pick a language and a sound source, then start the caption overlay. */
public class CaptionActivity extends AppCompatActivity {
    private static final int REQUEST_PERMISSIONS = 1;
    private static final int REQUEST_OVERLAY = 2;
    private static final int REQUEST_PROJECTION = 3;
    private static final String PREF_LANGUAGE = "language";
    private static final String PREF_MICROPHONE = "microphone";

    private SharedPreferences prefs;
    private Spinner languages;
    private RadioButton microphone;
    private RadioButton plainText;
    private CheckBox timestamps;
    private Button toggle;
    private TextView status;
    private View lastFile;
    private boolean downloading;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_caption);
        prefs = getSharedPreferences(CaptionService.PREFS, MODE_PRIVATE);
        languages = findViewById(R.id.caption_language);
        microphone = findViewById(R.id.caption_source_microphone);
        plainText = findViewById(R.id.caption_format_txt);
        timestamps = findViewById(R.id.caption_timestamps);
        toggle = findViewById(R.id.caption_toggle);
        status = findViewById(R.id.caption_status);
        lastFile = findViewById(R.id.caption_last_file);

        ArrayAdapter<CaptionLanguage> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, CaptionLanguage.values());
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        languages.setAdapter(adapter);
        languages.setSelection(prefs.getInt(PREF_LANGUAGE, 0));
        microphone.setChecked(prefs.getBoolean(PREF_MICROPHONE, false));
        plainText.setChecked(!prefs.getBoolean(CaptionService.PREF_DOCUMENT, true));
        timestamps.setChecked(prefs.getBoolean(CaptionService.PREF_TIMESTAMPS, false));

        findViewById(R.id.caption_open).setOnClickListener(v -> openTranscript(Intent.ACTION_VIEW));
        findViewById(R.id.caption_share).setOnClickListener(v -> openTranscript(Intent.ACTION_SEND));
        findViewById(R.id.caption_translation_mode).setOnClickListener(
                v -> startActivity(new Intent(this, MainActivity.class)));

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            toggle.setEnabled(false);
            status.setText(R.string.caption_requires_android_10);
            return;
        }
        toggle.setOnClickListener(v -> {
            if (CaptionService.isRunning()) {
                CaptionService.stop(this);
            } else {
                prefs.edit()
                        .putInt(PREF_LANGUAGE, languages.getSelectedItemPosition())
                        .putBoolean(PREF_MICROPHONE, microphone.isChecked())
                        .putBoolean(CaptionService.PREF_DOCUMENT, !plainText.isChecked())
                        .putBoolean(CaptionService.PREF_TIMESTAMPS, timestamps.isChecked())
                        .apply();
                continueStart();
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            CaptionService.setStateListener(this::refresh);
            refresh();
        }
    }

    @Override
    protected void onStop() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) CaptionService.setStateListener(null);
        super.onStop();
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private void refresh() {
        boolean running = CaptionService.isRunning();
        toggle.setText(running ? R.string.caption_stop : R.string.caption_start);
        toggle.setEnabled(!downloading);
        languages.setEnabled(!running && !downloading);
        String name = prefs.getString(CaptionService.PREF_LAST_NAME, null);
        lastFile.setVisibility(name == null ? View.GONE : View.VISIBLE);
        ((TextView) findViewById(R.id.caption_last_name)).setText(name);
    }

    /** Asks for whatever is still missing; each answer comes back here until captions can start. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private void continueStart() {
        CaptionLanguage language = (CaptionLanguage) languages.getSelectedItem();
        if (!granted(Manifest.permission.RECORD_AUDIO)) {
            // The notification permission is optional, so it is only asked for along the way.
            ActivityCompat.requestPermissions(this, Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                    : new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_PERMISSIONS);
        } else if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.caption_allow_overlay, Toast.LENGTH_LONG).show();
            startActivityForResult(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())), REQUEST_OVERLAY);
        } else if (!language.isReady(this)) {
            download(language);
        } else if (microphone.isChecked()) {
            CaptionService.start(this, language, null);
        } else {
            startActivityForResult(getSystemService(MediaProjectionManager.class)
                    .createScreenCaptureIntent(), REQUEST_PROJECTION);
        }
    }

    private boolean granted(String permission) {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != REQUEST_PERMISSIONS || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        if (granted(Manifest.permission.RECORD_AUDIO)) continueStart();
        else status.setText(R.string.caption_allow_audio);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        if (requestCode == REQUEST_OVERLAY) {
            if (Settings.canDrawOverlays(this)) continueStart();
            else status.setText(R.string.caption_allow_overlay);
        } else if (requestCode == REQUEST_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                status.setText("");
                CaptionService.start(this, (CaptionLanguage) languages.getSelectedItem(), data);
            } else {
                status.setText(R.string.caption_allow_capture);
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private void download(CaptionLanguage language) {
        downloading = true;
        refresh();
        status.setText(getString(R.string.caption_downloading, language.label, 0));
        File target = language.directory(getApplicationContext());
        new Thread(() -> {
            String error = null;
            try {
                ModelDownloader.download(language.url(), target, percent -> runOnUiThread(
                        () -> status.setText(getString(R.string.caption_downloading, language.label, percent))));
            } catch (IOException e) {
                error = e.toString();
            }
            String failure = error;
            runOnUiThread(() -> {
                downloading = false;
                if (isDestroyed()) return;
                refresh();
                status.setText(failure == null
                        ? getString(R.string.caption_downloaded)
                        : getString(R.string.caption_download_failed, failure));
            });
        }, "model-download").start();
    }

    private void openTranscript(String action) {
        Uri uri = Uri.parse(prefs.getString(CaptionService.PREF_LAST_URI, ""));
        String name = prefs.getString(CaptionService.PREF_LAST_NAME, "");
        String type = name.endsWith(".docx") ? TranscriptDocument.MIME_TYPE : "text/plain";
        Intent intent = new Intent(action).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (Intent.ACTION_SEND.equals(action)) {
            intent.setType(type).putExtra(Intent.EXTRA_STREAM, uri);
        } else {
            intent.setDataAndType(uri, type);
        }
        try {
            startActivity(Intent.createChooser(intent, null));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.caption_no_app, Toast.LENGTH_LONG).show();
        }
    }
}
