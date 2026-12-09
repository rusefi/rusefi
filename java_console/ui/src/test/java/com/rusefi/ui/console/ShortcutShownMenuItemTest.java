package com.rusefi.ui.console;

import org.junit.jupiter.api.Test;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** [tag:tune_undo_keys] Edit › Undo shows Ctrl+Z but leaves the key to the bindings where the tune is shown. */
class ShortcutShownMenuItemTest {
    @Test
    void showsTheAcceleratorWithoutActingOnIt() {
        AtomicInteger runs = new AtomicInteger();
        KeyStroke ctrlZ = KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK);
        Action undo = new AbstractAction("Undo") {
            @Override
            public void actionPerformed(ActionEvent e) {
                runs.incrementAndGet();
            }
        };
        undo.putValue(Action.ACCELERATOR_KEY, ctrlZ);
        ShortcutShownMenuItem item = new ShortcutShownMenuItem();
        item.setAction(undo);
        assertEquals(ctrlZ, item.getAccelerator(), "the menu shows Ctrl+Z");

        KeyEvent press = new KeyEvent(item, KeyEvent.KEY_PRESSED, 0, InputEvent.CTRL_DOWN_MASK,
            KeyEvent.VK_Z, KeyEvent.CHAR_UNDEFINED);
        assertFalse(item.processKeyBinding(ctrlZ, press, JComponent.WHEN_IN_FOCUSED_WINDOW, true));
        assertEquals(0, runs.get(), "the key is not taken by the menu");

        item.doClick(0);
        assertEquals(1, runs.get(), "a click still runs it");

        PlainItem plain = new PlainItem();
        plain.setAction(undo);
        assertTrue(plain.processKeyBinding(ctrlZ, press, JComponent.WHEN_IN_FOCUSED_WINDOW, true),
            "whereas a plain menu item takes its accelerator");
        assertEquals(2, runs.get());
    }

    private static final class PlainItem extends javax.swing.JMenuItem {
        @Override
        protected boolean processKeyBinding(KeyStroke stroke, KeyEvent event, int condition, boolean pressed) {
            return super.processKeyBinding(stroke, event, condition, pressed);
        }
    }
}
