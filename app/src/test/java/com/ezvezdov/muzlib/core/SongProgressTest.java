package com.ezvezdov.muzlib.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SongProgressTest {

    @Test
    public void stepsFollowEachOtherWithoutGaps() {
        float previousEnd = 0;
        for (SongProgress.Step step : SongProgress.Step.values()) {
            assertEquals(previousEnd, SongProgress.fraction(step, -1, 0, 1000), 0.0001f);
            previousEnd = step.end();
        }
        assertEquals(1f, previousEnd, 0.0001f);
    }

    @Test
    public void downloadingFollowsTheBytes() {
        assertEquals(0.80f, SongProgress.fraction(SongProgress.Step.DOWNLOADING, 0, 99_999, 1), 0.0001f);
        assertEquals(0.88f, SongProgress.fraction(SongProgress.Step.DOWNLOADING, 100, 0, 1000), 0.0001f);
    }

    @Test
    public void aSilentStepNeverReachesItsEnd() {
        float fraction = SongProgress.fraction(SongProgress.Step.FINDING_AUDIO, -1, 1_000_000, 1000);
        assertTrue(fraction < SongProgress.Step.DOWNLOADING.start);
    }

    @Test
    public void learningAveragesWithThePast() {
        SongProgress progress = new SongProgress();
        long before = progress.expectedMillis(SongProgress.Step.FINDING_AUDIO);

        progress.learn(SongProgress.Step.FINDING_AUDIO, before * 3);

        assertEquals(before * 2, progress.expectedMillis(SongProgress.Step.FINDING_AUDIO));
    }
}
