package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.VeAnalyzeFilter;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.ui.UIContext;
import javax.swing.SwingUtilities;
import com.rusefi.ini.reader.IniFileReaderUtil;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class VeAutotuneTest {
    @Test
    void filtersRejectOnlyOnTheSpecifiedSide() {
        VeAnalyzeFilter filter = new VeAnalyzeFilter("rpm", "RPM", "rpm", "<", 500, true);
        assertFalse(VeAutotune.passes(filter, 499, 500));
        assertTrue(VeAutotune.passes(filter, 500, 500));
        assertFalse(VeAutotune.passes(filter, Double.NaN, 500));
        assertFalse(VeAutotune.passes(filter, 500, 600));
    }

    private static IniFileModel model() throws IniParsingException {
        String text = "signature = \"test\"\n[Constants]\npage = 1\n"
            + "useAfr = bits, U08, 16, [0:0], \"Lambda\", \"AFR\"\n"
            + "rpmBins = array, U08, 0, [2], \"\", 1, 0, 0, 255, 0\n"
            + "loadBins = array, U08, 2, [2], \"\", 1, 0, 0, 255, 0\n"
            + "ve = array, U08, 4, [2x2], \"\", 1, 0, 0, 200, 0\n"
            + "ve2 = array, U08, 8, [2x2], \"\", 1, 0, 0, 200, 0\n"
            + "lambda = array, U08, 12, [2x2], \"\", { useAfr ? 0.1 : 0.01 }, 0, 0, 2, 2\n"
            + "[TableEditor]\n" + table("ve", "load") + table("ve2", "load") + table("lambda", "targetLoad")
            + "[VeAnalyze]\nveAnalyzeMap = veTbl, lambdaTbl, afr1, ego1, { 1 }\n"
            + "veAnalyzeMap = ve2Tbl, lambdaTbl, afr2, ego2, { 1 }\n"
            + "veAnalyzeMap = missing, lambdaTbl, afr3, ego3, { 0 }\n"
            + "filter = minRPMFilter, \"Minimum RPM\", rpm, <, 15, , true\n"
            + "filter = std_Custom\n";
        return IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))), "", mock(IniFileMetaInfo.class));
    }

    private static ConfigurationImage image() {
        return new ConfigurationImage(new byte[]{
            10, 20, 30, 50, 80, 80, 80, 80, 100, 100, 100, 100, 90, 90, 110, 110, 0}, ByteOrder.LITTLE_ENDIAN);
    }

    @Test
    void tabShowsActiveMapsAndBlocksFilteredFrames() throws Exception, IniParsingException {
        IniFileModel ini = model();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            context.setIniFileModelForOffline(ini);
            context.fireConfigImageChanged(image());
            VeAutotunePane pane = new VeAutotunePane(context);
            pane.refresh();
            assertEquals(2, pane.tables.getTabCount());
            assertFalse(pane.collect.isEnabled());
            Map<String, Double> frame = new HashMap<>();
            frame.put("load", 30.0);
            frame.put("targetLoad", 40.0);
            frame.put("afr1", 1.1);
            frame.put("ego1", 100.0);
            frame.put("rpm", 10.0);
            pane.showFrame(frame);
            pane.collect.setSelected(true);
            for (int i = 0; i < VeAutotune.MIN_SAMPLES; i++) {
                pane.showFrame(frame);
            }
            assertEquals("Filtered", pane.status.getText());
            pane.collect.setSelected(false);
            assertFalse(pane.apply.isEnabled());
            frame.put("rpm", 20.0);
            pane.collect.setSelected(true);
            for (int i = 0; i < VeAutotune.MIN_SAMPLES; i++) {
                pane.showFrame(frame);
            }
            assertEquals("Collecting", pane.status.getText());
            pane.collect.setSelected(false);
            assertTrue(pane.apply.isEnabled());
            pane.refresh();
            assertFalse(pane.apply.isEnabled());
        });
    }

    @Test
    void independentBanksShareInterpolatedTarget() throws IniParsingException {
        IniFileModel ini = model();
        ConfigurationImage image = image();
        VeAutotune first = new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0));
        VeAutotune second = new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(1));
        Map<String, Double> frame = new HashMap<>();
        frame.put("rpm", 20.0);
        frame.put("load", 30.0);
        frame.put("targetLoad", 40.0);
        frame.put("afr1", 1.2);
        frame.put("ego1", 100.0);
        frame.put("afr2", 1.0);
        assertFalse(second.sample(frame, true));
        frame.put("ego2", 97.0);
        assertTrue(first.sample(frame, false));
        for (int i = 0; i < VeAutotune.MIN_SAMPLES; i++) {
            assertEquals(80, first.proposal(0, 1));
            assertTrue(first.sample(frame, true));
            assertTrue(second.sample(frame, true));
        }
        assertEquals(1, first.desired, 1e-6);
        assertEquals(84, first.proposal(0, 1), 1e-6);
        assertEquals(97, second.proposal(0, 1), 1e-6);
        assertEquals(80, image.getContent()[5]);
        first.apply(image);
        second.apply(image);
        assertArrayEquals(new byte[]{80, 84, 80, 80, 100, 97, 100, 100}, image.getRange(4, 8));
        image.getContent()[16] = 1;
        VeAutotune afr = new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0));
        frame.put("afr1", 10.0);
        assertTrue(afr.sample(frame, false));
        assertEquals(10, afr.desired, 1e-6);
    }

    @Test
    void imperialLoadBinsFollowTheLiveChannelUnits() throws IniParsingException {
        // Lima sends kPa even when displaying psi. Newer INIs pair the same bins with display channels.
        for (String suffix : new String[]{"", "Display"}) {
            String text = "signature = \"test\"\n[Constants]\npage = 1\n"
                + "useMetricOnInterface = bits, U08, 16, [0:0], \"Imperial\", \"Metric\"\n"
                + "rpmBins = array, U08, 0, [2], \"RPM\", 1, 0, 0, 255, 0\n"
                + "loadBins = array, U08, 2, [2], \"psi\", { useMetricOnInterface ? 1 : 0.145038 }, 0, 0, 255, 1\n"
                + "ve = array, U08, 4, [2x2], \"\", 1, 0, 0, 200, 0\n"
                + "lambda = array, U08, 12, [2x2], \"\", 0.01, 0, 0, 2, 2\n"
                + "[TableEditor]\n" + table("ve", "veTableYAxis" + suffix) + table("lambda", "afrTableYAxis" + suffix)
                + "[VeAnalyze]\nveAnalyzeMap = veTbl, lambdaTbl, afr1, ego1, { 1 }\n";
            IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
                new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))), "", mock(IniFileMetaInfo.class));
            VeAutotune tune = new VeAutotune(ini, image(), ini.getVeAnalyzeMaps().get(0));
            double scale = suffix.isEmpty() ? 1 : 0.145038;
            Map<String, Double> frame = new HashMap<>();
            frame.put("rpm", 20.0);
            frame.put("veTableYAxis" + suffix, 30 * scale);
            frame.put("afrTableYAxis" + suffix, 40 * scale);
            frame.put("afr1", 1.0);
            frame.put("ego1", 100.0);
            assertTrue(tune.sample(frame, true));
            assertEquals(1.0, tune.desired, 1e-6);
            assertEquals(1, tune.hits[0][1]);
        }
    }

    private static String table(String name, String load) {
        return "table = " + name + "Tbl, map, \"Test\", 1\nxBins = rpmBins, rpm\nyBins = loadBins, " + load
            + "\nzBins = " + name + "\n";
    }

}
