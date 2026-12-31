package com.rusefi.ui.widgets.tune;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/**
 * Buffers sensor polls between the connection thread and Swing's event dispatch thread. Each poll retains its
 * acquisition time and collection state even when several arrive between repaints.
 */
final class VeSampleQueue {
    static final int CAPACITY = 4096;

    interface Sink {
        void add(double time, Map<String, Double> values, boolean collecting);
    }

    private static final class Poll {
        final long sampledAtMillis;
        final long nanos;
        final Map<String, Double> values;
        final boolean collecting;

        Poll(long sampledAtMillis, long nanos, Map<String, Double> values, boolean collecting) {
            this.sampledAtMillis = sampledAtMillis;
            this.nanos = nanos;
            this.values = values;
            this.collecting = collecting;
        }
    }

    private final String[] channels;
    private long lastArrival;

    long lastArrival() {
        return lastArrival;
    }

    private ArrayDeque<Poll> pending = new ArrayDeque<>();
    private boolean collecting;
    private volatile long runningAt;
    private double lastUptime = Double.NaN;
    private volatile boolean restarted;

    boolean runningOnLink() {
        long at = runningAt;
        return !restarted && at != 0 && System.nanoTime() - at <= LiveChannelFeed.STALE_MILLIS * 1_000_000L;
    }
    // A new subscription or dropped data must break delay interpolation even after a short pause.
    private boolean discontinuity = true;

    VeSampleQueue(String[] channels) {
        this.channels = channels.clone();
    }

    synchronized void setCollecting(boolean collecting) {
        this.collecting = collecting;
    }

    synchronized void offer(long sampledAtMillis, long nanos, Map<String, Double> readings) {
        Map<String, Double> values = new HashMap<>();
        for (String channel : channels) {
            values.put(channel, readings.getOrDefault(channel, Double.NaN));
        }
        double seconds = values.getOrDefault("seconds", Double.NaN);
        restarted |= seconds < lastUptime || values.getOrDefault("ltftLoadPending", 0.0) >= 0.5
            || values.getOrDefault("ltftLoadError", 0.0) >= 0.5;
        if (Double.isFinite(seconds)) {
            lastUptime = seconds;
        }
        double rpm = values.getOrDefault(VeEngineWatch.RPM, Double.NaN);
        runningAt = Double.isFinite(rpm) && rpm >= 600 ? nanos : 0;
        if (pending.size() == CAPACITY) {
            pending.removeFirst();
            discontinuity = true;
        }
        pending.addLast(new Poll(sampledAtMillis, nanos, values, collecting));
    }

    /** Process in arrival order outside the queue lock. Only the last poll needs to be painted. */
    Map<String, Double> drainTo(FrameClock clock, Sink sink) {
        ArrayDeque<Poll> batch;
        synchronized (this) {
            if (pending.isEmpty()) {
                return null;
            }
            batch = pending;
            pending = new ArrayDeque<>();
            if (discontinuity) {
                clock.restart();
                discontinuity = false;
            }
        }
        for (Poll poll : batch) {
            sink.add(clock.time(poll.sampledAtMillis, poll.nanos), poll.values, poll.collecting);
        }
        lastArrival = batch.getLast().nanos;
        return batch.getLast().values;
    }

    /**
     * Frame times in seconds. A direct link is stamped on arrival; relayed remote samples carry the owner's
     * acquisition time, which network delays and bursts do not shift. A change of clock, or the owner's clock
     * stepping back, starts again after a pause the engine treats as a gap.
     */
    static final class FrameClock {
        static final double RESTART_PAUSE = 1;
        private boolean started;
        private boolean remote;
        /** Reading of the current clock (ms or ns) at {@link #start}. */
        private long base;
        private double start;
        private double last;

        private void restart() {
            if (started) {
                start = last + RESTART_PAUSE;
                started = false;
            }
        }

        double time(long sampledAtMillis, long nanos) {
            boolean sampled = sampledAtMillis > 0;
            long reading = sampled ? sampledAtMillis : nanos;
            double since = (reading - base) / (sampled ? 1e3 : 1e9);
            if (started && (sampled != remote || start + since < last - RESTART_PAUSE)) {
                restart();
            }
            if (!started) {
                base = reading;
                remote = sampled;
                started = true;
                since = 0;
            }
            double time = start + since;
            last = Math.max(last, time);
            return time;
        }
    }
}
