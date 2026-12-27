package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * [tag:ve_start_at_once] What a tuner reads before Start, on the Before you start card: words only. Start asks nothing,
 * so what is worth knowing before it stands there.
 */
final class VeStartLines {
    static final String LEAK = "Fix exhaust leaks first. They read as lean, so live tuning can add fuel that is not "
        + "needed.";
    static final String FUEL = "Live tuning changes the fuel while the engine runs.";
    static final String STOP = "Stop burns the whole tune to the ECU, not only the VE.";
    /** A session that keeps the ECU's suspend: closed loop or its trims come back only after Stop ([tag:ve_keep_armed]). */
    static final String AFTER_STOP = "After Stop, ride a few minutes before you judge the mixture. The ECU's closed loop "
        + "has to settle first.";
    /** Before the first session only: moving trims that a session already counted would count them twice. */
    static final String ROAD = "The ECU has learned trims, and live tuning counts them. If they come from the road and no "
        + "live tuning ran since, stop the engine and use " + VeAutotunePane.MOVE_TRIMS_BUTTON + " first.";
    /** The checklist's item while closed loop is on in the tune and the suspend setting is off. */
    static final String CLOSED_LOOP_ITEM = "Switch on \"Suspend corrections after VE edits\" in the tune.";
    /** The same state while a session runs, under the table. */
    static final String CLOSED_LOOP_NOTE = "Closed loop keeps correcting (\"Suspend corrections after VE edits\" is off). "
        + "For dyno tuning, press Stop, switch it on in the tune, then press Start.";
    static final String NO_TARGET = "Your target table could not be read.";

    private VeStartLines() {
    }

    /**
     * The card's lines in their order.
     * @param roadTrims the ECU has learned trims that Move trims could move now
     * @param settlesAfterStop closed loop or the trims come back only after Stop
     * @param target {@link #target(List)}
     */
    static List<String> facts(boolean roadTrims, boolean settlesAfterStop, List<String> target) {
        List<String> lines = new ArrayList<>();
        if (roadTrims) {
            lines.add(ROAD);
        }
        lines.add(LEAK);
        lines.add(FUEL + " " + VeStartCopy.START_LINE);
        lines.add(STOP);
        if (settlesAfterStop) {
            lines.add(AFTER_STOP);
        }
        lines.addAll(target);
        return lines;
    }

    /**
     * The target at the lowest and the highest load, as the learner reads the target table; a VE table that cannot be
     * learned is left out. It judges nothing and never throws: whatever fails, {@link #NO_TARGET}.
     */
    static List<String> target(List<VeAutotune> tunes) {
        try {
            List<String> titles = new ArrayList<>();
            List<String> fields = new ArrayList<>();
            List<Double[][]> values = new ArrayList<>();
            for (VeAutotune tune : tunes) {
                if (tune.stopMessage() == null) {
                    titles.add(tune.ve.title);
                    fields.add(tune.targetField());
                    values.add(tune.targetValues());
                }
            }
            return target(titles, fields, values);
        } catch (RuntimeException e) {
            return Collections.singletonList(NO_TARGET);
        }
    }

    /**
     * One line where the VE tables share their target table, else one for each.
     * @param titles the VE tables' titles
     * @param fields the names of their target tables; the same name is the same table
     * @param values the target tables, [load row][RPM column], the lowest load first
     */
    static List<String> target(List<String> titles, List<String> fields, List<Double[][]> values) {
        boolean one = new HashSet<>(fields).size() <= 1;
        // A set: two tables that cannot be read are said once.
        Set<String> lines = new LinkedHashSet<>();
        for (int i = 0; i < values.size(); i++) {
            lines.add(line(one ? "in your table" : "for " + titles.get(i), values.get(i)));
        }
        return lines.isEmpty() ? Collections.singletonList(NO_TARGET) : new ArrayList<>(lines);
    }

    private static String line(String which, Double[][] values) {
        Range whole = Range.of(values);
        Range lowest = whole == null ? null : Range.of(values[0]);
        Range highest = whole == null ? null : Range.of(values[values.length - 1]);
        if (lowest == null || highest == null) {
            return NO_TARGET;
        }
        if (whole.low == 0 && whole.high == 0) {
            return "Every cell in your target table is 0.";
        }
        boolean afr = whole.high > HIGHEST_LAMBDA;
        String format = afr ? "%.1f" : "%.2f";
        Range all = whole.rounded(format);
        Range first = lowest.rounded(format);
        Range last = highest.rounded(format);
        boolean wider = all.low < Math.min(first.low, last.low) || all.high > Math.max(first.high, last.high);
        return "Target " + (afr ? "AFR" : "λ") + " " + which + ": " + first.text(format) + " at the lowest load, "
            + last.text(format) + " at the highest load." + (wider ? " Whole table: " + all.text(format) + "." : "");
    }

    /** A target above this is an AFR, else a lambda. */
    private static final double HIGHEST_LAMBDA = 3;

    /** The smallest and the largest of some targets. */
    private static final class Range {
        final double low;
        final double high;

        private Range(double low, double high) {
            this.low = low;
            this.high = high;
        }

        /** Null when there is no value or one of them is missing. */
        @Nullable
        static Range of(Double[]... rows) {
            double low = Double.POSITIVE_INFINITY;
            double high = Double.NEGATIVE_INFINITY;
            for (Double[] row : rows) {
                for (Double value : row) {
                    if (value == null || !Double.isFinite(value)) {
                        return null;
                    }
                    low = Math.min(low, value);
                    high = Math.max(high, value);
                }
            }
            return low <= high ? new Range(low, high) : null;
        }

        /** As shown: values that round the same are one value. */
        Range rounded(String format) {
            return new Range(Double.parseDouble(String.format(Locale.ROOT, format, low)),
                Double.parseDouble(String.format(Locale.ROOT, format, high)));
        }

        String text(String format) {
            String from = String.format(Locale.ROOT, format, low);
            return low == high ? from : from + " to " + String.format(Locale.ROOT, format, high);
        }
    }
}
