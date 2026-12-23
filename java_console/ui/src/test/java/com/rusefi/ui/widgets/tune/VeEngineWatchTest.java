package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The move's engine check: every live poll counts, and silence is no stopped engine. */
class VeEngineWatchTest {
    private long now;

    @Test
    void onlyAFreshPollWithRpmZeroIsAStoppedEngine() {
        VeEngineWatch watch = new VeEngineWatch(() -> now);
        assertFalse(watch.stopped(), "no poll yet");
        watch.poll(0);
        assertTrue(watch.stopped());
        // The VE Autotune tables' feed may pause (the ECU's RAM takes a write, the tab is hidden): polls go on.
        now += LiveChannelFeed.STALE_MILLIS;
        assertTrue(watch.stopped());
        now += 1;
        assertFalse(watch.stopped(), "no fresh poll: the ignition may be off");
        watch.poll(0);
        assertTrue(watch.stopped());
        watch.poll(850);
        assertFalse(watch.stopped());
        watch.poll(Double.NaN);
        assertFalse(watch.stopped(), "no RPM in the poll");
    }
}
