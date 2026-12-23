package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.VeAnalyzeFilter;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.AbstractButton;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.HierarchyEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.cell;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.feed;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.onPane;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Today's wrong behaviour of VE Autotune, asserted so each fix flips a visible expectation.
 * Every assertion marked BUG states the value it should have after the fix.
 */
class VeAutotuneKnownBugsTest {
    private static final boolean METRIC = true;
    private static final boolean IMPERIAL = false;
    /** Rear map first, front map second, as in the INI. */
    private static final int REAR = 0;
    private static final int FRONT = 1;

    private static VeAutotune tune(IniFileModel ini, ConfigurationImage image, int map) {
        return VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(map)));
    }

    @Test
    void modelLooksLikeHd81() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        assertEquals(2, ini.getVeAnalyzeMaps().size());
        VeAutotune rear = tune(ini, VeAutotuneTestModel.image(IMPERIAL), REAR);
        VeAutotune front = tune(ini, VeAutotuneTestModel.image(IMPERIAL), FRONT);
        assertEquals("veTableYAxisDisplay", rear.ve.yChannel);
        assertEquals("veTableYAxis", front.ve.yChannel);
        assertEquals(50 * VeAutotuneTestModel.KPA_TO_PSI, rear.ve.y[1], 1e-9);
        assertEquals(50 * VeAutotuneTestModel.KPA_TO_PSI, front.ve.y[1], 1e-9);
        assertEquals(50, tune(ini, VeAutotuneTestModel.image(METRIC), FRONT).ve.y[1], 1e-9);
        assertEquals(5, rear.ve.x.length);
        assertEquals(4, rear.ve.y.length);
        VeAnalyzeFilter dTps = ini.getVeAnalyzeFilters().stream()
            .filter(f -> f.getName().equals("deltaTps")).findFirst().orElse(null);
        assertNotNull(dTps);
        assertEquals("deltaTps", dTps.getOutputChannel());
        assertEquals(">", dTps.getOperator());
    }

    // 1. Units / off-table

    @Test
    void imperialFrontTableLearnsInTheDisplayUnitRow() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.image(IMPERIAL);
        VeAutotune rear = tune(ini, image, REAR);
        VeAutotune front = tune(ini, image, FRONT);
        // 2000 rpm, 50 kPa is column 1, load row 1. The front table reads raw kPa (50) against psi bins (4.4..13.1).
        Map<String, Double> f = frame(IMPERIAL, 2000, 50, 1.1, 1.1);
        feed(rear, f, VeAutotuneTestModel.FULL_FRAMES);
        feed(front, f, VeAutotuneTestModel.FULL_FRAMES);
        assertEquals(VeAutotuneTestModel.FULL_FRAMES, rear.hits(1, 1));
        assertEquals(52.5, rear.proposal(1, 1).newVe, 1e-9);
        // Fixed: the raw kPa reading is converted to psi and learned in row 1, not clamped to the top row.
        assertEquals(0, front.hits(3, 1));
        assertEquals(VeAutotuneTestModel.FULL_FRAMES, front.hits(1, 1));
        assertEquals(60.0, front.proposal(3, 1).newVe, 1e-9);
        assertEquals(63.0, front.proposal(1, 1).newVe, 1e-9);
    }

    @Test
    void readingFarOutsideTheAxesIsNotLearned() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune rear = tune(ini, VeAutotuneTestModel.image(METRIC), REAR);
        // 9000 rpm and 200 kPa: the axes end at 5000 rpm and 90 kPa.
        for (int i = 0; i < VeAutotuneTestModel.FULL_FRAMES; i++) {
            assertFalse(rear.sample(frame(METRIC, 9000, 200, 1.1, 1.1), true));
            assertEquals(VeRejectReason.OFF_TABLE, rear.reason);
        }
        // Fixed: not learned in the corner cell.
        assertEquals(0, rear.hits(3, 4));
        assertEquals(50.0, rear.proposal(3, 4).newVe, 1e-9);
    }

    // 2. Final target

    @Test
    void usesFinalTargetLambda() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune rear = tune(ini, VeAutotuneTestModel.image(METRIC), REAR);
        // WOT enrichment: the ECU targets 0.85 and the engine runs exactly 0.85; the table says 1.0.
        Map<String, Double> f = frame(METRIC, 2000, 50, 0.85, 0.85);
        f.put("targetLambda", 0.85);
        feed(rear, f, VeAutotuneTestModel.FULL_FRAMES);
        // Fixed: the ECU's final target is used, so the VE stays.
        assertEquals(0.85, rear.desired, 1e-9);
        assertEquals(50.0, rear.proposal(1, 1).newVe, 1e-9);
    }

    // 3. LTFT

    @Test
    void countsLongTermFuelTrimWhileCorrecting() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune rear = tune(ini, VeAutotuneTestModel.image(METRIC), REAR);
        // LTFT adds 8 % and lambda is on target, so the VE is 8 % short.
        Map<String, Double> f = frame(METRIC, 2000, 50, 1.0, 1.0);
        f.put("ltftCorrecting", 1.0);
        f.put("ltftCorrection1", 8.0);
        feed(rear, f, VeAutotuneTestModel.FULL_FRAMES);
        // Fixed: F = 1.08, limited to +5 %.
        assertEquals(1.08, rear.factor, 1e-9);
        assertEquals(52.5, rear.proposal(1, 1).newVe, 1e-9);
    }

    // 4. Wideband readiness

    @Test
    void widebandThatReportsNotValidIsNotLearned() throws Exception, IniParsingException {
        onPane((pane, context) -> {
            Map<String, Double> f = frame(METRIC, 2000, 50, 1.1, 1.0);
            f.put("wb1isValid", 0.0);
            collect(pane, f, VeAutotuneTestModel.FULL_FRAMES);
            // Fixed: the rear wideband is not ready, so the rear table learns nothing and says why.
            assertEquals("50.0", cell(pane, REAR, 1, 1));
            assertEquals("60.0 (2.5 s)", cell(pane, FRONT, 1, 1));
            assertTrue(readings(pane, REAR).endsWith(VeRejectReason.WIDEBAND_NOT_READY.text), readings(pane, REAR));
            assertEquals(VeAutotuneTestModel.FULL_FRAMES * VeAutotunePane.TEST_FRAME_SECONDS,
                pane.engine.tunes.get(REAR).rejectSeconds[VeRejectReason.WIDEBAND_NOT_READY.ordinal()], 1e-9);
        });
    }

    // 5. Steady running

    @Test
    void fuelCutIsNotLearned() throws Exception, IniParsingException {
        assertNotLearnedWith("fuelCutReason", 1.0, 1.4, VeRejectReason.FUEL_CUT);
    }

    @Test
    void sparkCutIsNotLearned() throws Exception, IniParsingException {
        assertNotLearnedWith("sparkCutReason", 1.0, 1.3, VeRejectReason.IGNITION_CUT);
    }

    @Test
    void fastThrottleClosingIsNotLearned() throws Exception, IniParsingException {
        // The INI dTPS filter only rejects deltaTps > 50, so closing the throttle quickly passes it; the
        // built-in throttle rate check (30 %/s) does not.
        onPane((pane, context) -> {
            Map<String, Double> steady = frame(METRIC, 2000, 50, 1.2, 1.2);
            steady.put("TPSValue", 100.0);
            collect(pane, steady, 0);
            for (int i = 0; i < VeAutotuneTestModel.FULL_FRAMES; i++) {
                Map<String, Double> f = frame(METRIC, 2000, 50, 1.2, 1.2);
                // -8 % per 100 ms tick is -80 %/s.
                f.put("TPSValue", 92.0 - 8 * i);
                f.put("deltaTps", -8.0);
                pane.showFrame(f);
            }
            pane.collect.setSelected(false);
            for (int i = 0; i < 12; i++) {
                pane.showFrame(frame(METRIC, 2000, 50, 1.0, 1.0));
            }
            // Fixed: not learned.
            assertEquals("50.0", cell(pane, REAR, 1, 1));
            assertEquals("60.0", cell(pane, FRONT, 1, 1));
            assertTrue(pane.engine.rejectSeconds[VeRejectReason.TRANSIENT.ordinal()] >= 1.0 - 1e-9);
        });
    }

    @Test
    void acrIsNotLearned() throws Exception, IniParsingException {
        assertNotLearnedWith("acrActive", 1.0, 1.3, VeRejectReason.STARTING);
    }

    private static void assertNotLearnedWith(String channel, double value, double leanLambda, VeRejectReason reason)
            throws Exception, IniParsingException {
        onPane((pane, context) -> {
            Map<String, Double> f = frame(METRIC, 2000, 50, leanLambda, leanLambda);
            f.put(channel, value);
            collect(pane, f, VeAutotuneTestModel.FULL_FRAMES);
            // Fixed: the lean reading is not learned, the time counts under the condition.
            assertEquals("50.0", cell(pane, REAR, 1, 1), channel);
            assertEquals("60.0", cell(pane, FRONT, 1, 1), channel);
            assertEquals(VeAutotuneTestModel.FULL_FRAMES * VeAutotunePane.TEST_FRAME_SECONDS,
                pane.engine.rejectSeconds[reason.ordinal()], 1e-9, channel);
            assertEquals(reason.text, pane.status.getText());
        });
    }

    // 6. Wideband delay

    @Test
    void loadStepWaitsForTheDelayedReading() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune rear = tune(ini, VeAutotuneTestModel.image(METRIC), REAR);
        VeAutotuneEngine engine = new VeAutotuneEngine(ini, java.util.Collections.singletonList(rear));
        // Steady at 30 kPa running 0.9 (row 0), then a step to 90 kPa (row 3) that really runs 1.0. The wideband
        // shows each mixture d = 0.17 s (2000 rpm) after the engine made it.
        double step = 3.0;
        double d = VeAutotuneEngine.delay(2000);
        java.util.List<Double> oldCell = new java.util.ArrayList<>();
        java.util.List<Double> newCell = new java.util.ArrayList<>();
        java.util.List<VeAutotuneEngine.Judged> judged = new java.util.ArrayList<>();
        engine.setListener(point -> {
            judged.add(point);
            if (rear.reason == null) {
                (point.time < step ? oldCell : newCell).add(rear.factor);
            }
        });
        for (int i = 0; i < 1200; i++) {
            double t = i * 0.005;
            Map<String, Double> f = frame(METRIC, 2000, t < step ? 30 : 90, 0, 0);
            double lambda = t < step + d ? 0.9 : 1.0;
            f.put("lambdaValue", lambda);
            f.put("veAnalyzeAfrLambda1", lambda);
            engine.add(new VeAutotuneFrame(t, f, true, true));
        }
        engine.finish();
        // Fixed: the new cell learns only the delayed reading of the new point, the old cell only the old one.
        assertTrue(rear.hits(3, 1) >= VeAutotuneTestModel.FULL_FRAMES);
        assertEquals(50.0, rear.proposal(3, 1).newVe, 1e-9);
        assertTrue(rear.hits(0, 1) >= VeAutotuneTestModel.FULL_FRAMES);
        assertEquals(47.5, rear.proposal(0, 1).newVe, 1e-9);
        assertEquals(rear.hits(3, 1), newCell.size());
        assertEquals(rear.hits(0, 1), oldCell.size());
        newCell.forEach(factor -> assertEquals(1.0, factor, 1e-9));
        oldCell.forEach(factor -> assertEquals(0.9, factor, 1e-9));
        assertEquals(newCell.size() * 0.005, rear.seconds(3, 1), 1e-9);
        // The step itself is a load transient, so its points are not learned; the reading each one is
        // matched with is still the mixture it made.
        for (VeAutotuneEngine.Judged point : judged) {
            if (point.lambdaReason[REAR] == null) {
                assertEquals(point.time < step ? 0.9 : 1.0, point.lambda[REAR], 1e-9, "at " + point.time);
            }
        }
    }

    @Test
    void slowLoadChangeCreditsEachCellWithItsOwnMixture() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune rear = tune(ini, VeAutotuneTestModel.image(METRIC), REAR);
        VeAutotuneEngine engine = new VeAutotuneEngine(ini, java.util.Collections.singletonList(rear));
        // Load rises 45 -> 75 kPa at 40 kPa/s (under the 45 kPa/s transient limit) while it moves from row 1 (50 kPa,
        // runs 0.9) to row 2 (70 kPa, runs 1.0) at 60 kPa.
        java.util.function.DoubleUnaryOperator load = t -> 45 + 30 * Math.min(1, Math.max(0, (t - 3) / 0.75));
        double d = VeAutotuneEngine.delay(2000);
        java.util.List<Double> row1 = new java.util.ArrayList<>();
        java.util.List<Double> row2 = new java.util.ArrayList<>();
        engine.setListener(point -> {
            if (rear.reason == null) {
                double kpa = load.applyAsDouble(point.time);
                (kpa < 60 ? row1 : row2).add(rear.factor);
            }
        });
        for (int i = 0; i < 1400; i++) {
            double t = i * 0.005;
            Map<String, Double> f = frame(METRIC, 2000, load.applyAsDouble(t), 0, 0);
            double lambda = load.applyAsDouble(t - d) < 60 ? 0.9 : 1.0;
            f.put("lambdaValue", lambda);
            f.put("veAnalyzeAfrLambda1", lambda);
            engine.add(new VeAutotuneFrame(t, f, true, true));
        }
        engine.finish();
        // The wall film lags the load for VeAutotuneEngine.SETTLE_CYCLES: outside high load the ramp is not learned
        // once the load moved by LOAD_SETTLE. Points above 70 kPa reach the high-load row (90 kPa), which learns them
        // as soon as they are steady, so a lean cylinder there gets fuel without waiting for the film.
        double settling = engine.rejectSeconds[VeRejectReason.TRANSIENT.ordinal()];
        assertEquals((70 - 45 * (1 + VeAutotuneEngine.LOAD_SETTLE)) / 40, settling, 0.02);
        assertTrue(rear.hits(3, 1) > 0);
        assertTrue(rear.hits(1, 1) >= VeAutotuneTestModel.FULL_FRAMES);
        assertTrue(rear.hits(2, 1) >= VeAutotuneTestModel.FULL_FRAMES);
        // Without the delay the first d of row 2 would be credited with row 1's 0.9.
        row1.forEach(factor -> assertEquals(0.9, factor, 1e-9));
        row2.forEach(factor -> assertEquals(1.0, factor, 1e-9));
        assertEquals(50.0, rear.proposal(2, 1).newVe, 1e-9);
        assertEquals(47.5, rear.proposal(1, 1).newVe, 1e-9);
    }

    // 7. Spreading

    @Test
    void sampleBetweenFourCellsIsSpreadOverAllFour() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune rear = tune(ini, VeAutotuneTestModel.image(METRIC), REAR);
        // 1500 rpm, 40 kPa is exactly in the middle of cells [0..1][0..1].
        feed(rear, frame(METRIC, 1500, 40, 1.1, 1.1), VeAutotuneTestModel.FULL_FRAMES);
        // Fixed: each of the four cells gets a quarter of the weight, as the ECU's interpolation uses them.
        double seconds = VeAutotuneTestModel.FULL_FRAMES * VeAutotune.NOMINAL_FRAME_SECONDS / 4;
        for (int[] cell : new int[][]{{0, 0}, {0, 1}, {1, 0}, {1, 1}}) {
            assertEquals(seconds, rear.seconds(cell[0], cell[1]), 1e-9);
            VeCellProposal proposal = rear.proposal(cell[0], cell[1]);
            assertEquals(VeAutotuneTestModel.FULL_FRAMES / 4.0, proposal.weight, 1e-9);
            // A quarter of the weight, 6.25 readings, offers 6.25 / 10 of +10 % (a need from 3 % gets all of it at 10
            // readings, [tag:ve_fast_rule]): 6.25 %, held to the 5 % step.
            assertEquals(52.5, proposal.newVe, 1e-9);
        }
        assertEquals(50.0, rear.proposal(2, 2).newVe, 1e-9);
    }

    // 8. Statistics

    @Test
    void tenFramesFromOneBurstAreNotEnough() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune rear = tune(ini, VeAutotuneTestModel.image(METRIC), REAR);
        // Ten frames polled back to back, 10 ms apart.
        for (int i = 0; i < 10; i++) {
            assertTrue(rear.sample(frame(METRIC, 2000, 50, 1.1, 1.1), true, 0.01));
        }
        // Fixed: weight 10 x (0.01 s / 0.04 s) = 2.5 < 5, not ready, proposal 50.
        assertFalse(rear.ready());
        assertEquals(VeCellProposal.Status.LOW_DATA, rear.proposal(1, 1).status);
        assertEquals(50.0, rear.proposal(1, 1).newVe, 1e-9);
    }

    @Test
    void oneOutlierIsDropped() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune rear = tune(ini, VeAutotuneTestModel.image(METRIC), REAR);
        feed(rear, frame(METRIC, 2000, 50, 1.0, 1.0), 9);
        feed(rear, frame(METRIC, 2000, 50, 1.4, 1.4), 1);
        // Fixed: the outlier is rejected (median/MAD), so the cell stays at 50.
        VeCellProposal proposal = rear.proposal(1, 1);
        assertEquals(1.0, proposal.factor, 1e-9);
        assertEquals(9, proposal.weight, 1e-9);
        assertEquals(VeCellProposal.Status.WITHIN_DEADBAND, proposal.status);
        assertEquals(50.0, proposal.newVe, 1e-9);
    }

    // 9. Pane

    @Test
    void unrelatedTuneByteChangeKeepsSamples() throws Exception, IniParsingException {
        onPane((pane, context) -> {
            collect(pane, frame(METRIC, 2000, 50, 1.1, 1.1), VeAutotuneTestModel.FULL_FRAMES);
            pane.collect.setSelected(false);
            pane.refresh();
            assertEquals("52.5 (2.5 s)", cell(pane, REAR, 1, 1));
            ConfigurationImage changed = VeAutotuneTestModel.image(METRIC);
            changed.getContent()[VeAutotuneTestModel.SPARE_OFFSET] = 1;
            context.fireConfigImageChanged(changed);
            pane.refresh();
            // Fixed: neither table nor axis changed, and no setting uses that byte, so the samples stay.
            assertEquals("52.5 (2.5 s)", cell(pane, REAR, 1, 1));
        });
    }

    @Test
    void staleDataPausesCollectionUntilDataComesBack() throws Exception, IniParsingException {
        onPane((pane, context) -> {
            Map<String, Double> f = frame(METRIC, 2000, 50, 1.1, 1.1);
            collect(pane, f, VeAutotuneTestModel.FULL_FRAMES);
            pane.showFrame(Collections.emptyMap());
            assertTrue(pane.collect.isSelected());
            assertTrue(pane.collect.isEnabled(), "Pause stays available while waiting for data");
            assertEquals("Waiting for live data", pane.status.getText());
            // After lost data the engine needs SETTLE_SECONDS before it may learn again.
            int ticks = (int) Math.ceil(VeAutotuneEngine.SETTLE_SECONDS / VeAutotunePane.TEST_FRAME_SECONDS) + 1;
            for (int i = 0; i <= Math.max(VeAutotuneTestModel.FULL_FRAMES, ticks); i++) {
                pane.showFrame(f);
            }
            // Fixed: collecting resumes by itself once data comes back.
            assertTrue(pane.collect.isSelected());
            assertEquals("Collecting", pane.status.getText());
            assertEquals("52.5 (3.5 s)", cell(pane, REAR, 1, 1));
        });
    }

    @Test
    void hidingTheTabKeepsCollectionChosen() throws Exception, IniParsingException {
        onPane((pane, context) -> {
            Map<String, Double> f = frame(METRIC, 2000, 50, 1.1, 1.1);
            collect(pane, f, VeAutotuneTestModel.FULL_FRAMES);
            // The pane is not showing, so a SHOWING_CHANGED event is handled as "hidden".
            pane.dispatchEvent(new HierarchyEvent(pane, HierarchyEvent.HIERARCHY_CHANGED, pane, null,
                HierarchyEvent.SHOWING_CHANGED));
            // Fixed: no frames arrive while the tab is hidden; collecting goes on when it shows again.
            assertTrue(pane.collect.isSelected());
            assertEquals("52.5 (2.5 s)", cell(pane, REAR, 1, 1));
            for (int i = 0; i < 10; i++) {
                pane.showFrame(f);
            }
            assertEquals("Collecting", pane.status.getText());
            assertEquals("52.5 (3.0 s)", cell(pane, REAR, 1, 1));
        });
    }

    @Test
    void resetAsksFirstWhenThereIsMuchData() throws Exception, IniParsingException {
        onPane((pane, context) -> {
            List<String> asked = new ArrayList<>();
            boolean[] answer = {false};
            pane.resetConfirm = (parent, text) -> {
                asked.add(text);
                return answer[0];
            };
            collect(pane, frame(METRIC, 2000, 50, 1.1, 1.1), VeAutotuneTestModel.FULL_FRAMES);
            pane.collect.setSelected(false);
            AbstractButton reset = button(pane, "Reset data");
            assertNotNull(reset);
            // A few seconds of data go without asking.
            reset.doClick();
            assertTrue(asked.isEmpty());
            assertEquals("50.0", cell(pane, REAR, 1, 1));
            assertEquals("60.0", cell(pane, FRONT, 1, 1));
            // Fixed: more than 30 s of data is not discarded without asking.
            collect(pane, frame(METRIC, 2000, 50, 1.1, 1.1), 320);
            pane.collect.setSelected(false);
            String before = cell(pane, REAR, 1, 1);
            assertNotEquals("50.0", before);
            reset.doClick();
            assertEquals(java.util.Collections.singletonList(VeAutotunePane.RESET_QUESTION), asked);
            assertEquals(before, cell(pane, REAR, 1, 1), "No keeps the data");
            answer[0] = true;
            reset.doClick();
            assertEquals(2, asked.size());
            assertEquals("50.0", cell(pane, REAR, 1, 1));
            assertEquals("Collected data reset.", pane.dataState.getText());
        });
    }

    // Pane helpers

    /** Offline the pane never polls, so frames are fed the way refresh() would hand them over. */
    private static void collect(VeAutotunePane pane, Map<String, Double> frame, int count) {
        VeAutotuneTestModel.collect(pane, frame, count);
    }

    /** The readings line above a table preview. */
    private static String readings(VeAutotunePane pane, int tab) {
        return pane.readingsForUnitTest(tab);
    }

    private static AbstractButton button(Container root, String text) {
        for (Component child : root.getComponents()) {
            if (child instanceof AbstractButton && text.equals(((AbstractButton) child).getText())) {
                return (AbstractButton) child;
            }
            if (child instanceof Container) {
                AbstractButton found = button((Container) child, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Fixed defect (rear lean idle held for reversion): the bike's idle on the owner's default limits, the idle cell
     * 5 % lean in both cylinders, 20 frames a second, closed loop off (seed 96001). The rear's honest readings are
     * flagged as exhaust reversion often, and once held its idle cell ({@link VeCellProposal.Status#REVERSION_HELD})
     * got no fuel in 30 s. Below the warning rows the flag holds nothing back
     * ([tag:ve_reversion_below_warning_rows]): both idle cells get their fuel within 10 s.
     */
    @Test
    void theRearsLeanIdleCellWithFlaggedReadingsGetsItsFuel() throws IniParsingException {
        long seed = 96001;
        VeLiveDyno dyno = VeIdleHoldTest.bikeDyno(seed, 1.0526, 20, false);
        dyno.limit(VeLimits.DEFAULTS);
        double seconds = 30;
        VeIdleTrace trace = new VeIdleTrace(seed, 5 + seconds + 1, VeIdleTrace.RPM, VeIdleTrace.LOAD, 1);
        dyno.run(trace, 5);
        dyno.startLive();
        double start = dyno.time;
        double[] firstFuel = {Double.NaN, Double.NaN};
        dyno.onWrite = w -> {
            int c = (int) w[1];
            if ((int) w[2] == VeIdleHoldTest.IDLE_ROW && (int) w[3] == VeIdleHoldTest.IDLE_COL && w[5] > w[4]
                && Double.isNaN(firstFuel[c])) {
                firstFuel[c] = w[0] - start;
            }
        };
        dyno.run(trace, seconds);
        VeCellProposal rear = dyno.session.proposal(REAR, VeIdleHoldTest.IDLE_ROW, VeIdleHoldTest.IDLE_COL);
        String what = String.format(java.util.Locale.ROOT, "rear %s share %.2f error %+.2f %%, first fuel rear %.1f s "
                + "front %.1f s", rear.status, rear.reversionShare,
            dyno.cellError(REAR, VeIdleHoldTest.IDLE_ROW, VeIdleHoldTest.IDLE_COL) * 100, firstFuel[REAR],
            firstFuel[FRONT]);
        System.out.println(what);
        assertTrue(firstFuel[FRONT] < 10, what);
        assertTrue(firstFuel[REAR] < 10, what);
        assertNotEquals(VeCellProposal.Status.REVERSION_HELD, rear.status, what);
        assertEquals(0, rear.reversionShare, 1e-12, what);
        assertTrue(dyno.cellError(REAR, VeIdleHoldTest.IDLE_ROW, VeIdleHoldTest.IDLE_COL) * 100 > -5.0 + 0.05, what);
    }

    /**
     * Fixed defect (a lean high-load cell due by its weight waited for the point to hold still): rear 90 kPa / 2000 rpm
     * 10 % lean, 25 frames a second with the bike's MAP pulsation and modelled widebands, the owner's default limits
     * (seed 95024). The cell is due by its weight 1.4 s after it is reached; the point itself rarely holds still under
     * the pulsation, and the addition went out at 9.7 s. In a warning row the averaged point's hold counts for an
     * addition ([tag:ve_idle_average_hold]): it goes out no later than the worst first fuel of the 128 runs of a
     * 10 % lean 90 kPa arrival at 25 readings a second.
     */
    @Test
    void aLeanHighLoadCellDueByWeightGetsItsFuelAtTheAveragedHold() throws IniParsingException {
        long seed = 95024;
        int row = 3;
        int col = 1;
        int from = 3;
        VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> 1 + 0.1 * tent(rpm, load, row, col), 0.3);
        dyno.limit(VeLimits.DEFAULTS);
        dyno.pollHz = 25;
        dyno.modelWidebands();
        dyno.closedLoopDelay = 0;
        dyno.reversion = (c, time, rpm, load, reading) -> reading;
        java.util.Random random = new java.util.Random(seed * 104729 + 11);
        double[] noise = {0, Double.NaN};
        VeLiveDyno.Scenario path = t -> {
            double kpa = VeAutotuneTestModel.LOAD_BINS_KPA[row];
            double[] rpms = VeAutotuneTestModel.RPM_BINS;
            double rpm = t < 4 ? rpms[from] : t < 5 ? rpms[from] + (rpms[col] - rpms[from]) * (t - 4) : rpms[col];
            // MAP pulsation: white, now and then 4.5 times larger, plus a slow wander.
            double dt = Double.isNaN(noise[1]) ? 1 : t - noise[1];
            noise[1] = t;
            double al = Math.exp(-dt / 0.30);
            noise[0] = al * noise[0] + Math.sqrt(1 - al * al) * 0.012 * random.nextGaussian();
            double white = (random.nextDouble() < 0.18 ? 4.5 * 0.006 : 0.006) * random.nextGaussian();
            return new double[]{rpm, kpa * (1 + white + noise[0]), 20 + kpa / 2, 0};
        };
        dyno.run(path, 1);
        dyno.startLive();
        double due = Double.NaN;
        double written = Double.NaN;
        while (Double.isNaN(written) && dyno.time < 5 + 20) {
            double ve = dyno.tunes.get(REAR).ve.values[row][col];
            dyno.run(path, 0.1);
            VeCellProposal cell = dyno.session.proposal(REAR, row, col);
            if (Double.isNaN(due) && cell.newVe > cell.oldVe && cell.weight >= dyno.session.dueWeight(REAR, cell)) {
                due = dyno.time - 5;
            }
            if (dyno.tunes.get(REAR).ve.values[row][col] > ve) {
                written = dyno.time - 5;
            }
        }
        String what = String.format(java.util.Locale.ROOT, "due at %.1f s, written at %.1f s", due, written);
        System.out.println(what);
        assertEquals(1.4, due, 0.05, what);
        assertTrue(written <= WORST_HIGH_LOAD_FIRST_FUEL_SECONDS, what);
    }

    /**
     * The worst first fuel after arrival of a 10 % lean 90 kPa cell at 25 readings a second over 64 seeds and both
     * cylinders (128 runs) with the bike's MAP pulsation: 4.6 s (median 2.9 s, 9 in 10 within 4.0 s).
     */
    private static final double WORST_HIGH_LOAD_FIRST_FUEL_SECONDS = 4.6;

    /** 1 at the cell's breakpoints, falling to 0 at its neighbours'. */
    private static double tent(double rpm, double load, int row, int col) {
        double[] rpms = VeAutotuneTestModel.RPM_BINS;
        double[] loads = VeAutotuneTestModel.LOAD_BINS_KPA;
        double a = Math.max(0, 1 - Math.abs(rpm - rpms[col]) / (rpms[1] - rpms[0]));
        double b = Math.max(0, 1 - Math.abs(load - loads[row]) / (loads[row] - loads[row - 1]));
        return a * b;
    }
}
