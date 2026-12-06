package com.rusefi;

import com.rusefi.core.OsUtil;

import com.devexperts.logging.Logging;
import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.IniLocator;
import com.opensr5.ini.PrimeTunerStudioCache;
import com.rusefi.autoupdate.Autoupdate;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.net.ConnectionAndMeta;
import com.rusefi.core.net.PropertiesHolder;
import com.rusefi.core.preferences.storage.PersistentConfiguration;
import com.rusefi.ts.TsProjectCreator;
import com.rusefi.core.ui.AutoupdateUtil;
import com.rusefi.core.ui.FrameHelper;
import com.rusefi.core.ui.LoadingOverlay;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.LinkManager;
import com.rusefi.maintenance.*;
import com.rusefi.tools.TunerStudioHelper;
import com.rusefi.ui.BasicLogoHelper;
import com.rusefi.ui.LogoHelper;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.RemoteSupportOperatorSession;
import com.rusefi.ui.console.AppearanceMenu;
import com.rusefi.ui.plugins.StartupTabProvider;
import com.rusefi.ui.logview.LogViewerHost;
import com.rusefi.ui.wizard.WizardCatalog;
import com.rusefi.ui.wizard.WizardContainer;
import com.rusefi.ui.wizard.WizardStep;
import com.rusefi.ui.wizard.WizardStepDescriptor;
import com.rusefi.ui.duplicates.ConsoleBundleUtil;
import com.rusefi.ui.util.URLLabel;
import com.rusefi.maintenance.jobs.AsyncJob;
import com.rusefi.maintenance.jobs.DfuAutoJob;
import com.rusefi.maintenance.jobs.ExportTuneJob;
import com.rusefi.maintenance.jobs.ImportTuneJob;
import com.rusefi.maintenance.jobs.OpenBltAutoJob;
import com.rusefi.maintenance.jobs.OpenBltSwitchJob;
import com.rusefi.ui.basic.StartupUpdateActions;
import com.rusefi.ui.basic.SoftwareUpdateCoordinator;
import com.rusefi.ui.basic.FirmwareBranchSwitchController;
import com.rusefi.ui.basic.StartupFirmwareOperationLifecycle;
import com.rusefi.ui.basic.SingleAsyncJobExecutor;
import com.rusefi.ui.basic.StatusPanelWithProgressBar;
import com.rusefi.ui.basic.FirmwareUpdateCard;
import com.rusefi.ui.basic.TuneManagementTab;
import com.rusefi.ui.basic.UpdateFirmwareResult;
import com.rusefi.ui.widgets.StatusPanel;
import com.rusefi.ui.widgets.JoinedButtons;
import com.rusefi.ui.widgets.ToolbarStrip;
import com.rusefi.ui.widgets.ToolButtons;
import com.rusefi.ui.widgets.QuickAssist;
import com.rusefi.ui.widgets.CommandIcon;
import net.miginfocom.swing.MigLayout;
import org.jetbrains.annotations.NotNull;

import com.formdev.flatlaf.FlatClientProperties;
import com.rusefi.ui.startup.Banner;
import com.rusefi.ui.startup.ConnectionHelpSection;
import com.rusefi.ui.startup.ConnectionIllustration;
import com.rusefi.ui.startup.StartupCard;
import com.rusefi.ui.startup.StatusDotIcon;
import com.rusefi.ui.startup.SupportCredentialFont;

import javax.swing.*;
import javax.swing.border.TitledBorder;
import javax.swing.text.AbstractDocument;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.DocumentFilter;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.*;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.net.URI;

import static com.devexperts.logging.Logging.getLogging;
import static com.rusefi.SerialPortType.EcuWithOpenblt;
import static com.rusefi.SerialPortType.OpenBlt;
import static com.rusefi.UiProperties.getRemoteRelayUrl;
import static com.rusefi.core.preferences.storage.PersistentConfiguration.getConfig;
import static com.rusefi.ui.util.UiUtils.*;
import static javax.swing.JOptionPane.YES_NO_OPTION;

/**
 * This frame is used on startup to select the port we would be using
 *
 * @author Andrey Belomutskiy
 * <p/>
 * 2/14/14
 * @see SimulatorHelper
 * @see StLinkFlasher
 * @see ProgramSelector
 */
public class StartupFrame {
    private static final Logging log = getLogging(Launcher.class);

    public static final String ALWAYS_AUTO_PORT = "always_auto_port";
    public static final String AUTO_CLOSE_TS = "auto_close_ts";
    public static final String CHECK_TS_RUNNING = "check_ts_running";
    private static final String STARTUP_TAB_INDEX = "startup_tab_index";
    private static final String NO_PORTS_FOUND = "<html>No ports found!<br>Confirm blue LED is blinking</html>";
    private static final String SOCKET_CAN_WITHOUT_ECU = "CAN connected, but no ECU replied";
    private static final String ATTACH_TO_REMOTE_ECU = "Attach to Remote ECU";
    public static final String SCANNING_PORTS = "Scanning ports";
    private static final String CARD_SCANNING = "scanning";
    private static final String CARD_STARTUP = "startup";
    private static final String CARD_WIZARD = "wizard";
    private static final String CARD_ROLLBACK = "rollback";
    // After this delay with no single-ECU auto-connect in flight, reveal the full connect controls
    // instead of holding on the large scanning animation forever (#9715). Generous enough to cover a
    // typical scan -> auto-connect on a slow machine so the controls never flash before auto-connect.
    private static final int REVEAL_CONTROLS_DELAY_MS = 4000;
    private static final int INI_LOOKUP_INDICATOR_DELAY_MS = 175;
    private static final String SCANNING_FOR_ECU = "Scanning for ECU…";
    private static final String CONSOLE_INI_PROGRESS_CONSUMER =
        StartupFrame.class.getName() + ".consoleIniProgressConsumer";
    private static final String PENDING_INI_PROGRESS = StartupFrame.class.getName() + ".pendingIniProgress";

    private final JFrame frame;
    /**
     * "Device" label and port dropdown. The Connect button and the "Remember last used port" box sit
     * in other rows of the startup card but are shown and hidden together with this panel, as when
     * they all shared it.
     */
    private final JPanel connectPanel = new JPanel(new BorderLayout(0, 6)) {
        @Override
        public void setVisible(boolean visible) {
            super.setVisible(visible);
            if (connectButton != null) {
                connectButton.setVisible(visible);
            }
            if (rememberPortBox != null) {
                rememberPortBox.setVisible(visible);
            }
        }
    };
    // todo: move this line to the connectPanel
    private final PortsComboBox portsComboBox = new PortsComboBox();
    private final JLabel canAdapterStatusLabel = new JLabel("", SwingConstants.CENTER);
    private final JPanel canAdapterStatusPanel = new JPanel(new BorderLayout());
    /** The Connect tab's content: a centred card [tag:console_theme]. */
    private final StartupCard startupCard = new StartupCard();
    /** Visible form of the ALWAYS_AUTO_PORT setting (inverted: ticked = pre-select the last used port). */
    private final JCheckBox rememberPortBox = new JCheckBox("Remember last used port");
    private final ConnectivityContext connectivityContext;
    /**
     * this flag tells us if we are closing the startup frame in order to proceed with console start or if we are
     * closing the application.
     */
    private boolean isProceeding;
    /** Markers for {@link #noPortsMessage}, which replaces them with theme colours [tag:fixed_color] */
    private static final Color STATUS_ERROR = Color.red; // [tag:fixed_color] marker, never painted
    private static final Color STATUS_INFO = Color.darkGray; // [tag:fixed_color] marker, never painted
    // TODO: we should rename this!; now we are showing more than the "no ports connected" message
    // The status logic sets STATUS_ERROR / STATUS_INFO; show those as the theme's readable
    // red and grey, with a status dot in the same colour [tag:console_theme].
    private final JLabel noPortsMessage = new JLabel("", new StatusDotIcon(), SwingConstants.CENTER) {
        @Override
        public void setForeground(Color color) {
            if (STATUS_ERROR.equals(color)) {
                color = StartupCard.themed("Console.Status.disconnected.foreground", new Color(0xb91c1c));
            } else if (STATUS_INFO.equals(color)) {
                color = StartupCard.themed("Console.TitleBar.mutedForeground", new Color(0x586273));
            }
            super.setForeground(color);
        }
    };
    private final JLabel dfuErrorMessage = new JLabel(
        "Failed to check for DFU devices. Try 'Run as Administrator'");
    private boolean hasSeenEcuOrSimulator = false;
    private boolean iniSearchPending;
    private final StatusAnimation status;
    private final JButton connectButton = new JButton("Connect");
    private final JButton attachRemoteButton = new JButton(ATTACH_TO_REMOTE_ECU);
    private final JButton openLogButton = new JButton("Open data log…");
    private ProgramSelector selector;
    private boolean firstTimeAutoConnect = true;

    private final StatusPanelWithProgressBar firmwareStatusPanel = new StatusPanelWithProgressBar(
        reason -> showFullScreenPanel(new com.rusefi.ui.wizard.FirmwareUpdateBlockedPanel(
            reason, this::closeFullScreenPanel)), this::releaseSplashConnection);
    private final StatusPanel tuneStatusPanel = new StatusPanel(250);
    private final SingleAsyncJobExecutor asyncJobExecutor = new SingleAsyncJobExecutor(
        job -> job instanceof ImportTuneJob ? tuneStatusPanel : firmwareStatusPanel);
    private final AtomicReference<Optional<PortResult>> ecuPortToUse = new AtomicReference<>(Optional.empty());
    private StartupUpdateActions startupUpdateActions;
    private JTabbedPane outerTabs;

    private final UIContext uiContext;
    private final File initialLog;
    private final SoftwareUpdateCoordinator softwareUpdateCoordinator;
    private LogViewerHost logViewer;
    private final JPanel rootContent = new JPanel(new CardLayout());
    private UnsupportedEcuCardHost unsupportedEcuHost;
    private final JPanel rollbackPicker = new JPanel(new BorderLayout());
    // Shared status and progress display on the large "scanning" card shown first (#9715).
    private JLabel iniSearchStatusLabel;
    private JPanel iniSearchProgressArea;
    private JProgressBar iniSearchProgressBar;
    private IniLookupProgressDisplay iniLookupProgressDisplay;
    private JPanel startupTabs;
    private JComponent connectStatusRow;
    private String iniLookupIdleStatus = SCANNING_FOR_ECU;
    private Timer revealControlsTimer;
    private boolean controlsRevealed = false;
    private boolean consoleFrameHandoff = false;
    private WizardContainer wizardContainer;
    private PortResult autoConnectedPort;
    private Thread autoConnectThread;
    private long splashConnectAttemptGeneration;
    // [tag:offline_tune] True once an offline-tune console has been opened on the shared uiContext. The
    // splash window is gone but the port scanner stays alive so a plugged-in ECU still auto-connects —
    // and the splash must NOT open a second console when that happens (the offline console transitions
    // itself online).
    private boolean offlineConsoleOpen = false;
    private ConnectionStatusLogic.Listener splashListener;
    // Registered in releaseSplashConnection() for firmware jobs; fires once on post-flash reconnect.
    private ConnectionStatusLogic.Listener postFlashReconnectListener;
    // Saved in releaseSplashConnection() for tune import/export jobs; restored in onLiveConnectionJobFinished().
    private PortResult postLiveConnectionJobPort;

    public StartupFrame(ConnectivityContext connectivityContext, UIContext uiContext,
                        SoftwareUpdateCoordinator softwareUpdateCoordinator) {
        this(connectivityContext, uiContext, softwareUpdateCoordinator, null);
    }

    StartupFrame(ConnectivityContext connectivityContext, UIContext uiContext,
                 SoftwareUpdateCoordinator softwareUpdateCoordinator, File initialLog) {
        this.connectivityContext = connectivityContext;
        this.uiContext = uiContext;
        this.initialLog = initialLog;
        this.softwareUpdateCoordinator = softwareUpdateCoordinator;
        // Firmware-update and tune operations open the serial port themselves via a fresh
        // LinkManager. If our splash auto-connect is holding the same port, they'd deadlock on
        // "Connecting...". Release it only after preparation is accepted and before active work.
        StartupFirmwareOperationLifecycle.registerAboutToStart(asyncJobExecutor,
            this::setStartupFirmwareUpdateInProgress,
            job -> prepareSplashForJob(job, this::releaseSplashConnection));
        asyncJobExecutor.addOnJobInProgressFinishedListener(this::onLiveConnectionJobFinished);
        StartupFirmwareOperationLifecycle.registerReleased(asyncJobExecutor,
            this::setStartupFirmwareUpdateInProgress);
        String title = UiProperties.getDisplayName() + " " + Launcher.CONSOLE_VERSION;
        log.info(title);
        noPortsMessage.setForeground(STATUS_ERROR);
        status = new StatusAnimation(new StatusAnimation.StatusConsumer() {
            @Override
            public void onStatus(String niceStatus) {
                if (!iniSearchPending) {
                    noPortsMessage.setText(niceStatus);
                }
            }
        }, SCANNING_PORTS);

        frame = FrameHelper.createFrame(title).getFrame();
        JMenuBar startupMenuBar = createStartupMenuBar(frame);
        if (UiProperties.isRemoteConnectionEnabled()) {
            JMenu remoteMenu = new JMenu("Remote");
            JMenuItem attachRemote = new JMenuItem(ATTACH_TO_REMOTE_ECU);
            attachRemote.addActionListener(e -> attachToRemoteEcu());
            remoteMenu.add(attachRemote);
            startupMenuBar.add(remoteMenu);
        }
        frame.setJMenuBar(startupMenuBar);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent ev) {
                if (!isFirmwareOperationInProgress()) {
                    frame.setDefaultCloseOperation(logViewer == null || logViewer.confirmExit()
                        ? JFrame.EXIT_ON_CLOSE : JFrame.DO_NOTHING_ON_CLOSE);
                    return;
                }
                int choice = JOptionPane.showConfirmDialog(
                    frame,
                    "A firmware update is still in progress. Exiting now may leave the ECU unfinished. Exit anyway?",
                    "Firmware Update In Progress",
                    JOptionPane.YES_NO_OPTION,
                    JOptionPane.WARNING_MESSAGE
                );
                frame.setDefaultCloseOperation(choice == JOptionPane.YES_OPTION
                    && (logViewer == null || logViewer.confirmExit())
                    ? JFrame.EXIT_ON_CLOSE
                    : JFrame.DO_NOTHING_ON_CLOSE);
            }

            @Override
            public void windowClosed(WindowEvent ev) {
                if (!isProceeding) {
                    if (autoConnectedPort != null) {
                        // Splash owned the connection and we're not handing off — release it.
                        uiContext.getLinkManager().close();
                    }
                    saveTabIndex();
                    getConfig().save();
                    log.info("Configuration saved.");
                }
            }
        });
        new NamedThreadFactory("ecuDef primer").newThread(PrimeTunerStudioCache::primeWithLocalFile).start();
    }

    /** Application-level settings that must remain available before an ECU is connected. */
    static JMenuBar createStartupMenuBar(Component parent) {
        JMenuBar menuBar = new JMenuBar();
        JMenu fileMenu = new JMenu("File");
        fileMenu.add(AppearanceMenu.create(parent));
        menuBar.add(fileMenu);
        return menuBar;
    }

    public void showUi() {
        unsupportedEcuHost = new UnsupportedEcuCardHost(connectivityContext, uiContext.getLinkManager());
        unsupportedEcuHost.addBlockingListener(blocking -> {
            if (blocking && autoConnectedPort != null) {
                firstTimeAutoConnect = true;
                onSplashDisconnected();
            }
            updateConnectButtonState();
        });
        JLabel deviceLabel = new JLabel("Device");
        connectPanel.setOpaque(false);
        connectPanel.add(deviceLabel, BorderLayout.NORTH);
        portsComboBox.getComboPorts().setPreferredSize(new Dimension(StartupCard.CONTENT_WIDTH, 40));
        deviceLabel.setLabelFor(portsComboBox.getComboPorts());
        connectPanel.add(portsComboBox.getComboPorts(), BorderLayout.CENTER);
        canAdapterStatusPanel.setOpaque(false);
        canAdapterStatusPanel.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(
                StartupCard.themed("Console.Banner.info.borderColor", new Color(0xc9dafb))),
            BorderFactory.createEmptyBorder(9, 12, 9, 12)));
        canAdapterStatusLabel.setForeground(
            StartupCard.themed("Console.Banner.info.accent", new Color(0x1d4ed8)));
        canAdapterStatusPanel.add(canAdapterStatusLabel, BorderLayout.CENTER);
        canAdapterStatusPanel.setVisible(false);
        connectPanel.add(canAdapterStatusPanel, BorderLayout.SOUTH);
/*
    make baud rate selection much less visible #9103
        final JComboBox<String> comboSpeeds = createSpeedCombo();
        comboSpeeds.setToolTipText("For 'STMicroelectronics Virtual COM Port' device any speed setting would work the same");
        connectPanel.add(comboSpeeds);
*/
        setToolTip(connectButton, "Connect to real hardware");

        JCheckBoxMenuItem menuItem = new JCheckBoxMenuItem("Always auto-connect port");
        menuItem.setState(PersistentConfiguration.getBoolProperty(ALWAYS_AUTO_PORT));
        menuItem.addActionListener(e -> {
            PersistentConfiguration.setBoolProperty(ALWAYS_AUTO_PORT, menuItem.getState());
            rememberPortBox.setSelected(!menuItem.getState());
        });
        // Same setting as the right-click menu item above. It only decides whether the dropdown
        // pre-selects the last used port; it does not switch auto-connect on or off.
        rememberPortBox.setOpaque(false);
        rememberPortBox.setSelected(!PersistentConfiguration.getBoolProperty(ALWAYS_AUTO_PORT));
        rememberPortBox.setToolTipText("Pre-select the port used last time in the Device list");
        rememberPortBox.addActionListener(e -> {
            boolean alwaysAutoPort = !rememberPortBox.isSelected();
            PersistentConfiguration.setBoolProperty(ALWAYS_AUTO_PORT, alwaysAutoPort);
            menuItem.setState(alwaysAutoPort);
        });

        connectButton.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e) {
                if (!SwingUtilities.isRightMouseButton(e))
                    return;
                JPopupMenu menu = new JPopupMenu();
                menu.add(menuItem);
                menu.show(connectButton, e.getX(), e.getY());
            }
        });

        connectPanel.setVisible(false);

        portsComboBox.getComboPorts().addActionListener(e -> {
            updateConnectButtonState();
            final PortResult selectedPort = (PortResult) portsComboBox.getComboPorts().getSelectedItem();
            if (autoConnectedPort == null || selectedPort == null || selectedPort.port.equals(autoConnectedPort.port)) {
                return;
            }
            if (selectedPort.type != SerialPortType.Ecu && selectedPort.type != EcuWithOpenblt) {
                return;
            }
            if (!asyncJobExecutor.isNotInProgress()) {
                return;
            }
            onSplashDisconnected();
            autoConnect(selectedPort);
        });

        frame.getRootPane().setDefaultButton(connectButton);
        connectButton.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ENTER) {
                    connectButtonAction();
                }
            }
        });

        connectButton.addActionListener(e -> connectButtonAction());

        final Optional<JPanel> newReleaseNotification = newReleaseAnnounce(
            "rusefi_autoupdate.exe",
            "left",
            () -> StartupCard.CONTENT_WIDTH - 60
        );

        List<Component> helpTools = new ArrayList<>();
        if (OsUtil.isWindows()) {
            Component deviceManager = ToolButtons.createShowDeviceManagerButton();
            if (deviceManager instanceof AbstractButton) {
                // the shared button is a bare icon; the card shows it as a regular labelled button
                AbstractButton button = (AbstractButton) deviceManager;
                button.setIcon(null);
                button.setText("Open Device Manager");
                button.setMargin(new Insets(2, 14, 2, 14));
            }
            helpTools.add(deviceManager);
            if (DriverInstall.isFolderExist())
                helpTools.add(DriverInstall.createButton());
            // reachable before an ECU connects, when users most often need remote help
            JButton quickAssist = QuickAssist.createButton(frame);
            quickAssist.setMargin(new Insets(2, 14, 2, 14));
            helpTools.add(quickAssist);
        }
        noPortsMessage.setToolTipText("Check you cables. Check your drivers. Do you want to start simulator maybe?");

        dfuErrorMessage.setForeground(StartupCard.themed("Console.Banner.error.accent", new Color(0xb91c1c)));
        dfuErrorMessage.setVisible(false);

        // After a grace period, warn the user if DFU scanning failed and no ECU was ever seen.
        // This typically means the console needs to be run as Administrator on Windows.
        Timer dfuErrorTimer = new Timer(15_000, e -> {
            if (DfuFlasher.dfuDetectionCommandFailed && !hasSeenEcuOrSimulator) {
                dfuErrorMessage.setVisible(true);
                AutoupdateUtil.trueLayoutAndRepaint(startupCard);
            }
        });
        dfuErrorTimer.setRepeats(false);
        dfuErrorTimer.start();

        selector = new ProgramSelector(connectivityContext, portsComboBox.getComboPorts(),
            this::showFullScreenPanel, this::closeFullScreenPanel);
        selector.setLinkManager(uiContext.getLinkManager());
        selector.setJobExecutor(asyncJobExecutor);

        JButton openTunerStudio = new JButton("Open TunerStudio");
        setToolTip(openTunerStudio, "Launch TunerStudio and close " + UiProperties.getDisplayName() + " so the serial port is released");
        openTunerStudio.addActionListener(e -> {
            if (TunerStudioHelper.launchTunerStudio(frame)) {
                frame.dispatchEvent(new WindowEvent(frame, WindowEvent.WINDOW_CLOSING));
            }
        });

        connectivityContext.getPortScanner().addListener(currentHardware -> SwingUtilities.invokeLater(() -> {
            if (currentHardware == connectivityContext.getCurrentHardware()) {
                ManualIniFilePicker.hardwareUpdated(currentHardware);
            }
            // [tag:better_ux_for_flashing]: after a normal handoff the live console (DeviceSessionManager) owns device state —
            // the scanner stays alive but this splash listener must stop mutating the repurposed splash
            // widgets. The offline-tune path (isProceeding && offlineConsoleOpen) still needs the branch below.
            if (isProceeding && !offlineConsoleOpen) {
                return;
            }
            if (offlineConsoleOpen) {
                // [tag:offline_tune] Splash UI is disposed; keep only the auto-connect path alive so
                // plugging in an ECU transitions the already-open offline console online (see onSplashConnected).
                applyKnownPorts(currentHardware);
                return;
            }
            status.stop();
            // Hide the scanning indicator after the initial scan completes —
            // the scanner runs continuously in the background but the UI shouldn't
            // show "Scanning ports..." on every cycle. Only clear if the current
            // text is the scanning animation, preserving other messages like
            // "Connected to X" or auto-connect failures.
            String currentText = noPortsMessage.getText();
            if (currentText != null && currentText.startsWith(SCANNING_PORTS)) {
                noPortsMessage.setText("");
                noPortsMessage.setVisible(false);
            }
            selector.apply(currentHardware);
            applyKnownPorts(currentHardware);
            if (!hasSeenEcuOrSimulator) {
                boolean ecuOrSimSeen = currentHardware.getKnownPorts().stream()
                    .anyMatch(p -> p.type == SerialPortType.Ecu || p.type == SerialPortType.EcuWithOpenblt);
                if (ecuOrSimSeen) {
                    hasSeenEcuOrSimulator = true;
                }
            }
            // Frame is fixed-maximized (#9715) — reflow the content in place instead of resizing
            // the window on every scan tick, which caused the visible "blinking".
            AutoupdateUtil.trueLayoutAndRepaint(rootContent);
        }));

        /*
        LOG_VIEWER is a bit dead, is not it?
        final JButton buttonLogViewer = new JButton();
        buttonLogViewer.setText("Start " + LinkManager.LOG_VIEWER);
        buttonLogViewer.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                disposeFrameAndProceed();
                new ConsoleUI(LinkManager.LOG_VIEWER);
            }
        });

        miscPanel.add(buttonLogViewer, "wrap");
        miscPanel.add(new HorizontalLine(), "wrap");
*/
        Component simulator = SimulatorHelper.createSimulatorComponent(this, connectivityContext);

        URLLabel proteusWarning = null;
        if (ConsoleBundleUtil.readBundleFullNameNotNull().getTarget().contains("proteus_f7")) {
            String text = "WARNING: Proteus F7";
            URLLabel urlLabel = new URLLabel(text, "https://wiki.rusefi.com/F7-requires-full-erase");
            new Timer(500, new ActionListener() {
                int counter;
                @Override
                public void actionPerformed(ActionEvent e) {
                    // URL color is hard-coded, let's blink isUnderlined attribute as second best option
                    urlLabel.setText(text, counter++ % 2 == 0);
                }
            }).start();
            proteusWarning = urlLabel;
        }

        buildConnectCard(newReleaseNotification, proteusWarning, openTunerStudio, helpTools,
            UiProperties.useSimulator() ? simulator : null);

        // Center the connect card in the maximized window instead of pinning it top-left (#9715);
        // scroll instead of clipping on short screens.
        JPanel connectTabWrapper = new JPanel(new GridBagLayout());
        GridBagConstraints cardPosition = new GridBagConstraints();
        cardPosition.insets = new Insets(32, 16, 32, 16);
        connectTabWrapper.add(startupCard, cardPosition);
        JScrollPane connectTabScroll = new JScrollPane(connectTabWrapper);
        connectTabScroll.setBorder(BorderFactory.createEmptyBorder());
        connectTabScroll.getVerticalScrollBar().setUnitIncrement(16);

        outerTabs = new JTabbedPane() {
            @Override
            public Dimension getPreferredSize() {
                Dimension superPref = super.getPreferredSize();
                Component sel = getSelectedComponent();
                if (sel == null) return superPref;
                int connectTabHeight = Math.max(sel.getPreferredSize().height, startupCard.getPreferredSize().height);
                return new Dimension(superPref.width, 100 + connectTabHeight);
            }
        };
        BinaryProtocol.iniFileProvider.setStatusConsumer(firmwareStatusPanel);
        startupUpdateActions = new StartupUpdateActions(connectivityContext, firmwareStatusPanel,
            asyncJobExecutor, ecuPortToUse, softwareUpdateCoordinator,
            this::showFullScreenPanel, this::closeFullScreenPanel, () -> frame,
            this::restartApplication);
        // [tag:update_restart_prompt] once handed over, the main console asks instead and restarts its own way
        startupUpdateActions.setRestartPromptAllowed(() -> !isProceeding);
        startupUpdateActions.configureFirmwareSelector(selector);

        JPanel firmwareTabPanel = new JPanel(new BorderLayout());
        JPanel firmwareViews = FirmwareUpdateCard.createFirmwareTabContent(
            FirmwareUpdateCard.inResponsiveViewport(
                createFirmwareUpdateCard(startupUpdateActions, selector, firmwareStatusPanel)),
            selector, outerTabs, firmwareTabPanel);
        firmwareTabPanel.add(firmwareViews, BorderLayout.CENTER);
        outerTabs.addTab("Update ECU firmware", firmwareTabPanel);
        final TuneManagementTab tuneManagementTab = new TuneManagementTab(
            connectivityContext,
            uiContext,
            startupUpdateActions.getImportTuneButton(),
            asyncJobExecutor,
            tuneStatusPanel,
            () -> outerTabs.setSelectedIndex(1),
            this::openOfflineConsole
        );
        outerTabs.addTab("Manage Tunes", tuneManagementTab.getContent());
        outerTabs.addTab("Connect", connectTabScroll);
        logViewer = new LogViewerHost(getConfig().getRoot().getChild("log_viewer"));
        logViewer.setConfigSaver(() -> getConfig().save());
        installLogViewerEntry(outerTabs, logViewer, openLogButton, logViewer::chooseAndOpen);
        addCustomTabs(outerTabs, uiContext);
        ManualIniFilePicker.registerStartupHostWithLookupProgress(frame.getRootPane(), outerTabs, connectTabScroll,
            this::revealControls, this::updateIniLookupProgress, this::ownsIniRecoveryPort,
            connectivityContext::getCurrentHardware);

        int savedTabIndex = getConfig().getRoot().getIntProperty(STARTUP_TAB_INDEX, 0);
        outerTabs.setSelectedIndex(Math.min(savedTabIndex, outerTabs.getTabCount() - 1));
        openInitialLog(outerTabs, logViewer, logViewer::open, initialLog);

        connectivityContext.getPortScanner().addListener(currentHardware -> SwingUtilities.invokeLater(() -> {
            // [tag:better_ux_for_flashing]: stop updating splash firmware-tab widgets once the live console has taken over.
            if (isProceeding && !offlineConsoleOpen) {
                return;
            }
            startupUpdateActions.onHardwareUpdated();
            if (!offlineConsoleOpen) {
                tuneManagementTab.onHardwareUpdated(currentHardware);
            }
        }));
        tuneManagementTab.onHardwareUpdated(connectivityContext.getCurrentHardware());

        wizardContainer = new WizardContainer(uiContext, /*compact=*/true);
        JPanel startupContent = new JPanel(new BorderLayout());
        JPanel applicationUpdateOffer = startupUpdateActions.getSoftwareUpdateOffer();
        startupContent.add(applicationUpdateOffer, BorderLayout.NORTH);
        startupTabs = new JPanel(new BorderLayout());
        startupTabs.add(outerTabs, BorderLayout.CENTER);
        startupContent.add(startupTabs, BorderLayout.CENTER);
        rootContent.add(startupContent, CARD_STARTUP);
        rootContent.add(wizardContainer, CARD_WIZARD);
        rootContent.add(rollbackPicker, CARD_ROLLBACK);
        rootContent.add(createScanningPanel(), CARD_SCANNING);
        connectivityContext.getPortScanner().addCanAdapterListener(adapterHardware ->
            SwingUtilities.invokeLater(() -> onCanAdapterHardwareChanged(adapterHardware)));
        ((CardLayout) rootContent.getLayout()).show(rootContent, CARD_SCANNING);

        unsupportedEcuHost.setNormalContent(rootContent);
        TunerStudioHelper.checkTunerStudio(
            unsupportedEcuHost.getNormalContent(), () -> restoreContent(rootContent));

        frame.add(unsupportedEcuHost.getContent());
        // Maximize for the whole splash lifecycle so it doesn't jump to center then get replaced by
        // a second maximized console window (#9715). Mirrors FrameHelper.initFrame.
        frame.setSize(GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds().getSize());
        setFrameIcon(frame);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                frame.setExtendedState(frame.getExtendedState() | JFrame.MAXIMIZED_BOTH);
            }
        });
        log.info("setVisible");
        frame.setVisible(true);

        ConsoleUI.setForwardedLogOpener(file -> {
            openInitialLog(outerTabs, logViewer, logViewer::open, file);
            revealControls();
            ConsoleUI.raiseFrame(frame);
        });

        if (initialLog != null) {
            revealControls();
        } else {
            startRevealControlsTimer();
        }

        KeyListener hwTestEasterEgg = functionalTestEasterEgg();

        for (Component component : getAllComponents(frame)) {
            component.addKeyListener(hwTestEasterEgg);
        }
    }

    static JPanel createFirmwareTopPanel(StartupUpdateActions startupUpdateActions, ProgramSelector selector) {
        selector.useProminentCardStyle(CommandIcon.UPLOAD);
        JPanel firmwareTopPanel = new JPanel();
        firmwareTopPanel.setLayout(new BoxLayout(firmwareTopPanel, BoxLayout.Y_AXIS));
        firmwareTopPanel.setOpaque(false);
        firmwareTopPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
        firmwareTopPanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        JComponent firmwareSummary = startupUpdateActions.getFirmwareSummary();
        firmwareSummary.setAlignmentX(Component.LEFT_ALIGNMENT);
        firmwareTopPanel.add(firmwareSummary);
        firmwareTopPanel.add(Box.createVerticalStrut(24));
        JLabel applicationStatus = startupUpdateActions.getUpdateSoftwareStatus();
        applicationStatus.setToolTipText("Application update status; this does not describe ECU firmware.");
        JPanel applicationButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        applicationButtons.setOpaque(false);
        applicationButtons.add(startupUpdateActions.getUpdateLaterButton());
        applicationButtons.add(startupUpdateActions.getUpdateSoftwareButton());
        JPanel applicationUpdateRow = new JPanel(new BorderLayout(12, 0));
        applicationUpdateRow.setOpaque(false);
        applicationUpdateRow.add(applicationStatus, BorderLayout.CENTER);
        applicationUpdateRow.add(applicationButtons, BorderLayout.EAST);
        applicationUpdateRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        applicationUpdateRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        Runnable refreshApplicationRow = () -> applicationUpdateRow.setVisible(
            applicationStatus.isVisible()
                || startupUpdateActions.getUpdateLaterButton().isVisible()
                || startupUpdateActions.getUpdateSoftwareButton().isVisible());
        for (JComponent component : new JComponent[]{applicationStatus,
            startupUpdateActions.getUpdateLaterButton(), startupUpdateActions.getUpdateSoftwareButton()}) {
            addVisibilityListener(component, refreshApplicationRow);
        }
        refreshApplicationRow.run();
        firmwareTopPanel.add(applicationUpdateRow);

        JLabel firmwareOptionsLabel = new JLabel("Firmware options:");
        JPanel firmwareActions = stackControls(firmwareOptionsLabel,
            startupUpdateActions.getRollbackFirmwareButton());
        firmwareActions.setAlignmentX(Component.LEFT_ALIGNMENT);
        firmwareActions.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        Runnable refreshFirmwareActions = () -> {
            boolean visible = startupUpdateActions.getRollbackFirmwareButton().isVisible();
            firmwareOptionsLabel.setVisible(visible);
            firmwareActions.setVisible(visible);
        };
        refreshFirmwareActions.run();
        addVisibilityListener(startupUpdateActions.getRollbackFirmwareButton(), refreshFirmwareActions);
        Component sectionGap = Box.createVerticalStrut(8);
        Runnable refreshSectionGap = () ->
            sectionGap.setVisible(applicationUpdateRow.isVisible() && firmwareActions.isVisible());
        addVisibilityListener(applicationUpdateRow, refreshSectionGap);
        addVisibilityListener(firmwareActions, refreshSectionGap);
        refreshSectionGap.run();
        firmwareTopPanel.add(sectionGap);
        firmwareTopPanel.add(firmwareActions);
        return firmwareTopPanel;
    }

    static FirmwareUpdateCard createFirmwareUpdateCard(StartupUpdateActions actions, ProgramSelector selector,
                                                        StatusPanelWithProgressBar statusPanel) {
        FirmwareUpdateCard card = FirmwareUpdateCard.create("ECU firmware");
        card.add(createFirmwareTopPanel(actions, selector));
        card.add(Box.createVerticalStrut(28));
        JButton copyLog = new JButton(DevicePane.COPY_LOG);
        copyLog.setToolTipText("Copy the whole log, e.g. to paste into a support request");
        copyLog.addActionListener(e -> statusPanel.copyLogToClipboard());
        JPanel activity = new JPanel(new BorderLayout(0, 10));
        activity.setOpaque(false);
        activity.add(ToolbarStrip.header(DevicePane.ACTIVITY, new JoinedButtons(copyLog)), BorderLayout.NORTH);
        activity.add(statusPanel.getContent(), BorderLayout.CENTER);
        statusPanel.setActivityVisibilityListener(visible -> {
            activity.setVisible(visible);
            card.revalidate();
        });
        activity.setVisible(statusPanel.isActivityVisible());
        card.add(activity);
        return card;
    }

    static JPanel stackControls(Component... components) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        for (Component component : components) {
            if (component instanceof JComponent) {
                ((JComponent) component).setAlignmentX(Component.LEFT_ALIGNMENT);
            }
            panel.add(component);
        }
        return panel;
    }

    private static void addVisibilityListener(Component component, Runnable refresh) {
        component.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentShown(ComponentEvent event) {
                refresh.run();
            }

            @Override
            public void componentHidden(ComponentEvent event) {
                refresh.run();
            }
        });
    }

    // Package-private so service discovery can be tested without creating a frame or scanning hardware.
    static void addCustomTabs(JTabbedPane tabs, UIContext uiContext) {
        String serviceResource = "META-INF/services/" + StartupTabProvider.class.getName();
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        if (classLoader == null) {
            classLoader = StartupFrame.class.getClassLoader();
        }
        try {
            List<java.net.URL> serviceFiles = Collections.list(classLoader.getResources(serviceResource));
            log.info("addCustomTabs: found " + serviceFiles.size() + " '" + serviceResource + "' file(s) on classpath: " + serviceFiles);
        } catch (Throwable e) {
            log.error("addCustomTabs: failed to enumerate '" + serviceResource + "' on classpath", e);
        }

        int providerCount = 0;
        try {
            Iterator<StartupTabProvider> iterator = ServiceLoader.load(StartupTabProvider.class, classLoader).iterator();
            while (true) {
                StartupTabProvider provider;
                try {
                    if (!iterator.hasNext()) {
                        break;
                    }
                    provider = iterator.next();
                } catch (Throwable e) {
                    log.error("addCustomTabs: ServiceLoader failed to instantiate a StartupTabProvider", e);
                    break;
                }
                providerCount++;
                try {
                    String title = provider.getTitle();
                    log.info("addCustomTabs: adding custom startup tab '" + title + "' from " + provider.getClass().getName());
                    tabs.addTab(title, provider.createTab(uiContext));
                } catch (Throwable e) {
                    log.error("addCustomTabs: failed to add custom startup tab from " + provider.getClass().getName(), e);
                }
            }
        } catch (Throwable e) {
            log.error("addCustomTabs: failed to load custom startup tabs", e);
        }
        log.info("addCustomTabs: " + providerCount + " StartupTabProvider(s) discovered via ServiceLoader");
    }

    public static @NotNull Optional<JPanel> newReleaseAnnounce(
        final String upgradeExeFileName,
        final String textAlign,
        final Supplier<Integer> minWidthSupplier
    ) {
        final String nextBranchName = ConsoleBundleUtil.readBundleFullNameNotNull().getNextBranchName();
        if (nextBranchName != null && nextBranchName.trim().length() > 0) {
            final JLabel newReleaseAmmomceMessage = new JLabel(
                String.format(
                    "<html><p style=\"text-align: %s;font-weight: bold;color:red\">New release `%s` is available!<br/>To upgrade please restart `%s`.</p></html>",
                    textAlign,
                    nextBranchName,
                    upgradeExeFileName
                )
            );
            final JPanel newReleaseAnnouncePanel = new JPanel(new MigLayout()) {
                @Override
                public Dimension getPreferredSize() {
                    Dimension size = super.getPreferredSize();
                    return new Dimension(Math.max(size.width, minWidthSupplier.get()), size.height);
                }
            };
            newReleaseAnnouncePanel.setBorder(new TitledBorder(
                BorderFactory.createLineBorder(StartupCard.themed("Console.Announcement.borderColor", Color.darkGray)),
                ""
            ));
            newReleaseAnnouncePanel.add(newReleaseAmmomceMessage);
            return Optional.of(newReleaseAnnouncePanel);
        }
        return Optional.empty();
    }

    public static @NotNull JLabel binaryModificationControl() {
        final long binaryModificationTimestamp = MaintenanceUtil.getBinaryModificationTimestamp();
        JLabel jLabel;
        if (binaryModificationTimestamp == 0) {
            jLabel = new JLabel("firmware file not found");
            jLabel.setForeground(StartupCard.themed("Console.ErrorText.foreground", Color.red));
        } else {
            final Date binaryModificationDate = new Date(binaryModificationTimestamp);
            final String branchNameToDisplay = ConsoleBundleUtil.readBundleFullNameNotNull().getBranchName();
            jLabel = new JLabel(String.format(
                "<html><center>%s files<br/>%s</center></html>",
                branchNameToDisplay,
                binaryModificationDate
            ));
            jLabel.setToolTipText("Click to copy");
            jLabel.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    Toolkit.getDefaultToolkit().getSystemClipboard()
                        .setContents(
                            new StringSelection(String.format(
                                "%s files\r%s",
                                branchNameToDisplay,
                                binaryModificationDate
                            )),
                            null
                        );
                }
            });
        }

        return jLabel;
    }

    /**
     * Lays out the Connect tab as one centred card. Every control keeps its existing behaviour and
     * visibility logic; this only decides where it sits and how it looks [tag:console_theme].
     */
    private void buildConnectCard(Optional<JPanel> newReleaseNotification, JComponent proteusWarning,
                                  JButton openTunerStudio, List<Component> helpTools, Component simulator) {
        newReleaseNotification.ifPresent(panel -> {
            panel.setBorder(null);
            panel.setOpaque(false);
            startupCard.addRow(new Banner(Banner.Kind.WARNING, panel, null), 0);
        });
        if (proteusWarning != null) {
            startupCard.addRow(new Banner(Banner.Kind.WARNING, proteusWarning, null), 12);
        }

        JLabel title = new JLabel("Connect to your ECU", SwingConstants.CENTER);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 28f));
        startupCard.addRow(StartupCard.fullWidth(title), 16);
        JLabel subtitle = new JLabel("Plug your ECU in by USB. It is detected automatically.", SwingConstants.CENTER);
        subtitle.setForeground(StartupCard.themed("Console.TitleBar.mutedForeground", Color.GRAY));
        subtitle.setFont(subtitle.getFont().deriveFont(subtitle.getFont().getSize() + 1f));
        startupCard.addRow(StartupCard.fullWidth(subtitle), 8);

        startupCard.addRow(new ConnectionIllustration(), 28);

        // Status message and DFU error share one area whose gaps sit inside it, so the card
        // closes up when both are hidden.
        noPortsMessage.setIconTextGap(10);
        noPortsMessage.setFont(noPortsMessage.getFont().deriveFont(noPortsMessage.getFont().getSize() + 1f));
        noPortsMessage.setBorder(BorderFactory.createEmptyBorder(16, 0, 0, 0));
        JPanel statusArea = new JPanel(new BorderLayout());
        statusArea.setOpaque(false);
        statusArea.add(noPortsMessage, BorderLayout.NORTH);
        iniSearchStatusLabel = new JLabel(SCANNING_FOR_ECU, SwingConstants.CENTER);
        iniSearchStatusLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
        iniSearchStatusLabel.setFont(iniSearchStatusLabel.getFont().deriveFont(Font.BOLD, 18f));
        iniSearchProgressBar = new JProgressBar();
        iniSearchProgressBar.setIndeterminate(true);
        iniSearchProgressBar.setPreferredSize(new Dimension(320, 28));
        iniSearchProgressArea = new JPanel(new BorderLayout(0, 4));
        iniSearchProgressArea.setOpaque(false);
        iniSearchProgressArea.setBorder(BorderFactory.createEmptyBorder(10, 0, 0, 0));
        iniSearchProgressArea.add(iniSearchStatusLabel, BorderLayout.NORTH);
        JPanel centeredProgressBar = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
        centeredProgressBar.setOpaque(false);
        centeredProgressBar.add(iniSearchProgressBar);
        iniSearchProgressArea.add(centeredProgressBar, BorderLayout.SOUTH);
        iniLookupProgressDisplay = new IniLookupProgressDisplay(
            iniSearchStatusLabel, iniSearchProgressBar,
            this::showIniLookupProgress, this::hideIniLookupProgress, () -> iniLookupIdleStatus);
        JPanel dfuArea = new JPanel(new BorderLayout());
        dfuArea.setOpaque(false);
        dfuArea.setBorder(BorderFactory.createEmptyBorder(12, 0, 0, 0));
        Banner dfuBanner = new Banner(Banner.Kind.ERROR, dfuErrorMessage, null);
        dfuArea.add(dfuBanner, BorderLayout.CENTER);
        dfuBanner.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentShown(ComponentEvent e) {
                dfuArea.setVisible(true);
            }

            @Override
            public void componentHidden(ComponentEvent e) {
                dfuArea.setVisible(false);
            }
        });
        dfuArea.setVisible(dfuBanner.isVisible());
        statusArea.add(dfuArea, BorderLayout.SOUTH);
        connectStatusRow = StartupCard.fullWidth(statusArea);
        startupCard.addRow(connectStatusRow, 0);

        startupCard.addRow(StartupCard.fullWidth(connectPanel), 20);

        Dimension buttonSize = new Dimension(220, 42);
        connectButton.putClientProperty(FlatClientProperties.STYLE_CLASS, "primary");
        connectButton.setPreferredSize(buttonSize);
        openLogButton.setPreferredSize(buttonSize);
        openLogButton.setToolTipText("Open an .mlg or .msl data log without connecting an ECU");
        openTunerStudio.setPreferredSize(buttonSize);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 0));
        buttons.setOpaque(false);
        buttons.add(connectButton);
        buttons.add(openTunerStudio);
        startupCard.addRow(buttons, 20);
        if (UiProperties.isRemoteConnectionEnabled()) {
            attachRemoteButton.setPreferredSize(buttonSize);
            attachRemoteButton.addActionListener(e -> attachToRemoteEcu());
            startupCard.addRow(attachRemoteButton, 8);
        }
        startupCard.addRow(rememberPortBox, 12);

        startupCard.addRow(StartupCard.divider(), 24);
        JLabel logPrompt = new JLabel("Review a data log without connecting an ECU", SwingConstants.CENTER);
        logPrompt.setForeground(StartupCard.themed("Console.TitleBar.mutedForeground", Color.GRAY));
        startupCard.addRow(StartupCard.fullWidth(logPrompt), 20);
        startupCard.addRow(openLogButton, 10);

        startupCard.addRow(StartupCard.divider(), 24);
        // the tips that the status message's tooltip and texts already give
        List<String> tips = new ArrayList<>(Arrays.asList(
            "Check your cables.",
            "Check your drivers.",
            "Confirm the blue LED on the ECU is blinking.",
            "Make sure you are disconnected from TunerStudio."));
        if (simulator != null) {
            tips.add("No ECU at hand? Start the virtual simulator below.");
        }
        startupCard.addRow(new ConnectionHelpSection(tips, helpTools), 20);

        if (simulator != null) {
            JComponent simulatorRow = simulator instanceof AbstractButton
                ? new Banner(Banner.Kind.INFO, new JLabel("Try " + UiProperties.getDisplayName() + " without an ECU"), (JComponent) simulator)
                : new Banner(Banner.Kind.INFO, (JComponent) simulator, null);
            startupCard.addRow(simulatorRow, 12);
        }

        startupCard.addRow(StartupCard.divider(), 20);
        startupCard.addRow(createCardFooter(), 16);
    }

    /** Adds the startup log viewer and wires its entry button to select it before opening the file chooser. */
    static void installLogViewerEntry(JTabbedPane tabs, JComponent viewer, AbstractButton openButton,
                                      Runnable chooseAndOpen) {
        tabs.addTab(LogViewerHost.TITLE, viewer);
        openButton.addActionListener(e -> {
            tabs.setSelectedComponent(viewer);
            chooseAndOpen.run();
        });
    }

    /** Selects the startup viewer and opens a log supplied by the application launcher. */
    static void openInitialLog(JTabbedPane tabs, JComponent viewer, Consumer<File> open, File initialLog) {
        if (initialLog == null) {
            return;
        }
        tabs.setSelectedComponent(viewer);
        open.accept(initialLog);
    }

    /** Small logo, the rusEFI link (default branding only) and the console version. */
    private static JComponent createCardFooter() {
        JPanel footer = new JPanel();
        footer.setLayout(new BoxLayout(footer, BoxLayout.Y_AXIS));
        footer.setOpaque(false);
        JLabel logo = LogoHelper.createLogoLabel();
        if (logo != null && logo.getIcon() instanceof ImageIcon) {
            ImageIcon icon = (ImageIcon) logo.getIcon();
            int height = 36;
            int width = Math.max(1, icon.getIconWidth() * height / Math.max(1, icon.getIconHeight()));
            logo.setIcon(new ImageIcon(icon.getImage().getScaledInstance(width, height, Image.SCALE_SMOOTH)));
            logo.setAlignmentX(Component.CENTER_ALIGNMENT);
            footer.add(logo);
            footer.add(Box.createVerticalStrut(8));
        }
        Color muted = StartupCard.themed("Console.TitleBar.mutedForeground", Color.GRAY);
        if (ConnectionAndMeta.isDefaultWhitelabel(UiProperties.getWhiteLabel())) {
            JPanel linkRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
            linkRow.setOpaque(false);
            linkRow.add(LogoHelper.createUrlLabel());
            linkRow.setAlignmentX(Component.CENTER_ALIGNMENT);
            footer.add(linkRow);
            footer.add(Box.createVerticalStrut(2));
        }
        JLabel version = new JLabel(UiProperties.getDisplayName() + " " + Launcher.CONSOLE_VERSION);
        version.setForeground(muted);
        version.setAlignmentX(Component.CENTER_ALIGNMENT);
        footer.add(version);
        return footer;
    }

    private void restoreContent(JComponent root) {
        unsupportedEcuHost.setNormalContent(root);
        // Frame stays fixed-maximized (#9715) — relayout in place instead of pack()/resize.
        AutoupdateUtil.trueLayoutAndRepaint(frame);
    }

    private void showFullScreenPanel(JComponent panel) {
        rollbackPicker.removeAll();
        rollbackPicker.add(panel, BorderLayout.CENTER);
        showCard(CARD_ROLLBACK);
    }

    private void closeFullScreenPanel() {
        showCard(CARD_STARTUP);
    }

    private void updateConnectButtonState() {
        PortResult selectedItem = (PortResult) portsComboBox.getComboPorts().getSelectedItem();
        // OpenBLT bootloader and DFU are not connectable — they are firmware-update targets [tag:better_ux_for_flashing].
        connectButton.setEnabled(selectedItem != null
            && selectedItem.type != OpenBlt
            && selectedItem.type != SerialPortType.Dfu
            && selectedItem.type != SerialPortType.EcuUnknown
            && selectedItem.type != SerialPortType.UnsupportedEcu
            && !unsupportedEcuHost.isBlocking());
    }

    private void applyKnownPorts(AvailableHardware currentHardware) {
        List<PortResult> ports = currentHardware.getKnownPorts();
        String canAdapterStatus = canAdapterStatusText(currentHardware);
        setCanAdapterStatus(canAdapterStatusLabel, canAdapterStatusPanel, canAdapterStatus);
        // Once auto-connect is in flight (or succeeded), the splash-connect flow owns the Connect
        // tab's UI state — skip re-rendering so we don't stomp on the "Connecting..."/"Connected to X"
        // label and re-enable a disabled combo.
        if (autoConnectedPort != null) {
            return;
        }
        log.info("Rendering available ports: " + ports);
        connectPanel.setVisible(!ports.isEmpty() || canAdapterStatus != null);


        boolean hasEcuOrBootloader = applyPortSelectionToUIcontrol(portsComboBox.getComboPorts(), ports);
        PortResult openBltPort = ports.stream()
            .filter(p -> p.type == OpenBlt)
            .findFirst()
            .orElse(null);
        boolean hasOpenBlt = openBltPort != null;
        if (ports.isEmpty()) {
            String message = emptyHardwareMessage(currentHardware);
            noPortsMessage.setForeground(SOCKET_CAN_WITHOUT_ECU.equals(message) ? STATUS_INFO : STATUS_ERROR);
            noPortsMessage.setText(message);
            noPortsMessage.setVisible(canAdapterStatus == null);
        } else if (hasOpenBlt) {
            // A board sitting in the OpenBLT bootloader has no running firmware to auto-connect to —
            // mirror the auto-connect status line and point the user at the firmware-update flow.
            noPortsMessage.setForeground(STATUS_INFO);
            noPortsMessage.setText("Bootloader detected on " + openBltPort.port
                + " — use the Update ECU firmware tab");
        } else {
            noPortsMessage.setForeground(STATUS_ERROR);
            noPortsMessage.setText("Make sure you are disconnected from TunerStudio");
        }

        updateConnectButtonState();

        if (!ports.isEmpty()) {
            noPortsMessage.setVisible(!hasEcuOrBootloader || hasOpenBlt);
        }
        if (canAdapterStatus != null && !hasOpenBlt) {
            noPortsMessage.setVisible(false);
        }

        AutoupdateUtil.trueLayoutAndRepaint(connectPanel);

        // Kick off auto-connect last — combo is already populated, so if this fails and we revert
        // to manual mode, the user has options to pick from without waiting for another scan event.
        List<PortResult> ecuPorts = ports.stream()
            .filter(p -> p.type == SerialPortType.Ecu || p.type == EcuWithOpenblt)
            .collect(Collectors.toList());
        if (ecuPorts.size() == 1 && firstTimeAutoConnect && shouldAutoConnect()) {
            firstTimeAutoConnect = false;
            PortResult target = ecuPorts.get(0);
            log.info("Single ECU detected, auto-connecting in background: " + target);
            autoConnect(target);
        }
    }

    static String emptyHardwareMessage(AvailableHardware hardware) {
        boolean onlySocketCanDetected = hardware.isSocketCanAvailable()
            && hardware.getKnownPorts().isEmpty()
            && !hardware.isDfuFound()
            && !hardware.isStLinkConnected()
            && !hardware.isPCANConnected();
        return onlySocketCanDetected ? SOCKET_CAN_WITHOUT_ECU : NO_PORTS_FOUND;
    }

    static String canAdapterStatusText(AvailableHardware hardware) {
        String port;
        if (hardware.isSocketCanAvailable()) {
            port = LinkManager.SOCKET_CAN;
        } else if (hardware.isPCANConnected()) {
            port = LinkManager.PCAN;
        } else {
            return null;
        }
        boolean ecuDetected = hardware.getKnownPorts().stream()
            .anyMatch(knownPort -> port.equals(knownPort.port) && knownPort.isEcu());
        if (ecuDetected) {
            return null;
        }
        String adapter = LinkManager.SOCKET_CAN.equals(port) ? "SocketCAN" : "PCAN";
        return "Detected " + adapter + ": scanning for ECU";
    }

    private void onCanAdapterHardwareChanged(AvailableHardware adapterHardware) {
        if (isProceeding && !offlineConsoleOpen) {
            return;
        }
        AvailableHardware hardware = connectivityContext.getCurrentHardware();
        AvailableHardware combinedHardware = new AvailableHardware(
            hardware.getKnownPorts(), hardware.isDfuFound(), hardware.isStLinkConnected(),
            adapterHardware.isPCANConnected(), adapterHardware.isSocketCanAvailable());
        String statusText = canAdapterStatusText(combinedHardware);
        setCanAdapterStatus(canAdapterStatusLabel, canAdapterStatusPanel, statusText);
        if (controlsRevealed) {
            connectPanel.setVisible(!hardware.getKnownPorts().isEmpty() || statusText != null);
        }
        AutoupdateUtil.trueLayoutAndRepaint(rootContent);
    }

    static void setCanAdapterStatus(JLabel label, JPanel panel, String statusText) {
        label.setText(statusText == null ? "" : statusText);
        panel.setVisible(statusText != null);
    }

    public static void setFrameIcon(Frame frame) {
        ImageIcon icon = LogoHelper.getBundleSpecificIcon();
        BasicLogoHelper.setFrameIcon(frame, icon);
    }

    private void connectButtonAction() {
/*
        make baud rate combo box much less visible #9103
        BaudRateHolder.INSTANCE.baudRate = Integer.parseInt((String) comboSpeeds.getSelectedItem());
*/
        if (!asyncJobExecutor.isNotInProgress()) {
            return;
        }
        PortResult selectedPort = ((PortResult)portsComboBox.getComboPorts().getSelectedItem());
        if (selectedPort == null) {
            return;
        }
        connect(selectedPort);
    }

    private void connect(PortResult selectedPort) {
        connect(selectedPort, null);
    }

    private void connect(PortResult selectedPort, RemoteSupportOperatorSession operatorSession) {
        if (!asyncJobExecutor.isNotInProgress() || unsupportedEcuHost.isBlocking()) {
            if (operatorSession != null) {
                operatorSession.close();
            }
            return;
        }
        if (operatorSession != null) {
            uiContext.attachRemoteOperator(operatorSession);
        }
        ManualIniFilePicker.targetReplaced(selectedPort.port);
        if (selectedPort.isEcu()) {
            connectivityContext.getPortScanner().cachePort(selectedPort);
        }
        log.info("connect: port=" + selectedPort.port);
        boolean alreadyConnected = isAutoConnected(selectedPort);
        log.info("connect: alreadyConnected=" + alreadyConnected);
        // Splash started LinkManager but the live connection dropped (ECU reboot, cable yank)
        // before the user clicked Connect. Reset it so ConsoleUI's start() can set a fresh connector
        // without tripping the "Already started" guard.
        if (!alreadyConnected && autoConnectedPort != null) {
            log.info("connect: closing stale LinkManager");
            uiContext.getLinkManager().close();
        }
        // Reuse this maximized splash frame for the console
        log.info("connect: handing off splash frame to ConsoleUI");
        prepareForHandoff();
        consoleFrameHandoff = true;
        ManualIniFilePicker.useConsoleGlassPanePicker(frame.getRootPane());
        LoadingOverlay.show(frame, "Loading " + UiProperties.getDisplayName() + "…", LogoHelper.createLogoLabel());
        if (iniSearchPending && iniLookupProgressDisplay.isProgressShown()) {
            showIniLookupProgress(iniLookupProgressDisplay.latestProgress());
        }
        SwingUtilities.invokeLater(() ->
            new ConsoleUI(uiContext, selectedPort.port, selectedPort.type, alreadyConnected,
                frame, unsupportedEcuHost, connectivityContext, softwareUpdateCoordinator));
    }

    private void attachToRemoteEcu() {
        String backendOrigin = getRemoteRelayUrl();
        if (backendOrigin == null) {
            JOptionPane.showMessageDialog(frame,
                "No support relay is configured. Set support_relay_url in shared_io.properties.",
                "Remote ECU Support", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (!asyncJobExecutor.isNotInProgress() || unsupportedEcuHost.isBlocking()) {
            return;
        }

        JTextField code = new JTextField(12);
        JTextField password = new JTextField(12);
        JDialog dialog = createRemoteAttachDialog(frame, code, password, () ->
            connectToRemoteEcu(backendOrigin, code, password));
        try {
            dialog.setVisible(true);
        } finally {
            password.setText("");
        }
    }

    static JDialog createRemoteAttachDialog(JFrame frame, JTextField code, JTextField password, Runnable onConnect) {
        JDialog dialog = new JDialog(frame, ATTACH_TO_REMOTE_ECU, Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        SupportCredentialFont.applyTo(code);
        SupportCredentialFont.applyTo(password);
        formatSupportCredential(code, 9, "[0-9]*");
        formatSupportCredential(password, 6, "[A-Za-z0-9]*");
        JPanel fields = new JPanel(new GridLayout(0, 1, 8, 8));
        fields.setOpaque(false);
        JLabel title = new JLabel(ATTACH_TO_REMOTE_ECU);
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() * 1.6f));
        fields.add(title);
        fields.add(new JLabel("Enter the support details shared by the ECU owner."));
        JLabel codeLabel = new JLabel("Support code");
        codeLabel.setLabelFor(code);
        fields.add(codeLabel);
        fields.add(code);
        JLabel passwordLabel = new JLabel("Password");
        passwordLabel.setLabelFor(password);
        fields.add(passwordLabel);
        fields.add(password);

        JButton cancel = new JButton("Cancel");
        cancel.addActionListener(e -> dialog.dispose());
        JButton connect = new JButton("Connect");
        connect.addActionListener(e -> {
            dialog.dispose();
            onConnect.run();
        });
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        actions.add(cancel);
        actions.add(connect);
        fields.add(actions);

        StartupCard card = new StartupCard();
        card.addRow(fields, 0);
        card.installInFullScreen(dialog);
        dialog.getRootPane().setDefaultButton(connect);
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        return dialog;
    }

    private static void formatSupportCredential(JTextField field, int maxLength, String allowed) {
        ((AbstractDocument) field.getDocument()).setDocumentFilter(new DocumentFilter() {
            @Override
            public void insertString(FilterBypass fb, int offset, String text, AttributeSet attrs)
                    throws BadLocationException {
                replace(fb, offset, 0, text, attrs);
            }

            @Override
            public void remove(FilterBypass fb, int offset, int length) throws BadLocationException {
                replace(fb, offset, length, "", null);
            }

            @Override
            public void replace(FilterBypass fb, int offset, int length, String text, AttributeSet attrs)
                    throws BadLocationException {
                String old = fb.getDocument().getText(0, fb.getDocument().getLength());
                String incoming = text == null ? "" : text.replaceAll("[\\s-]", "");
                if (length == 0 && incoming.isEmpty()) {
                    return;
                }
                // Backspace and Delete should cross an automatic separator instead of re-inserting it.
                if (length == 1 && incoming.isEmpty() && old.charAt(offset) == '-'
                        && field.getSelectionStart() == field.getSelectionEnd()) {
                    if (field.getCaretPosition() > offset) {
                        offset--;
                        length++;
                    } else if (offset + 1 < old.length()) {
                        length++;
                    }
                }
                String before = old.substring(0, offset).replace("-", "") + incoming;
                String raw = before + old.substring(offset + length).replace("-", "");
                if (raw.length() > maxLength || !raw.matches(allowed)) {
                    return;
                }
                StringBuilder formatted = new StringBuilder();
                for (int i = 0; i < raw.length(); i++) {
                    formatted.append(raw.charAt(i));
                    if ((i + 1) % 3 == 0 && i + 1 < maxLength) {
                        formatted.append('-');
                    }
                }
                fb.replace(0, old.length(), formatted.toString(), attrs);
                int typed = before.length();
                field.setCaretPosition(typed + Math.min(typed / 3, (maxLength - 1) / 3));
            }
        });
    }

    private void connectToRemoteEcu(String backendOrigin, JTextField code, JTextField password) {
        if (isProceeding || !asyncJobExecutor.isNotInProgress() || unsupportedEcuHost.isBlocking()) {
            return;
        }

        char[] credential = password.getText().trim().toCharArray();
        password.setText("");
        try {
            RemoteSupportOperatorSession session = new RemoteSupportOperatorSession(
                URI.create(backendOrigin), code.getText().trim(), credential,
                uiContext::setRemoteSupportStatus, uiContext::remoteSupportEnded);
            connect(new PortResult("127.0.0.1:" + session.getLocalPort(), SerialPortType.Unknown), session);
        } catch (Exception e) {
            JOptionPane.showMessageDialog(frame, "Couldn’t connect. Check the support code and relay address.",
                "Remote ECU Support", JOptionPane.ERROR_MESSAGE);
        } finally {
            Arrays.fill(credential, '\0');
        }
    }

    /**
     * [tag:offline_tune]
     * Opens the full console in offline mode with a pre-loaded tune, reusing the shared {@link UIContext}.
     * Reuses this maximized splash frame (same handoff as {@link #connect}, #9715) instead of opening a
     * second window, and keeps the serial-port scanner running so that plugging in an ECU later
     * auto-connects and the offline console transitions itself online — without spawning a second
     * console (see the {@link #offlineConsoleOpen} guards).
     */
    public void openOfflineConsole(IniFileModel ini, ConfigurationImage image) {
        if (!asyncJobExecutor.isNotInProgress()) {
            return;
        }
        log.info("openOfflineConsole: handing off splash frame to offline ConsoleUI");
        offlineConsoleOpen = true;
        // Shared teardown-without-dispose; keeps the scanner alive for later auto-connect.
        prepareForHandoff();
        consoleFrameHandoff = true;
        ManualIniFilePicker.useConsoleGlassPanePicker(frame.getRootPane());
        LoadingOverlay.show(frame, "Loading " + UiProperties.getDisplayName() + "…", LogoHelper.createLogoLabel());
        SwingUtilities.invokeLater(() ->
            new ConsoleUI(uiContext, ini, image, frame, unsupportedEcuHost, connectivityContext,
                softwareUpdateCoordinator));
    }

    /**
     * True when the splash already established a connection to {@code target} via {@link #autoConnect}.
     * In that case, the handoff to {@link ConsoleUI} must not re-start the {@link LinkManager}.
     */
    private boolean isAutoConnected(PortResult target) {
        return autoConnectedPort != null
            && target != null
            && autoConnectedPort.port.equals(target.port)
            && ConnectionStatusLogic.INSTANCE.isConnected();
    }

    /**
     * Auto-connect is permitted as long as no firmware-update job is in flight. The Connect tab
     * may not be visible yet — the scanner only fires {@code onChange} on hardware-list changes,
     * so gating on the current tab would silently disable auto-connect for users who saved a
     * different startup tab last session.
     */
    private boolean shouldAutoConnect() {
        return initialLog == null && asyncJobExecutor.isNotInProgress() && !unsupportedEcuHost.isBlocking();
    }

    private boolean isFirmwareOperationInProgress() {
        return StartupFirmwareOperationLifecycle.isFirmwareOperationInProgress(asyncJobExecutor);
    }

    private void setStartupFirmwareUpdateInProgress(boolean inProgress) {
        if (outerTabs == null) {
            return;
        }
        if (inProgress) {
            outerTabs.setSelectedIndex(0);
        }
        outerTabs.setEnabledAt(0, true);
        for (int i = 1; i < outerTabs.getTabCount(); i++) {
            outerTabs.setEnabledAt(i, !inProgress);
        }
        startupUpdateActions.getMigrateSettings().setEnabled(!inProgress);
        portsComboBox.getComboPorts().setEnabled(!inProgress);
        if (inProgress) {
            connectButton.setEnabled(false);
        } else {
            updateConnectButtonState();
        }
    }

    private void autoConnect(PortResult target) {
        ManualIniFilePicker.targetReplaced(target.port);
        autoConnectedPort = target;
        long attemptGeneration = ++splashConnectAttemptGeneration;
        // A single-ECU auto-connect is starting: cancel the reveal timer and reflect status on the
        // scanning card so the connect controls never flash before the console opens (#9715).
        if (revealControlsTimer != null) {
            revealControlsTimer.stop();
        }
        setIniLookupIdleStatus("Connecting to " + target.port + "…");
        // Pin the target while connecting so the scanner never reopens the same stream when its
        // normal identity-cache TTL expires. DeviceSessionManager keeps it pinned after handoff.
        connectivityContext.getPortScanner().cachePort(target);
        connectButton.setEnabled(false);
        connectButton.setText("Connecting...");
        portsComboBox.getComboPorts().setEnabled(false);
        noPortsMessage.setText("Connecting to " + target.port + "…");
        noPortsMessage.setForeground(STATUS_INFO);
        noPortsMessage.setVisible(true);

        splashListener = new ConnectionStatusLogic.Listener() {
            @Override
            public void onConnectionStatus(boolean isConnected) {
                if (!isConnected) {
                    SwingUtilities.invokeLater(() -> onSplashDisconnected(attemptGeneration));
                    return;
                }
                SwingUtilities.invokeLater(() -> {
                    if (attemptGeneration != splashConnectAttemptGeneration) {
                        return;
                    }
                    if (!ConnectionStatusLogic.INSTANCE.isConnected()) {
                        return;
                    }
                    if (uiContext.getBinaryProtocol() == null) {
                        return;
                    }
                    if (uiContext.getBinaryProtocol().getControllerConfiguration() == null) {
                        return;
                    }
                    onSplashConnected(target, attemptGeneration);
                });
            }

            @Override
            public void onConnectionFailed(String msg) {
                SwingUtilities.invokeLater(() -> onSplashConnectFailed(msg, attemptGeneration));
            }
        };
        ConnectionStatusLogic.INSTANCE.addListener(splashListener);

        autoConnectThread = new NamedThreadFactory("splash-connect").newThread(
            () -> uiContext.getLinkManager().startAndConnect(target.port, splashListener));
        autoConnectThread.start();
    }

    /**
     * "scanning" card shown while we look for an ECU (#9715): logo + status
     * line + an indeterminate progress bar.
     */
    private JPanel createScanningPanel() {
        JPanel inner = new JPanel();
        // BoxLayout (not VerticalFlowLayout) so setAlignmentX(CENTER) is honored on the children.
        inner.setLayout(new BoxLayout(inner, BoxLayout.Y_AXIS));

        JLabel logo = LogoHelper.createLogoLabel();
        if (logo != null) {
            logo.setAlignmentX(Component.CENTER_ALIGNMENT);
            inner.add(logo);
        }
        inner.add(Box.createVerticalStrut(16));

        iniSearchProgressArea.setAlignmentX(Component.CENTER_ALIGNMENT);
        inner.add(iniSearchProgressArea);
        inner.add(Box.createVerticalStrut(16));
        moveCanAdapterStatusPanel(canAdapterStatusPanel, inner, null);

        // Center the inner block in the maximized window.
        JPanel centered = new JPanel(new GridBagLayout());
        centered.add(inner, new GridBagConstraints());
        return centered;
    }

    /**
     *  if no single-ECU auto-connect is in flight when it fires, reveal the
     * connect controls. The reveal is also triggered by auto-connect failure/drop (see
     * {@link #onSplashDisconnected} / {@link #onSplashConnectFailed}) so a failed auto-connect never
     * strands the user on the scanning animation.
     */
    private void startRevealControlsTimer() {
        revealControlsTimer = new Timer(REVEAL_CONTROLS_DELAY_MS, e -> {
            // Only reveal if we are not mid auto-connect and not already handing off to the console.
            if (autoConnectedPort == null && !isProceeding) {
                if (iniSearchPending) {
                    startRevealControlsTimer();
                } else {
                    revealControls();
                }
            }
        });
        revealControlsTimer.setRepeats(false);
        revealControlsTimer.start();
    }

    /**
     * Swap the scanning animation for the full connect controls.
     */
    private void revealControls() {
        if (controlsRevealed) {
            return;
        }
        controlsRevealed = true;
        if (revealControlsTimer != null) {
            revealControlsTimer.stop();
        }
        if (iniLookupProgressDisplay.isProgressShown()) {
            showIniLookupProgress(iniLookupProgressDisplay.latestProgress());
        }
        AvailableHardware hardware = connectivityContext.getCurrentHardware();
        revealConnectPanel(connectPanel, canAdapterStatusPanel, hardware);
        moveCanAdapterStatusPanel(canAdapterStatusPanel, connectPanel, BorderLayout.SOUTH);
        showCard(CARD_STARTUP);
    }

    static void revealConnectPanel(JPanel panel, JPanel canAdapterStatus, AvailableHardware hardware) {
        panel.setVisible(!hardware.getKnownPorts().isEmpty() || canAdapterStatus.isVisible());
    }

    static void moveCanAdapterStatusPanel(JPanel panel, Container target, Object constraints) {
        Container parent = panel.getParent();
        if (parent != null) {
            parent.remove(panel);
        }
        if (constraints == null) {
            target.add(panel);
        } else {
            target.add(panel, constraints);
        }
        target.revalidate();
        target.repaint();
    }

    private void showIniLookupProgress(IniLocator.LookupProgress progress) {
        if (consoleFrameHandoff) {
            Consumer<IniLocator.LookupProgress> consoleProgress = consoleProgressConsumer(frame.getRootPane());
            if (consoleProgress != null) {
                publishConsoleIniProgress(frame.getRootPane(), progress);
            } else {
                LoadingOverlay.updateProgress(frame, iniSearchStatusLabel.getText(),
                    progress.completedRoots, progress.totalRoots,
                    progress.stage == IniLocator.LookupStage.ECU_IMAGE_DOWNLOAD);
            }
        } else if (controlsRevealed) {
            moveProgressAreaToConnectCard(iniSearchProgressArea, startupCard, connectStatusRow);
        }
    }

    private void hideIniLookupProgress() {
        if (iniSearchProgressArea.getParent() == startupCard) {
            iniSearchProgressArea.setVisible(false);
            startupCard.revalidate();
            startupCard.repaint();
        }
    }

    static void moveProgressAreaToConnectCard(JPanel progressArea, StartupCard connectCard,
                                              Component connectionStatusRow) {
        Container parent = progressArea.getParent();
        if (parent != connectCard) {
            if (parent != null) {
                parent.remove(progressArea);
            }
            int statusIndex = connectCard.getComponentZOrder(connectionStatusRow);
            connectCard.add(progressArea, statusIndex < 0 ? connectCard.getComponentCount() : statusIndex + 1);
        }
        progressArea.setAlignmentX(Component.CENTER_ALIGNMENT);
        progressArea.setVisible(true);
        connectCard.revalidate();
        connectCard.repaint();
        if (parent != null) {
            parent.revalidate();
            parent.repaint();
        }
    }

    private void setIniLookupIdleStatus(String status) {
        iniLookupIdleStatus = status;
        if (!iniSearchPending && iniSearchStatusLabel != null) {
            iniSearchStatusLabel.setText(status);
        }
    }

    private void updateIniLookupProgress(IniLocator.LookupProgress progress) {
        if (progress.stage == IniLocator.LookupStage.COMPLETE) {
            iniSearchPending = false;
            frame.getRootPane().putClientProperty(PENDING_INI_PROGRESS, null);
            if (consoleFrameHandoff) {
                publishConsoleIniProgress(frame.getRootPane(), progress);
                LoadingOverlay.completeProgress(frame);
            }
        } else {
            iniSearchPending = true;
            frame.getRootPane().putClientProperty(PENDING_INI_PROGRESS, progress);
        }
        iniLookupProgressDisplay.accept(progress);
    }

    static void registerConsoleIniProgressHost(JFrame frame, Consumer<IniLocator.LookupProgress> consumer) {
        registerConsoleIniProgressHost(frame.getRootPane(), consumer);
        Object pending = frame.getRootPane().getClientProperty(PENDING_INI_PROGRESS);
        if (pending instanceof IniLocator.LookupProgress) {
            LoadingOverlay.completeProgress(frame);
        }
    }

    static void registerConsoleIniProgressHost(JRootPane rootPane,
                                               Consumer<IniLocator.LookupProgress> consumer) {
        rootPane.putClientProperty(CONSOLE_INI_PROGRESS_CONSUMER, consumer);
        Object pending = rootPane.getClientProperty(PENDING_INI_PROGRESS);
        if (pending instanceof IniLocator.LookupProgress) {
            consumer.accept((IniLocator.LookupProgress) pending);
        }
    }

    static void unregisterConsoleIniProgressHost(JFrame frame) {
        frame.getRootPane().putClientProperty(CONSOLE_INI_PROGRESS_CONSUMER, null);
        frame.getRootPane().putClientProperty(PENDING_INI_PROGRESS, null);
    }

    @SuppressWarnings("unchecked")
    private static Consumer<IniLocator.LookupProgress> consoleProgressConsumer(JRootPane rootPane) {
        Object consumer = rootPane.getClientProperty(CONSOLE_INI_PROGRESS_CONSUMER);
        return consumer instanceof Consumer ? (Consumer<IniLocator.LookupProgress>) consumer : null;
    }

    static void publishConsoleIniProgress(JRootPane rootPane, IniLocator.LookupProgress progress) {
        Consumer<IniLocator.LookupProgress> consumer = consoleProgressConsumer(rootPane);
        if (consumer != null) {
            consumer.accept(progress);
        }
    }

    static final class IniLookupProgressDisplay {
        private final JLabel label;
        private final JProgressBar progressBar;
        private final Consumer<IniLocator.LookupProgress> showProgress;
        private final Runnable hideProgress;
        private final Supplier<String> idleStatus;
        private Timer timer;
        private IniLocator.LookupProgress latest;
        private boolean progressShown;

        IniLookupProgressDisplay(JLabel label, JProgressBar progressBar,
                                 Consumer<IniLocator.LookupProgress> showProgress,
                                 Runnable hideProgress, Supplier<String> idleStatus) {
            this.label = label;
            this.progressBar = progressBar;
            this.showProgress = showProgress;
            this.hideProgress = hideProgress;
            this.idleStatus = idleStatus;
        }

        void accept(IniLocator.LookupProgress progress) {
            if (progress.stage == IniLocator.LookupStage.COMPLETE) {
                latest = null;
                if (timer != null) {
                    timer.stop();
                    timer = null;
                }
                progressShown = false;
                label.setText(idleStatus.get());
                setProgressIndeterminate(true);
                hideProgress.run();
                return;
            }

            latest = progress;
            if (progressShown) {
                render(progress);
                showProgress.accept(progress);
            } else if (timer == null) {
                timer = new Timer(INI_LOOKUP_INDICATOR_DELAY_MS, event -> {
                    timer.stop();
                    timer = null;
                    IniLocator.LookupProgress buffered = latest;
                    if (buffered == null) {
                        return;
                    }
                    progressShown = true;
                    render(buffered);
                    showProgress.accept(buffered);
                });
                timer.setRepeats(false);
                timer.start();
            }
        }

        boolean isTimerRunningForTests() {
            return timer != null && timer.isRunning();
        }

        boolean isProgressShown() {
            return progressShown;
        }

        IniLocator.LookupProgress latestProgress() {
            return latest;
        }

        private void render(IniLocator.LookupProgress progress) {
            switch (progress.stage) {
                case BUNDLED_INI:
                    label.setText("Checking bundled INI…");
                    break;
                case CURRENT_DIRECTORY:
                    label.setText("Checking current directory…");
                    break;
                case DRIVE_ROOTS:
                    label.setText(progress.totalRoots <= 0
                        ? "Searching drive roots…"
                        : "Searching drive roots… — " + progress.completedRoots + " of " + progress.totalRoots
                            + " completed (" + progress.activeWorkers + " active)");
                    break;
                case CONSOLE_CACHE_DOWNLOAD:
                    label.setText("Checking console cache / downloading INI…");
                    break;
                case TUNERSTUDIO_CACHE:
                    label.setText("Checking TunerStudio cache…");
                    break;
                case ECU_IMAGE_SIZE:
                    label.setText("Querying ECU filesystem image size…");
                    setProgressIndeterminate(true);
                    break;
                case ECU_IMAGE_DOWNLOAD:
                    label.setText(progress.totalRoots > 0
                        ? String.format("Downloading ECU filesystem image… %d%% (%d / %d bytes)",
                            progress.completedRoots * 100L / progress.totalRoots,
                            progress.completedRoots, progress.totalRoots)
                        : "Downloading ECU filesystem image…");
                    if (progressBar != null && progress.totalRoots > 0) {
                        progressBar.setMinimum(0);
                        progressBar.setMaximum(progress.totalRoots);
                        progressBar.setValue(progress.completedRoots);
                        progressBar.setStringPainted(false);
                        progressBar.setIndeterminate(false);
                    } else {
                        setProgressIndeterminate(true);
                    }
                    break;
                case ECU_IMAGE_VERIFY:
                    label.setText("Verifying ECU filesystem image…");
                    setProgressIndeterminate(true);
                    break;
                case ECU_INI_EXTRACTION:
                    label.setText("Extracting ECU INI…");
                    setProgressIndeterminate(true);
                    break;
                case ECU_INI_LOADING:
                    label.setText("Validating and loading ECU INI…");
                    setProgressIndeterminate(true);
                    break;
                case COMPLETE:
                    break;
                default:
                    throw new IllegalStateException("Unhandled INI lookup stage: " + progress.stage);
            }
        }

        private void setProgressIndeterminate(boolean indeterminate) {
            if (progressBar != null) {
                progressBar.setStringPainted(false);
                progressBar.setIndeterminate(indeterminate);
            }
        }
    }

    private boolean ownsIniRecoveryPort(String port) {
        if (consoleFrameHandoff) {
            return ownsCurrentConsoleRecoveryPort(port, uiContext.getLinkManager().getLastTriedPort());
        }
        PortResult selected = (PortResult) portsComboBox.getComboPorts().getSelectedItem();
        String selectedPort = selected != null
            && (selected.type == SerialPortType.Ecu || selected.type == EcuWithOpenblt)
            ? selected.port : null;
        boolean selectedPortIsPresent = selectedPort != null
            && connectivityContext.getPortScanner().getCurrentHardware().getKnownPorts().stream()
                .anyMatch(knownPort -> selectedPort.equals(knownPort.port)
                    && (knownPort.type == SerialPortType.Ecu || knownPort.type == EcuWithOpenblt));
        boolean initialScanIntent = autoConnectedPort == null && !isProceeding && !selectedPortIsPresent;
        return ManualIniFilePicker.ownsRecoveryPort(port,
            autoConnectedPort == null ? null : autoConnectedPort.port,
            selectedPort, initialScanIntent);
    }

    static boolean ownsCurrentConsoleRecoveryPort(String port, String currentLinkManagerPort) {
        return port != null && Objects.equals(port, currentLinkManagerPort);
    }

    private boolean isExpectedMissingIniClose(String port) {
        LinkManager.MissingIniFailure failure = uiContext.getLinkManager().getMissingIniFailure();
        return failure != null && Objects.equals(failure.port, port);
    }

    /**
     * Flip the root {@link CardLayout}. The frame stays fixed-maximized (#9715), so we relayout
     * the content in place rather than packing/resizing the window.
     */
    JFrame getFrameForTests() {
        return frame;
    }

    private void showCard(String name) {
        CardLayout cl = (CardLayout) rootContent.getLayout();
        cl.show(rootContent, name);
        AutoupdateUtil.trueLayoutAndRepaint(rootContent);
    }

    private void onSplashConnected(PortResult target) {
        if (isProceeding && !offlineConsoleOpen) {
            return;
        }
        if (autoConnectedPort == null || !autoConnectedPort.port.equals(target.port)) {
            // User cancelled or moved on — ignore the late event.
            return;
        }
        if (unsupportedEcuHost.isBlocking()) {
            firstTimeAutoConnect = true;
            onSplashDisconnected();
            return;
        }
        if (offlineConsoleOpen) {
            // [tag:offline_tune] The offline console (already open on the shared uiContext) is now connected
            // via autoConnect.
            // Cache the connected port so the still-running scanner does NOT re-probe it — re-opening the
            // connected port mid-read races the live read and hangs the UI in LOADING. The scanner stays
            // alive (and the splash listener stays registered) so a later disconnect/replug — possibly
            // under a different port name — auto-reconnects (handled via onSplashDisconnected re-arming).
            // Do NOT open a second console.
            log.info("onSplashConnected: offline console online on " + target.port + " — caching port, scanner kept alive");
            connectivityContext.getPortScanner().cachePort(target);
            return;
        }
        connectButton.setText("Connect");
        updateConnectButtonState();
        portsComboBox.getComboPorts().setEnabled(true);
        String launchingMsg = "Connected to " + target.port + " — launching " + UiProperties.getDisplayName() + "…";
        noPortsMessage.setForeground(STATUS_INFO);
        noPortsMessage.setText(launchingMsg);
        noPortsMessage.setVisible(true);
        setIniLookupIdleStatus(launchingMsg);

        // Hand the live LinkManager to firmware-update jobs so they can disconnect/reconnect
        // cleanly instead of closing and re-opening the port from scratch.
        final LinkManager lm = uiContext.getLinkManager();
        startupUpdateActions.setSplashLinkManager(lm);
        selector.setLinkManager(lm);
        selector.apply(connectivityContext.getCurrentHardware());

        maybeAutoCreateTsProject(target);

        continueAfterSplashConnection(uiContext, wizardContainer,
            () -> showCard(CARD_WIZARD), () -> showCard(CARD_STARTUP),
            () -> {
                if (isProceeding) {
                    return;
                }
                if (isAutoConnected(target)) {
                    connect(target);
                } else {
                    showCard(CARD_STARTUP);
                }
            });
    }

    // Kept independent of the frame so the startup wizard handoff can be tested headlessly.
    static void continueAfterSplashConnection(UIContext uiContext, WizardContainer wizardContainer,
                                              Runnable showWizard, Runnable showStartup, Runnable connect) {
        BinaryProtocol connectedProtocol = uiContext.getBinaryProtocol();
        wizardContainer.setOnWizardExit(() -> {
            // Skip and successful save both resume the interrupted handoff, without
            // rechecking the catalog (a skipped field is deliberately still empty).
            // An exit followed by a queued save completion must not hand off twice.
            wizardContainer.setOnWizardExit(null);
            if (ConnectionStatusLogic.INSTANCE.isConnected()
                && connectedProtocol != null
                && uiContext.getBinaryProtocol() == connectedProtocol
                && connectedProtocol.getControllerConfiguration() != null) {
                connect.run();
            } else {
                showStartup.run();
            }
        });
        for (WizardStepDescriptor d : WizardCatalog.standaloneAutoLaunch()) {
            if (!d.applicable.test(uiContext)) continue;
            if (d.needsAttention == null || !d.needsAttention.test(uiContext)) continue;
            if (uiContext.shouldSkipStandaloneWizard(d)) {
                continue;
            }
            WizardStep step = d.factory.apply(uiContext);
            wizardContainer.startSingleStep(step);
            showWizard.run();
            return;
        }
        connect.run();
    }

    private void maybeAutoCreateTsProject(PortResult target) {
        if (!Boolean.parseBoolean(PropertiesHolder.getProperty("auto_create_project", "false"))) {
            return;
        }
        if (target.getCalibrations() == null) {
            return;
        }
        String projectName = PropertiesHolder.getProperty("default_project_name", "rusEFI");
        new Thread(() -> {
            try {
                boolean created = TsProjectCreator.createIfMissing(projectName, target.port, target.getCalibrations());
                log.info(created ? "Auto-created TS project " + projectName : "TS project " + projectName + " already exists, skipping");
            } catch (Exception e) {
                log.warn("Auto-create TS project failed", e);
            }
        }, "Auto-create TS project").start();
    }

    /**
     * Called on the EDT after preparation is accepted, just before an async job starts.
     * Detaches the splash connection listener and decides
     * what to do with the live {@link LinkManager}:
     * <ul>
     *   <li>Firmware jobs ({@link DfuAutoJob}, {@link OpenBltAutoJob}, branch switches): keep the LM alive —
     *       the job owns the disconnect/reconnect lifecycle.</li>
     *   <li>Tune import ({@link ImportTuneJob}): keep the LM alive — the job submits reads and
     *       writes through the executor queue while the pull thread runs.</li>
     *   <li>Any other job: close the LM so the port is released for the job's own connection.</li>
     * </ul>
     */
    static void prepareSplashForJob(AsyncJob job, Runnable releaseConnection) {
        // Automatic firmware jobs must pass eligibility before replacing the live splash listeners.
        if (isFirmwareJob(job)) {
            return;
        }
        releaseConnection.run();
    }

    static boolean isFirmwareJob(AsyncJob job) {
        return job instanceof DfuAutoJob || job instanceof OpenBltAutoJob
            || FirmwareBranchSwitchController.isBranchSwitchJob(job);
    }

    private void releaseSplashConnection() {
        if (autoConnectedPort == null) return;
        log.info("Releasing splash auto-connection before async job");

        Optional<AsyncJob> job = asyncJobExecutor.getJobInProgress();
        boolean isFirmwareJob = job.map(StartupFrame::isFirmwareJob).orElse(false);
        boolean isLiveConnectionJob = job.map(j -> j instanceof ImportTuneJob || j instanceof ExportTuneJob || j instanceof OpenBltSwitchJob).orElse(false);

        // Detach the original splash listener in all cases — the disconnect() inside
        // firmware jobs would fire NOT_CONNECTED and we don't want onSplashDisconnected()
        // to clobber state during an intentional firmware-update sequence.
        if (splashListener != null) {
            ConnectionStatusLogic.INSTANCE.removeListener(splashListener);
            splashListener = null;
        }
        // Clear the LM reference so it is rebuilt fresh after reconnect.
        startupUpdateActions.setSplashLinkManager(null);

        if (isFirmwareJob) {
            // Firmware job owns disconnect/reconnect.  Register a one-shot listener so we
            // re-display "Connected" after the post-flash reconnect fires CONNECTED.
            PortResult savedPort = autoConnectedPort;
            postFlashReconnectListener = new ConnectionStatusLogic.Listener() {
                @Override
                public void onConnectionStatus(boolean isConnected) {
                    if (!isConnected) return;
                    ConnectionStatusLogic.INSTANCE.removeListener(this);
                    if (this == postFlashReconnectListener) postFlashReconnectListener = null;
                    SwingUtilities.invokeLater(() -> {
                        // persistent success/failure indication that outlives the transient status panel (#9832)
                        final UpdateFirmwareResult updateResult = startupUpdateActions.getLastUpdateResult();
                        noPortsMessage.setForeground(updateResult.bannerColor());
                        noPortsMessage.setText(updateResult.bannerText(savedPort.port));
                        noPortsMessage.setVisible(true);
                        connectPanel.setVisible(true);
                        final LinkManager reconnectedLm = uiContext.getLinkManager();
                        autoConnectedPort = savedPort;
                        startupUpdateActions.setSplashLinkManager(reconnectedLm);
                        selector.setLinkManager(reconnectedLm);
                        // Restore the port in the combo so the user can switch if needed.
                        portsComboBox.getComboPorts().removeAllItems();
                        portsComboBox.getComboPorts().addItem(savedPort);
                        portsComboBox.getComboPorts().setSelectedItem(savedPort);
                        // Restore ecuPortToUse so the Upload Tune button is enabled.
                        ecuPortToUse.set(Optional.of(savedPort));
                        startupUpdateActions.refreshButtons();
                    });
                }
            };
            ConnectionStatusLogic.INSTANCE.addListener(postFlashReconnectListener);
            autoConnectedPort = null;
            autoConnectThread = null;
            SwingUtilities.invokeLater(() -> {
                connectButton.setText("Connect");
                connectButton.setEnabled(asyncJobExecutor.isNotInProgress());
                portsComboBox.getComboPorts().setEnabled(asyncJobExecutor.isNotInProgress());
                noPortsMessage.setForeground(STATUS_INFO);
                noPortsMessage.setText("Updating firmware...");
                noPortsMessage.setVisible(true);
            });
            return;
        }

        if (!isLiveConnectionJob) {
            // Non-handoff job: release the port so the job can open it.
            uiContext.getLinkManager().close();
        } else {
            // Tune import/export keeps the LM alive. Save the port so onLiveConnectionJobFinished()
            // can restore the selector LinkManager once the job completes.
            postLiveConnectionJobPort = autoConnectedPort;
        }

        autoConnectedPort = null;
        autoConnectThread = null;
        // Reset UI on the Connect tab so the user sees a normal state after the job finishes.
        SwingUtilities.invokeLater(() -> {
            connectButton.setText("Connect");
            connectButton.setEnabled(asyncJobExecutor.isNotInProgress());
            portsComboBox.getComboPorts().setEnabled(asyncJobExecutor.isNotInProgress());
            noPortsMessage.setForeground(STATUS_INFO);
            noPortsMessage.setText("");
            noPortsMessage.setVisible(false);
        });
    }

    private void onSplashConnected(PortResult target, long attemptGeneration) {
        if (attemptGeneration == splashConnectAttemptGeneration) {
            onSplashConnected(target);
        }
    }

    /**
     * Restores the selector LinkManager after a tune import/export job finishes.
     */
    private void onLiveConnectionJobFinished() {
        final PortResult savedPort = postLiveConnectionJobPort;
        if (savedPort == null) {
            return;
        }
        postLiveConnectionJobPort = null;
        SwingUtilities.invokeLater(() -> {
            final LinkManager lm = uiContext.getLinkManager();
            if (lm.getBinaryProtocol() == null) {
                return;
            }
            selector.setLinkManager(lm);
            selector.apply(connectivityContext.getCurrentHardware());
            autoConnectedPort = savedPort;
            startupUpdateActions.setSplashLinkManager(lm);
            noPortsMessage.setForeground(STATUS_INFO);
            noPortsMessage.setText("Connected to " + savedPort.port + " — click Connect to open " + UiProperties.getDisplayName());
            noPortsMessage.setVisible(true);
        });
    }

    /**
     * Called on the EDT when the ECU drops the connection while still on the splash screen
     * lears splash-owned state so the port combo is repopulated
     * on the next scanner tick and the user can manually pick a port or wait for ECU B.
     */
    private void onSplashDisconnected() {
        splashConnectAttemptGeneration++;
        // A status event may already be queued when the wizard hands off the frame.
        if (isProceeding && !offlineConsoleOpen) {
            return;
        }
        if (splashListener != null) {
            ConnectionStatusLogic.INSTANCE.removeListener(splashListener);
            splashListener = null;
        }
        startupUpdateActions.setSplashLinkManager(null);
        // Sets isStarted=false so the next connect() can create a new LinkManager connector.
        uiContext.getLinkManager().close();
        PortResult invalidatedPort = autoConnectedPort;
        if (autoConnectedPort != null) {
            ManualIniFilePicker.targetLost(autoConnectedPort.port,
                isExpectedMissingIniClose(autoConnectedPort.port));
        }
        if (offlineConsoleOpen && autoConnectedPort != null) {
            // [tag:offline_tune] The offline console is still up. Re-arm scanner-driven auto-connect and
            // let the scanner re-inspect the (now stale) port so the console reconnects when the board
            // comes back — possibly under a different port name (USB re-enumeration).
            firstTimeAutoConnect = true;
        }
        autoConnectedPort = null;
        autoConnectThread = null;
        if (invalidatedPort != null) {
            invalidatePortAndRefresh(connectivityContext.getPortScanner(), invalidatedPort.port,
                this::refreshAfterCanPortInvalidation);
        }
        setIniLookupIdleStatus(SCANNING_FOR_ECU);
        connectButton.setText("Connect");
        updateConnectButtonState();
        portsComboBox.getComboPorts().setEnabled(true);
        // Auto-connect dropped — make sure the user isn't stranded on the scanning animation (#9715).
        revealControls();
    }

    private void onSplashDisconnected(long attemptGeneration) {
        if (attemptGeneration == splashConnectAttemptGeneration) {
            onSplashDisconnected();
        }
    }

    private void onSplashConnectFailed(String msg) {
        splashConnectAttemptGeneration++;
        log.warn("Splash auto-connect failed: " + msg);
        // Remove the listener before calling close() so the NOT_CONNECTED event it emits does
        // not re-trigger onSplashDisconnected() and overwrite the failure message below.
        if (splashListener != null) {
            ConnectionStatusLogic.INSTANCE.removeListener(splashListener);
            splashListener = null;
        }
        // Per design: keep auto-connect gate closed for the rest of the session.
        uiContext.getLinkManager().close();
        PortResult invalidatedPort = autoConnectedPort;
        if (autoConnectedPort != null) {
            ManualIniFilePicker.targetLost(autoConnectedPort.port,
                isExpectedMissingIniClose(autoConnectedPort.port));
        }
        autoConnectedPort = null;
        autoConnectThread = null;
        if (invalidatedPort != null) {
            invalidatePortAndRefresh(connectivityContext.getPortScanner(), invalidatedPort.port,
                this::refreshAfterCanPortInvalidation);
        }
        setIniLookupIdleStatus("Auto-connect failed: " + msg);
        connectButton.setText("Connect");
        updateConnectButtonState();
        portsComboBox.getComboPorts().setEnabled(true);
        noPortsMessage.setForeground(STATUS_ERROR);
        noPortsMessage.setText("Auto-connect failed: " + msg);
        noPortsMessage.setVisible(true);
        // Reveal the connect controls so the user can retry/pick a port (#9715).
        revealControls();
    }

    private void refreshAfterCanPortInvalidation(AvailableHardware hardware) {
        selector.apply(hardware);
        applyKnownPorts(hardware);
    }

    static void invalidatePortAndRefresh(PortScanner scanner, String port,
                                        Consumer<AvailableHardware> refresh) {
        scanner.invalidatePort(port);
        if (LinkManager.PCAN.equals(port) || LinkManager.SOCKET_CAN.equals(port)) {
            // CAN invalidation mutates the current snapshot without notifying scanner listeners.
            refresh.accept(scanner.getCurrentHardware());
        }
    }

    private void onSplashConnectFailed(String msg, long attemptGeneration) {
        if (attemptGeneration == splashConnectAttemptGeneration) {
            onSplashConnectFailed(msg);
        }
    }

    /**
     * Here we listen to keystrokes while console start-up frame is being displayed and if magic "test" word is typed
     * we launch a functional test on real hardware, same as Jenkins runs within continuous integration
     */
    @NotNull
    private KeyListener functionalTestEasterEgg() {
        return new KeyAdapter() {
            private final static String TEST = "test";
            private String recentKeyStrokes = "";

            @Override
            public void keyTyped(KeyEvent e) {
                recentKeyStrokes = recentKeyStrokes + e.getKeyChar();
                if (recentKeyStrokes.toLowerCase().endsWith(TEST) && showTestConfirmation()) {
                    runFunctionalHardwareTest();
                }
            }

            private boolean showTestConfirmation() {
                return JOptionPane.showConfirmDialog(StartupFrame.this.frame, "Want to run functional test? This would freeze UI for the duration of the test",
                        "Better do not run while connected to vehicle!!!", YES_NO_OPTION) == JOptionPane.YES_OPTION;
            }

            private void runFunctionalHardwareTest() {
                boolean isSuccess = HwCiF4Discovery.runHardwareTest();
                JOptionPane.showMessageDialog(null, "Function test passed: " + isSuccess + "\nSee log folder for details.");
            }
        };
    }

    private void restartApplication() {
        // Restarting closes the window too, so offer to save log edits just like windowClosing does.
        if (logViewer != null && !logViewer.confirmExit()) {
            return;
        }
        // Start the replacement before closing anything: if it cannot start, keep this window so
        // the user is not left with no console. The exe fallback has already shown an error then.
        if (!Autoupdate.startUpdatedConsole()) {
            return;
        }
        if (frame.isDisplayable()) {
            disposeFrameAndProceed();
        }
        SimulatorHelper.onWindowClosed();
        System.exit(0);
    }

    private void saveTabIndex() {
        if (outerTabs != null)
            getConfig().getRoot().setProperty(STARTUP_TAB_INDEX, outerTabs.getSelectedIndex());
    }

    /**
     * Tear down everything that drives the splash window — listeners, animations, timers and the
     * port scanner — and persist state, WITHOUT disposing the frame. Used both before disposing the
     * frame ({@link #disposeFrameAndProceed}) and when handing the still-live frame to ConsoleUI for
     * reuse ({@link #connect}, #9715).
     */
    private void prepareForHandoff() {
        isProceeding = true;
        // Detach the splash-scoped connection listener so it doesn't keep mutating this frame's
        // widgets when ConsoleUI (or a reconnect) fires ConnectionStatusLogic events.
        if (splashListener != null) {
            ConnectionStatusLogic.INSTANCE.removeListener(splashListener);
            splashListener = null;
        }
        if (postFlashReconnectListener != null) {
            ConnectionStatusLogic.INSTANCE.removeListener(postFlashReconnectListener);
            postFlashReconnectListener = null;
        }
        saveTabIndex();
        getConfig().save();
        status.stop();
        if (revealControlsTimer != null)
            revealControlsTimer.stop();
        // [tag:better_ux_for_flashing]: keep the port scanner alive through handoff so the live console (its
        // DeviceSessionManager) keeps seeing hotplug / DFU / OpenBLT transitions. The scanner's worker
        // is a daemon thread and the console exits via ExitUtil.exit, so no explicit stop is needed.
        // The splash's own scanner listeners are guarded by isProceeding so they stop mutating the
        // (now-repurposed) splash widgets after handoff.
    }

    public void disposeFrameAndProceed() {
        prepareForHandoff();
        frame.dispose();
    }

    private static boolean applyPortSelectionToUIcontrol(JComboBox<PortResult> comboPorts, List<PortResult> ports) {
        comboPorts.removeAllItems();
        boolean hasEcuOrBootloader = false;
        for (final PortResult port : ports) {
            comboPorts.addItem(port);
            if (port.type == SerialPortType.Ecu ||
                port.type == SerialPortType.EcuWithOpenblt ||
                port.type == SerialPortType.OpenBlt) {
                hasEcuOrBootloader = true;
            }
        }
        String defaultPort = getConfig().getRoot().getProperty(ConsoleUI.PORT_KEY);
        if (!PersistentConfiguration.getBoolProperty(ALWAYS_AUTO_PORT)) {
            comboPorts.setSelectedItem(defaultPort);
        }

        AutoupdateUtil.trueLayoutAndRepaint(comboPorts);
        return hasEcuOrBootloader;
    }

}
