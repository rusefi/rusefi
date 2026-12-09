package com.rusefi.io;

import com.rusefi.binaryprotocol.BinaryProtocol;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class RemoteTelemetrySubscriptionTest {
    private static final class FakeTransport implements RemoteTelemetrySubscription.Transport {
        final List<byte[]> requests = new ArrayList<>();
        final List<BiConsumer<Long, byte[]>> receivers = new ArrayList<>();
        boolean supported = true;

        @Override
        public boolean supports() {
            return supported;
        }

        @Override
        public boolean subscribe(byte[] ranges, BiConsumer<Long, byte[]> receiver) {
            requests.add(ranges);
            receivers.add(receiver);
            return true;
        }
    }

    @Test
    void unchangedRangesUpdateReceiverWithoutResubscribing() throws Exception {
        FakeTransport transport = new FakeTransport();
        RemoteTelemetrySubscription subscription = new RemoteTelemetrySubscription(transport);
        BinaryProtocol protocol = mock(BinaryProtocol.class);
        byte[] ranges = {0, 0, 0, 2};
        LinkedBlockingQueue<byte[]> delivered = new LinkedBlockingQueue<>();
        try {
            assertTrue(subscription.update(protocol, ranges, (time, data) -> { }));
            assertTrue(subscription.update(protocol, ranges, (time, data) -> delivered.add(data)));
            assertEquals(1, transport.requests.size());

            transport.receivers.get(0).accept(123L, new byte[]{4, 5});
            assertArrayEquals(new byte[]{4, 5}, delivered.poll(1, TimeUnit.SECONDS));
            assertEquals(4, transport.requests.get(0).length);
        } finally {
            subscription.disconnect();
        }
    }

    @Test
    void changedRangesInstallTheNewReceiverAfterInvalidatingTheOldPlan() throws Exception {
        FakeTransport transport = new FakeTransport();
        RemoteTelemetrySubscription subscription = new RemoteTelemetrySubscription(transport);
        BinaryProtocol protocol = mock(BinaryProtocol.class);
        LinkedBlockingQueue<byte[]> delivered = new LinkedBlockingQueue<>();
        try {
            assertTrue(subscription.update(protocol, new byte[]{0, 0, 0, 1}, (time, data) -> { }));
            assertTrue(subscription.update(protocol, new byte[]{0, 0, 0, 2}, (time, data) -> delivered.add(data)));
            assertEquals(2, transport.requests.size()); // subscribeTelemetry replaces the previous wire subscription
            transport.receivers.get(0).accept(120L, new byte[]{9});
            transport.receivers.get(1).accept(123L, new byte[]{4, 5});
            assertArrayEquals(new byte[]{4, 5}, delivered.poll(1, TimeUnit.SECONDS));
        } finally {
            subscription.disconnect();
        }
    }

    @Test
    void rejectsOversizedOrMalformedRangeRequests() {
        FakeTransport transport = new FakeTransport();
        RemoteTelemetrySubscription subscription = new RemoteTelemetrySubscription(transport);
        BinaryProtocol protocol = mock(BinaryProtocol.class);
        try {
            assertFalse(subscription.update(protocol, new byte[3], (time, data) -> { }));
            byte[] tooManyOutputBytes = {0, 0, 0x09, 0x61}; // 2401
            assertFalse(subscription.update(protocol, tooManyOutputBytes, (time, data) -> { }));
            byte[] tooManyRanges = new byte[260];
            assertFalse(subscription.update(protocol, tooManyRanges, (time, data) -> { }));
            assertTrue(transport.requests.isEmpty());
        } finally {
            subscription.disconnect();
        }
    }

    @Test
    void deliveryIsLatestWinsWithOnlyOnePendingSample() throws Exception {
        FakeTransport transport = new FakeTransport();
        RemoteTelemetrySubscription subscription = new RemoteTelemetrySubscription(transport);
        BinaryProtocol protocol = mock(BinaryProtocol.class);
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch secondDelivered = new CountDownLatch(1);
        List<Long> delivered = new java.util.concurrent.CopyOnWriteArrayList<>();
        try {
            assertTrue(subscription.update(protocol, new byte[]{0, 0, 0, 1}, (time, data) -> {
                delivered.add(time);
                if (time == 1L) {
                    firstStarted.countDown();
                    try {
                        releaseFirst.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                } else {
                    secondDelivered.countDown();
                }
            }));
            BiConsumer<Long, byte[]> relayReceiver = transport.receivers.get(0);
            relayReceiver.accept(1L, new byte[]{1});
            assertTrue(firstStarted.await(1, TimeUnit.SECONDS));
            relayReceiver.accept(2L, new byte[]{2});
            relayReceiver.accept(3L, new byte[]{3});
            releaseFirst.countDown();
            assertTrue(secondDelivered.await(1, TimeUnit.SECONDS));
            assertEquals(java.util.Arrays.asList(1L, 3L), delivered);
        } finally {
            releaseFirst.countDown();
            subscription.disconnect();
        }
    }

    @Test
    void timeoutDisablesUntilProtocolChangesAndOldProtocolCannotStopNewStream() {
        FakeTransport transport = new FakeTransport();
        AtomicLong now = new AtomicLong();
        RemoteTelemetrySubscription subscription = new RemoteTelemetrySubscription(transport, now::get);
        BinaryProtocol first = mock(BinaryProtocol.class);
        BinaryProtocol second = mock(BinaryProtocol.class);
        byte[] ranges = {0, 0, 0, 1};
        try {
            assertTrue(subscription.update(first, ranges, (time, data) -> { }));
            now.set(RemoteTelemetrySubscription.STREAM_TIMEOUT_NANOS + 1);
            transport.receivers.get(0).accept(1L, new byte[]{1});
            assertFalse(subscription.update(first, ranges, (time, data) -> { }));
            subscription.stop(first);
            assertFalse(subscription.update(first, ranges, (time, data) -> { }));
            assertTrue(subscription.update(second, ranges, (time, data) -> { }));
            transport.receivers.get(0).accept(7L, new byte[]{7});
            subscription.stop(first);
            assertTrue(subscription.update(second, ranges, (time, data) -> { }));
            assertEquals(3, transport.requests.size());
        } finally {
            subscription.disconnect();
        }
    }

    @Test
    void disconnectCanRecreateDeliveryWorkerForTheResumedProtocol() throws Exception {
        FakeTransport transport = new FakeTransport();
        RemoteTelemetrySubscription subscription = new RemoteTelemetrySubscription(transport);
        BinaryProtocol first = mock(BinaryProtocol.class);
        BinaryProtocol resumed = mock(BinaryProtocol.class);
        CountDownLatch delivered = new CountDownLatch(1);
        byte[] ranges = {0, 0, 0, 1};
        try {
            assertTrue(subscription.update(first, ranges, (time, data) -> { }));
            subscription.disconnect();
            assertTrue(subscription.update(resumed, ranges, (time, data) -> delivered.countDown()));
            transport.receivers.get(2).accept(456L, new byte[]{9});
            assertTrue(delivered.await(1, TimeUnit.SECONDS));
        } finally {
            subscription.disconnect();
        }
    }
}
