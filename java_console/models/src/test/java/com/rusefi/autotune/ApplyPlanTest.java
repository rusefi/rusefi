package com.rusefi.autotune;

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

import static com.rusefi.autotune.AutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.autotune.AutotuneTestModel.RPM_BINS;
import static com.rusefi.autotune.AutotuneTestModel.feed;
import static com.rusefi.autotune.AutotuneTestModel.frame;
import static com.rusefi.autotune.AutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.*;

/** What Apply writes: trims moved into the VE, data changes relative to today's fuel, limits, locks, warnings. */
class ApplyPlanTest {
    private static final Limits LIMITS = Limits.DEFAULTS.withPercents(new double[]{5, 2, 15, 6, 15, 30}).withDoneWithin(0.5);
    private static final boolean METRIC = true;
    private static final boolean IMPERIAL = false;
    private static final boolean[] BOTH = {true, true};

    private static List<Autotune> tunes(IniFileModel ini, ConfigurationImage image) {
        List<Autotune> tunes = new ArrayList<>();
        tunes.add(AutotuneTestModel.withTestLimits(new Autotune(ini, image, ini.getVeAnalyzeMaps().get(0))));
        tunes.add(AutotuneTestModel.withTestLimits(new Autotune(ini, image, ini.getVeAnalyzeMaps().get(1))));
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
    void restoreDeclinesAnUnrepresentableStartingFuel() throws IniParsingException {
        ConfigurationImage start = AutotuneTestModel.shapedVe(AutotuneTestModel.image(true));
        List<Autotune> tables = tunes(AutotuneTestModel.ini(), start);
        double[][][] initial = {trims(.08), trims(.08)};
        ApplyReview move = ApplyReview.plan(start, tables, initial);
        assertNull(move.refusal);
        tables.get(0).writeVe(start, 1, 1, 990);
        assertNull(StartFuel.cleared(start, tables, initial, move));
    }

    @Test
    void restoreAfterResetCountsStartingTrimAndExcludesClearedNegativeTrim() throws IniParsingException {
        ConfigurationImage start = AutotuneTestModel.shapedVe(AutotuneTestModel.image(true));
        List<Autotune> tables = tunes(AutotuneTestModel.ini(), start);
        double[][][] initial = {trims(.08), trims(-.04)};
        double[][][] last = {trims(.03), trims(-.04)};
        last[1][1][1] = 0;
        ApplyReview move = ApplyReview.plan(start, tables, last);
        assertNull(move.refusal);
        ConfigurationImage restored = StartFuel.cleared(start, tables, initial, move);
        assertEquals(54, tables.get(0).readVe(restored, 1, 1), .01);
        assertEquals(50, tables.get(0).readVe(start, 1, 1), .01);
        assertEquals(60, tables.get(1).readVe(restored, 1, 1), .01);
        assertEquals(tables.get(1).readVe(start, 0, 0) * .96, tables.get(1).readVe(restored, 0, 0), .051);
    }

    @Test
    void trimsMoveIntoEveryCellOfBothTables() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.ltftCorrecting(AutotuneTestModel.image(METRIC));
        List<Autotune> tunes = tunes(ini, image);
        double[][][] trims = {trims(0.08), trims(-0.04)};
        ApplyPlan plan = new ApplyPlan(image, tunes, trims, BOTH, LIMITS);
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
        TrimMove.Plan move = plan.movePlan(trims);
        assertEquals(TrimMove.Ve.TARGET, move.classify(written, written));
        move.write(written, move.old);
        assertArrayEquals(image.getContent(), written.getContent());
    }

    @Test
    void loadThatIsNotMapUsesTheTopThirdOfTheAxis() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.image(METRIC);
        // veOverrideMode = TPS: the load bins 30..90 are throttle, the top third starts at 70.
        image.getContent()[138] = 2;
        assertFalse(Autotune.mapBasedLoad(ini, image));
        assertArrayEquals(new boolean[]{false, false, true, true}, tunes(ini, image).get(0).highLoad);
        assertTrue(Autotune.mapBasedLoad(ini, AutotuneTestModel.image(METRIC)));
    }

    @Test
    void trimsOfABankWithoutATableRefuse() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.ltftCorrecting(AutotuneTestModel.image(METRIC));
        // Both cylinders on bank 1: bank 2's trims have no table.
        image.getContent()[142] = 0;
        List<Autotune> tunes = tunes(ini, image);
        assertEquals(1, tunes.get(1).trimBank);
        ApplyPlan plan = new ApplyPlan(image, tunes, new double[][][]{trims(0.0), trims(0.03)}, BOTH, LIMITS);
        assertEquals("Bank 2 has learned trims but no VE table of its own, so they cannot be moved into the VE. "
            + "Turn off Apply Correction under Long term fuel trim in Tuning to apply.", plan.refusal);
        assertNull(new ApplyPlan(image, tunes, new double[][][]{trims(0.03), trims(0.0)}, BOTH, LIMITS).refusal);
    }

    @Test
    void roundingKeepsEveryStepWithinItsLimit() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.ltftCorrecting(AutotuneTestModel.image(METRIC));
        ByteBuffer.wrap(image.getContent()).order(ByteOrder.LITTLE_ENDIAN).putShort(18 + (5 + 1) * 2, (short) 511);
        List<Autotune> tunes = tunes(ini, image);
        // Today 51.1 x 1.013 = 51.7643; +5 % is 54.3525, which rounds to 54.4, past the limit, so 54.3.
        feed(tunes.get(0), cell(METRIC, 1, 1, 1.013 * 1.2, 0.013, 1, 0), AutotuneTestModel.FULL_FRAMES);
        ApplyPlan plan = new ApplyPlan(image, tunes, new double[][][]{trims(0.013), trims(0)}, BOTH, LIMITS);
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
        IniFileModel ini = AutotuneTestModel.ini();
        int learned = 0;
        int limited = 0;
        for (int seed = 0; seed < 300; seed++) {
            Random random = new Random(seed);
            boolean metric = random.nextBoolean();
            ConfigurationImage image = AutotuneTestModel.ltftCorrecting(AutotuneTestModel.image(metric));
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
            List<Autotune> tunes = tunes(ini, image);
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
            Limits limits = seed % 3 == 0 ? LIMITS : randomLimits(random);
            ApplyPlan plan = new ApplyPlan(image, tunes, trims, selected, limits);
            assertNull(plan.refusal);
            learned += plan.learnedCells();
            limited += plan.tables.get(0).limited + plan.tables.get(1).limited;
            ConfigurationImage written = image.clone();
            plan.write(written);
            List<Autotune> after = tunes(ini, written);
            for (int t = 0; t < 2; t++) {
                Autotune tune = tunes.get(t);
                for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                    for (int col = 0; col < RPM_BINS.length; col++) {
                        double before = tune.ve.values[row][col] * (1 + trims[t][row][col]);
                        double now = after.get(t).ve.values[row][col];
                        CellProposal cell = plan.tables.get(t).cells[row][col];
                        String where = "seed " + seed + " table " + t + " cell " + row + "," + col + " " + cell.status;
                        assertEquals(plan.tables.get(t).newValues[row][col], now, 1e-9, where);
                        if (cell.trimBounded || now <= 0 || now >= 999) {
                            continue;
                        }
                        double rounding = 0.05 + 1e-9;
                        boolean learns = selected[t] && cell.learned();
                        boolean high = tune.highLoadRows(limits)[row];
                        if (ApplyPlan.isLeftOut(trims[t][row][col], high, ApplyPlan.FIRMWARE_REMOVE_LIMIT)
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
    private static double[][][] veOf(IniFileModel ini, ConfigurationImage image, ApplyPlan plan, byte[][] bytes) {
        ConfigurationImage copy = image.clone();
        for (int t = 0; t < bytes.length; t++) {
            System.arraycopy(bytes[t], 0, copy.getContent(), plan.tables.get(t).tune.ve.field.getOffset(),
                bytes[t].length);
        }
        List<Autotune> read = tunes(ini, copy);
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
     * [tag:ve_trim_left_out] A left-out cell with ride data that asks for less fuel is set back to its old VE: the
     * review counts what it really gets (old VE with its trim cleared, +17.6 % for -15 %), not the folded change, and
     * leaves it out of the applied cells and their range.
     */
    @Test
    void aLeftOutCellWithDataShowsTheFuelItReallyGets() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.ltftCorrecting(AutotuneTestModel.image(METRIC));
        List<Autotune> tunes = tunes(ini, image);
        int high = LOAD_BINS_KPA.length - 1;
        double[][][] trims = {trims(0), trims(0)};
        trims[0][high][1] = -0.15;
        feed(tunes.get(0), cell(METRIC, high, 1, 0.95, -0.15, 1.0, 0), AutotuneTestModel.FULL_FRAMES);
        ApplyPlan plan = new ApplyPlan(image, tunes, trims, new boolean[]{true, false}, LIMITS, false,
            ApplyPlan.FIRMWARE_REMOVE_LIMIT);
        assertEquals(1, plan.leftOutCells());
        assertEquals(50.0, plan.tables.get(0).newValues[high][1], 1e-9, "set back to its old VE");
        assertEquals((1 / 0.85 - 1) * 100, plan.leftOutGainPercent(), 1e-9);
        assertEquals(0, plan.tables.get(0).learned, "its data is not applied");
        assertEquals(0, plan.tables.get(0).maxPercent, 1e-9);
        assertEquals(0, plan.tables.get(0).minPercent, 1e-9);
    }

    /**
     * The move never gives a cell less fuel than before it, at every stop of {@link TrimMove} ([tag:ve_trim_move]):
     * the old VE with the trims, the in-between VE with and without them, the new VE without them; folded or not.
     */
    @Test
    void theMoveNeverGivesLessFuelAtAnyStop() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.ltftCorrecting(AutotuneTestModel.image(METRIC));
        List<Autotune> tunes = tunes(ini, image);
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
                ApplyPlan plan = new ApplyPlan(image, tunes, trims, new boolean[]{false, false}, LIMITS, fold,
                    ApplyPlan.FIRMWARE_REMOVE_LIMIT);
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
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.ltftCorrecting(AutotuneTestModel.image(METRIC));
        List<Autotune> tunes = tunes(ini, image);
        double[][][] trims = highLoadTrims();
        for (int t = 0; t < 2; t++) {
            tunes.get(t).setTrims(trims[t], ApplyPlan.FIRMWARE_REMOVE_LIMIT);
        }
        ApplyPlan plan = new ApplyPlan(image, tunes, trims, new boolean[]{true, true}, LIMITS, false,
            ApplyPlan.FIRMWARE_REMOVE_LIMIT);
        int high = LOAD_BINS_KPA.length - 1;
        for (int t = 0; t < 2; t++) {
            for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                for (int col = 0; col < RPM_BINS.length; col++) {
                    CellProposal cell = tunes.get(t).proposal(row, col);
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
    static Limits randomLimits(Random random) {
        double step = between(random, 0.5, 25);
        double session = between(random, Math.max(step, 1), 50);
        // A leaner limit at high load is 0 or at least the smallest general one.
        double stepLeaner = random.nextInt(5) == 0 ? 0 : between(random, 0.5, step);
        double sessionLeaner = random.nextInt(5) == 0 && stepLeaner == 0 ? 0
            : between(random, Math.max(stepLeaner, 1), session);
        double stepRicher = between(random, step, 25);
        double sessionRicher = between(random, Math.max(stepRicher, session), 50);
        Limits limits = Limits.DEFAULTS.withPercents(new double[]{step, stepLeaner, session, sessionLeaner,
            stepRicher, sessionRicher}).withHighLoadKpa(Math.rint(between(random, 20, 100)));
        assertTrue(Limits.valid(limits.percents()), limits.toString());
        return limits;
    }
    private static double between(Random random, double low, double high) {
        double value = Math.rint((low + random.nextDouble() * (high - low)) * 10) / 10;
        return Math.max(low, Math.min(high, value));
    }
}
