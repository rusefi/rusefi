package com.rusefi.io.can;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import peak.can.basic.TPCANHandle;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeCanPortsTest {
    private static final String DEVICE = "\\\\?\\usb#VID_1D50&PID_606F&MI_00#ABC123#{guid}";

    @Test
    void slcanRawPortUsesTheSelectedSerialDeviceAt500K() {
        assertEquals("SLCAN COM7 (bitrate S6)", NativeCanPorts.rawPort("SLCAN:COM7").describe());
        assertEquals("SLCAN /dev/ttyACM1 (bitrate S6)", NativeCanPorts.rawPort("slcan:/dev/ttyACM1").describe());
        assertThrows(IllegalArgumentException.class, () -> NativeCanPorts.rawPort("SLCAN:"));
    }

    @Test
    void windowsCanDiscoverEitherBackendIndependently() {
        List<String> pcan = Collections.singletonList("PCAN");
        List<String> candle = Collections.singletonList("candleLight:abc123");
        assertEquals(candle, NativeCanPorts.windowsPorts(Collections::emptyList, () -> DEVICE));
        assertEquals(candle, NativeCanPorts.windowsPorts(() -> { throw new UnsatisfiedLinkError(); }, () -> DEVICE));
        assertEquals(pcan, NativeCanPorts.windowsPorts(() -> pcan, () -> { throw new UnsatisfiedLinkError(); }));
        assertEquals(Arrays.asList("PCAN", "candleLight:abc123"), NativeCanPorts.windowsPorts(() -> pcan, () -> DEVICE));
        assertTrue(NativeCanPorts.rawPort(candle.get(0)) instanceof GsUsbRawPort);
    }

    @Test
    void onlyTheCanInterfaceIsEligibleAndAmbiguityDoesNotPickTheFirstDevice() throws IOException {
        String dfu = DEVICE.replace("MI_00", "MI_01");
        String other = DEVICE.replace("606F", "0001");
        assertNull(CandleLightWinUsb.selectPath(dfu + "\0" + other + "\0\0"));
        assertEquals(DEVICE, CandleLightWinUsb.selectPath(dfu + "\0" + DEVICE + "\0\0"));
        assertThrows(IOException.class, () -> CandleLightWinUsb.selectPath(DEVICE + "\0" + DEVICE.replace("ABC", "DEF")));
    }

    @Test
    void socketCanDiscoversCanInterfacesOnceAndHonorsExplicitDevice(@TempDir Path interfaces) throws IOException {
        for (String device : Arrays.asList("can0", "can1", "vcan3", "eth0")) {
            Files.write(Files.createDirectory(interfaces.resolve(device)).resolve("type"),
                Collections.singletonList(device.equals("eth0") ? "1" : "280"));
        }
        assertEquals(Arrays.asList("SocketCAN", "SocketCAN:can1", "SocketCAN:vcan3"),
            NativeCanPorts.socketPorts(interfaces, null));
        assertEquals(Collections.singletonList("SocketCAN"), NativeCanPorts.socketPorts(interfaces, "can1"));
        assertEquals("can1", NativeCanPorts.socketDevice("SocketCAN:can1"));
    }

    @Test
    void pcanDiscoversUsbChannelsAndSelectsTheChosenHandle() {
        assertEquals(Arrays.asList("PCAN", "PCAN:PCAN_USBBUS3"), NativeCanPorts.pcanPorts(
            channel -> channel == TPCANHandle.PCAN_USBBUS1 || channel == TPCANHandle.PCAN_USBBUS3));
        assertEquals("PCAN PCAN_USBBUS3 at 500 kbit/s", NativeCanPorts.rawPort("PCAN:PCAN_USBBUS3").describe());
    }
}
