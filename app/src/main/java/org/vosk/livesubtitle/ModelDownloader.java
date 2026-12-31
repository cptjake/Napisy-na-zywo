package org.vosk.livesubtitle;

import android.os.Build;

import androidx.annotation.RequiresApi;

import org.apache.commons.compress.archivers.ArchiveEntry;
import org.apache.commons.compress.archivers.ArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.zip.GZIPInputStream;

/** Downloads a speech model and unpacks it while it streams. */
@RequiresApi(Build.VERSION_CODES.N)
final class ModelDownloader {
    interface Progress {
        void onProgress(int percent);
    }

    private ModelDownloader() {}

    static void download(String url, File target, Progress progress) throws IOException {
        File partial = new File(target.getPath() + ".part");
        deleteRecursively(partial);
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        try {
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) throw new IOException("HTTP " + status);
            InputStream input = new CountingStream(connection.getInputStream(),
                    connection.getContentLengthLong(), progress);
            if (url.endsWith(".gz")) {
                save(new GZIPInputStream(new BufferedInputStream(input)), partial);
            } else if (url.endsWith(".zip")) {
                unpack(new ZipArchiveInputStream(new BufferedInputStream(input)), partial);
            } else {
                unpack(new TarArchiveInputStream(new BufferedInputStream(new BZip2CompressorInputStream(
                        new BufferedInputStream(input, 64 * 1024)), 64 * 1024)), partial);
            }
            if (!partial.renameTo(target)) throw new IOException("Nie można zapisać modelu");
        } finally {
            connection.disconnect();
            deleteRecursively(partial);
        }
    }

    private static void save(InputStream input, File target) throws IOException {
        File parent = target.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("Brak miejsca na model");
        try (OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = input.read(buffer)) != -1) out.write(buffer, 0, n);
        }
    }

    /** Unpacks the archive without its single top-level folder. */
    static void unpack(ArchiveInputStream archive, File target) throws IOException {
        String root = target.getCanonicalPath() + File.separator;
        boolean empty = true;
        try (ArchiveInputStream input = archive) {
            ArchiveEntry entry;
            byte[] buffer = new byte[64 * 1024];
            while ((entry = input.getNextEntry()) != null) {
                String name = entry.getName().substring(entry.getName().indexOf('/') + 1);
                if (name.isEmpty() || entry.isDirectory()) continue;
                File file = new File(target, name);
                if (!file.getCanonicalPath().startsWith(root)) throw new IOException("Nieprawidłowe archiwum");
                File parent = file.getParentFile();
                if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("Brak miejsca na model");
                try (OutputStream out = new FileOutputStream(file)) {
                    int n;
                    while ((n = input.read(buffer)) != -1) out.write(buffer, 0, n);
                }
                empty = false;
            }
        }
        if (empty) throw new IOException("Puste archiwum");
    }

    private static void deleteRecursively(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteRecursively(child);
        file.delete();
    }

    private static final class CountingStream extends FilterInputStream {
        private final long total;
        private final Progress progress;
        private long count;
        private int lastPercent = -1;

        CountingStream(InputStream in, long total, Progress progress) {
            super(in);
            this.total = total;
            this.progress = progress;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0 && total > 0) {
                count += n;
                int percent = (int) (count * 100 / total);
                if (percent != lastPercent) {
                    lastPercent = percent;
                    progress.onProgress(percent);
                }
            }
            return n;
        }
    }
}
