package com.rusefi;

import com.rusefi.ui.startup.StartupCard;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.Dialog;
import java.awt.GraphicsEnvironment;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class StartupRemoteAttachDialogTest {
    @Test
    void attachesOnlyOnConnectFromTheFullScreenCard() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        SwingUtilities.invokeAndWait(() -> {
            AtomicBoolean connected = new AtomicBoolean();
            JTextField code = new JTextField("123-456-789");
            JTextField password = new JTextField("A0C-789");
            JDialog dialog = StartupFrame.createRemoteAttachDialog(null, code, password, () -> connected.set(true));
            try {
                dialog.addNotify();
                assertEquals("Attach to Remote ECU", dialog.getTitle());
                assertEquals(Dialog.ModalityType.APPLICATION_MODAL, dialog.getModalityType());
                assertEquals(dialog.getGraphicsConfiguration().getBounds(), dialog.getBounds());
                assertInstanceOf(StartupCard.class, dialog.getContentPane().getComponent(0));
                assertEquals("Noto Sans Mono", password.getFont().getFamily());
                assertEquals("A0C-789", password.getText());
                assertEquals("Connect", dialog.getRootPane().getDefaultButton().getText());
                KeyStroke escape = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0);
                dialog.getRootPane().getActionForKeyStroke(escape)
                    .actionPerformed(new ActionEvent(dialog, ActionEvent.ACTION_PERFORMED, "Escape"));
                assertFalse(connected.get());
                assertFalse(dialog.isDisplayable());
            } finally {
                dialog.dispose();
            }

            JDialog submit = StartupFrame.createRemoteAttachDialog(null, new JTextField(), new JTextField(),
                () -> connected.set(true));
            try {
                submit.addNotify();
                submit.getRootPane().getDefaultButton().doClick();
                assertTrue(connected.get());
                assertFalse(submit.isDisplayable());
            } finally {
                submit.dispose();
            }
        });
    }
}
