package com.rusefi.ui.lua;

import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.StringIniField;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.util.UiUtils;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LuaWriteTransferTest {
    @Test void singleCharacterEditWritesOnlyChangedBytes() throws Exception {
        exercise("print(\"a\")\n", "print(\"b\")\n", 1);
    }

    @Test void shorteningClearsTheOldScriptSuffix() throws Exception {
        exercise("print(\"a long script\")\n", "", "print(\"a long script\")\n".length());
    }

    @Test void unchangedScriptStillRestartsLuaWithoutWritingRam() throws Exception {
        exercise("print(\"same\")\n", "print(\"same\")\n", 0);
    }

    @Test void clearsStaleBytesAfterTheExistingTerminator() throws Exception {
        exercise("print(\"a\")\0stale", "print(\"a\")", 5);
    }

    private static void exercise(String initial, String edited, int expectedBytes) throws Exception {
        int size = 40000;
        StringIniField field = new StringIniField("luaScript", 4, size);
        field.setPageIndex(0x400);
        IniFileModel ini = mock(IniFileModel.class);
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(ini.findIniField("LUASCRIPT")).thenReturn(Optional.of(field));
        when(ini.getMetaInfo()).thenReturn(meta);
        when(meta.getnPages()).thenReturn(2);
        when(meta.getPageIdentifier(1)).thenReturn(0x400);
        when(meta.getPageSize(1)).thenReturn(size + 8);
        byte[] ram = new byte[size + 8];
        Arrays.fill(ram, 0, 4, (byte) 0x55);
        Arrays.fill(ram, size + 4, ram.length, (byte) 0x66);
        System.arraycopy(initial.getBytes(StandardCharsets.US_ASCII), 0, ram, 4, initial.length());
        byte[] expected = ram.clone();
        Arrays.fill(expected, 4, size + 4, (byte) 0);
        System.arraycopy(edited.getBytes(StandardCharsets.US_ASCII), 0, expected, 4, edited.length());
        BinaryProtocol protocol = mock(BinaryProtocol.class);
        when(protocol.getIniFileNullable()).thenReturn(ini);
        when(protocol.getWireByteOrder()).thenReturn(ByteOrder.LITTLE_ENDIAN);
        when(protocol.readFromPage(0x400, 0, ram.length)).thenAnswer(call -> ram.clone());
        AtomicInteger written = new AtomicInteger();
        AtomicInteger resets = new AtomicInteger();
        doAnswer(call -> {
            byte[] bytes = call.getArgument(0);
            int source = call.getArgument(1);
            int destination = call.getArgument(2);
            int length = call.getArgument(3);
            System.arraycopy(bytes, source, ram, destination, length);
            written.addAndGet(length);
            return null;
        }).when(protocol).writeInBlocks(any(byte[].class), anyInt(), anyInt(), anyInt(), eq(0x400));
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.getLinkManager().setBinaryProtocolForTests(protocol);
            try {
                LuaScriptPanel panel = new LuaScriptPanel(context, new Node(), Runnable::run, listener -> {}, command -> {
                    assertEquals("luareset", command);
                    assertArrayEquals(expected, ram, "Complete edited field and neighboring bytes must match before reset");
                    resets.incrementAndGet();
                });
                ((RSyntaxTextArea) panel.getZoomableText()[0]).setText(edited);
                JButton write = null;
                for (Component child : UiUtils.getAllComponents(panel.getPanel())) {
                    if (child instanceof JButton && LuaScriptPanel.WRITE.equals(((JButton) child).getAccessibleContext().getAccessibleName())) {
                        write = (JButton) child;
                    }
                }
                assertNotNull(write);
                write.doClick(0);
                assertEquals(expectedBytes, written.get());
                assertEquals(1, resets.get());
                verify(protocol, never()).burn();
                verify(protocol, never()).burnPage(anyInt());
            } finally {
                context.getLinkManager().setNotifyGlobalStatusOnClose(false).close();
            }
        });
    }
}
