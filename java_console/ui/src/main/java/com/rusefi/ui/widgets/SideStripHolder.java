package com.rusefi.ui.widgets;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/**
 * Holds the strips docked at the left or right window edge in one column: each strip scrolls up and down,
 * and a handle on the edge facing the work area sets the width. Several strips are stacked one above the
 * other with a divider between them; the divider keeps its share of the height as the window resizes, and
 * a hidden strip gives its room to the others. While every strip is hidden the holder takes no room.
 */
public class SideStripHolder extends JPanel {
    static final int HANDLE_WIDTH = 5;
    /** The smallest share of a stack's height the divider leaves either strip. */
    public static final double MIN_SPLIT = 0.1;

    private final List<JComponent> strips;
    private final Supplier<Color> background;
    private final int minWidth;
    private final int maxWidth;
    private final JComponent handle;
    /** The divider between stacked strips; null for one strip. */
    private final JSplitPane split;
    private int width;
    /** The first strip's share of the stack's height. */
    private double splitShare;
    private boolean applyingSplit;

    /**
     * @param handleOnRight true for a strip at the left edge, whose work-area side is its right
     * @param onWidthChosen gets the width when the user lets go of the handle
     */
    public SideStripHolder(JComponent strip, boolean handleOnRight, int width, int minWidth, int maxWidth,
                           Supplier<Color> background, IntConsumer onWidthChosen) {
        this(Collections.singletonList(strip), 0.5, share -> { }, handleOnRight, width, minWidth, maxWidth,
            background, onWidthChosen);
    }

    /**
     * @param strips        top to bottom
     * @param splitShare    the first strip's share of the height while stacked, {@link #MIN_SPLIT} to
     *                      {@code 1 - MIN_SPLIT}
     * @param onSplitChosen gets the first strip's share whenever the user moves the divider
     */
    public SideStripHolder(List<JComponent> strips, double splitShare, DoubleConsumer onSplitChosen,
                           boolean handleOnRight, int width, int minWidth, int maxWidth,
                           Supplier<Color> background, IntConsumer onWidthChosen) {
        super(new BorderLayout());
        if (strips.isEmpty() || strips.size() > 2) {
            throw new IllegalArgumentException("a side column holds one or two strips, not " + strips.size());
        }
        this.strips = new ArrayList<>(strips);
        this.background = background;
        this.minWidth = minWidth;
        this.maxWidth = maxWidth;
        this.width = width;
        this.splitShare = clampShare(splitShare);
        setOpaque(false);

        if (strips.size() == 1) {
            split = null;
            add(scrollFor(strips.get(0)), BorderLayout.CENTER);
        } else {
            split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, scrollFor(strips.get(0)), scrollFor(strips.get(1))) {
                @Override
                public void doLayout() {
                    // keep the chosen share as the column grows or shrinks
                    applySplit();
                    super.doLayout();
                }

                @Override
                public boolean isValidateRoot() {
                    return false;
                }
            };
            split.setBorder(BorderFactory.createEmptyBorder());
            split.setOpaque(false);
            split.setContinuousLayout(true);
            split.setResizeWeight(this.splitShare);
            // as thin as the Log Viewer's dividers
            split.setDividerSize(HANDLE_WIDTH);
            split.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY, e -> {
                int room = split.getHeight() - split.getDividerSize();
                if (applyingSplit || room <= 0 || !bothShown()) {
                    return;
                }
                this.splitShare = clampShare((double) split.getDividerLocation() / room);
                split.setResizeWeight(this.splitShare);
                onSplitChosen.accept(this.splitShare);
            });
            add(split, BorderLayout.CENTER);
        }

        handle = new Handle(handleOnRight, onWidthChosen);
        add(handle, handleOnRight ? BorderLayout.EAST : BorderLayout.WEST);
    }

    private JScrollPane scrollFor(JComponent strip) {
        JPanel view = new ScrollableView(strip);
        view.setBorder(BorderFactory.createEmptyBorder(6, 4, 6, 4));
        JScrollPane scroll = new JScrollPane(view) {
            // the strip hiding itself must resize this holder, so do not stop the revalidation here
            @Override
            public boolean isValidateRoot() {
                return false;
            }
        };
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        // a hidden strip gives its part of a stack to the other one
        scroll.setVisible(strip.isVisible());
        strip.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentShown(ComponentEvent e) {
                scroll.setVisible(true);
                revalidate();
            }

            @Override
            public void componentHidden(ComponentEvent e) {
                scroll.setVisible(false);
                revalidate();
            }
        });
        return scroll;
    }

    private void applySplit() {
        int room = split.getHeight() - split.getDividerSize();
        if (room <= 0 || !bothShown()) {
            return;
        }
        int location = (int) Math.round(splitShare * room);
        if (location != split.getDividerLocation()) {
            applyingSplit = true;
            try {
                split.setDividerLocation(location);
            } finally {
                applyingSplit = false;
            }
        }
    }

    private boolean bothShown() {
        return strips.get(0).isVisible() && strips.get(1).isVisible();
    }

    private static double clampShare(double share) {
        return Double.isFinite(share) ? Math.max(MIN_SPLIT, Math.min(1 - MIN_SPLIT, share)) : 0.5;
    }

    /** True while the column holds more than one strip, each in its own scrolling section. */
    public boolean isStacked() {
        return split != null;
    }

    public List<JComponent> getStrips() {
        return Collections.unmodifiableList(strips);
    }

    /** The first strip's share of a stack's height. */
    public double getSplitShare() {
        return splitShare;
    }

    JSplitPane getSplitForTests() {
        return split;
    }

    /** The first (top) strip. */
    public JComponent getStrip() {
        return strips.get(0);
    }

    /** True while any of its strips is shown. */
    public boolean isStripShown() {
        for (JComponent strip : strips) {
            if (strip.isVisible()) {
                return true;
            }
        }
        return false;
    }

    public int getStripWidth() {
        return width;
    }

    void setStripWidth(int width) {
        int clamped = Math.max(minWidth, Math.min(maxWidth, width));
        if (clamped != this.width) {
            this.width = clamped;
            revalidate();
            repaint();
        }
    }

    JComponent getHandleForTests() {
        return handle;
    }

    @Override
    public Dimension getPreferredSize() {
        return isStripShown() ? new Dimension(width, super.getPreferredSize().height) : new Dimension(0, 0);
    }

    @Override
    public Dimension getMinimumSize() {
        return isStripShown() ? new Dimension(width, 0) : new Dimension(0, 0);
    }

    @Override
    public Dimension getMaximumSize() {
        return isStripShown() ? new Dimension(width, Integer.MAX_VALUE) : new Dimension(0, 0);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Color color = background.get();
        if (color != null && isStripShown()) {
            g.setColor(color);
            g.fillRect(0, 0, getWidth(), getHeight());
        }
    }

    /** The strip, as wide as the viewport, so wrapping strips wrap to the holder's width. */
    private static final class ScrollableView extends JPanel implements Scrollable {
        ScrollableView(JComponent strip) {
            super(new BorderLayout());
            setOpaque(false);
            add(strip, BorderLayout.NORTH);
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return Math.max(16, visibleRect.height - 16);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }

    /** The divider between the strip and the work area: a line, and a resize cursor over it. */
    private final class Handle extends JComponent {
        private final boolean onRight;
        private int pressedX;
        private int widthAtPress;

        Handle(boolean onRight, IntConsumer onWidthChosen) {
            this.onRight = onRight;
            setCursor(Cursor.getPredefinedCursor(onRight ? Cursor.E_RESIZE_CURSOR : Cursor.W_RESIZE_CURSOR));
            setToolTipText("Drag to change the width");
            MouseAdapter drag = new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    pressedX = e.getXOnScreen();
                    widthAtPress = width;
                }

                @Override
                public void mouseDragged(MouseEvent e) {
                    int dx = e.getXOnScreen() - pressedX;
                    setStripWidth(widthAtPress + (Handle.this.onRight ? dx : -dx));
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    onWidthChosen.accept(width);
                }
            };
            addMouseListener(drag);
            addMouseMotionListener(drag);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(HANDLE_WIDTH, 0);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Color line = UIManager.getColor("Separator.foreground");
            g.setColor(line != null ? line : Color.LIGHT_GRAY);
            int x = onRight ? getWidth() - 1 : 0;
            g.drawLine(x, 0, x, getHeight());
        }
    }
}
