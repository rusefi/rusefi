package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_keep_armed] Keep-armed from the tab: the tune's "Suspend corrections after VE edits" switches it, the Start
 * window, the status line and Details say what stays off and until when, and nothing goes out after Stop or where the
 * setting is off or missing.
 */
class VeKeepArmedPaneTest {
    private static final boolean METRIC = true;

    /** The rig's ECU, which takes every keep-armed write and counts it with the bytes and the rig's time. */
    static class Keeping implements VeApplySequence.Ecu {
        final VeApplySequenceTest.FakeEcu ecu;
        final VeAutotuneLivePaneTest.Rig rig;
        final List<Double> sent = new ArrayList<>();
        final List<Boolean> same = new ArrayList<>();
        /** Per keep-armed write: whether a trim clear, or a trim check, held the link as it was asked for. */
        final List<Boolean> clearing = new ArrayList<>();
        final List<Boolean> checking = new ArrayList<>();
        /** The ECU takes the keep-armed writes; false answers each as not taken. */
        boolean takes = true;
        /** Whether the ECU's stored trims are proven loaded; null asks the rig's ECU. */
        @Nullable
        Boolean loadProven;

        Keeping(VeAutotuneLivePaneTest.Rig rig) {
            this.rig = rig;
            ecu = rig.ecu;
        }

        @Override
        public void keepArmed(int offset, byte[] bytes, BooleanSupplier stillWanted,
                              Consumer<VeKeepArmed.Answer> result) {
            if (!stillWanted.getAsBoolean()) {
                result.accept(null);
                return;
            }
            sent.add(rig.time);
            clearing.add(rig.pane.trimClear != null && rig.pane.trimClear.busy());
            checking.add(rig.pane.debtCheck != null && rig.pane.debtCheck.busy());
            same.add(java.util.Arrays.equals(ecu.ram.getRange(offset, bytes.length), bytes));
            result.accept(takes ? VeKeepArmed.Answer.TAKEN : VeKeepArmed.Answer.REFUSED);
        }

        @Override
        public boolean edit(Consumer<ConfigurationImage> edit) {
            return ecu.edit(edit);
        }

        @Override
        public boolean edit(Consumer<ConfigurationImage> edit, Object group) {
            return ecu.edit(edit, group);
        }

        @Nullable
        @Override
        public ConfigurationImage working() {
            return ecu.working();
        }

        @Nullable
        @Override
        public ConfigurationImage ram() {
            return ecu.ram();
        }

        @Nullable
        @Override
        public Object connection() {
            return ecu.connection();
        }

        @Override
        public boolean manualWrite() {
            return ecu.manualWrite();
        }

        @Override
        public boolean engineStopped() {
            return ecu.engineStopped();
        }

        @Override
        public void readTrims(Consumer<double[][][]> result) {
            ecu.readTrims(result);
        }

        @Override
        public void readTrims(Consumer<double[][][]> result, BooleanSupplier giveWay) {
            ecu.readTrims(result, giveWay);
        }

        @Override
        public VeLtftTrims.Load trimLoad(@Nullable double[][][] read) {
            return ecu.trimLoad(read);
        }

        @Override
        public void resetTrims(Consumer<Boolean> result) {
            ecu.resetTrims(result);
        }

        @Override
        public void saveTrims(Consumer<Boolean> result) {
            ecu.saveTrims(result);
        }

        @Override
        public boolean trimsLoadProven(@Nullable double[][][] read) {
            return loadProven != null ? loadProven : ecu.trimsLoadProven(read);
        }

        @Nullable
        @Override
        public VeLtftTrims.ZeroCell zeroCell(int bank, int row, int col) {
            return ecu.zeroCell(bank, row, col);
        }

        @Override
        public void zeroTrimCell(VeLtftTrims.ZeroCell cell, BooleanSupplier stillWanted, Consumer<Boolean> result) {
            ecu.zeroTrimCell(cell, stillWanted, result);
        }
    }

    private static Map<String, Double> right() {
        return frame(METRIC, 2000, 50, 1.0, 1.0);
    }

    private static Map<String, Double> lean() {
        return frame(METRIC, 2000, 50, 1.06, 1.0);
    }

    static Keeping rig(IniFileModel ini, ConfigurationImage image) {
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, null);
        Keeping keeping = new Keeping(rig);
        rig.pane.setEcuForUnitTest(keeping);
        return keeping;
    }

    @Test
    void withTheDetectorOnTheTextsSayWhatStaysOffUntilAfterStopAndNothingIsSentAfterIt() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.image(METRIC), true, true,
            false, 2, false);
        // Closed loop on, its learning off; MAP prediction is no accel enrichment the ECU suspends.
        VeLiveWindow.Suspended off = new VeLiveWindow.Suspended(false, true, false, false);
        SwingUtilities.invokeAndWait(() -> {
            Keeping keeping = rig(ini, image);
            VeAutotuneLivePaneTest.Rig rig = keeping.rig;
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            String kept = VeLiveWindow.keptOff(off, false);
            assertTrue(rig.windowText.contains(kept), rig.windowText);
            assertEquals("From Start until about 20 seconds after Stop, the ECU keeps closed loop off (\"Suspend "
                + "corrections after VE edits\" is on)." + VeLiveWindow.KEEPS_SENDING_ONE + VeLiveWindow.STFT_AFTER_STOP,
                kept);
            rig.frames(lean(), 0.3);
            assertEquals(1, keeping.sent.size(), "the first one goes out as soon as the session is live");
            rig.frames(lean(), 40);
            rig.frames(right(), 30);
            assertTrue(rig.ecu.edits >= 1, "the session wrote");
            assertTrue(keeping.sent.size() >= 4, keeping.sent.toString());
            assertFalse(keeping.same.contains(false), "the bytes the RAM holds");
            for (int i = 1; i < keeping.sent.size(); i++) {
                assertTrue(keeping.sent.get(i) - keeping.sent.get(i - 1) >= VeKeepArmed.KEEP_ARMED_SECONDS - 1e-6,
                    keeping.sent.toString());
            }
            String status = rig.pane.liveState.getText();
            assertTrue(status.contains(VeLiveWindow.keptOffShort(off)), status);
            assertTrue(rig.pane.detailsText().contains(kept), rig.pane.detailsText());

            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            int sent = keeping.sent.size();
            rig.frames(right(), 30);
            assertEquals(sent, keeping.sent.size(), "nothing after Stop");
            status = rig.pane.liveState.getText();
            assertTrue(status.endsWith(" Closed loop comes back within about 20 s after Stop."), status);
            assertFalse(status.contains(VeLiveWindow.keptOffShort(off)), status);
        });
    }

    /**
     * Another console tab in front is no Stop: the keep-armed writes go on at the times they go out with the tab
     * showing, and the session writes the same cells.
     */
    @Test
    void keepArmedGoesOnWhileTheTabIsHidden() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.image(METRIC), true, true,
            false, 2, false);
        List<List<Double>> sent = new ArrayList<>();
        List<Integer> edits = new ArrayList<>();
        for (boolean hide : new boolean[]{false, true}) {
            SwingUtilities.invokeAndWait(() -> {
                Keeping keeping = rig(ini, image);
                VeAutotuneLivePaneTest.Rig rig = keeping.rig;
                rig.frames(lean(), 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                rig.frames(lean(), 0.3);
                assertEquals(1, keeping.sent.size());
                if (hide) {
                    rig.pane.showingChanged(false);
                    assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
                }
                rig.frames(lean(), 30);
                assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
                assertTrue(keeping.sent.size() >= 4, keeping.sent.toString());
                for (int i = 1; i < keeping.sent.size(); i++) {
                    assertTrue(keeping.sent.get(i) - keeping.sent.get(i - 1)
                        >= VeKeepArmed.KEEP_ARMED_SECONDS - 1e-6, keeping.sent.toString());
                }
                sent.add(new ArrayList<>(keeping.sent));
                edits.add(rig.ecu.edits);
                rig.pane.start.doClick();
                assertFalse(rig.pane.liveActive());
                int after = keeping.sent.size();
                rig.frames(right(), 30);
                assertEquals(after, keeping.sent.size(), "nothing after Stop");
            });
        }
        assertEquals(sent.get(0), sent.get(1), "hidden or not, the same keep-armed writes");
        assertEquals(edits.get(0), edits.get(1), "hidden or not, the same live writes");
    }

    /**
     * R6: a setting changed in Tuning that clears the collected data leaves the session and its keep-armed cadence as
     * they were: no gap between rear-table writes longer than the 5 s.
     */
    @Test
    void keepArmedHasNoGapAcrossASettingChange() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.image(METRIC), true, true,
            false, 2, false);
        SwingUtilities.invokeAndWait(() -> {
            Keeping keeping = rig(ini, image);
            VeAutotuneLivePaneTest.Rig rig = keeping.rig;
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(right(), 12);
            int before = keeping.sent.size();
            assertTrue(before >= 2, keeping.sent.toString());
            VeLiveWriter writer = rig.pane.writer;
            rig.ecu.edit(VeAutotuneLivePaneTest::otherTargetLoad);
            rig.pane.refresh();
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertSame(writer, rig.pane.writer);
            rig.frames(right(), 20);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertTrue(keeping.sent.size() >= before + 3, keeping.sent.toString());
            for (int i = 1; i < keeping.sent.size(); i++) {
                double gap = keeping.sent.get(i) - keeping.sent.get(i - 1);
                assertTrue(gap <= VeKeepArmed.KEEP_ARMED_SECONDS + VeAutotunePane.TEST_FRAME_SECONDS + 1e-6,
                    keeping.sent.toString());
            }
        });
    }

    @Test
    void withTheDetectorOffOrMissingNothingIsSentAndTheTextsAreAsBefore() throws Exception, IniParsingException {
        for (boolean missing : new boolean[]{true, false}) {
            IniFileModel ini = missing ? VeAutotuneTestModel.ini() : VeAutotuneTestModel.tuningDetectorIni();
            ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
            SwingUtilities.invokeAndWait(() -> {
                Keeping keeping = rig(ini, image);
                VeAutotuneLivePaneTest.Rig rig = keeping.rig;
                rig.frames(lean(), 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                rig.frames(lean(), 30);
                assertTrue(keeping.sent.isEmpty(), keeping.sent.toString());
                for (String text : new String[]{rig.windowText, rig.pane.liveState.getText(), rig.pane.detailsText()}) {
                    assertFalse(text.contains("From Start until"), text);
                    assertFalse(text.contains("stay off until"), text);
                }
                rig.pane.start.doClick();
                assertFalse(rig.pane.liveState.getText().contains("come back"), rig.pane.liveState.getText());
            });
        }
    }

    /**
     * [tag:ve_keep_armed] The status line says the corrections stay off only with evidence: a write to the rear table
     * the ECU took within the last 20 s, or the ECU's own word where it reports one.
     */
    @Test
    void theStatusLineSaysStaysOffOnlyWithEvidence() {
        VeLiveWindow.Suspended ae = new VeLiveWindow.Suspended(true, false, false, false);
        VeLiveWindow.Suspended all = new VeLiveWindow.Suspended(true, true, true, true);
        VeLiveWindow.Suspended none = new VeLiveWindow.Suspended(false, false, false, false);
        assertEquals("Accel enrichment stays off until about 20 s after Stop: open the throttle gently.",
            VeAutotunePane.keptOffLine(ae, null, 5, 30, false, false), "the ECU took a write 5 s ago");
        assertEquals("Accel enrichment stays off until about 20 s after Stop: open the throttle gently.",
            VeAutotunePane.keptOffLine(ae, null, 20, 30, false, false));
        assertEquals("Live tuning has not reached the ECU's rear VE table for 25 s, so accel enrichment may be back "
            + "on.", VeAutotunePane.keptOffLine(ae, null, 25.6, 60, false, false));
        assertEquals("Live tuning has not reached the ECU's rear VE table since Start, so accel enrichment may be on.",
            VeAutotunePane.keptOffLine(ae, null, Double.NaN, 4, false, false));
        assertEquals("", VeAutotunePane.keptOffLine(ae, null, Double.NaN, 0.5, false, false), "the first answer is a moment away");
        assertEquals("", VeAutotunePane.keptOffLine(none, null, 25, 60, false, false), "nothing is on that it turns off");
        assertEquals("", VeAutotunePane.keptOffLine(none, null, 5, 60, false, false));
        // The ECU's own word.
        assertEquals(VeLiveWindow.keptOffShort(all), VeAutotunePane.keptOffLine(all, 1.0, Double.NaN, 60, false, false),
            "it says it suspends");
        assertEquals("", VeAutotunePane.keptOffLine(all, 0.0, 1.0, 60, false, false), "the ECU took it a moment ago");
        assertEquals(VeAutotunePane.NOT_SUSPENDED, VeAutotunePane.keptOffLine(all, 0.0, 3.5, 60, false, false));
        assertEquals(VeAutotunePane.NOT_SUSPENDED, VeAutotunePane.keptOffLine(all, 0.0, 15, 60, false, false));
        assertEquals(VeLiveWindow.notReached(all, 25), VeAutotunePane.keptOffLine(all, 0.0, 25, 60, false, false));
        // [tag:ve_keep_armed_after_stop] While nothing can be sent: no promise about Stop.
        assertEquals("Accel enrichment is off for now: open the throttle gently.",
            VeAutotunePane.keptOffLine(ae, null, 5, 30, true, false), "a lost link, a write taken 5 s ago");
        assertEquals("Accel enrichment is off for now: open the throttle gently.",
            VeAutotunePane.keptOffLine(ae, null, 5, 30, false, true), "the engine stopped, a write taken 5 s ago");
        assertEquals(VeLiveWindow.notReached(ae, 25), VeAutotunePane.keptOffLine(ae, null, 25, 60, true, false));
        assertEquals("", VeAutotunePane.keptOffLine(ae, null, 25, 60, false, true), "nothing is sent on purpose");
        assertEquals("Accel enrichment, closed loop, trim learning and the overrun fuel cut are off for now: open the "
            + "throttle gently.", VeAutotunePane.keptOffLine(all, 1.0, 25, 60, false, true), "the ECU's own word");
        assertEquals("Closed loop is off for now.", VeLiveWindow.offForNow(new VeLiveWindow.Suspended(false, true,
            false, false)));
        assertEquals("Accel enrichment comes back within about 20 s after the Restore.",
            VeLiveWindow.comeBackAfterRestore(ae));
        assertEquals("Accel enrichment, closed loop, trim learning and the overrun fuel cut stay off until about 20 s "
            + "after Stop: open the throttle gently.", VeLiveWindow.keptOffShort(all));
        assertEquals("Closed loop and the overrun fuel cut stay off until about 20 s after Stop.",
            VeLiveWindow.keptOffShort(new VeLiveWindow.Suspended(false, true, false, true)));
        assertEquals("Accel enrichment, closed loop, trim learning and the overrun fuel cut come back within about 20 s "
            + "after Stop.", VeLiveWindow.comeBack(all));
        assertEquals("Accel enrichment comes back within about 20 s after Stop.", VeLiveWindow.comeBack(ae));
        assertEquals("", VeLiveWindow.comeBack(none));
    }

    /** The Start window's sentence in each state of the tune; only what the tune has on is named. */
    @Test
    void theStartWindowSaysWhatStaysOffFromStartUntilAfterStop() {
        VeLiveWindow.Suspended all = new VeLiveWindow.Suspended(true, true, true, true);
        assertEquals("From Start until about 20 seconds after Stop, the ECU keeps accel enrichment, closed loop, trim "
                + "learning and the overrun fuel cut off (\"Suspend corrections after VE edits\" is on), so its learned "
                + "trims stay as they are and old trims are not cleared during the session." + VeLiveWindow.KEEPS_SENDING
                + VeLiveWindow.GENTLE_THROTTLE + VeLiveWindow.STFT_AFTER_STOP, VeLiveWindow.keptOff(all, true));
        assertEquals("From Start until about 20 seconds after Stop, the ECU keeps accel enrichment and the overrun fuel "
                + "cut off (\"Suspend corrections after VE edits\" is on)." + VeLiveWindow.KEEPS_SENDING
                + VeLiveWindow.GENTLE_THROTTLE, VeLiveWindow.keptOff(new VeLiveWindow.Suspended(true, false, false,
            true), true));
        assertEquals("From Start until about 20 seconds after Stop, the ECU keeps closed loop off (\"Suspend "
                + "corrections after VE edits\" is on), so old trims are not cleared during the session."
                + VeLiveWindow.KEEPS_SENDING_ONE + VeLiveWindow.STFT_AFTER_STOP, VeLiveWindow.keptOff(
            new VeLiveWindow.Suspended(false, true, false, false), true));
        assertEquals(VeLiveWindow.NOTHING_KEPT_OFF, VeLiveWindow.keptOff(new VeLiveWindow.Suspended(false, false, true,
            false), true), "learning counts only with closed loop on");
        String window = VeLiveWindow.text(VeOldLimits.LIMITS, "from 75 kPa", VeLiveWindow.Trims.NONE, false, false,
            false, false, true, all, false, "");
        assertTrue(window.contains(VeLiveWindow.keptOff(all, true)), window);
        assertFalse(window.contains("After every change"), "one sentence, not two: " + window);
        assertFalse(window.contains("while changes come less than 20 s apart"), window);
        assertFalse(window.contains(VeLiveWindow.CLEARS_TRIMS), "no clear during a kept session: " + window);
        VeLiveWindow.Suspended learns = new VeLiveWindow.Suspended(false, true, true, true);
        String learning = VeLiveWindow.text(VeOldLimits.LIMITS, "from 75 kPa", VeLiveWindow.Trims.NONE, false, false,
            true, false, false, learns, true, "");
        assertTrue(learning.contains(VeLiveWindow.keptOff(learns, false)), learning);
        assertFalse(learning.contains("keeps learning trims"), "a kept session learns no trims: " + learning);
        assertEquals(" To keep them off, live tuning sends one rear VE cell again, unchanged, every 5 seconds when it "
            + "has nothing else to send.", VeLiveWindow.KEEPS_SENDING);
        assertEquals(" To keep it off, live tuning sends one rear VE cell again, unchanged, every 5 seconds when it "
            + "has nothing else to send.", VeLiveWindow.KEEPS_SENDING_ONE);
    }

    /**
     * The Start window for an ECU that learns trims, with its closed loop on, in a session that keeps nothing armed:
     * learned, unread and cleared trims.
     */
    private static List<String> trimWindows() {
        List<String> windows = new ArrayList<>();
        for (VeLiveWindow.Trims trims : new VeLiveWindow.Trims[]{VeLiveWindow.Trims.LEARNED, VeLiveWindow.Trims.UNREAD}) {
            for (boolean clears : new boolean[]{false, true}) {
                windows.add(VeLiveWindow.text(VeOldLimits.LIMITS, "from 75 kPa", trims, false, false, true, true,
                    clears, null, false, ""));
            }
        }
        return windows;
    }

    /**
     * [tag:ve_keep_armed_learns_no_trims] A kept session with an ECU whose tune learns trims (correction on; closed loop
     * and its learning not switched off in the INI): the ECU learns none until Stop, so the session counts it as an ECU
     * that does not learn. The Start window says the trims stay, not that the ECU gives them back, and no cell waits
     * for a trim the ECU gives back.
     */
    @Test
    void aKeptSessionCountsTheEcuAsLearningNoTrims() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.tuningDetectorIni();
        ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.tuningDetector(
            VeAutotuneTestModel.image(METRIC)));
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, new double[][][]{
                VeAutotuneTestModel.trims(-0.04), VeAutotuneTestModel.trims(0.02)});
            Keeping keeping = new Keeping(rig);
            rig.pane.setEcuForUnitTest(keeping);
            rig.ecu.running = true;
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            // One step ahead, by the owner's decision. The ECU learns again after Stop, but its closed loop and trims
            // take minutes to catch up (default_fuel.cpp: short-term 30 s, long-term 300 s at cruise).
            assertTrue(rig.windowText.contains(VeLiveWindow.TRIMS_STAY + " Where a trim already takes fuel out, live "
                + "tuning takes out at most 5 % more (2 % at high load). The ECU learns no trims during the session, so "
                + "those cells can run up to that much lean until its closed loop and trims have caught up after Stop. "
                + "That can take a few minutes of riding in those cells. Where a trim adds fuel, those cells run rich by "
                + "that trim until the ECU has taken it back. Above the short-term trim limit (5 % by default) that takes "
                + "longer: at idle, with the default trim settings, up to an hour."),
                rig.windowText);
            assertFalse(rig.windowText.contains("until about 20 seconds after Stop, so"), rig.windowText);
            assertFalse(rig.windowText.contains("until the trims are moved with the engine stopped"), rig.windowText);
            assertFalse(rig.windowText.contains(VeLiveWindow.TRIMS_FOLLOW), rig.windowText);
            assertFalse(rig.windowText.contains("give the trim back"), rig.windowText);
            assertFalse(rig.windowText.contains("keeps learning trims"), rig.windowText);
            rig.frames(lean(), 3);
            for (int t = 0; t < 2; t++) {
                assertFalse(rig.pane.writer.session.ecuRelearns(t, 1, 1), "the session counts no trim given back");
            }
        });
    }

    /**
     * [tag:ve_keep_armed_learns_no_trims] A kept session whose tune has closed loop off: the ECU never learns trims with
     * it, during the session or after, so the Start window keeps the sentence of a tune that does not learn.
     */
    @Test
    void aKeptSessionWithClosedLoopOffInTheTuneSaysTheTrimsStayUntilMoved() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.ltftCorrecting(
            VeAutotuneTestModel.image(METRIC)), true, false, false, 0, true);
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, new double[][][]{
                VeAutotuneTestModel.trims(-0.04), VeAutotuneTestModel.trims(0.02)});
            Keeping keeping = new Keeping(rig);
            rig.pane.setEcuForUnitTest(keeping);
            rig.ecu.running = true;
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            assertTrue(rig.windowText.contains(VeLiveWindow.TRIMS_STAY + " " + VeLiveWindow.TRIMS_STUCK), rig.windowText);
            assertFalse(rig.windowText.contains("after Stop, so those cells"), rig.windowText);
        });
    }

    /** A session that does not keep the suspend says what it said before. */
    @Test
    void aSessionThatDoesNotKeepTheSuspendSaysTheEcuGivesTheTrimBack() {
        for (String window : trimWindows()) {
            assertTrue(window.contains(VeLiveWindow.TRIMS_FOLLOW), window);
            assertFalse(window.contains("until the session ends"), window);
        }
    }

    /** What the four texts of a session say in one tune, read from the tab. */
    static final class Texts {
        /** The Start window's paragraph about "Suspend corrections after VE edits"; empty for none. */
        String window = "";
        /** The whole Start window. */
        String wholeWindow = "";
        /** The status line while the session runs. */
        String status;
        /** The lines of Details about closed loop and the setting. */
        String details = "";
        /** The status line after Stop. */
        String afterStop;
        /** Keep-armed writes sent in the session. */
        int keptWrites;

        @Override
        public String toString() {
            return "START WINDOW: " + window + "\nSTATUS LINE: " + status + "\nDETAILS: " + details
                + "\nAFTER STOP: " + afterStop;
        }
    }

    /**
     * A session of 5 s on a right cell in a tune with these settings, with trims learned and counted, and the texts it
     * shows; printed for the record.
     */
    private static Texts texts(String name, boolean detector, boolean closedLoop, boolean overrunCut, int accelMode,
                               boolean learning) throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.ltftCorrecting(
            VeAutotuneTestModel.image(METRIC)), detector, closedLoop, overrunCut, accelMode, learning);
        Texts texts = new Texts();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, new double[][][]{
                VeAutotuneTestModel.trims(-0.04), VeAutotuneTestModel.trims(0.02)});
            Keeping keeping = new Keeping(rig);
            rig.pane.setEcuForUnitTest(keeping);
            rig.ecu.running = true;
            rig.frames(right(), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(right(), 5);
            texts.wholeWindow = rig.windowText;
            for (String paragraph : rig.windowText.split("\n\n")) {
                if (paragraph.contains("Suspend corrections after VE edits")) {
                    texts.window = paragraph;
                }
            }
            texts.status = rig.pane.liveState.getText();
            List<String> lines = new ArrayList<>();
            for (String line : rig.pane.detailsText().split("\n")) {
                String trimmed = line.trim();
                if (trimmed.startsWith("Closed loop") || trimmed.startsWith("From Start")
                        || trimmed.startsWith("\"Suspend corrections")) {
                    lines.add(trimmed);
                }
            }
            texts.details = String.join(" | ", lines);
            texts.keptWrites = keeping.sent.size();
            rig.pane.start.doClick();
            rig.frames(right(), 1);
            texts.afterStop = rig.pane.liveState.getText();
        });
        System.out.println("=== " + name + "\n" + texts);
        return texts;
    }

    /**
     * [tag:ve_keep_armed] The owner's tune (detector on, closed loop off, overrun fuel cut off, accel enrichment "MS
     * Adder"): the texts speak of accel enrichment only, and Details keeps its line that closed loop is off.
     */
    @Test
    void theOwnersTuneNamesAccelEnrichmentOnly() throws Exception, IniParsingException {
        Texts texts = texts("owner: detector on, closed loop off, overrun cut off, MS Adder", true, false, false, 0,
            false);
        assertEquals("From Start until about 20 seconds after Stop, the ECU keeps accel enrichment off (\"Suspend "
            + "corrections after VE edits\" is on). To keep it off, live tuning sends one rear VE cell again, unchanged, "
            + "every 5 seconds when it has nothing else to send." + VeLiveWindow.GENTLE_THROTTLE, texts.window,
            texts.toString());
        assertTrue(texts.status.endsWith(" Accel enrichment stays off until about 20 s after Stop: open the throttle "
            + "gently."), texts.toString());
        assertTrue(texts.details.contains("Closed loop: off in the tune, so its trims do not move."), texts.toString());
        assertTrue(texts.details.contains(texts.window), texts.toString());
        assertTrue(texts.afterStop.endsWith(" Accel enrichment comes back within about 20 s after Stop."),
            texts.toString());
        assertFalse(texts.wholeWindow.contains("short-term trim"), texts.wholeWindow);
        for (String text : new String[]{texts.window, texts.status, texts.afterStop}) {
            assertFalse(text.contains("closed loop") || text.contains("Closed loop"), text);
            assertFalse(text.contains("overrun"), text);
        }
    }

    /** [tag:ve_keep_armed] Closed loop, trim learning and the overrun fuel cut on: all of them are named. */
    @Test
    void aTuneWithClosedLoopOnNamesEverythingItHasOn() throws Exception, IniParsingException {
        Texts texts = texts("closed loop on: detector on, closed loop on, learning on, overrun cut on, MS Adder", true,
            true, true, 0, true);
        assertEquals("From Start until about 20 seconds after Stop, the ECU keeps accel enrichment, closed loop, trim "
            + "learning and the overrun fuel cut off (\"Suspend corrections after VE edits\" is on), so its learned "
            + "trims stay as they are. To keep them off, live tuning sends one rear VE cell again, unchanged, every 5 "
            + "seconds when it has nothing else to send. Open the throttle gently: no snap throttle at load. After Stop "
            + "the ECU's short-term trim comes back at its old value. Until its closed loop has corrected it, usually a "
            + "minute or two, the engine can run leaner or richer by that value, at most by the tune's short-term trim "
            + "limit (5 % by default).", texts.window, texts.toString());
        assertTrue(texts.wholeWindow.contains(" Where a trim already takes fuel out, live tuning takes out at most 5 % "
            + "more (2 % at high load). The ECU learns no trims during the session, so those cells can run up to that "
            + "much lean until its closed loop and trims have caught up after Stop. That can take a few minutes of riding in those "
            + "cells. Where a trim adds fuel, those cells run rich by that trim until the ECU has taken it back. Above "
            + "the short-term trim limit (5 % by default) that takes longer: at idle, with the default trim settings, up "
            + "to an hour. "), texts.wholeWindow);
        assertTrue(texts.status.endsWith(" Accel enrichment, closed loop, trim learning and the overrun fuel cut stay "
            + "off until about 20 s after Stop: open the throttle gently."), texts.toString());
        assertTrue(texts.details.contains(texts.window), texts.toString());
        assertTrue(texts.afterStop.endsWith(" Accel enrichment, closed loop, trim learning and the overrun fuel cut "
            + "come back within about 20 s after Stop."), texts.toString());
    }

    /**
     * [tag:ve_keep_armed] MAP prediction (not suspended), closed loop and the overrun fuel cut off: nothing the setting
     * turns off is on, which one short sentence says; the status line says nothing about it.
     */
    @Test
    void aTuneWithNothingTheSettingTurnsOffSaysSoInOneSentence() throws Exception, IniParsingException {
        Texts texts = texts("MAP prediction: detector on, closed loop off, overrun cut off", true, false, false, 2,
            false);
        assertEquals("\"Suspend corrections after VE edits\" is on, but nothing it turns off is on in this tune.",
            texts.window, texts.toString());
        assertTrue(texts.details.contains(texts.window), texts.toString());
        assertTrue(texts.details.contains("Closed loop: off in the tune, so its trims do not move."), texts.toString());
        // G6: nothing to keep off, nothing sent; the texts are the ones the tool showed before.
        assertEquals(0, texts.keptWrites, texts.toString());
        assertEquals("Live tuning: 0 cells changed in 0 writes.", texts.status);
        assertEquals("Closed loop: off in the tune, so its trims do not move. | \"Suspend corrections after VE edits\" "
            + "is on, but nothing it turns off is on in this tune.", texts.details);
        assertEquals("Stopped. This session: Rear: no cell changed; Front: no cell changed. Nothing was changed.",
            texts.afterStop);
        for (String text : new String[]{texts.status, texts.afterStop}) {
            assertFalse(text.contains("stay off") || text.contains("stays off"), text);
            assertFalse(text.contains("come back") || text.contains("comes back"), text);
            assertFalse(text.contains("has not reached"), text);
        }
    }

    /**
     * [tag:ve_keep_armed] Trim learning counts only with closed loop on: the ECU learns no trim without closed loop, so
     * with closed loop off and learning on the texts name no trim learning.
     */
    @Test
    void learningWithoutClosedLoopIsNotNamed() throws Exception, IniParsingException {
        Texts texts = texts("TPS adder and overrun cut, closed loop off, learning on", true, false, true, 0, true);
        assertTrue(texts.window.contains("the overrun fuel cut"), texts.toString());
        for (String text : new String[]{texts.window, texts.status, texts.details}) {
            assertFalse(text.contains("trim learning"), texts.toString());
        }
    }

    /** [tag:ve_keep_armed] Detector off: the texts are as before keep-armed. */
    @Test
    void aTuneWithTheDetectorOffSaysWhatItSaidBefore() throws Exception, IniParsingException {
        Texts texts = texts("detector off: closed loop on, learning on, overrun cut on, MS Adder", false, true, true,
            0, true);
        assertEquals(VeLiveWindow.CLOSED_LOOP_ON, texts.window, texts.toString());
        for (String text : new String[]{texts.window, texts.status, texts.details, texts.afterStop}) {
            assertFalse(text.contains("From Start until"), text);
            assertFalse(text.contains("off until about 20"), text);
            assertFalse(text.contains("come back") || text.contains("comes back"), text);
        }
    }

    /**
     * [tag:ve_keep_armed] A session that ended because the ECU restarted: the restart ended the ECU's 20 s, so no
     * sentence says the corrections come back after Stop.
     */
    @Test
    void aSessionTheEcuRestartEndedSaysNothingComesBack() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.ltftCorrecting(
            VeAutotuneTestModel.image(METRIC)), true, false, false, 0, false);
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, new double[][][]{
                VeAutotuneTestModel.trims(-0.04), VeAutotuneTestModel.trims(0.02)});
            Keeping keeping = new Keeping(rig);
            rig.pane.setEcuForUnitTest(keeping);
            rig.ecu.running = true;
            Map<String, Double> frame = right();
            frame.put(VeLtftTrims.LOAD_PENDING, 0.0);
            rig.frames(frame, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(frame, 5);
            Map<String, Double> loading = right();
            loading.put(VeLtftTrims.LOAD_PENDING, 1.0);
            rig.frames(loading, 0.3);
            assertFalse(rig.pane.liveActive(), rig.pane.liveState.getText());
            String status = rig.pane.liveState.getText();
            assertTrue(status.contains("the ECU restarted"), status);
            assertFalse(status.contains("come back") || status.contains("comes back"), status);
        });
    }

    /** A session on the owner's tune, then {@code meanwhile} for 25 s, and the status line then. */
    private static String statusAfter(java.util.function.Consumer<Keeping> before,
                                      java.util.function.Consumer<VeAutotuneLivePaneTest.Rig> meanwhile)
            throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.image(METRIC), true, false,
            false, 0, false);
        String[] status = new String[1];
        SwingUtilities.invokeAndWait(() -> {
            Keeping keeping = rig(ini, image);
            before.accept(keeping);
            VeAutotuneLivePaneTest.Rig rig = keeping.rig;
            rig.ecu.running = true;
            rig.frames(right(), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(right(), 3);
            meanwhile.accept(rig);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            status[0] = rig.pane.liveState.getText();
        });
        return status[0];
    }

    /** [tag:ve_keep_armed] No write the ECU took for more than 20 s: the status line does not say "stays off". */
    private static void saysNotReached(String status) {
        assertFalse(status.contains("off until about 20 s after Stop"), status);
        assertTrue(status.contains("has not reached the ECU"), status);
    }

    @Test
    void aLostLinkWithTheEngineRunningDoesNotSayTheCorrectionsStayOff() throws Exception, IniParsingException {
        saysNotReached(statusAfter(keeping -> {
        }, rig -> {
            rig.disconnect();
            rig.frames(right(), 25);
        }));
    }

    @Test
    void keepArmedWritesThatAllFailDoNotSayTheCorrectionsStayOff() throws Exception, IniParsingException {
        saysNotReached(statusAfter(keeping -> keeping.takes = false, rig -> rig.frames(right(), 25)));
    }

    /**
     * Engine stopped for 30 s: nothing is sent, on purpose, and the line promises nothing ([tag:ve_keep_armed_after_stop]);
     * running again, the suspend is back.
     */
    @Test
    void anEngineStoppedFor30SecondsAndRestarted() throws Exception, IniParsingException {
        String[] stopped = new String[1];
        String running = statusAfter(keeping -> {
        }, rig -> {
            for (int i = 0; i < 100; i++) {
                rig.stopped();
            }
            stopped[0] = rig.pane.liveState.getText();
            rig.frames(right(), 3);
        });
        assertFalse(stopped[0].contains("off until about 20 s after Stop"), stopped[0]);
        assertFalse(stopped[0].contains("ccel enrichment"), stopped[0]);
        assertTrue(running.contains("stays off until about 20 s after Stop"), running);
    }

    /** A session on the owner's tune (accel enrichment only) with the engine running; the rig. */
    private static Keeping ownersSession() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.image(METRIC), true, false,
            false, 0, false);
        Keeping keeping = rig(ini, image);
        VeAutotuneLivePaneTest.Rig rig = keeping.rig;
        rig.ecu.running = true;
        rig.frames(right(), 1);
        rig.pane.start.doClick();
        assertTrue(rig.pane.liveActive(), rig.notes.toString());
        return keeping;
    }

    /**
     * [tag:ve_keep_armed_after_stop] G3 (a): after Stop the line says accel enrichment comes back within about 20 s only
     * where the ECU took a rear-table write within the 20 s before Stop. Every keep-armed write refused for 30 s
     * before Stop: it came back long ago, and no such sentence shows.
     */
    @Test
    void afterStopTheComeBackSentenceNeedsEvidenceFromTheLast20Seconds() throws Exception, IniParsingException {
        SwingUtilities.invokeAndWait(() -> {
            try {
                Keeping keeping = ownersSession();
                VeAutotuneLivePaneTest.Rig rig = keeping.rig;
                rig.frames(right(), 3);
                keeping.takes = false;
                rig.frames(right(), 30);
                rig.pane.start.doClick();
                assertFalse(rig.pane.liveActive());
                String status = rig.pane.liveState.getText();
                assertFalse(status.contains("comes back"), status);
                assertFalse(status.contains("off until"), status);
            } catch (IniParsingException e) {
                throw new AssertionError(e);
            }
        });
    }

    /**
     * [tag:ve_keep_armed_after_stop] G3 (b): Restore writes the rear table, which starts the ECU's 20 s anew: 60 s after
     * Stop the line names the Restore, not Stop.
     */
    @Test
    void afterARestoreThatWritesTheRearTableTheSentenceNamesTheRestore() throws Exception, IniParsingException {
        SwingUtilities.invokeAndWait(() -> {
            try {
                Keeping keeping = ownersSession();
                VeAutotuneLivePaneTest.Rig rig = keeping.rig;
                rig.frames(lean(), 40);
                assertTrue(rig.ecu.edits >= 1, "the session wrote");
                rig.frames(right(), 3);
                rig.pane.start.doClick();
                assertFalse(rig.pane.liveActive());
                String stopped = rig.pane.liveState.getText();
                assertTrue(stopped.endsWith(" Accel enrichment comes back within about 20 s after Stop."), stopped);
                rig.frames(right(), 60);
                rig.pane.restore.doClick();
                rig.frames(right(), 1);
                assertEquals(VeLiveWriter.State.RESTORED, rig.pane.writer.state(), rig.pane.liveState.getText());
                String restored = rig.pane.liveState.getText();
                assertTrue(restored.endsWith(" Accel enrichment comes back within about 20 s after the Restore."),
                    restored);
                assertFalse(restored.contains("after Stop"), restored);
            } catch (IniParsingException e) {
                throw new AssertionError(e);
            }
        });
    }

    /**
     * [tag:ve_keep_armed_after_stop] G3 (c): while the tool cannot send, the line promises nothing about Stop. A lost
     * link 5 s ago: accel enrichment is off for now; after 25 s: it has not reached the ECU. The engine stopped 3 s ago:
     * off for now; 30 s: no sentence, as nothing is sent on purpose; running again: the normal sentence.
     */
    @Test
    void whileTheToolCannotSendTheLinePromisesNothingAboutStop() throws Exception, IniParsingException {
        String forNow = "Accel enrichment is off for now: open the throttle gently.";
        SwingUtilities.invokeAndWait(() -> {
            try {
                Keeping keeping = ownersSession();
                VeAutotuneLivePaneTest.Rig rig = keeping.rig;
                rig.frames(right(), 3);
                rig.disconnect();
                rig.frames(right(), 5);
                String lost = rig.pane.liveState.getText();
                assertTrue(lost.endsWith(" " + forNow), lost);
                assertFalse(lost.contains("after Stop"), lost);
                rig.frames(right(), 20);
                saysNotReached(rig.pane.liveState.getText());
            } catch (IniParsingException e) {
                throw new AssertionError(e);
            }
        });
        SwingUtilities.invokeAndWait(() -> {
            try {
                Keeping keeping = ownersSession();
                VeAutotuneLivePaneTest.Rig rig = keeping.rig;
                rig.frames(right(), 3);
                for (int i = 0; i < 10; i++) {
                    rig.stopped();
                }
                String justStopped = rig.pane.liveState.getText();
                assertTrue(justStopped.endsWith(" " + forNow), justStopped);
                for (int i = 0; i < 90; i++) {
                    rig.stopped();
                }
                String stopped = rig.pane.liveState.getText();
                assertFalse(stopped.contains("ccel enrichment"), stopped);
                assertFalse(stopped.contains("has not reached"), stopped);
                rig.frames(right(), 3);
                String running = rig.pane.liveState.getText();
                assertTrue(running.endsWith(" Accel enrichment stays off until about 20 s after Stop: open the throttle "
                    + "gently."), running);
            } catch (IniParsingException e) {
                throw new AssertionError(e);
            }
        });
    }

    /**
     * [tag:ve_keep_armed] G5, through the pane's own live-data handler ({@code refresh}): the ECU's RAM holds another
     * rear VE than the working tune and the one before the last write (a hand edit there restarts the ECU's 20 s by
     * itself). The handler drops the live frames, so the engine does not count as running: no keep-armed write goes
     * out, the session is paused, and after 20 s the line says live tuning has not reached the ECU. H3: without fresh
     * live data the line promises nothing about Stop, as with a lost link: "off for now" while the evidence lasts.
     */
    @Test
    void aRamThatDiffersStopsLiveDataAndKeepArmedWithIt() throws Exception, IniParsingException {
        SwingUtilities.invokeAndWait(() -> {
            try {
                Keeping keeping = ownersSession();
                VeAutotuneLivePaneTest.Rig rig = keeping.rig;
                rig.pane.wallClock = () -> Math.round(rig.time * 1000);
                rig.frames(right(), 3);
                int sent = keeping.sent.size();
                assertTrue(sent >= 1, keeping.sent.toString());
                ConfigurationImage other = rig.ecu.ram.clone();
                com.opensr5.ini.field.ArrayIniField rear = (com.opensr5.ini.field.ArrayIniField)
                    rig.pane.writer.session.tunes.get(0).ve.field;
                int offset = rear.getOffset(2, 2);
                other.getContent()[offset] = (byte) (other.getContent()[offset] + 7);
                rig.ecu.ram = other;
                String forNow = "Accel enrichment is off for now: open the throttle gently.";
                for (int i = 0; i < 250; i++) {
                    rig.time += VeAutotunePane.TEST_FRAME_SECONDS;
                    rig.pane.refresh();
                    String line = rig.pane.liveState.getText();
                    assertFalse(line.contains("after Stop"), String.format(java.util.Locale.ROOT, "%.1f s after the "
                        + "RAM changed: %s", (i + 1) * VeAutotunePane.TEST_FRAME_SECONDS, line));
                    if (i == 0) {
                        assertTrue(line.endsWith(" " + forNow), line);
                    }
                }
                assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
                assertEquals(VeLiveWriter.State.PAUSED, rig.pane.writer.state(), rig.pane.liveState.getText());
                assertFalse(rig.pane.engineRunning(), "the handler dropped the live frames");
                assertTrue(rig.pane.writer.message().startsWith("Paused: the ECU"), rig.pane.writer.message());
                assertEquals(sent, keeping.sent.size(), "no keep-armed write: " + keeping.sent);
                saysNotReached(rig.pane.liveState.getText());
            } catch (IniParsingException e) {
                throw new AssertionError(e);
            }
        });
    }

    /**
     * [tag:ve_keep_armed] A tune with closed loop on, whose ECU reports {@code isTuningNow}: where it says 0 more than 3
     * s after it took a keep-armed write, the status line says so; once it says 1, the line says what stays off.
     */
    @Test
    void anEcuThatSaysItDoesNotSuspendIsBelieved() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.image(METRIC), true, true,
            false, 0, false);
        SwingUtilities.invokeAndWait(() -> {
            Keeping keeping = rig(ini, image);
            VeAutotuneLivePaneTest.Rig rig = keeping.rig;
            rig.ecu.running = true;
            Map<String, Double> frame = right();
            frame.put("isTuningNow", 0.0);
            rig.frames(frame, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(frame, 5);
            assertFalse(keeping.sent.isEmpty(), "the ECU took a keep-armed write");
            String status = rig.pane.liveState.getText();
            assertTrue(status.endsWith(" " + VeAutotunePane.NOT_SUSPENDED), status);
            assertFalse(status.contains("off until about 20 s after Stop"), status);
            frame.put("isTuningNow", 1.0);
            rig.frames(frame, 0.3);
            status = rig.pane.liveState.getText();
            assertTrue(status.endsWith(" Accel enrichment and closed loop stay off until about 20 s after Stop: open "
                + "the throttle gently."), status);
        });
    }

    /**
     * [tag:ve_keep_armed] A long trim check on the link: after a reconnect in a session, the ECU has loaded its old
     * learned trims again on the burned VE an earlier Apply moved them into, and the check reads, clears, reads back
     * and saves them on a link where each request piece takes 2.4 s. Keep-armed gives way to it; once no write reached
     * the rear table for more than 20 s, the status line says so, and not that the corrections stay off.
     */
    @Test
    void aLongTrimCheckOnTheLinkDoesNotSayTheCorrectionsStayOff() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.ltftCorrecting(
            VeAutotuneTestModel.image(METRIC)), true, false, false, 0, false);
        double[][][] old = {VeTrimDebtTest.learned(0.04), VeTrimDebtTest.learned(-0.02)};
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image,
                VeApplySequenceTest.FakeEcu.copy(old), new com.rusefi.core.preferences.storage.Node());
            Keeping keeping = new Keeping(rig);
            rig.pane.setEcuForUnitTest(keeping);
            // An Apply moves the trims into the VE and clears them; the VE is burned.
            rig.pane.chooser = (parent, initial, planFor) -> rig.choice;
            Map<String, Double> lean = frame(METRIC, 2000, 50, 1.1, 1.1);
            VeAutotuneTestModel.collect(rig.pane, lean, VeAutotuneTestModel.FULL_FRAMES);
            rig.pane.collect.setSelected(false);
            rig.stopped();
            rig.pane.apply.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.notes.toString());
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            // Frames on which the session has nothing to write: the VE the record knows stays in the ECU.
            rig.ecu.running = true;
            Map<String, Double> done = frame(METRIC, 2000, 50, 1.1 / 1.007, 1.1 / 1.07);
            rig.frames(done, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(done, 12);
            assertEquals(0, rig.pane.writer.session.writes, rig.pane.liveState.getText());
            // The ECU loaded its old trims again; the link is slow and comes back as a new one.
            rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(old);
            rig.ecu.link = new VeApplySequenceTest.FakeEcu.Link(2.4, () -> rig.time);
            rig.ecu.connection = new Object();
            rig.link();
            rig.pane.refresh();
            double checked = 0;
            String during = null;
            while (during == null && rig.time < 60) {
                rig.frames(done, VeAutotunePane.TEST_FRAME_SECONDS);
                if (rig.pane.debtCheck != null && rig.pane.debtCheck.busy()) {
                    checked += VeAutotunePane.TEST_FRAME_SECONDS;
                    if (checked > VeKeepArmed.SUSPEND_SECONDS + 1) {
                        during = rig.pane.liveState.getText();
                    }
                }
            }
            String what = "checked for " + checked + " s, keep-armed writes at " + keeping.sent + ", the check busy "
                + "then: " + keeping.checking + "; status: " + during;
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertNotNull(during, what);
            assertFalse(keeping.checking.contains(true), what);
            saysNotReached(during);
        });
    }

    /**
     * [tag:ve_keep_armed_learns_no_trims] G4: a kept session clears no old trims, also while its suspend has lapsed. The
     * tune has closed loop and the rescue on, every keep-armed write is refused, and the ECU's closed loop adds 22 % to
     * the rear over an old learned trim of -18 % (below the clear's threshold): no trim cell is written, and Details
     * says the old trims are not cleared during the session.
     */
    @Test
    void aKeptSessionClearsNoTrimsAlsoWhileTheEcuCorrectsAgain() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.rescueSuspendIni();
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.ltftCorrecting(
            VeAutotuneTestModel.image(METRIC)), true, true, false, 0, true);
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, new double[][][]{
                VeAutotuneTestModel.trims(-0.18), VeAutotuneTestModel.trims(0)});
            Keeping keeping = new Keeping(rig);
            keeping.takes = false;
            rig.pane.setEcuForUnitTest(keeping);
            rig.ecu.running = true;
            rig.pane.wallClock = () -> Math.round(rig.time * 1000);
            Map<String, Double> starved = VeAutotuneTestModel.rescueFrame(2000, 50, 1.0, 1.0);
            starved.put("Gego", 122.0);
            starved.put("egoCorrectionForVeAnalyze", 122.0);
            starved.put("ltftCorrecting", 1.0);
            starved.put("ltftCorrection1", -18.0);
            rig.frames(starved, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(starved, 40);
            String what = keeping.sent.size() + " keep-armed writes, all refused; " + rig.ecu.trimWrites.size()
                + " trim writes; " + rig.pane.liveState.getText();
            assertTrue(rig.pane.liveActive(), what);
            assertTrue(keeping.sent.size() >= 2, what);
            assertEquals(0, rig.ecu.trimWrites.size(), what);
            assertTrue(rig.pane.detailsText().contains("old trims are not cleared during the session"),
                rig.pane.detailsText());
        });
    }

    /** H4: the trim clear's line of Details, the one under its setting's name. */
    private static String trimClearLine(String details) {
        String head = VeSettingsSection.RESCUE_TEXT + " (only adds fuel)\n  ";
        int at = details.indexOf(head);
        assertTrue(at >= 0, details);
        int from = at + head.length();
        int end = details.indexOf('\n', from);
        return details.substring(from, end < 0 ? details.length() : end);
    }

    /**
     * [tag:ve_keep_armed_learns_no_trims] Details where closed loop is off in the tune: the clear needs the ECU's closed
     * loop correcting, so it never runs, whatever the detector setting.
     */
    static final String CLEAR_OFF_NO_CLOSED_LOOP = "Off: closed loop is off in the tune. The clear needs closed loop, "
        + "so no old trim is cleared.";
    /** [tag:ve_keep_armed_learns_no_trims] Details in a tune with closed loop on that keeps the suspend armed. */
    static final String CLEAR_OFF_KEPT = "Off: \"Suspend corrections after VE edits\" is on, so the ECU's closed loop "
        + "stays off from Start to Stop. The clear needs closed loop, so no old trim is cleared.";

    /** The trim clear's part of Details at three moments of one session, and whether it lists cuts it waits for. */
    private static final class ClearLines {
        final String[] lines = new String[3];
        final boolean[] cuts = new boolean[3];

        @Override
        public String toString() {
            return "before Start: " + lines[0] + (cuts[0] ? " [cuts]" : "") + "\n  in the session: " + lines[1]
                + (cuts[1] ? " [cuts]" : "") + "\n  after Stop: " + lines[2] + (cuts[2] ? " [cuts]" : "");
        }
    }

    /**
     * The trim clear's line of Details before Start, during a session of 5 s on a right cell and 1 s after Stop, in a
     * tune with these settings, trims learned and counted, on this INI.
     * @param loadProven whether the ECU's stored trims are proven loaded; null as the rig's ECU says (loaded)
     */
    private static ClearLines trimClearLines(String name, IniFileModel ini, Node settings, boolean detector,
                                             boolean closedLoop, boolean overrunCut, int accelMode, boolean learning,
                                             @Nullable Boolean loadProven) throws Exception {
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.ltftCorrecting(
            VeAutotuneTestModel.image(METRIC)), detector, closedLoop, overrunCut, accelMode, learning);
        ClearLines result = new ClearLines();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, new double[][][]{
                VeAutotuneTestModel.trims(-0.04), VeAutotuneTestModel.trims(0.02)}, settings);
            Keeping keeping = new Keeping(rig);
            keeping.loadProven = loadProven;
            rig.pane.setEcuForUnitTest(keeping);
            rig.ecu.running = true;
            rig.pane.wallClock = () -> Math.round(rig.time * 1000);
            Map<String, Double> frame = VeAutotuneTestModel.rescueFrame(2000, 50, 1.0, 1.0);
            frame.put(VeLtftTrims.LOAD_PENDING, 0.0);
            rig.frames(frame, 1);
            clearLine(result, 0, rig.pane.detailsText());
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(frame, 5);
            clearLine(result, 1, rig.pane.detailsText());
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            rig.frames(frame, 1);
            clearLine(result, 2, rig.pane.detailsText());
        });
        System.out.println("trim clear, " + name + ":\n  " + result);
        return result;
    }

    private static void clearLine(ClearLines result, int at, String details) {
        result.lines[at] = trimClearLine(details);
        result.cuts[at] = details.contains("Cuts it waits for: ");
    }

    private static void allSay(String expected, boolean cuts, ClearLines lines, String what) {
        String[] moments = {"before Start", "in the session", "after Stop"};
        for (int i = 0; i < 3; i++) {
            assertEquals(expected, lines.lines[i], what + ", " + moments[i] + ": " + lines);
            assertEquals(cuts, lines.cuts[i], what + ", " + moments[i] + ", cuts it waits for: " + lines);
        }
    }

    /**
     * [tag:ve_keep_armed_learns_no_trims] Details gives the true reason why no old trim is cleared, on the INI with the
     * rescue's channels, before Start, in a session and after Stop, for the four tunes: where closed loop is off in the
     * tune (the owner's, MAP prediction) that it is off; where a tune with closed loop on keeps the suspend armed, that
     * the setting keeps closed loop off from Start to Stop. Neither lists the cuts the clear would wait for: nothing
     * waits there. A tune that does not keep the suspend armed reads as before, with its cuts.
     */
    @Test
    void detailsSayTheTrimClearIsOffInATuneThatKeepsTheSuspendArmed() throws Exception, IniParsingException {
        IniFileModel rescue = VeAutotuneTestModel.rescueSuspendIni();
        allSay(CLEAR_OFF_NO_CLOSED_LOOP, false, trimClearLines("owner", rescue, new Node(), true, false, false, 0,
            false, null), "owner");
        allSay(CLEAR_OFF_NO_CLOSED_LOOP, false, trimClearLines("MAP prediction", rescue, new Node(), true, false,
            false, 2, false, null), "MAP prediction");
        allSay(CLEAR_OFF_KEPT, false, trimClearLines("closed loop on", rescue, new Node(), true, true, true, 0, true,
            null), "closed loop on");
        ClearLines notKept = trimClearLines("detector off", rescue, new Node(), false, true, true, 0, true, null);
        for (int i = 0; i < 3; i++) {
            assertTrue(notKept.lines[i].startsWith("On while live tuning writes: "), notKept.toString());
        }
        // The cuts it waits for are known once frames of a session came.
        assertTrue(notKept.cuts[1] && notKept.cuts[2], notKept.toString());
        ClearLines plain = trimClearLines("owner, plain INI", VeAutotuneTestModel.suspendSettingsIni(), new Node(),
            true, false, false, 0, false, null);
        assertTrue(plain.lines[0].startsWith("Off: the INI does not report "), plain.toString());
        assertTrue(plain.lines[1].equals(plain.lines[0]) && plain.lines[2].equals(plain.lines[0]), plain.toString());
    }

    /**
     * [tag:ve_keep_armed_learns_no_trims] A tune that keeps the suspend armed and whose stored trims are not yet proven
     * loaded says the clear is off, never "Waiting: ... old trims can be cleared"; with the setting unchecked every tune
     * says "Off: the setting is off.", and no cuts.
     */
    @Test
    void detailsSayTheTrimClearIsOffAlsoBeforeTheTrimsAreProvenAndWithTheSettingOff() throws Exception,
            IniParsingException {
        IniFileModel rescue = VeAutotuneTestModel.rescueSuspendIni();
        allSay(CLEAR_OFF_NO_CLOSED_LOOP, false, trimClearLines("owner, trims not proven", rescue, new Node(), true,
            false, false, 0, false, false), "owner, trims not proven");
        allSay(CLEAR_OFF_KEPT, false, trimClearLines("closed loop on, trims not proven", rescue, new Node(), true, true,
            true, 0, true, false), "closed loop on, trims not proven");
        Node off = new Node();
        off.setProperty(VeSettingsSection.RESCUE_KEY, "false");
        Object[][] tunes = {{"owner", true, false, false, 0, false}, {"MAP prediction", true, false, false, 2, false},
            {"detector off", false, true, true, 0, true}, {"closed loop on", true, true, true, 0, true}};
        for (Object[] tune : tunes) {
            String name = tune[0] + ", setting off";
            allSay("Off: the setting is off.", false, trimClearLines(name, rescue, off, (Boolean) tune[1],
                (Boolean) tune[2], (Boolean) tune[3], (Integer) tune[4], (Boolean) tune[5], null), name);
        }
    }

    /**
     * [tag:ve_keep_armed_after_stop] After Stop, a Restore that changes only front cells leaves the sentence naming
     * Stop, also 30 s later; while a Restore that changes rear cells is still on its way the line does not name it,
     * and once the ECU holds it, it does.
     */
    @Test
    void aFrontOnlyRestoreKeepsStopAndARearRestoreIsNamedOnlyOnceItIsIn() throws Exception, IniParsingException {
        Map<String, Double> frontLean = frame(METRIC, 2000, 50, 1.0, 1.06);
        String afterStop = " Accel enrichment comes back within about 20 s after Stop.";
        SwingUtilities.invokeAndWait(() -> {
            try {
                Keeping keeping = ownersSession();
                VeAutotuneLivePaneTest.Rig rig = keeping.rig;
                ConfigurationImage start = rig.ecu.ram.clone();
                com.opensr5.ini.field.ArrayIniField rear = (com.opensr5.ini.field.ArrayIniField)
                    rig.pane.writer.session.tunes.get(0).ve.field;
                rig.frames(frontLean, 40);
                assertTrue(rig.ecu.edits >= 1, "the session wrote");
                assertArrayEquals(start.getRange(rear.getOffset(), rear.getSize()),
                    rig.ecu.ram.getRange(rear.getOffset(), rear.getSize()), "front cells only");
                rig.frames(right(), 3);
                rig.pane.start.doClick();
                assertFalse(rig.pane.liveActive());
                assertTrue(rig.pane.liveState.getText().endsWith(afterStop), rig.pane.liveState.getText());
                rig.frames(right(), 30);
                rig.pane.restore.doClick();
                rig.frames(right(), 1);
                assertEquals(VeLiveWriter.State.RESTORED, rig.pane.writer.state(), rig.pane.liveState.getText());
                String restored = rig.pane.liveState.getText();
                assertTrue(restored.endsWith(afterStop), restored);
                assertFalse(restored.contains("after the Restore"), restored);
            } catch (IniParsingException e) {
                throw new AssertionError(e);
            }
        });
        SwingUtilities.invokeAndWait(() -> {
            try {
                Keeping keeping = ownersSession();
                VeAutotuneLivePaneTest.Rig rig = keeping.rig;
                rig.frames(lean(), 40);
                rig.frames(right(), 3);
                rig.pane.start.doClick();
                rig.frames(right(), 30);
                rig.pane.restore.doClick();
                assertEquals(VeLiveWriter.State.RESTORING, rig.pane.writer.state(), rig.pane.liveState.getText());
                String restoring = rig.pane.liveState.getText();
                assertFalse(restoring.contains("after the Restore"), restoring);
                rig.frames(right(), 1);
                assertEquals(VeLiveWriter.State.RESTORED, rig.pane.writer.state(), rig.pane.liveState.getText());
                String restored = rig.pane.liveState.getText();
                assertTrue(restored.endsWith(" Accel enrichment comes back within about 20 s after the Restore."),
                    restored);
            } catch (IniParsingException e) {
                throw new AssertionError(e);
            }
        });
    }

    /**
     * [tag:ve_keep_armed] A remote-support session offers no live tuning and keeps nothing armed: Details promises no
     * kept suspend there, and says what the tune's setting does after every change.
     */
    @Test
    void aRemoteSessionPromisesNoKeptSuspend() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.image(METRIC), true, true,
            false, 0, false);
        SwingUtilities.invokeAndWait(() -> {
            Keeping keeping = rig(ini, image);
            VeAutotuneLivePaneTest.Rig rig = keeping.rig;
            rig.context.getLinkManager().setRemoteSupportOperator(1, () -> true);
            rig.ecu.running = true;
            rig.frames(right(), 1);
            String details = rig.pane.detailsText();
            assertTrue(details.contains("\n  " + VeLiveWindow.CORRECTIONS_PAUSED + "."), details);
            assertFalse(details.contains("From Start until"), details);
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive(), "no live tuning in a remote session");
            rig.frames(right(), 12);
            assertTrue(keeping.sent.isEmpty(), keeping.sent.toString());
        });
    }

    @Test
    void itNeedsARearTable() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
        List<VeAutotune> front = new ArrayList<>();
        front.add(VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(1))));
        assertNull(VeKeepArmed.of(front, null));
        List<VeAutotune> both = new ArrayList<>(front);
        both.add(0, VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0))));
        VeKeepArmed keep = VeKeepArmed.of(both, null);
        assertNotNull(keep);
        assertEquals(0, keep.table);
        assertEquals(both.get(0).ve.field.getOffset(0, 0), keep.offset);
        assertEquals(2, keep.size, "one U16 cell");
    }

    /**
     * [tag:ve_trim_other_load] The Start window of a kept session on a tune with a VE override (TPS on speed density),
     * learned trims that are not zero, closed loop and the long-term trim correction on, with and without trim
     * learning: every trims sentence is true for it and none advises Move trims, which refuses a VE override.
     */
    @Test
    void underAVeOverrideTheStartWindowAdvisesNoMoveTrims() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        for (boolean learning : new boolean[]{false, true}) {
            ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.suspendSettings(
                VeAutotuneTestModel.image(METRIC), true, true, false, 2, learning));
            image.getContent()[138] = 2;
            SwingUtilities.invokeAndWait(() -> {
                VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, new double[][][]{
                    VeAutotuneTestModel.trims(-0.10), VeAutotuneTestModel.trims(-0.10)});
                Keeping keeping = new Keeping(rig);
                rig.pane.setEcuForUnitTest(keeping);
                rig.ecu.running = true;
                rig.frames(lean(), 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                String[] parts = rig.windowText.split("\n\n");
                assertTrue(parts[1].startsWith(VeLiveWindow.TRIMS_STAY), rig.windowText);
                assertTrue(parts[1].endsWith(VeLiveWindow.TRIMS_ROAD_OTHER_LOAD), rig.windowText);
                assertFalse(rig.windowText.contains(VeAutotunePane.MOVE_TRIMS_BUTTON), rig.windowText);
                assertFalse(rig.windowText.contains("moved with the engine stopped"), rig.windowText);
                assertFalse(rig.windowText.contains("only adds fuel"), rig.windowText);
            });
        }
    }
}
