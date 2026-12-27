package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.RPM_BINS;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Live tuning on the simulated engine with the limits the tab ships with does exactly what the references in
 * {@code live-reference/} hold: every edit, every decision, every status change and the whole end state of both tables.
 * Each scenario runs at the default leave-alone band and at 5 %, 25 frames a second, with the rear and the front table
 * off in different directions. {@link VeLiveReference} says how to compare and how to record; the paths that only the
 * tab has are in {@link VeLivePaneReferenceTraceTest}.
 */
class VeLiveReferenceTraceTest {
    /** The leave-alone band every scenario runs at besides the default, in percent. */
    static final double WIDE_BAND = 5;
    private static final double UPLOAD = 0.3;
    /** In {@link #fuelThatComesOutRightAfterAStreamOfHighLoadAdditions}, when the readings turn rich after Start. */
    private static final double FLIP = 6.4;
    /** Load breakpoints with a row exactly where high load starts by default. */
    private static final double[] EDGE_LOADS = {40, 60, 75, 90};

    /** The rear needs 7 to 13 % more fuel and the front 5 to 11 % less, a little different from cell to cell. */
    private static final VeLiveDyno.Truth OFF = (c, rpm, load) -> (c == 0 ? 1.10 : 0.92)
        + 0.03 * StrictMath.sin(rpm / 900 + load / 30 + c);
    private static final VeLiveDyno.Truth RIGHT = (c, rpm, load) -> 1;

    private interface Ride {
        void run(Trace trace) throws IniParsingException;
    }

    private interface DynoFor {
        VeLiveDyno dyno() throws IniParsingException;
    }

    /** The limits as the tab takes them from settings that hold none. */
    private static VeLimits shipped() {
        return VeLimits.load(new Node());
    }

    private static void scenario(String name, DynoFor dynos, Ride ride) throws IOException, IniParsingException {
        scenario(name, shipped(), dynos, ride);
    }

    /** Runs the scenario at the default band and at {@link #WIDE_BAND} and checks both traces. */
    private static void scenario(String name, VeLimits limits, DynoFor dynos, Ride ride)
            throws IOException, IniParsingException {
        VeLiveReference.check(name + "-band-2", trace(limits, dynos, ride));
        VeLiveReference.check(name + "-band-5", trace(limits.withDoneWithin(WIDE_BAND), dynos, ride));
        VeLiveReference.failWhenRecording();
    }

    private static List<String> trace(VeLimits limits, DynoFor dynos, Ride ride) throws IniParsingException {
        Trace trace = new Trace(dynos.dyno(), limits);
        ride.run(trace);
        return trace.finish();
    }

    private static DynoFor dyno(long seed, VeLiveDyno.Truth truth) {
        return () -> new VeLiveDyno(seed, truth, UPLOAD);
    }

    private static DynoFor edgeDyno(long seed, VeLiveDyno.Truth truth) {
        return () -> new VeLiveDyno(seed, truth, UPLOAD, false, RPM_BINS, EDGE_LOADS);
    }

    private static VeLiveDyno.Scenario point(double rpm, double load) {
        return t -> new double[]{rpm, load, 30, 0};
    }

    /** A point inside the square between cell (row, col) and the next ones, this share of the way in rpm and load. */
    private static VeLiveDyno.Scenario inside(int row, int col, double rpmShare, double loadShare) {
        return point(RPM_BINS[col] + rpmShare * (RPM_BINS[col + 1] - RPM_BINS[col]),
            LOAD_BINS_KPA[row] + loadShare * (LOAD_BINS_KPA[row + 1] - LOAD_BINS_KPA[row]));
    }

    /** One run on the dyno with everything live tuning does written down. */
    private static final class Trace {
        final VeLiveDyno dyno;
        final List<String> lines = new ArrayList<>();
        /** Every cell of every edit: {time, table, row, col, VE before, VE after}. */
        final List<double[]> edits = new ArrayList<>();
        private final VeLiveReference.Follower follower;
        private int keepAsked;
        private int keepReached;
        private int editsSeen;
        private int trimWritesSeen;
        private int clearsSeen;
        private String clearStep = "IDLE";

        Trace(VeLiveDyno dyno, VeLimits limits) {
            this.dyno = dyno;
            dyno.limit(limits);
            for (VeAutotune tune : dyno.tunes) {
                tune.setBandInForce(limits.doneWithinPercent);
            }
            dyno.pollHz = 25;
            lines.add(VeLiveReference.limits(limits));
            lines.add("rpm " + Arrays.toString(dyno.rpmBins) + " load " + Arrays.toString(dyno.loadBins));
            dyno.onWrite = w -> {
                edits.add(w);
                lines.add(VeLiveReference.edit(dyno.ecu.edits + 1, w[0], (int) w[1], (int) w[2], (int) w[3], w[4],
                    w[5]));
            };
            follower = new VeLiveReference.Follower(dyno.tunes, lines);
        }

        void run(VeLiveDyno.Scenario where, double seconds) {
            double end = dyno.time + seconds;
            while (dyno.time < end - 1e-9) {
                tick(where);
            }
        }

        /** One tick of the writer. */
        void tick(VeLiveDyno.Scenario where) {
            dyno.run(where, VeLiveDyno.TICK);
            follower.tick(dyno.time, dyno.writer);
            if (dyno.ecu.edits != editsSeen) {
                editsSeen = dyno.ecu.edits;
                lines.add("edits " + editsSeen + " undo steps " + dyno.ecu.undoSteps);
            }
            for (; keepAsked < dyno.keepArmedTries.size(); keepAsked++) {
                lines.add("keep-armed asked t " + VeLiveReference.number(dyno.keepArmedTries.get(keepAsked)));
            }
            for (; keepReached < dyno.keepArmedWrites.size(); keepReached++) {
                lines.add("keep-armed reached t " + VeLiveReference.number(dyno.keepArmedWrites.get(keepReached))
                    + " same bytes " + dyno.keepArmedSame.get(keepReached));
            }
            for (; trimWritesSeen < dyno.trimWrites.size(); trimWritesSeen++) {
                double[] w = dyno.trimWrites.get(trimWritesSeen);
                lines.add("trim write t " + VeLiveReference.number(dyno.time) + " bank " + (int) w[0] + " c" + (int) w[2]
                    + " r" + (int) w[1] + " " + VeLiveReference.number(w[4]) + " -> " + VeLiveReference.number(w[3]));
            }
            if (dyno.clear != null) {
                String step = dyno.clear.step().name();
                if (!step.equals(clearStep)) {
                    clearStep = step;
                    lines.add("trim clear t " + VeLiveReference.number(dyno.time) + " " + step);
                }
                for (; clearsSeen < dyno.clear.records().size(); clearsSeen++) {
                    VeTrimClear.Record r = dyno.clear.records().get(clearsSeen);
                    lines.add("trim clear ended t " + VeLiveReference.number(dyno.time) + " table " + r.table + " planned "
                        + r.planned.size() + " sent " + r.sent + " written " + r.written + " cleared " + r.cleared
                        + " checked " + r.checked + " refused " + r.refused + " save sent " + r.saveSent + " saved "
                        + r.saved);
                }
            }
        }

        void untilInFlight(VeLiveDyno.Scenario where) {
            double end = dyno.time + 30;
            while (!dyno.writer.inFlight()) {
                assertTrue(dyno.time < end, "a write goes out");
                tick(where);
            }
        }

        void say(String what) {
            lines.add(what + " t " + VeLiveReference.number(dyno.time));
        }

        /** Data before Start, then Start. */
        void start(VeLiveDyno.Scenario where) {
            run(where, 2);
            start();
        }

        void start() {
            say("call Start");
            dyno.startLive();
        }

        void stop() {
            say("call Stop");
            dyno.writer.stop("Stopped.");
        }

        void restore() {
            say("call Restore");
            assertTrue(dyno.writer.restore(dyno.time));
        }

        List<double[]> editsOf(int table, int row, int col) {
            List<double[]> found = new ArrayList<>();
            for (double[] edit : edits) {
                if (edit[1] == table && edit[2] == row && edit[3] == col) {
                    found.add(edit);
                }
            }
            return found;
        }

        void assertBothWritten() {
            assertTrue(edits.stream().anyMatch(e -> e[1] == 0), "the rear is written");
            assertTrue(edits.stream().anyMatch(e -> e[1] == 1), "the front is written");
        }

        List<String> finish() {
            say("end");
            lines.add("end edits " + dyno.ecu.edits + " undo steps " + dyno.ecu.undoSteps + " burns 0 (the dyno has none)");
            lines.addAll(VeLiveReference.endState(dyno.tunes, dyno.writer));
            // The whole tune, not only the VE: nothing else of it may change either.
            lines.add("end ram " + hex(dyno.ecu.ram.getContent()));
            lines.add("end tune " + hex(dyno.ecu.working.getContent()));
            trims("ecu", dyno.trims);
            trims("flash", dyno.flash);
            if (dyno.trims != null) {
                lines.add("end trim reads " + dyno.trimReads);
            }
            return lines;
        }

        private void trims(String where, double[][][] trims) {
            for (int bank = 0; trims != null && bank < trims.length; bank++) {
                StringBuilder s = new StringBuilder("end trims in " + where + " bank " + (bank + 1));
                for (double[] row : trims[bank]) {
                    for (double trim : row) {
                        s.append(' ').append(VeLiveReference.number(trim));
                    }
                }
                lines.add(s.toString());
            }
        }

        private static String hex(byte[] bytes) {
            StringBuilder s = new StringBuilder();
            for (byte b : bytes) {
                s.append(Character.forDigit(b >> 4 & 15, 16)).append(Character.forDigit(b & 15, 16));
            }
            return s.toString();
        }
    }

    /** What the scenarios run with is what the tab ships with: the references of all other limits say nothing of it. */
    @Test
    void theScenariosRunTheLimitsTheTabShipsWith() throws IniParsingException {
        assertEquals(VeLimits.DEFAULTS, shipped());
        assertEquals(VeLimits.DEFAULT_DONE_WITHIN_PERCENT, shipped().doneWithinPercent);
        Trace trace = new Trace(new VeLiveDyno(1, OFF, UPLOAD), shipped());
        trace.start();
        assertEquals(VeLimits.DEFAULTS, trace.dyno.session.limits);
        for (VeAutotune tune : trace.dyno.tunes) {
            assertEquals(VeLimits.DEFAULTS, tune.limits());
        }
    }

    @Test
    void steadyHoldsOnTheMiddleOfACell() throws Exception, IniParsingException {
        scenario("hold-middle", dyno(101, OFF), trace -> {
            trace.start(VeLiveDyno.hold(1, 2));
            trace.run(VeLiveDyno.hold(1, 2), 15);
            trace.run(VeLiveDyno.hold(2, 3), 15);
            trace.assertBothWritten();
            assertFalse(trace.editsOf(0, 1, 2).isEmpty());
        });
    }

    private static void offCentre(String name, long seed, double rpmShare, double loadShare)
            throws IOException, IniParsingException {
        scenario(name, dyno(seed, OFF), trace -> {
            VeLiveDyno.Scenario where = inside(1, 1, rpmShare, loadShare);
            trace.start(where);
            trace.run(where, 20);
            trace.run(inside(0, 3, rpmShare, loadShare), 15);
            trace.assertBothWritten();
        });
    }

    @Test
    void aHold40PercentOfTheWayBothWays() throws Exception, IniParsingException {
        offCentre("hold-40-40", 102, 0.4, 0.4);
    }

    @Test
    void aHold20PercentOfTheWayBothWays() throws Exception, IniParsingException {
        offCentre("hold-20-20", 103, 0.2, 0.2);
    }

    @Test
    void aHold20PercentOfTheWayInRpmAnd40InLoad() throws Exception, IniParsingException {
        offCentre("hold-20-40", 104, 0.2, 0.4);
    }

    @Test
    void aWalkThatHoldsEveryCell() throws Exception, IniParsingException {
        scenario("walk-every-cell", dyno(105, OFF), trace -> {
            trace.start(VeLiveDyno.hold(0, 1));
            for (int row = 0; row < 4; row++) {
                for (int i = 0; i < 4; i++) {
                    trace.run(VeLiveDyno.hold(row, row % 2 == 0 ? i + 1 : 4 - i), 4);
                }
            }
            trace.assertBothWritten();
        });
    }

    @Test
    void aWalkThatHoldsEverySecondCell() throws Exception, IniParsingException {
        scenario("walk-every-second-cell", dyno(106, OFF), trace -> {
            trace.start(VeLiveDyno.hold(0, 0));
            for (int row = 0; row < 4; row++) {
                for (int col = row % 2; col < 5; col += 2) {
                    trace.run(VeLiveDyno.hold(row, col), 6);
                }
            }
            trace.assertBothWritten();
        });
    }

    private static void pulls(String name, long seed, double rate, int count) throws IOException, IniParsingException {
        scenario(name, dyno(seed, OFF), trace -> {
            VeLiveDyno.Scenario pulls = VeLiveDyno.pulls(rate, 1500, 5000, 45, 90);
            trace.start(pulls);
            // The cycle is 1.5 s of rest, the pull and 3 s of overrun fuel cut.
            trace.run(pulls, count * (4.5 + 3500 / rate));
            assertTrue(trace.dyno.engine.rejectSeconds[VeRejectReason.FUEL_CUT.ordinal()] > 0, "the overrun cuts fuel");
            trace.assertBothWritten();
        });
    }

    @Test
    void slowPulls() throws Exception, IniParsingException {
        pulls("pull-slow", 107, 350, 3);
    }

    @Test
    void fastPulls() throws Exception, IniParsingException {
        pulls("pull-fast", 108, 1750, 6);
    }

    @Test
    void lightLoadWithFallingRpm() throws Exception, IniParsingException {
        scenario("light-load-falling-rpm", dyno(109, OFF), trace -> {
            VeLiveDyno.Scenario falling = t -> {
                double s = t % 15;
                double rpm = s < 12 ? 4800 - 3600 * s / 12 : 1200 + 3600 * (s - 12) / 3;
                return new double[]{rpm, 34 + rpm / 1000, 8, 0};
            };
            trace.start(falling);
            trace.run(falling, 43);
            trace.assertBothWritten();
        });
    }

    /** At the row where high load starts and above it. */
    private static void highLoad(String name, long seed, double rear, double front)
            throws IOException, IniParsingException {
        scenario(name, edgeDyno(seed, (c, rpm, load) -> c == 0 ? rear : front), trace -> {
            assertTrue(trace.dyno.tunes.get(0).highLoadRows(trace.dyno.limits)[2]
                && !trace.dyno.tunes.get(0).highLoadRows(trace.dyno.limits)[1], "75 kPa is the first high-load row");
            trace.start(trace.dyno.holdOwn(2, 2));
            trace.run(trace.dyno.holdOwn(2, 2), 12);
            trace.run(trace.dyno.holdOwn(3, 3), 12);
            trace.run(point(3500, 82), 12);
            trace.run(trace.dyno.holdOwn(1, 2), 6);
            trace.assertBothWritten();
        });
    }

    @Test
    void highLoadThatReadsLean() throws Exception, IniParsingException {
        highLoad("high-load-lean", 110, 1.12, 1.04);
    }

    @Test
    void highLoadThatReadsRich() throws Exception, IniParsingException {
        highLoad("high-load-rich", 111, 0.88, 0.95);
    }

    @Test
    void rowsThatNeedOppositeCorrectionsAcrossTheHighLoadEdge() throws Exception, IniParsingException {
        VeLiveDyno.Truth opposite = (c, rpm, load) -> {
            double share = Math.max(0, Math.min(1, (load - 60) / 15));
            double rear = 1.08 - 0.16 * share;
            return c == 0 ? rear : 2 - rear;
        };
        scenario("opposite-across-high-load-edge", edgeDyno(112, opposite), trace -> {
            trace.start(trace.dyno.holdOwn(1, 2));
            trace.run(trace.dyno.holdOwn(1, 2), 8);
            trace.run(trace.dyno.holdOwn(2, 2), 8);
            trace.run(point(3000, 67), 12);
            trace.run(point(3300, 72), 12);
            for (int table = 0; table < 2; table++) {
                List<double[]> low = trace.editsOf(table, 1, 2);
                List<double[]> high = trace.editsOf(table, 2, 2);
                assertFalse(low.isEmpty() || high.isEmpty(), "both rows are written");
                assertTrue((low.get(0)[5] > low.get(0)[4]) != (high.get(0)[5] > high.get(0)[4]), "in opposite ways");
            }
        });
    }

    @Test
    void aLockedCellAmongTheFourCorners() throws Exception, IniParsingException {
        scenario("locked-corner", dyno(113, OFF), trace -> {
            for (VeAutotune tune : trace.dyno.tunes) {
                tune.setLocked(1, 1, true);
            }
            VeLiveDyno.Scenario where = inside(1, 1, 0.45, 0.45);
            trace.start(where);
            trace.run(where, 20);
            trace.run(VeLiveDyno.hold(1, 1), 8);
            trace.run(VeLiveDyno.hold(1, 2), 6);
            trace.assertBothWritten();
            assertTrue(trace.editsOf(0, 1, 1).isEmpty() && trace.editsOf(1, 1, 1).isEmpty(), "the locked cell stays");
        });
    }

    /** Just above the lugging filter's rpm, so that two corners lie where it holds readings back, then inside it. */
    @Test
    void aHoldWhoseCornersTouchTheLuggingArea() throws Exception, IniParsingException {
        scenario("lugging-corner", dyno(114, OFF), trace -> {
            trace.start(point(1400, 62));
            trace.run(point(1400, 62), 15);
            assertEquals(0, trace.dyno.tunes.get(0).rejectSeconds[VeRejectReason.LUGGING.ordinal()]);
            trace.run(point(1200, 62), 8);
            assertTrue(trace.dyno.tunes.get(0).rejectSeconds[VeRejectReason.LUGGING.ordinal()] > 3, "it lugs");
            trace.run(point(1400, 62), 6);
            trace.assertBothWritten();
        });
    }

    @Test
    void aCellThatHitsItsChangeLimit() throws Exception, IniParsingException {
        scenario("change-limit", dyno(115, (c, rpm, load) -> c == 0 ? 1.65 : 0.44), trace -> {
            // A wideband reads no richer than this: below lambda 0.5 no reading counts.
            trace.dyno.reversion = (c, time, rpm, load, reading) -> Math.max(0.72, reading);
            trace.start(VeLiveDyno.hold(1, 2));
            trace.run(VeLiveDyno.hold(1, 2), 25);
            assertTrue(trace.dyno.session.atSessionLimit(0, 1, 2), "the rear needs more than the limit");
            assertTrue(trace.dyno.session.atSessionLimit(1, 1, 2), "the front needs less than the limit");
            assertEquals(0.5, trace.dyno.session.fuelChange(0, 1, 2), 0.002);
            assertEquals(-0.5, trace.dyno.session.fuelChange(1, 1, 2), 0.002);
            trace.run(VeLiveDyno.hold(1, 3), 8);
        });
    }

    @Test
    void tightLimitsOf5Percent() throws Exception, IniParsingException {
        scenario("tight-limits", shipped().withPercents(new double[]{5, 5, 5, 5, 5, 5}), dyno(116, OFF), trace -> {
            trace.start(VeLiveDyno.hold(1, 1));
            trace.run(VeLiveDyno.hold(1, 1), 10);
            trace.run(inside(1, 2, 0.4, 0.4), 12);
            trace.run(VeLiveDyno.hold(3, 3), 10);
            assertEquals(0.05, trace.dyno.session.fuelChange(0, 1, 1), 0.002, "5 % is reached");
            assertTrue(trace.lines.stream().anyMatch(line -> line.endsWith("-> SESSION_LIMIT")));
            trace.assertBothWritten();
        });
    }

    /**
     * Both widebands read far off for 0.8 s while the VE is right: once in the middle of a hold with data, which writes
     * nothing, and once soon after the arrival at another cell, which writes fuel that later readings take back.
     */
    @Test
    void aShortFalseReadingInTheMiddleOfAHold() throws Exception, IniParsingException {
        scenario("false-reading", dyno(117, RIGHT), trace -> {
            trace.dyno.reversion = (c, time, rpm, load, reading) -> time >= 5 && time < 5.8
                || time >= 10.5 && time < 11.3 ? reading * (c == 0 ? 1.25 : 0.80) : reading;
            trace.start(VeLiveDyno.hold(1, 1));
            trace.run(VeLiveDyno.hold(1, 1), 8);
            trace.run(VeLiveDyno.hold(1, 3), 20);
            assertTrue(trace.editsOf(0, 1, 1).isEmpty() && trace.editsOf(1, 1, 1).isEmpty(), "the first writes nothing");
            assertTrue(trace.editsOf(0, 1, 3).size() + trace.editsOf(1, 1, 3).size() >= 2, "written and taken back");
        });
    }

    @Test
    void rideNoise() throws Exception, IniParsingException {
        scenario("ride-noise", () -> {
            VeLiveDyno dyno = new VeLiveDyno(118, OFF, UPLOAD);
            dyno.cruise = new VeLiveDyno.CruiseNoise(118);
            return dyno;
        }, trace -> {
            trace.start(VeLiveDyno.hold(1, 1));
            trace.run(VeLiveDyno.hold(1, 1), 10);
            trace.run(inside(1, 1, 0.3, 0.6), 10);
            trace.run(VeLiveDyno.hold(1, 2), 10);
            trace.run(VeLiveDyno.hold(2, 3), 10);
            trace.run(VeLiveDyno.hold(1, 1), 10);
            trace.assertBothWritten();
        });
    }

    /** The second session keeps the data of the first and counts its changes from its own Start. */
    @Test
    void aSecondStartInTheSameRun() throws Exception, IniParsingException {
        scenario("second-start", dyno(119, OFF), trace -> {
            trace.start(VeLiveDyno.hold(1, 1));
            trace.run(VeLiveDyno.hold(1, 1), 10);
            trace.stop();
            VeLiveSession first = trace.dyno.session;
            trace.run(VeLiveDyno.hold(1, 2), 6);
            int edits = trace.dyno.ecu.edits;
            trace.start();
            trace.run(VeLiveDyno.hold(1, 2), 8);
            trace.run(VeLiveDyno.hold(1, 1), 8);
            assertTrue(first.writes > 0 && trace.dyno.ecu.edits > edits, "both sessions write");
        });
    }

    @Test
    void restoreOfTheStartingVeThenStartAgain() throws Exception, IniParsingException {
        scenario("restore", dyno(120, OFF), trace -> {
            trace.start(VeLiveDyno.hold(1, 1));
            trace.run(VeLiveDyno.hold(1, 1), 10);
            trace.run(inside(1, 1, 0.4, 0.4), 8);
            assertFalse(trace.dyno.writer.inFlight());
            trace.restore();
            trace.run(VeLiveDyno.hold(1, 1), 4);
            assertEquals(VeLiveWriter.State.RESTORED, trace.dyno.writer.state());
            assertTrue(trace.dyno.session.holdsStart(trace.dyno.ecu.ram));
            trace.start();
            trace.run(VeLiveDyno.hold(1, 1), 8);
        });
    }

    @Test
    void restoreWhileAWriteIsOnItsWay() throws Exception, IniParsingException {
        scenario("restore-in-flight", dyno(121, OFF), trace -> {
            trace.start(VeLiveDyno.hold(1, 1));
            trace.run(VeLiveDyno.hold(1, 1), 6);
            trace.untilInFlight(VeLiveDyno.hold(1, 3));
            trace.restore();
            trace.run(VeLiveDyno.hold(1, 3), 4);
            assertEquals(VeLiveWriter.State.RESTORED, trace.dyno.writer.state());
        });
    }

    @Test
    void stopWhileAWriteIsOnItsWay() throws Exception, IniParsingException {
        scenario("stop-in-flight", dyno(122, OFF), trace -> {
            trace.start(VeLiveDyno.hold(2, 2));
            trace.untilInFlight(VeLiveDyno.hold(2, 2));
            trace.stop();
            trace.run(VeLiveDyno.hold(2, 2), 4);
            assertFalse(trace.dyno.writer.inFlight(), "the ECU took it");
            assertEquals(1, trace.dyno.session.writes);
        });
    }

    /** The edit goes through the writer and the tables as the tab hands it over. */
    @Test
    void aHandEditInTheMiddleOfASession() throws Exception, IniParsingException {
        scenario("hand-edit", dyno(123, OFF), trace -> {
            VeLiveDyno dyno = trace.dyno;
            trace.start(VeLiveDyno.hold(1, 1));
            trace.run(VeLiveDyno.hold(1, 1), 8);
            trace.run(VeLiveDyno.hold(1, 2), 6);
            while (dyno.writer.inFlight()) {
                trace.tick(VeLiveDyno.hold(1, 2));
            }
            trace.say("call hand edit");
            assertTrue(dyno.ecu.edit(image -> {
                dyno.tunes.get(0).writeVe(image, 1, 2, dyno.tunes.get(0).ve.values[1][2] - 4);
                dyno.tunes.get(1).writeVe(image, 1, 2, dyno.tunes.get(1).ve.values[1][2] + 4);
            }));
            assertNotNull(dyno.writer.tookEdit(dyno.ecu.working));
            for (VeAutotune tune : dyno.tunes) {
                trace.lines.add("hand edit cleared " + tune.handEdited(dyno.ecu.working));
            }
            dyno.hold = VeLiveWriter.EDIT_IN_TRANSIT;
            trace.run(VeLiveDyno.hold(1, 2), 0.5);
            dyno.hold = null;
            for (VeAutotune tune : dyno.tunes) {
                tune.editReached(dyno.newestFrame);
            }
            trace.run(VeLiveDyno.hold(1, 2), 10);
            trace.run(VeLiveDyno.hold(1, 1), 6);
            assertTrue(dyno.session.handEdited(0, 1, 2) && dyno.session.handEdited(1, 1, 2));
            assertTrue(dyno.writer.active(), dyno.writer.message());
        });
    }

    @Test
    void keepArmedWritesDuringALongQuietHold() throws Exception, IniParsingException {
        scenario("keep-armed", () -> {
            VeLiveDyno dyno = new VeLiveDyno(124, OFF, UPLOAD);
            dyno.detector = true;
            return dyno;
        }, trace -> {
            trace.start(VeLiveDyno.hold(1, 1));
            trace.run(VeLiveDyno.hold(1, 1), 60);
            assertTrue(trace.dyno.keepArmedWrites.size() >= 5, "keep-armed writes");
            assertFalse(trace.dyno.keepArmedSame.contains(false), "with the bytes the ECU holds");
        });
    }

    /** Every reason the writer waits for, one after the other, then an upload the ECU never takes. */
    @Test
    void pausesAndALostUpload() throws Exception, IniParsingException {
        scenario("pauses-and-lost-upload", dyno(125, OFF), trace -> {
            VeLiveDyno dyno = trace.dyno;
            trace.start(VeLiveDyno.hold(1, 1));
            dyno.ecu.manual = true;
            trace.run(VeLiveDyno.hold(1, 1), 4);
            assertEquals(VeLiveWriter.State.PAUSED, dyno.writer.state());
            dyno.ecu.manual = false;
            trace.run(VeLiveDyno.hold(1, 1), 3);
            dyno.hold = VeLiveWriter.REVIEW_PAUSE;
            trace.run(VeLiveDyno.hold(1, 2), 4);
            assertEquals(VeLiveWriter.State.PAUSED, dyno.writer.state());
            dyno.hold = null;
            trace.run(VeLiveDyno.hold(1, 2), 3);
            dyno.framesPaused = true;
            trace.run(VeLiveDyno.hold(1, 3), 2);
            dyno.framesPaused = false;
            trace.run(VeLiveDyno.hold(1, 3), 4);
            while (dyno.writer.inFlight()) {
                trace.tick(VeLiveDyno.hold(1, 3));
            }
            dyno.ecu.connection = null;
            trace.run(VeLiveDyno.hold(2, 3), 4);
            assertEquals(VeLiveWriter.State.PAUSED, dyno.writer.state());
            dyno.ecu.connection = new Object();
            trace.run(VeLiveDyno.hold(2, 3), 4);
            while (dyno.writer.inFlight()) {
                trace.tick(VeLiveDyno.hold(2, 3));
            }
            dyno.ecu.lose = true;
            trace.run(VeLiveDyno.hold(2, 1), 16);
            assertEquals(VeLiveWriter.State.STOPPED, dyno.writer.state(), "the ECU never took the write");
        });
    }

    @Test
    void anEditTuningRefusesAndAnEditFromOutside() throws Exception, IniParsingException {
        scenario("edits-refused-and-outside", dyno(126, OFF), trace -> {
            VeLiveDyno dyno = trace.dyno;
            trace.start(VeLiveDyno.hold(1, 1));
            trace.run(VeLiveDyno.hold(1, 1), 5);
            dyno.ecu.editsAllowed = false;
            trace.run(VeLiveDyno.hold(1, 2), 5);
            assertEquals(VeLiveWriter.State.STOPPED, dyno.writer.state(), "Tuning takes no edit");
            dyno.ecu.editsAllowed = true;
            trace.start();
            trace.run(VeLiveDyno.hold(1, 2), 5);
            trace.say("call edit from outside");
            assertTrue(dyno.ecu.edit(image -> dyno.tunes.get(1).writeVe(image, 3, 4, 70)));
            trace.run(VeLiveDyno.hold(1, 2), 3);
            assertEquals(VeLiveWriter.State.STOPPED, dyno.writer.state(), "the VE changed outside");
        });
    }

    /**
     * Reversion makes the rear read lean at high load: flagged readings add fuel alone, uploads are slow and clean
     * additions wait behind such a write.
     */
    @Test
    void flaggedReadingsAtHighLoadWithSlowUploads() throws Exception, IniParsingException {
        VeLiveDyno.Truth truth = (c, rpm, load) -> c == 0 && load >= 80 ? 0.93
            : VeLiveSessionTest.SMOOTH.ratio(c, rpm, load);
        scenario("flagged-high-load", () -> {
            VeLiveDyno dyno = new VeLiveDyno(5, truth, 1.5);
            dyno.stft = true;
            dyno.reversion = VeReversionHighLoadTest.chatter(1.07, 0.06, 80);
            return dyno;
        }, trace -> {
            trace.start(VeLiveDyno.hold(3, 0));
            for (int col = 0; col < 3; col++) {
                trace.run(VeLiveDyno.hold(3, col), 8);
                trace.run(VeLiveDyno.hold(1, col), 4);
                trace.run(VeLiveDyno.hold(2, col), 5);
            }
            assertTrue(trace.dyno.tunes.get(0).reversionLearnedSeconds > 0, "flagged readings are learned");
            assertTrue(trace.lines.stream().anyMatch(line -> line.startsWith("sent ") && line.contains(" flagged only")),
                "a write of flagged readings alone goes out");
            assertTrue(trace.lines.stream().anyMatch(line -> line.startsWith("waiting ")),
                "additions wait behind it");
        });
    }

    /**
     * A write of flagged readings alone goes out and right after it a cell that reads rich becomes due: its table waits
     * a second after that write before fuel comes out of it. Cells fed on flagged readings lose fuel later, which
     * shrinks what is booked as added on them.
     */
    @Test
    void fuelThatComesOutRightAfterAWriteOfFlaggedReadings() throws Exception, IniParsingException {
        VeLiveDyno.Truth truth = (c, rpm, load) -> c == 0 && load >= 80 ? 0.93 : load < 60 && rpm < 2500 ? 0.90
            : VeLiveSessionTest.SMOOTH.ratio(c, rpm, load);
        scenario("removal-after-flagged-write", () -> {
            VeLiveDyno dyno = new VeLiveDyno(6, truth, 0.8);
            dyno.stft = true;
            dyno.reversion = VeReversionHighLoadTest.chatter(1.07, 0.06, 80);
            return dyno;
        }, trace -> {
            for (VeAutotune tune : trace.dyno.tunes) {
                tune.setLocked(1, 1, true);
            }
            trace.run(VeLiveDyno.hold(1, 1), 4);
            trace.start(VeLiveDyno.hold(3, 0));
            boolean unlocked = false;
            for (int i = 0; i < 6; i++) {
                double end = trace.dyno.time + (i % 2 == 0 ? 8 : 5);
                while (trace.dyno.time < end) {
                    trace.tick(VeLiveDyno.hold(i % 2 == 0 ? 3 : 2, i / 2));
                    VeLiveSession.Write sent = trace.dyno.session.lastSentForUnitTest;
                    if (!unlocked && sent != null && sent.flaggedOnly()) {
                        unlocked = true;
                        trace.say("unlock");
                        for (VeAutotune tune : trace.dyno.tunes) {
                            tune.setLocked(1, 1, false);
                        }
                    }
                }
            }
            assertTrue(unlocked, "a write of flagged readings alone goes out");
            assertTrue(trace.editsOf(0, 1, 1).stream().anyMatch(edit -> edit[5] < edit[4]), "fuel comes out after it");
        });
    }

    /**
     * Additions at high load go out one after another in 5 % steps, faster than a second apart; then the readings turn
     * rich at once, and fuel comes out of such a cell only a second after its last addition.
     */
    @Test
    void fuelThatComesOutRightAfterAStreamOfHighLoadAdditions() throws Exception, IniParsingException {
        scenario("removal-after-high-load-additions", shipped().withPercents(new double[]{5, 5, 50, 50, 5, 50}),
            () -> new VeLiveDyno(10, (c, rpm, load) -> 1.4, 0.05), trace -> {
                double[] flip = {Double.POSITIVE_INFINITY};
                trace.dyno.reversion = (c, time, rpm, load, reading) -> time >= flip[0] && time < flip[0] + 2
                    ? reading * 0.7 : reading;
                trace.start(VeLiveDyno.hold(1, 1));
                flip[0] = trace.dyno.time + FLIP;
                trace.run(VeLiveDyno.hold(1, 1), 4);
                trace.run(VeLiveDyno.hold(3, 3), 8);
                List<double[]> high = trace.editsOf(0, 3, 3);
                boolean fast = false;
                for (int i = 1; i < high.size(); i++) {
                    fast |= high.get(i)[0] - high.get(i - 1)[0] < VeLiveWriter.WRITE_INTERVAL - 0.2;
                }
                assertTrue(fast, "additions go out between the decisions");
                assertTrue(high.stream().anyMatch(edit -> edit[5] < edit[4]), "fuel comes out as well");
            });
    }

    /** The ECU adds learned trims, which the session counts: they bound how far a cell goes leaner. */
    @Test
    void learnedTrimsThatTheSessionCounts() throws Exception, IniParsingException {
        scenario("trims-counted", () -> {
            VeLiveDyno dyno = new VeLiveDyno(128, OFF, UPLOAD);
            dyno.trims = new double[][][]{trims(0.02), trims(-0.04)};
            return dyno;
        }, trace -> {
            trace.start(VeLiveDyno.hold(1, 1));
            trace.run(VeLiveDyno.hold(1, 1), 12);
            trace.run(VeLiveDyno.hold(3, 2), 12);
            assertTrue(trace.dyno.trimReads > 0);
            trace.assertBothWritten();
        });
    }

    /**
     * Both tables run on another load than the ECU's trims: no read is made, and the trim the ECU applied to the readings
     * bounds how far a cell goes leaner.
     */
    @Test
    void trimsThatBelongToAnotherLoad() throws Exception, IniParsingException {
        scenario("trims-other-load", () -> {
            VeLiveDyno dyno = new VeLiveDyno(130, (c, rpm, load) -> c == 0 ? 0.90 : rpm < 2500 ? 0.93 : 1.08, UPLOAD);
            dyno.trims = new double[][][]{trims(0.03), trims(-0.05)};
            dyno.trimsOnOtherLoad = true;
            return dyno;
        }, trace -> {
            trace.start(VeLiveDyno.hold(1, 1));
            trace.run(VeLiveDyno.hold(1, 1), 10);
            trace.run(inside(1, 2, 0.4, 0.4), 10);
            trace.run(VeLiveDyno.hold(3, 1), 8);
            assertEquals(0, trace.dyno.trimReads, "no read counts");
            assertTrue(trace.dyno.session.trimsOnOtherLoad(0) && trace.dyno.session.trimsOnOtherLoad(1));
            assertTrue(trace.edits.stream().anyMatch(e -> e[1] == 0 && e[5] < e[4]), "fuel comes out of the rear");
            assertTrue(trace.lines.stream().anyMatch(line -> line.startsWith("trim t ") && line.contains("Front")),
                "the front's negative trim holds it back");
            trace.assertBothWritten();
        });
    }

    /** Both tables read rich, so every write waits for a trim read: the reads come late, then in time, then fail. */
    @Test
    void trimReadsThatComeLateOrFail() throws Exception, IniParsingException {
        scenario("trims-late-and-failed", () -> {
            VeLiveDyno dyno = new VeLiveDyno(131, (c, rpm, load) -> c == 0 ? 0.90 : 0.94, UPLOAD);
            dyno.trims = new double[][][]{trims(0.02), trims(0.01)};
            dyno.trimReadLag = VeLiveSession.TRIM_DECIDE_SECONDS + 0.2;
            return dyno;
        }, trace -> {
            VeLiveDyno dyno = trace.dyno;
            trace.start(VeLiveDyno.hold(1, 1));
            trace.run(VeLiveDyno.hold(1, 1), 7);
            assertTrue(dyno.trimReads > 0 && trace.edits.isEmpty(), "a late read lets no fuel come out");
            trace.say("reads in time");
            dyno.trimReadLag = 0;
            trace.run(VeLiveDyno.hold(1, 1), 5);
            trace.assertBothWritten();
            trace.say("reads fail");
            dyno.trimReadFails[0] = true;
            dyno.trimReadFails[1] = true;
            trace.run(VeLiveDyno.hold(1, 1), 2);
            int edits = dyno.ecu.edits;
            trace.run(VeLiveDyno.hold(2, 2), 6);
            assertEquals(edits, dyno.ecu.edits, "a failed read lets no fuel come out");
            trace.say("rear reads again");
            dyno.trimReadFails[0] = false;
            trace.run(VeLiveDyno.hold(2, 2), 5);
            assertFalse(trace.editsOf(0, 2, 2).isEmpty());
            assertTrue(trace.editsOf(1, 2, 2).isEmpty());
        });
    }

    /** Tuning sends nothing while a write is on its way: the ECU's 10 s to take it start again once Tuning may send. */
    @Test
    void aWriteOnItsWayWhileTuningSendsNothing() throws Exception, IniParsingException {
        scenario("held-in-flight", dyno(132, OFF), trace -> {
            VeLiveDyno dyno = trace.dyno;
            trace.start(VeLiveDyno.hold(1, 1));
            dyno.ecu.lose = true;
            trace.untilInFlight(VeLiveDyno.hold(1, 1));
            trace.say("manual write mode");
            dyno.ecu.manual = true;
            trace.run(VeLiveDyno.hold(1, 1), VeLiveWriter.CONFIRM_SECONDS + 2);
            assertTrue(dyno.writer.active() && dyno.writer.inFlight(), "the time does not run");
            trace.say("automatic again");
            dyno.ecu.manual = false;
            trace.run(VeLiveDyno.hold(1, 1), VeLiveWriter.CONFIRM_SECONDS - 2);
            assertTrue(dyno.writer.active() && dyno.writer.inFlight(), "the time started again");
            dyno.ecu.lose = false;
            dyno.ecu.ram = dyno.ecu.working.clone();
            trace.run(VeLiveDyno.hold(1, 1), 5);
            assertTrue(dyno.session.writes > 0, "the ECU took it");
            dyno.ecu.lose = true;
            trace.untilInFlight(VeLiveDyno.hold(2, 3));
            trace.say("review opens");
            dyno.hold = VeLiveWriter.REVIEW_PAUSE;
            trace.run(VeLiveDyno.hold(2, 3), VeLiveWriter.CONFIRM_SECONDS + 2);
            assertTrue(dyno.writer.active() && dyno.writer.inFlight(), "the time does not run");
            trace.say("review closes");
            dyno.hold = null;
            trace.run(VeLiveDyno.hold(2, 3), VeLiveWriter.CONFIRM_SECONDS + 1);
            assertEquals(VeLiveWriter.State.STOPPED, dyno.writer.state(), "the ECU never took the write");
        });
    }

    /** Restore while a write is on its way, and the ECU takes neither: the tables follow the tune all the same. */
    @Test
    void aRestoreTheEcuNeverTakes() throws Exception, IniParsingException {
        scenario("restore-never-taken", dyno(133, OFF), trace -> {
            VeLiveDyno dyno = trace.dyno;
            trace.start(VeLiveDyno.hold(1, 1));
            trace.run(VeLiveDyno.hold(1, 1), 6);
            while (dyno.writer.inFlight()) {
                trace.tick(VeLiveDyno.hold(1, 1));
            }
            dyno.ecu.lose = true;
            trace.untilInFlight(VeLiveDyno.hold(1, 3));
            trace.restore();
            trace.run(VeLiveDyno.hold(1, 3), VeLiveWriter.CONFIRM_SECONDS + 1);
            assertEquals(VeLiveWriter.State.STOPPED, dyno.writer.state(), "the ECU never took the starting VE");
            assertTrue(dyno.session.holdsStart(dyno.ecu.working));
            assertFalse(dyno.session.holdsStart(dyno.ecu.ram));
            trace.say("the ECU takes it");
            dyno.ecu.lose = false;
            dyno.ecu.ram = dyno.ecu.working.clone();
            trace.run(VeLiveDyno.hold(1, 1), 2);
            trace.start();
            trace.run(VeLiveDyno.hold(1, 1), 6);
            assertTrue(dyno.session.writes > 0);
        });
    }

    /** Old negative trims starve the rear at high load and at a cell below it: they are cleared while VE is written. */
    @Test
    void oldTrimsClearedWhileTheVeIsWritten() throws Exception, IniParsingException {
        scenario("trims-cleared", () -> {
            VeLiveDyno dyno = new VeLiveDyno(134, (c, rpm, load) -> c == 0 ? 1.06 : 0.95, UPLOAD, true);
            dyno.closedLoop = true;
            dyno.learning = false;
            dyno.rescue = true;
            dyno.trims = new double[][][]{trims(-0.18), trims(0.02)};
            return dyno;
        }, trace -> {
            trace.start(VeLiveDyno.hold(3, 3));
            trace.run(VeLiveDyno.hold(3, 3), 20);
            trace.run(VeLiveDyno.hold(1, 1), 15);
            assertTrue(trace.dyno.clear.records().size() >= 2, "cleared at both");
            assertFalse(trace.dyno.trimWrites.isEmpty());
            for (double[] write : trace.dyno.trimWrites) {
                assertTrue(write[0] == 1 && write[3] == 0 && write[4] < 0, "only the rear's negative trims, to 0");
            }
            trace.assertBothWritten();
        });
    }

    /**
     * An idle that pulses, on the idle cells of the bike's own breakpoints: the point never holds still, only its average
     * does, and that alone writes the cells.
     */
    @Test
    void aPulsingIdle() throws Exception, IniParsingException {
        scenario("pulsing-idle", () -> new VeLiveDyno(135, OFF, UPLOAD, false, VeIdleHoldTest.BIKE_RPM,
            VeIdleHoldTest.BIKE_LOAD), trace -> {
                pulse(trace, 1000, 50, 2, 2);
                pulse(trace, 900, 45, 1, 1);
                trace.assertBothWritten();
            });
    }

    /** Idles for 15 s around this cell. */
    private static void pulse(Trace trace, double rpm, double load, int row, int col) throws IniParsingException {
        VeLiveDyno.Scenario idle = t -> new double[]{rpm + 30 * StrictMath.sin(2 * Math.PI * t / 0.6),
            load + StrictMath.sin(2 * Math.PI * t / 0.7), 5, 0};
        VeLiveDyno dyno = trace.dyno;
        trace.run(idle, 2);
        if (dyno.writer == null) {
            trace.start();
        }
        double end = dyno.time + 15;
        while (dyno.time < end) {
            trace.tick(idle);
            for (int t = 0; t < 2; t++) {
                assertFalse(dyno.tunes.get(t).holdingStill(dyno.engine.judgedTimes()[t], row, col), "it never holds still");
            }
        }
        assertFalse(trace.editsOf(0, row, col).isEmpty() || trace.editsOf(1, row, col).isEmpty(), "it is written");
    }

    /**
     * As {@link #flaggedReadingsAtHighLoadWithSlowUploads} with 2 % richer a session at high load: flagged readings still
     * ask for fuel where that limit is reached, so the clean ones decide.
     */
    @Test
    void flaggedReadingsAtTheSessionLimit() throws Exception, IniParsingException {
        VeLiveDyno.Truth truth = (c, rpm, load) -> c == 0 && load >= 80 ? 0.93
            : VeLiveSessionTest.SMOOTH.ratio(c, rpm, load);
        scenario("flagged-at-session-limit", shipped().withPercents(new double[]{50, 50, 50, 50, 50, 2}), () -> {
            VeLiveDyno dyno = new VeLiveDyno(5, truth, UPLOAD);
            dyno.stft = true;
            dyno.reversion = VeReversionHighLoadTest.chatter(1.07, 0.06, 80);
            return dyno;
        }, trace -> {
            VeLiveDyno dyno = trace.dyno;
            trace.start(VeLiveDyno.hold(3, 0));
            boolean decided = false;
            for (int i = 0; i < 6; i++) {
                double end = dyno.time + (i % 2 == 0 ? 12 : 5);
                while (dyno.time < end) {
                    trace.tick(VeLiveDyno.hold(i % 2 == 0 ? 3 : 2, i / 2));
                    for (int t = 0; t < 2; t++) {
                        VeCellProposal cell = dyno.session.proposal(t, 3, i / 2);
                        decided |= dyno.tunes.get(t).leanAddition(3, i / 2, 0, false, false, dyno.limits) != null
                            && !(cell.newVe > cell.oldVe);
                    }
                }
            }
            assertTrue(decided, "flagged readings ask for fuel the limit does not give");
        });
    }

    /** Only the front may be written: the rear learns and stays. */
    @Test
    void oneTableNotChosen() throws Exception, IniParsingException {
        scenario("one-table", dyno(129, OFF), trace -> {
            trace.dyno.writable[0] = false;
            trace.start(VeLiveDyno.hold(1, 1));
            trace.run(VeLiveDyno.hold(1, 1), 10);
            assertTrue(trace.edits.stream().noneMatch(e -> e[1] == 0), "the rear is not written");
            assertFalse(trace.editsOf(1, 1, 1).isEmpty());
        });
    }

    /** One grid step in one more cell is told, with the scenario and the line; so are a missing line and reference. */
    @Test
    void aSmallDifferenceIsTold() throws Exception, IniParsingException {
        VeLiveReference.failWhenRecording();
        List<String> reference = VeLiveReference.reference("hold-middle-band-2");
        Ride ride = trace -> {
            trace.start(VeLiveDyno.hold(1, 2));
            trace.run(VeLiveDyno.hold(1, 2), 15);
            VeLiveDyno dyno = trace.dyno;
            // A neighbour moves by one grid step, taken in as the session's own state.
            dyno.ecu.edit(image -> dyno.tunes.get(0).writeVe(image, 1, 3, dyno.tunes.get(0).ve.values[1][3] + 0.1));
            dyno.writer.tookEdit(dyno.ecu.working);
            trace.run(VeLiveDyno.hold(2, 3), 15);
        };
        String difference = VeLiveReference.difference("hold-middle-band-2", reference,
            trace(shipped(), dyno(101, OFF), ride));
        assertNotNull(difference);
        assertTrue(difference.startsWith("scenario hold-middle-band-2, line "), difference);
        assertTrue(difference.contains("Rear c3 r1"), difference);
        assertNotNull(VeLiveReference.difference("x", Arrays.asList("a", "b"), Arrays.asList("a")));
        assertNotNull(VeLiveReference.difference("x", Arrays.asList("a"), Arrays.asList("a", "b")));
        assertThrows(AssertionError.class, () -> VeLiveReference.check("no-such-scenario", Arrays.asList("a")));
        assertEquals("scenario x, line 2:\nreference b\nis now    c",
            VeLiveReference.difference("x", Arrays.asList("a", "b"), Arrays.asList("a", "c")));
    }
}
