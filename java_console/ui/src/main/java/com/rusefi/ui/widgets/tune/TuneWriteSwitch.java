package com.rusefi.ui.widgets.tune;

import com.rusefi.ui.widgets.SegmentedControl;

import javax.swing.*;


/**
 * [tag:ram_write_mode] The ECU RAM write "Auto | Manual" switch, on the tune toolbar right after the Write
 * pen it governs (Tuning toolbar, its Gauges copy and their placeholder). Every copy follows
 * {@link TuneWriteSettings}, so a change made in one shows in all.
 */
public final class TuneWriteSwitch {
    static final String LABEL = "ECU RAM write";
    static final String AUTO = "Auto";
    static final String MANUAL = "Manual";

    private TuneWriteSwitch() {
    }

    public static JComponent create(TuneWriteSettings settings) {
        JToggleButton auto = segment(AUTO, "Each tune change is sent to ECU RAM as you make it; Write stays off");
        JToggleButton manual = segment(MANUAL, "Tune changes wait in the console until Write to ECU (Ctrl+W)");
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
        return control(auto, manual);
    }

    /** The same switch, disabled and showing Auto, holding its place until the live one is built. */
    public static JComponent createPlaceholder() {
        JToggleButton auto = segment(AUTO, "");
        JToggleButton manual = segment(MANUAL, "");
        ButtonGroup group = new ButtonGroup();
        group.add(auto);
        group.add(manual);
        auto.setSelected(true);
        auto.setEnabled(false);
        manual.setEnabled(false);
        return control(auto, manual);
    }

    private static JToggleButton segment(String text, String what) {
        JToggleButton segment = SegmentedControl.segment(text);
        segment.getAccessibleContext().setAccessibleName(LABEL + ": " + text);
        if (!what.isEmpty()) {
            segment.setToolTipText(TuneControlIcons.tooltip(LABEL + ": " + text, what));
        }
        return segment;
    }

    private static JComponent control(JToggleButton auto, JToggleButton manual) {
        SegmentedControl control = new SegmentedControl(auto, manual);
        control.getAccessibleContext().setAccessibleName(LABEL);
        return control;
    }
}
