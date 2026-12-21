package com.rusefi.ui.widgets.tune;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;

/** "Open in new window": a rounded window open at its top-right corner, an arrow leaving through it. */
final class DetachIcon implements Icon {
    @Override
    public int getIconWidth() {
        return 16;
    }

    @Override
    public int getIconHeight() {
        return 16;
    }

    @Override
    public void paintIcon(Component component, Graphics graphics, int x, int y) {
        Graphics2D g2 = (Graphics2D) graphics.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g2.setColor(component.getForeground());
            g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.translate(x, y);
            // window: left and bottom sides plus the start of the top and right ones, rounded corners
            Path2D window = new Path2D.Float();
            window.moveTo(7, 2.75);
            window.lineTo(4.5, 2.75);
            window.quadTo(2.75, 2.75, 2.75, 4.5);
            window.lineTo(2.75, 11.5);
            window.quadTo(2.75, 13.25, 4.5, 13.25);
            window.lineTo(11.5, 13.25);
            window.quadTo(13.25, 13.25, 13.25, 11.5);
            window.lineTo(13.25, 9);
            g2.draw(window);
            // arrow out of the open corner
            g2.draw(new Line2D.Float(7.5f, 8.5f, 13.25f, 2.75f));
            Path2D head = new Path2D.Float();
            head.moveTo(9.5, 2.75);
            head.lineTo(13.25, 2.75);
            head.lineTo(13.25, 6.5);
            g2.draw(head);
        } finally {
            g2.dispose();
        }
    }
}
