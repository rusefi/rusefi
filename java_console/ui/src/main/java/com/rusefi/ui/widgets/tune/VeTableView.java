package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.util.WrapLayout;
import com.rusefi.ui.widgets.SegmentedControl;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * VE Autotune's tables: which cylinder (Rear, Front or Both), which view (VE, Change %, AFR error, Data, To do), a legend of the cell
 * marks with their counts, and locking of cells. Both cylinders sit side by side when every value stays readable,
 * one above the other when the height allows it, and otherwise Both is unavailable and says why. The choices are
 * saved with the pane's settings. Locks are kept per table until the console closes or {@link #forgetLocks} (an ECU
 * with another tune or other firmware); they act at once, also while live tuning writes.
 */
final class VeTableView extends JPanel {
    /** The Data view's tooltip: whose data its seconds count. */
    static final String DATA_TIP = "Seconds of steady running each cell collected, a changed cell's"
        + VeTableCells.SINCE_CHANGE;
    static final String CYLINDERS_KEY = "table_cylinders";
    static final String VIEW_KEY = "table_view";
    static final String BOTH = "both";
    private static final int GAP = 12;

    private final Node settings;
    private final Runnable save;
    private final LongSupplier clock;
    @Nullable
    private VeTableCells cells;
    final List<VeCellGrid> grids = new ArrayList<>();
    /** Locked cells per VE field, kept across a new set of tables of the same tune. */
    private final Map<String, boolean[][]> locks = new HashMap<>();
    final JToggleButton[] cylinders = {segment("Rear"), segment("Front"),
        segment("Both")};
    private final SegmentedControl cylinderSwitch = new SegmentedControl(cylinders);
    final Map<VeTableCells.View, JToggleButton> views = new EnumMap<>(VeTableCells.View.class);
    /** What the values of the view mean, with their unit. */
    final JLabel caption = new JLabel();
    final Action lock = new AbstractAction("Lock cells") {
        @Override
        public void actionPerformed(ActionEvent e) {
            lock(true);
        }
    };
    final Action unlock = new AbstractAction("Unlock") {
        @Override
        public void actionPerformed(ActionEvent e) {
            lock(false);
        }
    };
    final JButton lockButton = new JButton(lock);
    /** [tag:ve_cell_marks] The context menu's item for the selected cells. */
    static final String CLEAR_MARKS = "Clear touched marks";
    /** [tag:ve_cell_marks] The context menu's item for every cell of the tables shown. */
    static final String CLEAR_ALL_MARKS = "Clear all touched marks\u2026";
    /**
     * [tag:ve_cell_marks] Clears the touched marks of the selected cells, or with none selected of every cell of the
     * tables shown after a question that names the count. The VE stays as it is; Done is this session's judgement and
     * goes with Reset data, not here. In the tables' context menu: the choices row has no room for another button.
     */
    final Action clearMarks = new AbstractAction(CLEAR_MARKS) {
        @Override
        public void actionPerformed(ActionEvent e) {
            clearMarks(false);
        }
    };
    /** [tag:ve_cell_marks] Every cell of the tables shown, after a question that names the count. */
    final Action clearAllMarks = new AbstractAction(CLEAR_ALL_MARKS) {
        @Override
        public void actionPerformed(ActionEvent e) {
            clearMarks(true);
        }
    };
    /** Asks before every mark of the tables shown is cleared; tests answer themselves. */
    VeLiveWindow.Confirm clearConfirm = (parent, text) -> JOptionPane.showConfirmDialog(parent, text, CLEAR_MARKS,
        JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE) == JOptionPane.YES_OPTION;
    final Map<VeTableCells.Mark, JLabel> legend = new EnumMap<>(VeTableCells.Mark.class);
    /** The legend of the thin frame that stays on every cell whose fuel changed since Start. */
    final JLabel changedLegend = new JLabel(CHANGED + " 0", VeCellMarks.changedIcon(), SwingConstants.LEADING);
    /** The Change % view's two-sided scale: "Less fuel", the colours from orange through 0 to blue, "more fuel". */
    final JLabel changeKey = new JLabel(LESS_FUEL, new ScaleIcon(), SwingConstants.LEADING);
    static final String CHANGED = "Changed";
    /** [tag:ve_cell_need] The To do view's five looks with their counts, in place of the scale's key. */
    final Map<VeCellNeed.Look, JLabel> needLegend = new EnumMap<>(VeCellNeed.Look.class);
    /** The one tooltip of {@link #needLegend}: why a cell is hatched. */
    static final String CANNOT_TIP = "Locked, in the lugging corner with no data, at its session limit, or its table "
        + "is not being tuned.";
    final JPanel legendPanel = new JPanel(new WrapLayout(FlowLayout.TRAILING, 10, 0));
    final JPanel area = new JPanel(new Arrangement());
    /** Says in the empty area where the tables come from, quietly, while there are none. */
    final JLabel placeholder = new JLabel(PLACEHOLDER, SwingConstants.CENTER);
    static final String PLACEHOLDER = "The VE table appears here once Tuning has read the tune.";
    /** The choices and the legend above the tables. */
    private final JComponent bar;
    /** Cylinders, view, caption and the lock. */
    final JPanel choices;
    private VeTableCells.View view;
    /** The saved choice: a cylinder's index or {@link #BOTH}. */
    private String choice;
    /** What the area shows: a cylinder's index, or -1 for both. */
    private int shown;
    /** Both sit side by side; else one above the other. */
    private boolean sideBySide;
    /** The grid whose selection the lock acts on. */
    @Nullable
    private VeCellGrid active;

    VeTableView(Node settings, Runnable save) {
        this(settings, save, System::currentTimeMillis);
    }

    VeTableView(Node settings, Runnable save, LongSupplier clock) {
        super(new BorderLayout(0, 4));
        this.settings = settings;
        this.save = save;
        this.clock = clock;
        view = savedView(settings.getProperty(VIEW_KEY, null));
        choice = savedCylinders(settings.getProperty(CYLINDERS_KEY, null));
        ButtonGroup cylinderGroup = new ButtonGroup();
        for (int i = 0; i < cylinders.length; i++) {
            String value = i == 2 ? BOTH : Integer.toString(i);
            cylinderGroup.add(cylinders[i]);
            cylinders[i].addActionListener(e -> choose(value));
        }
        cylinders[2].getAccessibleContext().setAccessibleName("Both cylinders");
        ButtonGroup viewGroup = new ButtonGroup();
        List<JToggleButton> viewButtons = new ArrayList<>();
        for (VeTableCells.View option : VeTableCells.View.values()) {
            JToggleButton button = segment(option.label);
            viewGroup.add(button);
            button.addActionListener(e -> setView(option));
            views.put(option, button);
            viewButtons.add(button);
        }
        views.get(VeTableCells.View.VE).setToolTipText("The VE that is in the ECU, or will be after Apply");
        views.get(VeTableCells.View.CHANGE).setToolTipText("How much each cell's fuel changed since Start, or would "
            + "change with Apply: blue and + for more fuel, orange and - for less");
        views.get(VeTableCells.View.ERROR).setToolTipText(ERROR_TIP);
        views.get(VeTableCells.View.DATA).setToolTipText(DATA_TIP);
        views.get(view).setSelected(true);
        lockButton.setToolTipText(lockTip());
        // Disabled reads as disabled also on the dark theme, as the pane's other quiet buttons ([style]Button.veAction).
        lockButton.putClientProperty(com.formdev.flatlaf.FlatClientProperties.STYLE_CLASS, "veAction");
        lock.setEnabled(false);
        unlock.setEnabled(false);
        changedLegend.setToolTipText(CHANGED_TIP);
        changedLegend.setVisible(false);
        changeKey.setHorizontalTextPosition(SwingConstants.LEADING);
        changeKey.setToolTipText(CHANGE_KEY_TIP);
        changeKey.getAccessibleContext().setAccessibleName(LESS_FUEL + " to " + MORE_FUEL);
        changeKey.setVisible(false);
        legendPanel.add(changeKey);
        for (VeCellNeed.Look look : VeCellNeed.Look.values()) {
            JLabel label = new JLabel(look.label + " 0", VeCellMarks.icon(look), SwingConstants.LEADING);
            needLegend.put(look, label);
            legendPanel.add(label);
            label.setVisible(false);
        }
        needLegend.get(VeCellNeed.Look.CANNOT).setToolTipText(CANNOT_TIP);
        for (VeTableCells.Mark mark : VeTableCells.Mark.values()) {
            if (mark == VeTableCells.Mark.WRITTEN) {
                legendPanel.add(changedLegend);
            }
            JLabel label = new JLabel(mark.label + " 0", VeCellMarks.icon(mark), SwingConstants.LEADING);
            label.setToolTipText(markTip(mark));
            legend.put(mark, label);
            legendPanel.add(label);
            label.setVisible(false);
        }
        // One row when the choices and the whole legend fit, else two; marks coming and going never change that.
        choices = new JPanel(new ChoicesLayout());
        choices.add(cylinderSwitch);
        choices.add(new SegmentedControl(viewButtons.toArray(new JToggleButton[0])));
        choices.add(caption);
        choices.add(lockButton);
        clearMarks.putValue(Action.SHORT_DESCRIPTION, CLEAR_MARKS_TIP);
        clearAllMarks.putValue(Action.SHORT_DESCRIPTION, CLEAR_ALL_MARKS_TIP);
        bar = new Bar(choices, legendPanel);
        add(bar, BorderLayout.NORTH);
        add(area, BorderLayout.CENTER);
        setSource(null);
    }

    /**
     * A segment of the shared control whose text stays readable while it is not chosen; only a segment that cannot be
     * chosen keeps the faint text, so the two look different.
     */
    static JToggleButton segment(String text) {
        JToggleButton button = SegmentedControl.segment(text);
        // A segment that cannot be chosen (Both on a narrow pane) fades further, also on the dark theme
        // ([style]ToggleButton.veSegment).
        button.putClientProperty(com.formdev.flatlaf.FlatClientProperties.STYLE_CLASS, "veSegment");
        // The shared control paints every unchosen segment faint whenever it sets its look.
        button.addPropertyChangeListener("foreground", e -> readable(button));
        readable(button);
        return button;
    }

    private static void readable(JToggleButton button) {
        Color text = UIManager.getColor("Label.foreground");
        if (!button.isSelected() && text != null && !text.equals(button.getForeground())) {
            button.setForeground(text);
        }
    }

    static String lockTip() {
        return "Keep the VE of the selected cells as it is (key L). Locks last until the console closes, or until an "
            + "ECU with another tune or other firmware is connected. Loading a tune into Tuning keeps them.";
    }

    static String markTip(VeTableCells.Mark mark) {
        return markTip(mark, VeLimits.DEFAULTS);
    }

    /** @param limits the done tolerance comes from them ([tag:ve_autotune_done_within]) */
    static String markTip(VeTableCells.Mark mark, VeLimits limits) {
        return markTip(mark, limits, null);
    }

    /**
     * @param table the table shown, whose first warning row names the load ([tag:ve_warning_rows_text]); null names the
     * MAP value of the limits
     */
    static String markTip(VeTableCells.Mark mark, VeLimits limits, @Nullable VeAutotune table) {
        switch (mark) {
            case TOUCHED:
                return TOUCHED_TIP;
            case DONE:
                double within = limits.doneWithinPercent;
                double deadband = VeAutotune.DEADBAND * 100;
                return "Done: reads within ± " + VeLimits.number(within) + " % AFR error of its target, so it is left "
                    + "alone" + (within > deadband + 1e-9 ? "; " + VeLimits.warningFrom(VeLimits.warningLoad(table,
                    limits)) + ", a lean cell only within ± "
                    + VeLimits.number(deadband) + " %" : "");
            case LIMITED:
                return "Limited: needs more change than one update may make, or the ECU's trim holds it; points up "
                    + "for more fuel, down for less";
            case SESSION_LIMIT:
                return "Session limit: the cell's fuel changed as far as one session may";
            case HELD:
                // [tag:ve_reversion_adds_fuel] True for every kind of held cell; the cell's own tooltip says which.
                return "Held: exhaust reversion keeps fuel from being taken out here; point at the cell to see why";
            case LOCKED:
                return "Locked: the cell keeps its VE";
            default:
                return "Just written to the ECU: a solid frame that fades. A thin dotted frame stays on every cell "
                    + "whose fuel changed since Start";
        }
    }

    static VeTableCells.View savedView(@Nullable String saved) {
        for (VeTableCells.View option : VeTableCells.View.values()) {
            if (option.key.equals(saved)) {
                return option;
            }
        }
        return VeTableCells.View.VE;
    }

    static String savedCylinders(@Nullable String saved) {
        return "0".equals(saved) || "1".equals(saved) ? saved : BOTH;
    }

    /** "Rear" or "Front" from the table's title, else the title. */
    static String cylinderName(String title) {
        String lower = title.toLowerCase(Locale.ROOT);
        if (lower.contains("rear")) {
            return "Rear";
        }
        if (lower.contains("front")) {
            return "Front";
        }
        return title;
    }

    VeTableCells.View view() {
        return view;
    }

    @Nullable
    VeTableCells cells() {
        return cells;
    }

    int tableCount() {
        return grids.size();
    }

    /** New tables: locks kept for this tune apply to them again. Null shows none. */
    void setSource(@Nullable VeTableCells.Source source) {
        grids.clear();
        area.removeAll();
        active = null;
        alone = 0;
        cells = source == null || source.count() == 0 ? null : new VeTableCells(source, clock);
        if (cells != null) {
            for (int t = 0; t < source.count(); t++) {
                VeAutotune tune = source.tune(t);
                boolean[][] kept = locks.get(tune.ve.field.getName());
                if (kept != null && kept.length == tune.ve.y.length && kept[0].length == tune.ve.x.length) {
                    for (int row = 0; row < kept.length; row++) {
                        for (int col = 0; col < kept[row].length; col++) {
                            if (kept[row][col]) {
                                tune.setLocked(row, col, true);
                            }
                        }
                    }
                }
                VeCellGrid grid = new VeCellGrid(cells, t, cylinderName(tune.ve.title), lock, unlock, clearMarks, clearAllMarks);
                grid.setView(view);
                grid.table.addFocusListener(new FocusAdapter() {
                    @Override
                    public void focusGained(FocusEvent e) {
                        active = grid;
                        updateLock();
                    }
                });
                grid.table.getSelectionModel().addListSelectionListener(e -> {
                    active = grid;
                    updateLock();
                });
                grid.table.getColumnModel().getSelectionModel().addListSelectionListener(e -> {
                    active = grid;
                    updateLock();
                });
                grids.add(grid);
                area.add(grid);
            }
            if (grids.size() == 2) {
                cylinders[0].setText(grids.get(0).name);
                cylinders[1].setText(grids.get(1).name);
            }
        }
        if (cells == null) {
            area.add(placeholder);
        }
        // Without tables there is no legend: its row would only take height from the checklist above.
        ((Bar) bar).setLegendRow(cells != null);
        showChangeKey();
        cylinderSwitch.setVisible(grids.size() > 1);
        lockButton.setVisible(cells != null);
        updateLock();
        refresh();
        area.revalidate();
        area.repaint();
    }

    /** The text of stored cell [row][col] in a view, taken fresh, for tests. */
    String textForUnitTest(int table, VeTableCells.View view, int row, int col) {
        cells.invalidate();
        refresh();
        return cells.tables[table].text(view, row, col);
    }

    /** Another ECU's tune: no lock carries over. */
    void forgetLocks() {
        locks.clear();
    }

    /** The running point of every table, from the newest frame; an empty frame clears it. */
    void setPoints(Map<String, Double> frame) {
        long now = clock.getAsLong();
        for (VeCellGrid grid : grids) {
            VeAutotune tune = cells.source().tune(grid.index);
            grid.setPoint(frame.isEmpty() ? Double.NaN : tune.ve.xValue(frame),
                frame.isEmpty() ? Double.NaN : tune.ve.yValue(frame), now);
        }
    }

    /**
     * Every frame of a batch for the cell target box's steadied point, on the frames' own clock; no frames (stale data)
     * clears it.
     */
    void steadyPoints(List<VeAutotuneFrame> frames) {
        for (VeCellGrid grid : grids) {
            if (frames.isEmpty()) {
                grid.clearSteadyPoint();
                continue;
            }
            VeAutotune tune = cells.source().tune(grid.index);
            for (VeAutotuneFrame frame : frames) {
                grid.steadyPoint(frame.time, tune.ve.xValue(frame.values), tune.ve.yValue(frame.values));
            }
        }
    }

    /** Takes what changed and repaints only those cells; the legend and the caption follow. */
    void refresh() {
        if (cells == null) {
            caption.setText("");
            for (JLabel label : legend.values()) {
                label.setVisible(false);
            }
            changedLegend.setVisible(false);
            for (JLabel label : needLegend.values()) {
                label.setVisible(false);
            }
            return;
        }
        boolean scale = cells.refresh((table, row, col) -> grids.get(table).cellChanged(row, col));
        if (scale) {
            for (VeCellGrid grid : grids) {
                grid.recolour();
                grid.table.repaint();
            }
        }
        updateLegend();
        boolean proposes = false;
        for (VeTableCells.Table table : cells.tables) {
            proposes |= table.proposes;
        }
        String text = captionText(view, cells.tables[0].sinceStart, proposes, cells.source().anyHandEdited());
        if (!text.equals(caption.getText())) {
            caption.setText(text);
        }
        showCylinderCounts();
    }

    /**
     * [tag:ve_changed_count] The Rear and Front buttons carry the count of cells changed this session ("Rear · 21",
     * the name alone at 0), so that the table not shown is not missed; a table written just now shows its button's
     * text bold for as long as its cells keep the just-written frame.
     */
    private void showCylinderCounts() {
        if (grids.size() != 2 || cells == null) {
            return;
        }
        for (int t = 0; t < 2; t++) {
            int changed = changedThisSession(cells, t);
            String name = grids.get(t).name;
            String text = cylinderButtonText(name, changed);
            if (!text.equals(cylinders[t].getText())) {
                cylinders[t].setText(text);
            }
            String tip = changed > 0 ? changed + (changed == 1 ? " cell" : " cells") + " of the " + name + " table "
                + "changed in this session (the VE differs from Start)" : null;
            if (!java.util.Objects.equals(tip, cylinders[t].getToolTipText())) {
                cylinders[t].setToolTipText(tip);
            }
            boolean fresh = cells.count(t, VeTableCells.Mark.WRITTEN) > 0;
            java.awt.Font font = cylinders[t].getFont();
            if (font != null && font.isBold() != fresh) {
                cylinders[t].setFont(font.deriveFont(fresh ? java.awt.Font.BOLD : java.awt.Font.PLAIN));
            }
        }
    }

    /** [tag:ve_changed_count] "Rear · 21"; the name alone at 0. */
    static String cylinderButtonText(String name, int changed) {
        return changed > 0 ? name + VeCockpit.PARTS + changed : name;
    }

    /** [tag:ve_changed_count] Cells whose VE differs from Start in this session; 0 outside a session. */
    static int changedThisSession(VeTableCells cells, int table) {
        VeTableCells.Table data = cells.tables[table];
        int changed = 0;
        for (int row = 0; row < data.rows; row++) {
            for (int col = 0; col < data.cols; col++) {
                double since = cells.source().sinceStart(table, row, col);
                if (Double.isFinite(since) && Math.abs(since) > 1e-9) {
                    changed++;
                }
            }
        }
        return changed;
    }

    /** The count of every mark in the tables shown; a mark no cell has is left out, so no legend shows without any. */
    private void updateLegend() {
        if (cells == null) {
            return;
        }
        List<VeCellGrid> shownGrids = shownGrids();
        VeAutotune shownTable = shownGrids.isEmpty() ? null : cells.source().tune(shownGrids.get(0).index);
        for (VeTableCells.Mark mark : VeTableCells.Mark.values()) {
            int count = 0;
            for (VeCellGrid grid : grids) {
                if (grid.isVisible()) {
                    count += cells.count(grid.index, mark);
                }
            }
            JLabel label = legend.get(mark);
            String tip = markTip(mark, cells.source().limits(), shownTable);
            if (!tip.equals(label.getToolTipText())) {
                label.setToolTipText(tip);
            }
            String text = mark.label + " " + count;
            if (!text.equals(label.getText())) {
                label.setText(text);
            }
            // [tag:ve_cell_need] The To do view's own "Done" counts the same cells.
            boolean show = count > 0 && !(mark == VeTableCells.Mark.DONE && view == VeTableCells.View.TODO);
            if (label.isVisible() != show) {
                label.setVisible(show);
            }
        }
        int changed = 0;
        for (VeCellGrid grid : grids) {
            if (grid.isVisible()) {
                changed += grid.changedCount();
            }
        }
        String text = CHANGED + " " + changed;
        if (!text.equals(changedLegend.getText())) {
            changedLegend.setText(text);
        }
        if (changedLegend.isVisible() != (changed > 0)) {
            changedLegend.setVisible(changed > 0);
        }
        for (Map.Entry<VeCellNeed.Look, JLabel> entry : needLegend.entrySet()) {
            int count = 0;
            for (VeCellGrid grid : grids) {
                if (grid.isVisible()) {
                    count += cells.count(grid.index, entry.getKey());
                }
            }
            JLabel label = entry.getValue();
            String look = entry.getKey().label + " " + count;
            if (!look.equals(label.getText())) {
                label.setText(look);
            }
            if (label.isVisible() != (view == VeTableCells.View.TODO)) {
                label.setVisible(view == VeTableCells.View.TODO);
            }
        }
    }

    static final String LESS_FUEL = "Less fuel";
    static final String MORE_FUEL = "more fuel";
    /** The AFR error view's button: what the number is, and its colours as the Change % view's button names them. */
    static final String ERROR_TIP = VeLiveWindow.html("How far each cell still reads from its target, in per cent: "
        + "blue and + reads lean and needs more fuel, orange and - reads rich; the plain cell colour inside the "
        + "leave-alone band, blank until the cell has enough data, and after a change until it has enough data "
        + "since the change. " + VeTableCells.AFR_ERROR_EDGE + " " + VeTableCells.AFR_ERROR_MEANS);

    static final String CHANGE_KEY_TIP = "Change %: orange cells get less fuel, blue cells more; the stronger the "
        + "colour, the larger the change. Grey: no change.";

    /** The Change % view's colours from the most fuel taken out, through no change, to the most added; then "more fuel". */
    private final class ScaleIcon implements Icon {
        private static final int BAR = 48;
        private static final int GAP = 4;

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            int width = com.formdev.flatlaf.util.UIScale.scale(BAR);
            int height = Math.max(4, getIconHeight() - com.formdev.flatlaf.util.UIScale.scale(4));
            int top = y + (getIconHeight() - height) / 2;
            for (int i = 0; i < width; i++) {
                double value = VeCellGrid.CHANGE_FULL * (2.0 * i / Math.max(1, width - 1) - 1);
                g.setColor(VeCellGrid.colour(VeTableCells.View.CHANGE, value, 0, 0));
                g.fillRect(x + i, top, 1, height);
            }
            g.setColor(TuningStyle.muted());
            g.drawRect(x, top, width - 1, height - 1);
            g.setColor(c.getForeground());
            g.setFont(c.getFont());
            FontMetrics metrics = g.getFontMetrics();
            g.drawString(MORE_FUEL, x + width + com.formdev.flatlaf.util.UIScale.scale(GAP),
                y + (getIconHeight() - metrics.getHeight()) / 2 + metrics.getAscent());
        }

        @Override
        public int getIconWidth() {
            return com.formdev.flatlaf.util.UIScale.scale(BAR + GAP) + changeKey.getFontMetrics(changeKey.getFont())
                .stringWidth(MORE_FUEL);
        }

        @Override
        public int getIconHeight() {
            return changeKey.getFontMetrics(changeKey.getFont()).getHeight();
        }
    }

    /** The Change % view's caption adds this while the session has cells the operator edited by hand. */
    static final String HAND_EDITED_NOTE = "cells you edited by hand count from your value";

    static final String CHANGED_TIP = "Changed: a thin dotted frame stays on every cell whose fuel changed since "
        + "Start; in the Change % view the colour shows it";

    /**
     * @param sinceStart the views show a live session
     * @param proposes outside a session, Apply would change some cell
     */
    static String captionText(VeTableCells.View view, boolean sinceStart, boolean proposes) {
        return captionText(view, sinceStart, proposes, false);
    }

    /** @param handEdited the live session has cells the operator edited by hand */
    static String captionText(VeTableCells.View view, boolean sinceStart, boolean proposes, boolean handEdited) {
        switch (view) {
            case CHANGE:
                return sinceStart ? "Fuel change since Start, %" + (handEdited ? " (" + HAND_EDITED_NOTE + ")" : "")
                    : "Fuel change Apply would make, %";
            case ERROR:
            case TODO:
                return "AFR error, % (+ = lean)";
            case DATA:
                return "Steady data since each cell's last change, seconds";
            default:
                return sinceStart || !proposes ? "VE in the ECU now" : "VE after Apply";
        }
    }

    void setView(VeTableCells.View view) {
        this.view = view;
        views.get(view).setSelected(true);
        settings.setProperty(VIEW_KEY, view.key);
        save.run();
        for (VeCellGrid grid : grids) {
            grid.setView(view);
        }
        showChangeKey();
        refresh();
    }

    /** The scale shows with the Change % view's colours only. */
    private void showChangeKey() {
        boolean show = view == VeTableCells.View.CHANGE && !grids.isEmpty();
        if (changeKey.isVisible() != show) {
            changeKey.setVisible(show);
        }
    }

    private void choose(String value) {
        choice = value;
        settings.setProperty(CYLINDERS_KEY, value);
        save.run();
        area.revalidate();
        area.repaint();
    }

    /** The table that shows while Both is chosen and does not fit: the rear one, or the one with the cells to show. */
    private int alone;

    /**
     * [tag:ve_result_card] Switches to the To do view and outlines these cells, one list of stored {row, col} per table;
     * selects nothing. A table that shows alone gives way to the other one only when it has none of the cells. The
     * tables are laid out later: then {@link #showOutlined} scrolls.
     */
    void showCells(List<List<int[]>> cells) {
        setView(VeTableCells.View.TODO);
        for (VeCellGrid grid : grids) {
            grid.outline(cells.get(grid.index));
        }
        int other = 1 - shown;
        if (shown >= 0 && grids.size() == 2 && cells.get(shown).isEmpty() && !cells.get(other).isEmpty()) {
            if (BOTH.equals(choice)) {
                alone = other;
                area.revalidate();
            } else {
                choose(String.valueOf(other));
            }
        }
    }

    /** [tag:ve_result_card] Brings an outlined cell into view in each table shown; once the tables are laid out. */
    void showOutlined() {
        for (VeCellGrid grid : shownGrids()) {
            grid.showOutlined();
        }
    }

    /** [tag:ve_result_card] No cell is outlined any more. */
    void clearOutline() {
        for (VeCellGrid grid : grids) {
            grid.outline(Collections.emptyList());
        }
    }

    /** What the area shows: a cylinder's index, or -1 for both. */
    int shown() {
        return shown;
    }

    boolean sideBySide() {
        return sideBySide;
    }

    /**
     * The width one table needs to show every value without scrolling sideways, with room for its own scroll bar
     * when the height is short; 0 without tables.
     */
    int readableWidth() {
        Insets insets = area.getInsets();
        return grids.isEmpty() ? 0 : grids.get(0).readableWithScrollBar() + insets.left + insets.right
            + extraColumnsForUnitTest * grids.get(0).minColumn;
    }

    /** Columns a test's small table counts as having in addition, to stand for a usual 24-column one. */
    int extraColumnsForUnitTest;

    /**
     * The width the choices need on their row, without the "To do" button: the button takes part in no decision about
     * the arrangement, the caption makes room for it ({@link ChoicesLayout}).
     */
    int choicesWidth() {
        return choices.getPreferredSize().width - views.get(VeTableCells.View.TODO).getPreferredSize().width;
    }

    /** The part of {@link #choicesWidth} the caption gives way with ({@link ChoicesLayout}). */
    int captionWidth() {
        return caption.isVisible() ? caption.getPreferredSize().width : 0;
    }

    /** The width of the legend with every mark, for tests. */
    int widestLegendForUnitTest() {
        return ((Bar) bar).widestLegend();
    }

    /** The choices in one row. Where the row is narrower than they are, only the caption gives way and ends in "...". */
    private final class ChoicesLayout extends FlowLayout {
        ChoicesLayout() {
            super(FlowLayout.LEADING, 8, 0);
        }

        @Override
        public void layoutContainer(Container target) {
            int missing = preferredLayoutSize(target).width - target.getWidth();
            if (missing <= 0) {
                super.layoutContainer(target);
                return;
            }
            Insets insets = target.getInsets();
            int height = target.getHeight() - insets.top - insets.bottom;
            int x = insets.left + getHgap();
            for (Component part : target.getComponents()) {
                if (!part.isVisible()) {
                    continue;
                }
                Dimension size = part.getPreferredSize();
                int width = part == caption ? Math.max(0, size.width - missing) : size.width;
                part.setBounds(x, insets.top + (height - size.height) / 2, width, size.height);
                x += width + getHgap();
            }
        }
    }

    /** The height of the choices and the legend above the tables. */
    int choicesHeight() {
        return bar.getPreferredSize().height;
    }

    /** The height that shows the choices, the RPM axis and this many rows of one table whole. */
    int heightFor(int rows) {
        int choices = bar.getPreferredSize().height;
        if (grids.isEmpty()) {
            return choices;
        }
        Insets insets = area.getInsets();
        return choices + ((BorderLayout) getLayout()).getVgap() + insets.top + grids.get(0).heightFor(rows)
            + insets.bottom;
    }

    /** The tables the area shows now, in their order: one, or both in the "Both" view. */
    List<VeCellGrid> shownGrids() {
        List<VeCellGrid> shown = new ArrayList<>();
        for (VeCellGrid grid : grids) {
            if (this.shown < 0 || grid.index == this.shown) {
                shown.add(grid);
            }
        }
        return shown;
    }

    private void lock(boolean on) {
        VeCellGrid grid = active;
        if (grid == null || cells == null) {
            return;
        }
        VeAutotune tune = cells.source().tune(grid.index);
        boolean[][] kept = locks.computeIfAbsent(tune.ve.field.getName(),
            name -> new boolean[tune.ve.y.length][tune.ve.x.length]);
        for (int[] cell : grid.selectedCells()) {
            tune.setLocked(cell[0], cell[1], on);
            kept[cell[0]][cell[1]] = on;
        }
        cells.invalidate();
        refresh();
        updateLock();
    }

    /** [tag:ve_cell_marks] The legend's tooltip of {@link VeTableCells.Mark#TOUCHED}. */
    static final String TOUCHED_TIP = "Touched: VE Autotune changed this cell and it still holds that value. Touched "
        + "stays between sessions, per ECU, while the cell's VE is unchanged; any other change of the cell drops its "
        + "mark. Done is this session's own judgement of its data. A cell that is also Done shows only the Done badge "
        + "and still counts here.";
    /** [tag:ve_cell_marks] Clear touched marks' tooltip. */
    static final String CLEAR_MARKS_TIP = VeLiveWindow.html("Clears the touched marks of the selected cells. The VE "
        + "stays as it is, and the marks never hold a correction back.");
    /** [tag:ve_cell_marks] Clear all touched marks' tooltip. */
    static final String CLEAR_ALL_MARKS_TIP = VeLiveWindow.html("Clears the touched marks of every cell shown, after "
        + "a question. The VE stays as it is.");

    /** [tag:ve_cell_marks] The question before every touched mark of the tables shown is cleared. */
    static String clearQuestion(int count, String tables) {
        return String.format(Locale.ROOT, "Clear the touched marks of %d %s in the %s %s? The VE stays as it is.",
            count, count == 1 ? "cell" : "cells", tables, tables.contains(" and ") ? "tables" : "table");
    }

    /** [tag:ve_cell_marks] Touched cells of the table now. */
    int markedCount(int table) {
        return cells == null ? 0 : cells.count(table, VeTableCells.Mark.TOUCHED);
    }

    private void clearMarks(boolean all) {
        if (cells == null) {
            return;
        }
        VeCellGrid grid = active;
        List<int[]> selected = !all && grid != null && grid.isVisible() ? grid.selectedCells() : new ArrayList<>();
        int cleared = 0;
        if (!selected.isEmpty()) {
            cleared = cells.source().clearMarks(grid.index, selected);
        } else {
            int count = 0;
            List<String> names = new ArrayList<>();
            for (VeCellGrid shownGrid : shownGrids()) {
                count += markedCount(shownGrid.index);
                names.add(shownGrid.name.isEmpty() ? "shown" : shownGrid.name);
            }
            if (count == 0) {
                // As on a selection: the line says there was none to clear.
                marksCleared.accept(0);
                return;
            }
            if (!clearConfirm.confirm(this, clearQuestion(count, String.join(" and ", names)))) {
                return;
            }
            for (VeCellGrid shownGrid : shownGrids()) {
                cleared += cells.source().clearMarks(shownGrid.index, null);
            }
        }
        cells.invalidate();
        refresh();
        marksCleared.accept(cleared);
    }

    /** [tag:ve_result_line] Clear marks ran: how many cells lost a mark, for the pane's result line. */
    java.util.function.IntConsumer marksCleared = cells -> {
    };

    /** Lock is offered while a selected cell is unlocked, Unlock while one is locked. */
    private void updateLock() {
        boolean anyUnlocked = false;
        boolean anyLocked = false;
        if (active != null && cells != null) {
            VeAutotune tune = cells.source().tune(active.index);
            for (int[] cell : active.selectedCells()) {
                if (tune.isLocked(cell[0], cell[1])) {
                    anyLocked = true;
                } else {
                    anyUnlocked = true;
                }
            }
        }
        lock.setEnabled(anyUnlocked);
        unlock.setEnabled(anyLocked);
        lockButton.setAction(anyLocked && !anyUnlocked ? unlock : lock);
        lockButton.setToolTipText(anyUnlocked || anyLocked ? lockTip() : "Select cells in a table first. "
            + lockTip());
    }

    /**
     * The choices on the left and the legend on the right in one row, or the legend in a second row when the widest
     * legend (every mark shown) does not fit beside the choices: the height depends on the width only, and without
     * tables there is no legend row. The "To do" button and its view's labels take no part in that.
     */
    private final class Bar extends JPanel {
        private final JComponent choices;
        private final JPanel legend;
        /** False while there are no tables: the legend then keeps no row of its own. */
        private boolean legendRow = true;

        Bar(JComponent choices, JPanel legend) {
            super(null);
            this.choices = choices;
            this.legend = legend;
            add(choices);
            add(legend);
        }

        /** Every mark shown with a three-digit count; the To do view's labels take the place of the scale's key. */
        private int widestLegend() {
            int width = 0;
            int count = 0;
            for (Component component : legend.getComponents()) {
                JLabel mark = (JLabel) component;
                if (needLegend.containsValue(mark)) {
                    continue;
                }
                String text = mark.getText();
                int digits = text.length() - text.replaceAll("[0-9]+$", "").length();
                FontMetrics metrics = mark.getFontMetrics(mark.getFont());
                width += mark.getPreferredSize().width + Math.max(0, 3 - digits) * metrics.charWidth('0');
                count++;
            }
            FlowLayout flow = (FlowLayout) legend.getLayout();
            return width + (count + 1) * flow.getHgap();
        }

        /** The labels that show, in one line: the layout's own preferred width is that of its rows now. */
        private int shownLegend() {
            int hgap = ((FlowLayout) legend.getLayout()).getHgap();
            int width = hgap;
            for (Component label : legend.getComponents()) {
                if (label.isVisible()) {
                    width += label.getPreferredSize().width + hgap;
                }
            }
            return width;
        }

        void setLegendRow(boolean legendRow) {
            if (this.legendRow != legendRow) {
                this.legendRow = legendRow;
                revalidate();
            }
        }

        private boolean oneRow(int width) {
            return !legendRow || choicesWidth() + widestLegend() <= width;
        }

        private int rowHeight() {
            int height = choices.getPreferredSize().height;
            for (Component mark : legend.getComponents()) {
                height = Math.max(height, mark.getPreferredSize().height);
            }
            return height;
        }

        /** The legend's own row, when it has one: as high as its marks, not as the choices. */
        private int legendHeight() {
            int height = 0;
            for (Component mark : legend.getComponents()) {
                height = Math.max(height, mark.getPreferredSize().height);
            }
            return height;
        }

        @Override
        public Dimension getPreferredSize() {
            int width = getParent() == null || getParent().getWidth() <= 0 ? choices.getPreferredSize().width
                + widestLegend() : getParent().getWidth();
            return new Dimension(width, oneRow(width) ? rowHeight() : rowHeight() + 4 + legendHeight());
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        public void doLayout() {
            int width = getWidth();
            int row = rowHeight();
            int left = Math.min(width, choices.getPreferredSize().width);
            boolean oneRow = oneRow(width);
            if (oneRow) {
                // The caption gives way before a mark is pushed out, by the "To do" button's width at most.
                left = Math.min(width, Math.max(choicesWidth(), Math.min(left, width - shownLegend())));
            }
            choices.setBounds(0, 0, left, row);
            if (oneRow) {
                legend.setBounds(left, 0, width - left, row);
            } else {
                legend.setBounds(0, row + 4, width, legendHeight());
            }
            choices.doLayout();
            legend.doLayout();
        }
    }

    /**
     * Places the tables: the chosen cylinder, or both side by side when each stays readable at half the width, one
     * above the other when each does at half the height, else the first with Both unavailable.
     */
    private final class Arrangement implements LayoutManager {
        @Override
        public void addLayoutComponent(String name, Component comp) {
        }

        @Override
        public void removeLayoutComponent(Component comp) {
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            if (grids.isEmpty()) {
                return new Dimension(0, 0);
            }
            Dimension one = grids.get(0).readable();
            return shown < 0 && !sideBySide ? new Dimension(one.width, 2 * one.height + GAP) : shown < 0
                ? new Dimension(2 * one.width + GAP, one.height) : one;
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            return new Dimension(0, 0);
        }

        @Override
        public void layoutContainer(Container parent) {
            Insets insets = parent.getInsets();
            int width = parent.getWidth() - insets.left - insets.right;
            int height = parent.getHeight() - insets.top - insets.bottom;
            if (grids.isEmpty()) {
                // Taken again here, so it follows a theme change.
                placeholder.setForeground(TuningStyle.muted());
                // Whole or not at all: where the checklist takes the room, a cut line would only look broken.
                placeholder.setVisible(height >= placeholder.getPreferredSize().height);
                placeholder.setBounds(insets.left, insets.top, width, Math.min(height,
                    placeholder.getPreferredSize().height * 4));
                return;
            }
            String why = null;
            boolean side = false;
            boolean stacked = false;
            if (grids.size() == 2) {
                Dimension one = grids.get(0).readable();
                side = 2 * one.width + GAP <= width && one.height <= height;
                stacked = one.width <= width && 2 * one.height + GAP <= height;
                if (!side && !stacked) {
                    why = String.format(Locale.ROOT, "Both tables do not fit readably here: side by side they need "
                            + "%d x %d pixels, one above the other %d x %d; there are %d x %d. Make the window larger.",
                        2 * one.width + GAP, one.height, one.width, 2 * one.height + GAP, width, height);
                }
            }
            boolean both = BOTH.equals(choice) && grids.size() == 2 && why == null;
            int index = both ? -1 : BOTH.equals(choice) ? alone : Math.min(Integer.parseInt(choice), grids.size() - 1);
            shown = index;
            sideBySide = both && side;
            cylinders[2].setEnabled(grids.size() == 2 && why == null);
            cylinders[2].setToolTipText(why != null ? why : "Both cylinders, side by side when every value stays "
                + "readable, else one above the other");
            if (grids.size() > 1) {
                cylinders[both ? 2 : index].setSelected(true);
            }
            boolean moved = false;
            for (VeCellGrid grid : grids) {
                grid.showTitle(both);
                boolean visible = both || grid.index == index;
                if (grid.isVisible() != visible) {
                    grid.setVisible(visible);
                    moved = true;
                }
            }
            if (moved) {
                updateLegend();
            }
            if (both && sideBySide) {
                int half = (width - GAP) / 2;
                grids.get(0).setBounds(insets.left, insets.top, half, height);
                grids.get(1).setBounds(insets.left + half + GAP, insets.top, width - half - GAP, height);
            } else if (both) {
                int half = (height - GAP) / 2;
                grids.get(0).setBounds(insets.left, insets.top, width, half);
                grids.get(1).setBounds(insets.left, insets.top + half + GAP, width, height - half - GAP);
            } else if (index >= 0 && index < grids.size()) {
                grids.get(index).setBounds(insets.left, insets.top, width, height);
            }
        }
    }
}
