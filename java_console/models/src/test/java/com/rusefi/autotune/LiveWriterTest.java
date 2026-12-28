package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.rusefi.autotune.AutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.autotune.AutotuneTestModel.RPM_BINS;
import static org.junit.jupiter.api.Assertions.*;

/** Every reason live writing stops or pauses, and what happens after it. */
class LiveWriterTest {
    private static final LiveDyno.Truth LEAN = (c, rpm, load) -> 1.10;

    /** A session that is writing a lean cell, with the first write confirmed. */
    private static LiveDyno writing() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(11, LEAN, 0.3);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.startLive();
        while (dyno.session.writes == 0) {
            dyno.run(LiveDyno.hold(1, 1), 0.1);
        }
        // 10 % lean needs two more steps of 5 % or less.
        assertEquals(1, dyno.session.writes);
        return dyno;
    }

    @Test
    void aLostConnectionPausesAndWritingGoesOnWhenTheEcuIsBack() throws IniParsingException {
        LiveDyno dyno = writing();
        Object before = dyno.ecu.connection;
        dyno.ecu.connection = null;
        int edits = dyno.ecu.edits;
        dyno.run(LiveDyno.hold(1, 1), 3);
        assertEquals(LiveWriter.State.PAUSED, dyno.writer.state());
        assertTrue(dyno.writer.message().startsWith("The connection to the ECU was lost."), dyno.writer.message());
        assertEquals(edits, dyno.ecu.edits);
        // Back on another connection, still running the tune from here: writing goes on by itself.
        dyno.ecu.connection = new Object();
        assertNotSame(before, dyno.ecu.connection);
        dyno.run(LiveDyno.hold(1, 1), 6);
        assertTrue(dyno.ecu.edits > edits);
        assertTrue(dyno.writer.active());
    }

    @Test
    void anEcuThatRestartedWithOtherRamStaysPaused() throws IniParsingException {
        LiveDyno dyno = writing();
        dyno.ecu.connection = null;
        dyno.run(LiveDyno.hold(1, 1), 1);
        // The ECU restarted with its burned tune: RAM holds the VE from before the session.
        dyno.ecu.ram = dyno.start.clone();
        dyno.ecu.connection = new Object();
        int edits = dyno.ecu.edits;
        dyno.run(LiveDyno.hold(1, 1), 5);
        assertEquals(LiveWriter.State.PAUSED, dyno.writer.state());
        assertTrue(dyno.writer.message().contains("it may have restarted"), dyno.writer.message());
        assertEquals(edits, dyno.ecu.edits);
        // Once Tuning sends the working tune again, writing goes on.
        dyno.ecu.ram = dyno.ecu.working.clone();
        dyno.run(LiveDyno.hold(1, 1), 1);
        assertNotEquals(LiveWriter.State.PAUSED, dyno.writer.state());
    }

    @Test
    void anEditOfTheVeStopsWriting() throws IniParsingException {
        LiveDyno dyno = writing();
        ConfigurationImage edited = dyno.ecu.working.clone();
        dyno.tunes.get(1).writeVe(edited, 3, 4, 70);
        dyno.ecu.working = edited;
        int edits = dyno.ecu.edits;
        dyno.run(LiveDyno.hold(1, 1), 4);
        assertEquals(LiveWriter.State.STOPPED, dyno.writer.state());
        assertTrue(dyno.writer.message().contains("changed outside live tuning"), dyno.writer.message());
        assertEquals(edits, dyno.ecu.edits);
    }

    @Test
    void undoOfTheSessionStopsWriting() throws IniParsingException {
        LiveDyno dyno = writing();
        dyno.ecu.working = dyno.start.clone();
        dyno.run(LiveDyno.hold(1, 1), 1);
        assertEquals(LiveWriter.State.STOPPED, dyno.writer.state());
        assertEquals("Live tuning stopped: Undo brought the starting VE back.", dyno.writer.message());
    }

    /**
     * The pane hands the writer a VE edited in Tuning ({@link LiveWriter#tookEdit}): the writer takes it as what the
     * ECU holds from now on and writes on.
     */
    @Test
    void anEditOfTheVeBecomesExpected() throws IniParsingException {
        LiveDyno dyno = writing();
        dyno.ecu.edit(edited -> dyno.tunes.get(1).writeVe(edited, 3, 4, 70));
        dyno.writer.tookEdit(dyno.ecu.working);
        int edits = dyno.ecu.edits;
        dyno.run(LiveDyno.hold(1, 1), 4);
        assertTrue(dyno.writer.active(), dyno.writer.message());
        assertTrue(dyno.ecu.edits > edits, "the lean cell is still written");
        assertEquals(70, com.opensr5.ConfigurationImageGetterSetter.getArrayValues(dyno.tunes.get(1).ve.field,
            dyno.ecu.ram)[3][4], 1e-9, "the operator's value stays");
    }

    /** An edit that comes while a live write is on its way: the ECU's RAM then holds both, and that confirms it. */
    @Test
    void anEditOfTheVeWithAWriteInFlightIsConfirmed() throws IniParsingException {
        LiveDyno dyno = writing();
        int writes = dyno.session.writes;
        while (!dyno.writer.inFlight()) {
            dyno.run(LiveDyno.hold(1, 1), 0.05);
        }
        dyno.ecu.edit(edited -> dyno.tunes.get(1).writeVe(edited, 3, 4, 70));
        dyno.writer.tookEdit(dyno.ecu.working);
        dyno.run(LiveDyno.hold(1, 1), LiveWriter.CONFIRM_SECONDS + 1);
        assertTrue(dyno.writer.active(), dyno.writer.message());
        assertTrue(dyno.session.writes > writes, "the write in flight was confirmed");
    }

    @Test
    void manualWriteModePauses() throws IniParsingException {
        LiveDyno dyno = writing();
        dyno.ecu.manual = true;
        int edits = dyno.ecu.edits;
        dyno.run(LiveDyno.hold(1, 1), 3);
        assertEquals(LiveWriter.State.PAUSED, dyno.writer.state());
        assertEquals("Paused: Tuning is in Manual write mode. Switch it back to Auto to go on.", dyno.writer.message());
        assertEquals(edits, dyno.ecu.edits);
        assertTrue(dyno.writer.active());
        dyno.ecu.manual = false;
        dyno.run(LiveDyno.hold(1, 1), 4);
        assertTrue(dyno.ecu.edits > edits, "writing goes on in Auto");
        assertTrue(dyno.writer.active());
    }

    @Test
    void tuningThatTakesNoEditsStopsWriting() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(12, LEAN, 0.3);
        dyno.ecu.editsAllowed = false;
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.startLive();
        dyno.run(LiveDyno.hold(1, 1), 4);
        assertEquals(LiveWriter.State.STOPPED, dyno.writer.state());
        assertTrue(dyno.writer.message().contains("takes no edits"));
    }

    @Test
    void aWriteNotConfirmedInTenSecondsStopsWriting() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(13, LEAN, 0.3);
        dyno.ecu.lose = true;
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.startLive();
        dyno.run(LiveDyno.hold(1, 1), 5);
        assertEquals(LiveWriter.State.UPLOADING, dyno.writer.state());
        assertEquals(1, dyno.ecu.edits, "one write in flight at a time");
        dyno.run(LiveDyno.hold(1, 1), LiveWriter.CONFIRM_SECONDS);
        assertEquals(LiveWriter.State.STOPPED, dyno.writer.state());
        assertTrue(dyno.writer.message().contains("did not take the last change within 10 s"));
        assertEquals(1, dyno.ecu.edits);
    }

    @Test
    void writesAreAtLeastASecondApart() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(14, (c, rpm, load) -> 1.10, 0.05);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.startLive();
        double[] last = {Double.NEGATIVE_INFINITY};
        int[] edits = {0};
        for (int i = 0; i < 300; i++) {
            dyno.run(LiveDyno.hold(1, 1), 0.1);
            if (dyno.ecu.edits != edits[0]) {
                assertTrue(dyno.time - last[0] >= LiveWriter.WRITE_INTERVAL - 0.11, "at " + dyno.time);
                last[0] = dyno.time;
                edits[0] = dyno.ecu.edits;
            }
        }
        assertTrue(edits[0] >= 2);
    }

    /**
     * [tag:ve_hold_average] Without the averaged hold (the setting off) a write on its way keeps nothing waiting for
     * it: fuel that becomes due during a long upload is decided afresh by the next decision after the ECU holds it,
     * and the writes stay at least {@link LiveWriter#WRITE_INTERVAL} apart, as before the averaged hold existed.
     */
    @Test
    void withoutTheAveragedHoldNothingWaitsForAnUpload() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(15, LEAN, 2);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.tunes.get(0).setLocked(1, 1, true);
        dyno.startLive();
        for (Autotune tune : dyno.tunes) {
            assertFalse(tune.averageHold);
        }
        while (!dyno.writer.inFlight() && dyno.time < 20) {
            dyno.run(LiveDyno.hold(1, 1), LiveDyno.TICK);
        }
        assertTrue(dyno.writer.inFlight());
        dyno.tunes.get(0).setLocked(1, 1, false);
        assertTrue(dyno.session.proposal(0, 1, 1).newVe > dyno.tunes.get(0).ve.values[1][1],
            "the rear's cell asks for fuel during the upload");
        double last = dyno.time;
        int edits = dyno.ecu.edits;
        int inFlightTicks = 0;
        boolean rear = false;
        for (int i = 0; i < 150; i++) {
            dyno.run(LiveDyno.hold(1, 1), LiveDyno.TICK);
            assertNull(dyno.writer.waitingForUnitTest(), "at " + dyno.time);
            inFlightTicks += dyno.writer.inFlight() ? 1 : 0;
            if (dyno.ecu.edits != edits) {
                assertTrue(dyno.time - last >= LiveWriter.WRITE_INTERVAL - 0.11, "at " + dyno.time);
                last = dyno.time;
                edits = dyno.ecu.edits;
                rear |= dyno.session.lastSentForUnitTest.changes.stream().anyMatch(c -> c.table == 0);
            }
        }
        assertTrue(inFlightTicks > 20, "uploads took " + inFlightTicks + " ticks");
        assertTrue(rear, "the rear's cell got its fuel");
    }

    /**
     * [tag:ve_trim_floor] Without the averaged hold (the setting off) a fuel addition that is due counts as a richer
     * write due also while it must still wait out {@link LiveWriter#WRITE_INTERVAL} after the last write, so that no
     * trim read and no trim clear goes out ahead of it, as before the averaged hold existed.
     */
    @Test
    void withoutTheAveragedHoldAnAdditionWaitingOutTheSecondKeepsTheLinkForItself() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(15, LEAN, 0.3);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.tunes.get(0).setLocked(1, 1, true);
        dyno.startLive();
        while (!dyno.writer.inFlight() && dyno.time < 20) {
            dyno.run(LiveDyno.hold(1, 1), LiveDyno.TICK);
        }
        assertTrue(dyno.writer.inFlight());
        double sentAt = dyno.time;
        int edits = dyno.ecu.edits;
        while (dyno.writer.inFlight()) {
            dyno.run(LiveDyno.hold(1, 1), LiveDyno.TICK);
        }
        assertTrue(dyno.time - sentAt < LiveWriter.WRITE_INTERVAL - 0.3, "confirmed at " + (dyno.time - sentAt));
        dyno.tunes.get(0).setLocked(1, 1, false);
        assertNotNull(dyno.session.adding(dyno.engine.judgedTime, null, false), "the rear's cell is due for fuel");
        assertTrue(dyno.writer.richerDue(dyno.time, dyno.engine.judgedTime));
        assertTrue(dyno.uploadWaits(), "a trim read gives way");
        dyno.run(LiveDyno.hold(1, 1), LiveDyno.TICK);
        assertEquals(edits, dyno.ecu.edits, "the addition still waits out the second");
        assertTrue(dyno.time - sentAt < LiveWriter.WRITE_INTERVAL);
        assertTrue(dyno.writer.richerDue(dyno.time, dyno.engine.judgedTime));
    }

    /** [tag:ve_hold_average] Every table counts the averaged hold, through the test seam. */
    private static void averaging(LiveDyno dyno) {
        for (Autotune tune : dyno.tunes) {
            tune.averageHold = true;
        }
    }

    /**
     * Once the tables keep their own pace (after the first write only an averaged hold made due), fuel added to one
     * cylinder's table does not wait out {@link LiveWriter#WRITE_INTERVAL} after a write that added fuel to the other
     * one (only for the confirmation in flight); a table's own additions stay a second apart.
     */
    @Test
    void fuelForOneTableDoesNotWaitForAWriteToTheOther() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(16, LEAN, 0.05);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.tunes.get(0).setLocked(1, 1, true);
        averaging(dyno);
        dyno.startLive();
        dyno.writer.apartForUnitTest();
        List<List<Double>> writes = java.util.Arrays.asList(new java.util.ArrayList<>(), new java.util.ArrayList<>());
        dyno.onWrite = w -> {
            assertTrue(w[5] > w[4], "only fuel is added");
            writes.get((int) w[1]).add(w[0]);
        };
        while (writes.get(1).isEmpty()) {
            dyno.run(LiveDyno.hold(1, 1), 0.1);
        }
        double front = writes.get(1).get(0);
        dyno.run(LiveDyno.hold(1, 1), 0.2);
        assertTrue(writes.get(0).isEmpty());
        dyno.tunes.get(0).setLocked(1, 1, false);
        dyno.run(LiveDyno.hold(1, 1), 0.5);
        assertFalse(writes.get(0).isEmpty(), "the rear cell is written");
        double rear = writes.get(0).get(0);
        assertTrue(rear - front < LiveWriter.WRITE_INTERVAL - 0.2, "rear " + rear + " after front " + front);
        dyno.run(LiveDyno.hold(1, 1), 10);
        for (List<Double> table : writes) {
            for (int i = 1; i < table.size(); i++) {
                assertTrue(table.get(i) - table.get(i - 1) >= LiveWriter.WRITE_INTERVAL - 0.11, "at " + table);
            }
        }
    }

    /**
     * Once the tables keep their own pace, fuel added to the two tables in turn, each write less than
     * {@link LiveWriter#WRITE_INTERVAL} after the other table's, does not hold up the rest of the session's
     * decisions: a cell that reads rich, whose removal became due while the additions went on, goes out within two
     * intervals.
     */
    @Test
    void additionsToBothTablesInTurnLetARemovalThrough() throws IniParsingException {
        // Both cylinders lean at 2000 rpm / 50 kPa, rich at 4000 rpm / 70 kPa, which was ridden before Start.
        LiveDyno dyno = new LiveDyno(17, (c, rpm, load) -> rpm > 3500 ? 0.92 : 1.25, 0.05);
        double[] percents = AutotuneTestModel.TEST_LIMITS.percents();
        percents[Limits.Setting.STEP.ordinal()] = 1;
        percents[Limits.Setting.SESSION.ordinal()] = 50;
        dyno.limit(AutotuneTestModel.TEST_LIMITS.withPercents(percents));
        dyno.pollHz = 25;
        dyno.run(LiveDyno.hold(2, 3), 3);
        dyno.run(LiveDyno.hold(1, 1), 2);
        for (Autotune tune : dyno.tunes) {
            tune.setLocked(2, 3, true);
        }
        dyno.tunes.get(1).setLocked(1, 1, true);
        averaging(dyno);
        dyno.startLive();
        dyno.writer.apartForUnitTest();
        List<double[]> writes = new java.util.ArrayList<>();
        dyno.onWrite = writes::add;
        while (writes.isEmpty() && dyno.time < 30) {
            dyno.run(LiveDyno.hold(1, 1), 0.05);
        }
        assertFalse(writes.isEmpty(), "the rear cell gets fuel");
        dyno.run(LiveDyno.hold(1, 1), 0.8);
        dyno.tunes.get(1).setLocked(1, 1, false);
        dyno.run(LiveDyno.hold(1, 1), 6);
        // The additions came in turn, closer together than one interval.
        double from = dyno.time - 4;
        double last = Double.NaN;
        double widest = 0;
        int count = 0;
        for (double[] w : writes) {
            assertTrue(w[5] > w[4], "only fuel is added at 2000 rpm");
            if (w[0] >= from) {
                widest = Double.isNaN(last) || w[0] == last ? widest : Math.max(widest, w[0] - last);
                last = w[0];
                count++;
            }
        }
        StringBuilder seen = new StringBuilder();
        for (double[] w : writes) {
            seen.append(String.format(java.util.Locale.ROOT, " %.2f:%d/%d/%d%+.1f", w[0], (int) w[1], (int) w[2],
                (int) w[3], w[5] - w[4]));
        }
        assertTrue(count >= 4 && widest < LiveWriter.WRITE_INTERVAL, count + " writes, widest gap " + widest + seen);
        for (Autotune tune : dyno.tunes) {
            tune.setLocked(2, 3, false);
        }
        double unlocked = dyno.time;
        double removal = Double.NaN;
        while (Double.isNaN(removal) && dyno.time < unlocked + 5) {
            dyno.run(LiveDyno.hold(1, 1), 0.05);
            for (double[] w : writes) {
                if (w[5] < w[4] && (int) w[2] == 2 && (int) w[3] == 3) {
                    removal = w[0];
                    break;
                }
            }
        }
        assertTrue(removal - unlocked <= 2 * LiveWriter.WRITE_INTERVAL + 0.1,
            "the rich cell's removal " + (removal - unlocked) + " s after it became due");
    }

    /**
     * Fuel is taken out of a table only {@link LiveWriter#WRITE_INTERVAL} after the last write of any kind to it,
     * also after one that only added fuel: the frames behind a removal ran that long with the table's newest fuel.
     * Here both cylinders take 1 % steps of fuel at a held lean cell, and a rich cell ridden before Start becomes due
     * when it is unlocked, between two of those additions.
     */
    @Test
    void aRemovalComesASecondAfterAnyWriteToItsTable() throws IniParsingException {
        for (boolean apart : new boolean[]{false, true}) {
            for (double unlockAfter = 0; unlockAfter < 1; unlockAfter += 0.25) {
                LiveDyno dyno = new LiveDyno(17, (c, rpm, load) -> rpm > 3500 ? 0.92 : 1.25, 0.05);
                double[] percents = AutotuneTestModel.TEST_LIMITS.percents();
                percents[Limits.Setting.STEP.ordinal()] = 1;
                percents[Limits.Setting.SESSION.ordinal()] = 50;
                dyno.limit(AutotuneTestModel.TEST_LIMITS.withPercents(percents));
                dyno.pollHz = 25;
                dyno.run(LiveDyno.hold(2, 3), 3);
                dyno.run(LiveDyno.hold(1, 1), 2);
                for (Autotune tune : dyno.tunes) {
                    tune.setLocked(2, 3, true);
                }
                averaging(dyno);
                dyno.startLive();
                if (apart) {
                    dyno.writer.apartForUnitTest();
                }
                List<double[]> writes = new java.util.ArrayList<>();
                dyno.onWrite = writes::add;
                dyno.run(LiveDyno.hold(1, 1), 4);
                double last = writes.isEmpty() ? dyno.time : writes.get(writes.size() - 1)[0];
                while (dyno.time < last + unlockAfter) {
                    dyno.run(LiveDyno.hold(1, 1), 0.05);
                }
                for (Autotune tune : dyno.tunes) {
                    tune.setLocked(2, 3, false);
                }
                dyno.run(LiveDyno.hold(1, 1), 4);
                int removals = 0;
                for (double[] w : writes) {
                    if (w[5] < w[4]) {
                        removals++;
                        for (double[] before : writes) {
                            if (before[1] == w[1] && before[0] < w[0]) {
                                assertTrue(w[0] - before[0] >= LiveWriter.WRITE_INTERVAL - 1e-9, "apart " + apart
                                    + ": a removal at " + w[0] + " after a write to table " + (int) w[1] + " at "
                                    + before[0]);
                            }
                        }
                    }
                }
                assertTrue(removals > 0, "apart " + apart + ": fuel comes out of the rich cell");
            }
        }
    }

    /**
     * A write to the front that takes two seconds to reach the ECU, with fuel for the rear, whose cell was locked
     * until it went out, waiting for it.
     */
    private static LiveDyno additionsWaiting() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(15, LEAN, 2);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.tunes.get(0).setLocked(1, 1, true);
        averaging(dyno);
        dyno.startLive();
        dyno.writer.apartForUnitTest();
        while (!dyno.writer.inFlight() && dyno.time < 20) {
            dyno.run(LiveDyno.hold(1, 1), LiveDyno.TICK);
        }
        dyno.tunes.get(0).setLocked(1, 1, false);
        while (dyno.writer.waitingForUnitTest() == null && dyno.time < 20) {
            dyno.run(LiveDyno.hold(1, 1), LiveDyno.TICK);
        }
        assertNotNull(dyno.writer.waitingForUnitTest(), "additions wait for the upload");
        assertTrue(dyno.writer.inFlight());
        return dyno;
    }

    /** Additions due while a write is on its way go out with the tick that sees the ECU hold it. */
    @Test
    void additionsDueDuringAnUploadGoOutOnceTheEcuHoldsIt() throws IniParsingException {
        LiveDyno dyno = additionsWaiting();
        LiveSession.Write waiting = dyno.writer.waitingForUnitTest();
        int confirmed = dyno.session.writes;
        while (dyno.session.writes == confirmed) {
            dyno.run(LiveDyno.hold(1, 1), LiveDyno.TICK);
        }
        assertTrue(dyno.writer.inFlight(), "the next write went out on the confirming tick");
        LiveSession.Write sent = dyno.session.lastSentForUnitTest;
        assertTrue(waiting.changes.stream().anyMatch(c -> c.table == 0 && c.row == 1 && c.col == 1));
        for (LiveSession.Change change : waiting.changes) {
            assertTrue(sent.changes.stream().anyMatch(c -> c.table == change.table && c.row == change.row
                && c.col == change.col && c.newVe > c.oldVe), "cell " + change.row + "/" + change.col);
        }
    }

    /**
     * While the tables share the one-second wait, additions that waited for an upload also go out with the confirming
     * tick when it is not one of the decisions'.
     */
    @Test
    void additionsDueDuringAnUploadGoOutOnceTheEcuHoldsItAlsoBetweenTheDecisions() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(15, LEAN, 0.3);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.tunes.get(1).setLocked(1, 1, true);
        averaging(dyno);
        dyno.startLive();
        while (!dyno.writer.inFlight() && dyno.time < 20) {
            dyno.run(LiveDyno.hold(1, 1), LiveDyno.TICK);
        }
        assertTrue(dyno.writer.inFlight());
        double sentAt = dyno.time;
        dyno.tunes.get(1).setLocked(1, 1, false);
        double ve = dyno.tunes.get(1).ve.values[1][1];
        assertTrue(dyno.session.proposal(1, 1, 1).newVe > ve, "the front's cell asks for fuel");
        // As an averaged hold of the front would have made it due while the rear's write is on its way.
        dyno.writer.waitForUnitTest(dyno.session.new Write(java.util.Collections.singletonList(
            new LiveSession.Change(1, 1, 1, ve, ve * 1.001, 1))), dyno.time);
        int confirmed = dyno.session.writes;
        while (dyno.session.writes == confirmed) {
            dyno.run(LiveDyno.hold(1, 1), LiveDyno.TICK);
        }
        assertTrue(dyno.time - sentAt < LiveWriter.WRITE_INTERVAL, "confirmed before the next decision may go");
        assertTrue(dyno.writer.inFlight(), "the waiting fuel went out on the confirming tick");
        LiveSession.Write sent = dyno.session.lastSentForUnitTest;
        assertTrue(sent.changes.stream().anyMatch(c -> c.table == 1 && c.row == 1 && c.col == 1 && c.newVe > ve),
            String.valueOf(sent.changes));
    }

    /**
     * Additions that wait for an upload are dropped by a hold (and decided again from fresh data once it ends), never
     * sent later on what was due before it.
     */
    @Test
    void aHoldDropsTheAdditionsWaitingForAnUpload() throws IniParsingException {
        LiveDyno dyno = additionsWaiting();
        dyno.hold = "Paused: waiting for live data.";
        dyno.run(LiveDyno.hold(1, 1), LiveDyno.TICK);
        assertNull(dyno.writer.waitingForUnitTest());
        int edits = dyno.ecu.edits;
        dyno.run(LiveDyno.hold(1, 1), 3);
        assertNull(dyno.writer.waitingForUnitTest());
        assertEquals(edits, dyno.ecu.edits, "nothing is sent while the hold lasts");
        assertEquals(LiveWriter.State.PAUSED, dyno.writer.state());
    }

    /** A lost connection drops the additions that wait for an upload. */
    @Test
    void aLostConnectionDropsTheAdditionsWaitingForAnUpload() throws IniParsingException {
        LiveDyno dyno = additionsWaiting();
        dyno.ecu.connection = null;
        dyno.run(LiveDyno.hold(1, 1), LiveDyno.TICK);
        assertNull(dyno.writer.waitingForUnitTest());
        assertEquals(LiveWriter.State.PAUSED, dyno.writer.state());
    }

    /**
     * An addition that waited for an upload goes out only while its table is written and may get fuel, its cell is not
     * locked and still holds the VE it was decided on, and its data still asks for more fuel; then with the VE that
     * data asks for now, not the one decided before.
     */
    @Test
    void anAdditionThatWaitedIsCheckedAgainstTheDataAsItReadsNow() throws IniParsingException {
        // The front's cell is locked until the rear got its first write, so the front's data still asks for fuel.
        LiveDyno dyno = new LiveDyno(11, LEAN, 0.3);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.tunes.get(1).setLocked(1, 1, true);
        dyno.startLive();
        while (dyno.session.writes == 0) {
            dyno.run(LiveDyno.hold(1, 1), 0.1);
        }
        dyno.tunes.get(1).setLocked(1, 1, false);
        LiveSession session = dyno.session;
        double ve = dyno.tunes.get(1).ve.values[1][1];
        CellProposal cell = session.proposal(1, 1, 1);
        assertTrue(cell.newVe > ve, "the cell still asks for fuel");
        LiveSession.Write waited = session.new Write(java.util.Collections.singletonList(
            new LiveSession.Change(1, 1, 1, ve, ve * 1.001, 1)));
        LiveSession.Write still = session.stillAdding(waited, null);
        assertNotNull(still);
        assertEquals(1, still.changes.size());
        assertEquals(cell.newVe, still.changes.get(0).newVe, 1e-9, "the VE its data asks for now");
        assertNotNull(session.stillAdding(waited, new boolean[]{false, true}));
        assertNull(session.stillAdding(waited, new boolean[]{true, false}), "its table may not get fuel now");
        assertNull(session.stillAdding(null, null));
        LiveSession.Write decidedOnOther = session.new Write(java.util.Collections.singletonList(
            new LiveSession.Change(1, 1, 1, ve - 1, ve, 1)));
        assertNull(session.stillAdding(decidedOnOther, null), "the cell no longer holds the VE it was decided on");
        dyno.tunes.get(1).setLocked(1, 1, true);
        assertNull(session.stillAdding(waited, null), "locked");
        dyno.tunes.get(1).setLocked(1, 1, false);
        assertNotNull(session.stillAdding(waited, null));
    }

    /**
     * [tag:ve_reversion_adds_fuel] An addition that waited on flagged readings alone counts as one of the clean data
     * once its clean data ask for fuel too: the write that sends it keeps the pace a clean write keeps.
     */
    @Test
    void anAdditionThatWaitedOnFlaggedReadingsCountsAsCleanOnceItsCleanDataAddFuel() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(11, LEAN, 0.3);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.tunes.get(1).setLocked(1, 1, true);
        dyno.startLive();
        while (dyno.session.writes == 0) {
            dyno.run(LiveDyno.hold(1, 1), 0.1);
        }
        dyno.tunes.get(1).setLocked(1, 1, false);
        LiveSession session = dyno.session;
        double ve = dyno.tunes.get(1).ve.values[1][1];
        assertTrue(session.proposal(1, 1, 1).newVe > ve, "the clean data ask for fuel");
        LiveSession.Write waited = write(session, new LiveSession.Change(1, 1, 1, ve, ve * 1.001, 1, true, true,
            Double.NaN));
        for (boolean averaged : new boolean[]{true, false}) {
            LiveSession.Write still = averaged ? session.stillAdding(waited, null) : session.queuedAdding(waited);
            assertNotNull(still);
            assertFalse(still.changes.get(0).flagged, averaged ? "with the averaged hold" : "without it");
            assertFalse(still.flaggedOnly());
        }
    }

    /**
     * [tag:ve_reversion_adds_fuel] Without the averaged hold additions wait only for an upload of flagged readings
     * alone, which the code without the rule never sent: on the tick that sees the ECU hold it each goes out with at
     * least the VE it was due with, while its table is written, its cell is not locked and still holds the VE it was
     * decided on; with more where its data now ask for more.
     */
    @Test
    void withoutTheAveragedHoldAnAdditionThatWaitedKeepsTheVeItWasDueWith() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(11, LEAN, 0.3);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.tunes.get(1).setLocked(1, 1, true);
        dyno.startLive();
        while (dyno.session.writes == 0) {
            dyno.run(LiveDyno.hold(1, 1), 0.1);
        }
        dyno.tunes.get(1).setLocked(1, 1, false);
        LiveSession session = dyno.session;
        double ve = dyno.tunes.get(1).ve.values[1][1];
        double now = session.proposal(1, 1, 1).newVe;
        assertTrue(now > ve, "the cell still asks for fuel");
        LiveSession.Write more = write(session, new LiveSession.Change(1, 1, 1, ve, now + 1, 1));
        assertEquals(now + 1, session.queuedAdding(more).changes.get(0).newVe, 1e-9, "the VE it was due with");
        LiveSession.Write less = write(session, new LiveSession.Change(1, 1, 1, ve, ve + 0.1, 1));
        assertEquals(now, session.queuedAdding(less).changes.get(0).newVe, 1e-9, "the VE its data asks for now");
        // A cell, here 2/2, whose data no longer ask for fuel still gets what it was due with.
        double other = dyno.tunes.get(1).ve.values[2][2];
        LiveSession.Write lapsed = write(session, new LiveSession.Change(1, 2, 2, other, other + 1, 1));
        assertEquals(other + 1, session.queuedAdding(lapsed).changes.get(0).newVe, 1e-9);
        assertNull(session.queuedAdding(write(session, new LiveSession.Change(1, 1, 1, ve - 1, ve, 1))),
            "the cell no longer holds the VE it was decided on");
        dyno.tunes.get(1).setLocked(1, 1, true);
        assertNull(session.queuedAdding(more), "locked");
        dyno.tunes.get(1).setLocked(1, 1, false);
        assertNull(session.queuedAdding(null));
    }

    /**
     * With the averaged hold the decisions keep the pace they kept before flagged readings counted
     * ([tag:ve_reversion_adds_fuel]): a removal that waited for its table to settle after a write that moved that pace
     * counts it from when it goes out, so no later write comes sooner. No reversion here: a decision's upload takes
     * 1.15 s while an addition waits for it (as one an averaged hold makes due meanwhile does), the later uploads 0.2 s,
     * and a rich cell of the front is unlocked half a second after the second write, so its removal is due while its
     * table was written less than a second ago.
     */
    @Test
    void withTheAveragedHoldARemovalThatWaitedForItsTableMakesNoLaterWriteSooner() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(17, (c, rpm, load) -> rpm > 3500 ? 0.92 : 1.25, 1.15);
        double[] percents = AutotuneTestModel.TEST_LIMITS.percents();
        percents[Limits.Setting.STEP.ordinal()] = 1;
        percents[Limits.Setting.SESSION.ordinal()] = 50;
        dyno.limit(AutotuneTestModel.TEST_LIMITS.withPercents(percents));
        dyno.pollHz = 25;
        dyno.run(LiveDyno.hold(2, 3), 3);
        dyno.run(LiveDyno.hold(1, 1), 2);
        for (Autotune tune : dyno.tunes) {
            tune.setLocked(2, 3, true);
        }
        averaging(dyno);
        dyno.tunes.get(1).setLocked(1, 1, true);
        dyno.startLive();
        List<Double> writes = new java.util.ArrayList<>();
        double[] removal = {Double.NaN};
        dyno.onWrite = w -> {
            if (writes.isEmpty() || writes.get(writes.size() - 1) != w[0]) {
                writes.add(w[0]);
            }
            dyno.ecu.uploadDelay = writes.size() == 1 ? 1.15 : 0.2;
            if (w[1] == 1 && w[2] == 2 && w[3] == 3 && w[5] < w[4] && Double.isNaN(removal[0])) {
                removal[0] = w[0];
            }
        };
        int[] stage = {0};
        boolean[] deferred = {false};
        LiveSession.Write[] seen = {null};
        LiveDyno.Scenario hold = LiveDyno.hold(1, 1);
        LiveDyno.Scenario watched = time -> {
            LiveSession.Write sent = dyno.session == null ? null : dyno.session.lastSentForUnitTest;
            if (sent != seen[0] && sent != null && sent.changes.stream().anyMatch(c -> c.table == 1 && c.row == 2
                    && c.col == 3)) {
                // The write may hold the hold's additions too (a cell 3 % or more off is due at every hold): the
                // removal's own change tells whether it waited.
                deferred[0] |= sent.changes.stream().anyMatch(c -> c.table == 1 && c.row == 2 && c.col == 3
                    && !Double.isNaN(c.deferredSince));
            }
            seen[0] = sent;
            if (stage[0] == 0 && writes.size() == 1 && dyno.writer.inFlight() && time >= writes.get(0) + 1.02) {
                double ve = dyno.tunes.get(1).ve.values[1][1];
                dyno.tunes.get(1).setLocked(1, 1, false);
                dyno.writer.waitForUnitTest(write(dyno.session, new LiveSession.Change(1, 1, 1, ve, ve * 1.01, 1)),
                    time);
                stage[0] = 1;
            }
            if (stage[0] == 1 && writes.size() >= 2 && time >= writes.get(1) + 0.5) {
                dyno.tunes.get(1).setLocked(2, 3, false);
                stage[0] = 2;
            }
            return hold.at(time);
        };
        dyno.run(watched, 12);
        assertEquals(2, stage[0]);
        assertFalse(Double.isNaN(removal[0]), "the front's 2/3 took fuel out: " + writes);
        assertTrue(deferred[0], "the removal waited for its table to settle");
        int at = writes.indexOf(removal[0]);
        assertTrue(at + 1 < writes.size(), String.valueOf(writes));
        assertTrue(writes.get(at + 1) - removal[0] >= LiveWriter.WRITE_INTERVAL - 1e-9, String.format(Locale.ROOT,
            "the removal went out at %.3f, the next write at %.3f", removal[0], writes.get(at + 1)));
    }

    /**
     * Additions waiting for an upload, with the averaged hold (any write in flight) or without it (a write of flagged
     * readings alone in flight, [tag:ve_reversion_adds_fuel]): index 0 and 1.
     */
    private static LiveDyno waitingFor(int mode) throws IniParsingException {
        if (mode == 0) {
            return additionsWaiting();
        }
        LiveDyno dyno = ReversionHighLoadTest.flaggedOnlyUpload(0, new double[1]);
        assertTrue(dyno.session.lastSentForUnitTest.flaggedOnly());
        assertNotNull(dyno.writer.waitingForUnitTest(), "the addition waits for the upload of flagged readings alone");
        return dyno;
    }

    /**
     * [tag:ve_reversion_adds_fuel] Without the averaged hold, a clean addition queued during an upload of flagged
     * readings alone that lasts 1.5 s goes out on the tick that sees the ECU hold it with at least the VE it was queued
     * with, also when the decisions may go on that tick too and decide the cell again with less: here its data ask for
     * 0.4 less than it was queued with when the ECU holds the upload.
     */
    @Test
    void aQueuedAdditionGoesOutWithItsQueuedVeAlsoWhenTheDecisionsGoWithIt() throws IniParsingException {
        LiveDyno dyno = ReversionHighLoadTest.flaggedOnlyUpload(0, new double[1]);
        int row = ReversionHighLoadTest.QUEUED_ROW;
        int col = ReversionHighLoadTest.QUEUED_COL;
        LiveSession.Change due = queued(dyno, row, col);
        assertFalse(due.flagged, "a clean addition is queued");
        // It was queued with more than its data ask for when the ECU holds the upload.
        double queuedVe = due.newVe + 0.4;
        dyno.writer.waitForUnitTest(write(dyno.session, new LiveSession.Change(due.table, row, col, due.oldVe,
            queuedVe, due.factor, false, due.lean, due.cleanVe)), dyno.writer.tickedAtForUnitTest());
        int confirmed = dyno.session.writes;
        double at = Double.NaN;
        while (dyno.session.writes == confirmed && dyno.time < 20) {
            at = ReversionHighLoadTest.tick(dyno, LiveDyno.hold(ReversionHighLoadTest.HIGH_ROW, 0));
        }
        assertTrue(dyno.writer.inFlight(), "a write went out on the tick that saw the ECU hold the upload");
        assertEquals(at, dyno.writer.sentAtForUnitTest(), 1e-9, "the decisions went with it");
        assertTrue(dyno.session.proposal(0, row, col).newVe < queuedVe, "its data ask for less now");
        LiveSession.Change sent = dyno.session.lastSentForUnitTest.changes.stream()
            .filter(c -> c.table == 0 && c.row == row && c.col == col).findFirst().orElse(null);
        assertNotNull(sent, ReversionHighLoadTest.describe(dyno.session.lastSentForUnitTest));
        assertEquals(queuedVe, sent.newVe, 1e-9, "the VE it was queued with");
        assertFalse(sent.flagged);
    }

    /** The rear's change for the cell that waits for the upload in flight. */
    private static LiveSession.Change queued(LiveDyno dyno, int row, int col) {
        LiveSession.Write waiting = dyno.writer.waitingForUnitTest();
        assertNotNull(waiting, "the addition waits for the upload of flagged readings alone");
        LiveSession.Change change = waiting.changes.stream().filter(c -> c.table == 0 && c.row == row
            && c.col == col).findFirst().orElse(null);
        assertNotNull(change, ReversionHighLoadTest.describe(waiting));
        return change;
    }

    /** Stop drops the additions that wait for an upload: the upload is still taken in, nothing more goes out. */
    @Test
    void stopDropsTheAdditionsWaitingForAnUpload() throws IniParsingException {
        for (int mode = 0; mode < 2; mode++) {
            LiveDyno dyno = waitingFor(mode);
            int writes = dyno.session.writes;
            dyno.writer.stop("Stopped.");
            int edits = dyno.ecu.edits;
            dyno.run(LiveDyno.hold(1, 1), LiveDyno.TICK);
            assertNull(dyno.writer.waitingForUnitTest(), "mode " + mode);
            dyno.run(LiveDyno.hold(1, 1), 4);
            assertNull(dyno.writer.waitingForUnitTest(), "mode " + mode);
            assertEquals(edits, dyno.ecu.edits, "mode " + mode + ": nothing goes out after Stop");
            assertEquals(writes + 1, dyno.session.writes, "mode " + mode + ": the upload in flight still counts");
            assertEquals(LiveWriter.State.STOPPED, dyno.writer.state());
        }
    }

    /** Restore drops the additions that wait for an upload: only the starting VE goes out. */
    @Test
    void restoreDropsTheAdditionsWaitingForAnUpload() throws IniParsingException {
        for (int mode = 0; mode < 2; mode++) {
            LiveDyno dyno = waitingFor(mode);
            int edits = dyno.ecu.edits;
            assertTrue(dyno.writer.restore(dyno.time));
            assertEquals(edits + 1, dyno.ecu.edits);
            dyno.run(LiveDyno.hold(1, 1), LiveDyno.TICK);
            assertNull(dyno.writer.waitingForUnitTest(), "mode " + mode);
            dyno.run(LiveDyno.hold(1, 1), 4);
            assertNull(dyno.writer.waitingForUnitTest(), "mode " + mode);
            assertEquals(edits + 1, dyno.ecu.edits, "mode " + mode + ": nothing goes out after Restore");
            assertEquals(LiveWriter.State.RESTORED, dyno.writer.state(), "mode " + mode);
            assertTrue(dyno.session.holdsStart(dyno.ecu.ram), "mode " + mode);
        }
    }

    /** Joining two writes keeps every cell once: the first write's change wins where both change a cell. */
    @Test
    void joiningWritesKeepsTheFirstChangeOfACell() throws IniParsingException {
        LiveSession session = writing().session;
        LiveSession.Write first = session.new Write(java.util.Arrays.asList(
            new LiveSession.Change(0, 1, 1, 50, 51, 1), new LiveSession.Change(1, 1, 1, 50, 49, 1)));
        LiveSession.Write second = session.new Write(java.util.Arrays.asList(
            new LiveSession.Change(0, 1, 1, 50, 52, 1), new LiveSession.Change(0, 1, 2, 50, 53, 1)));
        LiveSession.Write joined = session.join(first, second);
        assertEquals(3, joined.changes.size());
        assertEquals(51, joined.changes.get(0).newVe, 1e-9);
        assertEquals(49, joined.changes.get(1).newVe, 1e-9);
        assertEquals(53, joined.changes.get(2).newVe, 1e-9);
        assertSame(first, session.join(first, null));
        assertSame(second, session.join(null, second));
        assertNull(session.join(null, null));
    }

    /**
     * [tag:ve_reversion_adds_fuel] A cell in both writes counts as offered only on flagged readings when both offered it
     * so: once clean data also made it due, the write keeps the pace a clean write keeps.
     */
    @Test
    void aJoinedCellIsFlaggedOnlyWhenBothWritesOfferedItOnFlaggedReadings() throws IniParsingException {
        LiveSession session = writing().session;
        LiveSession.Change flagged = new LiveSession.Change(0, 3, 0, 50, 52, 1.1, true, true, Double.NaN);
        LiveSession.Change clean = new LiveSession.Change(0, 3, 0, 50, 51, 1.05, false, false, Double.NaN);
        LiveSession.Change flaggedToo = new LiveSession.Change(0, 3, 0, 50, 51, 1.05, true, true, 51);
        for (LiveSession.Change[] pair : new LiveSession.Change[][]{{flagged, clean}, {clean, flagged}}) {
            LiveSession.Write joined = session.join(write(session, pair[0]), write(session, pair[1]));
            assertEquals(1, joined.changes.size());
            assertEquals(pair[0].newVe, joined.changes.get(0).newVe, 1e-9, "the first write's value");
            assertEquals(pair[0].lean, joined.changes.get(0).lean);
            assertFalse(joined.changes.get(0).flagged);
            assertFalse(joined.flaggedOnly());
        }
        LiveSession.Write both = session.join(write(session, flagged), write(session, flaggedToo));
        assertTrue(both.flaggedOnly());
        assertSame(flagged, both.changes.get(0));
    }

    private static LiveSession.Write write(LiveSession session, LiveSession.Change change) {
        return session.new Write(java.util.Collections.singletonList(change));
    }

    @Test
    void stopDuringAnUploadSendsNothingMoreButTakesTheUploadIn() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(15, LEAN, 2);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.startLive();
        while (dyno.writer.state() != LiveWriter.State.UPLOADING) {
            dyno.run(LiveDyno.hold(1, 1), 0.1);
        }
        dyno.writer.stop("Stopped.");
        int edits = dyno.ecu.edits;
        dyno.run(LiveDyno.hold(1, 1), 10);
        assertEquals(edits, dyno.ecu.edits);
        assertEquals(1, dyno.session.writes, "the upload in flight still counts once it arrives");
        assertTrue(dyno.writer.holdsLastWrite(dyno.ecu.working));
        assertEquals(LiveWriter.State.STOPPED, dyno.writer.state());
        assertEquals("Stopped.", dyno.writer.message());
    }

    @Test
    void aConnectionLostAfterStopKeepsTheStopMessage() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(15, LEAN, 2);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.startLive();
        while (dyno.writer.state() != LiveWriter.State.UPLOADING) {
            dyno.run(LiveDyno.hold(1, 1), 0.1);
        }
        dyno.writer.stop("Stopped.");
        dyno.ecu.connection = null;
        dyno.run(LiveDyno.hold(1, 1), 1);
        assertEquals(LiveWriter.State.STOPPED, dyno.writer.state());
        assertEquals("Stopped.", dyno.writer.message());
        dyno.ecu.connection = new Object();
        dyno.run(LiveDyno.hold(1, 1), 5);
        assertEquals(LiveWriter.State.STOPPED, dyno.writer.state());
        assertEquals("Stopped.", dyno.writer.message());
        assertEquals(1, dyno.session.writes);
    }

    @Test
    void aRestoreConfirmedAfterAConnectionLossIsReported() throws IniParsingException {
        LiveDyno dyno = writing();
        dyno.run(LiveDyno.hold(1, 1), 6);
        assertTrue(dyno.writer.restore(dyno.time));
        dyno.ecu.connection = null;
        dyno.run(LiveDyno.hold(1, 1), 1);
        assertEquals(LiveWriter.State.RESTORING, dyno.writer.state());
        assertEquals("Restoring the starting VE.", dyno.writer.message());
        dyno.ecu.connection = new Object();
        dyno.run(LiveDyno.hold(1, 1), 1);
        assertEquals(LiveWriter.State.RESTORED, dyno.writer.state());
        assertTrue(dyno.session.holdsStart(dyno.ecu.ram));
    }

    @Test
    void restoreWritesTheStartingVeBackInTheSameUndoStep() throws IniParsingException {
        LiveDyno dyno = writing();
        dyno.run(LiveDyno.hold(1, 1), 6);
        assertFalse(dyno.session.holdsStart(dyno.ecu.working));
        assertTrue(dyno.writer.restore(dyno.time));
        assertEquals(LiveWriter.State.RESTORING, dyno.writer.state());
        dyno.run(LiveDyno.hold(1, 1), 1);
        assertEquals(LiveWriter.State.RESTORED, dyno.writer.state());
        assertTrue(dyno.session.holdsStart(dyno.ecu.ram));
        assertEquals(1, dyno.ecu.undoSteps);
        int edits = dyno.ecu.edits;
        dyno.run(LiveDyno.hold(1, 1), 5);
        assertEquals(edits, dyno.ecu.edits, "nothing after Restore");
    }

    @Test
    void aHoldPausesWritingUntilItEnds() throws IniParsingException {
        LiveDyno dyno = writing();
        dyno.hold = "Paused: waiting for live data.";
        int edits = dyno.ecu.edits;
        dyno.run(LiveDyno.hold(1, 1), 4);
        assertEquals(LiveWriter.State.PAUSED, dyno.writer.state());
        assertEquals(edits, dyno.ecu.edits);
        dyno.hold = null;
        dyno.run(LiveDyno.hold(1, 1), 6);
        assertTrue(dyno.ecu.edits > edits);
    }

    @Test
    void aWidebandThatReadsNothingOnlyWaitsAndALeanCylinderAtHighLoadIsOnlyReported() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(16, (c, rpm, load) -> 1.0, 0.3);
        LiveGuard guard = dyno.guard;
        dyno.run(LiveDyno.hold(3, 2), 3);
        assertFalse(guard.lean(0, dyno.time));
        // Front wideband reads nothing for 2.5 s while the engine runs: its cylinder waits, nothing is lean.
        double from = dyno.time;
        for (double t = from; t < from + 2.5; t += 0.05) {
            Map<String, Double> frame = AutotuneTestModel.frame(true, 3000, 90, 1.0, Double.NaN);
            add(dyno, guard, t, frame);
        }
        assertEquals(RejectReason.NO_LAMBDA, dyno.engine.liveWideband[1]);
        assertNull(dyno.engine.liveWideband[0]);
        assertFalse(guard.lean(1, from + 2.5));
        // After a gap in the data the readings count once the sensor was ready for a while; then rear 20 % lean at
        // high load for longer than 0.5 s: reported, at the cell where it ran.
        from += 3;
        double end = from + 2;
        for (double t = from; t < end; t += 0.05) {
            add(dyno, guard, t, AutotuneTestModel.frame(true, 3000, 90, 1.2, 1.0));
        }
        assertTrue(guard.lean(0, end));
        assertFalse(guard.lean(1, end));
        assertArrayEquals(new int[]{3, 2}, guard.leanCell(0));
        assertFalse(guard.lean(0, end + LiveGuard.LEAN_SHOW_SECONDS + 0.1));
    }

    @Test
    void aShiftStateSignalOnLeavesTheLeanWarningOn() throws IniParsingException {
        List<Executable> checks = new ArrayList<>();
        for (String signal : new String[]{"alphaShiftState", "alphaDownShiftState", "engineSmIsUpshifting",
            "engineSmIsDownshifting"}) {
            LiveDyno dyno = new LiveDyno(16, (c, rpm, load) -> 1.0, 0.3);
            LiveGuard guard = dyno.guard;
            dyno.run(LiveDyno.hold(3, 2), 3);
            double from = dyno.time;
            for (double t = from; t < from + 2.5; t += 0.05) {
                Map<String, Double> frame = AutotuneTestModel.frame(true, 3000, 90, 1.0, Double.NaN);
                frame.put(signal, 1.0);
                add(dyno, guard, t, frame);
            }
            from += 3;
            double end = from + 2;
            for (double t = from; t < end; t += 0.05) {
                Map<String, Double> frame = AutotuneTestModel.frame(true, 3000, 90, 1.2, 1.0);
                frame.put(signal, 1.0);
                add(dyno, guard, t, frame);
            }
            boolean lean = guard.lean(0, end);
            boolean frontLean = guard.lean(1, end);
            checks.add(() -> assertTrue(lean, signal + ": rear 20 % lean at high load"));
            checks.add(() -> assertFalse(frontLean, signal + ": front not lean"));
        }
        assertAll(checks.stream());
    }

    @Test
    void theLeanWarningStartsAtTheLowerOfTheHighLoadSettingAndItsDefault() throws IniParsingException {
        for (double start : new double[]{95, 40}) {
            LiveDyno dyno = new LiveDyno(16, (c, rpm, load) -> 1.0, 0.3);
            dyno.limit(AutotuneTestModel.TEST_LIMITS.withHighLoadKpa(start));
            LiveGuard guard = dyno.guard;
            double from = 10;
            double end = from + 2;
            // Rear 20 % lean at 90 kPa: high load by default, so warned even when high load starts above the table.
            for (double t = from; t < end; t += 0.05) {
                add(dyno, guard, t, AutotuneTestModel.frame(true, 3000, 90, 1.2, 1.0));
            }
            assertTrue(guard.lean(0, end), "start " + start);
            // Rear 20 % lean at 50 kPa: warned only once high load starts lower than by default.
            from = end + 5;
            end = from + 2;
            for (double t = from; t < end; t += 0.05) {
                add(dyno, guard, t, AutotuneTestModel.frame(true, 3000, 50, 1.2, 1.0));
            }
            assertEquals(start < Limits.DEFAULT_HIGH_LOAD_KPA, guard.lean(0, end), "start " + start);
        }
    }

    @Test
    void aWidebandThatIsNotReadyIsNotLean() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(18, (c, rpm, load) -> 1.0, 0.3);
        LiveGuard guard = dyno.guard;
        double from = 10;
        for (double t = from; t < from + 1.5; t += 0.05) {
            Map<String, Double> frame = AutotuneTestModel.frame(true, 3000, 90, 1.4, 1.4);
            frame.put("wb1isValid", 0.0);
            frame.put("wb2isValid", 0.0);
            add(dyno, guard, t, frame);
        }
        assertFalse(guard.lean(0, from + 1.5));
        assertFalse(guard.lean(1, from + 1.5));
    }

    @Test
    void aLeanCylinderAtHighLoadGetsAllItsFuelOnTheNormalSchedule() throws IniParsingException {
        // The rear needs 25 % more fuel than it gets at the high-load cell: it reads 20 % lean when the session starts.
        LiveDyno dyno = new LiveDyno(19, (c, rpm, load) -> c == 0 ? 1.25 : 1.0, 0.3);
        dyno.run(LiveDyno.hold(3, 2), 2);
        assertEquals(-0.2, dyno.pointError(0, RPM_BINS[2], LOAD_BINS_KPA[3]), 0.001);
        dyno.startLive();
        boolean warned = false;
        boolean paused = false;
        double firstWrite = Double.NaN;
        for (int i = 0; i < 300; i++) {
            dyno.run(LiveDyno.hold(3, 2), 0.1);
            warned |= dyno.guard.lean(0, dyno.newestFrame);
            paused |= dyno.writer.state() == LiveWriter.State.PAUSED;
            if (Double.isNaN(firstWrite) && dyno.session.writes > 0) {
                firstWrite = dyno.time;
            }
        }
        assertTrue(warned, "the lean cylinder is reported");
        assertFalse(paused, "a lean reading never pauses writing");
        assertTrue(firstWrite < 2 + 3, "first step at " + firstWrite);
        // Richer steps at high load of up to 15 % within the session's 30 %: the cell gets all the fuel it needs.
        assertEquals(0, dyno.pointError(0, RPM_BINS[2], LOAD_BINS_KPA[3]), 0.01);
        assertNotEquals(CellProposal.Status.SESSION_LIMIT, dyno.session.proposal(0, 3, 2).status);
        assertNull(dyno.session.noMoreFuel(0, 3, 2));
        assertNull(dyno.session.noMoreFuel(1, 3, 2));
    }

    @Test
    void throttleLiftsAndLightLoadDoNotCountAsLean() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(17, (c, rpm, load) -> 1.0, 0.3);
        LiveGuard guard = dyno.guard;
        double from = 10;
        for (double t = from; t < from + 2; t += 0.05) {
            Map<String, Double> lift = AutotuneTestModel.frame(true, 3000, 90, 1.6, 1.6);
            lift.put("dfcoActive", 1.0);
            add(dyno, guard, t, lift);
        }
        assertFalse(guard.lean(0, from + 2));
        from += 5;
        for (double t = from; t < from + 2; t += 0.05) {
            add(dyno, guard, t, AutotuneTestModel.frame(true, 3000, 30, 1.3, 1.3));
        }
        assertFalse(guard.lean(0, from + 2));
    }

    @Test
    void anOverrunWithTheWidebandInFreeAirAndABrokenWidebandOnlyWait() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(20, (c, rpm, load) -> 1.0, 0.3);
        LiveGuard guard = dyno.guard;
        double from = 10;
        // Fuel cut for 3 s: the sensor reads free air at its clamp and reports not valid.
        for (double t = from; t < from + 3; t += 0.05) {
            Map<String, Double> cut = AutotuneTestModel.frame(true, 3000, 25, 2.0, 2.0);
            cut.put("dfcoActive", 1.0);
            cut.put("fuelCutReason", 1.0);
            cut.put("wb1isValid", 0.0);
            cut.put("wb2isValid", 0.0);
            add(dyno, guard, t, cut);
        }
        assertFalse(guard.lean(0, from + 3));
        assertFalse(guard.lean(1, from + 3));
        // Fuel back on and the sensor still not valid after the hold-off: its cylinder waits, the other reads.
        from += 3;
        for (double t = from; t < from + 3; t += 0.05) {
            Map<String, Double> broken = AutotuneTestModel.frame(true, 3000, 60, 1.0, 1.0);
            broken.put("wb2isValid", 0.0);
            add(dyno, guard, t, broken);
        }
        assertNull(dyno.engine.liveWideband[0]);
        assertEquals(RejectReason.WIDEBAND_NOT_READY, dyno.engine.liveWideband[1]);
        assertFalse(guard.lean(1, from + 3));
    }

    /** A frame whose widebands the ECU reports not valid, both lambdas 0, as the bike's ECU does while they warm. */
    static Map<String, Double> notReady(Map<String, Double> frame) {
        frame.put("wb1isValid", 0.0);
        frame.put("wb2isValid", 0.0);
        for (String lambda : new String[]{"lambdaValue", "lambdaValue2", "veAnalyzeAfrLambda1", "veAnalyzeAfrLambda2",
            "afrGasolineScale", "afr2GasolineScale"}) {
            frame.put(lambda, 0.0);
        }
        return frame;
    }

    /**
     * The bike's ECU heats the widebands only while the engine runs: after an engine restart inside a session they are
     * not valid for 12 to 17 s of running. That is a wait for the sensor, never a failure: nothing is learned from it,
     * and the readings count again 1 s after the flag returns.
     */
    @Test
    void aWidebandWarmingUpAfterAnEngineRestartIsNoFailure() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(25, (c, rpm, load) -> 1.0, 0.3);
        LiveGuard guard = dyno.guard;
        double t = 10;
        for (double end = t + 3; t < end; t += 0.05) {
            add(dyno, guard, t, AutotuneTestModel.frame(true, 3000, 60, 1.0, 1.0));
        }
        assertArrayEquals(new RejectReason[]{null, null}, dyno.engine.liveWideband);
        // The engine stops: the ECU refuses the heater, the sensors cool.
        for (double end = t + 3; t < end; t += 0.05) {
            Map<String, Double> stopped = notReady(AutotuneTestModel.frame(true, 0, 100, 1.0, 1.0));
            stopped.put("TPSValue", 0.0);
            add(dyno, guard, t, stopped);
        }
        // Running again, the sensors warm for 14 s.
        for (double end = t + 14; t < end; t += 0.05) {
            add(dyno, guard, t, notReady(AutotuneTestModel.frame(true, 1500, 60, 1.0, 1.0)));
            for (int c = 0; c < 2; c++) {
                assertEquals(RejectReason.WIDEBAND_NOT_READY, dyno.engine.liveWideband[c], "at " + t);
                assertFalse(guard.lean(c, t));
            }
        }
        double valid = t;
        for (double end = t + 3; t < end; t += 0.05) {
            add(dyno, guard, t, AutotuneTestModel.frame(true, 1500, 60, 1.0, 1.0));
            for (int c = 0; c < 2; c++) {
                assertFalse(guard.lean(c, t));
                if (t >= valid + AutotuneEngine.WIDEBAND_READY_SECONDS + 0.1) {
                    assertNull(dyno.engine.liveWideband[c], "ready 1 s after the flag returned, at " + t);
                }
            }
        }
    }

    @Test
    void pullsWithCoastDownsInFreeAirKeepBothTablesWritten() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(21, LiveSessionTest.SMOOTH, 0.3);
        dyno.cutLambda = 2.0;
        dyno.cutInvalid = true;
        LiveDyno.Scenario pulls = LiveDyno.pulls(400, 1500, 4800, 55, 68);
        dyno.run(pulls, 1);
        dyno.startLive();
        for (int i = 0; i < 1200; i++) {
            dyno.run(pulls, 0.1);
        }
        assertTrue(dyno.session.writable(0));
        assertTrue(dyno.session.writable(1));
        assertTrue(dyno.session.writes > 10, dyno.session.writes + " writes");
    }

    @Test
    void aWidebandStuckRichLeansEachCellOnlyToTheSessionLimit() throws IniParsingException {
        // The engine needs exactly the fuel it gets, but the rear sensor reads 12 % rich whatever the fuel.
        LiveDyno dyno = new LiveDyno(22, (c, rpm, load) -> 1.0, 0.3);
        dyno.stuck[0] = 0.88;
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.startLive();
        int[][] cells = {{1, 1}, {1, 3}, {2, 2}, {0, 2}, {1, 0}};
        for (int[] cell : cells) {
            dyno.run(LiveDyno.hold(cell[0], cell[1]), 15);
        }
        // The wideband is trusted as for adding fuel: the owner's session limit is what bounds the wrong reading.
        assertTrue(dyno.session.writable(0));
        assertNull(dyno.session.removalStop(0));
        double session = AutotuneTestModel.TEST_LIMITS.maxSessionDown(false);
        for (int[] cell : cells) {
            double change = dyno.session.fuelChange(0, cell[0], cell[1]);
            String values = dyno.history()[0][cell[0]][cell[1]].toString();
            assertTrue(change >= -session - 0.002, "not past the session limit: " + values);
            assertTrue(change <= -session + 0.002, "up to the session limit: " + values);
        }
        assertNull(dyno.session.removalStop(1), "the front follows its fuel");
        assertTrue(dyno.writer.active());
    }

    /** WOT pulls only: the high-load row, where the wideband is never trusted to take fuel out before it proved itself. */
    private static final LiveDyno.Scenario WOT_PULLS = LiveDyno.pulls(400, 1500, 4800, 90, 90);

    @Test
    void aWidebandGoingStuckRichDuringWotPullsLeansHighLoadOnlyByTheLeanerLimits() throws IniParsingException {
        for (Limits limits : new Limits[]{AutotuneTestModel.TEST_LIMITS, limits(10, 10, 30, 20), limits(25, 25, 50, 25),
                limits(10, 10, 25, 25, 25, 50), limits(5, 0, 15, 0)}) {
            wotPullsWithAWidebandGoingStuckRich(limits);
        }
    }

    /** Limits in percent; the richer ones at high load are their defaults or the general ones when those are larger. */
    static Limits limits(double step, double stepLeaner, double session, double sessionLeaner) {
        return limits(step, stepLeaner, session, sessionLeaner, Math.max(step, 15), Math.max(session, 30));
    }

    static Limits limits(double step, double stepLeaner, double session, double sessionLeaner, double stepRicher,
                           double sessionRicher) {
        Limits limits = AutotuneTestModel.TEST_LIMITS.withPercents(new double[]{step, stepLeaner, session, sessionLeaner,
            stepRicher, sessionRicher});
        assertTrue(Limits.valid(limits.percents()), limits.toString());
        return limits;
    }

    private static void wotPullsWithAWidebandGoingStuckRich(Limits limits) throws IniParsingException {
        // The engine needs 5 % more fuel at full load than it gets, so live tuning adds fuel and sees the reading follow.
        LiveDyno dyno = new LiveDyno(5, (c, rpm, load) -> 1.05, 0.3);
        dyno.limit(limits);
        dyno.run(WOT_PULLS, 1);
        dyno.startLive();
        dyno.run(WOT_PULLS, 40);
        double[] atStuck = new double[RPM_BINS.length];
        for (int col = 0; col < RPM_BINS.length; col++) {
            atStuck[col] = dyno.ecuVe(dyno.ecu.ram, 0, RPM_BINS[col], LOAD_BINS_KPA[3]);
        }
        // Now the rear sensor sticks at 22 % rich, still reporting valid: the high-load cells take fuel out by at most
        // the leaner limits at high load, per update and over the session from the fuel at Start.
        dyno.stuck[0] = 0.78;
        dyno.run(WOT_PULLS, 60);
        double step = limits.maxStepDown(true);
        double session = limits.maxSessionDown(true);
        for (int col = 0; col < RPM_BINS.length; col++) {
            List<Double> values = dyno.history()[0][3][col];
            for (int i = 1; i < values.size(); i++) {
                assertTrue(values.get(i) / values.get(i - 1) - 1 >= -step - 1e-9, limits + ": high-load cell " + col
                    + ": " + values);
            }
            assertTrue(dyno.session.fuelChange(0, 3, col) >= -session - 0.002, limits + ": high-load cell " + col
                + " went past the session limit: " + values);
        }
        if (limits.percent(Limits.Setting.STEP_LEANER_HIGH_LOAD) == 0) {
            // No leaner change at high load at all.
            for (int col = 0; col < RPM_BINS.length; col++) {
                assertEquals(atStuck[col], dyno.ecuVe(dyno.ecu.ram, 0, RPM_BINS[col], LOAD_BINS_KPA[3]), 1e-9);
            }
        }
        assertTrue(dyno.session.writable(0));
        assertTrue(dyno.writer.active());
    }

    @Test
    void aWidebandThatDoesNotReactToAddedFuelRaisesNothingAndFuelIsAddedUpToTheSessionLimit()
        throws IniParsingException {
        // The engine needs the fuel it gets, but the rear sensor reads 8 % lean whatever the fuel.
        LiveDyno dyno = new LiveDyno(23, (c, rpm, load) -> 1.0, 0.3);
        dyno.stuck[0] = 1.08;
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.startLive();
        int[][] cells = {{1, 1}, {1, 3}, {2, 2}, {0, 2}};
        for (int[] cell : cells) {
            dyno.run(LiveDyno.hold(cell[0], cell[1]), 15);
        }
        // Nothing pauses or stops because a cylinder reads lean: every held cell got fuel, up to the session limit.
        double session = AutotuneTestModel.TEST_LIMITS.maxSessionUp(false);
        for (int[] cell : cells) {
            String values = dyno.history()[0][cell[0]][cell[1]].toString();
            double change = dyno.session.fuelChange(0, cell[0], cell[1]);
            assertTrue(change > 0.04, values);
            assertTrue(change <= session + 0.002, "not past the session limit: " + values);
        }
        assertTrue(dyno.session.writable(0));
        assertNull(dyno.session.removalStop(0));
        assertNull(dyno.session.removalStop(1));
        assertTrue(dyno.writer.active());
    }

    /**
     * A wideband stuck rich (near target) for a whole session of WOT pulls, each with an overrun fuel cut: nothing
     * stops taking fuel out of its table, and the owner's leaner limits at high load bound every cell.
     */
    @Test
    void aWidebandStuckRichThroughOverrunCutsLeansItsTableOnlyByTheLimits() throws IniParsingException {
        LiveDyno dyno = new LiveDyno(24, (c, rpm, load) -> 1.0, 0.3);
        dyno.stuck[1] = 0.9;
        dyno.run(WOT_PULLS, 1);
        dyno.startLive();
        dyno.run(WOT_PULLS, 60);
        for (int c = 0; c < 2; c++) {
            assertTrue(dyno.session.writable(c), "table " + c);
            assertNull(dyno.session.removalStop(c), "table " + c);
            StringBuilder changes = new StringBuilder();
            double least = 0;
            for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                double session = AutotuneTestModel.TEST_LIMITS.maxSessionDown(dyno.tunes.get(c).highLoad[row]);
                for (int col = 0; col < RPM_BINS.length; col++) {
                    double change = dyno.session.fuelChange(c, row, col);
                    assertTrue(change >= -session - 0.002, "table " + c + " cell " + row + "/" + col + ": "
                        + dyno.history()[c][row][col]);
                    least = Math.min(least, change);
                    changes.append(String.format(java.util.Locale.ROOT, " %+.4f", change));
                }
                changes.append(" |");
            }
            System.out.println("stuck rich, table " + c + ": least change " + least + "; per row:" + changes);
            if (c == 1) {
                assertTrue(least < -0.01, "the stuck table is leaned: " + changes);
            }
        }
        assertTrue(dyno.writer.active());
    }

    @Test
    void aWidebandStuckRichTakesOutAtMostTheStepLimitPerUpdateAndTheSessionLimit() throws IniParsingException {
        for (double step : new double[]{10, 25}) {
            // The engine needs exactly the fuel it gets, but the rear sensor reads 22 % rich whatever the fuel.
            LiveDyno dyno = new LiveDyno(21, (c, rpm, load) -> 1.0, 0.3);
            dyno.limit(limits(step, step, 2 * step, step));
            dyno.stuck[0] = 0.78;
            dyno.run(LiveDyno.hold(1, 1), 2);
            dyno.startLive();
            int[][] cells = {{1, 1}, {1, 3}, {2, 2}, {0, 2}, {1, 0}, {2, 4}};
            for (int[] cell : cells) {
                dyno.run(LiveDyno.hold(cell[0], cell[1]), 15);
            }
            assertNull(dyno.session.removalStop(0));
            for (int[] cell : cells) {
                List<Double> values = dyno.history()[0][cell[0]][cell[1]];
                for (int i = 1; i < values.size(); i++) {
                    assertTrue(values.get(i) / values.get(i - 1) - 1 >= -step / 100 - 1e-9, step + ": " + values);
                }
                assertTrue(dyno.session.fuelChange(0, cell[0], cell[1]) >= -2 * step / 100 - 0.002, step + ": "
                    + values);
            }
        }
    }

    /** "High load starts at" decides which leaner limits bound a wrong reading at full load. */
    @Test
    void aWidebandStuckRichAtFullLoadTakesOutOnlyTheRowsLeanerLimitsWhereverHighLoadStarts()
            throws IniParsingException {
        for (double kpa : new double[]{20, 75, 400}) {
            for (long seed = 1; seed <= 3; seed++) {
                // The engine needs exactly the fuel it gets, but the rear sensor reads 12 % rich at a 90 kPa cell.
                LiveDyno dyno = new LiveDyno(seed, (c, rpm, load) -> 1.0, 0.3);
                dyno.limit(AutotuneTestModel.TEST_LIMITS.withHighLoadKpa(kpa));
                dyno.run(LiveDyno.hold(3, 2), 2);
                dyno.startLive();
                dyno.stuck[0] = 0.88;
                dyno.run(LiveDyno.hold(3, 2), 60);
                boolean high = dyno.session.highLoad(0, 3);
                assertEquals(kpa < 100, high, kpa + " kPa");
                double step = dyno.limits.maxStepDown(high);
                double session = dyno.limits.maxSessionDown(high);
                List<Double> values = dyno.history()[0][3][2];
                String where = kpa + " kPa, seed " + seed + ": " + values;
                for (int i = 1; i < values.size(); i++) {
                    assertTrue(values.get(i) / values.get(i - 1) - 1 >= -step - 1e-9, where);
                }
                double change = dyno.session.fuelChange(0, 3, 2);
                assertTrue(change >= -session - 0.002, where);
                assertTrue(change <= -session + 0.002, where);
            }
        }
    }

    @Test
    void aFullLoadRemovalTakesTheRowsFullStepAtOnceWhereverHighLoadStarts() throws IniParsingException {
        // The engine needs 20 % less fuel than it gets everywhere; from 400 kPa the 90 kPa row has the general limits.
        LiveDyno dyno = new LiveDyno(21, (c, rpm, load) -> 0.80, 0.3);
        dyno.limit(limits(10, 10, 30, 20).withHighLoadKpa(400));
        dyno.run(LiveDyno.hold(3, 2), 2);
        dyno.startLive();
        dyno.run(LiveDyno.hold(3, 2), 30);
        List<Double> values = dyno.history()[0][3][2];
        assertTrue(values.size() >= 2, values.toString());
        assertEquals(-0.10, values.get(1) / values.get(0) - 1, 0.002, values.toString());
    }

    @Test
    void aWorkingWidebandTakesTheFullStepAtOnce() throws IniParsingException {
        // The engine needs 20 % less fuel than it gets everywhere: with a 10 % step limit each held cell takes full
        // steps from the first one on.
        LiveDyno dyno = new LiveDyno(21, (c, rpm, load) -> 0.80, 0.3);
        dyno.limit(limits(10, 10, 30, 20));
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.startLive();
        dyno.run(LiveDyno.hold(1, 1), 30);
        List<Double> values = dyno.history()[0][1][1];
        assertTrue(values.size() >= 3, values.toString());
        assertEquals(-0.10, values.get(1) / values.get(0) - 1, 0.002, values.toString());
        assertEquals(-0.10, values.get(2) / values.get(1) - 1, 0.002, values.toString());
        assertTrue(dyno.cellError(0, 1, 1) > -0.01, "not past what the engine needs: " + values);
    }

    @Test
    void aSensorStuckRichLeansOnlyToTheSessionLimitAndTheNextSessionPutsTheFuelBack() throws IniParsingException {
        // The engine needs 7 % less rear fuel than it gets, but in the first session the rear sensor reads 12 % rich
        // whatever the fuel: the cells come down to the session limit, 15 %, and no further.
        LiveDyno dyno = new LiveDyno(22, (c, rpm, load) -> c == 0 ? 0.93 : 1.0, 0.3);
        // [tag:ve_lug_filter] Holds 1000 rpm from 55 kPa for another rule: the lugging filter is off.
        dyno.limit(dyno.limits.withoutLugFilter());
        dyno.stuck[0] = 0.88;
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.startLive();
        int[][] first = {{1, 1}, {1, 3}, {2, 2}, {0, 2}, {1, 0}};
        for (int[] cell : first) {
            dyno.run(LiveDyno.hold(cell[0], cell[1]), 15);
        }
        assertNull(dyno.session.removalStop(0));
        for (int[] cell : first) {
            assertEquals(-AutotuneTestModel.TEST_LIMITS.maxSessionDown(false), dyno.session.fuelChange(0, cell[0], cell[1]), 0.002,
                dyno.history()[0][cell[0]][cell[1]].toString());
        }
        dyno.writer.stop("Stopped.");
        dyno.stuck[0] = Double.NaN;
        dyno.run(LiveDyno.hold(1, 1), 5);
        // With the sensor fixed, the next session adds back what the wrong reading took out.
        dyno.startLive();
        int[][] cells = {{1, 1}, {1, 3}, {2, 2}, {0, 2}, {1, 0}, {0, 0}, {2, 0}, {2, 4}};
        for (int[] cell : cells) {
            dyno.run(LiveDyno.hold(cell[0], cell[1]), 15);
        }
        assertNull(dyno.session.removalStop(0));
        for (int[] cell : cells) {
            assertEquals(0, dyno.cellError(0, cell[0], cell[1]), 0.01, dyno.history()[0][cell[0]][cell[1]].toString());
        }
    }

    @Test
    void aTableWhoseWidebandNeverSawAddedFuelStillTakesFuelOutAtHighLoad() throws IniParsingException {
        // Only full load is visited, and the engine needs 6 % less fuel there: nothing is added anywhere, and fuel comes
        // out at high load all the same, as far as the high-load leaner limits let it.
        LiveDyno dyno = new LiveDyno(4, (c, rpm, load) -> load >= 80 ? 0.94 : 1.0, 0.3);
        dyno.run(WOT_PULLS, 1);
        dyno.startLive();
        dyno.run(WOT_PULLS, 60);
        double session = AutotuneTestModel.TEST_LIMITS.maxSessionDown(true);
        int leaned = 0;
        for (int col = 0; col < RPM_BINS.length; col++) {
            double change = dyno.session.fuelChange(0, 3, col);
            assertTrue(change >= -session - 0.002, dyno.history()[0][3][col].toString());
            leaned += change < 0 ? 1 : 0;
        }
        assertTrue(leaned >= 3, "high-load cells leaned: " + leaned);
        assertNull(dyno.session.removalStop(0));
        assertFalse(dyno.session.summary().get(0).contains("wideband"), dyno.session.summary().get(0));
    }

    private static void add(LiveDyno dyno, LiveGuard guard, double t, Map<String, Double> frame) {
        AutotuneFrame sample = new AutotuneFrame(t, frame, true, true);
        dyno.engine.add(sample);
        guard.add(sample, dyno.engine.liveHeld, dyno.engine.liveAfterStart, dyno.engine.liveWideband);
    }
}
