package org.vosk.livesubtitle;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;

import androidx.annotation.RequiresApi;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Saves a session in Download/Napisy. Every recognized phrase goes straight to a TXT file, so a
 * crash or a dead battery loses at most the phrase being spoken. A Word document can only be
 * written whole, so it replaces the TXT file at the end.
 */
@RequiresApi(Build.VERSION_CODES.Q)
final class TranscriptWriter {
    static final String FOLDER = Environment.DIRECTORY_DOWNLOADS + "/Napisy";
    private static final String DRAFT = "_szkic";

    private final ContentResolver resolver;
    private final String title;
    private final String subtitle;
    private final StringBuilder body = new StringBuilder();
    private final OutputStream out;
    private Uri uri;
    private String name;

    /** @param draft whether the file is to be replaced by {@link #rewrite} and should say so in its name */
    TranscriptWriter(Context context, String language, boolean draft) throws IOException {
        Date now = new Date();
        resolver = context.getContentResolver();
        title = "Transkrypcja: " + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(now);
        subtitle = "Język: " + language;
        name = "Napisy_" + new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(now)
                + (draft ? DRAFT : "") + ".txt";
        uri = create(name, "text/plain");
        out = open(uri);
        write(title + "\n" + subtitle + "\n\n");
    }

    /** Reopens a finished draft, only to rewrite it. */
    TranscriptWriter(Context context, PendingBook draft) {
        resolver = context.getContentResolver();
        title = draft.title;
        subtitle = draft.subtitle;
        name = draft.name;
        uri = draft.uri;
        out = null;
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

    String title() {
        return title;
    }

    String subtitle() {
        return subtitle;
    }

    /** Finishes the file, or removes it when nothing was recognized. */
    void close(boolean asDocument) throws IOException {
        out.close();
        if (!hasText()) {
            resolver.delete(uri, null, null);
        } else if (asDocument) {
            replaceWith(name.replace(".txt", ".docx"), TranscriptDocument.MIME_TYPE, stream ->
                    TranscriptDocument.write(stream, title, subtitle, body.toString()));
        }
    }

    /**
     * Swaps the closed file for the same session laid out as a book.
     *
     * @param draft whether an even better version may follow
     */
    void rewrite(List<BookFormatter.Word> words, boolean polish, boolean asDocument, boolean timestamps, boolean draft)
            throws IOException {
        List<BookFormatter.Block> blocks = new BookFormatter(polish).format(words);
        String base = name.substring(0, name.lastIndexOf('.')).replace(DRAFT, "") + (draft ? DRAFT : "");
        if (asDocument) {
            replaceWith(base + ".docx", TranscriptDocument.MIME_TYPE, stream ->
                    TranscriptDocument.write(stream, title, subtitle, blocks, timestamps, words));
        } else {
            String text = title + "\n" + subtitle + "\n\n"
                    + BookLayout.plainText(blocks, TranscriptFormatter.FILE_WIDTH, timestamps);
            Content content = stream -> stream.write(text.getBytes(StandardCharsets.UTF_8));
            if (name.equals(base + ".txt")) {
                try (OutputStream stream = resolver.openOutputStream(uri, "wt")) {
                    if (stream == null) throw new IOException("Nie można otworzyć pliku");
                    content.writeTo(stream);
                }
            } else {
                replaceWith(base + ".txt", "text/plain", content);
            }
        }
    }

    private interface Content {
        void writeTo(OutputStream stream) throws IOException;
    }

    /** The old file is only deleted once the new one is complete. */
    private void replaceWith(String newName, String type, Content content) throws IOException {
        Uri replacement = create(newName, type);
        try (OutputStream stream = open(replacement)) {
            content.writeTo(stream);
        } catch (IOException e) {
            resolver.delete(replacement, null, null);
            throw e;
        }
        try {
            resolver.delete(uri, null, null);
        } catch (SecurityException e) {
            Log.w("TranscriptWriter", "Cannot delete the draft", e); // it is only left over
        }
        uri = replacement;
        name = nameOf(replacement, newName);
    }

    /** MediaStore may have changed the name to keep it unique. */
    private String nameOf(Uri file, String requested) {
        try (Cursor cursor = resolver.query(file, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            return cursor != null && cursor.moveToFirst() ? cursor.getString(0) : requested;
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
