package com.rusefi.ui.util;

import org.junit.jupiter.api.Test;

import javax.swing.JPanel;
import java.awt.Dimension;
import java.awt.FlowLayout;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WrapLayoutTest {
    private static JPanel box(int width, int height) {
        JPanel box = new JPanel();
        box.setPreferredSize(new Dimension(width, height));
        return box;
    }

    @Test
    void preferredSizeIncludesTheGapsAroundTheRows() {
        JPanel panel = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 4));
        panel.add(box(100, 36));
        panel.add(box(50, 30));
        // FlowLayout puts vgap above the first row and below the last, hgap left and right
        assertEquals(new Dimension(6 + 100 + 6 + 50 + 6, 4 + 36 + 4), panel.getPreferredSize());
    }

    @Test
    void wrapsWhereFlowLayoutDoesAndCountsTheGapBetweenRows() {
        JPanel panel = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 4));
        panel.add(box(100, 36));
        panel.add(box(50, 30));
        // exactly room for both on one row
        panel.setSize(6 + 100 + 6 + 50 + 6, 100);
        assertEquals(4 + 36 + 4, panel.getPreferredSize().height);
        panel.doLayout();
        assertEquals(panel.getComponent(0).getY(), panel.getComponent(1).getY() - 3, "one row, centred vertically");

        // too narrow for the second box even without the gap before it, so FlowLayout wraps too
        panel.setSize(6 + 100 + 50 + 6 - 1, 100);
        assertEquals(4 + 36 + 4 + 30 + 4, panel.getPreferredSize().height);
        panel.doLayout();
        assertEquals(4 + 36 + 4, panel.getComponent(1).getY(), "the second box starts the second row");
        int bottom = panel.getComponent(1).getY() + panel.getComponent(1).getHeight();
        assertEquals(panel.getPreferredSize().height - 4, bottom, "nothing is cut off at the bottom");
    }

    private static JPanel button(int width, int height) {
        JPanel button = box(width, height);
        button.setMinimumSize(new Dimension(width, height));
        return button;
    }

    @Test
    void minimumWidthIsTheRowItFillsNowByDefault() {
        JPanel panel = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 4).gapsBetweenOnly());
        panel.add(button(200, 30));
        panel.add(button(300, 30));
        panel.add(button(150, 30));
        panel.setSize(1000, 30);
        panel.doLayout();
        assertEquals(200 + 6 + 300 + 6 + 150, panel.getMinimumSize().width);
    }

    @Test
    void minimumWidthIsTheWidestComponent() {
        // a table toolbar in a wide panel: all its buttons fit on one row
        JPanel panel = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 4).gapsBetweenOnly().shrinksToWidestComponent());
        panel.add(button(200, 30));
        panel.add(button(300, 30));
        panel.add(button(150, 30));
        panel.setSize(1000, 30);
        panel.doLayout();
        // only the widest button, so a panel divider can narrow the toolbar until its buttons wrap
        assertEquals(300, panel.getMinimumSize().width);
    }

    @Test
    void minimumWidthKeepsTheGapsAroundTheRows() {
        JPanel panel = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 4).shrinksToWidestComponent());
        panel.add(button(200, 30));
        panel.add(button(300, 30));
        panel.setSize(1000, 40);
        panel.doLayout();
        assertEquals(6 + 300 + 6, panel.getMinimumSize().width);
    }

    @Test
    void gapsBetweenOnlyLeavesNoneAroundTheRows() {
        JPanel panel = new JPanel(new WrapLayout(FlowLayout.LEFT, 12, 6).gapsBetweenOnly());
        panel.add(box(100, 36));
        panel.add(box(50, 36));
        assertEquals(new Dimension(100 + 12 + 50, 36), panel.getPreferredSize());
        panel.setSize(400, 36);
        panel.doLayout();
        assertEquals(0, panel.getComponent(0).getX());
        assertEquals(0, panel.getComponent(0).getY());
        assertEquals(100 + 12, panel.getComponent(1).getX());

        // too narrow for both: the second row starts flush left, one gap below the first
        panel.setSize(140, 200);
        assertEquals(36 + 6 + 36, panel.getPreferredSize().height);
        panel.doLayout();
        assertEquals(0, panel.getComponent(1).getX());
        assertEquals(36 + 6, panel.getComponent(1).getY());
    }
}
