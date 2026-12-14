package com.rusefi.ui.laf;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The Tuning section outline lights under the mouse. A quick mouse move skips the group's thin
 * margin and lands straight on one of its fields, so the group itself never sees mouseEntered;
 * the outline follows the pointer anyway, and only the innermost group lights.
 */
class GradientTitleBorderHoverTest {
    @Test
    void quickMoveOntoAFieldLightsItsGroup() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel group = group("fuelClosedLoopConfig");
            JTextField field = new JTextField("60");
            group.add(field);
            layOut(group);

            moveOnto(field);

            assertTrue(border(group).isHighlightedForTests());
        });
    }

    @Test
    void quickMoveFromOneGroupsFieldToAnothersMovesTheOutline() throws Exception {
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

            assertFalse(border(middle).isHighlightedForTests());
            assertTrue(border(bank2).isHighlightedForTests());
        });
    }

    @Test
    void onlyTheInnermostOfNestedGroupsLights() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel outer = group("fuelClosedLoopConfig");
            JPanel inner = group("Short term fuel trim");
            JTextField field = new JTextField("60");
            inner.add(field);
            outer.add(inner);
            layOut(outer);

            moveOnto(outer, new Point(2, outer.getHeight() / 2));
            assertTrue(border(outer).isHighlightedForTests(), "the outer group's own margin");

            moveOnto(field);
            assertTrue(border(inner).isHighlightedForTests());
            assertFalse(border(outer).isHighlightedForTests(), "one outline at a time");
        });
    }

    @Test
    void movingOffEveryGroupClearsTheOutline() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel page = new JPanel(new GridLayout(1, 2));
            JPanel group = group("Bank 2");
            JTextField field = new JTextField("60");
            group.add(field);
            JLabel tree = new JLabel("Short term fuel trim/Closed loop");
            page.add(group);
            page.add(tree);
            layOut(page);

            moveOnto(field);
            moveOnto(tree);

            assertFalse(border(group).isHighlightedForTests());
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

    private static void layOut(Container root) {
        root.setSize(800, 300);
        layOutTree(root);
    }

    private static void layOutTree(Container c) {
        c.doLayout();
        for (Component child : c.getComponents()) {
            if (child instanceof Container) {
                layOutTree((Container) child);
            }
        }
    }

    /** One mouse move delivered to {@code target}, as Swing does when the pointer lands on it. */
    private static void moveOnto(Component target) {
        moveOnto(target, new Point(target.getWidth() / 2, target.getHeight() / 2));
    }

    private static void moveOnto(Component target, Point at) {
        target.dispatchEvent(new MouseEvent(target, MouseEvent.MOUSE_MOVED, System.currentTimeMillis(), 0,
            at.x, at.y, 0, false));
    }
}
