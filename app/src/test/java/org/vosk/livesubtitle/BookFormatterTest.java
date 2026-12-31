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
            if (block.kind == BookFormatter.Kind.SUBHEADING) out.append("## ");
            if (block.kind == BookFormatter.Kind.ITEM) out.append("- ");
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
        for (String text : new String[]{"As I said, it is late.", "She asked if we knew.", "The plan, the author explained, is simple.", "He said, however, that it was."}) {
            assertEquals(text + "\n", format(false, text));
        }
    }

    @Test
    public void linesAfterAListTitleBecomeAList() {
        assertEquals("We should talk to the neighbours.\n## Questions to ask about the garden:\n- “Who planted it?”\n"
                        + "- “I bet it took years.”\n- “Did you water it, or was it the rain?”\n- “Go on.”\n"
                        + "Those answers told us a lot about the village and its people.\n",
                format(false, "We should talk to the neighbours. 0.8 Questions to ask about the garden. 0.8 "
                        + "Who planted it? 0.8 I bet it took years. 0.8 Did you water it? 0.7 Or was it the rain? 0.8 "
                        + "Go on. 0.8 Those answers told us a lot about the village and its people."));
        assertEquals("## Pytania o ogród:\n- „Kto go posadził?”\n- „Czy ktoś go podlewał?”\nTo wystarczy na początek.\n",
                format(true, "Pytania o ogród: 0.8 Kto go posadził? 0.8 Czy ktoś go podlewał? 0.8 To wystarczy na początek."));
        assertEquals("## Questions for the seller:\n- “Why are you moving?”\n- “How old is the roof?”\nBecause sellers forget. Do you want that?\n",
                format(false, "Questions for the seller. 0.8 Why are you moving? 0.8 How old is the roof? 0.8 Because sellers forget. 0.8 Do you want that?"));
        assertEquals("## Steps to a good loaf:\n- Mix the flour and the water.\n- Bake it.\nThe crust should sing.\n",
                format(false, "Steps to a good loaf. 0.8 Mix the flour and the water. 0.8 Bake it. 0.8 The crust should sing."));
        for (String text : new String[]{"Questions about the garden were rare. Who cares?", "The reasons for that are clear. We left. They stayed."}) {
            assertEquals(text + "\n", format(false, text));
        }
    }

    @Test
    public void rulesOfThumbStandApart() {
        assertEquals("It rained.\nRule of thumb: Plants need water.\n# Keep watering daily\nThe soil dries out much faster than you think.\n",
                format(false, "It rained. 0.8 Rule of thumb plants need water. 0.8 Keep watering daily. 0.8 "
                        + "The soil dries out much faster than you think."));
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
