package org.vosk.livesubtitle;

import android.content.Context;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Live captions by TinyASR (https://github.com/dkaraush/tinyasr), with punctuation and capital letters.
 * The native part is in the native folder of the repository.
 */
final class TinyAsr implements LiveCaptions {
    static final int DOWNLOAD_MEGABYTES = 32;

    private static final String REVISION = "c2e03f26442ab2e4b9e14c3919a85eede2f86d84";
    private static final String VAD = "silero_vad.onnx";

    private final long handle;
    private final List<BookFormatter.Word> words = new ArrayList<>();
    private double lastEnd;
    private float[] buffer = new float[0];

    TinyAsr(Context context, CaptionLanguage language) throws IOException {
        System.loadLibrary("tinyasr_jni");
        handle = open(model(context, language).getPath(), vad(context).getPath(), language.tinyCode);
    }

    static boolean isSupported() {
        return Build.SUPPORTED_64_BIT_ABIS.length > 0 && "arm64-v8a".equals(Build.SUPPORTED_64_BIT_ABIS[0]);
    }

    /** One file serves several languages. */
    static File model(Context context, CaptionLanguage language) {
        return new File(context.getFilesDir(), "models/tiny-" + language.tinyPack + ".tzf");
    }

    static String url(CaptionLanguage language) {
        return "https://raw.githubusercontent.com/dkaraush/tinyasr/" + REVISION + "/models/"
                + language.tinyPack + ".tzf.gz";
    }

    @Override
    public void accept(short[] samples, int count, Listener listener) throws IOException {
        if (buffer.length < count) buffer = new float[count];
        for (int i = 0; i < count; i++) buffer[i] = samples[i] / 32768f;
        handle(push(handle, buffer, count), listener);
    }

    @Override
    public void finish(Listener listener) throws IOException {
        handle(finish(handle), listener);
    }

    @Override
    public List<BookFormatter.Word> punctuatedWords() {
        return words;
    }

    @Override
    public void close() {
        close(handle);
    }

    private void handle(byte[] json, Listener listener) throws IOException {
        try {
            JSONArray events = new JSONArray(new String(json, StandardCharsets.UTF_8));
            for (int i = 0; i < events.length(); i++) {
                JSONObject event = events.getJSONObject(i);
                String type = event.getString("type");
                if ("commit".equals(type)) {
                    String text = commit(event.getJSONArray("words"));
                    if (!text.isEmpty()) listener.onText(text, text);
                } else if ("partial".equals(type)) {
                    StringBuilder text = new StringBuilder();
                    append(text, event.optJSONArray("open"));
                    append(text, event.optJSONArray("tail"));
                    listener.onPartial(text.toString().trim());
                }
            }
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    private String commit(JSONArray committed) throws JSONException {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < committed.length(); i++) {
            JSONObject word = committed.getJSONObject(i);
            String value = word.getString("text").trim();
            if (value.isEmpty()) continue;
            double start = word.getDouble("start");
            if (!words.isEmpty()) {
                // Only now is it known how long the pause after the previous word was.
                BookFormatter.Word last = words.get(words.size() - 1);
                words.set(words.size() - 1,
                        new BookFormatter.Word(last.text, last.start, Math.max(0, start - lastEnd)));
            }
            words.add(new BookFormatter.Word(value, start, 0));
            lastEnd = word.getDouble("end");
            text.append(value).append(' ');
        }
        return text.toString();
    }

    private static void append(StringBuilder text, JSONArray words) throws JSONException {
        if (words == null) return;
        for (int i = 0; i < words.length(); i++) text.append(words.getJSONObject(i).getString("text")).append(' ');
    }

    /** The native code reads the voice detector from a real file, not from the APK. */
    private static File vad(Context context) throws IOException {
        File file = new File(context.getFilesDir(), VAD);
        if (file.exists()) return file;
        File partial = new File(file.getPath() + ".part");
        try (InputStream in = context.getAssets().open(VAD); OutputStream out = new FileOutputStream(partial)) {
            byte[] bytes = new byte[64 * 1024];
            int n;
            while ((n = in.read(bytes)) != -1) out.write(bytes, 0, n);
        }
        if (!partial.renameTo(file)) throw new IOException("Cannot save " + file);
        return file;
    }

    private static native long open(String model, String vad, String language) throws IOException;

    private static native byte[] push(long handle, float[] samples, int count);

    private static native byte[] finish(long handle);

    private static native void close(long handle);
}
