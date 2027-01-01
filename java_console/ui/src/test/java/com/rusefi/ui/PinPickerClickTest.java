package com.rusefi.ui;

import org.junit.jupiter.api.Test;

import javax.swing.JList;
import javax.swing.SwingUtilities;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Mouse clicks in the Pinout pickers (Swap pins, Assign pin), sent through all of the list's listeners. */
class PinPickerClickTest {
    private final List<String> applied = new ArrayList<>();

    @Test
    void doubleClickOnAChoosableRowAppliesIt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            doubleClick(swapPanel().list, 1);
            doubleClick(assignPanel().list, 3);
        });
        assertEquals(Arrays.asList("B7", "fanPin"), applied);
    }

    @Test
    void doubleClickOnAGreyedPinDoesNothing() throws Exception {
        SwingUtilities.invokeAndWait(() -> doubleClick(swapPanel().list, 2));
        assertEquals(Collections.emptyList(), applied);
    }

    @Test
    void doubleClickOnASectionTitleDoesNothing() throws Exception {
        SwingUtilities.invokeAndWait(() -> doubleClick(assignPanel().list, 2));
        assertEquals(Collections.emptyList(), applied);
    }

    @Test
    void doubleClickBelowTheLastRowDoesNothing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            doubleClick(swapPanel().list, -1);
            doubleClick(assignPanel().list, -1);
        });
        assertEquals(Collections.emptyList(), applied);
    }

    @Test
    void clickOnAGreyedPinKeepsTheSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PinSwapPanel panel = swapPanel();
            assertTrue(panel.select("B7"));
            click(panel.list, 2, 1);
            assertEquals("B7", panel.selected().pin.name);
        });
    }

    @Test
    void dragEndingOnAGreyedPinStillShowsTheChosenPin() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PinSwapPanel panel = swapPanel();
            send(panel.list, MouseEvent.MOUSE_PRESSED, 1, 1);
            send(panel.list, MouseEvent.MOUSE_DRAGGED, 2, 0);
            send(panel.list, MouseEvent.MOUSE_RELEASED, 2, 1);
            assertEquals("B7", panel.selected().pin.name);
            assertEquals("Fuel Pump output moves to B7; Fan output moves to B6.", panel.effect.getText());
            assertTrue(panel.swapButton.isEnabled());
        });
    }

    /** Rows: CONNECTOR B, B7, B5 (greyed), B8. */
    private PinSwapPanel swapPanel() {
        PinSwapPanel panel = new PinSwapPanel(pin("B6"), "Connector B", Collections.singletonList("Fuel Pump output"),
            Arrays.asList(
                new PinSwapPanel.Target(pin("B7"), "Connector B", Collections.singletonList("Fan output"), null),
                new PinSwapPanel.Target(pin("B5"), "Connector B", Collections.emptyList(), "Fuel Pump output cannot use it"),
                new PinSwapPanel.Target(pin("B8"), "Connector B", Collections.emptyList(), null)));
        panel.setOnSwap(target -> applied.add(target.pin.name));
        layOut(panel.list);
        return panel;
    }

    /** Rows: FUEL PUMP, Fuel Pump output, FAN, Fan output. */
    private PinAssignPanel assignPanel() {
        PinAssignPanel panel = new PinAssignPanel(pin("B6"), "Connector B", Arrays.asList(
            new PinAssignments.Candidate("fuelPumpPin", "Fuel Pump output", "Fuel Pump", "fuelPumpDialog", null, false),
            new PinAssignments.Candidate("fanPin", "Fan output", "Fan", "fanSettings", "B7 Low Side output", false)),
            ts -> ts.substring(0, 2));
        panel.setOnAssign(candidate -> applied.add(candidate.fieldKey));
        layOut(panel.list);
        return panel;
    }

    private static PinoutPin pin(String name) {
        return new PinoutPin(name, "Low side", "outputs", "outputs", name + " Low Side output", "");
    }

    private static void layOut(JList<?> list) {
        list.setSize(520, 400);
        list.doLayout();
    }

    private static void doubleClick(JList<?> list, int row) {
        click(list, row, 1);
        click(list, row, 2);
    }

    private static void click(JList<?> list, int row, int clickCount) {
        send(list, MouseEvent.MOUSE_PRESSED, row, clickCount);
        send(list, MouseEvent.MOUSE_RELEASED, row, clickCount);
        send(list, MouseEvent.MOUSE_CLICKED, row, clickCount);
    }

    /** Sends a mouse event to the middle of {@code row}, or to the empty space below the rows for -1. */
    private static void send(JList<?> list, int id, int row, int clickCount) {
        Rectangle cell = list.getCellBounds(Math.max(row, 0), row < 0 ? list.getModel().getSize() - 1 : row);
        Point at = new Point(cell.x + cell.width / 2, row < 0 ? cell.y + cell.height + 20 : cell.y + cell.height / 2);
        assertTrue(list.contains(at));
        boolean down = id == MouseEvent.MOUSE_PRESSED || id == MouseEvent.MOUSE_DRAGGED;
        list.dispatchEvent(new MouseEvent(list, id, System.currentTimeMillis(),
            down ? MouseEvent.BUTTON1_DOWN_MASK : 0, at.x, at.y, clickCount, false, MouseEvent.BUTTON1));
    }
}
