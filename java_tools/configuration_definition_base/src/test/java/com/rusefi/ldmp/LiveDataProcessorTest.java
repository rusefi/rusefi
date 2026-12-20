package com.rusefi.ldmp;

import com.rusefi.ReaderProvider;
import com.rusefi.output.SdCardFieldsContent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;

import static com.rusefi.AssertCompatibility.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

public class LiveDataProcessorTest {
    private static final Path FIRMWARE = Path.of("../../firmware");

    @Test
    public void logPrefixKeepsChannelIdentifiers(@TempDir Path temp) throws IOException {
        Files.createDirectories(temp.resolve("integration"));
        Files.copy(FIRMWARE.resolve(LiveDataProcessor.SHARED_PREPEND), temp.resolve(LiveDataProcessor.SHARED_PREPEND));
        Files.writeString(temp.resolve("labels.txt"), "#define LOG_PREFIX_motor_ \"SCB PID \"\n");
        String yaml = "Usages:\n  - name: sample\n    java: Sample.java\n    folder: test\n    prepend: labels.txt\n";
        TestFileCaptor captor = new TestFileCaptor();
        LiveDataProcessor processor = new LiveDataProcessor("test", fileName ->
            new StringReader("struct_no_prefix sample_s\nstruct pid_s\nfloat output;;\nend_struct\n"
                + "pid_s motor\npid_s other\nend_struct\n"), captor, "");
        processor.handleYaml(LiveDataProcessor.getStringObjectMap(new StringReader(yaml)), temp);
        String log = captor.fileCapture.get(processor.getDataLogFileName()).sb.toString();
        assertTrue(log.contains("entry = motor_output, \"SCB PID output\""), log);
        assertTrue(log.contains("entry = other_output, \"other_output\""), log);
    }

    @Test
    public void sharedDefaultsApplyToEveryEntryAndAllowLocalOverrides(@TempDir Path temp) throws IOException {
        Files.createDirectories(temp.resolve("integration"));
        Files.copy(FIRMWARE.resolve(LiveDataProcessor.SHARED_PREPEND), temp.resolve(LiveDataProcessor.SHARED_PREPEND));
        Files.writeString(temp.resolve("override.txt"), "#define PACK_MULT_VOLTAGE 2000\n");
        String yaml = "Usages:\n"
                + "  - name: custom\n    java: Custom.java\n    folder: test\n    prepend: override.txt\n"
                + "  - name: standard\n    java: Standard.java\n    folder: test\n";
        TestFileCaptor captor = new TestFileCaptor();
        LiveDataProcessor processor = new LiveDataProcessor("test", fileName -> {
            String name = fileName.contains("custom") ? "custom" : "standard";
            return new StringReader("struct_no_prefix " + name + "_s\n"
                    + "uint16_t autoscale " + name + "Voltage;;\"V\",{1/@@PACK_MULT_VOLTAGE@@},0,0,5,3\n"
                    + "end_struct\n");
        }, captor, "");
        processor.handleYaml(LiveDataProcessor.getStringObjectMap(new StringReader(yaml)), temp);
        String custom = captor.fileCapture.get("live_data_generated" + File.separator + "custom_generated.h").sb.toString();
        String standard = captor.fileCapture.get("live_data_generated" + File.separator + "standard_generated.h").sb.toString();
        assertTrue(custom.contains("scaled_channel<uint16_t, 2000, 1> customVoltage"), custom);
        assertTrue(standard.contains("scaled_channel<uint16_t, 1000, 1> standardVoltage"), standard);
    }

    @Test
    public void moduleLoggingSource() throws IOException {
        String yaml = "Usages:\n"
                + "  - name: sample\n"
                + "    java: Sample.java\n"
                + "    folder: test\n"
                + "    engineModule: SampleModule\n"
                + "    constexpr: engine->module<SampleModule>().unmock()\n"
                + "    conditional_compilation: EFI_SAMPLE\n";
        TestFileCaptor captor = new TestFileCaptor();
        LiveDataProcessor processor = new LiveDataProcessor("test", fileName ->
                new StringReader("struct_no_prefix sample_s\n"
                        + "float value;Sample value;\n"
                        + "bit enabled\n"
                        + "end_struct\n"), captor, "");
        processor.handleYaml(LiveDataProcessor.getStringObjectMap(new StringReader(yaml)), FIRMWARE);
        String sd = captor.fileCapture.get(SdCardFieldsContent.SD_CARD_OUTPUT_FILE_NAME).sb.toString();
        String lua = captor.fileCapture.get(LiveDataProcessor.getOutputLookupFileName()).sb.toString();
        assertTrue(sd.contains("#if EFI_SAMPLE\n"), sd);
        assertTrue(sd.contains("MLG_SOURCE(static_cast<sample_s&>(*engine->module<SampleModule>()).value)"), sd);
        assertTrue(sd.contains("MLG_SOURCE(static_cast<sample_s&>(*engine->module<SampleModule>())), 4, 0,"), sd);
        assertFalse(sd.contains("unmock()"), sd);
        assertTrue(lua.contains("return engine->module<SampleModule>()->value;"), lua);

    }

    @Test
    public void accumulatedIniFilesAreWrittenOnce() throws IOException {
        // [tag:live_data_single_write] see LiveDataProcessor#handleYaml
        String yaml = "Usages:\n"
                + "  - name: first\n"
                + "    java: First.java\n"
                + "    folder: test\n"
                + "  - name: second\n"
                + "    java: Second.java\n"
                + "    folder: test\n";
        TestFileCaptor captor = new TestFileCaptor();
        LiveDataProcessor processor = new LiveDataProcessor("test", fileName -> {
            String name = fileName.contains("first") ? "first" : "second";
            return new StringReader("struct_no_prefix " + name + "_s\n"
                    + "float " + name + "Value;" + name + " value;\"mg\", 1, 0, 0, 100, 3\n"
                    + "end_struct\n");
        }, captor, "");
        processor.handleYaml(LiveDataProcessor.getStringObjectMap(new StringReader(yaml)), FIRMWARE);

        for (String fileName : new String[] {processor.getOutputsSectionFileName(), processor.getDataLogFileName()}) {
            String content = captor.fileCapture.get(fileName).sb.toString();
            assertTrue(content.contains("firstValue"), content);
            assertTrue(content.contains("secondValue"), content);
            assertEquals(fileName, 1, (int) captor.createCount.get(fileName));
        }
    }

    @Test
    public void everyFragmentUsesIniConversion() throws IOException {
        // [tag:live_data_output_scale] Every fragment uses the same INI conversion without YAML flags.
        String yaml = "Usages:\n"
                + "  - name: scaled\n"
                + "    java: Scaled.java\n"
                + "    folder: test\n"
                + "    constexpr: engine->scaled\n"
                + "  - name: legacy\n"
                + "    java: Legacy.java\n"
                + "    folder: test\n"
                + "    constexpr: engine->legacy\n";
        TestFileCaptor captor = new TestFileCaptor();
        LiveDataProcessor processor = new LiveDataProcessor("test", fileName -> {
            String name = fileName.contains("scaled") ? "scaled" : "legacy";
            return new StringReader("struct_no_prefix " + name + "_s\n"
                    + "float " + name + "Mass;" + name + " mass;\"mg\", 1000, -1, 0, 100, 3\n"
                    + "end_struct\n");
        }, captor, "");
        processor.handleYaml(LiveDataProcessor.getStringObjectMap(new StringReader(yaml)), FIRMWARE);

        String sd = captor.fileCapture.get(SdCardFieldsContent.SD_CARD_OUTPUT_FILE_NAME).sb.toString();
        String lua = captor.fileCapture.get(LiveDataProcessor.getOutputLookupFileName()).sb.toString();
        assertTrue(sd.contains("{MLG_SOURCE(engine->scaled.scaledMass), \"scaled mass\", \"mg\", 3, \"none\", 1000.0f, -1.0f}"), sd);
        assertTrue(sd.contains("{MLG_SOURCE(engine->legacy.legacyMass), \"legacy mass\", \"mg\", 3, \"none\", 1000.0f, -1.0f}"), sd);
        assertTrue(lua.contains("return (engine->scaled.scaledMass + -1.0f) * 1000.0f;"), lua);
        assertTrue(lua.contains("return (engine->legacy.legacyMass + -1.0f) * 1000.0f;"), lua);
    }

    @Test
    public void sdRangesPreserveRpmAndGapsBetweenGuardedFields() throws IOException {
        String yaml = "Usages:\n"
                + "  - name: first\n    java: First.java\n    folder: test\n    constexpr: engine->first\n"
                + "  - name: optional\n    java: Optional.java\n    folder: test\n    constexpr: engine->optional\n"
                + "    conditional_compilation: EFI_SAMPLE\n"
                + "  - name: last\n    java: Last.java\n    folder: test\n    constexpr: engine->last\n";
        TestFileCaptor captor = new TestFileCaptor();
        LiveDataProcessor processor = new LiveDataProcessor("test", fileName -> {
            if (fileName.contains("first")) {
                return new StringReader("struct_no_prefix first_s\nfloat a\nfloat RPMValue\nfloat b\nend_struct\n");
            }
            if (fileName.contains("optional")) {
                return new StringReader("struct_no_prefix optional_s\nfloat c\nend_struct\n");
            }
            return new StringReader("struct_no_prefix last_s\nfloat d\nfloat e\nend_struct\n");
        }, captor, "");
        processor.handleYaml(LiveDataProcessor.getStringObjectMap(new StringReader(yaml)), FIRMWARE);
        String sd = captor.fileCapture.get(SdCardFieldsContent.SD_CARD_OUTPUT_FILE_NAME).sb.toString();
        assertTrue(sd.endsWith("{UINT16_MAX, 1},\n{0, 1},\n{UINT16_MAX, 1},\n{2, 1},\n{4, 2},\n"
                + "#if EFI_SAMPLE\n{3, 1},\n#endif\n};\n"), sd);
    }

    @Test
    public void testTwoSections() throws IOException {
        String testYaml = "Usages:\n" +
            "  - name: wbo_channels\n" +
            "    java: TsOutputs.java\n" +
            "    folder: console/binary\n" +
            "    cppFileName: status_loop\n" +
            "    output_name: [ \"wb1\", \"wb2\" ]\n" +
            "    additional_headers: [\"wb.h\"]\n" +
            "    conditional_compilation: \"WB_THINGY\"\n" +
            "    constexpr: [\"engine->wbo1\", \"engine->wbo2\"]\n" +
            "#  output_channels always goes first at least because it has protocol version at well-known offset\n" +
            "  - name: output_channels\n" +
            "    java: TsOutputs.java\n" +
            "    folder: console/binary\n" +
            "    cppFileName: status_loop\n" +
            "    constexpr: \"engine->outputChannels\"\n" +
            "  - name: zutput_channels2\n" +
            "    java: TsOutputs.java\n" +
            "    folder: console/binary\n" +
            "    cppFileName: status_loop\n" +
            "    constexpr: \"engine->zutputChannels\"\n" +
            "";


        List<LinkedHashMap> data = LiveDataProcessor.getStringObjectMap(new StringReader(testYaml));

        TestFileCaptor captor = new TestFileCaptor();
        String destinationFolder = "./";
        LiveDataProcessor liveDataProcessor = new LiveDataProcessor("test", new ReaderProvider() {
            @Override
            public Reader read(String fileName) {
                System.out.println("read " + fileName);
                if (fileName.contains("zutput_channels2")) {
                    return new StringReader("struct_no_prefix output_state_s\n" +
                        "\tuint16_t zoooTC;Temature;\"C\", 1, 0, 500, 1000, 0\n" +
                        "end_struct");
                } else if (fileName.contains("output_channels")) {
                    return new StringReader("struct_no_prefix output_state_s\n" +
                        "\tuint16_t oootempC;Temperature;\"C\", 1, 0, 500, 1000, 0\n" +
                        "\tuint16_t oooesr;ESR;\"ohm\", 1, 0, 0, 10000, 0\n" +
                        "\tstruct LuaAdjustments\n" +
                        "\t\tfloat fuelMult;Lua: Fuel mult;\n" +
                        "\n" +
                        "\t\tbit clutchUpState\n" +
                        "\t\tbit brakePedalState\n" +
                        "\t\tbit disableDecelerationFuelCutOff\n" +
                        "\t\tbit torqueReductionState\n" +
                        "\tend_struct\n" +
                        "LuaAdjustments lua\n" +
                        "end_struct");
                } else {
                    return new StringReader("struct_no_prefix wideband_state_s\n" +
                        "\tuint16_t tempC;WBO: Temperature;\"C\", 1, 0, 500, 1000, 0, \"cate\"\n" +
                        "bit bitName1\n" +
                        "bit bitName2\n" +
                        "\tuint16_t esr;WBO: ESR;\"ohm\", 1, 0, 0, 10000, 0\n" +
                        "end_struct");

                }
            }
        }, captor, destinationFolder);
        liveDataProcessor.handleYaml(data, FIRMWARE);
        assertEquals(14, captor.fileCapture.size());

        captor.assertOutput("wb1tempC = scalar, U16, 0, \"C\", 1, 0\n" +
            "wb1bitName1 = bits, U08, 4, [0:0]\n" +
            "wb1bitName2 = bits, U08, 4, [1:1]\n" +
            "wb1esr = scalar, U16, 8, \"ohm\", 1, 0\n" +
            "; total TS size = 12\n" +
            "wb2tempC = scalar, U16, 12, \"C\", 1, 0\n" +
            "wb2bitName1 = bits, U08, 16, [0:0]\n" +
            "wb2bitName2 = bits, U08, 16, [1:1]\n" +
            "wb2esr = scalar, U16, 20, \"ohm\", 1, 0\n" +
            "; total TS size = 24\n" +
            "oootempC = scalar, U16, 24, \"C\", 1, 0\n" +
            "oooesr = scalar, U16, 26, \"ohm\", 1, 0\n" +
            "lua_fuelMult = scalar, F32, 28, \"\", 1, 0\n" +
            "lua_clutchUpState = bits, U08, 32, [0:0]\n" +
            "lua_brakePedalState = bits, U08, 32, [1:1]\n" +
            "lua_disableDecelerationFuelCutOff = bits, U08, 32, [2:2]\n" +
            "lua_torqueReductionState = bits, U08, 32, [3:3]\n" +
            "; total TS size = 36\n" +
            "zoooTC = scalar, U16, 36, \"C\", 1, 0\n" +
            "; total TS size = 40\n" +
            "#define sdLogChannels0=\"wb1tempC\", \"wb1bitName1\", \"wb1bitName2\", \"wb1esr\", " +
            "\"wb2tempC\", \"wb2bitName1\", \"wb2bitName2\", \"wb2esr\", \"oootempC\", \"oooesr\", " +
            "\"lua_fuelMult\", \"lua_clutchUpState\", \"lua_brakePedalState\", " +
            "\"lua_disableDecelerationFuelCutOff\", \"lua_torqueReductionState\", \"zoooTC\"\n",
            liveDataProcessor.getOutputsSectionFileName());

        captor.assertOutput(
            "// generated by GetOutputValueConsumer.java\n" +
                "#include \"pch.h\"\n" +
                "#include \"board_lookup.h\"\n" +
                "#include \"value_lookup.h\"\n" +
                "#if WB_THINGY\n" +
                "#include <wb.h>\n" +
                "#endif\n" +
                "float getOutputValueByHash(const int hash) {\n" +
                "\tswitch(hash) {\n" +
                "// oootempC\n" +
                "\t\tcase 1477961803:\n" +
                "\t\t\treturn engine->outputChannels.oootempC;\n" +
                "// oooesr\n" +
                "\t\tcase 316857724:\n" +
                "\t\t\treturn engine->outputChannels.oooesr;\n" +
                "// lua.fuelMult\n" +
                "\t\tcase -1390672637:\n" +
                "\t\t\treturn engine->outputChannels.lua.fuelMult;\n" +
                "// lua.clutchUpState\n" +
                "\t\tcase -427776066:\n" +
                "\t\t\treturn engine->outputChannels.lua.clutchUpState;\n" +
                "// lua.brakePedalState\n" +
                "\t\tcase -1296201087:\n" +
                "\t\t\treturn engine->outputChannels.lua.brakePedalState;\n" +
                "// lua.disableDecelerationFuelCutOff\n" +
                "\t\tcase 1680936043:\n" +
                "\t\t\treturn engine->outputChannels.lua.disableDecelerationFuelCutOff;\n" +
                "// lua.torqueReductionState\n" +
                "\t\tcase -1605036797:\n" +
                "\t\t\treturn engine->outputChannels.lua.torqueReductionState;\n" +
                "// zoooTC\n" +
                "\t\tcase 747357955:\n" +
                "\t\t\treturn engine->zutputChannels.zoooTC;\n" +
                "#if WB_THINGY\n" +
                "// wb1tempC\n" +
                "\t\tcase 1087480456:\n" +
                "\t\t\treturn engine->wbo1.tempC;\n" +
                "// wb1bitName1\n" +
                "\t\tcase -607543232:\n" +
                "\t\t\treturn engine->wbo1.bitName1;\n" +
                "// wb1bitName2\n" +
                "\t\tcase -607543231:\n" +
                "\t\t\treturn engine->wbo1.bitName2;\n" +
                "// wb1esr\n" +
                "\t\tcase 612295801:\n" +
                "\t\t\treturn engine->wbo1.esr;\n" +
                "// wb2tempC\n" +
                "\t\tcase 1126615849:\n" +
                "\t\t\treturn engine->wbo2.tempC;\n" +
                "// wb2bitName1\n" +
                "\t\tcase 1346769217:\n" +
                "\t\t\treturn engine->wbo2.bitName1;\n" +
                "// wb2bitName2\n" +
                "\t\tcase 1346769218:\n" +
                "\t\t\treturn engine->wbo2.bitName2;\n" +
                "// wb2esr\n" +
                "\t\tcase 612331738:\n" +
                "\t\t\treturn engine->wbo2.esr;\n" +
                "#endif\n" +
                "\t}\n" +
                "\treturn static_cast<float>(EFI_ERROR_CODE);\n" +
                "}\n" +
                "float getOutputValueByName(const char *name) {\n" +
                "\tint hash = djb2lowerCase(name);\n" +
                "\treturn getOutputValueByHash(hash);\n" +
                "}\n",
            destinationFolder + LiveDataProcessor.getOutputLookupFileName());

        captor.assertOutput("entry = wb1tempC, \"wb1WBO: Temperature\", int,    \"%d\"\n" +
            "entry = wb1bitName1, \"wb1bitName1\", int,    \"%d\"\n" +
            "entry = wb1bitName2, \"wb1bitName2\", int,    \"%d\"\n" +
            "entry = wb1esr, \"wb1WBO: ESR\", int,    \"%d\"\n" +
            "entry = wb2tempC, \"wb2WBO: Temperature\", int,    \"%d\"\n" +
            "entry = wb2bitName1, \"wb2bitName1\", int,    \"%d\"\n" +
            "entry = wb2bitName2, \"wb2bitName2\", int,    \"%d\"\n" +
            "entry = wb2esr, \"wb2WBO: ESR\", int,    \"%d\"\n" +
            "entry = oootempC, \"Temperature\", int,    \"%d\"\n" +
            "entry = oooesr, \"ESR\", int,    \"%d\"\n" +
            "entry = lua_fuelMult, \"Lua: Fuel mult\", float,  \"%.3f\"\n" +
            "entry = lua_clutchUpState, \"lua_clutchUpState\", int,    \"%d\"\n" +
            "entry = lua_brakePedalState, \"lua_brakePedalState\", int,    \"%d\"\n" +
            "entry = lua_disableDecelerationFuelCutOff, \"lua_disableDecelerationFuelCutOff\", int,    \"%d\"\n" +
            "entry = lua_torqueReductionState, \"lua_torqueReductionState\", int,    \"%d\"\n" +
            "entry = zoooTC, \"Temature\", int,    \"%d\"\n", liveDataProcessor.getDataLogFileName());


        captor.assertOutput("// generated by gen_live_documentation.sh / LiveDataProcessor.java\n" +
            "decl_frag<wbo_channels_s, 0>{},\t// wb1\n" +
            "decl_frag<wbo_channels_s, 1>{},\t// wb2\n" +
            "decl_frag<output_channels_s>{},\n" +
            "decl_frag<zutput_channels2_s>{},\n", liveDataProcessor.getDataFragmentsH());

        captor.assertOutput("indicatorPanel = wbo_channels0IndicatorPanel, 2\n" +
            "\tindicator = {wb1bitName1}, \"bitName1 No\", \"bitName1 Yes\"\n" +
            "\tindicator = {wb1bitName2}, \"bitName2 No\", \"bitName2 Yes\"\n" +
            "\n" +
            "dialog = wbo_channels0Dialog, \"wbo_channels0\"\n" +
            "\tpanel = wbo_channels0IndicatorPanel\n" +
            "\tliveGraph = wbo_channels0_1_Graph, \"Graph\", South\n" +
            "\t\tgraphLine = wb1tempC\n" +
            "\t\tgraphLine = wb1esr\n" +
            "\n" +
            "indicatorPanel = wbo_channels1IndicatorPanel, 2\n" +
            "\tindicator = {wb2bitName1}, \"bitName1 No\", \"bitName1 Yes\"\n" +
            "\tindicator = {wb2bitName2}, \"bitName2 No\", \"bitName2 Yes\"\n" +
            "\n" +
            "dialog = wbo_channels1Dialog, \"wbo_channels1\"\n" +
            "\tpanel = wbo_channels1IndicatorPanel\n" +
            "\tliveGraph = wbo_channels1_1_Graph, \"Graph\", South\n" +
            "\t\tgraphLine = wb2tempC\n" +
            "\t\tgraphLine = wb2esr\n" +
            "\n" +
            "indicatorPanel = output_channelsIndicatorPanel, 2\n" +
            "\tindicator = {lua_clutchUpState}, \"clutchUpState No\", \"clutchUpState Yes\"\n" +
            "\tindicator = {lua_brakePedalState}, \"brakePedalState No\", \"brakePedalState Yes\"\n" +
            "\tindicator = {lua_disableDecelerationFuelCutOff}, \"disableDecelerationFuelCutOff No\", \"disableDecelerationFuelCutOff Yes\"\n" +
            "\tindicator = {lua_torqueReductionState}, \"torqueReductionState No\", \"torqueReductionState Yes\"\n" +
            "\n" +
            "dialog = output_channelsDialog, \"output_channels\"\n" +
            "\tpanel = output_channelsIndicatorPanel\n" +
            "\tliveGraph = output_channels_1_Graph, \"Graph\", South\n" +
            "\t\tgraphLine = oootempC\n" +
            "\t\tgraphLine = oooesr\n" +
            "\t\tgraphLine = lua_fuelMult\n" +
            "\n" +
            "\n" +
            "dialog = zutput_channels2Dialog, \"zutput_channels2\"\n" +
            "\tliveGraph = zutput_channels2_1_Graph, \"Graph\", South\n" +
            "\t\tgraphLine = zoooTC\n" +
            "\n", liveDataProcessor.getLiveDataIniFileName());

        captor.assertOutput("\t\t\tsubMenu = wbo_channels0Dialog, \"wbo_channels0\"\n" +
            "\t\t\tsubMenu = wbo_channels1Dialog, \"wbo_channels1\"\n" +
            "\t\t\tsubMenu = output_channelsDialog, \"output_channels\"\n" +
            "\t\t\tsubMenu = zutput_channels2Dialog, \"zutput_channels2\"\n", liveDataProcessor.getFancyMenuIni());

        captor.assertOutput("\tgaugeCategory = \"cate\"\n" +
                "wb1tempCGauge = wb1tempC,\"wb1 WBO: Temperature\", \"C\", 500.0,1000.0, 500.0,1000.0, 500.0,1000.0, 0,0\n" +
                "wb2tempCGauge = wb2tempC,\"wb2 WBO: Temperature\", \"C\", 500.0,1000.0, 500.0,1000.0, 500.0,1000.0, 0,0\n",
            liveDataProcessor.getGauges());

        captor.assertOutput("// generated by class com.rusefi.output.SdCardFieldsContent\n" +
                "#pragma once\n" +
                "#include \"board_lookup.h\"\n" +
                "#if WB_THINGY\n" +
                "#include <wb.h>\n" +
                "#endif\n" +
                "static LOG_FIELD_CONSTNESS_SPECIFIER_STORAGE MLG::Entries::Field fields[] = {\n" +
                "\t{MLG_SOURCE(packedTime), GAUGE_NAME_TIME, \"sec\", 3},\n" +
                "\t{MLG_SOURCE(engine->outputChannels.oootempC), \"Temperature\", \"C\", 0},\n" +
                "\t{MLG_SOURCE(engine->outputChannels.oooesr), \"ESR\", \"ohm\", 0},\n" +
                "\t{MLG_SOURCE(engine->outputChannels.lua.fuelMult), \"Lua: Fuel mult\", \"\", 0},\n" +
                "\t{MLG_SOURCE(engine->outputChannels), 8, 0, \"lua.clutchUpState\", \"\"},\n" +
                "\t{MLG_SOURCE(engine->outputChannels), 8, 1, \"lua.brakePedalState\", \"\"},\n" +
                "\t{MLG_SOURCE(engine->outputChannels), 8, 2, \"lua.disableDecelerationFuelCutOff\", \"\"},\n" +
                "\t{MLG_SOURCE(engine->outputChannels), 8, 3, \"lua.torqueReductionState\", \"\"},\n" +
                "\t{MLG_SOURCE(engine->zutputChannels.zoooTC), \"Temature\", \"C\", 0},\n" +
                "#if WB_THINGY\n" +
                "\t{MLG_SOURCE(engine->wbo1.tempC), \"wb1WBO: Temperature\", \"C\", 0, \"cate\"},\n" +
                "\t{MLG_SOURCE(engine->wbo1), 4, 0, \"wb1bitName1\", \"\"},\n" +
                "\t{MLG_SOURCE(engine->wbo1), 4, 1, \"wb1bitName2\", \"\"},\n" +
                "\t{MLG_SOURCE(engine->wbo1.esr), \"wb1WBO: ESR\", \"ohm\", 0},\n" +
                "\t{MLG_SOURCE(engine->wbo2.tempC), \"wb2WBO: Temperature\", \"C\", 0, \"cate\"},\n" +
                "\t{MLG_SOURCE(engine->wbo2), 4, 0, \"wb2bitName1\", \"\"},\n" +
                "\t{MLG_SOURCE(engine->wbo2), 4, 1, \"wb2bitName2\", \"\"},\n" +
                "\t{MLG_SOURCE(engine->wbo2.esr), \"wb2WBO: ESR\", \"ohm\", 0},\n" +
                "#endif\n" +
                "};\n" +
                "static_assert(16 <= SD_LOGGING_FIELD_MASK_SIZE * 8, \"SD logging mask capacity exceeded\");\n" +
                "static constexpr uint32_t sdLoggingSchemaId = 1930444478;\n" +
                "static constexpr SdLoggingRange sdLoggingRanges[] = { {UINT16_MAX, 1},\n" +
                "{8, 8},\n" +
                "#if WB_THINGY\n{0, 8},\n#endif\n};\n",
            destinationFolder + SdCardFieldsContent.SD_CARD_OUTPUT_FILE_NAME);

        captor.assertOutput("// generated by gen_live_documentation.sh / LiveDataProcessor.java\n" +
            "#pragma once\n" +
            "\n" +
            "// this generated C header is mostly used as input for java code generation\n" +
            "typedef enum {\n" +
            "LDS_wbo_channels0,\n" +
            "LDS_wbo_channels1,\n" +
            "LDS_output_channels,\n" +
            "LDS_zutput_channels2,\n" +
            "} live_data_e;\n" +
            "#define WBO_CHANNELS_BASE_ADDRESS 0\n" +
            "#define OUTPUT_CHANNELS_BASE_ADDRESS 24\n" +
            "#define ZUTPUT_CHANNELS2_BASE_ADDRESS 36\n", liveDataProcessor.getEnumContentFileName());
    }
}
