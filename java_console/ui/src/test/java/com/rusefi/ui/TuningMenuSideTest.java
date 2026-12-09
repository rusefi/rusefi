package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import javax.swing.*;

import static org.junit.jupiter.api.Assertions.*;

/** View > Settings menu puts the Tuning tab's menu on the left or the right, keeping its width. */
class TuningMenuSideTest {
    @Test
    void menuMovesToTheRightAndBackKeepingItsWidth() throws Exception {
        UIContext context = new UIContext();
        Node preferences = new Node();
        context.viewSettings.bind(preferences);
        TuningPane[] holder = new TuningPane[1];
        JComponent[] parts = new JComponent[2];
        SwingUtilities.invokeAndWait(() -> {
            TuningPane tuning = new TuningPane(context, new Node());
            holder[0] = tuning;
            tuning.getContent();
            JSplitPane split = tuning.getSplitPaneForTests();
            parts[0] = (JComponent) split.getLeftComponent();
            parts[1] = (JComponent) split.getRightComponent();
            split.setSize(1000, 600);
            split.doLayout();
            // as if the user dragged the divider
            split.setDividerLocation(300);
            assertEquals(300, tuning.getMenuWidthForTests());

            context.viewSettings.setMenuSide(ViewSettings.Edge.RIGHT);
            assertSame(parts[1], split.getLeftComponent(), "the work area on the left");
            assertSame(parts[0], split.getRightComponent(), "the menu on the right");
            assertEquals(1.0, split.getResizeWeight(), "a wider window grows the work area");
            assertEquals(1000 - split.getDividerSize() - 300, split.getDividerLocation(), "as wide as before");
            assertEquals(300, tuning.getMenuWidthForTests());
            assertEquals(ViewSettings.Edge.RIGHT, new ViewSettings(preferences).getMenuSide(), "remembered");

            context.viewSettings.resetLayout();
            assertSame(parts[0], split.getLeftComponent());
            assertSame(parts[1], split.getRightComponent());
            assertEquals(0.0, split.getResizeWeight());
            assertEquals(300, split.getDividerLocation());
            assertTrue(preferences.getConfig().isEmpty());
        });
        SwingUtilities.invokeAndWait(() -> holder[0].destroy());
    }

    @Test
    void menuOnTheRightBeforeTheWindowHasAWidth() throws Exception {
        UIContext context = new UIContext();
        Node preferences = new Node();
        context.viewSettings.bind(preferences);
        context.viewSettings.setMenuSide(ViewSettings.Edge.RIGHT);
        TuningPane[] holder = new TuningPane[1];
        SwingUtilities.invokeAndWait(() -> {
            holder[0] = new TuningPane(context, new Node());
            holder[0].getContent();
            holder[0].getSplitPaneForTests().setSize(1000, 600);
        });
        // the resize event arrives after the call that set the size
        SwingUtilities.invokeAndWait(() -> {
            JSplitPane split = holder[0].getSplitPaneForTests();
            assertEquals(1000 - split.getDividerSize() - 360, split.getDividerLocation(), "the default width, on the right");
            holder[0].destroy();
        });
    }

    @Test
    void settingsMenuGoesOnlyLeftOrRight() {
        ViewSettings view = new ViewSettings(new Node());
        assertEquals(ViewSettings.Edge.LEFT, view.getMenuSide());
        assertThrows(IllegalArgumentException.class, () -> view.setMenuSide(ViewSettings.Edge.TOP));
    }
}
