package com.rusefi.ui.widgets.tune;

import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.RPM_BINS;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_keep_armed_learns_no_trims] Trims learned before a session, with closed loop and trim learning on in the
 * simulated tune: a table 8 % rich whose trims take the 8 % out, and a table 8 % lean whose trims add them, so the
 * mixture is right at Start. A session that keeps the ECU's suspend armed learns no trims until Stop; these runs count
 * the seconds each cell runs more than 4 % lean or rich, next to the same runs before keep-armed (the detector on, no
 * keep-armed) and with the detector off. They are the record of the owner's decision "one step ahead": where the
 * ECU's trim already takes fuel out, live tuning may lower the VE one leaner step ahead of it, and where the ECU cannot
 * give the trim back, as in a kept session until about 20 s after Stop, that cell's base fuel stays up to that step
 * short. Counting the ECU as learning none changes no write.
 */
class VeKeepArmedTrimsTest {
    /** How a run is set up. */
    enum Mode {
        DETECTOR_OFF("detector off"),
        BEFORE_KEEP_ARMED("detector on, no keep-armed"),
        KEPT("detector on, keep-armed");

        final String text;

        Mode(String text) {
            this.text = text;
        }
    }

    private static final double SECONDS = 180;
    private static final double LIMIT = 0.04;

    /** Per cell "cylinder:row:col", seconds more than 4 % lean and more than 4 % rich while the engine ran there. */
    static final class Counts {
        final Map<String, double[]> cells = new TreeMap<>();

        void add(String cell, double error, double dt) {
            double[] seconds = cells.computeIfAbsent(cell, c -> new double[2]);
            if (error < -LIMIT) {
                seconds[0] += dt;
            }
            if (error > LIMIT) {
                seconds[1] += dt;
            }
        }

        double lean(String cell) {
            return cells.getOrDefault(cell, new double[2])[0];
        }

        double rich(String cell) {
            return cells.getOrDefault(cell, new double[2])[1];
        }

        String text() {
            StringBuilder text = new StringBuilder();
            for (Map.Entry<String, double[]> cell : cells.entrySet()) {
                text.append(String.format(Locale.ROOT, "%s lean %.1f rich %.1f; ", cell.getKey(), cell.getValue()[0],
                    cell.getValue()[1]));
            }
            return text.toString();
        }
    }

    private static VeLiveDyno dyno(VeLiveDyno.Truth truth, Mode mode, double[][] trims) throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(1, truth, 0.3, true);
        dyno.detector = mode != Mode.DETECTOR_OFF;
        dyno.keepArmed = mode == Mode.KEPT;
        dyno.closedLoop = true;
        dyno.learning = true;
        dyno.closedLoopDelay = 0;
        dyno.trims = new double[][][]{copy(trims), copy(trims)};
        return dyno;
    }

    private static double[][] copy(double[][] trims) {
        double[][] copy = new double[trims.length][];
        for (int row = 0; row < trims.length; row++) {
            copy[row] = trims[row].clone();
        }
        return copy;
    }

    /** Runs the session for {@link #SECONDS} and counts, per step, the mixture of both cylinders where the engine is. */
    private static Counts session(VeLiveDyno dyno, VeLiveDyno.Scenario scenario) {
        dyno.run(scenario, 3);
        dyno.startLive();
        Counts counts = new Counts();
        double end = dyno.time + SECONDS;
        while (dyno.time < end) {
            double[] point = scenario.at(dyno.time);
            int row = VeLiveDyno.nearest(point[1], LOAD_BINS_KPA);
            int col = VeLiveDyno.nearest(point[0], RPM_BINS);
            for (int c = 0; c < 2; c++) {
                counts.add(c + ":" + row + ":" + col, dyno.pointError(c, point[0], point[1]), VeLiveDyno.PLANT_STEP);
            }
            dyno.run(scenario, VeLiveDyno.PLANT_STEP);
        }
        assertTrue(dyno.writer.active(), dyno.writer.message());
        return counts;
    }

    /** The hold on cell 1/1 of one table set-up, in each mode. */
    private static Map<Mode, Counts> hold(double off) throws IniParsingException {
        Map<Mode, Counts> counts = new java.util.EnumMap<>(Mode.class);
        for (Mode mode : Mode.values()) {
            VeLiveDyno dyno = dyno((c, rpm, load) -> 1 + off, mode, VeAutotuneTestModel.trims(off));
            counts.put(mode, session(dyno, VeLiveDyno.hold(1, 1)));
        }
        return counts;
    }

    /** Row 1: table 8 % rich, trims -8 %; row 2: table 8 % lean, trims +8 %; cell 3/3 6 % lean with no trim. */
    private static double kind(int row, int col, boolean trim) {
        double off = row == 1 ? -0.08 : row == 2 ? 0.08 : row == 3 && col == 3 ? 0.06 : 0;
        return trim && row == 3 ? 0 : off;
    }

    /** The ride over the cells of {@link #kind}, 20 s each with 3 s sweeps, in each mode. */
    private static Map<Mode, Counts> ride() throws IniParsingException {
        double[][] trims = new double[LOAD_BINS_KPA.length][RPM_BINS.length];
        for (int row = 0; row < trims.length; row++) {
            for (int col = 0; col < trims[row].length; col++) {
                trims[row][col] = kind(row, col, true);
            }
        }
        VeLiveDyno.Truth truth = (c, rpm, load) -> 1 + kind(VeLiveDyno.nearest(load, LOAD_BINS_KPA),
            VeLiveDyno.nearest(rpm, RPM_BINS), false);
        Map<Mode, Counts> counts = new java.util.EnumMap<>(Mode.class);
        for (Mode mode : Mode.values()) {
            counts.put(mode, session(dyno(truth, mode, trims), rideScenario()));
        }
        return counts;
    }

    static VeLiveDyno.Scenario rideScenario() {
        int[][] cells = {{1, 1}, {2, 2}, {1, 3}, {2, 1}, {3, 3}};
        double hold = 20;
        double sweep = 3;
        return t -> {
            double cycle = hold + sweep;
            int index = (int) Math.floor(t / cycle) % cells.length;
            int[] from = cells[index];
            int[] to = cells[(index + 1) % cells.length];
            double inCycle = t % cycle;
            double share = inCycle < hold ? 0 : (inCycle - hold) / sweep;
            return new double[]{RPM_BINS[from[1]] + (RPM_BINS[to[1]] - RPM_BINS[from[1]]) * share,
                LOAD_BINS_KPA[from[0]] + (LOAD_BINS_KPA[to[0]] - LOAD_BINS_KPA[from[0]]) * share, 30, 0};
        };
    }

    private static String table(String name, Map<Mode, Counts> counts) {
        StringBuilder text = new StringBuilder(name).append('\n');
        for (Map.Entry<Mode, Counts> mode : counts.entrySet()) {
            text.append("  ").append(mode.getKey().text).append(": ").append(mode.getValue().text()).append('\n');
        }
        return text.toString();
    }

    /** Prints the table, the measure behind the owner's decision. */
    private static String shown(String name, Map<Mode, Counts> counts) {
        String table = table(name, counts);
        System.out.print(table);
        return table;
    }

    /**
     * One step ahead, by the owner's decision: the trim floor lets the cell go one leaner step (5 %) ahead of its trim,
     * and in a kept session the ECU gives no trim back before Stop, so the cell runs that step lean until after Stop
     * (detector off: under a second; detector on without keep-armed: about 43 s).
     */
    @Test
    void aHoldOnACellWhoseTrimTakesFuelOutRunsOneStepAheadUntilAfterStopByTheOwnersDecision()
            throws IniParsingException {
        Map<Mode, Counts> counts = hold(-0.08);
        String table = shown("hold, table 8 % rich, trims -8 %", counts);
        for (int c = 0; c < 2; c++) {
            String cell = c + ":1:1";
            assertTrue(counts.get(Mode.KEPT).lean(cell) >= 170, table);
            assertTrue(counts.get(Mode.BEFORE_KEEP_ARMED).lean(cell) < 60, table);
            assertTrue(counts.get(Mode.DETECTOR_OFF).lean(cell) < 2, table);
            for (Mode mode : Mode.values()) {
                assertEquals(0, counts.get(mode).rich(cell), 1e-9, table);
            }
        }
    }

    /**
     * [tag:ve_keep_armed_learns_no_trims] The words for that cell in a kept session: the box tells the tuner to move on
     * (the trim comes back after Stop, no Move trims needed), and the cell's tooltip says until when.
     */
    @Test
    void aCellHeldByATrimInAKeptSessionSaysTheTrimComesBackOnlyAfterStop() throws IniParsingException {
        VeLiveDyno dyno = dyno((c, rpm, load) -> 1 - 0.08, Mode.KEPT, VeAutotuneTestModel.trims(-0.08));
        session(dyno, VeLiveDyno.hold(1, 1));
        VeTableCells cells = VeTestCells.of(dyno.session, VeOldLimits.LIMITS);
        for (int c = 0; c < 2; c++) {
            VeCellProposal cell = dyno.session.proposal(c, 1, 1);
            assertEquals(VeCellProposal.TrimHold.HELD, cell.trimHold, "cylinder " + c);
            assertEquals("Trim -8 % holds it - move on", VeCockpit.cellStatus(cells.source(), c, 1, 1).text,
                "cylinder " + c);
            assertEquals("Held: the ECU's trim already takes 8 % out here. The ECU gives no trim back until after "
                + "Stop.", cells.sentence(c, 1, 1), "cylinder " + c);
        }
        // The top load row is one the ECU never gives back, kept or not: there only Move trims frees a cell.
        assertFalse(dyno.session.ecuRelearns(0, LOAD_BINS_KPA.length - 1, 1));
    }

    /**
     * [tag:ve_keep_armed_learns_no_trims] Only a session told that the ECU learns after Stop says so: the same held cell
     * in a session whose tune lets the ECU learn no trims gives no trim back after Stop either, so its words do not
     * promise one.
     */
    @Test
    void aSessionWhoseEcuLearnsNoTrimsPromisesNoTrimBackAfterStop() throws IniParsingException {
        VeLiveDyno dyno = dyno((c, rpm, load) -> 1 - 0.08, Mode.KEPT, VeAutotuneTestModel.trims(-0.08));
        session(dyno, VeLiveDyno.hold(1, 1));
        dyno.session.learnsAfterStop = false;
        VeTableCells cells = VeTestCells.of(dyno.session, VeOldLimits.LIMITS);
        for (int c = 0; c < 2; c++) {
            assertFalse(dyno.session.relearnsAfterStop(c, 1, 1), "cylinder " + c);
            assertFalse(cells.sentence(c, 1, 1).contains(VeTableCells.TRIM_BACK_AFTER_STOP), cells.sentence(c, 1, 1));
        }
    }

    /** The other way round, on the safe side: the trim's added fuel stays until after Stop, so the cell runs 8 % rich. */
    @Test
    void aHoldOnACellWhoseTrimAddsFuelRunsRichUntilAfterStop() throws IniParsingException {
        Map<Mode, Counts> counts = hold(0.08);
        String table = shown("hold, table 8 % lean, trims +8 %", counts);
        for (int c = 0; c < 2; c++) {
            String cell = c + ":1:1";
            assertTrue(counts.get(Mode.KEPT).rich(cell) >= 170, table);
            assertTrue(counts.get(Mode.DETECTOR_OFF).rich(cell) < 2, table);
            for (Mode mode : Mode.values()) {
                assertEquals(0, counts.get(mode).lean(cell), 1e-9, table);
            }
        }
    }

    /**
     * One step ahead in a ride, by the owner's decision: the cells whose trims take fuel out run that step lean for every
     * second the engine is there in a kept session.
     */
    @Test
    void aRideOverCellsWhoseTrimsTakeOutOrAddFuelGoesOneStepAheadByTheOwnersDecision() throws IniParsingException {
        Map<Mode, Counts> counts = ride();
        String table = shown("ride", counts);
        for (int c = 0; c < 2; c++) {
            for (String cell : new String[]{c + ":1:1", c + ":1:3"}) {
                assertTrue(counts.get(Mode.KEPT).lean(cell) >= 30, cell + ": " + table);
                assertTrue(counts.get(Mode.DETECTOR_OFF).lean(cell) < 2, cell + ": " + table);
            }
        }
        for (String cell : counts.get(Mode.DETECTOR_OFF).cells.keySet()) {
            assertTrue(counts.get(Mode.DETECTOR_OFF).lean(cell) < 5, cell + ": " + table);
        }
    }

    /**
     * The owner's way to run: closed loop off in the tune. The ECU learns no trims with or without keep-armed, so the
     * written VE of a mixed ride is the same as before the session counted a kept one as learning none.
     */
    @Test
    void withClosedLoopOffTheWrittenVeIsTheSameAsBefore() throws IniParsingException {
        VeLiveDyno.Truth truth = (c, rpm, load) -> 1 + 0.06 * Math.sin(rpm / 700.0 + c) * Math.cos(load / 25.0);
        byte[][] written = new byte[2][];
        for (int run = 0; run < 2; run++) {
            VeLiveDyno dyno = new VeLiveDyno(45, truth, 0.3, true);
            dyno.detector = true;
            dyno.trims = new double[][][]{VeAutotuneTestModel.trims(-0.03), VeAutotuneTestModel.trims(0.02)};
            // Before: the session was told what the tune lets the ECU learn, whatever keep-armed does.
            dyno.learnsForUnitTest = run == 1 ? dyno.closedLoop && dyno.learning : null;
            VeLiveDyno.Scenario ride = rideScenario();
            dyno.run(ride, 2);
            dyno.startLive();
            dyno.run(ride, 240);
            assertTrue(dyno.writer.active());
            assertTrue(dyno.session.writes >= 5, "writes " + dyno.session.writes);
            assertFalse(dyno.keepArmedWrites.isEmpty());
            byte[] both = new byte[dyno.fields[0].getSize() + dyno.fields[1].getSize()];
            System.arraycopy(dyno.table0(dyno.ecu.working), 0, both, 0, dyno.fields[0].getSize());
            System.arraycopy(dyno.ecu.working.getRange(dyno.fields[1].getOffset(), dyno.fields[1].getSize()), 0, both,
                dyno.fields[0].getSize(), dyno.fields[1].getSize());
            written[run] = both;
        }
        assertTrue(Arrays.equals(written[0], written[1]), "every cell is written the same");
    }
}
