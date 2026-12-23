package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;
import java.util.Random;

import static com.rusefi.ui.widgets.tune.VeTrimMove.Action.*;
import static org.junit.jupiter.api.Assertions.*;

/** The decision of moving the learned trims into the VE: every combination, and why the table is safe. */
class VeTrimMoveTest {
    private static final VeTrimMove.Ve[] VES = VeTrimMove.Ve.values();
    private static final VeTrimMove.Trims[] TRIMS = VeTrimMove.Trims.values();

    /**
     * The table of the task, row by row; overwrite only changes V OTHER. One correction: with the trims cleared, OLD,
     * MIXED and OTHER go to the in-between VE first, not straight to the target (see theOrderIsNeverLeanAndAlwaysEnds).
     */
    private static VeTrimMove.Action expected(VeTrimMove.Ve ve, VeTrimMove.Trims trims, boolean overwrite) {
        if (ve == VeTrimMove.Ve.SENDING) {
            return WAIT;
        }
        switch (trims) {
            case UNKNOWN:
                return STOP_UNKNOWN;
            case OTHER:
                return STOP_UNFIT;
            case MOVED:
                switch (ve) {
                    case BETWEEN:
                    case TARGET:
                        return CLEAR_TRIMS;
                    case OTHER:
                        return overwrite ? WRITE_BETWEEN : STOP_UNFIT;
                    default:
                        return WRITE_BETWEEN;
                }
            default:
                switch (ve) {
                    case TARGET:
                        return DONE;
                    case BETWEEN:
                        return WRITE_TARGET;
                    case OTHER:
                        return overwrite ? WRITE_BETWEEN : STOP_UNFIT;
                    default:
                        return WRITE_BETWEEN;
                }
        }
    }

    @Test
    void everyCombination() {
        Map<VeTrimMove.Action, Integer> seen = new EnumMap<>(VeTrimMove.Action.class);
        for (int flags = 0; flags < 32; flags++) {
            boolean link = (flags & 1) != 0;
            boolean stopped = (flags & 2) != 0;
            boolean automatic = (flags & 4) != 0;
            boolean inTime = (flags & 8) != 0;
            // The read follows this move's clear: the moved trims still there means the reset does not work, and a
            // second clear would only repeat that.
            boolean afterClear = (flags & 16) != 0;
            for (VeTrimMove.Ve ve : VES) {
                for (VeTrimMove.Trims trims : TRIMS) {
                    for (boolean overwrite : new boolean[]{false, true}) {
                        VeTrimMove.Action action = VeTrimMove.next(new VeTrimMove.Facts(link, stopped, automatic,
                            inTime, ve, trims, overwrite, afterClear));
                        VeTrimMove.Action want = !link ? STOP_LINK : !stopped ? STOP_RUNNING : !automatic ? STOP_MANUAL
                            : !inTime ? STOP_TIME : afterClear && trims == VeTrimMove.Trims.MOVED
                            && ve != VeTrimMove.Ve.SENDING ? STOP_NOT_CLEARED : expected(ve, trims, overwrite);
                        assertEquals(want, action, ve + " " + trims + " " + overwrite + " flags " + flags);
                        seen.merge(action, 1, Integer::sum);
                    }
                }
            }
        }
        assertEquals(VeTrimMove.Action.values().length, seen.size(), "every action is reachable: " + seen);
    }

    @Test
    void theTrimsAreClassifiedFromTheReadAndWhetherTheEcuKeepsIt() {
        double[][][] moved = {{{0.05, -0.04}}, {{0.0, 0.02}}};
        double[][][] zero = {{{0, 0}}, {{0, 0}}};
        assertEquals(VeTrimMove.Trims.MOVED, VeTrimMove.trims(moved, new double[][][]{{{0.053, -0.04}}, {{0.0, 0.02}}}, true));
        assertEquals(VeTrimMove.Trims.CLEAR, VeTrimMove.trims(moved, new double[][][]{{{0.009, 0}}, {{0, -0.01}}}, true));
        assertEquals(VeTrimMove.Trims.OTHER, VeTrimMove.trims(moved, new double[][][]{{{0.02, 0}}, {{0, 0}}}, true));
        assertEquals(VeTrimMove.Trims.OTHER, VeTrimMove.trims(moved, new double[][][]{{{0.05, -0.04}}}, true));
        assertEquals(VeTrimMove.Trims.UNKNOWN, VeTrimMove.trims(moved, moved, false));
        assertEquals(VeTrimMove.Trims.UNKNOWN, VeTrimMove.trims(moved, null, true));
        // Tiny moved trims are still moved and cleared; their read after the reset is exactly zero, so CLEAR.
        double[][][] tiny = {{{0.004, 0}}, {{0, -0.003}}};
        assertEquals(VeTrimMove.Trims.MOVED, VeTrimMove.trims(tiny, tiny, true));
        assertEquals(VeTrimMove.Trims.CLEAR, VeTrimMove.trims(tiny, zero, true));
        // A trim between the two tolerances: MOVED before the clear, CLEAR after it.
        double[][][] small = {{{0.008, 0}}, {{0, 0}}};
        assertEquals(VeTrimMove.Trims.MOVED, VeTrimMove.trims(small, small, true));
        assertEquals(VeTrimMove.Trims.CLEAR, VeTrimMove.trims(small, zero, true));
    }

    /** One cell: old, target and in-between VE, its trim, and what the ECU holds. */
    private static final class Cell {
        final double old;
        final double target;
        final double trim;
        /** 0 old, 1 in-between, 2 target. */
        int kind;

        Cell(Random random) {
            this(random, false);
        }

        /**
         * @param leaveOut a negative trim of 10 % or more is left out of the fold, as Move trims does by default at
         *                 high load ([tag:ve_trim_left_out]): the target is the old VE, and the trim is cleared all
         *                 the same
         */
        Cell(Random random, boolean leaveOut) {
            old = 40 + random.nextInt(600) / 10.0;
            trim = (random.nextInt(51) - 25) / 100.0;
            // Trim moved in, perhaps with a learned change of up to 5 % either way.
            target = leaveOut && trim <= -0.10 ? old
                : Math.round(old * (1 + trim) * (1 + (random.nextInt(11) - 5) / 100.0) * 10) / 10.0;
        }

        double ve() {
            return kind == 0 ? old : kind == 1 ? Math.max(old, target) : target;
        }
    }

    private static double fuel(Cell a, Cell b, double w, boolean trimsIn) {
        double ve = w * a.ve() + (1 - w) * b.ve();
        double trim = trimsIn ? w * a.trim + (1 - w) * b.trim : 0;
        return ve * (1 + trim);
    }

    private static double floor(Cell a, Cell b, double w) {
        double before = (w * a.old + (1 - w) * b.old) * (1 + w * a.trim + (1 - w) * b.trim);
        double target = w * a.target + (1 - w) * b.target;
        return Math.min(before, target);
    }

    private static VeTrimMove.Ve ve(Cell[] cells) {
        boolean target = true;
        boolean between = true;
        boolean old = true;
        for (Cell cell : cells) {
            target &= cell.ve() == cell.target;
            between &= cell.ve() == Math.max(cell.old, cell.target);
            old &= cell.ve() == cell.old;
        }
        return target ? VeTrimMove.Ve.TARGET : between ? VeTrimMove.Ve.BETWEEN : old ? VeTrimMove.Ve.OLD
            : VeTrimMove.Ve.MIXED;
    }

    /**
     * From the start (old VE, moved trims), following the table with uploads that land one random cell at a time and
     * the engine started at any moment: no cell and no point between two cells ever gets less fuel than both before
     * and the target, and the move ends in DONE with the target. From every other state of the table the decisions
     * never make a point leaner than it was and also end in DONE.
     */
    @Test
    void theOrderIsNeverLeanAndAlwaysEnds() {
        order(false);
    }

    /**
     * The same with large negative trims left out of the fold (their target is the old VE, the trims are cleared
     * anyway): at every stop no cell and no point between two cells gets less fuel than both before and the target.
     */
    @Test
    void theOrderIsNeverLeanWithLeftOutTrims() {
        order(true);
    }

    private static void order(boolean leaveOut) {
        Random random = new Random(leaveOut ? 11 : 7);
        int leftOut = 0;
        for (int run = 0; run < 20000; run++) {
            Cell[] cells = new Cell[2 + random.nextInt(3)];
            for (int i = 0; i < cells.length; i++) {
                cells[i] = new Cell(random, leaveOut);
                if (leaveOut && cells[i].trim <= -0.10) {
                    leftOut++;
                }
            }
            boolean fromStart = run % 2 == 0;
            boolean trimsIn = fromStart || random.nextBoolean();
            for (Cell cell : cells) {
                cell.kind = fromStart ? 0 : random.nextInt(3);
            }
            double[] start = new double[(cells.length - 1) * 5];
            for (int i = 0; i + 1 < cells.length; i++) {
                for (int k = 0; k < 5; k++) {
                    start[i * 5 + k] = fuel(cells[i], cells[i + 1], k / 4.0, trimsIn);
                }
            }
            int steps = 0;
            VeTrimMove.Action action;
            do {
                action = VeTrimMove.next(ve(cells), trimsIn ? VeTrimMove.Trims.MOVED : VeTrimMove.Trims.CLEAR, false);
                assertFalse(action.stops(), "run " + run);
                if (action == WRITE_BETWEEN || action == WRITE_TARGET) {
                    int kind = action == WRITE_BETWEEN ? 1 : 2;
                    // The upload lands cell by cell; the engine may start after any of them.
                    for (Cell cell : shuffled(cells, random)) {
                        cell.kind = kind;
                        check(cells, trimsIn, fromStart, start, run);
                    }
                } else if (action == CLEAR_TRIMS) {
                    trimsIn = false;
                    check(cells, false, fromStart, start, run);
                }
                assertTrue(++steps <= 4, "run " + run + " does not end");
            } while (action != DONE);
            for (Cell cell : cells) {
                assertEquals(cell.target, cell.ve(), 0.0);
            }
            assertFalse(trimsIn);
        }
        assertTrue(!leaveOut || leftOut > 1000, "left-out cells tried: " + leftOut);
    }

    private static Cell[] shuffled(Cell[] cells, Random random) {
        Cell[] copy = cells.clone();
        for (int i = copy.length - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            Cell swap = copy[i];
            copy[i] = copy[j];
            copy[j] = swap;
        }
        return copy;
    }

    private static void check(Cell[] cells, boolean trimsIn, boolean fromStart, double[] start, int run) {
        for (int i = 0; i + 1 < cells.length; i++) {
            for (int k = 0; k < 5; k++) {
                double w = k / 4.0;
                double fuel = fuel(cells[i], cells[i + 1], w, trimsIn);
                double floor = floor(cells[i], cells[i + 1], w);
                if (!fromStart) {
                    // A state the move did not make: it may already be lean, but no decision makes it leaner.
                    floor = Math.min(floor, start[i * 5 + k]);
                }
                assertTrue(fuel >= floor - 1e-9, "run " + run + " point " + i + "/" + w + ": " + fuel + " < " + floor);
            }
        }
    }
}
