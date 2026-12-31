package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.ApplyReview;
import com.rusefi.autotune.AutotuneSession;

import javax.swing.*;
import java.awt.*;
import java.util.Arrays;
import java.util.Locale;

/**
 * Presents a fixed proposal for bank selection and confirmation. Incoming polls must never silently replace the
 * values the operator reviewed.
 */
final class VeApplyWindow {
    private final VeAutotunePane pane;
    private final AutotuneSession owner;
    final boolean[] selected;
    final JPanel content = new JPanel(new BorderLayout(8, 8));
    final JPanel choices = new JPanel(new GridLayout(0, 1));
    private final JTextArea details = new JTextArea(16, 56);
    private final javax.swing.table.DefaultTableModel changes = new javax.swing.table.DefaultTableModel(
            new String[]{"Table", "RPM", "Load", "Old VE", "New VE"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final JButton confirm = new JButton("Apply to ECU RAM");
    ApplyReview shown;

    VeApplyWindow(VeAutotunePane pane, AutotuneSession owner) {
        this.pane = pane;
        this.owner = owner;
        selected = new boolean[owner.snapshot().tables.size()];
        Arrays.fill(selected, true);
        for (AutotuneSession.Table bank : owner.snapshot().tables) {
            int index = choices.getComponentCount();
            JCheckBox box = new JCheckBox("Use ride data for " + bank.title, true);
            choices.add(box);
            box.addActionListener(e -> {
                selected[index] = box.isSelected();
                update();
            });
        }
        details.setEditable(false);
        details.setLineWrap(true);
        details.setWrapStyleWord(true);
        content.add(choices, BorderLayout.NORTH);
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Summary", new JScrollPane(details));
        tabs.addTab("Changed cells", new JScrollPane(new JTable(changes)));
        content.add(tabs);
        update();
    }

    private void update() {
        shown = owner.selectedReview(selected);
        changes.setRowCount(0);
        for (ApplyReview.Bank bank : shown.banks) {
            for (int row = 0; row < bank.rows(); row++) {
                for (int col = 0; col < bank.columns(); col++) {
                    double before = bank.originalVe(row, col);
                    double after = bank.proposedVe(row, col);
                    if (before != after) {
                        changes.addRow(new Object[]{bank.title, bank.rpm(col), bank.load(row) + " " + bank.loadUnit,
                            before, after});
                    }
                }
            }
        }
        String problem = pane.applyProblem(owner, shown);
        confirm.setEnabled(problem == null);
        details.setText(describe(shown) + (problem == null ? "" : "\n" + problem));
        details.setCaretPosition(0);
    }

    void open() {
        JOptionPane dialog = new JOptionPane(content, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION,
            null, new Object[]{confirm, "Cancel"}, "Cancel");
        JDialog window = dialog.createDialog(pane, "Review VE changes");
        confirm.addActionListener(e -> {
            pane.refresh();
            String problem = pane.applyProblem(owner, shown);
            if (problem == null && !shown.sameProposal(owner.selectedReview(selected))) {
                problem = "The proposal changed. Review the updated values.";
            }
            if (problem != null) {
                JOptionPane.showMessageDialog(window, problem);
                window.dispose();
                return;
            }
            window.dispose();
            pane.apply(owner, shown, selected);
        });
        window.setVisible(true);
        window.dispose();
    }

    static String describe(ApplyReview plan) {
        if (plan.refusal != null) {
            return plan.refusal;
        }
        StringBuilder text = new StringBuilder(plan.usesTrimPage
            ? "Uses verified live LTFT values. Apply transfers trims to VE and clears BOTH banks."
            : "LTFT correction is disabled.");
        if (plan.learnedCells() > 0 && plan.learnedCells() < 5) {
            text.append("\nFew cells change. Check for steps against neighboring cells.");
        }
        if (plan.usesTrimPage) {
            text.append("\nDeselection excludes ride data only. Undo will not restore cleared trims. Burn before switching off.");
        }
        for (ApplyReview.Bank bank : plan.banks) {
            text.append("\n\n").append(bank.title).append("\n")
                .append(bank.learned).append(" cells changed by samples · ").append(bank.limited)
                .append(" limited · ").append(bank.highLoad).append(" at high load");
            if (bank.learned > 0) {
                text.append(String.format(Locale.ROOT, "\nFuel change %+.2f%% to %+.2f%%", bank.minPercent, bank.maxPercent));
            }
            if (plan.usesTrimPage) {
                text.append("\n").append(bank.trimOnly).append(" trim-only changes · ").append(bank.bounded)
                    .append(" trims constrained by VE bounds");
                if (bank.leftOut > 0) {
                    text.append(String.format(Locale.ROOT, "\n%d high-load trims excluded, up to %.2f%% more fuel",
                        bank.leftOut, bank.leftOutGain));
                }
            }
        }
        if (plan.ratioWarnings > 0) {
            text.append("\n\nBank VE values differ by over 30% in ").append(plan.ratioWarnings).append(" cells.");
        }
        return text.append("\n\nApply edits the working tune. Burn separately to keep changes after power off.").toString();
    }

}
