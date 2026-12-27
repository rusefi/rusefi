package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The calmed read-out of a cylinder card's big AFR or lambda number: counted in seconds, so the same at 9.2 and at 25
 * readings a second; fresh once the window ran empty and after a unit change; Off shows every reading as it comes.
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

    /** Without a reading for the window's length the next one shows as it is; after a shorter pause it does not. */
    @Test
    void aGapAsLongAsTheWindowStartsFresh() {
        VeReadoutSmoother smoother = settledAt13();
        smoother.add(2.9 + 1.01, 14.5);
        assertEquals(14.5, smoother.shown(14.5), 1e-9);

        smoother = settledAt13();
        smoother.add(2.9 + 0.3, 14.5);
        assertTrue(smoother.shown(14.5) < 14.0, "a shorter pause goes on from the readings before: "
            + smoother.shown(14.5));
    }

    /** Missing readings for the window's length, a reset (Start, a reconnect) and a unit change start fresh. */
    @Test
    void missingReadingsForTheWindowAResetAndAUnitChangeStartFresh() {
        VeReadoutSmoother smoother = settledAt13();
        for (int i = 0; i < 6; i++) {
            smoother.add(3.0 + i * 0.1, Double.NaN);
        }
        smoother.add(3.6, 14.5);
        assertEquals(14.5, smoother.shown(14.5), 1e-9);

        smoother = settledAt13();
        smoother.reset();
        assertEquals(14.7, smoother.shown(14.7), 1e-9, "nothing to show: the raw value");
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

    /** The rounded median of the pairwise means of these readings, as the card would show their middle. */
    private static double roundedMiddle(java.util.List<Double> readings, boolean afr) {
        java.util.List<Double> pairs = new java.util.ArrayList<>();
        for (int i = 0; i < readings.size(); i++) {
            for (int j = i; j < readings.size(); j++) {
                pairs.add((readings.get(i) + readings.get(j)) / 2);
            }
        }
        java.util.Collections.sort(pairs);
        int n = pairs.size();
        double middle = n % 2 == 1 ? pairs.get(n / 2) : (pairs.get(n / 2 - 1) + pairs.get(n / 2)) / 2;
        return java.math.BigDecimal.valueOf(middle).setScale(afr ? 1 : 2, java.math.RoundingMode.HALF_UP)
            .doubleValue();
    }

    /**
     * One raw reading is not held: one 16.0 right after a missing reading does not reach the card, and after readings
     * missing for the window's length it leaves the card as soon as the readings are back at 13, Normal and Strong.
     */
    @Test
    void oneReadingAfterMissingOnesIsNotHeld() {
        for (VeReadoutSmoother.Mode mode : new VeReadoutSmoother.Mode[]{VeReadoutSmoother.Mode.NORMAL,
            VeReadoutSmoother.Mode.STRONG}) {
            for (boolean empty : new boolean[]{false, true}) {
                VeReadoutSmoother smoother = new VeReadoutSmoother(mode);
                int i = 0;
                for (; i < 60; i++) {
                    smoother.add(i / 20.0, i % 2 == 0 ? 13.1 : 12.9);
                }
                int missing = empty ? (int) Math.round(mode.windowSeconds * 20) : 1;
                for (int k = 0; k < missing; k++) {
                    smoother.add(i++ / 20.0, Double.NaN);
                }
                double spike = i / 20.0;
                smoother.add(i++ / 20.0, 16.0);
                String at = mode + ", " + missing + " missing";
                if (empty) {
                    assertEquals(16.0, smoother.shown(16.0), 1e-9, at + ": the first reading after them");
                } else {
                    assertTrue(smoother.shown(16.0) < 13.5, at + ": " + smoother.shown(16.0));
                }
                double worst = 0;
                for (; i / 20.0 < spike + 0.6; i++) {
                    double raw = i % 2 == 0 ? 13.1 : 12.9;
                    smoother.add(i / 20.0, raw);
                    if (i / 20.0 >= spike + 0.25 - 1e-9) {
                        worst = Math.max(worst, smoother.shown(raw));
                    }
                }
                assertTrue(worst < 13.5, at + ": 0.25 s after the one 16.0 the card shows " + worst);
            }
        }
    }

    /** {time, value} of a reading. */
    private interface Readings {
        double[] at(int i, java.util.Random noise);
    }

    /** Changes a second of the number, from ten minutes of readings 20 times a second. */
    private static double changesPerSecond(VeReadoutSmoother.Mode mode, Readings readings) {
        VeReadoutSmoother smoother = new VeReadoutSmoother(mode);
        java.util.Random noise = new java.util.Random(7);
        String last = null;
        int changes = 0;
        int n = 12000;
        for (int i = 0; i < n; i++) {
            double[] reading = readings.at(i, noise);
            smoother.add(reading[0], reading[1]);
            if (Double.isNaN(reading[1])) {
                continue;
            }
            String now = shown(smoother, reading[1]);
            if (i > 60) {
                if (last != null && !now.equals(last)) {
                    changes++;
                }
                last = now;
            }
        }
        return changes / (n / 20.0 - 3);
    }

    /**
     * [tag:ve_readout_smoothing] A single missing reading and a small step back in time leave the number calm:
     * readings of 14.0 +- 0.3 change it about twice a second at Normal, as without them.
     */
    @Test
    void aMissingReadingAndASmallStepBackInTimeKeepTheNumberCalm() {
        Readings every8th = (i, r) -> new double[]{i / 20.0,
            i % 8 == 7 ? Double.NaN : 14.0 + r.nextGaussian() * 0.3};
        Readings every40th = (i, r) -> new double[]{i / 20.0,
            i % 40 == 39 ? Double.NaN : 14.0 + r.nextGaussian() * 0.3};
        Readings older = (i, r) -> new double[]{i % 8 == 7 ? (i - 1) / 20.0 - 0.001 : i / 20.0,
            14.0 + r.nextGaussian() * 0.3};
        VeReadoutSmoother.Mode normal = VeReadoutSmoother.Mode.NORMAL;
        VeReadoutSmoother.Mode strong = VeReadoutSmoother.Mode.STRONG;
        double[] calm = {changesPerSecond(normal, every8th), changesPerSecond(normal, every40th),
            changesPerSecond(normal, older)};
        double[] strongly = {changesPerSecond(strong, every8th), changesPerSecond(strong, every40th),
            changesPerSecond(strong, older)};
        String all = "Normal " + java.util.Arrays.toString(calm) + ", Strong " + java.util.Arrays.toString(strongly);
        System.out.println("changes a second with every 8th missing, every 40th missing, every 8th 1 ms older: " + all);
        double[] most = {2.27, 2.25, 2.09};
        for (int i = 0; i < most.length; i++) {
            assertTrue(calm[i] <= most[i] + 0.2, all);
        }
        for (double changes : strongly) {
            assertTrue(changes <= strong.changesPerSecond, all);
        }
    }

    /**
     * Until the window has filled once after a fresh start the card shows the rounded middle of the readings it has,
     * on every reading: no hold and no dead band.
     */
    @Test
    void untilTheWindowFillsTheCardShowsTheRoundedMiddleOnEveryReading() {
        for (VeReadoutSmoother.Mode mode : new VeReadoutSmoother.Mode[]{VeReadoutSmoother.Mode.NORMAL,
            VeReadoutSmoother.Mode.STRONG}) {
            for (double rate : RATES) {
                for (boolean afr : new boolean[]{true, false}) {
                    VeReadoutSmoother smoother = new VeReadoutSmoother(mode);
                    java.util.Random random = new java.util.Random(5);
                    java.util.List<Double> readings = new java.util.ArrayList<>();
                    double scale = afr ? 1 : 1 / 14.7;
                    for (int i = 0; i / rate < mode.windowSeconds - 1e-9; i++) {
                        double raw = (14.0 + random.nextGaussian() * 0.6) * scale;
                        smoother.add(i / rate, raw);
                        readings.add(raw);
                        assertEquals(roundedMiddle(readings, afr), smoother.shown(raw), 1e-9,
                            mode + " at " + rate + "/s, reading " + i + (afr ? " AFR" : " lambda"));
                    }
                }
            }
        }
    }

    /**
     * The shown number does not stay a digit off: once the rounded middle has differed from it without a break for
     * one second the card takes the rounded middle, in AFR and in lambda, for Normal and Strong.
     */
    @Test
    void theNumberDoesNotStayADigitOff() {
        for (VeReadoutSmoother.Mode mode : new VeReadoutSmoother.Mode[]{VeReadoutSmoother.Mode.NORMAL,
            VeReadoutSmoother.Mode.STRONG}) {
            for (double[] values : new double[][]{{14.5, 14.43, 14.4}, {0.99, 0.983, 0.98}}) {
                VeReadoutSmoother smoother = new VeReadoutSmoother(mode);
                double rate = 20;
                int i = 0;
                for (; i < 3 * rate; i++) {
                    smoother.add(i / rate, values[0]);
                }
                assertEquals(values[0], smoother.shown(values[0]), 1e-9);
                double shift = i / rate;
                double first = Double.NaN;
                for (; i < 60 * rate; i++) {
                    double time = i / rate;
                    smoother.add(time, values[1]);
                    if (Double.isNaN(first) && Math.abs(smoother.shown(values[1]) - values[2]) < 1e-9) {
                        first = time - shift;
                    }
                }
                assertEquals(values[2], smoother.shown(values[1]), 1e-9, mode + " " + values[1]);
                // The middle needs the window to pass the rounding edge, then the second without a break.
                assertTrue(first >= 1 && first <= mode.windowSeconds + 1.1, mode + " " + values[1] + ": after " + first);
            }
        }
    }

    /** A middle that flickers across a rounding edge does not differ without a break: the calm number stays. */
    @Test
    void aMiddleFlickeringAcrossARoundingEdgeChangesNothing() {
        for (VeReadoutSmoother.Mode mode : new VeReadoutSmoother.Mode[]{VeReadoutSmoother.Mode.NORMAL,
            VeReadoutSmoother.Mode.STRONG}) {
            VeReadoutSmoother smoother = new VeReadoutSmoother(mode);
            double rate = 20;
            for (int i = 0; i < 3 * rate; i++) {
                smoother.add(i / rate, 14.5);
            }
            int changes = 0;
            double last = smoother.shown(14.5);
            for (int i = (int) (3 * rate); i < 60 * rate; i++) {
                double time = i / rate;
                // About 14.43 and 14.47 by turns, each for 0.4 s: the middle crosses 14.45 every 0.4 s or so.
                double raw = ((int) (time / 0.4)) % 2 == 0 ? 14.43 : 14.47;
                smoother.add(time, raw);
                if (smoother.shown(raw) != last) {
                    changes++;
                    last = smoother.shown(raw);
                }
            }
            assertEquals(0, changes, mode + ": shows " + last);
            assertEquals(14.5, last, 1e-9);
        }
    }

    /**
     * Time that steps back (a remote link's clock) by the window's length or more starts fresh and keeps that reading;
     * a smaller step is taken as now and the clock goes on from there. The card does not freeze either way.
     */
    @Test
    void timeThatStepsBackStartsFresh() {
        for (VeReadoutSmoother.Mode mode : new VeReadoutSmoother.Mode[]{VeReadoutSmoother.Mode.NORMAL,
            VeReadoutSmoother.Mode.STRONG}) {
            VeReadoutSmoother smoother = new VeReadoutSmoother(mode);
            int i = 0;
            for (; i < 60; i++) {
                smoother.add(i / 20.0, 12.5);
            }
            // 0.6 s for Normal, 0.9 s for Strong.
            double back = (i - 1) / 20.0 - mode.windowSeconds - 0.1;
            smoother.add(back, 15.5);
            assertEquals(15.5, smoother.shown(15.5), 1e-9, mode + ": the reading after the step back");
            for (int k = 1; k < 10; k++) {
                smoother.add(back + k / 20.0, 15.5);
                assertEquals(15.5, smoother.shown(15.5), 1e-9, mode + ": reading " + k + " after the step back");
            }
            // The same time twice is still one reading.
            smoother.add(back + 9 / 20.0, 11.0);
            assertEquals(15.5, smoother.shown(11.0), 1e-9);
        }
    }

    /** A step back in time smaller than the window goes on from now: new readings fill the window in its own time. */
    @Test
    void aSmallStepBackInTimeDoesNotFreezeTheNumber() {
        for (VeReadoutSmoother.Mode mode : new VeReadoutSmoother.Mode[]{VeReadoutSmoother.Mode.NORMAL,
            VeReadoutSmoother.Mode.STRONG}) {
            VeReadoutSmoother smoother = new VeReadoutSmoother(mode);
            int i = 0;
            for (; i < 60; i++) {
                smoother.add(i / 20.0, 12.5);
            }
            double back = (i - 1) / 20.0 - (mode.windowSeconds - 0.1);
            smoother.add(back, 15.5);
            assertEquals(12.5, smoother.shown(15.5), 1e-9, mode + ": the readings before the step stay");
            for (int k = 1; k <= mode.windowSeconds * 20 + 1; k++) {
                smoother.add(back + k / 20.0, 15.5);
            }
            assertEquals(15.5, smoother.shown(15.5), 1e-9, mode + ": the window's length after the step");
        }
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

    /** Readings that stay missing empty the window: the old number does not stand on the card for good. */
    @Test
    void theNumberGoesOnceTheWindowRanEmpty() {
        for (VeReadoutSmoother.Mode mode : new VeReadoutSmoother.Mode[]{VeReadoutSmoother.Mode.NORMAL,
            VeReadoutSmoother.Mode.STRONG}) {
            VeReadoutSmoother smoother = new VeReadoutSmoother(mode);
            double time = 0;
            for (; time < 2; time += 0.05) {
                smoother.add(time, 14.7);
            }
            double last = time - 0.05;
            smoother.add(last + mode.windowSeconds - 0.05, Double.NaN);
            assertEquals(14.7, smoother.shown(16.0), 1e-9, mode + ": the window still holds readings");
            smoother.add(last + mode.windowSeconds + 0.05, Double.NaN);
            assertEquals(16.0, smoother.shown(16.0), 1e-9, mode + ": nothing left to show");
        }
    }
}
