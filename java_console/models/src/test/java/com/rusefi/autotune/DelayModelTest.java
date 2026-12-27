package com.rusefi.autotune;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** [tag:ve_delay_per_table] The delay model: the standard is the engine's delay as it always was, bit for bit. */
class DelayModelTest {
    private static final double[] RPMS = {Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, -100, 0, 399,
        400, 401, 600, 800, 1000, 1036.5, 1500, 2000, 2999.9, 3000, 4500, 6000, 7000, 9000};

    /** The engine's delay as the console computed it before each table had its own model. */
    private static double referenceDelay(double rpm) {
        return 0.080 + 1.5 * 120 / Math.max(Double.isFinite(rpm) ? rpm : 0, 400);
    }

    @Test
    void standardMatchesTheReferenceFormulaBitForBit() {
        for (double rpm : RPMS) {
            assertEquals(Double.doubleToLongBits(referenceDelay(rpm)), Double.doubleToLongBits(DelayModel.DEFAULT.delay(rpm)),
                "at " + rpm);
        }
        assertEquals(0.080, DelayModel.DEFAULT.fixed, 0);
        assertEquals(1.5, DelayModel.DEFAULT.cycles, 0);
    }

    @Test
    void standardLooksAheadOneTenthOfASecond() {
        assertEquals(0.10, DelayModel.DEFAULT.lookAhead(), 0);
    }

    @Test
    void theLookAheadIsTheResponsePlusAMarginAndNeverShorterThanTheStandard() {
        assertEquals(0.30, new DelayModel(0.28, 1.5, 0.25).lookAhead(), 1e-12);
        assertEquals(0.10, new DelayModel(0.28, 1.5, 0).lookAhead(), 0);
        assertEquals(0.10, new DelayModel(0.02, 0.5, 0.01).lookAhead(), 0);
    }

    @Test
    void theLongestIsFiveTimesTheStandard() {
        for (double rpm : RPMS) {
            assertEquals(5 * DelayModel.DEFAULT.delay(rpm), DelayModel.LONGEST.delay(rpm), 1e-12, "at " + rpm);
        }
        // At the RPM floor: 0.4 s + 7.5 cycles of 0.3 s.
        assertEquals(2.65, DelayModel.LONGEST.delay(0), 1e-12);
        assertEquals(0.30, DelayModel.LONGEST.lookAhead(), 1e-12);
    }

    @Test
    void boundsApplyAtBothEndsOfTheCycleTimeRange() {
        assertNull(DelayModel.allowed(DelayModel.DEFAULT));
        assertNull(DelayModel.allowed(DelayModel.LONGEST));
        assertNull(DelayModel.allowed(new DelayModel(0.05, 1.5, 0.05)));
        assertNotNull(DelayModel.allowed(new DelayModel(0.049, 1.6, 0.04)));
        assertNotNull(DelayModel.allowed(new DelayModel(0.08, 1.39, 0.05)));
        assertNotNull(DelayModel.allowed(new DelayModel(0.08, 9, 0.05)));
        assertNotNull(DelayModel.allowed(new DelayModel(0.41, 1, 0.05)));
    }

    @Test
    void invalidPartsAndResponsesLongerThanTheFixedDelayAreRejected() {
        for (double invalid : new double[]{-1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertNotNull(DelayModel.allowed(new DelayModel(invalid, 1.5, 0.05)));
            assertNotNull(DelayModel.allowed(new DelayModel(0.08, invalid, 0.05)));
            assertNotNull(DelayModel.allowed(new DelayModel(0.08, 1.5, invalid)));
        }
        assertNotNull(DelayModel.allowed(new DelayModel(0.08, 1.5, 0.081)));
    }

    @Test
    void onlySlowerSensorsExtendTheHoldAfterEvents() {
        assertEquals(0, DelayModel.DEFAULT.backHold());
        assertEquals(0, new DelayModel(0.08, 1.5, 0.02).backHold());
        assertEquals(0.15, new DelayModel(0.12, 1.5, 0.10).backHold(), 1e-12);
    }
}
