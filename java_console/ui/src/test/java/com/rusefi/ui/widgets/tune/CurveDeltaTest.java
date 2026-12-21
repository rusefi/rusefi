package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.ArrayIniField;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniFileReaderUtil;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.Component;
import java.awt.DefaultKeyboardFocusManager;
import java.awt.KeyboardFocusManager;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Δ with + − × ÷ = on curves: the selected Y values, as on a table's value cells. */
class CurveDeltaTest {
    private final IniFileModel ini;
    private final ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(32);
    private final ArrayIniField bins;
    private final ArrayIniField values;

    CurveDeltaTest() throws Throwable {
        String text = "[Constants]\npage = 1\n"
            + "ratioBins = array, F32, 0, [4], \"C\", 1, 0, -40, 150, 0\n"
            + "ratioValues = array, F32, 16, [4], \"ratio\", 1, 0, 0, 5, 2\n"
            + "[CurveEditor]\ncurve = ratioCurve, \"Ratio\"\n"
            + "columnLabel = \"Temperature\", \"Ratio\"\n"
            + "xAxis = -40, 120, 9\nyAxis = 0, 2, 11\n"
            + "xBins = ratioBins\nyBins = ratioValues\n";
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(1);
        when(meta.getPageSize(0)).thenReturn(32);
        when(meta.getSignature()).thenReturn("test");
        ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))), "test", meta);
        bins = (ArrayIniField) ini.findIniField("ratioBins").get();
        values = (ArrayIniField) ini.findIniField("ratioValues").get();
        ConfigurationImageGetterSetter.setArrayValues(bins, image, new Double[]{-40.0, 0.0, 40.0, 80.0});
        ConfigurationImageGetterSetter.setArrayValues(values, image, new Double[]{1.0, 1.0, 1.0, 1.0});
    }

    @Test
    void keysApplyDeltaToTheSelectedValues() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = curve();
            StringBuilder events = new StringBuilder();
            widget.setOnEdit(() -> events.append('e'));
            widget.setOnUndoBoundary(() -> events.append('|'));
            JTable table = widget.getTableForTests();
            table.setRowSelectionInterval(1, 2);
            table.setColumnSelectionInterval(0, 1);
            JTextField delta = widget.getDeltaControlsForTests().field;
            assertEquals("1", delta.getText());

            delta.setText("0,5");
            pressKey(table, "typed +");
            assertArrayEquals(new Double[]{1.0, 1.5, 1.5, 1.0}, stored(values));
            delta.setText("2");
            pressKey(table, "shift typed *");
            assertArrayEquals(new Double[]{1.0, 3.0, 3.0, 1.0}, stored(values));
            pressKey(table, "typed /");
            pressKey(table, "typed -");
            // 3 ÷ 2 = 1.5, then 1.5 − 2 stops at the field's minimum of 0
            assertArrayEquals(new Double[]{1.0, 0.0, 0.0, 1.0}, stored(values));
            delta.setText("10");
            pressKey(table, "typed =");
            assertArrayEquals(new Double[]{1.0, 5.0, 5.0, 1.0}, stored(values), "= stops at the field's maximum of 5");
            assertEquals("|e||e||e||e||e|", events.toString(), "each operation is its own undo step");
            assertArrayEquals(new Double[]{-40.0, 0.0, 40.0, 80.0}, stored(bins), "X breakpoints are never changed");
            assertArrayEquals(new int[]{1, 2}, table.getSelectedRows(), "the selection stays");
        });
    }

    @Test
    void onlyTheXColumnSelectedChangesNothing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = curve();
            JTable table = widget.getTableForTests();
            table.setRowSelectionInterval(0, 3);
            table.setColumnSelectionInterval(0, 0);
            pressKey(table, "typed +");
            assertArrayEquals(new Double[]{1.0, 1.0, 1.0, 1.0}, stored(values));
            assertArrayEquals(new Double[]{-40.0, 0.0, 40.0, 80.0}, stored(bins));
        });
    }

    @Test
    void typingANumberKeepsItsSignAndDTypesDelta() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = curve();
            List<JComponent> focused = new ArrayList<>();
            widget.getDeltaControlsForTests().focusRequest = focused::add;
            JTable table = widget.getTableForTests();
            table.changeSelection(1, 1, false, false);

            pressKey(table, "typed d");
            assertFalse(table.isEditing(), "the d of D does not start an edit");
            pressKey(table, "D");
            JTextField delta = widget.getDeltaControlsForTests().field;
            assertSame(delta, focused.get(0));
            assertEquals(delta.getText(), delta.getSelectedText());
            pressKey(delta, "ENTER");
            assertSame(table, focused.get(1));

            assertTrue(table.editCellAt(1, 1));
            ((JTextField) table.getEditorComponent()).setText("");
            pressKey(table, "typed -");
            pressKey(table, "typed *");
            assertEquals("-", ((JTextField) table.getEditorComponent()).getText());
            pressKey(table, "D");
            assertEquals(2, focused.size(), "D does nothing while a number is being typed");
        });
    }

    /**
     * Real key events, through Swing's own key-binding dispatch with the curve grid as focus owner:
     * the key press of a Δ key starts no cell edit, so the typed character applies Δ
     * ([tag:delta_keys_no_cell_edit]); a digit still starts one.
     */
    @Test
    void realOperatorKeysApplyDeltaWithoutACellEdit() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = curve();
            JTable table = widget.getTableForTests();
            KeyboardFocusManager.setCurrentKeyboardFocusManager(new DefaultKeyboardFocusManager() {
                @Override
                public Component getFocusOwner() {
                    return table;
                }
            });
            try {
                table.changeSelection(1, 1, false, false);
                typeKey(table, KeyEvent.VK_ADD, '+');
                assertFalse(table.isEditing(), "+ opens no cell editor");
                assertArrayEquals(new Double[]{-40.0, 0.0, 40.0, 80.0}, stored(bins));
                assertArrayEquals(new Double[]{1.0, 2.0, 1.0, 1.0}, stored(values));

                widget.getDeltaControlsForTests().field.setText("2");
                typeKey(table, KeyEvent.VK_MULTIPLY, '*');
                assertFalse(table.isEditing(), "* opens no cell editor");
                assertArrayEquals(new Double[]{1.0, 4.0, 1.0, 1.0}, stored(values));

                typeKey(table, KeyEvent.VK_EQUALS, '=');
                assertFalse(table.isEditing(), "= opens no cell editor");
                assertArrayEquals(new Double[]{1.0, 2.0, 1.0, 1.0}, stored(values));

                typeKey(table, KeyEvent.VK_D, 'd');
                assertFalse(table.isEditing(), "D opens no cell editor");

                typeKey(table, KeyEvent.VK_7, '7');
                assertTrue(table.isEditing(), "a digit still replaces the value");
                assertEquals("7", ((JTextField) table.getEditorComponent()).getText());
                table.getCellEditor().cancelCellEditing();
                assertArrayEquals(new Double[]{1.0, 2.0, 1.0, 1.0}, stored(values));
            } finally {
                KeyboardFocusManager.setCurrentKeyboardFocusManager(null);
            }
        });
    }

    @Test
    void deltaIsRememberedPerCurve() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            CurveWidget widget = curve();
            widget.setPreferences(settings.getChild("ratioCurve"));
            widget.getDeltaControlsForTests().field.setText("0.25");
            CurveWidget again = curve();
            again.setPreferences(settings.getChild("ratioCurve"));
            assertEquals("0.25", again.getDeltaControlsForTests().field.getText());
        });
    }

    @Test
    void readOnlyCurvesHaveNoDelta() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CurveWidget widget = new CurveWidget(ini.getCurves().get("ratioCurve"), ini, image, image, true);
            JTable table = widget.getTableForTests();
            assertNull(table.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke("typed +")));
            assertNull(table.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke("D")));
            assertFalse(widget.getDeltaControlsForTests().field.isShowing());
            widget.applyDeltaOperation(DeltaOperation.SET);
            assertArrayEquals(new Double[]{1.0, 1.0, 1.0, 1.0}, stored(values));
        });
    }

    /** [tag:tune_undo_keys] Ctrl+Z in a curve cell being typed in drops the typing, then is passed on. */
    @Test
    void undoKeyCancelsTypedValue() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JTable table = curve().getTableForTests();
            KeyStroke ctrlZ = KeyStroke.getKeyStroke("ctrl Z");
            Action undo = table.getActionMap().get(
                table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(ctrlZ));
            assertNotNull(undo);
            assertFalse(undo.isEnabled(), "no typing: the key goes on to the tune's Undo");

            assertTrue(table.editCellAt(1, 1));
            ((JTextField) table.getEditorComponent()).setText("3");
            assertTrue(undo.isEnabled());
            undo.actionPerformed(new ActionEvent(table, ActionEvent.ACTION_PERFORMED, null));
            assertFalse(table.isEditing(), "Ctrl+Z drops the typed value");
            assertArrayEquals(new Double[]{1.0, 1.0, 1.0, 1.0}, stored(values));
            assertFalse(undo.isEnabled());
        });
    }

    private CurveWidget curve() {
        return new CurveWidget(ini.getCurves().get("ratioCurve"), ini, image);
    }

    private Double[] stored(ArrayIniField field) {
        Double[][] cells = ConfigurationImageGetterSetter.getArrayValues(field, image);
        Double[] flat = new Double[cells.length * cells[0].length];
        int index = 0;
        for (Double[] row : cells) {
            for (Double value : row) {
                flat[index++] = value;
            }
        }
        return flat;
    }

    /** Pressed, typed, released, as the keyboard sends them, through the key-binding dispatch. */
    private static void typeKey(JComponent target, int code, char character) {
        long when = System.currentTimeMillis();
        for (KeyEvent event : new KeyEvent[]{
            new KeyEvent(target, KeyEvent.KEY_PRESSED, when, 0, code, character),
            new KeyEvent(target, KeyEvent.KEY_TYPED, when, 0, KeyEvent.VK_UNDEFINED, character),
            new KeyEvent(target, KeyEvent.KEY_RELEASED, when, 0, code, character)}) {
            SwingUtilities.processKeyBindings(event);
        }
    }

    private static void pressKey(JComponent component, String key) {
        KeyStroke stroke = KeyStroke.getKeyStroke(key);
        Object actionKey = component.getInputMap(JComponent.WHEN_FOCUSED).get(stroke);
        Action action = component.getActionMap().get(actionKey);
        assertNotNull(action, "Missing action for " + key);
        action.actionPerformed(new ActionEvent(component, ActionEvent.ACTION_PERFORMED, key));
    }
}
