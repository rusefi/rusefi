package com.rusefi.mcp;

import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.io.LinkManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.Mockito.*;

class McpEcuConnectionTest {
    private final LinkManager link = mock(LinkManager.class);
    private final BinaryProtocol protocol = mock(BinaryProtocol.class);
    private final ExecutorService wire = Executors.newSingleThreadExecutor(r -> new Thread(r, "test ECU wire"));
    private final AtomicBoolean current = new AtomicBoolean(true);

    private McpEcuConnection connection() throws Exception {
        when(link.getBinaryProtocol()).thenReturn(protocol);
        when(link.submit(any(Runnable.class))).thenAnswer(call -> wire.submit((Runnable) call.getArgument(0)));
        return new McpEcuConnection(link, protocol, current::get);
    }

    @AfterEach
    void close() throws Exception {
        wire.shutdownNow();
        assertTrue(wire.awaitTermination(5, TimeUnit.SECONDS));
    }

    @Test
    void exchangesOnCommunicationThreadAndPreservesTheResponseCode() throws Exception {
        McpEcuConnection connection = connection();
        protocol.signature = "rusEFI test.gpec2a.1";
        byte[] reply = {0, 1, 2};
        when(protocol.executeCommand(eq('j'), aryEq(new byte[]{'T', '?'}), anyString(), eq(3000)))
                .thenAnswer(call -> {
                    assertEquals("test ECU wire", Thread.currentThread().getName());
                    return reply;
                });
        assertEquals(protocol.signature, connection.getSignature());
        assertArrayEquals(reply, connection.exchange(new byte[]{'j', 'T', '?'}, 3000));
        verify(protocol, times(1)).executeCommand(anyChar(), any(byte[].class), anyString(), anyInt());
    }

    @Test
    void rejectsChangedOrClosedConnectionBeforeSending() throws Exception {
        McpEcuConnection connection = connection();
        current.set(false);
        assertThrows(IOException.class, connection::getSignature);
        assertThrows(IOException.class, () -> connection.exchange(new byte[]{'j'}, 100));
        current.set(true);
        when(link.getBinaryProtocol()).thenReturn(mock(BinaryProtocol.class));
        assertThrows(IOException.class, () -> connection.exchange(new byte[]{'j'}, 100));
        when(link.getBinaryProtocol()).thenReturn(protocol);
        when(protocol.isClosed()).thenReturn(true);
        assertThrows(IOException.class, () -> connection.exchange(new byte[]{'j'}, 100));
        verify(protocol, never()).executeCommand(anyChar(), any(byte[].class), anyString(), anyInt());
    }

    @Test
    void rechecksConnectionAfterWaitingInQueue() throws Exception {
        McpEcuConnection connection = connection();
        CountDownLatch queued = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        wire.submit(() -> {
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        when(link.submit(any(Runnable.class))).thenAnswer(call -> {
            Future<?> task = wire.submit((Runnable) call.getArgument(0));
            queued.countDown();
            return task;
        });
        ExecutorService caller = Executors.newSingleThreadExecutor();
        try {
            Future<?> result = caller.submit(() -> assertThrows(IOException.class,
                    () -> connection.exchange(new byte[]{'j'}, 1000)));
            assertTrue(queued.await(5, TimeUnit.SECONDS));
            current.set(false);
            release.countDown();
            result.get(5, TimeUnit.SECONDS);
            verify(protocol, never()).executeCommand(anyChar(), any(byte[].class), anyString(), anyInt());
        } finally {
            release.countDown();
            caller.shutdownNow();
            assertTrue(caller.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void rejectsResponseFromAConnectionThatChangedDuringTheExchange() throws Exception {
        McpEcuConnection connection = connection();
        when(protocol.executeCommand(anyChar(), any(byte[].class), anyString(), anyInt())).thenAnswer(call -> {
            current.set(false);
            return new byte[]{0};
        });
        assertThrows(IOException.class, () -> connection.exchange(new byte[]{'j'}, 100));
        verify(protocol, times(1)).executeCommand(anyChar(), any(byte[].class), anyString(), anyInt());
    }

    @Test
    void validatesRequestBoundsWithoutQueueing() throws Exception {
        McpEcuConnection connection = connection();
        assertThrows(IllegalArgumentException.class, () -> connection.exchange(null, 100));
        assertThrows(IllegalArgumentException.class, () -> connection.exchange(new byte[0], 100));
        assertThrows(IllegalArgumentException.class, () -> connection.exchange(new byte[65536], 100));
        assertThrows(IllegalArgumentException.class, () -> connection.exchange(new byte[]{'j'}, 0));
        assertThrows(IllegalArgumentException.class, () -> connection.exchange(new byte[]{'j'}, 120001));
        verify(link, never()).submit(any(Runnable.class));
    }
}
