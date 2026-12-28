package org.vosk.livesubtitle;

import java.util.Locale;

/** Text layout of the transcript file. */
final class TranscriptFormat {
    private TranscriptFormat() {}

    static String line(long startMillis, String text) {
        long s = startMillis / 1000;
        return String.format(Locale.ROOT, "[%02d:%02d:%02d] %s\n", s / 3600, s / 60 % 60, s % 60, sentence(text));
    }

    static String sentence(String text) {
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return trimmed;
        int first = trimmed.offsetByCodePoints(0, 1);
        return trimmed.substring(0, first).toUpperCase(Locale.ROOT) + trimmed.substring(first);
    }
}
