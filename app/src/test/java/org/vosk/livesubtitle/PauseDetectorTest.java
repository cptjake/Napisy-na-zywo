package org.vosk.livesubtitle;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class PauseDetectorTest {
    @Test
    public void findsPausesAndCutsInTheLongest() {
        float[] loudness = new float[500]; // 10 s
        Arrays.fill(loudness, 0.1f);
        Arrays.fill(loudness, 150, 165, 0.002f); // 0.3 s at 3 s
        Arrays.fill(loudness, 250, 300, 0f); // 1 s at 5 s
        Arrays.fill(loudness, 400, 405, 0f); // too short
        List<PauseDetector.Pause> pauses = PauseDetector.pauses(loudness);
        assertEquals(2, pauses.size());
        assertEquals(5.0, pauses.get(1).start, 1e-6);
        assertEquals(1.0, pauses.get(1).length(), 1e-6);
        assertEquals(5.5, PauseDetector.cut(pauses, 0, 10, 6), 1e-6);
        assertEquals(10, PauseDetector.cut(pauses, 5.5, 10, 6), 1e-6);
    }
}
