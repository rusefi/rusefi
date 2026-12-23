package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.io.ByteArrayInputStream;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.DoubleFunction;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.onPane;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Time-based judging: wideband delay, readiness, steady running, gaps and frame rates. */
class VeAutotuneEngineTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int FRONT = 1;
    private static final double RPM = 2000;
    private static final double D = VeAutotuneEngine.delay(RPM);

    /** Both tables of the hd81-shaped model behind one engine; F is recorded per learned point. */
    private static final class Run {
        final VeAutotune rear;
        final VeAutotune front;
        final VeAutotuneEngine engine;
        final List<VeAutotuneEngine.Judged> judged = new ArrayList<>();
        final List<Double> rearLearnedTimes = new ArrayList<>();
        final List<Double> rearLearnedFactors = new ArrayList<>();

        Run() throws IniParsingException {
            this(VeAutotuneTestModel.image(METRIC));
        }

        Run(IniFileModel ini) {
            this(ini, VeAutotuneTestModel.image(METRIC));
        }

        Run(ConfigurationImage image) throws IniParsingException {
            this(VeAutotuneTestModel.ini(), image);
        }

        Run(IniFileModel ini, ConfigurationImage image) {
            rear = VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(REAR)));
            front = VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(FRONT)));
            engine = new VeAutotuneEngine(ini, Arrays.asList(rear, front));
            engine.setListener(point -> {
                judged.add(point);
                if (rear.reason == null && point.collecting) {
                    rearLearnedTimes.add(point.time);
                    rearLearnedFactors.add(rear.factor);
                }
            });
        }

        void add(double time, Map<String, Double> values) {
            engine.add(new VeAutotuneFrame(time, values, true, true));
        }

        double rearRejected(VeRejectReason reason) {
            return rear.rejectSeconds[reason.ordinal()];
        }

        double learnedSeconds(VeAutotune tune) {
            double sum = 0;
            for (int row = 0; row < tune.ve.y.length; row++) {
                for (int col = 0; col < tune.ve.x.length; col++) {
                    sum += tune.seconds(row, col);
                }
            }
            return sum;
        }
    }

    /**
     * A synthetic engine: whatever {@code made} says the cylinders burn at engine time t reaches the
     * widebands d(rpm) later. rpm and load are constant unless {@code change} adjusts the frame.
     */
    private static Map<String, Double> sensed(double t, double load, DoubleFunction<Double> made) {
        double lambda = made.apply(t - D);
        Map<String, Double> f = frame(METRIC, RPM, load, lambda, lambda);
        return f;
    }

    private static void ride(Run run, double hz, double seconds, Condition condition) {
        int n = (int) Math.round(seconds * hz);
        for (int i = 0; i <= n; i++) {
            double t = i / hz;
            Map<String, Double> f = sensed(t, 50, tau -> condition.lambda(tau));
            condition.apply(t, f);
            run.add(t, f);
        }
        run.engine.finish();
    }

    private interface Condition {
        default double lambda(double engineTime) {
            return 1.0;
        }

        default void apply(double t, Map<String, Double> frame) {
        }
    }

    @Test
    void delayAlignsLambdaWithTheOperatingPointThatMadeIt() throws IniParsingException {
        Run run = new Run();
        // Closed loop steps between +0 % and +8 % every 0.7 s; a right VE reads target / EGO, so F is 1 when the
        // reading is matched to the EGO that made it.
        DoubleFunction<Double> ego = t -> Math.floor(t / 0.7) % 2 == 0 ? 100.0 : 108.0;
        int steps = 0;
        for (int i = 0; i <= 2000; i++) {
            double t = i * 0.005;
            Map<String, Double> f = sensed(t, 50, tau -> 100 / ego.apply(tau));
            f.put("Gego", ego.apply(t));
            f.put("egoCorrectionForVeAnalyze", ego.apply(t));
            run.add(t, f);
            steps += i > 0 && !ego.apply(t).equals(ego.apply(t - 0.005)) ? 1 : 0;
        }
        run.engine.finish();
        int learned = run.rear.hits(1, 1);
        assertTrue(learned > 1500, "learned " + learned);
        // Only a point whose reading falls between the frames around an EGO step can mix the two mixtures.
        assertEquals(1.0, run.rear.proposal(1, 1).newVe / VeAutotuneTestModel.REAR_VE, 1e-9);
        int mixed = 0;
        for (VeAutotuneEngine.Judged point : run.judged) {
            if (point.lambdaReason[REAR] == null) {
                double expected = 100 / ego.apply(point.time);
                mixed += Math.abs(point.lambda[REAR] - expected) > 1e-9 ? 1 : 0;
            }
        }
        // Without the delay each step would mix d / 5 ms = 34 readings.
        assertTrue(mixed <= 2 * steps, mixed + " mixed readings for " + steps + " steps");
    }

    @Test
    void lookAheadWaitsForTheReading() throws IniParsingException {
        // A point waits for its wideband reading, and for STEADY_BEFORE of frames whose rates are known (the
        // rate window and the film mean reach FILM_WINDOW / 2 ahead). Without the reversion check that is all.
        double steady = VeAutotuneEngine.STEADY_BEFORE + VeAutotuneEngine.FILM_WINDOW / 2;
        IniFileModel other = VeAutotuneTestModel.ini("rusEFI master.2026.12.15.uaefi.test", true);
        assertLookAhead(new Run(other), 800, Math.max(VeAutotuneEngine.delay(800), steady));
        assertLookAhead(new Run(other), RPM, Math.max(D, steady));
        // With it, also for the raw trace around the reading (the Hampel window twice) and the neighbours the
        // decision widens to.
        VeReversionGate gate = new VeReversionGate(new VeReversionGate.Rails(0, 0, 0, new double[]{0, 0, 0, 0}));
        gate.setStep(0.005);
        double trace = (2 * (gate.window(VeReversionGate.SPIKE_WINDOW) / 2) + gate.dilation()) * 0.005;
        assertLookAhead(new Run(), 800, Math.max(VeAutotuneEngine.delay(800) + trace, steady));
        assertLookAhead(new Run(), RPM, Math.max(D + trace, steady));
    }

    private static void assertLookAhead(Run run, double rpm, double lookAhead) {
        double end = 3;
        for (int i = 0; i <= 600; i++) {
            run.add(i * 0.005, frame(METRIC, rpm, 50, 1.0, 1.0));
        }
        double last = run.judged.get(run.judged.size() - 1).time;
        assertTrue(last <= end - lookAhead + 1e-9, rpm + " rpm judged " + last);
        assertTrue(last >= end - lookAhead - 0.006, rpm + " rpm judged " + last);
        assertTrue(run.engine.pending() > 0);
        run.engine.finish();
        assertEquals(0, run.engine.pending());
        assertEquals(end, run.judged.get(run.judged.size() - 1).time, 1e-9);
        // Points at the end have no reading yet and are not learned.
        assertEquals(VeRejectReason.DATA_GAP, run.judged.get(run.judged.size() - 1).lambdaReason[REAR]);
    }

    @Test
    void frameRateDoesNotChangeTheResult() throws IniParsingException {
        double[] rates = {10, 20, 50, 200};
        double[] passed = new double[rates.length];
        double[] cut = new double[rates.length];
        double[] rich = new double[rates.length];
        for (int r = 0; r < rates.length; r++) {
            Run run = new Run();
            ride(run, rates[r], 14, new Condition() {
                @Override
                public double lambda(double t) {
                    // Lean while the ignition is cut, and a cell that runs 3 % rich after the ramp.
                    return t >= 6 && t < 6.1 ? 1.6 : t >= 5 ? 0.97 : 1.02;
                }

                @Override
                public void apply(double t, Map<String, Double> f) {
                    double load = t < 4 ? 50 : t < 5 ? 50 + 20 * (t - 4) : 70;
                    // 2000 rpm/s: faster than VeAutotuneEngine.RPM_RATE
                    double rpm = t < 4 ? RPM : t < 5 ? RPM + 2000 * (t - 4) : 4000;
                    f.put("RPMValue", rpm);
                    f.put("MAPValue", load);
                    f.put("veTableYAxis", load);
                    f.put("veTableYAxisDisplay", load);
                    f.put("afrTableYAxis", load);
                    f.put("afrTableYAxisDisplay", load);
                    f.put("sparkCutReason", t >= 6 && t < 6.1 ? 3.0 : 0.0);
                    f.put("TPSValue", t < 9 ? 20 : t < 9.3 ? 20 + 400 * (t - 9) / 3 : 60.0);
                    double lambda = lambda(t - VeAutotuneEngine.delay(rpm));
                    f.put("lambdaValue", lambda);
                    f.put("veAnalyzeAfrLambda1", lambda);
                }
            });
            passed[r] = run.engine.passedSeconds;
            cut[r] = run.engine.rejectSeconds[VeRejectReason.IGNITION_CUT.ordinal()];
            assertEquals(0, run.engine.ignoredFrames);
            // Every learned point has the F of the cell it ran in: nothing of the ramp or the cut leaks in.
            for (int i = 0; i < run.rearLearnedTimes.size(); i++) {
                double time = run.rearLearnedTimes.get(i);
                assertTrue(time < 4 || time > 5, rates[r] + " Hz learned during the ramp at " + time);
                assertEquals(time < 4 ? 1.02 : 0.97, run.rearLearnedFactors.get(i), 1e-9, rates[r] + " Hz at " + time);
            }
            rich[r] = run.rear.seconds(2, 3);
        }
        for (int r = 0; r < rates.length; r++) {
            String at = rates[r] + " Hz";
            assertEquals(passed[3], passed[r], 0.25, at);
            assertEquals(0.8, cut[r], 0.15, at);
            assertEquals(rich[3], rich[r], 0.25, at);
        }
    }

    @Test
    void irregularTimingLearnsTheSteadyTime() throws IniParsingException {
        Run run = new Run();
        Random random = new Random(7);
        double t = 0;
        while (t < 6) {
            run.add(t, frame(METRIC, RPM, 50, 1.03, 1.0));
            t += 0.002 + random.nextDouble() * 0.04;
        }
        run.engine.finish();
        assertEquals(0, run.engine.ignoredFrames);
        // Everything after the settle time is steady; the last D has no reading yet.
        assertEquals(6 - VeAutotuneEngine.SETTLE_SECONDS - D, run.learnedSeconds(run.rear), 0.06);
        assertEquals(51.5, run.rear.proposal(1, 1).newVe, 1e-9);
        assertEquals(60.0, run.front.proposal(1, 1).newVe, 1e-9);
    }

    @Test
    void repeatedAndOlderFramesAreIgnoredWithoutReset() throws IniParsingException {
        Run plain = new Run();
        Run repeated = new Run();
        for (int i = 0; i <= 800; i++) {
            double t = i * 0.005;
            plain.add(t, frame(METRIC, RPM, 50, 1.03, 1.0));
            repeated.add(t, frame(METRIC, RPM, 50, 1.03, 1.0));
            repeated.add(t, frame(METRIC, RPM, 50, 1.4, 1.4));
            if (i > 2) {
                repeated.add(t - 0.01, frame(METRIC, RPM, 50, 1.4, 1.4));
            }
        }
        plain.engine.finish();
        repeated.engine.finish();
        assertEquals(801 + 798, repeated.engine.ignoredFrames);
        assertEquals(plain.engine.passedSeconds, repeated.engine.passedSeconds, 1e-9);
        for (int col = 0; col < plain.rear.ve.x.length; col++) {
            assertEquals(plain.rear.hits(1, col), repeated.rear.hits(1, col));
            assertEquals(plain.rear.seconds(1, col), repeated.rear.seconds(1, col), 1e-9);
        }
        assertEquals(51.5, repeated.rear.proposal(1, 1).newVe, 1e-9);
    }

    @Test
    void nothingIsJudgedAcrossAGap() throws IniParsingException {
        Run run = new Run();
        for (int i = 0; i <= 600; i++) {
            run.add(i * 0.005, frame(METRIC, RPM, 50, 1.03, 1.0));
        }
        assertNull(run.engine.liveReason);
        // 0.5 s without frames, then the engine must prove itself again.
        for (int i = 0; i <= 600; i++) {
            run.add(3.5 + i * 0.005, frame(METRIC, RPM, 50, 1.03, 1.0));
            if (i == 0) {
                assertEquals(VeRejectReason.DATA_GAP, run.engine.liveReason);
            }
        }
        run.engine.finish();
        for (VeAutotuneEngine.Judged point : run.judged) {
            assertTrue(point.seconds <= 0.005 + 1e-9, "a point stands for " + point.seconds);
        }
        // Each start: SETTLE_SECONDS. Each end: the points whose reading would lie beyond it; before the gap
        // the last STEADY_BEFORE is not steady, as a gap counts as an event.
        assertEquals(2 * VeAutotuneEngine.SETTLE_SECONDS,
            run.engine.rejectSeconds[VeRejectReason.DATA_GAP.ordinal()], 0.011);
        assertEquals(VeAutotuneEngine.STEADY_BEFORE, run.engine.rejectSeconds[VeRejectReason.TRANSIENT.ordinal()], 0.011);
        // The tables count the engine's reason too.
        assertEquals(2 * VeAutotuneEngine.SETTLE_SECONDS + D - VeAutotuneEngine.STEADY_BEFORE + D,
            run.rearRejected(VeRejectReason.DATA_GAP), 0.011);
        assertEquals(2 * (3 - VeAutotuneEngine.SETTLE_SECONDS - D), run.learnedSeconds(run.rear), 0.011);
    }

    @Test
    void liveStatusShowsTheLatestFrame() throws IniParsingException {
        Run run = new Run();
        for (int i = 0; i <= 400; i++) {
            run.add(i * 0.005, frame(METRIC, RPM, 50, 1.0, 1.0));
        }
        assertNull(run.engine.liveReason);
        Map<String, Double> cut = frame(METRIC, RPM, 50, 1.0, 1.0);
        cut.put("fuelCutReason", 3.0);
        run.add(2.005, cut);
        assertEquals(VeRejectReason.FUEL_CUT, run.engine.liveReason);
        Map<String, Double> invalid = frame(METRIC, RPM, 50, 1.0, 1.0);
        invalid.put("wb2isValid", 0.0);
        run.add(2.010, invalid);
        // Still held after the cut; the front wideband is not ready now.
        assertEquals(VeRejectReason.FUEL_CUT, run.engine.liveReason);
        assertNull(run.engine.liveWideband[REAR]);
        assertEquals(VeRejectReason.WIDEBAND_NOT_READY, run.engine.liveWideband[FRONT]);
    }

    /** Each condition is active from 3.0 to 3.1 s while the engine runs lean: 0.1 s lead, 0.6 s hold. */
    @Test
    void conditionIsHeldOffAfterItEnds() throws IniParsingException {
        Object[][] cases = {
            {"fuelCutReason", 3.0, VeRejectReason.FUEL_CUT},
            {"dfcoActive", 1.0, VeRejectReason.FUEL_CUT},
            {"sparkCutReason", 3.0, VeRejectReason.IGNITION_CUT},
            {"luaIgnitionSkip", 1.0, VeRejectReason.IGNITION_CUT},
            {"engineSmIsTorqueReduction", 1.0, VeRejectReason.GEAR_SHIFT},
            {"isFlatShiftConditionSatisfied", 1.0, VeRejectReason.GEAR_SHIFT},
            {"tpsAccelFuel", 0.5, VeRejectReason.ACCEL_ENRICHMENT},
            {"tpsAccelFuel", -0.2, VeRejectReason.ACCEL_ENRICHMENT},
            {"isMapPredictionActive", 1.0, VeRejectReason.ACCEL_ENRICHMENT},
            {"isCranking", 1.0, VeRejectReason.STARTING},
            {"acrActive", 1.0, VeRejectReason.STARTING},
            {"lua_fuelMult", 1.1, VeRejectReason.EXTRA_FUEL},
            {"m_knockFuelTrimMultiplier", 0.05, VeRejectReason.EXTRA_FUEL},
            {"totalFuelCorrection", 1.05, VeRejectReason.EXTRA_FUEL},
        };
        for (Object[] c : cases) {
            assertHeldOff((String) c[0], (Double) c[1], (VeRejectReason) c[2]);
        }
    }

    private static void assertHeldOff(String channel, double value, VeRejectReason reason) throws IniParsingException {
        Run run = new Run();
        ride(run, 200, 6, new Condition() {
            @Override
            public double lambda(double t) {
                return t >= 3 && t < 3.1 ? 1.4 : 1.0;
            }

            @Override
            public void apply(double t, Map<String, Double> f) {
                if (t >= 3 && t < 3.1) {
                    f.put(channel, value);
                }
            }
        });
        // After a fuel cut the port walls take the wall film back for VeAutotuneEngine.SETTLE_CYCLES engine cycles.
        double hold = reason == VeRejectReason.FUEL_CUT
            ? Math.max(VeAutotuneEngine.HOLD_SECONDS, VeAutotuneEngine.settleSeconds(RPM)) : VeAutotuneEngine.HOLD_SECONDS;
        double expected = VeAutotuneEngine.LEAD_SECONDS + 0.1 + hold;
        assertEquals(expected, run.engine.rejectSeconds[reason.ordinal()], 0.011, channel);
        assertEquals(expected, run.rearRejected(reason), 0.011, channel);
        // The lean reading never reaches the table.
        assertEquals(VeAutotuneTestModel.REAR_VE, run.rear.proposal(1, 1).newVe, 1e-9, channel);
        assertEquals(6 - VeAutotuneEngine.SETTLE_SECONDS - D - expected, run.learnedSeconds(run.rear), 0.011, channel);
        for (double t : run.rearLearnedTimes) {
            assertFalse(t > 3 - VeAutotuneEngine.LEAD_SECONDS && t < 3.1 + hold - 0.001, channel + " learned at " + t);
        }
    }

    /** The signals that claim a shift is in progress; a firmware may latch one on for the rest of a ride. */
    private static final String[] SHIFT_STATE = {"alphaShiftState", "alphaDownShiftState", "engineSmIsUpshifting",
        "engineSmIsDownshifting"};

    @Test
    void shiftStateSignalsOnForAWholeRunAreNotAGearShift() throws IniParsingException {
        Run plain = new Run();
        ride(plain, 200, 6, new Condition() {
        });
        assertTrue(plain.learnedSeconds(plain.rear) > 0);
        for (String channel : SHIFT_STATE) {
            Run run = new Run();
            for (int i = 0; i <= 6 * 200; i++) {
                double t = i / 200.0;
                Map<String, Double> f = sensed(t, 50, tau -> 1.0);
                f.put(channel, 1.0);
                run.add(t, f);
                assertNotEquals(VeRejectReason.GEAR_SHIFT, run.engine.liveReason, channel + " at " + t);
            }
            run.engine.finish();
            assertEquals(0, run.engine.rejectSeconds[VeRejectReason.GEAR_SHIFT.ordinal()], 1e-9, channel);
            assertEquals(plain.learnedSeconds(plain.rear), run.learnedSeconds(run.rear), 1e-9, channel);
            assertEquals(plain.learnedSeconds(plain.front), run.learnedSeconds(run.front), 1e-9, channel);
        }
    }

    @Test
    void torqueReductionSignalsAreAGearShiftWhileOnAndForTheHold() throws IniParsingException {
        for (String channel : new String[]{"engineSmIsTorqueReduction", "isFlatShiftConditionSatisfied"}) {
            Run run = new Run();
            double t = 0;
            for (; t < 3; t += 0.005) {
                run.add(t, frame(METRIC, RPM, 50, 1.0, 1.0));
            }
            assertNull(run.engine.liveReason, channel);
            for (double end = t + 1; t < end; t += 0.005) {
                Map<String, Double> on = frame(METRIC, RPM, 50, 1.0, 1.0);
                on.put(channel, 1.0);
                run.add(t, on);
                assertEquals(VeRejectReason.GEAR_SHIFT, run.engine.liveReason, channel + " at " + t);
            }
            double off = t;
            for (; t < off + VeAutotuneEngine.HOLD_SECONDS - 0.05; t += 0.005) {
                run.add(t, frame(METRIC, RPM, 50, 1.0, 1.0));
                assertEquals(VeRejectReason.GEAR_SHIFT, run.engine.liveReason, channel + " held at " + t);
            }
            for (; t < off + VeAutotuneEngine.HOLD_SECONDS + 0.05; t += 0.005) {
                run.add(t, frame(METRIC, RPM, 50, 1.0, 1.0));
            }
            assertNotEquals(VeRejectReason.GEAR_SHIFT, run.engine.liveReason, channel);
        }
    }

    @Test
    void theFeatureDoesNotAskTheEcuForShiftStateSignals() throws IniParsingException {
        Set<String> names = new HashSet<>();
        new Run().engine.channels(names);
        for (String channel : SHIFT_STATE) {
            assertFalse(names.contains(channel), channel);
        }
        assertTrue(names.contains("engineSmIsTorqueReduction"));
        assertTrue(names.contains("isFlatShiftConditionSatisfied"));
    }

    @Test
    void anIniWithOnlyShiftStateSignalsCannotTellAGearShift() throws IniParsingException {
        String text = "signature = \"test\"\n[Constants]\npage = 1\n"
            + "rpmBins = array, U08, 0, [2], \"\", 100, 0, 0, 25500, 0\n"
            + "loadBins = array, U08, 2, [2], \"\", 1, 0, 0, 255, 0\n"
            + "ve = array, U08, 4, [2x2], \"\", 1, 0, 0, 200, 0\n"
            + "lambda = array, U08, 8, [2x2], \"\", 0.01, 0, 0, 2, 2\n"
            + "[OutputChannels]\n"
            + "alphaShiftState = bits, U08, 0, [3:3]\n"
            + "alphaDownShiftState = bits, U08, 0, [4:4]\n"
            + "engineSmIsUpshifting = bits, U08, 0, [5:5]\n"
            + "engineSmIsDownshifting = bits, U08, 0, [6:6]\n"
            + "[TableEditor]\n"
            + "table = veTbl, map, \"Test\", 1\nxBins = rpmBins, rpm\nyBins = loadBins, load\nzBins = ve\n"
            + "table = lambdaTbl, map, \"Test\", 1\nxBins = rpmBins, rpm\nyBins = loadBins, load\nzBins = lambda\n"
            + "[VeAnalyze]\nveAnalyzeMap = veTbl, lambdaTbl, afr1, ego1, { 1 }\n";
        IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))), "", mock(IniFileMetaInfo.class));
        assertTrue(ini.getAllOutputChannels().containsKey("alphaShiftState"));
        ConfigurationImage image = new ConfigurationImage(new byte[]{10, 50, 30, 60, 80, 80, 80, 80, 100, 100, 100, 100},
            ByteOrder.LITTLE_ENDIAN);
        VeAutotune tune = VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0)));
        VeAutotuneEngine engine = new VeAutotuneEngine(ini, java.util.Collections.singletonList(tune));
        assertEquals(Arrays.asList("RPM range", "load and throttle changes", "engine starting", "fuel cut",
            "ignition cut", "gear shift", "acceleration enrichment", "other fuel correction active"),
            engine.gates.unavailable());
    }

    @Test
    void afterStartEnrichmentIsNotHeld() throws IniParsingException {
        Run run = new Run();
        ride(run, 200, 6, new Condition() {
            @Override
            public void apply(double t, Map<String, Double> f) {
                f.put("running_postCrankingFuelCorrection", t < 3 ? 1.2 : 1.0);
                f.put("totalFuelCorrection", t < 3 ? 1.2 : 1.0);
            }
        });
        assertEquals(3 - VeAutotuneEngine.SETTLE_SECONDS, run.engine.rejectSeconds[VeRejectReason.AFTER_START.ordinal()], 0.011);
        assertEquals(3 - D, run.learnedSeconds(run.rear), 0.011);
    }

    @Test
    void wallFilmIsAccelerationEnrichment() throws IniParsingException {
        Run run = new Run();
        ride(run, 200, 6, new Condition() {
            @Override
            public void apply(double t, Map<String, Double> f) {
                // 2 mg on 20 mg is 10 % for 0.1 s: the 0.25 s mean passes 3 % for about 0.2 s, plus 0.1 s hold.
                f.put("wallFuelCorrection", t >= 3 && t < 3.1 ? 2.0 : 0.0);
            }
        });
        assertEquals(0.3, run.engine.rejectSeconds[VeRejectReason.ACCEL_ENRICHMENT.ordinal()], 0.03);
    }

    @Test
    void throttleRateIsATransient() throws IniParsingException {
        Run run = new Run();
        ride(run, 200, 6, new Condition() {
            @Override
            public void apply(double t, Map<String, Double> f) {
                // 20 % to 40 % in 0.2 s is 100 %/s.
                f.put("TPSValue", t < 3 ? 20 : t < 3.2 ? 20 + 100 * (t - 3) : 40.0);
            }
        });
        double rejected = run.engine.rejectSeconds[VeRejectReason.TRANSIENT.ordinal()];
        // The ramp, the rate window either side, the wall film settling after (at least 0.30 s) and 0.10 s before.
        double after = Math.max(VeAutotuneEngine.STEADY_AFTER, VeAutotuneEngine.settleSeconds(RPM));
        assertTrue(rejected > 0.2 + after && rejected < 0.6 + after, "transient " + rejected);
        // A slow change is not.
        Run slow = new Run();
        ride(slow, 200, 6, new Condition() {
            @Override
            public void apply(double t, Map<String, Double> f) {
                f.put("TPSValue", 20 + 2 * t);
            }
        });
        assertEquals(0, slow.engine.rejectSeconds[VeRejectReason.TRANSIENT.ordinal()], 1e-9);
    }

    @Test
    void throttleChopIsATransientAtAnyFrameRate() throws IniParsingException {
        // TPS 10 -> 3.8 % and MAP 44 -> 32 kPa within 50 ms; the cylinders then run lean for 0.15 s. At 10 Hz the
        // stretched rate windows alone dilute this step below their limits.
        double chop = 3.0;
        for (double hz : new double[]{10, 20, 50, 200}) {
            for (int phase = 0; phase < 4; phase++) {
                double offset = phase / (4 * hz);
                Run run = new Run();
                int n = (int) Math.round(6 * hz);
                for (int i = 0; i <= n; i++) {
                    double t = offset + i / hz;
                    double done = Math.min(1, Math.max(0, (t - chop) / 0.05));
                    double load = 44 - 12 * done;
                    Map<String, Double> f = sensed(t, load, tau -> tau >= chop && tau < chop + 0.15 ? 1.18 : 1.0);
                    f.put("TPSValue", 10 - 6.2 * done);
                    run.add(t, f);
                }
                run.engine.finish();
                String at = hz + " Hz, phase " + phase;
                assertTrue(run.engine.rejectSeconds[VeRejectReason.TRANSIENT.ordinal()] >= VeAutotuneEngine.STEADY_AFTER,
                    at);
                for (int i = 0; i < run.rearLearnedFactors.size(); i++) {
                    assertEquals(1.0, run.rearLearnedFactors.get(i), 1e-9, at + " learned at " + run.rearLearnedTimes.get(i));
                }
            }
        }
    }

    @Test
    void widebandMustBeValidForAWhile() throws IniParsingException {
        Run run = new Run();
        ride(run, 200, 6, new Condition() {
            @Override
            public void apply(double t, Map<String, Double> f) {
                if (t < 2.5) {
                    f.put("wb1isValid", 0.0);
                    f.put("lambdaValue", 0.0);
                    f.put("veAnalyzeAfrLambda1", 0.0);
                }
            }
        });
        // Valid from 2.5 s, ready from 3.5 s: points read d later, so from 3.5 - d.
        assertEquals(3.5 - D - VeAutotuneEngine.SETTLE_SECONDS, run.rearRejected(VeRejectReason.WIDEBAND_NOT_READY), 0.011);
        assertEquals(0, run.front.rejectSeconds[VeRejectReason.WIDEBAND_NOT_READY.ordinal()], 1e-9);
        assertEquals(6 - (3.5 - D) - D, run.learnedSeconds(run.rear), 0.011);
    }

    @Test
    void readyFlagsCountOnlyForCanWidebands() throws IniParsingException {
        Condition flagsOff = new Condition() {
            @Override
            public void apply(double t, Map<String, Double> f) {
                // What the firmware publishes when no CAN wideband feeds the bank.
                f.put("wb1isValid", 0.0);
                f.put("wb2isValid", 0.0);
                f.put("wb1faeDetected", 1.0);
                f.put("wb2faeDetected", 1.0);
            }
        };
        ConfigurationImage can = VeAutotuneTestModel.image(METRIC);
        Run canRun = new Run(can);
        ride(canRun, 200, 4, flagsOff);
        assertEquals(0, canRun.learnedSeconds(canRun.rear), 1e-9);
        assertFalse(canRun.engine.unavailable().contains("wideband ready flag"));

        Run analog = new Run(VeAutotuneTestModel.analogWidebands(can));
        ride(analog, 200, 4, flagsOff);
        assertEquals(4 - VeAutotuneEngine.SETTLE_SECONDS - D, analog.learnedSeconds(analog.rear), 0.011);
        assertEquals(4 - VeAutotuneEngine.SETTLE_SECONDS - D, analog.learnedSeconds(analog.front), 0.011);
        assertEquals(0, analog.rearRejected(VeRejectReason.WIDEBAND_NOT_READY), 1e-9);
        assertTrue(analog.engine.unavailable().contains("wideband ready flag"));

        // Only the front slot is Disabled/Analog: the rear CAN wideband still has to report ready.
        Run mixed = new Run(VeAutotuneTestModel.analogWideband(can, 2));
        ride(mixed, 200, 4, flagsOff);
        assertEquals(0, mixed.learnedSeconds(mixed.rear), 1e-9);
        assertEquals(4 - VeAutotuneEngine.SETTLE_SECONDS - D, mixed.learnedSeconds(mixed.front), 0.011);
        // The range check still applies without the flags.
        Run outOfRange = new Run(VeAutotuneTestModel.analogWidebands(can));
        ride(outOfRange, 200, 4, new Condition() {
            @Override
            public void apply(double t, Map<String, Double> f) {
                flagsOff.apply(t, f);
                f.put("lambdaValue", 0.0);
                f.put("veAnalyzeAfrLambda1", 0.0);
            }
        });
        assertEquals(0, outOfRange.learnedSeconds(outOfRange.rear), 1e-9);
    }

    @Test
    void freeAirAndOutOfRangeReadingsAreNotReady() throws IniParsingException {
        assertNotReadyWhile("wb1faeDetected", 1, 1.0);
        assertNotReadyWhile("lambdaValue", 0.45, 0.45);
        assertNotReadyWhile("lambdaValue", 1.96, 1.96);
    }

    private static void assertNotReadyWhile(String channel, double value, double shown) throws IniParsingException {
        Run run = new Run();
        ride(run, 200, 6, new Condition() {
            @Override
            public void apply(double t, Map<String, Double> f) {
                if (t >= 3 && t < 3.5) {
                    f.put(channel, value);
                    f.put("veAnalyzeAfrLambda1", shown);
                }
            }
        });
        // Points whose reading lies within 3.0..3.5 s, plus the frame on either side.
        assertEquals(0.5, run.rearRejected(VeRejectReason.WIDEBAND_NOT_READY), 0.011, channel);
        assertEquals(VeAutotuneTestModel.REAR_VE, run.rear.proposal(1, 1).newVe, 1e-9, channel);
    }

    @Test
    void missingChannelsSkipTheirChecks() throws IniParsingException {
        Run run = new Run();
        String[] optional = {"fuelCutReason", "sparkCutReason", "acrActive", "wb1isValid", "wb2isValid", "dfcoActive",
            "tpsAccelFuel", "isMapPredictionActive", "totalFuelCorrection", "running_postCrankingFuelCorrection",
            "running_fuel", "luaIgnitionSkip", "m_knockFuelTrimMultiplier", "lua_fuelMult", "baroCorrection",
            "wallFuelCorrection", "isCranking", "wb1faeDetected", "wb2faeDetected", "alphaShiftState",
            "alphaDownShiftState", "engineSmIsTorqueReduction", "isFlatShiftConditionSatisfied", "TPSValue", "MAPValue"};
        ride(run, 200, 4, new Condition() {
            @Override
            public void apply(double t, Map<String, Double> f) {
                for (String name : optional) {
                    f.remove(name);
                }
            }
        });
        assertEquals(4 - VeAutotuneEngine.SETTLE_SECONDS - D, run.learnedSeconds(run.rear), 0.011);
        // Without an RPM reading nothing is learned, and the reason says so.
        Run noRpm = new Run();
        ride(noRpm, 200, 4, new Condition() {
            @Override
            public void apply(double t, Map<String, Double> f) {
                f.remove("RPMValue");
            }
        });
        assertEquals(0, noRpm.learnedSeconds(noRpm.rear), 1e-9);
        assertEquals(4, noRpm.engine.rejectSeconds[VeRejectReason.NO_RPM.ordinal()], 0.011);
    }

    @Test
    void iniWithoutBuiltInChannelsSaysWhichChecksAreMissing() throws IniParsingException {
        String text = "signature = \"test\"\n[Constants]\npage = 1\n"
            + "rpmBins = array, U08, 0, [2], \"\", 100, 0, 0, 25500, 0\n"
            + "loadBins = array, U08, 2, [2], \"\", 1, 0, 0, 255, 0\n"
            + "ve = array, U08, 4, [2x2], \"\", 1, 0, 0, 200, 0\n"
            + "lambda = array, U08, 8, [2x2], \"\", 0.01, 0, 0, 2, 2\n"
            + "[TableEditor]\n"
            + "table = veTbl, map, \"Test\", 1\nxBins = rpmBins, rpm\nyBins = loadBins, load\nzBins = ve\n"
            + "table = lambdaTbl, map, \"Test\", 1\nxBins = rpmBins, rpm\nyBins = loadBins, load\nzBins = lambda\n"
            + "[VeAnalyze]\nveAnalyzeMap = veTbl, lambdaTbl, afr1, ego1, { 1 }\n";
        IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))), "", mock(IniFileMetaInfo.class));
        ConfigurationImage image = new ConfigurationImage(new byte[]{10, 50, 30, 60, 80, 80, 80, 80, 100, 100, 100, 100},
            ByteOrder.LITTLE_ENDIAN);
        VeAutotune tune = VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0)));
        VeAutotuneEngine engine = new VeAutotuneEngine(ini, java.util.Collections.singletonList(tune));
        assertEquals(Arrays.asList("RPM range", "load and throttle changes", "engine starting", "fuel cut",
            "ignition cut", "gear shift", "acceleration enrichment", "other fuel correction active"),
            engine.gates.unavailable());
        for (int i = 0; i <= 800; i++) {
            Map<String, Double> f = new HashMap<>();
            f.put("rpm", 3000.0);
            f.put("load", 40.0);
            f.put("afr1", 1.1);
            f.put("ego1", 100.0);
            engine.add(new VeAutotuneFrame(i * 0.005, f, true, true));
        }
        engine.finish();
        assertTrue(tune.hits(0, 1) > 0);
        assertEquals(84, tune.proposal(0, 1).newVe, 1e-9);
    }

    @Test
    void longRunKeepsMemoryBounded() throws IniParsingException {
        Run run = new Run();
        run.engine.setListener(null);
        Map<String, Double> f = frame(METRIC, RPM, 50, 1.0, 1.0);
        int max = 0;
        for (int i = 0; i < 360_000; i++) {
            run.engine.add(new VeAutotuneFrame(i * 0.01, f, true, true));
            max = Math.max(max, run.engine.historySize());
        }
        // About HISTORY_SECONDS of frames, plus the pending look-ahead and one trim batch.
        assertTrue(max < (VeAutotuneEngine.HISTORY_SECONDS + 1) * 100 + 64, "history " + max);
        double learned = run.learnedSeconds(run.rear);
        assertTrue(learned > 3600 - VeAutotuneEngine.SETTLE_SECONDS - 1 && learned < 3600 - VeAutotuneEngine.SETTLE_SECONDS,
            "learned " + learned);
    }

    @Test
    void slowPollingSaysSo() throws IniParsingException {
        Run run = new Run();
        ride(run, 5, 10, new Condition() {
        });
        assertEquals(VeRejectReason.SLOW_DATA, run.engine.liveReason);
        assertEquals(0, run.learnedSeconds(run.rear), 1e-9);
        assertTrue(run.engine.rejectSeconds[VeRejectReason.SLOW_DATA.ordinal()] > 9);
        // Ten frames a second still learn.
        Run ten = new Run();
        ride(ten, 10, 10, new Condition() {
        });
        assertEquals(10 - VeAutotuneEngine.SETTLE_SECONDS - 0.2, ten.learnedSeconds(ten.rear), 0.11);
    }

    @Test
    void paneHandsEveryQueuedFrameToTheEngine() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            context.setIniFileModelForOffline(ini);
            context.fireConfigImageChanged(VeAutotuneTestModel.image(METRIC));
            VeAutotunePane pane = new VeAutotunePane(context, VeOldLimits.node());
            pane.refresh();
            List<VeAutotuneEngine.Judged> judged = new ArrayList<>();
            pane.engine.setListener(judged::add);
            pane.collect.setSelected(true);
            // Eight timer ticks' worth of frames at 200 Hz, all handed over in one drain.
            for (int i = 0; i < 160; i++) {
                VeAutotunePane.offer(pane.queue, new VeAutotuneFrame(i * 0.005, frame(METRIC, RPM, 50, 1.0, 1.0), false, false));
            }
            pane.drainFrames();
            assertTrue(pane.queue.isEmpty());
            assertEquals(160, judged.size() + pane.engine.pending());
            assertEquals(0, pane.engine.ignoredFrames);
            assertTrue(judged.get(0).collecting);
        });
    }

    @Test
    void pauseKeepsApplyOffUntilCollectedPointsAreJudged() throws Exception, IniParsingException {
        onPane((pane, context) -> {
            pane.collect.setSelected(true);
            int frame = 0;
            for (; frame < 80; frame++) {
                VeAutotunePane.offer(pane.queue, new VeAutotuneFrame(frame * 0.05, frame(METRIC, RPM, 50, 1.03, 1.0), false, false));
                if (frame % 2 == 1) {
                    pane.drainFrames();
                }
            }
            pane.collect.setSelected(false);
            VeAutotune rear = pane.engine.tunes.get(REAR);
            int atPause = rear.hits(1, 1);
            assertTrue(atPause >= VeAutotuneTestModel.FULL_FRAMES);
            assertTrue(pane.engine.collectingPending());
            assertFalse(pane.apply.isEnabled(), "Apply while collected points still wait for their reading");
            for (int end = frame + 20; frame < end; frame++) {
                VeAutotunePane.offer(pane.queue, new VeAutotuneFrame(frame * 0.05, frame(METRIC, RPM, 50, 1.03, 1.0), false, false));
                pane.drainFrames();
            }
            int judged = rear.hits(1, 1);
            assertTrue(judged > atPause, judged + " after pause, " + atPause + " at pause");
            assertFalse(pane.engine.collectingPending());
            assertTrue(pane.apply.isEnabled());
            for (int end = frame + 20; frame < end; frame++) {
                VeAutotunePane.offer(pane.queue, new VeAutotuneFrame(frame * 0.05, frame(METRIC, RPM, 50, 1.03, 1.0), false, false));
                pane.drainFrames();
            }
            // What Apply writes no longer changes.
            assertEquals(judged, rear.hits(1, 1));
        });
    }

    @Test
    void builtInChecksLineSaysWhenThereIsNoDataAndListsReasonsReadably() throws Exception, IniParsingException {
        onPane((pane, context) -> {
            // Offline: no frame has arrived.
            assertTrue(pane.builtIn.getText().contains("Built-in checks: no live data"), pane.builtIn.getText());
            pane.collect.setSelected(true);
            for (int i = 0; i <= 400; i++) {
                Map<String, Double> f = frame(METRIC, RPM, 50, 1.0, 1.0);
                f.put("TPSValue", i < 240 ? 20.0 : 40.0);
                VeAutotunePane.offer(pane.queue, new VeAutotuneFrame(i * 0.005, f, false, false));
            }
            pane.drainFrames();
            String text = pane.builtIn.getText();
            assertTrue(text.contains("Built-in checks: pass"), text);
            assertTrue(text.contains("<br>" + VeRejectReason.DATA_GAP.text + ": 1.0 s; "
                + VeRejectReason.TRANSIENT.text + ": "), text);
            pane.showFrames(java.util.Collections.emptyList());
            assertTrue(pane.builtIn.getText().contains("Built-in checks: no live data"), pane.builtIn.getText());
        });
    }

    @Test
    void remoteSamplesKeepTheOwnersTiming() {
        VeAutotunePane.FrameClock clock = new VeAutotunePane.FrameClock();
        long owner = 1_765_000_000_000L;
        // Relayed samples 10 ms apart that arrive in bursts: arrival time says nothing.
        double first = clock.time(owner, 5_000_000_000L);
        assertEquals(0.010, clock.time(owner + 10, 5_000_100_000L) - first, 1e-9);
        assertEquals(0.020, clock.time(owner + 20, 5_000_200_000L) - first, 1e-9);
        assertEquals(0.030, clock.time(owner + 30, 5_090_000_000L) - first, 1e-9);
        // The owner's clock steps back: a fresh start after a pause the engine sees as a gap.
        double back = clock.time(owner - 60_000, 5_100_000_000L);
        assertTrue(back - (first + 0.030) > VeAutotuneEngine.MAX_GAP, "after a step back " + back);
        assertEquals(0.010, clock.time(owner - 59_990, 5_100_000_100L) - back, 1e-9);
        // A direct link has no acquisition time: arrival time, again after a gap.
        double local = clock.time(0, 7_000_000_000L);
        assertTrue(local - back > VeAutotuneEngine.MAX_GAP);
        assertEquals(0.005, clock.time(0, 7_005_000_000L) - local, 1e-9);
    }

    @Test
    void reversionSeesTheSensorRightAfterAGap() throws IniParsingException {
        // Rear false lean at decel coast (chatter around 1.15), front correct, polled at 20 Hz +-30 % with a
        // 0.3 s pause every 1.5 s. The wideband counts as not ready for a second after each pause, but the
        // sensor reads normally, so the chatter evidence must reach the first learnable points.
        Run run = new Run();
        Random noise = new Random(1);
        Random jitter = new Random(2);
        int usable = 0;
        int flagged = 0;
        List<VeAutotuneEngine.Judged> judged = run.judged;
        double t = 0;
        while (t < 180) {
            Map<String, Double> f = frame(METRIC, 3000, 25, 1.15 + 0.045 * noise.nextGaussian(),
                1.0 + 0.004 * noise.nextGaussian());
            run.add(t, f);
            double step = 0.05 * (1 + 0.3 * (2 * jitter.nextDouble() - 1));
            if (Math.floor((t + step) / 1.5) != Math.floor(t / 1.5)) {
                step += 0.3;
            }
            t += step;
        }
        run.engine.finish();
        for (VeAutotuneEngine.Judged point : judged) {
            if (point.engineReason == null && point.lambdaReason[REAR] == null) {
                usable++;
                flagged += point.reversion[REAR] ? 1 : 0;
            }
        }
        assertTrue(usable > 30, usable + " usable points");
        // Without the raw trace during the readiness second only about half are flagged.
        assertTrue(flagged > 0.75 * usable, flagged + " of " + usable + " usable points flagged");
        // Below the warning rows the flag holds nothing back ([tag:ve_reversion_below_warning_rows]): the flagged
        // readings are learned, so the cell gets fuel, and the cell tells how much of its data was flagged.
        VeCellProposal proposal = run.rear.proposal(0, 2);
        assertTrue(VeAutotune.addsFuel(proposal), proposal.status + " " + proposal.newVe);
        assertTrue(run.rear.flaggedShare(0, 2) > 0.75, "flagged share " + run.rear.flaggedShare(0, 2));
    }

    @Test
    void queueKeepsTheNewestFramesWhenFull() {
        java.util.concurrent.BlockingQueue<VeAutotuneFrame> queue =
            new java.util.concurrent.ArrayBlockingQueue<>(VeAutotunePane.QUEUE_CAPACITY);
        int total = VeAutotunePane.QUEUE_CAPACITY + 100;
        for (int i = 0; i < total; i++) {
            VeAutotunePane.offer(queue, new VeAutotuneFrame(i, new HashMap<>(), false, false));
        }
        assertEquals(VeAutotunePane.QUEUE_CAPACITY, queue.size());
        assertEquals(100, queue.peek().time, 1e-9);
    }
}
