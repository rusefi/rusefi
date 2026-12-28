package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.rusefi.autotune.AutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_autotune_done_within] The leave-alone band, at which a cell counts as done: judged on the full measured need,
 * never wider than the deadband for a lean reading at high load, saved with the limits and open while live tuning runs.
 */
class DoneWithinTest {
    private static final boolean METRIC = true;
    private static final double FRAME = Autotune.NOMINAL_FRAME_SECONDS;
    /** Rows of the test table: 30, 50, 70 and 90 kPa; only 90 kPa is high load by default. */
    private static final int LIGHT_ROW = 1;
    private static final int HIGH_ROW = 3;
    private static final int COL = 1;
    private static final double[] LOADS = {30, 50, 70, 90};

    private static Autotune rear(Limits limits) throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        ConfigurationImage image = AutotuneTestModel.image(METRIC);
        Autotune tune = AutotuneTestModel.withTestLimits(new Autotune(ini, image, ini.getVeAnalyzeMaps().get(0)));
        tune.setLimits(limits);
        return tune;
    }

    private static void feed(Autotune tune, int row, double lambda, int frames) {
        Map<String, Double> point = frame(METRIC, 2000, LOADS[row], lambda, lambda);
        for (int i = 0; i < frames; i++) {
            assertTrue(tune.sample(point, true, FRAME));
        }
    }

    private static Limits within(double percent) {
        return AutotuneTestModel.TEST_LIMITS.withDoneWithin(percent);
    }

    @Test
    void theOldLimitsBandIsTheDeadbandAndTheLimitsLineAlwaysNamesTheBand() {
        assertEquals(Autotune.DEADBAND, AutotuneTestModel.TEST_LIMITS.doneWithin(), 1e-12);
        assertEquals("; leave alone within ± 0.5 % AFR error", AutotuneTestModel.TEST_LIMITS.doneWithinText(),
            "the limits line names it always");
        assertEquals("; leave alone within ± 2.5 % AFR error", within(2.5).doneWithinText());
    }

    @Test
    void aWiderToleranceMarksMoreCellsDoneAndWritesNothingInsideIt() throws IniParsingException {
        for (double lambda : new double[]{1.02, 0.98, 1.029, 0.971}) {
            Autotune normal = rear(AutotuneTestModel.TEST_LIMITS);
            feed(normal, LIGHT_ROW, lambda, AutotuneTestModel.FULL_FRAMES);
            assertEquals(CellProposal.Status.UPDATED, normal.proposal(LIGHT_ROW, COL).status, "default: " + lambda);

            Autotune rough = rear(within(3));
            feed(rough, LIGHT_ROW, lambda, AutotuneTestModel.FULL_FRAMES);
            CellProposal cell = rough.proposal(LIGHT_ROW, COL);
            assertEquals(CellProposal.Status.WITHIN_DEADBAND, cell.status, "3 %: " + lambda);
            assertEquals(cell.oldVe, cell.newVe, 0, "nothing written inside the tolerance");
            assertFalse(cell.learned());
            assertFalse(rough.ready());
        }
        // Outside the tolerance it changes as by default.
        Autotune rough = rear(within(3));
        feed(rough, LIGHT_ROW, 1.04, AutotuneTestModel.FULL_FRAMES);
        assertEquals(CellProposal.Status.UPDATED, rough.proposal(LIGHT_ROW, COL).status);
        assertEquals(52.0, rough.proposal(LIGHT_ROW, COL).newVe, 1e-9);
    }

    @Test
    void littleDataIsNotDoneWhileTheFullNeedIsOutsideTheTolerance() throws IniParsingException {
        // 2 % lean with 5 frames: the blended step is 0.4 %, too small to write, but the cell needs 2 %.
        Autotune tune = rear(AutotuneTestModel.TEST_LIMITS);
        feed(tune, LIGHT_ROW, 1.02, (int) Autotune.MIN_WEIGHT);
        CellProposal cell = tune.proposal(LIGHT_ROW, COL);
        assertEquals(0.4, cell.wantedPercent, 1e-9);
        assertEquals(CellProposal.Status.LOW_DATA, cell.status, "collecting, not done");
        assertEquals(cell.oldVe, cell.newVe, 0);
        feed(tune, LIGHT_ROW, 1.02, AutotuneTestModel.FULL_FRAMES);
        assertEquals(CellProposal.Status.UPDATED, tune.proposal(LIGHT_ROW, COL).status, "full data changes it");

        // With 3 %: 4 % lean on 5 frames blends to a 2 % step (5 of the 10 readings at which a need from 3 % gets all of
        // it), inside the tolerance, but the need is outside it.
        Autotune rough = rear(within(3));
        feed(rough, LIGHT_ROW, 1.04, (int) Autotune.MIN_WEIGHT);
        CellProposal far = rough.proposal(LIGHT_ROW, COL);
        assertEquals(2, far.wantedPercent, 1e-9);
        assertEquals(CellProposal.Status.UPDATED, far.status, "never done while 4 % off");
        assertEquals(51.0, far.newVe, 1e-9);
    }

    @Test
    void aLeanHighLoadCellIsDoneOnlyWithinTheDeadband() throws IniParsingException {
        Autotune lean = rear(within(5));
        feed(lean, HIGH_ROW, 1.02, AutotuneTestModel.FULL_FRAMES);
        CellProposal cell = lean.proposal(HIGH_ROW, COL);
        assertEquals(CellProposal.Status.UPDATED, cell.status, "lean at high load gets its fuel");
        assertTrue(cell.newVe > cell.oldVe);
        assertEquals(Autotune.DEADBAND, lean.doneWithin(HIGH_ROW, 0.02, within(5)), 1e-12);
        assertEquals(0.05, lean.doneWithin(HIGH_ROW, -0.02, within(5)), 1e-12);
        assertEquals(0.05, lean.doneWithin(LIGHT_ROW, 0.02, within(5)), 1e-12);
        // A smaller tolerance than the deadband holds for lean too.
        assertEquals(0.003, lean.doneWithin(HIGH_ROW, 0.02, within(0.3)), 1e-12);

        // Inside the deadband it is done, and says so with the tolerance it was judged by.
        Autotune close = rear(within(5));
        feed(close, HIGH_ROW, 1.004, AutotuneTestModel.FULL_FRAMES);
        assertEquals(CellProposal.Status.WITHIN_DEADBAND, close.proposal(HIGH_ROW, COL).status);

        // Raising where high load starts does not widen it: lean readings are warned of from the default rows.
        Limits raised = within(5).withHighLoadKpa(95);
        Autotune moved = rear(raised);
        assertFalse(moved.highLoadRows(raised)[HIGH_ROW]);
        feed(moved, HIGH_ROW, 1.02, AutotuneTestModel.FULL_FRAMES);
        assertEquals(CellProposal.Status.UPDATED, moved.proposal(HIGH_ROW, COL).status);
    }

    @Test
    void aRichHighLoadCellIsDoneWithinTheSetting() throws IniParsingException {
        Autotune rich = rear(within(3));
        feed(rich, HIGH_ROW, 0.98, AutotuneTestModel.FULL_FRAMES);
        CellProposal cell = rich.proposal(HIGH_ROW, COL);
        assertEquals(CellProposal.Status.WITHIN_DEADBAND, cell.status);
        assertEquals(cell.oldVe, cell.newVe, 0);
        Autotune normal = rear(AutotuneTestModel.TEST_LIMITS);
        feed(normal, HIGH_ROW, 0.98, AutotuneTestModel.FULL_FRAMES);
        assertTrue(normal.proposal(HIGH_ROW, COL).newVe < normal.proposal(HIGH_ROW, COL).oldVe, "default takes out");
    }

    @Test
    void aRichHighLoadCellBetweenATightToleranceAndTheDeadbandWithNoLeanerLimitIsLimitedNotCollecting()
        throws IniParsingException {
        // Done within 0.3 %, no leaner change at high load, 0.4 % rich with full data.
        Limits limits = within(0.3).withPercents(new double[]{5, 0, 15, 0, 15, 30});
        Autotune tune = rear(limits);
        feed(tune, HIGH_ROW, 0.996, 4 * AutotuneTestModel.FULL_FRAMES);
        CellProposal cell = tune.proposal(HIGH_ROW, COL);
        assertEquals(CellProposal.Status.LIMITED, cell.status, "it has all its data and can never be written");
        assertEquals(cell.oldVe, cell.newVe, 0);
        assertFalse(cell.learned());
        // With the default tolerance the same cell is done.
        Limits normal = AutotuneTestModel.TEST_LIMITS.withPercents(new double[]{5, 0, 15, 0, 15, 30});
        Autotune done = rear(normal);
        feed(done, HIGH_ROW, 0.996, 4 * AutotuneTestModel.FULL_FRAMES);
        assertEquals(CellProposal.Status.WITHIN_DEADBAND, done.proposal(HIGH_ROW, COL).status);
        // Little data on the same cell is still collecting: the blended step is below the tolerance.
        Autotune little = rear(limits);
        feed(little, HIGH_ROW, 0.996, (int) Autotune.MIN_WEIGHT);
        assertEquals(CellProposal.Status.LOW_DATA, little.proposal(HIGH_ROW, COL).status);
    }

    @Test
    void liveTuningWritesNothingInsideTheToleranceButStillAddsFuelForALeanHighLoadCell() throws IniParsingException {
        LiveDyno inside = new LiveDyno(11, (c, rpm, load) -> load >= 85 ? 0.98 : 1.02, 0.3);
        inside.limit(within(3));
        inside.run(LiveDyno.hold(1, 2), 2);
        inside.startLive();
        inside.run(LiveDyno.hold(1, 2), 20);
        inside.run(LiveDyno.hold(3, 2), 20);
        for (int c = 0; c < 2; c++) {
            assertEquals(1, inside.history()[c][1][2].size(), "2 % lean at light load is done within 3 %");
            assertEquals(1, inside.history()[c][3][2].size(), "2 % rich at high load is done within 3 %");
        }

        LiveDyno lean = new LiveDyno(12, (c, rpm, load) -> 1.02, 0.3);
        lean.limit(within(3));
        lean.run(LiveDyno.hold(3, 2), 2);
        lean.startLive();
        lean.run(LiveDyno.hold(3, 2), 20);
        for (int c = 0; c < 2; c++) {
            assertTrue(lean.history()[c][3][2].size() > 1, "2 % lean at high load gets its fuel");
            assertTrue(lean.session.fuelChange(c, 3, 2) > 0.015, "cylinder " + c);
        }
    }

    @Test
    void theSettingSurvivesASaveAndADamagedValueIsItsDefault() {
        Map<String, String> node = new java.util.HashMap<>();
        assertEquals(Limits.DEFAULT_DONE_WITHIN_PERCENT, Limits.load(node::get).doneWithinPercent, 0);
        Limits mine = within(2.5).withHighLoadKpa(80);
        mine.save(node::put);
        assertEquals(mine, Limits.load(node::get));
        assertEquals(2.5, Limits.load(node::get).doneWithinPercent, 0);
        assertNotEquals(AutotuneTestModel.TEST_LIMITS, within(2.5));

        for (String damaged : new String[]{"two", "9", "0.1", "NaN"}) {
            node.put(Limits.DONE_WITHIN_KEY, damaged);
            Limits read = Limits.load(node::get);
            assertEquals(Limits.DEFAULT_DONE_WITHIN_PERCENT, read.doneWithinPercent, 0, damaged);
            assertEquals(80, read.highLoadKpa, 0, "the other limits stay");
        }
        assertNull(Limits.doneWithinProblem(0.2));
        assertNull(Limits.doneWithinProblem(5));
        assertEquals("Enter 0.2 to 5 %.", Limits.doneWithinProblem(5.5));
        assertEquals("Enter a number, such as 0,5 or 2.", Limits.doneWithinProblem(Double.NaN));
    }

}
