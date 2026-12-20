package com.rusefi.mcp;

import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.ScalarIniField;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.FieldType;
import com.rusefi.config.generated.Integration;
import com.rusefi.core.OutputChannelSnapshot;
import com.rusefi.core.MessagesCentral;
import com.rusefi.enums.SD_MODE;
import com.rusefi.core.SensorCentral;
import com.rusefi.io.LinkManager;
import org.json.simple.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.Mockito.*;

class SdCardMountTest {
    private final LinkManager link = mock(LinkManager.class);
    private final BinaryProtocol protocol = mock(BinaryProtocol.class);
    private final SensorCentral sensors = mock(SensorCentral.class);
    private final IniFileModel ini = mock(IniFileModel.class);
    private SensorCentral.SnapshotListener listener;

    @BeforeEach
    void setup() throws Exception {
        Map<String, IniField> channels = Map.of(
                "sdCardMode", new ScalarIniField("sdCardMode", 0, "", FieldType.UINT8, 1, "0", 0),
                "sd_present", new ScalarIniField("sd_present", 1, "", FieldType.UINT8, 1, "0", 0));
        when(ini.getAllOutputChannels()).thenReturn(channels);
        when(ini.getOutputChannel(anyString())).thenAnswer(call -> channels.get(call.getArgument(0)));
        when(link.getBinaryProtocol()).thenReturn(protocol);
        when(protocol.getIniFileNullable()).thenReturn(ini);
        when(link.isActive()).thenReturn(true);
        when(protocol.executeCommand(anyChar(), any(), anyString()))
                .thenReturn(new byte[]{(byte) Integration.TS_RESPONSE_OK});
        when(link.submit(any(Runnable.class))).thenAnswer(call -> {
            CompletableFuture<Void> future = new CompletableFuture<>();
            try {
                call.<Runnable>getArgument(0).run();
                future.complete(null);
            } catch (Exception e) {
                future.completeExceptionally(e);
            }
            return future;
        });
        when(sensors.addSnapshotListener(any())).thenAnswer(call -> {
            listener = call.getArgument(0);
            // Use a real removable token; no background polling or hardware required.
            return SensorCentral.getInstance().addSnapshotListener(snapshot -> { });
        });
    }

    private void report(int mode, int present) {
        listener.onSnapshot(OutputChannelSnapshot.full(new byte[]{0, (byte) mode, (byte) present}));
    }

    private void onPoll(int mode, int present) {
        when(link.isActive()).thenAnswer(call -> {
            report(mode, present);
            return true;
        });
    }

    private void fullChannels() throws Exception {
        Map<String, IniField> channels = new HashMap<>();
        for (String name : SdCardMount.CHANNELS) {
            channels.put(name, new ScalarIniField(name, channels.size(), "", FieldType.UINT8, 1, "0", 0));
        }
        when(ini.getAllOutputChannels()).thenReturn(channels);
        when(ini.getOutputChannel(anyString())).thenAnswer(call -> channels.get(call.getArgument(0)));
    }

    private void reports(int[]... frames) throws Exception {
        fullChannels();
        int[] index = {0};
        when(link.isActive()).thenAnswer(call -> {
            int[] frame = frames[Math.min(index[0]++, frames.length - 1)];
            byte[] bytes = new byte[10];
            for (int i = 0; i < frame.length; i++) {
                bytes[i + 1] = (byte) frame[i];
            }
            listener.onSnapshot(OutputChannelSnapshot.full(bytes));
            return true;
        });
    }

    private static long deadline() {
        return System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
    }

    @Test
    void waitsForAllFiltersOnOneFreshPoll() throws Exception {
        reports(new int[]{2, 1, 0, 0, 1}, new int[]{1, 1, 0, 0, 0},
                new int[]{1, 1, 3, 0, 0, 4, 1, 1, 0});
        JSONObject result = SdCardMount.status(link, sensors, Map.of("mode", "ecu", "sd_logging_internal", 1L), deadline());
        assertEquals(true, result.get("success"));
        assertEquals("FR_NOT_READY", result.get("errorName"));
        assertEquals("SD_LOG_ACTIVE", result.get("loggingState"));
        assertEquals(1.0, result.get("sd_active_wr"));
        assertEquals(0.0, result.get("sd_msd"));
        assertTrue(SdCardMount.CHANNELS.stream().allMatch(result::containsKey));
        verify(link, times(3)).isActive();
        verify(link, never()).submit(any(Runnable.class));
    }

    @Test
    void unmountChecksFilesystemResultEvenAfterModeChange() throws Exception {
        reports(new int[]{1, 1}, new int[]{3, 1, 1});
        JSONObject result = SdCardMount.change(link, sensors, SD_MODE.SD_MODE_UNMOUNT, deadline());
        assertEquals(false, result.get("success"));
        assertEquals("unmounted", result.get("mode"));
        assertEquals("FR_DISK_ERR", result.get("errorName"));
        verify(protocol).executeCommand(eq(Integration.TS_IO_TEST_COMMAND),
                aryEq(new byte[]{0, 0x14, 0, 0x19}), anyString());
    }

    @Test
    void unmountKeepsPresence() throws Exception {
        reports(new int[]{3, 1});
        JSONObject result = SdCardMount.change(link, sensors, SD_MODE.SD_MODE_UNMOUNT, deadline());
        assertEquals(true, result.get("success"));
        assertEquals(1.0, result.get("sd_present"));
    }

    @Test
    void formatCannotReusePreviousCompletionOrRunWhileBusyOrAbsent() throws Exception {
        for (int[] frame : new int[][]{{4, 1}, {1, 1, 0, 1}, {0, 0}}) {
            reports(frame);
            JSONObject result = SdCardMount.change(link, sensors, SD_MODE.SD_MODE_FORMAT, deadline());
            assertEquals(false, result.get("success"));
        }
        verify(link, never()).submit(any(Runnable.class));
    }

    @Test
    void formatChecksCompletionAndError() throws Exception {
        reports(new int[]{3, 1}, new int[]{3, 1, 0, 1}, new int[]{4, 1, 14, 0});
        JSONObject result = SdCardMount.change(link, sensors, SD_MODE.SD_MODE_FORMAT, deadline());
        assertEquals(false, result.get("success"));
        assertEquals("FR_MKFS_ABORTED", result.get("errorName"));
        verify(protocol).executeCommand(eq(Integration.TS_IO_TEST_COMMAND),
                aryEq(new byte[]{0, 0x14, 0, 0x1a}), anyString());
    }

    @Test
    void formatMayFinishBetweenPolls() throws Exception {
        reports(new int[]{3, 1}, new int[]{4, 1});
        assertEquals(true, SdCardMount.change(link, sensors, SD_MODE.SD_MODE_FORMAT, deadline()).get("success"));
    }

    @Test
    void autoIgnoresPreviouslyBufferedConfirmation() throws Exception {
        reports(new int[]{1, 1});
        EcuMcpServer server = new EcuMcpServer(link, protocol);
        try {
            MessagesCentral.getInstance().postMessage(getClass(), "SD enabled=true status=Mounted target mode=Idle auto");
            javax.swing.SwingUtilities.invokeAndWait(() -> { });
            JSONObject result = server.sdAuto(link, sensors, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(200));
            assertEquals(false, result.get("success"));
            assertFalse(result.containsKey("automatic"));
        } finally {
            server.shutdown();
        }
    }

    @Test
    void missingStatusChannelsPreventDestructiveCommand() {
        assertThrows(IOException.class, () -> SdCardMount.change(link, sensors, SD_MODE.SD_MODE_FORMAT, deadline()));
        verify(link, never()).submit(any(Runnable.class));
    }

    @Test
    void autoConfirmsOverrideEvenWhenModeDoesNotChange() throws Exception {
        reports(new int[]{1, 1});
        EcuMcpServer server = new EcuMcpServer(link, protocol);
        try {
            when(protocol.executeCommand(eq(Integration.TS_EXECUTE),
                    aryEq(BinaryProtocol.getTextCommandBytesOnlyText("sdinfo")), anyString())).thenAnswer(call -> {
                MessagesCentral.getInstance().postMessage(getClass(), "SD enabled=true status=Mounted target mode=Idle auto");
                return new byte[]{(byte) Integration.TS_RESPONSE_OK};
            });
            JSONObject result = server.sdAuto(link, sensors, deadline());
            assertEquals(true, result.get("automatic"));
            assertEquals("ecu", result.get("mode"));
            verify(protocol).executeCommand(eq(Integration.TS_EXECUTE),
                    aryEq(BinaryProtocol.getTextCommandBytesOnlyText("sdmode auto")), anyString());
        } finally {
            server.shutdown();
        }
    }

    @Test
    void ecuMountSucceedsWithoutAnyLoggerActivityChannel() throws Exception {
        onPoll(1, 1);
        JSONObject result = SdCardMount.mount(link, sensors, true, 1000);
        assertEquals(true, result.get("success"));
        assertEquals("ecu", result.get("mode"));
        assertEquals(1.0, result.get("sdCardMode"));
        verify(protocol).executeCommand(eq(Integration.TS_IO_TEST_COMMAND),
                aryEq(new byte[]{0, 0x14, 0, 0x18}), anyString());
        verify(sensors, never()).getCurrentSnapshot();
    }

    @Test
    void pcMountWaitsThroughIdleAndEcuModes() throws Exception {
        int[] polls = {0};
        when(link.isActive()).thenAnswer(call -> {
            report(Math.min(polls[0]++, 2), 1);
            return true;
        });
        JSONObject result = SdCardMount.mount(link, sensors, false, 1000);
        assertEquals(true, result.get("success"));
        assertEquals("pc", result.get("mode"));
        assertEquals(3, polls[0]);
        verify(protocol).executeCommand(eq(Integration.TS_IO_TEST_COMMAND),
                aryEq(new byte[]{0, 0x14, 0, 0x17}), anyString());
    }

    @Test
    void missingCardCannotConfirmMountEvenWithMatchingMode() throws Exception {
        onPoll(1, 0);
        JSONObject result = SdCardMount.mount(link, sensors, true, 20);
        assertEquals(false, result.get("success"));
        assertEquals(0.0, result.get("sd_present"));
    }

    @Test
    void cachedStatusCannotConfirmRequestWithoutNewPolls() throws Exception {
        when(sensors.getCurrentSnapshot()).thenReturn(OutputChannelSnapshot.full(new byte[]{0, 1, 1}));
        JSONObject result = SdCardMount.mount(link, sensors, true, 20);
        assertEquals(false, result.get("success"));
        assertFalse(result.containsKey("sdCardMode"));
    }

    @Test
    void disconnectDoesNotReportSuccessfulMount() throws Exception {
        when(link.isActive()).thenAnswer(call -> {
            report(1, 1);
            return false;
        });
        JSONObject result = SdCardMount.mount(link, sensors, true, 1000);
        assertEquals(false, result.get("success"));
        assertTrue(result.get("error").toString().contains("disconnected"));
    }

    @Test
    void unsupportedFirmwareDoesNotSendMountCommand() {
        when(ini.getAllOutputChannels()).thenReturn(Collections.emptyMap());
        assertThrows(IOException.class, () -> SdCardMount.mount(link, sensors, true, 1000));
        verify(link, never()).submit(any(Runnable.class));
    }

    @Test
    void rejectedCommandDoesNotWaitForStatus() {
        when(protocol.executeCommand(anyChar(), any(), anyString())).thenReturn(null);
        assertThrows(ExecutionException.class, () -> SdCardMount.mount(link, sensors, true, 1000));
        verify(sensors, never()).addSnapshotListener(any());
    }

    @Test
    void timedOutQueuedCommandIsCancelled() {
        CompletableFuture<Void> queued = new CompletableFuture<>();
        when(link.submit(any(Runnable.class))).thenReturn(queued);
        assertThrows(TimeoutException.class, () -> SdCardMount.mount(link, sensors, true, 20));
        assertTrue(queued.isCancelled());
    }
}
