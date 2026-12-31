package org.vosk.livesubtitle;

import android.media.AudioRecord;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * Reads the audio on a thread of its own, so that slow recognition never makes the recording lose
 * any of it. Everything goes to the file; the recognizer gets it from {@link #next()}.
 */
final class AudioFeed implements Closeable {
    private static final int SAMPLE_RATE = 16000;
    private static final long MAX_DRAIN_MILLIS = 500;
    private static final long WAIT_MILLIS = 100;
    private static final short[] NOTHING = {};

    private final AudioRecord record;
    private final int maxWaiting;
    private final String lostMessage;
    private final Thread thread;
    private final ArrayDeque<short[]> waiting = new ArrayDeque<>();
    private int waitingSamples;
    private boolean ended;
    private IOException problem;
    private volatile boolean stopping;

    /**
     * @param record already recording; released by {@link #close()}
     * @param file where to save the audio, or null
     * @param maxLagSeconds when this much audio waits for the recognizer, it is skipped
     * @param lostMessage says that recording failed, with a placeholder for the error code
     */
    AudioFeed(AudioRecord record, File file, int maxLagSeconds, String lostMessage) {
        this.lostMessage = lostMessage;
        this.record = record;
        maxWaiting = maxLagSeconds * SAMPLE_RATE;
        thread = new Thread(() -> run(file), "audio");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    /** Takes in what was recorded until now, and no more. */
    void stop() {
        stopping = true;
    }

    /** @return the next piece of audio, an empty one if there is none yet, or null after the last one */
    synchronized short[] next() throws IOException {
        if (waiting.isEmpty() && !ended) {
            try {
                wait(WAIT_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                stopping = true;
            }
        }
        if (!waiting.isEmpty()) {
            short[] samples = waiting.remove();
            waitingSamples -= samples.length;
            return samples;
        }
        if (problem != null) throw problem;
        return ended ? null : NOTHING;
    }

    private void run(File file) {
        IOException failure = null;
        try (OutputStream pcm = file == null ? null : new BufferedOutputStream(new FileOutputStream(file))) {
            copy(pcm);
        } catch (IOException e) {
            failure = e;
        } catch (RuntimeException e) {
            failure = new IOException(e);
        }
        synchronized (this) {
            problem = failure;
            ended = true;
            notifyAll();
        }
    }

    private void copy(OutputStream pcm) throws IOException {
        short[] buffer = new short[SAMPLE_RATE / 10];
        long drainUntil = 0;
        boolean recorded = false;
        while (true) {
            if (stopping && drainUntil == 0) drainUntil = SystemClock.elapsedRealtime() + MAX_DRAIN_MILLIS;
            // Non-blocking, so that stopping never waits for a source that delivers nothing.
            int read = record.read(buffer, 0, buffer.length, AudioRecord.READ_NON_BLOCKING);
            if (read < 0) {
                if (!stopping && !recorded) throw new IOException(String.format(lostMessage, read));
                Log.w("AudioFeed", "Recording ended with " + read); // what there is still becomes a file
                return;
            }
            if (drainUntil > 0 && (read == 0 || SystemClock.elapsedRealtime() > drainUntil)) return;
            if (read == 0) {
                SystemClock.sleep(20);
                continue;
            }
            if (pcm != null) {
                ByteBuffer bytes = ByteBuffer.allocate(read * 2).order(ByteOrder.LITTLE_ENDIAN);
                bytes.asShortBuffer().put(buffer, 0, read);
                pcm.write(bytes.array());
            }
            recorded = true;
            add(Arrays.copyOf(buffer, read));
        }
    }

    private synchronized void add(short[] samples) {
        if (waitingSamples > maxWaiting) {
            waiting.clear();
            waitingSamples = 0;
        }
        waiting.add(samples);
        waitingSamples += samples.length;
        notifyAll();
    }

    /** Waits until the file is complete. */
    @Override
    public void close() {
        stopping = true;
        boolean interrupted = false;
        while (thread.isAlive()) {
            try {
                thread.join();
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        record.release();
        if (interrupted) Thread.currentThread().interrupt();
    }
}
