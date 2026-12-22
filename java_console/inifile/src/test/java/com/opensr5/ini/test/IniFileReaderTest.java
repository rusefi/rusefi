package com.opensr5.ini.test;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.*;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.EnumIniField;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.PcVariableArrayIniField;
import com.opensr5.ini.field.ScalarIniField;
import com.rusefi.config.FieldType;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * Andrey Belomutskiy, (c) 2013-2020
 * 3/1/2017
 */
public class IniFileReaderTest {
    private static final String PAGE_READ = "    pageReadCommand     = \"X\",       \"X\",     \"X\"\n\n\n\n";
    private static final String CRC_READ = "    crc32CheckCommand     = \"X\",       \"X\",     \"X\"\n\n\n\n";
    private static final String SIGNATURE_UNIT_TEST = "  signature      = \"unit test\"\n";
    static final double EPS = 0.00001;

    @Test
    public void parseExpressions() {
        assertEquals(0.1, IniField.parseDouble("{1/10}"), EPS);
        assertEquals(0.1, IniField.parseDouble("{0.1}"), EPS);
        assertEquals(0.1, IniField.parseDouble("0.1"), EPS);
    }

    @Test
    public void pcVariableArrayWithSpacedDimensionsKeepsDefaults() {
        String ini = "[PcVariables]\n"
            + "wueAfrTargetOffset = array, S16, [ 2], \":1\", 0.1, 0.0, -3.0, 3.0, 1\n"
            + "[ConstantsExtensions]\n"
            + "defaultValue = wueAfrTargetOffset, -1.5 0\n";
        IniFileModel model = readLines(fromString(ini));

        PcVariableArrayIniField field = (PcVariableArrayIniField) model.findIniField("wueAfrTargetOffset").get();
        assertEquals(2, field.getRows());
        assertEquals(-1.5, field.getValues()[0][0], EPS);
        assertEquals(0.0, field.getValues()[1][0], EPS);
    }

    /** Axis labels of the "Solenoids Active By Gear" table, as declared by the real template. */
    @Test
    public void solenoidAxisDefaultsDoNotMatchSolenoidCount() throws IOException {
        Path template = FIRMWARE_TUNERSTUDIO.resolve("tunerstudio.template.ini");
        Path config = FIRMWARE_TUNERSTUDIO.resolveSibling("integration").resolve("rusefi_config.txt");
        String count = findLine(config, "#define TCU_SOLENOID_COUNT ").split("\\s+")[2];
        String ini = "[PcVariables]\n"
            + findLine(template, "solenoidCountArray = array").replace("@@TCU_SOLENOID_COUNT@@", count) + "\n"
            + "[ConstantsExtensions]\n"
            + findLine(template, "defaultValue = solenoidCountArray") + "\n";
        PcVariableArrayIniField field =
            (PcVariableArrayIniField) readLines(fromString(ini)).findIniField("solenoidCountArray").get();

        assertEquals(Integer.parseInt(count), field.getRows() * field.getCols());
        // TODO: current bad behavior. The template lists 8 defaults whatever the count is, so they are dropped
        // and the solenoids are not numbered. Should be 1, 2, 3...
        assertFalse(field.hasDefaultValues());
    }

    private static String findLine(Path file, String prefix) throws IOException {
        return Files.readAllLines(file).stream().map(String::trim).filter(line -> line.startsWith(prefix))
            .findFirst().orElseThrow(() -> new AssertionError(prefix + " not found in " + file));
    }

    @Test
    public void testTotalPagesSize() {
        String string = "   nPages              = 3\n" +
                SIGNATURE_UNIT_TEST +
                PAGE_READ +
            CRC_READ +
            "ochBlockSize=1\n" +
                "   pageSize            = 288,   64,     288\n";


        IniFileMetaInfo meta = new IniFileMetaInfoImpl(fromString(string));

        /*
        assertEquals(3, meta.getnPages());
        assertEquals(IniFileMetaInfoImpl.DEFAULT_BLOCKING_FACTOR, meta.getBlockingFactor());
        assertEquals(640, meta.getTotalSize());
        */
        assertEquals("unit test", meta.getSignature());

        assertEquals(64, meta.getPageSize(1));
        assertEquals("X", meta.getPageReadCommand(1));
    }

    @Test
    public void testVeAnalyze() {
        String string = "  signature      = \"unit test\"\n" +
                "[VeAnalyze]\n" +
                "\n" +
                "\t\t;\ttableName,  lambdaTargetTableName, lambdaChannel, egoCorrectionChannel, activeCondition\n" +
                "\t\tveAnalyzeMap = veTableTbl, lambdaTableTbl, lambdaValue, egoCorrectionForVeAnalyze, { useLambdaOnInterface }\n" +
                "\t\tveAnalyzeMap = veTableTbl, afrTableTbl, afrGasolineScale, egoCorrectionForVeAnalyze, { !useLambdaOnInterface }\n" +
                "\t\tlambdaTargetTables = lambdaTableTbl, afrTSCustom\n" +
                "\n" +
                "\t\t; filter =  Name,\t\t\"DisplayName\", outputChannel, operator, defaultVal, userAdjustable\n" +
                "\t\tfilter = minRPMFilter, \"Minimum RPM\", RPMValue,\t\t\t<\t\t, 500,\t\t, true\n" +
                "\n" +
                "\t\tfilter = minCltFilter, \"Minimum CLT\", coolant,\t\t<\t\t, 60,\t\t, true\n";

        RawIniFile lines = fromString(string);
        IniFileModel model = readLines(lines);

        List<VeAnalyzeMap> maps = model.getVeAnalyzeMaps();
        assertEquals(2, maps.size());
        assertEquals("veTableTbl", maps.get(0).getTableName());
        assertEquals("lambdaTableTbl", maps.get(0).getLambdaTargetTableName());
        assertEquals("lambdaValue", maps.get(0).getLambdaChannel());
        assertEquals("egoCorrectionForVeAnalyze", maps.get(0).getEgoCorrectionChannel());
        assertEquals("{ useLambdaOnInterface }", maps.get(0).getActiveCondition());

        assertEquals("afrTableTbl", maps.get(1).getLambdaTargetTableName());

        List<String> lambdaTables = model.getLambdaTargetTables();
        assertEquals(2, lambdaTables.size());
        assertEquals("lambdaTableTbl", lambdaTables.get(0));
        assertEquals("afrTSCustom", lambdaTables.get(1));

        List<VeAnalyzeFilter> filters = model.getVeAnalyzeFilters();
        assertEquals(2, filters.size());
        assertEquals("minRPMFilter", filters.get(0).getName());
        assertEquals("Minimum RPM", filters.get(0).getDisplayName());
        assertEquals("RPMValue", filters.get(0).getOutputChannel());
        assertEquals("<", filters.get(0).getOperator());
        assertEquals(500.0, filters.get(0).getDefaultValue());
        assertTrue(filters.get(0).isUserAdjustable());
    }

    /**
     * Line shapes of firmware/tunerstudio/tunerstudio.template.ini: commas between channel, operator and value
     * are optional, and standard filters are referenced by name only.
     */
    @Test
    public void testVeAnalyzeFilterShapes() {
        String string = "[VeAnalyze]\n" +
                "\t\tveAnalyzeMap = veTableTbl, veAnalyzeTargetTableTbl, veAnalyzeAfrLambda1, egoCorrectionForVeAnalyze, { 1 }\n" +
                "\t\tlambdaTargetTables = veAnalyzeTargetTableTbl, afrTSCustom ; trailing comment\n" +
                "\t\toption = disableLiveUpdates\n" +
                "\t\toption = burnOnSend ; trailing comment\n" +
                "\t\tfilter = std_DeadLambda ; Auto build\n" +
                "\t\tfilter = deltaTps, \"dTPS\", deltaTps\t\t>\t\t, 50,\t\t, true\n" +
                "\t\tfilter = overrunFilter, \"Overrun; really\"\t, actualLastInjection,  =\t\t, 0,\t\t\t\t, false\n" +
                "\t\tfilter = accelFilterTp, \"TP Accel Enrich\"\t, engine,\t\t\t&\t, 16,\t\t, false ; comment, true\n" +
                "\t\t;filter = decelFilter, \"Decel Flag\" , tpsaccden,\t\t\t>\t\t, 0,\t\t, false\n" +
                "\t\tfilter = std_Custom\n" +
                "[OutputChannels]\n" +
                "\tfilter = notAFilter\n";

        IniFileModel model = readLines(fromString(string));

        assertEquals(1, model.getVeAnalyzeMaps().size());
        assertEquals("{ 1 }", model.getVeAnalyzeMaps().get(0).getActiveCondition());
        assertEquals(Arrays.asList("veAnalyzeTargetTableTbl", "afrTSCustom"), model.getLambdaTargetTables());
        assertEquals(Arrays.asList("disableLiveUpdates", "burnOnSend"), model.getVeAnalyzeOptions());

        List<VeAnalyzeFilter> filters = model.getVeAnalyzeFilters();
        assertEquals(5, filters.size());

        assertStandardFilter("std_DeadLambda", filters.get(0));
        assertFilter(filters.get(1), "deltaTps", "dTPS", "deltaTps", ">", 50, true);
        assertFilter(filters.get(2), "overrunFilter", "Overrun; really", "actualLastInjection", "=", 0, false);
        assertFilter(filters.get(3), "accelFilterTp", "TP Accel Enrich", "engine", "&", 16, false);
        assertStandardFilter("std_Custom", filters.get(4));

        assertTrue(model.getWueAnalyze().getMaps().isEmpty());
        assertTrue(model.getWueAnalyze().getFilters().isEmpty());
    }

    @Test
    public void testWueAnalyze() {
        String string = "[VeAnalyze]\n" +
                "\t\tlambdaTargetTables = veAnalyzeTargetTableTbl, afrTSCustom\n" +
                "\t\tfilter = minRPMFilter, \"Minimum RPM\", RPMValue,\t\t\t<\t\t, 500,\t\t, true\n" +
                "[WueAnalyze]\n" +
                "\twueAnalyzeMap = wueAnalyzer_warmup_curve, wueAfrTargetOffsetCurve, wueAnalyzeTargetTableTbl, afrGasolineScale, coolantTemperature, wueAnalyzePercent, egoCorrectionForVeAnalyze, { 1 }\n" +
                "\tlambdaTargetTables = wueAnalyzeTargetTableTbl, afrTSCustom\n" +
                "\twuePercentOffset = 100 ; for working with 0 based enrichment set to 100\n" +
                "\toption = disableLiveUpdates\n" +
                "\toption = burnOnSend\n" +
                "\tfilter = highThrottle, \"High Throttle\"\t, TPSValue,  >\t\t, 15,\t\t\t, true\n" +
                "\tfilter = std_Custom ; Standard Custom Expression Filter.\n";

        IniFileModel model = readLines(fromString(string));

        // the two sections do not leak into each other
        assertEquals(Arrays.asList("veAnalyzeTargetTableTbl", "afrTSCustom"), model.getLambdaTargetTables());
        assertEquals(1, model.getVeAnalyzeFilters().size());
        assertTrue(model.getVeAnalyzeOptions().isEmpty());

        WueAnalyzeModel wue = model.getWueAnalyze();
        assertEquals(1, wue.getMaps().size());
        WueAnalyzeMap map = wue.getMaps().get(0);
        assertEquals("wueAnalyzer_warmup_curve", map.getWueCurveName());
        assertEquals("wueAfrTargetOffsetCurve", map.getAfrTempCompensationCurve());
        assertEquals("wueAnalyzeTargetTableTbl", map.getTargetTableName());
        assertEquals("afrGasolineScale", map.getMeasuredChannel());
        assertEquals("coolantTemperature", map.getCoolantTempChannel());
        assertEquals("wueAnalyzePercent", map.getWueChannel());
        assertEquals("egoCorrectionForVeAnalyze", map.getEgoCorrectionChannel());
        assertEquals("{ 1 }", map.getActiveCondition());

        assertEquals(Arrays.asList("wueAnalyzeTargetTableTbl", "afrTSCustom"), wue.getLambdaTargetTables());
        assertEquals(100.0, wue.getWuePercentOffset());
        assertEquals(Arrays.asList("disableLiveUpdates", "burnOnSend"), wue.getOptions());
        assertEquals(2, wue.getFilters().size());
        assertFilter(wue.getFilters().get(0), "highThrottle", "High Throttle", "TPSValue", ">", 15, true);
        assertStandardFilter("std_Custom", wue.getFilters().get(1));
    }

    @Test
    public void testNoAnalyzeSections() {
        IniFileModel model = readLines(fromString("  signature      = \"unit test\"\n"));
        assertTrue(model.getVeAnalyzeMaps().isEmpty());
        assertTrue(model.getVeAnalyzeFilters().isEmpty());
        assertTrue(model.getVeAnalyzeOptions().isEmpty());
        assertTrue(model.getWueAnalyze().getMaps().isEmpty());
        assertEquals(0.0, model.getWueAnalyze().getWuePercentOffset());
    }

    /** Every active line of the real [VeAnalyze] template section must land in the model. */
    @Test
    public void testVeAnalyzeSectionOfTemplateIni() throws IOException {
        List<String> section = readSection(FIRMWARE_TUNERSTUDIO.resolve("tunerstudio.template.ini"), "[VeAnalyze]");
        IniFileModel model = readLines(fromString(String.join("\n", section) + "\n"));

        assertEquals(countKey(section, "veAnalyzeMap"), model.getVeAnalyzeMaps().size());
        assertEquals(countKey(section, "filter"), model.getVeAnalyzeFilters().size());
        assertEquals(countKey(section, "option"), model.getVeAnalyzeOptions().size());

        VeAnalyzeMap map = model.getVeAnalyzeMaps().get(0);
        assertEquals("veTableTbl", map.getTableName());
        assertEquals("veAnalyzeTargetTableTbl", map.getLambdaTargetTableName());
        assertEquals("veAnalyzeAfrLambda1", map.getLambdaChannel());
        assertEquals("egoCorrectionForVeAnalyze", map.getEgoCorrectionChannel());
        assertEquals("{ 1 }", map.getActiveCondition());
        assertEquals(Arrays.asList("veAnalyzeTargetTableTbl", "afrTSCustom"), model.getLambdaTargetTables());

        List<VeAnalyzeFilter> filters = model.getVeAnalyzeFilters();
        assertEquals(6, filters.size());
        assertFilter(filters.get(0), "minRPMFilter", "Minimum RPM", "RPMValue", "<", 500, true);
        assertFilter(filters.get(1), "minCltFilter", "Minimum CLT", "coolant", "<", 60, true);
        assertFilter(filters.get(2), "deltaTps", "dTPS", "deltaTps", ">", 50, true);
        assertFilter(filters.get(3), "VBatt", "VBatt", "VBatt", "<", 12, true);
        assertFilter(filters.get(4), "minTps", "Minimum TPS", "TPSValue", "<", 1, true);
        assertStandardFilter("std_Custom", filters.get(5));
    }

    /** Every active line of the real firmware/tunerstudio/WueAnalyze.ini must land in the model. */
    @Test
    public void testWueAnalyzeIniFile() throws IOException {
        List<String> section = readSection(FIRMWARE_TUNERSTUDIO.resolve("WueAnalyze.ini"), "[WueAnalyze]");
        WueAnalyzeModel wue = readLines(fromString(String.join("\n", section) + "\n")).getWueAnalyze();

        assertEquals(countKey(section, "wueAnalyzeMap"), wue.getMaps().size());
        assertEquals(countKey(section, "filter"), wue.getFilters().size());
        assertEquals(countKey(section, "option"), wue.getOptions().size());

        assertEquals("wueAnalyzer_warmup_curve", wue.getMaps().get(0).getWueCurveName());
        assertEquals("{ 1 }", wue.getMaps().get(0).getActiveCondition());
        assertEquals(Arrays.asList("wueAnalyzeTargetTableTbl", "afrTSCustom"), wue.getLambdaTargetTables());
        assertEquals(0.0, wue.getWuePercentOffset());
        assertEquals(Arrays.asList("disableLiveUpdates", "burnOnSend"), wue.getOptions());

        List<VeAnalyzeFilter> filters = wue.getFilters();
        assertEquals(9, filters.size());
        assertFilter(filters.get(0), "decelFilterMap", "After Start Enrich", "engine", "&", 4, false);
        assertFilter(filters.get(1), "accelFilterTp", "TP Accel Enrich", "engine", "&", 16, false);
        assertFilter(filters.get(4), "decelFilterMap", "MAP Decel Enrich", "engine", "&", 128, false);
        assertFilter(filters.get(5), "overrunFilter", "Overrun", "actualLastInjection", "=", 0, false);
        assertFilter(filters.get(6), "highThrottle", "High Throttle", "TPSValue", ">", 15, true);
        assertFilter(filters.get(7), "lowRpm", "Low RPM", "RPMValue", "<", 300, false);
        assertStandardFilter("std_Custom", filters.get(8));
    }

    private static final Path FIRMWARE_TUNERSTUDIO = Paths.get("..", "..", "firmware", "tunerstudio");

    /** Lines from the section header up to the next section or template placeholder. */
    private static List<String> readSection(Path file, String header) throws IOException {
        List<String> result = new ArrayList<>();
        boolean inside = false;
        for (String line : Files.readAllLines(file)) {
            String trimmed = line.trim();
            if (trimmed.equalsIgnoreCase(header)) {
                inside = true;
            } else if (inside && (trimmed.startsWith("[") || trimmed.startsWith("@@"))) {
                break;
            }
            if (inside) {
                result.add(line);
            }
        }
        assertFalse(result.isEmpty(), header + " not found in " + file);
        return result;
    }

    private static long countKey(List<String> lines, String key) {
        return lines.stream().filter(line -> line.trim().matches(key + "\\s*=.*")).count();
    }

    private static void assertFilter(VeAnalyzeFilter filter, String name, String displayName, String outputChannel,
                                     String operator, double defaultValue, boolean userAdjustable) {
        assertEquals(name, filter.getName());
        assertEquals(displayName, filter.getDisplayName());
        assertEquals(outputChannel, filter.getOutputChannel());
        assertEquals(operator, filter.getOperator());
        assertEquals(defaultValue, filter.getDefaultValue());
        assertEquals(userAdjustable, filter.isUserAdjustable());
        assertFalse(filter.isStandard());
    }

    private static void assertStandardFilter(String name, VeAnalyzeFilter filter) {
        assertEquals(name, filter.getName());
        assertTrue(filter.isStandard());
        assertEquals("", filter.getOutputChannel());
        assertTrue(Double.isNaN(filter.getDefaultValue()));
    }

    @NotNull
    private RawIniFile fromString(String string) {
        return IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
    }

    @Test
    public void testOutputChannels() throws IniMemberNotFound {
        String string = "[OutputChannels]\n" +
            "stftCorrection2 = scalar, F32, 1444,  \"%\", 100.0, -1.0\n" +
            "; total TS size = 1448\n" +
            "tpsFrom = scalar, F32, 1448\n";
        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        ScalarIniField stftCorrection2 = (ScalarIniField) model.getOutputChannel("stftCorrection2");
        assertEquals(1444, stftCorrection2.getOffset());
        assertEquals("%", stftCorrection2.getUnits());
        assertEquals(100.0, stftCorrection2.getMultiplier());  // multiplier from INI file
        assertEquals(-1.0, stftCorrection2.getSerializationOffset());  // serialization offset from INI file
        assertEquals(FieldType.FLOAT, stftCorrection2.getType());

        ScalarIniField tpsFrom = (ScalarIniField) model.getOutputChannel("tpsFrom");
        assertEquals(1448, tpsFrom.getOffset());
        assertEquals("", tpsFrom.getUnits());
        assertEquals(1.0, tpsFrom.getMultiplier());
        assertEquals(0.0, tpsFrom.getSerializationOffset());
        assertEquals(FieldType.FLOAT, stftCorrection2.getType());
    }

    @Test
    public void testReadDialogCommandsCurve() {
        String string =
            "   ; generates [SettingContextHelp]\n" +
                "[Constants]\n" +
                "page = 1\n" +
                "scriptCurve1Bins = array, F32, 4828, [16], \"x\", 1, 0, -10000, 10000, 3\n" +
                                "[SettingContextHelp]\n" +
                "; SettingContextHelpEnd\n" +
"\tdialog = engineTypeDialog1, \"Base T1\"\n" +
                "\t\tfield = \"!These buttons send a command to rusEFI controller to apply preset values\"\n" +
                "\t\tfield = \"!Once you send the command, please reconnect to rusEFI controller in order to read fresh values\"\n" +
                "\n" +
                "\t\tcommandButton = \"Reset to factory tune\", cmd_set_engine_type_default\n" +
                "\tdialog = engineTypeDialog2, \"Base T2\"\n" +
                "\t\tfield = \"!These buttons send a command to rusEFI controller to apply preset values\"\n" +
                "\t\tfield = \"!Once you send the command, please reconnect to rusEFI controller in order to read fresh values\"\n" +
                "\n" +
                "\t\tcommandButton = \"Reset to factory tune\", cmd_set_engine_type_default\n" +
                "" +
                "";
        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);
        assertEquals(1, model.getAllIniFields().size());
        assertEquals(2, model.getDialogs().size());
    }

    @Test
    public void testMultiPage() {
        String string =
            "[Constants]\n" +
            "page = 2\n" +
            "scriptCurve2Bins = array, F32, 4828, [16], \"x\", 1, 0, -10000, 10000, 3\n" +
            "scriptCurve2 = array, F32, 4892, [16], \"y\", 1, 0, -10000, 10000, 3\n " +
            "page = 1\n" +
            "scriptCurve1Bins = array, F32, 4828, [16], \"x\", 1, 0, -10000, 10000, 3\n" +
            "scriptCurve1 = array, F32, 4892, [16], \"y\", 1, 0, -10000, 10000, 3\n "
    ;
        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        assertEquals(2, model.getAllIniFields().size());
        assertEquals(2, model.getSecondaryIniFields().size());
        assertEquals(0, model.getFieldsInUiOrder().size());
    }

    @Test
    public void testConditional() {
        String string = "page = 1\n" +
                "[Constants]\n" +
                "#if LAMBDA\n" +
                "\tlambdaTable\t\t\t\t\t = array, U08, 18592, [16x16],\"deg\", 0.006802721088435374, 0, 0.6, 1.5, 2\n" +
                "#else\n" +
                "\tlambdaTable\t\t\t\t\t = array, U08, 18592, [16x16],\"deg\", 0.1, 0, 0, 25.0, 1\n" +
                "#endif\n";
        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        assertEquals(1, model.getAllIniFields().size());
        assertEquals(0, model.getFieldsInUiOrder().size()); // no UI for the field
    }

    @Test
    public void testProtocolMeta() {
        String string =
                "[Constants]\n" +
                        "   crc32CheckCommand   = \"k\\x00\\x00\\x00\\x00\\x00\\x00\"\n" +
                        "page = 1\n" +
                        "primingSquirtDurationMs\t\t\t= scalar, F32,\t96,\t\"*C\", 1.0, 0, -40, 200, 1\n" +
                        "";
        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);
        assertEquals(1, model.getAllIniFields().size());

        String crcProtocol = model.getProtocolMeta().get("crc32CheckCommand");
        assertEquals("k\\x00\\x00\\x00\\x00\\x00\\x00", crcProtocol);

        byte[] expected = {'k', 0, 0, 0, 0, 0, 0};

        assertTrue(Arrays.equals(expected, ProtocolCommand.parse(crcProtocol).getBytes()));
    }

    @Test
    public void testEndianness() {
        String declared =
                "[Constants]\n" +
                        "endianness = little\n" +
                        "page = 1\n" +
                        "primingSquirtDurationMs\t\t\t= scalar, F32,\t96,\t\"*C\", 1.0, 0, -40, 200, 1\n";
        IniFileModel declaredModel = readLines(IniFileReaderUtil.read(new ByteArrayInputStream(declared.getBytes())));
        assertTrue(declaredModel.isLittleEndian());

        String omitted =
                "[Constants]\n" +
                        "page = 1\n" +
                        "primingSquirtDurationMs\t\t\t= scalar, F32,\t96,\t\"*C\", 1.0, 0, -40, 200, 1\n";
        IniFileModel omittedModel = readLines(IniFileReaderUtil.read(new ByteArrayInputStream(omitted.getBytes())));
        assertTrue(omittedModel.isLittleEndian());

        String big =
                "[Constants]\n" +
                        "endianness = big\n" +
                        "page = 1\n" +
                        "primingSquirtDurationMs\t\t\t= scalar, F32,\t96,\t\"*C\", 1.0, 0, -40, 200, 1\n";
        IniFileModel bigModel = readLines(IniFileReaderUtil.read(new ByteArrayInputStream(big.getBytes())));
        assertFalse(bigModel.isLittleEndian());
        assertEquals(java.nio.ByteOrder.BIG_ENDIAN, bigModel.getByteOrder());
    }

    @Test
    public void testMetaInfoByteOrder() {
        String common = "   nPages              = 1\n" +
                SIGNATURE_UNIT_TEST +
                PAGE_READ +
                "ochBlockSize=1\n" +
                "   pageSize            = 288\n";

        IniFileMetaInfo omitted = new IniFileMetaInfoImpl(fromString(common));
        assertEquals(java.nio.ByteOrder.LITTLE_ENDIAN, omitted.getByteOrder());

        IniFileMetaInfo little = new IniFileMetaInfoImpl(fromString(common + "endianness = little\n"));
        assertEquals(java.nio.ByteOrder.LITTLE_ENDIAN, little.getByteOrder());

        IniFileMetaInfo big = new IniFileMetaInfoImpl(fromString(common + "endianness = big\n"));
        assertEquals(java.nio.ByteOrder.BIG_ENDIAN, big.getByteOrder());
    }

    @Test
    public void testSetBits() {
        assertEquals(0xFE, EnumIniField.setBitRange(0xFF, 0, 0, 1));
        assertEquals(0xF0, EnumIniField.setBitRange(0xFF, 0, 0, 4));
        assertEquals(0x0F, EnumIniField.setBitRange(0xFF, 0, 4, 4));

        assertEquals(0xff, EnumIniField.setBitRange(0xFF, 3, 0, 2));
        assertEquals(0xF3, EnumIniField.setBitRange(0xFF, 3, 0, 4));
        assertEquals(0x3F, EnumIniField.setBitRange(0xFF, 3, 4, 4));

        assertEquals(0x400, EnumIniField.setBitRange(0, 1, 10, 1));
    }

    @Test
    public void testBitLogic() {
        assertEquals(4, ConfigurationImage.getBitRange(4, 0, 8));
        assertEquals(4, ConfigurationImage.getBitRange(4, 0, 3));
        assertEquals(0, ConfigurationImage.getBitRange(4, 0, 2));
        assertEquals(3, ConfigurationImage.getBitRange(7, 0, 2));

        assertEquals(true, ConfigurationImage.getBit(0xff, 0));

        assertEquals(true, ConfigurationImage.getBit(0xf0, 4));
        assertEquals(2, ConfigurationImage.getBitRange(0xf0, 3, 2));
    }

    static @NotNull IniFileModel readLines(RawIniFile lines) {
        IniFileMetaInfo metaInfo = mock(IniFileMetaInfo.class);
        try {
            return IniFileReaderUtil.readIniFile(lines, "", metaInfo);
        } catch (IniParsingException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    public void testDirectives() {
        String string = "page = 1\n" +
                "[Constants]\n" +
                "#if LAMBDA\n" +
                "\tname\t= bits,    U32,   \t744, [0:2], \"false\"\n" +
                "#else\n" +
                "\tname\t= bits,    U32,   \t744, [3:4], \"false\", \"true\"\n" +
                "#endif";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        assertEquals(1, model.getAllIniFields().size());

        EnumIniField field = (EnumIniField) model.getAllIniFields().get("name");
        assertEquals(0, field.getBitPosition());
        assertEquals(2, field.getBitSize0());
        assertEquals(1, field.getEnums().size());
    }

    @Test
    public void testGaugeCategoryModelImmutability() {
        String string = "[GaugeConfigurations]\n" +
                "gaugeCategory = TestCategory\n" +
                "testGauge = channel, \"Title\", \"units\", 0, 100, 0, 10, 90, 100, 1, 1\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        GaugeCategoryModel category = model.getGaugeCategories().get("TestCategory");
        assertNotNull(category);

        // The list returned should be unmodifiable
        try {
            category.getGauges().clear();
            fail("Expected UnsupportedOperationException when modifying gauge list");
        } catch (UnsupportedOperationException e) {
            // Expected behavior - list should be immutable
        }
    }

    @Test
    public void testDialogWithTopicHelp() {
        String string = "[Constants]\n" +
                "page = 1\n" +
                "primingSquirtDurationMs = scalar, F32, 96, \"*C\", 1, 0, -40, 200, 1\n" +
                "[SettingContextHelp]\n" +
                "; SettingContextHelpEnd\n" +
                "dialog = triggerDialog, \"Trigger Settings\"\n" +
                "    topicHelp = \"triggerHelp\"\n" +
                "    field = \"Priming\", primingSquirtDurationMs\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        // Test that dialog was created with topicHelp
        assertEquals(1, model.getDialogs().size());
        assertTrue(model.getDialogs().containsKey("triggerDialog"));

        DialogModel dialog = model.getDialogs().get("triggerDialog");
        assertNotNull(dialog);
        assertEquals("triggerDialog", dialog.getKey());
        assertEquals("triggerHelp", dialog.getTopicHelp());

        // Test that topicHelp was also stored in the topicHelp map
        assertEquals(1, model.getTopicHelp().size());
        assertTrue(model.getTopicHelp().containsKey("triggerDialog"));
        assertEquals("triggerHelp", model.getTopicHelp().get("triggerDialog"));
    }

    @Test
    public void testDialogWithoutTopicHelp() {
        String string = "[Constants]\n" +
                "page = 1\n" +
                "primingSquirtDurationMs = scalar, F32, 96, \"*C\", 1, 0, -40, 200, 1\n" +
                "[SettingContextHelp]\n" +
                "; SettingContextHelpEnd\n" +
                "dialog = basicDialog, \"Basic Settings\"\n" +
                "    field = \"Priming\", primingSquirtDurationMs\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        assertEquals(1, model.getDialogs().size());
        DialogModel dialog = model.getDialogs().get("basicDialog");
        assertNotNull(dialog);
        assertNull(dialog.getTopicHelp());

        // topicHelp map should be empty
        assertEquals(0, model.getTopicHelp().size());
    }

    /**
     * #10860: a dialog declared without a title is a layout container (column, gauge group);
     * its key is an internal id that must not become its visible title.
     */
    @Test
    public void testUntitledSubDialogTitle() {
        String string = "[Constants]\n" +
                "page = 1\n" +
                "primingSquirtDurationMs = scalar, F32, 96, \"*C\", 1, 0, -40, 200, 1\n" +
                "[SettingContextHelp]\n" +
                "; SettingContextHelpEnd\n" +
                "dialog = ewgDialogLeft\n" +
                "    field = \"Priming\", primingSquirtDurationMs\n" +
                "dialog = ewgDialog, \"Electronic Wastegate actuator\", border\n" +
                "    panel = ewgDialogLeft, West\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        DialogModel untitled = model.getDialogs().get("ewgDialogLeft");
        assertNotNull(untitled);
        assertEquals("ewgDialogLeft", untitled.getKey());
        assertEquals("", untitled.getUiName());

        assertEquals("Electronic Wastegate actuator", model.getDialogs().get("ewgDialog").getUiName());
    }

    @Test
    public void testMultipleDialogsWithTopicHelp() {
        String string = "[Constants]\n" +
                "page = 1\n" +
                "field1 = scalar, F32, 0, \"unit\", 1, 0, 0, 100, 1\n" +
                "field2 = scalar, F32, 4, \"unit\", 1, 0, 0, 100, 1\n" +
                "[SettingContextHelp]\n" +
                "; SettingContextHelpEnd\n" +
                "dialog = dialog1, \"Dialog One\"\n" +
                "    topicHelp = \"helpOne\"\n" +
                "    field = \"Field 1\", field1\n" +
                "dialog = dialog2, \"Dialog Two\"\n" +
                "    topicHelp = \"helpTwo\"\n" +
                "    field = \"Field 2\", field2\n" +
                "dialog = dialog3, \"Dialog Three\"\n" +
                "    field = \"Field 1\", field1\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        assertEquals(3, model.getDialogs().size());

        DialogModel dialog1 = model.getDialogs().get("dialog1");
        assertNotNull(dialog1);
        assertEquals("helpOne", dialog1.getTopicHelp());

        DialogModel dialog2 = model.getDialogs().get("dialog2");
        assertNotNull(dialog2);
        assertEquals("helpTwo", dialog2.getTopicHelp());

        DialogModel dialog3 = model.getDialogs().get("dialog3");
        assertNotNull(dialog3);
        assertNull(dialog3.getTopicHelp());

        // Test topicHelp map
        assertEquals(2, model.getTopicHelp().size());
        assertEquals("helpOne", model.getTopicHelp().get("dialog1"));
        assertEquals("helpTwo", model.getTopicHelp().get("dialog2"));
    }

    @Test
    public void testContextHelpParsing() {
        String string = "[Constants]\n" +
                "page = 1\n" +
                "field1 = scalar, F32, 0, \"unit\", 1, 0, 0, 100, 1\n" +
                "[SettingContextHelp]\n" +
                "    field1 = \"This is a simple tooltip\"\n" +
                "    help = boostPidHelp, \"Boost Control PID\"\n" +
                "        text = \"P = % per kPa error\"\n" +
                "        text = \"I = % per kPa-seconds\"\n" +
                "        text = \"D = % per kPa/sec\"\n" +
                "        webHelp = \"https://rusefi.com/s/boost\"\n" +
                "; SettingContextHelpEnd\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        // Test that simple tooltip was stored
        assertEquals(1, model.getTooltips().size());
        assertEquals("This is a simple tooltip", model.getTooltips().get("field1"));

        // Test that context help was parsed
        assertEquals(1, model.getContextHelp().size());
        assertTrue(model.getContextHelp().containsKey("boostPidHelp"));

        ContextHelpModel help = model.getContextHelp("boostPidHelp");
        assertNotNull(help);
        assertEquals("boostPidHelp", help.getReferenceName());
        assertEquals("Boost Control PID", help.getTitle());
        assertEquals(3, help.getTextLines().size());
        assertEquals("P = % per kPa error", help.getTextLines().get(0));
        assertEquals("I = % per kPa-seconds", help.getTextLines().get(1));
        assertEquals("D = % per kPa/sec", help.getTextLines().get(2));
        assertEquals("https://rusefi.com/s/boost", help.getWebHelp());
    }

    @Test
    public void testContextHelpWithoutWebHelp() {
        String string = "[SettingContextHelp]\n" +
                "    help = simpleHelp, \"Simple Help\"\n" +
                "        text = \"Line 1\"\n" +
                "        text = \"Line 2\"\n" +
                "; SettingContextHelpEnd\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        ContextHelpModel help = model.getContextHelp("simpleHelp");
        assertNotNull(help);
        assertEquals("simpleHelp", help.getReferenceName());
        assertEquals("Simple Help", help.getTitle());
        assertEquals(2, help.getTextLines().size());
        assertNull(help.getWebHelp());
    }

    @Test
    public void testMultipleContextHelpEntries() {
        String string = "[SettingContextHelp]\n" +
                "    help = help1, \"Help One\"\n" +
                "        text = \"Text for help 1\"\n" +
                "        webHelp = \"http://example.com/1\"\n" +
                "    help = help2, \"Help Two\"\n" +
                "        text = \"Text line 1 for help 2\"\n" +
                "        text = \"Text line 2 for help 2\"\n" +
                "    help = help3, \"Help Three\"\n" +
                "        text = \"Text for help 3\"\n" +
                "        webHelp = \"http://example.com/3\"\n" +
                "; SettingContextHelpEnd\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        assertEquals(3, model.getContextHelp().size());

        ContextHelpModel help1 = model.getContextHelp("help1");
        assertNotNull(help1);
        assertEquals("Help One", help1.getTitle());
        assertEquals(1, help1.getTextLines().size());
        assertEquals("http://example.com/1", help1.getWebHelp());

        ContextHelpModel help2 = model.getContextHelp("help2");
        assertNotNull(help2);
        assertEquals("Help Two", help2.getTitle());
        assertEquals(2, help2.getTextLines().size());
        assertNull(help2.getWebHelp());

        ContextHelpModel help3 = model.getContextHelp("help3");
        assertNotNull(help3);
        assertEquals("Help Three", help3.getTitle());
        assertEquals(1, help3.getTextLines().size());
        assertEquals("http://example.com/3", help3.getWebHelp());
    }

    @Test
    public void testMixedTooltipsAndContextHelp() {
        String string = "[SettingContextHelp]\n" +
                "    field1 = \"Tooltip 1\"\n" +
                "    field2 = \"Tooltip 2\"\n" +
                "    help = complexHelp, \"Complex Help\"\n" +
                "        text = \"Help text\"\n" +
                "    field3 = \"Tooltip 3\"\n" +
                "; SettingContextHelpEnd\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        // Test tooltips
        assertEquals(3, model.getTooltips().size());
        assertEquals("Tooltip 1", model.getTooltips().get("field1"));
        assertEquals("Tooltip 2", model.getTooltips().get("field2"));
        assertEquals("Tooltip 3", model.getTooltips().get("field3"));

        // Test context help
        assertEquals(1, model.getContextHelp().size());
        ContextHelpModel help = model.getContextHelp("complexHelp");
        assertNotNull(help);
        assertEquals("Complex Help", help.getTitle());
    }

    @Test
    public void testDialogTopicHelpReferencingContextHelp() {
        String string = "[Constants]\n" +
                "page = 1\n" +
                "veTable = array, F32, 0, [16x16], \"value\", 1, 0, 0, 100, 2\n" +
                "msIoBox0_id = scalar, U08, 0, \"\", 1, 0, 0, 255, 0\n" +
                "msIoBox0_vss = scalar, U08, 1, \"\", 1, 0, 0, 255, 0\n" +
                "[SettingContextHelp]\n" +
                "; SettingContextHelpEnd\n" +
                "\tdialog = msIoBox1, \"MS IO box 1\"\n" +
                "\t\tfield = \"Base CAN identifier\", msIoBox0_id\n" +
                "\t\tfield = \"VSS settings\", msIoBox0_vss\n" +
                "\n" +
                "\tdialog = msIoBox, \"MS IO box Container\"\n" +
                "\t\tpanel = msIoBox1\n" +
                "\n" +
                "\thelp = boostPidHelp, \"Boost Control PID\"\n" +
                "\t\ttext = \"P = % per kPa error\"\n" +
                "\t\ttext = \"I = % per kPa-seconds\"\n" +
                "\t\ttext = \"D = % per kPa/sec\"\n" +
                "\n" +
                "\thelp = veTableDialogHelp, \"Volumetric Efficiency\"\n" +
                "\t\ttext = \"Volumetric Efficiency is used to calculate fuel in Speed Density mode. VE incorporates pressure ratio as measured by MAP sensor in boost (no VE ever above 105%ish)\"\n" +
                "\t\twebHelp = \"https://rusefi.com/s/fuel\"\n" +
                "\n" +
                "\tdialog = veTableDialog, \"\"\n" +
                "\t\ttopicHelp = \"veTableDialogHelp\"\n" +
                "\t\tfield = \"VE Table\", veTable\n" +
                "\n" +
                "\tdialog = veTableDialog3D, \"VE Table\"\n" +
                "\t\ttopicHelp = \"veTableDialogHelp\"\n" +
                "\t\tfield = \"VE Table 3D\", veTable\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        // Verify dialogs were created (now stored by dialog key, not UI name)
        assertEquals(4, model.getDialogs().size());
        assertTrue(model.getDialogs().containsKey("msIoBox1"));
        assertTrue(model.getDialogs().containsKey("msIoBox"));
        assertTrue(model.getDialogs().containsKey("veTableDialog"));
        assertTrue(model.getDialogs().containsKey("veTableDialog3D"));

        // Verify the msIoBox1 dialog has fields but no panels
        DialogModel msIoBoxDialog = model.getDialogs().get("msIoBox1");
        assertNotNull(msIoBoxDialog);
        assertEquals(2, msIoBoxDialog.getFields().size());
        assertEquals(0, msIoBoxDialog.getPanels().size());

        // Verify the msIoBox container dialog has a panel reference
        DialogModel msIoBoxContainer = model.getDialogs().get("msIoBox");
        assertNotNull(msIoBoxContainer);
        assertEquals(0, msIoBoxContainer.getFields().size());
        assertEquals(1, msIoBoxContainer.getPanels().size());
        PanelModel panel = msIoBoxContainer.getPanels().get(0);
        assertEquals("msIoBox1", panel.getPanelName());
        assertNull(panel.getPlacement());

        // Verify the veTableDialog with topicHelp
        DialogModel veDialog = model.getDialogs().get("veTableDialog");
        assertNotNull(veDialog);
        assertEquals("veTableDialogHelp", veDialog.getTopicHelp());
        assertEquals(1, veDialog.getFields().size());
        assertEquals(0, veDialog.getPanels().size());

        // Verify dialog veTableDialog3D also has topicHelp
        DialogModel veDialog3D = model.getDialogs().get("veTableDialog3D");
        assertNotNull(veDialog3D);
        assertEquals("veTableDialogHelp", veDialog3D.getTopicHelp());

        // Verify the context help entries exist
        assertEquals(2, model.getContextHelp().size());

        // Check boostPidHelp
        ContextHelpModel boostHelp = model.getContextHelp("boostPidHelp");
        assertNotNull(boostHelp);
        assertEquals("boostPidHelp", boostHelp.getReferenceName());
        assertEquals("Boost Control PID", boostHelp.getTitle());
        assertEquals(3, boostHelp.getTextLines().size());
        assertEquals("P = % per kPa error", boostHelp.getTextLines().get(0));
        assertEquals("I = % per kPa-seconds", boostHelp.getTextLines().get(1));
        assertEquals("D = % per kPa/sec", boostHelp.getTextLines().get(2));
        assertNull(boostHelp.getWebHelp());

        // Check veTableDialogHelp
        ContextHelpModel veHelp = model.getContextHelp("veTableDialogHelp");
        assertNotNull(veHelp);
        assertEquals("veTableDialogHelp", veHelp.getReferenceName());
        assertEquals("Volumetric Efficiency", veHelp.getTitle());
        assertEquals(1, veHelp.getTextLines().size());
        assertEquals("Volumetric Efficiency is used to calculate fuel in Speed Density mode. VE incorporates pressure ratio as measured by MAP sensor in boost (no VE ever above 105%ish)",
                     veHelp.getTextLines().get(0));
        assertEquals("https://rusefi.com/s/fuel", veHelp.getWebHelp());

        // Demonstrate the lookup pattern: dialog -> topicHelp -> context help
        String helpReference = veDialog3D.getTopicHelp();
        assertNotNull(helpReference);
        ContextHelpModel fullHelp = model.getContextHelp(helpReference);
        assertNotNull(fullHelp);
        assertEquals("Volumetric Efficiency", fullHelp.getTitle());
        assertEquals("https://rusefi.com/s/fuel", fullHelp.getWebHelp());
    }

    @Test
    public void testTextFieldsInDialog() {
        String string = "[Constants]\n" +
                "page = 1\n" +
                "field1 = scalar, F32, 0, \"unit\", 1, 0, 0, 100, 1\n" +
                "[SettingContextHelp]\n" +
                "; SettingContextHelpEnd\n" +
                "dialog = canReWidebandLegacyTools, \"Legacy\"\n" +
                "    field = \"!Please connect \"\n" +
                "    field = \"!Please do \"\n" +
                "    field = \"\"\n" +
                "    field = \"Just text\"\n" +
                "    field = \"Real Field\", field1\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        DialogModel dialog = model.getDialogs().get("canReWidebandLegacyTools");
        assertNotNull(dialog);
        assertEquals(5, dialog.getFields().size());

        // Text-only fields (start with !) have key same as UI name
        assertEquals("!Please connect ", dialog.getFields().get(0).getUiName());
        assertEquals("!Please connect ", dialog.getFields().get(0).getKey());

        assertEquals("!Please do ", dialog.getFields().get(1).getUiName());
        assertEquals("!Please do ", dialog.getFields().get(1).getKey());

        assertEquals("", dialog.getFields().get(2).getUiName());
        assertEquals("", dialog.getFields().get(2).getKey());

        assertEquals("Just text", dialog.getFields().get(3).getUiName());
        assertEquals("Just text", dialog.getFields().get(3).getKey());

        assertEquals("Real Field", dialog.getFields().get(4).getUiName());
        assertEquals("field1", dialog.getFields().get(4).getKey());
    }


    @Test
    public void testExpressionOutputChannels() throws IniMemberNotFound {
        String string = "[OutputChannels]\n" +
            "; Scalar output channels\n" +
            "coolant = scalar, S16, 20, \"C\", 0.01, 0\n" +
            "intake = scalar, S16, 22, \"C\", 0.01, 0\n" +
            "; Expression output channels (virtual channels calculated from expressions)\n" +
            "coolantTemperature = { useMetricOnInterface ? coolant : (coolant * 1.8 + 32) }\n" +
            "intakeTemperature = { intake }\n" +
            "lambdaValue = { isLambdaDisplay ? lambda1 : (lambda1 * 14.7) }\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        // Test that scalar output channels are parsed
        ScalarIniField coolant = (ScalarIniField) model.getOutputChannel("coolant");
        assertEquals(20, coolant.getOffset());
        assertEquals("C", coolant.getUnits());

        ScalarIniField intake = (ScalarIniField) model.getOutputChannel("intake");
        assertEquals(22, intake.getOffset());

        // Test that expression output channels are stored separately
        Map<String, String> exprChannels = model.getExpressionOutputChannels();
        assertEquals(3, exprChannels.size());

        // Test that expression output channels can be looked up by name
        String coolantTempExpr = model.getExpressionOutputChannel("coolantTemperature");
        assertNotNull(coolantTempExpr);
        assertTrue(coolantTempExpr.contains("useMetricOnInterface"));
        assertTrue(coolantTempExpr.contains("coolant"));

        String intakeTempExpr = model.getExpressionOutputChannel("intakeTemperature");
        assertNotNull(intakeTempExpr);
        assertEquals("{ intake }", intakeTempExpr);

        String lambdaExpr = model.getExpressionOutputChannel("lambdaValue");
        assertNotNull(lambdaExpr);
        assertTrue(lambdaExpr.contains("isLambdaDisplay"));
        assertTrue(lambdaExpr.contains("lambda1"));

        // Verify expression channels are not in the scalar output channels
        assertThrows(IniMemberNotFound.class, () -> model.getOutputChannel("coolantTemperature"));
        assertThrows(IniMemberNotFound.class, () -> model.getOutputChannel("intakeTemperature"));
        assertThrows(IniMemberNotFound.class, () -> model.getOutputChannel("lambdaValue"));
    }

    @Test
    public void testGaugeConfigurationWithSimpleExpressions() {
        // Test with simple division expression that IniField.parseDouble can handle
        String string = "[GaugeConfigurations]\n" +
                "gaugeCategory = TestExpressions\n" +
                "simpleGauge = channel1, \"Simple Gauge\", \"unit\", 0, {10/2}, 0, 1, 4, 5, 1, 1\n" +
                "mathGauge = channel2, \"Math Gauge\", \"unit\", {1/10}, {100/10}, 0, 2, 8, 10, 2, 2\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        assertEquals(1, model.getGaugeCategories().size());
        assertTrue(model.getGaugeCategories().containsKey("TestExpressions"));

        GaugeCategoryModel category = model.getGaugeCategories().get("TestExpressions");
        assertNotNull(category);
        assertEquals(2, category.getGauges().size());

        GaugeModel simpleGauge = model.getGauge("simpleGauge");

        assertNotNull(simpleGauge);
        assertEquals("simpleGauge", simpleGauge.getName());
        assertEquals("channel1", simpleGauge.getChannel());
        assertEquals("Simple Gauge", simpleGauge.getTitle());
        assertEquals("unit", simpleGauge.getUnits());
        assertEquals(0.0, simpleGauge.getLowValue(), EPS);

        // Expression {10/2} evaluates to 5.0
        assertEquals(5.0, simpleGauge.getHighValue(), EPS);
        assertEquals(0.0, simpleGauge.getLowDangerValue(), EPS);
        assertEquals(1.0, simpleGauge.getLowWarningValue(), EPS);
        assertEquals(4.0, simpleGauge.getHighWarningValue(), EPS);
        assertEquals(5.0, simpleGauge.getHighDangerValue(), EPS);
        assertEquals(1, simpleGauge.getValueDecimalPlaces());
        assertEquals(1, simpleGauge.getLabelDecimalPlaces());

        // Test mathGauge with multiple division expressions
        GaugeModel mathGauge = model.getGauge("mathGauge");
        assertNotNull(mathGauge);
        assertEquals("mathGauge", mathGauge.getName());
        assertEquals("channel2", mathGauge.getChannel());
        assertEquals("Math Gauge", mathGauge.getTitle());
        assertEquals("unit", mathGauge.getUnits());
        // Expression {1/10} evaluates to 0.1
        assertEquals(0.1, mathGauge.getLowValue(), EPS);
        // Expression {100/10} evaluates to 10.0
        assertEquals(10.0, mathGauge.getHighValue(), EPS);
        assertEquals(0.0, mathGauge.getLowDangerValue(), EPS);
        assertEquals(2.0, mathGauge.getLowWarningValue(), EPS);
        assertEquals(8.0, mathGauge.getHighWarningValue(), EPS);
        assertEquals(10.0, mathGauge.getHighDangerValue(), EPS);
        assertEquals(2, mathGauge.getValueDecimalPlaces());
        assertEquals(2, mathGauge.getLabelDecimalPlaces());
    }

    @Test
    public void testIndicatorPanelAndDialogWithPanels() {
        // Reproduces IgnitionTableDialog: a dialog that only has panel references (no fields/commands),
        // preceded by an indicatorPanel definition. The last dialog in the file must be correctly saved.
        String string =
            "indicatorPanel = ignitionTableIndicators, 1\n" +
            "    indicator = { isIdling && useSeparateAdvanceForIdle == 1 }, \"Using normal ignition table\", \"Using idle ignition table\",  white,  black,  green,  black\n" +
            "\n" +
            "dialog = IgnitionTableDialog, \"\"\n" +
            "    panel = ignitionTableIndicators\n" +
            "    panel = ignitionTableTbl\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        // The indicatorPanel definition should be saved as a dialog with indicators
        assertTrue(model.getDialogs().containsKey("ignitionTableIndicators"));
        DialogModel indicatorPanelDialog = model.getDialogs().get("ignitionTableIndicators");
        assertNotNull(indicatorPanelDialog);
        assertEquals(1, indicatorPanelDialog.getIndicators().size());
        assertEquals(0, indicatorPanelDialog.getPanels().size());

        // IgnitionTableDialog should be saved with 2 panel references (no fields)
        assertTrue(model.getDialogs().containsKey("IgnitionTableDialog"));
        DialogModel ignitionTableDialog = model.getDialogs().get("IgnitionTableDialog");
        assertNotNull(ignitionTableDialog);
        assertEquals(0, ignitionTableDialog.getFields().size());
        assertEquals(2, ignitionTableDialog.getPanels().size());
        assertEquals("ignitionTableIndicators", ignitionTableDialog.getPanels().get(0).getPanelName());
        assertEquals("ignitionTableTbl", ignitionTableDialog.getPanels().get(1).getPanelName());
    }

    @Test
    public void testIndicatorPanelWithoutColors() {
        // Defaults: offBg=null, offFg="black", onBg="green", onFg="black"
        String string =
            "indicatorPanel = statusPanel, 1\n" +
            "    indicator = { isIdling }, \"Not idling\", \"Idling\"\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        assertTrue(model.getDialogs().containsKey("statusPanel"));
        DialogModel panel = model.getDialogs().get("statusPanel");
        assertNotNull(panel);
        assertEquals(1, panel.getIndicators().size());

        IndicatorModel indicator = panel.getIndicators().get(0);
        assertEquals("{ isIdling }", indicator.getExpression());
        assertEquals("Not idling", indicator.getOffLabel());
        assertEquals("Idling", indicator.getOnLabel());
        // Default colors when omitted
        assertNull(indicator.getOffBg());
        assertEquals("black", indicator.getOffFg());
        assertEquals("green", indicator.getOnBg());
        assertEquals("black", indicator.getOnFg());
    }

    @Test
    public void testIndicatorPanelWithTooFewTokensIsIgnored() {
        // An indicator with fewer than 4 tokens (expression + offLabel + onLabel) must be silently skipped
        String string =
            "indicatorPanel = statusPanel, 1\n" +
            "    indicator = { isIdling }, \"Not idling\"\n" +  // only 3 tokens — should be ignored
            "    indicator = { isCranking }, \"Not cranking\", \"Cranking\"\n"; // valid 4-token indicator

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        DialogModel panel = model.getDialogs().get("statusPanel");
        assertNotNull(panel);
        assertEquals(1, panel.getIndicators().size()); // only the valid one
        assertEquals("{ isCranking }", panel.getIndicators().get(0).getExpression());
    }

    @Test
    public void testFrontPageIndicatorWithoutColors() {
        String string =
            "[FrontPage]\n" +
            "indicator = { coolant > 90 }, \"Cold\", \"Warm\"\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        List<IndicatorModel> indicators = model.getFrontPage().getIndicators();
        assertEquals(1, indicators.size());

        IndicatorModel indicator = indicators.get(0);
        assertEquals("{ coolant > 90 }", indicator.getExpression());
        assertEquals("Cold", indicator.getOffLabel());
        assertEquals("Warm", indicator.getOnLabel());
        assertNull(indicator.getOffBg());
        assertEquals("black", indicator.getOffFg());
        assertEquals("green", indicator.getOnBg());
        assertEquals("black", indicator.getOnFg());
    }

    @Test
    public void testEventTriggersEmpty() {
        String string = "[EventTriggers]\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        assertTrue(model.getEventTriggers().isEmpty());
    }

    @Test
    public void testEventTriggersSingleEntry() {
        String string =
            "[EventTriggers]\n" +
            "triggeredPageRefresh = 1, { triggerPageRefreshFlag }\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        List<EventTriggerModel> triggers = model.getEventTriggers();
        assertEquals(1, triggers.size());
        assertEquals(1, triggers.get(0).getPage());
        assertEquals("{ triggerPageRefreshFlag }", triggers.get(0).getExpression());
    }

    @Test
    public void testEventTriggersMultipleEntries() {
        String string =
            "[EventTriggers]\n" +
            "  triggeredPageRefresh = 1, { triggerPageRefreshFlag }\n" +
            "  triggeredPageRefresh = 3, { ltftPageRefreshFlag }\n" +
            "  triggeredPageRefresh = 4, { triggerPageRefreshFlag }\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        List<EventTriggerModel> triggers = model.getEventTriggers();
        assertEquals(3, triggers.size());

        assertEquals(1, triggers.get(0).getPage());
        assertEquals("{ triggerPageRefreshFlag }", triggers.get(0).getExpression());

        assertEquals(3, triggers.get(1).getPage());
        assertEquals("{ ltftPageRefreshFlag }", triggers.get(1).getExpression());

        assertEquals(4, triggers.get(2).getPage());
        assertEquals("{ triggerPageRefreshFlag }", triggers.get(2).getExpression());
    }

    @Test
    public void testEventTriggersTooFewTokensIgnored() {
        String string =
            "[EventTriggers]\n" +
            "triggeredPageRefresh = 1\n" +       // only 2 tokens — ignored
            "triggeredPageRefresh\n" +            // only 1 token — ignored
            "triggeredPageRefresh = 2, { validFlag }\n"; // valid

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        List<EventTriggerModel> triggers = model.getEventTriggers();
        assertEquals(1, triggers.size());
        assertEquals(2, triggers.get(0).getPage());
    }

    @Test
    public void testEventTriggersUnknownKeywordIgnored() {
        String string =
            "[EventTriggers]\n" +
            "unknownDirective = 1, { someFlag }\n" +
            "triggeredPageRefresh = 5, { myFlag }\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        List<EventTriggerModel> triggers = model.getEventTriggers();
        assertEquals(1, triggers.size());
        assertEquals(5, triggers.get(0).getPage());
        assertEquals("{ myFlag }", triggers.get(0).getExpression());
    }

    @Test
    public void testEventTriggersInvalidPageIgnored() {
        String string =
            "[EventTriggers]\n" +
            "triggeredPageRefresh = notANumber, { someFlag }\n" +
            "triggeredPageRefresh = 2, { validFlag }\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        List<EventTriggerModel> triggers = model.getEventTriggers();
        assertEquals(1, triggers.size());
        assertEquals(2, triggers.get(0).getPage());
    }

    @Test
    public void testEventTriggersSectionCaseInsensitive() {
        String string =
            "[eventtriggers]\n" +
            "TRIGGEREDPAGEREFRESH = 7, { myChannelFlag }\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        List<EventTriggerModel> triggers = model.getEventTriggers();
        assertEquals(1, triggers.size());
        assertEquals(7, triggers.get(0).getPage());
        assertEquals("{ myChannelFlag }", triggers.get(0).getExpression());
    }

    @Test
    public void testEventTriggersMultiTokenExpressionJoined() {
        // When the expression is split across multiple comma-separated tokens,
        // handleEventTrigger re-joins them with ", ".
        String string =
            "[EventTriggers]\n" +
            "triggeredPageRefresh = 1, flagA, flagB, flagC\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        List<EventTriggerModel> triggers = model.getEventTriggers();
        assertEquals(1, triggers.size());
        assertEquals(1, triggers.get(0).getPage());
        assertEquals("flagA, flagB, flagC", triggers.get(0).getExpression());
    }

    @Test
    public void testEventTriggersAbsentWhenSectionMissing() {
        // When [EventTriggers] section is absent entirely, the list must be empty.
        String string =
            "[FrontPage]\n" +
            "indicator = { coolant > 90 }, \"Cold\", \"Warm\"\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileModel model = readLines(lines);

        assertTrue(model.getEventTriggers().isEmpty());
    }

    @Test
    public void testParsePageIdentifier() {
        // The generator emits each little-endian identifier as two \xNN byte escapes.
        assertEquals(0x0000, IniFileMetaInfoImpl.parsePageIdentifier("\\x00\\x00", ByteOrder.LITTLE_ENDIAN));
        assertEquals(0x0100, IniFileMetaInfoImpl.parsePageIdentifier("\\x00\\x01", ByteOrder.LITTLE_ENDIAN));
        assertEquals(0x0400, IniFileMetaInfoImpl.parsePageIdentifier("\\x00\\x04", ByteOrder.LITTLE_ENDIAN)); // Lua page
        // plain numeric fallback
        assertEquals(7, IniFileMetaInfoImpl.parsePageIdentifier("7", ByteOrder.LITTLE_ENDIAN));
    }

    @Test
    public void testBigEndianPageIdentifier() {
        String ini = "nPages = 2\n" + SIGNATURE_UNIT_TEST +
            "endianness = big\n" +
            "pageReadCommand = \"X\", \"X\"\n" +
            "ochBlockSize = 1\n" +
            "pageSize = 100, 256\n" +
            "pageIdentifier = \"\\x00\\x00\", \"\\x01\\x00\"\n";
        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(ini.getBytes()));
        IniFileMetaInfo metaInfo = new IniFileMetaInfoImpl(lines);

        assertEquals(0x0000, metaInfo.getPageIdentifier(0));
        // The parser decodes 01 00 in the INI's declared byte order.
        assertEquals(0x0100, metaInfo.getPageIdentifier(1));
    }

    @Test
    public void testLuaPageWireIdentifier() {
        // Regression for #9693: a field on a secondary TS page must resolve to the real wire
        // page identifier (Lua = 0x0400), NOT the page ordinal (4).  Sending the ordinal made
        // the firmware reject the write ("WR out of range"), breaking the Lua write button.
        String string = "   nPages              = 5\n" +
            SIGNATURE_UNIT_TEST +
            "    pageReadCommand     = \"X\", \"X\", \"X\", \"X\", \"X\"\n" +
            "ochBlockSize=1\n" +
            "    pageSize            = 100, 256, 2048, 1268, 8000\n" +
            "    pageIdentifier      = \"\\x00\\x00\", \"\\x00\\x01\", \"\\x00\\x02\", \"\\x00\\x03\", \"\\x00\\x04\"\n" +
            "page = 5\n" +
            "[Constants]\n" +
            "luaScript = string, ASCII, 0, 8000\n" +
            "page = 1\n" +
            "[Constants]\n" +
            "someMainField = scalar, U08, 0, \"\", 1, 0, 0, 255, 0\n";

        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(string.getBytes()));
        IniFileMetaInfo metaInfo = new IniFileMetaInfoImpl(lines);

        // metaInfo decodes the pageIdentifier list directly...
        assertEquals(0x0000, metaInfo.getPageIdentifier(0));
        assertEquals(0x0400, metaInfo.getPageIdentifier(4));

        // ...and the reader stamps that identifier onto each field.
        IniFileModel model;
        try {
            model = IniFileReaderUtil.readIniFile(lines, "", metaInfo);
        } catch (IniParsingException e) {
            throw new RuntimeException(e);
        }

        IniField lua = model.findIniField("luaScript").orElseThrow(IllegalStateException::new);
        assertEquals(0x0400, lua.getPageIndex(), "Lua field must carry the 0x0400 wire page identifier");

        IniField main = model.findIniField("someMainField").orElseThrow(IllegalStateException::new);
        assertEquals(0x0000, main.getPageIndex(), "Main page field stays on identifier 0x0000");

        // ...but user-facing messages show the friendly 1-based TS page, not the raw wire id (#9766).
        assertEquals(5, lua.getDisplayPage(), "Lua page 0x0400 displays as TS page 5, not 1024");
        assertEquals(1, main.getDisplayPage(), "Main page 0x0000 displays as TS page 1");
        assertEquals(5, IniField.toDisplayPage(4), "legacy 0-based ordinal 4 displays as TS page 5");
    }

}
