package com.rusefi.ui;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.UiProperties;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.ini.IniFileState;
import com.rusefi.io.CommandQueue;
import com.rusefi.io.LinkManager;
import com.rusefi.io.UpdateOperationCallbacks.FirmwareProgress;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.sensor_logs.SensorLogger;
import com.rusefi.ui.widgets.tune.IndicatorStripSettings;
import com.rusefi.ui.wizard.WizardStepDescriptor;
import com.rusefi.ui.RemoteSupportOperatorSession;
import org.jetbrains.annotations.NotNull;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * key frontend app state singleton
 */
public class UIContext {
    private final LinkManager linkManager;
    private volatile RemoteSupportOperatorSession remoteSupportSession;
    private volatile boolean remoteOperator;
    private volatile String remoteSupportStatus;
    private volatile FirmwareProgress remoteFirmwareProgress;
    private final List<Consumer<String>> remoteSupportStatusListeners = new CopyOnWriteArrayList<>();
    private BinaryProtocol standaloneWizardProtocol;
    private final Set<WizardStepDescriptor> shownStandaloneWizards = new HashSet<>();

    /**
     * On the EDT: skip a prompt already offered on this connection, otherwise record it as offered.
     * Shares prompt state across the splash-to-console handoff. A new protocol connection may
     * offer the prompts again; this never persists a dismissal.
     */
    public boolean shouldSkipStandaloneWizard(WizardStepDescriptor step) {
        if (isRemoteOperator()) {
            return true;
        }
        BinaryProtocol protocol = getBinaryProtocol();
        if (protocol == null) {
            return true;
        }
        if (standaloneWizardProtocol != protocol) {
            standaloneWizardProtocol = protocol;
            shownStandaloneWizards.clear();
        }
        return !shownStandaloneWizards.add(step);
    }

    /** Tests and offline tools: the LinkManager records the board identity into its own private instance. */
    public UIContext() {
        this.linkManager = new LinkManager();
    }

    /**
     * Production consoles: share the process-wide {@code ConnectivityContext} board identity so the
     * target recorded at connect time is visible to offline flashing decisions.
     */
    public UIContext(com.rusefi.core.io.ConnectedEcuTarget connectedEcuTarget) {
        this.linkManager = new LinkManager(connectedEcuTarget);
        if (UiProperties.getRemoteRelayUrl() != null) {
            // Composite reads enable ECU logging and are rejected by the read-only support endpoint.
            this.linkManager.setCompositeLogicEnabled(false);
        }
    }

    public SensorLogger sensorLogger = new SensorLogger(this::getBinaryProtocol);
    /** Makes a Start Data Logging / Stop Logging button for a tab's status strip; set by MainFrame. */
    public Supplier<JComponent> recordButtonFactory = () -> null;

    public IniFileState iniFileState = new IniFileState(this);
    /** Order and hidden chips of the indicator strip, shared by the Gauges and Tuning tabs; ConsoleUI binds it to the saved preferences. */
    public final IndicatorStripSettings indicatorStripSettings = new IndicatorStripSettings(new Node());
    /** [tag:ram_write_mode] Auto or Manual ECU RAM write; ConsoleUI binds it to the saved preferences. */
    public final com.rusefi.ui.widgets.tune.TuneWriteSettings tuneWriteSettings =
        new com.rusefi.ui.widgets.tune.TuneWriteSettings(new Node());
    /** [tag:tune_autosave] Whether an offline tune is auto-saved to its file; ConsoleUI binds it to the saved preferences. */
    public final com.rusefi.ui.widgets.tune.TuneAutosaveSettings tuneAutosaveSettings =
        new com.rusefi.ui.widgets.tune.TuneAutosaveSettings(new Node());
    /** [tag:exit_confirm] Whether closing asks when nothing would be lost; ConsoleUI binds it to the saved preferences. */
    public final com.rusefi.ui.widgets.tune.ExitConfirmSettings exitConfirmSettings =
        new com.rusefi.ui.widgets.tune.ExitConfirmSettings(new Node());
    /**
     * [tag:ram_write_mode] Asks about tune values ECU RAM does not have before {@code proceed} leaves the
     * ECU (disconnect, reconnect, CAN proxy); set by the Tuning tab, which alone holds such values.
     */
    private java.util.function.BiConsumer<String, Runnable> unwrittenChangesGate = (action, proceed) -> proceed.run();

    public void setUnwrittenChangesGate(java.util.function.BiConsumer<String, Runnable> gate) {
        unwrittenChangesGate = gate == null ? (action, proceed) -> proceed.run() : gate;
    }

    /**
     * On the EDT: runs {@code proceed} now, after writing, or after discarding the unwritten values, or
     * not at all when the user cancels.
     *
     * @param action what {@code proceed} does, lower case, for the Write button: "disconnect"
     */
    public void confirmUnwrittenChanges(String action, Runnable proceed) {
        unwrittenChangesGate.accept(action, proceed);
    }

    /** Parts of the window shown or hidden from the View menu; ConsoleUI binds it to the saved preferences. */
    public final ViewSettings viewSettings = new ViewSettings(new Node());
    /** [tag:strip_window] The windows of detached strips, shared by the Gauges and Tuning tabs. */
    public final StripWindows stripWindows = new StripWindows(viewSettings, indicatorStripSettings);
    /** [tag:undo_timeline] Ctrl+Z / Ctrl+Y take back the most recent change, tune or gauge edit. */
    public final UndoTimeline undoTimeline = new UndoTimeline();
    public GaugesPanel.DetachedRepository DetachedRepositoryINSTANCE = new GaugesPanel.DetachedRepository(this);

    /** [tag:offline_tune] The editor owns a local tune, including while a connected ECU awaits reconciliation. */
    private volatile boolean offlineMode;
    private String tuneFilePath;
    private final List<Runnable> tuneFileListeners = new ArrayList<>();

    @NotNull
    public LinkManager getLinkManager() {
        return linkManager;
    }

    // shortcut method considering how often it's needed
    public BinaryProtocol getBinaryProtocol() {
        return linkManager.getBinaryProtocol();
    }

    public CommandQueue getCommandQueue() {
        return linkManager.getCommandQueue();
    }

    /** True only for an explicitly attached support-operator session, never inferred from TCP. */
    public boolean isRemoteOperator() {
        return remoteOperator;
    }

    /**
     * Remote operators may edit only while the relay reports a current owner grant.
     * Local/non-operator consoles are not restricted by this support-session policy.
     */
    public boolean isRemoteTuningAllowed() {
        if (!remoteOperator) {
            return true;
        }
        RemoteSupportOperatorSession session = remoteSupportSession;
        return session != null && session.isTuningAllowed();
    }

    public String getRemoteSupportStatus() {
        return remoteSupportStatus;
    }

    public FirmwareProgress getRemoteFirmwareProgress() {
        return remoteFirmwareProgress;
    }

    public boolean hasRemoteSupportSession() {
        return remoteSupportSession != null;
    }

    public boolean canRequestFirmwareReview() {
        RemoteSupportOperatorSession session = remoteSupportSession;
        return session != null && session.canRequestFirmwareReview();
    }

    public void requestFirmwareReview() {
        RemoteSupportOperatorSession session = remoteSupportSession;
        if (session != null) {
            session.requestFirmwareReview();
        }
    }

    public void addRemoteSupportStatusListener(Consumer<String> listener) {
        remoteSupportStatusListeners.add(listener);
    }

    /** Called before StartupFrame hands the shared context to ConsoleUI. */
    public void attachRemoteOperator(RemoteSupportOperatorSession session) {
        remoteOperator = true;
        remoteSupportSession = session;
        session.setFirmwareProgressListener(progress -> remoteFirmwareProgress = progress);
        session.setEcuTransportListener(connected -> SwingUtilities.invokeLater(() -> {
            if (remoteSupportSession != session) {
                return;
            }
            if (connected) {
                linkManager.reconnectRemoteSupport();
            } else {
                linkManager.disconnect();
            }
        }));
        linkManager.setRemoteSupportOperator(session.getLocalPort(), this::isRemoteTuningAllowed,
            session::supportsOutputBatch, session::canBatchRemoteOutputText);
        linkManager.setRemoteTelemetryTransport(session::supportsTelemetryStream, session::subscribeTelemetry);
        setRemoteSupportStatus("Connecting to the remote ECU…");
    }

    /** Intentional detach or main-window disposal. */
    public void closeRemoteSupportSession() {
        RemoteSupportOperatorSession session = remoteSupportSession;
        if (session != null) {
            session.close();
            remoteSupportSession = null;
        }
        linkManager.disconnect();
        setRemoteSupportStatus("Disconnected from the remote ECU.");
    }

    /** Relay callbacks may arrive from its WebSocket thread. */
    public void setRemoteSupportStatus(String status) {
        remoteSupportStatus = status;
        for (Consumer<String> listener : remoteSupportStatusListeners) {
            listener.accept(status);
        }
    }

    /** A lost owner/relay ends the operator transport; do not let the TCP watchdog reconnect it. */
    public void remoteSupportEnded(String reason) {
        remoteSupportSession = null;
        setRemoteSupportStatus(reason);
        SwingUtilities.invokeLater(linkManager::disconnect);
    }

    private final List<Consumer<Boolean>> offlineModeListeners = new ArrayList<>();

    public boolean isOfflineMode() {
        return offlineMode;
    }

    public void setOfflineMode(boolean offlineMode) {
        this.offlineMode = offlineMode;
        for (Consumer<Boolean> l : offlineModeListeners) l.accept(offlineMode);
    }

    /** The .msq being worked on: last loaded or saved, null once the ECU's own tune was adopted instead. */
    public String getTuneFilePath() {
        return tuneFilePath;
    }

    /**
     * [tag:offline_tune] Also the file an offline session saves to on exit. Shown in the title bar;
     * File > Save Tune writes to it without asking.
     */
    public void setTuneFilePath(String tuneFilePath) {
        this.tuneFilePath = tuneFilePath;
        for (Runnable l : tuneFileListeners) l.run();
    }

    /** Notified (on the calling thread) whenever the current tune file changes. */
    public void addTuneFileListener(Runnable listener) {
        tuneFileListeners.add(listener);
    }

    /** [tag:offline_tune] Notified (on the calling thread) whenever offline mode is toggled. */
    public void addOfflineModeListener(Consumer<Boolean> listener) {
        offlineModeListeners.add(listener);
    }

    /**
     * [tag:offline_tune] Sets the INI model directly for offline editing (no ECU connection).
     */
    public void setIniFileModelForOffline(IniFileModel ini) {
        iniFileState.setIniFileModelForOffline(ini);
    }

    // ---- Config-image change notifications ----

    private final List<Consumer<ConfigurationImage>> configImageListeners = new ArrayList<>();
    private ConfigurationImage currentConfigurationImage;
    private IniFileModel configurationImageIni;
    private Map<Integer, ConfigurationImage> workingSecondaryTunePages = Collections.emptyMap();
    private volatile boolean tuneReviewInProgress;
    private java.util.function.BiConsumer<Integer, ConfigurationImage> secondaryEditListener = (page, before) -> {};
    private Consumer<Integer> secondaryBurnListener = page -> {};
    private final List<Consumer<ConfigurationImage>> tuneBurnListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<ConfigurationImage>> tuneBurnTakenListeners = new CopyOnWriteArrayList<>();
    private Function<Consumer<ConfigurationImage>, Boolean> tuneEditor = edit -> false;

    /** Edits from auxiliary tabs share Tuning's working image, undo history and upload queue. */
    public void setTuneEditor(Function<Consumer<ConfigurationImage>, Boolean> tuneEditor) {
        this.tuneEditor = tuneEditor;
    }

    /** On the EDT; false when a tune cannot currently be edited. */
    public boolean applyTuneEdit(Consumer<ConfigurationImage> edit) {
        return tuneEditor.apply(edit);
    }

    private java.util.function.BiFunction<Consumer<ConfigurationImage>, Object, Boolean> groupedTuneEditor;

    public void setGroupedTuneEditor(java.util.function.BiFunction<Consumer<ConfigurationImage>, Object, Boolean> editor) {
        groupedTuneEditor = editor;
    }

    /**
     * On the EDT: like {@link #applyTuneEdit(Consumer)}, but edits of the same group that follow each other share
     * one undo step ([tag:grouped_tune_edit]).
     */
    public boolean applyTuneEdit(Consumer<ConfigurationImage> edit, Object group) {
        return groupedTuneEditor != null ? groupedTuneEditor.apply(edit, group) : tuneEditor.apply(edit);
    }

    private Consumer<Consumer<String>> tuneBurner = failed -> failed.accept("Tuning is not open.");
    private BooleanSupplier tuneBurnRunning = () -> false;
    private BooleanSupplier tuneTakenIn = () -> true;

    /**
     * [tag:ve_burn] Tuning's Burn, for auxiliary tabs.
     * @param running whether a Burn, Tuning's own included, is not through yet
     * @param takenIn false while the working tune is not the connected ECU's
     */
    public void setTuneBurner(Consumer<Consumer<String>> burner, BooleanSupplier running, BooleanSupplier takenIn) {
        tuneBurner = burner;
        tuneBurnRunning = running;
        tuneTakenIn = takenIn;
    }

    /** [tag:ve_burn] A Burn, Tuning's own included, is not through yet: {@link #burnTune} would be refused. */
    public boolean isTuneBurnRunning() {
        return tuneBurnRunning.getAsBoolean();
    }

    /** [tag:ve_burn] On the EDT: false while Tuning still holds another tune than the connected ECU's; see there. */
    public boolean isTuneTakenIn() {
        return tuneTakenIn.getAsBoolean();
    }

    /**
     * [tag:ve_burn] On the EDT: burns the working tune as Tuning's Burn button does, but the burn packet goes out in
     * any case; the burn listeners hear it once the ECU acknowledged it.
     * @param failed gets the reason, on the EDT, when it cannot be sent or fails; nothing else shows it
     */
    public void burnTune(Consumer<String> failed) {
        tuneBurner.accept(failed);
    }

    public void addConfigImageListener(Consumer<ConfigurationImage> listener) {
        configImageListeners.add(listener);
    }

    /** Call on the Swing EDT when the listener's owning view is closed. */
    public void removeConfigImageListener(Consumer<ConfigurationImage> listener) {
        configImageListeners.remove(listener);
    }

    /** Call on the Swing EDT whenever the working configuration image changes. */
    public void fireConfigImageChanged(ConfigurationImage ci) {
        currentConfigurationImage = ci;
        configurationImageIni = iniFileState.getIniFileModel();
        for (Consumer<ConfigurationImage> l : configImageListeners) l.accept(ci);
    }

    /** On the EDT: use the working tune, including offline edits, before the ECU image. */
    public ConfigurationImage getCurrentConfigurationImage() {
        if (currentConfigurationImage != null && configurationImageIni == iniFileState.getIniFileModel()) {
            return currentConfigurationImage;
        }
        BinaryProtocol protocol = getBinaryProtocol();
        return protocol == null ? null : protocol.getControllerConfiguration();
    }

    /** On the EDT: working images for available secondary tune pages in the current session. */
    public Map<Integer, ConfigurationImage> getWorkingSecondaryTunePages() {
        return workingSecondaryTunePages;
    }

    /** On the EDT: replace secondary page images after staging or adopting a tune. */
    public void setWorkingSecondaryTunePages(Map<Integer, ConfigurationImage> pages) {
        workingSecondaryTunePages = Collections.unmodifiableMap(new HashMap<>(pages));
    }

    public boolean isTuneReviewInProgress() {
        return tuneReviewInProgress;
    }

    public void setTuneReviewInProgress(boolean inProgress) {
        tuneReviewInProgress = inProgress;
    }

    public void setSecondaryTuneListeners(java.util.function.BiConsumer<Integer, ConfigurationImage> edited,
                                          Consumer<Integer> burned) {
        secondaryEditListener = edited;
        secondaryBurnListener = burned;
    }

    public void publishSecondaryTuneEdit(int page, ConfigurationImage before, ConfigurationImage after) {
        Map<Integer, ConfigurationImage> pages = new HashMap<>(workingSecondaryTunePages);
        pages.put(page, after);
        setWorkingSecondaryTunePages(pages);
        secondaryEditListener.accept(page, before);
    }

    public void publishSecondaryTuneBurn(int page) {
        secondaryBurnListener.accept(page);
    }

    /**
     * On the EDT: called with the main-page image after a burn of it that did not fail. Tuning's own burn sends no
     * packet on a connection that took no write: {@link #addTuneBurnTakenListener} leaves that one out.
     */
    public void addTuneBurnListener(Consumer<ConfigurationImage> listener) {
        tuneBurnListeners.add(listener);
    }

    /**
     * [tag:ve_burn] On the EDT, after {@link #addTuneBurnListener}: called with the main-page image only when Tuning
     * knows that the ECU took a burn packet after the last write of that image.
     */
    public void addTuneBurnTakenListener(Consumer<ConfigurationImage> listener) {
        tuneBurnTakenListeners.add(listener);
    }

    public void publishTuneBurn(ConfigurationImage burned) {
        publishTuneBurn(burned, true);
    }

    /** @param taken Tuning knows that the ECU took a burn packet after the last write of this image */
    public void publishTuneBurn(ConfigurationImage burned, boolean taken) {
        for (Consumer<ConfigurationImage> listener : tuneBurnListeners) {
            listener.accept(burned);
        }
        if (taken) {
            for (Consumer<ConfigurationImage> listener : tuneBurnTakenListeners) {
                listener.accept(burned);
            }
        }
    }
}
