package org.vosk.livesubtitle;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class BookFormatterTest {
    /** A number is a pause in seconds after the word before it. */
    private static String format(boolean polish, String script) {
        List<BookFormatter.Word> words = new ArrayList<>();
        double time = 0;
        String[] tokens = script.split(" ");
        for (int i = 0; i < tokens.length; i++) {
            boolean paused = i + 1 < tokens.length && tokens[i + 1].matches("[0-9]\\.[0-9]");
            double pause = paused ? Double.parseDouble(tokens[i + 1]) : 0;
            words.add(new BookFormatter.Word(tokens[i], time, pause));
            time += 0.3 + pause;
            if (paused) i++;
        }
        StringBuilder out = new StringBuilder();
        for (BookFormatter.Block block : new BookFormatter(polish).format(words)) {
            if (block.kind == BookFormatter.Kind.HEADING) out.append("# ");
            if (block.speaker != null) out.append(block.speaker).append(": ");
            out.append(block.text).append('\n');
        }
        return out.toString();
    }

    @Test
    public void longPausesSeparateParagraphs() {
        assertEquals("One is here. Two is here.\nThree is here. Four isn’t.\n",
                format(false, "One is here. 0.4 Two is here. 1.0 Three is here. 0.5 Four isn't."));
    }

    @Test
    public void uniformPausesStayOneParagraph() {
        assertEquals("One is. Two is. Three is. Four is.\n",
                format(false, "One is. 1.3 Two is. 1.3 Three is. 1.3 Four is."));
    }

    @Test
    public void spokenLabelsBecomeDialogue() {
        assertEquals("Then we talked:\nThem: “Is it done?”\nYou: “It is. Nearly.”\n",
                format(false, "Then we talked. 1.0 Them. 0.5 Is it done? 1.0 You. 0.5 It is. 0.4 Nearly."));
        assertEquals("Przyszedł Marek:\nMarek: „Czy mogę? Dziękuję”.\nAnna: „Proszę”.\n",
                format(true, "Przyszedł Marek. 1.0 Marek, 0.5 czy mogę? 0.4 Dziękuję. 1.0 Anna, 0.5 proszę."));
    }

    @Test
    public void ordinarySpeechIsNotDialogue() {
        for (String text : new String[]{
                "Thank you. 0.4 That means a lot. 1.0 Unfortunately, 0.5 we must go. 0.4 Bye.",
                "I told them, John was late. 0.4 Who did it? 0.4 Them. 0.4 Always them. 1.0 Never. 0.4 Never.",
                "Me, I like tea. 1.0 You, however, do not. 0.4 Fine. 1.0 Me, I like it."}) {
            assertEquals(text.replaceAll(" 1.0 ", "\n").replaceAll(" 0.[45] ", " ") + "\n", format(false, text));
        }
        assertEquals("To ty. Mamo, spokojnie. Jadę.\n", format(true, "To ty. 0.4 Mamo, 0.5 spokojnie. 0.4 Jadę."));
    }

    @Test
    public void headingNeedsLongerPausesThanParagraphs() {
        assertEquals("# On tea\nTea is good. Very good.\nCoffee is too. Yes.\nWater is best. Truly.\n", format(false,
                "On tea. 1.9 Tea is good. 0.4 Very good. 1.0 Coffee is too. 0.4 Yes. 1.0 Water is best. 0.4 Truly."));
    }

    @Test
    public void abbreviationsDoNotEndSentences() {
        assertEquals("W 1998 r. w Łodzi był dr. Nowak. Potem wyszedł.\n",
                format(true, "W 1998 r. 0.6 w Łodzi był dr. 0.3 Nowak. 0.6 Potem wyszedł."));
    }
}
