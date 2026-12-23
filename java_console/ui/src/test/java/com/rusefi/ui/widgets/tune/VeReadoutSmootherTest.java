package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The calmed read-out of a cylinder card's big AFR or lambda number: counted in seconds, so the same at 9.2 and at 25
 * readings a second; fresh after a gap, a missing reading or a unit change; Off shows every reading as it comes.
 */
class VeReadoutSmootherTest {
    private static final double[] RATES = {9.2, 25};

    private static String shown(VeReadoutSmoother smoother, double raw) {
        double value = smoother.shown(raw);
        return String.format(Locale.ROOT, value > 3 ? "%.1f" : "%.2f", value);
    }

    /** Readings that swing 13.0 / 13.8 by turns: the number settles in the middle and stays there. */
    @Test
    void alternatingReadingsStayCalmAtBothRates() {
        for (VeReadoutSmoother.Mode mode : new VeReadoutSmoother.Mode[]{VeReadoutSmoother.Mode.NORMAL,
            VeReadoutSmoother.Mode.STRONG}) {
            for (double rate : RATES) {
                VeReadoutSmoother smoother = new VeReadoutSmoother(mode);
                TreeSet<String> seen = new TreeSet<>();
                int changes = 0;
                String last = null;
                int n = (int) Math.round(10 * rate);
                for (int i = 0; i < n; i++) {
                    double time = i / rate;
                    double raw = i % 2 == 0 ? 13.0 : 13.8;
                    smoother.add(time, raw);
                    if (time >= 2) {
                        String now = shown(smoother, raw);
                        seen.add(now);
                        if (last != null && !last.equals(now)) {
                            changes++;
                        }
                        last = now;
                    }
                }
                assertEquals("[13.4]", seen.toString(), mode + " at " + rate + "/s");
                assertEquals(0, changes, mode + " at " + rate + "/s");
            }
        }
    }

    /** The same in lambda: 0.88 / 0.94 by turns reads 0.91. */
    @Test
    void alternatingLambdaStaysCalm() {
        for (double rate : RATES) {
            VeReadoutSmoother smoother = new VeReadoutSmoother(VeReadoutSmoother.Mode.NORMAL);
            TreeSet<String> seen = new TreeSet<>();
            for (int i = 0; i < 10 * rate; i++) {
                double raw = i % 2 == 0 ? 0.88 : 0.94;
                smoother.add(i / rate, raw);
                if (i / rate >= 2) {
                    seen.add(shown(smoother, raw));
                }
            }
            assertEquals("[0.91]", seen.toString(), rate + "/s");
        }
    }

    /** Seconds from a step 13.0 -> 14.0 until the number reads 13.9 or more, the worst over the step's phase. */
    private static double stepSeconds(VeReadoutSmoother.Mode mode, double rate) {
        double worst = 0;
        for (int phase = 0; phase < 10; phase++) {
            VeReadoutSmoother smoother = new VeReadoutSmoother(mode);
            double step = 5 + phase * 0.01;
            double seen = Double.NaN;
            for (int i = 0; i < 10 * rate && Double.isNaN(seen); i++) {
                double time = i / rate;
                double raw = time >= step ? 14.0 : 13.0;
                smoother.add(time, raw);
                if (time >= step && smoother.shown(raw) >= 13.9 - 1e-9) {
                    seen = time - step;
                }
            }
            assertFalse(Double.isNaN(seen), "the step shows");
            worst = Math.max(worst, seen);
        }
        return worst;
    }

    /** Measured on the owner's logs: Normal shows 90 % of a step within 0.65 s, Strong within 0.87 s. */
    @Test
    void aStepShowsWithinTheMeasuredTime() {
        for (double rate : RATES) {
            assertTrue(stepSeconds(VeReadoutSmoother.Mode.NORMAL, rate) <= 0.7, "Normal at " + rate + "/s: "
                + stepSeconds(VeReadoutSmoother.Mode.NORMAL, rate));
            assertTrue(stepSeconds(VeReadoutSmoother.Mode.STRONG, rate) <= 0.9, "Strong at " + rate + "/s: "
                + stepSeconds(VeReadoutSmoother.Mode.STRONG, rate));
        }
    }

    /** A cylinder 10 % leaner for one second: half of it shows within half a second, and at least 90 % of its peak. */
    @Test
    void aOneSecondLeanExcursionShows() {
        for (double rate : RATES) {
            VeReadoutSmoother smoother = new VeReadoutSmoother(VeReadoutSmoother.Mode.NORMAL);
            double half = Double.NaN;
            double peak = 0;
            for (int i = 0; i < 10 * rate; i++) {
                double time = i / rate;
                boolean lean = time >= 5 && time < 6;
                // Some scatter, as the logs have it.
                double raw = (lean ? 14.3 : 13.0) + (i % 2 == 0 ? 0.1 : -0.1);
                smoother.add(time, raw);
                double excursion = smoother.shown(raw) - 13.0;
                if (time >= 5 && time < 7) {
                    peak = Math.max(peak, excursion);
                    if (Double.isNaN(half) && excursion >= 0.65 - 1e-9) {
                        half = time - 5;
                    }
                }
            }
            assertTrue(half <= 0.5, rate + "/s: half after " + half);
            assertTrue(peak >= 0.9 * 1.3 - 1e-9, rate + "/s: peak " + peak);
        }
    }

    private static VeReadoutSmoother settledAt13() {
        VeReadoutSmoother smoother = new VeReadoutSmoother(VeReadoutSmoother.Mode.NORMAL);
        for (int i = 0; i < 30; i++) {
            smoother.add(i * 0.1, 13.0);
        }
        return smoother;
    }

    /** After more than a second without readings the next one shows as it is; within a second it does not. */
    @Test
    void aGapOfMoreThanASecondStartsFresh() {
        VeReadoutSmoother smoother = settledAt13();
        smoother.add(2.9 + 1.01, 14.5);
        assertEquals(14.5, smoother.shown(14.5), 1e-9);

        smoother = settledAt13();
        smoother.add(2.9 + 0.3, 14.5);
        assertTrue(smoother.shown(14.5) < 14.0, "a shorter pause goes on from the readings before: "
            + smoother.shown(14.5));
    }

    /** A missing reading, a reset (Start, a reconnect, a reading not ready) and a unit change start fresh. */
    @Test
    void aMissingReadingAResetAndAUnitChangeStartFresh() {
        VeReadoutSmoother smoother = settledAt13();
        smoother.add(3.0, Double.NaN);
        assertEquals(14.7, smoother.shown(14.7), 1e-9, "nothing to show: the raw value");
        smoother.add(3.1, 14.5);
        assertEquals(14.5, smoother.shown(14.5), 1e-9);

        smoother = settledAt13();
        smoother.reset();
        smoother.add(3.0, 14.5);
        assertEquals(14.5, smoother.shown(14.5), 1e-9);

        smoother = settledAt13();
        smoother.add(3.0, 0.92);
        assertEquals(0.92, smoother.shown(0.92), 1e-9, "AFR to lambda");
    }

    /** Off: every reading as it comes, digit for digit. */
    @Test
    void offReturnsEachRawValue() {
        VeReadoutSmoother smoother = new VeReadoutSmoother(VeReadoutSmoother.Mode.OFF);
        for (int i = 0; i < 50; i++) {
            double raw = 13.0 + (i % 7) * 0.137;
            smoother.add(i * 0.1, raw);
            assertEquals(raw, smoother.shown(raw), 0.0);
        }
    }

    /** A new choice starts fresh; Off then shows the raw value at once. */
    @Test
    void aNewChoiceStartsFresh() {
        VeReadoutSmoother smoother = settledAt13();
        smoother.setMode(VeReadoutSmoother.Mode.STRONG);
        assertEquals(VeReadoutSmoother.Mode.STRONG, smoother.mode());
        smoother.add(3.0, 14.5);
        assertEquals(14.5, smoother.shown(14.5), 1e-9);
        smoother.setMode(VeReadoutSmoother.Mode.OFF);
        assertEquals(15.1, smoother.shown(15.1), 0.0);
    }

    /** The stored choice: Normal unless it says off or strong. */
    @Test
    void theStoredChoiceReadsBack() {
        assertEquals(VeReadoutSmoother.Mode.NORMAL, VeReadoutSmoother.Mode.of(null));
        assertEquals(VeReadoutSmoother.Mode.NORMAL, VeReadoutSmoother.Mode.of("damaged"));
        for (VeReadoutSmoother.Mode mode : VeReadoutSmoother.Mode.values()) {
            assertEquals(mode, VeReadoutSmoother.Mode.of(mode.stored()));
            assertEquals(mode, VeReadoutSmoother.Mode.of(" " + mode.stored().toUpperCase(Locale.ROOT) + " "));
        }
        assertEquals("Off", VeReadoutSmoother.Mode.OFF.toString());
        assertEquals("Normal", VeReadoutSmoother.Mode.NORMAL.toString());
        assertEquals("Strong", VeReadoutSmoother.Mode.STRONG.toString());
    }
}
