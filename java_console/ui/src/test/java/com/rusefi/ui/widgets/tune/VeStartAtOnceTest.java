package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.SwingUtilities;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.ltftCorrecting;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.*;

/** [tag:ve_start_at_once] A press on Start begins live tuning with every VE table that can be learned, and asks nothing. */
class VeStartAtOnceTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int FRONT = 1;

    private interface OnRig {
        void run(VeAutotuneLivePaneTest.Rig rig) throws Exception;
    }

    private static Map<String, Double> lean() {
        return frame(METRIC, 2000, 50, 1.08, 1.08);
    }

    /** With the chooser of the console, not the rig's. */
    private static void onRig(ConfigurationImage image, double[][][] trims, OnRig test)
        throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, trims);
            rig.pane.liveChooser = VeLiveWindow.EVERY_TABLE;
            rig.pane.statusClock = () -> rig.time;
            try {
                test.run(rig);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
    }

    private static void onRig(OnRig test) throws Exception, IniParsingException {
        onRig(VeAutotuneTestModel.image(METRIC), null, test);
    }

    /** The tune adds the ECU's learned trims, so Start reads them first. */
    private static void onTrims(double rear, double front, OnRig test) throws Exception, IniParsingException {
        onRig(ltftCorrecting(VeAutotuneTestModel.image(METRIC)), new double[][][]{trims(rear), trims(front)}, test);
    }

    private static String last(List<String> notes) {
        assertFalse(notes.isEmpty());
        return notes.get(notes.size() - 1);
    }

    @Test
    void theShippedPaneAsksNothing() throws Exception {
        SwingUtilities.invokeAndWait(() ->
            assertSame(VeLiveWindow.EVERY_TABLE, new VeAutotunePane(new UIContext(), new Node()).liveChooser));
    }

    @Test
    void everyTableIsTheOnesThatCanBeLearned() {
        boolean[] initial = {true, false};
        boolean[] chosen = VeLiveWindow.EVERY_TABLE.choose(null, java.util.Arrays.asList("a", "b"), initial, "");
        assertArrayEquals(new boolean[]{true, false}, chosen);
        assertNotSame(initial, chosen);
    }

    @Test
    void onePressStartsBothTables() throws Exception, IniParsingException {
        OnRig test = rig -> {
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            assertTrue(rig.pane.writer.session.writable(REAR));
            assertTrue(rig.pane.writer.session.writable(FRONT));
            assertTrue(rig.notes.isEmpty(), rig.notes.toString());
            assertNull(rig.confirmText);
        };
        onRig(test);
        onTrims(-0.04, 0.03, test);
    }

    @Test
    void aTableThatCannotBeLearnedIsLeftOut() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.frames(lean(), 1);
            rig.pane.tunesForUnitTest().get(REAR).unitsMismatch = true;
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            assertFalse(rig.pane.writer.session.writable(REAR));
            assertTrue(rig.pane.writer.session.writable(FRONT));
            assertEquals("not learned: this table cannot be learned now", rig.pane.cylinderLine(REAR).text);
            rig.pane.tunesForUnitTest().get(REAR).unitsMismatch = false;
            assertEquals("not tuned in this session: Stop, then Start", rig.pane.cylinderLine(REAR).text);
            assertEquals("its table is not tuned in this session", rig.pane.writer.session.noMoreFuel(REAR, 1, 1));
            rig.frames(lean(), 12);
            assertEquals(VeAutotuneTestModel.REAR_VE, rig.rear(1, 1), 1e-9, "not written until the next Start");
        });
    }

    @Test
    void noTableNoStart() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.frames(lean(), 1);
            rig.pane.tunesForUnitTest().forEach(tune -> tune.unitsMismatch = true);
            rig.pane.start.doClick();
            assertTrue(last(rig.notes).startsWith("No VE table can be learned with this tune."), last(rig.notes));
            assertFalse(rig.pane.liveActive());
        });
    }

    @Test
    void anOwedMoveIsFinishedWithoutAQuestion() throws Exception, IniParsingException {
        onTrims(0.04, -0.02, rig -> {
            ConfigurationImage image = rig.ecu.working.clone();
            rig.stopped();
            rig.pane.moveTrims.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            // Undo in Tuning back to the VE from before the move; the trims stay cleared.
            rig.ecu.undoTo(image);
            rig.context.fireConfigImageChanged(rig.ecu.working);
            rig.pane.refresh();
            rig.frames(lean(), 0.5);
            int edits = rig.ecu.edits;
            rig.pane.start.doClick();
            assertEquals(VeApplySequence.stopEngine(true), last(rig.notes));
            assertFalse(rig.pane.liveActive());
            assertEquals(edits, rig.ecu.edits, "nothing is written");
            rig.ecu.running = false;
            rig.stopped();
            rig.pane.start.doClick();
            assertNull(rig.confirmText);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertEquals(VeApplySequence.MOVED_FOR_LIVE, rig.pane.applyState.getText());
        });
    }

    /** The ECU gave up its wait for the stored trims, and nothing shows yet that they landed. */
    private static Map<String, Double> unproven() {
        return VeAutotuneLivePaneTest.gaveUp(lean());
    }

    /** [tag:ve_trim_load] One press starts, whatever the ECU says about the load of its stored trims. */
    @Test
    void noStateOfTheTrimLoadAsks() throws Exception, IniParsingException {
        for (String state : new String[]{"pending", "zero trims", "trims learned since", "failed read"}) {
            double trim = state.equals("trims learned since") ? -0.04 : 0;
            onTrims(trim, trim, rig -> {
                Map<String, Double> frame = unproven();
                if (state.equals("pending")) {
                    frame.put(VeLtftTrims.LOAD_PENDING, 1.0);
                } else if (state.equals("trims learned since")) {
                    frame.put(VeLtftTrims.HITS, 5.0);
                }
                rig.ecu.readWorks = !state.equals("failed read");
                rig.confirmAnswer = false;
                rig.frames(frame, 0.5);
                rig.pane.start.doClick();
                assertNull(rig.confirmText, state);
                assertTrue(rig.notes.isEmpty(), state + ": " + rig.notes);
                assertTrue(rig.pane.liveActive(), state + ": " + rig.pane.liveState.getText());
            });
        }
    }

    @Test
    void aTuneChangedBehindTheQuestionStartsNothing() throws Exception, IniParsingException {
        onTrims(0, 0, rig -> {
            rig.frames(unproven(), 0.5);
            rig.confirmAnswer = true;
            rig.pane.liveChooser = (parent, tables, initial, text) -> {
                rig.ecu.edit(VeAutotuneLivePaneTest::otherTargetLoad);
                rig.pane.refresh();
                return initial;
            };
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            assertTrue(last(rig.notes).startsWith("The tune changed while"), last(rig.notes));
        });
    }

    /** A move of the trims that stopped after its clear; then the ECU is on a new connection and has not run. */
    private static void unfinishedMove(VeAutotuneLivePaneTest.Rig rig, double card) {
        rig.ecu.loads = rig.pane::trimLoad;
        rig.ecu.upload = false;
        rig.stopped();
        rig.pane.moveTrims.doClick();
        rig.ecu.write();
        rig.stopped();
        assertEquals(1, rig.ecu.resets);
        rig.ecu.running = true;
        rig.frames(lean(), 0.3);
        assertEquals(VeApplySequence.Phase.FAILED, rig.pane.sequence.phase());
        rig.ecu.write();
        rig.ecu.upload = true;
        rig.pane.refresh();
        rig.ecu.connection = new Object();
        rig.ecu.running = false;
        rig.frames(card(VeAutotuneLivePaneTest.boot(), card), 0.5);
        rig.notes.clear();
    }

    private static Map<String, Double> card(Map<String, Double> frame, double card) {
        frame.put(VeLtftTrims.SD_PRESENT, card);
        return frame;
    }

    private static void runs(VeAutotuneLivePaneTest.Rig rig, double card) {
        rig.ecu.running = true;
        rig.frames(card(unproven(), card), 2.3);
        rig.ecu.running = false;
        rig.frames(card(VeAutotuneLivePaneTest.boot(), card), 0.3);
    }

    /** [tag:ve_trim_load] Finishing an owed move needs the stored trims landed: before the run Start only says so. */
    @Test
    void anUnfinishedMoveBeforeTheEngineRanIsSaidInTheLine() throws Exception, IniParsingException {
        for (double card : new double[]{1, 0}) {
            onTrims(0.04, -0.02, rig -> {
                unfinishedMove(rig, card);
                int edits = rig.ecu.edits;
                rig.confirmAnswer = false;
                rig.pane.start.doClick();
                assertFalse(rig.pane.liveActive());
                assertNull(rig.confirmText);
                assertEquals(VeAutotunePane.MOVE_WAITS_FOR_RUN, rig.pane.liveState.getText());
                assertTrue(rig.notes.isEmpty(), rig.notes.toString());
                assertEquals(edits, rig.ecu.edits);
                assertEquals(1, rig.ecu.resets);

                Map<String, Double> loading = card(VeAutotuneLivePaneTest.boot(), card);
                loading.put(VeLtftTrims.LOAD_PENDING, 1.0);
                rig.frames(loading, 0.3);
                rig.pane.start.doClick();
                assertFalse(rig.pane.liveActive());
                assertEquals(VeAutotunePane.STILL_LOADING, rig.pane.liveState.getText());
                assertTrue(rig.notes.isEmpty(), rig.notes.toString());

                runs(rig, card);
                rig.pane.start.doClick();
                assertNull(rig.confirmText);
                assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.notes.toString());
                assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            });
        }
    }

    /** [tag:ve_trim_load] An ECU restart while Start finishes an owed move: no trims are read until that is over. */
    @Test
    void theReadAfterARestartWaitsForAStartThatFinishesAMove() throws Exception, IniParsingException {
        onTrims(0.04, -0.02, rig -> {
            unfinishedMove(rig, 1);
            rig.ecu.trims = new double[][][]{trims(0.04), trims(-0.02)};
            runs(rig, 1);
            Map<String, Double> frame = VeAutotuneLivePaneTest.boot();
            frame.put(VeLtftTrims.LOAD_ERROR, 0.0);
            frame.put(VeLtftTrims.UPTIME, 100.0);
            rig.frames(frame, 0.3);
            // The ECU does not answer the clear of the trims: Start stays pending.
            rig.ecu.resetAnswers = false;
            rig.pane.start.doClick();
            assertTrue(rig.pane.sequence.busy(), rig.pane.liveState.getText());
            assertFalse(rig.pane.liveActive());
            int reads = rig.ecu.reads;
            frame.put(VeLtftTrims.UPTIME, 3.0);
            rig.frames(frame, 1);
            assertTrue(rig.pane.sequence.busy(), rig.pane.applyState.getText());
            assertEquals(reads, rig.ecu.reads, "nothing is read while Start is pending");
            rig.frames(frame, 2 * VeApplySequence.ANSWER_SECONDS + 5);
            assertFalse(rig.pane.sequence.busy(), rig.pane.applyState.getText());
            assertTrue(rig.ecu.reads > reads, "read once Start gave up");
            assertFalse(rig.pane.liveActive());
            reads = rig.ecu.reads;
            rig.frames(frame, 5);
            assertEquals(reads, rig.ecu.reads);
        });
    }

    /**
     * [tag:ve_trim_load] A finished move whose VE was not burned, undone by a power cycle: with the engine not run yet and
     * the trims reading zero, Start does not write that VE again, with or without an SD card.
     */
    @Test
    void aMoveUndoneByAPowerCycleWaitsForTheRunWithoutACardToo() throws Exception, IniParsingException {
        for (double card : new double[]{1, 0}) {
            onTrims(-0.04, -0.04, rig -> {
                ConfigurationImage burned = rig.ecu.ram.clone();
                rig.ecu.loads = rig.pane::trimLoad;
                rig.stopped();
                rig.pane.moveTrims.doClick();
                assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.notes.toString());
                rig.ecu.working = burned.clone();
                rig.ecu.ram = burned.clone();
                rig.context.fireConfigImageChanged(rig.ecu.working);
                rig.pane.refresh();
                rig.ecu.connection = new Object();
                rig.frames(card(VeAutotuneLivePaneTest.boot(), card), 0.5);
                rig.notes.clear();
                int edits = rig.ecu.edits;
                rig.confirmAnswer = false;
                rig.pane.start.doClick();
                rig.frames(card(VeAutotuneLivePaneTest.boot(), card), 1);
                assertFalse(rig.pane.liveActive(), "card " + card);
                assertNull(rig.confirmText);
                assertEquals(VeAutotunePane.MOVE_WAITS_FOR_RUN, rig.pane.liveState.getText(), "card " + card);
                assertTrue(rig.notes.isEmpty(), rig.notes.toString());
                assertEquals(edits, rig.ecu.edits, "card " + card);
            });
        }
    }

    /**
     * [tag:ve_trim_load] Move trims, and Apply that would finish a move, ask before the run without an SD card as with
     * one. The answer counts for the connection, so Start then finishes the move too.
     */
    @Test
    void moveTrimsAndApplyAskBeforeTheRunWithoutACardToo() throws Exception, IniParsingException {
        String refused = "Nothing changed. Let the engine run for a few seconds with this tab open, stop it, leave the "
            + "ignition on, then try again.";
        for (double card : new double[]{1, 0}) {
            onTrims(0.04, -0.02, rig -> {
                // The tab still shows the trims of before; the ECU reads zero now.
                rig.ecu.loads = rig.pane::trimLoad;
                rig.ecu.connection = new Object();
                rig.ecu.trims = new double[][][]{trims(0), trims(0)};
                rig.frames(card(VeAutotuneLivePaneTest.boot(), card), 0.5);
                rig.confirmAnswer = false;
                rig.pane.moveTrims.doClick();
                assertEquals(VeLiveWindow.UNPROVEN, rig.confirmText, "card " + card);
                assertEquals(refused, last(rig.notes));
            });
            onTrims(0.04, -0.02, rig -> {
                ConfigurationImage burned = rig.ecu.ram.clone();
                unfinishedMove(rig, card);
                // A power cycle undid the VE that was not burned.
                rig.ecu.working = burned.clone();
                rig.ecu.ram = burned.clone();
                rig.context.fireConfigImageChanged(rig.ecu.working);
                rig.pane.refresh();
                rig.frames(card(VeAutotuneLivePaneTest.boot(), card), 0.5);
                int edits = rig.ecu.edits;
                rig.confirmAnswer = false;
                rig.pane.apply.doClick();
                assertEquals(VeLiveWindow.UNPROVEN, rig.confirmText, "card " + card);
                assertEquals(refused, last(rig.notes));
                assertEquals(edits, rig.ecu.edits);

                rig.confirmAnswer = true;
                rig.ecu.editsAllowed = false;
                rig.pane.apply.doClick();
                assertEquals(VeApplySequence.Phase.FAILED, rig.pane.sequence.phase());
                rig.ecu.editsAllowed = true;
                rig.confirmText = null;
                rig.pane.start.doClick();
                assertNull(rig.confirmText);
                assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.notes.toString());
            });
        }
    }

    @Test
    void aChangedVeOverAnUnfinishedMoveIsTheOneQuestionLeft() throws Exception, IniParsingException {
        onTrims(0.04, -0.02, rig -> {
            unfinishedMove(rig, 1);
            runs(rig, 1);
            // One rear VE cell edited in Tuning, to a VE the move does not know.
            rig.ecu.edit(image -> new VeAutotune(rig.ini, image, rig.ini.getVeAnalyzeMaps().get(REAR))
                .writeVe(image, 2, 2, 71));
            rig.pane.refresh();
            rig.frames(VeAutotuneLivePaneTest.boot(), 0.3);
            int edits = rig.ecu.edits;
            rig.confirmAnswer = false;
            rig.pane.start.doClick();
            assertEquals(VeAutotunePane.OVERWRITE, rig.confirmText);
            assertEquals("Nothing changed.", last(rig.notes));
            assertFalse(rig.pane.liveActive());
            assertEquals(edits, rig.ecu.edits);
            assertEquals(1, rig.ecu.resets);
        });
    }

    @Test
    void theButtonAndItsTooltip() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.frames(lean(), 1);
            assertEquals("Start live tuning", rig.pane.start.getText());
            assertEquals(VeLiveWindow.html("Starts live tuning at once. It writes the VE to the ECU while the engine "
                + "runs."), rig.pane.start.getToolTipText());
            rig.pane.start.doClick();
            assertEquals("Stop", rig.pane.start.getText());
            rig.pane.start.doClick();
            assertEquals("Start live tuning", rig.pane.start.getText());
        });
    }

    /** A left click on Start, its press and release at this time in milliseconds. */
    private static void click(VeAutotuneLivePaneTest.Rig rig, long at) {
        JButton start = rig.pane.start;
        start.setSize(120, 30);
        long when = 1_000_000 + at;
        start.dispatchEvent(new MouseEvent(start, MouseEvent.MOUSE_PRESSED, when, InputEvent.BUTTON1_DOWN_MASK, 10, 10, 1,
            false, MouseEvent.BUTTON1));
        start.dispatchEvent(new MouseEvent(start, MouseEvent.MOUSE_RELEASED, when, 0, 10, 10, 1, false,
            MouseEvent.BUTTON1));
    }

    @Test
    void aDoubleClickStartsAndDoesNotStop() throws Exception, IniParsingException {
        onRig(rig -> {
            int[] burns = new int[1];
            rig.ecu.burner = burned -> burns[0]++;
            rig.frames(lean(), 1);
            click(rig, 0);
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            click(rig, 150);
            assertTrue(rig.pane.liveActive(), "the second click of a double-click is no Stop");
            assertEquals(0, burns[0]);
            click(rig, 900);
            assertFalse(rig.pane.liveActive(), "a real Stop works");
            assertEquals(1, burns[0]);
        });
    }

    /** Presses Start with its trim read held on the link. */
    private static void startHeld(VeAutotuneLivePaneTest.Rig rig) {
        rig.ecu.holdStartRead = true;
        rig.pane.start.doClick();
        assertNotNull(rig.ecu.heldStartRead, rig.notes.toString());
        assertFalse(rig.pane.liveActive());
        assertEquals(READING, rig.pane.liveState.getText());
    }

    private static final String READING = "Reading the ECU's learned trims...";

    /** The held read answers. */
    private static void answer(VeAutotuneLivePaneTest.Rig rig) {
        rig.ecu.holdStartRead = false;
        rig.ecu.heldStartRead.accept(VeApplySequenceTest.FakeEcu.copy(rig.ecu.trims));
    }

    @Test
    void aPressDuringTheTrimReadDoesNothing() throws Exception, IniParsingException {
        onTrims(-0.04, 0.03, rig -> {
            rig.frames(lean(), 1);
            startHeld(rig);
            rig.pane.start.doClick();
            assertTrue(rig.notes.isEmpty(), rig.notes.toString());
            assertEquals(READING, rig.pane.liveState.getText());
            assertFalse(rig.pane.liveActive());
            answer(rig);
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
        });
    }

    @Test
    void aTabClosedDuringTheTrimReadStartsNothing() throws Exception, IniParsingException {
        onTrims(-0.04, 0.03, rig -> {
            rig.frames(lean(), 1);
            startHeld(rig);
            int edits = rig.ecu.edits;
            rig.pane.displayabilityLost(false);
            assertEquals("Live tuning did not start: " + VeAutotunePane.CONSOLE_CLOSED + ".",
                rig.pane.liveState.getText());
            answer(rig);
            assertFalse(rig.pane.liveActive());
            assertNull(rig.pane.writer);
            assertEquals(edits, rig.ecu.edits);
            assertTrue(rig.notes.isEmpty(), "no window behind a closed console: " + rig.notes);
        });
    }

    /** Only Start's own read makes a press silent; the read of Move trims refuses it with the reason. */
    @Test
    void anotherReadStillRefusesStart() throws Exception, IniParsingException {
        onTrims(-0.04, 0.03, rig -> {
            rig.stopped();
            rig.ecu.holdStartRead = true;
            rig.pane.moveTrims.doClick();
            assertNotNull(rig.ecu.heldStartRead, rig.notes.toString());
            assertTrue(rig.notes.isEmpty(), rig.notes.toString());
            rig.pane.start.doClick();
            assertEquals(1, rig.notes.size(), rig.notes.toString());
            assertTrue(last(rig.notes).startsWith("The learned trims are being moved or read."), last(rig.notes));
            assertFalse(rig.pane.liveActive());
        });
    }

    /** The last press wins: Preview only asks for no writing, so the Start whose read is still out is dropped. */
    @Test
    void aPreviewPressedDuringTheTrimReadDropsThatStart() throws Exception, IniParsingException {
        onTrims(-0.04, 0.03, rig -> {
            int[] copies = new int[1];
            rig.pane.startCopy = new VeStartCopy((pages, ini) -> copies[0]++, Runnable::run, Runnable::run);
            rig.frames(lean(), 1);
            assertTrue(rig.pane.introCard.isVisible());
            startHeld(rig);
            int edits = rig.ecu.edits;
            int updates = rig.pane.tunesForUnitTest().get(REAR).updates;
            rig.pane.preview.doClick();
            assertTrue(rig.pane.collect.isSelected());
            assertEquals("", rig.pane.liveState.getText(), "nothing is read for a Start any more");
            assertEquals("Start live tuning", rig.pane.start.getText());
            answer(rig);
            assertFalse(rig.pane.liveActive(), "the late answer starts nothing");
            assertNull(rig.pane.writer);
            rig.frames(lean(), 12);
            assertEquals(edits, rig.ecu.edits, "nothing is written");
            assertTrue(rig.pane.collect.isSelected(), "the preview runs");
            assertTrue(rig.pane.tunesForUnitTest().get(REAR).updates > updates, "and collects");
            assertTrue(rig.pane.introCard.isVisible(), "no session started");
            assertEquals("Start live tuning", rig.pane.start.getText());
            assertFalse(rig.pane.messageArea.text().contains(READING), rig.pane.messageArea.text());
            assertFalse(rig.pane.sessionText().contains(READING), rig.pane.sessionText());
            assertEquals(0, copies[0], "no copy of the tune");
            assertTrue(rig.notes.isEmpty(), rig.notes.toString());

            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            assertFalse(rig.pane.introCard.isVisible());
            assertEquals(1, copies[0]);
        });
    }

    /** The tables stopped being learnable while Start went on: the reason is said, not a choice. */
    @Test
    void tablesThatStopBeingLearnableDuringStartSayWhy() throws Exception, IniParsingException {
        onTrims(0, 0, rig -> {
            rig.frames(lean(), 0.5);
            rig.pane.liveChooser = (parent, tables, initial, text) -> {
                rig.pane.tunesForUnitTest().forEach(tune -> tune.unitsMismatch = true);
                return initial;
            };
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            assertTrue(last(rig.notes).startsWith("No VE table can be learned with this tune."), last(rig.notes));
        });
    }

    @Test
    void aTabHiddenDuringTheTrimReadKeepsListening() throws Exception, IniParsingException {
        for (boolean refused : new boolean[]{false, true}) {
            onTrims(-0.04, 0.03, rig -> {
                // A refresh timer that never fires on its own: the test ticks the pane itself.
                rig.pane.timer.setInitialDelay(Integer.MAX_VALUE);
                rig.pane.timer.setDelay(Integer.MAX_VALUE);
                rig.pane.showingChanged(true);
                try {
                    rig.frames(lean(), 1);
                    startHeld(rig);
                    rig.pane.showingChanged(false);
                    assertTrue(rig.pane.listensForTests(), "Start waits for its read");
                    assertTrue(rig.pane.timer.isRunning());
                    rig.pane.refresh();
                    assertTrue(rig.pane.listensForTests());
                    rig.context.tuneWriteSettings.setManual(refused);
                    answer(rig);
                    assertEquals(!refused, rig.pane.liveActive(), rig.notes.toString());
                    rig.pane.refresh();
                    assertEquals(!refused, rig.pane.listensForTests(), "a refused Start rests");
                    assertEquals(!refused, rig.pane.timer.isRunning());
                } finally {
                    rig.pane.timer.stop();
                }
            });
        }
    }
}
