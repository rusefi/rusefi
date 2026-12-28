package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.io.LinkManager;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.util.UiUtils;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Pasting an unlock code into a page's PC string field, as copied from an e-mail or a text file. */
class PastedCodeTest {
    private static final String INI = "[PcVariables]\n"
        + "entitlementCode = string, ASCII, 12, 12, noMsqSave\n"
        + "[ControllerCommands]\n"
        + "cmd_apply_entitlement = \"Eapplyentitlement\\x20\\$entitlementCode\"\n"
        + "[UserDefined]\n"
        + "dialog = entitlements, \"Entitlements\"\n"
        + "field = \"Unlock code\", entitlementCode\n"
        + "commandButton = \"Apply Code\", cmd_apply_entitlement\n";
    private static final String SENT = "applyentitlement ABCD-1234";

    @Test
    void aPlainCode() throws Throwable {
        assertEquals(List.of(SENT), applied("ABCD-1234"));
    }

    @Test
    void aCodeWithItsLineEnd() throws Throwable {
        assertEquals(List.of(SENT), applied("ABCD-1234\n"));
        assertEquals(List.of(SENT), applied("ABCD-1234\r\n"));
        assertEquals(List.of("applyentitlement ABCD-1234-56"), applied("\nABCD-1234-56\n"),
            "a code as long as the field keeps its last letters");
    }

    @Test
    void aCodeWithSpacesAround() throws Throwable {
        assertEquals(List.of(SENT), applied(" ABCD-1234 "));
    }

    @Test
    void aBlankCodeIsNotSent() throws Throwable {
        assertEquals(List.of(), applied(" \n"));
    }

    /** The commands sent to the ECU by Apply Code after pasting {@code clipboard}. */
    private static List<String> applied(String clipboard) throws Throwable {
        IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(INI.getBytes(StandardCharsets.US_ASCII))),
            "entitlements.ini", mock(IniFileMetaInfo.class));
        BinaryProtocol protocol = mock(BinaryProtocol.class);
        LinkManager link = mock(LinkManager.class);
        doAnswer(call -> {
            call.getArgument(0, Runnable.class).run();
            return null;
        }).when(link).submit(any(Runnable.class));
        Throwable[] failure = new Throwable[1];
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = spy(new UIContext());
            doReturn(protocol).when(context).getBinaryProtocol();
            doReturn(link).when(context).getLinkManager();
            context.iniFileState.setIniFileModelForTest(ini);
            CalibrationDialogWidget widget = new CalibrationDialogWidget(context);
            try {
                widget.update("entitlements", ini, ConfigurationImageTestHelper.newLittleEndian(new byte[]{42}));
                JTextField editor = null;
                JButton apply = null;
                for (Component component : UiUtils.getAllComponents(widget.getContentPane())) {
                    if (component instanceof JLabel && "Unlock code".equals(((JLabel) component).getText())) {
                        editor = (JTextField) ((JLabel) component).getLabelFor();
                    } else if (component instanceof JButton && "Apply Code".equals(((JButton) component).getText())) {
                        apply = (JButton) component;
                    }
                }
                // the way Ctrl+V pastes, without the system clipboard
                assertTrue(editor.getTransferHandler().importData(
                    new TransferHandler.TransferSupport(editor, new StringSelection(clipboard))));
                apply.doClick();
            } catch (Throwable t) {
                failure[0] = t;
            } finally {
                widget.destroy();
            }
        });
        if (failure[0] != null) {
            throw failure[0];
        }
        ArgumentCaptor<byte[]> sent = ArgumentCaptor.forClass(byte[].class);
        verify(protocol, atLeast(0)).executeCommand(anyChar(), sent.capture(), anyString());
        return sent.getAllValues().stream().map(bytes -> new String(bytes, StandardCharsets.US_ASCII))
            .collect(Collectors.toList());
    }
}
