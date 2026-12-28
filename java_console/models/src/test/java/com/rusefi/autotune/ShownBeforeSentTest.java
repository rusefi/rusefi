package com.rusefi.autotune;

import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/** Compare the last completed writer tick with the decision at upload time. */
class ShownBeforeSentTest {
    /** 50 kPa, below the warning rows. */
    private static final int ROW = 1;
    private static final int COL = 2;
    /** A cell 80 % too rich: the wideband reads 0.56, past the rich edge, and the first removal is an edge step. */
    private static final double EIGHTY_RICH = 1 / 1.8;

    @Test
    void farRichRemovalCrossesTheThresholdInTheSendingTick() throws IniParsingException {
        StringBuilder unseen = new StringBuilder();
        int removals = 0;
        int secondRemovals = 0;
        int[] crossedOnSend = {0};
        for (double rate : new double[]{20, 25}) {
            double hz = rate;
            for (long s = 20601; s <= 20604; s++) {
                long seed = s;
                LiveDyno dyno = new LiveDyno(seed, (c, rpm, load) -> EIGHTY_RICH, 0.3);
                dyno.limit(Limits.DEFAULTS);
                dyno.pollHz = hz;
                LiveDyno.Scenario hold = LiveDyno.hold(ROW, COL);
                dyno.run(hold, 5);
                dyno.startLive();
                double start = dyno.time;
                // What the box showed after the newest tick, per cylinder.
                double[] shown = {Double.NaN, Double.NaN};
                double[] sent = {Double.NaN, Double.NaN};
                double[] seenTick = {Double.NaN};
                LiveDyno.Scenario watched = time -> {
                    double ticked = dyno.writer.tickedAtForUnitTest();
                    if (ticked != seenTick[0]) {
                        seenTick[0] = ticked;
                        for (int c = 0; c < 2; c++) {
                            if (Double.isFinite(sent[c])) {
                                assertEquals(sent[c], dyno.writer.pendingVe(c, ROW, COL), .001);
                                sent[c] = Double.NaN;
                            }
                            shown[c] = dyno.session.dueShare(c, ROW, COL);
                        }
                    }
                    return hold.at(time);
                };
                // Per cylinder: the removals of the cell so far, and its second removals.
                int[] count = {0, 0};
                int[] second = {0};
                dyno.onWrite = w -> {
                    int c = (int) w[1];
                    if ((int) w[2] == ROW && (int) w[3] == COL && w[5] < w[4]) {
                        count[c]++;
                        if (count[c] != 2) {
                            return;
                        }
                        second[0]++;
                        sent[c] = w[5];
                        assertTrue(dyno.session.dueShare(c, ROW, COL) >= 1, "sent below the threshold");
                        if (shown[c] < 1) {
                            crossedOnSend[0]++;
                            unseen.append(String.format(Locale.ROOT, " %.0f/s seed %d cylinder %d at %.2f s: %.2f -> "
                                + "%.2f after '%s';", hz, seed, c, w[0] - start, w[4], w[5], shown[c]));
                        }
                    }
                };
                dyno.run(watched, 10);
                assertTrue(Double.isNaN(sent[0]) && Double.isNaN(sent[1]));
                removals += count[0] + count[1];
                secondRemovals += second[0];
            }
        }
        // Each of the 16 runs (two rates, four seeds, two cylinders) has a second removal.
        assertEquals(16, secondRemovals, "second removals of " + removals + " removals");
        // A display refreshed after tick() must distinguish uploads from accumulating weight.
        assertEquals(secondRemovals, crossedOnSend[0], crossedOnSend[0] + " of " + secondRemovals + " second removals crossed on send:" + unseen);
    }
}
