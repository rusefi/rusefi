package com.rusefi;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class StartupCanPortSelectionTest {
    @Test
    void identicalAndMixedTransportsFollowSerialSelectionRules() {
        assertSelection("COM1", "COM2");
        assertSelection("SLCAN:COM1", "SLCAN:COM2");
        assertSelection("SocketCAN", "SocketCAN:can1");
        assertSelection("PCAN", "PCAN:PCAN_USBBUS2");
        assertSelection("PCAN", "SocketCAN");
        assertSelection("SLCAN:COM1", "PCAN");
        assertSelection("SocketCAN", "SLCAN:COM2");
        assertSelection("COM1", "SocketCAN:can1");
    }

    private void assertSelection(String first, String second) {
        PortResult ecu = new PortResult(second, SerialPortType.Ecu);
        assertNull(StartupFrame.singleEcuForAutoConnect(Arrays.asList(
            new PortResult(first, SerialPortType.Unknown), new PortResult(second, SerialPortType.CAN))));
        assertSame(ecu, StartupFrame.singleEcuForAutoConnect(Arrays.asList(
            new PortResult(first, SerialPortType.Unknown), ecu)));
        assertNull(StartupFrame.singleEcuForAutoConnect(Arrays.asList(
            new PortResult(first, SerialPortType.EcuWithOpenblt), ecu)));
    }
}
