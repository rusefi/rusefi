package com.rusefi.ui.widgets.tune;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Arc2D;
import java.awt.geom.Path2D;

/**
 * Line icons of the tune controls: a flame for Burn, a circular arrow for Discard (the same picture as
 * each edited setting's revert icon, since Discard sets every setting back at once) and hooked arrows for
 * Undo and Redo (also the Gauges layout Undo / Redo and the Lua tab's Burn), and a pen for the Lua tab's Write. Each is drawn in its button's text colour, or the disabled text colour while it is off.
 */
public final class TuneControlIcons {
    /** Icon size on the toolbar buttons. */
    public static final int TOOLBAR_SIZE = 18;
    /** Style class of Burn on the Tuning toolbar and the Lua page: filled orange. */
    public static final String BURN_STYLE = "tuneBurn";
    /** Style class of Write on the Tuning toolbar and the Lua page: filled with the text colour while on. */
    public static final String WRITE_STYLE = "tuneWrite";

    private TuneControlIcons() {
    }

    public static Icon flame(int size) {
        return new LineIcon(size, 24, g2 -> {
            Path2D flame = new Path2D.Float();
            flame.moveTo(8.5, 14.5);
            flame.curveTo(9.88, 14.5, 11, 13.38, 11, 12);
            flame.curveTo(11, 10.62, 10.5, 10, 10, 9);
            flame.curveTo(8.93, 6.86, 9.78, 4.95, 12, 3);
            flame.curveTo(12.5, 5.5, 14, 7.9, 16, 9.5);
            flame.curveTo(18, 11.1, 19, 13, 19, 15);
            flame.curveTo(19, 18.87, 15.87, 22, 12, 22);
            flame.curveTo(8.13, 22, 5, 18.87, 5, 15);
            flame.curveTo(5, 13.85, 5.43, 12.71, 6, 12);
            flame.curveTo(6, 13.38, 7.12, 14.5, 8.5, 14.5);
            flame.closePath();
            g2.draw(flame);
        });
    }

    /** A pen slanting down to its tip at the bottom left: write. */
    public static Icon pen(int size) {
        return new LineIcon(size, 24, g2 -> {
            Path2D pen = new Path2D.Float();
            pen.moveTo(3.5, 20.5);
            pen.lineTo(4.3, 16.3);
            pen.lineTo(16.3, 4.3);
            pen.quadTo(21.4, 2.6, 19.7, 7.7);
            pen.lineTo(7.7, 19.7);
            pen.closePath();
            g2.draw(pen);
            Path2D ferrule = new Path2D.Float();
            ferrule.moveTo(14.2, 6.4);
            ferrule.lineTo(17.6, 9.8);
            g2.draw(ferrule);
        });
    }

    /** An arrow turning back anticlockwise: put the earlier value back. */
    static Icon revert(int size) {
        return new LineIcon(size, 16, g2 -> {
            // most of a circle, open at the top left, where the arrow head points back
            g2.draw(new Arc2D.Float(3f, 3f, 10f, 10f, 135, -300, Arc2D.OPEN));
            Path2D head = new Path2D.Float();
            head.moveTo(2.5, 3.0);
            head.lineTo(4.5, 5.0);
            head.lineTo(7.2, 3.6);
            g2.draw(head);
        });
    }

    public static Icon undo(int size) {
        return new LineIcon(size, 24, TuneControlIcons::drawUndo);
    }

    /** A window with an arrow leaving its top-right corner: open in a window of its own. */
    public static Icon popOut(int size) {
        return new LineIcon(size, 24, g2 -> {
            Path2D box = new Path2D.Float();
            box.moveTo(11, 5);
            box.lineTo(4, 5);
            box.lineTo(4, 20);
            box.lineTo(19, 20);
            box.lineTo(19, 13);
            g2.draw(box);
            Path2D arrow = new Path2D.Float();
            arrow.moveTo(11, 13);
            arrow.lineTo(20, 4);
            arrow.moveTo(14, 4);
            arrow.lineTo(20, 4);
            arrow.lineTo(20, 10);
            g2.draw(arrow);
        });
    }

    /** Four corners pointing out: fill the screen. */
    public static Icon fullScreen(int size) {
        return new LineIcon(size, 24, g2 -> {
            Path2D corners = new Path2D.Float();
            corners.moveTo(4, 9);
            corners.lineTo(4, 4);
            corners.lineTo(9, 4);
            corners.moveTo(15, 4);
            corners.lineTo(20, 4);
            corners.lineTo(20, 9);
            corners.moveTo(20, 15);
            corners.lineTo(20, 20);
            corners.lineTo(15, 20);
            corners.moveTo(9, 20);
            corners.lineTo(4, 20);
            corners.lineTo(4, 15);
            g2.draw(corners);
        });
    }

    /** Four corners pointing in: leave full screen. */
    public static Icon exitFullScreen(int size) {
        return new LineIcon(size, 24, g2 -> {
            Path2D corners = new Path2D.Float();
            corners.moveTo(4, 9);
            corners.lineTo(9, 9);
            corners.lineTo(9, 4);
            corners.moveTo(15, 4);
            corners.lineTo(15, 9);
            corners.lineTo(20, 9);
            corners.moveTo(20, 15);
            corners.lineTo(15, 15);
            corners.lineTo(15, 20);
            corners.moveTo(9, 20);
            corners.lineTo(9, 15);
            corners.lineTo(4, 15);
            g2.draw(corners);
        });
    }

    /** Undo's arrow, mirrored. */
    public static Icon redo(int size) {
        return new LineIcon(size, 24, g2 -> {
            g2.translate(24, 0);
            g2.scale(-1, 1);
            drawUndo(g2);
        });
    }

    private static void drawUndo(Graphics2D g2) {
        Path2D head = new Path2D.Float();
        head.moveTo(9, 14);
        head.lineTo(4, 9);
        head.lineTo(9, 4);
        g2.draw(head);
        Path2D hook = new Path2D.Float();
        hook.moveTo(4, 9);
        hook.lineTo(14.5, 9);
        hook.append(new Arc2D.Float(9f, 9f, 11f, 11f, 90, -180, Arc2D.OPEN), true);
        hook.lineTo(11, 20);
        g2.draw(hook);
    }

    /**
     * A button showing only {@code icon}; {@code name} is its accessible name and leads the tooltip, in
     * bold, followed by {@code what}.
     */
    public static JButton iconButton(String name, Icon icon, String what) {
        JButton button = new JButton(icon);
        button.getAccessibleContext().setAccessibleName(name);
        button.setToolTipText(tooltip(name, what));
        return button;
    }

    static String tooltip(String name, String what) {
        return "<html><b>" + name + "</b><br>" + what + "</html>";
    }

    private interface Drawing {
        void draw(Graphics2D g2);
    }

    /** Strokes {@link Drawing} on a {@code grid}-unit square scaled to {@code size} px. */
    private static final class LineIcon implements Icon {
        private final int size;
        private final float grid;
        private final Drawing drawing;

        LineIcon(int size, float grid, Drawing drawing) {
            this.size = size;
            this.grid = grid;
            this.drawing = drawing;
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }

        @Override
        public void paintIcon(Component component, Graphics graphics, int x, int y) {
            Graphics2D g2 = (Graphics2D) graphics.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                g2.setColor(color(component));
                g2.translate(x, y);
                float scale = size / grid;
                g2.scale(scale, scale);
                // 1.5 px on screen, whatever the grid
                g2.setStroke(new BasicStroke(1.5f / scale, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                drawing.draw(g2);
            } finally {
                g2.dispose();
            }
        }

        private static Color color(Component component) {
            if (component == null) {
                return UIManager.getColor("Button.foreground");
            }
            if (!component.isEnabled()) {
                Color disabled = UIManager.getColor("Button.disabledText");
                if (disabled != null) {
                    return disabled;
                }
            }
            return component.getForeground();
        }
    }
}
