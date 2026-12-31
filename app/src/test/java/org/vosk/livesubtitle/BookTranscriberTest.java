package org.vosk.livesubtitle;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class BookTranscriberTest {
    @Test
    public void pausesBelongToTheWordBeforeThem() {
        // "Two" is timed slightly early, within the pause.
        List<BookFormatter.Word> words = BookTranscriber.withPauses(Arrays.asList("One.", "Two", "three."),
                Arrays.asList(1.0, 1.7, 2.6), Collections.singletonList(new PauseDetector.Pause(1.4, 2.4)));
        assertEquals(1.0, words.get(0).pause, 1e-6);
        assertEquals(0, words.get(1).pause, 1e-6);
    }

    @Test
    public void foreignScrapAtTheStartIsDropped() {
        List<String> texts = new ArrayList<>(Arrays.asList("Żółta", "łódka.", "Every", "way."));
        BookTranscriber.dropForeignScrap(texts, new ArrayList<>(Arrays.asList(0.0, 1.0, 2.0, 3.0)));
        assertEquals(Arrays.asList("Every", "way."), texts);
        texts = new ArrayList<>(Arrays.asList("The", "café.", "Every", "way."));
        BookTranscriber.dropForeignScrap(texts, new ArrayList<>(Arrays.asList(0.0, 1.0, 2.0, 3.0)));
        assertEquals(4, texts.size());
    }
}
