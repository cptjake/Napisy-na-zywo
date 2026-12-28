package org.vosk.livesubtitle;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.annotation.RequiresApi;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Saves a session in Download/Napisy. Every recognized phrase goes straight to a TXT file, so a
 * crash or a dead battery loses at most the phrase being spoken. A Word document can only be
 * written whole, so it replaces the TXT file at the end.
 */
@RequiresApi(Build.VERSION_CODES.Q)
final class TranscriptWriter {
    static final String FOLDER = Environment.DIRECTORY_DOWNLOADS + "/Napisy";

    private final ContentResolver resolver;
    private final String title;
    private final String subtitle;
    private final StringBuilder body = new StringBuilder();
    private final OutputStream out;
    private Uri uri;
    private String name;

    TranscriptWriter(Context context, String language) throws IOException {
        Date now = new Date();
        resolver = context.getContentResolver();
        title = "Transkrypcja: " + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(now);
        subtitle = "Język: " + language;
        name = "Napisy_" + new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(now) + ".txt";
        uri = create(name, "text/plain");
        out = open(uri);
        write(title + "\n" + subtitle + "\n\n");
    }

    void append(String text) throws IOException {
        write(text);
        body.append(text);
    }

    boolean hasText() {
        return body.length() > 0;
    }

    Uri uri() {
        return uri;
    }

    String name() {
        return name;
    }

    /** Finishes the file, or removes it when nothing was recognized. */
    void close(boolean asDocument) throws IOException {
        out.close();
        if (!hasText()) {
            resolver.delete(uri, null, null);
        } else if (asDocument) {
            String documentName = name.replace(".txt", ".docx");
            Uri document = create(documentName, TranscriptDocument.MIME_TYPE);
            try {
                TranscriptDocument.write(open(document), title, subtitle, body.toString());
            } catch (IOException e) {
                resolver.delete(document, null, null);
                throw e; // the TXT file stays
            }
            resolver.delete(uri, null, null);
            uri = document;
            name = documentName;
        }
    }

    private Uri create(String fileName, String mimeType) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mimeType);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER);
        Uri created = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (created == null) throw new IOException("Nie można utworzyć pliku " + fileName);
        return created;
    }

    private OutputStream open(Uri file) throws IOException {
        OutputStream stream = resolver.openOutputStream(file);
        if (stream == null) throw new IOException("Nie można otworzyć pliku");
        return stream;
    }

    private void write(String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}
