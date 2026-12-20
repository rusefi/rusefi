package com.rusefi.io.can;

import com.rusefi.config.generated.VariableRegistryValues;
import com.rusefi.ui.StatusConsumer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class GsUsbRawPortTest {
    private static final CanAddress REPLY = new CanAddress(0x720, false);
    private final FakeUsb device = new FakeUsb();
    private final GsUsbRawPort port = new GsUsbRawPort("candleLight:test", name -> device);

    @Test
    void classic500kUsesChannelZeroAndReleasesTheHandleOnce() throws IOException {
        port.open(REPLY);
        assertEquals(Arrays.asList(0, 5, 4, 2, 1, 2), device.requests);
        assertArrayEquals(new byte[]{(byte) 0xef, (byte) 0xbe, 0, 0}, device.outputs.get(0));
        assertArrayEquals(new byte[8], device.outputs.get(1));
        assertArrayEquals(new byte[]{6,0,0,0, 7,0,0,0, 2,0,0,0, 1,0,0,0, 6,0,0,0}, device.outputs.get(2));
        assertArrayEquals(new byte[]{1,0,0,0, 0,0,0,0}, device.outputs.get(3));
        port.close();
        port.close();
        assertArrayEquals(new byte[8], device.outputs.get(4));
        assertEquals(1, device.closes);
        assertThrows(IOException.class, () -> port.receive(1));
    }

    @Test
    void reconnectDrainsQueuedUsbFramesAndKeepsTheFreshReply() throws IOException {
        port.open(REPLY);
        // The adapter's receive queue outlives the handle. Both frames match the ECU filter.
        byte[] tail = packet(-1, REPLY.getId(), 'T');
        tail[12] = 0x23; // ISO-TP consecutive frame from the previous response
        device.in.add(tail);
        device.in.add(packet(-1, REPLY.getId(), 'S'));
        port.close();

        // Reconnection creates a new port, so draining only on a second open of the same object misses this.
        try (RawCanPort reopened = new GsUsbRawPort("candleLight:test", name -> device)) {
            reopened.open(REPLY);
            device.in.add(packet(-1, REPLY.getId(), 'F'));

            assertArrayEquals(new byte[]{1, 'F'}, reopened.receive(100).get().getPayload());
        }
    }

    @Test
    void failedDrainReleasesHandleWithoutStartingCan() {
        device.repeatPacket = true;
        IOException error = assertThrows(IOException.class, () -> port.open(REPLY));
        assertTrue(error.getMessage().contains("did not drain"));
        assertEquals(Arrays.asList(0, 5, 4, 2), device.requests);
        assertEquals(1, device.closes);
    }

    @Test
    void unsupportedDevicesNeverStartAndFailedInitializationReleasesTheHandle() throws IOException {
        device.clock = 80_000_000;
        assertThrows(IOException.class, () -> port.open(REPLY));
        device.clock = 48_000_000;
        device.lastChannel = 1;
        assertThrows(IOException.class, () -> port.open(REPLY));
        assertFalse(device.requests.contains(2));
        device.lastChannel = 0;
        device.failRequest = 1;
        assertThrows(IOException.class, () -> port.open(REPLY));
        port.close();
        assertEquals(3, device.closes);
    }

    @Test
    void isoTpCanSendWhileReaderWaitsAndIgnoresEchoesAndUnrelatedFrames() throws Exception {
        BlockingQueue<byte[]> replies = new LinkedBlockingQueue<>();
        try (PCanIoStream stream = PCanIoStream.createStream(StatusConsumer.VOID, port)) {
            assertNotNull(stream);
            stream.setInputListener(replies::add);
            assertTrue(device.reading.await(2, TimeUnit.SECONDS));
            stream.write(new byte[]{'Q'});
            assertEquals(VariableRegistryValues.CAN_ECU_SERIAL_RX_ID, le(device.sent).getInt(4));
            assertArrayEquals(new byte[]{2,0,0,0, 1,'Q',0,0,0,0,0,0}, Arrays.copyOfRange(device.sent, 8, 20));
            int id = VariableRegistryValues.CAN_ECU_SERIAL_TX_ID;
            device.in.add(packet(0, id, 'E'));
            device.in.add(packet(-1, 0x40000000 | id, 'R'));
            device.in.add(packet(-1, 0x80000000 | id, 'X'));
            device.in.add(packet(-1, id ^ 1, 'U'));
            device.in.add(packet(-1, id, 'A'));
            assertArrayEquals(new byte[]{'A'}, replies.poll(2, TimeUnit.SECONDS));
        }
        assertFalse(device.closedDuringRead);
        assertEquals(1, device.closes);
    }

    @Test
    void acceptsExtendedAnnouncementsAndFailsOnCorruptOrLostFrames() throws IOException {
        port.acceptAlso(CanTuningAnnouncement.ADDRESS);
        try (RawCanPort opened = port) {
            opened.open(REPLY);
            device.in.add(packet(-1, 0x80000000 | CanTuningAnnouncement.ADDRESS.getId(), 'A'));
            assertEquals(CanTuningAnnouncement.ADDRESS, opened.receive(100).get().getAddress());
            assertFalse(opened.receive(2).isPresent());
            device.in.add(new byte[19]);
            device.in.add(packet(-1, 0x20000000, 'B'));
            for (int index : new int[]{8, 9, 10}) {
                byte[] invalid = packet(-1, 0x720, 'C');
                invalid[index] = (byte) (index == 8 ? 9 : 1);
                device.in.add(invalid);
            }
            for (int i = 0; i < 5; i++) {
                assertThrows(IOException.class, () -> opened.receive(100));
            }
        }
    }

    @Test
    void oversizedUsbTransferMustNotLookLikeAClassicFrame() throws IOException {
        try (RawCanPort opened = port) {
            opened.open(REPLY);
            device.in.add(Arrays.copyOf(packet(-1, 0x720, 'A'), 24));
            assertThrows(IOException.class, () -> opened.receive(100));
        }
    }

    @Test
    void unplugDuringResetStillReleasesWinUsb() throws IOException {
        port.open(REPLY);
        device.failRequest = 2;
        assertThrows(IOException.class, port::close);
        port.close();
        assertEquals(1, device.closes);
    }

    private static ByteBuffer le(byte[] bytes) {
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static byte[] packet(int echo, int id, char data) {
        byte[] packet = new byte[20];
        le(packet).putInt(echo).putInt(id);
        packet[8] = 2;
        packet[12] = 1;
        packet[13] = (byte) data;
        return packet;
    }

    private static class FakeUsb implements GsUsbRawPort.Usb {
        final List<Integer> requests = new ArrayList<>();
        final List<byte[]> outputs = new ArrayList<>();
        final BlockingQueue<byte[]> in = new LinkedBlockingQueue<>();
        final CountDownLatch reading = new CountDownLatch(1);
        volatile boolean inRead;
        boolean closedDuringRead;
        boolean repeatPacket;
        boolean channelStarted;
        int clock = 48_000_000;
        byte lastChannel;
        int failRequest = -1;
        int closes;
        byte[] sent;

        @Override
        public void control(int request, boolean input, byte[] data) throws IOException {
            requests.add(request);
            if (request == failRequest) {
                throw new IOException("Device removed");
            }
            if (!input) {
                if (request == 2) {
                    channelStarted = le(data).getInt() == 1;
                }
                outputs.add(data);
            } else if (request == 5) {
                assertEquals(12, data.length);
                data[3] = lastChannel;
            } else {
                assertEquals(40, data.length);
                le(data).putInt(4, clock);
            }
        }

        @Override
        public int read(byte[] frame, int timeoutMs) throws IOException {
            if (repeatPacket) {
                return 20;
            }
            inRead = true;
            if (channelStarted) {
                reading.countDown();
            }
            try {
                byte[] next = in.poll(timeoutMs, TimeUnit.MILLISECONDS);
                if (next == null) {
                    return 0;
                }
                int count = Math.min(next.length, frame.length);
                System.arraycopy(next, 0, frame, 0, count);
                return count;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            } finally {
                inRead = false;
            }
        }

        @Override
        public void write(byte[] frame) {
            sent = frame;
        }

        @Override
        public void close() {
            closedDuringRead = inRead;
            closes++;
        }
    }
}
