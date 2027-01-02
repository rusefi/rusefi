package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.VeAnalyzeFilter;
import com.rusefi.autotune.ApplyReview;
import com.rusefi.autotune.ApplySequence;
import com.rusefi.autotune.Limits;
import com.rusefi.autotune.LiveTrims;
import com.rusefi.autotune.LtftTrims;
import com.rusefi.autotune.LiveTuning;
import com.rusefi.autotune.TrimRecovery;
import com.rusefi.autotune.AutotuneSession;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.core.OutputChannelSnapshot;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.SensorSubscription;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.widgets.CommandIcon;
import com.rusefi.ui.widgets.JoinedButtons;
import com.rusefi.ui.widgets.StatusChip;
import com.rusefi.ui.widgets.ToolbarStrip;

import javax.swing.*;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.util.*;
import java.util.List;

/**
 * Coordinates preview, manual Apply and live tuning in the Console. The session processes every queued poll in
 * order, while Swing refreshes from one snapshot per batch.
 */
public final class VeAutotunePane extends JPanel {
    private final UIContext context;
    final StatusChip status = new StatusChip();
    final JButton review = new JButton("Review plan");
    final JLabel summary = new JLabel();
    final JToggleButton collect = new JToggleButton("Preview", CommandIcon.PLAY);
    final VeLimitsPanel limits;
    private final JPanel filters = new JPanel(new GridBagLayout());
    private int filterRow;
    VeJointGrid joint;
    final JTabbedPane tables = new JTabbedPane();
    final JTabbedPane settings = new JTabbedPane();
    final JComboBox<VeReadoutSmoother.Mode> smoothing = new JComboBox<>(VeReadoutSmoother.Mode.values());
    final JTextArea diagnostics = new JTextArea(5, 40);

    private JPanel readouts() {
        JPanel panel = new JPanel(new BorderLayout());
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT));
        controls.add(new JLabel("AFR / lambda display smoothing"));
        smoothing.setSelectedItem(VeReadoutSmoother.Mode.NORMAL);
        smoothing.addActionListener(e -> {
            for (VeCellGrid grid : previews) {
                grid.readout.setMode((VeReadoutSmoother.Mode) smoothing.getSelectedItem());
            }
            displaySnapshot();
        });
        controls.add(smoothing);
        controls.add(new JLabel("Only the dashboard number is smoothed."));
        panel.add(controls, BorderLayout.NORTH);
        diagnostics.setEditable(false);
        diagnostics.setLineWrap(true);
        diagnostics.setWrapStyleWord(true);
        panel.add(new JScrollPane(diagnostics));
        return panel;
    }

    private void updateDiagnostics() {
        if (live != null) {
            String text = live.diagnostics(trims);
            if (!text.equals(diagnostics.getText())) {
                diagnostics.setText(text);
            }
        }
    }
    final VeResultCard report = new VeResultCard(this::closeReport, this::showReportCells);
    private VeSessionResult result;
    private VeSessionResult.Line highlighted;
    private boolean reviewingStop;
    private AutotuneSession.Result stopped;
    private ConfigurationImage stoppedImage;
    private ConfigurationImage sessionStart;

    private void closeReport() {
        highlighted = null;
        settings.setSelectedIndex(0);
        for (VeCellGrid grid : previews) {
            grid.mark(Collections.emptyList());
        }
    }

    private void clearReport() {
        reviewingStop = false;
        highlighted = null;
        stopped = null;
        stoppedImage = null;
        result = null;
        settings.remove(report);
        report.export = null;
        report.save.setVisible(false);
        for (VeCellGrid grid : previews) {
            grid.mark(Collections.emptyList());
            grid.view.stopped = null;
            grid.clearChanges();
        }
    }

    private void showReportCells(VeSessionResult.Line line) {
        if (result == null || result.tables() != previews.size()) {
            return;
        }
        highlighted = line;
        int first = -1;
        for (int bank = 0; bank < previews.size(); bank++) {
            List<int[]> cells = result.cells(line, bank);
            previews.get(bank).mark(cells);
            if (!cells.isEmpty() && first < 0) {
                first = bank;
            }
        }
        if (first >= 0) {
            tables.setSelectedIndex(first);
        }
    }

    void toggleLock(int bank, AutotuneSession.Cell cell) {
        if (session == null || finalUpload.isRunning() || applyTimer.isRunning() || burn.busy()
                || live != null && live.inFlight()) {
            applyState.setText("Wait for the ECU operation to finish before changing locks.");
            return;
        }
        session.setLocked(bank, cell.row, cell.column, !cell.locked);
        displaySnapshot();
    }

    private void copyLocks(AutotuneSession.Result from) {
        for (int bank = 0; bank < from.tables.size(); bank++) {
            for (AutotuneSession.Cell cell : from.tables.get(bank).cells) {
                if (cell.locked) {
                    session.setLocked(bank, cell.row, cell.column, true);
                }
            }
        }
    }
    private final List<Filter> checks = new ArrayList<>();
    private final Map<String, Double> filterLimits = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    final VeCockpit cockpit = new VeCockpit(new VeStatusStrip());
    final List<VeCellGrid> previews = new ArrayList<>();
    private boolean configured;
    private boolean synced;
    private boolean fresh;
    private final javax.swing.Timer timer = new javax.swing.Timer(100, e -> pollFeed());
    private SensorCentral.ResponseListenerToken listener;
    private LiveTrims trims;
    private ApplySequence sequence;
    private VeLiveEcu applying;
    private TrimRecovery recovery;
    private BinaryProtocol recoveryLink;
    private boolean reconciling;
    private TrimRecovery.Action action = TrimRecovery.Action.NONE;
    final JButton recover = new JButton("Recover trims");
    final VeBurn burn;
    private double uptime = Double.NaN;
    private double loadError = Double.NaN;
    private boolean restarted;
    private boolean restoring;
    private boolean burnDueAtStart;
    private boolean burnOnStop;
    private ConfigurationImage burnedDuringRun;
    private double latestRpm = Double.NaN;
    java.nio.file.Path recoveryDirectory = java.nio.file.Paths.get(System.getProperty("user.home"), ".rusefi", "ve-trims");
    final JTextArea applyState = new JTextArea(2, 40);
    private final javax.swing.Timer applyTimer = new javax.swing.Timer(100, e -> pollApply());
    private final JLabel footer = new JLabel();
    AutotuneSession session;
    VeSampleQueue pending;
    private VeSampleQueue.FrameClock clock;
    private long lastFrame;
    private ConfigurationImage baseline;
    private BinaryProtocol protocol;
    private IniFileModel ini;

    private final java.util.function.LongSupplier clockMillis;
    VeStartCopy startCopy;
    final JLabel copyState = new JLabel();
    private long copyNumber;

    public static final String SETTINGS_NODE = "ve_autotune";
    final VeCellMemory memory;
    private final Runnable savePreferences;
    private ConfigurationImage beforeApply;
    private ApplyReview pendingFuel;
    private AutotuneSession suspendedPreview;
    private VeViewState viewState;
    private boolean tuneMissing;
    private ConfigurationImage confirmedFuelImage;
    private AutotuneSession fuelSource;
    private AutotuneSession previousSession;

    public VeAutotunePane(UIContext context) {
        this(context, new Node(), () -> {});
    }

    public VeAutotunePane(UIContext context, Node preferences, Runnable savePreferences) {
        this(context, () -> System.nanoTime() / 1_000_000, preferences, savePreferences);
        startCopy = new VeStartCopy(com.rusefi.util.RestorePointStore.shared());
    }

    VeAutotunePane(UIContext context, java.util.function.LongSupplier clockMillis) {
        this(context, clockMillis, new Node(), () -> {});
    }

    VeAutotunePane(UIContext context, java.util.function.LongSupplier clockMillis, Node preferences, Runnable savePreferences) {
        super(new BorderLayout());
        this.savePreferences = savePreferences;
        memory = new VeCellMemory(preferences);
        this.clockMillis = clockMillis;
        this.context = context;
        limits = new VeLimitsPanel(this::drainAnalysis, this::displaySnapshot, preferences, savePreferences);
        burn = new VeBurn(context, applyState::setText);
        // A Burn mid-run changes what Restore needs to persist, even if more edits follow.
        context.addTuneBurnTakenListener(image -> {
            if (live != null && !restoring && image != null && liveEcu.connection() != null && matches(image)) {
                burnedDuringRun = image.clone();
                burnDueAtStart = true;
            }
        });
        recover.setVisible(false);
        recover.addActionListener(e -> confirmRecovery());
        runLive.setEnabled(false);
        runLive.setToolTipText(START_HINT);
        runLive.addActionListener(e -> {
            if (live != null) {
                drainAnalysis();
                burnOnStop = !restarted && canWrite() && !feedExpired();
                stopLive("Live tuning stopped.");
                refresh();
                return;
            }
            refresh();
            if (canStart()) {
                AutotuneSession reviewed = session;
                ConfigurationImage shown = baseline;
                String blocked = rescueBlocker();
                VeLiveWindow dialog = new VeLiveWindow(session.snapshot().tables, session.describeLimits(limits.current()),
                    VeStartLines.review(session, trims, fresh, blocked));
                dialog.rescue.setEnabled(blocked == null);
                dialog.rescue.setToolTipText(blocked);
                boolean[] selected = dialog.open(this);
                if (selected != null) {
                    startLive(reviewed, shown, selected, dialog.rescue.isEnabled() && dialog.rescue.isSelected());
                }
            }
        });
        reset.setToolTipText("Discard the collected samples");
        add(createToolbar(reset), BorderLayout.NORTH);
        JPanel page = new JPanel(new BorderLayout(12, 12));
        page.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        JPanel tableCard = new JPanel(new BorderLayout()) {
            @Override
            public void doLayout() {
                cockpit.setStripRoom(getWidth());
                int needed = tables.getPreferredSize().width;
                int free = Math.max(VeCockpit.widest(0), getWidth() - needed - 24);
                cockpit.setRoom(free);
                cockpit.growFor(getWidth(), getHeight(), width -> width <= free);
                boolean wide = VeCockpit.wideFor(getWidth()) && getHeight() >= cockpit.columnFloor(true);
                boolean low = !wide && getHeight() - cockpit.stripHeightWithCards() < 240
                    && getHeight() - cockpit.cylinders.inlineHeight() >= cockpit.sideFloor();
                cockpit.setArrangement(wide, low);
                String edge = wide || low ? BorderLayout.EAST : BorderLayout.NORTH;
                if (low && cockpit.cylinders.getParent() != this) {
                    add(cockpit.cylinders, BorderLayout.NORTH);
                }
                BorderLayout layout = (BorderLayout) getLayout();
                if (!edge.equals(layout.getConstraints(cockpit))) {
                    remove(cockpit);
                    add(cockpit, edge);
                }
                super.doLayout();
            }
        };
        cockpit.setRoom(VeCockpit.WIDTH);
        cockpit.setVisible(false);
        tableCard.add(cockpit, BorderLayout.EAST);
        tableCard.setBackground(themed("Console.Card.background", Color.WHITE));
        tableCard.setBorder(BorderFactory.createLineBorder(themed("Console.Card.borderColor", Color.LIGHT_GRAY)));
        tables.setBackground(tableCard.getBackground());
        tables.addChangeListener(e -> {
            updateStatus();
            updateCockpit();
            updateFooter();
        });
        tableCard.add(tables);

        settings.addTab("Sample filters", createFiltersCard());
        settings.addTab("VE limits", new JScrollPane(limits));
        settings.addTab("Readouts and LTFT", readouts());
        readinessCard = new VeIntroCard(preferences, savePreferences, () -> settings.setSelectedIndex(0));
        readinessCard.whatStartDoes.addActionListener(e -> {
            if (startHelp == null) {
                startHelp = new VeDetailsWindow(SwingUtilities.getWindowAncestor(this), "What Start does", this::startText);
            }
            startHelp.open();
        });
        settings.addTab(VeIntroCard.TITLE, readinessCard);
        if (!VeIntroCard.hidden(preferences)) {
            settings.setSelectedComponent(readinessCard);
        }
        details.addActionListener(e -> {
            if (detailsWindow == null) {
                detailsWindow = new VeDetailsWindow(SwingUtilities.getWindowAncestor(this), VeDetailsWindow.TITLE, this::detailsText);
            }
            detailsWindow.open();
        });
        settings.addChangeListener(e -> {
            updateReadiness();
            if (settings.getSelectedIndex() == 2) {
                updateDiagnostics();
            }
        });
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tableCard, settings) {
            private boolean initial = true;

            @Override
            public void doLayout() {
                if (initial && getHeight() > 0) {
                    initial = false;
                    setDividerLocation(Math.min(460, getHeight() * 2 / 3));
                }
                super.doLayout();
            }
        };
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setResizeWeight(0.7);
        page.add(split);
        footer.setText("VE preview");
        footer.setForeground(themed("Console.Tuning.mutedForeground", Color.GRAY));
        JPanel bottom = new JPanel(new BorderLayout());
        applyState.setEditable(false);
        applyState.setOpaque(false);
        applyState.setLineWrap(true);
        applyState.setWrapStyleWord(true);
        JPanel information = new JPanel(new BorderLayout(8, 0));
        information.add(footer);
        information.add(details, BorderLayout.EAST);
        bottom.add(information, BorderLayout.NORTH);
        bottom.add(applyState);
        bottom.add(copyState, BorderLayout.SOUTH);
        page.add(bottom, BorderLayout.SOUTH);
        add(page);
        collect.addItemListener(e -> {
            takeTypedFilters();
            if (collect.isSelected() && reviewingStop) {
                reviewingStop = false;
                displaySnapshot();
            }
            if (collect.isSelected() && COLLECTION_STOPPED.equals(applyState.getText())) {
                applyState.setText("");
            }
            if (pending != null) {
                pending.setCollecting(collect.isSelected());
            }
            updateStatus();
            updateGlide();
            collect.setText(collect.isSelected() ? "Pause" : "Preview");
            collect.setIcon(collect.isSelected() ? CommandIcon.PAUSE : CommandIcon.PLAY);
        });
        reset.addActionListener(e -> {
            takeTypedFilters();
            resetSession();
        });
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & (HierarchyEvent.SHOWING_CHANGED | HierarchyEvent.DISPLAYABILITY_CHANGED)) != 0) {
                if (isShowing()) {
                    refresh();
                    timer.start();
                } else if (!keepPolling()) {
                    pauseFeed();
                }
            }
        });
    }

    /** Live tuning, Preview/Pause and Reset on the left, status chip and sample counts on the right, like Knock Analyzer's toolbar. */
    private JComponent createToolbar(JButton reset) {
        // light accent tint while collecting, instead of the toolbar's grey selected fill
        collect.putClientProperty(com.formdev.flatlaf.FlatClientProperties.STYLE,
            "toolbar.selectedBackground: $Console.Status.accent.background");
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, JoinedButtons.ROW_GAP, 0));
        left.setOpaque(false);
        left.add(new JoinedButtons(runLive));
        collect.setToolTipText("Collect samples for review without writing to the ECU.");
        left.add(new JoinedButtons(collect));
        left.add(new JoinedButtons(reset));
        review.setEnabled(false);
        review.addActionListener(e -> {
            refresh();
            if (session != null) {
                new VeApplyWindow(this, session).open();
            }
        });
        left.add(new JoinedButtons(review));
        restore.setVisible(false);
        restore.addActionListener(e -> restoreStart(previousRun, message ->
            JOptionPane.showConfirmDialog(this, message, "Restore starting VE",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.OK_OPTION));
        left.add(restore);
        left.add(new JoinedButtons(burn.button));
        left.add(recover);

        // A stray Space after a click must not write, burn, discard or stop tuning.
        for (AbstractButton action : new AbstractButton[]{runLive, collect, review, burn.button, restore, reset, recover}) {
            action.setRequestFocusEnabled(false);
            for (boolean released : new boolean[]{false, true}) {
                action.getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_SPACE, 0, released), "none");
            }
            action.getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ENTER"), "activateVeAction");
            action.getActionMap().put("activateVeAction", new AbstractAction() {
                @Override
                public void actionPerformed(java.awt.event.ActionEvent event) {
                    action.doClick(0);
                }
            });
            if (action != collect && action != reset) {
                action.addActionListener(event -> takeTypedFilters());
            }
        }

        // a row that centres the chips vertically on the taller buttons, where FlowLayout would top-align them
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, JoinedButtons.ROW_GAP, 0) {
            @Override
            public void layoutContainer(Container target) {
                super.layoutContainer(target);
                for (Component child : target.getComponents()) {
                    child.setLocation(child.getX(), (target.getHeight() - child.getHeight()) / 2);
                }
            }
        });
        right.setOpaque(false);
        summary.setForeground(UIManager.getColor("Console.Tuning.mutedForeground"));
        right.add(status);
        right.add(summary);

        JPanel toolbar = new ToolbarStrip(new BorderLayout()) {
            @Override
            public void doLayout() {
                int available = getWidth() - getInsets().left - getInsets().right - left.getPreferredSize().width;
                int needed = status.getPreferredSize().width + summary.getPreferredSize().width + 3 * JoinedButtons.ROW_GAP;
                summary.setVisible(available >= needed);
                super.doLayout();
            }
        };
        toolbar.setBorder(BorderFactory.createEmptyBorder(8, 0, 9, JoinedButtons.ROW_END_INSET - JoinedButtons.ROW_GAP));
        toolbar.add(left, BorderLayout.CENTER);
        toolbar.add(right, BorderLayout.EAST);
        return toolbar;
    }

    static final String COLLECTION_STOPPED =
        "Sample collection stopped because the tune changed. Press Preview to continue once it matches ECU RAM.";
    private static final String START_HINT = "Pause collection, apply pending limits and sync ECU RAM in Auto write mode.";
    final JButton runLive = new JButton("Live tuning…");
    private final JButton reset = new JButton("Reset", CommandIcon.RESET);
    final JButton restore = new JButton("Restore starting VE");
    LiveTuning previousRun;
    private VeLiveEcu previousEcu;
    private ConfigurationImage previousImage;

    private void forgetRun() {
        if (previousEcu != null) {
            previousEcu.close();
        }
        previousSession = null;
        previousRun = null;
        previousEcu = null;
        previousImage = null;
        restore.setVisible(false);
    }

    private boolean stillCurrent() {
        return previousRun != null && previousEcu.connection() != null && previousEcu.working() != null
            && previousEcu.ram() != null && Arrays.equals(previousImage.getContent(), previousEcu.working().getContent())
            && Arrays.equals(previousImage.getContent(), previousEcu.ram().getContent());
    }

    private boolean readyToRestore(LiveTuning reviewed) {
        refresh();
        if (reviewed == null || reviewed != previousRun || !stillCurrent() || !canRestoreRun(reviewed)
                || !reviewed.canRestore(previousImage)) {
            applyState.setText("Cannot restore. Check the connection, working tune and ECU RAM.");
            return false;
        }
        return true;
    }

    private boolean canRestoreRun(LiveTuning run) {
        if (run == null) {
            return false;
        }
        LiveTuning.RestoreMode mode = run.restoreMode(trims, monotonicMillis());
        return mode != LiveTuning.RestoreMode.BLOCKED
            && startBlocker(mode == LiveTuning.RestoreMode.WITHOUT_TRIMS) == null;
    }

    private boolean stoppedNow() {
        return fresh && latestRpm == 0 && pending != null && pending.lastArrival() != 0
            && System.nanoTime() - pending.lastArrival() <= LiveChannelFeed.STALE_MILLIS * 1_000_000L;
    }

    void restoreStart(LiveTuning reviewed, java.util.function.Predicate<String> confirm) {
        if (!readyToRestore(reviewed)) {
            return;
        }
        LiveTuning.RestoreMode mode = reviewed.restoreMode(trims, monotonicMillis());
        if (mode == LiveTuning.RestoreMode.BLOCKED) {
            return;
        }
        LiveTuning.RestoreCut cut = reviewed.restoreCut(previousImage, mode);
        boolean stopped = stoppedNow();
        String message = mode == LiveTuning.RestoreMode.WITHOUT_TRIMS
            ? "The ECU has reloaded the moved trims. Restore VE without those trims and keep hand-edited fuel?"
            : "Return VE to the start of this run in ECU RAM? LTFT stays in place.";
        if (mode == LiveTuning.RestoreMode.START_FUEL) {
            message = "Restore starting fuel in RAM? VE will include the trims verified at Start. "
                + "Excluded negative trims stay excluded. Review and Burn separately.";
        }
        if (cut.cells > 0) {
            message += String.format(java.util.Locale.ROOT,
                "\nThis reduces VE in %d cells by up to %.1f%%.", cut.cells, 100 * cut.largestFraction);
            if (!stopped) {
                message += "\nThe engine may be running. Removing fuel can make the mixture lean.";
            }
        }
        if (!confirm.test(message) || !readyToRestore(reviewed)) {
            return;
        }
        if (cut.cells > 0 && stopped && !stoppedNow()) {
            applyState.setText("Engine state changed. Review Restore again.");
            return;
        }
        if (!reviewed.restore(monotonicMillis(), previousImage, trims, mode)) {
            applyState.setText("Tuning refused the restore.");
            return;
        }
        clearReport();
        restoring = true;
        if (mode != LiveTuning.RestoreMode.START) {
            burnDueAtStart = true;
        }
        beforeLiveWrite = baseline;
        live = previousRun;
        fuelSource = previousSession;
        liveEcu = previousEcu;
        previousEcu = null;
        forgetRun();
        baseline = liveEcu.working().clone();
        review.setEnabled(false);
        reset.setEnabled(false);
        burn.update(false);
        limits.freeze(false);
        awaitFinalUpload("Restoring starting VE.");
    }

    private LiveTuning live;
    private VeLiveEcu liveEcu;
    private final javax.swing.Timer finalUpload = new javax.swing.Timer(100, e -> pollFinalUpload());
    // Stop waits out the original upload deadline, even when the feed timer stops.
    private long uploadDeadline;

    private boolean canWrite() {
        return protocol != null && protocol == context.getBinaryProtocol() && !protocol.isClosed()
            && ini == context.iniFileState.getIniFileModel() && !context.isOfflineMode()
            && context.isTuneTakenIn() && !context.isTuneBurnRunning() && !context.isTuneReviewInProgress()
            && context.isRemoteTuningAllowed() && context.getLinkManager().canEditRemoteTune()
            && !context.getLinkManager().isRemoteSupportOperator() && !context.tuneWriteSettings.isManual();
    }

    final VeIntroCard readinessCard;
    final JButton details = new JButton("Details…");
    private final VeFrameRate frameRate = new VeFrameRate();
    private VeDetailsWindow detailsWindow;
    private VeDetailsWindow startHelp;

    private String rescueBlocker() {
        return context.isRemoteOperator() ? "Rescue requires a local connection." : session.rescueBlocker();
    }

    private String startBlocker() {
        return startBlocker(false);
    }

    private String startBlocker(boolean returningTrims) {
        if (live != null || finalUpload.isRunning()) {
            return "Finish the current live run and its uploads first.";
        }
        if (session == null || !synced || protocol == null) {
            return "Connect and sync the working tune with ECU RAM.";
        }
        if (restarted || !fresh) {
            return "Waiting for fresh ECU readings.";
        }
        if (collect.isSelected()) {
            return "Pause sample collection before starting live tuning.";
        }
        if (limits.pendingEdits()) {
            return "Apply or discard pending VE limits.";
        }
        if (applyTimer.isRunning() || burn.busy() || action != TrimRecovery.Action.NONE
                && !(returningTrims && action == TrimRecovery.Action.CLEAR)) {
            return "Wait for Apply, Burn or trim recovery to finish.";
        }
        if (context.tuneWriteSettings.isManual()) {
            return "Switch to Auto write mode in Tuning.";
        }
        if (!canWrite()) {
            return "Live edits are unavailable. Check permissions and finish any tune review.";
        }
        if (!matches(context.getCurrentConfigurationImage()) || !matches(protocol.getControllerConfiguration())) {
            return "Sync the working tune with ECU RAM.";
        }
        return null;
    }

    private boolean canStart() {
        return startBlocker() == null;
    }

    private String startText() {
        if (session == null || !synced) {
            return "Connect and sync the working tune with ECU RAM.";
        }
        return VeStartLines.review(session, trims, fresh, rescueBlocker()) + "\n" + session.describeLimits(limits.current())
            + "\nSelect the banks to change. Unselected banks are monitored only."
            + "\nRescue requires separate consent at each Start. Restore VE cannot undo saved trim changes.";
    }

    private void updateReadiness() {
        if (settings.getSelectedComponent() != readinessCard) {
            return;
        }
        String blocker = startBlocker();
        List<VeIntroCard.Item> checks = new ArrayList<>();
        checks.add(new VeIntroCard.Item(synced, synced ? "Working tune matches ECU RAM" : "Sync the working tune"));
        checks.add(new VeIntroCard.Item(fresh, fresh ? "Receiving live data" : "Waiting for live data"));
        checks.add(new VeIntroCard.Item(blocker == null,
            blocker == null ? "Review the banks and limits before starting." : blocker));
        List<String> facts = new ArrayList<>();
        if (session != null && live == null && synced) {
            for (int i = 0; i < previews.size(); i++) {
                AutotuneSession.Table table = previews.get(i).tune;
                boolean ready = fresh && Double.isFinite(session.readout(i)) && table.stopMessage == null;
                String message = table.stopMessage != null ? table.stopMessage
                    : ready ? "Wideband reading available" : "Waiting for a valid wideband reading";
                checks.add(new VeIntroCard.Item(ready, table.title + " · " + message));
            }
            facts.addAll(VeStartLines.facts(session, trims, rescueBlocker()));
        }
        readinessCard.show(checks, facts);
        readinessCard.fold(session != null && synced && live == null && !previews.isEmpty()
            ? VeIntroCard.ready(checks.size()) : null, blocker == null, monotonicMillis() / 1000.0);
    }

    String detailsText() {
        StringBuilder text = new StringBuilder();
        if (fresh && Double.isFinite(frameRate.rate())) {
            text.append(String.format(Locale.ROOT, "Live data %.1f frames/s\n", frameRate.rate()));
            if (frameRate.slow()) {
                text.append(frameRate.text(context.sensorLogger.isLoggingEveryChannel())).append('\n');
            }
        } else {
            text.append("Waiting for live data rate\n");
        }
        if (session == null) {
            return text.append(startText()).toString();
        }
        if (live != null) {
            text.append(session.displayEnrichment().details()).append("\n");
            text.append(live.diagnostics(trims));
            Boolean tuning = fresh ? session.tuningNow() : null;
            if (tuning != null) {
                text.append("\nECU tuning detector ").append(tuning ? "active" : "inactive");
            }
        } else {
            text.append(startText());
        }
        for (VeCellGrid grid : previews) {
            AutotuneSession.Table table = grid.tune;
            text.append("\n\n").append(table.title).append(" · ").append(grid.view.line.text)
                .append("\n").append(grid.view.results.getText());
            if (fresh && table.rejection != null) {
                text.append("\nLatest delayed sample · ").append(table.rejection.text);
            }
            if (fresh && !grid.view.reading.origin.isEmpty()) {
                text.append("\n").append(grid.view.reading.text()).append(" · ").append(grid.view.reading.origin);
            }
            for (Map.Entry<com.rusefi.autotune.RejectReason, Double> item : table.rejectedSeconds.entrySet()) {
                text.append(String.format(Locale.ROOT, "\n%.2f s · %s", item.getValue(), item.getKey().text));
            }
            for (AutotuneSession.Cell raw : table.cells) {
                AutotuneSession.Cell cell = grid.view.displayed(raw);
                String note = VeCellExplanation.reversionNote(cell.flaggedShare, cell.flaggedFuelPercent);
                if (!note.isEmpty()) {
                    text.append("\n").append(Limits.number(cell.y, table.loadRatio)).append(" ").append(table.loadUnit)
                        .append(" at ").append(Limits.number(cell.x)).append(" RPM · ").append(note);
                }
            }
            if (fresh && table.liveRow >= 0 && table.liveColumn >= 0) {
                AutotuneSession.Cell cell = grid.view.displayed(table.cell(table.liveRow, table.liveColumn));
                text.append("\n").append(grid.view.monitor ? "Monitor only" : VeCellExplanation.guidance(cell, grid.view.live))
                    .append("\n").append(VeCellExplanation.measurement(cell))
                    .append("\n").append(VeCellExplanation.evidence(cell));
            }
        }
        return text.append("\n\nAnalysis channels\n").append(String.join(", ", subscribedChannels())).toString();
    }

    void startLive(AutotuneSession reviewed, boolean[] selected) {
        startLive(reviewed, baseline, selected, false);
    }

    private void startLive(AutotuneSession reviewed, ConfigurationImage shown, boolean[] selected, boolean rescue) {
        refresh();
        if (baseline != shown || reviewed != session || !canStart()) {
            applyState.setText("Tune or connection changed. Review live tuning again.");
            return;
        }
        burnedDuringRun = null;
        burnDueAtStart = burn.liveDue();
        forgetRun();
        clearReport();
        LiveTrims.AtStart startTrims = trims == null ? null : trims.atStart(monotonicMillis());
        AutotuneSession.Result before = session.snapshot();
        long received = lastFrame;
        unsubscribe();
        configure();
        if (session == null) {
            applyState.setText("Cannot start live tuning. Check the tune and INI.");
            return;
        }
        copyLocks(before);
        beforeLiveWrite = null;
        live = session.beginLive(selected);
        live.captureStartTrims(startTrims);
        liveEcu = adapter();
        liveEcu.enableAutomaticVe();
        diagnostics.setText("");
        if (recovery != null && recoveryLink == protocol) {
            live.rememberMove(recovery, baseline);
        }
        sessionStart = baseline.clone();
        live.start(liveEcu, monotonicMillis() / 1000.0);
        if (startCopy != null) {
            long number = ++copyNumber;
            copyState.setText("");
            startCopy.keep(baseline, context.getWorkingSecondaryTunePages(), ini, saved -> {
                if (!saved && number == copyNumber) {
                    copyState.setText(VeStartCopy.FAILED);
                }
            });
        }
        lastFrame = received;
        sequence = null;
        subscribe();
        if (rescue && !context.isRemoteOperator() && live.enableRescue(liveEcu, trims,
                () -> monotonicMillis() / 1000.0, pending::runningOnLink)) {
            liveEcu.enableClear();
        }
        collect.setSelected(true);
        reset.setEnabled(false);
        review.setEnabled(false);
        burn.update(false);
        recover.setEnabled(false);
        limits.freeze(true);
        for (Filter check : checks) {
            if (check.limit != null) {
                check.limit.setEnabled(false);
            }
        }
        displaySnapshot();
        if (settings.getSelectedComponent() == readinessCard) {
            settings.setSelectedIndex(2);
        }
        runLive.setText("Stop live tuning");
        updateReadiness();
        runLive.setToolTipText("Stop and burn the working tune after ECU RAM confirms the last VE change.");
        applyState.setText("Live tuning started. Waiting for fresh samples.");
    }

    private void stopLive(String reason) {
        if (live == null || finalUpload.isRunning()) {
            return;
        }
        live.stop(reason);
        awaitFinalUpload(reason);
    }

    private void awaitFinalUpload(String reason) {
        unsubscribe();
        burn.update(false);
        runLive.setEnabled(false);
        if (live.inFlight()) {
            if (restoring) {
                uploadDeadline = monotonicMillis() + LiveTuning.CONFIRM_MILLIS;
            }
            applyState.setText(reason + " Waiting for ECU RAM confirmation.");
            finalUpload.start();
            pollFinalUpload();
        } else {
            finishLive(reason);
        }
    }

    private void pollFinalUpload() {
        pollFinalUpload(monotonicMillis());
    }

    void pollFinalUpload(long nowMillis) {
        if (!finalUpload.isRunning()) {
            return;
        }
        if (liveEcu.connection() == null || !matches(liveEcu.working())) {
            finishLive("Connection or tune changed. Last upload unconfirmed.");
            return;
        }
        if (nowMillis >= uploadDeadline) {
            finishLive("Timed out waiting for ECU RAM. Last upload unconfirmed.");
            return;
        }
        double now = nowMillis / 1000.0;
        recordLiveWrite();
        live.tick(now, false, null);
        if (!live.inFlight()) {
            finishLive(live.message(now) + (matches(liveEcu.ram()) ? " RAM confirmed." : " Last upload unconfirmed."));
        }
    }

    private void finishLive(String reason) {
        boolean requestBurn = burnOnStop;
        burnOnStop = false;
        saveMarks(true);
        finalUpload.stop();
        editDeadline = 0;
        boolean confirmed = !restarted && !live.inFlight() && liveEcu.connection() != null
            && matches(liveEcu.ram()) && matches(liveEcu.working());
        confirmedFuelImage = confirmed ? baseline : null;
        if (recovery != null) {
            try {
                recovery.checkpoint();
            } catch (java.io.IOException failure) {
                requestBurn = false;
                reason += " Could not save trim recovery state. Verify LTFT before switching off.";
            }
        }
        boolean changed = confirmed && !restoring && live.canRestore(baseline) && !matches(burnedDuringRun);
        if (confirmed && (restoring || changed)) {
            burn.bind(protocol, null, recovery);
            // Restoring an unburned run returns to the original flash state unless an earlier run was pending.
            boolean backToFlash = restoring && burn.liveDue() && !burnDueAtStart;
            burn.trackLive(backToFlash ? null : baseline);
        }
        if (confirmed && !restoring) {
            stopped = session.snapshot();
            reviewingStop = true;
            stoppedImage = baseline.clone();
            result = VeSessionResult.atStop(stopped, live);
            report.export = new VeSessionCsv(ini, sessionStart, stoppedImage, stopped, live);
            report.save.setVisible(true);
            report.setResult(result);
            settings.addTab(VeResultCard.TITLE, report);
            settings.setSelectedComponent(report);
        }
        restoring = false;
        if (confirmed && live.canRestore(baseline)) {
            previousSession = session;
            previousRun = live;
            previousEcu = liveEcu;
            previousImage = baseline.clone();
            restore.setVisible(true);
            restore.setEnabled(false);
        } else {
            liveEcu.close();
        }
        updateDiagnostics();
        diagnostics.setText("Last run · " + reason + "\n" + diagnostics.getText());
        if (!live.clearResult().isEmpty()) {
            reason += " " + live.clearResult();
        }
        applyState.setText(reason + (burn.liveDue() ? " Changes in RAM. Burn to keep them after power off." : ""));
        live = null;
        liveEcu = null;
        configured = false;
        runLive.setText("Live tuning…");
        runLive.setToolTipText(START_HINT);
        runLive.setEnabled(false);
        reset.setEnabled(true);
        if (requestBurn && changed && canWrite()) {
            burn.burnOnStop(protocol, baseline);
        }
    }

    private long editDeadline;

    private boolean acceptEdit(ConfigurationImage image) {
        if (!session.acceptEdit(baseline, image)) {
            return false;
        }
        baseline = image.clone();
        for (AutotuneSession.Table table : session.snapshot().tables) {
            bindMarks(table);
        }
        saveMarks(true);
        // Do not attribute polls queued during the external upload to either tune.
        pending.drainTo(clock, (time, values, collecting) -> {
            observeRestart(values);
            session.add(time, values, false);
        });
        displaySnapshot();
        return true;
    }

    private void saveMarks(boolean force) {
        if (memory.save(System.currentTimeMillis(), force)) {
            savePreferences.run();
        }
    }

    private void bindMarks(AutotuneSession.Table table) {
        double[] x = new double[table.columns];
        double[] y = new double[table.rows];
        for (AutotuneSession.Cell cell : table.cells) {
            x[cell.column] = cell.x;
            y[cell.row] = cell.y;
        }
        long now = System.currentTimeMillis();
        memory.use(VeCellMemory.identity(ini, baseline), table.name, x, y, now);
        for (AutotuneSession.Cell cell : table.cells) {
            memory.check(table.name, cell.row, cell.column, cell.proposal.oldVe, now);
        }
    }

    private void recordWrite(ConfigurationImage before, ConfigurationImage after) {
        long now = System.currentTimeMillis();
        for (VeCellGrid grid : previews) {
            String name = grid.tune.name;
            ArrayIniField field = (ArrayIniField) ini.findIniField(name).orElseThrow();
            Double[][] old = ConfigurationImageGetterSetter.getArrayValues(field, before);
            Double[][] next = ConfigurationImageGetterSetter.getArrayValues(field, after);
            for (AutotuneSession.Cell cell : grid.tune.cells) {
                int y = cell.row;
                int x = cell.column;
                if (!old[y][x].equals(next[y][x])) {
                    memory.wrote(name, y, x, next[y][x], now);
                }
            }
        }
        saveMarks(false);
    }

    private ConfigurationImage beforeLiveWrite;

    private void recordLiveWrite() {
        if (beforeLiveWrite != null && live.inFlight() && matches(liveEcu.ram())) {
            recordWrite(beforeLiveWrite, baseline);
            if (!restoring) {
                burn.bind(protocol, null, recovery);
                burn.trackLive(baseline);
            }
            if (recovery != null && recoveryLink == protocol) {
                recovery.confirmedWrite(beforeLiveWrite, baseline);
            }
            beforeLiveWrite = null;
        }
    }

    private boolean feedExpired() {
        return System.currentTimeMillis() - lastFrame > LiveChannelFeed.STALE_MILLIS
            || fresh && (System.nanoTime() - pending.lastArrival()) / 1_000_000 > LiveChannelFeed.STALE_MILLIS;
    }

    private void pollLive() {
        if (live.inFlight() && monotonicMillis() >= uploadDeadline) {
            live.stop("ECU RAM confirmation timed out.");
            finishLive("Timed out waiting for ECU RAM. Last upload unconfirmed.");
            return;
        }
        if (burn.busy() && liveEcu.connection() != null && matches(liveEcu.working()) && !live.inFlight()) {
            burn.update(false);
            drainAnalysis();
            if (restarted || feedExpired()) {
                stopLive("ECU restarted or live data expired during Burn.");
            }
            return;
        }
        if (editDeadline != 0 && monotonicMillis() >= editDeadline) {
            stopLive("Live tuning stopped because the Tuning edit timed out. Verify ECU RAM.");
            return;
        }
        if (canWrite() && !live.inFlight() && !matches(liveEcu.working()) && liveEcu.working() != null) {
            live.interruptClear();
            if (editDeadline == 0) {
                editDeadline = monotonicMillis() + LiveTuning.CONFIRM_MILLIS;
            }
            ConfigurationImage ram = liveEcu.ram();
            if (ram != null && Arrays.equals(ram.getContent(), liveEcu.working().getContent())) {
                if (acceptEdit(liveEcu.working())) {
                    // An edit made in Tuning survives Restore and may itself need burning.
                    burnDueAtStart = true;
                    if (restarted) {
                        stopLive("ECU restarted during an edit. Verify VE and LTFT.");
                        return;
                    }
                    editDeadline = 0;
                    lastFrame = System.currentTimeMillis();
                    applyState.setText("Edit confirmed. Waiting for fresh readings.");
                    fresh = false;
                    return;
                }
            } else {
                applyState.setText("Waiting for Tuning to upload the edit.");
                return;
            }
        }
        editDeadline = 0;
        if (!canWrite() || !matches(liveEcu.working()) || !live.inFlight() && !matches(liveEcu.ram())) {
            stopLive("Live tuning stopped because the connection, tune or write permissions changed.");
            return;
        }
        drainAnalysis();
        if (restarted) {
            live.stop("ECU restarted.");
            finishLive("ECU restarted. Verify VE and LTFT before starting again.");
            return;
        }
        if (feedExpired()) {
            stopLive("Live tuning stopped because live data expired.");
            return;
        }
        if (fresh) {
            double now = monotonicMillis() / 1000.0;
            recordLiveWrite();
            live.tick(now, Double.isFinite(latestRpm) && latestRpm > 0, trims);
            if (!live.active()) {
                stopLive(live.message(now));
                return;
            }
            if (!matches(liveEcu.working())) {
                beforeLiveWrite = baseline;
                baseline = liveEcu.working().clone();
                uploadDeadline = monotonicMillis() + LiveTuning.CONFIRM_MILLIS;
            }
            burn.update(!live.inFlight() && !live.clearing());
            displaySnapshot();
            if (settings.getSelectedIndex() == 2) {
                updateDiagnostics();
            }
            applyState.setText(live.message(now) + " " + live.rescueStatus());
        }
    }

    void resetSession() {
        clearReport();
        suspendedPreview = null;
        baseline = null;
        refresh();
    }

    // Switching tabs hides this pane while its tabbed parent stays visible.
    private boolean keepPolling() {
        return isDisplayable() && getParent() != null && getParent().isShowing()
            && (live != null || collect.isSelected());
    }

    private void pollFeed() {
        if (!timer.isRunning()) {
            return;
        }
        if (!isShowing() && !keepPolling()) {
            pauseFeed();
            return;
        }
        refresh();
    }

    boolean pollingForUnitTest() {
        return timer.isRunning();
    }

    /** A later subscription starts a new timing segment. */
    void pauseFeed() {
        timer.stop();
        stopLive("Live tuning stopped when the tab closed.");
        saveMarks(true);
        VeSampleQueue previous = pending;
        unsubscribe();
        burn.update(false);
        if (previous != null && session != null) {
            restarted = false;
            previous.drainTo(clock, (time, values, collecting) -> {
                observeRestart(values);
                session.add(time, values, collecting && !restarted);
            });
            if (restarted) {
                invalidateRestartedRun();
            }
        }
    }

    private void unsubscribe() {
        collect.setSelected(false);
        if (listener != null) {
            listener.remove();
            listener = null;
        }
        pending = null;
        frameRate.reset();
        cockpit.target.setGliding(false);
        cockpit.target.show(Collections.emptyList());
        for (VeCellGrid grid : previews) {
            grid.view.clearAim();
            grid.resetReadings();
        }
        if (trims != null) {
            trims.disconnect();
        }
        fresh = false;
        lastFrame = 0;
    }

    private boolean matches(ConfigurationImage image) {
        return baseline == image || (baseline != null && image != null
            && Arrays.equals(baseline.getContent(), image.getContent()));
    }

    void refresh() {
        if (finalUpload.isRunning()) {
            pollFinalUpload();
            if (finalUpload.isRunning()) {
                return;
            }
        }
        if (live != null) {
            pollLive();
            if (live != null) {
                return;
            }
        }
        if (previousRun != null && !stillCurrent() && !(applyTimer.isRunning() && pendingFuel != null
                && pendingFuel.usesTrimPage && previousEcu.connection() != null)) {
            forgetRun();
        }
        runLive.setEnabled(false);
        BinaryProtocol bp = context.getBinaryProtocol();
        if (bp != protocol) {
            uptime = Double.NaN;
            loadError = Double.NaN;
        }
        if ((bp != protocol || bp == null || bp.isClosed() || ini != context.iniFileState.getIniFileModel()
                || recoveryLink != null && recoveryLink != bp) && !applyTimer.isRunning()) {
            sequence = null;
            recovery = null;
            recoveryLink = null;
            burn.bind(null, null, null);
            burn.update(false);
        }
        if (sequence != null && !sequence.busy() && sequence.tuneChanged(context.getCurrentConfigurationImage())) {
            applyState.setText(sequence.message());
        }
        IniFileModel model = context.iniFileState.getIniFileModel();
        ConfigurationImage image = context.getCurrentConfigurationImage();
        ConfigurationImage ram = context.isOfflineMode() || bp == null || bp.isClosed()
            ? null : bp.getControllerConfiguration();
        boolean ready = image != null && ram != null && Arrays.equals(image.getContent(), ram.getContent());
        if (stopped != null && (!ready || protocol != bp || ini != model
                || !Arrays.equals(stoppedImage.getContent(), image.getContent()))) {
            clearReport();
        }
        if (configured && synced && ready && bp == protocol && ini == model && session != null
                && pending != null && baseline != null && !matches(image) && !applyTimer.isRunning()
                && sequence == null && !context.isTuneReviewInProgress()) {
            acceptEdit(image);
        }
        if (!configured || bp != protocol || ini != model || !matches(image) || synced != ready) {
            // not configured: a live run just ended and said why; no baseline: Reset; no RAM or another link: disconnected
            boolean stoppedByEdit = configured && collect.isSelected() && baseline != null && image != null && ram != null
                && protocol == bp && ini == model;
            configured = true;
            unsubscribe();
            if (stoppedByEdit) {
                applyState.setText(COLLECTION_STOPPED);
            }
            tuneMissing |= image == null || bp == null || bp.isClosed();
            if (!ready && session != null && sequence == null && !applyTimer.isRunning()) {
                suspendedPreview = session;
            }
            if (protocol != bp || ini != model) {
                suspendedPreview = null;
                tuneMissing = false;
                confirmedFuelImage = null;
                fuelSource = null;
                session = null;
            }
            protocol = bp;
            if (ini != model) {
                filterLimits.clear();
            }
            ini = model;
            synced = ready;
            baseline = image == null ? null : image.clone();
            configure();
        }
        if (session == null) {
            burn.update(false);
            recover.setVisible(false);
            updateReadiness();
            return;
        }
        if (listener == null) {
            subscribe();
        }
        drainAnalysis();
        long arrival = pending.lastArrival();
        if ((fresh || collect.isEnabled()) && (arrival != 0 && (System.nanoTime() - arrival) / 1_000_000 > LiveChannelFeed.STALE_MILLIS
                || System.currentTimeMillis() - lastFrame > LiveChannelFeed.STALE_MILLIS)) {
            fresh = false;
            frameRate.reset();
            if (trims != null) {
                trims.disconnect();
            }
            collect.setSelected(false);
            collect.setEnabled(false);
            for (Filter check : checks) {
                check.update(Collections.emptyMap());
            }
            displaySnapshot();
            status.show("Waiting for live data", StatusChip.Tone.NEUTRAL);
        }
        updateRecovery();
        runLive.setEnabled(canStart());
        restore.setEnabled(canRestoreRun(previousRun));
        updateReadiness();
    }

    private void observeRestart(Map<String, Double> values) {
        double seconds = values.getOrDefault("seconds", Double.NaN);
        double error = values.getOrDefault("ltftLoadError", Double.NaN);
        restarted |= seconds < uptime || trims != null && (values.getOrDefault("ltftLoadPending", 0.0) >= 0.5
            || error >= 0.5 && loadError < 0.5);
        if (Double.isFinite(seconds)) {
            uptime = seconds;
        }
        if (Double.isFinite(error)) {
            loadError = error;
        }
    }

    private void invalidateRestartedRun() {
        clearReport();
        if (burn.liveDue() || previousRun != null) {
            applyState.setText("ECU restarted. Verify VE and LTFT before starting again.");
            forgetRun();
            burn.trackLive(null);
        }
    }

    private boolean drainAnalysis() {
        if (session == null || pending == null) {
            return false;
        }
        // Check every poll. A short LTFT reload can start and end between two UI updates.
        restarted = false;
        Map<String, Double> frame = pending.drainTo(clock, (time, values, collecting) -> {
            observeRestart(values);
            frameRate.add(time);
            session.add(time, values, collecting && !restarted);
            for (int bank = 0; bank < previews.size(); bank++) {
                VeCellGrid grid = previews.get(bank);
                grid.view.sample(time, session.rpm(bank), session.load(bank));
                grid.lastReading = session.readout(bank);
                grid.addReading(time);
            }
        });
        if (restarted) {
            invalidateRestartedRun();
            if (live != null) {
                return false;
            }
        }
        if (frame == null) {
            return false;
        }
        latestRpm = frame.getOrDefault(VeEngineWatch.RPM, Double.NaN);
        fresh = true;
        lastFrame = System.currentTimeMillis();
        collect.setEnabled(live == null);
        for (Filter check : checks) {
            check.update(frame);
        }
        if (trims != null && !applyTimer.isRunning() && (live == null || !live.clearing() && !live.giveWay())) {
            readTrims();
        }
        if (live == null) {
            displaySnapshot();
        }
        return true;
    }

    private long monotonicMillis() {
        return clockMillis.getAsLong();
    }

    private void readTrims() {
        VeSampleQueue subscription = pending;
        LiveTrims owner = trims;
        LiveTrims.Request request = owner.request(monotonicMillis());
        if (request == null) {
            return;
        }
        BinaryProtocol link = protocol;
        LiveTuning run = live;
        int piece = run == null ? request.size : VeLiveEcu.readSize(ini, request.size);
        context.getLinkManager().submit(() -> {
            byte[] data = null;
            try {
                if (!link.isClosed()) {
                    data = run == null ? link.readFromPage(request.page, request.offset, request.size)
                        : LtftTrims.readGivingWay((offset, size) -> link.readFromPage(request.page, offset, size),
                            request.offset, request.size, piece, run::giveWay);
                }
            } catch (RuntimeException ignored) {
                // A link closed during the read has no usable page.
            }
            byte[] answer = data;
            SwingUtilities.invokeLater(() -> {
                if (trims != owner || context.getBinaryProtocol() != link || link.isClosed() || pending != subscription) {
                    return;
                }
                // Observe any intervening ECU restart before accepting this reply.
                refresh();
                if (trims == owner && fresh) {
                    owner.complete(request, answer, monotonicMillis());
                    displaySnapshot();
                }
            });
        });
    }

    private Set<String> subscribedChannels() {
        Set<String> channels = new LinkedHashSet<>(session.channels());
        channels.add("seconds");
        if (ini.getAllOutputChannels().containsKey("isTuningNow") || ini.getExpressionOutputChannel("isTuningNow") != null) {
            channels.add("isTuningNow");
        }
        if (trims != null) {
            trims.channels(channels);
        }
        return channels;
    }

    private void subscribe() {
        String[] names = subscribedChannels().toArray(new String[0]);
        // Capture the queue, so an in-flight callback cannot reach a replacement tune or link.
        VeSampleQueue queue = new VeSampleQueue(names);
        pending = queue;
        SensorCentral sensors = SensorCentral.getInstance();
        listener = sensors.addListener(() -> {
            OutputChannelSnapshot snapshot = sensors.getCurrentSnapshot();
            queue.offer(snapshot == null ? 0 : snapshot.getSampledAtMillis(), System.nanoTime(),
                sensors.getOutputChannelMap());
        }, new SensorSubscription(names));
    }

    private void configure() {
        filters.removeAll();
        filterRow = 0;
        cockpit.setArrangement(true, false);
        cockpit.setVisible(false);
        int focused = -1;
        if (!previews.isEmpty()) {
            viewState = VeViewState.of(tables, previews, joint);
            for (int bank = 0; bank < previews.size(); bank++) {
                if (previews.get(bank).grid.isFocusOwner()) {
                    focused = bank;
                }
            }
        }
        joint = null;
        tables.removeAll();
        checks.clear();
        previews.clear();
        if (session != null && fuelSource == null) {
            fuelSource = session;
        }
        session = null;
        trims = null;
        footer.setText("VE preview");
        review.setEnabled(false);
        limits.bind(null);
        collect.setEnabled(false);
        status.show("Waiting for a tune", StatusChip.Tone.NEUTRAL);
        summary.setText("");
        if (ini == null || baseline == null) {
            return;
        }
        try {
            boolean resume = synced && suspendedPreview != null && suspendedPreview.resumePreview(baseline, tuneMissing);
            AutotuneSession analysis = resume ? suspendedPreview : new AutotuneSession(ini, baseline);
            if (synced) {
                if (!resume) {
                    boolean knownWrite = confirmedFuelImage != null && matches(confirmedFuelImage)
                        || sequence != null && sequence.wrote(baseline);
                    analysis.inheritFlaggedFuel(fuelSource, tuneMissing || !knownWrite);
                    clock = new VeSampleQueue.FrameClock();
                }
                suspendedPreview = null;
                tuneMissing = false;
                confirmedFuelImage = null;
                fuelSource = null;
                session = analysis;
                trims = analysis.enableLiveTrims();
                updateFooter();
                limits.bind(session);
                if (stopped != null) {
                    copyLocks(stopped);
                }
            }
            AutotuneSession.Result initial = analysis.snapshot();
            for (AutotuneSession.Table table : initial.tables) {
                VeCellGrid grid = new VeCellGrid(table);
                if (synced) {
                    bindMarks(table);
                    grid.view.memory = memory;
                }
                grid.readout.setMode((VeReadoutSmoother.Mode) smoothing.getSelectedItem());
                int bank = previews.size();
                if (session != null) {
                    grid.enableLocks(cell -> {
                        if (session == analysis) {
                            toggleLock(bank, cell);
                        }
                    });
                }
                if (stopped != null) {
                    grid.showChanges(stopped.tables.get(bank));
                }
                if (reviewingStop) {
                    grid.view.stopped = stopped.tables.get(bank);
                    grid.update(table, false);
                }
                previews.add(grid);
                tables.addTab(table.title, grid.panel);
            }
            if (initial.sharedAxes && VeJointNeed.tellApart(VeTableView.cylinderName(initial.tables.get(0).title),
                    VeTableView.cylinderName(initial.tables.get(1).title))) {
                joint = new VeJointGrid(previews.get(0), previews.get(1));
                tables.addTab("Both", joint.panel);
            }
            if (viewState != null) {
                viewState.restore(tables, previews, joint);
            }
            if (focused >= 0 && focused < previews.size()) {
                previews.get(focused).grid.requestFocusInWindow();
            }
            saveMarks(true);
            addFilterHeader();
            Set<String> seen = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (VeAnalyzeFilter filter : ini.getVeAnalyzeFilters()) {
                if (seen.add(filter.getName())) {
                    checks.add(new Filter(filter));
                }
            }
            if (!ini.getVeAnalyzeOptions().isEmpty()) {
                addFilterRow(bold("INI options"), new JLabel(String.join(", ", ini.getVeAnalyzeOptions())),
                    new JLabel(), new JLabel(), new JLabel());
            }
            review.setEnabled(session != null);
            status.show(synced ? "Waiting for live data" : "Connect and sync the working tune with ECU RAM",
                synced ? StatusChip.Tone.NEUTRAL : StatusChip.Tone.WARNING);
        } catch (RuntimeException ex) {
            session = null;
            trims = null;
            limits.bind(null);
            previews.clear();
            tables.removeAll();
            status.show("VE analysis unavailable: " + ex.getMessage(), StatusChip.Tone.BAD);
        }
        if (!previews.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (VeCellGrid grid : previews) {
                names.add(VeTableView.cylinderName(grid.tune.title));
            }
            cockpit.cylinders.setRows(names);
            cockpit.setVisible(true);
            updateCockpit();
        }
        revalidate();
        repaint();
    }

    String reviewText() {
        ApplyReview plan = session.review(context.getWorkingSecondaryTunePages());
        return VeApplyWindow.describe(plan);
    }

    String applyProblem(AutotuneSession owner, ApplyReview plan) {
        if (owner != session || !fresh || protocol == null || protocol != context.getBinaryProtocol()
                || protocol.isClosed() || context.isOfflineMode() || !matches(protocol.getControllerConfiguration())
                || !matches(context.getCurrentConfigurationImage())) {
            return "The connection or tune changed. Wait for fresh data and review again.";
        }
        if (collect.isSelected()) {
            return "Pause collection before applying.";
        }
        if (context.isTuneReviewInProgress() || !context.isRemoteTuningAllowed()
                || !context.getLinkManager().canEditRemoteTune()) {
            return "Tuning is unavailable or this connection cannot edit the tune.";
        }
        if (limits.pendingEdits()) {
            return "Use or reset the pending preview limits before applying.";
        }
        if (burn.busy() || !context.isTuneTakenIn()) {
            return "Wait for Tuning to finish and load this ECU.";
        }
        if (action != TrimRecovery.Action.NONE && plan.usesTrimPage) {
            return "Verify or recover the previous trim move before applying.";
        }
        if (applyTimer.isRunning() || sequence != null && sequence.busy()) {
            return "Wait for the previous Apply to finish.";
        }
        if (plan.usesTrimPage) {
            String problem = adapter().moveProblem();
            if (problem != null) {
                return problem;
            }
        }
        return owner.applyProblem(plan);
    }

    private VeLiveEcu adapter() {
        VeEngineWatch watch = new VeEngineWatch(System::currentTimeMillis);
        if (fresh && System.currentTimeMillis() - lastFrame <= LiveChannelFeed.STALE_MILLIS) {
            watch.poll(latestRpm);
        }
        return new VeLiveEcu(context, protocol, trims, watch);
    }

    void apply(AutotuneSession owner, ApplyReview shown, boolean[] selected) {
        refresh();
        String problem = applyProblem(owner, shown);
        if (problem != null) {
            applyState.setText(problem);
            return;
        }
        try {
            applying = adapter();
            recovery = shown.usesTrimPage ? owner.recovery(recoveryDirectory, VeLiveEcu.identity(protocol)) : null;
            recoveryLink = protocol;
            if (recovery != null) {
                applying.watchEngine();
            }
            beforeApply = baseline.clone();
            sequence = owner.apply(shown, selected, applying, monotonicMillis() / 1000.0, recovery);
            pendingFuel = shown;
            burn.bind(protocol, sequence, recovery);
            burn.update(false);
            pollApply();
        } catch (java.io.IOException | IllegalStateException | IllegalArgumentException refused) {
            applying.close();
            applyState.setText(refused.getMessage());
        }
    }

    void pollApply() {
        double now = monotonicMillis() / 1000.0;
        try {
            if (reconciling) {
                ApplySequence resumed = recovery.pollCheck(applying, now);
                applyState.setText(recovery.message());
                if (recovery.checking()) {
                    return;
                }
                reconciling = false;
                if (resumed == null) {
                    applyTimer.stop();
                    applying.close();
                    if (trims != null) {
                        trims.disconnect();
                    }
                    return;
                }
                sequence = resumed;
                burn.bind(recoveryLink, sequence, recovery);
            }
            if (recovery != null) {
                recovery.tick(now, applying.connection());
            } else {
                sequence.tick(now);
            }
        } catch (java.io.IOException | IllegalStateException failure) {
            reconciling = false;
            applyTimer.stop();
            if (pendingFuel != null && pendingFuel.usesTrimPage) {
                forgetRun();
            }
            applying.close();
            applyState.setText("Could not save trim recovery state. Check VE and LTFT before continuing. " + failure.getMessage());
            return;
        }
        applyState.setText(sequence.message());
        if (sequence.busy()) {
            applyTimer.start();
        } else {
            applyTimer.stop();
            if (previousRun != null && pendingFuel != null && pendingFuel.usesTrimPage) {
                // During the move the bridge image may differ from both endpoints.
                // Only its confirmed final image can replace the stopped run's baseline.
                ConfigurationImage ram = applying.ram();
                if (previousEcu.connection() != null && previousEcu.connection() == applying.connection()
                        && protocol == recoveryLink && ram != null && beforeApply != null
                        && Arrays.equals(previousImage.getContent(), beforeApply.getContent())
                        && previousRun.followMove(beforeApply, ram, pendingFuel, sequence)) {
                    previousImage = ram.clone();
                    if (trims != null) {
                        trims.disconnect();
                    }
                } else {
                    forgetRun();
                }
            }
            if (beforeApply != null && sequence.appliedToRam() && applying.connection() != null
                    && sequence.wrote(applying.ram()) && protocol == recoveryLink) {
                if (pendingFuel != null) {
                    AutotuneSession target = session == null ? fuelSource : session;
                    if (target != null) {
                        target.recordAppliedFuel(pendingFuel);
                    }
                }
                recordWrite(beforeApply, applying.ram());
                saveMarks(true);
            }
            pendingFuel = null;
            beforeApply = null;
            applying.close();
        }
    }

    private void updateRecovery() {
        if (applyTimer.isRunning() || burn.busy()) {
            burn.update(false);
            recover.setEnabled(false);
            return;
        }
        action = TrimRecovery.Action.NONE;
        if (trims != null && fresh && protocol != null) {
            try {
                if (recovery == null || recoveryLink != protocol) {
                    String id = VeLiveEcu.identity(protocol);
                    if (id != null && !id.trim().isEmpty()) {
                        recovery = session.recovery(recoveryDirectory, id);
                        recoveryLink = protocol;
                    }
                }
                if (recovery != null) {
                    action = recovery.inspect(trims, protocol.getControllerConfiguration());
                }
            } catch (java.io.IOException | IllegalArgumentException invalid) {
                action = TrimRecovery.Action.UNKNOWN;
            }
        }
        burn.bind(protocol, sequence, recovery);
        burn.update(fresh && !collect.isSelected() && action == TrimRecovery.Action.NONE);
        boolean resume = action == TrimRecovery.Action.RESUME;
        recover.setVisible(resume || action == TrimRecovery.Action.CLEAR);
        recover.setText(resume ? "Resume trim move" : "Clear returned trims");
        recover.setEnabled(!collect.isSelected() && context.isTuneTakenIn() && !context.isTuneReviewInProgress());
        if (action == TrimRecovery.Action.UNKNOWN) {
            applyState.setText("Cannot match the previous trim move. Verify VE and LTFT in Tuning.");
        } else if (recover.isVisible()) {
            applyState.setText(resume ? "A previous trim move did not finish. Stop the engine to resume."
                : "Stored trims are adding fuel corrections already included in the burned VE. Stop the engine to recover.");
        }
    }

    private void confirmRecovery() {
        TrimRecovery.Action shown = action;
        BinaryProtocol before = protocol;
        ConfigurationImage image = baseline;
        ApplyReview reviewed = session == null ? null : session.review(Collections.emptyMap());
        String prompt = shown == TrimRecovery.Action.CLEAR
            ? "Clear and save all learned trims on both banks, including any learned since the previous move?"
            : "Resume the recorded VE transfer and clear any remaining learned trims on both banks?";
        if (JOptionPane.showConfirmDialog(this, prompt, "Recover VE", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION) {
            return;
        }
        refresh();
        if (before != protocol || !matches(image) || shown != action || !recover.isEnabled() || !fresh
                || session == null || recovery == null || burn.busy() || applyTimer.isRunning()
                || reviewed == null || !reviewed.sameProposal(session.review(Collections.emptyMap()))) {
            applyState.setText("Recovery state changed. Check the current tune again.");
            return;
        }
        applying = adapter();
        String problem = applying.moveProblem();
        if (problem != null) {
            applyState.setText(problem);
            return;
        }
        try {
            applying.watchEngine();
            recovery.reconcile(shown, trims, applying, monotonicMillis() / 1000.0);
            pendingFuel = null;
            beforeApply = null;
            reconciling = true;
            applyTimer.start();
        } catch (java.io.IOException | IllegalStateException failure) {
            applying.close();
            applyState.setText(failure.getMessage());
        }
    }

    private boolean showingBoth() {
        return joint != null && tables.getSelectedComponent() == joint.panel;
    }

    private int selectedBank() {
        return showingBoth() ? joint.targetBank() : tables.getSelectedIndex();
    }

    private void updateFooter() {
        int bank = selectedBank();
        String message = live != null && bank >= 0 ? "Live tuning · " + live.trimStatus(bank)
            : "VE preview · " + (trims == null ? "Hover for evidence · Right-click a cell to lock it" : trims.status());
        if (fresh && frameRate.slow()) {
            message += " · " + frameRate.text(context.sensorLogger.isLoggingEveryChannel());
        }
        footer.setText(message);
        footer.setToolTipText(message);
    }

    private void updateGlide() {
        cockpit.target.setGliding(isShowing() && fresh && pending != null
            && (collect.isSelected() || live != null && live.active()));
    }

    VeStatus.Line leanWarning(int bank) {
        if (live == null || !live.lean(bank)) {
            return null;
        }
        String block = live.leanBlock(bank);
        String warning = "Lean at high load · Reduce load";
        return block == null ? new VeStatus.Line(VeStatus.Level.DANGER, warning)
            : new VeStatus.Line(VeStatus.Level.DANGER, warning + " · Fuel increase blocked",
                "Cannot add fuel because " + block);
    }

    private void updateCockpit() {
        int selected = selectedBank();
        if (!cockpit.isVisible() || selected < 0 || selected >= previews.size()) {
            return;
        }
        AutotuneSession.Table table = previews.get(selected).tune;
        limits.showTarget(fresh && Double.isFinite(table.judgedTime) ? table.target : Double.NaN);
        cockpit.showLive(fresh ? table.rpm : Double.NaN, fresh ? table.load : Double.NaN, table.loadUnit, table.loadRatio);
        List<VeCellTarget.Target> targets = new ArrayList<>();
        int[] counts = new int[3];
        int empty = 0;
        for (int bank = 0; bank < previews.size(); bank++) {
            VeTableView view = previews.get(bank).view;
            VeStatus.Line warning = leanWarning(bank);
            cockpit.cylinders.show(bank, warning == null ? view.line : warning, view.reading);
            if (bank == selected || previews.size() <= 2 && !showingBoth()) {
                targets.add(previews.size() == 2
                    ? VeBothCells.paired(view, previews.get(1 - bank).view, live != null && live.writing() && collect.isSelected())
                    : view.target);
            }
            for (int i = 0; i < counts.length; i++) {
                counts[i] += view.counts[i];
            }
            empty += view.empty;
        }
        cockpit.target.show(targets);
        updateGlide();
        if (showingBoth()) {
            joint.update(fresh);
            System.arraycopy(joint.counts, 0, counts, 0, counts.length);
            empty = joint.counts[VeCellNeed.Look.NO_DATA.ordinal()];
        }
        cockpit.showCounts(counts, empty);
    }

    private void displaySnapshot() {
        updateFooter();
        if (session == null) {
            return;
        }
        AutotuneSession.Result result = session.snapshot();
        int sampled = 0;
        int changed = 0;
        for (int i = 0; i < previews.size(); i++) {
            AutotuneSession.Table table = result.tables.get(i);
            previews.get(i).view.stopped = reviewingStop ? stopped.tables.get(i) : null;
            previews.get(i).view.live = live != null;
            previews.get(i).view.monitor = live != null && !live.selected(i);
            previews.get(i).view.enrichment = session.displayEnrichment();
            previews.get(i).update(table, fresh);
            previews.get(i).view.countBlock(table, monotonicMillis() / 1000.0, live != null && live.inFlight());
            if (live != null) {
                previews.get(i).showChanges(table);
                tables.setTitleAt(i, table.title + (live.selected(i) ? " · " + live.changed(i) + " changed" : " · Monitor"));
            }
            for (AutotuneSession.Cell cell : table.cells) {
                if (cell.steadySeconds > 0) {
                    sampled++;
                }
                if (cell.proposal.newVe != cell.proposal.oldVe) {
                    changed++;
                }
            }
        }
        if (this.result != null) {
            this.result.refresh(previews);
            report.setResult(this.result);
            if (highlighted != null) {
                for (int bank = 0; bank < previews.size(); bank++) {
                    previews.get(bank).mark(this.result.cells(highlighted, bank), false);
                }
            }
        }
        updateCockpit();
        if (reviewingStop) {
            summary.setText("Showing readings at Stop. Start collection for a new preview.");
            return;
        }
        summary.setText(sampled + (sampled == 1 ? " cell" : " cells") + " with data · "
            + changed + (changed == 1 ? " proposed change" : " proposed changes"));
        updateStatus();
    }

    private void updateStatus() {
        int index = selectedBank();
        if (!fresh || index < 0 || index >= previews.size()) {
            return;
        }
        if (live != null) {
            for (int bank = 0; bank < previews.size(); bank++) {
                if (live.lean(bank)) {
                    status.show("Lean at high load · " + previews.get(bank).tune.title + " · Reduce load", StatusChip.Tone.BAD);
                    return;
                }
            }
        }
        AutotuneSession.Table table = previews.get(index).tune;
        if (table.stopMessage != null) {
            status.show(table.stopMessage, StatusChip.Tone.BAD);
        } else if (!Double.isFinite(table.judgedTime)) {
            status.show("Waiting for delayed readings", StatusChip.Tone.NEUTRAL);
        } else if (table.rejection != null) {
            status.show(table.rejection.text, StatusChip.Tone.WARNING);
        } else if (collect.isSelected()) {
            status.show(live == null ? "Collecting" : "Live tuning", StatusChip.Tone.GOOD);
        } else {
            status.show("Ready", StatusChip.Tone.NEUTRAL);
        }
    }

    private JComponent createFiltersCard() {
        Color card = themed("Console.Card.background", Color.WHITE);
        filters.setBackground(card);
        JPanel holder = new JPanel(new BorderLayout());
        holder.setBackground(card);
        // rows stay at the top; the card's spare height stays empty below them
        holder.add(filters, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(holder);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(card);
        JLabel hint = new JLabel("A sample counts only when every filter passes");
        hint.setForeground(themed("Console.Tuning.mutedForeground", Color.GRAY));
        JPanel filterCard = new JPanel(new BorderLayout());
        filterCard.setBackground(card);
        filterCard.setBorder(BorderFactory.createLineBorder(themed("Console.Card.borderColor", Color.LIGHT_GRAY)));
        filterCard.add(ToolbarStrip.header("Sample filters", hint, null), BorderLayout.NORTH);
        filterCard.add(scroll);
        return filterCard;
    }

    private static final String[] FILTER_COLUMNS = {"Filter", "Reject when", "Limit", "Live value", "Status"};
    /** Share of spare width per column; the limit box keeps its own width. */
    private static final double[] FILTER_WEIGHTS = {0.24, 0.24, 0, 0.14, 0.38};

    private void addFilterHeader() {
        Color section = themed("Console.Card.sectionBackground", new Color(0xf7f8fa));
        JComponent[] cells = new JComponent[FILTER_COLUMNS.length];
        for (int i = 0; i < cells.length; i++) {
            JLabel label = new JLabel(FILTER_COLUMNS[i], i == 3 ? SwingConstants.RIGHT : SwingConstants.LEFT);
            label.setForeground(themed("Console.Tuning.mutedForeground", Color.GRAY));
            label.setFont(label.getFont().deriveFont(Font.BOLD));
            label.setOpaque(true);
            label.setBackground(section);
            cells[i] = label;
        }
        addFilterRow(cells);
    }

    /** One row of the filter table: padded cells with a line under the row. */
    private void addFilterRow(JComponent... cells) {
        Color line = themed("Console.Card.borderColor", Color.LIGHT_GRAY);
        for (int column = 0; column < cells.length; column++) {
            JComponent cell = cells[column];
            JPanel box = new JPanel(new BorderLayout());
            box.setOpaque(cell.isOpaque());
            box.setBackground(cell.getBackground());
            box.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, line),
                BorderFactory.createEmptyBorder(filterRow == 0 ? 6 : 8, 12, filterRow == 0 ? 6 : 8, 12)));
            box.add(cell, column == 2 || column == 4 ? BorderLayout.WEST : BorderLayout.CENTER);
            GridBagConstraints c = new GridBagConstraints();
            c.gridx = column;
            c.gridy = filterRow;
            c.weightx = FILTER_WEIGHTS[column];
            c.fill = GridBagConstraints.BOTH;
            filters.add(box, c);
        }
        filterRow++;
    }

    private static JLabel bold(String text) {
        JLabel label = new JLabel(text);
        label.setFont(label.getFont().deriveFont(Font.BOLD));
        return label;
    }

    private static JLabel muted(String text) {
        JLabel label = new JLabel(text);
        label.setForeground(themed("Console.Tuning.mutedForeground", Color.GRAY));
        return label;
    }

    private void takeTypedFilters() {
        for (Filter check : checks) {
            if (check.limit != null && check.limit.isEnabled()) {
                try {
                    check.limit.commitEdit();
                } catch (java.text.ParseException invalid) {
                    ((JSpinner.DefaultEditor) check.limit.getEditor()).getTextField().setValue(check.limit.getValue());
                }
            }
        }
    }

    private final class Filter {
        final VeAnalyzeFilter rule;
        final JLabel value = new JLabel("—", SwingConstants.RIGHT);
        final StatusChip state = new StatusChip();
        final JSpinner limit;

        Filter(VeAnalyzeFilter rule) {
            this.rule = rule;
            if (rule.isStandard()) {
                boolean custom = rule.getName().equalsIgnoreCase("std_Custom");
                state.show(custom ? "Unconfigured" : "Unsupported, blocked", custom ? StatusChip.Tone.NEUTRAL : StatusChip.Tone.WARNING);
                value.setForeground(themed("Console.Tuning.mutedForeground", Color.GRAY));
                addFilterRow(bold(rule.getName()), muted("—"), muted("—"), value, state);
                limit = null;
                return;
            }
            JLabel condition = new JLabel(rule.getOutputChannel() + " " + rule.getOperator());
            condition.setFont(new Font(Font.MONOSPACED, Font.PLAIN, condition.getFont().getSize()));
            condition.setForeground(themed("Console.Calibration.axisForeground", Color.DARK_GRAY));
            double threshold = filterLimits.getOrDefault(rule.getName(), rule.getDefaultValue());
            limit = new JSpinner(new SpinnerNumberModel(threshold, -Double.MAX_VALUE, Double.MAX_VALUE, 1.0));
            limit.setEnabled(session != null && rule.isUserAdjustable());
            sync();
            limit.getAccessibleContext().setAccessibleName(rule.getDisplayName());
            limit.addChangeListener(e -> {
                drainAnalysis();
                sync();
            });
            limit.setPreferredSize(new Dimension(110, limit.getPreferredSize().height));
            state.show("No data", StatusChip.Tone.NEUTRAL);
            addFilterRow(bold(rule.getDisplayName()), condition, limit, value, state);
        }

        void sync() {
            if (session != null && limit != null && rule.isUserAdjustable()) {
                double threshold = ((Number) limit.getValue()).doubleValue();
                if (!Double.isFinite(threshold)) {
                    limit.setValue(filterLimits.getOrDefault(rule.getName(), rule.getDefaultValue()));
                    return;
                }
                session.setFilterLimit(rule.getName(), threshold);
                filterLimits.put(rule.getName(), threshold);
            }
        }

        void update(Map<String, Double> frame) {
            if (limit == null) {
                return;
            }
            double reading = frame.getOrDefault(rule.getOutputChannel(), Double.NaN);
            boolean pass = AutotuneSession.passes(rule, reading, ((Number) limit.getValue()).doubleValue());
            if (Double.isFinite(reading)) {
                value.setText(String.format(Locale.ROOT, "%.2f", reading));
                state.show(pass ? "Pass" : "Blocked", pass ? StatusChip.Tone.GOOD : StatusChip.Tone.WARNING);
            } else {
                value.setText("—");
                state.show("No data", StatusChip.Tone.NEUTRAL);
            }
        }
    }

    private static Color themed(String key, Color fallback) {
        Color color = UIManager.getColor(key);
        return color != null ? color : fallback;
    }
}
