package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Which changes of the tune keep the collected data. */
class VeTuneChangeTest {
    private static final List<String> VE = Collections.singletonList("veTable");
    /** A byte no field uses. */
    private static final int SPARE = 63;

    private static IniFileModel ini() throws IniParsingException {
        String text = "signature = \"test\"\n"
            + "[Constants]\npage = 1\n"
            + "veLoadBins = array, U08, 0, [4], \"kPa\", 1, 0, 0, 250, 0\n"
            + "veTable = array, U08, 4, [4x4], \"%\", 1, 0, 0, 250, 0\n"
            + "ignitionTable = array, S08, 20, [4x4], \"deg\", 1, 0, -20, 60, 0\n"
            + "idleRpmPid_pFactor = scalar, F32, 36, \"\", 1, 0, 0, 10, 3\n"
            + "etbBiasBins = array, U08, 40, [4], \"%\", 1, 0, 0, 100, 0\n"
            + "fuelAlgorithm = bits, U08, 44, [0:1], \"Speed Density\", \"Alpha-N\", \"MAF\", \"Lua\"\n"
            + "fan1PwmEnabled = bits, U08, 44, [2:2], \"no\", \"yes\"\n"
            + "injectionPins1 = scalar, U08, 45, \"\", 1, 0, 0, 255, 0\n"
            + "idleVeTable = array, U08, 46, [4], \"%\", 1, 0, 0, 250, 0\n"
            + "vehicleName = string, ASCII, 50, 8\n"
            + "luaScript = string, ASCII, 58, 4\n"
            + "fanOnTemperature = scalar, U08, 62, \"C\", 1, 0, 0, 150, 0\n";
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getSignature()).thenReturn("test");
        return IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))), "", meta);
    }

    private static ConfigurationImage image() {
        byte[] bytes = new byte[64];
        for (int i = 0; i < 4; i++) {
            bytes[i] = (byte) (30 + 20 * i);
        }
        Arrays.fill(bytes, 4, 20, (byte) 50);
        return new ConfigurationImage(bytes, ByteOrder.LITTLE_ENDIAN);
    }

    private static VeTuneChange change(int offset, int value) throws IniParsingException {
        ConfigurationImage before = image();
        ConfigurationImage after = before.clone();
        after.getContent()[offset] = (byte) value;
        return VeTuneChange.of(ini(), VE, before, after);
    }

    @Test
    void settingsThatCannotChangeTheMeasurementKeepTheData() throws IniParsingException {
        assertFalse(VeTuneChange.of(ini(), VE, image(), image()).any());
        assertEquals(Collections.singletonList("ignition timing"), change(25, 12).keptGroups);
        assertNull(change(25, 12).clearedBy);
        assertEquals(Collections.singletonList("idle control"), change(37, 1).keptGroups);
        assertEquals(Collections.singletonList("electronic throttle"), change(41, 9).keptGroups);
        assertEquals(Collections.singletonList("names"), change(51, 'x').keptGroups);
        assertEquals(Collections.singletonList("Lua"), change(59, 'y').keptGroups);
        assertEquals(Collections.singletonList("fans"), change(62, 95).keptGroups);
        // A bit that shares its byte with the fuel algorithm: only that bit counts.
        VeTuneChange fan = change(44, 4);
        assertNull(fan.clearedBy);
        assertEquals(Collections.singletonList("fans"), fan.keptGroups);
        // Bytes no field describes are not used.
        assertFalse(change(SPARE, 7).any());
    }

    @Test
    void veCellsAreForTheCallerAndAnythingElseClears() throws IniParsingException {
        VeTuneChange ve = change(9, 55);
        assertTrue(ve.veChanged);
        assertNull(ve.clearedBy);
        assertEquals("veLoadBins", change(1, 45).clearedField);
        // The screen names a setting only in the words of Tuning's dialogs, which this INI has none of.
        assertEquals(VeTuneChange.A_SETTING, change(1, 45).clearedBy);
        assertEquals("fuelAlgorithm", change(44, 1).clearedField);
        assertEquals("injectionPins1", change(45, 3).clearedField, "injector outputs are not in the keep list");
        assertEquals("idleVeTable", change(46, 40).clearedField, "idle VE is fuel, not idle control");
        ConfigurationImage longer = new ConfigurationImage(new byte[65], ByteOrder.LITTLE_ENDIAN);
        assertEquals("the size of the tune", VeTuneChange.of(ini(), VE, image(), longer).clearedBy);
        // The first clearing setting is named, also next to a kept one.
        ConfigurationImage after = image();
        after.getContent()[25] = 3;
        after.getContent()[1] = 45;
        VeTuneChange both = VeTuneChange.of(ini(), VE, image(), after);
        assertEquals("veLoadBins", both.clearedField);
    }

    @Test
    void theKeepListLeavesFuelOutputsAndFuelTablesOut() {
        for (String name : new String[]{"idleVeTable", "idleVeLoadBins", "ignitionPins1", "injectionPins1",
                "fancyAcr", "fuelPumpPin", "ltft_correctionEnabled", "veLoadBins", "lambdaTable", "injector_flow",
                "cylinderBankSelect1", "canWbo1_type", "useMetricOnInterface", "isTuningDetectorEnabled",
                "accelEnrichmentMode", "fuelClosedLoopCorrectionEnabled"}) {
            assertNull(VeTuneChange.group(name), name);
        }
        assertEquals("ignition timing", VeTuneChange.group("ignitionTable"));
        assertEquals("ignition timing", VeTuneChange.group("timing_offset_cylinder2"));
        assertEquals("idle control", VeTuneChange.group("idle_solenoidPin"));
        // Outputs that may drive a valve in the intake or exhaust change what the VE needs.
        for (String name : new String[]{"gppwm1_table", "gppwm4_pin", "gppwm2_loadBins", "luaOutputPins3",
                "rpmSoftLimitFuelAdded", "launchRpm", "canBaudRate", "lambdaLoadBins", "knockFuelTrim",
                "knockFuelTrimAggression"}) {
            assertNull(VeTuneChange.group(name), name);
        }
        assertEquals("outputs", VeTuneChange.group("tachOutputPin"));
        assertEquals("Lua", VeTuneChange.group("luaScript"));
        // Settings that act only through cuts, retard or a gated trim keep the data.
        assertEquals("rev limit", VeTuneChange.group("rpmHardLimit"));
        assertEquals("rev limit", VeTuneChange.group("rpmHardLimitHyst"));
        assertEquals("torque reduction", VeTuneChange.group("torqueReductionIgnitionCutTable"));
        assertEquals("knock", VeTuneChange.group("knockRetardAggression"));
        assertEquals("knock", VeTuneChange.group("knockGains1_table"));
        assertEquals("knock", VeTuneChange.group("knockBankCyl2"));
    }

    /** Fields of the owner's Tuning changes, a fuel setting, and the settings that fix what the VE cells mean. */
    private static IniFileModel ownersIni(boolean reportsTarget) throws IniParsingException {
        String text = "signature = \"test\"\n"
            + "[Constants]\npage = 1\n"
            + "veLoadBins = array, U08, 0, [4], \"kPa\", 1, 0, 0, 250, 0\n"
            + "veTable = array, U08, 4, [4x4], \"%\", 1, 0, 0, 250, 0\n"
            + "lambdaTable = array, U08, 20, [4x4], \"lambda\", 0.01, 0, 0, 2, 2\n"
            + "cltIdleCorrTable = array, U08, 36, [4], \"%\", 1, 0, 0, 100, 0\n"
            + "forceO2Heating = bits, U08, 40, [0:0], \"no\", \"yes\"\n"
            + "afrExpAverageAlpha = scalar, F32, 44, \"\", 1, 0, 0, 1, 4\n"
            + "injector_flow = scalar, F32, 48, \"cc/min\", 1, 0, 0, 5000, 1\n"
            + "fuelAlgorithm = bits, U08, 52, [0:1], \"Speed Density\", \"Alpha-N\", \"MAF\", \"Lua\"\n"
            + "veOverrideMode = bits, U08, 53, [0:1], \"None\", \"MAP\", \"TPS\", \"INVALID\"\n"
            + "cltIdleRpm = array, U08, 54, [2], \"RPM\", 20, 0, 0, 5000, 0\n"
            + "useSeparateVeForIdle = bits, U08, 56, [0:0], \"disabled\", \"enabled\"\n"
            + "idleVeOverrideMode = bits, U08, 57, [0:1], \"None\", \"MAP\", \"TPS\", \"INVALID\"\n"
            + (reportsTarget ? "[OutputChannels]\ntargetLambda = scalar, U16, 934, \"\", 1.0E-4, 0\n" : "");
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getSignature()).thenReturn("test");
        return IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))), "", meta);
    }

    private static VeTuneChange ownersChange(boolean reportsTarget, int offset, int value) throws IniParsingException {
        ConfigurationImage before = image();
        ConfigurationImage after = before.clone();
        after.getContent()[offset] = (byte) value;
        return VeTuneChange.of(ownersIni(reportsTarget), VE, Collections.singletonList("lambdaTable"),
            Collections.singletonList("veLoadBins"), before, after);
    }

    /**
     * The target table is read only where the ECU does not report its final target ({@code VeAutotune.mixtureRatio}),
     * and each collected point is against the target of its moment: with the ECU's target channel a change of the
     * table keeps the data.
     */
    @Test
    void targetTableKeepsDataWhenTheEcuReportsItsTarget() throws IniParsingException {
        VeTuneChange reported = ownersChange(true, 25, 95);
        assertNull(reported.clearedBy);
        assertEquals(Collections.singletonList("target table"), reported.keptGroups);
        VeTuneChange fallback = ownersChange(false, 25, 95);
        assertEquals("lambdaTable", fallback.clearedField, "without the ECU's target the table is what is read");
    }

    @Test
    void cltIdleTableIsIdleControl() throws IniParsingException {
        assertEquals("idle control", VeTuneChange.group("cltIdleCorrTable"));
        assertEquals("idle control", VeTuneChange.group("cltIdleCorrBins"));
        VeTuneChange change = ownersChange(true, 37, 20);
        assertNull(change.clearedBy);
        assertEquals(Collections.singletonList("idle control"), change.keptGroups);
    }

    /**
     * Only the coolant idle POSITION table keeps the data: the coolant idle target RPM moves where the ECU idles, and
     * with a separate idle VE table that moves which points it fuels from that table. The idle fields that kept the
     * data before stay as they are.
     */
    @Test
    void theCoolantIdleTargetRpmClearsTheData() throws IniParsingException {
        assertNull(VeTuneChange.group("cltIdleRpm"));
        assertNull(VeTuneChange.group("cltIdleRpmBins"));
        assertEquals("cltIdleRpm", ownersChange(true, 54, 30).clearedField);
        assertEquals("idle control", VeTuneChange.group("idlePidRpmUpperLimit"));
        assertEquals("idle control", VeTuneChange.group("idleRpmPid_pFactor"));
        assertEquals("idle control", VeTuneChange.group("idlePositionSensor"));
    }

    /** Which VE table the ECU fuels from at idle: a structural change. */
    @Test
    void theSeparateIdleVeTableSettingsAreStructural() throws IniParsingException {
        VeTuneChange separate = ownersChange(true, 56, 1);
        assertEquals("useSeparateVeForIdle", separate.clearedField);
        assertEquals("useSeparateVeForIdle", separate.structuralField);
        VeTuneChange load = ownersChange(true, 57, 2);
        assertEquals("idleVeOverrideMode", load.structuralField);
    }

    /**
     * "Force O2 sensor heating" acts only before the engine runs (engine.cpp heaterControlEnabled), and the smoothing
     * factor only on the smoothed lambda channels (ego.cpp, AemXSeriesLambda.cpp), which live tuning does not read.
     */
    @Test
    void o2HeatingAndSmoothingKeepData() throws IniParsingException {
        VeTuneChange heating = ownersChange(true, 40, 1);
        assertNull(heating.clearedBy);
        assertEquals(Collections.singletonList("O2 sensor heating and smoothing"), heating.keptGroups);
        VeTuneChange smoothing = ownersChange(true, 47, 0x3f);
        assertNull(smoothing.clearedBy);
        assertEquals(Collections.singletonList("O2 sensor heating and smoothing"), smoothing.keptGroups);
        assertEquals("injector_flow", ownersChange(true, 51, 0x44).clearedField, "fuel still clears");
    }

    /** What the session's cells mean: the VE axes, the fuel algorithm and the VE load axis, and the tune's size. */
    @Test
    void structuralSettingsAreNamedApartFromWhatClears() throws IniParsingException {
        assertNull(ownersChange(true, 51, 0x44).structuralField, "a fuel setting is no structural change");
        assertNull(ownersChange(true, 25, 95).structuralField);
        VeTuneChange axis = ownersChange(true, 1, 45);
        assertEquals("veLoadBins", axis.structuralField);
        assertEquals(VeTuneChange.A_SETTING, axis.structuralBy);
        assertEquals("fuelAlgorithm", ownersChange(true, 52, 1).structuralField);
        assertEquals("veOverrideMode", ownersChange(true, 53, 2).structuralField);
        // A structural field after a clearing one by offset is still named.
        ConfigurationImage after = image();
        after.getContent()[51] = 0x44;
        after.getContent()[53] = 2;
        VeTuneChange both = VeTuneChange.of(ownersIni(true), VE, Collections.singletonList("lambdaTable"),
            Collections.singletonList("veLoadBins"), image(), after);
        assertEquals("injector_flow", both.clearedField);
        assertEquals("veOverrideMode", both.structuralField);
        ConfigurationImage longer = new ConfigurationImage(new byte[65], ByteOrder.LITTLE_ENDIAN);
        assertEquals("the size of the tune", VeTuneChange.of(ini(), VE, image(), longer).structuralBy);
    }
}
