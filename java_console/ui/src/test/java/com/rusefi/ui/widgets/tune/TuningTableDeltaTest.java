package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.TableModel;
import com.opensr5.ini.field.ArrayIniField;
import com.rusefi.config.FieldType;
import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Δ with + − × ÷ =: buttons and keys apply Δ to the selected value cells. */
class TuningTableDeltaTest {
    private final ArrayIniField values = new ArrayIniField("values", 0, FieldType.UINT8, 2, 2, "", 1, "0", "255", "0");
    private final ArrayIniField fine = new ArrayIniField("fine", 4, FieldType.FLOAT, 2, 2, "", 1, "0", "100", "1");
    private final ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(20);
    private final IniFileModel ini = mock(IniFileModel.class);
    private final AtomicInteger edits = new AtomicInteger();

    TuningTableDeltaTest() {
        ConfigurationImageGetterSetter.setArrayValues(values, image, new Double[][]{{1.0, 2.0}, {3.0, 4.0}});
        ConfigurationImageGetterSetter.setArrayValues(fine, image, new Double[][]{{0.0, 10.0}, {20.0, 0.0}});
        define("table", "values");
        define("fineTable", "fine");
    }

    @Test
    void keysApplyDeltaToTheSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuningTableView view = view(new Node(), "table");
            JTable table = view.getTableForTests();
            selectAll(table);
            view.getDeltaFieldForTests().setText("3");
            pressKey(table, "typed +");
            assertArrayEquals(new Double[][]{{4.0, 5.0}, {6.0, 7.0}}, stored(values));
            pressKey(table, "typed -");
            assertArrayEquals(new Double[][]{{1.0, 2.0}, {3.0, 4.0}}, stored(values));
            view.getDeltaFieldForTests().setText("2");
            pressKey(table, "shift typed *");
            assertArrayEquals(new Double[][]{{2.0, 4.0}, {6.0, 8.0}}, stored(values), "main-keyboard * is shifted");
            pressKey(table, "typed /");
            assertArrayEquals(new Double[][]{{1.0, 2.0}, {3.0, 4.0}}, stored(values));
            view.getDeltaFieldForTests().setText("9");
            pressKey(table, "typed =");
            assertArrayEquals(new Double[][]{{9.0, 9.0}, {9.0, 9.0}}, stored(values));
            assertEquals(5, edits.get(), "One notification per operation");
            assertArrayEquals(new int[]{0, 1}, table.getSelectedRows(), "The selection stays");
            assertArrayEquals(new int[]{0, 1, 2}, table.getSelectedColumns());
            assertEquals("Row 1", table.getValueAt(1, 0), "The axis column is never changed");
        });
    }

    /**
     * #10873 [tag:table_cell_range] Δ past the table's range stops at its INI min/max instead of
     * wrapping around in the stored integer, where −1 would read back as 255.
     */
    @Test
    void subtractPastTheMinimumStopsAtTheMinimum() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuningTableView view = view(new Node(), "table");
            JTable table = view.getTableForTests();
            selectAll(table);
            view.getDeltaFieldForTests().setText("3");
            pressKey(table, "typed -");
            // 1 - 3 = -2 and 2 - 3 = -1 stop at the minimum 0
            assertArrayEquals(new Double[][]{{0.0, 0.0}, {0.0, 1.0}}, stored(values));
            view.getDeltaFieldForTests().setText("300");
            pressKey(table, "typed +");
            assertArrayEquals(new Double[][]{{255.0, 255.0}, {255.0, 255.0}}, stored(values), "and at the maximum");
            assertEquals("255", table.getValueAt(0, 1), "The cell shows what is stored");

            TuningTableView fineView = view(new Node(), "fineTable");
            selectAll(fineView.getTableForTests());
            fineView.getDeltaFieldForTests().setText("200");
            pressKey(fineView.getTableForTests(), "typed +");
            assertArrayEquals(new Double[][]{{100.0, 100.0}, {100.0, 100.0}}, stored(fine),
                "A float table stops at its INI maximum");
        });
    }

    @Test
    void buttonsMatchTheKeys() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuningTableView view = view(new Node(), "table");
            JTable table = view.getTableForTests();
            table.changeSelection(1, 1, false, false);
            view.getDeltaFieldForTests().setText("2");
            for (String operator : new String[]{"+", "×", "−", "÷", "="}) {
                findButton(view.getContent(), operator).doClick();
            }
            // 1 + 2 = 3, × 2 = 6, − 2 = 4, ÷ 2 = 2, = 2
            assertEquals(2.0, stored(values)[0][0]);
            assertEquals(4, edits.get(), "= to the value already there writes nothing");
            assertEquals(2.0, stored(values)[0][1], "Unselected cells keep their value");
        });
    }

    @Test
    void multiplyKeepsZerosAndDivideByZeroDoesNothing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuningTableView view = view(new Node(), "fineTable");
            JTable table = view.getTableForTests();
            selectAll(table);
            view.getDeltaFieldForTests().setText("1,5");
            pressKey(table, "typed *");
            assertArrayEquals(new Double[][]{{0.0, 15.0}, {30.0, 0.0}}, stored(fine), "a comma Δ; zeros stay 0");
            view.getDeltaFieldForTests().setText("0");
            pressKey(table, "typed /");
            view.getDeltaFieldForTests().setText("abc");
            for (String key : new String[]{"typed +", "typed -", "typed *", "typed /", "typed ="}) {
                pressKey(table, key);
            }
            assertArrayEquals(new Double[][]{{0.0, 15.0}, {30.0, 0.0}}, stored(fine));
            assertEquals(1, edits.get());
        });
    }

    @Test
    void operatorsWhileTypingANumber() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuningTableView view = view(new Node(), "table");
            JTable table = view.getTableForTests();
            table.changeSelection(0, 1, false, false);
            pressKey(table, "typed 5");
            pressKey(table, "typed *");
            pressKey(table, "typed /");
            pressKey(table, "typed =");
            pressKey(table, "typed -");
            assertTrue(table.isEditing());
            assertEquals("5-", ((JTextField) table.getEditorComponent()).getText(),
                "- is a sign; * / = mean nothing inside a number");
            assertEquals(0, edits.get());
        });
    }

    @Test
    void noChangesInThe3DViewOrReadOnlyTables() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuningTableView view = view(new Node(), "table");
            selectAll(view.getTableForTests());
            view.show3D(true);
            view.applyDeltaOperation(DeltaOperation.ADD);
            TuningTableView readOnly = new TuningTableView("table", true, new Node());
            readOnly.displayTable(ini, "table", image);
            selectAll(readOnly.getTableForTests());
            readOnly.applyDeltaOperation(DeltaOperation.SET);
            assertArrayEquals(new Double[][]{{1.0, 2.0}, {3.0, 4.0}}, stored(values));
            assertEquals(0, edits.get());
        });
    }

    @Test
    void deltaIsRememberedPerTable() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            TuningTableView view = view(settings, "table");
            assertEquals("1", view.getDeltaFieldForTests().getText(), "Δ starts at 1: + and − step by 1 as before");
            view.getDeltaFieldForTests().setText("3");
            view.displayTable(ini, "fineTable", image);
            assertEquals("1", view.getDeltaFieldForTests().getText());
            view.getDeltaFieldForTests().setText("0,5");
            view.getDeltaFieldForTests().setText("oops");
            view.displayTable(ini, "table", image);
            assertEquals("3", view.getDeltaFieldForTests().getText());
            assertEquals("0,5", view(settings, "fineTable").getDeltaFieldForTests().getText(),
                "An invalid Δ is not remembered");
        });
    }

    @Test
    void dTypesDeltaAndEnterGoesBackToTheCells() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuningTableView view = view(new Node(), "table");
            java.util.List<JComponent> focused = new java.util.ArrayList<>();
            view.getDeltaControlsForTests().focusRequest = focused::add;
            JTable table = view.getTableForTests();
            JTextField delta = view.getDeltaFieldForTests();
            selectAll(table);

            // the ticket's example: D 3 Enter, then + + -
            pressKey(table, "D");
            assertEquals(java.util.Collections.singletonList(delta), focused);
            assertEquals(delta.getText(), delta.getSelectedText(), "Typing replaces Δ");
            delta.replaceSelection("3");
            pressKey(delta, "ENTER");
            assertSame(table, focused.get(1));
            pressKey(table, "typed +");
            pressKey(table, "typed +");
            pressKey(table, "typed -");
            assertArrayEquals(new Double[][]{{4.0, 5.0}, {6.0, 7.0}}, stored(values));
            assertArrayEquals(new int[]{0, 1}, table.getSelectedRows(), "Going to Δ and back keeps the selection");

            pressKey(table, "D");
            pressKey(delta, "ESCAPE");
            assertSame(table, focused.get(3), "Esc goes back too");
            assertEquals("3", delta.getText());
        });
    }

    @Test
    void dDoesNothingWhileTypingANumberOrIn3D() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuningTableView view = view(new Node(), "table");
            java.util.List<JComponent> focused = new java.util.ArrayList<>();
            view.getDeltaControlsForTests().focusRequest = focused::add;
            JTable table = view.getTableForTests();
            table.changeSelection(0, 1, false, false);
            pressKey(table, "typed 5");
            pressKey(table, "D");
            assertTrue(table.isEditing());
            table.getCellEditor().cancelCellEditing();
            view.show3D(true);
            pressKey(table, "D");
            assertTrue(focused.isEmpty());
            assertNull(new TuningTableView("table", true, new Node()).getTableForTests()
                .getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke("D")), "Read-only tables have no Δ");
        });
    }

    @Test
    void invalidDeltaIsOutlinedInRed() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTextField delta = view(new Node(), "table").getDeltaFieldForTests();
            delta.setText("abc");
            assertEquals("error", delta.getClientProperty("JComponent.outline"));
            delta.setText("2,5");
            assertNull(delta.getClientProperty("JComponent.outline"));
        });
    }

    /** [tag:undo_boundary] One-shot operations end the undo step before and after their one edit. */
    @Test
    void oneShotOperationsAreTheirOwnUndoStep() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuningTableView view = view(new Node(), "fineTable");
            StringBuilder events = new StringBuilder();
            view.setOnUndoBoundary(() -> events.append('|'));
            view.setOnEdit(() -> events.append('e'));
            JTable table = view.getTableForTests();
            selectAll(table);
            pressKey(table, "typed +");
            pressKey(table, "typed +");
            pressKey(table, "typed -");
            assertEquals("|e||e||e|", events.toString(), "D 3 Enter + + - undoes in three steps");

            events.setLength(0);
            for (String key : new String[]{"H", "V", "I", "S"}) {
                pressKey(table, key);
            }
            assertTrue(events.toString().matches("(\\|e\\|)+"), "interpolate and smooth: " + events);
            events.setLength(0);
            assertTrue(view.pasteCells("1\t2\n3\t4"));
            assertEquals("|e|", events.toString(), "paste");

            events.setLength(0);
            // [tag:pending_selection_entry]
            pressKey(table, "typed 7");
            pressKey(table, "typed 5");
            assertEquals("", events.toString(), "Typed digits wait for Enter");
            pressKey(table, "ENTER");
            assertEquals("|e|", events.toString(), "and are then one step");
        });
    }

    private void define(String name, String valuesField) {
        TableModel definition = mock(TableModel.class);
        when(ini.getTable(name)).thenReturn(definition);
        when(definition.getZBinsConstant()).thenReturn(valuesField);
        when(ini.findIniField(valuesField)).thenReturn(Optional.of(valuesField.equals("values") ? values : fine));
    }

    private TuningTableView view(Node settings, String table) {
        TuningTableView view = new TuningTableView(table, false, settings);
        view.displayTable(ini, table, image);
        view.setOnEdit(edits::incrementAndGet);
        return view;
    }

    private Double[][] stored(ArrayIniField field) {
        return ConfigurationImageGetterSetter.getArrayValues(field, image);
    }

    private static void selectAll(JTable table) {
        table.setRowSelectionInterval(0, 1);
        table.setColumnSelectionInterval(0, 2);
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

    private static JButton findButton(Container container, String text) {
        for (Component component : container.getComponents()) {
            if (component instanceof JButton && text.equals(((JButton) component).getText())) {
                return (JButton) component;
            }
            if (component instanceof Container) {
                JButton found = findButton((Container) component, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
