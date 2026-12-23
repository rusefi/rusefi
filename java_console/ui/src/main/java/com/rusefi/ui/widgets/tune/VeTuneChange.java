package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.EnumIniField;
import com.opensr5.ini.field.IniField;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * What a change of the working tune means for the collected data. Each point measured what a VE cell needs; settings
 * in {@link #KEEP} change how the engine runs or what it shows, not that, so the data stays. Points that a changed
 * setting gates out (Lua's fuel, cuts) are not learned whatever the settings say. A change of the VE tables themselves
 * keeps the data of the cells it does not touch (the caller clears the rest). Bytes no INI field describes are not used
 * by the firmware. The target table keeps the data while the ECU reports its own final target, which each point was
 * judged against. Any other setting, including the VE axes, fuel and trim settings, clears everything. Of those, the
 * settings that change what the VE cells themselves mean (their axes, the size of the tune, the fuel algorithm, the
 * VE load axis and the separate idle VE table) are named apart as structural: a live session cannot go on over them.
 */
final class VeTuneChange {
    /**
     * Group name, then the setting name prefixes of the group. Pins of injectors and coils are not in it, nor are
     * general purpose and Lua output pins: those drive valves that change the airflow. Neither are the soft rev
     * limiter (it adds fuel), launch control (a fuel adder) and CAN (a CAN wideband). Nor is the target table: it keeps
     * the data only while the ECU reports its final target ({@link #TARGET_TABLE}), as the fallback without that channel
     * reads the table.
     */
    static final String[][] KEEP = {
        {"ignition timing", "ignitionTable", "ignition2Table", "ignitionRpmBins", "ignitionLoadBins", "ignitionIatCorr",
            "ignitionCltCorr", "ignBlends", "ignTrim", "timing_offset_cylinder", "useSecondTimingTable",
            "maximumIgnitionTiming", "minimumIgnitionTiming"},
        {"spark dwell", "sparkDwell", "dwellVoltageCorr"},
        {"idle control", "idleRpmPid", "idlerpmpid_", "idleTimingPid", "useIdleTimingPidControl", "idleTimingSoftEntry",
            // Of the coolant idle settings only the idle position table: the target RPM moves where the ECU idles.
            "idleStepper", "idle_", "idleMode", "idlePid", "idlePosition", "idleAdvance", "cltIdleCorr"},
        {"electronic throttle", "etb"},
        {"fans", "fan1", "fan2", "fanPin", "fanOnTemperature", "fanOffTemperature"},
        {"Lua", "luaScript", "luaDigitalInputPin", "scriptCurve", "scriptTable", "scriptSetting"},
        {"outputs", "tachOutputPin", "tachPulse", "malfunctionIndicatorPin", "acRelayPin"},
        // The hard limit cuts, which are not learned; torque reduction acts only while shifting.
        {"rev limit", "rpmHardLimit"},
        {"torque reduction", "torqueReduction"},
        // Retard is ignition; the knock fuel trim is not learned while it adds fuel.
        {"knock", "knockRetard", "knockGain", "knockBaseNoise", "knockNoise", "knockFrequency", "knockSpectrum",
            "knockDetection", "knockSamplingDuration", "knockSuppressMinTps", "knockBankCyl"},
        {"names", "vehicleName", "engineMake", "engineCode", "gpPwmNote"},
        // The heater is forced on only before the engine runs (engine.cpp heaterControlEnabled); the factor smooths
        // only the smoothed lambda channels (ego.cpp, AemXSeriesLambda.cpp), and live tuning reads the raw lambda.
        {"O2 sensor heating and smoothing", "forceO2Heating", "afrExpAverageAlpha"},
    };

    /** The group the target table keeps the data in, while the ECU reports its own target. */
    static final String TARGET_TABLE = "target table";
    /**
     * Settings that change what the VE cells mean, besides the VE tables' own axes: the fuel algorithm, the VE load
     * axis, and which VE table the ECU fuels from at idle.
     */
    static final List<String> STRUCTURAL = Arrays.asList("fuelAlgorithm", "veOverrideMode", "useSeparateVeForIdle",
        "idleVeOverrideMode");

    /**
     * Display units: they change no fuel, but the channels and units the data was read in, so the data is cleared
     * with a reason of its own. Another setting that clears the data is named first.
     */
    static final List<String> DISPLAY_UNITS = Arrays.asList("useLambdaOnInterface", "useMetricOnInterface");

    /** A VE table changed. */
    final boolean veChanged;
    /**
     * The first setting whose change clears the data, in the words of Tuning's dialogs ({@link #A_SETTING} when no
     * dialog names it); null when the data stays.
     */
    @Nullable
    final String clearedBy;
    /** That setting's INI name, for experts; null when the data stays or no single setting changed. */
    @Nullable
    final String clearedField;
    static final String A_SETTING = "a setting";
    /** The groups of {@link #KEEP} with a changed setting. */
    final List<String> keptGroups;
    /**
     * The first changed setting that changes what the VE cells mean, in the words of {@link #clearedBy}; null when
     * none did. Such a change always clears the data too.
     */
    @Nullable
    final String structuralBy;
    /** That setting's INI name; null when none changed or the tune's size did. */
    @Nullable
    final String structuralField;

    private VeTuneChange(boolean veChanged, @Nullable String clearedBy, @Nullable String clearedField,
                         List<String> keptGroups, @Nullable String structuralBy, @Nullable String structuralField) {
        this.veChanged = veChanged;
        this.clearedBy = clearedBy;
        this.clearedField = clearedField;
        this.keptGroups = Collections.unmodifiableList(keptGroups);
        this.structuralBy = structuralBy;
        this.structuralField = structuralField;
    }

    /** The data is cleared only because the display units changed. */
    boolean displayUnitsOnly() {
        return clearedField != null && DISPLAY_UNITS.contains(clearedField);
    }

    /** The tune differs at all. */
    boolean any() {
        return veChanged || clearedBy != null || !keptGroups.isEmpty();
    }

    /**
     * @param veTables the names of the VE table fields whose cells the caller follows
     */
    static VeTuneChange of(IniFileModel ini, Collection<String> veTables, ConfigurationImage before,
                           ConfigurationImage after) {
        return of(ini, veTables, Collections.emptyList(), Collections.emptyList(), before, after);
    }

    /**
     * @param veTables     the names of the VE table fields whose cells the caller follows
     * @param targetTables the names of their target tables
     * @param veAxes       the names of the VE tables' axis fields
     */
    static VeTuneChange of(IniFileModel ini, Collection<String> veTables, Collection<String> targetTables,
                           Collection<String> veAxes, ConfigurationImage before, ConfigurationImage after) {
        if (before.getSize() != after.getSize()) {
            String size = "the size of the tune";
            return new VeTuneChange(false, size, null, new ArrayList<>(), size, null);
        }
        boolean reportsTarget = VeMapChannels.declared(ini, VeMapChannels.TARGET_LAMBDA) != null;
        List<IniField> fields = new ArrayList<>(ini.getAllIniFields().values());
        fields.sort(Comparator.comparingInt(IniField::getOffset).thenComparing(IniField::getName));
        boolean ve = false;
        IniField display = null;
        IniField cleared = null;
        IniField structural = null;
        Set<String> kept = new LinkedHashSet<>();
        for (IniField field : fields) {
            if (field.getPageIndex() != 0 || field.getOffset() < 0
                    || field.getOffset() + field.getSize() > before.getSize() || same(field, before, after)) {
                continue;
            }
            if (veTables.contains(field.getName())) {
                ve = true;
                continue;
            }
            if (DISPLAY_UNITS.contains(field.getName())) {
                display = display == null ? field : display;
                continue;
            }
            if (veAxes.contains(field.getName()) || STRUCTURAL.contains(field.getName())) {
                structural = structural == null ? field : structural;
            }
            String group = reportsTarget && targetTables.contains(field.getName()) ? TARGET_TABLE
                : group(field.getName());
            if (group == null) {
                cleared = cleared == null ? field : cleared;
                continue;
            }
            if (cleared == null) {
                kept.add(group);
            }
        }
        String structuralBy = structural == null ? null : label(ini, structural.getName());
        String structuralField = structural == null ? null : structural.getName();
        if (cleared != null) {
            return new VeTuneChange(ve, label(ini, cleared.getName()), cleared.getName(), new ArrayList<>(kept),
                structuralBy, structuralField);
        }
        if (display != null) {
            return new VeTuneChange(ve, label(ini, display.getName()), display.getName(), new ArrayList<>(kept),
                structuralBy, structuralField);
        }
        return new VeTuneChange(ve, null, null, new ArrayList<>(kept), structuralBy, structuralField);
    }

    /** The group of {@link #KEEP} a setting belongs to, or null when its change clears the data. */
    @Nullable
    static String group(String name) {
        for (String[] group : KEEP) {
            for (int i = 1; i < group.length; i++) {
                if (name.startsWith(group[i])) {
                    return group[0];
                }
            }
        }
        return null;
    }

    private static boolean same(IniField field, ConfigurationImage before, ConfigurationImage after) {
        if (field instanceof EnumIniField) {
            EnumIniField bits = (EnumIniField) field;
            return bits(bits, before) == bits(bits, after);
        }
        return Arrays.equals(before.getRange(field.getOffset(), field.getSize()),
            after.getRange(field.getOffset(), field.getSize()));
    }

    private static int bits(EnumIniField field, ConfigurationImage image) {
        int raw = (int) field.getType().readRawValue(image.getByteBuffer(field));
        return ConfigurationImage.getBitRange(raw, field.getBitPosition(), field.getBitSize0() + 1);
    }

    /** "Temperature/Pressure display" as a dialog names the setting, else {@link #A_SETTING}. */
    static String label(IniFileModel ini, String name) {
        com.opensr5.ini.DialogModel.Field field = ini.getFieldsInUiOrder().get(name);
        String ui = field == null ? null : field.getUiName();
        return ui == null || ui.trim().isEmpty() || ui.equals(name) ? A_SETTING : "\"" + ui.trim() + "\"";
    }
}
