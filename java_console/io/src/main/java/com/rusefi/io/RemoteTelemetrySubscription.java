package com.rusefi.io;

import com.devexperts.logging.Logging;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.RemoteSupportOutputBatch;

import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;

/** Serializes subscription changes independently of the WebSocket reader and the gauge delivery worker. */
final class RemoteTelemetrySubscription {
    private static final Logging log = Logging.getLogging(RemoteTelemetrySubscription.class);
    static final long STREAM_TIMEOUT_NANOS = 2_000_000_000L;

    interface Transport {
        boolean supports();
        /** Replaces the previous subscription; null/null stops it. */
        boolean subscribe(byte[] ranges, BiConsumer<Long, byte[]> receiver);
    }

    private final Transport transport;
    private final LongSupplier nanoTime;
    private BinaryProtocol protocol;
    private Delivery delivery;
    private boolean disabled;

    RemoteTelemetrySubscription(Transport transport) {
        this(transport, System::nanoTime);
    }

    RemoteTelemetrySubscription(Transport transport, LongSupplier nanoTime) {
        this.transport = transport;
        this.nanoTime = nanoTime;
    }

    boolean supports() {
        return transport.supports();
    }

    synchronized boolean update(BinaryProtocol current, byte[] ranges, BiConsumer<Long, byte[]> receiver) {
        if (ranges == null && receiver == null) {
            stop(current);
            return true;
        }
        if (receiver == null || !supports()) {
            return false;
        }
        if (current != protocol) {
            disconnect();
            protocol = current;
        }
        if (disabled) {
            return false;
        }
        if (delivery != null && Arrays.equals(delivery.ranges, ranges)) {
            if (delivery.refresh(receiver)) {
                return true;
            }
            stop(current);
            disabled = true;
            return false;
        }
        int size = RemoteSupportOutputBatch.packedStreamSize(ranges);
        if (size < 1) {
            return false;
        }
        if (delivery != null) {
            delivery.close();
        }
        delivery = new Delivery(ranges, size, receiver);
        if (!transport.subscribe(delivery.ranges, delivery::receive)) {
            stop(current);
            disabled = true;
            return false;
        }
        return true;
    }

    synchronized void stop(BinaryProtocol expected) {
        if (protocol == expected && delivery != null) {
            delivery.close();
            delivery = null;
            transport.subscribe(null, null);
        }
    }

    synchronized void disconnect() {
        stop(protocol);
        protocol = null;
        disabled = false;
    }

    /** A retired worker and late frames can touch only their original subscription's slot. */
    private final class Delivery {
        final byte[] ranges;
        final int expectedSize;
        final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "remote telemetry delivery");
            thread.setDaemon(true);
            return thread;
        });
        BiConsumer<Long, byte[]> receiver;
        long lastReceipt = nanoTime.getAsLong();
        byte[] pending;
        long pendingTime;
        boolean running;

        Delivery(byte[] ranges, int size, BiConsumer<Long, byte[]> receiver) {
            this.ranges = ranges.clone();
            this.expectedSize = size;
            this.receiver = receiver;
        }

        synchronized boolean refresh(BiConsumer<Long, byte[]> receiver) {
            if (nanoTime.getAsLong() - lastReceipt > STREAM_TIMEOUT_NANOS) {
                return false;
            }
            this.receiver = receiver;
            return true;
        }

        synchronized void receive(Long time, byte[] data) {
            long now = nanoTime.getAsLong();
            if (receiver == null || time == null || data == null || data.length != expectedSize
                    || now - lastReceipt > STREAM_TIMEOUT_NANOS) {
                return;
            }
            lastReceipt = now;
            pending = data; // The tunnel hands over a new base64-decoded array for every frame.
            pendingTime = time;
            if (!running) {
                running = true;
                worker.execute(this::drain);
            }
        }

        void drain() {
            while (true) {
                BiConsumer<Long, byte[]> destination;
                byte[] sample;
                long time;
                synchronized (this) {
                    if (pending == null) {
                        running = false;
                        return;
                    }
                    destination = receiver;
                    sample = pending;
                    time = pendingTime;
                    pending = null;
                }
                try {
                    destination.accept(time, sample);
                } catch (RuntimeException failure) {
                    log.warn("Remote gauge sample delivery failed", failure);
                }
            }
        }

        synchronized void close() {
            receiver = null;
            pending = null;
            worker.shutdown();
        }
    }
}
