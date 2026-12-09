package com.rusefi;

import com.devexperts.logging.Logging;
import com.rusefi.autodetect.SerialAutoChecker;
import com.rusefi.core.OsUtil;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.IoStream;
import com.rusefi.io.LinkManager;
import com.rusefi.io.UpdateOperationCallbacks;
import com.rusefi.io.can.PCanHelper;
import com.rusefi.io.can.PCanIoStream;
import com.rusefi.io.can.SocketCANIoStream;
import com.rusefi.io.can.SLCANConnector;
import com.rusefi.io.serial.BufferedSerialIoStream;
import com.rusefi.io.tcp.TcpConnector;
import com.rusefi.maintenance.CalibrationsHelper;
import com.rusefi.maintenance.CalibrationsInfo;
import com.rusefi.maintenance.DfuFlasher;
import com.rusefi.maintenance.MaintenanceUtil;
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
        return discoveryPorts(LinkManager.getCommPorts(), UiProperties.useCanbusConnector());
    }

    // Use transport-qualified names throughout the existing scanner cache and auto-connect path.
    static Set<String> discoveryPorts(Set<String> serialPorts, boolean useCanbusConnector) {
        if (!useCanbusConnector) {
            return serialPorts;
        }
        Set<String> ports = new TreeSet<>();
        for (String port : serialPorts) {
            ports.add(LinkManager.SLCAN_PREFIX + port);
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
            return inspectCanPort(serialPort, () -> SLCANConnector.createStream(
                serialPort.substring(LinkManager.SLCAN_PREFIX.length()), 6));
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
    public PortResult inspectSocketCan() {
        return inspectSocketCan(REAL_SOCKET_CAN_PROBE);
    }

    @Override
    public PortResult inspectSocketCan(Runnable onAdapterOpened) {
        return inspectSocketCan(REAL_SOCKET_CAN_PROBE, onAdapterOpened);
    }

    @Override
    public PortResult inspectPcan() {
        return inspectPcan(REAL_PCAN_PROBE);
    }

    @Override
    public PortResult inspectPcan(Runnable onAdapterOpened) {
        return inspectPcan(REAL_PCAN_PROBE, onAdapterOpened);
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
        boolean isSupported();

        IoStream open();

        String readSignature(IoStream stream);
    }

    interface SocketCanProbe extends CanProbe {
    }

    interface PCanProbe extends CanProbe {
    }

    static final SocketCanProbe REAL_SOCKET_CAN_PROBE = new SocketCanProbe() {
        @Override
        public boolean isSupported() {
            return OsUtil.isLinux();
        }

        @Override
        public IoStream open() {
            return SocketCANIoStream.create();
        }

        @Override
        public String readSignature(IoStream stream) {
            return SerialAutoChecker.checkResponse(stream, null);
        }
    };

    static final PCanProbe REAL_PCAN_PROBE = new PCanProbe() {
        @Override
        public boolean isSupported() {
            if (OsUtil.isWindows()) {
                // PEAK driver present? Asks PnP so that no channel is touched while probing.
                return MaintenanceUtil.detectPcan(UpdateOperationCallbacks.DUMMY);
            }
            if (OsUtil.isLinux()) {
                // SocketCAN is the Linux CAN path; there is no PCANBasic binding to load.
                return false;
            }
            // macOS: the JNI bridge loads MacCAN's libPCBUSB; "present" means the library resolved.
            // Whether an adapter is actually plugged in shows up as open() returning null.
            return PCanHelper.isNativeApiAvailable();
        }

        @Override
        public IoStream open() {
            return PCanIoStream.createStream();
        }

        @Override
        public String readSignature(IoStream stream) {
            return SerialAutoChecker.checkResponse(stream, null);
        }
    };

    /** CAN discovery reports unavailable, an adapter without a reply, or a live rusEFI ECU. */
    static PortResult inspectSocketCan(SocketCanProbe probe) {
        return inspectCan(LinkManager.SOCKET_CAN, "SocketCAN", probe);
    }

    static PortResult inspectSocketCan(SocketCanProbe probe, Runnable onAdapterOpened) {
        return inspectCan(LinkManager.SOCKET_CAN, "SocketCAN", probe, onAdapterOpened);
    }

    static PortResult inspectPcan(PCanProbe probe) {
        return inspectCan(LinkManager.PCAN, "PCAN", probe);
    }

    static PortResult inspectPcan(PCanProbe probe, Runnable onAdapterOpened) {
        return inspectCan(LinkManager.PCAN, "PCAN", probe, onAdapterOpened);
    }

    private static PortResult inspectCan(String portName, String displayName, CanProbe probe) {
        return inspectCan(portName, displayName, probe, () -> {});
    }

    private static PortResult inspectCan(String portName, String displayName,
                                         CanProbe probe, Runnable onAdapterOpened) {
        if (!probe.isSupported()) {
            return null;
        }
        try (IoStream stream = probe.open()) {
            if (stream == null) {
                return null;
            }
            onAdapterOpened.run();
            String signature = probe.readSignature(stream);
            return new PortResult(portName,
                signature == null ? SerialPortType.CAN : SerialPortType.Ecu);
        } catch (RuntimeException | LinkageError e) {
            log.info(displayName + " is unavailable: " + e.getMessage());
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
