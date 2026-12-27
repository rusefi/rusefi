package com.rusefi.ui.widgets.tune;

import com.rusefi.ini.reader.IniParsingException;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * With every table on the standard delay model live tuning does exactly what the references in {@code delay-parity/}
 * hold: the same writes (cell, value, time), the same statuses and the same learned statistics, tick for tick.
 * <p>
 * The references are recorded by running this class with the system property {@link #RECORD} naming a folder. A run
 * without it compares against them line by line.
 * Each trace holds every VE write and trim write in full, every status change in full, once per simulated second a
 * hash over every tick's statistics, statuses and judged points, and at the end every cell's statistics in full. The
 * traces of exhaust reversion at high load ([tag:ve_reversion_adds_fuel]) also hold every write sent with its flagged
 * and lean marks, every change of the additions waiting for an upload, and per cell the flagged lean statistics, their
 * newest data and the fuel added on flagged readings.
 */
class VeDelayParityTest {
    /** System property: the folder to record the traces into instead of comparing. */
    static final String RECORD = "ve.delay.parity.record";
    private static final String RESOURCES = "/com/rusefi/ui/widgets/tune/delay-parity/";

    /** Holds of single cells, constant-throttle pulls with overrun cuts, both cylinders, a pause in the frames. */
    private static List<String> holdsAndPulls(double hz, boolean stft, double film) throws IniParsingException {
        return holdsAndPulls(hz, stft, film, engine -> {
        });
    }

    private static List<String> holdsAndPulls(double hz, boolean stft, double film, Consumer<VeAutotuneEngine> setup)
            throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(11, VeLiveSessionTest.SMOOTH, 0.3);
        setup.accept(dyno.engine);
        dyno.pollHz = hz;
        dyno.stft = stft;
        dyno.film = film;
        dyno.cutInvalid = film > 0;
        Recorder recorder = new Recorder(dyno);
        recorder.run(VeLiveDyno.hold(0, 0), 2);
        dyno.startLive();
        int[][] cells = {{1, 1}, {2, 3}, {3, 2}, {1, 4}, {0, 2}};
        for (int[] cell : cells) {
            recorder.run(VeLiveDyno.hold(cell[0], cell[1]), 6);
        }
        recorder.run(VeLiveDyno.pulls(1000, VeLiveSessionTest.PULL_FROM, VeLiveSessionTest.PULL_TO,
            VeLiveSessionTest.LOAD_FROM, VeLiveSessionTest.LOAD_TO), 3 * 7.8);
        recorder.run(VeLiveDyno.pulls(600, VeLiveSessionTest.PULL_FROM, VeLiveSessionTest.PULL_TO, 45, 85), 2 * 10);
        VeLiveDyno.Scenario hold = VeLiveDyno.hold(2, 2);
        recorder.run(hold, 3);
        dyno.framesPaused = true;
        recorder.run(hold, 0.6);
        dyno.framesPaused = false;
        recorder.run(hold, 5);
        return recorder.finish();
    }

    /**
     * The ECU's closed loop with learned trims the session counts and reads; with {@code clear} an old trim the ECU does
     * not unlearn is cleared by the rich-only trim clear while live tuning runs.
     */
    private static List<String> trimsCase(boolean clear, boolean learning, double truth, double rear, double front,
                                          VeLiveDyno.Scenario where) throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(31, (c, rpm, load) -> truth, 0.3, true);
        dyno.closedLoop = true;
        dyno.learning = learning;
        dyno.modelWidebands();
        dyno.closedLoopDelay = 0;
        dyno.rescue = clear;
        dyno.trims = new double[][][]{trims(rear), trims(front)};
        Recorder recorder = new Recorder(dyno);
        recorder.run(where, 5);
        dyno.startLive();
        recorder.run(where, 40);
        recorder.line("clears " + (dyno.clear == null ? 0 : dyno.clear.records().size()));
        return recorder.finish();
    }

    /** An unsteady idle on the bike's idle cells, the ECU's closed loop learning, the idle test setting on or off. */
    private static List<String> idle(boolean average, double hz) throws IniParsingException {
        VeLiveDyno dyno = VeIdleHoldTest.bikeDyno(41, 1.06, hz, true);
        for (VeAutotune tune : dyno.tunes) {
            tune.averageHold = average;
        }
        VeIdleTrace trace = new VeIdleTrace(41, 35 + 45 + 1, VeIdleTrace.RPM, VeIdleTrace.LOAD, 1);
        Recorder recorder = new Recorder(dyno);
        recorder.run(trace, 35);
        dyno.startLive();
        recorder.run(trace, 45);
        return recorder.finish();
    }

    /**
     * [tag:ve_reversion_adds_fuel] The rear reads lean from exhaust reversion at high load while it runs rich there: the
     * high row and the row below cell by cell, with uploads taking {@code upload} seconds. Flagged lean readings are
     * learned in the warning row and writes of them alone go out. With {@code queue}, cell 1/3 of both tables collects
     * lean data while locked and is unlocked once such a write uploads, so that its addition waits behind it.
     * @param highLoad the rear's true VE ratio from 80 kPa
     */
    private static List<String> reversionAtHighLoad(double upload, double partLoad, double highLoad, boolean queue)
            throws IniParsingException {
        VeLiveDyno.Truth truth = (c, rpm, load) -> c == 0 && load >= 80 ? highLoad : load < 60 ? partLoad
            : VeLiveSessionTest.SMOOTH.ratio(c, rpm, load);
        VeLiveDyno dyno = new VeLiveDyno(2, truth, upload);
        // [tag:ve_lug_filter] Holds 1000 rpm from 55 kPa for another rule: the lugging filter is off.
        dyno.limit(dyno.limits.withoutLugFilter());
        dyno.stft = true;
        dyno.reversion = VeReversionHighLoadTest.chatter(1.07, 0.06, 80);
        Recorder recorder = new Recorder(dyno, true);
        for (VeAutotune tune : dyno.tunes) {
            tune.setLocked(1, 3, queue);
        }
        recorder.run(VeLiveDyno.hold(1, 3), 4);
        VeLiveDyno.Scenario high = VeLiveDyno.hold(VeReversionHighLoadTest.HIGH_ROW, 0);
        recorder.run(high, 2);
        dyno.startLive();
        if (queue) {
            while (!(dyno.writer.inFlight() && dyno.session.lastSentForUnitTest != null
                    && dyno.session.lastSentForUnitTest.flaggedOnly()) && dyno.time < 30) {
                recorder.run(high, VeLiveDyno.TICK);
            }
            for (VeAutotune tune : dyno.tunes) {
                tune.setLocked(1, 3, false);
            }
        }
        for (int col = 0; col < VeAutotuneTestModel.RPM_BINS.length; col++) {
            recorder.run(VeLiveDyno.hold(VeReversionHighLoadTest.HIGH_ROW, col), 8);
            recorder.run(VeLiveDyno.hold(1, col), 4);
            recorder.run(VeLiveDyno.hold(VeReversionHighLoadTest.HIGH_ROW - 1, col), 6);
        }
        return recorder.finish();
    }

    @Test
    void reversionAtHighLoadLearnsFlaggedReadingsAndWritesThemAlone() throws Exception, IniParsingException {
        List<String> trace = reversionAtHighLoad(0.3, 1.0, 0.93, false);
        // The front's flagged change joins the rear's addition at 1/3 (which keeps half of its data and is written
        // again a second later); a write of flagged readings alone is in reversion-long-upload.
        assertTrue(trace.stream().anyMatch(line -> line.startsWith("sent ") && line.contains(" F ")),
            "a write of flagged readings goes out");
        assertTrue(trace.stream().anyMatch(line -> line.startsWith("learned ")
            && Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1)) > 0),
            "flagged lean readings are learned");
        check("reversion-high-load", trace);
    }

    @Test
    void anAdditionQueuesBehindALongUploadOfFlaggedReadingsAlone() throws Exception, IniParsingException {
        // The rear runs 3 % rich at high load: 7 % rich, its removals in the warning row wait for its readings since
        // each write to read rich ([tag:ve_removal_waits_for_since_write]), which the reversion keeps from happening,
        // and no write of flagged readings alone goes out before 30 s.
        List<String> trace = reversionAtHighLoad(1.5, 1.08, 0.97, true);
        assertTrue(trace.stream().anyMatch(line -> line.startsWith("q ") && !line.endsWith(" none")),
            "an addition waits for an upload of flagged readings alone");
        check("reversion-long-upload", trace);
    }

    @Test
    void holdsAndPullsAt20FramesASecond() throws Exception, IniParsingException {
        check("holds-pulls-20", holdsAndPulls(20, false, 0));
    }

    /** The standard set by hand on each table, and a far longer history than needed, change nothing. */
    @Test
    void theStandardSetByHandAndALongerHistoryChangeNothing() throws Exception, IniParsingException {
        check("holds-pulls-20", holdsAndPulls(20, false, 0, engine -> {
            engine.setDelayModel(0, new VeDelayModel(0.080, 1.5, 0.05));
            engine.setDelayModel(1, new VeDelayModel(0.080, 1.5, 0.05));
            engine.historySecondsForUnitTest = 20;
        }));
    }

    /** The references tell a delay 1 ms longer on one table apart: one write, status or statistic is enough. */
    @Test
    void aDelayOneMillisecondLongerIsTold() throws Exception, IniParsingException {
        if (System.getProperty(RECORD) != null) {
            return;
        }
        for (int table = 0; table < 2; table++) {
            int t = table;
            List<String> trace = holdsAndPulls(20, false, 0, engine -> engine.setDelayModel(t,
                new VeDelayModel(0.081, 1.5, 0.05)));
            assertNotEquals(reference("holds-pulls-20"), trace, "table " + table);
        }
    }

    @Test
    void holdsAndPullsAt10FramesASecond() throws Exception, IniParsingException {
        check("holds-pulls-10", holdsAndPulls(10, false, 0));
    }

    @Test
    void holdsAndPullsAt25FramesASecond() throws Exception, IniParsingException {
        check("holds-pulls-25", holdsAndPulls(25, false, 0));
    }

    @Test
    void holdsAndPullsWithShortTermTrimAndWallFilm() throws Exception, IniParsingException {
        check("holds-pulls-stft-film-20", holdsAndPulls(20, true, 0.2));
    }

    /**
     * The rear's -18 % trim is cleared at full throttle, the VE 4 % lean. After the clear the rear's cell 3/3 hunts
     * around its true VE, measured as the trace records it: 16 writes in 40 s, 10 changes of direction, the VE after
     * each write from 0.96 % lean to 1.65 % rich. The cause: the cell's readings scatter about 1 % at the leave-alone
     * band these traces use ({@link VeOldLimits#BAND}, 0.5 %), so each decision on 10 to 25 samples of new readings
     * follows the noise (its 20-a-second readings count the time they cover, [tag:ve_high_load_real_time]); flagged
     * lean readings add to its additions. A removal there waits for the readings since the cell's last write to read
     * rich ([tag:ve_removal_waits_for_since_write]). Fuel added on flagged readings is not taken out here (no
     * excess). At the 2 % band of today's limits the same case writes the cell only about 5 times.
     */
    @Test
    void trimsPresentAndATrimClearAtFullThrottle() throws Exception, IniParsingException {
        List<String> trace = trimsCase(true, false, 1.04, -0.18, 0, VeLiveDyno.hold(3, 3));
        assertTrue(trace.stream().anyMatch(line -> line.startsWith("trim ")), "the case clears a trim");
        List<double[]> cell = new ArrayList<>();
        for (String line : trace) {
            String[] part = line.split(" ");
            if (part[0].equals("w") && part[2].equals("0") && part[3].equals("3") && part[4].equals("3")) {
                cell.add(new double[]{Double.parseDouble(part[5]), Double.parseDouble(part[6])});
            }
        }
        int flips = 0;
        for (int i = 1; i < cell.size(); i++) {
            if (cell.get(i)[1] > cell.get(i)[0] != cell.get(i - 1)[1] > cell.get(i - 1)[0]) {
                flips++;
            }
        }
        double truth = cell.get(0)[0] * 1.04;
        double leanest = 0;
        double richest = 0;
        for (double[] write : cell) {
            leanest = Math.min(leanest, write[1] / truth - 1);
            richest = Math.max(richest, write[1] / truth - 1);
        }
        assertEquals(16, cell.size(), "writes of the rear's 3/3");
        assertEquals(10, flips, "changes of direction");
        assertEquals(-0.0096, leanest, 1e-4, "the leanest VE written against the true VE");
        assertEquals(0.0165, richest, 1e-4, "the richest VE written against the true VE");
        check("trim-clear", trace);
    }

    @Test
    void trimsPresentLearningOnPulls() throws Exception, IniParsingException {
        check("trims-learning-pulls", trimsCase(false, true, 0.8, -0.20, -0.20,
            VeLiveDyno.pulls(800, 1500, 5000, 40, 90)));
    }

    @Test
    void idleWithTheIdleTestSettingOff() throws Exception, IniParsingException {
        check("idle-setting-off-25", idle(false, 25));
    }

    @Test
    void idleWithTheIdleTestSettingOn() throws Exception, IniParsingException {
        check("idle-setting-on-25", idle(true, 25));
    }

    @Test
    void idleWithTheIdleTestSettingOnAt10FramesASecond() throws Exception, IniParsingException {
        check("idle-setting-on-10", idle(true, 10));
    }

    private static void check(String name, List<String> actual) throws IOException {
        String folder = System.getProperty(RECORD);
        if (folder != null) {
            Path path = Paths.get(folder, name + ".txt");
            Files.createDirectories(path.getParent());
            try (Writer out = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                for (String line : actual) {
                    out.write(line);
                    out.write('\n');
                }
            }
            return;
        }
        List<String> expected = reference(name);
        for (int i = 0; i < Math.min(expected.size(), actual.size()); i++) {
            if (!expected.get(i).equals(actual.get(i))) {
                fail(name + ", line " + (i + 1) + ":\nwas    " + expected.get(i) + "\nis now " + actual.get(i));
            }
        }
        assertEquals(expected.size(), actual.size(), name + ": lines");
        assertTrue(actual.stream().anyMatch(line -> line.startsWith("w ")), name + " writes");
    }

    private static List<String> reference(String name) throws IOException {
        List<String> expected = new ArrayList<>();
        try (InputStream in = VeDelayParityTest.class.getResourceAsStream(RESOURCES + name + ".txt")) {
            assertNotNull(in, "no reference for " + name);
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                expected.add(line);
            }
        }
        return expected;
    }

    /** Runs the dyno one writer tick at a time and records what live tuning did. */
    static final class Recorder {
        final VeLiveDyno dyno;
        /** Records the flagged lean data and the writes' flagged marks too ([tag:ve_reversion_adds_fuel]). */
        final boolean lean;
        final List<String> lines = new ArrayList<>();
        @Nullable
        private VeLiveSession.Write sent;
        private String queued = "none";
        private long hash = 0xcbf29ce484222325L;
        private String status = "";
        private int trimWrites;
        private double nextSecond = Double.NaN;

        Recorder(VeLiveDyno dyno) {
            this(dyno, false);
        }

        Recorder(VeLiveDyno dyno, boolean lean) {
            this.dyno = dyno;
            this.lean = lean;
            dyno.onWrite = w -> lines.add("w " + w[0] + " " + (int) w[1] + " " + (int) w[2] + " " + (int) w[3] + " "
                + w[4] + " " + w[5]);
            dyno.engine.setListener(j -> {
                StringBuilder s = new StringBuilder();
                s.append(j.time).append(' ').append(j.seconds).append(' ').append(j.engineReason).append(' ')
                    .append(j.collecting);
                for (int c = 0; c < j.lambda.length; c++) {
                    s.append(' ').append(j.lambda[c]).append(' ').append(j.lambdaReason[c]).append(' ')
                        .append(j.reversion[c]);
                }
                mix(s);
            });
        }

        void line(String line) {
            lines.add(line);
        }

        void run(VeLiveDyno.Scenario scenario, double seconds) {
            double end = dyno.time + seconds;
            while (dyno.time < end) {
                dyno.run(scenario, Math.min(VeLiveDyno.TICK, end - dyno.time));
                tick();
            }
        }

        private void mix(CharSequence text) {
            for (int i = 0; i < text.length(); i++) {
                hash ^= text.charAt(i);
                hash *= 0x100000001b3L;
            }
            hash ^= '\n';
            hash *= 0x100000001b3L;
        }

        private void tick() {
            for (; trimWrites < dyno.trimWrites.size(); trimWrites++) {
                lines.add("trim " + dyno.time + " " + Arrays.toString(dyno.trimWrites.get(trimWrites)));
            }
            if (lean && dyno.session != null) {
                VeLiveSession.Write last = dyno.session.lastSentForUnitTest;
                if (last != null && last != sent) {
                    sent = last;
                    lines.add("sent " + dyno.time + (last.flaggedOnly() ? " flaggedOnly " : " ") + changes(last));
                }
                VeLiveSession.Write waiting = dyno.writer == null ? null : dyno.writer.waitingForUnitTest();
                String q = waiting == null ? "none" : changes(waiting);
                if (!q.equals(queued)) {
                    queued = q;
                    lines.add("q " + dyno.time + " " + q);
                }
            }
            String now = status();
            if (!now.equals(status)) {
                status = now;
                lines.add("s " + dyno.time + " " + now);
            }
            mix(now);
            mix(statistics(false));
            if (Double.isNaN(nextSecond)) {
                nextSecond = Math.floor(dyno.time) + 1;
            }
            if (dyno.time >= nextSecond) {
                lines.add("h " + nextSecond + " " + Long.toHexString(hash));
                nextSecond += 1;
            }
        }

        /** The writer's message, the live one with its write count, as the recorded references have it. */
        private String message() {
            int writes = dyno.session.writes;
            return dyno.writer.message().replaceFirst("^(Live tuning: \\d+ cells? changed)\\.",
                "$1 in " + writes + (writes == 1 ? " write." : " writes."));
        }

        private String status() {
            StringBuilder s = new StringBuilder();
            VeAutotuneEngine engine = dyno.engine;
            s.append(engine.liveReason).append(' ').append(engine.liveHeld).append(' ').append(engine.liveAfterStart)
                .append(' ').append(Arrays.toString(engine.liveWideband)).append(" |");
            if (dyno.writer != null) {
                s.append(' ').append(dyno.writer.state()).append(' ').append(message()).append(" |");
            }
            for (int c = 0; c < dyno.tunes.size(); c++) {
                if (dyno.session != null) {
                    VeLiveSession session = dyno.session;
                    // The retired check of a reading that ignores added fuel, and the retired wideband table stop,
                    // keep their columns as constants, so that the recorded references stay comparable.
                    s.append(' ').append((String) null).append(' ').append(session.removalStop(c)).append(' ')
                        .append(false);
                }
                // The same for the retired wideband failure and the retired check of a wideband reading near target
                // in a fuel cut.
                s.append(' ').append(dyno.guard.lean(c, dyno.time)).append(' ')
                    .append(false).append(' ').append(false)
                    .append(" |");
            }
            return s.toString();
        }

        private static String changes(VeLiveSession.Write write) {
            StringBuilder s = new StringBuilder();
            for (VeLiveSession.Change c : write.changes) {
                s.append('[').append(c.table).append(' ').append(c.row).append(' ').append(c.col).append(' ')
                    .append(c.oldVe).append(' ').append(c.newVe).append(' ').append(c.factor)
                    .append(c.flagged ? " F" : "").append(c.lean ? " L " + c.cleanVe : "").append(']');
            }
            return s.toString();
        }

        /** Every table's learned statistics and what the session offers per cell; the counts when {@code all}. */
        private String statistics(boolean all) {
            StringBuilder s = new StringBuilder();
            VeAutotuneEngine engine = dyno.engine;
            s.append("engine ").append(engine.collectedSeconds).append(' ').append(engine.passedSeconds).append(' ')
                .append(engine.judgedTime).append(' ').append(engine.pending()).append(' ')
                .append(recorded(engine.rejectSeconds));
            s.append(all ? "\n" : " ").append("trim reads ").append(dyno.trimReads);
            if (dyno.session != null) {
                s.append(" writes ").append(dyno.session.writes);
            }
            for (int c = 0; c < dyno.tunes.size(); c++) {
                VeAutotune tune = dyno.tunes.get(c);
                s.append(all ? "\n" : " ").append("table ").append(c).append(' ')
                    .append(recorded(tune.rejectSeconds));
                if (engine.reversion != null) {
                    s.append(" reversion ").append(Arrays.toString(engine.reversion[c].evidence));
                }
                if (lean) {
                    s.append(all ? "\n" : " ").append("learned ").append(c).append(' ')
                        .append(tune.reversionLearnedSeconds);
                }
                for (int row = 0; row < tune.ve.y.length; row++) {
                    for (int col = 0; col < tune.ve.x.length; col++) {
                        VeCellStatistics.Summary leanData = lean ? tune.leanStats.summary(row, col) : null;
                        if (tune.hits(row, col) == 0 && (leanData == null || leanData.hits == 0) && !all) {
                            continue;
                        }
                        VeCellProposal p = dyno.session != null ? dyno.session.proposal(c, row, col)
                            : tune.proposal(row, col);
                        s.append(all ? "\n" : " ").append("cell ").append(c).append(' ').append(row).append(' ')
                            .append(col).append(' ').append(tune.hits(row, col)).append(' ')
                            .append(tune.seconds(row, col)).append(' ').append(tune.lastData(row, col)).append(' ')
                            .append(p.status).append(' ').append(p.factor).append(' ').append(p.spread).append(' ')
                            .append(p.weight).append(' ').append(p.seconds).append(' ').append(p.reversionShare)
                            .append(' ').append(p.wantedPercent).append(' ').append(p.offeredPercent).append(' ')
                            .append(p.oldVe).append(' ').append(p.trim).append(' ').append(p.newVe);
                        if (leanData != null) {
                            s.append(" lean ").append(leanData.hits).append(' ').append(leanData.seconds).append(' ')
                                .append(leanData.factor).append(' ').append(leanData.weight).append(' ')
                                .append(tune.leanLastData(row, col)).append(' ').append(tune.flaggedFuel(row, col));
                        }
                    }
                }
            }
            return s.toString();
        }

        /**
         * The seconds per reason as the references print them. The references' lines cover the reasons they were
         * recorded with; a reason outside them ({@link VeRejectReason#WARM_UP}, {@link VeRejectReason#LUGGING}) is left
         * out and must stay zero in every reference run.
         */
        private static String recorded(double[] rejectSeconds) {
            int lugging = VeRejectReason.LUGGING.ordinal();
            assertEquals(rejectSeconds.length - 1, lugging, "LUGGING is the last reason");
            if (!(rejectSeconds[lugging] == 0)) {
                fail("a reference run now rejects readings for lugging (" + rejectSeconds[lugging]
                    + " s), so the references no longer describe it");
            }
            int left = VeRejectReason.WARM_UP.ordinal();
            if (!(rejectSeconds[left] == 0)) {
                fail("a reference run now rejects readings for warm-up enrichment (" + rejectSeconds[left]
                    + " s), so the references no longer describe it");
            }
            // LUGGING is the last reason: the references end before it.
            double[] shown = new double[rejectSeconds.length - 2];
            System.arraycopy(rejectSeconds, 0, shown, 0, left);
            System.arraycopy(rejectSeconds, left + 1, shown, left, shown.length - left);
            return Arrays.toString(shown);
        }

        List<String> finish() {
            lines.add("end " + dyno.time + " " + Long.toHexString(hash));
            lines.addAll(Arrays.asList(statistics(true).split("\n")));
            return lines;
        }
    }
}
