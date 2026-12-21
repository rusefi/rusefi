package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.AxisModel;
import com.opensr5.ini.CurveModel;
import com.opensr5.ini.DialogModel;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.PanelModel;
import com.opensr5.ini.TableModel;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.EnumIniField;
import com.rusefi.config.FieldType;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.util.SwingUtil;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentEvent;
import java.awt.event.ComponentListener;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** [tag:panel_dividers] Dividers between panels side by side and between stacked tables. */
class PanelDividerTest {
    private static final int ROWS = 8;
    private static final int T = PanelDivider.THICKNESS;

    @Test
    void rowKeepsSettingsAtTheirWidthAndGivesTheRestToTheTable() {
        JPanel row = row(fixed(200, 50), grower(100, 50));
        row.setSize(1000, 400);
        row.doLayout();

        Component settings = row.getComponent(0);
        Component table = row.getComponent(2);
        assertEquals(200, settings.getWidth());
        assertEquals(T, row.getComponent(1).getWidth());
        assertEquals(1000 - 200 - T, table.getWidth());
        assertEquals(400, settings.getHeight(), "panels side by side are as tall as the row");
    }

    /** [tag:row_short_of_room] Short of room, the table narrows to its minimum before the settings do. */
    @Test
    void shortRowNarrowsTheTableBeforeTheSettings() {
        JPanel table = grower(600, 50);
        table.setMinimumSize(new Dimension(400, 10));
        JPanel settings = fixed(500, 50);
        settings.setMinimumSize(new Dimension(300, 10));
        JPanel row = row(settings, table);
        row.setSize(800 + T, 400);
        row.doLayout();
        assertEquals(400, table.getWidth(), "the table gives up its spare width first");
        assertEquals(400, settings.getWidth(), "then the settings");
        assertEquals(800 + T, table.getX() + table.getWidth());
    }

    /**
     * [tag:row_short_of_room] A VE blend page in a window narrower than the table's and the
     * settings' minimums together: both narrow further, nothing goes past the right edge.
     */
    @Test
    void rowNarrowerThanItsMinimumsKeepsEveryPanelInView() {
        JPanel table = grower(1019, 50);
        table.setMinimumSize(new Dimension(827, 10));
        JPanel settings = grower(629, 50);
        settings.setMinimumSize(new Dimension(575, 10));
        JPanel row = row(table, settings);
        row.setSize(1300, 400);
        row.doLayout();
        assertEquals(1300, settings.getX() + settings.getWidth(), "the last panel ends at the edge");
        assertTrue(table.getWidth() < 827 && settings.getWidth() < 575, "both gave up some of their minimum");
    }

    @Test
    void draggingWidensTheSettingsAndTheTableKeepsTheRest() {
        JPanel row = row(fixed(200, 50), grower(100, 50));
        row.setSize(1000, 400);
        row.doLayout();
        PanelDivider divider = (PanelDivider) row.getComponent(1);

        divider.moveBy(100);
        row.doLayout();
        assertEquals(300, row.getComponent(0).getWidth());
        assertEquals(1000 - 300 - T, row.getComponent(2).getWidth());

        row.setSize(1400, 400);
        row.doLayout();
        assertEquals(300, row.getComponent(0).getWidth(), "the dragged width stays");
        assertEquals(1400 - 300 - T, row.getComponent(2).getWidth(), "the table takes a wider window");
    }

    @Test
    void aPanelIsNeverDraggedBelowItsMinimum() {
        JPanel row = row(fixed(200, 50), grower(100, 50));
        row.setSize(1000, 400);
        row.doLayout();

        ((PanelDivider) row.getComponent(1)).moveBy(-5000);
        row.doLayout();
        assertEquals(PanelDivider.MIN_PANEL, row.getComponent(0).getWidth());

        ((PanelDivider) row.getComponent(1)).moveBy(5000);
        row.doLayout();
        assertEquals(PanelDivider.MIN_PANEL, row.getComponent(2).getWidth());
    }

    @Test
    void twoTablesKeepTheirSharesWhenTheWindowChanges() {
        JPanel row = row(grower(100, 50), grower(100, 50));
        row.setSize(1000 + T, 400);
        row.doLayout();
        assertEquals(500, row.getComponent(0).getWidth(), "even shares to start with");

        ((PanelDivider) row.getComponent(1)).moveBy(250);
        row.doLayout();
        assertEquals(750, row.getComponent(0).getWidth());
        assertEquals(250, row.getComponent(2).getWidth());

        row.setSize(2000 + T, 400);
        row.doLayout();
        assertEquals(1500, row.getComponent(0).getWidth(), "three quarters of a wider window");
        assertEquals(500, row.getComponent(2).getWidth());
    }

    @Test
    void doubleClickGivesBackTheNaturalSizes() {
        JPanel row = row(fixed(200, 50), grower(100, 50));
        row.setSize(1000, 400);
        row.doLayout();
        PanelDivider divider = (PanelDivider) row.getComponent(1);
        divider.moveBy(150);
        divider.reset();
        row.doLayout();
        assertEquals(200, row.getComponent(0).getWidth());
    }

    @Test
    void arrowKeysMoveAFocusedDivider() {
        JPanel row = row(fixed(200, 50), grower(100, 50));
        row.setSize(1000, 400);
        row.doLayout();
        PanelDivider divider = (PanelDivider) row.getComponent(1);
        Action right = divider.getActionMap().get(
            divider.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, 0)));
        right.actionPerformed(null);
        row.doLayout();
        assertEquals(200 + PanelDivider.KEY_STEP, row.getComponent(0).getWidth());
        assertNull(divider.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0)),
            "up and down are for dividers between stacked panels");
    }

    @Test
    void aHiddenPanelLeavesNoDividerBehind() {
        JPanel row = row(fixed(200, 50), grower(100, 50), grower(100, 50));
        row.getComponent(2).setVisible(false);
        row.setSize(1000, 400);
        row.doLayout();

        assertTrue(((PanelDivider) row.getComponent(1)).isActive(), "the settings and the last table still meet");
        assertFalse(((PanelDivider) row.getComponent(3)).isActive());
        assertEquals(0, row.getComponent(3).getWidth());
        assertEquals(1000 - 200 - T, row.getComponent(4).getWidth());

        ((PanelDivider) row.getComponent(1)).moveBy(100);
        row.doLayout();
        assertEquals(300, row.getComponent(0).getWidth(), "the divider still works past the hidden table");
    }

    @Test
    void stackedTablesShareTheHeightAsDragged() {
        JPanel column = new JPanel();
        column.setLayout(new FillHeight.Column(column));
        column.add(fixed(100, 40));
        column.add(grower(100, 50));
        column.add(grower(100, 50));
        FillHeight.mark(column);
        FillHeight.installDividers(column);
        assertEquals(4, column.getComponentCount(), "one divider, between the two tables only");
        assertInstanceOf(PanelDivider.class, column.getComponent(2));

        column.setSize(400, 40 + 600 + T);
        column.doLayout();
        assertEquals(40, column.getComponent(0).getHeight(), "settings keep their height");
        assertEquals(300, column.getComponent(1).getHeight());
        assertEquals(300, column.getComponent(3).getHeight());

        ((PanelDivider) column.getComponent(2)).moveBy(-100);
        column.doLayout();
        assertEquals(200, column.getComponent(1).getHeight());
        assertEquals(400, column.getComponent(3).getHeight());
        assertEquals(40 + 200 + T, column.getComponent(3).getY());
    }

    @Test
    void xAxisPageGetsADividerBetweenSettingsAndTable() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page("xAxis", "settings", null, "table1", null);
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, 1200, 800);

            PanelDivider divider = find(widget.getContentPane(), PanelDivider.class);
            assertNotNull(divider);
            assertTrue(divider.isBetweenColumns());
            Container row = divider.getParent();
            assertInstanceOf(FillHeight.Row.class, row.getLayout());
            Component settings = find(widget.getContentPane(), "Settings");
            assertEquals(settings.getPreferredSize().width, settings.getWidth());
            Component table = row.getComponent(2);
            assertEquals(row.getWidth() - settings.getWidth() - T, table.getWidth(), "the table takes the rest");
        });
    }

    @Test
    void borderPageSidesBecomeOneRow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page("border", "settings", "West", "table1", "East");
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, 1200, 800);

            PanelDivider divider = find(widget.getContentPane(), PanelDivider.class);
            assertNotNull(divider);
            Container row = divider.getParent();
            assertSame(find(widget.getContentPane(), "Settings"), row.getComponent(0), "west stays on the left");
            assertTrue(FillHeight.grows(row.getComponent(2)), "east stays on the right");
        });
    }

    @Test
    void settingsAboveATableGetNoDivider() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page(null, "settings", null, "table1", null);
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, 1200, 800);
            assertNull(find(widget.getContentPane(), PanelDivider.class),
                "settings keep their height, so there is nothing to trade");
        });
    }

    @Test
    void settingsOnlyPageGetsNoDivider() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page("xAxis", "settings", null, "settings2", null);
            assertNull(find(widget.getContentPane(), PanelDivider.class));
        });
    }

    @Test
    void stackedCurvesInAPageGetADividerBetweenThem() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page(null, "curve1", null, "curve2", null);
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, 1200, 900);
            PanelDivider divider = find(widget.getContentPane(), PanelDivider.class);
            assertNotNull(divider);
            assertFalse(divider.isBetweenColumns());
            assertTrue(divider.isActive());
        });
    }

    private static JPanel row(Component... children) {
        JPanel row = new JPanel();
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
        for (Component child : children) {
            row.add(child);
        }
        FillHeight.mark(row);
        FillHeight.installDividers(row);
        return row;
    }

    private static JPanel fixed(int width, int height) {
        JPanel panel = new JPanel();
        panel.setPreferredSize(new Dimension(width, height));
        panel.setMinimumSize(new Dimension(10, 10));
        return panel;
    }

    private static JPanel grower(int width, int height) {
        JPanel panel = fixed(width, height);
        FillHeight.mark(panel);
        return panel;
    }

    static CalibrationDialogWidget page(String layout, String first, String firstPlacement,
                                        String second, String secondPlacement) {
        return page(new com.rusefi.core.preferences.storage.Node(), layout, first, firstPlacement, second, secondPlacement);
    }

    /** A page "page" with two panels; {@code settings} is where the console keeps its Tuning options. */
    static CalibrationDialogWidget page(com.rusefi.core.preferences.storage.Node settings, String layout,
                                        String first, String firstPlacement, String second, String secondPlacement) {
        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext(), settings);
        widget.update(dialog(layout, first, firstPlacement, second, secondPlacement), ini(), image());
        return widget;
    }

    static DialogModel dialog(String layout, String first, String firstPlacement, String second, String secondPlacement) {
        List<PanelModel> panels = new ArrayList<>();
        panels.add(new PanelModel(first, firstPlacement, null, null));
        panels.add(new PanelModel(second, secondPlacement, null, null));
        return new DialogModel("page", "Page", Collections.emptyList(),
            Collections.emptyList(), panels, (String) null, layout);
    }

    static IniFileModel ini() {
        IniFileModel ini = mock(IniFileModel.class);
        Map<String, DialogModel> dialogs = new HashMap<>();
        dialogs.put("settings", new DialogModel("settings", "Settings",
            Collections.singletonList(new DialogModel.Field("mode", "Mode")), Collections.emptyList()));
        dialogs.put("settings2", new DialogModel("settings2", "More settings",
            Collections.singletonList(new DialogModel.Field("mode", "Mode")), Collections.emptyList()));
        when(ini.getDialogs()).thenReturn(dialogs);
        Map<String, CurveModel> curves = new HashMap<>();
        for (String name : Arrays.asList("curve1", "curve2")) {
            curves.put(name, new CurveModel(name, name, "X", "Y",
                new AxisModel(0, 8000, 8), new AxisModel(0, 100, 8), "xBins", "yBins"));
        }
        when(ini.getCurves()).thenReturn(curves);
        TableModel table = new TableModel("table1", "map1", "Timing",
            null, "X", "Y", "xBins", null, false, "yBins", null, false, "zBins",
            null, null, null, null);
        when(ini.getTables()).thenReturn(Collections.singletonMap("table1", table));
        when(ini.getTable("table1")).thenReturn(table);
        when(ini.findIniField("zBins")).thenReturn(Optional.of(
            new ArrayIniField("zBins", 0, FieldType.FLOAT, ROWS, ROWS, "deg", 1, "0", "100", "1")));
        when(ini.findIniField("xBins")).thenReturn(Optional.of(
            new ArrayIniField("xBins", 4 * ROWS * ROWS, FieldType.FLOAT, ROWS, 1, "rpm", 1, "0", "8000", "0")));
        when(ini.findIniField("yBins")).thenReturn(Optional.of(
            new ArrayIniField("yBins", 4 * ROWS * ROWS + 4 * ROWS, FieldType.FLOAT, ROWS, 1, "kPa", 1, "0", "100", "0")));
        Map<Integer, String> options = new HashMap<>();
        options.put(0, "Off");
        options.put(1, "On");
        when(ini.findIniField("mode")).thenReturn(Optional.of(new EnumIniField("mode", 4 * ROWS * ROWS + 8 * ROWS,
            FieldType.INT8, new EnumIniField.EnumKeyValueMap(options), 0, 0)));
        return ini;
    }

    static ConfigurationImage image() {
        return ConfigurationImageTestHelper.newLittleEndian(new byte[4 * ROWS * ROWS + 8 * ROWS + 4]);
    }

    /** Lays out top-down by hand (off screen, validate() does nothing) and delivers the resize events. */
    static void layout(JScrollPane scroll, int width, int height) {
        scroll.setSize(width, height);
        for (int pass = 0; pass < 3; pass++) {
            SwingUtil.invalidateTree(scroll);
            doLayoutTree(scroll);
            resizeViewports(scroll);
        }
    }

    private static void doLayoutTree(Container container) {
        container.doLayout();
        for (Component component : container.getComponents()) {
            if (component instanceof Container) {
                doLayoutTree((Container) component);
            }
        }
    }

    private static void resizeViewports(Container container) {
        for (Component component : container.getComponents()) {
            if (component instanceof JViewport) {
                for (ComponentListener listener : component.getComponentListeners()) {
                    listener.componentResized(new ComponentEvent(component, ComponentEvent.COMPONENT_RESIZED));
                }
            }
            if (component instanceof Container) {
                resizeViewports((Container) component);
            }
        }
    }

    static <T> T find(Container container, Class<T> type) {
        for (Component component : container.getComponents()) {
            if (type.isInstance(component)) {
                return type.cast(component);
            }
            if (component instanceof Container) {
                T found = find((Container) component, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    static Component find(Container container, String name) {
        for (Component component : container.getComponents()) {
            if (name.equals(component.getName())) {
                return component;
            }
            if (component instanceof Container) {
                Component found = find((Container) component, name);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
