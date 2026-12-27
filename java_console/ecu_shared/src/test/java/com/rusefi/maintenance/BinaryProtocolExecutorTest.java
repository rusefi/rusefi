package com.rusefi.maintenance;

import com.opensr5.ConfigurationImageMeta;
import com.opensr5.ConfigurationImageMetaVersion0_0;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.IoStream;
import com.rusefi.io.LinkConnector;
import com.rusefi.io.LinkManager;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BinaryProtocolExecutorTest {
    @Test
    void recoveryConnectDoesNotReadThePotentiallyLockedImage() {
        // [tag:post_flash_layout_reset] Preparation must run before the first image download.
        LinkManager link = mock(LinkManager.class);
        LinkConnector connector = mock(LinkConnector.class);
        when(link.getConnector()).thenReturn(connector);
        ConnectionStatusLogic.Listener listener = mock(ConnectionStatusLogic.Listener.class);

        BinaryProtocolExecutor.connect(link, "test", listener, false);

        verify(link).start("test", listener);
        verify(link, never()).startAndConnect(anyString(), any());
        ArgumentCaptor<BinaryProtocol.Arguments> arguments = ArgumentCaptor.forClass(BinaryProtocol.Arguments.class);
        verify(connector).connectAndReadConfiguration(arguments.capture(), same(listener));
        try (LinkManager protocolLink = new LinkManager().setNotifyGlobalStatusOnClose(false)) {
            BinaryProtocol protocol = spy(new BinaryProtocol(protocolLink, mock(IoStream.class)));
            assertTrue(protocol.readImage(arguments.getValue(), new ConfigurationImageMetaVersion0_0(6, "test")));
            verify(protocol, never()).readFullImageFromController(any(ConfigurationImageMeta.class));
        }
    }

    /** A tune upload may take longer than the default action limit. */
    @Test
    void actionTimeoutIsSelectedByTheCaller() {
        for (int timeoutSeconds : new int[]{1, 30}) {
            try (LinkManager link = spy(new LinkManager().setNotifyGlobalStatusOnClose(false))) {
                doReturn(null).when(link).getBinaryProtocol();
                java.util.List<String> lines = new java.util.concurrent.CopyOnWriteArrayList<>();
                com.rusefi.io.UpdateOperationCallbacks callbacks = mock(com.rusefi.io.UpdateOperationCallbacks.class);
                doAnswer(call -> lines.add(call.getArgument(0))).when(callbacks).logLine(anyString());
                java.util.concurrent.atomic.AtomicReference<Boolean> result =
                    new java.util.concurrent.atomic.AtomicReference<>(false);
                BinaryProtocolExecutor.runAction(link, "test", callbacks, bp -> {
                    BinaryProtocol.sleep(2_000);
                    return true;
                }, result, "upload", timeoutSeconds);
                boolean enoughTime = timeoutSeconds > 2;
                assertEquals(enoughTime, result.get());
                assertEquals(enoughTime ? java.util.Collections.emptyList() : java.util.Collections.singletonList(
                    "upload: not finished on port test after 1 seconds, closing the connection"), lines);
            }
        }
    }

    /** Right after a tune save the first reconnect may get an invalid signature reply. */
    @Test
    void transientConnectionFailureIsRetried() throws InterruptedException {
        for (int attempts : new int[]{1, 3}) {
            LinkManager link = mock(LinkManager.class);
            java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
            doAnswer(call -> {
                ConnectionStatusLogic.Listener listener = call.getArgument(1);
                if (calls.incrementAndGet() == 1) listener.onConnectionFailed("No signature");
                else listener.onConnectionEstablished();
                return null;
            }).when(link).startAndConnect(anyString(), any());
            boolean retried = attempts > 1;
            assertEquals(retried, BinaryProtocolExecutor.connectWithRetries(link, "test",
                mock(com.rusefi.io.UpdateOperationCallbacks.class), true, "read", attempts));
            assertEquals(retried ? 2 : 1, calls.get());
            verify(link, times(retried ? 1 : 0)).close();
        }
    }

    @Test
    void persistentConnectionFailureStopsAfterTheLastAttempt() throws InterruptedException {
        LinkManager link = mock(LinkManager.class);
        doAnswer(call -> {
            ((ConnectionStatusLogic.Listener) call.getArgument(1)).onConnectionFailed("No signature");
            return null;
        }).when(link).startAndConnect(anyString(), any());
        org.junit.jupiter.api.Assertions.assertFalse(BinaryProtocolExecutor.connectWithRetries(link, "test",
            mock(com.rusefi.io.UpdateOperationCallbacks.class), true, "read", 3));
        verify(link, times(3)).startAndConnect(anyString(), any());
    }

    @Test
    void uploadTimeoutCanBeOverriddenAndIgnoresInvalidValues() {
        String property = CalibrationsUpdater.UPLOAD_TIMEOUT_PROPERTY;
        String previous = System.getProperty(property);
        try {
            System.clearProperty(property);
            assertEquals(300, CalibrationsUpdater.uploadTimeoutSeconds());
            System.setProperty(property, "600");
            assertEquals(600, CalibrationsUpdater.uploadTimeoutSeconds());
            for (String invalid : new String[]{"0", "-5", "soon"}) {
                System.setProperty(property, invalid);
                assertEquals(300, CalibrationsUpdater.uploadTimeoutSeconds());
            }
        } finally {
            if (previous == null) System.clearProperty(property); else System.setProperty(property, previous);
        }
    }

    @Test
    void normalActionsKeepTheirImageBasedConnection() {
        LinkManager link = mock(LinkManager.class);
        ConnectionStatusLogic.Listener listener = mock(ConnectionStatusLogic.Listener.class);

        BinaryProtocolExecutor.connect(link, "test", listener, true);

        verify(link).startAndConnect("test", listener);
        verifyNoMoreInteractions(link);
    }
}
