package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * The operator's change limits and high-load start, with a message next to every entry that cannot be used. A valid
 * set of entries is in force at once and handed to the listener; while an entry is not valid the limits in force stay
 * as they were. Nothing is changed silently: an entry is only ever read, never corrected.
 */
final class VeLimitsPanel extends JPanel {
    static final String TITLE = "Change limits";
    static final String DEFAULTS = "Back to defaults";
    /** How {@link #problem()} begins. */
    static final String FIX = "Fix the change limits first";
    /**
     * [tag:ve_band_live] Live tuning writes with the limits its Start window showed; only the leave-alone band, which
     * the Start window does not name and which never holds back fuel for a lean cell at high load, can change.
     */
    static final String LOCKED = "Live tuning is writing with these limits. Press Stop to change them. The leave-alone "
        + "band can change now and takes effect at once.";
    static final String INVALID = "The limits in force stay as they were until every entry is valid.";
    static final String DAMAGED = "Some saved limits could not be read, so their defaults are in force.";
    /**
     * Under the leave-alone band ([tag:ve_autotune_done_within]); short, so the settings fit a 1600 x 900 screen
     * without scrolling. What the AFR error is in short words; the tooltip says it whole
     * ({@link VeTableCells#AFR_ERROR_MEANS}).
     */
    static String doneWithinText(@Nullable String warningLoad) {
        return "A cell that reads closer to its target than this is not corrected and "
            + "shows as done. AFR error: the cell's own fuel, closed loop and trims taken out. Larger is faster and "
            + "rougher. " + VeLimits.warningFromStart(warningLoad) + " a lean cell gets fuel once over "
            + VeLimits.number(VeAutotune.DEADBAND * 100)
            + " % lean (or over this band, if smaller).";
    }

    /** The tooltip says where the setting holds for lean readings and where it does not. */
    static String doneWithinTip(@Nullable String warningLoad) {
        return doneWithinText(warningLoad) + " " + VeTableCells.AFR_ERROR_MEANS + " Lean warnings "
            + "never wait for this setting. " + VeLimits.belowWarning(warningLoad) + ", a cell that reads lean by less "
            + "than this also counts as done and gets no more fuel. It can change while live tuning runs.";
    }

    /** [tag:ve_warning_rows_text] With the default limits and no table: "From 75 kPa up ...". */
    static final String DONE_WITHIN_TEXT = doneWithinText(VeLimits.warningLoad(null, VeLimits.DEFAULTS));
    static final String DONE_WITHIN_TIP = doneWithinTip(VeLimits.warningLoad(null, VeLimits.DEFAULTS));
    /** Shown while {@link VeLimits#risky} says the high-load start gives more rows a larger limit than by default. */
    static final String RISK = "Where high load starts now, more rows get a larger change limit than by default. A "
        + "wrong reading there, such as from a failing sensor or an exhaust leak, can move fuel further before you "
        + "notice it.";

    /** [tag:ve_lug_filter] The lugging filter's row: "at or below [1300] rpm, from [55] kPa up to 75 kPa". */
    static final String LUG_AT_OR_BELOW = "at or below";
    static final String LUG_RPM_FROM = "rpm, from";
    /** Where the table's load is not MAP: the row is disabled. */
    static final String LUG_NOT_MAP = "Not used: this table's load is not MAP.";
    static final String LUG_TIP = "At low RPM with the throttle well open the engine lugs and the wideband reads lean "
        + "whatever the fuel. Readings there are not used. If your engine idles in this range, raise the load or switch "
        + "this off.";

    /** The lugging filter's tooltip, with the top of its zone. */
    static String lugTip(VeLimits limits) {
        return LUG_TIP + " The range ends at " + VeLimits.number(limits.warningStartKpa()) + " kPa, where the lean "
            + "warnings start: readings from there up are always used. Default: on, at or below "
            + VeLimits.number(VeLimits.DEFAULT_LUG_RPM) + " rpm, from " + VeLimits.number(VeLimits.DEFAULT_LUG_KPA)
            + " kPa.";
    }

    final JTextField[] fields = new JTextField[VeLimits.Setting.values().length];
    final JLabel[] messages = new JLabel[fields.length];
    final JTextField highLoad = new JTextField(6);
    final JLabel highLoadUnit = new JLabel("kPa");
    final JLabel highLoadMessage = new JLabel();
    /** Which rows count as high load now. */
    final JLabel highLoadRows = new JLabel();
    final JTextField doneWithin = new JTextField(6);
    final JLabel doneWithinLabel = new JLabel(VeLimits.DONE_WITHIN_LABEL);
    final JLabel doneWithinUnit = new JLabel(VeLimits.DONE_WITHIN_UNIT);
    /** What the band means at the target under the engine: "= ±0.29 AFR at 14.6"; empty without a target. */
    final JLabel bandAt = new JLabel();
    /** The target under the engine, in the units the screen shows; NaN without one. */
    private double targetNow = Double.NaN;
    final JLabel doneWithinMessage = new JLabel();
    /** Wrapped, so that the always shown explanation never widens the settings. */
    final JLabel doneWithinText = new JLabel(doneWithinHtml(DONE_WITHIN_TEXT));
    final JCheckBox lugOn = new JCheckBox(VeLimits.LUG_LABEL);
    final JTextField lugRpm = new JTextField(5);
    final JTextField lugKpa = new JTextField(4);
    /** "up to 75 kPa": the start of the warning rows as entered. */
    final JLabel lugTop = new JLabel();
    final JLabel lugMessage = new JLabel();
    /** Where the filter has no zone or the load is not MAP, why; not a problem. */
    final JLabel lugNote = new JLabel();
    private boolean enteredLugOn;
    private double enteredLugRpm;
    private double enteredLugKpa;
    final JLabel risk = new JLabel(RISK);
    final JLabel note = new JLabel();
    final JButton defaults = new JButton(DEFAULTS);
    private final Consumer<VeLimits> listener;
    private VeLimits limits;
    /** The entries as typed, read once each time they change. */
    private final double[] entered;
    private double enteredLoad;
    private double enteredDone;
    private boolean loadEdited;
    private boolean damaged;
    private boolean editable = true;
    /** The table whose load axis the high-load start is shown and entered in; null without a tune. */
    @Nullable
    private VeAutotune table;
    /** Programmatic text changes are not entries. */
    private boolean showing;

    VeLimitsPanel(VeLimits limits, boolean damaged, Consumer<VeLimits> listener) {
        super(new GridBagLayout());
        this.limits = limits;
        this.damaged = damaged;
        this.listener = listener;
        entered = limits.percents();
        setBorder(BorderFactory.createTitledBorder(TITLE));
        int y = 0;
        for (VeLimits.Setting setting : VeLimits.Setting.values()) {
            int index = setting.ordinal();
            fields[index] = new JTextField(6);
            messages[index] = new JLabel();
            fields[index].getDocument().addDocumentListener(onChange(() -> {
                entered[index] = VeLimits.parse(fields[index].getText());
                check();
            }));
            addRow(y++, setting.label, fields[index], new JLabel("%"), messages[index]);
        }
        errorColour();
        highLoad.getDocument().addDocumentListener(onChange(() -> {
            enteredLoad = VeLimits.parse(highLoad.getText());
            loadEdited = true;
            check();
        }));
        // Which rows count beside the entry, so that the lugging filter's row costs the settings no height.
        JPanel highLoadNotes = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
        highLoadNotes.setOpaque(false);
        highLoadNotes.add(highLoadRows);
        highLoadNotes.add(Box.createHorizontalStrut(com.formdev.flatlaf.util.UIScale.scale(8)));
        highLoadNotes.add(highLoadMessage);
        addRow(y++, new JLabel(VeLimits.HIGH_LOAD_LABEL), highLoad, highLoadUnit, highLoadNotes);
        doneWithin.getDocument().addDocumentListener(onChange(() -> {
            enteredDone = VeLimits.parse(doneWithin.getText());
            check();
        }));
        JPanel bandNotes = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
        bandNotes.setOpaque(false);
        bandNotes.add(bandAt);
        bandNotes.add(Box.createHorizontalStrut(com.formdev.flatlaf.util.UIScale.scale(8)));
        bandNotes.add(doneWithinMessage);
        addRow(y++, doneWithinLabel, doneWithin, doneWithinUnit, bandNotes);
        add(doneWithinText, constraints(1, y++, 3));
        lugOn.addActionListener(e -> {
            enteredLugOn = lugOn.isSelected();
            check();
        });
        lugRpm.getDocument().addDocumentListener(onChange(() -> {
            enteredLugRpm = VeLimits.parse(lugRpm.getText());
            check();
        }));
        lugKpa.getDocument().addDocumentListener(onChange(() -> {
            enteredLugKpa = VeLimits.parse(lugKpa.getText());
            check();
        }));
        JPanel lug = new JPanel(new FlowLayout(FlowLayout.LEADING, com.formdev.flatlaf.util.UIScale.scale(4), 0));
        lug.setOpaque(false);
        lug.add(new JLabel(LUG_AT_OR_BELOW));
        lug.add(lugRpm);
        lug.add(new JLabel(LUG_RPM_FROM));
        lug.add(lugKpa);
        lug.add(new JLabel("kPa"));
        lug.add(lugTop);
        lug.add(lugMessage);
        add(lugOn, constraints(0, y, 1));
        add(lug, constraints(1, y++, 3));
        add(lugNote, constraints(1, y++, 3));
        add(risk, constraints(0, y++, 4));
        add(note, constraints(0, y++, 4));
        GridBagConstraints button = constraints(0, y, 2);
        button.fill = GridBagConstraints.NONE;
        add(defaults, button);
        defaults.addActionListener(e -> backToDefaults());
        display(limits);
    }

    /** The theme's colour for short error lines, also after the theme changes. */
    private void errorColour() {
        if (messages == null || highLoadMessage == null) {
            return;
        }
        Color error = TuningStyle.color("Console.ErrorText.foreground", Color.RED);
        for (JLabel message : messages) {
            if (message != null) {
                message.setForeground(error);
            }
        }
        highLoadMessage.setForeground(error);
        if (lugMessage != null) {
            lugMessage.setForeground(error);
        }
        if (doneWithinMessage != null) {
            doneWithinMessage.setForeground(error);
        }
    }

    @Override
    public void updateUI() {
        super.updateUI();
        errorColour();
    }

    /** "Fix the change limits first, then apply. ..." while an entry cannot be used, else null. */
    @Nullable
    String problem() {
        String first = null;
        for (VeLimits.Setting setting : VeLimits.Setting.values()) {
            String text = messages[setting.ordinal()].getText();
            if (first == null && !text.isEmpty()) {
                first = setting.label + ": " + text;
            }
        }
        if (first == null && !highLoadMessage.getText().isEmpty()) {
            first = VeLimits.HIGH_LOAD_LABEL + ": " + highLoadMessage.getText();
        }
        if (first == null && !doneWithinMessage.getText().isEmpty()) {
            first = VeLimits.BAND_NAME + ": " + doneWithinMessage.getText();
        }
        if (first == null && !lugMessage.getText().isEmpty()) {
            first = VeLimits.LUG_LABEL + ": " + lugMessage.getText();
        }
        return first == null ? null : FIX + ", then apply. " + first;
    }

    private void addRow(int y, String label, JComponent field, JComponent unit, JComponent message) {
        addRow(y, new JLabel(label), field, unit, message);
    }

    private void addRow(int y, JLabel label, JComponent field, JComponent unit, JComponent message) {
        add(label, constraints(0, y, 1));
        add(field, constraints(1, y, 1));
        add(unit, constraints(2, y, 1));
        GridBagConstraints last = constraints(3, y, 1);
        last.weightx = 1;
        add(message, last);
    }

    private static GridBagConstraints constraints(int x, int y, int width) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = x;
        c.gridy = y;
        c.gridwidth = width;
        c.anchor = GridBagConstraints.LINE_START;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(1, 4, 1, 4);
        return c;
    }

    private static DocumentListener onChange(Runnable change) {
        return new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                change.run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                change.run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                change.run();
            }
        };
    }

    VeLimits limits() {
        return limits;
    }

    /** The target under the engine now, in the units the screen shows; NaN without one. */
    void showTarget(double desired) {
        targetNow = desired;
        showBandAt();
    }

    /** The band in force at the target under the engine, beside the entry; it follows a valid entry at once. */
    private void showBandAt() {
        double percent = VeLimits.doneWithinProblem(enteredDone) == null ? enteredDone : limits.doneWithinPercent;
        String text = VeLimits.bandAt(percent, targetNow);
        if (!text.equals(bandAt.getText())) {
            bandAt.setText(text);
        }
    }

    /** The table whose load axis the high-load start is shown in; the entry follows its display unit. */
    void setTable(@Nullable VeAutotune table) {
        String unit = unit();
        this.table = table;
        // An entry that is being typed stays, also with its message, while its unit stays.
        if (!loadEdited || !unit.equals(unit())) {
            showLoad();
        }
        lugEnabled();
        check();
    }

    /**
     * Live tuning writes with the limits in force, so they cannot change until it stops; the leave-alone band can
     * ([tag:ve_band_live]).
     */
    void setEditable(boolean editable) {
        if (this.editable == editable) {
            return;
        }
        this.editable = editable;
        for (JTextField field : fields) {
            field.setEnabled(editable);
        }
        highLoad.setEnabled(editable);
        defaults.setEnabled(editable);
        lugEnabled();
        check();
    }

    boolean editable() {
        return editable;
    }

    private void backToDefaults() {
        // Damaged saved values are replaced by the defaults also when those are in force already.
        boolean changed = !limits.equals(VeLimits.DEFAULTS) || damaged;
        damaged = false;
        limits = VeLimits.DEFAULTS;
        display(limits);
        if (changed) {
            listener.accept(limits);
        }
    }

    private void display(VeLimits limits) {
        showing = true;
        try {
            for (VeLimits.Setting setting : VeLimits.Setting.values()) {
                fields[setting.ordinal()].setText(VeLimits.number(limits.percent(setting)));
            }
            doneWithin.setText(VeLimits.number(limits.doneWithinPercent));
            lugOn.setSelected(limits.lugOn);
            lugRpm.setText(VeLimits.number(limits.lugRpm));
            lugKpa.setText(VeLimits.number(limits.lugKpa));
        } finally {
            showing = false;
        }
        System.arraycopy(limits.percents(), 0, entered, 0, entered.length);
        enteredDone = limits.doneWithinPercent;
        enteredLugOn = limits.lugOn;
        enteredLugRpm = limits.lugRpm;
        enteredLugKpa = limits.lugKpa;
        showLoad();
        check();
    }

    /** [tag:ve_lug_filter] The row can change while the limits can, for a table whose load is MAP. */
    private void lugEnabled() {
        boolean enabled = editable && mapBased();
        lugOn.setEnabled(enabled);
        lugRpm.setEnabled(enabled);
        lugKpa.setEnabled(enabled);
    }

    private boolean mapBased() {
        return table == null || table.mapBased;
    }

    private double ratio() {
        return table == null || !table.mapBased ? 1 : table.ve.yRatio;
    }

    private String unit() {
        return table == null ? "kPa" : table.loadUnit;
    }

    /** The high-load start in force, in the unit the load axis shows now. */
    private void showLoad() {
        double shown = mapBased() ? limits.highLoadKpa * ratio() : limits.start(table.ve.y, false, table.loadUnit);
        showing = true;
        try {
            highLoad.setText(VeLimits.number(shown, ratio()));
        } finally {
            showing = false;
        }
        highLoadUnit.setText(unit());
        enteredLoad = shown;
        loadEdited = false;
    }

    /** Reads every entry, shows what is wrong, and puts a valid set in force. */
    /** Wrapped, so that the always shown explanation never widens the settings. */
    private static String doneWithinHtml(String text) {
        return "<html><div style='width:" + com.formdev.flatlaf.util.UIScale.scale(460) + "px'>"
            + text.replace(" %", "&nbsp;%") + "</div></html>";
    }

    /** [tag:ve_warning_rows_text] The band's explanation names the load of the warning rows in force. */
    private void showWarningLoad() {
        String load = VeLimits.warningLoad(table, limits);
        String html = doneWithinHtml(doneWithinText(load));
        if (!html.equals(doneWithinText.getText())) {
            doneWithinText.setText(html);
        }
        tooltips();
    }

    String doneWithinTextForTests() {
        return doneWithinText.getText();
    }

    private void check() {
        if (showing) {
            return;
        }
        showWarningLoad();
        String[] problems = VeLimits.problems(entered);
        boolean valid = true;
        for (int i = 0; i < problems.length; i++) {
            messages[i].setText(problems[i] == null ? "" : problems[i]);
            valid &= problems[i] == null;
        }
        // The high-load start as entered, to show its rows also while another entry is not valid.
        VeLimits load = limits;
        String loadProblem = null;
        if (loadEdited) {
            if (mapBased()) {
                double kpa = Double.isNaN(enteredLoad) ? Double.NaN : VeLimits.enteredKpa(enteredLoad, ratio());
                loadProblem = VeLimits.highLoadKpaProblem(kpa, ratio(), unit());
                load = loadProblem == null ? limits.withHighLoadKpa(kpa) : limits;
            } else if (Double.isNaN(enteredLoad)) {
                loadProblem = "Enter a number, such as " + VeLimits.number(VeLimits.topThird(table.ve.y)) + ".";
            } else {
                load = limits.withHighLoadOther(enteredLoad, table.loadUnit);
            }
        }
        String doneProblem = VeLimits.doneWithinProblem(enteredDone);
        doneWithinMessage.setText(doneProblem == null ? "" : doneProblem);
        if (doneProblem == null) {
            load = load.withDoneWithin(enteredDone);
        }
        // [tag:ve_lug_filter] A load without a zone is said, not refused.
        String lugProblem = VeLimits.lugRpmProblem(enteredLugRpm);
        if (lugProblem == null) {
            lugProblem = VeLimits.lugKpaProblem(enteredLugKpa);
        }
        lugMessage.setText(lugProblem == null ? "" : lugProblem);
        if (lugProblem == null) {
            load = load.withLugFilter(enteredLugOn, enteredLugRpm, enteredLugKpa);
        }
        VeLimits next = valid ? load.withPercents(entered) : load;
        highLoadMessage.setText(loadProblem == null ? "" : loadProblem);
        valid &= loadProblem == null && doneProblem == null && lugProblem == null;
        if (!editable) {
            // [tag:ve_band_live] While live tuning writes only the band changes: the other entries are locked.
            next = doneProblem == null ? limits.withDoneWithin(enteredDone) : limits;
            valid = doneProblem == null;
        }
        if (valid && !next.equals(limits)) {
            damaged = false;
            limits = next;
            listener.accept(limits);
        }
        highLoadRows.setText(table == null ? "Connect to see which rows count." : table.highLoadRowsText(next));
        lugTop.setText(next.lugTopText());
        String lugWhy = !mapBased() ? LUG_NOT_MAP : next.lugNoZoneNote();
        lugNote.setText(lugWhy == null ? "" : lugWhy);
        lugNote.setVisible(lugWhy != null);
        risk.setVisible(table == null ? limits.risky(null, true, unit())
            : limits.risky(table.ve.y, table.mapBased, table.loadUnit));
        showBandAt();
        note.setText(!editable ? (valid ? LOCKED : LOCKED + " " + INVALID) : !valid ? INVALID : damaged ? DAMAGED : "");
        // An empty note takes no row, so that the lugging filter's row costs the settings no height.
        note.setVisible(!note.getText().isEmpty());
        tooltips();
    }

    private void tooltips() {
        for (VeLimits.Setting setting : VeLimits.Setting.values()) {
            String text = String.format(Locale.ROOT, "%s, default %s %%.", setting.range(),
                VeLimits.number(setting.defaultPercent));
            if (setting == VeLimits.Setting.STEP_LEANER_HIGH_LOAD || setting == VeLimits.Setting.SESSION_LEANER_HIGH_LOAD) {
                text += " 0 means no leaner change at all at high load.";
            }
            if (setting == VeLimits.Setting.STEP_RICHER_HIGH_LOAD || setting == VeLimits.Setting.SESSION_RICHER_HIGH_LOAD) {
                text += " A cylinder that is really lean at high load gets its fuel quickly with these. An exhaust leak "
                    + "reads as false lean, so high-load cells can get up to this much richer from a false reading.";
            }
            fields[setting.ordinal()].setToolTipText(VeLiveWindow.html(text));
        }
        String load = mapBased()
            ? String.format(Locale.ROOT, "A row whose load breakpoint is at or above this value is high load. %s to %s "
                + "%s, default %s %s.", VeLimits.number(VeLimits.MIN_HIGH_LOAD_KPA * ratio(), ratio()),
            VeLimits.number(VeLimits.MAX_HIGH_LOAD_KPA * ratio(), ratio()), unit(),
            VeLimits.number(VeLimits.DEFAULT_HIGH_LOAD_KPA * ratio(), ratio()), unit())
            : "A row whose load breakpoint is at or above this value is high load. The load is not MAP, so the value is "
            + "in the load axis's own unit; by default the top third of the axis counts.";
        doneWithin.setToolTipText(VeLiveWindow.html(String.format(Locale.ROOT, "%s to %s %%, default %s %%. %s",
            VeLimits.number(VeLimits.MIN_DONE_WITHIN_PERCENT), VeLimits.number(VeLimits.MAX_DONE_WITHIN_PERCENT),
            VeLimits.number(VeLimits.DEFAULT_DONE_WITHIN_PERCENT),
            doneWithinTip(VeLimits.warningLoad(table, limits)))));
        String lug = VeLiveWindow.html(mapBased() ? lugTip(limits) : LUG_NOT_MAP + " " + LUG_TIP);
        lugOn.setToolTipText(lug);
        lugRpm.setToolTipText(lug);
        lugKpa.setToolTipText(lug);
        highLoad.setToolTipText(VeLiveWindow.html(load + " Lowering it gives more rows the richer limits at high load. "
            + "The warning for a lean reading at high load starts at the lower of this value and the default, so "
            + "raising it never hides the warning."));
    }
}
