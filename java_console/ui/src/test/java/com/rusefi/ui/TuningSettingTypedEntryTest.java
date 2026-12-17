package com.rusefi.ui;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileMetaInfoImpl;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.rusefi.ini.reader.IniFileReaderUtil;
import org.junit.jupiter.api.Test;

import javax.swing.Action;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.ActionEvent;
import java.awt.event.FocusEvent;
import java.awt.event.FocusListener;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:setting_entry_accept] Retyping a setting's value, 7000 to 8000 RPM, in its text field. Nothing
 * reaches the tune (or the ECU) until Enter or leaving the field accepts it; Esc and text that is not a
 * number put the shown value back; each accepted value is one undo step.
 */
class TuningSettingTypedEntryTest {
    private static final int LIMIT_OFFSET = 0;

    @Test
    void aSettingFieldWritesOnlyTheAcceptedValue() throws Throwable {
        IniFileModel ini = readIni();
        UIContext context = new UIContext();
        AtomicReference<TuningPane> tuningRef = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                context.setOfflineMode(true);
                context.setIniFileModelForOffline(ini);
                TuningPane tuning = new TuningPane(context);
                tuningRef.set(tuning);
                // 7000 RPM, little-endian U16
                tuning.seedOfflineImage(ConfigurationImageTestHelper.newLittleEndian(new byte[]{0x58, 0x1B}), "limits");
                AtomicReference<JTextField> focus = new AtomicReference<>(settingField(tuning));
                tuning.setFocusOwnerForTests(focus::get);
                JTextField field = focus.get();
                assertEquals("7000", field.getText());

                List<Integer> written = new ArrayList<>();
                context.addConfigImageListener(image -> written.add(limit(ini, image)));

                // backspace the old value away
                for (int i = 0; i < 4; i++) {
                    removeLast(field);
                }
                assertEquals(7000, limit(ini, workingTune(tuning)), "an emptied field leaves the tune as it was");
                assertEquals("error", field.getClientProperty("JComponent.outline"), "and is outlined in red");

                for (String digit : new String[]{"8", "0", "0", "0"}) {
                    append(field, digit);
                }
                assertNull(field.getClientProperty("JComponent.outline"));
                assertTrue(written.isEmpty(), "no keystroke is a tune change: " + written);
                assertEquals(7000, limit(ini, workingTune(tuning)));

                field.postActionEvent(); // Enter
                assertEquals(Arrays.asList(8000), written, "Enter writes the typed value, once");
                assertEquals(8000, limit(ini, workingTune(tuning)));

                field.setText("9000");
                pressKey(field, "ESCAPE");
                assertEquals("8000", field.getText(), "Esc puts the shown value back");
                field.setText("");
                field.postActionEvent();
                assertEquals("8000", field.getText(), "so does accepting text that is not a number");
                assertEquals(Arrays.asList(8000), written);

                field.setText("7500");
                focus.set(null);
                for (FocusListener listener : field.getFocusListeners()) {
                    listener.focusLost(new FocusEvent(field, FocusEvent.FOCUS_LOST, false, null));
                }
                assertEquals(Arrays.asList(8000, 7500), written, "leaving the field accepts the value");

                button(tuning, "Undo").doClick();
                assertEquals(8000, limit(ini, workingTune(tuning)), "each accepted value is one undo step");
                button(tuning, "Undo").doClick();
                assertEquals(7000, limit(ini, workingTune(tuning)));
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

    private static void pressKey(JComponent component, String key) {
        Object name = component.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke(key));
        Action action = name == null ? null : component.getActionMap().get(name);
        assertNotNull(action, "Missing action for " + key);
        assertTrue(action.isEnabled(), key + " is taken by the field");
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

    private static ConfigurationImage workingTune(TuningPane tuning) {
        return tuning.getDialogForTests().getWorkingImage();
    }

    private static int limit(IniFileModel ini, ConfigurationImage image) {
        return (int) Double.parseDouble(ConfigurationImageGetterSetter.getStringValue(
            ini.getAllIniFields().get("rpmLimit"), image));
    }

    private static JTextField settingField(TuningPane tuning) {
        return components(tuning.getContent(), JTextField.class).stream()
            .filter(field -> Boolean.TRUE.equals(field.getClientProperty("rusefi.settingTextEntry")))
            .findFirst()
            .orElseThrow(() -> new AssertionError("the Limits page shows the RPM limit field"));
    }

    private static void append(JTextField field, String text) {
        try {
            field.getDocument().insertString(field.getDocument().getLength(), text, null);
        } catch (BadLocationException e) {
            throw new AssertionError(e);
        }
    }

    private static void removeLast(JTextField field) {
        try {
            field.getDocument().remove(field.getDocument().getLength() - 1, 1);
        } catch (BadLocationException e) {
            throw new AssertionError(e);
        }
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
            + "signature = \"setting-typed-entry-test\"\n"
            + "nPages = 1\npageSize = 2\npageReadCommand = \"r\"\nochBlockSize = 0\npage = 1\n"
            + "rpmLimit = scalar, U16, " + LIMIT_OFFSET + ", \"RPM\", 1, 0, 300, 12000, 0\n"
            + "[Menu]\nmenu = \"Base engine\"\nsubMenu = limits, \"Limits\"\n"
            + "[UserDefined]\n"
            + "dialog = limits, \"Limits\"\nfield = \"RPM limit\", rpmLimit\n";
        try {
            RawIniFile raw = IniFileReaderUtil.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
            return IniFileReaderUtil.readIniFile(raw, "setting-typed-entry-test.ini", new IniFileMetaInfoImpl(raw));
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }
}
