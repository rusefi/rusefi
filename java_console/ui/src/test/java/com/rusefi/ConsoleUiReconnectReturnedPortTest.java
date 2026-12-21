package com.rusefi;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests {@link ConsoleUI#shouldReconnectReturnedPort}: after a cable replug the console reconnects as soon
 * as the scanner identifies the ECU on its old port again, instead of waiting for the watchdog retry.
 */
public class ConsoleUiReconnectReturnedPortTest {
    private static final String PORT = "COM4";
    private static final Set<String> PORT_PRESENT = Collections.singleton(PORT);

    private static List<PortResult> ecus(final String... ports) {
        return Arrays.stream(ports).map(p -> new PortResult(p, SerialPortType.Ecu)).collect(Collectors.toList());
    }

    @Test
    public void reconnectsWhenTheLostEcuIsBackOnItsPort() {
        assertTrue(ConsoleUI.shouldReconnectReturnedPort(PORT, true, PORT_PRESENT, ecus(PORT), true, false));
    }

    @Test
    public void ecuWithOpenbltOnTheSamePortCounts() {
        List<PortResult> ecu = Collections.singletonList(new PortResult(PORT, SerialPortType.EcuWithOpenblt));

        assertTrue(ConsoleUI.shouldReconnectReturnedPort(PORT, true, PORT_PRESENT, ecu, true, false));
    }

    @Test
    public void portThatNeverWentAwayIsLeftToTheWatchdog() {
        assertFalse(ConsoleUI.shouldReconnectReturnedPort(PORT, false, PORT_PRESENT, ecus(PORT), true, false));
    }

    @Test
    public void waitsUntilTheScannerHasIdentifiedTheEcu() {
        // the port is back but its probe has not finished yet
        assertFalse(ConsoleUI.shouldReconnectReturnedPort(PORT, true, PORT_PRESENT, ecus(), true, false));
    }

    @Test
    public void staleScannerResultWhileThePortIsStillGoneDoesNothing() {
        assertFalse(ConsoleUI.shouldReconnectReturnedPort(PORT, true, Collections.emptySet(), ecus(PORT), true, false));
    }

    @Test
    public void userDisconnectIsRespected() {
        assertFalse(ConsoleUI.shouldReconnectReturnedPort(PORT, true, PORT_PRESENT, ecus(PORT), false, false));
    }

    @Test
    public void alreadyConnectedDoesNothing() {
        assertFalse(ConsoleUI.shouldReconnectReturnedPort(PORT, true, PORT_PRESENT, ecus(PORT), true, true));
    }

    @Test
    public void neverConnectedSessionHasNothingToReconnect() {
        assertFalse(ConsoleUI.shouldReconnectReturnedPort(null, true, PORT_PRESENT, ecus(PORT), true, false));
    }

    @Test
    public void tcpLinkIsNotASerialReplug() {
        String tcp = "localhost:29001";

        assertFalse(ConsoleUI.shouldReconnectReturnedPort(tcp, true, Collections.singleton(tcp), ecus(tcp), true, false));
    }
}
