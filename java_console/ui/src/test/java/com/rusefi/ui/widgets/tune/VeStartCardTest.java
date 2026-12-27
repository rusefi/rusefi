package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.ltftCorrecting;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.suspendSettings;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.*;

/** [tag:ve_start_at_once] What the Before you start card says, when, and where it stands. */
class VeStartCardTest {
    private static final boolean METRIC = true;
    private static final String TARGET =
        "Target \u03bb in your table: 1.00 at the lowest load, 1.00 at the highest load.";
    private static final String ALWAYS = VeStartLines.LEAK + "\n" + VeStartLines.FUEL + " " + VeStartCopy.START_LINE
        + "\n" + VeStartLines.STOP + "\n";

    private interface OnRig {
        void run(VeAutotuneLivePaneTest.Rig rig) throws Exception;
    }

    private static Map<String, Double> lean() {
        return frame(METRIC, 2000, 50, 1.08, 1.08);
    }

    private static void onRig(IniFileModel ini, ConfigurationImage image, double trim, OnRig test) throws Exception {
        SwingUtilities.invokeAndWait(() -> run(ini, image, trim, new Node(), test));
    }

    private static void run(IniFileModel ini, ConfigurationImage image, double trim, Node settings, OnRig test) {
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image,
            new double[][][]{trims(trim), trims(trim)}, settings);
        rig.ecu.burner = burned -> { };
        rig.pane.statusClock = () -> rig.time;
        try {
            test.run(rig);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static void onRig(OnRig test) throws Exception, IniParsingException {
        onRig(VeAutotuneTestModel.ini(), VeAutotuneTestModel.image(METRIC), 0, test);
    }

    private static String facts(VeAutotuneLivePaneTest.Rig rig) {
        assertTrue(rig.pane.introCard.isVisible());
        return rig.pane.introCard.factsForUnitTest();
    }

    private static void start(VeAutotuneLivePaneTest.Rig rig) {
        rig.pane.start.doClick();
        assertTrue(rig.pane.liveActive(), rig.notes.toString());
    }

    private static void stop(VeAutotuneLivePaneTest.Rig rig) {
        rig.pane.start.doClick();
        assertFalse(rig.pane.liveActive());
    }

    @Test
    void theCardSaysWhatToKnowBeforeStart() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.frames(lean(), 1);
            assertEquals(ALWAYS + TARGET + "\n", facts(rig));
            assertTrue(rig.pane.introCard.whatStartDoes.isVisible());
            assertEquals("What Start does", rig.pane.introCard.whatStartDoes.getText());
            assertSame(rig.pane.introCard.whatStartDoes, rig.pane.introCard.dontShow.getParent().getComponent(0));
        });
        assertEquals(3, VeIntroCard.HOW_TO_RIDE.length);
        assertEquals("If a card turns red and says LEAN, back off the throttle.", VeIntroCard.HOW_TO_RIDE[2]);
    }

    @Test
    void withoutTablesTheCardIsAsBefore() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotunePane pane = new VeAutotunePane(new UIContext(), VeOldLimits.node());
            pane.refresh();
            assertTrue(pane.introCard.isVisible());
            assertEquals("", pane.introCard.factsForUnitTest());
            assertFalse(pane.introCard.whatStartDoes.isVisible());
        });
    }

    @Test
    void roadTrimsAreSaidOnlyWhereMoveTrimsCanMoveThem() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = ltftCorrecting(VeAutotuneTestModel.image(METRIC));
        String road = VeStartLines.ROAD + "\n";
        onRig(ini, image, -0.04, rig -> {
            rig.frames(lean(), 1);
            assertEquals(road + ALWAYS + TARGET + "\n", facts(rig));
            start(rig);
            rig.pane.howItWorks.doClick();
            rig.frames(lean(), 0.5);
            assertFalse(facts(rig).contains(road), "a session runs");
        });
        onRig(ini, image, 0, rig -> {
            rig.frames(lean(), 1);
            assertEquals(ALWAYS + TARGET + "\n", facts(rig), "nothing learned");
        });
        onRig(ini, VeAutotuneTestModel.image(METRIC), -0.04, rig -> {
            rig.frames(lean(), 1);
            assertFalse(facts(rig).contains(road), "the tune adds no trims");
        });
        ConfigurationImage override = image.clone();
        // veOverrideMode: TPS, while the trims stay on speed density's MAP.
        override.getContent()[138] = 2;
        onRig(ini, override, -0.04, rig -> {
            rig.frames(lean(), 1);
            assertTrue(facts(rig).startsWith(VeStartLines.LEAK), facts(rig));
        });
        IniFileModel noClear = org.mockito.Mockito.mock(IniFileModel.class,
            org.mockito.AdditionalAnswers.delegatesTo(ini));
        org.mockito.Mockito.doReturn(java.util.Collections.emptyMap()).when(noClear).getControllerCommands();
        assertNull(VeLtftTrims.resetCommand(noClear));
        onRig(noClear, image, -0.04, rig -> {
            rig.frames(lean(), 1);
            assertTrue(facts(rig).startsWith(VeStartLines.LEAK), facts(rig));
        });
    }

    /** [tag:ve_trim_move] The move stopped before its clear: the trims are still there; the cylinder cards say what to do. */
    @Test
    void roadTrimsAreNotSaidWhileAMoveIsUnfinished() throws Exception, IniParsingException {
        onRig(VeAutotuneTestModel.ini(), ltftCorrecting(VeAutotuneTestModel.image(METRIC)), 0.04, rig -> {
            rig.stopped();
            assertTrue(facts(rig).contains(VeStartLines.ROAD), "before the move");
            rig.ecu.upload = false;
            rig.pane.moveTrims.doClick();
            // Positive trims: the richer VE goes first. The engine starts before it is in the ECU, so nothing is cleared.
            rig.ecu.running = true;
            rig.frames(lean(), 0.3);
            assertEquals(VeApplySequence.Phase.FAILED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            assertNotNull(rig.pane.storedDebt);
            assertTrue(rig.pane.storedDebt.moving);
            assertEquals(0, rig.ecu.resets, "the trims were not cleared");
            assertTrue(rig.pane.moveTrims.isVisible(), "there are trims to move");
            assertEquals(ALWAYS + TARGET + "\n", facts(rig));
        });
    }

    @Test
    void theWaitAfterStopIsSaidWhereClosedLoopComesBack() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        for (boolean detector : new boolean[]{true, false}) {
            for (boolean closedLoop : new boolean[]{true, false}) {
                for (boolean learning : new boolean[]{true, false}) {
                    ConfigurationImage image = suspendSettings(ltftCorrecting(VeAutotuneTestModel.image(METRIC)), detector,
                        closedLoop, false, 1, learning);
                    onRig(ini, image, 0, rig -> {
                        rig.frames(lean(), 1);
                        assertEquals(ALWAYS + (detector && closedLoop ? VeStartLines.AFTER_STOP + "\n" : "") + TARGET + "\n",
                            facts(rig), detector + " " + closedLoop + " " + learning);
                    });
                }
            }
        }
    }

    @Test
    void aPreviewKeepsTheCardAndStartHidesIt() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.frames(lean(), 1);
            assertTrue(facts(rig).startsWith(ALWAYS), "before");
            rig.pane.preview.doClick();
            assertTrue(rig.pane.collect.isSelected());
            rig.frames(lean(), 1);
            assertTrue(facts(rig).startsWith(ALWAYS), "during");
            rig.pane.preview.doClick();
            assertFalse(rig.pane.collect.isSelected());
            rig.frames(lean(), 1);
            assertTrue(facts(rig).startsWith(ALWAYS), "after");
            rig.pane.preview.doClick();
            start(rig);
            assertFalse(rig.pane.introCard.isVisible(), "a session started: it has done its job");
            rig.frames(lean(), 1);
            stop(rig);
            assertFalse(rig.pane.introCard.isVisible());
            rig.pane.preview.doClick();
            rig.frames(lean(), 1);
            assertFalse(rig.pane.introCard.isVisible(), "nor with a later preview");
        });
        onRig(rig -> {
            rig.frames(lean(), 1);
            rig.pane.preview.doClick();
            rig.pane.introCard.hide.doClick();
            assertFalse(rig.pane.introCard.isVisible());
            rig.frames(lean(), 1);
            rig.pane.preview.doClick();
            rig.frames(lean(), 1);
            assertFalse(rig.pane.introCard.isVisible(), "for good");
        });
    }

    @Test
    void aRefusedStartKeepsTheCard() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.frames(lean(), 1);
            rig.context.tuneWriteSettings.setManual(true);
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            assertTrue(rig.pane.introCard.isVisible());
        });
    }

    /** [tag:ve_result_card] The card before Start and the result after Stop share one place. */
    @Test
    void theCardAndTheResultNeverShowTogether() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.frames(lean(), 1);
            assertCards(rig, true, false, "before");
            rig.pane.preview.doClick();
            assertCards(rig, true, false, "preview");
            rig.frames(lean(), 1);
            rig.pane.preview.doClick();
            assertCards(rig, true, false, "preview paused");
            start(rig);
            assertCards(rig, false, false, "live");
            rig.frames(lean(), 2);
            assertCards(rig, false, false, "live");
            stop(rig);
            assertCards(rig, false, true, "stopped");
            rig.pane.howItWorks.doClick();
            assertCards(rig, true, false, "How it works goes first");
            rig.pane.howItWorks.doClick();
            assertCards(rig, false, true, "and gives the place back");
        });
        onRig(rig -> {
            rig.frames(lean(), 1);
            start(rig);
            rig.frames(lean(), 1);
            stop(rig);
            assertCards(rig, false, true, "stopped");
            rig.pane.preview.doClick();
            assertCards(rig, false, false, "Preview only closes the result and does not bring the card back");
            rig.pane.preview.doClick();
            start(rig);
            rig.frames(lean(), 1);
            stop(rig);
            assertCards(rig, false, true, "stopped again");
            start(rig);
            assertCards(rig, false, false, "the next Start closes it");
            stop(rig);
            assertCards(rig, false, true, "stopped");
            rig.pane.resultCard.ok.doClick();
            assertCards(rig, false, false, "OK");
        });
    }

    private static void assertCards(VeAutotuneLivePaneTest.Rig rig, boolean before, boolean result, String when) {
        rig.pane.tableView.cells().invalidate();
        rig.pane.refresh();
        assertEquals(before, rig.pane.introCard.isVisible(), when + ": the card before Start");
        assertEquals(result, rig.pane.resultCard.isVisible(), when + ": the result");
    }

    @Test
    void theLinesFollowTheTargetTable() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.frames(lean(), 1);
            rig.ecu.edit(image -> Arrays.fill(image.getContent(), 116, 121, (byte) 140));
            rig.pane.refresh();
            rig.frames(lean(), 0.1);
            assertEquals(ALWAYS + "Target \u03bb in your table: 0.95 at the lowest load, 1.00 at the highest load.\n",
                facts(rig));
        });
    }

    private static void sized(JComponent c, int width, int height) {
        c.setSize(width, height);
        for (int i = 0; i < 3; i++) {
            layoutAll(c);
        }
    }

    private static void layoutAll(Component c) {
        c.doLayout();
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) {
                layoutAll(child);
            }
        }
    }

    private static void withFont(float scale, Runnable body) {
        Font normal = UIManager.getFont("Label.font");
        Font base = normal != null ? normal : new JLabel().getFont();
        // Null when the font was the look and feel's own: that value put back would stay over every later theme.
        Object own = UIManager.put("Label.font",
            new javax.swing.plaf.FontUIResource(base.deriveFont(base.getSize2D() * scale)));
        try {
            body.run();
        } finally {
            UIManager.put("Label.font", own);
        }
    }

    /** The card's shown lines under the columns, top to bottom, and in {@code columns} what stands beside or over them. */
    private static List<VeMessageArea> lines(VeIntroCard card, List<Component> columns) {
        List<String> texts = Arrays.asList(card.factsForUnitTest().split("\n"));
        List<VeMessageArea> lines = new ArrayList<>();
        for (Component c : ((Container) card.scroll.getViewport().getView()).getComponents()) {
            if (c instanceof VeMessageArea && texts.contains(((VeMessageArea) c).text())) {
                lines.add((VeMessageArea) c);
            } else if (c.isVisible()) {
                columns.add(c);
            }
        }
        assertEquals(texts.size(), lines.size());
        return lines;
    }

    private static void assertCardFits(VeAutotunePane pane, String at, boolean row) {
        VeIntroCard card = pane.introCard;
        Component view = card.scroll.getViewport().getView();
        List<Component> columns = new ArrayList<>();
        List<VeMessageArea> lines = lines(card, columns);
        int y = 0;
        for (VeMessageArea line : lines) {
            assertTrue(line.getY() >= y, at + ": one below the other");
            y = line.getY() + line.getHeight();
            assertEquals(0, line.getX(), at);
            FontMetrics metrics = line.getFontMetrics(line.getFont());
            List<String> wrapped = line.wrapped(metrics, line.getWidth());
            assertEquals(wrapped.size() * metrics.getHeight(), line.getHeight(), at + ": " + wrapped);
            assertFalse(wrapped.get(wrapped.size() - 1).endsWith(VeMessageArea.MORE), at + ": cut: " + wrapped);
            for (Component column : columns) {
                assertFalse(column.getBounds().intersects(line.getBounds()), at + ": " + line.text());
            }
        }
        assertTrue(view.getHeight() >= y, at + ": " + view.getHeight() + " < " + y);
        boolean lower = card.getHeight() < card.heightFor(card.getWidth());
        assertEquals(lower, view.getHeight() > card.scroll.getViewport().getHeight(), at + ": scrolls when it must");
        assertTrue(pane.tableView.getHeight() >= pane.tableView.choicesHeight(), at + ": the choices stay");
        if (row) {
            assertTrue(pane.tableView.getHeight() >= pane.tableView.heightFor(VeAutotunePane.ROWS_UNDER_CHECKLIST),
                at + ": and a row of the table: " + pane.tableView.getHeight());
        }
    }

    @Test
    void nothingIsCutAndTheTableKeepsItsPlace() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        // The most lines: W6 and W16 too.
        ConfigurationImage image = suspendSettings(ltftCorrecting(VeAutotuneTestModel.image(METRIC)), true, true, false, 1,
            true);
        // In the console's own look: its font is the one the card is measured with.
        VeCellGridLookTest.withTheme(false, () -> {
            for (float scale : new float[]{1, 1.5f}) {
                withFont(scale, () -> run(ini, image, -0.04, new Node(), rig -> {
                    VeAutotunePane pane = rig.pane;
                    pane.statusStrip.updateUI();
                    rig.frames(lean(), 1);
                    assertEquals(6, facts(rig).split("\n").length, facts(rig));
                    for (boolean collects : new boolean[]{false, true}) {
                        if (collects) {
                            pane.preview.doClick();
                            rig.frames(lean(), 1);
                            assertTrue(pane.collect.isSelected());
                        }
                        for (Dimension size : new Dimension[]{new Dimension(1350, 643), new Dimension(1256, 532)}) {
                            // Straight from the size before in the console's font on Windows, Segoe UI. With some
                            // other fonts a line wrapped at a narrower size before leaves a scroll bar that is not
                            // needed: those start from a wide pane, where no line wraps.
                            if (!"Segoe UI".equals(UIManager.getFont("Label.font").getFamily())) {
                                sized(pane, 4000, 2000);
                            }
                            sized(pane, size.width, size.height);
                            assertCardFits(pane, scale + " " + size.width + "x" + size.height + (collects ? " preview" : ""),
                                size.width == 1350);
                        }
                    }
                }));
            }
        });
    }

    @Test
    void anOldDontShowAgainDoesNotHideTheNewCard() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
        SwingUtilities.invokeAndWait(() -> {
            Node old = new Node();
            old.setProperty("intro_hidden", "true");
            run(ini, image, 0, old, rig -> {
                assertTrue(rig.pane.introCard.isVisible());
                assertFalse(rig.pane.introCard.dontShow.isSelected());
                rig.pane.introCard.dontShow.doClick();
                assertEquals("true", old.getProperty("intro_hidden", ""), "the old one is left alone");
            });
            run(ini, image, 0, old, rig -> assertFalse(rig.pane.introCard.isVisible(), "ticked again: it stays away"));
            Node hidden = new Node();
            hidden.setProperty(VeIntroCard.HIDDEN_KEY, "true");
            run(ini, image, 0, hidden, rig -> assertFalse(rig.pane.introCard.isVisible()));
        });
    }

    /** Every state of the full text: there is no window to cancel, so no text names one. */
    @Test
    void theFullTextNamesNoCancel() {
        VeLiveWindow.Suspended off = new VeLiveWindow.Suspended(true, true, true, true);
        boolean[] both = {false, true};
        for (VeLiveWindow.Trims trims : VeLiveWindow.Trims.values()) {
            for (VeLiveWindow.TrimLoad load : VeLiveWindow.TrimLoad.values()) {
                for (boolean finishes : both) {
                    for (boolean ran : both) {
                        for (boolean learn : both) {
                            for (boolean kept : both) {
                                String text = VeLiveWindow.text(VeLimits.DEFAULTS, "from 75 kPa", trims, ran, finishes,
                                    learn, !kept, true, kept ? off : null, kept && learn, load, "");
                                assertFalse(text.contains("Cancel"), text);
                                assertFalse(text.contains("Start window"), text);
                            }
                        }
                    }
                }
            }
        }
        assertEquals("If these trims were learned on the road and not on this dyno: stop the engine and use Move trims "
            + "before you press Start.", VeLiveWindow.TRIMS_ROAD);
    }

    @Test
    void closedLoopWithTheSettingOffIsSaidBeforeAndDuring() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        String item = "To do: " + VeStartLines.CLOSED_LOOP_ITEM + "\n";
        ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
        onRig(ini, suspendSettings(image, false, true, false, 1, true), 0, rig -> {
            rig.frames(lean(), 1);
            String checks = rig.pane.introCard.textForUnitTest();
            assertTrue(checks.contains(item + "Done: Sample filters pass."), checks);
            assertEquals("", rig.pane.closedLoopNote.getText(), "before Start the card says it");
            assertFalse(rig.pane.detailsText().contains(VeStartLines.CLOSED_LOOP_NOTE), rig.pane.detailsText());
            start(rig);
            rig.frames(lean(), 1);
            assertEquals(VeStartLines.CLOSED_LOOP_NOTE, rig.pane.closedLoopNote.getText());
            assertTrue(Arrays.asList(rig.pane.messageArea.text().split("\n")).contains(VeStartLines.CLOSED_LOOP_NOTE),
                rig.pane.messageArea.text());
            assertTrue(rig.pane.detailsText().contains("  " + VeStartLines.CLOSED_LOOP_NOTE + "\n"),
                rig.pane.detailsText());
            assertFalse(rig.pane.liveState.getText().contains("press Stop, switch it on"), rig.pane.liveState.getText());
            assertFalse(rig.pane.sessionText().contains("press Stop, switch it on"), rig.pane.sessionText());
            assertFalse(rig.pane.burnArea.text().contains("press Stop, switch it on"), rig.pane.burnArea.text());
            stop(rig);
            rig.frames(lean(), 0.1);
            assertEquals("", rig.pane.closedLoopNote.getText());
            assertFalse(rig.pane.detailsText().contains(VeStartLines.CLOSED_LOOP_NOTE), rig.pane.detailsText());
        });
        for (ConfigurationImage other : new ConfigurationImage[]{suspendSettings(image, true, true, false, 1, true),
            suspendSettings(image, false, false, false, 1, true)}) {
            onRig(ini, other, 0, rig -> {
                rig.frames(lean(), 1);
                assertFalse(rig.pane.introCard.textForUnitTest().contains("Suspend corrections"),
                    rig.pane.introCard.textForUnitTest());
                start(rig);
                rig.frames(lean(), 1);
                assertEquals("", rig.pane.closedLoopNote.getText());
            });
        }
    }

    /** The text behind "What Start does", then Start: the chooser gets the same text. */
    private static String startText(VeAutotuneLivePaneTest.Rig rig) {
        String text = rig.pane.whatStartDoesText();
        rig.windowText = null;
        start(rig);
        assertEquals(rig.windowText, text);
        return text;
    }

    @Test
    void whatStartDoesIsTheTextStartUses() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.frames(lean(), 1);
            assertTrue(startText(rig).startsWith(VeLiveWindow.WRITES_SECOND_APART));
        });
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = ltftCorrecting(VeAutotuneTestModel.image(METRIC));
        onRig(ini, image, -0.04, rig -> {
            rig.frames(lean(), 1);
            assertTrue(startText(rig).contains(VeLiveWindow.TRIMS_ROAD));
        });
        onRig(ini, image, 0.04, rig -> {
            rig.stopped();
            rig.pane.moveTrims.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            // Undo in Tuning back to the VE from before the move; the trims stay cleared.
            rig.ecu.undoTo(image);
            rig.context.fireConfigImageChanged(rig.ecu.working);
            rig.pane.refresh();
            rig.ecu.running = false;
            rig.stopped();
            assertTrue(startText(rig).contains("Start first finishes an earlier move of the learned trims into the VE."));
        });
    }

    @Test
    void withoutTablesTheTextIsEmpty() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeAutotunePane pane = new VeAutotunePane(new UIContext(), VeOldLimits.node());
            pane.refresh();
            assertEquals("", pane.whatStartDoesText());
        });
    }
}
