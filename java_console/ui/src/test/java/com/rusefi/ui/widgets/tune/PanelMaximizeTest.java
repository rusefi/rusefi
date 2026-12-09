package com.rusefi.ui.widgets.tune;

import com.rusefi.ui.laf.GradientTitleBorder;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.Collections;

import static com.rusefi.ui.widgets.tune.PanelDividerTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** [tag:panel_maximize] One table or curve takes the whole page until it is restored. */
class PanelMaximizeTest {
    private static final int WIDTH = 1200;
    private static final int HEIGHT = 800;

    @Test
    void maximizedTableTakesThePageAndRestoreBringsTheSettingsBack() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page("xAxis", "settings", null, "table1", null);
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, WIDTH, HEIGHT);
            PanelDivider divider = find(widget.getContentPane(), PanelDivider.class);
            Container row = divider.getParent();
            JComponent table = (JComponent) row.getComponent(2);
            Component settings = find(widget.getContentPane(), "Settings");
            int tableWidth = table.getWidth();

            PanelMaximizer maximizer = widget.getMaximizerForTests();
            maximizer.maximize(table);
            layout(scroll, WIDTH, HEIGHT);
            assertSame(table, maximizer.getMaximized());
            assertFalse(settings.isShowing(), "the settings are hidden, not closed");
            assertFalse(divider.isVisible());
            assertTrue(table.getWidth() > tableWidth, "the table takes the settings' room");

            maximizer.restore();
            layout(scroll, WIDTH, HEIGHT);
            assertNull(maximizer.getMaximized());
            assertTrue(settings.isVisible());
            assertTrue(divider.isActive());
            assertEquals(tableWidth, table.getWidth(), "the panels go back to their sizes");
        });
    }

    @Test
    void stackedCurveTakesTheWholeHeight() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page(null, "curve1", null, "curve2", null);
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, WIDTH, HEIGHT);
            PanelDivider divider = find(widget.getContentPane(), PanelDivider.class);
            Container column = divider.getParent();
            JComponent first = (JComponent) column.getComponent(0);
            Component second = column.getComponent(2);
            int height = first.getHeight();

            widget.getMaximizerForTests().toggle(first);
            layout(scroll, WIDTH, HEIGHT);
            assertFalse(second.isVisible());
            assertTrue(first.getHeight() > height);

            widget.getMaximizerForTests().toggle(first);
            assertTrue(second.isVisible(), "a second click restores");
        });
    }

    @Test
    void escapeRestoresOnlyWhileAPanelIsMaximized() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page(null, "curve1", null, "curve2", null);
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            Container column = find(widget.getContentPane(), PanelDivider.class).getParent();
            JComponent first = (JComponent) column.getComponent(0);
            JPanel page = widget.getViewportPane();
            Object key = page.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .get(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0));
            Action escape = page.getActionMap().get(key);
            assertFalse(escape.isEnabled(), "Esc keeps its usual meaning, such as cancelling a cell edit");

            widget.getMaximizerForTests().maximize(first);
            assertTrue(escape.isEnabled());
            escape.actionPerformed(new ActionEvent(page, ActionEvent.ACTION_PERFORMED, "escape"));
            assertNull(widget.getMaximizerForTests().getMaximized());
            assertTrue(column.getComponent(2).isVisible());
        });
    }

    @Test
    void theTableHeaderHoldsAMaximizeButtonAndSettingsHaveNone() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page("xAxis", "settings", null, "table1", null);
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            Container row = find(widget.getContentPane(), PanelDivider.class).getParent();
            JComponent settings = (JComponent) row.getComponent(0);
            JComponent table = (JComponent) row.getComponent(2);
            PanelMaximizer maximizer = widget.getMaximizerForTests();

            assertNull(PanelMaximizer.getMaximizeButton(settings), "settings keep their height: nothing to maximize");
            JButton button = PanelMaximizer.getMaximizeButton(table);
            assertNotNull(button);
            assertTrue(button.isShowing() || button.isVisible(), "always there, not only on hover");
            Rectangle inTable = SwingUtilities.convertRectangle(button.getParent(), button.getBounds(), table);
            assertTrue(inTable.y < GradientTitleBorder.VERTICAL_MARGIN + GradientTitleBorder.TITLE_HEIGHT,
                "on the title line");
            assertTrue(inTable.x > table.getWidth() - 60, "at its right end");
            assertEquals(TuningStyle.muted(), button.getForeground(), "muted until the mouse is over it");

            button.doClick();
            assertSame(table, maximizer.getMaximized());
            assertEquals("Restore panels", button.getAccessibleContext().getAccessibleName());
            button.doClick();
            assertNull(maximizer.getMaximized());
            assertEquals("Maximize panel", button.getAccessibleContext().getAccessibleName());
        });
    }

    @Test
    void openingAnotherPageForgetsTheMaximizedPanel() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page(null, "curve1", null, "curve2", null);
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            Container column = find(widget.getContentPane(), PanelDivider.class).getParent();
            widget.getMaximizerForTests().maximize((JComponent) column.getComponent(0));

            widget.update(dialog(null, "curve1", null, "curve2", null), ini(), image());
            assertNull(widget.getMaximizerForTests().getMaximized());
            Container reopened = find(widget.getContentPane(), PanelDivider.class).getParent();
            assertTrue(reopened.getComponent(2).isVisible(), "the page opens with every panel");
        });
    }

    @Test
    void pageHeaderStaysWhenAPanelIsMaximized() {
        JPanel page = new JPanel(new BorderLayout());
        JPanel content = new JPanel(new BorderLayout());
        page.add(content);
        JPanel header = new JPanel();
        header.putClientProperty(PanelMaximizer.KEEP, Boolean.TRUE);
        JPanel body = new JPanel();
        content.add(header, BorderLayout.NORTH);
        content.add(body, BorderLayout.CENTER);
        JPanel table = new JPanel();
        JPanel other = new JPanel();
        body.add(table);
        body.add(other);
        PanelMaximizer maximizer = new PanelMaximizer(page, content, new PanelMover(page));
        maximizer.setPanels(Collections.singletonList(table));

        maximizer.maximize(table);
        assertTrue(header.isVisible());
        assertFalse(other.isVisible());
        assertTrue(table.isVisible());
    }
}
