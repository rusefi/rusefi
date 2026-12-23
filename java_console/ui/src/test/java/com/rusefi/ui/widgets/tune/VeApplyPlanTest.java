package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.RPM_BINS;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.feed;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.*;

/** What Apply writes: trims moved into the VE, data changes relative to today's fuel, limits, locks, warnings. */
class VeApplyPlanTest {
    private static final VeLimits LIMITS = VeOldLimits.LIMITS;
    private static final boolean METRIC = true;
    private static final boolean IMPERIAL = false;
    private static final boolean[] BOTH = {true, true};

    private static List<VeAutotune> tunes(IniFileModel ini, ConfigurationImage image) {
        List<VeAutotune> tunes = new ArrayList<>();
        tunes.add(VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0))));
        tunes.add(VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(1))));
        return tunes;
    }

    /** A steady frame at a cell centre whose correction, with the trim the ECU added, is f. */
    private static Map<String, Double> cell(boolean metric, int row, int col, double rearF, double rearTrim,
                                            double frontF, double frontTrim) {
        Map<String, Double> frame = frame(metric, RPM_BINS[col], LOAD_BINS_KPA[row], rearF / (1 + rearTrim),
            frontF / (1 + frontTrim));
        frame.put("ltftCorrecting", 1.0);
        frame.put("ltftCorrection1", rearTrim * 100);
        frame.put("ltftCorrection2", frontTrim * 100);
        frame.put("currentVe", Double.NaN);
        frame.put("ve2value", Double.NaN);
        return frame;
    }

    @Test
    void trimsMoveIntoEveryCellOfBothTables() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
        List<VeAutotune> tunes = tunes(ini, image);
        double[][][] trims = {trims(0.08), trims(-0.04)};
        VeApplyPlan plan = new VeApplyPlan(image, tunes, trims, BOTH, LIMITS);
        assertNull(plan.refusal);
        assertTrue(plan.movesTrims);
        assertFalse(plan.learnsAnything());
        for (double[] row : plan.tables.get(0).newValues) {
            for (double value : row) {
                assertEquals(54.0, value, 1e-9);
            }
        }
        for (double[] row : plan.tables.get(1).newValues) {
            for (double value : row) {
                assertEquals(57.6, value, 1e-9);
            }
        }
        assertEquals(20, plan.tables.get(0).trimMoved);
        ConfigurationImage written = image.clone();
        plan.write(written);
        assertTrue(plan.holdsNew(written));
        assertFalse(plan.holdsNew(image));
        assertEquals(54.0, tunes(ini, written).get(0).ve.values[2][3], 1e-9);
        VeTrimMove.Plan move = plan.movePlan(trims);
        assertEquals(VeTrimMove.Ve.TARGET, move.classify(written, written));
        move.write(written, move.old);
        assertArrayEquals(image.getContent(), written.getContent());
    }

    @Test
    void dataChangesAreRelativeToTodaysFuel() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
        List<VeAutotune> tunes = tunes(ini, image);
        // The trim already added the 8 % the VE lacked: nothing more to learn, the trim moves into the VE.
        feed(tunes.get(0), cell(METRIC, 1, 1, 1.08, 0.08, 1, 0), VeAutotuneTestModel.FULL_FRAMES);
        // 3 % more is needed on top of the trim.
        feed(tunes.get(0), cell(METRIC, 1, 2, 1.08 * 1.03, 0.08, 1, 0), VeAutotuneTestModel.FULL_FRAMES);
        // 20 % on top: limited to 5 % more than today.
        feed(tunes.get(0), cell(METRIC, 0, 3, 1.08 * 1.2, 0.08, 1, 0), VeAutotuneTestModel.FULL_FRAMES);
        VeApplyPlan plan = new VeApplyPlan(image, tunes, new double[][][]{trims(0.08), trims(0)}, BOTH, LIMITS);
        VeApplyPlan.Table rear = plan.tables.get(0);
        assertEquals(VeCellProposal.Status.WITHIN_DEADBAND, rear.cells[1][1].status);
        assertEquals(54.0, rear.newValues[1][1], 1e-9);
        assertEquals(VeCellProposal.Status.UPDATED, rear.cells[1][2].status);
        assertEquals(55.6, rear.newValues[1][2], 1e-9);
        assertEquals(3, rear.cells[1][2].wantedPercent, 1e-9);
        assertEquals(VeCellProposal.Status.LIMITED, rear.cells[0][3].status);
        assertEquals(56.7, rear.newValues[0][3], 1e-9);
        assertEquals(5, rear.cells[0][3].offeredPercent, 1e-9);
        assertEquals(2, rear.learned);
        assertEquals(1, rear.limited);
        assertEquals(2.963, rear.minPercent, 1e-3);
        assertEquals(5, rear.maxPercent, 1e-9);
        assertEquals("Rear VE Table: 2 cells change, from +3.0 % to +5.0 %, 1 limited (need another ride)",
            VeApplyWindow.tableLine(rear));
    }

    @Test
    void withoutTrimCorrectionNothingMoves() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
        List<VeAutotune> tunes = tunes(ini, image);
        feed(tunes.get(0), frame(METRIC, 2000, 50, 1.03, 1.0), VeAutotuneTestModel.FULL_FRAMES);
        VeApplyPlan plan = new VeApplyPlan(image, tunes, null, BOTH, LIMITS);
        assertFalse(plan.movesTrims);
        assertEquals(51.5, plan.tables.get(0).newValues[1][1], 1e-9);
        assertEquals(50.0, plan.tables.get(0).newValues[1][2], 1e-9);
        assertEquals(1, plan.learnedCells());
        assertNull(VeApplyWindow.content(plan).trims);
    }

    @Test
    void highLoadRowsLeanByAtMostTwoPercentInAnyUnit() throws IniParsingException {
        for (boolean metric : new boolean[]{METRIC, IMPERIAL}) {
            IniFileModel ini = VeAutotuneTestModel.ini();
            ConfigurationImage image = VeAutotuneTestModel.image(metric);
            List<VeAutotune> tunes = tunes(ini, image);
            VeAutotune rear = tunes.get(0);
            // 90 kPa (13.1 psi) is high load, 70 kPa (10.2 psi) is not.
            assertArrayEquals(new boolean[]{false, false, false, true}, rear.highLoad, metric ? "metric" : "imperial");
            assertArrayEquals(new boolean[]{false, false, false, true}, tunes.get(1).highLoad);
            feed(rear, frame(metric, 2000, 90, 0.8, 1.0), VeAutotuneTestModel.FULL_FRAMES);
            feed(rear, frame(metric, 2000, 70, 0.8, 1.0), VeAutotuneTestModel.FULL_FRAMES);
            feed(rear, frame(metric, 3000, 90, 1.2, 1.0), VeAutotuneTestModel.FULL_FRAMES);
            assertEquals(49.0, rear.proposal(3, 1).newVe, 1e-9);
            assertEquals(47.5, rear.proposal(2, 1).newVe, 1e-9);
            // Richer steps at high load have their own limit, 15 % by default: a lean cylinder gets its fuel fast.
            assertEquals(57.5, rear.proposal(3, 2).newVe, 1e-9);
            VeApplyPlan plan = new VeApplyPlan(image, tunes, null, BOTH, LIMITS);
            assertEquals(2, plan.highLoadCells());
            assertTrue(VeApplyWindow.content(plan).warnings.contains(
                "2 cells change at high load (from " + (metric ? "90 kPa" : "13.05 psi") + "). Each change there is at "
                + "most +15 % / -2 %."), VeApplyWindow.content(plan).warnings.toString());
        }
    }

    @Test
    void loadThatIsNotMapUsesTheTopThirdOfTheAxis() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
        // veOverrideMode = TPS: the load bins 30..90 are throttle, the top third starts at 70.
        image.getContent()[138] = 2;
        assertFalse(VeAutotune.mapBasedLoad(ini, image));
        assertArrayEquals(new boolean[]{false, false, true, true}, tunes(ini, image).get(0).highLoad);
        assertTrue(VeAutotune.mapBasedLoad(ini, VeAutotuneTestModel.image(METRIC)));
    }

    @Test
    void lockedAndUnchosenCellsKeepTodaysFuel() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
        List<VeAutotune> tunes = tunes(ini, image);
        feed(tunes.get(0), cell(METRIC, 1, 1, 1.1, 0.02, 1.1, 0.02), VeAutotuneTestModel.FULL_FRAMES);
        feed(tunes.get(1), cell(METRIC, 1, 1, 1.1, 0.02, 1.1, 0.02), VeAutotuneTestModel.FULL_FRAMES);
        feed(tunes.get(0), cell(METRIC, 2, 1, 1.1, 0.02, 1.1, 0.02), VeAutotuneTestModel.FULL_FRAMES);
        tunes.get(0).setLocked(1, 1, true);
        double[][][] trims = {trims(0.02), trims(0.02)};
        VeApplyPlan plan = new VeApplyPlan(image, tunes, trims, new boolean[]{true, false}, LIMITS);
        VeApplyPlan.Table rear = plan.tables.get(0);
        VeApplyPlan.Table front = plan.tables.get(1);
        assertEquals(VeCellProposal.Status.LOCKED, rear.cells[1][1].status);
        assertEquals(51.0, rear.newValues[1][1], 1e-9);
        assertEquals(53.5, rear.newValues[2][1], 1e-9);
        // The front table is not chosen: its data is not used, but its trims still move.
        assertEquals(VeCellProposal.Status.LIMITED, front.cells[1][1].status);
        assertEquals(61.2, front.newValues[1][1], 1e-9);
        assertEquals(1, plan.learnedCells());
        assertEquals("Front VE Table: not changed by this ride", VeApplyWindow.tableLine(front));
    }

    @Test
    void trimsOfABankWithoutATableRefuse() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
        // Both cylinders on bank 1: bank 2's trims have no table.
        image.getContent()[142] = 0;
        List<VeAutotune> tunes = tunes(ini, image);
        assertEquals(1, tunes.get(1).trimBank);
        VeApplyPlan plan = new VeApplyPlan(image, tunes, new double[][][]{trims(0.0), trims(0.03)}, BOTH, LIMITS);
        assertEquals("Bank 2 has learned trims but no VE table of its own, so they cannot be moved into the VE. "
            + "Turn off Apply Correction under Long term fuel trim in Tuning to apply.", plan.refusal);
        assertNull(new VeApplyPlan(image, tunes, new double[][][]{trims(0.03), trims(0.0)}, BOTH, LIMITS).refusal);
    }

    @Test
    void frontRearRatioIsAWarning() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
        List<VeAutotune> tunes = tunes(ini, image);
        double[][] front = trims(0);
        front[2][3] = 0.10;
        front[1][3] = 0.05;
        feed(tunes.get(0), cell(METRIC, 2, 3, 0.95, 0, 1.1, 0.10), VeAutotuneTestModel.FULL_FRAMES);
        VeApplyPlan plan = new VeApplyPlan(image, tunes, new double[][][]{trims(0), front}, BOTH, LIMITS);
        assertNull(plan.refusal);
        // 66 front over 47.5 rear; 63 over 50 is within 30 %.
        assertEquals(1, plan.ratioCells);
        assertEquals(2, plan.ratioRow);
        assertEquals(3, plan.ratioCol);
        assertEquals(66 / 47.5, plan.worstRatio, 1e-9);
        assertTrue(VeApplyWindow.content(plan).warnings.contains("Front VE Table and Rear VE Table differ by more than "
            + "30 % in 1 cell, most at 4000 RPM, load 70 kPa (Front VE Table is 1.39 times Rear VE Table). Check them "
            + "before riding hard."), VeApplyWindow.content(plan).warnings.toString());
    }

    @Test
    void aTrimPastTheMaximumIsCounted() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
        ByteBuffer.wrap(image.getContent()).order(ByteOrder.LITTLE_ENDIAN).putShort(18, (short) 9900);
        List<VeAutotune> tunes = tunes(ini, image);
        VeApplyPlan plan = new VeApplyPlan(image, tunes, new double[][][]{trims(0.05), trims(0)}, BOTH, LIMITS);
        assertTrue(plan.tables.get(0).cells[0][0].trimBounded);
        assertEquals(999.0, plan.tables.get(0).newValues[0][0], 1e-9);
        assertEquals(1, plan.trimBoundedCells());
        assertTrue(VeApplyWindow.content(plan).warnings.contains("1 cell cannot take their whole trim within the "
            + "table's minimum and maximum, so their fuel changes."));
    }

    @Test
    void roundingKeepsEveryStepWithinItsLimit() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
        ByteBuffer.wrap(image.getContent()).order(ByteOrder.LITTLE_ENDIAN).putShort(18 + (5 + 1) * 2, (short) 511);
        List<VeAutotune> tunes = tunes(ini, image);
        // Today 51.1 x 1.013 = 51.7643; +5 % is 54.3525, which rounds to 54.4, past the limit, so 54.3.
        feed(tunes.get(0), cell(METRIC, 1, 1, 1.013 * 1.2, 0.013, 1, 0), VeAutotuneTestModel.FULL_FRAMES);
        VeApplyPlan plan = new VeApplyPlan(image, tunes, new double[][][]{trims(0.013), trims(0)}, BOTH, LIMITS);
        assertEquals(54.3, plan.tables.get(0).newValues[1][1], 1e-9);
        assertEquals(51.8, plan.tables.get(0).cells[1][1].trimOnlyVe, 1e-9);
    }

    /**
     * No cell's delivered fuel, VE x (1 + trim) before against the new VE after, changes by more than its limit,
     * apart from rounding to the 0.1 grid and cells the INI bounds hold: random tables, trims, data, locks, choices
     * and limits. A learned change keeps to its limit exactly, also after rounding, and 0 means no leaner change.
     */
    @Test
    void applyNeverChangesACellsFuelByMoreThanItsLimit() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        int learned = 0;
        int limited = 0;
        for (int seed = 0; seed < 300; seed++) {
            Random random = new Random(seed);
            boolean metric = random.nextBoolean();
            ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(metric));
            ByteBuffer buffer = ByteBuffer.wrap(image.getContent()).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < 40; i++) {
                buffer.putShort(18 + i * 2, (short) (50 + random.nextInt(1500)));
            }
            double[][][] trims = new double[2][LOAD_BINS_KPA.length][RPM_BINS.length];
            for (double[][] bank : trims) {
                for (double[] row : bank) {
                    for (int col = 0; col < row.length; col++) {
                        row[col] = random.nextInt(4) == 0 ? 0 : (random.nextDouble() - 0.5) * 0.5;
                    }
                }
            }
            List<VeAutotune> tunes = tunes(ini, image);
            for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                for (int col = 0; col < RPM_BINS.length; col++) {
                    Map<String, Double> frame = cell(metric, row, col, 0.8 + random.nextDouble() * 0.5, trims[0][row][col],
                        0.8 + random.nextDouble() * 0.5, trims[1][row][col]);
                    if (random.nextBoolean()) {
                        frame.put("ltftCorrecting", 0.0);
                    }
                    int count = random.nextInt(40);
                    for (int i = 0; i < count; i++) {
                        tunes.get(0).sample(frame, true);
                        tunes.get(1).sample(frame, true);
                    }
                    tunes.get(random.nextInt(2)).setLocked(row, col, random.nextInt(8) == 0);
                }
            }
            boolean[] selected = {random.nextBoolean(), random.nextBoolean()};
            VeLimits limits = seed % 3 == 0 ? LIMITS : VeLimitsTest.random(random);
            VeApplyPlan plan = new VeApplyPlan(image, tunes, trims, selected, limits);
            assertNull(plan.refusal);
            learned += plan.learnedCells();
            limited += plan.tables.get(0).limited + plan.tables.get(1).limited;
            ConfigurationImage written = image.clone();
            plan.write(written);
            List<VeAutotune> after = tunes(ini, written);
            for (int t = 0; t < 2; t++) {
                VeAutotune tune = tunes.get(t);
                for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                    for (int col = 0; col < RPM_BINS.length; col++) {
                        double before = tune.ve.values[row][col] * (1 + trims[t][row][col]);
                        double now = after.get(t).ve.values[row][col];
                        VeCellProposal cell = plan.tables.get(t).cells[row][col];
                        String where = "seed " + seed + " table " + t + " cell " + row + "," + col + " " + cell.status;
                        assertEquals(plan.tables.get(t).newValues[row][col], now, 1e-9, where);
                        if (cell.trimBounded || now <= 0 || now >= 999) {
                            continue;
                        }
                        double rounding = 0.05 + 1e-9;
                        boolean learns = selected[t] && cell.learned();
                        boolean high = tune.highLoadRows(limits)[row];
                        if (VeApplyPlan.isLeftOut(trims[t][row][col], high, VeApplyPlan.FIRMWARE_REMOVE_LIMIT)
                                && now == tune.ve.values[row][col]) {
                            // [tag:ve_trim_left_out] The trim is cleared, not folded: the cell keeps its VE and only
                            // gains fuel.
                            assertTrue(now >= before - 1e-9, where);
                            continue;
                        }
                        double up = learns ? limits.maxStepUp(high) : 0;
                        double down = learns ? limits.maxStepDown(high) : 0;
                        assertTrue(now <= before * (1 + up) + rounding && now >= before * (1 - down) - rounding,
                            where + ": " + before + " -> " + now);
                        if (learns) {
                            assertTrue(now <= before * (1 + up) + 1e-9 && now >= before * (1 - down) - 1e-9,
                                where + ": " + before + " -> " + now);
                        }
                    }
                }
            }
            assertTrue(plan.holdsNew(written));
        }
        // The random data reaches the limits often enough to test them.
        assertTrue(learned > 1000, "learned " + learned);
        assertTrue(limited > 300, "limited " + limited);
    }

    /** Per table the VE of these bytes, as {@link #tunes} reads it. */
    private static double[][][] veOf(IniFileModel ini, ConfigurationImage image, VeApplyPlan plan, byte[][] bytes) {
        ConfigurationImage copy = image.clone();
        for (int t = 0; t < bytes.length; t++) {
            System.arraycopy(bytes[t], 0, copy.getContent(), plan.tables.get(t).tune.ve.field.getOffset(),
                bytes[t].length);
        }
        List<VeAutotune> read = tunes(ini, copy);
        double[][][] values = new double[2][LOAD_BINS_KPA.length][RPM_BINS.length];
        for (int t = 0; t < 2; t++) {
            for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                for (int col = 0; col < RPM_BINS.length; col++) {
                    values[t][row][col] = read.get(t).ve.values[row][col];
                }
            }
        }
        return values;
    }

    /** The trims of the left-out tests: 90 kPa (high load) -12 % rear, -10 % front at one cell, +12 % rear at another. */
    private static double[][][] highLoadTrims() {
        double[][][] trims = {trims(-0.03), trims(-0.03)};
        int high = LOAD_BINS_KPA.length - 1;
        Arrays.fill(trims[0][high], -0.12);
        trims[1][high][2] = -0.10;
        trims[0][high][4] = 0.12;
        // At 70 kPa, below high load, a large negative trim is folded like any other.
        trims[1][2][2] = -0.15;
        return trims;
    }

    /**
     * [tag:ve_trim_left_out] By default a large negative trim at high load is not folded: the cell keeps its VE and
     * runs richer once the trims are cleared; a positive one is always folded, and so is a large negative one below
     * high load. The tick folds them all.
     */
    @Test
    void largeNegativeHighLoadTrimsAreLeftOutUnlessFolded() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
        List<VeAutotune> tunes = tunes(ini, image);
        double[][][] trims = highLoadTrims();
        int high = LOAD_BINS_KPA.length - 1;
        assertTrue(tunes.get(0).highLoadRows(LIMITS)[high]);
        assertFalse(tunes.get(0).highLoadRows(LIMITS)[2]);
        boolean[] none = {false, false};
        VeApplyPlan plan = new VeApplyPlan(image, tunes, trims, none, LIMITS, false, VeApplyPlan.FIRMWARE_REMOVE_LIMIT);
        double[][][] after = veOf(ini, image, plan, plan.newBytes());
        // Rear high row: four cells keep 50; the +12 % cell is folded.
        for (int col = 0; col < 4; col++) {
            assertEquals(50.0, after[0][high][col], 1e-9, "col " + col);
        }
        assertEquals(56.0, after[0][high][4], 1e-9);
        assertEquals(60.0, after[1][high][2], 1e-9, "-10 % is large");
        assertEquals(58.2, after[1][high][1], 1e-9, "-3 % is folded");
        assertEquals(51.0, after[1][2][2], 1e-9, "below high load it is folded");
        assertEquals(5, plan.leftOutCells());
        assertEquals((1 / 0.88 - 1) * 100, plan.leftOutGainPercent(), 1e-9);
        String text = VeApplyWindow.leftOut(plan, plan);
        assertTrue(text.startsWith("5 cells at high load have a negative trim of 10 % or more, or at the ECU's "
            + "limit: 90 kPa, 1000-4000 rpm; largest -12 % in the rear table at 1000 rpm / 90 kPa (that cell gets "
            + "13.6 % more fuel)."),
            text);
        assertTrue(text.contains("they get up to 13.6 % more fuel"), text);

        VeApplyPlan folded = new VeApplyPlan(image, tunes, trims, none, LIMITS, true, VeApplyPlan.FIRMWARE_REMOVE_LIMIT);
        double[][][] all = veOf(ini, image, folded, folded.newBytes());
        assertEquals(44.0, all[0][high][0], 1e-9);
        assertEquals(54.0, all[1][high][2], 1e-9);
        assertEquals(0, folded.leftOutCells());
        assertTrue(VeApplyWindow.leftOut(folded, plan).endsWith("Ticked: these trims, up to -12 %, are moved into the "
            + "VE too, so their fuel stays as it is."));
        assertNull(VeApplyWindow.leftOut(folded, folded), "nothing left out: nothing to say");

        // At the ECU's limit: with 8 % the most it may take out, -8 % counts as large.
        double[][][] limited = {trims(0), trims(0)};
        limited[0][high][0] = -0.08;
        VeApplyPlan atLimit = new VeApplyPlan(image, tunes, limited, none, LIMITS, false, 0.08);
        assertEquals(1, atLimit.leftOutCells());
        assertEquals(0, new VeApplyPlan(image, tunes, limited, none, LIMITS, false, 0.25).leftOutCells());
    }

    /**
     * [tag:ve_trim_left_out] A left-out cell with ride data that asks for less fuel is set back to its old VE: the
     * review counts what it really gets (old VE with its trim cleared, +17.6 % for -15 %), not the folded change, and
     * leaves it out of the applied cells and their range.
     */
    @Test
    void aLeftOutCellWithDataShowsTheFuelItReallyGets() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
        List<VeAutotune> tunes = tunes(ini, image);
        int high = LOAD_BINS_KPA.length - 1;
        double[][][] trims = {trims(0), trims(0)};
        trims[0][high][1] = -0.15;
        feed(tunes.get(0), cell(METRIC, high, 1, 0.95, -0.15, 1.0, 0), VeAutotuneTestModel.FULL_FRAMES);
        VeApplyPlan plan = new VeApplyPlan(image, tunes, trims, new boolean[]{true, false}, LIMITS, false,
            VeApplyPlan.FIRMWARE_REMOVE_LIMIT);
        assertEquals(1, plan.leftOutCells());
        assertEquals(50.0, plan.tables.get(0).newValues[high][1], 1e-9, "set back to its old VE");
        assertEquals((1 / 0.85 - 1) * 100, plan.leftOutGainPercent(), 1e-9);
        assertEquals(0, plan.tables.get(0).learned, "its data is not applied");
        assertEquals(0, plan.tables.get(0).maxPercent, 1e-9);
        assertEquals(0, plan.tables.get(0).minPercent, 1e-9);
    }

    /**
     * The move never gives a cell less fuel than before it, at every stop of {@link VeTrimMove} ([tag:ve_trim_move]):
     * the old VE with the trims, the in-between VE with and without them, the new VE without them; folded or not.
     */
    @Test
    void theMoveNeverGivesLessFuelAtAnyStop() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
        List<VeAutotune> tunes = tunes(ini, image);
        Random random = new Random(7);
        for (int seed = 0; seed < 40; seed++) {
            double[][][] trims = seed == 0 ? highLoadTrims() : new double[][][]{trims(0), trims(0)};
            for (int t = 0; seed > 0 && t < 2; t++) {
                for (double[] row : trims[t]) {
                    for (int col = 0; col < row.length; col++) {
                        row[col] = (random.nextDouble() - 0.6) * 0.5;
                    }
                }
            }
            for (boolean fold : new boolean[]{false, true}) {
                VeApplyPlan plan = new VeApplyPlan(image, tunes, trims, new boolean[]{false, false}, LIMITS, fold,
                    VeApplyPlan.FIRMWARE_REMOVE_LIMIT);
                double[][][] old = veOf(ini, image, plan, plan.oldBytes());
                double[][][] bridge = veOf(ini, image, plan, plan.bridgeBytes());
                double[][][] target = veOf(ini, image, plan, plan.newBytes());
                for (int t = 0; t < 2; t++) {
                    for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                        for (int col = 0; col < RPM_BINS.length; col++) {
                            double before = old[t][row][col] * (1 + trims[t][row][col]);
                            // Rounding to the table's 0.1 grid.
                            double rounding = 0.05 + 1e-9;
                            String where = "seed " + seed + " fold " + fold + " table " + t + " cell " + row + "," + col;
                            assertTrue(bridge[t][row][col] * (1 + trims[t][row][col]) >= before - rounding, where);
                            assertTrue(bridge[t][row][col] >= before - rounding, where);
                            assertTrue(target[t][row][col] >= before - rounding, where);
                            // Chosen by hand, not by the plan's own rule: 90 kPa is the only high-load row (from 75
                            // kPa), and a negative trim of 10 % or more there is left out.
                            boolean leftOut = row == LOAD_BINS_KPA.length - 1 && trims[t][row][col] <= -0.10 + 1e-6;
                            if (!fold && leftOut) {
                                assertEquals(old[t][row][col], target[t][row][col], 1e-9, where);
                            } else if (trims[t][row][col] <= -0.05) {
                                assertTrue(target[t][row][col] < old[t][row][col], "folded: " + where);
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * [tag:ve_trim_left_out] The preview ("VE after Apply") shows what Apply's default plan writes: a cell whose large
     * negative high-load trim is left out keeps its VE there too, and says so; every other cell equals the plan.
     */
    @Test
    void thePreviewShowsWhatTheDefaultPlanWrites() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
        List<VeAutotune> tunes = tunes(ini, image);
        double[][][] trims = highLoadTrims();
        for (int t = 0; t < 2; t++) {
            tunes.get(t).setTrims(trims[t], VeApplyPlan.FIRMWARE_REMOVE_LIMIT);
        }
        VeApplyPlan plan = new VeApplyPlan(image, tunes, trims, new boolean[]{true, true}, LIMITS, false,
            VeApplyPlan.FIRMWARE_REMOVE_LIMIT);
        int high = LOAD_BINS_KPA.length - 1;
        for (int t = 0; t < 2; t++) {
            for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                for (int col = 0; col < RPM_BINS.length; col++) {
                    VeCellProposal cell = tunes.get(t).proposal(row, col);
                    String where = "table " + t + " cell " + row + "," + col;
                    assertEquals(plan.tables.get(t).newValues[row][col], cell.newVe, 1e-9, where);
                    // Chosen by hand: -12 % across the rear's 90 kPa row (but +12 % at 5000 rpm), -10 % at the front's
                    // 90 kPa / 3000 rpm.
                    boolean leftOut = row == high && (t == 0 && col != 4 || t == 1 && col == 2);
                    assertEquals(leftOut, cell.leftOut, where);
                }
            }
        }
        // Folding every trim is what the preview shows without the left-out rule.
        tunes.get(0).setTrims(trims[0]);
        assertTrue(tunes.get(0).proposal(high, 0).newVe < tunes.get(0).proposal(high, 0).oldVe);
    }
}
