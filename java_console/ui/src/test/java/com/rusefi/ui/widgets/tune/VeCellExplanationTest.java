package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession;
import com.rusefi.autotune.Limits;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import static com.rusefi.autotune.AutotuneTestModel.*;
import static org.junit.jupiter.api.Assertions.*;

/** Checks how cell evidence, clipping, locks and limits translate into operator guidance. */
class VeCellExplanationTest {
    @Test
    void reversionNotesDistinguishLearnedReadingsFromFuelAlreadyAdded() {
        assertEquals("", VeCellExplanation.reversionNote(0, 0));
        assertTrue(VeCellExplanation.reversionNote(.25, 0).contains("25% of readings"));
        assertTrue(VeCellExplanation.reversionNote(0, 15).contains("+15.0% fuel"));
    }

    @Test
    void clippedErrorsShowBoundsInsteadOfExactMeasurements() throws IniParsingException {
        AutotuneSession session = new AutotuneSession(ini(), image(true));
        for (int i = 0; i < 250; i++) {
            session.add(i * .04, frame(true, 2000, 50, .60, 1.60), true);
        }
        AutotuneSession.Result result = session.snapshot();
        VeTableView view = new VeTableView(result.tables.get(0), () -> {});
        view.mode = VeTableCells.View.ERROR;
        AutotuneSession.Cell rich = result.tables.get(0).cell(1, 1);
        AutotuneSession.Cell lean = result.tables.get(1).cell(1, 1);
        assertTrue(rich.errorAtEdge && lean.errorAtEdge);
        assertEquals("<-30.0%", view.text(rich));
        assertEquals(">+45.0%", view.text(lean));
        assertTrue(VeCellExplanation.measurement(rich).contains("more than 30.0% rich"));
        assertTrue(VeCellExplanation.measurement(lean).contains("more than 45.0% lean"));
    }

    @Test
    void limitAdviceUsesMeasuredDirectionAndFlagsClippedReadings() {
        assertEquals("Session limit, still 12 % lean - Stop, then Start", VeCellExplanation.limitLine(12.1, false, true));
        assertEquals("Session limit, still 3.2 % rich - Stop, then Start", VeCellExplanation.limitLine(-3.2, false, true));
        assertTrue(VeCellExplanation.limitLine(45, true, true).contains("more than 45 % lean"));
        assertFalse(VeCellExplanation.limitLine(12, false, false).contains("then Start"));
        assertTrue(VeCellExplanation.limitAdvice(12).contains("exhaust leak"));
        assertFalse(VeCellExplanation.limitAdvice(-10).contains("exhaust leak"));
        for (double error : new double[]{Double.NaN, .049, -.049}) {
            assertTrue(Double.isNaN(VeCellExplanation.remaining(error)));
            assertEquals("Session limit - Stop, then Start", VeCellExplanation.limitLine(error, false, true));
            assertEquals(VeSessionResult.CHECK_ENGINE_AND_WIDEBAND, VeCellExplanation.limitAdvice(error));
        }
    }

    @Test
    void classificationUsesDoneAndLockBeforeTableExclusions() throws IniParsingException {
        AutotuneSession session = new AutotuneSession(ini(), image(true));
        AutotuneSession.Cell blank = session.snapshot().tables.get(0).cell(1, 1);
        assertEquals(VeCellNeed.NONE, VeCellNeed.of(blank, false, false, false));
        assertEquals(VeCellNeed.MONITOR, VeCellNeed.of(blank, false, true, true));
        assertEquals(VeCellNeed.UNAVAILABLE, VeCellNeed.of(blank, true, true, true));
        for (int i = 0; i < 250; i++) {
            session.add(i * .04, frame(true, 2000, 50, 1, 1), true);
        }
        assertEquals(VeCellNeed.DONE, VeCellNeed.of(session.snapshot().tables.get(0).cell(1, 1), true, true, true));
        session.setLocked(0, 1, 1, true);
        assertEquals(VeCellNeed.LOCKED, VeCellNeed.of(session.snapshot().tables.get(0).cell(1, 1), true, true, true));
    }

    @Test
    void progressNeverRoundsUpToTheHoldThreshold() {
        assertEquals(99, VeCellExplanation.percent(.9999999));
        assertEquals(100, VeCellExplanation.percent(1));
        assertEquals(100, VeCellExplanation.percent(1.2));
    }

    @Test
    void zeroHighLoadLeanerLimitIsVisibleOnTheTargetAndInTheGrid() throws IniParsingException {
        AutotuneSession session = new AutotuneSession(ini(), image(true));
        Limits limits = Limits.DEFAULTS.preview(5, 0, 5, 2, false, Limits.DEFAULTS.lugRpm, Limits.DEFAULTS.lugKpa);
        session.setLimits(session.withHighLoadStart(limits, 80), false);
        AutotuneSession.Cell blank = session.snapshot().tables.get(0).cell(3, 2);
        assertEquals("No accepted samples", VeCellExplanation.reason(blank));
        assertTrue(VeCellExplanation.guidance(blank, false).contains("sample filters"));
        assertTrue(VeCellExplanation.evidence(blank).contains("Evidence 0%"));
        for (int i = 0; i < 250; i++) {
            session.add(i * .04, frame(true, 3000, 90, .88, 1.1), true);
        }
        AutotuneSession.Cell rich = session.snapshot().tables.get(0).cell(3, 2);
        assertTrue(rich.proposal.needPercent < 0);
        assertEquals("High-load limit prevents fuel removal", VeCellExplanation.reason(rich));
        assertTrue(VeCellExplanation.guidance(rich, true).contains("More samples alone"));
        assertEquals(VeCellExplanation.reason(rich), VeCellExplanation.detail(rich));
        assertEquals(VeCellNeed.STILL_OFF, VeCellNeed.of(rich, false, false, true));
        assertFalse(VeCellExplanation.blocked(session.snapshot().tables.get(1).cell(3, 2)));
    }
}
