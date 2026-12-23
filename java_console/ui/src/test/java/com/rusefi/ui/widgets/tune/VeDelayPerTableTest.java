package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.DoubleUnaryOperator;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * [tag:ve_delay_per_table] Each table pairs its points with its own delay model and judges them when its own reading is
 * in: a table never waits for the other, and with the standard model nothing changes.
 */
class VeDelayPerTableTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int FRONT = 1;

    private static final class Run {
        final VeAutotune rear;
        final VeAutotune front;
        final VeAutotuneEngine engine;
        final List<VeAutotuneEngine.Judged> judged = new ArrayList<>();

        Run() throws IniParsingException {
            this(VeAutotuneTestModel.ini());
        }

        Run(IniFileModel ini) {
            rear = VeOldLimits.tune(new VeAutotune(ini, VeAutotuneTestModel.image(METRIC),
                ini.getVeAnalyzeMaps().get(REAR)));
            front = VeOldLimits.tune(new VeAutotune(ini, VeAutotuneTestModel.image(METRIC),
                ini.getVeAnalyzeMaps().get(FRONT)));
            engine = new VeAutotuneEngine(ini, Arrays.asList(rear, front));
            engine.setListener(judged::add);
        }

        VeAutotune tune(int c) {
            return c == REAR ? rear : front;
        }

        void add(double time, Map<String, Double> values) {
            engine.add(new VeAutotuneFrame(time, values, true, true));
        }
    }

    /** What a table learned so far, cell by cell, with its reasons. */
    private static String learned(VeAutotune tune) {
        StringBuilder s = new StringBuilder(Arrays.toString(tune.rejectSeconds));
        for (int row = 0; row < tune.ve.y.length; row++) {
            for (int col = 0; col < tune.ve.x.length; col++) {
                VeCellProposal p = tune.proposal(row, col);
                s.append(' ').append(tune.hits(row, col)).append('/').append(tune.seconds(row, col)).append('/')
                    .append(tune.lastData(row, col)).append('/').append(p.status).append('/').append(p.factor)
                    .append('/').append(p.weight).append('/').append(p.spread).append('/').append(p.newVe);
            }
        }
        return s.toString();
    }

    /**
     * A ride with holds, a ramp, a throttle blip, an enrichment pulse and a pause in the frames; each cylinder reads its
     * own wandering lambda. Returns per cylinder what its table had learned after every frame.
     */
    private static List<String>[] ride(Consumer<VeAutotuneEngine> setup, double baseRpm, double hz)
            throws IniParsingException {
        Run run = new Run();
        setup.accept(run.engine);
        @SuppressWarnings("unchecked")
        List<String>[] states = new List[]{new ArrayList<String>(), new ArrayList<String>()};
        int n = (int) Math.round(24 * hz);
        for (int i = 0; i <= n; i++) {
            double t = i / hz;
            if (t > 12 && t < 12.4) {
                continue;
            }
            double rpm = t < 8 ? baseRpm : t < 14 ? baseRpm + 250 * (t - 8) : baseRpm + 1500;
            double load = t < 18 ? 50 : 70;
            Map<String, Double> f = frame(METRIC, rpm, load, 1 + 0.04 * Math.sin(t / 0.9),
                1 - 0.03 * Math.cos(t / 1.3 + 0.4));
            f.put("TPSValue", t >= 10 && t < 10.2 ? 45.0 : 30.0);
            if (t >= 16 && t < 16.1) {
                f.put("tpsAccelFuel", 0.5);
            }
            run.add(t, f);
            states[REAR].add(learned(run.rear));
            states[FRONT].add(learned(run.front));
        }
        run.engine.finish();
        states[REAR].add(learned(run.rear));
        states[FRONT].add(learned(run.front));
        return states;
    }

    @Test
    void aTableWithALongerModelPairsWithLaterReadings() throws IniParsingException {
        Run run = new Run();
        VeDelayModel longer = new VeDelayModel(VeDelayModel.DEFAULT.fixed + 0.1, VeDelayModel.DEFAULT.cycles,
            VeDelayModel.DEFAULT.response);
        run.engine.setDelayModel(FRONT, longer);
        assertEquals(VeDelayModel.DEFAULT, run.engine.delayModel(REAR));
        assertEquals(VeAutotuneEngine.delay(2000) + 0.1, run.engine.delay(FRONT, 2000), 1e-12);
        DoubleUnaryOperator reading = s -> 1 + 0.03 * Math.sin(2 * Math.PI * s / 1.7);
        for (int i = 0; i <= 1200; i++) {
            double t = i * 0.005;
            run.add(t, frame(METRIC, 2000, 50, reading.applyAsDouble(t), reading.applyAsDouble(t)));
        }
        int paired = 0;
        for (VeAutotuneEngine.Judged j : run.judged) {
            if (j.lambdaReason[REAR] == null && j.lambdaReason[FRONT] == null) {
                paired++;
                assertEquals(reading.applyAsDouble(j.time + VeAutotuneEngine.delay(2000)), j.lambda[REAR], 1e-5);
                assertEquals(reading.applyAsDouble(j.time + VeAutotuneEngine.delay(2000) + 0.1), j.lambda[FRONT], 1e-5);
            }
        }
        assertTrue(paired > 500, "paired " + paired);
    }

    @Test
    void withTheStandardModelSetExplicitlyNothingChanges() throws IniParsingException {
        List<String>[] plain = ride(engine -> {
        }, 2000, 25);
        List<String>[] set = ride(engine -> {
            engine.setDelayModel(REAR, VeDelayModel.DEFAULT);
            engine.setDelayModel(FRONT, VeDelayModel.DEFAULT);
        }, 2000, 25);
        assertEquals(plain[REAR], set[REAR]);
        assertEquals(plain[FRONT], set[FRONT]);
    }

    /**
     * R3: the rear on the standard and the front on the longest model allowed; the rear learns exactly what it learns
     * with both on the standard, frame for frame; and the same with the tables swapped.
     */
    @Test
    void aTableNeverWaitsForTheOtherTablesDelay() throws IniParsingException {
        for (double hz : new double[]{10, 25}) {
            List<String>[] standard = ride(engine -> {
            }, 2000, hz);
            List<String>[] frontLong = ride(engine -> engine.setDelayModel(FRONT, VeDelayModel.LONGEST), 2000, hz);
            List<String>[] rearLong = ride(engine -> engine.setDelayModel(REAR, VeDelayModel.LONGEST), 2000, hz);
            assertFrameForFrame(standard[REAR], frontLong[REAR], hz + " Hz, rear beside a slow front");
            assertFrameForFrame(standard[FRONT], rearLong[FRONT], hz + " Hz, front beside a slow rear");
            // The slow table's own data does change: it pairs with later readings.
            assertNotEquals(standard[FRONT], frontLong[FRONT]);
            assertNotEquals(standard[REAR], rearLong[REAR]);
        }
    }

    private static void assertFrameForFrame(List<String> expected, List<String> actual, String what) {
        assertEquals(expected.size(), actual.size(), what);
        for (int i = 0; i < expected.size(); i++) {
            assertEquals(expected.get(i), actual.get(i), what + ", after frame " + i);
        }
    }

    /**
     * The history reaches far enough back for the longest model at the lowest RPM: a much longer one changes nothing,
     * neither on that model nor on the standard.
     */
    @Test
    void theHistoryCoversTheLongestDelayAtTheLowestRpm() throws IniParsingException {
        for (VeDelayModel model : new VeDelayModel[]{VeDelayModel.DEFAULT, VeDelayModel.LONGEST}) {
            double rpm = VeSampleGates.MIN_RPM;
            List<String>[] normal = ride(engine -> engine.setDelayModel(FRONT, model), rpm, 25);
            List<String>[] longer = ride(engine -> {
                engine.setDelayModel(FRONT, model);
                engine.historySecondsForUnitTest = 30;
            }, rpm, 25);
            assertFrameForFrame(normal[REAR], longer[REAR], model + " rear");
            assertFrameForFrame(normal[FRONT], longer[FRONT], model + " front");
        }
    }

    /** The longest model still learns at the lowest RPM once its readings are in: the history did not drop them. */
    @Test
    void theLongestModelLearnsAtTheLowestRpm() throws IniParsingException {
        Run run = new Run();
        run.engine.setDelayModel(FRONT, VeDelayModel.LONGEST);
        double rpm = VeSampleGates.MIN_RPM;
        for (int i = 0; i <= 25 * 12; i++) {
            run.add(i / 25.0, frame(METRIC, rpm, 50, 1.0, 1.0));
        }
        double delay = VeDelayModel.LONGEST.delay(rpm);
        assertEquals(1.9, delay, 1e-12);
        double rear = seconds(run.rear);
        double front = seconds(run.front);
        // The front lags by its extra delay and by its longer hold after the start of the data (its slower response
        // still shows what ran before), no more: the wait for the reading covers its longer look-ahead.
        double extra = delay - VeAutotuneEngine.delay(rpm);
        assertEquals(0.6, VeDelayModel.LONGEST.backHold(), 1e-12);
        assertEquals(rear - extra - VeDelayModel.LONGEST.backHold(), front, 0.041 + 1e-9);
        assertTrue(front > 5, "front learned " + front);
        run.engine.finish();
        assertEquals(0, run.engine.pending());
    }

    private static double seconds(VeAutotune tune) {
        double sum = 0;
        for (int row = 0; row < tune.ve.y.length; row++) {
            for (int col = 0; col < tune.ve.x.length; col++) {
                sum += tune.seconds(row, col);
            }
        }
        return sum;
    }

    /**
     * ATTACK hazard 4: a reading paired late with a slow response shows mixture burned up to the response time after
     * the point. A table with such a model holds off the points that far before an enrichment pulse, so their rich
     * reading takes no fuel out; the table on the standard holds off exactly what it did before.
     */
    @Test
    void pointsShortlyBeforeAnEnrichmentPulseAreNotLearnedWithASlowResponse() throws IniParsingException {
        double rpm = 3000;
        double response = 0.25;
        double dead = 0.03 + VeDelayModel.DEFAULT.cycles * 120 / rpm;
        VeDelayModel slow = new VeDelayModel(0.03 + response, VeDelayModel.DEFAULT.cycles, response);
        assertEquals(dead + response, slow.delay(rpm), 1e-12);
        VeDelayModel unscaled = new VeDelayModel(slow.fixed, slow.cycles, 0);
        Run withLookAhead = pulse(slow, rpm, dead, response);
        Run without = pulse(unscaled, rpm, dead, response);
        double held = VeAutotuneEngine.HOLD_SECONDS + 0.1;
        int accel = VeRejectReason.ACCEL_ENRICHMENT.ordinal();
        // The standard table: today's 0.1 s before the pulse, in both runs alike.
        assertEquals(VeAutotuneEngine.LEAD_SECONDS + held, withLookAhead.rear.rejectSeconds[accel], 0.011);
        assertEquals(learned(without.rear), learned(withLookAhead.rear));
        // The readings paired with points up to the response time before the pulse already show its rich mixture,
        // beyond today's 0.1 s look-ahead.
        int rich = 0;
        for (VeAutotuneEngine.Judged j : withLookAhead.judged) {
            if (j.time > 3 - response + 0.03 && j.time < 3 - VeAutotuneEngine.LEAD_SECONDS - 0.02) {
                assertTrue(j.lambda[FRONT] < 0.98, "reading for " + j.time + ": " + j.lambda[FRONT]);
                rich++;
            }
        }
        assertTrue(rich > 15, "points " + rich);
        // The slow table holds them off: 0.3 s before the pulse, and 0.6 s longer after its hold (its slower response
        // still shows the pulse); without the longer look-ahead and hold it learns them.
        assertEquals(0.6, slow.backHold(), 1e-12);
        assertEquals(0, unscaled.backHold(), 0);
        assertEquals(slow.lookAhead() + held + slow.backHold(), withLookAhead.front.rejectSeconds[accel], 0.011);
        assertEquals(VeAutotuneEngine.LEAD_SECONDS + held, without.front.rejectSeconds[accel], 0.011);
        // Its longer hold after the start of the data (an event at its first frames) ends past today's settle time.
        int unsteady = VeRejectReason.TRANSIENT.ordinal();
        assertEquals(0, without.front.rejectSeconds[unsteady], 0);
        assertTrue(withLookAhead.front.rejectSeconds[unsteady] <= slow.backHold(), "after the start");
        double hold = (0.2 + slow.backHold() + withLookAhead.front.rejectSeconds[unsteady]) * 200;
        assertEquals(without.front.hits(1, 2) - hold, withLookAhead.front.hits(1, 2), 2);
    }

    /**
     * A slow response still shows the mixture from before a hold ended: the table on such a model holds the points
     * after a fuel cut and after an enrichment longer, by {@link VeDelayModel#backHold}, so that the readings still
     * lean from the free air of the cut (or rich from the enrichment) take no part; the table on the standard holds off
     * exactly what it did before.
     */
    @Test
    void aSlowResponseHoldsLongerAfterACutAndAnEnrichment() throws IniParsingException {
        double rpm = 3000;
        double response = 0.25;
        double dead = 0.03 + VeDelayModel.DEFAULT.cycles * 120 / rpm;
        VeDelayModel slow = new VeDelayModel(0.03 + response, VeDelayModel.DEFAULT.cycles, response);
        double back = slow.backHold();
        assertEquals(0.6, back, 1e-12);
        for (boolean cut : new boolean[]{true, false}) {
            double end = cut ? 3.5 : 3.1;
            Run withSlow = event(slow, rpm, dead, response, cut);
            Run standard = event(VeDelayModel.DEFAULT, rpm, dead, response, cut);
            String what = cut ? "cut" : "enrichment";
            // The standard table is not touched by the other's model.
            assertEquals(learned(standard.rear), learned(withSlow.rear), what);
            double worst = 0;
            int held = 0;
            for (VeAutotuneEngine.Judged j : withSlow.judged) {
                double since = j.time - end;
                if (since >= VeAutotuneEngine.HOLD_SECONDS && since < VeAutotuneEngine.HOLD_SECONDS + back - 0.01) {
                    // Past today's hold the slow sensor still reads the event's mixture, and the slow table holds it.
                    worst = Math.max(worst, Math.abs(j.lambda[FRONT] - 1));
                    assertTrue(j.tableReason[FRONT] != null, what + " at " + j.time + " reads " + j.lambda[FRONT]);
                    held++;
                }
                if (since >= VeAutotuneEngine.HOLD_SECONDS + back + 0.01 && since < 2) {
                    assertNull(j.tableReason[FRONT], what + " at " + j.time);
                    assertEquals(1, j.lambda[FRONT], 0.003, what + " at " + j.time);
                }
            }
            assertTrue(held > 100, what + " points " + held);
            assertTrue(worst > (cut ? 0.02 : 0.002), what + " worst " + worst);
        }
    }

    /** 6 s at 200 Hz; a fuel cut from 3 s to 3.5 s (free air, 1.9) or an enrichment pulse; the front's sensor is slow. */
    private static Run event(VeDelayModel front, double rpm, double dead, double response, boolean cut)
            throws IniParsingException {
        Run run = new Run(VeAutotuneTestModel.ini("rusEFI master.2026.12.15.uaefi.test", true));
        run.engine.setDelayModel(FRONT, front);
        double from = 3;
        double to = cut ? 3.5 : 3.1;
        DoubleUnaryOperator burned = s -> s >= from && s < to ? cut ? 1.9 : 0.8 : 1.0;
        double step = 0.005;
        double sensor = 1;
        for (int i = 0; i <= 1200; i++) {
            double t = i * step;
            sensor += (burned.applyAsDouble(t - dead) - sensor) * (1 - Math.exp(-step / response));
            Map<String, Double> f = frame(METRIC, rpm, 50, burned.applyAsDouble(t - VeAutotuneEngine.delay(rpm)), sensor);
            if (t >= from && t < to) {
                if (cut) {
                    f.put("fuelCutReason", 1.0);
                    f.put("dfcoActive", 1.0);
                } else {
                    f.put("tpsAccelFuel", 0.5);
                }
            }
            run.add(t, f);
        }
        run.engine.finish();
        return run;
    }

    /**
     * A point keeps the look-ahead of the model it was paired with: when a table's model changes from the longest to
     * the standard while points it paired at the longest wait for their judging (the reversion check waits for the
     * neighbours' evidence), those points are judged with the longest model's look-ahead, so their readings, which show
     * an enrichment that started up to 0.3 s after them, take no part.
     */
    @Test
    void aPointKeepsTheLookAheadOfTheModelItWasPairedWith() throws IniParsingException {
        double rpm = 3000;
        double pulse = 3;
        double hz = 25;
        int straddling = 0;
        for (double change = pulse + 0.4; change <= pulse + 0.8 + 1e-9; change += 1 / hz) {
            Run run = new Run();
            assertTrue(run.engine.reversion != null, "the reversion check makes points wait for judging");
            run.engine.setDelayModel(FRONT, VeDelayModel.LONGEST);
            int changedAt = -1;
            double pairedLong = Double.NaN;
            for (int i = 0; i <= 8 * hz; i++) {
                double t = i / hz;
                if (changedAt < 0 && t > change) {
                    pairedLong = run.engine.alignedTimeForUnitTest(FRONT);
                    run.engine.setDelayModel(FRONT, VeDelayModel.DEFAULT);
                    changedAt = run.judged.size();
                }
                Map<String, Double> f = frame(METRIC, rpm, 50, 1.0, 1.0);
                if (t >= pulse && t < pulse + 0.1) {
                    f.put("tpsAccelFuel", 0.5);
                }
                run.add(t, f);
            }
            run.engine.finish();
            for (int k = 0; k < run.judged.size(); k++) {
                VeAutotuneEngine.Judged j = run.judged.get(k);
                if (j.time <= pairedLong && j.time > pulse - VeDelayModel.LONGEST.lookAhead() + 0.005 && j.time < pulse) {
                    assertSame(VeRejectReason.ACCEL_ENRICHMENT, j.tableReason[FRONT],
                        "change at " + change + ", point " + j.time + (k >= changedAt ? " judged after it" : ""));
                    if (k >= changedAt && j.time < pulse - VeAutotuneEngine.LEAD_SECONDS) {
                        straddling++;
                    }
                }
                // The rear stays on the standard's 0.1 s.
                if (j.time > pulse - 0.3 && j.time < pulse - VeAutotuneEngine.LEAD_SECONDS - 0.005) {
                    assertNull(j.tableReason[REAR], "rear at " + j.time);
                }
            }
        }
        // Some changes fall where points paired at the longest model, beyond the standard's look-ahead before the
        // pulse, still wait for judging.
        assertTrue(straddling > 0, "points paired at the longest model and judged after the change: " + straddling);
    }

    /** A table takes only a model within the bounds; a refused one leaves the table's model as it was. */
    @Test
    void aTableTakesOnlyAModelWithinTheBounds() throws IniParsingException {
        Run run = new Run();
        VeDelayModel shortest = new VeDelayModel(VeDelayModel.DEFAULT.fixed - VeDelayModel.MAX_SHORTER,
            VeDelayModel.DEFAULT.cycles, VeDelayModel.DEFAULT.response);
        for (VeDelayModel fine : new VeDelayModel[]{VeDelayModel.DEFAULT, VeDelayModel.LONGEST, shortest,
            new VeDelayModel(0.28, 1.5, 0.25), new VeDelayModel(0.28, 1.5, 0)}) {
            assertNull(VeDelayModel.allowed(fine), fine.toString());
            run.engine.setDelayModel(FRONT, fine);
            assertSame(fine, run.engine.delayModel(FRONT));
        }
        run.engine.setDelayModel(FRONT, VeDelayModel.DEFAULT);
        VeDelayModel[] refused = {
            new VeDelayModel(Double.NaN, 1.5, 0.05),
            new VeDelayModel(0.08, Double.POSITIVE_INFINITY, 0.05),
            new VeDelayModel(0.08, 1.5, Double.NaN),
            new VeDelayModel(-0.01, 3, 0),
            new VeDelayModel(0.2, -0.1, 0),
            new VeDelayModel(0.08, 1.5, -0.01),
            // Shorter than the standard less 30 ms at high RPM, and at the RPM floor.
            new VeDelayModel(0.049, 1.5, 0.04),
            new VeDelayModel(0.08, 1.3, 0.05),
            // Longer than five times the standard at high RPM, and at the RPM floor.
            new VeDelayModel(0.41, 7.5, 0.05),
            new VeDelayModel(0.4, 7.6, 0.05),
            // A response longer than the delay.
            new VeDelayModel(0.08, 1.5, 0.09),
        };
        for (VeDelayModel model : refused) {
            assertTrue(VeDelayModel.allowed(model) != null, model.toString());
            assertThrows(IllegalArgumentException.class, () -> run.engine.setDelayModel(FRONT, model), model.toString());
            assertSame(VeDelayModel.DEFAULT, run.engine.delayModel(FRONT));
        }
    }

    /** 6 s at 200 Hz and a 0.1 s enrichment pulse at 3 s that burns 20 % rich; the front has a slow sensor. */
    private static Run pulse(VeDelayModel front, double rpm, double dead, double response) throws IniParsingException {
        // Without the reversion check, which would hold some of the rich readings for its own reasons.
        Run run = new Run(VeAutotuneTestModel.ini("rusEFI master.2026.12.15.uaefi.test", true));
        run.engine.setDelayModel(FRONT, front);
        DoubleUnaryOperator burned = s -> s >= 3 && s < 3.1 ? 0.8 : 1.0;
        double step = 0.005;
        double sensor = 1;
        for (int i = 0; i <= 1200; i++) {
            double t = i * step;
            sensor += (burned.applyAsDouble(t - dead) - sensor) * (1 - Math.exp(-step / response));
            Map<String, Double> f = frame(METRIC, rpm, 50, burned.applyAsDouble(t - VeAutotuneEngine.delay(rpm)), sensor);
            if (t >= 3 && t < 3.1) {
                f.put("tpsAccelFuel", 0.5);
            }
            run.add(t, f);
        }
        run.engine.finish();
        return run;
    }
}
