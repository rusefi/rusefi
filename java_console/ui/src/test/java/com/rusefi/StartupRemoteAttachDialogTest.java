package com.rusefi;

import com.rusefi.ui.startup.StartupCard;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import javax.swing.text.DefaultEditorKit;
import java.awt.Dialog;
import java.awt.GraphicsEnvironment;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class StartupRemoteAttachDialogTest {
    @Test
    void formatsSupportCredentialsWhileTyping() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        SwingUtilities.invokeAndWait(() -> {
            JTextField code = new JTextField();
            JTextField password = new JTextField();
            JDialog dialog = StartupFrame.createRemoteAttachDialog(null, code, password, () -> {});
            try {
                for (char digit : "123456789".toCharArray()) {
                    code.replaceSelection(String.valueOf(digit));
                }
                for (char character : "a0C789".toCharArray()) {
                    password.replaceSelection(String.valueOf(character));
                }
                assertEquals("123-456-789", code.getText());
                assertEquals("a0C-789", password.getText());

                code.selectAll();
                code.replaceSelection(" 987-654-321 ");
                assertEquals("987-654-321", code.getText());
                code.setCaretPosition(4);
                code.getActionMap().get(DefaultEditorKit.deletePrevCharAction)
                    .actionPerformed(new ActionEvent(code, ActionEvent.ACTION_PERFORMED, ""));
                assertEquals("986-543-21", code.getText());
                code.replaceSelection("7");
                assertEquals("987-654-321", code.getText());

                password.setText("");
                password.replaceSelection("XYZ");
                assertEquals("XYZ-", password.getText());
                password.replaceSelection("-");
                assertEquals("XYZ-", password.getText());
                password.replaceSelection("123");
                assertEquals("XYZ-123", password.getText());
            } finally {
                dialog.dispose();
            }
        });
    }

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
