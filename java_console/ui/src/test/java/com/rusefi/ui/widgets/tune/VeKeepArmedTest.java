package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_keep_armed] What a keep-armed write may and may not do, at the writer with the dyno as its ECU: it never
 * makes fuel wait, is no VE change, never changes a value, gives way, stops, retries and holds while paused.
 */
class VeKeepArmedTest {
    private static final VeLiveDyno.Truth RIGHT = (c, rpm, load) -> 1.0;

    private static VeLiveDyno dyno(long seed, VeLiveDyno.Truth truth) throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(seed, truth, 0.3);
        dyno.detector = true;
        return dyno;
    }

    private static VeLiveDyno live(long seed, VeLiveDyno.Truth truth) throws IniParsingException {
        VeLiveDyno dyno = dyno(seed, truth);
        dyno.run(VeLiveDyno.hold(1, 1), 2);
        dyno.startLive();
        return dyno;
    }

    // a. It never makes fuel wait.

    @Test
    void itGoesOutOnlyWhenNothingIsDueOrOnItsWay() {
        // now, touched, retry, writing, detector, connected, running, link free, nothing due, nothing on its way
        assertTrue(VeKeepArmed.sendNow(10, 0, 0, true, true, true, true, true, true, true));
        assertTrue(VeKeepArmed.sendNow(5, 0, 0, true, true, true, true, true, true, true), "5 s up");
        assertTrue(VeKeepArmed.sendNow(0, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, true, true, true, true,
            true, true, true), "the first one goes out at once");
        assertFalse(VeKeepArmed.sendNow(4.99, 0, 0, true, true, true, true, true, true, true), "5 s not up");
        assertFalse(VeKeepArmed.sendNow(10, 0, 0, true, true, true, true, true, false, true), "fuel is due");
        assertFalse(VeKeepArmed.sendNow(10, 0, 0, true, true, true, true, true, true, false), "a write is on its way");
        assertFalse(VeKeepArmed.sendNow(10, 0, 0, true, true, true, true, false, true, true), "a trim clear has the link");
        assertFalse(VeKeepArmed.sendNow(10, 0, 0, false, true, true, true, true, true, true), "stopped");
        assertFalse(VeKeepArmed.sendNow(10, 0, 0, true, false, true, true, true, true, true), "detector off");
        assertFalse(VeKeepArmed.sendNow(10, 0, 0, true, true, false, true, true, true, true), "not connected");
        assertFalse(VeKeepArmed.sendNow(10, 0, 0, true, true, true, false, true, true, true), "engine stopped");
        assertFalse(VeKeepArmed.sendNow(10, 0, 10.5, true, true, true, true, true, true, true), "retry not due");
    }

    /**
     * A keep-armed write on the link while fuel becomes due: the writer sends the addition on the same tick as
     * without keep-armed, with the same pace, and Tuning's upload waits only for the rest of that one request. A link
     * request of 9.9 s (a real one takes milliseconds) keeps the link busy nearly all the time, so they overlap.
     */
    @Test
    void anAdditionDueWhileAKeepArmedWriteIsOnTheLinkGoesOutAtOnceAndWaitsOnlyForThatRequest()
            throws IniParsingException {
        double[] lean = {1.0};
        VeLiveDyno.Truth truth = (c, rpm, load) -> lean[0];
        double[] firstEdit = new double[2];
        double[] paceAfter = new double[2];
        double[] addedAfter = new double[2];
        List<Double> waits = null;
        for (int run = 0; run < 2; run++) {
            lean[0] = 1.0;
            VeLiveDyno dyno = dyno(51, truth);
            dyno.keepArmed = run == 0;
            dyno.keepArmedLink = 9.9;
            dyno.run(VeLiveDyno.hold(1, 1), 2);
            dyno.startLive();
            dyno.run(VeLiveDyno.hold(1, 1), 10.2);
            lean[0] = 1.08;
            while (dyno.ecu.edits == 0 && dyno.time < 40) {
                dyno.run(VeLiveDyno.hold(1, 1), VeLiveDyno.PLANT_STEP);
            }
            firstEdit[run] = dyno.time;
            paceAfter[run] = dyno.writer.sentAtForUnitTest();
            addedAfter[run] = dyno.writer.addedAtForUnitTest(0);
            if (run == 0) {
                waits = new ArrayList<>(dyno.keptWaiting);
                double edit = firstEdit[run];
                assertTrue(dyno.keepArmedTries.stream().anyMatch(t -> edit > t && edit < t + dyno.keepArmedLink),
                    "the addition became due at " + edit + " while a keep-armed write was on the link: "
                        + dyno.keepArmedTries);
            }
        }
        assertEquals(firstEdit[1], firstEdit[0], 1e-9, "the addition goes out on the same tick");
        assertEquals(paceAfter[1], paceAfter[0], 1e-9, "same pace");
        assertEquals(addedAfter[1], addedAfter[0], 1e-9, "same addition pace");
        assertEquals(1, waits.size(), waits.toString());
        assertTrue(waits.get(0) > 0 && waits.get(0) <= 9.9 + 1e-9, "it waits for the rest of that one request: "
            + waits);
    }

    /**
     * [tag:ve_keep_armed] R1: a keep-armed write asked for while other console work holds the link (a Burn, a page read)
     * waits for it. An addition that becomes due meanwhile takes its place: the keep-armed write is not sent when the
     * link gets free, and the upload does not wait behind it. The writer drops it ({@link VeKeepArmed#writing}) before
     * the edit; without that the upload would wait for the keep-armed write first.
     */
    @Test
    void anAdditionDueWhileAKeepArmedWriteWaitsForTheLinkTakesItsPlace() throws IniParsingException {
        double[] lean = {1.0};
        VeLiveDyno dyno = live(53, (c, rpm, load) -> lean[0]);
        dyno.run(VeLiveDyno.hold(1, 1), 0.5);
        int tries = dyno.keepArmedTries.size();
        int taken = dyno.keepArmedWrites.size();
        assertEquals(1, taken, "the first keep-armed write at Start was taken");
        // The cell turns lean 5 s after Start; on this dyno its addition is due some 6 s later, after the next
        // keep-armed write was asked for.
        dyno.run(VeLiveDyno.hold(1, 1), dyno.keepArmedTries.get(0) + 5 - dyno.time);
        lean[0] = 1.08;
        double busyFrom = dyno.keepArmedTries.get(tries - 1) + VeKeepArmed.KEEP_ARMED_SECONDS - 0.3;
        dyno.run(VeLiveDyno.hold(1, 1), busyFrom - dyno.time);
        assertEquals(tries, dyno.keepArmedTries.size(), "the next one is not due yet");
        assertEquals(0, dyno.ecu.edits, "no addition yet");
        // Other work holds the link for 8 s: less than the writer's 10 s for the ECU to take a change.
        dyno.linkBusyUntil = dyno.time + 8;
        while (dyno.keepArmedTries.size() == tries && dyno.time < dyno.linkBusyUntil) {
            dyno.run(VeLiveDyno.hold(1, 1), VeLiveDyno.TICK);
        }
        assertEquals(tries + 1, dyno.keepArmedTries.size(), "a keep-armed write was asked for and waits for the link");
        assertEquals(0, dyno.ecu.edits, "no addition yet");
        double asked = dyno.time;
        while (dyno.ecu.edits == 0 && dyno.time < dyno.linkBusyUntil) {
            dyno.run(VeLiveDyno.hold(1, 1), VeLiveDyno.TICK);
        }
        double edit = dyno.time;
        assertTrue(dyno.ecu.edits > 0 && edit < dyno.linkBusyUntil, String.format(Locale.ROOT,
            "the addition became due while the keep-armed write waited for the link: asked %.2f, edit %.2f, busy until "
                + "%.2f", asked, edit, dyno.linkBusyUntil));
        double busyUntil = dyno.linkBusyUntil;
        while (dyno.writer.inFlight() && dyno.time < busyUntil + 5) {
            dyno.run(VeLiveDyno.hold(1, 1), VeLiveDyno.TICK);
        }
        String what = String.format(Locale.ROOT, "asked %.2f, edit %.2f, link free %.2f; waits behind keep-armed %s; "
                + "keep-armed writes taken %s, not sent %d; %s", asked, edit, busyUntil, dyno.keptWaiting,
            dyno.keepArmedWrites, dyno.keepArmedNotSent, dyno.writer.message());
        assertFalse(dyno.writer.inFlight(), what);
        assertEquals(VeLiveWriter.State.RUNNING, dyno.writer.state(), what);
        assertTrue(dyno.keptWaiting.stream().allMatch(w -> w <= 1e-9), "the upload did not wait behind it: " + what);
        assertEquals(taken, dyno.keepArmedWrites.size(), "the keep-armed write was not sent: " + what);
        assertEquals(1, dyno.keepArmedNotSent, what);
    }

    /**
     * [tag:ve_keep_armed] An addition that waits only for its pace keeps a keep-armed write back. Both cells (1, 1) are
     * held until the keep-armed write taken at Start is nearly 5 s old; then the front cell's addition goes out, and
     * right after it the rear cell's addition is due but waits out {@link VeLiveWriter#WRITE_INTERVAL} after the front
     * one, through the moment a keep-armed write would be due. No keep-armed write is asked for on those ticks.
     */
    @Test
    void anAdditionThatWaitsForItsPaceKeepsAKeepArmedWriteBack() throws IniParsingException {
        VeLiveDyno dyno = dyno(15, (c, rpm, load) -> 1.10);
        dyno.run(VeLiveDyno.hold(1, 1), 2);
        dyno.tunes.get(0).setLocked(1, 1, true);
        dyno.tunes.get(1).setLocked(1, 1, true);
        dyno.startLive();
        dyno.run(VeLiveDyno.hold(1, 1), 0.5);
        assertEquals(1, dyno.keepArmedWrites.size(), "the keep-armed write at Start was taken");
        double first = dyno.keepArmedTries.get(0);
        dyno.run(VeLiveDyno.hold(1, 1), first + VeKeepArmed.KEEP_ARMED_SECONDS - 0.6 - dyno.time);
        assertEquals(0, dyno.ecu.edits);
        dyno.tunes.get(1).setLocked(1, 1, false);
        while (dyno.ecu.edits == 0 && dyno.time < first + VeKeepArmed.KEEP_ARMED_SECONDS) {
            dyno.run(VeLiveDyno.hold(1, 1), VeLiveDyno.TICK);
        }
        double front = dyno.time;
        assertEquals(1, dyno.ecu.edits, "the front cell's addition went out at " + (front - first));
        assertTrue(dyno.session.lastSentForUnitTest.changes.stream().allMatch(c -> c.table == 1), "front only");
        while (dyno.writer.inFlight()) {
            dyno.run(VeLiveDyno.hold(1, 1), VeLiveDyno.TICK);
        }
        dyno.tunes.get(0).setLocked(1, 1, false);
        assertTrue(dyno.writer.richerDue(dyno.time, dyno.engine.judgedTime), "the rear cell's addition is due");
        int tries = dyno.keepArmedTries.size();
        while (dyno.ecu.edits == 1 && dyno.time < front + 5) {
            dyno.run(VeLiveDyno.hold(1, 1), VeLiveDyno.TICK);
        }
        double rear = dyno.time;
        String what = String.format(Locale.ROOT, "keep-armed at Start %.2f, front addition %.2f, rear addition %.2f, "
            + "keep-armed tries %s", first, front, rear, dyno.keepArmedTries);
        assertEquals(2, dyno.ecu.edits, what);
        assertTrue(dyno.session.lastSentForUnitTest.changes.stream().anyMatch(c -> c.table == 0), what);
        assertTrue(rear - first > VeKeepArmed.KEEP_ARMED_SECONDS + VeLiveDyno.TICK, "a keep-armed write was due while "
            + "the rear addition waited for its pace: " + what);
        assertEquals(tries, dyno.keepArmedTries.size(), "no keep-armed write while fuel was due: " + what);
    }

    /** The worst extra wait of an addition, on a link where one keep-armed write takes 20 ms: at most those 20 ms. */
    @Test
    void theWorstExtraWaitOfAnAdditionIsOneKeepArmedRequest() throws IniParsingException {
        VeLiveDyno.Truth truth = (c, rpm, load) -> 1 + 0.05 * Math.sin(rpm / 600.0 + 2 * c) * Math.cos(load / 20.0);
        VeLiveDyno dyno = live(52, truth);
        int[][] cells = {{1, 1}, {2, 2}, {1, 3}, {2, 1}, {1, 2}};
        for (int round = 0; round < 6; round++) {
            for (int[] cell : cells) {
                dyno.run(VeLiveDyno.hold(cell[0], cell[1]), 13);
            }
        }
        assertTrue(dyno.writer.active());
        assertTrue(dyno.session.writes >= 5);
        double worst = dyno.keptWaiting.stream().mapToDouble(Double::doubleValue).max().orElse(0);
        assertTrue(worst <= dyno.keepArmedLink + 1e-9, String.format(Locale.ROOT, "worst extra wait %.3f s over %d "
            + "uploads that waited, %d keep-armed writes", worst, dyno.keptWaiting.size(), dyno.keepArmedWrites.size()));
    }

    /**
     * [tag:ve_keep_armed] An ECU that never answers a keep-armed write: the link waits {@link VeKeepArmed#ANSWER_MILLIS}
     * (0.5 s) for each and then one round trip to put the link back in step ([tag:ve_keep_armed_in_step]), so an
     * addition queued behind one waits at most that long, and the session does not stop for "the ECU did not take the
     * last change". The round trip is 2 s here, far slower than a real one, so that tries backed off to one in 10 s
     * ([tag:ve_keep_armed_backs_off]) still meet additions.
     */
    @Test
    void aKeepArmedWriteWhoseAnswerNeverComesHoldsAnAdditionOnlyForTheAnswerTime() throws IniParsingException {
        VeLiveDyno dyno = live(68, (c, rpm, load) -> 1.06);
        dyno.keepArmedNoAnswer = true;
        dyno.keepArmedLink = 2;
        // Each new cell is lean: once the one before is done the keep-armed tries go on, and the new cell's first
        // addition comes at some moment of them.
        int[][] cells = {{1, 1}, {2, 2}, {1, 3}, {2, 1}, {1, 2}, {2, 3}, {3, 1}, {3, 2}};
        for (int[] cell : cells) {
            dyno.run(VeLiveDyno.hold(cell[0], cell[1]), 20);
        }
        // The answer time the product waits, half a second, and one round trip on the dyno's link.
        double answer = 0.5 + dyno.keepArmedLink;
        assertTrue(dyno.keepArmedWrites.isEmpty());
        double worst = dyno.keptWaiting.stream().mapToDouble(Double::doubleValue).max().orElse(0);
        String what = String.format(Locale.ROOT, "worst wait %.3f s over %d uploads that waited, %d tries, %d writes; %s",
            worst, dyno.keptWaiting.size(), dyno.keepArmedTries.size(), dyno.session.writes, dyno.writer.message());
        assertTrue(dyno.writer.active(), what);
        assertEquals(VeLiveWriter.State.RUNNING, dyno.writer.state(), what);
        assertFalse(dyno.keptWaiting.isEmpty(), "an upload waited behind a keep-armed write: " + what);
        assertTrue(worst <= answer + 1e-9, what);
        assertTrue(dyno.session.writes >= 6, what);
    }

    /**
     * [tag:ve_keep_armed] An ECU that takes every keep-armed write, over 200 s of a hold where every cell is done: one
     * write every {@link VeKeepArmed#KEEP_ARMED_SECONDS} (5 s), so about 40, each holding the link one round trip.
     */
    @Test
    void anEcuThatTakesEveryKeepArmedWriteGetsOneInFiveSeconds() throws IniParsingException {
        VeLiveDyno dyno = live(71, RIGHT);
        double from = dyno.time;
        int before = dyno.keepArmedTries.size();
        dyno.run(VeLiveDyno.hold(1, 1), 200);
        int tries = dyno.keepArmedTries.size() - before;
        double held = tries * dyno.keepArmedLink / (dyno.time - from);
        String what = String.format(Locale.ROOT, "%d tries, %d taken in %.0f s hold the link %.2f %% of the time; "
            + "%d lapses", tries, dyno.keepArmedWrites.size(), dyno.time - from, held * 100, dyno.lapses);
        System.out.println(what);
        assertTrue(dyno.writer.active(), what);
        assertEquals(0, dyno.lapses, what);
        assertTrue(tries >= 36 && tries <= 44, what);
        assertTrue(held <= 0.005, what);
    }

    /**
     * [tag:ve_keep_armed_backs_off] An ECU that answers no keep-armed write at all, over 200 s of a hold where every cell
     * is done: the first twenty tries come a second and a half apart, then one in ten seconds, so the tries hold the
     * link (half a second and one round trip each) less than one second in eight.
     */
    @Test
    void anEcuThatAnswersNoKeepArmedWriteGetsOneTryInTenSecondsAfterTwenty() throws IniParsingException {
        VeLiveDyno dyno = live(71, RIGHT);
        dyno.keepArmedNoAnswer = true;
        double from = dyno.time;
        int before = dyno.keepArmedTries.size();
        dyno.run(VeLiveDyno.hold(1, 1), 200);
        int tries = dyno.keepArmedTries.size() - before;
        double held = tries * (VeKeepArmed.ANSWER_MILLIS / 1000.0 + dyno.keepArmedLink) / (dyno.time - from);
        String what = String.format(Locale.ROOT, "%d tries in %.0f s hold the link %.1f %% of the time", tries,
            dyno.time - from, held * 100);
        System.out.println(what);
        assertTrue(dyno.writer.active(), what);
        assertTrue(held <= 0.12, what);
        assertTrue(tries >= 30 && tries <= 42, what);
    }

    /**
     * [tag:ve_keep_armed_backs_off] SIM-1: pulls without a fuel cut, uploads that take 3 s, live data at 25 frames a
     * second, and three keep-armed answers in ten lost. The back-off, a count of twenty tries in a row without an
     * answer, never comes into play while the ECU answers most tries: the suspend never lapses between Start and the end
     * of 200 s, and it holds as early after Start as without a back-off.
     */
    @Test
    void aThirdOfTheKeepArmedAnswersLostOnPullsLeaveTheSuspendWholeFromStart() throws IniParsingException {
        VeLiveDyno.Truth truth = (c, rpm, load) -> 1 + 0.08 * (0.6 + 0.4 * Math.sin(rpm / 900.0 + load / 17.0 + c));
        VeLiveDyno dyno = new VeLiveDyno(2, truth, 3);
        dyno.detector = true;
        dyno.pollHz = 25;
        dyno.keepArmedNoAnswerShare = 0.3;
        VeLiveDyno.Scenario pulls = VeLiveDyno.pulls(400, 1500, 4800, 40, 95);
        VeLiveDyno.Scenario noCut = t -> {
            double[] point = pulls.at(t).clone();
            point[3] = 0;
            return point;
        };
        dyno.run(noCut, 2);
        dyno.startLive();
        double start = dyno.time;
        dyno.run(noCut, 200);
        double first = dyno.firstSuspended - start;
        double firstTaken = dyno.keepArmedWrites.isEmpty() ? Double.NaN : dyno.keepArmedWrites.get(0) - start;
        String what = String.format(Locale.ROOT, "%d tries, %d taken; %d lapses, %.1f s without suspend; first suspend "
                + "%.2f s after Start, first keep-armed write taken %.2f s after Start", dyno.keepArmedTries.size(),
            dyno.keepArmedWrites.size(), dyno.lapses, dyno.lapsedSeconds, first, firstTaken);
        System.out.println(what);
        assertTrue(dyno.keepArmedTries.size() > dyno.keepArmedWrites.size(), "some were not answered: " + what);
        assertEquals(0, dyno.lapses, what);
        // The keep-armed write at Start is not answered in this draw. Its retry waits on the link behind the first VE
        // upload, sent 1.22 s after Start and 3 s long, which reaches table 0 and begins the suspend 4.23 s after Start.
        // (With the two-try back-off the first suspend came 11.52 s after Start.)
        assertTrue(first <= 4.226 + 1e-9, what);
    }

    /**
     * [tag:ve_keep_armed] The course of {@link #aThirdOfTheKeepArmedAnswersLostOnPullsLeaveTheSuspendWholeFromStart}
     * over 22 draws of which answers are lost, among them draws 5, 6, 7, 29 and 67. Front-only uploads of 3 s rightly
     * go first; with a keep-armed write due 10 s after the last one, three lost answers in a row around them let the
     * ECU's 20 s run out in those five draws. With a write due {@link VeKeepArmed#KEEP_ARMED_SECONDS} = 5 s after the
     * last one there is room for them, and no draw lapses.
     */
    @Test
    void aThirdOfTheKeepArmedAnswersLostOnPullsLeaveTheSuspendWholeOverManyDraws() throws IniParsingException {
        long[] draws = {4242, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 29, 67};
        VeLiveDyno.Truth truth = (c, rpm, load) -> 1 + 0.08 * (0.6 + 0.4 * Math.sin(rpm / 900.0 + load / 17.0 + c));
        VeLiveDyno.Scenario pulls = VeLiveDyno.pulls(400, 1500, 4800, 40, 95);
        VeLiveDyno.Scenario noCut = t -> {
            double[] point = pulls.at(t).clone();
            point[3] = 0;
            return point;
        };
        StringBuilder lapsed = new StringBuilder();
        double worstWait = 0;
        for (long draw : draws) {
            VeLiveDyno dyno = new VeLiveDyno(2, truth, 3);
            dyno.detector = true;
            dyno.pollHz = 25;
            dyno.keepArmedNoAnswerShare = 0.3;
            // The reviewer's draws: seed 4242 for the first, then draw * 104729.
            dyno.keepArmedDraws = new java.util.Random(draw == 4242 ? 4242 : draw * 104729L);
            dyno.run(noCut, 2);
            dyno.startLive();
            dyno.run(noCut, 200);
            worstWait = Math.max(worstWait, dyno.keptWaiting.stream().mapToDouble(Double::doubleValue).max().orElse(0));
            if (dyno.lapses > 0) {
                lapsed.append(String.format(Locale.ROOT, " draw %d: %d lapses, %.1f s;", draw, dyno.lapses,
                    dyno.lapsedSeconds));
            }
        }
        String what = String.format(Locale.ROOT, "%d draws, worst wait of an upload behind keep-armed %.3f s, lapsed:%s",
            draws.length, worstWait, lapsed);
        System.out.println(what);
        assertEquals(0, lapsed.length(), what);
        // R1: an upload waits behind a keep-armed write at most its half-second answer time and one round trip.
        assertTrue(worstWait <= VeKeepArmed.ANSWER_MILLIS / 1000.0 + 0.02 + 1e-9, what);
    }

    /**
     * [tag:ve_keep_armed_backs_off] With three keep-armed writes in ten left without an answer and not taken, drawn per
     * try, the suspend still never lapses over 200 s of a hold where every cell is done.
     */
    @Test
    void aThirdOfTheKeepArmedWritesWithoutAnAnswerLeaveTheSuspendWhole() throws IniParsingException {
        VeLiveDyno dyno = live(72, RIGHT);
        dyno.keepArmedNoAnswerShare = 0.3;
        dyno.run(VeLiveDyno.hold(1, 1), 200);
        String what = String.format(Locale.ROOT, "%d tries, %d taken; %d lapses, %.1f s without suspend",
            dyno.keepArmedTries.size(), dyno.keepArmedWrites.size(), dyno.lapses, dyno.lapsedSeconds);
        System.out.println(what);
        assertTrue(dyno.keepArmedTries.size() > dyno.keepArmedWrites.size(), "some were not answered: " + what);
        assertEquals(0, dyno.lapses, what);
    }

    /**
     * [tag:ve_keep_armed_backs_off] The keep-armed tries of one session, answered as the test says half a second after
     * each, on ticks 0.1 s apart.
     */
    private static final class Tries {
        final ConfigurationImage image = VeAutotuneTestModel.image(true);
        final Asked ecu = new Asked(image);
        final VeKeepArmed keep = keep();
        double at;
        /** When the newest try went out. */
        double last;

        Tries() {
            keep.tick(0, ecu, image, true, true, false);
        }

        /** The newest try gets this answer half a second after it went out; then the time of the next try. */
        double answer(@org.jetbrains.annotations.Nullable VeKeepArmed.Answer said) {
            at += 0.5;
            ecu.answers.get(ecu.answers.size() - 1).accept(said);
            int asked = ecu.wanted.size();
            while (ecu.wanted.size() == asked && at < 2000) {
                at = Math.rint((at + 0.1) * 10) / 10;
                keep.tick(at, ecu, image, true, true, false);
            }
            double before = last;
            last = at;
            return at - before;
        }

        /** {@code count} tries in a row without an answer: the wait after each, from try to try. */
        List<Double> unanswered(int count) {
            List<Double> waits = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                waits.add(answer(VeKeepArmed.Answer.UNANSWERED));
            }
            return waits;
        }
    }

    /** From one try to the next after an answer half a second later: the retry counts from the tick that sees it. */
    private static final double RETRY = 0.6 + VeKeepArmed.RETRY_SECONDS;
    /** After twenty in a row the wait is 10 s, whatever the interval of keep-armed writes. */
    private static final double BACKED_OFF = 0.6 + 10;

    private static void allEqual(double expected, List<Double> waits, String what) {
        for (int i = 0; i < waits.size(); i++) {
            assertEquals(expected, waits.get(i), 1e-9, what + ", try " + (i + 1) + " of " + waits);
        }
    }

    /**
     * [tag:ve_keep_armed_backs_off] The back-off is a count and nothing else: after nineteen tries in a row without an
     * answer the next still comes {@link VeKeepArmed#RETRY_SECONDS} later, right after Start as well as after a write
     * the ECU took long ago or a moment ago; after twenty it waits {@link VeKeepArmed#KEEP_ARMED_SECONDS}. An answer,
     * taken or refused, starts the count anew.
     */
    @Test
    void twentyTriesInARowWithoutAnAnswerMakeTheNextWaitTenSeconds() {
        Tries tries = new Tries();
        int before = 19;
        // Right after Start, no write taken yet.
        allEqual(RETRY, tries.unanswered(before), "after Start, fewer than twenty in a row: 1 s");
        assertEquals(BACKED_OFF, tries.answer(VeKeepArmed.Answer.UNANSWERED), 1e-9, "twenty in a row: 10 s");
        assertEquals(BACKED_OFF, tries.answer(VeKeepArmed.Answer.UNANSWERED), 1e-9, "still 10 s");
        // A refusal is an answer.
        assertEquals(RETRY, tries.answer(VeKeepArmed.Answer.REFUSED), 1e-9, "a refusal: 1 s again");
        allEqual(RETRY, tries.unanswered(before), "after a refusal, fewer than twenty in a row: 1 s");
        assertEquals(BACKED_OFF, tries.answer(VeKeepArmed.Answer.UNANSWERED), 1e-9, "twenty in a row: 10 s");
        // A write taken: the next comes 5 s after it, and the count starts anew.
        double taken = tries.last;
        assertEquals(5, tries.answer(VeKeepArmed.Answer.TAKEN), 1e-9, "taken: the next 5 s after it");
        allEqual(RETRY, tries.unanswered(before), "a write taken a moment ago, then fewer than twenty in a row: 1 s");
        assertTrue(tries.at - taken > VeKeepArmed.SUSPEND_SECONDS, "the taken one is older than 20 s by now");
        assertEquals(BACKED_OFF, tries.answer(VeKeepArmed.Answer.UNANSWERED), 1e-9, "twenty in a row: 10 s");
        assertEquals(20, VeKeepArmed.UNANSWERED_BEFORE_BACK_OFF);
    }

    /**
     * [tag:ve_keep_armed_backs_off] A write of the session that the ECU took is an answer too: after twenty tries in a
     * row without an answer, such a write starts the count anew, and one more try without an answer is tried again
     * {@link VeKeepArmed#RETRY_SECONDS} later, not after the back-off's 10 s.
     */
    @Test
    void aSessionWriteTheEcuTookStartsTheCountAnew() {
        Tries tries = new Tries();
        allEqual(RETRY, tries.unanswered(19), "nineteen in a row: 1 s");
        assertEquals(BACKED_OFF, tries.answer(VeKeepArmed.Answer.UNANSWERED), 1e-9, "twenty in a row: 10 s");
        tries.keep.took(tries.at);
        assertEquals(RETRY, tries.answer(VeKeepArmed.Answer.UNANSWERED), 1e-9,
            "a write taken after twenty in a row: the next try without an answer is tried again 1 s later");
    }

    /**
     * [tag:ve_keep_armed_backs_off] "Nothing sent" (no answer at all: the link sent nothing) is no answer of the ECU: it
     * neither starts the count anew nor counts as a try without an answer.
     */
    @Test
    void nothingSentNeitherCountsNorStartsTheCountAnew() {
        Tries tries = new Tries();
        allEqual(RETRY, tries.unanswered(18), "eighteen in a row: 1 s");
        assertEquals(RETRY, tries.answer(null), 1e-9, "nothing sent: tried again 1 s later");
        assertEquals(RETRY, tries.answer(VeKeepArmed.Answer.UNANSWERED), 1e-9,
            "nineteen in a row: nothing sent did not count as one");
        assertEquals(BACKED_OFF, tries.answer(VeKeepArmed.Answer.UNANSWERED), 1e-9,
            "twenty in a row: nothing sent did not start the count anew");
    }

    /**
     * [tag:ve_keep_armed_rear_bytes] A write whose change of a rear cell rounds back to the bytes the cell had sends
     * nothing to the ECU's rear table: it is no touch of it. Here such writes come less than 5 s apart (the rear runs
     * lean until one goes out, then right for 1 s): they hold no keep-armed write back, the suspend holds, and every
     * write goes out on the same tick as without keep-armed.
     */
    @Test
    void aRearChangeThatLeavesTheRearBytesAsTheyWereHoldsNoKeepArmedWriteBack() throws IniParsingException {
        writesThatMissTheRearTableHoldNoKeepArmedWriteBack(0, true);
    }

    /** The same with writes to the front table alone, less than 5 s apart: they are no touch of the rear table. */
    @Test
    void frontTableWritesHoldNoKeepArmedWriteBack() throws IniParsingException {
        writesThatMissTheRearTableHoldNoKeepArmedWriteBack(1, false);
    }

    /**
     * Cylinder {@code lean} runs lean until a write goes out, then right for 1 s, for 90 s; with {@code roundsBack} no
     * write changes a byte of the rear table, else only the front table is written.
     */
    private static void writesThatMissTheRearTableHoldNoKeepArmedWriteBack(int lean, boolean roundsBack)
            throws IniParsingException {
        double[] ratio = {1.0};
        VeLiveDyno.Truth truth = (c, rpm, load) -> c == lean ? ratio[0] : 1.0;
        List<List<Double>> edits = new ArrayList<>();
        for (boolean keepArmed : new boolean[]{true, false}) {
            ratio[0] = 1.0;
            VeLiveDyno dyno = dyno(69, truth);
            dyno.keepArmed = keepArmed;
            dyno.ecu.rearRoundsBack = roundsBack;
            dyno.writable[0] = roundsBack;
            dyno.run(VeLiveDyno.hold(1, 1), 2);
            dyno.startLive();
            List<Double> at = new ArrayList<>();
            int seen = 0;
            double next = dyno.time + 5;
            while (dyno.time < 92) {
                ratio[0] = dyno.time >= next ? 1.06 : 1.0;
                dyno.run(VeLiveDyno.hold(1, 1), VeLiveDyno.TICK);
                if (dyno.ecu.edits > seen) {
                    seen = dyno.ecu.edits;
                    at.add(Math.rint(dyno.time * 1000) / 1000);
                    next = dyno.time + 1;
                }
            }
            edits.add(at);
            if (keepArmed) {
                String what = String.format(Locale.ROOT, "%d writes at %s; keep-armed writes at %s; %d lapses, %.1f s "
                    + "without suspend", dyno.session.writes, at, dyno.keepArmedWrites, dyno.lapses, dyno.lapsedSeconds);
                assertTrue(dyno.session.writes >= 5, what);
                for (int i = 1; i < at.size(); i++) {
                    // Counted as touches of the rear table, writes this close would keep every keep-armed write back.
                    assertTrue(at.get(i) - at.get(i - 1) < VeKeepArmed.KEEP_ARMED_SECONDS, what);
                }
                assertArrayEquals(dyno.table0(dyno.start), dyno.table0(dyno.ecu.ram), "nothing reached the rear table");
                assertEquals(0, dyno.lapses, what);
                List<Double> kept = dyno.keepArmedWrites;
                assertTrue(kept.size() >= 8, what);
                for (int i = 1; i < kept.size(); i++) {
                    assertTrue(kept.get(i) - kept.get(i - 1) < VeKeepArmed.SUSPEND_SECONDS - 2, what);
                }
            }
        }
        assertFalse(edits.get(0).isEmpty());
        assertEquals(edits.get(1), edits.get(0), "every write goes out on the same tick as without keep-armed");
    }

    /**
     * [tag:ve_keep_armed] A session write to the rear table that the ECU's RAM is seen to hold is evidence that the
     * suspend holds, counted from when it went out: here the rear needs more fuel all along, so the session writes it
     * more often than every 5 s and the evidence comes from its own writes.
     */
    @Test
    void aSessionWriteTheEcuTookIsEvidence() throws IniParsingException {
        double[] ratio = {1.0};
        VeLiveDyno dyno = dyno(70, (c, rpm, load) -> c == 0 ? ratio[0] : 1.0);
        dyno.run(VeLiveDyno.hold(1, 1), 2);
        dyno.startLive();
        drift(dyno, ratio, 30);
        double lastKept = dyno.keepArmedWrites.stream().mapToDouble(Double::doubleValue).max().orElse(0);
        double tookAt = dyno.writer.keepArmed().tookAt();
        String what = String.format(Locale.ROOT, "%d writes; keep-armed writes at %s; took at %.2f, now %.2f",
            dyno.session.writes, dyno.keepArmedWrites, tookAt, dyno.time);
        assertTrue(dyno.session.writes >= 5, what);
        assertTrue(tookAt > lastKept + 1 && dyno.time - tookAt < VeLiveWriter.WRITE_INTERVAL + 2, what);
    }

    /** Runs {@code seconds} on one cell whose fuel need grows by 0.4 % a second, so fuel is to be added all along. */
    private static void drift(VeLiveDyno dyno, double[] ratio, double seconds) {
        double from = dyno.time;
        while (dyno.time < from + seconds) {
            ratio[0] = 1 + 0.004 * (dyno.time - from);
            dyno.run(VeLiveDyno.hold(1, 1), VeLiveDyno.TICK);
        }
    }

    /** It moves no pace and no queue of the writer. */
    @Test
    void aKeepArmedWriteMovesNoPaceOfTheWriter() throws IniParsingException {
        VeLiveDyno dyno = live(53, (c, rpm, load) -> 1.05);
        dyno.run(VeLiveDyno.hold(1, 1), 30);
        int seen = dyno.keepArmedTries.size();
        double sentAt = dyno.writer.sentAtForUnitTest();
        double[] added = {dyno.writer.addedAtForUnitTest(0), dyno.writer.addedAtForUnitTest(1)};
        dyno.run(VeLiveDyno.hold(1, 1), 25);
        assertTrue(dyno.keepArmedTries.size() >= seen + 2, dyno.keepArmedTries.toString());
        assertEquals(sentAt, dyno.writer.sentAtForUnitTest());
        assertEquals(added[0], dyno.writer.addedAtForUnitTest(0));
        assertEquals(added[1], dyno.writer.addedAtForUnitTest(1));
        assertNull(dyno.writer.waitingForUnitTest());
        assertFalse(dyno.writer.tablesApartForUnitTest());
    }

    // b. It is not a VE change.

    @Test
    void itIsNoVeChange() throws IniParsingException {
        VeLiveDyno dyno = live(54, RIGHT);
        for (int i = 0; i < 600; i++) {
            dyno.run(VeLiveDyno.hold(1, 1), 0.1);
            assertFalse(dyno.writer.inFlight(), "no write the writer waits for, at " + dyno.time);
            assertEquals(VeLiveWriter.State.RUNNING, dyno.writer.state());
        }
        assertTrue(dyno.keepArmedWrites.size() >= 6, dyno.keepArmedWrites.toString());
        assertEquals(0, dyno.ecu.edits, "no edit in Tuning");
        assertEquals(0, dyno.ecu.undoSteps, "no undo step");
        assertEquals(0, dyno.session.writes);
        assertEquals(0, dyno.session.writtenCells);
        assertEquals("Live tuning: 0 cells changed in 0 writes.", dyno.writer.message());
        assertTrue(dyno.session.holdsStart(dyno.ecu.working()), "the working tune is the one from Start");
        assertTrue(dyno.writer.holdsLastWrite(dyno.ecu.working()));
        assertEquals(1, dyno.history()[0][0][0].size(), "the RAM never held another value there");
        for (int t = 0; t < 2; t++) {
            assertTrue(dyno.session.writable(t));
            assertNull(dyno.session.removalStop(t));
        }
        assertEquals("[Rear: no cell changed, Front: no cell changed]", dyno.session.summary().toString());
    }

    // c. It never changes a value.

    @Test
    void itSendsTheBytesTheRamHoldsAndNothingWithoutThem() throws IniParsingException {
        VeLiveDyno dyno = live(55, (c, rpm, load) -> 1.06);
        dyno.run(VeLiveDyno.hold(1, 1), 60);
        assertTrue(dyno.session.writes >= 1);
        assertTrue(dyno.keepArmedWrites.size() >= 4, dyno.keepArmedWrites.toString());
        assertFalse(dyno.keepArmedSame.contains(false), "the bytes the RAM held: " + dyno.keepArmedSame);
        // Without a link the console does not know the RAM: nothing goes out.
        int tries = dyno.keepArmedTries.size();
        dyno.ecu.connection = null;
        dyno.run(VeLiveDyno.hold(1, 1), 25);
        assertEquals(tries, dyno.keepArmedTries.size());
    }

    /** A hand edit of that cell stops the session; no later keep-armed write brings the old value back. */
    @Test
    void aHandEditOfTheCellIsNotUndone() throws IniParsingException {
        VeLiveDyno dyno = live(56, RIGHT);
        dyno.run(VeLiveDyno.hold(1, 1), 12);
        ConfigurationImage edited = dyno.ecu.working.clone();
        dyno.tunes.get(0).writeVe(edited, 0, 0, 77);
        dyno.ecu.working = edited;
        dyno.ecu.ram = edited.clone();
        int tries = dyno.keepArmedTries.size();
        dyno.run(VeLiveDyno.hold(1, 1), 30);
        assertEquals(VeLiveWriter.State.STOPPED, dyno.writer.state(), dyno.writer.message());
        assertEquals(tries, dyno.keepArmedTries.size());
        assertEquals(77, com.opensr5.ConfigurationImageGetterSetter.getArrayValues(dyno.fields[0], dyno.ecu.ram)[0][0],
            1e-9);
    }

    @Test
    void aKeepArmedWriteThatFindsOtherBytesInTheRamIsNotSent() throws IniParsingException {
        VeLiveDyno dyno = dyno(57, RIGHT);
        dyno.run(VeLiveDyno.hold(1, 1), 1);
        VeKeepArmed keep = VeKeepArmed.of(dyno.tunes, facts(true, true, true));
        VeKeepArmed.Answer[] answer = {VeKeepArmed.Answer.REFUSED};
        byte[] other = dyno.ecu.ram.getRange(keep.offset, keep.size);
        other[0]++;
        dyno.ecu.keepArmed(keep.offset, other, () -> true, took -> answer[0] = took);
        dyno.run(VeLiveDyno.hold(1, 1), 0.1);
        assertNull(answer[0], "not sent");
        assertTrue(dyno.keepArmedWrites.isEmpty());
        assertFalse(dyno.suspended());
    }

    // d. It gives way.

    @Test
    void itNeverGoesOutWhileAWriteOfTheSessionIsOnItsWay() throws IniParsingException {
        VeLiveDyno dyno = dyno(58, (c, rpm, load) -> 1.15);
        dyno.ecu.uploadDelay = 3;
        dyno.run(VeLiveDyno.hold(1, 1), 2);
        dyno.startLive();
        int asked = 0;
        boolean sawFlight = false;
        for (int i = 0; i < 2000; i++) {
            boolean flying = dyno.writer.inFlight();
            dyno.run(VeLiveDyno.hold(1, 1), VeLiveDyno.TICK);
            if (dyno.keepArmedTries.size() > asked) {
                assertFalse(flying, "asked for while a write was on its way, at " + dyno.time);
                asked = dyno.keepArmedTries.size();
            }
            sawFlight |= flying;
        }
        assertTrue(sawFlight);
        assertTrue(asked >= 2, dyno.keepArmedTries.toString());
        assertEquals(0, dyno.lapses, "a 3 s upload still leaves the suspend whole: " + dyno.lapsedSeconds);
    }

    @Test
    void itGivesWayToATrimMoveCheckOrClearOnTheLink() throws IniParsingException {
        VeLiveDyno dyno = dyno(59, RIGHT);
        boolean[] free = {false};
        dyno.keepArmed = false;
        dyno.run(VeLiveDyno.hold(1, 1), 2);
        dyno.startLive();
        dyno.writer.keepArmed(VeKeepArmed.of(dyno.tunes, facts(true, true, free)));
        dyno.run(VeLiveDyno.hold(1, 1), 15);
        assertTrue(dyno.keepArmedTries.isEmpty());
        free[0] = true;
        dyno.run(VeLiveDyno.hold(1, 1), 0.2);
        assertEquals(1, dyno.keepArmedTries.size());
    }

    /** Restore and Stop drop a keep-armed write still waiting for the link. */
    @Test
    void restoreDropsAKeepArmedWriteThatWaitsForTheLink() throws IniParsingException {
        VeLiveDyno dyno = live(60, (c, rpm, load) -> 1.06);
        dyno.run(VeLiveDyno.hold(1, 1), 30);
        assertTrue(dyno.session.writes >= 1);
        // Restore comes right after a keep-armed write was asked for, before it gets the link.
        while (dyno.keepArmedTries.size() < 4) {
            dyno.run(VeLiveDyno.hold(1, 1), VeLiveDyno.PLANT_STEP);
        }
        int landed = dyno.keepArmedWrites.size();
        assertTrue(dyno.writer.restore(dyno.time));
        dyno.run(VeLiveDyno.hold(1, 1), 3);
        assertEquals(VeLiveWriter.State.RESTORED, dyno.writer.state(), dyno.writer.message());
        assertTrue(dyno.keepArmedWrites.size() <= landed + 1, "at most the one already on the link");
        int after = dyno.keepArmedTries.size();
        dyno.run(VeLiveDyno.hold(1, 1), 25);
        assertEquals(after, dyno.keepArmedTries.size(), "none after Restore");
        assertArrayEquals(dyno.table0(dyno.start), dyno.table0(dyno.ecu.ram), "the starting VE is back");
    }

    // e. It stops; and where it does not apply, the tool is as before.

    @Test
    void itStopsOnALostLinkAndGoesOnWhenTheEcuIsBack() throws IniParsingException {
        VeLiveDyno dyno = live(61, RIGHT);
        dyno.run(VeLiveDyno.hold(1, 1), 5);
        int tries = dyno.keepArmedTries.size();
        dyno.ecu.connection = null;
        dyno.run(VeLiveDyno.hold(1, 1), 25);
        assertEquals(tries, dyno.keepArmedTries.size());
        assertEquals(VeLiveWriter.State.PAUSED, dyno.writer.state());
        dyno.ecu.connection = new Object();
        dyno.run(VeLiveDyno.hold(1, 1), 0.3);
        assertEquals(tries + 1, dyno.keepArmedTries.size(), "the suspend ran out: at once");
    }

    @Test
    void nothingGoesOutInManualWriteModeWithTheEngineStoppedOrTheDetectorOff() throws IniParsingException {
        // Manual write mode pauses the session, and Tuning sends nothing then: no keep-armed write either.
        VeLiveDyno manual = live(62, RIGHT);
        manual.run(VeLiveDyno.hold(1, 1), 1);
        int tries = manual.keepArmedTries.size();
        manual.ecu.manual = true;
        manual.run(VeLiveDyno.hold(1, 1), 25);
        assertEquals(VeLiveWriter.State.PAUSED, manual.writer.state());
        assertEquals(tries, manual.keepArmedTries.size());

        VeLiveDyno stopped = dyno(63, RIGHT);
        VeLiveDyno.Scenario off = t -> new double[]{0, 100, 0, 0};
        stopped.run(off, 2);
        stopped.startLive();
        stopped.run(off, 25);
        assertTrue(stopped.keepArmedTries.isEmpty(), "engine stopped");

        VeLiveDyno detectorOff = live(64, RIGHT);
        detectorOff.run(VeLiveDyno.hold(1, 1), 0.2);
        detectorOff.detector = false;
        detectorOff.run(VeLiveDyno.hold(1, 1), 25);
        assertEquals(1, detectorOff.keepArmedTries.size(), "only the one sent at Start before the setting changed");
        VeLiveDyno never = new VeLiveDyno(64, RIGHT, 0.3);
        never.run(VeLiveDyno.hold(1, 1), 2);
        never.startLive();
        never.run(VeLiveDyno.hold(1, 1), 25);
        assertTrue(never.keepArmedTries.isEmpty(), "detector off");
    }

    /** With the detector off the writer does exactly what it does without keep-armed. */
    @Test
    void withTheDetectorOffEveryWriteIsAsWithoutKeepArmed() throws IniParsingException {
        VeLiveDyno.Truth truth = (c, rpm, load) -> 1 + 0.07 * Math.sin(rpm / 900.0 + c);
        List<String> edits = new ArrayList<>();
        for (boolean keepArmed : new boolean[]{true, false}) {
            VeLiveDyno dyno = new VeLiveDyno(65, truth, 0.3);
            dyno.keepArmed = keepArmed;
            StringBuilder log = new StringBuilder();
            dyno.onWrite = write -> log.append(String.format(Locale.ROOT, "%.3f:%d/%d/%d=%.1f ", write[0],
                (int) write[1], (int) write[2], (int) write[3], write[5]));
            dyno.run(VeLiveDyno.hold(1, 1), 2);
            dyno.startLive();
            for (int[] cell : new int[][]{{1, 1}, {2, 2}, {1, 3}}) {
                dyno.run(VeLiveDyno.hold(cell[0], cell[1]), 20);
            }
            assertTrue(dyno.keepArmedTries.isEmpty());
            edits.add(log.toString());
        }
        assertFalse(edits.get(0).isEmpty());
        assertEquals(edits.get(1), edits.get(0));
    }

    // f. A failed keep-armed write.

    @Test
    void aFailedKeepArmedWriteIsTriedAgainASecondLaterAndTheSessionGoesOn() throws IniParsingException {
        VeLiveDyno dyno = dyno(66, RIGHT);
        dyno.keepArmedFails = true;
        dyno.run(VeLiveDyno.hold(1, 1), 2);
        dyno.startLive();
        dyno.run(VeLiveDyno.hold(1, 1), 10);
        assertTrue(dyno.writer.active());
        assertEquals(VeLiveWriter.State.RUNNING, dyno.writer.state(), dyno.writer.message());
        List<Double> tries = dyno.keepArmedTries;
        assertTrue(tries.size() >= 8 && tries.size() <= 11, tries.toString());
        for (int i = 1; i < tries.size(); i++) {
            double gap = tries.get(i) - tries.get(i - 1);
            assertTrue(gap >= VeKeepArmed.RETRY_SECONDS - 1e-9 && gap <= VeKeepArmed.RETRY_SECONDS
                + 2 * VeLiveDyno.TICK + 1e-9, "tries " + tries);
        }
        assertTrue(dyno.keepArmedWrites.isEmpty());
        // Once the ECU takes it again, the 5 s count from then.
        dyno.keepArmedFails = false;
        dyno.run(VeLiveDyno.hold(1, 1), 1.5);
        int taken = dyno.keepArmedWrites.size();
        assertEquals(1, taken);
        int asked = tries.size();
        double took = tries.get(asked - 1);
        dyno.run(VeLiveDyno.hold(1, 1), took + VeKeepArmed.KEEP_ARMED_SECONDS - dyno.time - 0.1);
        assertEquals(asked, tries.size(), "the next one 5 s after the one taken: " + tries);
        dyno.run(VeLiveDyno.hold(1, 1), 0.3);
        assertEquals(asked + 1, tries.size(), tries.toString());
    }

    // g. A paused session.

    @Test
    void aPausedSessionIsKeptArmed() throws IniParsingException {
        VeLiveDyno dyno = live(67, RIGHT);
        dyno.run(VeLiveDyno.hold(1, 1), 3);
        dyno.hold = "Paused: a test hold.";
        dyno.run(VeLiveDyno.hold(1, 1), 60);
        assertEquals(VeLiveWriter.State.PAUSED, dyno.writer.state());
        assertTrue(dyno.keepArmedWrites.size() >= 6, dyno.keepArmedWrites.toString());
        assertEquals(0, dyno.lapses);
        assertTrue(dyno.suspended());
    }

    /**
     * [tag:ve_keep_armed] "Still wanted" belongs to one request: after a request got no answer for 20 s and a new one
     * went out, the old one, if it gets the link late, is no longer wanted, so the ECU gets no duplicate.
     */
    @Test
    void stillWantedBelongsToOneRequest() {
        ConfigurationImage image = VeAutotuneTestModel.image(true);
        List<java.util.function.BooleanSupplier> asked = new ArrayList<>();
        VeApplySequenceTest.FakeEcu ecu = new VeApplySequenceTest.FakeEcu(image, null) {
            @Override
            public void keepArmed(int offset, byte[] bytes, java.util.function.BooleanSupplier stillWanted,
                                  java.util.function.Consumer<VeKeepArmed.Answer> result) {
                // On the link's queue: no answer comes.
                asked.add(stillWanted);
            }
        };
        VeKeepArmed keep = new VeKeepArmed(facts(true, true, true), 0, 18, 2);
        keep.tick(0, ecu, image, true, true, false);
        assertEquals(1, asked.size());
        keep.tick(VeKeepArmed.SUSPEND_SECONDS + 1, ecu, image, true, true, false);
        assertEquals(2, asked.size(), "a new request after 20 s without an answer");
        assertFalse(asked.get(0).getAsBoolean(), "the one given up is not sent");
        assertTrue(asked.get(1).getAsBoolean(), "the new one is");
    }

    /**
     * [tag:ve_keep_armed] A request given up after 20 s without an answer is no longer wanted at once, also on a tick
     * that sends no new one (here fuel is due), so it does not go out if it gets the link late.
     */
    @Test
    void aRequestGivenUpIsNotWantedAlsoWithoutANewOne() {
        ConfigurationImage image = VeAutotuneTestModel.image(true);
        Asked ecu = new Asked(image);
        VeKeepArmed keep = keep();
        keep.tick(0, ecu, image, true, true, false);
        assertEquals(1, ecu.wanted.size());
        keep.tick(VeKeepArmed.SUSPEND_SECONDS + 1, ecu, image, true, false, false);
        assertEquals(1, ecu.wanted.size(), "fuel is due: no new request");
        assertFalse(ecu.wanted.get(0).getAsBoolean(), "the one given up is not sent");
    }

    /** [tag:ve_keep_armed] The ECU's settings page is page 0: a rear table on another page is not kept armed. */
    @Test
    void aRearTableOffTheSettingsPageIsNotKeptArmed() throws IniParsingException {
        com.opensr5.ini.IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.image(true);
        List<VeAutotune> tunes = new ArrayList<>();
        tunes.add(VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0))));
        assertNotNull(VeKeepArmed.of(tunes, null), "page 0");
        tunes.get(0).ve.field.setPageIndex(0x100);
        assertNull(VeKeepArmed.of(tunes, null), "another page");
    }

    // h. Each rule of a keep-armed write on its own (code review M1).

    /** An ECU that keeps each keep-armed request as asked: its "still wanted" and where its answer goes. */
    private static final class Asked extends VeApplySequenceTest.FakeEcu {
        final List<BooleanSupplier> wanted = new ArrayList<>();
        final List<Consumer<VeKeepArmed.Answer>> answers = new ArrayList<>();

        Asked(ConfigurationImage image) {
            super(image, null);
        }

        @Override
        public void keepArmed(int offset, byte[] bytes, BooleanSupplier stillWanted,
                              Consumer<VeKeepArmed.Answer> result) {
            wanted.add(stillWanted);
            answers.add(result);
        }
    }

    /** Keep-armed on the test model's first rear cell (offset 18, one U16), every fact holding. */
    private static VeKeepArmed keep() {
        return new VeKeepArmed(facts(true, true, true), 0, 18, 2);
    }

    /** Fuel that waits for its pace keeps a keep-armed write back; once nothing is due it goes out. */
    @Test
    void aTickWithFuelDueSendsNothing() {
        ConfigurationImage image = VeAutotuneTestModel.image(true);
        Asked ecu = new Asked(image);
        VeKeepArmed keep = keep();
        keep.tick(0, ecu, image, true, false, false);
        assertEquals(0, ecu.wanted.size(), "fuel is due");
        keep.tick(0.1, ecu, image, true, true, false);
        assertEquals(1, ecu.wanted.size(), "nothing due");
    }

    /**
     * A write of the session on its way keeps a keep-armed write back. The writer itself calls {@link VeKeepArmed#tick}
     * only once no write is on its way; this pins the class's own rule.
     */
    @Test
    void aTickWithAWriteOfTheSessionOnItsWaySendsNothing() {
        ConfigurationImage image = VeAutotuneTestModel.image(true);
        Asked ecu = new Asked(image);
        VeKeepArmed keep = keep();
        keep.tick(0, ecu, image, true, true, true);
        assertEquals(0, ecu.wanted.size(), "a write of the session is on its way");
        keep.tick(0.1, ecu, image, true, true, false);
        assertEquals(1, ecu.wanted.size());
    }

    /** One keep-armed write at a time: while its answer is due no other goes out; after it, 5 s from when it went. */
    @Test
    void aKeepArmedWriteWhoseAnswerIsDueIsNotSentAgain() {
        ConfigurationImage image = VeAutotuneTestModel.image(true);
        Asked ecu = new Asked(image);
        VeKeepArmed keep = keep();
        keep.tick(0, ecu, image, true, true, false);
        keep.tick(12, ecu, image, true, true, false);
        assertEquals(1, ecu.wanted.size(), "its answer is still due after 12 s");
        ecu.answers.get(0).accept(VeKeepArmed.Answer.TAKEN);
        keep.tick(12.1, ecu, image, true, true, false);
        assertEquals(2, ecu.wanted.size(), "taken: the next one 5 s after the one taken went out");
    }

    /** Stop ends a request: it is no longer wanted, and an answer that still comes counts for nothing. */
    @Test
    void stopDropsTheRequestAndItsAnswer() {
        ConfigurationImage image = VeAutotuneTestModel.image(true);
        Asked ecu = new Asked(image);
        VeKeepArmed keep = keep();
        keep.tick(0, ecu, image, true, true, false);
        assertTrue(ecu.wanted.get(0).getAsBoolean());
        keep.stop();
        assertFalse(ecu.wanted.get(0).getAsBoolean(), "not sent if it gets the link after Stop");
        ecu.answers.get(0).accept(VeKeepArmed.Answer.TAKEN);
        assertTrue(Double.isNaN(keep.tookAt()), "no evidence of a suspend from it");
    }

    /** A write of the session takes the place of a keep-armed write still waiting for the link. */
    @Test
    void aWriteOfTheSessionTakesThePlaceOfAKeepArmedWriteWaitingForTheLink() {
        ConfigurationImage image = VeAutotuneTestModel.image(true);
        Asked ecu = new Asked(image);
        VeKeepArmed keep = keep();
        keep.tick(0, ecu, image, true, true, false);
        keep.writing();
        assertFalse(ecu.wanted.get(0).getAsBoolean(), "not sent when it gets the link");
    }

    /** A copy of the RAM that does not hold the whole cell sends nothing. */
    @Test
    void aRamCopyWithoutTheWholeCellSendsNothing() {
        ConfigurationImage image = VeAutotuneTestModel.image(true);
        Asked ecu = new Asked(image);
        VeKeepArmed keep = keep();
        keep.tick(0, ecu, new ConfigurationImage(19, image.getByteOrder()), true, true, false);
        assertEquals(0, ecu.wanted.size(), "the RAM copy ends inside the cell");
        keep.tick(0.1, ecu, image, true, true, false);
        assertEquals(1, ecu.wanted.size());
    }

    /**
     * A lost link ends the keep-armed write on it: once the ECU is back, the next one goes out at once, without waiting
     * for the answer of the old link, and the old one is no longer wanted.
     */
    @Test
    void aLostLinkEndsTheKeepArmedWriteOnIt() throws IniParsingException {
        VeLiveDyno dyno = dyno(70, RIGHT);
        dyno.keepArmedLink = 2;
        dyno.run(VeLiveDyno.hold(1, 1), 2);
        dyno.startLive();
        dyno.run(VeLiveDyno.hold(1, 1), 0.5);
        assertEquals(1, dyno.keepArmedTries.size(), dyno.keepArmedTries.toString());
        dyno.ecu.connection = null;
        dyno.run(VeLiveDyno.hold(1, 1), 0.3);
        assertEquals(VeLiveWriter.State.PAUSED, dyno.writer.state());
        assertFalse(dyno.keepArmedWanted.get(0).getAsBoolean(), "the write on the old link is no longer wanted");
        dyno.ecu.connection = new Object();
        dyno.run(VeLiveDyno.hold(1, 1), 0.3);
        assertEquals(2, dyno.keepArmedTries.size(), "the next one at once on the new link: " + dyno.keepArmedTries);
    }

    /**
     * [tag:ve_keep_armed] G3 (d): the session's start counts from Start, not from the first tick that reaches
     * keep-armed: a link lost right after Start still gets "has not reached ... since Start" after its 20 s.
     */
    @Test
    void theSessionsStartCountsFromStart() throws IniParsingException {
        com.opensr5.ini.IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.image(true);
        VeApplySequenceTest.FakeEcu ecu = new VeApplySequenceTest.FakeEcu(image, null);
        List<VeAutotune> tunes = new ArrayList<>();
        for (com.opensr5.ini.VeAnalyzeMap map : ini.getVeAnalyzeMaps()) {
            tunes.add(VeOldLimits.tune(new VeAutotune(ini, image, map)));
        }
        VeLiveSession session = new VeLiveSession(tunes, new boolean[tunes.size()], image, VeOldLimits.LIMITS);
        VeLiveWriter writer = new VeLiveWriter(session, ecu);
        VeKeepArmed keep = keep();
        writer.keepArmed(keep);
        writer.start(5);
        ecu.connection = null;
        writer.tick(5.1, () -> 5.1, 5.1, null);
        writer.tick(30, () -> 30, 30, null);
        assertEquals(VeLiveWriter.State.PAUSED, writer.state());
        assertEquals(5, keep.firstTick(), 1e-9, "from Start");
    }

    private static VeKeepArmed.Facts facts(boolean detector, boolean running, boolean linkFree) {
        return facts(detector, running, new boolean[]{linkFree});
    }

    private static VeKeepArmed.Facts facts(boolean detector, boolean running, boolean[] linkFree) {
        return new VeKeepArmed.Facts() {
            @Override
            public boolean detectorOn() {
                return detector;
            }

            @Override
            public boolean engineRunning() {
                return running;
            }

            @Override
            public boolean linkFree() {
                return linkFree[0];
            }
        };
    }
}
