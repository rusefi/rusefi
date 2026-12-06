package com.rusefi.ui.widgets;

import javax.swing.*;
import javax.swing.plaf.LayerUI;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseEvent;

/**
 * Wraps a part of the window that the user may hide: while the mouse is over it, a small red close
 * button shows in its top-right corner. The wrapper follows the part's own visibility, so a part that
 * hides itself takes no room.
 */
public final class HoverCloseLayer {
    static final int SIZE = 14;
    private static final int MARGIN = 2;

    private HoverCloseLayer() {
    }

    /**
     * @param tooltip says what the button hides and how to bring it back
     * @param onClose hides the part, normally by changing the setting the View menu also changes
     */
    public static JLayer<JComponent> wrap(JComponent view, String tooltip, Runnable onClose) {
        JButton close = new JButton(new CloseIcon());
        close.setBorder(BorderFactory.createEmptyBorder());
        close.setContentAreaFilled(false);
        close.setFocusable(false);
        close.setRolloverEnabled(true);
        close.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        close.setToolTipText(tooltip);
        close.getAccessibleContext().setAccessibleName(tooltip);
        close.setVisible(false);
        close.addActionListener(e -> {
            close.setVisible(false);
            onClose.run();
        });

        JLayer<JComponent> layer = new JLayer<>(view, new Ui(close));
        JPanel glass = layer.getGlassPane();
        // a JLayer glass pane starts hidden; empty, it still lets every click through to the part
        glass.setVisible(true);
        glass.setLayout(null);
        glass.add(close);
        layer.setVisible(view.isVisible());
        view.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentShown(ComponentEvent e) {
                layer.setVisible(true);
            }

            @Override
            public void componentHidden(ComponentEvent e) {
                close.setVisible(false);
                layer.setVisible(false);
            }
        });
        return layer;
    }

    /** The close button of a layer made by {@link #wrap}. */
    static JButton getCloseButtonForTests(JLayer<?> layer) {
        return (JButton) layer.getGlassPane().getComponent(0);
    }

    private static final class Ui extends LayerUI<JComponent> {
        private final JButton close;

        Ui(JButton close) {
            this.close = close;
        }

        @Override
        public void installUI(JComponent c) {
            super.installUI(c);
            ((JLayer<?>) c).setLayerEventMask(AWTEvent.MOUSE_EVENT_MASK | AWTEvent.MOUSE_MOTION_EVENT_MASK);
        }

        @Override
        public void uninstallUI(JComponent c) {
            ((JLayer<?>) c).setLayerEventMask(0);
            super.uninstallUI(c);
        }

        @Override
        public void doLayout(JLayer<? extends JComponent> layer) {
            super.doLayout(layer);
            close.setBounds(layer.getWidth() - SIZE - MARGIN, MARGIN, SIZE, SIZE);
        }

        @Override
        protected void processMouseEvent(MouseEvent e, JLayer<? extends JComponent> layer) {
            track(e, layer);
        }

        @Override
        protected void processMouseMotionEvent(MouseEvent e, JLayer<? extends JComponent> layer) {
            track(e, layer);
        }

        /** Entering or leaving a chip inside the part fires too, so ask where the mouse is now. */
        private void track(MouseEvent e, JLayer<? extends JComponent> layer) {
            Point point = SwingUtilities.convertPoint(e.getComponent(), e.getPoint(), layer);
            setShown(layer.contains(point));
        }

        void setShown(boolean shown) {
            if (close.isVisible() != shown) {
                close.setVisible(shown);
                close.repaint();
            }
        }
    }

    /** A red round button with a white cross; darker under the mouse. */
    private static final class CloseIcon implements Icon {
        @Override
        public int getIconWidth() {
            return SIZE;
        }

        @Override
        public int getIconHeight() {
            return SIZE;
        }

        @Override
        public void paintIcon(Component component, Graphics graphics, int x, int y) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.translate(x, y);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color red = GaugeStyle.detachedClose();
                boolean rollover = component instanceof AbstractButton
                    && ((AbstractButton) component).getModel().isRollover();
                g.setColor(rollover ? red.darker() : red);
                g.fillOval(0, 0, SIZE, SIZE);
                // [tag:fixed_color] white on the red button in both themes
                g.setColor(Color.WHITE);
                g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                int a = 4;
                int b = SIZE - 4;
                g.drawLine(a, a, b, b);
                g.drawLine(b, a, a, b);
            } finally {
                g.dispose();
            }
        }
    }
}
