package com.opensr5.ini;

import com.opensr5.ini.field.IniField;
import com.rusefi.config.Field;
import org.jetbrains.annotations.Nullable;

import java.nio.ByteOrder;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public interface IniFileModel {
    String getSignature();

    int getBlockingFactor();

    /**
     * Whether the INI {@code [Constants]} {@code endianness} declaration is {@code little}
     * (as emitted from {@code TS_INI_ENDIANNESS} in {@code rusefi_config.txt}). rusEFI
     * configuration/output images are always little-endian, so this is {@code true} when the
     * ini omits the line.
     */
    boolean isLittleEndian();

    /** {@link #isLittleEndian()} as a {@link ByteOrder}, for wrapping config/output buffers. */
    default ByteOrder getByteOrder() {
        return isLittleEndian() ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN;
    }

    Map<String, List<String>> getDefines();

    // [Constants]
    // todo: rename to 'getPrimaryPageIniFields()'?
    Map<String, IniField> getAllIniFields();

    Map<String, IniField> getSecondaryIniFields();

    /** Finds a declared field or a zero-based element reference such as {@code voltages[0]} in a 1D array. */
    Optional<IniField> findIniField(String key);

    IniField getIniField(Field field);

    @Deprecated // always use 'Field' generated parameter with code-generated name?
    IniField getIniField(String key);

    // [OutputChannels]
    IniField getOutputChannel(String key) throws IniMemberNotFound;

    Map<String, IniField> getAllOutputChannels();

    /** Display labels in INI [Datalog] declaration order. */
    List<DatalogEntry> getDatalogEntries();

    /**
     * Get an expression-based output channel by name.
     * These are calculated channels like: coolantTemperature = { useMetricOnInterface ? coolant : (coolant * 1.8 + 32) }
     *
     * @param key the channel name
     * @return the expression string, or null if not found
     */
    String getExpressionOutputChannel(String key);

    /**
     * Get all expression-based output channels.
     * @return map of channel names to their expressions
     */
    Map<String, String> getExpressionOutputChannels();

    Map<String, String> getProtocolMeta();

    IniFileMetaInfo getMetaInfo();

    String getIniFilePath();

    Map<String, String> getTooltips();

    Map<String, DialogModel.Field> getFieldsInUiOrder();


    Map<String, DialogModel> getDialogs();

    String getDialogKeyByTitle(String dialogTitle);

    IniField findByOffset(int i);

    Map<String, GaugeCategoryModel> getGaugeCategories();

    Map<String, GaugeModel> getGauges();

    GaugeModel getGauge(String name);

    /**
     * Find a gauge by its output channel name.
     * @param channelName the output channel name (e.g., "TPSValue")
     * @return the gauge model, or null if not found
     */
    @Nullable
    GaugeModel findGaugeByChannel(String channelName);

    Map<String, String> getTopicHelp();

    Map<String, ContextHelpModel> getContextHelp();

    ContextHelpModel getContextHelp(String referenceName);

    Map<String, TableModel> getTables();

    Map<String, CurveModel> getCurves();

    /** Names declared in [PcVariables], including PC-only arrays and enum variables. */
    default Set<String> getPcVariableNames() {
        return Collections.emptySet();
    }

    /** ASCII string variables declared in [PcVariables], keyed by name with their maximum lengths. */
    default Map<String, Integer> getPcStringVariables() {
        return Collections.emptyMap();
    }

    @Nullable
    TableModel getTable(String name);

    FrontPageModel getFrontPage();

    List<MenuModel> getMenus();

    Map<String, String> getControllerCommands();

    List<VeAnalyzeMap> getVeAnalyzeMaps();

    List<String> getLambdaTargetTables();

    List<VeAnalyzeFilter> getVeAnalyzeFilters();

    /** {@code option = ...} values of the [VeAnalyze] section. */
    default List<String> getVeAnalyzeOptions() {
        return Collections.emptyList();
    }

    /** Content of the [WueAnalyze] section; empty when the ini has no such section. */
    default WueAnalyzeModel getWueAnalyze() {
        return WueAnalyzeModel.EMPTY;
    }

    List<EventTriggerModel> getEventTriggers();

    /**
     * The settings that only take effect after the ECU restarts: {@code requiresPowerCycle = name} in
     * [ConstantsExtensions]. Names compare case-insensitively.
     */
    default Set<String> getRequiresPowerCycle() {
        return Collections.emptySet();
    }

    /** PC scalar expressions maintained by [ConstantsExtensions], keyed by PC variable name. */
    default Map<String, String> getMaintainedPcVariableExpressions() {
        return Collections.emptyMap();
    }

    /**
     * [tag:maintained_ecu_constant] [ConstantsExtensions] {@code maintainConstantValue} of ECU
     * settings, keyed by setting name. The tuning software keeps each setting equal to its
     * expression: this is how a calibration command returns its result through the
     * {@code calibrationMode}/{@code calibrationValue} output channels.
     */
    default Map<String, String> getMaintainedConstantExpressions() {
        return Collections.emptyMap();
    }

    /** PC scalar defaults from [ConstantsExtensions], keyed by PC variable name. */
    default Map<String, Double> getPcVariableDefaults() {
        return Collections.emptyMap();
    }

    /** Names of scalar fields declared in [PcVariables]. */
    default Set<String> getPcScalarVariables() {
        return Collections.emptySet();
    }
}
