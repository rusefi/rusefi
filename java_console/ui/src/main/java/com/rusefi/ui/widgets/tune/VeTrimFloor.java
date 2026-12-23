package com.rusefi.ui.widgets.tune;

/**
 * [tag:ve_trim_floor] How far live tuning may lower a cell's VE while the ECU's learned trim stays on top of it.
 * Live tuning's factor F is the true VE over the VE in the table whatever the trims are, so it never divides by a trim
 * and never moves one; the ECU's closed loop moves its own trims. A leaner write may still not leave the cell's base
 * fuel (the fuel without the short-term trim) more than one leaner step short of what was measured:
 * <pre>new VE x (1 + T) x C  &gt;=  F x old VE x (1 - x)</pre>
 * T is the cell's trim in the ECU's RAM, read fresh; C the tune's IAT x CLT enrichment; x the smaller of the row's
 * leaner step limit and the floor's own step ({@link #STEP_AHEAD}, {@link #STEP_AHEAD_HIGH_LOAD}): the owner's "one
 * step ahead": the VE may lead the ECU's trim by one leaner step, so a right trim the ECU can relearn drains while the
 * VE follows, and where the ECU cannot relearn a cell its base fuel stays at most that step short.
 * Pure and total: unusable inputs give "no leaner write", never an exception.
 */
final class VeTrimFloor {
    enum Outcome {
        /** The floor is below the wanted value: the write goes as wanted. */
        FREE,
        /** The floor lies between the wanted value and the old VE: the floor is written. */
        CUT,
        /** The floor is at or above the old VE: nothing is written to the cell. */
        BLOCKED
    }

    /** What the floor leaves of one leaner write. */
    static final class Result {
        final Outcome outcome;
        /** The value to write; the old VE when blocked. */
        final double value;

        Result(Outcome outcome, double value) {
            this.outcome = outcome;
            this.value = value;
        }
    }

    /**
     * [tag:ve_trim_floor] The floor's own leaner step below high load and in high-load rows. The owner set "one step
     * ahead" when the leaner step limits were 5 % and 2 %; the default limits are now 50 %, and with such a step the
     * floor would never bind, so a cell could stay lean by the whole trim the ECU keeps on top of it.
     */
    static final double STEP_AHEAD = 0.05;
    static final double STEP_AHEAD_HIGH_LOAD = 0.02;
    /**
     * [tag:ve_trim_floor] How far the floor lets live tuning go past a trim that takes fuel out, as the texts say it:
     * "at most 5 % more (2 % at high load)". A user's smaller leaner step only makes it smaller.
     */
    static final String MORE_TEXT = "at most " + VeLimits.number(STEP_AHEAD * 100) + " % more ("
        + VeLimits.number(STEP_AHEAD_HIGH_LOAD * 100) + " % at high load)";
    /** [tag:ve_trim_floor] "up to 5 % ahead of the trim (2 % at high load)": where the ECU does not give it back. */
    static final String AHEAD_TEXT = "up to " + VeLimits.number(STEP_AHEAD * 100) + " % ahead of the trim ("
        + VeLimits.number(STEP_AHEAD_HIGH_LOAD * 100) + " % at high load)";

    private VeTrimFloor() {
    }

    /** The floor's allowance in a row: the row's leaner step limit, at most the floor's own step. */
    static double allowance(double leanerStep, boolean highLoad) {
        return Math.min(leanerStep, highLoad ? STEP_AHEAD_HIGH_LOAD : STEP_AHEAD);
    }

    /**
     * The lowest VE a leaner write may leave in the cell, rounded up to the grid; NaN when the inputs allow no leaner
     * write at all (not a number, a trim at or below -100 %, C or F not above 0, an allowance outside 0 to 1).
     * @param factor the cell's measured factor F (true VE over the VE in the table)
     * @param oldVe the cell's VE now
     * @param trim the cell's trim in the ECU's RAM as a fraction, read fresh
     * @param enrichment the tune's IAT x CLT enrichment C
     * @param allowance the row's leaner step x as a fraction; 0 is the strict floor
     * @param grid the table's stored step; 0 for a float field
     */
    static double floor(double factor, double oldVe, double trim, double enrichment, double allowance, double grid) {
        if (!(factor > 0) || !(oldVe > 0) || !(trim > -1) || !(enrichment > 0) || !(allowance >= 0)
                || !(allowance < 1) || !(grid >= 0) || !Double.isFinite(factor) || !Double.isFinite(oldVe)
                || !Double.isFinite(trim) || !Double.isFinite(enrichment)) {
            return Double.NaN;
        }
        double floor = factor * oldVe * (1 - allowance) / ((1 + trim) * enrichment);
        return grid > 0 ? Math.ceil(floor / grid - 1e-9) * grid : floor;
    }

    /**
     * What the floor leaves of a leaner write from {@code oldVe} to {@code wanted}. The arithmetic alone decides: a
     * positive or zero trim with C at least 1 restricts only a wanted value rounded below F x old VE x (1 - x). An
     * unusable wanted or old VE gives no write: BLOCKED with the old VE, or the old VE itself when that is not usable.
     */
    static Result limit(double wanted, double oldVe, double factor, double trim, double enrichment, double allowance,
                        double grid) {
        if (!Double.isFinite(wanted) || !Double.isFinite(oldVe)) {
            return new Result(Outcome.BLOCKED, oldVe);
        }
        if (!(wanted < oldVe)) {
            return new Result(Outcome.FREE, wanted);
        }
        double floor = floor(factor, oldVe, trim, enrichment, allowance, grid);
        if (Double.isNaN(floor)) {
            return new Result(Outcome.BLOCKED, oldVe);
        }
        if (floor >= oldVe - 1e-9) {
            return new Result(Outcome.BLOCKED, oldVe);
        }
        if (floor > wanted + 1e-9) {
            return new Result(Outcome.CUT, floor);
        }
        return new Result(Outcome.FREE, wanted);
    }
}
