package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeTableViewTest.onEdt;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The "AFR error" view: how far each cell still reads from its target, from the data since its last change, signed
 * (+ = lean, needs more fuel), in the Change % view's colours, neutral inside the leave-alone band.
 */
class VeAfrErrorViewTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;

    private static VeAutotune rear() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        return VeOldLimits.tune(new VeAutotune(ini, VeAutotuneTestModel.image(METRIC), ini.getVeAnalyzeMaps().get(0)));
    }

    private static void feed(VeAutotune tune, double rpm, double kpa, double lambda, int frames) {
        Map<String, Double> point = frame(METRIC, rpm, kpa, lambda, lambda);
        for (int i = 0; i < frames; i++) {
            assertTrue(tune.sample(point, true, VeAutotune.NOMINAL_FRAME_SECONDS));
        }
    }

    private static VeTableCells.Table taken(VeTableCells cells) {
        cells.refresh((table, row, col) -> { });
        return cells.tables[REAR];
    }

    @Test
    void theViewSitsBetweenChangeAndDataAndIsRemembered() throws Exception {
        assertArrayEquals(new VeTableCells.View[]{VeTableCells.View.VE, VeTableCells.View.CHANGE,
            VeTableCells.View.ERROR, VeTableCells.View.DATA, VeTableCells.View.TODO}, VeTableCells.View.values());
        assertEquals("AFR error", VeTableCells.View.ERROR.label);
        assertEquals("AFR error, % (+ = lean)", VeTableView.captionText(VeTableCells.View.ERROR, true, false));
        assertEquals("AFR error, % (+ = lean)", VeTableView.captionText(VeTableCells.View.ERROR, false, true));
        onEdt(() -> {
            Node settings = new Node();
            VeTableView view = VeTableViewTest.view(new VeTableViewTest.Fake(), settings, new VeTableViewTest.Clock());
            view.views.get(VeTableCells.View.ERROR).doClick();
            assertEquals(VeTableCells.View.ERROR, view.view());
            assertEquals("AFR error, % (+ = lean)", view.caption.getText());
            assertEquals("error", settings.getProperty(VeTableView.VIEW_KEY, null));
            VeTableView again = VeTableViewTest.view(new VeTableViewTest.Fake(), settings, new VeTableViewTest.Clock());
            assertEquals(VeTableCells.View.ERROR, again.view());
            assertTrue(view.views.get(VeTableCells.View.ERROR).getToolTipText().contains("+ reads lean"),
                view.views.get(VeTableCells.View.ERROR).getToolTipText());
        });
    }

    @Test
    void aCellShowsItsMeasuredDistanceToTargetSignedAndBlankWithTooLittleData() throws IniParsingException {
        VeAutotune tune = rear();
        feed(tune, 3000, 70, 1.02, VeAutotuneTestModel.FULL_FRAMES);
        feed(tune, 2000, 50, 0.96, VeAutotuneTestModel.FULL_FRAMES);
        feed(tune, 1000, 30, 1.03, (int) VeAutotune.MIN_WEIGHT - 2);
        VeTableCells cells = VeTestCells.of(VeOldLimits.LIMITS, tune);
        VeTableCells.Table table = taken(cells);
        assertEquals("+2.0", table.text(VeTableCells.View.ERROR, 2, 2), "2 % lean needs 2 % more fuel");
        assertEquals("-4.0", table.text(VeTableCells.View.ERROR, 1, 1), "4 % rich");
        assertEquals(2.0, table.value(VeTableCells.View.ERROR, 2, 2), 1e-6);
        assertEquals("", table.text(VeTableCells.View.ERROR, 0, 0), "too little data to say");
        assertEquals("", table.text(VeTableCells.View.ERROR, 3, 4), "no data");
        // The same number as the tooltip's "measured".
        assertEquals(VeTableCells.needs(tune.proposal(2, 2)), table.value(VeTableCells.View.ERROR, 2, 2), 1e-12);
    }

    @Test
    void leanTakesTheMoreFuelColourRichTheLessFuelColourAndTheBandIsNeutral() throws IniParsingException {
        assertEquals(VeCellGrid.richer(), VeCellGrid.colour(VeTableCells.View.ERROR, 12, 0, 0));
        assertEquals(VeCellGrid.leaner(), VeCellGrid.colour(VeTableCells.View.ERROR, -12, 0, 0));
        assertEquals(VeCellGrid.colour(VeTableCells.View.CHANGE, 3.1, 0, 0),
            VeCellGrid.colour(VeTableCells.View.ERROR, 3.1, 0, 0), "full strength at the same per cent");
        assertEquals(CalibrationColorPalette.middle(), VeCellGrid.colour(VeTableCells.View.ERROR, Double.NaN, 0, 0));
        assertEquals(CalibrationColorPalette.middle(), VeCellGrid.colour(VeTableCells.View.ERROR, 4, 0, 0, true),
            "inside the band: neutral");
        assertEquals(VeCellGrid.colour(VeTableCells.View.ERROR, 4, 0, 0),
            VeCellGrid.colour(VeTableCells.View.ERROR, 4, 0, 0, false));

        // Inside the band per cell: a lean reading at high load only within the deadband.
        VeAutotune tune = rear();
        feed(tune, 3000, 70, 1.02, VeAutotuneTestModel.FULL_FRAMES);
        feed(tune, 3000, 90, 1.02, VeAutotuneTestModel.FULL_FRAMES);
        feed(tune, 2000, 90, 0.98, VeAutotuneTestModel.FULL_FRAMES);
        VeTableCells.Table table = taken(VeTestCells.of(VeOldLimits.LIMITS.withDoneWithin(3), tune));
        assertTrue(table.inBand[2][2], "2 % lean at light load inside 3 %");
        assertFalse(table.inBand[3][2], "2 % lean at high load: outside, it gets fuel");
        assertTrue(table.inBand[3][1], "2 % rich at high load inside 3 %");
        VeTableCells.Table tight = taken(VeTestCells.of(VeOldLimits.LIMITS, tune));
        assertFalse(tight.inBand[2][2], "outside 0.5 %");
    }

    @Test
    void theGridPaintsTheBandNeutralAndTheRestInTheChangeColours() throws Exception {
        onEdt(() -> {
            VeTableViewTest.Fake fake = new VeTableViewTest.Fake();
            fake.feed(3000, 70, 1.003);
            fake.feed(2000, 50, 1.02);
            VeTableView view = VeTableViewTest.view(fake, new Node(), new VeTableViewTest.Clock());
            view.setView(VeTableCells.View.ERROR);
            VeCellGrid rear = view.grids.get(REAR);
            assertEquals("+0.3", rear.cellText(2, 2));
            assertEquals(CalibrationColorPalette.middle(), rear.cellColour(2, 2), "inside 0.5 %: neutral");
            assertEquals("+2.0", rear.cellText(1, 1));
            assertEquals(VeCellGrid.colour(VeTableCells.View.ERROR, 2.0, 0, 0), rear.cellColour(1, 1));
            // The legend's counts are those of the marks, whatever the view.
            int done = view.cells().count(REAR, VeTableCells.Mark.DONE);
            view.setView(VeTableCells.View.CHANGE);
            assertEquals(done, view.cells().count(REAR, VeTableCells.Mark.DONE));
        });
    }

    @Test
    void theTooltipAndTheCellBoxAddTheAfrDifferenceAtTheCellsTarget() throws IniParsingException {
        assertEquals("+3.1 % (+0.45 AFR)", VeTableCells.errorText(3.1, 14.6));
        assertEquals("-4.0 % (-0.52 AFR)", VeTableCells.errorText(-4.0, 12.9));
        assertEquals("+2.0 % (+0.020 λ)", VeTableCells.errorText(2.0, 1.0));
        assertEquals("+3.1 %", VeTableCells.errorText(3.1, Double.NaN), "without a target, the per cent alone");
        VeAutotune tune = rear();
        assertEquals(VeAutotuneTestModel.TABLE_TARGET_LAMBDA, tune.targetAt(2, 2), 1e-9);
        feed(tune, 3000, 70, 1.02, VeAutotuneTestModel.FULL_FRAMES);
        VeTableCells cells = VeTestCells.of(VeOldLimits.LIMITS, tune);
        taken(cells);
        String numbers = cells.numbers(REAR, 2, 2);
        assertTrue(numbers.contains("; measured +2.0 % (+0.020 λ);"), numbers);
        String box = VeCockpit.detail(cells.source(), REAR, 2, 2, VeTableCells.View.ERROR);
        assertEquals("Wants +2.0 % · data 100 % · (+0.020 λ)", box, "the progress first, then the AFR difference");
        assertFalse(VeCockpit.detail(cells.source(), REAR, 2, 2, VeTableCells.View.CHANGE).contains("λ"),
            "the AFR difference in the AFR error view");
    }
}
