package com.smartisan.music.domain;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PlaybackPolicyTest {
    @Test
    public void sequentialPlaybackStaysGaplessEvenWhenCrossfadeEnabled() {
        assertTrue(new PlaybackPolicy().shouldUseGapless(false, true));
    }

    @Test
    public void shuffleWithCrossfadeUsesEnvelope() {
        assertFalse(new PlaybackPolicy().shouldUseGapless(true, true));
    }

    @Test
    public void shuffleWithoutCrossfadeStaysGapless() {
        assertTrue(new PlaybackPolicy().shouldUseGapless(true, false));
    }
}
