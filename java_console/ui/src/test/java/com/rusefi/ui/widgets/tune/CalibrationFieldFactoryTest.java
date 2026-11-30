package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.DialogModel;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;

import static org.junit.jupiter.api.Assertions.*;

public class CalibrationFieldFactoryTest {

    @Test
    public void stripStylePrefixRemovesRedAndBlueMarkers() {
        assertEquals("red text", CalibrationFieldFactory.stripStylePrefix("!red text"));
        assertEquals("red text", CalibrationFieldFactory.stripStylePrefix("! red text"));
        assertEquals("blue text", CalibrationFieldFactory.stripStylePrefix("#blue text"));
        assertEquals("plain text", CalibrationFieldFactory.stripStylePrefix("plain text"));
        assertEquals("", CalibrationFieldFactory.stripStylePrefix(""));
        assertNull(CalibrationFieldFactory.stripStylePrefix(null));
    }

    @Test
    public void redLabelRowDoesNotDisplayExclamationMark() {
        DialogModel.Field field = new DialogModel.Field("!ECU reboot needed", "!ECU reboot needed");
        JPanel row = CalibrationFieldFactory.createLabelRow(field);

        JLabel label = findLabel(row);
        assertNotNull(label);
        assertEquals("ECU reboot needed", label.getText());
        // the marker makes it a warning callout
        assertTrue(((CalibrationFieldFactory.CalloutIcon) label.getIcon()).isWarning());
        assertEquals(CalibrationFieldFactory.CALLOUT_NAME, label.getParent().getName());
        assertNotEquals(Color.RED, label.getParent().getBackground(), "no longer a red block");
    }

    @Test
    public void blueLabelRowDoesNotDisplayHashMark() {
        DialogModel.Field field = new DialogModel.Field("#Batch injection", "#Batch injection");
        JPanel row = CalibrationFieldFactory.createLabelRow(field);

        JLabel label = findLabel(row);
        assertNotNull(label);
        assertEquals("Batch injection", label.getText());
        // the marker makes it an info callout
        assertFalse(((CalibrationFieldFactory.CalloutIcon) label.getIcon()).isWarning());
        assertEquals(CalibrationFieldFactory.CALLOUT_NAME, label.getParent().getName());
        assertNotEquals(Color.BLUE, label.getParent().getBackground(), "no longer a blue block");
    }

    @Test
    public void plainLabelRowIsUnchanged() {
        DialogModel.Field field = new DialogModel.Field("Just a label", "Just a label");
        JPanel row = CalibrationFieldFactory.createLabelRow(field);

        JLabel label = findLabel(row);
        assertNotNull(label);
        assertEquals("Just a label", label.getText());
    }

    private static JLabel findLabel(Container container) {
        for (Component component : container.getComponents()) {
            if (component instanceof JLabel) {
                return (JLabel) component;
            }
            if (component instanceof Container) {
                JLabel nested = findLabel((Container) component);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }
}
