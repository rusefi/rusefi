package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession;
import com.rusefi.autotune.LiveTrims;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;


/** Formats the target ranges, trim status and warnings shared by the readiness checklist and live tuning confirmation. */
final class VeStartLines {
    static final String STOP_BURN = "Stop automatically burns the whole working tune after live VE changes, including other pending edits.";
    static final String NO_TARGET = "Your target table could not be read.";

    private VeStartLines() {
    }

    static String review(AutotuneSession session, LiveTrims trims, boolean fresh, String blocker) {
        List<String> lines = new ArrayList<>();
        List<AutotuneSession.Table> tables = session.snapshot().tables;
        for (int bank = 0; bank < tables.size(); bank++) {
            AutotuneSession.Table table = tables.get(bank);
            String state = table.stopMessage;
            if (state == null) {
                state = fresh && Double.isFinite(session.readout(bank))
                    ? "Wideband reading available" : "Waiting for a valid wideband reading";
            }
            lines.add(table.title + " · " + state);
        }
        lines.addAll(facts(session, trims, blocker));
        return String.join("\n", lines);
    }

    static List<String> facts(AutotuneSession session, LiveTrims trims, String blocker) {
        List<String> lines = new ArrayList<>();
        lines.addAll(target(session));
        String enrichment = session.displayEnrichment().startSentence();
        if (!enrichment.isEmpty()) {
            lines.add(enrichment);
        }
        lines.add(trims == null ? "LTFT correction off" : trims.status());
        lines.add(blocker == null ? "Lean rescue is optional and starts off." : blocker);
        if (session.keepsDetector()) {
            lines.add("The console can resend an unchanged rear VE cell to keep corrections suspended. "
                + "The mixture can shift as corrections resume after Stop.");
        }
        lines.add("Fix exhaust leaks first. They can cause false lean readings.");
        lines.add("Start uses fresh samples and writes VE automatically to ECU RAM. " + VeStartCopy.START_LINE);
        lines.add(STOP_BURN);
        return lines;
    }

    static List<String> target(AutotuneSession session) {
        List<String> titles = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        List<Double[][]> values = new ArrayList<>();
        for (AutotuneSession.Target target : session.targets()) {
            titles.add(target.title);
            fields.add(target.field);
            values.add(target.values);
        }
        return target(titles, fields, values);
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
