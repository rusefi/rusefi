package com.rusefi.ui;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileMetaInfoImpl;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.rusefi.ini.reader.IniFileReaderUtil;
import org.junit.jupiter.api.Test;

import javax.swing.Action;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.ActionEvent;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:pending_selection_entry] Typing a number into several selected 3D table cells. Nothing
 * reaches the tune until Enter, so changing 50 to 60 never runs the engine on 6, and the change
 * is one undo step however slowly the digits are typed.
 */
class TuningTableTypedEntryTest {
    /** Longer than TuningToolbarWidget's idle timer, which groups quick edits into one undo step. */
    private static final long PAUSE_MS = 1_000;
    private static final byte[] LOADED = {50, 50, 50, 50, 1, 2, 1, 2};
    private static final byte[] LOADED_VALUES = {50, 50, 50, 50};

    @Test
    void multiCellTypingWaitsForEnterAndUndoesInOneStep() throws Throwable {
        UIContext context = new UIContext();
        AtomicReference<TuningPane> tuningRef = new AtomicReference<>();
        List<byte[]> notified = new ArrayList<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                context.setOfflineMode(true);
                context.setIniFileModelForOffline(readIni());
                TuningPane tuning = new TuningPane(context);
                tuningRef.set(tuning);
                tuning.seedOfflineImage(ConfigurationImageTestHelper.newLittleEndian(LOADED.clone()), "veTable");
                context.addConfigImageListener(image -> notified.add(values(image)));

                JTable table = valueTable(tuning);
                table.setRowSelectionInterval(0, 1);
                table.setColumnSelectionInterval(1, 2);
                pressKey(table, "typed 6");

                assertArrayEquals(LOADED_VALUES, values(workingTune(tuning)),
                    "a typed digit is not yet a tune change, so nothing is sent to the ECU");
                assertTrue(notified.isEmpty(), "and none is reported");
                assertEquals("6", cellText(table, 0, 1), "the selected cells show the typed digit");
            });

            // the user pauses between "6" and "0"
            Thread.sleep(PAUSE_MS);

            SwingUtilities.invokeAndWait(() -> {
                TuningPane tuning = tuningRef.get();
                JTable table = valueTable(tuning);
                pressKey(table, "typed 0");
                assertArrayEquals(LOADED_VALUES, values(workingTune(tuning)));
                assertTrue(notified.isEmpty());

                pressKey(table, "ENTER");
                assertArrayEquals(new byte[]{60, 60, 60, 60}, values(workingTune(tuning)), "Enter applies 60");
                assertEquals(1, notified.size(), "as one tune change");
                assertArrayEquals(new byte[]{60, 60, 60, 60}, notified.get(0));

                button(tuning, "Undo").doClick();
                assertArrayEquals(LOADED_VALUES, values(workingTune(tuning)), "one Undo returns to 50");
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (tuningRef.get() != null) {
                    tuningRef.get().destroy();
                }
                context.getLinkManager().close();
            });
        }
    }

    /** The text a cell is painted with, selected. */
    private static String cellText(JTable table, int row, int column) {
        return ((JLabel) table.getCellRenderer(row, column).getTableCellRendererComponent(
            table, table.getValueAt(row, column), true, false, row, column)).getText();
    }

    private static ConfigurationImage workingTune(TuningPane tuning) {
        return tuning.getDialogForTests().getWorkingImage();
    }

    /** The table's four values, stored before its axes. */
    private static byte[] values(ConfigurationImage image) {
        return Arrays.copyOf(image.getContent(), 4);
    }

    /** The table grid: 2 load rows by an axis column and 2 RPM columns. */
    private static JTable valueTable(TuningPane tuning) {
        for (JTable table : components(tuning.getContent(), JTable.class)) {
            if (table.getRowCount() == 2 && table.getColumnCount() == 3) {
                return table;
            }
        }
        throw new AssertionError("the VE page shows its table");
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

    private static JButton button(TuningPane tuning, String text) {
        for (JButton button : components(tuning.getContent(), JButton.class)) {
            if (text.equals(button.getAccessibleContext().getAccessibleName())) {
                return button;
            }
        }
        throw new AssertionError("no " + text + " button");
    }

    private static <T extends Component> List<T> components(Component root, Class<T> type) {
        List<T> result = new ArrayList<>();
        if (type.isInstance(root)) {
            result.add(type.cast(root));
        }
        if (root instanceof Container) {
            for (Component child : ((Container) root).getComponents()) {
                result.addAll(components(child, type));
            }
        }
        return result;
    }

    private static IniFileModel readIni() {
        String text = "[Constants]\n"
            + "signature = \"typed-entry-test\"\n"
            + "nPages = 1\npageSize = 8\npageReadCommand = \"r\"\nochBlockSize = 0\npage = 1\n"
            + "veValues = array, U08, 0, [2x2], \"%\", 1, 0, 0, 255, 0\n"
            + "veRpm = array, U08, 4, [2], \"RPM\", 1, 0, 0, 255, 0\n"
            + "veLoad = array, U08, 6, [2], \"kPa\", 1, 0, 0, 255, 0\n"
            + "[Menu]\nmenu = \"Fuel\"\nsubMenu = veTable, \"VE\"\n"
            + "[TableEditor]\ntable = veTable, veTableMap, \"VE\", 1\n"
            + "xBins = veRpm\nyBins = veLoad\nzBins = veValues\n";
        try {
            RawIniFile raw = IniFileReaderUtil.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
            return IniFileReaderUtil.readIniFile(raw, "typed-entry-test.ini", new IniFileMetaInfoImpl(raw));
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }
}
