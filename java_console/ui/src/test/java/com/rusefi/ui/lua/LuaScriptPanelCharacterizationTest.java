package com.rusefi.ui.lua;

import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.field.StringIniField;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.MessagesCentral;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.ui.UIContext;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LuaScriptPanelCharacterizationTest {
    private static final String ECU_SCRIPT = "-- scriptname script.lua\nreturn 'from ECU'\n";
    private static final String DISK_SCRIPT = "-- scriptname script.lua\nreturn 'from disk'\n";
    private static final String REFRESHED_SCRIPT = "-- scriptname script.lua\nreturn 'refreshed ECU'\n";

    @TempDir
    Path tempDir;
    private final List<Harness> harnesses = new ArrayList<>();

    @AfterEach
    void closeContexts() {
        for (Harness harness : harnesses) {
            harness.context.getLinkManager().setNotifyGlobalStatusOnClose(false).close();
        }
    }

    private Harness harness(BinaryProtocol protocol, Node config, boolean connected) throws Exception {
        Harness harness = new Harness(protocol, config, connected);
        harnesses.add(harness);
        return harness;
    }

    @Test
    void reloadFromDisk() throws Exception {
        Node config = new Node();
        config.setProperty("SCRIPT_FOLDER", tempDir.toString());
        Files.write(tempDir.resolve("script.lua"), DISK_SCRIPT.getBytes(StandardCharsets.US_ASCII));
        TestProtocol testProtocol = new TestProtocol();
        IniFileMetaInfo meta = mock(IniFileMetaInfo.class);
        when(meta.getnPages()).thenReturn(2);
        when(meta.getPageIdentifier(1)).thenReturn(testProtocol.field.getPageIndex());
        when(meta.getPageSize(1)).thenReturn(testProtocol.field.getSize());
        when(testProtocol.ini.getMetaInfo()).thenReturn(meta);
        when(testProtocol.protocol.getWireByteOrder()).thenReturn(java.nio.ByteOrder.LITTLE_ENDIAN);
        when(testProtocol.protocol.readFromPage(testProtocol.field.getPageIndex(), 0, testProtocol.field.getSize()))
            .thenReturn(scriptBytes(ECU_SCRIPT, testProtocol.field.getSize()));
        Harness harness = harness(testProtocol.protocol, config, false);
        SwingUtilities.invokeAndWait(() -> editor(harness.panel).setText(ECU_SCRIPT));

        SwingUtilities.invokeAndWait(() ->
            ((JMenuItem) harness.panel.createMoreMenu().getComponent(3)).doClick());
        harness.runPendingCommunicationTasks();

        AtomicReference<String> visibleText = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> visibleText.set(editor(harness.panel).getText()));
        assertEquals(DISK_SCRIPT, visibleText.get(), "The reload action updates the editor from disk");

        org.mockito.ArgumentCaptor<byte[]> transmitted =
            org.mockito.ArgumentCaptor.forClass(byte[].class);
        org.mockito.ArgumentCaptor<Integer> source = org.mockito.ArgumentCaptor.forClass(Integer.class);
        org.mockito.ArgumentCaptor<Integer> destination = org.mockito.ArgumentCaptor.forClass(Integer.class);
        org.mockito.ArgumentCaptor<Integer> count = org.mockito.ArgumentCaptor.forClass(Integer.class);
        verify(testProtocol.protocol).writeInBlocks(transmitted.capture(), source.capture(),
            destination.capture(), count.capture(), eq(testProtocol.field.getPageIndex()));
        byte[] updated = scriptBytes(ECU_SCRIPT, testProtocol.field.getSize());
        System.arraycopy(transmitted.getValue(), source.getValue(), updated,
            destination.getValue() - testProtocol.field.getOffset(), count.getValue());
        org.junit.jupiter.api.Assertions.assertArrayEquals(scriptBytes(DISK_SCRIPT, testProtocol.field.getSize()), updated);
        String sent = new String(updated, StandardCharsets.US_ASCII);
        assertTrue(sent.startsWith(DISK_SCRIPT), "Reload transmits the same script displayed in the editor");
        assertFalse(sent.startsWith(ECU_SCRIPT));
    }

    @Test
    void burningLuaOnASecondaryPageUsesItsWirePage() throws Exception {
        TestProtocol testProtocol = new TestProtocol();
        when(testProtocol.protocol.burnPage(testProtocol.field.getPageIndex())).thenReturn(true);
        Harness harness = harness(testProtocol.protocol, new Node(), false);

        SwingUtilities.invokeAndWait(() -> button(harness.panel, LuaScriptPanel.BURN).doClick(0));
        harness.runPendingCommunicationTasks();

        verify(testProtocol.protocol).burnPage(testProtocol.field.getPageIndex());
        org.mockito.Mockito.verify(testProtocol.protocol, org.mockito.Mockito.never()).burn();
    }

    @Test
    void burningLuaOnPageZeroKeepsTheMainPageBurnPath() throws Exception {
        TestProtocol testProtocol = new TestProtocol();
        testProtocol.field.setPageIndex(0);
        Harness harness = harness(testProtocol.protocol, new Node(), false);

        SwingUtilities.invokeAndWait(() -> button(harness.panel, LuaScriptPanel.BURN).doClick(0));
        harness.runPendingCommunicationTasks();

        verify(testProtocol.protocol).burn();
        org.mockito.Mockito.verify(testProtocol.protocol, org.mockito.Mockito.never()).burnPage(0);
    }

    @Test
    void burningWithoutALuaFieldDoesNotBurnTheMainPage() throws Exception {
        TestProtocol testProtocol = new TestProtocol();
        when(testProtocol.protocol.getIniFileNullable()).thenReturn(null);
        Harness harness = harness(testProtocol.protocol, new Node(), false);

        SwingUtilities.invokeAndWait(() -> button(harness.panel, LuaScriptPanel.BURN).doClick(0));
        harness.runPendingCommunicationTasks();

        verify(testProtocol.protocol, org.mockito.Mockito.never()).burn();
        verify(testProtocol.protocol, org.mockito.Mockito.never()).burnPage(anyInt());
    }

    @Test
    void rejectedLuaPageBurnIsReported() throws Exception {
        TestProtocol testProtocol = new TestProtocol();
        Harness harness = harness(testProtocol.protocol, new Node(), false);
        AtomicReference<String> error = new AtomicReference<>();
        MessagesCentral.MessageListener listener = (source, message) -> {
            if (source == LuaScriptPanel.class && message.startsWith("Couldn't burn the Lua script:")) {
                error.set(message);
            }
        };
        MessagesCentral central = MessagesCentral.getInstance();
        central.addListener(listener);
        try {
            SwingUtilities.invokeAndWait(() -> button(harness.panel, LuaScriptPanel.BURN).doClick(0));
            harness.runPendingCommunicationTasks();
            flushEdt();

            assertEquals("Couldn't burn the Lua script: The ECU didn't confirm the burn. The script may be lost at power off.", error.get());
            verify(testProtocol.protocol, org.mockito.Mockito.never()).burn();
        } finally {
            central.removeListener(listener);
        }
    }

    @Test
    void reconnectRefreshWithUnwrittenEdits() throws Exception {
        refreshWithUnwrittenEdits(true);
    }

    @Test
    void cleanReconnectRefreshUpdatesEditor() throws Exception {
        TestProtocol testProtocol = new TestProtocol();
        when(testProtocol.protocol.readFromPage(eq(testProtocol.field.getPageIndex()),
            eq(testProtocol.field.getOffset()), eq(testProtocol.field.getSize())))
            .thenReturn(scriptBytes(ECU_SCRIPT, testProtocol.field.getSize()),
                scriptBytes(REFRESHED_SCRIPT, testProtocol.field.getSize()));

        Harness harness = harness(testProtocol.protocol, new Node(), true);
        harness.runPendingCommunicationTasks();
        flushEdt();

        harness.statusListener.onConnectionStatus(false);
        harness.runPendingCommunicationTasks();
        harness.statusListener.onConnectionStatus(true);
        harness.runPendingCommunicationTasks();
        flushEdt();

        AtomicReference<String> visibleText = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> visibleText.set(editor(harness.panel).getText()));
        assertEquals(REFRESHED_SCRIPT, visibleText.get(),
            "A clean editor should still accept the refreshed ECU script");
        verify(testProtocol.protocol, org.mockito.Mockito.times(2)).readFromPage(
            testProtocol.field.getPageIndex(), testProtocol.field.getOffset(), testProtocol.field.getSize());
    }

    @Test
    void editorIsReadOnlyAndSaysSoUntilTheFirstScriptArrives() throws Exception {
        TestProtocol testProtocol = new TestProtocol();
        when(testProtocol.protocol.readFromPage(eq(testProtocol.field.getPageIndex()),
            eq(testProtocol.field.getOffset()), eq(testProtocol.field.getSize())))
            .thenReturn(scriptBytes(ECU_SCRIPT, testProtocol.field.getSize()),
                scriptBytes(REFRESHED_SCRIPT, testProtocol.field.getSize()));

        Harness harness = harness(testProtocol.protocol, new Node(), true);
        AtomicReference<java.awt.Color> editable = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            RSyntaxTextArea editor = editor(harness.panel);
            JLabel waiting = waitingLabel(harness.panel);
            assertFalse(editor.isEditable(), "No typing into a script that has not arrived");
            assertTrue(waiting.isVisible());
            assertEquals(LuaTextEditor.WAITING_FOR_CONTENT, waiting.getText());
            assertEquals(editor.getBackground(), waiting.getBackground());
            assertFalse(button(harness.panel, LuaScriptPanel.WRITE).isEnabled(),
                "An empty editor must not be written over the ECU's script");
            assertFalse(button(harness.panel, LuaScriptPanel.MORE).isEnabled());
            editable.set(editor.getBackground());
            button(harness.panel, LuaScriptPanel.WRITE).doClick(0);
        });
        assertEquals(1, harness.communicationTasks.size(), "Only the read is queued");

        harness.runPendingCommunicationTasks();
        flushEdt();
        SwingUtilities.invokeAndWait(() -> {
            RSyntaxTextArea editor = editor(harness.panel);
            assertEquals(ECU_SCRIPT, editor.getText());
            assertTrue(editor.isEditable());
            assertFalse(waitingLabel(harness.panel).isVisible());
            assertFalse(editable.get().equals(editor.getBackground()), "Waiting has its own background");
            assertTrue(button(harness.panel, LuaScriptPanel.WRITE).isEnabled());
            assertTrue(button(harness.panel, LuaScriptPanel.MORE).isEnabled());

            // a later refresh of the same connection does not lock the editor again
            harness.panel.getTabSelectedListener().actionPerformed(null);
            assertTrue(editor.isEditable());
            assertFalse(waitingLabel(harness.panel).isVisible());
        });
    }

    /**
     * #10913: the editor's window-wide Ctrl+Z (reached from the command box, for example) must not change
     * the editor while it is locked for a new connection's first read; the new script then arrives as usual.
     */
    @Test
    void ctrlZWhileWaitingForANewConnectionsScriptLeavesTheLockedEditorAlone() throws Exception {
        TestProtocol first = new TestProtocol();
        when(first.protocol.readFromPage(eq(first.field.getPageIndex()),
            eq(first.field.getOffset()), eq(first.field.getSize())))
            .thenReturn(scriptBytes(ECU_SCRIPT, first.field.getSize()));
        TestProtocol second = new TestProtocol();
        when(second.protocol.readFromPage(eq(second.field.getPageIndex()),
            eq(second.field.getOffset()), eq(second.field.getSize())))
            .thenReturn(scriptBytes(REFRESHED_SCRIPT, second.field.getSize()));

        Harness harness = harness(first.protocol, new Node(), true);
        harness.runPendingCommunicationTasks();
        flushEdt();

        harness.statusListener.onConnectionStatus(false);
        harness.context.getLinkManager().setBinaryProtocolForTests(second.protocol);
        harness.statusListener.onConnectionStatus(true);
        flushEdt();

        KeyStroke ctrlZ = KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK);
        AtomicReference<String> afterUndo = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            RSyntaxTextArea editor = editor(harness.panel);
            assertFalse(editor.isEditable(), "precondition: locked while the new connection's script is read");
            Object name = editor.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(ctrlZ);
            editor.getActionMap().get(name).actionPerformed(
                new ActionEvent(editor, ActionEvent.ACTION_PERFORMED, "undo"));
            afterUndo.set(editor.getText());
        });
        harness.runPendingCommunicationTasks();
        flushEdt();

        SwingUtilities.invokeAndWait(() -> {
            assertEquals(ECU_SCRIPT, afterUndo.get(), "A read-only editor must not be changed by Ctrl+Z");
            assertEquals(REFRESHED_SCRIPT, editor(harness.panel).getText(),
                "The new connection's script must reach the editor");
            assertTrue(editor(harness.panel).isEditable(), "The lock ends once the script arrived");
        });
    }

    @Test
    void failedFirstReadOrDisconnectEndsTheWait() throws Exception {
        TestProtocol testProtocol = new TestProtocol();
        when(testProtocol.protocol.readFromPage(eq(testProtocol.field.getPageIndex()),
            eq(testProtocol.field.getOffset()), eq(testProtocol.field.getSize())))
            .thenReturn((byte[]) null);

        Harness harness = harness(testProtocol.protocol, new Node(), true);
        SwingUtilities.invokeAndWait(() -> assertFalse(editor(harness.panel).isEditable()));
        harness.runPendingCommunicationTasks();
        flushEdt();
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(editor(harness.panel).isEditable(), "A failed read must not lock the editor");
            assertFalse(waitingLabel(harness.panel).isVisible());

            // still no content for this connection: the retry waits again, a disconnect ends it
            harness.statusListener.onConnectionStatus(true);
            assertFalse(editor(harness.panel).isEditable());
            harness.statusListener.onConnectionStatus(false);
            assertTrue(editor(harness.panel).isEditable());
            assertTrue(button(harness.panel, LuaScriptPanel.WRITE).isEnabled());
        });
    }

    private static JLabel waitingLabel(LuaScriptPanel panel) {
        return findWaitingLabel(panel.getPanel());
    }

    private static JLabel findWaitingLabel(java.awt.Container parent) {
        for (java.awt.Component child : parent.getComponents()) {
            if (child instanceof JLabel && LuaTextEditor.WAITING_FOR_CONTENT.equals(((JLabel) child).getText())) {
                return (JLabel) child;
            }
            if (child instanceof java.awt.Container) {
                JLabel found = findWaitingLabel((java.awt.Container) child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    void reselectingOpenLuaTabWithCleanEditorAfterExternalChange() throws Exception {
        TestProtocol testProtocol = new TestProtocol();
        when(testProtocol.protocol.readFromPage(eq(testProtocol.field.getPageIndex()),
            eq(testProtocol.field.getOffset()), eq(testProtocol.field.getSize())))
            .thenReturn(scriptBytes(ECU_SCRIPT, testProtocol.field.getSize()),
                scriptBytes(REFRESHED_SCRIPT, testProtocol.field.getSize()));

        Harness harness = harness(testProtocol.protocol, new Node(), true);
        harness.runPendingCommunicationTasks();
        flushEdt();

        SwingUtilities.invokeAndWait(() -> harness.panel.getTabSelectedListener().actionPerformed(null));
        harness.runPendingCommunicationTasks();
        flushEdt();

        AtomicReference<String> visibleText = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> visibleText.set(editor(harness.panel).getText()));
        assertEquals(REFRESHED_SCRIPT, visibleText.get(),
            "Reselecting an open Lua tab refreshes clean text from the ECU");
        verify(testProtocol.protocol, org.mockito.Mockito.times(2)).readFromPage(
            testProtocol.field.getPageIndex(), testProtocol.field.getOffset(), testProtocol.field.getSize());
    }

    @Test
    void reselectingOpenLuaTabWithDirtyEditor() throws Exception {
        TestProtocol testProtocol = new TestProtocol();
        when(testProtocol.protocol.readFromPage(eq(testProtocol.field.getPageIndex()),
            eq(testProtocol.field.getOffset()), eq(testProtocol.field.getSize())))
            .thenReturn(scriptBytes(ECU_SCRIPT, testProtocol.field.getSize()),
                scriptBytes(REFRESHED_SCRIPT, testProtocol.field.getSize()));

        Harness harness = harness(testProtocol.protocol, new Node(), true);
        harness.runPendingCommunicationTasks();
        flushEdt();

        String unsavedEdit = "-- unsaved user edit\nreturn 'keep me'\n";
        SwingUtilities.invokeAndWait(() -> {
            editor(harness.panel).setText(unsavedEdit);
            harness.panel.getTabSelectedListener().actionPerformed(null);
        });
        harness.runPendingCommunicationTasks();
        flushEdt();

        AtomicReference<String> visibleText = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> visibleText.set(editor(harness.panel).getText()));
        assertEquals(unsavedEdit, visibleText.get(),
            "Reselecting the Lua tab must preserve edits since the last accepted ECU read/write");
        verify(testProtocol.protocol, org.mockito.Mockito.times(2)).readFromPage(
            testProtocol.field.getPageIndex(), testProtocol.field.getOffset(), testProtocol.field.getSize());
    }

    @Test
    void queuedReadAfterEditAndRevert() throws Exception {
        TestProtocol protocol = new TestProtocol();
        when(protocol.protocol.readFromPage(eq(protocol.field.getPageIndex()),
                eq(protocol.field.getOffset()), eq(protocol.field.getSize())))
                .thenReturn(scriptBytes(ECU_SCRIPT, protocol.field.getSize()),
                        scriptBytes(REFRESHED_SCRIPT, protocol.field.getSize()));
        Harness harness = harness(protocol.protocol, new Node(), true);
        harness.runPendingCommunicationTasks();
        flushEdt();
        SwingUtilities.invokeAndWait(() -> {
            harness.statusListener.onConnectionStatus(true);
            editor(harness.panel).setText("return 'temporary edit'");
            editor(harness.panel).setText(ECU_SCRIPT);
        });
        harness.runPendingCommunicationTasks();
        flushEdt();
        SwingUtilities.invokeAndWait(() -> assertEquals(ECU_SCRIPT, editor(harness.panel).getText(),
                "A queued read must preserve text edited and reverted since the request"));
    }

    @Test
    void responseFromReplacedConnection() throws Exception {
        TestProtocol protocol = new TestProtocol();
        when(protocol.protocol.readFromPage(eq(protocol.field.getPageIndex()),
                eq(protocol.field.getOffset()), eq(protocol.field.getSize())))
                .thenReturn(scriptBytes(ECU_SCRIPT, protocol.field.getSize()));
        Harness harness = harness(protocol.protocol, new Node(), true);
        harness.runPendingCommunicationTasks();
        flushEdt();
        TestProtocol replacement = new TestProtocol();
        when(protocol.protocol.readFromPage(eq(protocol.field.getPageIndex()),
                eq(protocol.field.getOffset()), eq(protocol.field.getSize())))
                .thenAnswer(invocation -> {
                    harness.context.getLinkManager().setBinaryProtocolForTests(replacement.protocol);
                    return scriptBytes(REFRESHED_SCRIPT, protocol.field.getSize());
                });
        harness.statusListener.onConnectionStatus(true);
        harness.runPendingCommunicationTasks();
        flushEdt();
        SwingUtilities.invokeAndWait(() -> assertEquals(ECU_SCRIPT, editor(harness.panel).getText(),
                "A response from a replaced connection must not reach the editor"));
    }

    @Test
    void initialFailedReadDoesNotCauseLaterEditToBeReplaced() throws Exception {
        TestProtocol testProtocol = new TestProtocol();
        when(testProtocol.protocol.readFromPage(eq(testProtocol.field.getPageIndex()),
            eq(testProtocol.field.getOffset()), eq(testProtocol.field.getSize())))
            .thenReturn(null, scriptBytes(ECU_SCRIPT, testProtocol.field.getSize()));

        Harness harness = harness(testProtocol.protocol, new Node(), true);
        AtomicReference<String> readFailure = new AtomicReference<>();
        MessagesCentral.MessageListener listener = (source, message) -> {
            if (source == LuaScriptPanel.class && message.startsWith("Couldn't read the Lua script:")) {
                readFailure.set(message);
            }
        };
        MessagesCentral central = MessagesCentral.getInstance();
        central.addListener(listener);
        try {
            harness.runPendingCommunicationTasks();
            flushEdt();

            String unsavedEdit = "-- typed before a successful ECU read\nreturn 'keep me'\n";
            SwingUtilities.invokeAndWait(() -> editor(harness.panel).setText(unsavedEdit));
            harness.statusListener.onConnectionStatus(true);
            harness.runPendingCommunicationTasks();
            flushEdt();

            AtomicReference<String> visibleText = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> visibleText.set(editor(harness.panel).getText()));
            assertEquals(unsavedEdit, visibleText.get(),
                "A failed initial read must not make later user edits eligible for replacement");
            assertEquals("Couldn't read the Lua script: No script was received from the ECU.", readFailure.get());
        } finally {
            central.removeListener(listener);
        }
    }

    @Test
    void lateConnectedReadWithNewEdits() throws Exception {
        TestProtocol testProtocol = new TestProtocol();
        CountDownLatch readStarted = new CountDownLatch(1);
        CountDownLatch allowReadToComplete = new CountDownLatch(1);
        AtomicBoolean blockRead = new AtomicBoolean();
        when(testProtocol.protocol.readFromPage(eq(testProtocol.field.getPageIndex()),
            eq(testProtocol.field.getOffset()), eq(testProtocol.field.getSize())))
            .thenAnswer(invocation -> {
                if (blockRead.get()) {
                    readStarted.countDown();
                    if (!allowReadToComplete.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("Timed out waiting to complete scripted ECU read");
                    }
                }
                return scriptBytes(ECU_SCRIPT, testProtocol.field.getSize());
            });

        Harness harness = harness(testProtocol.protocol, new Node(), true);
        harness.runPendingCommunicationTasks();
        flushEdt();

        String unsavedEdit = "-- unsaved user edit\nreturn 'keep me'\n";
        blockRead.set(true);
        harness.statusListener.onConnectionStatus(true);
        Thread refresh = new Thread(harness::runPendingCommunicationTasks, "Lua test ECU read");
        refresh.start();
        try {
            assertTrue(readStarted.await(5, TimeUnit.SECONDS), "The ECU read should enter the fake protocol");
            SwingUtilities.invokeAndWait(() -> editor(harness.panel).setText(unsavedEdit + "-- more typing\n"));
        } finally {
            allowReadToComplete.countDown();
            refresh.join(5000);
        }
        assertFalse(refresh.isAlive(), "The scripted ECU read should finish");
        flushEdt();

        AtomicReference<String> textAfterRefresh = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> textAfterRefresh.set(editor(harness.panel).getText()));

        assertEquals(unsavedEdit + "-- more typing\n", textAfterRefresh.get(),
            "A late successful connected refresh must preserve edits made while the read was in flight");
        verify(testProtocol.protocol, org.mockito.Mockito.times(2)).readFromPage(
            testProtocol.field.getPageIndex(), testProtocol.field.getOffset(), testProtocol.field.getSize());
    }

    @Test
    void disconnectRefreshWithUnwrittenEdits() throws Exception {
        refreshWithUnwrittenEdits(false);
    }

    private void refreshWithUnwrittenEdits(boolean connected) throws Exception {
        TestProtocol testProtocol = new TestProtocol();
        when(testProtocol.protocol.readFromPage(eq(testProtocol.field.getPageIndex()),
            eq(testProtocol.field.getOffset()), eq(testProtocol.field.getSize())))
            .thenReturn(scriptBytes(ECU_SCRIPT, testProtocol.field.getSize()));

        Harness harness = harness(testProtocol.protocol, new Node(), true);
        harness.runPendingCommunicationTasks();
        flushEdt();

        String unsavedEdit = "-- unsaved user edit\nreturn 'keep me'\n";
        SwingUtilities.invokeAndWait(() -> editor(harness.panel).setText(unsavedEdit));
        harness.statusListener.onConnectionStatus(connected);
        harness.runPendingCommunicationTasks();
        flushEdt();

        AtomicReference<String> visibleText = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> visibleText.set(editor(harness.panel).getText()));
        assertEquals(unsavedEdit, visibleText.get(),
            "Connection refresh must preserve edits made since the last accepted ECU read/write");
        verify(testProtocol.protocol, org.mockito.Mockito.times(connected ? 2 : 1)).readFromPage(
            testProtocol.field.getPageIndex(), testProtocol.field.getOffset(), testProtocol.field.getSize());
    }

    /** The firmware finds the end of the script by its zero byte, so the field always has to end in one. */
    @Test
    void scriptThatFillsTheWholeField() throws Exception {
        TestProtocol testProtocol = new TestProtocol();
        when(testProtocol.ini.getMetaInfo()).thenReturn(mock(IniFileMetaInfo.class));
        Harness harness = harness(testProtocol.protocol, new Node(), false);
        int size = testProtocol.field.getSize();
        SwingUtilities.invokeAndWait(() -> {
            editor(harness.panel).setText(spaces(size - 1));
            editor(harness.panel).append(" ");
            assertEquals(size - 1, editor(harness.panel).getText().length(), "the last byte is the end marker's");
            button(harness.panel, LuaScriptPanel.WRITE).doClick(0);
        });
        harness.runPendingCommunicationTasks();

        byte[] sent = writtenField(testProtocol);
        assertEquals(size, sent.length);
        assertEquals(' ', sent[size - 2]);
        assertEquals(0, sent[size - 1], "end marker");
    }

    /** Without a connection the editor does not know the size of the field. */
    @Test
    void writeOfAScriptTypedBeforeConnectingThatIsTooLong() throws Exception {
        TestProtocol testProtocol = new TestProtocol();
        when(testProtocol.ini.getMetaInfo()).thenReturn(mock(IniFileMetaInfo.class));
        Harness harness = harness(null, new Node(), false);
        String script = spaces(testProtocol.field.getSize() + 1);
        assertEquals("Couldn't write the Lua script: It has 4097 bytes, and this ECU can store 4095.",
            refusedWrite(harness, () -> {
                editor(harness.panel).setText(script);
                harness.context.getLinkManager().setBinaryProtocolForTests(testProtocol.protocol);
            }));
        assertNothingWritten(testProtocol);
    }

    /** An ECU can hold a script without an end marker. It has to show, or a Write would erase it. */
    @Test
    void fullFieldOnTheEcuIsShown() throws Exception {
        TestProtocol testProtocol = new TestProtocol();
        String script = spaces(testProtocol.field.getSize());
        when(testProtocol.protocol.readFromPage(eq(testProtocol.field.getPageIndex()),
            eq(testProtocol.field.getOffset()), eq(testProtocol.field.getSize())))
            .thenReturn(script.getBytes(StandardCharsets.US_ASCII));
        Harness harness = harness(testProtocol.protocol, new Node(), true);
        harness.runPendingCommunicationTasks();
        flushEdt();
        SwingUtilities.invokeAndWait(() -> assertEquals(script, editor(harness.panel).getText()));

        assertEquals("Couldn't write the Lua script: It has 4096 bytes, and this ECU can store 4095.",
            refusedWrite(harness, () -> {}));
        assertNothingWritten(testProtocol);
        SwingUtilities.invokeAndWait(() -> {
            editor(harness.panel).append("x");
            assertEquals(script, editor(harness.panel).getText(), "nothing can be added");
            editor(harness.panel).replaceRange("x", 0, 3);
            assertEquals(script.length() - 2, editor(harness.panel).getText().length(), "but it can be shortened");
        });
    }

    /** Clicks Write after {@code before} and returns the message for the user. */
    private static String refusedWrite(Harness harness, Runnable before) throws Exception {
        AtomicReference<String> message = new AtomicReference<>();
        MessagesCentral.MessageListener listener = (source, text) -> {
            if (source == LuaScriptPanel.class) {
                message.set(text);
            }
        };
        MessagesCentral.getInstance().addListener(listener);
        try {
            SwingUtilities.invokeAndWait(() -> {
                before.run();
                button(harness.panel, LuaScriptPanel.WRITE).doClick(0);
            });
            harness.runPendingCommunicationTasks();
            flushEdt();
        } finally {
            MessagesCentral.getInstance().removeListener(listener);
        }
        return message.get();
    }

    private static void assertNothingWritten(TestProtocol testProtocol) {
        verify(testProtocol.protocol, org.mockito.Mockito.never()).writeInBlocks(org.mockito.ArgumentMatchers.any(byte[].class),
            org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt(),
            org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
    }

    private static String spaces(int length) {
        char[] text = new char[length];
        java.util.Arrays.fill(text, ' ');
        return new String(text);
    }

    private static byte[] writtenField(TestProtocol testProtocol) {
        org.mockito.ArgumentCaptor<byte[]> sent = org.mockito.ArgumentCaptor.forClass(byte[].class);
        verify(testProtocol.protocol).writeInBlocks(sent.capture(), eq(0), eq(testProtocol.field.getOffset()),
            eq(testProtocol.field.getSize()), eq(testProtocol.field.getPageIndex()));
        return sent.getValue();
    }

    private static UIContext contextWithProtocol(BinaryProtocol protocol) {
        UIContext context = new UIContext();
        context.getLinkManager().setBinaryProtocolForTests(protocol);
        return context;
    }

    private static RSyntaxTextArea editor(LuaScriptPanel panel) {
        return (RSyntaxTextArea) panel.getZoomableText()[0];
    }

    private static JButton button(LuaScriptPanel panel, String text) {
        return findButton(panel.getPanel(), text);
    }

    private static JButton findButton(java.awt.Container parent, String text) {
        for (java.awt.Component child : parent.getComponents()) {
            if (child instanceof JButton && text.equals(((JButton) child).getAccessibleContext().getAccessibleName())) {
                return (JButton) child;
            }
            if (child instanceof java.awt.Container) {
                JButton found = findButton((java.awt.Container) child, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static byte[] scriptBytes(String text, int size) {
        byte[] bytes = new byte[size];
        byte[] script = text.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(script, 0, bytes, 0, script.length);
        return bytes;
    }

    private static void flushEdt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {});
    }

    private static final class Harness {
        private final ArrayDeque<Runnable> communicationTasks = new ArrayDeque<>();
        private final UIContext context;
        private final ConnectionStatusLogic.Listener statusListener;
        private final LuaScriptPanel panel;

        private Harness(BinaryProtocol protocol, Node config, boolean fireInitialConnected) throws Exception {
            context = contextWithProtocol(protocol);
            AtomicReference<ConnectionStatusLogic.Listener> listener = new AtomicReference<>();
            AtomicReference<LuaScriptPanel> panelRef = new AtomicReference<>();
            SwingUtilities.invokeAndWait(() -> panelRef.set(new LuaScriptPanel(context, config,
                communicationTasks::add, connectionListener -> {
                    listener.set(connectionListener);
                    if (fireInitialConnected) {
                        connectionListener.onConnectionStatus(true);
                    }
                }, ignored -> {})));
            panel = panelRef.get();
            statusListener = listener.get();
        }

        private void runPendingCommunicationTasks() {
            Runnable task;
            while ((task = communicationTasks.poll()) != null) {
                task.run();
            }
        }
    }

    private static final class TestProtocol {
        private final BinaryProtocol protocol = mock(BinaryProtocol.class);
        private final StringIniField field = new StringIniField("luaScript", 0, 4096);
        private final IniFileModel ini = mock(IniFileModel.class);

        private TestProtocol() {
            field.setPageIndex(0x0400);
            when(ini.findIniField("LUASCRIPT")).thenReturn(Optional.of(field));
            when(protocol.getIniFileNullable()).thenReturn(ini);
        }
    }
}
