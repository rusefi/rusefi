package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.VeAnalyzeFilter;
import com.opensr5.ini.field.IniField;
import com.rusefi.core.preferences.storage.Node;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * One sample filter of the INI as one plain line: "Coolant at least [60] C   now 90   OK". The limit is saved with the
 * console's preferences when the INI lets the user change it. The INI's unconfigured custom filter shows nothing.
 */
final class VeFilterRow {
    /** Settings key prefix of a filter's limit, followed by the filter's INI name. */
    static final String KEY = "filter_limit.";
    static final String CUSTOM = "std_Custom";
    static final String OK = "OK";
    static final String BLOCKED = "Blocked";

    final VeAnalyzeFilter rule;
    /** "Coolant at least", or the INI's name of a filter the console cannot run. */
    final JLabel name = new JLabel();
    @Nullable
    final JSpinner limit;
    final JLabel unit = new JLabel();
    final JLabel now = new JLabel();
    final JLabel mark = new JLabel();
    private final String plain;
    private final String units;

    /**
     * @param saving runs a change of the settings and writes them to disk
     */
    VeFilterRow(VeAnalyzeFilter rule, @Nullable IniFileModel ini, Node settings, Consumer<Runnable> saving) {
        this.rule = rule;
        plain = plainName(rule);
        if (rule.isStandard()) {
            units = "";
            limit = null;
            name.setText(rule.getName());
            now.setText("");
            mark.setText(BLOCKED);
            mark.setIcon(new VeStatusStrip.LevelIcon(VeStatus.Level.ACTION, 14));
            mark.setToolTipText(VeLiveWindow.html("This filter of the INI is not supported by the console, so nothing "
                + "is learned while the INI names it."));
            return;
        }
        units = units(ini, rule.getOutputChannel());
        name.setText(plain + " " + condition(rule.getOperator()));
        name.setToolTipText(VeLiveWindow.html(String.format(Locale.ROOT, "A sample is not learned while %s %s the "
            + "limit. Channel %s, INI filter \"%s\".", plain.toLowerCase(Locale.ROOT), breaks(rule.getOperator()),
            rule.getOutputChannel(), rule.getDisplayName())));
        unit.setText(units);
        limit = new JSpinner(new SpinnerNumberModel(rule.getDefaultValue(), null, null, 1.0));
        limit.setEnabled(rule.isUserAdjustable());
        limit.getAccessibleContext().setAccessibleName(name.getText() + (units.isEmpty() ? "" : " (" + units + ")"));
        name.setLabelFor(limit);
        if (rule.isUserAdjustable()) {
            // A missing or damaged saved value is the INI's default.
            String key = KEY + rule.getName();
            double saved = VeAutotunePane.savedNumber(settings.getProperty(key, null));
            if (!Double.isNaN(saved)) {
                limit.setValue(saved);
            }
            limit.addChangeListener(e -> saving.accept(() -> settings.setProperty(key,
                Double.toString(((Number) limit.getValue()).doubleValue()))));
        } else {
            limit.setToolTipText("Set by the INI");
        }
    }

    /** The unconfigured custom filter of the INI: it filters nothing and is not shown. */
    static boolean hidden(VeAnalyzeFilter rule) {
        return rule.isStandard() && CUSTOM.equalsIgnoreCase(rule.getName());
    }

    /** "Coolant" for the filter on coolant: the words the console uses, else the INI's display name. */
    static String plainName(VeAnalyzeFilter rule) {
        String channel = rule.getOutputChannel() == null ? "" : rule.getOutputChannel().toLowerCase(Locale.ROOT);
        switch (channel) {
            case "rpmvalue":
            case "rpm":
                return "RPM";
            case "coolant":
            case "cltvalue":
                return "Coolant";
            case "intake":
            case "iatvalue":
                return "Intake air";
            case "tpsvalue":
                return "Throttle";
            case "deltatps":
                return "Throttle change";
            case "vbatt":
                return "Battery";
            case "mapvalue":
                return "MAP";
            default:
                String display = rule.getDisplayName() == null ? rule.getName() : rule.getDisplayName();
                return display.replaceFirst("(?i)^(minimum|maximum|min|max)\\s+", "");
        }
    }

    /** What the limit means: the operator rejects samples, so "<" keeps values at least the limit. */
    static String condition(String operator) {
        switch (operator == null ? "" : operator.trim()) {
            case "<":
                return "at least";
            case ">":
                return "at most";
            case "=":
                return "not";
            case "&":
                return "without bits";
            default:
                return operator;
        }
    }

    private static String breaks(String operator) {
        switch (operator == null ? "" : operator.trim()) {
            case "<":
                return "is below";
            case ">":
                return "is above";
            case "=":
                return "equals";
            case "&":
                return "has any bit of";
            default:
                return operator;
        }
    }

    static String units(@Nullable IniFileModel ini, String channel) {
        IniField field = ini == null ? null : ini.getAllOutputChannels().get(channel);
        String units = field == null || field.getUnits() == null ? "" : field.getUnits().trim();
        if (units.equalsIgnoreCase("deg C") || units.equalsIgnoreCase("degC") || units.equals("°C")) {
            return "C";
        }
        if (units.equalsIgnoreCase("rpm")) {
            return "RPM";
        }
        if (units.isEmpty() && "deltatps".equalsIgnoreCase(channel)) {
            // The throttle's change over the ECU's acceleration window, in percent of its travel.
            return "%";
        }
        return units;
    }

    double limit() {
        return limit == null ? Double.NaN : ((Number) limit.getValue()).doubleValue();
    }

    boolean passes(Map<String, Double> frame) {
        if (limit == null) {
            return hidden(rule);
        }
        return VeAutotune.passes(rule, frame.getOrDefault(rule.getOutputChannel(), Double.NaN), limit());
    }

    /** Shows the value now and whether it passes; returns that. */
    boolean update(Map<String, Double> frame) {
        boolean pass = passes(frame);
        update(frame.getOrDefault(rule.getOutputChannel(), Double.NaN), pass);
        return pass;
    }

    void update(double value, boolean pass) {
        if (limit != null) {
            now.setText(Double.isFinite(value) ? "now " + number(value) : "no reading");
            mark.setText(Double.isFinite(value) ? (pass ? OK : BLOCKED) : "");
            mark.setIcon(!Double.isFinite(value) ? null
                : new VeStatusStrip.LevelIcon(pass ? VeStatus.Level.WORKING : VeStatus.Level.ACTION, 14));
        }
    }

    /** "coolant below 60 C" while the filter blocks; for the status lines. */
    String blockedText() {
        if (limit == null) {
            return rule.getName() + " filter of the INI is not supported";
        }
        String what = plain.equals("RPM") ? "RPM" : plain.toLowerCase(Locale.ROOT);
        String limitText = number(limit()) + (units.isEmpty() ? "" : " " + units);
        switch (rule.getOperator().trim()) {
            case "<":
                return what + " below " + limitText;
            case ">":
                return what + " above " + limitText;
            default:
                return what + " " + breaks(rule.getOperator()) + " " + limitText;
        }
    }

    static String number(double value) {
        if (Math.abs(value - Math.rint(value)) < 1e-9 || Math.abs(value) >= 100) {
            return String.format(Locale.ROOT, "%.0f", value);
        }
        return String.format(Locale.ROOT, Math.abs(value) >= 10 ? "%.1f" : "%.2f", value);
    }
}
