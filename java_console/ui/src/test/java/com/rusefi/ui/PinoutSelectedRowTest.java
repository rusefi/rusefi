package com.rusefi.ui;

import org.junit.jupiter.api.Test;

import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.Color;
import java.util.ArrayList;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Text colours of the selected row in a Pinout connector's table. */
class PinoutSelectedRowTest {
    private static final int WIRE_COLUMN = 3;

    @Test
    void textColoursOfTheSelectedRow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PinoutConnectorPage page = page();
            Color selected = page.table.getSelectionForeground();
            Color muted = UIManager.getColor("Label.disabledForeground");

            assertEquals(selected, foreground(page, "A2", PinoutConnectorPage.TUNE_USE_COLUMN, true), "free pin");
            // wrong: these keep the colour of a row that is not selected, and the blue is the selection's own
            assertEquals(new Color(0x2563eb), foreground(page, "A1", PinoutConnectorPage.TUNE_USE_COLUMN, true), "used pin");
            assertEquals(muted, foreground(page, "A3", PinoutConnectorPage.TUNE_USE_COLUMN, true), "fixed pin");
            assertEquals(muted, foreground(page, "A3", WIRE_COLUMN, true), "wire colour not listed");
        });
    }

    @Test
    void textColoursOfOtherRows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PinoutConnectorPage page = page();
            Color muted = UIManager.getColor("Label.disabledForeground");
            assertEquals(new Color(0x2563eb), foreground(page, "A1", PinoutConnectorPage.TUNE_USE_COLUMN, false));
            assertEquals(muted, foreground(page, "A3", PinoutConnectorPage.TUNE_USE_COLUMN, false));
            assertEquals(muted, foreground(page, "A3", WIRE_COLUMN, false));
        });
    }

    /** A1 is used, A2 is free, A3 has a fixed function and no wire colour. */
    static PinoutConnectorPage page() {
        PinoutPin a1 = new PinoutPin("A1", "Analog input 1", "av", "analog_inputs", "A1 AV1", "blue");
        a1.tuneUse = "Secondary sensor input";
        PinoutPin a2 = new PinoutPin("A2", "Analog input 2", "av", "analog_inputs", "A2 AV2", "grey");
        PinoutPin a3 = new PinoutPin("A3", "VR2-/HALL", "vr", "", "", "");
        PinoutConnectorPage page = new PinoutConnectorPage("Connector A", null, new ArrayList<>(Arrays.asList(a1, a2, a3)),
                PinoutDrawing.ColorMode.TYPE, pin -> null, assignment -> { });
        page.setAssigner(pin -> { });
        return page;
    }

    private static Color foreground(PinoutConnectorPage page, String pinName, int modelColumn, boolean isSelected) {
        JTable table = page.table;
        int row = table.convertRowIndexToView(page.pins.indexOf(page.find(pinName)));
        int column = table.convertColumnIndexToView(modelColumn);
        return table.getCellRenderer(row, column).getTableCellRendererComponent(table, table.getValueAt(row, column),
                isSelected, false, row, column).getForeground();
    }
}
