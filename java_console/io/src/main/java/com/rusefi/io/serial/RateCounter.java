package com.rusefi.io.serial;

import com.rusefi.Timeouts;

import java.util.ArrayDeque;

public class RateCounter {
    private final ArrayDeque<Long> timeStamps = new ArrayDeque<>();

    /**
     * @return number of events in the last second
     */
    public int getCurrentRate() {
        return getCurrentRate(System.currentTimeMillis());
    }

    public synchronized int getCurrentRate(long now) {
        expireOldSamples(now);
        return timeStamps.size();
    }

    private void expireOldSamples(long now) {
        long threshold = now - Timeouts.SECOND;
        while (!timeStamps.isEmpty() && timeStamps.peekFirst() < threshold) {
            timeStamps.removeFirst();
        }
    }

    public synchronized int getSizeForUnitTest() {
        return timeStamps.size();
    }

    public void add() {
        add(System.currentTimeMillis());
    }

    public synchronized void add(long timestamp) {
        // Some callers only query the rate when logging errors.
        expireOldSamples(timestamp);
        timeStamps.addLast(timestamp);
    }

    @Override
    public String toString() {
        return "RateCounter{" +
            getSizeForUnitTest() +
            '}';
    }
}
