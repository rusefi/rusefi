package com.rusefi;

import com.devexperts.logging.FileLogger;
import com.devexperts.logging.Logging;
import com.formdev.flatlaf.FlatClientProperties;
import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ui.basic.EcuFirmwareTab;
import com.rusefi.autodetect.PortDetector;
import com.rusefi.autoupdate.Autoupdate;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.BinaryProtocolLogger;
import com.rusefi.binaryprotocol.ShortcutsHelper;
import com.rusefi.core.MessagesCentral;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.net.ConnectionAndMeta;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.io.CommandQueue;
import com.rusefi.io.LinkManager;
import com.rusefi.io.serial.BaudRateHolder;
import com.rusefi.logview.LogFiles;
import com.rusefi.maintenance.StLinkFlasher;
import com.rusefi.maintenance.jobs.ImportTuneJob;
import com.rusefi.ui.*;
import com.rusefi.ui.basic.SingleAsyncJobExecutor;
import com.rusefi.ui.basic.SoftwareUpdateCoordinator;
import com.rusefi.ui.basic.StatusPanelWithProgressBar;
import com.rusefi.ui.basic.TuneManagementTab;
import com.rusefi.ui.console.MainFrame;
import com.rusefi.ui.console.SavedTab;
import com.rusefi.ui.obd.ObdCodesPane;
import com.rusefi.ui.console.TabbedPanel;
import com.rusefi.ui.console.ToolTabs;
import com.rusefi.ui.engine.EngineSnifferPanel;
import com.rusefi.ui.logview.LogViewerHost;
import com.rusefi.ui.logview.LoggingProfilesEditor;
import com.rusefi.ui.lua.LuaScriptPanel;
import com.rusefi.ui.plugins.ConsoleTabProvider;
import com.rusefi.ui.util.JustOneInstance;
import com.rusefi.ui.widgets.ConnectionStatusIcon;
import com.rusefi.ui.widgets.JoinedButtons;
import com.rusefi.ui.widgets.WandIcon;
import com.rusefi.ui.widgets.tune.AutosaveRecovery;
import com.rusefi.util.RestorePointStore;
import com.rusefi.ui.widgets.tune.IndicatorStripSettings;
import com.rusefi.ui.widgets.StatusPanel;
import com.rusefi.ui.widgets.TextZoom;
import com.rusefi.ui.widgets.tune.CalibrationPanelWorkspace;
import com.rusefi.ui.widgets.tune.PinoutLink;
import com.rusefi.ui.widgets.tune.VeAutotunePane;
import com.rusefi.ui.widgets.tune.SettingsSearchPopup;
import com.rusefi.ui.wizard.WizardCatalog;
import com.rusefi.ui.wizard.WizardContainer;
import com.rusefi.ui.wizard.WizardStep;
import com.rusefi.ui.wizard.WizardStepDescriptor;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import com.rusefi.core.ui.AutoupdateUtil;
import com.rusefi.util.LazyFile;
import com.rusefi.util.LazyFileImpl;
import com.rusefi.util.RestorePointStore;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;


import javax.swing.*;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ChangeListener;
import com.rusefi.ui.InitOnFirstPaintPanel;
import com.rusefi.ui.llm.LLMTab;
import java.nio.file.Paths;
import com.rusefi.ui.basic.LoadTuneHelper;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

import static com.devexperts.logging.Logging.getLogging;
import static com.rusefi.StartupFrame.setFrameIcon;
import static com.rusefi.core.preferences.storage.PersistentConfiguration.getConfig;
import static com.rusefi.ui.basic.UiHelper.commonUiStartup;
import static com.rusefi.ui.util.UiUtils.createOnTopParent;

/**
 * Main frame of rusEFI updater app
 *
 * @see StartupFrame
 */
public class ConsoleUI {
    private static final Logging log = getLogging(ConsoleUI.class);
    private static final String WIKI_URL = "https://wiki.rusefi.com/rusEFI-logs-folder";
    private static final String AUTO_LAUNCH_WIZARD = "auto_launch_wizard";
    private static final ForwardedLogRequests FORWARDED_LOGS = new ForwardedLogRequests();

    protected static final String PORT_KEY = "port";
    protected static final String SPEED_KEY = "speed";
    public static final String TITLE = "rusEFI";
    public static EngineSnifferPanel engineSnifferPanel;

    private final TabbedPanel tabbedPane;
    private final String port;

    private LLMTab llmTab;

    public final UIContext uiContext;
    private final ConnectivityContext connectivityContext;

    public ConnectivityContext getConnectivityContext() {
        return connectivityContext;
    }

    /**
     * We can listen to tab activation event if we so desire
     */
    private final Map<Component, ActionListener> tabSelectedListeners = new HashMap<>();
    private GaugesPanel gaugesPanel;
    private LogViewerHost logViewer;
    private TuningPane tuningPane;
    /** Set up with the Tuning tab; until then (and in log viewer mode) the tab bar's search box is hidden. */
    private final JTextField settingsSearchBox = SettingsSearchPopup.createSearchBox();
    private Component gaugesTab;
    private Component tuningTab;
    private Component veAutotuneTab;
    private JComponent messagesTab;
    private JComponent luaTab;
    private SensorCentral.FullOutputLease unclassifiedTabLease;
    private boolean nonTabContentActive;
    private Runnable buildTuningWorkspace = () -> { };

    /** On the EDT: null means the current Tuning workspace is safe to grant to a remote editor. */
    public String remoteTuningBlockReason() {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("Remote tuning state must be checked on the EDT.");
        }
        BinaryProtocol protocol = uiContext.getBinaryProtocol();
        if (uiContext.getLinkManager().needsRemoteTuneReview()) {
            return "Review the current ECU tune before sharing it again.";
        }
        if (tuningPane == null) {
            buildTuningWorkspace.run();
        }
        return tuningPane == null ? "Wait for the tune to finish loading, then try again."
            : tuningPane.remoteTuningBlockReason(protocol);
    }

    public void refreshRemoteTuneControls() {
        if (tuningPane != null) {
            tuningPane.refreshRemoteTuneControls();
        }
    }

    public boolean hasPendingRemoteTune() {
        return tuningPane != null && tuningPane.hasPendingRemoteTune();
    }

    public void reviewPendingRemoteTune() {
        if (tuningPane != null) {
            tuningPane.reviewPendingRemoteTune();
        }
    }

    /**
     * On the EDT, adopts a verified remote snapshot without echoing it to the ECU or creating undo
     * history. Pass null for {@code burnedBaseline} when the remote session did not burn.
     */
    public boolean adoptRemoteTune(BinaryProtocol protocol, ConfigurationImage workingImage,
                                   ConfigurationImage burnedBaseline, boolean replaceLocalTune,
                                   ConfigurationImage lastMirroredImage) {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("Remote tune adoption must run on the EDT.");
        }
        return tuningPane != null && tuningPane.adoptRemoteTune(protocol, workingImage, burnedBaseline, replaceLocalTune,
            lastMirroredImage);
    }

    public ConsoleUI(String port, SerialPortType serialPortType, ConnectivityContext connectivityContext) {
        this(new UIContext(connectivityContext.getConnectedEcuTarget()), port, serialPortType, false,
            null, null, null, null, connectivityContext, idleUpdateCoordinator());
    }

    public ConsoleUI(UIContext uiContext, String port, SerialPortType serialPortType, boolean alreadyConnected, ConnectivityContext connectivityContext) {
        this(uiContext, port, serialPortType, alreadyConnected, null, null, null, null,
            connectivityContext, idleUpdateCoordinator());
    }

    /**
     * Reuses the already-visible, maximized {@code reuseFrame} handed off from {@link StartupFrame}
     * instead of opening a second window (#9715).
     */
    public ConsoleUI(UIContext uiContext, String port, SerialPortType serialPortType, boolean alreadyConnected, JFrame reuseFrame, ConnectivityContext connectivityContext) {
        this(uiContext, port, serialPortType, alreadyConnected, null, null, reuseFrame, null,
            connectivityContext, idleUpdateCoordinator());
    }

    public ConsoleUI(UIContext uiContext, String port, SerialPortType serialPortType, boolean alreadyConnected,
                     JFrame reuseFrame, UnsupportedEcuCardHost unsupportedEcuHost,
                     ConnectivityContext connectivityContext) {
        this(uiContext, port, serialPortType, alreadyConnected, null, null, reuseFrame,
            unsupportedEcuHost, connectivityContext, idleUpdateCoordinator());
    }

    public ConsoleUI(UIContext uiContext, String port, SerialPortType serialPortType, boolean alreadyConnected,
                     JFrame reuseFrame, UnsupportedEcuCardHost unsupportedEcuHost,
                     ConnectivityContext connectivityContext, SoftwareUpdateCoordinator softwareUpdateCoordinator) {
        this(uiContext, port, serialPortType, alreadyConnected, null, null, reuseFrame,
            unsupportedEcuHost, connectivityContext, softwareUpdateCoordinator);
    }

    /**
     * [tag:offline_tune]
     * Constructor for offline mode: opens the console with a pre-loaded tune and INI,
     * without requiring a live ECU connection.
     *
     * @param uiContext      shared UI context
     * @param ini            INI file model resolved from the MSQ signature
     * @param initialImage   ConfigurationImage loaded from the MSQ file
     * @param connectivityContext
     */
    /**
     * [tag:offline_tune] Offline console that reuses the already-visible, maximized splash
     * {@code reuseFrame} instead of opening a second window — same handoff the online path uses (#9715).
     */
    public ConsoleUI(UIContext uiContext, IniFileModel ini, ConfigurationImage initialImage, JFrame reuseFrame, ConnectivityContext connectivityContext) {
        this(uiContext, null, SerialPortType.Unknown, false, ini, initialImage, reuseFrame, null,
            connectivityContext, idleUpdateCoordinator());
    }

    public ConsoleUI(UIContext uiContext, IniFileModel ini, ConfigurationImage initialImage, JFrame reuseFrame,
                     UnsupportedEcuCardHost unsupportedEcuHost, ConnectivityContext connectivityContext) {
        this(uiContext, null, SerialPortType.Unknown, false, ini, initialImage, reuseFrame,
            unsupportedEcuHost, connectivityContext, idleUpdateCoordinator());
    }

    public ConsoleUI(UIContext uiContext, IniFileModel ini, ConfigurationImage initialImage, JFrame reuseFrame,
                     UnsupportedEcuCardHost unsupportedEcuHost, ConnectivityContext connectivityContext,
                     SoftwareUpdateCoordinator softwareUpdateCoordinator) {
        this(uiContext, null, SerialPortType.Unknown, false, ini, initialImage, reuseFrame,
            unsupportedEcuHost, connectivityContext, softwareUpdateCoordinator);
    }

    private static SoftwareUpdateCoordinator idleUpdateCoordinator() {
        return new SoftwareUpdateCoordinator(
            CompletableFuture.completedFuture(Autoupdate.UpdateOutcome.SKIPPED));
    }

    /**
     * A menu action that builds the (lazily-constructed) Tuning pane on first use, then delegates to
     * its real action (#9715). After the build, {@code buildTuning} re-points the menu at the real
     * actions, so this wrapper only ever runs once.
     */
    /**
     * [tag:tune_autosave] The tune open now: the Tuning tab's, unburned changes included, once built; else the ECU's,
     * else the offline tune; null with none.
     */
    static Map<Integer, ConfigurationImage> openTunePages(TuningPane tuning, BinaryProtocol bp,
                                                         ConfigurationImage offlineImage) {
        if (tuning != null) {
            return tuning.openTunePages();
        }
        ConfigurationImage ecu = bp == null ? null : bp.getControllerConfiguration();
        if (ecu != null) {
            return Map.of(0, ecu.clone());
        }
        return offlineImage == null ? null : Map.of(0, offlineImage.clone());
    }

    private static Action lazyTuneAction(String text, Runnable buildTuning, Supplier<Action> realAction) {
        return new AbstractAction(text) {
            @Override
            public void actionPerformed(ActionEvent e) {
                buildTuning.run();
                realAction.get().actionPerformed(e);
            }
        };
    }

    /**
     * The follow-a-renumbered-ECU decision: which port, if any, should the live session repoint to
     * after the board re-enumerated. Empty unless the port we were on has VANISHED (while it is still
     * present the watchdog's same-name restart() owns the reconnect) and the scanner has classified
     * exactly ONE candidate ECU on a different port — with zero or several candidates we cannot know
     * which one is our board, so we stay put rather than hijack a stranger. [tag:better_ux_for_flashing]
     * <p>
     * NB: intentionally NOT gated on ConnectionStatusLogic.isConnected(). After an OpenBLT switch the
     * status can stay stale "connected", which would block recovery forever; if the port we were on is
     * gone, the link is dead regardless of the status flag.
     * <p>
     * Package-private static so ConsoleUiEcuPortToFollowTest can drive it directly.
     */
    /**
     * The ECU is back on the port the console lost, for example after the USB cable was replugged.
     * Reconnect at once instead of waiting up to {@code CONNECTION_RESTART_DELAY} for the
     * {@link com.rusefi.io.ConnectionWatchdog}. Fires once per disappearance: the port must have gone
     * missing first, and the scanner must have identified an ECU on it again (its probe has finished).
     */
    static boolean shouldReconnectReturnedPort(final @Nullable String currentPort,
                                               final boolean currentPortWentMissing,
                                               final Collection<String> commPorts,
                                               final java.util.List<PortResult> ecuPorts,
                                               final boolean autoReconnectPending,
                                               final boolean connected) {
        if (currentPort == null || !currentPortWentMissing || !autoReconnectPending || connected) {
            return false;
        }
        if (LinkManager.isSpecialNotSerial(currentPort) || !commPorts.contains(currentPort)) {
            return false;
        }
        return ecuPorts.stream().anyMatch(p -> currentPort.equals(p.port));
    }

    static Optional<String> ecuPortToFollow(final @Nullable String currentPort,
                                            final Collection<String> commPorts,
                                            final java.util.List<PortResult> ecuPorts,
                                            final boolean disconnectedByUser) {
        if (disconnectedByUser) {
            return Optional.empty();
        }
        if (currentPort == null || commPorts.contains(currentPort)) {
            return Optional.empty();
        }
        if (ecuPorts.size() != 1) {
            return Optional.empty();
        }
        final String newPort = ecuPorts.get(0).port;
        if (newPort.equals(currentPort)) {
            return Optional.empty();
        }
        return Optional.of(newPort);
    }

    private ConsoleUI(UIContext uiContext, String port, SerialPortType serialPortType,
                      boolean alreadyConnected, IniFileModel offlineIni, ConfigurationImage offlineImage,
                      JFrame reuseFrame, UnsupportedEcuCardHost existingUnsupportedEcuHost,
                      ConnectivityContext connectivityContext,
                      SoftwareUpdateCoordinator softwareUpdateCoordinator) {
        this.uiContext = uiContext;
        this.connectivityContext = connectivityContext;
        LinkManager linkManager = uiContext.getLinkManager();
        UnsupportedEcuCardHost unsupportedEcuHost = existingUnsupportedEcuHost != null
            ? existingUnsupportedEcuHost
            : new UnsupportedEcuCardHost(connectivityContext, linkManager);

        boolean isOffline = (offlineIni != null && offlineImage != null);
        if (isOffline) {
            uiContext.setOfflineMode(true);
            uiContext.setIniFileModelForOffline(offlineIni);
        }

        CommandQueue.ERROR_HANDLER = e -> {
            log.error("Connectivity error", e);
            linkManager.restart();
        };

        tabbedPane = new TabbedPanel(uiContext);

        // Pass the tabbed pane so the icon can turn purple when a board is in a DFU/OpenBLT bootloader
        // (DevicePane publishes the "bootloaderMode" client property on it). [tag:better_ux_for_flashing]
        ConnectionStatusIcon connectionStatus = new ConnectionStatusIcon(linkManager, tabbedPane.tabbedPane);
        connectionStatus.setBeforeDisconnect(disconnect -> uiContext.confirmUnwrittenChanges("disconnect", disconnect));

        // [tag:offline_tune] Mirror offline mode onto a tabbedPane client property so the connection
        // status icon (and anything else watching) can surface it, same mechanism as "bootloaderMode".
        tabbedPane.tabbedPane.putClientProperty("offlineMode", uiContext.isOfflineMode() ? Boolean.TRUE : null);
        uiContext.addOfflineModeListener(offline -> SwingUtilities.invokeLater(() ->
                tabbedPane.tabbedPane.putClientProperty("offlineMode", offline ? Boolean.TRUE : null)));
        this.port = port;
        ConnectionStatusLogic.INSTANCE.addListener(isConnected -> {
            if (!isConnected && linkManager.isDisconnectedByUser()) {
                invalidatePort(linkManager.getLastTriedPort());
            }
        });

        // Follow a renumbered ECU across a bootloader round-trip. After a reboot to DFU/OpenBLT *without*
        // flashing, the board can re-enumerate onto a different ttyACMx. ConnectionWatchdog.restart() only
        // retries the original port name (isPortAvailableAgain=false forever), so the live session would
        // never come back. When the scanner has classified exactly one ECU on a new port and the port we
        // were on has vanished, repoint the LinkManager there. [tag:better_ux_for_flashing]
        if (!isOffline && !uiContext.isRemoteOperator()) {
            final AtomicBoolean currentPortWentMissing = new AtomicBoolean();
            connectivityContext.getPortScanner().addListener(currentHardware -> {
                final String currentPort = linkManager.getLastTriedPort();
                final java.util.List<PortResult> ecuPorts = currentHardware.getKnownPorts(
                    CompatibilitySet.of(SerialPortType.Ecu, SerialPortType.EcuWithOpenblt));
                final Set<String> commPorts = LinkManager.getCommPorts();
                if (currentPort != null && !commPorts.contains(currentPort)) {
                    currentPortWentMissing.set(true);
                } else if (ConnectionStatusLogic.INSTANCE.isConnected()) {
                    // the watchdog got there first
                    currentPortWentMissing.set(false);
                }
                final Optional<String> followPort =
                    ecuPortToFollow(currentPort, commPorts, ecuPorts, linkManager.isDisconnectedByUser());
                if (followPort.isPresent()) {
                    final String newPort = followPort.get();
                    log.info("ECU reappeared on " + newPort + " (was " + currentPort + ") — following renumbered port");
                    currentPortWentMissing.set(false);
                    linkManager.execute(() -> linkManager.reconnect(newPort));
                } else if (shouldReconnectReturnedPort(currentPort, currentPortWentMissing.get(), commPorts, ecuPorts,
                        linkManager.isAutoReconnectPending(), ConnectionStatusLogic.INSTANCE.isConnected())) {
                    log.info("ECU is back on " + currentPort + " — reconnecting now instead of waiting for the watchdog");
                    currentPortWentMissing.set(false);
                    linkManager.execute(() -> {
                        // the watchdog may have reconnected while this task waited in the queue
                        if (!ConnectionStatusLogic.INSTANCE.isConnected() && linkManager.isAutoReconnectPending()) {
                            linkManager.restart();
                        }
                    });
                }
            });
        }

        // Wizard container and CardLayout for switching between console and wizard modes
        JPanel rootPanel = new JPanel(new CardLayout());
        JPanel consoleCard = new JPanel(new BorderLayout());
        consoleCard.add(tabbedPane.getContent(), BorderLayout.CENTER);
        rootPanel.add(consoleCard, "console");
        MainFrame mainFrame = new MainFrame(this, tabbedPane, reuseFrame, unsupportedEcuHost,
            softwareUpdateCoordinator);
        // One status strip under every tab, after MainFrame has set the Record button factory.
        Node messagesConfig = getConfig().getRoot().getChild("messages");
        WarningPanel statusStrip = new WarningPanel(messagesConfig, uiContext);
        // The startup content is replaced during handoff; keep ECU INI lookup status in this visible owner.
        StartupFrame.registerConsoleIniProgressHost(mainFrame.getFrame().getFrame(),
            statusStrip::setIniLookupProgress);
        consoleCard.add(statusStrip.getPanel(messagesConfig), BorderLayout.SOUTH);

        WizardContainer wizardContainer = new WizardContainer(uiContext);
        rootPanel.add(wizardContainer, "wizard");

        JPanel rollbackPicker = new JPanel(new BorderLayout());
        rootPanel.add(rollbackPicker, "rollback");

        CardLayout rootCardLayout = (CardLayout) rootPanel.getLayout();

        JButton launchWizardButton = getLaunchWizardButton(mainFrame, rootPanel, wizardContainer, rootCardLayout);
        // Blue only while the connected ECU has unfinished wizard steps (the same check that
        // auto-launches the wizard); a normal button otherwise.
        Runnable refreshLaunchWizardHighlight = () -> setLaunchWizardHighlight(launchWizardButton,
            ConnectionStatusLogic.INSTANCE.getValue() == ConnectionStatusValue.CONNECTED
                && uiContext.getBinaryProtocol() != null
                && uiContext.getBinaryProtocol().getControllerConfiguration() != null
                && wizardContainer.hasIncompleteSteps());
        ConnectionStatusLogic.INSTANCE.addAndFireListener(isConnected ->
            SwingUtilities.invokeLater(refreshLaunchWizardHighlight));

        wizardContainer.setOnWizardExit(() -> {
            rootCardLayout.show(rootPanel, "console");
            setNonTabContentActive(false);
            refreshLaunchWizardHighlight.run();
        });
        wizardContainer.setMessageHandler(mainFrame::showMessageOverlay);
        wizardContainer.setOnDontShowAgain(() -> {
            getConfig().getRoot().setBoolProperty(AUTO_LAUNCH_WIZARD, false);
            getConfig().save();
        });

        // On ECU connect, preserve standalone prompt priority (e.g. empty VIN), then offer the full
        // wizard when one of its ECU-backed progress flags is incomplete.
        ConnectionStatusLogic.INSTANCE.addAndFireListener(isConnected -> {
            if (!isConnected) return;
            SwingUtilities.invokeLater(() -> {
                if (!ConnectionStatusLogic.INSTANCE.isConnected()) return;
                if (uiContext.getBinaryProtocol() == null) return;
                if (uiContext.getBinaryProtocol().getControllerConfiguration() == null) return;
                // Don't stomp on an already-visible wizard
                if (wizardContainer.isShowing()) return;

                if (showStandaloneWizard(uiContext, wizardContainer, () -> {
                    setNonTabContentActive(true);
                    rootCardLayout.show(rootPanel, "wizard");
                })) {
                    return;
                }

                if (UiProperties.isWizardAutoLaunchEnabled()
                    && getConfig().getRoot().getBoolProperty(AUTO_LAUNCH_WIZARD, true)
                    && wizardContainer.hasIncompleteSteps()) {
                    setNonTabContentActive(true);
                    wizardContainer.startWizard(true);
                    rootCardLayout.show(rootPanel, "wizard");
                }
            });
        });

        settingsSearchBox.setVisible(false);
        tabbedPane.setCornerComponent(createCornerPanel(settingsSearchBox, connectionStatus,
            UiProperties.isLaunchWizardEnabled() ? launchWizardButton : null));

        // ---------------

        JFrame frame = mainFrame.getFrame().getFrame();
        setFrameIcon(frame);
        log.info("Console " + UiVersion.CONSOLE_VERSION);

        log.info("Hardware: " + StLinkFlasher.getHardwareKind(connectivityContext.getConnectedEcuTarget()));

        getConfig().getRoot().setProperty(PORT_KEY, port);
        getConfig().getRoot().setProperty(SPEED_KEY, BaudRateHolder.INSTANCE.baudRate);

        if (!alreadyConnected && !isOffline) {
            // todo: this blocking IO operation should NOT be happening on the UI thread
            linkManager.start(port, mainFrame.listener);
        }

        engineSnifferPanel = new EngineSnifferPanel(uiContext, getConfig().getRoot().getChild("digital_sniffer"));
        if (isOffline || !LinkManager.isLogViewerMode(port))
            engineSnifferPanel.setOutpinListener(uiContext.getLinkManager().getEngineState());

        // what is LogViewer? is this all dead?
//        if (LinkManager.isLogViewerMode(port))
//            tabbedPane.addTab("Log Viewer", new LogViewer(uiContext, engineSnifferPanel));

        uiContext.DetachedRepositoryINSTANCE.init(getConfig().getRoot().getChild("detached"));
        uiContext.DetachedRepositoryINSTANCE.load();
        // Heavy tabs (Lua, Tuning) are lazy-built unless they are the user's last-opened tab, which
        // will be shown immediately on startup — in that case build eagerly (#9715).
        SavedTab savedTab = SavedTab.read(getConfig().getRoot());
        // developer tabs opened from the Tools menu instead of always sitting in the tab row
        ToolTabs toolTabs = new ToolTabs(tabbedPane);
        // before the Gauges and Tuning tabs build their indicator strips
        uiContext.indicatorStripSettings.bind(getConfig().getRoot().getChild(IndicatorStripSettings.NODE));
        uiContext.viewSettings.bind(getConfig().getRoot().getChild(ViewSettings.NODE));
        uiContext.tuneWriteSettings.bind(getConfig().getRoot().getChild(
            com.rusefi.ui.widgets.tune.TuneWriteSettings.NODE));
        uiContext.tuneAutosaveSettings.bind(getConfig().getRoot().getChild(
            com.rusefi.ui.widgets.tune.TuneAutosaveSettings.NODE));
        uiContext.exitConfirmSettings.bind(getConfig().getRoot().getChild(
            com.rusefi.ui.widgets.tune.ExitConfirmSettings.NODE));
        if (isOffline || !linkManager.isLogViewer()) {
            gaugesPanel = new GaugesPanel(uiContext, getConfig().getRoot().getChild("gauges"));
            gaugesTab = gaugesPanel.getContent();
            tabbedPane.addTab("Gauges", gaugesTab);

            // record a log, then view it: near the live gauges, after Tuning which is inserted between them
            logViewer = new LogViewerHost(getConfig().getRoot().getChild("log_viewer"));
            mainFrame.setLogViewerHost(logViewer);
            logViewer.setConfigSaver(() -> getConfig().save());
            logViewer.setIniSupplier(() -> uiContext.iniFileState.getIniFileModel());
            // the histogram can bin by a tune table's axes: the working tune, offline edits included
            logViewer.setTuneSupplier(uiContext::getCurrentConfigurationImage);
            // the sidebar lists the logging profiles and can save a list as one
            logViewer.setProfileEditor(id -> LoggingProfilesEditor.showDialog(logViewer, mainFrame.loggingProfiles(),
                    uiContext.iniFileState.getIniFileModel(), id, uiContext));
            logViewer.setLoggingProfiles(mainFrame.loggingProfiles());
            tabbedPane.addTab(LogViewerHost.TITLE, logViewer);
            Consumer<File> openLog = file -> {
                tabbedPane.selectTab(LogViewerHost.TITLE);
                logViewer.open(file);
                raiseFrame(frame);
            };
            mainFrame.setLogViewerActions(openLog, () -> {
                tabbedPane.selectTab(LogViewerHost.TITLE);
                logViewer.chooseAndOpen();
            }, logViewer::recordingStopped);
            setForwardedLogOpener(openLog);

            MessagesPane messagesPane = new MessagesPane(uiContext, getConfig().getRoot().getChild("messages"));
            messagesTab = messagesPane.getContent();
            installTextZoom(messagesTab, "messages", messagesPane.getZoomableText());
            toolTabAdd(toolTabs, MessagesPane.TITLE, messagesTab, messagesPane.getTabSelectedListener());

            int luaIndex = tabbedPane.tabbedPane.getTabCount();
            if (savedTab.is("Lua Scripting", luaIndex)) {
                LuaScriptPanel luaScriptPanel = new LuaScriptPanel(uiContext, getConfig().getRoot().getChild("lua"));
                luaTab = luaScriptPanel.getPanel();
                installTextZoom(luaTab, "lua", luaScriptPanel.getZoomableText());
                tabbedPaneAdd("Lua Scripting", luaTab, luaScriptPanel.getTabSelectedListener());
            } else {
                // Build the (heavy) Lua editor only when its tab is first shown (#9715).
                AtomicReference<LuaScriptPanel> luaScriptPanel = new AtomicReference<>();
                luaTab = new InitOnFirstPaintPanel() {
                    @Override
                    protected JPanel createContent() {
                        LuaScriptPanel lua = new LuaScriptPanel(uiContext, getConfig().getRoot().getChild("lua"));
                        luaScriptPanel.set(lua);
                        installTextZoom(lua.getPanel(), "lua", lua.getZoomableText());
                        return lua.getPanel();
                    }
                }.getContent();
                tabbedPaneAdd("Lua Scripting", luaTab, event -> {
                    LuaScriptPanel lua = luaScriptPanel.get();
                    if (lua != null) {
                        lua.getTabSelectedListener().actionPerformed(event);
                    }
                });
            }
        }

        if (UiProperties.isEngineSnifferEnabled()) {
            toolTabAdd(toolTabs, "Engine Sniffer", engineSnifferPanel.getPanel(), engineSnifferPanel.getTabSelectedListener());
        }
        mainFrame.setToolTabs(toolTabs);



//        tabbedPane.addTab("LE controls", new FlexibleControls().getPanel());

//        tabbedPane.addTab("ADC", new AdcPanel(new BooleanInputsModel()).createAdcPanel());
//        if (tabbedPane.paneSettings.showStimulatorPane && !LinkManager.isSimulationMode && !LinkManager.isLogViewerMode(port)) {
//            // todo: rethink this UI? special command line key to enable it?
//            EcuStimulator stimulator = EcuStimulator.getInstance();
//            tabbedPane.addTab("ECU stimulation", stimulator.getPanel());
//        }
//        tabbedPane.addTab("live map adjustment", new Live3DReport().getControl());
//        tabbedPane.add("Wizards", new Wizard().createPane());

//        if (!linkManager.isLogViewer())
//            tabbedPane.addTab("Settings", tabbedPane.settingsTab.createPane());
        if (isOffline || !linkManager.isLogViewer()) {
/*
console live data tab is broken #8402

            tabbedPane.addTab("Live Data", LiveDataPane.createLazy(uiContext).getContent());
 */
            PinoutPane pinoutPane = new PinoutPane(uiContext);
            PortResult initialPort = null;
            if (port != null) {
                for (PortResult candidate : connectivityContext.getCurrentHardware().getKnownPorts()) {
                    if (port.equals(candidate.port)) {
                        initialPort = candidate;
                        break;
                    }
                }
                if (initialPort == null) {
                    initialPort = new PortResult(port, serialPortType);
                }
            }
            DeviceSessionManager deviceSessionManager = new DeviceSessionManager(connectivityContext, initialPort);
            unsupportedEcuHost.addCompatiblePortListener(deviceSessionManager::setSessionPort);
            java.util.function.Consumer<JComponent> showFullScreenPanel = panel -> {
                rollbackPicker.removeAll();
                rollbackPicker.add(panel, BorderLayout.CENTER);
                setNonTabContentActive(true);
                rootCardLayout.show(rootPanel, "rollback");
            };
            Runnable closeFullScreenPanel = () -> {
                rootCardLayout.show(rootPanel, "console");
                setNonTabContentActive(false);
            };
            Function<JComponent, Runnable> openFullScreenModal = panel -> {
                if (nonTabContentActive) {
                    return null;
                }
                showFullScreenPanel.accept(panel);
                return () -> {
                    // A newer firmware panel or wizard may have displaced this card.
                    if (rollbackPicker.isVisible() && panel.getParent() == rollbackPicker) {
                        closeFullScreenPanel.run();
                    }
                    rollbackPicker.remove(panel);
                };
            };
            mainFrame.setSupportPairingHost(openFullScreenModal);
            StatusPanelWithProgressBar deviceStatusPanel = new StatusPanelWithProgressBar(
                reason -> showFullScreenPanel.accept(new com.rusefi.ui.wizard.FirmwareUpdateBlockedPanel(
                    reason, closeFullScreenPanel)));
            StatusPanel tuneStatusPanel = new StatusPanel(250);
            SingleAsyncJobExecutor consoleJobExecutor = new SingleAsyncJobExecutor(job ->
                job instanceof ImportTuneJob ? tuneStatusPanel : deviceStatusPanel,
                job -> !(job instanceof ImportTuneJob));

            // [tag:offline_tune] Seed the loaded tune image so config-image-driven panes (e.g. PinoutPane's
            // "Tune use" column) have data with no live ECU — the online path gets this from BinaryProtocol.
            if (isOffline && offlineImage != null) {
                uiContext.fireConfigImageChanged(offlineImage);
            }

            // Tuning is heavy (~60ms) and not always the startup tab. Build it on first use — tab
            // shown, File>Load/Save Tune, or Pinout→Tune nav — unless it's the restored tab (#9715).
            // The holder wires the tune menu + navigation the first time the instance is needed.
            final TuningPane[] tuningHolder = {null};
            // [tag:tune_autosave] one for the recovery banner and Discard, so both dismiss alike
            AutosaveRecovery autosaveRecovery = AutosaveRecovery.shared();
            final Runnable buildTuning = () -> {
                if (tuningHolder[0] != null) {
                    return;
                }
                TuningPane tp = new TuningPane(uiContext, offlineImage, getConfig().getRoot().getChild("tuning"));
                tp.setDialogOwner(mainFrame.getFrame().getFrame());
                tp.setTuneReviewHost(openFullScreenModal);
                tuningHolder[0] = tp;
                tuningPane = tp;
                tp.setErrorHandler(mainFrame::showMessageOverlay);
                tp.setFirmwareUpdateInProgress(deviceSessionManager.getState() == SessionState.FLASHING);
                tp.setShowTuningTab(() -> tabbedPane.selectTab("Tuning"));
                tp.setDismissAutosave(autosaveRecovery::dismiss);
                if (isOffline && offlineImage != null) {
                    tp.seedOfflineImage(offlineImage, null);
                }
                mainFrame.setExitRequestHandler((exit, askToClose) ->
                        tp.requestExit(mainFrame, exit,
                            deviceSessionManager.getState() == SessionState.FLASHING, askToClose));
                mainFrame.setTuneActions(tp.getLoadTuneAction(), tp.getSaveTuneAction(), tp.getSaveTuneAsAction());
                mainFrame.setEditActions(tp.createUndoMenuAction(), tp.createRedoMenuAction());
                mainFrame.setRestorePointActions(tp.getCreateRestorePointAction(), tp.getRestorePointsAction());
                if (gaugesPanel != null) {
                    // [tag:tune_undo_keys] while gauges are arranged, Ctrl+Z belongs to the layout
                    GaugesPanel gauges = gaugesPanel;
                    gaugesPanel.setTuneControls(tp.createMirrorTuneControls(() -> !gauges.isArrangingGauges()));
                }
                if (UiProperties.isPinoutEnabled()) {
                    tp.setNavigateToPinout(new PinoutLink() {
                        @Override
                        public void show(String enumValue) {
                            tabbedPane.selectTab("Pinout");
                            pinoutPane.highlightByEnumValue(enumValue);
                        }

                        @Override
                        public JComponent preview(String enumValue) {
                            return pinoutPane.createPreview(enumValue);
                        }
                    });
                }
                updateOutputPollingForSelectedTab();
            };
            buildTuningWorkspace = buildTuning;

            // second, right after Gauges; built here because it needs the Pinout and Device objects
            int tuningIndex = gaugesTab != null ? tabbedPane.tabbedPane.indexOfComponent(gaugesTab) + 1
                : tabbedPane.tabbedPane.getTabCount();
            tuningTab = new InitOnFirstPaintPanel() {
                @Override
                protected JPanel createContent() {
                    buildTuning.run();
                    JPanel wrapper = new JPanel(new BorderLayout());
                    wrapper.add(tuningHolder[0].getContent(), BorderLayout.CENTER);
                    return wrapper;
                }
            }.getContent();
            tabbedPane.insertTab("Tuning", tuningTab, tuningIndex);
            veAutotuneTab = new VeAutotunePane(uiContext,
                getConfig().getRoot().getChild(VeAutotunePane.SETTINGS_NODE), () -> getConfig().save());
            // [tag:restore_points] Set here, not in the pane, so that no test of the tab writes files.
            ((VeAutotunePane) veAutotuneTab).keepCopiesIn(RestorePointStore.shared());
            tabbedPane.insertTab("VE Autotune", veAutotuneTab, tuningIndex + 1);
            // Until Tuning is built, the menu actions build it on first click then delegate; once
            // built, buildTuning re-points the menu at the real actions.
            mainFrame.setTuneActions(
                lazyTuneAction(LoadTuneHelper.LOAD_TUNE_TEXT, buildTuning, () -> tuningHolder[0].getLoadTuneAction()),
                lazyTuneAction(LoadTuneHelper.SAVE_TUNE_TEXT, buildTuning, () -> tuningHolder[0].getSaveTuneAction()),
                lazyTuneAction(LoadTuneHelper.SAVE_TUNE_AS_TEXT, buildTuning, () -> tuningHolder[0].getSaveTuneAsAction()));
            mainFrame.setRestorePointActions(
                lazyTuneAction(LoadTuneHelper.CREATE_RESTORE_POINT_TEXT, buildTuning,
                    () -> tuningHolder[0].getCreateRestorePointAction()),
                lazyTuneAction(LoadTuneHelper.RESTORE_POINTS_TEXT, buildTuning,
                    () -> tuningHolder[0].getRestorePointsAction()));

            // Ctrl+K: search the Tuning pages from any tab and open one floating over it, without
            // switching to Tuning (built in the background when needed).
            JFrame consoleFrame = mainFrame.getFrame().getFrame();
            SettingsSearchPopup.install(consoleFrame, settingsSearchBox, () -> {
                if (deviceSessionManager.getState() == SessionState.FLASHING) {
                    return null;
                }
                buildTuning.run();
                return new SettingsSearchPopup.Source(uiContext.iniFileState.getIniFileModel(),
                    tuningHolder[0].getTuneImage());
            }, (pageKey, fieldKey) -> tuningHolder[0].openSettingsWindow(consoleFrame, pageKey, fieldKey));
            settingsSearchBox.setVisible(true);
            if (gaugesPanel != null) {
                // the Gauges tab's settings menu opens pages the same way
                gaugesPanel.setSettingsPageOpener((pageKey, fieldKey) -> {
                    if (deviceSessionManager.getState() == SessionState.FLASHING) {
                        return;
                    }
                    buildTuning.run();
                    tuningHolder[0].openSettingsWindow(consoleFrame, pageKey, fieldKey);
                });
            }

            // Restore detached calibration windows even when another tab was selected at exit.
            if (getConfig().getRoot().getChild("tuning").getChild(
                    CalibrationPanelWorkspace.CONFIG_KEY).getIntProperty("count", 0) > 0) {
                buildTuning.run();
                tuningHolder[0].restoreDetachedPanels(mainFrame.getFrame().getFrame());
            }

            // [tag:tune_autosave] offer back the changes an earlier session, or a lost connection, left in the
            // car's autosave. Tuning is built only when the user acts on the offer.
            Runnable checkAutosave = () -> {
                if (deviceSessionManager.getState() == SessionState.FLASHING) {
                    return;
                }
                IniFileModel ini = uiContext.iniFileState.getIniFileModel();
                Map<Integer, ConfigurationImage> pages = openTunePages(tuningHolder[0], uiContext.getBinaryProtocol(),
                    isOffline ? offlineImage : null);
                if (ini == null || pages == null) {
                    return;
                }
                new Thread(() -> {
                    Optional<RestorePointStore.AutosaveOffer> offer = autosaveRecovery.find(pages, ini);
                    SwingUtilities.invokeLater(() -> {
                        if (!offer.isPresent()) {
                            mainFrame.hideAutosaveBanner();
                            return;
                        }
                        RestorePointStore.AutosaveOffer found = offer.get();
                        mainFrame.showAutosaveBanner(AutosaveRecovery.title(found, LocalDate.now()),
                            AutosaveRecovery.detail(found), () -> {
                                if (deviceSessionManager.getState() == SessionState.FLASHING) {
                                    return;
                                }
                                buildTuning.run();
                                if (tuningHolder[0].reviewRestorePoint(found.point)) {
                                    mainFrame.hideAutosaveBanner();
                                } else {
                                    mainFrame.showMessageOverlay(
                                        "Wait for the tune operation to finish, then try again.");
                                }
                            }, () -> {
                                buildTuning.run();
                                tuningHolder[0].getRestorePointsAction().actionPerformed(new ActionEvent(
                                    consoleFrame, ActionEvent.ACTION_PERFORMED, LoadTuneHelper.RESTORE_POINTS_TEXT));
                            }, () -> autosaveRecovery.dismiss(found.point));
                    });
                }, "autosave-check").start();
            };
            // the second hop runs after the Tuning tab has taken the ECU's tune on the same event
            ConnectionStatusLogic.INSTANCE.addAndFireListener(connected -> {
                if (connected) {
                    SwingUtilities.invokeLater(() -> SwingUtilities.invokeLater(checkAutosave));
                }
            });
            if (isOffline && offlineImage != null) {
                SwingUtilities.invokeLater(checkAutosave);
            }

            if (UiProperties.isKnockAnalyzerEnabled()) {
                tabbedPane.addTab("Knock Analyzer", new KnockPane(uiContext).getContent());
            }
            SlcanTabController slcanTabs = new SlcanTabController(tabbedPane.tabbedPane, tabbedPane::addTab,
                () -> new SlcanTab(uiContext, mainFrame::showMessageOverlay));
            Runnable refreshSlcanTab = () -> {
                // Use only the current connection, never IniFileState's cached/offline fallback.
                BinaryProtocol bp = uiContext.getBinaryProtocol();
                IniFileModel connectedIni = !uiContext.isOfflineMode()
                    && ConnectionStatusLogic.INSTANCE.getValue() == ConnectionStatusValue.CONNECTED
                    && bp != null ? bp.getIniFileNullable() : null;
                slcanTabs.update(connectedIni, UiProperties.isSlcanSnifferEnabled());
            };
            ConnectionStatusLogic.INSTANCE.addAndFireListener(connected ->
                SwingUtilities.invokeLater(refreshSlcanTab));
            uiContext.addOfflineModeListener(offline -> SwingUtilities.invokeLater(refreshSlcanTab));
            if (UiProperties.isPinoutEnabled()) {
                tabbedPane.addTab("Pinout", pinoutPane.getContent());
            }

            final TuneManagementTab tuneManagementTab;
            if (TuneManagementTab.getTunesManifestUrl() != null) {
                tuneManagementTab = new TuneManagementTab(
                    connectivityContext,
                    uiContext,
                    consoleJobExecutor,
                    tuneStatusPanel,
                    () -> tabbedPane.selectTab("Manage Tunes")
                );
                tabbedPane.addTab("Manage Tunes", tuneManagementTab.getContent());
            } else {
                tuneManagementTab = null;
            }

            // Single-session device manager [tag:better_ux_for_flashing]: the scanner is kept alive for the whole console
            // lifetime so this one instance can hook / remove / re-connect / DFU / OpenBLT the board.
            if (!uiContext.isRemoteOperator()) {
                DevicePane devicePane = new DevicePane(
                    uiContext, connectivityContext, deviceSessionManager, tabbedPane.tabbedPane,
                    consoleJobExecutor, deviceStatusPanel,
                    showFullScreenPanel, closeFullScreenPanel);
                tabbedPane.addTab(EcuFirmwareTab.TITLE, devicePane.getContent());
                mainFrame.setCheckedFirmwareListener(devicePane::setCheckedFirmware);
                if (devicePane.getContent() instanceof JComponent) {
                    installTextZoom((JComponent) devicePane.getContent(), "device", deviceStatusPanel.getLogTextArea());
                }
                mainFrame.setUpdateEcuAction(() -> {
                    tabbedPane.selectTab(EcuFirmwareTab.TITLE);
                    devicePane.triggerAutoUpdate();
                });
                mainFrame.setRemoteFirmwareUpdateAction((ecu, progress) -> {
                    tabbedPane.selectTab(EcuFirmwareTab.TITLE);
                    return devicePane.startRemoteFirmwareUpdate(ecu, progress);
                });
            }

            if (!isOffline && UiProperties.isObdCodesEnabled()) {
                // the last built-in tab, so a tab index saved by older consoles still finds its tab (SavedTab)
                tabbedPane.addTab(ObdCodesPane.TITLE, new ObdCodesPane().getContent());
            }

            addCustomTabs();

            AtomicReference<AvailableHardware> tuneHardware = new AtomicReference<>();
            deviceSessionManager.addListener((state, hardware) -> SwingUtilities.invokeLater(() -> {
                boolean flashing = state == SessionState.FLASHING;
                mainFrame.setFirmwareUpdateInProgress(flashing);
                launchWizardButton.setEnabled(!flashing);
                if (tuningHolder[0] != null) {
                    tuningHolder[0].setFirmwareUpdateInProgress(flashing);
                }
                if (tuneManagementTab != null) {
                    AvailableHardware effectiveHardware = connectivityContext.getCurrentHardware();
                    if (tuneHardware.getAndSet(effectiveHardware) != effectiveHardware) {
                        tuneManagementTab.onHardwareUpdated(effectiveHardware);
                    }
                }
            }));

            // Pinout ↔ Tune bidirectional navigation
            pinoutPane.setNavigateToTune((dialogKey, fieldKey) -> {
                if (deviceSessionManager.getState() == SessionState.FLASHING) {
                    return;
                }
                buildTuning.run();
                tabbedPane.selectTab("Tuning");
                tuningHolder[0].navigateToField(dialogKey, fieldKey);
            });
            // Auxiliary tabs edit Tuning's working image, including changes still waiting for upload.
            uiContext.setTuneEditor(edit -> {
                if (deviceSessionManager.getState() == SessionState.FLASHING) {
                    return false;
                }
                buildTuning.run();
                return tuningHolder[0].applyEdit(edit);
            });
            uiContext.setGroupedTuneEditor((edit, group) -> {
                if (deviceSessionManager.getState() == SessionState.FLASHING) {
                    return false;
                }
                buildTuning.run();
                return tuningHolder[0].applyEdit(edit, group);
            });
            // [tag:ve_burn] The Burn of an auxiliary tab is Tuning's own.
            uiContext.setTuneBurner(failed -> {
                if (deviceSessionManager.getState() == SessionState.FLASHING) {
                    failed.accept("A firmware update is running.");
                    return;
                }
                buildTuning.run();
                tuningHolder[0].burnToEcu(failed);
            }, () -> tuningHolder[0] != null && tuningHolder[0].isBurnInProgress(),
                // Not built yet, it takes the connected ECU's tune as it is built.
                () -> tuningHolder[0] == null || tuningHolder[0].holdsConnectedTune());
            pinoutPane.setTuneEditor(uiContext::applyTuneEdit);

            // Build eagerly if Tuning was the user's last-opened tab (shown immediately on startup).
            if (savedTab.is("Tuning", tuningIndex)) {
                buildTuning.run();
            }
        }

        if ((isOffline || !linkManager.isLogViewer()) && false) {
            // todo: fix it & better name?
            tabbedPane.addTab("Logs Manager", tabbedPane.logsManager.getContent());
        }

        if (!isOffline && !linkManager.isLogViewer()) {
            tabbedPane.addTab("AI Troubleshooting", new InitOnFirstPaintPanel() {
                @Override protected JPanel createContent() {
                    llmTab = new LLMTab(Paths.get(
                            System.getProperty("user.home"), ".rusefi", "llm-access"), linkManager);
                    installTextZoom(llmTab.getContent(), "ai", llmTab.getZoomableText());
                    return llmTab.getContent();
                }
            }.getContent());
        }

        MessagesCentral.getInstance().postMessage(ConsoleUI.class, "COMPOSITE_OFF_RPM=" + BinaryProtocolLogger.COMPOSITE_OFF_RPM);

        /*
        https://github.com/rusefi/rusefi/issues/5956
        tabbedPane.addTab("rusEFI Online", new OnlineTab(uiContext).getContent());
*/

        if (isOffline || !LinkManager.isLogViewerMode(port)) {
            // a tool tab that was open and selected at exit opens again
            for (String title : toolTabs.getTitles()) {
                if (savedTab.is(title, -1)) {
                    toolTabs.open(title);
                }
            }
            // the order the user dragged the tabs into
            tabbedPane.enableReordering(getConfig().getRoot());
            tabbedPane.applySavedOrder();
            savedTab.select(tabbedPane.tabbedPane);
        }

        tabbedPane.tabbedPane.addChangeListener(new ChangeListener() {
            @Override
            public void stateChanged(ChangeEvent e) {
                // a tab being dragged to a new place briefly selects a neighbour; it is not a tab switch
                if (e.getSource() instanceof JTabbedPane && !tabbedPane.isReordering()) {
                    JTabbedPane pane = (JTabbedPane) e.getSource();
                    int selectedIndex = pane.getSelectedIndex();
                    System.out.println("Selected paneNo: " + selectedIndex);
                    updateOutputPollingForSelectedTab();
                    ActionListener actionListener = tabSelectedListeners.get(pane.getComponentAt(selectedIndex));
                    if (actionListener != null)
                        actionListener.actionPerformed(null);
                }
            }
        });
        updateOutputPollingForSelectedTab();

        ShortcutsHelper.installConnectAndDisconnect(uiContext, tabbedPane.tabbedPane,
            () -> !Boolean.TRUE.equals(tabbedPane.tabbedPane.getClientProperty("isUpdating"))
                && !unsupportedEcuHost.isBlocking());
        AutoupdateUtil.setAppIcon(mainFrame.getFrame().getFrame());

        unsupportedEcuHost.setNormalContent(mainFrame.wrapContentWithBanners(rootPanel));
        mainFrame.getFrame().getFrame().addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                StartupFrame.unregisterConsoleIniProgressHost(mainFrame.getFrame().getFrame());
                releaseOutputPolling();
            }
        });
        mainFrame.getFrame().showFrame(unsupportedEcuHost.getContent());
    }

    static boolean showStandaloneWizard(UIContext uiContext, WizardContainer wizardContainer, Runnable showWizard) {
        for (WizardStepDescriptor d : WizardCatalog.standaloneAutoLaunch()) {
            if (!d.applicable.test(uiContext)) {
                continue;
            }
            if (d.needsAttention == null || !d.needsAttention.test(uiContext)) {
                continue;
            }
            if (uiContext.shouldSkipStandaloneWizard(d)) {
                continue;
            }
            WizardStep step = d.factory.apply(uiContext);
            wizardContainer.startSingleStep(step);
            showWizard.run();
            return true;
        }
        return false;
    }

    /**
     * Connection badge and Launch Wizard at the right end of the tab row. Its right inset matches
     * the Gauges toolbar (JoinedButtons.ROW_END_INSET), so Launch Wizard's right edge lines up
     * with Edit dashboard's.
     */
    static JPanel createCornerPanel(JComponent settingsSearchBox, Component connectionStatus, JButton launchWizardButton) {
        // GridBagLayout centres the controls vertically in the tab row
        JPanel cornerPanel = new JPanel(new GridBagLayout());
        cornerPanel.setOpaque(false);
        cornerPanel.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, JoinedButtons.ROW_END_INSET));
        // FlatLaf gives the trailing component the free width of the tab row: fill it on the left
        GridBagConstraints filler = new GridBagConstraints();
        filler.weightx = 1;
        cornerPanel.add(Box.createHorizontalGlue(), filler);
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(0, JoinedButtons.ROW_GAP, 0, JoinedButtons.ROW_GAP);
        cornerPanel.add(settingsSearchBox, c);
        c.insets = new Insets(0, 0, 0, 0);
        cornerPanel.add(connectionStatus, c);
        if (launchWizardButton != null) {
            c.insets = new Insets(0, JoinedButtons.ROW_GAP, 0, 0);
            cornerPanel.add(launchWizardButton, c);
        }
        return cornerPanel;
    }

    /**
     * Same shape as the Gauges "Edit dashboard" button: line icon, 36 px tall, as wide as its
     * text [tag:console_theme].
     */
    static JButton newLaunchWizardButton() {
        JButton button = new JButton("Launch Wizard", new WandIcon()) {
            @Override
            public Dimension getPreferredSize() {
                Dimension size = super.getPreferredSize();
                size.height = JoinedButtons.HEIGHT;
                return size;
            }
        };
        button.setIconTextGap(8);
        button.setMargin(new Insets(0, 14, 0, 14));
        return button;
    }

    /** Blue main-action style from the theme files [tag:console_theme] while setup is unfinished. */
    static void setLaunchWizardHighlight(JButton launchWizardButton, boolean wizardIncomplete) {
        launchWizardButton.putClientProperty(FlatClientProperties.STYLE_CLASS, wizardIncomplete ? "primary" : null);
        launchWizardButton.setToolTipText(wizardIncomplete
            ? "Some setup steps are not finished yet"
            : "Step-by-step setup of the connected ECU");
    }

    private @NotNull JButton getLaunchWizardButton(MainFrame mainFrame, JPanel rootPanel,
                                                    WizardContainer wizardContainer, CardLayout rootCardLayout) {
        JButton launchWizardButton = newLaunchWizardButton();
        launchWizardButton.addActionListener(e -> {
            if (ConnectionStatusLogic.INSTANCE.getValue() != ConnectionStatusValue.CONNECTED) {
                mainFrame.showMessageOverlay("Please connect to an ECU before launching the wizard.");
                return;
            }
            setNonTabContentActive(true);
            wizardContainer.startWizard();
            rootCardLayout.show(rootPanel, "wizard");
        });
        return launchWizardButton;
    }

    public String getPort() {
        return port;
    }

    public void invalidatePort(String portToInvalidate) {
        if (portToInvalidate != null) {
            connectivityContext.getPortScanner().invalidatePort(portToInvalidate);
        }
    }

    private void addCustomTabs() {
        String serviceResource = "META-INF/services/" + ConsoleTabProvider.class.getName();
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        if (classLoader == null) {
            classLoader = ConsoleUI.class.getClassLoader();
        }
        try {
            // Enumerate the service-declaration files actually visible on the classpath, so a missing
            // META-INF/services entry is distinguishable from a
            // provider that failed to instantiate.
            java.util.List<URL> serviceFiles = Collections.list(classLoader.getResources(serviceResource));
            log.info("addCustomTabs: found " + serviceFiles.size() + " '" + serviceResource + "' file(s) on classpath: " + serviceFiles);
        } catch (Throwable e) {
            log.error("addCustomTabs: failed to enumerate '" + serviceResource + "' on classpath", e);
        }

        int providerCount = 0;
        try {
            Iterator<ConsoleTabProvider> iterator = ServiceLoader.load(ConsoleTabProvider.class, classLoader).iterator();
            // hasNext()/next() are where ServiceLoader parses the service file and instantiates providers,
            // so a broken provider throws ServiceConfigurationError here rather than at load(). Guard each
            // step so one bad provider does not hide the others.
            while (true) {
                ConsoleTabProvider provider;
                try {
                    if (!iterator.hasNext()) {
                        break;
                    }
                    provider = iterator.next();
                } catch (Throwable e) {
                    log.error("addCustomTabs: ServiceLoader failed to instantiate a ConsoleTabProvider", e);
                    break;
                }
                providerCount++;
                try {
                    log.info("addCustomTabs: adding custom console tab '" + provider.getTitle() + "' from " + provider.getClass().getName());
                    tabbedPane.addTab(provider.getTitle(), provider.createTab(uiContext));
                } catch (Throwable e) {
                    log.error("addCustomTabs: failed to add custom console tab from " + provider.getClass().getName(), e);
                }
            }
        } catch (Throwable e) {
            log.error("addCustomTabs: failed to load custom console tabs", e);
        }
        log.info("addCustomTabs: " + providerCount + " ConsoleTabProvider(s) discovered via ServiceLoader");
    }

    private static void writeReadmeFile() {
        LazyFile file = new LazyFileImpl(FileLogger.DIR + "README.html");
        file.write("<center>" + "<a href='" + WIKI_URL + "'>More info online<br/><img src=https://raw.githubusercontent.com/wiki/rusefi/rusefi/logo.gif></a>");
        try {
            file.close();
        } catch (IOException e) {
            // ignoring this one
        }
    }

    static void startUi(String[] args) throws InterruptedException, InvocationTargetException {
        startUi(args, CompletableFuture.completedFuture(Autoupdate.UpdateOutcome.SKIPPED));
    }

    static void startUi(String[] args, CompletableFuture<Autoupdate.UpdateOutcome> updateOutcome) throws InterruptedException, InvocationTargetException {
        if (ConnectionAndMeta.saveReadmeHtmlToFile()) {
            new Thread(ConsoleUI::writeReadmeFile).start();
        }

        getConfig().load();
        AutotestLogging.suspendLogging = getConfig().getRoot().getBoolProperty(GaugesPanel.DISABLE_LOGS);
        commonUiStartup();
// not very useful?        VersionChecker.start();
        SoftwareUpdateCoordinator softwareUpdateCoordinator = new SoftwareUpdateCoordinator(updateOutcome);
        SwingUtilities.invokeAndWait(() -> awtCode(args, softwareUpdateCoordinator));
    }

    /**
     * Adds a tab with activation listener
     */
    private void tabbedPaneAdd(String title, JComponent component, ActionListener tabSelectedListener) {
        tabSelectedListeners.put(component, tabSelectedListener);
        tabbedPane.addTab(title, component);
    }

    /**
     * Registers a Tools menu tab with its activation listener; the tab is added only when opened
     */
    private void toolTabAdd(ToolTabs toolTabs, String title, JComponent component, ActionListener tabSelectedListener) {
        tabSelectedListeners.put(component, tabSelectedListener);
        toolTabs.register(title, component);
    }

    /** Ctrl+wheel and Ctrl + plus / minus / 0 resize the text of a text-heavy tab; kept per tab. */
    private static void installTextZoom(JComponent tab, String key, JComponent... texts) {
        TextZoom.install(tab, getConfig().getRoot().getChild("text_zoom"), key, texts);
    }

    private void updateOutputPollingForSelectedTab() {
        Component selected = tabbedPane.tabbedPane.getSelectedComponent();
        boolean gaugesActive = !nonTabContentActive && selected != null && selected == gaugesTab;
        boolean tuningActive = !nonTabContentActive && selected != null && selected == tuningTab;
        uiContext.getLinkManager().setRemoteTextViewActive(
            !nonTabContentActive && selected != null && (selected == messagesTab || selected == luaTab));

        if (gaugesPanel != null) {
            gaugesPanel.setActive(gaugesActive);
        }
        if (tuningPane != null) {
            tuningPane.setActive(tuningActive);
        }

        if (!holdsEveryChannel(nonTabContentActive, selected, gaugesTab, tuningTab, veAutotuneTab)) {
            if (unclassifiedTabLease != null) {
                unclassifiedTabLease.close();
                unclassifiedTabLease = null;
            }
        } else if (unclassifiedTabLease == null) {
            unclassifiedTabLease = SensorCentral.getInstance().acquireFullOutput();
        }
    }

    /**
     * The main window asks for every live channel while the tab on screen is not one that subscribes its own:
     * Gauges, Tuning and VE Autotune poll only the channels they show; every other tab, and content that is no tab,
     * gets every channel. Package-private for tests.
     */
    static boolean holdsEveryChannel(boolean nonTabContentActive, @Nullable Component selected,
                                     @Nullable Component gaugesTab, @Nullable Component tuningTab,
                                     @Nullable Component veAutotuneTab) {
        boolean byName = !nonTabContentActive && selected != null
            && (selected == gaugesTab || selected == tuningTab || selected == veAutotuneTab);
        return !byName;
    }

    private void setNonTabContentActive(boolean active) {
        nonTabContentActive = active;
        updateOutputPollingForSelectedTab();
    }

    public void closeAssistant() {
        if (llmTab != null) {
            llmTab.close();
        }
    }

    private void releaseOutputPolling() {
        if (gaugesPanel != null) {
            gaugesPanel.destroy();
        }
        if (tuningPane != null) {
            tuningPane.destroy();
        }
        if (unclassifiedTabLease != null) {
            unclassifiedTabLease.close();
            unclassifiedTabLease = null;
        }
    }

    private static void awtCode(String[] args, SoftwareUpdateCoordinator softwareUpdateCoordinator) {
        File initialLog = logFileArgument(args);
        if (initialLog != null && JustOneInstance.openLogInRunningInstance(initialLog)) {
            System.exit(0);
        }
        if (JustOneInstance.isAlreadyRunning()) {
            int result = JOptionPane.showConfirmDialog(createOnTopParent(), "Looks like another instance is already running. Do you really want to start another instance?",
                TITLE, JOptionPane.YES_NO_OPTION);
            if (result == JOptionPane.NO_OPTION) {
                System.exit(-1);
            }
        }
        JustOneInstance.onStart(file -> {
            if (LogFiles.isSupported(file.getName())) {
                SwingUtilities.invokeLater(() -> FORWARDED_LOGS.submit(file));
            }
        });

        try {
            boolean isPortDefined = initialLog == null && args.length > 0;
            boolean isBaudRateDefined = isPortDefined && args.length > 1;
            if (isBaudRateDefined)
                BaudRateHolder.INSTANCE.baudRate = Integer.parseInt(args[1]);

            String port = null;
            if (isPortDefined)
                port = args[0];

            if (isPortDefined) {
                port = PortDetector.autoDetectSerialIfNeeded(port);
                if (port == null) {
                    isPortDefined = false;
                }
            }

            // The console app's composition root: the only place (besides MassUpdater.main) that
            // touches the production connectivity singleton; everything below receives it as a parameter.
            ConnectivityContext connectivityContext = ProductionConnectivity.CONTEXT;
            if (isPortDefined) {
                new ConsoleUI(new UIContext(connectivityContext.getConnectedEcuTarget()), port,
                    SerialPortType.Unknown, false, null, null, connectivityContext,
                    softwareUpdateCoordinator);
            } else {
                for (String p : LinkManager.getCommPorts())
                    MessagesCentral.getInstance().postMessage(Launcher.class, "Available port: " + p);
                StartupFrame startupFrame = new StartupFrame(connectivityContext,
                    new UIContext(connectivityContext.getConnectedEcuTarget()), softwareUpdateCoordinator, initialLog);
                startupFrame.showUi();
            }

        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    /** A supported log passed by the launcher, or null when the first argument belongs to the port/tool path. */
    static File logFileArgument(String[] args) {
        return args.length > 0 && LogFiles.isSupported(args[0]) ? new File(args[0]) : null;
    }

    static void setForwardedLogOpener(Consumer<File> opener) {
        FORWARDED_LOGS.setOpener(opener);
    }

    static void raiseFrame(JFrame frame) {
        frame.setExtendedState(frame.getExtendedState() & ~Frame.ICONIFIED);
        frame.toFront();
        frame.requestFocus();
    }

    /** Keeps requests that arrive during startup until either startup or the full console has a viewer. */
    static final class ForwardedLogRequests {
        private Consumer<File> opener;
        private File pending;

        void submit(File file) {
            if (opener == null) {
                pending = file;
            } else {
                opener.accept(file);
            }
        }

        void setOpener(Consumer<File> opener) {
            this.opener = opener;
            if (pending != null) {
                File file = pending;
                pending = null;
                opener.accept(file);
            }
        }
    }
}
