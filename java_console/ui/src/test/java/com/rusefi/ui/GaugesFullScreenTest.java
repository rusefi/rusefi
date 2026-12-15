package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;

import static org.junit.jupiter.api.Assertions.*;

/** [tag:gauges_full_screen] The Gauges tab's gauges on a whole screen, and back. */
class GaugesFullScreenTest {
    private static GaugesPanel panel() {
        Node config = new Node();
        config.setProperty("gauges_rows", 1);
        config.setProperty("gauges_cols", 2);
        return new GaugesPanel(new UIContext(), config);
    }

    @Test
    void gaugesFillTheScreenAndComeBackToTheTab() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GaugesPanel p = panel();
            JComponent gauges = p.getGaugeAreaForTests();
            assertTrue(SwingUtilities.isDescendingFrom(gauges, p.getLayoutAreaForTests()));

            p.getFullScreenButtonForTests().doClick(0);
            GaugesFullScreen full = p.getFullScreenForTests();
            assertNotNull(full);
            assertTrue(SwingUtilities.isDescendingFrom(gauges, full.getStageForTests()), "only the gauges move");
            assertFalse(SwingUtilities.isDescendingFrom(gauges, p.getLayoutAreaForTests()));
            assertTrue(hasLabel(p.getLayoutAreaForTests(), GaugesPanel.FULL_SCREEN_NOTICE),
                "the tab says where the gauges are");
            assertFalse(p.getFullScreenButtonForTests().isEnabled());
            p.setActive(false);
            assertTrue(p.isPollingGaugesForTests(), "full screen keeps polling");

            // the touch-friendly way out
            full.getExitButtonForTests().doClick(0);
            assertNull(p.getFullScreenForTests());
            assertSame(p.getLayoutAreaForTests(), gauges.getParent(), "back on the tab");
            assertFalse(hasLabel(p.getLayoutAreaForTests(), GaugesPanel.FULL_SCREEN_NOTICE));
            assertTrue(p.getFullScreenButtonForTests().isEnabled());
            assertFalse(p.isPollingGaugesForTests(), "back on a hidden tab: no polling");
        });
    }

    @Test
    void f11GoesInAndOutAndEscLeaves() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GaugesPanel p = panel();
            JComponent gauges = p.getGaugeAreaForTests();
            Action toggle = toggle(gauges);

            toggle.actionPerformed(new ActionEvent(gauges, ActionEvent.ACTION_PERFORMED, null));
            assertNotNull(p.getFullScreenForTests(), "F11 enters");
            toggle.actionPerformed(new ActionEvent(gauges, ActionEvent.ACTION_PERFORMED, null));
            assertNull(p.getFullScreenForTests(), "F11 again leaves, as the gauges' own binding wins in full screen");

            p.enterFullScreen();
            GaugesFullScreen full = p.getFullScreenForTests();
            assertNotNull(full.getKeysForTests().get(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0)));
            full.getLeaveActionForTests().actionPerformed(
                new ActionEvent(full.getStageForTests(), ActionEvent.ACTION_PERFORMED, null));
            assertNull(p.getFullScreenForTests(), "Esc leaves");
            assertSame(p.getLayoutAreaForTests(), gauges.getParent());
        });
    }

    @Test
    void theExitButtonShowsOnEntryAndHidesAfterAWhile() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GaugesPanel p = panel();
            p.enterFullScreen();
            GaugesFullScreen full = p.getFullScreenForTests();
            JButton exit = full.getExitButtonForTests();
            assertTrue(exit.isVisible(), "shown on entry: a tablet may have no keyboard");
            assertTrue(exit.getPreferredSize().height >= 44, "a touch target");
            assertEquals(GaugesFullScreen.EXIT, exit.getText());
            Timer hide = full.getHideTimerForTests();
            assertTrue(hide.isRunning());
            assertEquals(GaugesFullScreen.EXIT_SHOWN_MS, hide.getInitialDelay());
            assertFalse(hide.isRepeats());

            // what the timer does when it fires, then a touch brings it back
            for (java.awt.event.ActionListener listener : hide.getActionListeners()) {
                listener.actionPerformed(new ActionEvent(hide, ActionEvent.ACTION_PERFORMED, null));
            }
            assertFalse(exit.isVisible());
            full.showExit();
            assertTrue(exit.isVisible());
            assertTrue(hide.isRunning());

            p.exitFullScreen();
            assertFalse(hide.isRunning(), "nothing left running");
        });
    }

    @Test
    void theExitButtonFloatsInTheTopRightCornerOverTheGauges() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            GaugesPanel p = panel();
            p.enterFullScreen();
            GaugesFullScreen full = p.getFullScreenForTests();
            JComponent stage = full.getStageForTests();
            stage.setSize(1280, 800);
            stage.doLayout();
            assertEquals(new Rectangle(0, 0, 1280, 800), p.getGaugeAreaForTests().getBounds(), "gauges fill the screen");
            Rectangle exit = full.getExitButtonForTests().getBounds();
            assertTrue(exit.x + exit.width < 1280 && exit.x + exit.width > 1200, "right edge: " + exit);
            assertTrue(exit.y > 0 && exit.y < 40, "top: " + exit);
            p.exitFullScreen();
        });
    }

    private static Action toggle(JComponent gauges) {
        Object key = gauges.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
            .get(KeyStroke.getKeyStroke(KeyEvent.VK_F11, 0));
        assertNotNull(key, "F11 is bound wherever the gauges are");
        return gauges.getActionMap().get(key);
    }

    private static boolean hasLabel(Container container, String text) {
        for (Component child : container.getComponents()) {
            if (child instanceof JLabel && text.equals(((JLabel) child).getText())) {
                return true;
            }
            if (child instanceof Container && hasLabel((Container) child, text)) {
                return true;
            }
        }
        return false;
    }
}
