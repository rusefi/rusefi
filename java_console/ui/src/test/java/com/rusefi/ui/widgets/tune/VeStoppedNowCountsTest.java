package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * [tag:ve_changed_count] screen-6: after Stop the "Now:" line counts as the legend does: a cell is "done" there exactly
 * when the table marks it Done. Display only.
 */
class VeStoppedNowCountsTest {
    private static final boolean METRIC = true;
    private static final int COL = 1;

    /** A pane with the owner's default limits. */
    private static VeAutotuneLivePaneTest.Rig rig(IniFileModel ini) {
        Node settings = new Node();
        VeLimits.DEFAULTS.save(settings);
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC), null,
            settings);
        rig.pane.resetConfirm = (parent, text) -> true;
        return rig;
    }

    /** The "Now:" line's counts per table: {want a change, done, checking, collecting}. */
    private static List<int[]> nowCounts(String text) {
        assertTrue(text.startsWith(VeAutotunePane.NOW), text);
        Matcher m = Pattern.compile("(\\d+) wants? a change, (\\d+) done, (\\d+) checking, (\\d+) collecting")
            .matcher(text);
        List<int[]> counts = new ArrayList<>();
        while (m.find()) {
            counts.add(new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4))});
        }
        assertEquals(2, counts.size(), text);
        return counts;
    }

    /** The legend's Done count of the table, from the cells as they are now. */
    private static int legendDone(VeAutotuneLivePaneTest.Rig rig, int table) {
        rig.pane.tableView.cells().invalidate();
        rig.pane.tableView.textForUnitTest(table, VeTableCells.View.VE, 0, 0);
        return rig.pane.tableView.cells().count(table, VeTableCells.Mark.DONE);
    }

    /** Both tables: the line's "done" is the legend's Done; returns the line. */
    private static String agrees(VeAutotuneLivePaneTest.Rig rig, String state) {
        assertFalse(rig.pane.liveActive(), state);
        String now = rig.pane.sessionText();
        List<int[]> counts = nowCounts(now);
        int[] done = {legendDone(rig, 0), legendDone(rig, 1)};
        String what = state + ": " + now + " legend Done " + done[0] + "/" + done[1];
        System.out.println(what);
        assertEquals(done[0], counts.get(0)[1], what);
        assertEquals(done[1], counts.get(1)[1], what);
        return what;
    }

    /** Started and stopped: the session is there and writes no more. */
    private static void startAndStop(VeAutotuneLivePaneTest.Rig rig) {
        rig.frames(frame(METRIC, 2000, 50, 1.0, 1.0), 0.05);
        rig.pane.start.doClick();
        assertTrue(rig.pane.liveActive(), "started");
        rig.pane.start.doClick();
        assertFalse(rig.pane.liveActive(), "stopped");
    }

    /**
     * The rear 90 kPa cell read right, got 6 % more fuel, then {@code since} readings at {@code sinceLambda} of the new
     * fuel; the kept data, rescaled by the change, ask for fuel out.
     */
    private static void written(VeAutotuneLivePaneTest.Rig rig, int since, double sinceLambda) {
        VeAutotune tune = rig.pane.tunesForUnitTest().get(0);
        ConfigurationImage working = rig.ecu.working.clone();
        double[] time = {100};
        int row = VeReversionHighLoadTest.HIGH_ROW;
        double right = tune.ve.values[row][COL];
        VeKeptDataRemovalTest.feed(tune, row, COL, right, 40, true, time);
        double added = Math.round(right * 1.06 * 10) / 10.0;
        tune.writeVe(working, row, COL, added);
        assertEquals(1, tune.reloadVe(working, time[0]).size());
        VeKeptDataRemovalTest.feed(tune, row, COL, added * sinceLambda, since, true, time);
    }

    /** Live tuning holds the engine on target between rows, then Stop: cells read inside the band are Done. */
    @Test
    void afterStopOnTargetTheLineCountsTheLegendsDone() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini);
            Map<String, Double> between = frame(METRIC, 2500, 60, 1.0, 1.0);
            rig.frames(between, 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            rig.frames(between, 20);
            rig.frames(frame(METRIC, 2500, 56, 1.0, 1.0), 20);
            rig.pane.start.doClick();
            String what = agrees(rig, "on target");
            assertTrue(legendDone(rig, 0) > 0, what);
        });
    }

    /**
     * The state of [tag:ve_removal_waits_for_since_write] after Stop: a removal that waits counts under checking, not
     * done; and with readings since the change on target, a checking cell whose readings since read inside the band
     * is not Done in the table, so not done on the line either.
     */
    @Test
    void afterStopACheckedCellIsDoneOnTheLineOnlyWhereTheTableMarksItDone() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        int row = VeReversionHighLoadTest.HIGH_ROW;
        for (double sinceLambda : new double[]{1.05, 1.0}) {
            for (int since : new int[]{2, 4, 8, 12, 20, 40}) {
                SwingUtilities.invokeAndWait(() -> {
                    VeAutotuneLivePaneTest.Rig rig = rig(ini);
                    startAndStop(rig);
                    written(rig, since, sinceLambda);
                    VeTableCells.Source source = rig.pane.tableView.cells().source();
                    VeCellProposal cell = source.proposal(0, row, COL);
                    String state = String.format(java.util.Locale.ROOT, "lambda %.2f, %d since: %s checking %b, "
                        + "build-up %s, box '%s'", sinceLambda, since, cell.status, cell.checking,
                        VeTableCells.buildUp(source, 0, row, COL, cell),
                        VeCockpit.detail(source, 0, row, COL, VeTableCells.View.CHANGE));
                    agrees(rig, state);
                    if (cell.checking && cell.status != VeCellProposal.Status.WITHIN_DEADBAND) {
                        assertEquals(0, nowCounts(rig.pane.sessionText()).get(0)[1], state);
                    }
                });
            }
        }
    }
}
