package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * How far VE Autotune may change a cell's fuel, and where high load starts: the operator's settings, used by live
 * writing and by Apply. [tag:ve_autotune_step_limits] Immutable: a change makes a new object, which the pane hands
 * to its tables, the plan and the live session. Changes are fractions of the fuel the cell gets now (per update) or
 * had at Start (per session). The defaults are TunerStudio's (VE Analyze Live): a cell's fuel moves at most 50 % from
 * its fuel at Start, richer or leaner, at any load, and one update may make all of that ([tag:ve_limits_marker] for
 * limits stored before). Richer and leaner can have their own limits at high load, where a cylinder that is really lean
 * must get its fuel quickly and taking fuel out does the most harm. A write that would pass a limit is cut to it.
 * <p>
 * High load starts at {@link #highLoadKpa} in stored kPa when the VE load is MAP, in any display unit. For any other
 * load it starts at {@link #highLoadOther} in that axis's unit, kept apart so that one is never read as the other;
 * NaN, or a value entered for another unit, means the first row of the top third of the axis.
 */
final class VeLimits {
    static final double DEFAULT_HIGH_LOAD_KPA = 75;
    static final double MIN_HIGH_LOAD_KPA = 20;
    static final double MAX_HIGH_LOAD_KPA = 400;
    /** Shown over stored units of a load axis in psi. */
    static final double PSI_RATIO = 0.145038;
    /** A load entered in another unit than kPa is kept to this many kPa, so that it can be shown again unchanged. */
    static final double ENTERED_KPA_STEP = 0.1;
    /**
     * [tag:ve_autotune_done_within] The error band, "Leave alone within ± X % AFR error": a cell whose full measured
     * need is within this of the target, in percent of its fuel (the AFR error in percent), is not corrected and counts
     * as done. The owner's default is 2 %; it stays the operator's setting. A lean reading in a high-load row is done
     * only within the smaller of this and the deadband ({@link VeAutotune#doneWithin}), and the smallest step written
     * stays the smaller of this and the deadband.
     */
    static final double DEFAULT_DONE_WITHIN_PERCENT = 2;
    static final double MIN_DONE_WITHIN_PERCENT = 0.2;
    static final double MAX_DONE_WITHIN_PERCENT = 5;
    /** The entry's label and unit: "Leave alone within ± [2] % AFR error". */
    static final String DONE_WITHIN_LABEL = "Leave alone within ±";
    static final String DONE_WITHIN_UNIT = "% AFR error";
    /** How messages about the entry name it. */
    static final String BAND_NAME = "Leave alone within";
    static final String DONE_WITHIN_KEY = "done_within_percent";
    /**
     * [tag:ve_band_marker] Written by {@link #save} next to the band: the stored band is the operator's own choice.
     * Every earlier save wrote the band, the default too, so a stored band without this key that equals
     * {@link #OLD_DEFAULT_DONE_WITHIN_PERCENT} exactly is the old default, never chosen, and reads as today's default.
     * Any other stored band is kept. The same pattern as [tag:ve_limits_marker].
     */
    static final String DONE_WITHIN_MARKER_KEY = "done_within_chosen";
    /** The band's default before the owner's 2 % ([tag:ve_band_marker]). */
    private static final double OLD_DEFAULT_DONE_WITHIN_PERCENT = 0.5;

    /**
     * What a band means at a target, beside the entry: "= ±0.29 AFR at 14.6", or in lambda "= ±0.020 λ at 1.00"; empty
     * without a target. AFR when the target is above 3, as the cards show it.
     */
    static String bandAt(double percent, double target) {
        if (!(target > 0) || !Double.isFinite(percent)) {
            return "";
        }
        double band = target * percent / 100;
        return target > 3 ? String.format(Locale.ROOT, "= ±%.2f AFR at %.1f", band, target)
            : String.format(Locale.ROOT, "= ±%.3f λ at %.2f", band, target);
    }

    /**
     * The six percentages, in the order the settings show them. The smallest change per update other than 0 is the
     * deadband ({@link VeAutotune#DEADBAND}): a smaller limit would never move a cell.
     */
    enum Setting {
        STEP("Largest change per update, richer or leaner", "step_percent", 50, 0.5, 50, false),
        STEP_LEANER_HIGH_LOAD("Largest leaner change per update at high load", "step_leaner_high_load_percent", 50,
            0.5, 50, true),
        SESSION("Largest change per session, richer or leaner", "session_percent", 50, 1, 50, false),
        SESSION_LEANER_HIGH_LOAD("Largest leaner change per session at high load",
            "session_leaner_high_load_percent", 50, 1, 50, true),
        STEP_RICHER_HIGH_LOAD("Largest richer change per update at high load", "step_richer_high_load_percent", 50,
            0.5, 50, false),
        SESSION_RICHER_HIGH_LOAD("Largest richer change per session at high load",
            "session_richer_high_load_percent", 50, 1, 50, false);

        final String label;
        final String key;
        final double defaultPercent;
        /** The smallest value other than 0. */
        final double minPercent;
        final double maxPercent;
        /** 0 is allowed too: no leaner change at all. */
        final boolean zero;

        Setting(String label, String key, double defaultPercent, double minPercent, double maxPercent, boolean zero) {
            this.label = label;
            this.key = key;
            this.defaultPercent = defaultPercent;
            this.minPercent = minPercent;
            this.maxPercent = maxPercent;
            this.zero = zero;
        }

        boolean allows(double value) {
            return zero && value == 0 || value >= minPercent && value <= maxPercent;
        }

        /** "the leaner change per update at high load", as other messages name it. */
        String phrase() {
            return "the " + label.substring("Largest ".length());
        }

        /** "0, or 0.5 to 50 %" */
        String range() {
            return (zero ? "0, or " : "") + number(minPercent) + " to " + number(maxPercent) + " %";
        }
    }

    static final String HIGH_LOAD_LABEL = "High load starts at";
    static final String HIGH_LOAD_KPA_KEY = "high_load_kpa";
    static final String HIGH_LOAD_OTHER_KEY = "high_load_other";
    static final String HIGH_LOAD_OTHER_UNIT_KEY = "high_load_other_unit";
    /**
     * [tag:ve_limits_marker] Written by {@link #save} next to the six percentages: the set is the user's own choice.
     * Before the defaults became TunerStudio's, every save wrote all six values, so a stored set without this key that
     * equals {@link #OLD_DEFAULT_PERCENTS} exactly is the old defaults, never chosen, and reads as today's defaults.
     * Any other stored set is kept as it is. Only the key's presence counts.
     */
    static final String LIMITS_MARKER_KEY = "limits_chosen";
    /** The defaults before TunerStudio's, in {@link Setting} order ([tag:ve_limits_marker]). */
    private static final double[] OLD_DEFAULT_PERCENTS = {5, 2, 15, 6, 15, 30};

    /**
     * [tag:ve_lug_filter] The lugging filter. While the engine lugs (low RPM, throttle well open, below high load) the
     * wideband reads lean whatever the fuel, so fuel added on those readings ends up in the cells around them. A
     * reading of a table whose load is MAP is a lugging reading when the filter is on, its RPM is at or below
     * {@link #lugRpm}, its load is at or above {@link #lugKpa} and below the start of the warning rows
     * ({@link #warningStartKpa}: the lower of where high load starts and its default, so that raising the setting never
     * takes a reading from a warning row). No cell learns a lugging reading, lean or rich; its time counts under
     * {@link VeRejectReason#LUGGING}. Every reading at or above the start of the warning rows is learned as without the
     * filter, and the filter judges no reading anywhere else. It keeps no state and only decides what is learned: it
     * never delays or holds a write. Where {@link #lugKpa} is at or above the start of the warning rows it has no zone.
     */
    static final String LUG_LABEL = "Do not learn while lugging";
    static final boolean DEFAULT_LUG_ON = true;
    static final double DEFAULT_LUG_RPM = 1300;
    static final double DEFAULT_LUG_KPA = 55;
    static final double MIN_LUG_RPM = 500;
    static final double MAX_LUG_RPM = 3000;
    static final double MIN_LUG_KPA = MIN_HIGH_LOAD_KPA;
    static final double MAX_LUG_KPA = MAX_HIGH_LOAD_KPA;
    static final String LUG_ON_KEY = "lug_filter_on";
    static final String LUG_RPM_KEY = "lug_filter_rpm";
    static final String LUG_KPA_KEY = "lug_filter_kpa";

    static final VeLimits DEFAULTS = new VeLimits(defaults(), DEFAULT_HIGH_LOAD_KPA, Double.NaN, null,
        DEFAULT_DONE_WITHIN_PERCENT);

    /** Percentages over {@link Setting} order. */
    private final double[] percent;
    final double highLoadKpa;
    /** High load start for a load that is not MAP, in {@link #highLoadOtherUnit}; NaN for the top third. */
    final double highLoadOther;
    @Nullable
    final String highLoadOtherUnit;
    /** The leave-alone band, in percent ({@link #DEFAULT_DONE_WITHIN_PERCENT}). */
    final double doneWithinPercent;
    /** [tag:ve_lug_filter] The lugging filter is on. */
    final boolean lugOn;
    /** [tag:ve_lug_filter] A lugging reading's RPM is at or below this. */
    final double lugRpm;
    /** [tag:ve_lug_filter] A lugging reading's load is at or above this, in kPa. */
    final double lugKpa;

    VeLimits(double[] percent, double highLoadKpa, double highLoadOther, @Nullable String highLoadOtherUnit) {
        this(percent, highLoadKpa, highLoadOther, highLoadOtherUnit, DEFAULT_DONE_WITHIN_PERCENT);
    }

    VeLimits(double[] percent, double highLoadKpa, double highLoadOther, @Nullable String highLoadOtherUnit,
             double doneWithinPercent) {
        this(percent, highLoadKpa, highLoadOther, highLoadOtherUnit, doneWithinPercent, DEFAULT_LUG_ON,
            DEFAULT_LUG_RPM, DEFAULT_LUG_KPA);
    }

    VeLimits(double[] percent, double highLoadKpa, double highLoadOther, @Nullable String highLoadOtherUnit,
             double doneWithinPercent, boolean lugOn, double lugRpm, double lugKpa) {
        if (percent.length != Setting.values().length) {
            throw new IllegalArgumentException("Expected " + Setting.values().length + " limits");
        }
        this.percent = percent.clone();
        this.highLoadKpa = highLoadKpa;
        this.highLoadOther = Double.isNaN(highLoadOther) || highLoadOtherUnit == null ? Double.NaN : highLoadOther;
        this.highLoadOtherUnit = Double.isNaN(this.highLoadOther) ? null : highLoadOtherUnit;
        this.doneWithinPercent = doneWithinPercent;
        this.lugOn = lugOn;
        this.lugRpm = lugRpm;
        this.lugKpa = lugKpa;
    }

    private static double[] defaults() {
        double[] values = new double[Setting.values().length];
        for (Setting setting : Setting.values()) {
            values[setting.ordinal()] = setting.defaultPercent;
        }
        return values;
    }

    double percent(Setting setting) {
        return percent[setting.ordinal()];
    }

    double[] percents() {
        return percent.clone();
    }

    private double fraction(Setting setting) {
        return percent(setting) / 100;
    }

    VeLimits withPercents(double[] percents) {
        return new VeLimits(percents, highLoadKpa, highLoadOther, highLoadOtherUnit, doneWithinPercent, lugOn, lugRpm,
            lugKpa);
    }

    VeLimits withHighLoadKpa(double kpa) {
        return new VeLimits(percent, kpa, highLoadOther, highLoadOtherUnit, doneWithinPercent, lugOn, lugRpm, lugKpa);
    }

    /** @param value NaN for the top third of the axis */
    VeLimits withHighLoadOther(double value, @Nullable String unit) {
        return new VeLimits(percent, highLoadKpa, value, unit, doneWithinPercent, lugOn, lugRpm, lugKpa);
    }

    VeLimits withDoneWithin(double percent) {
        return new VeLimits(this.percent, highLoadKpa, highLoadOther, highLoadOtherUnit, percent, lugOn, lugRpm,
            lugKpa);
    }

    /** [tag:ve_lug_filter] The lugging filter on or off, at or below this RPM, from this load in kPa. */
    VeLimits withLugFilter(boolean on, double rpm, double kpa) {
        return new VeLimits(percent, highLoadKpa, highLoadOther, highLoadOtherUnit, doneWithinPercent, on, rpm, kpa);
    }

    /** [tag:ve_lug_filter] The lugging filter off, its numbers kept. */
    VeLimits withoutLugFilter() {
        return withLugFilter(false, lugRpm, lugKpa);
    }

    /**
     * [tag:ve_autotune_guarded_rows] Where the warning rows of a load that is MAP start, in kPa: the lower of where
     * high load starts and its default.
     */
    double warningStartKpa() {
        return Math.min(highLoadKpa, DEFAULT_HIGH_LOAD_KPA);
    }

    /**
     * [tag:ve_lug_filter] A reading of a table whose load is MAP, at this RPM and this load in kPa, is a lugging
     * reading.
     */
    boolean lugging(double rpm, double loadKpa) {
        return lugOn && rpm <= lugRpm && loadKpa >= lugKpa && loadKpa < warningStartKpa();
    }

    /** [tag:ve_lug_filter] The filter is on and some load lies between its load and the start of the warning rows. */
    boolean lugZone() {
        return lugOn && lugKpa < warningStartKpa();
    }

    /**
     * [tag:ve_lug_filter] The note where the filter has no zone, or null: its load is at or above the start of the
     * warning rows. The value stays in force.
     */
    @Nullable
    String lugNoZoneNote() {
        return lugOn && !lugZone() ? "No zone: from " + number(warningStartKpa()) + " kPa up every reading is "
            + "learned." : null;
    }

    /** [tag:ve_lug_filter] "up to 75 kPa": the top of the zone, the start of the warning rows. */
    String lugTopText() {
        return "up to " + number(warningStartKpa()) + " kPa";
    }

    /**
     * [tag:ve_lug_filter] The sentence of What Start does while the filter has a zone: "Not learned while lugging: at or
     * below 1300 rpm, from 55 to 75 kPa."; empty otherwise.
     */
    String lugSentence() {
        return lugZone() ? "Not learned while lugging: at or below " + number(lugRpm) + " rpm, from " + number(lugKpa)
            + " to " + number(warningStartKpa()) + " kPa." : "";
    }

    /**
     * [tag:ve_lug_filter] The line of a cell that can get no reading because of the filter: "Not learned: lugging, to
     * 1300 rpm, from 55 kPa", short enough for the cell box with any setting that leaves the filter a zone.
     */
    String lugCellLine() {
        return "Not learned: lugging, to " + number(lugRpm) + " rpm, from " + number(lugKpa) + " kPa";
    }

    /** Problem of the lugging filter's RPM, or null. */
    @Nullable
    static String lugRpmProblem(double rpm) {
        if (Double.isNaN(rpm)) {
            return "Enter a number, such as " + number(DEFAULT_LUG_RPM) + ".";
        }
        return rpm >= MIN_LUG_RPM - 1e-9 && rpm <= MAX_LUG_RPM + 1e-9 ? null
            : "Enter " + number(MIN_LUG_RPM) + " to " + number(MAX_LUG_RPM) + " rpm.";
    }

    /** Problem of the lugging filter's load in kPa, or null; a load without a zone is no problem. */
    @Nullable
    static String lugKpaProblem(double kpa) {
        if (Double.isNaN(kpa)) {
            return "Enter a number, such as " + number(DEFAULT_LUG_KPA) + ".";
        }
        return kpa >= MIN_LUG_KPA - 1e-9 && kpa <= MAX_LUG_KPA + 1e-9 ? null
            : "Enter " + number(MIN_LUG_KPA) + " to " + number(MAX_LUG_KPA) + " kPa.";
    }

    /** The leave-alone band as a fraction of the cell's fuel; a lean reading at high load uses less. */
    double doneWithin() {
        return doneWithinPercent / 100;
    }

    static boolean doneWithinAllowed(double percent) {
        return percent >= MIN_DONE_WITHIN_PERCENT - 1e-9 && percent <= MAX_DONE_WITHIN_PERCENT + 1e-9;
    }

    /** Problem of a leave-alone band in percent, or null. */
    @Nullable
    static String doneWithinProblem(double percent) {
        if (Double.isNaN(percent)) {
            return "Enter a number, such as 0,5 or 2.";
        }
        return doneWithinAllowed(percent) ? null : "Enter " + number(MIN_DONE_WITHIN_PERCENT) + " to "
            + number(MAX_DONE_WITHIN_PERCENT) + " %.";
    }

    /** "; leave alone within ± 2 % AFR error", for the limits line: always, the default too. */
    String doneWithinText() {
        return "; " + bandText();
    }

    /** "leave alone within ± 2 % AFR error" */
    String bandText() {
        return "leave alone within ± " + number(doneWithinPercent) + " % AFR error";
    }

    /** Largest relative increase of one update in a cell of a high-load row or not. */
    double maxStepUp(boolean highLoad) {
        return fraction(highLoad ? Setting.STEP_RICHER_HIGH_LOAD : Setting.STEP);
    }

    double maxStepDown(boolean highLoad) {
        return fraction(highLoad ? Setting.STEP_LEANER_HIGH_LOAD : Setting.STEP);
    }

    /** Live tuning: largest relative increase of a cell's fuel over one session, from its fuel at Start. */
    double maxSessionUp(boolean highLoad) {
        return fraction(highLoad ? Setting.SESSION_RICHER_HIGH_LOAD : Setting.SESSION);
    }

    double maxSessionDown(boolean highLoad) {
        return fraction(highLoad ? Setting.SESSION_LEANER_HIGH_LOAD : Setting.SESSION);
    }

    /**
     * Rows whose load breakpoint is at or above where high load starts.
     * @param shown the breakpoints in the units they are shown in
     * @param ratio shown over stored units of the breakpoints
     * @param mapBased the load is MAP, stored in kPa
     * @param unit the unit the breakpoints are shown in
     */
    boolean[] highLoadRows(Double[] shown, double ratio, boolean mapBased, String unit) {
        return rows(shown, ratio, mapBased, start(shown, mapBased, unit));
    }

    /**
     * [tag:ve_autotune_guarded_rows] The rows of the rules that are no setting ({@link #warningRows}), as texts name
     * them: raising where high load starts never lifts them, so they start at the lower of the two.
     */
    static final String WARNING_FROM = "from the default high-load start (or yours, if lower)";
    /** {@link #WARNING_FROM} at the start of a sentence. */
    static final String WARNING_FROM_START = "From the default high-load start (or yours, if lower)";

    /**
     * [tag:ve_warning_rows_text] The load where the warning rows ({@link #warningRows}) start, as the screen shows it:
     * "75 kPa", from the table's own first warning row; without a table the MAP value, as the settings then show
     * MAP. Null where no row of the table is a warning row.
     */
    @Nullable
    static String warningLoad(@Nullable VeAutotune table, VeLimits limits) {
        if (table == null) {
            return number(limits.warningStartKpa()) + " kPa";
        }
        return table.warningLoad(limits);
    }

    /** [tag:ve_warning_rows_text] "from 75 kPa up"; {@link #WARNING_FROM} without a warning row. */
    static String warningFrom(@Nullable String load) {
        return load == null ? WARNING_FROM : "from " + load + " up";
    }

    /** [tag:ve_warning_rows_text] "From 75 kPa up", at the start of a sentence. */
    static String warningFromStart(@Nullable String load) {
        return load == null ? WARNING_FROM_START : "From " + load + " up";
    }

    /** [tag:ve_warning_rows_text] "Below 75 kPa": the rows under the warning rows. */
    static String belowWarning(@Nullable String load) {
        return load == null ? "Below those rows" : "Below " + load;
    }

    /**
     * Rows where a lean reading is warned of: from the lower of the setting and its default, so that raising the
     * setting never hides the warning.
     */
    boolean[] warningRows(Double[] shown, double ratio, boolean mapBased, String unit) {
        double start = mapBased ? warningStartKpa()
            : Math.min(start(shown, false, unit), DEFAULTS.start(shown, false, unit));
        return rows(shown, ratio, mapBased, start);
    }

    /** Where high load starts, in stored kPa for MAP, else in the axis's units. */
    double start(Double[] shown, boolean mapBased, String unit) {
        if (mapBased) {
            return highLoadKpa;
        }
        return !Double.isNaN(highLoadOther) && unit.equals(highLoadOtherUnit) ? highLoadOther : topThird(shown);
    }

    /** The first breakpoint of the top third of the axis. */
    static double topThird(Double[] shown) {
        double first = shown[0];
        double last = shown[shown.length - 1];
        double from = first + (last - first) * 2 / 3;
        for (Double bin : shown) {
            if (bin >= from - 1e-9) {
                return bin;
            }
        }
        return last;
    }

    private static boolean[] rows(Double[] shown, double ratio, boolean mapBased, double start) {
        boolean[] rows = new boolean[shown.length];
        for (int row = 0; row < rows.length; row++) {
            double stored = mapBased ? shown[row] / ratio : shown[row];
            // A breakpoint read back through the display scale may miss the stored value by a rounding error.
            rows[row] = stored >= start - 1e-6 * Math.max(1, Math.abs(start));
        }
        return rows;
    }

    /** The unit a load axis is shown in: kPa or psi for MAP by its scale, else the INI's units. */
    static String loadUnit(boolean mapBased, double ratio, @Nullable String iniUnits) {
        if (mapBased && Math.abs(ratio - 1) < 1e-9) {
            return "kPa";
        }
        if (mapBased && Math.abs(ratio - PSI_RATIO) < 1e-6) {
            return "psi";
        }
        return iniUnits == null ? "" : iniUnits.trim();
    }

    /** Problems of the six percentages, per {@link Setting}; null where a value is fine. */
    static String[] problems(double[] percents) {
        String[] problems = new String[Setting.values().length];
        for (Setting setting : Setting.values()) {
            double value = percents[setting.ordinal()];
            if (Double.isNaN(value)) {
                problems[setting.ordinal()] = "Enter a number, such as 5 or 2,5.";
            } else if (!setting.allows(value)) {
                problems[setting.ordinal()] = "Enter " + setting.range() + ".";
            }
        }
        notAbove(percents, problems, Setting.STEP, Setting.SESSION, "the change per session");
        notAbove(percents, problems, Setting.STEP_LEANER_HIGH_LOAD, Setting.STEP, "the change per update");
        notAbove(percents, problems, Setting.SESSION_LEANER_HIGH_LOAD, Setting.SESSION, "the change per session");
        notAbove(percents, problems, Setting.STEP_LEANER_HIGH_LOAD, Setting.SESSION_LEANER_HIGH_LOAD,
            "the leaner change per session at high load");
        notBelow(percents, problems, Setting.STEP_RICHER_HIGH_LOAD, Setting.STEP, "the change per update");
        notBelow(percents, problems, Setting.SESSION_RICHER_HIGH_LOAD, Setting.SESSION, "the change per session");
        notAbove(percents, problems, Setting.STEP_RICHER_HIGH_LOAD, Setting.SESSION_RICHER_HIGH_LOAD,
            "the richer change per session at high load");
        return problems;
    }

    /** Both entries of a broken rule say so, so that the one just typed in shows a message too. */
    private static void notAbove(double[] percents, String[] problems, Setting value, Setting limit, String what) {
        if (problems[value.ordinal()] == null && problems[limit.ordinal()] == null
                && percents[value.ordinal()] > percents[limit.ordinal()]) {
            problems[value.ordinal()] = String.format(Locale.ROOT, "May not be more than %s (%s %%).", what,
                number(percents[limit.ordinal()]));
            problems[limit.ordinal()] = String.format(Locale.ROOT, "May not be less than %s (%s %%).", value.phrase(),
                number(percents[value.ordinal()]));
        }
    }

    private static void notBelow(double[] percents, String[] problems, Setting value, Setting limit, String what) {
        if (problems[value.ordinal()] == null && problems[limit.ordinal()] == null
                && percents[value.ordinal()] < percents[limit.ordinal()]) {
            problems[value.ordinal()] = String.format(Locale.ROOT, "May not be less than %s (%s %%).", what,
                number(percents[limit.ordinal()]));
            problems[limit.ordinal()] = String.format(Locale.ROOT, "May not be more than %s (%s %%).", value.phrase(),
                number(percents[value.ordinal()]));
        }
    }

    static boolean valid(double[] percents) {
        for (String problem : problems(percents)) {
            if (problem != null) {
                return false;
            }
        }
        return true;
    }

    /** Problem of a MAP high-load start in kPa, or null. */
    @Nullable
    static String highLoadKpaProblem(double kpa, double ratio, String unit) {
        if (Double.isNaN(kpa)) {
            return "Enter a number, such as " + number(DEFAULT_HIGH_LOAD_KPA * ratio, ratio) + ".";
        }
        if (kpa < MIN_HIGH_LOAD_KPA - 1e-9 || kpa > MAX_HIGH_LOAD_KPA + 1e-9) {
            return String.format(Locale.ROOT, "Enter %s to %s %s.", number(MIN_HIGH_LOAD_KPA * ratio, ratio),
                number(MAX_HIGH_LOAD_KPA * ratio, ratio), unit);
        }
        return null;
    }

    private static final Pattern NUMBER = Pattern.compile("[+-]?(\\d+([.,]\\d*)?|[.,]\\d+)");

    /** A number typed by the user, with a decimal point or comma; NaN for anything else. */
    static double parse(@Nullable String text) {
        String trimmed = text == null ? "" : text.trim();
        if (!NUMBER.matcher(trimmed).matches()) {
            return Double.NaN;
        }
        return Double.parseDouble(trimmed.replace(',', '.'));
    }

    /**
     * kPa from a load typed in the axis's display unit: on the {@link #ENTERED_KPA_STEP} grid when that still shows as
     * typed, so that 10.88 psi is 75 kPa, else exact, so that 11 psi shows as 11 again.
     */
    static double enteredKpa(double shown, double ratio) {
        double kpa = shown / ratio;
        if (Math.abs(ratio - 1) < 1e-9) {
            return kpa;
        }
        double grid = Math.rint(kpa / ENTERED_KPA_STEP) * ENTERED_KPA_STEP;
        return number(grid * ratio, ratio).equals(number(shown, ratio)) ? grid : kpa;
    }

    /** A value as the settings show it: at most two decimals, no trailing zeros. */
    static String number(double value) {
        return BigDecimal.valueOf(Math.rint(value * 100) / 100).stripTrailingZeros().toPlainString();
    }

    /** A load in a unit with this display ratio: two decimals in psi, one in kPa. */
    static String number(double value, double ratio) {
        double scale = Math.abs(ratio - 1) < 1e-9 ? 10 : 100;
        return BigDecimal.valueOf(Math.rint(value * scale) / scale).stripTrailingZeros().toPlainString();
    }

    /** "+5 % / -5 %", with "no leaner change" for 0. */
    private String pair(Setting up, Setting down) {
        String leaner = percent(down) == 0 ? "no leaner change" : "-" + number(percent(down)) + " %";
        return "+" + number(percent(up)) + " % / " + leaner;
    }

    /** The limits per update at high load, as the texts name them. */
    String highLoadStepText() {
        return pair(Setting.STEP_RICHER_HIGH_LOAD, Setting.STEP_LEANER_HIGH_LOAD);
    }

    /** The limits per update, as the texts name them; the high-load pair only where it differs (words-6). */
    String stepText() {
        return pairs(pair(Setting.STEP, Setting.STEP), " per update", pair(Setting.STEP_RICHER_HIGH_LOAD,
            Setting.STEP_LEANER_HIGH_LOAD));
    }

    /** The limits per session, as the texts name them; the high-load pair only where it differs (words-6). */
    String sessionText() {
        return pairs(pair(Setting.SESSION, Setting.SESSION), " per session", pair(Setting.SESSION_RICHER_HIGH_LOAD,
            Setting.SESSION_LEANER_HIGH_LOAD));
    }

    /** Whether a limit at high load differs from the one elsewhere, so that the texts name high load (words-6). */
    boolean namesHighLoad() {
        return !pair(Setting.STEP, Setting.STEP).equals(pair(Setting.STEP_RICHER_HIGH_LOAD,
            Setting.STEP_LEANER_HIGH_LOAD)) || !pair(Setting.SESSION, Setting.SESSION).equals(
            pair(Setting.SESSION_RICHER_HIGH_LOAD, Setting.SESSION_LEANER_HIGH_LOAD));
    }

    private static String pairs(String plain, String per, String highLoad) {
        return plain + per + (plain.equals(highLoad) ? "" : " (" + highLoad + " at high load)");
    }

    /**
     * Where high load starts gives more rows a larger limit than by default, so a wrong reading moves fuel further
     * there: it starts lower in this load axis while high load allows more richer change than elsewhere, or higher
     * while high load allows less leaner change than elsewhere. No percentage can be above its default: each default
     * is its range's top.
     * @param shown the load breakpoints as shown, null without a table (then the load counts as MAP)
     */
    boolean risky(@Nullable Double[] shown, boolean mapBased, String unit) {
        boolean richer = percent(Setting.STEP_RICHER_HIGH_LOAD) > percent(Setting.STEP) + 1e-9
            || percent(Setting.SESSION_RICHER_HIGH_LOAD) > percent(Setting.SESSION) + 1e-9;
        boolean leaner = percent(Setting.STEP_LEANER_HIGH_LOAD) < percent(Setting.STEP) - 1e-9
            || percent(Setting.SESSION_LEANER_HIGH_LOAD) < percent(Setting.SESSION) - 1e-9;
        double start;
        double byDefault;
        if (shown == null || mapBased) {
            start = highLoadKpa;
            byDefault = DEFAULT_HIGH_LOAD_KPA;
        } else {
            start = start(shown, false, unit);
            byDefault = DEFAULTS.start(shown, false, unit);
        }
        return richer && start < byDefault - 1e-9 || leaner && start > byDefault + 1e-9;
    }

    /**
     * Reads the saved limits; a missing or damaged value is its default, and a set that does not fit is the defaults.
     * The old defaults stored without the marker are the defaults too ([tag:ve_limits_marker]).
     */
    static VeLimits load(Node node) {
        double[] values = new double[Setting.values().length];
        for (Setting setting : Setting.values()) {
            double value = stored(node, setting.key);
            values[setting.ordinal()] = Double.isNaN(value) || !setting.allows(value) ? setting.defaultPercent : value;
        }
        if (!valid(values) || oldDefaultsNeverChosen(node)) {
            values = defaults();
        }
        double kpa = stored(node, HIGH_LOAD_KPA_KEY);
        if (Double.isNaN(kpa) || kpa < MIN_HIGH_LOAD_KPA || kpa > MAX_HIGH_LOAD_KPA) {
            kpa = DEFAULT_HIGH_LOAD_KPA;
        }
        String unit = node.getProperty(HIGH_LOAD_OTHER_UNIT_KEY, null);
        double done = stored(node, DONE_WITHIN_KEY);
        if (Double.isNaN(done) || !doneWithinAllowed(done) || oldBandNeverChosen(node)) {
            done = DEFAULT_DONE_WITHIN_PERCENT;
        }
        return new VeLimits(values, kpa, stored(node, HIGH_LOAD_OTHER_KEY), unit, done, storedLugOn(node),
            storedLugRpm(node), storedLugKpa(node));
    }

    /** [tag:ve_lug_filter] The stored switch; absent or damaged: on. */
    private static boolean storedLugOn(Node node) {
        return !"false".equals(node.getProperty(LUG_ON_KEY, null));
    }

    private static boolean lugOnDamaged(Node node) {
        String text = node.getProperty(LUG_ON_KEY, null);
        return text != null && !"true".equals(text) && !"false".equals(text);
    }

    private static double storedLugRpm(Node node) {
        double rpm = stored(node, LUG_RPM_KEY);
        return Double.isNaN(rpm) || lugRpmProblem(rpm) != null ? DEFAULT_LUG_RPM : rpm;
    }

    private static double storedLugKpa(Node node) {
        double kpa = stored(node, LUG_KPA_KEY);
        return Double.isNaN(kpa) || lugKpaProblem(kpa) != null ? DEFAULT_LUG_KPA : kpa;
    }

    /**
     * [tag:ve_limits_marker] No marker, and all six stored percentages are exactly the old defaults: saved before the
     * defaults changed, by a user who may never have chosen them.
     */
    private static boolean oldDefaultsNeverChosen(Node node) {
        if (node.getProperty(LIMITS_MARKER_KEY, null) != null) {
            return false;
        }
        for (Setting setting : Setting.values()) {
            if (!(stored(node, setting.key) == OLD_DEFAULT_PERCENTS[setting.ordinal()])) {
                return false;
            }
        }
        return true;
    }

    /** [tag:ve_band_marker] No marker, and the stored band is exactly the old default: never chosen. */
    private static boolean oldBandNeverChosen(Node node) {
        return node.getProperty(DONE_WITHIN_MARKER_KEY, null) == null
            && stored(node, DONE_WITHIN_KEY) == OLD_DEFAULT_DONE_WITHIN_PERCENT;
    }

    /** The saved value differs from what {@link #load} reads; the old defaults never chosen are not damaged. */
    static boolean damaged(Node node) {
        VeLimits loaded = load(node);
        boolean migrated = oldDefaultsNeverChosen(node);
        for (Setting setting : Setting.values()) {
            if (!migrated && node.getProperty(setting.key, null) != null
                    && !(stored(node, setting.key) == loaded.percent(setting))) {
                return true;
            }
        }
        if (node.getProperty(HIGH_LOAD_KPA_KEY, null) != null
                && !(stored(node, HIGH_LOAD_KPA_KEY) == loaded.highLoadKpa)) {
            return true;
        }
        if (node.getProperty(DONE_WITHIN_KEY, null) != null && !oldBandNeverChosen(node)
                && !(stored(node, DONE_WITHIN_KEY) == loaded.doneWithinPercent)) {
            return true;
        }
        if (lugOnDamaged(node) || node.getProperty(LUG_RPM_KEY, null) != null
                && !(stored(node, LUG_RPM_KEY) == loaded.lugRpm) || node.getProperty(LUG_KPA_KEY, null) != null
                && !(stored(node, LUG_KPA_KEY) == loaded.lugKpa)) {
            return true;
        }
        // The start for a load that is not MAP needs its unit; either one alone is damaged too.
        boolean other = node.getProperty(HIGH_LOAD_OTHER_KEY, null) != null;
        boolean unit = node.getProperty(HIGH_LOAD_OTHER_UNIT_KEY, null) != null;
        return (other || unit) && !(stored(node, HIGH_LOAD_OTHER_KEY) == loaded.highLoadOther && unit);
    }

    private static double stored(Node node, String key) {
        String text = node.getProperty(key, null);
        if (text == null) {
            return Double.NaN;
        }
        try {
            double value = Double.parseDouble(text);
            return Double.isFinite(value) ? value : Double.NaN;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    void save(Node node) {
        for (Setting setting : Setting.values()) {
            node.setProperty(setting.key, Double.toString(percent(setting)));
        }
        node.setProperty(LIMITS_MARKER_KEY, "true");
        node.setProperty(HIGH_LOAD_KPA_KEY, Double.toString(highLoadKpa));
        node.setProperty(DONE_WITHIN_KEY, Double.toString(doneWithinPercent));
        node.setProperty(DONE_WITHIN_MARKER_KEY, "true");
        node.setProperty(LUG_ON_KEY, Boolean.toString(lugOn));
        node.setProperty(LUG_RPM_KEY, Double.toString(lugRpm));
        node.setProperty(LUG_KPA_KEY, Double.toString(lugKpa));
        if (Double.isNaN(highLoadOther)) {
            node.getConfig().remove(HIGH_LOAD_OTHER_KEY);
            node.getConfig().remove(HIGH_LOAD_OTHER_UNIT_KEY);
        } else {
            node.setProperty(HIGH_LOAD_OTHER_KEY, Double.toString(highLoadOther));
            node.setProperty(HIGH_LOAD_OTHER_UNIT_KEY, highLoadOtherUnit);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof VeLimits)) {
            return false;
        }
        VeLimits other = (VeLimits) o;
        return java.util.Arrays.equals(percent, other.percent) && Double.compare(highLoadKpa, other.highLoadKpa) == 0
            && Double.compare(highLoadOther, other.highLoadOther) == 0
            && java.util.Objects.equals(highLoadOtherUnit, other.highLoadOtherUnit)
            && Double.compare(doneWithinPercent, other.doneWithinPercent) == 0 && lugOn == other.lugOn
            && Double.compare(lugRpm, other.lugRpm) == 0 && Double.compare(lugKpa, other.lugKpa) == 0;
    }

    @Override
    public int hashCode() {
        return java.util.Arrays.hashCode(percent) * 31 + Double.hashCode(highLoadKpa);
    }

    @Override
    public String toString() {
        return stepText() + ", " + sessionText() + ", high load from " + number(highLoadKpa) + " kPa, " + bandText();
    }
}
