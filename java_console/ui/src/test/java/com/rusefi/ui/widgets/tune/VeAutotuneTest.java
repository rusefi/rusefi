package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.VeAnalyzeFilter;
import com.rusefi.autotune.AutotuneSession;
import com.rusefi.autotune.ApplyReview;
import com.rusefi.autotune.TrimRecovery;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.SensorCentral;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.*;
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

/** Exercises the Swing pane from filter and readiness checks through collection and review. */
class VeAutotuneTest {
    @Test
    void filtersRejectOnlyOnTheSpecifiedSide() {
        VeAnalyzeFilter filter = new VeAnalyzeFilter("rpm", "RPM", "rpm", "<", 500, true);
        assertFalse(AutotuneSession.passes(filter, 499, 500));
        assertTrue(AutotuneSession.passes(filter, 500, 500));
        assertFalse(AutotuneSession.passes(filter, Double.NaN, 500));
        assertFalse(AutotuneSession.passes(filter, 500, 600));
    }

    @Test
    void readinessTracksTheSameBlockersAsStart() throws Exception, IniParsingException {
        IniFileModel ini = model();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            VeAutotunePane pane = connected(context, ini, mock(BinaryProtocol.class));
            try {
                pane.settings.setSelectedComponent(pane.readinessCard);
                assertTrue(pane.readinessCard.textForUnitTest().contains("Waiting for fresh ECU readings"));
                pane.pending.offer(1000, System.nanoTime(), poll());
                pane.refresh();
                assertTrue(pane.runLive.isEnabled());
                assertTrue(pane.readinessCard.textForUnitTest().contains("Review the banks"));
                pane.collect.doClick(0);
                pane.refresh();
                assertFalse(pane.runLive.isEnabled());
                assertTrue(pane.readinessCard.textForUnitTest().contains("Pause sample collection"));
                pane.collect.doClick(0);
                context.setTuneReviewInProgress(true);
                pane.refresh();
                assertFalse(pane.runLive.isEnabled());
                assertTrue(pane.readinessCard.textForUnitTest().contains("finish any tune review"));
            } finally {
                pane.pauseFeed();
            }
        });
    }

    @Test
    void checklistCanBeHiddenAndDetailsTrackRealPollTime() throws Exception, IniParsingException {
        IniFileModel ini = model();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            BinaryProtocol ecu = mock(BinaryProtocol.class);
            when(ecu.getControllerConfiguration()).thenReturn(image());
            context.iniFileState.setIniFileModelForTest(ini);
            context.getLinkManager().setBinaryProtocolForTests(ecu);
            com.rusefi.core.preferences.storage.Node prefs = new com.rusefi.core.preferences.storage.Node();
            VeAutotunePane pane = new VeAutotunePane(context, prefs, () -> {});
            try {
                pane.refresh();
                assertSame(pane.readinessCard, pane.settings.getSelectedComponent());
                assertTrue(pane.readinessCard.factsForUnitTest().contains(VeStartCopy.START_LINE));
                for (int i = 0; i < 80; i++) {
                    pane.pending.offer(1000 + 100 * i, System.nanoTime(), poll());
                }
                pane.refresh();
                assertTrue(pane.detailsText().contains("10.0 frames/s"));
                assertTrue(pane.detailsText().contains("fill slowly"));
                assertTrue(pane.detailsText().contains("Analysis channels"));
                pane.readinessCard.dontShow.doClick(0);
                pane.readinessCard.hide.doClick(0);
                assertEquals(0, pane.settings.getSelectedIndex());
                assertTrue(VeIntroCard.hidden(prefs));
                assertEquals(0, new VeAutotunePane(context, prefs, () -> {}).settings.getSelectedIndex());
            } finally {
                pane.pauseFeed();
            }
            assertFalse(pane.detailsText().contains("fill slowly"));
        });
    }

    private static void layoutPane(java.awt.Container parent) {
        parent.doLayout();
        for (java.awt.Component child : parent.getComponents()) {
            if (child instanceof java.awt.Container) {
                layoutPane((java.awt.Container) child);
            }
        }
    }

    @Test
    void bothReadingsAndGridFitAfterResizing() throws Exception, IniParsingException {
        IniFileModel ini = model();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotunePane pane = connected(new UIContext(), ini, mock(BinaryProtocol.class));
            try {
                for (int i = 0; i < 80; i++) {
                    pane.pending.offer(1000 + 100 * i, System.nanoTime(), poll());
                }
                pane.refresh();
                for (int width : new int[]{820, 1260, 910}) {
                    pane.setSize(width, 700);
                    layoutPane(pane);
                    layoutPane(pane);
                    assertTrue(pane.tables.getHeight() > 160, "Space for grid at width " + width);
                    assertTrue(pane.settings.getHeight() > 100);
                    assertTrue(pane.cockpit.target.isVisible());
                    for (VeStatusStrip.Row row : pane.cockpit.cylinders.rows) {
                        assertTrue(row.measured.getWidth() >= row.measured.getPreferredSize().width,
                            "Clipped reading at width " + width);
                    }
                }
            } finally {
                pane.pauseFeed();
            }
        });
    }

    @Test
    void liveRequiresExplicitTableSelection() throws Exception, IniParsingException {
        AutotuneSession session = new AutotuneSession(model(), image());
        SwingUtilities.invokeAndWait(() -> {
            VeLiveWindow dialog = new VeLiveWindow(session.snapshot().tables, session.describeLimits(com.rusefi.autotune.Limits.DEFAULTS), "Review");
            assertFalse(dialog.start.isEnabled());
            assertNull(dialog.selection());
            assertFalse(dialog.rescue.isSelected());
            dialog.choices[0].setSelected(true);
            assertTrue(dialog.start.isEnabled());
            assertTrue(dialog.selection()[0]);
            dialog.choices[0].setSelected(false);
            assertFalse(dialog.start.isEnabled());
        });
    }

    @Test
    void collectionSurvivesTabSwitchAndStopsOnDisposal() throws Exception, IniParsingException {
        IniFileModel ini = model();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotunePane pane = connected(new UIContext(), ini, mock(BinaryProtocol.class));
            JTabbedPane tabs = new JTabbedPane();
            tabs.addTab("VE Autotune", pane);
            tabs.addTab("Tuning", new JPanel());
            tabs.addNotify();
            try {
                pane.pending.offer(1000, System.nanoTime(), poll());
                pane.refresh();
                pane.collect.doClick(0);
                assertTrue(pane.collect.isSelected());
                VeSampleQueue feed = pane.pending;
                tabs.setSelectedIndex(1);
                assertFalse(pane.isShowing());
                assertTrue(pane.pollingForUnitTest());
                assertTrue(pane.collect.isSelected());
                tabs.setSelectedIndex(0);
                assertSame(feed, pane.pending);
                assertTrue(pane.collect.isSelected());
                tabs.setSelectedIndex(1);
            } finally {
                tabs.removeNotify();
            }
            assertFalse(pane.pollingForUnitTest());
            assertNull(pane.pending);
        });
    }

    @Test
    void stopDuringUploadWaitsEvenWhenHidden() throws Exception, IniParsingException {
        exerciseLive(EndRun.STOP_EARLY);
    }

    @Test
    void liveWritesOnlySelectedBankWaitsForRamAndStopsOnClose() throws Exception, IniParsingException {
        exerciseLive(EndRun.BURN);
    }

    @Test
    void unconfirmedFinalWriteCannotBeBurnedOrRestored() throws Exception, IniParsingException {
        exerciseLive(EndRun.TIMEOUT);
    }

    @Test
    void restoreKeepsHandEditsMadeDuringTheRun() throws Exception, IniParsingException {
        exerciseLive(EndRun.EDIT);
    }

    private enum EndRun { STOP_EARLY, TIMEOUT, BURN, EDIT }

    private void exerciseLive(EndRun end) throws Exception, IniParsingException {
        IniFileModel ini = model();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            BinaryProtocol ecu = mock(BinaryProtocol.class);
            VeAutotunePane pane = connected(context, ini, ecu);
            JTabbedPane tabs = new JTabbedPane();
            if (end == EndRun.EDIT) {
                tabs.addTab("VE Autotune", pane);
                tabs.addTab("Tuning", new JPanel());
                tabs.addNotify();
            }
            List<ConfigurationImage> edits = new ArrayList<>();
            List<Object> undo = new ArrayList<>();
            context.setGroupedTuneEditor((edit, group) -> {
                undo.add(group);
                ConfigurationImage next = context.getCurrentConfigurationImage().clone();
                edit.accept(next);
                edits.add(next);
                context.fireConfigImageChanged(next);
                return true;
            });
            try {
                pane.pending.offer(1000, System.nanoTime(), poll());
                pane.refresh();
                assertTrue(pane.runLive.isEnabled());
                AutotuneSession reviewed = pane.session;
                pane.toggleLock(0, reviewed.snapshot().tables.get(0).cell(1, 0));
                pane.startLive(reviewed, new boolean[]{true, false});
                assertTrue(pane.session.snapshot().tables.get(0).cell(1, 0).locked);
                VeCellGrid selectedGrid = (VeCellGrid) grid(pane, 0).getModel();
                VeCellGrid monitor = (VeCellGrid) grid(pane, 1).getModel();
                selectedGrid.view.mode = monitor.view.mode = VeTableCells.View.TODO;
                assertEquals("Locked", selectedGrid.getValueAt(selectedGrid.getRowCount() - 2, 1));
                assertEquals("Monitor", monitor.getValueAt(0, 1));
                assertEquals(VeTableCells.Mark.LOCKED, selectedGrid.view.badge(selectedGrid.tune.cell(1, 0), true));
                assertEquals(0, monitor.view.empty);
                assertNotSame(reviewed, pane.session);
                assertTrue(edits.isEmpty());
                assertFalse(pane.review.isEnabled());
                AutotuneSession active = pane.session;
                if (end == EndRun.EDIT) {
                    tabs.setSelectedIndex(1);
                    assertTrue(pane.pollingForUnitTest());
                }
                for (int i = 0; i < 400; i++) {
                    pane.pending.offer(2000 + i * 40, System.nanoTime(), poll());
                }
                pane.refresh();
                assertEquals(1, edits.size(), pane.applyState.getText());
                ConfigurationImage target = edits.get(0);
                assertTrue(pane.applyState.getText().contains("Waiting for ECU RAM"));
                assertEquals(0, active.snapshot().tables.get(0).cell(0, 1).changePercent);
                assertTrue(pane.tables.getTitleAt(1).contains("Monitor"));
                assertEquals("Monitor only", pane.cockpit.cylinders.textForUnitTest(1));
                assertTrue(target.getContent()[5] > 80);
                assertEquals(image().getContent()[9], target.getContent()[9]);
                pane.refresh();
                assertSame(active, pane.session);
                if (end == EndRun.STOP_EARLY || end == EndRun.TIMEOUT) {
                    List<ConfigurationImage> stopBurns = new ArrayList<>();
                    context.setTuneBurner(failed -> stopBurns.add(context.getCurrentConfigurationImage()),
                        () -> false, () -> true);
                    pane.runLive.doClick(0);
                    pane.pauseFeed();
                    assertNull(pane.pending);
                    assertFalse(pane.runLive.isEnabled());
                    assertTrue(pane.applyState.getText().contains("Waiting for ECU RAM"));
                    if (end == EndRun.TIMEOUT) {
                        assertTrue(stopBurns.isEmpty());
                        pane.pollFinalUpload(System.nanoTime() / 1_000_000 + 11000);
                        assertTrue(pane.applyState.getText().contains("unconfirmed"));
                        assertFalse(pane.burn.liveDue());
                        assertNull(pane.previousRun);
                        assertEquals(1, edits.size());
                        return;
                    }
                    when(ecu.getControllerConfiguration()).thenReturn(target.clone());
                    pane.refresh();
                    assertEquals(1, stopBurns.size());
                    assertArrayEquals(target.getContent(), stopBurns.get(0).getContent());
                    assertTrue(pane.applyState.getText().contains("acknowledge Burn"));
                    assertNotSame(active, pane.session);
                    assertEquals(1, edits.size());
                    return;
                }
                when(ecu.getControllerConfiguration()).thenReturn(target.clone());
                pane.refresh();
                assertSame(active, pane.session);
                assertTrue(pane.tables.getTitleAt(0).contains("1 changed"));
                assertTrue(active.snapshot().tables.get(0).cell(0, 1).changePercent > 0);
                if (end == EndRun.EDIT) {
                    target = target.clone();
                    target.getContent()[9]++;
                    context.fireConfigImageChanged(target);
                    pane.refresh();
                    assertTrue(pane.applyState.getText().contains("Waiting for Tuning"));
                    when(ecu.getControllerConfiguration()).thenReturn(target.clone());
                    pane.refresh();
                    assertSame(active, pane.session);
                    assertTrue(pane.applyState.getText().contains("Edit confirmed"));
                    tabs.setSelectedIndex(0);
                    assertSame(active, pane.session);
                    assertEquals("Stop live tuning", pane.runLive.getText());
                }
                assertEquals(1, edits.size());
                pane.pauseFeed();
                assertNull(pane.pending);
                pane.refresh();
                assertNotSame(active, pane.session);
                assertFalse(pane.collect.isSelected());
                assertEquals(1, edits.size());
                pane.pending.offer(20000, System.nanoTime(), poll());
                pane.refresh();
                assertSame(pane.report, pane.settings.getSelectedComponent());
                assertTrue(pane.session.snapshot().tables.get(0).cell(1, 0).locked);
                pane.report.ok.doClick(0);
                assertEquals(0, pane.settings.getSelectedIndex());
                assertTrue(pane.restore.isEnabled());
                List<ConfigurationImage> burns = new ArrayList<>();
                context.setTuneBurner(failed -> burns.add(context.getCurrentConfigurationImage()),
                    () -> false, () -> true);
                assertTrue(pane.burn.liveDue());
                pane.burn.confirm(ecu, image());
                assertTrue(burns.isEmpty());
                pane.burn.confirm(ecu, target);
                assertEquals(1, burns.size());
                context.publishTuneBurn(target, false);
                assertTrue(pane.burn.liveDue());
                context.publishTuneBurn(target, true);
                assertFalse(pane.burn.liveDue());
                pane.restoreStart(pane.previousRun, message -> true);
                assertEquals(2, edits.size());
                assertSame(undo.get(0), undo.get(1));
                ConfigurationImage expected = image();
                if (end == EndRun.EDIT) {
                    expected.getContent()[9]++;
                }
                assertArrayEquals(expected.getContent(), edits.get(1).getContent());
                assertTrue(pane.applyState.getText().contains("Waiting"));
                when(ecu.getControllerConfiguration()).thenReturn(edits.get(1));
                pane.refresh();
                assertTrue(pane.applyState.getText().contains("RAM confirmed"));
                assertNull(pane.previousRun);
                assertTrue(pane.burn.liveDue(), "restoring burned changes also needs a burn");
            } finally {
                tabs.removeNotify();
                pane.pauseFeed();
            }
        });
    }

    @Test
    void liveRejectsStaleConsentAndStopsBeforeUsingAnExpiredBatch() throws Exception, IniParsingException {
        IniFileModel ini = model();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            BinaryProtocol ecu = mock(BinaryProtocol.class);
            VeAutotunePane pane = connected(context, ini, ecu);
            context.setGroupedTuneEditor((edit, group) -> fail("No write allowed"));
            try {
                AutotuneSession previous = pane.session;
                pane.resetSession();
                pane.pending.offer(1000, System.nanoTime(), poll());
                pane.refresh();
                boolean[] selected = {true, false};
                pane.startLive(previous, selected);
                assertFalse(pane.collect.isSelected());
                pane.startLive(pane.session, selected);
                assertTrue(pane.collect.isSelected());
                long expired = System.nanoTime() - 3_000_000_000L;
                for (int i = 0; i < 400; i++) {
                    pane.pending.offer(2000 + i * 40, expired, poll());
                }
                pane.refresh();
                assertFalse(pane.collect.isSelected());
                assertTrue(pane.applyState.getText().contains("expired"));

                pane.pending.offer(20000, System.nanoTime(), poll());
                pane.refresh();
                pane.startLive(pane.session, selected);
                assertTrue(pane.collect.isSelected());
                Map<String, Double> frame = poll();
                frame.put("seconds", 90.0);
                pane.pending.offer(21000, System.nanoTime(), frame);
                frame.put("seconds", 1.0);
                pane.pending.offer(21100, System.nanoTime(), frame);
                pane.refresh();
                assertFalse(pane.collect.isSelected());
                assertTrue(pane.applyState.getText().contains("restarted"));
                pane.pending.offer(22000, System.nanoTime(), frame);
                pane.refresh();
                pane.startLive(pane.session, selected);
                assertTrue(pane.collect.isSelected());
                when(ecu.isClosed()).thenReturn(true);
                pane.refresh();
                assertFalse(pane.collect.isSelected());
                assertNull(pane.session);
            } finally {
                pane.pauseFeed();
            }
        });
    }

    @Test
    void syncedHandEditKeepsTheOtherBanksEvidenceAndAxisChangeResetsIt() throws Exception, IniParsingException {
        IniFileModel ini = model();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            BinaryProtocol ecu = mock(BinaryProtocol.class);
            VeAutotunePane pane = connected(context, ini, ecu);
            try {
                AutotuneSession original = pane.session;
                for (int i = 0; i < 300; i++) {
                    original.add(i * 0.04, poll(), true);
                }
                when(ecu.isClosed()).thenReturn(true);
                pane.refresh();
                assertNull(pane.session);
                when(ecu.isClosed()).thenReturn(false);
                pane.refresh();
                assertSame(original, pane.session);
                assertFalse(pane.collect.isSelected());
                ConfigurationImage edit = image();
                edit.getContent()[5]++;
                context.fireConfigImageChanged(edit);
                pane.refresh();
                assertNull(pane.session);
                when(ecu.getControllerConfiguration()).thenReturn(edit);
                pane.refresh();
                assertSame(original, pane.session);
                AutotuneSession.Result result = original.snapshot();
                assertEquals(0, result.tables.get(0).cell(0, 1).hits);
                assertTrue(result.tables.get(1).cell(0, 1).hits > 0);
                ConfigurationImage axis = edit.clone();
                axis.getContent()[0]++;
                when(ecu.getControllerConfiguration()).thenReturn(axis);
                context.fireConfigImageChanged(axis);
                pane.refresh();
                assertNotSame(original, pane.session);
            } finally {
                pane.pauseFeed();
            }
        });
    }

    /** An edit that reaches ECU RAM after the pane looks rebuilds the grids. The user's view stays. */
    @Test
    void lateHandEditKeepsTheViewAndSaysWhyCollectionStopped() throws Exception, IniParsingException {
        IniFileModel ini = model();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            BinaryProtocol ecu = mock(BinaryProtocol.class);
            VeAutotunePane pane = connected(context, ini, ecu);
            try {
                pane.pending.offer(1000, System.nanoTime(), poll());
                pane.refresh();
                pane.collect.doClick(0);
                pane.tables.setSelectedIndex(1);
                VeCellGrid old = pane.previews.get(1);
                old.grid.changeSelection(1, 2, false, false);
                ((JToggleButton) old.view.buttons.getComponent(VeTableCells.View.TODO.ordinal())).doClick(0);

                ConfigurationImage edit = image();
                edit.getContent()[5]++;
                context.fireConfigImageChanged(edit);
                pane.refresh();
                assertNull(pane.session, "the working tune is ahead of RAM");
                when(ecu.getControllerConfiguration()).thenReturn(edit);
                pane.refresh();
                assertNotNull(pane.session);

                VeCellGrid rebuilt = pane.previews.get(1);
                assertNotSame(old, rebuilt);
                assertEquals(1, pane.tables.getSelectedIndex());
                assertEquals(1, rebuilt.grid.getSelectedRow());
                assertEquals(2, rebuilt.grid.getSelectedColumn());
                assertEquals(-1, pane.previews.get(0).grid.getSelectedRow(), "each bank keeps its own cell");
                assertEquals(VeTableCells.View.TODO, rebuilt.view.mode);
                assertTrue(((JToggleButton) rebuilt.view.buttons.getComponent(VeTableCells.View.TODO.ordinal())).isSelected());
                assertFalse(pane.collect.isSelected());
                assertEquals(VeAutotunePane.COLLECTION_STOPPED, pane.applyState.getText());

                pane.pending.offer(2000, System.nanoTime(), poll());
                pane.refresh();
                pane.collect.doClick(0);
                assertTrue(pane.collect.isSelected());
                assertEquals("", pane.applyState.getText(), "the message goes once collection runs again");
                pane.resetSession();
                assertEquals("", pane.applyState.getText(), "Reset needs no explanation");
                assertEquals(1, pane.tables.getSelectedIndex());
            } finally {
                pane.pauseFeed();
            }
        });
    }

    @Test
    void lateHandEditKeepsTheBothTab() throws Exception, IniParsingException {
        IniFileModel ini = model("", "VE Front", "VE Rear");
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            BinaryProtocol ecu = mock(BinaryProtocol.class);
            VeAutotunePane pane = connected(context, ini, ecu);
            try {
                assertNotNull(pane.joint);
                pane.tables.setSelectedComponent(pane.joint.panel);
                ConfigurationImage edit = image();
                edit.getContent()[5]++;
                context.fireConfigImageChanged(edit);
                pane.refresh();
                when(ecu.getControllerConfiguration()).thenReturn(edit);
                pane.refresh();
                assertNotNull(pane.session);
                assertSame(pane.joint.panel, pane.tables.getSelectedComponent());
            } finally {
                pane.pauseFeed();
            }
        });
    }

    static IniFileModel model() throws IniParsingException {
        return model("");
    }

    private static IniFileModel model(String extraConstants) throws IniParsingException {
        return model(extraConstants, "Test", "Test");
    }

    private static IniFileModel model(String extraConstants, String firstBank, String secondBank) throws IniParsingException {
        String text = "signature = \"test\"\n[Constants]\npage = 1\n"
            + "useAfr = bits, U08, 16, [0:0], \"Lambda\", \"AFR\"\n"
            + "rpmBins = array, U08, 0, [2], \"\", 1, 0, 0, 255, 0\n"
            + "loadBins = array, U08, 2, [2], \"\", 1, 0, 0, 255, 0\n"
            + "ve = array, U08, 4, [2x2], \"\", 1, 0, 0, 200, 0\n"
            + "ve2 = array, U08, 8, [2x2], \"\", 1, 0, 0, 200, 0\n"
            + "lambda = array, U08, 12, [2x2], \"\", { useAfr ? 0.1 : 0.01 }, 0, 0, 2, 2\n"
            + extraConstants
            + "[OutputChannels]\nochBlockSize = 2\nRPMValue = scalar, U16, 0, \"rpm\", 1, 0\n"
            + "[TableEditor]\n" + table("ve", firstBank, "load") + table("ve2", secondBank, "load") + table("lambda", "Test", "targetLoad")
            + "[VeAnalyze]\nveAnalyzeMap = veTbl, lambdaTbl, afr1, ego1, { 1 }\n"
            + "veAnalyzeMap = ve2Tbl, lambdaTbl, afr2, ego2, { 1 }\n"
            + "veAnalyzeMap = missing, lambdaTbl, afr3, ego3, { 0 }\n"
            + "filter = minRPMFilter, \"Minimum RPM\", rpm, <, 15, , true\n"
            + "filter = std_Custom\n"
            + "[ControllerCommands]\ncmd_ltft_reset = \"Z\\x00\\x16\\x00\\x1e\"\n";
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getSignature()).thenReturn("test");
        when(meta.getPageIdentifier(1)).thenReturn(512);
        return IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8))), "", meta);
    }

    static ConfigurationImage image() {
        return new ConfigurationImage(new byte[]{
            10, 20, 30, 50, 80, 80, 80, 80, 100, 100, 100, 100, 90, 90, 110, 110, 0}, ByteOrder.LITTLE_ENDIAN);
    }

    @Test
    void offlineShowsOnlyActiveTablesAndDisablesCollection() throws Exception, IniParsingException {
        IniFileModel ini = model();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            context.setIniFileModelForOffline(ini);
            context.fireConfigImageChanged(image());
            VeAutotunePane pane = new VeAutotunePane(context, () -> System.nanoTime() / 1_000_000);
            pane.refresh();
            assertEquals(2, pane.tables.getTabCount());
            assertFalse(pane.collect.isEnabled());
            assertFalse(pane.review.isEnabled());
            assertFalse(pane.limits.use.isEnabled());
            assertEquals("80.0", grid(pane, 0).getValueAt(1, 2));
        });
    }

    static JTable grid(VeAutotunePane pane, int tab) {
        return find((java.awt.Container) pane.tables.getComponentAt(tab), JTable.class);
    }

    private static <T> T find(java.awt.Container parent, Class<T> type) {
        for (java.awt.Component child : parent.getComponents()) {
            if (type.isInstance(child)) {
                return type.cast(child);
            }
            if (child instanceof java.awt.Container) {
                T found = find((java.awt.Container) child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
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
        VeAutotunePane pane = new VeAutotunePane(context, () -> System.nanoTime() / 1_000_000);
        pane.refresh();
        assertNotNull(pane.session);
        return pane;
    }

    @Test
    void smoothingOnlyChangesTheCardAndOffImmediatelyRestoresRawReadings() throws Exception, IniParsingException {
        IniFileModel ini = model();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotunePane pane = connected(new UIContext(), ini, mock(BinaryProtocol.class));
            try {
                assertEquals(VeReadoutSmoother.Mode.NORMAL, pane.smoothing.getSelectedItem());
                VeCellGrid rear = (VeCellGrid) grid(pane, 0).getModel();
                Map<String, Double> values = poll();
                for (int i = 0; i < 80; i++) {
                    values.put("afr1", i < 40 ? 1.0 : i % 2 == 0 ? 0.96 : 1.04);
                    pane.pending.offer(1000 + i * 100, System.nanoTime(), values);
                }
                pane.refresh();
                double raw = pane.session.snapshot().tables.get(0).measured;
                assertEquals(1.04, pane.session.readout(0), 1e-9);
                assertEquals(2, pane.cockpit.cylinders.shownRowsForUnitTest());
                assertEquals(2, pane.cockpit.target.targets().size());
                assertNotEquals("", pane.cockpit.cylinders.rows.get(1).reading.now);
                pane.tables.setSelectedIndex(1);
                assertEquals("1.00", pane.cockpit.cylinders.rows.get(0).reading.now);
                assertTrue(rear.readings.getText().contains(String.format(java.util.Locale.ROOT, "%.3f", raw)));
                pane.smoothing.setSelectedItem(VeReadoutSmoother.Mode.OFF);
                assertEquals("1.04", pane.cockpit.cylinders.rows.get(0).reading.now);
                assertEquals(raw, pane.session.snapshot().tables.get(0).measured);
            } finally {
                pane.pauseFeed();
            }
        });
    }

    @Test
    void previewUsesEveryCollectedPollAcrossPauseAndResubscription() throws Exception, IniParsingException {
        IniFileModel ini = model();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            VeAutotunePane pane = connected(context, ini, mock(BinaryProtocol.class));
            try {
                assertTrue(SensorCentral.getInstance().getOutputChannelDemand().getChannels().contains("rpmvalue"),
                    "The delayed engine needs RPMValue in addition to the rpm axis");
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
                AutotuneSession.Result snapshot = session.snapshot();
                for (int bank = 0; bank < 2; bank++) {
                    AutotuneSession.Table table = snapshot.tables.get(bank);
                    assertEquals(1.0, table.target, 1e-6);
                    assertEquals(0, table.liveRow);
                    assertEquals(1, table.liveColumn);
                    assertEquals(String.format(java.util.Locale.ROOT, "%.1f", table.cell(0, 1).proposal.newVe),
                        grid(pane, bank).getValueAt(1, 2));
                }
                assertTrue(snapshot.tables.get(0).cell(0, 1).proposal.newVe > 80);
                assertTrue(snapshot.tables.get(1).cell(0, 1).proposal.newVe < 100);
                assertEquals("2 cells with data · 2 proposed changes", pane.summary.getText());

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
    void editsAffectFilterVerdictsAndVisibleProposalsWithoutWritingTheTune() throws Exception, IniParsingException {
        IniFileModel ini = model();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            BinaryProtocol ecu = mock(BinaryProtocol.class);
            VeAutotunePane pane = connected(context, ini, ecu);
            try {
                Map<String, Double> values = poll();
                pane.pending.offer(1000, 0, values);
                pane.refresh();
                pane.collect.doClick(0);
                JSpinner rpm = find(pane, JSpinner.class);
                rpm.setValue(25.0);
                for (int i = 1; i <= 100; i++) {
                    pane.pending.offer(1000 + i * 40, 0, values);
                }
                pane.refresh();
                assertTrue(chipTexts(pane).contains("Blocked"));
                assertEquals("80.0", grid(pane, 0).getValueAt(1, 2));
                assertTrue(pane.session.snapshot().tables.get(0).rejectedSeconds
                    .get(com.rusefi.autotune.RejectReason.FILTERED) > 2);
                rpm.setValue(15.0);
                for (int i = 101; i <= 400; i++) {
                    pane.pending.offer(1000 + i * 40, 0, values);
                }
                pane.refresh();
                assertTrue(chipTexts(pane).contains("Pass"));
                assertEquals("86.0", grid(pane, 0).getValueAt(1, 2));
                assertTrue(pane.review.isEnabled());
                assertTrue(pane.reviewText().contains("Burn separately"));
                VeApplyWindow window = new VeApplyWindow(pane, pane.session);
                int both = window.shown.learnedCells();
                JTable changes = find(window.content, JTable.class);
                assertEquals(both, changes.getRowCount());
                assertFalse(changes.isCellEditable(0, 4));
                ((JCheckBox) window.choices.getComponent(0)).doClick(0);
                assertTrue(window.shown.learnedCells() < both);
                assertEquals(window.shown.learnedCells(), changes.getRowCount());
                assertEquals(0, window.shown.banks.get(0).learned);
                assertEquals("86.0", grid(pane, 0).getValueAt(1, 2));
                VeCellGrid model = (VeCellGrid) grid(pane, 0).getModel();
                assertNotNull(model.view.results.getToolTipText());
                for (VeTableCells.View mode : VeTableCells.View.values()) {
                    ((JToggleButton) model.view.buttons.getComponent(mode.ordinal())).doClick(0);
                    assertEquals(mode, model.view.mode);
                    assertFalse(model.isCellEditable(1, 2));
                }
                assertEquals("Still off", model.getValueAt(1, 2));
                ((JToggleButton) model.view.buttons.getComponent(0)).doClick(0);
                pane.limits.step.setText("5");
                pane.limits.use.doClick(0);
                assertTrue(pane.limits.message.getText().contains("unchanged"));
                assertEquals("86.0", grid(pane, 0).getValueAt(1, 2));
                pane.limits.leaner.setText("2");
                pane.limits.use.doClick(0);
                assertEquals("84.0", grid(pane, 0).getValueAt(1, 2));
                pane.limits.defaults.doClick(0);
                assertEquals("86.0", grid(pane, 0).getValueAt(1, 2));
                assertArrayEquals(image().getContent(), ecu.getControllerConfiguration().getContent());
                rpm.setValue(25.0);
                pane.resetSession();
                assertEquals(25.0, find(pane, JSpinner.class).getValue());
                assertEquals("80.0", grid(pane, 0).getValueAt(1, 2));
            } finally {
                pane.pauseFeed();
                context.getLinkManager().setNotifyGlobalStatusOnClose(false).close();
            }
        });
    }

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

    private static String table(String name, String title, String load) {
        return "table = " + name + "Tbl, map, \"" + title + "\", 1\nxBins = rpmBins, rpm\nyBins = loadBins, " + load
            + "\nzBins = " + name + "\n";
    }


    @Test
    void liveReviewReadsTheSecondaryPageOnTheLinkQueue() throws Exception, IniParsingException {
        IniFileModel ini = trimModel();
        byte[] main = java.util.Arrays.copyOf(image().getContent(), 20);
        main[17] = 1;
        main[19] = 1;
        BinaryProtocol ecu = mock(BinaryProtocol.class);
        when(ecu.getControllerConfiguration()).thenReturn(new ConfigurationImage(main, ByteOrder.LITTLE_ENDIAN));
        java.nio.ByteBuffer page = java.nio.ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN);
        page.putFloat(4, 0.10f);
        when(ecu.readFromPage(512, 4, 32)).thenReturn(page.array());
        UIContext context = new UIContext();
        VeAutotunePane[] holder = new VeAutotunePane[1];
        SwingUtilities.invokeAndWait(() -> {
            context.iniFileState.setIniFileModelForTest(ini);
            context.getLinkManager().setBinaryProtocolForTests(ecu);
            VeAutotunePane pane = new VeAutotunePane(context, () -> System.nanoTime() / 1_000_000);
            holder[0] = pane;
            pane.refresh();
            Map<String, Double> values = poll();
            values.put("ltftLoadPending", 0.0);
            values.put("ltftLoadError", 0.0);
            pane.pending.offer(1000, 0, values);
            pane.refresh();
            assertTrue(pane.reviewText().contains("excludes trims"), pane.reviewText());
        });
        // The read enqueues its result on Swing before this barrier runs on the same link queue.
        context.getLinkManager().submit(() -> { }).get(5, java.util.concurrent.TimeUnit.SECONDS);
        SwingUtilities.invokeAndWait(() -> {
            VeAutotunePane pane = holder[0];
            try {
                assertTrue(pane.reviewText().contains("verified live LTFT"), pane.reviewText());
                assertEquals("88.0", grid(pane, 0).getValueAt(1, 2));
                assertEquals(80, main[5]);
            } finally {
                pane.pauseFeed();
            }
        });
    }

    @Test
    void confirmedApplyUsesOneTuneEditAndWaitsForRam() throws Exception, IniParsingException {
        IniFileModel ini = model();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            BinaryProtocol ecu = mock(BinaryProtocol.class);
            VeAutotunePane pane = connected(context, ini, ecu);
            List<ConfigurationImage> edits = new ArrayList<>();
            context.setTuneEditor(edit -> {
                ConfigurationImage target = image();
                edit.accept(target);
                edits.add(target);
                context.fireConfigImageChanged(target);
                return true;
            });
            try {
                pane.pending.offer(1000, 0, poll());
                pane.refresh();
                pane.collect.doClick(0);
                for (int i = 1; i <= 400; i++) {
                    pane.pending.offer(1000 + i * 40, 0, poll());
                }
                pane.refresh();
                AutotuneSession owner = pane.session;
                boolean[] selected = {true, false};
                pane.apply(owner, owner.selectedReview(selected), selected);
                assertTrue(edits.isEmpty());
                pane.collect.doClick(0);
                for (int i = 401; i <= 500; i++) {
                    pane.pending.offer(1000 + i * 40, 0, poll());
                }
                pane.refresh();
                long marksBefore = pane.memory.version();
                ApplyReview plan = owner.selectedReview(selected);
                pane.apply(owner, plan, selected);
                assertEquals(1, edits.size(), pane.applyState.getText());
                assertNotEquals(80, edits.get(0).getContent()[5]);
                assertEquals(100, edits.get(0).getContent()[9]);
                assertFalse(pane.applyState.getText().startsWith("Applied"));
                assertEquals(marksBefore, pane.memory.version());
                when(ecu.getControllerConfiguration()).thenReturn(edits.get(0));
                pane.pollApply();
                assertTrue(pane.applyState.getText().startsWith("Applied"), pane.applyState.getText());
                assertTrue(pane.memory.version() > marksBefore);
                List<ConfigurationImage> burns = new ArrayList<>();
                context.setTuneBurner(failed -> burns.add(context.getCurrentConfigurationImage()),
                    () -> false, () -> true);
                pane.refresh();
                pane.pending.offer(24000, 0, poll());
                pane.refresh();
                assertTrue(pane.burn.button.isEnabled());
                pane.burn.confirm(ecu, image());
                assertTrue(burns.isEmpty(), "stale confirmation");
                pane.burn.confirm(ecu, edits.get(0));
                assertEquals(1, burns.size());
                context.publishTuneBurn(burns.get(0), false);
                assertFalse(pane.applyState.getText().contains("acknowledged"));
                context.publishTuneBurn(burns.get(0), true);
                assertTrue(pane.applyState.getText().contains("acknowledged"));
                pane.apply(owner, plan, selected);
                assertEquals(1, edits.size());
            } finally {
                pane.pauseFeed();
            }
        });
    }

    static IniFileModel trimModel() throws IniParsingException {
        return model("ltft_correctionEnabled = bits, U08, 17, [0:0], \"no\", \"yes\"\n"
            + "cylinderBankSelect1 = scalar, U08, 18, \"\", 1, 1, 1, 2, 0\n"
            + "cylinderBankSelect2 = scalar, U08, 19, \"\", 1, 1, 1, 2, 0\n"
            + "page = 2\n"
            + "ltft_table_bank1 = array, F32, 4, [2x2], \"%\", 100, 0, -35, 35, 1\n"
            + "ltft_table_bank2 = array, F32, 20, [2x2], \"%\", 100, 0, -35, 35, 1\n");
    }

    @Test
    void trimApplyConfirmsRamBeforeClearingAndReadsBack(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder)
            throws Exception, IniParsingException {
        exerciseTrimApply(folder, true);
    }

    @Test
    void missingTrimResetReplyLeavesRecoveryOnlyForThatEcu(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder)
            throws Exception, IniParsingException {
        exerciseTrimApply(folder, false);
    }

    private void exerciseTrimApply(java.nio.file.Path folder, boolean acknowledge) throws Exception, IniParsingException {
        IniFileModel ini = trimModel();
        byte[] main = java.util.Arrays.copyOf(image().getContent(), 20);
        main[17] = 1;
        main[19] = 1;
        BinaryProtocol ecu = mock(BinaryProtocol.class);
        com.rusefi.io.serial.SerialIoStream stream = mock(com.rusefi.io.serial.SerialIoStream.class);
        when(stream.getUsbSerialNumber()).thenReturn("unit-test");
        when(ecu.getStream()).thenReturn(stream);
        java.util.concurrent.atomic.AtomicReference<ConfigurationImage> ram =
            new java.util.concurrent.atomic.AtomicReference<>(new ConfigurationImage(main, ByteOrder.LITTLE_ENDIAN));
        when(ecu.getControllerConfiguration()).thenAnswer(call -> ram.get());
        java.nio.ByteBuffer page = java.nio.ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN);
        page.putFloat(0, 0.10f);
        page.putFloat(16, -0.10f);
        List<String> events = new java.util.concurrent.CopyOnWriteArrayList<>();
        when(ecu.readFromPage(512, 4, 32)).thenAnswer(call -> {
            events.add("read");
            return page.array().clone();
        });
        when(ecu.executeCommand('Z', new byte[]{0, 22, 0, 30}, "cmd_ltft_reset")).thenAnswer(call -> {
            events.add("clear");
            if (!acknowledge) {
                return null;
            }
            java.util.Arrays.fill(page.array(), (byte) 0);
            return new byte[]{(byte) com.rusefi.config.generated.Integration.TS_RESPONSE_OK};
        });
        UIContext context = new UIContext();
        VeAutotunePane[] holder = new VeAutotunePane[1];
        List<Object> groups = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            context.iniFileState.setIniFileModelForTest(ini);
            context.getLinkManager().setBinaryProtocolForTests(ecu);
            context.setGroupedTuneEditor((edit, group) -> {
                ConfigurationImage target = ram.get().clone();
                edit.accept(target);
                groups.add(group);
                ram.set(target);
                context.fireConfigImageChanged(target);
                events.add("edit");
                return true;
            });
            VeAutotunePane pane = new VeAutotunePane(context, () -> System.nanoTime() / 1_000_000);
            pane.recoveryDirectory = folder;
            holder[0] = pane;
            pane.refresh();
            Map<String, Double> values = poll();
            values.put("ltftLoadPending", 0.0);
            values.put("ltftLoadError", 0.0);
            pane.pending.offer(1000, 0, values);
            pane.refresh();
            pane.collect.doClick(0);
            for (int i = 1; i <= 400; i++) {
                pane.pending.offer(1000 + i * 40, 0, values);
            }
            pane.collect.doClick(0);
            values.put("RPMValue", 0.0);
            for (int i = 401; i <= 500; i++) {
                pane.pending.offer(1000 + i * 40, 0, values);
            }
            pane.refresh();
        });
        context.getLinkManager().submit(() -> { }).get(5, java.util.concurrent.TimeUnit.SECONDS);
        SwingUtilities.invokeAndWait(() -> {
            VeAutotunePane pane = holder[0];
            boolean[] selected = {true, true};
            ApplyReview plan = pane.session.selectedReview(selected);
            assertNull(pane.applyProblem(pane.session, plan));
            events.clear();
            pane.apply(pane.session, plan, selected);
        });
        for (int i = 0; i < 6; i++) {
            context.getLinkManager().submit(() -> { }).get(5, java.util.concurrent.TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(() -> holder[0].pollApply());
        }
        if (!acknowledge) {
            SwingUtilities.invokeAndWait(() -> {
                holder[0].pauseFeed();
                assertFalse(holder[0].burn.button.isEnabled());
                assertEquals(java.util.Arrays.asList("read", "edit", "read", "clear"), events);
            });
            AutotuneSession reopened = new AutotuneSession(ini, ram.get());
            assertEquals(TrimRecovery.Action.WAIT, reopened.recovery(folder, "unit-test").inspect(null, ram.get()));
            assertEquals(TrimRecovery.Action.NONE, reopened.recovery(folder, "other").inspect(null, ram.get()));
            return;
        }
        SwingUtilities.invokeAndWait(() -> {
            holder[0].pauseFeed();
            assertEquals(java.util.Arrays.asList("read", "edit", "read", "clear", "read", "edit", "read"),
                events, holder[0].applyState.getText());
            assertSame(groups.get(0), groups.get(1));
        });
    }
}
