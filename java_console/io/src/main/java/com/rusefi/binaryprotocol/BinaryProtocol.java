package com.rusefi.binaryprotocol;

import com.devexperts.logging.Logging;
import com.opensr5.ConfigurationImageMeta;
import com.opensr5.ConfigurationImageMetaVersion0_0;
import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageWithMeta;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.EnumIniField;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.OrdinalOutOfRangeException;
import com.opensr5.io.DataListener;
import com.rusefi.ConfigurationImageDiff;
import com.rusefi.NamedThreadFactory;
import com.rusefi.config.FieldType;
import com.rusefi.config.generated.Integration;
import com.rusefi.Timeouts;
import com.rusefi.binaryprotocol.test.Bug3923;
import com.rusefi.core.Pair;
import com.rusefi.core.ISensorHolder;
import com.rusefi.core.OutputChannelDemand;
import com.rusefi.core.OutputChannelSnapshot;
import com.rusefi.core.RusEfiSignature;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.SignatureHelper;
import com.rusefi.core.io.BundleInfo;
import com.rusefi.core.io.BundleUtil;
import com.rusefi.core.io.UnsupportedEcuInfo;
import com.rusefi.core.net.ConnectionAndMeta;
import com.rusefi.core.net.PropertiesHolder;
import com.rusefi.io.*;
import com.rusefi.io.can.PCanIoStream;
import com.rusefi.io.can.SocketCANIoStream;
import com.rusefi.io.commands.*;
import com.rusefi.io.tcp.TcpIoStream;
import com.rusefi.ui.livedocs.LiveDocsRegistry;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import jakarta.xml.bind.JAXBException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.BitSet;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;
import java.util.concurrent.locks.LockSupport;

import static com.devexperts.logging.Logging.getLogging;
import static com.rusefi.binaryprotocol.IoHelper.*;
import static com.rusefi.config.generated.VariableRegistryValues.*;
import static com.rusefi.core.net.ConnectionAndMeta.RUSEFI_WIKI_DOWNLOAD_PAGE;
import static com.rusefi.util.TuneBackupUtil.saveConfigurationImageToFiles;

/**
 * This object represents logical state of physical connection.
 * <p>
 * Instance is connected until we experience issues. Once we decide to close the connection there is no restart -
 * new instance of this class would need to be created once we establish a new physical connection.
 * <p>
 * Andrey Belomutskiy, (c) 2013-2020
 * 3/6/2015
 */
public class BinaryProtocol {
    public static final String CONFIG_ERROR_CHANNEL = "hasCriticalError";
    private static final Logging log = getLogging(BinaryProtocol.class);
    private static final ThreadFactory THREAD_FACTORY = new NamedThreadFactory("ECU text pull", true);
    private static final int REMOTE_OUTPUT_COALESCE_MAX_GAP_BYTES = 96;
    // Intended for high-latency TCP links to firmware built with CUSTOM_TS_BUFFER_SIZE.
    private static final Integer BLOCKING_FACTOR_OVERRIDE = Integer.getInteger("blockingFactorOverride");
    private static final AtomicLong NEXT_CONNECTION_GENERATION = new AtomicLong();

    static long nextConnectionGeneration() {
        return NEXT_CONNECTION_GENERATION.incrementAndGet();
    }

    public long getConnectionGeneration() {
        return connectionGeneration;
    }

    private final LinkManager linkManager;
    private final long connectionGeneration = nextConnectionGeneration();
    private final IoStream stream;
    // Serialize response publication with disconnect cleanup. Never hold this during device I/O:
    // close must be able to clear the UI while a command is waiting for a response.
    private final Object publicationLock = new Object();
    private final Integer blockingFactorOverride;
    private final LongSupplier currentTimeMillis;
    private volatile boolean mainPageBurnPending;
    private DataListener saveTextListener;
    private TrackedSaveClient fallbackSaveClient;
    private final Map<Integer, SecondaryWrites> secondaryWrites = new java.util.HashMap<>();
    /** The last read of each page from its start, for {@link #readCurrentPage}. May be out of date. */
    private final Map<Integer, byte[]> lastPageReads = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile String saveProgress;
    private volatile java.util.function.Consumer<String> saveProgressListener = message -> { };

    public String getSaveProgress() { return saveProgress; }

    public boolean isMainPageBurnPending() { return mainPageBurnPending; }

    public void setSaveProgressListener(java.util.function.Consumer<String> listener) {
        saveProgressListener = listener == null ? message -> { } : listener;
    }

    private TrackedSaveClient saveClient() {
        TrackedSaveClient client = linkManager.getTrackedSaveClient();
        if (client != null) return client;
        if (fallbackSaveClient == null) fallbackSaveClient = new TrackedSaveClient();
        return fallbackSaveClient;
    }

    private static class SecondaryWrites {
        final byte[] bytes;
        final BitSet written = new BitSet();
        SecondaryWrites(int size) { bytes = new byte[size]; }
    }

    public static class SavedTuneChangedException extends IllegalStateException {
        public final int page;
        public final ConfigurationImage image;
        SavedTuneChangedException(int page, ConfigurationImage image) {
            super("The ECU saved corrected settings. Review the refreshed tune before saving further changes.");
            this.page = page;
            this.image = image;
        }
    }

    private TrackedSaveClient.Transport saveTransport;

    private TrackedSaveClient.Transport saveTransport() {
        if (saveTransport == null) saveTransport = createSaveTransport();
        return saveTransport;
    }

    private TrackedSaveClient.Transport createSaveTransport() {
        return new TrackedSaveClient.Transport() {
            @Override public byte[] exchange(char command, byte[] payload) {
                return executeCommand(command, payload, "tracked save");
            }
            @Override public byte[] page(int page) { return expectedSavePage(page); }
            @Override public long nowMillis() { return currentTimeMillis.getAsLong(); }
            @Override public boolean isClosed() { return stream.isClosed(); }
            @Override public void idle() {
                if (saveTextListener != null && linkManager.getNeedPullData() && !stream.isClosed()) {
                    // Stay on the communication thread: ordinary mutations remain queued while
                    // telemetry and text are explicitly serviced between save-status queries.
                    isGoodOutputChannels = requestOutputChannels(currentOutputDemand());
                    pollPendingText(saveTextListener, System.nanoTime());
                }
                try {
                    TimeUnit.MILLISECONDS.sleep(250);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new TrackedSaveClient.UnconfirmedSaveException("Save interrupted; completion unconfirmed.");
                }
            }
            @Override public void progress(String message) {
                if (!Objects.equals(saveProgress, message)) {
                    saveProgress = message;
                    saveProgressListener.accept(message);
                }
            }
            @Override public void completed(TrackedSaveClient.Status status) {
                if (status.page == 0) mainPageBurnPending = false;
                secondaryWrites.remove(status.page);
                refreshSavedTune(status);
            }
        };
    }

    /**
     * Tracked track only, see [tag:legacy_burn_vs_tracked_save] at {@link #savePage}.
     *
     * @return the confirmed save, or null if this connection must use legacy Burn: no INI, a remote
     * support operator, or firmware without the extension. A rejected, failed or unconfirmed save
     * throws instead; it must not be retried as a legacy Burn, which would skip the ECU's checks.
     */
    public TrackedSaveClient.Status tryTrackedSave(int page) {
        return tryTrackedSave(page, null);
    }

    private TrackedSaveClient.Status tryTrackedSave(int page, byte @Nullable [] verified) {
        if (iniFile == null || linkManager.isRemoteSupportOperator()) return null;
        // The save CRC covers the whole page, so a partial read cannot stand in for it.
        boolean complete = verified != null && iniFile.getMetaInfo() != null && verified.length == savePageSize(page);
        return saveClient().save(saveTransport(), page, complete ? verified : null);
    }

    private void refreshSavedTune(TrackedSaveClient.Status result) {
        if (result == null || !result.refreshRequired) return;
        byte[] bytes = readFromPage(result.page, 0, savePageSize(result.page));
        if (bytes == null || TrackedSaveClient.crc(bytes) != result.crc) {
            throw new TrackedSaveClient.UnconfirmedSaveException("Saved corrected tune could not be refreshed. Reload from the ECU.");
        }
        ConfigurationImage image = new ConfigurationImage(bytes.length, getWireByteOrder());
        System.arraycopy(bytes, 0, image.getContent(), 0, bytes.length);
        if (result.page == 0) state.setConfigurationImage(image);
        throw new SavedTuneChangedException(result.page, image);
    }

    private int savePageSize(int page) {
        if (iniFile.getMetaInfo() == null) throw new IllegalStateException("Missing tune page metadata");
        for (int i = 0; i < iniFile.getMetaInfo().getnPages(); i++) {
            if (iniFile.getMetaInfo().getPageIdentifier(i) == page) return iniFile.getMetaInfo().getPageSize(i);
        }
        throw new IllegalArgumentException("Unknown tune page " + page);
    }

    private byte[] expectedSavePage(int page) {
        ConfigurationImage main = page == 0 ? getControllerConfiguration() : null;
        if (main != null && main.getSize() == savePageSize(page)) return main.getContent();
        byte[] bytes = readFromPage(page, 0, savePageSize(page));
        SecondaryWrites writes = secondaryWrites.get(page);
        if (bytes != null && writes != null) {
            for (int bit = writes.written.nextSetBit(0); bit >= 0; bit = writes.written.nextSetBit(bit + 1)) {
                if (bytes[bit] != writes.bytes[bit]) {
                    throw new IllegalStateException("ECU RAM changed after upload. Reload before saving page " + page);
                }
            }
        }
        return bytes;
    }
    private static final int SCATTER_PAGE = 0x0100;
    private static final int MAX_FRESH_SCATTER_PROBES = 3;
    private Boolean scatterSupported;
    private long scatterRetryAfterMillis;
    private int freshScatterProbeAttempts;
    private List<OutputChannelPollPlan.Range> installedScatterEntries;
    private boolean remoteOutputBatchTimedOut;
    private boolean remoteOutputTextBatchFailed;
    private volatile OwnerOutputStream ownerOutputStream;
    private volatile OutputChannelSnapshot latestStreamSnapshot;
    private volatile OutputChannelPollPlan operatorStreamPlan;
    private IniFileModel cachedPlanIni;
    private OutputChannelDemand cachedPlanDemand;
    private OutputChannelPollPlan cachedOutputPlan;
    private OutputChannelPollPlan cachedStreamRequestPlan;
    private byte[] cachedStreamRequest;
    private long lastOutputFallbackGeneration = Long.MIN_VALUE;
    private volatile int outputPollPeriodMillis = Timeouts.FULL_OUTPUT_CHANNEL_PULL_PERIOD;
    private volatile boolean lastOutputPollPacked;
    private long lastTextPullNanos = System.nanoTime()
        - TimeUnit.MILLISECONDS.toNanos(Timeouts.REMOTE_BACKGROUND_TEXT_PULL_PERIOD);
    private long nextConfigErrorReadNanos;
    private boolean configErrorReadScheduled;
    private volatile String configErrorMessage;
    public String signature;
    public volatile boolean isGoodOutputChannels;
    // NotNull once connected
    private IniFileModel iniFile;

    private final BinaryProtocolState state = new BinaryProtocolState();

    static {
        log.info("BINARY_IO_TIMEOUT=" + Timeouts.BINARY_IO_TIMEOUT);
        log.info("CONNECTION_RESTART_DELAY=" + Timeouts.CONNECTION_RESTART_DELAY);
        if (BLOCKING_FACTOR_OVERRIDE != null) {
            log.info("blockingFactorOverride=" + BLOCKING_FACTOR_OVERRIDE);
        }
    }

    private final BinaryProtocolLogger binaryProtocolLogger;
    public static IniFileProvider iniFileProvider = new RealIniFileProvider();

    public @NotNull IniFileModel getIniFile() {
        return Objects.requireNonNull(iniFile);
    }

    public @Nullable IniFileModel getIniFileNullable() {
        return iniFile;
    }

    public void setIniFileForUnitTest(IniFileModel iniFile) {
        this.iniFile = iniFile;
    }

    public static String findCommand(byte command) {
        switch (command) {
            case Integration.TS_COMMAND_F:
                return "PROTOCOL";
            case Integration.TS_CRC_CHECK_COMMAND:
                return "CRC_CHECK";
            case Integration.TS_BURN_COMMAND:
                return "BURN";
            case Integration.TS_HELLO_COMMAND:
                return "HELLO";
            case Integration.TS_READ_COMMAND:
                return "READ";
            case Integration.TS_GET_TEXT:
                return "TS_GET_TEXT";
            case Integration.TS_GET_CONFIG_ERROR:
                return "TS_GET_CONFIG_ERROR";
            case Integration.TS_GET_FIRMWARE_VERSION:
                return "GET_FW_VERSION";
            case Integration.TS_CHUNK_WRITE_COMMAND:
                return "WRITE_CHUNK";
            case Integration.TS_OUTPUT_COMMAND:
                return "TS_OUTPUT_COMMAND";
            case Integration.TS_RESPONSE_OK:
                return "TS_RESPONSE_OK";
            default:
                return "command " + (char) command + "/" + command;
        }
    }

    public IoStream getStream() {
        return stream;
    }

    public final CommunicationLoggingListener communicationLoggingListener;

    public BinaryProtocol(LinkManager linkManager, IoStream stream) {
        this(linkManager, stream, BLOCKING_FACTOR_OVERRIDE, System::currentTimeMillis);
    }

    BinaryProtocol(LinkManager linkManager, IoStream stream, Integer blockingFactorOverride) {
        this(linkManager, stream, blockingFactorOverride, System::currentTimeMillis);
    }

    BinaryProtocol(LinkManager linkManager, IoStream stream, Integer blockingFactorOverride,
                   LongSupplier currentTimeMillis) {
        this.linkManager = linkManager;
        this.stream = Objects.requireNonNull(stream);
        this.blockingFactorOverride = blockingFactorOverride;
        this.currentTimeMillis = Objects.requireNonNull(currentTimeMillis);

        communicationLoggingListener = linkManager.messageListener::postMessage;

        binaryProtocolLogger = new BinaryProtocolLogger(linkManager);
        stream.addCloseListener(binaryProtocolLogger::close);
        // When the stream dies (cable yank, ECU reboot, etc.) mark NOT_CONNECTED and purge
        // stale sensor data so a subsequent ECU doesn't inherit values from this one.
        // This is the only mechanism that fires NOT_CONNECTED on the splash screen — the
        // ConnectionWatchdog exists only inside ConsoleUI and is not created during splash.
        // Scanner probes (notifyGlobalStatusOnClose=false) own neither the global connection
        // status nor its sensor readings. Closing one must leave the active console data intact.
        stream.addCloseListener(() -> {
            linkManager.stopRemoteOutputs(this);
            ownerOutputStream = null;
            synchronized (publicationLock) {
                operatorStreamPlan = null;
                latestStreamSnapshot = null;
                if (linkManager.getNotifyGlobalStatusOnClose()) {
                    ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.NOT_CONNECTED);
                    SensorCentral.getInstance().reset();
                }
            }
        });
    }

    int getBlockingFactor() {
        int configuredBlockingFactor = getIniFile().getBlockingFactor();
        return blockingFactorOverride != null && stream instanceof TcpIoStream
            ? blockingFactorOverride
            : configuredBlockingFactor;
    }

    public boolean isClosed() {
        return stream.isClosed();
    }

    public static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    public void doSend(final String command, boolean fireEvent) throws InterruptedException {
        doSend(command, fireEvent, Timeouts.COMMAND_QUEUE_TIMEOUT_MS, Timeouts.COMMAND_TIMEOUT_SEC * 1000L);
    }

    // Millisecond budgets keep queue/dispatch coverage deterministic without long sleeps.
    void doSend(final String command, boolean fireEvent, long queueTimeoutMs, long executionTimeoutMs)
            throws InterruptedException {
        log.info("Queuing [" + command + "]");
        CountDownLatch started = new CountDownLatch(1);
        FutureTask<Boolean> send = new FutureTask<>(() -> {
            started.countDown();
            log.info("Sending [" + command + "]");
            if (fireEvent && LinkManager.LOG_LEVEL.isDebugEnabled()) {
                communicationLoggingListener.onPortHolderMessage(BinaryProtocol.class, "Sending [" + command + "]");
            }
            return sendTextCommand(command);
        });
        linkManager.submit(send);

        boolean timedOut;
        try {
            // A large Lua/configuration transfer can occupy this executor for
            // longer than the command's wire timeout. Start that budget only
            // once this command is dispatched, preserving serialized ECU I/O.
            if (!started.await(queueTimeoutMs, TimeUnit.MILLISECONDS)) {
                log.error("timeout waiting for command queue [" + command + "] giving up");
                return;
            }
            timedOut = send.get(executionTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof OwnerMutationGate.MutationBlockedException) {
                throw (OwnerMutationGate.MutationBlockedException) e.getCause();
            }
            throw new IllegalStateException(e);
        } catch (TimeoutException e) {
            log.error("timeout sending [" + command + "] giving up: " + e);
            return;
        } finally {
            // Cancel work still in the queue, but never interrupt an in-flight
            // transaction: after a wire timeout its outcome can be ambiguous.
            send.cancel(false);
        }
        if (!timedOut) {
            linkManager.getCommandQueue().handleConfirmationMessage(CommandQueue.CONFIRMATION_PREFIX + command);
        } else {
            log.error("ECU did not acknowledge command [" + command + "]");
        }
    }

    @Nullable
    public static String getSignature(IoStream stream) throws IOException {
        if (stream instanceof PCanIoStream) {
            return ((PCanIoStream) stream).readSignature();
        }
        // Drop bytes that arrived between port open and now
        IncomingDataBuffer buffer = stream.getDataBuffer();
        if (buffer.getPendingCount() > 0) {
            buffer.dropPending();
        }
        HelloCommand.send(stream);
        return HelloCommand.getHelloResponse(buffer);
    }

    /**
     * this method reads configuration snapshot from controller
     *
     * @return null if everything fine, message instead
     */
    public String connectAndReadConfiguration(Arguments arguments, DataListener listener) {
        log.info("connectAndReadConfiguration: starting");
        try {
            signature = getSignature(stream);
            if (signature == null) {
                String msg = "No signature returned by " + stream;
                log.info(msg);
                return msg;
            }
            log.info(stream + ": Got [" + signature + "] signature");
        } catch (IOException e) {
            log.info("Failed to read signature: " + e);
            return "Failed to read signature " + e;
        }

        // Check for bundle/ECU mismatch before attempting to read configuration
        // Skip check if bundle target is unknown (e.g., simulator, local development)
        RusEfiSignature ecuSignature = SignatureHelper.parse(signature);
        String bundleTarget = BundleUtil.getBundleTarget();
        if (ecuSignature != null && bundleTarget != null && !"unknown".equalsIgnoreCase(bundleTarget)) {
            // exact target, _QC_ hack and board_compatibility (* / allowlist) all handled here [tag:QC_firmware]
            if (!com.rusefi.core.io.BoardCompatibility.isEcuCompatible(bundleTarget, ecuSignature.getBundleTarget())) {
                UnsupportedEcuInfo unsupported = new UnsupportedEcuInfo(
                    ecuSignature.getBundleTarget(), bundleTarget);
                linkManager.reportUnsupportedEcu(unsupported);
                String errorMsg = unsupported.getMessage();
                log.info(errorMsg);
                close();
                return errorMsg;
            }
        }
        if (ecuSignature != null) {
            linkManager.reportCompatibleEcu(ecuSignature);
            // Remember only a target this bundle is allowed to serve.
            linkManager.getConnectedEcuTarget().set(ecuSignature.getBundleTarget());
        }

        String port = linkManager.getLastTriedPort();
        java.util.function.BooleanSupplier connectionCurrent = () -> !isClosed()
            && Objects.equals(port, linkManager.getLastTriedPort());
        try {
            linkManager.onIniResolutionStarted(port);
            iniFile = Objects.requireNonNull(
                iniFileProvider.provide(signature, port, connectionGeneration, connectionCurrent));
            linkManager.clearMissingIniFailure();
            // SensorLogger is in the UI module, we can't easily access it from the IO module if it's not on the classpath
            // However, BinaryProtocol is often used in the context where UI is also present.
            // Let's check if we can use reflection or if there is a better way.
            // For now, let's try to fix the import or use the full name if it's available.
        } catch (IniNotFoundException e) {
            // #10349: the usual paths (bundle, cache, download) had no match. Pull the
            // .ini straight from the ECU's embedded filesystem image over the live link.
            if (!connectionCurrent.getAsBoolean()
                    || (e instanceof IniNotFoundException && isIniLookupCancelled((IniNotFoundException) e))) {
                iniFileProvider.finishProgress(signature, port, connectionGeneration, connectionCurrent);
                return "INI lookup cancelled because the connection is no longer current";
            }
            log.info("INI not found for signature: " + signature + ", pulling it from the ECU");
            try {
                iniFile = Objects.requireNonNull(downloadIniFromEcu(signature, port, connectionCurrent));
                linkManager.clearMissingIniFailure();
            } catch (Throwable ecuPull) {
                log.info("Could not pull .ini from the ECU: " + ecuPull);
                if (!connectionCurrent.getAsBoolean()) {
                    return "INI lookup cancelled because the connection is no longer current";
                }
                iniFileProvider.finishProgress(signature, port, connectionGeneration, connectionCurrent);
                iniFileProvider.requestManualPicker(signature, port, connectionGeneration, connectionCurrent);
                linkManager.recordMissingIniFailure(signature);
                close();
                return "Failed to located .ini";
            }
        }
        if (isSinglePageController()) {
            log.info("*** COMPATIBILITY MODE: older single-page firmware");
        }

        int pageSize = iniFile.getMetaInfo().getPageSize(0);
        log.info("pageSize=" + pageSize);
        try {
            if (!readImage(arguments, new ConfigurationImageMetaVersion0_0(pageSize, signature))) {
                close();
                return "Failed to read calibration image from controller";
            }
        } catch (IllegalStateException e) {
            close();
            return e.getMessage();
        }
        if (stream.isClosed())
            return "Failed to read calibration";

        if (linkManager.getNeedPullData())
            startPullThread(listener);
        binaryProtocolLogger.start();
        if (stream.isClosed()) {
            return "Connection closed during startup";
        }
        log.info("connectAndReadConfiguration: completed successfully");
        return null;
    }

    /**
     * #10349: pull the .ini from the ECU's embedded filesystem image over the live
     * link. The provider caches and resolves the extracted INI.
     */
    @NotNull
    private IniFileModel downloadIniFromEcu(String signature, String port,
                                            java.util.function.BooleanSupplier connectionCurrent)
            throws IOException, IniNotFoundException {
        final com.rusefi.ui.StatusConsumer status = iniFileProvider.getStatusConsumer();
        checkIniConnectionCurrent(connectionCurrent);
        status.logLine("No local .ini for " + signature + "; downloading it from the ECU over CAN...");
        reportIniProgress(signature, port, connectionCurrent,
            com.opensr5.ini.IniLocator.LookupStage.ECU_IMAGE_SIZE, 0, 0);
        final int[] lastShownPct = {-1};
        byte[] image = FsImageReader.readImage(this, new FsImageReader.ProgressListener() {
            @Override
            public void onProgress(int bytesRead, int totalBytes) {
                int pct = totalBytes > 0 ? (int) (bytesRead * 100L / totalBytes) : 0;
                // throttle to whole-percent changes so the UI isn't flooded (~38 chunks of 4 KB)
                if (pct != lastShownPct[0]) {
                    lastShownPct[0] = pct;
                    status.logLine(String.format("Downloading .ini from ECU: %d%% (%d / %d bytes)",
                            pct, bytesRead, totalBytes));
                }
                reportIniProgress(signature, port, connectionCurrent,
                    com.opensr5.ini.IniLocator.LookupStage.ECU_IMAGE_DOWNLOAD, bytesRead, totalBytes);
            }

            @Override
            public void onVerifying() {
                reportIniProgress(signature, port, connectionCurrent,
                    com.opensr5.ini.IniLocator.LookupStage.ECU_IMAGE_VERIFY, 0, 0);
                status.logLine("Verifying ECU filesystem image CRC...");
            }
        });
        checkIniConnectionCurrent(connectionCurrent);
        reportIniProgress(signature, port, connectionCurrent,
            com.opensr5.ini.IniLocator.LookupStage.ECU_INI_EXTRACTION, 0, 0);
        status.logLine("Extracting .ini from the ECU image...");
        byte[] iniBytes = CanIniDownloader.extractIni(image);
        checkIniConnectionCurrent(connectionCurrent);
        reportIniProgress(signature, port, connectionCurrent,
            com.opensr5.ini.IniLocator.LookupStage.ECU_INI_LOADING, 0, 0);
        java.io.File tmp = java.io.File.createTempFile("rusefi_ecu_", ".ini");
        tmp.deleteOnExit();
        java.nio.file.Files.write(tmp.toPath(), iniBytes);
        log.info("Pulled " + iniBytes.length + " .ini bytes from the ECU, caching for " + signature);
        status.logLine("Got .ini from the ECU (" + iniBytes.length + " bytes), caching for " + signature);
        // so subsequent connects resolve it without any download or prompt
        SignatureHelper.importIntoCache(signature, tmp);
        return iniFileProvider.provide(signature, port, connectionGeneration, connectionCurrent);
    }

    private static void checkIniConnectionCurrent(java.util.function.BooleanSupplier connectionCurrent)
            throws IniNotFoundException {
        if (!connectionCurrent.getAsBoolean()) {
            throw new IniNotFoundException("INI lookup cancelled because the connection is no longer current");
        }
    }

    private static boolean isIniLookupCancelled(IniNotFoundException error) {
        return error.getMessage() != null && error.getMessage().startsWith("INI lookup cancelled");
    }

    private void reportIniProgress(String signature, String port,
                                   java.util.function.BooleanSupplier connectionCurrent,
                                   com.opensr5.ini.IniLocator.LookupStage stage, int completed, int total) {
        iniFileProvider.reportProgress(signature, port, connectionGeneration, connectionCurrent, stage, completed, total);
    }

    Thread startPullThread(final DataListener textListener) {
        saveTextListener = textListener;
        if (!linkManager.COMMUNICATION_QUEUE.isEmpty()) {
            log.info("Current queue size: " + linkManager.COMMUNICATION_QUEUE.size());
        }
        Thread tr = THREAD_FACTORY.newThread(() -> {
            Thread schedulerThread = Thread.currentThread();
            stream.addCloseListener(schedulerThread::interrupt);
            Future<?> pendingPoll = null;
            AtomicLong nextPollDeadline = new AtomicLong();
            try {
                while (!stream.isClosed()) {
                    if (!linkManager.getNeedPullData() || !linkManager.COMMUNICATION_QUEUE.isEmpty()) {
                        TimeUnit.MILLISECONDS.sleep(Math.max(1, getOutputPollPeriodMillis()));
                        continue;
                    }
                    long submitted = System.nanoTime();
                    pendingPoll = linkManager.submit(() -> {
                        lastOutputPollPacked = false;
                        long started = System.nanoTime();
                        try {
                            pollOutputsAndText(textListener);
                            if (linkManager.isNeedPullLiveData()) {
                                LiveDocsRegistry.INSTANCE.refresh(LiveDocsRegistry.getLiveDataProvider());
                            }
                        } finally {
                            long now = System.nanoTime();
                            long period = TimeUnit.MILLISECONDS.toNanos(getOutputPollPeriodMillis());
                            // Ordinary polls stay on period ticks. Packed polls never wait for a missed tick.
                            long deadline = started + period;
                            if (!lastOutputPollPacked && period > 0) {
                                deadline = now + period - (now - submitted) % period;
                            }
                            nextPollDeadline.set(deadline);
                        }
                    });
                    observePollCompletion(pendingPoll);
                    pendingPoll = null;
                    parkUntil(nextPollDeadline.get());
                }
            } catch (InterruptedException ignored) {
                // Disconnect interrupts scheduler waits, including while the communication worker is stuck.
            } finally {
                if (pendingPoll != null && !pendingPoll.isDone()) {
                    pendingPoll.cancel(true);
                }
            }
            log.info("Port shutdown: Stopping text pull");
        });
        tr.start();
        return tr;
    }

    void setOutputPollPeriodForUnitTest(int millis) {
        outputPollPeriodMillis = millis;
    }

    void markOutputPollPacked() {
        lastOutputPollPacked = true;
    }

    private void observePollCompletion(Future<?> poll) throws InterruptedException {
        try {
            poll.get();
        } catch (ExecutionException e) {
            log.error("Output poll failed", e.getCause());
        } catch (CancellationException ignored) {
            // Closing the stream may cancel a queued poll.
        }
    }

    private void parkUntil(long deadlineNanos) throws InterruptedException {
        while (!stream.isClosed()) {
            long remaining = deadlineNanos - System.nanoTime();
            if (remaining <= 0) {
                return;
            }
            LockSupport.parkNanos(this, remaining);
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
        }
    }

    int getOutputPollPeriodMillis() {
        return outputPollPeriodMillis;
    }

    private static int normalPollPeriodMillis(OutputChannelPollPlan plan) {
        return plan.isFull() ? Timeouts.FULL_OUTPUT_CHANNEL_PULL_PERIOD : Timeouts.OUTPUT_CHANNEL_PULL_PERIOD;
    }

    void pollOutputsAndText(DataListener textListener) {
        long start = System.nanoTime();
        OutputChannelDemand demand = currentOutputDemand();
        if (pollingWithStream(demand)) {
            outputPollPeriodMillis = normalPollPeriodMillis(streamPlan(demand));
            // Sample publication continues while the communication executor services text and edits.
            OutputChannelSnapshot snapshot = latestStreamSnapshot;
            if (snapshot != null) {
                updateConfigError(snapshot, start);
            }
            binaryProtocolLogger.compositeLogic(this);
            pollPendingText(textListener, start);
            return;
        }
        boolean canCombine = linkManager.canBatchRemoteOutputText() && !remoteOutputBatchTimedOut && !remoteOutputTextBatchFailed;
        DataListener batchText = canCombine && isTextDue(start) ? textListener : null;
        isGoodOutputChannels = requestOutputChannels(demand, batchText);
        log.debug("requestOutputChannels " + isGoodOutputChannels);
        if (isGoodOutputChannels) {
            onConsoleLinkDataArrived();
        }
        binaryProtocolLogger.compositeLogic(this);
        // Use one due-time decision per combined poll, even if the round trip takes longer than the period.
        pollPendingText(textListener, canCombine ? start : System.nanoTime());
    }

    private boolean isTextDue(long now) {
        // Compare with the last request so opening Messages doesn't inherit the background delay.
        return linkManager.isNeedPullText()
            && now - lastTextPullNanos >= TimeUnit.MILLISECONDS.toNanos(linkManager.getTextPullPeriodMillis());
    }

    void pollPendingText(DataListener textListener, long now) {
        if (!isTextDue(now)) {
            return;
        }
        lastTextPullNanos = now;
        String text = requestPendingTextMessages();
        if (text != null) {
            deliverText(textListener, text);
        }
    }

    private static void deliverText(DataListener listener, String text) {
        listener.onDataArrived((text + "\r\n").getBytes());
    }

    private static void dropPending(IoStream stream) {
        synchronized (stream.getIoLock()) {
            if (stream.isClosed())
                return;
            stream.getDataBuffer().dropPending();
        }
    }

    /**
     * Patches configuration inside ECU RAM by writing only regions with different content.
     * Does not burn to flash. Acknowledged writes update the local view of ECU RAM;
     * the separately cached loaded image remains unchanged.
     */
    public void uploadChangesWithoutBurn(ConfigurationImage newVersion) {
        uploadChangesWithoutBurn(newVersion, false);
    }

    public void uploadChangesWithoutBurn(ConfigurationImage newVersion, boolean exactRanges) {
        ConfigurationImage current = getControllerConfiguration();
        if (current == null) {
            throw new IllegalStateException(
                "ECU configuration is not loaded. Wait for loading to finish or reconnect before applying changes.");
        }
        if (current.getSize() != newVersion.getSize()) {
            throw new IllegalStateException("Calibration size mismatch: ECU has " + current.getSize()
                + " bytes but image has " + newVersion.getSize()
                + " bytes. Calibrations may be from a different firmware version.");
        }
        // let's have our own copy which no one would be able to change
        newVersion = newVersion.clone();
        int offset = 0;
        while (offset < current.getSize()) {
            Pair<Integer, Integer> range = ConfigurationImageDiff.findDifferences(current, newVersion, offset, exactRanges);
            if (range == null)
                break;
            int size = range.second - range.first;
            log.info("Need to patch: " + range + ", size=" + size);
            byte[] oldBytes = current.getRange(range.first, size);
            log.info("old " + Arrays.toString(oldBytes));

            byte[] newBytes = newVersion.getRange(range.first, size);
            log.info("new " + Arrays.toString(newBytes));

            writeInBlocks(newVersion.getContent(), range.first, range.first, size);

            offset = range.second;
        }
    }

    /**
     * this method patches configuration inside ECU by writing only regions with different content
     */
    public void uploadChanges(ConfigurationImage newVersion) {
        uploadChangesWithoutBurn(newVersion);
        burn();
        setConfigurationImage(newVersion);
    }

    private static byte[] receivePacket(String msg, IoStream stream, int timeoutMs) throws IOException {
        long start = System.currentTimeMillis();
        synchronized (stream.getIoLock()) {
            return stream.getDataBuffer().getPacket(timeoutMs, msg, start);
        }
    }

    /**
     * read complete tune from physical data stream
     * @return true if image was successfully read (or not needed), false if read failed
     */
    public boolean readImage(final Arguments arguments, final ConfigurationImageMeta meta) {
        if (stream.isClosed()) {
            return false;
        }
        ConfigurationImage loadedImage = null;
        if (arguments.needImage) {
            ConfigurationImageWithMeta image = BinaryProtocolLocalCache.getAndValidateLocallyCached(this, meta.getImageSize());

            if (image.isEmpty()) {
                // Drop any stale bytes (e.g. a duplicate error code left in the buffer by a prior failed CRC-check command)
                // prior 2026 we have a bug sending duplicate error codes from validateOffsetCount, see #9145
                dropPending(stream);
                image = readFullImageFromController(arguments, meta);
                if (image.isEmpty()) {
                    // Image read failed — revert to NOT_CONNECTED so the watchdog can retry.
                    // Without this, the status stays LOADING indefinitely.
                    synchronized (publicationLock) {
                        // A closed session has already reported disconnect. It must not
                        // overwrite the status of a replacement connection.
                        if (!stream.isClosed() && linkManager.getNotifyGlobalStatusOnClose()) {
                            ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.NOT_CONNECTED);
                        }
                    }
                    return false;
                }
            }
            loadedImage = image.getConfigurationImage();
        }
        synchronized (publicationLock) {
            // Also covers a cached image validated just before the stream closed.
            if (stream.isClosed()) {
                return false;
            }
            if (loadedImage != null) {
                setConfigurationImage(loadedImage);
                state.setCachedImage(loadedImage);
                log.info(stream + ": Got configuration from controller " + meta.getImageSize() + " byte(s)");
            }
            // Only update global connection status for persistent connections (not scanner probes)
            if (linkManager.getNotifyGlobalStatusOnClose()) {
                ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.CONNECTED);
            }
            return true;
        }
    }

    public static class Arguments {
        final boolean saveFile;
        final boolean needImage;

        public Arguments(boolean needImage, boolean saveFile) {
            this.needImage = needImage;
            this.saveFile = saveFile;
        }

        public Arguments(final boolean saveFile) {
            this(true, saveFile);
        }
    }

    @NotNull
    public ConfigurationImageWithMeta readFullImageFromController(final ConfigurationImageMeta meta) {
        log.info("Reading from controller " + meta.getEcuSignature());

        final ConfigurationImageWithMeta imageWithMeta = new ConfigurationImageWithMeta(meta, getWireByteOrder());
        final ConfigurationImage image = imageWithMeta.getConfigurationImage();

        int offset = 0;

        long start = currentTimeMillis.getAsLong();

        while (offset < image.getSize() && (currentTimeMillis.getAsLong() - start < Timeouts.READ_IMAGE_TIMEOUT)) {
            if (stream.isClosed())
                return ConfigurationImageWithMeta.VOID;

            int remainingSize = image.getSize() - offset;
            int requestSize = Math.min(remainingSize, getBlockingFactor());

            byte[] packet = smartPacketPrefix(offset, requestSize);

            String message = "load image offset=" + offset;
            byte[] response = executeWhenReady(Integration.TS_READ_COMMAND, packet, message);
            // After a known gap the CAN stream drains the failed reply before the next write.
            if (response == null && stream instanceof PCanIoStream && !stream.isClosed()
                    && currentTimeMillis.getAsLong() - start < Timeouts.READ_IMAGE_TIMEOUT
                    && stream.getDataBuffer().hasFailedResponse()) {
                log.info("Retrying image read after CAN frame loss at offset " + offset);
                response = executeWhenReady(Integration.TS_READ_COMMAND, packet, message);
            }

            if (!checkResponseCode(response) || response.length != requestSize + 1) {
                if (extractCode(response) == TS_RESPONSE_OUT_OF_RANGE) {
                    RusEfiSignature ecuSig = SignatureHelper.parse(signature);
                    BundleInfo bundleInfo = BundleUtil.readBundleFullNameNotNull();

                    String ecuDesc = (ecuSig != null)
                        ? String.format("%s (branch=%s, %s-%s-%s, hash=%s)",
                            ecuSig.getBundleTarget(), ecuSig.getBranch(),
                            ecuSig.getYear(), ecuSig.getMonth(), ecuSig.getDay(), ecuSig.getHash())
                        : signature;
                    String bundleDesc = BundleInfo.isUndefined(bundleInfo)
                        ? "unknown"
                        : bundleInfo.getTarget() + " (release=" + bundleInfo.getBranchName() + ")";

                    throw new IllegalStateException(
                        "ECU rejected memory read at offset=" + offset + " size=" + requestSize + ".\n\n" +
                        "Bundle: " + bundleDesc + "\n" +
                        "Connected ECU: " + ecuDesc + "\n\n" +
                        "This usually means the .ini file doesn't match your ECU.\n" +
                        "Download the correct bundle from" + RUSEFI_WIKI_DOWNLOAD_PAGE
                    );
                }
                String code = (response == null || response.length == 0) ? "empty" : "ERROR_CODE=" + getCode(response);
                String info = response == null ? "NO RESPONSE" : (code + " length=" + response.length);
                if (stream instanceof PCanIoStream) {
                    // Reconnect to discard any partial ISO-TP response.
                    log.error(stream + ": image read failed at offset " + offset + ": " + info);
                    stream.close();
                    return ConfigurationImageWithMeta.VOID;
                }
                log.info(stream + ": image read failed at offset " + offset + "; retrying: " + info);
                continue;
            }

            synchronized (publicationLock) {
                if (stream.isClosed()) {
                    return ConfigurationImageWithMeta.VOID;
                }
                // Scanner probes must not touch the console's watchdog or status. [tag:probe_heartbeat_isolation]
                if (linkManager.getNotifyGlobalStatusOnClose()) {
                    HeartBeatListeners.onDataArrived();
                    // Stay LOADING until the complete image passes CRC validation.
                    ConnectionStatusLogic.INSTANCE.markConnected();
                }
            }
            System.arraycopy(response, 1, image.getContent(), offset, requestSize);

            offset += requestSize;
        }

        // Never save or publish a partial image.
        if (offset != image.getSize()) {
            log.error(stream + ": image read timeout: " + offset + "/" + image.getSize() + " bytes");
            return ConfigurationImageWithMeta.VOID;
        }

        Integer controllerCrc = getValidatedCrcFromController(image.getSize());
        if (stream.isClosed()) {
            return ConfigurationImageWithMeta.VOID;
        }
        if (controllerCrc == null) {
            log.error(stream + ": missing or invalid ECU image CRC");
            return ConfigurationImageWithMeta.VOID;
        }
        int imageCrc = IoHelper.getCrc32(image.getContent());
        if (imageCrc != controllerCrc) {
            log.error(String.format("%s: calibration CRC mismatch: image=0x%x controller=0x%x",
                stream, imageCrc, controllerCrc));
            return ConfigurationImageWithMeta.VOID;
        }

        return imageWithMeta;
    }

    /**
     * Read {@code size} bytes starting at {@code offset} within the specified TS protocol
     * page (0 = main settings page).  Returns null on failure.  Issues one or more
     * TS_READ_COMMAND requests chunked by the .ini's blockingFactor.
     */
    @org.jetbrains.annotations.Nullable
    public byte[] readFromPage(int page, int offset, int size) {
        byte[] result = new byte[size];
        int idx = 0;
        int blockingFactor = getBlockingFactor();
        while (idx < size) {
            if (stream.isClosed()) {
                return null;
            }
            int thisRead = Math.min(size - idx, blockingFactor);
            byte[] packet = smartPacketPrefix(page, offset + idx, thisRead);
            byte[] response = executeWhenReady(Integration.TS_READ_COMMAND, packet,
                "readFromPage page=" + page + " offset=" + (offset + idx) + " size=" + thisRead);
            if (!checkResponseCode(response) || response.length != thisRead + 1) {
                log.error("readFromPage failed at page=" + page + " offset=" + (offset + idx)
                    + " response=" + getCode(response));
                return null;
            }
            System.arraycopy(response, 1, result, idx, thisRead);
            idx += thisRead;
        }
        if (offset == 0) {
            // a short read of the page's first settings does not replace the whole page
            lastPageReads.merge(page, result.clone(), (old, read) -> read.length >= old.length ? read : old);
        }
        return result;
    }

    /**
     * The whole page as ECU RAM holds it now, like {@link #readFromPage}. A copy the console already has
     * is used when the ECU's CRC of the page confirms it, which takes one request instead of the transfer:
     * on CAN that is most of the wait. Returns null on failure.
     */
    @org.jetbrains.annotations.Nullable
    public byte[] readCurrentPage(int page, int size) {
        // one block is read as fast as its CRC; the CRC request has a 16-bit size
        if (size > getBlockingFactor() && size <= 0xffff) {
            ConfigurationImage main = page == 0 ? getControllerConfiguration() : null;
            byte[][] copies = {main == null ? null : main.getContent().clone(), lastPageReads.get(page)};
            Integer crc = null;
            for (byte[] copy : copies) {
                if (copy == null || copy.length != size) {
                    continue;
                }
                if (crc == null) {
                    crc = getValidatedCrcFromController(page, size);
                    if (crc == null) {
                        break;
                    }
                }
                if (crc == IoHelper.getCrc32(copy)) {
                    return copy.clone();
                }
            }
        }
        return readFromPage(page, 0, size);
    }

    // A settings save may temporarily reject requests. Only retry an explicit busy reply:
    // a missing or malformed reply does not tell us whether the ECU processed the request.
    private byte[] executeWhenReady(char opcode, byte[] packet, String message) {
        long deadline = currentTimeMillis.getAsLong() + Timeouts.BINARY_IO_TIMEOUT;
        byte[] response;
        do {
            response = executeCommand(opcode, packet, message);
            if (!checkResponseCode(response, (byte) Integration.TS_RESPONSE_OVERRUN) || response.length != 1
                    || currentTimeMillis.getAsLong() >= deadline) {
                return response;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        } while (!stream.isClosed() && currentTimeMillis.getAsLong() < deadline);
        return response;
    }

    public byte @NotNull [] smartPacketPrefix(int offset, int requestSize) {
        return smartPacketPrefix(0, offset, requestSize);
    }

    public byte @NotNull [] smartPacketPrefix(int page, int offset, int requestSize) {
        return smartPacketPrefix2(page, offset, requestSize, isSinglePageController(), getWireByteOrder());
    }

    static byte @NotNull [] smartPacketPrefix2(int page, int offset, int requestSize, boolean isSinglePageController, ByteOrder order) {
        byte[] packet;
        if (isSinglePageController) {
            // older controller, no page index in read command
            // PS: technically we can/shall actually use command syntax as specified by the .ini
            packet = new byte[4];
            ByteRange.packOffsetAndSize(offset, requestSize, packet, order);
        } else {
            packet = new byte[6];
            ByteRange.packPageOffsetAndSize(page, offset, requestSize, packet, order);
        }
        return packet;
    }

    /**
     * Byte order for TS command arguments and page/output data, from the connected .ini's
     * {@code endianness} declaration.  Little-endian (rusEFI) before the ini is loaded.
     */
    public @NotNull ByteOrder getWireByteOrder() {
        if (iniFile == null || iniFile.getMetaInfo() == null) {
            return ByteOrder.LITTLE_ENDIAN;
        }
        ByteOrder order = iniFile.getMetaInfo().getByteOrder();
        // mocked meta info in tests can return null for the default method
        return order == null ? ByteOrder.LITTLE_ENDIAN : order;
    }

    public boolean isSinglePageController() {
        String pageReadCommand = iniFile.getMetaInfo().getPageReadCommand(0);
        return pageReadCommand.length() == 7;
    }

    @NotNull
    private ConfigurationImageWithMeta readFullImageFromController(
        final Arguments arguments,
        final ConfigurationImageMeta meta
    ) {
        Objects.requireNonNull(arguments);
        final ConfigurationImageWithMeta imageWithMeta = readFullImageFromController(meta);
        if (arguments.saveFile && !imageWithMeta.isEmpty()) {
            try {
                saveConfigurationImage(imageWithMeta, iniFile);
            } catch (JAXBException e) {
                log.error("JAXBException", e);
            } catch (final IOException | OrdinalOutOfRangeException e) {
                log.info("Ignoring " + e, e);
            } catch (Exception e) {
                log.error("Unexpected exception:" + e, e);
                throw e;
            }
        }
        return imageWithMeta;
    }

    void saveConfigurationImage(ConfigurationImageWithMeta image, IniFileModel iniFile) throws JAXBException, IOException {
        saveConfigurationImageToFiles(
            image,
            iniFile,
            (ConnectionAndMeta.saveSettingsToFile() ? BinaryProtocolLocalCache.CONFIGURATION_RUSEFI_BINARY : null),
            BinaryProtocolLocalCache.CONFIGURATION_RUSEFI_XML
        );
    }

    private static String getCode(byte[] response) {
        int b = extractCode(response);
        switch (b) {
            case Integration.TS_RESPONSE_OVERRUN:
                return "OVERRUN";
            case TS_RESPONSE_CRC_FAILURE:
                return "CRC_FAILURE";
            case TS_RESPONSE_UNRECOGNIZED_COMMAND:
                return "UNRECOGNIZED_COMMAND";
            case TS_RESPONSE_OUT_OF_RANGE:
                return "OUT_OF_RANGE";
            case TS_RESPONSE_FRAMING_ERROR:
                return "FRAMING_ERROR";
            case TS_RESPONSE_UNDERRUN:
                return "TS_RESPONSE_UNDERRUN";
        }
        return Integer.toString(b);
    }

    private static int extractCode(byte[] response) {
        if (response == null || response.length < 1)
            return -1;
        return response[0] & 0xff;
    }

    public int getCrcFromController(int configSize) {
        Integer crc = getValidatedCrcFromController(configSize);
        return crc == null ? -1 : crc;
    }

    @Nullable
    Integer getValidatedCrcFromController(int configSize) {
        return getValidatedCrcFromController(0, configSize);
    }

    @Nullable
    private Integer getValidatedCrcFromController(int page, int size) {
        byte[] packet = smartPacketPrefix(page, 0, size);
        byte[] response = executeWhenReady(Integration.TS_CRC_CHECK_COMMAND, packet, "get CRC32");

        if (checkResponseCode(response) && response.length == 5) {
            ByteBuffer bb = ByteBuffer.wrap(response, 1, 4);
            // that's unusual - most of the protocol is LITTLE_ENDIAN
            bb.order(ByteOrder.BIG_ENDIAN);
            int crc32FromController = bb.getInt();
            return crc32FromController;
        } else {
            return null;
        }
    }

    public byte[] executeCommand(char opcode, String msg) {
        return executeCommand(opcode, null, msg);
    }

    /**
     * Blocking sending binary packet and waiting for a response
     *
     * @return null in case of IO issues
     */
    public byte[] executeCommand(char opcode, byte[] packet, String msg) {
        return executeCommand(opcode, packet, msg, Timeouts.BINARY_IO_TIMEOUT);
    }

    /**
     * @param timeoutMs how long to wait for the response, overriding the default
     *                  {@link Timeouts#BINARY_IO_TIMEOUT}. Use a larger value for commands
     *                  whose firmware handler blocks for a while before replying.
     */
    public byte[] executeCommand(char opcode, byte[] packet, String msg, int timeoutMs) {
        linkManager.assertCommunicationThread();
        try (OwnerMutationGate.Permit ignored = linkManager.enterBinaryCommandForDispatch(
                null, opcode)) {
            return exchangeCommand(opcode, packet, msg, timeoutMs);
        }
    }

    private byte[] exchangeCommand(char opcode, byte[] packet, String msg, int timeoutMs) {
        if (!isReadOnlyOpcode(opcode) && opcode != TrackedSaveClient.BEGIN && saveClient().hasPending()) {
            refreshSavedTune(saveClient().beforeMutation(saveTransport()));
        }
        byte[] response = doExecute(opcode, packet, msg, timeoutMs);
        if (response != null) {
            // A completed round trip keeps the watchdog from restarting a healthy link
            // during long operations that delay output polling.
            onConsoleLinkDataArrived();
        }
        return response;
    }

    /**
     * Feeds the console reconnect watchdog. Only the console's own link may do this: scanner probes
     * re-read the ECU every few seconds while the console waits to reconnect, and their traffic would
     * keep postponing the reconnect forever. [tag:probe_heartbeat_isolation]
     */
    private void onConsoleLinkDataArrived() {
        if (linkManager.getNotifyGlobalStatusOnClose()) {
            HeartBeatListeners.onDataArrived();
        }
    }

    /**
     * Applies one page-zero tune command using the owner link. A write is acknowledged
     * only after the ECU confirms the expected RAM CRC. A burn uses the normal ECU reply.
     */
    public byte[] executeRemoteTuneCommand(char opcode, byte[] arguments, OwnerMutationGate.Lease lease,
                                         OwnerMutationGate.OperationAuthorization authorization) {
        linkManager.assertCommunicationThread();
        ConfigurationImage expected = getControllerConfiguration();
        if (authorization == null || lease == null || linkManager.getBinaryProtocol() != this
                || expected == null || expected.getSize() > 0xffff || getIniFile() == null || isClosed()) {
            return null;
        }
        boolean burn = opcode == Integration.TS_BURN_COMMAND;
        if (burn) {
            if (!Arrays.equals(arguments, isSinglePageController() ? new byte[0] : new byte[2])) {
                return null;
            }
        } else if (opcode != Integration.TS_CHUNK_WRITE_COMMAND || !applyRemoteChunk(expected, arguments)) {
            return null;
        }

        try (OwnerMutationGate.Permit ignored = linkManager.enterBinaryCommandForDispatch(authorization, opcode)) {
            boolean confirmed = false;
            try {
                byte[] response = exchangeCommand(opcode, arguments, burn ? "remote burn" : "remote write",
                    Timeouts.BINARY_IO_TIMEOUT);
                int code = response != null && response.length == 1 ? extractCode(response) : -1;
                if (code == Integration.TS_RESPONSE_CRC_FAILURE || code == Integration.TS_RESPONSE_FRAMING_ERROR
                        || code == Integration.TS_RESPONSE_OUT_OF_RANGE || code == Integration.TS_RESPONSE_OVERRUN
                        || code == Integration.TS_RESPONSE_UNDERRUN || code == Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND) {
                    // A protocol error is an explicit rejection. Do not retry it here.
                    confirmed = true;
                    return response;
                }
                if (code != (burn ? Integration.TS_RESPONSE_BURN_OK : Integration.TS_RESPONSE_OK)) {
                    return null;
                }
                if (burn) {
                    mainPageBurnPending = false;
                    state.setCachedImage(expected);
                } else {
                    if (!matchesEcuRam(expected)) {
                        return null;
                    }
                    state.setConfigurationImage(expected);
                    mainPageBurnPending = true;
                }
                confirmed = true;
                return response;
            } finally {
                if (!confirmed) {
                    lease.freezeAfterAmbiguousOutcome();
                }
            }
        }
    }

    public boolean matchesEcuRam(ConfigurationImage expected) {
        if (expected.getSize() > 0xffff) {
            return false;
        }
        Integer crc = getValidatedCrcFromController(expected.getSize());
        return crc != null && crc == IoHelper.getCrc32(expected.getContent());
    }

    public void adoptReviewedTune(ConfigurationImage verified) {
        linkManager.assertCommunicationThread();
        state.setConfigurationImage(verified);
        // The owner reviewed RAM. Flash may still contain the previous tune.
        mainPageBurnPending = true;
    }

    private boolean applyRemoteChunk(ConfigurationImage expected, byte[] arguments) {
        boolean singlePage = isSinglePageController();
        int headerSize = singlePage ? 4 : 6;
        if (arguments.length <= headerSize) {
            return false;
        }
        ByteBuffer header = ByteBuffer.wrap(arguments).order(getWireByteOrder());
        if (!singlePage && header.getShort() != 0) {
            return false;
        }
        int offset = Short.toUnsignedInt(header.getShort());
        int count = Short.toUnsignedInt(header.getShort());
        if (count != arguments.length - headerSize || count > getBlockingFactor()
                || offset > expected.getSize() - count) {
            return false;
        }
        System.arraycopy(arguments, headerSize, expected.getContent(), offset, count);
        return true;
    }

    /**
     * Conservative local read-only admission policy. Unknown and side-effecting
     * opcodes require an explicit owner authorization while a lease is active.
     */
    public static boolean isReadOnlyOpcode(char opcode) {
        return opcode == TrackedSaveClient.STATUS || opcode == Integration.TS_HELLO_COMMAND
            || opcode == Integration.TS_GET_FIRMWARE_VERSION
            || opcode == Integration.TS_CRC_CHECK_COMMAND
            || opcode == Integration.TS_CRC32_CHECK_COMMAND
            || opcode == Integration.TS_READ_COMMAND
            || opcode == Integration.TS_READ32_COMMAND
            || opcode == Integration.TS_OUTPUT_COMMAND
            || opcode == Integration.TS_GET_TEXT
            || opcode == Integration.TS_GET_CONFIG_ERROR;
    }

    private byte @Nullable [] doExecute(char opcode, byte[] packet, String msg, int timeoutMs) {
        if (stream.isClosed())
            return null;

        // The CAN transport can mark the link disconnected before throwing its write failure.
        boolean establishedCan = stream instanceof PCanIoStream && linkManager.getNotifyGlobalStatusOnClose()
            && ConnectionStatusLogic.INSTANCE.getValue() == ConnectionStatusValue.CONNECTED;
        byte[] fullRequest = getFullRequest((byte) opcode, packet);

        try {
            dropPending(stream);
            if (Bug3923.obscene)
                log.info("Sending opcode " + opcode + " payload " + packet.length);
            stream.sendPacket(fullRequest);
            return receivePacket(msg, stream, timeoutMs);
        } catch (IOException e) {
            log.error(msg + ": executeCommand failed: " + e);
            stream.close();
            if (establishedCan) {
                linkManager.onCanTransportFailure(this);
            }
            return null;
        }
    }

    @NotNull
    public static byte[] getFullRequest(byte opcode, byte[] packet) {
        byte[] fullRequest;

        if (packet != null) {
            fullRequest = new byte[packet.length + 1];
            System.arraycopy(packet, 0, fullRequest, 1, packet.length);
        } else {
            fullRequest = new byte[1];
        }

        fullRequest[0] = opcode;
        return fullRequest;
    }

    public void close() {
        stream.close();
    }

    public void writeInBlocks(byte[] content, int contentOffset, int ecuOffset, int size) {
        writeInBlocks(content, contentOffset, ecuOffset, size, 0);
    }

    public void writeInBlocks(byte[] content, int contentOffset, int ecuOffset, int size, int page) {
        if (page == SCATTER_PAGE) {
            installedScatterEntries = null;
        }
        int idx = 0;
        int remaining;
        int blockingFactor = getBlockingFactor();

        do {
            remaining = size - idx;
            int thisWrite = Math.min(remaining, blockingFactor);

            writeData(content, contentOffset + idx, ecuOffset + idx, thisWrite, page);

            idx += thisWrite;

            remaining -= thisWrite;
        } while (remaining > 0);
    }

    private void writeData(byte[] content, int contentOffset, int ecuOffset, int size, int page) {
        byte[] packet = WriteCommand.getWritePacket(this, content, contentOffset, ecuOffset, size, page);

        long start = System.currentTimeMillis();
        while (!stream.isClosed() && (System.currentTimeMillis() - start < Timeouts.BINARY_IO_TIMEOUT)) {

            byte[] response = executeCommand(Integration.TS_CHUNK_WRITE_COMMAND, packet, "writeImage");
            if (!checkResponseCode(response) || response.length != 1) {
                if (linkManager.isRemoteSupportOperator()) {
                    break;
                }
                if (response == null) {
                    log.error("writeData: null response Something is wrong, retrying...");
                } else if (response.length == 0) {
                    log.error("writeData: empty response Something is wrong, retrying...");
                } else {
                    log.error("writeData: Something is wrong, retrying... code = " + response[0]);
                }
                continue;
            }
            if (page == 0) {
                // Only an acknowledged main-page write advances our RAM comparison image.
                // The separately cached loaded baseline remains unchanged.
                state.recordPage0Write(content, contentOffset, ecuOffset, size);
                mainPageBurnPending = true;
            } else if (iniFile != null) {
                // Some legacy/test INIs omit page metadata. They cannot use tracked saves.
                if (iniFile.getMetaInfo() != null) {
                    for (int i = 0; i < iniFile.getMetaInfo().getnPages(); i++) {
                        if (iniFile.getMetaInfo().getPageIdentifier(i) != page) continue;
                        int pageSize = iniFile.getMetaInfo().getPageSize(i);
                        SecondaryWrites writes = secondaryWrites.computeIfAbsent(page, key -> new SecondaryWrites(pageSize));
                        System.arraycopy(content, contentOffset, writes.bytes, ecuOffset, size);
                        writes.written.set(ecuOffset, ecuOffset + size);
                        break;
                    }
                }
            }
            return;
        }
        stream.close();
        throw new IllegalStateException("Configuration write failed at page " + page
            + ", ECU offset " + ecuOffset + ", size " + size);
    }

    /** Saves page 0 if it has unsaved writes. Prefers the tracked save, see {@link #savePage}. */
    public void burn() {
        if (stream.isClosed()) {
            throw new IllegalStateException("ECU connection is closed; cannot burn configuration");
        }
        if (!mainPageBurnPending)
            return;
        log.info("Need to burn");

        long start = System.currentTimeMillis();
        while (!stream.isClosed() && (System.currentTimeMillis() - start < Timeouts.BINARY_IO_TIMEOUT)) {
            if (savePage(0)) {
                log.info("BURN OK");
                mainPageBurnPending = false;
                return;
            }
            if (linkManager.isRemoteSupportOperator()) {
                break;
            }
            log.warn("BURN HAS FAILED?! Will retry");
        }
        // Burn did not succeed within the timeout — close the stream so the watchdog
        // can trigger a reconnection rather than leaving the executor permanently blocked.
        log.error("Burn timed out or stream closed, giving up");
        stream.close();
        throw new IllegalStateException("ECU burn failed");
    }

    /**
     * [tag:legacy_burn_vs_tracked_save] The ECU accepts two independent ways to save a page:
     * <ul>
     * <li>Legacy Burn, 'B' ({@link BurnCommand}): what TunerStudio sends. It saves the ECU's current
     * RAM, whoever changed it. The reply means accepted, not written to flash.</li>
     * <li>Tracked save, SAVE_BEGIN_V1 / SAVE_STATUS_V1 ({@link TrackedSaveClient}): used by the
     * console. It names the RAM CRC the client expects, so the ECU rejects a tune the client has
     * not seen, and it reports when the flash write finished.</li>
     * </ul>
     * This method is the only place that chooses between them. Keep BurnCommand free of tracked
     * saves: its callers rely on TunerStudio-compatible behavior, including after the ECU changed
     * its own RAM.
     *
     * @return true if saved (tracked) or accepted (legacy)
     */
    private boolean savePage(int page) {
        return savePage(page, null);
    }

    private boolean savePage(int page, byte @Nullable [] verified) {
        boolean confirmed = tryTrackedSave(page, verified) != null;
        return confirmed || BurnCommand.execute(this, page);
    }

    /** Saves one page unconditionally. Prefers the tracked save, see {@link #savePage}. */
    public boolean burnPage(int pageIdentifier) {
        return burnPage(pageIdentifier, null);
    }

    /**
     * Same, without reading the page again to compute the save CRC. The ECU still rejects the save
     * if its RAM no longer matches.
     *
     * @param verified the page as just read back from the ECU, or null to read it here
     */
    public boolean burnPage(int pageIdentifier, byte @Nullable [] verified) {
        boolean result = savePage(pageIdentifier, verified);
        if (result && pageIdentifier == 0) {
            mainPageBurnPending = false;
        }
        return result;
    }

    public void setConfigurationImage(ConfigurationImage configurationImage) {
        state.setConfigurationImage(configurationImage);
    }

    /**
     * Configuration as it is in the controller to the best of our knowledge
     */
    public ConfigurationImage getControllerConfiguration() {
        return state.getConfigurationImage();
    }

    /**
     * @return the cached baseline image (snapshot taken when the tune was loaded), or null if not set
     */
    @Nullable
    public ConfigurationImage getCachedImage() {
        return state.getCachedImage();
    }

    /**
     * Snapshot the current in-memory image as the new diff baseline.
     */
    public void cacheCurrentImage() {
        ConfigurationImage current = state.getConfigurationImage();
        if (current != null)
            state.setCachedImage(current);
    }

    /**
     * Reset the current in-memory image back to the cached baseline.
     * Does NOT write to the ECU — call burn separately if needed.
     *
     * @return true if a cached image existed and the reset was applied
     */
    public boolean resetToCachedImage() {
        return state.resetToCached();
    }

    /**
     * This method blocks until a confirmation is received or {@link Timeouts#BINARY_IO_TIMEOUT} is reached
     *
     * @return true in case of timeout, false if got proper confirmation
     */
    private boolean sendTextCommand(String text) {
        byte[] command = getTextCommandBytesOnlyText(text);

        long start = System.currentTimeMillis();
        while (!stream.isClosed() && (System.currentTimeMillis() - start < Timeouts.BINARY_IO_TIMEOUT)) {
            byte[] response = executeCommand(Integration.TS_EXECUTE, command, "execute");
            if (!checkResponseCode(response, (byte) Integration.TS_RESPONSE_OK) || response.length != 1) {
                continue;
            }
            return false;
        }
        return true;
    }

    /** Execute inline on the communication thread. An ACK confirms dispatch, not command output. */
    public boolean executeTextCommandOnLinkThread(String text) {
        byte[] response = executeWhenReady(Integration.TS_EXECUTE, getTextCommandBytesOnlyText(text), "execute");
        return checkResponseCode(response) && response.length == 1;
    }

    public static byte[] getTextCommandBytes(String text) {
        byte[] asBytes = text.getBytes();
        byte[] command = new byte[asBytes.length + 1];
        command[0] = Integration.TS_EXECUTE;
        System.arraycopy(asBytes, 0, command, 1, asBytes.length);
        return command;
    }

    public static byte[] getTextCommandBytesOnlyText(String text) {
        return text.getBytes();
    }

    public String requestPendingTextMessages() {
        if (stream.isClosed())
            return null;
        byte[] response = executeCommand(Integration.TS_GET_TEXT, "text");
        if (response == null) {
            log.error("ERROR: TS_GET_TEXT failed");
            return null;
        }
        return new String(response, 1, response.length - 1);
    }

    /**
     * This is a blocking method which would fetch all output channels from the controller.
     *
     * @return true if successful
     */
    public boolean requestOutputChannels() {
        return requestOutputChannels(currentOutputDemand());
    }

    private OutputChannelDemand currentOutputDemand() {
        OutputChannelDemand demand = SensorCentral.getInstance().getOutputChannelDemand();
        if (linkManager.isNeedPullLiveData() && LiveDocsRegistry.INSTANCE.hasVisible()) {
            demand = OutputChannelDemand.full(demand.getGeneration());
        }
        return demand;
    }

    private OutputChannelPollPlan outputPlan(OutputChannelDemand demand) {
        if (cachedPlanIni != iniFile || cachedPlanDemand == null
                || cachedPlanDemand.getGeneration() != demand.getGeneration()
                || cachedPlanDemand.isFull() != demand.isFull()
                || !cachedPlanDemand.getChannels().equals(demand.getChannels())) {
            cachedPlanIni = iniFile;
            cachedPlanDemand = demand;
            cachedOutputPlan = OutputChannelPollPlan.create(iniFile, demand);
            cachedStreamRequestPlan = null;
            cachedStreamRequest = null;
        }
        return cachedOutputPlan;
    }

    OutputChannelPollPlan getOutputChannelPollPlanForTests(OutputChannelDemand demand) {
        return outputPlan(demand);
    }

    /** Accessed only by the communication executor; resolving gauge expressions is unnecessary on every tick. */
    private OutputChannelPollPlan streamPlan(OutputChannelDemand demand) {
        OutputChannelPollPlan plan = outputPlan(demand);
        if (cachedStreamRequestPlan != plan) {
            List<OutputChannelPollPlan.Range> ranges = plan.getRanges();
            cachedStreamRequest = RemoteSupportOutputBatch.dataSize(ranges) <= RemoteSupportOutputBatch.MAX_STREAM_DATA_BYTES
                ? RemoteSupportOutputBatch.encode(ranges) : null;
            cachedStreamRequestPlan = plan;
        }
        return plan;
    }

    private boolean pollingWithStream(OutputChannelDemand demand) {
        OwnerOutputStream owner = ownerOutputStream;
        if (owner != null && System.nanoTime() - owner.lastSuccess < TimeUnit.SECONDS.toNanos(2)) {
            return true; // The timer samples the union of the local and remote views.
        }
        if (linkManager.supportsRemoteStream()) {
            OutputChannelPollPlan plan = streamPlan(demand);
            if (cachedStreamRequest != null) {
                operatorStreamPlan = plan;
                if (linkManager.streamRemoteOutputs(this, cachedStreamRequest,
                        (time, bytes) -> acceptStreamSample(plan, demand, time, bytes))) {
                    return true;
                }
            }
        }
        if (operatorStreamPlan != null) {
            synchronized (publicationLock) {
                operatorStreamPlan = null;
                latestStreamSnapshot = null;
            }
            // Stop on an unsupported plan too. A timed-out subscription remains disabled for this connection.
            linkManager.streamRemoteOutputs(this, null, null);
        }
        return false;
    }

    private void acceptStreamSample(OutputChannelPollPlan plan, OutputChannelDemand demand, long time, byte[] bytes) {
        if (bytes.length != RemoteSupportOutputBatch.dataSize(plan.getRanges())) {
            return;
        }
        byte[] outputs = new byte[iniFile.getMetaInfo().getOchBlockSize() + 1];
        int from = 0;
        for (OutputChannelPollPlan.Range range : plan.getRanges()) {
            System.arraycopy(bytes, from, outputs, range.getOffset() + 1, range.getSize());
            from += range.getSize();
        }
        synchronized (publicationLock) {
            if (operatorStreamPlan != plan || stream.isClosed() || linkManager.getBinaryProtocol() != this
                    || !linkManager.getNeedPullData()) {
                return;
            }
            publishStreamSample(outputs, plan, demand, time);
        }
    }

    /** Caller checks the connection and holds publicationLock, just as for an ordinary poll. */
    private void publishStreamSample(byte[] outputs, OutputChannelPollPlan plan, OutputChannelDemand demand, long time) {
        BitSet valid = new BitSet();
        markRanges(valid, plan.getRanges());
        OutputChannelSnapshot snapshot = new OutputChannelSnapshot(outputs, valid, demand.getChannels(),
            plan.getGeneration(), plan.isFull(), time);
        state.setCurrentOutputs(plan.isFull() ? outputs : null);
        SensorCentral.getInstance().grabSensorValues(snapshot, getIniFile(), getControllerConfiguration());
        latestStreamSnapshot = snapshot;
        outputPollPeriodMillis = normalPollPeriodMillis(plan);
        isGoodOutputChannels = true;
        onConsoleLinkDataArrived();
    }

    private static void markRanges(BitSet valid, List<OutputChannelPollPlan.Range> ranges) {
        for (OutputChannelPollPlan.Range range : ranges) {
            valid.set(range.getOffset(), range.getOffset() + range.getSize());
        }
    }

    private static final class OwnerOutputStream {
        final List<OutputChannelPollPlan.Range> ranges;
        final BiConsumer<Long, byte[]> sink;
        long lastSuccess = System.nanoTime();

        OwnerOutputStream(List<OutputChannelPollPlan.Range> ranges, BiConsumer<Long, byte[]> sink) {
            this.ranges = ranges;
            this.sink = sink;
        }
    }

    /** Registers an output-only view on this ECU instance. Closing a retired registration cannot stop its successor. */
    public AutoCloseable subscribeRemoteOutputs(byte[] request, BiConsumer<Long, byte[]> sink) {
        if (iniFile == null || stream.isClosed() || request == null || sink == null) {
            return null;
        }
        List<OutputChannelPollPlan.Range> ranges = RemoteSupportOutputBatch.decode(request, iniFile.getMetaInfo().getOchBlockSize());
        if (ranges == null || RemoteSupportOutputBatch.dataSize(ranges) > RemoteSupportOutputBatch.MAX_STREAM_DATA_BYTES) {
            return null;
        }
        OwnerOutputStream subscription = new OwnerOutputStream(ranges, sink);
        synchronized (publicationLock) {
            if (stream.isClosed()) {
                return null;
            }
            ownerOutputStream = subscription;
            latestStreamSnapshot = null;
        }
        return () -> {
            synchronized (publicationLock) {
                if (ownerOutputStream == subscription) {
                    ownerOutputStream = null;
                    latestStreamSnapshot = null;
                }
            }
        };
    }

    /** One timer tick, on the owner ECU executor. Each read covers as many requested bytes as fit in one transaction. */
    public boolean pollRemoteStreamIfDue() {
        OwnerOutputStream subscription = ownerOutputStream;
        if (subscription == null || stream.isClosed()) {
            return false;
        }
        int chunk = getBlockingFactor();
        if (chunk <= 0) {
            return false;
        }
        BitSet needed = new BitSet();
        markRanges(needed, subscription.ranges);
        OutputChannelDemand localDemand = currentOutputDemand();
        OutputChannelPollPlan localPlan = linkManager.getNeedPullData() ? streamPlan(localDemand) : null;
        if (localPlan != null) {
            markRanges(needed, localPlan.getRanges());
        }
        int blockSize = iniFile.getMetaInfo().getOchBlockSize();
        byte[] outputs = new byte[blockSize + 1];
        long time = currentTimeMillis.getAsLong();
        for (int start = needed.nextSetBit(0); start >= 0;) {
            int limit = start + Math.min(chunk, blockSize - start);
            int end = needed.previousSetBit(limit - 1) + 1;
            OutputChannelPollPlan.Range span = new OutputChannelPollPlan.Range(start, end - start);
            if (!readOutputRange(span, outputs, start + 1, () -> ownerOutputStream == subscription && !stream.isClosed())) {
                return false;
            }
            start = needed.nextSetBit(end);
        }
        byte[] packed = new byte[RemoteSupportOutputBatch.dataSize(subscription.ranges)];
        int offset = 0;
        for (OutputChannelPollPlan.Range range : subscription.ranges) {
            System.arraycopy(outputs, range.getOffset() + 1, packed, offset, range.getSize());
            offset += range.getSize();
        }
        synchronized (publicationLock) {
            if (ownerOutputStream != subscription || stream.isClosed()) {
                return false;
            }
            subscription.lastSuccess = System.nanoTime();
            if (localPlan != null && linkManager.getNeedPullData()) {
                publishStreamSample(outputs, localPlan, localDemand, time);
            }
        }
        subscription.sink.accept(time, packed);
        return true;
    }

    boolean supportsScatter() {
        if (!(stream instanceof SocketCANIoStream || stream instanceof PCanIoStream)) {
            return false;
        }
        return signature != null && signature.equals(iniFile.getSignature())
            && !isSinglePageController()
            && iniFile.findIniField("highSpeedOffsets").filter(field -> field instanceof ArrayIniField
                && ((ArrayIniField) field).getType() == FieldType.UINT16 && field.getPageIndex() == SCATTER_PAGE
                && field.getOffset() == 0 && field.getSize() == Short.BYTES * Integration.TS_SCATTER_OFFSETS_COUNT)
                .isPresent();
    }

    private EnumIniField freshScatterFlag() {
        String name = "supportsFreshScatter";
        IniField field = iniFile.getAllOutputChannels().get(name);
        if (!(field instanceof EnumIniField) || !name.equals(field.getName())) {
            return null;
        }
        EnumIniField bit = (EnumIniField) field;
        if (!bit.isSingleBitFlag()) {
            return null;
        }
        int blockSize = iniFile.getMetaInfo().getOchBlockSize();
        return bit.getOffset() >= 0 && bit.getOffset() <= blockSize - bit.getSize() ? bit : null;
    }

    static boolean isFreshScatterEnabled(byte[] outputs, EnumIniField bit, ByteOrder order) {
        if (outputs.length < bit.getSize()) {
            return false;
        }
        int packed = (int) bit.getType().readRawValue(ByteBuffer.wrap(outputs).order(order));
        return (packed & (1 << bit.getBitPosition())) != 0;
    }

    private boolean hasFreshScatter() {
        if (scatterSupported != null) {
            return scatterSupported;
        }
        // Older firmware can expose the table and even acknowledge '9' without refreshing its data.
        EnumIniField bit = supportsScatter() ? freshScatterFlag() : null;
        if (bit == null) {
            scatterSupported = false;
            return false;
        }
        freshScatterProbeAttempts++;
        byte[] outputs = new byte[bit.getSize()];
        if (!readOutputRange(new OutputChannelPollPlan.Range(bit.getOffset(), bit.getSize()), outputs, 0, () -> true)) {
            if (freshScatterProbeAttempts == MAX_FRESH_SCATTER_PROBES) {
                scatterSupported = false;
            }
            return false;
        }
        scatterSupported = isFreshScatterEnabled(outputs, bit, getWireByteOrder());
        return scatterSupported;
    }

    private enum ScatterResult { PACKED, USE_RANGES, TRANSPORT_FAILURE }

    private ScatterResult readScatter(OutputChannelPollPlan plan, byte[] buffer, BitSet valid) {
        List<OutputChannelPollPlan.Range> entries = plan.getScatterEntries();
        if (entries.isEmpty() || linkManager.isRemoteSupportOperator()
                || currentTimeMillis.getAsLong() < scatterRetryAfterMillis) {
            return ScatterResult.USE_RANGES;
        }
        int size = entries.stream().mapToInt(OutputChannelPollPlan.Range::getSize).sum();
        if (size > getBlockingFactor() || !hasFreshScatter()) {
            return ScatterResult.USE_RANGES;
        }
        try {
            if (!entries.equals(installedScatterEntries)) {
                installedScatterEntries = null;
                byte[] table = plan.scatterTable(getWireByteOrder());
                for (int offset = 0; offset < table.length;) {
                    int count = Math.min(getBlockingFactor(), table.length - offset);
                    byte[] packet = WriteCommand.getWritePacket(this, table, offset, offset, count, SCATTER_PAGE);
                    byte[] ack = executeCommand(Integration.TS_CHUNK_WRITE_COMMAND, packet, "configure scatter");
                    if (!isOutputReply(ack, 0)) {
                        return scatterFailed(ack);
                    }
                    offset += count;
                }
                installedScatterEntries = entries;
            }
            byte[] response = executeCommand(Integration.TS_GET_SCATTERED_GET_COMMAND, "scatter outputs");
            if (!isOutputReply(response, size)) {
                return scatterFailed(response);
            }
            int source = 1;
            for (OutputChannelPollPlan.Range entry : entries) {
                int offset = entry.getOffset();
                System.arraycopy(response, source, buffer, 1 + offset, entry.getSize());
                valid.set(offset, offset + entry.getSize());
                source += entry.getSize();
            }
            return ScatterResult.PACKED;
        } catch (OwnerMutationGate.MutationBlockedException blocked) {
            // An owner lease can start while the poll is queued. Range reads remain available.
            return ScatterResult.USE_RANGES;
        }
    }

    private ScatterResult scatterFailed(byte[] response) {
        // A missing reply says nothing about scatter support. End this poll and
        // retry the same layout next time. An unacknowledged table stays uninstalled.
        if (response == null || stream.isClosed()) {
            return ScatterResult.TRANSPORT_FAILURE;
        }
        installedScatterEntries = null;
        if (response.length == 1
                && Byte.toUnsignedInt(response[0]) == Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND) {
            scatterSupported = false;
            log.warn("ECU rejected scatter command, using output range reads for this connection");
        }
        // During a flash write the ECU may serve range reads from RAM while rejecting scatter.
        scatterRetryAfterMillis = currentTimeMillis.getAsLong() + 1000;
        return ScatterResult.USE_RANGES;
    }

    boolean requestOutputChannels(OutputChannelDemand demand) {
        return requestOutputChannels(demand, null);
    }

    private boolean requestOutputChannels(OutputChannelDemand demand, @Nullable DataListener batchText) {
        if (stream.isClosed())
            return false;

        OutputChannelPollPlan plan = outputPlan(demand);
        if (plan.isFull() && !demand.isFull() && !demand.getChannels().isEmpty()
                && demand.getGeneration() != lastOutputFallbackGeneration) {
            lastOutputFallbackGeneration = demand.getGeneration();
            log.warn("Falling back to full output polling for unresolved demand " + demand.getChannels());
        }
        int ochBlockSize = iniFile.getMetaInfo().getOchBlockSize();
        byte[] batch = linkManager.canBatchRemoteOutputs() && !remoteOutputBatchTimedOut
            ? RemoteSupportOutputBatch.encode(plan.getRanges()) : null;
        if (batch == null && linkManager.isRemoteSupportOperator() && !plan.isFull()) {
            // Each range requires a relay round trip per chunk. A full poll can be cheaper on that link.
            plan = plan.withFewerRequests(ochBlockSize, getBlockingFactor());
        }
        // TODO: Get rid of the +1.  This adds a byte at the front to tack a fake TS response code on the front
        //  of the reassembled packet.
        byte[] reassemblyBuffer = new byte[ochBlockSize + 1];
        reassemblyBuffer[0] = Integration.TS_RESPONSE_OK;
        BitSet validBytes = new BitSet(ochBlockSize);

        ScatterResult scatter = batch == null && !saveClient().isWaiting()
            ? readScatter(plan, reassemblyBuffer, validBytes) : ScatterResult.USE_RANGES;
        if (scatter == ScatterResult.TRANSPORT_FAILURE) {
            return false;
        }
        boolean readPacked = scatter == ScatterResult.PACKED;
        if (readPacked) {
            markOutputPollPacked();
        }
        outputPollPeriodMillis = readPacked ? Timeouts.SCATTER_OUTPUT_CHANNEL_PULL_PERIOD : normalPollPeriodMillis(plan);
        if (batch != null) {
            int outputSize = RemoteSupportOutputBatch.dataSize(plan.getRanges());
            byte[] packed = batchText == null ? requestRemoteOutputBatch(RemoteSupportOutputBatch.COMMAND, batch)
                : requestRemoteOutputsWithText(batch, outputSize, batchText);
            if (packed != null && packed.length == 1
                    && packed[0] == (byte) Integration.TS_RESPONSE_UNDERRUN) {
                remoteOutputBatchTimedOut = true;
            }
            if (!isOutputReply(packed, outputSize)) {
                if (batchText != null) {
                    remoteOutputTextBatchFailed = true;
                }
                return false;
            }
            int packedOffset = 1;
            for (OutputChannelPollPlan.Range range : plan.getRanges()) {
                System.arraycopy(packed, packedOffset, reassemblyBuffer, range.getOffset() + 1, range.getSize());
                packedOffset += range.getSize();
            }
            markRanges(validBytes, plan.getRanges());
        } else if (!readPacked) {
            for (OutputChannelPollPlan.Range range : plan.getRanges()) {
                if (!readOutputRange(range, reassemblyBuffer, range.getOffset() + 1, () -> true)) {
                    return false;
                }
            }
            markRanges(validBytes, plan.getRanges());
        }

        OutputChannelSnapshot snapshot = new OutputChannelSnapshot(
            reassemblyBuffer, validBytes, demand.getChannels(), plan.getGeneration(), plan.isFull());
        // May issue another command. Keep it outside the publication lock, then recheck closure.
        updateConfigError(snapshot, System.nanoTime());
        synchronized (publicationLock) {
            if (stream.isClosed()) {
                return false;
            }
            state.setCurrentOutputs(plan.isFull() ? reassemblyBuffer : null);
            SensorCentral.getInstance().grabSensorValues(snapshot, getIniFile(), getControllerConfiguration());
            return true;
        }
    }

    private byte[] requestRemoteOutputBatch(char command, byte[] batch) {
        return executeCommand(command, batch, "batched output channels",
            RemoteSupportOutputBatch.OWNER_REPLY_TIMEOUT_MS + Timeouts.BINARY_IO_TIMEOUT);
    }

    private byte[] requestRemoteOutputsWithText(byte[] batch, int outputSize, DataListener listener) {
        lastTextPullNanos = System.nanoTime();
        byte[] reply = requestRemoteOutputBatch(RemoteSupportOutputBatch.TEXT_COMMAND, batch);
        if (reply == null || reply.length == 0 || stream.isClosed()) {
            return null;
        }
        if (reply[0] == RemoteSupportOutputBatch.TEXT_ONLY) {
            if (reply.length + outputSize + 1 <= RemoteSupportOutputBatch.MAX_REPLY_BYTES) {
                return null;
            }
            deliverText(listener, new String(reply, 1, reply.length - 1));
            return requestRemoteOutputBatch(RemoteSupportOutputBatch.COMMAND, batch);
        }
        int textStatus = outputSize + 1;
        if (reply.length <= textStatus) {
            return reply; // Outputs only or an ECU error; the caller validates both.
        }
        if (reply[0] != Integration.TS_RESPONSE_OK || reply[textStatus] != Integration.TS_RESPONSE_OK
                || reply.length > RemoteSupportOutputBatch.MAX_REPLY_BYTES) {
            return null;
        }
        deliverText(listener, new String(reply, textStatus + 1, reply.length - textStatus - 1));
        return Arrays.copyOf(reply, textStatus);
    }

    public byte[] readRemoteOutputBatch(byte[] arguments, BooleanSupplier batchActive) {
        return readRemoteOutputBatch(arguments, false, batchActive);
    }

    /** Private support socket only. The ECU receives ordinary output reads and, when due, one text read. */
    public byte[] readRemoteOutputBatch(byte[] arguments, boolean includeText, BooleanSupplier batchActive) {
        List<OutputChannelPollPlan.Range> ranges = RemoteSupportOutputBatch.decode(
            arguments, iniFile.getMetaInfo().getOchBlockSize());
        if (ranges == null) {
            return new byte[]{(byte) Integration.TS_RESPONSE_OUT_OF_RANGE};
        }
        byte[] packed = new byte[1 + RemoteSupportOutputBatch.dataSize(ranges)];
        packed[0] = Integration.TS_RESPONSE_OK;
        int offset = 1;
        int blockingFactor = getBlockingFactor();
        for (int i = 0; i < ranges.size();) {
            OutputChannelPollPlan.Range range = ranges.get(i);
            int coalesceEnd = findRemoteOutputCoalesceEnd(ranges, i, blockingFactor);
            if (coalesceEnd == i) {
                if (!readOutputRange(range, packed, offset, batchActive)) {
                    return new byte[]{(byte) Integration.TS_RESPONSE_UNDERRUN};
                }
                offset += range.getSize();
                i++;
                continue;
            }

            int mergedOffset = range.getOffset();
            int mergedEnd = ranges.get(coalesceEnd).getOffset() + ranges.get(coalesceEnd).getSize();
            // Owner-local serial reads have a small overread budget; the operator's WAN batch has its own budget.
            byte[] merged = new byte[mergedEnd - mergedOffset];
            if (!readOutputRange(new OutputChannelPollPlan.Range(mergedOffset, merged.length), merged, 0, batchActive)) {
                return new byte[]{(byte) Integration.TS_RESPONSE_UNDERRUN};
            }
            for (int mergedIndex = i; mergedIndex <= coalesceEnd; mergedIndex++) {
                OutputChannelPollPlan.Range requested = ranges.get(mergedIndex);
                int requestedOffset = requested.getOffset() - mergedOffset;
                System.arraycopy(merged, requestedOffset, packed, offset, requested.getSize());
                offset += requested.getSize();
            }
            i = coalesceEnd + 1;
        }
        if (!batchActive.getAsBoolean()) {
            return new byte[]{(byte) Integration.TS_RESPONSE_UNDERRUN};
        }
        if (!includeText) {
            return packed;
        }
        // GET_TEXT drains the ECU queue. Return a completed read on this socket even if its deadline just elapsed.
        return RemoteSupportOutputBatch.appendText(packed, executeCommand(Integration.TS_GET_TEXT, "batched text"));
    }

    private int findRemoteOutputCoalesceEnd(List<OutputChannelPollPlan.Range> ranges, int start, int blockingFactor) {
        OutputChannelPollPlan.Range first = ranges.get(start);
        if (blockingFactor <= 0 || first.getSize() > blockingFactor) {
            return start;
        }
        int bestEnd = start;
        int mergedEnd = first.getOffset() + first.getSize();
        int totalGap = 0;
        for (int nextIndex = start + 1; nextIndex < ranges.size(); nextIndex++) {
            OutputChannelPollPlan.Range next = ranges.get(nextIndex);
            int gap = next.getOffset() - mergedEnd;
            int nextEnd = next.getOffset() + next.getSize();
            if (gap < 0 || totalGap + gap > REMOTE_OUTPUT_COALESCE_MAX_GAP_BYTES
                    || nextEnd - first.getOffset() > blockingFactor) {
                break;
            }
            totalGap += gap;
            mergedEnd = nextEnd;
            bestEnd = nextIndex;
        }
        return bestEnd;
    }

    private boolean readOutputRange(OutputChannelPollPlan.Range range, byte[] destination, int offset,
                                    BooleanSupplier peerIsOpen) {
        int blockingFactor = getBlockingFactor();
        for (int copied = 0; copied < range.getSize();) {
            if (!peerIsOpen.getAsBoolean()) {
                return false;
            }
            int chunkSize = Math.min(range.getSize() - copied, blockingFactor);
            byte[] request = GetOutputsCommand.createRequest(range.getOffset() + copied, chunkSize, getWireByteOrder());
            byte[] response = executeCommand(Integration.TS_OUTPUT_COMMAND, request, "output channels");
            if (!isOutputReply(response, chunkSize)) {
                return false;
            }
            System.arraycopy(response, 1, destination, offset + copied, chunkSize);
            copied += chunkSize;
        }
        return true;
    }

    private boolean isOutputReply(byte[] response, int size) {
        return !stream.isClosed() && response != null && response.length == size + 1
            && response[0] == Integration.TS_RESPONSE_OK;
    }

    /** Read on the communication thread, before publishing the output snapshot to UI listeners. */
    void updateConfigError(OutputChannelSnapshot snapshot, long nowNanos) {
        Double active = ISensorHolder.tryReadOutputChannel(snapshot, snapshot.getResponse(),
                CONFIG_ERROR_CHANNEL, getIniFile(), CONFIG_ERROR_CHANNEL);
        if (active == null) {
            return; // This selective poll did not include the indicator, or the INI lacks it.
        }
        if (active == 0) {
            configErrorMessage = null;
            configErrorReadScheduled = false;
            return;
        }
        if (configErrorReadScheduled && nowNanos - nextConfigErrorReadNanos < 0) {
            return;
        }
        // Retry unavailable text, and detect a changed error even if the indicator stays set.
        // Limit traffic to one request per second instead of one per gauge refresh.
        configErrorReadScheduled = true;
        nextConfigErrorReadNanos = nowNanos + TimeUnit.SECONDS.toNanos(1);
        byte[] response = executeCommand(Integration.TS_GET_CONFIG_ERROR, "configuration error");
        if (response == null || response.length == 0 || response[0] != Integration.TS_RESPONSE_OK) {
            return;
        }
        int end = 1;
        while (end < response.length && response[end] != 0) {
            end++;
        }
        String message = new String(response, 1, end - 1, StandardCharsets.US_ASCII).trim();
        if (!message.isEmpty()) {
            configErrorMessage = message;
        }
    }

    @Nullable
    public String getConfigErrorMessage() {
        return configErrorMessage;
    }

    public BinaryProtocolState getBinaryProtocolState() {
        return state;
    }
}
