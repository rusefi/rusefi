package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.DialogModel;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.PanelModel;
import com.opensr5.ini.TableModel;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.EnumIniField;
import com.rusefi.config.FieldType;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.util.SwingUtil;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentEvent;
import java.awt.event.ComponentListener;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** [tag:page_fills_window] Tables and curves take a tall window's height; settings keep theirs. */
class PageFillsWindowTest {
    private static final int ROWS = 8;
    /** DialogViewport's margin around the card. */
    private static final int MARGIN = 8;

    @Test
    void tablePageFillsATallWindowAndItsRowsStretch() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
            widget.update("table1", tableIni(Collections.emptyMap()), image());
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, 1000, 900);

            Component card = widget.getViewportPane().getComponent(0);
            assertEquals(scroll.getViewport().getExtentSize().height - 2 * MARGIN, card.getHeight(),
                "the card reaches the bottom of the window");
            JTable table = find(widget.getContentPane(), JTable.class);
            int natural = new JTable().getRowHeight();
            assertTrue(table.getRowHeight() > natural, "rows share the spare height: " + table.getRowHeight());
            assertTrue(table.getRowHeight() <= TuningTableView.MAX_ROW_STRETCH * natural);
        });
    }

    @Test
    void shortWindowKeepsNaturalRowsAndScrolls() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
            widget.update("table1", tableIni(Collections.emptyMap()), image());
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, 1000, 120);

            Component card = widget.getViewportPane().getComponent(0);
            assertEquals(card.getPreferredSize().height, card.getHeight(), "a short window scrolls the card");
            assertEquals(new JTable().getRowHeight(), find(widget.getContentPane(), JTable.class).getRowHeight());
        });
    }

    @Test
    void shrinkingTheWindowAgainShrinksTheRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
            widget.update("table1", tableIni(Collections.emptyMap()), image());
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, 1000, 900);
            layout(scroll, 1000, 120);

            assertEquals(new JTable().getRowHeight(), find(widget.getContentPane(), JTable.class).getRowHeight(),
                "stretched rows must not keep the page tall");
        });
    }

    @Test
    void settingsBesideATableKeepTheirNaturalHeight() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<PanelModel> panels = new ArrayList<>();
            panels.add(new PanelModel("settings", null, null, null));
            panels.add(new PanelModel("table1", null, null, null));
            DialogModel page = new DialogModel("page", "Page", Collections.emptyList(),
                Collections.emptyList(), panels, (String) null, (String) null);
            Map<String, DialogModel> dialogs = new HashMap<>();
            dialogs.put("settings", new DialogModel("settings", "Settings",
                Collections.singletonList(new DialogModel.Field("mode", "Mode")), Collections.emptyList()));
            dialogs.put("page", page);

            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
            widget.update(page, tableIni(dialogs), image());
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, 1000, 900);

            Component settings = find(widget.getContentPane(), "Settings");
            assertEquals(settings.getPreferredSize().height, settings.getHeight(), "settings do not stretch");
            JTable table = find(widget.getContentPane(), JTable.class);
            assertTrue(table.getRowHeight() > new JTable().getRowHeight(), "the table takes the spare height");
            Component card = widget.getViewportPane().getComponent(0);
            assertEquals(scroll.getViewport().getExtentSize().height - 2 * MARGIN, card.getHeight());
        });
    }

    @Test
    void panelsSideBySideKeepTheirSizeForNow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<PanelModel> panels = new ArrayList<>();
            panels.add(new PanelModel("settings", "West", null, null));
            panels.add(new PanelModel("table1", "East", null, null));
            DialogModel page = new DialogModel("page", "Page", Collections.emptyList(),
                Collections.emptyList(), panels, (String) null, (String) null);
            Map<String, DialogModel> dialogs = new HashMap<>();
            dialogs.put("settings", new DialogModel("settings", "Settings",
                Collections.singletonList(new DialogModel.Field("mode", "Mode")), Collections.emptyList()));

            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
            widget.update(page, tableIni(dialogs), image());
            JScrollPane scroll = new JScrollPane(widget.getViewportPane());
            layout(scroll, 1000, 900);

            // the row of panels sits at its preferred size, so an empty card would only add a blank band
            Component card = widget.getViewportPane().getComponent(0);
            assertEquals(card.getPreferredSize().height, card.getHeight());
        });
    }

    @Test
    void stretchingCanBeTurnedOffForEveryTable() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            TuningTableView view = new TuningTableView("Timing", false, settings);
            view.displayTable(tableIni(Collections.emptyMap()), "table1", image());
            JPanel window = new JPanel(new BorderLayout());
            window.add(view.getContent(), BorderLayout.CENTER);
            JScrollPane scroll = new JScrollPane(window);
            layout(scroll, 1000, 900);
            JTable table = find(view.getContent(), JTable.class);
            assertTrue(table.getRowHeight() > new JTable().getRowHeight());

            JPopupMenu menu = view.orientationMenuFor(0);
            JCheckBoxMenuItem stretch = (JCheckBoxMenuItem) menu.getComponent(menu.getComponentCount() - 1);
            assertTrue(stretch.isSelected());
            stretch.doClick();

            assertEquals(new JTable().getRowHeight(), table.getRowHeight());
            assertFalse(settings.getBoolProperty(TuningTableView.STRETCH_ROWS_PROPERTY, true),
                "remembered for every table");

            CalibrationDialogWidget next = new CalibrationDialogWidget(new UIContext(), settings);
            next.update("table1", tableIni(Collections.emptyMap()), image());
            JScrollPane nextScroll = new JScrollPane(next.getViewportPane());
            layout(nextScroll, 1000, 900);
            assertEquals(new JTable().getRowHeight(), find(next.getContentPane(), JTable.class).getRowHeight());
        });
    }

    @Test
    void columnGivesSpareHeightOnlyToMarkedChildren() {
        JPanel column = new JPanel();
        column.setLayout(new FillHeight.Column(column));
        JPanel top = fixed(50);
        JPanel middle = fixed(50);
        JPanel bottom = fixed(50);
        FillHeight.mark(middle);
        column.add(top);
        column.add(middle);
        column.add(bottom);
        column.setSize(200, 400);
        column.doLayout();

        assertEquals(50, top.getHeight());
        assertEquals(300, middle.getHeight());
        assertEquals(50, bottom.getHeight());
        assertEquals(350, bottom.getY());
    }

    @Test
    void columnWithoutMarkedChildrenIsAPlainBoxLayout() {
        JPanel column = new JPanel();
        column.setLayout(new FillHeight.Column(column));
        JPanel plain = new JPanel();
        plain.setLayout(new BoxLayout(plain, BoxLayout.Y_AXIS));
        for (JPanel parent : new JPanel[]{column, plain}) {
            parent.add(fixed(50));
            parent.add(fixed(50));
            parent.setSize(200, 400);
            parent.doLayout();
        }
        for (int i = 0; i < 2; i++) {
            assertEquals(plain.getComponent(i).getBounds(), column.getComponent(i).getBounds());
        }
    }

    @Test
    void heightPassesThroughCentresButNotTheTopOrARow() {
        JPanel root = new JPanel(new BorderLayout());
        JPanel centre = new JPanel();
        centre.setLayout(new FillHeight.Column(centre));
        root.add(centre, BorderLayout.CENTER);
        JPanel grower = new JPanel();
        centre.add(grower);
        assertTrue(FillHeight.propagate(grower, root));
        assertTrue(FillHeight.grows(centre));

        JPanel top = new JPanel(new BorderLayout());
        JPanel north = new JPanel();
        top.add(north, BorderLayout.NORTH);
        assertFalse(FillHeight.propagate(north, top));

        JPanel row = new JPanel(new FlowLayout());
        JPanel inRow = new JPanel();
        row.add(inRow);
        assertFalse(FillHeight.propagate(inRow, row));
        assertFalse(FillHeight.grows(row));
    }

    private static JPanel fixed(int height) {
        JPanel panel = new JPanel();
        panel.setPreferredSize(new Dimension(100, height));
        return panel;
    }

    private static IniFileModel tableIni(Map<String, DialogModel> dialogs) {
        IniFileModel ini = mock(IniFileModel.class);
        when(ini.getCurves()).thenReturn(Collections.emptyMap());
        when(ini.getDialogs()).thenReturn(dialogs);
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

    private static ConfigurationImage image() {
        return ConfigurationImageTestHelper.newLittleEndian(new byte[4 * ROWS * ROWS + 8 * ROWS + 4]);
    }

    /** Lays out top-down by hand (off screen, validate() does nothing) and delivers the resize events. */
    private static void layout(JScrollPane scroll, int width, int height) {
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

    private static <T> T find(Container container, Class<T> type) {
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

    private static Component find(Container container, String name) {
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
