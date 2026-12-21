package com.rusefi.ui.console;

import javax.swing.JMenuItem;
import javax.swing.KeyStroke;
import java.awt.event.KeyEvent;

/**
 * A menu item that shows its accelerator without acting on it. A menu bar takes an accelerator anywhere in
 * the window; Edit › Undo's Ctrl+Z must not, or it would undo the tune from any tab and while typing in
 * any text box. Its keys are bound where the tune is on screen instead ([tag:tune_undo_keys]).
 */
class ShortcutShownMenuItem extends JMenuItem {
    @Override
    protected boolean processKeyBinding(KeyStroke stroke, KeyEvent event, int condition, boolean pressed) {
        KeyStroke accelerator = getAccelerator();
        if (accelerator != null && accelerator.getKeyCode() == stroke.getKeyCode()
            && accelerator.getModifiers() == stroke.getModifiers()) {
            return false;
        }
        return super.processKeyBinding(stroke, event, condition, pressed);
    }
}
