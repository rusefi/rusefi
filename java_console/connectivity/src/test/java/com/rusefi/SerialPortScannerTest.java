package com.rusefi;

import com.rusefi.io.LinkManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for the scan *policy* of {@link SerialPortScanner} — caching, Unknown-retry,
 * cache eviction, listener-on-change, device-probe throttling — driven with scripted
 * {@link SerialPortScanner.HardwareProbes}, no hardware and no scan thread.
 * [tag:better_ux_for_flashing]
 */
public class SerialPortScannerTest {

    static class FakeProbes implements SerialPortScanner.HardwareProbes {
        Set<String> serialPorts = new TreeSet<>();
        /** Scripted per-port inspection results; a missing entry means a dead port (null result). */
        final Map<String, PortResult> inspectResults = new HashMap<>();
        final Map<String, Integer> inspectCalls = new java.util.concurrent.ConcurrentHashMap<>();
        Collection<String> tcpPorts = new ArrayList<>();
        int tcpInspectionCalls;
        PortResult tcpResult;
        int socketCanInspectionCalls;
        PortResult socketCanResult;
        CountDownLatch socketCanProbeEntered;
        CountDownLatch releaseSocketCanProbe;
        CountDownLatch socketCanOpenEntered;
        CountDownLatch releaseSocketCanOpen;
        String blockedSerialPort;
        CountDownLatch serialProbeEntered;
        CountDownLatch releaseSerialProbe;
        int pcanInspectionCalls;
        PortResult pcanResult;
        CountDownLatch pcanProbeEntered;
        CountDownLatch releasePcanProbe;
        boolean liveEcuConnected;
        boolean dfuConnected;
        int deviceProbeCalls;
        long time = 1_000_000;

        @Override
        public Set<String> listSerialPorts() {
            return new TreeSet<>(serialPorts);
        }

        @Override
        public PortResult inspectPort(String serialPort) {
            inspectCalls.merge(serialPort, 1, Integer::sum);
            if (serialPort.equals(blockedSerialPort)) {
                awaitBlockedProbe(serialProbeEntered, releaseSerialProbe);
            }
            return inspectResults.get(serialPort);
        }

        @Override
        public Collection<String> listTcpPorts() {
            return new ArrayList<>(tcpPorts);
        }

        @Override
        public PortResult inspectTcpPort(String tcpPort) {
            tcpInspectionCalls++;
            return tcpResult != null ? tcpResult : new PortResult(tcpPort, SerialPortType.Unknown);
        }

        final Map<String, PortResult> extraNativePorts = new java.util.LinkedHashMap<>();

        @Override
        public Collection<String> listNativeCanPorts() {
            List<String> ports = new ArrayList<>(java.util.Arrays.asList(LinkManager.PCAN, LinkManager.SOCKET_CAN));
            ports.addAll(extraNativePorts.keySet());
            return ports;
        }

        @Override
        public PortResult inspectNativeCanPort(String port, Runnable onAdapterOpened) {
            if (LinkManager.SOCKET_CAN.equals(port)) {
                return inspectSocketCan(onAdapterOpened);
            }
            PortResult result = extraNativePorts.containsKey(port) ? extraNativePorts.get(port) : inspectPcan();
            if (result != null) {
                onAdapterOpened.run();
            }
            return result;
        }

        private PortResult inspectSocketCan(Runnable onAdapterOpened) {
            if (socketCanOpenEntered == null) {
                socketCanInspectionCalls++;
                awaitBlockedProbe(socketCanProbeEntered, releaseSocketCanProbe);
                PortResult result = socketCanResult;
                if (result != null) {
                    onAdapterOpened.run();
                }
                return result;
            }
            socketCanInspectionCalls++;
            awaitBlockedProbe(socketCanOpenEntered, releaseSocketCanOpen);
            onAdapterOpened.run();
            return socketCanResult;
        }

        private void awaitBlockedProbe(CountDownLatch entered, CountDownLatch release) {
            if (entered == null) {
                return;
            }
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private PortResult inspectPcan() {
            pcanInspectionCalls++;
            awaitBlockedProbe(pcanProbeEntered, releasePcanProbe);
            return pcanResult;
        }

        @Override
        public boolean isLiveEcuConnected() {
            return liveEcuConnected;
        }

        @Override
        public boolean isDfuDeviceConnected() {
            deviceProbeCalls++;
            return dfuConnected;
        }

        @Override
        public boolean isStLinkConnected() {
            return false;
        }

        @Override
        public long now() {
            return time;
        }
    }

    private FakeProbes probes;
    private SerialPortScanner scanner;

    @BeforeEach
    public void createScanner() {
        probes = new FakeProbes();
        // No background scan thread: tests drive scan cycles directly.
        scanner = new SerialPortScanner(probes, false);
    }

    /**
     * Run one scan cycle without the background scanner.
     */
    private void scan(boolean includeSlowLookup) {
        scanner.findAllAvailablePorts(includeSlowLookup);
        Thread.interrupted();
    }

    private void addPort(String name, SerialPortType type) {
        probes.serialPorts.add(name);
        probes.inspectResults.put(name, new PortResult(name, type));
    }

    private List<PortResult> knownPorts() {
        return scanner.getCurrentHardware().getKnownPorts();
    }

    private Thread startBlockedScan(CountDownLatch probeEntered, CountDownLatch releaseProbe) throws InterruptedException {
        Thread scanThread = new Thread(() -> scan(true), "SerialPortScannerTest blocked scan");
        scanThread.setDaemon(true);
        scanThread.start();
        if (!probeEntered.await(2, TimeUnit.SECONDS)) {
            releaseProbe.countDown();
            scanThread.join(2_000);
            assertFalse(scanThread.isAlive(), "blocked scan did not finish after startup timeout");
            assertTrue(false, "device probe did not start");
        }
        return scanThread;
    }

    private void releaseAndJoin(Thread scanThread, CountDownLatch releaseProbe) throws InterruptedException {
        releaseProbe.countDown();
        scanThread.join(2_000);
        assertFalse(scanThread.isAlive(), "blocked scan did not finish");
    }

    private Thread startBlockedScan(CountDownLatch probeEntered) throws InterruptedException {
        CountDownLatch releaseProbe;
        if (probeEntered == probes.pcanProbeEntered) {
            releaseProbe = probes.releasePcanProbe;
        } else if (probeEntered == probes.socketCanOpenEntered) {
            releaseProbe = probes.releaseSocketCanOpen;
        } else {
            releaseProbe = probes.releaseSocketCanProbe;
        }
        return startBlockedScan(probeEntered, releaseProbe);
    }

    @Test
    public void legacyMotherboardUartsAreNeverInspected() {
        probes.serialPorts.add("ttyS0");
        addPort("ttyUSB0", SerialPortType.Ecu);

        scan(false);

        assertFalse(probes.inspectCalls.containsKey("ttyS0"), "ttyS* must be dropped before the scan pipeline");
        assertEquals(1, knownPorts().size());
        assertEquals("ttyUSB0", knownPorts().get(0).port);
    }

    @Test
    public void canEndpointsRetryThenNotifyAndStayPinnedUntilInvalidated() {
        createScanner();
        List<AvailableHardware> notifications = new ArrayList<>();
        scanner.addListener(notifications::add);
        String slcan = "SLCAN:COM7";
        addPort(slcan, SerialPortType.Unknown);
        scan(false);
        addPort(slcan, SerialPortType.Ecu);
        scan(false);
        assertEquals(2, notifications.size());
        PortResult slcanEcu = knownPorts().get(0);
        assertTrue(slcanEcu.isEcu());
        assertEquals(slcan, slcanEcu.port);

        scanner.cachePort(slcanEcu);
        probes.time += 10_000;
        scan(false);
        assertEquals(2, (int) probes.inspectCalls.get(slcan));

        scanner.invalidatePort(slcan);
        addPort(slcan, SerialPortType.Unknown);
        scan(false);
        assertEquals(3, (int) probes.inspectCalls.get(slcan));
        assertFalse(knownPorts().get(0).isEcu());

        // PCAN uses its dedicated slow probe; SLCAN uses the generic port pass.
        createScanner();
        notifications = new ArrayList<>();
        scanner.addListener(notifications::add);
        probes.pcanResult = new PortResult(LinkManager.PCAN, SerialPortType.Unknown);
        scan(true);
        probes.time += 3_001;
        probes.pcanResult = new PortResult(LinkManager.PCAN, SerialPortType.Ecu);
        scan(true);
        assertEquals(2, notifications.size());
        PortResult pcanEcu = knownPorts().get(0);
        assertTrue(pcanEcu.isEcu());
        assertEquals(LinkManager.PCAN, pcanEcu.port);

        scanner.cachePort(pcanEcu);
        probes.time += 10_000;
        scan(false);
        assertEquals(2, probes.pcanInspectionCalls);

        scanner.invalidatePort(LinkManager.PCAN);
        probes.pcanResult = new PortResult(LinkManager.PCAN, SerialPortType.Unknown);
        scan(true);
        assertEquals(3, probes.pcanInspectionCalls);
        assertTrue(knownPorts().isEmpty(), "an unavailable PCAN adapter is status, not a connect target");
    }

    @Test
    public void detectedEcuIsCachedAndNotReinspectedNextCycle() {
        addPort("COM5", SerialPortType.Ecu);

        scan(false);
        scan(false);

        assertEquals(1, (int) probes.inspectCalls.get("COM5"), "cached port must not be re-opened");
        assertEquals(1, knownPorts().size(), "cached port must still be reported");
    }

    @Test
    public void unconnectedEcuIdentityIsRecheckedAfterCacheTtl() {
        addPort("COM5", SerialPortType.Ecu);
        scan(false);

        probes.inspectResults.put("COM5", new PortResult("COM5", SerialPortType.UnsupportedEcu));
        probes.time += 3001;
        scan(false);

        assertEquals(2, (int) probes.inspectCalls.get("COM5"));
        assertEquals(SerialPortType.UnsupportedEcu, knownPorts().get(0).type);
    }

    @Test
    public void unknownPortIsNotCachedSoDetectionRetriesEveryCycle() {
        addPort("COM5", SerialPortType.Unknown);

        scan(false);
        scan(false);

        assertEquals(2, (int) probes.inspectCalls.get("COM5"),
            "Unknown must be retried without waiting for the port to disappear and reappear");
    }

    @Test
    public void unsupportedEcuIsReinspectedForSamePortHardwareReplacement() {
        addPort("COM5", SerialPortType.UnsupportedEcu);

        scan(false);
        scan(false);

        assertEquals(2, (int) probes.inspectCalls.get("COM5"));
        assertEquals(SerialPortType.UnsupportedEcu, knownPorts().get(0).type);

        probes.inspectResults.put("COM5", new PortResult("COM5", SerialPortType.Ecu));
        scan(false);
        assertEquals(SerialPortType.Ecu, knownPorts().get(0).type);
    }

    @Test
    public void deadPortIsDroppedEntirely() {
        probes.serialPorts.add("COM9");
        // no scripted inspect result -> inspectPort returns null, the stale-OS-node case

        scan(false);

        assertTrue(knownPorts().isEmpty(), "stale OS nodes must not surface as ports at all");
    }

    @Test
    public void disappearedPortIsEvictedFromCacheAndReinspectedOnReturn() {
        addPort("COM5", SerialPortType.Ecu);
        scan(false);
        assertEquals(1, (int) probes.inspectCalls.get("COM5"));

        probes.serialPorts.remove("COM5");
        scan(false);
        assertTrue(knownPorts().isEmpty());

        probes.serialPorts.add("COM5");
        scan(false);
        assertEquals(2, (int) probes.inspectCalls.get("COM5"), "unplug/replug must trigger re-inspection");
    }

    @Test
    public void listenersFireOnlyWhenTheHardwareListActuallyChanges() {
        List<AvailableHardware> notifications = new ArrayList<>();
        scanner.addListener(notifications::add);

        addPort("COM5", SerialPortType.Ecu);
        scan(false);
        scan(false);

        assertEquals(1, notifications.size(), "an unchanged scan result must not re-notify");

        probes.serialPorts.remove("COM5");
        scan(false);
        assertEquals(2, notifications.size());
    }

    @Test
    public void dfuDeviceSurfacesAsSyntheticPortAndFlag() {
        probes.dfuConnected = true;

        scan(true);

        assertTrue(scanner.getCurrentHardware().isDfuFound());
        List<PortResult> dfuPorts = scanner.getCurrentHardware().getKnownPorts(SerialPortType.Dfu);
        assertEquals(1, dfuPorts.size());
        assertEquals(LinkManager.DFU, dfuPorts.get(0).port);
    }

    @Test
    public void fastScanCycleFindsCanAdaptersButSkipsOtherDeviceProbes() {
        probes.dfuConnected = true;

        scan(false);

        assertEquals(0, probes.deviceProbeCalls);
        assertEquals(1, probes.pcanInspectionCalls);
        assertEquals(1, probes.socketCanInspectionCalls);
        assertFalse(scanner.getCurrentHardware().isDfuFound());
    }

    @Test
    public void canAdapterIsPublishedWhileSerialScanIsStillBlocked() throws Exception {
        probes.blockedSerialPort = "COM5";
        probes.serialPorts.add(probes.blockedSerialPort);
        probes.inspectResults.put(probes.blockedSerialPort,
            new PortResult(probes.blockedSerialPort, SerialPortType.Unknown));
        probes.serialProbeEntered = new CountDownLatch(1);
        probes.releaseSerialProbe = new CountDownLatch(1);
        probes.socketCanResult = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.CAN);
        CountDownLatch canAdapterPublished = new CountDownLatch(1);
        scanner = new SerialPortScanner(probes, true);
        scanner.addListener(hardware -> { });
        scanner.addCanAdapterListener(hardware -> {
            if (hardware.isSocketCanAvailable()) {
                canAdapterPublished.countDown();
            }
        });

        try {
            assertTrue(probes.serialProbeEntered.await(2, TimeUnit.SECONDS),
                "serial discovery did not enter its scripted delay");
            assertTrue(canAdapterPublished.await(2, TimeUnit.SECONDS),
                "confirmed SocketCAN should publish without waiting for serial discovery");
            assertEquals(1, probes.releaseSerialProbe.getCount(),
                "serial discovery must still be blocked when CAN status is published");
            assertTrue(scanner.getCurrentCanAdapterHardware().isSocketCanAvailable());
        } finally {
            probes.releaseSerialProbe.countDown();
            scanner.stopTimer();
        }
    }

    @Test
    public void canAdapterListenerPublishesAvailabilityAndDisappearance() {
        List<Boolean> socketCanAvailability = new ArrayList<>();
        probes.socketCanResult = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.CAN);
        scanner.addCanAdapterListener(hardware -> socketCanAvailability.add(hardware.isSocketCanAvailable()));
        socketCanAvailability.clear();

        scan(false);
        probes.time += 3001;
        probes.socketCanResult = null;
        scan(false);

        assertEquals(java.util.Arrays.asList(true, false), socketCanAvailability);
    }

    @Test
    public void bootloaderOnCandleLightIsPublishedAsAFirmwareTargetUntilInvalidated() {
        // [tag:openblt_can_discovery]
        String candleLight = LinkManager.CANDLE_LIGHT + ":device";
        PortResult bootloader = new PortResult(candleLight, SerialPortType.OpenBlt);
        probes.extraNativePorts.put(candleLight, bootloader);

        scan(false);

        assertEquals(java.util.Collections.singletonList(bootloader),
            scanner.getCurrentHardware().getKnownPorts(SerialPortType.OpenBlt));
        assertTrue(scanner.getCurrentHardware().isCandleLightAvailable());

        scanner.invalidatePort(candleLight);
        assertTrue(scanner.getCurrentHardware().getKnownPorts(SerialPortType.OpenBlt).isEmpty(),
            "after programming the stale bootloader entry must not remain selectable");
    }

    @Test
    public void candleLightAvailabilityFlowsThroughFullAndAdapterSnapshotsAndInvalidation() {
        String candleLight = LinkManager.CANDLE_LIGHT + ":device";
        probes.extraNativePorts.put(candleLight, new PortResult(candleLight, SerialPortType.CAN));
        List<AvailableHardware> adapterSnapshots = new ArrayList<>();
        scanner.addCanAdapterListener(adapterSnapshots::add);
        adapterSnapshots.clear();

        scan(false);

        assertTrue(scanner.getCurrentHardware().isCandleLightAvailable());
        assertFalse(scanner.getCurrentHardware().isPCANConnected(),
            "candleLight availability must not change the PCAN programming flag");
        assertTrue(scanner.getCurrentCanAdapterHardware().isCandleLightAvailable());
        assertEquals(1, adapterSnapshots.size());

        scanner.invalidatePort(candleLight);
        assertFalse(scanner.getCurrentCanAdapterHardware().isCandleLightAvailable());
        scan(false);
        assertTrue(scanner.getCurrentCanAdapterHardware().isCandleLightAvailable());

        probes.extraNativePorts.clear();
        probes.time += 3_001;
        scan(false);
        assertFalse(scanner.getCurrentHardware().isCandleLightAvailable());
        assertFalse(scanner.getCurrentCanAdapterHardware().isCandleLightAvailable());
    }

    @Test
    public void socketCanProbeRunsAfterItIsPinnedDuringBlockedPcanProbe() throws Exception {
        probes.pcanResult = new PortResult(LinkManager.PCAN, SerialPortType.CAN);
        probes.pcanProbeEntered = new CountDownLatch(1);
        probes.releasePcanProbe = new CountDownLatch(1);

        Thread scanThread = startBlockedScan(probes.pcanProbeEntered);
        try {
            scanner.cachePort(new PortResult(LinkManager.SOCKET_CAN, SerialPortType.Ecu));
        } finally {
            releaseAndJoin(scanThread, probes.releasePcanProbe);
        }

        assertEquals(0, probes.socketCanInspectionCalls,
            "SocketCAN must not be inspected after it is pinned during the PCAN probe");
    }

    @Test
    public void socketCanOpenCallbackIsRejectedAfterInvalidationDuringOpen() throws Exception {
        probes.socketCanResult = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.CAN);
        probes.socketCanOpenEntered = new CountDownLatch(1);
        probes.releaseSocketCanOpen = new CountDownLatch(1);
        CountDownLatch staleAvailabilityPublished = new CountDownLatch(1);
        scanner.addCanAdapterListener(hardware -> {
            if (hardware.isSocketCanAvailable()) {
                staleAvailabilityPublished.countDown();
            }
        });
        Thread scanThread = new Thread(() -> scan(false), "SerialPortScannerTest invalidated CAN open");
        scanThread.start();

        try {
            assertTrue(probes.socketCanOpenEntered.await(2, TimeUnit.SECONDS),
                "SocketCAN open seam did not block");
            scanner.invalidatePort(LinkManager.SOCKET_CAN);
        } finally {
            probes.releaseSocketCanOpen.countDown();
            scanThread.join(2_000);
        }

        assertFalse(scanThread.isAlive(), "invalidated CAN probe did not finish");
        assertFalse(scanner.getCurrentCanAdapterHardware().isSocketCanAvailable(),
            "an open callback from before invalidation must not restore stale availability");
        assertEquals(1, staleAvailabilityPublished.getCount(),
            "stale open must not publish a positive adapter event");
    }

    @Test
    public void adapterListenerReplayCanArriveAfterNewerAvailabilityEvent() throws Exception {
        probes.socketCanResult = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.CAN);
        CountDownLatch replayEntered = new CountDownLatch(1);
        CountDownLatch releaseReplay = new CountDownLatch(1);
        AtomicInteger callbacks = new AtomicInteger();
        List<Boolean> publishedAvailability = Collections.synchronizedList(new ArrayList<>());

        Thread registrationThread = new Thread(() -> scanner.addCanAdapterListener(hardware -> {
            if (callbacks.getAndIncrement() == 0) {
                replayEntered.countDown();
                try {
                    releaseReplay.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            publishedAvailability.add(hardware.isSocketCanAvailable());
        }), "SerialPortScannerTest adapter listener registration");
        registrationThread.start();
        Thread scanThread = null;

        try {
            assertTrue(replayEntered.await(2, TimeUnit.SECONDS), "initial adapter replay did not start");
            scanThread = new Thread(() -> scan(false), "SerialPortScannerTest adapter update");
            scanThread.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (!scanner.getCurrentCanAdapterHardware().isSocketCanAvailable()
                && System.nanoTime() < deadline) {
                Thread.yield();
            }
            assertTrue(scanner.getCurrentCanAdapterHardware().isSocketCanAvailable(),
                "new adapter snapshot was not published");
        } finally {
            releaseReplay.countDown();
            registrationThread.join(2_000);
            if (scanThread != null) {
                scanThread.join(2_000);
            }
        }

        assertFalse(registrationThread.isAlive(), "adapter listener registration did not finish");
        assertFalse(scanThread != null && scanThread.isAlive(), "adapter update did not finish");
        assertEquals(java.util.Arrays.asList(false, true), publishedAvailability,
            "the initial replay must be delivered before newer adapter changes");
    }

    @Test
    public void availablePcanWithoutEcuIsNotASelectablePort() {
        probes.pcanResult = new PortResult(LinkManager.PCAN, SerialPortType.CAN);

        scan(true);

        assertEquals(1, probes.pcanInspectionCalls);
        assertTrue(scanner.getCurrentHardware().isPCANConnected());
        assertTrue(knownPorts().isEmpty(), "a PCAN adapter without an ECU is status, not a connect target");
    }

    @Test
    public void scanPublishesAllRespondingEndpointsAcrossAndWithinTransports() {
        addPort("SLCAN:COM7", SerialPortType.Ecu);
        addPort("SLCAN:COM8", SerialPortType.Ecu);
        probes.pcanResult = new PortResult(LinkManager.PCAN, SerialPortType.Ecu);
        probes.socketCanResult = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.Ecu);
        for (String port : java.util.Arrays.asList("PCAN:PCAN_USBBUS2", "SocketCAN:can1")) {
            probes.extraNativePorts.put(port, new PortResult(port, SerialPortType.Ecu));
        }
        probes.extraNativePorts.put("SocketCAN:can2", new PortResult("SocketCAN:can2", SerialPortType.CAN));

        scan(false);
        List<String> expected = java.util.Arrays.asList("SLCAN:COM7", "SLCAN:COM8", LinkManager.PCAN,
            "PCAN:PCAN_USBBUS2", LinkManager.SOCKET_CAN, "SocketCAN:can1");
        assertEquals(expected.size(), knownPorts().size());
        for (String port : expected) {
            assertTrue(knownPorts().contains(new PortResult(port, SerialPortType.Ecu)), port);
        }

        scanner.invalidatePort("SocketCAN:can1");
        probes.extraNativePorts.remove("SocketCAN:can1");
        scan(false);
        assertEquals(expected.size() - 1, knownPorts().size());
        assertTrue(knownPorts().contains(probes.socketCanResult));
        assertFalse(knownPorts().contains(new PortResult("SocketCAN:can1", SerialPortType.Ecu)));
    }

    /** PCAN is published by its dedicated probe; SLCAN remains normally discoverable. */
    @Test
    public void pcanIsPublishedOnlyByDedicatedProbeWhileSlcanRemainsDiscoverable() {
        addPort("SLCAN:COM7", SerialPortType.Ecu);
        addPort(LinkManager.PCAN, SerialPortType.Ecu);
        probes.pcanResult = new PortResult(LinkManager.PCAN, SerialPortType.Ecu);

        scan(true);

        assertEquals(1, knownPorts().stream().filter(p -> "SLCAN:COM7".equals(p.port)).count());
        assertFalse(probes.inspectCalls.containsKey(LinkManager.PCAN));
        assertEquals(1, probes.pcanInspectionCalls);
        assertEquals(1, knownPorts().stream().filter(p -> LinkManager.PCAN.equals(p.port)).count());
    }

    @Test
    public void pcanEcuIsPublishedAndPreservedAcrossFastScan() {
        probes.pcanResult = new PortResult(LinkManager.PCAN, SerialPortType.Ecu);

        scan(true);
        scan(false);

        assertEquals(1, probes.pcanInspectionCalls);
        assertTrue(scanner.getCurrentHardware().isPCANConnected(),
            "fast scans must preserve availability along with the cached PCAN ECU");
        assertEquals(java.util.Collections.singletonList(probes.pcanResult), knownPorts());
    }

    @Test
    public void preCachedPcanIsNotReprobedDuringConnectionStartup() {
        PortResult live = new PortResult(LinkManager.PCAN, SerialPortType.Ecu);
        probes.pcanResult = live;
        scan(true);

        scanner.cachePort(live);
        probes.pcanResult = new PortResult(LinkManager.PCAN, SerialPortType.CAN);
        probes.time += 3001;
        scan(true);

        assertEquals(1, probes.pcanInspectionCalls,
            "cachePort must prevent discovery from reopening a synthetic PCAN connection attempt");
        assertEquals(java.util.Collections.singletonList(live), knownPorts());
    }

    @Test
    public void invalidatingPcanDropsStaleEcuAndForcesAProbe() {
        probes.pcanResult = new PortResult(LinkManager.PCAN, SerialPortType.Ecu);
        scan(true);
        scanner.cachePort(probes.pcanResult);

        scanner.invalidatePort(LinkManager.PCAN);

        assertTrue(knownPorts().isEmpty());
        scan(true);
        assertEquals(2, probes.pcanInspectionCalls,
            "PCAN must be reprobed immediately after a firmware handoff");
    }

    /**
     * Issue #10138: cachePort() must win over a probe that was already in flight.
     */
    @Test
    public void pcanProbeCompletionAfterCachePortPreservesPinnedResult() throws Exception {
        PortResult live = new PortResult(LinkManager.PCAN, SerialPortType.Ecu);
        probes.pcanResult = new PortResult(LinkManager.PCAN, SerialPortType.CAN);
        probes.pcanProbeEntered = new CountDownLatch(1);
        probes.releasePcanProbe = new CountDownLatch(1);

        Thread scanThread = startBlockedScan(probes.pcanProbeEntered);
        try {
            scanner.cachePort(live);
        } finally {
            releaseAndJoin(scanThread, probes.releasePcanProbe);
        }

        assertTrue(scanner.getCurrentHardware().isPCANConnected());
        assertEquals(java.util.Collections.singletonList(live), knownPorts());

        probes.pcanResult = live;
        probes.time += 3001;
        scan(true);
        assertEquals(1, probes.pcanInspectionCalls, "the pinned live port must not be reprobed");
        assertEquals(java.util.Collections.singletonList(live), knownPorts());
    }

    /** Issue #10138: invalidation during a probe must reject its stale result. */
    @Test
    public void pcanProbeCompletionAfterInvalidateDiscardsStaleResult() throws Exception {
        PortResult stale = new PortResult(LinkManager.PCAN, SerialPortType.Ecu);
        probes.pcanResult = stale;
        probes.pcanProbeEntered = new CountDownLatch(1);
        probes.releasePcanProbe = new CountDownLatch(1);

        Thread scanThread = startBlockedScan(probes.pcanProbeEntered);
        try {
            scanner.invalidatePort(LinkManager.PCAN);
        } finally {
            releaseAndJoin(scanThread, probes.releasePcanProbe);
        }

        assertTrue(knownPorts().isEmpty(), "in-flight result must not restore an invalidated port");
    }

    @Test
    public void availableSocketCanWithoutEcuIsNotASelectablePort() {
        probes.socketCanResult = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.CAN);

        scan(true);

        assertEquals(1, probes.socketCanInspectionCalls);
        assertTrue(scanner.getCurrentHardware().isSocketCanAvailable());
        assertTrue(knownPorts().isEmpty(), "a CAN interface without an ECU is status, not a connect target");
    }

    @Test
    public void socketCanEcuIsPublishedAsAConnectableEcu() {
        probes.socketCanResult = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.Ecu);

        scan(true);

        assertTrue(scanner.getCurrentHardware().isSocketCanAvailable());
        assertEquals(java.util.Collections.singletonList(probes.socketCanResult), knownPorts());
    }

    @Test
    public void fastScanPreservesPreviouslyDetectedSocketCanState() {
        probes.socketCanResult = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.Ecu);
        scan(true);

        scan(false);

        assertEquals(1, probes.socketCanInspectionCalls);
        assertTrue(scanner.getCurrentHardware().isSocketCanAvailable());
        assertEquals(java.util.Collections.singletonList(probes.socketCanResult), knownPorts());
    }

    @Test
    public void invalidatingSocketCanDropsStaleEcuAndForcesAProbe() {
        probes.socketCanResult = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.Ecu);
        scan(true);

        scanner.invalidatePort(LinkManager.SOCKET_CAN);

        assertTrue(knownPorts().isEmpty());
        scan(true);
        assertEquals(2, probes.socketCanInspectionCalls,
            "SocketCAN must be reprobed immediately after a firmware handoff");
    }

    @Test
    public void preCachedSocketCanIsNotReprobedDuringConnectionStartup() {
        PortResult live = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.Ecu);
        probes.socketCanResult = live;
        scan(true);

        scanner.cachePort(live);
        probes.socketCanResult = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.CAN);
        probes.time += 3001;
        scan(true);

        assertEquals(1, probes.socketCanInspectionCalls,
            "cachePort must prevent discovery from reopening a synthetic SocketCAN connection attempt");
        assertEquals(java.util.Collections.singletonList(live), knownPorts());
    }

    /** Issue #10138: cachePort() must win over a probe that was already in flight. */
    @Test
    public void socketCanProbeCompletionAfterCachePortPreservesPinnedResult() throws Exception {
        PortResult live = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.Ecu);
        probes.socketCanResult = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.CAN);
        probes.socketCanProbeEntered = new CountDownLatch(1);
        probes.releaseSocketCanProbe = new CountDownLatch(1);

        Thread scanThread = startBlockedScan(probes.socketCanProbeEntered, probes.releaseSocketCanProbe);
        try {
            scanner.cachePort(live);
        } finally {
            releaseAndJoin(scanThread, probes.releaseSocketCanProbe);
        }

        assertTrue(scanner.getCurrentHardware().isSocketCanAvailable());
        assertEquals(java.util.Collections.singletonList(live), knownPorts());

        probes.socketCanResult = live;
        probes.time += 3001;
        scan(true);
        assertEquals(1, probes.socketCanInspectionCalls, "the pinned live port must not be reprobed");
        assertEquals(java.util.Collections.singletonList(live), knownPorts());
    }

    /** Issue #10138: invalidation during a probe must reject its stale result. */
    @Test
    public void socketCanProbeCompletionAfterInvalidateDiscardsStaleResult() throws Exception {
        PortResult stale = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.Ecu);
        probes.socketCanResult = stale;
        probes.socketCanProbeEntered = new CountDownLatch(1);
        probes.releaseSocketCanProbe = new CountDownLatch(1);

        Thread scanThread = startBlockedScan(probes.socketCanProbeEntered, probes.releaseSocketCanProbe);
        try {
            scanner.invalidatePort(LinkManager.SOCKET_CAN);
        } finally {
            releaseAndJoin(scanThread, probes.releaseSocketCanProbe);
        }

        assertTrue(knownPorts().isEmpty(), "in-flight result must not restore an invalidated port");
    }

    @Test
    public void unavailableSocketCanIsNotReported() {
        scan(true);

        assertEquals(1, probes.socketCanInspectionCalls);
        assertFalse(scanner.getCurrentHardware().isSocketCanAvailable());
        assertTrue(knownPorts().isEmpty());
    }

    @Test
    public void deviceProbesAreThrottledAndLastKnownValuesReusedBetweenProbes() {
        probes.dfuConnected = true;
        probes.socketCanResult = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.CAN);

        scan(true);
        assertEquals(1, probes.deviceProbeCalls);
        assertEquals(1, probes.pcanInspectionCalls);
        assertEquals(1, probes.socketCanInspectionCalls);

        probes.time += 1000; // within the throttle interval
        scan(true);
        assertEquals(1, probes.deviceProbeCalls, "device probes must not run every scan cycle");
        assertEquals(1, probes.pcanInspectionCalls);
        assertEquals(1, probes.socketCanInspectionCalls);
        assertTrue(scanner.getCurrentHardware().isDfuFound(), "last-known result must be reused, not dropped");
        assertTrue(scanner.getCurrentHardware().isSocketCanAvailable());

        probes.time += 3000; // past the throttle interval
        scan(true);
        assertEquals(2, probes.deviceProbeCalls);
        assertEquals(2, probes.pcanInspectionCalls);
        assertEquals(2, probes.socketCanInspectionCalls);
    }

    @Test
    public void deviceProbesAreSkippedWhileLiveEcuIsConnected() {
        probes.liveEcuConnected = true;
        probes.dfuConnected = true;

        scan(true);

        assertEquals(0, probes.deviceProbeCalls,
            "a connected board cannot also be a DFU device; the scan thread must stay responsive");
        assertEquals(0, probes.pcanInspectionCalls);
        assertEquals(0, probes.socketCanInspectionCalls);
    }

    @Test
    public void connectedSocketCanEcuIsNotReprobed() {
        probes.socketCanResult = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.Ecu);
        scan(true);

        probes.liveEcuConnected = true;
        probes.socketCanResult = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.CAN);
        probes.time += 3001;
        scan(true);

        assertEquals(1, probes.socketCanInspectionCalls);
        assertEquals(java.util.Collections.singletonList(
            new PortResult(LinkManager.SOCKET_CAN, SerialPortType.Ecu)), knownPorts());
    }

    @Test
    public void tcpPortWithoutEcuIsReportedUnknownAndNotCached() {
        probes.tcpPorts.add("29001");

        scan(true);
        scan(true);

        assertEquals(2, probes.tcpInspectionCalls, "a non-ECU TCP port must be re-checked, not cached");
        List<PortResult> ports = knownPorts();
        assertEquals(1, ports.size());
        assertEquals(SerialPortType.Unknown, ports.get(0).type);
    }

    @Test
    public void unsupportedTcpEcuKeepsItsClassificationAndIsReinspected() {
        probes.tcpPorts.add("29001");
        probes.tcpResult = new PortResult("29001", SerialPortType.UnsupportedEcu);

        scan(true);
        scan(true);

        assertEquals(2, probes.tcpInspectionCalls);
        assertEquals(SerialPortType.UnsupportedEcu, knownPorts().get(0).type);
    }

    @Test
    public void preCachedPortIsNeverProbedUntilInvalidated() {
        PortResult live = new PortResult("COM7", SerialPortType.EcuWithOpenblt);
        probes.serialPorts.add("COM7");
        probes.inspectResults.put("COM7", new PortResult("COM7", SerialPortType.EcuWithOpenblt));

        scanner.cachePort(live);
        probes.time += 10_000;
        scan(false);
        assertFalse(probes.inspectCalls.containsKey("COM7"),
            "cachePort must prevent the scanner from opening a port a live connection is using");

        scanner.invalidatePort("COM7");
        scan(false);
        assertEquals(1, (int) probes.inspectCalls.get("COM7"),
            "invalidatePort must force re-inspection on the next cycle");
    }

    @Test
    public void ecuSortsAboveUnknownPorts() {
        addPort("COM1", SerialPortType.Unknown);
        addPort("COM2", SerialPortType.Ecu);

        scan(false);

        List<PortResult> ports = knownPorts();
        assertEquals(2, ports.size());
        assertEquals(SerialPortType.Ecu, ports.get(0).type, "your ECU belongs at the top of the list");
    }

    @Test
    public void unsupportedEcuSortsAfterUsableEcuAndBeforeUnknown() {
        addPort("COM1", SerialPortType.Unknown);
        addPort("COM2", SerialPortType.UnsupportedEcu);
        addPort("COM3", SerialPortType.Ecu);

        scan(false);

        List<PortResult> ports = knownPorts();
        assertEquals(SerialPortType.Ecu, ports.get(0).type);
        assertEquals(SerialPortType.UnsupportedEcu, ports.get(1).type);
        assertEquals(SerialPortType.Unknown, ports.get(2).type);
    }
}
