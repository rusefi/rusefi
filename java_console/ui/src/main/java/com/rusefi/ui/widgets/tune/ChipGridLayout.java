package com.rusefi.ui.widgets.tune;

import javax.swing.*;
import java.awt.*;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Lays chips out on a grid of equal cells, left to right, wrapping into rows. As many cells as fit
 * side by side make a row, and they stretch so the row fills the width: on a top strip the columns
 * line up from row to row, and on a narrow side strip each chip becomes one full-width row.
 * <p>
 * A chip whose preferred width is more than one cell takes as many whole cells as it needs (at most
 * a full row), so the grid stays aligned; one longer than a whole row wraps its text onto more lines.
 * Hidden chips take no cell.
 * <p>
 * A chip grows at once but gives cells back only after it has not needed them for {@link #HOLD_NANOS}:
 * the firmware blinks cut and ETB reasons ({@code *Blinker} channels, 0.3 s on, 0.3 s off), and the
 * chips after a blinking one must not jump to and fro with it. The text still blinks as before.
 */
final class ChipGridLayout implements LayoutManager {
    private final int hgap;
    private final int vgap;
    private int cellWidth;
    /** The height last reported to each container's parent, which sized the container from it. */
    private final Map<Container, Integer> reportedHeights = new WeakHashMap<>();

    static final long HOLD_NANOS = TimeUnit.SECONDS.toNanos(2);
    /** The widest each chip has been lately, and until when the layout keeps room for it. */
    private final Map<Component, Hold> holds = new WeakHashMap<>();
    private LongSupplier clock = System::nanoTime;
    /** Lays the strip out again when the oldest hold runs out, as nothing else might. */
    private Timer shrinkTimer;

    private static final class Hold {
        int width;
        long until;
    }

    ChipGridLayout(int cellWidth, int hgap, int vgap) {
        this.cellWidth = Math.max(1, cellWidth);
        this.hgap = hgap;
        this.vgap = vgap;
    }

    void setClockForTests(LongSupplier clock) {
        this.clock = clock;
    }

    int getCellWidth() {
        return cellWidth;
    }

    void setCellWidth(int cellWidth) {
        this.cellWidth = Math.max(1, cellWidth);
    }

    /** How many cells fit side by side in {@code width}; at least one. */
    int columns(int width) {
        return Math.max(1, (width + hgap) / (cellWidth + hgap));
    }

    /** How many cells a chip {@code chipWidth} wide takes when a row holds {@code columns} cells. */
    int span(int chipWidth, int columns) {
        int span = (chipWidth + hgap + cellWidth + hgap - 1) / (cellWidth + hgap);
        return Math.max(1, Math.min(columns, span));
    }

    @Override
    public void addLayoutComponent(String name, Component comp) {
    }

    @Override
    public void removeLayoutComponent(Component comp) {
    }

    @Override
    public Dimension preferredLayoutSize(Container target) {
        Dimension size = place(target, false);
        reportedHeights.put(target, size.height);
        return size;
    }

    @Override
    public Dimension minimumLayoutSize(Container target) {
        Insets insets = target.getInsets();
        return new Dimension(cellWidth + insets.left + insets.right, place(target, false).height);
    }

    @Override
    public void layoutContainer(Container target) {
        place(target, true);
        // The parent asks for the preferred size before it gives the container a new width, so
        // a change in the number of rows is only seen here; the parent must ask again.
        Integer reported = reportedHeights.get(target);
        int height = place(target, false).height;
        if (reported != null && reported != height) {
            reportedHeights.put(target, height);
            SwingUtilities.invokeLater(target::revalidate);
        }
    }

    /**
     * Walks the chips row by row; with {@code apply} it also gives them their bounds.
     * Before the container has a width it is measured as one long row.
     */
    private Dimension place(Container target, boolean apply) {
        synchronized (target.getTreeLock()) {
            Insets insets = target.getInsets();
            int visible = 0;
            for (Component c : target.getComponents()) {
                if (c.isVisible()) {
                    visible++;
                }
            }
            int available = target.getWidth() - insets.left - insets.right;
            boolean unsized = target.getWidth() == 0;
            int columns = unsized ? Integer.MAX_VALUE / 2 : columns(available);
            // the cells grow to fill the row; before there is a width they keep their own size
            double cell = unsized ? cellWidth : (available - hgap * (columns - 1)) / (double) columns;

            int column = 0;
            int y = insets.top;
            int rowHeight = 0;
            int widestRow = 0;
            for (Component c : target.getComponents()) {
                if (!c.isVisible()) {
                    continue;
                }
                Dimension d = c.getPreferredSize();
                int span = span(heldWidth(target, c, d.width), columns);
                if (column > 0 && column + span > columns) {
                    y += rowHeight + vgap;
                    column = 0;
                    rowHeight = 0;
                }
                int x = insets.left + edge(column, cell);
                int width = edge(column + span, cell) - hgap - edge(column, cell);
                // a chip wider than the whole row wraps its text instead of being cut short
                int height = c instanceof TuningStyle.Chip && !unsized
                    ? ((TuningStyle.Chip) c).heightForWidth(width) : d.height;
                if (apply) {
                    c.setBounds(x, y, width, height);
                }
                column += span;
                rowHeight = Math.max(rowHeight, height);
                widestRow = Math.max(widestRow, edge(column, cell) - hgap);
            }
            int height = visible == 0 ? 0 : y + rowHeight - insets.top;
            return new Dimension(widestRow + insets.left + insets.right, height + insets.top + insets.bottom);
        }
    }

    /**
     * The width the layout keeps for chip {@code c}, which wants {@code width} now: more at once,
     * less only once it has wanted no more than that for {@link #HOLD_NANOS}.
     */
    private int heldWidth(Container target, Component c, int width) {
        long now = clock.getAsLong();
        Hold hold = holds.get(c);
        if (hold == null) {
            hold = new Hold();
            holds.put(c, hold);
        }
        if (width >= hold.width || now - hold.until >= 0) {
            hold.width = width;
            hold.until = now + HOLD_NANOS;
            return width;
        }
        scheduleShrink(target, hold.until - now);
        return hold.width;
    }

    private void scheduleShrink(Container target, long nanos) {
        int delay = (int) TimeUnit.NANOSECONDS.toMillis(nanos) + 20;
        if (shrinkTimer != null && shrinkTimer.isRunning()) {
            return;
        }
        shrinkTimer = new Timer(delay, e -> {
            target.revalidate();
            target.repaint();
        });
        shrinkTimer.setRepeats(false);
        shrinkTimer.start();
    }

    /** Where cell {@code column} starts, counted from the first cell. */
    private int edge(int column, double cell) {
        return (int) Math.round(column * (cell + hgap));
    }
}
