package com.rusefi.ui.laf;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The Tuning section outline lights under the mouse. A quick mouse move skips the group's thin
 * margin and lands straight on one of its fields, so the group itself never sees mouseEntered.
 */
class GradientTitleBorderHoverTest {
    @Test
    void quickMoveOntoAFieldLeavesItsGroupDark() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel group = group("fuelClosedLoopConfig");
            JTextField field = new JTextField("60");
            group.add(field);
            layOut(group);

            moveOnto(field);

            // current behaviour: the group the pointer is over stays dark
            assertFalse(border(group).isHighlightedForTests());
        });
    }

    @Test
    void quickMoveFromOneGroupsFieldToAnothersLightsNeither() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel page = new JPanel(new GridLayout(1, 2));
            JPanel middle = group("fuelClosedLoopConfig");
            JTextField middleField = new JTextField("60");
            middle.add(middleField);
            JPanel bank2 = group("Bank 2");
            JLabel bank2Gauge = new JLabel("STFT Bank 2");
            bank2.add(bank2Gauge);
            page.add(middle);
            page.add(bank2);
            layOut(page);

            moveOnto(middleField);
            moveOnto(bank2Gauge);

            // current behaviour: neither the group left behind nor the one under the pointer lights
            assertFalse(border(middle).isHighlightedForTests());
            assertFalse(border(bank2).isHighlightedForTests());
        });
    }

    private static JPanel group(String title) {
        JPanel group = new JPanel(new BorderLayout());
        GradientTitleBorder.installBorder(title, group);
        return group;
    }

    private static GradientTitleBorder border(JPanel group) {
        return (GradientTitleBorder) group.getBorder();
    }

    private static void layOut(JComponent root) {
        root.setSize(800, 300);
        root.doLayout();
        for (Component child : root.getComponents()) {
            child.doLayout();
        }
    }

    /** One mouse move delivered to {@code target}, as Swing does when the pointer lands on it. */
    private static void moveOnto(Component target) {
        Point middle = new Point(target.getWidth() / 2, target.getHeight() / 2);
        target.dispatchEvent(new MouseEvent(target, MouseEvent.MOUSE_MOVED, System.currentTimeMillis(), 0,
            middle.x, middle.y, 0, false));
    }
}
