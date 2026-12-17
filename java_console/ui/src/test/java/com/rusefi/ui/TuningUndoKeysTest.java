package com.rusefi.ui;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileMetaInfoImpl;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ui.widgets.tune.SettingFieldInput;
import org.junit.jupiter.api.Test;

import javax.swing.Action;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:tune_undo_keys] Ctrl+Z / Ctrl+Y / Ctrl+Shift+Z (and Cmd) press the tune's Undo / Redo wherever those
 * buttons are shown, and pass the key on when there is nothing to do. Headless, so a key is pressed the way
 * Swing does for a window-wide binding: its action runs only when enabled.
 */
class TuningUndoKeysTest {
    private static final String B6 = "B6 Low Side output";
    private static final String B7 = "B7 Low Side output";
    private static final KeyStroke CTRL_Z = KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK);
    private static final KeyStroke CTRL_Y = KeyStroke.getKeyStroke(KeyEvent.VK_Y, InputEvent.CTRL_DOWN_MASK);
    private static final KeyStroke CTRL_SHIFT_Z = KeyStroke.getKeyStroke(KeyEvent.VK_Z,
        InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK);
    private static final KeyStroke CMD_Z = KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.META_DOWN_MASK);

    @Test
    void keysUndoAndRedoTheTuneOnTheTuningToolbar() throws Throwable {
        withTuning((tuning, ini) -> {
            JComponent toolbar = keyHost(tuning.getContent());
            assertFalse(press(toolbar, CTRL_Z), "nothing to undo: the key is passed on");
            assertFalse(press(toolbar, CTRL_Y), "nothing to redo: the key is passed on");

            pickFan(tuning, B6);
            // pressed at once, while the edit is still within its idle window
            assertTrue(press(toolbar, CTRL_Z), "a fresh edit is undoable straight away");
            assertEquals(B7, fan(ini, tuning), "Ctrl+Z undoes the edit");
            assertTrue(button(tuning.getContent(), "Redo").isEnabled());

            assertTrue(press(toolbar, CTRL_Y));
            assertEquals(B6, fan(ini, tuning), "Ctrl+Y redoes it");

            assertTrue(press(toolbar, CMD_Z));
            assertEquals(B7, fan(ini, tuning), "Cmd+Z undoes too");
            assertTrue(press(toolbar, CTRL_SHIFT_Z));
            assertEquals(B6, fan(ini, tuning), "Ctrl+Shift+Z redoes too");
            assertFalse(press(toolbar, CTRL_Y), "nothing left to redo");
        });
    }

    @Test
    void gaugesCopyFollowsItsCondition() throws Throwable {
        withTuning((tuning, ini) -> {
            AtomicBoolean arranging = new AtomicBoolean(true);
            JComponent mirror = tuning.createMirrorTuneControls(() -> !arranging.get());
            JComponent keys = keyHost(mirror);

            pickFan(tuning, B6);
            assertFalse(press(keys, CTRL_Z), "while gauges are arranged, Ctrl+Z is left to the layout");
            assertEquals(B6, fan(ini, tuning));

            arranging.set(false);
            assertTrue(press(keys, CTRL_Z));
            assertEquals(B7, fan(ini, tuning), "otherwise it undoes the tune, as the copied Undo button does");
            assertTrue(press(keys, CTRL_Y));
            assertEquals(B6, fan(ini, tuning));
        });
    }

    /**
     * [tag:undo_timeline] The keys take back the most recent change, a tune value or a gauge edit, and say
     * what they undid; Redo brings steps back in the order they were undone.
     */
    @Test
    void keysFollowOneOrderAcrossTheTuneAndGaugeEdits() throws Throwable {
        withTuning((tuning, ini, context) -> {
            JComponent toolbar = keyHost(tuning.getContent());
            pickFan(tuning, B6);
            UndoTimelineTest.FakeSource gauges = new UndoTimelineTest.FakeSource(context.undoTimeline, "gauge moved");
            gauges.edit();

            assertTrue(press(toolbar, CTRL_Z));
            assertTrue(gauges.undo.isEmpty(), "the gauge edit was the most recent");
            assertEquals(B6, fan(ini, tuning), "the tune is untouched");
            assertTrue(stateText(tuning).contains("Undid: gauge moved"), stateText(tuning));

            assertTrue(press(toolbar, CTRL_Z));
            assertEquals(B7, fan(ini, tuning), "then the tune change");
            assertTrue(stateText(tuning).contains("Undid: tune change"), stateText(tuning));

            assertTrue(press(toolbar, CTRL_Y));
            assertEquals(B6, fan(ini, tuning), "the last undone comes back first");
            assertFalse(gauges.undo.size() > 0);
            assertTrue(press(toolbar, CTRL_Y));
            assertEquals(1, gauges.undo.size(), "then the gauge edit");
            assertTrue(stateText(tuning).contains("Redid: gauge moved"), stateText(tuning));
            assertFalse(press(toolbar, CTRL_Y), "nothing left to redo");
            context.undoTimeline.unregister(gauges);
        });
    }

    @Test
    void theTuningToolbarLeavesTheOrderWhenItsTabGoes() throws Throwable {
        withTuning((tuning, ini, context) -> {
            pickFan(tuning, B6);
            assertNotNull(context.undoTimeline.next(true));
            tuning.destroy();
            assertNull(context.undoTimeline.next(true), "a destroyed tab's tune history is not reached");
        });
    }

    private static String stateText(TuningPane tuning) {
        StringBuilder text = new StringBuilder();
        for (javax.swing.JLabel label : components(tuning.getContent(), javax.swing.JLabel.class)) {
            if (label.getText() != null) {
                text.append(label.getText()).append(" | ");
            }
        }
        return text.toString();
    }

    /** Edit › Undo / Redo press the toolbar's buttons, follow their state and show the keys. */
    @Test
    void editMenuActionsFollowTheButtons() throws Throwable {
        withTuning((tuning, ini) -> {
            Action undo = tuning.createUndoMenuAction();
            Action redo = tuning.createRedoMenuAction();
            assertEquals(CTRL_Z, undo.getValue(Action.ACCELERATOR_KEY));
            assertEquals(CTRL_Y, redo.getValue(Action.ACCELERATOR_KEY));
            assertFalse(undo.isEnabled());
            assertFalse(redo.isEnabled());

            pickFan(tuning, B6);
            assertTrue(undo.isEnabled(), "an edit enables Undo");
            undo.actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, null));
            assertEquals(B7, fan(ini, tuning));
            assertFalse(undo.isEnabled());
            assertTrue(redo.isEnabled());
            redo.actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, null));
            assertEquals(B6, fan(ini, tuning));
        });
    }

    @Test
    void tooltipsNameTheKeys() throws Throwable {
        withTuning((tuning, ini) -> {
            assertTrue(button(tuning.getContent(), "Undo").getToolTipText().contains("Ctrl+Z"));
            assertTrue(button(tuning.getContent(), "Redo").getToolTipText().contains("Ctrl+Y"));
        });
    }

    /**
     * [tag:setting_entry_accept] Ctrl+Z in a setting field still being typed in puts back the shown value; once
     * accepted, each value is an undo step of its own, however quickly the next edit follows.
     */
    @Test
    void ctrlZWhileTypingPutsTheValueBackAndEachAcceptedValueIsOneStep() throws Throwable {
        withTuning((tuning, ini) -> {
            JComponent keys = keyHost(tuning.getContent());
            JTextField field = settingField(tuning);
            tuning.setFocusOwnerForTests(() -> field);

            field.setText("4");
            assertTrue(pressInField(field, CTRL_Z), "Ctrl+Z while typing is taken by the field");
            assertEquals("90", field.getText(), "and puts the shown value back");
            assertEquals(90, idle(ini, tuning));
            assertFalse(button(tuning.getContent(), "Undo").isEnabled(), "nothing reached the tune");
            assertFalse(pressInField(field, CTRL_Z), "with nothing typed, the key goes on to the tune");

            // well within the toolbar's idle window, which would merge other edits
            SettingFieldInput.type(field, "4");
            SettingFieldInput.type(settingField(tuning), "42");
            pickFan(tuning, B6);
            assertEquals(42, idle(ini, tuning));

            assertTrue(press(keys, CTRL_Z));
            assertEquals(B7, fan(ini, tuning), "picking another setting is a step of its own");
            assertEquals(42, idle(ini, tuning));
            assertTrue(press(keys, CTRL_Z));
            assertEquals(4, idle(ini, tuning), "each accepted value is one step");
            assertTrue(press(keys, CTRL_Z));
            assertEquals(90, idle(ini, tuning));
            assertTrue(press(keys, CTRL_Y));
            assertEquals(4, idle(ini, tuning));
        });
    }

    /** As Swing does for a key bound on the focused field: true when the field's action ran. */
    private static boolean pressInField(JTextField field, KeyStroke key) {
        Object name = field.getInputMap(JComponent.WHEN_FOCUSED).get(key);
        Action action = name == null ? null : field.getActionMap().get(name);
        if (action == null || !action.isEnabled()) {
            return false;
        }
        action.actionPerformed(new ActionEvent(field, ActionEvent.ACTION_PERFORMED, null));
        return true;
    }

    private static JTextField settingField(TuningPane tuning) {
        return components(tuning.getContent(), JTextField.class).stream()
            .filter(field -> Boolean.TRUE.equals(field.getClientProperty("rusefi.settingTextEntry")))
            .findFirst()
            .orElseThrow(() -> new AssertionError("the Fan page shows the Idle duty field"));
    }

    private static int idle(IniFileModel ini, TuningPane tuning) {
        ConfigurationImage image = tuning.getDialogForTests().getWorkingImage();
        return (int) Double.parseDouble(ConfigurationImageGetterSetter.getStringValue(
            ini.getAllIniFields().get("idleDuty"), image));
    }

    private interface TuningCheck {
        void run(TuningPane tuning, IniFileModel ini);
    }

    private interface TuningContextCheck {
        void run(TuningPane tuning, IniFileModel ini, UIContext context);
    }

    private static void withTuning(TuningCheck check) throws Throwable {
        withTuning((TuningContextCheck) (tuning, ini, context) -> check.run(tuning, ini));
    }

    private static void withTuning(TuningContextCheck check) throws Throwable {
        IniFileModel ini = readIni();
        UIContext context = new UIContext();
        AtomicReference<TuningPane> tuningRef = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                context.setOfflineMode(true);
                context.setIniFileModelForOffline(ini);
                TuningPane tuning = new TuningPane(context);
                tuningRef.set(tuning);
                // fan on B7 as loaded
                tuning.seedOfflineImage(ConfigurationImageTestHelper.newLittleEndian(new byte[]{2, 90}), "fanSettings");
                check.run(tuning, ini, context);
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

    /** As Swing does for a window-wide binding: true when the key's action ran. */
    private static boolean press(JComponent host, KeyStroke key) {
        Object name = host.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(key);
        assertNotNull(name, key + " is bound");
        Action action = host.getActionMap().get(name);
        if (action == null || !action.isEnabled()) {
            return false;
        }
        action.actionPerformed(new ActionEvent(host, ActionEvent.ACTION_PERFORMED, null));
        return true;
    }

    private static JComponent keyHost(Component root) {
        for (JComponent component : components(root, JComponent.class)) {
            if (component.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(CTRL_Z) != null) {
                return component;
            }
        }
        throw new AssertionError("no component binds Ctrl+Z");
    }

    private static void pickFan(TuningPane tuning, String pin) {
        JComboBox<?> fanSelector = components(tuning.getContent(), JComboBox.class).stream()
            .filter(combo -> B7.equals(combo.getSelectedItem()) || B6.equals(combo.getSelectedItem()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("the Fan page shows its pin selector"));
        fanSelector.setSelectedItem(pin);
    }

    private static String fan(IniFileModel ini, TuningPane tuning) {
        ConfigurationImage image = tuning.getDialogForTests().getWorkingImage();
        return ConfigurationImageGetterSetter.getStringValue(ini.getAllIniFields().get("fanPin"), image)
            .replace("\"", "");
    }

    private static JButton button(Component root, String text) {
        for (JButton button : components(root, JButton.class)) {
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

    private static IniFileModel readIni() throws Throwable {
        String text = "[Constants]\n"
            + "signature = \"tuning-undo-keys-test\"\n"
            + "nPages = 1\npageSize = 2\npageReadCommand = \"r\"\nochBlockSize = 0\npage = 1\n"
            + "fanPin = bits, U08, 0, [0:1], \"NONE\", \"" + B6 + "\", \"" + B7 + "\"\n"
            + "idleDuty = scalar, U08, 1, \"%\", 1, 0, 0, 100, 0\n"
            + "[Menu]\nmenu = \"Setup\"\nsubMenu = fanSettings, \"Fan\"\n"
            + "[UserDefined]\n"
            + "dialog = fanSettings, \"Fan\"\nfield = \"Fan output\", fanPin\nfield = \"Idle duty\", idleDuty\n";
        RawIniFile raw = IniFileReaderUtil.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        return IniFileReaderUtil.readIniFile(raw, "tuning-undo-keys-test.ini", new IniFileMetaInfoImpl(raw));
    }
}
