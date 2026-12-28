package org.vosk.livesubtitle;

import java.util.Locale;

/**
 * Turns the bare words VOSK returns into readable prose. VOSK gives no punctuation, so the pauses
 * between words decide where sentences and paragraphs end. Output is append-only: each call returns
 * the text to add after everything returned before.
 */
final class TranscriptFormatter {
    /** Columns per line; some phone text viewers don't wrap long lines themselves. */
    static final int FILE_WIDTH = 60;
    static final int NO_WRAP = Integer.MAX_VALUE;

    private static final double SENTENCE_PAUSE = 0.4;
    private static final double PARAGRAPH_PAUSE = 1.5;
    /** Long monologues still get a paragraph break, at the first sentence end past this length. */
    private static final int LONG_PARAGRAPH_WORDS = 80;

    private final int width;
    private final boolean timestamps;
    private final boolean english;

    private int column;
    private int sentenceWords;
    private int paragraphWords;
    private double lastEnd;

    TranscriptFormatter(int width, boolean timestamps, boolean english) {
        this.width = width;
        this.timestamps = timestamps;
        this.english = english;
    }

    /** @param start seconds from the start of the recording; end likewise */
    String add(String word, double start, double end) {
        StringBuilder out = new StringBuilder();
        if (paragraphWords > 0) {
            double pause = start - lastEnd;
            // A lone word before a short pause is a hesitation far more often than a sentence.
            boolean sentenceEnds = pause >= PARAGRAPH_PAUSE || pause >= SENTENCE_PAUSE && sentenceWords > 1;
            if (sentenceEnds) {
                out.append('.');
                column++;
                sentenceWords = 0;
                if (pause >= PARAGRAPH_PAUSE || paragraphWords >= LONG_PARAGRAPH_WORDS) {
                    out.append("\n\n");
                    column = 0;
                    paragraphWords = 0;
                }
            }
        }
        if (paragraphWords == 0 && timestamps) {
            String time = time(start);
            out.append(time);
            column = time.length();
        }
        String text = english && (word.equals("i") || word.startsWith("i'")) ? capitalize(word) : word;
        if (sentenceWords == 0) text = capitalize(text);
        if (column > 0) {
            if (column + 1 + text.length() > width) {
                out.append('\n');
                column = 0;
            } else {
                out.append(' ');
                column++;
            }
        }
        out.append(text);
        column += text.length();
        sentenceWords++;
        paragraphWords++;
        lastEnd = end;
        return out.toString();
    }

    /** Closes the last sentence. */
    String finish() {
        return paragraphWords > 0 ? ".\n" : "";
    }

    static String capitalize(String text) {
        if (text.isEmpty()) return text;
        int first = text.offsetByCodePoints(0, 1);
        return text.substring(0, first).toUpperCase(Locale.ROOT) + text.substring(first);
    }

    private static String time(double seconds) {
        long s = (long) seconds;
        return String.format(Locale.ROOT, "[%02d:%02d:%02d]", s / 3600, s / 60 % 60, s % 60);
    }
}
