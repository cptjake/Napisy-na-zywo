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
import java.util.Arrays;
import java.util.List;

/**
 * Second, slower pass over a finished recording with a model that writes punctuation and capital
 * letters. The recording is raw 16-bit mono PCM.
 */
final class BookTranscriber {
    static final int SAMPLE_RATE = 16000;

    private static final double MAX_PIECE_SECONDS = 30;
    private static final int MAX_SCRAP_WORDS = 6;
    private static final int FRAME_SAMPLES = (int) (SAMPLE_RATE * PauseDetector.FRAME);

    interface Progress {
        /** @return false to give up */
        boolean onProgress(int percent);
    }

    private BookTranscriber() {}

    /** @return the words, or null if the progress listener gave up */
    static List<BookFormatter.Word> transcribe(File pcm, File model, boolean english, int threads,
                                               Progress progress)
            throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(pcm, "r")) {
            long samples = file.length() / 2;
            float[] loudness = loudness(file, samples);
            List<PauseDetector.Pause> pauses = PauseDetector.pauses(loudness);
            double duration = (double) samples / SAMPLE_RATE;
            float gain = gain(loudness);
            List<String> texts = new ArrayList<>();
            List<Double> starts = new ArrayList<>();
            OfflineRecognizer recognizer = recognizer(model, threads);
            try {
                double from = 0;
                while (duration - from >= 0.2) {
                    if (!progress.onProgress((int) (from / duration * 100))) return null;
                    double to = PauseDetector.cut(pauses, from, duration, MAX_PIECE_SECONDS);
                    int first = texts.size();
                    float[] piece = read(file, (long) (from * SAMPLE_RATE), (int) ((to - from) * SAMPLE_RATE));
                    for (int i = 0; i < piece.length; i++) {
                        piece[i] = Math.max(-1, Math.min(1, piece[i] * gain));
                    }
                    addWords(recognizer, piece, from, texts, starts);
                    from = to < duration ? sentenceEnd(texts, starts, first, pauses, from, to) : to;
                }
            } finally {
                recognizer.release();
            }
            if (english) dropForeignScrap(texts, starts);
            return withPauses(texts, starts, pauses);
        }
    }

    /** Quiet recordings are recognized badly. */
    private static float gain(float[] loudness) {
        float[] sorted = loudness.clone();
        Arrays.sort(sorted);
        float speech = sorted.length == 0 ? 0 : sorted[(int) (sorted.length * 0.9)];
        return speech < 1e-4f ? 1 : Math.max(1, Math.min(30, 0.1f / speech));
    }

    /**
     * The model punctuates best when a piece starts with a new sentence. So the next piece starts
     * after the last sentence that ended in this one, and the words behind it are dropped.
     *
     * @return where the next piece starts
     */
    private static double sentenceEnd(List<String> texts, List<Double> starts, int first,
                                      List<PauseDetector.Pause> pauses, double from, double to) {
        for (int i = texts.size() - 2; i >= first && starts.get(i) > from + (to - from) * 0.3; i--) {
            if (!texts.get(i).matches(".*\\p{L}{2}[.?!]")) continue;
            for (PauseDetector.Pause pause : pauses) {
                if (pause.middle() <= starts.get(i) || pause.start > starts.get(i + 1)
                        || pause.middle() >= to || pause.length() < 0.25) continue;
                while (texts.size() > i + 1) {
                    texts.remove(texts.size() - 1);
                    starts.remove(starts.size() - 1);
                }
                return pause.middle();
            }
        }
        return to;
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
        // Without this file the model takes about 2 GB on ARM phones, and Android kills the app.
        File settings = new File(model, "ort.config");
        if (settings.exists()) modelConfig.setProvider("cpu:" + settings.getPath());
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
                if (first || piece.startsWith(" ") || missesSpace(texts.get(texts.size() - 1), text)) {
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

    /**
     * Given the end of a word to start with, the model may take it for another language: "Mawa wypłata to."
     * for "...up your data".
     */
    static void dropForeignScrap(List<String> texts, List<Double> starts) {
        boolean foreign = false;
        for (int i = 0; i < Math.min(MAX_SCRAP_WORDS, texts.size() - 1); i++) {
            foreign |= texts.get(i).matches(".*[^\\p{ASCII}\\p{Punct}’‘“”…–—éèêëïñçáàâîôûüöä].*");
            if (!texts.get(i).matches(".*[.?!]")) continue;
            if (foreign) {
                texts.subList(0, i + 1).clear();
                starts.subList(0, i + 1).clear();
            }
            return;
        }
    }

    /** The model writes "Unfortunately,90%". */
    private static boolean missesSpace(String word, String next) {
        return word.matches(".*\\p{L}[,;:?!]") && Character.isLetterOrDigit(next.codePointAt(0));
    }

    static List<BookFormatter.Word> withPauses(List<String> texts, List<Double> starts,
                                               List<PauseDetector.Pause> pauses) {
        double[] after = new double[texts.size()];
        int word = -1; // the last one that starts before the pause ends
        for (PauseDetector.Pause pause : pauses) {
            while (word + 1 < texts.size() && starts.get(word + 1) < pause.end) word++;
            int owner = word;
            // Words are timed roughly, so one or more may seem to start within the pause.
            while (owner >= 0 && starts.get(owner) > pause.start) {
                boolean punctuated = owner > 0 && texts.get(owner - 1).matches(".*[.,;:?!]");
                boolean early = starts.get(owner) < pause.middle();
                if (early && !(punctuated && !texts.get(owner).matches(".*[.,;:?!]"))) break;
                owner--;
            }
            if (owner >= 0) after[owner] = Math.max(after[owner], pause.length());
        }
        List<BookFormatter.Word> words = new ArrayList<>();
        for (int i = 0; i < after.length; i++) {
            words.add(new BookFormatter.Word(texts.get(i), starts.get(i), after[i]));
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
