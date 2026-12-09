package com.rusefi.ui.widgets;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/**
 * Holds one strip docked at the left or right window edge: the strip scrolls up and down, and a handle on
 * the edge facing the work area sets the width. While the strip is hidden the holder takes no room.
 */
public class SideStripHolder extends JPanel {
    static final int HANDLE_WIDTH = 5;

    private final JComponent strip;
    private final Supplier<Color> background;
    private final int minWidth;
    private final int maxWidth;
    private final JComponent handle;
    private int width;

    /**
     * @param handleOnRight true for a strip at the left edge, whose work-area side is its right
     * @param onWidthChosen gets the width when the user lets go of the handle
     */
    public SideStripHolder(JComponent strip, boolean handleOnRight, int width, int minWidth, int maxWidth,
                           Supplier<Color> background, IntConsumer onWidthChosen) {
        super(new BorderLayout());
        this.strip = strip;
        this.background = background;
        this.minWidth = minWidth;
        this.maxWidth = maxWidth;
        this.width = width;
        setOpaque(false);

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
        add(scroll, BorderLayout.CENTER);

        handle = new Handle(handleOnRight, onWidthChosen);
        add(handle, handleOnRight ? BorderLayout.EAST : BorderLayout.WEST);
    }

    public JComponent getStrip() {
        return strip;
    }

    public boolean isStripShown() {
        return strip.isVisible();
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
