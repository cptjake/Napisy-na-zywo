package org.vosk.livesubtitle;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.annotation.RequiresApi;

import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Appends to a TXT file in Download/Napisy. Every sentence goes straight to the file, so a crash
 * or a dead battery loses at most the sentence being spoken.
 */
@RequiresApi(Build.VERSION_CODES.Q)
final class TranscriptWriter implements Closeable {
    static final String FOLDER = Environment.DIRECTORY_DOWNLOADS + "/Napisy";

    final Uri uri;
    final String name;
    private final ContentResolver resolver;
    private final OutputStream out;
    private boolean hasText;

    TranscriptWriter(Context context, String language) throws IOException {
        Date now = new Date();
        name = "Napisy_" + new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(now) + ".txt";
        resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER);
        uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("Nie można utworzyć pliku TXT");
        out = resolver.openOutputStream(uri);
        if (out == null) throw new IOException("Nie można otworzyć pliku TXT");
        write("Transkrypcja: " + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(now)
                + "\nJęzyk: " + language + "\n\n");
    }

    void append(long startMillis, String text) throws IOException {
        write(TranscriptFormat.line(startMillis, text));
        hasText = true;
    }

    boolean hasText() {
        return hasText;
    }

    private void write(String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /** Closes the file, and removes it when nothing was recognized. */
    @Override
    public void close() throws IOException {
        out.close();
        if (!hasText) resolver.delete(uri, null, null);
    }
}
