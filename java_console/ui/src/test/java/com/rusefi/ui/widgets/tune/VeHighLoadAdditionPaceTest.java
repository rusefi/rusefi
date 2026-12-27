package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * [tag:ve_high_load_addition_now] A clean addition due in a high-load row goes out on the next tick with no write in
 * flight, outside the decisions' one-second pace; removals and everything below high load keep the pace.
 */
class VeHighLoadAdditionPaceTest {
    private static String seen(List<double[]> writes) {
        StringBuilder text = new StringBuilder();
        for (double[] w : writes) {
            text.append(String.format(Locale.ROOT, " %.3f:%d/%d/%d %.1f->%.1f", w[0], (int) w[1], (int) w[2],
                (int) w[3], w[4], w[5]));
        }
        return text.toString();
    }

    /** The clean additions due now in the high-load rows, as the session offers them. */
    private static List<VeLiveSession.Change> highLoadDue(VeLiveDyno dyno) {
        List<VeLiveSession.Change> due = new ArrayList<>();
        VeLiveSession.Write adding = dyno.session.adding(dyno.engine.judgedTimes(), null, false);
        if (adding != null) {
            for (VeLiveSession.Change change : adding.changes) {
                if (!change.flagged && dyno.session.highLoad(change.table, change.row)) {
                    due.add(change);
                }
            }
        }
        return due;
    }

    /**
     * The reviewer's case: rear pulls through the high rows, really lean at high load, with reversion and STFT, where
     * the rear's 90 kPa / 2000 rpm cell became due for +15 % 0.25 s after a write of its neighbour and went out a
     * second after that write. Every clean high-load addition that is due on a tick with no write in flight goes out
     * on the next tick, and that cell's first addition goes out on the tick after it first became due. The write
     * before it is the neighbour's removal at 49.530 s, 2.2 s earlier: in a warning row that removal waits for the
     * neighbour's readings since its last write to read rich ([tag:ve_removal_waits_for_since_write]), and the
     * neighbour gets no addition at 51.030 s that would come right before.
     */
    @Test
    void aHighLoadAdditionDueSoonAfterAWriteGoesOutWithoutThePaceWait() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(7, VeReversionHighLoadTest.LEAN_HIGH, 0.3);
        dyno.stft = true;
        dyno.reversion = VeReversionHighLoadTest.lean(80, 200);
        List<double[]> writes = new ArrayList<>();
        dyno.onWrite = writes::add;
        dyno.run(VeLiveDyno.hold(2, 0), 2);
        dyno.startLive();
        int due = 0;
        double firstDue = Double.NaN;
        StringBuilder missed = new StringBuilder();
        for (int row = 2; row <= 3; row++) {
            for (int col = 0; col < VeAutotuneTestModel.RPM_BINS.length; col++) {
                double end = dyno.time + 8;
                while (dyno.time < end - 1e-9) {
                    List<VeLiveSession.Change> dueNow = dyno.writer.inFlight() ? new ArrayList<>() : highLoadDue(dyno);
                    boolean waiting = !dueNow.isEmpty();
                    if (Double.isNaN(firstDue) && dueNow.stream().anyMatch(c -> c.table == 0
                            && c.row == VeReversionHighLoadTest.HIGH_ROW && c.col == 1)) {
                        firstDue = dyno.time;
                    }
                    int edits = dyno.ecu.edits;
                    dyno.run(VeLiveDyno.hold(row, col), VeLiveDyno.TICK);
                    if (waiting) {
                        due++;
                        if (dyno.ecu.edits == edits) {
                            missed.append(String.format(Locale.ROOT, " %.3f", dyno.time));
                        }
                    }
                }
            }
        }
        assertTrue(due > 0);
        assertEquals("", missed.toString(), due + " ticks with a high-load addition due;" + seen(writes));
        int first = -1;
        for (int i = 0; i < writes.size() && first < 0; i++) {
            double[] w = writes.get(i);
            if (w[1] == 0 && w[2] == VeReversionHighLoadTest.HIGH_ROW && w[3] == 1) {
                first = i;
            }
        }
        assertTrue(first > 0, seen(writes));
        assertTrue(writes.get(first)[5] > writes.get(first)[4], seen(writes));
        double at = writes.get(first)[0];
        assertTrue(at - firstDue <= 2 * VeLiveDyno.TICK + 1e-9, "the addition at " + at + " first due at " + firstDue
            + seen(writes));
    }

    /**
     * The rear runs 8 % lean at 90 kPa, so with 1 % steps a high-load addition is due after nearly every upload; a
     * cell 8 % rich at 50 kPa, ridden before Start, becomes due when it is unlocked. The additions go out between the
     * decisions, the removal of the rear (the table that gets the stream) still waits for the decisions' pace and goes
     * out no later than one pace plus one tick after it became due.
     */
    @Test
    void aRemovalStillWaitsForThePaceAndAStreamOfHighLoadAdditionsDoesNotHoldItBack() throws IniParsingException {
        for (double unlockAfter = 0; unlockAfter < 1; unlockAfter += 0.25) {
            double upload = 0.3;
            VeLiveDyno dyno = new VeLiveDyno(17, (c, rpm, load) -> load > 80 ? c == 0 ? 1.08 : 1 : load < 60 && rpm
                < 2500 ? 0.92 : 1, upload);
            double[] percents = VeOldLimits.LIMITS.percents();
            percents[VeLimits.Setting.STEP.ordinal()] = 1;
            percents[VeLimits.Setting.SESSION.ordinal()] = 50;
            percents[VeLimits.Setting.STEP_RICHER_HIGH_LOAD.ordinal()] = 1;
            dyno.limit(VeOldLimits.LIMITS.withPercents(percents));
            dyno.pollHz = 25;
            dyno.run(VeLiveDyno.hold(1, 1), 3);
            dyno.run(VeLiveDyno.hold(VeReversionHighLoadTest.HIGH_ROW, 2), 2);
            for (VeAutotune tune : dyno.tunes) {
                tune.setLocked(1, 1, true);
            }
            dyno.startLive();
            List<double[]> writes = new ArrayList<>();
            dyno.onWrite = writes::add;
            dyno.run(VeLiveDyno.hold(VeReversionHighLoadTest.HIGH_ROW, 2), 4);
            double last = writes.isEmpty() ? dyno.time : writes.get(writes.size() - 1)[0];
            while (dyno.time < last + unlockAfter) {
                dyno.run(VeLiveDyno.hold(VeReversionHighLoadTest.HIGH_ROW, 2), VeLiveDyno.TICK);
            }
            for (VeAutotune tune : dyno.tunes) {
                tune.setLocked(1, 1, false);
            }
            double unlocked = dyno.time;
            int from = writes.size();
            double removal = Double.NaN;
            double paceBefore = Double.NaN;
            while (Double.isNaN(removal) && dyno.time < unlocked + 6) {
                double pace = dyno.writer.sentAtForUnitTest();
                int count = writes.size();
                dyno.run(VeLiveDyno.hold(VeReversionHighLoadTest.HIGH_ROW, 2), VeLiveDyno.TICK);
                for (int i = count; i < writes.size(); i++) {
                    double[] w = writes.get(i);
                    // The rear's removal: the rear's table gets the stream of high-load additions.
                    if (w[5] < w[4] && w[1] == 0 && w[2] == 1 && w[3] == 1) {
                        removal = w[0];
                        paceBefore = pace;
                    }
                }
            }
            String text = "unlocked at " + unlocked + ":" + seen(writes.subList(from, writes.size()));
            assertFalse(Double.isNaN(removal), text);
            assertTrue(removal - paceBefore >= VeLiveWriter.WRITE_INTERVAL - 1e-9, "the removal at " + removal
                + " waits for the pace from " + paceBefore + "; " + text);
            // The stream's writes move no pace and unsettle only their own cells: the rear's removal goes out within
            // one pace and one tick, here with no upload of its own table in its way.
            assertTrue(removal - unlocked <= VeLiveWriter.WRITE_INTERVAL + VeLiveDyno.TICK + 1e-9,
                "the removal " + (removal - unlocked) + " s after it became due; " + text);
            boolean between = false;
            double previous = Double.NaN;
            for (double[] w : writes) {
                if (w[2] == VeReversionHighLoadTest.HIGH_ROW && w[5] > w[4] && w[0] - previous > 0
                    && w[0] - previous < VeLiveWriter.WRITE_INTERVAL - 0.2) {
                    between = true;
                }
                previous = w[0];
            }
            assertTrue(between, "high-load additions go out between the decisions; " + seen(writes));
        }
    }

    /**
     * [tag:ve_kept_data_never_holds_fuel] The reviewer's case at session level: rear 90 kPa / 2000 rpm, 10 % lean on
     * 100 readings, is written half way (52.5); then the engine needs 62. On the 2nd reading since (5 samples: a
     * 0.1 s reading counts 2.5 there, [tag:ve_high_load_real_time]), the offered proposal (+18 % on 2 readings) is not
     * due by its weight, the cell's other addition (all of its data, +4.8 %) is, and the session writes the cell.
     */
    @Test
    void aWrittenHighLoadCellIsDueWhenItsOtherAdditionIsDue() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage working = VeAutotuneTestModel.image(true);
        VeAutotune tune = new VeAutotune(ini, working, ini.getVeAnalyzeMaps().get(0));
        tune.setLimits(VeLimits.DEFAULTS);
        int row = VeReversionHighLoadTest.HIGH_ROW;
        int col = 1;
        double[] time = {0};
        feed(tune, row, col, 55, 100, time);
        tune.writeVe(working, row, col, 52.5);
        assertEquals(1, tune.reloadVe(working, time[0]).size());
        VeLiveSession session = new VeLiveSession(Collections.singletonList(tune), new boolean[]{true}, working,
            VeLimits.DEFAULTS);
        feed(tune, row, col, 62, 2, time);
        VeCellProposal offered = session.proposal(0, row, col);
        assertTrue(offered.newVe > offered.oldVe, "offered adds fuel");
        assertTrue(offered.weight < session.dueWeight(0, offered), "offered " + offered.weight + " of "
            + session.dueWeight(0, offered));
        VeCellProposal other = tune.otherAddition(row, col, 0, false, false, VeLimits.DEFAULTS);
        assertTrue(other != null && other.weight >= session.dueWeight(0, other), "the other addition is due by weight");
        double now = time[0] - VeAutotune.NOMINAL_FRAME_SECONDS;
        assertTrue(tune.holdingStill(now, row, col), "the point holds");
        assertTrue(session.due(0, row, col, now), "due by the other addition");
    }

    private static void feed(VeAutotune tune, int row, int col, double needed, int frames, double[] time) {
        for (int i = 0; i < frames; i++) {
            double ve = tune.ve.values[row][col];
            double lambda = needed / ve;
            Map<String, Double> point = VeAutotuneTestModel.frame(true, VeAutotuneTestModel.RPM_BINS[col],
                VeAutotuneTestModel.LOAD_BINS_KPA[row], lambda, lambda);
            point.put("currentVe", ve);
            assertTrue(tune.learn(point, lambda, lambda, null, null, false, true, VeAutotune.NOMINAL_FRAME_SECONDS,
                time[0]), () -> "rejected: " + tune.reason);
            time[0] += VeAutotune.NOMINAL_FRAME_SECONDS;
        }
    }

    /**
     * [tag:ve_reversion_adds_fuel] An addition that rests only on flagged readings keeps the decisions' pace: the
     * session never offers it among the additions that go out outside the pace, also on the ticks where it is due with
     * no write in flight. The reviewer's run, rear lean at high load with exhaust reversion, seed 404: with 0.1 s
     * readings counting the time they cover there ([tag:ve_high_load_real_time]) every addition of seed 403 rests on
     * clean readings.
     */
    @Test
    void anAdditionOnFlaggedReadingsAloneKeepsThePace() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(404, VeReversionHighLoadTest.LEAN_HIGH, 0.3);
        dyno.stft = true;
        dyno.reversion = VeReversionHighLoadTest.lean(80, 200);
        dyno.run(VeLiveDyno.hold(2, 0), 2);
        dyno.startLive();
        int flagged = 0;
        int clean = 0;
        for (int row = 2; row <= 3; row++) {
            for (int col = 0; col < VeAutotuneTestModel.RPM_BINS.length; col++) {
                double end = dyno.time + 8;
                while (dyno.time < end - 1e-9) {
                    if (!dyno.writer.inFlight()) {
                        double[] judged = dyno.engine.judgedTimes();
                        VeLiveSession.Write adding = dyno.session.adding(judged, null, false);
                        VeLiveSession.Write now = dyno.session.highLoadAdding(judged);
                        for (VeLiveSession.Change change : adding == null
                                ? Collections.<VeLiveSession.Change>emptyList() : adding.changes) {
                            if (!dyno.session.highLoad(change.table, change.row)) {
                                continue;
                            }
                            boolean out = now != null && now.changes.stream().anyMatch(c -> c.table == change.table
                                && c.row == change.row && c.col == change.col);
                            if (change.flagged) {
                                flagged++;
                                assertFalse(out, String.format(Locale.ROOT, "%.3f: flagged %d/%d/%d sent outside the "
                                    + "pace", dyno.time, change.table, change.row, change.col));
                            } else {
                                clean++;
                                assertTrue(out, String.format(Locale.ROOT, "%.3f: clean %d/%d/%d", dyno.time,
                                    change.table, change.row, change.col));
                            }
                        }
                    }
                    dyno.run(VeLiveDyno.hold(row, col), VeLiveDyno.TICK);
                }
            }
        }
        assertTrue(flagged > 0 && clean > 0, flagged + " flagged, " + clean + " clean");
    }

    /** The Start window says how often fuel changes: at high load as soon as it is due, else once a second. */
    @Test
    void theStartWindowSaysHighLoadFuelGoesOutAsSoonAsItIsDue() {
        String text = VeLiveWindow.WRITES_SECOND_APART;
        assertFalse(text.contains("at most one change per second"), text);
        assertTrue(text.contains("fuel is added at high load as soon as a cell needs it; every other change goes out "
            + "at most once a second"), text);
    }
}
