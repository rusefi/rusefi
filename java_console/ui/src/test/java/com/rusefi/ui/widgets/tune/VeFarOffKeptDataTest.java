package com.rusefi.ui.widgets.tune;

import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_range_edge] A reading past the range counts at the edge: it says the cell is at least that far off, not
 * how far. A written cell whose data rest on an edge keeps none of it at that write, in both statistics, so the edge
 * readings never turn into "this cell is right" after the fuel changed.
 */
class VeFarOffKeptDataTest {
    /** 90 kPa, a warning row at the default limits. */
    private static final int HIGH_ROW = 3;
    private static final int COL = 2;

    private static VeLiveDyno dyno(long seed, double ratio) throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> ratio, 0.3);
        dyno.limit(VeLimits.DEFAULTS);
        return dyno;
    }

    /**
     * A cell 60 % lean at 90 kPa, held for 10 s before Start, so a pile of edge readings is kept at the edge write: it
     * reaches its session limit while still lean, and no write after that takes fuel out of it while it is more than
     * 2 % lean (R1: at high load a lean reading always gets fuel).
     */
    @Test
    void aLeanCellAtItsSessionLimitAtHighLoadNeverLosesFuelToKeptEdgeData() throws IniParsingException {
        StringBuilder wrong = new StringBuilder();
        for (long seed = 7801; seed <= 7804; seed++) {
            VeLiveDyno dyno = dyno(seed, 1.6);
            VeLiveDyno.Scenario hold = VeLiveDyno.hold(HIGH_ROW, COL);
            dyno.run(hold, 10);
            dyno.startLive();
            double start = dyno.time;
            int[] seen = {1, 1};
            double[] error = {dyno.cellError(0, HIGH_ROW, COL), dyno.cellError(1, HIGH_ROW, COL)};
            while (dyno.time < start + 20) {
                dyno.run(hold, 0.05);
                for (int c = 0; c < 2; c++) {
                    List<Double> values = dyno.history()[c][HIGH_ROW][COL];
                    for (; seen[c] < values.size(); seen[c]++) {
                        if (values.get(seen[c]) < values.get(seen[c] - 1) && error[c] < -0.02) {
                            wrong.append(String.format(java.util.Locale.ROOT,
                                " seed %d cylinder %d at %.2f s: %.2f -> %.2f while %.1f %% lean;", seed, c,
                                dyno.time - start, values.get(seen[c] - 1), values.get(seen[c]), -error[c] * 100));
                        }
                    }
                    error[c] = dyno.cellError(c, HIGH_ROW, COL);
                }
            }
        }
        assertEquals("", wrong.toString());
    }

    /** 50 kPa, below the warning rows. */
    private static final int LOW_ROW = 1;
    /** A cell 80 % too rich: the wideband reads 0.56, past the rich edge. */
    private static final double EIGHTY_RICH = 1 / 1.8;
    /**
     * The second removal of an 80 % rich cell after a 5 s hold comes from its readings since the first: 1.7 to 1.8 s
     * after Start on these seeds, against 2.9 to 3.3 s when the edge readings it kept were rescaled to "right".
     */
    private static final double SECOND_REMOVAL_SECONDS = 2.3;

    @Test
    void aFarRichCellsSecondRemovalComesOnItsReadingsSinceTheFirst() throws IniParsingException {
        for (long seed = 20101; seed <= 20104; seed++) {
            VeLiveDyno dyno = dyno(seed, EIGHTY_RICH);
            VeLiveDyno.Scenario hold = VeLiveDyno.hold(LOW_ROW, COL);
            dyno.run(hold, 5);
            dyno.startLive();
            double start = dyno.time;
            double[] second = {Double.NaN, Double.NaN};
            while (dyno.time < start + 10) {
                dyno.run(hold, 0.05);
                for (int c = 0; c < 2; c++) {
                    if (Double.isNaN(second[c]) && dyno.history()[c][LOW_ROW][COL].size() >= 3) {
                        second[c] = dyno.time - start;
                    }
                }
            }
            for (int c = 0; c < 2; c++) {
                List<Double> values = dyno.history()[c][LOW_ROW][COL];
                String where = "seed " + seed + " cylinder " + c + ": " + values + ", second removal " + second[c]
                    + " s";
                assertTrue(values.get(1) < values.get(0) && values.get(2) < values.get(1), where);
                assertTrue(second[c] <= SECOND_REMOVAL_SECONDS, where);
            }
        }
    }

    /**
     * After an edge-sized write the cell's text never says the data it kept call it right while it is still more than
     * 2 % off: it kept no data at that write.
     */
    @Test
    void theTextNeverSaysTheKeptDataCallAFarCellRightAfterItsEdgeWrite() throws IniParsingException {
        for (double ratio : new double[]{EIGHTY_RICH, 1.6}) {
            for (int row : new int[]{LOW_ROW, HIGH_ROW}) {
                VeLiveDyno dyno = dyno(20201, ratio);
                VeLiveDyno.Scenario hold = VeLiveDyno.hold(row, COL);
                dyno.run(hold, 5);
                dyno.startLive();
                double start = dyno.time;
                StringBuilder said = new StringBuilder();
                while (dyno.time < start + 10) {
                    dyno.run(hold, 0.05);
                    VeTableCells cells = VeTestCells.of(dyno.session, VeLimits.DEFAULTS);
                    for (int c = 0; c < 2; c++) {
                        if (dyno.history()[c][row][COL].size() < 2 || Math.abs(dyno.cellError(c, row, COL)) <= 0.02) {
                            continue;
                        }
                        String sentence = cells.sentence(c, row, COL);
                        if (sentence.startsWith(VeTableCells.CHECKING_TEXT)
                                || dyno.session.proposal(c, row, COL).checking) {
                            said.append(String.format(java.util.Locale.ROOT, " cylinder %d at %.2f s, %.1f %% off;", c,
                                dyno.time - start, dyno.cellError(c, row, COL) * 100));
                        }
                    }
                }
                assertEquals("", said.toString(), "ratio " + ratio + " row " + row);
            }
        }
    }
}
