package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.ui.UIContext;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import javax.swing.SwingUtilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A small synthetic tune shaped like the hd81 INI: rear VE table (map 1, lambdaValue, Gego) follows the
 * display-unit load channel, front VE table (map 2, lambdaValue2, 100 + stftCorrection2) follows the raw kPa
 * channel, both share the target table, and the load bins scale with useMetricOnInterface (kPa or psi).
 * Tables are 5 RPM columns by 4 load rows so orientation mistakes show. {@link #limaIni} is shaped like
 * lts-26lima instead: no display channels, so every table follows a raw kPa channel.
 */
final class VeAutotuneTestModel {
    static final double[] RPM_BINS = {1000, 2000, 3000, 4000, 5000};
    static final double[] LOAD_BINS_KPA = {30, 50, 70, 90};
    static final double KPA_TO_PSI = 0.145038;
    static final double REAR_VE = 50;
    static final double FRONT_VE = 60;
    static final double TABLE_TARGET_LAMBDA = 1.0;
    static final double STOICH_AFR = 14.7;
    static final String MASTER_SIGNATURE = "rusEFI master.2026.12.15.hd81.test";
    /** A byte no INI field uses. */
    static final int SPARE_OFFSET = 140;
    static final int PAGE_SIZE = 144;
    /**
     * Steady 0.1 s frames that give a cell its full weight ({@link VeAutotune#FULL_WEIGHT}: each counts 1), so it
     * offers the whole measured change.
     */
    static final int FULL_FRAMES = (int) VeAutotune.FULL_WEIGHT;
    /** TS page identifier of the learned trims, as on hd81. */
    static final int LTFT_PAGE = 0x0200;
    /** Bytes of the trim page: both banks, F32, the VE tables' shape. */
    static final int LTFT_PAGE_SIZE = 2 * 4 * 20;
    /** ltft_correctionEnabled in byte 139. */
    private static final int LTFT_CORRECTION_BIT = 4;

    private static final String LOAD_SCALE =
        "{!(veOverrideMode == 1 || (veOverrideMode == 0 && fuelAlgorithm == 0)) || useMetricOnInterface ? 1 : 0.145038}";
    private static final String AFR_LOAD_SCALE =
        "{!(afrOverrideMode == 1 || (afrOverrideMode == 0 && fuelAlgorithm == 0)) || useMetricOnInterface ? 1 : 0.145038}";

    private static final String WBO_TYPES = "\"RusEFI\", \"AEM X-series\", \"Disabled/Analog\", \"INVALID\"";
    /** enableAemXSeries in byte 136. */
    private static final int CAN_WIDEBAND_BIT = 8;

    private VeAutotuneTestModel() {
    }

    static IniFileModel ini() throws IniParsingException {
        return ini(MASTER_SIGNATURE, true);
    }

    /** {@link #ini()} whose rear map names a table the INI does not have. */
    static IniFileModel brokenIni() throws IniParsingException {
        return ini(MASTER_SIGNATURE, true, "{ Gego }",
            "veAnalyzeMap = noSuchTable, veAnalyzeTargetTableTbl, veAnalyzeAfrLambda1, egoCorrectionForVeAnalyze, { 1 }\n");
    }

    /** Like lts-26lima: both VE tables and the target table follow the raw load channels. */
    static IniFileModel limaIni() throws IniParsingException {
        return ini("rusEFI lts-26lima.2026.10.01.hd81.test", false);
    }

    /**
     * [tag:ve_lean_rescue] Like {@link #ini()} with the closed-loop state and the launch flag the hd81 INIs declare,
     * which the rich-only trim clear needs; frames of {@link #rescueFrame} carry them.
     */
    static IniFileModel rescueIni() throws IniParsingException {
        return ini(MASTER_SIGNATURE, true, "{ Gego }", RESCUE_CHANNELS, mapsWithFilters());
    }

    /**
     * {@link #rescueIni()} with another signature, and with the tune's trim learning setting (ltft_enabled in bit 3 of
     * byte 139, off in {@link #image}) when {@code learningSetting}: the ECU then learns no trims.
     */
    static IniFileModel rescueIni(String signature, boolean learningSetting) throws IniParsingException {
        return ini(signature, true, "{ Gego }", RESCUE_CHANNELS, mapsWithFilters(),
            learningSetting ? "ltft_enabled = bits, U08, 139, [3:3], \"no\", \"yes\"\n" : "");
    }

    /**
     * {@link #ini()} with the tune's "Suspend corrections after VE edits" (isTuningDetectorEnabled in bit 0 of byte
     * 140, off in {@link #image}; {@link #tuningDetector} switches it on).
     */
    static IniFileModel tuningDetectorIni() throws IniParsingException {
        return ini(MASTER_SIGNATURE, true, "{ Gego }", "", mapsWithFilters(),
            "isTuningDetectorEnabled = bits, U08, 140, [0:0], \"no\", \"yes\"\n");
    }

    /**
     * [tag:ve_keep_armed_learns_no_trims] {@link #rescueIni()} with the settings of {@link #suspendSettingsIni()}: a tune
     * whose closed loop the setting really switches off, with the channels the rich-only trim clear needs.
     */
    static IniFileModel rescueSuspendIni() throws IniParsingException {
        return ini(MASTER_SIGNATURE, true, "{ Gego }", RESCUE_CHANNELS, mapsWithFilters(), SUSPEND_SETTINGS);
    }

    /** The byte of the keep-list setting of {@link #keptSettingIni()}: forceO2Heating in bit 7. */
    static final int KEPT_SETTING_OFFSET = 140;

    /** {@link #ini()} with one setting of {@link VeTuneChange#KEEP}: forceO2Heating, off in {@link #image}. */
    static IniFileModel keptSettingIni() throws IniParsingException {
        return ini(MASTER_SIGNATURE, true, "{ Gego }", "", mapsWithFilters(),
            "forceO2Heating = bits, U08, " + KEPT_SETTING_OFFSET + ", [7:7], \"no\", \"yes\"\n");
    }

    /** The settings of {@link #suspendSettingsIni()}. */
    private static final String SUSPEND_SETTINGS = "isTuningDetectorEnabled = bits, U08, 140, [0:0], \"no\", \"yes\"\n"
        + "fuelClosedLoopCorrectionEnabled = bits, U08, 140, [1:1], \"no\", \"yes\"\n"
        + "coastingFuelCutEnabled = bits, U08, 140, [2:2], \"no\", \"yes\"\n"
        + "accelEnrichmentMode = bits, U08, 140, [4:5], \"MS Adder\", \"Percent Adder\", \"MAP Prediction\", "
        + "\"Lua\"\n"
        + "ltft_enabled = bits, U08, 139, [3:3], \"no\", \"yes\"\n";

    /**
     * {@link #tuningDetectorIni()} with what the setting switches off: closed loop (fuelClosedLoopCorrectionEnabled, bit
     * 1 of byte 140), the overrun fuel cut (coastingFuelCutEnabled, bit 2), accel enrichment's mode
     * (accelEnrichmentMode, bits 4 and 5) and trim learning (ltft_enabled, bit 3 of byte 139); all off and "MS Adder"
     * in {@link #image}, set with {@link #suspendSettings}.
     */
    static IniFileModel suspendSettingsIni() throws IniParsingException {
        return ini(MASTER_SIGNATURE, true, "{ Gego }", "", mapsWithFilters(), SUSPEND_SETTINGS);
    }

    /** {@link #suspendSettingsIni()} whose ECU reports whether it suspends, as the hd81 INI declares the flag. */
    static IniFileModel tuningNowIni() throws IniParsingException {
        return ini(MASTER_SIGNATURE, true, "{ Gego }", "isTuningNow = bits, U32, 0, [29:29]\n", mapsWithFilters(),
            SUSPEND_SETTINGS);
    }

    /** For {@link #suspendSettingsIni()}: the detector, closed loop, overrun cut, accel enrichment mode and learning. */
    static ConfigurationImage suspendSettings(ConfigurationImage image, boolean detector, boolean closedLoop,
                                              boolean overrunCut, int accelMode, boolean learning) {
        ConfigurationImage copy = image.clone();
        byte[] content = copy.getContent();
        content[140] = (byte) ((content[140] & ~0x37) | (detector ? 1 : 0) | (closedLoop ? 2 : 0)
            | (overrunCut ? 4 : 0) | (accelMode & 3) << 4);
        content[139] = (byte) (learning ? content[139] | 8 : content[139] & ~8);
        return copy;
    }

    /** The same tune with "Suspend corrections after VE edits" on, for {@link #tuningDetectorIni()}. */
    static ConfigurationImage tuningDetector(ConfigurationImage image) {
        ConfigurationImage copy = image.clone();
        copy.getContent()[140] |= 1;
        return copy;
    }

    /** {@link #ini()} whose ECU can ask the console to read the settings page again, as the rusEFI INIs have it. */
    static IniFileModel pageRefreshIni() throws IniParsingException {
        IniFileModel ini = ini(MASTER_SIGNATURE, true, "{ Gego }",
            PAGE_REFRESH_CHANNEL + " = bits, U08, 2242, [0:0]\n",
            mapsWithFilters() + "[EventTriggers]\ntriggeredPageRefresh = 1, { " + PAGE_REFRESH_CHANNEL + " }\n");
        when(ini.getMetaInfo().getPageSize(0)).thenReturn(PAGE_SIZE);
        return ini;
    }

    /** The flag of {@link #pageRefreshIni()}: the page is read again when it goes up. */
    static final String PAGE_REFRESH_CHANNEL = "tunePageRefresh";

    /** Closed loop correcting, no launch. */
    static final String RESCUE_CHANNELS = "stftCorrectionState = bits, U08, 1380, [0:3], \"Enabled\", \"Settings\", "
        + "\"Tuning\", \"RPM\", \"Cranking Delay\", \"Clt\", \"AFR out of range\", \"DFCO\", \"TPS Accel\", "
        + "\"Fuel Cut\", \"Launch\", \"INVALID\", \"INVALID\", \"INVALID\", \"INVALID\", \"INVALID\"\n"
        + "isLaunchCondition = bits, U08, 1381, [0:0]\n";

    /** {@link #frame} with closed loop correcting and no launch, for {@link #rescueIni}. */
    static Map<String, Double> rescueFrame(double rpm, double loadKpa, double rearLambda, double frontLambda) {
        Map<String, Double> frame = frame(true, rpm, loadKpa, rearLambda, frontLambda);
        frame.put("stftCorrectionState", 0.0);
        frame.put("isLaunchCondition", 0.0);
        return frame;
    }

    private static String mapsWithFilters() {
        return "veAnalyzeMap = veTableTbl, veAnalyzeTargetTableTbl, veAnalyzeAfrLambda1, egoCorrectionForVeAnalyze, { 1 }\n"
            + "lambdaTargetTables = veAnalyzeTargetTableTbl, afrTSCustom\n"
            + filters()
            + "veAnalyzeMap = ve2TableTbl, veAnalyzeTargetTableTbl, veAnalyzeAfrLambda2, egoCorrectionForVeAnalyze2, { 1 }\n"
            + filters();
    }

    /** {@link #ini()} with the trim tables shifted by 1 % (an INI translation). */
    static IniFileModel translatedTrimsIni() throws IniParsingException {
        return ini(MASTER_SIGNATURE, true, "{ Gego }", "", "veAnalyzeMap = veTableTbl, veAnalyzeTargetTableTbl, "
            + "veAnalyzeAfrLambda1, egoCorrectionForVeAnalyze, { 1 }\n", "", "1");
    }

    /** @param signature null like an INI read without meta information */
    static IniFileModel ini(String signature, boolean displayChannels) throws IniParsingException {
        return ini(signature, displayChannels, "{ Gego }",
            "veAnalyzeMap = veTableTbl, veAnalyzeTargetTableTbl, veAnalyzeAfrLambda1, egoCorrectionForVeAnalyze, { 1 }\n"
            + "lambdaTargetTables = veAnalyzeTargetTableTbl, afrTSCustom\n"
            + filters()
            + "veAnalyzeMap = ve2TableTbl, veAnalyzeTargetTableTbl, veAnalyzeAfrLambda2, egoCorrectionForVeAnalyze2, { 1 }\n"
            + filters());
    }

    /** {@link #ini()} with the rear VE table's map only: a tune with one table. */
    static IniFileModel oneTableIni() throws IniParsingException {
        return ini(MASTER_SIGNATURE, true, "{ Gego }",
            "veAnalyzeMap = veTableTbl, veAnalyzeTargetTableTbl, veAnalyzeAfrLambda1, egoCorrectionForVeAnalyze, { 1 }\n"
            + "lambdaTargetTables = veAnalyzeTargetTableTbl, afrTSCustom\n"
            + filters());
    }

    /**
     * Like the older master INIs (hd81 2026.08, uaefi121): one rear map per display mode, the AFR one naming the
     * plain AFR channel, and one EGO expression for both tables that reads the bank 1 short-term trim.
     * @param lambdaMap false to leave out the lambda-display map, so nothing names the rear wideband
     */
    static IniFileModel oldMapsIni(boolean lambdaMap) throws IniParsingException {
        return ini(MASTER_SIGNATURE, true, "{ 100 + stftCorrection1 }",
            (lambdaMap ? "veAnalyzeMap = veTableTbl, veAnalyzeTargetTableTbl, lambdaValue, egoCorrectionForVeAnalyze, "
                + "{ useLambdaOnInterface }\n" : "")
            + "veAnalyzeMap = veTableTbl, veAnalyzeTargetTableTbl, afrGasolineScale, egoCorrectionForVeAnalyze, "
            + "{ !useLambdaOnInterface }\n"
            + "lambdaTargetTables = veAnalyzeTargetTableTbl, afrTSCustom\n"
            + filters()
            + "veAnalyzeMap = ve2TableTbl, veAnalyzeTargetTableTbl, lambdaValue2, egoCorrectionForVeAnalyze, { 1 }\n"
            + filters());
    }

    private static IniFileModel ini(String signature, boolean displayChannels, String rearEgo, String veAnalyze)
            throws IniParsingException {
        return ini(signature, displayChannels, rearEgo, "", veAnalyze);
    }

    private static IniFileModel ini(String signature, boolean displayChannels, String rearEgo, String moreChannels,
                                    String veAnalyze) throws IniParsingException {
        return ini(signature, displayChannels, rearEgo, moreChannels, veAnalyze, "");
    }

    private static IniFileModel ini(String signature, boolean displayChannels, String rearEgo, String moreChannels,
                                    String veAnalyze, String moreConstants) throws IniParsingException {
        return ini(signature, displayChannels, rearEgo, moreChannels, veAnalyze, moreConstants, "0");
    }

    /**
     * [tag:ve_trim_other_load] {@link #ini()} without the output channel that says whether the ECU applies its
     * long-term trims (ltftCorrecting): the console cannot tell the trim the ECU applied to a reading.
     */
    static IniFileModel noAppliedTrimIni() throws IniParsingException {
        return ini(MASTER_SIGNATURE, true, "{ Gego }", "",
            "veAnalyzeMap = veTableTbl, veAnalyzeTargetTableTbl, veAnalyzeAfrLambda1, egoCorrectionForVeAnalyze, { 1 }\n"
            + "lambdaTargetTables = veAnalyzeTargetTableTbl, afrTSCustom\n"
            + filters()
            + "veAnalyzeMap = ve2TableTbl, veAnalyzeTargetTableTbl, veAnalyzeAfrLambda2, egoCorrectionForVeAnalyze2, { 1 }\n"
            + filters(), "", "0", false);
    }

    private static IniFileModel ini(String signature, boolean displayChannels, String rearEgo, String moreChannels,
                                    String veAnalyze, String moreConstants, String trimTranslate)
            throws IniParsingException {
        return ini(signature, displayChannels, rearEgo, moreChannels, veAnalyze, moreConstants, trimTranslate, true);
    }

    /**
     * {@link #ini()} with the VE tables' load breakpoints in percent (throttle position and the like), as a VE override
     * on TPS (veOverrideMode = 2) shows them.
     */
    static IniFileModel percentLoadIni() throws IniParsingException {
        return ini(MASTER_SIGNATURE, true, "{ Gego }", "",
            "veAnalyzeMap = veTableTbl, veAnalyzeTargetTableTbl, veAnalyzeAfrLambda1, egoCorrectionForVeAnalyze, { 1 }\n"
            + "lambdaTargetTables = veAnalyzeTargetTableTbl, afrTSCustom\n"
            + filters()
            + "veAnalyzeMap = ve2TableTbl, veAnalyzeTargetTableTbl, veAnalyzeAfrLambda2, egoCorrectionForVeAnalyze2, { 1 }\n"
            + filters(), "", "0", true, "%");
    }

    /** @param appliedTrim the INI declares ltftCorrecting, so the trim the ECU applies to a frame is known */
    private static IniFileModel ini(String signature, boolean displayChannels, String rearEgo, String moreChannels,
                                    String veAnalyze, String moreConstants, String trimTranslate, boolean appliedTrim)
            throws IniParsingException {
        return ini(signature, displayChannels, rearEgo, moreChannels, veAnalyze, moreConstants, trimTranslate,
            appliedTrim, "kPa");
    }

    /** @param veLoadUnits the units of the VE tables' load breakpoints */
    private static IniFileModel ini(String signature, boolean displayChannels, String rearEgo, String moreChannels,
                                    String veAnalyze, String moreConstants, String trimTranslate, boolean appliedTrim,
                                    String veLoadUnits)
            throws IniParsingException {
        String rearLoad = displayChannels ? "veTableYAxisDisplay" : "veTableYAxis";
        String targetLoad = displayChannels ? "afrTableYAxisDisplay" : "afrTableYAxis";
        String text = "signature = \"" + signature + "\"\n"
            + "[Constants]\nblockingFactor = 256\npage = 1\n"
            + "veRpmBins = array, U16, 0, [5], \"RPM\", 1, 0, 0, 18000, 0\n"
            + "veLoadBins = array, U16, 10, [4], \"" + veLoadUnits + "\", " + LOAD_SCALE + ", 0, 0, 650, 0\n"
            + "veTable = array, U16, 18, [5x4], \"%\", 0.1, 0, 0, 999, 1\n"
            + "ve2Table = array, U16, 58, [5x4], \"%\", 0.1, 0, 0, 999, 1\n"
            + "lambdaRpmBins = array, U16, 98, [5], \"RPM\", 1, 0, 0, 18000, 0\n"
            + "lambdaLoadBins = array, U16, 108, [4], \"kPa\", " + AFR_LOAD_SCALE + ", 0, 0, 650, 0\n"
            + "lambdaTable = array, U08, 116, [5x4], {useLambdaOnInterface ? \"lambda\" : \"afr\"}, "
            + "{ useLambdaOnInterface ? 1/147 : 1/10 }, 0, {useLambdaOnInterface ? 0.6 : 0}, "
            + "{useLambdaOnInterface ? 1.5 : 25}, {useLambdaOnInterface ? 2 : 1}\n"
            + "useMetricOnInterface = bits, U08, 136, [1:1], \"Imperial\", \"Metric\"\n"
            + "useLambdaOnInterface = bits, U08, 136, [2:2], \"AFR\", \"Lambda\"\n"
            + "enableAemXSeries = bits, U08, 136, [3:3], \"no\", \"yes\"\n"
            + "fuelAlgorithm = bits, U08, 137, [0:2], \"Speed Density\", \"Alpha-N/TPS\", \"MAF\", \"Lua\", "
            + "\"INVALID\", \"INVALID\", \"INVALID\", \"INVALID\"\n"
            + "veOverrideMode = bits, U08, 138, [0:1], \"None\", \"MAP\", \"TPS\", \"INVALID\"\n"
            + "afrOverrideMode = bits, U08, 139, [0:1], \"None\", \"MAP\", \"TPS\", \"INVALID\"\n"
            + "cylinderBankSelect1 = scalar, U08, 141, \"\", 1, 1, 1, 2, 0\n"
            + "cylinderBankSelect2 = scalar, U08, 142, \"\", 1, 1, 1, 2, 0\n"
            + "canWbo1_type = bits, U08, 143, [0:1], " + WBO_TYPES + "\n"
            + "canWbo2_type = bits, U08, 143, [2:3], " + WBO_TYPES + "\n"
            + "ltft_correctionEnabled = bits, U08, 139, [2:2], \"no\", \"yes\"\n"
            + moreConstants
            + "page = 2\n"
            + "ltft_table_bank1 = array, F32, 0, [5x4], \"%\", 100.0, " + trimTranslate + ", -35.0, 35.0, 1\n"
            + "ltft_table_bank2 = array, F32, 80, [5x4], \"%\", 100.0, " + trimTranslate + ", -35.0, 35.0, 1\n"
            + "[OutputChannels]\n"
            + "RPMValue = scalar, U16, 4, \"RPM\", 1, 0\n"
            + "coolant = scalar, S16, 14, \"deg C\", 0.01, 0\n"
            + "TPSValue = scalar, S16, 22, \"%\", 0.01, 0\n"
            + "MAPValue = scalar, U16, 30, \"kPa\", 0.03333333333333333, 0\n"
            + "lambdaValue = scalar, U16, 34, \"\", 1.0E-4, 0\n"
            + "VBatt = scalar, U16, 36, \"V\", 0.001, 0\n"
            + "lambdaValue2 = scalar, U16, 218, \"\", 1.0E-4, 0\n"
            + "sparkCutReason = scalar, S08, 270, \"code\", 1, 0\n"
            + "fuelCutReason = scalar, S08, 271, \"code\", 1, 0\n"
            + "Gego = scalar, U16, 666, \"%\", 0.01, 0\n"
            + "afrGasolineScale = scalar, U16, 686, \"AFR\", 0.001, 0\n"
            + "afr2GasolineScale = scalar, U16, 688, \"AFR\", 0.001, 0\n"
            + "running_intakeTemperatureCoefficient = scalar, F32, 916, \"\", 1, 0\n"
            + "running_coolantTemperatureCoefficient = scalar, F32, 920, \"\", 1, 0\n"
            + "afrTableYAxis = scalar, U16, 932, \"%\", 0.01, 0\n"
            + "targetLambda = scalar, U16, 934, \"\", 1.0E-4, 0\n"
            + "acrActive = bits, U08, 1436, [1:1]\n"
            + "currentVe = scalar, F32, 1444, \"%\", 1, 0\n"
            + "veTableYAxis = scalar, U16, 1476, \"%\", 0.01, 0\n"
            + "stftCorrection1 = scalar, F32, 1488, \"%\", 100.0, -1.0\n"
            + "stftCorrection2 = scalar, F32, 1492, \"%\", 100.0, -1.0\n"
            + "deltaTps = scalar, F32, 1504, \"%\", 1, 0\n"
            + "wb1isValid = bits, U08, 2020, [0:0]\n"
            + "wb2isValid = bits, U08, 2036, [0:0]\n"
            + (appliedTrim ? "ltftCorrecting = bits, U08, 2128, [1:1]\n" : "")
            + "ltftCorrection1 = scalar, F32, 2132, \"%\", 100.0, -1.0\n"
            + "ltftCorrection2 = scalar, F32, 2136, \"%\", 100.0, -1.0\n"
            + "ve2value = scalar, F32, 2416, \"\", 1, 0\n"
            + gateChannels()
            + moreChannels
            + "egoCorrectionForVeAnalyze = " + rearEgo + "\n"
            + "egoCorrectionForVeAnalyze2 = { 100 + stftCorrection2 }\n"
            + "veAnalyzeAfrLambda1 = { useLambdaOnInterface ? lambdaValue : afrGasolineScale }\n"
            + "veAnalyzeAfrLambda2 = { useLambdaOnInterface ? lambdaValue2 : afr2GasolineScale }\n"
            + (displayChannels
                ? "veTableYAxisDisplay = { !(veOverrideMode == 1 || (veOverrideMode == 0 && fuelAlgorithm == 0))"
                + " || useMetricOnInterface ? veTableYAxis : veTableYAxis * 0.145038 }\n"
                + "afrTableYAxisDisplay = { !(afrOverrideMode == 1 || (afrOverrideMode == 0 && fuelAlgorithm == 0))"
                + " || useMetricOnInterface ? afrTableYAxis : afrTableYAxis * 0.145038 }\n" : "")
            + "[TableEditor]\n"
            + "table = veTableTbl, veTableMap, \"Rear VE Table\", 1\n"
            + "xBins = veRpmBins, RPMValue\nyBins = veLoadBins, " + rearLoad + "\nzBins = veTable\n"
            + "table = ve2TableTbl, ve2TableMap, \"Front VE Table\", 1\n"
            + "xBins = veRpmBins, RPMValue\nyBins = veLoadBins, veTableYAxis\nzBins = ve2Table\n"
            + "table = veAnalyzeTargetTableTbl, veAnalyzeTargetTableMap, \"VE Analyze Target\", 1\n"
            + "xBins = lambdaRpmBins, RPMValue\nyBins = lambdaLoadBins, " + targetLoad + "\nzBins = lambdaTable\n"
            + "[VeAnalyze]\n"
            + veAnalyze
            + "[ControllerCommands]\n"
            + "cmd_ltft_reset = \"Z\\x00\\x16\\x00\\x1e\"\n";
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getSignature()).thenReturn(signature);
        when(meta.getPageIdentifier(1)).thenReturn(LTFT_PAGE);
        return IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))), "", meta);
    }

    /** The output channels of the built-in checks, as the hd81 INI declares them. */
    private static String gateChannels() {
        return "dfcoActive = bits, U08, 2, [5:5]\n"
            + "tpsAccelFuel = scalar, S16, 68, \"ms/frac\", 0.0033333333333333335, 0\n"
            + "isMapPredictionActive = bits, U08, 619, [6:6]\n"
            + "totalFuelCorrection = scalar, F32, 908, \"mult\", 1, 0\n"
            + "running_postCrankingFuelCorrection = scalar, F32, 912, \"\", 1, 0\n"
            + "running_fuel = scalar, U16, 930, \"mg\", 0.01, 0\n"
            + "luaIgnitionSkip = bits, U08, 992, [0:0]\n"
            + "m_knockFuelTrimMultiplier = scalar, F32, 1116, \"multiplier\", 1, 0\n"
            + "lua_fuelMult = scalar, F32, 1392, \"\", 1, 0\n"
            + "baroCorrection = scalar, F32, 1424, \"\", 1, 0\n"
            + "wallFuelCorrection = scalar, F32, 1800, \"mg\", 1000.0, 0\n"
            + "isCranking = bits, U08, 1860, [3:3]\n"
            + "wb1faeDetected = bits, U08, 2020, [5:5]\n"
            + "wb2faeDetected = bits, U08, 2036, [5:5]\n"
            + "alphaShiftState = bits, U08, 2241, [3:3]\n"
            + "alphaDownShiftState = bits, U08, 2241, [4:4]\n"
            // The engine state machine's signals are master's; the hd81 INI lacks them.
            + "engineSmIsUpshifting = bits, U08, 2241, [5:5]\n"
            + "engineSmIsDownshifting = bits, U08, 2241, [6:6]\n"
            + "engineSmIsTorqueReduction = bits, U08, 2241, [7:7]\n"
            + "isFlatShiftConditionSatisfied = bits, U32, 1240, [5:5]\n";
    }

    /** The hd81 filter lines, including the missing comma after the dTPS channel. */
    private static String filters() {
        return "filter = minRPMFilter, \"Minimum RPM\", RPMValue,\t\t\t<\t\t, 500,\t\t, true\n"
            + "filter = minCltFilter, \"Minimum CLT\", coolant,\t\t<\t\t, 60,\t\t, true\n"
            + "filter = deltaTps, \"dTPS\", deltaTps\t\t>\t\t, 50,\t\t, true\n"
            + "filter = VBatt, \"VBatt\", VBatt\t\t<\t\t, 12,\t\t, true\n"
            + "filter = minTps, \"Minimum TPS\", TPSValue,\t\t<\t\t, 1,\t\t, true\n"
            + "filter = std_Custom\n";
    }

    /** Speed density, lambda display, CAN widebands on both banks, constant VE (rear 50, front 60) and target lambda 1.0. */
    static ConfigurationImage image(boolean metric) {
        return image(metric, true);
    }

    /** Cylinder 1 on bank 1 and cylinder 2 on bank 2, as hd81 needs. */
    static ConfigurationImage image(boolean metric, boolean lambdaDisplay) {
        ByteBuffer buffer = ByteBuffer.allocate(PAGE_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        putBins(buffer, RPM_BINS, LOAD_BINS_KPA);
        for (int i = 0; i < RPM_BINS.length * LOAD_BINS_KPA.length; i++) {
            buffer.putShort(18 + i * 2, (short) (REAR_VE * 10));
            buffer.putShort(58 + i * 2, (short) (FRONT_VE * 10));
            buffer.put(116 + i, (byte) Math.round(TABLE_TARGET_LAMBDA * 147));
        }
        buffer.put(136, (byte) ((metric ? 2 : 0) | (lambdaDisplay ? 4 : 0) | CAN_WIDEBAND_BIT));
        buffer.put(142, (byte) 1);
        return new ConfigurationImage(buffer.array(), ByteOrder.LITTLE_ENDIAN);
    }

    /** Rear VE of a cell in {@link #shapedVe}: rises with load and RPM, front is 10 higher. */
    static double shapedRearVe(int row, int col) {
        return 40 + 8 * row + 2 * col;
    }

    /** The same tune with VE tables that are not flat, so the ECU's VE tells where on the table it is. */
    static ConfigurationImage shapedVe(ConfigurationImage image) {
        ConfigurationImage copy = image.clone();
        ByteBuffer buffer = ByteBuffer.wrap(copy.getContent()).order(ByteOrder.LITTLE_ENDIAN);
        for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
            for (int col = 0; col < RPM_BINS.length; col++) {
                int cell = row * RPM_BINS.length + col;
                buffer.putShort(18 + cell * 2, (short) Math.round(shapedRearVe(row, col) * 10));
                buffer.putShort(58 + cell * 2, (short) Math.round((shapedRearVe(row, col) + 10) * 10));
            }
        }
        return copy;
    }

    /**
     * The same tune with other breakpoints, as many as {@link #RPM_BINS} and {@link #LOAD_BINS_KPA}, for the VE and the
     * target table alike (load in kPa, the metric tune).
     */
    static ConfigurationImage withBins(ConfigurationImage image, double[] rpmBins, double[] loadBins) {
        ConfigurationImage copy = image.clone();
        putBins(ByteBuffer.wrap(copy.getContent()).order(ByteOrder.LITTLE_ENDIAN), rpmBins, loadBins);
        return copy;
    }

    /** Writes the VE and target tables' breakpoints, as many as {@link #RPM_BINS} and {@link #LOAD_BINS_KPA}. */
    private static void putBins(ByteBuffer buffer, double[] rpmBins, double[] loadBins) {
        if (rpmBins.length != RPM_BINS.length || loadBins.length != LOAD_BINS_KPA.length) {
            throw new IllegalArgumentException("the test INI has " + RPM_BINS.length + " RPM and "
                + LOAD_BINS_KPA.length + " load breakpoints");
        }
        for (int i = 0; i < rpmBins.length; i++) {
            buffer.putShort(i * 2, (short) Math.round(rpmBins[i]));
            buffer.putShort(98 + i * 2, (short) Math.round(rpmBins[i]));
        }
        for (int i = 0; i < loadBins.length; i++) {
            buffer.putShort(10 + i * 2, (short) Math.round(loadBins[i]));
            buffer.putShort(108 + i * 2, (short) Math.round(loadBins[i]));
        }
    }

    /** The same tune with long-term fuel trim correction on: the ECU adds its learned trims to the fuel. */
    static ConfigurationImage ltftCorrecting(ConfigurationImage image) {
        ConfigurationImage copy = image.clone();
        copy.getContent()[139] |= LTFT_CORRECTION_BIT;
        return copy;
    }

    /** The trim page as the ECU sends it: trims as fractions per bank, [row][col]. */
    static byte[] ltftPage(double[][] bank1, double[][] bank2) {
        ByteBuffer buffer = ByteBuffer.allocate(LTFT_PAGE_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        double[][][] banks = {bank1, bank2};
        for (int bank = 0; bank < 2; bank++) {
            for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                for (int col = 0; col < RPM_BINS.length; col++) {
                    buffer.putFloat(bank * 80 + (row * RPM_BINS.length + col) * 4, (float) banks[bank][row][col]);
                }
            }
        }
        return buffer.array();
    }

    /** One trim in every cell of a table. */
    static double[][] trims(double trim) {
        double[][] trims = new double[LOAD_BINS_KPA.length][RPM_BINS.length];
        for (double[] row : trims) {
            java.util.Arrays.fill(row, trim);
        }
        return trims;
    }

    /** The same tune with the CAN wideband off: the firmware reads analog lambda sensors instead. */
    static ConfigurationImage analogWidebands(ConfigurationImage image) {
        ConfigurationImage copy = image.clone();
        copy.getContent()[136] &= ~CAN_WIDEBAND_BIT;
        return copy;
    }

    /** The same tune with one CAN wideband slot set to Disabled/Analog. */
    static ConfigurationImage analogWideband(ConfigurationImage image, int bank) {
        ConfigurationImage copy = image.clone();
        copy.getContent()[143] |= 2 << (2 * (bank - 1));
        return copy;
    }

    /**
     * One steady, valid frame as the ECU would report it: every filter passes, both widebands valid, no
     * trims, no cuts, final target equal to the table. Load is given in kPa; display channels follow the unit.
     */
    static Map<String, Double> frame(boolean metric, double rpm, double loadKpa, double rearLambda, double frontLambda) {
        double display = metric ? loadKpa : loadKpa * KPA_TO_PSI;
        Map<String, Double> frame = new HashMap<>();
        frame.put("RPMValue", rpm);
        frame.put("coolant", 90.0);
        frame.put("VBatt", 14.0);
        frame.put("TPSValue", 20.0);
        frame.put("deltaTps", 0.0);
        frame.put("MAPValue", loadKpa);
        frame.put("veTableYAxis", loadKpa);
        frame.put("veTableYAxisDisplay", display);
        frame.put("afrTableYAxis", loadKpa);
        frame.put("afrTableYAxisDisplay", display);
        frame.put("lambdaValue", rearLambda);
        frame.put("lambdaValue2", frontLambda);
        frame.put("veAnalyzeAfrLambda1", rearLambda);
        frame.put("veAnalyzeAfrLambda2", frontLambda);
        frame.put("afrGasolineScale", rearLambda * STOICH_AFR);
        frame.put("afr2GasolineScale", frontLambda * STOICH_AFR);
        frame.put("targetLambda", TABLE_TARGET_LAMBDA);
        frame.put("Gego", 100.0);
        frame.put("egoCorrectionForVeAnalyze", 100.0);
        frame.put("stftCorrection1", 0.0);
        frame.put("stftCorrection2", 0.0);
        frame.put("egoCorrectionForVeAnalyze2", 100.0);
        frame.put("ltftCorrecting", 0.0);
        frame.put("ltftCorrection1", 0.0);
        frame.put("ltftCorrection2", 0.0);
        frame.put("wb1isValid", 1.0);
        frame.put("wb2isValid", 1.0);
        frame.put("fuelCutReason", 0.0);
        frame.put("sparkCutReason", 0.0);
        frame.put("acrActive", 0.0);
        frame.put("currentVe", REAR_VE);
        frame.put("ve2value", FRONT_VE);
        frame.put("running_intakeTemperatureCoefficient", 1.0);
        frame.put("running_coolantTemperatureCoefficient", 1.0);
        frame.put("dfcoActive", 0.0);
        frame.put("tpsAccelFuel", 0.0);
        frame.put("isMapPredictionActive", 0.0);
        frame.put("totalFuelCorrection", 1.0);
        frame.put("running_postCrankingFuelCorrection", 1.0);
        frame.put("running_fuel", 20.0);
        frame.put("luaIgnitionSkip", 0.0);
        frame.put("m_knockFuelTrimMultiplier", 0.0);
        frame.put("lua_fuelMult", 1.0);
        frame.put("baroCorrection", 1.0);
        frame.put("wallFuelCorrection", 0.0);
        frame.put("isCranking", 0.0);
        frame.put("wb1faeDetected", 0.0);
        frame.put("wb2faeDetected", 0.0);
        frame.put("alphaShiftState", 0.0);
        frame.put("alphaDownShiftState", 0.0);
        frame.put("engineSmIsUpshifting", 0.0);
        frame.put("engineSmIsDownshifting", 0.0);
        frame.put("engineSmIsTorqueReduction", 0.0);
        frame.put("isFlatShiftConditionSatisfied", 0.0);
        return frame;
    }


    /** Every frame must be accepted. */
    static void feed(VeAutotune tune, Map<String, Double> frame, int count) {
        for (int i = 0; i < count; i++) {
            assertTrue(tune.sample(frame, true), () -> "rejected: " + tune.reason);
        }
    }

    /** Preview text of stored cell [y][x]: "proposal (seconds)", or just the proposal: the VE and Data views. */
    static String cell(VeAutotunePane pane, int tab, int y, int x) {
        String ve = pane.tableView.textForUnitTest(tab, VeTableCells.View.VE, y, x);
        String seconds = pane.tableView.textForUnitTest(tab, VeTableCells.View.DATA, y, x);
        return seconds.isEmpty() ? ve : ve + " (" + seconds + " s)";
    }

    interface PaneTest {
        void run(VeAutotunePane pane, UIContext context);
    }

    /** An offline pane with the metric tune, both tables shown, on the EDT. */
    static void onPane(PaneTest test) throws Exception, IniParsingException {
        IniFileModel ini = ini();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            context.setIniFileModelForOffline(ini);
            context.fireConfigImageChanged(image(true));
            VeAutotunePane pane = new VeAutotunePane(context, VeOldLimits.node());
            pane.refresh();
            assertEquals(2, pane.tableView.tableCount());
            test.run(pane, context);
        });
    }
    /**
     * Collects {@code count} copies of a steady frame through the pane, one per timer tick, so that each is
     * judged and learned. The engine first needs {@link VeAutotuneEngine#SETTLE_SECONDS} of data, and judges a
     * point only after the wideband has seen it, so frames before and after are shown without collecting.
     * Leaves Start pressed, as after collecting by hand.
     */
    static void collect(VeAutotunePane pane, Map<String, Double> frame, int count) {
        pane.collect.setSelected(false);
        int ticks = (int) Math.ceil(VeAutotuneEngine.SETTLE_SECONDS / VeAutotunePane.TEST_FRAME_SECONDS) + 1;
        for (int i = 0; i < ticks; i++) {
            pane.showFrame(frame);
        }
        pane.collect.setSelected(true);
        for (int i = 0; i < count; i++) {
            pane.showFrame(frame);
        }
        pane.collect.setSelected(false);
        for (int i = 0; i < ticks; i++) {
            pane.showFrame(frame);
        }
        pane.collect.setSelected(true);
    }

    /** The same frame as an AFR-display tune shows it: the map's channels carry AFR. */
    static Map<String, Double> afrDisplay(Map<String, Double> frame) {
        frame.put("veAnalyzeAfrLambda1", frame.get("afrGasolineScale"));
        frame.put("veAnalyzeAfrLambda2", frame.get("afr2GasolineScale"));
        return frame;
    }
}
