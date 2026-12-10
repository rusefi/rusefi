package com.rusefi.ui.widgets.tune;

import com.rusefi.ui.widgets.tune.ChipActivityTracker.Filter;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static com.rusefi.ui.widgets.tune.ChipActivityTracker.HOLD_MS;
import static com.rusefi.ui.widgets.tune.ChipActivityTracker.JUST_CHANGED_MS;
import static org.junit.jupiter.api.Assertions.*;

class ChipActivityTrackerTest {
    private final AtomicLong now = new AtomicLong(1_000_000);
    private final ChipActivityTracker tracker = new ChipActivityTracker(now::get);

    @Test
    void unchangedChipsShowOnlyWhenActive() {
        assertFalse(tracker.isShown("fan", false, Filter.ACTIVE_AND_RECENT), "off since connecting: folded away");
        assertTrue(tracker.isShown("pump", true, Filter.ACTIVE_AND_RECENT), "on since connecting: shown");
    }

    @Test
    void activeChipIsNeverHidden() {
        tracker.changed("fan");
        now.addAndGet(10 * HOLD_MS);
        assertTrue(tracker.isShown("fan", true, Filter.ACTIVE_AND_RECENT), "long after its last change, still on");
    }

    @Test
    void offChipStaysForTheHoldAfterItsLastChange() {
        tracker.changed("fan");
        now.addAndGet(HOLD_MS - 1);
        assertTrue(tracker.isShown("fan", false, Filter.ACTIVE_AND_RECENT));
        assertEquals(1, tracker.remainingMs("fan"));
        now.addAndGet(1);
        assertFalse(tracker.isShown("fan", false, Filter.ACTIVE_AND_RECENT), "a minute after the change: folded");
        assertEquals(0, tracker.remainingMs("fan"));
    }

    @Test
    void blinkingChipStaysWhileItBlinksAndAMinuteAfter() {
        // the firmware alternates a cut reason with 0 every 0.3 s
        for (int flip = 0; flip < 1000; flip++) {
            tracker.changed("cut");
            now.addAndGet(300);
            boolean on = flip % 2 == 0;
            assertTrue(tracker.isShown("cut", on, Filter.ACTIVE_AND_RECENT), "flip " + flip);
        }
        // it stops blinking, off: the minute runs from the last flip
        now.addAndGet(HOLD_MS - 301);
        assertTrue(tracker.isShown("cut", false, Filter.ACTIVE_AND_RECENT));
        now.addAndGet(1);
        assertFalse(tracker.isShown("cut", false, Filter.ACTIVE_AND_RECENT));
    }

    @Test
    void onlyTheChangedChipsAreRecent() {
        tracker.changed("pump");
        assertFalse(tracker.isShown("fan", false, Filter.ACTIVE_AND_RECENT));
        assertTrue(tracker.isShown("pump", false, Filter.ACTIVE_AND_RECENT));
        assertFalse(tracker.isShown("cut", false, Filter.ACTIVE_AND_RECENT));
    }

    @Test
    void justChangedForAFewSeconds() {
        assertFalse(tracker.isJustChanged("fan"));
        tracker.changed("fan");
        assertTrue(tracker.isJustChanged("fan"));
        now.addAndGet(JUST_CHANGED_MS);
        assertFalse(tracker.isJustChanged("fan"));
        assertTrue(tracker.isShown("fan", false, Filter.ACTIVE_AND_RECENT), "still in its minute");
    }

    @Test
    void forgetClearsEveryRecentChange() {
        tracker.changed("fan");
        tracker.changed("pump");
        tracker.forget();
        assertFalse(tracker.isShown("fan", false, Filter.ACTIVE_AND_RECENT), "reconnect: nothing is recent");
        assertEquals(0, tracker.remainingMs("pump"));
    }

    @Test
    void allShowsEveryChip() {
        tracker.changed("fan");
        for (boolean on : new boolean[]{false, true}) {
            assertTrue(tracker.isShown("fan", on, Filter.ALL));
            assertTrue(tracker.isShown("pump", on, Filter.ALL));
        }
    }

    @Test
    void countingDownOnlyWhileAnOffChipIsStillRecent() {
        assertFalse(tracker.isCountingDown("fan", false), "nothing changed");
        tracker.changed("fan");
        assertFalse(tracker.isCountingDown("fan", true), "on: shown anyway, no countdown");
        assertTrue(tracker.isCountingDown("fan", false));
        now.addAndGet(HOLD_MS);
        assertFalse(tracker.isCountingDown("fan", false), "the minute is over");
    }
}
