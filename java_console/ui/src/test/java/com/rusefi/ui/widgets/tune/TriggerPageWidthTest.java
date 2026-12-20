package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileMetaInfoImpl;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:row_short_of_room] [tag:trigger_wheel_panel] The real Trigger page in wide, medium and
 * narrow windows: two panels, each with its wheel on top, share the width and neither is cut off.
 */
class TriggerPageWidthTest {
    private static final String[] PANELS = {"Primary Trigger", "Cam Inputs"};

    @Test
    void wideWindowSharesTheWidthBetweenTheTwoPanels() throws Throwable {
        IniFileModel ini = realIni();
        SwingUtilities.invokeAndWait(() -> {
            Page page = new Page(ini, 2400);
            for (String name : PANELS) {
                Component panel = page.panel(name);
                assertTrue(panel.getWidth() > panel.getPreferredSize().width, name + " takes part of the spare width");
                Component wheel = page.find(panel, CalibrationDialogWidget.TRIGGER_WHEEL);
                assertNotNull(wheel, name + " shows its wheel");
                assertTrue(wheel.getHeight() >= CalibrationDialogWidget.WHEEL_HEIGHT, name + "'s wheel keeps its height");
            }
            page.assertAllInView();
            page.assertWheelsOnTop();
        });
    }

    @Test
    void mediumWindowFitsBothPanelsWithTheirRowsWhole() throws Throwable {
        IniFileModel ini = realIni();
        SwingUtilities.invokeAndWait(() -> {
            Page page = new Page(ini, 1100);
            assertFalse(page.scroll.getHorizontalScrollBar().isVisible(), "everything fits");
            page.assertAllInView();
            page.assertWheelsOnTop();
            page.assertNoFlatEditor(page.widget.getContentPane());
        });
    }

    @Test
    void narrowWindowNarrowsBothPanelsInsteadOfCuttingOneOff() throws Throwable {
        IniFileModel ini = realIni();
        SwingUtilities.invokeAndWait(() -> {
            Page page = new Page(ini, 600);
            assertFalse(page.scroll.getHorizontalScrollBar().isVisible(), "no sideways scrolling");
            page.assertAllInView();
        });
    }

    private static final class Page {
        final CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        final JScrollPane scroll;

        Page(IniFileModel ini, int width) {
            widget.update("triggerConfiguration", ini, ConfigurationImageTestHelper.newLittleEndian(new byte[40000]));
            scroll = new JScrollPane(widget.getViewportPane());
            PanelDividerTest.layout(scroll, width, 800);
        }

        Component panel(String name) {
            Component found = find(widget.getContentPane(), name);
            assertNotNull(found, name);
            return found;
        }

        Rectangle onPage(Component c) {
            return SwingUtilities.convertRectangle(c.getParent(), c.getBounds(), widget.getViewportPane());
        }

        void assertAllInView() {
            int previousRight = 0;
            for (String name : PANELS) {
                Rectangle r = onPage(panel(name));
                assertTrue(r.x >= previousRight, name + " comes after the panel before it");
                previousRight = r.x + r.width;
            }
            assertTrue(previousRight <= widget.getViewportPane().getWidth(), "the last panel is not cut off");
        }

        void assertWheelsOnTop() {
            for (String name : PANELS) {
                Rectangle wheel = onPage(find((Container) panel(name), CalibrationDialogWidget.TRIGGER_WHEEL));
                Rectangle panel = onPage(panel(name));
                assertTrue(wheel.y < panel.y + 60, name + ": the wheel is right under the header");
                assertTrue(wheel.x >= panel.x && wheel.x + wheel.width <= panel.x + panel.width,
                    name + ": the wheel is inside the panel");
            }
        }

        void assertNoFlatEditor(Container c) {
            for (Component child : c.getComponents()) {
                if (!child.isVisible()) {
                    // a hidden row, such as the cam twin of the crank sensor row, gets no room at all
                    continue;
                }
                if (child instanceof JComboBox || child instanceof JTextField) {
                    assertTrue(child.getHeight() >= 20, "a wrapped row keeps its editor's height: " + child);
                }
                if (child instanceof Container) {
                    assertNoFlatEditor((Container) child);
                }
            }
        }

        Component find(Component c, String name) {
            if (!(c instanceof Container)) {
                return null;
            }
            for (Component child : ((Container) c).getComponents()) {
                if (name.equals(child.getName())) {
                    return child;
                }
                Component found = find(child, name);
                if (found != null) {
                    return found;
                }
            }
            return null;
        }
    }

    private static IniFileModel realIni() throws Throwable {
        try (InputStream input = TriggerPageWidthTest.class.getResourceAsStream("/26october.ini")) {
            RawIniFile raw = IniFileReaderUtil.read(input, "26october.ini");
            return IniFileReaderUtil.readIniFile(raw, "26october.ini", new IniFileMetaInfoImpl(raw));
        }
    }
}
