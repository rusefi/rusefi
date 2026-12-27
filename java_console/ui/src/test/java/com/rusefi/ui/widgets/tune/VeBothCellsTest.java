package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** [tag:ve_both_done] The band of a done cell for both cylinders, and the other cylinder's line; no window, no pane. */
class VeBothCellsTest {
    private static final int REAR = 0;
    private static final int FRONT = 1;
    private static final String[] NAMES = {"Rear", "Front"};
    /** 50 kPa, 2000 rpm: below high load with every setting used here. */
    private static final int ROW = 1;
    private static final int COL = 1;
    private static final VeLimits BAND_TWO = VeOldLimits.LIMITS.withDoneWithin(2);
    private static final List<String> HOLD_CURES = Arrays.asList(VeCockpit.COLLECTING, VeCockpit.MORE_NEXT,
        VeCockpit.LESS_SOON, VeCockpit.LESS_DUE, VeCockpit.LESS_NEXT);

    /** Two real tables, each with one settable proposal for all of its cells, and what the pane knows of them. */
    private static final class Two implements VeTableCells.Source, VeBothCells.Cylinders {
        final VeAutotune[] tunes = new VeAutotune[2];
        final VeCellProposal[] cells = {done(), done()};
        final double[] dueShare = {0.5, 0.5};
        final boolean[] noFuelOut = new boolean[2];
        final String[] lasting = new String[2];
        VeLimits limits = BAND_TWO;
        double sinceStart = 0;
        boolean live = true;
        boolean writing = true;
        VeCellMemory.Mark mark;

        Two() {
            this(VeAutotuneTestModel.image(true));
        }

        Two(ConfigurationImage image) {
            try {
                IniFileModel ini = VeAutotuneTestModel.ini();
                for (int t = 0; t < 2; t++) {
                    tunes[t] = new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(t));
                    tunes[t].setLimits(limits);
                }
            } catch (IniParsingException e) {
                throw new AssertionError(e);
            }
        }

        @Override
        public int count() {
            return 2;
        }

        @Override
        public VeAutotune tune(int table) {
            return tunes[table];
        }

        @Override
        public VeCellProposal proposal(int table, int row, int col) {
            return cells[table];
        }

        @Override
        public double sinceStart(int table, int row, int col) {
            return sinceStart;
        }

        @Override
        public boolean live() {
            return live;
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
            return noFuelOut[table];
        }

        @Override
        public double dueShare(int table, int row, int col) {
            return dueShare[table];
        }

        @Override
        public VeCellMemory.Mark remembered(int table, int row, int col) {
            return mark;
        }

        @Override
        public boolean writing() {
            return writing;
        }

        @Nullable
        @Override
        public String lasting(int table) {
            return lasting[table];
        }

        VeCellAim aim(int table, int row, int col) {
            Double[] x = tunes[table].ve.x;
            Double[] y = tunes[table].ve.y;
            return VeCellAim.of(VeCellAim.Axis.rpm(x, x.length), VeCellAim.Axis.load(y, y.length, "kPa", 1), x[col],
                y[row]);
        }

        String status(int table, int row, int col) {
            return VeCockpit.cellStatus(this, table, row, col).text;
        }

        VeBothCells.Words words(int table, int row, VeCellAim otherAim, boolean otherShown) {
            return VeBothCells.words(this, NAMES[table], table, row, NAMES[1 - table], 1 - table, otherAim, otherShown,
                this);
        }

        VeBothCells.Words words(int table) {
            return words(table, ROW, aim(1 - table, ROW, COL), false);
        }

        /** Rear is done; Front's cell is this one. */
        VeBothCells.Words front(VeCellProposal cell) {
            cells[FRONT] = cell;
            return words(REAR);
        }
    }

    /** A cell at VE 50 with this weight, full need and new VE. */
    private static VeCellProposal cell(VeCellProposal.Status status, double weight, double need, double newVe) {
        return new VeCellProposal(status, 1 + need / 100, 0.01, weight, weight * 0.04, 0, need, 50, 0, 50, false,
            newVe, need, false);
    }

    private static VeCellProposal done() {
        return cell(VeCellProposal.Status.WITHIN_DEADBAND, 30, 1.3, 50);
    }

    private static VeCellProposal more() {
        return cell(VeCellProposal.Status.UPDATED, 10, 3, 51.5);
    }

    private static VeCellProposal less() {
        return cell(VeCellProposal.Status.UPDATED, 10, -3, 48.5);
    }

    private static VeCellProposal collecting() {
        return cell(VeCellProposal.Status.LOW_DATA, 3, 6, 50);
    }

    private static void assertBand(String band, String shortBand, VeStatus.Level level, VeBothCells.Words words) {
        assertEquals(band, words.band);
        assertEquals(shortBand, words.shortBand, band);
        assertEquals(level, words.level, band);
    }

    private static void assertNotDone(VeBothCells.Words words) {
        assertBand("Rear done, Front not done", "Front not done", VeStatus.Level.IDLE, words);
    }

    private static void assertHold(VeBothCells.Words words) {
        assertBand("Rear done - hold for Front", "Hold for Front", VeStatus.Level.WAITING, words);
    }

    @Test
    void everyReasonIsClassified() {
        assertEquals(28, VeRejectReason.values().length, "a new reason: classify it in VeBothCells.holdCures");
        EnumSet<VeRejectReason> cured = EnumSet.noneOf(VeRejectReason.class);
        for (VeRejectReason reason : VeRejectReason.values()) {
            if (VeBothCells.holdCures(reason)) {
                cured.add(reason);
            }
        }
        assertEquals(EnumSet.of(VeRejectReason.DATA_GAP, VeRejectReason.FUEL_CUT, VeRejectReason.IGNITION_CUT,
            VeRejectReason.GEAR_SHIFT, VeRejectReason.ACCEL_ENRICHMENT, VeRejectReason.TRANSIENT,
            VeRejectReason.VE_CHANGED, VeRejectReason.REVERSION), cured);
    }

    @Test
    void bothDone() {
        for (int table : new int[]{REAR, FRONT}) {
            for (boolean writing : new boolean[]{true, false}) {
                for (String lasting : new String[]{null, "wideband not ready"}) {
                    for (int row : new int[]{ROW, 3}) {
                        Two two = new Two();
                        two.writing = writing;
                        Arrays.fill(two.lasting, lasting);
                        VeBothCells.Words words = two.words(table, row, two.aim(1 - table, row, COL), false);
                        assertBand("Both done - move on", "Both done", VeStatus.Level.WORKING, words);
                        assertEquals("", words.line);
                    }
                }
            }
        }
    }

    /** Every status a hold brings on, with the cell and the data share that give it. */
    private static Map<String, VeCellProposal> needsData() {
        Map<String, VeCellProposal> cells = new HashMap<>();
        cells.put(VeCockpit.COLLECTING, collecting());
        cells.put(VeCockpit.MORE_NEXT, more());
        cells.put(VeCockpit.LESS_SOON, less());
        cells.put(VeCockpit.LESS_DUE, less());
        // The step rounds to nothing on the table's grid yet.
        cells.put(VeCockpit.LESS_NEXT, cell(VeCellProposal.Status.UPDATED, 10, -3, 50));
        return cells;
    }

    @Test
    void theOtherNeedsData() {
        assertEquals(5, needsData().size());
        for (Map.Entry<String, VeCellProposal> need : needsData().entrySet()) {
            Two two = new Two();
            two.cells[FRONT] = need.getValue();
            two.dueShare[FRONT] = need.getKey().equals(VeCockpit.LESS_DUE) ? 1 : 0.5;
            assertEquals(need.getKey(), two.status(FRONT, ROW, COL));
            assertHold(two.words(REAR));

            two = new Two();
            two.cells[REAR] = need.getValue();
            two.dueShare[REAR] = need.getKey().equals(VeCockpit.LESS_DUE) ? 1 : 0.5;
            assertBand("Front done - hold for Rear", "Hold for Rear", VeStatus.Level.WAITING, two.words(FRONT));
        }
    }

    @Test
    void aLastingReasonSaysMoveOn() {
        Two two = new Two();
        two.lasting[FRONT] = "wideband not ready";
        VeBothCells.Words words = two.front(collecting());
        assertBand("Rear done - move on", "Move on", VeStatus.Level.WORKING, words);
        assertEquals("wideband not ready", words.line);
        two = new Two();
        two.lasting[REAR] = "wideband not ready";
        two.cells[REAR] = collecting();
        assertBand("Front done - move on", "Move on", VeStatus.Level.WORKING, two.words(FRONT));
    }

    @Test
    void everythingElseIsNotDone() {
        Map<String, VeCellProposal> cells = new HashMap<>();
        VeCellProposal rich = cell(VeCellProposal.Status.UPDATED, 25, -6, 47);
        cells.put(VeCockpit.LIMIT, cell(VeCellProposal.Status.LIMITED, 30, 6, 50));
        cells.put(VeCockpit.SESSION_LIMIT_STATUS, cell(VeCellProposal.Status.SESSION_LIMIT, 30, 6, 50));
        cells.put("Trim -8 % holds it - move on", rich.heldByTrim(VeCellProposal.TrimHold.HELD, 50, -0.08, true));
        cells.put("Trim -8 % holds it - Move trims", rich.heldByTrim(VeCellProposal.TrimHold.HELD, 50, -0.08, false));
        cells.put(VeCockpit.HELD_BY_CORRECTION, rich.heldByTrim(VeCellProposal.TrimHold.HELD, 50, 0, true));
        cells.put(VeCockpit.TRIMS_UNREAD, rich.unread(VeCellProposal.TrimHold.UNREAD));
        cells.put(VeCockpit.TRIMS_MISMATCH, rich.unread(VeCellProposal.TrimHold.MISMATCH));
        cells.put(VeCockpit.HELD, cell(VeCellProposal.Status.REVERSION_HELD, 30, 6, 50));
        cells.put(VeCockpit.LOCKED, cell(VeCellProposal.Status.LOCKED, 30, 6, 50));
        cells.put(VeCockpit.NO_DATA, cell(VeCellProposal.Status.NO_DATA, 0, Double.NaN, 50));
        for (Map.Entry<String, VeCellProposal> cell : cells.entrySet()) {
            Two two = new Two();
            VeBothCells.Words words = two.front(cell.getValue());
            assertEquals(cell.getKey(), two.status(FRONT, ROW, COL));
            assertNotDone(words);
        }
        Two noFuelOut = new Two();
        noFuelOut.noFuelOut[FRONT] = true;
        assertNotDone(noFuelOut.front(rich));
        assertEquals(VeCockpit.NO_FUEL_OUT_STATUS, noFuelOut.status(FRONT, ROW, COL));
        Two apply = new Two();
        apply.sinceStart = Double.NaN;
        assertNotDone(apply.front(more()));
        assertEquals(VeCockpit.CHANGING_WITH_APPLY, apply.status(FRONT, ROW, COL));
        Two stopped = new Two();
        stopped.live = false;
        assertNotDone(stopped.front(more()));
        assertEquals(VeCockpit.CHANGING_WITH_START, stopped.status(FRONT, ROW, COL));
    }

    /** Every pair of a status and a trim hold, with and without a changed value. */
    private static java.util.List<VeCellProposal> everyCell() {
        java.util.List<VeCellProposal> cells = new java.util.ArrayList<>();
        for (VeCellProposal.Status status : VeCellProposal.Status.values()) {
            for (double need : new double[]{6, -6}) {
                for (double newVe : new double[]{50, 50 * (1 + need / 100)}) {
                    VeCellProposal cell = cell(status, 10, need, newVe);
                    for (VeCellProposal.TrimHold hold : VeCellProposal.TrimHold.values()) {
                        switch (hold) {
                            case NONE:
                                cells.add(cell);
                                break;
                            case CUT:
                            case HELD:
                                cells.add(cell.heldByTrim(hold, newVe, -0.08, true));
                                break;
                            default:
                                cells.add(cell.unread(hold));
                        }
                    }
                }
            }
        }
        return cells;
    }

    @Test
    void theAllowListFailsSafe() {
        int holds = 0;
        for (VeCellProposal cell : everyCell()) {
            for (double share : new double[]{0.5, 1}) {
                for (boolean noFuelOut : new boolean[]{false, true}) {
                    Two two = new Two();
                    two.dueShare[FRONT] = share;
                    two.noFuelOut[FRONT] = noFuelOut;
                    String band = two.front(cell).band;
                    String status = two.status(FRONT, ROW, COL);
                    if (band.contains("hold for")) {
                        assertTrue(HOLD_CURES.contains(status), cell.status + " " + cell.trimHold + ": " + status);
                        holds++;
                    } else if (!status.equals(VeCockpit.DONE)) {
                        assertEquals("Rear done, Front not done", band, cell.status + " " + cell.trimHold);
                    }
                }
            }
        }
        assertTrue(holds > 0);
    }

    @Test
    void noFuelOutOnALowDataCell() {
        Two two = new Two();
        two.noFuelOut[FRONT] = true;
        VeCellProposal cell = cell(VeCellProposal.Status.LOW_DATA, 2 * VeAutotune.MIN_WEIGHT, -6, 50);
        VeBothCells.Words words = two.front(cell);
        assertEquals(VeCockpit.COLLECTING, two.status(FRONT, ROW, COL));
        assertNotDone(words);
        assertEquals("No more fuel taken out", words.line);
        two.noFuelOut[FRONT] = false;
        assertHold(two.words(REAR));
    }

    /** A lean cell with the more-fuel limit at 0 %: all of its data is there and no change comes. */
    @Test
    void fullDataWithoutAChange() {
        Two two = new Two();
        two.dueShare[FRONT] = 1;
        assertNotDone(two.front(cell(VeCellProposal.Status.LOW_DATA, 30, 6, 50)));
        two.dueShare[FRONT] = 0.5;
        assertHold(two.words(REAR));
    }

    @Test
    void theDecisionOrder() {
        Two two = new Two();
        two.lasting[FRONT] = "wideband not ready";
        two.writing = false;
        assertNotDone(two.front(collecting()));
        two.writing = true;
        for (VeCellProposal cell : new VeCellProposal[]{collecting(), done()}) {
            two.cells[FRONT] = cell;
            VeBothCells.Words words = two.words(REAR, ROW, VeCellAim.NONE, false);
            assertNotDone(words);
            assertEquals("", words.line);
        }
    }

    /** One cell whose whole box lies in the lugging zone: 800 rpm (up to 1200) at 65 kPa (from 55 up to 75). */
    @Test
    void aLuggingCellIsLasting() {
        ConfigurationImage image = VeAutotuneTestModel.withBins(VeAutotuneTestModel.image(true),
            new double[]{800, 1200, 2000, 3000, 4000}, new double[]{30, 55, 65, 75});
        Two two = new Two(image);
        two.cells[FRONT] = collecting();
        assertNotNull(two.tunes[FRONT].lugCellLine(2, 0));
        VeBothCells.Words words = two.words(REAR, 2, two.aim(FRONT, 2, 0), false);
        assertBand("Rear done - move on", "Move on", VeStatus.Level.WORKING, words);
        assertEquals("engine lugging", words.line);
        two.limits = BAND_TWO.withoutLugFilter();
        for (VeAutotune tune : two.tunes) {
            tune.setLimits(two.limits);
        }
        assertHold(two.words(REAR, 2, two.aim(FRONT, 2, 0), false));
    }

    /** The rule goes by the cells' rows, for each setting of "High load starts at". */
    @Test
    void atHighLoadNoBandSaysHoldFor() {
        for (double from : new double[]{60, 75, 90}) {
            Two two = new Two();
            two.limits = BAND_TWO.withHighLoadKpa(from);
            boolean[][] guarded = new boolean[2][];
            for (int t = 0; t < 2; t++) {
                two.tunes[t].setLimits(two.limits);
                guarded[t] = two.tunes[t].guardedRows(two.limits).clone();
                assertArrayEquals(new boolean[]{false, false, from == 60, true}, guarded[t], from + " kPa");
            }
            for (int table = 0; table < 2; table++) {
                int other = 1 - table;
                two.cells[table] = done();
                int holds = 0;
                for (int row = 0; row < 4; row++) {
                    for (int otherRow = 0; otherRow < 4; otherRow++) {
                        for (VeCellProposal cell : everyCell()) {
                            two.cells[other] = cell;
                            String band = two.words(table, row, two.aim(other, otherRow, COL), false).band;
                            if (guarded[table][row] || guarded[other][otherRow]) {
                                assertFalse(band.contains("hold for"), from + " kPa, rows " + row + " and " + otherRow
                                    + ": " + band);
                            } else if (band.contains("hold for")) {
                                holds++;
                            }
                        }
                    }
                }
                assertTrue(holds > 0, "below high load it does");
            }
        }
    }

    private static VeCellProposal checking(double need) {
        return new VeCellProposal(VeCellProposal.Status.LOW_DATA, 1 + need / 100, 0.01, 10, 0.4, 0, need, 50, 0, 50,
            false, 50, need, true);
    }

    @Test
    void theLineIsTheOthersOwnWords() {
        Map<VeCellProposal, String> lines = new java.util.LinkedHashMap<>();
        lines.put(collecting(), "Collecting · data 50 %");
        lines.put(more(), "Wants +3.0 % · data 50 %");
        lines.put(cell(VeCellProposal.Status.LOW_DATA, 10, 1, 50), "Inside the band · no change");
        lines.put(checking(1), "Changed · checking");
        lines.put(cell(VeCellProposal.Status.SESSION_LIMIT, 30, 12, 50),
            "Session limit, still 12 % lean - Stop, then Start");
        for (Map.Entry<VeCellProposal, String> line : lines.entrySet()) {
            Two two = new Two();
            VeBothCells.Words words = two.front(line.getKey());
            assertEquals(line.getValue(), words.line);
            assertEquals(VeCockpit.detail(two, FRONT, ROW, COL, VeTableCells.View.VE), words.line);
        }
        VeCellProposal rich = cell(VeCellProposal.Status.UPDATED, 25, -6, 47);
        Map<VeCellProposal, String> bands = new java.util.LinkedHashMap<>();
        bands.put(cell(VeCellProposal.Status.LIMITED, 30, 6, 50), "Limit reached");
        bands.put(rich.heldByTrim(VeCellProposal.TrimHold.HELD, 50, -0.08, true), "Trim -8 % holds it");
        bands.put(rich.heldByTrim(VeCellProposal.TrimHold.HELD, 50, -0.08, false), "Trim -8 % holds it - Move trims");
        bands.put(rich.heldByTrim(VeCellProposal.TrimHold.HELD, 50, 0, true), "Held by correction");
        bands.put(rich.unread(VeCellProposal.TrimHold.UNREAD), "Trims not read - fuel only added");
        bands.put(rich.unread(VeCellProposal.TrimHold.MISMATCH), "Trims do not fit - fuel only added");
        bands.put(cell(VeCellProposal.Status.REVERSION_HELD, 30, 6, 50), "Held");
        bands.put(cell(VeCellProposal.Status.LOCKED, 30, 6, 50), "Locked");
        bands.put(cell(VeCellProposal.Status.NO_DATA, 0, Double.NaN, 50), "No data yet");
        for (Map.Entry<VeCellProposal, String> band : bands.entrySet()) {
            Two two = new Two();
            VeBothCells.Words words = two.front(band.getKey());
            assertEquals("", VeCockpit.detail(two, FRONT, ROW, COL, VeTableCells.View.VE), band.getValue());
            assertEquals(band.getValue(), words.line);
        }
        // Not writing: the cell's own words, never the cylinder's reason.
        Two two = new Two();
        two.writing = false;
        two.lasting[FRONT] = "wideband not ready";
        assertEquals("Collecting · data 50 %", two.front(collecting()).line);
    }

    /** What the readings since the last write measure, from a real table: 5 % lean, written, then 5 % rich. */
    @Test
    void aJustChangedCellThatMeasuresItsOwnErrorSaysSo() {
        Two two = new Two();
        VeAutotune front = two.tunes[FRONT];
        VeAutotuneTestModel.feed(front, VeAutotuneTestModel.frame(true, 2000, 50, 1.0, 1.05), 100);
        ConfigurationImage written = VeAutotuneTestModel.image(true);
        front.writeVe(written, ROW, COL, 63);
        assertEquals(1, front.reloadVe(written, 0).size());
        Map<String, Double> rich = VeAutotuneTestModel.frame(true, 2000, 50, 1.0, 0.95);
        rich.put("ve2value", 63.0);
        for (int i = 1; i <= 100; i++) {
            assertTrue(front.learn(rich, 0.95, 0.95, null, null, false, true, 0.04, i), () -> "" + front.reason);
        }
        two.cells[FRONT] = checking(-5);
        VeBothCells.Words words = two.words(REAR);
        assertTrue(words.line.startsWith("Measured -") && words.line.endsWith(" · more data first"), words.line);
        assertEquals(VeCockpit.detail(two, FRONT, ROW, COL, VeTableCells.View.VE), words.line);
        assertHold(words);
    }

    @Test
    void theLineShowsOnlyWithoutABoxOfItsOwn() {
        for (int band = 2; band <= 4; band++) {
            Two two = new Two();
            two.cells[FRONT] = band == 4 ? cell(VeCellProposal.Status.LOCKED, 30, 6, 50) : collecting();
            two.lasting[FRONT] = band == 3 ? "no target reading" : null;
            VeCellAim aim = two.aim(FRONT, ROW, COL);
            VeBothCells.Words one = two.words(REAR, ROW, aim, false);
            VeBothCells.Words both = two.words(REAR, ROW, aim, true);
            assertFalse(one.line.isEmpty(), one.band);
            assertEquals("", both.line);
            assertBand(one.band, one.shortBand, one.level, both);
        }
    }

    /** The sentence of a touched cell fills a line that says nothing else: it never hides the cell's status. */
    @Test
    void aTouchedCellsSentenceIsNoLine() {
        Two two = new Two();
        two.mark = new VeCellMemory.Mark();
        two.cells[FRONT] = cell(VeCellProposal.Status.LIMITED, 30, 6, 50);
        assertTrue(VeCockpit.detail(two, FRONT, ROW, COL, VeTableCells.View.VE).startsWith(VeTableCells.CHANGED_ON));
        assertEquals("Limit reached", two.words(REAR).line);
    }

    @Test
    void theLineDoesNotFollowTheView() {
        Two two = new Two();
        VeCellProposal locked = cell(VeCellProposal.Status.LOCKED, 30, 2, 50);
        VeBothCells.Words words = two.front(locked);
        assertFalse(VeCockpit.detail(two, FRONT, ROW, COL, VeTableCells.View.ERROR).isEmpty(),
            "its own box says the error alone in that view");
        assertEquals("Locked", words.line);
    }
}
