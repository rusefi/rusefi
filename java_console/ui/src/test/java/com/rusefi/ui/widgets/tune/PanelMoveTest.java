package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;

import static com.rusefi.ui.widgets.tune.PanelDividerTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** [tag:panel_move] Dragging a Tuning page's panels into another arrangement. */
class PanelMoveTest {
    private static final int WIDTH = 1200;
    private static final int HEIGHT = 800;

    @Test
    void settingsDockedToTheTopSitAboveTheTableAndComeBackAfterARestart() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            CalibrationDialogWidget widget = page(settings, "xAxis", "settings", null, "table1", null);
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, WIDTH, HEIGHT);
            PanelMover mover = widget.getMoverForTests();
            JComponent settingsPanel = mover.getPanels().get(0);
            JComponent table = mover.getPanels().get(1);
            Rectangle area = onPage(widget, (JComponent) settingsPanel.getParent());

            mover.begin(settingsPanel);
            assertTrue(mover.drop(new Point(area.x + area.width / 2, area.y + 2)));
            layout(scroll, WIDTH, HEIGHT);
            assertTrue(onPage(widget, settingsPanel).y < onPage(widget, table).y, "the settings are above the table");
            assertEquals(area.width, onPage(widget, table).width, "the table runs the whole width");
            assertEquals("C(0,1)", PanelArrangement.encode(mover.getTree()));

            CalibrationDialogWidget reopened = page(PanelSizesTest.roundTrip(settings),
                "xAxis", "settings", null, "table1", null);
            JScrollPane reopenedScroll = new JScrollPane(reopened.getViewportPane());
            layout(reopenedScroll, WIDTH, HEIGHT);
            PanelMover reopenedMover = reopened.getMoverForTests();
            assertEquals("C(0,1)", PanelArrangement.encode(reopenedMover.getTree()));
            assertTrue(onPage(reopened, reopenedMover.getPanels().get(0)).y
                < onPage(reopened, reopenedMover.getPanels().get(1)).y);
        });
    }

    @Test
    void droppingOnTheMiddleOfTheTableSwapsThem() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page("xAxis", "settings", null, "table1", null);
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, WIDTH, HEIGHT);
            PanelMover mover = widget.getMoverForTests();
            JComponent settingsPanel = mover.getPanels().get(0);
            JComponent table = mover.getPanels().get(1);

            mover.begin(settingsPanel);
            assertTrue(mover.drop(centre(onPage(widget, table))));
            layout(scroll, WIDTH, HEIGHT);
            assertTrue(onPage(widget, table).x < onPage(widget, settingsPanel).x, "the table is on the left now");
            Container row = settingsPanel.getParent();
            assertInstanceOf(PanelDivider.class, row.getComponent(1), "a divider between them again");
            assertEquals(settingsPanel.getPreferredSize().width, settingsPanel.getWidth(),
                "the settings keep their width; the table takes the rest");
        });
    }

    @Test
    void stackedCurvesGoSideBySide() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page(null, "curve1", null, "curve2", null);
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, WIDTH, HEIGHT);
            PanelMover mover = widget.getMoverForTests();
            JComponent first = mover.getPanels().get(0);
            JComponent second = mover.getPanels().get(1);
            Rectangle target = onPage(widget, first);

            mover.begin(second);
            assertTrue(mover.drop(new Point(target.x + target.width - 40, target.y + target.height / 2)));
            layout(scroll, WIDTH, HEIGHT);
            assertEquals(onPage(widget, first).y, onPage(widget, second).y);
            assertTrue(onPage(widget, first).x < onPage(widget, second).x);
            PanelDivider divider = find(widget.getContentPane(), PanelDivider.class);
            assertTrue(divider.isBetweenColumns(), "the divider now resizes them side by side");
        });
    }

    @Test
    void theDropAreaShowsWhileDraggingAndOnlyWhereSomethingChanges() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page("xAxis", "settings", null, "table1", null);
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            PanelMover mover = widget.getMoverForTests();
            JComponent settingsPanel = mover.getPanels().get(0);
            JComponent table = mover.getPanels().get(1);
            PanelMover.DropMarker marker = mover.getMarkerForTests();

            mover.begin(settingsPanel);
            mover.dragTo(centre(onPage(widget, settingsPanel)));
            assertNull(marker.getParent(), "over the panel itself nothing happens");
            Rectangle tableArea = onPage(widget, table);
            Point leftHalf = new Point(tableArea.x + 40, tableArea.y + tableArea.height / 2);
            mover.dragTo(leftHalf);
            assertNull(marker.getParent(), "left of the table is where the settings already are");
            mover.dragTo(centre(tableArea));
            assertSame(widget.getViewportPane(), marker.getParent());
            assertTrue(tableArea.contains(marker.getBounds()));

            mover.cancel();
            assertNull(marker.getParent());
            assertFalse(mover.isDragging());
            assertEquals("R(0,1)", PanelArrangement.encode(mover.getTree()), "cancelling moves nothing");
        });
    }

    @Test
    void movingAPanelDropsTheDividerPositions() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            CalibrationDialogWidget widget = page(settings, "xAxis", "settings", null, "table1", null);
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, WIDTH, HEIGHT);
            find(widget.getContentPane(), PanelDivider.class).moveBy(120);
            assertTrue(PanelSizes.isCustomized(widget.getContentPane()));

            PanelMover mover = widget.getMoverForTests();
            mover.begin(mover.getPanels().get(0));
            assertTrue(mover.drop(centre(onPage(widget, mover.getPanels().get(1)))));
            assertFalse(PanelSizes.isCustomized(widget.getContentPane()));
            assertNull(settings.getChild(PanelSizes.NODE).getChild("page").getProperty(PanelSizes.SIZES, null));
        });
    }

    @Test
    void resetLayoutPutsThePanelsBackWhereTheIniHasThem() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            CalibrationDialogWidget widget = page(settings, "xAxis", "settings", null, "table1", null);
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, WIDTH, HEIGHT);
            PanelMover mover = widget.getMoverForTests();
            mover.begin(mover.getPanels().get(0));
            mover.drop(centre(onPage(widget, mover.getPanels().get(1))));
            Node saved = settings.getChild(PanelMover.NODE).getChild("page");
            assertNotNull(saved.getProperty(PanelMover.TREE, null));

            ((JMenuItem) find(widget.getContentPane(), PanelDivider.class).menu().getComponent(0)).doClick();
            assertEquals("R(0,1)", PanelArrangement.encode(mover.getTree()));
            assertNull(saved.getProperty(PanelMover.TREE, null), "the INI's arrangement keeps nothing");
            layout(scroll, WIDTH, HEIGHT);
            assertTrue(onPage(widget, mover.getPanels().get(0)).x < onPage(widget, mover.getPanels().get(1)).x);
        });
    }

    @Test
    void aPageWithOtherPanelsIgnoresTheSavedArrangement() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            CalibrationDialogWidget widget = page(settings, "xAxis", "settings", null, "table1", null);
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            PanelMover mover = widget.getMoverForTests();
            mover.begin(mover.getPanels().get(0));
            mover.drop(centre(onPage(widget, mover.getPanels().get(1))));

            // the same page after an INI update lists another settings panel
            CalibrationDialogWidget changed = page(settings, "xAxis", "settings2", null, "table1", null);
            layout(new JScrollPane(changed.getViewportPane()), WIDTH, HEIGHT);
            assertEquals("R(0,1)", PanelArrangement.encode(changed.getMoverForTests().getTree()));
        });
    }

    @Test
    void hoveringShowsTheGripOnEveryMovablePanelAndMaximizeOnTablesOnly() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page("xAxis", "settings", null, "table1", null);
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            PanelMover mover = widget.getMoverForTests();
            PanelMaximizer corner = widget.getMaximizerForTests();
            Rectangle settingsArea = onPage(widget, mover.getPanels().get(0));
            Rectangle tableArea = onPage(widget, mover.getPanels().get(1));

            corner.hover(new Point(settingsArea.x + 5, settingsArea.y + 5));
            assertTrue(corner.getMoveHandle().isVisible());
            assertFalse(corner.getButton().isVisible());
            assertTrue(settingsArea.contains(corner.getMoveHandle().getBounds()));

            corner.hover(new Point(tableArea.x + 5, tableArea.y + 5));
            assertTrue(corner.getMoveHandle().isVisible());
            assertTrue(corner.getButton().isVisible());
            assertTrue(corner.getMoveHandle().getX() < corner.getButton().getX(), "the grip sits left of maximize");

            corner.maximize(mover.getPanels().get(1));
            corner.hover(new Point(tableArea.x + 5, tableArea.y + 5));
            assertFalse(corner.getMoveHandle().isVisible(), "a maximized panel has nothing to move around");
        });
    }

    @Test
    void escapeCancelsADrag() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page("xAxis", "settings", null, "table1", null);
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            PanelMover mover = widget.getMoverForTests();
            JPanel page = widget.getViewportPane();
            Action escape = page.getActionMap().get(page.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .get(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0)));
            mover.begin(mover.getPanels().get(0));
            mover.dragTo(centre(onPage(widget, mover.getPanels().get(1))));
            assertTrue(escape.isEnabled());
            escape.actionPerformed(null);
            assertFalse(mover.isDragging());
            assertNull(mover.getMarkerForTests().getParent());
        });
    }

    private static Rectangle onPage(CalibrationDialogWidget widget, JComponent component) {
        return SwingUtilities.convertRectangle(component.getParent(), component.getBounds(), widget.getViewportPane());
    }

    private static Point centre(Rectangle area) {
        return new Point(area.x + area.width / 2, area.y + area.height / 2);
    }
}
