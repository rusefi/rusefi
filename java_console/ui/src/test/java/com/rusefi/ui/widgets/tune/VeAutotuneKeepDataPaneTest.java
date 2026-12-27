package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.io.DataListener;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.io.serial.AbstractIoStream;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.JSpinner;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.cell;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Keeping data (item 12): edits, reconnects and settings, the cleared trims a console restart must not forget, and
 * Restore starting VE after the ECU came back with its old trims.
 */
class VeAutotuneKeepDataPaneTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int FRONT = 1;
    private static final double[][][] TRIMS = {VeTrimDebtTest.learned(0.04), VeTrimDebtTest.learned(-0.02)};

    /** A connected ECU that holds what Tuning sends at once; a reconnect is a new link and connection. */
    private static final class Rig {
        final UIContext context = new UIContext();
        final List<String> notes = new ArrayList<>();
        final VeApplySequenceTest.FakeEcu ecu;
        final VeAutotunePane pane;
        final IniFileModel ini;
        /** The INI the link reports, as after the console read the ECU's. */
        IniFileModel linkIni;
        boolean[] choice = {true, true};
        double time;
        /** How often the pane had the preferences written to disk. */
        int diskWrites;
        /**
         * Trim reads ("read") and clears of all trims ("reset"), and VE edits that add fuel somewhere ("richer") or not
         * ("edit"), with the rig's time.
         */
        final List<String> events = new ArrayList<>();

        Rig(IniFileModel ini, ConfigurationImage image, double[][][] trims, Node settings, boolean live) {
            this(ini, image, image, trims, settings, live);
        }

        /** @param ram what the ECU's RAM holds at the start, as after a key cycle */
        Rig(IniFileModel ini, ConfigurationImage working, ConfigurationImage ram, double[][][] trims, Node settings,
            boolean live) {
            this.ini = ini;
            linkIni = ini;
            ecu = new VeApplySequenceTest.FakeEcu(working, trims) {
                @Override
                public boolean edit(Consumer<ConfigurationImage> edit) {
                    ConfigurationImage before = this.working;
                    boolean done = super.edit(edit);
                    events.add((addsFuel(before, this.working) ? "richer@" : "edit@") + time);
                    context.fireConfigImageChanged(this.working);
                    return done;
                }

                @Override
                public void readTrims(Consumer<double[][][]> result) {
                    events.add("read@" + time);
                    super.readTrims(result);
                }

                @Override
                public void resetTrims(Consumer<Boolean> result) {
                    events.add("reset@" + time);
                    super.resetTrims(result);
                }
            };
            ecu.ram = ram.clone();
            link();
            context.iniFileState.setIniFileModelForTest(ini);
            context.fireConfigImageChanged(ecu.working);
            pane = new VeAutotunePane(context, VeOldLimits.into(settings), () -> diskWrites++);
            pane.setEcuForUnitTest(ecu);
            // Start, the ticks, the trim reads and the debt check run on the rig's one clock.
            pane.liveClock = () -> time;
            pane.notifier = notes::add;
            pane.chooser = (parent, initial, planFor) -> choice;
            pane.liveChooser = (parent, tables, initial, text) -> choice;
            pane.moveChooser = (parent, initial, planFor) -> initial;
            // Restore on a running engine that takes fuel out asks first: the tuner answers Restore.
            pane.restoreConfirm = (parent, text) -> true;
            pane.refresh();
        }

        /** A new link to the ECU, as after a reconnect. */
        void link() {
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
                    return linkIni;
                }
            });
            ecu.connection = new Object();
        }

        void disconnect() {
            context.getLinkManager().setBinaryProtocolForTests(null);
            ecu.connection = null;
        }

        void edit(Consumer<ConfigurationImage> edit) {
            ecu.edit(edit);
            pane.refresh();
        }

        void frames(Map<String, Double> frame, double seconds) {
            for (double t = 0; t < seconds; t += VeAutotunePane.TEST_FRAME_SECONDS) {
                pane.showFrame(frame);
                time += VeAutotunePane.TEST_FRAME_SECONDS;
                pane.tickLive(time);
                pane.tickApply(time);
            }
        }

        /** Fresh live data with the engine stopped and the ignition on. */
        void stopped() {
            Map<String, Double> stopped = frame(METRIC, 0, 100, 1.0, 1.0);
            stopped.put("TPSValue", 0.0);
            frames(stopped, 0.3);
        }

        double rear(int row, int col) {
            return VeOldLimits.tune(new VeAutotune(ini, ecu.ram, ini.getVeAnalyzeMaps().get(0))).ve.values[row][col];
        }

        double front(int row, int col) {
            return VeOldLimits.tune(new VeAutotune(ini, ecu.ram, ini.getVeAnalyzeMaps().get(1))).ve.values[row][col];
        }

        /** Some cell of a VE table has a larger VE after than before. */
        private boolean addsFuel(ConfigurationImage before, ConfigurationImage after) {
            for (int t = 0; t < 2; t++) {
                Double[][] old = VeOldLimits.tune(new VeAutotune(ini, before, ini.getVeAnalyzeMaps().get(t))).ve.values;
                Double[][] now = VeOldLimits.tune(new VeAutotune(ini, after, ini.getVeAnalyzeMaps().get(t))).ve.values;
                for (int r = 0; r < old.length; r++) {
                    for (int c = 0; c < old[r].length; c++) {
                        if (now[r][c] > old[r][c] + 1e-9) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        /** The same ECU on a new link, as after a dropped and restored connection. */
        void reconnect() {
            disconnect();
            pane.refresh();
            link();
            pane.refresh();
        }
    }

    /** Rear lean (its richer writes keep coming due), front rich (its leaner writes want trims); the ECU's VE left out. */
    private static Map<String, Double> mixed() {
        Map<String, Double> mixed = frame(METRIC, 2000, 50, 1.08, 0.90);
        mixed.remove("currentVe");
        mixed.remove("ve2value");
        return mixed;
    }

    /** Events from {@code from} on that are a trim read in the same tick as a write. */
    private static List<String> readsBesideWrites(List<String> events, int from) {
        List<String> found = new ArrayList<>();
        for (int i = from; i < events.size(); i++) {
            String event = events.get(i);
            if (!event.startsWith("read@")) {
                continue;
            }
            String at = event.substring(5);
            for (int j = from; j < events.size(); j++) {
                String other = events.get(j);
                if (!other.startsWith("read@") && other.substring(other.indexOf('@') + 1).equals(at)) {
                    found.add(event + " " + other);
                }
            }
        }
        return found;
    }

    /**
     * [tag:ve_trim_floor] Rule 1 after a reconnect: the read that compares the trims with the ones before never goes
     * out in a tick that writes, so it never queues ahead of a richer upload, and with failing reads it is asked for
     * at most every half second, not on every tick.
     */
    @Test
    void theReconnectReadNeverGoesOutAheadOfARicherWrite() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            for (boolean reads : new boolean[]{true, false}) {
                Rig rig = new Rig(ini, correcting(), new double[][][]{trims(-0.04), trims(-0.04)}, new Node(), true);
                rig.ecu.running = true;
                rig.frames(mixed(), 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                rig.frames(mixed(), 3);
                rig.pane.refresh();
                rig.ecu.readWorks = reads;
                rig.reconnect();
                int from = rig.events.size();
                rig.frames(mixed(), 6);
                List<String> after = rig.events.subList(from, rig.events.size());
                String where = "reads work " + reads + ": " + after;
                assertTrue(rig.pane.liveActive(), where);
                assertTrue(after.stream().anyMatch(e -> e.startsWith("richer@")), where);
                assertTrue(after.stream().anyMatch(e -> e.startsWith("read@")), where);
                assertTrue(readsBesideWrites(rig.events, from).isEmpty(), where);
                // Reads put off for adding fuel are not blamed on the ECU or the link.
                assertTrue(!reads || !rig.pane.liveState.getText().contains("did not answer"),
                    rig.pane.liveState.getText());
                double last = Double.NEGATIVE_INFINITY;
                for (String event : after) {
                    if (event.startsWith("read@")) {
                        double at = Double.parseDouble(event.substring(5));
                        assertTrue(at - last >= VeAutotunePane.LIVE_TRIM_WANTED_SECONDS - 1e-6, where);
                        last = at;
                    }
                }
            }
        });
    }

    /**
     * [tag:ve_trim_floor] Rule 3: a trim read of the connection before a reconnect counts no more, however fresh;
     * leaner writes wait for a read on the new link (here it stays on its way), and fuel is still added.
     */
    @Test
    void aReconnectCountsNoTrimReadOfTheLinkBefore() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, correcting(), new double[][][]{trims(-0.04), trims(-0.04)}, new Node(), true);
            rig.ecu.running = true;
            rig.frames(mixed(), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            // Up to a tick that read the trims: that read is fresh.
            for (int i = 0; i < 1000 && !rig.events.get(rig.events.size() - 1).equals("read@" + rig.time); i++) {
                rig.frames(mixed(), VeAutotunePane.TEST_FRAME_SECONDS);
            }
            assertEquals("read@" + rig.time, rig.events.get(rig.events.size() - 1));
            assertTrue(rig.pane.writer.session.trimsFresh(1), "fresh before the reconnect");
            // On the new link the reads stay on their way (a slow link): no answer comes.
            rig.ecu.holdReads = true;
            rig.reconnect();
            for (int t = 0; t < 2; t++) {
                assertFalse(rig.pane.writer.session.trimsFresh(t), "table " + t);
            }
            double front = rig.front(1, 1);
            double rear = rig.rear(1, 1);
            rig.frames(mixed(), 4);
            assertTrue(rig.front(1, 1) >= front - 1e-9, "no fuel taken out: " + front + " -> " + rig.front(1, 1));
            assertTrue(rig.rear(1, 1) > rear, "fuel still added: " + rear + " -> " + rig.rear(1, 1));
        });
    }

    /**
     * Rule 1 in a session over moved trims (Start finished an owed move): while the trims after a reconnect are not
     * read yet, fuel is still added; only leaner writes wait.
     */
    @Test
    void aSessionOverMovedTrimsKeepsAddingFuelWhileTheReconnectCheckWaits() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            ConfigurationImage image = correcting();
            Rig rig = new Rig(ini, image, new double[][][]{trims(0.04), trims(-0.02)}, new Node(), true);
            rig.stopped();
            rig.pane.moveTrims.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            // Undo in Tuning back to the VE from before the move: Start finishes the move it then owes.
            rig.ecu.undoTo(image);
            rig.context.fireConfigImageChanged(rig.ecu.working);
            rig.pane.refresh();
            rig.stopped();
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            assertEquals(VeApplySequence.MOVED_FOR_LIVE, rig.pane.applyState.getText());
            rig.ecu.running = true;
            rig.frames(mixed(), 3);
            settle(rig, mixed());
            rig.ecu.readWorks = false;
            rig.reconnect();
            int from = rig.events.size();
            double front = rig.front(1, 1);
            rig.frames(mixed(), 6);
            List<String> after = rig.events.subList(from, rig.events.size());
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertTrue(after.stream().anyMatch(e -> e.startsWith("richer@")), "fuel added: " + after + " "
                + rig.pane.liveState.getText());
            assertTrue(rig.front(1, 1) >= front - 1e-9, "no fuel taken out: " + front + " -> " + rig.front(1, 1));
        });
    }

    /** Rear VE cell [row][col] as stored, U16 x 0.1 from byte 18. */
    private static void setRear(ConfigurationImage image, int row, int col, double ve) {
        ByteBuffer.wrap(image.getContent()).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(18 + (row * VeAutotuneTestModel.RPM_BINS.length + col) * 2, (short) Math.round(ve * 10));
    }

    @Test
    void aVeCellEditedByHandClearsItAndItsNeighboursOnly() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), false);
            VeAutotuneTestModel.collect(rig.pane, frame(METRIC, 2000, 50, 1.1, 1.1), VeAutotuneTestModel.FULL_FRAMES);
            VeAutotuneTestModel.collect(rig.pane, frame(METRIC, 4000, 90, 1.1, 1.1), VeAutotuneTestModel.FULL_FRAMES);
            assertEquals("52.5 (2.5 s)", cell(rig.pane, REAR, 1, 1));
            // At high load a cell may get up to 15 % richer per update.
            assertEquals("55.0 (2.5 s)", cell(rig.pane, REAR, 3, 3));
            // Tuning's upload lags: the edit is in the working tune, not yet in the ECU's RAM.
            rig.ecu.upload = false;
            rig.edit(image -> setRear(image, 3, 4, 51));
            assertEquals("52.5 (2.5 s)", cell(rig.pane, REAR, 1, 1), "a cell far from the edit keeps its data");
            assertEquals("50.0 (0.0 s)", cell(rig.pane, REAR, 3, 3), "a neighbour of the edited cell lost its data");
            assertEquals("51.0 (0.0 s)", cell(rig.pane, REAR, 3, 4), "changed: its seconds count from the edit");
            assertEquals("66.0 (2.5 s)", cell(rig.pane, FRONT, 3, 3), "the other table was not edited");
            assertEquals("VE cells were edited in Tuning: 4 cells around them lost their data; the rest is kept.",
                VeWordingTest.unstamped(rig.pane.dataState.getText()));
            // Points that ran before the ECU had the edit are not learned around it.
            Map<String, Double> wot = frame(METRIC, 4000, 90, 1.1, 1.1);
            for (int i = 0; i < 40; i++) {
                rig.pane.showFrame(wot);
            }
            assertEquals("50.0 (0.0 s)", cell(rig.pane, REAR, 3, 3));
            assertTrue(rig.pane.collect.isSelected(), "collecting goes on");
            rig.ecu.ram = rig.ecu.working.clone();
            rig.pane.refresh();
            for (int i = 0; i < 40; i++) {
                rig.pane.showFrame(wot);
            }
            assertTrue(cell(rig.pane, REAR, 3, 3).startsWith("55.0 ("), cell(rig.pane, REAR, 3, 3));
        });
    }

    /**
     * [tag:ve_flagged_fuel_excess] Fuel added on flagged readings stays in the table when the collected data is
     * dropped, so the record of it stays too while the table reads the same; another load breakpoint moves every cell.
     */
    @Test
    void droppedDataKeepsTheRecordOfFuelAddedOnFlaggedReadings() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), false);
            rig.pane.tunesForUnitTest().get(REAR).flaggedFuelSent(1, 1, 50, 51, Double.NaN);
            rig.pane.reset.doClick();
            assertEquals("Collected data reset.", VeWordingTest.unstamped(rig.pane.dataState.getText()));
            assertEquals(1.02, rig.pane.tunesForUnitTest().get(REAR).flaggedFuel(1, 1), 1e-12, "Reset data");
            // The target table's own value keeps the data while the ECU reports its target; its load clears it.
            rig.edit(image -> image.getContent()[116]++);
            assertEquals(VeAutotunePane.TARGET_KEPT, VeWordingTest.unstamped(rig.pane.dataState.getText()));
            rig.edit(VeAutotuneLivePaneTest::otherTargetLoad);
            assertTrue(VeWordingTest.unstamped(rig.pane.dataState.getText()).startsWith("Collected data cleared: "),
                VeWordingTest.unstamped(rig.pane.dataState.getText()));
            assertEquals(1.02, rig.pane.tunesForUnitTest().get(REAR).flaggedFuel(1, 1), 1e-12, "target load");
            rig.edit(image -> image.getContent()[10] = 25);
            assertEquals(1, rig.pane.tunesForUnitTest().get(REAR).flaggedFuel(1, 1), "load breakpoint");
        });
    }

    /**
     * [tag:ve_flagged_fuel_excess] A tune that is briefly not there (no working tune and no link) and then back with the
     * same INI keeps the record of fuel added on flagged readings: the tables read again in between are none.
     */
    @Test
    void aTuneThatIsBrieflyGoneKeepsTheRecordOfFuelAddedOnFlaggedReadings() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), false);
            rearTune(rig).flaggedFuelSent(1, 1, 50, 51, Double.NaN);
            rig.disconnect();
            rig.context.fireConfigImageChanged(null);
            rig.pane.refresh();
            assertTrue(rig.pane.tunesForUnitTest().isEmpty(), "no tables without a tune");
            rig.context.fireConfigImageChanged(rig.ecu.working);
            rig.link();
            rig.pane.refresh();
            assertFalse(rig.pane.tunesForUnitTest().isEmpty());
            assertEquals(1.02, rearTune(rig).flaggedFuel(1, 1), 1e-12);
        });
    }

    /**
     * [tag:ve_flagged_fuel_excess] After a moment without any tune, another tune with the same INI (another ECU) starts
     * the record of fuel added on flagged readings afresh: no factor, no cell held for it, no line in Details. The same
     * tune coming back keeps it.
     */
    @Test
    void anotherTuneAfterAMomentWithoutAnyTuneStartsTheRecordOfFuelAddedOnFlaggedReadingsAfresh() throws Exception,
            IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), false);
            rearTune(rig).flaggedFuelSent(1, 1, 50, 51, Double.NaN);
            rig.disconnect();
            rig.context.fireConfigImageChanged(null);
            rig.pane.refresh();
            assertTrue(rig.pane.tunesForUnitTest().isEmpty(), "no tables without a tune");
            ConfigurationImage another = rig.ecu.working.clone();
            setRear(another, 3, 4, 58);
            rig.ecu.working = another;
            rig.ecu.ram = another.clone();
            rig.context.fireConfigImageChanged(another);
            rig.link();
            rig.pane.refresh();
            assertFalse(rig.pane.tunesForUnitTest().isEmpty());
            assertEquals(58, rig.rear(3, 4), 1e-9, "the other tune is shown");
            assertEquals(1, rearTune(rig).flaggedFuel(1, 1), "another tune");
            for (int row = 0; row < 3; row++) {
                for (int col = 0; col < 3; col++) {
                    assertEquals(0, rearTune(rig).flaggedExcess(row, col), "nothing held for it at " + row + "/" + col);
                }
            }
            assertNull(VeAutotunePane.flaggedFuelDetails(rearTune(rig)), "no line in Details");
            // The first tune coming back after another gap takes nothing from the other tune.
            rig.disconnect();
            rig.context.fireConfigImageChanged(null);
            rig.pane.refresh();
            assertTrue(rig.pane.tunesForUnitTest().isEmpty());
            ConfigurationImage first = VeAutotuneTestModel.image(METRIC);
            rig.ecu.working = first;
            rig.ecu.ram = first.clone();
            rig.context.fireConfigImageChanged(first);
            rig.link();
            rig.pane.refresh();
            assertEquals(1, rearTune(rig).flaggedFuel(1, 1), "the record went with the other tune");
        });
    }

    /** The rear table's tune object as the pane has it now. */
    private static VeAutotune rearTune(Rig rig) {
        return rig.pane.tunesForUnitTest().get(REAR);
    }

    /**
     * [tag:ve_flagged_fuel_excess] Apply with the engine stopped keeps the record of fuel added on flagged readings,
     * also in a cell whose VE it changes, and records the fuel its own additions from flagged readings add.
     */
    @Test
    void applyKeepsTheRecordOfFuelAddedOnFlaggedReadingsAndAddsItsOwn() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), false);
            rearTune(rig).flaggedFuelSent(1, 1, 50, 51, Double.NaN);
            Map<String, Double> lean = frame(METRIC, 2000, 50, 1.1, 1.1);
            VeAutotuneTestModel.collect(rig.pane, lean, VeAutotuneTestModel.FULL_FRAMES);
            // Lean readings at high load that the reversion gate flagged: only they ask for fuel in 3/4.
            VeAutotune tune = rearTune(rig);
            Map<String, Double> high = frame(METRIC, 5000, 90, 1.08, 1.08);
            for (int i = 0; i < 40; i++) {
                tune.learn(high, high.get("veAnalyzeAfrLambda1"), high.get("lambdaValue"), null, null, true, true,
                    VeAutotune.NOMINAL_FRAME_SECONDS);
            }
            VeCellProposal fed = tune.proposal(3, 4);
            assertNotNull(tune.leanAddition(3, 4, 0, false, true, tune.limits()), fed.status + " " + fed.newVe);
            assertTrue(fed.newVe > fed.oldVe);
            double before = rig.rear(1, 1);
            rig.pane.collect.setSelected(false);
            rig.stopped();
            rig.pane.apply.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.notes.toString());
            assertNotEquals(before, rig.rear(1, 1), 1e-9, "Apply changed the VE of 1/1");
            assertEquals(fed.newVe, rig.rear(3, 4), 1e-9);
            assertNotSame(tune, rearTune(rig), "the tables were read again");
            assertEquals(1.02, rearTune(rig).flaggedFuel(1, 1), 1e-12, "kept");
            assertEquals(fed.newVe / fed.oldVe, rearTune(rig).flaggedFuel(3, 4), 1e-12, "Apply's own");
        });
    }

    /** [tag:ve_flagged_fuel_excess] Moving the trims into the VE keeps the record of fuel added on flagged readings. */
    @Test
    void theTrimMoveKeepsTheRecordOfFuelAddedOnFlaggedReadings() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(iniOrFail(), correcting(), VeApplySequenceTest.FakeEcu.copy(TRIMS), new Node(), false);
            VeAutotune tune = rearTune(rig);
            tune.flaggedFuelSent(1, 1, 50, 51, Double.NaN);
            double before = rig.rear(1, 1);
            rig.stopped();
            rig.pane.moveTrims.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            assertNotEquals(before, rig.rear(1, 1), 1e-9, "the trim moved into the VE of 1/1");
            assertNotSame(tune, rearTune(rig), "the tables were read again");
            assertEquals(1.02, rearTune(rig).flaggedFuel(1, 1), 1e-12);
        });
    }

    /**
     * [tag:ve_flagged_fuel_excess] The record of fuel added on flagged readings starts afresh with other firmware and
     * with an ECU that has another tune.
     */
    @Test
    void anotherFirmwareOrAnotherEcuStartsTheRecordOfFuelAddedOnFlaggedReadingsAfresh() throws Exception,
            IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        IniFileModel other = VeAutotuneTestModel.ini("rusEFI master.2026.12.20.hd81.other", true);
        IniFileModel reread = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), false);
            rearTune(rig).flaggedFuelSent(1, 1, 50, 51, Double.NaN);
            rig.linkIni = reread;
            rig.pane.refresh();
            assertEquals(1.02, rearTune(rig).flaggedFuel(1, 1), 1e-12, "the same INI read again");
            rig.linkIni = other;
            rig.pane.refresh();
            assertEquals(1, rearTune(rig).flaggedFuel(1, 1), "other firmware");

            Rig next = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), false);
            VeAutotuneTestModel.collect(next.pane, frame(METRIC, 2000, 50, 1.1, 1.1), VeAutotuneTestModel.FULL_FRAMES);
            rearTune(next).flaggedFuelSent(1, 1, 50, 51, Double.NaN);
            next.disconnect();
            next.pane.refresh();
            ConfigurationImage another = next.ecu.working.clone();
            setRear(another, 3, 4, 58);
            next.ecu.working = another;
            next.ecu.ram = another.clone();
            next.context.fireConfigImageChanged(another);
            next.link();
            next.pane.refresh();
            assertEquals("Collected data cleared: connected to an ECU with another tune.",
                VeWordingTest.unstamped(next.pane.dataState.getText()));
            assertEquals(1, rearTune(next).flaggedFuel(1, 1), "another ECU");
        });
    }

    /**
     * [tag:ve_flagged_fuel_excess] A setting edited while no link is up reads the tables again without a link; another
     * ECU with the same INI that connects then is still another tune, not a hand edit: the record of fuel added on
     * flagged readings starts afresh.
     */
    @Test
    void anotherEcuAfterAnOfflineEditThatReadTheTablesAgainStartsTheRecordAfresh() throws Exception,
            IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = offlineEditAfterFlaggedFuel(ini);
            ConfigurationImage another = rig.ecu.working.clone();
            setRear(another, 3, 4, 58);
            rig.ecu.working = another;
            rig.ecu.ram = another.clone();
            rig.context.fireConfigImageChanged(another);
            rig.link();
            rig.pane.refresh();
            assertEquals(1, rearTune(rig).flaggedFuel(1, 1), "another ECU");
            assertEquals("58.0", cell(rig.pane, REAR, 3, 4), "the tables show the new ECU's tune");
            assertEquals("50.0", cell(rig.pane, REAR, 1, 1), "no collected data");
            // No hand edit; the edit had cleared the data, so the plain restart has none to report.
            assertEquals("", VeWordingTest.unstamped(rig.pane.dataState.getText()));
            assertNull(VeAutotunePane.flaggedFuelDetails(rearTune(rig)), "no line in Details");
        });
    }

    /**
     * [tag:ve_flagged_fuel_excess] The counterpart: the same ECU with the working tune connects after the offline edit
     * and keeps the record of fuel added on flagged readings.
     */
    @Test
    void theSameEcuAfterAnOfflineEditThatReadTheTablesAgainKeepsTheRecord() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = offlineEditAfterFlaggedFuel(ini);
            String cleared = VeWordingTest.unstamped(rig.pane.dataState.getText());
            rig.link();
            rig.pane.refresh();
            assertEquals("50.0", cell(rig.pane, REAR, 3, 4));
            assertEquals(cleared, VeWordingTest.unstamped(rig.pane.dataState.getText()), "nothing more is said");
            assertEquals(1.02, rearTune(rig).flaggedFuel(1, 1), 1e-12, "the same ECU");
            assertNotNull(VeAutotunePane.flaggedFuelDetails(rearTune(rig)));
        });
    }

    /**
     * Rear 1/1 got fuel on flagged readings (50 to 51) and data was collected; then the link went down and the CAN
     * wideband setting, which clears the data, was edited: the tables were read again without a link.
     */
    private static Rig offlineEditAfterFlaggedFuel(IniFileModel ini) {
        Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), false);
        VeAutotuneTestModel.collect(rig.pane, frame(METRIC, 2000, 50, 1.1, 1.1), VeAutotuneTestModel.FULL_FRAMES);
        assertEquals("52.5 (2.5 s)", cell(rig.pane, REAR, 1, 1));
        rearTune(rig).flaggedFuelSent(1, 1, 50, 51, Double.NaN);
        rig.disconnect();
        rig.pane.refresh();
        VeAutotune before = rearTune(rig);
        rig.edit(image -> image.getContent()[136] ^= 8);
        assertNotSame(before, rearTune(rig), "the tables were read again");
        assertTrue(VeWordingTest.unstamped(rig.pane.dataState.getText()).startsWith("Collected data cleared: "), VeWordingTest.unstamped(rig.pane.dataState.getText()));
        assertEquals("50.0", cell(rig.pane, REAR, 1, 1), "the edit cleared the data");
        assertEquals(1.02, rearTune(rig).flaggedFuel(1, 1), 1e-12, "the same tune keeps the record");
        return rig;
    }

    /**
     * [tag:ve_flagged_fuel_excess] Restore starting VE sets the record of fuel added on flagged readings back to the one
     * of Start, also after the tables were read again.
     */
    @Test
    void restoreSetsTheRecordOfFuelAddedOnFlaggedReadingsBackToStart() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), true);
            rearTune(rig).flaggedFuelSent(1, 1, 50, 51, Double.NaN);
            Map<String, Double> lean = frame(METRIC, 2000, 50, 1.08, 1.08);
            lean.remove("currentVe");
            lean.remove("ve2value");
            rig.frames(lean, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(lean, 6);
            assertTrue(rig.rear(1, 1) > 50, "live wrote");
            // As a live write of fuel from flagged readings would have recorded it.
            rearTune(rig).flaggedFuelSent(3, 4, 50, 52, Double.NaN);
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            VeAutotune tune = rearTune(rig);
            rig.pane.reset.doClick();
            assertNotSame(tune, rearTune(rig), "the tables were read again");
            assertEquals(1.04, rearTune(rig).flaggedFuel(3, 4), 1e-12, "Reset data keeps it");
            rig.pane.restore.doClick();
            rig.frames(lean, 0.5);
            assertEquals(50, rig.rear(1, 1), 1e-9, rig.pane.liveState.getText());
            assertEquals(1.02, rearTune(rig).flaggedFuel(1, 1), 1e-12, "as at Start");
            assertEquals(1, rearTune(rig).flaggedFuel(3, 4), "as at Start");
        });
    }

    @Test
    void aSettingThatCanChangeWhatTheVeNeedsClearsEverythingAndSaysWhich() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), false);
            VeAutotuneTestModel.collect(rig.pane, frame(METRIC, 2000, 50, 1.1, 1.1), VeAutotuneTestModel.FULL_FRAMES);
            // A byte no setting uses keeps the data.
            rig.edit(image -> image.getContent()[VeAutotuneTestModel.SPARE_OFFSET] = 3);
            assertEquals("52.5 (2.5 s)", cell(rig.pane, REAR, 1, 1));
            // Another load breakpoint changes every cell's meaning.
            rig.edit(image -> image.getContent()[10] = 25);
            assertEquals("50.0", cell(rig.pane, REAR, 1, 1));
            // No raw setting name on the screen (this INI's dialogs do not name it); Details has it.
            assertEquals("Collected data cleared: a setting changed in the tune, and that can change what the VE needs.",
                VeWordingTest.unstamped(rig.pane.dataState.getText()));
            assertTrue(rig.pane.detailsText().contains("Setting whose change cleared the data last\n  veLoadBins"),
                rig.pane.detailsText());
            assertFalse(rig.pane.collect.isSelected(), "the operator starts again knowingly");
        });
    }

    /**
     * The data-state line says what happened to the data last; a Start begins from what is collected then, so an old
     * line goes, and never reads as if it had just happened.
     */
    @Test
    void theDataClearedLineGoesAtStart() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), true);
            rig.frames(frame(METRIC, 2000, 50, 1.0, 1.0), 1);
            rig.edit(image -> image.getContent()[10] = 25);
            assertTrue(VeWordingTest.unstamped(rig.pane.dataState.getText()).startsWith("Collected data cleared: "),
                VeWordingTest.unstamped(rig.pane.dataState.getText()));
            rig.frames(frame(METRIC, 2000, 50, 1.0, 1.0), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            assertEquals("", VeWordingTest.unstamped(rig.pane.dataState.getText()));
        });
    }

    @Test
    void aChangeOfTheDisplayUnitsIsNamedWithoutItsRawName() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), false);
            VeAutotuneTestModel.collect(rig.pane, frame(METRIC, 2000, 50, 1.1, 1.1), VeAutotuneTestModel.FULL_FRAMES);
            // kPa to psi in the working tune while a preview runs.
            rig.edit(image -> image.getContent()[136] &= ~2);
            // [tag:ve_result_line] With the clock time: "Collected data cleared at 08:47: ...".
            assertTrue(rig.pane.dataState.getText().matches("Collected data cleared at \\d\\d:\\d\\d: .*"),
                rig.pane.dataState.getText());
            String text = VeWordingTest.unstamped(rig.pane.dataState.getText());
            assertTrue(text.startsWith("Collected data cleared: the display units changed ("), text);
            // A display setting changes no fuel.
            assertTrue(text.endsWith("), so the data is collected again in the new units."), text);
            assertFalse(text.contains("useMetricOnInterface"), text);
            assertTrue(rig.pane.detailsText().contains("useMetricOnInterface"), "Details names it for experts");
        });
    }

    @Test
    void reconnectingToTheSameEcuKeepsTheDataAndCollectingGoesOn() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), false);
            Map<String, Double> lean = frame(METRIC, 2000, 50, 1.1, 1.1);
            VeAutotuneTestModel.collect(rig.pane, lean, VeAutotuneTestModel.FULL_FRAMES);
            rig.disconnect();
            rig.pane.refresh();
            assertEquals(VeAutotunePane.NOT_CONNECTED, rig.pane.status.getText());
            assertTrue(rig.pane.collect.isSelected());
            assertEquals("52.5 (2.5 s)", cell(rig.pane, REAR, 1, 1));
            rig.link();
            rig.pane.refresh();
            assertEquals("Connected again to the ECU with the same tune: the collected data is kept, and collecting "
                + "goes on.", VeWordingTest.unstamped(rig.pane.dataState.getText()));
            for (int i = 0; i < 40; i++) {
                rig.pane.showFrame(lean);
            }
            assertEquals("Collecting", rig.pane.status.getText());
            String more = cell(rig.pane, REAR, 1, 1);
            assertTrue(more.startsWith("52.5 (") && !more.equals("52.5 (2.5 s)"), more);
        });
    }

    @Test
    void anotherFirmwareClearsTheData() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        IniFileModel other = VeAutotuneTestModel.ini("rusEFI master.2026.12.20.hd81.other", true);
        IniFileModel reread = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), false);
            VeAutotuneTestModel.collect(rig.pane, frame(METRIC, 2000, 50, 1.1, 1.1), VeAutotuneTestModel.FULL_FRAMES);
            // The same INI read again keeps it.
            rig.linkIni = reread;
            rig.pane.refresh();
            assertEquals("52.5 (2.5 s)", cell(rig.pane, REAR, 1, 1));
            rig.linkIni = other;
            rig.pane.refresh();
            assertEquals("50.0", cell(rig.pane, REAR, 1, 1));
            assertEquals("Collected data cleared: the ECU runs other firmware (INI signature changed).",
                VeWordingTest.unstamped(rig.pane.dataState.getText()));
        });
    }

    @Test
    void reconnectingToAnEcuWithAnotherTuneClearsTheData() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), false);
            VeAutotuneTestModel.collect(rig.pane, frame(METRIC, 2000, 50, 1.1, 1.1), VeAutotuneTestModel.FULL_FRAMES);
            assertEquals("52.5 (2.5 s)", cell(rig.pane, REAR, 1, 1));
            rig.disconnect();
            rig.pane.refresh();
            // Another ECU whose VE differs in one cell; Tuning takes its tune on connect.
            ConfigurationImage other = rig.ecu.working.clone();
            setRear(other, 3, 4, 58);
            rig.ecu.working = other;
            rig.ecu.ram = other.clone();
            rig.context.fireConfigImageChanged(other);
            rig.link();
            rig.pane.refresh();
            assertEquals("50.0", cell(rig.pane, REAR, 1, 1), "data of another tune is not kept");
            assertEquals("Collected data cleared: connected to an ECU with another tune.",
                VeWordingTest.unstamped(rig.pane.dataState.getText()));
            assertFalse(rig.pane.collect.isSelected(), "collecting does not go on by itself");
        });
    }

    /**
     * [tag:ve_autotune_new_link] The link is published before it has read the ECU's tune, and Tuning adopts that tune
     * later: the pane's timer runs in between and must decide from the new link's own image, never from the working
     * tune it had.
     */
    @Test
    void anotherTuneIsSeenFromTheNewLinkBeforeTuningAdoptsIt() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), false);
            VeAutotuneTestModel.collect(rig.pane, frame(METRIC, 2000, 50, 1.1, 1.1), VeAutotuneTestModel.FULL_FRAMES);
            rig.disconnect();
            rig.pane.refresh();
            String before = VeWordingTest.unstamped(rig.pane.dataState.getText());
            ConfigurationImage other = rig.ecu.working.clone();
            setRear(other, 3, 4, 58);
            rig.ecu.working = other;
            rig.ecu.ram = null;
            rig.link();
            rig.pane.refresh();
            assertEquals("52.5 (2.5 s)", cell(rig.pane, REAR, 1, 1), "nothing is decided before the link has the tune");
            assertEquals(before, VeWordingTest.unstamped(rig.pane.dataState.getText()), "and nothing is said");
            assertTrue(rig.pane.collect.isSelected());

            rig.ecu.ram = other.clone();
            rig.pane.refresh();
            assertEquals("50.0", cell(rig.pane, REAR, 1, 1), "data of another tune is not kept");
            assertEquals("58.0", cell(rig.pane, REAR, 3, 4), "the tables show the new ECU's tune");
            assertEquals("Collected data cleared: connected to an ECU with another tune.",
                VeWordingTest.unstamped(rig.pane.dataState.getText()));
            assertFalse(rig.pane.collect.isSelected(), "collecting does not go on by itself");

            // Tuning adopts the ECU's tune: no hand edit, the message stays.
            rig.context.fireConfigImageChanged(other.clone());
            rig.pane.refresh();
            assertEquals("Collected data cleared: connected to an ECU with another tune.",
                VeWordingTest.unstamped(rig.pane.dataState.getText()));
            assertEquals("58.0", cell(rig.pane, REAR, 3, 4));
            VeAutotuneTestModel.collect(rig.pane, frame(METRIC, 2000, 50, 1.1, 1.1), VeAutotuneTestModel.FULL_FRAMES);
            assertEquals("52.5 (2.5 s)", cell(rig.pane, REAR, 1, 1), "the adopted tune is in sync and learns");
        });
    }

    @Test
    void aWorkingTuneSentToTheNewEcuInsteadOfAdoptingItsTuneIsNoHandEdit() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), false);
            VeAutotuneTestModel.collect(rig.pane, frame(METRIC, 2000, 50, 1.1, 1.1), VeAutotuneTestModel.FULL_FRAMES);
            rig.disconnect();
            rig.pane.refresh();
            ConfigurationImage working = rig.ecu.working.clone();
            ConfigurationImage other = working.clone();
            setRear(other, 3, 4, 58);
            rig.ecu.ram = other;
            rig.link();
            rig.pane.refresh();
            assertEquals("Collected data cleared: connected to an ECU with another tune.",
                VeWordingTest.unstamped(rig.pane.dataState.getText()));
            // Tuning keeps its working tune and writes it to the ECU.
            rig.ecu.ram = working.clone();
            rig.pane.refresh();
            assertEquals("Collected data cleared: connected to an ECU with another tune.",
                VeWordingTest.unstamped(rig.pane.dataState.getText()));
            assertEquals("50.0", cell(rig.pane, REAR, 3, 4), "the tables follow the tune the ECU runs now");
            VeAutotuneTestModel.collect(rig.pane, frame(METRIC, 2000, 50, 1.1, 1.1), VeAutotuneTestModel.FULL_FRAMES);
            assertEquals("52.5 (2.5 s)", cell(rig.pane, REAR, 1, 1));
        });
    }

    @Test
    void theSameTuneSeenFromTheNewLinkKeepsTheDataBeforeTuningAdoptsIt() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, new Node(), false);
            Map<String, Double> lean = frame(METRIC, 2000, 50, 1.1, 1.1);
            VeAutotuneTestModel.collect(rig.pane, lean, VeAutotuneTestModel.FULL_FRAMES);
            rig.disconnect();
            rig.pane.refresh();
            ConfigurationImage same = rig.ecu.ram;
            rig.ecu.ram = null;
            rig.link();
            rig.pane.refresh();
            assertEquals("52.5 (2.5 s)", cell(rig.pane, REAR, 1, 1));
            assertFalse(VeWordingTest.unstamped(rig.pane.dataState.getText()).startsWith("Connected again"), "nothing is said yet");
            rig.ecu.ram = same;
            rig.pane.refresh();
            assertEquals("Connected again to the ECU with the same tune: the collected data is kept, and collecting "
                + "goes on.", VeWordingTest.unstamped(rig.pane.dataState.getText()));
            rig.context.fireConfigImageChanged(same.clone());
            rig.pane.refresh();
            for (int i = 0; i < 40; i++) {
                rig.pane.showFrame(lean);
            }
            assertEquals("Collecting", rig.pane.status.getText());
            String more = cell(rig.pane, REAR, 1, 1);
            assertTrue(more.startsWith("52.5 (") && !more.equals("52.5 (2.5 s)"), more);
        });
    }

    @Test
    void sampleFilterLimitsAreSavedAndComeBack() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, settings, false);
            JSpinner rpm = spinners(rig.pane).get(0);
            assertEquals(500.0, ((Number) rpm.getValue()).doubleValue(), 1e-9);
            rpm.setValue(650.0);
            assertEquals("650.0", settings.getProperty(VeAutotunePane.FILTER_KEY + "minRPMFilter", null));
            Rig again = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, settings, false);
            assertEquals(650.0, ((Number) spinners(again.pane).get(0).getValue()).doubleValue(), 1e-9);
            // A frame at 600 RPM is filtered with the saved limit.
            again.pane.showFrame(frame(METRIC, 600, 50, 1.0, 1.0));
            assertEquals("Filtered", again.pane.status.getText());

            settings.setProperty(VeAutotunePane.FILTER_KEY + "minRPMFilter", "six hundred");
            Rig damaged = new Rig(ini, VeAutotuneTestModel.image(METRIC), null, settings, false);
            assertEquals(500.0, ((Number) spinners(damaged.pane).get(0).getValue()).doubleValue(), 1e-9);
        });
    }

    private static ConfigurationImage correcting() {
        return VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
    }

    /** Collects lean data at one cell, pauses, and applies with the engine idling: the trims are moved and cleared. */
    private static Rig applied(Node settings) {
        return apply(new Rig(iniOrFail(), correcting(), VeApplySequenceTest.FakeEcu.copy(TRIMS), settings, false));
    }

    private static Rig apply(Rig rig) {
        Map<String, Double> lean = frame(METRIC, 2000, 50, 1.1, 1.1);
        VeAutotuneTestModel.collect(rig.pane, lean, VeAutotuneTestModel.FULL_FRAMES);
        rig.pane.collect.setSelected(false);
        for (int i = 0; i < 10; i++) {
            rig.pane.showFrame(lean);
        }
        rig.stopped();
        rig.pane.apply.doClick();
        assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.notes.toString());
        return rig;
    }

    private static IniFileModel iniOrFail() {
        try {
            return VeAutotuneTestModel.ini();
        } catch (IniParsingException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void oldTrimsThatCameBackAfterAConsoleRestartAreClearedAndSaved() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            Rig first = applied(settings);
            assertNotNull(VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE)), "saved once the trims are cleared");
            first.context.publishTuneBurn(first.ecu.working.clone());
            assertEquals(1, first.ecu.saves, "the cleared trims are saved after the Burn");
            ConfigurationImage burned = first.ecu.working.clone();

            // The console is closed; the ECU's storage was held by USB, so a key cycle brings the old trims back on
            // the burned VE that contains them.
            Rig next = new Rig(iniOrFail(), burned, burned, VeApplySequenceTest.FakeEcu.copy(TRIMS), settings, false);
            assertEquals(0, next.ecu.resets, "nothing happens before live data shows the trims are loaded");
            next.stopped();
            next.pane.refresh();
            assertEquals(1, next.ecu.resets);
            assertEquals(1, next.ecu.saves);
            assertTrue(VeTrimMove.nearZero(next.ecu.trims));
            assertTrue(next.pane.applyState.getText().startsWith("The ECU had loaded its old learned trims again on a "
                + "burned VE that already contains them. " + VeTrimDebtCheck.CLEARED_ALL), next.pane.applyState.getText());
            // The record stays for the next key cycle; checked once per connection.
            assertNotNull(VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE)));
            next.pane.refresh();
            assertEquals(1, next.ecu.resets);
            next.ecu.trims = VeApplySequenceTest.FakeEcu.copy(TRIMS);
            next.link();
            next.stopped();
            next.pane.refresh();
            assertEquals(2, next.ecu.resets, "a reconnect after another key cycle clears them again");
        });
    }

    /**
     * The old trims came back on the burned VE that contains them while the console cannot tell that they are loaded;
     * a new Apply on top stops at its first decision. It changed nothing, so the record of the earlier move stays:
     * once the load is proven, the old trims are cleared and saved, not taken as trims that belong to that VE.
     */
    @Test
    void aMoveThatStopsBeforeChangingAnythingKeepsTheRecordBeforeIt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            Rig rig = applied(settings);
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            byte[] burned = rig.ecu.working.getContent().clone();
            int resets = rig.ecu.resets;
            int saves = rig.ecu.saves;
            rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(TRIMS);
            rig.ecu.load = VeLtftTrims.Load.UNPROVEN;
            rig.link();
            rig.stopped();
            rig.pane.refresh();
            assertEquals(resets, rig.ecu.resets, "nothing is cleared while the load is not proven");

            // The ECU's own VE is left out: these frames do not follow the applied VE.
            Map<String, Double> lean = frame(METRIC, 2000, 50, 1.1, 1.1);
            lean.remove("currentVe");
            lean.remove("ve2value");
            VeAutotuneTestModel.collect(rig.pane, lean, VeAutotuneTestModel.FULL_FRAMES);
            rig.pane.collect.setSelected(false);
            for (int i = 0; i < 10; i++) {
                rig.pane.showFrame(lean);
            }
            rig.stopped();
            int edits = rig.ecu.edits;
            assertTrue(rig.pane.apply.isEnabled(), rig.pane.applyBlocked());
            rig.pane.apply.doClick();
            assertEquals(VeApplySequence.Phase.FAILED, rig.pane.sequence.phase(), rig.notes.toString());
            assertEquals(edits, rig.ecu.edits, "the move stopped before its first write");
            assertArrayEquals(burned, rig.ecu.ram.getContent());
            VeTrimDebt kept = VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE));
            assertNotNull(kept);
            assertFalse(kept.moving);
            assertFalse(kept.burned().isEmpty(), "the earlier record, which knows the burned VE");

            rig.ecu.load = VeLtftTrims.Load.LOADED;
            rig.link();
            rig.stopped();
            rig.pane.refresh();
            assertEquals(resets + 1, rig.ecu.resets, rig.pane.applyState.getText());
            assertEquals(saves + 1, rig.ecu.saves);
            assertTrue(VeTrimMove.nearZero(rig.ecu.trims));
        });
    }

    @Test
    void trimsThatBelongToTheVeInTheEcuAreNeverCleared() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            Rig first = applied(settings);
            first.context.publishTuneBurn(first.ecu.working.clone());
            // The ECU's flash still has the VE from before Apply with its trims (nothing burned there): fuel as before.
            Rig belong = new Rig(iniOrFail(), correcting(), correcting(), VeApplySequenceTest.FakeEcu.copy(TRIMS),
                settings, false);
            belong.stopped();
            belong.pane.refresh();
            assertEquals(0, belong.ecu.resets);
            assertEquals(0, belong.ecu.saves);
            assertTrue(belong.pane.applyState.getText().startsWith("The ECU runs the VE its learned trims belong to"),
                belong.pane.applyState.getText());
            assertNull(VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE)), "nothing is owed any more");
        });
    }

    @Test
    void oldTrimsOnAVeThatIsNotKnownAreNotCleared() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            Rig first = applied(settings);
            first.context.publishTuneBurn(first.ecu.working.clone());
            ConfigurationImage other = correcting();
            setRear(other, 2, 2, 47);
            Rig unknown = new Rig(iniOrFail(), other, other, VeApplySequenceTest.FakeEcu.copy(TRIMS), settings, false);
            unknown.stopped();
            unknown.pane.refresh();
            assertEquals(0, unknown.ecu.resets);
            assertTrue(unknown.pane.applyState.getText().contains("cannot tell whether they add fuel twice"),
                unknown.pane.applyState.getText());
            assertNotNull(VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE)));
        });
    }

    @Test
    void aBurnAfterAConsoleRestartSavesTheClearedTrims() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            Rig first = applied(settings);
            ConfigurationImage applied = first.ecu.working.clone();
            // The console is closed before the Burn; the ECU kept running with the applied VE and cleared trims.
            Rig next = new Rig(iniOrFail(), applied, applied, new double[][][]{trims(0), trims(0)}, settings, false);
            next.stopped();
            next.pane.refresh();
            assertEquals(0, next.ecu.resets);
            assertTrue(next.pane.applyState.getText().endsWith("The cleared trims are saved after the next Burn to ECU on this tab."),
                next.pane.applyState.getText());
            tuningBurnsNothing(next);
            next.ecu.burner = next.context::publishTuneBurn;
            next.pane.burn.doClick();
            assertEquals(1, next.ecu.saves);
            assertTrue(next.pane.burn.isEnabled());
            assertTrue(next.pane.applyState.getText().startsWith("Burned, and the ECU was asked to save"),
                next.pane.applyState.getText());
            VeTrimDebt debt = VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE));
            assertNotNull(debt);
            assertTrue(debt.saved);
            assertTrue(debt.containsTrims(bytes(next.pane, applied)), "the burned VE holds the trims");
        });
    }

    @Test
    void aSaveAfterAConsoleRestartThatIsNeverConfirmedSaysSo() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            Rig first = applied(settings);
            ConfigurationImage applied = first.ecu.working.clone();
            Rig next = new Rig(iniOrFail(), applied, applied, new double[][][]{trims(0), trims(0)}, settings, false);
            next.stopped();
            next.pane.refresh();
            next.ecu.saveAnswers = false;
            String before = next.pane.applyState.getText();
            next.ecu.burner = next.context::publishTuneBurn;
            next.pane.burn.doClick();
            assertEquals(1, next.ecu.saves);
            assertEquals(before, next.pane.applyState.getText(), "waits for the answer");
            next.pane.tickDebt(next.time + VeApplySequence.ANSWER_SECONDS + 1);
            assertTrue(next.pane.applyState.getText().startsWith("Burned, but the ECU did not take the command to save "
                + "its learned trims over the moved ones"), next.pane.applyState.getText());
            assertFalse(VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE)).saved);
        });
    }

    /**
     * The ECU refuses the command that saves the cleared trims, on a connection that took no write: the text names this
     * tab's button, which is on and saves them; Tuning's own sends nothing there.
     */
    @Test
    void theButtonTheRefusedSaveNamesSavesTheClearedTrims() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            Rig first = applied(settings);
            ConfigurationImage applied = first.ecu.working.clone();
            first.context.publishTuneBurn(applied);
            Rig next = new Rig(iniOrFail(), applied, applied, VeApplySequenceTest.FakeEcu.copy(TRIMS), settings, false);
            next.ecu.saveWorks = false;
            next.stopped();
            next.pane.refresh();
            assertEquals(1, next.ecu.resets, next.pane.applyState.getText());
            assertEquals(1, next.ecu.saves);
            assertTrue(next.pane.applyState.getText().endsWith("The ECU did not take the command to save them: press "
                + "Burn to ECU on this tab to try again."), next.pane.applyState.getText());
            tuningBurnsNothing(next);
            next.ecu.burner = next.context::publishTuneBurn;
            next.pane.burn.doClick();
            assertEquals(2, next.ecu.saves);
            assertTrue(next.pane.applyState.getText().contains("the moved ones. Press Burn to ECU on this tab again to "
                + "retry: until then a key cycle"), next.pane.applyState.getText());
            assertTrue(next.pane.burn.isEnabled(), "still not saved");
            next.ecu.saveWorks = true;
            next.pane.burn.doClick();
            assertEquals(3, next.ecu.saves);
            assertTrue(VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE)).saved);
            assertTrue(next.pane.burn.isEnabled());
        });
    }

    /**
     * [tag:ve_trim_floor] A session that only counts the trims reads them again after a reconnect and compares them
     * with its last read: other trims (here a late load of stored ones) stop its removals and say why, while fuel is
     * still added and the session goes on.
     */
    @Test
    void otherTrimsAfterAReconnectStopTheRemovalsOfACountingSession() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, correcting(), new double[][][]{trims(0), trims(0)}, new Node(), true);
            rig.ecu.running = true;
            Map<String, Double> lean = frame(METRIC, 2000, 50, 1.08, 1.08);
            lean.remove("currentVe");
            lean.remove("ve2value");
            rig.frames(lean, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(lean, 3);
            // The refresh timer takes live tuning's own writes into the tables.
            rig.pane.refresh();
            rig.disconnect();
            rig.pane.refresh();
            rig.ecu.trims = new double[][][]{trims(-0.15), trims(-0.15)};
            rig.link();
            rig.pane.refresh();
            rig.frames(lean, 2);
            assertTrue(rig.pane.liveActive(), "adding fuel goes on: " + rig.pane.liveState.getText());
            for (int t = 0; t < 2; t++) {
                String stop = rig.pane.writer.session.removalStop(t);
                assertNotNull(stop, "table " + t);
                assertTrue(stop.contains(VeAutotunePane.TRIMS_CHANGED), stop);
                assertTrue(stop.endsWith(VeAutotunePane.TRIMS_CHANGED_ADVICE), stop);
                // Its own headline: the stop is about the ECU's trims, not the wideband.
                VeStatus.Line line = rig.pane.cylinderLine(t);
                assertEquals(VeStatus.Level.DANGER, line.level);
                assertEquals(VeAutotunePane.TRIMS_CHANGED_LINE, line.text);
                assertEquals(stop, line.detail);
            }
        });
    }

    /** Every text the pane shows about its tables and the session, as the tuner sees it. */
    private static String screenText(Rig rig) {
        rig.pane.refresh();
        StringBuilder text = new StringBuilder();
        for (int t = 0; t < 2; t++) {
            VeStatus.Line line = rig.pane.cylinderLine(t);
            text.append(line.text).append('\n').append(line.detail).append('\n');
        }
        for (VeStatusStrip.Row row : rig.pane.statusStrip.rows) {
            text.append(row.name.getText()).append(' ').append(row.sentence.getText()).append('\n');
        }
        text.append(rig.pane.liveState.getText()).append('\n').append(rig.pane.sessionLine.getText()).append('\n');
        text.append(rig.pane.detailsText()).append('\n').append(rig.notes);
        return text.toString();
    }

    /** No text of the pane speaks of a wideband that does not react to fuel, or of one in doubt. */
    private static void assertNoWidebandDoubt(String text) {
        for (String retired : new String[]{"ignores added fuel", "does not react to the added fuel", "wideband in doubt",
                "fuel cut on overrun"}) {
            assertFalse(text.contains(retired), retired + ": " + text);
        }
    }

    /**
     * A wideband that keeps reading 8 % lean whatever is written: no line says it ignores the added fuel; the session
     * adds fuel, step by step inside the limits, until the session limit holds the cells.
     */
    @Test
    void aWidebandThatStaysLeanRaisesNoLineAndGetsFuelUpToTheSessionLimit() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), new double[][][]{trims(0), trims(0)}, new Node(),
                true);
            rig.ecu.running = true;
            Map<String, Double> lean = frame(METRIC, 2000, 50, 1.08, 1.0);
            lean.remove("currentVe");
            lean.remove("ve2value");
            rig.frames(lean, 1);
            double start = rig.rear(1, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(lean, 60);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            VeLiveSession session = rig.pane.writer.session;
            assertNull(session.removalStop(0));
            assertTrue(session.writable(0));
            double limit = VeOldLimits.LIMITS.maxSessionUp(false);
            assertTrue(session.atSessionLimit(0, 1, 1), "rear 1/1 " + start + " -> " + rig.rear(1, 1));
            assertTrue(rig.rear(1, 1) / start - 1 <= limit + 0.002, "rear 1/1 " + start + " -> " + rig.rear(1, 1));
            String text = screenText(rig);
            assertNoWidebandDoubt(text);
            assertNotEquals(VeStatus.Level.DANGER, rig.pane.cylinderLine(0).level, text);
            System.out.println("stuck lean, rear 1/1 " + start + " -> " + rig.rear(1, 1) + "; rear line: "
                + rig.pane.cylinderLine(0).level + " | " + rig.pane.cylinderLine(0).text + " | "
                + rig.pane.cylinderLine(0).detail);
        });
    }

    /**
     * A wideband that reads near target well into a fuel cut on overrun, when the exhaust holds only air: nothing is
     * raised and nothing stops; a rich cell of its table is still leaned afterwards, inside the limits.
     */
    @Test
    void aWidebandReadingNearTargetInAnOverrunCutRaisesNothingAndRichCellsStillLean()
        throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = new Rig(ini, VeAutotuneTestModel.image(METRIC), new double[][][]{trims(0), trims(0)}, new Node(),
                true);
            rig.ecu.running = true;
            Map<String, Double> lean = frame(METRIC, 2000, 50, 1.08, 1.08);
            lean.remove("currentVe");
            lean.remove("ve2value");
            rig.frames(lean, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            // Overrun: injection off, the rear still reads near target, the front reads air.
            Map<String, Double> cut = frame(METRIC, 2000, 20, 1.02, 1.6);
            cut.put("TPSValue", 0.0);
            cut.put("dfcoActive", 1.0);
            cut.remove("currentVe");
            cut.remove("ve2value");
            rig.frames(cut, 3);
            assertNull(rig.pane.writer.session.removalStop(0), "rear");
            assertNull(rig.pane.writer.session.removalStop(1), "front");
            assertNoWidebandDoubt(screenText(rig));
            // Then the rear reads rich at the cell: fuel comes out of it.
            Map<String, Double> rich = frame(METRIC, 2000, 50, 0.92, 1.0);
            rich.remove("currentVe");
            rich.remove("ve2value");
            double before = rig.rear(1, 1);
            rig.frames(rich, 20);
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertTrue(rig.rear(1, 1) < before, "rear 1/1 " + before + " -> " + rig.rear(1, 1));
            assertTrue(rig.pane.writer.session.fuelChange(0, 1, 1) >= -VeOldLimits.LIMITS.maxSessionDown(false) - 0.002,
                "inside the session limit: " + rig.pane.writer.session.fuelChange(0, 1, 1));
            assertNull(rig.pane.writer.session.removalStop(0), "rear");
            assertNoWidebandDoubt(screenText(rig));
        });
    }

    private static byte[][] bytes(VeAutotunePane pane, ConfigurationImage image) {
        byte[][] bytes = new byte[pane.engine.tunes.size()][];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = pane.engine.tunes.get(i).veBytes(image);
        }
        return bytes;
    }

    /** Move trims, then live tuning that wrote a while and stopped because the ECU restarted. */
    private static Rig restarted(double[][][] trimsAfterRestart) {
        return restarted(new Node(), trimsAfterRestart);
    }

    private static Rig restarted(Node settings, double[][][] trimsAfterRestart) {
        Rig rig = new Rig(iniOrFail(), correcting(), VeApplySequenceTest.FakeEcu.copy(TRIMS), settings, true);
        rig.stopped();
        rig.pane.moveTrims.doClick();
        assertEquals(52.0, rig.rear(1, 1), 1e-9);
        rig.stopped();
        rig.pane.start.doClick();
        assertTrue(rig.pane.liveActive(), rig.notes.toString());
        // The ECU's own VE is left out: these frames do not follow its writes.
        Map<String, Double> lean = frame(METRIC, 2000, 50, 1.08, 1.08);
        lean.remove("currentVe");
        lean.remove("ve2value");
        rig.frames(lean, 6);
        assertTrue(rig.rear(1, 1) > 52.0, "live wrote");
        rig.ecu.trims = trimsAfterRestart;
        Map<String, Double> loading = frame(METRIC, 900, 30, 1.0, 1.0);
        loading.put("TPSValue", 2.0);
        loading.put(VeLtftTrims.LOAD_PENDING, 1.0);
        rig.frames(loading, 0.3);
        assertFalse(rig.pane.liveActive());
        return rig;
    }

    /**
     * The moved trims came back after a restart: they are not the trims of Start (cleared), so neither VE the session
     * knows is sure to give the fuel of Start, and Restore writes nothing. The record clears them on a reconnect.
     */
    @Test
    void restoreAfterTheMovedTrimsCameBackWritesNothing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = restarted(VeApplySequenceTest.FakeEcu.copy(TRIMS));
            int edits = rig.ecu.edits;
            double now = rig.rear(1, 1);
            rig.pane.restore.doClick();
            assertEquals(edits, rig.ecu.edits);
            assertEquals(now, rig.rear(1, 1), 1e-9);
            String text = rig.pane.liveState.getText();
            assertTrue(text.contains("Nothing was written: the ECU's learned trims are not the ones it had at Start"),
                text);
        });
    }

    @Test
    void aVeEditedByHandAfterAnUndoOfTheMoveKeepsItsTrimsOnTheNextRun() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            Rig rig = restarted(settings, VeApplySequenceTest.FakeEcu.copy(TRIMS));
            // Undo in Tuning back to the VE from before the move, which the trims back belong to.
            rig.ecu.undoTo(correcting());
            rig.context.fireConfigImageChanged(rig.ecu.working);
            rig.stopped();
            rig.pane.refresh();
            rig.stopped();
            assertEquals(50.0, rig.rear(1, 1), 1e-9);
            // Without a Restore to the trim-free VE the record stays until a check settles it; what follows holds.
            // A hand tweak of the trim-free VE is burned under the old trims the ECU holds again.
            rig.edit(image -> setRear(image, 2, 2, 50.5));
            int saves = rig.ecu.saves;
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            assertEquals(saves, rig.ecu.saves, "nothing to save: flash holds the old trims already");
            ConfigurationImage burned = rig.ecu.working.clone();

            // After a key cycle the ECU runs that VE with its own trims: they belong to it.
            Rig next = new Rig(iniOrFail(), burned, burned, VeApplySequenceTest.FakeEcu.copy(TRIMS), settings, false);
            next.stopped();
            next.pane.refresh();
            assertEquals(0, next.ecu.resets, next.pane.applyState.getText());
            assertTrue(VeTrimMove.same(TRIMS, next.ecu.trims));
            // The record of the move is still there (no Restore settled it): its check runs out without a clear.
            next.pane.tickDebt(next.time + VeApplySequence.ANSWER_SECONDS + 1);
            next.stopped();
            assertEquals(0, next.ecu.resets, next.pane.applyState.getText());
            assertTrue(VeTrimMove.same(TRIMS, next.ecu.trims));
            assertTrue(next.pane.applyState.getText().endsWith("so they do not add fuel twice. Nothing was changed."),
                next.pane.applyState.getText());
        });
    }

    @Test
    void restoreKeepsTheRecordWhileABurnedVeContainsTheTrims() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            Rig rig = new Rig(iniOrFail(), correcting(), VeApplySequenceTest.FakeEcu.copy(TRIMS), settings, true);
            rig.stopped();
            rig.pane.moveTrims.doClick();
            rig.stopped();
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            // The VE with the trims moved in is burned while live tuning runs.
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            assertFalse(VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE)).burned().isEmpty());
            Map<String, Double> lean = frame(METRIC, 2000, 50, 1.08, 1.08);
            lean.remove("currentVe");
            lean.remove("ve2value");
            rig.frames(lean, 6);
            rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(TRIMS);
            Map<String, Double> loading = frame(METRIC, 900, 30, 1.0, 1.0);
            loading.put("TPSValue", 2.0);
            loading.put(VeLtftTrims.LOAD_PENDING, 1.0);
            rig.frames(loading, 0.3);
            assertFalse(rig.pane.liveActive());
            // The trims back are not the ones of Start (cleared): Restore writes nothing, the record stays.
            int edits = rig.ecu.edits;
            rig.pane.restore.doClick();
            assertEquals(edits, rig.ecu.edits);
            assertNotNull(VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE)),
                "flash may hold the burned VE that contains the trims");
        });
    }

    @Test
    void oldTrimsWithoutABurnedVeThatContainsThemSettleTheRecord() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            applied(settings);
            assertTrue(VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE)).burned().isEmpty(), "never burned");
            // The console closed before Burn. After a key cycle the ECU runs its flash VE, edited by hand since,
            // with its old trims.
            ConfigurationImage other = correcting();
            setRear(other, 2, 2, 47);
            Rig next = new Rig(iniOrFail(), other, other, VeApplySequenceTest.FakeEcu.copy(TRIMS), settings, false);
            next.stopped();
            next.pane.refresh();
            assertEquals(VeTrimDebt.Check.NEVER_BURNED, next.pane.debtCheck.result());
            assertEquals(0, next.ecu.resets);
            assertEquals(0, next.ecu.saves);
            assertTrue(next.pane.applyState.getText().contains("they do not add fuel twice. Nothing was changed."),
                next.pane.applyState.getText());
            assertNull(VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE)), "nothing is owed any more");
            Rig after = new Rig(iniOrFail(), other, other, VeApplySequenceTest.FakeEcu.copy(TRIMS), settings, false);
            after.stopped();
            after.pane.refresh();
            assertNull(after.pane.debtCheck, "the next connection does not warn");
        });
    }

    @Test
    void anotherEcuWithTheSameFirmwareStartsItsOwnRecord() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            applied(settings);
            ConfigurationImage otherVe = correcting();
            setRear(otherVe, 2, 2, 47);
            double[][][] own = {trims(0.08), trims(0.05)};
            Rig other = new Rig(iniOrFail(), otherVe, otherVe, VeApplySequenceTest.FakeEcu.copy(own), settings, false);
            other.stopped();
            other.pane.refresh();
            assertEquals(VeTrimDebt.Check.NOT_BACK, other.pane.debtCheck.result());
            apply(other);
            VeTrimDebt stored = VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE));
            assertNotNull(stored);
            assertEquals(0.08, stored.flashTrims[0][0][0], 1e-6, "the record is replaced");
        });
    }

    @Test
    void whatThePaneSavesReachesDiskAtOnceButNotOnEveryTick() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            Rig rig = applied(settings);
            assertTrue(rig.diskWrites > 0, "the record of the cleared trims");
            int writes = rig.diskWrites;
            rig.stopped();
            assertEquals(writes, rig.diskWrites, "nothing changed");
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            assertTrue(rig.diskWrites > writes, "the record after the Burn");
            writes = rig.diskWrites;
            rig.pane.limitsPanel.fields[VeLimits.Setting.STEP.ordinal()].setText("4");
            assertEquals(writes + 1, rig.diskWrites, "a limit");
            spinners(rig.pane).get(0).setValue(650.0);
            assertEquals(writes + 2, rig.diskWrites, "a sample filter");
        });
    }

    @Test
    void restoreWithTheTrimsClearedWritesTheStartingVe() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = restarted(new double[][][]{trims(0), trims(0)});
            rig.pane.restore.doClick();
            assertEquals(52.0, rig.rear(1, 1), 1e-9);
            assertTrue(rig.pane.liveState.getText().contains("The ECU's learned trims are as they were at Start, so "
                + "with the starting VE fuel is as at Start."), rig.pane.liveState.getText());
        });
    }

    @Test
    void restoreWithOtherTrimsWritesNothing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = restarted(new double[][][]{trims(0.07), trims(0.01)});
            int edits = rig.ecu.edits;
            double now = rig.rear(1, 1);
            rig.pane.restore.doClick();
            assertEquals(edits, rig.ecu.edits);
            assertEquals(now, rig.rear(1, 1), 1e-9);
            assertTrue(rig.pane.liveState.getText().contains("Nothing was written"), rig.pane.liveState.getText());
            rig.ecu.readWorks = false;
            rig.pane.restore.doClick();
            assertEquals(edits, rig.ecu.edits);
            assertTrue(rig.notes.get(rig.notes.size() - 1).startsWith("The ECU's learned trims could not be read"),
                rig.notes.toString());
        });
    }

    /**
     * Frames until no live write waits for the tick that confirms it, then the refresh timer's tick, which takes the
     * write into the tables (the rig's frames do not refresh). A Stop, a close or a lost link right after a write finds
     * it unconfirmed or not taken in: the record does not hold it yet, and a reconnect reads it as a change outside
     * live tuning ({@code VeAutotuneLivePaneTest} "drop right after a live write"). These tests are about the moments
     * between writes.
     */
    private static void settle(Rig rig, Map<String, Double> frame) {
        for (int i = 0; i < 50 && rig.pane.writer.inFlight(); i++) {
            rig.frames(frame, VeAutotunePane.TEST_FRAME_SECONDS);
        }
        assertFalse(rig.pane.writer.inFlight(), "a write still waits for its confirmation");
        rig.pane.refresh();
    }

    /** Small trims in three cells, two of them where live tuning adds 5 %: far beyond the move. */
    private static double[][][] fewSmallTrims() {
        double[][][] few = {trims(0), trims(0)};
        few[0][1][1] = (float) 0.0051234;
        few[0][3][4] = (float) 0.0043456;
        few[1][1][1] = (float) -0.0045678;
        return few;
    }

    /** Move trims moves {@link #fewSmallTrims}, live tuning writes far from the move, Stop. */
    private static Rig liveTunedFar(Node settings) {
        Rig rig = new Rig(iniOrFail(), correcting(), fewSmallTrims(), settings, true);
        rig.stopped();
        rig.pane.moveTrims.doClick();
        rig.stopped();
        rig.pane.start.doClick();
        assertTrue(rig.pane.liveActive(), rig.notes.toString());
        // The ECU's own VE is left out: these frames do not follow its writes.
        Map<String, Double> lean = frame(METRIC, 2000, 50, 1.08, 1.08);
        lean.remove("currentVe");
        lean.remove("ve2value");
        rig.frames(lean, 6);
        settle(rig, lean);
        assertTrue(rig.rear(1, 1) > 52.0, "live wrote");
        VeTrimDebt moved = VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE));
        assertFalse(moved.holdsTrims(bytes(rig.pane, rig.ecu.working)), "values alone do not tell");
        rig.pane.start.doClick();
        assertFalse(rig.pane.liveActive());
        assertTrue(rig.pane.burnAdvice().endsWith(VeAutotunePane.BURN_BEFORE_OFF), rig.pane.burnAdvice());
        assertArrayEquals(bytes(rig.pane, rig.ecu.working),
            VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE)).writtenVe(), "saved at Stop");
        return rig;
    }

    /**
     * Closing the console during live tuning ends it as Stop does, before the console saves its preferences and exits:
     * the record keeps the VE live tuning wrote, and nothing more reaches the ECU.
     */
    @Test
    void closingTheConsoleDuringLiveTuningEndsItAndSavesTheRecord() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            Rig rig = new Rig(iniOrFail(), correcting(), fewSmallTrims(), settings, true);
            // The tab shows, with a refresh timer that never fires on its own: the test ticks the pane itself.
            rig.pane.timer.setInitialDelay(Integer.MAX_VALUE);
            rig.pane.timer.setDelay(Integer.MAX_VALUE);
            rig.pane.showingChanged(true);
            rig.stopped();
            rig.pane.moveTrims.doClick();
            rig.stopped();
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            Map<String, Double> lean = frame(METRIC, 2000, 50, 1.08, 1.08);
            lean.remove("currentVe");
            lean.remove("ve2value");
            rig.frames(lean, 6);
            settle(rig, lean);
            assertTrue(rig.rear(1, 1) > 52.0, "live wrote");
            byte[][] written = bytes(rig.pane, rig.ecu.working);
            assertFalse(Arrays.deepEquals(written, VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE)).writtenVe()),
                "kept in memory only while live tuning runs");
            int diskWrites = rig.diskWrites;

            // Exit disposes the console's window: it is hidden first, then the pane leaves every window.
            rig.pane.showingChanged(false);
            rig.pane.displayabilityLost(false);
            String text = rig.pane.liveState.getText();
            assertFalse(rig.pane.liveActive(), text);
            assertTrue(text.contains("Live tuning stopped: " + VeAutotunePane.CONSOLE_CLOSED + "."), text);
            assertArrayEquals(written, VeTrimDebt.load(settings.getChild(VeTrimDebt.NODE)).writtenVe(),
                "saved at close");
            assertTrue(rig.diskWrites > diskWrites, "the preferences were written");
            assertFalse(rig.pane.timer.isRunning(), "the refresh timer stopped");
            assertFalse(rig.pane.listensForTests(), "no frames come in");
            assertEquals(VeAutotunePane.START, rig.pane.start.getText());

            int edits = rig.ecu.edits;
            rig.frames(lean, 3);
            rig.pane.refresh();
            assertEquals(edits, rig.ecu.edits, "no write after the close");
        });
    }

    /**
     * The record follows live tuning's own writes, however far they go from the move: the Burn saves the cleared
     * trims, and the old trims back after a key cycle are cleared on that VE.
     */
    @Test
    void aBurnOfAVeLiveTunedFarFromTheMoveSavesTheClearedTrims() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            Rig rig = liveTunedFar(settings);
            int saves = rig.ecu.saves;
            rig.context.publishTuneBurn(rig.ecu.working.clone());
            assertEquals(saves + 1, rig.ecu.saves, rig.pane.applyState.getText());
            assertTrue(rig.pane.applyState.getText().startsWith("Burned, and the ECU was asked to save"),
                rig.pane.applyState.getText());
            ConfigurationImage burned = rig.ecu.working.clone();

            Rig next = new Rig(iniOrFail(), burned, burned, fewSmallTrims(), settings, false);
            next.stopped();
            next.pane.refresh();
            assertEquals(VeTrimDebt.Check.CLEAR, next.pane.debtCheck.result(), next.pane.applyState.getText());
            assertEquals(1, next.ecu.resets);
            assertTrue(VeTrimMove.nearZero(next.ecu.trims));
        });
    }

    /** The same with a link drop and a reconnect before the Burn: the reset is still in the ECU's RAM. */
    @Test
    void aReconnectBeforeTheBurnOfAVeLiveTunedFarStillSavesTheClearedTrims() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            Rig rig = liveTunedFar(settings);
            rig.disconnect();
            rig.pane.refresh();
            rig.link();
            rig.stopped();
            rig.pane.refresh();
            assertNotNull(rig.pane.debtCheck);
            assertEquals(VeTrimDebt.Check.NOT_BACK, rig.pane.debtCheck.result(), rig.pane.applyState.getText());
            assertTrue(rig.pane.debtCheck.mayStillOwe(), rig.pane.applyState.getText());
            int saves = rig.ecu.saves;
            tuningBurnsNothing(rig);
            rig.ecu.burner = rig.context::publishTuneBurn;
            rig.pane.burn.doClick();
            assertEquals(saves + 1, rig.ecu.saves, rig.pane.applyState.getText());
        });
    }

    /**
     * [tag:ve_burn] Tuning's own Burn on a connection that took no write yet: it is reported, but no packet went out.
     * The ECU's flash may still hold the VE without the moved trims, so the cleared trims are not saved over them.
     */
    private static void tuningBurnsNothing(Rig rig) {
        int saves = rig.ecu.saves;
        String before = rig.pane.applyState.getText();
        rig.context.publishTuneBurn(rig.ecu.working.clone(), false);
        assertEquals(saves, rig.ecu.saves, "nothing was burned: nothing is saved");
        assertEquals(before, rig.pane.applyState.getText(), "and nothing says Burned");
        assertTrue(rig.pane.burn.isEnabled(), "this tab's Burn does burn it");
    }

    private static List<JSpinner> spinners(Container root) {
        List<JSpinner> found = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (child instanceof JSpinner) {
                found.add((JSpinner) child);
            } else if (child instanceof Container) {
                found.addAll(spinners((Container) child));
            }
        }
        return found;
    }

    /** A finished, burned move is on record and the ECU's trims are cleared; the tab judges the load by its own rule. */
    private static Rig burnedMove(Node settings) {
        Rig rig = applied(settings);
        rig.context.publishTuneBurn(rig.ecu.working.clone());
        assertTrue(VeTrimMove.nearZero(rig.ecu.trims));
        rig.ecu.loads = rig.pane::trimLoad;
        return rig;
    }

    /** The engine idles on its target, far from the cells with data; the wait for the stored trims timed out. */
    private static Map<String, Double> idling(double card) {
        Map<String, Double> frame = VeAutotuneLivePaneTest.gaveUp(frame(METRIC, 1000, 30, 1.0, 1.0));
        frame.remove("currentVe");
        frame.remove("ve2value");
        frame.put(VeLtftTrims.SD_PRESENT, card);
        return frame;
    }

    private static Map<String, Double> boot(double card) {
        Map<String, Double> frame = VeAutotuneLivePaneTest.boot();
        frame.put(VeLtftTrims.SD_PRESENT, card);
        return frame;
    }

    private static final String CHECKED_LATER = "An earlier Apply moved learned trims into the VE. The ECU's learned trims "
        + "are checked once the engine has run for a few seconds with this tab open.";

    /** [tag:ve_trim_load] The trims read before the engine ran settle nothing; after the run the old ones are cleared. */
    @Test
    void anOwedMoveIsCheckedAgainOnceTheEngineHasRun() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (double card : new double[]{1, 0}) {
                Rig rig = burnedMove(new Node());
                int resets = rig.ecu.resets;
                int saves = rig.ecu.saves;
                rig.link();
                rig.pane.refresh();
                rig.frames(boot(card), 0.5);
                rig.pane.refresh();
                assertEquals(resets, rig.ecu.resets);
                assertEquals(CHECKED_LATER, rig.pane.applyState.getText(), "card " + card);
                rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(TRIMS);
                rig.frames(idling(card), 1.8);
                rig.pane.refresh();
                assertEquals(resets, rig.ecu.resets, "not before 2 s");
                rig.frames(idling(card), 0.5);
                rig.pane.refresh();
                assertEquals(resets + 1, rig.ecu.resets, "card " + card + ": " + rig.pane.applyState.getText());
                assertEquals(saves + 1, rig.ecu.saves);
                assertTrue(VeTrimMove.nearZero(rig.ecu.trims));
                rig.frames(idling(card), 5);
                rig.pane.refresh();
                assertEquals(resets + 1, rig.ecu.resets, "once");
            }
        });
    }

    /**
     * [tag:ve_trim_load] Adding fuel never waits for the check that is repeated under a session, also when the ECU does
     * not answer it at all; fuel is taken out only after it. An addition during the check does not hide the old trims.
     */
    @Test
    void aRepeatedCheckInASessionHoldsNoFuelBack() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = burnedMove(new Node());
            rig.link();
            rig.pane.refresh();
            rig.frames(boot(1), 0.5);
            rig.pane.refresh();
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.frames(idling(1), 1.8);
            rig.pane.refresh();
            rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(TRIMS);
            rig.ecu.holdStartRead = true;
            int from = rig.events.size();
            Map<String, Double> mixed = VeAutotuneLivePaneTest.gaveUp(mixed());
            VeTrimDebtCheck first = null;
            for (int i = 0; i < 80; i++) {
                rig.frames(mixed, VeAutotunePane.TEST_FRAME_SECONDS);
                rig.pane.refresh();
                if (first == null && rig.pane.debtCheck.busy()) {
                    first = rig.pane.debtCheck;
                    from = rig.events.size();
                }
            }
            assertNotNull(first);
            assertTrue(first.busy(), rig.pane.applyState.getText());
            List<String> events = new ArrayList<>(rig.events.subList(from, rig.events.size()));
            assertTrue(events.stream().anyMatch(e -> e.startsWith("richer@")), "fuel is added: " + events);
            assertFalse(events.stream().anyMatch(e -> e.startsWith("edit@")), "none is taken out: " + events);
            assertFalse(rig.pane.liveState.getText().contains("Paused"), rig.pane.liveState.getText());

            // No answer at all: it is asked again, and fuel goes on being added.
            Map<String, Double> elsewhere = VeAutotuneLivePaneTest.gaveUp(frame(METRIC, 3000, 70, 1.08, 1.08));
            elsewhere.remove("currentVe");
            elsewhere.remove("ve2value");
            from = rig.events.size();
            for (int i = 0; i < 150; i++) {
                rig.frames(elsewhere, VeAutotunePane.TEST_FRAME_SECONDS);
                rig.pane.refresh();
            }
            assertNotSame(first, rig.pane.debtCheck);
            assertTrue(rig.pane.debtCheck.busy());
            events = new ArrayList<>(rig.events.subList(from, rig.events.size()));
            assertTrue(events.stream().anyMatch(e -> e.startsWith("richer@")), "fuel is added: " + events);
            assertFalse(events.stream().anyMatch(e -> e.startsWith("edit@")), "none is taken out: " + events);
        });
    }

    /** [tag:ve_trim_floor] The check after a reconnect may clear the trims: no fuel is taken out on them meanwhile. */
    @Test
    void noFuelComesOutWhileTheCheckAfterAReconnectRuns() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = burnedMove(new Node());
            Map<String, Double> mixed = VeAutotuneLivePaneTest.gaveUp(mixed());
            mixed.put(VeLtftTrims.LOAD_ERROR, 0.0);
            Map<String, Double> idle = idling(1);
            idle.put(VeLtftTrims.LOAD_ERROR, 0.0);
            rig.frames(idle, 0.5);
            rig.pane.refresh();
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.reconnect();
            rig.frames(idle, 0.2);
            rig.ecu.holdStartRead = true;
            rig.pane.refresh();
            assertTrue(rig.pane.debtCheck.busy(), rig.pane.applyState.getText());
            Consumer<double[][][]> answer = rig.ecu.heldStartRead;
            // Every other read is answered.
            rig.ecu.holdStartRead = false;
            double rear = rig.rear(1, 1);
            double front = rig.front(1, 1);
            for (int i = 0; i < 60; i++) {
                rig.frames(mixed, VeAutotunePane.TEST_FRAME_SECONDS);
            }
            assertTrue(rig.pane.debtCheck.busy());
            assertTrue(rig.rear(1, 1) > rear, rig.events.toString());
            assertEquals(front, rig.front(1, 1), 0, rig.events.toString());
            answer.accept(VeApplySequenceTest.FakeEcu.copy(rig.ecu.trims));
            rig.pane.refresh();
            for (int i = 0; i < 60; i++) {
                rig.frames(mixed, VeAutotunePane.TEST_FRAME_SECONDS);
            }
            assertTrue(rig.front(1, 1) < front, rig.events.toString());
        });
    }

    /** [tag:ve_trim_load] Fuel added while the check waits for its answer changes the VE, not what the trims are. */
    @Test
    void fuelAddedDuringTheCheckDoesNotHideTheOldTrims() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = burnedMove(new Node());
            rig.link();
            rig.pane.refresh();
            rig.frames(boot(1), 0.5);
            rig.pane.refresh();
            rig.pane.start.doClick();
            rig.frames(idling(1), 1.8);
            rig.pane.refresh();
            rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(TRIMS);
            rig.ecu.holdStartRead = true;
            int resets = rig.ecu.resets;
            Map<String, Double> lean = VeAutotuneLivePaneTest.gaveUp(mixed());
            int edits = rig.ecu.edits;
            for (int i = 0; i < 80 && (rig.ecu.edits == edits || !rig.pane.debtCheck.busy()); i++) {
                rig.frames(lean, VeAutotunePane.TEST_FRAME_SECONDS);
                rig.pane.refresh();
            }
            assertTrue(rig.pane.debtCheck.busy() && rig.ecu.edits > edits, rig.events.toString());
            Consumer<double[][][]> answer = rig.ecu.heldStartRead;
            rig.ecu.holdStartRead = false;
            answer.accept(VeApplySequenceTest.FakeEcu.copy(rig.ecu.trims));
            assertEquals(VeTrimDebt.Check.CLEAR, rig.pane.debtCheck.result(), rig.pane.debtCheck.message());
            assertEquals(resets + 1, rig.ecu.resets);
            assertTrue(VeTrimMove.nearZero(rig.ecu.trims));
        });
    }

    /**
     * A session runs over a burned VE that holds the old trims, which are back in the ECU; the check of the owed move,
     * repeated after the run, waits for its answer, and the session has added fuel since it asked.
     */
    private static Rig fuelAddedWhileTheCheckAsks() {
        Rig rig = burnedMove(new Node());
        rig.link();
        rig.pane.refresh();
        rig.frames(boot(1), 0.5);
        rig.pane.refresh();
        rig.pane.start.doClick();
        rig.frames(idling(1), 1.8);
        rig.pane.refresh();
        rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(TRIMS);
        rig.ecu.holdStartRead = true;
        Map<String, Double> lean = VeAutotuneLivePaneTest.gaveUp(mixed());
        int edits = rig.ecu.edits;
        for (int i = 0; i < 80 && (rig.ecu.edits == edits || !rig.pane.debtCheck.busy()); i++) {
            rig.frames(lean, VeAutotunePane.TEST_FRAME_SECONDS);
            rig.pane.refresh();
        }
        assertTrue(rig.pane.liveActive() && rig.pane.debtCheck.busy() && rig.ecu.edits > edits, rig.events.toString());
        return rig;
    }

    /** Runs on until the check asks once more. */
    private static void untilAskedAgain(Rig rig, VeTrimDebtCheck first) {
        Map<String, Double> lean = VeAutotuneLivePaneTest.gaveUp(mixed());
        double from = rig.time;
        while (rig.pane.debtCheck == first && rig.time < from + 2 * VeApplySequence.ANSWER_SECONDS) {
            rig.frames(lean, VeAutotunePane.TEST_FRAME_SECONDS);
            rig.pane.refresh();
        }
        assertNotSame(first, rig.pane.debtCheck, "asked again: " + rig.pane.applyState.getText());
        assertTrue(rig.pane.debtCheck.busy(), rig.pane.debtCheck.message());
    }

    private static void answerCheck(Rig rig) {
        Consumer<double[][][]> answer = rig.ecu.heldStartRead;
        rig.ecu.holdStartRead = false;
        answer.accept(VeApplySequenceTest.FakeEcu.copy(rig.ecu.trims));
    }

    private static void assertOldTrimsCleared(Rig rig, int resets, String what) {
        assertEquals(VeTrimDebt.Check.CLEAR, rig.pane.debtCheck.result(), what + ": " + rig.pane.debtCheck.message());
        assertEquals(resets + 1, rig.ecu.resets, what);
        assertTrue(VeTrimMove.nearZero(rig.ecu.trims), what);
    }

    /**
     * [tag:ve_trim_load] A check that got no answer, or a failed read, asks again on the same connection, in no more
     * than one ask per {@link VeApplySequence#ANSWER_SECONDS}, and judges the VE from before the fuel added meanwhile.
     */
    @Test
    void aCheckThatAsksAgainStillFindsTheOldTrims() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean failedRead : new boolean[]{false, true}) {
                Rig rig = fuelAddedWhileTheCheckAsks();
                int resets = rig.ecu.resets;
                int edits = rig.ecu.edits;
                VeTrimDebtCheck first = rig.pane.debtCheck;
                double from = rig.time;
                if (failedRead) {
                    rig.ecu.heldStartRead.accept(null);
                    assertEquals(VeTrimDebtCheck.Phase.FAILED, first.phase());
                    rig.pane.refresh();
                }
                untilAskedAgain(rig, first);
                String what = "failed read " + failedRead;
                assertTrue(rig.time - from > VeApplySequence.ANSWER_SECONDS - 2, what + " after " + (rig.time - from));
                assertTrue(rig.ecu.edits > edits, what + ": fuel is added meanwhile: " + rig.events);
                answerCheck(rig);
                assertOldTrimsCleared(rig, resets, what);
                assertTrue(rig.pane.liveActive(), what);
            }
        });
    }

    /** [tag:ve_trim_load] Stop while the check waits: its answer, or the one to the next ask, still clears the trims. */
    @Test
    void aCheckThatEndsAfterStopStillFindsTheOldTrims() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean askedAgain : new boolean[]{false, true}) {
                Rig rig = fuelAddedWhileTheCheckAsks();
                int resets = rig.ecu.resets;
                rig.pane.start.doClick();
                assertFalse(rig.pane.liveActive());
                if (askedAgain) {
                    untilAskedAgain(rig, rig.pane.debtCheck);
                }
                answerCheck(rig);
                assertOldTrimsCleared(rig, resets, "asked again " + askedAgain);
            }
        });
    }

    /** [tag:ve_trim_load] The check is asked while a write that adds fuel is on its way: the ECU still held the VE before. */
    @Test
    void aCheckAskedWithAnAdditionOnItsWayFindsTheOldTrims() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = burnedMove(new Node());
            Map<String, Double> lean = VeAutotuneLivePaneTest.gaveUp(mixed());
            lean.put(VeLtftTrims.LOAD_ERROR, 0.0);
            Map<String, Double> idle = idling(1);
            idle.put(VeLtftTrims.LOAD_ERROR, 0.0);
            rig.frames(idle, 0.5);
            rig.pane.refresh();
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            rig.reconnect();
            rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(TRIMS);
            rig.ecu.upload = false;
            int edits = rig.ecu.edits;
            for (int i = 0; i < 80 && rig.ecu.edits == edits; i++) {
                rig.frames(lean, VeAutotunePane.TEST_FRAME_SECONDS);
            }
            assertTrue(rig.ecu.edits > edits && rig.pane.writer.inFlight(), rig.events.toString());
            int resets = rig.ecu.resets;
            rig.ecu.holdStartRead = true;
            rig.pane.refresh();
            assertTrue(rig.pane.debtCheck.busy(), rig.pane.applyState.getText());
            rig.ecu.upload = true;
            rig.ecu.ram = rig.ecu.working.clone();
            rig.frames(lean, VeAutotunePane.TEST_FRAME_SECONDS);
            answerCheck(rig);
            assertOldTrimsCleared(rig, resets, rig.events.toString());
        });
    }

    /** [tag:ve_trim_load] A check answered while the ECU loads its stored trims is asked again as soon as it has them. */
    @Test
    void aCheckAnsweredDuringTheLoadIsAskedAgainAfterIt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = burnedMove(new Node());
            Map<String, Double> loaded = idling(1);
            loaded.put(VeLtftTrims.LOAD_ERROR, 0.0);
            Map<String, Double> loading = new java.util.HashMap<>(loaded);
            loading.put(VeLtftTrims.LOAD_PENDING, 1.0);
            rig.link();
            rig.pane.refresh();
            rig.frames(loaded, 0.3);
            rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(TRIMS);
            rig.ecu.holdStartRead = true;
            rig.pane.refresh();
            VeTrimDebtCheck first = rig.pane.debtCheck;
            assertTrue(first.busy(), first.message());
            rig.frames(loading, 0.3);
            int resets = rig.ecu.resets;
            answerCheck(rig);
            assertEquals(VeTrimDebtCheck.Phase.FAILED, first.phase());
            rig.frames(loading, 0.3);
            rig.pane.refresh();
            assertSame(first, rig.pane.debtCheck, "not while it loads");
            rig.frames(loaded, 0.3);
            rig.pane.refresh();
            assertOldTrimsCleared(rig, resets, "once it has them");
        });
    }

    private static long reads(Rig rig, int from) {
        return rig.events.subList(from, rig.events.size()).stream().filter(e -> e.startsWith("read@")).count();
    }

    /**
     * [tag:ve_trim_load] The trims are read once more after a restart, but not while a check of an owed move is due or
     * waits for its answer: it may clear them.
     */
    @Test
    void theReadAfterARestartWaitsForTheCheckOfAnOwedMove() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = burnedMove(new Node());
            Map<String, Double> loaded = boot(1);
            loaded.put(VeLtftTrims.LOAD_ERROR, 0.0);
            loaded.put(VeLtftTrims.UPTIME, 100.0);
            Map<String, Double> loading = new java.util.HashMap<>(loaded);
            loading.put(VeLtftTrims.LOAD_PENDING, 1.0);
            rig.link();
            rig.pane.refresh();
            rig.frames(loading, 0.5);
            rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(TRIMS);
            int from = rig.events.size();
            rig.frames(loaded, 1);
            assertEquals(0, reads(rig, from), "the check comes first");
            rig.ecu.holdStartRead = true;
            rig.pane.refresh();
            assertTrue(rig.pane.debtCheck.busy(), rig.pane.applyState.getText());
            assertEquals(1, reads(rig, from), "the check's own read");
            // The ECU restarts once more, which only the uptime shows.
            loaded.put(VeLtftTrims.UPTIME, 2.0);
            rig.frames(loaded, 2);
            assertEquals(1, reads(rig, from), "none while the check waits for its answer");
            int resets = rig.ecu.resets;
            answerCheck(rig);
            rig.pane.refresh();
            assertOldTrimsCleared(rig, resets, "the check goes on as before");
            int after = rig.events.size();
            rig.frames(loaded, 5);
            assertEquals(0, reads(rig, after), "read when the check ended, and not again: " + rig.events);
            assertTrue(rig.events.get(after - 1).startsWith("read@"), rig.events.toString());
            assertFalse(rig.pane.whatStartDoesText().contains(VeLiveWindow.TRIMS_UNREAD));
        });
    }

    /** The tuner's own VE is no write of the session: the check judges what the ECU holds then, and leaves the trims. */
    @Test
    void anEditOfTheTunerDuringTheCheckIsJudged() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean stop : new boolean[]{false, true}) {
                for (boolean seen : new boolean[]{false, true}) {
                    Rig rig = fuelAddedWhileTheCheckAsks();
                    int resets = rig.ecu.resets;
                    if (stop) {
                        rig.pane.start.doClick();
                    }
                    Consumer<ConfigurationImage> edit = image -> setRear(image, 3, 4, 51);
                    if (seen) {
                        rig.edit(edit);
                    } else {
                        rig.ecu.edit(edit);
                    }
                    answerCheck(rig);
                    String what = "stop " + stop + " seen " + seen;
                    assertEquals(VeTrimDebt.Check.UNKNOWN, rig.pane.debtCheck.result(), what);
                    assertEquals(resets, rig.ecu.resets, what);
                }
            }
        });
    }

    /** The ECU's answers come between two looks of the refresh timer: the check that ended there is taken in too. */
    @Test
    void aCheckAnsweredBetweenTwoLooksIsTakenIn() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Rig rig = burnedMove(new Node());
            rig.link();
            rig.pane.refresh();
            rig.frames(boot(1), 0.5);
            rig.ecu.holdStartRead = true;
            rig.pane.refresh();
            assertTrue(rig.pane.debtCheck.busy(), rig.pane.applyState.getText());
            rig.ecu.holdStartRead = false;
            rig.ecu.heldStartRead.accept(VeApplySequenceTest.FakeEcu.copy(rig.ecu.trims));
            assertFalse(rig.pane.debtCheck.busy());
            rig.pane.refresh();
            assertEquals(CHECKED_LATER, rig.pane.applyState.getText());
        });
    }

    /**
     * [tag:ve_trim_floor] The check after the run clears the old trims under a running session: no removal counts on the
     * trims read before, and Restore compares with the ones after. Its answers may come between two looks.
     */
    @Test
    void aCheckThatClearsTheTrimsInASessionDropsTheReadBefore() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (boolean slow : new boolean[]{false, true}) {
                Rig rig = burnedMove(new Node());
                Map<String, Double> rich = frame(METRIC, 3000, 70, 0.90, 0.90);
                rich.remove("currentVe");
                rich.remove("ve2value");
                VeAutotuneTestModel.collect(rig.pane, rich, VeAutotuneTestModel.FULL_FRAMES);
                rig.link();
                rig.pane.refresh();
                rig.frames(boot(1), 0.5);
                rig.pane.refresh();
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                int resets = rig.ecu.resets;
                double before = rig.rear(2, 2);
                rig.frames(boot(1), 2);
                assertEquals(before, rig.rear(2, 2), 0, "no removal before the run");
                rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(TRIMS);
                rig.ecu.holdStartRead = slow;
                int from = rig.events.size();
                boolean droppedSeen = false;
                for (int i = 0; i < 60; i++) {
                    rig.frames(idling(1), VeAutotunePane.TEST_FRAME_SECONDS);
                    if (rig.ecu.heldStartRead != null) {
                        Consumer<double[][][]> answer = rig.ecu.heldStartRead;
                        rig.ecu.heldStartRead = null;
                        rig.ecu.holdStartRead = false;
                        answer.accept(VeApplySequenceTest.FakeEcu.copy(rig.ecu.trims));
                        if (!droppedSeen && rig.ecu.resets > resets) {
                            // Until the session's own read after the clear is answered it holds none.
                            droppedSeen = true;
                            rig.ecu.holdStartRead = true;
                            rig.pane.refresh();
                            assertNotNull(rig.ecu.heldStartRead);
                            assertEquals(VeCellProposal.TrimHold.UNREAD,
                                rig.pane.writer.session.proposal(REAR, 2, 2).trimHold);
                        }
                    }
                    rig.pane.refresh();
                }
                assertEquals(resets + 1, rig.ecu.resets, "slow " + slow + ": " + rig.pane.applyState.getText());
                assertEquals(slow, droppedSeen);
                List<String> events = new ArrayList<>(rig.events.subList(from, rig.events.size()));
                String what = "slow " + slow + ": " + events;
                assertTrue(rig.rear(2, 2) < before, what);
                List<String> kinds = new ArrayList<>();
                events.forEach(e -> kinds.add(e.substring(0, e.indexOf('@'))));
                int reset = kinds.indexOf("reset");
                int edit = kinds.indexOf("edit");
                assertFalse(kinds.subList(0, reset).contains("edit"), "no removal before the clear: " + what);
                // The check reads the trims back after its clear, then the session reads them for itself.
                assertTrue(edit > reset, what);
                assertTrue(kinds.subList(reset, edit).stream().filter("read"::equals).count() >= 2, what);
                Map<String, Double> pending = boot(1);
                pending.put(VeLtftTrims.LOAD_PENDING, 1.0);
                rig.frames(pending, 0.3);
                assertFalse(rig.pane.liveActive());
                rig.frames(boot(1), 0.3);
                rig.pane.restore.doClick();
                assertFalse(rig.pane.liveState.getText().contains("Nothing was written"), rig.pane.liveState.getText());
                rig.frames(boot(1), 0.3);
                assertEquals(before, rig.rear(2, 2), 1e-9, rig.pane.liveState.getText());
            }
        });
    }
}
