package org.vosk.livesubtitle;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Finds the pauses in a recording from its loudness, and good places to cut it into pieces. */
final class PauseDetector {
    /** Seconds covered by one loudness value. */
    static final double FRAME = 0.02;

    private static final double MIN_PAUSE = 0.2;
    /** Silence relative to loud speech; above zero because the source may have background noise. */
    private static final double SILENCE_RATIO = 0.06;
    private static final float MIN_LOUDNESS = 1e-4f;

    static final class Pause {
        final double start;
        final double end;

        Pause(double start, double end) {
            this.start = start;
            this.end = end;
        }

        double middle() {
            return (start + end) / 2;
        }

        double length() {
            return end - start;
        }
    }

    private PauseDetector() {}

    /** @param loudness root mean square of each frame, on a scale of 0 to 1 */
    static List<Pause> pauses(float[] loudness) {
        List<Pause> result = new ArrayList<>();
        if (loudness.length == 0) return result;
        float[] sorted = loudness.clone();
        Arrays.sort(sorted);
        double silence = Math.max(MIN_LOUDNESS, sorted[(int) (sorted.length * 0.9)] * SILENCE_RATIO);
        int start = -1;
        for (int i = 0; i <= loudness.length; i++) {
            boolean silent = i < loudness.length && loudness[i] < silence;
            if (silent && start < 0) start = i;
            if (!silent && start >= 0) {
                if ((i - start) * FRAME >= MIN_PAUSE) result.add(new Pause(start * FRAME, i * FRAME));
                start = -1;
            }
        }
        return result;
    }

    /** Times to cut at, from 0 to the duration, at the longest pause in reach so no word is split. */
    static List<Double> cuts(List<Pause> pauses, double duration, double maxPiece) {
        List<Double> cuts = new ArrayList<>();
        double last = 0;
        cuts.add(last);
        while (duration - last > maxPiece) {
            Pause best = null;
            for (Pause pause : pauses) {
                if (pause.middle() <= last + maxPiece * 0.4 || pause.middle() >= last + maxPiece) continue;
                if (best == null || pause.length() > best.length()) best = pause;
            }
            last = best == null ? last + maxPiece : best.middle();
            cuts.add(last);
        }
        cuts.add(duration);
        return cuts;
    }
}
