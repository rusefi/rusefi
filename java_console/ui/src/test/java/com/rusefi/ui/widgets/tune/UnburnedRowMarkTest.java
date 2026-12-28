package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * [tag:unburned_marks] Setting rows changed since the last burn are marked, show the burned value and
 * can be set back to it (#10671).
 */
public class UnburnedRowMarkTest {
    private static final String INI = "[Constants]\npage = 1\n"
        + "injectorFlow = scalar, F32, 0, \"cc/min\", 1, 0, 0, 2000, 1\n"
        + "enableA = bits, U32, 4, [0:0], \"Disabled\", \"Enabled\"\n"
        + "enableB = bits, U32, 4, [1:1], \"Disabled\", \"Enabled\"\n"
        + "injMode = bits, U08, 8, [0:1], \"Sequential\", \"Batch\", \"Simultaneous\", \"Off\"\n"
        + "useMetricOnInterface = bits, U08, 9, [0:0], \"Imperial\", \"Metric\"\n"
        + "fanSpeed = scalar, S08, 16, \"\", {useMetricOnInterface ? 1 : 0.62137119}, 0, 0, 79, 0\n"
        + "maxAcClt = scalar, S16, 10, {bitStringValue(unitsLabels, useMetricOnInterface)}, "
        + "{useMetricOnInterface ? 1 : 1.8}, {useMetricOnInterface ? 0 : 17.77777}, 0, 482, 0\n"
        + "cltLow = scalar, F32, 12, {bitStringValue(unitsLabels, useMetricOnInterface)}, 1, 0, -55, 200, 1\n"
        + "[PcVariables]\nunitsLabels = bits, U08, [0:2], \"F\", \"C\"\n"
        + "[UserDefined]\ndialog = injection, \"Injection\"\n"
        + "field = \"Injector flow\", injectorFlow\n"
        + "field = \"Enable A\", enableA\n"
        + "field = \"Enable B\", enableB\n"
        + "field = \"Injection mode\", injMode\n"
        + "field = \"Max CLT\", maxAcClt\n"
        + "field = \"Speed\", fanSpeed\n"
        + "field = \"Lowest temperature\", cltLow\n";

    private static IniFileModel ini() throws IniParsingException {
        return IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(INI.getBytes(StandardCharsets.US_ASCII))),
            "unburned.ini", mock(IniFileMetaInfo.class));
    }

    private static ConfigurationImage burned() {
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(new byte[17]);
        image.getByteBuffer(0, 4).putFloat(440);
        image.getByteBuffer(9, 1).put((byte) 1); // metric
        image.getByteBuffer(12, 4).putFloat(-17.8f);
        return image;
    }

    /** Runs {@code body} on the EDT with the injection page shown from a copy of {@code burned}. */
    private static void onPage(ConfigurationImage burned, WidgetTest body) throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
            try {
                IniFileModel ini = ini();
                widget.setBurnedImage(() -> burned);
                widget.update(ini.getDialogs().get("injection"), ini, burned.clone());
                body.run(widget);
            } catch (Throwable t) {
                failure.set(t);
            } finally {
                widget.destroy();
            }
        });
        if (failure.get() != null) {
            throw new AssertionError(failure.get());
        }
    }

    private interface WidgetTest {
        void run(CalibrationDialogWidget widget) throws Exception;
    }

    @Test
    void unchangedPageHasNoMarks() throws Exception {
        onPage(burned(), widget -> assertEquals(Collections.emptyList(), widget.getUnburnedFieldKeysForTests()));
    }

    /**
     * [tag:unburned_revert_slot] An edit shows the revert icon in room the row always keeps: the row
     * keeps its size and its editor does not move, so the page does not jump.
     */
    @Test
    void anEditDoesNotMoveTheRow() throws Exception {
        onPage(burned(), widget -> {
            JComponent row = row(widget, "injectorFlow");
            JTextField editor = find(row, JTextField.class);
            JButton revert = find(row, JButton.class, "unburnedRevert");
            Dimension before = row.getPreferredSize();
            assertFalse(revert.isVisible());

            SettingFieldInput.type(editor, "470");
            assertTrue(revert.isVisible(), "the revert icon shows");
            invalidateTree(row);
            assertEquals(before, row.getPreferredSize(), "the row wants the same room as before");
            assertEquals(editor.getPreferredSize().height + 2 * 3, before.height,
                "the empty slot does not make the row taller than its editor and margins");
            row.setSize(before);
            layOut(row);
            Rectangle slot = ((JComponent) row.getClientProperty(UnburnedRowMark.SLOT)).getBounds();
            assertTrue(editor.getX() + editor.getWidth() <= slot.x, "the icon sits after the editor");
            assertEquals(UnburnedRowMark.BUTTON_SIZE, revert.getWidth());
        });
    }

    private static void invalidateTree(Container container) {
        for (Component child : container.getComponents()) {
            if (child instanceof Container) {
                invalidateTree((Container) child);
            }
        }
        container.invalidate();
    }

    private static void layOut(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container) {
                layOut((Container) child);
            }
        }
    }

    /** [tag:ram_write_mode] Manual write: a setting ECU RAM does not have yet is outlined, the others not. */
    @Test
    void unwrittenSettingIsOutlined() throws Exception {
        ConfigurationImage ram = burned();
        onPage(burned(), widget -> {
            widget.setRamImage(() -> ram);
            SettingFieldInput.type(find(row(widget, "injectorFlow"), JTextField.class), "470");

            assertTrue(UnburnedRowMark.isUnwrittenMarked(row(widget, "injectorFlow")));
            assertFalse(UnburnedRowMark.isUnwrittenMarked(row(widget, "enableA")));

            // written: RAM now has it, only the burned mark stays
            ram.getByteBuffer(0, 4).putFloat(470);
            widget.refreshUnburnedMarks();
            assertFalse(UnburnedRowMark.isUnwrittenMarked(row(widget, "injectorFlow")));
            assertEquals(Collections.singletonList("injectorFlow"), widget.getUnburnedFieldKeysForTests());

            // Auto: no RAM reference, no outline
            ram.getByteBuffer(0, 4).putFloat(440);
            widget.setRamImage(() -> null);
            assertFalse(UnburnedRowMark.isUnwrittenMarked(row(widget, "injectorFlow")));
        });
    }

    @Test
    void editedSettingIsMarkedWithItsBurnedValue() throws Exception {
        onPage(burned(), widget -> {
            SettingFieldInput.type(find(row(widget, "injectorFlow"), JTextField.class), "470");

            assertEquals(Collections.singletonList("injectorFlow"), widget.getUnburnedFieldKeysForTests());
            String burnedText = UnburnedRowMark.referenceText(row(widget, "injectorFlow"));
            assertTrue(burnedText.startsWith("Burned: 440"), burnedText);
            assertTrue(burnedText.endsWith("cc/min"), burnedText);
        });
    }

    @Test
    void speedChangesAreReportedByStorageAndCannotWrap() throws Exception {
        ConfigurationImage burned = burned();
        burned.getContent()[9] = 0;
        burned.getContent()[16] = 99;
        onPage(burned, widget -> {
            JTextField editor = find(row(widget, "fanSpeed"), JTextField.class);
            AtomicInteger edits = new AtomicInteger();
            widget.setOnConfigChange(image -> edits.incrementAndGet());
            assertEquals("62", editor.getText());
            SettingFieldInput.type(editor, "62.1");
            assertEquals(100, widget.getWorkingImage().getContent()[16]);
            assertEquals(1, edits.get(), "The stored speed changed even though both values display as 62 mph");
            SettingFieldInput.type(editor, "80");
            assertEquals(100, widget.getWorkingImage().getContent()[16], "129 kph does not fit in a signed byte");
            assertEquals(1, edits.get());
        });
    }

    @Test
    void temperatureEditorAndRevertUseTheSelectedUnits() throws Exception {
        ConfigurationImage burned = burned();
        burned.getContent()[9] = 0;
        burned.getByteBuffer(10, 2).putShort((short) 20);
        onPage(burned, widget -> {
            JComponent row = row(widget, "maxAcClt");
            JTextField editor = find(row, JTextField.class);
            assertEquals("68", editor.getText(), "The Imperial row shows Fahrenheit");
            SettingFieldInput.type(editor, "86");
            assertEquals(30, widget.getWorkingImage().getByteBuffer(10, 2).getShort());
            assertEquals("86", editor.getText());
            assertEquals("Burned: 68 F", UnburnedRowMark.referenceText(row));
            find(row, JButton.class, "unburnedRevert").doClick();
            assertEquals("68", editor.getText());
            assertArrayEquals(burned.getContent(), widget.getWorkingImage().getContent());
        });
    }

    @Test
    void unitsGivenByAnExpressionAreShownResolved() throws Exception {
        onPage(burned(), widget -> {
            SettingFieldInput.type(find(row(widget, "cltLow"), JTextField.class), "10");

            assertEquals("Burned: -17.8 C", UnburnedRowMark.referenceText(row(widget, "cltLow")));
        });
    }

    @Test
    void expressionUnitsFollowTheBurnedTune() throws Exception {
        ConfigurationImage burned = burned();
        burned.getByteBuffer(9, 1).put((byte) 0); // imperial
        onPage(burned, widget -> {
            SettingFieldInput.type(find(row(widget, "cltLow"), JTextField.class), "10");

            assertEquals("Burned: -17.8 F", UnburnedRowMark.referenceText(row(widget, "cltLow")));
        });
    }

    @Test
    void settingTypedBackToItsBurnedValueIsUnmarked() throws Exception {
        onPage(burned(), widget -> {
            JTextField flow = find(row(widget, "injectorFlow"), JTextField.class);
            SettingFieldInput.type(flow, "470");
            assertFalse(widget.getUnburnedFieldKeysForTests().isEmpty());

            SettingFieldInput.type(flow, "440");
            assertEquals(Collections.emptyList(), widget.getUnburnedFieldKeysForTests());
        });
    }

    @Test
    void onlyTheToggledOnOffSettingIsMarked() throws Exception {
        onPage(burned(), widget -> {
            find(row(widget, "enableB"), JCheckBox.class).doClick();

            assertEquals(Collections.singletonList("enableB"), widget.getUnburnedFieldKeysForTests());
            assertEquals("Burned: Off", UnburnedRowMark.referenceText(row(widget, "enableB")));
        });
    }

    @Test
    void revertSetsTheBurnedValueBackAndReportsTheEdit() throws Exception {
        ConfigurationImage burned = burned();
        onPage(burned, widget -> {
            AtomicInteger edits = new AtomicInteger();
            widget.setOnConfigChange(image -> edits.incrementAndGet());
            JCheckBox enableA = find(row(widget, "enableA"), JCheckBox.class);
            JCheckBox enableB = find(row(widget, "enableB"), JCheckBox.class);
            enableA.doClick();
            enableB.doClick();
            int before = edits.get();

            find(row(widget, "enableB"), JButton.class, "unburnedRevert").doClick();

            assertFalse(enableB.isSelected());
            assertTrue(enableA.isSelected(), "the setting sharing the word keeps its edit");
            assertEquals(Collections.singletonList("enableA"), widget.getUnburnedFieldKeysForTests());
            assertTrue(edits.get() > before, "a revert is an edit");
        });
    }

    @Test
    void revertRestoresTheExactBurnedValueEvenWhenShownRounded() throws Exception {
        ConfigurationImage burned = burned();
        burned.getByteBuffer(0, 4).putFloat(440.04f); // shown as 440.0 with one digit
        onPage(burned, widget -> {
            SettingFieldInput.type(find(row(widget, "injectorFlow"), JTextField.class), "470");
            find(row(widget, "injectorFlow"), JButton.class, "unburnedRevert").doClick();

            assertEquals(440.04f, widget.getWorkingImage().getByteBuffer(0, 4).getFloat());
            assertEquals(Collections.emptyList(), widget.getUnburnedFieldKeysForTests());
        });
    }

    @Test
    void revertOfADropDownSelectsTheBurnedChoice() throws Exception {
        onPage(burned(), widget -> {
            @SuppressWarnings("unchecked")
            JComboBox<Object> mode = find(row(widget, "injMode"), JComboBox.class);
            mode.setSelectedItem("Batch");
            assertEquals("Burned: Sequential", UnburnedRowMark.referenceText(row(widget, "injMode")));

            find(row(widget, "injMode"), JButton.class, "unburnedRevert").doClick();
            assertEquals("Sequential", mode.getSelectedItem());
            assertEquals(Collections.emptyList(), widget.getUnburnedFieldKeysForTests());
        });
    }

    @Test
    void newBurnedTuneClearsTheMarks() throws Exception {
        AtomicReference<ConfigurationImage> burned = new AtomicReference<>(burned());
        onPage(burned.get(), widget -> {
            widget.setBurnedImage(burned::get);
            SettingFieldInput.type(find(row(widget, "injectorFlow"), JTextField.class), "470");
            assertFalse(widget.getUnburnedFieldKeysForTests().isEmpty());

            burned.set(widget.getWorkingImage().clone()); // as after a burn
            widget.refreshUnburnedMarks();
            assertEquals(Collections.emptyList(), widget.getUnburnedFieldKeysForTests());
        });
    }

    @Test
    void withoutABurnedTuneNothingIsMarked() throws Exception {
        onPage(burned(), widget -> {
            widget.setBurnedImage(null);
            SettingFieldInput.type(find(row(widget, "injectorFlow"), JTextField.class), "470");
            assertEquals(Collections.emptyList(), widget.getUnburnedFieldKeysForTests());
        });
    }

    @Test
    void offlineTheReferenceIsTheLoadedTune() throws Exception {
        ConfigurationImage burned = burned();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.setOfflineMode(true);
            CalibrationDialogWidget widget = new CalibrationDialogWidget(context);
            try {
                IniFileModel ini = ini();
                widget.setBurnedImage(() -> burned);
                widget.update(ini.getDialogs().get("injection"), ini, burned.clone());
                SettingFieldInput.type(find(row(widget, "injectorFlow"), JTextField.class), "470");
                String text = UnburnedRowMark.referenceText(row(widget, "injectorFlow"));
                assertTrue(text.startsWith("Loaded: 440"), text);
                String tooltip = find(row(widget, "injectorFlow"), JButton.class, "unburnedRevert").getToolTipText();
                assertTrue(tooltip.contains("Loaded: 440") && tooltip.contains(UnburnedWording.LOADED.revertTooltip), tooltip);

                context.setOfflineMode(false); // connected: the reference is the burned tune again
                widget.refreshUnburnedMarks();
                text = UnburnedRowMark.referenceText(row(widget, "injectorFlow"));
                assertTrue(text.startsWith("Burned: 440"), text);
            } catch (Throwable t) {
                failure.set(t);
            } finally {
                widget.destroy();
            }
        });
        if (failure.get() != null) {
            throw new AssertionError(failure.get());
        }
    }

    @Test
    void openInTuningHighlightKeepsTheMark() throws Exception {
        onPage(burned(), widget -> {
            SettingFieldInput.type(find(row(widget, "injectorFlow"), JTextField.class), "470");
            assertTrue(widget.highlightField("injectorFlow"));
            assertEquals(Collections.singletonList("injectorFlow"), widget.getUnburnedFieldKeysForTests());
        });
    }

    private static JComponent row(CalibrationDialogWidget widget, String fieldKey) {
        for (Component c : all(widget.getContentPane())) {
            if (c instanceof JComponent && fieldKey.equals(((JComponent) c).getClientProperty("rusefi.fieldKey"))) {
                return (JComponent) c;
            }
        }
        throw new AssertionError("no row " + fieldKey);
    }

    private static <T extends Component> T find(Container parent, Class<T> type) {
        return find(parent, type, null);
    }

    private static <T extends Component> T find(Container parent, Class<T> type, String name) {
        for (Component c : all(parent)) {
            if (type.isInstance(c) && (name == null || name.equals(c.getName()))) {
                return type.cast(c);
            }
        }
        throw new AssertionError("no " + type.getSimpleName() + " " + name);
    }

    private static List<Component> all(Container parent) {
        List<Component> result = new ArrayList<>();
        for (Component c : parent.getComponents()) {
            result.add(c);
            if (c instanceof Container) {
                result.addAll(all((Container) c));
            }
        }
        return result;
    }
}
