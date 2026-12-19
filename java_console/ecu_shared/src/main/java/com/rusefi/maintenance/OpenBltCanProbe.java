package com.rusefi.maintenance;

import com.rusefi.io.can.RawCanPort;
import com.rusefi.libopenblt.transport.XcpCan;

import java.io.IOException;

/**
 * Passive-enough discovery of an OpenBLT bootloader on a CAN bus, for the port scanner.
 * <p>
 * Running rusEFI firmware reboots into OpenBLT when it sees the exact two-byte XCP CONNECT
 * {@code FF 00} (see isOpenBltCanFrame in firmware/controllers/can/can_rx.cpp). A scanner must never
 * do that to a running ECU, so this probe sends a CONNECT the application ignores (eight bytes, mode
 * byte 1) while OpenBLT, which looks only at the command byte, still answers it.
 * <p>
 * The probe then sends DISCONNECT: OpenBLT does not start the application while a host is connected,
 * so leaving the session open would hold a normally booting ECU in its bootloader.
 * [tag:openblt_can_discovery]
 */
public final class OpenBltCanProbe {
    static final byte[] DISCOVERY_CONNECT = {(byte) 0xFF, 0x01, 0, 0, 0, 0, 0, 0};
    static final byte[] DISCONNECT = {(byte) 0xFE};
    private static final int CONNECT_RESPONSE_BYTES = 8;
    // Same budget as the flasher's XCP T6; a resident bootloader answers within a few milliseconds.
    private static final int RESPONSE_TIMEOUT_MS = 50;

    private OpenBltCanProbe() {
    }

    /** @return true only for a positive XCP CONNECT response; the port is always closed again. */
    public static boolean isBootloaderPresent(RawCanPort port) {
        XcpCan transport = new XcpCan(port, OpenBltFlasher.RUSEFI_OPENBLT_REQUEST, OpenBltFlasher.RUSEFI_OPENBLT_RESPONSE);
        int timeoutMs = RESPONSE_TIMEOUT_MS;
        try {
            transport.connect();
        } catch (IOException | RuntimeException e) {
            return false;
        }
        try {
            byte[] response = transport.sendPacket(DISCOVERY_CONNECT, timeoutMs, CONNECT_RESPONSE_BYTES);
            if ((response[0] & 0xFF) != 0xFF) {
                return false;
            }
            try {
                transport.sendPacket(DISCONNECT, timeoutMs, 1);
            } catch (IOException ignored) {
                // The bootloader was positively identified; a lost DISCONNECT reply does not change that.
            }
            return true;
        } catch (IOException e) {
            return false;
        } finally {
            try {
                transport.disconnect();
            } catch (IOException | RuntimeException ignored) {
                // Nothing to recover: the next scan opens the adapter again.
            }
        }
    }
}
