package com.rusefi.io.can.isotp;

import com.rusefi.core.net.PropertiesHolder;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlowControlledIsoTpConnectorTest {
    private static final String PROPERTY = "isotp_flow_control_timeout_ms";

    private static void withTimeout(String value, Runnable test) {
        Properties properties = PropertiesHolder.INSTANCE.getProperties();
        Object old = properties.remove(PROPERTY);
        if (value != null) {
            properties.setProperty(PROPERTY, value);
        }
        try {
            test.run();
        } finally {
            properties.remove(PROPERTY);
            if (old != null) {
                properties.put(PROPERTY, old);
            }
        }
    }

    @Test
    void queuedWriteStartsAfterSegmentedWriteCompletes() throws Exception {
        exerciseQueuedWriter(false);
    }

    @Test
    void queuedWriteFailsWithoutSendingAfterFirstTransferAborts() throws Exception {
        exerciseQueuedWriter(true);
    }

    private static void exerciseQueuedWriter(boolean abort) throws Exception {
        CountDownLatch firstFrame = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);
        List<Integer> headers = Collections.synchronizedList(new ArrayList<>());
        FlowControlledIsoTpConnector connector = new FlowControlledIsoTpConnector(0x710) {
            @Override
            public void sendCanData(byte[] frame) {
                headers.add((int) frame[0]);
                if (frame[0] == 0x10) {
                    firstFrame.countDown();
                    try {
                        assertTrue(releaseFirst.await(5, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(e);
                    }
                    acceptFlowControl(new byte[]{(byte) (abort ? 0x32 : 0x30), 0, 0});
                }
            }
        };
        ExecutorService writers = Executors.newFixedThreadPool(2);
        try {
            Future<Void> first = writers.submit(() -> {
                connector.write(new byte[8]);
                return null;
            });
            assertTrue(firstFrame.await(5, TimeUnit.SECONDS));
            Future<Void> second = writers.submit(() -> {
                secondStarted.countDown();
                connector.write(new byte[]{42});
                return null;
            });
            assertTrue(secondStarted.await(5, TimeUnit.SECONDS));
            assertThrows(TimeoutException.class, () -> second.get(200, TimeUnit.MILLISECONDS));
            assertEquals(List.of(0x10), headers);
            releaseFirst.countDown();
            if (abort) {
                assertTrue(assertThrows(ExecutionException.class,
                    () -> first.get(5, TimeUnit.SECONDS)).getCause() instanceof IOException);
                assertTrue(assertThrows(ExecutionException.class,
                    () -> second.get(5, TimeUnit.SECONDS)).getCause() instanceof IOException);
                assertEquals(List.of(0x10), headers);
            } else {
                first.get(5, TimeUnit.SECONDS);
                second.get(5, TimeUnit.SECONDS);
                assertEquals(List.of(0x10, 0x21, 1), headers);
            }
        } finally {
            releaseFirst.countDown();
            connector.close();
            writers.shutdownNow();
            assertTrue(writers.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void defaultAndConfiguredTimeout() {
        withTimeout(null, () -> assertEquals(200,
                FlowControlledIsoTpConnector.configuredFlowControlTimeoutMs()));
        withTimeout(" 1000 ", () -> assertEquals(1000,
                FlowControlledIsoTpConnector.configuredFlowControlTimeoutMs()));
    }

    @Test
    void rejectsInvalidTimeout() {
        for (String value : new String[]{"0", "-1", "60001", "abc", ""}) {
            withTimeout(value, () -> assertThrows(IllegalArgumentException.class,
                    FlowControlledIsoTpConnector::configuredFlowControlTimeoutMs));
        }
    }
}
