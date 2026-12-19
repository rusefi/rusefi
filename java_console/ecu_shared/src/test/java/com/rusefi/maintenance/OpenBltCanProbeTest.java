package com.rusefi.maintenance;

import com.rusefi.io.can.CanAddress;
import com.rusefi.io.can.ClassicCanFrame;
import com.rusefi.io.can.RawCanPort;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** [tag:openblt_can_discovery] */
class OpenBltCanProbeTest {
    private static final CanAddress REQUEST = new CanAddress(0x10667, true);
    private static final CanAddress RESPONSE = new CanAddress(0x107E1, true);

    @Test
    void bootloaderIsFoundWithoutTheFrameThatRebootsRunningFirmwareAndIsReleasedAgain() {
        FakePort port = new FakePort();
        port.replies.add(new byte[]{(byte) 0xFF, 0x10, 0x01, 0x08, 0x00, 0x08, 0x01, 0x01});
        port.replies.add(new byte[]{(byte) 0xFF});

        assertTrue(OpenBltCanProbe.isBootloaderPresent(port));

        assertEquals(RESPONSE, port.openAddress);
        assertEquals(2, port.sent.size());
        assertTrue(port.sent.stream().allMatch(frame -> REQUEST.equals(frame.getAddress())));
        byte[] connect = port.sent.get(0).getPayload();
        // Firmware treats exactly {FF 00} with DLC 2 as "reboot into OpenBLT"; the scanner must not send it.
        assertEquals(8, connect.length);
        assertEquals((byte) 0xFF, connect[0]);
        assertEquals(1, connect[1]);
        assertArrayEquals(new byte[]{(byte) 0xFE}, port.sent.get(1).getPayload(),
            "the session is closed so a normally booting ECU is not held in its bootloader");
        assertEquals(1, port.closeCount);
    }

    @Test
    void silentBusIsNotABootloaderAndGetsNoDisconnect() {
        FakePort port = new FakePort();

        assertFalse(OpenBltCanProbe.isBootloaderPresent(port));

        assertEquals(1, port.sent.size());
        assertEquals(1, port.closeCount);
    }

    @Test
    void unavailableAdapterIsNotABootloader() {
        FakePort port = new FakePort();
        port.openFailure = new IOException("adapter busy");

        assertFalse(OpenBltCanProbe.isBootloaderPresent(port));
        assertTrue(port.sent.isEmpty());
    }

    @Test
    void lostDisconnectReplyStillReportsTheBootloader() {
        FakePort port = new FakePort();
        port.replies.add(new byte[]{(byte) 0xFF, 0x10, 0x01, 0x08, 0x00, 0x08, 0x01, 0x01});

        assertTrue(OpenBltCanProbe.isBootloaderPresent(port));
        assertEquals(1, port.closeCount);
    }

    private static class FakePort implements RawCanPort {
        final List<ClassicCanFrame> sent = new ArrayList<>();
        final ArrayDeque<byte[]> replies = new ArrayDeque<>();
        CanAddress openAddress;
        IOException openFailure;
        int closeCount;

        @Override
        public void open(CanAddress receiveAddress) throws IOException {
            if (openFailure != null) {
                throw openFailure;
            }
            openAddress = receiveAddress;
        }

        @Override
        public void send(ClassicCanFrame frame) {
            sent.add(frame);
        }

        @Override
        public Optional<ClassicCanFrame> receive(int timeoutMs) {
            byte[] reply = replies.poll();
            return reply == null ? Optional.empty() : Optional.of(new ClassicCanFrame(RESPONSE, reply));
        }

        @Override
        public void close() {
            closeCount++;
        }
    }
}
