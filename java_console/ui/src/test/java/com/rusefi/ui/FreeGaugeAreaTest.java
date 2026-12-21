package com.rusefi.ui;

import com.opensr5.ini.GaugeCategoryModel;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.widgets.GaugeDisplayKind;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.util.Collections;

import static com.rusefi.ui.GaugesPanelLayoutTest.createContext;
import static com.rusefi.ui.GaugesPanelLayoutTest.hasDemand;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class FreeGaugeAreaTest {
    private static final double EPS = 1e-9;

    @Test
    void editLayoutOverlayTakesInputAndTheToolbarFollows() throws Exception {
        Node config = twoColumnGrid();
        onPanel(config, panel -> {
            assertFalse(panel.getEditLayoutItem().isEnabled(), "Editing is a free-layout feature");
            assertFalse(panel.getAddGaugeItem().isEnabled());
            assertFalse(panel.getDoneEditingButton().isVisible());
            panel.setFreeMode(true);
            assertTrue(panel.getEditLayoutItem().isEnabled());
            assertTrue(panel.getAddGaugeItem().isEnabled());
            assertFalse(panel.getDoneEditingButton().isVisible(), "Done only appears while arranging");

            panel.getEditLayoutItem().doClick(0);
            FreeGaugeArea area = panel.getFreeArea();
            JPanel free = panel.getFreePanel();
            layout(free);
            assertTrue(area.isEditing());
            assertTrue(panel.getDoneEditingButton().isVisible());
            assertFalse(panel.getEditLayoutItem().isEnabled(), "Already arranging");
            assertSame(area.getEditor(), SwingUtilities.getDeepestComponentAt(free, 100, 100),
                "Gauges cannot be clicked while editing");

            key(area.getEditor(), KeyEvent.VK_ESCAPE, 0);
            assertFalse(area.isEditing(), "Esc finishes editing");
            assertFalse(panel.getDoneEditingButton().isVisible());
            assertTrue(panel.getEditLayoutItem().isEnabled());
            assertNotSame(area.getEditor(), SwingUtilities.getDeepestComponentAt(free, 100, 100));

            panel.getEditLayoutItem().doClick(0);
            panel.getDoneEditingButton().doClick(0);
            assertFalse(area.isEditing(), "Done finishes editing");

            panel.getEditLayoutItem().doClick(0);
            panel.setFreeMode(false);
            assertFalse(area.isEditing(), "Leaving Free mode ends editing");
            assertFalse(panel.getEditLayoutItem().isEnabled());
            assertFalse(panel.getDoneEditingButton().isVisible());
        });
    }

    @Test
    void resizingSnapsToTheNeighboursEdgeAndAltPlacesFreely() throws Exception {
        Node config = twoColumnGrid();
        onPanel(config, panel -> {
            FreeGaugeArea area = startEditing(panel);
            FreeGaugeArea.Editor editor = area.getEditor();
            FreeGaugeArea.Item gauge = area.getItem(0);
            area.place(gauge, new Rectangle2D.Double(0, 0, 0.2, 0.3));
            area.place(area.getItem(1), new Rectangle2D.Double(0.47, 0.5, 0.3, 0.3));
            mouse(editor, MouseEvent.MOUSE_PRESSED, 30, 30);
            mouse(editor, MouseEvent.MOUSE_RELEASED, 30, 30);

            Rectangle handle = editor.resizeHandle(gauge);
            Point start = new Point(handle.x + handle.width / 2, handle.y + handle.height / 2);
            mouse(editor, MouseEvent.MOUSE_PRESSED, start.x, start.y);
            // 400x200 px: the right edge 2 px short of the neighbour's left edge, the bottom edge nowhere special.
            editor.dragged(new Point(start.x + 105, start.y + 12));
            assertBounds(0, 0, 0.47, 0.36, area.boundsOf(gauge), "Right edge on the neighbour's, bottom on the 1% steps");
            assertEquals(0.47, editor.getGuideX(), EPS, "The edge it lines up with is shown");
            assertNull(editor.getGuideY());

            editor.dragged(new Point(start.x + 105, start.y + 12), true);
            assertBounds(0, 0, 0.4625, 0.36, area.boundsOf(gauge), "Alt: where the pointer is");
            assertNull(editor.getGuideX());

            editor.dragged(new Point(start.x + 160, start.y + 8));
            assertEquals(0.6, area.boundsOf(gauge).width, EPS, "Within 6 px of a 10% guide");
            assertEquals(0.6, editor.getGuideX(), EPS);
            mouse(editor, MouseEvent.MOUSE_RELEASED, start.x + 160, start.y + 8);
            assertNull(editor.getGuideX(), "Guides go when the drag ends");
            area.undo();
            assertBounds(0, 0, 0.2, 0.3, area.boundsOf(area.getItem(0)), "One resize, one undo step");
        });
    }

    @Test
    void movingSnapsWhicheverEdgeIsNearer() throws Exception {
        Node config = twoColumnGrid();
        onPanel(config, panel -> {
            FreeGaugeArea area = startEditing(panel);
            FreeGaugeArea.Editor editor = area.getEditor();
            FreeGaugeArea.Item gauge = area.getItem(0);
            area.place(gauge, new Rectangle2D.Double(0, 0, 0.2, 0.3));
            area.place(area.getItem(1), new Rectangle2D.Double(0.47, 0.5, 0.3, 0.3));

            mouse(editor, MouseEvent.MOUSE_PRESSED, 40, 30);
            // Left edge to 0.26, right edge to 0.46: the right one is 4 px from the neighbour's left edge.
            editor.dragged(new Point(40 + 104, 30 + 108));
            assertBounds(0.27, 0.54, 0.2, 0.3, area.boundsOf(gauge), "Touches the neighbour; top on the 1% steps");
            assertEquals(0.47, editor.getGuideX(), EPS);
            assertNull(editor.getGuideY());

            // Top edge 4 px above the neighbour's top edge.
            editor.dragged(new Point(40 + 104, 30 + 96));
            assertEquals(0.5, area.boundsOf(gauge).y, EPS, "Lines up with the neighbour's top");
            assertEquals(0.5, editor.getGuideY(), EPS);
            mouse(editor, MouseEvent.MOUSE_RELEASED, 40 + 104, 30 + 96);
        });
    }

    @Test
    void dragMovesAndResizesWithSnappingInsideTheArea() throws Exception {
        Node config = twoColumnGrid();
        onPanel(config, panel -> {
            FreeGaugeArea area = startEditing(panel);
            FreeGaugeArea.Editor editor = area.getEditor();
            FreeGaugeArea.Item gauge = area.getItem(0);

            mouse(editor, MouseEvent.MOUSE_PRESSED, 100, 100);
            assertSame(gauge, area.getSelected());
            mouse(editor, MouseEvent.MOUSE_DRAGGED, 141, 100);
            assertBounds(0.10, 0, 0.5, 1, area.boundsOf(gauge), "41 px of 400 snaps to 10%");
            assertBounds(0.10, 0, 0.5, 1, GaugeLayout.getBounds(config.getChild("free_0")), "Moves are saved");
            mouse(editor, MouseEvent.MOUSE_DRAGGED, 2000, -500);
            assertBounds(0.5, 0, 0.5, 1, area.boundsOf(gauge), "A gauge cannot leave the area");
            mouse(editor, MouseEvent.MOUSE_RELEASED, 2000, -500);

            // The resize handle of the selected gauge wins even where it overlaps another gauge.
            Rectangle handle = editor.resizeHandle(gauge);
            Point start = new Point(handle.x + handle.width / 2, handle.y + handle.height / 2);
            mouse(editor, MouseEvent.MOUSE_PRESSED, start.x, start.y);
            mouse(editor, MouseEvent.MOUSE_DRAGGED, start.x - 100, start.y - 100);
            assertBounds(0.5, 0, 0.25, 0.5, area.boundsOf(gauge), "Corner drag resizes");
            mouse(editor, MouseEvent.MOUSE_DRAGGED, -1000, -1000);
            assertBounds(0.5, 0, FreeGaugeArea.MIN_EDIT_SIZE, FreeGaugeArea.MIN_EDIT_SIZE,
                area.boundsOf(gauge), "Resizing stops at the minimum size");
            mouse(editor, MouseEvent.MOUSE_RELEASED, -1000, -1000);
            assertBounds(0.5, 0, FreeGaugeArea.MIN_EDIT_SIZE, FreeGaugeArea.MIN_EDIT_SIZE,
                GaugeLayout.getBounds(config.getChild("free_0")), "Resizes are saved");

            key(editor, KeyEvent.VK_RIGHT, 0);
            assertBounds(0.51, 0, FreeGaugeArea.MIN_EDIT_SIZE, FreeGaugeArea.MIN_EDIT_SIZE, area.boundsOf(gauge),
                "Arrow keys nudge by 1%");
            key(editor, KeyEvent.VK_DOWN, InputEvent.SHIFT_DOWN_MASK);
            assertBounds(0.51, 0.05, FreeGaugeArea.MIN_EDIT_SIZE, FreeGaugeArea.MIN_EDIT_SIZE, area.boundsOf(gauge),
                "Shift nudges by 5%");

            mouse(editor, MouseEvent.MOUSE_PRESSED, 5, 195);
            assertNull(area.getSelected(), "Clicking empty space clears the selection");
        });
    }

    /**
     * While arranging, Ctrl+Z / Ctrl+Y reach the layout from anywhere in the window: the tune's own keys stand
     * down then, so a toolbar field with focus must not swallow them.
     */
    @Test
    void layoutUndoKeysWorkWhateverHasFocus() throws Exception {
        Node config = twoColumnGrid();
        onPanel(config, panel -> {
            FreeGaugeArea area = startEditing(panel);
            FreeGaugeArea.Editor editor = area.getEditor();
            mouse(editor, MouseEvent.MOUSE_PRESSED, 100, 100);
            mouse(editor, MouseEvent.MOUSE_DRAGGED, 140, 100);
            mouse(editor, MouseEvent.MOUSE_RELEASED, 140, 100);
            assertBounds(0.10, 0, 0.5, 1, GaugeLayout.getBounds(config.getChild("free_0")), "dragged");

            InputMap windowKeys = editor.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
            for (KeyStroke key : com.rusefi.ui.widgets.tune.TuningToolbarWidget.UNDO_KEYS) {
                assertEquals(FreeGaugeArea.LAYOUT_UNDO, windowKeys.get(key), key + " undoes the layout window-wide");
            }
            for (KeyStroke key : com.rusefi.ui.widgets.tune.TuningToolbarWidget.REDO_KEYS) {
                assertEquals(FreeGaugeArea.LAYOUT_REDO, windowKeys.get(key), key + " redoes the layout window-wide");
            }
            editor.getActionMap().get(FreeGaugeArea.LAYOUT_UNDO).actionPerformed(null);
            assertBounds(0, 0, 0.5, 1, GaugeLayout.getBounds(config.getChild("free_0")), "undone");
            editor.getActionMap().get(FreeGaugeArea.LAYOUT_REDO).actionPerformed(null);
            assertBounds(0.10, 0, 0.5, 1, GaugeLayout.getBounds(config.getChild("free_0")), "redone");

            panel.getDoneEditingButton().doClick(0);
            assertNull(editor.getParent(), "outside arranging the overlay, and with it these keys, is gone");
        });
    }

    @Test
    void undoRedoAndResetWhileArranging() throws Exception {
        Node config = twoColumnGrid();
        onPanel(config, panel -> {
            assertFalse(panel.getUndoButton().isVisible(), "Undo only appears while arranging");
            FreeGaugeArea area = startEditing(panel);
            FreeGaugeArea.Editor editor = area.getEditor();
            assertTrue(panel.getUndoButton().isVisible());
            for (JButton button : new JButton[]{panel.getUndoButton(), panel.getRedoButton()}) {
                assertNotNull(button.getIcon(), "layout Undo / Redo show an icon");
                assertTrue(button.getText() == null || button.getText().isEmpty(), "and no words");
                assertTrue(button.getToolTipText().contains("layout change"), "the tooltip says what it does");
            }
            assertTrue(panel.getResetArrangeButton().isVisible());
            assertFalse(panel.getUndoButton().isEnabled(), "Nothing to undo yet");
            assertFalse(panel.getRedoButton().isEnabled());

            // A press without movement is not a change.
            mouse(editor, MouseEvent.MOUSE_PRESSED, 100, 100);
            mouse(editor, MouseEvent.MOUSE_RELEASED, 100, 100);
            assertFalse(area.canUndo());

            // A whole drag is a single step.
            mouse(editor, MouseEvent.MOUSE_PRESSED, 100, 100);
            mouse(editor, MouseEvent.MOUSE_DRAGGED, 120, 100);
            mouse(editor, MouseEvent.MOUSE_DRAGGED, 140, 100);
            mouse(editor, MouseEvent.MOUSE_RELEASED, 140, 100);
            assertBounds(0.10, 0, 0.5, 1, GaugeLayout.getBounds(config.getChild("free_0")), "dragged");
            assertTrue(panel.getUndoButton().isEnabled());
            key(editor, KeyEvent.VK_DELETE, 0);
            assertEquals(1, config.getIntProperty("free_count", 0));

            panel.getUndoButton().doClick(0);
            assertEquals(2, config.getIntProperty("free_count", 0), "Undo brings the removed gauge back");
            assertEquals(2, area.getGaugeCount());
            assertEquals("CustomGauge", config.getChild("free_0").getProperty("gauge"));
            assertBounds(0.10, 0, 0.5, 1, GaugeLayout.getBounds(config.getChild("free_0")), "after undoing removal");
            key(editor, KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK);
            assertBounds(0, 0, 0.5, 1, GaugeLayout.getBounds(config.getChild("free_0")), "Ctrl+Z undoes the drag");
            assertFalse(panel.getUndoButton().isEnabled());
            assertTrue(panel.getRedoButton().isEnabled());

            key(editor, KeyEvent.VK_Y, InputEvent.CTRL_DOWN_MASK);
            assertBounds(0.10, 0, 0.5, 1, GaugeLayout.getBounds(config.getChild("free_0")), "Ctrl+Y redoes");
            panel.getRedoButton().doClick(0);
            assertEquals(1, config.getIntProperty("free_count", 0), "Redo removes the gauge again");
            assertFalse(panel.getRedoButton().isEnabled());

            panel.getResetArrangeButton().doClick(0);
            assertEquals(2, config.getIntProperty("free_count", 0), "Reset returns to the grid");
            assertBounds(0, 0, 0.5, 1, GaugeLayout.getBounds(config.getChild("free_0")), "after reset");
            assertTrue(area.isEditing(), "Reset keeps arranging");
            key(editor, KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK);
            assertEquals(1, config.getIntProperty("free_count", 0), "Reset can be undone");

            // A new change discards the redo history.
            key(editor, KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK);
            assertTrue(area.canRedo());
            area.addGauge("RPMGauge");
            assertFalse(area.canRedo());

            panel.getDoneEditingButton().doClick(0);
            panel.getEditLayoutItem().doClick(0);
            assertFalse(panel.getUndoButton().isEnabled(), "Each arranging session starts a new history");
        });
    }

    @Test
    void theGaugeBelowIsReachableOutsideTheDialAbove() throws Exception {
        Node config = twoColumnGrid();
        config.setProperty("gauges_mode", "free");
        config.setProperty("free_count", 2);
        config.getChild("free_0").setProperty("gauge", "CustomGauge");
        GaugeLayout.setBounds(config.getChild("free_0"), new Rectangle2D.Double(0, 0, 0.5, 1));
        config.getChild("free_1").setProperty("gauge", "RPMGauge");
        // On top, covering the lower gauge's gear corner with its own transparent corner.
        GaugeLayout.setBounds(config.getChild("free_1"), new Rectangle2D.Double(0.4, 0, 0.5, 0.5));
        onPanel(config, panel -> {
            JPanel free = panel.getFreePanel();
            layout(free);
            // The gear's place comes from the nested layouts too; validate() needs a window.
            layoutTree(free);
            FreeGaugeArea area = panel.getFreeArea();
            Component lower = area.getItem(0).element.getContent();
            Component upper = area.getItem(1).element.getContent();
            Component lowerGear = gear(lower);
            Point gearSpot = SwingUtilities.convertPoint(lowerGear.getParent(),
                lowerGear.getX() + lowerGear.getWidth() / 2, lowerGear.getY() + lowerGear.getHeight() / 2, free);
            assertTrue(upper.getBounds().contains(gearSpot),
                "the fixture overlaps the gear: " + gearSpot + " " + upper.getBounds());

            assertTrue(SwingUtilities.isDescendingFrom(
                    SwingUtilities.getDeepestComponentAt(free, gearSpot.x, gearSpot.y), lower),
                "Outside its dial the upper gauge lets the mouse through to the gear below");
            assertTrue(SwingUtilities.isDescendingFrom(SwingUtilities.getDeepestComponentAt(free, 260, 50), upper),
                "The upper dial still takes the mouse");

            gear(upper).setVisible(true);
            assertTrue(SwingUtilities.isDescendingFrom(
                    SwingUtilities.getDeepestComponentAt(free, gearSpot.x, gearSpot.y), upper),
                "While hovered, a gauge keeps its whole box so the pointer can reach its own gear");
        });
    }

    private static void layoutTree(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container) {
                layoutTree((Container) child);
            }
        }
    }

    private static Component gear(Component root) {
        if (root instanceof com.rusefi.ui.widgets.GaugeOptionsButton) {
            return root;
        }
        if (root instanceof Container) {
            for (Component child : ((Container) root).getComponents()) {
                Component found = gear(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    void duplicateCopiesStyleAndSizeNextToTheOriginal() throws Exception {
        Node config = twoColumnGrid();
        onPanel(config, panel -> {
            FreeGaugeArea area = startEditing(panel);
            FreeGaugeArea.Item rpm = area.getItem(1);
            rpm.node.setProperty("display", "hbar");
            rpm.node.setProperty("min", "500");

            JMenuItem duplicate = item(area.getEditor().createArrangeMenu(rpm), "Duplicate");
            assertTrue(duplicate.isEnabled());
            duplicate.doClick(0);

            assertEquals(3, area.getGaugeCount());
            assertEquals(3, config.getIntProperty("free_count", 0));
            FreeGaugeArea.Item copy = area.getItem(2);
            assertSame(copy, area.getSelected(), "The copy is selected, ready to move");
            Node saved = config.getChild("free_2");
            assertEquals("RPMGauge", saved.getProperty("gauge"));
            assertEquals("hbar", saved.getProperty("display"), "Same style");
            assertEquals("500", saved.getProperty("min"), "Same scale");
            // The original fills the right half, so the copy steps left instead of leaving the area.
            assertBounds(0.47, 0, 0.5, 1, area.boundsOf(copy), "Offset and the same size");
            assertBounds(0.47, 0, 0.5, 1, GaugeLayout.getBounds(saved), "Saved");

            area.undo();
            assertEquals(2, area.getGaugeCount(), "Duplicate is one undo step");
            assertFalse(config.getConfig().containsKey("free_2"));
        });
    }

    @Test
    void ctrlCAndCtrlVPasteCascadingCopies() throws Exception {
        Node config = twoColumnGrid();
        onPanel(config, panel -> {
            FreeGaugeArea area = startEditing(panel);
            FreeGaugeArea.Editor editor = area.getEditor();
            FreeGaugeArea.Item custom = area.getItem(0);
            area.place(custom, new Rectangle2D.Double(0.1, 0.1, 0.2, 0.4));
            assertFalse(area.canPaste(), "Nothing copied yet");
            assertFalse(item(editor.createArrangeMenu(custom), "Paste").isEnabled());

            mouse(editor, MouseEvent.MOUSE_PRESSED, 60, 60);
            mouse(editor, MouseEvent.MOUSE_RELEASED, 60, 60);
            assertSame(custom, area.getSelected());
            key(editor, KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK);
            assertEquals(2, area.getGaugeCount(), "Copy adds nothing");
            assertTrue(area.canPaste());

            key(editor, KeyEvent.VK_V, InputEvent.CTRL_DOWN_MASK);
            key(editor, KeyEvent.VK_V, InputEvent.CTRL_DOWN_MASK);
            assertEquals(4, area.getGaugeCount());
            assertEquals("CustomGauge", config.getChild("free_2").getProperty("gauge"));
            assertBounds(0.13, 0.13, 0.2, 0.4, area.boundsOf(area.getItem(2)), "First paste beside the copied gauge");
            assertBounds(0.16, 0.16, 0.2, 0.4, area.boundsOf(area.getItem(3)), "Each paste steps further");
            assertSame(area.getItem(3), area.getSelected());

            area.undo();
            assertEquals(3, area.getGaugeCount(), "Each paste is its own undo step");
        });
    }

    @Test
    void pasteHereOnAnEmptySpotPutsTheCopyThere() throws Exception {
        Node config = twoColumnGrid();
        onPanel(config, panel -> {
            FreeGaugeArea area = startEditing(panel);
            FreeGaugeArea.Editor editor = area.getEditor();
            FreeGaugeArea.Item rpm = area.getItem(1);
            area.place(rpm, new Rectangle2D.Double(0.5, 0, 0.2, 0.3));
            area.place(area.getItem(0), new Rectangle2D.Double(0, 0, 0.2, 0.3));
            area.copyGauge(rpm);

            JMenuItem pasteHere = item(editor.createEmptySpotMenu(new Point(100, 120)), "Paste here");
            assertTrue(pasteHere.isEnabled());
            pasteHere.doClick(0);

            assertEquals(3, area.getGaugeCount());
            assertBounds(0.25, 0.6, 0.2, 0.3, area.boundsOf(area.getItem(2)), "Top left corner at the click");

            area.copyGauge(area.getItem(0));
            item(editor.createEmptySpotMenu(new Point(399, 199)), "Paste here").doClick(0);
            assertBounds(0.8, 0.7, 0.2, 0.3, area.boundsOf(area.getItem(3)), "Kept inside the area");
        });
    }

    @Test
    void duplicateAndPasteStopAtTheGaugeLimit() throws Exception {
        Node config = twoColumnGrid();
        onPanel(config, panel -> {
            FreeGaugeArea area = startEditing(panel);
            area.copyGauge(area.getItem(0));
            while (area.canAddGauge()) {
                area.pasteGauge();
            }
            assertEquals(GaugeLayout.MAX_FREE_GAUGES, area.getGaugeCount());
            assertFalse(area.canPaste());
            assertFalse(item(area.getEditor().createArrangeMenu(area.getItem(0)), "Duplicate").isEnabled());
            area.duplicateGauge(area.getItem(0));
            area.pasteGauge();
            assertEquals(GaugeLayout.MAX_FREE_GAUGES, area.getGaugeCount());
        });
    }

    private static JMenuItem item(JPopupMenu menu, String text) {
        for (Component c : menu.getComponents()) {
            if (c instanceof JMenuItem && text.equals(((JMenuItem) c).getText())) {
                return (JMenuItem) c;
            }
        }
        throw new AssertionError("No menu item " + text);
    }

    @Test
    void stackingAndRemovalKeepTheConfigurationInDrawingOrder() throws Exception {
        Node config = twoColumnGrid();
        onPanel(config, panel -> {
            panel.setActive(true);
            FreeGaugeArea area = startEditing(panel);
            FreeGaugeArea.Editor editor = area.getEditor();
            FreeGaugeArea.Item custom = area.getItem(0);
            FreeGaugeArea.Item rpm = area.getItem(1);
            JPopupMenu arrange = editor.createArrangeMenu(custom);
            assertEquals("Bring to front", ((JMenuItem) arrange.getComponent(0)).getText());
            assertTrue(arrange.getComponent(0).isEnabled());
            assertFalse(arrange.getComponent(1).isEnabled(), "The bottom gauge cannot go further back");

            ((JMenuItem) arrange.getComponent(0)).doClick(0);
            assertSame(custom, area.getItem(1));
            assertEquals("CustomGauge", config.getChild("free_1").getProperty("gauge"), "Topmost is saved last");
            assertEquals("RPMGauge", config.getChild("free_0").getProperty("gauge"));
            JPanel free = panel.getFreePanel();
            assertSame(area.getEditor(), free.getComponent(0), "The editor stays above every gauge");
            assertSame(custom.element.getContent(), free.getComponent(1));

            area.sendToBack(custom);
            assertSame(custom, area.getItem(0));
            assertSame(rpm.element.getContent(), free.getComponent(1));

            // The cross of the selected gauge removes it, its subscription and its saved slot.
            mouse(editor, MouseEvent.MOUSE_PRESSED, 100, 100);
            assertSame(custom, area.getSelected());
            Rectangle close = editor.closeButton(custom);
            mouse(editor, MouseEvent.MOUSE_PRESSED, close.x + close.width / 2, close.y + close.height / 2);
            assertEquals(1, area.getGaugeCount());
            assertEquals(1, config.getIntProperty("free_count", 0));
            assertEquals("RPMGauge", config.getChild("free_0").getProperty("gauge"));
            assertFalse(config.getConfig().containsKey("free_1"));
            assertFalse(hasDemand("layoutCustomChannel"));

            mouse(editor, MouseEvent.MOUSE_PRESSED, 300, 100);
            key(editor, KeyEvent.VK_DELETE, 0);
            assertEquals(0, area.getGaugeCount(), "Delete removes the selected gauge");
            assertEquals(0, config.getIntProperty("free_count", -1));
        });
    }

    @Test
    void addedGaugesGoToTheFirstEmptySpotOnTop() throws Exception {
        Node config = twoColumnGrid();
        onPanel(config, panel -> {
            FreeGaugeArea area = startEditing(panel);
            // The two copied grid cells fill the area: the new gauge goes in the middle, on top.
            area.addGauge("CustomGauge");
            FreeGaugeArea.Item added = area.getItem(2);
            assertSame(added, area.getSelected(), "A gauge added while editing is selected");
            // 400x200 px: a quarter of the width is half of the height, square on screen.
            assertBounds(0.375, 0.25, 0.25, 0.5, area.boundsOf(added), "No room: centered");
            assertEquals(3, config.getIntProperty("free_count", 0));
            assertEquals("CustomGauge", config.getChild("free_2").getProperty("gauge"));
            assertSame(added.element.getContent(), panel.getFreePanel().getComponent(1));

            area.removeGauge(area.getItem(0));
            area.removeGauge(area.getItem(0));
            area.removeGauge(area.getItem(0));
            area.addGauge("RPMGauge");
            assertBounds(0, 0, 0.25, 0.5, area.boundsOf(area.getItem(0)), "An empty area starts top left");
            area.addGauge("RPMGauge");
            assertBounds(0.25, 0, 0.25, 0.5, area.boundsOf(area.getItem(1)), "Next to the first gauge");

            while (area.canAddGauge()) {
                area.addGauge("RPMGauge");
            }
            assertEquals(GaugeLayout.MAX_FREE_GAUGES, area.getGaugeCount());
            JPopupMenu full = panel.createAddGaugeMenu();
            assertFalse(full.getComponent(0).isEnabled(), "A full layout explains instead of offering gauges");
        });
    }

    @Test
    void aSavedTemplateAddsGaugesWithItsLook() throws Exception {
        Node config = twoColumnGrid();
        onPanel(contextWithCatalog(), config, panel -> {
            FreeGaugeArea area = startEditing(panel);
            FreeGaugeArea.Item rpm = area.getItem(1);
            rpm.element.setDisplayKind(GaugeDisplayKind.HORIZONTAL_BAR);
            rpm.node.setProperty("max", "9000");
            JMenuItem save = item(area.getEditor().createArrangeMenu(rpm), "Save as template…");
            assertTrue(save.isEnabled());
            assertEquals("RPMGauge Bar", area.defaultTemplateName(rpm), "Suggested name: the gauge and its style");
            assertTrue(area.saveTemplate(rpm, "RPM bar"));

            JPopupMenu menu = panel.createAddGaugeMenu();
            GaugeStylePicker styles = (GaugeStylePicker) menu.getComponent(0);
            JToggleButton saved = styles.getTemplateButton("RPM bar");
            assertNotNull(saved, "Saved templates are offered in Add gauge");
            assertFalse(saved.isSelected());
            saved.doClick(0);
            assertEquals(GaugeDisplayKind.HORIZONTAL_BAR, styles.getSelected());
            firstChannel(menu).doClick(0);

            assertEquals(3, area.getGaugeCount());
            FreeGaugeArea.Item added = area.getItem(2);
            assertEquals(GaugeDisplayKind.HORIZONTAL_BAR, added.element.getDisplayKind());
            assertEquals("9000", added.node.getProperty("max"), "Same channel: the saved scale too");
            assertEquals(0.5, area.boundsOf(added).width, EPS, "The saved size");
            assertEquals(1, area.boundsOf(added).height, EPS);
            assertFalse(config.getChild(GaugeTemplates.NODE).getChild("template_0").getConfig()
                .containsKey(GaugeLayout.X));

            GaugeStylePicker next = (GaugeStylePicker) panel.createAddGaugeMenu().getComponent(0);
            assertTrue(next.getTemplateButton("RPM bar").isSelected(), "The next Add gauge starts on the template");
            assertFalse(next.getButton(GaugeDisplayKind.ROUND).isSelected());

            area.undo();
            assertEquals(2, area.getGaugeCount(), "Adding from a template is one undo step");
            assertNotNull(area.getTemplates().find("RPM bar"), "Undo leaves templates alone");
        });
    }

    @Test
    void renamingOrDeletingATemplateKeepsAddGaugeConsistent() throws Exception {
        Node config = twoColumnGrid();
        onPanel(config, panel -> {
            FreeGaugeArea area = startEditing(panel);
            panel.fillTemplatesMenu(panel.getTemplatesMenu());
            assertFalse(panel.getTemplatesMenu().getItem(0).isEnabled(), "Explains how to save one");

            area.saveTemplate(area.getItem(0), "Custom");
            ((GaugeStylePicker) panel.createAddGaugeMenu().getComponent(0)).getTemplateButton("Custom").doClick(0);
            panel.fillTemplatesMenu(panel.getTemplatesMenu());
            assertEquals("Custom", panel.getTemplatesMenu().getItem(0).getText());

            assertTrue(panel.renameTemplate(area.getTemplates().find("Custom"), "Mine"));
            GaugeStylePicker picker = (GaugeStylePicker) panel.createAddGaugeMenu().getComponent(0);
            assertTrue(picker.getTemplateButton("Mine").isSelected(), "Still the last choice after renaming");

            panel.deleteTemplate(area.getTemplates().find("Mine"));
            picker = (GaugeStylePicker) panel.createAddGaugeMenu().getComponent(0);
            assertNull(picker.getTemplateButton("Mine"));
            assertNull(picker.getSelectedTemplate());
            assertTrue(picker.getButton(GaugeDisplayKind.ROUND).isSelected(), "Back to Round");
        });
    }

    /** A test context whose gauge catalog lists RPMGauge under Engine. */
    private static UIContext contextWithCatalog() {
        UIContext context = createContext();
        IniFileModel ini = context.iniFileState.getIniFileModel();
        GaugeCategoryModel engine = new GaugeCategoryModel("Engine",
            Collections.singletonList(ini.getGauge("RPMGauge")));
        when(ini.getGaugeCategories()).thenReturn(Collections.singletonMap("Engine", engine));
        return context;
    }

    @Test
    void addGaugeMenuChoosesTheStyleFirstAndRemembersIt() throws Exception {
        Node config = twoColumnGrid();
        onPanel(contextWithCatalog(), config, panel -> {
            FreeGaugeArea area = startEditing(panel);
            JPopupMenu menu = panel.createAddGaugeMenu();
            GaugeStylePicker styles = (GaugeStylePicker) menu.getComponent(0);
            assertEquals(GaugeDisplayKind.ROUND, styles.getSelected(), "Round until another style is chosen");
            assertTrue(styles.getButton(GaugeDisplayKind.ROUND).isSelected());

            styles.getButton(GaugeDisplayKind.HORIZONTAL_BAR).doClick(0);
            firstChannel(menu).doClick(0);

            assertEquals(3, area.getGaugeCount());
            FreeGaugeArea.Item added = area.getItem(2);
            assertEquals("hbar", added.node.getProperty("display"), "Added as the chosen style");
            assertEquals(GaugeDisplayKind.HORIZONTAL_BAR, added.element.getDisplayKind(), "and shown that way");
            // 400x200 px: 30% wide, five times as wide as tall on screen.
            assertEquals(0.30, area.boundsOf(added).width, EPS);
            assertEquals(0.12, area.boundsOf(added).height, EPS);

            GaugeStylePicker next = (GaugeStylePicker) panel.createAddGaugeMenu().getComponent(0);
            assertEquals(GaugeDisplayKind.HORIZONTAL_BAR, next.getSelected(), "The next Add gauge starts on the last style");
            assertTrue(next.getButton(GaugeDisplayKind.HORIZONTAL_BAR).isSelected());

            area.undo();
            assertEquals(2, area.getGaugeCount(), "Adding is one undo step");
        });
    }

    @Test
    void eachStyleStartsAtItsOwnSize() throws Exception {
        Node config = twoColumnGrid();
        onPanel(config, panel -> {
            FreeGaugeArea area = startEditing(panel);
            area.removeGauge(area.getItem(0));
            area.removeGauge(area.getItem(0));
            // 400x200 px, so on screen a fraction of the height is twice a fraction of the width.
            assertSize(area, GaugeDisplayKind.ROUND, 0.25, 0.5);
            assertSize(area, GaugeDisplayKind.TEXT, 0.15, 0.15);
            assertSize(area, GaugeDisplayKind.VERTICAL_BAR, 0.08, 0.64);
            assertSize(area, GaugeDisplayKind.LIVE_GRAPH, 0.40, 0.32);
        });
    }

    private static void assertSize(FreeGaugeArea area, GaugeDisplayKind kind, double width, double height) {
        area.addGauge("RPMGauge", kind);
        Rectangle2D.Double bounds = area.boundsOf(area.getItem(area.getGaugeCount() - 1));
        assertEquals(width, bounds.width, EPS, kind + " width");
        assertEquals(height, bounds.height, EPS, kind + " height");
    }

    /** The first channel in the catalog, under its first category. */
    private static JMenuItem firstChannel(JPopupMenu menu) {
        for (Component c : menu.getComponents()) {
            if (c instanceof JMenu && ((JMenu) c).getItemCount() > 0) {
                return ((JMenu) c).getItem(0);
            }
        }
        throw new AssertionError("No gauge catalog");
    }

    private interface PanelTest {
        void run(GaugesPanel panel) throws Exception;
    }

    private static void onPanel(Node config, PanelTest test) throws Exception {
        onPanel(createContext(), config, test);
    }

    private static void onPanel(UIContext context, Node config, PanelTest test) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GaugesPanel panel = new GaugesPanel(context, config);
            try {
                test.run(panel);
            } catch (Exception e) {
                throw new AssertionError(e);
            } finally {
                panel.destroy();
            }
        });
    }

    private static FreeGaugeArea startEditing(GaugesPanel panel) {
        panel.setFreeMode(true);
        panel.getEditLayoutItem().doClick(0);
        layout(panel.getFreePanel());
        return panel.getFreeArea();
    }

    private static void layout(JPanel free) {
        // The editor, which maps pixels to fractions, fills the area inside the border.
        Insets insets = free.getInsets();
        free.setSize(400 + insets.left + insets.right, 200 + insets.top + insets.bottom);
        free.doLayout();
    }

    private static void mouse(Component target, int id, int x, int y) {
        int modifiers = id == MouseEvent.MOUSE_RELEASED ? 0 : InputEvent.BUTTON1_DOWN_MASK;
        target.dispatchEvent(new MouseEvent(target, id, System.currentTimeMillis(), modifiers, x, y, 1, false,
            id == MouseEvent.MOUSE_DRAGGED ? MouseEvent.NOBUTTON : MouseEvent.BUTTON1));
    }

    private static void key(Component target, int keyCode, int modifiers) {
        // AWT routes dispatched key events to the focus owner, and a headless test has none.
        KeyEvent event = new KeyEvent(target, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), modifiers,
            keyCode, KeyEvent.CHAR_UNDEFINED);
        for (KeyListener listener : target.getKeyListeners()) {
            listener.keyPressed(event);
        }
    }

    private static void assertBounds(double x, double y, double width, double height, Rectangle2D.Double actual,
                                     String message) {
        assertEquals(x, actual.x, EPS, message + " (x)");
        assertEquals(y, actual.y, EPS, message + " (y)");
        assertEquals(width, actual.width, EPS, message + " (width)");
        assertEquals(height, actual.height, EPS, message + " (height)");
    }

    private static Node twoColumnGrid() {
        Node config = new Node();
        config.setProperty("gauges_rows", 1);
        config.setProperty("gauges_cols", 2);
        config.getChild("element_0").setProperty("gauge", "CustomGauge");
        config.getChild("element_1").setProperty("gauge", "RPMGauge");
        return config;
    }
}
