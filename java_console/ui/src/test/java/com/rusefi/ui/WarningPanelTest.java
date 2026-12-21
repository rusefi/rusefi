package com.rusefi.ui;

import com.rusefi.core.MessagesCentral;
import com.rusefi.config.generated.Integration;
import com.rusefi.core.preferences.storage.Node;
import com.opensr5.ini.IniLocator;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class WarningPanelTest {
    @Test
    public void consoleStatusStripShowsAndClearsIniLookupProgress() throws Exception {
        WarningPanel[] warning = new WarningPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            warning[0] = new WarningPanel(new Node());
            warning[0].setIniLookupProgress(new IniLocator.LookupProgress(
                IniLocator.LookupStage.ECU_IMAGE_DOWNLOAD, 75, 100, 0, 1));

            assertTrue(warning[0].isIniProgressVisibleForTests());
            assertEquals("Downloading ECU filesystem image… 75% (75 / 100 bytes)",
                warning[0].getIniProgressLabelForTests().getText());
            assertFalse(warning[0].getIniProgressBarForTests().isIndeterminate());
            assertEquals(75, warning[0].getIniProgressBarForTests().getValue());

            warning[0].setIniLookupProgress(IniLocator.LookupProgress.stage(IniLocator.LookupStage.COMPLETE));
            assertFalse(warning[0].isIniProgressVisibleForTests());
        });
    }

    @Test
    public void criticalBlinkDoesNotMoveStatusControls() throws Exception {
        WarningPanel[] warning = new WarningPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.recordButtonFactory = () -> new JButton("Record");
            warning[0] = new WarningPanel(new Node(), context);
        });
        MessagesCentral.getInstance().postMessage(WarningPanelTest.class,
            Integration.CRITICAL_PREFIX + " bad isr priority at fastAdcStartTrigger expected 30 got 70");
        SwingUtilities.invokeAndWait(() -> {
            WarningPanel status = warning[0];
            JPanel strip = status.getPanel(null);
            JButton clear = findButton(strip, "Clear warning");
            try {
                strip.setSize(1200, 52);
                layoutAll(strip);
                Map<Component, Rectangle> before = controlBounds(strip, status.getWarningLabel());
                JLabel label = status.getWarningLabel();
                Rectangle warningBounds = label.getBounds();
                Dimension preferred = strip.getPreferredSize();
                assertTrue(hasPaintedPixels(label));
                assertEquals(label.getText() + WarningPanel.COPY_HINT, label.getToolTipText());
                status.blinkWarning();
                layoutAll(strip);
                assertEquals(before, controlBounds(strip, label));
                assertEquals(warningBounds, label.getBounds());
                assertEquals(preferred, strip.getPreferredSize());
                assertFalse(hasPaintedPixels(label), "The text and icon disappear during the off phase");
                status.blinkWarning();
                assertTrue(hasPaintedPixels(label));
                assertEquals(SwingConstants.CENTER, label.getHorizontalAlignment());
                assertSame(label, ((BorderLayout) strip.getLayout()).getLayoutComponent(BorderLayout.CENTER));
                status.blinkWarning();
                clear.doClick(0);
                layoutAll(strip);
                assertTrue(hasPaintedPixels(label), "Clear restores the idle message even during the off phase");
                assertEquals(before, controlBounds(strip, label));
            } finally {
                clear.doClick(0);
            }
        });
    }

    private static boolean hasPaintedPixels(JLabel label) {
        BufferedImage image = new BufferedImage(label.getWidth(), label.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics graphics = image.getGraphics();
        try {
            label.paint(graphics);
        } finally {
            graphics.dispose();
        }
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if ((image.getRGB(x, y) >>> 24) != 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Map<Component, Rectangle> controlBounds(Container container, JLabel warning) {
        Map<Component, Rectangle> result = new LinkedHashMap<>();
        for (Component child : container.getComponents()) {
            if (child == warning) {
                continue;
            }
            result.put(child, child.getBounds());
            if (child instanceof Container) {
                result.putAll(controlBounds((Container) child, warning));
            }
        }
        return result;
    }

    @Test
    public void showsIdleTextUntilAWarningArrivesAndClearRestoresIt() throws Exception {
        WarningPanel[] panel = new WarningPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            panel[0] = new WarningPanel(new Node());
            assertEquals(WarningPanel.NO_WARNINGS, panel[0].getWarningLabel().getText());
        });

        // delivered on the EDT
        MessagesCentral.getInstance().postMessage(WarningPanelTest.class, "WARNING: low battery");
        SwingUtilities.invokeAndWait(() -> {
            assertEquals("WARNING: low battery", panel[0].getWarningLabel().getText());
            JButton clear = findButton(panel[0].getPanel(null), "Clear warning");
            assertNotNull(clear);
            assertTrue(clear.isEnabled());
            clear.doClick(0);
            assertEquals(WarningPanel.NO_WARNINGS, panel[0].getWarningLabel().getText());
            assertFalse(clear.isEnabled());
        });
    }

    @Test
    public void clickingAWarningCopiesItAndTheTooltipSaysSo() throws Exception {
        WarningPanel[] panel = new WarningPanel[1];
        java.util.List<String> copied = new java.util.ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            panel[0] = new WarningPanel(new Node());
            panel[0].setClipboardForTests(copied::add);
            JLabel label = panel[0].getWarningLabel();
            click(label);
            assertTrue(copied.isEmpty(), "the idle text is not a warning");
            assertNull(label.getToolTipText());
        });

        MessagesCentral.getInstance().postMessage(WarningPanelTest.class, "WARNING: low battery");
        SwingUtilities.invokeAndWait(() -> {
            JLabel label = panel[0].getWarningLabel();
            assertEquals("WARNING: low battery" + WarningPanel.COPY_HINT, label.getToolTipText());
            assertEquals(Cursor.HAND_CURSOR, label.getCursor().getType());
            click(label);
            assertEquals(java.util.Collections.singletonList("WARNING: low battery"), copied);

            findButton(panel[0].getPanel(null), "Clear warning").doClick(0);
            click(label);
            assertEquals(1, copied.size(), "nothing to copy after Clear warning");
            assertNull(label.getToolTipText());
            assertEquals(Cursor.DEFAULT_CURSOR, label.getCursor().getType());
        });
    }

    private static void click(JLabel label) {
        java.awt.event.MouseEvent event = new java.awt.event.MouseEvent(label, java.awt.event.MouseEvent.MOUSE_CLICKED,
            System.currentTimeMillis(), 0, 1, 1, 1, false, java.awt.event.MouseEvent.BUTTON1);
        for (java.awt.event.MouseListener listener : label.getMouseListeners()) {
            listener.mouseClicked(event);
        }
    }

    /**
     * Only data logging is a logging control here: no always-on "writing logs" line, which read as a
     * recording light, and no on-screen buffer size, which belongs to the Messages tab.
     */
    @Test
    public void statusStripHasNoTextLogControls() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            UIContext uiContext = new UIContext();
            uiContext.recordButtonFactory = () -> new JButton("Record");
            JPanel strip = new WarningPanel(new Node(), uiContext).getPanel(null);
            for (Component component : com.rusefi.ui.util.UiUtils.getAllComponents(strip)) {
                if (component instanceof JLabel) {
                    String text = String.valueOf(((JLabel) component).getText());
                    assertFalse(text.startsWith("Writing logs"), text);
                    assertNotEquals(LogSizeControl.CAPTION, text);
                }
                assertFalse(component instanceof JTextField, "no buffer size field");
            }
            assertNotNull(findButton(strip, "Clear warning"));
            assertNotNull(findButton(strip, "Record"));
        });
    }

    /** The console's logging button sits at the right end of the strip, after the warnings. */
    @Test
    public void recordButtonFromTheConsoleSitsAtTheRight() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            UIContext uiContext = new UIContext();
            uiContext.recordButtonFactory = () -> new JButton("Record");
            JPanel strip = new WarningPanel(new Node(), uiContext).getPanel(null);
            JButton record = findButton(strip, "Record");
            assertNotNull(record);
            JButton clear = findButton(strip, "Clear warning");
            strip.setSize(1200, 50);
            layoutAll(strip);
            int recordX = javax.swing.SwingUtilities.convertPoint(record, 0, 0, strip).x;
            int clearX = javax.swing.SwingUtilities.convertPoint(clear, 0, 0, strip).x;
            assertTrue(recordX > 1000, "right end: " + recordX);
            assertTrue(recordX > clearX);

            assertNull(findButton(new WarningPanel(new Node()).getPanel(null), "Record"), "no console, no button");
            // [tag:ram_write_mode] Auto / Manual is on the tune toolbar, next to Write, not here
            assertFalse(hasToggle(strip), "no ECU RAM write switch in the status strip");
        });
    }

    private static boolean hasToggle(java.awt.Container container) {
        for (java.awt.Component child : container.getComponents()) {
            if (child instanceof JToggleButton
                || child instanceof java.awt.Container && hasToggle((java.awt.Container) child)) {
                return true;
            }
        }
        return false;
    }

    private static void layoutAll(java.awt.Container container) {
        container.doLayout();
        for (java.awt.Component child : container.getComponents()) {
            if (child instanceof java.awt.Container) {
                layoutAll((java.awt.Container) child);
            }
        }
    }

    private static JButton findButton(java.awt.Container container, String text) {
        for (java.awt.Component child : container.getComponents()) {
            if (child instanceof JButton && text.equals(((JButton) child).getText())) {
                return (JButton) child;
            }
            if (child instanceof java.awt.Container) {
                JButton found = findButton((java.awt.Container) child, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
