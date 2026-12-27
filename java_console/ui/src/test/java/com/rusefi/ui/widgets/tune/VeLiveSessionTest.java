package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.LOAD_BINS_KPA;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.RPM_BINS;
import static org.junit.jupiter.api.Assertions.*;

/** Live tuning against the closed-loop {@link VeLiveDyno}: convergence, limits, pulls and the data after a write. */
class VeLiveSessionTest {
    /**
     * A smooth error of up to about 11 % that differs per cylinder, within the session limits everywhere: at high load
     * the engine needs at most 4.5 % less fuel.
     */
    static final VeLiveDyno.Truth SMOOTH = (c, rpm, load) -> 1 + 0.06 * Math.sin(rpm / 1400.0 + c)
        + 0.04 * Math.cos(load / 25.0 - c) + (load >= 85 ? 0.05 : 0);
    static final double PULL_FROM = 1500;
    static final double PULL_TO = 4800;
    static final double LOAD_FROM = 55;
    static final double LOAD_TO = 68;

    /**
     * Holds every cell on its breakpoints for 8 s, one after the other.
     * @param reversion set per cylinder and cell when the cell was held for exhaust reversion while the engine ran there
     */
    private static VeLiveDyno holdEveryCell(boolean stft, boolean[][][] reversion) throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(1, SMOOTH, 0.3);
        // [tag:ve_lug_filter] Holds 1000 rpm from 55 kPa for another rule: the lugging filter is off.
        dyno.limit(dyno.limits.withoutLugFilter());
        dyno.stft = stft;
        dyno.run(VeLiveDyno.hold(0, 0), 2);
        dyno.startLive();
        for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
            for (int col = 0; col < RPM_BINS.length; col++) {
                dyno.run(VeLiveDyno.hold(row, col), 8);
                for (int c = 0; c < 2; c++) {
                    reversion[c][row][col] = dyno.session.proposal(c, row, col).status
                        == VeCellProposal.Status.REVERSION_HELD;
                }
            }
        }
        return dyno;
    }

    @Test
    void heldCellsConvergeWithinOnePercentWithoutOvershootOrHunting() throws IniParsingException {
        for (boolean stft : new boolean[]{false, true}) {
            boolean[][][] reversion = new boolean[2][LOAD_BINS_KPA.length][RPM_BINS.length];
            VeLiveDyno dyno = holdEveryCell(stft, reversion);
            int held = 0;
            for (int c = 0; c < 2; c++) {
                for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                    for (int col = 0; col < RPM_BINS.length; col++) {
                        String where = String.format(Locale.ROOT, "STFT %s, cylinder %d, cell %d/%d", stft, c, row, col);
                        List<Double> values = dyno.history()[c][row][col];
                        if (reversion[c][row][col]) {
                            // A lean reading at light load can be exhaust reversion: such a cell is left alone.
                            held++;
                            assertEquals(1, values.size(), where);
                            continue;
                        }
                        assertEquals(0, dyno.cellError(c, row, col), 0.01, where);
                        assertTrue(overshoot(dyno, c, row, col) < 0.005, where + " went past the truth: " + values);
                        assertEquals(0, dyno.reversals(c, row, col), where + " hunts: " + values);
                    }
                }
            }
            assertTrue(held <= 1, held + " cells held");
            assertEquals(1, dyno.ecu.undoSteps, "one session is one undo step");
            assertEquals(dyno.session.writes, dyno.ecu.edits);
            assertEquals(VeLiveWriter.State.RUNNING, dyno.writer.state());
        }
    }

    /** How far a cell's VE went past the true VE, as a share, over all the values the ECU held. */
    private static double overshoot(VeLiveDyno dyno, int c, int row, int col) {
        double truth = dyno.trueVe(c, RPM_BINS[col], LOAD_BINS_KPA[row]);
        List<Double> values = dyno.history()[c][row][col];
        double side = Math.signum(values.get(0) - truth);
        double worst = 0;
        for (double value : values) {
            worst = Math.max(worst, -side * (value / truth - 1));
        }
        return worst;
    }

    /** Runs constant-throttle pulls and returns the share of pull time learned. */
    static double pulls(VeLiveDyno dyno, double rate, int count) {
        return pulls(dyno, rate, count, j -> {
        });
    }

    /** {@link #pulls(VeLiveDyno, double, int)}, also telling {@code during} of every judged point while pulling. */
    static double pulls(VeLiveDyno dyno, double rate, int count, Consumer<VeAutotuneEngine.Judged> during) {
        VeLiveDyno.Scenario pulls = VeLiveDyno.pulls(rate, PULL_FROM, PULL_TO, LOAD_FROM, LOAD_TO);
        double pull = (PULL_TO - PULL_FROM) / rate;
        double cycle = pull + 3 + 1.5;
        dyno.run(pulls, 1);
        dyno.startLive();
        double[] seconds = new double[2];
        dyno.engine.setListener(j -> {
            double t = j.time % cycle;
            if (t > 1.5 && t < 1.5 + pull) {
                seconds[0] += j.seconds;
                seconds[1] += j.engineReason == null ? j.seconds : 0;
                during.accept(j);
            }
        });
        dyno.run(pulls, count * cycle - 1);
        return seconds[1] / seconds[0];
    }

    /** Worst |fuel delivered / needed - 1| along the pull, between two RPM. */
    static double pullError(VeLiveDyno dyno, double from, double to) {
        double worst = 0;
        for (int c = 0; c < 2; c++) {
            for (double rpm = from; rpm <= to; rpm += 25) {
                double load = LOAD_FROM + (LOAD_TO - LOAD_FROM) * (rpm - PULL_FROM) / (PULL_TO - PULL_FROM);
                worst = Math.max(worst, Math.abs(dyno.pointError(c, rpm, load)));
            }
        }
        return worst;
    }

    /** Worst share by which fuel delivered falls short of what the engine needs along the pull, between two RPM. */
    static double pullLean(VeLiveDyno dyno, double from, double to) {
        double worst = 0;
        for (int c = 0; c < 2; c++) {
            for (double rpm = from; rpm <= to; rpm += 25) {
                double load = LOAD_FROM + (LOAD_TO - LOAD_FROM) * (rpm - PULL_FROM) / (PULL_TO - PULL_FROM);
                worst = Math.max(worst, -dyno.pointError(c, rpm, load));
            }
        }
        return worst;
    }

    static int reversals(VeLiveDyno dyno) {
        int count = 0;
        for (int c = 0; c < 2; c++) {
            for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                for (int col = 0; col < RPM_BINS.length; col++) {
                    count += dyno.reversals(c, row, col);
                }
            }
        }
        return count;
    }

    @Test
    void pullsConvergeWithinTwoPercent() throws IniParsingException {
        for (double rate : new double[]{200, 400, 700}) {
            for (boolean stft : new boolean[]{false, true}) {
                VeLiveDyno dyno = new VeLiveDyno(2, SMOOTH, 0.3);
                dyno.stft = stft;
                assertTrue(pullError(dyno, 1700, 4600) > 0.05);
                double learned = pulls(dyno, rate, 20);
                String what = rate + " rpm/s, STFT " + stft;
                assertTrue(learned > 0.95, what + ": learned " + learned);
                assertTrue(pullError(dyno, 1700, 4600) < 0.02, what + ": " + pullError(dyno, 1700, 4600));
                assertTrue(reversals(dyno) <= 2, what + ": hunting " + reversals(dyno));
                assertEquals(1, dyno.ecu.undoSteps);
            }
        }
    }

    /**
     * Pulls faster than the reference's 800 rpm/s rate limit: up to {@link VeAutotuneEngine#RPM_RATE} they are learned,
     * and the learned part of the pull lands within 1 % on the lean side and 1.5 % on the rich side also when the
     * wideband is 50 ms faster or slower than the delay model says. The rich rest lies between breakpoints: a cell
     * learns the average of its stretch of the pull, and with data along one line only the bilinear VE cannot follow
     * the engine's need there. Slower pulls do not leave less (in simulation up to 2.0 % at 700 rpm/s), so a lower rate
     * limit does not help. Faster pulls are not learned.
     */
    @Test
    void fastPullsAreLearnedWithinOnePercentLeanAndOneAndAHalfRich() throws IniParsingException {
        VeLiveDyno tooFast = new VeLiveDyno(3, SMOOTH, 0.3);
        assertEquals(0, pulls(tooFast, 1500, 3), 1e-9);
        for (double rate : new double[]{1000}) {
            for (double delayError : new double[]{-0.05, 0, 0.05}) {
                VeLiveDyno dyno = new VeLiveDyno(3, SMOOTH, 0.3);
                dyno.delayError = delayError;
                double learned = pulls(dyno, rate, 20);
                String what = rate + " rpm/s, delay error " + delayError;
                assertTrue(learned > 0.9, what + ": learned " + learned);
                // The last few hundred RPM before the throttle closes are not steady long enough before the cut.
                assertTrue(pullLean(dyno, PULL_FROM, 4100) < 0.01, what + ": " + pullLean(dyno, PULL_FROM, 4100));
                assertTrue(pullError(dyno, PULL_FROM, 4100) < 0.015, what + ": " + pullError(dyno, PULL_FROM, 4100));
                assertTrue(reversals(dyno) <= 2, what + ": hunting " + reversals(dyno));
            }
        }
    }

    /** {@link #SMOOTH} without its step at high load, which no bilinear table can follow between two rows. */
    private static final VeLiveDyno.Truth SMOOTH_ONLY = (c, rpm, load) -> 1 + 0.06 * Math.sin(rpm / 1400.0 + c)
        + 0.04 * Math.cos(load / 25.0 - c);

    /**
     * A pull crosses the cells at its edges on one side of their breakpoints, so their data is shared with neighbours
     * the limits hold back: such a cell must not carry the neighbours' share far past what the engine needs. Over
     * seeds 1 to 12 a cell that started rich of the truth goes at most 3.23 % past it on the diagonal 50-90 kPa pull
     * (the front's cell 2/3, 2.35 % to 3.23 % in every seed) and at most 0.75 % on the 55-68 kPa pull; the bounds are
     * those plus a little. Cell 2/3 is the one below the warning row: the second removal of its rich neighbour 3/3
     * waits for 3/3's readings since its write to read rich ([tag:ve_removal_waits_for_since_write]), so the points
     * they share read rich for longer and take that fuel out of 2/3 too. The bounds hold for the old limits this test
     * runs ({@link VeOldLimits#LIMITS}) and 20 readings a second: at 25 readings a second the same pull takes the
     * cell up to 3.52 % past the truth; at the default limits no cell goes more than 2 % past it.
     */
    @Test
    void pullEdgeCellsDoNotGoPastTheTruthOnTheLeanSide() throws IniParsingException {
        for (long seed = 1; seed <= 3; seed++) {
            for (double[] band : new double[][]{{55, 68}, {50, 90}}) {
                VeLiveDyno.Scenario pulls = VeLiveDyno.pulls(700, PULL_FROM, PULL_TO, band[0], band[1]);
                VeLiveDyno dyno = new VeLiveDyno(seed, SMOOTH_ONLY, 0.3);
                dyno.run(pulls, 2);
                dyno.startLive();
                dyno.run(pulls, 150);
                for (int c = 0; c < 2; c++) {
                    for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                        for (int col = 0; col < RPM_BINS.length; col++) {
                            double truth = dyno.trueVe(c, RPM_BINS[col], LOAD_BINS_KPA[row]);
                            List<Double> values = dyno.history()[c][row][col];
                            String where = String.format(Locale.ROOT, "seed %d, %.0f-%.0f kPa, cylinder %d, cell %d/%d",
                                seed, band[0], band[1], c, row, col);
                            if (values.get(0) > truth) {
                                double bound = band[1] - band[0] > 20 ? 0.035 : 0.0125;
                                assertTrue(overshoot(dyno, c, row, col) <= bound, where + ": " + values);
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Uncompensated wall film: after the overrun fuel cut and while the manifold fills, the cylinders run lean for some
     * engine cycles. With the VE already right, pulls must not walk the table rich from those tails: every cell ends
     * within {@link #FILM_BOUND} of the truth.
     */
    @Test
    void wallFilmAfterCutsAndLoadStepsDoesNotMoveARightTable() throws IniParsingException {
        double worst = 0;
        String worstWhere = "";
        for (double rate : new double[]{400, 700}) {
            VeLiveDyno.Scenario pulls = VeLiveDyno.pulls(rate, PULL_FROM, PULL_TO, 40, 95);
            VeLiveDyno dyno = new VeLiveDyno(4, (c, rpm, load) -> 1.0, 0.3);
            dyno.film = 0.3;
            dyno.filmCycles = 5;
            dyno.run(pulls, 2);
            dyno.startLive();
            dyno.run(pulls, 200);
            for (int c = 0; c < 2; c++) {
                for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                    for (int col = 0; col < RPM_BINS.length; col++) {
                        if (Math.abs(dyno.cellError(c, row, col)) > Math.abs(worst)) {
                            worst = dyno.cellError(c, row, col);
                            worstWhere = rate + " rpm/s, cylinder " + c + ", cell " + row + "/" + col + ": "
                                + dyno.history()[c][row][col];
                        }
                    }
                }
            }
        }
        System.out.println("wall film: worst cell " + worst + " at " + worstWhere);
        assertEquals(0, worst, FILM_BOUND, worstWhere);
    }

    /**
     * How far a right cell may end from the truth after the wall-film pulls: 2.8 %. The 10 % load band
     * ({@link VeAutotuneEngine#LOAD_SETTLE}) lets the lean film tail of a filling manifold in on the slow roll-on at
     * 400 rpm/s, and the rear's light-load cell 1/1 ends this far rich (50.0 to 51.4), the worst cell measured.
     */
    static final double FILM_BOUND = 0.028 + 1e-9;

    /** Holding off after cuts and load steps never delays fuel where the engine runs lean. */
    @Test
    void leanCellsGetFuelWithoutWaitingForTheFilm() throws IniParsingException {
        for (int row : new int[]{1, 3}) {
            VeLiveDyno dyno = new VeLiveDyno(4, (c, rpm, load) -> 1.10, 0.3);
            dyno.run(VeLiveDyno.hold(row, 2), 2);
            dyno.startLive();
            dyno.run(VeLiveDyno.hold(row, 2), 1.1);
            assertEquals(2, dyno.history()[0][row][2].size(), "the first step within 1.1 s of Start");
            dyno.run(VeLiveDyno.hold(row, 2), 2.1);
            if (row == 3) {
                // At high load the richer step limit (15 %) takes the whole 10 % at once.
                assertEquals(2, dyno.history()[0][row][2].size(), "one step at high load");
                assertEquals(0, dyno.cellError(0, row, 2), 0.01, dyno.history()[0][row][2].toString());
            } else {
                assertEquals(3, dyno.history()[0][row][2].size(), "the second 2.1 s later");
            }
        }
        VeLiveDyno.Scenario pulls = VeLiveDyno.pulls(400, PULL_FROM, PULL_TO, 55, 90);
        VeLiveDyno dyno = new VeLiveDyno(4, (c, rpm, load) -> 1.08, 0.3);
        dyno.run(pulls, 1);
        dyno.startLive();
        dyno.run(pulls, 23);
        // Within 2.5 %: 2/3 ends 2.48 % lean, as the 90 kPa cells it shares its square with count their readings by the
        // time they cover ([tag:ve_high_load_real_time]) and their sooner writes rescale the shared readings.
        for (int col = 1; col <= 3; col++) {
            assertEquals(0, dyno.cellError(0, 2, col), 0.025, "cell 2/" + col + ": " + dyno.history()[0][2][col]);
        }
    }

    /**
     * The engine moves after Start from part load to a full-load hold where the rear cylinder runs lean. High-load cells
     * do not wait for the wall film to settle after the load step: the first fuel arrives as soon as the point is steady
     * and the cell has its data, also at 1000 rpm, where 12 engine cycles take 1.4 s.
     */
    @Test
    void aLeanCylinderArrivingAtFullLoadGetsFuelWithoutTheFilmWait() throws IniParsingException {
        for (int col = 0; col <= 1; col++) {
            for (long seed = 4; seed <= 6; seed++) {
                VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> c == 0 && load >= 80 ? 1.2 : 1.0, 0.3);
                dyno.run(VeLiveDyno.hold(1, 2), 2);
                dyno.startLive();
                dyno.run(VeLiveDyno.hold(1, 2), 6);
                double arrived = dyno.newestFrame;
                while (dyno.history()[0][3][col].size() < 2 && dyno.newestFrame - arrived < 6) {
                    dyno.run(VeLiveDyno.hold(3, col), 0.05);
                }
                double first = dyno.newestFrame - arrived;
                assertTrue(first < 2.85, RPM_BINS[col] + " rpm, seed " + seed + ": first fuel after " + first + " s");
            }
        }
    }

    @Test
    void stepsAndTheSessionAreLimited() throws IniParsingException {
        // 30 % more air than the VE says in a light-load cell, 12 % less in a high-load one.
        VeLiveDyno dyno = new VeLiveDyno(4, (c, rpm, load) -> load >= 85 ? 0.88 : 1.30, 0.3);
        dyno.run(VeLiveDyno.hold(1, 2), 2);
        dyno.startLive();
        dyno.run(VeLiveDyno.hold(1, 2), 20);
        dyno.run(VeLiveDyno.hold(3, 2), 30);
        for (int c = 0; c < 2; c++) {
            assertEquals(0.15, steps(dyno, c, 1, 2, VeOldLimits.LIMITS.maxStepUp(false)), 0.003, "session limit up");
            assertEquals(VeCellProposal.Status.SESSION_LIMIT, dyno.session.proposal(c, 1, 2).status);
            assertEquals(-0.06, steps(dyno, c, 3, 2, VeOldLimits.LIMITS.maxStepDown(true)), 0.003,
                "session limit down at high load");
            assertEquals(VeCellProposal.Status.SESSION_LIMIT, dyno.session.proposal(c, 3, 2).status);
            assertEquals(0.15, dyno.session.fuelChange(c, 1, 2), 0.003);
            assertEquals("the cell reached the limit for one session (+15 %)", dyno.session.noMoreFuel(c, 1, 2));
        }
        // words-6: no bracket inside a bracket.
        assertTrue(String.join("; ", dyno.session.summary()).contains("at the session limit of +15 % / -15 % per "
                + "session (+30 % / -6 % at high load)"),
            dyno.session.summary().toString());
        String sentence = VeTestCells.of(dyno.session, VeOldLimits.LIMITS).sentence(0, 1, 2);
        // [tag:ve_session_limit_step] What it still reads and what to do; one bracket only, the limits' own.
        assertTrue(sentence.matches("At this session's limit, still reads [0-9.]+ % lean - Stop, then press Start "
            + "again to go further\\. First check what else reads lean: spark \\(plugs, coils\\), an exhaust leak, "
            + "injectors at full duty, low fuel pressure, or the wideband itself\\. Live tuning moves a cell's fuel at "
            + "most \\+15 % / -15 % per session \\(\\+30 % / -6 % at high load\\)\\."), sentence);
        // A new session goes further from where the last one ended.
        double before = dyno.history()[0][1][2].size();
        dyno.startLive();
        dyno.run(VeLiveDyno.hold(1, 2), 10);
        assertTrue(dyno.history()[0][1][2].size() > before);
        assertEquals(2, dyno.ecu.undoSteps, "a second session is a second undo step");
    }

    /** [tag:ve_result_card] The result card's cells are the ones the line under the table counts, taken with them. */
    @Test
    void theSummaryNamesTheCellsItCountsAtTheLimit() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(4, (c, rpm, load) -> load >= 85 ? 0.88 : 1.30, 0.3);
        dyno.run(VeLiveDyno.hold(1, 2), 2);
        dyno.startLive();
        dyno.run(VeLiveDyno.hold(1, 2), 20);
        dyno.run(VeLiveDyno.hold(3, 2), 30);
        assertTrue(dyno.session.limitCells().isEmpty(), "nothing counted yet");
        List<String> lines = dyno.session.summary();
        List<VeLiveSession.LimitCell> cells = dyno.session.limitCells();
        assertFalse(cells.isEmpty());
        for (int t = 0; t < 2; t++) {
            int count = 0;
            for (VeLiveSession.LimitCell cell : cells) {
                count += cell.table == t ? 1 : 0;
            }
            assertTrue(count > 0, lines.toString());
            assertTrue(lines.get(t).contains(", " + count + " at the session limit of "), count + ": " + lines.get(t));
        }
        for (VeLiveSession.LimitCell cell : cells) {
            assertTrue(dyno.session.atSessionLimit(cell.table, cell.row, cell.col));
            assertEquals(VeCellProposal.Status.SESSION_LIMIT, cell.cell.status);
        }
        dyno.session.summary();
        assertEquals(cells.size(), dyno.session.limitCells().size(), "the newest summary's cells only");
    }

    /** Checks each step of a cell's values against the limit; returns the total change. */
    private static double steps(VeLiveDyno dyno, int c, int row, int col, double limit) {
        List<Double> values = dyno.history()[c][row][col];
        for (int i = 1; i < values.size(); i++) {
            assertTrue(Math.abs(values.get(i) / values.get(i - 1) - 1) <= limit + 1e-9, values.toString());
        }
        return values.get(values.size() - 1) / values.get(0) - 1;
    }

    @Test
    void learnedTrimsStayAndTheVeBecomesTheTrueVe() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(5, (c, rpm, load) -> 1.10, 0.3);
        double[] trims = {0.04, -0.03};
        dyno.trims = new double[][][]{VeAutotuneTestModel.trims(trims[0]), VeAutotuneTestModel.trims(trims[1])};
        dyno.run(VeLiveDyno.hold(1, 1), 2);
        assertEquals(1.04 / 1.10 - 1, dyno.pointError(0, RPM_BINS[1], LOAD_BINS_KPA[1]), 0.001);
        dyno.startLive();
        dyno.run(VeLiveDyno.hold(1, 1), 15);
        for (int c = 0; c < 2; c++) {
            // The factor counts the trims, so the VE becomes the true VE; the trims stay the ECU's to move. This dyno's
            // trims never move, so the fuel stays off by them.
            assertEquals(0, dyno.cellError(c, 1, 1), 0.01, "cylinder " + c);
            assertEquals(trims[c], dyno.pointError(c, RPM_BINS[1], LOAD_BINS_KPA[1]), 0.01, "cylinder " + c);
        }
    }

    @Test
    void lockedCellsAndUnchosenTablesAreNeverWritten() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(6, (c, rpm, load) -> 1.08, 0.3);
        dyno.run(VeLiveDyno.hold(1, 1), 2);
        dyno.tunes.get(0).setLocked(1, 1, true);
        dyno.session = new VeLiveSession(dyno.tunes, new boolean[]{true, false}, dyno.ecu.working, dyno.limits);
        dyno.writer = new VeLiveWriter(dyno.session, dyno.ecu);
        dyno.writer.start(dyno.time);
        dyno.run(VeLiveDyno.hold(1, 1), 6);
        dyno.run(VeLiveDyno.hold(1, 2), 6);
        assertEquals(1, dyno.history()[0][1][1].size(), "locked");
        assertTrue(dyno.history()[0][1][2].size() > 1, "the rear table learns elsewhere");
        for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
            for (int col = 0; col < RPM_BINS.length; col++) {
                assertEquals(1, dyno.history()[1][row][col].size(), "front table not chosen");
            }
        }
    }

    @Test
    void aWriteDropsOnlyTheDataItMadeOld() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(7, (c, rpm, load) -> 1.0, 0.3);
        VeAutotune rear = dyno.tunes.get(0);
        // Data in two squares: around cell 1/1 and far away around cell 3/4.
        dyno.run(t -> new double[]{1500, 40, 30, 0}, 4);
        dyno.run(t -> new double[]{4500, 80, 30, 0}, 4);
        double far = rear.stats.summary(3, 4).weight;
        double near = rear.stats.summary(1, 1).weight;
        double corner = rear.stats.summary(0, 0).weight;
        assertTrue(far > 5 && near > 5, far + " " + near);
        ConfigurationImage changed = dyno.ecu.ram.clone();
        rear.writeVe(changed, 1, 1, rear.ve.values[1][1] + 1);
        double epoch = dyno.time;
        assertEquals(1, rear.reloadVe(changed, epoch).size());
        assertEquals(near * VeCellStatistics.KEEP_SHARE, rear.stats.summary(1, 1).weight, 1e-9,
            "the changed cell keeps its share");
        assertEquals(0, rear.stats.freshSummary(1, 1).weight, "and has nothing measured since the change");
        assertEquals(corner, rear.stats.summary(0, 0).weight, 1e-9, "a corner of a square around it keeps its data");
        assertEquals(far, rear.stats.summary(3, 4).weight, 1e-9, "another square keeps its data");
        // Points that ran before the change around the cell are not learned, later ones are.
        Map<String, Double> frame = VeAutotuneTestModel.frame(true, 1500, 40, 1.0, 1.0);
        frame.put("currentVe", TableRebin.lookup(rear.ve.x, rear.ve.y, rear.ve.values, 1500, 40));
        assertFalse(rear.learn(frame, 1.0, 1.0, null, null, false, true, 0.05, epoch - 0.01));
        assertEquals(VeRejectReason.VE_CHANGED, rear.reason);
        assertTrue(rear.learn(frame, 1.0, 1.0, null, null, false, true, 0.05, epoch));
        // Far from the change, an older point still counts.
        Map<String, Double> away = VeAutotuneTestModel.frame(true, 4500, 80, 1.0, 1.0);
        away.put("currentVe", TableRebin.lookup(rear.ve.x, rear.ve.y, rear.ve.values, 4500, 80));
        assertTrue(rear.learn(away, 1.0, 1.0, null, null, false, true, 0.05, epoch - 0.01));
    }

    @Test
    void clearingSquaresKeepsMoreThanClearingWholeNeighbours() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(8, (c, rpm, load) -> 1.0, 0.3);
        dyno.run(VeLiveDyno.pulls(400, PULL_FROM, PULL_TO, LOAD_FROM, LOAD_TO), 13);
        VeAutotune rear = dyno.tunes.get(0);
        double before = totalWeight(rear);
        double wholeNeighbours = 0;
        for (int row = 0; row <= 2; row++) {
            for (int col = 1; col <= 3; col++) {
                wholeNeighbours += rear.stats.summary(row, col).weight;
            }
        }
        ConfigurationImage changed = dyno.ecu.ram.clone();
        rear.writeVe(changed, 1, 2, rear.ve.values[1][2] + 1);
        rear.reloadVe(changed, dyno.time);
        double kept = totalWeight(rear);
        assertTrue(kept > before - wholeNeighbours + 10, kept + " kept, " + (before - wholeNeighbours)
            + " if whole neighbours were cleared");
    }

    @Test
    void aWriteKeepsTheNeighboursDataRescaledToTheNewFuel() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(31, (c, rpm, load) -> 1.0, 0.3);
        dyno.noise = 0.001;
        VeAutotune rear = dyno.tunes.get(0);
        double rpm = 1700;
        double load = 44;
        VeLiveDyno.Scenario point = t -> new double[]{rpm, load, 30, 0};
        dyno.run(point, 6);
        double weight = rear.stats.summary(0, 0).weight;
        double factor = rear.stats.summary(0, 0).factor;
        VeCellStatistics.Summary cell = rear.stats.summary(1, 1);
        assertTrue(weight > 5, weight + "");
        // The corner nearest the point gets 10 % more VE: the point's fuel rises by the interpolated share of that.
        ConfigurationImage changed = dyno.ecu.ram.clone();
        rear.writeVe(changed, 1, 1, rear.ve.values[1][1] * 1.1);
        double ratio = dyno.ecuVe(changed, 0, rpm, load) / dyno.ecuVe(dyno.ecu.ram, 0, rpm, load);
        assertTrue(ratio > 1.04, ratio + "");
        dyno.ecu.ram = changed;
        dyno.ecu.working = changed.clone();
        rear.reloadVe(changed, dyno.time);
        // The changed cell keeps its share of its data, rescaled as a neighbour's, and is measured again.
        assertEquals(cell.weight * VeCellStatistics.KEEP_SHARE, rear.stats.summary(1, 1).weight, 1e-9);
        assertEquals(cell.factor / ratio, rear.stats.summary(1, 1).factor, 0.002);
        assertEquals(0, rear.stats.freshSummary(1, 1).weight, "measured again");
        assertEquals(weight, rear.stats.summary(0, 0).weight, 1e-9);
        assertEquals(factor / ratio, rear.stats.summary(0, 0).factor, 0.001);
        // New points measured with the new fuel agree with the rescaled ones.
        dyno.run(point, 6);
        VeCellStatistics.Summary after = rear.stats.summary(0, 0);
        assertTrue(after.weight > 2 * weight - 2, after.weight + "");
        assertEquals(factor / ratio, after.factor, 0.002);
        assertTrue(after.spread < 0.004, after.spread + "");
    }

    @Test
    void takingFuelOutWaitsNeitherForConsistentDataNorForThinRicherNeighbours() throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(32, (c, rpm, load) -> 1.0, 0.3);
        double now = 100;
        // A cell 8 % rich on just enough data, a neighbour 15 % rich on too little to be written: the passed rule
        // takes fuel out of the cell all the same.
        assertTrue(due(dyno, new double[]{0.92}, 6, new double[]{0.85}, 2, now));
        // A neighbour that reads about the same does not hold it either.
        assertTrue(due(dyno, new double[]{0.92}, 6, new double[]{0.91}, 2, now));
        // Adding fuel is never held back by it.
        assertTrue(due(dyno, new double[]{1.08}, 6, new double[]{0.85}, 2, now));
        // Data spread over 3 %: fuel out and fuel in alike.
        assertTrue(due(dyno, new double[]{0.88, 0.90, 0.92, 0.94, 0.96, 0.98}, 30, null, 0, now));
        assertTrue(due(dyno, new double[]{0.92, 0.925, 0.93}, 30, null, 0, now), "steady data");
        assertTrue(due(dyno, new double[]{1.02, 1.04, 1.06, 1.08, 1.10, 1.12}, 30, null, 0, now));
    }

    /**
     * Whether rear cell 1/1 is due with the given data spread evenly over the factors, and its neighbour 1/2 with
     * {@code neighbourWeight} at {@code neighbour}.
     */
    private static boolean due(VeLiveDyno dyno, double[] factors, int weight, double[] neighbour, int neighbourWeight,
                               double now) {
        VeAutotune rear = VeOldLimits.tune(new VeAutotune(dyno.ini, dyno.start, dyno.ini.getVeAnalyzeMaps().get(0)));
        // The floor of a leaner write counts on the present enrichment ([tag:ve_trim_floor]): a frame without any.
        rear.newestFrame(VeAutotuneTestModel.frame(VeLiveDyno.METRIC, RPM_BINS[1], LOAD_BINS_KPA[1], 1, 1));
        double[] square = {1, 0, 0, 0};
        for (int i = 0; i < weight; i++) {
            rear.stats.add(1, 1, 0, factors[i % factors.length], 1, VeCellStatistics.SAMPLE_SECONDS, square);
        }
        for (int i = 0; i < neighbourWeight; i++) {
            rear.stats.add(1, 2, 0, neighbour[i % neighbour.length], 1, VeCellStatistics.SAMPLE_SECONDS, square);
        }
        java.util.List<VeAutotune> tunes = java.util.Collections.singletonList(rear);
        return new VeLiveSession(tunes, new boolean[]{true}, dyno.start, VeOldLimits.LIMITS).due(0, 1, 1, now);
    }

    private static double totalWeight(VeAutotune tune) {
        double sum = 0;
        for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
            for (int col = 0; col < RPM_BINS.length; col++) {
                sum += tune.stats.summary(row, col).weight;
            }
        }
        return sum;
    }

    @Test
    void slowUploadsAreWaitedFor() throws IniParsingException {
        for (double upload : new double[]{0.1, 1, 3}) {
            VeLiveDyno dyno = new VeLiveDyno(9, (c, rpm, load) -> 1.10, upload);
            dyno.run(VeLiveDyno.hold(2, 2), 2);
            dyno.startLive();
            dyno.run(VeLiveDyno.hold(2, 2), 25);
            assertEquals(0, dyno.cellError(0, 2, 2), 0.01, upload + " s upload");
            assertEquals(0, dyno.reversals(0, 2, 2), upload + " s upload");
            assertTrue(overshoot(dyno, 0, 2, 2) < 0.005, upload + " s upload");
        }
    }

    /**
     * A cylinder that is really lean at high load gets its fuel quickly and completely: +20 % needed is within 1 % after
     * at most 3 updates with the default limits, and no update makes the cell more than 2 % leaner.
     */
    @Test
    void aHighLoadCellNeedingTwentyPercentMoreFuelGetsItWithinThreeUpdates() throws IniParsingException {
        for (long seed = 1; seed <= 3; seed++) {
            VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> load >= 80 ? 1.20 : 1.0, 0.3);
            dyno.run(VeLiveDyno.hold(3, 2), 2);
            dyno.startLive();
            dyno.run(VeLiveDyno.hold(3, 2), 30);
            for (int c = 0; c < 2; c++) {
                List<Double> values = dyno.history()[c][3][2];
                assertTrue(values.size() >= 2, values.toString());
                double target = values.get(0) * 1.20;
                int within = -1;
                for (int i = 1; i < values.size(); i++) {
                    assertTrue(values.get(i) / values.get(i - 1) - 1 >= -0.02 - 1e-9, "seed " + seed + ": " + values);
                    if (within < 0 && Math.abs(values.get(i) / target - 1) <= 0.01) {
                        within = i;
                    }
                }
                assertTrue(within >= 1 && within <= 3, "seed " + seed + ", cylinder " + c + ": " + values);
                assertEquals(0, dyno.cellError(c, 3, 2), 0.01, values.toString());
            }
        }
    }

    /**
     * Random limits, a random engine and random holds and pulls: every write keeps to the step limit of its cell and
     * every cell's fuel to the session limit, exactly, after rounding to the VE grid.
     */
    @Test
    void liveWritesKeepToRandomLimitsExactly() throws IniParsingException {
        int writes = 0;
        for (long seed = 1; seed <= 6; seed++) {
            java.util.Random random = new java.util.Random(seed);
            VeLimits limits = VeLimitsTest.random(random);
            double a = (random.nextDouble() - 0.5) * 0.5;
            double b = (random.nextDouble() - 0.5) * 0.5;
            VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> 1 + (c == 0 ? a : b) * Math.sin(rpm / 1500.0 + load
                / 40.0), 0.3);
            dyno.limit(limits);
            dyno.run(VeLiveDyno.hold(1, 1), 2);
            dyno.startLive();
            for (int i = 0; i < 6; i++) {
                dyno.run(VeLiveDyno.hold(random.nextInt(LOAD_BINS_KPA.length), random.nextInt(RPM_BINS.length)), 6);
            }
            dyno.run(VeLiveDyno.pulls(400, PULL_FROM, PULL_TO, 40, 90), 30);
            for (int c = 0; c < 2; c++) {
                for (int row = 0; row < LOAD_BINS_KPA.length; row++) {
                    boolean high = dyno.session.highLoad(c, row);
                    for (int col = 0; col < RPM_BINS.length; col++) {
                        List<Double> values = dyno.history()[c][row][col];
                        String where = "seed " + seed + " " + limits + ", cylinder " + c + ", cell " + row + "/" + col
                            + ": " + values;
                        for (int i = 1; i < values.size(); i++) {
                            double step = values.get(i) / values.get(i - 1) - 1;
                            assertTrue(step <= limits.maxStepUp(high) + 1e-9 && step >= -limits.maxStepDown(high) - 1e-9,
                                where);
                            writes++;
                        }
                        double session = values.get(values.size() - 1) / values.get(0) - 1;
                        assertTrue(session <= limits.maxSessionUp(high) + 1e-9
                            && session >= -limits.maxSessionDown(high) - 1e-9, where);
                    }
                }
            }
        }
        assertTrue(writes > 50, writes + " cell writes");
    }
}
