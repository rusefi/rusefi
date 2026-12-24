package com.rusefi.io;

import com.devexperts.logging.Logging;
import com.fazecast.jSerialComm.SerialPort;
import com.opensr5.ConfigurationImage;
import com.rusefi.Callable;
import com.rusefi.Timeouts;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.BinaryProtocolState;
import com.rusefi.binaryprotocol.TrackedSaveClient;
import com.rusefi.binaryprotocol.RemoteSupportOutputBatch;
import com.rusefi.config.generated.Integration;
import com.rusefi.core.EngineState;
import com.rusefi.core.RusEfiSignature;
import com.rusefi.core.io.UnsupportedEcuInfo;
import com.rusefi.io.serial.BufferedSerialIoStream;
import com.rusefi.io.serial.StreamConnector;
import com.rusefi.io.can.NativeCanPorts;
import com.rusefi.io.tcp.TcpConnector;
import com.rusefi.io.tcp.TcpIoStream;
import com.rusefi.util.ExitUtil;
import org.jetbrains.annotations.NotNull;

import java.io.Closeable;
import java.util.Arrays;
import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static com.devexperts.logging.Logging.getLogging;

/**
 * See TcpCommunicationIntegrationTest
 *
 * @author Andrey Belomutskiy
 * 3/3/14
 */
public class LinkManager implements Closeable {
    private static final Logging log = getLogging(LinkManager.class);
    public static final String PCAN = "PCAN";
    public static final String CANDLE_LIGHT = "candleLight";
    public static final String SLCAN_PREFIX = "SLCAN:";
    public static final String SOCKET_CAN = "SocketCAN";
    // Synthetic marker for a board in the STM32 built-in bootloader (DFU). Not a real serial port —
    // never opened as a stream; used only to surface DFU in the ports list [tag:better_ux_for_flashing].
    public static final String DFU = "DFU";

    @FunctionalInterface
    public interface EcuCompatibilityListener {
        EcuCompatibilityListener VOID = (port, info) -> { };

        void onUnsupportedEcu(String port, UnsupportedEcuInfo info);

        default void onCompatibleEcu(String port, RusEfiSignature signature) {
        }
    }

    @NotNull
    public static final LogLevel LOG_LEVEL = LogLevel.INFO;

    public static final LinkDecoder ENCODER = new LinkDecoder() {
        @Override
        public String unpack(String packedLine) {
            return packedLine;
        }
    };

    public static final String LOG_VIEWER = "log viewer";
    private final CommandQueue commandQueue;
    // Survives BinaryProtocol replacement so a lost save ACK can be queried after reconnect.
    private final TrackedSaveClient trackedSaveClient = new TrackedSaveClient();

    public TrackedSaveClient getTrackedSaveClient() { return trackedSaveClient; }
    private final OwnerMutationGate ownerMutationGate = new OwnerMutationGate();
    private volatile BooleanSupplier remoteTuningAllowed;
    private BooleanSupplier remoteOutputBatchSupported;
    private BooleanSupplier remoteOutputTextBatchSupported;
    private volatile RemoteTelemetrySubscription remoteTelemetrySubscription;
    private String remoteSupportPort;

    private String lastTriedPort;

    private LinkConnector connector = LinkConnector.VOID;
    private boolean isStarted;
    private boolean compositeLogicEnabled = true;
    private volatile boolean needPullData = true;
    private boolean needPullText = true;
    private volatile boolean remoteTextViewActive;
    private boolean needPullLiveData = true;
    public final MessagesListener messageListener = (source, message) -> log.info(source + ": " + message);
    private volatile boolean isDisconnectedByUser;
    private boolean notifyGlobalStatusOnClose = true;
    private volatile EcuCompatibilityListener ecuCompatibilityListener = EcuCompatibilityListener.VOID;
    private volatile MissingIniFailure missingIniFailure;

    /** Signature and port captured from the exact running-ECU connection that failed to load its INI. */
    public static final class MissingIniFailure {
        public final String signature;
        public final String port;

        private MissingIniFailure(String signature, String port) {
            this.signature = signature;
            this.port = port;
        }
    }

    @FunctionalInterface
    public interface MissingIniListener {
        void onMissingIni(String signature, String port);

        default void onMissingIniCleared(String port) {
        }

        default void onConnectionAttempt(String port) {
        }

        default void onIniResolutionStarted(String port) {
        }

    }

    private volatile MissingIniListener missingIniListener = (signature, port) -> {};

    public LinkManager setMissingIniListener(MissingIniListener listener) {
        missingIniListener = Objects.requireNonNull(listener);
        return this;
    }

    public void recordMissingIniFailure(String signature) {
        if (signature != null && lastTriedPort != null) {
            missingIniFailure = new MissingIniFailure(signature, lastTriedPort);
            missingIniListener.onMissingIni(signature, lastTriedPort);
        }
    }

    public MissingIniFailure getMissingIniFailure() {
        return missingIniFailure;
    }

    public void clearMissingIniFailure() {
        missingIniFailure = null;
        missingIniListener.onMissingIniCleared(lastTriedPort);
    }

    public void onIniResolutionStarted(String port) {
        missingIniListener.onIniResolutionStarted(port);
    }

    // The board identity this link records at connect time. Defaults to a private instance (probe/tool
    // LinkManagers); production consoles share ConnectivityContext's instance so flashing decisions see
    // the live-connected board. [tag:better_ux_for_flashing]
    private final com.rusefi.core.io.ConnectedEcuTarget connectedEcuTarget;

    public LinkManager() {
        this(new com.rusefi.core.io.ConnectedEcuTarget());
    }

    public LinkManager(com.rusefi.core.io.ConnectedEcuTarget connectedEcuTarget) {
        this.connectedEcuTarget = connectedEcuTarget;
        engineState = new EngineState(new EngineState.EngineStateListenerImpl() {
            @Override
            public void beforeLine(String fullLine) {
                //log.info(fullLine);
                // Scanner probes must not postpone the console reconnect. [tag:probe_heartbeat_isolation]
                if (notifyGlobalStatusOnClose) {
                    HeartBeatListeners.onDataArrived();
                }
            }
        });
        commandQueue = new CommandQueue(this);
    }

    @NotNull
    public com.rusefi.core.io.ConnectedEcuTarget getConnectedEcuTarget() {
        return connectedEcuTarget;
    }

    public LinkManager setEcuCompatibilityListener(EcuCompatibilityListener listener) {
        ecuCompatibilityListener = Objects.requireNonNull(listener);
        return this;
    }

    public void reportUnsupportedEcu(UnsupportedEcuInfo info) {
        ecuCompatibilityListener.onUnsupportedEcu(lastTriedPort, info);
    }

    public void reportCompatibleEcu(RusEfiSignature signature) {
        ecuCompatibilityListener.onCompatibleEcu(lastTriedPort, signature);
    }

    @NotNull
    public CountDownLatch connect(String port, boolean isScanningForEcu) {
        final CountDownLatch connected = new CountDownLatch(1);

        startAndConnect(port, new ConnectionStatusLogic.Listener() {
            @Override
            public void onConnectionStatus(boolean isConnected) {}

            @Override
            public void onConnectionFailed(String s) {
                if (!isScanningForEcu)
                    ExitUtil.exit("TERMINATING: CONNECTION FAILED, did you specify the right port name? " + s, -1);
            }

            @Override
            public void onConnectionEstablished() {
                connected.countDown();
            }
        });

        return connected;
    }

    public void execute(Runnable runnable) {
        COMMUNICATION_EXECUTOR.execute(runnable);
    }

    public Future submit(Runnable runnable) {
        return COMMUNICATION_EXECUTOR.submit(runnable);
    }

    interface SerialPortSource {
        SerialPortSource REAL = SerialPort::getCommPorts;

        SerialPort[] findPorts();
    }

    // todo: proper design? mock?
    public void setBinaryProtocolForTests(BinaryProtocol binaryProtocol) {
        this.connector = new LinkConnector() {
            @Override
            public void connectAndReadConfiguration(BinaryProtocol.Arguments arguments, ConnectionStatusLogic.Listener listener) {
            }

            @Override
            public void send(String command, boolean fireEvent) {
            }

            @Override
            public BinaryProtocol getBinaryProtocol() {
                return binaryProtocol;
            }
        };
    }

    public static Set<String> getCommPorts() {
        SerialPort[] ports = SerialPortSource.REAL.findPorts();
        // wow sometimes driver returns same port name more than once?!
        return Arrays.stream(ports).map(SerialPort::getSystemPortName).collect(Collectors.toCollection(TreeSet::new));
    }

    public BinaryProtocol getBinaryProtocol() {
        Objects.requireNonNull(connector, "connector");
        return connector.getBinaryProtocol();
    }

    public BinaryProtocolState getBinaryProtocolState() {
        return connector.getBinaryProtocolState();
    }

    public CommandQueue getCommandQueue() {
        return commandQueue;
    }

    /**
     * Blocks local mutation dispatch, discards unsent text commands, and waits
     * for already-dispatched binary/text mutations to finish before returning.
     */
    public OwnerMutationGate.Lease acquireOwnerMutationLease(long sessionGeneration, long timeout, TimeUnit unit)
            throws InterruptedException {
        OwnerMutationGate.Lease lease = ownerMutationGate.acquire(sessionGeneration, timeout, unit);
        commandQueue.clearPendingCommands();
        return lease;
    }

    public OwnerMutationGate.Permit enterMutationForDispatch(OwnerMutationGate.OperationAuthorization authorization) {
        if (isRemoteSupportOperator()) {
            throw new OwnerMutationGate.MutationBlockedException("Remote support cannot send ECU text commands.");
        }
        return ownerMutationGate.enter(authorization, getCurrentProtocolSessionGeneration(), false);
    }

    public OwnerMutationGate.Permit enterBinaryCommandForDispatch(
            OwnerMutationGate.OperationAuthorization authorization, char opcode) {
        boolean readOnly = BinaryProtocol.isReadOnlyOpcode(opcode);
        if (opcode == RemoteSupportOutputBatch.COMMAND) {
            if (!canBatchRemoteOutputs()) {
                throw new OwnerMutationGate.MutationBlockedException("This connection does not support batched telemetry.");
            }
            readOnly = true;
        }
        if (opcode == RemoteSupportOutputBatch.TEXT_COMMAND) {
            if (!canBatchRemoteOutputText()) {
                throw new OwnerMutationGate.MutationBlockedException(
                    "This connection does not support batched remote text commands.");
            }
            readOnly = true;
        }
        BooleanSupplier allowed = remoteTuningAllowed;
        if (!readOnly && allowed != null && (!allowed.getAsBoolean()
                || (opcode != Integration.TS_CHUNK_WRITE_COMMAND && opcode != Integration.TS_BURN_COMMAND))) {
            throw new OwnerMutationGate.MutationBlockedException("That ECU command is not available through remote support.");
        }
        return ownerMutationGate.enter(authorization, getCurrentProtocolSessionGeneration(), readOnly);
    }

    private long getCurrentProtocolSessionGeneration() {
        BinaryProtocol binaryProtocol = connector == null ? null : connector.getBinaryProtocol();
        return binaryProtocol == null ? -1 : binaryProtocol.getConnectionGeneration();
    }

    String localEcuChangeBlockReason() {
        if (isRemoteSupportOperator()) {
            return "Remote support cannot send ECU text commands.";
        }
        return ownerMutationGate.localChangeBlockReason();
    }

    public void setRemoteSupportOperator(int adapterPort, BooleanSupplier tuningAllowed) {
        setRemoteSupportOperator(adapterPort, tuningAllowed, () -> false);
    }

    public void setRemoteSupportOperator(int adapterPort, BooleanSupplier tuningAllowed, BooleanSupplier outputBatchSupported) {
        setRemoteSupportOperator(adapterPort, tuningAllowed, outputBatchSupported, () -> false);
    }

    public void setRemoteSupportOperator(
        int adapterPort, BooleanSupplier tuningAllowed, BooleanSupplier outputBatchSupported,
        BooleanSupplier outputTextBatchSupported
    ) {
        if (adapterPort < 1 || adapterPort > 65535) {
            throw new IllegalArgumentException("Invalid remote support port.");
        }
        remoteSupportPort = "127.0.0.1:" + adapterPort;
        remoteOutputBatchSupported = Objects.requireNonNull(outputBatchSupported, "outputBatchSupported");
        remoteOutputTextBatchSupported = Objects.requireNonNull(outputTextBatchSupported, "outputTextBatchSupported");
        remoteTuningAllowed = Objects.requireNonNull(tuningAllowed, "tuningAllowed");
        setCompositeLogicEnabled(false);
    }

    public boolean isRemoteSupportOperator() {
        return remoteTuningAllowed != null;
    }

    public boolean canBatchRemoteOutputs() {
        return isRemoteSupportOperator() && remoteOutputBatchSupported.getAsBoolean();
    }

    public boolean canBatchRemoteOutputText() {
        return isRemoteSupportOperator() && remoteOutputTextBatchSupported != null
            && remoteOutputTextBatchSupported.getAsBoolean();
    }

    /** Installs the operator relay stream transport; legacy relay connections may leave it unset. */
    public synchronized void setRemoteTelemetryTransport(
            BooleanSupplier supported, BiFunction<byte[], BiConsumer<Long, byte[]>, Boolean> subscribe) {
        if (remoteTelemetrySubscription != null) {
            remoteTelemetrySubscription.disconnect();
        }
        remoteTelemetrySubscription = supported == null || subscribe == null ? null
            : new RemoteTelemetrySubscription(new RemoteTelemetrySubscription.Transport() {
                @Override
                public boolean supports() {
                    return supported.getAsBoolean();
                }

                @Override
                public boolean subscribe(byte[] ranges, BiConsumer<Long, byte[]> receiver) {
                    return subscribe.apply(ranges, receiver);
                }
            });
    }

    /** Cheap capability probe used before building a stream plan. */
    public boolean supportsRemoteStream() {
        RemoteTelemetrySubscription subscription = remoteTelemetrySubscription;
        return isRemoteSupportOperator() && subscription != null && subscription.supports();
    }

    /**
     * Updates the active protocol's stream demand. Passing null/null stops it. Delivery is
     * latest-wins on a dedicated worker, never on the relay WebSocket reader.
     */
    public boolean streamRemoteOutputs(BinaryProtocol protocol, byte[] ranges,
                                       BiConsumer<Long, byte[]> receiver) {
        RemoteTelemetrySubscription subscription = remoteTelemetrySubscription;
        if (ranges == null && receiver == null) {
            if (subscription != null) {
                subscription.stop(protocol);
            }
            return true;
        }
        if (!needPullData || protocol == null || protocol != getBinaryProtocol() || protocol.isClosed()
                || subscription == null) {
            return false;
        }
        return subscription.update(protocol, ranges, receiver);
    }

    /** Invalidates only the stream owned by this exact protocol instance. */
    public void stopRemoteOutputs(BinaryProtocol protocol) {
        RemoteTelemetrySubscription subscription = remoteTelemetrySubscription;
        if (subscription != null) {
            subscription.stop(protocol);
        }
    }

    private void stopRemoteOutputs() {
        RemoteTelemetrySubscription subscription = remoteTelemetrySubscription;
        if (subscription != null) {
            subscription.disconnect();
        }
    }

    /** Resumes only the existing support adapter, after the relay has reopened ECU forwarding. */
    public void reconnectRemoteSupport() {
        if (isRemoteSupportOperator() && isDisconnectedByUser) {
            isDisconnectedByUser = false;
            startAndConnect(remoteSupportPort, ConnectionStatusLogic.Listener.VOID);
        }
    }

    public boolean canEditRemoteTune() {
        BooleanSupplier allowed = remoteTuningAllowed;
        return allowed == null ? !isLocalTuneEditingPaused() : allowed.getAsBoolean();
    }

    public boolean isLocalTuneEditingPaused() {
        return ownerMutationGate.isMutationAdmissionBlocked();
    }

    public boolean needsRemoteTuneReview() {
        return ownerMutationGate.needsReconciliation();
    }

    /**
     * Restores local editing after the owner explicitly chooses to keep the tune read from the ECU.
     * Run on the communication executor so reconnects and additional commands cannot substitute the image.
     */
    public boolean reviewRemoteTune(BinaryProtocol protocol, Predicate<ConfigurationImage> acceptImage) {
        assertCommunicationThread();
        if (!needsRemoteTuneReview() || getBinaryProtocol() != protocol || protocol.isClosed()) {
            return false;
        }
        ConfigurationImage current = protocol.getControllerConfiguration();
        if (current == null) {
            return false;
        }
        long connection = protocol.getConnectionGeneration();
        OwnerMutationGate.ReconciliationAuthorization review =
            ownerMutationGate.authorizeVerifiedOwnerReconciliation(connection);
        byte[] ram = protocol.readFromPage(0, 0, current.getSize());
        if (ram == null) {
            return false;
        }
        ConfigurationImage verified = new ConfigurationImage(ram, protocol.getWireByteOrder());
        if (!protocol.matchesEcuRam(verified) || getBinaryProtocol() != protocol || protocol.isClosed()
                || !acceptImage.test(verified)) {
            return false;
        }
        protocol.adoptReviewedTune(verified);
        ownerMutationGate.reconcileFrozen(review, connection);
        return true;
    }

    public LinkManager setCompositeLogicEnabled(boolean compositeLogicEnabled) {
        this.compositeLogicEnabled = compositeLogicEnabled;
        return this;
    }

    public boolean getCompositeLogicEnabled() {
        return compositeLogicEnabled;
    }

    public boolean getNeedPullData() {
        return needPullData;
    }

    public boolean isNeedPullText() {
        return needPullText;
    }

    public int getTextPullPeriodMillis() {
        return isRemoteSupportOperator() && !remoteTextViewActive
            ? Timeouts.REMOTE_BACKGROUND_TEXT_PULL_PERIOD : Timeouts.TEXT_PULL_PERIOD;
    }

    public void setRemoteTextViewActive(boolean active) {
        remoteTextViewActive = active;
    }

    public boolean isNeedPullLiveData() {
        return needPullLiveData;
    }

    public LinkManager setNeedPullLiveData(boolean needPullLiveData) {
        this.needPullLiveData = needPullLiveData;
        return this;
    }

    public LinkManager setNeedPullData(boolean needPullData) {
        this.needPullData = needPullData;
        if (!needPullData) {
            stopRemoteOutputs(getBinaryProtocol());
        }
        return this;
    }

    public LinkManager setNeedPullText(boolean needPullText) {
        this.needPullText = needPullText;
        return this;
    }

    /**
     * When false, {@link #close()} does not push {@link ConnectionStatusValue#NOT_CONNECTED} to the
     * global {@link ConnectionStatusLogic#INSTANCE} or clear shared sensor data when the stream closes.
     * Set this on short-lived scanner probes so they do not disrupt a persistent connection.
     */
    public LinkManager setNotifyGlobalStatusOnClose(boolean notify) {
        this.notifyGlobalStatusOnClose = notify;
        return this;
    }

    public boolean getNotifyGlobalStatusOnClose() {
        return notifyGlobalStatusOnClose;
    }

    public void disconnect() {
        log.info("disconnect");
        isDisconnectedByUser = true;
        close();
    }

    /** Re-enable automatic reconnect without immediately opening a port. */
    public void allowAutomaticReconnect() {
        if (isRemoteSupportOperator()) {
            return;
        }
        log.info("allowAutomaticReconnect");
        isDisconnectedByUser = false;
    }

    public void reconnect() {
        if (isRemoteSupportOperator()) {
            return;
        }
        log.info("reconnect");
        isDisconnectedByUser = false;
        restart();
    }

    /**
     * Reconnect to a specific port, updating {@link #lastTriedPort} so the watchdog follows it too. Used
     * after a firmware flash when the board re-enumerates onto a different port (Linux ttyACMx
     * renumbering) than the one we were originally connected to. [tag:better_ux_for_flashing]
     */
    public void reconnect(String port) {
        if (isRemoteSupportOperator()) {
            return;
        }
        log.info("reconnect " + port);
        Objects.requireNonNull(port, "port");
        isDisconnectedByUser = false;
        lastTriedPort = port;
        restart();
    }

    /** Port name of the most recent connect attempt, or null before the first one. */
    public String getLastTriedPort() {
        return lastTriedPort;
    }

    /**
     * True when a lost link will come back without the user doing anything: the user did not
     * disconnect, and the {@link ConnectionWatchdog} keeps retrying the last port.
     */
    public boolean isAutoReconnectPending() {
        return !isDisconnectedByUser
            && !isRemoteSupportOperator()
            && lastTriedPort != null
            && !isLogViewerMode(lastTriedPort)
            && ConnectionWatchdog.isRunning();
    }

    /** True once {@link #disconnect()} was called and no reconnect has happened since. */
    public boolean isDisconnectedByUser() {
        return isDisconnectedByUser;
    }

    public enum LogLevel {
        INFO,
        DEBUG,
        TRACE;

        public boolean isDebugEnabled() {
            return this == DEBUG || this == TRACE;
        }
    }

    public final LinkedBlockingQueue<Runnable> COMMUNICATION_QUEUE = new LinkedBlockingQueue<>();

    private final CommunicationThreadFactory COMMUNICATION_THREAD_FACTORY = new CommunicationThreadFactory();
    /**
     * All request/responses to underlying controller are happening on this single-threaded executor in a FIFO manner
     * No permanent core thread: discovery discards LinkManagers after each probe. Idle workers
     * must exit, while the executor remains usable after close() for console reconnects.
     */
    public final ExecutorService COMMUNICATION_EXECUTOR = new ThreadPoolExecutor(
        0,
        1,
        1L,
        TimeUnit.SECONDS,
        COMMUNICATION_QUEUE,
        COMMUNICATION_THREAD_FACTORY
    );

    public void assertCommunicationThread() {
        if (!COMMUNICATION_THREAD_FACTORY.isInCommunicationThread()) {
            final IllegalStateException e = new IllegalStateException("Communication on wrong thread. Use linkManager.execute or linkManager.submit");
            e.printStackTrace();
            log.error(e.getMessage(), e);
            throw e;
        }
    }

    private final EngineState engineState;

    public EngineState getEngineState() {
        return engineState;
    }

    /**
     * This flag controls if mock controls are needed
     * todo: decouple from TcpConnector since not really related
     */
    public static boolean isSimulationMode;

    public void startAndConnect(
        final String port,
        final ConnectionStatusLogic.Listener stateListener
    ) {
        Objects.requireNonNull(port, "port");
        start(port, stateListener);
        connector.connectAndReadConfiguration(
            new BinaryProtocol.Arguments(true),
            stateListener
        );
    }

    @NotNull
    public LinkConnector getConnector() {
        return connector;
    }

    public void start(String port, ConnectionStatusLogic.Listener stateListener) {
        Objects.requireNonNull(port, "port");
        if (isRemoteSupportOperator() && (!remoteSupportPort.equals(port) || isDisconnectedByUser)) {
            throw new IllegalStateException("Start a new remote support session to connect to an ECU.");
        }
        clearMissingIniFailure();
        missingIniListener.onConnectionAttempt(port);
        log.info("LinkManager: Starting " + port);
        lastTriedPort = port; // Save port before connection attempt
        if (isLogViewerMode(port)) {
            setConnector(LinkConnector.VOID);
        } else if (isCanPort(port)) {
            Callable<IoStream> streamFactory = () -> NativeCanPorts.open(port);
            setConnector(new StreamConnector(this, streamFactory));
        } else if (TcpConnector.isTcpPort(port)) {
            Callable<IoStream> streamFactory = new Callable<IoStream>() {
                @Override
                public IoStream call() {
                    messageListener.postMessage(getClass(), "Opening TCP port: " + port);
                    try {
                        return TcpIoStream.open(port);
                    } catch (Throwable e) {
                        log.error("TCP error " + e);
                        // PortHolder owns failure notification so cancelled opens stay silent.
                        throw new IllegalStateException("Error " + e, e);
                    }
                }
            };

            setConnector(new StreamConnector(this, streamFactory));
            isSimulationMode = true;
        } else {
            Callable<IoStream> ioStreamCallable = new Callable<IoStream>() {
                @Override
                public IoStream call() {
                    messageListener.postMessage(getClass(), "Opening port: " + port);
                    IoStream stream = BufferedSerialIoStream.openPort(port);
                    if (stream == null) {
                        // error already reported
                        return null;
                    }
                    return stream;
                }
            };
            setConnector(new StreamConnector(this, ioStreamCallable));
        }
    }

    private static boolean matchesNativePort(String port, String transport) {
        return transport.equals(port) || (port != null && port.startsWith(transport + ":")
            && port.length() > transport.length() + 1);
    }

    public static boolean isSocketCan(String port) {
        return matchesNativePort(port, SOCKET_CAN);
    }

    public static boolean isPcanPort(String port) {
        return matchesNativePort(port, PCAN);
    }

    public static boolean isCandleLightPort(String port) {
        return matchesNativePort(port, CANDLE_LIGHT);
    }

    public static boolean isNativeCanPort(String port) {
        return isPcanPort(port) || isSocketCan(port) || isCandleLightPort(port);
    }

    public static boolean isCanPort(String port) {
        return isNativeCanPort(port) || isSlcanPort(port);
    }

    /** WinUSB must reopen the exact device that answered the tuning connection. */
    public static boolean isAutomaticOpenBltCanPort(String port) {
        return isPcanPort(port) || isSocketCan(port) || isSlcanPort(port)
            || (isCandleLightPort(port) && !CANDLE_LIGHT.equals(port));
    }

    public static boolean isSlcanPort(String port) {
        return port != null && port.regionMatches(true, 0, SLCAN_PREFIX, 0, SLCAN_PREFIX.length())
            && !port.substring(SLCAN_PREFIX.length()).trim().isEmpty();
    }

    public void setConnector(LinkConnector connector) {
        if (isStarted) {
            throw new IllegalStateException("Already started");
        }
        isStarted = true;
        this.connector = connector;
    }

    private static boolean isDfu(String port) {
        return DFU.equals(port);
    }

    public static boolean isSpecialNotSerial(String port) {
        // DFU is a synthetic, non-serial marker [tag:better_ux_for_flashing] — never open it as a stream.
        return isLogViewerMode(port) || isCanPort(port) || TcpConnector.isTcpPort(port) || isDfu(port);
    }

    public static boolean isLogViewerMode(String port) {
        Objects.requireNonNull(port, "port");
        return port.equals(LOG_VIEWER);
    }

    @Deprecated // kill this? we do not plan a any log viewers any time soon?
    public boolean isLogViewer() {
        return connector == LinkConnector.VOID;
    }

    /** True while a connection is in progress or established (between {@code start()} and {@code close()}). */
    public boolean isActive() {
        return isStarted;
    }

    public void send(String command, boolean fireEvent) throws InterruptedException {
        if (this.connector == null)
            throw new NullPointerException("connector");
        this.connector.send(command, fireEvent);
    }

    public void onCanTransportFailure(BinaryProtocol failed) {
        ConnectionWatchdog.canTransportFailed(this, failed);
    }

    public void restart() {
        if (isRemoteSupportOperator()) {
            return;
        }
        if (isDisconnectedByUser) {
            log.info("restart: skipped, disconnected by user");
            return;
        }
        log.info("restart: closing current connection");
        close(); // Explicitly kill the connection (call connectors destructor??????)

        // Native CAN endpoints are reopened by their stream factory, not found in the COM list.
        final Set<String> ports = isNativeCanPort(lastTriedPort) ? Collections.emptySet() : getCommPorts();
        final boolean isPortAvailableAgain = isPortAvailableForReconnect(lastTriedPort, ports);
        log.info("restart isPortAvailableAgain=" + isPortAvailableAgain + " port=" + lastTriedPort);
        if (isPortAvailableAgain) {
            // Use isScanningForEcu=true to prevent ExitUtil.exit() on failure —
            // the watchdog will retry again on the next cycle.
            log.info("restart: calling connect()");
            connect(lastTriedPort, true);
        } else {
            log.info("restart: port not available, skipping connect");
        }
    }

    static boolean isPortAvailableForReconnect(String port, Set<String> serialPorts) {
        return isCanPort(port) || serialPorts.contains(port);
    }

    @Override
    public void close() {
        stopRemoteOutputs();
        if (notifyGlobalStatusOnClose) {
            ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.NOT_CONNECTED);
        }
        if (connector != null) {
            connector.stop();
        }
        isStarted = false;
    }

    public static String unpackConfirmation(String message) {
        if (message.startsWith(CommandQueue.CONFIRMATION_PREFIX))
            return message.substring(CommandQueue.CONFIRMATION_PREFIX.length());
        return null;
    }

    public interface MessagesListener {
        void postMessage(Class<?> source, String message);
    }
}
