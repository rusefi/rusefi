package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.widgets.tune.VeAutotuneLivePaneTest.Rig;
import com.rusefi.util.RestorePointStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:restore_points] When the tab keeps a copy of the tune, and what it says when that failed. The test INI's page
 * list is mocked and would give an empty .msq, so these tests compare the images the saver is given.
 */
class VeStartCopyPaneTest {
    private static final boolean METRIC = true;
    /** The id of a secondary tune page. */
    private static final int SECONDARY = 0x100;

    @TempDir
    Path dir;
    /** The pages of every save, in order. */
    private final List<Map<Integer, ConfigurationImage>> saves = new ArrayList<>();
    /** File work that waits until the test runs it. */
    private final List<Runnable> held = new ArrayList<>();

    private interface Body {
        void run(IniFileModel ini) throws Exception;
    }

    private static void onEdt(Body body) throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            try {
                body.run(ini);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
    }

    private Rig keeping(Rig rig, Executor fileWork) {
        rig.pane.startCopy = new VeStartCopy((pages, ini) -> saves.add(pages), fileWork, Runnable::run);
        return rig;
    }

    private Rig rig(IniFileModel ini) {
        return keeping(new Rig(ini, VeAutotuneTestModel.image(METRIC), null), Runnable::run);
    }

    /** An ECU with learned trims that correct the fuel; the engine is stopped. */
    private Rig rigWithTrims(IniFileModel ini) {
        Rig rig = keeping(new Rig(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
            new double[][][]{trims(0.04), trims(-0.02)}), Runnable::run);
        rig.stopped();
        return rig;
    }

    /** The trims were moved into the VE and cleared, then Undo took the VE back: the next Start owes the move. */
    private Rig rigThatOwesAMove(IniFileModel ini) {
        Rig rig = rigWithTrims(ini);
        ConfigurationImage before = rig.ecu.working.clone();
        rig.pane.moveTrims.doClick();
        assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
        rig.ecu.undoTo(before);
        rig.context.fireConfigImageChanged(rig.ecu.working);
        rig.pane.refresh();
        rig.stopped();
        return rig;
    }

    private static Map<String, Double> lean() {
        return frame(METRIC, 2000, 50, 1.08, 1.08);
    }

    private byte[] saved(int save) {
        return saves.get(save).get(0).getContent();
    }

    @Test
    void startKeepsTheTuneTheSessionStartsFrom() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = rig(ini);
            rig.frames(lean(), 1);
            byte[] before = rig.ecu.working.getContent().clone();
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            assertEquals(1, saves.size());
            assertEquals(Collections.singleton(0), saves.get(0).keySet());
            assertArrayEquals(before, saved(0));
        });
    }

    @Test
    void startDoesNotWaitAndNoLiveWriteIsInTheCopy() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = keeping(new Rig(ini, VeAutotuneTestModel.image(METRIC), null), held::add);
            rig.frames(lean(), 1);
            byte[] before = rig.ecu.working.getContent().clone();
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            assertEquals(1, held.size());
            int edits = rig.ecu.edits;
            rig.frames(lean(), 12);
            assertTrue(rig.ecu.edits > edits, "live tuning writes while the copy waits");
            assertTrue(saves.isEmpty());

            held.get(0).run();
            assertEquals(1, saves.size());
            assertArrayEquals(before, saved(0));
            assertFalse(Arrays.equals(before, rig.ecu.working.getContent()), "the session changed the VE");
        });
    }

    @Test
    void everyStartKeepsACopyAlsoOfAnUnchangedTune() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            assertEquals(2, saves.size());
            assertArrayEquals(saved(0), saved(1));
        });
    }

    /** The session starts from the VE that holds the trims, so that is the tune to go back to. */
    @Test
    void aStartThatFinishesATrimMoveKeepsTheVeAfterTheMove() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = rigThatOwesAMove(ini);
            byte[] before = rig.ecu.working.getContent().clone();
            assertTrue(saves.isEmpty());
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertEquals(1, saves.size());
            assertArrayEquals(rig.ecu.working.getContent(), saved(0));
            assertFalse(Arrays.equals(before, saved(0)), "the move changed the VE");
        });
    }

    @Test
    void secondaryPagesInMemoryAreInTheCopy() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = rig(ini);
            ConfigurationImage page = RestorePointsWindowTest.olderTune();
            rig.context.setWorkingSecondaryTunePages(Collections.singletonMap(SECONDARY, page));
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertEquals(1, saves.size());
            assertEquals(2, saves.get(0).size());
            assertArrayEquals(page.getContent(), saves.get(0).get(SECONDARY).getContent());
        });
    }

    @Test
    void cancelRefusalPreviewAndApplyKeepNoCopy() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.choice = null;
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveState.getText().startsWith("Live tuning cancelled."), rig.pane.liveState.getText());
            assertTrue(saves.isEmpty(), "Cancel");

            rig.choice = new boolean[]{true, true};
            rig.context.tuneWriteSettings.setManual(true);
            rig.pane.start.doClick();
            assertEquals(1, rig.notes.size(), "refused");
            assertTrue(saves.isEmpty(), "a refused Start");
            rig.context.tuneWriteSettings.setManual(false);

            rig.pane.preview.doClick();
            assertTrue(rig.pane.collect.isSelected());
            rig.frames(lean(), VeAutotuneTestModel.FULL_FRAMES * 0.1 + 1);
            rig.pane.preview.doClick();
            assertTrue(saves.isEmpty(), "Preview only");

            rig.pane.chooser = (parent, initial, planFor) -> initial;
            rig.frames(lean(), 1);
            rig.stopped();
            rig.pane.refresh();
            assertTrue(rig.pane.apply.isEnabled(), rig.pane.applyBlocked());
            rig.pane.apply.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            assertTrue(saves.isEmpty(), "Apply");

            Rig move = rigWithTrims(ini);
            move.pane.moveTrims.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, move.pane.sequence.phase(), move.pane.applyState.getText());
            assertTrue(saves.isEmpty(), "Move trims");
        });
    }

    /** The ECU goes while the chooser is open: the writer stops at once and no session runs. */
    @Test
    void aStartWithoutAnEcuKeepsNoCopy() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.pane.liveChooser = (parent, tables, initial, text) -> {
                rig.ecu.connection = null;
                return new boolean[]{true, true};
            };
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            assertTrue(saves.isEmpty());
        });
    }

    @Test
    void aStartWhoseTrimMoveFailsKeepsNoCopy() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = rigThatOwesAMove(ini);
            rig.ecu.editsAllowed = false;
            rig.pane.start.doClick();
            rig.stopped();
            assertFalse(rig.pane.liveActive());
            assertEquals(VeApplySequence.Phase.FAILED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            assertTrue(saves.isEmpty());
        });
    }

    @Test
    void reconnectRestoreAndResetDataKeepNoCopy() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 12);
            assertEquals(1, saves.size());

            rig.pane.refresh();
            rig.disconnect();
            rig.pane.refresh();
            rig.link();
            rig.ecu.connection = new Object();
            rig.pane.refresh();
            rig.frames(lean(), 1);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertEquals(1, saves.size(), "a reconnect of the same tune");

            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            rig.frames(lean(), 0.2);
            assertTrue(rig.pane.restore.isEnabled());
            int edits = rig.ecu.edits;
            rig.pane.restore.doClick();
            assertEquals(edits + 1, rig.ecu.edits);
            assertEquals(1, saves.size(), "Restore starting VE");

            resetData(rig);
            assertEquals(1, saves.size(), "Reset data");
        });
    }

    private static void resetData(Rig rig) {
        rig.pane.resetConfirm = (parent, text) -> true;
        rig.pane.reset.doClick();
        assertEquals("Collected data reset.", VeWordingTest.unstamped(rig.pane.dataState.getText()));
    }

    /** As in every other test of the tab: no store, no copy, no line. */
    @Test
    void withoutAStoreNothingHappens() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            assertNull(rig.pane.startCopy);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            assertFalse(rig.pane.messageArea.text().contains(VeStartCopy.FAILED), rig.pane.messageArea.text());
        });
    }

    /** A rig whose copies all fail; the reading and writing go on as without one. */
    private static Rig failing(Rig rig) {
        rig.pane.startCopy = new VeStartCopy((pages, ini) -> {
            throw new IOException("no space");
        }, Runnable::run, Runnable::run);
        return rig;
    }

    private static void saysFailed(Rig rig, String when) {
        assertEquals("The copy of the tune from the last Start may not have been saved.", rig.pane.copyState.getText(),
            when);
        String text = rig.pane.messageArea.text();
        assertTrue(text.equals(VeStartCopy.FAILED) || text.endsWith("\n" + VeStartCopy.FAILED), when + ": " + text);
    }

    private static void saysNothing(Rig rig, String when) {
        assertEquals("", rig.pane.copyState.getText(), when);
        assertFalse(rig.pane.messageArea.text().contains(VeStartCopy.FAILED), when);
        assertFalse(rig.pane.detailsText().contains(VeStartCopy.FAILED), when);
    }

    @Test
    void aFailedCopySaysOneLineAndLeavesTheSessionAlone() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = failing(new Rig(ini, VeAutotuneTestModel.image(METRIC), null));
            Rig without = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            for (Rig each : new Rig[]{rig, without}) {
                each.frames(lean(), 1);
                each.pane.start.doClick();
            }
            saysFailed(rig, "at Start");
            assertTrue(rig.pane.detailsText().contains("  " + VeStartCopy.FAILED + "\n"), rig.pane.detailsText());
            // Another message before it does not share its line.
            rig.pane.applyState.setText("Something else.");
            assertTrue(rig.pane.messageArea.text().endsWith("Something else.\n" + VeStartCopy.FAILED),
                rig.pane.messageArea.text());
            rig.pane.applyState.setText("");
            assertTrue(rig.pane.liveActive());
            assertTrue(rig.notes.isEmpty(), rig.notes.toString());

            for (Rig each : new Rig[]{rig, without}) {
                each.frames(lean(), 12);
            }
            saysFailed(rig, "while the session runs");
            assertTrue(rig.ecu.edits >= 2, rig.ecu.edits + " writes");
            assertEquals(without.ecu.edits, rig.ecu.edits);
            assertArrayEquals(without.ecu.working.getContent(), rig.ecu.working.getContent());
            assertEquals(without.pane.liveState.getText(), rig.pane.liveState.getText());
            assertEquals(without.pane.burnArea.text(), rig.pane.burnArea.text());
        });
    }

    @Test
    void fileWorkThatThrowsOnTheEventThreadSaysTheSameLine() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = keeping(new Rig(ini, VeAutotuneTestModel.image(METRIC), null), work -> {
                throw new RejectedExecutionException("no thread");
            });
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            saysFailed(rig, "at Start");
            assertTrue(rig.pane.liveActive());
            rig.frames(lean(), 12);
            assertTrue(rig.ecu.edits >= 2, rig.ecu.edits + " writes");
        });
    }

    /** Whatever comes out of the copy itself, the pane says the same line and the session goes on. */
    @Test
    void whatTheCopyThrowsStopsAtThePane() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            List<String> log = new ArrayList<>();
            rig.pane.errorLog = (text, e) -> log.add(text);
            Executor refuses = work -> {
                throw new RejectedExecutionException("no thread");
            };
            rig.pane.startCopy = new VeStartCopy((pages, model) -> saves.add(pages), refuses, refuses);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertEquals(Collections.singletonList("The copy of the tune at Start failed"), log);
            saysFailed(rig, "at Start");
            assertTrue(rig.pane.liveActive());
            rig.frames(lean(), 12);
            assertTrue(rig.ecu.edits >= 2, rig.ecu.edits + " writes");
            assertTrue(rig.pane.liveActive());
            assertTrue(saves.isEmpty());
        });
    }

    @Test
    void theLineStaysOverALostLinkAndAnotherTune() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = failing(new Rig(ini, VeAutotuneTestModel.image(METRIC), null));
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            rig.disconnect();
            rig.pane.refresh();
            saysFailed(rig, "the link is lost");

            ConfigurationImage other = rig.ecu.working.clone();
            new VeAutotune(rig.ini, other, rig.ini.getVeAnalyzeMaps().get(0)).writeVe(other, 3, 4, 58);
            rig.ecu.working = other;
            rig.ecu.ram = other.clone();
            rig.context.fireConfigImageChanged(other);
            rig.ecu.connection = new Object();
            rig.link();
            rig.pane.refresh();
            assertEquals(58, rig.pane.tunesForUnitTest().get(0).ve.values[3][4], 1e-9, "the tab shows the other tune");
            saysFailed(rig, "another tune");

            keeping(rig, Runnable::run);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            saysNothing(rig, "the next Start runs");
        });
    }

    @Test
    void theLineStaysAfterStopResetDataAndRestore() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = failing(new Rig(ini, VeAutotuneTestModel.image(METRIC), null));
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 12);
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            rig.frames(lean(), 0.2);
            saysFailed(rig, "after Stop");

            int edits = rig.ecu.edits;
            rig.pane.restore.doClick();
            assertEquals(edits + 1, rig.ecu.edits);
            rig.frames(lean(), 0.2);
            saysFailed(rig, "after Restore starting VE");

            resetData(rig);
            rig.frames(lean(), 0.2);
            saysFailed(rig, "after Reset data");
        });
    }

    @Test
    void theLineStaysWhenTheNextStartIsCancelledAndGoesWhenOneRuns() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = failing(new Rig(ini, VeAutotuneTestModel.image(METRIC), null));
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            keeping(rig, held::add);

            rig.choice = null;
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveState.getText().startsWith("Live tuning cancelled."), rig.pane.liveState.getText());
            saysFailed(rig, "a cancelled Start");

            rig.choice = new boolean[]{true, true};
            rig.context.tuneWriteSettings.setManual(true);
            rig.pane.start.doClick();
            assertEquals(1, rig.notes.size(), "refused");
            saysFailed(rig, "a refused Start");
            rig.context.tuneWriteSettings.setManual(false);

            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            saysNothing(rig, "the next Start runs");
            held.get(0).run();
            assertEquals(1, saves.size());
            saysNothing(rig, "its copy is saved");
        });
    }

    @Test
    void aLateAnswerOfAnEarlierStartIsNotShown() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null);
            rig.pane.startCopy = new VeStartCopy((pages, model) -> {
                throw new IOException("too late");
            }, held::add, Runnable::run);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.pane.start.doClick();
            keeping(rig, Runnable::run);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            assertEquals(1, saves.size(), "the second Start's copy is saved");

            held.get(0).run();
            saysNothing(rig, "the first Start's copy fails afterwards");
        });
    }

    @Test
    void aGoodCopySaysNothing() throws Exception, IniParsingException {
        onEdt(ini -> {
            Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertEquals(1, saves.size());
            saysNothing(rig, "saved");
        });
    }

    /** What the console does once; no Start here, so the store writes nothing. */
    @Test
    void keepCopiesInSetsTheCopy() throws Exception, IniParsingException {
        onEdt(ini -> {
            VeAutotunePane pane = new VeAutotunePane(new UIContext());
            assertNull(pane.startCopy, "a pane keeps no copies unless told where");
            pane.keepCopiesIn(new RestorePointStore(dir, RestorePointStore.DEFAULT_KEEP, Clock.systemDefaultZone()));
            assertNotNull(pane.startCopy);
        });
    }
}
