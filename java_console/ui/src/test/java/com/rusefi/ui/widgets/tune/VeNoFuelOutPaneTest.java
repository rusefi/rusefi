package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.HashMap;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_fill_mark] Where live tuning takes no more fuel out of a table ({@link VeLiveSession#removalStop}), a cell that
 * wants less fuel gets none taken out, and the whole cell box says so: its line, its status, the tooltip sentence, the
 * cockpit's count of changing cells and the fill mark answer the one question whether its removal goes out
 * ({@link VeTableCells#removalRefused}). The reviewer's case in a real headless session: the trims change across a
 * reconnect, then a cell reads 5 % rich.
 */
class VeNoFuelOutPaneTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;

    /** Frames at one point; the engine follows the ECU's RAM there, so {@code lambda} holds for the VE at Start. */
    private static Map<String, Double> at(VeAutotuneLivePaneTest.Rig rig, double rpm, double kpa, int row, int col,
                                          double lambda) {
        return at(rig, rpm, kpa, row, col, lambda, true);
    }

    /**
     * A frame at one point that reports the ECU's RAM VE there; with {@code follow} the engine follows it, so
     * {@code lambda} holds for the VE at Start, else the wideband reads {@code lambda} whatever the VE.
     */
    static Map<String, Double> at(VeAutotuneLivePaneTest.Rig rig, double rpm, double kpa, int row, int col,
                                  double lambda, boolean follow) {
        Map<String, Double> frame = new HashMap<>(frame(METRIC, rpm, kpa, lambda, lambda));
        double rear = rig.rear(row, col);
        double front = VeOldLimits.tune(new VeAutotune(rig.ini, rig.ecu.ram, rig.ini.getVeAnalyzeMaps().get(1)))
            .ve.values[row][col];
        double rearLambda = follow ? lambda * REAR_VE / rear : lambda;
        double frontLambda = follow ? lambda * FRONT_VE / front : lambda;
        frame.put("currentVe", rear);
        frame.put("ve2value", front);
        frame.put("lambdaValue", rearLambda);
        frame.put("veAnalyzeAfrLambda1", rearLambda);
        frame.put("afrGasolineScale", rearLambda * STOICH_AFR);
        frame.put("lambdaValue2", frontLambda);
        frame.put("veAnalyzeAfrLambda2", frontLambda);
        frame.put("afr2GasolineScale", frontLambda * STOICH_AFR);
        return frame;
    }

    @Test
    void aCellThatWantsLessFuelWhereNoneIsTakenOutSaysSoEverywhereInItsBox() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeLimits.DEFAULTS.withDoneWithin(2).save(settings);
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, ltftCorrecting(image(METRIC)),
                new double[][][]{trims(0), trims(0)}, settings);
            rig.ecu.running = true;
            for (int i = 0; i < 10; i++) {
                rig.frames(at(rig, 3000, 70, 2, 2, 1.0), 0.1);
            }
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), rig.notes.toString());
            for (int i = 0; i < 30; i++) {
                rig.frames(at(rig, 3000, 70, 2, 2, 1.0), 0.1);
            }
            rig.pane.refresh();
            rig.disconnect();
            rig.pane.refresh();
            rig.ecu.trims = new double[][][]{trims(0.03), trims(0.03)};
            rig.link();
            rig.ecu.connection = new Object();
            rig.pane.refresh();
            for (int i = 0; i < 20; i++) {
                rig.frames(at(rig, 3000, 70, 2, 2, 1.0), 0.1);
            }
            assertTrue(rig.pane.liveActive(), rig.pane.liveState.getText());
            assertNotNull(rig.pane.writer.session.removalStop(REAR), "the reconnect stopped removals");
            double before = rig.rear(1, 3);
            for (int i = 0; i < 40; i++) {
                rig.frames(at(rig, 4000, 50, 1, 3, 0.95), 0.1);
            }
            rig.pane.refresh();
            VeTableCells cells = rig.pane.tableView.cells();
            cells.invalidate();
            cells.refresh((t, r, c) -> {
            });
            VeTableCells.Source source = cells.source();
            VeCellProposal cell = source.proposal(REAR, 1, 3);
            String what = cell.status + " need " + cell.needPercent + " weight " + cell.weight;
            assertTrue(cell.needPercent < -4, what);
            assertTrue(VeTableCells.removalRefused(source, REAR, cell), what);
            assertEquals(VeCockpit.NO_FUEL_OUT, VeCockpit.detail(source, REAR, 1, 3, VeTableCells.View.CHANGE), what);
            assertEquals(VeCockpit.NO_FUEL_OUT_STATUS, VeCockpit.cellStatus(source, REAR, 1, 3).text, what);
            String sentence = cells.sentence(REAR, 1, 3);
            assertFalse(sentence.contains("takes out 5"), sentence);
            assertTrue(sentence.contains("takes no more fuel out of this table"), sentence);
            assertEquals(0, cells.tables[REAR].fill[1][3], 1e-9, what);
            int[][] counts = rig.pane.cellCountsForUnitTest();
            assertNotNull(counts);
            assertEquals(0, counts[REAR][1], "the cell is not counted as changing: " + what);
            assertEquals(before, rig.rear(1, 3), 1e-9, "no fuel is taken out");
        });
    }
}
