package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.console.TabbedPanel;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import java.awt.event.HierarchyEvent;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Live tuning goes on while another console tab is in front: hiding the tab is no Stop. Start to Stop is the
 * operator's call; only a pane that does not tune live rests while hidden.
 */
class VeAutotuneHiddenTabTest {
    private static final boolean METRIC = true;

    private static Map<String, Double> lean() {
        return frame(METRIC, 2000, 50, 1.08, 1.08);
    }

    /** The Start window says what Stop does and that live tuning goes on in other tabs, not that leaving ends it. */
    @Test
    void theStartWindowSaysLiveTuningGoesOnInOtherTabs() {
        String text = VeLiveWindow.text(VeLimits.DEFAULTS, "from 75 kPa", true, false, true, false);
        assertTrue(text.endsWith("Stop ends writing at once. Live tuning goes on while you work in other tabs; closing "
            + "the console or this tab ends it."), text);
        assertFalse(text.contains("leaving the VE Autotune tab"), text);
    }

    /** The tab shows, with a refresh timer that never fires on its own: the test ticks the pane itself. */
    private static void show(VeAutotuneLivePaneTest.Rig rig) {
        rig.pane.timer.setInitialDelay(Integer.MAX_VALUE);
        rig.pane.timer.setDelay(Integer.MAX_VALUE);
        rig.pane.showingChanged(true);
        assertTrue(rig.pane.timer.isRunning());
    }

    /** Leaves the pane idle and hidden, with its timer stopped. */
    private static void finish(VeAutotuneLivePaneTest.Rig rig) {
        if (rig.pane.liveActive()) {
            rig.pane.start.doClick();
        }
        rig.pane.showingChanged(false);
        rig.pane.refresh();
        assertFalse(rig.pane.timer.isRunning());
    }

    @Test
    void hidingTheTabKeepsLiveTuningWriting() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                null);
            show(rig);
            try {
                rig.frames(lean(), 1);
                double before = rig.rear(1, 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                int edits = rig.ecu.edits;

                rig.pane.showingChanged(false);
                String text = rig.pane.liveState.getText();
                assertTrue(rig.pane.liveActive(), text);
                assertFalse(text.contains("you left the VE Autotune tab"), text);
                assertEquals("Stop", rig.pane.start.getText());
                assertTrue(rig.pane.timer.isRunning(), "the refresh timer goes on while hidden");
                assertTrue(rig.pane.listensForTests(), "live frames go on coming in while hidden");

                // A due cell is written while hidden: 8 % lean, one step of 5 %, then the rest.
                rig.frames(lean(), 12);
                rig.pane.refresh();
                assertTrue(rig.ecu.edits > edits, rig.ecu.edits + " writes");
                assertEquals(before * 1.08, rig.rear(1, 1), 0.15);
                assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
                assertTrue(rig.pane.listensForTests());

                // Back on the tab: the session shows as it is, nothing lost.
                int written = rig.ecu.edits;
                rig.pane.showingChanged(true);
                assertTrue(rig.pane.liveActive());
                assertEquals("Stop", rig.pane.start.getText());
                assertEquals(written, rig.ecu.edits);
                assertTrue(rig.pane.timer.isRunning());
            } finally {
                finish(rig);
            }
        });
    }

    @Test
    void aPendingStartSurvivesHidingTheTab() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image,
                new double[][][]{trims(0.04), trims(-0.02)});
            try {
                rig.stopped();
                rig.pane.moveTrims.doClick();
                assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
                // Undo in Tuning back to the VE from before the move: Start first finishes the move.
                rig.ecu.undoTo(image);
                rig.context.fireConfigImageChanged(rig.ecu.working);
                rig.pane.refresh();
                rig.ecu.running = false;
                rig.stopped();
                rig.ecu.upload = false;
                rig.pane.start.doClick();
                assertTrue(rig.pane.sequence.busy(), "the move waits for the upload");
                assertFalse(rig.pane.liveActive());

                rig.pane.showingChanged(false);
                String text = rig.pane.liveState.getText();
                assertFalse(text.contains("you left the VE Autotune tab"), text);
                for (int i = 0; i < 10; i++) {
                    rig.ecu.write();
                    rig.time += 0.1;
                    rig.pane.tickApply(rig.time);
                }
                assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
                assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText() + " | " + rig.notes);
                assertEquals("Stop", rig.pane.start.getText());
            } finally {
                finish(rig);
            }
        });
    }

    @Test
    void liveTuningThatEndsWhileHiddenLeavesThePaneIdleAndSaysWhy() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                null);
            show(rig);
            try {
                rig.frames(lean(), 1);
                rig.pane.start.doClick();
                rig.frames(lean(), 5);
                assertTrue(rig.ecu.edits >= 1);
                rig.pane.showingChanged(false);
                assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
                assertTrue(rig.pane.timer.isRunning());

                // Something ends the session while another tab is in front: here the VE load axis changed in Tuning.
                rig.ecu.edit(image -> image.getContent()[10] = 25);
                rig.pane.refresh();
                assertFalse(rig.pane.liveActive());
                assertFalse(rig.pane.timer.isRunning(), "idle and hidden: the timer rests");
                assertFalse(rig.pane.listensForTests(), "idle and hidden: no frames come in");
                String ended = String.format(VeAutotunePane.STRUCTURAL, VeTuneChange.A_SETTING);
                String text = rig.pane.liveState.getText();
                assertTrue(text.startsWith(ended), text);

                // Back on the tab: the true end message.
                rig.pane.showingChanged(true);
                text = rig.pane.liveState.getText();
                assertTrue(text.startsWith(ended), text);
                assertFalse(text.contains("you left the VE Autotune tab"), text);
                assertEquals(VeAutotunePane.START, rig.pane.start.getText());
            } finally {
                finish(rig);
            }
        });
    }

    @Test
    void theTabTitleSaysLiveWhileLiveTuningRuns() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                null);
            // As the console builds the tab: the tab keeps its own title, a label shows it.
            JTabbedPane tabs = new JTabbedPane();
            tabs.addTab("Tuning", new JPanel());
            tabs.addTab("VE Autotune", rig.pane);
            JLabel title = new JLabel("VE Autotune");
            tabs.setTabComponentAt(1, title);
            try {
                rig.frames(lean(), 1);
                assertEquals("VE Autotune", title.getText());
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive());
                assertEquals("VE Autotune" + VeAutotunePane.LIVE_TAB_MARKER, title.getText());
                assertEquals("VE Autotune - LIVE", title.getText());

                tabs.setSelectedIndex(0);
                rig.pane.showingChanged(false);
                rig.frames(lean(), 2);
                assertEquals("VE Autotune - LIVE", title.getText(), "seen from the other tab");
                // Every lookup by the tab's name still finds it.
                assertEquals(1, tabs.indexOfTab("VE Autotune"));
                assertEquals("VE Autotune", tabs.getTitleAt(1));

                rig.pane.start.doClick();
                assertFalse(rig.pane.liveActive());
                assertEquals("VE Autotune", title.getText());
            } finally {
                finish(rig);
            }
        });
    }

    /** Start finishing an undone move of the learned trims, its upload held: live tuning waits to begin. */
    private static VeAutotuneLivePaneTest.Rig pendingStart(IniFileModel ini) {
        ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image,
            new double[][][]{trims(0.04), trims(-0.02)});
        rig.stopped();
        rig.pane.moveTrims.doClick();
        assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
        rig.ecu.undoTo(image);
        rig.context.fireConfigImageChanged(rig.ecu.working);
        rig.pane.refresh();
        rig.ecu.running = false;
        rig.stopped();
        rig.ecu.upload = false;
        return rig;
    }

    /** Lets the held upload land; live tuning then begins. */
    private static void landMove(VeAutotuneLivePaneTest.Rig rig) {
        for (int i = 0; i < 10; i++) {
            rig.ecu.write();
            rig.time += 0.1;
            rig.pane.tickApply(rig.time);
        }
    }

    /** A start that waits for the move writes later, maybe with another tab in front: the marker shows from Start. */
    @Test
    void theTabTitleSaysLiveWhileAStartWaitsForTheMove() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = pendingStart(ini);
            JTabbedPane tabs = new JTabbedPane();
            tabs.addTab("Tuning", new JPanel());
            tabs.addTab("VE Autotune", rig.pane);
            JLabel title = new JLabel("VE Autotune");
            tabs.setTabComponentAt(1, title);
            try {
                assertEquals("VE Autotune", title.getText());
                rig.pane.start.doClick();
                assertTrue(rig.pane.sequence.busy(), "the move waits for the upload");
                assertFalse(rig.pane.liveActive());
                assertEquals("VE Autotune - LIVE", title.getText(), "pending");

                tabs.setSelectedIndex(0);
                rig.pane.showingChanged(false);
                landMove(rig);
                assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText() + " | " + rig.notes);
                assertEquals("VE Autotune - LIVE", title.getText(), "live");

                rig.pane.start.doClick();
                assertFalse(rig.pane.liveActive());
                assertEquals("VE Autotune", title.getText(), "ended");
            } finally {
                finish(rig);
            }
        });
    }

    /** Closing the console while a start waits for the move: nothing begins later, the marker goes, the pane rests. */
    @Test
    void closingTheConsoleDropsAPendingStart() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = pendingStart(ini);
            JTabbedPane tabs = new JTabbedPane();
            tabs.addTab("VE Autotune", rig.pane);
            JLabel title = new JLabel("VE Autotune");
            tabs.setTabComponentAt(0, title);
            show(rig);
            try {
                rig.pane.start.doClick();
                assertTrue(rig.pane.sequence.busy(), "the move waits for the upload");

                rig.pane.showingChanged(false);
                rig.pane.displayabilityLost(false);
                String text = rig.pane.liveState.getText();
                assertTrue(text.contains("Live tuning did not start: " + VeAutotunePane.CONSOLE_CLOSED + "."), text);
                assertEquals("VE Autotune", title.getText());
                assertFalse(rig.pane.timer.isRunning());
                assertFalse(rig.pane.listensForTests());

                landMove(rig);
                assertFalse(rig.pane.liveActive(), "live tuning does not begin after the close");
                assertFalse(rig.pane.listensForTests());
                assertEquals("VE Autotune", title.getText());
                rig.frames(lean(), 3);
                assertFalse(rig.pane.liveActive());
            } finally {
                finish(rig);
            }
        });
    }

    /**
     * A tab dragged to a new place leaves its window for a moment while the window stays open: live tuning goes on.
     * A pane still out of every window once the move is done ends live tuning.
     */
    @Test
    void aTabMovedInsideItsOpenWindowKeepsLiveTuning() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotuneLivePaneTest.Rig[] holder = new VeAutotuneLivePaneTest.Rig[1];
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                null);
            holder[0] = rig;
            show(rig);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            // Back in the tab row by the time the move is done.
            rig.pane.displayable = () -> true;
            rig.pane.displayabilityLost(true);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertTrue(rig.pane.timer.isRunning());
        });
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = holder[0];
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertTrue(rig.pane.timer.isRunning());
            assertTrue(rig.pane.listensForTests());
            // Taken out for good.
            rig.pane.displayable = () -> false;
            rig.pane.displayabilityLost(true);
            assertTrue(rig.pane.liveActive(), "decided once the move is done");
        });
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = holder[0];
            try {
                String text = rig.pane.liveState.getText();
                assertFalse(rig.pane.liveActive(), text);
                assertTrue(text.contains("Live tuning stopped: " + VeAutotunePane.TAB_CLOSED + "."), text);
                assertFalse(rig.pane.timer.isRunning());
                assertFalse(rig.pane.listensForTests());
                assertFalse(rig.pane.collect.isSelected(), "a closed tab no longer collects");
                // The closed pane counts as hidden: a later refresh leaves it resting.
                rig.pane.refresh();
                assertFalse(rig.pane.listensForTests(), "a refresh after the close takes no frames");
                assertFalse(rig.pane.timer.isRunning());
            } finally {
                finish(rig);
            }
        });
    }

    /**
     * The console's own signal: disposing the window takes the pane out of every window, and the hierarchy listener
     * hears it. Headless the pane is never displayable and has no window, as in a disposed console: live tuning ends.
     */
    @Test
    void theWindowsDisposeEventEndsLiveTuning() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                null);
            show(rig);
            JTabbedPane tabs = new JTabbedPane();
            tabs.addTab("VE Autotune", rig.pane);
            try {
                rig.frames(lean(), 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                assertFalse(rig.pane.isDisplayable());
                assertNull(SwingUtilities.getWindowAncestor(rig.pane));

                rig.pane.dispatchEvent(new HierarchyEvent(rig.pane, HierarchyEvent.HIERARCHY_CHANGED, rig.pane, tabs,
                    HierarchyEvent.DISPLAYABILITY_CHANGED | HierarchyEvent.SHOWING_CHANGED));
                String text = rig.pane.liveState.getText();
                assertFalse(rig.pane.liveActive(), text);
                assertTrue(text.contains("Live tuning stopped: " + VeAutotunePane.CONSOLE_CLOSED + "."), text);
                assertFalse(rig.pane.timer.isRunning());
                assertFalse(rig.pane.listensForTests());
            } finally {
                finish(rig);
            }
        });
    }

    /** A start that waits for the move and then does not begin takes the marker off again. */
    @Test
    void aPendingStartThatFailsTakesTheMarkerOff() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = pendingStart(ini);
            JTabbedPane tabs = new JTabbedPane();
            tabs.addTab("VE Autotune", rig.pane);
            JLabel title = new JLabel("VE Autotune");
            tabs.setTabComponentAt(0, title);
            try {
                rig.pane.start.doClick();
                assertTrue(rig.pane.sequence.busy(), "the move waits for the upload");
                assertEquals("VE Autotune - LIVE", title.getText(), "pending");

                // The upload stays held until the move gives up.
                for (int i = 0; i < 2000 && rig.pane.sequence.phase() != VeApplySequence.Phase.FAILED; i++) {
                    rig.time += 0.1;
                    rig.pane.tickApply(rig.time);
                }
                assertEquals(VeApplySequence.Phase.FAILED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
                assertFalse(rig.pane.liveActive());
                String text = rig.pane.liveState.getText();
                assertTrue(text.startsWith("Live tuning did not start:"), text);
                assertEquals("VE Autotune", title.getText(), "a start that did not begin is no live tuning");
            } finally {
                finish(rig);
            }
        });
    }

    /** The marker finds the title label also inside a tab component that wraps it, as a closable tab's does. */
    @Test
    void theMarkerShowsOnAWrappedTitleLabel() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                null);
            JTabbedPane tabs = new JTabbedPane();
            tabs.addTab("VE Autotune", rig.pane);
            JPanel wrapper = new JPanel();
            JPanel inner = new JPanel();
            JLabel title = new JLabel("VE Autotune");
            inner.add(title);
            wrapper.add(inner);
            wrapper.add(new JButton("x"));
            tabs.setTabComponentAt(0, wrapper);
            try {
                rig.frames(lean(), 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive());
                assertEquals("VE Autotune - LIVE", title.getText());
                rig.pane.start.doClick();
                assertEquals("VE Autotune", title.getText());
            } finally {
                finish(rig);
            }
        });
    }

    /** With the console's own tab row: the marker shows on the title it builds, and the name stays the key. */
    @Test
    void theMarkerShowsInTheConsolesTabRow() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                null);
            TabbedPanel panel = new TabbedPanel(new UIContext());
            panel.addTab("Tuning", new JPanel());
            panel.insertTab("VE Autotune", rig.pane, 1);
            JTabbedPane tabs = panel.tabbedPane;
            try {
                rig.frames(lean(), 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive());
                assertEquals(1, tabs.indexOfTab("VE Autotune"));
                assertEquals("VE Autotune - LIVE", labelText(tabs.getTabComponentAt(1)),
                    "the marker must show on the console's tab title");
                rig.pane.start.doClick();
                assertEquals("VE Autotune", labelText(tabs.getTabComponentAt(1)));
            } finally {
                finish(rig);
            }
        });
    }

    private static String labelText(java.awt.Component tabComponent) {
        assertTrue(tabComponent instanceof JLabel, String.valueOf(tabComponent));
        return ((JLabel) tabComponent).getText();
    }
}
