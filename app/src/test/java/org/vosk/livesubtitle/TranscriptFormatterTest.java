package org.vosk.livesubtitle;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TranscriptFormatterTest {
    /** Words are 0.2 s long; a number in the script is a pause in seconds before the next word. */
    private static String format(TranscriptFormatter formatter, String script) {
        StringBuilder out = new StringBuilder();
        double time = 0;
        for (String token : script.split(" ")) {
            if (Character.isDigit(token.charAt(0))) {
                time += Double.parseDouble(token);
            } else {
                out.append(formatter.add(token, time, time + 0.2));
                time += 0.2;
            }
        }
        return out.append(formatter.finish()).toString();
    }

    private static TranscriptFormatter plain() {
        return new TranscriptFormatter(TranscriptFormatter.FILE_WIDTH, false, true);
    }

    @Test
    public void pausesBecomeSentencesAndParagraphs() {
        assertEquals("He also has privacy concerns. Or he could respond.\n\nIt's abysmal.\n",
                format(plain(), "he also has privacy concerns 0.6 or he could respond 2 it's abysmal"));
    }

    @Test
    public void loneWordDoesNotBecomeASentence() {
        assertEquals("It's abysmal. It takes me longer.\n",
                format(plain(), "it's abysmal 0.6 it 0.6 takes me longer"));
    }

    @Test
    public void englishPronounIsCapitalizedOnlyInEnglish() {
        assertEquals("So I think I'm right.\n", format(plain(), "so i think i'm right"));
        assertEquals("Łatwo i szybko.\n", format(
                new TranscriptFormatter(TranscriptFormatter.FILE_WIDTH, false, false), "łatwo i szybko"));
    }

    @Test
    public void linesAreWrappedWithoutLosingWords() {
        StringBuilder script = new StringBuilder();
        for (int i = 0; i < 300; i++) script.append(i % 9 == 0 ? "0.6 word " : "word ");
        String text = format(plain(), script.toString().trim());
        for (String line : text.split("\n")) assertTrue(line, line.length() <= TranscriptFormatter.FILE_WIDTH + 1);
        assertEquals(300, text.trim().split("\\s+").length);
        assertTrue(text.contains("\n\n"));
    }

    @Test
    public void timestampsStartParagraphs() {
        assertEquals("[00:00:00] One two.\n\n[00:01:01] Three four.\n",
                format(new TranscriptFormatter(TranscriptFormatter.FILE_WIDTH, true, true),
                        "one two 60.7 three four"));
    }
}
