package com.rusefi.autotune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.rusefi.autotune.AutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_autotune_done_within] The error band, "Leave alone within ± X % AFR error": a cell that reads closer to its
 * target than this is not corrected and shows as done. Its default, the value stored before the default changed, its
 * name on every screen, what it means in AFR or lambda at the target under the engine, and that it can change while
 * live tuning runs, taking effect at once.
 */
class LeaveAloneBandTest {
    private static final boolean METRIC = true;
    private static final int LIGHT_ROW = 2;
    private static final int COL = 2;

    @Test
    void theDefaultIsTwoPercentAndTheSmallestWrittenStepStaysTheDeadband() {
        assertEquals(2, Limits.DEFAULT_DONE_WITHIN_PERCENT, 0);
        assertEquals(2, Limits.DEFAULTS.doneWithinPercent, 0);
        assertEquals(0.005, Autotune.DEADBAND, 0, "the smallest step written and the high-load lean rule stay");
    }

    @Test
    void aStoredOldDefaultReadsAsTheNewDefaultAndAValueTheOperatorChoseStays() {
        assertEquals(2, Limits.load(key -> null).doneWithinPercent, 0, "nothing stored");

        // Saved by an earlier build: every save wrote the band, the old default 0.5 included, without a marker.
        Map<String, String> old = new java.util.HashMap<>();
        AutotuneTestModel.TEST_LIMITS.save(old::put);
        old.remove(Limits.DONE_WITHIN_MARKER_KEY);
        old.put(Limits.DONE_WITHIN_KEY, "0.5");
        assertEquals(2, Limits.load(old::get).doneWithinPercent, 0, "the old default without the marker");
        assertEquals(5, Limits.load(old::get).percent(Limits.Setting.STEP), 0, "the other limits stay");

        Map<String, String> chosen = new java.util.HashMap<>();
        chosen.put(Limits.DONE_WITHIN_KEY, "1.5");
        assertEquals(1.5, Limits.load(chosen::get).doneWithinPercent, 0, "another value is the operator's own");

        // Today's save writes the marker: 0.5 chosen now stays 0.5.
        Map<String, String> saved = new java.util.HashMap<>();
        Limits.DEFAULTS.withDoneWithin(0.5).save(saved::put);
        assertNotNull(saved.get(Limits.DONE_WITHIN_MARKER_KEY));
        assertEquals(0.5, Limits.load(saved::get).doneWithinPercent, 0);
        Limits.DEFAULTS.save(saved::put);
        assertEquals(Limits.DEFAULTS, Limits.load(saved::get));
    }

    @Test
    void aBandChangedWhileLiveTuningRunsCountsAtOnceForTheTableAndTheSession() throws IniParsingException {
        IniFileModel ini = AutotuneTestModel.ini();
        Autotune tune = AutotuneTestModel.withTestLimits(new Autotune(ini, AutotuneTestModel.image(METRIC),
            ini.getVeAnalyzeMaps().get(0)));
        Map<String, Double> point = frame(METRIC, 3000, 70, 1.02, 1.02);
        for (int i = 0; i < 2 * AutotuneTestModel.FULL_FRAMES; i++) {
            assertTrue(tune.sample(point, true, Autotune.NOMINAL_FRAME_SECONDS));
        }
        // The session's limits are the ones at Start: 0.5 %.
        assertEquals(CellProposal.Status.UPDATED, tune.proposal(LIGHT_ROW, COL, 0, false, false,
            AutotuneTestModel.TEST_LIMITS).status);
        tune.setBandInForce(3);
        CellProposal cell = tune.proposal(LIGHT_ROW, COL, 0, false, false, AutotuneTestModel.TEST_LIMITS);
        assertEquals(CellProposal.Status.WITHIN_DEADBAND, cell.status, "2 % lean inside the band now in force");
        assertEquals(cell.oldVe, cell.newVe, 0);
        assertEquals(0.03, tune.doneWithin(LIGHT_ROW, 0.02, AutotuneTestModel.TEST_LIMITS), 1e-12);
        assertEquals(Autotune.DEADBAND, tune.doneWithin(3, 0.02, AutotuneTestModel.TEST_LIMITS), 1e-12,
            "a lean reading at high load keeps the deadband");
    }

}
