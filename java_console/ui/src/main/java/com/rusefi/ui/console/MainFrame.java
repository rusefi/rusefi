package com.rusefi.ui.console;

import com.rusefi.ui.widgets.QuickAssist;
import com.rusefi.ui.canproxy.CanProxyMode;
import com.rusefi.ui.mcp.McpClientConfig;
import com.rusefi.ui.mcp.McpMode;
import com.rusefi.ui.MessagesPane;
import com.rusefi.ui.widgets.TuningIcons;
import com.rusefi.ui.widgets.tune.IndicatorStripSettings;
import com.rusefi.ui.StripMenus;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.ViewSettings;
import com.devexperts.logging.Logging;
import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.util.SystemInfo;
import com.opensr5.ini.IniFileModel;
import com.rusefi.*;
import com.rusefi.autoupdate.Autoupdate;
import com.rusefi.autoupdate.ConsoleExeFileLocator;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.generated.Integration;
import com.rusefi.core.EngineState;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.SensorSubscription;
import com.rusefi.core.OsUtil;
import com.rusefi.core.io.BoardCompatibility;
import com.rusefi.core.io.ConnectedEcuTarget;
import com.rusefi.core.io.BundleUtil;
import com.rusefi.core.io.FirmwareBranch;
import com.rusefi.core.net.ConnectionAndMeta;
import com.rusefi.core.net.PropertiesHolder;
import com.rusefi.core.ui.AutoupdateUtil;
import com.rusefi.io.*;
import com.rusefi.io.tcp.BinaryProtocolServer;
import com.rusefi.io.tcp.LocalReadOnlyEcuServer;
import com.rusefi.core.FindFileHelper;
import com.rusefi.core.RusEfiSignature;
import com.rusefi.core.SignatureHelper;
import com.rusefi.maintenance.VersionChecker;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.core.ui.FrameHelper;
import com.rusefi.sensor_logs.LoggingProfiles;
import com.rusefi.ui.basic.LoadTuneHelper;
import com.rusefi.ui.basic.ApplicationUpdatePrompt;
import com.rusefi.ui.basic.SoftwareUpdateCoordinator;
import com.rusefi.ui.basic.TunerUpdateButton;
import com.rusefi.ui.basic.TunerUpdateText;
import com.rusefi.ui.basic.TunerUpdateWindow;
import com.rusefi.ui.logview.LogViewerHost;
import com.rusefi.ui.startup.StartupCard;
import com.rusefi.io.UpdateOperationCallbacks.FirmwareProgress;
import com.rusefi.ui.util.URLLabel;
import com.rusefi.util.ExitUtil;
import javax.swing.Action;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.*;
import java.awt.event.ActionListener;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

import static com.devexperts.logging.Logging.getLogging;
import static com.rusefi.core.preferences.storage.PersistentConfiguration.getConfig;
import static com.rusefi.core.net.ConnectionAndMeta.RUSEFI_WIKI_DOWNLOAD_PAGE;

/**
 * @see ConsoleUI
 */
public class MainFrame {
    private static final Logging log = getLogging(Launcher.class);
    private static final String INSTALLER_URL_PROPERTY = "universal_updater_installer_url";

    enum FirmwareUpdateCheckResult {
        AVAILABLE,
        UP_TO_DATE,
        UNABLE_TO_CHECK
    }

    static final class OverlayAction {
        private final String text;
        private final int mnemonic;
        private final Runnable action;

        OverlayAction(String text, int mnemonic, Runnable action) {
            this.text = text;
            this.mnemonic = mnemonic;
            this.action = action;
        }
    }

    static final class FrameOverlay extends JPanel {
        private static final int CARD_MAX_WIDTH = 760;
        private static final int CARD_MARGIN = 56;
        private static final int CARD_PADDING = 32;
        private static final int CARD_MESSAGE_GAP = 24;
        /**
         * Centred, wrapping message: the action buttons below are centred, so a left-aligned
         * message would start at the window edge while the buttons sit in the middle.
         */
        private final JTextPane message = new JTextPane();
        private final JButton[] buttons;
        private final JPanel actionPanel;
        private final JPanel content;
        private final GridBagConstraints contentConstraints;
        // When true the overlay dims the window and floats a compact card, leaving the UI visible
        // behind it (the app's status-overlay look) instead of an opaque full-window takeover.
        private boolean dimmed;

        FrameOverlay(String text, Color color, OverlayAction... actions) {
            super(new GridBagLayout());
            setFocusCycleRoot(true);
            message.setEditable(false);
            message.setOpaque(false);
            message.setFont(message.getFont().deriveFont(Font.BOLD, 32f));
            setMessage(text, color);

            buttons = new JButton[actions.length];
            actionPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 8));
            actionPanel.setOpaque(false);
            for (int i = 0; i < actions.length; i++) {
                OverlayAction action = actions[i];
                JButton button = createLargeButton(action.text);
                button.setMnemonic(action.mnemonic);
                button.addActionListener(e -> action.action.run());
                buttons[i] = button;
                actionPanel.add(button);
            }

            content = new JPanel(new BorderLayout(0, CARD_MESSAGE_GAP));
            content.setBorder(BorderFactory.createEmptyBorder(CARD_PADDING, CARD_PADDING,
                CARD_PADDING, CARD_PADDING));
            content.add(message, BorderLayout.CENTER);
            content.add(actionPanel, BorderLayout.SOUTH);
            contentConstraints = new GridBagConstraints();
            // Let wrapped text use the window width instead of collapsing to its minimum width.
            contentConstraints.weightx = 1;
            contentConstraints.fill = GridBagConstraints.HORIZONTAL;
            add(content, contentConstraints);
        }

        /**
         * Switch to a translucent presentation: dim the whole window and float a compact rounded
         * card so the console stays visible (dimmed) behind the message. The overlay still captures
         * input, so the Close button dismisses it; this matches the mock-up chosen for issue #10219.
         */
        FrameOverlay asDimmedOverlay() {
            dimmed = true;
            setOpaque(false);
            content.setOpaque(false);
            JScrollPane messageScroll = new JScrollPane(message);
            messageScroll.setBorder(null);
            messageScroll.setOpaque(false);
            messageScroll.getViewport().setOpaque(false);
            messageScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            content.add(messageScroll, BorderLayout.CENTER);
            // Compact centered card instead of a full-width band.
            contentConstraints.weightx = 0;
            contentConstraints.fill = GridBagConstraints.NONE;
            remove(content);
            add(content, contentConstraints);
            revalidate();
            repaint();
            return this;
        }

        @Override
        public void doLayout() {
            if (dimmed) {
                int margin = Math.min(CARD_MARGIN, Math.min(getWidth(), getHeight()) / 8);
                int cardWidth = Math.min(CARD_MAX_WIDTH, Math.max(0, getWidth() - 2 * margin));
                // Reserve scrollbar width when measuring wrapped text, even if no scrollbar is needed.
                int textWidth = Math.max(1, cardWidth - 2 * CARD_PADDING - 18);
                // A text component measures its wrapped height only when given a non-zero height.
                message.setSize(textWidth, Short.MAX_VALUE);
                int messageHeight = message.getPreferredSize().height;
                int naturalHeight = 2 * CARD_PADDING + CARD_MESSAGE_GAP
                    + actionPanel.getPreferredSize().height + messageHeight;
                int cardHeight = Math.min(naturalHeight, Math.max(0, getHeight() - 2 * margin));
                content.setPreferredSize(new Dimension(cardWidth, cardHeight));
            }
            super.doLayout();
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (dimmed) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                // Dim the whole window so the UI shows through, then a darker rounded card behind
                // the message for contrast.
                // [tag:fixed_color] a black scrim and card dim the window the same way in every theme
                g2.setColor(new Color(0, 0, 0, 140));
                g2.fillRect(0, 0, getWidth(), getHeight());
                Rectangle b = content.getBounds();
                int pad = 28;
                // [tag:fixed_color] see the scrim above
                g2.setColor(new Color(0, 0, 0, 210));
                g2.fillRoundRect(b.x - pad, b.y - pad, b.width + 2 * pad, b.height + 2 * pad, 28, 28);
                g2.dispose();
            }
            super.paintComponent(g);
        }

        /** Message text of an opaque overlay: plain, good news or a failure [tag:console_theme]. */
        static Color plain() {
            return themed("Console.Overlay.foreground", Color.DARK_GRAY);
        }

        static Color good() {
            return themed("Console.Overlay.good", new Color(0, 128, 0));
        }

        static Color bad() {
            return themed("Console.Overlay.bad", Color.RED.darker());
        }

        private static Color themed(String key, Color fallback) {
            Color color = UIManager.getColor(key);
            return color != null ? color : fallback;
        }

        void setMessage(String text, Color color) {
            message.setText(text);
            StyledDocument document = message.getStyledDocument();
            SimpleAttributeSet centered = new SimpleAttributeSet();
            StyleConstants.setAlignment(centered, StyleConstants.ALIGN_CENTER);
            document.setParagraphAttributes(0, document.getLength(), centered, false);
            message.setForeground(color);
            message.getAccessibleContext().setAccessibleName(text);
        }

        void requestInitialFocus() {
            for (JButton button : buttons) {
                if (button.isVisible()) {
                    button.requestFocusInWindow();
                    return;
                }
            }
        }

        void setActionVisible(int index, boolean visible) {
            buttons[index].setVisible(visible);
            revalidate();
            repaint();
        }

        String getMessageForUnitTest() {
            return message.getText();
        }

        boolean isActionVisibleForUnitTest(int index) {
            return buttons[index].isVisible();
        }

        void actionForUnitTest(int index) {
            buttons[index].doClick();
        }
    }

    private static JButton createLargeButton(String text) {
        JButton button = new JButton(text);
        button.setFont(button.getFont().deriveFont(button.getFont().getSize() * 1.5f));
        button.setMargin(new Insets(10, 24, 10, 24));
        return button;
    }

    @NotNull
    private final ConsoleUI consoleUI;
    private final TabbedPanel tabbedPane;

    /**
     * @see StartupFrame
     */
    private final FrameHelper frame;
    private LocalReadOnlyEcuServer localSupport;
    private LocalSupportPairingDialog supportDialog;
    private Function<JComponent, Runnable> supportPairingHost = panel -> null;
    static final String CAN_PROXY_TEXT = "TunerStudio via CAN Proxy";
    /** [tag:can_tcp_proxy] shown while the ECU is connected through a CAN adapter */
    private final JMenuItem canProxyItem = new JMenuItem(CAN_PROXY_TEXT);
    private CanProxyMode canProxyMode;
    static final String MCP_MODE_TEXT = "Switch to MCP mode";
    /** [tag:mcp_mode] shown while an ECU is connected */
    private final JMenuItem mcpModeItem = new JMenuItem(MCP_MODE_TEXT);
    private McpMode mcpMode;

    public final ConnectionStatusLogic.Listener listener;

    private JMenuItem loadTuneItem;
    private JMenuItem saveTuneItem;
    /** [tag:tune_undo_keys] Edit › Undo / Redo; disabled until the Tuning pane supplies its actions. */
    private final JMenuItem undoItem = new ShortcutShownMenuItem();
    private final JMenuItem redoItem = new ShortcutShownMenuItem();
    private JMenuItem saveTuneAsItem;
    private JMenuItem createRestorePointItem;
    private JMenuItem restorePointsItem;
    private JMenuItem openLogItem;
    /**
     * user experience overview at Autoupdate.java
     */
    private TunerUpdateButton tunerUpdateButton;
    private boolean tunerActionsAllowed = true;
    private JMenuItem checkEcuUpdateItem;
    private JMenuItem updateEcuItem;
    private BinaryLoggingMenu binaryLoggingMenu;
    static final String VIEW_INDICATORS = "Indicators";
    static final String VIEW_TUNING_GAUGES = "Tuning Gauges";
    static final String VIEW_GAUGES_WINDOW = "Gauges in own window";
    static final String VIEW_INDICATORS_POSITION = "Indicators position";
    static final String VIEW_GAUGES_POSITION = "Tuning Gauges position";
    static final String VIEW_SETTINGS_MENU = "Tuning settings menu";
    static final String VIEW_GAUGES_SETTINGS_MENU = "Gauges settings menu";
    static final String VIEW_RESET_LAYOUT = "Reset layout";
    private JMenu toolsMenu;
    private final List<JMenuItem> toolTabItems = new ArrayList<>();
    private boolean toolTabsAllowed = true;
    private ShortcutsDialog shortcutsDialog;
    private TitleBarPanel titleBarPanel;
    private Runnable updateEcuAction;
    private Consumer<Autoupdate.FirmwareArtifacts> checkedFirmwareListener = ignored -> {};
    private BiPredicate<BinaryProtocol, Consumer<FirmwareProgress>> remoteFirmwareUpdateAction;
    /** The exit action, then whether to ask "Close rusEFI Tuner?" when nothing would be lost ([tag:exit_confirm]). */
    private BiConsumer<Runnable, Boolean> exitRequestHandler;
    private LogViewerHost logViewerHost;
    private boolean firmwareUpdateInProgress;
    private boolean updateEcuAvailable;
    private boolean firmwareUpdateCheckInProgress;
    private int firmwareUpdateCheckGeneration;
    private boolean unsupportedEcuBlocking;
    private final UnsupportedEcuCardHost unsupportedEcuHost;
    private final SoftwareUpdateCoordinator softwareUpdateCoordinator;
    private FrameOverlay firmwareUpdateCheckOverlay;
    private FrameOverlay connectionFailureOverlay;
    /** [tag:tune_autosave] The exit prompt or the burn wait, while one is up. */
    private TuneExitDialog exitDialog;
    private boolean installerAnnouncementShown;
    private final JPanel installerBannerHost = new JPanel(new BorderLayout());
    private final JPanel remoteSupportBannerHost = new JPanel(new BorderLayout()) {
        @Override
        protected void paintComponent(Graphics g) {
            g.setColor(StartupCard.themed("Console.Banner.warning.background", new Color(0xfff8e6)));
            g.fillRect(0, 0, getWidth(), getHeight());
        }
    };
    /** [tag:tune_autosave] Offers back the changes the car's autosave holds; hidden when there are none. */
    private final JPanel autosaveBannerHost = new JPanel(new BorderLayout()) {
        @Override
        protected void paintComponent(Graphics g) {
            g.setColor(StartupCard.themed("Console.Banner.warning.background", new Color(0xfff8e6)));
            g.fillRect(0, 0, getWidth(), getHeight());
        }
    };
    private FrameOverlay activeOverlay;
    private FrameOverlay configErrorOverlay;
    private final ConfigErrorOverlayController configErrorController = new ConfigErrorOverlayController(
        this::showConfigErrorOverlay, this::closeConfigErrorOverlay, this::isConfigErrorOverlayDisplaced);
    private SensorCentral.ResponseListenerToken configErrorSubscription;
    // Output-channel polling (which drives the config-error listener) can go quiet while an ECU
    // sits in a config-error state, and TabbedPanel can steal the glass pane at any time. This
    // low-rate EDT timer re-checks the overlay so it heals regardless of the poll cadence.
    private final Timer configErrorHealTimer = new Timer(750, e -> refreshConfigErrorOverlay());
    private final ConnectionStatusLogic.Listener configErrorConnectionListener = connected -> {
        if (!connected) {
            SwingUtilities.invokeLater(() -> configErrorController.update(null, null, false));
        }
    };
    private Component previousGlassPane;
    private boolean previousGlassPaneVisible;
    private Component previousFocusOwner;

    public MainFrame(ConsoleUI consoleUI, TabbedPanel tabbedPane) {
        this(consoleUI, tabbedPane, null, null, idleUpdateCoordinator());
    }

    /**
     * @param reuseFrame when non-null, the console reuses this already-visible, maximized frame
     *                   (handed off from {@link StartupFrame}) instead of creating a new window (#9715).
     */
    public MainFrame(ConsoleUI consoleUI, TabbedPanel tabbedPane, JFrame reuseFrame) {
        this(consoleUI, tabbedPane, reuseFrame, null, idleUpdateCoordinator());
    }

    public MainFrame(ConsoleUI consoleUI, TabbedPanel tabbedPane, JFrame reuseFrame,
                     UnsupportedEcuCardHost unsupportedEcuHost,
                     SoftwareUpdateCoordinator softwareUpdateCoordinator) {
        this.consoleUI = Objects.requireNonNull(consoleUI);
        this.tabbedPane = tabbedPane;
        this.unsupportedEcuHost = unsupportedEcuHost;
        this.softwareUpdateCoordinator = softwareUpdateCoordinator;
        listener = ConnectionStatusLogic.Listener.VOID;
        // reuseFrame == null creates a new window; non-null reuses the splash frame in place (#9715).
        this.frame = new FrameHelper(reuseFrame, JFrame.DO_NOTHING_ON_CLOSE) {
            @Override
            protected void onWindowOpened() {
                log.info("onWindowOpened");
                windowOpenedHandler();
            }

            @Override
            protected void onWindowClosed() {
                // close the port, then the log file
                windowClosedHandler();
                log.info("onWindowClosed");
            }

            @Override
            protected void onWindowClosing() {
                requestExit();
            }
        };

        installerBannerHost.setVisible(false);
        installerBannerHost.setOpaque(false);
        createMenuBar();
        softwareUpdateCoordinator.addListener(this::applySoftwareUpdateState);
        // Keep the error bit in selective output polling on every tab, including after splash hand-off.
        configErrorSubscription = SensorCentral.getInstance().addListener(
            () -> SwingUtilities.invokeLater(this::refreshConfigErrorOverlay),
            new SensorSubscription(BinaryProtocol.CONFIG_ERROR_CHANNEL));
        ConnectionStatusLogic.INSTANCE.addListener(configErrorConnectionListener);
        configErrorHealTimer.setRepeats(true);
        configErrorHealTimer.start();
        if (unsupportedEcuHost != null) {
            unsupportedEcuHost.addBlockingListener(blocking -> {
                unsupportedEcuBlocking = blocking;
                refreshFirmwareUpdateExclusion();
            });
        }
    }

    private static SoftwareUpdateCoordinator idleUpdateCoordinator() {
        return new SoftwareUpdateCoordinator(
            CompletableFuture.completedFuture(Autoupdate.UpdateOutcome.SKIPPED));
    }

    private void createMenuBar() {
        JMenuBar menuBar = new JMenuBar();
        JMenu fileMenu = new JMenu("File");
        fileMenu.setMnemonic(KeyEvent.VK_F);

        loadTuneItem = new JMenuItem(LoadTuneHelper.LOAD_TUNE_TEXT);
        loadTuneItem.setIcon(loadMenuIcon("folder-open"));
        loadTuneItem.setMnemonic(KeyEvent.VK_L);
        loadTuneItem.setEnabled(false);
        fileMenu.add(loadTuneItem);

        saveTuneItem = new JMenuItem(LoadTuneHelper.SAVE_TUNE_TEXT);
        saveTuneItem.setIcon(loadMenuIcon("floppy"));
        saveTuneItem.setMnemonic(KeyEvent.VK_S);
        saveTuneItem.setEnabled(false);
        fileMenu.add(saveTuneItem);

        saveTuneAsItem = new JMenuItem(LoadTuneHelper.SAVE_TUNE_AS_TEXT);
        saveTuneAsItem.setMnemonic(KeyEvent.VK_A);
        saveTuneAsItem.setEnabled(false);
        fileMenu.add(saveTuneAsItem);
        fileMenu.add(autosaveOfflineFileItem(consoleUI.uiContext.tuneAutosaveSettings));
        fileMenu.add(askBeforeClosingItem(consoleUI.uiContext.exitConfirmSettings));

        fileMenu.addSeparator();

        // [tag:restore_points]
        createRestorePointItem = new JMenuItem(LoadTuneHelper.CREATE_RESTORE_POINT_TEXT);
        createRestorePointItem.setMnemonic(KeyEvent.VK_C);
        createRestorePointItem.setEnabled(false);
        fileMenu.add(createRestorePointItem);
        restorePointsItem = new JMenuItem(LoadTuneHelper.RESTORE_POINTS_TEXT);
        restorePointsItem.setMnemonic(KeyEvent.VK_R);
        restorePointsItem.setEnabled(false);
        fileMenu.add(restorePointsItem);

        fileMenu.addSeparator();

        openLogItem = new JMenuItem("Open Data Log…");
        openLogItem.setIcon(loadMenuIcon("view"));
        openLogItem.setMnemonic(KeyEvent.VK_D);
        openLogItem.setToolTipText("Open an .mlg or .msl data log in the Log Viewer tab");
        openLogItem.setEnabled(false);
        fileMenu.add(openLogItem);

        fileMenu.addSeparator();

        fileMenu.add(AppearanceMenu.create(frame.getFrame()));
        fileMenu.addSeparator();

        JMenuItem exitItem = new JMenuItem("Exit");
        exitItem.setIcon(loadMenuIcon("logout"));
        exitItem.setMnemonic(KeyEvent.VK_X);
        exitItem.addActionListener(e -> requestExit());
        fileMenu.add(exitItem);

        menuBar.add(fileMenu);

        JMenu editMenu = new JMenu("Edit");
        editMenu.setMnemonic(KeyEvent.VK_E);
        undoItem.setText("Undo");
        undoItem.setMnemonic(KeyEvent.VK_U);
        undoItem.setEnabled(false);
        editMenu.add(undoItem);
        redoItem.setText("Redo");
        redoItem.setMnemonic(KeyEvent.VK_R);
        redoItem.setEnabled(false);
        editMenu.add(redoItem);
        menuBar.add(editMenu);

        JMenu actionsMenu = new JMenu("Actions");
        actionsMenu.setMnemonic(KeyEvent.VK_A);

        tunerUpdateButton = new TunerUpdateButton(softwareUpdateCoordinator, new TunerUpdateWindow(
            softwareUpdateCoordinator, String.valueOf(Launcher.CONSOLE_VERSION), BundleUtil.readBundleFullNameNotNull().getBranchName(),
            this::restartApplication, () -> tunerActionsAllowed), UiProperties.getDisplayName());

        JMenuItem updateSoftwareItem = new JMenuItem(TunerUpdateText.MENU_UPDATE_SOFTWARE, loadMenuIcon("refresh"));
        updateSoftwareItem.setToolTipText(TunerUpdateText.BUTTON_TOOLTIP);
        updateSoftwareItem.addActionListener(e -> tunerUpdateButton.openWindow());
        actionsMenu.add(updateSoftwareItem);
        actionsMenu.addSeparator();

        checkEcuUpdateItem = new JMenuItem("Compare ECU with Downloaded Firmware…");
        checkEcuUpdateItem.setIcon(loadMenuIcon("refresh"));
        checkEcuUpdateItem.setEnabled(false);
        checkEcuUpdateItem.addActionListener(e -> requestFirmwareUpdateCheck(true));
        actionsMenu.add(checkEcuUpdateItem);

        updateEcuItem = new JMenuItem("No updates available");
        updateEcuItem.setIcon(loadMenuIcon("controller"));
        updateEcuItem.setEnabled(false);
        updateEcuItem.addActionListener(e -> {
            if (updateEcuAction != null) {
                updateEcuAction.run();
            }
        });
        actionsMenu.add(updateEcuItem);

        if (UiProperties.isRemoteConnectionEnabled() && !consoleUI.uiContext.isRemoteOperator()) {
            JMenuItem supportItem = new JMenuItem("Share ECU for Remote Tuning");
            supportItem.addActionListener(e -> showSupport());
            actionsMenu.addSeparator();
            actionsMenu.add(supportItem);
        }

        menuBar.add(actionsMenu);

        binaryLoggingMenu = new BinaryLoggingMenu(consoleUI.uiContext, frame.getFrame(),
                loadMenuIcon("player-play"), loadMenuIcon("player-stop"), loadMenuIcon("view"),
                getConfig().getRoot().getChild("binary_logging"), LoggingProfiles.defaultFolder());
        menuBar.add(binaryLoggingMenu.getMenu());
        // the tabs' status strips each get a Start Data Logging / Stop Logging button and the logging profile
        // choice, driven by this menu
        consoleUI.uiContext.recordButtonFactory = () -> ProfileButton.withRecordButton(binaryLoggingMenu);

        // tool tabs from setToolTabs(), plus Quick Assist on Windows; hidden while there is nothing to open
        toolsMenu = new JMenu("Tools");
        toolsMenu.setMnemonic(KeyEvent.VK_T);
        canProxyItem.setToolTipText("Stop tuning here and let TunerStudio reach the CAN ECU through a local TCP port");
        canProxyItem.addActionListener(e -> startCanProxy());
        mcpModeItem.setToolTipText("Stop tuning here and let an AI assistant reach the ECU through the bundled MCP server");
        mcpModeItem.addActionListener(e -> startMcpMode());
        menuBar.add(toolsMenu);
        rebuildToolsMenu();

        // show/hide parts of the window and choose the edge each strip docks at
        JMenu viewMenu = new JMenu("View");
        viewMenu.setMnemonic(KeyEvent.VK_V);
        IndicatorStripSettings stripSettings = consoleUI.uiContext.indicatorStripSettings;
        JCheckBoxMenuItem indicatorsItem = new JCheckBoxMenuItem(VIEW_INDICATORS, stripSettings.isStripVisible());
        indicatorsItem.setMnemonic(KeyEvent.VK_I);
        indicatorsItem.setToolTipText("Show the indicator strip on the Gauges and Tuning tabs");
        indicatorsItem.addActionListener(e -> stripSettings.setStripVisible(indicatorsItem.isSelected()));
        // the saved preferences are bound after start-up, so follow the setting rather than read it once
        stripSettings.addListener(() -> indicatorsItem.setSelected(stripSettings.isStripVisible()));
        viewMenu.add(indicatorsItem);
        ViewSettings view = consoleUI.uiContext.viewSettings;
        JCheckBoxMenuItem gaugesItem = new JCheckBoxMenuItem(VIEW_TUNING_GAUGES,
            view.isShown(ViewSettings.Part.TUNING_GAUGES));
        gaugesItem.setMnemonic(KeyEvent.VK_G);
        gaugesItem.setToolTipText("Show the row of live values at the top of the Tuning tab");
        gaugesItem.addActionListener(e -> view.setShown(ViewSettings.Part.TUNING_GAUGES, gaugesItem.isSelected()));
        view.addListener(() -> gaugesItem.setSelected(view.isShown(ViewSettings.Part.TUNING_GAUGES)));
        viewMenu.add(gaugesItem);
        // [tag:gauges_window]
        JCheckBoxMenuItem gaugesWindowItem = new JCheckBoxMenuItem(VIEW_GAUGES_WINDOW, view.isGaugesInWindow());
        gaugesWindowItem.setToolTipText("Show the Gauges tab's gauges in a window of their own, e.g. on a second screen");
        gaugesWindowItem.addActionListener(e -> view.setGaugesInWindow(gaugesWindowItem.isSelected()));
        view.addListener(() -> gaugesWindowItem.setSelected(view.isGaugesInWindow()));
        viewMenu.add(gaugesWindowItem);
        JCheckBoxMenuItem validityItem = new JCheckBoxMenuItem("Show invalid gauge overlays", view.isGaugeValidityShown());
        validityItem.setToolTipText("Show Invalid when a gauge's associated <channel>Valid output channel is zero");
        validityItem.addActionListener(e -> view.setGaugeValidityShown(validityItem.isSelected()));
        view.addListener(() -> validityItem.setSelected(view.isGaugeValidityShown()));
        viewMenu.add(validityItem);
        viewMenu.addSeparator();
        JMenu indicatorsPosition = StripMenus.createPositionMenu(VIEW_INDICATORS_POSITION, view,
            ViewSettings.Strip.INDICATORS);
        indicatorsPosition.setToolTipText("Where the indicator strip sits on the Gauges and Tuning tabs");
        viewMenu.add(indicatorsPosition);
        JMenu gaugesPosition = StripMenus.createPositionMenu(VIEW_GAUGES_POSITION, view,
            ViewSettings.Strip.TUNING_GAUGES);
        gaugesPosition.setToolTipText("Where the row of live values sits on the Tuning tab");
        viewMenu.add(gaugesPosition);
        JMenu menuSide = StripMenus.createMenuSideMenu(VIEW_SETTINGS_MENU, view, ViewSettings.Menu.TUNING);
        menuSide.setToolTipText("Which side of the Tuning tab the settings menu is on");
        viewMenu.add(menuSide);
        JMenu gaugesMenuSide = StripMenus.createMenuSideMenu(VIEW_GAUGES_SETTINGS_MENU, view, ViewSettings.Menu.GAUGES);
        gaugesMenuSide.setToolTipText("Which side of the Gauges tab the settings menu is on");
        viewMenu.add(gaugesMenuSide);
        viewMenu.addSeparator();
        JMenuItem resetLayoutItem = new JMenuItem(VIEW_RESET_LAYOUT);
        resetLayoutItem.setToolTipText("Bring the gauges back to their tab, show the indicators and gauges again at the top, and the settings menus on the left");
        resetLayoutItem.addActionListener(e -> resetViewLayout(consoleUI.uiContext));
        viewMenu.add(resetLayoutItem);
        menuBar.add(viewMenu);

        // [tag:tuner_vs_ecu_update_wording] About opens the same tuner window as Actions > Update Software.
        menuBar.add(tunerUpdateButton.createHelpMenu());

        menuBar.add(new MenuBarDivider());

        // The F1 badge replaces the accelerator text, so F1 is bound on the root pane instead
        // of as the item's accelerator; both work while the main window is focused.
        JMenuItem shortcutsItem = new JMenuItem("Shortcuts", new KeyBadgeIcon("F1"));
        shortcutsItem.setHorizontalTextPosition(SwingConstants.LEADING);
        shortcutsItem.setIconTextGap(8);
        shortcutsItem.setToolTipText("Show keyboard shortcuts in a separate window (F1)");
        shortcutsItem.setMaximumSize(shortcutsItem.getPreferredSize());
        shortcutsItem.addActionListener(e -> showShortcutsDialog());
        menuBar.add(shortcutsItem);
        frame.getFrame().getRootPane().registerKeyboardAction(e -> showShortcutsDialog(),
            KeyStroke.getKeyStroke(KeyEvent.VK_F1, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        // FlatLaf embeds the menu bar in the window title bar everywhere except macOS. There the
        // custom title replaces FlatLaf's title text; the glue on both sides centres it.
        if (!SystemInfo.isMacOS) {
            // the product name in the title is the rusEFI Tuner button, with its update badge
            titleBarPanel = new TitleBarPanel(tunerUpdateButton);
            menuBar.add(Box.createHorizontalGlue());
            menuBar.add(titleBarPanel);
            menuBar.add(Box.createHorizontalGlue());
            frame.getFrame().getRootPane().putClientProperty(FlatClientProperties.TITLE_BAR_SHOW_TITLE, false);
        }
        if (titleBarPanel == null) {
            TunerUpdateButton.addToMenuBar(menuBar, tunerUpdateButton);
        }

        frame.getFrame().setJMenuBar(menuBar);
    }

    private void showShortcutsDialog() {
        if (shortcutsDialog == null || !shortcutsDialog.isDisplayable()) {
            shortcutsDialog = new ShortcutsDialog(frame.getFrame());
        }
        shortcutsDialog.setVisible(true);
        shortcutsDialog.toFront();
    }

    /** Thin vertical line separating the menus from Shortcuts. */
    private static class MenuBarDivider extends JComponent {
        private static final Dimension SIZE = new Dimension(13, 18);

        MenuBarDivider() {
            setPreferredSize(SIZE);
            setMinimumSize(SIZE);
            setMaximumSize(SIZE);
            setAlignmentY(CENTER_ALIGNMENT);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Color color = UIManager.getColor("Separator.foreground");
            g.setColor(color != null ? color : Color.LIGHT_GRAY);
            int x = getWidth() / 2;
            int top = (getHeight() - SIZE.height) / 2;
            g.drawLine(x, top, x, top + SIZE.height - 1);
        }
    }

    public void setUpdateEcuAction(Runnable action) {
        this.updateEcuAction = action;
    }

    public void setCheckedFirmwareListener(Consumer<Autoupdate.FirmwareArtifacts> listener) {
        checkedFirmwareListener = listener;
    }

    public void setRemoteFirmwareUpdateAction(
            BiPredicate<BinaryProtocol, Consumer<FirmwareProgress>> action) {
        this.remoteFirmwareUpdateAction = action;
    }

    public void setSupportPairingHost(Function<JComponent, Runnable> host) {
        supportPairingHost = host;
    }

    /** View > Reset layout: every strip shown again, back at the top. */
    static void resetViewLayout(UIContext uiContext) {
        uiContext.viewSettings.resetLayout();
        uiContext.indicatorStripSettings.setStripVisible(true);
    }

    /**
     * Enables File > Open Data Log… and Binary Logging > View Last Log, and reports stopped recordings.
     *
     * @param viewLog          shows a log file in the Log Viewer tab
     * @param chooseAndOpen    shows the Log Viewer tab and its file chooser
     * @param recordingStopped told each stopped recording's file and duration in seconds
     */
    public void setLogViewerActions(Consumer<File> viewLog, Runnable chooseAndOpen,
                                    BiConsumer<File, Double> recordingStopped) {
        for (ActionListener old : openLogItem.getActionListeners()) {
            openLogItem.removeActionListener(old);
        }
        openLogItem.addActionListener(e -> chooseAndOpen.run());
        openLogItem.setEnabled(true);
        binaryLoggingMenu.setViewLogAction(viewLog);
        binaryLoggingMenu.addRecordingStoppedListener(recordingStopped);
    }

    /** The logging profiles data logging records with, shared with the Log Viewer's sidebar. */
    public LoggingProfiles loggingProfiles() {
        return binaryLoggingMenu.profiles();
    }

    /** One Tools menu item per tab kept out of the main tab row; choosing it opens that tab. */
    public void setToolTabs(ToolTabs toolTabs) {
        toolTabItems.clear();
        for (String title : toolTabs.getTitles()) {
            JMenuItem item = new JMenuItem(title);
            item.setIcon(TabbedPanel.loadTabIcon(title));
            item.setMnemonic(title.charAt(0));
            item.setToolTipText("Open the " + title + " tab");
            item.addActionListener(e -> toolTabs.open(title));
            toolTabItems.add(item);
        }
        rebuildToolsMenu();
    }

    /** Tool tab items, then on Windows the Quick Assist item, which stays usable while flashing. */
    private void rebuildToolsMenu() {
        toolsMenu.removeAll();
        for (JMenuItem item : toolTabItems) {
            toolsMenu.add(item);
        }
        toolsMenu.add(canProxyItem);
        toolsMenu.add(mcpModeItem);
        if (OsUtil.isWindows()) {
            if (!toolTabItems.isEmpty()) {
                toolsMenu.addSeparator();
            }
            toolsMenu.add(QuickAssist.createMenuItem(frame.getFrame()));
        }
        updateToolTabItemsEnabled();
    }

    /** [tag:can_tcp_proxy] The proxy item is offered for a connected CAN ECU only. */
    private void updateCanProxyItem() {
        LinkManager linkManager = consoleUI.uiContext.getLinkManager();
        boolean available = CanProxyMode.isAvailable(linkManager.getLastTriedPort(),
            ConnectionStatusLogic.INSTANCE.isConnected()) && !consoleUI.uiContext.isRemoteOperator();
        canProxyItem.setVisible(available || canProxyMode != null);
        canProxyItem.setEnabled(available && canProxyMode == null && mcpMode == null && toolTabsAllowed);
        // [tag:mcp_mode] offered for any connected ECU
        boolean mcpAvailable = McpMode.isAvailable(linkManager.getLastTriedPort(),
            ConnectionStatusLogic.INSTANCE.isConnected()) && !consoleUI.uiContext.isRemoteOperator();
        mcpModeItem.setVisible(mcpAvailable || mcpMode != null);
        mcpModeItem.setEnabled(mcpAvailable && mcpMode == null && canProxyMode == null && toolTabsAllowed);
        boolean anyItem = false;
        for (Component item : toolsMenu.getMenuComponents()) {
            anyItem |= item instanceof JMenuItem && item.isVisible();
        }
        toolsMenu.setVisible(anyItem);
    }

    private void startCanProxy() {
        // [tag:ram_write_mode] the proxy disconnects the console: unwritten tune values first
        consoleUI.uiContext.confirmUnwrittenChanges("start the proxy", this::startCanProxyNow);
    }

    private void startCanProxyNow() {
        LinkManager linkManager = consoleUI.uiContext.getLinkManager();
        String port = linkManager.getLastTriedPort();
        if (canProxyMode != null || !CanProxyMode.isAvailable(port, ConnectionStatusLogic.INSTANCE.isConnected())) {
            return;
        }
        int choice = JOptionPane.showConfirmDialog(frame.getFrame(),
            "Tuning here stops while the proxy runs: " + UiProperties.getDisplayName()
                + " disconnects from the ECU and TunerStudio takes over the CAN adapter.\n"
                + "Changes which are not burned stay in ECU memory only. Start the proxy?",
            CAN_PROXY_TEXT, JOptionPane.OK_CANCEL_OPTION);
        if (choice != JOptionPane.OK_OPTION) {
            return;
        }
        canProxyMode = CanProxyMode.start(port, supportPairingHost, new CanProxyMode.Environment() {
            @Override
            public void disconnectEcu() {
                linkManager.disconnect();
            }

            @Override
            public void reconnectEcu(String canPort) {
                linkManager.execute(() -> linkManager.reconnect(canPort));
            }

            @Override
            public Runnable suspendScanning() {
                return suspendPortScanning();
            }

            @Override
            public com.rusefi.io.IoStream openCanStream(String canPort) throws IOException {
                return com.rusefi.io.tcp.CanTcpProxy.openCanStream(canPort);
            }
        }, () -> {
            canProxyMode = null;
            updateCanProxyItem();
        });
        if (canProxyMode == null) {
            JOptionPane.showMessageDialog(frame.getFrame(), "Close the page which covers the tabs before starting the proxy.");
        }
        updateCanProxyItem();
    }

    private Runnable suspendPortScanning() {
        com.rusefi.PortScanner scanner = consoleUI.getConnectivityContext().getPortScanner();
        try {
            scanner.suspend().await(30, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return scanner::resume;
    }

    private void startMcpMode() {
        // [tag:ram_write_mode] MCP mode disconnects the console: unwritten tune values first
        consoleUI.uiContext.confirmUnwrittenChanges("switch to MCP mode", this::startMcpModeNow);
    }

    private void startMcpModeNow() {
        LinkManager linkManager = consoleUI.uiContext.getLinkManager();
        String port = linkManager.getLastTriedPort();
        if (mcpMode != null || canProxyMode != null
            || !McpMode.isAvailable(port, ConnectionStatusLogic.INSTANCE.isConnected())) {
            return;
        }
        int choice = JOptionPane.showConfirmDialog(frame.getFrame(),
            "Tuning here stops in MCP mode: " + UiProperties.getDisplayName()
                + " disconnects from the ECU so that the MCP server started by your AI assistant can use it.\n"
                + "Changes which are not burned stay in ECU memory only. Switch to MCP mode?",
            MCP_MODE_TEXT, JOptionPane.OK_CANCEL_OPTION);
        if (choice != JOptionPane.OK_OPTION) {
            return;
        }
        mcpMode = McpMode.start(port, supportPairingHost, new McpMode.Environment() {
            @Override
            public void disconnectEcu() {
                linkManager.disconnect();
            }

            @Override
            public void reconnectEcu(String ecuPort) {
                linkManager.execute(() -> linkManager.reconnect(ecuPort));
            }

            @Override
            public Runnable suspendScanning() {
                return suspendPortScanning();
            }

            @Override
            public String clientConfig(String ecuPort) {
                return McpClientConfig.forThisConsole(ecuPort);
            }
        }, () -> {
            mcpMode = null;
            updateCanProxyItem();
        });
        if (mcpMode == null) {
            JOptionPane.showMessageDialog(frame.getFrame(), "Close the page which covers the tabs before switching to MCP mode.");
        }
        updateCanProxyItem();
    }

    private void updateToolTabItemsEnabled() {
        for (JMenuItem item : toolTabItems) {
            boolean remoteMessages = MessagesPane.TITLE.equals(item.getText()) && consoleUI.uiContext.isRemoteOperator()
                && !firmwareUpdateInProgress && !unsupportedEcuBlocking;
            item.setEnabled(toolTabsAllowed || remoteMessages);
        }
        updateCanProxyItem();
    }

    public void setExitRequestHandler(BiConsumer<Runnable, Boolean> exitRequestHandler) {
        this.exitRequestHandler = exitRequestHandler;
    }

    public void setLogViewerHost(LogViewerHost logViewerHost) {
        this.logViewerHost = logViewerHost;
    }

    private void requestExit() {
        requestExit(() -> frame.getFrame().dispose(), true);
    }

    /** @param askToClose [tag:exit_confirm] false when the user already chose to close, e.g. Restart tuner */
    private void requestExit(Runnable exitAction, boolean askToClose) {
        if (firmwareUpdateInProgress) {
            int choice = JOptionPane.showConfirmDialog(
                frame.getFrame(),
                "An ECU update operation is still in progress. Exiting now may leave the ECU unfinished. Exit anyway?",
                "ECU Update In Progress",
                JOptionPane.YES_NO_OPTION,
                JOptionPane.WARNING_MESSAGE
            );
            if (choice != JOptionPane.YES_OPTION) {
                return;
            }
        }
        if (logViewerHost != null && !logViewerHost.confirmExit()) {
            return;
        }
        if (exitRequestHandler == null) {
            exitAction.run();
        } else {
            exitRequestHandler.accept(exitAction, askToClose);
        }
    }


    static FirmwareUpdateCheckResult firmwareUpdateCheckResult(RusEfiSignature ecuSig, String srecName) {
        if (ecuSig == null || srecName == null) {
            return FirmwareUpdateCheckResult.UNABLE_TO_CHECK;
        }
        String identityName = srecName.endsWith(".bin")
            ? srecName.substring(0, srecName.length() - ".bin".length()) + ".srec" : srecName;
        RusEfiSignature srecSig = SignatureHelper.parseSrec(identityName);
        if (srecSig == null
            || !FirmwareBranch.isSameBranch(ecuSig.getBranch(), srecSig.getBranch())
            || (!srecSig.getIsLegacyFormat()
                && !ecuSig.getBundleTarget().equalsIgnoreCase(srecSig.getBundleTarget()))) {
            return FirmwareUpdateCheckResult.UNABLE_TO_CHECK;
        }
        boolean needsUpdate;
        if (!srecSig.getIsLegacyFormat()) {
            needsUpdate = !srecSig.getHash().equals(ecuSig.getHash());
        } else {
            needsUpdate = !ecuSig.getYear().equals(srecSig.getYear())
                || !ecuSig.getMonth().equals(srecSig.getMonth())
                || !ecuSig.getDay().equals(srecSig.getDay());
        }
        return needsUpdate ? FirmwareUpdateCheckResult.AVAILABLE : FirmwareUpdateCheckResult.UP_TO_DATE;
    }

    static boolean needsFirmwareUpdate(RusEfiSignature ecuSig, String srecName) {
        return firmwareUpdateCheckResult(ecuSig, srecName) == FirmwareUpdateCheckResult.AVAILABLE;
    }

    static boolean isFirmwareUpdateConnectionReady(ConnectionStatusValue status) {
        return status == ConnectionStatusValue.CONNECTED;
    }

    private Autoupdate.FirmwareArtifacts checkFirmwareUpdate(String firmwareVersion) {
        log.info("checkFirmwareUpdate: " + firmwareVersion);
        RusEfiSignature ecuSig = SignatureHelper.parse(firmwareVersion);
        if (ecuSig == null) {
            log.info("checkFirmwareUpdate: could not parse ECU signature");
            return null;
        }
        // ECU firmware follows the live ECU channel, not this console's software channel.
        return Autoupdate.downloadFirmwareForBranch(
            ecuSig.asBundleInfo(), percent -> {}, log::info);
    }

    private void requestFirmwareUpdateCheck(boolean userInitiated) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> requestFirmwareUpdateCheck(userInitiated));
            return;
        }
        if (firmwareUpdateCheckInProgress) {
            return;
        }

        BinaryProtocol bp = consoleUI.uiContext.getBinaryProtocol();
        String firmwareVersion = bp == null ? null : bp.signature;
        if (!isFirmwareUpdateConnectionReady(ConnectionStatusLogic.INSTANCE.getValue()) || firmwareVersion == null) {
            applyFirmwareUpdateCheckResult(FirmwareUpdateCheckResult.UNABLE_TO_CHECK);
            if (userInitiated) {
                showFirmwareUpdateCheckOverlay();
                showFirmwareUpdateCheckResult(FirmwareUpdateCheckResult.UNABLE_TO_CHECK, null);
            }
            return;
        }

        firmwareUpdateCheckInProgress = true;
        int generation = ++firmwareUpdateCheckGeneration;
        refreshFirmwareUpdateExclusion();
        if (userInitiated) {
            showFirmwareUpdateCheckOverlay();
        }

        Thread checkThread = new Thread(() -> {
            Autoupdate.FirmwareArtifacts artifacts;
            try {
                artifacts = checkFirmwareUpdate(firmwareVersion);
            } catch (RuntimeException e) {
                log.error("checkFirmwareUpdate failed", e);
                artifacts = null;
            }
            Autoupdate.FirmwareArtifacts completed = artifacts;
            SwingUtilities.invokeLater(() -> completeFirmwareUpdateCheck(
                generation, firmwareVersion, completed, userInitiated));
        }, "firmware-update-check");
        checkThread.setDaemon(true);
        checkThread.start();
    }

    private void completeFirmwareUpdateCheck(int generation, String firmwareVersion,
                                             Autoupdate.FirmwareArtifacts artifacts, boolean userInitiated) {
        if (generation != firmwareUpdateCheckGeneration) {
            return;
        }
        firmwareUpdateCheckInProgress = false;
        BinaryProtocol bp = consoleUI.uiContext.getBinaryProtocol();
        if (!isFirmwareUpdateConnectionReady(ConnectionStatusLogic.INSTANCE.getValue())
            || bp == null
            || !Objects.equals(firmwareVersion, bp.signature)) {
            closeFirmwareUpdateCheckOverlay();
            refreshFirmwareUpdateExclusion();
            return;
        }

        String path = artifacts == null ? null : artifacts.getSrecPath().orElse(artifacts.getBinPath().orElse(null));
        String name = path == null ? null : new File(path).getName();
        FirmwareUpdateCheckResult result = firmwareUpdateCheckResult(SignatureHelper.parse(firmwareVersion), name);
        log.info("checkFirmwareUpdate: srec=" + name + " result=" + result);
        checkedFirmwareListener.accept(result == FirmwareUpdateCheckResult.UNABLE_TO_CHECK ? null : artifacts);
        applyFirmwareUpdateCheckResult(result);
        if (userInitiated && firmwareUpdateCheckOverlay != null) {
            showFirmwareUpdateCheckResult(result, artifacts == null ? null : artifacts.getFailureMessage());
        }
    }

    private void applyFirmwareUpdateCheckResult(FirmwareUpdateCheckResult result) {
        switch (result) {
            case AVAILABLE:
                updateEcuItem.setText("Update ECU Firmware");
                break;
            case UP_TO_DATE:
                updateEcuItem.setText("ECU matches local firmware");
                break;
            default:
                updateEcuItem.setText("Unable to check ECU firmware");
                break;
        }
        setUpdateEcuAvailable(result == FirmwareUpdateCheckResult.AVAILABLE);
    }

    private void showFirmwareUpdateCheckOverlay() {
        closeExitDialog();
        closeConnectionFailureOverlay();
        closeFirmwareUpdateCheckOverlay();
        firmwareUpdateCheckOverlay = new FrameOverlay("Checking ECU firmware...", FrameOverlay.plain(),
            new OverlayAction("Update ECU Firmware", KeyEvent.VK_U, () -> {
                closeFirmwareUpdateCheckOverlay();
                if (updateEcuItem.isEnabled() && updateEcuAction != null) {
                    updateEcuAction.run();
                }
            }), new OverlayAction("Close", KeyEvent.VK_C, this::closeFirmwareUpdateCheckOverlay));
        firmwareUpdateCheckOverlay.setActionVisible(0, false);
        showOverlay(firmwareUpdateCheckOverlay);
    }

    private void closeFirmwareUpdateCheckOverlay() {
        closeOverlay(firmwareUpdateCheckOverlay);
        firmwareUpdateCheckOverlay = null;
    }

    private void showConnectionFailureOverlay(String errorMessage) {
        closeExitDialog();
        closeFirmwareUpdateCheckOverlay();
        closeConnectionFailureOverlay();
        Runnable onDownload = errorMessage.contains(RUSEFI_WIKI_DOWNLOAD_PAGE)
            ? () -> URLLabel.open(RUSEFI_WIKI_DOWNLOAD_PAGE)
            : null;
        connectionFailureOverlay = new FrameOverlay(errorMessage, FrameOverlay.plain(),
            new OverlayAction("Open Download Page", KeyEvent.VK_O, () -> {
                if (onDownload != null) {
                    onDownload.run();
                }
            }),
            new OverlayAction("Close", KeyEvent.VK_C, this::closeConnectionFailureOverlay));
        connectionFailureOverlay.setActionVisible(0, onDownload != null);
        showOverlay(connectionFailureOverlay);
    }

    private void closeConnectionFailureOverlay() {
        closeOverlay(connectionFailureOverlay);
        connectionFailureOverlay = null;
    }

    /**
     * [tag:tune_autosave] The exit prompt for a tune with changes, in a small window over the console: {@code message},
     * {@code detail} saying why, {@code note} in the good-news colour (null for none), then the save, exit and Cancel
     * buttons. Save closes it, then runs {@code saveAndThen} with {@code discardAndExit} for when it worked.
     */
    public void showUnsavedTuneChangesDialog(String message, String detail, String note, String saveText,
                                             String exitText, Consumer<Runnable> saveAndThen,
                                             Runnable discardAndExit) {
        closeFirmwareUpdateCheckOverlay();
        closeConnectionFailureOverlay();
        closeExitDialog();
        exitDialog = new TuneExitDialog(message, detail, note, saveText, () -> saveAndThen.accept(discardAndExit),
            exitText, discardAndExit, () -> { });
        exitDialog.show(frame.getFrame());
    }

    /**
     * [tag:tune_autosave] Exit waits for the running burn: a small window says so, with Cancel to stay.
     *
     * @return closes it; true when it was still up, false when Cancel closed it
     */
    public BooleanSupplier showBurnWaitDialog() {
        closeFirmwareUpdateCheckOverlay();
        closeConnectionFailureOverlay();
        closeExitDialog();
        TuneExitDialog wait = new TuneExitDialog(TuneExitDialog.BURN_WAIT_MESSAGE, TuneExitDialog.BURN_WAIT_DETAIL,
            null, null, null, null, null, () -> { });
        exitDialog = wait;
        wait.show(frame.getFrame());
        return () -> {
            boolean open = wait.isOpen();
            wait.close();
            return open;
        };
    }

    private void closeExitDialog() {
        if (exitDialog != null) {
            exitDialog.close();
            exitDialog = null;
        }
    }

    public void showMessageOverlay(String message) {
        closeFirmwareUpdateCheckOverlay();
        closeConnectionFailureOverlay();
        closeExitDialog();
        FrameOverlay overlay = new FrameOverlay(message, FrameOverlay.plain(),
            new OverlayAction("Close", KeyEvent.VK_C, () -> closeOverlay(activeOverlay)));
        showOverlay(overlay);
    }

    private void refreshConfigErrorOverlay() {
        BinaryProtocol protocol = consoleUI.uiContext.getBinaryProtocol();
        if (!ConnectionStatusLogic.INSTANCE.isConnected() || protocol == null || protocol.isClosed()) {
            configErrorController.update(null, null, false);
            return;
        }
        configErrorController.update(protocol, protocol.getConfigErrorMessage(),
            activeOverlay == null || activeOverlay == configErrorOverlay);
    }

    /**
     * True when we believe the config-error overlay is up but it is not actually on screen: either
     * the frame glass pane is now owned by someone else (see {@link TabbedPanel#installGlassPane()})
     * or it is still our overlay but has been made invisible. Either way it must be re-asserted.
     * {@link javax.swing.JRootPane#setGlassPane} copies the outgoing pane's visibility onto the
     * incoming one, so a swap by TabbedPanel can leave our overlay both displaced and hidden.
     * Tolerates {@code frame == null} in start-up/teardown windows.
     */
    private boolean isConfigErrorOverlayDisplaced() {
        if (configErrorOverlay == null || frame == null || frame.getFrame() == null) {
            return false;
        }
        return frame.getFrame().getGlassPane() != configErrorOverlay || !configErrorOverlay.isVisible();
    }

    private void showConfigErrorOverlay(String message) {
        // Bright red so it stays readable on the dark translucent card, which is black in every theme.
        // [tag:fixed_color]
        configErrorOverlay = new FrameOverlay("Config Error\n\n" + message, new Color(255, 96, 96),
            new OverlayAction("Close", KeyEvent.VK_C, this::closeConfigErrorOverlay)).asDimmedOverlay();
        showOverlay(configErrorOverlay);
    }

    private void closeConfigErrorOverlay() {
        closeOverlay(configErrorOverlay);
        configErrorOverlay = null;
    }


    private void maybeShowInstallerAnnouncement() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(this::maybeShowInstallerAnnouncement);
            return;
        }
        ConnectedEcuTarget connectedTarget = consoleUI.uiContext.getLinkManager().getConnectedEcuTarget();
        String installerUrl = PropertiesHolder.getProperty(INSTALLER_URL_PROPERTY);
        boolean defaultWhiteLabel = ConnectionAndMeta.isDefaultWhitelabel(
            ConnectionAndMeta.getWhiteLabel(ConnectionAndMeta.getProperties()));
        if (!shouldAnnounceInstaller(
            OsUtil.isWindows(),
            isFirmwareUpdateConnectionReady(ConnectionStatusLogic.INSTANCE.getValue()),
            ConsoleExeFileLocator.isRunningFromUnzippedBundle(),
            defaultWhiteLabel,
            connectedTarget.isLiveTargetKnown(),
            installerAnnouncementShown,
            connectedTarget.effectiveTarget(),
            BoardCompatibility.getBoardCompatibility(),
            installerUrl
        )) {
            return;
        }

        installerAnnouncementShown = true;
        showInstallerAnnouncementBanner(installerUrl);
    }

    static boolean shouldAnnounceInstaller(
        boolean windows,
        boolean connectionReady,
        boolean extractedBundle,
        boolean defaultWhiteLabel,
        boolean liveTargetKnown,
        boolean alreadyShown,
        String connectedTarget,
        String compatibility,
        String installerUrl
    ) {
        return windows
            && connectionReady
            && extractedBundle
            && defaultWhiteLabel
            && liveTargetKnown
            && !alreadyShown
            && installerUrl != null
            && !installerUrl.trim().isEmpty()
            && BoardCompatibility.matchesCompatibility(connectedTarget, compatibility);
    }

    private void showInstallerAnnouncementBanner(String installerUrl) {
        JPanel banner = new JPanel(new BorderLayout(12, 0));
        banner.setBackground(FrameOverlay.themed("Console.InstallerBanner.background", new Color(255, 243, 205)));
        banner.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, FrameOverlay.themed("Console.InstallerBanner.borderColor", new Color(180, 140, 50))),
            BorderFactory.createEmptyBorder(6, 12, 6, 6)
        ));

        URLLabel link = new URLLabel(
            "You're running " + UiProperties.getDisplayName() + " from an extracted bundle. Use the " + UiProperties.getDisplayName() + " installer for automatic software and ECU firmware updates.",
            installerUrl
        );
        link.setFont(link.getFont().deriveFont(Font.BOLD));
        banner.add(link, BorderLayout.CENTER);

        JButton close = new JButton("X");
        close.setToolTipText("Dismiss");
        close.setMargin(new Insets(2, 8, 2, 8));
        close.setFocusable(false);
        close.addActionListener(e -> closeInstallerAnnouncementBanner());
        banner.add(close, BorderLayout.EAST);

        installerBannerHost.removeAll();
        installerBannerHost.add(banner, BorderLayout.CENTER);
        installerBannerHost.setVisible(true);
        installerBannerHost.revalidate();
        installerBannerHost.repaint();
    }

    private void closeInstallerAnnouncementBanner() {
        installerBannerHost.setVisible(false);
        installerBannerHost.removeAll();
        installerBannerHost.revalidate();
        installerBannerHost.repaint();
    }

    /**
     * [tag:tune_autosave] Shows the banner offering back an autosave's changes, in place of one shown before.
     * Restore and Restore Points leave hiding it to the caller; Dismiss hides it.
     */
    public void showAutosaveBanner(String title, String detail, Runnable restore, Runnable openRestorePoints,
                                   Runnable dismiss) {
        JLabel heading = new JLabel(title);
        heading.setFont(heading.getFont().deriveFont(Font.BOLD));
        JLabel explanation = new JLabel(detail);
        JPanel text = new JPanel(new GridLayout(0, 1, 0, 2));
        text.setOpaque(false);
        text.add(heading);
        text.add(explanation);
        JButton restoreButton = new JButton("Restore Changes…");
        restoreButton.addActionListener(e -> restore.run());
        JButton pointsButton = new JButton("Restore Points…");
        pointsButton.addActionListener(e -> openRestorePoints.run());
        JButton dismissButton = new JButton("Dismiss");
        dismissButton.setToolTipText("Not offered again; it stays in File › Restore Points");
        dismissButton.addActionListener(e -> {
            hideAutosaveBanner();
            dismiss.run();
        });
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        actions.add(restoreButton);
        actions.add(pointsButton);
        actions.add(dismissButton);
        JPanel contents = new JPanel(new BorderLayout(12, 0));
        contents.setOpaque(false);
        contents.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0,
                StartupCard.themed("Console.InstallerBanner.borderColor", new Color(180, 140, 50))),
            BorderFactory.createEmptyBorder(8, 12, 8, 12)));
        contents.add(text, BorderLayout.CENTER);
        contents.add(actions, BorderLayout.EAST);
        autosaveBannerHost.removeAll();
        autosaveBannerHost.add(contents, BorderLayout.CENTER);
        autosaveBannerHost.setVisible(true);
        autosaveBannerHost.revalidate();
        autosaveBannerHost.repaint();
    }

    public void hideAutosaveBanner() {
        if (!autosaveBannerHost.isVisible()) {
            return;
        }
        autosaveBannerHost.setVisible(false);
        autosaveBannerHost.removeAll();
        autosaveBannerHost.revalidate();
        autosaveBannerHost.repaint();
    }

    boolean isAutosaveBannerShownForTests() {
        return autosaveBannerHost.isVisible();
    }

    static final String AUTOSAVE_OFFLINE_FILE_TEXT = "Auto-save Offline Tune to Its File";

    /**
     * [tag:tune_autosave] File › Auto-save Offline Tune to Its File: follows the setting, which is loaded after the
     * menu is built.
     */
    static JCheckBoxMenuItem autosaveOfflineFileItem(com.rusefi.ui.widgets.tune.TuneAutosaveSettings settings) {
        JCheckBoxMenuItem item = new JCheckBoxMenuItem(AUTOSAVE_OFFLINE_FILE_TEXT, settings.isOfflineFile());
        item.setToolTipText("With no ECU connected, a tune opened from a file is written back to that file a few "
            + "seconds after each edit. Off: only Save writes the file; changes are still kept in Restore Points.");
        item.addActionListener(e -> settings.setOfflineFile(item.isSelected()));
        settings.addListener(() -> SwingUtilities.invokeLater(() -> item.setSelected(settings.isOfflineFile())));
        return item;
    }

    static final String ASK_BEFORE_CLOSING_TEXT = "Ask Before Closing";

    /**
     * [tag:exit_confirm] File › Ask Before Closing: follows the setting, which is loaded after the menu is built and
     * which the confirmation's "Don't ask again" turns off.
     */
    static JCheckBoxMenuItem askBeforeClosingItem(com.rusefi.ui.widgets.tune.ExitConfirmSettings settings) {
        JCheckBoxMenuItem item = new JCheckBoxMenuItem(ASK_BEFORE_CLOSING_TEXT, settings.isAsk());
        item.setToolTipText("Asks \"Close rusEFI Tuner?\" even when everything is burned or saved. Changes that are "
            + "not burned or saved are always asked about.");
        item.addActionListener(e -> settings.setAsk(item.isSelected()));
        settings.addListener(() -> SwingUtilities.invokeLater(() -> item.setSelected(settings.isAsk())));
        return item;
    }

    /**
     * [tag:exit_confirm] "Close rusEFI Tuner?" when nothing would be lost: {@code status} in the good-news colour,
     * {@code detail} (null for none), Cancel, an optional save button ({@code saveText} null for none) and Exit, the
     * default. Exit and save tell {@code dontAskAgain} whether the box was ticked; Cancel leaves the setting.
     */
    public void showCloseConfirmDialog(String status, String detail, String saveText, Consumer<Runnable> saveAndThen,
                                       Runnable exit, Consumer<Boolean> dontAskAgain) {
        closeFirmwareUpdateCheckOverlay();
        closeConnectionFailureOverlay();
        closeExitDialog();
        TuneExitDialog[] dialog = new TuneExitDialog[1];
        dialog[0] = new TuneExitDialog(TuneExitDialog.CLOSE_MESSAGE, detail, status, TuneExitDialog.EXIT, () -> {
            dontAskAgain.accept(dialog[0].isDontAskSelected());
            exit.run();
        }, saveText, () -> {
            dontAskAgain.accept(dialog[0].isDontAskSelected());
            saveAndThen.accept(exit);
        }, () -> { }).noteFirst().withDontAsk();
        exitDialog = dialog[0];
        exitDialog.show(frame.getFrame());
    }

    public JComponent wrapContentWithBanners(JComponent content) {
        JPanel wrapper = new JPanel(new BorderLayout());
        JPanel banners = new JPanel();
        banners.setLayout(new BoxLayout(banners, BoxLayout.Y_AXIS));
        remoteSupportBannerHost.setVisible(false);
        if (consoleUI.uiContext.isRemoteOperator()) {
            installRemoteSupportBanner();
        }
        banners.add(remoteSupportBannerHost);
        autosaveBannerHost.setVisible(false);
        banners.add(autosaveBannerHost);
        banners.add(installerBannerHost);
        wrapper.add(banners, BorderLayout.NORTH);
        wrapper.add(content, BorderLayout.CENTER);
        return wrapper;
    }

    private void installRemoteSupportBanner() {
        JLabel origin = new JLabel("Remote ECU");
        origin.setFont(origin.getFont().deriveFont(Font.BOLD));
        JLabel status = new JLabel(consoleUI.uiContext.getRemoteSupportStatus());
        JButton firmware = new JButton("Request Firmware Update");
        firmware.setEnabled(consoleUI.uiContext.canRequestFirmwareReview());
        firmware.addActionListener(e -> consoleUI.uiContext.requestFirmwareReview());
        JButton detach = new JButton("Disconnect");
        detach.addActionListener(e -> consoleUI.uiContext.closeRemoteSupportSession());
        JButton review = new JButton("Review Pending Changes");
        review.setVisible(false);
        review.addActionListener(e -> consoleUI.reviewPendingRemoteTune());
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        actions.add(firmware);
        actions.add(review);
        actions.add(detach);
        JProgressBar progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        progressBar.setVisible(false);
        JPanel message = new JPanel(new BorderLayout(8, 0));
        message.setOpaque(false);
        message.add(status, BorderLayout.CENTER);
        message.add(progressBar, BorderLayout.EAST);
        JPanel contents = new JPanel(new BorderLayout(12, 0));
        contents.setOpaque(false);
        contents.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));
        contents.add(origin, BorderLayout.WEST);
        contents.add(message, BorderLayout.CENTER);
        contents.add(actions, BorderLayout.EAST);
        remoteSupportBannerHost.add(contents, BorderLayout.CENTER);
        remoteSupportBannerHost.setVisible(true);
        consoleUI.uiContext.addRemoteSupportStatusListener(text -> SwingUtilities.invokeLater(() -> {
            status.setText(text);
            detach.setEnabled(consoleUI.uiContext.hasRemoteSupportSession());
            firmware.setEnabled(consoleUI.uiContext.canRequestFirmwareReview());
            FirmwareProgress progress = consoleUI.uiContext.getRemoteFirmwareProgress();
            progressBar.setVisible(progress != null);
            firmware.setVisible(progress == null);
            review.setVisible(consoleUI.hasPendingRemoteTune());
            BinaryProtocol ecu = consoleUI.uiContext.getBinaryProtocol();
            review.setEnabled(ecu != null && !ecu.isClosed());
            if (progress != null) {
                progressBar.setValue(progress.percent());
            }
            consoleUI.refreshRemoteTuneControls();
        }));
        refreshFirmwareUpdateExclusion();
    }

    private void showOverlay(FrameOverlay overlay) {
        if (overlay != configErrorOverlay) {
            closeConfigErrorOverlay();
        }
        activeOverlay = overlay;
        previousGlassPane = frame.getFrame().getGlassPane();
        previousGlassPaneVisible = previousGlassPane.isVisible();
        previousFocusOwner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        frame.getFrame().setGlassPane(overlay);
        overlay.setVisible(true);
        overlay.requestInitialFocus();
    }

    private void closeOverlay(FrameOverlay overlay) {
        if (overlay == null || activeOverlay != overlay) {
            return;
        }
        if (previousGlassPane != null) {
            frame.getFrame().setGlassPane(previousGlassPane);
            previousGlassPane.setVisible(previousGlassPaneVisible);
        }
        activeOverlay = null;
        previousGlassPane = null;
        previousGlassPaneVisible = false;
        if (previousFocusOwner != null) {
            previousFocusOwner.requestFocusInWindow();
            previousFocusOwner = null;
        }
    }

    private void showFirmwareUpdateCheckResult(FirmwareUpdateCheckResult result, String failureMessage) {
        switch (result) {
            case AVAILABLE:
                firmwareUpdateCheckOverlay.setMessage("ECU firmware update available", FrameOverlay.good());
                firmwareUpdateCheckOverlay.setActionVisible(0, true);
                break;
            case UP_TO_DATE:
                firmwareUpdateCheckOverlay.setMessage("ECU already matches the local firmware image", FrameOverlay.good());
                firmwareUpdateCheckOverlay.setActionVisible(0, false);
                break;
            default:
                firmwareUpdateCheckOverlay.setMessage(failureMessage == null
                    ? "Unable to check ECU firmware" : failureMessage, FrameOverlay.bad());
                firmwareUpdateCheckOverlay.setActionVisible(0, false);
                break;
        }
        firmwareUpdateCheckOverlay.requestInitialFocus();
    }

    /**
     * The tuner's own update is shown by the {@link TunerUpdateButton} in the title and its window, also opened from
     * the Help menu; here the window in use only asks once. [tag:tuner_vs_ecu_update_wording]
     */
    private void applySoftwareUpdateState(SoftwareUpdateCoordinator.State state) {
        switch (state) {
            case AVAILABLE:
                SwingUtilities.invokeLater(() ->
                    ApplicationUpdatePrompt.show(frame.getFrame(), softwareUpdateCoordinator));
                break;
            case RESTART_REQUIRED:
                // [tag:update_restart_prompt] asks once per session, unless the startup window already did
                SwingUtilities.invokeLater(() ->
                    ApplicationUpdatePrompt.showRestart(frame.getFrame(), softwareUpdateCoordinator,
                        this::restartApplication));
                break;
            default:
                break;
        }
    }

    private void restartApplication() {
        // Restart tuner was the choice: only changes at risk are asked about
        requestExit(() -> {
            if (Autoupdate.startUpdatedConsole()) {
                frame.getFrame().dispose();
            } else {
                showMessageOverlay("The updated rusEFI Tuner couldn't be started. Please close it and open it again.");
            }
        }, false);
    }

    private void windowOpenedHandler() {
        setTitle();
        tabbedPane.tabbedPane.addPropertyChangeListener("isUpdating", e -> SwingUtilities.invokeLater(this::setTitle));
        tabbedPane.tabbedPane.addPropertyChangeListener("bootloaderMode", e -> SwingUtilities.invokeLater(this::setTitle));
        // [tag:offline_tune] Refresh the OFFLINE title when offline mode toggles (e.g. Load Tune while
        // disconnected) — otherwise the title would lag until the next connection event. #9730
        consoleUI.uiContext.addOfflineModeListener(o -> SwingUtilities.invokeLater(this::setTitle));
        consoleUI.uiContext.addTuneFileListener(() -> SwingUtilities.invokeLater(this::setTitle));
        // The tab row carries the connection chip; the wizard and rollback screens hide it.
        tabbedPane.tabbedPane.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0) {
                SwingUtilities.invokeLater(this::setTitle);
            }
        });

        ConnectionStatusLogic.INSTANCE.addListener(isConnected -> {
            SwingUtilities.invokeLater(() -> {
                ConnectionStatusValue status = ConnectionStatusLogic.INSTANCE.getValue();
                setTitle();
                updateCanProxyItem();
                // this would repaint status label
                AutoupdateUtil.trueLayoutAndRepaint(tabbedPane.tabbedPane);
                if (isFirmwareUpdateConnectionReady(status)) {
                    if (!consoleUI.uiContext.isRemoteOperator() && shouldSyncEcuTime()) {
                        String isoDateTime = formatEcuDateTime(Instant.now());
                        consoleUI.uiContext.getLinkManager().execute(() -> consoleUI.uiContext.getCommandQueue().write(IoUtil.getSetCommand(Integration.CMD_DATE) +
                                        " " + isoDateTime, CommandQueue.DEFAULT_TIMEOUT,
                                InvocationConfirmationListener.VOID, false));
                    }
                    BinaryProtocol bp = consoleUI.uiContext.getBinaryProtocol();
                    if (!consoleUI.uiContext.isRemoteOperator() && bp != null && bp.signature != null) {
                        maybeShowInstallerAnnouncement();
                        requestFirmwareUpdateCheck(false);
                    }
                } else {
                    firmwareUpdateCheckGeneration++;
                    firmwareUpdateCheckInProgress = false;
                    closeFirmwareUpdateCheckOverlay();
                    binaryLoggingMenu.stop();
                updateEcuItem.setText("No updates available");
                setUpdateEcuAvailable(false);
            }
            binaryLoggingMenu.refresh();
        });
        });

        final LinkManager linkManager = consoleUI.uiContext.getLinkManager();
        BinaryProtocol existingBp = linkManager.getBinaryProtocol();
        boolean alreadyConnected = existingBp != null && existingBp.getControllerConfiguration() != null;
        if (alreadyConnected) {
            // Splash already did connectAndReadConfiguration. Running it again would re-open the
            // already-open serial port and fail. Run only the post-connect setup here.
            ConnectionWatchdog.init(linkManager);
            if (!consoleUI.uiContext.isRemoteOperator()) {
                startLocalSupport(linkManager);
                SwingUtilities.invokeLater(() -> {
                    tabbedPane.logsManager.showContent();
                    new BinaryProtocolServer().start(linkManager);
                });
            } else {
                SwingUtilities.invokeLater(() -> tabbedPane.logsManager.showContent());
            }
            if (!consoleUI.uiContext.isRemoteOperator() && existingBp.signature != null) {
                maybeShowInstallerAnnouncement();
                requestFirmwareUpdateCheck(false);
            }
        } else {
            linkManager.getConnector().connectAndReadConfiguration(new BinaryProtocol.Arguments(true), new ConnectionStatusLogic.Listener() {
                @Override
                public void onConnectionStatus(boolean isConnected) {}

                @Override
                public void onConnectionFailed(String errorMessage) {
                    log.error("onConnectionFailed " + errorMessage);
                    consoleUI.invalidatePort(linkManager.getLastTriedPort());
                    if (unsupportedEcuHost == null
                        || !unsupportedEcuHost.isBlocked(linkManager.getLastTriedPort())) {
                        SwingUtilities.invokeLater(() -> showConnectionFailedDialog(errorMessage));
                    }
                }

                @Override
                public void onConnectionEstablished() {
                    ConnectionWatchdog.init(linkManager);
                    if (!consoleUI.uiContext.isRemoteOperator()) {
                        startLocalSupport(linkManager);
                        SwingUtilities.invokeLater(() -> {
                            // tabbedPane.settingsTab.showContent(linkManager);
                            tabbedPane.logsManager.showContent();
                            /**
                             * todo: we are definitely not handling reconnect properly, no code to shut down old instance of server
                             * before launching new instance
                             */
                            new BinaryProtocolServer().start(linkManager);
                        });
                    } else {
                        SwingUtilities.invokeLater(() -> tabbedPane.logsManager.showContent());
                    }

                }
            });
        }

        consoleUI.uiContext.getLinkManager().getEngineState().registerStringValueAction(Integration.PROTOCOL_VERSION_TAG, new EngineState.ValueCallback<String>() {
            @Override
            public void onUpdate(String firmwareVersion) {
                Launcher.firmwareVersion.set(firmwareVersion);
                setTitle();
                VersionChecker.getInstance().onFirmwareVersion(firmwareVersion);
            }
        });
        binaryLoggingMenu.refresh();
    }

    static boolean shouldSyncEcuTime() {
        return UiProperties.getRemoteRelayUrl() == null;
    }

    static String formatEcuDateTime(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC)
            .format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
    }

    private synchronized void startLocalSupport(LinkManager linkManager) {
        String configuredPort = System.getProperty("rusefi.localSupportPort");
        if (configuredPort == null || localSupport != null) {
            return;
        }
        try {
            int port = Integer.parseInt(configuredPort);
            if (port < 1 || port > 65535) {
                throw new IllegalArgumentException("Invalid local support port");
            }
            localSupport = new LocalReadOnlyEcuServer(linkManager, port);
            log.info("Read-only local ECU support on 127.0.0.1:" + localSupport.getLocalPort());
        } catch (IOException | IllegalArgumentException e) {
            log.warn("Cannot start read-only local ECU support: " + e);
        }
    }

    private void showSupport() {
        if (supportDialog != null) {
            return;
        }
        LinkManager linkManager = consoleUI.uiContext.getLinkManager();
        BinaryProtocol protocol = linkManager.getBinaryProtocol();
        if (protocol == null || protocol.isClosed() || protocol.getControllerConfiguration() == null) {
            JOptionPane.showMessageDialog(frame.getFrame(), "Connect to your ECU before sharing it for remote tuning.");
            return;
        }
        if (firmwareUpdateInProgress || unsupportedEcuBlocking) {
            return;
        }
        String origin = UiProperties.getRemoteRelayUrl();
        if (origin == null) {
            JOptionPane.showMessageDialog(frame.getFrame(),
                "No support relay is configured. Set support_relay_url in shared_io.properties.");
            return;
        }
        String reason = consoleUI.remoteTuningBlockReason();
        if (reason != null) {
            JOptionPane.showMessageDialog(frame.getFrame(), reason);
            return;
        }
        try {
            if (localSupport == null) {
                localSupport = new LocalReadOnlyEcuServer(linkManager, 0);
            }
            URI backend = URI.create(origin);
            supportDialog = new LocalSupportPairingDialog(frame.getFrame(), localSupport, linkManager, consoleUI,
                this::showOwnerSupportBanner, () -> supportDialog = null, remoteFirmwareUpdateAction);
            if (!supportDialog.show(backend, supportPairingHost)) {
                supportDialog = null;
            }
        } catch (IOException | IllegalArgumentException e) {
            JOptionPane.showMessageDialog(frame.getFrame(), "Could not start ECU support: " + e.getMessage());
        }
    }

    private void showOwnerSupportBanner(JComponent banner) {
        if (remoteSupportBannerHost.getComponentCount() == 0
                || remoteSupportBannerHost.getComponent(0) != banner) {
            remoteSupportBannerHost.removeAll();
            if (banner != null) {
                remoteSupportBannerHost.add(banner, BorderLayout.CENTER);
            }
        }
        remoteSupportBannerHost.setVisible(banner != null);
        remoteSupportBannerHost.revalidate();
        remoteSupportBannerHost.repaint();
        consoleUI.refreshRemoteTuneControls();
        refreshFirmwareUpdateExclusion();
    }

    public void setTuneActions(Action loadAction, Action saveAction, Action saveAsAction) {
        loadTuneItem.setAction(loadAction);
        loadTuneItem.setIcon(loadMenuIcon("folder-open"));
        loadTuneItem.setText(LoadTuneHelper.LOAD_TUNE_TEXT);
        loadTuneItem.setMnemonic(KeyEvent.VK_L);
        saveTuneItem.setAction(saveAction);
        saveTuneItem.setIcon(loadMenuIcon("floppy"));
        saveTuneItem.setText(LoadTuneHelper.SAVE_TUNE_TEXT);
        saveTuneItem.setMnemonic(KeyEvent.VK_S);
        saveTuneItem.setToolTipText("Save to the current tune file, or choose one if there is none yet");
        saveTuneAsItem.setAction(saveAsAction);
        saveTuneAsItem.setText(LoadTuneHelper.SAVE_TUNE_AS_TEXT);
        saveTuneAsItem.setMnemonic(KeyEvent.VK_A);
        saveTuneAsItem.setToolTipText("Save the tune to a new file and keep working on that file");
        loadAction.addPropertyChangeListener(e -> refreshActionsAfterActionStateChange(e.getPropertyName()));
        saveAction.addPropertyChangeListener(e -> refreshActionsAfterActionStateChange(e.getPropertyName()));
        saveAsAction.addPropertyChangeListener(e -> refreshActionsAfterActionStateChange(e.getPropertyName()));
        refreshFirmwareUpdateExclusion();
    }

    /**
     * Edit › Undo / Redo: the tune's, showing Ctrl+Z / Ctrl+Y. The keys themselves work where the tune is on
     * screen (Tuning, Gauges, page windows), not from every tab ([tag:tune_undo_keys]).
     */
    public void setEditActions(Action undoAction, Action redoAction) {
        undoItem.setAction(undoAction);
        undoItem.setMnemonic(KeyEvent.VK_U);
        redoItem.setAction(redoAction);
        redoItem.setMnemonic(KeyEvent.VK_R);
    }

    /**
     * File › Create Restore Point… and Restore Points…; disabled like the tune actions while firmware is being
     * updated. [tag:restore_points]
     */
    public void setRestorePointActions(Action createAction, Action listAction) {
        createRestorePointItem.setAction(createAction);
        createRestorePointItem.setText(LoadTuneHelper.CREATE_RESTORE_POINT_TEXT);
        createRestorePointItem.setMnemonic(KeyEvent.VK_C);
        restorePointsItem.setAction(listAction);
        restorePointsItem.setText(LoadTuneHelper.RESTORE_POINTS_TEXT);
        restorePointsItem.setMnemonic(KeyEvent.VK_R);
        restorePointsItem.setToolTipText("Go back to a tune kept before a Burn, Load Tune or firmware update");
        createAction.addPropertyChangeListener(e -> refreshActionsAfterActionStateChange(e.getPropertyName()));
        listAction.addPropertyChangeListener(e -> refreshActionsAfterActionStateChange(e.getPropertyName()));
        refreshFirmwareUpdateExclusion();
    }

    static Icon loadMenuIcon(String name) {
        ImageIcon icon = TuningIcons.load(name);
        if (icon == null) {
            return null;
        }
        return new ImageIcon(icon.getImage().getScaledInstance(18, 18, Image.SCALE_SMOOTH));
    }

    private void refreshActionsAfterActionStateChange(String propertyName) {
        if ("enabled".equals(propertyName)) {
            if (SwingUtilities.isEventDispatchThread()) {
                refreshFirmwareUpdateExclusion();
            } else {
                SwingUtilities.invokeLater(this::refreshFirmwareUpdateExclusion);
            }
        }
    }

    public void setFirmwareUpdateInProgress(boolean firmwareUpdateInProgress) {
        this.firmwareUpdateInProgress = firmwareUpdateInProgress;
        refreshFirmwareUpdateExclusion();
    }

    private void setUpdateEcuAvailable(boolean available) {
        updateEcuAvailable = available;
        refreshFirmwareUpdateExclusion();
    }

    private void refreshFirmwareUpdateExclusion() {
        Action loadAction = loadTuneItem.getAction();
        Action saveAction = saveTuneItem.getAction();
        Action saveAsAction = saveTuneAsItem.getAction();
        boolean applicationActionsAllowed = !firmwareUpdateInProgress && !unsupportedEcuBlocking;
        boolean localTuneReplacementAllowed = applicationActionsAllowed && !consoleUI.uiContext.isRemoteOperator()
            && !consoleUI.uiContext.getLinkManager().isLocalTuneEditingPaused();
        loadTuneItem.setEnabled(localTuneReplacementAllowed && loadAction != null && loadAction.isEnabled());
        saveTuneItem.setEnabled(applicationActionsAllowed && saveAction != null && saveAction.isEnabled());
        saveTuneAsItem.setEnabled(applicationActionsAllowed && saveAsAction != null && saveAsAction.isEnabled());
        Action restorePointAction = createRestorePointItem.getAction();
        createRestorePointItem.setEnabled(localTuneReplacementAllowed && restorePointAction != null
            && restorePointAction.isEnabled());
        Action restorePointsAction = restorePointsItem.getAction();
        restorePointsItem.setEnabled(localTuneReplacementAllowed && restorePointsAction != null
            && restorePointsAction.isEnabled());
        boolean firmwareActionsAllowed = localTuneReplacementAllowed;
        // the menu item only opens the rusEFI Tuner window; Download and Restart there wait for the ECU operation
        tunerActionsAllowed = firmwareActionsAllowed;
        tunerUpdateButton.getWindow().refreshActions();
        // DevicePane disables these tabs while flashing; a tab opened now would miss that
        toolTabsAllowed = firmwareActionsAllowed;
        updateToolTabItemsEnabled();
        BinaryProtocol bp = consoleUI.uiContext.getBinaryProtocol();
        boolean firmwareConnectionReady = isFirmwareUpdateConnectionReady(ConnectionStatusLogic.INSTANCE.getValue());
        checkEcuUpdateItem.setEnabled(firmwareActionsAllowed
            && !firmwareUpdateCheckInProgress
            && firmwareConnectionReady
            && bp != null
            && bp.signature != null);
        updateEcuItem.setEnabled(firmwareActionsAllowed
            && !firmwareUpdateCheckInProgress
            && firmwareConnectionReady
            && updateEcuAvailable);
    }

    public FrameHelper getFrame() {
        return frame;
    }

    private void setTitle() {
        String softwareVersion = Launcher.CONSOLE_VERSION + " · console "
            + BundleUtil.readBundleFullNameNotNull().getBranchName();
        String consoleVersion = UiProperties.getDisplayName() + " " + softwareVersion;
        String frameTitle;
        // the title bar shows the same state as short labels; the full text stays in its tooltip
        java.util.List<String> chips;
        String connectedBranch = null;
        Object bootloaderMode = tabbedPane.tabbedPane.getClientProperty("bootloaderMode");
        boolean connectionChipShown = tabbedPane.tabbedPane.isShowing();
        if (Boolean.TRUE.equals(tabbedPane.tabbedPane.getClientProperty("isUpdating"))) {
            frameTitle = "UPDATING " + consoleVersion;
            chips = java.util.Collections.singletonList("UPDATING");
        } else if (bootloaderMode != null) {
            // Board sitting in a bootloader [tag:better_ux_for_flashing] — not connected, but not a plain "disconnected" state.
            frameTitle = bootloaderMode + " BOOTLOADER " + consoleVersion;
            chips = connectionStateChip(bootloaderMode + " BOOTLOADER", connectionChipShown);
        } else if (ConnectionStatusLogic.INSTANCE.isConnected()) {
            BinaryProtocol bp = consoleUI.uiContext.getBinaryProtocol();
            String signature = bp == null ? "not loaded" : bp.signature;
            RusEfiSignature ecuSignature = SignatureHelper.parse(signature);
            connectedBranch = ecuSignature == null || bp.isClosed()
                || !isFirmwareUpdateConnectionReady(ConnectionStatusLogic.INSTANCE.getValue())
                ? null : ecuSignature.getBranch();
            frameTitle = consoleVersion + "; firmware=" + Launcher.firmwareVersion.get() + "@" + consoleUI.getPort() + " " + signature;
            chips = java.util.Arrays.asList(TitleBarPanel.firmwareLabel(signature),
                TitleBarPanel.connectionLabel(Launcher.firmwareVersion.get(), consoleUI.getPort()));
        } else if (consoleUI.uiContext.isOfflineMode()) {
            // [tag:offline_tune] no ECU — title reflects the loaded tune's signature
            IniFileModel ini = consoleUI.uiContext.iniFileState.getIniFileModel();
            String signature = ini != null ? ini.getSignature() : "no INI";
            frameTitle = "OFFLINE " + consoleVersion + " " + signature;
            chips = new java.util.ArrayList<>(connectionStateChip("OFFLINE", connectionChipShown));
            chips.add(TitleBarPanel.firmwareLabel(signature));
        } else {
            frameTitle = "DISCONNECTED " + consoleVersion;
            chips = connectionStateChip("DISCONNECTED", connectionChipShown);
        }
        String tuneFile = tuneFileLabel(consoleUI.uiContext.getTuneFilePath());
        if (tuneFile != null && !Boolean.TRUE.equals(tabbedPane.tabbedPane.getClientProperty("isUpdating"))
                && bootloaderMode == null) {
            // first, so a narrow title bar drops the firmware and port labels before the file name
            frameTitle = tuneFile + " - " + frameTitle;
            chips = new java.util.ArrayList<>(chips);
            chips.add(0, tuneFile);
        }
        frame.getFrame().setTitle(frameTitle);
        if (titleBarPanel != null) {
            titleBarPanel.setConnectedBranch(connectedBranch);
            titleBarPanel.update(softwareVersion, chips, frameTitle);
        }
    }

    /**
     * The title bar's chip for a connection state the top-right connection chip also shows
     * (offline, disconnected, bootloader): none while that chip is on screen, so the state appears
     * once; the chip itself while the wizard or rollback screen hides the tab row and its chip.
     * The window title, used by the taskbar, keeps the state either way.
     */
    static java.util.List<String> connectionStateChip(String state, boolean connectionChipShown) {
        return connectionChipShown ? java.util.Collections.emptyList() : java.util.Collections.singletonList(state);
    }

    /** "base.msq" for the title bar; null when no tune file is loaded. */
    static String tuneFileLabel(String tuneFilePath) {
        if (tuneFilePath == null || tuneFilePath.isEmpty()) {
            return null;
        }
        return new java.io.File(tuneFilePath).getName();
    }

    private void showConnectionFailedDialog(String errorMessage) {
        showConnectionFailureOverlay(errorMessage);
    }

    private void windowClosedHandler() {
        if (consoleUI.uiContext.isRemoteOperator()) {
            consoleUI.uiContext.closeRemoteSupportSession();
        }
        if (supportDialog != null) {
            supportDialog.close();
        }
        if (localSupport != null) {
            localSupport.close();
        }
        consoleUI.closeAssistant();
        configErrorSubscription.remove();
        configErrorHealTimer.stop();
        ConnectionStatusLogic.INSTANCE.removeListener(configErrorConnectionListener);
        /**
         * looks like reconnectTimer in {@link com.rusefi.ui.RpmPanel} keeps AWT alive. Simplest solution would be to 'exit'
         */
        SimulatorHelper.onWindowClosed();
        Node root = getConfig().getRoot();
        root.setProperty("version", Launcher.CONSOLE_VERSION);
        SavedTab.save(root, tabbedPane.tabbedPane);
        consoleUI.uiContext.DetachedRepositoryINSTANCE.saveConfig();
        getConfig().save();
        binaryLoggingMenu.stop();
        BinaryProtocol bp = consoleUI.uiContext.getBinaryProtocol();
        if (bp != null && !bp.isClosed())
            bp.close(); // it could be that serial driver wants to be closed explicitly
        ExitUtil.exit("windowClosedHandler", 0);
    }
}
