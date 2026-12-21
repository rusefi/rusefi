package com.rusefi.binaryprotocol;

import com.opensr5.io.DataListener;
import com.rusefi.config.generated.Integration;
import com.rusefi.io.LinkManager;
import com.rusefi.io.serial.AbstractIoStream;
import org.junit.jupiter.api.Test;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class QueuedTextCommandTest {
    static final class AckStream extends AbstractIoStream {
        final IncomingDataBuffer input = new IncomingDataBuffer("queued text test", getStreamStats());
        final AtomicInteger writes = new AtomicInteger();
        Runnable beforeAck = () -> {};
        @Override public IncomingDataBuffer getDataBuffer() { return input; }
        @Override public void setInputListener(DataListener listener) {}
        @Override public void write(byte[] bytes) throws java.io.IOException {
            super.write(bytes);
            writes.incrementAndGet();
            beforeAck.run();
            input.addData(IoHelper.makeCrc32Packet(new byte[]{Integration.TS_RESPONSE_OK}));
        }
    }

    @Test void queuedCommandWaitsThroughUploadWithoutUsingItsWireBudget() throws Exception {
        LinkManager link = new LinkManager().setNotifyGlobalStatusOnClose(false);
        ExecutorService caller = Executors.newSingleThreadExecutor();
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch busy = new CountDownLatch(1);
        try (AckStream stream = new AckStream()) {
            BinaryProtocol protocol = new BinaryProtocol(link, stream);
            link.setBinaryProtocolForTests(protocol);
            link.submit(() -> {
                busy.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue(busy.await(2, TimeUnit.SECONDS));
            AtomicInteger confirmations = new AtomicInteger();
            link.getCommandQueue().addListener(command -> confirmations.incrementAndGet());
            Future<?> result = caller.submit(() -> {
                try {
                    protocol.doSend("hello", false, 2000, 100);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            });
            assertThrows(TimeoutException.class, () -> result.get(250, TimeUnit.MILLISECONDS),
                    "The command must still be waiting behind the upload, not fail its 100 ms wire deadline");
            assertEquals(0, stream.writes.get());
            release.countDown();
            result.get(2, TimeUnit.SECONDS);
            assertEquals(1, stream.writes.get());
            assertEquals(1, confirmations.get());
        } finally {
            release.countDown();
            caller.shutdownNow();
            link.COMMUNICATION_EXECUTOR.shutdownNow();
            assertTrue(caller.awaitTermination(2, TimeUnit.SECONDS));
            assertTrue(link.COMMUNICATION_EXECUTOR.awaitTermination(2, TimeUnit.SECONDS));
        }
    }
    @Test void queueExpiryCancelsTheRequestBeforeItCanExecuteLater() throws Exception {
        LinkManager link = new LinkManager().setNotifyGlobalStatusOnClose(false);
        CountDownLatch release = new CountDownLatch(1);
        try (AckStream stream = new AckStream()) {
            BinaryProtocol protocol = new BinaryProtocol(link, stream);
            link.setBinaryProtocolForTests(protocol);
            AtomicInteger confirmations = new AtomicInteger();
            link.getCommandQueue().addListener(command -> confirmations.incrementAndGet());
            link.submit(() -> {
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            protocol.doSend("hello", false, 30, 100);
            release.countDown();
            link.submit(() -> {}).get(2, TimeUnit.SECONDS);
            assertEquals(0, stream.writes.get());
            assertEquals(0, confirmations.get());
        } finally {
            release.countDown();
            link.COMMUNICATION_EXECUTOR.shutdownNow();
            assertTrue(link.COMMUNICATION_EXECUTOR.awaitTermination(2, TimeUnit.SECONDS));
        }
    }

    @Test void closedStreamDoesNotProduceASyntheticAcknowledgement() throws Exception {
        LinkManager link = new LinkManager().setNotifyGlobalStatusOnClose(false);
        try (AckStream stream = new AckStream()) {
            BinaryProtocol protocol = new BinaryProtocol(link, stream);
            link.setBinaryProtocolForTests(protocol);
            AtomicInteger confirmations = new AtomicInteger();
            link.getCommandQueue().addListener(command -> confirmations.incrementAndGet());
            stream.close();
            protocol.doSend("hello", false, 1000, 100);
            assertEquals(0, stream.writes.get());
            assertEquals(0, confirmations.get());
        } finally {
            link.COMMUNICATION_EXECUTOR.shutdownNow();
            assertTrue(link.COMMUNICATION_EXECUTOR.awaitTermination(2, TimeUnit.SECONDS));
        }
    }

    @Test void wireTimeoutDoesNotInterruptOrRetryAnInFlightCommand() throws Exception {
        LinkManager link = new LinkManager().setNotifyGlobalStatusOnClose(false);
        CountDownLatch release = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean interrupted = new java.util.concurrent.atomic.AtomicBoolean();
        try (AckStream stream = new AckStream()) {
            BinaryProtocol protocol = new BinaryProtocol(link, stream);
            link.setBinaryProtocolForTests(protocol);
            AtomicInteger confirmations = new AtomicInteger();
            link.getCommandQueue().addListener(command -> confirmations.incrementAndGet());
            stream.beforeAck = () -> {
                try {
                    release.await();
                } catch (InterruptedException e) {
                    interrupted.set(true);
                    Thread.currentThread().interrupt();
                }
            };
            protocol.doSend("hello", false, 1000, 50);
            assertEquals(1, stream.writes.get());
            assertEquals(0, confirmations.get());
            assertFalse(interrupted.get());
            release.countDown();
            link.submit(() -> {}).get(2, TimeUnit.SECONDS);
            assertEquals(1, stream.writes.get());
            assertEquals(0, confirmations.get(), "A late reply must not confirm an abandoned caller");
        } finally {
            release.countDown();
            link.COMMUNICATION_EXECUTOR.shutdownNow();
            assertTrue(link.COMMUNICATION_EXECUTOR.awaitTermination(2, TimeUnit.SECONDS));
        }
    }

}
