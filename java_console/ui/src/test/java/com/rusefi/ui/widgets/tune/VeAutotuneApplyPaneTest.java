package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.io.DataListener;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.io.serial.AbstractIoStream;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.*;

/** Apply from the tab: refusals say why, the window can be cancelled, and a confirmed Apply runs the sequence. */
class VeAutotuneApplyPaneTest {
    private static final boolean METRIC = true;
    private static final double[][][] TRIMS = {trims(0.04), trims(-0.02)};

    /** A connected ECU that holds what Tuning sends at once, as in Automatic write mode. */
    private static final class Rig {
        final UIContext context = new UIContext();
        final List<String> notes = new ArrayList<>();
        final VeApplySequenceTest.FakeEcu ecu;
        final VeAutotunePane pane;
        boolean[] choice = {true, true};

        Rig(IniFileModel ini, ConfigurationImage image) {
            ecu = new VeApplySequenceTest.FakeEcu(image, TRIMS) {
                @Override
                public boolean edit(Consumer<ConfigurationImage> edit) {
                    boolean done = super.edit(edit);
                    context.fireConfigImageChanged(working);
                    return done;
                }
            };
            AbstractIoStream noStream = new AbstractIoStream() {
                @Override
                public void setInputListener(DataListener listener) {
                }

                @Override
                public IncomingDataBuffer getDataBuffer() {
                    return createDataBuffer();
                }
            };
            context.getLinkManager().setBinaryProtocolForTests(new BinaryProtocol(context.getLinkManager(), noStream) {
                @Override
                public ConfigurationImage getControllerConfiguration() {
                    return ecu.ram;
                }

                @Override
                public IniFileModel getIniFileNullable() {
                    return ini;
                }
            });
            context.iniFileState.setIniFileModelForTest(ini);
            context.fireConfigImageChanged(ecu.working);
            pane = new VeAutotunePane(context, VeOldLimits.node());
            pane.setEcuForUnitTest(ecu);
            pane.notifier = notes::add;
            pane.chooser = (parent, initial, planFor) -> {
                assertNotNull(planFor.apply(initial));
                return choice;
            };
            pane.refresh();
        }

        /** Collects lean data at one cell, pauses, and lets the last readings arrive. */
        void collect() {
            collect(frame(METRIC, 2000, 50, 1.1, 1.1));
        }

        void collect(Map<String, Double> frame) {
            VeAutotuneTestModel.collect(pane, frame, VeAutotuneTestModel.FULL_FRAMES);
            pane.collect.setSelected(false);
            for (int i = 0; i < 10; i++) {
                pane.showFrame(frame);
            }
        }

        /** Fresh live data with the engine stopped and the ignition on. */
        void stopped() {
            Map<String, Double> stopped = frame(METRIC, 0, 100, 1.0, 1.0);
            stopped.put("TPSValue", 0.0);
            pane.showFrame(stopped);
        }
    }

    private static ConfigurationImage correcting() {
        return VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
    }

    @Test
    void applyMovesTheTrimsClearsThemAndClearsTheData() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, correcting());
            rig.collect();
            // The preview already shows the trims moved into the VE: 50 x 1.04 = 52.0, and the data's +10 % limited.
            assertEquals(52.0, rig.pane.engine.tunes.get(0).proposal(0, 0).newVe, 1e-9);
            assertTrue(rig.pane.apply.isEnabled());
            rig.stopped();
            rig.pane.apply.doClick();
            assertEquals(new ArrayList<String>(), rig.notes);
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase());
            assertEquals(1, rig.ecu.resets);
            assertTrue(rig.pane.applyState.getText().startsWith("Applied 2 cells to the ECU, with the learned trims "
                + "moved into the VE and cleared. Not burned yet"),
                rig.pane.applyState.getText());
            VeAutotune rear = VeOldLimits.tune(new VeAutotune(ini, rig.ecu.ram, ini.getVeAnalyzeMaps().get(0)));
            VeAutotune front = VeOldLimits.tune(new VeAutotune(ini, rig.ecu.ram, ini.getVeAnalyzeMaps().get(1)));
            // 2000 rpm, 50 kPa is cell [1][1]: today's fuel (with the trim) + 5 %; elsewhere the trim alone.
            assertEquals(54.6, rear.ve.values[1][1], 1e-9);
            assertEquals(61.7, front.ve.values[1][1], 1e-9);
            assertEquals(52.0, rear.ve.values[3][4], 1e-9);
            assertEquals(58.8, front.ve.values[3][4], 1e-9);
            // A new pass starts on the new tables with no data.
            assertEquals(0, rig.pane.engine.tunes.get(0).hits(1, 1));
            assertFalse(rig.pane.apply.isEnabled());
            rig.pane.tickApply(1);
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase());
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            assertEquals(1, rig.ecu.saves, "the cleared trims are saved after the Burn");
        });
    }

    private static String data(Rig rig, int row, int col) {
        return rig.pane.tableView.textForUnitTest(0, VeTableCells.View.DATA, row, col);
    }

    /**
     * Apply to ECU clears the data of the cells it writes: they read "0.0" as after a live write, and a cell that never
     * ran stays blank. Reset data makes every cell blank again.
     */
    @Test
    void aCellWrittenByApplySaysThatItsDataWasCleared() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC));
            rig.collect();
            assertNotEquals("", data(rig, 1, 1));
            assertEquals("", data(rig, 3, 4));
            rig.pane.apply.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase());
            assertEquals("0.0", data(rig, 1, 1));
            assertEquals("", data(rig, 3, 4), "it never ran");
            rig.pane.reset.doClick();
            assertEquals("", data(rig, 1, 1), "Reset data");
        });
    }

    @Test
    void movingTrimsNeedsTheEngineStopped() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, correcting());
            rig.collect();
            rig.pane.apply.doClick();
            String expected = VeApplySequence.stopEngine(false);
            assertEquals(1, rig.notes.size());
            assertEquals(expected, rig.notes.get(0));
            assertEquals(expected, rig.pane.applyState.getText());
            assertNull(rig.pane.sequence);
            assertEquals(0, rig.ecu.edits);
            // Live tuning counts the trims: neither the status line nor the checklist asks to stop the engine for them.
            VeStatus.Line line = rig.pane.cylinderLine(0);
            assertNotEquals(VeAutotunePane.STOP_ENGINE, line.text, line.detail);
            assertTrue(rig.pane.checklist().stream().noneMatch(item -> item.text.contains("moves the learned trims")),
                rig.pane.checklist().toString());
        });
    }

    @Test
    void withoutTrimCorrectionAnyRpmIsFine() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC));
            rig.collect();
            rig.pane.apply.doClick();
            assertTrue(rig.notes.isEmpty(), rig.notes.toString());
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase());
            assertEquals(0, rig.ecu.resets);
            assertEquals(0, rig.ecu.reads);
            assertEquals(52.5, VeOldLimits.tune(new VeAutotune(ini, rig.ecu.ram,
                ini.getVeAnalyzeMaps().get(0))).ve.values[1][1], 1e-9);
        });
    }

    @Test
    void theBurnOfAnApplyWithoutTrimsSaysTheNewVeIsKept() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC));
            rig.collect();
            rig.pane.apply.doClick();
            assertTrue(rig.pane.applyState.getText().contains("to the ECU. Not burned yet"),
                rig.pane.applyState.getText());
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            rig.pane.tickApply(1);
            assertEquals(VeApplySequence.BURNED, rig.pane.applyState.getText());
            assertEquals(0, rig.ecu.saves);
        });
    }

    @Test
    void anUndoAfterAnApplyWithoutTrimsSaysTheOldVeIsBack() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC));
            ConfigurationImage before = rig.ecu.working.clone();
            rig.collect();
            rig.pane.apply.doClick();
            assertTrue(rig.pane.applyState.getText().contains("to the ECU. Not burned yet"),
                rig.pane.applyState.getText());
            rig.ecu.undoTo(before);
            rig.context.fireConfigImageChanged(rig.ecu.working);
            rig.pane.refresh();
            assertEquals(VeApplySequence.UNDONE, rig.pane.applyState.getText());
        });
    }

    // [tag:ve_flagged_fuel_excess] Apply's removals and the record of fuel added on flagged readings.

    /** The rear's cell 2000 rpm / 50 kPa ([1][1]) holds 10 % fuel added on flagged readings. */
    private static void fed(Rig rig) {
        rig.pane.engine.tunes.get(0).flaggedFuelSent(1, 1, 50, 55, Double.NaN);
        assertEquals(1.1, rear(rig).flaggedFuel(1, 1), 1e-12);
    }

    private static VeAutotune rear(Rig rig) {
        return rig.pane.engine.tunes.get(0);
    }

    /** A rich cell [1][1] (5 % rich), applied in Manual write mode: the ECU gets the new VE only at Write to ECU. */
    private static Rig manualApply(IniFileModel ini) {
        Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC));
        rig.collect(frame(METRIC, 2000, 50, 0.95, 0.95));
        fed(rig);
        rig.ecu.manual = true;
        rig.pane.apply.doClick();
        assertEquals(VeApplySequence.Phase.SENDING, rig.pane.sequence.phase(), rig.pane.applyState.getText());
        return rig;
    }

    @Test
    void anApplyTakesItsRemovalsOutOfTheFlaggedFuelOnlyOnceTheEcuHoldsThem() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = manualApply(ini);
            assertEquals(1.1, rear(rig).flaggedFuel(1, 1), 1e-12, "the ECU still runs the old VE");
            rig.pane.tickApply(1);
            assertEquals(1.1, rear(rig).flaggedFuel(1, 1), 1e-12, "still waiting for Write to ECU");
            // Write to ECU in Tuning.
            rig.ecu.ram = rig.ecu.working.clone();
            rig.pane.tickApply(2);
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            double ve = VeOldLimits.tune(new VeAutotune(ini, rig.ecu.ram, ini.getVeAnalyzeMaps().get(0)))
                .ve.values[1][1];
            assertTrue(ve < 50, String.valueOf(ve));
            assertEquals(1.1 * ve / 50, rear(rig).flaggedFuel(1, 1), 1e-12);
            rig.pane.tickApply(3);
            assertEquals(1.1 * ve / 50, rear(rig).flaggedFuel(1, 1), 1e-12, "taken in once");
        });
    }

    @Test
    void anApplyUndoneInTuningBeforeTheEcuHeldItLeavesTheFlaggedFuel() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            ConfigurationImage before = VeAutotuneTestModel.image(METRIC).clone();
            Rig rig = manualApply(ini);
            rig.ecu.undoTo(before);
            rig.context.fireConfigImageChanged(rig.ecu.working);
            rig.pane.refresh();
            rig.pane.tickApply(1);
            assertEquals(VeApplySequence.Phase.FAILED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            assertEquals(1.1, rear(rig).flaggedFuel(1, 1), 1e-12, "the Apply never reached the ECU");
            rig.ecu.ram = rig.ecu.working.clone();
            rig.pane.tickApply(2);
            assertEquals(1.1, rear(rig).flaggedFuel(1, 1), 1e-12);
        });
    }

    /**
     * With the learned trim moved in, a removal is measured from the fuel the cell gets (its trim-only VE), not from the
     * VE before: a reading of 1.02 with the +4 % trim asks for 1.02 / 1.04 of the fuel, 52 (50 with the trim) to 51.0,
     * which takes 1.9 % out though it is above 50.
     */
    @Test
    void anApplyThatMovesTheTrimShrinksTheFlaggedFuelByItsRemovalFromTheTrimmedFuel() throws Exception,
            IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, correcting());
            rig.collect(frame(METRIC, 2000, 50, 1.02, 1.02));
            fed(rig);
            rig.stopped();
            rig.pane.apply.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            double ve = VeOldLimits.tune(new VeAutotune(ini, rig.ecu.ram, ini.getVeAnalyzeMaps().get(0)))
                .ve.values[1][1];
            assertEquals(51.0, ve, 1e-9);
            assertEquals(1.1 * 51.0 / 52.0, rear(rig).flaggedFuel(1, 1), 1e-12);
        });
    }

    @Test
    void cancelChangesNothing() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, correcting());
            rig.choice = null;
            rig.collect();
            rig.stopped();
            rig.pane.apply.doClick();
            assertEquals("Apply cancelled. Nothing changed.", rig.pane.applyState.getText());
            assertEquals(0, rig.ecu.edits);
            assertEquals(0, rig.ecu.resets);
        });
    }

    @Test
    void refusalsSayWhyAndWhatToDo() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, correcting());
            rig.collect();
            rig.stopped();
            rig.ecu.readWorks = false;
            rig.pane.apply.doClick();
            assertEquals("The ECU's learned trims could not be read, so Apply is not safe now. Nothing changed. Check "
                + "the connection, then apply again.", last(rig.notes));
            rig.ecu.readWorks = true;

            rig.context.setTuneReviewInProgress(true);
            rig.pane.apply.doClick();
            assertEquals("A tune review is open in Tuning. Finish it, then apply.", last(rig.notes));
            rig.context.setTuneReviewInProgress(false);

            rig.choice = new boolean[]{false, false};
            rig.pane.apply.doClick();
            assertEquals("No chosen table has a cell to change. Nothing changed.", last(rig.notes));

            ConfigurationImage unsent = rig.ecu.working.clone();
            unsent.getContent()[VeAutotuneTestModel.SPARE_OFFSET] = 7;
            rig.ecu.ram = unsent;
            rig.pane.apply.doClick();
            assertEquals("The ECU does not run the working tune yet. Wait for Tuning to send it, then apply.",
                last(rig.notes));
            assertEquals(0, rig.ecu.edits);
        });
    }

    @Test
    void offlineApplyIsRefusedWithAReason() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            context.setIniFileModelForOffline(ini);
            context.fireConfigImageChanged(VeAutotuneTestModel.image(METRIC));
            VeAutotunePane pane = new VeAutotunePane(context, VeOldLimits.node());
            List<String> notes = new ArrayList<>();
            pane.notifier = notes::add;
            pane.refresh();
            VeAutotuneTestModel.collect(pane, frame(METRIC, 2000, 50, 1.1, 1.1), VeAutotuneTestModel.FULL_FRAMES);
            pane.collect.setSelected(false);
            for (int i = 0; i < 10; i++) {
                pane.showFrame(frame(METRIC, 2000, 50, 1.1, 1.1));
            }
            assertTrue(pane.apply.isEnabled());
            pane.apply.doClick();
            assertEquals(java.util.Collections.singletonList("The ECU is not connected. Connect it, then apply."), notes);
        });
    }

    @Test
    void aSecondApplyBeforeTheBurnStillSavesTheClearedTrims() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, correcting());
            rig.collect();
            rig.stopped();
            rig.pane.apply.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase());
            rig.pane.tickApply(1);
            // A second pass on the new VE; the trims stay 0 because the ECU does not learn without closed loop.
            Map<String, Double> lean = frame(METRIC, 2000, 50, 1.1, 1.1);
            lean.remove("currentVe");
            lean.remove("ve2value");
            rig.collect(lean);
            rig.stopped();
            rig.pane.apply.doClick();
            assertEquals(new ArrayList<String>(), rig.notes);
            // The first Apply wrote the in-between VE and then the rest; the second moves no trims: one write.
            assertEquals(3, rig.ecu.edits);
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase());
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            assertEquals(1, rig.ecu.saves, "the cleared trims are saved after the Burn");
        });
    }

    @Test
    void aRemoteSessionCannotMoveTheTrims() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, correcting());
            rig.context.getLinkManager().setRemoteSupportOperator(1234, () -> true);
            rig.collect();
            rig.stopped();
            rig.pane.apply.doClick();
            assertEquals("Apply has to move and clear the ECU's learned trims, and a remote session cannot clear them. "
                + "Ask the ECU owner to apply, or turn off Apply Correction under Long term fuel trim in Tuning.", last(rig.notes));
            assertEquals(0, rig.ecu.edits);
        });
    }

    @Test
    void aVeOverrideLoadCannotTakeTheTrims() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            ConfigurationImage image = correcting();
            // Speed density with the VE over TPS: trims and VE cells are different operating points.
            image.getContent()[138] = 2;
            Rig rig = new Rig(ini, image);
            rig.collect();
            rig.stopped();
            rig.pane.apply.doClick();
            assertEquals("The VE table uses another load (VE override) than the learned trims, so a cell's trim belongs "
                + "to another operating point and cannot be moved into it. Turn off Apply Correction under Long term fuel trim in Tuning to "
                + "apply.", last(rig.notes));
            assertEquals(0, rig.ecu.edits);
        });
    }

    @Test
    void aSecondClickWhileTheTrimsAreReadIsIgnored() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, correcting());
            List<Consumer<double[][][]>> pending = new ArrayList<>();
            rig.collect();
            rig.stopped();
            rig.pane.setEcuForUnitTest(new VeApplySequenceTest.FakeEcu(rig.ecu.working, TRIMS) {
                @Override
                public void readTrims(Consumer<double[][][]> result) {
                    pending.add(result);
                }
            });
            rig.pane.apply.doClick();
            assertFalse(rig.pane.apply.isEnabled());
            rig.pane.apply.doClick();
            assertEquals(1, pending.size());
            rig.pane.setEcuForUnitTest(rig.ecu);
            pending.get(0).accept(VeApplySequenceTest.FakeEcu.copy(TRIMS));
            assertEquals(new ArrayList<String>(), rig.notes);
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase());
        });
    }

    private static String last(List<String> notes) {
        assertFalse(notes.isEmpty());
        return notes.get(notes.size() - 1);
    }

    @Test
    void anApplyStoppedByTheEngineIsFinishedByPressingApplyAgain() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, correcting());
            rig.collect();
            rig.stopped();
            rig.ecu.upload = false;
            rig.pane.apply.doClick();
            assertEquals(VeApplySequence.Phase.SENDING, rig.pane.sequence.phase(), rig.pane.sequence.message());
            // The engine starts before the in-between VE has landed.
            rig.ecu.running = true;
            rig.pane.tickApply(1);
            assertEquals(VeApplySequence.Phase.FAILED, rig.pane.sequence.phase());
            assertTrue(rig.pane.sequence.message().contains("Stop the engine, leave the ignition on and press Apply to "
                + "ECU again to finish."), rig.pane.sequence.message());
            assertEquals(0, rig.ecu.resets);
            assertTrue(rig.pane.apply.isEnabled(), "pressing Apply again is the way on");
            rig.ecu.running = false;
            rig.ecu.upload = true;
            rig.ecu.write();
            rig.stopped();
            rig.pane.apply.doClick();
            for (double time = 2; time < 6 && rig.pane.sequence.busy(); time++) {
                rig.pane.tickApply(time);
            }
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.sequence.message());
            // A move alone says it once; the not-burned line beside it asks for the Burn.
            assertEquals(VeApplySequence.MOVED_ONLY + " " + VeApplySequence.UNDO_OLD_VE, rig.pane.applyState.getText());
            assertEquals(1, rig.ecu.resets);
            assertEquals(54.6, VeOldLimits.tune(new VeAutotune(ini, rig.ecu.ram,
                ini.getVeAnalyzeMaps().get(0))).ve.values[1][1], 1e-9);
            assertEquals(52.0, VeOldLimits.tune(new VeAutotune(ini, rig.ecu.ram,
                ini.getVeAnalyzeMaps().get(0))).ve.values[3][4], 1e-9);
        });
    }

    @Test
    void theSequencesTrimReadsCountOnlyOnceTheEcuHasLoadedItsStoredTrims() {
        double[][][] zero = {trims(0), trims(0)};
        Map<String, Double> pending = new java.util.HashMap<>();
        pending.put(VeLtftTrims.LOAD_PENDING, 1.0);
        Map<String, Double> failed = new java.util.HashMap<>();
        failed.put(VeLtftTrims.LOAD_PENDING, 0.0);
        failed.put(VeLtftTrims.LOAD_ERROR, 1.0);
        failed.put(VeLtftTrims.SD_PRESENT, 1.0);
        Map<String, Double> loaded = new java.util.HashMap<>();
        loaded.put(VeLtftTrims.LOAD_PENDING, 0.0);
        loaded.put(VeLtftTrims.LOAD_ERROR, 0.0);
        Object connection = new Object();
        VeLtftTrims.Proof proof = new VeLtftTrims.Proof();
        assertEquals(VeLtftTrims.Load.PENDING, proof.load(pending, zero, connection));
        assertEquals(VeLtftTrims.Load.UNPROVEN, proof.load(failed, zero, connection));
        // The user chose to go on with that on this connection.
        proof.accept(connection);
        assertEquals(VeLtftTrims.Load.LOADED, proof.load(failed, zero, connection));
        assertEquals(VeLtftTrims.Load.UNPROVEN, proof.load(failed, zero, new Object()), "another connection");
        assertEquals(VeLtftTrims.Load.LOADED, proof.load(loaded, zero, new Object()));
    }

    /** [tag:ve_trim_load] Apply asks only while the console has not seen the engine run since the ECU started. */
    @Test
    void applyBeforeTheEngineRanAsksAndAfterItDoesNot() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            for (double card : new double[]{1, 0}) {
                java.util.Map<String, Double> boot = VeAutotuneLivePaneTest.boot();
                boot.put(VeLtftTrims.SD_PRESENT, card);
                java.util.Map<String, Double> running =
                    VeAutotuneLivePaneTest.gaveUp(frame(METRIC, 1000, 30, 1.0, 1.0));
                running.put(VeLtftTrims.SD_PRESENT, card);
                Rig rig = new Rig(ini, correcting());
                String[] asked = new String[1];
                rig.pane.confirm = (parent, text) -> {
                    asked[0] = text;
                    return false;
                };
                rig.ecu.loads = rig.pane::trimLoad;
                rig.collect();
                rig.ecu.connection = new Object();
                rig.ecu.trims = new double[][][]{trims(0), trims(0)};
                rig.pane.showFrame(boot);
                rig.pane.apply.doClick();
                assertEquals(VeLiveWindow.UNPROVEN, asked[0], "card " + card);
                assertTrue(asked[0].startsWith("The console cannot tell yet whether the ECU has loaded its stored learned "
                    + "trims: it has not seen the engine run for a few seconds since the ECU last started."), asked[0]);
                assertEquals("Nothing changed. Let the engine run for a few seconds with this tab open, stop it, leave the "
                    + "ignition on, then try again.", last(rig.notes));
                assertEquals(0, rig.ecu.edits);

                for (int i = 0; i <= 22; i++) {
                    rig.pane.showFrame(running);
                }
                rig.pane.showFrame(boot);
                asked[0] = null;
                rig.pane.apply.doClick();
                assertNull(asked[0]);
                assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.notes.toString());
            }
        });
    }
}
