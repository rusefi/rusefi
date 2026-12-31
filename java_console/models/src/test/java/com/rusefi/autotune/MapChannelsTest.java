package com.rusefi.autotune;

import com.opensr5.ini.IniFileMetaInfoImpl;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Checks how INI expressions identify each bank's wideband and trims, including ambiguous inputs. */
class MapChannelsTest {
    private static IniFileModel ini(String maps) throws IniParsingException {
        String text = "signature = \"autotune-test\"\nnPages = 1\npageSize = 32\npageReadCommand = \"X\"\n"
            + "[OutputChannels]\nochBlockSize = 32\n"
            + "lambdaValue = scalar, U16, 0, \"\", 0.0001, 0\n"
            + "lambdaValue2 = scalar, U16, 2, \"\", 0.0001, 0\n"
            + "afr = scalar, U16, 4, \"AFR\", 0.01, 0\n"
            + "stftCorrection2 = scalar, F32, 6, \"%\", 1, 0\n"
            + "ltftCorrection2 = scalar, F32, 10, \"%\", 1, 0\n"
            + "targetLambda = scalar, F32, 14, \"\", 1, 0\n"
            + "ve2value = scalar, F32, 18, \"%\", 1, 0\n"
            + "display = { useLambda ? lambdaValue2 : afr }\n"
            + "ego2 = { 100 + stftCorrection2 }\n"
            + "mixed = { Gego + stftCorrection2 }\n"
            + "[VeAnalyze]\n" + maps;
        RawIniFile raw = IniFileReaderUtil.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        return IniFileReaderUtil.readIniFile(raw, "", new IniFileMetaInfoImpl(raw));
    }

    private static String map(String table, String reading, String ego) {
        return "veAnalyzeMap = " + table + ", targetTable, " + reading + ", " + ego + ", { 1 }\n";
    }

    @Test
    void sharedAxesResolveASingleChannelExpressionButNeverChooseBetweenTwoInputs() throws IniParsingException {
        IniFileModel model = ini(map("front", "display", "ego2"));
        assertEquals("stftCorrection2", MapChannels.shownChannel(model, "ego2"));
        assertEquals("display", MapChannels.shownChannel(model, "display"));
        assertEquals("afr", MapChannels.shownChannel(model, "afr"));
        assertFalse(new AutotuneSession(AutotuneTestModel.oneTableIni(), AutotuneTestModel.image(true))
            .snapshot().sharedAxes);
    }

    @Test
    void displayExpressionResolvesTheRawWidebandAndTrimBank() throws IniParsingException {
        IniFileModel ini = ini(map("front", "display", "ego2"));
        MapChannels channels = new MapChannels(ini, ini.getVeAnalyzeMaps().get(0), "ve2Table");
        assertEquals("lambdaValue2", channels.rawLambda);
        assertEquals(2, channels.bank);
        assertEquals(2, channels.egoBank);
        assertEquals("ltftCorrection2", channels.ltft);
        assertNull(channels.cltCoefficient);
        Set<String> names = new HashSet<>();
        channels.addTo(names);
        assertEquals(new HashSet<>(java.util.Arrays.asList("display", "ego2", "lambdaValue2", "targetLambda",
            "ltftCorrection2", "ve2value")), names);
        assertTrue(MapChannels.isPlainOutputChannel(ini, "lambdaValue2"));
        assertFalse(MapChannels.isPlainOutputChannel(ini, "display"));
    }

    @Test
    void afrOnlyMapUsesTheWidebandOfItsOwnTable() throws IniParsingException {
        IniFileModel ini = ini(map("rear", "afr", "Gego") + map("front", "lambdaValue2", "ego2")
            + map("rear", "lambdaValue", "Gego"));
        MapChannels channels = new MapChannels(ini, ini.getVeAnalyzeMaps().get(0), "veTable");
        assertEquals("lambdaValue", channels.rawLambda);
        assertEquals(1, channels.bank);
        assertEquals(1, channels.egoBank);
        assertNull(channels.ltft);
        assertNull(channels.ecuVe);
    }

    @Test
    void ambiguousWidebandsAndMixedTrimsDoNotSelectOneBank() throws IniParsingException {
        IniFileModel ini = ini(map("both", "afr", "mixed") + map("both", "lambdaValue", "Gego")
            + map("both", "lambdaValue2", "ego2"));
        MapChannels channels = new MapChannels(ini, ini.getVeAnalyzeMaps().get(0), "veTable");
        assertNull(channels.rawLambda);
        assertEquals(0, channels.bank);
        assertEquals(MapChannels.MIXED_BANKS, channels.egoBank);
        assertNull(channels.ltft);
    }
}
