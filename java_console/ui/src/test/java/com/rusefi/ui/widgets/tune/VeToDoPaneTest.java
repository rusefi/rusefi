package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.*;

/** [tag:ve_cell_need] The To do view and the "No data yet" count in the pane: in a session, and in every state around it. */
class VeToDoPaneTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int FRONT = 1;
    /** The model's tables: 4 loads x 5 speeds. */
    private static final int CELLS = 20;

    private interface OnRig {
        void run(VeAutotuneLivePaneTest.Rig rig);
    }

    private static VeAutotuneLivePaneTest.Rig rig(IniFileModel ini, ConfigurationImage image, double[][][] trims) {
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, trims, new Node());
        rig.pane.chooser = (parent, initial, planFor) -> new boolean[]{true, true};
        rig.pane.tableView.setView(VeTableCells.View.TODO);
        return rig;
    }

    private static void onRig(OnRig test) throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> test.run(rig(ini, VeAutotuneTestModel.image(METRIC), null)));
    }

    private static Map<String, Double> lean(double lambda) {
        return frame(METRIC, 2000, 50, lambda, lambda);
    }

    private static Map<String, Double> onTarget() {
        return frame(METRIC, 3000, 70, 1.0, 1.0);
    }

    /** The stored looks may be 200 ms old: they are taken again. */
    private static void fresh(VeAutotuneLivePaneTest.Rig rig) {
        rig.pane.tableView.cells().invalidate();
        rig.pane.tableView.refresh();
    }

    private static VeCellNeed need(VeAutotuneLivePaneTest.Rig rig, int table, int row, int col) {
        fresh(rig);
        return rig.pane.tableView.cells().tables[table].need[row][col];
    }

    private static int count(VeAutotuneLivePaneTest.Rig rig, int table, VeCellNeed.Look look) {
        fresh(rig);
        return rig.pane.tableView.cells().count(table, look);
    }

    private static int withData(VeAutotuneLivePaneTest.Rig rig, int table) {
        return count(rig, table, VeCellNeed.Look.DONE) + count(rig, table, VeCellNeed.Look.STILL_OFF)
            + count(rig, table, VeCellNeed.Look.RIDE_MORE);
    }

    private static int reasons(VeAutotuneLivePaneTest.Rig rig, int table, VeCellNeed.Why why) {
        fresh(rig);
        int count = 0;
        for (VeCellNeed[] row : rig.pane.tableView.cells().tables[table].need) {
            for (VeCellNeed need : row) {
                count += need.why == why ? 1 : 0;
            }
        }
        return count;
    }

    /** Every cell's look and reason, with its number. */
    private static String looks(VeAutotuneLivePaneTest.Rig rig) {
        fresh(rig);
        StringBuilder text = new StringBuilder();
        for (VeTableCells.Table table : rig.pane.tableView.cells().tables) {
            for (VeCellNeed[] row : table.need) {
                for (VeCellNeed need : row) {
                    text.append(need.look).append(need.why == null ? "" : "/" + need.why).append(' ');
                }
                text.append('\n');
            }
        }
        return text.toString();
    }

    /** Lock cells or Unlock cells, as the tuner does it: the cell selected, then the action. */
    private static void lock(VeAutotuneLivePaneTest.Rig rig, int table, int row, int col, boolean on) {
        VeTableView view = rig.pane.tableView;
        javax.swing.JTable grid = view.grids.get(table).table;
        grid.changeSelection(grid.getRowCount() - 1 - row, col + 1, false, false);
        (on ? view.lock : view.unlock).actionPerformed(null);
        assertEquals(on, rig.pane.tunesForUnitTest().get(table).isLocked(row, col));
    }

    private static void start(VeAutotuneLivePaneTest.Rig rig) {
        rig.pane.start.doClick();
        assertTrue(rig.pane.liveActive(), rig.notes.toString());
    }

    /** Collects with Preview only. */
    private static void preview(VeAutotuneLivePaneTest.Rig rig, Map<String, Double> frame, double seconds) {
        rig.frames(frame, 0.2);
        if (!rig.pane.collect.isSelected()) {
            rig.pane.preview.doClick();
        }
        assertTrue(rig.pane.collect.isSelected());
        rig.frames(frame, seconds);
    }

    private static void stop(VeAutotuneLivePaneTest.Rig rig) {
        rig.pane.start.doClick();
        assertFalse(rig.pane.liveActive());
    }

    private static int number(String pattern, String text) {
        Matcher m = Pattern.compile(pattern).matcher(text);
        assertTrue(m.find(), text);
        return Integer.parseInt(m.group(1));
    }

    @Test
    void theNoDataCountIsTheBlankCells() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.frames(lean(1.08), 1);
            start(rig);
            rig.frames(onTarget(), 3);
            lock(rig, REAR, 3, 4, true);
            rig.pane.tableView.cylinders[2].doClick();
            for (int pass = 0; pass < 3; pass++) {
                rig.pane.setSize(1900, 1200);
                VeTableViewTest.layout(rig.pane);
            }
            for (int step = 0; step < 3; step++) {
                rig.frames(lean(1.08), 1);
                rig.pane.sessionText();
                rig.pane.showCockpit();
                int sum = 0;
                for (int t = REAR; t <= FRONT; t++) {
                    assertEquals(count(rig, t, VeCellNeed.Look.NO_DATA), rig.pane.noDataCountsForUnitTest()[t]);
                    assertEquals(3, rig.pane.cellCountsForUnitTest()[t].length);
                    sum += rig.pane.noDataCountsForUnitTest()[t];
                }
                assertTrue(sum > 0 && sum < 2 * CELLS, "some cells ran: " + sum);
                assertEquals(-1, rig.pane.tableView.shown(), "both tables show");
                String line = rig.pane.cockpit.countsForUnitTest();
                assertTrue(line.endsWith("No\u00a0data\u00a0yet\u00a0" + sum), line);
                int done = number("^Done\u00a0(\\d+)", line);
                assertTrue(done > 0, line);
                assertEquals("Done " + done, rig.pane.tableView.needLegend.get(VeCellNeed.Look.DONE).getText());
            }
            // One table shown: its own blank cells only.
            int[] blank = rig.pane.noDataCountsForUnitTest();
            assertTrue(blank[REAR] > 0 && blank[FRONT] > 0, blank[REAR] + ", " + blank[FRONT]);
            assertNotEquals(blank[REAR], blank[FRONT], "the locked cell is not blank");
            for (int t = REAR; t <= FRONT; t++) {
                rig.pane.tableView.cylinders[t].doClick();
                VeTableViewTest.layout(rig.pane);
                rig.pane.showCockpit();
                assertEquals(t, rig.pane.tableView.shown());
                String line = rig.pane.cockpit.countsForUnitTest();
                assertTrue(line.endsWith("No\u00a0data\u00a0yet\u00a0" + rig.pane.noDataCountsForUnitTest()[t]), line);
            }
        });
    }

    @Test
    void aTableNotTickedIsHatchedWhileLiveOnly() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.choice = new boolean[]{false, true};
            rig.frames(lean(1.08), 1);
            assertEquals(0, reasons(rig, REAR, VeCellNeed.Why.TABLE_NOT_CHOSEN), "before Start");
            start(rig);
            rig.frames(onTarget(), 3);
            rig.frames(lean(1.08), 2);
            fresh(rig);
            int done = count(rig, REAR, VeCellNeed.Look.DONE);
            assertTrue(done > 0, "Done stays Done");
            assertEquals(CELLS - done, reasons(rig, REAR, VeCellNeed.Why.TABLE_NOT_CHOSEN));
            assertEquals(0, reasons(rig, FRONT, VeCellNeed.Why.TABLE_NOT_CHOSEN), "the table being tuned");
            rig.pane.sessionText();
            assertEquals(0, rig.pane.noDataCountsForUnitTest()[REAR]);
            assertTrue(rig.pane.noDataCountsForUnitTest()[FRONT] > 0);
            stop(rig);
            assertEquals(0, reasons(rig, REAR, VeCellNeed.Why.TABLE_NOT_CHOSEN), "after Stop");
        });
    }

    /** What the pane's own refresh stored: nothing here asks for the looks again. */
    private static VeCellNeed stored(VeAutotuneLivePaneTest.Rig rig, int row, int col) {
        return rig.pane.tableView.cells().tables[REAR].need[row][col];
    }

    @Test
    void startStopAndTheBandChangeTheLooksAtTheNextRefresh() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.choice = new boolean[]{false, true};
            rig.frames(lean(1.08), 1);
            rig.pane.refresh();
            assertSame(VeCellNeed.NONE, stored(rig, 3, 4), "before Start");
            start(rig);
            rig.pane.refresh();
            assertEquals(VeCellNeed.Why.TABLE_NOT_CHOSEN, stored(rig, 3, 4).why, "after Start");
            stop(rig);
            rig.pane.refresh();
            assertSame(VeCellNeed.NONE, stored(rig, 3, 4), "after Stop");
        });
        onRig(rig -> {
            rig.pane.limitsPanel.doneWithin.setText("2");
            preview(rig, lean(1.03), 2);
            assertEquals(VeCellNeed.Look.STILL_OFF, need(rig, REAR, 1, 1).look, "+3 % at 2 %");
            rig.pane.limitsPanel.doneWithin.setText("5");
            rig.pane.refresh();
            assertNotEquals(VeCellNeed.Look.STILL_OFF, stored(rig, 1, 1).look, "+3 % at 5 %");
            rig.pane.limitsPanel.doneWithin.setText("2");
            rig.pane.refresh();
            assertEquals(VeCellNeed.Look.STILL_OFF, stored(rig, 1, 1).look, "and back");
        });
    }

    @Test
    void beforeTheFirstStartEverythingIsBlankOrHatched() throws Exception, IniParsingException {
        onRig(rig -> {
            lock(rig, REAR, 1, 1, true);
            for (int t = REAR; t <= FRONT; t++) {
                assertEquals(0, withData(rig, t));
            }
            assertEquals(VeCellNeed.Why.LOCKED, need(rig, REAR, 1, 1).why);
            assertEquals(CELLS - 1, count(rig, REAR, VeCellNeed.Look.NO_DATA));
            assertEquals(CELLS, count(rig, FRONT, VeCellNeed.Look.NO_DATA));
        });
    }

    @Test
    void previewOnlyFollowsTheData() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.frames(lean(1.08), 0.2);
            rig.pane.preview.doClick();
            assertTrue(rig.pane.collect.isSelected());
            rig.frames(lean(1.08), 3);
            assertFalse(rig.pane.liveActive());
            assertEquals(VeCellNeed.Look.STILL_OFF, need(rig, REAR, 1, 1).look);
            for (int t = REAR; t <= FRONT; t++) {
                assertEquals(0, reasons(rig, t, VeCellNeed.Why.TABLE_NOT_CHOSEN));
                assertEquals(0, reasons(rig, t, VeCellNeed.Why.SESSION_LIMIT));
            }
        });
    }

    @Test
    void aStartThatWaitsHatchesNothingNew() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            // Start finishes an undone move of the learned trims, whose upload is held.
            ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));
            VeAutotuneLivePaneTest.Rig rig = rig(ini, image, new double[][][]{trims(0.04), trims(-0.02)});
            rig.stopped();
            rig.pane.moveTrims.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            rig.ecu.undoTo(image);
            rig.context.fireConfigImageChanged(rig.ecu.working);
            rig.pane.refresh();
            rig.ecu.running = false;
            rig.stopped();
            rig.ecu.upload = false;
            lock(rig, FRONT, 2, 2, true);
            String before = looks(rig);
            assertTrue(before.contains("CANNOT/LOCKED"), before);
            rig.pane.start.doClick();
            assertTrue(rig.pane.sequence.busy(), "the move waits for the upload");
            assertFalse(rig.pane.liveActive());
            assertEquals(before, looks(rig));
        });
    }

    @Test
    void pausedAndWarmUpKeepTheLooks() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.choice = new boolean[]{true, false};
            rig.frames(lean(1.08), 1);
            start(rig);
            rig.frames(onTarget(), 3);
            rig.frames(lean(1.08), 12);
            String before = looks(rig);
            assertTrue(before.contains("DONE") && before.contains("CANNOT/TABLE_NOT_CHOSEN"), before);
            rig.ecu.manual = true;
            Map<String, Double> warmUp = onTarget();
            warmUp.put(VeMapChannels.CLT_COEFFICIENT, 1.05);
            warmUp.put("totalFuelCorrection", 1.05);
            rig.frames(warmUp, 3);
            assertTrue(rig.pane.liveActive());
            assertEquals(VeLiveWriter.State.PAUSED, rig.pane.writer.state());
            assertEquals(before, looks(rig), "paused");
            rig.ecu.manual = false;
            rig.frames(warmUp, 3);
            assertNotEquals(VeLiveWriter.State.PAUSED, rig.pane.writer.state());
            assertEquals(before, looks(rig), "waiting for the warm-up");
        });
    }

    private static void reconnect(VeAutotuneLivePaneTest.Rig rig) {
        rig.ecu.connection = new Object();
        rig.link();
        rig.pane.refresh();
    }

    @Test
    void aLostLinkKeepsTheLooks() throws Exception, IniParsingException {
        onRig(rig -> {
            preview(rig, onTarget(), 2);
            preview(rig, lean(1.08), 2);
            String before = looks(rig);
            assertTrue(before.contains("DONE") && before.contains("STILL_OFF"), before);
            rig.disconnect();
            rig.pane.refresh();
            assertEquals(before, looks(rig));
        });
    }

    @Test
    void theSameTuneAgainKeepsTheLooks() throws Exception, IniParsingException {
        onRig(rig -> {
            preview(rig, onTarget(), 2);
            preview(rig, lean(1.08), 2);
            lock(rig, REAR, 3, 4, true);
            String before = looks(rig);
            assertTrue(before.contains("CANNOT/LOCKED") && before.contains("DONE"), before);
            rig.disconnect();
            rig.pane.refresh();
            reconnect(rig);
            assertEquals(before, looks(rig));
        });
    }

    @Test
    void afterStopASessionLimitCellIsStillOff() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.frames(lean(1.3), 1);
            start(rig);
            rig.frames(lean(1.3), 60);
            assertEquals(VeCellNeed.Why.SESSION_LIMIT, need(rig, REAR, 1, 1).why, looks(rig));
            assertEquals("", rig.pane.tableView.textForUnitTest(REAR, VeTableCells.View.TODO, 1, 1));
            stop(rig);
            assertEquals(VeCellNeed.Look.STILL_OFF, need(rig, REAR, 1, 1).look, looks(rig));
            String number = rig.pane.tableView.textForUnitTest(REAR, VeTableCells.View.TODO, 1, 1);
            assertTrue(number.startsWith("+"), number);
            assertEquals(rig.pane.tableView.textForUnitTest(REAR, VeTableCells.View.ERROR, 1, 1), number);
        });
    }

    @Test
    void restoreBlanksOnlyTheRestoredCells() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.frames(lean(1.08), 1);
            start(rig);
            rig.frames(onTarget(), 3);
            rig.frames(lean(1.08), 12);
            stop(rig);
            assertNotSame(VeCellNeed.NONE, need(rig, REAR, 1, 1));
            assertEquals(VeCellNeed.Look.DONE, need(rig, REAR, 2, 2).look);
            rig.pane.restore.doClick();
            rig.frames(onTarget(), 0.2);
            assertSame(VeCellNeed.NONE, need(rig, REAR, 1, 1));
            assertEquals(VeCellNeed.Look.DONE, need(rig, REAR, 2, 2).look, "a cell on target stays");
        });
    }

    @Test
    void resetApplyAndMoveTrimsLeaveNoData() throws Exception, IniParsingException {
        onRig(rig -> {
            preview(rig, lean(1.08), 2);
            assertTrue(withData(rig, REAR) > 0);
            rig.pane.reset.doClick();
            assertEquals(0, withData(rig, REAR) + withData(rig, FRONT), "Reset data");
        });
        onRig(rig -> {
            VeAutotuneTestModel.collect(rig.pane, lean(1.08), VeAutotuneTestModel.FULL_FRAMES);
            rig.pane.collect.setSelected(false);
            for (int i = 0; i < 10; i++) {
                rig.pane.showFrame(lean(1.08));
            }
            assertTrue(withData(rig, REAR) > 0);
            rig.pane.apply.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.notes.toString());
            assertEquals(0, withData(rig, REAR) + withData(rig, FRONT), "Apply");
        });
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini, VeAutotuneTestModel.ltftCorrecting(
                VeAutotuneTestModel.image(METRIC)), new double[][][]{trims(0.04), trims(-0.02)});
            preview(rig, lean(1.08), 2);
            assertTrue(withData(rig, REAR) > 0);
            rig.stopped();
            rig.pane.moveTrims.doClick();
            assertEquals(VeApplySequence.Phase.APPLIED, rig.pane.sequence.phase(), rig.pane.applyState.getText());
            assertEquals(0, withData(rig, REAR) + withData(rig, FRONT), "Move trims");
        });
    }

    @Test
    void anotherTuneStartsBlankAndUnlocked() throws Exception, IniParsingException {
        onRig(rig -> {
            preview(rig, lean(1.08), 2);
            lock(rig, REAR, 2, 2, true);
            assertTrue(withData(rig, REAR) > 0);
            assertEquals(1, reasons(rig, REAR, VeCellNeed.Why.LOCKED));
            rig.disconnect();
            rig.pane.refresh();
            ConfigurationImage other = rig.ecu.working.clone();
            VeAutotune table = new VeAutotune(rig.ini, other, rig.ini.getVeAnalyzeMaps().get(REAR));
            table.writeVe(other, 3, 4, 58);
            rig.ecu.working = other;
            rig.ecu.ram = other.clone();
            rig.context.fireConfigImageChanged(other);
            reconnect(rig);
            for (int t = REAR; t <= FRONT; t++) {
                assertEquals(CELLS, count(rig, t, VeCellNeed.Look.NO_DATA), looks(rig));
            }
        });
    }

    @Test
    void aTuneWithOneTableCountsItAlone() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.oneTableIni();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini, VeAutotuneTestModel.image(METRIC), null);
            assertEquals(1, rig.pane.tableView.tableCount());
            VeAutotuneTestModel.collect(rig.pane, lean(1.08), VeAutotuneTestModel.FULL_FRAMES);
            fresh(rig);
            int sum = 0;
            for (VeCellNeed.Look look : VeCellNeed.Look.values()) {
                sum += number(" (\\d+)$", rig.pane.tableView.needLegend.get(look).getText());
            }
            assertEquals(CELLS, sum);
            rig.pane.sessionText();
            assertEquals(1, rig.pane.noDataCountsForUnitTest().length);
            assertEquals(count(rig, REAR, VeCellNeed.Look.NO_DATA), rig.pane.noDataCountsForUnitTest()[REAR]);
        });
    }

    @Test
    void theViewNeverSwitchesByItself() throws Exception, IniParsingException {
        for (VeTableCells.View view : new VeTableCells.View[]{VeTableCells.View.TODO, VeTableCells.View.CHANGE}) {
            onRig(rig -> {
                Consumer<String> same = after -> {
                    rig.pane.refresh();
                    assertEquals(view, rig.pane.tableView.view(), after);
                };
                rig.pane.tableView.setView(view);
                rig.frames(lean(1.08), 1);
                start(rig);
                rig.frames(lean(1.08), 12);
                same.accept("Start");
                stop(rig);
                same.accept("Stop");
                rig.pane.restore.doClick();
                rig.frames(lean(1.08), 1);
                same.accept("Restore");
                rig.pane.reset.doClick();
                same.accept("Reset data");
                rig.disconnect();
                same.accept("a lost link");
                reconnect(rig);
                same.accept("a reconnect");
            });
        }
    }

    @Test
    void aLockedDoneCellIsHatchedWithItsPadlock() throws Exception, IniParsingException {
        onRig(rig -> {
            preview(rig, onTarget(), 2);
            assertEquals(VeCellNeed.Look.DONE, need(rig, REAR, 2, 2).look);
            lock(rig, REAR, 2, 2, true);
            assertEquals(VeCellNeed.Look.CANNOT, need(rig, REAR, 2, 2).look);
            assertEquals(VeCellNeed.Why.LOCKED, need(rig, REAR, 2, 2).why);
            assertTrue(rig.pane.tableView.cells().tables[REAR].has(2, 2, VeTableCells.Mark.LOCKED));
            lock(rig, REAR, 2, 2, false);
            assertEquals(VeCellNeed.Look.DONE, need(rig, REAR, 2, 2).look, "after Unlock");
        });
    }

    @Test
    void bandTwoAndBandFive() throws Exception, IniParsingException {
        onRig(rig -> {
            rig.pane.limitsPanel.doneWithin.setText("2");
            preview(rig, lean(1.03), 2);
            assertEquals(VeCellNeed.Look.STILL_OFF, need(rig, REAR, 1, 1).look, "+3 % at 2 %");
            rig.pane.limitsPanel.doneWithin.setText("5");
            assertNotEquals(VeCellNeed.Look.STILL_OFF, need(rig, REAR, 1, 1).look, "+3 % at 5 %");
            rig.pane.limitsPanel.doneWithin.setText("2");
            assertEquals(VeCellNeed.Look.STILL_OFF, need(rig, REAR, 1, 1).look, "and back");
        });
    }

    /** A failure in the judgement is a blank cell: Start, the writes, Stop and Restore go on. */
    @Test
    void aThrowingClassifierStopsNothing() throws Exception, IniParsingException {
        onRig(rig -> {
            int[] failures = new int[1];
            VeCellNeed.failForTests = () -> {
                failures[0]++;
                throw new IllegalStateException("for the test");
            };
            try {
                rig.frames(lean(1.08), 1);
                double before = rig.rear(1, 1);
                start(rig);
                rig.frames(lean(1.08), 12);
                assertTrue(rig.ecu.edits > 0, "a write goes out");
                assertEquals(before * 1.08, rig.rear(1, 1), 0.15);
                assertSame(VeCellNeed.NONE, need(rig, REAR, 1, 1));
                stop(rig);
                rig.pane.restore.doClick();
                rig.frames(lean(1.08), 0.2);
                assertEquals(before, rig.rear(1, 1), 1e-9);
                assertTrue(failures[0] > 0, "the seam ran");
            } finally {
                VeCellNeed.failForTests = null;
            }
        });
    }
}
