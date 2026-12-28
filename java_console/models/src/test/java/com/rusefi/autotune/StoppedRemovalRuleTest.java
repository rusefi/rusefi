package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * [tag:ve_removal_waits_for_since_write] The rule outside live tuning: after Stop, in a pane that has data and no
 * session, and in Apply, a warning-row removal from a cell that keeps data from before its last write waits for the
 * cell's readings since that write to read rich, as it does while live tuning runs. The cell is the one of
 * {@link KeptDataRemovalTest#theScreenOffersNoRemovalWhileTheReadingsSinceTheChangeDoNotReadRich}: it read right,
 * got 6 % more fuel, and its readings since read 5 % lean (they do not answer the fuel), while the data it kept,
 * rescaled by the change, ask for fuel out. The owner's default limits.
 */
class StoppedRemovalRuleTest {
    private static final boolean METRIC = true;
    private static final int COL = 1;
    private static final double LEAN_SINCE = 1.05;

    /**
     * The cell of {@code row}: right readings, a 6 % richer write, then {@code since} readings 5 % lean. Returns the VE
     * written; {@code working} holds it.
     */
    private static double written(Autotune tune, ConfigurationImage working, int row, int since, double[] time) {
        return written(tune, working, row, since, LEAN_SINCE, time);
    }

    /** {@link #written(Autotune, ConfigurationImage, int, int, double[])} with readings since {@code lean} lean. */
    private static double written(Autotune tune, ConfigurationImage working, int row, int since, double lean,
                                  double[] time) {
        double right = tune.ve.values[row][COL];
        KeptDataRemovalTest.feed(tune, row, COL, right, 40, true, time);
        double added = Math.round(right * 1.06 * 10) / 10.0;
        tune.writeVe(working, row, COL, added);
        assertEquals(1, tune.reloadVe(working, time[0]).size());
        KeptDataRemovalTest.feed(tune, row, COL, added * lean, since, true, time);
        return added;
    }

    /** Per bank the ECU's trims for the plan: {@code trim} in the rear table's cell {@code row}/{@link #COL}. */
    private static double[][][] trims(Autotune rear, int row, double trim) {
        double[][][] trims = new double[2][rear.ve.y.length][rear.ve.x.length];
        trims[rear.trimBank - 1][row][COL] = trim;
        return trims;
    }

    /** The Apply plan after Stop with {@code trim} in the waiting cell: its proposal, the VE planned and the fuel. */
    private static final class Planned {
        final CellProposal cell;
        final double planned;
        final double fuelBefore;
        final String what;

        Planned(List<Autotune> tunes, ConfigurationImage working, int row, double added, double trim,
                boolean fold) {
            Autotune tune = tunes.get(0);
            ApplyPlan plan = new ApplyPlan(working, tunes, trims(tune, row, trim), new boolean[]{true, true},
                tune.limits(), fold, ApplyPlan.FIRMWARE_REMOVE_LIMIT);
            ApplyPlan.Table table = plan.tables.get(0);
            cell = table.cells[row][COL];
            planned = table.newValues[row][COL];
            fuelBefore = added * (1 + trim);
            what = String.format(Locale.ROOT, "trim %+.0f %%%s: %s new %.3f, trim-only %.3f, planned %.3f, fuel %.3f "
                + "-> %.3f (%+.2f %%), since %.2f, learned %d, refusal %s", trim * 100, fold ? " folded" : "",
                cell.status, cell.newVe, cell.trimOnlyVe, planned, fuelBefore, planned,
                (planned / fuelBefore - 1) * 100, tune.measuredSinceWritePercent(row, COL, trim), table.learned,
                plan.refusal);
        }
    }


    private static List<Autotune> tables(IniFileModel ini, ConfigurationImage working) {
        List<Autotune> tables = new java.util.ArrayList<>();
        for (int bank = 0; bank < 2; bank++) {
            Autotune table = new Autotune(ini, working, ini.getVeAnalyzeMaps().get(bank));
            table.setLimits(Limits.DEFAULTS);
            tables.add(table);
        }
        return tables;
    }

    @Test
    void previewAndApplyAgreeOnWaitingRemovals() throws IniParsingException {
        for (int row : new int[]{2, 3}) {
            ConfigurationImage working = AutotuneTestModel.image(METRIC);
            List<Autotune> tunes = tables(AutotuneTestModel.ini(), working);
            Autotune tune = tunes.get(0);
            double added = written(tune, working, row, 1, new double[]{100});
            ApplyPlan plan = new ApplyPlan(working, tunes, null, new boolean[]{true, true}, tune.limits());
            AutotuneSession.Table snapshot = new AutotuneSession.Table(tune, Collections.emptyMap(), Double.NaN, null, 0);
            assertEquals(row == 2, plan.learnsAnything());
            assertEquals(plan.learnsAnything(), tune.ready());
            assertEquals(row == 3, snapshot.cell(row, COL).checking);
            assertEquals(row == 2, plan.tables.get(0).newValues[row][COL] < added);
            assertEquals(plan.tables.get(0).newValues[row][COL], snapshot.cell(row, COL).proposal.newVe, 1e-9);
        }
    }

    /**
     * REV11H rule-1: the cell's readings since its write (eight, 5 % lean, at trim 0), then a +8 % trim learned after
     * them. Against today's trim the readings read rich; the plan must still hold the removal, as live tuning does,
     * and the cell keeps its fuel through the trim reset.
     */
    @Test
    void aTrimLearnedAfterTheReadingsSinceDoesNotReleaseTheRemoval() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        int row = ReversionHighLoadTest.HIGH_ROW;
        ConfigurationImage working = AutotuneTestModel.image(METRIC);
        List<Autotune> tunes = tables(ini, working);
        Autotune tune = tunes.get(0);
        double added = written(tune, working, row, 8, new double[]{100});
        Planned p = new Planned(tunes, working, row, added, 0.08, false);
        assertTrue(tune.measuredSinceWritePercent(row, COL, 0) > 0, "the readings since read lean: " + p.what);
        assertFalse(p.cell.learned(), p.what);
        assertEquals(p.cell.trimOnlyVe, p.planned, 1e-9, p.what);
        assertEquals(1, p.planned / p.fuelBefore, 0.001, "the cell keeps its fuel: " + p.what);
    }


    /**
     * REV11H rule-2: the plan on the waiting cell (one reading since, too few to judge) with a trim. At +8 % the
     * proposal lies between the VE and the fuel the cell gets now: a removal, held, the fuel kept. At -8 %, and folded
     * at -12 %, it lies above today's fuel: an addition to a lean high-load cell, written.
     */
    @Test
    void theRemovalIsJudgedAgainstTheFuelTheCellGetsNow() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        int row = ReversionHighLoadTest.HIGH_ROW;
        ConfigurationImage working = AutotuneTestModel.image(METRIC);
        List<Autotune> tunes = tables(ini, working);
        Autotune tune = tunes.get(0);
        double added = written(tune, working, row, 1, new double[]{100});

        Planned richer = new Planned(tunes, working, row, added, 0.08, false);
        assertTrue(richer.cell.oldVe < richer.cell.trimOnlyVe, richer.what);
        assertFalse(richer.cell.learned(), richer.what);
        assertEquals(richer.cell.trimOnlyVe, richer.planned, 1e-9, richer.what);
        assertEquals(1, richer.planned / richer.fuelBefore, 0.001, "the cell keeps its fuel: " + richer.what);

        for (Object[] c : new Object[][]{{-0.08, false}, {-0.12, true}}) {
            Planned leaner = new Planned(tunes, working, row, added, (Double) c[0], (Boolean) c[1]);
            assertTrue(leaner.cell.learned(), leaner.what);
            assertTrue(leaner.planned < leaner.cell.oldVe, "below the VE: " + leaner.what);
            assertTrue(leaner.planned > leaner.cell.trimOnlyVe * 1.01, "an addition: " + leaner.what);
            assertTrue(leaner.planned > leaner.fuelBefore * 1.01, "more fuel: " + leaner.what);
        }
    }

    /**
     * Arrival runs of {@link KeptDataRemovalTest} at 25 readings a second, readings that answer the fuel: per row
     * (70 and 90 kPa), 10 % rich and 5 % lean, three seeds, stopped after each of these seconds of the hold.
     */
    private static final int[] ROWS = {2, 3};
    private static final double[][] SIZES = {{0, 0.10}, {1, 0.05}};
    private static final long[] SEEDS = {894001, 894004, 893001};
    private static final double[] HOLDS = {1, 2, 3, 5, 8, 12, 20};

    /**
     * The Apply plans after Stop of these sessions, in which no cell's removal waits for its readings since a write,
     * recorded on the tree before the rule held outside live tuning: every cell's status, offer and planned VE. At
     * 90 kPa a reading of these 25-a-second runs that covers more than 0.04 s counts the time it covers
     * ([tag:ve_high_load_real_time]): the 5 % lean run of seed 893001 stopped after 8 s plans no cell.
     */
    static final int PLAN_DIGEST = -1627977395;

    /** A guard: where no cell waits, the Apply plan after Stop is what it was before the rule held in Apply. */
    @Test
    void whereNoCellWaitsTheApplyPlanAfterStopIsUnchanged() throws IniParsingException {
        StringBuilder text = new StringBuilder();
        int[] digest = {17};
        int learned = 0;
        for (int row : ROWS) {
            for (double[] size : SIZES) {
                for (long seed : SEEDS) {
                    for (double hold : HOLDS) {
                        learned += plan(row, size[0] > 0, size[1], seed, hold, digest, text);
                    }
                }
            }
        }
        System.out.println("plan digest " + digest[0] + ", learned " + learned + text);
        assertTrue(learned > 0, text::toString);
        assertEquals(PLAN_DIGEST, digest[0], text::toString);
    }

    /**
     * One arrival, stopped after {@code hold} s of it, and the Apply plan then, folded into {@code digest}; no cell of it
     * waits. Returns the cells the plan changes.
     */
    private static int plan(int row, boolean lean, double size, long seed, double hold, int[] digest,
                            StringBuilder text) throws IniParsingException {
        KeptDataRemovalTest.Run run = KeptDataRemovalTest.arrive(25, row, lean, size, seed, false, hold);
        LiveDyno dyno = run.dyno;
        dyno.writer.stop("Stop.");
        ApplyPlan plan = new ApplyPlan(dyno.ecu.working, dyno.tunes, null, new boolean[]{true, true},
            dyno.limits);
        int waiting = 0;
        int written = 0;
        int learned = 0;
        for (int t = 0; t < plan.tables.size(); t++) {
            Autotune tune = dyno.tunes.get(t);
            ApplyPlan.Table table = plan.tables.get(t);
            for (int y = 0; y < table.cells.length; y++) {
                for (int x = 0; x < table.cells[y].length; x++) {
                    CellProposal cell = table.cells[y][x];
                    written += tune.stats.keepsWrittenData(y, x) ? 1 : 0;
                    // The rule, as live tuning has it, on the plan's proposal of the cell.
                    if (cell.learned() && cell.newVe < cell.trimOnlyVe && tune.guardedRows(dyno.limits)[y]
                            && tune.stats.keepsWrittenData(y, x)
                            && !(tune.measuredSinceWritePercent(y, x, cell.trim) < 0)) {
                        waiting++;
                    }
                    digest[0] = 31 * digest[0] + cell.status.ordinal();
                    digest[0] = 31 * digest[0] + Double.hashCode(cell.newVe);
                    digest[0] = 31 * digest[0] + Double.hashCode(table.newValues[y][x]);
                }
            }
            digest[0] = 31 * digest[0] + table.learned;
            learned += table.learned;
        }
        text.append(String.format(Locale.ROOT, "%n%d kPa %s %.0f %% %d, %.0f s: written cells %d, waiting %d, "
            + "learned %d/%d", (int) AutotuneTestModel.LOAD_BINS_KPA[row], lean ? "lean" : "rich", size * 100, seed,
            hold, written, waiting, plan.tables.get(0).learned, plan.tables.get(1).learned));
        assertEquals(0, waiting, text::toString);
        return learned;
    }
}
