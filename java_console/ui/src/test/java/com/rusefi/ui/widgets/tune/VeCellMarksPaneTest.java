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

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_cell_marks] The marks on the pane. Done is this session's own judgement and is never stored; Touched is
 * stored: a live write or an Apply that lands marks the cell, an edit of the cell drops the mark, a restarted pane
 * shows the touched cells and no Done. Stop and Start keep the data and Done; Reset data takes Done and keeps Touched.
 * Clear marks clears touched marks only. The marks are saved only when one is added or dropped, at most every 15 s
 * while a session runs, and at once on Stop and Clear marks. A marked cell is corrected as any other.
 */
class VeCellMarksPaneTest {
    private static final boolean METRIC = true;
    private static final long T0 = 1_766_300_000_000L;
    private static final String REAR = "veTable";
    /** How a touched cell's sentence starts, before the time of the write. */
    private static final String CHANGED_ON = "The tool changed this cell on ";

    /** 8 % lean at 2000 RPM, 50 kPa: live tuning writes the cell. */
    private static Map<String, Double> lean() {
        return frame(METRIC, 2000, 50, 1.08, 1.08);
    }

    /** The written cell on target, as the engine runs after the write. */
    private static Map<String, Double> fixed() {
        return frame(METRIC, 2000, 50, 1.0, 1.0);
    }

    /** On target at 3000 RPM, 70 kPa: done without a write. */
    private static Map<String, Double> onTarget() {
        return frame(METRIC, 3000, 70, 1.0, 1.0);
    }

    private static VeAutotuneLivePaneTest.Rig rig(IniFileModel ini, ConfigurationImage image, Node settings) {
        VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, image, null, settings);
        rig.pane.marksClock = () -> T0 + Math.round(rig.time * 1000);
        rig.pane.resetConfirm = (parent, text) -> true;
        return rig;
    }

    private static VeTableCells.Table shown(VeAutotuneLivePaneTest.Rig rig, int table) {
        rig.pane.tableView.textForUnitTest(table, VeTableCells.View.VE, 0, 0);
        return rig.pane.tableView.cells().tables[table];
    }

    private static VeCellMemory.Mark mark(VeAutotuneLivePaneTest.Rig rig, int row, int col) {
        return rig.pane.marks.at(REAR, row, col, rig.pane.tunesForUnitTest().get(0).ve.values[row][col]);
    }

    /** The sentence a touched cell's tooltip ends with, and the cell box's line when it has nothing else to say. */
    private static String changedOn(VeCellMemory.Mark mark) {
        return CHANGED_ON + VeCellMemory.when(mark.writtenAt);
    }

    /** Live tuning writes the lean cell. */
    private static VeAutotuneLivePaneTest.Rig marked(IniFileModel ini, Node settings) {
        VeAutotuneLivePaneTest.Rig rig = rig(ini, VeAutotuneTestModel.image(METRIC), settings);
        rig.frames(lean(), 1);
        rig.pane.start.doClick();
        assertTrue(rig.pane.liveActive());
        double until = rig.time + 12;
        while (rig.pane.writer.session.writes == 0 && rig.time < until) {
            rig.frames(lean(), VeAutotunePane.TEST_FRAME_SECONDS);
        }
        assertTrue(rig.pane.writer.session.writes > 0, "a live write");
        return rig;
    }

    @Test
    void aLiveWriteMarksTouchedAndThisSessionsJudgementInsideTheBandMarksDone() throws Exception,
        IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = marked(ini, new Node());
            VeCellMemory.Mark touched = mark(rig, 1, 1);
            assertNotNull(touched, "the written cell is touched");
            assertTrue(shown(rig, 0).has(1, 1, VeTableCells.Mark.TOUCHED));
            assertFalse(shown(rig, 0).has(1, 1, VeTableCells.Mark.DONE));
            String sentence = rig.pane.tableView.cells().sentence(0, 1, 1);
            assertTrue(sentence.endsWith(" " + changedOn(touched) + "."), sentence);

            // This session measures the cell it changed inside the band: Done and Touched, the tooltip keeps saying it.
            rig.frames(fixed(), 25);
            assertTrue(shown(rig, 0).has(1, 1, VeTableCells.Mark.DONE));
            assertTrue(shown(rig, 0).has(1, 1, VeTableCells.Mark.TOUCHED), "both");
            sentence = rig.pane.tableView.cells().sentence(0, 1, 1);
            assertTrue(sentence.endsWith(" " + changedOn(mark(rig, 1, 1)) + "."), sentence);

            // Done without a write: this session's judgement only, nothing stored.
            rig.frames(onTarget(), 6);
            assertTrue(shown(rig, 0).has(2, 2, VeTableCells.Mark.DONE));
            assertFalse(shown(rig, 0).has(2, 2, VeTableCells.Mark.TOUCHED));
            assertNull(mark(rig, 2, 2), "Done is never stored");
            assertFalse(rig.pane.tableView.cells().sentence(0, 2, 2).contains(CHANGED_ON));
        });
    }

    /** Stop and Start in the same console run keep the collected data and the Done marks, as before. */
    @Test
    void stopAndStartKeepTheDataAndTheDoneMarks() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = marked(ini, new Node());
            rig.frames(fixed(), 25);
            rig.frames(onTarget(), 6);
            double seconds = rig.pane.tunesForUnitTest().get(0).secondsSinceChange(2, 2);
            assertTrue(seconds > 0);
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive(), "stopped");
            assertTrue(shown(rig, 0).has(1, 1, VeTableCells.Mark.DONE));
            assertTrue(shown(rig, 0).has(2, 2, VeTableCells.Mark.DONE));
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive(), "started again");
            rig.frames(frame(METRIC, 0, 100, 1.0, 1.0), 0.3);
            assertTrue(rig.pane.tunesForUnitTest().get(0).secondsSinceChange(2, 2) >= seconds, "the data stays");
            assertTrue(shown(rig, 0).has(1, 1, VeTableCells.Mark.DONE));
            assertTrue(shown(rig, 0).has(2, 2, VeTableCells.Mark.DONE));
        });
    }

    /** Reset data takes this session's judgement with the data: Done goes, Touched stays. */
    @Test
    void resetDataTakesDoneAndKeepsTouched() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = marked(ini, new Node());
            rig.frames(fixed(), 25);
            rig.frames(onTarget(), 6);
            rig.pane.start.doClick();
            rig.pane.reset.doClick();
            assertEquals(0, rig.pane.tunesForUnitTest().get(0).secondsSinceChange(1, 1), 1e-9, "the data went");
            assertFalse(shown(rig, 0).has(1, 1, VeTableCells.Mark.DONE));
            assertFalse(shown(rig, 0).has(2, 2, VeTableCells.Mark.DONE));
            assertTrue(shown(rig, 0).has(1, 1, VeTableCells.Mark.TOUCHED));
            assertNotNull(mark(rig, 1, 1));
        });
    }

    /**
     * The console restarts: a new pane on the same settings, the ECU with the VE live tuning left. The touched cells
     * show, no cell is Done until this session has measured it.
     */
    @Test
    void aRestartedPaneShowsTheTouchedCellsAndNoDone() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeAutotuneLivePaneTest.Rig rig = marked(ini, settings);
            rig.frames(fixed(), 25);
            rig.frames(onTarget(), 6);
            assertTrue(shown(rig, 0).has(1, 1, VeTableCells.Mark.DONE));
            assertTrue(shown(rig, 0).has(2, 2, VeTableCells.Mark.DONE));
            VeCellMemory.Mark written = mark(rig, 1, 1);
            rig.pane.start.doClick();

            VeAutotuneLivePaneTest.Rig again = rig(ini, rig.ecu.working.clone(), settings);
            VeCellMemory.Mark kept = mark(again, 1, 1);
            assertNotNull(kept);
            assertEquals(VeCellMemory.when(written.writtenAt), VeCellMemory.when(kept.writtenAt));
            assertTrue(shown(again, 0).has(1, 1, VeTableCells.Mark.TOUCHED));
            assertFalse(shown(again, 0).has(1, 1, VeTableCells.Mark.DONE));
            assertFalse(shown(again, 0).has(2, 2, VeTableCells.Mark.DONE));
            assertEquals(0, again.pane.tableView.cells().count(0, VeTableCells.Mark.DONE));
            String sentence = again.pane.tableView.cells().sentence(0, 1, 1);
            assertTrue(sentence.endsWith(" " + changedOn(kept) + "."), sentence);
            // Nothing else to say in the box: the sentence is its line.
            String detail = VeCockpit.detail(again.pane.tableView.cells().source(), 0, 1, 1, VeTableCells.View.VE);
            assertEquals(changedOn(kept), detail);

            // Measured again in this session, inside the band: Done again.
            again.frames(fixed(), 1);
            again.pane.start.doClick();
            assertTrue(again.pane.liveActive());
            again.frames(fixed(), 25);
            assertTrue(shown(again, 0).has(1, 1, VeTableCells.Mark.DONE));
        });
    }

    /**
     * Item 11 (look-check "missed" 4): a restarted pane at an operating point of 40 kPa names the cell of the load the
     * tile shows. Right after a fast load step (85 to 40 kPa, as the picture's scene runs it at 62.55 s) the box's
     * steadied point still trails the tile for a moment, by design ({@link VeSteadyAim#DISPLAY_SECONDS}); the restart
     * plays no part, and within a second the box names the tile's cell.
     */
    @Test
    void aRestartedPanesCellBoxFollowsTheLoadTile() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeAutotuneLivePaneTest.Rig rig = marked(ini, settings);
            rig.frames(fixed(), 5);
            rig.pane.start.doClick();
            VeAutotuneLivePaneTest.Rig again = rig(ini, rig.ecu.working.clone(), settings);
            again.frames(frame(METRIC, 2500, 40, 1.0, 1.0), 1);
            assertEquals(40, boxLoad(again), 0.5, "steady: the box's point is the tile's load");
            assertEquals("40.0", again.pane.cockpit.load.value.getText());

            for (boolean restarted : new boolean[]{true, false}) {
                VeAutotuneLivePaneTest.Rig step = restarted ? rig(ini, rig.ecu.working.clone(), settings) : again;
                step.frames(frame(METRIC, 2500, 85, 1.0, 1.0), 1);
                step.frames(frame(METRIC, 2500, 40, 1.0, 1.0), 0.3);
                double trailing = boxLoad(step);
                System.out.println("ITEM11 restarted " + restarted + ": 0.3 s after 85 -> 40 kPa the tile reads "
                    + step.pane.cockpit.load.value.getText() + ", the box's point " + trailing + " kPa");
                assertEquals("40.0", step.pane.cockpit.load.value.getText());
                assertTrue(trailing > 45 && trailing < 70, "the box trails a fast step for a moment: " + trailing);
                step.frames(frame(METRIC, 2500, 40, 1.0, 1.0), 1);
                assertEquals(40, boxLoad(step), 0.5, "a second later the box names the tile's cell");
            }
        });
    }

    /** The load of the point the cell box shows: its cell's load plus the offset it names. */
    private static double boxLoad(VeAutotuneLivePaneTest.Rig rig) {
        rig.pane.showStatus();
        List<VeCellTarget.Target> targets = rig.pane.cockpit.target.targets();
        assertFalse(targets.isEmpty());
        VeCellAim aim = targets.get(0).aim;
        assertTrue(aim.hasPoint(), aim.stateText());
        return VeAutotuneTestModel.LOAD_BINS_KPA[aim.row()] + aim.loadOffset();
    }

    @Test
    void anEditOfTheCellInTheTuneDropsItsMark() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeAutotuneLivePaneTest.Rig rig = marked(ini, settings);
            rig.frames(fixed(), 25);
            rig.pane.start.doClick();
            assertNotNull(mark(rig, 1, 1));
            rig.ecu.edit(image -> new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0)).writeVe(image, 1, 1,
                55.0));
            rig.pane.refresh();
            assertEquals(55.0, rig.pane.tunesForUnitTest().get(0).ve.values[1][1], 1e-9, "the tables took the edit");
            assertNull(mark(rig, 1, 1), "an edit outside the tool drops the mark");
            assertNull(rig.pane.marks.cellsForUnitTest(REAR)[1][1]);
            assertFalse(shown(rig, 0).has(1, 1, VeTableCells.Mark.TOUCHED));
        });
    }

    /** A touched cell of an earlier session is corrected as any other, and its mark follows the new write. */
    @Test
    void aTouchedCellIsStillCorrectedWhenNewDataIsOutsideTheBand() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeAutotuneLivePaneTest.Rig first = marked(ini, settings);
            first.pane.start.doClick();
            VeAutotuneLivePaneTest.Rig rig = rig(ini, first.ecu.working.clone(), settings);
            VeCellMemory.Mark before = mark(rig, 1, 1);
            assertNotNull(before, "touched in the earlier session");
            long writtenAt = before.writtenAt;
            double written = rig.pane.tunesForUnitTest().get(0).ve.values[1][1];
            int edits = rig.ecu.edits;
            rig.time = 100;
            rig.frames(frame(METRIC, 2000, 50, 0.95, 0.95), 1);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            rig.frames(frame(METRIC, 2000, 50, 0.95, 0.95), 12);
            assertTrue(rig.ecu.edits > edits, "the touched cell is corrected");
            double ve = new VeAutotune(ini, rig.ecu.ram, ini.getVeAnalyzeMaps().get(0)).ve.values[1][1];
            assertTrue(ve < written - 1, "less fuel: " + ve + " after " + written);
            VeCellMemory.Mark after = mark(rig, 1, 1);
            assertNotNull(after, "the tool's write keeps it touched");
            assertTrue(after.writtenAt > writtenAt, after.writtenAt + " after " + writtenAt);
        });
    }

    /**
     * marks-1: Clear marks clears the touched marks only, while the session still holds data too, and says so; Done
     * is this session's and stays. With none to clear nothing claims to have cleared anything.
     */
    @Test
    void clearMarksClearsTouchedMarksOnlyAndSaysSo() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeAutotuneLivePaneTest.Rig rig = marked(ini, settings);
            double until = rig.time + 12;
            while (mark(rig, 0, 1) == null && rig.time < until) {
                rig.frames(VeAutotuneLivePaneTest.leanAt(rig, 2000, 30, 0, 1, 1.08), VeAutotunePane.TEST_FRAME_SECONDS);
            }
            assertNotNull(mark(rig, 0, 1), "a second touched cell");
            rig.frames(onTarget(), 6);
            assertTrue(rig.pane.liveActive(), "while live tuning runs");
            assertTrue(shown(rig, 0).has(2, 2, VeTableCells.Mark.DONE));
            VeTableView view = rig.pane.tableView;
            VeCellGrid grid = view.grids.get(0);
            int count = view.markedCount(0);
            int front = view.markedCount(1);
            assertTrue(count >= 2, "touched: " + count);
            assertTrue(front > 0);

            List<String> asked = new ArrayList<>();
            view.clearConfirm = (parent, text) -> {
                asked.add(text);
                return false;
            };
            view.clearMarks.actionPerformed(null);
            assertEquals(1, asked.size(), "nothing selected: every cell shown, after a question");
            assertEquals("Clear the touched marks of " + count + " cells in the Rear table? The VE stays as it is.",
                asked.get(0));
            assertEquals(count, view.markedCount(0), "no: nothing cleared");

            // A done cell has no touched mark: nothing to clear, and nothing says it was. Stored row 2 shows as row 1
            // of 4; column 0 is the load axis.
            grid.table.changeSelection(1, 3, false, false);
            view.clearMarks.actionPerformed(null);
            assertTrue(shown(rig, 0).has(2, 2, VeTableCells.Mark.DONE), "Done is this session's");
            assertFalse(rig.pane.liveState.getText().contains("cleared on"), rig.pane.liveState.getText());
            assertEquals(count, view.markedCount(0));

            grid.table.changeSelection(2, 2, false, false);
            view.clearMarks.actionPerformed(null);
            assertNull(mark(rig, 1, 1), "the selected cell lost its mark");
            assertFalse(shown(rig, 0).has(1, 1, VeTableCells.Mark.TOUCHED));
            assertTrue(rig.pane.liveState.getText().startsWith("Touched marks cleared on 1 cell."),
                rig.pane.liveState.getText());
            assertFalse(storedAt(rig, settings, 1, 1), "saved at once");
            rig.frames(onTarget(), 1);
            assertNull(mark(rig, 1, 1), "and it stays cleared");

            grid.table.clearSelection();
            view.clearConfirm = (parent, text) -> {
                asked.add(text);
                return true;
            };
            asked.clear();
            view.clearAllMarks.actionPerformed(null);
            int left = count - 1;
            assertEquals(1, asked.size());
            assertEquals(0, view.markedCount(0));
            assertEquals(front, view.markedCount(1), "the table not shown keeps its marks");
            assertTrue(rig.pane.liveState.getText().startsWith("Touched marks cleared on " + left
                + (left == 1 ? " cell." : " cells.")), rig.pane.liveState.getText());
            assertTrue(shown(rig, 0).has(2, 2, VeTableCells.Mark.DONE), "Done stays");
            assertEquals(VeAutotuneTestModel.REAR_VE + 0.0, rig.pane.tunesForUnitTest().get(0).ve.values[2][2],
                1e-9, "the VE stays as it is");

            asked.clear();
            view.clearAllMarks.actionPerformed(null);
            assertTrue(asked.isEmpty(), "none to clear: no question");
            // marks-4: as on a selection, the line says there was none to clear.
            assertTrue(rig.pane.liveState.getText().startsWith("No touched marks to clear."),
                rig.pane.liveState.getText());
            assertEquals(front, view.markedCount(1));
        });
    }

    /** Whether the settings hold a mark of this REAR cell. */
    private static boolean storedAt(VeAutotuneLivePaneTest.Rig rig, Node settings, int row, int col) {
        VeAutotune tune = rig.pane.tunesForUnitTest().get(0);
        VeCellMemory stored = new VeCellMemory(settings);
        stored.use(rig.pane.marks.ecu(), REAR, doubles(tune.ve.x), doubles(tune.ve.y), T0);
        VeCellMemory.Mark[][] cells = stored.cellsForUnitTest(REAR);
        return cells != null && cells[row][col] != null;
    }

    /** The marks as the settings hold them, every set; a save changes it (each set carries when it was used). */
    private static String snapshot(Node settings) {
        Object marks = settings.getConfig().get(VeCellMemory.NODE);
        if (!(marks instanceof Node)) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, Object> entry : ((Node) marks).getConfig().entrySet()) {
            if (entry.getValue() instanceof Node) {
                text.append(entry.getKey()).append('=').append(((Node) entry.getValue()).getConfig()).append(';');
            }
        }
        return text.toString();
    }

    /** marks-4: a minute of live tuning on a cell with no write saves nothing. */
    @Test
    void aMinuteOnACellWithNoWriteSavesNothing() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeAutotuneLivePaneTest.Rig rig = marked(ini, settings);
            rig.frames(onTarget(), 20);
            String ve = java.util.Arrays.deepToString(veValues(ini, rig));
            String before = snapshot(settings);
            List<Double> saves = new ArrayList<>();
            for (int i = 0; i < 600; i++) {
                rig.frames(onTarget(), VeAutotunePane.TEST_FRAME_SECONDS);
                String now = snapshot(settings);
                if (!now.equals(before)) {
                    saves.add(rig.time);
                    before = now;
                }
            }
            assertTrue(rig.pane.liveActive());
            assertTrue(shown(rig, 0).has(2, 2, VeTableCells.Mark.DONE));
            assertEquals(ve, java.util.Arrays.deepToString(veValues(ini, rig)), "no write meanwhile");
            assertEquals(new ArrayList<Double>(), saves, "settings rewritten");
        });
    }

    private static Double[][] veValues(IniFileModel ini, VeAutotuneLivePaneTest.Rig rig) {
        return new VeAutotune(ini, rig.ecu.working, ini.getVeAnalyzeMaps().get(0)).ve.values;
    }

    /**
     * marks-4: 120 s of live tuning across four cells save the marks at most every 15 s while it runs, and Stop at
     * once: at most 9 saves.
     */
    @Test
    void twoMinutesOfLiveTuningSaveAtMostNineTimes() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeAutotuneLivePaneTest.Rig rig = rig(ini, VeAutotuneTestModel.image(METRIC), settings);
            rig.frames(lean(), 1);
            String before = snapshot(settings);
            rig.pane.start.doClick();
            assertTrue(rig.pane.liveActive());
            int edits = rig.ecu.edits;
            int saves = 0;
            double start = rig.time;
            while (rig.time < start + 120) {
                double t = rig.time - start;
                Map<String, Double> frame;
                if (t < 30) {
                    frame = VeAutotuneLivePaneTest.leanAt(rig, 2000, 50, 1, 1, 1.08);
                } else if (t < 60) {
                    frame = VeAutotuneLivePaneTest.leanAt(rig, 3000, 70, 2, 2, 0.95);
                } else if (t < 90) {
                    frame = VeAutotuneLivePaneTest.leanAt(rig, 4000, 90, 3, 3, 1.05);
                } else {
                    frame = VeAutotuneLivePaneTest.leanAt(rig, 2000, 30, 0, 1, 1.06);
                }
                rig.frames(frame, VeAutotunePane.TEST_FRAME_SECONDS);
                String now = snapshot(settings);
                if (!now.equals(before)) {
                    saves++;
                    before = now;
                }
            }
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            if (!snapshot(settings).equals(before)) {
                saves++;
            }
            int writes = rig.ecu.edits - edits;
            System.out.println("marks saves in 120 s of live tuning: " + saves + " for " + writes + " writes");
            assertTrue(writes >= 8, "writes: " + writes);
            assertTrue(saves >= 2 && saves <= 9, saves + " saves for " + writes + " writes");
        });
    }

    /** Stop saves the marks at once: the settings hold every mark the pane holds. */
    @Test
    void stopSavesTheMarksAtOnce() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeAutotuneLivePaneTest.Rig rig = marked(ini, settings);
            // More writes of the same cell, within 15 s of the first save.
            int writes = rig.pane.writer.session.writes;
            for (int i = 0; i < 100 && rig.pane.writer.session.writes == writes; i++) {
                rig.frames(lean(), VeAutotunePane.TEST_FRAME_SECONDS);
            }
            rig.pane.start.doClick();
            assertFalse(rig.pane.liveActive());
            VeCellMemory stored = new VeCellMemory(settings);
            for (VeAutotune tune : rig.pane.tunesForUnitTest()) {
                String field = tune.ve.field.getName();
                stored.use(rig.pane.marks.ecu(), field, doubles(tune.ve.x), doubles(tune.ve.y), T0);
                assertEquals(VeCellMemory.encode(rig.pane.marks.cellsForUnitTest(field)),
                    VeCellMemory.encode(stored.cellsForUnitTest(field)), field);
            }
        });
    }

    private static double[] doubles(Double[] values) {
        double[] result = new double[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = values[i];
        }
        return result;
    }

    /** marks-6 (M12): an Apply that lands marks its cells touched. */
    @Test
    void anApplyThatLandsMarksItsCellsTouched() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini, VeAutotuneTestModel.image(METRIC), new Node());
            rig.pane.chooser = (parent, initial, planFor) -> initial;
            Map<String, Double> frame = frame(METRIC, 2000, 50, 1.1, 1.1);
            VeAutotuneTestModel.collect(rig.pane, frame, VeAutotuneTestModel.FULL_FRAMES);
            rig.pane.collect.setSelected(false);
            for (int i = 0; i < 10; i++) {
                rig.pane.showFrame(frame);
            }
            assertNull(mark(rig, 1, 1));
            rig.pane.apply.doClick();
            rig.pane.tickApply(1);
            rig.pane.refresh();
            assertTrue(rig.pane.applyState.getText().startsWith("Applied "), rig.pane.applyState.getText());
            double applied = rig.pane.tunesForUnitTest().get(0).ve.values[1][1];
            assertTrue(applied > VeAutotuneTestModel.REAR_VE, "applied: " + applied);
            assertNotNull(mark(rig, 1, 1), "the Apply landed: touched");
            assertTrue(shown(rig, 0).has(1, 1, VeTableCells.Mark.TOUCHED));
        });
    }

    /** Preview at this point until the data is full, pause, and Apply what it found; the Apply lands. */
    private static void previewAndApply(VeAutotuneLivePaneTest.Rig rig, Map<String, Double> frame) {
        VeAutotuneTestModel.collect(rig.pane, frame, VeAutotuneTestModel.FULL_FRAMES);
        rig.pane.collect.setSelected(false);
        for (int i = 0; i < 10; i++) {
            rig.pane.showFrame(frame);
        }
        rig.pane.apply.doClick();
        rig.pane.tickApply(rig.time);
        rig.pane.refresh();
        rig.pane.marksTick();
        assertTrue(rig.pane.applyState.getText().startsWith("Applied "), rig.pane.applyState.getText());
    }

    /**
     * marks-5: two Applies land within 15 s, so the second one's mark waits for the next save; then the tab closes
     * with no session running. Closing saves at once: the settings hold both marks.
     */
    @Test
    void closingTheTabWithNoSessionSavesTheMarksOfTwoQuickApplies() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        Node settings = new Node();
        VeAutotuneLivePaneTest.Rig[] rigs = new VeAutotuneLivePaneTest.Rig[1];
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rig(ini, VeAutotuneTestModel.image(METRIC), settings);
            rigs[0] = rig;
            rig.pane.chooser = (parent, initial, planFor) -> initial;
            rig.time = 1;
            previewAndApply(rig, frame(METRIC, 2000, 50, 1.1, 1.1));
            assertNotNull(mark(rig, 1, 1), "the first Apply landed: touched");
            assertTrue(storedAt(rig, settings, 1, 1), "and saved");
            rig.time += 5;
            previewAndApply(rig, frame(METRIC, 3000, 70, 1.1, 1.1));
            assertNotNull(mark(rig, 2, 2), "the second Apply landed: touched");
            assertFalse(storedAt(rig, settings, 2, 2), "within 15 s of the last save: not saved yet");
            assertFalse(rig.pane.liveActive(), "no session");
            // The tab closes: the pane leaves a window that stays open and is not put back.
            rig.pane.displayable = () -> false;
            rig.pane.displayabilityLost(true);
        });
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = rigs[0];
            assertTrue(storedAt(rig, settings, 1, 1), "the first Apply's mark");
            assertTrue(storedAt(rig, settings, 2, 2), "closing the tab saved the second Apply's mark");
        });
    }

    /**
     * Live tuning wrote the lean cell and saved its marks; then Undo in Tuning brings the starting VE back and live
     * tuning ends by itself. Returns the rig's times {ended, marks gone from the settings}, NaN where that did not come
     * within 20 s.
     */
    private static double[] undoEndsTheSession(VeAutotuneLivePaneTest.Rig rig, Node settings) {
        for (int i = 0; i < 20; i++) {
            rig.frames(lean(), 0.1);
            rig.pane.refresh();
        }
        assertTrue(rig.pane.liveActive());
        assertTrue(storedAt(rig, settings, 1, 1), "the written cell's mark is saved");
        rig.ecu.undoTo(VeAutotuneTestModel.image(METRIC));
        rig.context.fireConfigImageChanged(rig.ecu.working);
        double start = rig.time;
        double ended = Double.NaN;
        double gone = Double.NaN;
        while (rig.time < start + 20 && Double.isNaN(gone)) {
            rig.frames(lean(), VeAutotunePane.TEST_FRAME_SECONDS);
            rig.pane.refresh();
            if (Double.isNaN(ended) && !rig.pane.liveActive()) {
                ended = rig.time;
            }
            if (!storedAt(rig, settings, 1, 1)) {
                gone = rig.time;
            }
        }
        System.out.println(String.format(java.util.Locale.ROOT, "undo: ended at +%.2f s, mark gone from the "
            + "settings at +%.2f s: '%s'", ended - start, gone - start, rig.pane.liveState.getText()));
        return new double[]{ended, gone};
    }

    /**
     * marks-6: a session the tool ends by itself (Undo brought the starting VE back) saves the marks it dropped at
     * once, as Stop does, not at the next 15 s save.
     */
    @Test
    void aSessionTheToolEndsItselfSavesItsMarksAtOnce() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeAutotuneLivePaneTest.Rig rig = marked(ini, settings);
            double[] times = undoEndsTheSession(rig, settings);
            assertFalse(rig.pane.liveActive(), "ended by itself");
            assertTrue(rig.pane.liveState.getText().startsWith("Live tuning stopped: Undo brought the starting VE "
                + "back."), rig.pane.liveState.getText());
            assertNull(mark(rig, 1, 1), "Undo dropped the mark");
            assertFalse(Double.isNaN(times[1]), "the settings lost the mark");
            assertTrue(times[1] - times[0] < 0.5, "saved at once: ended " + times[0] + ", saved " + times[1]);
        });
    }

    /**
     * [tag:ve_changed_count] After Undo ends the session, the line says what the tables hold once they were read
     * again: no cell changed, and nothing was; never both "1 cell changed" and "Nothing was changed."
     */
    @Test
    void afterUndoEndsTheSessionTheLineSaysNoCellChanged() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeAutotuneLivePaneTest.Rig rig = marked(ini, settings);
            undoEndsTheSession(rig, settings);
            rig.frames(lean(), 1);
            rig.pane.refresh();
            String line = rig.pane.liveState.getText();
            assertEquals(VeAutotuneTestModel.REAR_VE + 0.0, rig.pane.tunesForUnitTest().get(0).ve.values[1][1], 1e-9,
                "the tables hold the starting VE");
            assertFalse(line.contains("cell changed,") && line.contains("Nothing was changed."), line);
            assertTrue(line.startsWith("Live tuning stopped: Undo brought the starting VE back. Rear: no cell changed; "
                + "Front: no cell changed. Nothing was changed."), line);
        });
    }

    /**
     * One drive leaves marks; the next drive, from the VE it left, runs once with those marks stored and once with
     * none. Every VE write, with its time and both tables, digested as the earlier write digests are: the marks change
     * no write.
     */
    @Test
    void theMarksChangeNoWrite() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            ConfigurationImage[] left = new ConfigurationImage[1];
            drive(ini, VeAutotuneTestModel.image(METRIC), settings, left);
            List<String> none = drive(ini, left[0], new Node(), null);
            List<String> stored = drive(ini, left[0], settings, null);
            assertTrue(none.size() > 2, "writes: " + none);
            assertEquals(none.size(), stored.size());
            assertEquals(String.join(";", none).hashCode(), String.join(";", stored).hashCode());
            assertEquals(none, stored);
        });
    }

    /**
     * Live tuning on target at 3000 RPM, 30 kPa (a cell never written), then lean, on target, rich and lean again
     * across three cells; every VE write the ECU takes, as text.
     * @param left takes the VE the drive leaves; null on a drive that starts with the marks of the drive before
     */
    private static List<String> drive(IniFileModel ini, ConfigurationImage image, Node settings,
                                      ConfigurationImage[] left) {
        VeAutotuneLivePaneTest.Rig rig = rig(ini, image, settings);
        if (left == null && settings.getConfig().containsKey(VeCellMemory.NODE)) {
            assertNotNull(mark(rig, 1, 1), "touched, in force");
        }
        List<String> writes = new ArrayList<>();
        rig.frames(lean(), 1);
        rig.pane.start.doClick();
        assertTrue(rig.pane.liveActive());
        int edits = rig.ecu.edits;
        for (int step = 0; step < 132; step++) {
            Map<String, Double> frame;
            if (step < 12) {
                frame = frame(METRIC, 3000, 30, 1.0, 1.0);
            } else if (step < 42) {
                frame = VeAutotuneLivePaneTest.leanAt(rig, 2000, 50, 1, 1, 1.08);
            } else if (step < 62) {
                frame = fixed();
            } else if (step < 102) {
                frame = VeAutotuneLivePaneTest.leanAt(rig, 3000, 70, 2, 2, 0.95);
            } else {
                frame = VeAutotuneLivePaneTest.leanAt(rig, 4000, 90, 3, 3, 1.05);
            }
            rig.frames(frame, 0.5);
            if (rig.ecu.edits != edits) {
                edits = rig.ecu.edits;
                VeAutotune rear = new VeAutotune(ini, rig.ecu.working, ini.getVeAnalyzeMaps().get(0));
                VeAutotune front = new VeAutotune(ini, rig.ecu.working, ini.getVeAnalyzeMaps().get(1));
                writes.add(Math.round(rig.time * 1000) + ":" + java.util.Arrays.deepToString(rear.ve.values) + "/"
                    + java.util.Arrays.deepToString(front.ve.values));
            }
        }
        rig.pane.start.doClick();
        assertFalse(rig.pane.liveActive());
        if (left != null) {
            assertNotNull(mark(rig, 1, 1), "touched");
            left[0] = rig.ecu.working.clone();
        }
        return writes;
    }
}
