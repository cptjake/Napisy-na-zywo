package org.vosk.livesubtitle;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class BookFormatterTest {
    /** A number is a pause in seconds after the word before it. */
    private static String format(boolean polish, String script) {
        List<BookFormatter.Word> words = new ArrayList<>();
        double time = 1; // the reader starts after a moment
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
    public void readersWhoPauseAfterEverySentenceStillGetWholeParagraphs() {
        String text = format(false, "The garden had been empty for years when we moved into the old house. 0.9 "
                + "And nobody in the village could tell us who had planted the pear trees. 0.9 "
                + "In fact, nobody seemed to care about them at all. 0.9 "
                + "But they bloomed every spring. 1.6 "
                + "My sister started a small shop in the city that sold bread and jam. 0.9 "
                + "Later, she added honey from the hives that our uncle kept behind the barn. 0.9 "
                + "That made people come back every single week.");
        assertEquals(2, text.trim().split("\n").length);
        assertEquals(true, text.contains("\nMy sister"));
    }

    @Test
    public void reportedSpeechIsQuotedUntilTheReaderPauses() {
        assertEquals("Then I asked, “Where are you going? Is it far?” She replied, “Not really. We walked.” I believed her.\n",
                format(false, "Then I asked, where are you going? 0.3 Is it far? 0.9 She replied, not really. 0.3 "
                        + "We walked. 0.9 I believed her."));
        assertEquals("He said, “I quit.” And he left.\n", format(false, "He said, I quit. 0.3 And he left."));
        for (String text : new String[]{"As I said, it is late.", "She asked if we knew.", "He said, however, that it was."}) {
            assertEquals(text + "\n", format(false, text));
        }
    }

    @Test
    public void questionsAndAnswersStandApart() {
        assertEquals("Were you tired?\nI was not.\nWere you cold?\nVery much so.\nWhere did you sleep?\nIn the car.\n",
                format(false, "Were you tired? 1.0 I was not. 1.0 Were you cold? 1.0 Very much so. 1.0 "
                        + "Where did you sleep? 1.0 In the car."));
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
            assertEquals(text.replaceAll(" [01].[045] ", " "), format(false, text).trim().replaceAll("[“”]", "").replace('\n', ' '));
        }
        assertEquals("To ty. Mamo, spokojnie. Jadę.\n", format(true, "To ty. 0.4 Mamo, 0.5 spokojnie. 0.4 Jadę."));
    }

    @Test
    public void headingNeedsLongerPausesThanParagraphs() {
        assertEquals("# On tea\nTea is good. Very good. Coffee is too. Yes. Water is best. Truly.\n", format(false,
                "On tea. 1.9 Tea is good. 0.4 Very good. 1.0 Coffee is too. 0.4 Yes. 1.0 Water is best. 0.4 Truly."));
    }

    @Test
    public void abbreviationsDoNotEndSentences() {
        assertEquals("W 1998 r. w Łodzi był dr. Nowak. Potem wyszedł.\n",
                format(true, "W 1998 r. 0.6 w Łodzi był dr. 0.3 Nowak. 0.6 Potem wyszedł."));
    }
}
