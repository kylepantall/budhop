package io.github.kylepantall.budhop.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PlaybackSessionTest {

    @Test
    public void startsInactive() {
        PlaybackSession session = new PlaybackSession();
        assertFalse(session.isActive());
        assertFalse(session.attempted());
        assertEquals(0, session.activeForMs(1000));
    }

    @Test
    public void measuresHowLongPlaybackHasRun() {
        PlaybackSession session = new PlaybackSession();
        session.update(true, 1000);
        session.update(true, 1300);
        assertTrue(session.isActive());
        assertEquals(500, session.activeForMs(1500));
    }

    @Test
    public void aShortGapKeepsTheAttempt() {
        PlaybackSession session = new PlaybackSession();
        session.update(true, 0);
        session.markAttempted();
        session.update(false, 10_000);
        session.update(true, 10_000 + PlaybackSession.RESTART_GAP_MS - 1);
        assertTrue(session.attempted());
    }

    @Test
    public void aLongGapAllowsANewAttempt() {
        PlaybackSession session = new PlaybackSession();
        session.update(true, 0);
        session.markAttempted();
        session.update(false, 10_000);
        session.update(true, 10_000 + PlaybackSession.RESTART_GAP_MS);
        assertFalse(session.attempted());
    }

    @Test
    public void theFirstStartIsAlwaysANewStretch() {
        PlaybackSession session = new PlaybackSession();
        session.update(true, 5);
        assertFalse(session.attempted());
        assertTrue(session.isActive());
    }

    @Test
    public void stoppingClearsTheRunningTime() {
        PlaybackSession session = new PlaybackSession();
        session.update(true, 0);
        session.update(false, 400);
        assertFalse(session.isActive());
        assertEquals(0, session.activeForMs(900));
    }
}
