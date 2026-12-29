package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.IniField;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;
import org.mockito.AdditionalAnswers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static com.rusefi.autotune.AutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * [tag:ve_wait_for_warm] Nothing is learned while the tune's warm-up enrichment is on: a frame whose CLT fuel
 * coefficient is more than 0.5 % above 1.00 is learned for no table, in no direction, while the operator's setting
 * "Wait for warm-up enrichment to end" is on (the default). At or below that, and with the setting off, everything is
 * as before. The owner's decision of 2026-12-21: "Yes, wait for warm".
 */
class WaitForWarmTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int FRONT = 1;
    private static final double RPM = 2000;
    private static final double D = AutotuneEngine.delay(RPM);
    private static final String CLT = MapChannels.CLT_COEFFICIENT;

    // ---- a. the engine ----

    /** Both tables of the model behind one engine, 6 s of steady frames on target at 200 Hz. */
    private static final class Run {
        final Autotune rear;
        final Autotune front;
        final AutotuneEngine engine;
        final List<AutotuneEngine.Judged> judged = new ArrayList<>();

        Run(IniFileModel ini, boolean setting, double clt, boolean total) {
            this(ini, setting, clt, total, (t, f) -> {
            });
        }

        /** @param more changes each frame further, given the frame's time */
        Run(IniFileModel ini, boolean setting, double clt, boolean total,
            java.util.function.BiConsumer<Double, Map<String, Double>> more) {
            ConfigurationImage image = AutotuneTestModel.image(METRIC);
            rear = AutotuneTestModel.withTestLimits(new Autotune(ini, image, ini.getVeAnalyzeMaps().get(REAR)));
            front = AutotuneTestModel.withTestLimits(new Autotune(ini, image, ini.getVeAnalyzeMaps().get(FRONT)));
            engine = new AutotuneEngine(ini, Arrays.asList(rear, front));
            engine.waitForWarm = setting;
            engine.setListener(judged::add);
            for (int i = 0; i <= 1200; i++) {
                Map<String, Double> f = frame(METRIC, RPM, 50, 1.0, 1.0);
                f.put(CLT, clt);
                if (total) {
                    f.put("totalFuelCorrection", clt);
                }
                more.accept(i / 200.0, f);
                engine.add(new AutotuneFrame(i / 200.0, f, true, true));
            }
            engine.finish();
        }

        double rejected(RejectReason reason) {
            return engine.rejectSeconds[reason.ordinal()];
        }

        static double learnedSeconds(Autotune tune) {
            double sum = 0;
            for (int row = 0; row < tune.ve.y.length; row++) {
                for (int col = 0; col < tune.ve.x.length; col++) {
                    sum += tune.seconds(row, col);
                }
            }
            return sum;
        }

        String describe() {
            return String.format(Locale.ROOT, "learned rear %.3f s, front %.3f s, rear new VE %.3f, "
                    + "warm-up rejected %.3f s", learnedSeconds(rear), learnedSeconds(front), rear.proposal(1, 1).newVe,
                engine.rejectSeconds[RejectReason.WARM_UP.ordinal()]);
        }
    }

    private static Run run(double clt) throws IniParsingException {
        return new Run(AutotuneTestModel.ini(), true, clt, true);
    }

    /**
     * As a warm engine (1.00) learns, and with the same proposal as the setting off gives: the factor counts the
     * coefficient as today.
     */
    private static void assertLearnedAsToday(Run run, double clt, String what) throws IniParsingException {
        Run warm = run(1.0);
        Run off = new Run(AutotuneTestModel.ini(), false, clt, true);
        assertEquals(Run.learnedSeconds(warm.rear), Run.learnedSeconds(run.rear), 1e-9, what + ": " + run.describe());
        assertEquals(Run.learnedSeconds(warm.front), Run.learnedSeconds(run.front), 1e-9, what + ": " + run.describe());
        assertEquals(off.rear.proposal(1, 1).newVe, run.rear.proposal(1, 1).newVe, 1e-12, what + ": " + off.describe());
        assertEquals(off.front.proposal(1, 1).newVe, run.front.proposal(1, 1).newVe, 1e-12, what);
        assertEquals(0, run.engine.rejectSeconds[RejectReason.WARM_UP.ordinal()], 1e-12, what);
    }

    @Test
    void fivePercentWarmUpEnrichmentIsLearnedForNoTable() throws IniParsingException {
        Run run = run(1.05);
        assertEquals(0, Run.learnedSeconds(run.rear), 1e-12, run.describe());
        assertEquals(0, Run.learnedSeconds(run.front), 1e-12, run.describe());
        assertEquals(6 - AutotuneEngine.SETTLE_SECONDS,
            run.engine.rejectSeconds[RejectReason.WARM_UP.ordinal()], 0.011, run.describe());
        int checked = 0;
        for (AutotuneEngine.Judged point : run.judged) {
            if (point.time >= AutotuneEngine.SETTLE_SECONDS) {
                assertEquals(RejectReason.WARM_UP, point.engineReason, "at " + point.time);
                assertEquals(RejectReason.WARM_UP, point.tableReason[REAR], "at " + point.time);
                assertEquals(RejectReason.WARM_UP, point.tableReason[FRONT], "at " + point.time);
                checked++;
            }
        }
        assertTrue(checked > 900, checked + " points");
        assertEquals(RejectReason.WARM_UP, run.engine.liveReason, "the newest frame waits too");
        assertFalse(run.rear.proposal(1, 1).newVe > AutotuneTestModel.REAR_VE, "no fuel is added");
    }

    @Test
    void theLimitIsHalfAPercentAboveOne() throws IniParsingException {
        Run above = run(1.0051);
        assertEquals(0, Run.learnedSeconds(above.rear), 1e-12, "1.0051: " + above.describe());
        assertEquals(0, Run.learnedSeconds(above.front), 1e-12, "1.0051: " + above.describe());
        assertLearnedAsToday(run(1.005), 1.005, "1.005");
        assertLearnedAsToday(run(1.004), 1.004, "1.004");
        assertLearnedAsToday(run(0.97), 0.97, "0.97, below 1.00");
    }

    @Test
    void aMissingOrUnusableCoefficientIsLearnedAsToday() throws IniParsingException {
        Run without = new Run(withoutClt(), true, 1.05, false);
        Run warm = run(1.0);
        assertEquals(Run.learnedSeconds(warm.rear), Run.learnedSeconds(without.rear), 1e-9, without.describe());
        assertEquals(AutotuneTestModel.REAR_VE, without.rear.proposal(1, 1).newVe, 1e-9,
            "an INI without the channel does not count it, as today");
        for (double bad : new double[]{Double.NaN, 0, -1}) {
            Run run = run(bad);
            assertEquals(Run.learnedSeconds(warm.rear), Run.learnedSeconds(run.rear), 1e-9, bad + ": " + run.describe());
        }
    }

    @Test
    void withTheSettingOffWarmUpIsLearnedAsToday() throws IniParsingException {
        Run off = new Run(AutotuneTestModel.ini(), false, 1.05, true);
        assertLearnedAsToday(off, 1.05, "setting off");
        assertEquals(AutotuneTestModel.REAR_VE * 1.05, off.rear.proposal(1, 1).newVe, 1e-9,
            "the factor counts the coefficient as today");
    }

    /** Below 1.00 the coefficient counts in the factor as it always did: the cell's VE comes down by it. */
    @Test
    void aCoefficientBelowOneCountsInTheFactor() throws IniParsingException {
        Run cool = run(0.97);
        // On target with the tune taking 3 % out for coolant temperature: F = 1.00 x 0.97, so the rear cell's VE of 50
        // becomes 50 x 0.97 = 48.5 and the front's 60 becomes 60 x 0.97 = 58.2 (3 % is within the 5 % step).
        assertEquals(48.5, cool.rear.proposal(1, 1).newVe, 1e-9, cool.describe());
        assertEquals(58.2, cool.front.proposal(1, 1).newVe, 1e-9, cool.describe());
    }

    /** A CLT value of +Infinity is no usable coefficient: it is not called warm-up enrichment. */
    @Test
    void anInfiniteCoefficientIsNotWarmUp() throws IniParsingException {
        assertFalse(Enrichment.warmUp(Double.POSITIVE_INFINITY));
        Run run = run(Double.POSITIVE_INFINITY);
        assertEquals(0, run.rejected(RejectReason.WARM_UP), 1e-12, run.describe());
        assertNotEquals(RejectReason.WARM_UP, run.engine.liveReason, run.describe());
    }

    /** Hot intake air alone never makes the wait: the IAT coefficient is not part of the rule. */
    @Test
    void hotIntakeAirAloneNeverMakesTheWait() throws IniParsingException {
        Run warm = run(1.0);
        for (double clt : new double[]{1.0, 1.004}) {
            Run hot = new Run(AutotuneTestModel.ini(), true, clt, true, (t, f) -> {
                f.put(MapChannels.IAT_COEFFICIENT, 1.05);
                f.put("totalFuelCorrection", 1.05 * clt);
            });
            String what = "IAT 1.05, CLT " + clt + ": " + hot.describe();
            assertEquals(0, hot.rejected(RejectReason.WARM_UP), 1e-12, what);
            assertEquals(Run.learnedSeconds(warm.rear), Run.learnedSeconds(hot.rear), 1e-9, what);
            assertEquals(Run.learnedSeconds(warm.front), Run.learnedSeconds(hot.front), 1e-9, what);
        }
    }

    /**
     * While the engine is starting or in its after-start enrichment, the reason is that one and not warm-up enrichment:
     * the same seconds as on a warm engine. Cranking for 1.5 s, then 2 s of after-start enrichment, then running.
     */
    @Test
    void startingAndAfterStartComeBeforeWarmUp() throws IniParsingException {
        Run[] runs = new Run[2];
        double[] clts = {1.0, 1.05};
        for (int k = 0; k < 2; k++) {
            double clt = clts[k];
            runs[k] = new Run(AutotuneTestModel.ini(), true, clt, true, (t, f) -> {
                double post = t >= 1.5 && t < 3.5 ? 1.2 : 1.0;
                f.put("isCranking", t < 1.5 ? 1.0 : 0.0);
                f.put("running_postCrankingFuelCorrection", post);
                f.put("totalFuelCorrection", clt * post);
            });
        }
        Run warm = runs[0];
        Run cold = runs[1];
        String said = "warm: " + warm.describe() + "; cold: " + cold.describe() + "; starting " + warm.rejected(
            RejectReason.STARTING) + " / " + cold.rejected(RejectReason.STARTING) + " s, after start "
            + warm.rejected(RejectReason.AFTER_START) + " / " + cold.rejected(RejectReason.AFTER_START) + " s";
        assertTrue(warm.rejected(RejectReason.STARTING) > 0.5, said);
        assertTrue(warm.rejected(RejectReason.AFTER_START) > 1, said);
        assertEquals(warm.rejected(RejectReason.STARTING), cold.rejected(RejectReason.STARTING), 1e-9, said);
        assertEquals(warm.rejected(RejectReason.AFTER_START), cold.rejected(RejectReason.AFTER_START), 1e-9, said);
        assertTrue(cold.rejected(RejectReason.WARM_UP) > 1, said);
    }

    /** The test INI without the CLT fuel coefficient channel. */
    static IniFileModel withoutClt() throws IniParsingException {
        IniFileModel full = AutotuneTestModel.ini();
        Map<String, IniField> channels = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        channels.putAll(full.getAllOutputChannels());
        channels.remove(CLT);
        IniFileModel ini = mock(IniFileModel.class, AdditionalAnswers.delegatesTo(full));
        when(ini.getAllOutputChannels()).thenReturn(channels);
        return ini;
    }

    // ---- b. a cold start on the dyno ----

    /** Cell 1/2 (3000 rpm, 50 kPa): right when warm; the engine sits there while cold. */
    private static final int[] COLD_CELL = {1, 2};
    /** Cell 1/1 (2000 rpm, 50 kPa): its VE is 8 % too high when warm. */
    private static final int[] RICH_CELL = {1, 1};
    /** Cell 2/3 (4000 rpm, 70 kPa): its VE is 8 % too low when warm. */
    private static final int[] LEAN_CELL = {2, 3};

    /**
     * The true VE over the ECU's: while {@code cold[0]} the engine needs 5 % more fuel everywhere, which the tune's
     * warm-up enrichment of 5 % gives it, so it reads on target where the table is right.
     */
    private static LiveDyno.Truth truth(boolean[] cold) {
        return (c, rpm, load) -> {
            double warm = at(rpm, load, RICH_CELL) ? 1 / 1.08 : at(rpm, load, LEAN_CELL) ? 1.08 : 1;
            return cold[0] ? warm * 1.05 : warm;
        };
    }

    private static boolean at(double rpm, double load, int[] cell) {
        return Math.abs(rpm - AutotuneTestModel.RPM_BINS[cell[1]]) < 1
            && Math.abs(load - AutotuneTestModel.LOAD_BINS_KPA[cell[0]]) < 1;
    }

    private static String cells(LiveDyno dyno) {
        StringBuilder text = new StringBuilder();
        for (int c = 0; c < 2; c++) {
            for (int row = 0; row < dyno.loadBins.length; row++) {
                for (int col = 0; col < dyno.rpmBins.length; col++) {
                    double change = dyno.ecuVe(dyno.ecu.ram, c, dyno.rpmBins[col], dyno.loadBins[row])
                        / dyno.ecuVe(dyno.start, c, dyno.rpmBins[col], dyno.loadBins[row]) - 1;
                    if (Math.abs(change) > 1e-9) {
                        text.append(String.format(Locale.ROOT, " %s %d/%d %+.2f %%", c == 0 ? "rear" : "front", row,
                            col, change * 100));
                    }
                }
            }
        }
        return text.length() == 0 ? " none" : text.toString();
    }

    /** Warm-up at the cold cell for a minute (or not at all), then a minute each at the rich and the lean cell. */
    private static LiveDyno coldStart(boolean coldFirst, boolean setting, List<String> out)
            throws IniParsingException {
        boolean[] cold = {coldFirst};
        LiveDyno dyno = new LiveDyno(71, truth(cold), 0.3);
        dyno.engine.waitForWarm = setting;
        dyno.cltEnrichment = coldFirst ? 1.05 : 1;
        dyno.run(LiveDyno.hold(COLD_CELL[0], COLD_CELL[1]), 2);
        dyno.startLive();
        if (coldFirst) {
            dyno.run(LiveDyno.hold(COLD_CELL[0], COLD_CELL[1]), 60);
            out.add("after the cold minute (" + (setting ? "setting on" : "setting off") + "): cells changed" + cells(dyno)
                + ", " + dyno.session.writes + " writes");
            cold[0] = false;
            dyno.cltEnrichment = 1;
        }
        dyno.run(LiveDyno.hold(RICH_CELL[0], RICH_CELL[1]), 60);
        dyno.run(LiveDyno.hold(LEAN_CELL[0], LEAN_CELL[1]), 60);
        out.add("at the end: cells changed" + cells(dyno));
        return dyno;
    }

    @Test
    void aColdStartChangesNoCellAndTheWarmEngineIsCorrectedAsToday() throws IniParsingException {
        List<String> out = new ArrayList<>();
        LiveDyno dyno = coldStart(true, true, out);
        String said = String.join("; ", out);
        assertEquals("after the cold minute (setting on): cells changed none, 0 writes", out.get(0), said);
        LiveDyno warm = coldStart(false, true, new ArrayList<>());
        for (int c = 0; c < 2; c++) {
            for (int[] cell : new int[][]{RICH_CELL, LEAN_CELL}) {
                double error = dyno.cellError(c, cell[0], cell[1]);
                assertTrue(Math.abs(error) < 0.015, c + " " + cell[0] + "/" + cell[1] + ": " + error + "; " + said);
                assertEquals(warm.cellError(c, cell[0], cell[1]), error, 0.01, "as a warm start does; " + said);
            }
            assertEquals(0, dyno.cellError(c, COLD_CELL[0], COLD_CELL[1]), 1e-9, "the cold cell is untouched; " + said);
        }
    }

    /** Today's behaviour, through the setting: the cold minute adds about 5 % where the engine sat. */
    @Test
    void withTheSettingOffTheColdMinuteAddsAboutFivePercentWhereTheEngineSat() throws IniParsingException {
        List<String> out = new ArrayList<>();
        LiveDyno dyno = coldStart(true, false, out);
        String said = String.join("; ", out);
        for (int c = 0; c < 2; c++) {
            double gained = dyno.ecuVe(dyno.ecu.ram, c, AutotuneTestModel.RPM_BINS[COLD_CELL[1]],
                AutotuneTestModel.LOAD_BINS_KPA[COLD_CELL[0]]) / dyno.ecuVe(dyno.start, c,
                AutotuneTestModel.RPM_BINS[COLD_CELL[1]], AutotuneTestModel.LOAD_BINS_KPA[COLD_CELL[0]]) - 1;
            assertEquals(0.05, gained, 0.015, said);
        }
    }

    // ---- c. R1: a lean reading during warm-up ----

    /** Cell 3/2 (3000 rpm, 90 kPa), high load, 10 % lean. */
    private static final int[] HIGH = {3, 2};
    private static final double WARM_AT = 20;

    /**
     * 20 s at a high-load cell that reads 10 % lean while the tune adds 5 % for warm-up, then warm for 20 s.
     * @param filter the INI's coolant filter blocks the frames of the warm-up instead of the setting
     */
    private static List<double[]> leanHold(boolean setting, boolean filter) throws IniParsingException {
        LiveDyno dyno = new LiveDyno(73, (c, rpm, load) -> 1.10, 0.3);
        dyno.engine.waitForWarm = setting;
        dyno.cltEnrichment = 1.05;
        dyno.filtered = filter;
        List<double[]> writes = new ArrayList<>();
        dyno.onWrite = writes::add;
        dyno.run(LiveDyno.hold(HIGH[0], HIGH[1]), 2);
        dyno.startLive();
        dyno.run(LiveDyno.hold(HIGH[0], HIGH[1]), WARM_AT - dyno.time);
        dyno.cltEnrichment = 1.0;
        dyno.filtered = false;
        dyno.run(LiveDyno.hold(HIGH[0], HIGH[1]), 20);
        return writes;
    }

    private static String writes(List<double[]> writes) {
        StringBuilder text = new StringBuilder();
        for (double[] w : writes) {
            text.append(String.format(Locale.ROOT, " %.3f %s %d/%d %.2f->%.2f", w[0], w[1] == 0 ? "rear" : "front",
                (int) w[2], (int) w[3], w[4], w[5]));
        }
        return text.toString();
    }

    /**
     * The owner's decision of 2026-12-21 ("Yes, wait for warm"): while warm-up enrichment is on, a lean high-load reading
     * gets no fuel either, exactly as under the INI's coolant filter. The first warm frames give the addition at once:
     * the same writes at the same times as after the coolant filter.
     */
    @Test
    void aLeanHighLoadReadingGetsNoFuelDuringWarmUpAndItsFuelAtOnceAfter() throws IniParsingException {
        List<double[]> waited = leanHold(true, false);
        String said = writes(waited);
        assertFalse(waited.isEmpty(), "fuel once warm");
        for (double[] write : waited) {
            assertTrue(write[0] > WARM_AT, "nothing written during warm-up:" + said);
            assertTrue(write[5] > write[4], "every write adds fuel:" + said);
        }
        List<double[]> filtered = leanHold(false, true);
        assertEquals(writes(filtered), said, "as after the INI's coolant filter today");
        List<double[]> today = leanHold(false, false);
        assertTrue(today.get(0)[0] < WARM_AT, "with the setting off fuel goes out during warm-up:" + writes(today));
    }
}
