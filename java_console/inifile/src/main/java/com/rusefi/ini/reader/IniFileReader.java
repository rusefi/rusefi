package com.rusefi.ini.reader;

import com.devexperts.logging.Logging;
import com.opensr5.ini.*;
import com.opensr5.ini.field.*;
import com.rusefi.config.FieldType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * Andrey Belomutskiy, (c) 2013-2020
 * 12/23/2015.
 */
public class IniFileReader {
    public IniFileModel getIniFileModel() {
        // Finish any pending dialog/indicatorPanel and context help before building the model
        finishDialog();
        finishContextHelp();

        return new ImmutableIniFileModel(metaInfo.getSignature(),
                getBlockingFactor(),
                defines,
                allIniFields,
                secondaryIniFields,
                allOutputChannels,
                datalogEntries,
                expressionOutputChannels,
                protocolMeta,
                getMetaInfo(),
                getIniFilePath(),
                tooltips,
                fieldsInUiOrder,
                dialogs,
                gaugeCategories,
                allGauges,
                topicHelpMap,
                contextHelp,
                allTables,
                allCurves,
                menus,
                frontPage,
                controllerCommands,
                veAnalyzeMaps,
                lambdaTargetTables,
                veAnalyzeFilters,
                veAnalyzeOptions,
                new WueAnalyzeModel(wueAnalyzeMaps, wueLambdaTargetTables, wueAnalyzeFilters, wueAnalyzeOptions, wuePercentOffset),
                eventTriggers,
                requiresPowerCycle,
                maintainedPcVariableExpressions,
                maintainedConstantExpressions,
                pcVariableDefaults,
                pcScalarVariables,
                pcVariableNames,
                pcStringVariables);
    }
    private static final Logging log = Logging.getLogging(IniFileReader.class);
    public static final String RUSEFI_INI_PREFIX = "rusefi";
    public static final String INI_FILE_SUFFIX = ".ini";
    public static final String INI_FILE_PATH = System.getProperty("ini_file_path", "..");
    private static final String SECTION_PAGE = "page";
    private static final String FIELD_TYPE_SCALAR = "scalar";
    public static final String FIELD_TYPE_STRING = "string";
    private static final String FIELD_TYPE_ARRAY = "array";
    private static final String FIELD_TYPE_BITS = "bits";

    private final Map<String, List<String>> defines = new TreeMap<>();
    /** [ConstantsExtensions] {@code requiresPowerCycle = name}: settings applied only after a restart. */
    private final List<String> requiresPowerCycle = new ArrayList<>();
    private final Map<String, String> maintainedPcVariableExpressions = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    /** [tag:maintained_ecu_constant] */
    private final Map<String, String> maintainedConstantExpressions = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String, Double> pcVariableDefaults = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Set<String> pcScalarVariables = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private final Set<String> pcVariableNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String, Integer> pcStringVariables = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    private String dialogId;
    private String dialogUiName;
    private String dialogTopicHelp;
    private String dialogLayoutHint;
    private final Map<String, DialogModel> dialogs = new TreeMap<>();
    // this is only used while reading model - TODO extract reader
    private final List<DialogModel.Field> fieldsOfCurrentDialog = new ArrayList<>();
    private final List<DialogModel.Command> commandsOfCurrentDialog = new ArrayList<>();
    private final List<PanelModel> panelsOfCurrentDialog = new ArrayList<>();
    private final List<IndicatorModel> indicatorsOfCurrentDialog = new ArrayList<>();
    private final List<ReadoutModel> readoutsOfCurrentDialog = new ArrayList<>();
    private int currentReadoutColumns = 1;
    private final List<String> gaugeNamesOfCurrentDialog = new ArrayList<>();
    private final List<DialogModel.DialogEntry> orderedEntriesOfCurrentDialog = new ArrayList<>();
    private final List<DialogModel.SettingSelector> settingSelectorsOfCurrentDialog = new ArrayList<>();
    private DialogModel.SettingSelector currentSettingSelector;
    private final Map<String, IniField> allIniFields = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String, IniField> secondaryIniFields = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String, IniField> allOutputChannels = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final List<DatalogEntry> datalogEntries = new ArrayList<>();
    // Expression-based output channels like: coolantTemperature = { useMetricOnInterface ? coolant : (coolant * 1.8 + 32) }
    private final Map<String, String> expressionOutputChannels = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    public final Map<String, DialogModel.Field> fieldsInUiOrder = new LinkedHashMap<>();

    private final Map</*field name*/String, String> tooltips = new TreeMap<>();
    private final Map<String, String> protocolMeta = new TreeMap<>();
    private boolean isConstantsSection;
    private boolean isOutputChannelsSection;
    private boolean isDatalogSection;
    private boolean isPcVariablesSection;
    private boolean isConstantsExtensionsSection;
    private final IniFileMetaInfo metaInfo;
    private final String iniFilePath;

    private boolean isGaugeConfigurationsSection = false;
    private String currentGaugeCategory = null;
    private final Map<String, GaugeCategoryModel> gaugeCategories = new LinkedHashMap<>();
    private final List<GaugeModel> currentCategoryGauges = new ArrayList<>();
    private final Map<String, GaugeModel> allGauges = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String, String> topicHelpMap = new TreeMap<>();

    private final Map<String, ContextHelpModel> contextHelp = new LinkedHashMap<>();
    private String currentHelpReferenceName;
    private String currentHelpTitle;
    private final List<String> currentHelpTextLines = new ArrayList<>();
    private String currentHelpWebHelp;

    private boolean isTableEditorSection = false;
    private boolean isMenuSection = false;
    private boolean isControllerCommandsSection = false;
    private final List<MenuModel> menus = new ArrayList<>();
    private MenuModel currentMenu;
    private GroupMenuModel currentGroup;
    private final Map<String, TableModel> allTables = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final TableBuilder tableBuilder = new TableBuilder();

    private boolean isCurveEditorSection = false;
    private boolean isFrontPageSection = false;
    private final FrontPageModel frontPage = new FrontPageModel();
    private final Map<String, CurveModel> allCurves = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final CurveBuilder curveBuilder = new CurveBuilder();

    private final Map<String, String> controllerCommands = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    private boolean isVeAnalyzeSection = false;
    private final List<VeAnalyzeMap> veAnalyzeMaps = new ArrayList<>();
    private final List<String> lambdaTargetTables = new ArrayList<>();
    private final List<VeAnalyzeFilter> veAnalyzeFilters = new ArrayList<>();
    private final List<String> veAnalyzeOptions = new ArrayList<>();

    private boolean isWueAnalyzeSection = false;
    private final List<WueAnalyzeMap> wueAnalyzeMaps = new ArrayList<>();
    private final List<String> wueLambdaTargetTables = new ArrayList<>();
    private final List<VeAnalyzeFilter> wueAnalyzeFilters = new ArrayList<>();
    private final List<String> wueAnalyzeOptions = new ArrayList<>();
    private double wuePercentOffset;

    private boolean isEventTriggersSection = false;
    private final List<EventTriggerModel> eventTriggers = new ArrayList<>();

    private boolean isInSettingContextHelp = false;
    private boolean isInsidePageDefinition;
    private int blockingFactor;

    private int currentPageIndex;

    IniFileReader(@Nullable final IniFileMetaInfo metaInfo, final String iniFilePath) {
        this.metaInfo = metaInfo;
        this.iniFilePath = iniFilePath;
    }

    public int getBlockingFactor() {
        return blockingFactor;
    }


    public IniFileMetaInfo getMetaInfo() {
        // pageSize lives inside!
        return Objects.requireNonNull(metaInfo, "metaInfo");
    }

    public String getIniFilePath() {
        return Objects.requireNonNull(iniFilePath, "iniFilePath");
    }

    void finishDialog() {
        if (fieldsOfCurrentDialog.isEmpty() && commandsOfCurrentDialog.isEmpty()
                && panelsOfCurrentDialog.isEmpty() && indicatorsOfCurrentDialog.isEmpty()
                && readoutsOfCurrentDialog.isEmpty() && gaugeNamesOfCurrentDialog.isEmpty()
                && settingSelectorsOfCurrentDialog.isEmpty() && orderedEntriesOfCurrentDialog.isEmpty()) {
            return;
        }
        if (dialogUiName == null) {
            // a dialog declared without a title is a layout container: its key is an internal id, not a title
            dialogUiName = "";
        }
        // Store dialogs by their key (dialogId), not by UI name, for easier panel resolution
        dialogs.put(dialogId, new DialogModel(dialogId, dialogUiName, fieldsOfCurrentDialog, commandsOfCurrentDialog, panelsOfCurrentDialog, indicatorsOfCurrentDialog, readoutsOfCurrentDialog, currentReadoutColumns, gaugeNamesOfCurrentDialog, dialogTopicHelp, dialogLayoutHint, orderedEntriesOfCurrentDialog, settingSelectorsOfCurrentDialog));
        dialogId = null;
        dialogTopicHelp = null;
        dialogLayoutHint = null;
        fieldsOfCurrentDialog.clear();
        commandsOfCurrentDialog.clear();
        panelsOfCurrentDialog.clear();
        indicatorsOfCurrentDialog.clear();
        readoutsOfCurrentDialog.clear();
        currentReadoutColumns = 1;
        gaugeNamesOfCurrentDialog.clear();
        orderedEntriesOfCurrentDialog.clear();
        settingSelectorsOfCurrentDialog.clear();
        currentSettingSelector = null;
    }

    void handleLine(RawIniFile.Line line) throws IniParsingException {

        String rawText = line.getRawText();
        try {
            LinkedList<String> list = new LinkedList<>(Arrays.asList(line.getTokens()));
            if (!list.isEmpty() && list.get(0).equals("#define")) {
                defines.put(list.get(1), list.subList(2, list.size()));
                return;
            }

            if (!list.isEmpty() && list.get(0).equals(SECTION_PAGE)) {
                if (list.size() >= 2) {
                    currentPageIndex = Integer.parseInt(list.get(1));
                }
                isInsidePageDefinition = true;
                return;
            }

            // todo: use TSProjectConsumer constant
            if (isInSettingContextHelp) {
                // todo: use TSProjectConsumer constant
                if (rawText.contains("SettingContextHelpEnd")) {
                    finishContextHelp();
                    isInSettingContextHelp = false;
                }
                handleSettingContextHelpLine(list);
                return;
            }

            if (RawIniFile.Line.isCommentLine(rawText))
                return;

            if (RawIniFile.Line.isPreprocessorDirective(rawText))
                return;

            trim(list);

            if (list.isEmpty())
                return;

            String first = list.getFirst();

            if (first.equalsIgnoreCase("blockingFactor")) {
                blockingFactor = Integer.parseInt(list.get(1));
            }


            if (first.startsWith("[") && first.endsWith("]")) {
                log.info("Section " + first);

                boolean wasGaugeSection = isGaugeConfigurationsSection;
                boolean wasTableSection = isTableEditorSection;

                if (first.contains("[SettingContextHelp]")) {
                    isInsidePageDefinition = false;
                    isInSettingContextHelp = true;
                }
                isConstantsSection = first.equals("[Constants]");
                isOutputChannelsSection = first.equals("[OutputChannels]");
                isDatalogSection = first.equalsIgnoreCase("[Datalog]");
                isPcVariablesSection = first.equalsIgnoreCase("[PcVariables]");
                isConstantsExtensionsSection = first.equalsIgnoreCase("[ConstantsExtensions]");
                isGaugeConfigurationsSection = first.equalsIgnoreCase("[GaugeConfigurations]");
                isTableEditorSection = first.equalsIgnoreCase("[TableEditor]");
                isCurveEditorSection = first.equalsIgnoreCase("[CurveEditor]");
                isMenuSection = first.equalsIgnoreCase("[Menu]");
                isControllerCommandsSection = first.equalsIgnoreCase("[ControllerCommands]");
                isFrontPageSection = first.equalsIgnoreCase("[FrontPage]");
                isVeAnalyzeSection = first.equalsIgnoreCase("[VeAnalyze]");
                isWueAnalyzeSection = first.equalsIgnoreCase("[WueAnalyze]");
                isEventTriggersSection = first.equalsIgnoreCase("[EventTriggers]");

                if (wasGaugeSection && !isGaugeConfigurationsSection) {
                    finishGaugeCategory();
                }
                if (wasTableSection && !isTableEditorSection) {
                    finishTable();
                }
                if (first.startsWith("[") && !isCurveEditorSection) {
                    finishCurve();
                }
            }

            if (isConstantsSection) {
                if (isInsidePageDefinition) {
                    if (list.size() > 1)
                        handleConstantFieldDefinition(list, line);
                    return;
                } else {
                    if (list.size() > 1) {
                        protocolMeta.put(list.get(0), list.get(1));
                    }
                }
            } else if (isOutputChannelsSection) {
                handleOutputChannelDefinition(list);
                return;
            } else if (isDatalogSection) {
                if (first.equalsIgnoreCase("entry") && list.size() >= 3) {
                    datalogEntries.add(new DatalogEntry(list.get(1), list.get(2)));
                }
                return;
            } else if (isPcVariablesSection) {
                handlePcVariableDefinition(list, line);
                return;
            } else if (isConstantsExtensionsSection) {
                handleConstantExtension(list);
                return;
            } else if (isGaugeConfigurationsSection) {
                handleGaugeConfiguration(list);
                return;
            } else if (isTableEditorSection) {
                tableBuilder.handleLine(list, this::addField, this::finishTable);
                return;
            } else if (isCurveEditorSection) {
                curveBuilder.handleLine(list, this::addField, this::finishCurve);
                return;
            } else if (isMenuSection) {
                handleMenu(list);
                return;
            } else if (isFrontPageSection) {
                handleFrontPage(list);
                return;
            } else if (isVeAnalyzeSection) {
                handleVeAnalyze(list, rawText);
                return;
            } else if (isWueAnalyzeSection) {
                handleWueAnalyze(list, rawText);
                return;
            } else if (isEventTriggersSection) {
                handleEventTrigger(list);
                return;
            } else if (isControllerCommandsSection) {
                if (list.size() >= 2) {
                    controllerCommands.put(list.get(0), list.get(1));
                }
                return;
            }


            switch (first) {
                case "defaultValue":
                    handleDefaultValue(list);
                    break;
                case "requiresPowerCycle":
                    if (list.size() >= 2) {
                        requiresPowerCycle.add(list.get(1));
                    }
                    break;
                case "field":
                    handleField(list, false);
                    break;
                case "runtimeValue":
                    handleField(list, true);
                    break;
                case "commandButton":
                    handleCommand(list);
                    break;
                case "slider":
                    handleSlider(list);
                    break;
                case "dialog":
                    handleDialog(list);
                    break;
                case "indicatorPanel":
                    handleIndicatorPanel(list);
                    break;
                case "indicator":
                    handleDialogIndicator(list);
                    break;
                case "readoutPanel":
                    handleReadoutPanel(list);
                    break;
                case "readout":
                    handleReadout(list);
                    break;
                case "gauge":
                    handleDialogGauge(list);
                    break;
                case "panel":
                    handlePanel(list);
                    break;
                case "settingSelector":
                    handleSettingSelector(list);
                    break;
                case "settingOption":
                    handleSettingOption(list);
                    break;
                case "topicHelp":
                    handleTopicHelp(list);
                    break;
                case "help":
                    // Handle help entries anywhere (they can appear after dialogs)
                    handleHelpEntry(list);
                    break;
                case "text":
                    // Handle text lines for help entries
                    handleHelpText(list);
                    break;
                case "webHelp":
                    // Handle webHelp for help entries
                    handleHelpWebHelp(list);
                    break;
                case "xBins":
                case "yBins":
                    // Handle xBins/yBins for CurveEditor and other non-TableEditor sections
                    // In TableEditor section, these are handled by TableBuilder
                    handleBins(list);
                    break;
            }
        } catch (RuntimeException e) {
            throw new IniParsingException("Failed to handle [" + rawText + "]: " + e, e);
        }
    }

    private void handleOutputChannelDefinition(LinkedList<String> list) {
        if (list.size() < 2)
            return;
        String name = list.get(0);
        String channelType = list.get(1);

        // Check if it's an expression channel (starts with { or the second element looks like an expression)
        if (channelType.startsWith("{") || ExpressionEvaluator.looksLikeExpression(channelType)) {
            // Expression-based output channel like: coolantTemperature = { useMetricOnInterface ? coolant : ... }
            // Reconstruct the full expression from the parsed list
            StringBuilder expr = new StringBuilder();
            for (int i = 1; i < list.size(); i++) {
                if (i > 1) expr.append(", ");
                expr.append(list.get(i));
            }
            expressionOutputChannels.put(name, expr.toString().trim());
            return;
        }

        switch (channelType) {
            case FIELD_TYPE_SCALAR: {
                FieldType scalarType = FieldType.parseTs(list.get(2));
                String unit = list.size() > 4 ? list.get(4) : "";
                int offset = Integer.parseInt(list.get(3));
                // Output channel format: name = scalar, type, offset, units, scale, translate
                double multiplier = list.size() > 5 ? IniField.parseDouble(list.get(5)) : 1.0;
                double translate = list.size() > 6 ? IniField.parseDouble(list.get(6)) : 0.0;
                allOutputChannels.put(name, new ScalarIniField(name, offset, unit, scalarType, multiplier, "0", translate));
                break;
            }
            case FIELD_TYPE_BITS: {
                // Output channel bits format: name = bits, type, offset, [bitLow:bitHigh], "label"
                FieldType type = FieldType.parseTs(list.get(2));
                int offset = Integer.parseInt(list.get(3));
                String bitRange = list.get(4);
                EnumIniReaderHelper.ParseBitRange parseBitRange = new EnumIniReaderHelper.ParseBitRange().invoke(bitRange);
                allOutputChannels.put(name, new EnumIniField(name, offset, type, new EnumIniField.EnumKeyValueMap(Collections.emptyMap()), parseBitRange.getBitPosition(), parseBitRange.getBitSize0()));
                break;
            }
        }
    }

    private void addField(String key) {
        DialogModel.Field field = new DialogModel.Field(key, key);
        fieldsInUiOrder.put(key, field);
    }

    private void handleBins(LinkedList<String> list) {
        // Handle xBins/yBins for CurveEditor and other sections (not TableEditor)
        // Just register the constant name in fieldsInUiOrder
        if (list.size() >= 2) {
            list.removeFirst(); // remove "xBins" or "yBins"
            String binsConstant = list.removeFirst();
            addField(binsConstant);
        }
    }

    /**
     * Parse [PcVariables] section fields. These are TunerStudio-local variables (no ECU offset).
     */
    private void handlePcVariableDefinition(LinkedList<String> list, RawIniFile.Line line) {
        if (list.size() < 4)
            return;
        if (FIELD_TYPE_ARRAY.equals(list.get(1))) {
            handlePcVariableArray(list);
            return;
        }
        if (FIELD_TYPE_STRING.equals(list.get(1))) {
            if (list.size() >= 5 && "ASCII".equalsIgnoreCase(list.get(2))) {
                try {
                    int length = Integer.parseInt(list.get(4));
                    if (length > 0) {
                        pcStringVariables.put(list.getFirst(), length);
                    }
                } catch (NumberFormatException e) {
                    log.warn("Skipping PC string with invalid length: " + list.getFirst());
                }
            }
            return;
        }
        if (FIELD_TYPE_SCALAR.equals(list.get(1))) {
            if (isNumeric(list.get(3))) {
                // The legacy offset-bearing form is not a [PcVariables] scalar declaration.
                return;
            }
            // PC scalars can be used in expressions but have no address in an ECU configuration image.
            pcScalarVariables.add(list.getFirst());
            return;
        }
        if (!FIELD_TYPE_BITS.equals(list.get(1)))
            return;

        // PcVariables bits format: name = bits, U08, [0:7], "opt1", "opt2", ...
        String name = list.get(0);
        FieldType type = FieldType.parseTs(list.get(2));
        String bitRange = list.get(3);
        EnumIniReaderHelper.ParseBitRange parseBitRange = new EnumIniReaderHelper.ParseBitRange().invoke(bitRange);

        // Parse enum values from tokens starting at index 4 (after name, bits, type, bitrange)
        String[] tokens = IniFileReaderUtil.splitTokens(line.getRawText());
        Map<Integer, String> keyValues = new TreeMap<>();
        int enumStartIndex = 4; // PcVariables has no offset, so enums start one position earlier than Constants
        for (int i = 0; i < tokens.length - enumStartIndex; i++) {
            keyValues.put(i, tokens[i + enumStartIndex]);
        }

        EnumIniField field = new EnumIniField(name, 0, type, new EnumIniField.EnumKeyValueMap(keyValues),
            parseBitRange.getBitPosition(), parseBitRange.getBitSize0());

        // Store in secondary fields so they're findable via findIniField() but don't conflict with real config fields
        secondaryIniFields.put(field.getName(), field);
        pcVariableNames.add(field.getName());
    }

    /**
     * PcVariables array format: name = array, S08, [10], "unit", scale, translate, min, max, digits
     * Curves and tables use such arrays as axis bins (#10626).
     */
    private void handlePcVariableArray(LinkedList<String> list) {
        // same layout as a [Constants] array, without the offset
        LinkedList<String> withOffset = new LinkedList<>(list);
        withOffset.add(3, "0");
        // A spaced dimension such as [ 16] can span several lexer tokens.
        int dimension = 4;
        if (withOffset.get(dimension).startsWith("[")) {
            int end = dimension;
            while (end < withOffset.size() && !withOffset.get(end).endsWith("]")) {
                end++;
            }
            if (end > dimension && end < withOffset.size()) {
                List<String> tokens = withOffset.subList(dimension, end + 1);
                String joined = String.join("", tokens);
                tokens.clear();
                withOffset.add(dimension, joined);
            }
        }
        PcVariableArrayIniField field;
        try {
            field = new PcVariableArrayIniField((ArrayIniField) ArrayIniField.parse(withOffset));
        } catch (RuntimeException e) {
            log.warn("Skipping PC variable array " + list + ": " + e);
            return;
        }
        // same place as 'bits' PC variables: findable via findIniField() without mixing with config fields
        secondaryIniFields.put(field.getName(), field);
        pcVariableNames.add(field.getName());
    }

    /** Parse PC scalar defaults/expressions and preserve existing PC array defaults. */
    private void handleConstantExtension(LinkedList<String> list) {
        if ("requiresPowerCycle".equalsIgnoreCase(list.getFirst())) {
            if (list.size() >= 2) {
                requiresPowerCycle.add(list.get(1));
            }
            return;
        }
        if (list.size() < 3) {
            return;
        }
        String name = list.get(1);
        if (!pcScalarVariables.contains(name)) {
            if ("maintainConstantValue".equalsIgnoreCase(list.getFirst())) {
                if (!(secondaryIniFields.get(name) instanceof PcVariableArrayIniField)) {
                    maintainedConstantExpressions.put(name, list.get(2));
                }
                return;
            }
            handleDefaultValue(list);
            return;
        }
        if ("defaultValue".equalsIgnoreCase(list.getFirst())) {
            try {
                pcVariableDefaults.put(name, Double.parseDouble(list.get(2)));
            } catch (NumberFormatException e) {
                log.warn("Skipping PC scalar defaultValue " + list + ": " + e);
            }
        } else if ("maintainConstantValue".equalsIgnoreCase(list.getFirst())) {
            maintainedPcVariableExpressions.put(name, list.get(2));
        }
    }

    private static boolean isNumeric(String value) {
        try {
            Double.parseDouble(value);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * [ConstantsExtensions] defaultValue = name, value value value.
     */
    private void handleDefaultValue(LinkedList<String> list) {
        if (list.size() < 3) {
            return;
        }
        IniField field = secondaryIniFields.get(list.get(1));
        if (!(field instanceof PcVariableArrayIniField)) {
            return;
        }
        double[] values = new double[list.size() - 2];
        try {
            for (int i = 0; i < values.length; i++) {
                values[i] = Double.parseDouble(list.get(i + 2));
            }
        } catch (NumberFormatException e) {
            log.warn("Skipping defaultValue " + list + ": " + e);
            return;
        }
        if (!((PcVariableArrayIniField) field).setDefaultValues(values)) {
            log.warn("Skipping defaultValue with unexpected length " + list);
        }
    }

    private void handleConstantFieldDefinition(LinkedList<String> list, RawIniFile.Line line) {
        switch (list.get(1)) {
            case FIELD_TYPE_SCALAR:
                registerField(ScalarIniField.parse(list));
                break;
            case FIELD_TYPE_STRING:
                registerField(StringIniField.parse(list));
                break;
            case FIELD_TYPE_ARRAY:
                registerField(ArrayIniField.parse(list));
                break;
            case FIELD_TYPE_BITS:
                registerField(EnumIniReaderHelper.parse(list, line, defines));
                break;
            default:
                throw new IllegalStateException("Unexpected " + list);
        }
    }

    private void registerField(IniField field) {
        // The ini uses 1-based page numbering (page = 1, 2, ...).  The value sent on the wire
        // for read/write/burn is the TS page identifier from the ini's pageIdentifier list
        // (0x0000 main, 0x0100 scatter, 0x0200 LTFT, 0x0300 second tables, 0x0400 Lua), NOT the
        // page ordinal.  Looking it up by position keeps it correct even when a page is compiled
        // out and the blocks are renumbered (#9699).  Falls back to the ordinal when metaInfo or
        // the pageIdentifier line is unavailable (still correct for the main page).
        int zeroBasedPage = currentPageIndex - 1;
        field.setPageIndex(metaInfo != null ? metaInfo.getPageIdentifier(zeroBasedPage) : zeroBasedPage);
        if (currentPageIndex != 1) {
            log.info("Skipping field from secondary page: " + field);
            secondaryIniFields.put(field.getName(), field);
            return;
        }
        if (allIniFields.containsKey(field.getName()))
            return;
        allIniFields.put(field.getName(), field);
    }

    private void handleSlider(LinkedList<String> list) {
        list.removeFirst(); // "slider"

        String uiFieldName = list.isEmpty() ? "" : list.removeFirst();

        String key = list.isEmpty() ? null : list.removeFirst();

        registerUiField(new DialogModel.Field(key, uiFieldName));
        log.debug("IniFileModel: Slider label=[" + uiFieldName + "] : key=[" + key + "]");
    }

    private void handleCommand(LinkedList<String> list) {
        list.removeFirst(); // "commandButton"
        String uiName = list.removeFirst();
        String command = list.removeFirst();
        String enableExpression = null;
        for (String token : list) {
            if (PanelModel.isExpression(token)) {
                enableExpression = token;
                break;
            }
        }
        DialogModel.Command cmd = new DialogModel.Command(uiName, command, enableExpression);
        commandsOfCurrentDialog.add(cmd);
        orderedEntriesOfCurrentDialog.add(new DialogModel.DialogEntry(DialogModel.DialogEntry.Kind.COMMAND, cmd));
    }

    private void handleField(LinkedList<String> list, boolean runtimeValue) {
        list.removeFirst(); // "field" or "runtimeValue"

        String uiFieldName = list.isEmpty() ? "" : list.removeFirst();

        // A label-only field can omit the constant. Tokenization skips the empty
        // slot, so leave the first condition in place for expressionAt().
        boolean labelOnly = !runtimeValue && !list.isEmpty() && PanelModel.isExpression(list.getFirst());
        String key = list.isEmpty() || labelOnly ? null : list.removeFirst();

        if (runtimeValue && (dialogId == null || key == null || key.isEmpty())) {
            return;
        }

        if (!runtimeValue && (key == null || uiFieldName.startsWith("!"))) {
            key = uiFieldName;
        }

        // The conditions are positional: enable, then visible. A placeholder such as a bare "1"
        // holds the enable position open and means "always enabled".
        String enableExpression = expressionAt(list, 0);
        String visibleExpression = expressionAt(list, 1);

        if (runtimeValue) {
            // Runtime channels are read-only and must not enter the editable constants list.
            orderedEntriesOfCurrentDialog.add(new DialogModel.DialogEntry(
                DialogModel.DialogEntry.Kind.RUNTIME_VALUE,
                new DialogModel.Field(key, uiFieldName, enableExpression, visibleExpression)));
        } else {
            boolean displayInHex = list.stream().anyMatch("displayInHex"::equalsIgnoreCase);
            registerUiField(new DialogModel.Field(key, uiFieldName, enableExpression, visibleExpression, displayInHex));
        }
        log.debug("IniFileModel: Field label=[" + uiFieldName + "] : key=[" + key + "]");
    }

    private static String expressionAt(List<String> tokens, int index) {
        if (index >= tokens.size()) {
            return null;
        }
        String token = tokens.get(index);
        return PanelModel.isExpression(token) ? token : null;
    }

    private void registerUiField(DialogModel.Field field) {
        String key = field.getKey();

        if (key != null) {
            fieldsOfCurrentDialog.add(field);
            orderedEntriesOfCurrentDialog.add(new DialogModel.DialogEntry(DialogModel.DialogEntry.Kind.FIELD, field));
            // If the field hasn't been registered yet,
            //  or if it has been but without a UI name (name will be the same as the key)
            // This isn't necessarily more correct, but it's more likely to be correct in dialogs that are more user-visible
            if (! fieldsInUiOrder.containsKey(key) || fieldsInUiOrder.get(key).getUiName() == key) {
                fieldsInUiOrder.put(key, field);
            }
        } else {
            // Label-only field (no backing config key) — still add to ordered entries
            orderedEntriesOfCurrentDialog.add(new DialogModel.DialogEntry(DialogModel.DialogEntry.Kind.FIELD, field));
        }
    }

    private void handleDialog(LinkedList<String> list) {
        finishDialog();
        list.removeFirst(); // "dialog"
        //                    trim(list);
        String keyword = list.removeFirst();
//                    trim(list);
        String name = list.isEmpty() ? null : list.removeFirst();
        String layoutHint = list.isEmpty() ? null : list.removeFirst();

        dialogId = keyword;
        dialogUiName = name;
        dialogLayoutHint = layoutHint;
        log.debug("IniFileModel: Dialog key=" + keyword + ": name=[" + name + "] layoutHint=[" + layoutHint + "]");
    }

    private void handleSettingSelector(LinkedList<String> list) {
        if (dialogId == null || list.size() < 2) {
            return;
        }
        list.removeFirst();
        String label = list.removeFirst();
        String enableExpression = list.stream().filter(PanelModel::isExpression).findFirst().orElse(null);
        currentSettingSelector = new DialogModel.SettingSelector(label, enableExpression);
        settingSelectorsOfCurrentDialog.add(currentSettingSelector);
    }

    private void handleSettingOption(LinkedList<String> list) {
        if (currentSettingSelector == null || list.size() < 2) {
            return;
        }
        list.removeFirst();
        String label = list.removeFirst();
        if ((list.size() & 1) != 0) {
            throw new IllegalArgumentException("Setting option assignments must be name/value pairs");
        }
        Map<String, String> assignments = new LinkedHashMap<>();
        while (!list.isEmpty()) {
            assignments.put(list.removeFirst(), list.removeFirst());
        }
        currentSettingSelector.addOption(new DialogModel.SettingOption(label, assignments));
    }

    private void handleIndicatorPanel(LinkedList<String> list) {
        finishDialog();
        list.removeFirst(); // "indicatorPanel"
        if (list.isEmpty()) return;
        String key = list.removeFirst();
        // optional: numberOfColumns, [enableExpression]
        int cols = 1;
        if (!list.isEmpty()) {
            try { cols = Integer.parseInt(list.peek()); list.removeFirst(); } catch (NumberFormatException ignored) { }
        }
        dialogId = key;
        dialogUiName = "";
        dialogLayoutHint = null;
        currentReadoutColumns = cols;
    }

    private void handleDialogIndicator(LinkedList<String> list) {
        if (dialogId == null) return;
        // format: indicator, expression, offLabel, onLabel[, offBg, offFg, onBg, onFg]
        // Colors are optional
        if (list.size() < 4) return;

        IndicatorModel indicator = makeIndicatorFromIniField(list);
        indicatorsOfCurrentDialog.add(indicator);
        orderedEntriesOfCurrentDialog.add(new DialogModel.DialogEntry(DialogModel.DialogEntry.Kind.INDICATOR, indicator));
    }

    private IndicatorModel makeIndicatorFromIniField(LinkedList<String> list) {
        return new IndicatorModel(
                list.get(1), list.get(2), list.get(3),
                list.size() > 4 ? list.get(4) : null,
                list.size() > 5 ? list.get(5) : "black",
                list.size() > 6 ? list.get(6) : "green",
                list.size() > 7 ? list.get(7) : "black");
    }

    private void handleDialogGauge(LinkedList<String> list) {
        if (dialogId == null) return;
        // format: gauge = gaugeName
        if (list.size() < 2) return;
        String gaugeName = list.get(1);
        gaugeNamesOfCurrentDialog.add(gaugeName);
        orderedEntriesOfCurrentDialog.add(new DialogModel.DialogEntry(DialogModel.DialogEntry.Kind.GAUGE, gaugeName));
    }

    private void handleReadoutPanel(LinkedList<String> list) {
        finishDialog();
        list.removeFirst(); // "readoutPanel"
        if (list.isEmpty()) return;
        String key = list.removeFirst();
        // optional: numberOfColumns, [enableExpression]
        int cols = 1;
        if (!list.isEmpty()) {
            try { cols = Integer.parseInt(list.removeFirst()); } catch (NumberFormatException ignored) { }
        }
        dialogId = key;
        dialogUiName = "";
        dialogLayoutHint = null;
        currentReadoutColumns = cols;
    }

    private void handleReadout(LinkedList<String> list) {
        if (dialogId == null) return;
        if (list.size() < 2) return;
        // format 1: readout = name  (gauge ref or channel ref, 2 tokens)
        // format 2: readout = channel, title, units, min, max, loD, loW, hiW, hiD, valDig, lblDig  (12 tokens)
        if (list.size() == 2) {
            readoutsOfCurrentDialog.add(ReadoutModel.ofRef(list.get(1)));
            return;
        }
        String channel = list.get(1);
        String title   = list.size() > 2  ? list.get(2)  : null;
        String units   = list.size() > 3  ? list.get(3)  : null;
        Double min     = parseOptionalDouble(list, 4);
        Double max     = parseOptionalDouble(list, 5);
        Double lowD    = parseOptionalDouble(list, 6);
        Double lowW    = parseOptionalDouble(list, 7);
        Double hiW     = parseOptionalDouble(list, 8);
        Double hiD     = parseOptionalDouble(list, 9);
        int valDig     = list.size() > 10 ? parseIntSafe(list.get(10)) : 1;
        int lblDig     = list.size() > 11 ? parseIntSafe(list.get(11)) : 0;
        readoutsOfCurrentDialog.add(new ReadoutModel(channel, title, units, min, max, lowD, lowW, hiW, hiD, valDig, lblDig));
    }

    //TODO: this is usefull for varius ui things, move to a more generic place
    private static Double parseOptionalDouble(List<String> list, int index) {
        if (list.size() <= index) return null;
        try { return Double.parseDouble(list.get(index)); } catch (NumberFormatException e) { return null; }
    }

    private static int parseIntSafe(String s) {
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return 0; }
    }

    private void handlePanel(LinkedList<String> list) {
        list.removeFirst(); // "panel"

        String panelName = list.isEmpty() ? null : list.removeFirst();
        String placement;
        // placement is optional, we need to recognize what type of token comes in
        if (!list.isEmpty() && !PanelModel.isExpression(list.getFirst())) {
            placement = list.isEmpty() ? null : list.removeFirst();
        } else {
            placement = null;
        }
        String enableExpression = list.isEmpty() ? null : list.removeFirst();
        String visibleExpression = list.isEmpty() ? null : list.removeFirst();

        if (panelName != null) {
            PanelModel panel = new PanelModel(panelName, placement, enableExpression, visibleExpression);
            panelsOfCurrentDialog.add(panel);
            orderedEntriesOfCurrentDialog.add(new DialogModel.DialogEntry(DialogModel.DialogEntry.Kind.PANEL, panel));
            log.debug("IniFileModel: Panel name=[" + panelName + "] placement=[" + placement + "]");
        }
    }

    private void handleMenu(LinkedList<String> list) {
        String keyword = list.removeFirst();
        switch (keyword) {
            case "menu":
                currentMenu = new MenuModel(IniFileReaderUtil.removeMenuAmpersand(list.get(0)));
                menus.add(currentMenu);
                currentGroup = null;
                break;
            case "subMenu":
                if (currentMenu != null) {
                    if (SeparatorMenuItem.STD_SEPARATOR.equals(list.get(0))) {
                        addSeparator(currentMenu.getItems());
                        currentGroup = null;
                        break;
                    }
                    String name = list.size() > 1 ? list.get(1) : "";
                    // format: key, name, [enableExpr], [visibleExpr]
                    // positions 2 and 3 are optional; "0" is used as a placeholder meaning no expression
                    String enableExpression = (list.size() > 2 && PanelModel.isExpression(list.get(2))) ? list.get(2) : null;
                    String visibleExpression = (list.size() > 3 && PanelModel.isExpression(list.get(3))) ? list.get(3) : null;
                    SubMenuModel subMenu = new SubMenuModel(list.get(0), IniFileReaderUtil.removeMenuAmpersand(name), enableExpression, visibleExpression);
                    currentMenu.getItems().add(subMenu);
                    currentGroup = null;
                }
                break;
            case "groupMenu":
                if (currentMenu != null) {
                    currentGroup = new GroupMenuModel(IniFileReaderUtil.removeMenuAmpersand(list.get(0)));
                    currentMenu.getItems().add(currentGroup);
                }
                break;
            case "groupChildMenu":
                if (currentGroup != null) {
                    if (SeparatorMenuItem.STD_SEPARATOR.equals(list.get(0))) {
                        addSeparator(currentGroup.getItems());
                        break;
                    }
                    String name = list.size() > 1 ? list.get(1) : "";
                    // format: key, name, [enableExpr], [visibleExpr]
                    // positions 2 and 3 are optional; "0" is used as a placeholder meaning no expression
                    String enableExpression = (list.size() > 2 && PanelModel.isExpression(list.get(2))) ? list.get(2) : null;
                    String visibleExpression = (list.size() > 3 && PanelModel.isExpression(list.get(3))) ? list.get(3) : null;
                    currentGroup.getItems().add(new SubMenuModel(list.get(0), IniFileReaderUtil.removeMenuAmpersand(name), enableExpression, visibleExpression));
                }
                break;
        }
    }

    /**
     * Conditional .ini templating can leave two std_separator lines in a row; a duplicate divider is noise,
     * so consecutive separators collapse into one.
     */
    private static void addSeparator(List<MenuItem> items) {
        if (!items.isEmpty() && items.get(items.size() - 1) instanceof SeparatorMenuItem) {
            return;
        }
        items.add(SeparatorMenuItem.INSTANCE);
    }

    private void handleTopicHelp(LinkedList<String> list) {
        list.removeFirst(); // "topicHelp"
        if (!list.isEmpty()) {
            String topicHelpValue = list.removeFirst();
            dialogTopicHelp = topicHelpValue;

            // Store topicHelp in the map with the current dialog ID as key
            if (dialogId != null) {
                topicHelpMap.put(dialogId, topicHelpValue);
                log.debug("IniFileModel: topicHelp=[" + topicHelpValue + "] for dialog=[" + dialogId + "]");
            }
        }
    }

    private void trim(LinkedList<String> list) {
        while (!list.isEmpty() && list.getFirst().isEmpty())
            list.removeFirst();
    }

    private void handleGaugeConfiguration(LinkedList<String> list) {
        if (list.size() < 2)
            return;

        String gaugeName = list.get(0);

        if (gaugeName.equalsIgnoreCase("gaugeCategory")) {
            finishGaugeCategory();
            // Unquoted multi-word category names (e.g. `gaugeCategory = Boost PID`) are
            // tokenized into multiple list entries because space is a token separator;
            // re-join them so the category key matches what the firmware emits.
            // Quoted forms (e.g. `gaugeCategory = "ECU Status"`) yield a single token already.
            StringBuilder name = new StringBuilder(list.get(1));
            for (int i = 2; i < list.size(); i++) {
                name.append(' ').append(list.get(i));
            }
            currentGaugeCategory = name.toString();
            return;
        }

        // Gauge definition requires at minimum: name, channel, title, units, lowValue, highValue (6 fields)
        if (list.size() < 6) {
            log.warn("Skipping incomplete gauge definition: " + gaugeName + " (expected at least 6 fields, got " + list.size() + ")");
            return;
        }

        try {
            GaugeModel gauge = getGaugeModel(list, gaugeName);

            currentCategoryGauges.add(gauge);
            allGauges.put(gaugeName, gauge);

        } catch (NumberFormatException | IndexOutOfBoundsException e) {
            log.warn("Failed to parse gauge: " + gaugeName + ": " + e.getMessage());
        }
    }

    private @NotNull GaugeModel getGaugeModel(LinkedList<String> list, String gaugeName) {
        String channel = list.get(1);
        // Title and units: parse as string or expression (never numeric)
        IniValue title = IniValue.parseString(list.get(2));
        IniValue units = IniValue.parseString(list.get(3));
        // Numeric fields can be either numbers or expressions
        IniValue lowValue = IniValue.parseNumeric(list.get(4));
        IniValue highValue = IniValue.parseNumeric(list.get(5));

        // For optional fields, use the same value as lowValue/highValue if not specified
        IniValue lowDangerValue = list.size() > 6 ? IniValue.parseNumeric(list.get(6)) : lowValue;
        IniValue lowWarningValue = list.size() > 7 ? IniValue.parseNumeric(list.get(7)) : lowValue;
        IniValue highWarningValue = list.size() > 8 ? IniValue.parseNumeric(list.get(8)) : highValue;
        IniValue highDangerValue = list.size() > 9 ? IniValue.parseNumeric(list.get(9)) : highValue;
        IniValue valueDecimalPlaces = list.size() > 10 ? IniValue.parseNumeric(list.get(10)) : IniValue.ofNumeric(0);
        IniValue labelDecimalPlaces = list.size() > 11 ? IniValue.parseNumeric(list.get(11)) : IniValue.ofNumeric(0);

        String activeCondition = list.size() > 12 ? list.get(12) : null;
        return new GaugeModel(gaugeName, channel, title, units,
                lowValue, highValue, lowDangerValue, lowWarningValue, highWarningValue, highDangerValue,
                valueDecimalPlaces, labelDecimalPlaces, activeCondition);
    }

    void finishGaugeCategory() {
        if (currentGaugeCategory != null && !currentCategoryGauges.isEmpty()) {
            gaugeCategories.put(currentGaugeCategory,
                    new GaugeCategoryModel(currentGaugeCategory, new ArrayList<>(currentCategoryGauges)));
            currentCategoryGauges.clear();
        }
        currentGaugeCategory = null;
    }

    private void handleSettingContextHelpLine(LinkedList<String> list) {
        if (list.isEmpty())
            return;

        String first = list.get(0);

        // Skip comment
        if (first.startsWith(";"))
            return;

        // help = referenceName, "Title"
        if (first.equals("help") && list.size() >= 3) {
            finishContextHelp();
            currentHelpReferenceName = list.get(1);
            currentHelpTitle = list.get(2);
            return;
        }

        // text = "text line"
        if (first.equals("text") && list.size() >= 2 && currentHelpReferenceName != null) {
            currentHelpTextLines.add(list.get(1));
            return;
        }

        // webHelp = "url"
        if (first.equals("webHelp") && list.size() >= 2 && currentHelpReferenceName != null) {
            currentHelpWebHelp = list.get(1);
            return;
        }

        // Simple tooltip entries: fieldName = "tooltip text"
        // Only process as tooltip if not help/text/webHelp and has exactly 2 elements
        if (list.size() == 2) {
            tooltips.put(first, list.get(1));
        }
    }

    void finishContextHelp() {
        if (currentHelpReferenceName != null) {
            ContextHelpModel helpModel = new ContextHelpModel(
                    currentHelpReferenceName,
                    currentHelpTitle,
                    currentHelpTextLines,
                    currentHelpWebHelp
            );
            contextHelp.put(currentHelpReferenceName, helpModel);

            currentHelpReferenceName = null;
            currentHelpTitle = null;
            currentHelpTextLines.clear();
            currentHelpWebHelp = null;
        }
    }

    public void finishCurve() {
        if (curveBuilder.isComplete()) {
            allCurves.put(curveBuilder.getCurveId(), curveBuilder.build());
        }
        curveBuilder.reset();
    }

    private void handleHelpEntry(LinkedList<String> list) {
        if (list.size() >= 3) {
            finishContextHelp();
            currentHelpReferenceName = list.get(1);
            currentHelpTitle = list.get(2);
        }
    }

    private void handleHelpText(LinkedList<String> list) {
        if (list.size() >= 2 && currentHelpReferenceName != null) {
            currentHelpTextLines.add(list.get(1));
        }
    }

    private void handleHelpWebHelp(LinkedList<String> list) {
        if (list.size() >= 2 && currentHelpReferenceName != null) {
            currentHelpWebHelp = list.get(1);
        }
    }

    private void handleVeAnalyze(LinkedList<String> list, String rawText) {
        if (list.size() < 2) {
            return;
        }
        String key = list.get(0);
        if (key.equalsIgnoreCase("veAnalyzeMap")) {
            if (list.size() >= 6) {
                veAnalyzeMaps.add(new VeAnalyzeMap(list.get(1), list.get(2), list.get(3), list.get(4), list.get(5)));
            }
        } else {
            handleAnalyzeCommonLine(list, rawText, lambdaTargetTables, veAnalyzeFilters, veAnalyzeOptions);
        }
    }

    private void handleWueAnalyze(LinkedList<String> list, String rawText) {
        if (list.size() < 2) {
            return;
        }
        String key = list.get(0);
        if (key.equalsIgnoreCase("wueAnalyzeMap")) {
            if (list.size() >= 9) {
                wueAnalyzeMaps.add(new WueAnalyzeMap(list.get(1), list.get(2), list.get(3), list.get(4),
                        list.get(5), list.get(6), list.get(7), list.get(8)));
            }
        } else if (key.equalsIgnoreCase("wuePercentOffset")) {
            wuePercentOffset = Double.parseDouble(list.get(1));
        } else {
            handleAnalyzeCommonLine(list, rawText, wueLambdaTargetTables, wueAnalyzeFilters, wueAnalyzeOptions);
        }
    }

    /** Lines shared by [VeAnalyze] and [WueAnalyze]: lambdaTargetTables, filter and option. */
    private static void handleAnalyzeCommonLine(LinkedList<String> list, String rawText, List<String> lambdaTargetTables,
                                                List<VeAnalyzeFilter> filters, List<String> options) {
        String key = list.get(0);
        if (key.equalsIgnoreCase("lambdaTargetTables")) {
            for (int i = 1; i < list.size() && !list.get(i).startsWith(";"); i++) {
                lambdaTargetTables.add(list.get(i));
            }
        } else if (key.equalsIgnoreCase("option")) {
            options.add(list.get(1));
        } else if (key.equalsIgnoreCase("filter")) {
            VeAnalyzeFilter filter = parseAnalyzeFilter(rawText);
            if (filter != null) {
                filters.add(filter);
            }
        }
    }

    /**
     * Filter lines are parsed from the raw text: the shared tokenizer treats '=' as a separator, which would
     * drop the '=' comparison operator. Commas between channel, operator and value are optional in real files.
     */
    @Nullable
    static VeAnalyzeFilter parseAnalyzeFilter(String rawText) {
        int assignment = rawText.indexOf('=');
        if (assignment < 0) {
            return null;
        }
        // name, optional quoted display name, then bare words separated by commas and/or whitespace
        List<String> words = new ArrayList<>();
        String displayName = null;
        StringBuilder sb = new StringBuilder();
        boolean inQuote = false;
        String value = rawText.substring(assignment + 1);
        for (int i = 0; i <= value.length(); i++) {
            char c = i < value.length() ? value.charAt(i) : ';';
            if (inQuote) {
                if (c == '"' || i == value.length()) {
                    inQuote = false;
                    displayName = sb.toString();
                    sb.setLength(0);
                } else {
                    sb.append(c);
                }
                continue;
            }
            if (c == '"') {
                inQuote = true;
            } else if (c == ',' || c == ';' || Character.isWhitespace(c)) {
                if (sb.length() > 0) {
                    words.add(sb.toString());
                    sb.setLength(0);
                }
                if (c == ';') {
                    // inline comment
                    break;
                }
            } else {
                sb.append(c);
            }
        }
        if (words.isEmpty()) {
            return null;
        }
        String name = words.get(0);
        if (displayName == null && words.size() == 1) {
            return VeAnalyzeFilter.standard(name);
        }
        if (displayName == null || words.size() < 4) {
            log.warn("Unexpected analyze filter: " + rawText);
            return null;
        }
        double defaultValue;
        try {
            defaultValue = Double.parseDouble(words.get(3));
        } catch (NumberFormatException e) {
            log.warn("Unexpected analyze filter value: " + rawText);
            return null;
        }
        boolean userAdjustable = words.size() > 4 && words.get(4).equalsIgnoreCase("true");
        return new VeAnalyzeFilter(name, displayName, words.get(1), words.get(2), defaultValue, userAdjustable);
    }

    private void handleEventTrigger(LinkedList<String> list) {
        if (list.size() < 3)
            return;
        if (!list.get(0).equalsIgnoreCase("triggeredPageRefresh"))
            return;
        int page;
        try {
            page = Integer.parseInt(list.get(1));
        } catch (NumberFormatException e) {
            return;
        }
        // Tokens after the page number form the expression; rejoin them with space.
        StringBuilder expr = new StringBuilder();
        for (int i = 2; i < list.size(); i++) {
            if (i > 2) expr.append(", ");
            expr.append(list.get(i));
        }
        eventTriggers.add(new EventTriggerModel(page, expr.toString().trim()));
    }

    private void handleFrontPage(LinkedList<String> list) {
        String first = list.getFirst();
        if (first.startsWith("gauge")) {
            if (list.size() >= 2) {
                frontPage.getGaugeNames().add(list.get(1));
            }
        } else if (first.equalsIgnoreCase("indicator")) {
            // format: indicator, expression, offLabel, onLabel[, offBg, offFg, onBg, onFg]
            if (list.size() >= 4) {
                frontPage.getIndicators().add(makeIndicatorFromIniField(list));
            }
        }
    }

    void finishTable() {
        // Create table if we have all required fields
        if (tableBuilder.isComplete()) {
            TableModel table = tableBuilder.build();
            allTables.put(tableBuilder.getTableId(), table);
            String tableId = tableBuilder.getTableId();
            if (tableId != null && !tableId.isEmpty()) {
                allTables.put(tableId, table);
            }
        }
        tableBuilder.reset();
    }
}
