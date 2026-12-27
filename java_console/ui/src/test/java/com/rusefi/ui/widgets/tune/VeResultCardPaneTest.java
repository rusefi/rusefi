package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileMetaInfoImpl;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/** [tag:ve_result_card] The card at Stop: its texts and place, what opens and closes it, and its Show buttons. */
class VeResultCardPaneTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int FRONT = 1;
    private static final String[] NAMES = {"Rear", "Front"};
    private static final String LOOK_LEAN = "Look at these first: Rear 1 at the session limit at Stop, still lean. First "
        + "check what else reads lean:";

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

    /** The console's font at 150 %, as a 150 % font scale gives it. */
    private static void withLargeFont(Runnable body) {
        Font normal = UIManager.getFont("Label.font");
        Font base = normal != null ? normal : new JLabel().getFont();
        boolean ofTheLook = UIManager.getLookAndFeelDefaults().getFont("Label.font") == normal;
        UIManager.put("Label.font", new javax.swing.plaf.FontUIResource(base.deriveFont(base.getSize2D() * 1.5f)));
        try {
            body.run();
        } finally {
            UIManager.put("Label.font", ofTheLook ? null : normal);
        }
    }

    private static VeResultCard card() {
        return new VeResultCard(() -> { }, line -> { });
    }

    /** One table of the given looks in a row. */
    private static VeCellNeed.Look[][] row(VeCellNeed.Look... looks) {
        return new VeCellNeed.Look[][]{looks};
    }

    /** Lean, rich and without a number at the limit: the longest texts there are. */
    private static VeSessionResult full() {
        return full(true);
    }

    private static VeSessionResult full(boolean connected) {
        VeSessionResult result = new VeSessionResult(NAMES, new boolean[]{true, true},
            new boolean[][][]{{{true, true, false}}, {{true, false, false}}},
            new double[][][]{{{12, -8, 0}}, {{Double.NaN, 0, 0}}});
        updateFull(result, connected);
        return result;
    }

    private static void updateFull(VeSessionResult result, boolean connected) {
        result.update(new VeCellNeed.Look[][][]{
            row(VeCellNeed.Look.STILL_OFF, VeCellNeed.Look.DONE, VeCellNeed.Look.NO_DATA),
            row(VeCellNeed.Look.RIDE_MORE, VeCellNeed.Look.DONE, VeCellNeed.Look.NO_DATA)},
            new boolean[]{true, true}, connected);
    }

    private static VeSessionResult result(boolean connected, VeCellNeed.Look rear, VeCellNeed.Look front) {
        VeSessionResult result = new VeSessionResult(NAMES, new boolean[]{true, true}, new boolean[2][1][1],
            new double[2][1][1]);
        result.update(new VeCellNeed.Look[][][]{row(rear), row(front)}, new boolean[]{true, true}, connected);
        return result;
    }

    @Test
    void theCardShowsItsLinesInOrder() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeResultCard card = card();
            card.setResult(full());
            assertEquals("Session result\n"
                + "Done: Rear 1, Front 1.\n"
                + "Need more time: Rear 1, Front 1. No data yet: Rear 1, Front 1.\n"
                + "Look at these first: Rear 1 at the session limit at Stop, still lean. First check what else reads "
                + "lean: spark (plugs, coils), an exhaust leak, injectors at full duty, low fuel pressure, or the "
                + "wideband itself. Rear 1 at the session limit at Stop, still rich. Front 1 at the session limit at "
                + "Stop. Check the engine and the wideband reading first.\n"
                + "Next: check those things before the next Start.\n"
                + "By these readings only. The tab cannot see an exhaust leak, engine knock, a wrong wideband or a "
                + "wrong target table.\n", card.textForUnitTest());
            assertEquals("OK", card.ok.getText());
            sized(card, 939, 400);
            int above = -1;
            for (VeSessionResult.Line line : VeSessionResult.Line.values()) {
                JButton show = card.showButtons.get(line);
                assertEquals("Show", show.getText());
                assertTrue(show.isVisible() && show.isEnabled(), line.name());
                assertTrue(show.getY() > above, "one below the other");
                above = show.getY();
            }
            assertEquals("Show: Done: Rear 1, Front 1.",
                card.showButtons.get(VeSessionResult.Line.DONE).getAccessibleContext().getAccessibleName());
            assertEquals(1, areas(card).stream().map(Component::getX).distinct().count(), "the texts start at one x");

            card.setResult(result(false, VeCellNeed.Look.DONE, VeCellNeed.Look.CANNOT));
            assertEquals("Session result\nDone: Rear 1, Front 0.\n" + VeSessionResult.BLIND + "\n",
                card.textForUnitTest());
            assertTrue(card.showButtons.get(VeSessionResult.Line.DONE).isVisible());
            assertFalse(card.showButtons.get(VeSessionResult.Line.MORE_TIME).isVisible());
            assertFalse(card.showButtons.get(VeSessionResult.Line.LOOK_FIRST).isVisible());
        });
    }

    private static List<VeMessageArea> areas(Container in) {
        List<VeMessageArea> areas = new ArrayList<>();
        for (Component child : in.getComponents()) {
            if (child instanceof VeMessageArea) {
                areas.add((VeMessageArea) child);
            } else if (child instanceof Container) {
                areas.addAll(areas((Container) child));
            }
        }
        return areas;
    }

    private static void assertNoTooltip(Component c) {
        if (c instanceof JComponent) {
            assertNull(((JComponent) c).getToolTipText(), c.toString());
        }
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) {
                assertNoTooltip(child);
            }
        }
    }

    @Test
    void noTooltipAnywhere() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeResultCard card = card();
            assertNoTooltip(card);
            card.setResult(full());
            assertNoTooltip(card);
            card.setResult(result(true, VeCellNeed.Look.NO_DATA, VeCellNeed.Look.DONE));
            assertNoTooltip(card);
            SwingUtilities.updateComponentTreeUI(card);
            assertNoTooltip(card);
        });
    }

    @Test
    void showIsOffWithoutCells() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeResultCard card = card();
            card.setResult(result(true, VeCellNeed.Look.NO_DATA, VeCellNeed.Look.NO_DATA));
            assertTrue(card.textForUnitTest().contains("Done: none yet."), card.textForUnitTest());
            assertFalse(card.showButtons.get(VeSessionResult.Line.DONE).isEnabled());
            assertTrue(card.textForUnitTest().contains("\nNo data yet: Rear 1, Front 1.\n"), card.textForUnitTest());
            JButton more = card.showButtons.get(VeSessionResult.Line.MORE_TIME);
            assertTrue(more.isVisible());
            assertFalse(more.isEnabled(), "no cell needs more time");
            for (VeCellNeed.Look look : new VeCellNeed.Look[]{VeCellNeed.Look.STILL_OFF, VeCellNeed.Look.RIDE_MORE}) {
                card.setResult(result(true, look, VeCellNeed.Look.NO_DATA));
                assertTrue(more.isEnabled(), look.label);
            }
            card.setResult(result(true, VeCellNeed.Look.DONE, VeCellNeed.Look.NO_DATA));
            assertTrue(card.showButtons.get(VeSessionResult.Line.DONE).isEnabled());
        });
    }

    /** At its full size, and {@link #inside}. */
    private static boolean whole(Container card, Component c) {
        return inside(card, c) && c.getWidth() >= c.getPreferredSize().width
            && c.getHeight() >= c.getPreferredSize().height;
    }

    /** Not cut by any parent up to the card. */
    private static boolean inside(Container card, Component c) {
        Rectangle bounds = c.getBounds();
        for (Container at = c.getParent(); at != null; at = at.getParent()) {
            if (!new Rectangle(0, 0, at.getWidth(), at.getHeight()).contains(bounds)) {
                return false;
            }
            if (at == card) {
                return true;
            }
            bounds.translate(at.getX(), at.getY());
        }
        throw new AssertionError("not on the card: " + c);
    }

    @Test
    void theCardIsAsHighAsItsLines() throws Exception {
        Runnable check = () -> {
            VeResultCard card = card();
            card.setResult(full());
            for (int width : new int[]{1540, 684, 939, 1540}) {
                String at = "" + width;
                int height = card.heightFor(width);
                sized(card, width, height);
                assertFalse(card.scroll.getVerticalScrollBar().isVisible(), at + ": nothing scrolls");
                assertTrue(card.scroll.getViewport().getView().getHeight() <= card.scroll.getViewport().getHeight(), at);
                assertTrue(whole(card, card.ok), at + ": OK");
                for (JButton show : card.showButtons.values()) {
                    assertTrue(whole(card, show), at + ": " + show.getBounds());
                }
                for (VeMessageArea area : areas(card)) {
                    List<String> lines = area.wrapped(area.getFontMetrics(area.getFont()), area.getWidth());
                    assertEquals(lines.size() * area.getFontMetrics(area.getFont()).getHeight(), area.getHeight(), at);
                    assertFalse(lines.get(lines.size() - 1).endsWith(VeMessageArea.MORE), at + ": " + lines);
                }
                assertTrue(card.getMinimumSize().height < height, at);
                // Measuring at another width leaves the shown texts where they are.
                Rectangle shown = areas(card).get(0).getBounds();
                card.heightFor(width / 2);
                assertEquals(shown, areas(card).get(0).getBounds(), at);
                // One pixel less scrolls, and the room back ends that again.
                sized(card, width, height - 1);
                assertTrue(card.scroll.getVerticalScrollBar().isVisible(), at);
                sized(card, width, height);
                assertFalse(card.scroll.getVerticalScrollBar().isVisible(), at);
            }
        };
        for (boolean dark : new boolean[]{false, true}) {
            VeCellGridLookTest.withTheme(dark, check);
            VeCellGridLookTest.withTheme(dark, () -> withLargeFont(check));
        }
    }

    /** The Next text that goes (a lost link, a short upload) moves no table; another result keeps no row for it. */
    @Test
    void theRowOfNextStaysFreeUntilAnotherResult() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            int width = 939;
            VeResultCard card = card();
            VeSessionResult result = full();
            card.setResult(result);
            int height = card.heightFor(width);
            sized(card, width, height);
            assertTrue(card.textForUnitTest().contains(NEXT_CHECK), card.textForUnitTest());
            updateFull(result, false);
            card.setResult(result);
            assertFalse(card.textForUnitTest().contains("Next:"), card.textForUnitTest());
            assertEquals(height, card.heightFor(width), "the row stays, empty");

            VeResultCard fresh = card();
            fresh.setResult(full(false));
            assertTrue(fresh.heightFor(width) < height, "" + height);
            card.setResult(full(false));
            assertEquals(fresh.heightFor(width), card.heightFor(width), "another result has no row for it");
        });
    }

    private interface OnRig {
        void run(VeAutotuneLivePaneTest.Rig rig) throws Exception;
    }

    private static VeAutotuneLivePaneTest.Rig rig(IniFileModel ini, ConfigurationImage image, double[][][] trims) {
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, trims);
        rig.ecu.burner = burned -> { };
        return rig;
    }

    private static void onEdt(IniFileModel ini, ConfigurationImage image, double[][][] trims, OnRig test)
        throws Exception, IniParsingException {
        SwingUtilities.invokeAndWait(() -> {
            try {
                test.run(rig(ini, image, trims));
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
    }

    private static void onRig(OnRig test) throws Exception, IniParsingException {
        onEdt(VeAutotuneTestModel.ini(), VeAutotuneTestModel.image(METRIC), null, test);
    }

    /** At cell 1/1. */
    private static Map<String, Double> at(double rear, double front) {
        return frame(METRIC, 2000, 50, rear, front);
    }

    private static Map<String, Double> onTarget() {
        return frame(METRIC, 3000, 70, 1.0, 1.0);
    }

    private static void start(VeAutotuneLivePaneTest.Rig rig) {
        rig.pane.start.doClick();
        assertTrue(rig.pane.liveActive(), rig.notes.toString());
    }

    /** Stop, and the refresh that shows the card. */
    private static void stop(VeAutotuneLivePaneTest.Rig rig) {
        rig.pane.start.doClick();
        assertFalse(rig.pane.liveActive());
        refresh(rig);
    }

    /** The pane's own tick, with the cells looked at again: the stored looks may be 200 ms old. */
    private static void refresh(VeAutotuneLivePaneTest.Rig rig) {
        if (rig.pane.tableView.cells() != null) {
            rig.pane.tableView.cells().invalidate();
        }
        rig.pane.refresh();
    }

    private static boolean shows(VeAutotuneLivePaneTest.Rig rig) {
        return rig.pane.resultCard.isVisible();
    }

    private static String text(VeAutotuneLivePaneTest.Rig rig) {
        assertTrue(shows(rig), rig.pane.liveState.getText());
        return rig.pane.resultCard.textForUnitTest();
    }

    private static int count(VeAutotuneLivePaneTest.Rig rig, int table, VeCellNeed.Look look) {
        return rig.pane.tableView.cells().count(table, look);
    }

    /** Lines 1 and 2 as the To do view's looks give them now. */
    private static String counts(VeAutotuneLivePaneTest.Rig rig) {
        int[] done = new int[2];
        int[] more = new int[2];
        int[] blank = new int[2];
        for (int t = REAR; t <= FRONT; t++) {
            for (VeCellNeed[] row : rig.pane.tableView.cells().tables[t].need) {
                for (VeCellNeed need : row) {
                    done[t] += need.look == VeCellNeed.Look.DONE ? 1 : 0;
                    more[t] += need.look == VeCellNeed.Look.STILL_OFF || need.look == VeCellNeed.Look.RIDE_MORE ? 1 : 0;
                    blank[t] += need.look == VeCellNeed.Look.NO_DATA ? 1 : 0;
                }
            }
        }
        assertTrue(blank[REAR] > 0 && blank[FRONT] > 0);
        return "\nDone: " + (done[REAR] + done[FRONT] == 0 ? "none yet"
            : "Rear " + done[REAR] + ", Front " + done[FRONT]) + ".\n"
            + (more[REAR] + more[FRONT] == 0 ? "" : "Need more time: Rear " + more[REAR] + ", Front " + more[FRONT] + ". ")
            + "No data yet: Rear " + blank[REAR] + ", Front " + blank[FRONT] + ".\n";
    }

    /** A session that finished some cells and left Rear 1/1 at its session limit. */
    private static void rideToTheLimit(VeAutotuneLivePaneTest.Rig rig, double rear) {
        rig.frames(at(rear, 1.0), 1);
        start(rig);
        rig.frames(onTarget(), 3);
        rig.frames(at(rear, 1.0), 20);
        assertEquals(VeCellProposal.Status.SESSION_LIMIT, rig.pane.writer.session.proposal(REAR, 1, 1).status);
    }

    @Test
    void stopOpensTheCard() throws Exception, IniParsingException {
        onRig(rig -> {
            refresh(rig);
            assertFalse(shows(rig), "before Start");
            rig.frames(at(1.08, 1.0), 1);
            start(rig);
            rig.frames(onTarget(), 3);
            rig.frames(at(1.08, 1.0), 2);
            refresh(rig);
            assertFalse(shows(rig), "while live");
            stop(rig);
            assertTrue(count(rig, REAR, VeCellNeed.Look.DONE) > 0);
            assertTrue(text(rig).contains("\nDone: Rear " + count(rig, REAR, VeCellNeed.Look.DONE) + ", Front "
                + count(rig, FRONT, VeCellNeed.Look.DONE) + ".\n"), text(rig));
            assertTrue(text(rig).contains(counts(rig)), text(rig) + counts(rig));
            assertFalse(text(rig).contains("Look at these first"), text(rig));
        });
    }

    @Test
    void aLimitCellAtStopIsListed() throws Exception, IniParsingException {
        onRig(rig -> {
            rideToTheLimit(rig, 1.3);
            stop(rig);
            assertTrue(text(rig).contains(LOOK_LEAN), text(rig));
            assertTrue(text(rig).contains(counts(rig)), text(rig) + counts(rig));
            assertTrue(rig.pane.liveState.getText().contains("1 at the session limit"), rig.pane.liveState.getText());
            assertTrue(text(rig).contains("\nNext: check those things before the next Start.\n"), text(rig));
        });
        onRig(rig -> {
            rideToTheLimit(rig, 0.7);
            stop(rig);
            assertTrue(text(rig).contains("Look at these first: Rear 1 at the session limit at Stop, still rich. Check the "
                + "engine and the wideband reading first.\n"), text(rig));
            assertFalse(text(rig).contains("lean"), text(rig));
        });
    }

    @Test
    void okClosesIt() throws Exception, IniParsingException {
        onRig(rig -> {
            rideToTheLimit(rig, 1.3);
            stop(rig);
            assertTrue(shows(rig));
            rig.pane.resultCard.ok.doClick();
            assertFalse(shows(rig));
            refresh(rig);
            assertFalse(shows(rig), "for good");
        });
    }

    @Test
    void theChecklistGoesFirst() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.frames(at(1.08, 1.0), 1);
            start(rig);
            rig.pane.howItWorks.doClick();
            assertTrue(rig.pane.introCard.isVisible());
            stop(rig);
            assertFalse(shows(rig), "the card waits");
            rig.pane.howItWorks.doClick();
            assertFalse(rig.pane.introCard.isVisible());
            assertTrue(shows(rig));
        });
    }

    private static Runnable failure() {
        return () -> {
            throw new IllegalStateException("card");
        };
    }

    @Test
    void aFailingCardStopsNothing() throws Exception, IniParsingException {
        onRig(rig -> {
            List<String> log = new ArrayList<>();
            List<ConfigurationImage> burns = new ArrayList<>();
            rig.pane.errorLog = (text, e) -> log.add(text);
            rig.ecu.burner = burns::add;
            rideToTheLimit(rig, 1.3);
            rig.pane.resultFailsForTests = failure();
            stop(rig);
            assertEquals(1, burns.size());
            assertFalse(shows(rig));
            assertTrue(log.contains(VeAutotunePane.RESULT_FAILED), log.toString());
            assertTrue(rig.pane.liveState.getText().startsWith("Stopped."), rig.pane.liveState.getText());
        });
        onRig(rig -> {
            List<String> log = new ArrayList<>();
            rig.pane.errorLog = (text, e) -> log.add(text);
            rideToTheLimit(rig, 1.3);
            stop(rig);
            assertTrue(shows(rig));
            assertEquals(new ArrayList<>(), log);
            rig.pane.resultFailsForTests = failure();
            refresh(rig);
            assertFalse(shows(rig));
            assertEquals(java.util.Collections.singletonList(VeAutotunePane.RESULT_FAILED), log);
            rig.pane.resultFailsForTests = null;
            refresh(rig);
            assertFalse(shows(rig), "dropped for good");
        });
    }

    @Test
    void theLinesUnderTheTableStay() throws Exception, IniParsingException {
        List<String> lines = new ArrayList<>();
        for (boolean fails : new boolean[]{false, true}) {
            onRig(rig -> {
                rig.pane.errorLog = (text, e) -> { };
                rideToTheLimit(rig, 1.3);
                if (fails) {
                    rig.pane.resultFailsForTests = failure();
                }
                stop(rig);
                assertEquals(!fails, shows(rig));
                lines.add(rig.pane.liveState.getText() + "\n" + rig.pane.burnState.getText() + "\n"
                    + rig.pane.sessionText());
            });
        }
        assertEquals(lines.get(0), lines.get(1));
    }

    /** A session that left something to say, stopped, with its card. */
    private static String stopped(VeAutotuneLivePaneTest.Rig rig) {
        rideToTheLimit(rig, 1.3);
        stop(rig);
        return text(rig);
    }

    @Test
    void theNextStartClosesIt() throws Exception, IniParsingException {
        onRig(rig -> {
            stopped(rig);
            start(rig);
            assertFalse(shows(rig), "at once");
            refresh(rig);
            rig.frames(at(1.0, 1.0), 1);
            refresh(rig);
            assertFalse(shows(rig));
        });
        onRig(rig -> {
            List<String> log = new ArrayList<>();
            rig.pane.errorLog = (text, e) -> log.add(text);
            stopped(rig);
            rig.pane.resultFailsForTests = failure();
            start(rig);
            assertFalse(shows(rig));
            assertTrue(log.contains(VeAutotunePane.RESULT_FAILED), log.toString());
            int edits = rig.ecu.edits;
            rig.frames(at(1.0, 1.2), 5);
            assertTrue(rig.ecu.edits > edits, "live tuning runs all the same");
        });
    }

    private static void onTrims(OnRig test) throws Exception, IniParsingException {
        onEdt(VeAutotuneTestModel.ini(), VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
            new double[][][]{VeAutotuneTestModel.trims(0.04), VeAutotuneTestModel.trims(-0.02)}, test);
    }

    @Test
    void aStartThatWaitsForTheTrimMoveClosesIt() throws Exception, IniParsingException {
        onTrims(rig -> {
            ConfigurationImage first = rig.ecu.working.clone();
            rig.stopped();
            rig.pane.moveTrims.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            rig.frames(at(1.08, 1.0), 1);
            start(rig);
            rig.frames(at(1.08, 1.0), 5);
            stop(rig);
            assertTrue(shows(rig));
            rig.ecu.undoTo(first);
            rig.context.fireConfigImageChanged(rig.ecu.working);
            rig.ecu.running = false;
            rig.stopped();
            refresh(rig);
            assertTrue(shows(rig), "an Undo keeps it");
            rig.ecu.upload = false;
            rig.pane.start.doClick();
            assertTrue(rig.pane.sequence.busy(), "the move waits for the upload");
            assertFalse(rig.pane.liveActive());
            assertFalse(shows(rig));
            refresh(rig);
            assertFalse(shows(rig));
        });
    }

    /** The ECU is gone when the session is to begin: it ends at once, and Start was pressed all the same. */
    @Test
    void aStartThatEndsAtOnceClosesIt() throws Exception, IniParsingException {
        onRig(rig -> {
            stopped(rig);
            rig.pane.liveChooser = (parent, tables, initial, text) -> {
                rig.ecu.connection = null;
                return initial.clone();
            };
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            assertFalse(shows(rig));
            refresh(rig);
            assertFalse(shows(rig));
        });
    }

    /** A card without a line would say nothing: it waits until some table counts again. */
    @Test
    void theCardShowsOnlyWhileSomeTableCounts() throws Exception, IniParsingException {
        onRig(rig -> {
            String before = stopped(rig);
            rig.pane.tunesForUnitTest().forEach(tune -> tune.unitsMismatch = true);
            refresh(rig);
            assertFalse(shows(rig));
            rig.pane.tunesForUnitTest().forEach(tune -> tune.unitsMismatch = false);
            refresh(rig);
            assertEquals(before, text(rig));
        });
    }

    @Test
    void aCancelledOrRefusedStartKeepsIt() throws Exception, IniParsingException {
        onRig(rig -> {
            String before = stopped(rig);
            for (boolean[] choice : new boolean[][]{null, {false, false}}) {
                rig.choice = choice;
                rig.pane.start.doClick();
                assertFalse(rig.pane.liveActive());
                assertEquals(before, text(rig));
                refresh(rig);
                assertEquals(before, text(rig));
            }
        });
    }

    @Test
    void previewOnlyClosesItAndNeverOpensOne() throws Exception, IniParsingException {
        onRig(rig -> {
            stopped(rig);
            rig.pane.preview.doClick();
            assertTrue(rig.pane.collect.isSelected());
            assertFalse(shows(rig));
            rig.frames(at(1.08, 1.0), 2);
            rig.pane.preview.doClick();
            assertFalse(rig.pane.collect.isSelected());
            refresh(rig);
            assertFalse(shows(rig));
        });
    }

    @Test
    void aRestoreThatWasSentClosesItACancelledOrRefusedOneDoesNot() throws Exception, IniParsingException {
        onRig(rig -> {
            String before = stopped(rig);
            rig.restoreAnswer = false;
            rig.pane.restore.doClick();
            assertNotNull(rig.restoreText, "asked");
            refresh(rig);
            assertEquals(before, text(rig));
            rig.restoreAnswer = true;
            rig.ecu.editsAllowed = false;
            rig.pane.restore.doClick();
            String refused = rig.notes.get(rig.notes.size() - 1);
            assertTrue(refused.startsWith("Tuning takes no edits now"), refused);
            assertEquals(before, text(rig));
            refresh(rig);
            assertEquals(before, text(rig));
            rig.ecu.editsAllowed = true;
            rig.pane.restore.doClick();
            assertFalse(shows(rig));
            rig.frames(at(1.3, 1.0), 0.2);
            refresh(rig);
            assertFalse(shows(rig));
        });
    }

    private static void outlineByHand(VeAutotuneLivePaneTest.Rig rig) {
        for (VeCellGrid grid : rig.pane.tableView.grids) {
            grid.outline(java.util.Collections.singletonList(new int[]{1, 1}));
        }
    }

    private static void assertNoOutline(VeAutotuneLivePaneTest.Rig rig) {
        for (VeCellGrid grid : rig.pane.tableView.grids) {
            assertTrue(grid.outlined().isEmpty());
        }
    }

    private static void reconnect(VeAutotuneLivePaneTest.Rig rig) {
        rig.ecu.connection = new Object();
        rig.link();
        refresh(rig);
    }

    @Test
    void resetDataAndAnotherTuneCloseIt() throws Exception, IniParsingException {
        onRig(rig -> {
            stopped(rig);
            outlineByHand(rig);
            rig.pane.reset.doClick();
            assertFalse(shows(rig));
            refresh(rig);
            assertFalse(shows(rig));
            assertNoOutline(rig);
        });
        onRig(rig -> {
            stopped(rig);
            outlineByHand(rig);
            rig.disconnect();
            refresh(rig);
            assertTrue(shows(rig));
            ConfigurationImage other = rig.ecu.working.clone();
            new VeAutotune(rig.ini, other, rig.ini.getVeAnalyzeMaps().get(REAR)).writeVe(other, 3, 4, 58);
            rig.ecu.working = other;
            rig.ecu.ram = other.clone();
            rig.context.fireConfigImageChanged(other);
            reconnect(rig);
            assertFalse(shows(rig), rig.pane.dataState.getText());
            assertNoOutline(rig);
        });
    }

    @Test
    void moveTrimsClosesIt() throws Exception, IniParsingException {
        onTrims(rig -> {
            rig.frames(at(1.08, 1.0), 1);
            start(rig);
            rig.frames(at(1.08, 1.0), 5);
            stop(rig);
            assertTrue(shows(rig));
            assertFalse(rig.pane.apply.isEnabled(), "Apply is off with the card open");
            rig.stopped();
            refresh(rig);
            assertTrue(shows(rig));
            assertFalse(rig.pane.apply.isEnabled());
            rig.pane.moveTrims.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            refresh(rig);
            assertFalse(shows(rig));
        });
    }

    private static final String NEXT_CHECK = "Next: check those things before the next Start.\n";

    @Test
    void aLostLinkAndTheSameTuneAgainKeepIt() throws Exception, IniParsingException {
        onRig(rig -> {
            String before = stopped(rig);
            assertTrue(before.contains(NEXT_CHECK), before);
            rig.disconnect();
            refresh(rig);
            assertEquals(before.replace(NEXT_CHECK, ""), text(rig));
            reconnect(rig);
            assertEquals(before, text(rig));
        });
    }

    @Test
    void noNextWhileTheEcusTuneIsNotRead() throws Exception, IniParsingException {
        onRig(rig -> {
            String before = stopped(rig);
            ConfigurationImage ram = rig.ecu.ram;
            rig.ecu.ram = null;
            refresh(rig);
            assertEquals(before.replace(NEXT_CHECK, ""), text(rig));
            rig.ecu.ram = ram;
            refresh(rig);
            assertEquals(before, text(rig));
        });
    }

    @Test
    void aBurnKeepsIt() throws Exception, IniParsingException {
        onRig(rig -> {
            List<ConfigurationImage> burns = new ArrayList<>();
            rig.ecu.burner = burns::add;
            String before = stopped(rig);
            assertEquals(1, burns.size());
            rig.context.publishTuneBurn(burns.get(0));
            refresh(rig);
            assertEquals(before, text(rig), "burned");
        });
        onRig(rig -> {
            rig.ecu.burner = null;
            String before = stopped(rig);
            assertTrue(rig.pane.burn.isEnabled(), "Stop's Burn failed");
            rig.pane.burn.doClick();
            refresh(rig);
            assertEquals(before, text(rig), "failed again");
        });
    }

    // The large tables' offsets on their page: 24 speeds, 16 loads, both VE tables, the target table, the display bits.
    private static final int LARGE_REAR = 2 * 24 + 2 * 16;
    private static final int LARGE_FRONT = LARGE_REAR + 2 * 24 * 16;
    private static final int LARGE_TARGET = LARGE_FRONT + 2 * 24 * 16;
    private static final int LARGE_BITS = LARGE_TARGET + 24 * 16;

    /** Two 24 x 16 VE tables: what needs more room than the usual test tables, and scrolls. */
    static IniFileModel largeIni() throws Exception, IniParsingException {
        String text = "[MegaTune]\nsignature = \"large\"\n[Constants]\nendianness = little\nnPages = 1\npageSize = "
            + (LARGE_BITS + 1) + "\npageReadCommand = \"R%2i%2o%2c\"\npage = 1\n"
            + "useMetricOnInterface = bits, U08, " + LARGE_BITS + ", [1:1], \"Imperial\", \"Metric\"\n"
            + "useLambdaOnInterface = bits, U08, " + LARGE_BITS + ", [2:2], \"AFR\", \"Lambda\"\n"
            + "veRpmBins = array, U16, 0, [24], \"RPM\", 1, 0, 0, 18000, 0\n"
            + "veLoadBins = array, U16, 48, [16], \"kPa\", 1, 0, 0, 650, 0\n"
            + "veTable = array, U16, " + LARGE_REAR + ", [24x16], \"%\", 0.1, 0, 0, 999, 1\n"
            + "ve2Table = array, U16, " + LARGE_FRONT + ", [24x16], \"%\", 0.1, 0, 0, 999, 1\n"
            + "lambdaTable = array, U08, " + LARGE_TARGET + ", [24x16], \"lambda\", { 1/147 }, 0, 0.6, 1.5, 2\n"
            + "[OutputChannels]\nochBlockSize = 24\n"
            + "RPMValue = scalar, U16, 0, \"RPM\", 1, 0\n"
            + "MAPValue = scalar, U16, 2, \"kPa\", 0.1, 0\n"
            + "coolant = scalar, S16, 4, \"deg C\", 0.01, 0\n"
            + "TPSValue = scalar, S16, 6, \"%\", 0.01, 0\n"
            + "lambdaValue = scalar, U16, 8, \"\", 1.0E-4, 0\n"
            + "lambdaValue2 = scalar, U16, 10, \"\", 1.0E-4, 0\n"
            + "VBatt = scalar, U16, 12, \"V\", 0.001, 0\n"
            + "Gego = scalar, U16, 14, \"%\", 0.01, 0\n"
            + "veTableYAxis = scalar, U16, 16, \"%\", 0.01, 0\n"
            + "afrTableYAxis = scalar, U16, 18, \"%\", 0.01, 0\n"
            + "stftCorrection2 = scalar, U16, 20, \"%\", 0.01, 0\n"
            + "egoCorrectionForVeAnalyze = { Gego }\negoCorrectionForVeAnalyze2 = { 100 + stftCorrection2 }\n"
            + "veAnalyzeAfrLambda1 = { lambdaValue }\nveAnalyzeAfrLambda2 = { lambdaValue2 }\n"
            + "[TableEditor]\n"
            + "table = veTableTbl, veTableMap, \"Rear VE Table\", 1\nxBins = veRpmBins, RPMValue\n"
            + "yBins = veLoadBins, veTableYAxis\nzBins = veTable\n"
            + "table = ve2TableTbl, ve2TableMap, \"Front VE Table\", 1\nxBins = veRpmBins, RPMValue\n"
            + "yBins = veLoadBins, veTableYAxis\nzBins = ve2Table\n"
            + "table = targetTbl, targetMap, \"Target\", 1\nxBins = veRpmBins, RPMValue\n"
            + "yBins = veLoadBins, afrTableYAxis\nzBins = lambdaTable\n"
            + "[VeAnalyze]\n"
            + "veAnalyzeMap = veTableTbl, targetTbl, veAnalyzeAfrLambda1, egoCorrectionForVeAnalyze, { 1 }\n"
            + "veAnalyzeMap = ve2TableTbl, targetTbl, veAnalyzeAfrLambda2, egoCorrectionForVeAnalyze2, { 1 }\n";
        RawIniFile raw = IniFileReaderUtil.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        return IniFileReaderUtil.readIniFile(raw, "", new IniFileMetaInfoImpl(raw));
    }

    static ConfigurationImage largeTune() {
        ByteBuffer bytes = ByteBuffer.allocate(LARGE_BITS + 1).order(ByteOrder.LITTLE_ENDIAN);
        for (int col = 0; col < 24; col++) {
            bytes.putShort(2 * col, (short) (1000 + 250 * col));
        }
        for (int row = 0; row < 16; row++) {
            bytes.putShort(48 + 2 * row, (short) (25 + 5 * row));
        }
        for (int i = 0; i < 24 * 16; i++) {
            bytes.putShort(LARGE_REAR + 2 * i, (short) 500);
            bytes.putShort(LARGE_FRONT + 2 * i, (short) 600);
            bytes.put(LARGE_TARGET + i, (byte) 147);
        }
        bytes.put(LARGE_BITS, (byte) (1 << 1 | 1 << 2));
        return new ConfigurationImage(bytes.array(), ByteOrder.LITTLE_ENDIAN);
    }

    private static int gap() {
        return com.formdev.flatlaf.util.UIScale.scale(VeCockpit.GAP);
    }

    private static Rectangle inBody(VeAutotuneLivePaneTest.Rig rig, Component c) {
        return SwingUtilities.convertRectangle(c.getParent(), c.getBounds(), rig.pane.body);
    }

    private static void assertNoOverlap(VeAutotuneLivePaneTest.Rig rig, String at) {
        Rectangle card = inBody(rig, rig.pane.resultCard);
        assertTrue(card.height > 0 && card.width > 0, at);
        for (Component other : new Component[]{rig.pane.tableView, rig.pane.cockpit, rig.pane.messageArea.getParent(),
            rig.pane.statusStrip}) {
            assertFalse(card.intersects(inBody(rig, other)), at + ": " + card + " " + other.getClass() + inBody(rig, other));
        }
        assertTrue(new Rectangle(0, 0, rig.pane.body.getWidth(), rig.pane.body.getHeight()).contains(card), at);
    }

    @Test
    void theCardStandsAboveTheTableAndOkGivesTheRoomBack() throws Exception, IniParsingException {
        for (int[] size : new int[][]{{1580, 760}, {1264, 595}}) {
            onRig(rig -> {
                String at = size[0] + "x" + size[1];
                rideToTheLimit(rig, 1.3);
                stop(rig);
                // The room as without a card: Stop's own lines are under the table already.
                rig.pane.resultCard.setVisible(false);
                sized(rig.pane, size[0], size[1]);
                Rectangle before = rig.pane.tableView.getBounds();
                refresh(rig);
                sized(rig.pane, size[0], size[1]);
                VeResultCard card = rig.pane.resultCard;
                assertTrue(card.isVisible());
                assertEquals(card.heightFor(card.getWidth()), card.getHeight(), at);
                assertEquals(before.width, card.getWidth(), at);
                assertEquals(before.y, card.getY(), at);
                assertNoOverlap(rig, at);
                assertEquals(before.y + card.getHeight() + gap(), rig.pane.tableView.getY(), at);
                assertEquals(before.y + before.height, rig.pane.tableView.getY() + rig.pane.tableView.getHeight(), at);
                card.ok.doClick();
                sized(rig.pane, size[0], size[1]);
                assertEquals(before, rig.pane.tableView.getBounds(), at);
            });
        }
    }

    private static final int[][] LOW = {{1350, 643}, {1264, 595}, {1256, 532}, {1000, 600}, {700, 760}, {1000, 480}};

    @Test
    void onALowScreenTheCardScrollsAndTheTableKeepsTheRest() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeCellGridLookTest.withTheme(false, () -> withLargeFont(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini, VeAutotuneTestModel.image(METRIC), null);
            VeResultCard card = rig.pane.resultCard;
            rideToTheLimit(rig, 1.3);
            stop(rig);
            assertTrue(text(rig).contains(LOOK_LEAN), text(rig));
            boolean scrolls = false;
            boolean least = false;
            for (int[] size : LOW) {
                String at = size[0] + "x" + size[1];
                card.setVisible(false);
                sized(rig.pane, size[0], size[1]);
                // With a font of higher lines than the console's own, the lowest pane has no room for the least card.
                int lacks = card.getMinimumSize().height + gap() - rig.pane.tableView.getHeight();
                if ("Segoe UI".equals(UIManager.getFont("Label.font").getFamily())) {
                    assertTrue(lacks <= 0, at + ": the console's font on Windows has the room, lacks " + lacks);
                }
                int high = size[1] + Math.max(0, lacks);
                sized(rig.pane, size[0], high);
                Rectangle before = rig.pane.tableView.getBounds();
                refresh(rig);
                sized(rig.pane, size[0], high);
                assertNoOverlap(rig, at);
                assertTrue(whole(card, card.ok), at + ": OK");
                assertEquals(0, card.scroll.getViewport().getViewPosition().y, at);
                assertTrue(whole(card, card.showButtons.get(VeSessionResult.Line.DONE)), at);
                assertTrue(inside(card, areas(card).get(0)), at + ": the first line");
                int own = card.heightFor(card.getWidth());
                int height = card.getHeight();
                int minimum = card.getMinimumSize().height;
                assertTrue(height >= minimum && height <= own, at + ": " + minimum + " " + height + " " + own);
                assertEquals(before.height, height + gap() + rig.pane.tableView.getHeight(), at);
                assertEquals(before.y, card.getY(), at);
                assertTrue(rig.pane.tableView.getHeight() >= rig.pane.tableView.heightFor(1) || height == minimum,
                    at + ": " + rig.pane.tableView.getHeight());
                assertEquals(height < own, card.scroll.getVerticalScrollBar().isVisible(), at);
                scrolls |= height < own;
                least |= height == minimum;
            }
            assertTrue(scrolls && least);
        }));
    }

    @Test
    void openSettingsLeaveTheCardItsLeastHeight() throws Exception, IniParsingException {
        onRig(rig -> {
            rideToTheLimit(rig, 1.3);
            stop(rig);
            rig.pane.settingsSection.toggle.doClick();
            assertTrue(rig.pane.settingsSection.isOpen());
            refresh(rig);
            VeResultCard card = rig.pane.resultCard;
            // The column's own floor covers the card; as a strip and on a low pane only the card's share does.
            for (int[] size : new int[][]{{1350, 643}, {850, 720}, {1000, 600}}) {
                String at = size[0] + "x" + size[1];
                sized(rig.pane, size[0], size[1]);
                assertTrue(card.isVisible());
                assertTrue(whole(card, card.ok), at);
                assertTrue(card.getHeight() >= card.getMinimumSize().height, at + ": " + card.getBounds());
                assertTrue(rig.pane.tableView.getHeight() >= rig.pane.tableView.heightFor(1),
                    at + ": " + rig.pane.tableView.getBounds());
                assertNoOverlap(rig, at);
            }
        });
    }

    @Test
    void theCardChangesNoArrangement() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        Runnable check = () -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rideToTheLimit(rig, 1.3);
            stop(rig);
            List<int[]> sizes = new ArrayList<>(java.util.Arrays.asList(LOW));
            sizes.add(new int[]{1580, 760});
            for (int[] size : sizes) {
                rig.pane.resultCard.setVisible(false);
                sized(rig.pane, size[0], size[1]);
                boolean wide = rig.pane.cockpitWide();
                boolean low = rig.pane.cockpitLow();
                refresh(rig);
                sized(rig.pane, size[0], size[1]);
                assertTrue(shows(rig));
                assertEquals(wide, rig.pane.cockpitWide(), size[0] + "x" + size[1]);
                assertEquals(low, rig.pane.cockpitLow(), size[0] + "x" + size[1]);
            }
        };
        SwingUtilities.invokeAndWait(check);
        SwingUtilities.invokeAndWait(() -> withLargeFont(check));
    }

    private static Map<String, Double> large() {
        return frame(METRIC, 3000, 70, 1.08, 1.0);
    }

    @Test
    void bothComesBackWithOk() throws Exception, IniParsingException {
        IniFileModel ini = largeIni();
        VeCellGridLookTest.withTheme(false, () -> {
            Node settings = new Node();
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, largeTune(), null, settings);
            rig.ecu.burner = burned -> { };
            VeTableView view = rig.pane.tableView;
            rig.frames(large(), 1);
            sized(rig.pane, 1256, 1700);
            view.cylinders[2].doClick();
            start(rig);
            rig.frames(large(), 3);
            stop(rig);
            assertTrue(shows(rig));
            rig.pane.resultCard.setVisible(false);
            int height = 600;
            sized(rig.pane, 1256, height);
            while (view.shown() >= 0 && height < 1800) {
                sized(rig.pane, 1256, ++height);
            }
            assertTrue(height < 1800, "both fit somewhere");
            refresh(rig);
            sized(rig.pane, 1256, height);
            assertTrue(shows(rig));
            assertEquals(0, view.shown(), "at " + height);
            assertEquals("both", settings.getProperty("table_cylinders"));
            rig.pane.resultCard.ok.doClick();
            sized(rig.pane, 1256, height);
            assertEquals(-1, view.shown());
        });
    }

    private static void press(VeAutotuneLivePaneTest.Rig rig, VeSessionResult.Line line) {
        JButton show = rig.pane.resultCard.showButtons.get(line);
        assertTrue(show.isVisible() && show.isEnabled(), line.name());
        show.doClick();
    }

    private static String outlined(VeAutotuneLivePaneTest.Rig rig, int table) {
        StringBuilder text = new StringBuilder();
        for (int[] cell : rig.pane.tableView.grids.get(table).outlined()) {
            text.append(cell[0]).append('/').append(cell[1]).append(' ');
        }
        return text.toString();
    }

    private static String cellsWith(VeAutotuneLivePaneTest.Rig rig, int table, VeCellNeed.Look... looks) {
        StringBuilder text = new StringBuilder();
        VeCellNeed[][] need = rig.pane.tableView.cells().tables[table].need;
        for (int row = 0; row < need.length; row++) {
            for (int col = 0; col < need[row].length; col++) {
                if (java.util.Arrays.asList(looks).contains(need[row][col].look)) {
                    text.append(row).append('/').append(col).append(' ');
                }
            }
        }
        return text.toString();
    }

    @Test
    void showOutlinesTheLinesCells() throws Exception, IniParsingException {
        onRig(rig -> {
            String before = stopped(rig);
            assertNoOutline(rig);
            press(rig, VeSessionResult.Line.DONE);
            assertTrue(rig.pane.tableView.views.get(VeTableCells.View.TODO).isSelected());
            for (int t = REAR; t <= FRONT; t++) {
                assertFalse(outlined(rig, t).isEmpty());
                assertEquals(cellsWith(rig, t, VeCellNeed.Look.DONE), outlined(rig, t));
            }
            press(rig, VeSessionResult.Line.MORE_TIME);
            for (int t = REAR; t <= FRONT; t++) {
                assertFalse(cellsWith(rig, t, VeCellNeed.Look.NO_DATA).isEmpty());
                assertEquals(cellsWith(rig, t, VeCellNeed.Look.STILL_OFF, VeCellNeed.Look.RIDE_MORE), outlined(rig, t));
            }
            press(rig, VeSessionResult.Line.LOOK_FIRST);
            assertEquals("1/1 ", outlined(rig, REAR));
            assertEquals("", outlined(rig, FRONT));
            rig.pane.tableView.views.get(VeTableCells.View.VE).doClick();
            refresh(rig);
            assertEquals("1/1 ", outlined(rig, REAR), "another view keeps it");
            assertEquals(before, text(rig));
            rig.pane.resultCard.ok.doClick();
            assertNoOutline(rig);
        });
    }

    @Test
    void aFailingShowBreaksNothing() throws Exception, IniParsingException {
        for (boolean later : new boolean[]{false, true}) {
            VeAutotuneLivePaneTest.Rig[] rigs = new VeAutotuneLivePaneTest.Rig[1];
            List<String> log = new ArrayList<>();
            onRig(rig -> {
                rigs[0] = rig;
                rig.pane.errorLog = (text, e) -> log.add(text);
                stopped(rig);
                if (!later) {
                    rig.pane.resultFailsForTests = failure();
                }
                press(rig, VeSessionResult.Line.DONE);
                assertEquals(later, shows(rig));
                rig.pane.resultFailsForTests = failure();
            });
            SwingUtilities.invokeAndWait(() -> {
                assertFalse(shows(rigs[0]));
                assertNoOutline(rigs[0]);
                assertTrue(log.contains(VeAutotunePane.RESULT_FAILED), log.toString());
            });
        }
    }

    @Test
    void showScrollsTheOtherTableOnceItIsLaidOut() throws Exception, IniParsingException {
        IniFileModel ini = largeIni();
        // A cell off view at first, and one in view without a scroll.
        for (int[] cell : new int[][]{{8, 10}, {15, 3}}) {
            VeAutotuneLivePaneTest.Rig[] rigs = new VeAutotuneLivePaneTest.Rig[1];
            String at = cell[0] + "/" + cell[1];
            VeCellGridLookTest.withTheme(false, () -> {
                VeAutotuneLivePaneTest.Rig rig = rig(ini, largeTune(), null);
                rigs[0] = rig;
                VeTableView view = rig.pane.tableView;
                view.cylinders[REAR].doClick();
                Map<String, Double> frame = frame(METRIC, 1000 + 250 * cell[1], 25 + 5 * cell[0], 1.0, 1.3);
                rig.frames(frame, 1);
                start(rig);
                rig.frames(frame, 40);
                assertEquals(VeCellProposal.Status.SESSION_LIMIT,
                    rig.pane.writer.session.proposal(FRONT, cell[0], cell[1]).status, at);
                // The point rests at the table's first corner: it scrolls nothing.
                rig.frames(frame(METRIC, 1000, 100, 1.0, 1.0), 1);
                stop(rig);
                sized(rig.pane, 700, 500);
                assertEquals(REAR, view.shown(), at);
                // The table that never showed has no size yet; the running point moved its view all the same.
                ((JViewport) view.grids.get(FRONT).table.getParent()).setViewPosition(new Point());
                press(rig, VeSessionResult.Line.LOOK_FIRST);
                sized(rig.pane, 700, 500);
            });
            SwingUtilities.invokeAndWait(() -> {
                VeTableView view = rigs[0].pane.tableView;
                assertEquals(FRONT, view.shown(), at);
                assertEquals(at + " ", outlined(rigs[0], FRONT));
                JTable table = view.grids.get(FRONT).table;
                Rectangle visible = table.getVisibleRect();
                assertTrue(visible.width < table.getWidth() && visible.height < table.getHeight(), at + ": " + visible);
                if (cell[0] == 15) {
                    assertEquals(new Point(), visible.getLocation(), at + " was in view");
                } else {
                    Rectangle shown = table.getCellRect(15 - cell[0], cell[1] + 1, true);
                    assertTrue(visible.contains(shown), at + ": " + visible + " " + shown);
                    assertTrue(shown.x >= visible.x + table.getColumnModel().getColumn(0).getWidth(), at);
                }
            });
        }
    }

    @Test
    void showRefreshesTheCellBox() throws Exception, IniParsingException {
        VeAutotuneLivePaneTest.Rig[] rigs = new VeAutotuneLivePaneTest.Rig[1];
        String[] before = new String[1];
        onRig(rig -> {
            rigs[0] = rig;
            rig.pane.tableView.setView(VeTableCells.View.VE);
            rig.frames(at(1.08, 1.0), 1);
            start(rig);
            rig.frames(at(1.08, 1.0), 2);
            stop(rig);
            rig.pane.showCockpit();
            before[0] = rig.pane.cockpit.target.textForUnitTest();
            press(rig, VeSessionResult.Line.MORE_TIME);
        });
        SwingUtilities.invokeAndWait(() -> {
            String after = rigs[0].pane.cockpit.target.textForUnitTest();
            assertNotEquals(before[0], after);
            rigs[0].pane.showCockpit();
            assertEquals(rigs[0].pane.cockpit.target.textForUnitTest(), after);
        });
    }

    /** Live, with changes in both tables. */
    private static void wrote(VeAutotuneLivePaneTest.Rig rig) {
        rig.frames(at(1.08, 1.08), 1);
        start(rig);
        for (int i = 0; i < 120; i++) {
            // As the timer does: the tables take in each write while the ECU is connected.
            rig.frames(at(1.08, 1.08), 0.1);
            rig.pane.refresh();
        }
        assertTrue(rig.ecu.edits >= 1);
        assertTrue(rig.pane.liveActive());
    }

    /** Ended without the Stop button: no card, and the line under the table says why. */
    private static void assertNoCard(VeAutotuneLivePaneTest.Rig rig, String why) {
        for (int i = 0; i < 2; i++) {
            refresh(rig);
            assertFalse(rig.pane.liveActive());
            assertFalse(shows(rig));
            assertTrue(rig.pane.liveState.getText().contains(why), rig.pane.liveState.getText());
        }
    }

    @Test
    void aRefusedWriteOpensNoCard() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.frames(at(1.08, 1.08), 1);
            start(rig);
            rig.ecu.upload = false;
            rig.frames(at(1.08, 1.08), 30);
            assertNoCard(rig, "Live tuning stopped: the ECU did not take the last change within 10 s.");
        });
    }

    @Test
    void undoToTheStartOpensNoCard() throws Exception, IniParsingException {
        onRig(rig -> {
            ConfigurationImage first = rig.ecu.working.clone();
            wrote(rig);
            rig.ecu.undoTo(first);
            rig.context.fireConfigImageChanged(rig.ecu.working);
            rig.frames(at(1.08, 1.08), 0.2);
            assertNoCard(rig, "Live tuning stopped: Undo brought the starting VE back.");
        });
    }

    @Test
    void anEcuRestartOpensNoCard() throws Exception, IniParsingException {
        onRig(rig -> {
            ConfigurationImage burned = rig.ecu.ram.clone();
            wrote(rig);
            rig.disconnect();
            refresh(rig);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            rig.ecu.ram = burned;
            reconnect(rig);
            assertNoCard(rig, "Live tuning stopped: the ECU restarted");
        });
    }

    @Test
    void aLoadedTuneOpensNoCard() throws Exception, IniParsingException {
        onRig(rig -> {
            wrote(rig);
            rig.context.setTuneReviewInProgress(true);
            refresh(rig);
            rig.ecu.edit(edited -> new VeAutotune(rig.ini, edited, rig.ini.getVeAnalyzeMaps().get(REAR))
                .writeVe(edited, 0, 0, 44));
            refresh(rig);
            rig.context.setTuneReviewInProgress(false);
            assertNoCard(rig, VeAutotunePane.TUNE_LOADED);
        });
    }

    @Test
    void restoreWhileLiveOpensNoCard() throws Exception, IniParsingException {
        onRig(rig -> {
            wrote(rig);
            assertTrue(rig.pane.restore.isEnabled());
            rig.pane.restore.doClick();
            assertNotNull(rig.restoreText);
            rig.frames(at(1.08, 1.08), 0.2);
            assertNoCard(rig, "The starting VE is back in the ECU. Live tuning stopped.");
        });
    }

    @Test
    void closingTheTabOpensNoCard() throws Exception, IniParsingException {
        onRig(rig -> {
            wrote(rig);
            rig.pane.displayabilityLost(false);
            assertNoCard(rig, "Live tuning stopped: " + VeAutotunePane.CONSOLE_CLOSED);
        });
    }

    private static void setVe(VeAutotuneLivePaneTest.Rig rig, int table, int row, int col, double ve) {
        rig.ecu.edit(edited -> new VeAutotune(rig.ini, edited, rig.ini.getVeAnalyzeMaps().get(table))
            .writeVe(edited, row, col, ve));
    }

    private static void lock(VeAutotuneLivePaneTest.Rig rig, int table, int row, int col) {
        JTable grid = rig.pane.tableView.grids.get(table).table;
        grid.changeSelection(grid.getRowCount() - 1 - row, col + 1, false, false);
        rig.pane.tableView.lock.actionPerformed(null);
        assertTrue(rig.pane.tunesForUnitTest().get(table).isLocked(row, col));
    }

    @Test
    void theCountsFollowTheLegend() throws Exception, IniParsingException {
        onRig(rig -> {
            String before = stopped(rig);
            assertTrue(before.contains(counts(rig)), before);
            assertEquals(VeCellNeed.Look.DONE, rig.pane.tableView.cells().tables[REAR].need[2][2].look);
            setVe(rig, REAR, 2, 2, 61);
            refresh(rig);
            String edited = text(rig);
            assertNotEquals(before, edited);
            assertTrue(edited.contains(counts(rig)), edited + counts(rig));
            lock(rig, FRONT, 2, 2);
            refresh(rig);
            String locked = text(rig);
            assertNotEquals(edited, locked);
            assertTrue(locked.contains(counts(rig)), locked + counts(rig));
        });
    }

    private static String lineThree(VeAutotuneLivePaneTest.Rig rig) {
        String text = text(rig);
        int from = text.indexOf("Look at these first");
        assertTrue(from >= 0, text);
        return text.substring(from, text.indexOf('\n', from));
    }

    @Test
    void aHandEditKeepsLineThree() throws Exception, IniParsingException {
        onRig(rig -> {
            stopped(rig);
            String before = lineThree(rig);
            setVe(rig, REAR, 1, 1, 70);
            refresh(rig);
            assertEquals(VeCellNeed.Look.NO_DATA, rig.pane.tableView.cells().tables[REAR].need[1][1].look);
            assertEquals(before, lineThree(rig));
            press(rig, VeSessionResult.Line.LOOK_FIRST);
            assertEquals("1/1 ", outlined(rig, REAR));
        });
    }

    @Test
    void aLastWriteThatLandsAfterStopKeepsLineThree() throws Exception, IniParsingException {
        onRig(rig -> {
            // The last step to the limit is on its way when Stop is pressed.
            double limit = rig.rear(1, 1) * 1.15;
            rig.frames(at(1.3, 1.0), 1);
            start(rig);
            for (int i = 0; i < 200 && rig.rear(1, 1) < limit * 0.92; i++) {
                rig.frames(at(1.3, 1.0), 0.1);
            }
            for (int i = 0; i < 200 && !(rig.pane.writer.inFlight()
                && rig.pane.writer.session.proposal(REAR, 1, 1).status == VeCellProposal.Status.SESSION_LIMIT); i++) {
                rig.ecu.upload = rig.rear(1, 1) < limit * 0.92;
                rig.frames(at(1.3, 1.0), 0.1);
            }
            assertTrue(rig.pane.writer.inFlight(), rig.rear(1, 1) + " of " + limit);
            stop(rig);
            String before = lineThree(rig);
            rig.ecu.write();
            rig.frames(at(1.3, 1.0), 0.1);
            refresh(rig);
            assertFalse(rig.pane.writer.inFlight(), "it landed");
            assertEquals(limit, rig.rear(1, 1), 0.06);
            assertNotEquals(VeCellNeed.Look.STILL_OFF, rig.pane.tableView.cells().tables[REAR].need[1][1].look);
            assertEquals(before, lineThree(rig));
            assertTrue(text(rig).contains(counts(rig)), text(rig) + counts(rig));
        });
    }

    @Test
    void aTableNotTickedIsInNoLine() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.choice = new boolean[]{true, false};
            String text = stopped(rig);
            assertTrue(text.contains("Done: Rear " + count(rig, REAR, VeCellNeed.Look.DONE) + "."), text);
            assertFalse(text.contains("Front"), text);
        });
    }

    @Test
    void oneVeTableHasNoName() throws Exception, IniParsingException {
        onEdt(VeAutotuneTestModel.oneTableIni(), VeAutotuneTestModel.image(METRIC), null, rig -> {
            // The rig's ECU knows two tables: it takes no write here. Line 3 for one table: VeSessionResultTest.
            rig.ecu.manual = true;
            rig.frames(onTarget(), 1);
            start(rig);
            rig.frames(onTarget(), 3);
            rig.frames(frame(METRIC, 4000, 50, 1.08, 1.0), 3);
            stop(rig);
            String text = text(rig);
            assertFalse(text.contains("Rear"), text);
            int done = count(rig, REAR, VeCellNeed.Look.DONE);
            assertTrue(text.contains("\nDone: " + done + (done == 1 ? " cell.\n" : " cells.\n")), text);
            assertTrue(text.contains("No data yet: " + count(rig, REAR, VeCellNeed.Look.NO_DATA) + " cells."), text);
            int more = count(rig, REAR, VeCellNeed.Look.STILL_OFF) + count(rig, REAR, VeCellNeed.Look.RIDE_MORE);
            assertTrue(more > 0 && text.contains("Need more time: " + more + (more == 1 ? " cell. " : " cells. ")), text);
        });
    }

    @Test
    void bandTwoAndBandFive() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.pane.limitsPanel.doneWithin.setText("2");
            rig.pane.limitsPanel.doneWithin.postActionEvent();
            assertEquals(2, rig.pane.limits.doneWithinPercent, 1e-9);
            // Writes wait, so the reading stays at +3 %.
            Map<String, Double> frame = frame(METRIC, 3000, 70, 1.03, 1.0);
            rig.frames(frame, 1);
            start(rig);
            rig.ecu.manual = true;
            rig.frames(frame, 5);
            stop(rig);
            assertEquals(VeCellNeed.Look.STILL_OFF, rig.pane.tableView.cells().tables[REAR].need[2][2].look);
            String two = text(rig);
            assertTrue(two.contains(counts(rig)) && two.contains("Need more time: Rear "), two + counts(rig));
            rig.pane.limitsPanel.doneWithin.setText("5");
            rig.pane.limitsPanel.doneWithin.postActionEvent();
            assertEquals(5, rig.pane.limits.doneWithinPercent, 1e-9);
            refresh(rig);
            assertNotEquals(VeCellNeed.Look.STILL_OFF, rig.pane.tableView.cells().tables[REAR].need[2][2].look);
            assertNotEquals(two, text(rig));
            assertTrue(text(rig).contains(counts(rig)), text(rig) + counts(rig));
        });
    }

    @Test
    void aStopWithNothingDoneStillOpens() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.frames(at(1.08, 1.0), 0.1);
            start(rig);
            stop(rig);
            assertTrue(text(rig).contains("\nDone: none yet.\n"), text(rig));
            assertFalse(rig.pane.resultCard.showButtons.get(VeSessionResult.Line.DONE).isEnabled());
        });
    }

    @Test
    void aStopWithTheLinkLostOpensWithoutNext() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.frames(at(1.3, 1.0), 1);
            start(rig);
            for (int i = 0; i < 200; i++) {
                rig.frames(at(1.3, 1.0), 0.1);
                rig.pane.refresh();
            }
            rig.disconnect();
            refresh(rig);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            stop(rig);
            assertTrue(text(rig).contains(LOOK_LEAN), text(rig));
            assertFalse(text(rig).contains("Next:"), text(rig));
            assertFalse(text(rig).toLowerCase(java.util.Locale.ROOT).contains("burn"), text(rig));
        });
    }

    @Test
    void theHiddenTabKeepsIt() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.pane.timer.setInitialDelay(Integer.MAX_VALUE);
            rig.pane.timer.setDelay(Integer.MAX_VALUE);
            rig.pane.showingChanged(true);
            try {
                String before = stopped(rig);
                rig.pane.showingChanged(false);
                assertEquals(before, text(rig));
                rig.pane.showingChanged(true);
                refresh(rig);
                assertEquals(before, text(rig));
            } finally {
                rig.pane.showingChanged(false);
                rig.pane.timer.stop();
            }
        });
    }
}
