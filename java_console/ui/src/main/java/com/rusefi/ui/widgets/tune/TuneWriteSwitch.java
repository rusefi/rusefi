package com.rusefi.ui.widgets.tune;

import com.rusefi.ui.widgets.SegmentedControl;

import javax.swing.*;
import java.awt.*;

/**
 * [tag:ram_write_mode] "ECU RAM write  Auto | Manual" for the console's status strip, under every tab.
 * It follows {@link TuneWriteSettings}, so a change made anywhere shows here.
 */
public final class TuneWriteSwitch {
    static final String LABEL = "ECU RAM write";
    static final String AUTO = "Auto";
    static final String MANUAL = "Manual";

    private TuneWriteSwitch() {
    }

    public static JComponent create(TuneWriteSettings settings) {
        JToggleButton auto = SegmentedControl.segment(AUTO);
        JToggleButton manual = SegmentedControl.segment(MANUAL);
        auto.getAccessibleContext().setAccessibleName(LABEL + ": " + AUTO);
        manual.getAccessibleContext().setAccessibleName(LABEL + ": " + MANUAL);
        auto.setToolTipText(TuneControlIcons.tooltip(LABEL + ": " + AUTO,
            "Each tune change is sent to ECU RAM as you make it"));
        manual.setToolTipText(TuneControlIcons.tooltip(LABEL + ": " + MANUAL,
            "Tune changes wait in the console until Write to ECU (Ctrl+W)"));
        ButtonGroup group = new ButtonGroup();
        group.add(auto);
        group.add(manual);
        Runnable sync = () -> (settings.isManual() ? manual : auto).setSelected(true);
        sync.run();
        settings.addListener(() -> {
            if (SwingUtilities.isEventDispatchThread()) {
                sync.run();
            } else {
                SwingUtilities.invokeLater(sync);
            }
        });
        auto.addActionListener(e -> settings.setManual(false));
        manual.addActionListener(e -> settings.setManual(true));

        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row.setOpaque(false);
        row.add(new JLabel(LABEL));
        row.add(new SegmentedControl(auto, manual));
        return row;
    }
}
