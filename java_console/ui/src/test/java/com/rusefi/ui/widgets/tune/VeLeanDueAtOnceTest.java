package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What any rule that sends a lean warning-row cell its fuel sooner must keep: a small addition (inside the operator's
 * band) waits for a hold, a written cell gets no second addition on the data it kept from before alone, sweeps through
 * a lean cell do not stack its fuel, a removal goes out no sooner, and below the warning rows additions keep the pace.
 */
class VeLeanDueAtOnceTest {
    private static final int ROW = VeReversionHighLoadTest.HIGH_ROW;
    private static final int COL = 1;

    private static VeAutotune tune(ConfigurationImage working, VeLimits limits) throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune tune = new VeAutotune(ini, working, ini.getVeAnalyzeMaps().get(0));
        tune.setLimits(limits);
        return tune;
    }

    private static VeLiveSession session(VeAutotune tune, ConfigurationImage working, VeLimits limits) {
        return new VeLiveSession(Collections.singletonList(tune), new boolean[]{true}, working, limits);
    }

    /**
     * Readings of a cell whose engine needs {@code needed}, the point stepping 60 rpm either side of the cell's
     * column, so the point itself never holds still (the hold allows 100 rpm) while nearly all of each reading's
     * weight reaches the cell.
     */
    private static void feed(VeAutotune tune, int row, int col, double needed, int frames, double[] time) {
        feed(tune, row, col, 0, needed, frames, time);
    }

    /** {@link #feed} with the point jittering around {@code offset} rpm from the cell's breakpoint. */
    private static void feed(VeAutotune tune, int row, int col, double offset, double needed, int frames,
                             double[] time) {
        for (int i = 0; i < frames; i++) {
            double ve = tune.ve.values[row][col];
            double lambda = needed / ve;
            double rpm = VeAutotuneTestModel.RPM_BINS[col] + offset + (i % 2 == 0 ? -60 : 60);
            Map<String, Double> point = VeAutotuneTestModel.frame(true, rpm, VeAutotuneTestModel.LOAD_BINS_KPA[row],
                lambda, lambda);
            point.put("currentVe", ve);
            // The frame's enrichment, which a leaner write's trim floor counts on, as live frames give it.
            tune.newestFrame(point);
            assertTrue(tune.learn(point, lambda, lambda, null, null, false, true, VeAutotune.NOMINAL_FRAME_SECONDS,
                time[0]), () -> "rejected: " + tune.reason);
            time[0] += VeAutotune.NOMINAL_FRAME_SECONDS;
        }
    }

    private static double now(double[] time) {
        return time[0] - VeAutotune.NOMINAL_FRAME_SECONDS;
    }

    /**
     * Readings of {@link #feed} in visits of {@code frames} each, {@link #AWAY_SECONDS} apart: the averaged point never
     * holds for {@link VeAutotune#HOLD_SECONDS} either, while the cell's weight adds up.
     */
    private static void visits(VeAutotune tune, int row, int col, double needed, int visits, int frames,
                               double[] time) {
        for (int i = 0; i < visits; i++) {
            if (i > 0) {
                time[0] += AWAY_SECONDS;
            }
            feed(tune, row, col, needed, frames, time);
        }
    }

    /** Between two visits of {@link #visits}: longer than any hold, so each visit starts its hold afresh. */
    private static final double AWAY_SECONDS = 2;

    /**
     * An addition between the 0.5 % that a lean warning-row cell is held to and the band (2 %) keeps its hold: on
     * plenty of data, with no hold and no pass, it is not due. The readings come in three short visits, so neither
     * the point nor its average holds (the averaged hold counts for an addition in a warning row,
     * [tag:ve_idle_average_hold]).
     */
    @Test
    void anAdditionInsideTheBandStillWaitsForAHold() throws IniParsingException {
        ConfigurationImage working = VeAutotuneTestModel.image(true);
        VeAutotune tune = tune(working, VeLimits.DEFAULTS);
        VeLiveSession session = session(tune, working, VeLimits.DEFAULTS);
        double[] time = {0};
        visits(tune, ROW, COL, 50 * 1.015, 3, 10, time);
        VeCellProposal cell = session.proposal(0, ROW, COL);
        assertTrue(cell.newVe > cell.oldVe, cell.status + " " + cell.needPercent);
        assertEquals(1.5, cell.needPercent, 0.01);
        assertTrue(cell.weight >= session.dueWeight(0, cell), "weight " + cell.weight);
        assertFalse(tune.holdingStill(now(time), ROW, COL));
        assertFalse(tune.averageHolds(now(time), ROW, COL));
        assertFalse(session.due(0, ROW, COL, now(time)), "a small addition waits for a hold");
    }

    /**
     * A written cell: the data it kept from before its change ask for +4.8 % on their own due weight, but its
     * readings since the change are too few and neither the point nor its average holds: it is not due on the kept
     * data alone.
     */
    @Test
    void aSecondAdditionDoesNotGoOutOnKeptDataAlone() throws IniParsingException {
        ConfigurationImage working = VeAutotuneTestModel.image(true);
        VeAutotune tune = tune(working, VeLimits.DEFAULTS);
        double[] time = {0};
        feed(tune, ROW, COL, 55, 20, time);
        tune.writeVe(working, ROW, COL, 52.5);
        assertEquals(1, tune.reloadVe(working, time[0]).size());
        VeLiveSession session = session(tune, working, VeLimits.DEFAULTS);
        // The point comes back after a while: neither it nor its average holds yet.
        time[0] += AWAY_SECONDS;
        feed(tune, ROW, COL, 55, 2, time);
        VeCellProposal cell = session.proposal(0, ROW, COL);
        assertTrue(cell.newVe > cell.oldVe && cell.weight >= session.dueWeight(0, cell), "the kept data are due: "
            + cell.status + " weight " + cell.weight + " need " + cell.needPercent);
        double fresh = tune.stats.freshSummary(ROW, COL).weight;
        assertTrue(fresh < VeAutotune.MIN_WEIGHT, "readings since the change " + fresh);
        assertFalse(tune.holdingStill(now(time), ROW, COL));
        assertFalse(tune.averageHolds(now(time), ROW, COL));
        assertFalse(session.due(0, ROW, COL, now(time)), "not due on kept data alone");
    }

    /**
     * The checker's pulls (VeLiveSessionTest's 400 rpm/s pulls through 55-90 kPa), the engine 8 % lean everywhere,
     * the owner's default limits, 25 readings a second: the 90 kPa / 4000 rpm cell (3/3) ends no richer than with
     * today's rules (median over three seeds and both cylinders, +0.5 points at most).
     */
    @Test
    void sweepsThroughALeanCellDoNotStackItsFuel() throws IniParsingException {
        List<Double> ends = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (long seed = 99801; seed < 99804; seed++) {
            VeLiveDyno.Scenario pulls = VeLiveDyno.pulls(400, VeLiveSessionTest.PULL_FROM, VeLiveSessionTest.PULL_TO,
                55, 90);
            VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> 1.08, 0.3);
            dyno.limit(VeLimits.DEFAULTS);
            dyno.pollHz = 25;
            dyno.run(pulls, 1);
            dyno.startLive();
            dyno.run(pulls, 60);
            for (int c = 0; c < 2; c++) {
                double end = dyno.cellError(c, 3, 3) * 100;
                ends.add(end);
                text.append(String.format(Locale.ROOT, " %d/%d %+.2f", seed, c, end));
            }
        }
        Collections.sort(ends);
        double median = (ends.get(2) + ends.get(3)) / 2;
        System.out.println("cell 3/3 at 60 s:" + text + "; median " + median);
        assertTrue(median <= BEFORE_PULLS_MEDIAN + 0.5, "median " + median + ":" + text);
    }

    /** The median of {@link #sweepsThroughALeanCellDoNotStackItsFuel} with today's rules. */
    private static final double BEFORE_PULLS_MEDIAN = 2.31;

    /**
     * A removal never goes out sooner than with today's rules: a rich 90 kPa cell next to a lean one and a rich 50 kPa
     * cell, held one after the other at 25 readings a second with the owner's default limits; the first removal of
     * each goes out no sooner than it did.
     */
    @Test
    void aRemovalIsNeverSentSoonerThanBefore() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(31, (c, rpm, load) -> load > 80 ? rpm < 2500 ? 1.06 : 0.95
            : load < 60 && rpm < 2500 ? 0.94 : 1, 0.3);
        dyno.limit(VeLimits.DEFAULTS);
        dyno.pollHz = 25;
        dyno.run(VeLiveDyno.hold(1, 1), 1);
        dyno.startLive();
        double start = dyno.time;
        double[][] firstRemoval = new double[2][3];
        for (double[] cylinder : firstRemoval) {
            java.util.Arrays.fill(cylinder, Double.NaN);
        }
        List<double[]> writes = new ArrayList<>();
        dyno.onWrite = w -> {
            writes.add(w);
            int c = (int) w[1];
            int which = (int) w[2] == 3 && (int) w[3] == 2 ? 0 : (int) w[2] == 1 && (int) w[3] == 1 ? 1 : -1;
            if (which >= 0 && w[5] < w[4] && Double.isNaN(firstRemoval[c][which])) {
                firstRemoval[c][which] = w[0] - start;
            }
        };
        dyno.run(VeLiveDyno.hold(3, 1), 6);
        dyno.run(VeLiveDyno.hold(3, 2), 8);
        dyno.run(VeLiveDyno.hold(1, 1), 8);
        StringBuilder text = new StringBuilder();
        for (double[] w : writes) {
            text.append(String.format(Locale.ROOT, " %.2f:%d/%d/%d %.1f->%.1f", w[0] - start, (int) w[1], (int) w[2],
                (int) w[3], w[4], w[5]));
        }
        System.out.println("first removals " + java.util.Arrays.deepToString(firstRemoval) + ";" + text);
        for (int c = 0; c < 2; c++) {
            for (int which = 0; which < 2; which++) {
                assertFalse(Double.isNaN(firstRemoval[c][which]), c + "/" + which + text);
                assertTrue(firstRemoval[c][which] >= BEFORE_REMOVALS[c][which] - 1e-6, c + "/" + which + " at "
                    + firstRemoval[c][which] + " before " + BEFORE_REMOVALS[c][which] + text);
            }
        }
    }

    /** {@link #aRemovalIsNeverSentSoonerThanBefore}'s first removals with today's rules: per cylinder, 3/2 and 1/1. */
    private static final double[][] BEFORE_REMOVALS = {{7.618, 15.732}, {7.618, 15.732}};

    /**
     * [tag:ve_idle_average_hold] In a warning row the averaged point's hold counts for an addition, at the cell's due
     * weight: MAP pulsation keeps the point itself from holding still at high load, and a lean reading there always
     * gets its fuel. The 90 kPa cell 10 % lean, the point jittering 60 rpm either side, is due although the point does
     * not hold still.
     */
    @Test
    void aWarningRowAdditionIsDueAtTheAveragedHold() throws IniParsingException {
        ConfigurationImage working = VeAutotuneTestModel.image(true);
        VeAutotune tune = tune(working, VeLimits.DEFAULTS);
        VeLiveSession session = session(tune, working, VeLimits.DEFAULTS);
        double[] time = {0};
        feed(tune, ROW, COL, tune.ve.values[ROW][COL] * 1.1, 30, time);
        VeCellProposal cell = session.proposal(0, ROW, COL);
        assertTrue(cell.newVe > cell.oldVe && cell.weight >= session.dueWeight(0, cell), cell.status + " weight "
            + cell.weight);
        assertFalse(tune.holdingStill(now(time), ROW, COL), "the point itself does not hold still");
        assertTrue(tune.averageHolds(now(time), ROW, COL), "the averaged point holds");
        assertTrue(session.due(0, ROW, COL, now(time)), "due at the averaged hold");
    }

    /**
     * [tag:ve_idle_average_hold] The same at less than the full weight: a 0.1 s frame at high load counts 2.5 samples
     * ([tag:ve_high_load_real_time]), so a point on the breakpoint passes the full weight as its averaged point first
     * holds; around 2500 rpm, half way to the next breakpoint, after 18 frames the cell's weight is between
     * {@link VeAutotune#FAST_WEIGHT} and {@link VeAutotune#FULL_WEIGHT}, at least its due weight, and the averaged
     * point holds: the warning row's addition is due by the cell's due weight, not by the full weight.
     */
    @Test
    void aWarningRowAdditionIsDueAtTheAveragedHoldBeforeItsFullWeight() throws IniParsingException {
        ConfigurationImage working = VeAutotuneTestModel.image(true);
        VeAutotune tune = tune(working, VeLimits.DEFAULTS);
        VeLiveSession session = session(tune, working, VeLimits.DEFAULTS);
        double[] time = {0};
        feed(tune, ROW, COL, 500, tune.ve.values[ROW][COL] * 1.1, 18, time);
        VeCellProposal cell = session.proposal(0, ROW, COL);
        String what = cell.status + " weight " + cell.weight + " due " + session.dueWeight(0, cell);
        assertTrue(cell.newVe > cell.oldVe && cell.weight >= session.dueWeight(0, cell), what);
        assertTrue(cell.weight > VeAutotune.FAST_WEIGHT && cell.weight < VeAutotune.FULL_WEIGHT, what);
        assertFalse(tune.holdingStill(now(time), ROW, COL), "the point itself does not hold still");
        assertTrue(tune.averageHolds(now(time), ROW, COL), "the averaged point holds");
        assertTrue(session.due(0, ROW, COL, now(time)), "due at the averaged hold: " + what);
    }

    /**
     * A removal in a high-load row (with the default limits the warning rows) is never due by the averaged point's
     * hold alone: the 90 kPa cell 10 % rich, the point jittering as above, waits for the point itself to hold or for
     * the passed rule.
     */
    @Test
    void aWarningRowRemovalIsNeverDueByTheAveragedHoldAlone() throws IniParsingException {
        ConfigurationImage working = VeAutotuneTestModel.image(true);
        VeAutotune tune = tune(working, VeLimits.DEFAULTS);
        VeLiveSession session = session(tune, working, VeLimits.DEFAULTS);
        double[] time = {0};
        feed(tune, ROW, COL, tune.ve.values[ROW][COL] * 0.9, 30, time);
        VeCellProposal cell = session.proposal(0, ROW, COL);
        assertTrue(cell.newVe < cell.oldVe && cell.weight >= session.dueWeight(0, cell), cell.status + " weight "
            + cell.weight);
        assertFalse(tune.holdingStill(now(time), ROW, COL));
        assertTrue(tune.averageHolds(now(time), ROW, COL));
        assertFalse(session.due(0, ROW, COL, now(time)), "a removal waits for the point itself");
    }

    /**
     * [tag:ve_idle_average_hold] Today's rule where "High load starts at" is raised (95 kPa): the 90 kPa row is still a
     * warning row but no high-load row, and there the averaged point's hold counts for taking fuel out as below the
     * high-load rows. The 90 kPa cell 10 % rich, the point jittering as above, is due at the averaged hold.
     */
    @Test
    void aRemovalInAWarningRowBelowARaisedHighLoadStartIsDueAtTheAveragedHold() throws IniParsingException {
        VeLimits raised = VeLimits.DEFAULTS.withHighLoadKpa(95);
        ConfigurationImage working = VeAutotuneTestModel.image(true);
        VeAutotune tune = tune(working, raised);
        VeLiveSession session = session(tune, working, raised);
        assertTrue(tune.guardedRows(raised)[ROW], "a warning row");
        assertFalse(session.highLoad(0, ROW), "no high-load row");
        double[] time = {0};
        feed(tune, ROW, COL, tune.ve.values[ROW][COL] * 0.9, 30, time);
        VeCellProposal cell = session.proposal(0, ROW, COL);
        assertTrue(cell.newVe < cell.oldVe && cell.weight >= session.dueWeight(0, cell), cell.status + " weight "
            + cell.weight);
        assertFalse(tune.holdingStill(now(time), ROW, COL));
        assertTrue(tune.averageHolds(now(time), ROW, COL));
        assertTrue(session.due(0, ROW, COL, now(time)), "due at the averaged hold below the high-load rows");
    }

    /**
     * Below the warning rows a lean cell's addition is never sent outside the decisions' pace: the 70 kPa cell 10 %
     * lean is due at the averaged point's hold ([tag:ve_idle_average_hold]) and keeps the pace.
     */
    @Test
    void noAdditionIsOutsideThePaceBelowTheWarningRows() throws IniParsingException {
        ConfigurationImage working = VeAutotuneTestModel.image(true);
        VeAutotune tune = tune(working, VeLimits.DEFAULTS);
        VeLiveSession session = session(tune, working, VeLimits.DEFAULTS);
        double[] time = {0};
        feed(tune, ROW - 1, COL, tune.ve.values[ROW - 1][COL] * 1.1, 30, time);
        assertTrue(session.due(0, ROW - 1, COL, now(time)), "due at the averaged hold");
        assertNotNull(session.adding(now(time), null, false), "an addition is due");
        assertNull(session.highLoadAdding(new double[]{now(time)}), "the 70 kPa row keeps the pace");
    }
}
