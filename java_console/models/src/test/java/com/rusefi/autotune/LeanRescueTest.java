package com.rusefi.autotune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** [tag:ve_lean_rescue] The rich-only trim clear's trigger and block plan. */
class LeanRescueTest {
    /** The console's polling: 10 frames a second. */
    private static final double STEP = 0.1;
    private static final double NEVER = Double.NEGATIVE_INFINITY;

    private static LeanRescue.Sample sample(double time) {
        return new LeanRescue.Sample(time, true, true, false, 0.08, -0.15, 1.04, 5000, 90);
    }

    /** 3 s of frames that trigger, with a change applied to the frames from {@code from} to {@code to}. */
    private static List<LeanRescue.Sample> frames(double from, double to, UnaryOperator<LeanRescue.Sample> change) {
        List<LeanRescue.Sample> frames = new ArrayList<>();
        for (int i = 0; i <= 30; i++) {
            double time = 10 + i * STEP;
            LeanRescue.Sample s = sample(time);
            frames.add(time >= from - 1e-9 && time <= to + 1e-9 ? change.apply(s) : s);
        }
        return frames;
    }

    private static List<LeanRescue.Sample> frames() {
        return frames(0, 0, s -> s);
    }

    private static LeanRescue.Sample with(LeanRescue.Sample s, Boolean running, Boolean correcting, Boolean cut,
                                            Double stft, Double applied, Double ratio) {
        return new LeanRescue.Sample(s.time, running != null ? running : s.running,
            correcting != null ? correcting : s.correcting, cut != null ? cut : s.cut, stft != null ? stft : s.stft,
            applied != null ? applied : s.appliedTrim, ratio != null ? ratio : s.ratio, s.x, s.y);
    }

    /** The newest frame is at 13 s. */
    private static final double NOW = 13;

    @Test
    void allConditionsTogetherTrigger() {
        assertTrue(LeanRescue.triggers(frames(), NEVER));
        assertTrue(LeanRescue.triggers(frames(), NOW - 3));
    }

    @Test
    void eachConditionAloneStopsIt() {
        double last = NOW - 0.5;
        assertFalse(LeanRescue.triggers(frames(last, NOW, s -> with(s, false, null, null, null, null, null)), NEVER),
            "engine not running");
        assertFalse(LeanRescue.triggers(frames(last, NOW, s -> with(s, null, false, null, null, null, null)), NEVER),
            "closed loop not correcting");
        assertFalse(LeanRescue.triggers(frames(NOW, NOW, s -> with(s, null, null, null, 0.049, null, null)), NEVER),
            "short-term trim below +5 % on one frame");
        assertFalse(LeanRescue.triggers(frames(NOW, NOW, s -> with(s, null, null, null, null, -0.019, null)), NEVER),
            "applied trim -1.9 % on one frame");
        assertFalse(LeanRescue.triggers(frames(10, NOW, s -> with(s, null, null, null, null, null, 0.97)), NEVER),
            "reads rich");
        assertFalse(LeanRescue.triggers(frames(10, NOW, s -> with(s, null, null, null, null, null, 1.31)), NEVER),
            "reads like free air");
        assertFalse(LeanRescue.triggers(frames(NOW - 1.9, NOW - 1.9, s -> with(s, null, null, true, null, null,
            null)), NEVER), "a cut 1.9 s ago");
        assertFalse(LeanRescue.triggers(frames(), NOW - 2.9), "the last clear 2.9 s ago");
        assertFalse(LeanRescue.triggers(frames(NOW - 0.4, NOW - 0.4, s -> with(s, null, null, null, null, null,
            Double.NaN)), NEVER), "the wideband cannot be used on one frame");
        // A gap of 0.3 s in the frames.
        List<LeanRescue.Sample> gap = frames();
        gap.removeIf(s -> s.time > NOW - 0.65 && s.time < NOW - 0.35);
        assertFalse(LeanRescue.triggers(gap, NEVER), "a frame gap");
        // Too little history: 1.5 s of frames.
        List<LeanRescue.Sample> short_ = frames();
        short_.removeIf(s -> s.time < NOW - 1.5);
        assertFalse(LeanRescue.triggers(short_, NEVER), "less than 2 s of frames");
        assertFalse(LeanRescue.triggers(new ArrayList<>(), NEVER), "no frames");
    }

    @Test
    void edgesThatStillTrigger() {
        // A cut 2.1 s ago, a short-term trim of exactly +5 %, an applied trim of exactly -2 %, the last clear 3 s ago.
        assertTrue(LeanRescue.triggers(frames(NOW - 2.5, NOW - 2.1, s -> with(s, null, null, true, null, null,
            null)), NEVER));
        assertTrue(LeanRescue.triggers(frames(10, NOW, s -> with(s, null, null, null, 0.05, -0.02, null)),
            NOW - 3));
        // Before the last second: the short-term trim and the applied trim may be anything.
        assertTrue(LeanRescue.triggers(frames(10, NOW - 1.1, s -> with(s, null, null, null, 0.0, 0.0, null)),
            NEVER));
        // The mean over 2 s decides, not one frame: one rich frame among lean ones.
        assertTrue(LeanRescue.triggers(frames(NOW - 1.5, NOW - 1.5, s -> with(s, null, null, null, null, null,
            0.9)), NEVER));
        assertTrue(LeanRescue.triggers(frames(10, NOW, s -> with(s, null, null, null, null, null, 0.98)), NEVER));
        assertTrue(LeanRescue.triggers(frames(10, NOW, s -> with(s, null, null, null, null, null, 1.30)), NEVER));
        // A gap of 0.25 s, the slowest logging the console sees.
        List<LeanRescue.Sample> slow = new ArrayList<>();
        for (double t = 10; t <= NOW + 1e-9; t += 0.25) {
            slow.add(sample(t));
        }
        assertTrue(LeanRescue.triggers(slow, NEVER));
    }

    @Test
    void aBusyRearStillTriggers() {
        // The rear sensor swings the short-term trim between +5 and +15 % from frame to frame.
        List<LeanRescue.Sample> frames = frames(10, NOW, s -> with(s, null, null, null,
            0.05 + 0.10 * Math.abs(Math.sin(s.time * 7)), null, 1.0 + 0.05 * Math.sin(s.time * 11)));
        assertTrue(LeanRescue.triggers(frames, NEVER));
    }

    // The block plan.

    private static double[][] table(int rows, int cols, double trim) {
        double[][] trims = new double[rows][cols];
        for (double[] row : trims) {
            Arrays.fill(row, trim);
        }
        return trims;
    }

    @Test
    void theBlockIsFourByFourClippedAtEveryEdgeAndCorner() {
        // The test tables (4 x 5), the hd81 VE and trim tables (16 x 16) and a wide one (16 x 24).
        int[][] sizes = {{4, 5}, {16, 16}, {16, 24}};
        for (int[] size : sizes) {
            int rows = size[0];
            int cols = size[1];
            for (int row = 0; row < rows - 1; row++) {
                for (int col = 0; col < cols - 1; col++) {
                    List<LeanRescue.Cell> cells = LeanRescue.plan(table(rows, cols, -0.1), row, col);
                    for (LeanRescue.Cell cell : cells) {
                        assertTrue(cell.row >= row - 1 && cell.row <= row + 2 && cell.row >= 0 && cell.row < rows);
                        assertTrue(cell.col >= col - 1 && cell.col <= col + 2 && cell.col >= 0 && cell.col < cols);
                    }
                }
            }
            // The corners.
            assertEquals(9, LeanRescue.plan(table(rows, cols, -0.1), 0, 0).size());
            assertEquals(9, LeanRescue.plan(table(rows, cols, -0.1), rows - 2, cols - 2).size());
            assertEquals(9, LeanRescue.plan(table(rows, cols, -0.1), 0, cols - 2).size());
            assertEquals(9, LeanRescue.plan(table(rows, cols, -0.1), rows - 2, 0).size());
        }
        // Inside: 16 cells; at an edge 12; at a corner 9.
        assertEquals(16, LeanRescue.plan(table(16, 16, -0.1), 7, 7).size());
        assertEquals(16, LeanRescue.plan(table(16, 24, -0.1), 1, 1).size());
        assertEquals(12, LeanRescue.plan(table(16, 16, -0.1), 0, 7).size());
        assertEquals(12, LeanRescue.plan(table(16, 16, -0.1), 7, 14).size());
        assertEquals(12, LeanRescue.plan(table(16, 24, -0.1), 14, 10).size());
        assertEquals(12, LeanRescue.plan(table(16, 24, -0.1), 5, 0).size());
        assertEquals(16, LeanRescue.plan(table(4, 5, -0.1), 1, 1).size());
        assertEquals(16, LeanRescue.plan(table(4, 5, -0.1), 1, 2).size());
        assertEquals(12, LeanRescue.plan(table(4, 5, -0.1), 1, 3).size());
        assertEquals(12, LeanRescue.plan(table(4, 5, -0.1), 2, 1).size());
        assertEquals(9, LeanRescue.plan(table(4, 5, -0.1), 2, 3).size());
    }

    /** The square at the point goes first (it sets the trim the ECU applies there), each part most negative first. */
    @Test
    void theSquareAtThePointIsPlannedFirst() {
        // Even trims: the square's four cells, then the rest row by row.
        List<LeanRescue.Cell> even = LeanRescue.plan(table(16, 16, -0.18), 7, 7);
        int[][] square = {{7, 7}, {7, 8}, {8, 7}, {8, 8}};
        for (int i = 0; i < 4; i++) {
            assertEquals(square[i][0], even.get(i).row, "cell " + i);
            assertEquals(square[i][1], even.get(i).col, "cell " + i);
        }
        assertEquals(6, even.get(4).row);
        assertEquals(6, even.get(4).col);
        // A more negative cell outside the square still waits for the square's cells.
        double[][] trims = table(4, 5, -0.02);
        trims[0][0] = -0.30;
        trims[2][2] = -0.10;
        List<LeanRescue.Cell> cells = LeanRescue.plan(trims, 1, 1);
        assertEquals(2, cells.get(0).row);
        assertEquals(2, cells.get(0).col);
        assertEquals(-0.10, cells.get(0).old, 1e-12);
        assertEquals(-0.02, cells.get(3).old, 1e-12, "the last square cell");
        assertEquals(-0.30, cells.get(4).old, 1e-12, "then the rest, the most negative first");
    }

    @Test
    void onlyCellsBelowMinusHalfAPercent() {
        double[][] trims = table(4, 5, 0);
        trims[0][0] = -0.20;
        trims[0][1] = -0.0051;
        trims[1][0] = -0.005;
        trims[1][1] = 0.08;
        trims[2][2] = -0.004;
        trims[3][4] = -0.3;
        List<LeanRescue.Cell> cells = LeanRescue.plan(trims, 1, 1);
        assertEquals(2, cells.size());
        assertEquals(-0.20, cells.get(0).old, 1e-12);
        assertEquals(0, cells.get(0).row);
        assertEquals(0, cells.get(0).col);
        assertEquals(-0.0051, cells.get(1).old, 1e-12);
        // Outside the block: not planned.
        for (LeanRescue.Cell cell : cells) {
            assertFalse(cell.row == 3 && cell.col == 4);
        }
    }

    @Test
    void anEmptyBlockPlansNothing() {
        assertTrue(LeanRescue.plan(table(4, 5, 0.05), 1, 1).isEmpty());
        assertTrue(LeanRescue.plan(table(4, 5, -0.004), 2, 3).isEmpty());
        assertTrue(LeanRescue.plan(new double[0][0], 0, 0).isEmpty());
    }

    @Test
    void theBytesWrittenSetTheCellToExactlyZero() throws IniParsingException {
        LtftTrims ltft = LtftTrims.of(AutotuneTestModel.ini());
        assertNotNull(ltft);
        for (int bank = 1; bank <= 2; bank++) {
            LtftTrims.ZeroCell cell = ltft.zeroCell(bank, 2, 3, java.nio.ByteOrder.LITTLE_ENDIAN);
            assertNotNull(cell);
            assertEquals((bank - 1) * 80 + (2 * 5 + 3) * 4, cell.offset);
            assertTrue(Arrays.equals(new byte[4], cell.bytes), "F32 0 is four zero bytes");
            byte[] page = AutotuneTestModel.ltftPage(AutotuneTestModel.trims(-0.2), AutotuneTestModel.trims(-0.2));
            System.arraycopy(cell.bytes, 0, page, cell.offset, cell.bytes.length);
            double[][][] read = ltft.parse(page, java.nio.ByteOrder.LITTLE_ENDIAN);
            assertEquals(0.0, read[bank - 1][2][3], 0.0);
            assertEquals(-0.2, read[bank - 1][2][2], 1e-6);
            assertEquals(-0.2, read[2 - bank][2][3], 1e-6);
        }
        assertNull(ltft.zeroCell(3, 0, 0, java.nio.ByteOrder.LITTLE_ENDIAN));
        assertNull(ltft.zeroCell(1, 4, 0, java.nio.ByteOrder.LITTLE_ENDIAN));
        assertNull(ltft.zeroCell(1, 0, 5, java.nio.ByteOrder.LITTLE_ENDIAN));
    }

    /**
     * [tag:ve_trim_load] The clear needs the load proven on the connection: a risk the user accepted for live tuning
     * counts as loaded for the rest, not for the clear.
     */
    @Test
    void onlyAProvenLoadAllowsAClear() {
        java.util.Map<String, Double> boot = new java.util.HashMap<>();
        boot.put(LtftTrims.LOAD_PENDING, 0.0);
        boot.put(LtftTrims.LOAD_ERROR, 1.0);
        boot.put(LtftTrims.SD_PRESENT, 1.0);
        boot.put(LtftTrims.HITS, 3.0);
        double[][][] learned = {table(4, 5, -0.1), table(4, 5, 0)};
        Object connection = new Object();
        LtftTrims.Proof proof = new LtftTrims.Proof();
        assertEquals(LtftTrims.Load.UNPROVEN, proof.load(boot, learned, connection));
        assertFalse(proof.proven(boot, learned, connection));
        proof.accept(connection);
        assertEquals(LtftTrims.Load.LOADED, proof.load(boot, learned, connection), "accepted for live tuning");
        assertFalse(proof.proven(boot, learned, connection), "but not proven");
        // Trims although nothing was learned since start: they were loaded, for the whole connection.
        boot.put(LtftTrims.HITS, 0.0);
        assertTrue(proof.proven(boot, learned, connection));
        boot.put(LtftTrims.HITS, 3.0);
        assertTrue(proof.proven(boot, learned, connection));
        assertFalse(proof.proven(boot, learned, new Object()), "another connection");
        java.util.Map<String, Double> loading = new java.util.HashMap<>(boot);
        loading.put(LtftTrims.LOAD_PENDING, 1.0);
        assertFalse(proof.proven(loading, learned, connection), "loading now");
        assertFalse(proof.proven(boot, learned, null));
    }

    /** The load channels of a power-up whose wait for the stored trims timed out, with this RPM. */
    private static AutotuneFrame gaveUp(double time, double rpm) {
        Map<String, Double> values = new HashMap<>();
        values.put(LtftTrims.LOAD_PENDING, 0.0);
        values.put(LtftTrims.LOAD_ERROR, 1.0);
        values.put(LtftTrims.SD_PRESENT, 1.0);
        values.put(LtftTrims.HITS, 0.0);
        values.put(SampleGates.RPM, rpm);
        return new AutotuneFrame(time, values, false, false);
    }

    private static AutotuneFrame with(AutotuneFrame frame, String channel, double value) {
        frame.values.put(channel, value);
        return frame;
    }

    /** Frames ten times a second from {@code from} to {@code to}, both in tenths of a second. */
    private static boolean feed(LtftTrims.Proof proof, Object connection, int from, int to, double rpm) {
        boolean ran = false;
        for (int i = from; i <= to; i++) {
            ran |= proof.frame(gaveUp(i / 10.0, rpm), connection);
        }
        return ran;
    }

    private static final double[][][] ZEROS = {new double[2][2], new double[2][2]};

    /** [tag:ve_trim_load] 2 s at 600 RPM, or one hit counted: the engine has run, so the trims shown are the real ones. */
    @Test
    void anEngineThatRanProvesTheLoad() {
        Object connection = new Object();
        LtftTrims.Proof proof = new LtftTrims.Proof();
        Map<String, Double> boot = gaveUp(0, 0).values;
        assertFalse(feed(proof, connection, 0, 9, 0));
        assertEquals(LtftTrims.Load.UNPROVEN, proof.load(boot, ZEROS, connection));
        assertFalse(proof.proven(boot, ZEROS, connection));
        assertFalse(feed(proof, connection, 10, 29, 600), "1.9 s");
        assertEquals(LtftTrims.Load.UNPROVEN, proof.load(boot, ZEROS, connection));
        assertFalse(proof.proven(boot, ZEROS, connection));
        assertTrue(proof.frame(gaveUp(3.0, 600), connection), "2.0 s");
        assertFalse(proof.frame(gaveUp(3.1, 600), connection), "said once");
        assertEquals(LtftTrims.Load.LOADED, proof.load(boot, ZEROS, connection));
        assertTrue(proof.proven(boot, ZEROS, connection));
        assertFalse(feed(proof, connection, 32, 60, 0), "the engine stopped");
        assertEquals(LtftTrims.Load.LOADED, proof.load(boot, ZEROS, connection));
        assertTrue(proof.proven(boot, ZEROS, connection));
        assertEquals(LtftTrims.Load.UNPROVEN, proof.load(boot, ZEROS, new Object()), "another connection");
        assertFalse(proof.proven(boot, ZEROS, new Object()));

        LtftTrims.Proof learned = new LtftTrims.Proof();
        AutotuneFrame hit = with(gaveUp(0, 0), LtftTrims.HITS, 1);
        assertTrue(learned.frame(hit, connection), "the ECU learns only with a running engine");
        assertFalse(learned.frame(hit, connection));
        assertEquals(LtftTrims.Load.LOADED, learned.load(hit.values, ZEROS, connection));
        assertTrue(learned.proven(hit.values, ZEROS, connection));
    }

    /** A proof on which the engine has run on this connection. */
    private static LtftTrims.Proof ran(Object connection) {
        LtftTrims.Proof proof = new LtftTrims.Proof();
        assertTrue(feed(proof, connection, 0, 20, 900));
        assertFalse(proof.beforeRun(gaveUp(0, 0).values, connection));
        return proof;
    }

    @Test
    void whatDoesNotCountAsRunAndWhatEndsIt() {
        Object connection = new Object();
        Map<String, Double> boot = gaveUp(0, 0).values;
        assertTrue(Arrays.asList(LtftTrims.LOAD_CHANNELS).contains(LtftTrims.UPTIME), "the uptime is polled");
        LtftTrims.Proof slow = new LtftTrims.Proof();
        assertFalse(feed(slow, connection, 0, 100, 599));
        LtftTrims.Proof broken = new LtftTrims.Proof();
        assertFalse(feed(broken, connection, 0, 15, 900));
        assertFalse(broken.frame(gaveUp(1.6, 0), connection));
        assertFalse(feed(broken, connection, 17, 32, 900));
        LtftTrims.Proof gap = new LtftTrims.Proof();
        assertFalse(gap.frame(gaveUp(0, 700), connection));
        assertFalse(gap.frame(gaveUp(60, 700), connection), "what happened in the gap was not seen");
        LtftTrims.Proof nothing = new LtftTrims.Proof();
        for (int i = 0; i <= 40; i++) {
            AutotuneFrame noRpm = gaveUp(i / 10.0, 0);
            noRpm.values.remove(SampleGates.RPM);
            assertFalse(nothing.frame(noRpm, connection));
            assertFalse(nothing.frame(new AutotuneFrame(i / 10.0, new HashMap<>(), false, false), connection));
            assertFalse(nothing.frame(gaveUp(i / 10.0, 900), null));
        }
        for (LtftTrims.Proof proof : new LtftTrims.Proof[]{slow, broken, gap, nothing}) {
            assertTrue(proof.beforeRun(boot, connection));
            assertEquals(LtftTrims.Load.UNPROVEN, proof.load(boot, ZEROS, connection));
        }

        // What ends it, and an empty frame, which does not.
        LtftTrims.Proof kept = ran(connection);
        kept.frame(new AutotuneFrame(9, new HashMap<>(), false, false), connection);
        assertFalse(kept.beforeRun(boot, connection));
        LtftTrims.Proof pending = ran(connection);
        assertFalse(pending.frame(with(gaveUp(3, 900), LtftTrims.LOAD_PENDING, 1), connection));
        LtftTrims.Proof restarted = new LtftTrims.Proof();
        for (int i = 0; i <= 20; i++) {
            restarted.frame(with(gaveUp(i / 10.0, 900), LtftTrims.UPTIME, 100 + i / 10), connection);
        }
        assertFalse(restarted.beforeRun(boot, connection));
        assertFalse(restarted.frame(with(gaveUp(2.1, 0), LtftTrims.UPTIME, 3), connection));
        LtftTrims.Proof forgotten = ran(connection);
        forgotten.forget();
        for (LtftTrims.Proof proof : new LtftTrims.Proof[]{pending, restarted, forgotten}) {
            assertTrue(proof.beforeRun(boot, connection));
            assertEquals(LtftTrims.Load.UNPROVEN, proof.load(boot, ZEROS, connection));
            assertFalse(proof.proven(boot, ZEROS, connection));
        }

        // When a read taken now may be from before the stored trims landed.
        LtftTrims.Proof proof = new LtftTrims.Proof();
        assertTrue(proof.beforeRun(boot, connection));
        assertFalse(proof.beforeRun(boot, null));
        assertTrue(proof.beforeRun(with(gaveUp(0, 0), LtftTrims.SD_PRESENT, 0).values, connection), "without a card");
        assertFalse(proof.beforeRun(with(gaveUp(0, 0), LtftTrims.LOAD_ERROR, 0).values, connection), "no error");
        assertFalse(proof.beforeRun(new HashMap<>(), connection), "the firmware does not say");
        proof.load(boot, new double[][][]{{{0.03, 0}, {0, 0}}, new double[2][2]}, connection);
        assertFalse(proof.beforeRun(boot, connection), "stored trims have landed");
        assertTrue(proof.beforeRun(boot, new Object()));
    }

    /** A trim table whose INI shifts its values gets no zero bytes: the console does not read it that way either. */
    @Test
    void aTranslatedTrimTableGetsNoZeroBytes() throws IniParsingException {
        LtftTrims plain = LtftTrims.of(AutotuneTestModel.ini());
        assertNotNull(plain);
        assertNotNull(plain.zeroCell(1, 0, 0, java.nio.ByteOrder.LITTLE_ENDIAN));
        LtftTrims shifted = LtftTrims.of(AutotuneTestModel.translatedTrimsIni());
        assertNull(shifted);
    }

    // Channels.

    @Test
    void anIniThatCannotTellACutLeavesItOff() throws IniParsingException {
        IniFileModel plain = AutotuneTestModel.ini();
        LeanRescue off = new LeanRescue(plain, new ArrayList<>());
        assertNotNull(off.unavailable);
        assertTrue(off.unavailable.contains("stftCorrectionState"), off.unavailable);
        assertTrue(off.unavailable.contains("isLaunchCondition"), off.unavailable);
        IniFileModel ini = AutotuneTestModel.rescueIni();
        List<Autotune> tunes = new ArrayList<>();
        com.opensr5.ConfigurationImage image = AutotuneTestModel.image(true);
        tunes.add(AutotuneTestModel.withTestLimits(new Autotune(ini, image, ini.getVeAnalyzeMaps().get(0))));
        tunes.add(AutotuneTestModel.withTestLimits(new Autotune(ini, image, ini.getVeAnalyzeMaps().get(1))));
        LeanRescue on = new LeanRescue(ini, tunes);
        assertNull(on.unavailable);
        assertEquals(Arrays.asList("fuelCutReason", "dfcoActive", "sparkCutReason", "isLaunchCondition",
            "luaIgnitionSkip"), on.cutChannels);
    }

    @Test
    void framesBecomeSamples() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.rescueIni();
        com.opensr5.ConfigurationImage image = AutotuneTestModel.ltftCorrecting(AutotuneTestModel.image(true));
        List<Autotune> tunes = new ArrayList<>();
        tunes.add(AutotuneTestModel.withTestLimits(new Autotune(ini, image, ini.getVeAnalyzeMaps().get(0))));
        tunes.add(AutotuneTestModel.withTestLimits(new Autotune(ini, image, ini.getVeAnalyzeMaps().get(1))));
        LeanRescue rescue = new LeanRescue(ini, tunes);
        Map<String, Double> values = AutotuneTestModel.rescueFrame(4000, 70, 1.04, 1.0);
        values.put("Gego", 110.0);
        values.put("egoCorrectionForVeAnalyze", 110.0);
        values.put("stftCorrection2", 6.0);
        values.put("egoCorrectionForVeAnalyze2", 106.0);
        values.put("ltftCorrecting", 1.0);
        values.put("ltftCorrection1", -18.0);
        values.put("ltftCorrection2", -3.0);
        for (int i = 0; i < 25; i++) {
            rescue.add(new AutotuneFrame(10 + i * STEP, new HashMap<>(values), true, true),
                new RejectReason[2]);
        }
        LeanRescue.Sample rear = rescue.newest(0);
        assertNotNull(rear);
        assertTrue(rear.running);
        assertTrue(rear.correcting);
        assertFalse(rear.cut);
        assertEquals(0.10, rear.stft, 1e-9);
        assertEquals(-0.18, rear.appliedTrim, 1e-9);
        assertEquals(4000, rear.x, 1e-9);
        assertEquals(70, rear.y, 1e-9);
        assertTrue(LeanRescue.triggers(rescue.samples(0), NEVER));
        assertEquals(0.06, rescue.newest(1).stft, 1e-9);
        assertTrue(LeanRescue.triggers(rescue.samples(1), NEVER));
        // A frame without the closed-loop state, or with a cut channel missing, is not one to act on.
        values.remove("dfcoActive");
        rescue.add(new AutotuneFrame(12.5, new HashMap<>(values), true, true), new RejectReason[2]);
        assertTrue(rescue.newest(0).cut);
        assertFalse(LeanRescue.triggers(rescue.samples(0), NEVER));
        values.put("dfcoActive", 0.0);
        values.put("stftCorrectionState", 2.0);
        rescue.add(new AutotuneFrame(12.6, new HashMap<>(values), true, true), new RejectReason[2]);
        assertFalse(rescue.newest(0).correcting);
        // The wideband of one table cannot be used: that table's ratio is unknown.
        values.put("stftCorrectionState", 0.0);
        RejectReason[] wideband = {RejectReason.values()[0], null};
        rescue.add(new AutotuneFrame(12.7, new HashMap<>(values), true, true), wideband);
        assertTrue(Double.isNaN(rescue.newest(0).ratio));
        assertFalse(Double.isNaN(rescue.newest(1).ratio));
        // The ECU applies no learned trim: 0.
        values.put("ltftCorrecting", 0.0);
        rescue.add(new AutotuneFrame(12.8, new HashMap<>(values), true, true), new RejectReason[2]);
        assertEquals(0, rescue.newest(0).appliedTrim, 0);
    }

    /** A frame without its RPM or load: the block cannot be placed, so nothing is decided from those frames. */
    @Test
    void anUnknownPointDoesNotTrigger() {
        UnaryOperator<LeanRescue.Sample> noLoad = s -> new LeanRescue.Sample(s.time, s.running, s.correcting, s.cut,
            s.stft, s.appliedTrim, s.ratio, s.x, Double.NaN);
        UnaryOperator<LeanRescue.Sample> noRpm = s -> new LeanRescue.Sample(s.time, s.running, s.correcting, s.cut,
            s.stft, s.appliedTrim, s.ratio, Double.NaN, s.y);
        assertFalse(LeanRescue.triggers(frames(NOW, NOW, noLoad), NEVER), "no load on the newest frame");
        assertFalse(LeanRescue.triggers(frames(NOW, NOW, noRpm), NEVER), "no RPM on the newest frame");
        assertFalse(LeanRescue.triggers(frames(NOW - 1.5, NOW - 1.5, noLoad), NEVER), "no load 1.5 s ago");
    }

    @Test
    void theCutsInPlainWords() {
        assertEquals("fuel cut, overrun cut, spark cut, launch, rolling launch, Lua spark skips, traction-control skips",
            LeanRescue.cutNames(Arrays.asList("fuelCutReason", "dfcoActive", "sparkCutReason", "isLaunchCondition",
                "isRollingLaunchActive", "rollingLaunchSparkSkipRatio", "luaIgnitionSkip", "luaHardSparkSkip",
                "luaSoftSparkSkip", "tractionControlSparkSkip")));
    }
}
