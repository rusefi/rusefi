package com.rusefi.ui.widgets.tune;

import com.formdev.flatlaf.util.UIScale;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.basic.UiHelper;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import javax.swing.plaf.FontUIResource;
import java.awt.*;
import java.awt.image.BufferedImage;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeTableViewTest.METRIC;
import static com.rusefi.ui.widgets.tune.VeTableViewTest.layout;
import static com.rusefi.ui.widgets.tune.VeTableViewTest.onEdt;
import static org.junit.jupiter.api.Assertions.*;

/**
 * How the VE Autotune table reads from a distance: cells and font that follow the room, the done badge, marks that
 * stay in their cell, readable text on every cell colour, the corner that names both axes.
 */
class VeCellGridLookTest {
    private static final int REAR = 0;

    private static VeTableView rear(VeTableViewTest.Fake fake, VeTableViewTest.Clock clock) {
        VeTableView view = VeTableViewTest.view(fake, new Node(), clock);
        view.cylinders[REAR].doClick();
        return view;
    }

    @Test
    void rowsAndTheFontFollowTheRoomAndNeverTheData() throws Exception {
        onEdt(() -> {
            VeTableViewTest.Fake fake = new VeTableViewTest.Fake();
            VeTableViewTest.Clock clock = new VeTableViewTest.Clock();
            VeTableView view = rear(fake, clock);
            VeCellGrid grid = view.grids.get(REAR);
            JTable table = grid.table;
            float normal = table.getFont().getSize2D();

            // Just the readable size: rows and font as small as they get.
            view.setSize(grid.readable().width + 4, view.getPreferredSize().height);
            layout(view);
            assertEquals(grid.minRow, table.getRowHeight());
            assertEquals(normal, grid.cellFont().getSize2D(), 0.01);
            assertEquals(1f, grid.look(), 0.001);

            // Plenty of room: rows and the font grow, within their largest size, and the widest value still fits. The
            // width keeps the choices and the whole legend in one row.
            view.setSize(1800, 900);
            layout(view);
            int row = table.getRowHeight();
            assertTrue(row > grid.minRow && row <= VeCellGrid.MAX_ROW_FACTOR * grid.minRow, "row " + row);
            float size = grid.cellFont().getSize2D();
            assertTrue(size > normal && size <= normal * VeCellGrid.MAX_FONT + 0.5f, "font " + size);
            assertTrue(size <= row * VeCellGrid.FONT_SHARE + 0.5, size + " in a row of " + row);
            int column = table.getColumnModel().getColumn(1).getWidth() - table.getIntercellSpacing().width;
            int text = table.getFontMetrics(grid.cellFont()).stringWidth(VeCellGrid.WIDEST_CHANGE);
            Insets padding = grid.paddingForUnitTest();
            // The widest value between the frames' edges; a digit's own room at its right may reach the edge.
            assertTrue(text + padding.left + padding.right <= column + 2, text + " in " + column + " " + padding);
            assertTrue(padding.left >= VeCellMarks.edge(grid.unit()), "clear of the frames at the left");
            assertTrue(grid.ringRadius() > TuningTableView.LIVE_DOT_RADIUS * UIScale.getUserScaleFactor(),
                "the ring grows with the cells");
            // The columns share the width equally.
            for (int col = 2; col < table.getColumnCount(); col++) {
                assertTrue(Math.abs(table.getColumnModel().getColumn(col).getWidth()
                    - table.getColumnModel().getColumn(1).getWidth()) <= 1, "column " + col);
            }

            // Data, marks, writes and the running point repaint cells but never resize them.
            Font font = grid.cellFont();
            fake.feed(2000, 50, 1.1);
            fake.feed(3000, 70, 1.0);
            fake.live = true;
            fake.sinceStart = new double[2][4][5];
            view.cells().invalidate();
            view.refresh();
            fake.tunes.get(REAR).ve.values[1][1] = 52.5;
            fake.stamp++;
            view.refresh();
            view.setPoints(frame(METRIC, 2500, 60, 1.0, 1.0));
            clock.now += 500;
            view.refresh();
            assertEquals(row, table.getRowHeight());
            assertSame(font, grid.cellFont());
            layout(view);
            assertEquals(row, table.getRowHeight(), "the same room, the same rows");
            assertSame(font, grid.cellFont());

            // A larger console font (scale or theme) makes the readable size larger too.
            int minRow = grid.minRow;
            int minColumn = grid.minColumn;
            Font tableFont = UIManager.getFont("Table.font");
            Font header = UIManager.getFont("TableHeader.font");
            Font base = table.getFont();
            try {
                UIManager.put("Table.font", new FontUIResource(base.deriveFont(base.getSize2D() * 1.5f)));
                UIManager.put("TableHeader.font", new FontUIResource(base.deriveFont(base.getSize2D() * 1.5f)));
                SwingUtilities.updateComponentTreeUI(view);
                view.setSize(grid.readable().width + 4, view.getPreferredSize().height);
                layout(view);
                assertTrue(grid.minRow > minRow && grid.minColumn > minColumn, grid.minRow + " " + grid.minColumn);
                assertEquals(grid.minRow, table.getRowHeight());
                assertEquals(table.getFont().getSize2D(), grid.cellFont().getSize2D(), 0.01);
            } finally {
                UIManager.put("Table.font", tableFont);
                UIManager.put("TableHeader.font", header);
                SwingUtilities.updateComponentTreeUI(view);
            }
        });
    }

    @Test
    void scrolledSidewaysEveryColumnKeepsItsReadableWidth() throws Exception {
        onEdt(() -> {
            VeTableView view = rear(new VeTableViewTest.Fake(), new VeTableViewTest.Clock());
            VeCellGrid grid = view.grids.get(REAR);
            view.setSize(grid.readable().width / 2 + 40, 900);
            layout(view);
            JTable table = grid.table;
            assertTrue(table.getWidth() > table.getParent().getWidth(), "it scrolls sideways");
            for (int col = 1; col < table.getColumnCount(); col++) {
                assertEquals(grid.minColumn, table.getColumnModel().getColumn(col).getWidth(), "column " + col);
            }
            assertEquals(grid.axisColumn, table.getColumnModel().getColumn(0).getWidth());
        });
    }

    @Test
    void theCornerNamesBothAxesSoTheRpmNameTakesNoRow() throws Exception {
        onEdt(() -> {
            VeTableView view = rear(new VeTableViewTest.Fake(), new VeTableViewTest.Clock());
            VeCellGrid grid = view.grids.get(REAR);
            JTable table = grid.table;
            assertEquals("kPa \\ RPM", table.getColumnName(0));
            assertFalse(hasLabel(grid, "RPM"), "no row of its own for the RPM name");
            JScrollPane scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, table);
            assertEquals(table.getTableHeader().getPreferredSize().height + grid.minRow + 2
                + scroll.getHorizontalScrollBar().getPreferredSize().height, grid.heightFor(1), "the header row alone");
            Component corner = table.getTableHeader().getDefaultRenderer().getTableCellRendererComponent(table,
                table.getColumnName(0), false, false, -1, 0);
            assertTrue(corner.getPreferredSize().width <= grid.axisColumn, "the corner reads whole");
        });
    }

    private static boolean hasLabel(Container container, String text) {
        for (Component child : container.getComponents()) {
            if (child instanceof JLabel && text.equals(((JLabel) child).getText())
                || child instanceof Container && hasLabel((Container) child, text)) {
                return true;
            }
        }
        return false;
    }

    @Test
    void aDoneCellCarriesTheBadgeAndNoOtherCellDoes() throws Exception {
        onEdt(() -> {
            VeTableViewTest.Fake fake = new VeTableViewTest.Fake();
            VeTableView view = rear(fake, new VeTableViewTest.Clock());
            fake.feed(2000, 50, 1.1);
            fake.feed(3000, 70, 1.0);
            fake.tunes.get(REAR).setLocked(3, 4, true);
            view.cells().invalidate();
            view.refresh();
            VeTableCells.Table cells = view.cells().tables[REAR];
            VeCellGrid grid = view.grids.get(REAR);
            Color done = VeCellMarks.done();
            for (Dimension size : new Dimension[]{new Dimension(grid.minColumn - 1, grid.minRow),
                new Dimension(3 * grid.minColumn, 3 * grid.minRow)}) {
                for (int row = 0; row < cells.rows; row++) {
                    for (int col = 0; col < cells.cols; col++) {
                        BufferedImage cell = paintCell(grid, row, col, size);
                        boolean isDone = cells.has(row, col, VeTableCells.Mark.DONE);
                        String at = row + "," + col + " at " + size;
                        // Inside the badge in the top right corner, which no other mark uses, away from the frame
                        // and the slanted edge: the badge's colour, and its tick in the colour that reads on it.
                        int shown = cells.rows - 1 - row;
                        int badge = VeCellMarks.badge(size.width, size.height,
                            grid.inkForUnitTest(shown, col + 1, size.width, size.height), grid.unit());
                        int[] inside = badgeInside(cell, size, badge, VeCellMarks.px(grid.unit(), VeCellMarks.DONE_LINE),
                            done, CalibrationColorPalette.foreground(done));
                        if (isDone) {
                            assertTrue(badge >= VeCellMarks.px(grid.unit(), VeCellMarks.LEAST_PAINTED), at + " " + badge);
                            assertTrue(inside[0] >= 2, at + ": the badge is filled " + inside[0]);
                            assertTrue(inside[1] >= 1, at + ": the badge has its tick " + inside[1]);
                        } else {
                            assertEquals(0, inside[0], at + ": no badge");
                        }
                        // A done cell is framed in the badge's colour too.
                        Color frame = new Color(cell.getRGB(size.width - 1, size.height - 3));
                        assertEquals(isDone, near(frame, done), at + " frame");
                    }
                }
            }
            assertTrue(cells.has(2, 2, VeTableCells.Mark.DONE));
            assertTrue(cells.has(1, 1, VeTableCells.Mark.LIMITED), "a limited cell has its own shape");
            assertTrue(cells.has(3, 4, VeTableCells.Mark.LOCKED));
        });
    }

    @Test
    void changedAndJustWrittenCellsAreFramedDifferentlyAndAnUntouchedOneIsNot() throws Exception {
        onEdt(() -> {
            VeTableViewTest.Fake fake = new VeTableViewTest.Fake();
            VeTableViewTest.Clock clock = new VeTableViewTest.Clock();
            VeTableView view = rear(fake, clock);
            VeCellGrid grid = view.grids.get(REAR);
            fake.live = true;
            fake.sinceStart = new double[2][4][5];
            view.cells().invalidate();
            view.refresh();
            // 0,3 changed since Start; 1,1 just written; 0,4 untouched.
            fake.sinceStart[REAR][0][3] = 0.05;
            fake.tunes.get(REAR).ve.values[1][1] += 2;
            fake.stamp++;
            view.refresh();
            Dimension size = new Dimension(grid.minColumn - 1, grid.minRow - 1);
            Color background = new Color(paintCell(grid, 0, 4, new Dimension(size)).getRGB(size.width / 2, 0));
            assertEquals(grid.cellColour(0, 4), background, "untouched: no frame");
            // Changed: one thin dotted line. Just written: a solid line twice as wide. They differ by their pattern,
            // also in grey or in print, not by how dark they are.
            double[] changed = edgeProfile(paintCell(grid, 0, 3, size), grid.cellColour(0, 3), size);
            double[] written = edgeProfile(paintCell(grid, 1, 1, size), grid.cellColour(1, 1), size);
            assertTrue(changed[0] > 0.3 && changed[0] < 0.7 && changed[1] == 0, "changed: one dotted line "
                + java.util.Arrays.toString(changed));
            assertTrue(written[0] > 0.9 && written[1] > 0.9 && written[2] == 0, "just written: a solid double-width "
                + "line " + java.util.Arrays.toString(written));
            assertTrue(view.cells().count(REAR, VeTableCells.Mark.WRITTEN) > 0);
            // The written frame fades to the cell's own look.
            clock.now += VeTableCells.WRITTEN_MILLIS + 1;
            view.refresh();
            assertEquals(grid.cellColour(1, 1), new Color(paintCell(grid, 1, 1, size).getRGB(size.width / 2, 1)));
        });
    }

    /**
     * Pixels of the badge's colour and of its tick's colour strictly inside a badge of this side in the cell's top right
     * corner: clear of the frame along the cell's sides and a pixel off the slanted edge.
     */
    private static int[] badgeInside(BufferedImage cell, Dimension size, int badge, int frame, Color done, Color tick) {
        int[] found = new int[2];
        int x0 = size.width - badge;
        for (int y = frame; y < badge; y++) {
            for (int x = x0; x < size.width - frame; x++) {
                if (x - x0 < y + 2) {
                    continue;
                }
                Color at = new Color(cell.getRGB(x, y));
                if (near(at, done)) {
                    found[0]++;
                } else if (near(at, tick)) {
                    found[1]++;
                }
            }
        }
        return found;
    }

    /**
     * A done cell that changed since Start or was just written still shows it: the solid frame of a write over the done
     * frame, fading back to it; the dots of a change on the done frame's outer line.
     */
    @Test
    void aDoneCellStillShowsThatItChangedOrWasJustWritten() throws Exception {
        onEdt(() -> {
            VeTableViewTest.Fake fake = new VeTableViewTest.Fake();
            VeTableViewTest.Clock clock = new VeTableViewTest.Clock();
            VeTableView view = rear(fake, clock);
            VeCellGrid grid = view.grids.get(REAR);
            view.refresh();
            VeTableCells.Table cells = view.cells().tables[REAR];
            Dimension size = new Dimension(grid.minColumn - 1, grid.minRow - 1);
            Color done = VeCellMarks.done();
            Color text = CalibrationColorPalette.foreground(grid.cellColour(0, 4));
            cells.marks[0][4] = 1 << VeTableCells.Mark.DONE.ordinal();
            cells.sinceStart = false;
            cells.writtenAt[0][4] = Long.MIN_VALUE;
            BufferedImage alone = paintCell(grid, 0, 4, size);
            int line = VeCellMarks.px(grid.unit(), VeCellMarks.DONE_LINE);
            for (int y = 0; y < line; y++) {
                assertTrue(near(new Color(alone.getRGB(size.width / 2, y)), done), "done frame alone, line " + y);
            }
            assertEquals(0, share(alone, 0, new Dimension(size.width * 2 / 3, size.height), text), 0.001,
                "no dots on a done cell that did not change, left of the badge");
            // Just written: the solid frame over the done frame...
            cells.writtenAt[0][4] = clock.now;
            BufferedImage written = paintCell(grid, 0, 4, size);
            // Left of the badge, which keeps the top right corner whatever the font makes the cell's size.
            for (int y = 0; y < VeCellMarks.px(grid.unit(), VeCellMarks.WRITTEN_LINE); y++) {
                assertTrue(share(written, y, new Dimension(size.width * 2 / 3, size.height), text) > 0.9,
                    "the written frame shows on a done cell, line " + y);
            }
            // ...fading back to the done frame.
            clock.now += VeTableCells.WRITTEN_MILLIS + 1;
            assertTrue(near(new Color(paintCell(grid, 0, 4, size).getRGB(size.width / 2, 0)), done), "faded");
            // Changed since Start: the dots on the done frame's outer line, its inner line stays.
            cells.sinceStart = true;
            cells.change[0][4] = 0.05;
            BufferedImage changed = paintCell(grid, 0, 4, size);
            double dots = share(changed, 0, size, text);
            assertTrue(dots > 0.3 && dots < 0.7, "dots on the done frame " + dots);
            assertTrue(near(new Color(changed.getRGB(size.width / 2, line - 1)), done), "the done frame's inner line");
        });
    }

    /** The share of the pixels of this line at a cell's top, its corners left out, that are near this colour. */
    private static double share(BufferedImage cell, int y, Dimension size, Color colour) {
        int from = size.width / 4;
        int to = size.width * 3 / 4;
        int count = 0;
        for (int x = from; x < to; x++) {
            if (near(new Color(cell.getRGB(x, y)), colour)) {
                count++;
            }
        }
        return count / (double) (to - from);
    }

    /** The share of framed pixels in each of the first three lines at a cell's top, its corners left out. */
    private static double[] edgeProfile(BufferedImage cell, Color background, Dimension size) {
        double[] profile = new double[3];
        int from = size.width / 4;
        int to = size.width * 3 / 4;
        for (int y = 0; y < 3; y++) {
            int framed = 0;
            for (int x = from; x < to; x++) {
                if (distance(new Color(cell.getRGB(x, y)), background) > 60) {
                    framed++;
                }
            }
            profile[y] = framed / (double) (to - from);
        }
        return profile;
    }

    private static int distance(Color a, Color b) {
        return Math.abs(a.getRed() - b.getRed()) + Math.abs(a.getGreen() - b.getGreen())
            + Math.abs(a.getBlue() - b.getBlue());
    }

    /** One cell as the table paints it, at this size. */
    private static BufferedImage paintCell(VeCellGrid grid, int row, int col, Dimension size) {
        JTable table = grid.table;
        int shown = table.getRowCount() - 1 - row;
        Component cell = table.prepareRenderer(table.getCellRenderer(shown, col + 1), shown, col + 1);
        cell.setSize(size);
        BufferedImage image = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            cell.paint(g);
        } finally {
            g.dispose();
        }
        return image;
    }

    private static boolean near(Color a, Color b) {
        return Math.abs(a.getRed() - b.getRed()) + Math.abs(a.getGreen() - b.getGreen())
            + Math.abs(a.getBlue() - b.getBlue()) < 30;
    }

    @Test
    void everyMarkStaysInsideItsCellAtTheSmallestAndLargestSize() throws Exception {
        onEdt(() -> {
            VeTableView view = rear(new VeTableViewTest.Fake(), new VeTableViewTest.Clock());
            VeCellGrid grid = view.grids.get(REAR);
            Font font = grid.table.getFont();
            Dimension smallest = new Dimension(grid.minColumn - 1, grid.minRow);
            Dimension largest = new Dimension(4 * grid.minColumn, VeCellGrid.MAX_ROW_FACTOR * grid.minRow);
            VeTableCells.Table cells = new VeTableCells.Table(1, 1);
            for (VeTableCells.Mark mark : VeTableCells.Mark.values()) {
                for (boolean leaner : new boolean[]{false, true}) {
                    for (Dimension size : new Dimension[]{smallest, largest}) {
                        for (String text : new String[]{"", "100.0", "88.8"}) {
                            cells.marks[0][0] = mark == VeTableCells.Mark.WRITTEN ? 0 : 1 << mark.ordinal();
                            cells.leaner[0][0] = leaner;
                            float look = size == largest ? VeCellGrid.MAX_FONT : 1;
                            Font shown = font.deriveFont(font.getSize2D() * look);
                            FontMetrics metrics = grid.table.getFontMetrics(shown);
                            int right = size.width - VeCellMarks.edge(1);
                            int left = text.isEmpty() ? size.width : right - metrics.stringWidth(text);
                            VeCellMarks.Ink ink = text.isEmpty() ? new VeCellMarks.Ink(size.width, size.height,
                                size.width) : new VeCellMarks.Ink(Math.max(0, left),
                                (size.height - metrics.getAscent()) / 2, right);
                            int margin = 10;
                            BufferedImage image = new BufferedImage(size.width + 2 * margin,
                                size.height + 2 * margin, BufferedImage.TYPE_INT_ARGB);
                            Graphics2D g = image.createGraphics();
                            try {
                                g.translate(margin, margin);
                                VeCellMarks.paint(g, cells, 0, 0, true, mark == VeTableCells.Mark.WRITTEN ? 1 : 0.5,
                                    size.width, size.height, ink, Color.WHITE, Color.GRAY, 1);
                            } finally {
                                g.dispose();
                            }
                            String at = mark + " " + size.width + "x" + size.height + " '" + text + "'";
                            boolean inside = false;
                            for (int y = 0; y < image.getHeight(); y++) {
                                for (int x = 0; x < image.getWidth(); x++) {
                                    boolean cell = x >= margin && y >= margin && x < margin + size.width
                                        && y < margin + size.height;
                                    int alpha = image.getRGB(x, y) >>> 24;
                                    if (!cell) {
                                        assertEquals(0, alpha, at + ": painted outside at " + x + "," + y);
                                    } else if (alpha > 0) {
                                        inside = true;
                                    }
                                }
                            }
                            assertTrue(inside, at + ": painted");
                            if (text.isEmpty()) {
                                // With the whole cell free a mark takes its full size.
                                assertTrue(VeCellMarks.shape(size.width, size.height, ink, 1)
                                    >= VeCellMarks.MIN_SHAPE, at);
                                assertTrue(VeCellMarks.badge(size.width, size.height, ink, 1)
                                    >= Math.min(size.height / 2, size.width / 2), at);
                            }
                        }
                    }
                }
            }
        });
    }

    @Test
    void cellTextAndTheBadgeContrastOnThePalettesExtremesInBothThemes() throws Exception {
        for (boolean dark : new boolean[]{false, true}) {
            withTheme(dark, () -> {
                String theme = dark ? "dark" : "light";
                assertNotNull(UIManager.getColor("Console.VeAutotune.done"), theme);
                java.util.List<Color> colours = new java.util.ArrayList<>();
                for (Color c : new Color[]{CalibrationColorPalette.low(), CalibrationColorPalette.middle(),
                    CalibrationColorPalette.high(), VeCellGrid.richer(), VeCellGrid.leaner(), VeCellGrid.dataColour()}) {
                    colours.add(c);
                    colours.add(CalibrationColorPalette.selected(c));
                }
                // Every strength of the Change % and Data views, the strongest changes included.
                for (double value = -2 * VeCellGrid.CHANGE_FULL; value <= 2 * VeCellGrid.CHANGE_FULL; value += 0.1) {
                    colours.add(VeCellGrid.colour(VeTableCells.View.CHANGE, value, 0, 0));
                }
                for (double value = 0; value <= 2 * VeCellGrid.DATA_FULL; value += 0.1) {
                    colours.add(VeCellGrid.colour(VeTableCells.View.DATA, value, 0, 0));
                }
                for (double value = 0; value <= 1; value += 0.02) {
                    colours.add(CalibrationColorPalette.background(value, 0, 1));
                }
                for (Color cell : colours) {
                    Color text = CalibrationColorPalette.foreground(cell);
                    assertTrue(contrast(cell, text) >= 4.5, theme + " " + cell + ": " + contrast(cell, text));
                }
                Color done = VeCellMarks.done();
                assertTrue(contrast(done, CalibrationColorPalette.foreground(done)) >= 4.5, theme + " tick");
                // The badge stands off every cell colour of every view: by its own colour, or by its slanted edge in
                // the cell's text colour, which stands off the cell (above) and the badge.
                for (Color cell : colours) {
                    Color edge = CalibrationColorPalette.foreground(cell);
                    assertTrue(contrast(done, cell) >= 3 || contrast(edge, done) >= 3, theme + " badge on " + cell
                        + ": " + contrast(done, cell) + ", its edge " + contrast(edge, done));
                }
            });
        }
    }

    @Test
    void theLegendShowsTheDoneBadge() throws Exception {
        onEdt(() -> {
            VeTableViewTest.Fake fake = new VeTableViewTest.Fake();
            VeTableView view = rear(fake, new VeTableViewTest.Clock());
            fake.feed(2000, 50, 1.1);
            fake.feed(3000, 70, 1.0);
            view.cells().invalidate();
            view.setSize(3000, 900);
            layout(view);
            view.refresh();
            JLabel label = view.legend.get(VeTableCells.Mark.DONE);
            assertTrue(label.isVisible());
            assertTrue(label.getText().startsWith("Done "), label.getText());
            Icon icon = label.getIcon();
            BufferedImage image = new BufferedImage(icon.getIconWidth(), icon.getIconHeight(),
                BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = image.createGraphics();
            try {
                icon.paintIcon(label, g, 0, 0);
            } finally {
                g.dispose();
            }
            int side = icon.getIconWidth();
            assertTrue(near(new Color(image.getRGB(side - 1, 0)), VeCellMarks.done()),
                "the badge's colour in its top right corner, as in the table");
            assertEquals(0, image.getRGB(side / 3, side * 2 / 3) >>> 24, "a cell framed, its inside empty");
            assertTrue(near(new Color(image.getRGB(0, side / 2)), VeCellMarks.done()), "the done frame");
        });
    }

    /**
     * No mark, badge or frame ever covers or touches a digit: the smallest cell at 100 % and at 150 %, and grown cells,
     * each mark with the widest real values ("109.5" VE, "-12.5" change), just written, changed and done together.
     */
    @Test
    void noMarkNorFrameEverCoversAValue() throws Exception {
        onEdt(() -> {
            checkNothingCoversTheValue(1f);
            Font tableFont = UIManager.getFont("Table.font");
            Font header = UIManager.getFont("TableHeader.font");
            try {
                Font base = new JTable().getFont();
                UIManager.put("Table.font", new FontUIResource(base.deriveFont(base.getSize2D() * 1.5f)));
                UIManager.put("TableHeader.font", new FontUIResource(base.deriveFont(base.getSize2D() * 1.5f)));
                checkNothingCoversTheValue(1.5f);
            } finally {
                UIManager.put("Table.font", tableFont);
                UIManager.put("TableHeader.font", header);
            }
        });
    }

    private static void checkNothingCoversTheValue(float scale) throws Throwable {
        VeTableViewTest.Fake fake = new VeTableViewTest.Fake();
        VeTableViewTest.Clock clock = new VeTableViewTest.Clock();
        VeTableView view = rear(fake, clock);
        VeCellGrid grid = view.grids.get(REAR);
        assertEquals(scale, grid.unit(), 0.01, "the table's unit follows its font");
        fake.live = true;
        fake.sinceStart = new double[2][4][5];
        fake.sinceStart[REAR][1][2] = -0.125;
        fake.tunes.get(REAR).ve.values[1][2] = 109.5;
        fake.stamp++;
        view.cells().invalidate();
        view.refresh();
        VeTableCells.Table cells = view.cells().tables[REAR];
        for (VeTableCells.View shown : new VeTableCells.View[]{VeTableCells.View.VE, VeTableCells.View.CHANGE}) {
            view.views.get(shown).doClick();
            String expected = shown == VeTableCells.View.VE ? "109.5" : "-12.5";
            assertEquals(expected, grid.cellText(1, 2));
            for (Dimension room : new Dimension[]{null, new Dimension(1100, 500), new Dimension(1900, 1000)}) {
                // The smallest cells, then the cells and the font grown with the room.
                view.setSize(room == null ? grid.readable().width + 4 : room.width,
                    room == null ? view.getPreferredSize().height : room.height);
                layout(view);
                int shownRow = cells.rows - 1 - 1;
                Dimension size = room == null ? new Dimension(grid.minColumn - 1, grid.minRow - 1)
                    : grid.table.getCellRect(shownRow, 3, false).getSize();
                String at = scale + " " + shown + " " + size.width + "x" + size.height + " look " + grid.look();
                // Every value whole: the label never cuts one short with "...".
                Insets padding = grid.paddingForUnitTest();
                FontMetrics metrics = grid.table.getFontMetrics(grid.cellFont());
                for (String widest : new String[]{VeCellGrid.WIDEST, VeCellGrid.WIDEST_CHANGE, expected}) {
                    assertTrue(metrics.stringWidth(widest) + padding.left + padding.right <= size.width,
                        at + ": '" + widest + "' whole");
                }
                int marks = cells.marks[1][2];
                boolean since = cells.sinceStart;
                long writtenAt = cells.writtenAt[1][2];
                BufferedImage plain;
                try {
                    cells.marks[1][2] = 0;
                    cells.sinceStart = false;
                    cells.writtenAt[1][2] = Long.MIN_VALUE;
                    plain = paintCell(grid, 1, 2, size);
                    Color background = grid.cellColour(1, 2);
                    for (VeTableCells.Mark mark : VeTableCells.Mark.values()) {
                        for (boolean leaner : new boolean[]{false, true}) {
                            // The mark alone, then with the done badge, changed and just written all at once.
                            for (boolean all : new boolean[]{false, true}) {
                                cells.marks[1][2] = (mark == VeTableCells.Mark.WRITTEN ? 0 : 1 << mark.ordinal())
                                    | (all ? 1 << VeTableCells.Mark.DONE.ordinal() : 0);
                                cells.leaner[1][2] = leaner;
                                cells.sinceStart = all;
                                cells.writtenAt[1][2] = mark == VeTableCells.Mark.WRITTEN || all ? clock.now
                                    : Long.MIN_VALUE;
                                BufferedImage marked = paintCell(grid, 1, 2, size);
                                assertClear(plain, marked, background, at + " " + mark + (leaner ? " leaner" : "")
                                    + (all ? " with all" : ""));
                            }
                        }
                    }
                } finally {
                    cells.marks[1][2] = marks;
                    cells.sinceStart = since;
                    cells.writtenAt[1][2] = writtenAt;
                }
            }
        }
    }

    /** Every pixel of the value, and every pixel next to one, is the same with the marks as without them. */
    private static void assertClear(BufferedImage plain, BufferedImage marked, Color background, String what) {
        int textPixels = 0;
        for (int y = 0; y < plain.getHeight(); y++) {
            for (int x = 0; x < plain.getWidth(); x++) {
                if (distance(new Color(plain.getRGB(x, y)), background) < 40) {
                    continue;
                }
                textPixels++;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = x + dx;
                        int ny = y + dy;
                        if (nx < 0 || ny < 0 || nx >= plain.getWidth() || ny >= plain.getHeight()) {
                            continue;
                        }
                        assertEquals(plain.getRGB(nx, ny), marked.getRGB(nx, ny),
                            what + ": a mark at " + nx + "," + ny + " next to the value's pixel " + x + "," + y);
                    }
                }
            }
        }
        assertTrue(textPixels > 20, what + ": the value is painted (" + textPixels + ")");
    }

    /**
     * The running point is the table's strongest mark: its outline at least two lines wide and wider than any frame, its
     * ring at least {@link VeCellGrid#RING_SHARE} of a row; and the value of the cell under the ring still reads: its
     * digits are the same as without the point. Checked in both console themes, so the check never runs in whatever
     * look and feel an earlier test left installed.
     */
    @Test
    void theTracerIsTheStrongestLineAndNeverHidesTheValuesUnderIt() throws Exception {
        for (boolean dark : new boolean[]{false, true}) {
            withTheme(dark, () -> checkTheTracer(dark ? "dark" : "light"));
        }
    }

    private static void checkTheTracer(String theme) {
        VeTableViewTest.Fake fake;
        try {
            fake = new VeTableViewTest.Fake();
        } catch (com.rusefi.ini.reader.IniParsingException e) {
            throw new AssertionError(e);
        }
        VeTableViewTest.Clock clock = new VeTableViewTest.Clock();
        VeTableView view = rear(fake, clock);
        VeCellGrid grid = view.grids.get(REAR);
        for (Dimension room : new Dimension[]{null, new Dimension(1900, 1000)}) {
            view.setSize(room == null ? grid.readable().width + 4 : room.width,
                room == null ? view.getPreferredSize().height : room.height);
            layout(view);
            assertTrue(grid.fedWidthForUnitTest() >= 2 * grid.unit()
                && 2 * grid.fedWidthForUnitTest() > VeCellMarks.WRITTEN_WIDTH * grid.unit(), "outline, black and white "
                + grid.fedWidthForUnitTest());
            assertTrue(grid.ringRadius() >= VeCellGrid.RING_SHARE * grid.table.getRowHeight() / 2 - 0.01);
            assertTrue(grid.ringHalfWidth() >= VeCellGrid.RING_SHARE * grid.table.getColumnModel().getColumn(1)
                .getWidth() / 2 - 0.01, "the ring rings the value");
            JTable table = grid.table;
            // Every cell done, changed since Start and just written: the tracer stays on top of all their frames.
            VeTableCells.Table cells = view.cells().tables[REAR];
            cells.sinceStart = true;
            for (int row = 0; row < cells.rows; row++) {
                for (int col = 0; col < cells.cols; col++) {
                    cells.marks[row][col] = 1 << VeTableCells.Mark.DONE.ordinal();
                    cells.change[row][col] = 0.05;
                    cells.writtenAt[row][col] = clock.now;
                }
            }
            BufferedImage before = paintTable(table);
            // On a cell's centre exactly, then between cells: the four fed cells' values all read.
            double[][] points = {{fake.tunes.get(REAR).ve.x[2], fake.tunes.get(REAR).ve.y[1]},
                {(fake.tunes.get(REAR).ve.x[2] + fake.tunes.get(REAR).ve.x[3]) / 2,
                    (fake.tunes.get(REAR).ve.y[1] + fake.tunes.get(REAR).ve.y[2]) / 2}};
            for (double[] point : points) {
                grid.setPoint(point[0], point[1], clock.now);
                BufferedImage after = paintTable(table);
                int[] fed = grid.fedCells();
                // Between cells, where the ring sits on the cells' corner: the outline's white core runs along
                // the fed block's top and bottom, over the frames of the done, changed and just written cells.
                Rectangle block = table.getCellRect(table.getRowCount() - 1 - fed[3], fed[0] + 1, true)
                    .union(table.getCellRect(table.getRowCount() - 1 - fed[1], fed[2] + 1, true));
                int line = (int) Math.ceil(grid.fedWidthForUnitTest());
                if (point != points[0]) {
                    for (boolean top : new boolean[]{true, false}) {
                        // Columns with the white core in the rows it may fall on, up to two lines in from the
                        // edge: the dashes cover about half of them.
                        int white = 0;
                        for (int x = block.x; x < block.x + block.width; x++) {
                            for (int in = 0; in <= 2 * line; in++) {
                                int y = top ? block.y + in : block.y + block.height - 1 - in;
                                if (distance(new Color(after.getRGB(x, y)), Color.WHITE) < 20) {
                                    white++;
                                    break;
                                }
                            }
                        }
                        assertTrue(white > block.width * 0.35, "the outline's " + (top ? "top" : "bottom") + ": "
                            + white + " of " + block.width + " under the point " + point[0] + "/" + point[1]);
                    }
                }
                for (int col = fed[0]; col <= fed[2]; col++) {
                    for (int row = fed[1]; row <= fed[3]; row++) {
                        int shownRow = table.getRowCount() - 1 - row;
                        Rectangle cell = table.getCellRect(shownRow, col + 1, false);
                        Insets padding = grid.paddingForUnitTest();
                        FontMetrics metrics = table.getFontMetrics(grid.cellFont());
                        String text = theme + " " + grid.cellText(row, col);
                        int baseline = cell.y + VeCellGrid.baseline(padding, cell.height, metrics);
                        // The value's box: the cell's inside (the cell less its edge, where the fed-cell
                        // outline runs), all the way across it (wider than the value's advance, so no cut piece of
                        // the ring stays beside a short value), from the top of its digits to its baseline.
                        int edge = VeCellMarks.edge(grid.unit());
                        Rectangle inside = new Rectangle(cell.x + edge, cell.y + edge, cell.width - 2 * edge,
                            cell.height - 2 * edge);
                        Rectangle box = grid.valueBoxForUnitTest(shownRow, col + 1);
                        assertTrue(inside.contains(box), text + ": " + box + " inside " + inside);
                        assertEquals(inside.x, box.x, text + ": from the inside's left " + box);
                        assertEquals(inside.width, box.width, text + ": across the whole inside " + box);
                        assertEquals(baseline, box.y + box.height, text + ": down to the baseline " + box);
                        assertTrue(box.height >= metrics.getAscent() / 2, text + ": the digits' height " + box);
                        Color background = grid.cellColour(row, col);
                        int digits = 0;
                        // Nothing of the tracer inside it: every pixel as without the point.
                        for (int y = box.y; y < box.y + box.height; y++) {
                            for (int x = box.x; x < box.x + box.width; x++) {
                                if (distance(new Color(before.getRGB(x, y)), background) > 200) {
                                    digits++;
                                }
                                assertEquals(before.getRGB(x, y), after.getRGB(x, y), row + "," + col + " '"
                                    + text + "' box at " + x + "," + y + " under the point " + point[0] + "/"
                                    + point[1]);
                            }
                        }
                        assertTrue(digits > 10, "the value '" + text + "' has its digits " + digits);
                    }
                }
            }
            grid.setPoint(Double.NaN, Double.NaN, clock.now += 10_000);
        }
    }

    /**
     * [tag:ve_fill_mark] The mark of a cell the engine runs in (a fill mark, a status shape) stays visible: the
     * operating-point ring and the fed-cell outline do not cover it.
     */
    @Test
    void theRingNeverHidesTheMarkOfTheCellTheEngineRunsIn() throws Exception {
        for (boolean dark : new boolean[]{false, true}) {
            withTheme(dark, () -> {
                VeTableViewTest.Fake fake;
                try {
                    fake = new VeTableViewTest.Fake();
                } catch (com.rusefi.ini.reader.IniParsingException e) {
                    throw new AssertionError(e);
                }
                VeTableViewTest.Clock clock = new VeTableViewTest.Clock();
                VeTableView view = rear(fake, clock);
                VeCellGrid grid = view.grids.get(REAR);
                view.setSize(grid.readable().width + 4, view.getPreferredSize().height);
                layout(view);
                JTable table = grid.table;
                VeTableCells.Table cells = view.cells().tables[REAR];
                int row = 1;
                int col = 2;
                int shownRow = table.getRowCount() - 1 - row;
                for (int kind = 0; kind < 3; kind++) {
                    cells.marks[row][col] = kind == 2 ? 1 << VeTableCells.Mark.LIMITED.ordinal() : 0;
                    cells.builds[row][col] = kind < 2;
                    cells.fill[row][col] = kind == 1 ? 0.5 : 0;
                    BufferedImage before = paintTable(table);
                    grid.setPoint(fake.tunes.get(REAR).ve.x[col], fake.tunes.get(REAR).ve.y[row], clock.now);
                    BufferedImage after = paintTable(table);
                    Rectangle box = grid.markBoxForUnitTest(shownRow, col + 1);
                    assertFalse(box.isEmpty(), "the mark has room");
                    for (int y = box.y; y < box.y + box.height; y++) {
                        for (int x = box.x; x < box.x + box.width; x++) {
                            assertEquals(before.getRGB(x, y), after.getRGB(x, y), (dark ? "dark" : "light") + " mark "
                                + kind + " at " + x + "," + y);
                        }
                    }
                    grid.setPoint(Double.NaN, Double.NaN, clock.now += 10_000);
                }
            });
        }
    }

    private static BufferedImage paintTable(JTable table) {
        BufferedImage image = new BufferedImage(table.getWidth(), table.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            table.paint(g);
        } finally {
            g.dispose();
        }
        return image;
    }

    @Test
    void theLegendCountsTheChangedCellsAndTheDataViewDrawsNoEmptyFrame() throws Exception {
        onEdt(() -> {
            VeTableViewTest.Fake fake = new VeTableViewTest.Fake();
            VeTableView view = rear(fake, new VeTableViewTest.Clock());
            VeCellGrid grid = view.grids.get(REAR);
            view.setSize(3000, 900);
            layout(view);
            view.refresh();
            assertFalse(view.changedLegend.isVisible(), "nothing changed, no entry");
            fake.live = true;
            fake.sinceStart = new double[2][4][5];
            fake.sinceStart[REAR][0][3] = 0.05;
            fake.sinceStart[REAR][2][1] = -0.03;
            view.cells().invalidate();
            view.refresh();
            assertTrue(view.changedLegend.isVisible());
            assertEquals(VeTableView.CHANGED + " 2", view.changedLegend.getText());
            assertSame(view.changedLegend, view.legendPanel.getComponent(
                java.util.Arrays.asList(view.legendPanel.getComponents()).indexOf(
                    view.legend.get(VeTableCells.Mark.WRITTEN)) - 1), "beside Just written");
            Dimension size = new Dimension(grid.minColumn - 1, grid.minRow - 1);
            assertTrue(edgeProfile(paintCell(grid, 0, 3, size), grid.cellColour(0, 3), size)[0] > 0.3,
                "framed in the VE view");
            // 1,1 just written, without data.
            fake.tunes.get(REAR).ve.values[1][1] += 2;
            fake.stamp++;
            view.refresh();
            assertTrue(view.cells().written(REAR, 1, 1) > 0);
            assertTrue(edgeProfile(paintCell(grid, 1, 1, size), grid.cellColour(1, 1), size)[0] > 0.9);
            // In the Change % view the colour says it: no dotted frame on the changed cell.
            view.views.get(VeTableCells.View.CHANGE).doClick();
            assertEquals(0, edgeProfile(paintCell(grid, 0, 3, size), grid.cellColour(0, 3), size)[0], 0.001,
                "no dots in the Change % view");
            view.views.get(VeTableCells.View.DATA).doClick();
            for (int[] cell : new int[][]{{0, 3}, {1, 1}}) {
                assertEquals("", grid.cellText(cell[0], cell[1]), "no data in that cell");
                assertEquals(0, edgeProfile(paintCell(grid, cell[0], cell[1], size),
                    grid.cellColour(cell[0], cell[1]), size)[0], "no empty frame without a value");
            }
        });
    }

    @Test
    void anEmptyAreaSaysWhereTheTableComesFromAndLockReadsDisabledInEveryTheme() throws Exception {
        onEdt(() -> {
            VeTableView view = VeTableViewTest.view(new VeTableViewTest.Fake(), new Node(), new VeTableViewTest.Clock());
            assertEquals("veAction", view.lockButton.getClientProperty(
                com.formdev.flatlaf.FlatClientProperties.STYLE_CLASS), "styled as the pane's quiet buttons");
            view.setSource(null);
            view.setSize(800, 400);
            layout(view);
            assertSame(view.area, view.placeholder.getParent());
            assertEquals(VeTableView.PLACEHOLDER, view.placeholder.getText());
            assertTrue(view.placeholder.getHeight() > 0 && view.placeholder.getWidth() > 0);
            view.setSource(new VeTableViewTest.Fake());
            assertNull(view.placeholder.getParent(), "gone once there are tables");
        });
    }

    static double contrast(Color a, Color b) {
        double x = luminance(a);
        double y = luminance(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    private static double luminance(Color c) {
        return 0.2126 * channel(c.getRed()) + 0.7152 * channel(c.getGreen()) + 0.0722 * channel(c.getBlue());
    }

    private static double channel(int value) {
        double v = value / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    /**
     * The Change % view has a key to its two-sided scale on the legend row: "Less fuel", orange through grey to blue,
     * "more fuel"; the other views do not show it.
     */
    @Test
    void theChangeViewShowsItsTwoSidedScale() throws Exception {
        onEdt(() -> {
            VeTableView view = rear(new VeTableViewTest.Fake(), new VeTableViewTest.Clock());
            view.views.get(VeTableCells.View.VE).doClick();
            assertFalse(view.changeKey.isVisible());
            view.views.get(VeTableCells.View.CHANGE).doClick();
            assertTrue(view.changeKey.isVisible());
            assertSame(view.legendPanel, view.changeKey.getParent());
            assertEquals(VeTableView.LESS_FUEL, view.changeKey.getText());
            assertNotNull(view.changeKey.getToolTipText());
            Icon icon = view.changeKey.getIcon();
            BufferedImage image = new BufferedImage(icon.getIconWidth(), icon.getIconHeight(),
                BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = image.createGraphics();
            try {
                icon.paintIcon(view.changeKey, g, 0, 0);
            } finally {
                g.dispose();
            }
            int bar = UIScale.scale(48);
            int y = icon.getIconHeight() / 2;
            assertTrue(near(new Color(image.getRGB(1, y)), VeCellGrid.leaner()), "less fuel at the left");
            assertTrue(near(new Color(image.getRGB(bar - 2, y)), VeCellGrid.richer()), "more fuel at the right");
            Color middle = CalibrationColorPalette.middle();
            assertTrue(distance(new Color(image.getRGB(bar / 2, y)), middle)
                < 0.4 * distance(VeCellGrid.leaner(), middle), "about no change between");
            view.views.get(VeTableCells.View.DATA).doClick();
            assertFalse(view.changeKey.isVisible());
        });
    }

    /**
     * A table choice that cannot be chosen (Both on a narrow pane) reads fainter than one that can but is not chosen,
     * in both themes: on the dark theme they once looked the same.
     */
    @Test
    void aSegmentThatCannotBeChosenReadsFainterInBothThemes() throws Exception {
        for (boolean dark : new boolean[]{false, true}) {
            withTheme(dark, () -> {
                String theme = dark ? "dark" : "light";
                JToggleButton open = VeTableView.segment("Both");
                JToggleButton closed = VeTableView.segment("Both");
                assertEquals("veSegment", closed.getClientProperty(com.formdev.flatlaf.FlatClientProperties.STYLE_CLASS));
                closed.setEnabled(false);
                Color background = UIManager.getColor("Panel.background");
                int enabled = ink(open, background);
                int disabled = ink(closed, background);
                assertTrue(enabled > 150, theme + ": readable " + enabled);
                assertTrue(disabled < enabled * 0.6, theme + ": disabled " + disabled + " against " + enabled);
            });
        }
    }

    /** The strongest difference from the background of a component's pixels, painted on that background. */
    private static int ink(JComponent c, Color background) {
        c.setSize(c.getPreferredSize());
        c.doLayout();
        BufferedImage image = new BufferedImage(c.getWidth(), c.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(background);
            g.fillRect(0, 0, c.getWidth(), c.getHeight());
            c.paint(g);
        } finally {
            g.dispose();
        }
        int strongest = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                strongest = Math.max(strongest, distance(new Color(image.getRGB(x, y)), background));
            }
        }
        return strongest;
    }

    static void withTheme(boolean dark, Runnable check) throws Exception {
        LookAndFeel previous = UIManager.getLookAndFeel();
        boolean previousFrameDecorated = JFrame.isDefaultLookAndFeelDecorated();
        boolean previousDialogDecorated = JDialog.isDefaultLookAndFeelDecorated();
        Throwable[] failure = new Throwable[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                UiHelper.configureLaf(dark);
                try {
                    check.run();
                } catch (Throwable e) {
                    failure[0] = e;
                }
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                UiHelper.unregisterThemeForUnitTest();
                JFrame.setDefaultLookAndFeelDecorated(previousFrameDecorated);
                JDialog.setDefaultLookAndFeelDecorated(previousDialogDecorated);
                try {
                    UIManager.setLookAndFeel(previous);
                } catch (UnsupportedLookAndFeelException e) {
                    throw new AssertionError(e);
                }
            });
        }
        if (failure[0] instanceof Error) {
            throw (Error) failure[0];
        }
        if (failure[0] instanceof RuntimeException) {
            throw (RuntimeException) failure[0];
        }
        if (failure[0] != null) {
            throw new IllegalStateException(failure[0]);
        }
    }
}
