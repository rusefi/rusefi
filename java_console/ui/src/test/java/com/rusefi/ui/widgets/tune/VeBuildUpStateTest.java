package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_fill_mark] The fill mark and the cell box's line show a change BUILDING UP, and nothing of the kind where no
 * change builds: inside the band, while a just changed cell is checked, while it waits for trims, and where live
 * tuning takes no more fuel out of a cell that wants less. What the line says of a building change (what the cell
 * wants after the limits, how much of its data is there, both rounded down), in quarters for the mark, and the AFR
 * error view's line. Display only.
 */
class VeBuildUpStateTest {
    private static final boolean METRIC = true;
    /** 50 kPa, 2000 rpm: a light-load cell. */
    private static final int ROW = 1;
    private static final int COL = 1;
    /** The owner's default band with the old limits' 5 % step: a step limit that a test can reach. */
    private static final VeLimits BAND_TWO = VeOldLimits.LIMITS.withDoneWithin(2);

    private static VeAutotune rear() {
        try {
            IniFileModel ini = VeAutotuneTestModel.ini();
            return new VeAutotune(ini, VeAutotuneTestModel.image(METRIC), ini.getVeAnalyzeMaps().get(0));
        } catch (IniParsingException e) {
            throw new AssertionError(e);
        }
    }

    /** One table whose every cell is the proposal given. */
    private static final class One implements VeTableCells.Source {
        final VeAutotune tune = rear();
        final VeLimits limits;
        VeCellProposal cell;
        boolean noFuelOut;

        One(VeLimits limits) {
            this.limits = limits;
            tune.setLimits(limits);
        }

        @Override
        public int count() {
            return 1;
        }

        @Override
        public VeAutotune tune(int table) {
            return tune;
        }

        @Override
        public VeCellProposal proposal(int table, int row, int col) {
            return cell;
        }

        @Override
        public double sinceStart(int table, int row, int col) {
            return Double.NaN;
        }

        @Override
        public boolean live() {
            return false;
        }

        @Override
        public VeLimits limits() {
            return limits;
        }

        @Override
        public long stamp() {
            return 0;
        }

        @Override
        public boolean takesNoFuelOut(int table) {
            return noFuelOut;
        }

        /** The fill mark the table takes for the cell. */
        double fill() {
            VeTableCells cells = new VeTableCells(this, () -> 0);
            cells.refresh((t, r, c) -> { });
            return cells.tables[0].fill[ROW][COL];
        }

        String line(VeTableCells.View view) {
            return VeCockpit.detail(this, 0, ROW, COL, view);
        }

        String line() {
            return line(VeTableCells.View.CHANGE);
        }
    }

    /**
     * A proposal of a cell at VE 50 with this weight and full measured need; an updated one writes the blended step.
     */
    private static VeCellProposal cell(VeCellProposal.Status status, double weight, double need, double wanted,
                                       boolean checking) {
        double old = 50;
        double newVe = status == VeCellProposal.Status.UPDATED ? old * (1 + wanted / 100) : old;
        return new VeCellProposal(status, 1 + need / 100, 0.01, weight, weight * 0.04, 0, wanted, old, 0, old, false,
            newVe, need, checking);
    }

    private static VeCellProposal collecting(double weight, double need, double wanted) {
        return cell(VeCellProposal.Status.LOW_DATA, weight, need, wanted, false);
    }

    private static VeCellProposal updated(double weight, double need, double wanted) {
        return cell(VeCellProposal.Status.UPDATED, weight, need, wanted, false);
    }

    @Test
    void aCellInsideItsBandShowsNoFillAndSaysItIsInsideTheBand() {
        One one = new One(BAND_TWO);
        // 1 % lean, mostly the neighbours' data: inside the 2 % band, not done yet.
        one.cell = collecting(12, 1.0, 0.48);
        assertEquals(0, one.fill(), 0, "no change builds inside the band");
        assertEquals("Inside the band · no change", one.line());
    }

    @Test
    void aCellJustChangedAndBeingCheckedShowsNoFill() {
        One one = new One(BAND_TWO);
        // A live write keeps half of the data: at 12.5 the mark would start half full and grow while only checked.
        for (double weight : new double[]{12.5, 25, 50}) {
            one.cell = cell(VeCellProposal.Status.LOW_DATA, weight, 0.1, 0.05, true);
            assertEquals(0, one.fill(), 0, "weight " + weight);
            assertEquals("Changed · checking", one.line(), "weight " + weight);
        }
    }

    @Test
    void aCellThatWaitsForTheTrimsShowsNeitherFillNorLine() {
        One one = new One(BAND_TWO);
        for (VeCellProposal.TrimHold hold : new VeCellProposal.TrimHold[]{VeCellProposal.TrimHold.UNREAD,
            VeCellProposal.TrimHold.MISMATCH}) {
            one.cell = updated(25, -4, -4).unread(hold);
            assertTrue(one.cell.waitsForTrims());
            assertEquals(0, one.fill(), 0, hold.name());
            assertEquals("", one.line(), hold.name());
        }
    }

    @Test
    void whereLiveTuningTakesNoMoreFuelOutALeanerCellShowsNoFillAndSaysSoShortly() {
        One one = new One(BAND_TWO);
        one.cell = updated(10, -4, -4);
        assertEquals(1, one.fill(), 0, "while fuel is taken out the change is due");
        assertEquals("Wants -4.0 % · data 100 %", one.line());
        one.noFuelOut = true;
        assertEquals(0, one.fill(), 0, "no fuel is taken out: no change builds");
        assertEquals("No more fuel taken out", one.line());
        one.cell = updated(10, 4, 4);
        assertEquals(1, one.fill(), 0, "fuel is still added");
        assertEquals("Wants +4.0 % · data 100 %", one.line());
    }

    /**
     * The reviewer's box: 8 % lean at 90 % of its data. The line says the change the cell wants; the status above it
     * gives no second number for the same change (it said "Changing: +7.2 % next", the blended share).
     */
    @Test
    void theStatusGivesNoSecondNumberForTheChangeTheLineSays() {
        One one = new One(VeLimits.DEFAULTS.withDoneWithin(2));
        one.cell = updated(9, 8, 7.2);
        assertEquals("Wants +8.0 % · data 90 %", one.line());
        String status = VeCockpit.cellStatus(one, 0, ROW, COL).text;
        assertEquals("Changing with Apply", status);
        assertFalse(status.contains("%"), status);
    }

    /**
     * The reviewer's trace (4000 rpm, 90 kPa, a wideband reading 10 % lean on every frame, the owner's 2 % band): in a
     * warning row a written cell offers the larger of its two additions and is due by either one's weight. Every write
     * of the aimed cell goes out with its line at "data 100 %" (one went out at "data 80 %", due by all of the cell's
     * data while the line counted the other proposal).
     */
    @Test
    void everyWriteAtAHoldGoesOutWithTheLineAtAllOfItsData() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeLimits.DEFAULTS.withDoneWithin(2).save(settings);
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                null, settings);
            rig.ecu.running = true;
            int row = 3;
            int col = 3;
            double before = rig.rear(row, col);
            List<String> writes = new ArrayList<>();
            for (int i = 0; i < 150; i++) {
                if (i == 10) {
                    rig.pane.start.doClick();
                    assertTrue(rig.pane.liveActive(), rig.notes.toString());
                }
                Map<String, Double> point = frame(METRIC, 4000, 90, 1.10, 1.10);
                point.put("currentVe", rig.rear(row, col));
                point.put("ve2value", VeOldLimits.tune(new VeAutotune(rig.ini, rig.ecu.ram,
                    rig.ini.getVeAnalyzeMaps().get(1))).ve.values[row][col]);
                rig.frames(point, 0.1);
                double ve = rig.rear(row, col);
                VeTableCells cells = rig.pane.tableView.cells();
                cells.invalidate();
                cells.refresh((t, r, c) -> {
                });
                String line = VeCockpit.detail(cells.source(), 0, row, col, VeTableCells.View.CHANGE);
                if (ve != before) {
                    writes.add(String.format(java.util.Locale.ROOT, "%.1f s %+.2f %% '%s'", rig.time,
                        (ve / before - 1) * 100, line));
                    if (line.contains("data ")) {
                        assertTrue(line.contains("data 100 %"), "a write below all of its data: " + writes);
                    }
                }
                before = ve;
            }
            assertTrue(writes.size() >= 4, writes.toString());
        });
    }

    /**
     * [tag:ve_done_measured] The reviewer's case: a cell written once (6 % lean), after which the wideband reads 3 %
     * rich on every frame. The box says "Changed · checking" only while the readings since the change are too few to
     * judge; once they can be judged it says what they measure, never "checking" beside a measured error outside the
     * band (it did for 12 s of 25 while removals went out).
     */
    @Test
    void aCheckedCellSaysWhatItsReadingsSinceTheChangeMeasureOnceTheyCanBeJudged() throws Exception,
            IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            VeLimits.DEFAULTS.withDoneWithin(2).save(settings);
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                null, settings);
            rig.ecu.running = true;
            int row = 1;
            int col = 2;
            double start = rig.rear(row, col);
            for (int i = 0; i < 10; i++) {
                rig.frames(VeNoFuelOutPaneTest.at(rig, 3000, 50, row, col, 1.06, true), 0.1);
            }
            rig.pane.start.doClick();
            for (int i = 0; i < 100 && rig.rear(row, col) == start; i++) {
                rig.frames(VeNoFuelOutPaneTest.at(rig, 3000, 50, row, col, 1.06, true), 0.1);
            }
            assertNotEquals(start, rig.rear(row, col), "written once");
            int checking = 0;
            int measured = 0;
            for (int k = 0; k < 250; k++) {
                rig.frames(VeNoFuelOutPaneTest.at(rig, 3000, 50, row, col, 0.97, false), 0.1);
                VeTableCells cells = rig.pane.tableView.cells();
                cells.invalidate();
                cells.refresh((t, r, c) -> {
                });
                double error = cells.tables[0].error[row][col];
                String line = VeCockpit.detail(cells.source(), 0, row, col, VeTableCells.View.ERROR);
                String what = String.format(java.util.Locale.ROOT, "%.1f s: error %+.1f, '%s'", rig.time, error, line);
                if (line.startsWith(VeCockpit.CHECKING)) {
                    checking++;
                    assertFalse(Double.isFinite(error), what + ": checking beside a measured error");
                }
                if (line.startsWith(VeCockpit.MEASURED)) {
                    measured++;
                    assertTrue(line.startsWith(String.format(java.util.Locale.ROOT, VeCockpit.MEASURED_FORMAT, error)),
                        what);
                }
            }
            assertTrue(checking > 0 && measured > 0, checking + " checking, " + measured + " measured");
        });
    }

    /** Mutant D01: the data share is rounded down, so it never says more is there than is: 10.9 of 25 is 43 %. */
    @Test
    void theDataShareIsRoundedDown() {
        One one = new One(BAND_TWO);
        one.cell = collecting(10.9, 2.5, 2.5);
        assertEquals(25, one.tune.fullWeight(0.025), 0);
        assertEquals("Wants +2.5 % · data 43 %", one.line());
    }

    /**
     * Mutant D07: a change as large as the step limit lets is a change, also where that step is smaller than the band:
     * with a 1 % step and a 2 % band a cell 3 % lean wants +1.0 %.
     */
    @Test
    void aStepSmallerThanTheBandStillBuilds() {
        One one = new One(VeLimits.DEFAULTS.withPercents(new double[]{1, 1, 15, 6, 1, 30}).withDoneWithin(2));
        one.cell = collecting(8, 3, 1);
        assertEquals("Wants +1.0 % · data 80 %", one.line());
    }

    /** Mutant D08: a removal the ECU's trim cuts shows the step that goes out, not the whole need. */
    @Test
    void aCutRemovalShowsTheStepThatGoesOut() {
        One one = new One(BAND_TWO);
        one.cell = updated(25, -5, -5).heldByTrim(VeCellProposal.TrimHold.CUT, 49.5, -0.04, true);
        assertEquals(VeCellProposal.Status.LIMITED, one.cell.status);
        assertEquals(-1.0, one.cell.offeredPercent, 1e-9);
        assertTrue(one.line().startsWith("Wants -1.0 %"), one.line());
    }

    /**
     * Mutant D16: a lean high-load cell being checked names the band that holds there, the smaller lean one
     * ({@link VeAutotune#DEADBAND}), not the setting.
     */
    @Test
    void aLeanHighLoadCellBeingCheckedNamesTheBandThatHoldsThere() {
        One one = new One(VeLimits.DEFAULTS.withDoneWithin(2));
        one.cell = cell(VeCellProposal.Status.LOW_DATA, 25, 0.3, 0.3, true);
        int high = VeAutotuneTestModel.LOAD_BINS_KPA.length - 1;
        assertTrue(one.tune.guardedRows(one.limits)[high]);
        String sentence = new VeTableCells(one, () -> 0).sentence(0, high, COL);
        assertTrue(sentence.contains("(± 0.5 % AFR error)"), sentence);
    }

    /** The box's tooltip says why the data share jumps: a cell 3 % or more off needs less data. */
    @Test
    void theBoxTooltipSaysACellFarOffNeedsLessData() {
        assertTrue(VeCellTarget.TIP.contains("a cell 3 % or more off needs less data, so the share jumps there"),
            VeCellTarget.TIP);
    }

    @Test
    void withTooLittleDataTheLineSaysCollectingAndNoNumberForTheChange() {
        One one = new One(VeOldLimits.LIMITS);
        // The review's P6: weight 4, below the minimum, 0.4 % lean.
        one.cell = collecting(4, 0.4, 0.064);
        assertEquals("Collecting · data 16 %", one.line());
        // 6 % lean: full at 10; the mark may build.
        one.cell = collecting(3, 6, 1.8);
        assertEquals("Collecting · data 30 %", one.line());
        assertEquals(0.25, one.fill(), 0);
    }

    @Test
    void aBuildingCellSaysTheWholeChangeItWantsAfterTheLimitsAndHowMuchOfItsDataIsThere() {
        One one = new One(BAND_TWO);
        one.cell = updated(10, 2, 0.8);
        assertEquals("Wants +2.0 % · data 40 %", one.line(), "the whole need, not the blended step");
        // Far off (4 %): full at 10, so 5 is half of its data.
        one.cell = updated(5, 4, 2);
        assertEquals("Wants +4.0 % · data 50 %", one.line());
        // 8 % lean with a 5 % step: a write at full data makes 5 %.
        one.cell = updated(5, 8, 4);
        assertEquals("Wants +5.0 % · data 50 %", one.line());
        one.cell = updated(5, -8, -4);
        assertEquals("Wants -5.0 % · data 50 %", one.line());
        // Collecting with a blended step below the smallest written: the line never says less than that step.
        One tight = new One(VeOldLimits.LIMITS);
        tight.cell = collecting(6, 0.6, 0.144);
        assertEquals("Wants +0.6 % · data 24 %", tight.line());
    }

    @Test
    void theDataShareAndTheMarkRoundDownAndAreFullOnlyOnceTheChangeIsDue() {
        One one = new One(BAND_TWO);
        one.cell = updated(10, 2, 0.8);
        assertEquals(0.25, one.fill(), 0, "40 % of the data: a quarter, not more");
        one.cell = updated(24.9, 2, 1.99);
        assertEquals("Wants +2.0 % · data 99 %", one.line(), "never 100 % before the change is due");
        assertEquals(0.75, one.fill(), 0);
        one.cell = updated(25, 2, 2);
        assertEquals("Wants +2.0 % · data 100 %", one.line());
        assertEquals(1, one.fill(), 0);
        one.cell = updated(50, 2, 2);
        assertEquals("Wants +2.0 % · data 100 %", one.line(), "never above 100 %");
        assertEquals(1, one.fill(), 0, "never above full");
        for (double weight = 0.5; weight <= 30; weight += 0.5) {
            one.cell = updated(weight, 2, 2 * Math.min(1, weight / 25));
            double fill = one.fill();
            assertEquals(Math.rint(fill * 4), fill * 4, 1e-12, "quarters at weight " + weight);
            assertEquals(weight >= 25, fill == 1, "full only when due, weight " + weight);
            assertTrue(fill <= weight / 25, "rounded down at weight " + weight);
        }
    }

    @Test
    void inTheAfrErrorViewTheLineGivesTheProgressFirstThenOnlyTheAfrDifference() {
        One one = new One(BAND_TWO);
        one.cell = updated(10, 2, 0.8);
        assertEquals("Wants +2.0 % · data 40 % · (+0.020 λ)", one.line(VeTableCells.View.ERROR));
        one.cell = collecting(12, 1.0, 0.48);
        assertEquals("Inside the band · no change · (+0.010 λ)", one.line(VeTableCells.View.ERROR));
        one.cell = cell(VeCellProposal.Status.WITHIN_DEADBAND, 30, 0.3, 0.3, false);
        assertEquals("Average 0.3 % lean · band ± 2 % · (+0.003 λ)", one.line(VeTableCells.View.ERROR), "done");
        one.cell = collecting(3, 6, 1.8);
        assertEquals("Collecting · data 30 %", one.line(VeTableCells.View.ERROR), "no error to say yet");
    }

    /**
     * new-1: on a cell's last step of a session the box gives the change that step makes, as the sentence and the
     * tooltip do, not the whole change the cell asks for.
     */
    @Test
    void theLastStepOfASessionShowsTheChangeItMakes() {
        One one = new One(BAND_TWO);
        double old = 50;
        one.cell = new VeCellProposal(VeCellProposal.Status.SESSION_LIMIT, 1.18, 0.01, 30, 1.2, 0, 18, old, 0, old,
            false, old * 1.044, 18, false);
        assertTrue(VeCockpit.lastStep(one.cell));
        assertEquals(4.4, one.cell.offeredPercent, 1e-9);
        assertTrue(one.line().startsWith("Wants +4.4 % · data "), one.line());
    }

    /**
     * What a narrowing box DRAWS of the line: the whole line where it fits, then without the AFR bracket, then without
     * the leading word, then the data share alone; the data share is never cut, and nothing is cut with "...".
     */
    @Test
    void onANarrowBoxTheAfrBracketGoesFirstNeverTheDataShare() throws Exception {
        String whole = "Wants +12.4 % · data 100 % · (+1.81 AFR)";
        String progress = "Wants +12.4 % · data 100 %";
        String change = "+12.4 % · data 100 %";
        String shortest = "data 100 %";
        SwingUtilities.invokeAndWait(() -> {
            VeCellTarget box = new VeCellTarget();
            List<String> drawn = new ArrayList<>();
            for (int width = 400; width >= 80; width -= 10) {
                box.setSize(width, 220);
                box.show(new VeCellTarget.Target("", aim(), "+12.4", null, VeCockpit.MORE_NEXT,
                    VeStatus.Level.WAITING, whole));
                paint(box);
                assertEquals(1, box.detailTextsForUnitTest().size());
                String text = box.detailTextsForUnitTest().get(0);
                assertTrue(text.equals(whole) || text.equals(progress) || text.equals(change) || text.equals(shortest),
                    width + " px draws: " + text);
                drawn.add(text);
            }
            assertEquals(whole, drawn.get(0), "the whole line where it fits");
            assertTrue(drawn.contains(progress), "the bracket left out first: " + drawn);
            assertTrue(drawn.contains(change), "then the leading word: " + drawn);
            assertTrue(drawn.indexOf(progress) < drawn.indexOf(change), "in that order: " + drawn);
            assertEquals(shortest, drawn.get(drawn.size() - 1), "then the change, never the data share");
        });
    }

    /**
     * A compact box (Settings open, or 1600x900 at 150 %) leaves out the line with the distances from the cell, and
     * still draws the cell's line under it.
     */
    @Test
    void aCompactBoxStillDrawsTheLineAndLeavesOutTheDistancesFirst() throws Exception {
        String line = "Wants +4.0 % · data 50 %";
        SwingUtilities.invokeAndWait(() -> {
            VeCellTarget box = new VeCellTarget();
            for (boolean compact : new boolean[]{false, true}) {
                box.setCompact(compact);
                box.setSize(260, 200);
                box.show(new VeCellTarget.Target("", aim(), "+4.0", null, VeCockpit.MORE_NEXT, VeStatus.Level.WAITING,
                    line));
                paint(box);
                assertEquals(Collections.singletonList(line), box.detailTextsForUnitTest(), "compact " + compact);
                assertEquals(compact ? 0 : 1, box.offsetsForUnitTest().size(), "compact " + compact);
                Rectangle detail = box.detailsForUnitTest().get(0);
                for (Rectangle status : box.statusesForUnitTest()) {
                    assertFalse(detail.intersects(status), "compact " + compact + ": the line above the status");
                }
            }
        });
    }

    @Test
    void theBoxKeepsTheDetailLineReservedInEveryStateSoTheStatusStaysInside() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCellTarget box = new VeCellTarget();
            box.setSize(240, 220);
            int bottom = box.getHeight() - box.getInsets().bottom;
            box.show(new VeCellTarget.Target("", aim(), "+0.8", null, "Changing: +0.8 % next",
                VeStatus.Level.WAITING));
            paint(box);
            Rectangle without = new Rectangle(box.statusesForUnitTest().get(0));
            Rectangle cell = new Rectangle(box.boxesForUnitTest().get(0));
            assertTrue(without.y + without.height <= bottom, without + " below " + bottom);
            box.show(new VeCellTarget.Target("", aim(), "+0.8", null, "Changing: +0.8 % next",
                VeStatus.Level.WAITING, "Wants +2.0 % · data 40 %"));
            paint(box);
            Rectangle with = box.statusesForUnitTest().get(0);
            assertEquals(without, with, "the status keeps its place");
            assertEquals(cell, box.boxesForUnitTest().get(0), "the box keeps its size");
            Rectangle detail = box.detailsForUnitTest().get(0);
            assertTrue(detail.y + detail.height <= with.y + 1, detail + " over " + with);
        });
    }

    @Test
    void aBlankAfrErrorShowsADashInTheBoxNeverZero() throws Exception {
        VeTableViewTest.onEdt(() -> {
            VeTableView view = VeTableViewTest.view(new VeTableViewTest.Fake(), new Node(),
                new VeTableViewTest.Clock());
            VeCellGrid rear = view.grids.get(0);
            for (int i = 0; i <= 30; i++) {
                rear.steadyPoint(i * 0.1, 3000, 70);
            }
            assertTrue(rear.steadyAim().hasPoint());
            view.setView(VeTableCells.View.ERROR);
            assertEquals("", rear.cellText(rear.steadyAim().row(), rear.steadyAim().column()));
            assertEquals("-", VeCockpit.targetOf(rear, view.cells().source(), "").value, "too little data to say");
            view.setView(VeTableCells.View.CHANGE);
            // A cell with no change is blank in the Change % view, in the table and in the box alike.
            assertEquals("", rear.cellText(rear.steadyAim().row(), rear.steadyAim().column()));
            assertEquals("", VeCockpit.targetOf(rear, view.cells().source(), "").value, "no change");
        });
    }

    @Test
    void aCellRepaintsWhenOnlyItsFillAndItsBandChange() {
        VeAutotune tune = VeOldLimits.tune(rear());
        // 1 % lean between the 2000 and 3000 rpm columns: the 2000 rpm cell has only its neighbour's data (a corner
        // of 0.2, below a hit), weight 10.
        Map<String, Double> point = frame(METRIC, 2800, 50, 1.01, 1.01);
        for (int i = 0; i < 50; i++) {
            assertTrue(tune.sample(point, true, VeAutotune.NOMINAL_FRAME_SECONDS));
        }
        VeTableCells cells = VeTestCells.of(VeOldLimits.LIMITS, tune);
        cells.refresh((t, r, c) -> { });
        VeTableCells.Table table = cells.tables[0];
        assertEquals(VeCellProposal.Status.LOW_DATA, tune.proposal(ROW, COL).status);
        assertTrue(table.fill[ROW][COL] > 0, "outside 0.5 %: a change builds");
        assertFalse(table.inBand[ROW][COL]);
        double seconds = table.seconds[ROW][COL];

        tune.setBandInForce(2);
        cells.invalidate();
        List<String> repainted = new ArrayList<>();
        cells.refresh((t, r, c) -> repainted.add(r + "," + c));
        assertEquals(VeCellProposal.Status.LOW_DATA, tune.proposal(ROW, COL).status, "the same status");
        assertEquals(seconds, table.seconds[ROW][COL], 0, "the same data");
        assertEquals(0, table.fill[ROW][COL], 0, "inside 2 %: no change builds");
        assertTrue(table.inBand[ROW][COL]);
        assertTrue(repainted.contains(ROW + "," + COL), "repainted: " + repainted);
    }

    @Test
    void theBandTypedWhileLiveTakesEffectAlsoWhenAnotherEntryIsInvalid() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<VeLimits> given = new ArrayList<>();
            VeLimitsPanel panel = new VeLimitsPanel(VeOldLimits.LIMITS, false, given::add);
            panel.fields[VeLimits.Setting.STEP.ordinal()].setText("x");
            assertTrue(given.isEmpty());
            panel.setEditable(false);
            panel.doneWithin.setText("3");
            assertFalse(given.isEmpty(), "the band went in force");
            assertEquals(VeOldLimits.LIMITS.withDoneWithin(3), given.get(given.size() - 1), "only the band changes");
        });
    }

    @Test
    void theTextsNameTheBandAsTheSettingDoesAndSayWhatTheAfrErrorIs() throws Exception {
        String means = "with the ECU's own corrections (closed loop, trims) taken out";
        assertEquals("Live tuning is writing with these limits. Press Stop to change them. The leave-alone band "
            + "can change now and takes effect at once.", VeLimitsPanel.LOCKED);
        String text = VeLimitsPanel.DONE_WITHIN_TEXT;
        assertTrue(text.contains("AFR error: the cell's own fuel, closed loop and trims taken out."), text);
        // [tag:ve_warning_rows_text] The default limits without a table: MAP from 75 kPa.
        assertTrue(text.contains("From 75 kPa up a lean cell gets fuel once over 0.5 % lean (or over "
            + "this band, if smaller)."), text);
        assertFalse(text.contains("At high load"), "the rule's rows are the warning rows " + text);
        assertTrue(VeLiveWindow.LEAN_KEEPS_FUEL.contains("from 75 kPa up"), VeLiveWindow.LEAN_KEEPS_FUEL);
        assertFalse(text.contains("as soon as"), text);
        assertTrue(VeLimitsPanel.DONE_WITHIN_TIP.contains(means), "the tooltip says it whole");

        // Checking: the band as the setting names it, with the value in force.
        One one = new One(BAND_TWO);
        one.cell = cell(VeCellProposal.Status.LOW_DATA, 25, 0.1, 0.05, true);
        VeTableCells cells = new VeTableCells(one, () -> 0);
        assertEquals("Checking: the fuel here was just changed, and the data it kept says it is right; it is done once "
            + "readings taken since the change show it inside the leave-alone band (± 2 % AFR error).",
            cells.sentence(0, ROW, COL));
        // The done hold: the band in force (1 %), not the one of the limits asked with (0.5 %).
        One held = new One(VeOldLimits.LIMITS);
        held.tune.setBandInForce(1);
        held.cell = cell(VeCellProposal.Status.WITHIN_DEADBAND, 50, -0.7, -0.7, false).heldDone();
        assertEquals("Done: the fuel here came inside the leave-alone band (± 1 % AFR error) and now needs about 0.7 % "
                + "less. A done cell stays done while it needs less than 2 % less, until twice as much data has come "
                + "in or a cell next to it changes; no fuel is taken out meanwhile. Fuel is still added as soon as it "
                + "needs more than 1 % more.",
            new VeTableCells(held, () -> 0).sentence(0, ROW, COL));

        VeTableViewTest.onEdt(() -> {
            VeTableView view = VeTableViewTest.view(new VeTableViewTest.Fake(), new Node(),
                new VeTableViewTest.Clock());
            String tip = view.views.get(VeTableCells.View.ERROR).getToolTipText();
            assertTrue(tip.contains(means), tip);
            assertTrue(tip.contains("so a cell that closed loop holds on target still shows its error"), tip);
            assertTrue(tip.contains("blue and + "), tip);
            assertTrue(tip.contains("orange and - "), tip);
            assertFalse(tip.contains("grey"), "the band's colour is the cell's plain colour in every theme: " + tip);
        });
        SwingUtilities.invokeAndWait(() -> {
            try {
                VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(VeAutotuneTestModel.ini(),
                    VeAutotuneTestModel.image(METRIC), null, new Node());
                String limits = rig.pane.limitsLine.getToolTipText();
                assertTrue(limits.contains("Open Settings to change these limits or the band."), limits);
            } catch (IniParsingException e) {
                throw new AssertionError(e);
            }
        });
    }

    private static VeCellAim aim() {
        return VeCellAim.of(VeCellAim.Axis.rpm(new Double[]{1000.0, 1500.0, 2000.0, 2500.0}, 4),
            VeCellAim.Axis.load(new Double[]{30.0, 40.0, 50.0}, 3, "kPa", 1), 1650, 37);
    }

    private static void paint(VeCellTarget box) {
        BufferedImage image = new BufferedImage(box.getWidth(), box.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            box.paint(g);
        } finally {
            g.dispose();
        }
    }
}
