package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:setting_row_squeeze] A pin row, a drop-down with a Pinout button after it, stays on one
 * line beside plain rows while its drop-down can give some width, so the editors line up.
 */
class SettingRowSqueezeTest {
    private static final int LABEL = 200;
    private static final int COMBO = 300;
    private static final int BUTTON = 80;

    @Test
    void aPinRowStaysOnOneLineAndLinesUpWithAPlainRow() {
        JPanel plain = row(false);
        JPanel pin = row(true);
        int width = CalibrationFieldFactory.ROW_INDENT + LABEL + 4 + COMBO + 20;
        layout(plain, width);
        layout(pin, width);

        JComboBox<?> plainCombo = combo(plain);
        JComboBox<?> pinCombo = combo(pin);
        assertEquals(plainCombo.getY(), pinCombo.getY(), "both on one line");
        assertEquals(plainCombo.getX(), pinCombo.getX(), "the editors start in the same column");
        assertEquals(COMBO, plainCombo.getWidth());
        assertTrue(pinCombo.getWidth() < COMBO, "the pin's drop-down gives the width its button needs");
        Component button = pin.getComponent(pin.getComponentCount() - 1);
        assertEquals(pinCombo.getX() + pinCombo.getWidth(), button.getX(), "the button right after it");
        assertTrue(button.getX() + button.getWidth() <= width, "everything inside the row");
    }

    @Test
    void aMuchNarrowerRowStillWraps() {
        JPanel pin = row(true);
        layout(pin, CalibrationFieldFactory.ROW_INDENT + LABEL + 4 + COMBO / 2);
        JComboBox<?> combo = combo(pin);
        Component label = pin.getComponent(1);
        assertTrue(combo.getY() >= label.getY() + label.getHeight(), "under its label");
    }

    /** Primary Trigger beside its crank wheel: the pin rows wrap and their second line is short of room. */
    @Test
    void aWrappedPinRowKeepsThePinoutButtonWhole() {
        JPanel pin = row(true);
        int width = CalibrationFieldFactory.ROW_INDENT + LABEL + 4 + COMBO / 2;
        layout(pin, width);
        JComboBox<?> combo = combo(pin);
        Component button = pin.getComponent(pin.getComponentCount() - 1);
        assertTrue(combo.getY() >= pin.getComponent(1).getHeight(), "wrapped under its label");
        // the drop-down gives the width, the Pinout button stays whole right after it
        assertEquals(BUTTON, button.getWidth());
        assertEquals(width - CalibrationFieldFactory.ROW_INDENT - BUTTON, combo.getWidth());
        assertEquals(combo.getX() + combo.getWidth(), button.getX());
        assertEquals(width, button.getX() + button.getWidth(), "it ends at the row's right edge");
    }

    @Test
    void aTextFieldIsNeverSqueezed() {
        JPanel row = new JPanel();
        row.setLayout(new SettingRowLayout(row));
        row.add(Box.createHorizontalStrut(CalibrationFieldFactory.ROW_INDENT));
        JLabel label = fixed(new JLabel("Name"), LABEL);
        SettingRowLayout.markWrapAfter(label);
        row.add(label);
        row.add(Box.createHorizontalStrut(4));
        JTextField field = fixed(new JTextField(), COMBO);
        row.add(field);
        layout(row, CalibrationFieldFactory.ROW_INDENT + LABEL + 4 + COMBO - 20);
        assertTrue(field.getY() >= label.getY() + label.getHeight(), "typed text keeps its room: the row wraps");
    }

    @Test
    void calloutsStartWhereSettingNamesDo() {
        JPanel row = CalibrationFieldFactory.createCalloutRow("!Stop the engine first");
        row.setSize(500, row.getPreferredSize().height);
        row.doLayout();
        Component box = row.getComponent(0);
        assertEquals(CalibrationFieldFactory.ROW_INDENT, box.getX());
        assertEquals(500 - CalibrationFieldFactory.ROW_INDENT, box.getX() + box.getWidth(), "the same margin on the right");
        assertEquals(CalibrationFieldFactory.CALLOUT_GAP / 2, box.getY());
    }

    private static JPanel row(boolean withButton) {
        JPanel row = new JPanel();
        row.setLayout(new SettingRowLayout(row));
        row.add(Box.createHorizontalStrut(CalibrationFieldFactory.ROW_INDENT));
        JLabel label = fixed(new JLabel("Cam sensor bank 1 intake"), LABEL);
        SettingRowLayout.markWrapAfter(label);
        row.add(label);
        row.add(Box.createHorizontalStrut(4));
        row.add(fixed(new JComboBox<>(new String[]{"C5 CAM 1 / HALL1"}), COMBO));
        if (withButton) {
            row.add(fixed(new JButton("Pinout"), BUTTON));
        }
        return row;
    }

    private static <T extends JComponent> T fixed(T component, int width) {
        component.setPreferredSize(new Dimension(width, 26));
        component.setMinimumSize(new Dimension(20, 26));
        // as the dialog's editors: no wider than they ask for
        component.setMaximumSize(new Dimension(width, 26));
        return component;
    }

    private static void layout(JPanel row, int width) {
        row.setSize(width, 80);
        row.doLayout();
    }

    private static JComboBox<?> combo(JPanel row) {
        for (Component c : row.getComponents()) {
            if (c instanceof JComboBox) {
                return (JComboBox<?>) c;
            }
        }
        throw new AssertionError("no drop-down");
    }
}
