package com.rusefi.autotune;

import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Locale;

import static com.rusefi.autotune.AutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.autotune.AutotuneTestModel.RPM_BINS;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_keep_armed] Live sessions on the dyno with the simulated tune's tuning detector on: the ECU's suspend holds
 * from Start to Stop, also where the session has nothing left to write, and learning is the same as without it.
 */
class KeepArmedDynoTest {
    /** A cell 5 % lean: a few writes, then it is done. */
    private static final LiveDyno.Truth LEAN = (c, rpm, load) -> 1.05;
    /** Nothing to correct. */
    private static final LiveDyno.Truth RIGHT = (c, rpm, load) -> 1.0;

    private static LiveDyno dyno(long seed, LiveDyno.Truth truth, boolean keepArmed) throws IniParsingException {
        LiveDyno dyno = new LiveDyno(seed, truth, 0.3);
        dyno.detector = true;
        dyno.keepArmed = keepArmed;
        return dyno;
    }

    private static String lapses(LiveDyno dyno) {
        return String.format(Locale.ROOT, "%d lapses, %.1f s without suspend after it first held at %.2f s (Start %.2f "
                + "s), %d writes, %d keep-armed writes", dyno.lapses, dyno.lapsedSeconds, dyno.firstSuspended,
            dyno.startedAt, dyno.session.writes, dyno.keepArmedWrites.size());
    }

    /**
     * [tag:ve_keep_armed] A paused session on a lean cell: nothing can be sent while it is paused, so the fuel that
     * waits keeps no keep-armed write back, and the suspend holds for the whole pause.
     */
    @Test
    void aPausedSessionOnALeanCellStaysArmed() throws IniParsingException {
        LiveDyno dyno = dyno(43, (c, rpm, load) -> 1.10, true);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.startLive();
        dyno.hold = "Paused: a test hold.";
        dyno.run(LiveDyno.hold(1, 1), 120);
        assertEquals(LiveWriter.State.PAUSED, dyno.writer.state(), dyno.writer.message());
        assertTrue(dyno.writer.richerDue(dyno.time, dyno.engine.judgedTimes()), "fuel waits");
        assertEquals(0, dyno.session.writes, "nothing goes out while paused");
        assertEquals(0, dyno.lapses, lapses(dyno));
        assertEquals(0, dyno.lapsedSeconds, 1e-9, lapses(dyno));
        assertTrue(dyno.suspended(), lapses(dyno));
    }

    /**
     * [tag:ve_keep_armed] The writer's rule, where live data still flows: paused because the ECU's RAM no longer holds
     * the VE the session wrote, the writer still sends the bytes the console's copy of the RAM holds, and the suspend
     * holds. The dyno's own "engine running" ignores the pane's live-data handler; in the pane that handler drops the
     * frames while the RAM is neither the working VE nor the VE before the last write, so the engine does not count as
     * running and nothing is sent there
     * ({@code KeepArmedPaneTest.aRamThatDiffersStopsLiveDataAndKeepArmedWithIt}).
     */
    @Test
    void aSessionPausedBecauseTheEcuRunsOtherVeStaysArmedWhereLiveDataStillFlows() throws IniParsingException {
        LiveDyno dyno = dyno(44, RIGHT, true);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.startLive();
        dyno.run(LiveDyno.hold(1, 1), 15);
        // The ECU runs another rear VE in cell 2/2 than the session wrote.
        com.opensr5.ConfigurationImage other = dyno.ecu.ram.clone();
        int offset = dyno.fields[0].getOffset(2, 2);
        other.getContent()[offset] = (byte) (other.getContent()[offset] + 7);
        dyno.ecu.ram = other;
        int tries = dyno.keepArmedWrites.size();
        dyno.run(LiveDyno.hold(1, 1), 60);
        assertEquals(LiveWriter.State.PAUSED, dyno.writer.state(), dyno.writer.message());
        assertTrue(dyno.keepArmedWrites.size() - tries >= 5, lapses(dyno));
        assertFalse(dyno.keepArmedSame.contains(false), "the bytes the RAM holds");
        assertEquals(0, dyno.lapses, lapses(dyno));
        assertTrue(dyno.suspended(), lapses(dyno));
    }

    /**
     * [tag:ve_keep_armed] A long trim check holds the link for 30 s: keep-armed gives way, the suspend runs out, and the
     * status line no longer says it stays off.
     */
    @Test
    void aLongTrimCheckOnTheLinkLetsTheSuspendRunOut() throws IniParsingException {
        LiveDyno dyno = dyno(45, RIGHT, true);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.startLive();
        dyno.run(LiveDyno.hold(1, 1), 12);
        dyno.linkHeldUntil = dyno.time + 30;
        int sent = dyno.keepArmedTries.size();
        dyno.run(LiveDyno.hold(1, 1), 29);
        assertEquals(sent, dyno.keepArmedTries.size(), "it gives way to the check");
        assertFalse(dyno.suspended(), lapses(dyno));
        double since = dyno.time - dyno.writer.keepArmed().tookAt();
        assertTrue(since > KeepArmed.SUSPEND_SECONDS, "since " + since);
    }

    @Test
    void aThreeMinuteSteadyHoldWhereEveryCellIsDoneStaysSuspendedFromStartToStop() throws IniParsingException {
        LiveDyno dyno = dyno(41, LEAN, true);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.startLive();
        dyno.run(LiveDyno.hold(1, 1), 180);
        assertTrue(dyno.writer.active());
        assertTrue(dyno.session.writes >= 1, lapses(dyno));
        assertEquals(0, dyno.lapses, lapses(dyno));
        assertEquals(0, dyno.lapsedSeconds, 1e-9, lapses(dyno));
        assertTrue(dyno.firstSuspended - dyno.startedAt <= LiveDyno.TICK + dyno.keepArmedLink + 0.01, lapses(dyno));
        // About one every 5 s once the cell is done; never one a second.
        assertTrue(dyno.keepArmedWrites.size() >= 30 && dyno.keepArmedWrites.size() <= 38, lapses(dyno));
        assertTrue(dyno.suspended());
    }

    /** Today's behaviour, through the seam: once the cell is done nothing is written, and 20 s later the suspend ends. */
    @Test
    void withoutKeepArmedTheSameHoldLosesTheSuspendOnceTheCellIsDone() throws IniParsingException {
        LiveDyno dyno = dyno(41, LEAN, false);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.startLive();
        dyno.run(LiveDyno.hold(1, 1), 180);
        assertTrue(dyno.writer.active());
        assertTrue(dyno.keepArmedWrites.isEmpty());
        assertTrue(dyno.lapses >= 1, lapses(dyno));
        assertTrue(dyno.lapsedSeconds > 100, lapses(dyno));
        assertFalse(dyno.suspended(), lapses(dyno));
    }

    /** Without keep-armed (the seam) nothing suspends until the first write of the rear table, here never. */
    @Test
    void withoutKeepArmedNothingIsSuspendedUntilTheFirstRearWrite() throws IniParsingException {
        LiveDyno dyno = dyno(42, RIGHT, false);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.startLive();
        dyno.run(LiveDyno.hold(1, 1), 30);
        assertEquals(0, dyno.session.writes);
        assertTrue(Double.isNaN(dyno.firstSuspended), lapses(dyno));
    }

    @Test
    void theSuspendStartsAtStartBeforeAnyCorrection() throws IniParsingException {
        LiveDyno dyno = dyno(42, RIGHT, true);
        dyno.run(LiveDyno.hold(1, 1), 2);
        assertFalse(dyno.suspended(), "nothing was written before Start");
        dyno.startLive();
        dyno.run(LiveDyno.hold(1, 1), 0.3);
        assertEquals(0, dyno.session.writes, "no correction yet");
        assertTrue(dyno.suspended(), lapses(dyno));
        assertTrue(dyno.firstSuspended - dyno.startedAt <= LiveDyno.TICK + dyno.keepArmedLink + 0.01, lapses(dyno));
        dyno.run(LiveDyno.hold(1, 1), 60);
        assertEquals(0, dyno.session.writes, "a cell that is right is never written");
        assertTrue(dyno.suspended(), lapses(dyno));
        assertEquals(0, dyno.lapses, lapses(dyno));
        assertArrayEquals(dyno.table0(dyno.start), dyno.table0(dyno.ecu.ram), "no value changed");
    }

    /**
     * This model's ECU has the stock {@code isTouchingVe}: a write to the front table alone does not start its 20 s, so
     * without keep-armed it is never suspended. A board can cover the front table as well.
     */
    @Test
    void aSessionThatOnlyChangesFrontTableCellsStaysArmed() throws IniParsingException {
        for (boolean keepArmed : new boolean[]{true, false}) {
            LiveDyno dyno = dyno(43, (c, rpm, load) -> c == 1 ? 1.05 : 1.0, keepArmed);
            dyno.writable[0] = false;
            dyno.run(LiveDyno.hold(1, 1), 2);
            dyno.startLive();
            dyno.run(LiveDyno.hold(1, 1), 90);
            assertTrue(dyno.session.writes >= 1, lapses(dyno));
            assertArrayEquals(dyno.table0(dyno.start), dyno.table0(dyno.ecu.ram), "the rear table is never changed");
            assertNotEquals(dyno.ecuVe(dyno.start, 1, RPM_BINS[1], LOAD_BINS_KPA[1]),
                dyno.ecuVe(dyno.ecu.ram, 1, RPM_BINS[1], LOAD_BINS_KPA[1]), "the front table was written");
            if (keepArmed) {
                assertEquals(0, dyno.lapses, lapses(dyno));
                assertEquals(0, dyno.lapsedSeconds, 1e-9, lapses(dyno));
                assertTrue(dyno.suspended(), lapses(dyno));
            } else {
                assertTrue(Double.isNaN(dyno.firstSuspended), "never suspended: " + lapses(dyno));
            }
        }
    }

    @Test
    void afterStopNothingMoreIsSentAndTheSuspendEndsAbout20SecondsLater() throws IniParsingException {
        LiveDyno dyno = dyno(44, LEAN, true);
        dyno.run(LiveDyno.hold(1, 1), 2);
        dyno.startLive();
        dyno.run(LiveDyno.hold(1, 1), 45);
        dyno.writer.stop("Stopped.");
        double stoppedAt = dyno.time;
        int sent = dyno.keepArmedWrites.size();
        assertTrue(sent >= 1, lapses(dyno));
        int edits = dyno.ecu.edits;
        dyno.run(LiveDyno.hold(1, 1), 30);
        assertEquals(sent, dyno.keepArmedWrites.size(), "nothing after Stop");
        assertEquals(edits, dyno.ecu.edits);
        assertFalse(dyno.suspended());
        assertTrue(dyno.suspendedUntil <= stoppedAt + LiveDyno.SUSPEND_SECONDS + 1e-9,
            "the suspend ends at most 20 s after Stop: " + dyno.suspendedUntil + " after Stop at " + stoppedAt);
    }

    /**
     * With closed loop and trim learning on in the simulated tune, the ECU learns nothing during a kept session: the
     * trims stay as they were, the rich-only trim clear never begins (closed loop does not correct), the trim reads go
     * on and nothing waits for good. Without the detector the same old trim is cleared.
     */
    @Test
    void trimFeaturesWaitWithoutHangingWhileTheEcuLearnsNothing() throws IniParsingException {
        for (boolean detector : new boolean[]{true, false}) {
            for (boolean learning : new boolean[]{true, false}) {
                LiveDyno dyno = new LiveDyno(31, RIGHT, 0.3, true);
                dyno.detector = detector;
                dyno.closedLoop = true;
                dyno.learning = learning;
                dyno.modelWidebands();
                dyno.closedLoopDelay = 0;
                dyno.rescue = true;
                dyno.trims = new double[][][]{AutotuneTestModel.trims(-0.18), AutotuneTestModel.trims(0)};
                LiveDyno.Scenario power = LiveDyno.hold(3, 3);
                dyno.run(power, 5);
                dyno.startLive();
                int reads = dyno.trimReads;
                // Learning stops once the first keep-armed write reached the ECU, a tick after Start.
                dyno.run(power, 0.3);
                double[][][] before = dyno.ramTrims();
                dyno.run(power, 39.7);
                String what = (detector ? "detector on" : "detector off") + (learning ? ", learning" : "") + ": "
                    + lapses(dyno);
                assertTrue(dyno.writer.active(), what);
                assertFalse(dyno.clear.busy(), what);
                assertTrue(dyno.trimReads - reads >= 60, "trim reads go on: " + (dyno.trimReads - reads) + ", " + what);
                if (detector) {
                    assertEquals(0, dyno.lapses, what);
                    assertTrue(dyno.clear.records().isEmpty(), what);
                    assertTrue(java.util.Arrays.deepEquals(before, dyno.ramTrims()), "the trims stay: " + what);
                } else if (!learning) {
                    assertEquals(1, dyno.clear.records().size(), what);
                }
            }
        }
    }

    /**
     * A ride over several cells, no cut: with closed loop off in the simulated tune the suspend changes nothing on the
     * engine, so every cell is written the same with keep-armed as without it.
     */
    @Test
    void learningIsTheSameWithKeepArmed() throws IniParsingException {
        LiveDyno.Truth truth = (c, rpm, load) -> 1 + 0.06 * Math.sin(rpm / 700.0 + c) * Math.cos(load / 25.0);
        byte[][] written = new byte[2][];
        int kept = 0;
        for (boolean keepArmed : new boolean[]{true, false}) {
            LiveDyno dyno = dyno(45, truth, keepArmed);
            // On a link without time, keep-armed makes no upload wait: what differs is only what it decides.
            dyno.keepArmedLink = 0;
            LiveDyno.Scenario ride = ride();
            dyno.run(ride, 2);
            dyno.startLive();
            dyno.run(ride, 240);
            assertTrue(dyno.writer.active());
            assertTrue(dyno.session.writes >= 5, lapses(dyno));
            byte[] both = new byte[dyno.fields[0].getSize() + dyno.fields[1].getSize()];
            System.arraycopy(dyno.table0(dyno.ecu.working), 0, both, 0, dyno.fields[0].getSize());
            System.arraycopy(dyno.ecu.working.getRange(dyno.fields[1].getOffset(), dyno.fields[1].getSize()), 0, both,
                dyno.fields[0].getSize(), dyno.fields[1].getSize());
            written[keepArmed ? 0 : 1] = both;
            if (keepArmed) {
                kept = dyno.keepArmedWrites.size();
            }
        }
        assertTrue(kept >= 1, "keep-armed wrote " + kept + " times");
        assertTrue(Arrays.equals(written[0], written[1]), "every cell is written the same");
    }

    /** Holds on four cells, 20 s each, with 3 s sweeps between them; the throttle stays open. */
    private static LiveDyno.Scenario ride() {
        int[][] cells = {{1, 1}, {2, 2}, {1, 3}, {2, 1}};
        double hold = 20;
        double sweep = 3;
        return t -> {
            double cycle = hold + sweep;
            int index = (int) Math.floor(t / cycle) % cells.length;
            int[] from = cells[index];
            int[] to = cells[(index + 1) % cells.length];
            double inCycle = t % cycle;
            double share = inCycle < hold ? 0 : (inCycle - hold) / sweep;
            double rpm = RPM_BINS[from[1]] + (RPM_BINS[to[1]] - RPM_BINS[from[1]]) * share;
            double load = LOAD_BINS_KPA[from[0]] + (LOAD_BINS_KPA[to[0]] - LOAD_BINS_KPA[from[0]]) * share;
            return new double[]{rpm, load, 30, 0};
        };
    }
}
