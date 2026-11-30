package com.rusefi.ui.console;

import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import com.rusefi.sensor_logs.SensorLogger;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import java.awt.Component;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BinaryLoggingMenuTest {
    @Test
    public void binaryLogExtensionIsAddedWhenMissing() {
        assertEquals(new File("capture.mlg"), BinaryLoggingMenu.ensureMlgExtension(new File("capture")));
        assertEquals(new File("capture.MLG"), BinaryLoggingMenu.ensureMlgExtension(new File("capture.MLG")));
    }

    @Test
    void loggingShortcutFollowsTheAvailableAction() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ConnectionStatusValue previous = ConnectionStatusLogic.INSTANCE.getValue();
            try {
                ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.NOT_CONNECTED);
                UIContext context = mock(UIContext.class);
                context.sensorLogger = mock(SensorLogger.class);
                BinaryLoggingMenu logging = new BinaryLoggingMenu(context, null, null, null, null, new Node(), null);
                JMenuItem start = logging.startItem();
                JMenuItem stop = logging.stopItem();
                KeyStroke toggle = KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK);

                assertFalse(start.isEnabled());
                assertFalse(stop.isEnabled());
                assertEquals(toggle, start.getAccelerator());
                assertNull(stop.getAccelerator());

                ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.CONNECTED);
                logging.refresh();
                assertTrue(start.isEnabled());
                assertFalse(stop.isEnabled());

                when(context.sensorLogger.isLogging()).thenReturn(true);
                logging.refresh();
                assertFalse(start.isEnabled());
                assertTrue(stop.isEnabled());
                assertNull(start.getAccelerator());
                assertEquals(toggle, stop.getAccelerator());

                doAnswer(invocation -> {
                    when(context.sensorLogger.isLogging()).thenReturn(false);
                    return null;
                }).when(context.sensorLogger).stop();
                stop.doClick();
                verify(context.sensorLogger).stop();
                assertTrue(start.isEnabled());
                assertFalse(stop.isEnabled());
                assertEquals(toggle, start.getAccelerator());
                assertNull(stop.getAccelerator());
            } finally {
                ConnectionStatusLogic.INSTANCE.setValue(previous);
            }
        });
    }

    /** Restarting the console creates a new menu; the last recording should still be viewable. */
    @Test
    void lastLogAfterRestart(@TempDir Path folder) throws Exception {
        File recording = Files.createFile(folder.resolve("drive.mlg")).toFile();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = mock(UIContext.class);
            context.sensorLogger = mock(SensorLogger.class);
            when(context.sensorLogger.start(eq(recording), isNull(), any())).thenReturn(true);
            // the console config node outlives the menu, like the saved config across restarts
            Node settings = new Node();
            BinaryLoggingMenu beforeRestart = new BinaryLoggingMenu(context, null, null, null, null, settings, null);
            beforeRestart.start(recording, null);

            BinaryLoggingMenu afterRestart = new BinaryLoggingMenu(context, null, null, null, null, settings, null);
            List<File> viewed = new ArrayList<>();
            afterRestart.setViewLogAction(viewed::add);
            assertEquals(recording.getAbsoluteFile(), afterRestart.lastLog());
            assertTrue(afterRestart.viewLastItem().isEnabled());
            afterRestart.viewLastItem().doClick();
            assertEquals(Collections.singletonList(recording.getAbsoluteFile()), viewed);
        });
    }

    @Test
    void stopReportsTheRecordingAndItsDuration(@TempDir Path folder) throws Exception {
        File recording = Files.createFile(folder.resolve("drive.mlg")).toFile();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = mock(UIContext.class);
            context.sensorLogger = mock(SensorLogger.class);
            when(context.sensorLogger.start(eq(recording), isNull(), any())).thenReturn(true);
            when(context.sensorLogger.getLastRecordingSeconds()).thenReturn(12.5);
            BinaryLoggingMenu logging = new BinaryLoggingMenu(context, null, null, null, null, new Node(), null);
            List<String> stopped = new ArrayList<>();
            logging.addRecordingStoppedListener((file, seconds) -> stopped.add(file.getName() + " " + seconds));

            logging.stop();
            assertTrue(stopped.isEmpty(), "nothing was recording");

            when(context.sensorLogger.isLogging()).thenReturn(true);
            logging.start(recording, null);
            logging.stop();
            assertEquals(Collections.singletonList("drive.mlg 12.5"), stopped);
        });
    }

    private static final Exception READ_FAILED =
            new ExecutionException(new IOException("Failed to read tune page 0"));

    /** A chunk of the tune read is rejected but the link stays up, e.g. a CRC error on a noisy link. */
    @Test
    void unreadableTuneStillRecords(@TempDir Path folder) throws Exception {
        assertStart(folder, READ_FAILED, protocol -> {
        }, true, BinaryLoggingMenu.TUNE_NOT_READ_NOTICE);
    }

    @Test
    void unsavableTuneFileStillRecords(@TempDir Path folder) throws Exception {
        assertStart(folder, new BinaryLoggingMenu.TuneFileNotSaved(new IOException("Disk full")), protocol -> {
        }, true, BinaryLoggingMenu.tuneFileNotSavedNotice(folder.toFile()));
    }

    /** The cable is pulled while the tune is read: there is nothing to record. */
    @Test
    void disconnectDuringTuneReadDoesNotRecord(@TempDir Path folder) throws Exception {
        assertStart(folder, READ_FAILED, protocol -> SwingUtilities.invokeAndWait(
                () -> ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.NOT_CONNECTED)),
                false, BinaryLoggingMenu.NOT_STARTED_DISCONNECTED_NOTICE);
    }

    /** The link has closed but the connection status has not caught up yet. */
    @Test
    void closedLinkDoesNotRecordBeforeTheStatusCatchesUp(@TempDir Path folder) throws Exception {
        assertStart(folder, READ_FAILED, protocol -> when(protocol.isClosed()).thenReturn(true),
                false, BinaryLoggingMenu.NOT_STARTED_DISCONNECTED_NOTICE);
    }

    private interface LinkChange {
        void apply(BinaryProtocol protocol) throws Exception;
    }

    /**
     * Starts logging with Save tune on; while the tune is read {@code duringRead} may drop the link, then the read
     * fails with {@code tuneFailure}. Checks whether a recording (without tune) started and the one notice shown.
     */
    private static void assertStart(Path folder, Exception tuneFailure, LinkChange duringRead,
                                    boolean expectRecording, String expectedNotice) throws Exception {
        UIContext context = mock(UIContext.class);
        context.sensorLogger = mock(SensorLogger.class);
        BinaryProtocol link = mock(BinaryProtocol.class);
        when(context.getBinaryProtocol()).thenReturn(link);
        when(context.sensorLogger.start(any(File.class), any(), any())).thenAnswer(invocation -> {
            when(context.sensorLogger.isLogging()).thenReturn(true);
            return true;
        });
        List<String> notices = new ArrayList<>();
        BinaryLoggingMenu[] logging = new BinaryLoggingMenu[1];
        ConnectionStatusValue previous = ConnectionStatusLogic.INSTANCE.getValue();
        try {
            SwingUtilities.invokeAndWait(() -> {
                ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.CONNECTED);
                logging[0] = new BinaryLoggingMenu(context, null, null, null, null, new Node(), null);
                logging[0].setLogsFolderForTests(folder.toFile());
                logging[0].addNoticeListener(notices::add);
                logging[0].setTuneSaverForTests((protocol, logFile, cancelled) -> {
                    duringRead.apply(protocol);
                    throw tuneFailure;
                });
                assertTrue(logging[0].saveTuneItem().isSelected(), "Save tune is on by default");
                logging[0].startNow();
            });
            awaitStarted(logging[0]);

            if (expectRecording) {
                verify(context.sensorLogger).start(any(File.class), isNull(), any());
            } else {
                verify(context.sensorLogger, never()).start(any(File.class), any(), any());
            }
            assertEquals(Collections.singletonList(expectedNotice), notices);
            assertFalse(expectedNotice.contains("Exception"));
        } finally {
            SwingUtilities.invokeAndWait(() -> ConnectionStatusLogic.INSTANCE.setValue(previous));
        }
    }

    /** A slow link: the tune read is still pending when the user clicks the record button again. */
    @Test
    void clickWhileReadingTheTune(@TempDir Path folder) throws Exception {
        UIContext context = mock(UIContext.class);
        context.sensorLogger = mock(SensorLogger.class);
        when(context.getBinaryProtocol()).thenReturn(mock(BinaryProtocol.class));
        when(context.sensorLogger.start(any(File.class), any(), any())).thenAnswer(invocation -> {
            when(context.sensorLogger.isLogging()).thenReturn(true);
            return true;
        });
        CountDownLatch tuneArrives = new CountDownLatch(1);
        CountDownLatch readFinished = new CountDownLatch(1);
        BinaryLoggingMenu[] logging = new BinaryLoggingMenu[1];
        RecordButton[] button = new RecordButton[1];
        ConnectionStatusValue previous = ConnectionStatusLogic.INSTANCE.getValue();
        try {
            SwingUtilities.invokeAndWait(() -> {
                ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.CONNECTED);
                logging[0] = new BinaryLoggingMenu(context, null, null, null, null, new Node(), null);
                logging[0].setLogsFolderForTests(folder.toFile());
                logging[0].setTuneSaverForTests((protocol, logFile, cancelled) -> {
                    try {
                        tuneArrives.await(10, TimeUnit.SECONDS);
                        return new byte[]{1};
                    } finally {
                        readFinished.countDown();
                    }
                });
                button[0] = new RecordButton(logging[0]);
                logging[0].startNow();
            });
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(RecordButton.READING_TUNE, button[0].getText());
                assertTrue(button[0].getToolTipText().contains("click to record without it"));
                assertEquals(BinaryLoggingMenu.SKIP_TUNE, logging[0].startItem().getText());
                button[0].doClick();
                // the click records at once, without the tune
                verify(context.sensorLogger).start(any(File.class), isNull(), any());
                assertFalse(logging[0].isStarting());
            });
            // the abandoned read is interrupted rather than waited for
            assertTrue(readFinished.await(10, TimeUnit.SECONDS));
            assertEquals(1, tuneArrives.getCount(), "the read was interrupted before the tune arrived");
            SwingUtilities.invokeAndWait(() -> {
            });

            // its late result is ignored: still exactly one recording, without the tune
            verify(context.sensorLogger, times(1)).start(any(File.class), any(), any());
        } finally {
            SwingUtilities.invokeAndWait(() -> ConnectionStatusLogic.INSTANCE.setValue(previous));
        }
    }

    /** A slow tune read arms a hint above the button whose Start without tune records at once. */
    @Test
    void skipHintStartsWithoutTheTune(@TempDir Path folder) throws Exception {
        UIContext context = mock(UIContext.class);
        context.sensorLogger = mock(SensorLogger.class);
        when(context.getBinaryProtocol()).thenReturn(mock(BinaryProtocol.class));
        when(context.sensorLogger.start(any(File.class), any(), any())).thenAnswer(invocation -> {
            when(context.sensorLogger.isLogging()).thenReturn(true);
            return true;
        });
        CountDownLatch readFinished = new CountDownLatch(1);
        BinaryLoggingMenu[] logging = new BinaryLoggingMenu[1];
        RecordButton[] button = new RecordButton[1];
        ConnectionStatusValue previous = ConnectionStatusLogic.INSTANCE.getValue();
        try {
            SwingUtilities.invokeAndWait(() -> {
                ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.CONNECTED);
                logging[0] = new BinaryLoggingMenu(context, null, null, null, null, new Node(), null);
                logging[0].setLogsFolderForTests(folder.toFile());
                logging[0].setTuneSaverForTests((protocol, logFile, cancelled) -> {
                    try {
                        Thread.sleep(10_000);
                        return new byte[]{1};
                    } finally {
                        readFinished.countDown();
                    }
                });
                button[0] = new RecordButton(logging[0]);
                assertFalse(button[0].isSkipHintPending(), "nothing to skip yet");
                logging[0].startNow();
                assertTrue(button[0].isSkipHintPending(), "armed while the tune is read");

                JPanel hint = button[0].skipHintPanel();
                for (Component component : hint.getComponents()) {
                    if (component instanceof JButton
                            && RecordButton.START_WITHOUT_TUNE.equals(((JButton) component).getText())) {
                        ((JButton) component).doClick();
                    }
                }
                verify(context.sensorLogger).start(any(File.class), isNull(), any());
                assertFalse(logging[0].isStarting());
                assertFalse(button[0].isSkipHintPending(), "disarmed once recording");
            });
            assertTrue(readFinished.await(10, TimeUnit.SECONDS), "the abandoned read is interrupted");
        } finally {
            SwingUtilities.invokeAndWait(() -> ConnectionStatusLogic.INSTANCE.setValue(previous));
        }
    }

    /** Waits for a pending start (the tune being saved) to finish on the event thread. */
    private static void awaitStarted(BinaryLoggingMenu logging) throws Exception {
        long deadline = System.currentTimeMillis() + 10_000;
        boolean[] starting = {true};
        while (starting[0]) {
            assertTrue(System.currentTimeMillis() < deadline, "the start did not finish");
            Thread.sleep(10);
            SwingUtilities.invokeAndWait(() -> starting[0] = logging.isStarting());
        }
    }

    @Test
    void deletedLastLogIsNotOffered(@TempDir Path folder) throws Exception {
        Node settings = new Node();
        settings.setProperty(BinaryLoggingMenu.LAST_LOG, folder.resolve("deleted.mlg").toString());
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = mock(UIContext.class);
            context.sensorLogger = mock(SensorLogger.class);
            BinaryLoggingMenu logging = new BinaryLoggingMenu(context, null, null, null, null, settings, null);
            logging.setViewLogAction(file -> {
            });
            assertFalse(logging.viewLastItem().isEnabled());
        });
    }

    @Test
    void viewLastLogOpensTheFinishedRecording(@TempDir Path folder) throws Exception {
        File recording = Files.createFile(folder.resolve("drive.mlg")).toFile();
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = mock(UIContext.class);
            context.sensorLogger = mock(SensorLogger.class);
            when(context.sensorLogger.start(eq(recording), isNull(), any())).thenReturn(true);
            BinaryLoggingMenu logging = new BinaryLoggingMenu(context, null, null, null, null, new Node(), null);
            JMenuItem viewLast = logging.viewLastItem();
            List<File> viewed = new ArrayList<>();

            assertFalse(viewLast.isEnabled(), "no viewer yet");
            logging.setViewLogAction(viewed::add);
            assertFalse(viewLast.isEnabled(), "nothing recorded yet");

            when(context.sensorLogger.isLogging()).thenReturn(true);
            logging.start(recording, null);
            assertEquals(recording, logging.lastLog());
            assertFalse(viewLast.isEnabled(), "still recording");

            when(context.sensorLogger.isLogging()).thenReturn(false);
            logging.refresh();
            assertTrue(viewLast.isEnabled());
            viewLast.doClick();
            assertEquals(Collections.singletonList(recording), viewed);
        });
    }
}
