package com.rusefi.ui;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageMetaVersion0_0;
import com.opensr5.ConfigurationImageWithMeta;
import com.opensr5.ini.EventTriggerModel;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileModel;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.SensorSubscription;
import com.rusefi.maintenance.OfflineEditMigration;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.widgets.StripBar;
import com.rusefi.ui.widgets.TextGaugeStrip;
import com.rusefi.ui.widgets.SegmentedControl;
import com.rusefi.ui.widgets.StatusPanel;
import com.rusefi.ui.widgets.tune.CalibrationDialogWidget;
import com.rusefi.ui.widgets.tune.CalibrationPanelWorkspace;
import com.rusefi.ui.widgets.tune.IndicatorStrip;
import com.rusefi.ui.widgets.tune.PinoutLink;
import com.rusefi.ui.widgets.tune.RestorePointsWindow;
import com.rusefi.util.RestorePointStore;
import com.rusefi.ui.basic.LoadTuneHelper;
import com.rusefi.ui.widgets.tune.MainMenuTreeWidget;
import com.rusefi.ui.widgets.tune.SettingHelpCard;
import com.rusefi.ui.widgets.tune.TuningStyle;
import com.rusefi.ui.widgets.tune.TuningToolbarWidget;

import com.devexperts.logging.Logging;
import com.rusefi.ui.basic.TuneOperationStatusPanel;
import com.rusefi.ui.console.MainFrame;

import javax.swing.*;
import javax.swing.Action;
import java.awt.*;
import java.util.List;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Andrey Belomutskiy, (c) 2013-2026
 */
public class TuningPane {
    private static final int MENU_WIDTH = 360;
    private static final Logging log = Logging.getLogging(TuningPane.class);
    private static final String TUNING_CARD = "tuning";
    private static final String LOAD_CARD = "load";
    /** Tuning setting: how setting help is offered, a {@link SettingHelpCard.Mode} name. */
    static final String HELP_MODE = "help_mode";

    private final JPanel content = new JPanel(new CardLayout());
    private final JPanel tuningContent = new JPanel(new BorderLayout());
    /** The toolbar, then the strips docked at the top. */
    private final JPanel northPanel = new JPanel();
    /** The strips docked at the bottom. */
    private final StripBar southBar = new StripBar();
    /** The strips docked at the left and right, outside the settings menu and the work area. */
    private final StripBar westBar = new StripBar(BoxLayout.X_AXIS);
    private final StripBar eastBar = new StripBar(BoxLayout.X_AXIS);
    /** The settings menu and the work area; which one is left follows View > Tuning settings menu. */
    private final SideMenuSplit menuSplit;
    private final JSplitPane splitPane;
    private StripDragLayer dragUi;
    /** This tab's copies of the strips, as the windows of detached strips see them. */
    private final StripWindows.Host indicatorsHost = new StripWindows.Host() {
        @Override
        public JComponent getStripContent() {
            return indicatorStrip.getContent();
        }

        @Override
        public void hostingChanged() {
            applyStripActivity();
        }

        @Override
        public StripDragLayer getDropTarget() {
            return dragUi;
        }
    };
    private final StripWindows.Host gaugesHost = new StripWindows.Host() {
        @Override
        public JComponent getStripContent() {
            return gaugeStrip.getContent();
        }

        @Override
        public void hostingChanged() {
            applyStripActivity();
        }

        @Override
        public void fitWindow(int width) {
            gaugeStrip.fitWidth(width);
        }

        /** The window's size is the cards' size, and their numbers grow with it. */
        @Override
        public boolean fillsWindowHeight() {
            return true;
        }

        @Override
        public StripDragLayer getDropTarget() {
            return dragUi;
        }
    };
    private final UIContext uiContext;
    private final MainMenuTreeWidget left;
    private final TuningToolbarWidget toolbar;
    private RestorePointsWindow restorePointsWindow;
    private final Action restorePointsAction = new AbstractAction(LoadTuneHelper.RESTORE_POINTS_TEXT) {
        @Override
        public void actionPerformed(java.awt.event.ActionEvent e) {
            openRestorePoints();
        }
    };
    private final TuneOperationStatusPanel loadStatusCard;
    private final CalibrationDialogWidget right;
    private final CalibrationPanelWorkspace workspace;
    private TextGaugeStrip gaugeStrip;
    /** Accumulated tune edits across all dialogs for this session. Field so offline seeding can set it. */
    private final AtomicReference<ConfigurationImage> sessionImage = new AtomicReference<>();
    /**
     * [tag:ve_burn] The link {@link #sessionImage} was read from or written to, never just the one connected now; null
     * for a tune that belongs to none. On the EDT.
     */
    private BinaryProtocol tuneLink;
    /** Single-element holder for the currently displayed menu key. Field so the connect handler can access it. */
    private final AtomicReference<String> currentKey = new AtomicReference<>();
    /** [tag:unburned_marks] Re-marks the menu pages whenever the tune being edited is replaced. */
    private final Consumer<ConfigurationImage> unburnedTreeListener = image -> {
        if (SwingUtilities.isEventDispatchThread()) {
            refreshUnburnedTree();
        } else {
            SwingUtilities.invokeLater(this::refreshUnburnedTree);
        }
    };
    /** [tag:offline_tune] The .ini the offline tune was loaded with — used to migrate edits if a different-signature ECU connects. */
    private IniFileModel offlineIni;
    /** The connection that supplied the tune, even after the link manager has replaced it. */
    private BinaryProtocol workingProtocol;
    private volatile boolean firmwareUpdateInProgress;
    /** Fired by the "Show on connector" button beside a pin-enum field. Wired from ConsoleUI after construction. */
    private PinoutLink navigateToPinout;
    private Runnable showTuningTab = () -> { };
    private SensorCentral.ResponseListenerToken eventTriggerToken;
    private IndicatorStrip indicatorStrip;
    private final Runnable viewListener = this::applyViewSettings;
    static final String HIDE_GAUGES = "Hide gauges";
    static final String HIDE_GAUGES_TOOLTIP = "Hide these live values (View > Tuning Gauges shows them again)";
    private ConnectionStatusLogic.Listener connectionStatusListener;
    private boolean active;
    private boolean destroyed;

    public TuningPane(UIContext uiContext) {
        this(uiContext, null, null);
    }

    public TuningPane(UIContext uiContext, Node config) {
        this(uiContext, null, config);
    }

    /**
     * @param uiContext       live context (BinaryProtocol, LinkManager)
     * @param initialBaseline optional baseline image for discard (used in offline mode when a tune is pre-loaded)
     */
    public TuningPane(UIContext uiContext, ConfigurationImage initialBaseline, Node config) {
        this.uiContext = uiContext;
        left = new MainMenuTreeWidget(uiContext);

        workspace = new CalibrationPanelWorkspace(uiContext,
            config == null ? null : config.getChild(CalibrationPanelWorkspace.CONFIG_KEY),
            config == null ? null : config.getChild("table_orientation"));
        right = workspace.getPrimary();

        ConfigurationImage baseline = initialBaseline;
        BinaryProtocol initialBp = uiContext.getBinaryProtocol();
        if (baseline == null && initialBp != null && initialBp.getControllerConfiguration() != null) {
            baseline = initialBp.getControllerConfiguration().clone();
            tuneLink = initialBp;
        }
        if (baseline != null) {
            left.refreshExpressions(baseline);
        }
        StatusPanel loadStatusPanel = new StatusPanel(250);
        loadStatusCard = new TuneOperationStatusPanel(loadStatusPanel, this::showTuningContent);
        toolbar = new TuningToolbarWidget(
            uiContext,
            right,
            currentKey,
            sessionImage,
            baseline,
            loadStatusPanel,
            () -> {
                showTuningTab.run();
                showLoadProgress();
            },
            failed -> {
                showTuningTab.run();
                if (failed == null) {
                    showTuningContent();
                } else {
                    showLoadResult(failed);
                }
            }
        );

        // [tag:restore_points] the Burn note's link
        toolbar.setShowRestorePoints(this::openRestorePoints);

        if (config != null) {
            gaugeStrip = new TextGaugeStrip(uiContext, config.getChild("gauge_strip"));
        }

        left.getContentPane().setMinimumSize(new Dimension(180, 0));
        // [tag:menu_side_width]
        menuSplit = new SideMenuSplit(left.getContentPane(), workspace.getContent(), MENU_WIDTH,
            left::setSeparatorOnRight);
        splitPane = menuSplit.getSplitPane();

        left.setOnSelect(subMenu -> {
            BinaryProtocol bp = uiContext.getBinaryProtocol();
            ConfigurationImage ecuImage = (bp != null) ? bp.getControllerConfiguration() : null;
            // [tag:offline_tune] Offline mode has no ECU image; fall back to the session image seeded
            // from the loaded tune. Bail only if we have neither source — else the right pane stays blank.
            if (ecuImage == null && sessionImage.get() == null) {
                return;
            }

            // [tag:setting_entry_accept] a click on the menu can rebuild the page before the field's focus-lost
            toolbar.acceptTypedSetting();
            // Flush any in-progress debounce window before loading a new section.
            toolbar.flushBeforeNavigate();

            // On first navigation, seed the session image from the live ECU state.
            // On subsequent navigations, carry forward whatever the user has edited so far
            // so that changes made in dialogs, tables, or curves are not lost when opening another.
            ConfigurationImage pending = right.getWorkingImage();
            if (pending != null) {
                sessionImage.set(pending);
            } else if (sessionImage.get() == null) {
                sessionImage.set(ecuImage.clone());
                tuneLink = bp;
            }

            currentKey.set(subMenu.getKey());
            right.update(subMenu.getKey(), uiContext.iniFileState.getIniFileModel(), sessionImage.get());
        });
        // a setting found by the menu search: its page is shown now, the row is laid out on the next event
        left.setOnSelectField(fieldKey -> SwingUtilities.invokeLater(() -> right.highlightField(fieldKey)));

        // All edit events (dialog fields, table cells, curve drags) flow through onConfigChange.
        // A text field fires once its value is accepted ([tag:setting_entry_accept]).
        // [tag:undo_boundary] one-shot table operations end the current undo step before and after
        workspace.setOnUndoBoundary(toolbar::flushBeforeNavigate);
        workspace.setUndoKeys(toolbar::installUndoKeys);
        workspace.setOnConfigChange(image -> {
            if (!uiContext.getLinkManager().canEditRemoteTune() || toolbar.isReviewInProgress()) {
                SwingUtilities.invokeLater(() -> {
                    if (!destroyed) {
                        right.update(currentKey.get(), uiContext.iniFileState.getIniFileModel(), sessionImage.get());
                    }
                });
                return;
            }
            toolbar.onEdit(sessionImage.get());
            // Clone because workingImage is mutated in-place by further edits.
            sessionImage.set(image.clone());
            // onEdit refreshed the label before the edit was stored; count this edit too
            toolbar.refreshState();
            left.refreshExpressions(image);
            uiContext.fireConfigImageChanged(image);
        });

        // The "Show on connector" button on a pin-enum combo fires the current value upward.
        workspace.setOnShowInPinout(PinoutLink.forwarding(() -> navigateToPinout));
        // [tag:settings_summary_line] a setting named in a page's summary line opens where it is edited
        workspace.setSettingPageFinder(left::findPageWithField);

        // [tag:unburned_marks] settings that differ from the last burned (or loaded) tune are marked
        workspace.setBurnedImage(toolbar::getBaselineImage);
        toolbar.setOnBaselineChanged(() -> {
            workspace.refreshUnburnedMarks();
            refreshUnburnedTree();
        });
        // [tag:ram_write_mode] in Manual write mode, values ECU RAM does not have yet are outlined
        workspace.setRamImage(toolbar::getRamImageForMarks);
        toolbar.setOnRamChanged(() -> {
            if (!destroyed) {
                workspace.refreshUnburnedMarks();
            }
        });
        // disconnecting, reconnecting or starting the CAN proxy asks about them first
        uiContext.setUnwrittenChangesGate(toolbar::confirmUnwrittenThen);
        // every edit, undo, redo, discard and Pinout assignment announces the replaced tune here
        uiContext.addConfigImageListener(unburnedTreeListener);
        // offline the reference is the loaded tune: "Loaded: 440" instead of "Burned: 440"
        uiContext.addOfflineModeListener(offline -> SwingUtilities.invokeLater(() -> {
            if (!destroyed) {
                workspace.refreshUnburnedMarks();
            }
        }));

        // Per-trigger edge-detection state: maps trigger index → previous boolean value.
        // ConcurrentHashMap because onSensorUpdate runs on the protocol thread while
        // the disconnect handler clears it from the EDT.
        final ConcurrentHashMap<Integer, Boolean> triggerPrevValues = new ConcurrentHashMap<>();

        SensorCentral.ResponseListener eventTriggerListener = () -> {
            IniFileModel ini = uiContext.iniFileState.getIniFileModel();
            if (ini == null) return;
            List<EventTriggerModel> triggers = ini.getEventTriggers();
            if (triggers.isEmpty()) return;
            BinaryProtocol bp = uiContext.getBinaryProtocol();
            if (bp == null || uiContext.isOfflineMode() || uiContext.isTuneReviewInProgress()) {
                return;
            }

            Map<String, Double> channels = SensorCentral.getInstance().getOutputChannelMap();

            for (int i = 0; i < triggers.size(); i++) {
                EventTriggerModel trigger = triggers.get(i);
                Double val = ExpressionEvaluator.tryEvaluateWithContext(trigger.getExpression(), channels);
                boolean current = val != null && val != 0.0;
                Boolean prev = triggerPrevValues.put(i, current);
                if (prev == null) {
                    // First observed frame: initialize state without firing.
                    continue;
                }
                if (!prev && current) {
                    final int page = trigger.getPage();
                    log.info("EventTrigger fired: page=" + page + " expr=[" + trigger.getExpression() + "]");
                    if (page == 1) {
                        final int pageSize = ini.getMetaInfo().getPageSize(0);
                        final String signature = ini.getMetaInfo().getSignature();
                        uiContext.getLinkManager().submit(() -> {
                            log.info("EventTrigger: reading page 1 from ECU");
                            ConfigurationImageWithMeta result = bp.readFullImageFromController(
                                    new ConfigurationImageMetaVersion0_0(pageSize, signature));
                            if (result.isEmpty()) {
                                log.error("EventTrigger: page 1 read returned empty — refresh aborted");
                                return;
                            }
                            ConfigurationImage newImage = result.getConfigurationImage();
                            if (bp != uiContext.getBinaryProtocol() || bp.isClosed()
                                    || uiContext.isOfflineMode() || uiContext.isTuneReviewInProgress()) {
                                return;
                            }
                            bp.setConfigurationImage(newImage);
                            log.info("EventTrigger: page 1 refreshed successfully");
                            SwingUtilities.invokeLater(() -> {
                                if (destroyed || bp != workingProtocol || bp != uiContext.getBinaryProtocol()
                                        || bp.isClosed() || uiContext.isOfflineMode() || toolbar.isReviewInProgress()) {
                                    return;
                                }
                                assert newImage != null;
                                sessionImage.set(newImage.clone());
                                tuneLink = bp;
                                String key = currentKey.get();
                                right.update(key, ini, sessionImage.get());
                                toolbar.onEcuPageRefresh();
                                uiContext.fireConfigImageChanged(sessionImage.get());
                            });
                        });
                    } else {
                        log.info("EventTrigger: page " + page + " refresh not yet implemented — skipping");
                    }
                }
            }
        };
        eventTriggerToken = SensorCentral.getInstance().addListener(eventTriggerListener, new SensorSubscription());
        eventTriggerToken.setActive(false);

        // [tag:ve_burn] A tab's Burn that landed takes no later failure. Later: a page that fails after the main one
        // is reported in the same event.
        uiContext.addTuneBurnListener(image -> {
            Consumer<String> done = burnFailed;
            SwingUtilities.invokeLater(() -> {
                if (burnFailed == done) {
                    burnFailed = null;
                }
            });
        });
        // The listener's boolean also means LOADING. Only a completed read can own the tune.
        connectionStatusListener = ignored -> {
            ConnectionStatusValue status = ConnectionStatusLogic.INSTANCE.getValue();
            SwingUtilities.invokeLater(() -> {
                if (destroyed) {
                    return;
                }
                triggerPrevValues.clear();
                if (status == ConnectionStatusValue.NOT_CONNECTED) {
                    preserveLocalTune();
                    toolbar.onDisconnect();
                    right.reset();
                } else if (status == ConnectionStatusValue.CONNECTED) {
                    tuneConnected();
                }
            });
        };
        ConnectionStatusLogic.INSTANCE.addListener(connectionStatusListener);

        // Toolbar, indicator chips and live values share one strip in the toolbar colour.
        northPanel.setLayout(new BoxLayout(northPanel, BoxLayout.Y_AXIS));
        TuningStyle.styleBar(northPanel);
        northPanel.setBorder(BorderFactory.createCompoundBorder(northPanel.getBorder(),
            // [tag:tune_controls_position] the 4 px left inset is part of TuningToolbarWidget.CONTROLS_LEFT
            BorderFactory.createEmptyBorder(0, 4, 6, 4)));
        northPanel.add(withHelpChoices(toolbar.getPanel(), config, workspace::rebuildViews));
        // the bottom bar mirrors the top one: toolbar colour, the line on the side facing the work area
        southBar.setBackground(new Color(TuningStyle.barBackground().getRGB(), true));
        southBar.setOpaque(true);
        southBar.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(1, 0, 0, 0, TuningStyle.separator()),
            BorderFactory.createEmptyBorder(0, 4, 6, 4)));
        indicatorStrip = new IndicatorStrip(() -> uiContext.iniFileState.getIniFileModel(),
            uiContext.indicatorStripSettings);
        indicatorStrip.setStripMenu(menu -> StripMenus.addStripItems(menu, uiContext.viewSettings,
            ViewSettings.Strip.INDICATORS,
            () -> StripDock.neighbour(ViewSettings.Strip.INDICATORS, dockableStrips(), uiContext.viewSettings),
            IndicatorStrip.HIDE_STRIP, IndicatorStrip.HIDE_TOOLTIP,
            () -> uiContext.indicatorStripSettings.setStripVisible(false)));
        if (gaugeStrip != null) {
            gaugeStrip.setStripMenu(menu -> StripMenus.addStripItems(menu, uiContext.viewSettings,
                ViewSettings.Strip.TUNING_GAUGES,
                () -> StripDock.neighbour(ViewSettings.Strip.TUNING_GAUGES, dockableStrips(), uiContext.viewSettings),
                HIDE_GAUGES, HIDE_GAUGES_TOOLTIP,
                () -> uiContext.viewSettings.setShown(ViewSettings.Part.TUNING_GAUGES, false)));
        }
        uiContext.viewSettings.addListener(viewListener);
        applyViewSettings();

        tuningContent.add(northPanel, BorderLayout.NORTH);
        tuningContent.add(southBar, BorderLayout.SOUTH);
        tuningContent.add(westBar, BorderLayout.WEST);
        tuningContent.add(eastBar, BorderLayout.EAST);
        tuningContent.add(splitPane, BorderLayout.CENTER);
        // [tag:strip_drag] the strips' grip and drop zones cover the whole tab
        JLayer<JComponent> dragLayer = StripDragLayer.wrap(tuningContent, uiContext.viewSettings,
            uiContext.stripWindows, this::dockableStrips);
        dragUi = (StripDragLayer) dragLayer.getUI();
        dragUi.setMenu(left.getContentPane(), left.getGripSlot(),
            side -> uiContext.viewSettings.setMenuSide(ViewSettings.Menu.TUNING, side));
        content.add(dragLayer, TUNING_CARD);
        // [tag:strip_window] a detached strip moves into its window; registered once the drop target exists
        uiContext.stripWindows.register(ViewSettings.Strip.INDICATORS, indicatorsHost);
        if (gaugeStrip != null) {
            uiContext.stripWindows.register(ViewSettings.Strip.TUNING_GAUGES, gaugesHost);
        }
        content.add(loadStatusCard.getContent(), LOAD_CARD);
        showTuningContent();
        if (baseline != null) {
            sessionImage.set(baseline.clone());
            if (!uiContext.isOfflineMode()) {
                workingProtocol = initialBp;
            }
            right.update((String) null, uiContext.iniFileState.getIniFileModel(), sessionImage.get());
        }
    }

    private void preserveLocalTune() {
        if (workingProtocol != null && !uiContext.isRemoteOperator() && !uiContext.isOfflineMode()) {
            toolbar.rememberRamBeforeDisconnect(workingProtocol);
            uiContext.setIniFileModelForOffline(workingProtocol.getIniFileNullable());
            uiContext.setOfflineMode(true);
        }
    }

    private void tuneConnected() {
        BinaryProtocol bp = uiContext.getBinaryProtocol();
        if (destroyed || firmwareUpdateInProgress || ConnectionStatusLogic.INSTANCE.getValue() != ConnectionStatusValue.CONNECTED
                || bp == null || bp.isClosed() || bp.getControllerConfiguration() == null
                || bp == workingProtocol && !uiContext.isOfflineMode()) {
            return;
        }
        boolean remoteReconnect = uiContext.isRemoteOperator() && workingProtocol != null;
        if (remoteReconnect) {
            toolbar.capturePendingRemoteTune(workingProtocol.getIniFileNullable());
        } else if (workingProtocol != null) {
            preserveLocalTune();
            if (toolbar.needsReconnectReview()) {
                toolbar.reviewReconnect(bp, workingProtocol, () -> connectedTuneAdopted(bp));
                return;
            }
        } else if (uiContext.isOfflineMode()) {
            // An .msq opened without a live session has its own first-connection workflow.
            if (toolbar.hasSecondaryEdits()) {
                Object[] options = {"Stay Offline", "Use ECU Tune"};
                int choice = JOptionPane.showOptionDialog(content,
                    "The offline tune has changes on additional pages. Save it as an .msq, then load it "
                        + "while connected to review and apply those pages.\n\n"
                        + "Use ECU Tune replaces your current offline working copy.",
                    "ECU Connected", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE,
                    null, options, options[0]);
                if (choice != 1) {
                    return;
                }
            } else if (toolbar.hasUnsavedChanges(sessionImage.get())
                    && reconcileOfflineEditsOnConnect(bp, right, sessionImage.get())) {
                return;
            }
        }
        boolean replacingOfflineFile = uiContext.isOfflineMode() && workingProtocol == null;
        uiContext.setOfflineMode(false);
        uiContext.setWorkingSecondaryTunePages(Map.of());
        toolbar.onEcuConnected();
        tabBurnFailed(TuningToolbarWidget.CONNECTION_CHANGED);
        sessionImage.set(bp.getControllerConfiguration().clone());
        tuneLink = bp;
        toolbar.adoptConnectedBaseline(sessionImage.get(), replacingOfflineFile);
        right.update(currentKey.get(), uiContext.iniFileState.getIniFileModel(), sessionImage.get());
        uiContext.fireConfigImageChanged(sessionImage.get());
        connectedTuneAdopted(bp);
        if (remoteReconnect && toolbar.hasPendingRemoteTune()) {
            uiContext.setRemoteSupportStatus(uiContext.getRemoteSupportStatus());
            reviewPendingRemoteTune();
        }
    }

    private void connectedTuneAdopted(BinaryProtocol bp) {
        workingProtocol = bp;
        left.refreshExpressions(sessionImage.get());
        updateEventTriggerDemand();
    }

    public void restoreDetachedPanels(Window owner) {
        workspace.restore(owner);
    }

    public boolean hasPendingRemoteTune() {
        return toolbar.hasPendingRemoteTune();
    }

    public void reviewPendingRemoteTune() {
        toolbar.reviewPendingRemoteTune(right, currentKey);
    }

    /**
     * Opens a menu page in a floating settings window over whatever tab is shown, without switching
     * to Tuning. Works before the Tuning tab was ever opened.
     *
     * @param fieldKey a setting to mark in the window, or null
     * @return false while there is no tune to show or the loaded INI has no such page
     */
    public boolean openSettingsWindow(Window owner, String pageKey, String fieldKey) {
        workspace.restore(owner);
        return workspace.openPanel(pageKey, fieldKey);
    }

    /** The tune being edited, including unsaved edits; null before one is loaded. */
    public ConfigurationImage getTuneImage() {
        return sessionImage.get();
    }

    /** On the EDT: null only when the local tune is settled and belongs to this live ECU connection. */
    public String remoteTuningBlockReason(BinaryProtocol protocol) {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("Remote tuning state must be checked on the EDT.");
        }
        if (protocol == null || uiContext.getBinaryProtocol() != protocol || protocol.isClosed()
                || !ConnectionStatusLogic.INSTANCE.isConnected() || uiContext.isOfflineMode()) {
            return "Connect to the ECU and wait for the tune to load before sharing.";
        }
        ConfigurationImage ecuImage = protocol.getControllerConfiguration();
        ConfigurationImage current = sessionImage.get();
        if (ecuImage == null || current == null || !java.util.Arrays.equals(ecuImage.getContent(), current.getContent())) {
            return "The tune in this Console doesn’t match the ECU. Resolve any local edits before sharing.";
        }
        return toolbar.remoteTuningBlockReason(current);
    }

    public void refreshRemoteTuneControls() {
        toolbar.refreshRemoteTuneControls();
    }

    /**
     * Publishes an owner-verified remote snapshot locally. A null burned baseline means the
     * remote session did not burn, so the existing baseline remains and the UI shows pending edits.
     */
    public boolean adoptRemoteTune(BinaryProtocol protocol, ConfigurationImage workingImage,
                                   ConfigurationImage burnedBaseline, boolean replaceLocalTune,
                                   ConfigurationImage lastMirroredImage) {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("Remote tune adoption must run on the EDT.");
        }
        if (protocol == null || uiContext.getBinaryProtocol() != protocol || protocol.isClosed()
                || !ConnectionStatusLogic.INSTANCE.isConnected() || uiContext.isOfflineMode()
                || workingImage == null || !toolbar.isRemoteTuneAdoptionReady(replaceLocalTune, lastMirroredImage)) {
            return false;
        }
        toolbar.adoptRemoteTune(workingImage, burnedBaseline);
        tuneLink = protocol;
        left.refreshExpressions(workingImage);
        right.update(currentKey.get(), uiContext.iniFileState.getIniFileModel(), sessionImage.get());
        uiContext.fireConfigImageChanged(sessionImage.get());
        return true;
    }


    public JPanel getContent() {
        return content;
    }

    private void applyViewSettings() {
        if (destroyed) {
            return;
        }
        placeMenu();
        placeStrips();
        applyGaugeStripView();
    }

    /** Puts the settings menu on the side View > Tuning settings menu says, as wide as it was. */
    private void placeMenu() {
        menuSplit.setSide(uiContext.viewSettings.getMenuSide(ViewSettings.Menu.TUNING));
    }

    StripDragLayer getDragLayerForTests() {
        return dragUi;
    }

    JSplitPane getSplitPaneForTests() {
        return splitPane;
    }

    int getMenuWidthForTests() {
        return menuSplit.getMenuWidth();
    }

    /** The strips the grip can move, in {@link ViewSettings.Strip} order. */
    private Map<ViewSettings.Strip, JComponent> dockableStrips() {
        Map<ViewSettings.Strip, JComponent> strips = new LinkedHashMap<>();
        strips.put(ViewSettings.Strip.INDICATORS, indicatorStrip.getContent());
        if (gaugeStrip != null) {
            strips.put(ViewSettings.Strip.TUNING_GAUGES, gaugeStrip.getContent());
        }
        return strips;
    }

    /** Docks the indicator and gauge strips at the edges the View menu chose. */
    private void placeStrips() {
        Map<ViewSettings.Strip, JComponent> strips = dockableStrips();
        ViewSettings.Edge gaugesEdge = uiContext.viewSettings.getEdge(ViewSettings.Strip.TUNING_GAUGES);
        // a detached strip's window chooses its own layout
        if (gaugeStrip != null && gaugesEdge != ViewSettings.Edge.FLOATING) {
            // the height grip faces the work area
            gaugeStrip.setGripOnTop(gaugesEdge == ViewSettings.Edge.BOTTOM);
            gaugeStrip.setVertical(gaugesEdge.isSide());
        }
        for (JComponent strip : strips.values()) {
            northPanel.remove(strip);
        }
        ViewSettings view = uiContext.viewSettings;
        indicatorStrip.setOneRowWhenFiltered(StripDock.isRowEdge(view.getEdge(ViewSettings.Strip.INDICATORS)));
        for (JComponent strip : StripDock.componentsAt(ViewSettings.Edge.TOP, strips, view, TuningStyle::barBackground)) {
            northPanel.add(strip);
        }
        southBar.setStrips(StripDock.componentsAt(ViewSettings.Edge.BOTTOM, strips, view, TuningStyle::barBackground)
            .toArray(new JComponent[0]));
        westBar.setStrips(StripDock.componentsAt(ViewSettings.Edge.LEFT, strips, view, TuningStyle::barBackground)
            .toArray(new JComponent[0]));
        eastBar.setStrips(StripDock.componentsAt(ViewSettings.Edge.RIGHT, strips, view, TuningStyle::barBackground)
            .toArray(new JComponent[0]));
        northPanel.revalidate();
        northPanel.repaint();
    }

    /** Shows the gauge row as View > Tuning Gauges says; a hidden row polls nothing. */
    private void applyGaugeStripView() {
        if (gaugeStrip == null || destroyed) {
            return;
        }
        boolean shown = uiContext.viewSettings.isShown(ViewSettings.Part.TUNING_GAUGES);
        gaugeStrip.getContent().setVisible(shown);
        gaugeStrip.setActive((active || uiContext.stripWindows.isHosting(gaugesHost)) && shown);
        gaugeStrip.getContent().revalidate();
    }

    /** [tag:strip_window] A strip in its own window polls even while another tab is open. */
    private void applyStripActivity() {
        if (destroyed) {
            return;
        }
        applyGaugeStripView();
        indicatorStrip.setActive(active || uiContext.stripWindows.isHosting(indicatorsHost));
    }

    public void setActive(boolean active) {
        if (destroyed) {
            return;
        }
        this.active = active;
        applyGaugeStripView();
        right.setActive(active);
        applyStripActivity();
        updateEventTriggerDemand();
    }

    /** [tag:unburned_marks] Dots the menu pages whose settings differ from the last burned tune. */
    private void refreshUnburnedTree() {
        if (!destroyed) {
            left.refreshUnburned(sessionImage.get(), toolbar.getBaselineImage());
        }
    }

    /** Keys of the menu pages marked as not burned. */
    Set<String> getUnburnedPageKeysForTests() {
        return left.getUnburnedPageKeys();
    }

    JComponent getNorthPanelForTests() {
        return northPanel;
    }

    StripBar getSouthBarForTests() {
        return southBar;
    }

    StripBar getWestBarForTests() {
        return westBar;
    }

    StripBar getEastBarForTests() {
        return eastBar;
    }

    IndicatorStrip getIndicatorStripForTests() {
        return indicatorStrip;
    }

    JComponent getGaugeStripContentForTests() {
        return gaugeStrip == null ? null : gaugeStrip.getContent();
    }

    boolean isMenuPageDisabledForTests(String subMenuKey) {
        return left.isPageDisabled(subMenuKey);
    }

    public void destroy() {
        if (destroyed) {
            return;
        }
        destroyed = true;
        active = false;
        uiContext.setUnwrittenChangesGate(null);
        uiContext.viewSettings.removeListener(viewListener);
        uiContext.stripWindows.unregister(ViewSettings.Strip.INDICATORS, indicatorsHost);
        if (gaugeStrip != null) {
            uiContext.stripWindows.unregister(ViewSettings.Strip.TUNING_GAUGES, gaugesHost);
            gaugeStrip.destroy();
        }
        workspace.destroy();
        toolbar.destroy();
        uiContext.removeConfigImageListener(unburnedTreeListener);
        indicatorStrip.destroy();
        eventTriggerToken.remove();
        ConnectionStatusLogic.INSTANCE.removeListener(connectionStatusListener);
    }

    private void updateEventTriggerDemand() {
        Set<String> channels = new HashSet<>();
        IniFileModel ini = uiContext.iniFileState.getIniFileModel();
        if (ini != null) {
            for (EventTriggerModel trigger : ini.getEventTriggers()) {
                channels.addAll(ExpressionEvaluator.extractVariables(trigger.getExpression()));
            }
        }
        eventTriggerToken.setSubscription(new SensorSubscription(channels.toArray(new String[0])));
        eventTriggerToken.setActive(active && !channels.isEmpty());
    }

    public void setNavigateToPinout(PinoutLink navigateToPinout) {
        this.navigateToPinout = navigateToPinout;
    }

    public void setShowTuningTab(Runnable showTuningTab) {
        this.showTuningTab = showTuningTab;
    }

    private void showLoadProgress() {
        loadStatusCard.showProgress("Loading tune...");
        ((CardLayout) content.getLayout()).show(content, LOAD_CARD);
    }

    private void showLoadResult(boolean failed) {
        loadStatusCard.showResult("Tune applied", "Tune load failed", failed);
        ((CardLayout) content.getLayout()).show(content, LOAD_CARD);
    }

    /**
     * The toolbar with the Help choice at its right end, beside the dialogs it affects: Cards (a card
     * on hover and Tab), Descriptions (each setting's first help sentence under its name) or Off; see
     * {@link SettingHelpCard.Mode}. {@code rebuildViews} redraws open dialogs when descriptions turn on
     * or off. With no settings node (tests, sandboxes) the mode keeps its default and there is no choice.
     */
    static JComponent withHelpChoices(JComponent toolbar, Node config, Runnable rebuildViews) {
        if (config == null) {
            return toolbar;
        }
        SettingHelpCard.setMode(savedHelpMode(config));
        ButtonGroup group = new ButtonGroup();
        JToggleButton cards = helpModeSegment("Cards", SettingHelpCard.Mode.CARDS,
            "Show a setting's help in a card when the mouse rests on it or Tab reaches it",
            group, config, rebuildViews);
        JToggleButton descriptions = helpModeSegment("Descriptions", SettingHelpCard.Mode.DESCRIPTIONS,
            "Show a short description under each setting's name", group, config, rebuildViews);
        JToggleButton off = helpModeSegment("Off", SettingHelpCard.Mode.OFF,
            "No help unless you click a setting's underlined name", group, config, rebuildViews);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        right.setOpaque(false);
        right.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 8));
        JLabel label = new JLabel("Help");
        label.setForeground(UIManager.getColor("Label.disabledForeground"));
        right.add(label);
        right.add(new SegmentedControl(cards, descriptions, off));
        JPanel east = new JPanel(new GridBagLayout());
        east.setOpaque(false);
        east.add(right);
        JPanel row = new JPanel(new BorderLayout());
        row.setOpaque(false);
        row.add(toolbar, BorderLayout.CENTER);
        row.add(east, BorderLayout.EAST);
        return row;
    }

    private static SettingHelpCard.Mode savedHelpMode(Node config) {
        try {
            return SettingHelpCard.Mode.valueOf(config.getProperty(HELP_MODE, SettingHelpCard.Mode.CARDS.name()));
        } catch (IllegalArgumentException e) {
            return SettingHelpCard.Mode.CARDS;
        }
    }

    private static JToggleButton helpModeSegment(String text, SettingHelpCard.Mode mode, String tooltip,
                                                 ButtonGroup group, Node config, Runnable rebuildViews) {
        JToggleButton segment = SegmentedControl.segment(text);
        segment.setName("helpMode" + text);
        segment.setToolTipText(tooltip + ". Clicking an underlined setting name, or F1 in its field, always opens its help.");
        segment.setSelected(SettingHelpCard.getMode() == mode);
        group.add(segment);
        segment.addActionListener(e -> {
            SettingHelpCard.Mode previous = SettingHelpCard.getMode();
            if (previous == mode) {
                return;
            }
            SettingHelpCard.setMode(mode);
            config.setProperty(HELP_MODE, mode.name());
            // rows read descriptions when built
            if (previous == SettingHelpCard.Mode.DESCRIPTIONS || mode == SettingHelpCard.Mode.DESCRIPTIONS) {
                rebuildViews.run();
            }
        });
        return segment;
    }

    private void showTuningContent() {
        ((CardLayout) content.getLayout()).show(content, TUNING_CARD);
    }

    /**
     * Selects the menu page containing {@code fieldKey}, including fields in nested panels,
     * which triggers the existing onSelect pipeline to render the page on the right.
     * The supplied dialog key is a fallback for fields not exposed by the menu.
     * Field-level scrolling within the dialog is deferred (see issue — "scroll into view").
     */
    public void navigateToField(String dialogKey, String fieldKey) {
        if (!left.selectField(fieldKey) && dialogKey != null) {
            left.selectSubMenu(dialogKey);
        }
        // queued: with a menu search active the page is shown one event later
        SwingUtilities.invokeLater(() -> right.highlightField(fieldKey));
    }

    /**
     * Applies a tune edit made outside Tuning, such as a pin assigned on the Pinout tab, exactly like an
     * edit here: one undo step, sent to the ECU without burning, kept for Burn or Save. The page shown (and
     * any detached panel) is redrawn from the edited tune, since it holds its own copy that would otherwise
     * replace the edit on the next navigation.
     *
     * @return false when there is no tune to edit (not connected and no tune loaded)
     */
    public boolean applyEdit(Consumer<ConfigurationImage> edit) {
        return applyEdit(edit, null);
    }

    /**
     * Like {@link #applyEdit(Consumer)}; an edit of the same group as the newest undo step joins that step
     * ([tag:grouped_tune_edit]).
     */
    public boolean applyEdit(Consumer<ConfigurationImage> edit, Object group) {
        if (toolbar.isReviewInProgress() || !uiContext.getLinkManager().canEditRemoteTune()) {
            return false;
        }
        ConfigurationImage current = sessionImage.get();
        if (current == null) {
            BinaryProtocol bp = uiContext.getBinaryProtocol();
            current = bp != null ? bp.getControllerConfiguration() : null;
            if (current == null) {
                return false;
            }
            tuneLink = bp;
        }
        ConfigurationImage edited = current.clone();
        edit.accept(edited);
        // an edit still being typed becomes its own undo step, then this one
        toolbar.flushBeforeNavigate();
        sessionImage.set(edited);
        if (!toolbar.joinGroupedStep(group)) {
            toolbar.onEdit(current);
            toolbar.flushBeforeNavigate();
            toolbar.startGroupedStep(group);
        }
        IniFileModel ini = uiContext.iniFileState.getIniFileModel();
        right.update(currentKey.get(), ini, edited);
        left.refreshExpressions(edited);
        uiContext.fireConfigImageChanged(edited);
        return true;
    }

    // Package-private so tests check the dialog navigation shows.
    CalibrationDialogWidget getDialogForTests() {
        return right;
    }

    /** Edit › Undo / Redo of the main window ([tag:tune_undo_keys]). */
    public Action createUndoMenuAction() {
        return toolbar.createUndoMenuAction();
    }

    public Action createRedoMenuAction() {
        return toolbar.createRedoMenuAction();
    }

    public Action getLoadTuneAction() {
        return toolbar.getLoadTuneAction();
    }

    public Action getSaveTuneAction() {
        return toolbar.getSaveTuneAction();
    }

    public Action getSaveTuneAsAction() {
        return toolbar.getSaveTuneAsAction();
    }

    public Action getCreateRestorePointAction() {
        return toolbar.getCreateRestorePointAction();
    }

    /** File › Restore Points… [tag:restore_points] */
    public Action getRestorePointsAction() {
        return restorePointsAction;
    }

    /** The INI dialog of Setup › Vehicle Information, which holds the Engine Metadata panel with Vehicle Name. */
    static final String VEHICLE_INFORMATION_PAGE = "engineChars";
    static final String ENGINE_METADATA_PAGE = "engineMetadata";

    /** Opens the Restore Points window, or brings the open one to the front. */
    void openRestorePoints() {
        if (restorePointsWindow != null && restorePointsWindow.isShowing()) {
            restorePointsWindow.show();
            return;
        }
        Window owner = SwingUtilities.getWindowAncestor(content);
        if (owner == null) {
            owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
        }
        restorePointsWindow = new RestorePointsWindow(owner, toolbar.getRestorePointStore(),
            () -> uiContext.iniFileState.getIniFileModel(), this::tuneToEdit, this::reviewRestorePoint,
            toolbar.getCreateRestorePointAction());
        Window settingsOwner = owner;
        // Setup › Vehicle Information holds the Engine Metadata panel; its own page as a fallback
        restorePointsWindow.setOpenVehicleName(() ->
            openSettingsWindow(settingsOwner, VEHICLE_INFORMATION_PAGE, RestorePointStore.VEHICLE_NAME)
                || openSettingsWindow(settingsOwner, ENGINE_METADATA_PAGE, RestorePointStore.VEHICLE_NAME));
        restorePointsWindow.show();
    }

    /** The tune an edit applies to, as {@link #applyEdit} picks it. */
    private ConfigurationImage tuneToEdit() {
        ConfigurationImage current = sessionImage.get();
        if (current == null) {
            BinaryProtocol bp = uiContext.getBinaryProtocol();
            current = bp != null ? bp.getControllerConfiguration() : null;
        }
        return current;
    }

    /** Loads the point through the tune review, which lists its changes first; false while another tune job runs. */
    public boolean reviewRestorePoint(RestorePointStore.RestorePoint point) {
        return toolbar.reviewRestorePoint(point);
    }

    /** [tag:tune_autosave] How the console marks an autosave as not to be offered back, e.g. after Discard. */
    public void setDismissAutosave(java.util.function.Consumer<RestorePointStore.RestorePoint> dismiss) {
        toolbar.setDismissAutosave(dismiss);
    }

    /** [tag:tune_autosave] The tune open now as pages, unburned changes included; null with none. */
    public java.util.Map<Integer, ConfigurationImage> openTunePages() {
        return toolbar.openTunePages();
    }

    RestorePointsWindow getRestorePointsWindowForTests() {
        return restorePointsWindow;
    }

    void setFocusOwnerForTests(java.util.function.Supplier<java.awt.Component> focusOwner) {
        toolbar.setFocusOwnerForTests(focusOwner);
    }

    void setRestorePointStoreForTests(com.rusefi.util.RestorePointStore store) {
        toolbar.setRestorePointStoreForTests(store);
    }

    /**
     * Burn / Discard / Undo / Redo bound to this tune, for screens that open its settings windows; their
     * undo keys work while {@code undoKeysActive} holds ([tag:tune_undo_keys]).
     */
    public JComponent createMirrorTuneControls(java.util.function.BooleanSupplier undoKeysActive) {
        return toolbar.createMirrorControls(undoKeysActive);
    }

    public void setErrorHandler(Consumer<String> errorHandler) {
        toolbar.setErrorHandler(message -> {
            // [tag:ve_burn] The toolbar's words for a Burn that failed; all others stay loud.
            if (burnFailed != null && message.startsWith("Failed to burn tune")) {
                tabBurnFailed(message);
            } else {
                errorHandler.accept(message);
            }
        });
    }

    /** [tag:ve_burn] Told why the Burn another tab asked for failed; null while none of theirs is out. */
    private Consumer<String> burnFailed;

    private void tabBurnFailed(String why) {
        Consumer<String> failed = burnFailed;
        burnFailed = null;
        if (failed != null) {
            failed.accept(why);
        }
    }

    /** [tag:ve_burn] A Burn, Tuning's own or another tab's, is not through yet. */
    public boolean isBurnInProgress() {
        return toolbar.isBurnInProgress();
    }

    /**
     * [tag:ve_burn] On the EDT: false while the working tune is not the connected ECU's, as from the moment a new link
     * is up until its tune is taken in. True where nothing can be sent anyway: no link, a closed one, offline, no tune.
     */
    public boolean holdsConnectedTune() {
        BinaryProtocol bp = uiContext.getBinaryProtocol();
        return bp == null || bp.isClosed() || uiContext.isOfflineMode() || sessionImage.get() == null || bp == tuneLink;
    }

    /**
     * [tag:ve_burn] The toolbar's Burn for another tab, which always sends the burn packet, and only to the link the
     * working tune belongs to. A failure goes to that tab instead of the error handler.
     * @param failed gets the reason, on the EDT, when the Burn is not sent or fails
     */
    public void burnToEcu(Consumer<String> failed) {
        if (toolbar.isBurnInProgress()) {
            failed.accept("Another burn is still running.");
            return;
        }
        // An object of its own for every Burn, so that the listener of an earlier one does not clear it.
        burnFailed = why -> failed.accept(why);
        toolbar.burnForTab(right, tuneLink, this::tabBurnFailed);
        if (!toolbar.isBurnInProgress()) {
            tabBurnFailed("Tuning takes no burn now: not connected, a tune review, a firmware update, or a remote "
                + "session without editing.");
        }
    }

    public void setDialogOwner(Window owner) {
        toolbar.setDialogOwner(owner);
    }

    public void setTuneReviewHost(Function<JComponent, Runnable> reviewHost) {
        toolbar.setTuneReviewHost(reviewHost);
    }

    enum ExitPrompt {
        NONE,
        BURN,
        SAVE
    }

    static ExitPrompt exitPrompt(boolean dirty, boolean connected, boolean firmwareUpdateInProgress) {
        if (!dirty) {
            return ExitPrompt.NONE;
        }
        return connected && !firmwareUpdateInProgress ? ExitPrompt.BURN : ExitPrompt.SAVE;
    }

    /**
     * @param live        connected to the ECU, no firmware update running
     * @param unburned    the tune differs from the burned (offline: loaded) tune
     * @param unwritten   values ECU RAM does not have ([tag:ram_write_mode] Manual)
     * @param unsavedFile the tune differs from its tune file, or has none
     */
    static ExitPrompt exitPrompt(boolean live, boolean unburned, boolean unwritten, boolean unsavedFile) {
        if (live) {
            // burned: the ECU keeps the tune, and its Before Burn restore points keep what it replaced
            return unburned || unwritten ? ExitPrompt.BURN : ExitPrompt.NONE;
        }
        return unsavedFile ? ExitPrompt.SAVE : ExitPrompt.NONE;
    }

    static void dispatchExitChoice(ExitPrompt prompt, int choice,
                                   Consumer<Runnable> burn, Consumer<Runnable> save, Runnable exit) {
        if (choice == 0) {
            if (prompt == ExitPrompt.BURN) {
                burn.accept(exit);
            } else if (prompt == ExitPrompt.SAVE) {
                save.accept(exit);
            }
        } else if (choice == 1) {
            exit.run();
        }
    }

    public void requestExit(MainFrame mainFrame, Runnable exit, boolean firmwareUpdateInProgress) {
        requestExit(mainFrame, exit, firmwareUpdateInProgress, true);
    }

    /**
     * @param askToClose [tag:exit_confirm] asks "Close rusEFI Tuner?" when nothing would be lost, if the setting says
     *                   so; false when the user already chose to close (Burn to ECU and Exit, the burn wait, Restart)
     */
    public void requestExit(MainFrame mainFrame, Runnable exit, boolean firmwareUpdateInProgress, boolean askToClose) {
        if (toolbar.isReviewInProgress()) {
            return;
        }
        if (toolbar.isBurnInProgress()) {
            // the tune is not burned until the ECU says so: wait, then ask only if something is still at risk
            BooleanSupplier stillWaiting = mainFrame.showBurnWaitDialog();
            toolbar.whenBurnDone(() -> {
                if (stillWaiting.getAsBoolean()) {
                    requestExit(mainFrame, exit, firmwareUpdateInProgress, false);
                }
            });
            return;
        }
        // [tag:setting_entry_accept] a value still being typed counts as a change to burn or save
        toolbar.acceptTypedSetting();
        // [tag:tune_autosave] kept before asking, so the prompt can say nothing is lost by exiting; an offline tune
        // auto-saved to its file has nothing left to ask about
        boolean kept = toolbar.autosaveBeforeExit();
        boolean live = !uiContext.isOfflineMode() && ConnectionStatusLogic.INSTANCE.isConnected()
            && uiContext.getBinaryProtocol() != null && !firmwareUpdateInProgress;
        // [tag:ram_write_mode] Manual: ECU RAM can differ from a tune shown as burned, e.g. undone after a Write
        boolean unwritten = live && toolbar.hasUnwrittenChanges();
        ExitPrompt prompt = exitPrompt(live, toolbar.hasUnsavedChanges(sessionImage.get()), unwritten,
            toolbar.hasUnsavedFileChanges(sessionImage.get()));
        if (prompt == ExitPrompt.NONE) {
            ConfigurationImage open = sessionImage.get();
            if (!askToClose || open == null || !uiContext.exitConfirmSettings.isAsk()) {
                exit.run();
                return;
            }
            CloseWording close = closeWording(live, toolbar.getLastBurnTime(), !toolbar.hasUnsavedFileChanges(open),
                uiContext.getTuneFilePath(), java.time.LocalDate.now());
            mainFrame.showCloseConfirmDialog(close.status, close.detail, close.saveText,
                onSuccess -> toolbar.saveTuneAsAndThen(right, onSuccess), exit, dontAsk -> {
                    if (dontAsk) {
                        uiContext.exitConfirmSettings.setAsk(false);
                    }
                });
            return;
        }

        boolean burn = prompt == ExitPrompt.BURN;
        String offlineTunePath = uiContext.getTuneFilePath();
        boolean autoSaveOfflineTune = uiContext.isOfflineMode() && offlineTunePath != null;
        // an offline tune's baseline is its file, not a burn
        boolean burned = !uiContext.isOfflineMode() && !toolbar.hasUnsavedChanges(sessionImage.get());
        ExitWording wording = exitWording(burn, unwritten, live, firmwareUpdateInProgress, autoSaveOfflineTune,
            offlineTunePath, kept, toolbar.openVehicleName(), burned);
        mainFrame.showUnsavedTuneChangesDialog(wording.message, wording.detail, wording.note, wording.saveText,
            wording.exitText,
            onSuccess -> {
                if (burn) {
                    // the console waits for it behind the burn wait, then exits, or asks again when it failed
                    toolbar.burnToEcuAndThen(right, null);
                    requestExit(mainFrame, exit, firmwareUpdateInProgress, false);
                } else if (autoSaveOfflineTune) {
                    toolbar.saveTuneToPathAndThen(right, offlineTunePath, onSuccess);
                } else {
                    toolbar.saveTuneAndThen(right, onSuccess);
                }
            }, () -> {
                // [tag:tune_autosave] the changes left behind are kept to come back to
                toolbar.autosaveBeforeExit();
                exit.run();
            });
    }

    /** [tag:exit_confirm] What "Close rusEFI Tuner?" says when nothing would be lost. */
    static final class CloseWording {
        /** How things stand, in the good-news colour. */
        final String status;
        /** Why a file copy may still be wanted; null for none. */
        final String detail;
        /** The save button, or null for none. */
        final String saveText;

        CloseWording(String status, String detail, String saveText) {
            this.status = status;
            this.detail = detail;
            this.saveText = saveText;
        }
    }

    static final String SAVE_AS_AND_EXIT = "Save Tune As… and Exit";

    /**
     * @param live     connected to the ECU, no firmware update running
     * @param lastBurn when a burn last worked this session, or null
     * @param inFile   the tune file holds the tune as it is
     * @param tunePath the tune file, or null
     */
    static CloseWording closeWording(boolean live, java.time.LocalDateTime lastBurn, boolean inFile, String tunePath,
                                     java.time.LocalDate today) {
        if (!live) {
            String name = tunePath == null ? null : new java.io.File(tunePath).getName();
            return new CloseWording(inFile && name != null ? "Saved to " + name + "." : "Nothing would be lost.", null,
                null);
        }
        String status = lastBurn == null ? "Nothing changed since the tune was read from the ECU."
            : "Everything is burned to the ECU. Last burn " + burnTime(lastBurn, today) + ".";
        if (inFile) {
            return new CloseWording(status, null, null);
        }
        String detail = lastBurn == null ? "The tune is not saved to a file. The ECU keeps it."
            : "The tune is not saved to a file. The ECU keeps it, and File › Restore Points has what each burn "
            + "replaced.";
        return new CloseWording(status, detail, SAVE_AS_AND_EXIT);
    }

    private static String burnTime(java.time.LocalDateTime at, java.time.LocalDate today) {
        String time = java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(at);
        return at.toLocalDate().equals(today) ? time
            : java.time.format.DateTimeFormatter.ofPattern("d MMM").format(at) + " " + time;
    }

    /** What the exit prompt says and its buttons read. */
    static final class ExitWording {
        final String message;
        final String detail;
        /** That the changes are kept as an autosave; null when they are not. */
        final String note;
        final String saveText;
        final String exitText;

        ExitWording(String message, String detail, String note, String saveText, String exitText) {
            this.message = message;
            this.detail = detail;
            this.note = note;
            this.saveText = saveText;
            this.exitText = exitText;
        }
    }

    /**
     * The exit prompt's words: why the changes are not safe yet, whether they are kept as an autosave
     * ({@code kept}), and what the buttons do.
     *
     * @param burn      the prompt offers Burn (connected, changes not burned); else Save
     * @param live      connected to the ECU, no firmware update running
     * @param tunePath  the tune file the console has, or null
     */
    static ExitWording exitWording(boolean burn, boolean unwritten, boolean live, boolean firmwareUpdateInProgress,
                                   boolean autoSaveOfflineTune, String tunePath, boolean kept, String vehicleName) {
        return exitWording(burn, unwritten, live, firmwareUpdateInProgress, autoSaveOfflineTune, tunePath, kept,
            vehicleName, live);
    }

    /** @param burned the changes are burned to the ECU, only not saved to a file; e.g. after a disconnect */
    static ExitWording exitWording(boolean burn, boolean unwritten, boolean live, boolean firmwareUpdateInProgress,
                                   boolean autoSaveOfflineTune, String tunePath, boolean kept, String vehicleName,
                                   boolean burned) {
        String message;
        String detail;
        String saveText;
        if (burn) {
            message = "The tune has changes that have not been burned to the ECU.";
            detail = unwritten
                ? "Some are not written to the ECU yet either. Burn writes them first."
                : "The ECU uses them until it is switched off, then goes back to its burned tune.";
            saveText = "Burn to ECU and Exit";
        } else {
            message = "The tune has unsaved changes.";
            if (autoSaveOfflineTune) {
                detail = "Save writes them back to " + new java.io.File(tunePath).getName() + ".";
                saveText = "Save and Exit";
            } else {
                if (burned) {
                    detail = "They are burned to the ECU but not saved to a tune file.";
                } else if (firmwareUpdateInProgress) {
                    detail = "A firmware update is running, so they cannot be burned now.";
                } else if (tunePath == null) {
                    detail = "The ECU is not connected, so they are not burned, and the tune did not come from a file.";
                } else {
                    detail = "The ECU is not connected, so they are not burned or saved.";
                }
                saveText = tunePath == null ? "Save Tune As… and Exit" : "Save Tune and Exit";
            }
        }
        String car = vehicleName == null || vehicleName.trim().isEmpty() ? "" : " for " + vehicleName.trim();
        String note = kept ? "Kept as an autosave" + car + ", so you can get them back next time." : null;
        String exitText = kept ? "Exit, Keep Changes for Next Time" : "Exit Without Saving";
        return new ExitWording(message, detail, note, saveText, exitText);
    }

    public void setFirmwareUpdateInProgress(boolean inProgress) {
        boolean finished = firmwareUpdateInProgress && !inProgress;
        firmwareUpdateInProgress = inProgress;
        toolbar.setFirmwareUpdateInProgress(inProgress);
        if (finished) {
            tuneConnected();
        }
    }

    /**
     * [tag:offline_tune]
     * Seeds the session image and baseline for offline editing (no ECU connection).
     * Called from ConsoleUI when opening with a pre-loaded tune.
     */
    public void seedOfflineImage(ConfigurationImage image, String dialogKey) {
        if (image == null) return;
        // Seed the session image so the onSelect handler has a base image to render against
        // (offline mode has no BinaryProtocol/ECU image to fall back to).
        sessionImage.set(image.clone());
        tuneLink = null;
        toolbar.setBaselineImage(image.clone());
        // Remember which .ini these edits belong to so a different-signature ECU can migrate them.
        offlineIni = uiContext.iniFileState.getIniFileModel();
        toolbar.resetTuneFileBaseline(image);
        // Grey out the pages the loaded tune's INI menu conditions disable, as a connect does.
        left.refreshExpressions(sessionImage.get());
        right.update(currentKey.get(), offlineIni, sessionImage.get());
        // Select the first dialog if none is selected yet
        if (dialogKey != null) {
            left.selectSubMenu(dialogKey);
        }
    }

    /** [tag:offline_tune] Reconnect-dialog outcomes. Pure mapping in {@link #reconcileOutcome} is unit-tested. */
    enum ReconcileOutcome { WRITE_LOCAL, MIGRATE, USE_ECU, KEEP_LOCAL }

    /**
     * [tag:offline_tune] Maps the reconnect dialog's choice to an action.
     * Dismissing the dialog (window close / Esc → {@link JOptionPane#CLOSED_OPTION}) must NEVER discard
     * local edits — it keeps them (stays offline). {@code dialogChoice} is the 0-based option index
     * returned by {@code showOptionDialog}: option 0 keeps local (burn or migrate), option 1 uses the ECU tune.
     */
    static ReconcileOutcome reconcileOutcome(boolean sameSignature, int dialogChoice, boolean migratableEmpty) {
        if (dialogChoice == JOptionPane.CLOSED_OPTION) {
            return ReconcileOutcome.KEEP_LOCAL;
        }
        if (sameSignature) {
            return dialogChoice == 0 ? ReconcileOutcome.WRITE_LOCAL : ReconcileOutcome.USE_ECU;
        }
        if (dialogChoice == 0 && !migratableEmpty) {
            return ReconcileOutcome.MIGRATE;
        }
        return ReconcileOutcome.USE_ECU; // "Use ECU Tune", or "Migrate" with nothing migratable
    }

    /**
     * [tag:offline_tune]
     * Called on the EDT when an ECU connects while there are unsaved offline edits.
     * Prompts the user to keep/migrate their edits or use the ECU tune.
     *
     * @return true if the caller must NOT adopt the ECU tune (edits written/migrated, or kept-local on
     *         dialog dismissal); false only if the user explicitly chose the ECU tune.
     */
    private boolean reconcileOfflineEditsOnConnect(BinaryProtocol bp, CalibrationDialogWidget right,
                                                    ConfigurationImage offlineEdits) {
        if (firmwareUpdateInProgress) {
            return true;
        }
        IniFileModel ecuIni = uiContext.iniFileState.getConnectedIniFileModel();
        String ecuSig = (ecuIni != null) ? ecuIni.getSignature() : bp.signature;
        String offlineSig = (offlineIni != null) ? offlineIni.getSignature() : null;
        boolean sameSignature = offlineSig != null && offlineSig.equals(ecuSig);

        // Same firmware (or we cannot compare layouts): the edited image is byte-compatible — write it raw.
        if (sameSignature || offlineIni == null || ecuIni == null) {
            int choice = JOptionPane.showOptionDialog(content,
                    "You have unsaved local tune edits.\n" +
                            "Keep them and burn to the connected ECU, or use the ECU's current tune?\n\n" +
                            "Closing this dialog keeps your local edits without burning.",
                    "ECU Connected", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE,
                    null, new Object[]{"Keep Local and Burn to ECU", "Use ECU Tune"}, "Keep Local and Burn to ECU");
            switch (reconcileOutcome(true, choice, false)) {
                case USE_ECU:
                    return false; // caller adopts the ECU's current tune
                case KEEP_LOCAL:
                    // Dialog dismissed — never discard silently. Stay offline with edits intact; the ECU
                    // is connected and the layout matches, so allow burning them later.
                    toolbar.onEcuConnected();
                    return true;
                default: // WRITE_LOCAL
                    break;
            }
            final ConfigurationImage toWrite = offlineEdits.clone();
            uiContext.getLinkManager().submit(() -> {
                bp.uploadChanges(toWrite); // uploads + burns + caches the image
                SwingUtilities.invokeLater(() -> {
                    uiContext.setOfflineMode(false);
                    toolbar.onEcuConnected();
                    tuneLink = bp;
                    toolbar.setBaselineImage(toWrite.clone());
                    connectedTuneAdopted(bp);
                    uiContext.fireConfigImageChanged(toWrite);
                });
            });
            return true;
        }

        // Different firmware signature: migrate only the edited fields that also exist on the ECU.
        // ponytail: name-based field migration on the EDT; fine for a one-shot connect dialog.
        ConfigurationImage baseline = toolbar.getBaselineImage();
        if (baseline == null) {
            baseline = offlineEdits; // no baseline => nothing detectable as an edit
        }
        OfflineEditMigration.Plan plan = OfflineEditMigration.computePlan(baseline, offlineEdits, offlineIni, ecuIni);

        StringBuilder msg = new StringBuilder();
        msg.append("The connected ECU uses a different firmware than your offline tune.\n\n")
                .append("Offline tune signature:\n    ").append(offlineSig).append("\n")
                .append("Connected ECU signature:\n    ").append(ecuSig).append("\n\n")
                .append(plan.migratable.size()).append(" of your edited field(s) can be migrated to this ECU.\n");
        if (!plan.incompatible.isEmpty()) {
            msg.append(plan.incompatible.size())
                    .append(" edited field(s) do not exist on this ECU and will be skipped:\n")
                    .append(formatFieldList(plan.incompatible)).append("\n");
        }
        msg.append("\nMigrate your edits to the connected ECU, or use the ECU's current tune?\n")
                .append("Closing this dialog keeps your local edits (offline) without changing the ECU.");

        int choice = JOptionPane.showOptionDialog(content, msg.toString(),
                "ECU Signature Mismatch", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE,
                null, new Object[]{"Migrate to ECU", "Use ECU Tune"}, "Migrate to ECU");
        switch (reconcileOutcome(false, choice, plan.migratable.isEmpty())) {
            case USE_ECU:
                return false; // "Use ECU Tune", or nothing migratable — adopt the ECU tune
            case KEEP_LOCAL:
                // Dialog dismissed — keep local edits, stay offline. No raw burn: the layouts differ,
                // so burning stays disabled until the user reconnects and reconciles deliberately.
                return true;
            default: // MIGRATE
                break;
        }

        final ConfigurationImage merged = OfflineEditMigration.apply(bp.getControllerConfiguration(), ecuIni, plan.migratable);
        final IniFileModel targetIni = ecuIni;
        uiContext.getLinkManager().submit(() -> {
            bp.uploadChanges(merged); // uploads + burns + caches the image
            SwingUtilities.invokeLater(() -> {
                uiContext.setOfflineMode(false);
                toolbar.onEcuConnected();
                sessionImage.set(merged.clone());
                tuneLink = bp;
                toolbar.setBaselineImage(merged.clone());
                connectedTuneAdopted(bp);
                String key = currentKey.get();
                right.update(key, targetIni, sessionImage.get());
                uiContext.fireConfigImageChanged(merged);
            });
        });
        return true;
    }

    /** Formats a field-name list for a dialog, truncating long lists. */
    private static String formatFieldList(List<String> fields) {
        final int max = 15;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(fields.size(), max); i++) {
            sb.append("    • ").append(fields.get(i)).append("\n");
        }
        if (fields.size() > max) {
            sb.append("    … and ").append(fields.size() - max).append(" more\n");
        }
        return sb.toString();
    }
}
