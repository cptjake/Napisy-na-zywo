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
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.RadioButton;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AlertDialog;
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
    private CheckBox tiny;
    private CheckBox book;
    private CheckBox timestamps;
    private Button toggle;
    private TextView status;
    private View lastFile;
    private Button layOut;
    private TextView draftNote;
    private boolean downloading;
    private boolean showsLayout;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_caption);
        prefs = getSharedPreferences(CaptionService.PREFS, MODE_PRIVATE);
        languages = findViewById(R.id.caption_language);
        microphone = findViewById(R.id.caption_source_microphone);
        plainText = findViewById(R.id.caption_format_txt);
        tiny = findViewById(R.id.caption_tiny);
        book = findViewById(R.id.caption_book);
        timestamps = findViewById(R.id.caption_timestamps);
        toggle = findViewById(R.id.caption_toggle);
        status = findViewById(R.id.caption_status);
        lastFile = findViewById(R.id.caption_last_file);
        layOut = findViewById(R.id.caption_lay_out);
        draftNote = findViewById(R.id.caption_draft_note);

        ArrayAdapter<CaptionLanguage> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, CaptionLanguage.values());
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        languages.setAdapter(adapter);
        languages.setSelection(prefs.getInt(PREF_LANGUAGE, 0));
        microphone.setChecked(prefs.getBoolean(PREF_MICROPHONE, false));
        plainText.setChecked(!prefs.getBoolean(CaptionService.PREF_DOCUMENT, true));
        tiny.setEnabled(TinyAsr.isSupported());
        tiny.setChecked(TinyAsr.isSupported() && prefs.getBoolean(CaptionService.PREF_TINY, true));
        boolean bookSupported = BookModel.isSupported(this);
        book.setEnabled(bookSupported);
        book.setChecked(bookSupported && prefs.getBoolean(CaptionService.PREF_BOOK, true));
        if (!bookSupported) book.setText(R.string.caption_book_unsupported);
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
        layOut.setOnClickListener(v -> layOutDraft());
        toggle.setOnClickListener(v -> {
            if (CaptionService.isRunning()) {
                CaptionService.stop(this);
            } else {
                prefs.edit()
                        .putInt(PREF_LANGUAGE, languages.getSelectedItemPosition())
                        .putBoolean(PREF_MICROPHONE, microphone.isChecked())
                        .putBoolean(CaptionService.PREF_DOCUMENT, !plainText.isChecked())
                        .putBoolean(CaptionService.PREF_TINY, tiny.isChecked())
                        .putBoolean(CaptionService.PREF_BOOK, book.isChecked())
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
        int layout = CaptionService.layoutPercent();
        toggle.setText(layout >= 0 ? R.string.caption_layout_skip
                : running ? R.string.caption_stop : R.string.caption_start);
        if (layout >= 0) {
            status.setText(getString(R.string.caption_layout, layout));
            showsLayout = true;
        } else if (showsLayout) {
            status.setText("");
            showsLayout = false;
        }
        boolean draft = !running && PendingBook.load(this) != null;
        layOut.setVisibility(draft ? View.VISIBLE : View.GONE);
        layOut.setEnabled(!downloading);
        draftNote.setVisibility(draft ? View.VISIBLE : View.GONE);
        if (draft) draftNote.setText(getString(R.string.caption_draft, PendingBook.problem(this)));
        toggle.setEnabled(!downloading);
        languages.setEnabled(!running && !downloading);
        String name = prefs.getString(CaptionService.PREF_LAST_NAME, null);
        lastFile.setVisibility(name == null || running ? View.GONE : View.VISIBLE);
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
        } else if (tiny.isChecked() && !TinyAsr.model(this, language).exists()) {
            download(getString(R.string.caption_tiny_name, language.label, TinyAsr.DOWNLOAD_MEGABYTES),
                    TinyAsr.url(language), TinyAsr.model(getApplicationContext(), language));
        } else if (!tiny.isChecked() && !language.isReady(this)) {
            download(language.label, language.url(), language.directory(getApplicationContext()));
        } else if (book.isChecked() && !BookModel.isReady(this)) {
            offerBookModel(this::startCapture);
        } else {
            startCapture();
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private void startCapture() {
        if (microphone.isChecked()) {
            CaptionService.start(this, (CaptionLanguage) languages.getSelectedItem(), null);
        } else {
            startActivityForResult(getSystemService(MediaProjectionManager.class)
                    .createScreenCaptureIntent(), REQUEST_PROJECTION);
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private void layOutDraft() {
        if (BookModel.isReady(this)) CaptionService.layOut(this);
        else offerBookModel(() -> { });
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
    private void offerBookModel(Runnable later) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.caption_book_title)
                .setMessage(getString(R.string.caption_book_message, BookModel.DOWNLOAD_MEGABYTES))
                .setPositiveButton(R.string.caption_book_download, (dialog, which) -> download(
                        getString(R.string.caption_book_name), BookModel.URL, BookModel.directory(this)))
                .setNegativeButton(R.string.caption_book_later, (dialog, which) -> later.run())
                .show();
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private void download(String label, String url, File target) {
        downloading = true;
        refresh();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        status.setText(getString(R.string.caption_downloading, label, 0));
        new Thread(() -> {
            String error = null;
            try {
                ModelDownloader.download(url, target, percent -> runOnUiThread(
                        () -> status.setText(getString(R.string.caption_downloading, label, percent))));
            } catch (IOException | RuntimeException e) {
                error = e.toString();
            }
            String failure = error;
            runOnUiThread(() -> {
                downloading = false;
                if (isDestroyed()) return;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                refresh();
                status.setText(failure == null
                        ? getString(R.string.caption_downloaded)
                        : getString(R.string.caption_download_failed, failure));
                if (failure == null && target.equals(BookModel.directory(this))
                        && PendingBook.load(this) != null && !CaptionService.isRunning()) {
                    CaptionService.layOut(this);
                }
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
