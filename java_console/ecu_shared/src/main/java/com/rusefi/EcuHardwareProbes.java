package com.rusefi;

import com.devexperts.logging.Logging;
import com.rusefi.autodetect.SerialAutoChecker;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.IoStream;
import com.rusefi.io.LinkManager;
import com.rusefi.io.UpdateOperationCallbacks;
import com.rusefi.io.can.NativeCanPorts;
import com.rusefi.io.can.PCanIoStream;
import com.fazecast.jSerialComm.SerialPort;
import com.rusefi.io.serial.BufferedSerialIoStream;
import com.rusefi.io.tcp.TcpConnector;
import com.rusefi.maintenance.CalibrationsHelper;
import com.rusefi.maintenance.CalibrationsInfo;
import com.rusefi.maintenance.DfuFlasher;
import com.rusefi.maintenance.MaintenanceUtil;
import com.rusefi.maintenance.OpenBltCanProbe;
import com.rusefi.maintenance.StLinkFlasher;
import com.rusefi.updater.OpenbltDetectorStrategy;
import com.rusefi.updater.OpenbltDetectorStrategy.OpenbltInfo;
import com.rusefi.core.io.UnsupportedEcuInfo;
import com.rusefi.core.SignatureHelper;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Production {@link SerialPortScanner.HardwareProbes}: real OS/hardware detection behind the
 * connectivity-module scan policy. Lives in the shared ECU module alongside the
 * flashing tools ({@link DfuFlasher}, {@link StLinkFlasher}, {@link CalibrationsHelper}).
 */
public class EcuHardwareProbes implements SerialPortScanner.HardwareProbes {
    private final static Logging log = Logging.getLogging(EcuHardwareProbes.class);

    // Number of ECU-detection attempts before giving up and labelling a port Unknown.
    // A freshly rebooted or reconnected ECU may not respond on the first try.
    private static final int DETECT_MAX_ATTEMPTS = 3;

    // The DFU driver-state query differs between H7 and F4/F7 boards, so the probe needs the
    // connected-board identity (shared with ConnectivityContext, see ProductionConnectivity).
    private final com.rusefi.core.io.ConnectedEcuTarget connectedEcuTarget;
    private final MissingIniRecoveryState missingIniRecoveryState;

    public EcuHardwareProbes(com.rusefi.core.io.ConnectedEcuTarget connectedEcuTarget) {
        this(connectedEcuTarget, new MissingIniRecoveryState());
    }

    public EcuHardwareProbes(com.rusefi.core.io.ConnectedEcuTarget connectedEcuTarget,
                             MissingIniRecoveryState missingIniRecoveryState) {
        this.connectedEcuTarget = connectedEcuTarget;
        this.missingIniRecoveryState = missingIniRecoveryState;
    }

    @Override
    public Set<String> listSerialPorts() {
        Set<String> ports = new TreeSet<>();
        for (SerialPort port : SerialPort.getCommPorts()) {
            ports.add(discoveryName(port.getSystemPortName(), port.getVendorID(), port.getProductID()));
        }
        return discoveryPorts(ports, UiProperties.useCanbusConnector());
    }

    static String discoveryName(String name, int vendor, int product) {
        // CANable2 still has to answer the SLCAN version query before any CAN traffic.
        return vendor == 0x16d0 && product == 0x117e ? LinkManager.SLCAN_PREFIX + name : name;
    }

    // Use transport-qualified names throughout the existing scanner cache and auto-connect path.
    static Set<String> discoveryPorts(Set<String> serialPorts, boolean useCanbusConnector) {
        if (!useCanbusConnector) {
            return serialPorts;
        }
        Set<String> ports = new TreeSet<>();
        for (String port : serialPorts) {
            ports.add(LinkManager.isSlcanPort(port) ? port : LinkManager.SLCAN_PREFIX + port);
        }
        // PCAN uses a separate probe. Each SLCAN serial port is a separate endpoint.
        return ports;
    }

    @Override
    public PortResult inspectPort(String serialPort) {
        if (LinkManager.PCAN.equals(serialPort)) {
            return inspectCanPort(serialPort, PCanIoStream::createStream);
        }
        if (LinkManager.isSlcanPort(serialPort)) {
            PortResult result = inspectCan(serialPort, SLCAN_PROBE, () -> {});
            // Serial discovery retries Unknown on the next scan, including after ECU power-up.
            return result != null && result.type == SerialPortType.CAN
                ? new PortResult(serialPort, SerialPortType.Unknown) : result;
        }
        return EcuHardwareProbes.inspect(serialPort, REAL_PROBE, missingIniRecoveryState);
    }

    @Override
    public boolean shouldWaitForIniResolution(String serialPort) {
        return missingIniRecoveryState != null
            && missingIniRecoveryState.shouldWaitForResolution(serialPort);
    }

    static PortResult inspectCanPort(String port, Callable<IoStream> opener) {
        try (IoStream stream = opener.call()) {
            if (stream == null) {
                return null;
            }
            // The adapter alone is insufficient: require a rusEFI HELLO over ISO-TP.
            // Unknown must remain retryable when an ECU is powered up later on the same bus.
            String signature = SerialAutoChecker.checkResponse(stream, null);
            return new PortResult(port, signature == null ? SerialPortType.Unknown : SerialPortType.Ecu);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception | LinkageError e) {
            log.info("CAN probe unavailable on " + port + ": " + e.getMessage());
            return null;
        }
    }

    @Override
    public Collection<String> listTcpPorts() {
        return TcpConnector.getAvailablePorts();
    }

    @Override
    public PortResult inspectTcpPort(String tcpPort) {
        PortResult result = EcuHardwareProbes.inspectRunningEcu(tcpPort, (signature, failedPort) -> {});
        return result != null ? result : new PortResult(tcpPort, SerialPortType.Unknown);
    }

    @Override
    public Collection<String> listNativeCanPorts() {
        return NativeCanPorts.listPorts(() -> MaintenanceUtil.detectPcan(UpdateOperationCallbacks.DUMMY));
    }

    @Override
    public PortResult inspectNativeCanPort(String port, Runnable onAdapterOpened) {
        return inspectCan(port, REAL_CAN_PROBE, onAdapterOpened);
    }

    @Override
    public boolean isLiveEcuConnected() {
        return ConnectionStatusLogic.INSTANCE.isConnected();
    }

    @Override
    public boolean isDfuDeviceConnected() {
        return DfuFlasher.detectSTM32BootloaderDriverState(UpdateOperationCallbacks.DUMMY, connectedEcuTarget);
    }

    @Override
    public boolean isStLinkConnected() {
        return StLinkFlasher.detectStLink(UpdateOperationCallbacks.DUMMY);
    }

    @Override
    public long now() {
        return System.currentTimeMillis();
    }

    interface CanProbe {
        IoStream open(String port);

        String readSignature(IoStream stream);

        /** OpenBLT discovery on the same endpoint; called only while no stream holds the adapter. */
        default boolean hasOpenBlt(String port) {
            return false;
        }
    }

    private static final CanProbe REAL_CAN_PROBE = new AdapterProbe(com.rusefi.Timeouts.BINARY_IO_TIMEOUT);
    // Leave room for both channel setups within the serial scanner's five-second deadline.
    private static final CanProbe SLCAN_PROBE = new AdapterProbe(1_000);

    private static final class AdapterProbe implements CanProbe {
        private final int helloTimeoutMs;

        private AdapterProbe(int helloTimeoutMs) {
            this.helloTimeoutMs = helloTimeoutMs;
        }

        @Override
        public IoStream open(String port) {
            return NativeCanPorts.open(port);
        }

        @Override
        public String readSignature(IoStream stream) {
            return SerialAutoChecker.checkResponse(stream, null, helloTimeoutMs);
        }

        @Override
        public boolean hasOpenBlt(String port) {
            return OpenBltCanProbe.isBootloaderPresent(NativeCanPorts.rawPort(port));
        }
    }

    /**
     * CAN discovery reports unavailable, an adapter without a reply, a live rusEFI ECU, or an ECU
     * waiting in its OpenBLT bootloader, the CAN counterpart of an OpenBLT USB serial port.
     * [tag:openblt_can_discovery]
     */
    static PortResult inspectCan(String portName, CanProbe probe, Runnable onAdapterOpened) {
        // The bootloader answers within one XCP timeout while a missing ECU costs the whole HELLO
        // timeout, so ask it first. The adapter is single-client: this probe releases it before the
        // tuning stream opens it.
        boolean openBlt = false;
        try {
            openBlt = probe.hasOpenBlt(portName);
        } catch (RuntimeException | LinkageError e) {
            log.info(portName + " OpenBLT probe unavailable: " + e.getMessage());
        }
        if (openBlt) {
            onAdapterOpened.run();
            log.info(portName + " looks like an OpenBLT bootloader");
            return new PortResult(portName, SerialPortType.OpenBlt, null, new OpenbltInfo(true, null));
        }
        try (IoStream stream = probe.open(portName)) {
            if (stream == null) {
                return null;
            }
            onAdapterOpened.run();
            String signature = probe.readSignature(stream);
            return new PortResult(portName,
                signature == null ? SerialPortType.CAN : SerialPortType.Ecu);
        } catch (RuntimeException | LinkageError e) {
            log.info(portName + " is unavailable: " + e.getMessage());
            return null;
        }
    }

    /**
     * The three per-port hardware operations behind {@link #inspect(String, PortProbe)} plus the
     * retry backoff, extracted so the classification/retry decision tree can be unit-tested with
     * scripted probes — the same seam shape as {@link SerialPortScanner.HardwareProbes} one level up.
     * The production implementation ({@link #REAL_PROBE}) opens real serial ports.
     */
    interface PortProbe {
        /** @throws com.fazecast.jSerialComm.SerialPortInvalidPortException for a stale OS node */
        OpenbltInfo getOpenbltInfo(String port);

        /** @throws com.fazecast.jSerialComm.SerialPortInvalidPortException when the port vanishes mid-probe */
        PortResult inspectRunningEcu(String port);

        default PortResult inspectRunningEcu(String port, LinkManager.MissingIniListener missingIniListener) {
            return inspectRunningEcu(port);
        }

        boolean ecuHasOpenblt(String port);

        /** Backoff between ECU-detection attempts; a test fake counts calls instead of sleeping. */
        void sleepBetweenAttempts() throws InterruptedException;
    }

    static final PortProbe REAL_PROBE = new PortProbe() {
        @Override
        public OpenbltInfo getOpenbltInfo(String port) {
            return EcuHardwareProbes.getOpenbltInfo(port);
        }

        @Override
        public PortResult inspectRunningEcu(String port) {
            return EcuHardwareProbes.inspectRunningEcu(port, (signature, failedPort) -> {});
        }

        @Override
        public PortResult inspectRunningEcu(String port, LinkManager.MissingIniListener missingIniListener) {
            return EcuHardwareProbes.inspectRunningEcu(port, missingIniListener);
        }

        @Override
        public boolean ecuHasOpenblt(String port) {
            return EcuHardwareProbes.ecuHasOpenblt(port);
        }

        @Override
        public void sleepBetweenAttempts() throws InterruptedException {
            Thread.sleep(200);
        }
    };

    /**
     * Determines the type of a serial port: OpenBLT bootloader, ECU (with or without OpenBLT), or Unknown.
     * Unlike {@link com.rusefi.autodetect.PortDetector#autoDetectSerial} which only finds ECUs,
     * this method also recognises OpenBLT bootloaders via the XCP protocol probe.
     */
    static PortResult inspect(String serialPort) {
        return inspect(serialPort, REAL_PROBE);
    }

    static PortResult inspect(String serialPort, PortProbe probe) {
        return inspect(serialPort, probe, null);
    }

    static PortResult inspect(String serialPort, PortProbe probe, MissingIniRecoveryState missingIniRecoveryState) {
        log.info("Determining type of serial port: " + serialPort);
        if (missingIniRecoveryState != null) {
            missingIniRecoveryState.clearForPort(serialPort);
        }
        try {
            return inspectAfterStart(serialPort, probe, missingIniRecoveryState);
        } finally {
            if (missingIniRecoveryState != null) {
                missingIniRecoveryState.resolutionFinished(serialPort);
            }
        }
    }

    private static PortResult inspectAfterStart(String serialPort, PortProbe probe,
                                                MissingIniRecoveryState missingIniRecoveryState) {
        OpenbltInfo openbltInfo;
        try {
            openbltInfo = probe.getOpenbltInfo(serialPort);
        } catch (com.fazecast.jSerialComm.SerialPortInvalidPortException e) {
            // Return null so inspectPorts filters them out entirely. [tag:better_ux_for_flashing]
            log.info("Port " + serialPort + " is not actually available (stale OS node): " + e.getMessage());
            return null;
        }
        log.info("Port " + serialPort + (openbltInfo.isOpenblt ? " looks like" : " does not look like") + " an OpenBLT bootloader");
        if (openbltInfo.isOpenblt) {
            return new PortResult(serialPort, SerialPortType.OpenBlt, null, openbltInfo);
        }

        for (int attempt = 1; attempt <= DETECT_MAX_ATTEMPTS; attempt++) {
            final PortResult ecuResult;
            AtomicReference<String> missingIniSignature = new AtomicReference<>();
            try {
                ecuResult = probe.inspectRunningEcu(serialPort, new LinkManager.MissingIniListener() {
                    @Override
                    public void onMissingIni(String signature, String failedPort) {
                        if (serialPort.equals(failedPort) && SignatureHelper.parse(signature) != null) {
                            missingIniSignature.set(signature);
                            if (missingIniRecoveryState != null) {
                                missingIniRecoveryState.record(failedPort, signature);
                            }
                        }
                    }

                    @Override
                    public void onIniResolutionStarted(String port) {
                        if (serialPort.equals(port) && missingIniRecoveryState != null) {
                            missingIniRecoveryState.resolutionStarted(port);
                        }
                    }

                });
            } catch (com.fazecast.jSerialComm.SerialPortInvalidPortException e) {
                log.info("Port " + serialPort + " vanished during ECU detection: " + e.getMessage());
                return null;
            }
            final boolean isEcu = ecuResult != null || missingIniSignature.get() != null;
            log.info("Port " + serialPort + " ECU detection attempt " + attempt + "/" + DETECT_MAX_ATTEMPTS
                + ": " + (isEcu ? "found" : "not found"));
            if (isEcu) {
                if (ecuResult != null && ecuResult.isUnsupportedEcu()) {
                    return ecuResult;
                }
                if (missingIniSignature.get() == null && missingIniRecoveryState != null) {
                    missingIniRecoveryState.clearForPort(serialPort);
                }
                final boolean hasOpenblt = probe.ecuHasOpenblt(serialPort);
                log.info("ECU at " + serialPort + (hasOpenblt ? " has" : " does not have") + " an OpenBLT bootloader");
                return new PortResult(
                    serialPort,
                    hasOpenblt ? SerialPortType.EcuWithOpenblt : SerialPortType.Ecu,
                    ecuResult == null ? null : ecuResult.getCalibrations()
                );
            }
            if (attempt < DETECT_MAX_ATTEMPTS) {
                try {
                    probe.sleepBetweenAttempts();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }

        log.info("Port " + serialPort + " does not look like an ECU after " + DETECT_MAX_ATTEMPTS + " attempts");
        return new PortResult(serialPort, SerialPortType.Unknown);
    }

    /** Parallel probe of real ports, for manual harnesses like {@code InspectPortSandbox}. */
    static List<PortResult> inspectPorts(List<String> ports) {
        return SerialPortScanner.inspectPorts(ports, null, EcuHardwareProbes::inspect);
    }

    private static PortResult inspectRunningEcu(final String port, LinkManager.MissingIniListener missingIniListener) {
        log.info("getEcuCalibrations " + port);
        AtomicReference<UnsupportedEcuInfo> unsupported = new AtomicReference<>();
        Optional<CalibrationsInfo> calibrations =
            CalibrationsHelper.readCurrentCalibrationsWithoutSuspendingPortScanner(
            port,
            UpdateOperationCallbacks.LOGGER,
            (ignoredPort, info) -> unsupported.set(info),
            missingIniListener
        );
        if (calibrations.isPresent()) {
            return new PortResult(port, SerialPortType.Ecu, calibrations.get());
        }
        UnsupportedEcuInfo info = unsupported.get();
        return info == null ? null : PortResult.unsupportedEcu(port, info);
    }

    private static boolean ecuHasOpenblt(String port) {
        try (IoStream stream = BufferedSerialIoStream.openPort(port)) {
            if (stream == null) {
                return false;
            }

            return OpenbltDetectorStrategy.streamHasOpenBlt(stream);
        } catch (Exception e) {
            return false;
        }
    }

    private static OpenbltInfo getOpenbltInfo(String port) {
        try (IoStream stream = BufferedSerialIoStream.openPortForProbe(port)) {
            return OpenbltDetectorStrategy.detectOpenbltWithSignature(stream);
        } catch (com.fazecast.jSerialComm.SerialPortInvalidPortException e) {
            // Port is truly dead — let it propagate so inspectPort returns null.
            throw e;
        } catch (Exception e) {
            log.info("OpenBLT probe failed for " + port + ": " + e);
            return new OpenbltInfo(false, null);
        }
    }
}
