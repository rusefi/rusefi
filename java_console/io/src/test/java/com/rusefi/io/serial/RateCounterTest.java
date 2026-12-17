package com.rusefi.io.serial;

import com.rusefi.Timeouts;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;


public class RateCounterTest {
    @Test
    public void expiresOldSamplesWithoutRateQueries() {
        RateCounter counter = new RateCounter();
        for (int ms = 0; ms < 60 * Timeouts.SECOND; ms++) {
            counter.add(ms);
        }

        // Check retention before a rate query can expire old samples.
        assertEquals(Timeouts.SECOND + 1, counter.getSizeForUnitTest());
        assertEquals(Timeouts.SECOND + 1, counter.getCurrentRate(60 * Timeouts.SECOND - 1));
    }

    @Test
    public void keepsAllEventsAtTheInclusiveBoundary() {
        RateCounter counter = new RateCounter();
        counter.add(0);
        counter.add(0);
        counter.add(Timeouts.SECOND);
        assertEquals(3, counter.getCurrentRate(Timeouts.SECOND));
        assertEquals(1, counter.getCurrentRate(Timeouts.SECOND + 1));

        counter.add(3 * Timeouts.SECOND);
        assertEquals(1, counter.getSizeForUnitTest());
    }

    @Test
    public void testRateCalculation() {

        RateCounter rateCounter = new RateCounter();

        assertEquals(0, rateCounter.getCurrentRate());

        rateCounter.add(/*timestamp*/1);
        rateCounter.add(1);
        rateCounter.add(1);
        rateCounter.add(1);

        // cute size effect: FUTURE timestamps are also counted :)
        assertEquals(4, rateCounter.getCurrentRate(0));
        assertEquals(4, rateCounter.getSizeForUnitTest());


        assertEquals(0, rateCounter.getCurrentRate(2 * Timeouts.SECOND));
        // assert purge of oldest records
        assertEquals(0, rateCounter.getSizeForUnitTest());
    }
}

