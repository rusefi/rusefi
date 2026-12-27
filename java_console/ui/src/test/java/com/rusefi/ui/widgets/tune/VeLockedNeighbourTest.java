package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;
import java.util.Random;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/** Free cells around locked ones while the engine sits mostly on the locked cells. */
class VeLockedNeighbourTest {
    private static final double[] IDLE_RPM = {900, 1000, 1050, 1125, 1250};
    private static final double[] IDLE_KPA = {38, 40, 42, 48};
    /** What the simulated engine needs over what the start tune gives, everywhere: 13.5 % too rich. */
    private static final double NEED = 0.865;
    private static final double IDLE_SECONDS = 270;
    private static final long SEED = 1;

    /** 1000 to 1125 rpm at 40 and 42 kPa. */
    private static boolean lockedIdleCell(int row, int col) {
        return row >= 1 && row <= 2 && col >= 1 && col <= 3;
    }

    /**
     * An idle around 1059 rpm and 40.7 kPa: a damped slow swing of about 6 s that load and RPM share with opposite
     * sign, and a fast jitter on top. Fixed for a seed.
     */
    private static VeLiveDyno.Scenario idleWander(long seed, double seconds) {
        double step = 0.005;
        double angle = 2 * Math.PI / 6 * step;
        double keptSlow = Math.exp(-step / 2.5);
        double newSlow = Math.sqrt(1 - keptSlow * keptSlow);
        double keptFast = Math.exp(-step / 0.05);
        double newFast = Math.sqrt(1 - keptFast * keptFast);
        Random random = new Random(seed * 31 + 7);
        int count = (int) (seconds / step) + 10;
        double[] rpm = new double[count];
        double[] load = new double[count];
        // Two swings, each a point that turns and fades: the shared one, and one for the load alone.
        double[][] swing = {{random.nextGaussian(), random.nextGaussian()},
            {random.nextGaussian(), random.nextGaussian()}};
        double fastRpm = 0;
        double fastLoad = 0;
        for (int i = 0; i < count; i++) {
            for (double[] s : swing) {
                double x = keptSlow * (s[0] * Math.cos(angle) - s[1] * Math.sin(angle)) + newSlow * random.nextGaussian();
                double y = keptSlow * (s[0] * Math.sin(angle) + s[1] * Math.cos(angle)) + newSlow * random.nextGaussian();
                s[0] = x;
                s[1] = y;
            }
            fastRpm = keptFast * fastRpm + newFast * random.nextGaussian();
            fastLoad = keptFast * fastLoad + newFast * random.nextGaussian();
            rpm[i] = 1059 + 32 * swing[0][0] + 27 * fastRpm;
            load[i] = 40.7 - 0.5 * (0.8 * swing[0][0] + 0.6 * swing[1][0]) + 0.48 * fastLoad;
        }
        return time -> {
            int i = Math.min(count - 1, (int) (time / step));
            return new double[]{rpm[i], load[i], 5, 0};
        };
    }

    /** One session at the idle with the six idle cells locked in both tables, as it stands at the end. */
    private static VeLiveDyno idleDyno(long seed) throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> NEED, 0.3, false, IDLE_RPM, IDLE_KPA);
        dyno.pollHz = 25;
        dyno.ecuNoise = new double[][]{{0.045, 0}, {0.028, 0.18}};
        dyno.limit(VeLimits.DEFAULTS.withPercents(new double[]{50, 50, 50, 50, 50, 50}).withDoneWithin(5));
        for (int c = 0; c < 2; c++) {
            for (int row = 0; row < IDLE_KPA.length; row++) {
                for (int col = 0; col < IDLE_RPM.length; col++) {
                    dyno.tunes.get(c).setLocked(row, col, lockedIdleCell(row, col));
                }
            }
        }
        VeLiveDyno.Scenario idle = idleWander(seed, IDLE_SECONDS + 11);
        dyno.run(idle, 6);
        dyno.startLive();
        dyno.run(idle, IDLE_SECONDS);
        return dyno;
    }

    /**
     * [tag:ve_locked_share] The engine idles on locked cells and is too rich everywhere. The locked cells cannot answer,
     * so the readings stay rich; the free cells around them do not pay for it with cut after cut, and nowhere at the
     * idle does the engine end up lean by more than the widebands' noise can make one correction miss (2 %).
     */
    @Test
    void aFreeCellBesideLockedIdleCellsWhileTheEngineReadsRich() throws IniParsingException {
        VeLiveDyno dyno = idleDyno(SEED);
        double lowest = 1;
        for (int c = 0; c < 2; c++) {
            for (int row = 0; row < IDLE_KPA.length; row++) {
                for (int col = 0; col < IDLE_RPM.length; col++) {
                    double moved = dyno.tunes.get(c).ve.values[row][col]
                        / dyno.ecuVe(dyno.start, c, IDLE_RPM[col], IDLE_KPA[row]);
                    if (lockedIdleCell(row, col)) {
                        assertEquals(1, moved, 1e-12, "a locked cell keeps its VE");
                    } else {
                        lowest = Math.min(lowest, moved);
                    }
                }
            }
        }
        assertTrue(lowest > 0.80, "the lowest free cell ends at " + lowest + " of its start");
        VeLiveDyno.Scenario idle = idleWander(SEED, IDLE_SECONDS + 11);
        for (double time = 0; time < IDLE_SECONDS; time += 0.05) {
            double[] point = idle.at(time);
            for (int c = 0; c < 2; c++) {
                double over = dyno.pointError(c, point[0], point[1]);
                assertTrue(over > -0.02, "the need is passed at " + point[0] + " rpm, " + point[1] + " kPa: " + over);
            }
        }
    }

    /**
     * The engine runs on the free side of the lock, 850 to 920 rpm at 42 kPa: at least 75 % of every reading sits on
     * free cells, and the free cell right beside the locked ones is corrected to what the engine needs.
     */
    @Test
    void theEngineOnTheFreeSideStillCorrectsTheCellBesideTheLock() throws IniParsingException {
        double[] rpm = {800, 900, 1000, 1125, 1250};
        VeLiveDyno dyno = new VeLiveDyno(SEED, (c, x, y) -> NEED, 0.3, false, rpm, IDLE_KPA);
        dyno.limit(VeLimits.DEFAULTS.withPercents(new double[]{50, 50, 50, 50, 50, 50}).withDoneWithin(2));
        double[] start = new double[2];
        for (int c = 0; c < 2; c++) {
            for (int row = 1; row <= 2; row++) {
                for (int col = 2; col <= 3; col++) {
                    dyno.tunes.get(c).setLocked(row, col, true);
                }
            }
            start[c] = dyno.tunes.get(c).ve.values[2][1];
        }
        VeLiveDyno.Scenario side = t -> new double[]{885 + 35 * Math.sin(t / 3), 42, 5, 0};
        dyno.run(side, 6);
        dyno.startLive();
        dyno.run(side, 90);
        for (int c = 0; c < 2; c++) {
            assertEquals(NEED, dyno.tunes.get(c).ve.values[2][1] / start[c], 0.03, "900 rpm / 42 kPa, table " + c);
        }
    }

    // One table, one reading at a time: 2000 and 3000 rpm are its columns 1 and 2, 50 kPa its row 1.

    private static final double FRAME = VeAutotune.NOMINAL_FRAME_SECONDS;
    private static final int ROW = 1;
    /** 90 kPa, a warning row: flagged lean readings add fuel there. */
    private static final int HIGH_ROW = 3;
    private static final int FREE = 1;
    private static final int LOCKED = 2;
    private static final int READINGS = 20;

    private static VeAutotune table(int index) throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune tune = VeOldLimits.tune(new VeAutotune(ini, VeAutotuneTestModel.image(true),
            ini.getVeAnalyzeMaps().get(index)));
        tune.setLimits(VeOldLimits.LIMITS);
        return tune;
    }

    private static VeAutotune locked(int... cells) throws IniParsingException {
        VeAutotune tune = table(0);
        for (int i = 0; i < cells.length; i += 2) {
            tune.setLocked(cells[i], cells[i + 1], true);
        }
        return tune;
    }

    /** {@link #READINGS} readings at one point, the first at second {@code from}. */
    private static void read(VeAutotune tune, double rpm, double load, double lambda, boolean flagged, double from) {
        Map<String, Double> at = frame(true, rpm, load, lambda, lambda);
        for (int i = 0; i < READINGS; i++) {
            tune.learn(at, lambda, lambda, null, null, flagged, true, FRAME, from + i * FRAME);
        }
    }

    /** Everything the table holds of a cell, apart from its lock. */
    private static String data(VeAutotune tune, int row, int col) {
        StringBuilder text = new StringBuilder();
        for (VeCellStatistics stats : Arrays.asList(tune.stats, tune.leanStats)) {
            VeCellStatistics.Summary data = stats.summary(row, col);
            text.append(Arrays.toString(new double[]{data.factor, data.median, data.mad, data.spread, data.weight,
                data.outlierWeight, data.weightAll, data.reversionWeight, data.flaggedWeight, data.seconds, data.time,
                data.hits, data.ownWeight})).append(' ');
        }
        return text.append(tune.lastData(row, col)).append(' ').append(tune.leanLastData(row, col)).append(' ')
            .append(tune.floorAppliedTrim(row, col)).toString();
    }

    /** The cell took this many readings of this weight as unused data and learned nothing from them. */
    private static void assertHeldBack(VeAutotune tune, int row, int col, double weightAll) {
        for (VeCellStatistics stats : Arrays.asList(tune.stats, tune.leanStats)) {
            VeCellStatistics.Summary data = stats.summary(row, col);
            assertEquals(0, data.weight, 0);
            assertEquals(0, data.seconds, 0);
            assertEquals(weightAll, data.weightAll, 1e-9, "the readings count as unused data");
            assertEquals(0, data.reversionWeight, 0, "not as exhaust reversion");
        }
        assertTrue(Double.isNaN(tune.lastData(row, col)));
        assertTrue(Double.isNaN(tune.leanLastData(row, col)));
        assertTrue(Double.isNaN(tune.floorAppliedTrim(row, col)));
        assertFalse(VeCockpit.changes(tune.proposal(row, col)));
    }

    /** [tag:ve_locked_share] The edge: more than a quarter on locked cells holds the free corners back. */
    @Test
    void onlyMoreThanAQuarterOnLockedCellsHoldsAReadingBack() throws IniParsingException {
        for (double rpm : new double[]{2000, 2100, 2240, 2250}) {
            VeAutotune tune = locked(ROW, LOCKED);
            VeAutotune open = table(0);
            read(tune, rpm, 50, 0.9, false, 0);
            read(open, rpm, 50, 0.9, false, 0);
            assertEquals(data(open, ROW, FREE), data(tune, ROW, FREE), "learned as without a lock at " + rpm);
            assertTrue(tune.proposal(ROW, FREE).takesOut(), "corrected at " + rpm);
        }
        for (double rpm : new double[]{2251, 2260, 2500, 2900}) {
            VeAutotune tune = locked(ROW, LOCKED);
            read(tune, rpm, 50, 0.9, false, 0);
            assertHeldBack(tune, ROW, FREE, READINGS * (3000 - rpm) / 1000);
        }
    }

    /** The shares of several locked corners add up. */
    @Test
    void theSharesOfAllLockedCornersCount() throws IniParsingException {
        // 2500 rpm, 60 kPa: a quarter on each of the four cells.
        VeAutotune one = locked(ROW, LOCKED);
        VeAutotune open = table(0);
        read(one, 2500, 60, 0.9, false, 0);
        read(open, 2500, 60, 0.9, false, 0);
        VeAutotune two = locked(ROW, LOCKED, ROW + 1, LOCKED);
        read(two, 2500, 60, 0.9, false, 0);
        for (int row = ROW; row <= ROW + 1; row++) {
            assertEquals(data(open, row, FREE), data(one, row, FREE));
            assertHeldBack(two, row, FREE, READINGS * 0.25);
        }
        assertEquals(data(open, ROW + 1, LOCKED), data(one, ROW + 1, LOCKED));
    }

    /** Lean readings are held back like rich ones, also flagged ones that otherwise add fuel in the warning rows. */
    @Test
    void aLeanReadingMostlyOnLockedCellsAddsNoFuelBesideThem() throws IniParsingException {
        for (int row : new int[]{ROW, HIGH_ROW}) {
            double load = VeAutotuneTestModel.LOAD_BINS_KPA[row];
            for (boolean flagged : new boolean[]{false, true}) {
                VeAutotune open = table(0);
                read(open, 2500, load, 1.1, flagged, 0);
                assertTrue(VeAutotune.addsFuel(open.proposal(row, FREE)), "without a lock it adds fuel");
                VeAutotune tune = locked(row, LOCKED);
                read(tune, 2500, load, 1.1, flagged, 0);
                // A reading in a high-load row counts the time it covers: 0.1 s are 2.5 samples.
                assertHeldBack(tune, row, FREE, READINGS * 0.5 * (row == HIGH_ROW ? 2.5 : 1));
                assertEquals(data(open, row, LOCKED), data(tune, row, LOCKED), "the locked cell collects as ever");
            }
        }
    }

    @Test
    void theLockedCellCollectsAndShowsWhatItDoesWithoutTheRule() throws IniParsingException {
        VeAutotune tune = locked(ROW, LOCKED);
        VeAutotune open = table(0);
        read(tune, 2700, 50, 0.9, false, 0);
        read(open, 2700, 50, 0.9, false, 0);
        assertEquals(data(open, ROW, LOCKED), data(tune, ROW, LOCKED));
        assertEquals(READINGS * 0.7, tune.stats.summary(ROW, LOCKED).weight, 1e-9);
        VeCellProposal cell = tune.proposal(ROW, LOCKED);
        assertEquals(VeCellProposal.Status.LOCKED, cell.status);
        assertEquals(tune.ve.values[ROW][LOCKED], cell.newVe, 0);
        assertTrue(VeTestCells.of(VeOldLimits.LIMITS, tune).sentence(0, ROW, LOCKED).startsWith("Locked: "));
    }

    @Test
    void aLockInOneTableChangesNothingInTheOther() throws IniParsingException {
        VeAutotune rear = locked(ROW, LOCKED);
        VeAutotune front = table(1);
        VeAutotune alone = table(1);
        for (VeAutotune tune : Arrays.asList(rear, front, alone)) {
            read(tune, 2700, 50, 0.9, false, 0);
        }
        assertHeldBack(rear, ROW, FREE, READINGS * 0.3);
        assertEquals(data(alone, ROW, FREE), data(front, ROW, FREE));
        assertTrue(front.stats.summary(ROW, FREE).weight > 0);
    }

    @Test
    void lockingMidSessionKeepsTheDataAndUnlockingLearnsAgainAtOnce() throws IniParsingException {
        VeAutotune tune = table(0);
        read(tune, 2500, 50, 0.9, false, 0);
        VeCellStatistics.Summary before = tune.stats.summary(ROW, FREE);
        double newest = tune.lastData(ROW, FREE);
        VeCellProposal offered = tune.proposal(ROW, FREE);
        assertTrue(offered.takesOut());

        tune.setLocked(ROW, LOCKED, true);
        read(tune, 2500, 50, 0.8, false, 10);
        VeCellStatistics.Summary held = tune.stats.summary(ROW, FREE);
        assertEquals(before.weight, held.weight, 0, "the data it has stays");
        assertEquals(before.factor, held.factor, 0);
        assertEquals(newest, tune.lastData(ROW, FREE), 0);
        assertEquals(offered.newVe, tune.proposal(ROW, FREE).newVe, 0);

        tune.setLocked(ROW, LOCKED, false);
        Map<String, Double> at = frame(true, 2500, 50, 0.9, 0.9);
        assertTrue(tune.learn(at, 0.9, 0.9, null, null, false, true, FRAME, 20));
        assertEquals(before.weight + 0.5, tune.stats.summary(ROW, FREE).weight, 1e-9, "the next reading counts");
        assertEquals(20, tune.lastData(ROW, FREE), 0);
    }

    /** Without a lock every one of the four cells learns each reading by its interpolation weight. */
    @Test
    void withNothingLockedAllFourCellsLearn() throws IniParsingException {
        // 2400 rpm is 0.6 / 0.4 between its columns, 55 kPa 0.75 / 0.25 between its rows.
        double[][] share = {{0.45, 0.30}, {0.15, 0.10}};
        VeAutotune tune = table(0);
        // A lock that no reading touches changes nothing either.
        VeAutotune elsewhere = locked(0, 4);
        read(tune, 2400, 55, 0.9, false, 0);
        read(elsewhere, 2400, 55, 0.9, false, 0);
        for (int dy = 0; dy < 2; dy++) {
            for (int dx = 0; dx < 2; dx++) {
                VeCellStatistics.Summary data = tune.stats.summary(ROW + dy, FREE + dx);
                assertEquals(READINGS * share[dy][dx], data.weight, 1e-9);
                assertEquals(data.weight, data.weightAll, 1e-9, "nothing is held back");
                assertEquals(0.9, data.factor, 1e-3);
                assertEquals(data(tune, ROW + dy, FREE + dx), data(elsewhere, ROW + dy, FREE + dx));
            }
        }
    }

    private static void assertReversionSeconds(double learned, double setAside, VeAutotune tune, String scene) {
        assertEquals(learned, tune.reversionLearnedSeconds, 1e-9, scene + ": seconds learned all the same");
        assertEquals(setAside, tune.rejectSeconds[VeRejectReason.REVERSION.ordinal()], 1e-9,
            scene + ": seconds set aside for reversion");
    }

    /**
     * [tag:ve_locked_share] 2 s of flagged lean readings, half of each on locked cells. The half the lock holds back
     * counts neither as learned all the same nor as set aside for reversion; the locked half counts as ever.
     */
    @Test
    void theReversionSecondsLeaveOutWhatTheLockHoldsBackOfAFlaggedLeanReading() throws IniParsingException {
        VeAutotune inWarningRow = locked(HIGH_ROW, LOCKED);
        read(inWarningRow, 2500, 90, 1.1, true, 0);
        assertHeldBack(inWarningRow, HIGH_ROW, FREE, READINGS * 0.5 * 2.5);
        assertReversionSeconds(1, 0, inWarningRow, "90 kPa");

        VeAutotune straddling = locked(HIGH_ROW - 1, LOCKED, HIGH_ROW, LOCKED);
        read(straddling, 2500, 80, 1.1, true, 0);
        assertHeldBack(straddling, HIGH_ROW, FREE, READINGS * 0.25 * 2.5);
        assertReversionSeconds(0.5, 0, straddling, "80 kPa");
    }

    /** [tag:ve_locked_share] A flagged rich reading is set aside for reversion only on the locked cells. */
    @Test
    void theReversionSecondsLeaveOutWhatTheLockHoldsBackOfAFlaggedRichReading() throws IniParsingException {
        VeAutotune inWarningRow = locked(HIGH_ROW, LOCKED);
        read(inWarningRow, 2500, 90, 0.9, true, 0);
        assertReversionSeconds(0, 1, inWarningRow, "90 kPa");

        VeAutotune straddling = locked(HIGH_ROW - 1, LOCKED, HIGH_ROW, LOCKED);
        read(straddling, 2500, 80, 0.9, true, 0);
        assertReversionSeconds(0, 0.5, straddling, "80 kPa");
    }

    /** A lock that holds nothing back changes no second, nor does it for a reading rejected for another reason. */
    @Test
    void theReversionSecondsAreAsEverWhereTheLockHoldsNothingBack() throws IniParsingException {
        // 2250 rpm: a quarter of the reading sits on the locked column.
        for (VeAutotune tune : new VeAutotune[]{table(0), locked(HIGH_ROW - 1, LOCKED, HIGH_ROW, LOCKED)}) {
            read(tune, 2250, 90, 1.1, true, 0);
            assertReversionSeconds(2, 0, tune, "lean at 90 kPa");
            read(tune, 2250, 80, 1.1, true, 10);
            assertReversionSeconds(3, 0, tune, "and lean at 80 kPa");
            read(tune, 2250, 90, 0.9, true, 20);
            assertReversionSeconds(3, 2, tune, "and rich at 90 kPa");
            read(tune, 2250, 80, 0.9, true, 30);
            assertReversionSeconds(3, 3, tune, "and rich at 80 kPa");
        }
        VeAutotune tune = locked(HIGH_ROW, LOCKED);
        Map<String, Double> at = frame(true, 2500, 90, 1.1, 1.1);
        for (int i = 0; i < READINGS; i++) {
            assertFalse(tune.learn(at, 1.1, 1.1, VeRejectReason.TRANSIENT, null, true, true, FRAME, i * FRAME));
        }
        assertReversionSeconds(0, 0, tune, "unsteady");
        assertEquals(2, tune.rejectSeconds[VeRejectReason.TRANSIENT.ordinal()], 1e-9);
    }
}
