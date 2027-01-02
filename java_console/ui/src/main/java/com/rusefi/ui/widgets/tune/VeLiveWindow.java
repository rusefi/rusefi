package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession;

import javax.swing.*;
import java.awt.*;
import java.util.List;

/** Explicit consent for one run on the displayed tables and limits. */
final class VeLiveWindow {
    final JPanel panel = new JPanel();
    final JCheckBox[] choices;
    final JCheckBox rescue = new JCheckBox("Allow lean rescue to clear negative LTFT cells and save the trim page");
    final JButton start = new JButton("Start live tuning");
    private boolean confirmed;

    VeLiveWindow(List<AutotuneSession.Table> tables, String limits, String review) {
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        JTextArea facts = new JTextArea(review, 10, 62);
        facts.setLineWrap(true);
        facts.setWrapStyleWord(true);
        facts.setEditable(false);
        facts.setCaretPosition(0);
        panel.add(new JScrollPane(facts));
        panel.add(new JLabel("Monitor lambda. Stop and reduce load if the engine runs lean."));
        panel.add(new JLabel("High-load fuel additions can go out immediately. Other changes wait at least one second between writes."));
        panel.add(new JLabel(limits));
        choices = new JCheckBox[tables.size()];
        for (int i = 0; i < choices.length; i++) {
            AutotuneSession.Table table = tables.get(i);
            JCheckBox box = new JCheckBox(table.title);
            choices[i] = box;
            box.setEnabled(table.stopMessage == null);
            box.setToolTipText(table.stopMessage);
            box.addItemListener(e -> start.setEnabled(selection() != null));
            panel.add(box);
        }
        rescue.setEnabled(false);
        panel.add(rescue);
        panel.add(new JLabel("Optional rescue adds fuel. It saves trims separately from VE Burn. Restore VE cannot undo it."));
        panel.add(new JLabel(VeStartLines.STOP_BURN));
        start.setEnabled(false);
        start.addActionListener(e -> {
            confirmed = selection() != null;
            Window window = SwingUtilities.getWindowAncestor(panel);
            if (window instanceof JDialog) {
                window.dispose();
            }
        });
    }

    boolean[] selection() {
        boolean[] selected = new boolean[choices.length];
        boolean any = false;
        for (int i = 0; i < choices.length; i++) {
            selected[i] = choices[i].isEnabled() && choices[i].isSelected();
            any |= selected[i];
        }
        return any ? selected : null;
    }

    boolean[] open(Component parent) {
        JOptionPane.showOptionDialog(parent, panel, "Live VE tuning", JOptionPane.DEFAULT_OPTION,
            JOptionPane.WARNING_MESSAGE, null, new Object[]{"Cancel", start}, "Cancel");
        return confirmed ? selection() : null;
    }
}
