package org.vosk.livesubtitle;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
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
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.RequiresApi;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import org.vosk.android.StorageService;

import java.io.Closeable;
import java.io.IOException;
import java.util.List;

/**
 * Captures the audio other apps are playing (or the microphone), shows live captions in an overlay
 * and saves the transcript to a file.
 */
@RequiresApi(Build.VERSION_CODES.Q)
public class CaptionService extends Service {
    static final String PREFS = "captions";
    static final String PREF_LAST_URI = "last_uri";
    static final String PREF_LAST_NAME = "last_name";
    static final String PREF_BOOK = "book_layout";
    static final String PREF_TINY = "tiny_asr";
    static final String PREF_DOCUMENT = "document";
    static final String PREF_TIMESTAMPS = "timestamps";

    private static final String TAG = "CaptionService";
    private static final String ACTION_STOP = "stop";
    private static final String ACTION_LAYOUT = "layout";
    private static final String EXTRA_LANGUAGE = "language";
    private static final String EXTRA_PROJECTION = "projection";
    private static final String CHANNEL = "captions";
    private static final int NOTIFICATION_ID = 1;
    private static final int RESULT_NOTIFICATION_ID = 2;
    private static final int SAMPLE_RATE = 16000;
    private static final long SILENCE_HINT_MILLIS = 10000;
    /** How far live captions may fall behind before they skip ahead; the second pass hears everything. */
    private static final int MAX_LAG_SECONDS = 15;
    private static final int MAX_LAG_SECONDS_WITHOUT_BOOK = 600;

    // Touched on the main thread only.
    private static boolean running;
    private static final long MAX_LAYOUT_MILLIS = 60 * 60 * 1000;

    private static Runnable stateListener;
    /** How far the book layout is, or -1 while capturing. */
    private static int layoutPercent = -1;

    private final Handler main = new Handler(Looper.getMainLooper());
    private CaptionOverlay overlay;
    private MediaProjection projection;
    private Thread worker;
    private volatile boolean stopping;
    private volatile AudioFeed audioFeed;
    private volatile boolean skipLayout;

    static boolean isRunning() {
        return running;
    }

    static int layoutPercent() {
        return layoutPercent;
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

    /** Lays out the pending draft. */
    static void layOut(Context context) {
        ContextCompat.startForegroundService(context,
                new Intent(context, CaptionService.class).setAction(ACTION_LAYOUT));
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
            else if (layoutPercent >= 0) skipLayout = true;
            else requestStop();
            return START_NOT_STICKY;
        }
        if (worker != null) return START_NOT_STICKY;
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(
                CHANNEL, getString(R.string.caption_channel), NotificationManager.IMPORTANCE_LOW));
        getSystemService(NotificationManager.class).cancel(RESULT_NOTIFICATION_ID);
        if (ACTION_LAYOUT.equals(intent.getAction())) {
            running = true;
            showLayoutProgress(0);
            worker = new Thread(() -> {
                String result = layOutAsBook(getSharedPreferences(PREFS, MODE_PRIVATE));
                main.post(() -> finish(result));
            }, "book-layout");
            worker.start();
            return START_NOT_STICKY;
        }
        Intent projectionResult = intent.getParcelableExtra(EXTRA_PROJECTION);
        startInForeground(projectionResult != null);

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
            overlay = new CaptionOverlay(this, this::overlayClosed);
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
        skipLayout = true;
        releaseUi();
        super.onDestroy();
    }

    private void overlayClosed() {
        if (layoutPercent >= 0) removeOverlay(); // the layout goes on
        else requestStop();
    }

    private void requestStop() {
        stopping = true;
        AudioFeed feed = audioFeed;
        if (feed != null) feed.stop();
        if (overlay != null) overlay.showStatus(getString(R.string.caption_saving));
    }

    /** Worker thread: owns the recognizer, the audio record and the file. */
    private void run(CaptionLanguage language) {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        boolean book = prefs.getBoolean(PREF_BOOK, true) && BookModel.isSupported(this);
        PendingBook.clear(this);
        String message;
        try {
            TranscriptWriter writer = capture(language, prefs, book);
            if (!writer.hasText()) {
                message = getString(R.string.caption_nothing);
            } else if (book) {
                PendingBook.save(this, writer, language);
                message = layOutAsBook(prefs);
            } else {
                message = getString(R.string.caption_saved, TranscriptWriter.FOLDER + "/" + writer.name());
            }
        } catch (IOException | RuntimeException | LinkageError e) {
            Log.e(TAG, "Captions failed", e);
            message = getString(R.string.caption_error, e.getMessage());
        }
        String result = message;
        main.post(() -> finish(result));
    }

    /** Shows live captions until stopped, and returns the writer with its file closed. */
    private TranscriptWriter capture(CaptionLanguage language, SharedPreferences prefs, boolean book)
            throws IOException {
        boolean timestamps = prefs.getBoolean(PREF_TIMESTAMPS, false);
        boolean asDocument = prefs.getBoolean(PREF_DOCUMENT, true);
        // Recording starts before the recognizer is loaded, so that the first words are not lost.
        try (AudioFeed audio = new AudioFeed(startRecord(), book ? PendingBook.recording(this) : null,
                book && BookModel.isReady(this) ? MAX_LAG_SECONDS : MAX_LAG_SECONDS_WITHOUT_BOOK,
                getString(R.string.caption_audio_lost));
             Closeable ignored = follow(audio);
             LiveCaptions captions = liveCaptions(language, prefs, timestamps)) {
            boolean punctuated = captions.punctuatedWords() != null;
            TranscriptWriter writer = new TranscriptWriter(this, language.label, book);
            try {
                postStatus(R.string.caption_listening);
                recognize(audio, captions, writer);
            } finally {
                try {
                    writer.close(asDocument && !punctuated);
                    if (punctuated && writer.hasText()) {
                        writer.rewrite(captions.punctuatedWords(), language == CaptionLanguage.POLISH, asDocument, timestamps, book);
                    }
                } finally {
                    if (writer.hasText()) rememberFile(prefs, writer);
                }
            }
            return writer;
        }
    }

    /** Lets {@link #requestStop} end the recording at once, even while the recognizer is loading. */
    private Closeable follow(AudioFeed audio) {
        audioFeed = audio;
        if (stopping) audio.stop();
        return () -> audioFeed = null;
    }

    private AudioRecord startRecord() throws IOException {
        AudioRecord record = createRecord();
        try {
            record.startRecording();
            if (record.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) return record;
        } catch (IllegalStateException e) {
            Log.e(TAG, "Cannot record", e);
        }
        record.release();
        throw new IOException(getString(R.string.caption_audio_busy));
    }

    private LiveCaptions liveCaptions(CaptionLanguage language, SharedPreferences prefs, boolean timestamps)
            throws IOException {
        if (prefs.getBoolean(PREF_TINY, true) && TinyAsr.isSupported()) return new TinyAsr(this, language);
        return new VoskCaptions(modelPath(language), SAMPLE_RATE, language == CaptionLanguage.ENGLISH, timestamps);
    }

    /**
     * Worker thread: replaces the pending draft with a better transcript. If that fails, the draft
     * and its recording stay, together with the reason.
     *
     * @return what to tell the user
     */
    private String layOutAsBook(SharedPreferences prefs) {
        PendingBook draft = PendingBook.load(this);
        if (draft == null) return getString(R.string.caption_nothing);
        if (!BookModel.isReady(this)) return layoutFailed(getString(R.string.caption_layout_no_model));
        PendingBook.setStarted(this);
        main.post(this::startLayoutPhase);
        // Capturing audio kept the phone awake; from here on nothing else does.
        PowerManager.WakeLock awake = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "napisy:book");
        awake.acquire(MAX_LAYOUT_MILLIS);
        try {
            int threads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() - 2));
            List<BookFormatter.Word> words = BookTranscriber.transcribe(PendingBook.recording(this),
                    BookModel.directory(this), draft.english, threads, percent -> {
                        main.post(() -> showLayoutProgress(percent));
                        return !skipLayout;
                    });
            if (words == null) return layoutFailed(getString(R.string.caption_layout_skipped));
            if (words.isEmpty()) return layoutFailed(getString(R.string.caption_layout_no_words));
            TranscriptWriter writer = new TranscriptWriter(this, draft);
            writer.rewrite(words, draft.polish, prefs.getBoolean(PREF_DOCUMENT, true),
                    prefs.getBoolean(PREF_TIMESTAMPS, false), false);
            rememberFile(prefs, writer);
            PendingBook.clear(this);
            return getString(R.string.caption_layout_done, TranscriptWriter.FOLDER + "/" + writer.name());
        } catch (IOException | RuntimeException | LinkageError | OutOfMemoryError e) {
            Log.e(TAG, "Book layout failed", e);
            return layoutFailed(getString(R.string.caption_layout_error, e.toString()));
        } finally {
            if (awake.isHeld()) awake.release();
        }
    }

    private String layoutFailed(String problem) {
        PendingBook.setProblem(this, problem);
        return problem;
    }

    private static void rememberFile(SharedPreferences prefs, TranscriptWriter writer) {
        prefs.edit()
                .putString(PREF_LAST_URI, writer.uri().toString())
                .putString(PREF_LAST_NAME, writer.name())
                .apply();
    }

    private void recognize(AudioFeed audio, LiveCaptions captions, TranscriptWriter writer)
            throws IOException {
        LiveCaptions.Listener listener = new LiveCaptions.Listener() {
            @Override
            public void onText(String forFile, String forOverlay) throws IOException {
                writer.append(forFile);
                main.post(() -> {
                    if (overlay != null) overlay.append(forOverlay);
                });
            }

            @Override
            public void onPartial(String text) {
                main.post(() -> {
                    if (overlay != null) overlay.showPartial(text);
                });
            }
        };
        long start = SystemClock.elapsedRealtime();
        boolean heardSound = false;
        boolean hintShown = false;

        while (true) {
            if (stopping) audio.stop(); // what was heard until now still gets recognized
            short[] samples = audio.next();
            if (samples == null) break;
            long now = SystemClock.elapsedRealtime() - start;
            if (!heardSound) {
                heardSound = hasSound(samples);
                if (heardSound && hintShown) {
                    postStatus(R.string.caption_listening);
                } else if (!heardSound && !hintShown && now > SILENCE_HINT_MILLIS) {
                    hintShown = true;
                    postStatus(projection != null ? R.string.caption_silence : R.string.caption_silence_mic);
                }
            }
            if (samples.length > 0) captions.accept(samples, samples.length, listener);
        }
        captions.finish(listener);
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
                .setBufferSizeInBytes(SAMPLE_RATE * 2 * 4); // 4 s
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

    private static boolean hasSound(short[] samples) {
        for (short sample : samples) if (sample != 0) return true;
        return false;
    }

    private void postStatus(int message) {
        main.post(() -> {
            if (overlay != null) overlay.showStatus(getString(message));
        });
    }

    private void finish(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        if (layoutPercent >= 0) {
            getSystemService(NotificationManager.class).notify(RESULT_NOTIFICATION_ID,
                    new NotificationCompat.Builder(this, CHANNEL)
                            .setSmallIcon(R.drawable.ic_caption)
                            .setContentTitle(message)
                            .setStyle(new NotificationCompat.BigTextStyle().bigText(message))
                            .setContentIntent(openApp())
                            .setAutoCancel(true)
                            .build());
        }
        releaseUi();
        stopForeground(true);
        stopSelf();
    }

    private void startLayoutPhase() {
        releaseProjection();
        showLayoutProgress(0);
    }

    private void showLayoutProgress(int percent) {
        if (!running) return;
        layoutPercent = percent;
        // The microphone or screen capture is over, so the service must no longer claim it.
        startForeground(NOTIFICATION_ID, notification(getString(R.string.caption_layout, percent),
                getString(R.string.caption_layout_skip)), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        if (overlay != null) overlay.replaceText(getString(R.string.caption_layout_overlay, percent));
        notifyState();
    }

    private void releaseUi() {
        removeOverlay();
        releaseProjection();
        layoutPercent = -1;
        if (running) {
            running = false;
            notifyState();
        }
    }

    private void removeOverlay() {
        if (overlay != null) {
            overlay.remove();
            overlay = null;
        }
    }

    private void releaseProjection() {
        if (projection != null) {
            projection.stop();
            projection = null;
        }
    }

    private static void notifyState() {
        if (stateListener != null) stateListener.run();
    }

    private void startInForeground(boolean capturesPlayback) {
        Notification notification = notification(getString(R.string.caption_notification),
                getString(R.string.caption_stop));
        if (capturesPlayback) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private Notification notification(String title, String stopLabel) {
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, CaptionService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_caption)
                .setContentTitle(title)
                .setContentIntent(openApp())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(0, stopLabel, stop)
                .build();
    }

    private PendingIntent openApp() {
        return PendingIntent.getActivity(this, 0,
                new Intent(this, CaptionActivity.class), PendingIntent.FLAG_IMMUTABLE);
    }
}
