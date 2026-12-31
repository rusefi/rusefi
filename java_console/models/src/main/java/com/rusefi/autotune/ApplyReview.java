package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Immutable preview of the VE values and warnings for each bank before Apply. Working trim pages describe the
 * proposed move but cannot prove the current contents of ECU RAM.
 */
public final class ApplyReview {
    final ApplyPlan plan;
    final double[][][] trims;
    public final String refusal;
    public final List<Bank> banks;
    public final int ratioWarnings;
    public final boolean usesTrimPage;

    public static final class Bank {
        public final String title;
        public final int learned, trimOnly, limited, highLoad, leftOut, bounded;
        public final double minPercent, maxPercent, leftOutGain;
        private final double[][] values;
        private final Double[][] original;
        private final Double[] rpm;
        private final Double[] load;
        public final String loadUnit;

        private Bank(ApplyPlan.Table table) {
            title = table.tune.ve.title;
            learned = table.learned;
            trimOnly = table.trimMoved;
            limited = table.limited;
            highLoad = table.highLoadLearned;
            leftOut = table.leftOut;
            bounded = table.trimBounded;
            minPercent = table.minPercent;
            maxPercent = table.maxPercent;
            leftOutGain = table.leftOutGain;
            values = table.newValues;
            original = Arrays.stream(table.tune.ve.values).map(Double[]::clone).toArray(Double[][]::new);
            rpm = table.tune.ve.x.clone();
            load = table.tune.ve.y.clone();
            loadUnit = table.tune.loadUnit;
        }

        public int rows() {
            return values.length;
        }

        public int columns() {
            return values[0].length;
        }

        public double rpm(int column) {
            return rpm[column];
        }

        public double load(int row) {
            return load[row];
        }

        public double originalVe(int row, int column) {
            return original[row][column];
        }

        public double proposedVe(int row, int column) {
            return values[row][column];
        }
    }

    ApplyReview(String refusal) {
        plan = null;
        trims = null;
        this.refusal = refusal;
        banks = Collections.emptyList();
        ratioWarnings = 0;
        usesTrimPage = false;
    }

    private ApplyReview(ApplyPlan plan, double[][][] trims) {
        this.plan = plan;
        this.trims = trims;
        refusal = null;
        List<Bank> copy = new ArrayList<>();
        for (ApplyPlan.Table table : plan.tables) {
            copy.add(new Bank(table));
        }
        banks = Collections.unmodifiableList(copy);
        ratioWarnings = plan.ratioCells;
        this.usesTrimPage = trims != null;
    }

    static ApplyReview create(IniFileModel ini, ConfigurationImage baseline, List<Autotune> tables,
                              Map<Integer, ConfigurationImage> pages) {
        double[][][] trims = null;
        if (LtftTrims.correctionEnabled(ini, baseline)) {
            if (!LtftTrims.veUsesFuelingLoad(ini, baseline)) {
                return new ApplyReview("VE and learned trims use different load axes.");
            }
            LtftTrims layout = LtftTrims.of(ini);
            ConfigurationImage page = layout == null ? null : pages.get(layout.page);
            if (page == null || layout.offset < 0 || layout.size > page.getContent().length - layout.offset) {
                return new ApplyReview("LTFT correction is enabled. A complete working trim page is required.");
            }
            trims = layout.parse(Arrays.copyOfRange(page.getContent(), layout.offset, layout.offset + layout.size),
                baseline.getByteOrder());
            if (trims == null) {
                return new ApplyReview("The working trim page contains invalid values.");
            }
        }
        return plan(baseline, tables, trims);
    }

    static ApplyReview plan(ConfigurationImage baseline, List<Autotune> tables, double[][][] trims) {
        boolean[] selected = new boolean[tables.size()];
        Arrays.fill(selected, true);
        return plan(baseline, tables, trims, selected);
    }

    static ApplyReview plan(ConfigurationImage baseline, List<Autotune> tables, double[][][] trims, boolean[] selected) {
        if (selected.length != tables.size()) {
            throw new IllegalArgumentException("Bank selection does not match the VE tables");
        }
        ApplyPlan plan = new ApplyPlan(baseline, tables, trims, selected, tables.get(0).limits());
        return plan.refusal == null ? new ApplyReview(plan, trims) : new ApplyReview(plan.refusal);
    }

    public int learnedCells() {
        return plan == null ? 0 : plan.learnedCells();
    }

    public boolean sameProposal(ApplyReview other) {
        return plan != null && other != null && other.plan != null
            && Arrays.deepEquals(plan.oldBytes(), other.plan.oldBytes())
            && Arrays.deepEquals(plan.newBytes(), other.plan.newBytes())
            && Arrays.deepEquals(trims, other.trims);
    }
}
