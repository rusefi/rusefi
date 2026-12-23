package com.rusefi.ui.widgets.tune;

import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/**
 * What the cell box shows in the tick before a removal goes out. KNOWN DEFECT: the second removal of a far-rich cell
 * goes out in the tick in which its share reaches the due weight, so the box never shows "Wants -... · data 100 %"
 * before it; holding the removal for one tick would put it out of step with a lean cell's addition (rich is corrected
 * like lean) and push the pace of the additions after it later.
 */
class VeShownBeforeSentTest {
    /** 50 kPa, below the warning rows. */
    private static final int ROW = 1;
    private static final int COL = 2;
    /** A cell 80 % too rich: the wideband reads 0.56, past the rich edge, and the first removal is an edge step. */
    private static final double EIGHTY_RICH = 1 / 1.8;

    @Test
    void knownDefectARemovalOfAFarRichCellGoesOutBeforeTheBoxShowsItDue() throws IniParsingException {
        StringBuilder unseen = new StringBuilder();
        int removals = 0;
        int seconds = 0;
        int[] early = {0};
        for (double rate : new double[]{20, 25}) {
            double hz = rate;
            for (long s = 20601; s <= 20604; s++) {
                long seed = s;
                VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> EIGHTY_RICH, 0.3);
                dyno.limit(VeLimits.DEFAULTS);
                dyno.pollHz = hz;
                VeLiveDyno.Scenario hold = VeLiveDyno.hold(ROW, COL);
                dyno.run(hold, 5);
                dyno.startLive();
                double start = dyno.time;
                // What the box showed after the newest tick, per cylinder.
                String[] shown = {"", ""};
                double[] seenTick = {Double.NaN};
                VeLiveDyno.Scenario watched = time -> {
                    double ticked = dyno.writer.tickedAtForUnitTest();
                    if (!(ticked == seenTick[0])) {
                        seenTick[0] = ticked;
                        VeTableCells.Source source = VeTestCells.of(dyno.session, VeLimits.DEFAULTS).source();
                        for (int c = 0; c < 2; c++) {
                            shown[c] = VeCockpit.detail(source, c, ROW, COL, VeTableCells.View.VE);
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
                        if (!(shown[c].startsWith("Wants -") && shown[c].contains("data 100 %"))) {
                            early[0]++;
                            unseen.append(String.format(Locale.ROOT, " %.0f/s seed %d cylinder %d at %.2f s: %.2f -> "
                                + "%.2f after '%s';", hz, seed, c, w[0] - start, w[4], w[5], shown[c]));
                        }
                    }
                };
                dyno.run(watched, 10);
                removals += count[0] + count[1];
                seconds += second[0];
            }
        }
        // Each of the 16 runs (two rates, four seeds, two cylinders) has a second removal.
        assertEquals(16, seconds, "second removals of " + removals + " removals");
        // BUG (the defect above): it should be 0; today every second removal goes out before the box shows it due.
        assertEquals(seconds, early[0], early[0] + " of " + seconds + " second removals:" + unseen);
    }
}
