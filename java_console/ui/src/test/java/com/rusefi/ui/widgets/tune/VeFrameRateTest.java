package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises the slow-data warning with sustained low rates and irregular frame spacing. */
class VeFrameRateTest {
    @Test
    void theFrameRateSaysSlowDataOnlyAfterAFewSeconds() {
        VeFrameRate rate = new VeFrameRate();
        double time = 0;
        for (; time < 10; time += 0.05) {
            rate.add(time);
        }
        assertEquals(20, rate.rate(), 0.5);
        assertEquals("", rate.text(true), "20 frames a second are not slow");

        rate.reset();
        for (time = 0; time < 3.5; time += 0.1) {
            rate.add(time);
        }
        assertEquals("", rate.text(false), "slow for less than three seconds after the rate is known");
        for (; time < 5; time += 0.1) {
            rate.add(time);
        }
        assertEquals("Live data 10 a second: cells below high load fill slowly.", rate.text(false));
        assertEquals("Live data 10 a second: cells below high load fill slowly. The full "
            + "data log slows it.", rate.text(true));

        // A gap is lost data, not slow data: counting starts again.
        rate.add(time + 2);
        assertEquals("", rate.text(false));
        rate.reset();
        for (time = 0; time < 6; time += 1 / 9.2) {
            rate.add(time);
        }
        assertEquals("Live data 9 a second: cells below high load fill slowly.", rate.text(false));
        // [tag:ve_high_load_real_time] A high-load reading counts the time it covers up to 0.12 s: slower than 8.5 a
        // second the high-load cells fill more slowly too.
        rate.reset();
        for (time = 0; time < 6; time += 1 / 7.6) {
            rate.add(time);
        }
        assertEquals("Live data 8 a second: cells fill slowly.", rate.text(false));
    }

    /** Frames that scatter as polls do: the line comes once and then holds its number. */
    @Test
    void theSlowDataLineHoldsStillWhenFramesScatter() {
        java.util.Random random = new java.util.Random(7);
        for (double[] spread : new double[][]{{0.09, 0.13}, {0.095, 0.125}, {0.085, 0.135}}) {
            VeFrameRate rate = new VeFrameRate();
            String last = "";
            int changes = 0;
            for (double time = 0; time < 30; time += spread[0] + random.nextDouble() * (spread[1] - spread[0])) {
                rate.add(time);
                String text = rate.text(false);
                if (!text.equals(last)) {
                    changes++;
                    last = text;
                }
            }
            assertEquals(1, changes, "said once and kept: " + last);
            assertTrue(last.startsWith("Live data 9 a second") || last.startsWith("Live data 8 a second"),
                last);
        }
        // Around the threshold: once said, it stays until the data is clearly fast again.
        VeFrameRate rate = new VeFrameRate();
        double time = 0;
        for (; time < 6; time += 1 / 12.0) {
            rate.add(time);
        }
        assertTrue(rate.slow());
        for (int i = 0; i < 400; i++) {
            time += i % 2 == 0 ? 1 / 14.0 : 1 / 16.5;
            rate.add(time);
            assertTrue(rate.slow(), "between 14 and 16.5 a second it does not go, frame " + i);
        }
        for (int i = 0; i < 60; i++) {
            time += 1 / 20.0;
            rate.add(time);
        }
        assertFalse(rate.slow(), "20 a second clears it");
    }
}
