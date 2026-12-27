package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * A change building up before it is written: the fill mark in the top-left corner of a collecting cell, full when the
 * change is due, and the cell box's line with the change that is coming and how full the data is. Display only.
 */
class VeBuildUpMarkTest {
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
        cells.invalidate();
        cells.refresh((table, row, col) -> { });
        return cells.tables[REAR];
    }

    @Test
    void theFillIsTheDataAgainstTheFullWeightAndFullWhenTheChangeIsDue() throws IniParsingException {
        VeAutotune tune = rear();
        // Near the target (2 %): the whole change at 25; far off (4 %): at 10.
        feed(tune, 3000, 70, 1.02, 12);
        feed(tune, 2000, 50, 1.04, 5);
        VeTableCells cells = VeTestCells.of(VeOldLimits.LIMITS, tune);
        VeTableCells.Table table = taken(cells);
        assertEquals(25, tune.fullWeight(0.02), 0);
        assertEquals(10, tune.fullWeight(0.04), 0);
        assertEquals(4, VeTableCells.FILL_STEPS, "quarters: twelve steps cannot be told apart at 6 to 9 px");
        assertEquals(Math.floor(12.0 / 25 * VeTableCells.FILL_STEPS) / VeTableCells.FILL_STEPS, table.fill[2][2], 1e-12);
        assertEquals(0.5, table.fill[1][1], 1e-12);
        for (int row = 0; row < table.rows; row++) {
            for (int col = 0; col < table.cols; col++) {
                double steps = table.fill[row][col] * VeTableCells.FILL_STEPS;
                assertEquals(Math.rint(steps), steps, 1e-9, "on the mark's steps, so it repaints only when it moves");
            }
        }
        assertEquals(0, table.fill[0][0], 0, "no data, no mark");

        feed(tune, 3000, 70, 1.02, 13);
        feed(tune, 2000, 50, 1.04, 5);
        table = taken(cells);
        assertEquals(1, table.fill[2][2], 0, "full at the full weight");
        assertEquals(1, table.fill[1][1], 0);
        assertEquals(0, table.marks[2][2], "the cell has no status shape");
    }

    @Test
    void doneLimitedLockedAndHeldCellsCarryTheirOwnShapeNotTheFill() throws IniParsingException {
        VeAutotune tune = rear();
        feed(tune, 3000, 70, 1.002, VeAutotuneTestModel.FULL_FRAMES);
        feed(tune, 2000, 50, 1.2, VeAutotuneTestModel.FULL_FRAMES);
        feed(tune, 4000, 30, 1.02, 10);
        tune.setLocked(0, 3, true);
        VeTableCells.Table table = taken(VeTestCells.of(VeOldLimits.LIMITS, tune));
        assertTrue(table.has(2, 2, VeTableCells.Mark.DONE));
        assertEquals(0, table.fill[2][2], 0);
        assertTrue(table.has(1, 1, VeTableCells.Mark.LIMITED));
        assertEquals(0, table.fill[1][1], 0);
        assertTrue(table.has(0, 3, VeTableCells.Mark.LOCKED));
        assertEquals(0, table.fill[0][3], 0);
    }

    @Test
    void theFillIsAnOutlineCircleInTheTextColourThatFillsClockwiseInTheTopLeftCorner() {
        Dimension size = new Dimension(44, 24);
        VeCellMarks.Ink ink = new VeCellMarks.Ink(size.width, size.height, size.width);
        int side = VeCellMarks.shape(size.width, size.height, ink, 1);
        int none = ink(paint(0, size, ink), side);
        int quarter = ink(paint(0.25, size, ink), side);
        int half = ink(paint(0.5, size, ink), side);
        int full = ink(paint(1, size, ink), side);
        assertEquals(0, none, "nothing to collect, no mark");
        assertTrue(quarter > 0, "the outline shows from the start");
        assertTrue(half > quarter && full > half, quarter + " < " + half + " < " + full);
        BufferedImage halfImage = paint(0.5, size, ink);
        int inset = VeCellMarks.px(1, VeCellMarks.INSET);
        int cx = inset + side / 2;
        int cy = inset + side / 2;
        // Clockwise from twelve o'clock: half full fills the right half, the left half shows only the outline.
        assertTrue(dark(halfImage, cx + side / 4, cy), "right half filled");
        assertFalse(dark(halfImage, cx - side / 4, cy), "left half open");
        // Nothing outside the corner where a status shape would be.
        int corner = inset + side + VeCellMarks.px(1, VeCellMarks.GAP);
        for (int y = 0; y < size.height; y++) {
            for (int x = 0; x < size.width; x++) {
                if (x >= corner || y >= corner) {
                    assertFalse(dark(paint(1, size, ink), x, y), "painted outside the corner at " + x + "," + y);
                }
            }
        }
    }

    /**
     * [tag:ve_fill_mark] A cell toward which a change builds with less than a quarter of its data shows the empty outline
     * of the mark, so it can be told from a cell where nothing builds.
     */
    @Test
    void aBuildingCellUnderAQuarterOfItsDataShowsTheEmptyOutline() throws IniParsingException {
        VeAutotune tune = rear();
        feed(tune, 2000, 50, 1.04, 2);
        VeTableCells.Table table = taken(VeTestCells.of(VeOldLimits.LIMITS, tune));
        assertEquals(0, table.fill[1][1], 0, "under a quarter of its data");
        assertTrue(table.builds[1][1], "a change builds toward it");
        assertFalse(table.builds[0][0], "no data: nothing builds");
        Dimension size = new Dimension(44, 24);
        VeCellMarks.Ink ink = new VeCellMarks.Ink(size.width, size.height, size.width);
        int side = VeCellMarks.shape(size.width, size.height, ink, 1);
        int outline = ink(paint(0, true, size, ink), side);
        assertTrue(outline > 0, "the empty outline");
        assertTrue(outline < ink(paint(0.25, true, size, ink), side), "less than a quarter's");
        assertEquals(0, ink(paint(0, false, size, ink), side), "nothing builds: no mark");
    }

    @Test
    void theFillKeepsClearOfTheValue() {
        Dimension size = new Dimension(44, 24);
        // A value from x 14 to the right edge, its digits from y 9 down.
        VeCellMarks.Ink ink = new VeCellMarks.Ink(14, 9, size.width - 4);
        BufferedImage image = paint(1, size, ink);
        for (int y = 0; y < size.height; y++) {
            for (int x = 0; x < size.width; x++) {
                if (x >= ink.left && y >= ink.top) {
                    assertFalse(dark(image, x, y), "over the value at " + x + "," + y);
                }
            }
        }
        assertTrue(ink(image, VeCellMarks.shape(size.width, size.height, ink, 1)) > 0, "still painted");
    }

    private static BufferedImage paint(double fill, Dimension size, VeCellMarks.Ink ink) {
        return paint(fill, fill > 0, size, ink);
    }

    private static BufferedImage paint(double fill, boolean builds, Dimension size, VeCellMarks.Ink ink) {
        VeTableCells.Table cells = new VeTableCells.Table(1, 1);
        cells.fill[0][0] = fill;
        cells.builds[0][0] = builds;
        BufferedImage image = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, size.width, size.height);
            VeCellMarks.paint(g, cells, 0, 0, false, 0, size.width, size.height, ink, Color.BLACK, Color.WHITE, 1);
        } finally {
            g.dispose();
        }
        return image;
    }

    private static boolean dark(BufferedImage image, int x, int y) {
        Color c = new Color(image.getRGB(x, y));
        return c.getRed() + c.getGreen() + c.getBlue() < 3 * 128;
    }

    /** Dark pixels in the top-left square of this side. */
    private static int ink(BufferedImage image, int side) {
        int count = 0;
        for (int y = 0; y < Math.min(image.getHeight(), side + 2); y++) {
            for (int x = 0; x < Math.min(image.getWidth(), side + 2); x++) {
                if (dark(image, x, y)) {
                    count++;
                }
            }
        }
        return count;
    }

    @Test
    void theCellBoxSaysTheChangeThatIsComingAndHowFullTheDataIs() throws IniParsingException {
        VeAutotune tune = rear();
        // [tag:ve_lug_filter] Holds 1000 rpm from 55 kPa for another rule: the lugging filter is off.
        tune.setLimits(VeOldLimits.LIMITS.withoutLugFilter());
        feed(tune, 3000, 70, 1.02, 10);
        feed(tune, 2000, 50, 1.02, 3);
        feed(tune, 4000, 50, 1.002, 3);
        feed(tune, 1000, 70, 1.002, VeAutotuneTestModel.FULL_FRAMES);
        VeTableCells cells = VeTestCells.of(tune.limits(), tune);
        taken(cells);
        VeTableCells.Source source = cells.source();
        assertEquals(VeCellProposal.Status.UPDATED, source.proposal(REAR, 2, 2).status);
        assertEquals("Wants +2.0 % · data 40 %", VeCockpit.detail(source, REAR, 2, 2, VeTableCells.View.CHANGE),
            "the whole change the data asks for, and how much of its data is there");
        assertEquals(VeCellProposal.Status.LOW_DATA, source.proposal(REAR, 1, 1).status);
        assertEquals("Collecting · data 12 %", VeCockpit.detail(source, REAR, 1, 1, VeTableCells.View.VE),
            "below the minimum weight: no number for the change");
        assertEquals("Collecting · data 12 %", VeCockpit.detail(source, REAR, 1, 3, VeTableCells.View.DATA),
            "too little data to say it is inside the band");
        assertEquals("Average 0.2 % lean · band ± 0.5 %", VeCockpit.detail(source, REAR, 2, 0, VeTableCells.View.CHANGE),
            "done: what it judged");
        assertEquals("", VeCockpit.detail(source, REAR, 3, 4, VeTableCells.View.CHANGE), "no data");
        assertEquals("Wants +2.0 % · data 40 % · (+0.020 λ)",
            VeCockpit.detail(source, REAR, 2, 2, VeTableCells.View.ERROR),
            "the progress first, then the AFR difference");
    }

    /**
     * Mutant D12: where the target table gives no target at the cell, the AFR error view's bracket takes the target
     * the engine runs at.
     */
    @Test
    void withoutATargetAtTheCellTheBracketTakesTheRunningTarget() throws IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        ConfigurationImage image = VeAutotuneTestModel.image(METRIC);
        java.nio.ByteBuffer bytes = image.getByteBuffer(116, 20);
        for (int i = 0; i < 20; i++) {
            bytes.put((byte) 0);
        }
        VeAutotune tune = VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0)));
        feed(tune, 3000, 70, 1.02, 10);
        assertTrue(Double.isNaN(tune.targetAt(2, 2)), "no target at the cell");
        assertTrue(tune.desired > 0, "the running target");
        VeTableCells cells = VeTestCells.of(VeOldLimits.LIMITS, tune);
        taken(cells);
        assertEquals("Wants +2.0 % · data 40 % · (+0.020 λ)",
            VeCockpit.detail(cells.source(), REAR, 2, 2, VeTableCells.View.ERROR));
    }

    @Test
    void theBoxPaintsTheLineBelowTheOffsetsAndKeepsItsPlace() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCellAim aim = VeCellAim.of(VeCellAim.Axis.rpm(new Double[]{1000.0, 1500.0, 2000.0, 2500.0}, 4),
                VeCellAim.Axis.load(new Double[]{30.0, 40.0, 50.0}, 3, "kPa", 1), 1650, 37);
            VeCellTarget box = new VeCellTarget();
            box.setSize(240, 220);
            box.show(new VeCellTarget.Target("", aim, "+0.8", null, "Changing: +0.8 % next", VeStatus.Level.WAITING,
                "Wants +2.0 % · data 40 %"));
            paint(box);
            Rectangle cell = new Rectangle(box.boxesForUnitTest().get(0));
            assertEquals(1, box.detailsForUnitTest().size());
            Rectangle detail = box.detailsForUnitTest().get(0);
            Rectangle status = box.statusesForUnitTest().get(0);
            assertFalse(detail.intersects(cell), detail + " over " + cell);
            assertFalse(detail.intersects(status), detail + " over " + status);
            assertTrue(detail.y > cell.y + cell.height && detail.y < status.y, "between the box and the status");
            assertTrue(box.textForUnitTest().contains("Wants +2.0 % · data 40 %"), box.textForUnitTest());
            box.show(new VeCellTarget.Target("", aim, "+0.8", null, "Changing: +0.8 % next", VeStatus.Level.WAITING));
            paint(box);
            assertEquals(cell, box.boxesForUnitTest().get(0), "the box keeps its place without the line");
            assertTrue(box.detailsForUnitTest().isEmpty());
        });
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
