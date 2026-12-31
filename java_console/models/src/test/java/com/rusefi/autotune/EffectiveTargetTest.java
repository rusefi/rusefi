package com.rusefi.autotune;

import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/** Verifies how intake temperature and warm-up enrichment combine to shift the effective target. */
class EffectiveTargetTest {
    @Test
    void correctionsWithinHalfAPercentChangeNothing() {
        for (Enrichment neutral : new Enrichment[]{Enrichment.NONE, Enrichment.of(1, 1),
            Enrichment.of(1.004, 1), Enrichment.of(1, 0.996), Enrichment.of(1.002, 1.002)}) {
            assertFalse(neutral.shown(), neutral.total() + "");
            assertEquals("", neutral.origin("14.0"));
            assertEquals("", neutral.originShort("14.0"));
            assertEquals("", neutral.message(true, true));
            assertEquals("", neutral.startSentence());
        }
        assertTrue(Enrichment.of(1.006, 1).shown());
        assertTrue(Enrichment.of(1, 0.994).shown());
    }

    @Test
    void hotIntakeAirOnly() {
        Enrichment air = Enrichment.of(1.04, 1);
        assertEquals(14.0 / 1.04, air.effective(14.0), 1e-12);
        assertEquals("table 14.0, +4 % fuel for hot air", air.origin("14.0"));
        assertEquals("table 14.0, +4 % fuel", air.originShort("14.0"));
        assertEquals("The tune adds 4 % fuel for hot air. Live tuning keeps it: the mixture reads 4 % richer than the "
            + "target table.", air.message(false, true));
        assertEquals("The tune adds 4 % fuel for hot air. Live tuning keeps it: the mixture reads 4 % richer than the "
            + "target table, the ECU's correction about -4 %.", air.message(true, true));
        assertEquals("The tune adds 4 % fuel for hot air. Live tuning will keep it: the mixture will read 4 % richer "
            + "than the target table, the ECU's correction about -4 %.", air.message(true, false),
            "before live tuning starts");
        assertEquals("The tune adds 4 % fuel now for hot intake air; live tuning will keep this extra fuel, so the "
            + "mixture will read about 4 % richer than the target table.", air.startSentence());
    }

    @Test
    void warmUpOnly() {
        Enrichment warmUp = Enrichment.of(1, 1.06);
        assertEquals("table 0.95, +6 % fuel for warm-up", warmUp.origin("0.95"));
        assertEquals("The tune adds 6 % fuel for warm-up. Live tuning keeps it: the mixture reads 6 % richer than the "
            + "target table.", warmUp.message(false, true));
    }

    @Test
    void hotIntakeAirAndWarmUp() {
        Enrichment both = Enrichment.of(1.035, 1.02);
        assertEquals(1.035 * 1.02, both.total(), 1e-12);
        assertEquals("table 14.0, +5.6 % fuel for hot air and warm-up", both.origin("14.0"));
        assertEquals("The tune adds 5.6 % fuel for hot air and warm-up. Live tuning keeps it: the mixture reads 5.6 % "
            + "richer than the target table, the ECU's correction about -5.6 %.", both.message(true, true));
        assertEquals("The tune adds 5.6 % fuel now for hot intake air and warm-up; live tuning will keep this extra "
            + "fuel, so the mixture will read about 5.6 % richer than the target table.", both.startSentence());
        assertEquals("IAT correction 1.035 (+3.5 %), CLT correction 1.020 (+2 %): live tuning aims at the target / "
            + "1.056.", both.details());
    }

    @Test
    void lessFuelIsSaidAsLessFuel() {
        Enrichment cool = Enrichment.of(0.97, 1);
        assertEquals("table 14.0, -3 % fuel for cool air", cool.origin("14.0"));
        assertEquals("The tune takes 3 % fuel out for cool air. Live tuning keeps that cut: the mixture reads 3 % "
            + "leaner than the target table, the ECU's correction about +3 %.", cool.message(true, true));
    }

    @Test
    void partsThatPullOppositeWaysAreNotCalledHotOrWarmUp() {
        Enrichment mixed = Enrichment.of(1.06, 0.97);
        assertEquals("table 14.0, +2.8 % fuel for air and coolant", mixed.origin("14.0"));
        assertTrue(mixed.message(false, true).startsWith("The tune adds 2.8 % fuel for air and coolant."),
            mixed.message(false, true));
        assertTrue(mixed.startSentence().startsWith("The tune adds 2.8 % fuel now for intake air and coolant "
            + "temperature;"), mixed.startSentence());
        assertEquals("table 14.0, -3.1 % fuel for air and coolant", Enrichment.of(0.95, 1.02).origin("14.0"));
    }

    @Test
    void aShareThatRoundsToNothingHasNoMinusSign() {
        assertEquals("+0 %", Enrichment.percent(0.9996));
        assertEquals("+0 %", Enrichment.percent(1.0004));
        assertEquals("-0.1 %", Enrichment.percent(0.999));
        assertTrue(Enrichment.of(1.04, 0.9996).details().contains("CLT correction 1.000 (+0 %)"));
    }

    @Test
    void aMissingOrUnusableChannelCountsAsNoCorrection() {
        Map<String, Double> frame = new java.util.HashMap<>();
        Enrichment undeclared = Enrichment.of(frame, null, null);
        assertFalse(undeclared.shown());
        assertFalse(undeclared.known);
        assertEquals("The INI has no IAT or CLT fuel correction channel: live tuning aims at the target table.",
            undeclared.details());
        frame.put("running_intakeTemperatureCoefficient", Double.NaN);
        frame.put("running_coolantTemperatureCoefficient", 0.0);
        assertFalse(Enrichment.of(frame, "running_intakeTemperatureCoefficient",
            "running_coolantTemperatureCoefficient").shown());
    }

    // ---- no flicker at the threshold ----

    @Test
    void theShownStateHasHysteresisAndTheNumbersHoldStill() {
        Enrichment shown = Enrichment.NONE;
        shown = shown.next(Enrichment.of(1.004, 1));
        assertFalse(shown.shown(), "0.4 % is not shown");
        shown = shown.next(Enrichment.of(1.006, 1));
        assertTrue(shown.shown());
        String message = shown.message(false, true);
        for (int i = 0; i < 50; i++) {
            shown = shown.next(Enrichment.of(i % 2 == 0 ? 1.004 : 1.006, 1));
            assertTrue(shown.shown(), "once shown it stays above " + Enrichment.HIDE_BELOW);
            assertEquals(message, shown.message(false, true), "the number holds still");
        }
        shown = shown.next(Enrichment.of(1.002, 1));
        assertFalse(shown.shown(), "below " + Enrichment.HIDE_BELOW + " it goes");

        // Near a rounding edge the shown number does not jump back and forth.
        shown = Enrichment.NONE.next(Enrichment.of(1.04449, 1));
        String origin = shown.origin("14.0");
        for (int i = 0; i < 50; i++) {
            shown = shown.next(Enrichment.of(i % 2 == 0 ? 1.04451 : 1.04449, 1));
            assertEquals(origin, shown.origin("14.0"));
        }
        // A real change does show.
        assertEquals("table 14.0, +5 % fuel for hot air", shown.next(Enrichment.of(1.05, 1)).origin("14.0"));
    }
}
