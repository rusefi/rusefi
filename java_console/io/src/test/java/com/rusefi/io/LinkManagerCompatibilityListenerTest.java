package com.rusefi.io;

import com.rusefi.binaryprotocol.RemoteSupportOutputBatch;
import com.rusefi.core.RusEfiSignature;
import com.rusefi.core.SignatureHelper;
import com.rusefi.core.io.UnsupportedEcuInfo;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class LinkManagerCompatibilityListenerTest {
    @Test
    void candleLightFirmwareHandoffRequiresADeviceInstance() {
        String port = "candleLight:demo";
        assertTrue(LinkManager.isNativeCanPort(port));
        assertTrue(LinkManager.isSpecialNotSerial(port));
        assertTrue(LinkManager.isPortAvailableForReconnect(port, Collections.emptySet()));
        assertTrue(LinkManager.isAutomaticOpenBltCanPort(port));
        assertFalse(LinkManager.isAutomaticOpenBltCanPort(LinkManager.CANDLE_LIGHT));
        assertFalse(LinkManager.isAutomaticOpenBltCanPort("candleLight:"));
        assertTrue(LinkManager.isAutomaticOpenBltCanPort("SLCAN:COM7"));
        assertTrue(LinkManager.isAutomaticOpenBltCanPort("slcan:/dev/ttyACM0"));
        assertFalse(LinkManager.isAutomaticOpenBltCanPort("SLCAN:"));
        assertTrue(LinkManager.isAutomaticOpenBltCanPort("PCAN:PCAN_USBBUS2"));
        assertTrue(LinkManager.isAutomaticOpenBltCanPort("SocketCAN:can1"));
    }

    @Test
    public void canTransportsCanReconnectWithoutAppearingAsSerialPorts() {
        for (String port : java.util.Arrays.asList("PCAN:PCAN_USBBUS2", "SocketCAN:can1")) {
            assertTrue(LinkManager.isCanPort(port));
            assertTrue(LinkManager.isPortAvailableForReconnect(port, Collections.emptySet()));
        }
        assertTrue(LinkManager.isCanPort("SLCAN:COM7"));
        assertTrue(LinkManager.isSpecialNotSerial("SLCAN:COM7"));
        assertTrue(LinkManager.isPortAvailableForReconnect("SLCAN:COM7", Collections.emptySet()));
        assertTrue(LinkManager.isPortAvailableForReconnect(
            LinkManager.SOCKET_CAN, Collections.emptySet()));
        assertTrue(LinkManager.isPortAvailableForReconnect(
            LinkManager.PCAN, Collections.emptySet()));
        assertFalse(LinkManager.isPortAvailableForReconnect(
            "COM7", Collections.emptySet()));
        assertTrue(LinkManager.isPortAvailableForReconnect(
            "COM7", Collections.singleton("COM7")));
    }

    @Test
    public void unsupportedEventCarriesPortAndIdentity() {
        AtomicReference<String> reportedPort = new AtomicReference<>();
        AtomicReference<UnsupportedEcuInfo> reportedInfo = new AtomicReference<>();
        UnsupportedEcuInfo info = new UnsupportedEcuInfo("board-a", "universal");

        try (LinkManager linkManager = new LinkManager().setEcuCompatibilityListener((port, value) -> {
            reportedPort.set(port);
            reportedInfo.set(value);
        })) {
            linkManager.start(LinkManager.LOG_VIEWER, ConnectionStatusLogic.Listener.VOID);
            linkManager.reportUnsupportedEcu(info);
        }

        assertEquals(LinkManager.LOG_VIEWER, reportedPort.get());
        assertSame(info, reportedInfo.get());
    }

    @Test
    public void compatibleEventRetainsPortAcrossClose() {
        List<String> events = new ArrayList<>();
        LinkManager linkManager = new LinkManager().setEcuCompatibilityListener(
            new LinkManager.EcuCompatibilityListener() {
                @Override
                public void onUnsupportedEcu(String port, UnsupportedEcuInfo info) {
                }

                @Override
                public void onCompatibleEcu(String port, RusEfiSignature signature) {
                    events.add("compatible:" + port + ":" + signature.getBundleTarget());
                }
            });
        linkManager.start(LinkManager.LOG_VIEWER, ConnectionStatusLogic.Listener.VOID);

        linkManager.close();
        linkManager.reportCompatibleEcu(
            SignatureHelper.parse("rusEFI master.2026.07.30.board-b.123456"));

        assertEquals(java.util.Collections.singletonList(
            "compatible:log viewer:board-b"), events);
    }

    @Test
    public void newConnectionAttemptClearsMissingIniPairing() {
        LinkManager linkManager = new LinkManager().setNotifyGlobalStatusOnClose(false);
        AtomicReference<String> failure = new AtomicReference<>();
        linkManager.setMissingIniListener((signature, port) -> failure.set(port + ":" + signature));
        linkManager.start("COM_TEST", ConnectionStatusLogic.Listener.VOID);
        linkManager.recordMissingIniFailure("signature-a");

        assertEquals("COM_TEST", linkManager.getMissingIniFailure().port);
        assertEquals("signature-a", linkManager.getMissingIniFailure().signature);
        assertEquals("COM_TEST:signature-a", failure.get(), "the exact probe target must be propagated");

        linkManager.close();
        linkManager.start("COM_OTHER", ConnectionStatusLogic.Listener.VOID);

        assertEquals(null, linkManager.getMissingIniFailure());
        linkManager.close();
    }

    @Test
    public void iniResolutionStartUsesTheExistingProbeListener() {
        List<String> events = new ArrayList<>();
        LinkManager linkManager = new LinkManager()
            .setNotifyGlobalStatusOnClose(false)
            .setMissingIniListener(new LinkManager.MissingIniListener() {
                @Override
                public void onMissingIni(String signature, String port) {
                }

                @Override
                public void onIniResolutionStarted(String port) {
                    events.add("started:" + port);
                }

            });
        linkManager.onIniResolutionStarted("COM_TEST");

        assertEquals(java.util.Collections.singletonList("started:COM_TEST"), events);
        linkManager.close();
    }

    @Test
    public void remoteTextBatchRequiresExplicitNegotiation() {
        LinkManager linkManager = new LinkManager();
        assertFalse(linkManager.canBatchRemoteOutputText());
        assertThrows(OwnerMutationGate.MutationBlockedException.class,
            () -> linkManager.enterBinaryCommandForDispatch(null, RemoteSupportOutputBatch.TEXT_COMMAND));

        linkManager.setRemoteSupportOperator(1234, () -> false);
        assertFalse(linkManager.canBatchRemoteOutputText(),
            "the backward-compatible operator setter must fail closed");
        assertThrows(OwnerMutationGate.MutationBlockedException.class,
            () -> linkManager.enterBinaryCommandForDispatch(null, RemoteSupportOutputBatch.TEXT_COMMAND));

        linkManager.setRemoteSupportOperator(1234, () -> false, () -> true, () -> true);
        assertTrue(linkManager.canBatchRemoteOutputText());
        try (OwnerMutationGate.Permit ignored =
                 linkManager.enterBinaryCommandForDispatch(null, RemoteSupportOutputBatch.TEXT_COMMAND)) {
            assertTrue(linkManager.isRemoteSupportOperator());
        }
        linkManager.setRemoteSupportOperator(1234, () -> false, () -> true, () -> false);
        assertFalse(linkManager.canBatchRemoteOutputText());
        linkManager.close();
    }
}
