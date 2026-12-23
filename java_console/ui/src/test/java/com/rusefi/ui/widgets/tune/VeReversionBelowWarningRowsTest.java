package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_reversion_below_warning_rows] Below the warning rows the exhaust reversion flag holds nothing back: a flagged
 * reading is learned like any other, in both directions. In the warning rows nothing changes.
 */
class VeReversionBelowWarningRowsTest {
    private static final boolean METRIC = true;
    private static final double FRAME = VeAutotune.NOMINAL_FRAME_SECONDS;
    /** 50 kPa, below the warning rows. */
    private static final int LOW_ROW = 1;
    /** 70 kPa, the row right below the warning rows. */
    private static final int BELOW_ROW = 2;
    /** 90 kPa, the test tables' warning row. */
    private static final int HIGH_ROW = 3;
    /** 3000 rpm. */
    private static final int COLUMN = 2;

    private static VeAutotune rear() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        VeAutotune tune = VeOldLimits.tune(new VeAutotune(ini, VeAutotuneTestModel.image(METRIC),
            ini.getVeAnalyzeMaps().get(0)));
        tune.setLimits(VeOldLimits.LIMITS);
        return tune;
    }

    private static void learn(VeAutotune tune, double rpm, double load, double lambda, int count, boolean flagged) {
        Map<String, Double> f = frame(METRIC, rpm, load, lambda, lambda);
        for (int i = 0; i < count; i++) {
            tune.learn(f, f.get("veAnalyzeAfrLambda1"), f.get("lambdaValue"), null, null, flagged, true, FRAME);
        }
    }

    private static double reversionSeconds(VeAutotune tune) {
        return tune.rejectSeconds[VeRejectReason.REVERSION.ordinal()];
    }

    @Test
    void aRichCellBelowTheWarningRowsWithFlaggedReadingsIsLeaned() throws IniParsingException {
        VeAutotune tune = rear();
        learn(tune, 3000, 50, 0.95, 10, true);
        learn(tune, 3000, 50, 0.95, 10, false);
        VeCellProposal cell = tune.proposal(LOW_ROW, COLUMN);
        assertNotEquals(VeCellProposal.Status.REVERSION_HELD, cell.status);
        assertTrue(cell.takesOut(), cell.status + " " + cell.newVe);
        assertTrue(cell.newVe < 50, "new VE " + cell.newVe);
        assertEquals(0, cell.reversionShare, 1e-12, "nothing is set aside");
        assertEquals(20, tune.hits(LOW_ROW, COLUMN), "every reading is learned");
        assertEquals(0, reversionSeconds(tune), 1e-9, "no reading counts as set aside for reversion");
        assertEquals(0, tune.reversionLearnedSeconds, 1e-9, "only warning rows count flagged readings learned");
    }

    @Test
    void aLeanCellBelowTheWarningRowsWithOnlyFlaggedReadingsGetsFuel() throws IniParsingException {
        VeAutotune tune = rear();
        learn(tune, 3000, 50, 1.05, 20, true);
        VeCellProposal cell = tune.proposal(LOW_ROW, COLUMN);
        assertTrue(VeAutotune.addsFuel(cell), cell.status + " " + cell.newVe);
        assertEquals(0, reversionSeconds(tune), 1e-9);
    }

    @Test
    void aCellInAWarningRowBehavesAsBefore() throws IniParsingException {
        // Flagged readings on target or rich stay set aside there and hold the cell against taking fuel out.
        VeAutotune rich = rear();
        learn(rich, 3000, 90, 0.95, 10, true);
        learn(rich, 3000, 90, 0.95, 10, false);
        VeCellProposal held = rich.proposal(HIGH_ROW, COLUMN);
        assertEquals(VeCellProposal.Status.REVERSION_HELD, held.status);
        assertEquals(0.5, held.reversionShare, 1e-9);
        assertEquals(50, held.newVe, 1e-9);
        assertEquals(10 * FRAME, reversionSeconds(rich), 1e-9);
        // Flagged lean readings add fuel there, as clean ones do.
        VeAutotune lean = rear();
        learn(lean, 3000, 90, 1.12, 20, true);
        assertTrue(VeAutotune.addsFuel(lean.proposal(HIGH_ROW, COLUMN)));
        assertEquals(20 * FRAME, lean.reversionLearnedSeconds, 1e-9);
        assertEquals(0, lean.hits(HIGH_ROW, COLUMN), "the clean data still set them aside");
    }

    @Test
    void aPointThatStraddlesTheLowestWarningRowIsLearnedInItsLowerCellsAndCountsOnlyWhatWasSetAside()
            throws IniParsingException {
        // 80 kPa sits halfway between 70 (row 2) and 90 kPa (row 3); 2000 rpm is column 1's breakpoint.
        VeAutotune lean = rear();
        learn(lean, 2000, 80, 1.1, 20, true);
        assertTrue(lean.stats.summary(BELOW_ROW, 1).weight > 0, "the lower cell learns it as clean");
        assertEquals(0, lean.stats.summary(BELOW_ROW, 1).reversionShare(), 1e-12);
        assertTrue(lean.leanStats.summary(HIGH_ROW, 1).weight > 0, "the upper cell learns it to add fuel");
        assertEquals(0, lean.stats.summary(HIGH_ROW, 1).weight, 1e-12);
        assertEquals(10 * FRAME, lean.reversionLearnedSeconds, 1e-9, "the upper half, learned at high load");
        assertEquals(0, reversionSeconds(lean), 1e-9, "nothing was set aside");
        assertNotEquals(VeCellProposal.Status.REVERSION_HELD, lean.proposal(BELOW_ROW, 1).status);

        // A rich flagged point: the upper half stays set aside, the lower half is learned.
        VeAutotune rich = rear();
        learn(rich, 2000, 80, 0.95, 20, true);
        assertTrue(rich.stats.summary(BELOW_ROW, 1).weight > 0);
        assertEquals(0, rich.stats.summary(HIGH_ROW, 1).weight, 1e-12);
        assertEquals(1.0, rich.stats.summary(HIGH_ROW, 1).reversionShare(), 1e-12);
        assertEquals(10 * FRAME, reversionSeconds(rich), 1e-9, "only the share set aside counts");
        assertEquals(0, rich.reversionLearnedSeconds, 1e-9);
    }

    @Test
    void aShareOfFlaggedReadingsBelowTheWarningRowsIsToldAndNotHeld() throws IniParsingException {
        VeAutotune tune = rear();
        learn(tune, 3000, 50, 1.05, 10, true);
        learn(tune, 3000, 50, 1.05, 30, false);
        learn(tune, 3000, 70, 1.05, 40, false);
        VeTableCells cells = VeTestCells.of(VeOldLimits.LIMITS, tune);
        String flagged = cells.sentence(0, LOW_ROW, COLUMN);
        assertFalse(flagged.contains("Held"), flagged);
        assertTrue(flagged.endsWith(" 25 % of these readings look like exhaust reversion; fuel added here may be too "
            + "much."), flagged);
        assertFalse(cells.sentence(0, BELOW_ROW, COLUMN).contains("reversion"), cells.sentence(0, BELOW_ROW, COLUMN));
        assertNotEquals(VeCockpit.HELD, VeCockpit.cellStatus(cells.source(), 0, LOW_ROW, COLUMN).text);
        String details = VeAutotunePane.reversionLookDetails(tune);
        assertNotNull(details);
        assertEquals("  rearVeTable: 25 % of the readings of 50 kPa 3000 RPM look like exhaust reversion; fuel added "
            + "there may be too much", details.replace(tune.ve.title, "rearVeTable"));
        assertNull(VeAutotunePane.reversionLookDetails(rear()));
    }
}
