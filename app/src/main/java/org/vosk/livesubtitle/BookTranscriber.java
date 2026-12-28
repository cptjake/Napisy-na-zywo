package org.vosk.livesubtitle;

import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Second, slower pass over a finished recording with a model that writes punctuation and capital
 * letters. The recording is raw 16-bit mono PCM.
 */
final class BookTranscriber {
    static final int SAMPLE_RATE = 16000;

    private static final double MAX_PIECE_SECONDS = 30;
    private static final int FRAME_SAMPLES = (int) (SAMPLE_RATE * PauseDetector.FRAME);

    interface Progress {
        /** @return false to give up */
        boolean onProgress(int percent);
    }

    private BookTranscriber() {}

    /** @return the words, or null if the progress listener gave up */
    static List<BookFormatter.Word> transcribe(File pcm, File model, int threads, Progress progress)
            throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(pcm, "r")) {
            long samples = file.length() / 2;
            List<PauseDetector.Pause> pauses = PauseDetector.pauses(loudness(file, samples));
            List<Double> cuts = PauseDetector.cuts(pauses, (double) samples / SAMPLE_RATE, MAX_PIECE_SECONDS);
            List<String> texts = new ArrayList<>();
            List<Double> starts = new ArrayList<>();
            OfflineRecognizer recognizer = recognizer(model, threads);
            try {
                for (int i = 0; i + 1 < cuts.size(); i++) {
                    if (!progress.onProgress(i * 100 / (cuts.size() - 1))) return null;
                    long from = (long) (cuts.get(i) * SAMPLE_RATE);
                    long to = Math.min(samples, (long) (cuts.get(i + 1) * SAMPLE_RATE));
                    if (to - from >= SAMPLE_RATE / 5) {
                        addWords(recognizer, read(file, from, (int) (to - from)), cuts.get(i), texts, starts);
                    }
                }
            } finally {
                recognizer.release();
            }
            return withPauses(texts, starts, pauses);
        }
    }

    private static OfflineRecognizer recognizer(File model, int threads) {
        OfflineTransducerModelConfig transducer = new OfflineTransducerModelConfig();
        transducer.setEncoder(new File(model, "encoder.int8.onnx").getPath());
        transducer.setDecoder(new File(model, "decoder.int8.onnx").getPath());
        transducer.setJoiner(new File(model, "joiner.int8.onnx").getPath());
        OfflineModelConfig modelConfig = new OfflineModelConfig();
        modelConfig.setTransducer(transducer);
        modelConfig.setTokens(new File(model, "tokens.txt").getPath());
        modelConfig.setModelType("nemo_transducer");
        modelConfig.setNumThreads(threads);
        OfflineRecognizerConfig config = new OfflineRecognizerConfig();
        config.setModelConfig(modelConfig);
        return new OfflineRecognizer(null, config);
    }

    private static void addWords(OfflineRecognizer recognizer, float[] samples, double offset,
                                 List<String> texts, List<Double> starts) {
        OfflineStream stream = recognizer.createStream();
        try {
            stream.acceptWaveform(samples, SAMPLE_RATE);
            recognizer.decode(stream);
            OfflineRecognizerResult result = recognizer.getResult(stream);
            String[] tokens = result.getTokens();
            float[] times = result.getTimestamps();
            boolean first = true;
            for (int i = 0; i < tokens.length; i++) {
                // Tokens are pieces of words; a leading space marks a new word.
                String piece = tokens[i].replace('\u2581', ' ');
                String text = piece.trim();
                if (text.isEmpty()) continue;
                if (first || piece.startsWith(" ")) {
                    texts.add(text);
                    starts.add(offset + times[i]);
                    first = false;
                } else {
                    texts.set(texts.size() - 1, texts.get(texts.size() - 1) + text);
                }
            }
        } finally {
            stream.release();
        }
    }

    private static List<BookFormatter.Word> withPauses(List<String> texts, List<Double> starts,
                                                       List<PauseDetector.Pause> pauses) {
        List<BookFormatter.Word> words = new ArrayList<>();
        int next = 0;
        for (int i = 0; i < texts.size(); i++) {
            double end = i + 1 < texts.size() ? starts.get(i + 1) : Double.POSITIVE_INFINITY;
            double longest = 0;
            for (; next < pauses.size() && pauses.get(next).middle() < end; next++) {
                if (pauses.get(next).middle() >= starts.get(i)) {
                    longest = Math.max(longest, pauses.get(next).length());
                }
            }
            words.add(new BookFormatter.Word(texts.get(i), starts.get(i), longest));
        }
        return words;
    }

    private static float[] loudness(RandomAccessFile file, long samples) throws IOException {
        float[] result = new float[(int) (samples / FRAME_SAMPLES)];
        int framesPerRead = 500;
        for (int frame = 0; frame < result.length; frame += framesPerRead) {
            int frames = Math.min(framesPerRead, result.length - frame);
            float[] data = read(file, (long) frame * FRAME_SAMPLES, frames * FRAME_SAMPLES);
            for (int f = 0; f < frames; f++) {
                double sum = 0;
                for (int i = f * FRAME_SAMPLES; i < (f + 1) * FRAME_SAMPLES; i++) sum += data[i] * data[i];
                result[frame + f] = (float) Math.sqrt(sum / FRAME_SAMPLES);
            }
        }
        return result;
    }

    private static float[] read(RandomAccessFile file, long fromSample, int count) throws IOException {
        byte[] bytes = new byte[count * 2];
        file.seek(fromSample * 2);
        file.readFully(bytes);
        ShortBuffer shorts = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        float[] result = new float[count];
        for (int i = 0; i < count; i++) result[i] = shorts.get(i) / 32768f;
        return result;
    }
}
