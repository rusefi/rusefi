package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.EnumIniField;
import com.opensr5.ini.field.ScalarIniField;
import com.opensr5.ini.field.StringIniField;
import com.rusefi.config.FieldType;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.io.UpdateOperationCallbacks;
import com.rusefi.tune.xml.Constant;
import com.rusefi.tune.xml.Msq;
import com.rusefi.tune.xml.Page;
import org.junit.jupiter.api.Test;

import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class TuneLoadPreparationTest {
    @Test
    void pcMetadataNeverWritesToTheEcuPageImage() {
        EnumIniField labels = new EnumIniField("unitsLabels", 0, FieldType.UINT8,
            new EnumIniField.EnumKeyValueMap(Map.of(0, "F", 1, "C")), 0, 0);
        IniFileModel ini = mock(IniFileModel.class);
        when(ini.getSignature()).thenReturn("same");
        when(ini.getPcVariableNames()).thenReturn(Set.of("unitsLabels"));
        when(ini.findIniField("unitsLabels")).thenReturn(Optional.of(labels));
        IniFileMetaInfo meta = metaForMainPage(1);
        when(ini.getMetaInfo()).thenReturn(meta);
        when(ini.getByteOrder()).thenReturn(ByteOrder.LITTLE_ENDIAN);
        Msq tune = new Msq();
        tune.getVersionInfo().setSignature("same");
        Page page = new Page(0, 1);
        page.constant.add(new Constant("unitsLabels", null, "\"C\"", null));
        tune.page.add(page);
        assertArrayEquals(new byte[]{0}, TuneLoadPreparation.openOffline(tune, ini).get(0).getContent());
    }

    @Test
    void offlineOpenRejectsInvalidKnownValuesButRetainsLegacyBlankEnumBehavior() {
        EnumIniField mode = new EnumIniField("mode", 0, FieldType.UINT8,
            new EnumIniField.EnumKeyValueMap(Map.of(0, "\"Off\"", 1, "\"On\"")), 0, 0);
        IniFileModel ini = mock(IniFileModel.class);
        when(ini.getSignature()).thenReturn("same");
        when(ini.getAllIniFields()).thenReturn(Collections.singletonMap("mode", mode));
        when(ini.findIniField("mode")).thenReturn(Optional.of(mode));
        IniFileMetaInfo meta = metaForMainPage(1);
        when(ini.getMetaInfo()).thenReturn(meta);
        when(ini.getByteOrder()).thenReturn(ByteOrder.LITTLE_ENDIAN);

        Msq blankEnum = new Msq();
        blankEnum.getVersionInfo().setSignature("same");
        Page blankPage = new Page(0, 1);
        blankPage.constant.add(new Constant("mode", null, "", null));
        blankEnum.page.add(blankPage);
        Map<Integer, ConfigurationImage> opened = TuneLoadPreparation.openOffline(blankEnum, ini);
        assertEquals(0, opened.get(0).getContent()[0]);

        blankPage.constant.get(0).setValue("\"Missing\"");
        assertThrows(IllegalArgumentException.class, () -> TuneLoadPreparation.openOffline(blankEnum, ini));
    }

    @Test
    void migratesSecondaryPageLuaToItsNewSecondaryPage() {
        String script = "function onTick() end";
        IniField oldLua = new StringIniField("luaScript", 4, 32);
        oldLua.setPageIndex(0x0200);
        IniFileModel sourceIni = mock(IniFileModel.class);
        when(sourceIni.getSignature()).thenReturn("old-signature");
        when(sourceIni.getAllIniFields()).thenReturn(Collections.emptyMap());
        when(sourceIni.getSecondaryIniFields()).thenReturn(Collections.singletonMap("luaScript", oldLua));
        IniFileMetaInfo sourceMeta = mock(IniFileMetaInfo.class);
        when(sourceMeta.getnPages()).thenReturn(2);
        when(sourceMeta.getPageIdentifier(0)).thenReturn(0);
        when(sourceMeta.getPageIdentifier(1)).thenReturn(0x0200);
        when(sourceMeta.getPageSize(0)).thenReturn(64);
        when(sourceMeta.getPageSize(1)).thenReturn(32);
        when(sourceMeta.getBurnCommand(1)).thenReturn("B");
        when(sourceIni.getMetaInfo()).thenReturn(sourceMeta);

        StringIniField targetLua = new StringIniField("luaScript", 0, 32);
        targetLua.setPageIndex(0x0400);
        IniFileModel targetIni = mock(IniFileModel.class);
        when(targetIni.getSignature()).thenReturn("new-signature");
        when(targetIni.getAllIniFields()).thenReturn(Collections.emptyMap());
        when(targetIni.getSecondaryIniFields()).thenReturn(Collections.singletonMap("luaScript", targetLua));
        when(targetIni.findIniField(anyString())).thenAnswer(invocation ->
            "luaScript".equalsIgnoreCase(invocation.getArgument(0))
                ? Optional.of(targetLua) : Optional.empty());
        when(targetIni.getByteOrder()).thenReturn(ByteOrder.LITTLE_ENDIAN);
        IniFileMetaInfo meta = metaForTwoPages(64, 32, 0x0400);
        when(meta.getBurnCommand(1)).thenReturn("B");
        when(targetIni.getMetaInfo()).thenReturn(meta);

        Msq oldTune = new Msq();
        oldTune.getVersionInfo().setSignature("old-signature");
        Page oldSecondary = new Page(1, 32);
        oldSecondary.constant.add(new Constant("luaScript", null, script, null));
        oldTune.page.add(oldSecondary);
        ConfigurationImage main = new ConfigurationImage(64, ByteOrder.LITTLE_ENDIAN);
        Arrays.fill(main.getContent(), (byte) 0x5a);
        ConfigurationImage secondary = new ConfigurationImage(32, ByteOrder.LITTLE_ENDIAN);

        TuneLoadPreparation prepared = TuneLoadPreparation.prepare(
            oldTune, sourceIni, targetIni,
            Map.of(0, main, 0x0400, secondary),
            UpdateOperationCallbacks.DUMMY);

        assertArrayEquals(main.getContent(), prepared.incoming.get(0).getContent());
        assertEquals(script, ConfigurationImageGetterSetter.getStringValue(targetLua, prepared.incoming.get(0x0400)));
        assertTrue(prepared.warnings.stream().noneMatch(warning -> warning.contains("luaScript")));

        for (String invalid : new String[]{"non-ASCII \u00e9", "embedded\u0000NUL"}) {
            oldSecondary.constant.get(0).setValue(invalid);
            TuneLoadPreparation rejected = TuneLoadPreparation.prepare(
                oldTune, sourceIni, targetIni,
                Map.of(0, main, 0x0400, secondary),
                UpdateOperationCallbacks.DUMMY);
            assertArrayEquals(secondary.getContent(), rejected.incoming.get(0x0400).getContent());
            assertTrue(rejected.warnings.stream().anyMatch(warning -> warning.contains("NUL-free ASCII")));
        }
        oldSecondary.constant.get(0).setValue(script);
        oldTune.getVersionInfo().setSignature("wrong-signature");
        TuneLoadPreparation wrongSource = TuneLoadPreparation.prepare(oldTune, sourceIni, targetIni,
            Map.of(0, main, 0x0400, secondary), UpdateOperationCallbacks.DUMMY);
        assertArrayEquals(secondary.getContent(), wrongSource.incoming.get(0x0400).getContent());
        assertTrue(wrongSource.warnings.stream().anyMatch(warning -> warning.contains("does not match")));
    }

    // https://github.com/rusefi/rusefi/issues/10741: a working tune failed to open offline because
    // these benign values were hard-rejected. They must now open cleanly.
    @Test
    void offlineOpenAcceptsEnumValueWithRepeatedPlaceholderLabel() {
        // $can_wbo_re_hwidx_list fills a 4-bit field with 8 real "Idx N" entries padded by eight
        // identical "INVALID" placeholders; a saved tune of an unused remap reads back as "INVALID".
        Map<Integer, String> values = new LinkedHashMap<>();
        for (int ordinal = 0; ordinal < 8; ordinal++) {
            values.put(ordinal, "Idx " + ordinal);
        }
        for (int ordinal = 8; ordinal < 16; ordinal++) {
            values.put(ordinal, "INVALID");
        }
        EnumIniField hwIndex = new EnumIniField("canWbo1_reHwidx", 0, FieldType.UINT8,
            new EnumIniField.EnumKeyValueMap(values), 0, 3);
        IniFileModel ini = singleFieldIni(hwIndex);

        Msq tune = signedTune();
        Page page = new Page(0, 1);
        page.constant.add(new Constant("canWbo1_reHwidx", null, "\"INVALID\"", null));
        tune.page.add(page);

        Map<Integer, ConfigurationImage> opened = TuneLoadPreparation.openOffline(tune, ini);
        // the first "INVALID" ordinal (8) is selected, matching ConfigurationImageGetterSetter.findEnumOrdinal
        assertEquals(8, opened.get(0).getContent()[0] & 0xff);
    }

    @Test
    void offlineOpenAcceptsEmptyUnitsAgainstExpressionUnits() {
        // lambdaTable's ini units are the expression {useLambdaOnInterface ? "lambda" : "afr"}; a tune
        // saved without units for that table must still open - the stored raw value is unambiguous.
        ArrayIniField lambdaTable = new ArrayIniField("lambdaTable", 0, FieldType.UINT8, 1, 1,
            "{useLambdaOnInterface ? \"lambda\" : \"afr\"}", 1.0, "0", "255", "1");
        IniFileModel ini = singleFieldIni(lambdaTable);

        Msq tune = signedTune();
        Page page = new Page(0, 1);
        page.constant.add(new Constant("lambdaTable", "", "0.9", "1", "1", "1"));
        tune.page.add(page);

        Map<Integer, ConfigurationImage> opened = TuneLoadPreparation.openOffline(tune, ini);
        assertEquals(1, opened.get(0).getContent()[0] & 0xff);
    }

    // https://github.com/rusefi/rusefi/issues/10741: tunes saved by TunerStudio with the AFR display
    // must open offline - lambdaTable's scale is recognised from its values, not from its units.
    @Test
    void offlineOpenAcceptsTunerStudioAfrTableAgainstExpressionScale() {
        // TunerStudio evaluates { useLambdaOnInterface ? 1/147 : 1/10 } before saving, so an AFR
        // display stores 14.7 and spells the units without braces or quotes.
        ArrayIniField lambdaTable = new ArrayIniField("lambdaTable", 0, FieldType.UINT8, 2, 1,
            "{useLambdaOnInterface ? \"lambda\" : \"afr\"}", 1.0 / 147, "0", "25", "1",
            "{ useLambdaOnInterface ? 1/147 : 1/10 }");
        IniFileModel ini = singleFieldIni(lambdaTable, 2);

        Msq tune = signedTune();
        Page page = new Page(0, 2);
        // a zero cell is legal on the AFR display and must not flip the table to the lambda scale
        page.constant.add(new Constant("lambdaTable", "useLambdaOnInterface ? lambda : afr", "14.7 0.0", "1", "1", "2"));
        tune.page.add(page);

        byte[] opened = TuneLoadPreparation.openOffline(tune, ini).get(0).getContent();
        assertEquals(147, opened[0] & 0xff);
        assertEquals(0, opened[1] & 0xff);
    }

    @Test
    void offlineOpenAcceptsAfrTableAgainstLegacyConditionalIni() {
        // Before useLambdaOnInterface the ini declared lambdaTable twice under #if LAMBDA / #else;
        // the reader keeps the "lambda" declaration, while TunerStudio saved the "afr" one.
        ArrayIniField lambdaTable = new ArrayIniField("lambdaTable", 0, FieldType.UINT8, 1, 1,
            "lambda", 1.0 / 147, "0.6", "1.5", "2");
        IniFileModel ini = singleFieldIni(lambdaTable);

        Msq tune = signedTune();
        Page page = new Page(0, 1);
        page.constant.add(new Constant("lambdaTable", "afr", "12.5", "1", "1", "1"));
        tune.page.add(page);

        assertEquals(125, TuneLoadPreparation.openOffline(tune, ini).get(0).getContent()[0] & 0xff);
    }

    @Test
    void offlineOpenKeepsLambdaScaledTableWhateverItsUnitsSay() {
        // the Console saves lambda-scaled cells even for a tune set to the AFR display
        ArrayIniField lambdaTable = new ArrayIniField("lambdaTable", 0, FieldType.UINT8, 1, 1,
            "lambda", 1.0 / 147, "0.6", "1.5", "2");
        IniFileModel ini = singleFieldIni(lambdaTable);

        Msq tune = signedTune();
        Page page = new Page(0, 1);
        page.constant.add(new Constant("lambdaTable", "afr", "0.85", "2", "1", "1"));
        tune.page.add(page);

        assertEquals(125, TuneLoadPreparation.openOffline(tune, ini).get(0).getContent()[0] & 0xff);
    }

    // https://github.com/rusefi/rusefi/issues/10741, TDB coverage of the CURRENT defect: TunerStudio
    // saves a value in the tune's active display units, here Fahrenheit, while it is applied with the
    // first (metric) branch of the ini scale and translate expressions.
    @Test
    void offlineOpenReadsTunerStudioImperialTemperatureAsCelsius() {
        IniFileModel ini = imperialTemperatureIni();

        // as saved by TunerStudio 3.3.01 for a 60 C threshold
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
            () -> TuneLoadPreparation.openOffline(imperialTune("139.999986"), ini));
        assertEquals("Invalid offline tune value for stft_minClt: value is out of range", e.getMessage());

        // a Fahrenheit value that fits the byte is stored as that many degrees Celsius: 100 F should be 38
        byte[] opened = TuneLoadPreparation.openOffline(imperialTune("100.0"), ini).get(0).getContent();
        assertEquals(100, opened[0]);
    }

    private static Msq imperialTune(String minCltFahrenheit) {
        Msq tune = signedTune();
        Page page = new Page(0, 8);
        page.constant.add(new Constant("stft_minClt", "F", minCltFahrenheit, "0"));
        page.constant.add(new Constant("useMetricOnInterface", null, "\"Imperial\"", null));
        tune.page.add(page);
        return tune;
    }

    private static IniFileModel imperialTemperatureIni() {
        // ini lines of rusEFI main.2026.05.24.nano, offsets moved into an 8 byte page
        IniField minClt = ScalarIniField.parse(new LinkedList<>(Arrays.asList(IniFileReaderUtil.splitTokens(
            "stft_minClt = scalar, S08, 0, {bitStringValue(unitsLabels, useMetricOnInterface)},"
                + " {useMetricOnInterface ? 1 : 1.8}, {useMetricOnInterface ? 0 : 17.77777},"
                + " {useMetricOnInterface ? -20 : -4}, {useMetricOnInterface ? 100 : 212}, 0"))));
        // useMetricOnInterface = bits, U32, 12, [1:1], "Imperial", "Metric"
        Map<Integer, String> displayUnits = new LinkedHashMap<>();
        displayUnits.put(0, "Imperial");
        displayUnits.put(1, "Metric");
        IniField metric = new EnumIniField("useMetricOnInterface", 4, FieldType.INT,
            new EnumIniField.EnumKeyValueMap(displayUnits), 1, 0);
        Map<String, IniField> fields = new LinkedHashMap<>();
        fields.put(minClt.getName(), minClt);
        fields.put(metric.getName(), metric);

        IniFileMetaInfo meta = metaForMainPage(8);
        IniFileModel ini = mock(IniFileModel.class);
        when(ini.getSignature()).thenReturn("same");
        when(ini.getPcVariableNames()).thenReturn(Collections.emptySet());
        when(ini.getAllIniFields()).thenReturn(fields);
        when(ini.findIniField(anyString())).thenAnswer(invocation ->
            Optional.ofNullable(fields.get(invocation.<String>getArgument(0))));
        when(ini.getMetaInfo()).thenReturn(meta);
        when(ini.getByteOrder()).thenReturn(ByteOrder.LITTLE_ENDIAN);
        return ini;
    }

    private static Msq signedTune() {
        Msq tune = new Msq();
        tune.getVersionInfo().setSignature("same");
        return tune;
    }

    private static IniFileModel singleFieldIni(IniField field) {
        return singleFieldIni(field, 1);
    }

    private static IniFileModel singleFieldIni(IniField field, int pageSize) {
        IniFileMetaInfo meta = metaForMainPage(pageSize);
        IniFileModel ini = mock(IniFileModel.class);
        when(ini.getSignature()).thenReturn("same");
        when(ini.getPcVariableNames()).thenReturn(Collections.emptySet());
        when(ini.getAllIniFields()).thenReturn(Collections.singletonMap(field.getName(), field));
        when(ini.findIniField(anyString())).thenAnswer(invocation ->
            field.getName().equals(invocation.getArgument(0)) ? Optional.of(field) : Optional.empty());
        when(ini.getMetaInfo()).thenReturn(meta);
        when(ini.getByteOrder()).thenReturn(ByteOrder.LITTLE_ENDIAN);
        return ini;
    }

    private static IniFileMetaInfo metaForMainPage(int pageSize) {
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(1);
        when(meta.getPageIdentifier(0)).thenReturn(0);
        when(meta.getPageSize(0)).thenReturn(pageSize);
        return meta;
    }

    private static IniFileMetaInfo metaForTwoPages(int mainSize, int secondarySize, int secondaryId) {
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(2);
        when(meta.getPageIdentifier(0)).thenReturn(0);
        when(meta.getPageIdentifier(1)).thenReturn(secondaryId);
        when(meta.getPageSize(0)).thenReturn(mainSize);
        when(meta.getPageSize(1)).thenReturn(secondarySize);
        return meta;
    }
}
