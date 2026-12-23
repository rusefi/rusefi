package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** [tag:ve_delay_per_table] The delay model: the standard is the engine's delay as it always was, bit for bit. */
class VeDelayModelTest {
    private static final double[] RPMS = {Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, -100, 0, 399,
        400, 401, 600, 800, 1000, 1036.5, 1500, 2000, 2999.9, 3000, 4500, 6000, 7000, 9000};

    /** The engine's delay as the console computed it before each table had its own model. */
    private static double before(double rpm) {
        return 0.080 + 1.5 * 120 / Math.max(Double.isFinite(rpm) ? rpm : 0, 400);
    }

    @Test
    void theStandardIsTheDelayOfBeforeBitForBit() {
        for (double rpm : RPMS) {
            assertEquals(Double.doubleToLongBits(before(rpm)), Double.doubleToLongBits(VeDelayModel.DEFAULT.delay(rpm)),
                "at " + rpm);
            assertEquals(Double.doubleToLongBits(before(rpm)), Double.doubleToLongBits(VeAutotuneEngine.delay(rpm)),
                "at " + rpm);
        }
        assertEquals(0.080, VeDelayModel.DEFAULT.fixed, 0);
        assertEquals(1.5, VeDelayModel.DEFAULT.cycles, 0);
    }

    @Test
    void theStandardLooksAheadExactlyAsFarAsBefore() {
        assertEquals(VeAutotuneEngine.LEAD_SECONDS, VeDelayModel.DEFAULT.lookAhead(), 0);
        assertEquals(VeAutotuneEngine.STEADY_BEFORE, VeDelayModel.DEFAULT.lookAhead(), 0);
        assertEquals(0.10, VeDelayModel.DEFAULT.lookAhead(), 0);
    }

    @Test
    void theLookAheadIsTheResponsePlusAMarginAndNeverShorterThanTheStandard() {
        assertEquals(0.30, new VeDelayModel(0.28, 1.5, 0.25).lookAhead(), 1e-12);
        assertEquals(0.10, new VeDelayModel(0.28, 1.5, 0).lookAhead(), 0);
        assertEquals(0.10, new VeDelayModel(0.02, 0.5, 0.01).lookAhead(), 0);
    }

    @Test
    void theLongestIsFiveTimesTheStandard() {
        for (double rpm : RPMS) {
            assertEquals(5 * VeDelayModel.DEFAULT.delay(rpm), VeDelayModel.LONGEST.delay(rpm), 1e-12, "at " + rpm);
        }
        // At the RPM floor: 0.4 s + 7.5 cycles of 0.3 s.
        assertEquals(2.65, VeDelayModel.LONGEST.delay(0), 1e-12);
        assertEquals(0.30, VeDelayModel.LONGEST.lookAhead(), 1e-12);
    }
}
