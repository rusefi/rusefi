package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.RPM_BINS;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Whole sessions through the tab itself, with the limits it takes from settings that hold none: Start, frames through
 * the tab's queue and refresh, the ECU taking each edit 0.3 s later, Stop with its Burn, a second Start, Restore, a hand
 * edit in Tuning and the keep-armed writes. The references hold what {@link VeLiveReferenceTraceTest}'s hold and what
 * only the tab knows: every burn, the marks and the numbers of every cell, the cells changed and the line of what is not
 * burned. No window opens. {@link VeLiveReference} says how to compare and how to record.
 */
class VeLivePaneReferenceTraceTest {
    private static final boolean METRIC = true;
    private static final long T0 = 1_766_300_000_000L;
    private static final double FRAME = 0.04;
    private static final int FRAMES_PER_TICK = 3;
    private static final double UPLOAD = 0.3;

    private interface Ride {
        void run(Session session) throws Exception;
    }

    /** The rig's ECU, writing down every edit, burn and keep-armed write. */
    private static final class TracingEcu extends VeKeepArmedPaneTest.Keeping {
        final List<String> lines;
        final List<double[]> edits = new ArrayList<>();
        double editedAt;
        int burns;
        ConfigurationImage burning;
        Object lastGroup;
        int undoSteps;

        TracingEcu(VeAutotuneLivePaneTest.Rig rig, List<String> lines) {
            super(rig);
            this.lines = lines;
            // The RAM takes an edit later, not at once.
            ecu.upload = false;
        }

        @Override
        public boolean edit(Consumer<ConfigurationImage> edit) {
            return edit(edit, new Object());
        }

        @Override
        public boolean edit(Consumer<ConfigurationImage> edit, Object group) {
            ConfigurationImage before = ecu.working;
            if (group != lastGroup) {
                lastGroup = group;
                undoSteps++;
            }
            int number = ecu.edits + 1;
            boolean done = super.edit(edit, group);
            if (done) {
                editedAt = rig.time;
                for (int t = 0; t < 2; t++) {
                    VeAutotune tune = rig.pane.tunesForUnitTest().get(t);
                    Double[][] old = ConfigurationImageGetterSetter.getArrayValues(tune.ve.field, before);
                    Double[][] now = ConfigurationImageGetterSetter.getArrayValues(tune.ve.field, ecu.working);
                    for (int row = 0; row < old.length; row++) {
                        for (int col = 0; col < old[row].length; col++) {
                            if (!old[row][col].equals(now[row][col])) {
                                edits.add(new double[]{rig.time, t, row, col, old[row][col], now[row][col]});
                                lines.add(VeLiveReference.edit(number, rig.time, t, row, col, old[row][col],
                                    now[row][col]));
                            }
                        }
                    }
                }
            }
            lines.add("edits " + ecu.edits + " taken " + done + " undo steps " + undoSteps);
            return done;
        }

        @Override
        public void burn(Consumer<String> failed) {
            burns++;
            burning = ecu.working.clone();
            lines.add("burn " + burns + " t " + VeLiveReference.number(rig.time) + " tune "
                + Arrays.toString(burning.getContent()));
        }

        @Override
        public boolean burnRunning() {
            return burning != null;
        }

        @Override
        public void keepArmed(int offset, byte[] bytes, BooleanSupplier stillWanted,
                              Consumer<VeKeepArmed.Answer> result) {
            int before = sent.size();
            super.keepArmed(offset, bytes, stillWanted, result);
            lines.add("keep-armed t " + VeLiveReference.number(rig.time) + " offset " + offset + " bytes "
                + Arrays.toString(bytes) + (sent.size() > before ? " sent, same " + same.get(same.size() - 1)
                : " not sent"));
        }
    }

    /** The tab, its ECU and a simple engine whose readings follow the VE the ECU's RAM holds. */
    private static final class Session {
        final VeAutotuneLivePaneTest.Rig rig;
        final TracingEcu ecu;
        final List<String> lines = new ArrayList<>();
        final IniFileModel ini;
        private final ConfigurationImage start;
        private final Random random = new Random(207);
        private final VeLiveReference.Follower follower;
        private String said = "";
        private int readsSeen;
        /** A trim read on the link answers after this many seconds; NaN for at once. */
        double readSeconds = Double.NaN;
        private double readAsked = Double.NaN;
        /** The link is down: no frames come. */
        private boolean linkDown;

        Session(IniFileModel ini, ConfigurationImage image, Node settings, @Nullable double[][][] trims) {
            this.ini = ini;
            start = image.clone();
            rig = new VeAutotuneLivePaneTest.Rig(ini, image, trims == null ? null
                : VeApplySequenceTest.FakeEcu.copy(trims), settings);
            ecuTrims = trims;
            rig.ecu.running = trims != null;
            // The limits are those of a tab whose settings hold none, with the band of this run.
            assertEquals(VeLimits.load(new Node()).withDoneWithin(rig.pane.limits.doneWithinPercent), rig.pane.limits);
            rig.pane.wallClock = () -> Math.round(rig.time * 1000);
            rig.pane.marksClock = () -> T0 + Math.round(rig.time * 1000);
            ecu = new TracingEcu(rig, lines);
            rig.pane.setEcuForUnitTest(ecu);
            rig.pane.refresh();
            lines.add(VeLiveReference.limits(rig.pane.limits));
            follower = new VeLiveReference.Follower(rig.pane.tunesForUnitTest(), lines);
        }

        private double ve(ConfigurationImage image, int table, double rpm, double load) {
            VeAutotune tune = rig.pane.tunesForUnitTest().get(table);
            return TableRebin.lookup(tune.ve.x, tune.ve.y,
                ConfigurationImageGetterSetter.getArrayValues(tune.ve.field, image), rpm, load);
        }

        /** The learned trim the ECU adds to the bank's fuel here, as a fraction; 0 when it has none. */
        private double trim(int bank, double rpm, double load) {
            VeAutotune tune = rig.pane.tunesForUnitTest().get(bank);
            double[][][] trims = ecuTrims;
            return trims == null ? 0
                : TableRebin.lookup(tune.ve.x, tune.ve.y, VeLiveDyno.boxed(trims[bank]), rpm, load);
        }

        /** The trims the ECU runs with, whatever a read of them gives. */
        @Nullable
        double[][][] ecuTrims;

        /** The ECU runs with these trims, and a read gives them. */
        void trims(double rear, double front) {
            ecuTrims = new double[][][]{VeAutotuneTestModel.trims(rear), VeAutotuneTestModel.trims(front)};
            rig.ecu.trims = VeApplySequenceTest.FakeEcu.copy(ecuTrims);
        }

        /** Without a link nothing is read and no frame comes; the engine runs on. */
        void linkLost() {
            say("link lost");
            rig.disconnect();
            linkDown = true;
        }

        void linkBack() {
            say("link back");
            linkDown = false;
            rig.link();
            rig.ecu.connection = new Object();
        }

        /** The rear needs 10 % more fuel than at the beginning, the front 8 % less. */
        void run(double rpm, double load, double seconds) {
            double end = rig.time + seconds;
            while (rig.time < end - 1e-9) {
                for (int i = 0; i < FRAMES_PER_TICK; i++) {
                    rig.time += FRAME;
                    double rear = ve(ecu.ecu.ram, 0, rpm, load);
                    double front = ve(ecu.ecu.ram, 1, rpm, load);
                    double rearTrim = trim(0, rpm, load);
                    double frontTrim = trim(1, rpm, load);
                    Map<String, Double> frame = VeAutotuneTestModel.frame(METRIC, rpm, load,
                        1.10 * ve(start, 0, rpm, load) / (rear * (1 + rearTrim)) * (1 + 0.004 * random.nextGaussian()),
                        0.92 * ve(start, 1, rpm, load) / (front * (1 + frontTrim)) * (1 + 0.004 * random.nextGaussian()));
                    frame.put("currentVe", rear);
                    frame.put("ve2value", front);
                    if (ecuTrims != null) {
                        frame.put("ltftCorrecting", 1.0);
                        frame.put("ltftCorrection1", 100 * rearTrim);
                        frame.put("ltftCorrection2", 100 * frontTrim);
                    }
                    if (!linkDown) {
                        assertTrue(rig.pane.queue.offer(new VeAutotuneFrame(rig.time, frame, false, false)));
                    }
                }
                answerRead();
                if (ecu.ecu.ram != ecu.ecu.working && rig.time - ecu.editedAt >= UPLOAD) {
                    ecu.ecu.ram = ecu.ecu.working;
                }
                rig.pane.refresh();
                rig.pane.tickApply(rig.time);
                follower.tables(rig.time, rig.pane.tunesForUnitTest());
                follower.tick(rig.time, rig.pane.writer);
                for (; readsSeen < rig.ecu.reads; readsSeen++) {
                    lines.add("trims asked t " + VeLiveReference.number(rig.time));
                }
                String now = "tab \"" + rig.pane.liveState.getText() + "\" \"" + rig.pane.burnArea.text() + "\" counts "
                    + Arrays.deepToString(rig.pane.cellCountsForUnitTest());
                if (!now.equals(said)) {
                    said = now;
                    lines.add("t " + VeLiveReference.number(rig.time) + " " + now);
                }
            }
        }

        private void answerRead() {
            rig.ecu.holdReads = !Double.isNaN(readSeconds);
            if (rig.ecu.heldRead == null) {
                readAsked = Double.NaN;
            } else if (Double.isNaN(readAsked)) {
                readAsked = rig.time;
            } else if (!(rig.time - readAsked < readSeconds)) {
                readAsked = Double.NaN;
                rig.ecu.answerHeldRead();
                lines.add("trims answered t " + VeLiveReference.number(rig.time));
            }
        }

        void cell(int row, int col, double seconds) {
            run(RPM_BINS[col], LOAD_BINS_KPA[row], seconds);
        }

        void say(String what) {
            lines.add(what + " t " + VeLiveReference.number(rig.time));
        }

        void start() {
            say("press Start");
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
        }

        void stop() {
            say("press Stop");
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
        }

        void restore() {
            say("press Restore");
            rig.pane.restore.doClick();
        }

        void burnLands() {
            assertNotNull(ecu.burning, "a burn runs");
            say("burn lands");
            ConfigurationImage burned = ecu.burning;
            ecu.burning = null;
            rig.context.publishTuneBurn(burned);
        }

        /** The views whose texts the recordings hold; another view of the table does not change them. */
        private static final VeTableCells.View[] RECORDED_VIEWS = {VeTableCells.View.VE, VeTableCells.View.CHANGE,
            VeTableCells.View.ERROR, VeTableCells.View.DATA};

        List<String> finish() {
            say("end");
            VeAutotunePane pane = rig.pane;
            lines.add("end edits " + ecu.ecu.edits + " undo steps " + ecu.undoSteps + " burns " + ecu.burns
                + " keep-armed " + ecu.sent.size());
            lines.addAll(VeLiveReference.endState(pane.tunesForUnitTest(), pane.writer));
            for (int t = 0; t < 2; t++) {
                VeAutotune tune = pane.tunesForUnitTest().get(t);
                VeCellMemory.Mark[][] touched = pane.marks.cellsForUnitTest(tune.ve.field.getName());
                for (int row = 0; row < tune.ve.y.length; row++) {
                    for (int col = 0; col < tune.ve.x.length; col++) {
                        StringBuilder s = new StringBuilder("end shown " + VeLiveReference.cell(t, row, col));
                        for (VeTableCells.View view : RECORDED_VIEWS) {
                            s.append(' ').append(view.name()).append(" \"")
                                .append(pane.tableView.textForUnitTest(t, view, row, col)).append('"');
                        }
                        for (VeTableCells.Mark mark : VeTableCells.Mark.values()) {
                            if (pane.tableView.cells().tables[t].has(row, col, mark)) {
                                s.append(' ').append(mark.name());
                            }
                        }
                        if (touched[row][col] != null) {
                            s.append(" kept mark ").append(VeLiveReference.number(touched[row][col].value))
                                .append(" at ").append(touched[row][col].writtenAt - T0).append(" ms");
                        }
                        lines.add(s.toString());
                    }
                }
            }
            lines.add("end ram " + Arrays.toString(ecu.ecu.ram.getContent()));
            lines.add("end tune " + Arrays.toString(ecu.ecu.working.getContent()));
            return lines;
        }

        boolean touched(int table, int row, int col) {
            String field = rig.pane.tunesForUnitTest().get(table).ve.field.getName();
            return rig.pane.marks.cellsForUnitTest(field)[row][col] != null;
        }
    }

    /**
     * The settings of a tab that never stored a limit: what the tab reads from empty settings, stored as its own, as the
     * rig puts other limits into settings that hold none.
     */
    private static Node settings(double band) {
        Node settings = new Node();
        VeLimits limits = VeLimits.load(new Node());
        (band == limits.doneWithinPercent ? limits : limits.withDoneWithin(band)).save(settings);
        return settings;
    }

    private static List<String> trace(IniFileModel ini, ConfigurationImage image, double band,
                                      @Nullable double[][][] trims, Ride ride) throws Exception {
        List<String> lines = new ArrayList<>();
        Throwable[] thrown = new Throwable[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                Session session = new Session(ini, image, settings(band), trims);
                ride.run(session);
                lines.addAll(session.finish());
            } catch (Throwable e) {
                thrown[0] = e;
            }
        });
        if (thrown[0] instanceof Error) {
            throw (Error) thrown[0];
        }
        if (thrown[0] != null) {
            throw (Exception) thrown[0];
        }
        return lines;
    }

    private static void scenario(String name, IniFileModel ini, ConfigurationImage image, Ride ride)
            throws Exception, IOException {
        scenario(name, ini, image, null, ride);
    }

    private static void scenario(String name, IniFileModel ini, ConfigurationImage image,
                                 @Nullable double[][][] trims, Ride ride) throws Exception, IOException {
        VeLiveReference.check(name + "-band-2", trace(ini, image, VeLimits.DEFAULT_DONE_WITHIN_PERCENT, trims, ride));
        VeLiveReference.check(name + "-band-5", trace(ini, image, VeLiveReferenceTraceTest.WIDE_BAND, trims, ride));
        VeLiveReference.failWhenRecording();
    }

    private static void scenario(String name, Ride ride) throws Exception, IniParsingException {
        scenario(name, VeAutotuneTestModel.ini(), VeAutotuneTestModel.shapedVe(VeAutotuneTestModel.image(METRIC)),
            ride);
    }

    /** A tune whose ECU adds its learned trims to the fuel, running with these trims in every cell. */
    private static void trimmed(String name, double rear, double front, Ride ride) throws Exception, IniParsingException {
        scenario(name, VeAutotuneTestModel.ini(), VeAutotuneTestModel.ltftCorrecting(
            VeAutotuneTestModel.shapedVe(VeAutotuneTestModel.image(METRIC))),
            new double[][][]{VeAutotuneTestModel.trims(rear), VeAutotuneTestModel.trims(front)}, ride);
    }

    /** A tab over empty settings takes the same limits as the sessions here, and hands them to its tables. */
    @Test
    void theSessionsRunTheLimitsATabWithEmptySettingsTakes() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Session session = new Session(ini, VeAutotuneTestModel.image(METRIC),
                settings(VeLimits.DEFAULT_DONE_WITHIN_PERCENT), null);
            VeAutotunePane fresh = new VeAutotunePane(session.rig.context, new Node());
            assertEquals(VeLimits.DEFAULTS, fresh.limits);
            assertEquals(fresh.limits, session.rig.pane.limits);
            for (VeAutotune tune : session.rig.pane.tunesForUnitTest()) {
                assertEquals(fresh.limits, tune.limits());
            }
            session.run(2000, 50, 1);
            session.start();
            assertEquals(fresh.limits, session.rig.pane.writer.session.limits);
        });
    }

    @Test
    void startAWalkAndStopWithItsBurn() throws Exception, IniParsingException {
        scenario("pane-start-stop-burn", session -> {
            session.cell(1, 1, 2);
            session.start();
            session.cell(1, 1, 5);
            session.cell(1, 3, 5);
            session.run(3400, 58, 5);
            session.cell(3, 2, 5);
            assertEquals(0, session.ecu.burns, "nothing burns before Stop");
            session.stop();
            session.cell(3, 2, 1);
            assertEquals(1, session.ecu.burns, "Stop burns once");
            session.burnLands();
            session.cell(3, 2, 2);
            assertTrue(session.touched(0, 1, 1) && session.touched(1, 1, 1), "the written cells are marked");
        });
    }

    @Test
    void aSecondStartInTheSameRun() throws Exception, IniParsingException {
        scenario("pane-second-start", session -> {
            session.cell(1, 1, 2);
            session.start();
            session.cell(1, 1, 5);
            session.stop();
            session.cell(1, 2, 1);
            session.burnLands();
            session.cell(1, 2, 3);
            int edits = session.ecu.edits.size();
            session.start();
            session.cell(1, 2, 5);
            session.cell(2, 2, 5);
            assertTrue(session.ecu.edits.size() > edits, "the second session writes");
            session.stop();
            session.cell(2, 2, 1);
            assertEquals(2, session.ecu.burns);
            session.burnLands();
            session.cell(2, 2, 1);
        });
    }

    @Test
    void restoreStartingVeLiveAndAfterStop() throws Exception, IniParsingException {
        scenario("pane-restore", session -> {
            session.cell(1, 1, 2);
            session.start();
            session.cell(1, 1, 5);
            session.run(2400, 58, 5);
            session.restore();
            session.cell(1, 1, 2);
            assertFalse(session.rig.pane.liveActive());
            assertEquals(0, session.ecu.burns, "Restore of a live session burns nothing");
            session.start();
            session.cell(1, 2, 5);
            session.stop();
            session.cell(1, 2, 1);
            session.burnLands();
            session.restore();
            session.cell(1, 2, 2);
            assertEquals(2, session.ecu.burns, "Restore after Stop burns the VE brought back");
            session.burnLands();
            session.cell(1, 2, 1);
        });
    }

    @Test
    void aHandEditInTuningInTheMiddleOfASession() throws Exception, IniParsingException {
        scenario("pane-hand-edit", session -> {
            session.cell(1, 1, 2);
            session.start();
            session.cell(1, 1, 5);
            session.cell(1, 2, 5);
            session.say("hand edit");
            List<VeAutotune> tunes = session.rig.pane.tunesForUnitTest();
            assertTrue(session.ecu.edit(image -> {
                tunes.get(0).writeVe(image, 1, 2, tunes.get(0).ve.values[1][2] - 4);
                tunes.get(1).writeVe(image, 2, 3, tunes.get(1).ve.values[2][3] + 4);
            }));
            session.cell(1, 2, 7);
            session.cell(2, 3, 5);
            assertTrue(session.rig.pane.liveActive(), "live tuning goes on");
            assertTrue(session.rig.pane.writer.session.handEdited(0, 1, 2));
            assertTrue(session.rig.pane.writer.session.handEdited(1, 2, 3));
        });
    }

    @Test
    void keepArmedWritesDuringALongQuietHold() throws Exception, IniParsingException {
        ConfigurationImage image = VeAutotuneTestModel.suspendSettings(
            VeAutotuneTestModel.shapedVe(VeAutotuneTestModel.image(METRIC)), true, true, true, 0, false);
        scenario("pane-keep-armed", VeAutotuneTestModel.suspendSettingsIni(), image, session -> {
            session.cell(1, 1, 2);
            session.start();
            session.cell(1, 1, 25);
            assertTrue(session.ecu.sent.size() >= 3, "keep-armed writes: " + session.ecu.sent.size());
            assertFalse(session.ecu.same.contains(false), "with the bytes the ECU holds");
            session.stop();
            session.cell(1, 1, 2);
            session.burnLands();
        });
    }

    /** The session goes on over a setting that clears the data, with the tables read again and its VE of Start kept. */
    @Test
    void aSettingThatClearsTheDataInTheMiddleOfASession() throws Exception, IniParsingException {
        scenario("pane-setting-change", session -> {
            session.cell(1, 1, 2);
            session.start();
            session.cell(1, 1, 5);
            VeLiveWriter writer = session.rig.pane.writer;
            VeAutotune before = session.rig.pane.tunesForUnitTest().get(0);
            session.say("setting changes");
            assertTrue(session.ecu.edit(VeAutotuneLivePaneTest::otherTargetLoad));
            session.cell(1, 1, 5);
            assertNotSame(before, session.rig.pane.tunesForUnitTest().get(0), "the tables were read again");
            assertSame(writer, session.rig.pane.writer);
            assertTrue(session.rig.pane.liveActive(), "live tuning goes on");
            int edits = session.ecu.edits.size();
            session.cell(2, 3, 6);
            assertTrue(session.ecu.edits.size() > edits, "and writes");
            // Again, with a write of the session on its way to the ECU.
            double end = session.rig.time + 20;
            while (!writer.inFlight()) {
                assertTrue(session.rig.time < end, "a write goes out");
                session.cell(1, 3, 0.1);
            }
            session.say("setting changes back");
            assertTrue(session.ecu.edit(image -> image.getContent()[139] &= ~3));
            session.cell(1, 3, 6);
            assertTrue(session.rig.pane.liveActive(), "live tuning goes on");
            session.restore();
            session.cell(1, 3, 2);
            assertEquals(VeLiveWriter.State.RESTORED, writer.state());
        });
    }

    /**
     * The session counts the ECU's trims: the front reads rich and loses fuel only after a read. After a new link the
     * ECU has other trims, so no more fuel comes out; Stop and Restore as always.
     */
    @Test
    void learnedTrimsThatChangeWithANewLink() throws Exception, IniParsingException {
        trimmed("pane-trims-changed", 0.02, 0.03, session -> {
            session.cell(1, 1, 2);
            session.start();
            session.cell(1, 1, 6);
            session.cell(1, 2, 6);
            assertTrue(session.ecu.edits.stream().anyMatch(e -> e[1] == 1 && e[5] < e[4]), "fuel comes out");
            VeLiveSession live = session.rig.pane.writer.session;
            assertNull(live.removalStop(1));
            session.linkLost();
            session.cell(1, 2, 1);
            session.trims(-0.04, 0.09);
            session.linkBack();
            session.cell(1, 2, 2);
            assertNotNull(live.removalStop(0), "other trims end the removals");
            assertNotNull(live.removalStop(1), "other trims end the removals");
            int edits = session.ecu.edits.size();
            session.cell(2, 2, 8);
            assertTrue(session.rig.pane.liveActive(), "live tuning goes on");
            List<double[]> later = session.ecu.edits.subList(edits, session.ecu.edits.size());
            assertFalse(later.isEmpty(), "fuel is still added");
            assertTrue(later.stream().allMatch(e -> e[5] > e[4]), "none is taken out");
            session.stop();
            session.cell(2, 2, 1);
            session.burnLands();
            session.restore();
            session.cell(2, 2, 2);
            assertTrue(live.holdsStart(session.ecu.ecu.ram), "the starting VE is back");
            session.burnLands();
            session.cell(2, 2, 1);
        });
    }

    /**
     * As after a Start that moved these trims into the VE, and the ECU holds them again: Restore writes the VE from
     * before the move, with a hand edit's fuel kept.
     */
    @Test
    void restoreOfTheVeWithoutTheMovedTrims() throws Exception, IniParsingException {
        trimmed("pane-restore-trim-free", 0.04, 0.02, session -> {
            session.cell(1, 1, 2);
            session.start();
            List<VeAutotune> tunes = session.rig.pane.tunesForUnitTest();
            ConfigurationImage free = session.ecu.ecu.working.clone();
            for (int t = 0; t < 2; t++) {
                for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                    for (int col = 0; col < RPM_BINS.length; col++) {
                        tunes.get(t).writeVe(free, row, col, tunes.get(t).ve.values[row][col]
                            / (1 + session.ecuTrims[t][row][col]));
                    }
                }
            }
            VeLiveSession live = session.rig.pane.writer.session;
            session.rig.pane.trimFreeStartForUnitTest(live.veBytes(free),
                VeApplySequenceTest.FakeEcu.copy(session.ecuTrims));
            session.cell(1, 1, 5);
            session.cell(1, 2, 4);
            session.say("hand edit");
            assertTrue(session.ecu.edit(image -> tunes.get(0).writeVe(image, 3, 4, 70)));
            session.cell(1, 2, 2);
            session.restore();
            session.cell(1, 2, 2);
            assertEquals(VeLiveWriter.State.RESTORED, session.rig.pane.writer.state());
            byte[] expected = live.veBytes(free)[1];
            assertArrayEquals(expected, live.veBytes(session.ecu.ecu.ram)[1], "the front's VE from before the move");
        });
    }

    /** Both tables rich in turn: reads that come late, fail, or do not fit the front table's bank, then good ones. */
    @Test
    void trimReadsThatComeLateFailOrDoNotFit() throws Exception, IniParsingException {
        trimmed("pane-trims-unread", 0.01, 0.02, session -> {
            session.cell(1, 1, 2);
            session.start();
            session.say("reads come late");
            session.readSeconds = VeLiveSession.TRIM_DECIDE_SECONDS + 0.2;
            session.cell(2, 1, 8);
            assertTrue(session.ecu.edits.stream().noneMatch(e -> e[1] == 1 && e[2] == 2), "a late read is none");
            session.say("reads fail");
            session.readSeconds = Double.NaN;
            session.rig.ecu.readWorks = false;
            session.cell(2, 1, 5);
            assertTrue(session.ecu.edits.stream().noneMatch(e -> e[1] == 1 && e[2] == 2), "nor is a failed one");
            session.say("reads hold one bank");
            session.rig.ecu.readWorks = true;
            session.rig.ecu.trims = new double[][][]{VeAutotuneTestModel.trims(0.01)};
            session.cell(2, 1, 6);
            assertTrue(session.rig.pane.writer.session.trimsMismatch(1), "the front's bank is missing");
            assertTrue(session.ecu.edits.stream().noneMatch(e -> e[1] == 1 && e[2] == 2), "nor is one that misses it");
            session.say("reads are good");
            session.trims(0.01, 0.02);
            session.cell(2, 1, 8);
            assertTrue(session.ecu.edits.stream().anyMatch(e -> e[1] == 1 && e[2] == 2 && e[5] < e[4]), "fuel comes out");
            session.stop();
            session.cell(2, 1, 1);
            session.burnLands();
        });
    }

    /** The VE runs on another load than the ECU's trims: the tab says so to the session and reads none. */
    @Test
    void trimsThatBelongToAnotherLoad() throws Exception, IniParsingException {
        ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(
            VeAutotuneTestModel.shapedVe(VeAutotuneTestModel.image(METRIC)));
        // veOverrideMode: TPS, while the trims stay on speed density's MAP.
        image.getContent()[138] = 2;
        scenario("pane-trims-other-load", VeAutotuneTestModel.ini(), image,
            new double[][][]{VeAutotuneTestModel.trims(0.02), VeAutotuneTestModel.trims(-0.03)}, session -> {
                session.cell(1, 1, 2);
                session.start();
                VeLiveSession live = session.rig.pane.writer.session;
                assertTrue(live.trimsOnOtherLoad(0) && live.trimsOnOtherLoad(1));
                session.cell(1, 1, 6);
                session.cell(2, 2, 6);
                assertFalse(session.ecu.edits.isEmpty());
                session.stop();
                session.cell(2, 2, 1);
                session.burnLands();
            });
    }
}
