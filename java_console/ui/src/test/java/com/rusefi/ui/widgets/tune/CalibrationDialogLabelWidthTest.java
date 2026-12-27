package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileMetaInfoImpl;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.tune.xml.Msq;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;

import static org.junit.jupiter.api.Assertions.*;

class CalibrationDialogLabelWidthTest {
    /** A label in a titled panel, whose border inset narrows its label column. */
    @Test
    void labelInTitledPanelIsNotCutOff() throws Exception, com.rusefi.ini.reader.IniParsingException {
        IniFileModel ini;
        try (java.io.InputStream stream = getClass().getResourceAsStream("/january.ini")) {
            RawIniFile raw = IniFileReaderUtil.read(stream, "january.ini");
            ini = IniFileReaderUtil.readIniFile(raw, "january.ini", new IniFileMetaInfoImpl(raw));
        }
        ConfigurationImage image = Msq.readTune(new java.io.File(
            getClass().getResource("/january_tune.msq").toURI()).getAbsolutePath()).asImage(ini);
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
            // [tag:settings_summary_line] the VE page shows this panel as a line; Vehicle Information keeps it
            widget.update("engineChars", ini, image);
            JLabel label = findLabel(widget.getContentPane(), "Fuel strategy");
            assertNotNull(label, "The label is shown whole, not wrapped into a one-line row");
            JLabel natural = new JLabel(label.getText());
            CalibrationFieldFactory.applyStyle(natural);
            // Measured off screen; the shown text can be slightly wider, so the column needs room to spare.
            assertTrue(label.getPreferredSize().width
                >= natural.getPreferredSize().width + CalibrationFieldFactory.LABEL_TEXT_SLACK);
        });
    }

    @Test
    void narrowDialogPutsTheEditorUnderItsLabel() throws Exception, com.rusefi.ini.reader.IniParsingException {
        IniFileModel ini = loadIni();
        ConfigurationImage image = Msq.readTune(new java.io.File(
            getClass().getResource("/january_tune.msq").toURI()).getAbsolutePath()).asImage(ini);
        SwingUtilities.invokeAndWait(() -> narrowDialog(ini, image));
        VeTestFonts.inTheConsole(() -> narrowDialog(ini, image));
    }

    private static void narrowDialog(IniFileModel ini, ConfigurationImage image) {
        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update("engineChars", ini, image);
        JScrollPane scroll = new JScrollPane(widget.getViewportPane());
        boolean squeezedSeen = false;
        boolean wrappedSeen = false;
        // the widths at which the row is squeezed depend on the font: step through all of them
        java.util.List<Integer> widths = new java.util.ArrayList<>();
        widths.add(1200);
        for (int narrow = 600; narrow >= 280; narrow -= 5) {
            widths.add(narrow);
        }
        for (int width : widths) {
            scroll.setSize(width, 800);
            for (int pass = 0; pass < 2; pass++) {
                // the second pass sees the rows' heights at their new widths
                invalidateTree(scroll);
                layoutTree(scroll);
            }
            JLabel label = findLabel(widget.getContentPane(), "Fuel strategy");
            JPanel row = (JPanel) label.getParent();
            JComboBox<?> combo = findCombo(row);
            assertNotNull(combo);
            assertTrue(combo.getX() + combo.getWidth() <= row.getWidth(), width + ": the editor is inside its row");
            assertTrue(combo.getY() + combo.getHeight() <= row.getHeight(), width + ": the row is tall enough");
            boolean wrapped = combo.getY() >= label.getY() + label.getHeight();
            if (width == 1200) {
                assertFalse(wrapped, "A wide row keeps one line");
                assertEquals(combo.getPreferredSize().width, combo.getWidth());
            } else if (!wrapped) {
                // [tag:setting_row_squeeze] a little short of room: the drop-down gives some width first
                assertTrue(combo.getX() >= label.getX() + label.getWidth(), width + ": beside its label");
                assertTrue(combo.getWidth() >= combo.getPreferredSize().width * (1 - SettingRowLayout.SQUEEZE_SHARE) - 1,
                    width + ": not narrower than the squeeze allows");
                int liked = combo.getPreferredSize().width;
                if (combo.getWidth() == liked && VeTestFonts.narrowerThanOnWindows(label.getFont())) {
                    // in a narrow font the widest of these widths can have room for the whole row
                    assertTrue(oneLine(row) <= row.getWidth(), width + ": whole only where the row has the room");
                } else {
                    assertTrue(combo.getWidth() < liked, width + ": narrower than it would like");
                    squeezedSeen = true;
                }
            } else {
                wrappedSeen = true;
                assertEquals(label.getX(), combo.getX(), "The editor lines up with its label");
                // The titled panel and scroll pane can leave less than the editor's preferred width,
                // and the revert icon's slot keeps its place after the editor [tag:unburned_revert_slot].
                Component slot = (Component) row.getClientProperty(UnburnedRowMark.SLOT);
                int available = row.getWidth() - row.getInsets().right - label.getX() - slot.getWidth();
                assertEquals(Math.min(combo.getPreferredSize().width, available), combo.getWidth(),
                    width + ": the wrapped editor only shrinks when necessary");
            }
        }
        assertTrue(squeezedSeen, "some width keeps the row on one line with a narrower drop-down");
        assertTrue(wrappedSeen, "a narrow row puts the editor under the label");
    }

    /** The width that shows everything in the row whole on one line. */
    private static int oneLine(JPanel row) {
        int width = row.getInsets().left + row.getInsets().right;
        for (Component component : row.getComponents()) {
            width += component.isVisible() ? component.getPreferredSize().width : 0;
        }
        return width;
    }

    private static IniFileModel loadIni() throws Exception, com.rusefi.ini.reader.IniParsingException {
        try (java.io.InputStream stream = CalibrationDialogLabelWidthTest.class.getResourceAsStream("/january.ini")) {
            RawIniFile raw = IniFileReaderUtil.read(stream, "january.ini");
            return IniFileReaderUtil.readIniFile(raw, "january.ini", new IniFileMetaInfoImpl(raw));
        }
    }

    private static JComboBox<?> findCombo(Container container) {
        for (Component component : container.getComponents()) {
            if (component instanceof JComboBox) {
                return (JComboBox<?>) component;
            }
        }
        return null;
    }

    private static void layoutTree(Container container) {
        container.doLayout();
        for (Component component : container.getComponents()) {
            if (component instanceof Container) {
                layoutTree((Container) component);
            }
        }
    }

    private static void invalidateTree(Container container) {
        for (Component component : container.getComponents()) {
            if (component instanceof Container) {
                invalidateTree((Container) component);
            }
        }
        container.invalidate();
    }

    private static JLabel findLabel(Container container, String text) {
        for (Component component : container.getComponents()) {
            if (component instanceof JLabel && text.equals(((JLabel) component).getText())) {
                return (JLabel) component;
            }
            if (component instanceof Container) {
                JLabel found = findLabel((Container) component, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
