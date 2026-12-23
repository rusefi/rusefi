package com.rusefi.ui.widgets.tune;

import java.util.Random;

/**
 * A synthetic idle with the statistics of the first bike session (no recorded data): about 1036 rpm and 50 kPa, the
 * RPM changing by 36 rpm (standard deviation) from one 9.2 Hz frame to the next and spanning 974-1099 rpm from its
 * 5th to 95th percentile, the load spanning about 2.8 kPa. Each signal is a fast part (time constant
 * {@link #FAST_SECONDS}, what changes from frame to frame) plus a slow wander ({@link #SLOW_SECONDS}). The trace is
 * fixed for a seed, sampled every {@link #STEP} and read between samples linearly, so every frame rate sees the same
 * engine.
 */
final class VeIdleTrace implements VeLiveDyno.Scenario {
    static final double RPM = 1036;
    static final double LOAD = 50;
    static final double STEP = 0.005;
    static final double FAST_SECONDS = 0.05;
    static final double SLOW_SECONDS = 4;
    /**
     * Standard deviations of the fast and the slow part: RPM 26 + 28 (38 in all), load 0.3 + 0.82 kPa. With them a
     * point that has to stay within 31 rpm and 1.25 kPa of where it settled does so for 1 s on about 2.5 % of 9.2 Hz
     * frames, and a visit to the nearest cell lasts a median 2 frames, as in the session.
     */
    static final double RPM_FAST = 26;
    static final double RPM_SLOW = 28;
    static final double LOAD_FAST = 0.3;
    static final double LOAD_SLOW = 0.82;
    /** Idle throttle, above the hd81 INI's "Minimum TPS" filter. */
    static final double TPS = 3;

    private final double[] rpm;
    private final double[] load;

    VeIdleTrace(long seed, double seconds) {
        this(seed, seconds, RPM, LOAD, 1);
    }

    /** @param scale how far the RPM and load wander, as a share of the session's */
    VeIdleTrace(long seed, double seconds, double meanRpm, double meanLoad, double scale) {
        this(seed, seconds, meanRpm, meanLoad, scale, scale);
    }

    /**
     * Only the frame-to-frame part of the idle's wander, without the slow one: the jitter to put on top of an engine
     * the tuner moves.
     */
    static VeIdleTrace jitter(long seed, double seconds) {
        return new VeIdleTrace(seed, seconds, RPM, LOAD, 1, 0);
    }

    /**
     * An idle that hunts: the frame-to-frame part of the wander with the RPM swinging {@code amplitude} around the
     * mean at {@code hz}, as an idle controller that overshoots does.
     */
    static VeLiveDyno.Scenario hunting(long seed, double seconds, double amplitude, double hz) {
        VeIdleTrace jitter = jitter(seed, seconds);
        return t -> {
            double[] point = jitter.at(t);
            point[0] += amplitude * Math.sin(2 * Math.PI * hz * t);
            return point;
        };
    }

    private VeIdleTrace(long seed, double seconds, double meanRpm, double meanLoad, double fastScale,
                        double slowScale) {
        Random random = new Random(seed);
        int n = (int) Math.ceil(seconds / STEP) + 2;
        rpm = new double[n];
        load = new double[n];
        double[] state = new double[4];
        double fast = Math.exp(-STEP / FAST_SECONDS);
        double slow = Math.exp(-STEP / SLOW_SECONDS);
        double[] decay = {fast, slow, fast, slow};
        double[] sigma = {RPM_FAST * fastScale, RPM_SLOW * slowScale, LOAD_FAST * fastScale, LOAD_SLOW * slowScale};
        for (int k = 0; k < 4; k++) {
            state[k] = sigma[k] * random.nextGaussian();
        }
        for (int i = 0; i < n; i++) {
            for (int k = 0; k < 4; k++) {
                state[k] = decay[k] * state[k] + Math.sqrt(1 - decay[k] * decay[k]) * sigma[k] * random.nextGaussian();
            }
            rpm[i] = meanRpm + state[0] + state[1];
            load[i] = meanLoad + state[2] + state[3];
        }
    }

    double rpm(double time) {
        return read(rpm, time);
    }

    double load(double time) {
        return read(load, time);
    }

    @Override
    public double[] at(double time) {
        return new double[]{rpm(time), load(time), TPS, 0};
    }

    private static double read(double[] values, double time) {
        double index = Math.max(0, time / STEP);
        int i = Math.min(values.length - 2, (int) index);
        double fraction = Math.min(1, index - i);
        return values[i] + (values[i + 1] - values[i]) * fraction;
    }
}
