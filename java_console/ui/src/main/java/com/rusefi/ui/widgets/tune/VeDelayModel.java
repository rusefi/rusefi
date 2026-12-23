package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * The time from the fuel of an operating point to the wideband reading that shows it: fixed seconds plus engine
 * cycles (one cycle is 120 / rpm seconds, RPM floored at 400). It includes the sensor's own response, which the
 * look-ahead for events needs: a reading paired this late also shows mixture burned up to the response time after the
 * point. Immutable.
 */
final class VeDelayModel {
    /** RPM below this count as this, so that the cycles stay finite at a stall. */
    static final double MIN_RPM = 400;
    /** The events look at least this far past a point, whatever the model ({@link VeAutotuneEngine#LEAD_SECONDS}). */
    static final double MIN_LOOK_AHEAD = VeAutotuneEngine.LEAD_SECONDS;
    /** Past the response time, the look-ahead keeps this margin. */
    static final double LOOK_AHEAD_MARGIN = 0.05;
    /** A delay in use is never longer than this many times the standard. */
    static final double MAX_FACTOR = 5;
    /** A delay in use is never shorter than the standard by more than this, in seconds. */
    static final double MAX_SHORTER = 0.030;
    /**
     * A first-order sensor still shows about exp(-(hold + response) / response) of the mixture from before a hold
     * ended. The holds after events grow by this many times the response beyond the standard's, so that this share
     * stays below about 1 % up to a response of 1 s; on the standard they stay as they are.
     */
    static final double BACK_FACTOR = 3;
    /** The standard's response time, in seconds. */
    static final double STANDARD_RESPONSE = 0.05;
    /** Slack for rounding when a model is checked against its bounds. */
    private static final double SLACK = 1e-9;
    /**
     * The standard: 80 ms plus one and a half engine cycles, for every cylinder. Its response time is 50 ms, so that its
     * look-ahead is exactly {@link #MIN_LOOK_AHEAD}.
     */
    static final VeDelayModel DEFAULT = new VeDelayModel(VeAutotuneEngine.DELAY_SECONDS, VeAutotuneEngine.DELAY_CYCLES,
        STANDARD_RESPONSE);
    /** The longest model allowed: the standard times {@link #MAX_FACTOR}, in each of its parts. */
    static final VeDelayModel LONGEST = DEFAULT.times(MAX_FACTOR);

    /** Fixed seconds. */
    final double fixed;
    /** Engine cycles. */
    final double cycles;
    /** The sensor's response time the delay includes, in seconds. */
    final double response;

    VeDelayModel(double fixed, double cycles, double response) {
        this.fixed = fixed;
        this.cycles = cycles;
        this.response = response;
    }

    /** The delay in seconds at an RPM; an unknown RPM counts as {@link #MIN_RPM}. */
    double delay(double rpm) {
        return fixed + cycles * 120 / Math.max(Double.isFinite(rpm) ? rpm : 0, MIN_RPM);
    }

    /**
     * How far past a point a condition that starts still blurs its reading: the response time plus a margin, at least
     * {@link #MIN_LOOK_AHEAD}. The standard's is exactly {@link #MIN_LOOK_AHEAD}.
     */
    double lookAhead() {
        return Math.max(MIN_LOOK_AHEAD, response + LOOK_AHEAD_MARGIN);
    }

    /**
     * How much longer than on the standard the holds after a fuel cut, an enrichment, the wall film and an event last
     * for this model: {@link #BACK_FACTOR} times the response beyond the standard's, and exactly 0 on the standard or
     * a faster response.
     */
    double backHold() {
        return response > STANDARD_RESPONSE ? BACK_FACTOR * (response - STANDARD_RESPONSE) : 0;
    }

    /**
     * Why a table may not use this model, or null when it may: every part finite and not negative; at every RPM the
     * delay no shorter than the standard minus {@link #MAX_SHORTER} and no longer than {@link #MAX_FACTOR} times the
     * standard; the response no longer than the delay. The delay is linear in the cycle time 120 / rpm, which runs
     * from 0 to its value at {@link #MIN_RPM}, so both ends are checked.
     */
    @Nullable
    static String allowed(VeDelayModel model) {
        if (!Double.isFinite(model.fixed) || !Double.isFinite(model.cycles) || !Double.isFinite(model.response)
                || model.fixed < 0 || model.cycles < 0 || model.response < 0) {
            return "every part must be a finite number, not negative";
        }
        for (double cycle : new double[]{0, 120 / MIN_RPM}) {
            double delay = model.fixed + model.cycles * cycle;
            double standard = DEFAULT.fixed + DEFAULT.cycles * cycle;
            if (delay < standard - MAX_SHORTER - SLACK) {
                return "shorter than the standard by more than " + Math.round(MAX_SHORTER * 1000) + " ms";
            }
            if (delay > MAX_FACTOR * standard + SLACK) {
                return "longer than " + Math.round(MAX_FACTOR) + " times the standard";
            }
        }
        if (model.response > model.fixed + SLACK) {
            return "the response is longer than the delay";
        }
        return null;
    }

    /** Every part times {@code factor}. */
    VeDelayModel times(double factor) {
        return new VeDelayModel(fixed * factor, cycles * factor, response * factor);
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "%.0f ms + %.2f cycles (response %.0f ms)", fixed * 1000, cycles,
            response * 1000);
    }
}
