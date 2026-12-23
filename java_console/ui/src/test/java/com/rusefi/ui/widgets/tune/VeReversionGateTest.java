package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;
import java.util.function.IntToDoubleFunction;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/** Exhaust reversion: false lean readings are held, real lean cells are corrected. */
class VeReversionGateTest {
    private static final boolean METRIC = true;
    private static final double HZ = 100;
    private static final double RPM = 3000;
    /** High vacuum at 3000 rpm: inside the decel / coast prone zone, still on the table (row 0). */
    private static final double COAST_KPA = 25;
    private static final double CRUISE_KPA = 70;
    private static final int COAST_ROW = 0;
    private static final int CRUISE_ROW = 2;
    private static final int COLUMN = 2;

    private static final class Ride {
        final VeAutotune rear;
        final VeAutotune front;
        final VeAutotuneEngine engine;
        final boolean metric;

        Ride(IniFileModel ini) {
            this(ini, METRIC);
        }

        Ride(IniFileModel ini, boolean metric) {
            this.metric = metric;
            rear = VeOldLimits.tune(new VeAutotune(ini, VeAutotuneTestModel.image(metric),
                ini.getVeAnalyzeMaps().get(0)));
            front = VeOldLimits.tune(new VeAutotune(ini, VeAutotuneTestModel.image(metric),
                ini.getVeAnalyzeMaps().get(1)));
            engine = new VeAutotuneEngine(ini, Arrays.asList(rear, front));
        }

        /** Eight steady seconds at one operating point; lambdas per frame index, already as the sensors read them. */
        Ride run(double load, IntToDoubleFunction rearLambda, IntToDoubleFunction frontLambda, double rearEgo) {
            for (int i = 0; i <= 8 * HZ; i++) {
                Map<String, Double> f = frame(metric, RPM, load, rearLambda.applyAsDouble(i), frontLambda.applyAsDouble(i));
                f.put("Gego", rearEgo);
                f.put("egoCorrectionForVeAnalyze", rearEgo);
                engine.add(new VeAutotuneFrame(i / HZ, f, true, true));
            }
            engine.finish();
            return this;
        }

        double reversionSeconds(VeAutotune tune) {
            return tune.rejectSeconds[VeRejectReason.REVERSION.ordinal()];
        }
    }

    private static Ride hd81() throws IniParsingException {
        return new Ride(VeAutotuneTestModel.ini());
    }

    /** Lean with sensor chatter: neighbouring readings 0.08 apart. */
    private static IntToDoubleFunction chattering(double lambda) {
        return i -> lambda + (i % 2 == 0 ? 0.04 : -0.04);
    }

    /** Lean and steady: a little sensor noise only. */
    private static IntToDoubleFunction steady(double lambda) {
        return i -> lambda + 0.002 * Math.sin(i * 0.7);
    }

    /**
     * The gate flags a false lean reading at high vacuum. Below the warning rows the flag holds nothing back
     * ([tag:ve_reversion_below_warning_rows]): the readings are learned, and the cell tells that they looked like
     * reversion.
     */
    @Test
    void falseLeanAtHighVacuumIsFlagged() throws IniParsingException {
        Ride ride = hd81().run(COAST_KPA, chattering(1.15), steady(1.0), 100);
        VeCellProposal rear = ride.rear.proposal(COAST_ROW, COLUMN);
        assertNotEquals(VeCellProposal.Status.REVERSION_HELD, rear.status);
        assertTrue(VeAutotune.addsFuel(rear), rear.status + " " + rear.newVe);
        assertEquals(0, rear.reversionShare, 1e-9);
        assertTrue(ride.rear.flaggedShare(COAST_ROW, COLUMN) > 0.75, "flagged " + ride.rear.flaggedShare(COAST_ROW,
            COLUMN));
        assertEquals(0, ride.reversionSeconds(ride.rear), 1e-9);
        // Learned, not set aside: the rear has the data to be applied.
        assertTrue(ride.rear.ready());
        // The other cylinder reads right and is learned.
        assertEquals(0, ride.reversionSeconds(ride.front), 1e-9);
        assertEquals(0, ride.front.flaggedShare(COAST_ROW, COLUMN), 1e-9);
        assertEquals(1.0, ride.front.proposal(COAST_ROW, COLUMN).factor, 0.003);
        VeReversionGate gate = ride.engine.reversion[0];
        assertTrue(gate.evidence[VeReversionGate.Evidence.NOISY.ordinal()] > 0);
        assertTrue(gate.evidence[VeReversionGate.Evidence.PRONE.ordinal()] > 0);
    }

    @Test
    void zonesCompareKpaWhateverUnitsAreShown() throws IniParsingException {
        Ride ride = new Ride(VeAutotuneTestModel.ini(), false).run(COAST_KPA, chattering(1.15), steady(1.0), 100);
        assertTrue(ride.rear.flaggedShare(COAST_ROW, COLUMN) > 0.75, "flagged " + ride.rear.flaggedShare(COAST_ROW,
            COLUMN));
        assertEquals(COAST_KPA, ride.front.storedLoad(frame(false, RPM, COAST_KPA, 1, 1)), 1e-9);
        assertEquals(COAST_KPA, ride.rear.storedLoad(frame(false, RPM, COAST_KPA, 1, 1)), 1e-9);
    }

    @Test
    void trulyLeanCellOutsideTheZonesIsCorrected() throws IniParsingException {
        Ride ride = hd81().run(CRUISE_KPA, steady(1.15), steady(1.0), 100);
        assertEquals(0, ride.reversionSeconds(ride.rear), 1e-9);
        VeCellProposal rear = ride.rear.proposal(CRUISE_ROW, COLUMN);
        assertEquals(VeCellProposal.Status.LIMITED, rear.status);
        assertEquals(52.5, rear.newVe, 1e-9);
    }

    @Test
    void trulyLeanCellInsideAZoneWithoutOtherEvidenceIsCorrected() throws IniParsingException {
        // Lean and prone is one piece of support; it takes two (or an impossible VE ratio), as in the reference.
        Ride ride = hd81().run(COAST_KPA, steady(1.15), steady(1.0), 100);
        assertEquals(0, ride.reversionSeconds(ride.rear), 1e-9);
        assertEquals(52.5, ride.rear.proposal(COAST_ROW, COLUMN).newVe, 1e-9);
    }

    @Test
    void closedLoopAtItsLimitIsEvidence() throws IniParsingException {
        // Without stft_* settings the add limit is 25 %. The closed loop sits there and the reading is still lean.
        Ride railed = hd81().run(COAST_KPA, steady(1.08), steady(1.0), 125);
        assertTrue(railed.rear.flaggedShare(COAST_ROW, COLUMN) > 0.75, "flagged " + railed.rear.flaggedShare(COAST_ROW,
            COLUMN));
        assertTrue(railed.engine.reversion[0].evidence[VeReversionGate.Evidence.RAIL.ordinal()] > 0);
        // Still adding but below the limit: the closed loop answers, so the lean cell is corrected.
        Ride answering = hd81().run(COAST_KPA, steady(1.08), steady(1.0), 115);
        assertEquals(0, answering.rear.flaggedShare(COAST_ROW, COLUMN), 1e-9);
        assertEquals(0, answering.reversionSeconds(answering.rear), 1e-9);
        assertEquals(1.08 * 1.15, answering.rear.proposal(COAST_ROW, COLUMN).factor, 0.003);
    }

    @Test
    void impossibleVeNextToTheOtherCylinderIsFlaggedAnywhere() throws IniParsingException {
        // Rear implied VE 50 x 1.40 = 70 against front 60 x 0.86 = 51.6: 1.36 times, more than 1.30.
        Ride ride = hd81().run(CRUISE_KPA, steady(1.40), steady(0.86), 100);
        assertTrue(ride.rear.flaggedShare(CRUISE_ROW, COLUMN) > 0.75, "flagged " + ride.rear.flaggedShare(CRUISE_ROW,
            COLUMN));
        assertTrue(ride.engine.reversion[0].evidence[VeReversionGate.Evidence.IMPLAUSIBLE.ordinal()] > 0);
        assertEquals(0, ride.front.flaggedShare(CRUISE_ROW, COLUMN), 1e-9);
        assertEquals(0, ride.reversionSeconds(ride.front), 1e-9);
        assertTrue(ride.front.proposal(CRUISE_ROW, COLUMN).changes());
    }

    @Test
    void otherBoardsDoNotCheckReversion() throws IniParsingException {
        Ride ride = new Ride(VeAutotuneTestModel.ini("rusEFI master.2026.12.15.uaefi.test", true))
            .run(COAST_KPA, chattering(1.15), steady(1.0), 100);
        assertNull(ride.engine.reversion);
        assertEquals(0, ride.reversionSeconds(ride.rear), 1e-9);
        assertEquals(52.5, ride.rear.proposal(COAST_ROW, COLUMN).newVe, 1e-9);
    }

    // The gate on its own: one sample per frame, decided with the reading at the same frame.

    private static VeReversionGate gate(double step, double[] lambda, double load) {
        VeReversionGate gate = new VeReversionGate(new VeReversionGate.Rails(0, 0, 1000, new double[]{0, 0, 0, 25}));
        gate.setStep(step);
        for (double value : lambda) {
            gate.add(value, 1.0, RPM, load);
        }
        return gate;
    }

    private static boolean[] decide(VeReversionGate gate, double factor, double ratio) {
        int n = gate.size();
        for (int i = 0; i < n; i++) {
            gate.decide(i, factor, ratio, true, i, i, i);
        }
        boolean[] flags = new boolean[n];
        for (int i = 0; i < n; i++) {
            flags[i] = gate.flagged(i);
        }
        return flags;
    }

    @Test
    void leanSpikeIsAPulseOnlyWhereReversionIsLikely() {
        double[] lambda = new double[60];
        Arrays.fill(lambda, 1.0);
        for (int i = 0; i < lambda.length; i++) {
            lambda[i] += 0.001 * Math.sin(i);
        }
        lambda[30] = 1.3;
        boolean[] prone = decide(gate(0.04, lambda, COAST_KPA), 1.0, 1.0);
        for (int i = 0; i < prone.length; i++) {
            assertEquals(i == 30, prone[i], "sample " + i);
        }
        boolean[] cruise = decide(gate(0.04, lambda, CRUISE_KPA), 1.0, 1.0);
        for (boolean flag : cruise) {
            assertFalse(flag);
        }
    }

    @Test
    void persistentEvidenceWidensBySameTimeAtAnyRate() {
        for (double step : new double[]{0.04, 0.01}) {
            int n = (int) Math.round(2.4 / step);
            double[] lambda = new double[n];
            Arrays.fill(lambda, 1.0);
            VeReversionGate gate = gate(step, lambda, CRUISE_KPA);
            int middle = n / 2;
            for (int i = 0; i < n; i++) {
                // Only the middle sample has an impossible VE ratio.
                gate.decide(i, 1.0, i == middle ? 1.5 : 1.0, true, i, i, i);
            }
            int flagged = 0;
            for (int i = 0; i < n; i++) {
                flagged += gate.flagged(i) ? 1 : 0;
            }
            // 2 samples either side at 25 Hz is 0.08 s either side at any rate.
            assertEquals(0.08, (flagged - 1) / 2 * step, 1e-9, "step " + step);
        }
    }

    @Test
    void chatterIsTheMedianChangeBetweenNeighbours() {
        double[] lambda = new double[40];
        for (int i = 0; i < lambda.length; i++) {
            lambda[i] = 1.0 + (i % 2 == 0 ? 0.02 : -0.02);
        }
        VeReversionGate gate = gate(0.04, lambda, CRUISE_KPA);
        assertEquals(0.04, gate.noise(20), 1e-12);
        // The first sample has no change; with 3 of 7 neighbours missing too few are left.
        assertTrue(Double.isNaN(gate.noise(0)));
        assertEquals(0.04, gate.noise(1), 1e-12);
    }

    @Test
    void windowsCoverTheSameTimeAtAnyRate() {
        VeReversionGate gate = gate(0.04, new double[0], CRUISE_KPA);
        assertEquals(1, gate.rateFactor(), 1e-12);
        assertEquals(7, gate.window(VeReversionGate.SPIKE_WINDOW));
        assertEquals(2, gate.dilation());
        gate.setStep(0.041);
        assertEquals(1, gate.rateFactor(), 1e-12);
        gate.setStep(0.005);
        assertEquals(57, gate.window(VeReversionGate.SPIKE_WINDOW));
        assertEquals(16, gate.dilation());
        gate.setStep(0.1);
        assertEquals(3, gate.window(VeReversionGate.SPIKE_WINDOW));
        assertEquals(1, gate.dilation());
    }

    @Test
    void railFollowsTheClosedLoopRegion() {
        VeReversionGate.Rails rails = new VeReversionGate.Rails(1500, 30, 80, new double[]{10, 0, 15, 20});
        assertEquals(1.10, rails.rail(1000, 50), 1e-12);
        assertTrue(Double.isNaN(rails.rail(3000, 20)));
        assertEquals(1.15, rails.rail(3000, 90), 1e-12);
        assertEquals(1.20, rails.rail(3000, 50), 1e-12);
    }

    @Test
    void proneZonesAreInclusive() {
        assertTrue(VeReversionGate.prone(1400, 28));
        assertFalse(VeReversionGate.prone(1399, 28));
        assertFalse(VeReversionGate.prone(3000, 28.1));
        assertTrue(VeReversionGate.prone(1300, 50));
        assertFalse(VeReversionGate.prone(1301, 50));
        assertFalse(VeReversionGate.prone(1000, 49.9));
    }
}
