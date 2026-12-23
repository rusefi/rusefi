package com.rusefi.ui.widgets.tune;

import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import static com.rusefi.ui.widgets.tune.VeLiveSessionTest.LOAD_FROM;
import static com.rusefi.ui.widgets.tune.VeLiveSessionTest.LOAD_TO;
import static com.rusefi.ui.widgets.tune.VeLiveSessionTest.PULL_FROM;
import static com.rusefi.ui.widgets.tune.VeLiveSessionTest.PULL_TO;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** [tag:ve_delay_per_table] Per-table delay models on the closed-loop dyno, with live writes. */
class VeDelayDynoTest {
    private static final int REAR = 0;
    private static final int FRONT = 1;
    /** The shortest model allowed: the standard less {@link VeDelayModel#MAX_SHORTER}. */
    private static final VeDelayModel SHORTEST = new VeDelayModel(
        VeDelayModel.DEFAULT.fixed - VeDelayModel.MAX_SHORTER, VeDelayModel.DEFAULT.cycles, VeDelayModel.DEFAULT.response);

    /**
     * Holds and pulls with live tuning writing one table only, so that the other's writes cannot move it; per tick what
     * the written table learned, was offered, wrote and showed.
     */
    private static List<String> liveTable(int table, Consumer<VeAutotuneEngine> setup) throws IniParsingException {
        return liveTable(table, dyno -> setup.accept(dyno.engine), false, new ArrayList<>());
    }

    private static List<String> liveTable(int table, Consumer<VeLiveDyno> setup, boolean both)
            throws IniParsingException {
        return liveTable(table, setup, both, new ArrayList<>());
    }

    /**
     * @param setup sets the dyno's plant and the engine's models up before the first frame
     * @param both live tuning writes both tables, not only {@code table}; the ticks then leave out what the shared
     *             write schedule decides when to look at: the writer's state and text, the session's write count and
     *             the table's wideband statuses, which the session takes in only at the ticks the writes may go
     * @param writes takes every write to {@code table}: "time table row col before after"
     */
    private static List<String> liveTable(int table, Consumer<VeLiveDyno> setup, boolean both, List<String> writes)
            throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(5, VeLiveSessionTest.SMOOTH, 0.3);
        setup.accept(dyno);
        Arrays.fill(dyno.writable, both);
        dyno.writable[table] = true;
        List<String> ticks = new ArrayList<>();
        dyno.onWrite = w -> {
            if ((int) w[1] == table) {
                writes.add(w[0] + " " + (int) w[1] + " " + (int) w[2] + " " + (int) w[3] + " " + w[4] + " " + w[5]);
            }
        };
        VeLiveDyno.Scenario[] parts = {VeLiveDyno.hold(1, 1), VeLiveDyno.hold(2, 3), VeLiveDyno.hold(3, 2),
            VeLiveDyno.hold(0, 1), VeLiveDyno.pulls(1000, PULL_FROM, PULL_TO, LOAD_FROM, LOAD_TO)};
        double[] seconds = {8, 8, 8, 8, 6 * 7.8};
        tick(dyno, VeLiveDyno.hold(1, 1), 2, table, ticks, writes, both);
        dyno.startLive();
        for (int i = 0; i < parts.length; i++) {
            tick(dyno, parts[i], seconds[i], table, ticks, writes, both);
        }
        assertTrue(dyno.session.writes > 5, "writes " + dyno.session.writes);
        return ticks;
    }

    private static void tick(VeLiveDyno dyno, VeLiveDyno.Scenario scenario, double seconds, int table,
                             List<String> ticks, List<String> writes, boolean both) {
        double end = dyno.time + seconds;
        while (dyno.time < end) {
            dyno.run(scenario, Math.min(VeLiveDyno.TICK, end - dyno.time));
            VeAutotune tune = dyno.tunes.get(table);
            StringBuilder s = new StringBuilder();
            s.append(dyno.time).append(' ').append(writes).append(' ').append(Arrays.toString(tune.rejectSeconds))
                .append(' ').append(dyno.engine.judgedTime(table)).append(' ')
                .append(dyno.guard.lean(table, dyno.time)).append(' ').append(false);
            if (dyno.session != null && !both) {
                VeLiveSession session = dyno.session;
                s.append(' ').append(dyno.writer.state()).append(' ').append(dyno.writer.message());
                s.append(' ').append((String) null).append(' ').append(session.removalStop(table)).append(' ')
                    .append(session.writes);
            }
            for (int row = 0; row < tune.ve.y.length; row++) {
                for (int col = 0; col < tune.ve.x.length; col++) {
                    VeCellProposal p = dyno.session != null ? dyno.session.proposal(table, row, col)
                        : tune.proposal(row, col);
                    s.append(' ').append(tune.hits(row, col)).append('/').append(tune.seconds(row, col)).append('/')
                        .append(tune.lastData(row, col)).append('/').append(p.status).append('/').append(p.factor)
                        .append('/').append(p.weight).append('/').append(p.newVe);
                }
            }
            ticks.add(s.toString());
        }
    }

    /**
     * R3 with live writes: the rear on the standard beside the front on the longest or the shortest model allowed
     * learns, is offered, writes and shows exactly what it does with both on the standard, tick for tick (its judged
     * time included); and the same swapped.
     */
    @Test
    void aWrittenTableIsUnmovedByTheOtherTablesLongDelay() throws IniParsingException {
        for (int table : new int[]{REAR, FRONT}) {
            int other = 1 - table;
            List<String> standard = liveTable(table, engine -> {
            });
            for (VeDelayModel model : new VeDelayModel[]{VeDelayModel.LONGEST, SHORTEST}) {
                List<String> beside = liveTable(table, engine -> engine.setDelayModel(other, model));
                assertTickForTick(standard, beside, "table " + table + " beside " + model);
            }
            // The table on the longest model is not the same: the test can tell.
            List<String> itself = liveTable(table, engine -> engine.setDelayModel(table, VeDelayModel.LONGEST));
            assertNotEquals(standard, itself);
        }
    }

    private static void assertTickForTick(List<String> expected, List<String> actual, String what) {
        assertEquals(expected.size(), actual.size(), what);
        for (int i = 0; i < expected.size(); i++) {
            assertEquals(expected.get(i), actual.get(i), what + ", tick " + i);
        }
    }

    /**
     * A slow table's writes run on its own clock: a front whose wideband truly is as slow as the longest model, on that
     * model and the only table written, learns, is offered, writes, judges its wideband and shows exactly the same
     * whether the rear is on the standard or on the front's own model, tick for tick; and the same swapped. On the
     * clock of the faster table its cells would count as passed and held before its own data was in.
     */
    @Test
    void aSlowTablesWritesRunOnItsOwnJudgedTime() throws IniParsingException {
        for (int table : new int[]{REAR, FRONT}) {
            int other = 1 - table;
            Consumer<VeLiveDyno> slowPlant = dyno -> {
                dyno.transport[table] = VeDelayModel.LONGEST.fixed - 0.2;
                dyno.transportCycles[table] = VeDelayModel.LONGEST.cycles;
                dyno.sensorLag[table] = 0.2;
                dyno.engine.setDelayModel(table, VeDelayModel.LONGEST);
            };
            List<String> sameClock = liveTable(table, slowPlant.andThen(
                dyno -> dyno.engine.setDelayModel(other, VeDelayModel.LONGEST)), false);
            List<String> standardBeside = liveTable(table, slowPlant, false);
            assertTickForTick(sameClock, standardBeside, "slow table " + table);
        }
    }

    /**
     * The scope of R3 when both tables are written: they share one write schedule (one write at most every
     * {@link VeLiveWriter#WRITE_INTERVAL} where no table counts the averaged hold, one write in flight), which is the
     * console's behaviour on the standard model and stays. The rear on the standard beside a front on the longest
     * model learns and is offered exactly what it is with both on the standard, tick for tick, until the first of its
     * writes that the other table's writes move; that write is the same cell and value, moved by at most the write
     * interval. After it the rear's own data differ, as after any other write time. The session judges whether the
     * rear's wideband reacts to added fuel only at the ticks the writes may go, so beside the other table's writes that
     * status can change at another tick.
     */
    @Test
    void bothTablesWrittenShareOnlyTheWriteSchedule() throws IniParsingException {
        List<String> standardWrites = new ArrayList<>();
        List<String> standard = liveTable(REAR, dyno -> {
        }, true, standardWrites);
        List<String> besideWrites = new ArrayList<>();
        List<String> beside = liveTable(REAR, dyno -> dyno.engine.setDelayModel(FRONT, VeDelayModel.LONGEST), true,
            besideWrites);
        int moved = 0;
        while (moved < Math.min(standardWrites.size(), besideWrites.size())
                && standardWrites.get(moved).equals(besideWrites.get(moved))) {
            moved++;
        }
        // The second rear write already moves: the front's writes come sooner since a cell 3 % or more off is due
        // from 10 readings (it was the fifth).
        assertTrue(moved >= 1 && moved < standardWrites.size(), "first moved rear write " + moved + ": "
            + standardWrites + " / " + besideWrites);
        String[] was = standardWrites.get(moved).split(" ");
        String[] now = besideWrites.get(moved).split(" ");
        double shift = Double.parseDouble(now[0]) - Double.parseDouble(was[0]);
        System.out.println(String.format(Locale.ROOT, "rear write %d moved by %.2f s: %s -> %s", moved, shift,
            standardWrites.get(moved), besideWrites.get(moved)));
        assertEquals(String.join(" ", Arrays.copyOfRange(was, 1, was.length)),
            String.join(" ", Arrays.copyOfRange(now, 1, now.length)), "the same cell and value");
        assertTrue(Math.abs(shift) <= VeLiveWriter.WRITE_INTERVAL + VeLiveDyno.TICK, "shift " + shift);
        double movedAt = Math.min(Double.parseDouble(was[0]), Double.parseDouble(now[0]));
        int ticks = 0;
        for (int i = 0; i < standard.size(); i++) {
            double time = Double.parseDouble(standard.get(i).substring(0, standard.get(i).indexOf(' ')));
            if (time >= movedAt) {
                break;
            }
            assertEquals(standard.get(i), beside.get(i), "rear beside a slow front, both written, tick " + i);
            ticks++;
        }
        // 121 ticks the same up to the moved write (more than 200 when it was the fifth).
        assertTrue(ticks >= 121, "ticks compared " + ticks);
    }

    /**
     * [tag:ve_reversion_adds_fuel] The high row and the row below cell by cell, with exhaust reversion at high load on
     * the rear (reading lean by 7 %, chattering, where it truly runs 7 % rich; the reversion check flags readings of
     * both cylinders there, and the front gets fuel on flagged readings alone) and only
     * {@code table} written, then pulls through the high row; the other table on {@code other}. With uploads longer than
     * 1 s the part load reads lean and cell 1/3 collects its data while locked until a write of flagged readings alone
     * uploads, so that its addition waits behind it. Per tick what the table learned into both statistics
     * (the flagged lean ones with their newest data and the fuel added on flagged readings), was offered, wrote and
     * showed; {@code flaggedOnly} counts the writes of flagged readings alone that went out, {@code queued} the ticks
     * that ended with additions waiting for an upload of flagged readings alone.
     */
    private static List<String> flaggedAtHighLoad(int table, VeDelayModel other, double upload, int[] flaggedOnly,
                                                  int[] queued) throws IniParsingException {
        boolean queue = upload > 1;
        VeLiveDyno.Truth truth = (c, rpm, load) -> c == REAR && load >= 80 ? 0.93 : queue && load < 60 ? 1.08
            : VeLiveSessionTest.SMOOTH.ratio(c, rpm, load);
        VeLiveDyno dyno = new VeLiveDyno(2, truth, upload);
        dyno.stft = true;
        dyno.reversion = (c, time, rpm, load, reading) -> c != REAR || load < 80 ? reading
            : reading * 1.07 + ((long) Math.floor(time / 0.025) % 2 == 0 ? 0.06 : -0.06);
        dyno.engine.setDelayModel(1 - table, other);
        Arrays.fill(dyno.writable, false);
        dyno.writable[table] = true;
        List<String> writes = new ArrayList<>();
        dyno.onWrite = w -> writes.add(w[0] + " " + (int) w[1] + " " + (int) w[2] + " " + (int) w[3] + " " + w[4]
            + " " + w[5]);
        List<String> ticks = new ArrayList<>();
        VeLiveSession.Write[] seen = {null};
        double[] span = {8};
        Consumer<VeLiveDyno.Scenario> run = scenario -> {
            double end = dyno.time + span[0];
            while (dyno.time < end) {
                dyno.run(scenario, VeLiveDyno.TICK);
                VeAutotune tune = dyno.tunes.get(table);
                StringBuilder s = new StringBuilder();
                s.append(dyno.time).append(' ').append(writes).append(' ').append(Arrays.toString(tune.rejectSeconds))
                    .append(' ').append(tune.reversionLearnedSeconds).append(' ').append(dyno.engine.judgedTime(table));
                if (dyno.session != null) {
                    VeLiveSession.Write sent = dyno.session.lastSentForUnitTest;
                    if (sent != null && sent != seen[0]) {
                        seen[0] = sent;
                        flaggedOnly[0] += sent.flaggedOnly() ? 1 : 0;
                        s.append(sent.flaggedOnly() ? " sent flagged only" : " sent");
                    }
                    VeLiveSession.Write waiting = dyno.writer.waitingForUnitTest();
                    if (waiting != null) {
                        queued[0]++;
                        for (VeLiveSession.Change c : waiting.changes) {
                            s.append(" waits ").append(c.row).append('/').append(c.col).append(' ').append(c.newVe)
                                .append(c.flagged ? " flagged" : "");
                        }
                    }
                    s.append(' ').append(dyno.writer.state()).append(' ').append(dyno.writer.message()).append(' ')
                        .append(dyno.session.removalStop(table));
                }
                for (int row = 0; row < tune.ve.y.length; row++) {
                    for (int col = 0; col < tune.ve.x.length; col++) {
                        VeCellProposal p = dyno.session != null ? dyno.session.proposal(table, row, col)
                            : tune.proposal(row, col);
                        VeCellStatistics.Summary lean = tune.leanStats.summary(row, col);
                        s.append(' ').append(tune.hits(row, col)).append('/').append(tune.lastData(row, col))
                            .append('/').append(lean.hits).append('/').append(lean.factor).append('/')
                            .append(lean.weight).append('/').append(tune.leanLastData(row, col)).append('/')
                            .append(tune.flaggedFuel(row, col)).append('/').append(p.status).append('/')
                            .append(p.factor).append('/').append(p.newVe);
                    }
                }
                ticks.add(s.toString());
            }
        };
        VeAutotune written = dyno.tunes.get(table);
        if (queue) {
            // Cell 1/3 collects lean data while locked; it is unlocked once a write of flagged readings alone uploads.
            written.setLocked(1, 3, true);
            run.accept(VeLiveDyno.hold(1, 3));
        }
        run.accept(VeLiveDyno.hold(VeReversionHighLoadTest.HIGH_ROW, 0));
        dyno.startLive();
        if (queue) {
            span[0] = VeLiveDyno.TICK;
            while (!(dyno.writer.inFlight() && dyno.session.lastSentForUnitTest != null
                    && dyno.session.lastSentForUnitTest.flaggedOnly()) && dyno.time < 40) {
                run.accept(VeLiveDyno.hold(VeReversionHighLoadTest.HIGH_ROW, 0));
            }
            written.setLocked(1, 3, false);
            span[0] = 8;
        }
        for (int col = 0; col < VeAutotuneTestModel.RPM_BINS.length; col++) {
            run.accept(VeLiveDyno.hold(VeReversionHighLoadTest.HIGH_ROW, col));
            run.accept(VeLiveDyno.hold(VeReversionHighLoadTest.HIGH_ROW - 1, col));
        }
        // Pulls through the high row: decisions on when the engine went past a cell.
        span[0] = 6 * ((4800 - 1200) / 1000.0 + 4.5);
        run.accept(VeLiveDyno.pulls(1000, 1200, 4800, 80, 95));
        assertTrue(written.reversionLearnedSeconds > 0, "table " + table + " learns flagged readings");
        return ticks;
    }

    /**
     * R3 where flagged lean readings are learned at high load: the table on the standard, the only one written, learns
     * the same flagged lean statistics, is offered the same and writes at the same ticks, its writes of flagged readings
     * alone and, with uploads of 1.5 s, the additions that wait behind them included, whether the other table is on
     * the standard, the longest or the shortest model; and the same swapped.
     */
    @Test
    void flaggedLeanLearningAtHighLoadIsUnmovedByTheOtherTablesModel() throws IniParsingException {
        int flaggedWrites = 0;
        int queuedTicks = 0;
        for (double upload : new double[]{0.3, 1.5}) {
            for (int table : new int[]{REAR, FRONT}) {
                int[] flaggedOnly = {0};
                int[] queued = {0};
                List<String> standard = flaggedAtHighLoad(table, VeDelayModel.DEFAULT, upload, flaggedOnly, queued);
                flaggedWrites += flaggedOnly[0];
                queuedTicks += upload > 1 ? queued[0] : 0;
                for (VeDelayModel model : new VeDelayModel[]{VeDelayModel.LONGEST, SHORTEST}) {
                    List<String> beside = flaggedAtHighLoad(table, model, upload, new int[1], new int[1]);
                    assertTickForTick(standard, beside, "table " + table + " beside " + model + ", uploads " + upload);
                }
            }
        }
        assertTrue(flaggedWrites > 0, "writes of flagged readings alone go out");
        assertTrue(queuedTicks > 0, "additions wait behind an upload of flagged readings alone");
    }

    /** Worst error of one cylinder's fuel along the pull, and its worst lean share. */
    private static double[] pullError(VeLiveDyno dyno, int c, double from, double to) {
        double worst = 0;
        double lean = 0;
        for (double rpm = from; rpm <= to; rpm += 25) {
            double load = LOAD_FROM + (LOAD_TO - LOAD_FROM) * (rpm - PULL_FROM) / (PULL_TO - PULL_FROM);
            double error = dyno.pointError(c, rpm, load);
            worst = Math.max(worst, Math.abs(error));
            lean = Math.max(lean, -error);
        }
        return new double[]{worst, lean};
    }

    /**
     * Records the error the standard model leaves today on a front cylinder whose true delay is 0.14 s + 2.0 cycles (the
     * rear's plant stays as the dyno has it): after 20 pulls of 600 or 1000 rpm/s the front's fuel along the pull is off
     * by 0.8 and 1.0 % at worst, on the rich side (it is never more than 0.6 % lean), 1.6 and 1.8 times the rear's
     * error. (1.3 % and about twice the rear's before a written cell kept half of its data.)
     */
    @Test
    void aSlowFrontOnTheStandardModelIsLearnedWrongOnPulls() throws IniParsingException {
        double[] rates = {600, 1000};
        double[] today = {0.0082, 0.0104};
        for (int r = 0; r < rates.length; r++) {
            double rate = rates[r];
            VeLiveDyno dyno = new VeLiveDyno(3, VeLiveSessionTest.SMOOTH, 0.3);
            dyno.transport[FRONT] = 0.14;
            dyno.transportCycles[FRONT] = 2.0;
            double learned = VeLiveSessionTest.pulls(dyno, rate, 20);
            double[] rear = pullError(dyno, REAR, PULL_FROM, 4100);
            double[] front = pullError(dyno, FRONT, PULL_FROM, 4100);
            String what = String.format(Locale.ROOT, "%.0f rpm/s: learned %.3f, rear %.4f / lean %.4f, front %.4f / lean "
                + "%.4f", rate, learned, rear[0], rear[1], front[0], front[1]);
            System.out.println(what);
            assertTrue(learned > 0.9, what);
            assertTrue(rear[0] < 0.008, what);
            // Today's error on the front: about 1.6 to 1.8 times the rear's.
            assertTrue(front[0] > 1.5 * rear[0], what);
            assertEquals(today[r], front[0], 0.001, what);
            assertTrue(front[1] < 0.006, what);
        }
    }
}
