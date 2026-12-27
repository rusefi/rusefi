package com.rusefi.ui.widgets.tune;

import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.RPM_BINS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * [tag:ve_removal_waits_for_since_write] A written cell keeps half of its data, rescaled by its change. Where the
 * readings do not answer the fuel, that kept share reads rich after an addition although the readings since still
 * read lean. In a warning row a removal from a cell that keeps data from before its last write is therefore due only
 * once the readings since that write read rich themselves; below the warning rows removals are due as before.
 * The runs are the arrival of the TRACEQ "flight" harness: the point moves from 2750 to 2000 rpm between 4 and 5 s
 * and holds the cell (2000 rpm, row {@code row}) from 5 s on, with the bike's MAP pulsation and modelled widebands,
 * the owner's default limits and a 0.3 s upload.
 */
class VeKeptDataRemovalTest {
    private static final int COL_FROM = 3;
    private static final int COL = 1;
    private static final double ARRIVAL = 5;

    /** The arrival's MAP pulsation: white, now and then 4.5 times larger, plus a slow wander. */
    private static final class MapNoise {
        final Random random;
        double slow;
        double last = Double.NaN;

        MapNoise(long seed) {
            random = new Random(seed * 104729 + 11);
        }

        double at(double time) {
            double dt = Double.isNaN(last) ? 1 : time - last;
            last = time;
            double al = Math.exp(-dt / 0.30);
            slow = al * slow + Math.sqrt(1 - al * al) * 0.012 * random.nextGaussian();
            double white = (random.nextDouble() < 0.18 ? 4.5 * 0.006 : 0.006) * random.nextGaussian();
            return white + slow;
        }
    }

    private static double rpm(double t) {
        if (t < 4) {
            return RPM_BINS[COL_FROM];
        } else if (t < ARRIVAL) {
            return RPM_BINS[COL_FROM] + (RPM_BINS[COL] - RPM_BINS[COL_FROM]) * (t - 4);
        }
        return RPM_BINS[COL];
    }

    /** 1 at the cell's breakpoints, falling to 0 at its neighbours'. */
    private static double tent(double rpm, double load, int row) {
        double a = Math.max(0, 1 - Math.abs(rpm - RPM_BINS[COL]) / (RPM_BINS[1] - RPM_BINS[0]));
        double dl = row > 0 ? LOAD_BINS_KPA[row] - LOAD_BINS_KPA[row - 1] : LOAD_BINS_KPA[1] - LOAD_BINS_KPA[0];
        double b = Math.max(0, 1 - Math.abs(load - LOAD_BINS_KPA[row]) / dl);
        return a * b;
    }

    /** One run of the arrival. */
    static final class Run {
        final VeLiveDyno dyno;
        /** Per cylinder: the writes of the aimed cell as {time after arrival, VE before, VE after}. */
        final List<List<double[]>> writes = Arrays.asList(new ArrayList<>(), new ArrayList<>());

        Run(VeLiveDyno dyno) {
            this.dyno = dyno;
        }

        /** The first write of the cylinder's aimed cell that takes fuel out at or after {@code from}; NaN for none. */
        double firstRemoval(int c, double from) {
            for (double[] w : writes.get(c)) {
                if (w[0] >= from - 1e-9 && w[2] < w[1]) {
                    return w[0];
                }
            }
            return Double.NaN;
        }

        String text(int c) {
            StringBuilder text = new StringBuilder();
            for (double[] w : writes.get(c)) {
                text.append(String.format(Locale.ROOT, " %.3f:%.2f->%.2f", w[0], w[1], w[2]));
            }
            return text.toString();
        }
    }

    /**
     * The arrival at the cell of {@code row}, {@code size} lean ({@code lean}) or rich, held {@code hold} s.
     * @param blind the widebands read as at Start whatever the writes do: a reading that does not answer the fuel
     */
    static Run arrive(double hz, int row, boolean lean, double size, long seed, boolean blind, double hold)
            throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> {
            double t = tent(rpm, load, row) * size;
            return lean ? 1 + t : 1 / (1 + t);
        }, 0.3);
        dyno.limit(VeLimits.DEFAULTS);
        dyno.pollHz = hz;
        dyno.modelWidebands();
        dyno.closedLoopDelay = 0;
        MapNoise map = new MapNoise(seed);
        VeLiveDyno.Scenario path = t -> {
            double load = LOAD_BINS_KPA[row];
            return new double[]{rpm(t), load * (1 + map.at(t)), 20 + load / 2, 0};
        };
        Run run = new Run(dyno);
        dyno.onWrite = w -> {
            if ((int) w[2] == row && (int) w[3] == COL) {
                run.writes.get((int) w[1]).add(new double[]{w[0] - ARRIVAL, w[4], w[5]});
            }
        };
        double cellRpm = RPM_BINS[COL];
        double cellLoad = LOAD_BINS_KPA[row];
        double[] ve0 = {dyno.ecuVe(dyno.ecu.ram, 0, cellRpm, cellLoad), dyno.ecuVe(dyno.ecu.ram, 1, cellRpm, cellLoad)};
        int hn = (int) Math.ceil(1.0 / VeLiveDyno.PLANT_STEP);
        double[][] veHist = new double[2][hn];
        for (int c = 0; c < 2; c++) {
            Arrays.fill(veHist[c], ve0[c]);
        }
        double[] kf = {1, 1};
        if (blind) {
            dyno.reversion = (c, time, rpm, load, reading) -> reading * kf[c];
        }
        dyno.run(path, 1);
        dyno.startLive();
        int hi = 0;
        while (dyno.time < ARRIVAL + hold - 1e-9) {
            dyno.run(path, VeLiveDyno.PLANT_STEP);
            if (blind) {
                // The reading follows the fuel the ECU really gave, so that it stays as far off as at Start.
                double transport = VeLiveDyno.TRANSPORT + VeLiveDyno.TRANSPORT_CYCLES * 120 / Math.max(rpm(dyno.time),
                    400);
                int back = (int) Math.round(transport / VeLiveDyno.PLANT_STEP);
                for (int c = 0; c < 2; c++) {
                    veHist[c][hi] = dyno.ecuVe(dyno.ecu.ram, c, cellRpm, cellLoad);
                    double seen = veHist[c][Math.floorMod(hi - back, hn)] / ve0[c];
                    kf[c] += (seen - kf[c]) * VeLiveDyno.PLANT_STEP / VeLiveDyno.SENSOR_LAG;
                }
                hi = (hi + 1) % hn;
            }
        }
        return run;
    }

    /** Runs whose 90 kPa cell, 5 % lean on readings that do not answer the fuel, got a removal before this rule. */
    private static final double[][] BLIND_RUNS = {{25, 893001}, {25, 893002}, {25, 893003}, {20, 893001},
        {20, 893002}, {20, 893003}};

    /**
     * A lean 90 kPa cell whose readings do not answer the fuel (they stay 5 % lean whatever is added), at 20 and 25
     * readings a second: after each addition the kept data read rich, the readings since still read lean, and no
     * removal goes out. Before this rule each of these six runs sent one (median 4 % in the harness's 384 runs).
     */
    @Test
    void aLeanWarningRowCellThatDoesNotAnswerTheFuelGetsNoRemoval() throws IniParsingException {
        StringBuilder text = new StringBuilder();
        int removals = 0;
        int additions = 0;
        for (double[] r : BLIND_RUNS) {
            Run run = arrive(r[0], VeReversionHighLoadTest.HIGH_ROW, true, 0.05, (long) r[1], true, 20);
            for (int c = 0; c < 2; c++) {
                for (double[] w : run.writes.get(c)) {
                    if (w[2] < w[1]) {
                        removals++;
                    } else if (w[2] > w[1]) {
                        additions++;
                    }
                }
                text.append(String.format(Locale.ROOT, "%n%.0f/s %d c%d:%s", r[0], (long) r[1], c, run.text(c)));
            }
        }
        System.out.println("fuel-blind 90 kPa: " + removals + " removals, " + additions + " additions" + text);
        assertTrue(additions > 0, text::toString);
        assertEquals(0, removals, text::toString);
    }

    /**
     * Truly rich 90 kPa cells (10 % rich at 25 readings a second) that got a wrong-way addition after their first
     * removal: each is still leaned once its readings since that addition read rich, and its next removal goes out
     * no more than {@link #RICH_LATER_SECONDS} later than before this rule (R4).
     * Before the rule: {seed, cylinder, the next removal after the addition, s after arrival}.
     */
    private static final double[][] RICH_RUNS = {{894004, 0, 10.818}, {894009, 0, 9.018}, {894021, 0, 11.426},
        {894039, 0, 8.218}};

    /** How much later a truly rich written warning-row cell may get its next removal than before the rule. */
    private static final double RICH_LATER_SECONDS = 0.5;

    /**
     * The runs of {@link #RICH_RUNS}. Seed 894012 is not among them: its cell's readings since that addition read 0 to
     * 1.6 % lean while its kept data read rich, so under this rule it gets no second removal at all and ends 2.17 %
     * rich (1.17 % before the rule). That cost of the rule is real; this test bounds only how much later a removal
     * comes where one comes.
     */
    @Test
    void aTrulyRichWrittenWarningRowCellIsStillLeaned() throws IniParsingException {
        StringBuilder text = new StringBuilder();
        double worst = Double.NEGATIVE_INFINITY;
        for (double[] r : RICH_RUNS) {
            Run run = arrive(25, VeReversionHighLoadTest.HIGH_ROW, false, 0.10, (long) r[0], false, 30);
            int c = (int) r[1];
            List<double[]> writes = run.writes.get(c);
            assertTrue(writes.size() >= 2 && writes.get(0)[2] < writes.get(0)[1] && writes.get(1)[2] > writes.get(1)[1],
                "a removal, then an addition:" + run.text(c));
            double next = run.firstRemoval(c, writes.get(1)[0] + 1e-6);
            double later = next - r[2];
            worst = Math.max(worst, Double.isNaN(later) ? Double.POSITIVE_INFINITY : later);
            text.append(String.format(Locale.ROOT, "%n%d c%d: next removal %.3f s (before %.3f s, %+.3f s):%s",
                (long) r[0], c, next, r[2], later, run.text(c)));
        }
        System.out.println("rich 90 kPa, worst " + worst + " s later:" + text);
        assertTrue(worst <= RICH_LATER_SECONDS, text::toString);
    }

    /**
     * A truly rich 90 kPa cell never written keeps no data of before a write: its first removal goes out as before
     * (25 readings a second, 10 % rich; time after arrival and VE before and after, as before the rule).
     */
    @Test
    void aCellNeverWrittenGetsItsFirstRemovalAsBefore() throws IniParsingException {
        double[][] before = {{894001, 2.100, 66.00, 60.10}, {894002, 1.590, 66.00, 60.30},
            {894003, 3.618, 66.00, 60.40}};
        for (double[] b : before) {
            Run run = arrive(25, VeReversionHighLoadTest.HIGH_ROW, false, 0.10, (long) b[0], false, 4);
            for (int c = 0; c < 2; c++) {
                List<double[]> writes = run.writes.get(c);
                String what = (long) b[0] + " c" + c + ":" + run.text(c);
                assertFalse(writes.isEmpty(), what);
                assertEquals(b[1], writes.get(0)[0], 0.0015, what);
                assertTrue(writes.get(0)[2] < writes.get(0)[1], what);
            }
            assertEquals(b[2], run.writes.get(0).get(0)[1], 1e-9);
            assertEquals(b[3], run.writes.get(0).get(0)[2], 1e-9);
        }
    }

    /** Readings of the cell whose engine needs {@code needed}; {@code still}: the point itself holds still. */
    static void feed(VeAutotune tune, int row, int col, double needed, int frames, boolean still,
                             double[] time) {
        for (int i = 0; i < frames; i++) {
            double ve = tune.ve.values[row][col];
            double lambda = needed / ve;
            double rpm = RPM_BINS[col] + (still ? 0 : i % 2 == 0 ? -60 : 60);
            java.util.Map<String, Double> point = VeAutotuneTestModel.frame(true, rpm, LOAD_BINS_KPA[row], lambda,
                lambda);
            point.put("currentVe", ve);
            tune.newestFrame(point);
            assertTrue(tune.learn(point, lambda, lambda, null, null, false, true, VeAutotune.NOMINAL_FRAME_SECONDS,
                time[0]), () -> "rejected: " + tune.reason);
            time[0] += VeAutotune.NOMINAL_FRAME_SECONDS;
        }
    }

    /**
     * A 90 kPa cell that read right gets 6 % more fuel; its readings since read 5 % lean (they do not answer the
     * fuel). The data it kept, rescaled by the change, ask for fuel out on their own weight while the point holds
     * still: the removal is not due, and the cell box, its status, the tooltip and the numbers say that the cell is
     * being checked, not "Wants -..." or "the next update takes out ...". Once the readings since read rich
     * themselves, the removal is due again.
     */
    @Test
    void theScreenOffersNoRemovalWhileTheReadingsSinceTheChangeDoNotReadRich() throws IniParsingException {
        int row = VeReversionHighLoadTest.HIGH_ROW;
        com.opensr5.ConfigurationImage working = VeAutotuneTestModel.image(true);
        com.opensr5.ini.IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune tune = new VeAutotune(ini, working, ini.getVeAnalyzeMaps().get(0));
        tune.setLimits(VeLimits.DEFAULTS);
        assertTrue(tune.guardedRows(VeLimits.DEFAULTS)[row], "90 kPa is a warning row");
        double[] time = {0};
        double right = tune.ve.values[row][COL];
        feed(tune, row, COL, right, 40, true, time);
        double added = Math.round(right * 1.06 * 10) / 10.0;
        tune.writeVe(working, row, COL, added);
        assertEquals(1, tune.reloadVe(working, time[0]).size());
        VeLiveSession session = new VeLiveSession(java.util.Collections.singletonList(tune), new boolean[]{true},
            working, VeLimits.DEFAULTS);
        VeTableCells cells = VeTestCells.of(session, VeLimits.DEFAULTS);
        double now = time[0];
        // One reading since: 2.5 samples at high load ([tag:ve_high_load_real_time]), under the minimum weight.
        for (int frames : new int[]{1}) {
            feed(tune, row, COL, added * 1.05, frames, true, time);
            now = time[0] - VeAutotune.NOMINAL_FRAME_SECONDS;
            VeCellProposal cell = session.proposal(0, row, COL);
            String state = String.format(Locale.ROOT, "+%d frames: %s need %.2f weight %.1f, since %.2f",
                frames, cell.status, cell.needPercent, cell.weight, tune.measuredSinceWritePercent(row, COL,
                    cell.trim));
            assertTrue(cell.newVe < cell.oldVe && cell.weight >= session.dueWeight(0, cell), "kept data take fuel out: "
                + state);
            assertTrue(tune.holdingStill(now, row, COL), state);
            assertTrue(tune.stats.keepsWrittenData(row, COL), state);
            assertFalse(tune.measuredSinceWritePercent(row, COL, cell.trim) < 0, state);
            assertFalse(session.due(0, row, COL, now), "not due: " + state);
            String box = VeCockpit.detail(cells.source(), 0, row, COL, VeTableCells.View.CHANGE);
            String status = VeCockpit.cellStatus(cells.source(), 0, row, COL).text;
            String sentence = cells.sentence(0, row, COL);
            String numbers = cells.numbers(0, row, COL);
            String shown = state + "; box '" + box + "', status '" + status + "', sentence '" + sentence
                + "', numbers '" + numbers + "'";
            System.out.println(shown);
            assertFalse(box.contains("Wants"), shown);
            assertTrue(box.equals(VeCockpit.CHECKING) || box.startsWith(VeCockpit.MEASURED), shown);
            assertFalse(status.startsWith("Changing"), shown);
            assertFalse(sentence.contains("takes out") || sentence.contains("next update"), shown);
            assertFalse(numbers.contains("next update"), shown);
            assertEquals(0, VeTableCells.fill(cells.source(), 0, row, COL, cells.source().proposal(0, row, COL)),
                1e-12, shown);
        }
        // The readings since the change read rich themselves: the removal is due again, and shown.
        feed(tune, row, COL, added * 0.95, 20, true, time);
        now = time[0] - VeAutotune.NOMINAL_FRAME_SECONDS;
        VeCellProposal cell = session.proposal(0, row, COL);
        assertTrue(tune.measuredSinceWritePercent(row, COL, cell.trim) < 0);
        assertTrue(cell.newVe < cell.oldVe, cell.status + " " + cell.needPercent);
        assertTrue(session.due(0, row, COL, now), "due once the readings since read rich");
        assertTrue(VeCockpit.detail(cells.source(), 0, row, COL, VeTableCells.View.CHANGE).startsWith("Wants -"));
    }

    /**
     * Below the warning rows (70 kPa) a written cell's second removal is due exactly as before the rule (25 readings
     * a second, 5 % rich): the aimed cell's writes of the front cylinder, time after arrival and VE after, as before.
     */
    @Test
    void belowTheWarningRowsASecondRemovalIsDueAsBefore() throws IniParsingException {
        int row = 2;
        Object[][] before = {{894007L, new double[][]{{2.100, 56.10}, {3.418, 54.90}}},
            {894010L, new double[][]{{2.916, 56.30}, {7.318, 55.20}}}};
        for (Object[] b : before) {
            Run run = arrive(25, row, false, 0.05, (Long) b[0], false, 30);
            VeAutotune front = run.dyno.tunes.get(0);
            assertFalse(front.guardedRows(VeLimits.DEFAULTS)[row], "70 kPa is below the warning rows");
            double[][] expected = (double[][]) b[1];
            List<double[]> writes = run.writes.get(0);
            String what = b[0] + " c0:" + run.text(0);
            assertEquals(expected.length, writes.size(), what);
            for (int i = 0; i < expected.length; i++) {
                assertEquals(expected[i][0], writes.get(i)[0], 0.0015, what);
                assertEquals(expected[i][1], writes.get(i)[2], 1e-9, what);
                assertTrue(writes.get(i)[2] < writes.get(i)[1], what);
            }
        }
    }

    /** The point of {@link #handEditedArrival}: at the cell, away from 2.5 s, back from 4 s, at the cell from 5 s. */
    private static double handEditRpm(double t) {
        double cell = RPM_BINS[COL];
        double away = RPM_BINS[COL_FROM];
        if (t < 2.5) {
            return cell;
        } else if (t < 3) {
            return cell + (away - cell) * (t - 2.5) / 0.5;
        } else if (t < 4) {
            return away;
        } else if (t < ARRIVAL) {
            return away + (cell - away) * (t - 4);
        }
        return cell;
    }

    /**
     * A 70 kPa cell 1 % lean on readings that do not answer the fuel: 2.5 s of data at the cell before Start, then the
     * engine moves away, a hand edit at 3 s makes the cell 6 % richer in both tables (its data are kept, rescaled),
     * Start at 4 s and the arrival at 5 s, held 20 s, 25 readings a second, the owner's default limits.
     */
    private static Run handEditedArrival(long seed) throws IniParsingException {
        int row = 2;
        VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> 1 + tent(rpm, load, row) * 0.01, 0.3);
        dyno.limit(VeLimits.DEFAULTS);
        dyno.pollHz = 25;
        dyno.modelWidebands();
        dyno.closedLoopDelay = 0;
        MapNoise map = new MapNoise(seed);
        VeLiveDyno.Scenario path = t -> {
            double load = LOAD_BINS_KPA[row];
            return new double[]{handEditRpm(t), load * (1 + map.at(t)), 20 + load / 2, 0};
        };
        Run run = new Run(dyno);
        dyno.onWrite = w -> {
            if ((int) w[2] == row && (int) w[3] == COL) {
                run.writes.get((int) w[1]).add(new double[]{w[0] - ARRIVAL, w[4], w[5]});
            }
        };
        double cellRpm = RPM_BINS[COL];
        double cellLoad = LOAD_BINS_KPA[row];
        double[] ve0 = {dyno.ecuVe(dyno.ecu.ram, 0, cellRpm, cellLoad), dyno.ecuVe(dyno.ecu.ram, 1, cellRpm, cellLoad)};
        int hn = (int) Math.ceil(1.0 / VeLiveDyno.PLANT_STEP);
        double[][] veHist = new double[2][hn];
        for (int c = 0; c < 2; c++) {
            Arrays.fill(veHist[c], ve0[c]);
        }
        double[] kf = {1, 1};
        dyno.reversion = (c, time, rpm, load, reading) -> reading * kf[c];
        int hi = 0;
        boolean edited = false;
        boolean reloaded = false;
        boolean started = false;
        while (dyno.time < ARRIVAL + 20 - 1e-9) {
            if (!edited && dyno.time >= 3) {
                edited = true;
                assertTrue(dyno.ecu.edit(image -> {
                    for (int c = 0; c < 2; c++) {
                        VeAutotune tune = dyno.tunes.get(c);
                        tune.writeVe(image, row, COL, Math.round(tune.ve.values[row][COL] * 1.06 * 10) / 10.0);
                    }
                }));
            }
            if (edited && !reloaded && dyno.time >= 3.5) {
                // The upload has arrived; the tables take the edit in and keep their data, rescaled.
                reloaded = true;
                for (int c = 0; c < 2; c++) {
                    assertEquals(1, dyno.tunes.get(c).reloadVe(dyno.ecu.ram, dyno.time).size());
                    assertTrue(dyno.tunes.get(c).stats.keepsWrittenData(row, COL));
                }
            }
            if (!started && dyno.time >= 4) {
                started = true;
                dyno.startLive();
            }
            dyno.run(path, VeLiveDyno.PLANT_STEP);
            // The reading follows the fuel the ECU really gave, so that it stays as far off as at the start.
            double transport = VeLiveDyno.TRANSPORT + VeLiveDyno.TRANSPORT_CYCLES * 120
                / Math.max(handEditRpm(dyno.time), 400);
            int back = (int) Math.round(transport / VeLiveDyno.PLANT_STEP);
            for (int c = 0; c < 2; c++) {
                veHist[c][hi] = dyno.ecuVe(dyno.ecu.ram, c, cellRpm, cellLoad);
                double seen = veHist[c][Math.floorMod(hi - back, hn)] / ve0[c];
                kf[c] += (seen - kf[c]) * VeLiveDyno.PLANT_STEP / VeLiveDyno.SENSOR_LAG;
            }
            hi = (hi + 1) % hn;
        }
        return run;
    }

    /**
     * Below the warning rows a removal does not wait for the readings since the cell's last write: in
     * {@link #handEditedArrival} the data the cell kept from before the hand edit read rich, the readings since never
     * do (they do not answer the fuel), and the removal goes out at Start, 2 ms after it, by the rule that the engine
     * moved on, in both tables of every seed. With the rule widened to every row it waits for readings since that
     * read rich, and in these runs goes out later or not at all. Per seed and table: the VE the removal writes, as
     * recorded.
     */
    @Test
    void belowTheWarningRowsAFuelBlindCellsRemovalGoesOutAsBefore() throws IniParsingException {
        double[][] before = {{896001, 58.80, 69.50}, {896002, 58.80, 68.80}, {896003, 58.40, 68.50},
            {896004, 58.60, 68.60}};
        for (double[] b : before) {
            Run run = handEditedArrival((long) b[0]);
            assertFalse(run.dyno.tunes.get(0).guardedRows(VeLimits.DEFAULTS)[2], "70 kPa is below the warning rows");
            for (int c = 0; c < 2; c++) {
                List<double[]> writes = run.writes.get(c);
                String what = (long) b[0] + " c" + c + ":" + run.text(c);
                assertEquals(2, writes.size(), "the hand edit, then the removal: " + what);
                assertEquals(-2, writes.get(0)[0], 0.0015, what);
                assertTrue(writes.get(0)[2] > writes.get(0)[1], what);
                assertEquals(4.002 - ARRIVAL, writes.get(1)[0], 0.0015, what);
                assertEquals(b[1 + c], writes.get(1)[2], 1e-9, what);
                assertTrue(writes.get(1)[2] < writes.get(1)[1], what);
            }
        }
    }
}
