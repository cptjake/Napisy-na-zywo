package org.vosk.livesubtitle;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.IOException;
import java.util.List;

/** Live captions by VOSK, which writes neither punctuation nor capital letters. */
final class VoskCaptions implements LiveCaptions {
    private final Model model;
    private final Recognizer recognizer;
    private final TranscriptFormatter fileFormatter;
    private final TranscriptFormatter overlayFormatter;
    private String lastPartial = "";
    private boolean hasText;

    VoskCaptions(String modelPath, int sampleRate, boolean english, boolean timestamps) throws IOException {
        model = new Model(modelPath);
        try {
            recognizer = new Recognizer(model, sampleRate);
        } catch (RuntimeException e) {
            model.close();
            throw e;
        }
        recognizer.setWords(true); // word times, for the formatter
        fileFormatter = new TranscriptFormatter(TranscriptFormatter.FILE_WIDTH, timestamps, english);
        overlayFormatter = new TranscriptFormatter(TranscriptFormatter.NO_WRAP, false, english);
    }

    @Override
    public void accept(short[] samples, int count, Listener listener) throws IOException {
        if (recognizer.acceptWaveForm(samples, count)) {
            addPhrase(recognizer.getResult(), listener);
            lastPartial = "";
            return;
        }
        String partial = partial(recognizer.getPartialResult());
        if (!partial.equals(lastPartial)) {
            lastPartial = partial;
            listener.onPartial(partial);
        }
    }

    @Override
    public void finish(Listener listener) throws IOException {
        addPhrase(recognizer.getFinalResult(), listener);
        if (hasText) listener.onText(fileFormatter.finish(), "");
    }

    @Override
    public List<BookFormatter.Word> punctuatedWords() {
        return null;
    }

    @Override
    public void close() {
        recognizer.close();
        model.close();
    }

    private void addPhrase(String resultJson, Listener listener) throws IOException {
        StringBuilder forFile = new StringBuilder();
        StringBuilder forOverlay = new StringBuilder();
        try {
            JSONArray words = new JSONObject(resultJson).optJSONArray("result");
            if (words == null) return; // nothing was said
            for (int i = 0; i < words.length(); i++) {
                JSONObject word = words.getJSONObject(i);
                String text = word.getString("word");
                double start = word.getDouble("start");
                double end = word.getDouble("end");
                forFile.append(fileFormatter.add(text, start, end));
                forOverlay.append(overlayFormatter.add(text, start, end));
            }
        } catch (JSONException e) {
            throw new IOException(e);
        }
        hasText = true;
        listener.onText(forFile.toString(), forOverlay.toString());
    }

    private static String partial(String json) {
        try {
            return new JSONObject(json).optString("partial").trim();
        } catch (JSONException e) {
            return "";
        }
    }
}
