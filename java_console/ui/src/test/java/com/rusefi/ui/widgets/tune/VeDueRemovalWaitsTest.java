package com.rusefi.ui.widgets.tune;

import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Why the cell box says "Less fuel due" and not "Less fuel due - move on": a removal with all of its data waits while
 * the point wanders on its cell, goes out once the engine is far from the cell, and goes on waiting while the engine
 * runs in the cell next to it, which is where a tuner who moves on goes.
 */
class VeDueRemovalWaitsTest {
    private static final int ROW = 3;
    private static final int COL = 2;

    /** Runs at these RPM and load, 150 rpm to either side of it: never still, as a real engine at high load. */
    private static VeLiveDyno.Scenario wandering(double rpm, double load) {
        return t -> new double[]{rpm + 150 * Math.sin(2 * Math.PI * t / 1.6), load, 30, 0};
    }

    /** A dyno whose rear cell ({@link #ROW}, {@link #COL}) reads rich, has all of its data and waits. */
    private static VeLiveDyno due() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(5, (c, rpm, load) -> load > 80 && rpm < 3400 ? 0.95 : 1.0, 0.3);
        dyno.startLive();
        dyno.run(wandering(3000, 90), 8);
        assertTrue(dyno.session.dueShare(0, ROW, COL) >= 1, "all of its data: " + dyno.session.dueShare(0, ROW, COL));
        assertTrue(dyno.session.proposal(0, ROW, COL).offeredPercent < 0, "it wants less fuel");
        assertEquals(1, writes(dyno), "it waits while the point wanders");
        return dyno;
    }

    /** VE values the cell held, the one at Start included. */
    private static int writes(VeLiveDyno dyno) {
        return dyno.history()[0][ROW][COL].size();
    }

    @Test
    void farFromTheCellTheRemovalGoesOut() throws IniParsingException {
        VeLiveDyno dyno = due();
        dyno.run(wandering(1500, 40), 3);
        assertTrue(writes(dyno) > 1, "the engine left the cell and the cells next to it");
    }

    @Test
    void inTheCellNextToItTheRemovalGoesOnWaiting() throws IniParsingException {
        VeLiveDyno dyno = due();
        dyno.run(wandering(4300, 90), 20);
        assertEquals(1, writes(dyno), "20 s in the next cell release nothing");
        dyno.run(wandering(1500, 40), 3);
        assertTrue(writes(dyno) > 1, "only far from it");
    }
}
