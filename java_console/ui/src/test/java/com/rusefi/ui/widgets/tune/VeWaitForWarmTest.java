package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.IniField;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;
import org.mockito.AdditionalAnswers;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * [tag:ve_wait_for_warm] Nothing is learned while the tune's warm-up enrichment is on: a frame whose CLT fuel
 * coefficient is more than 0.5 % above 1.00 is learned for no table, in no direction, while the operator's setting
 * "Wait for warm-up enrichment to end" is on (the default). At or below that, and with the setting off, everything is
 * as before. The owner's decision of 2026-12-21: "Yes, wait for warm".
 */
class VeWaitForWarmTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int FRONT = 1;
    private static final double RPM = 2000;
    private static final double D = VeAutotuneEngine.delay(RPM);
    private static final String CLT = VeMapChannels.CLT_COEFFICIENT;

    // ---- a. the engine ----

    /** Both tables of the model behind one engine, 6 s of steady frames on target at 200 Hz. */
    private static final class Run {
        final VeAutotune rear;
        final VeAutotune front;
        final VeAutotuneEngine engine;
        final List<VeAutotuneEngine.Judged> judged = new ArrayList<>();

        Run(IniFileModel ini, boolean setting, double clt, boolean total) {
            this(ini, setting, clt, total, (t, f) -> {
            });
        }

        /** @param more changes each frame further, given the frame's time */
        Run(IniFileModel ini, boolean setting, double clt, boolean total,
            java.util.function.BiConsumer<Double, Map<String, Double>> more) {
            ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
            rear = VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(REAR)));
            front = VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(FRONT)));
            engine = new VeAutotuneEngine(ini, Arrays.asList(rear, front));
            engine.waitForWarm = setting;
            engine.setListener(judged::add);
            for (int i = 0; i <= 1200; i++) {
                Map<String, Double> f = frame(METRIC, RPM, 50, 1.0, 1.0);
                f.put(CLT, clt);
                if (total) {
                    f.put("totalFuelCorrection", clt);
                }
                more.accept(i / 200.0, f);
                engine.add(new VeAutotuneFrame(i / 200.0, f, true, true));
            }
            engine.finish();
        }

        double rejected(VeRejectReason reason) {
            return engine.rejectSeconds[reason.ordinal()];
        }

        static double learnedSeconds(VeAutotune tune) {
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
                engine.rejectSeconds[VeRejectReason.WARM_UP.ordinal()]);
        }
    }

    private static Run run(double clt) throws IniParsingException {
        return new Run(VeAutotuneTestModel.ini(), true, clt, true);
    }

    /**
     * As a warm engine (1.00) learns, and with the same proposal as the setting off gives: the factor counts the
     * coefficient as today.
     */
    private static void assertLearnedAsToday(Run run, double clt, String what) throws IniParsingException {
        Run warm = run(1.0);
        Run off = new Run(VeAutotuneTestModel.ini(), false, clt, true);
        assertEquals(Run.learnedSeconds(warm.rear), Run.learnedSeconds(run.rear), 1e-9, what + ": " + run.describe());
        assertEquals(Run.learnedSeconds(warm.front), Run.learnedSeconds(run.front), 1e-9, what + ": " + run.describe());
        assertEquals(off.rear.proposal(1, 1).newVe, run.rear.proposal(1, 1).newVe, 1e-12, what + ": " + off.describe());
        assertEquals(off.front.proposal(1, 1).newVe, run.front.proposal(1, 1).newVe, 1e-12, what);
        assertEquals(0, run.engine.rejectSeconds[VeRejectReason.WARM_UP.ordinal()], 1e-12, what);
    }

    @Test
    void fivePercentWarmUpEnrichmentIsLearnedForNoTable() throws IniParsingException {
        Run run = run(1.05);
        assertEquals(0, Run.learnedSeconds(run.rear), 1e-12, run.describe());
        assertEquals(0, Run.learnedSeconds(run.front), 1e-12, run.describe());
        assertEquals(6 - VeAutotuneEngine.SETTLE_SECONDS,
            run.engine.rejectSeconds[VeRejectReason.WARM_UP.ordinal()], 0.011, run.describe());
        int checked = 0;
        for (VeAutotuneEngine.Judged point : run.judged) {
            if (point.time >= VeAutotuneEngine.SETTLE_SECONDS) {
                assertEquals(VeRejectReason.WARM_UP, point.engineReason, "at " + point.time);
                assertEquals(VeRejectReason.WARM_UP, point.tableReason[REAR], "at " + point.time);
                assertEquals(VeRejectReason.WARM_UP, point.tableReason[FRONT], "at " + point.time);
                checked++;
            }
        }
        assertTrue(checked > 900, checked + " points");
        assertEquals(VeRejectReason.WARM_UP, run.engine.liveReason, "the newest frame waits too");
        assertFalse(run.rear.proposal(1, 1).newVe > VeAutotuneTestModel.REAR_VE, "no fuel is added");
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
        assertEquals(VeAutotuneTestModel.REAR_VE, without.rear.proposal(1, 1).newVe, 1e-9,
            "an INI without the channel does not count it, as today");
        for (double bad : new double[]{Double.NaN, 0, -1}) {
            Run run = run(bad);
            assertEquals(Run.learnedSeconds(warm.rear), Run.learnedSeconds(run.rear), 1e-9, bad + ": " + run.describe());
        }
    }

    @Test
    void withTheSettingOffWarmUpIsLearnedAsToday() throws IniParsingException {
        Run off = new Run(VeAutotuneTestModel.ini(), false, 1.05, true);
        assertLearnedAsToday(off, 1.05, "setting off");
        assertEquals(VeAutotuneTestModel.REAR_VE * 1.05, off.rear.proposal(1, 1).newVe, 1e-9,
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
        assertFalse(VeEnrichment.warmUp(Double.POSITIVE_INFINITY));
        Run run = run(Double.POSITIVE_INFINITY);
        assertEquals(0, run.rejected(VeRejectReason.WARM_UP), 1e-12, run.describe());
        assertNotEquals(VeRejectReason.WARM_UP, run.engine.liveReason, run.describe());
    }

    /** Hot intake air alone never makes the wait: the IAT coefficient is not part of the rule. */
    @Test
    void hotIntakeAirAloneNeverMakesTheWait() throws IniParsingException {
        Run warm = run(1.0);
        for (double clt : new double[]{1.0, 1.004}) {
            Run hot = new Run(VeAutotuneTestModel.ini(), true, clt, true, (t, f) -> {
                f.put(VeMapChannels.IAT_COEFFICIENT, 1.05);
                f.put("totalFuelCorrection", 1.05 * clt);
            });
            String what = "IAT 1.05, CLT " + clt + ": " + hot.describe();
            assertEquals(0, hot.rejected(VeRejectReason.WARM_UP), 1e-12, what);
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
            runs[k] = new Run(VeAutotuneTestModel.ini(), true, clt, true, (t, f) -> {
                double post = t >= 1.5 && t < 3.5 ? 1.2 : 1.0;
                f.put("isCranking", t < 1.5 ? 1.0 : 0.0);
                f.put("running_postCrankingFuelCorrection", post);
                f.put("totalFuelCorrection", clt * post);
            });
        }
        Run warm = runs[0];
        Run cold = runs[1];
        String said = "warm: " + warm.describe() + "; cold: " + cold.describe() + "; starting " + warm.rejected(
            VeRejectReason.STARTING) + " / " + cold.rejected(VeRejectReason.STARTING) + " s, after start "
            + warm.rejected(VeRejectReason.AFTER_START) + " / " + cold.rejected(VeRejectReason.AFTER_START) + " s";
        assertTrue(warm.rejected(VeRejectReason.STARTING) > 0.5, said);
        assertTrue(warm.rejected(VeRejectReason.AFTER_START) > 1, said);
        assertEquals(warm.rejected(VeRejectReason.STARTING), cold.rejected(VeRejectReason.STARTING), 1e-9, said);
        assertEquals(warm.rejected(VeRejectReason.AFTER_START), cold.rejected(VeRejectReason.AFTER_START), 1e-9, said);
        assertTrue(cold.rejected(VeRejectReason.WARM_UP) > 1, said);
    }

    /** The test INI without the CLT fuel coefficient channel. */
    static IniFileModel withoutClt() throws IniParsingException {
        IniFileModel full = VeAutotuneTestModel.ini();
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
    private static VeLiveDyno.Truth truth(boolean[] cold) {
        return (c, rpm, load) -> {
            double warm = at(rpm, load, RICH_CELL) ? 1 / 1.08 : at(rpm, load, LEAN_CELL) ? 1.08 : 1;
            return cold[0] ? warm * 1.05 : warm;
        };
    }

    private static boolean at(double rpm, double load, int[] cell) {
        return Math.abs(rpm - VeAutotuneTestModel.RPM_BINS[cell[1]]) < 1
            && Math.abs(load - VeAutotuneTestModel.LOAD_BINS_KPA[cell[0]]) < 1;
    }

    private static String cells(VeLiveDyno dyno) {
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
    private static VeLiveDyno coldStart(boolean coldFirst, boolean setting, List<String> out)
            throws IniParsingException {
        boolean[] cold = {coldFirst};
        VeLiveDyno dyno = new VeLiveDyno(71, truth(cold), 0.3);
        dyno.engine.waitForWarm = setting;
        dyno.cltEnrichment = coldFirst ? 1.05 : 1;
        dyno.run(VeLiveDyno.hold(COLD_CELL[0], COLD_CELL[1]), 2);
        dyno.startLive();
        if (coldFirst) {
            dyno.run(VeLiveDyno.hold(COLD_CELL[0], COLD_CELL[1]), 60);
            out.add("after the cold minute (" + (setting ? "setting on" : "setting off") + "): cells changed" + cells(dyno)
                + ", " + dyno.session.writes + " writes");
            cold[0] = false;
            dyno.cltEnrichment = 1;
        }
        dyno.run(VeLiveDyno.hold(RICH_CELL[0], RICH_CELL[1]), 60);
        dyno.run(VeLiveDyno.hold(LEAN_CELL[0], LEAN_CELL[1]), 60);
        out.add("at the end: cells changed" + cells(dyno));
        return dyno;
    }

    @Test
    void aColdStartChangesNoCellAndTheWarmEngineIsCorrectedAsToday() throws IniParsingException {
        List<String> out = new ArrayList<>();
        VeLiveDyno dyno = coldStart(true, true, out);
        String said = String.join("; ", out);
        assertEquals("after the cold minute (setting on): cells changed none, 0 writes", out.get(0), said);
        VeLiveDyno warm = coldStart(false, true, new ArrayList<>());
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
        VeLiveDyno dyno = coldStart(true, false, out);
        String said = String.join("; ", out);
        for (int c = 0; c < 2; c++) {
            double gained = dyno.ecuVe(dyno.ecu.ram, c, VeAutotuneTestModel.RPM_BINS[COLD_CELL[1]],
                VeAutotuneTestModel.LOAD_BINS_KPA[COLD_CELL[0]]) / dyno.ecuVe(dyno.start, c,
                VeAutotuneTestModel.RPM_BINS[COLD_CELL[1]], VeAutotuneTestModel.LOAD_BINS_KPA[COLD_CELL[0]]) - 1;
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
        VeLiveDyno dyno = new VeLiveDyno(73, (c, rpm, load) -> 1.10, 0.3);
        dyno.engine.waitForWarm = setting;
        dyno.cltEnrichment = 1.05;
        dyno.filtered = filter;
        List<double[]> writes = new ArrayList<>();
        dyno.onWrite = writes::add;
        dyno.run(VeLiveDyno.hold(HIGH[0], HIGH[1]), 2);
        dyno.startLive();
        dyno.run(VeLiveDyno.hold(HIGH[0], HIGH[1]), WARM_AT - dyno.time);
        dyno.cltEnrichment = 1.0;
        dyno.filtered = false;
        dyno.run(VeLiveDyno.hold(HIGH[0], HIGH[1]), 20);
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

    // ---- d. the pane ----

    private static final String WAITING_BEFORE = "The tune adds 5 % fuel for coolant temperature. No readings will be "
        + "learned until that extra fuel ends.";
    private static final String WAITING_RUNNING = "The tune adds 5 % fuel for coolant temperature. No readings are "
        + "learned until that extra fuel ends.";
    private static final String WAITING_START = "The tune adds 5 % fuel now for coolant temperature. Live tuning learns "
        + "no readings until that extra fuel ends: a cold engine needs it, and its readings do not describe a warm "
        + "engine. Until then the VE gets no fuel for a lean cell either. If the tune keeps adding this fuel when the "
        + "engine is "
        + "fully warm, clear \"Wait for warm-up enrichment to end\" under Settings.";
    private static final String WAITING_DETAILS = "IAT correction 1.000 (+0 %), CLT correction 1.050 (+5 %): no readings "
        + "are learned while the CLT correction is above 1.005 (\"Wait for warm-up enrichment to end\" is on).";
    private static final String WAITING_CARD = "waiting: warm-up enrichment";

    private static Map<String, Double> warmUp(double clt) {
        Map<String, Double> f = frame(METRIC, 2000, 50, 1.0, 1.0);
        f.put(CLT, clt);
        f.put("totalFuelCorrection", clt);
        return f;
    }

    private static Node stored(String value) {
        Node settings = new Node();
        if (value != null) {
            settings.setProperty(VeSettingsSection.WAIT_FOR_WARM_KEY, value);
        }
        return settings;
    }

    private static VeAutotuneLivePaneTest.Rig rig(Node settings) {
        try {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(VeAutotuneTestModel.ini(),
                VeAutotuneTestModel.image(METRIC), null, settings);
            rig.pane.statusClock = () -> rig.time;
            return rig;
        } catch (IniParsingException e) {
            throw new AssertionError(e);
        }
    }

    private static String fuelLine(VeAutotunePane pane) {
        String details = pane.detailsText();
        int at = details.indexOf("Fuel for temperature\n  ");
        assertTrue(at >= 0, details);
        int from = at + "Fuel for temperature\n  ".length();
        return details.substring(from, details.indexOf('\n', from));
    }

    @Test
    void withTheSettingOnThePaneSaysNothingIsLearnedBeforeStartInASessionAndAfterStop() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(new Node());
            VeAutotunePane pane = rig.pane;
            assertTrue(pane.settingsSection.waitForWarm.isSelected(), "on by default");
            rig.frames(warmUp(1.05), 1);
            assertTrue(pane.introCard.isVisible());
            assertEquals(WAITING_BEFORE, pane.noteState.getText(), "before Start");
            assertEquals(WAITING_DETAILS, fuelLine(pane));

            pane.start.doClick();
            assertTrue(pane.liveActive(), rig.notes.toString());
            assertTrue(rig.windowText.contains(WAITING_START), rig.windowText);
            assertFalse(rig.windowText.contains("live tuning will keep this extra fuel"), rig.windowText);
            rig.frames(warmUp(1.05), 5);
            assertEquals(WAITING_RUNNING, pane.noteState.getText(), "in a session");
            assertEquals(WAITING_DETAILS, fuelLine(pane));
            for (int t = 0; t < 2; t++) {
                assertEquals(WAITING_CARD, pane.statusStrip.textForUnitTest(t), "card " + t);
                assertEquals(VeStatus.Level.WAITING, pane.statusStrip.levelForUnitTest(t), "an ordinary wait");
                assertEquals(0, pane.engine.tunes.get(t).hits(1, 1), "nothing learned");
            }
            assertEquals(0, pane.writer.session.writes, "nothing written");
            assertFalse(pane.settingsSection.waitForWarm.isEnabled(), "locked while live tuning writes");
            assertTrue(pane.detailsText().contains("Warm-up enrichment: "), pane.detailsText());

            pane.start.doClick();
            assertFalse(pane.liveActive());
            assertTrue(pane.settingsSection.waitForWarm.isEnabled(), "free again after Stop");
            rig.frames(warmUp(1.05), 1);
            String after = pane.noteState.getText();
            assertTrue(after.isEmpty() || after.equals(WAITING_BEFORE), "after Stop: " + after);
            assertEquals(WAITING_DETAILS, fuelLine(pane));

            // Warm: the words are today's, and the engine learns.
            rig.frames(warmUp(1.0), 1);
            assertEquals("IAT correction 1.000 (+0 %), CLT correction 1.000 (+0 %): live tuning aims at the target / "
                + "1.000.", fuelLine(pane));
        });
    }

    @Test
    void withTheSettingOffThePaneSaysWhatItSaysToday() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(stored("false"));
            VeAutotunePane pane = rig.pane;
            assertFalse(pane.settingsSection.waitForWarm.isSelected());
            rig.frames(warmUp(1.05), 1);
            VeEnrichment today = VeEnrichment.of(1, 1.05);
            assertEquals(today.message(false, false), pane.noteState.getText(), "before Start");
            assertEquals(today.details(), fuelLine(pane));
            pane.start.doClick();
            assertTrue(pane.liveActive(), rig.notes.toString());
            assertTrue(rig.windowText.contains(today.startSentence()), rig.windowText);
            assertFalse(rig.windowText.contains(VeSettingsSection.WAIT_FOR_WARM_TEXT), rig.windowText);
            rig.frames(warmUp(1.05), 5);
            assertEquals(today.message(false, true), pane.noteState.getText(), "in a session");
            assertEquals(today.details(), fuelLine(pane));
            assertNotEquals(WAITING_CARD, pane.statusStrip.textForUnitTest(REAR));
            assertTrue(pane.engine.tunes.get(REAR).hits(1, 1) > 0, "learned as today");
            pane.start.doClick();
            assertFalse(pane.liveActive());
            rig.frames(warmUp(1.05), 1);
            String after = pane.noteState.getText();
            assertTrue(after.isEmpty() || after.equals(today.message(false, false)), "after Stop: " + after);
        });
    }

    /** Preview waits too; the setting acts on the frames that come after it changes, and the texts follow it. */
    @Test
    void previewWaitsAndTheSettingActsOnTheNextFrames() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(new Node());
            VeAutotunePane pane = rig.pane;
            rig.frames(warmUp(1.05), 1);
            pane.preview.doClick();
            assertTrue(pane.collect.isSelected());
            rig.frames(warmUp(1.05), 4);
            assertEquals(0, pane.engine.tunes.get(REAR).hits(1, 1), "preview learns nothing either");
            assertEquals(WAITING_CARD, pane.statusStrip.textForUnitTest(REAR));
            assertEquals(WAITING_DETAILS, fuelLine(pane));
            pane.settingsSection.waitForWarm.setSelected(false);
            assertEquals(VeEnrichment.of(1, 1.05).details(), fuelLine(pane), "the words follow at once");
            rig.frames(warmUp(1.05), 4);
            assertTrue(pane.engine.tunes.get(REAR).hits(1, 1) > 0, "learned once the setting is off");
            assertNotEquals(WAITING_CARD, pane.statusStrip.textForUnitTest(REAR));
        });
    }

    /**
     * Around the limit: the words say nothing is learned exactly while frames are not learned, also where the shown
     * state of the enrichment stays latched (from 1.003 up).
     */
    @Test
    void theWordsFollowTheRuleAroundTheLimit() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(new Node());
            VeAutotunePane pane = rig.pane;
            rig.frames(warmUp(1.0), 1.5);
            for (double clt : new double[]{1.006, 1.004, 1.0051, 1.005, 1.003, 1.0055, 1.0, 1.006, 1.0045}) {
                rig.frames(warmUp(clt), 0.5);
                boolean waits = pane.engine.liveReason == VeRejectReason.WARM_UP;
                assertEquals(clt > 1.005, waits, clt + "");
                String note = pane.noteState.getText();
                assertEquals(waits, note.contains("No readings will be learned"), clt + ": " + note);
                assertEquals(waits, fuelLine(pane).contains("no readings are learned"), clt + ": " + fuelLine(pane));
                assertFalse(!waits && note.contains("coolant temperature. No"), clt + ": " + note);
            }
        });
    }

    /**
     * Details while it waits: a CLT coefficient that rounds to the limit while being above it shows one more digit, so
     * that the number shown is above the limit it names.
     */
    @Test
    void aCoefficientThatRoundsToTheLimitShowsOneMoreDigit() {
        String tail = ": no readings are learned while the CLT correction is above 1.005 (\"Wait for warm-up enrichment "
            + "to end\" is on).";
        assertEquals("IAT correction 1.000 (+0 %), CLT correction 1.0051 (+0.5 %)" + tail,
            VeEnrichment.of(1, 1.0051).withWaitSetting(true).details());
        assertEquals("IAT correction 1.000 (+0 %), CLT correction 1.0054 (+0.5 %)" + tail,
            VeEnrichment.of(1, 1.0054).withWaitSetting(true).details());
        assertEquals("IAT correction 1.000 (+0 %), CLT correction 1.006 (+0.6 %)" + tail,
            VeEnrichment.of(1, 1.006).withWaitSetting(true).details());
        assertEquals(WAITING_DETAILS, VeEnrichment.of(1, 1.05).withWaitSetting(true).details());
        // Not waiting: as before.
        assertEquals("IAT correction 1.000 (+0 %), CLT correction 1.005 (+0.5 %): live tuning aims at the target / "
            + "1.005.", VeEnrichment.of(1, 1.0051).withWaitSetting(false).details());
    }

    /** The Preview readings line of the rear table. */
    private static String previewLine(VeAutotunePane pane) {
        return pane.readingsForUnitTest(REAR);
    }

    /**
     * While the readings are held for warm-up enrichment the Preview target line says nothing about what is aimed at: it
     * shows the target alone. With the setting off it shows the target live tuning aims at, as before.
     */
    @Test
    void whileItWaitsThePreviewLineShowsTheTargetAlone() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(new Node());
            VeAutotunePane pane = rig.pane;
            rig.frames(warmUp(1.05), 1);
            pane.preview.doClick();
            rig.frames(warmUp(1.05), 2);
            assertEquals(VeRejectReason.WARM_UP, pane.engine.liveReason);
            String line = previewLine(pane);
            assertTrue(line.contains("Target  1.000     EGO"), line);
            assertFalse(line.contains("aims at"), line);
            rig.frames(warmUp(1.0), 1);
            assertTrue(previewLine(pane).contains("Target  1.000     EGO"), "warm: " + previewLine(pane));
        });
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(stored("false"));
            VeAutotunePane pane = rig.pane;
            rig.frames(warmUp(1.05), 1);
            pane.preview.doClick();
            rig.frames(warmUp(1.05), 2);
            assertTrue(previewLine(pane).contains("Target  1.000 (aims at 0.952)     EGO"), previewLine(pane));
        });
    }

    /**
     * Cool intake air (IAT 0.99) with CLT 1.006: together they are within the texts' share of 1.00, so the enrichment
     * is not shown, yet the CLT part is above the limit and nothing is learned. Details and the message say so.
     */
    @Test
    void anEnrichmentThatIsNotShownStillSaysNothingIsLearned() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(new Node());
            VeAutotunePane pane = rig.pane;
            Map<String, Double> mixed = warmUp(1.006);
            mixed.put(VeMapChannels.IAT_COEFFICIENT, 0.99);
            mixed.put("totalFuelCorrection", 0.99 * 1.006);
            rig.frames(mixed, 2);
            assertEquals(VeRejectReason.WARM_UP, pane.engine.liveReason);
            assertEquals("The tune adds 0.6 % fuel for coolant temperature. No readings will be learned until that "
                + "extra fuel ends.", pane.noteState.getText());
            assertEquals("IAT correction 0.990 (-1 %), CLT correction 1.006 (+0.6 %): no readings are learned while the "
                + "CLT correction is above 1.005 (\"Wait for warm-up enrichment to end\" is on).", fuelLine(pane));
        });
    }

    @Test
    void theSettingIsOnByDefaultStoredAndRestoredAndSaysWhatItDoes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeAutotuneLivePaneTest.Rig rig = rig(settings);
            VeSettingsSection section = rig.pane.settingsSection;
            assertTrue(section.waitForWarm.isSelected(), "on when never stored");
            assertNull(settings.getProperty(VeSettingsSection.WAIT_FOR_WARM_KEY, null), "reading stores nothing");
            assertEquals("Wait for warm-up enrichment to end", section.waitForWarm.getText());
            String tip = section.waitForWarm.getAccessibleContext().getAccessibleDescription();
            assertEquals(VeLiveWindow.html(tip), section.waitForWarm.getToolTipText());
            assertTrue(tip.contains("readings are not learned"), tip);
            assertTrue(tip.contains("a cold engine needs that fuel"), tip);
            assertTrue(tip.contains("fully warm"), tip);
            assertTrue(tip.contains(" The VE gets no fuel for a lean cell meanwhile either. "), tip);
            assertTrue(section.waitForWarm.getParent() != null, "the box is in the section");
            section.waitForWarm.setSelected(false);
            assertEquals("false", settings.getProperty(VeSettingsSection.WAIT_FOR_WARM_KEY, null));
            section.waitForWarm.setSelected(true);
            assertEquals("true", settings.getProperty(VeSettingsSection.WAIT_FOR_WARM_KEY, null));
        });
        for (String value : new String[]{"false", " FALSE "}) {
            assertFalse(VeSettingsSection.waitForWarmOn(value), value);
        }
        for (String value : new String[]{null, "true", "garbage", ""}) {
            assertTrue(VeSettingsSection.waitForWarmOn(value), value);
        }
        for (String value : new String[]{"false", "true", null}) {
            SwingUtilities.invokeAndWait(() -> assertEquals(!"false".equals(value),
                rig(stored(value)).pane.settingsSection.waitForWarm.isSelected(), "restored: " + value));
        }
    }

    // ---- the high-load lean warning while the readings are held ----

    private static final String WARM_UP_WHY = "warm-up enrichment is on: nothing is learned until it ends";
    private static final String FILTERED_WHY = "a sample filter of the tune blocks these readings";

    /**
     * The rear reads 25 % lean at full load (cell 3/2) with the ECU on the rig's VE; the tune adds {@code clt} for
     * coolant temperature, and the coolant is at {@code coolant} degrees (the INI's filter blocks below 60).
     */
    private static Map<String, Double> leanAtHighLoad(VeAutotuneLivePaneTest.Rig rig, double clt, double coolant) {
        Map<String, Double> wot = frame(METRIC, 3000, 90, 1.25, 1.0);
        wot.put("currentVe", rig.rear(3, 2));
        try {
            IniFileModel ini = VeAutotuneTestModel.ini();
            wot.put("ve2value", VeOldLimits.tune(new VeAutotune(ini, rig.ecu.ram,
                ini.getVeAnalyzeMaps().get(1))).ve.values[3][2]);
        } catch (IniParsingException e) {
            throw new AssertionError(e);
        }
        wot.put(CLT, clt);
        wot.put("totalFuelCorrection", clt);
        wot.put("coolant", coolant);
        return wot;
    }

    /**
     * Lean high-load frames for {@code seconds} in steps of 0.5 s; returns the rear card's texts, one per step, each
     * checked to be a danger line where it is a lean warning.
     */
    private static List<String> leanCards(VeAutotuneLivePaneTest.Rig rig, double clt, double coolant, double seconds) {
        List<String> texts = new ArrayList<>();
        for (double t = 0; t < seconds; t += 0.5) {
            rig.frames(leanAtHighLoad(rig, clt, coolant), 0.5);
            String text = rig.pane.statusStrip.textForUnitTest(REAR);
            if (text.startsWith("LEAN")) {
                assertEquals(VeStatus.Level.DANGER, rig.pane.statusStrip.levelForUnitTest(REAR), text);
            }
            texts.add(text);
        }
        return texts;
    }

    private static VeAutotuneLivePaneTest.Rig startedLean(Node settings, double clt) {
        VeAutotuneLivePaneTest.Rig rig = rig(settings);
        rig.frames(warmUp(clt), 1);
        rig.pane.start.doClick();
        assertTrue(rig.pane.liveActive(), rig.notes.toString());
        return rig;
    }

    /**
     * While warm-up enrichment holds the readings back, the lean warning shows as always but says that no more fuel goes
     * in here, with the reason; once the engine is warm it says again that fuel is being added. With the setting off it
     * says "adding fuel" during warm-up, as fuel is then added.
     */
    @Test
    void theLeanWarningSaysNoFuelGoesInWhileWarmUpHoldsTheReadings() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = startedLean(new Node(), 1.05);
            List<String> cold = leanCards(rig, 1.05, 90, 10);
            assertEquals(VeRejectReason.WARM_UP, rig.pane.engine.liveReason);
            assertTrue(cold.contains(VeAutotunePane.LEAN_NO_MORE), "warned during warm-up: " + cold);
            assertFalse(cold.contains(VeAutotunePane.LEAN_ADDING), "no fuel goes in during warm-up: " + cold);
            assertEquals(String.format(Locale.ROOT, VeAutotunePane.LEAN_NO_MORE_DETAIL, WARM_UP_WHY),
                rig.pane.cylinderLine(REAR).detail);
            assertEquals(0, rig.pane.writer.session.writes, "nothing written during warm-up");

            List<String> warm = leanCards(rig, 1.0, 90, 0.5);
            assertEquals(VeAutotunePane.LEAN_ADDING, warm.get(0), "the usual words once warm");
        });
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = startedLean(stored("false"), 1.05);
            List<String> cold = leanCards(rig, 1.05, 90, 10);
            assertTrue(cold.contains(VeAutotunePane.LEAN_ADDING), "setting off: fuel goes in during warm-up: " + cold);
            assertTrue(rig.pane.writer.session.writes > 0, "setting off: written during warm-up");
        });
    }

    /** The same under the INI's coolant filter: the readings are held, so the warning says no more fuel goes in. */
    @Test
    void theLeanWarningSaysNoFuelGoesInWhileASampleFilterBlocksTheReadings() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = startedLean(new Node(), 1.0);
            List<String> blocked = leanCards(rig, 1.0, 40, 10);
            assertEquals(VeRejectReason.FILTERED, rig.pane.engine.liveReason);
            assertTrue(blocked.contains(VeAutotunePane.LEAN_NO_MORE), "warned while filtered: " + blocked);
            assertFalse(blocked.contains(VeAutotunePane.LEAN_ADDING), "no fuel goes in while filtered: " + blocked);
            assertEquals(String.format(Locale.ROOT, VeAutotunePane.LEAN_NO_MORE_DETAIL, FILTERED_WHY),
                rig.pane.cylinderLine(REAR).detail);
            assertEquals(0, rig.pane.writer.session.writes, "nothing written while filtered");

            List<String> passing = leanCards(rig, 1.0, 90, 0.5);
            assertEquals(VeAutotunePane.LEAN_ADDING, passing.get(0), "the usual words once the filter passes");
        });
    }
}
