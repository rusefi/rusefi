package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession;
import com.rusefi.autotune.Limits;

import com.rusefi.core.preferences.storage.Node;

import javax.swing.*;
import java.awt.*;
import java.util.EnumMap;

/** Edit the complete set together so step and session limits cannot contradict one another. */
final class VeLimitsPanel extends JPanel {
    final EnumMap<Limits.Setting, JTextField> fields = new EnumMap<>(Limits.Setting.class);
    private final Node preferences;
    private final Runnable save;
    final JTextField step = new JTextField(7);
    final JTextField leaner = new JTextField(7);
    final JTextField richer = new JTextField(7);
    final JTextField band = new JTextField(7);
    final JTextField load = new JTextField(7);
    final JCheckBox lug = new JCheckBox("Do not learn while lugging");
    final JTextField rpm = new JTextField(7);
    final JTextField kpa = new JTextField(7);
    final JCheckBox warm = new JCheckBox(VeSettingsSection.WAIT_FOR_WARM_TEXT, true);
    final JButton use = new JButton("Use limits");
    final JButton defaults = new JButton("Back to defaults");
    final JLabel message = new JLabel();
    final JLabel bandAt = new JLabel();
    private double target = Double.NaN;
    private boolean bandOnly;
    private final JLabel units = new JLabel();
    private final Runnable beforeChange;
    private final Runnable afterChange;
    private AutotuneSession session;
    private Limits limits = Limits.DEFAULTS;
    private boolean waitForWarm = true;
    private int row;

    VeLimitsPanel(Runnable beforeChange, Runnable afterChange, Node preferences, Runnable save) {
        super(new GridBagLayout());
        this.preferences = preferences;
        this.save = save;
        limits = Limits.load(key -> preferences.getProperty(key, null));
        waitForWarm = VeSettingsSection.waitForWarmOn(preferences.getProperty(VeSettingsSection.WAIT_FOR_WARM_KEY, null));
        this.beforeChange = beforeChange;
        this.afterChange = afterChange;
        setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        percent(Limits.Setting.STEP, step);
        percent(Limits.Setting.STEP_LEANER_HIGH_LOAD, leaner);
        percent(Limits.Setting.STEP_RICHER_HIGH_LOAD, richer);
        percent(Limits.Setting.SESSION, new JTextField(7));
        percent(Limits.Setting.SESSION_LEANER_HIGH_LOAD, new JTextField(7));
        percent(Limits.Setting.SESSION_RICHER_HIGH_LOAD, new JTextField(7));
        field("Leave alone within ±", band, bandAt);
        band.setToolTipText("Lean cells in guarded rows still get fuel outside ±0.5%.");
        band.addActionListener(e -> use.doClick(0));
        band.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { showTarget(target); }
            @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { showTarget(target); }
            @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { showTarget(target); }
        });
        field("High load starts at", load, units);
        line(lug, rpm, new JLabel("rpm or less, from"), kpa, new JLabel("kPa"));
        line(warm);
        line(use, defaults);
        line(message);
        warm.setToolTipText(VeSettingsSection.WAIT_FOR_WARM_TIP);
        rpm.getAccessibleContext().setAccessibleName("Lugging RPM");
        kpa.getAccessibleContext().setAccessibleName("Lugging load in kPa");
        lug.addItemListener(e -> updateEnabled());
        use.addActionListener(e -> change());
        defaults.addActionListener(e -> install(Limits.DEFAULTS, true));
        bind(null);
    }

    private void percent(Limits.Setting setting, JTextField input) {
        fields.put(setting, input);
        field(setting.label, input, new JLabel("% (" + setting.range() + ")"));
    }

    private void field(String text, JTextField input, JLabel unit) {
        JLabel label = new JLabel(text);
        label.setLabelFor(input);
        line(label, input, unit);
    }

    private void line(JComponent... components) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = row++;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(3, 4, 3, 4);
        for (int i = 0; i < components.length; i++) {
            c.gridx = i;
            if (i == components.length - 1) {
                c.gridwidth = GridBagConstraints.REMAINDER;
                c.weightx = 1;
            }
            add(components[i], c);
        }
    }

    Limits current() {
        return limits;
    }

    void showTarget(double target) {
        this.target = target;
        String hint = Limits.bandAt(Limits.parse(band.getText()), target);
        String label = hint.isEmpty() ? "% AFR error" : "% " + hint;
        if (!label.equals(bandAt.getText())) {
            bandAt.setText(label);
        }
    }

    void bind(AutotuneSession session) {
        bandOnly = false;
        target = Double.NaN;
        use.setText("Use limits");
        this.session = session;
        if (session != null) {
            session.setLimits(limits, waitForWarm);
        }
        display();
    }

    void freeze(boolean allowBand) {
        bandOnly = allowBand;
        for (Component component : getComponents()) {
            component.setEnabled(false);
        }
        if (bandOnly) {
            band.setEnabled(true);
            bandAt.setEnabled(true);
            use.setEnabled(true);
            use.setText("Use band");
            message.setText("Only the leave-alone band can change during live tuning.");
        } else {
            message.setText("Restoring starting VE.");
        }
    }

    private void updateEnabled() {
        if (bandOnly) {
            freeze(true);
            return;
        }
        boolean connected = session != null;
        for (Component component : getComponents()) {
            component.setEnabled(connected);
        }
        lug.setEnabled(connected && session.mapBased());
        rpm.setEnabled(lug.isEnabled() && lug.isSelected());
        kpa.setEnabled(rpm.isEnabled());
    }

    private void display() {
        fields.forEach((setting, input) -> input.setText(Limits.number(limits.percent(setting))));
        band.setText(Limits.number(limits.doneWithinPercent));
        load.setText(session == null ? "" : Limits.number(session.highLoadStart(limits)));
        units.setText(session == null ? "" : session.loadUnit());
        lug.setSelected(limits.lugOn);
        rpm.setText(Limits.number(limits.lugRpm));
        kpa.setText(Limits.number(limits.lugKpa));
        warm.setSelected(waitForWarm);
        message.setText(session == null ? "Waiting for a tune" : session.highLoadRows());
        updateEnabled();
    }

    boolean pendingEdits() {
        return session != null && (fields.entrySet().stream().anyMatch(entry ->
            !entry.getValue().getText().equals(Limits.number(limits.percent(entry.getKey()))))
            || !band.getText().equals(Limits.number(limits.doneWithinPercent))
            || !load.getText().equals(Limits.number(session.highLoadStart(limits)))
            || lug.isSelected() != limits.lugOn || warm.isSelected() != waitForWarm
            || !rpm.getText().equals(Limits.number(limits.lugRpm)) || !kpa.getText().equals(Limits.number(limits.lugKpa)));
    }

    private void change() {
        try {
            if (bandOnly) {
                install(limits.withValidatedBand(Limits.parse(band.getText())), waitForWarm);
                return;
            }
            double[] values = new double[Limits.Setting.values().length];
            fields.forEach((setting, input) -> values[setting.ordinal()] = Limits.parse(input.getText()));
            Limits next = limits.validated(values, Limits.parse(band.getText()), lug.isSelected(),
                Limits.parse(rpm.getText()), Limits.parse(kpa.getText()));
            if (!load.getText().equals(Limits.number(session.highLoadStart(limits)))) {
                next = session.withHighLoadStart(next, Limits.parse(load.getText()));
            }
            install(next, warm.isSelected());
        } catch (IllegalArgumentException invalid) {
            message.setText("Limits unchanged. " + invalid.getMessage());
        }
    }

    private void install(Limits next, boolean wait) {
        beforeChange.run();
        limits = next;
        waitForWarm = wait;
        session.setLimits(limits, waitForWarm);
        display();
        afterChange.run();
        limits.save((key, value) -> {
            if (value == null) {
                preferences.getConfig().remove(key);
            } else {
                preferences.setProperty(key, value);
            }
        });
        preferences.setProperty(VeSettingsSection.WAIT_FOR_WARM_KEY, Boolean.toString(wait));
        save.run();
    }
}
