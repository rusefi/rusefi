package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Font;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_burn] The tab's own Burn: Stop always burns, once the ECU took the last write or did not, the button burns
 * live or stopped, Restore burns when no session is live, never in the middle of a trim move; the line above the
 * session lines and the cell box say what is not burned yet, and nothing more than "Burned" once it is.
 */
class VeBurnPaneTest {
    private static final boolean METRIC = true;

    /** The rig's ECU with the console's Burn: it lands when the test says so, or fails. */
    static final class BurnEcu extends VeKeepArmedPaneTest.Keeping {
        int burns;
        /** A burn is out: neither {@link #land}ed nor failed. */
        boolean running;
        /** What Tuning burns: the tune as it was when asked. */
        ConfigurationImage burning;
        Consumer<String> failed;
        /** The link is silent: the answers to keep-armed writes come once it is back. */
        boolean silent;
        final List<Runnable> late = new ArrayList<>();

        BurnEcu(VeAutotuneLivePaneTest.Rig rig) {
            super(rig);
        }

        @Override
        public void burn(Consumer<String> failed) {
            burns++;
            running = true;
            burning = ecu.working.clone();
            this.failed = why -> {
                running = false;
                failed.accept(why);
            };
        }

        @Override
        public boolean burnRunning() {
            return running;
        }

        void land() {
            running = false;
            rig.context.publishTuneBurn(burning);
        }

        @Override
        public void keepArmed(int offset, byte[] bytes, java.util.function.BooleanSupplier stillWanted,
                              Consumer<VeKeepArmed.Answer> result) {
            if (silent) {
                late.add(() -> super.keepArmed(offset, bytes, stillWanted, result));
            } else {
                super.keepArmed(offset, bytes, stillWanted, result);
            }
        }
    }

    private static BurnEcu ecu(IniFileModel ini, ConfigurationImage image, double[][][] trims) {
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, trims);
        rig.pane.wallClock = () -> Math.round(rig.time * 1000);
        BurnEcu ecu = new BurnEcu(rig);
        rig.pane.setEcuForUnitTest(ecu);
        return ecu;
    }

    private static BurnEcu ecu(IniFileModel ini) {
        return ecu(ini, VeAutotuneTestModel.image(METRIC), null);
    }

    private static Map<String, Double> lean() {
        return frame(METRIC, 2000, 50, 1.08, 1.08);
    }

    private static Map<String, Double> right() {
        return frame(METRIC, 2000, 50, 1.0, 1.0);
    }

    /** A live session that wrote to one cell of each table. */
    private static BurnEcu wrote(IniFileModel ini) {
        BurnEcu ecu = ecu(ini);
        VeAutotuneLivePaneTest.Rig rig = ecu.rig;
        rig.frames(lean(), 1);
        rig.pane.start.doClick();
        assertTrue(rig.pane.liveActive(), rig.notes.toString());
        rig.frames(lean(), 12);
        assertTrue(rig.ecu.edits >= 1);
        assertFalse(rig.pane.writer.inFlight(), "the ECU took the last write");
        return ecu;
    }

    private interface Check {
        void run(IniFileModel ini) throws Throwable;
    }

    private static void onEdt(Check check) throws Throwable {
        IniFileModel ini = VeAutotuneTestModel.ini();
        Throwable[] thrown = new Throwable[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                check.run(ini);
            } catch (Throwable e) {
                thrown[0] = e;
            }
        });
        if (thrown[0] != null) {
            throw thrown[0];
        }
    }

    private static String line(BurnEcu ecu) {
        return ecu.rig.pane.burnArea.text();
    }

    @Test
    void stopBurnsWhatIsNotBurnedWithoutAsking() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = wrote(ini);
            assertEquals("2 cells not burned yet. Stop or Burn to ECU keeps them.", line(ecu));
            assertEquals(0, ecu.burns);
            ecu.rig.pane.start.doClick();
            assertFalse(ecu.rig.pane.liveActive());
            assertEquals(1, ecu.burns, "Stop burns");
            assertNull(ecu.rig.confirmText, "nothing is asked");
            assertEquals("2 cells not burned yet. Press Burn to ECU to keep them.", line(ecu), "not done yet");
            ecu.land();
            assertEquals("Burned", line(ecu));
            ecu.rig.frames(right(), 3);
            assertEquals("Burned", line(ecu));
            assertEquals(1, ecu.burns, "once");
            assertTrue(ecu.rig.pane.burn.isEnabled());
        });
    }

    @Test
    void stopBurnsOnlyOnceTheEcuTookTheLastWrite() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = ecu(ini);
            VeAutotuneLivePaneTest.Rig rig = ecu.rig;
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.ecu.upload = false;
            for (int i = 0; i < 120 && !rig.pane.writer.inFlight(); i++) {
                rig.frames(lean(), 0.1);
            }
            assertTrue(rig.pane.writer.inFlight());
            rig.pane.start.doClick();
            rig.frames(lean(), 1);
            assertEquals(0, ecu.burns, "the last write is still on its way");
            // Another tab in front meanwhile: the Burn of Stop still goes out.
            rig.pane.showingChanged(false);
            rig.ecu.write();
            rig.frames(lean(), 0.2);
            assertEquals(1, ecu.burns);
        });
    }

    /** A last write the ECU never takes: the session's end says so, and Stop still asks for its burn, once. */
    @Test
    void stopBurnsAlsoWhenTheLastWriteNeverLands() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = ecu(ini);
            VeAutotuneLivePaneTest.Rig rig = ecu.rig;
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.ecu.upload = false;
            for (int i = 0; i < 120 && !rig.pane.writer.inFlight(); i++) {
                rig.frames(lean(), 0.1);
            }
            rig.pane.start.doClick();
            rig.frames(lean(), 20);
            assertFalse(rig.pane.writer.inFlight(), rig.pane.liveState.getText());
            assertEquals(1, ecu.burns, rig.pane.liveState.getText());
        });
    }

    @Test
    void stopWithNothingUnburnedBurnsAsWell() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = ecu(ini);
            ecu.rig.frames(right(), 1);
            ecu.rig.pane.start.doClick();
            ecu.rig.frames(right(), 2);
            assertEquals("", line(ecu));
            assertTrue(ecu.rig.pane.burn.isEnabled());
            ecu.rig.pane.start.doClick();
            ecu.rig.frames(right(), 1);
            assertEquals(1, ecu.burns);
            assertEquals("", line(ecu), "nothing was ever burned here: no word");
            ecu.land();
            assertEquals("Burned", line(ecu));
        });
    }

    /** Only the rider's own Stop burns: a session the tab ends burns nothing. */
    @Test
    void aSessionTheTabEndsBurnsNothing() throws Throwable {
        onEdt(ini -> {
            BurnEcu reset = wrote(ini);
            reset.rig.pane.reset.doClick();
            reset.rig.frames(right(), 1);
            assertFalse(reset.rig.pane.liveActive());
            assertEquals(0, reset.burns, reset.rig.pane.liveState.getText());
            assertEquals("2 cells not burned yet. Press Burn to ECU to keep them.", line(reset));
            assertTrue(reset.rig.pane.burn.isEnabled());

            BurnEcu undone = wrote(ini);
            undone.edit(image -> image.getContent()[20] ^= 1);
            undone.rig.frames(right(), 1);
            assertFalse(undone.rig.pane.liveActive());
            assertEquals(0, undone.burns, undone.rig.pane.liveState.getText());

            BurnEcu closed = wrote(ini);
            closed.rig.pane.displayabilityLost(false);
            assertFalse(closed.rig.pane.liveActive());
            assertEquals(0, closed.burns, closed.rig.pane.liveState.getText());
        });
    }

    @Test
    void theButtonBurnsWhileLiveTuningRunsOn() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = wrote(ini);
            VeAutotunePane pane = ecu.rig.pane;
            assertEquals("Burn to ECU", pane.burn.getText());
            assertTrue(pane.burn.isEnabled());
            assertTrue(isInside(pane.start.getParent(), pane.burn), "in the row of buttons");
            pane.burn.doClick();
            assertEquals(1, ecu.burns);
            assertTrue(pane.liveActive());
            ecu.land();
            assertEquals("Burned", line(ecu));
            assertTrue(pane.burn.isEnabled());
            assertTrue(pane.liveActive());
            // A later write makes the table unburned again.
            ecu.rig.frames(frame(METRIC, 3000, 70, 1.08, 1.08), 6);
            assertTrue(line(ecu).endsWith("not burned yet. Stop or Burn to ECU keeps them."), line(ecu));
            assertTrue(pane.burn.isEnabled());
            pane.start.doClick();
            assertEquals(2, ecu.burns);
            // Stopped: the button burns as well.
            ecu.failed.accept("made up");
            assertTrue(pane.burn.isEnabled());
            pane.burn.doClick();
            assertEquals(3, ecu.burns);
        });
    }

    /** Stop during a burn from the button: what was written since is burned once that burn is through. */
    @Test
    void stopDuringABurnBurnsWhatCameAfterIt() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = wrote(ini);
            ecu.rig.pane.burn.doClick();
            ecu.rig.frames(frame(METRIC, 3000, 70, 1.08, 1.08), 6);
            ecu.rig.pane.start.doClick();
            assertEquals(1, ecu.burns, "one at a time");
            ecu.land();
            ecu.rig.frames(right(), 0.2);
            assertEquals(2, ecu.burns);
            ecu.land();
            assertEquals("Burned", line(ecu));
        });
    }

    /** Sends a live write to other cells than those of {@link #wrote}, which the ECU's RAM does not show yet. */
    private static void writeOnItsWay(BurnEcu ecu) {
        VeAutotuneLivePaneTest.Rig rig = ecu.rig;
        rig.ecu.upload = false;
        for (int i = 0; i < 120 && !rig.pane.writer.inFlight(); i++) {
            rig.frames(frame(METRIC, 3000, 70, 1.08, 1.08), 0.1);
        }
        assertTrue(rig.pane.writer.inFlight());
    }

    /**
     * A live write that is on its way after the Burn: the ECU may have taken it, its flash does not hold it. The word
     * goes with the write, not with its confirmation, and stays away when the link goes before one came.
     */
    @Test
    void aWriteOnItsWayAfterTheBurnIsNotCalledBurned() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = wrote(ini);
            VeAutotunePane pane = ecu.rig.pane;
            pane.burn.doClick();
            ecu.land();
            assertEquals("Burned", line(ecu));
            writeOnItsWay(ecu);
            assertEquals("2 cells not burned yet. Stop or Burn to ECU keeps them.", line(ecu));
            assertTrue(pane.burn.isEnabled());
            ecu.rig.disconnect();
            pane.refresh();
            assertTrue(pane.writer.inFlight());
            assertEquals("2 cells not burned yet. Press Burn to ECU to keep them.", line(ecu));
        });
    }

    /** The Burn is reported after live tuning sent its next write: the word would be untrue at once. */
    @Test
    void aBurnReportedAfterTheNextWriteWentOutIsNotCalledBurned() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = wrote(ini);
            ecu.rig.pane.burn.doClick();
            writeOnItsWay(ecu);
            ecu.land();
            assertEquals("2 cells not burned yet. Stop or Burn to ECU keeps them.", line(ecu));
            ecu.rig.ecu.write();
            ecu.rig.pane.refresh();
            assertFalse(ecu.rig.pane.writer.inFlight());
            assertEquals("2 cells not burned yet. Stop or Burn to ECU keeps them.", line(ecu));
            ecu.rig.pane.burn.doClick();
            ecu.land();
            assertEquals("Burned", line(ecu));
        });
    }

    /** Whatever loses the outcome of a burn: once none runs, the tab says so and its button and Stop burn again. */
    @Test
    void aBurnWhoseOutcomeNeverCameDoesNotBlockTheNextOne() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = wrote(ini);
            VeAutotunePane pane = ecu.rig.pane;
            List<String> log = new ArrayList<>();
            pane.messageLog = log::add;
            pane.burn.doClick();
            ecu.rig.frames(right(), 1);
            assertTrue(log.isEmpty(), "it still runs: " + log);
            ecu.running = false;
            ecu.rig.frames(right(), 1);
            assertEquals(Collections.singletonList(VeAutotunePane.BURN_UNKNOWN), log);
            assertEquals("2 cells not burned yet. Stop or Burn to ECU keeps them.", line(ecu));
            assertTrue(pane.burn.isEnabled());
            pane.burn.doClick();
            assertEquals(2, ecu.burns);
            ecu.running = false;
            ecu.rig.frames(right(), 1);
            pane.start.doClick();
            assertEquals(3, ecu.burns, "Stop burns as well");
            ecu.land();
            assertEquals("Burned", line(ecu));
        });
    }

    /** Restore to the burned VE over a write on its way: no word until the ECU runs the burned VE again. */
    @Test
    void restoreOverAWriteOnItsWayIsNotCalledBurned() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = wrote(ini);
            VeAutotunePane pane = ecu.rig.pane;
            pane.start.doClick();
            ecu.land();
            ecu.rig.frames(right(), 0.2);
            pane.refresh();
            pane.start.doClick();
            assertTrue(pane.liveActive(), ecu.rig.notes.toString());
            assertEquals("Burned", line(ecu));
            writeOnItsWay(ecu);
            // The ECU takes the write; Restore comes before live tuning took it in.
            ecu.rig.ecu.write();
            pane.restore.doClick();
            pane.refresh();
            assertEquals(VeLiveWriter.State.RESTORING, pane.writer.state());
            assertEquals("2 cells not burned yet. Press Burn to ECU to keep them.", line(ecu), "the ECU runs the write");
            assertTrue(pane.burn.isEnabled());
            ecu.rig.ecu.write();
            pane.refresh();
            assertEquals("Burned", line(ecu));
        });
    }

    @Test
    void withoutTheLinkTheButtonIsOff() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = wrote(ini);
            ecu.rig.pane.start.doClick();
            ecu.failed.accept("made up");
            assertTrue(ecu.rig.pane.burn.isEnabled());
            ecu.rig.disconnect();
            ecu.rig.pane.refresh();
            assertFalse(ecu.rig.pane.burn.isEnabled());
        });
    }

    private static double learned(VeAutotunePane pane) {
        double seconds = 0;
        for (VeAutotune tune : pane.writer.session.tunes) {
            for (int row = 0; row < tune.ve.y.length; row++) {
                for (int col = 0; col < tune.ve.x.length; col++) {
                    seconds += tune.seconds(row, col);
                }
            }
        }
        return seconds;
    }

    /**
     * The link is silent for 2 s around a burn: the session goes on, nothing is learned or written meanwhile, the
     * keep-armed writes carry on once it answers again, and the cards come back to what they said.
     */
    @Test
    void liveTuningComesThroughTheSilenceOfABurn() throws Throwable {
        IniFileModel ini = VeAutotuneTestModel.suspendSettingsIni();
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(VeAutotuneTestModel.image(METRIC), true, true,
            false, 2, false);
        onEdt(unused -> {
            BurnEcu ecu = ecu(ini, image, null);
            VeAutotuneLivePaneTest.Rig rig = ecu.rig;
            rig.frames(lean(), 1);
            rig.pane.start.doClick();
            rig.frames(lean(), 20);
            assertTrue(rig.ecu.edits >= 1);
            rig.pane.showStatus();
            VeLiveWriter writer = rig.pane.writer;
            String card = rig.pane.cylinderLine(0).text;
            rig.pane.burn.doClick();
            assertEquals(1, ecu.burns);
            ecu.silent = true;
            int edits = rig.ecu.edits;
            double learned = learned(rig.pane);
            double from = rig.time;
            while (rig.time < from + 2) {
                rig.time += VeAutotunePane.TEST_FRAME_SECONDS;
                if (rig.time - from > LiveChannelFeed.STALE_MILLIS / 1000.0) {
                    rig.pane.showFrames(Collections.emptyList());
                }
                rig.pane.tickLive(rig.time);
                rig.pane.tickApply(rig.time);
                rig.pane.showStatus();
                assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            }
            assertEquals(learned, learned(rig.pane), 1e-9, "nothing learned from stale data");
            assertEquals(edits, rig.ecu.edits, "nothing written");
            ecu.silent = false;
            ecu.late.forEach(Runnable::run);
            ecu.land();
            int sent = ecu.sent.size();
            rig.frames(lean(), 15);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertSame(writer, rig.pane.writer);
            assertTrue(ecu.sent.size() >= sent + 2, "keep-armed writes carry on: " + ecu.sent);
            assertFalse(ecu.same.contains(false));
            assertTrue(learned(rig.pane) > learned, "learning goes on");
            for (int t = 0; t < 2; t++) {
                assertNull(rig.pane.engine.liveWideband[t], "no reading stays not ready");
            }
            assertEquals(card, rig.pane.cylinderLine(0).text, "the card comes back");
        });
    }

    /** [tag:ve_trim_move] A move that did not finish: nothing burns, today's sentence stays, the box asks nothing. */
    @Test
    void anUnfinishedMoveIsNotBurned() throws Throwable {
        onEdt(ini -> {
            double[][][] trims = {VeTrimDebtTest.learned(0.04), VeTrimDebtTest.learned(-0.02)};
            BurnEcu ecu = ecu(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)), trims);
            VeAutotuneLivePaneTest.Rig rig = ecu.rig;
            rig.ecu.upload = false;
            rig.stopped();
            rig.pane.moveTrims.doClick();
            rig.pane.showStatus();
            assertTrue(rig.pane.sessionText().endsWith("Not burned yet: moving the learned trims into the VE is under "
                + "way: wait until it is done, then press Burn to ECU."), rig.pane.sessionText());
            assertFalse(rig.pane.burn.isEnabled());
            assertEquals(VeLiveWindow.html("Moving the learned trims into the VE is under way: wait until it is done, "
                + "then press Burn to ECU."), rig.pane.burn.getToolTipText());
            assertEquals("", line(ecu));
            assertNoBand(rig.pane);
            rig.ecu.write();
            rig.stopped();
            rig.ecu.running = true;
            rig.frames(lean(), 0.3);
            assertEquals(VeApplySequence.Phase.FAILED, rig.pane.sequence.phase());
            rig.ecu.write();
            rig.pane.refresh();
            rig.ecu.running = false;
            rig.stopped();
            rig.pane.showStatus();
            assertTrue(rig.pane.sessionText().endsWith("Not burned yet: moving the learned trims into the VE did not "
                + "finish: finish it first (engine stopped, ignition on, press Move trims, Start live tuning or Apply to "
                + "ECU again), then press Burn to ECU."), rig.pane.sessionText());
            assertFalse(rig.pane.burn.isEnabled());
            assertEquals("", line(ecu));
            assertNoBand(rig.pane);
            assertEquals(0, ecu.burns);
        });
    }

    private static void assertNoBand(VeAutotunePane pane) {
        for (VeCellTarget.Target target : pane.cockpit.target.targets()) {
            assertEquals("", target.status);
        }
    }

    @Test
    void stopDuringAnUnfinishedMoveBurnsNothing() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = ecu(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)),
                new double[][][]{trims(0.04), trims(-0.02)});
            VeAutotuneLivePaneTest.Rig rig = ecu.rig;
            rig.stopped();
            rig.pane.moveTrims.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            rig.stopped();
            rig.pane.showStatus();
            // Moved and cleared: a burn is what keeps it.
            assertTrue(rig.pane.burn.isEnabled());
            assertTrue(line(ecu).endsWith("not burned yet. Press Burn to ECU to keep them."), line(ecu));
            assertTrue(rig.pane.burnArea.getToolTipText().contains("before switching off: the learned trims were "
                + "moved into this VE and cleared"), rig.pane.burnArea.getToolTipText());
            rig.pane.start.doClick();
            rig.frames(lean(), 6);
            assertTrue(rig.pane.liveActive());
            rig.pane.storedDebt.moving = true;
            rig.pane.start.doClick();
            for (int i = 0; i < 10; i++) {
                rig.time += 0.1;
                rig.pane.tickLive(rig.time);
            }
            assertFalse(rig.pane.liveActive());
            assertEquals(0, ecu.burns);
            String text = rig.pane.liveState.getText();
            assertTrue(text.contains("Not burned yet: " + VeAutotunePane.FINISH_FIRST), text);
        });
    }

    private static final String UNFINISHED = "Moving the learned trims into the VE did not finish: finish it first (engine "
        + "stopped, ignition on, press Move trims, Start live tuning or Apply to ECU again), then press Burn to ECU.";

    /** A console started with the record of a half-done move of the trims in its settings. */
    private static BurnEcu withRecord(IniFileModel ini, ConfigurationImage image, String signature, int[][] tables) {
        byte[] content = image.getContent();
        byte[][] before = new byte[tables.length][];
        byte[][] moved = new byte[tables.length][];
        for (int t = 0; t < tables.length; t++) {
            before[t] = java.util.Arrays.copyOfRange(content, tables[t][0], tables[t][0] + tables[t][1]);
            moved[t] = before[t].clone();
            moved[t][0]++;
        }
        double[][][] trims = {trims(0.04), trims(-0.02)};
        VeTrimDebt record = new VeTrimDebt(before, trims, moved, null);
        record.moving = true;
        Node settings = new Node();
        record.save(settings.getChild(VeTrimDebt.NODE), signature, tables);
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, trims, settings);
        rig.pane.wallClock = () -> Math.round(rig.time * 1000);
        BurnEcu ecu = new BurnEcu(rig);
        rig.pane.setEcuForUnitTest(ecu);
        rig.pane.refresh();
        rig.frames(right(), 1);
        assertTrue(rig.pane.storedDebt != null && rig.pane.storedDebt.moving, "the record is there");
        return ecu;
    }

    private static int[][] tables(IniFileModel ini) {
        int[][] tables = new int[2][];
        String[] names = {"veTable", "ve2Table"};
        for (int t = 0; t < 2; t++) {
            com.opensr5.ini.field.IniField field = ini.getAllIniFields().get(names[t]);
            tables[t] = new int[]{field.getOffset(), field.getSize()};
        }
        return tables;
    }

    /** [tag:ve_trim_move] A half-done move of another firmware, or of other tables, is not this ECU's: all burns. */
    private static void burnsInSpiteOf(IniFileModel ini, String signature, int[][] tables) {
        BurnEcu ecu = withRecord(ini, VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC)), signature,
            tables);
        VeAutotunePane pane = ecu.rig.pane;
        assertTrue(pane.burn.isEnabled());
        assertTrue(pane.burn.getToolTipText().contains("Burns the tune to the ECU"), pane.burn.getToolTipText());
        for (int press = 1; press <= 2; press++) {
            pane.burn.doClick();
            assertEquals(press, ecu.burns);
            ecu.land();
            ecu.rig.frames(right(), 0.5);
            assertTrue(pane.burn.isEnabled(), "the burn does not make the record this ECU's");
            assertEquals("Burned", line(ecu));
        }
        pane.start.doClick();
        assertTrue(pane.liveActive(), ecu.rig.notes.toString());
        ecu.rig.frames(lean(), 12);
        assertFalse(pane.burnArea.getToolTipText().contains("did not finish"), pane.burnArea.getToolTipText());
        pane.start.doClick();
        ecu.rig.frames(right(), 0.5);
        assertEquals(3, ecu.burns, "Stop's");
    }

    @Test
    void aHalfDoneMoveOfAnotherFirmwareHoldsNoBurnBack() throws Throwable {
        onEdt(ini -> burnsInSpiteOf(ini, "rusEFI made up other firmware", tables(ini)));
    }

    @Test
    void aHalfDoneMoveOfOtherTablesHoldsNoBurnBack() throws Throwable {
        onEdt(ini -> {
            int[][] tables = tables(ini);
            tables[1][0] += 2;
            burnsInSpiteOf(ini, ini.getSignature(), tables);
        });
    }

    /** This ECU's half-done move keeps the button off, also while the tune counts no trims, and the tooltip says why. */
    @Test
    void theTooltipSaysThatAHalfDoneMoveKeepsTheButtonOff() throws Throwable {
        onEdt(ini -> {
            for (boolean counted : new boolean[]{true, false}) {
                ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
                BurnEcu ecu = withRecord(ini, counted ? VeAutotuneTestModel.ltftCorrecting(image) : image,
                    ini.getSignature(), tables(ini));
                VeAutotunePane pane = ecu.rig.pane;
                assertFalse(pane.burn.isEnabled());
                pane.burn.doClick();
                assertEquals(0, ecu.burns);
                assertEquals(VeLiveWindow.html(UNFINISHED), pane.burn.getToolTipText());
                pane.storedDebt.moving = false;
                pane.tickLive(ecu.rig.time);
                assertTrue(pane.burn.isEnabled());
                assertEquals(VeLiveWindow.html(VeAutotunePane.BURN_TIP), pane.burn.getToolTipText());
            }
        });
    }

    /** A burn that fails: the ordinary line stays, nothing else on screen changes, the reason goes to the log. */
    @Test
    void aFailedBurnShowsNothingLoud() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = wrote(ini);
            List<String> log = new ArrayList<>();
            ecu.rig.pane.messageLog = log::add;
            ecu.rig.pane.start.doClick();
            String details = ecu.rig.pane.detailsText();
            java.awt.Color colour = ecu.rig.pane.burnArea.getForeground();
            ecu.failed.accept("Failed to burn tune: made up");
            assertEquals("2 cells not burned yet. Press Burn to ECU to keep them.", line(ecu));
            assertEquals(colour, ecu.rig.pane.burnArea.getForeground());
            assertEquals(details, ecu.rig.pane.detailsText());
            assertTrue(ecu.rig.notes.isEmpty(), ecu.rig.notes.toString());
            assertEquals(Collections.singletonList("VE Autotune: not burned. Failed to burn tune: made up"), log);
            ecu.rig.frames(right(), 3);
            assertEquals(1, ecu.burns, "not tried again by itself");
            assertTrue(ecu.rig.pane.burn.isEnabled());
        });
    }

    /** One line of its own above the session lines, bold and larger, with the whole old sentence behind it. */
    @Test
    void theUnburnedLineStandsAboveTheSessionLines() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = wrote(ini);
            VeAutotunePane pane = ecu.rig.pane;
            pane.setSize(1500, 900);
            layoutAll(pane);
            VeMessageArea area = pane.burnArea;
            assertTrue(SwingUtilities.convertPoint(area, 0, 0, pane).y
                < SwingUtilities.convertPoint(pane.sessionArea, 0, 0, pane).y);
            assertEquals(1, area.shownLines());
            assertTrue((area.getFont().getStyle() & Font.BOLD) != 0);
            assertTrue(area.getFont().getSize2D() > pane.sessionArea.getFont().getSize2D());
            assertEquals(pane.sessionArea.getForeground(), area.getForeground(), "normal text colour");
            String old = "Not burned yet: press Burn to ECU to keep it. Switching the ignition off before Burn puts back "
                + "the VE read at connect in 2 cells (changed since the console connected), up to 7.4 % less fuel "
                + "where fuel was added, and undoes any older unburned change.";
            assertEquals(VeLiveWindow.html(old), area.getToolTipText());
            assertTrue(pane.detailsText().contains(old), pane.detailsText());
            for (String text : new String[]{pane.sessionArea.text(), pane.messageArea.text()}) {
                assertFalse(text.toLowerCase(java.util.Locale.ROOT).contains("burn"), text);
            }
            pane.start.doClick();
            for (String text : new String[]{pane.sessionArea.text(), pane.messageArea.text()}) {
                assertFalse(text.toLowerCase(java.util.Locale.ROOT).contains("burn"), text);
            }
            String stopped = old.replace("keep it.", "keep it, or Restore starting VE.");
            assertEquals(VeLiveWindow.html(stopped), area.getToolTipText());
            assertTrue(pane.detailsText().contains(stopped), pane.detailsText());
        });
    }

    @Test
    void oneCellIsSingular() {
        assertEquals("1 cell not burned yet. Stop or Burn to ECU keeps it.", VeAutotunePane.unburnedLine(1, true));
        assertEquals("130 cells not burned yet. Stop or Burn to ECU keeps them.",
            VeAutotunePane.unburnedLine(130, true));
        assertEquals("1 cell not burned yet. Press Burn to ECU to keep it.", VeAutotunePane.unburnedLine(1, false));
        assertEquals("130 cells not burned yet. Press Burn to ECU to keep them.",
            VeAutotunePane.unburnedLine(130, false));
        assertEquals("Burn now: 1 cell not burned", VeAutotunePane.burnNow(1));
        assertEquals("Burn now: 133 cells not burned", VeAutotunePane.burnNow(133));
    }

    /** Engine stopped with unburned cells: the first box says to burn now, and the line takes the action colour. */
    @Test
    void aStoppedEngineWithUnburnedCellsAsksForTheBurn() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = wrote(ini);
            VeAutotunePane pane = ecu.rig.pane;
            pane.setSize(1900, 1000);
            layoutAll(pane);
            for (boolean both : new boolean[]{false, true}) {
                pane.tableView.cylinders[both ? 2 : 0].doClick();
                layoutAll(pane);
                ecu.rig.frames(lean(), 0.3);
                pane.showStatus();
                for (VeCellTarget.Target target : pane.cockpit.target.targets()) {
                    assertFalse(target.status.contains("Burn"), target.status);
                }
                java.awt.Color normal = pane.sessionArea.getForeground();
                assertEquals(normal, pane.burnArea.getForeground());
                ecu.rig.stopped();
                pane.showStatus();
                List<VeCellTarget.Target> targets = pane.cockpit.target.targets();
                assertEquals(both ? 2 : 1, targets.size());
                assertEquals("Engine stopped", targets.get(0).aim.stateText());
                assertEquals("Burn now: 2 cells not burned", targets.get(0).status);
                assertEquals(VeStatus.Level.ACTION, targets.get(0).statusLevel);
                if (both) {
                    assertEquals("", targets.get(1).status, "the first box only");
                }
                assertEquals(VeStatusStrip.foreground(VeStatus.Level.ACTION), pane.burnArea.getForeground());
                pane.cockpit.target.setSize(300 * targets.size(), 300);
                BufferedImage image = new BufferedImage(600, 300, BufferedImage.TYPE_INT_RGB);
                pane.cockpit.target.paint(image.getGraphics());
                assertEquals(1, pane.cockpit.target.statusesForUnitTest().size(), "the band is painted");
            }
            // Cranking below the lowest RPM is not a stopped engine.
            ecu.rig.frames(frame(METRIC, 300, 100, 1.0, 1.0), 0.3);
            pane.showStatus();
            assertNoBand(pane);
            assertEquals(pane.sessionArea.getForeground(), pane.burnArea.getForeground());
            ecu.rig.stopped();
            pane.burn.doClick();
            ecu.land();
            pane.showStatus();
            assertNoBand(pane);
            assertEquals("Burned", line(ecu));
            assertEquals(pane.sessionArea.getForeground(), pane.burnArea.getForeground());
            // Back with a later write.
            ecu.rig.frames(frame(METRIC, 3000, 70, 1.08, 1.08), 6);
            ecu.rig.stopped();
            pane.showStatus();
            assertTrue(pane.cockpit.target.targets().get(0).status.startsWith("Burn now: "));
        });
    }

    @Test
    void restoreWithoutASessionBurnsOnceItsWriteIsIn() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = wrote(ini);
            VeAutotuneLivePaneTest.Rig rig = ecu.rig;
            rig.pane.start.doClick();
            ecu.land();
            assertEquals(1, ecu.burns);
            rig.ecu.upload = false;
            rig.pane.restore.doClick();
            rig.frames(right(), 0.3);
            assertEquals(1, ecu.burns, "its write is still on its way");
            rig.ecu.write();
            rig.frames(right(), 0.3);
            assertEquals(VeLiveWriter.State.RESTORED, rig.pane.writer.state());
            assertEquals(2, ecu.burns);
            assertTrue(line(ecu).endsWith("not burned yet. Press Burn to ECU to keep them."), line(ecu));
            ecu.land();
            assertEquals("Burned", line(ecu));
        });
    }

    /** The VE from Start is the one read when connecting: Restore burns it all the same. */
    @Test
    void restoreToTheVeReadWhenConnectingBurnsAsWell() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = wrote(ini);
            ecu.rig.pane.start.doClick();
            ecu.failed.accept("made up");
            ecu.rig.pane.restore.doClick();
            ecu.rig.frames(right(), 0.5);
            assertEquals(2, ecu.burns, "Stop's and Restore's");
            assertEquals("", line(ecu));
            ecu.land();
            assertEquals("Burned", line(ecu));
        });
    }

    /** Restore burns only what the ECU took: a write of its own that never lands is not burned. */
    @Test
    void restoreBurnsNothingWhenItsWriteNeverLands() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = wrote(ini);
            VeAutotuneLivePaneTest.Rig rig = ecu.rig;
            rig.pane.start.doClick();
            ecu.land();
            rig.ecu.upload = false;
            rig.pane.restore.doClick();
            rig.frames(right(), 20);
            assertFalse(rig.pane.writer.inFlight(), rig.pane.liveState.getText());
            assertEquals(1, ecu.burns, "only Stop's");
        });
    }

    @Test
    void restoreWhileLiveBurnsNothing() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = wrote(ini);
            ecu.rig.pane.burn.doClick();
            ecu.land();
            ecu.rig.pane.restore.doClick();
            ecu.rig.frames(right(), 1);
            assertFalse(ecu.rig.pane.liveActive());
            assertEquals(1, ecu.burns, "only the button's");
            assertEquals("2 cells not burned yet. Press Burn to ECU to keep them.", line(ecu));
            assertTrue(ecu.rig.pane.burn.isEnabled());
        });
    }

    /** What the texts say about the Burn names the tab's own button, and the Start window what Stop burns. */
    @Test
    void theTextsNameTheTabsOwnButton() throws Throwable {
        onEdt(ini -> {
            BurnEcu ecu = wrote(ini);
            VeAutotunePane pane = ecu.rig.pane;
            assertTrue(ecu.rig.windowText.contains("Stop burns the tune to the ECU: every unburned change, not only the "
                + "VE."), ecu.rig.windowText);
            assertFalse(ecu.rig.windowText.contains("Nothing is burned"), ecu.rig.windowText);
            assertEquals(VeLiveWindow.html("Stops live tuning at once and burns the tune to the ECU: every unburned "
                + "change, not only the VE."), pane.start.getToolTipText());
            for (String text : new String[]{ecu.rig.windowText, VeAutotunePane.BURN_TO_KEEP,
                VeAutotunePane.BURN_BEFORE_OFF, VeAutotunePane.MOVING, VeAutotunePane.FINISH_FIRST,
                VeApplyWindow.MOVE_NEXT, pane.burnAdvice()}) {
                assertFalse(text.contains("Burn to ECU in Tuning"), text);
            }
            assertEquals("The new VE goes to the ECU now, not burned. Press Burn to ECU to keep it, before switching the "
                + "ignition off: the ECU may save the cleared trims by itself, and then the old VE would run without "
                + "them.", VeApplyWindow.MOVE_NEXT);
        });
    }

    private static boolean isInside(Container parent, Component child) {
        return SwingUtilities.isDescendingFrom(child, parent);
    }

    private static void layoutAll(Component c) {
        for (int i = 0; i < 3; i++) {
            layoutOnce(c);
        }
    }

    private static void layoutOnce(Component c) {
        c.doLayout();
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) {
                layoutOnce(child);
            }
        }
    }
}
