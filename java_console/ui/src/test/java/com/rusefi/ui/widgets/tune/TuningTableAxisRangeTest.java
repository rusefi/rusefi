package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.TableModel;
import com.opensr5.ini.field.ArrayIniField;
import com.rusefi.config.FieldType;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.MouseEvent;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * #10914 [tag:table_cell_range] typed X and Y axis breakpoints stop at the axis's INI min/max, like value
 * cells, instead of wrapping around in their integer storage or passing the INI limit.
 */
class TuningTableAxisRangeTest {
    private final ArrayIniField z = new ArrayIniField("z", 0, FieldType.UINT8, 2, 2, "", 1, "0", "255", "0");
    // like an RPM axis: U16, 0..18000
    private final ArrayIniField x = new ArrayIniField("x", 4, FieldType.UINT16, 2, 1, "", 1, "0", "18000", "0");
    // like a small load axis: U08, 0..250
    private final ArrayIniField y = new ArrayIniField("y", 8, FieldType.UINT8, 1, 2, "", 1, "0", "250", "0");
    private final ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(12);

    @Test
    void negativeXBreakpointStopsAtTheMinimum() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTable table = open();
            editXHeader(table, "-100");
            assertEquals(0.0, ConfigurationImageGetterSetter.getArrayValues(x, image)[0][0]);
            assertEquals("0", table.getColumnName(1));
        });
    }

    @Test
    void negativeYBreakpointStopsAtTheMinimum() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTable table = open();
            // the top row is the last Y bin (40)
            table.setValueAt("-5", 0, 0);
            assertEquals(0.0, ConfigurationImageGetterSetter.getArrayValues(y, image)[1][0]);
            assertEquals("0", table.getValueAt(0, 0));
        });
    }

    @Test
    void xBreakpointAboveTheIniMaximumStopsAtTheMaximum() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTable table = open();
            editXHeader(table, "30000");
            assertEquals(18000.0, ConfigurationImageGetterSetter.getArrayValues(x, image)[0][0]);
            assertEquals("18000", table.getColumnName(1));
        });
    }

    @Test
    void yBreakpointAboveTheIniMaximumStopsAtTheMaximum() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTable table = open();
            table.setValueAt("300", 0, 0);
            assertEquals(250.0, ConfigurationImageGetterSetter.getArrayValues(y, image)[1][0]);
        });
    }

    @Test
    void typedValueCellStopsAtTheMinimum() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTable table = open();
            table.setValueAt("-5", 0, 1);
            Double[][] stored = ConfigurationImageGetterSetter.getArrayValues(z, image);
            assertArrayEquals(new Double[]{1.0, 2.0}, stored[0]);
            assertArrayEquals(new Double[]{0.0, 4.0}, stored[1]);
        });
    }

    private JTable open() {
        ConfigurationImageGetterSetter.setArrayValues(z, image, new Double[][]{{1.0, 2.0}, {3.0, 4.0}});
        ConfigurationImageGetterSetter.setArrayValues(x, image, new Double[][]{{800.0, 1600.0}});
        ConfigurationImageGetterSetter.setArrayValues(y, image, new Double[][]{{20.0}, {40.0}});
        IniFileModel ini = mock(IniFileModel.class);
        TableModel definition = mock(TableModel.class);
        when(ini.getTable("table")).thenReturn(definition);
        when(definition.getZBinsConstant()).thenReturn("z");
        when(definition.getXBinsConstant()).thenReturn("x");
        when(definition.getYBinsConstant()).thenReturn("y");
        when(ini.findIniField("z")).thenReturn(Optional.of(z));
        when(ini.findIniField("x")).thenReturn(Optional.of(x));
        when(ini.findIniField("y")).thenReturn(Optional.of(y));
        TuningTableView view = new TuningTableView("Axes");
        view.displayTable(ini, "table", image, image);
        return findTable(view.getContent());
    }

    /** Double-click the first X header and type into its inline editor, as a user does. */
    private static void editXHeader(JTable table, String text) {
        table.getTableHeader().setSize(300, 30);
        Rectangle header = table.getTableHeader().getHeaderRect(1);
        table.getTableHeader().dispatchEvent(new MouseEvent(table.getTableHeader(), MouseEvent.MOUSE_CLICKED,
            System.currentTimeMillis(), 0, header.x + 5, 10, 2, false, MouseEvent.BUTTON1));
        JTextField inlineAxis = findTextField(table.getTableHeader(), table.getColumnName(1));
        assertNotNull(inlineAxis, "inline X axis editor");
        inlineAxis.setText(text);
        pressKey(inlineAxis, "ENTER");
    }

    private static void pressKey(JComponent component, String key) {
        KeyStroke stroke = KeyStroke.getKeyStroke(key);
        Object actionKey = component.getInputMap(JComponent.WHEN_FOCUSED).get(stroke);
        if (actionKey == null) {
            actionKey = component.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(stroke);
        }
        Action action = component.getActionMap().get(actionKey);
        assertNotNull(action, "Missing action for " + key);
        action.actionPerformed(new ActionEvent(component, ActionEvent.ACTION_PERFORMED, key));
    }

    private static JTable findTable(Component component) {
        if (component instanceof JTable) {
            return (JTable) component;
        }
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                JTable found = findTable(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static JTextField findTextField(Component component, String text) {
        if (component instanceof JTextField && ((JTextField) component).getText().equals(text)) {
            return (JTextField) component;
        }
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                JTextField found = findTextField(child, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
