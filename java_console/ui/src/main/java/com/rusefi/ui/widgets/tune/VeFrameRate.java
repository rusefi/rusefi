package com.rusefi.ui.widgets.tune;

import java.util.ArrayDeque;
import java.util.Locale;

/**
 * How many live frames a second arrive, by their own times, and whether that stayed slow for a while. Only for what
 * the pane says: the learning counts frames by its own rule and nothing here changes it. While the VE Autotune tab, Gauges
 * or Tuning is the tab on screen the console polls only the channels asked for, every 50 ms (up to 20 frames a second,
 * fewer when the link cannot keep up); on any other tab, and while it records a full data log, it reads every channel
 * every 100 ms (about 9 frames a second). Slower frames fill cells more slowly; in the high-load rows a frame counts
 * the time it covers up to 0.12 s ([tag:ve_high_load_real_time]), so there only frames slower than that do.
 * <p>
 * The line does not flicker: it shows after {@link #SLOW_SECONDS} below {@link #SLOW_RATE} and goes only at
 * {@link #CLEAR_RATE} or more, and the number it says follows a smoothed rate and moves only once that is
 * {@link #NUMBER_STEP} away from it.
 */
final class VeFrameRate {
    /** Below this many frames a second the data counts as slow. */
    static final double SLOW_RATE = 15;
    /** Slow data counts as fast again only from this many frames a second. */
    static final double CLEAR_RATE = 18;
    /** Slow for this long before it is said, so a short stall says nothing. */
    static final double SLOW_SECONDS = 3;
    /** The rate is counted over the frames of this many seconds. */
    static final double WINDOW_SECONDS = 2;
    /** A gap this long is lost data, not slow data: counting starts again. */
    static final double GAP_SECONDS = 1;
    /** [tag:ve_high_load_real_time] Longest interval covered by one high-load reading. */
    private static final double HIGH_LOAD_SECONDS = 0.12;
    /** The number said changes only once the smoothed rate is this far from it. */
    static final double NUMBER_STEP = 0.75;
    /** Each frame moves the smoothed rate by this share of its distance to the counted one (about two seconds). */
    static final double SMOOTHING = 0.05;

    private final ArrayDeque<Double> times = new ArrayDeque<>();
    /** Since when the data has not been fast ({@link #CLEAR_RATE}); NaN while it is. */
    private double slowSince = Double.NaN;
    private double newest = Double.NaN;
    /** The line shows: slow for long enough, and not fast since. */
    private boolean slow;
    /** The frames a second the line says; 0 while it does not show. */
    private long said;
    /** The counted rate smoothed over a few seconds, for the number said; NaN until there is a rate. */
    private double smoothed = Double.NaN;

    /** One frame at this time, in seconds on a clock that only moves forward. */
    void add(double time) {
        if (!Double.isNaN(newest) && (time < newest || time - newest > GAP_SECONDS)) {
            reset();
        }
        newest = time;
        times.addLast(time);
        while (times.size() > 2 && time - times.peekFirst() > WINDOW_SECONDS) {
            times.removeFirst();
        }
        double rate = rate();
        smoothed = Double.isNaN(rate) ? Double.NaN : Double.isNaN(smoothed) ? rate
            : smoothed + (rate - smoothed) * SMOOTHING;
        if (Double.isNaN(rate) || rate >= CLEAR_RATE) {
            slowSince = Double.NaN;
            slow = false;
        } else if (rate < SLOW_RATE && Double.isNaN(slowSince)) {
            slowSince = time;
        }
        if (!slow && !Double.isNaN(slowSince) && rate < SLOW_RATE && time - slowSince >= SLOW_SECONDS - 1e-9) {
            slow = true;
        }
        if (!slow) {
            said = 0;
        } else if (said == 0 || Math.abs(smoothed - said) >= NUMBER_STEP) {
            said = Math.max(1, Math.round(smoothed));
        }
    }

    /** No data, or the tab stopped collecting: the next frames count afresh. */
    void reset() {
        times.clear();
        slowSince = Double.NaN;
        newest = Double.NaN;
        slow = false;
        said = 0;
        smoothed = Double.NaN;
    }

    /** Frames a second over the last {@link #WINDOW_SECONDS}; NaN until they span at least one second. */
    double rate() {
        if (times.size() < 2) {
            return Double.NaN;
        }
        double span = times.peekLast() - times.peekFirst();
        return span < 1 - 1e-9 ? Double.NaN : (times.size() - 1) / span;
    }

    /** Slower than {@link #SLOW_RATE} for at least {@link #SLOW_SECONDS}, and not back to {@link #CLEAR_RATE} since. */
    boolean slow() {
        return slow;
    }

    /** The frames a second the line says, steady against small changes; 0 while not {@link #slow}. */
    long said() {
        return said;
    }

    /**
     * The quiet line while {@link #slow}, else empty.
     * @param fullLog the console records a full data log now, which polls every 100 ms
     */
    String text(boolean fullLog) {
        if (!slow) {
            return "";
        }
        return String.format(Locale.ROOT, "Live data %d a second: %s fill slowly.%s", said,
            highLoadKeepsPace(said) ? "cells below high load" : "cells",
            fullLog ? " The full data log slows it." : "");
    }

    /**
     * [tag:ve_high_load_real_time] At this rate a high-load reading still counts all the time it covers (up to
     * 0.12 seconds), so only the cells below high load fill more slowly.
     */
    static boolean highLoadKeepsPace(long perSecond) {
        return perSecond > 0 && 1.0 / (perSecond - 0.5)
            <= HIGH_LOAD_SECONDS;
    }
}
