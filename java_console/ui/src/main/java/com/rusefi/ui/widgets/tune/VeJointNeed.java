package com.rusefi.ui.widgets.tune;

import com.rusefi.ui.widgets.tune.VeCellNeed.Look;

import java.util.Locale;

/**
 * [tag:ve_joint_table] What one cell of the To do view says for both cylinders: the one rule that the joint table's
 * paint, its counts and legend, its hover text, its accessible name and the cell box ask. Display only.
 */
final class VeJointNeed {
    /** The cell is counted and coloured as this one; {@link Look#DONE} only where both cylinders are. */
    final Look look;
    /** The cylinders that need work, one bit each: 1 the first table, 2 the second. */
    final int work;
    /** The table whose AFR error colours a cell that is still off; 0 for any other cell. */
    final int further;

    private VeJointNeed(Look look, int work, int further) {
        this.look = look;
        this.work = work;
        this.further = further;
    }

    /** One shared object per answer, so {@code ==} compares and a refresh makes none. */
    private static final VeJointNeed[][][] ALL = new VeJointNeed[Look.values().length][4][2];

    static {
        for (Look look : Look.values()) {
            for (int work = 0; work < 4; work++) {
                for (int further = 0; further < 2; further++) {
                    ALL[look.ordinal()][work][further] = new VeJointNeed(look, work, further);
                }
            }
        }
    }

    /**
     * A cylinder needs work where it is still off or to be ridden more, and where it has no data yet although the other
     * one has: the engine runs there. Without work left the cell is done, has no data yet, or cannot be tuned now.
     * @param firstError the first cylinder's AFR error in percent; NaN without a number
     */
    static VeJointNeed of(Look first, double firstError, Look second, double secondError) {
        int work = (needsWork(first, second, secondError) ? 1 : 0) | (needsWork(second, first, firstError) ? 2 : 0);
        boolean firstOff = first == Look.STILL_OFF;
        boolean secondOff = second == Look.STILL_OFF;
        Look look;
        if (work != 0) {
            look = firstOff || secondOff ? Look.STILL_OFF : Look.RIDE_MORE;
        } else if (first == second) {
            look = first;
        } else {
            look = first == Look.NO_DATA || second == Look.NO_DATA ? Look.NO_DATA : Look.CANNOT;
        }
        int further = secondOff && !(firstOff && Math.abs(firstError) >= Math.abs(secondError)) ? 1 : 0;
        return ALL[look.ordinal()][work][further];
    }

    private static boolean needsWork(Look own, Look other, double otherError) {
        switch (own) {
            case STILL_OFF:
            case RIDE_MORE:
                return true;
            case NO_DATA:
                // A cell that cannot be tuned has data where it has a number.
                return other != Look.NO_DATA && (other != Look.CANNOT || !Double.isNaN(otherError));
            default:
                return false;
        }
    }

    /**
     * The table whose cell the box shows: on a new cell the first that needs work, else the first. In the same cell it
     * stays, so that the box does not change over with every reading, until that one needs no work and the other does.
     * A cylinder that learns nothing whatever is held is passed over: the other one's box says to move on and names it.
     * @param shown the table it shows in this cell; -1 on a new cell
     * @param idle  the tables with such a reason (lasting blocks), one bit each as {@link #work}
     */
    int box(int shown, int idle) {
        // Where both have a reason, the one without work names what keeps the other from its work.
        int show = idle == 0 ? work : idle == 3 ? 3 - work : 3 - idle;
        return show == 1 || show == 2 ? show - 1 : Math.max(0, shown);
    }

    /** The joint looks of all cells, each counted once, while the two tables are gone through one after the other. */
    static final class Counts {
        /** Cells per {@link Look}, by its ordinal; whole once both tables were added. */
        final int[] looks = new int[Look.values().length];
        private final Look[][] first;
        private final double[][] firstErrors;

        Counts(int rows, int cols) {
            first = new Look[rows][cols];
            firstErrors = new double[rows][cols];
        }

        void add(int table, int row, int col, Look look, double error) {
            if (table == 0) {
                first[row][col] = look;
                firstErrors[row][col] = error;
            } else {
                looks[of(first[row][col], firstErrors[row][col], look, error).look.ordinal()]++;
            }
        }
    }

    /** What the cell writes for each {@link #work}: the first letters of the names that need work, in table order. */
    static String[] letters(String first, String second) {
        return new String[]{"", letter(first), letter(second), letter(first) + " " + letter(second)};
    }

    /** The names start with two letters, so that one letter names a cylinder. */
    static boolean tellApart(String first, String second) {
        return !letter(first).isEmpty() && !letter(second).isEmpty() && !letter(first).equals(letter(second));
    }

    private static String letter(String name) {
        String text = name.trim();
        return text.isEmpty() ? "" : text.substring(0, 1).toUpperCase(Locale.ROOT);
    }

    /** The cell in words, for a screen reader: who needs work, and what the colour says of it. */
    String words(String first, String second) {
        if (work != 0) {
            return (work == 3 ? first + " and " + second + " need work" : (work == 1 ? first : second) + " needs work")
                + ", " + look.label.toLowerCase(Locale.ROOT);
        }
        return look == Look.DONE ? VeBothCells.BOTH_DONE_SHORT : look.label;
    }
}
