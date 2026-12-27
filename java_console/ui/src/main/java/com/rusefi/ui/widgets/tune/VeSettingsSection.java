package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.List;

/**
 * The change limits and the sample filters, closed by default and remembered. Closed, one line names the limits in
 * force. While live tuning writes everything stays readable but locked, with the reason.
 */
final class VeSettingsSection extends JPanel {
    static final String OPEN_KEY = "settings_open";
    static final String TITLE = "Settings";
    static final String FILTERS_TITLE = "Sample filters: learn only while";
    static final String FILTERS_LOCKED = "Live tuning is running with these filters. Press Stop to change them.";
    /** [tag:ve_lean_rescue] The rich-only trim clear's setting, on by default. */
    static final String RESCUE_KEY = "clear_starving_trims";
    static final String RESCUE_TEXT = "Clear old ECU trims that starve a lean cylinder";
    static final String RESCUE_TIP = "While live tuning writes and the ECU's short-term trim keeps adding fuel over an "
        + "old trim that takes fuel out, live tuning sets the old trims near that point to 0 and asks the ECU to save "
        + "them. This only ever adds fuel, but it changes what the ECU has learned. Off: no trim is ever written; an "
        + "old trim can then keep a cylinder lean after a start, a fuel cut or at idle.";
    static final String TRIMS_TITLE = "ECU trims";
    /**
     * [tag:ve_wait_for_warm] Whether nothing is learned while the tune adds warm-up (coolant temperature) enrichment; on
     * by default.
     */
    static final String WAIT_FOR_WARM_KEY = "wait_for_warm";
    static final String WAIT_FOR_WARM_TEXT = "Wait for warm-up enrichment to end";
    static final String WAIT_FOR_WARM_TIP = "While the tune adds fuel for coolant temperature (warm-up enrichment), "
        + "readings are not learned: a cold engine needs that fuel, and its readings do not describe a warm engine. "
        + "The VE gets no fuel for a lean cell meanwhile either. Clear this only for a tune that keeps adding coolant "
        + "fuel when the engine is fully warm. It acts on the readings that come after a change; while live tuning "
        + "writes it is locked, press Stop to change it.";
    static final String LIVE_TITLE = "Live tuning";
    /** [tag:ve_readout_smoothing] How calm the cylinder cards' two big numbers read; Normal by default. */
    static final String READOUT_KEY = "readout_smoothing";
    static final String READOUT_TEXT = "Read-out smoothing:";
    static final String READOUT_TIP = "Calms only the two big AFR (or lambda) numbers on the cylinder cards, so that "
        + "they are easier to read. Normal shows the middle of the last half second of readings and changes at most 3 "
        + "times a second; Strong the last 0.8 s, at most 2 times a second. A real change then shows about half a "
        + "second later (Strong: about a second). Off shows each reading as it comes. The tool keeps learning from "
        + "every reading, and the target, the colours and the LEAN warning do not wait. You can change this while "
        + "live tuning runs.";
    /** Height of the open section against the pane's, so that the tables keep the rest. */
    static final double MAX_SHARE = 0.4;

    /** The stored setting: on unless it says "false"; a missing or damaged value means the default, on. */
    static boolean rescueOn(@org.jetbrains.annotations.Nullable String stored) {
        return stored == null || !"false".equalsIgnoreCase(stored.trim());
    }

    /**
     * [tag:ve_wait_for_warm] The stored setting: on unless it says "false"; a missing or damaged value means the
     * default, on.
     */
    static boolean waitForWarmOn(@Nullable String stored) {
        return rescueOn(stored);
    }

    final JToggleButton toggle = new JToggleButton(TITLE);
    /** The limits in force, in one line. */
    final JLabel summary;
    final JPanel filters = new JPanel(new GridBagLayout());
    final JLabel filtersNote = new JLabel();
    /** The rich-only trim clear's setting; it can change any time, also while live tuning writes. */
    final JCheckBox rescue = new JCheckBox(RESCUE_TEXT);
    /** [tag:ve_wait_for_warm] Acts on the next frames; locked while live tuning writes, like the limits and filters. */
    final JCheckBox waitForWarm = new JCheckBox(WAIT_FOR_WARM_TEXT);
    /** [tag:ve_readout_smoothing] Display only: it can change any time, also while live tuning writes. */
    final JComboBox<VeReadoutSmoother.Mode> readout = new JComboBox<>(VeReadoutSmoother.Mode.values());
    private final JScrollPane body;
    /** The toggle and the limits line. */
    private final JPanel header;
    /** The filters and the change limits, side by side when both fit whole, else one below the other. */
    final JPanel content;
    private boolean revealLimits;
    /**
     * The height of the pane that the rest of it keeps; the open section takes
     * at most what is left.
     */
    java.util.function.IntSupplier kept = () -> 0;
    /** Called after the section opened or closed. */
    Runnable toggled = () -> {
    };
    private final Node settings;
    private final Runnable save;
    private final java.util.function.Consumer<Boolean> setLimitsEditable;

    VeSettingsSection(Node settings, Runnable save, JComponent limitsPanel,
                      java.util.function.Consumer<Boolean> setLimitsEditable, JLabel summary) {
        super(new BorderLayout(0, 4));
        this.settings = settings;
        this.save = save;
        this.setLimitsEditable = setLimitsEditable;
        this.summary = summary;
        toggle.setMnemonic(KeyEvent.VK_G);
        toggle.setToolTipText("Change limits, sample filters and what live tuning may do to the ECU's trims (Alt+G)");
        toggle.getAccessibleContext().setAccessibleName("Settings: change limits, sample filters and the ECU trims "
            + "setting");
        header = new JPanel(new BorderLayout(10, 0));
        header.add(toggle, BorderLayout.WEST);
        header.add(summary, BorderLayout.CENTER);
        add(header, BorderLayout.NORTH);
        JPanel filterBox = new JPanel(new BorderLayout(0, 2));
        filterBox.setBorder(BorderFactory.createTitledBorder(FILTERS_TITLE));
        filterBox.add(filters, BorderLayout.NORTH);
        filterBox.add(filtersNote, BorderLayout.SOUTH);
        content = new JPanel(new SideBySide(filterBox, limitsPanel));
        content.add(filterBox);
        content.add(limitsPanel);
        JPanel trims = new JPanel(new BorderLayout());
        trims.setBorder(BorderFactory.createTitledBorder(TRIMS_TITLE));
        rescue.setSelected(rescueOn(settings.getProperty(RESCUE_KEY, null)));
        rescue.setToolTipText(VeMessageArea.tooltipHtml(RESCUE_TIP));
        rescue.getAccessibleContext().setAccessibleDescription(RESCUE_TIP);
        rescue.addItemListener(e -> {
            String value = Boolean.toString(rescue.isSelected());
            // A missing or damaged stored value is written as what the box shows.
            if (!value.equals(settings.getProperty(RESCUE_KEY, null))) {
                settings.setProperty(RESCUE_KEY, value);
                save.run();
            }
        });
        trims.add(rescue, BorderLayout.WEST);
        JPanel live = new JPanel(new BorderLayout());
        live.setBorder(BorderFactory.createTitledBorder(LIVE_TITLE));
        waitForWarm.setSelected(waitForWarmOn(settings.getProperty(WAIT_FOR_WARM_KEY, null)));
        waitForWarm.setToolTipText(VeMessageArea.tooltipHtml(WAIT_FOR_WARM_TIP));
        waitForWarm.getAccessibleContext().setAccessibleDescription(WAIT_FOR_WARM_TIP);
        waitForWarm.addItemListener(e -> {
            String value = Boolean.toString(waitForWarm.isSelected());
            // A missing or damaged stored value is written as what the box shows.
            if (!value.equals(settings.getProperty(WAIT_FOR_WARM_KEY, null))) {
                settings.setProperty(WAIT_FOR_WARM_KEY, value);
                save.run();
            }
        });
        readout.setSelectedItem(VeReadoutSmoother.Mode.of(settings.getProperty(READOUT_KEY, null)));
        readout.setToolTipText(VeMessageArea.tooltipHtml(READOUT_TIP));
        readout.getAccessibleContext().setAccessibleName("Read-out smoothing");
        readout.getAccessibleContext().setAccessibleDescription(READOUT_TIP);
        readout.addItemListener(e -> {
            String value = ((VeReadoutSmoother.Mode) readout.getSelectedItem()).stored();
            // A missing or damaged stored value is written as what the box shows.
            if (!value.equals(settings.getProperty(READOUT_KEY, null))) {
                settings.setProperty(READOUT_KEY, value);
                save.run();
            }
        });
        JLabel readoutLabel = new JLabel(READOUT_TEXT);
        readoutLabel.setLabelFor(readout);
        readoutLabel.setToolTipText(VeMessageArea.tooltipHtml(READOUT_TIP));
        JPanel readoutLine = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
        readoutLine.add(readoutLabel);
        readoutLine.add(readout);
        JPanel liveBoxes = new JPanel(new GridLayout(0, 1));
        liveBoxes.add(waitForWarm);
        liveBoxes.add(readoutLine);
        live.add(liveBoxes, BorderLayout.WEST);
        int gap = com.formdev.flatlaf.util.UIScale.scale(6);
        JPanel boxes = new JPanel(new GridLayout(0, 1, 0, gap));
        boxes.add(trims);
        boxes.add(live);
        JPanel view = new JPanel(new BorderLayout(0, gap));
        view.add(content, BorderLayout.CENTER);
        view.add(boxes, BorderLayout.SOUTH);
        body = new JScrollPane(view) {
            @Override
            public Dimension getPreferredSize() {
                Dimension size = super.getPreferredSize();
                Container pane = VeSettingsSection.this.getParent();
                if (pane == null || pane.getHeight() <= 0) {
                    return size;
                }
                int most = (int) (pane.getHeight() * MAX_SHARE);
                // What the pane keeps for the rest: the cylinder cards are never cut for the settings.
                int left = pane.getHeight() - kept.getAsInt() - header.getPreferredSize().height
                    - ((BorderLayout) VeSettingsSection.this.getLayout()).getVgap();
                return new Dimension(size.width, Math.max(0, Math.min(size.height, Math.min(most, left))));
            }

            @Override
            public void doLayout() {
                super.doLayout();
                if (revealLimits && getViewport().getExtentSize().height > 0) {
                    revealLimits = false;
                    getViewport().doLayout();
                    getViewport().getView().doLayout();
                    Point at = SwingUtilities.convertPoint(limitsPanel.getParent(), limitsPanel.getLocation(),
                        getViewport().getView());
                    int most = getViewport().getView().getHeight() - getViewport().getExtentSize().height;
                    getViewport().setViewPosition(new Point(0, Math.max(0, Math.min(at.y, most))));
                }
            }
        };
        body.setBorder(BorderFactory.createEmptyBorder());
        body.getVerticalScrollBar().setUnitIncrement(16);
        add(body, BorderLayout.CENTER);
        boolean open = Boolean.parseBoolean(settings.getProperty(OPEN_KEY, "false"));
        toggle.setSelected(open);
        body.setVisible(open);
        icon();
        toggle.addItemListener(e -> setOpen(toggle.isSelected()));
    }

    /** Opens the section with the change limits in view, because an entry there blocks Start or Apply. */
    void openAtLimits() {
        revealLimits = true;
        setOpen(true);
        body.revalidate();
    }

    boolean isOpen() {
        return toggle.isSelected();
    }

    /** Opens or closes the section and remembers it. */
    void setOpen(boolean open) {
        if (toggle.isSelected() != open) {
            // The item listener comes back here.
            toggle.setSelected(open);
            return;
        }
        body.setVisible(open);
        icon();
        String value = Boolean.toString(open);
        if (!value.equals(settings.getProperty(OPEN_KEY, "false"))) {
            settings.setProperty(OPEN_KEY, value);
            save.run();
        }
        toggled.run();
        revalidate();
        repaint();
    }

    private void icon() {
        toggle.setIcon(UIManager.getIcon(toggle.isSelected() ? "Tree.expandedIcon" : "Tree.collapsedIcon"));
    }

    /** Puts the filters' lines in, one per filter the operator can see. */
    void setFilters(List<VeFilterRow> rows) {
        filters.removeAll();
        int y = 0;
        for (VeFilterRow row : rows) {
            if (VeFilterRow.hidden(row.rule)) {
                continue;
            }
            filters.add(row.name, cell(0, y, 0));
            if (row.limit != null) {
                filters.add(row.limit, cell(1, y, 0));
                filters.add(row.unit, cell(2, y, 0));
            }
            filters.add(row.now, cell(3, y, 0));
            filters.add(row.mark, cell(4, y, 1));
            y++;
        }
        if (y == 0) {
            filters.add(new JLabel("This INI has no sample filters."), cell(0, 0, 1));
        }
        filters.revalidate();
        filters.repaint();
    }

    private static GridBagConstraints cell(int x, int y, double weight) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = x;
        c.gridy = y;
        c.weightx = weight;
        c.anchor = GridBagConstraints.LINE_START;
        c.insets = new Insets(1, 4, 1, 12);
        if (x == 1) {
            c.fill = GridBagConstraints.HORIZONTAL;
            c.ipadx = 30;
        }
        return c;
    }

    /** The two boxes are side by side now. */
    boolean sideBySide() {
        return ((SideBySide) content.getLayout()).fits(content.getWidth());
    }

    /**
     * Places the first box left of the second when both fit whole at the width the section has; the second takes the
     * rest. Otherwise one below the other, both as wide as the section. The height follows from the width, so a
     * narrower window stacks them and the section scrolls instead of cutting anything.
     */
    private final class SideBySide implements LayoutManager {
        private static final int GAP = 12;
        private final Component first;
        private final Component second;

        SideBySide(Component first, Component second) {
            this.first = first;
            this.second = second;
        }

        boolean fits(int width) {
            return width > 0 && first.getPreferredSize().width + GAP + second.getPreferredSize().width <= width;
        }

        /** The width the boxes get: the section's, less the scroll pane's insets and a vertical scroll bar. */
        private int width(Container parent) {
            if (VeSettingsSection.this.getWidth() <= 0) {
                return parent.getWidth();
            }
            Insets insets = body.getInsets();
            JScrollBar bar = body.getVerticalScrollBar();
            return VeSettingsSection.this.getWidth() - insets.left - insets.right
                - (bar.isVisible() ? bar.getWidth() : 0);
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            Dimension a = first.getPreferredSize();
            Dimension b = second.getPreferredSize();
            if (fits(width(parent))) {
                return new Dimension(a.width + GAP + b.width, Math.max(a.height, b.height));
            }
            return new Dimension(Math.max(a.width, b.width), a.height + GAP / 2 + b.height);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            return preferredLayoutSize(parent);
        }

        @Override
        public void layoutContainer(Container parent) {
            int width = parent.getWidth();
            Dimension a = first.getPreferredSize();
            if (fits(width)) {
                int height = parent.getHeight();
                first.setBounds(0, 0, a.width, height);
                second.setBounds(a.width + GAP, 0, width - a.width - GAP, height);
            } else {
                first.setBounds(0, 0, width, a.height);
                second.setBounds(0, a.height + GAP / 2, width, parent.getHeight() - a.height - GAP / 2);
            }
        }

        @Override
        public void addLayoutComponent(String name, Component comp) {
        }

        @Override
        public void removeLayoutComponent(Component comp) {
        }
    }

    /**
     * @param locked why nothing can change now, or null
     */
    void setLocked(@Nullable String locked, List<VeFilterRow> rows) {
        for (VeFilterRow row : rows) {
            if (row.limit != null) {
                row.limit.setEnabled(locked == null && row.rule.isUserAdjustable());
            }
        }
        filtersNote.setText(locked == null ? "" : FILTERS_LOCKED);
        setLimitsEditable.accept(locked == null);
        waitForWarm.setEnabled(locked == null);
    }
}
