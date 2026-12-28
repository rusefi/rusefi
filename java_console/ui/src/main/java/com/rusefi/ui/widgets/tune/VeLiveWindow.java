package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession;
import com.rusefi.autotune.Limits;

import javax.swing.*;
import java.awt.*;
import java.util.List;

/** Explicit consent for one run on the displayed tables and limits. */
final class VeLiveWindow {
    final JPanel panel = new JPanel();
    final JCheckBox[] choices;
    final JButton start = new JButton("Start live tuning");
    private boolean confirmed;

    VeLiveWindow(List<AutotuneSession.Table> tables, Limits limits) {
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.add(new JLabel("Start with fresh samples and write VE changes automatically to ECU RAM."));
        panel.add(new JLabel("Stop leaves changes in RAM. Review and Burn separately in Tuning."));
        panel.add(new JLabel("LTFT stays in place. The tuning detector may suspend corrections during the run."));
        panel.add(new JLabel("With detection enabled, the console can resend an unchanged rear VE cell to keep corrections suspended."));
        panel.add(new JLabel("When corrections resume after Stop, the mixture can shift while trims relearn."));
        panel.add(new JLabel("Monitor lambda. Stop and reduce load if the engine runs lean."));
        panel.add(new JLabel("High-load fuel additions can go out immediately. Other changes wait at least one second between writes."));
        panel.add(new JLabel(limits.toString()));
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
