package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.VeAnalyzeFilter;
import com.rusefi.autotune.AutotuneSession;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.SensorCentral;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.io.ByteArrayInputStream;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
            + "[OutputChannels]\nochBlockSize = 2\nRPMValue = scalar, U16, 0, \"rpm\", 1, 0\n"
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
            assertEquals(com.rusefi.ui.widgets.StatusChip.Tone.WARNING, pane.status.getTone());
            assertEquals("0 cells with samples · 0 ready", pane.summary.getText(), "Filtered frames add no samples");
            assertTrue(chipTexts(pane).contains("Blocked"), "The rejecting filter shows a Blocked chip");
            assertEquals("Pause", pane.collect.getText());
            assertSame(com.rusefi.ui.widgets.CommandIcon.PAUSE, pane.collect.getIcon());
            pane.collect.setSelected(false);
            assertFalse(pane.apply.isEnabled());
            frame.put("rpm", 20.0);
            pane.collect.setSelected(true);
            for (int i = 0; i < VeAutotune.MIN_SAMPLES; i++) {
                pane.showFrame(frame);
            }
            assertEquals("Collecting", pane.status.getText());
            assertEquals(com.rusefi.ui.widgets.StatusChip.Tone.GOOD, pane.status.getTone());
            assertFalse(chipTexts(pane).contains("Blocked"), chipTexts(pane).toString());
            assertTrue(chipTexts(pane).contains("Pass"));
            assertTrue(pane.summary.getText().matches("[1-9]\\d* cells? with samples · [1-9]\\d* ready"), pane.summary.getText());
            pane.collect.setSelected(false);
            assertTrue(pane.apply.isEnabled());
            pane.refresh();
            assertFalse(pane.apply.isEnabled());
        });
    }

    private static Map<String, Double> poll() {
        Map<String, Double> values = new HashMap<>();
        values.put("RPMValue", 2000.0);
        values.put("rpm", 20.0);
        values.put("load", 30.0);
        values.put("targetLoad", 40.0);
        values.put("afr1", 1.08);
        values.put("afr2", 0.95);
        values.put("ego1", 100.0);
        values.put("ego2", 100.0);
        return values;
    }

    private static VeAutotunePane connected(UIContext context, IniFileModel ini, BinaryProtocol ecu) {
        when(ecu.getControllerConfiguration()).thenReturn(image());
        context.iniFileState.setIniFileModelForTest(ini);
        context.getLinkManager().setBinaryProtocolForTests(ecu);
        VeAutotunePane pane = new VeAutotunePane(context);
        pane.refresh();
        assertNotNull(pane.session);
        return pane;
    }

    @Test
    void delayedSessionGetsEveryPollButApplyStillUsesTheDisplayedPreview() throws Exception, IniParsingException {
        IniFileModel ini = model();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            VeAutotunePane pane = connected(context, ini, mock(BinaryProtocol.class));
            try {
                assertTrue(SensorCentral.getInstance().getOutputChannelDemand().getChannels().contains("rpmvalue"),
                    "The delayed engine needs RPMValue in addition to the legacy rpm axis");
                AutotuneSession session = pane.session;
                List<AutotuneSession.Decision> decisions = new ArrayList<>();
                session.setListener(decisions::add);
                Map<String, Double> values = poll();
                pane.pending.offer(1000, 0, values);
                pane.refresh();
                pane.collect.doClick(0);
                for (int i = 1; i <= 200; i++) {
                    pane.pending.offer(1000 + i * 40, 0, values);
                }
                pane.collect.doClick(0);
                for (int i = 201; i <= 250; i++) {
                    pane.pending.offer(1000 + i * 40, 0, values);
                }
                pane.refresh();
                assertEquals(400, decisions.stream().filter(point -> point.collecting).count());
                assertTrue(decisions.stream().anyMatch(point -> point.time > 8 && !point.collecting));
                assertTrue(session.snapshot().tables.get(0).cells.stream().anyMatch(cell -> cell.hits > 0));
                assertFalse(pane.apply.isEnabled());
                assertEquals("0 cells with samples · 0 ready", pane.summary.getText());

                VeSampleQueue previous = pane.pending;
                pane.collect.doClick(0);
                pane.pauseFeed();
                assertFalse(pane.collect.isSelected());
                pane.refresh();
                assertSame(session, pane.session);
                assertNotSame(previous, pane.pending);
                previous.offer(12000, 0, values);
                pane.refresh();
                assertFalse(pane.collect.isEnabled());
                for (int i = 0; i < 60; i++) {
                    pane.pending.offer(11040 + i * 40, 0, values);
                }
                pane.refresh();
                assertTrue(decisions.stream().noneMatch(point -> point.time > 10 && point.time < 11));
                assertTrue(decisions.stream().anyMatch(point -> point.time >= 11 && !point.collecting));
            } finally {
                pane.pauseFeed();
                context.getLinkManager().setNotifyGlobalStatusOnClose(false).close();
            }
        });
    }

    @Test
    void resetDisconnectAndTuneChangesInvalidateThePreviousFeed() throws Exception, IniParsingException {
        IniFileModel ini = model();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            BinaryProtocol ecu = mock(BinaryProtocol.class);
            VeAutotunePane pane = connected(context, ini, ecu);
            try {
                AutotuneSession first = pane.session;
                VeSampleQueue old = pane.pending;
                old.offer(1000, 0, poll());
                pane.refresh();
                pane.collect.doClick(0);
                old.offer(1040, 0, poll());
                pane.resetSession();
                assertNotSame(first, pane.session);
                assertFalse(pane.collect.isSelected());
                assertEquals(0, pane.session.snapshot().pendingFrames);
                old.offer(1080, 0, poll());
                pane.refresh();
                assertEquals(0, pane.session.snapshot().pendingFrames);

                AutotuneSession afterReset = pane.session;
                when(ecu.isClosed()).thenReturn(true);
                pane.refresh();
                assertNull(pane.pending);
                assertNull(pane.session);
                when(ecu.isClosed()).thenReturn(false);
                pane.refresh();
                assertNotNull(pane.session);
                assertNotSame(afterReset, pane.session);

                AutotuneSession reconnected = pane.session;
                ConfigurationImage edit = image();
                edit.getContent()[4]++;
                context.fireConfigImageChanged(edit);
                pane.refresh();
                assertNull(pane.session, "RAM differs from the working tune");
                when(ecu.getControllerConfiguration()).thenReturn(edit);
                pane.refresh();
                assertNotNull(pane.session);
                assertNotSame(reconnected, pane.session);
                assertFalse(pane.collect.isSelected());
                assertEquals(81, pane.session.snapshot().tables.get(0).cells.get(0).proposal.oldVe);

                // A different link may have byte-identical RAM.
                AutotuneSession edited = pane.session;
                BinaryProtocol replacement = mock(BinaryProtocol.class);
                when(replacement.getControllerConfiguration()).thenReturn(edit.clone());
                context.getLinkManager().setBinaryProtocolForTests(replacement);
                pane.refresh();
                assertNotNull(pane.session);
                assertNotSame(edited, pane.session);
                assertEquals(0, pane.session.snapshot().pendingFrames);
            } finally {
                pane.pauseFeed();
                context.getLinkManager().setNotifyGlobalStatusOnClose(false).close();
            }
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
        assertEquals(-1, second.liveRow, "An invalid frame marks no live cell");
        assertEquals(-1, second.liveCol);
        frame.put("ego2", 97.0);
        assertTrue(first.sample(frame, false));
        assertEquals(0, first.liveRow, "A valid frame marks its cell even while paused");
        assertEquals(1, first.liveCol);
        assertEquals(0, first.hits[0][1], "Paused sampling adds no sample");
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

    /** Texts of every status chip in the pane; the toolbar's chip never reads Pass or Blocked. */
    private static java.util.List<String> chipTexts(java.awt.Container parent) {
        java.util.List<String> texts = new java.util.ArrayList<>();
        for (java.awt.Component child : parent.getComponents()) {
            if (child instanceof com.rusefi.ui.widgets.StatusChip) {
                texts.add(((com.rusefi.ui.widgets.StatusChip) child).getText());
            }
            if (child instanceof java.awt.Container) {
                texts.addAll(chipTexts((java.awt.Container) child));
            }
        }
        return texts;
    }

    private static String table(String name, String load) {
        return "table = " + name + "Tbl, map, \"Test\", 1\nxBins = rpmBins, rpm\nyBins = loadBins, " + load
            + "\nzBins = " + name + "\n";
    }

}
