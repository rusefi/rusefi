package com.rusefi.io.can;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import peak.can.basic.TPCANHandle;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeCanPortsTest {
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
