package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.Locale;

/**
 * [tag:ve_readout_smoothing] The calmed big number of one cylinder card (AFR or lambda, as the card shows it): display
 * only. It is fed every drained frame's reading and read only where the card's number is formatted; nothing that
 * learns, writes or warns reads it.
 * <p>
 * Counted in seconds, not in readings, so it reads the same at 9 and at 25 readings a second. Two parts: the middle of
 * the readings of the last {@link Mode#windowSeconds} (the median of their pairwise means, which, unlike the plain
 * median, settles in the middle of readings that swing by turns), then a hold of the shown digits: the number changes
 * at most {@link Mode#changesPerSecond} times a second, and only when the middle has moved more than half the last
 * shown digit plus {@link #HYSTERESIS_DIGITS} of it. Once the rounded middle has differed from the shown number on
 * every reading for {@link #STUCK_SECONDS} the number takes it, so it never stays a digit off; a middle that flickers
 * across a rounding edge does not differ without a break and changes nothing.
 * <p>
 * It starts again from the next reading after {@link #reset()}, a unit change (AFR above 3, lambda below), a new
 * {@link Mode}, and once the window has run empty: no reading for its length, or a clock that steps back by that much
 * or more (a remote link's). That reading is kept. A missing reading (not finite, not above 0) is left out and the ones
 * in the window stay; a reading a little older than the last one counts as now. Until the window has filled once after
 * a fresh start the number is the rounded middle of the readings it has, on every reading, with no hold, so one odd
 * first reading is not held.
 */
final class VeReadoutSmoother {
    enum Mode {
        /** Every reading as it comes. */
        OFF("Off", 0, 0),
        NORMAL("Normal", 0.5, 3),
        STRONG("Strong", 0.8, 2);

        private final String text;
        /** The readings of this many seconds make the middle. */
        final double windowSeconds;
        /** The shown number changes at most this often. */
        final double changesPerSecond;

        Mode(String text, double windowSeconds, double changesPerSecond) {
            this.text = text;
            this.windowSeconds = windowSeconds;
            this.changesPerSecond = changesPerSecond;
        }

        /** The stored value. */
        String stored() {
            return name().toLowerCase(Locale.ROOT);
        }

        /** The stored choice: Normal unless it says off or strong; a missing or damaged value means Normal. */
        static Mode of(@Nullable String stored) {
            if (stored != null) {
                for (Mode mode : values()) {
                    if (mode.stored().equals(stored.trim().toLowerCase(Locale.ROOT))) {
                        return mode;
                    }
                }
            }
            return NORMAL;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /** The hold's hysteresis beyond half the last digit, in that digit: 0.03 AFR, 0.003 lambda. */
    static final double HYSTERESIS_DIGITS = 0.3;
    /** The rounded middle that differs from the shown number on every reading this long is shown. */
    static final double STUCK_SECONDS = 1.0;
    /** Readings kept: the longest window at 25 readings a second needs 21; more than this keeps the newest. */
    static final int MOST_READINGS = 64;

    private Mode mode;
    private final double[] times = new double[MOST_READINGS];
    private final double[] values = new double[MOST_READINGS];
    /** Index of the oldest kept reading in the ring, and how many there are. */
    private int first;
    private int count;
    private final double[] window = new double[MOST_READINGS];
    private final double[] pairs = new double[MOST_READINGS * (MOST_READINGS + 1) / 2];
    private boolean afr;
    /** The middle itself, neither rounded nor held; NaN with nothing to show yet. */
    private double middle = Double.NaN;
    private double shown = Double.NaN;
    private double shownAt = Double.NaN;
    /** The first reading after a fresh start: until the window has filled once the number follows the middle. */
    private double startedAt = Double.NaN;
    /** Added to the readings' times: the small steps back of their clock since the fresh start. */
    private double clockOffset;
    /** Since when the rounded middle has differed from the shown number on every reading; NaN while it does not. */
    private double differsSince = Double.NaN;

    VeReadoutSmoother(Mode mode) {
        this.mode = mode;
    }

    Mode mode() {
        return mode;
    }

    /** A new choice starts fresh. */
    void setMode(Mode mode) {
        if (mode != this.mode) {
            this.mode = mode;
            reset();
        }
    }

    /** Forgets every reading: the next one shows as it is. */
    void reset() {
        first = 0;
        count = 0;
        middle = Double.NaN;
        shown = Double.NaN;
        shownAt = Double.NaN;
        startedAt = Double.NaN;
        clockOffset = 0;
        differsSince = Double.NaN;
    }

    /** One frame's reading at its time in seconds; a missing one adds nothing, and empties a window that ran out. */
    void add(double frameTime, double value) {
        if (!Double.isFinite(frameTime)) {
            return;
        }
        double time = frameTime + clockOffset;
        if (!Double.isFinite(value) || !(value > 0)) {
            if (count > 0 && Math.abs(time - times[(first + count - 1) % MOST_READINGS]) >= mode.windowSeconds - 1e-9) {
                reset();
            }
            return;
        }
        if (count > 0) {
            double last = times[(first + count - 1) % MOST_READINGS];
            if (Math.abs(time - last) >= mode.windowSeconds - 1e-9 || (value > 3) != afr) {
                reset();
                time = frameTime;
            } else if (time < last) {
                clockOffset += last - time;
                time = last;
            } else if (!(time > last)) {
                // The same time again: one reading.
                return;
            }
        }
        if (count == 0) {
            startedAt = time;
        }
        afr = value > 3;
        if (count == MOST_READINGS) {
            first = (first + 1) % MOST_READINGS;
            count--;
        }
        times[(first + count) % MOST_READINGS] = time;
        values[(first + count) % MOST_READINGS] = value;
        count++;
        if (mode == Mode.OFF) {
            return;
        }
        while (count > 1 && !(times[first] > time - mode.windowSeconds)) {
            first = (first + 1) % MOST_READINGS;
            count--;
        }
        middle = middle();
        double next = rounded(middle);
        double digit = afr ? 0.1 : 0.01;
        if (Double.isNaN(shown) || time - startedAt < mode.windowSeconds - 1e-9) {
            show(next, time);
        } else if (time - shownAt >= 1 / mode.changesPerSecond - 1e-9
                && Math.abs(middle - shown) > digit * (0.5 + HYSTERESIS_DIGITS)) {
            show(next, time);
        } else if (next == shown) {
            differsSince = Double.NaN;
        } else if (Double.isNaN(differsSince)) {
            differsSince = time;
        } else if (time - differsSince >= STUCK_SECONDS - 1e-9) {
            show(next, time);
        }
    }

    private void show(double next, double time) {
        shown = next;
        shownAt = time;
        differsSince = Double.NaN;
    }

    /** The number to show: the calmed one, or the raw reading when Off or with nothing to show yet. */
    double shown(double raw) {
        return mode == Mode.OFF || Double.isNaN(shown) ? raw : shown;
    }

    /** The calmed reading before it is rounded and held, or the raw one when Off or with nothing to show yet. */
    double calmed(double raw) {
        return Double.isNaN(middle) ? raw : middle;
    }

    /** The median of the pairwise means (each reading with itself too) of the kept readings. */
    private double middle() {
        for (int i = 0; i < count; i++) {
            window[i] = values[(first + i) % MOST_READINGS];
        }
        int n = 0;
        for (int i = 0; i < count; i++) {
            for (int j = i; j < count; j++) {
                pairs[n++] = (window[i] + window[j]) / 2;
            }
        }
        Arrays.sort(pairs, 0, n);
        return n % 2 == 1 ? pairs[n / 2] : (pairs[n / 2 - 1] + pairs[n / 2]) / 2;
    }

    /** As the card's format rounds it: "%.1f" for AFR, "%.2f" for lambda, half up. */
    private double rounded(double value) {
        return BigDecimal.valueOf(value).setScale(afr ? 1 : 2, RoundingMode.HALF_UP).doubleValue();
    }
}
