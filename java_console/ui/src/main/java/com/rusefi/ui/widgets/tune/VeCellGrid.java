package com.rusefi.ui.widgets.tune;

import com.formdev.flatlaf.util.UIScale;
import org.jetbrains.annotations.Nullable;

import javax.accessibility.AccessibleContext;
import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/**
 * One cylinder's VE table in VE Autotune, made for reading at a glance: the RPM axis on top, the load axis on the left,
 * both named in the corner ("kPa \ RPM"), values right aligned, clear of the frames at the cell's sides and below a
 * band that keeps the cell's mark ({@link VeCellMarks}) off the digits, and the running point as in Tuning: a ring where
 * the engine runs, its fading trail and the four cells that point feeds, their values drawn over the ring and the
 * outline so that the tracer never hides them. Rows and columns share the room given, between their readable size and a largest one,
 * and the values' font grows with the cells; below the readable size the table scrolls, its columns at their readable
 * width. Sizes change only with the room, the scale or the theme, never with data. Cells are never edited here;
 * selected cells can be locked. Only changed cells are repainted, and painting only reads what {@link VeTableCells}
 * stored.
 */
final class VeCellGrid extends JPanel {
    /** Full colour of the change view at this many percent, either way. */
    static final double CHANGE_FULL = 10;
    /** Full colour of the data view at this many seconds of steady data. */
    static final double DATA_FULL = 5;
    /** The widest values a cell must show readably: VE up to 999.9, seconds, and changes with their sign. */
    static final String WIDEST = "888.8";
    static final String WIDEST_CHANGE = "+88.8";
    /** Room around an axis value or an RPM at 100 %; values keep {@link VeCellMarks#edge} on both sides instead. */
    static final int PADDING = 6;
    /** The console's normal font size at 100 %: a larger table font is a larger console scale. */
    static final float NORMAL_FONT = 12f;
    /** The values' font grows with the row up to this share of its height... */
    static final double FONT_SHARE = 0.6;
    /** ...and up to this many times the table's own font. */
    static final float MAX_FONT = 2.2f;
    /** Digits hang below the baseline from this share of their height; a round foot reaches a fiftieth. */
    private static final double HANGING_SHARE = 0.1;
    /** The ring where the engine runs is this share of a cell wide and high at least: it rings the value. */
    static final double RING_SHARE = 0.84;
    /** The digits stay below this share of the cell's height, the band above them is the marks' room. */
    static final double MARK_BAND_SHARE = 0.4;
    /** Rows share the room up to this many times their readable height. */
    static final int MAX_ROW_FACTOR = 3;
    /** After the operator scrolled or moved in the table by hand, the view follows the running point again this late. */
    static final long HAND_SCROLL_MILLIS = 5000;

    final int index;
    final String name;
    private final VeTableCells cells;
    private final VeTableCells.Table data;
    private final VeAutotune tune;
    private VeTableCells.View view = VeTableCells.View.VE;
    final JTable table;
    private final JScrollPane scroll;
    private final JLabel title = new JLabel();
    /** Cell colours of the view shown, stored rows. */
    private final Color[][] colours;
    private final String[] loadText;
    private Border focusBorder;
    private Border padding;
    private Border axisPadding;
    /** The readable row height and column widths at the table's own font: the smallest the table shows. */
    int minRow;
    int minColumn;
    int axisColumn;
    /** The widest value at the table's own font, as the label lays it out. */
    private int widest;
    /** The table's unit: the console's scale, or its font against {@link #NORMAL_FONT}; marks and lines follow it. */
    private float unit = 1;
    /** The room at a value cell's sides that only frames use ({@link VeCellMarks#edge}). */
    private int edge;
    /** The band above the digits kept for the cell's mark ({@link VeCellMarks#band}). */
    private int band;
    /** Height of the digits at the table's own font. */
    private int normalDigits;
    /** Strokes of the running point for the cells' size, made when the size changes, not while painting. */
    private Stroke trailEdge;
    private Stroke trailCore;
    private Stroke dotEdge;
    private Stroke dotCore;
    private Stroke fedLine;
    private float fedWidth;
    private final Ellipse2D.Double dot = new Ellipse2D.Double();
    private final java.awt.geom.Rectangle2D.Float fedBox = new java.awt.geom.Rectangle2D.Float();
    /** The sizes follow the scale and the theme: taken again after either changed. */
    private boolean measured;
    /** The values' font for the cells' size, and how much larger it is than the table's own font. */
    private Font cellFont;
    private Font axisFont;
    private float look = 1;
    /** Height of the digits above their baseline in {@link #cellFont}. */
    private int digitAscent;
    /** How far digits hang below the baseline in the values' font, and in the table's own; see {@link #hanging}. */
    private int digitHanging;
    private int normalHanging;
    /** The running point as fractional cell indexes (column, stored row); NaN while there is none. */
    private double pointX = Double.NaN;
    private double pointY = Double.NaN;
    /** Recent points {column, row, time}, oldest first, in a ring. */
    private final double[][] trail = new double[TuningTableView.TRAIL_MAX_POINTS][3];
    private int trailStart;
    private int trailSize;
    private long pointTime;
    /** Where the overlay was painted last, so that only that area is repainted when the point moves. */
    private final Rectangle overlay = new Rectangle();
    /** The table's axes for {@link #aim()}, in the units the table shows. */
    private final VeCellAim.Axis rpmAxis;
    private final VeCellAim.Axis loadAxis;
    /** Where the engine runs against the nearest cell, from the newest point. */
    private VeCellAim aim = VeCellAim.NONE;
    /** The steadied point for the cell target box; the tracer and the outline keep the raw point. */
    private final VeSteadyAim steady = new VeSteadyAim();
    /** The operator scrolled or moved in the table by hand at {@link #handScrolledAt}. */
    private boolean handScrolled;
    private long handScrolledAt;

    /**
     * @param lock locks the selected cells; bound to the key L with {@code unlock} and offered in the context menu
     */
    VeCellGrid(VeTableCells cells, int index, String name, Action lock, Action unlock) {
        this(cells, index, name, lock, unlock, null, null);
    }

    /**
     * @param clearMarks [tag:ve_cell_marks] clears the selected cells' touched marks, offered in the context menu; null
     * for none
     * @param clearAllMarks clears those of every cell shown
     */
    VeCellGrid(VeTableCells cells, int index, String name, Action lock, Action unlock, @Nullable Action clearMarks,
               @Nullable Action clearAllMarks) {
        super(new BorderLayout(0, 2));
        this.cells = cells;
        this.index = index;
        this.name = name;
        data = cells.tables[index];
        tune = cells.source().tune(index);
        colours = new Color[data.rows][data.cols];
        rpmAxis = VeCellAim.Axis.rpm(tune.ve.x, data.cols);
        loadAxis = VeCellAim.Axis.load(tune.ve.y, data.rows, tune.loadUnit, tune.ve.yRatio);
        loadText = new String[data.rows];
        for (int row = 0; row < data.rows; row++) {
            loadText[row] = VeLimits.number(tune.ve.y[row], tune.ve.yRatio);
        }
        table = new Grid();
        table.setModel(new Model());
        table.setDefaultRenderer(Object.class, new Renderer());
        table.setCellSelectionEnabled(true);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        table.getTableHeader().setReorderingAllowed(false);
        table.getTableHeader().setResizingAllowed(false);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(1, 1));
        table.getAccessibleContext().setAccessibleName(name + " VE table");
        table.getAccessibleContext().setAccessibleDescription("Columns are RPM, rows are load in "
            + (tune.loadUnit.isEmpty() ? "the table's units" : tune.loadUnit) + ". Arrows move, L locks or unlocks "
            + "the selected cells, Tab leaves the table.");
        // Tab leaves the table; arrows move inside it.
        table.setFocusTraversalKeys(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS, new HashSet<>(Arrays.asList(
            KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0), KeyStroke.getKeyStroke(KeyEvent.VK_TAB, KeyEvent.CTRL_DOWN_MASK))));
        table.setFocusTraversalKeys(KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS, new HashSet<>(Arrays.asList(
            KeyStroke.getKeyStroke(KeyEvent.VK_TAB, KeyEvent.SHIFT_DOWN_MASK),
            KeyStroke.getKeyStroke(KeyEvent.VK_TAB, KeyEvent.SHIFT_DOWN_MASK | KeyEvent.CTRL_DOWN_MASK))));
        table.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_L, 0), "veLock");
        table.getActionMap().put("veLock", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                (lock.isEnabled() ? lock : unlock).actionPerformed(e);
            }
        });
        table.addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                if (table.getSelectedRow() < 0) {
                    table.changeSelection(0, 1, false, false);
                }
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                menu(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                menu(e);
            }

            private void menu(MouseEvent e) {
                if (!e.isPopupTrigger()) {
                    return;
                }
                int row = table.rowAtPoint(e.getPoint());
                int column = table.columnAtPoint(e.getPoint());
                if (row >= 0 && column > 0 && !table.isCellSelected(row, column)) {
                    table.changeSelection(row, column, false, false);
                }
                table.requestFocusInWindow();
                JPopupMenu menu = new JPopupMenu();
                menu.add(lock);
                menu.add(unlock);
                if (clearMarks != null && clearAllMarks != null) {
                    menu.addSeparator();
                    menu.add(clearMarks);
                    menu.add(clearAllMarks);
                }
                menu.show(table, e.getX(), e.getY());
            }
        });
        // Scrolled sideways, a column partly under the load axis or past the right edge shows no number: a cut one
        // would read as another value, such as 750 for 1750.
        TableCellRenderer headers = (t, value, selected, focus, row, column) -> table.getTableHeader()
            .getDefaultRenderer().getTableCellRendererComponent(t, shownWhole(column) ? value : " ", selected, focus,
                row, column);
        for (int col = 1; col <= data.cols; col++) {
            table.getColumnModel().getColumn(col).setHeaderRenderer(headers);
        }
        scroll = new JScrollPane(table) {
            @Override
            public void doLayout() {
                fit();
                super.doLayout();
            }
        };
        scroll.setBorder(BorderFactory.createEmptyBorder());
        // Scrolling by hand: the wheel, the scroll bars, or moving the selection with the keys or the mouse.
        scroll.addMouseWheelListener(e -> handScrolled());
        MouseAdapter bars = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                handScrolled();
            }
        };
        scroll.getVerticalScrollBar().addMouseListener(bars);
        scroll.getHorizontalScrollBar().addMouseListener(bars);
        table.getSelectionModel().addListSelectionListener(e -> handScrolled());
        table.getColumnModel().getSelectionModel().addListSelectionListener(e -> handScrolled());
        title.setText(name);
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        add(title, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
        measure();
        recolour();
    }

    /** The corner of the axes names both: the load's unit, then RPM. */
    String corner() {
        return (tune.loadUnit.isEmpty() ? "Load" : tune.loadUnit) + " \\ RPM";
    }

    /**
     * The readable sizes at the table's own font, which follows the scale and the theme: a row as high as the text,
     * and as the digits with the mark's band above them and the frames' edge below; a column as wide as the widest
     * value with the frames' edge on both sides, or as an RPM; the load axis as wide as its values and the corner.
     */
    private void measure() {
        measured = true;
        Font base = table.getFont();
        FontMetrics values = table.getFontMetrics(base);
        unit = Math.max(UIScale.scale(1f), base.getSize2D() / NORMAL_FONT);
        edge = VeCellMarks.edge(unit);
        band = VeCellMarks.band(unit);
        int pad = UIScale.scale(PADDING);
        axisPadding = BorderFactory.createEmptyBorder(0, pad / 3, 0, pad);
        normalDigits = digitHeight(base);
        normalHanging = hanging(base);
        int spacing = table.getIntercellSpacing().height;
        minRow = Math.max(values.getHeight() + 2, band + normalDigits + normalHanging + edge + spacing);
        JTableHeader header = table.getTableHeader();
        FontMetrics labels = header.getFontMetrics(header.getFont());
        int rpm = 0;
        for (int col = 0; col < data.cols; col++) {
            rpm = Math.max(rpm, labels.stringWidth(table.getModel().getColumnName(col + 1)));
        }
        widest = Math.max(values.stringWidth(WIDEST), values.stringWidth(WIDEST_CHANGE));
        // The label lays the value out by its advance; the digit's own room at its right may reach into the edge.
        minColumn = Math.max(widest + 2 * edge - rightBearing(base), rpm + pad) + table.getIntercellSpacing().width;
        int load = 0;
        for (String text : loadText) {
            load = Math.max(load, values.stringWidth(text));
        }
        Component corner = header.getDefaultRenderer().getTableCellRendererComponent(table, corner(), false, false,
            -1, 0);
        axisColumn = Math.max(load + 2 * pad, corner.getPreferredSize().width + 2);
        TableColumn axis = table.getColumnModel().getColumn(0);
        axis.setMinWidth(0);
        axis.setMaxWidth(axisColumn);
        axis.setMinWidth(axisColumn);
        axis.setPreferredWidth(axisColumn);
        for (int col = 1; col <= data.cols; col++) {
            // Also the width while the table scrolls sideways, so that as many columns as fit show.
            table.getColumnModel().getColumn(col).setMinWidth(minColumn);
            table.getColumnModel().getColumn(col).setPreferredWidth(minColumn);
        }
        cellFont = null;
        if (table.getRowHeight() < minRow) {
            table.setRowHeight(minRow);
        }
        fitFont(minColumn - table.getIntercellSpacing().width, table.getRowHeight() - spacing);
    }

    /**
     * The height of the digits above their baseline in this font: that of the outline, or of the pixels drawn where the
     * font's hinting makes them a row taller.
     */
    private int digitHeight(Font font) {
        java.awt.font.FontRenderContext context = table.getFontMetrics(font).getFontRenderContext();
        java.awt.font.GlyphVector digit = font.createGlyphVector(context, "8");
        return Math.max((int) Math.ceil(-digit.getVisualBounds().getY()), -digit.getPixelBounds(context, 0, 0).y);
    }

    /**
     * The room below the baseline that a font with old-style digits needs, whose 3, 4, 5, 7 and 9 hang there: the
     * frames keep clear of it too. None in a font whose digits stand on the baseline, a round foot's pixel aside.
     */
    private int hanging(Font font) {
        java.awt.font.FontRenderContext context = table.getFontMetrics(font).getFontRenderContext();
        java.awt.geom.Rectangle2D ink = font.createGlyphVector(context, "3459").getVisualBounds();
        return ink.getMaxY() > HANGING_SHARE * ink.getHeight() ? (int) Math.ceil(ink.getMaxY()) : 0;
    }

    /** The room a digit keeps at its right in this font: the value may use it up to the edge. */
    private int rightBearing(Font font) {
        java.awt.font.FontRenderContext context = table.getFontMetrics(font).getFontRenderContext();
        java.awt.geom.Rectangle2D ink = font.createGlyphVector(context, "8").getVisualBounds();
        return Math.max(0, (int) Math.floor(table.getFontMetrics(font).stringWidth("8") - ink.getMaxX()));
    }

    private void measured() {
        if (!measured) {
            measure();
        }
    }

    /** The column shows whole: not partly under the load axis kept at the left edge, nor cut at the right. */
    boolean shownWhole(int column) {
        if (column <= 0) {
            return true;
        }
        Rectangle visible = table.getVisibleRect();
        Rectangle cell = table.getCellRect(0, column, true);
        int axis = table.getColumnModel().getColumn(0).getWidth();
        return cell.x >= visible.x + axis && cell.x + cell.width <= visible.x + visible.width + 1;
    }

    /** The smallest size at which every value stays readable without scrolling. */
    Dimension readable() {
        measured();
        int width = axisColumn + data.cols * minColumn + 2;
        int header = table.getTableHeader().getPreferredSize().height;
        // A row's height includes the line between rows.
        int height = title.getPreferredSize().height + 2 + header + data.rows * minRow + 2;
        return new Dimension(width, height);
    }

    /** The readable width with room for the scroll bar a short table shows at its right. */
    int readableWithScrollBar() {
        return readable().width + scroll.getVerticalScrollBar().getPreferredSize().width;
    }

    /** The height that shows the RPM axis and this many rows whole, with room for a sideways scroll bar. */
    int heightFor(int rows) {
        measured();
        int header = table.getTableHeader().getPreferredSize().height;
        return header + rows * minRow + 2 + scroll.getHorizontalScrollBar().getPreferredSize().height;
    }

    /** The values' font now. */
    Font cellFont() {
        return cellFont;
    }

    /** How much larger the values' font is than the table's own: 1 at the readable size. */
    float look() {
        return look;
    }

    /** The cylinder's name above the table, needed only while both tables show. */
    void showTitle(boolean show) {
        if (title.isVisible() != show) {
            title.setVisible(show);
            revalidate();
        }
    }

    /**
     * Rows and columns share the room the scroll pane has, from its own size, so the result does not depend on which
     * scroll bars showed before; the values' font follows the cells.
     */
    private void fit() {
        measured();
        Insets insets = scroll.getInsets();
        int width = scroll.getWidth() - insets.left - insets.right;
        int height = scroll.getHeight() - insets.top - insets.bottom - table.getTableHeader().getPreferredSize().height;
        if (width <= 0 || height <= 0) {
            return;
        }
        if (height < data.rows * minRow) {
            width -= scroll.getVerticalScrollBar().getPreferredSize().width;
        }
        boolean sideways = width < readable().width;
        if (sideways) {
            height -= scroll.getHorizontalScrollBar().getPreferredSize().height;
        }
        // A row's height includes the line between rows; what the rows cannot share evenly goes to the top ones.
        int row = Math.max(minRow, Math.min(MAX_ROW_FACTOR * minRow, height / data.rows));
        int extra = row == height / data.rows ? height % data.rows : 0;
        if (row != table.getRowHeight()) {
            table.setRowHeight(row);
        }
        for (int shown = 0; shown < data.rows; shown++) {
            int wanted = row + (shown < extra ? 1 : 0);
            if (table.getRowHeight(shown) != wanted) {
                table.setRowHeight(shown, wanted);
            }
        }
        int column = sideways ? minColumn : (width - axisColumn) / data.cols;
        fitFont(column - table.getIntercellSpacing().width, row - table.getIntercellSpacing().height);
    }

    /**
     * The values' font for cells of this size: {@link #FONT_SHARE} of the row's height while the widest value fits the
     * width between the frames' edges and the digits fit under the mark's band, never smaller than the table's own font
     * nor larger than {@link #MAX_FONT} times it. The value sits as low as needed to clear the band, but never in the
     * edge at the bottom. The running point's lines follow the font.
     */
    private void fitFont(int cellWidth, int cellHeight) {
        Font base = table.getFont();
        float normal = base.getSize2D();
        double byHeight = (cellHeight + table.getIntercellSpacing().height) * FONT_SHARE;
        double byWidth = normal * (cellWidth - 2 * edge) / (double) Math.max(1, widest);
        // Checked below with the real advance of the size found, which is not quite proportional.
        int above = Math.max(band, (int) Math.round(cellHeight * MARK_BAND_SHARE));
        double byBand = normal * (cellHeight - above - edge)
            / (double) Math.max(1, normalDigits + normalHanging);
        float size = Math.max(normal, (float) Math.floor(Math.min(normal * MAX_FONT,
            Math.min(byHeight, Math.min(byWidth, byBand)))));
        Font font = size == normal ? base : base.deriveFont(size);
        FontMetrics metrics = table.getFontMetrics(font);
        while (size > normal && Math.max(metrics.stringWidth(WIDEST), metrics.stringWidth(WIDEST_CHANGE))
            > cellWidth - 2 * edge + rightBearing(font)) {
            size--;
            font = size == normal ? base : base.deriveFont(size);
            metrics = table.getFontMetrics(font);
        }
        int digits = digitHeight(font);
        // Where a centred value's digits would be, and how far down it moves to clear the band.
        int centred = cellHeight / 2 - metrics.getHeight() / 2 + metrics.getAscent();
        int hangs = hanging(font);
        int down = Math.min(above + digits - centred, cellHeight - edge - hangs - centred);
        // Up only for digits that hang below the baseline.
        int up = hangs == 0 ? 0 : Math.max(0, -down);
        down = Math.max(0, down);
        int right = Math.max(0, edge - rightBearing(font));
        Border next = BorderFactory.createEmptyBorder(2 * down, edge, 2 * up, right);
        if (cellFont != null && cellFont.getSize2D() == size && padding != null
            && padding.getBorderInsets(table).equals(next.getBorderInsets(table))) {
            return;
        }
        padding = next;
        focusBorder = new Inside(BorderFactory.createLineBorder(CalibrationColorPalette.selection(), 2), padding);
        cellFont = font;
        digitAscent = digits;
        digitHanging = hangs;
        look = size / normal;
        // The load axis grows with the values as far as its column allows.
        float axisSize = size;
        int load = 0;
        for (String text : loadText) {
            load = Math.max(load, metrics.stringWidth(text));
        }
        int axisRoom = axisColumn - 2 * UIScale.scale(PADDING);
        if (load > axisRoom) {
            axisSize = Math.max(normal, (float) Math.floor(size * axisRoom / (double) load));
        }
        axisFont = axisSize == normal ? base : base.deriveFont(axisSize);
        // The running point: the outline of the fed cells at least two lines wide, the ring at least
        // RING_SHARE of the row; all strokes made here, none while painting.
        float k = strokeScale();
        fedWidth = Math.max(2 * unit, 1.5f * k);
        fedLine = new BasicStroke(fedWidth, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f,
            new float[]{2.5f * fedWidth, 2f * fedWidth}, 0f);
        trailEdge = new BasicStroke(3f * k);
        trailCore = new BasicStroke(k);
        dotEdge = new BasicStroke(Math.max(4f * k, 2f * fedWidth));
        dotCore = new BasicStroke(Math.max(2f * k, fedWidth));
        table.repaint();
    }

    /** How far the values' digits hang below their baseline now, for tests. */
    int hangingForUnitTest() {
        return digitHanging;
    }

    /** The values' room from the cell's sides now, for tests. */
    Insets paddingForUnitTest() {
        return padding.getBorderInsets(table);
    }

    /** The table's unit: the console's scale, or its font at a larger console scale. */
    float unit() {
        return unit;
    }

    /**
     * A border painted over the cell's padding, taking no room of its own, so a selected or focused value does not
     * move into the frames' edge.
     */
    private static final class Inside implements Border {
        private final Border drawn;
        private final Border room;

        Inside(Border drawn, Border room) {
            this.drawn = drawn;
            this.room = room;
        }

        @Override
        public void paintBorder(Component c, Graphics g, int x, int y, int width, int height) {
            drawn.paintBorder(c, g, x, y, width, height);
        }

        @Override
        public Insets getBorderInsets(Component c) {
            return room.getBorderInsets(c);
        }

        @Override
        public boolean isBorderOpaque() {
            return false;
        }
    }

    /** The view shown. */
    VeTableCells.View view() {
        return view;
    }

    void setView(VeTableCells.View view) {
        if (this.view != view) {
            this.view = view;
            recolour();
            table.repaint();
        }
    }

    /** All cells take the colours of the view and scale shown. */
    void recolour() {
        for (int row = 0; row < data.rows; row++) {
            for (int col = 0; col < data.cols; col++) {
                colours[row][col] = colourOf(row, col);
            }
        }
    }

    /** Cells whose fuel changed since Start: they carry the thin frame. */
    int changedCount() {
        if (!data.sinceStart) {
            return 0;
        }
        int count = 0;
        for (int row = 0; row < data.rows; row++) {
            for (int col = 0; col < data.cols; col++) {
                if (Math.abs(data.change[row][col]) >= 0.05) {
                    count++;
                }
            }
        }
        return count;
    }

    /** The colour of a stored cell in the view shown, as the table paints it without selection; null before colouring. */
    Color cellColour(int row, int col) {
        return colours[row][col];
    }

    /** The text of a stored cell in the view shown, as the table shows it. */
    String cellText(int row, int col) {
        return data.text(view, row, col);
    }

    /** The cell target box's value: that of the view shown, and in the To do view the AFR error view's. */
    String boxText(int row, int col) {
        return view == VeTableCells.View.TODO ? data.text(VeTableCells.View.ERROR, row, col) : cellText(row, col);
    }

    /** The cell target box's colour, for {@link #boxText}. */
    Color boxColour(int row, int col) {
        return view == VeTableCells.View.TODO ? colour(VeTableCells.View.ERROR, data.error[row][col], 0, 0,
            data.inBand[row][col]) : cellColour(row, col);
    }

    /** One cell changed: its colour is taken again and only it is repainted. */
    void cellChanged(int row, int col) {
        colours[row][col] = colourOf(row, col);
        table.repaint(table.getCellRect(data.rows - 1 - row, col + 1, true));
    }

    /**
     * The colour of a value in a view; in the AFR error view a cell inside its leave-alone band is neutral, so what is
     * left to do stands out.
     */
    static Color colour(VeTableCells.View view, double value, double min, double max, boolean inBand) {
        return view == VeTableCells.View.ERROR && inBand ? CalibrationColorPalette.middle()
            : colour(view, value, min, max);
    }

    /** How strongly the To do view fills a done cell, and one with data to add to, over the plain cell colour. */
    private static final double DONE_FILL = 0.3;
    private static final double DATA_FILL = 0.25;

    /**
     * [tag:ve_cell_need] A cell's colour in the To do view: green for done, the AFR error's for a cell still off, light
     * for one with data, plain for the rest. Each look also has a sign that is no colour.
     * @param error the cell's AFR error in percent
     */
    static Color toDoColour(VeCellNeed need, double error) {
        switch (need.look) {
            case DONE:
                return CalibrationColorPalette.mix(CalibrationColorPalette.middle(), VeCellMarks.done(), DONE_FILL);
            case STILL_OFF:
                return colour(VeTableCells.View.ERROR, error, 0, 0);
            case RIDE_MORE:
                return dataFill();
            default:
                return CalibrationColorPalette.middle();
        }
    }

    /** The To do view's light fill of a cell with data to add to. */
    static Color dataFill() {
        return CalibrationColorPalette.mix(CalibrationColorPalette.middle(), dataColour(), DATA_FILL);
    }

    /** A stored cell's colour in the view shown. */
    private Color colourOf(int row, int col) {
        if (view == VeTableCells.View.TODO) {
            return toDoColour(data.need[row][col], data.error[row][col]);
        }
        return colour(view, data.value(view, row, col), data.veMin, data.veMax, data.inBand[row][col]);
    }

    /** The colour of a value in a view: the console's heat colours for VE, diverging for changes, one hue for data. */
    static Color colour(VeTableCells.View view, double value, double min, double max) {
        switch (view) {
            case CHANGE:
            case ERROR:
            case TODO:
                // AFR error: lean needs more fuel, so it takes the more-fuel colour, at the same strength.
                if (!(Math.abs(value) >= 0.05)) {
                    return CalibrationColorPalette.middle();
                }
                return CalibrationColorPalette.mix(CalibrationColorPalette.middle(), value > 0 ? richer() : leaner(),
                    Math.min(1, Math.sqrt(Math.abs(value) / CHANGE_FULL)));
            case DATA:
                if (!(value >= 0.05)) {
                    return CalibrationColorPalette.middle();
                }
                return CalibrationColorPalette.mix(CalibrationColorPalette.middle(), dataColour(),
                    Math.min(1, Math.sqrt(value / DATA_FULL)));
            default:
                return Double.isFinite(value) ? CalibrationColorPalette.background(value, min, max)
                    : CalibrationColorPalette.middle();
        }
    }

    /** More fuel: blue. */
    static Color richer() {
        return themed("Console.VeAutotune.richer", 0x4A90D9);
    }

    /** Less fuel: orange. */
    static Color leaner() {
        return themed("Console.VeAutotune.leaner", 0xF08C3A);
    }

    static Color dataColour() {
        return themed("Console.VeAutotune.data", 0x7E6BC4);
    }

    private static Color themed(String key, int lightFallback) {
        return TuningStyle.color(key, new Color(lightFallback)); // [tag:fixed_color] light fallback of a theme key
    }

    /** The selected value cells as stored {row, col}. */
    List<int[]> selectedCells() {
        List<int[]> selected = new ArrayList<>();
        for (int row : table.getSelectedRows()) {
            for (int column : table.getSelectedColumns()) {
                if (column > 0 && table.isCellSelected(row, column)) {
                    selected.add(new int[]{data.rows - 1 - row, column - 1});
                }
            }
        }
        return selected;
    }

    /** [tag:ve_result_card] Outlined cells as stored {row, col}; never a selection, so Lock cells does not act on them. */
    private List<int[]> outlined = Collections.emptyList();

    /** Outlines these cells instead of the ones before; none for an empty list. */
    void outline(List<int[]> cells) {
        outlined = cells;
        table.repaint();
    }

    List<int[]> outlined() {
        return outlined;
    }

    /**
     * Scrolls to the first outlined cell unless one of them is in view. Only once the table is laid out: before that it
     * has no size to scroll in.
     */
    void showOutlined() {
        Rectangle first = null;
        for (int[] cell : outlined) {
            Rectangle block = withAxis(table.getCellRect(data.rows - 1 - cell[0], cell[1] + 1, true));
            if (table.getVisibleRect().contains(block)) {
                return;
            }
            first = first == null ? block : first;
        }
        if (first != null) {
            table.scrollRectToVisible(first);
            // The view does not jump back to the running point at once.
            handScrolled();
        }
    }

    /** With the width of the load axis, which stays at the left edge over the cells. */
    private Rectangle withAxis(Rectangle block) {
        int axis = table.getColumnModel().getColumn(0).getWidth();
        block.x -= axis;
        block.width += axis;
        return block;
    }

    /**
     * [tag:ve_result_card] Solid frames in the cells' own text colour, one line inside their edges, so a done or changed
     * cell's own frame still shows outside them. They are cut where the cell shows something: its value with a pixel
     * around it, its shape or fill circle and its badge ({@link VeCellMarks#cutOut}).
     */
    private void paintOutlines(Graphics2D g) {
        int inset = Math.max(1, Math.round(unit));
        int width = Math.max(1, Math.round(2 * unit));
        for (int[] cell : outlined) {
            int shownRow = data.rows - 1 - cell[0];
            int column = cell[1] + 1;
            Rectangle r = table.getCellRect(shownRow, column, false);
            if (!g.hitClip(r.x, r.y, r.width, r.height)) {
                continue;
            }
            Rectangle frame = new Rectangle(inset, inset, r.width - 2 * inset, r.height - 2 * inset);
            Area area = new Area(frame);
            frame.grow(-width, -width);
            area.subtract(new Area(frame));
            Renderer renderer = (Renderer) table.prepareRenderer(table.getCellRenderer(shownRow, column), shownRow,
                column);
            VeCellMarks.Ink ink = renderer.ink(renderer.getText(), r.width, r.height);
            if (!renderer.getText().isEmpty()) {
                // One pixel clear at any size: more would take the line away beside the value.
                area.subtract(new Area(new Rectangle(ink.left - 1, ink.top - 1, ink.right - ink.left + 2,
                    digitAscent + 2)));
            }
            VeCellMarks.cutOut(area, data.marks[cell[0]][cell[1]],
                data.builds[cell[0]][cell[1]] || data.fill[cell[0]][cell[1]] > 0, r.width, r.height, ink, unit);
            area.transform(AffineTransform.getTranslateInstance(r.x, r.y));
            g.setColor(CalibrationColorPalette.foreground(colours[cell[0]][cell[1]]));
            g.fill(area);
        }
    }

    /**
     * The running point in the table's units; NaN for none. A point that moved joins the trail, one that stays only
     * refreshes its time, and points older than {@link TuningTableView#TRAIL_MILLIS} drop off, as in Tuning.
     */
    void setPoint(double rpm, double load, long now) {
        aim = VeCellAim.next(aim, rpmAxis, loadAxis, rpm, load);
        Double x = LiveOperatingPoint.axisPosition(tune.ve.x, data.cols, rpm);
        Double y = LiveOperatingPoint.axisPosition(tune.ve.y, data.rows, load);
        double newX = x == null || y == null ? Double.NaN : x;
        double newY = x == null || y == null ? Double.NaN : y;
        pointTime = now;
        if (Double.isNaN(newX)) {
            trailSize = 0;
        } else if (trailSize > 0 && last()[0] == newX && last()[1] == newY) {
            last()[2] = now;
        } else {
            if (trailSize == trail.length) {
                trailStart = (trailStart + 1) % trail.length;
                trailSize--;
            }
            double[] point = trail[(trailStart + trailSize) % trail.length];
            point[0] = newX;
            point[1] = newY;
            point[2] = now;
            trailSize++;
        }
        while (trailSize > 0 && now - trail[trailStart][2] > TuningTableView.TRAIL_MILLIS) {
            trailStart = (trailStart + 1) % trail.length;
            trailSize--;
        }
        if (newX == pointX && newY == pointY && trailSize <= 1) {
            follow(now);
            return;
        }
        pointX = newX;
        pointY = newY;
        follow(now);
        Rectangle before = new Rectangle(overlay);
        overlayBounds(overlay);
        before.add(overlay);
        if (!before.isEmpty()) {
            table.repaint(before);
        }
    }

    /** Where the engine runs against the nearest cell, for the cell target box; {@link VeCellAim#NONE} without a point. */
    VeCellAim aim() {
        return aim;
    }

    /** One frame for the cell target box's steadied point ({@link VeSteadyAim}), on the frames' clock. */
    void steadyPoint(double time, double rpm, double load) {
        steady.add(time, rpmAxis, loadAxis, rpm, load);
    }

    /** No live data: the cell target box's steadied point starts afresh. */
    void clearSteadyPoint() {
        steady.clear();
    }

    /** The steadied aim the cell target box shows; {@link VeCellAim#NONE} without a point. */
    VeCellAim steadyAim() {
        return steady.aim();
    }

    /** Where the cell target box draws its crosshair from ({@link VeSteadyAim#drawn}); null without a point. */
    @Nullable
    VeSteadyAim.Drawn steadyDrawn() {
        return steady.drawn();
    }

    void handScrolled() {
        handScrolled = true;
        handScrolledAt = cells.now();
    }

    /**
     * Scrolls the four cells the running point feeds into view when the table does not show them all, unless the
     * operator scrolled by hand within {@link #HAND_SCROLL_MILLIS}.
     */
    private void follow(long now) {
        int[] fed = fedCells();
        if (fed == null || handScrolled && now - handScrolledAt < HAND_SCROLL_MILLIS) {
            return;
        }
        // Not under the load axis that stays at the left edge.
        Rectangle block = withAxis(table.getCellRect(data.rows - 1 - fed[3], fed[0] + 1, true)
            .union(table.getCellRect(data.rows - 1 - fed[1], fed[2] + 1, true)));
        if (!table.getVisibleRect().contains(block)) {
            table.scrollRectToVisible(block);
        }
    }

    private double[] last() {
        return trail[(trailStart + trailSize - 1) % trail.length];
    }

    /** The four cells the point feeds, as stored {first column, first row, last column, last row}; null for none. */
    int[] fedCells() {
        if (Double.isNaN(pointX)) {
            return null;
        }
        int x0 = (int) Math.floor(pointX + 1e-6);
        int y0 = (int) Math.floor(pointY + 1e-6);
        int x1 = pointX - x0 > 1e-6 ? Math.min(data.cols - 1, x0 + 1) : x0;
        int y1 = pointY - y0 > 1e-6 ? Math.min(data.rows - 1, y0 + 1) : y0;
        return new int[]{x0, y0, x1, y1};
    }

    private void overlayBounds(Rectangle bounds) {
        bounds.setBounds(0, 0, 0, 0);
        int[] fed = fedCells();
        if (fed == null) {
            return;
        }
        bounds.setBounds(table.getCellRect(data.rows - 1 - fed[3], fed[0] + 1, true)
            .union(table.getCellRect(data.rows - 1 - fed[1], fed[2] + 1, true)));
        int radius = (int) Math.ceil(Math.max(ringRadius(), ringHalfWidth()));
        for (int i = 0; i < trailSize; i++) {
            double[] point = trail[(trailStart + i) % trail.length];
            bounds.add((int) centreX(point[0]) - radius, (int) centreY(point[1]) - radius);
            bounds.add((int) centreX(point[0]) + radius, (int) centreY(point[1]) + radius);
        }
        int line = (int) Math.ceil(Math.max(4 * strokeScale(), 2 * fedWidth)) + 1;
        bounds.grow(line, line);
    }

    /** Lines of the running point grow with the table's unit and with the cells. */
    float strokeScale() {
        return unit * look;
    }

    /** The ring's height: Tuning's radius grown with the scale and the cells, at least {@link #RING_SHARE} of a row. */
    double ringRadius() {
        return Math.max(TuningTableView.LIVE_DOT_RADIUS * strokeScale(), RING_SHARE * table.getRowHeight() / 2);
    }

    /** The ring's half width: as the height, or {@link #RING_SHARE} of a column, so that it rings the value. */
    double ringHalfWidth() {
        int column = table.getColumnCount() > 1 ? table.getColumnModel().getColumn(1).getWidth() : 0;
        return Math.max(ringRadius(), RING_SHARE * column / 2);
    }

    /** The width of the fed cells' outline now. */
    float fedWidthForUnitTest() {
        return fedWidth;
    }

    private double centreX(double column) {
        int from = (int) Math.floor(column);
        double start = table.getCellRect(0, from + 1, true).getCenterX();
        double fraction = column - from;
        return fraction == 0 ? start : start + fraction * (table.getCellRect(0, from + 2, true).getCenterX() - start);
    }

    private double centreY(double row) {
        int from = (int) Math.floor(row);
        double start = table.getCellRect(data.rows - 1 - from, 1, true).getCenterY();
        double fraction = row - from;
        return fraction == 0 ? start
            : start + fraction * (table.getCellRect(data.rows - 2 - from, 1, true).getCenterY() - start);
    }

    /**
     * The four fed cells outlined, the trail, and the ring where the engine runs, as in Tuning: black edges with white
     * cores, so they show on every cell colour of both themes, their lines growing with the cells. The outline is the
     * table's widest line, so the eye finds the engine before any framed cell, drawn over every mark and frame. The fed
     * cells' values are drawn again on top with a margin of their own cell, so neither the ring, the trail nor the
     * outline ever covers or touches a digit.
     */
    private void paintPoint(Graphics2D g) {
        int[] fed = fedCells();
        if (fed == null) {
            return;
        }
        Object antialias = g.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Rectangle block = table.getCellRect(data.rows - 1 - fed[3], fed[0] + 1, true)
            .union(table.getCellRect(data.rows - 1 - fed[1], fed[2] + 1, true));
        float dash = fedWidth;
        g.setStroke(fedLine);
        g.setColor(Color.BLACK); // [tag:fixed_color] fed cells outline over the value colours, as the live marker
        fedBox.setRect(block.x + dash / 2, block.y + dash / 2, block.width - dash, block.height - dash);
        g.draw(fedBox);
        g.setColor(Color.WHITE); // [tag:fixed_color] fed cells outline core over the value colours
        fedBox.setRect(block.x + dash * 1.5f, block.y + dash * 1.5f, block.width - 3 * dash, block.height - 3 * dash);
        g.draw(fedBox);
        double previousX = Double.NaN;
        double previousY = Double.NaN;
        for (int i = 0; i < trailSize; i++) {
            double[] point = trail[(trailStart + i) % trail.length];
            double x = centreX(point[0]);
            double y = centreY(point[1]);
            int alpha = (int) Math.round(255 * Math.max(0, 1 - (pointTime - point[2])
                / (double) TuningTableView.TRAIL_MILLIS));
            if (!Double.isNaN(previousX) && alpha > 0) {
                g.setStroke(trailEdge);
                g.setColor(shade(false, alpha)); // trail edge, as in Tuning
                g.drawLine((int) previousX, (int) previousY, (int) x, (int) y);
                g.setStroke(trailCore);
                g.setColor(shade(true, alpha)); // trail core, as in Tuning
                g.drawLine((int) previousX, (int) previousY, (int) x, (int) y);
            }
            previousX = x;
            previousY = y;
        }
        double x = centreX(pointX);
        double y = centreY(pointY);
        double radius = ringRadius();
        double half = ringHalfWidth();
        dot.setFrame(x - half, y - radius, 2 * half, 2 * radius);
        g.setStroke(dotEdge);
        g.setColor(Color.BLACK); // [tag:fixed_color] live point ring outline, as in Tuning
        g.draw(dot);
        g.setStroke(dotCore);
        g.setColor(Color.WHITE); // [tag:fixed_color] live point ring core, as in Tuning
        g.draw(dot);
        // The values and the marks ([tag:ve_fill_mark]) exactly as the cells paint them.
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, antialias);
        for (int col = fed[0]; col <= fed[2]; col++) {
            for (int row = fed[1]; row <= fed[3]; row++) {
                paintTextOnTop(g, data.rows - 1 - row, col + 1);
                paintMarkOnTop(g, data.rows - 1 - row, col + 1);
            }
        }
    }

    private static final Color[] SHADES = new Color[2 * 256];

    /** White or black with this alpha, made once. */
    private static Color shade(boolean white, int alpha) {
        int index = (white ? 256 : 0) + Math.max(0, Math.min(255, alpha));
        Color shade = SHADES[index];
        if (shade == null) {
            int v = white ? 255 : 0;
            shade = new Color(v, v, v, alpha); // [tag:fixed_color] the trail's edge and core, as in Tuning
            SHADES[index] = shade;
        }
        return shade;
    }

    /** A fed cell's mark again over the tracer, so the cell the engine runs in still shows how far it got. */
    private void paintMarkOnTop(Graphics2D g, int shownRow, int column) {
        Rectangle box = markBox(shownRow, column);
        if (box.isEmpty()) {
            return;
        }
        Component rendered = table.prepareRenderer(table.getCellRenderer(shownRow, column), shownRow, column);
        Shape clip = g.getClip();
        g.clipRect(box.x, box.y, box.width, box.height);
        ((Grid) table).paintCell(g, rendered, table.getCellRect(shownRow, column, false));
        g.setClip(clip);
    }

    /**
     * A fed cell's value again over the tracer: the cell paints itself again inside its value's box and a margin
     * around it, so there the cell looks exactly as without the tracer, and the ring, the trail and the outline stop
     * short of the digits. Outside that box and the cell's corner mark the tracer stays on top of every mark and frame.
     */
    private void paintTextOnTop(Graphics2D g, int shownRow, int column) {
        Component rendered = table.prepareRenderer(table.getCellRenderer(shownRow, column), shownRow, column);
        if (!(rendered instanceof JLabel) || ((JLabel) rendered).getText().isEmpty()) {
            return;
        }
        Rectangle cell = table.getCellRect(shownRow, column, false);
        Rectangle box = valueBox((JLabel) rendered, cell, Math.max(1, Math.round(unit * 1.5f)));
        if (box.isEmpty()) {
            return;
        }
        Shape clip = g.getClip();
        g.clipRect(box.x, box.y, box.width, box.height);
        ((Grid) table).paintCell(g, rendered, cell);
        g.setClip(clip);
    }

    /**
     * The box of a cell's value in table coordinates: from the top of its digits to the baseline, or as far
     * as they hang below it, this margin around it, within the cell's inside (the cell less its edge on every side,
     * where the fed-cell outline runs); across that whole inside, not only the text's advance, so the ring is cut
     * cleanly left of a short value and leaves no stroke there that reads as a "1".
     */
    Rectangle valueBox(JLabel label, Rectangle cell, int margin) {
        Insets insets = label.getInsets();
        FontMetrics metrics = label.getFontMetrics(label.getFont());
        int right = cell.x + cell.width - insets.right;
        int left = Math.min(right - metrics.stringWidth(label.getText()), cell.x + insets.left);
        int baseline = cell.y + baseline(insets, cell.height, metrics);
        Rectangle box = new Rectangle(left - margin, baseline - digitAscent - margin,
            right - left + 2 * margin, digitAscent + digitHanging + 2 * margin);
        return box.intersection(new Rectangle(cell.x + edge, cell.y + edge, cell.width - 2 * edge,
            cell.height - 2 * edge));
    }

    /** The box of a shown cell's value without a margin, in table coordinates, for tests. */
    /**
     * [tag:ve_fill_mark] Where a shown cell's status shape or fill mark is drawn, in the top left corner; empty for a
     * cell without one or with too little room to paint it.
     */
    private Rectangle markBox(int shownRow, int column) {
        int row = data.rows - 1 - shownRow;
        int col = column - 1;
        if (col < 0 || data.marks[row][col] == 0 && !data.builds[row][col] && !(data.fill[row][col] > 0)) {
            return new Rectangle();
        }
        Renderer renderer = (Renderer) table.prepareRenderer(table.getCellRenderer(shownRow, column), shownRow,
            column);
        Rectangle cell = table.getCellRect(shownRow, column, false);
        VeCellMarks.Ink ink = renderer.ink(renderer.getText(), cell.width, cell.height);
        int side = VeCellMarks.shape(cell.width, cell.height, ink, unit);
        if (side < VeCellMarks.px(unit, VeCellMarks.LEAST_PAINTED)) {
            return new Rectangle();
        }
        int inset = VeCellMarks.px(unit, VeCellMarks.INSET);
        return new Rectangle(cell.x + inset, cell.y + inset, side, side);
    }

    Rectangle markBoxForUnitTest(int shownRow, int column) {
        return markBox(shownRow, column);
    }

    Rectangle valueBoxForUnitTest(int shownRow, int column) {
        Component rendered = table.prepareRenderer(table.getCellRenderer(shownRow, column), shownRow, column);
        return valueBox((JLabel) rendered, table.getCellRect(shownRow, column, false), 0);
    }

    /** The baseline of a label's text centred in a cell of this height, as Swing places it. */
    static int baseline(Insets insets, int height, FontMetrics metrics) {
        return insets.top + (height - insets.top - insets.bottom) / 2 - metrics.getHeight() / 2 + metrics.getAscent();
    }

    /** Where the value of a shown cell is drawn in a cell of this size, for tests of what may cover it. */
    VeCellMarks.Ink inkForUnitTest(int shownRow, int column, int width, int height) {
        Renderer renderer = (Renderer) table.getCellRenderer(shownRow, column);
        table.prepareRenderer(renderer, shownRow, column);
        VeCellMarks.Ink ink = renderer.ink(renderer.getText(), width, height);
        return new VeCellMarks.Ink(ink.left, ink.top, ink.right);
    }

    /** The plain sentence of a shown cell, then its numbers; the axis column names its load. */
    String describe(int shownRow, int column, String separator) {
        int row = data.rows - 1 - shownRow;
        if (column == 0) {
            return "Load " + loadText[row] + (tune.loadUnit.isEmpty() ? "" : " " + tune.loadUnit);
        }
        String lead = view == VeTableCells.View.TODO ? data.need[row][column - 1].lead(tune) : null;
        if (lead != null && data.need[row][column - 1].why == VeCellNeed.Why.TABLE_NOT_CHOSEN) {
            // [tag:ve_cell_need] The cell's own sentence names an update that does not come.
            return lead + separator + cells.place(index, row, column - 1) + ".";
        }
        return (lead == null ? "" : lead + " ") + cells.sentence(index, row, column - 1) + separator
            + cells.numbers(index, row, column - 1);
    }

    private final class Grid extends JTable {
        /** Paints the load axis again at the left edge while the table is scrolled sideways. */
        private final CellRendererPane axisPainter = new CellRendererPane();

        Grid() {
            add(axisPainter);
        }

        @Override
        public void updateUI() {
            super.updateUI();
            // A new theme or scale: the readable sizes are taken again at the next layout.
            measured = false;
        }

        /** Paints a prepared cell again at its place, as the table does. */
        void paintCell(Graphics g, Component cell, Rectangle at) {
            axisPainter.paintComponent(g, cell, this, at.x, at.y, at.width, at.height, true);
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }

        @Override
        protected JTableHeader createDefaultTableHeader() {
            return new JTableHeader(columnModel) {
                private final CellRendererPane unitPainter = new CellRendererPane();

                {
                    add(unitPainter);
                }

                @Override
                public void updateUI() {
                    super.updateUI();
                    measured = false;
                }

                @Override
                protected void paintComponent(Graphics g) {
                    super.paintComponent(g);
                    // The load unit stays above the load axis while the table is scrolled sideways.
                    int x = getVisibleRect().x;
                    if (x <= 0 || getColumnModel().getColumnCount() == 0) {
                        return;
                    }
                    Rectangle cell = getHeaderRect(0);
                    Component rendered = getDefaultRenderer().getTableCellRendererComponent(getTable(),
                        getColumnModel().getColumn(0).getHeaderValue(), false, false, -1, 0);
                    // Opaque, so the header scrolled under it does not show through.
                    g.setColor(getBackground());
                    g.fillRect(x, cell.y, cell.width, cell.height);
                    unitPainter.paintComponent(g, rendered, this, x, cell.y, cell.width, cell.height, true);
                }
            };
        }

        /** Narrower than every value needs, the table scrolls sideways instead of cutting off its last columns. */
        @Override
        public boolean getScrollableTracksViewportWidth() {
            Container parent = getParent();
            return !(parent instanceof JViewport) || parent.getWidth() >= readable().width;
        }

        @Override
        public void changeSelection(int row, int column, boolean toggle, boolean extend) {
            // The load column only names the rows.
            super.changeSelection(row, Math.max(1, column), toggle, extend);
        }

        @Override
        public String getToolTipText(MouseEvent event) {
            int row = rowAtPoint(event.getPoint());
            int column = columnAtPoint(event.getPoint());
            if (row < 0 || column < 0) {
                return null;
            }
            return "<html>" + describe(row, column, "<br>") + "</html>";
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                paintOutlines(g2);
                paintPoint(g2);
            } finally {
                g2.dispose();
            }
            paintFixedAxis(g);
        }

        /** The load axis at the left edge of what shows, over the cells, while the table is scrolled sideways. */
        private void paintFixedAxis(Graphics g) {
            Rectangle visible = getVisibleRect();
            if (visible.x <= 0 || getRowCount() == 0) {
                return;
            }
            int width = getColumnModel().getColumn(0).getWidth();
            int first = Math.max(0, rowAtPoint(new Point(visible.x, visible.y)));
            int last = rowAtPoint(new Point(visible.x, visible.y + visible.height - 1));
            last = last < 0 ? getRowCount() - 1 : last;
            for (int row = first; row <= last; row++) {
                Rectangle cell = getCellRect(row, 0, true);
                Component rendered = prepareRenderer(getCellRenderer(row, 0), row, 0);
                g.setColor(rendered.isOpaque() ? rendered.getBackground() : getBackground());
                g.fillRect(visible.x, cell.y, width, cell.height);
                axisPainter.paintComponent(g, rendered, this, visible.x, cell.y, width, cell.height, true);
            }
        }

        @Override
        protected void configureEnclosingScrollPane() {
            super.configureEnclosingScrollPane();
            JScrollPane pane = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, this);
            if (pane != null && pane.getColumnHeader() != null) {
                // The axis painted at the left edge moves with every scroll, so nothing is copied while scrolling.
                pane.getViewport().setScrollMode(JViewport.SIMPLE_SCROLL_MODE);
                pane.getColumnHeader().setScrollMode(JViewport.SIMPLE_SCROLL_MODE);
            }
        }
    }

    private final class Model extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return data.rows;
        }

        @Override
        public int getColumnCount() {
            return data.cols + 1;
        }

        @Override
        public String getColumnName(int column) {
            return column == 0 ? corner() : String.format(Locale.ROOT, "%.0f", tune.ve.x[column - 1]);
        }

        @Override
        public Object getValueAt(int row, int column) {
            int stored = data.rows - 1 - row;
            return column == 0 ? loadText[stored] : data.text(view, stored, column - 1);
        }
    }

    private final class Renderer extends DefaultTableCellRenderer {
        private final VeCellMarks.Ink ink = new VeCellMarks.Ink();
        private int row = -1;
        private int col = -1;
        private double written;
        private boolean changed;

        Renderer() {
            setHorizontalAlignment(SwingConstants.RIGHT);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus,
                                                       int shownRow, int column) {
            super.getTableCellRendererComponent(table, column == 0 || shownWhole(column) ? value : "", selected,
                focus, shownRow, column);
            row = data.rows - 1 - shownRow;
            col = column - 1;
            written = 0;
            changed = false;
            if (column == 0) {
                if (axisFont != null) {
                    setFont(axisFont);
                }
                setBackground(CalibrationColorPalette.axisBackground());
                setForeground(CalibrationColorPalette.axisForeground());
                setBorder(axisPadding);
                return this;
            }
            // A cell without a value in this view (no data yet) shows no empty frame either.
            // [tag:ve_cell_need] The To do view leaves numbers out: a cell keeps its frames where the AFR error view
            // has a value.
            boolean shown = !data.text(view == VeTableCells.View.TODO ? VeTableCells.View.ERROR : view, row, col)
                .isEmpty();
            written = shown ? cells.written(index, row, col) : 0;
            // In the Change % view the colour already says it: no dotted frame on every coloured cell.
            changed = shown && data.sinceStart && view != VeTableCells.View.CHANGE
                && Math.abs(data.change[row][col]) >= 0.05;
            if (cellFont != null) {
                setFont(cellFont);
            }
            Color background = colours[row][col];
            if (selected) {
                background = CalibrationColorPalette.selected(background);
            }
            setBackground(background);
            setForeground(CalibrationColorPalette.foreground(background));
            if (focus) {
                setBorder(focusBorder);
            } else if (selected) {
                setBorder(new Inside(CalibrationColorPalette.selectionEdges(table, shownRow, column, 1), padding));
            } else {
                setBorder(padding);
            }
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (col >= 0) {
                if (view == VeTableCells.View.TODO && data.need[row][col].look == VeCellNeed.Look.CANNOT) {
                    VeCellMarks.hatch((Graphics2D) g, getWidth(), getHeight(), getForeground(), unit);
                }
                VeCellMarks.paint((Graphics2D) g, data, row, col, changed, written, getWidth(), getHeight(),
                    ink(getText(), getWidth(), getHeight()), getForeground(), getBackground(), unit);
            }
        }

        /** Where this value's text is in a cell of this size, as the label draws it. */
        VeCellMarks.Ink ink(String text, int width, int height) {
            if (text.isEmpty()) {
                return ink.set(width, height, width);
            }
            Insets insets = getInsets();
            FontMetrics metrics = getFontMetrics(getFont());
            int right = width - insets.right;
            return ink.set(right - metrics.stringWidth(text), baseline(insets, height, metrics) - digitAscent, right);
        }

        @Override
        public AccessibleContext getAccessibleContext() {
            if (accessibleContext == null) {
                accessibleContext = new AccessibleJLabel() {
                    @Override
                    public String getAccessibleName() {
                        if (col < 0) {
                            return row < 0 ? null : "Load " + loadText[row];
                        }
                        boolean toDo = view == VeTableCells.View.TODO;
                        StringBuilder text = new StringBuilder(data.text(view, row, col));
                        if (toDo) {
                            // [tag:ve_cell_need] The look first; it says "Done" for the mark too.
                            text.insert(0, data.need[row][col].look.label + (text.length() == 0 ? "" : ", "));
                        }
                        for (VeTableCells.Mark mark : VeTableCells.Mark.values()) {
                            if (mark != VeTableCells.Mark.WRITTEN && !(toDo && mark == VeTableCells.Mark.DONE)
                                && data.has(row, col, mark)) {
                                text.append(", ").append(mark.label);
                            }
                        }
                        return text.toString();
                    }

                    @Override
                    public String getAccessibleDescription() {
                        return row < 0 ? null : describe(data.rows - 1 - row, col + 1, " ");
                    }
                };
            }
            return accessibleContext;
        }
    }
}
