package org.vosk.livesubtitle;

import java.util.List;
import java.util.Locale;

/** Plain-text rendering of book blocks, and the finishing touches shared with the Word document. */
final class BookLayout {
    private static final String INDENT = "    ";

    private BookLayout() {}

    static String plainText(List<BookFormatter.Block> blocks, int width, boolean timestamps) {
        StringBuilder out = new StringBuilder();
        for (BookFormatter.Block block : blocks) {
            boolean dialogue = block.kind == BookFormatter.Kind.DIALOGUE;
            String text = (timestamps ? time(block.start) + " " : "")
                    + (dialogue ? block.speaker + ": " : "") + block.text;
            wrap(out, text, width, dialogue ? INDENT : "");
            out.append("\n\n");
        }
        return out.toString().trim() + "\n";
    }

    private static void wrap(StringBuilder out, String text, int width, String indent) {
        int column = indent.length();
        out.append(indent);
        boolean lineStart = true;
        for (String word : text.split(" ")) {
            if (!lineStart && column + 1 + word.length() > width) {
                out.append('\n').append(indent);
                column = indent.length();
                lineStart = true;
            }
            if (!lineStart) {
                out.append(' ');
                column++;
            }
            out.append(word);
            column += word.length();
            lineStart = false;
        }
    }

    /** Keeps one-letter Polish words such as "w" and "z" off the ends of lines. */
    static String withoutOrphans(String text) {
        return text.replaceAll("(?<![\\p{L}\\p{N}])([aiouwzAIOUWZ]) ", "$1\u00a0");
    }

    static String time(double seconds) {
        long s = (long) seconds;
        return String.format(Locale.ROOT, "[%02d:%02d:%02d]", s / 3600, s / 60 % 60, s % 60);
    }
}
