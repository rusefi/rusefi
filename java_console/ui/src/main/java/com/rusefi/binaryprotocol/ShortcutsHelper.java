package com.rusefi.binaryprotocol;

import com.rusefi.ui.UIContext;

import javax.swing.*;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.function.BooleanSupplier;

public class ShortcutsHelper {
    public static void installConnectAndDisconnect(UIContext uiContext, JComponent control,
                                                   BooleanSupplier connectionActionsAllowed) {
        KeyStroke disconnectKeyStroke = KeyStroke.getKeyStroke(KeyEvent.VK_D, InputEvent.CTRL_MASK);
        KeyStroke connectKeyStroke = KeyStroke.getKeyStroke(KeyEvent.VK_R, InputEvent.CTRL_MASK);
        installKeyAction(connectKeyStroke, "connectCommand", control, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                // [tag:ram_write_mode] a reconnect drops the session, unwritten values with it
                runIfAllowed(connectionActionsAllowed,
                    () -> uiContext.confirmUnwrittenChanges("reconnect", () -> reconnect(uiContext)));
            }
        });

        installKeyAction(disconnectKeyStroke, "disconnectCommand", control, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                runIfAllowed(connectionActionsAllowed,
                    () -> uiContext.confirmUnwrittenChanges("disconnect", () -> disconnect(uiContext)));
            }
        });
    }

    public static void reconnect(UIContext uiContext) {
        uiContext.getLinkManager().reconnect();
    }

    public static void disconnect(UIContext uiContext) {
        uiContext.getLinkManager().disconnect();
    }

    static void runIfAllowed(BooleanSupplier allowed, Runnable action) {
        if (allowed.getAsBoolean()) {
            action.run();
        }
    }

    public static void installKeyAction(KeyStroke undoKeyStroke, String actionName, JComponent control, AbstractAction action) {
        control.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(undoKeyStroke, actionName);
        control.getActionMap().put(actionName, action);
    }
}
