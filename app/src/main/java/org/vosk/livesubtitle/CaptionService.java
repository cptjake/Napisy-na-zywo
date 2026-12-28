package org.vosk.livesubtitle;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.RequiresApi;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import org.json.JSONException;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.StorageService;

import java.io.IOException;

/**
 * Captures the audio other apps are playing (or the microphone), shows live captions in an overlay
 * and appends every finished sentence to a TXT file.
 */
@RequiresApi(Build.VERSION_CODES.Q)
public class CaptionService extends Service {
    static final String PREFS = "captions";
    static final String PREF_LAST_URI = "last_uri";
    static final String PREF_LAST_NAME = "last_name";

    private static final String TAG = "CaptionService";
    private static final String ACTION_STOP = "stop";
    private static final String EXTRA_LANGUAGE = "language";
    private static final String EXTRA_PROJECTION = "projection";
    private static final String CHANNEL = "captions";
    private static final int NOTIFICATION_ID = 1;
    private static final int SAMPLE_RATE = 16000;
    private static final long SILENCE_HINT_MILLIS = 10000;

    // Touched on the main thread only.
    private static boolean running;
    private static Runnable stateListener;

    private final Handler main = new Handler(Looper.getMainLooper());
    private CaptionOverlay overlay;
    private MediaProjection projection;
    private Thread worker;
    private volatile boolean stopping;

    static boolean isRunning() {
        return running;
    }

    static void setStateListener(Runnable listener) {
        stateListener = listener;
    }

    /** @param projectionResult the granted screen capture intent, or null to use the microphone */
    static void start(Context context, CaptionLanguage language, Intent projectionResult) {
        ContextCompat.startForegroundService(context, new Intent(context, CaptionService.class)
                .putExtra(EXTRA_LANGUAGE, language.name())
                .putExtra(EXTRA_PROJECTION, projectionResult));
    }

    static void stop(Context context) {
        context.startService(new Intent(context, CaptionService.class).setAction(ACTION_STOP));
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP.equals(intent.getAction())) {
            if (worker == null) stopSelf();
            else requestStop();
            return START_NOT_STICKY;
        }
        Intent projectionResult = intent.getParcelableExtra(EXTRA_PROJECTION);
        startInForeground(projectionResult != null);
        if (worker != null) return START_NOT_STICKY;

        CaptionLanguage language = CaptionLanguage.valueOf(intent.getStringExtra(EXTRA_LANGUAGE));
        try {
            if (projectionResult != null) {
                projection = getSystemService(MediaProjectionManager.class)
                        .getMediaProjection(android.app.Activity.RESULT_OK, projectionResult);
                projection.registerCallback(new MediaProjection.Callback() {
                    @Override
                    public void onStop() {
                        requestStop();
                    }
                }, main);
            }
            overlay = new CaptionOverlay(this, this::requestStop);
        } catch (RuntimeException e) {
            Log.e(TAG, "Cannot start captions", e);
            finish(getString(R.string.caption_error, e.getMessage()));
            return START_NOT_STICKY;
        }
        overlay.showStatus(getString(R.string.caption_loading));
        running = true;
        notifyState();
        worker = new Thread(() -> run(language), "captions");
        worker.start();
        return START_NOT_STICKY;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (overlay != null) overlay.onConfigurationChanged();
    }

    @Override
    public void onDestroy() {
        stopping = true;
        releaseUi();
        super.onDestroy();
    }

    private void requestStop() {
        stopping = true;
        if (overlay != null) overlay.showStatus(getString(R.string.caption_saving));
    }

    /** Worker thread: owns the recognizer, the audio record and the file. */
    private void run(CaptionLanguage language) {
        String message;
        AudioRecord record = null;
        try (Model model = new Model(modelPath(language));
             Recognizer recognizer = new Recognizer(model, SAMPLE_RATE);
             TranscriptWriter writer = new TranscriptWriter(this, language.label)) {
            record = createRecord();
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IOException(getString(R.string.caption_audio_busy));
            }
            postStatus(R.string.caption_listening);
            try {
                recognize(record, recognizer, writer);
            } finally {
                if (writer.hasText()) {
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putString(PREF_LAST_URI, writer.uri.toString())
                            .putString(PREF_LAST_NAME, writer.name)
                            .apply();
                }
            }
            message = writer.hasText()
                    ? getString(R.string.caption_saved, TranscriptWriter.FOLDER + "/" + writer.name)
                    : getString(R.string.caption_nothing);
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "Captions failed", e);
            message = getString(R.string.caption_error, e.getMessage());
        } finally {
            if (record != null) record.release();
        }
        String result = message;
        main.post(() -> finish(result));
    }

    private void recognize(AudioRecord record, Recognizer recognizer, TranscriptWriter writer) throws IOException {
        short[] buffer = new short[SAMPLE_RATE / 10];
        long start = SystemClock.elapsedRealtime();
        long sentenceStart = -1;
        boolean heardSound = false;
        boolean hintShown = false;
        String lastPartial = "";

        while (!stopping) {
            // Non-blocking, so that stopping never waits for a source that delivers nothing.
            int read = record.read(buffer, 0, buffer.length, AudioRecord.READ_NON_BLOCKING);
            if (read < 0) throw new IOException(getString(R.string.caption_audio_lost, read));
            long now = SystemClock.elapsedRealtime() - start;
            if (!heardSound) {
                heardSound = hasSound(buffer, read);
                if (heardSound && hintShown) {
                    postStatus(R.string.caption_listening);
                } else if (!heardSound && !hintShown && now > SILENCE_HINT_MILLIS) {
                    hintShown = true;
                    postStatus(projection != null ? R.string.caption_silence : R.string.caption_silence_mic);
                }
            }
            if (read == 0) {
                SystemClock.sleep(20);
                continue;
            }
            if (recognizer.acceptWaveForm(buffer, read)) {
                addSentence(field(recognizer.getResult(), "text"), sentenceStart, writer);
                sentenceStart = -1;
                lastPartial = "";
            } else {
                String partial = field(recognizer.getPartialResult(), "partial");
                if (!partial.equals(lastPartial)) {
                    if (sentenceStart < 0) sentenceStart = now;
                    lastPartial = partial;
                    main.post(() -> {
                        if (overlay != null) overlay.showPartial(partial);
                    });
                }
            }
        }
        addSentence(field(recognizer.getFinalResult(), "text"), sentenceStart, writer);
    }

    private void addSentence(String sentence, long sentenceStart, TranscriptWriter writer) throws IOException {
        if (sentence.isEmpty()) return;
        writer.append(Math.max(0, sentenceStart), sentence);
        main.post(() -> {
            if (overlay != null) overlay.addSentence(sentence);
        });
    }

    private String modelPath(CaptionLanguage language) throws IOException {
        return language.isBundled()
                ? StorageService.sync(this, language.code, "model")
                : language.directory(this).getAbsolutePath();
    }

    @SuppressLint("MissingPermission") // CaptionActivity only starts the service once it is granted
    private AudioRecord createRecord() {
        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build();
        AudioRecord.Builder builder = new AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(SAMPLE_RATE * 2 * 4); // 4 s, to ride out slow recognition
        if (projection != null) {
            builder.setAudioPlaybackCaptureConfig(new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build());
        } else {
            builder.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION);
        }
        return builder.build();
    }

    private static boolean hasSound(short[] samples, int count) {
        for (int i = 0; i < count; i++) if (samples[i] != 0) return true;
        return false;
    }

    private static String field(String json, String name) {
        try {
            return new JSONObject(json).optString(name).trim();
        } catch (JSONException e) {
            return "";
        }
    }

    private void postStatus(int message) {
        main.post(() -> {
            if (overlay != null) overlay.showStatus(getString(message));
        });
    }

    private void finish(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        releaseUi();
        stopForeground(true);
        stopSelf();
    }

    private void releaseUi() {
        if (overlay != null) {
            overlay.remove();
            overlay = null;
        }
        if (projection != null) {
            projection.stop();
            projection = null;
        }
        if (running) {
            running = false;
            notifyState();
        }
    }

    private static void notifyState() {
        if (stateListener != null) stateListener.run();
    }

    private void startInForeground(boolean capturesPlayback) {
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(
                CHANNEL, getString(R.string.caption_channel), NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, CaptionService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, CaptionActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_caption)
                .setContentTitle(getString(R.string.caption_notification))
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(0, getString(R.string.caption_stop), stop)
                .build();
        if (capturesPlayback) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }
}
