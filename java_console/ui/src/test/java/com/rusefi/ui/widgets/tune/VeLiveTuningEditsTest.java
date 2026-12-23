package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static com.rusefi.ui.widgets.tune.VeAutotuneLivePaneTest.leanAt;
import static com.rusefi.ui.widgets.tune.VeAutotuneLivePaneTest.setRear;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Live tuning goes on over what the operator does in Tuning: a tune review or Manual write mode with a live write on
 * its way, an edit Tuning is still sending, a setting that clears the data, a loaded tune, hand edits, target-table
 * edits; and the texts that say so, for as long as they are true.
 */
class VeLiveTuningEditsTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int FRONT = 1;

    private static Map<String, Double> lean() {
        return frame(METRIC, 2000, 50, 1.08, 1.08);
    }

    private static VeAutotuneLivePaneTest.Rig rig(IniFileModel ini) {
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC), null);
        rig.pane.statusClock = () -> rig.time;
        return rig;
    }

    /** One frame, then the pane's refresh, as the console's timer runs them. */
    private static void step(VeAutotuneLivePaneTest.Rig rig, Map<String, Double> frame) {
        rig.frames(frame, VeAutotunePane.TEST_FRAME_SECONDS);
        rig.pane.refresh();
    }

    private static void run(VeAutotuneLivePaneTest.Rig rig, Map<String, Double> frame, double seconds,
                            @Nullable Runnable check) {
        for (double t = 0; t < seconds - 1e-9; t += VeAutotunePane.TEST_FRAME_SECONDS) {
            step(rig, frame);
            if (check != null) {
                check.run();
            }
        }
    }

    private static Map<String, Double> onTarget(VeAutotuneLivePaneTest.Rig rig) {
        return leanAt(rig, 3000, 70, 2, 2, 1.0);
    }

    private static void hold(VeAutotuneLivePaneTest.Rig rig, boolean review, boolean on) {
        if (review) {
            rig.context.setTuneReviewInProgress(on);
        } else {
            rig.ecu.manual = on;
            rig.context.tuneWriteSettings.setManual(on);
        }
    }

    /**
     * A1: a tune review opened, or Manual write mode switched on, while a live write is on its way: Tuning sends
     * nothing then, so the 10 s the ECU has to take the write do not run; they start afresh once Tuning may send.
     */
    @Test
    void aWriteInFlightWaitsOutAReviewOrManualModeWithoutTheConfirmCount() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        for (boolean review : new boolean[]{true, false}) {
            SwingUtilities.invokeAndWait(() -> {
                VeAutotuneLivePaneTest.Rig rig = rig(ini);
                rig.frames(lean(), 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                rig.frames(lean(), 3);
                rig.ecu.upload = false;
                int edits = rig.ecu.edits;
                for (int i = 0; i < 40 && rig.ecu.edits == edits; i++) {
                    step(rig, leanAt(rig, 3000, 70, 2, 2, 1.1));
                }
                assertTrue(rig.pane.writer.inFlight(), "a write is on its way");
                hold(rig, review, true);
                run(rig, leanAt(rig, 3000, 70, 2, 2, 1.1), 15, null);
                String what = review ? "review: " : "manual: ";
                assertTrue(rig.pane.liveActive(), what + rig.pane.liveState.getText());
                hold(rig, review, false);
                // Tuning has not sent it yet: the count starts again from here.
                run(rig, leanAt(rig, 3000, 70, 2, 2, 1.1), 5, null);
                assertTrue(rig.pane.liveActive(), what + rig.pane.liveState.getText());
                rig.ecu.upload = true;
                rig.ecu.ram = rig.ecu.working.clone();
                int sent = rig.ecu.edits;
                run(rig, leanAt(rig, 3000, 70, 2, 2, 1.1), 5, null);
                assertTrue(rig.pane.liveActive(), what + rig.pane.liveState.getText());
                assertTrue(rig.ecu.edits > sent, what + "writing goes on");
            });
        }
    }

    /** No text that is false while Tuning sends the operator's own edit. */
    private static void assertNoFalseText(VeAutotuneLivePaneTest.Rig rig, String what) {
        String live = rig.pane.liveState.getText();
        String at = what + " at " + String.format(Locale.ROOT, "%.1f", rig.time) + ": ";
        for (String wrong : new String[]{"restarted", "Press Burn", "Write to ECU", "Restore starting VE"}) {
            assertFalse(live.contains(wrong), at + live);
        }
        assertFalse(live.toLowerCase(Locale.ROOT).contains("waiting for live data"), at + live);
        for (int t = 0; t < 2; t++) {
            String card = rig.pane.statusStrip.textForUnitTest(t);
            assertFalse(card.toLowerCase(Locale.ROOT).contains("waiting for live data"), at + card);
        }
    }

    private static final String[] KINDS = {"VE cell", "VE block", "unused byte", "clearing setting"};

    private static void edit(VeAutotuneLivePaneTest.Rig rig, String kind) {
        switch (kind) {
            case "VE cell":
                rig.ecu.edit(image -> setRear(image, 0, 4, 60));
                break;
            case "VE block":
                rig.ecu.edit(image -> {
                    for (int row = 0; row < 2; row++) {
                        for (int col = 0; col < 3; col++) {
                            setRear(image, row, col, 55);
                        }
                    }
                });
                break;
            case "unused byte":
                rig.ecu.edit(image -> image.getContent()[VeAutotuneTestModel.SPARE_OFFSET]++);
                break;
            default:
                rig.ecu.edit(VeAutotuneLivePaneTest::otherTargetLoad);
        }
    }

    /**
     * A2: Tuning still sends the operator's edit (a VE hand edit, a block edit or a setting) on a slow link: live
     * tuning pauses with a plain text that asks nothing of the operator, and runs on the moment the ECU holds it.
     */
    @Test
    void anEditOnItsWayToTheEcuPausesWithAPlainTextAndRunsOnByItself() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        for (String kind : KINDS) {
            for (double delay : new double[]{0.5, 3}) {
                SwingUtilities.invokeAndWait(() -> {
                    String what = kind + ", " + delay + " s";
                    VeAutotuneLivePaneTest.Rig rig = rig(ini);
                    rig.frames(lean(), 1);
                    rig.pane.start.doClick();
                    assertTrue(rig.pane.liveActive(), rig.notes.toString());
                    run(rig, onTarget(rig), 3, null);
                    rig.ecu.upload = false;
                    edit(rig, kind);
                    rig.pane.refresh();
                    assertNoFalseText(rig, what);
                    boolean[] said = {rig.pane.liveState.getText().contains(VeLiveWriter.EDIT_IN_TRANSIT)};
                    run(rig, onTarget(rig), delay, () -> {
                        assertNoFalseText(rig, what);
                        said[0] |= rig.pane.liveState.getText().contains(VeLiveWriter.EDIT_IN_TRANSIT);
                    });
                    assertTrue(said[0], what + ": " + rig.pane.liveState.getText());
                    rig.ecu.upload = true;
                    rig.ecu.ram = rig.ecu.working.clone();
                    step(rig, onTarget(rig));
                    assertNoFalseText(rig, what);
                    assertTrue(rig.pane.liveActive(), what + ": " + rig.pane.liveState.getText());
                    assertNotEquals(VeLiveWriter.State.PAUSED, rig.pane.writer.state(),
                        what + ": " + rig.pane.liveState.getText());
                    int edits = rig.ecu.edits;
                    run(rig, leanAt(rig, 4000, 70, 2, 3, 1.06), 6, () -> assertNoFalseText(rig, what));
                    assertTrue(rig.ecu.edits > edits, what + ": runs on by itself");
                });
            }
        }
    }

    /** A2: an edit the ECU still does not hold after the time a write has to arrive gets the text it always got. */
    @Test
    void anEditTheEcuNeverTakesSaysWhatItSaysForAnyVeTheEcuDoesNotRun() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            run(rig, onTarget(rig), 3, null);
            rig.ecu.upload = false;
            edit(rig, "VE cell");
            rig.pane.refresh();
            run(rig, onTarget(rig), VeLiveWriter.CONFIRM_SECONDS - 0.5, () -> assertNoFalseText(rig, "VE cell"));
            run(rig, onTarget(rig), 1.5, null);
            String text = rig.pane.liveState.getText();
            assertTrue(text.contains("may have restarted"), text);
            assertTrue(rig.pane.liveActive(), text);
        });
    }

    /**
     * A2: the time Tuning has to send the operator's edit runs from the first edit the ECU does not hold yet; further
     * edits on a link that never delivers do not start it again, so the text that it does not arrive comes on time.
     */
    @Test
    void repeatedEditsTheEcuNeverTakesGetTheTextAfterTheTimeOfTheFirst() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            run(rig, onTarget(rig), 3, null);
            rig.ecu.upload = false;
            double from = rig.time;
            double said = Double.NaN;
            for (int i = 0; i < 160 && Double.isNaN(said); i++) {
                if (i % 40 == 0) {
                    int value = 60 + i / 40;
                    rig.ecu.edit(image -> setRear(image, 0, 4, value));
                    rig.pane.refresh();
                }
                step(rig, onTarget(rig));
                if (rig.pane.liveState.getText().contains("may have restarted")) {
                    said = rig.time - from;
                }
            }
            assertFalse(Double.isNaN(said), "never said: " + rig.pane.liveState.getText());
            assertEquals(VeLiveWriter.CONFIRM_SECONDS, said, 0.5, "from the first edit");
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
        });
    }

    /**
     * A3: after a setting that clears the data the session goes on, and while frames keep arriving the strip says
     * neither that the table was not chosen nor that live tuning is paused, nor that live data just started.
     */
    @Test
    void aClearingSettingShowsNoFalseCardWhileFramesKeepArriving() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            run(rig, onTarget(rig), 4, null);
            Runnable check = () -> {
                for (int t = 0; t < 2; t++) {
                    String card = rig.pane.statusStrip.textForUnitTest(t);
                    String at = "at " + String.format(Locale.ROOT, "%.1f", rig.time) + ": ";
                    assertNotEquals("not tuned live: not chosen in the Start window", card, at);
                    assertNotEquals("paused: see the message below", card, at);
                    assertNotEquals("waiting: " + VeAutotunePane.lowerFirst(VeRejectReason.DATA_GAP.text), card, at);
                    assertNotEquals("waiting: " + VeAutotunePane.lowerFirst(VeRejectReason.DATA_GAP.text),
                        rig.pane.cylinderLine(t).text, at);
                }
                assertNotEquals(VeRejectReason.DATA_GAP.text, rig.pane.status.getText());
            };
            rig.ecu.edit(VeAutotuneLivePaneTest::otherTargetLoad);
            rig.pane.refresh();
            assertTrue(VeWordingTest.unstamped(rig.pane.dataState.getText()).startsWith("Collected data cleared:"),
                VeWordingTest.unstamped(rig.pane.dataState.getText()));
            check.run();
            run(rig, onTarget(rig), 3, check);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
        });
    }

    /**
     * A3, R1: a cell 20 % lean at high load gets its first fuel after a setting that clears the data no later than it
     * would without the change.
     */
    @Test
    void fuelAtHighLoadWaitsNoLongerAfterAClearingSetting() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        double[] first = new double[2];
        for (boolean clear : new boolean[]{false, true}) {
            SwingUtilities.invokeAndWait(() -> {
                VeAutotuneLivePaneTest.Rig rig = rig(ini);
                rig.frames(lean(), 1);
                rig.pane.start.doClick();
                run(rig, onTarget(rig), 4, null);
                if (clear) {
                    rig.ecu.edit(VeAutotuneLivePaneTest::otherTargetLoad);
                    rig.pane.refresh();
                    assertTrue(VeWordingTest.unstamped(rig.pane.dataState.getText()).startsWith("Collected data cleared:"));
                }
                int edits = rig.ecu.edits;
                double from = rig.time;
                for (int i = 0; i < 100 && rig.ecu.edits == edits; i++) {
                    step(rig, leanAt(rig, 4000, 90, 3, 3, 1.2));
                }
                assertTrue(rig.ecu.edits > edits, "fuel goes in");
                first[clear ? 1 : 0] = rig.time - from;
            });
        }
        assertTrue(first[1] <= first[0] + 1e-9, "without a change " + first[0] + " s, after a clear " + first[1] + " s");
    }

    /**
     * B1: a loaded tune ends the session for good: Restore is off, the line says only why, and the data line says
     * the tune was loaded.
     */
    @Test
    void aLoadedTuneLeavesNoSessionToRestore() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 6);
            assertTrue(rig.ecu.edits >= 1);
            rig.context.setTuneReviewInProgress(true);
            rig.pane.refresh();
            rig.ecu.edit(image -> setRear(image, 0, 0, 44));
            rig.pane.refresh();
            rig.context.setTuneReviewInProgress(false);
            rig.pane.refresh();
            rig.frames(lean(), 1);
            assertFalse(rig.pane.liveActive());
            assertFalse(rig.pane.restore.isEnabled(), "nothing of the old session to restore");
            assertEquals(VeAutotunePane.TUNE_LOADED, rig.pane.liveState.getText());
            assertEquals("Collected data cleared: a tune was loaded in Tuning.", VeWordingTest.unstamped(rig.pane.dataState.getText()));
            assertEquals(44, rig.rear(0, 0), 1e-9);
        });
    }

    /**
     * B2: Restore of the VE from before Start moved the trims (the ECU holds them again) keeps a hand edit's fuel too:
     * the hand-edited cell takes the operator's value without the trim that comes back, so VE x (1 + trim) is the
     * operator's value; an untouched cell gets its VE from before the move.
     */
    @Test
    void restoreOfTheTrimFreeVeNeverUndoesAHandEdit() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            double[][][] held = {trims(0.04), trims(0.02)};
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini,
                VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                VeApplySequenceTest.FakeEcu.copy(held));
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            double before = rig.rear(1, 1);
            // As after a Start that moved these trims: the VE from before the move is the starting VE here.
            rig.pane.trimFreeStartForUnitTest(rig.pane.writer.session.veBytes(rig.ecu.working),
                VeApplySequenceTest.FakeEcu.copy(held));
            rig.frames(lean(), 6);
            assertTrue(rig.rear(1, 1) > before, "live wrote");
            rig.ecu.edit(image -> setRear(image, 3, 4, 70));
            rig.pane.refresh();
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            rig.pane.restore.doClick();
            rig.frames(lean(), 0.2);
            String text = rig.pane.liveState.getText();
            assertTrue(text.contains("before the learned trims were moved"), "the trim-free path: " + text);
            assertEquals(before, rig.rear(1, 1), 1e-9);
            // The rear table is on bank 1, whose trims (4 %) the ECU holds again.
            double[][][] returned = rig.ecu.trims;
            assertEquals(70, rig.rear(3, 4) * (1 + returned[0][3][4]), 0.1, "the operator's fuel: " + rig.rear(3, 4));
        });
    }

    /**
     * B3: a hand edit that comes while a live write is on its way: only the operator's cells count as edited and lose
     * data with their neighbours.
     */
    @Test
    void aHandEditDuringAWriteInFlightCountsOnlyTheOperatorsCells() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 3);
            rig.ecu.upload = false;
            int edits = rig.ecu.edits;
            for (int i = 0; i < 40 && rig.ecu.edits == edits; i++) {
                rig.frames(leanAt(rig, 3000, 70, 2, 2, 1.1), 0.1);
            }
            assertTrue(rig.pane.writer.inFlight());
            // A corner cell far from the write in flight (2/2 of both tables).
            rig.ecu.edit(image -> setRear(image, 0, 4, 70));
            rig.pane.refresh();
            assertEquals("VE cells were edited in Tuning: 4 cells around them lost their data; the rest is kept. Live "
                + "tuning goes on.", VeWordingTest.unstamped(rig.pane.dataState.getText()));
            rig.ecu.upload = true;
            rig.ecu.ram = rig.ecu.working.clone();
            rig.pane.refresh();
            rig.frames(leanAt(rig, 3000, 70, 2, 2, 1.1), 3);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertEquals(70, rig.rear(0, 4), 1e-9);
        });
    }

    /** The whole target table set to {@code lambda}. */
    private static void target(ConfigurationImage image, double lambda) {
        for (int i = 0; i < VeAutotuneTestModel.RPM_BINS.length * VeAutotuneTestModel.LOAD_BINS_KPA.length; i++) {
            image.getContent()[116 + i] = (byte) Math.round(lambda * 147);
        }
    }

    static final String TARGET_KEPT = "Collected data kept: the target table changed. Each reading was judged against "
        + "the target the ECU had at that moment.";

    /**
     * C3, C4: a target-table edit keeps the data and says why in plain words; where a frame lacks the ECU's own target,
     * the edited table is the target.
     */
    @Test
    void aTargetTableEditKeepsTheDataAndTheFallbackIsTheEditedTarget() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 3);
            rig.ecu.edit(image -> target(image, 0.90));
            rig.pane.refresh();
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertEquals(TARGET_KEPT, VeWordingTest.unstamped(rig.pane.dataState.getText()));
            Map<String, Double> noTarget = frame(METRIC, 2000, 50, 0.9, 0.9);
            noTarget.remove("targetLambda");
            rig.frames(noTarget, 0.3);
            String reading = VeAutotunePane.lambdaText(rig.pane.tunesForUnitTest().get(REAR), false);
            assertTrue(reading.contains("target 0.90"), reading);
        });
    }

    /**
     * D1: a data line shows for 30 s after its event and then goes; a new event replaces it.
     */
    @Test
    void aDataLineGoesAfterThirtySeconds() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 2);
            rig.ecu.edit(image -> target(image, 0.95));
            rig.pane.refresh();
            assertEquals(TARGET_KEPT, VeWordingTest.unstamped(rig.pane.dataState.getText()));
            rig.frames(lean(), VeAutotunePane.DATA_LINE_SHOW_SECONDS - 1);
            rig.pane.refresh();
            assertEquals(TARGET_KEPT, VeWordingTest.unstamped(rig.pane.dataState.getText()));
            rig.ecu.edit(image -> setRear(image, 3, 4, 70));
            rig.pane.refresh();
            assertTrue(VeWordingTest.unstamped(rig.pane.dataState.getText()).startsWith("VE cells were edited in Tuning"),
                VeWordingTest.unstamped(rig.pane.dataState.getText()));
            rig.frames(lean(), VeAutotunePane.DATA_LINE_SHOW_SECONDS - 1);
            rig.pane.refresh();
            assertTrue(VeWordingTest.unstamped(rig.pane.dataState.getText()).startsWith("VE cells were edited in Tuning"),
                "the new event's own 30 s: " + VeWordingTest.unstamped(rig.pane.dataState.getText()));
            rig.frames(lean(), 1.5);
            rig.pane.refresh();
            assertEquals("", VeWordingTest.unstamped(rig.pane.dataState.getText()));
            // A clearing setting's line goes too.
            rig.ecu.edit(VeAutotuneLivePaneTest::otherTargetLoad);
            rig.pane.refresh();
            assertTrue(VeWordingTest.unstamped(rig.pane.dataState.getText()).startsWith("Collected data cleared:"));
            rig.frames(lean(), VeAutotunePane.DATA_LINE_SHOW_SECONDS + 0.5);
            rig.pane.refresh();
            assertEquals("", VeWordingTest.unstamped(rig.pane.dataState.getText()));
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
        });
    }

    /** D1: the line that the data is kept after a reconnect to the same tune goes after 30 s like the others. */
    @Test
    void theReconnectLineGoesAfterThirtySeconds() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            VeAutotuneTestModel.collect(rig.pane, lean(), VeAutotuneTestModel.FULL_FRAMES);
            rig.pane.collect.setSelected(true);
            rig.disconnect();
            rig.pane.refresh();
            rig.link();
            rig.pane.refresh();
            assertTrue(VeWordingTest.unstamped(rig.pane.dataState.getText()).startsWith("Connected again to the ECU with the same tune"),
                VeWordingTest.unstamped(rig.pane.dataState.getText()));
            rig.frames(lean(), VeAutotunePane.DATA_LINE_SHOW_SECONDS - 1);
            rig.pane.refresh();
            assertTrue(VeWordingTest.unstamped(rig.pane.dataState.getText()).startsWith("Connected again"), VeWordingTest.unstamped(rig.pane.dataState.getText()));
            rig.frames(lean(), 1.5);
            rig.pane.refresh();
            assertEquals("", VeWordingTest.unstamped(rig.pane.dataState.getText()));
        });
    }

    /** C4: a target-table edit together with a setting of the keep list: one line names both. */
    @Test
    void aTargetTableEditWithAnotherKeptSettingNamesBoth() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.keptSettingIni();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 3);
            rig.ecu.edit(image -> {
                target(image, 0.90);
                image.getContent()[VeAutotuneTestModel.KEPT_SETTING_OFFSET] ^= (byte) 0x80;
            });
            rig.pane.refresh();
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertEquals("Collected data kept: only O2 sensor heating and smoothing changed, which does not change "
                + "what the VE needs. The target table changed too. Each reading was judged against the target the "
                + "ECU had at that moment.", VeWordingTest.unstamped(rig.pane.dataState.getText()));
        });
    }

    @Test
    void theChangedTipReadsAsASentence() {
        assertEquals("Changed: a thin dotted frame stays on every cell whose fuel changed since Start; in the Change % "
            + "view the colour shows it", VeTableView.CHANGED_TIP);
    }

    /** D2: the Change % view says that hand-edited cells count from the operator's value, and such a cell's tip too. */
    @Test
    void theChangeViewSaysHandEditedCellsCountFromTheOperatorsValue() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 3);
            rig.pane.tableView.setView(VeTableCells.View.CHANGE);
            rig.pane.refresh();
            String note = VeTableView.HAND_EDITED_NOTE;
            assertFalse(rig.pane.tableView.caption.getText().contains(note), rig.pane.tableView.caption.getText());
            rig.ecu.edit(image -> setRear(image, 3, 4, 70));
            rig.pane.refresh();
            assertTrue(rig.pane.tableView.caption.getText().contains(note), rig.pane.tableView.caption.getText());
            String tip = rig.pane.tableView.cells().numbers(REAR, 3, 4);
            assertTrue(tip.contains(VeTableCells.HAND_EDITED_TIP), tip);
            String other = rig.pane.tableView.cells().numbers(REAR, 2, 2);
            assertFalse(other.contains(VeTableCells.HAND_EDITED_TIP), other);
            assertFalse(rig.pane.tableView.cells().numbers(FRONT, 3, 4).contains(VeTableCells.HAND_EDITED_TIP));
        });
    }

    /**
     * E1: Manual write mode: not even a keep-armed write that was waiting for the link goes out, and none is sent
     * while it lasts.
     */
    @Test
    void manualWriteModeSendsNoKeepArmedWrite() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.image(METRIC), true, true,
            false, 2, false);
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, null);
            Deferring keeping = new Deferring(rig);
            rig.pane.setEcuForUnitTest(keeping);
            Map<String, Double> right = frame(METRIC, 2000, 50, 1.0, 1.0);
            rig.frames(right, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            for (int i = 0; i < 200 && keeping.pending.isEmpty(); i++) {
                rig.frames(right, 0.1);
                keeping.deliver();
            }
            for (int i = 0; i < 200 && keeping.pending.isEmpty(); i++) {
                rig.frames(right, 0.1);
            }
            assertFalse(keeping.pending.isEmpty(), "a keep-armed write waits for the link");
            int sent = keeping.sent.size();
            rig.ecu.manual = true;
            rig.frames(right, 0.1);
            keeping.deliver();
            for (int i = 0; i < 120; i++) {
                rig.frames(right, 0.1);
                keeping.deliver();
            }
            assertEquals(VeLiveWriter.MANUAL_PAUSE, rig.pane.writer.message());
            assertEquals(sent, keeping.sent.size(), "no keep-armed write in Manual write mode: " + keeping.sent);
            rig.ecu.manual = false;
            for (int i = 0; i < 120; i++) {
                rig.frames(right, 0.1);
                keeping.deliver();
            }
            assertTrue(keeping.sent.size() > sent, "keep-armed goes on in Auto");
        });
    }

    /** [tag:ve_keep_armed] A keep-armed write waits for the link until {@link #deliver}. */
    static final class Deferring extends VeKeepArmedPaneTest.Keeping {
        final List<Runnable> pending = new ArrayList<>();

        Deferring(VeAutotuneLivePaneTest.Rig rig) {
            super(rig);
        }

        @Override
        public void keepArmed(int offset, byte[] bytes, BooleanSupplier stillWanted,
                              Consumer<VeKeepArmed.Answer> result) {
            pending.add(() -> super.keepArmed(offset, bytes, stillWanted, result));
        }

        void deliver() {
            List<Runnable> now = new ArrayList<>(pending);
            pending.clear();
            now.forEach(Runnable::run);
        }
    }
}
