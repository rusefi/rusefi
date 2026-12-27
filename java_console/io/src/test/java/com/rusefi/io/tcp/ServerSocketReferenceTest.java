package com.rusefi.io.tcp;

import com.rusefi.Listener;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeoutException;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerSocketReferenceTest {
    @Test
    void closeWaitsForAcceptToExit() throws Exception {
        CountDownLatch accepting = new CountDownLatch(1);
        CountDownLatch unwinding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (ServerSocket socket = new ServerSocket(0) {
            @Override
            public Socket accept() throws IOException {
                accepting.countDown();
                try {
                    return super.accept();
                } finally {
                    // Hold the accept thread in the shutdown window after close wakes it.
                    unwinding.countDown();
                    try {
                        release.await(5, SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        }; ServerSocketReference listener = BinaryProtocolServer.tcpServerSocket(
                client -> () -> { throw new AssertionError("Unexpected client"); }, 0, "shutdownTest", Listener.empty(), port -> socket)) {
            FutureTask<Void> close = new FutureTask<>(listener::close, null);
            try {
                assertTrue(accepting.await(5, SECONDS));
                new Thread(close).start();
                assertTrue(unwinding.await(5, SECONDS));
                assertThrows(TimeoutException.class, () -> close.get(100, MILLISECONDS));
            } finally {
                release.countDown();
            }
            close.get(5, SECONDS);
        }
    }
}
