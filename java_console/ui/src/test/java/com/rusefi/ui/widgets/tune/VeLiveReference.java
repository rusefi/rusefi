package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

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
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The reference traces of live tuning in {@code live-reference/}: what a trace says about a session and its tables, and
 * how it is compared. Everything in them is simulated.
 * <p>
 * A test compares its trace with the reference line by line; a reference that is missing fails. Only a run with the
 * system property {@link #RECORD} naming a folder outside any git checkout writes the traces there instead, and its
 * tests then fail, as nothing was compared: a property left set can never pass for a comparison. Gradle hands its own
 * -D properties to no test, so the property goes through the environment, with an absolute folder (here from the repository root, Git Bash):
 * <pre>
 * JAVA_TOOL_OPTIONS="-Djava.awt.headless=true -Dve.live.reference.record=C:/some/folder" \
 *     ./gradlew :ui:cleanTest :ui:test --tests '*ReferenceTraceTest'
 * </pre>
 * Record only for a change that is meant to change live tuning, and read the difference before keeping it.
 * <p>
 * A number is written readable and then exactly, as the hexadecimal of {@link Double#doubleToLongBits}.
 */
final class VeLiveReference {
    /** System property: the folder to record the traces into instead of comparing. */
    static final String RECORD = "ve.live.reference.record";
    private static final String RESOURCES = "/com/rusefi/ui/widgets/tune/live-reference/";
    private static final String[] TABLES = {"Rear", "Front"};
    /**
     * The limits a trace names, listed here and not taken from {@link VeLimits.Setting#values}: a setting added later
     * is no change of live tuning by itself, and what it does shows in the traces.
     */
    private static final VeLimits.Setting[] LIMITS = {VeLimits.Setting.STEP, VeLimits.Setting.STEP_LEANER_HIGH_LOAD,
        VeLimits.Setting.SESSION, VeLimits.Setting.SESSION_LEANER_HIGH_LOAD, VeLimits.Setting.STEP_RICHER_HIGH_LOAD,
        VeLimits.Setting.SESSION_RICHER_HIGH_LOAD};

    private VeLiveReference() {
    }

    static boolean recording() {
        return System.getProperty(RECORD) != null;
    }

    /** Compares the trace with its reference, or with {@link #RECORD} writes it. */
    static void check(String scenario, List<String> actual) throws IOException {
        String folder = System.getProperty(RECORD);
        if (folder != null) {
            Path path = Paths.get(folder, scenario + ".txt").toAbsolutePath().normalize();
            for (Path above = path.getParent(); above != null; above = above.getParent()) {
                if (Files.exists(above.resolve(".git"))) {
                    fail("record outside the git checkout " + above + ", then read the difference before copying");
                }
            }
            Files.createDirectories(path.getParent());
            try (Writer out = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                for (String line : actual) {
                    out.write(line);
                    out.write('\n');
                }
            }
            return;
        }
        String difference = difference(scenario, reference(scenario), actual);
        if (difference != null) {
            fail(difference);
        }
    }

    /** A recording run compared nothing: its tests end here as failed. */
    static void failWhenRecording() {
        if (recording()) {
            fail("recorded into " + System.getProperty(RECORD) + ", nothing was compared");
        }
    }

    /** The first line that differs, with the scenario and the line's number from 1; null when all are the same. */
    @Nullable
    static String difference(String scenario, List<String> expected, List<String> actual) {
        for (int i = 0; i < Math.max(expected.size(), actual.size()); i++) {
            String was = i < expected.size() ? expected.get(i) : "(the reference ends)";
            String now = i < actual.size() ? actual.get(i) : "(the trace ends)";
            if (i >= expected.size() || i >= actual.size() || !was.equals(now)) {
                return "scenario " + scenario + ", line " + (i + 1) + ":\nreference " + was + "\nis now    " + now;
            }
        }
        return null;
    }

    /** The reference read line by line, so line ends of the checkout do not matter; a missing one fails. */
    static List<String> reference(String scenario) throws IOException {
        List<String> lines = new ArrayList<>();
        try (InputStream in = VeLiveReference.class.getResourceAsStream(RESOURCES + scenario + ".txt")) {
            assertNotNull(in, "no reference trace for scenario " + scenario);
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                lines.add(line);
            }
        }
        return lines;
    }

    /** Readable and exact: "52.3000/404a266666666666"; "0", "nan", "inf" and "-inf" for themselves. */
    static String number(double value) {
        if (Double.isNaN(value)) {
            return "nan";
        }
        if (Double.isInfinite(value)) {
            return value > 0 ? "inf" : "-inf";
        }
        long bits = Double.doubleToLongBits(value);
        return bits == 0 ? "0" : String.format(Locale.ROOT, "%.4f/%x", value, bits);
    }

    static String cell(int table, int row, int col) {
        return TABLES[table] + " c" + col + " r" + row;
    }

    /** One cell of an edit handed to Tuning. */
    static String edit(int number, double time, int table, int row, int col, double before, double after) {
        return "edit " + number + " t " + number(time) + " " + cell(table, row, col) + " " + number(before) + " -> "
            + number(after);
    }

    /** What the session decided for its newest write. */
    static String sent(double time, VeLiveSession.Write write) {
        return "sent t " + number(time) + (write.flaggedOnly() ? " flagged only " : " ") + cells(write);
    }

    private static String cells(VeLiveSession.Write write) {
        StringBuilder s = new StringBuilder();
        for (VeLiveSession.Change c : write.changes) {
            s.append(s.length() == 0 ? "[" : " [").append(cell(c.table, c.row, c.col)).append(' ').append(number(c.newVe)).append(" factor ")
                .append(number(c.factor)).append(c.flagged ? " flagged" : "")
                .append(c.lean ? " lean, clean " + number(c.cleanVe) : "")
                .append(Double.isNaN(c.deferredSince) ? "" : " deferred since " + number(c.deferredSince)).append(']');
        }
        return s.toString();
    }

    /** The limits a session runs with, every value of them. */
    static String limits(VeLimits limits) {
        StringBuilder s = new StringBuilder("limits");
        for (VeLimits.Setting setting : LIMITS) {
            s.append(' ').append(setting.key).append(' ').append(number(limits.percent(setting)));
        }
        return s.append(" high load kPa ").append(number(limits.highLoadKpa)).append(" leave alone within ")
            .append(number(limits.doneWithinPercent)).append(" lugging ").append(limits.lugOn).append(' ')
            .append(number(limits.lugRpm)).append(' ').append(number(limits.lugKpa)).toString();
    }

    /**
     * At the end: the session, then every cell of both tables with all that is readable of what it learned, what live
     * tuning offers for it and what the session keeps about it.
     */
    static List<String> endState(List<VeAutotune> tunes, @Nullable VeLiveWriter writer) {
        List<String> lines = new ArrayList<>();
        VeLiveSession session = writer == null ? null : writer.session;
        if (session != null) {
            lines.add("end writer " + writer.state() + " in flight " + writer.inFlight() + " active " + writer.active()
                + " \"" + writer.message() + "\"");
            lines.add("end paces sent at " + number(writer.sentAtForUnitTest()) + " added at "
                + number(writer.addedAtForUnitTest(0)) + " " + number(writer.addedAtForUnitTest(1)) + " ticked at "
                + number(writer.tickedAtForUnitTest()) + " tables apart " + writer.tablesApartForUnitTest()
                + " waiting " + (writer.waitingForUnitTest() == null ? "none"
                : cells(writer.waitingForUnitTest())));
            lines.add("end session writes " + session.writes + " written cells " + session.writtenCells
                + " changed cells " + session.changedCells() + " = " + session.changedCells(0) + " + "
                + session.changedCells(1) + " any hand edited " + session.anyHandEdited());
            if (session.trimsCounted()) {
                for (int t = 0; t < tunes.size(); t++) {
                    lines.add("end trims " + TABLES[t] + " fresh " + session.trimsFresh(t) + " wanted since "
                        + number(session.trimWantedSinceForUnitTest(t)) + " unread s " + number(session.trimsUnreadSeconds(t))
                        + " mismatch " + session.trimsMismatch(t) + " other load " + session.trimsOnOtherLoad(t));
                }
            }
            for (String line : session.summary()) {
                lines.add("end summary " + line);
            }
        }
        for (int t = 0; t < tunes.size(); t++) {
            VeAutotune tune = tunes.get(t);
            StringBuilder reasons = new StringBuilder("end table " + TABLES[t] + " updates " + tune.updates
                + " flagged learned s " + number(tune.reversionLearnedSeconds) + " removal stop "
                + (session == null ? null : session.removalStop(t)) + " rejected s");
            for (VeRejectReason reason : VeRejectReason.values()) {
                double seconds = tune.rejectSeconds[reason.ordinal()];
                if (seconds != 0) {
                    reasons.append(' ').append(reason.name()).append(' ').append(number(seconds));
                }
            }
            lines.add(reasons.toString());
            for (int row = 0; row < tune.ve.y.length; row++) {
                for (int col = 0; col < tune.ve.x.length; col++) {
                    lines.add(endCell(tune, session, t, row, col));
                }
            }
        }
        return lines;
    }

    private static String endCell(VeAutotune tune, @Nullable VeLiveSession session, int t, int row, int col) {
        VeCellStatistics.Summary data = tune.stats.summary(row, col);
        VeCellStatistics.Summary fresh = tune.stats.freshSummary(row, col);
        VeCellStatistics.Summary lean = tune.leanStats.summary(row, col);
        VeCellProposal shown = session == null ? tune.shownProposal(row, col) : session.shownProposal(t, row, col);
        StringBuilder s = new StringBuilder("end cell " + cell(t, row, col) + " ve " + number(tune.ve.values[row][col])
            + " " + shown.status);
        s.append(tune.isLocked(row, col) ? " locked" : "").append(tune.everChanged(row, col) ? " changed" : "")
            .append(tune.measuredAgain(row, col) ? " measured again" : "")
            .append(tune.dataCleared(row, col) ? " data cleared" : "")
            .append(tune.lugOnly(row, col) ? " only lugging" : "").append(shown.doneHeld ? " done held" : "")
            .append(shown.checking ? " checking" : "").append(trimHold(shown));
        if (session != null) {
            s.append(session.highLoad(t, row) ? " high load" : "")
                .append(session.handEdited(t, row, col) ? " hand edited" : "")
                .append(session.atSessionLimit(t, row, col) ? " at limit" : "")
                .append(session.waitsForReadingsSinceWrite(t, row, col, session.proposal(t, row, col))
                    ? " waits for readings" : "");
            append(s, "change", session.fuelChange(t, row, col));
        }
        if (tune.flaggedFuel(row, col) != 1) {
            // The ratio of fuel added on flagged readings; 1 says none.
            s.append(" flagged fuel ").append(number(tune.flaggedFuel(row, col)));
        }
        if (data.weightAll > 0 || lean.weightAll > 0 || tune.everChanged(row, col)) {
            append(s, "new", shown.newVe);
            append(s, "wanted", shown.wantedPercent);
            append(s, "need", shown.needPercent);
            append(s, "since change", tune.secondsSinceChange(row, col));
            append(s, "last", tune.lastData(row, col));
            append(s, "fuel ratio", tune.fuelRatio(row, col));
            append(s, "excess", tune.flaggedExcess(row, col));
            if (session != null) {
                append(s, "due share", session.dueShare(t, row, col));
            }
            String learned = summary(data);
            String clean = summary(fresh);
            String flagged = summary(lean);
            s.append(" | data").append(learned).append(" | fresh").append(clean.equals(learned) ? " same" : clean);
            if (lean.weightAll > 0) {
                s.append(" | lean").append(flagged.equals(learned) ? " same" : flagged);
                append(s, "last", tune.leanLastData(row, col));
            }
        }
        return s.toString();
    }

    /** How the ECU's trim holds a leaner change back; empty when it does not. */
    private static String trimHold(VeCellProposal cell) {
        return cell.trimHold == VeCellProposal.TrimHold.NONE ? "" : " trim hold " + cell.trimHold + " "
            + number(cell.holdingTrim);
    }

    private static String summary(VeCellStatistics.Summary data) {
        StringBuilder s = new StringBuilder(" hits ").append(data.hits);
        append(s, "weight", data.weight);
        append(s, "own", data.ownWeight);
        append(s, "all", data.weightAll);
        append(s, "factor", data.factor);
        append(s, "spread", data.spread);
        append(s, "s", data.seconds);
        append(s, "real s", data.time);
        return s.toString();
    }

    /** The value unless it is 0 or none, which says nothing. */
    private static void append(StringBuilder s, String name, double value) {
        if (value != 0 && !Double.isNaN(value)) {
            s.append(' ').append(name).append(' ').append(number(value));
        }
    }

    /**
     * Follows a session tick by tick: what is said in full when it changes, and a hash over every tick's statuses,
     * weights and offered VE of every cell, so that a change in between shows also where the end is the same.
     */
    static final class Follower {
        /** The hash goes into the trace this often. */
        private static final double HASH_SECONDS = 5;
        final List<String> lines;
        /** The tables as they are now: the tab reads them again when a setting changes ({@link #tables}). */
        private List<VeAutotune> tunes;
        @Nullable
        private VeLiveWriter followed;
        @Nullable
        private VeLiveSession.Write sent;
        private int writes;
        private String state = "";
        private String waiting = "none";
        private final VeCellProposal.Status[][][] statuses;
        private final String[][][] trimHolds;
        private final String[] stops;
        private long hash = 0xcbf29ce484222325L;
        private double nextHash = HASH_SECONDS;

        Follower(List<VeAutotune> tunes, List<String> lines) {
            this.tunes = tunes;
            this.lines = lines;
            VeAutotune first = tunes.get(0);
            statuses = new VeCellProposal.Status[tunes.size()][first.ve.y.length][first.ve.x.length];
            trimHolds = new String[tunes.size()][first.ve.y.length][first.ve.x.length];
            stops = new String[tunes.size()];
        }

        /** These tables, the same cells, from now on; says so when they were read again. */
        void tables(double time, List<VeAutotune> now) {
            if (now.get(0) != tunes.get(0)) {
                lines.add("tables read again t " + number(time));
            }
            tunes = now;
        }

        void tick(double time, @Nullable VeLiveWriter writer) {
            VeLiveSession session = writer == null ? null : writer.session;
            if (writer != followed) {
                followed = writer;
                sent = null;
                writes = 0;
                state = "";
                waiting = "none";
            }
            if (writer != null) {
                if (session.lastSentForUnitTest != null && session.lastSentForUnitTest != sent) {
                    sent = session.lastSentForUnitTest;
                    lines.add(sent(time, sent));
                }
                VeLiveSession.Write queued = writer.waitingForUnitTest();
                String queue = queued == null ? "none" : cells(queued);
                if (!queue.equals(waiting)) {
                    waiting = queue;
                    lines.add("waiting t " + number(time) + " " + queue);
                }
                if (session.writes != writes) {
                    writes = session.writes;
                    lines.add("taken t " + number(time) + " write " + writes + ", written cells " + session.writtenCells);
                }
                String now = writer.state() + " \"" + writer.message() + "\"";
                if (!now.equals(state)) {
                    state = now;
                    lines.add("state t " + number(time) + " " + now);
                }
            }
            for (int t = 0; t < tunes.size(); t++) {
                String stop = session == null ? null : session.removalStop(t);
                if (!Objects.equals(stop, stops[t])) {
                    stops[t] = stop;
                    lines.add("removal stop t " + number(time) + " " + TABLES[t] + " " + stop);
                }
                for (int row = 0; row < statuses[t].length; row++) {
                    for (int col = 0; col < statuses[t][row].length; col++) {
                        VeCellProposal p = session == null ? tunes.get(t).proposal(row, col)
                            : session.proposal(t, row, col);
                        mix(p.status.ordinal());
                        mix(Double.doubleToLongBits(p.weight));
                        mix(Double.doubleToLongBits(p.newVe));
                        if (p.status != statuses[t][row][col]) {
                            if (statuses[t][row][col] != null) {
                                lines.add("status t " + number(time) + " " + cell(t, row, col) + " "
                                    + statuses[t][row][col] + " -> " + p.status);
                            }
                            statuses[t][row][col] = p.status;
                        }
                        String hold = trimHold(p);
                        if (!hold.equals(trimHolds[t][row][col] == null ? "" : trimHolds[t][row][col])) {
                            trimHolds[t][row][col] = hold;
                            lines.add("trim t " + number(time) + " " + cell(t, row, col)
                                + (hold.isEmpty() ? " trim hold ends" : hold));
                        }
                    }
                }
            }
            if (time >= nextHash) {
                lines.add("hash t " + number(time) + " " + Long.toHexString(hash));
                nextHash += HASH_SECONDS;
            }
        }

        private void mix(long value) {
            hash = (hash ^ value) * 0x100000001b3L;
            hash ^= hash >>> 29;
        }
    }
}
