package com.rusefi.ui.widgets.tune;

import com.formdev.flatlaf.util.UIScale;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * The window that asks before Apply: what each table gets, what happens to the learned trims, warnings and what
 * comes next. Its text is built from a plan by {@link #content}; the dialog itself is a {@link Chooser}.
 */
final class VeApplyWindow {
    static final String TITLE = "Apply VE Autotune";
    static final String APPLY = "Apply to ECU";
    static final String CANCEL = "Cancel";
    static final String TRIMS = "The ECU has learned trims. The engine must be stopped while they are moved into the "
        + "VE (a few seconds). They are moved into the VE tables and then cleared, so the same error is not corrected "
        + "twice. This also happens in cells and tables the ride does not change, "
        + "so their fuel stays as it is";
    /** After {@link #TRIMS} or {@link #MOVE_TEXT} while cells are left out of the fold. */
    static final String EXCEPT_LEFT_OUT = ", except the cells left out below.";
    /** Said after the trims paragraph ([tag:ve_trim_move]). */
    static final String NO_UNDO = "This cannot be undone with Undo.";
    /** The fold tick's words ([tag:ve_trim_left_out]). */
    static final String FOLD = "Also move the large negative trims at high load into the VE";

    /**
     * What happens to the large negative high-load trims, or null when there are none: left out, they are cleared and
     * those cells get more fuel; folded, they keep today's fuel.
     * @param plan the plan as chosen
     * @param unfolded the same plan without the fold, which counts the cells
     */
    @Nullable
    static String leftOut(VeApplyPlan plan, VeApplyPlan unfolded) {
        int cells = unfolded.leftOutCells();
        if (cells == 0) {
            return null;
        }
        String which = String.format(Locale.ROOT, "%d %s at high load %s a negative trim of %s %% or more, or at the "
                + "ECU's limit: %s", cells, cells == 1 ? "cell" : "cells", cells == 1 ? "has" : "have",
            VeLimits.number(VeApplyPlan.LEFT_OUT_TRIM * 100), unfolded.leftOutWhere());
        if (plan.foldsHighLoad) {
            return which + String.format(Locale.ROOT, ". Ticked: these trims, up to %s %%, are moved into the VE too, "
                + "so their fuel stays as it is.", VeLimits.number(Math.round(unfolded.leftOutWorstTrim() * 1000)
                / 10.0));
        }
        return which + String.format(Locale.ROOT, ". Large trims at high load are often learned from short, unsteady "
            + "pulls and may be wrong, so by default these cells keep their VE and their trims are cleared: they get "
            + "up to %s %% more fuel until you tune them live. Tick the box to move those trims in as well.",
            VeLimits.number(Math.round(unfolded.leftOutGainPercent() * 10) / 10.0));
    }

    private VeApplyWindow() {
    }

    /** Asks which tables to apply; null when the user cancels. */
    interface Chooser {
        @Nullable
        boolean[] choose(Component parent, boolean[] initial, Function<boolean[], VeApplyPlan> planFor);
    }

    /** What the window says about one plan. */
    static final class Content {
        final List<String> tableLines;
        /** What happens to the learned trims, null when none are moved. */
        @Nullable
        final String trims;
        final List<String> warnings;
        final String next;

        Content(List<String> tableLines, @Nullable String trims, List<String> warnings, String next) {
            this.tableLines = Collections.unmodifiableList(tableLines);
            this.trims = trims;
            this.warnings = Collections.unmodifiableList(warnings);
            this.next = next;
        }
    }

    static Content content(VeApplyPlan plan) {
        List<String> lines = new ArrayList<>();
        for (VeApplyPlan.Table table : plan.tables) {
            lines.add(tableLine(table));
        }
        List<String> warnings = new ArrayList<>();
        int learned = plan.learnedCells();
        if (learned == 0) {
            warnings.add("The ride data changes no cell.");
        } else if (learned < VeApplyPlan.FEW_CELLS) {
            warnings.add(String.format(Locale.ROOT, "Only %d %s change. The cells around them keep their values, so "
                + "check the table for steps.", learned, learned == 1 ? "cell" : "cells"));
        }
        if (plan.highLoadCells() > 0) {
            warnings.add(String.format(Locale.ROOT, "%d %s change at high load (%s). Each change there is at most %s.",
                plan.highLoadCells(), plan.highLoadCells() == 1 ? "cell" : "cells",
                plan.tables.get(0).tune.highLoadFrom(plan.limits), plan.limits.highLoadStepText()));
        }
        if (plan.ratioCells > 0) {
            VeAutotune first = plan.tables.get(0).tune;
            VeAutotune second = plan.tables.get(1).tune;
            String load = VeLimits.number(first.ve.y[plan.ratioRow], first.ve.yRatio)
                + (first.loadUnit.isEmpty() ? "" : " " + first.loadUnit);
            warnings.add(String.format(Locale.ROOT, "%s and %s differ by more than %.0f %% in %d %s, most at %.0f RPM, "
                    + "load %s (%s is %.2f times %s). Check them before riding hard.", second.ve.title, first.ve.title,
                (VeApplyPlan.MAX_CYLINDER_RATIO - 1) * 100, plan.ratioCells, plan.ratioCells == 1 ? "cell" : "cells",
                first.ve.x[plan.ratioCol], load, second.ve.title, plan.worstRatio, first.ve.title));
        }
        if (plan.trimBoundedCells() > 0) {
            warnings.add(String.format(Locale.ROOT, "%d %s cannot take their whole trim within the table's minimum and "
                + "maximum, so their fuel changes.", plan.trimBoundedCells(),
                plan.trimBoundedCells() == 1 ? "cell" : "cells"));
        }
        String next = "The new VE goes to the ECU now, not burned. Ride to check it, then press Burn to ECU in Tuning to keep it."
            + (plan.movesTrims ? " After the Burn the ECU is asked to save the cleared trims; with an SD card it saves "
            + "them once USB is unplugged with the ignition on. Press Burn to ECU before switching the ignition off: "
            + "the ECU may save the cleared trims by itself, and then the old VE would run without them." : "");
        return new Content(lines, !plan.movesTrims ? null : plan.leftOutCells() > 0 ? TRIMS + EXCEPT_LEFT_OUT : TRIMS
            + ".", warnings, next);
    }

    static String tableLine(VeApplyPlan.Table table) {
        String title = table.tune.ve.title;
        if (!table.selected) {
            return title + ": not changed by this ride";
        }
        if (table.learned == 0) {
            return title + ": no cell has enough data to change";
        }
        String line = String.format(Locale.ROOT, "%s: %d %s change, from %+.1f %% to %+.1f %%", title, table.learned,
            table.learned == 1 ? "cell" : "cells", table.minPercent, table.maxPercent);
        if (table.limited > 0) {
            line += String.format(Locale.ROOT, ", %d limited (need another ride)", table.limited);
        }
        return line;
    }

    /**
     * The modal dialog: a check box per table, Cancel is the default. When {@code initial} has one more element than
     * there are tables, it is the fold of large negative high-load trims ([tag:ve_trim_left_out]), shown as a check
     * box while there are such trims.
     */
    static final Chooser DIALOG = (parent, initial, planFor) -> {
        boolean[] chosen = initial.clone();
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        List<JCheckBox> boxes = new ArrayList<>();
        JLabel details = new JLabel();
        Content first = content(planFor.apply(chosen));
        int tables = first.tableLines.size();
        Runnable update = () -> details.setText(html(content(planFor.apply(chosen)), false,
            leftOutFor(chosen, tables, planFor)));
        for (int i = 0; i < tables; i++) {
            int index = i;
            JCheckBox box = new JCheckBox(first.tableLines.get(i), chosen[i]);
            box.addItemListener(e -> {
                chosen[index] = box.isSelected();
                Content now = content(planFor.apply(chosen));
                for (int k = 0; k < boxes.size(); k++) {
                    boxes.get(k).setText(now.tableLines.get(k));
                }
                update.run();
            });
            boxes.add(box);
            panel.add(box);
        }
        if (chosen.length > tables && leftOutFor(chosen, tables, planFor) != null) {
            JCheckBox fold = new JCheckBox(FOLD, chosen[tables]);
            fold.addItemListener(e -> {
                chosen[tables] = fold.isSelected();
                update.run();
            });
            panel.add(Box.createVerticalStrut(UIScale.scale(4)));
            panel.add(fold);
        }
        update.run();
        panel.add(Box.createVerticalStrut(UIScale.scale(8)));
        panel.add(details);
        Object[] options = {APPLY, CANCEL};
        int answer = JOptionPane.showOptionDialog(parent, panel, TITLE, JOptionPane.DEFAULT_OPTION,
            JOptionPane.WARNING_MESSAGE, null, options, CANCEL);
        return answer == 0 ? chosen : null;
    };

    static final String MOVE_TITLE = "Move learned trims into VE";
    static final String MOVE = "Move trims";
    /** What the tuner's own move does, before what happens at high load. */
    static final String MOVE_TEXT = "The ECU's learned trims are moved into the VE tables and then cleared, with the "
        + "engine stopped (a few seconds), so the same error is not corrected twice and the fuel stays as it is";
    /**
     * Said in bold right after {@link VeAutotunePane#MOVE_WHEN} in the move window when a live session ran since the
     * console opened.
     */
    static final String AFTER_LIVE = "You just tuned live: the trims left are mostly the ECU taking out warm-up or "
        + "hot-air fuel. Moving them is usually not wanted.";

    /**
     * The tuner's own move of the learned trims ([tag:ve_trim_left_out]): what it does, the large negative high-load
     * trims it leaves out and a box to fold them too. {@code initial} has one element per table, unused, and the fold.
     */
    static final Chooser MOVE_DIALOG = moveDialog(false);

    /** {@link #MOVE_DIALOG}, with {@link #AFTER_LIVE} when a live session ran since the console opened. */
    static Chooser moveDialog(boolean afterLive) {
        return (parent, initial, planFor) -> {
            boolean[] chosen = initial.clone();
            int tables = chosen.length - 1;
            JPanel panel = new JPanel();
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
            JLabel details = new JLabel();
            Runnable update = () -> details.setText(moveHtml(planFor.apply(chosen), leftOutFor(chosen, tables, planFor),
                afterLive));
            update.run();
            panel.add(details);
            if (leftOutFor(chosen, tables, planFor) != null) {
                JCheckBox fold = new JCheckBox(FOLD, chosen[tables]);
                fold.addItemListener(e -> {
                    chosen[tables] = fold.isSelected();
                    update.run();
                });
                panel.add(Box.createVerticalStrut(UIScale.scale(4)));
                panel.add(fold);
            }
            Object[] options = {MOVE, CANCEL};
            int answer = JOptionPane.showOptionDialog(parent, panel, MOVE_TITLE, JOptionPane.DEFAULT_OPTION,
                JOptionPane.WARNING_MESSAGE, null, options, CANCEL);
            return answer == 0 ? chosen : null;
        };
    }

    /** The move window's text as HTML for one label. */
    static String moveHtml(VeApplyPlan plan, @Nullable String leftOut) {
        return moveHtml(plan, leftOut, false);
    }

    /**
     * @param afterLive a live session ran since the console opened: {@link #AFTER_LIVE} comes after
     *                  {@link VeAutotunePane#MOVE_WHEN}
     */
    static String moveHtml(VeApplyPlan plan, @Nullable String leftOut, boolean afterLive) {
        StringBuilder text = new StringBuilder("<html><div style='width:520px'>");
        text.append(p()).append(escape(VeAutotunePane.MOVE_WHEN)).append("</p>");
        if (afterLive) {
            text.append(p()).append("<b>").append(escape(AFTER_LIVE)).append("</b></p>");
        }
        text.append(p()).append(escape(MOVE_TEXT + (leftOut != null ? EXCEPT_LEFT_OUT : ".") + " " + NO_UNDO))
            .append("</p>");
        if (leftOut != null) {
            text.append(p()).append(escape(leftOut)).append("</p>");
        }
        if (plan.trimBoundedCells() > 0) {
            text.append(p()).append(escape(String.format(Locale.ROOT, "%d %s cannot take their whole trim within "
                + "the table's minimum and maximum, so their fuel changes.", plan.trimBoundedCells(),
                plan.trimBoundedCells() == 1 ? "cell" : "cells"))).append("</p>");
        }
        return text.append(p()).append(escape(MOVE_NEXT)).append("</p></div></html>").toString();
    }

    /** A paragraph with a gap above it, scaled with the console's size. */
    private static String p() {
        return "<p style='margin-top:" + UIScale.scale(6) + "px'>";
    }

    static final String MOVE_NEXT = "The new VE goes to the ECU now, not burned. Press Burn to ECU in Tuning to keep "
        + "it, before switching the ignition off: the ECU may save the cleared trims by itself, and then the old VE "
        + "would run without them.";

    /** {@link #leftOut} for these choices; null without a fold element or without such trims. */
    @Nullable
    static String leftOutFor(boolean[] chosen, int tables, Function<boolean[], VeApplyPlan> planFor) {
        if (chosen.length <= tables) {
            return null;
        }
        boolean[] unfolded = chosen.clone();
        unfolded[tables] = false;
        return leftOut(planFor.apply(chosen), planFor.apply(unfolded));
    }

    /** Everything but the table lines, as HTML for one label; with the table lines when asked. */
    static String html(Content content, boolean withTables) {
        return html(content, withTables, null);
    }

    /** The same with what happens to the large negative high-load trims after the trims paragraph, when there. */
    static String html(Content content, boolean withTables, @Nullable String leftOut) {
        StringBuilder text = new StringBuilder("<html><div style='width:520px'>");
        if (withTables) {
            for (String line : content.tableLines) {
                text.append(escape(line)).append("<br>");
            }
        }
        if (content.trims != null) {
            text.append(p()).append(escape(content.trims + " " + NO_UNDO)).append("</p>");
        }
        if (leftOut != null) {
            text.append(p()).append(escape(leftOut)).append("</p>");
        }
        if (!content.warnings.isEmpty()) {
            text.append("<p><b>Check:</b></p><ul>");
            for (String warning : content.warnings) {
                text.append("<li>").append(escape(warning)).append("</li>");
            }
            text.append("</ul>");
        }
        return text.append("<p>").append(escape(content.next)).append("</p></div></html>").toString();
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
