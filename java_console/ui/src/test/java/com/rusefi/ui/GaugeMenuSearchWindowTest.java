package com.rusefi.ui;

import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.IniFileMetaInfoImpl;
import com.opensr5.ini.RawIniFile;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.basic.UiHelper;
import com.rusefi.ui.util.UiUtils;
import com.rusefi.ui.widgets.JPanelWithListener;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.InputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** Native input coverage: setting JTextField text directly bypasses popup focus handling. */
class GaugeMenuSearchWindowTest {
    @Test
    void rightClickGaugeMenuSearchAcceptsMouseClickAndTyping() throws Throwable {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Requires a desktop for native mouse and keyboard input");
        Robot robot = new Robot();
        robot.setAutoDelay(40);
        IniFileModel ini;
        try (InputStream input = getClass().getResourceAsStream("/january.ini")) {
            assertNotNull(input);
            RawIniFile raw = IniFileReaderUtil.read(input, "/january.ini");
            ini = IniFileReaderUtil.readIniFile(raw, "/january.ini", new IniFileMetaInfoImpl(raw));
        }
        JFrame[] frame = new JFrame[1];
        GaugesPanel[] panel = new GaugesPanel[1];
        boolean decorated = JFrame.isDefaultLookAndFeelDecorated();
        boolean dialogDecorated = JDialog.isDefaultLookAndFeelDecorated();
        JPanelWithListener[] gauge = new JPanelWithListener[1];
        JTextField[] search = new JTextField[1];
        JPopupMenu[] popup = new JPopupMenu[1];
        CountDownLatch typed = new CountDownLatch(1);
        KeyEventDispatcher keyDelivery = event -> {
            if (event.getID() == KeyEvent.KEY_RELEASED && event.getKeyCode() == KeyEvent.VK_M) {
                typed.countDown();
            }
            return false;
        };
        KeyboardFocusManager focusManager = KeyboardFocusManager.getCurrentKeyboardFocusManager();
        LookAndFeel previous = UIManager.getLookAndFeel();
        try {
            SwingUtilities.invokeAndWait(() -> {
                UiHelper.configureLaf(false);
                UIContext context = new UIContext();
                context.iniFileState.setIniFileModelForTest(ini);
                Node config = new Node();
                config.setProperty("gauges_rows", 1);
                config.setProperty("gauges_cols", 1);
                panel[0] = new GaugesPanel(context, config);
                gauge[0] = panel[0].getGridElementForTests(0).getContent();
                frame[0] = new JFrame("Gauge menu search reproduction");
                frame[0].setAlwaysOnTop(true);
                frame[0].add(panel[0].getContent());
                frame[0].setBounds(100, 100, 900, 650);
                frame[0].setVisible(true);
                frame[0].toFront();
            });
            awaitOnEdt(() -> frame[0].isFocused(), "Test window receives native focus");
            Point[] point = new Point[1];
            SwingUtilities.invokeAndWait(() -> {
                point[0] = gauge[0].getLocationOnScreen();
                point[0].translate(gauge[0].getWidth() / 2, gauge[0].getHeight() / 2);
            });
            // Registered before the menu opens so it runs ahead of the menu's own key forwarding.
            focusManager.addKeyEventDispatcher(keyDelivery);
            click(robot, point[0], InputEvent.BUTTON3_DOWN_MASK);
            awaitOnEdt(() -> {
                MenuElement[] path = MenuSelectionManager.defaultManager().getSelectedPath();
                for (MenuElement element : path) {
                    if (element instanceof JPopupMenu) {
                        popup[0] = (JPopupMenu) element;
                        return popup[0].isShowing();
                    }
                }
                return false;
            }, "Right-click opens the gauge menu");
            SwingUtilities.invokeAndWait(() -> {
                search[0] = (JTextField) UiUtils.getAllComponents(popup[0]).stream()
                    .filter(component -> component instanceof JTextField).findFirst().orElseThrow(AssertionError::new);
                assertEquals("Group or gauge name", search[0].getClientProperty("JTextField.placeholderText"));
                point[0] = search[0].getLocationOnScreen();
                point[0].translate(search[0].getWidth() / 2, search[0].getHeight() / 2);
            });
            click(robot, point[0], InputEvent.BUTTON1_DOWN_MASK);
            robot.keyPress(KeyEvent.VK_R);
            robot.keyRelease(KeyEvent.VK_R);
            robot.keyPress(KeyEvent.VK_P);
            robot.keyRelease(KeyEvent.VK_P);
            robot.keyPress(KeyEvent.VK_M);
            robot.keyRelease(KeyEvent.VK_M);
            assertTrue(typed.await(3, TimeUnit.SECONDS), "Native keyboard input is delivered to Java");
            robot.waitForIdle();
            awaitOnEdt(() -> "rpm".equals(search[0].getText()), "The clicked search field receives the typed query");
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(search[0].getCaret().isVisible(), "The search shows its caret as filtering resizes the popup");
                assertTrue(popup[0].isShowing(), "Clicking and typing keep the gauge menu open");
                int matches = 0;
                for (Component component : popup[0].getComponents()) {
                    if (component instanceof JMenuItem && !(component instanceof JMenu) && component.isVisible()) {
                        String label = ((JMenuItem) component).getText();
                        assertTrue(label.contains(" / ") && label.toLowerCase(java.util.Locale.ROOT).contains("rpm"),
                            "Typing shows matching Group / Gauge results: " + label);
                        matches++;
                    }
                }
                assertTrue(matches > 0, "The native query filters the gauge catalog");
            });
        } finally {
            focusManager.removeKeyEventDispatcher(keyDelivery);
            SwingUtilities.invokeAndWait(() -> {
                MenuSelectionManager.defaultManager().clearSelectedPath();
                if (panel[0] != null) {
                    panel[0].destroy();
                }
                if (frame[0] != null) {
                    frame[0].dispose();
                }
                try {
                    UiHelper.unregisterThemeForUnitTest();
                    JFrame.setDefaultLookAndFeelDecorated(decorated);
                    JDialog.setDefaultLookAndFeelDecorated(dialogDecorated);
                    UIManager.setLookAndFeel(previous);
                } catch (UnsupportedLookAndFeelException e) {
                    throw new AssertionError(e);
                }
            });
        }
    }

    private static void click(Robot robot, Point point, int button) {
        robot.mouseMove(point.x, point.y);
        robot.mousePress(button);
        robot.mouseRelease(button);
        robot.waitForIdle();
    }

    private static void awaitOnEdt(BooleanSupplier condition, String message) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        boolean[] ready = {false};
        do {
            SwingUtilities.invokeAndWait(() -> ready[0] = condition.getAsBoolean());
            if (ready[0]) {
                return;
            }
            Thread.sleep(20);
        } while (System.nanoTime() < deadline);
        fail(message);
    }
}
