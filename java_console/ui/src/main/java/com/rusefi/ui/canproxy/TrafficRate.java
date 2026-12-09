package com.rusefi.ui.canproxy;

/** Bytes per second between two readings of a running total. */
final class TrafficRate {
    private long lastTotal;
    private long lastTimeMs = -1;

    /** @return the rate since the previous sample, 0 for the first one */
    long sample(long total, long nowMs) {
        long rate = 0;
        if (lastTimeMs >= 0 && nowMs > lastTimeMs) {
            rate = Math.max(0, total - lastTotal) * 1000 / (nowMs - lastTimeMs);
        }
        lastTotal = total;
        lastTimeMs = nowMs;
        return rate;
    }
}
