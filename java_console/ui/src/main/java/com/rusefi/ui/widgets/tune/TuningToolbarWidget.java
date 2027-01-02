package com.rusefi.ui.widgets.tune;

import com.devexperts.logging.Logging;
import com.formdev.flatlaf.FlatClientProperties;
import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageMetaVersion0_0;
import com.opensr5.ConfigurationImageWithMeta;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.IniField;
import com.rusefi.Timeouts;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import com.rusefi.io.UpdateOperationCallbacks;
import com.rusefi.io.serial.SerialIoStream;
import com.rusefi.maintenance.OfflineTuneLoader;
import com.rusefi.maintenance.OfflineEditMigration;
import com.rusefi.maintenance.jobs.AsyncJob;
import com.rusefi.maintenance.jobs.AsyncJobExecutor;
import com.rusefi.maintenance.jobs.JobHelper;
import com.rusefi.tune.xml.Msq;
import com.rusefi.tune.xml.Constant;
import com.rusefi.tune.xml.MsqFactory;
import com.rusefi.util.RestorePointStore;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.UndoTimeline;
import com.rusefi.ui.basic.LoadTuneHelper;
import com.rusefi.ui.widgets.JoinedButtons;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Toolbar for the Tune tab: Burn, Discard, Undo, and Redo buttons.
 * Also owns the undo/redo history stacks and the upload/debounce timers
 * so they are kept out of TuningPane.
 */
public class TuningToolbarWidget {
    private static final Logging log = Logging.getLogging(TuningToolbarWidget.class);
    private static final int MAX_UNDO = 15;
    private static final int IDLE_TIMEOUT_MS = 300;
    private static final int UPLOAD_DELAY_MS = 100;
    /** [tag:tune_autosave] How long after the last edit the changes are kept as the car's autosave. */
    static final int AUTOSAVE_DELAY_MS = 5000;
    /** Names of the icon-only tune controls: their accessible names and the bold start of their tooltips. */
    static final String BURN = "Burn to ECU";
    static final String DISCARD = "Discard changes";
    static final String UNDO = "Undo";
    static final String REDO = "Redo";
    private static final String BURN_WHAT = "Save the current tune to persistent ECU memory; values not yet"
        + " written to ECU RAM are written first";
    private static final String DISCARD_WHAT = "Restore the tune from the last load or burn. With ECU RAM write"
        + " set to Manual, choose to discard only what is not written yet";
    static final String BURN_NOTE = "Burned. Previous tune kept as a restore point";
    /** [tag:ram_write_mode] The Lua page's Write to ECU, for the tune: same name and pen icon. */
    static final String WRITE = "Write to ECU";
    private static final String WRITE_WHAT = "Send the changed values to ECU RAM (Ctrl+W). Only with ECU RAM write"
        + " set to Manual in the bottom bar; Burn keeps them after power off";
    static final String WRITE_NOTE = "Written to ECU RAM. Burn to keep after power off";
    /** Long enough to read the Burn note and click its link. */
    private static final int NOTE_MS = 8000;

    private final JPanel panel;
    private Window dialogOwner;
    private BiPredicate<String, Boolean> startTuneLoad;
    private Function<JComponent, Runnable> reviewHost = content -> null;
    private final JButton burnButton;
    /** [tag:ram_write_mode] On only in Manual, connected, with values ECU RAM does not have yet. */
    private final JButton writeButton;
    /** [tag:ram_write_mode] The mode last seen, so a switch back to Auto sends what Manual held back. */
    private boolean manualWrite;
    private final JButton discardButton;

    /** [tag:offline_tune] Shows offline / unburned-edit state. Empty when connected and clean. */
    private final JLabel stateLabel = new JLabel();
    /** [tag:tune_autosave] Whether the changes are kept as the car's autosave; empty with no changes to keep. */
    private final JLabel autosaveLabel = new JLabel();
    private final JButton reviewReconnectButton = new JButton("Review local edits");
    private Runnable retryReconnectReview;
    private volatile ReconnectReview reconnectReview;
    private final UIContext uiContext;
    /** The page widget and its shown key, for {@link #confirmUnwrittenThen}'s Discard. */
    private final CalibrationDialogWidget dialog;
    private final AtomicReference<String> shownKey;
    /**
     * [tag:ram_write_mode] Shows the unwritten-changes question and answers the option chosen, -1 for none;
     * a test replaces it, as headless Swing cannot show a dialog.
     */
    private UnwrittenQuestion unwrittenQuestion = (parent, message, options) -> JOptionPane.showOptionDialog(parent,
        message, "Unwritten Changes", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options,
        options[0]);
    private final Consumer<Runnable> submit;
    private final AtomicReference<ConfigurationImage> sessionImage;

    private final ArrayDeque<TuneSnapshot> undoStack = new ArrayDeque<>();
    private final ArrayDeque<TuneSnapshot> redoStack = new ArrayDeque<>();
    private final AtomicReference<ConfigurationImage> undoBaseline = new AtomicReference<>();

    /** [tag:offline_tune] Baseline image for discard — set when a tune is loaded (from ECU or MSQ file). */
    private ConfigurationImage baselineImage;
    private Map<Integer, ConfigurationImage> secondaryBaseline = Map.of();
    private Map<Integer, ConfigurationImage> secondaryRam = Map.of();
    private Map<Integer, ConfigurationImage> ramBeforeDisconnect = Map.of();
    // Saved-to-file is independent of loaded/burned. Before the first Save this tracks the opened tune
    // or the starting ECU image, so an untouched ECU tune does not prompt to be saved.
    private Map<Integer, ConfigurationImage> savedPages = Map.of();
    private String savedLayoutSignature;
    private final List<PendingRemoteTune> pendingRemoteTunes = new ArrayList<>();
    private CompletableFuture<TuneReviewDialog.Decision> pendingRemoteReview;
    private Consumer<Boolean> pendingResendEnabled;
    private boolean remoteResendInProgress;

    static final class PendingRemoteTune {
        final IniFileModel ini;
        final ConfigurationImage baseline;
        final ConfigurationImage edited;

        PendingRemoteTune(IniFileModel ini, ConfigurationImage baseline, ConfigurationImage edited) {
            this.ini = ini;
            this.baseline = baseline.clone();
            this.edited = edited.clone();
        }
    }

    private static final class TuneSnapshot {
        final ConfigurationImage main;
        final Map<Integer, ConfigurationImage> secondary;
        /** [tag:undo_timeline] when this step was made, or moved by undo or redo */
        final long stamp;

        TuneSnapshot(ConfigurationImage main, Map<Integer, ConfigurationImage> secondary, long stamp) {
            this.main = main;
            this.secondary = secondary;
            this.stamp = stamp;
        }
    }

    /** [tag:undo_timeline] Stamp of the edit still being grouped into a step (undoBaseline). */
    private long pendingStamp = UndoTimeline.NONE;
    static final String TUNE_CHANGE = "tune change";

    /** [tag:undo_timeline] The tune's history as seen by the shared undo keys. */
    private final UndoTimeline.Source tuneSource = new UndoTimeline.Source() {
        @Override
        public long undoStamp() {
            if (!undoButton.isEnabled()) {
                return UndoTimeline.NONE;
            }
            if (undoBaseline.get() != null) {
                return pendingStamp;
            }
            TuneSnapshot top = undoStack.peek();
            return top == null ? UndoTimeline.NONE : top.stamp;
        }

        @Override
        public long redoStamp() {
            TuneSnapshot top = redoStack.peek();
            return top == null || !redoButton.isEnabled() ? UndoTimeline.NONE : top.stamp;
        }

        @Override
        public String undo() {
            undoButton.doClick(0);
            return TUNE_CHANGE;
        }

        @Override
        public String redo() {
            redoButton.doClick(0);
            return TUNE_CHANGE;
        }
    };

    private final JButton undoButton = undoButton();
    private final JButton redoButton = redoButton();

    private AbstractAction loadTuneAction;
    /** Where the tune is kept before each Burn and Load tune. */
    private volatile RestorePointStore restorePoints = RestorePointStore.shared();
    private AbstractAction saveTuneAction;
    private AbstractAction saveTuneAsAction;
    private AbstractAction createRestorePointAction;
    /** Writes restore points made by hand off the EDT. */
    private java.util.concurrent.Executor fileWork = work -> new Thread(work, "restore-point").start();
    /** [tag:tune_autosave] Writes autosaves off the EDT, one at a time and in order, so an older one never wins. */
    private java.util.concurrent.Executor autosaveWork = java.util.concurrent.Executors.newSingleThreadExecutor(work -> {
        Thread thread = new Thread(work, "tune-autosave");
        thread.setDaemon(true);
        return thread;
    });
    /** [tag:tune_autosave] Restarted by each edit; keeps the changes when the edits pause. */
    private final Timer autosaveTimer = new Timer(AUTOSAVE_DELAY_MS, e -> autosaveNow());

    /** [tag:tune_autosave] What the autosave label says. */
    enum AutosaveStatus { NONE, PENDING, SAVED, FAILED }

    /** The last autosave's outcome, on the EDT. */
    private AutosaveStatus autosaveStatus = AutosaveStatus.NONE;
    /** When the last autosave was written; null when it held the tune already. */
    private java.time.LocalDateTime autosavedAt;
    private String autosaveFailure;
    /** The tune file the last autosave wrote too, by name; null when it wrote only the restore point. */
    private String autosavedFile;
    /** Ends a {@link #showNote} message: the toolbar state comes back. */
    private final Timer noteTimer = new Timer(NOTE_MS, e -> {
        noteShowing = false;
        refreshState();
    });
    /**
     * [tag:tune_autosave] The Discard note is up: a refresh with nothing pending keeps it until {@link #NOTE_MS} ends,
     * e.g. the one after the ECU's RAM is restored. Other notes give way to the next refresh.
     */
    private boolean noteShowing;
    /**
     * [tag:tune_autosave] Marks an autosave as not to be offered back, as the recovery banner's Dismiss does; set by
     * the console, nothing in tests.
     */
    private Consumer<RestorePointStore.RestorePoint> dismissAutosave = point -> { };
    /** The link of the note shown, null for none. */
    private Runnable noteAction;
    private Runnable showRestorePoints = () -> { };
    private final java.awt.event.MouseAdapter noteClick = new java.awt.event.MouseAdapter() {
        @Override
        public void mouseClicked(java.awt.event.MouseEvent e) {
            Runnable action = noteAction;
            if (action != null && SwingUtilities.isLeftMouseButton(e)) {
                action.run();
            }
        }
    };
    private final JFileChooser saveTuneChooser = createMsqFileChooser();

    private final Timer undoCommitTimer;
    private java.util.function.Supplier<Component> focusOwner =
        () -> KeyboardFocusManager.getCurrentKeyboardFocusManager().getPermanentFocusOwner();
    private final Timer uploadTimer;
    private BinaryProtocol scheduledUploadProtocol;
    private volatile boolean firmwareUpdateInProgress;
    private volatile boolean loadInProgress;
    private boolean burnInProgress;
    /** What waits for the running burn to finish, on the EDT; see {@link #whenBurnDone}. */
    private final List<Runnable> afterBurn = new ArrayList<>();
    /** [tag:exit_confirm] When a burn last worked, this session; null before one. */
    private java.time.LocalDateTime lastBurnAt;

    /**
     * [tag:ve_burn] What Tuning knows of the ECU's flash, kept on the link's thread, where writes and burns have one
     * order. The connection that took a main-page write from here with no burn of it since: {@link BinaryProtocol#burn}
     * sends its packet there. On any other it may send none, and does not say so.
     */
    private volatile BinaryProtocol unburnedWriteOn;
    /** [tag:ve_burn] The main page the ECU took a burn packet for last, and on which connection. */
    private volatile BinaryProtocol burnTakenOn;
    private volatile ConfigurationImage burnTakenOf;
    private boolean saveInProgress;
    private Runnable onBaselineChanged = () -> { };
    /** [tag:ram_write_mode] Re-marks unwritten values: after Write, a RAM restore or a mode switch. */
    private Runnable onRamChanged = () -> { };
    private volatile long editGeneration;
    private volatile long connectionGeneration;
    private final AtomicInteger uploadsInProgress = new AtomicInteger();
    private Consumer<String> errorHandler = message -> JOptionPane.showMessageDialog(null, message, "Error", JOptionPane.ERROR_MESSAGE);

    /**
     * @param uiContext      live context (BinaryProtocol, LinkManager)
     * @param right          the dialog widget — needed for get/update working image
     * @param currentKey     single-element array holding the currently displayed menu key
     * @param sessionImage   single-element array holding the accumulated session image
     * @param baselineImage  baseline image for discard (from ECU or loaded MSQ); may be null initially
     */
    public TuningToolbarWidget(UIContext uiContext,
                                CalibrationDialogWidget right,
                                 AtomicReference<String> currentKey,
                                 AtomicReference<ConfigurationImage> sessionImage,
                                 ConfigurationImage baselineImage,
                                 UpdateOperationCallbacks loadCallbacks,
                                 Runnable onLoadStarted,
                                 Consumer<Boolean> onLoadFinished) {
        this(uiContext, right, currentKey, sessionImage, baselineImage, loadCallbacks,
            onLoadStarted, onLoadFinished, operation -> uiContext.getLinkManager().submit(operation));
    }

    TuningToolbarWidget(UIContext uiContext,
                        CalibrationDialogWidget right,
                        AtomicReference<String> currentKey,
                        AtomicReference<ConfigurationImage> sessionImage,
                        ConfigurationImage baselineImage,
                        UpdateOperationCallbacks loadCallbacks,
                        Runnable onLoadStarted,
                        Consumer<Boolean> onLoadFinished,
                        Consumer<Runnable> submit) {
        this.uiContext = uiContext;
        this.dialog = right;
        this.shownKey = currentKey;
        this.submit = submit;
        this.sessionImage = sessionImage;
        this.baselineImage = baselineImage;
        this.savedPages = baselineImage == null ? Map.of() : Map.of(0, baselineImage.clone());
        IniFileModel initialIni = uiContext.iniFileState.getIniFileModel();
        this.savedLayoutSignature = initialIni == null ? null : initialIni.getSignature();
        uiContext.setSecondaryTuneListeners((id, before) -> {
            secondaryBaseline = copyPages(secondaryBaseline);
            secondaryBaseline.putIfAbsent(id, before.clone());
            savedPages = copyPages(savedPages);
            savedPages.putIfAbsent(id, before.clone());
            rememberSecondaryRam(workingSecondary(), Set.of(id));
            ++editGeneration;
            refreshState();
            autosaveSoon();
        }, id -> {
            ConfigurationImage burned = workingSecondary().get(id);
            if (burned != null) {
                secondaryBaseline = copyPages(secondaryBaseline);
                secondaryBaseline.put(id, burned.clone());
                refreshState();
            }
        });
        noteTimer.setRepeats(false);
        autosaveTimer.setRepeats(false);
        stateLabel.addMouseListener(noteClick);
        undoButton.setEnabled(false);
        redoButton.setEnabled(false);

        Runnable updateButtons = this::updateUndoButtons;

        undoCommitTimer = new Timer(IDLE_TIMEOUT_MS, e -> flushBeforeNavigate());
        undoCommitTimer.setRepeats(false);

        uploadTimer = new Timer(UPLOAD_DELAY_MS, e -> uploadPendingChanges());
        uploadTimer.setRepeats(false);

        burnButton = getBurnToEcuButton(uiContext, right, sessionImage);
        burnButton.setEnabled(uiContext.getBinaryProtocol() != null);

        writeButton = writeButton();
        writeButton.setEnabled(false);
        writeButton.addActionListener(e -> writeToEcu());
        manualWrite = uiContext.tuneWriteSettings.isManual();
        uiContext.tuneWriteSettings.addListener(() -> {
            if (SwingUtilities.isEventDispatchThread()) {
                onWriteModeChanged();
            } else {
                SwingUtilities.invokeLater(this::onWriteModeChanged);
            }
        });

        discardButton = getDiscardButton(uiContext, right, sessionImage, currentKey, updateButtons);
        discardButton.setEnabled(baselineImage != null);

        buildLoadTuneAction(uiContext, right, currentKey, sessionImage,
            loadCallbacks, onLoadStarted, onLoadFinished);
        buildSaveTuneAction(uiContext, right, sessionImage);

        undoButton.addActionListener(e -> {
            if (loadInProgress || reconnectReview != null || !uiContext.getLinkManager().canEditRemoteTune()) {
                return;
            }
            // an edit not yet grouped into a step becomes its own, so Undo takes back just that edit
            flushBeforeNavigate();
            if (undoStack.isEmpty()) {
                return;
            }
            ConfigurationImage image = sessionImage.get();
            if (image != null) {
                redoStack.push(new TuneSnapshot(image, workingSecondary(), uiContext.undoTimeline.stamp()));
            }
            restoreHistory(undoStack.pop());
            String key = currentKey.get();
            // [tag:detached_calibration_sync] Restored windows may be open before a primary page
            // is selected. Publish replacements even with a null key (also redo/discard/load below).
            right.update(key, uiContext.iniFileState.getIniFileModel(), sessionImage.get());
            publishReplacement();
            updateButtons.run();
            // the replaced tune can be clean again, or differ in another number of values
            refreshState();
            autosaveSoon();
        });

        redoButton.addActionListener(e -> {
            if (loadInProgress || reconnectReview != null || !uiContext.getLinkManager().canEditRemoteTune()) {
                return;
            }
            // a new edit, even one not yet grouped into a step, ends what can be redone
            flushBeforeNavigate();
            if (redoStack.isEmpty()) {
                updateButtons.run();
                return;
            }
            ConfigurationImage image = sessionImage.get();
            if (image != null) {
                undoStack.push(new TuneSnapshot(image, workingSecondary(), uiContext.undoTimeline.stamp()));
            }
            restoreHistory(redoStack.pop());
            String key = currentKey.get();
            right.update(key, uiContext.iniFileState.getIniFileModel(), sessionImage.get());
            publishReplacement();
            updateButtons.run();
            refreshState();
            autosaveSoon();
        });

        // sits on the Tuning tab's toolbar strip (TuningPane), which supplies the colour
        panel = layOut(CONTROLS_TOP, stateLabel, burnButton, writeButton,
            TuneWriteSwitch.create(uiContext.tuneWriteSettings), discardButton, undoButton, redoButton);
        // Load Tune after the icon buttons, before the state label
        panel.add(new JoinedButtons(new JButton(loadTuneAction)), panel.getComponentCount() - 1);
        // [tag:tune_autosave] after the state, which says what is not burned
        panel.add(styleAutosaveLabel(autosaveLabel));
        reviewReconnectButton.addActionListener(e -> {
            if (retryReconnectReview != null) {
                retryReconnectReview.run();
            }
        });
        installUndoKeys(panel, () -> true);
        uiContext.undoTimeline.register(tuneSource);

        // [tag:offline_tune] Refresh the state label whenever offline mode toggles (e.g. Load Tune
        // while disconnected). Edit/discard/burn/connect/disconnect paths call refreshState() directly.
        uiContext.addOfflineModeListener(offline -> SwingUtilities.invokeLater(this::refreshState));
        refreshState();
    }

    /**
     * Undo is on as soon as there is an edit to take back, even one still being grouped into a step; Redo
     * goes off at a new edit.
     */
    private void updateUndoButtons() {
        boolean editable = reconnectReview == null && uiContext.getLinkManager().canEditRemoteTune();
        boolean pending = undoBaseline.get() != null;
        undoButton.setEnabled(editable && (pending || !undoStack.isEmpty()));
        redoButton.setEnabled(editable && !pending && !redoStack.isEmpty());
    }

    public void refreshRemoteTuneControls() {
        updateUndoButtons();
        updateLoadControls();
        if (pendingResendEnabled != null) {
            pendingResendEnabled.accept(uiContext.getLinkManager().canEditRemoteTune());
        }
        if (reconnectReview != null && reconnectReview.setApplyAllowed != null) {
            reconnectReview.setApplyAllowed.accept(uiContext.getLinkManager().canEditRemoteTune());
        }
    }

    /**
     * Same controls as the Tuning toolbar [tag:console_theme]: 36 px square icon buttons (primary Burn
     * flame, outlined Write pen as on the Lua page, outlined Discard, Undo and Redo joined as one control),
     * then the state label in words.
     * [tag:tune_controls_position] Burn sits {@link #CONTROLS_LEFT} px from the screen edge and
     * {@link #CONTROLS_TOP} px below the tab row on both Tuning and Gauges, so switching tabs never moves it.
     */
    private static JPanel layOut(int vgap, JLabel label, JButton burn, JButton write, JComponent writeMode,
                                 JButton discard, JButton undo, JButton redo) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, JoinedButtons.ROW_GAP, vgap));
        row.setOpaque(false);
        // icon-only: square buttons, Burn as tall as the joined groups
        Dimension square = new Dimension(JoinedButtons.HEIGHT, JoinedButtons.HEIGHT);
        for (JButton button : new JButton[]{burn, write, discard, undo, redo}) {
            button.setPreferredSize(square);
        }
        row.add(burn);
        // [tag:ram_write_mode] a plain filled button like Burn: inside JoinedButtons it would be a flat
        // toolbar button, which does not paint its style's background, so on would look like off
        row.add(write);
        // [tag:ram_write_mode] Auto / Manual right after the Write pen it switches on and off
        row.add(writeMode);
        row.add(new JoinedButtons(discard));
        row.add(new JoinedButtons(undo, redo));
        label.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 0));
        row.add(label);
        return row;
    }

    /** [tag:tune_controls_position] Left inset of the Tuning strip (TuningPane) plus the row gap. */
    public static final int CONTROLS_LEFT = 4 + JoinedButtons.ROW_GAP;
    /** [tag:tune_controls_position] The Tuning toolbar row's vertical gap. */
    public static final int CONTROLS_TOP = 6;

    /**
     * Disabled Burn / Write / Auto-Manual / Discard / Undo / Redo laid out exactly like {@link #createMirrorControls()}, holding
     * their place on another screen until the Tuning pane (built on first use) supplies the live ones.
     */
    public static JComponent createPlaceholderControls() {
        JButton burn = burnButton();
        JButton[] buttons = {burn, writeButton(), discardButton(), undoButton(), redoButton()};
        for (JButton button : buttons) {
            button.setEnabled(false);
        }
        return layOut(0, new JLabel(), buttons[0], buttons[1], TuneWriteSwitch.createPlaceholder(), buttons[2],
            buttons[3], buttons[4]);
    }

    /**
     * Burn / Write / Auto-Manual / Discard / Undo / Redo for another screen, e.g. the Gauges toolbar, where settings windows edit
     * the same tune. Each button runs this toolbar's own handler and follows its enabled state, so both
     * places always agree; the label repeats the unburned-changes text.
     */
    public JComponent createMirrorControls() {
        return createMirrorControls(() -> true);
    }

    /**
     * As {@link #createMirrorControls()}, with the undo keys ([tag:tune_undo_keys]) working only while
     * {@code keysActive} holds, e.g. not while the Gauges screen uses Ctrl+Z for its own layout undo.
     */
    public JComponent createMirrorControls(BooleanSupplier keysActive) {
        JLabel label = new JLabel();
        // a note's link works here too
        label.addMouseListener(noteClick);
        Runnable syncLabel = () -> {
            label.setCursor(stateLabel.getCursor());
            label.setToolTipText(stateLabel.getToolTipText());
            label.setText(stateLabel.getText());
            label.setForeground(stateLabel.getForeground());
        };
        stateLabel.addPropertyChangeListener("text", e -> syncLabel.run());
        stateLabel.addPropertyChangeListener("foreground", e -> syncLabel.run());
        syncLabel.run();
        JPanel row = layOut(0, label, mirrorOf(burnButton), mirrorOf(writeButton),
            TuneWriteSwitch.create(uiContext.tuneWriteSettings), mirrorOf(discardButton),
            mirrorOf(undoButton), mirrorOf(redoButton));
        // [tag:tune_autosave] the autosave label, repeated
        JLabel autosave = styleAutosaveLabel(new JLabel());
        Runnable syncAutosave = () -> {
            autosave.setText(autosaveLabel.getText());
            autosave.setIcon(autosaveLabel.getIcon());
            autosave.setForeground(autosaveLabel.getForeground());
            autosave.setToolTipText(autosaveLabel.getToolTipText());
        };
        autosaveLabel.addPropertyChangeListener("text", e -> syncAutosave.run());
        autosaveLabel.addPropertyChangeListener("icon", e -> syncAutosave.run());
        autosaveLabel.addPropertyChangeListener("foreground", e -> syncAutosave.run());
        syncAutosave.run();
        row.add(autosave);
        installUndoKeys(row, keysActive);
        return row;
    }

    /**
     * Edit › Undo for the main window's menu: clicks the toolbar's Undo and follows its enabled state. Its
     * Ctrl+Z is shown as the accelerator; the menu item must not act on it ([tag:tune_undo_keys]).
     */
    public Action createUndoMenuAction() {
        return menuActionFor(undoButton, "Undo", UNDO_KEYS.get(0), "Undo the last tune change");
    }

    /** Edit › Redo, as {@link #createUndoMenuAction()}. */
    public Action createRedoMenuAction() {
        return menuActionFor(redoButton, "Redo", REDO_KEYS.get(0), "Redo the last undone tune change");
    }

    private static Action menuActionFor(JButton original, String name, KeyStroke key, String tip) {
        AbstractAction action = new AbstractAction(name) {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (original.isEnabled()) {
                    original.doClick(0);
                }
            }
        };
        action.putValue(Action.ACCELERATOR_KEY, key);
        action.putValue(Action.SHORT_DESCRIPTION, tip);
        action.setEnabled(original.isEnabled());
        original.addPropertyChangeListener("enabled", e -> action.setEnabled(original.isEnabled()));
        return action;
    }

    /** [tag:tune_undo_keys] Undo; Cmd is bound too, for Mac. */
    public static final List<KeyStroke> UNDO_KEYS = List.of(
        KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_Z, java.awt.event.InputEvent.CTRL_DOWN_MASK),
        KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_Z, java.awt.event.InputEvent.META_DOWN_MASK));
    /** [tag:tune_undo_keys] Redo, as in the Gauges layout editor: Ctrl+Y or Ctrl+Shift+Z. */
    public static final List<KeyStroke> REDO_KEYS = List.of(
        KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_Y, java.awt.event.InputEvent.CTRL_DOWN_MASK),
        KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_Z,
            java.awt.event.InputEvent.CTRL_DOWN_MASK | java.awt.event.InputEvent.SHIFT_DOWN_MASK),
        KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_Y, java.awt.event.InputEvent.META_DOWN_MASK),
        KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_Z,
            java.awt.event.InputEvent.META_DOWN_MASK | java.awt.event.InputEvent.SHIFT_DOWN_MASK));
    /** [tag:ram_write_mode] Write to ECU in Manual mode; Cmd too, for Mac. */
    static final List<KeyStroke> WRITE_KEYS = List.of(
        KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_W, java.awt.event.InputEvent.CTRL_DOWN_MASK),
        KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_W, java.awt.event.InputEvent.META_DOWN_MASK));
    static final String UNDO_KEY_ACTION = "tuneUndo";
    static final String REDO_KEY_ACTION = "tuneRedo";
    static final String WRITE_KEY_ACTION = "tuneWrite";

    /**
     * True for an undo, redo ([tag:tune_undo_keys]) or write ([tag:ram_write_mode]) key. A table that
     * starts a cell edit on any key must let these through, or the key opens an editor instead of reaching
     * the tune's Undo / Redo / Write.
     */
    public static boolean isTuneToolbarKey(java.awt.event.KeyEvent event) {
        int code = event.getKeyCode();
        return (event.isControlDown() || event.isMetaDown())
            && (code == java.awt.event.KeyEvent.VK_Z || code == java.awt.event.KeyEvent.VK_Y
                || code == java.awt.event.KeyEvent.VK_W);
    }

    /**
     * [tag:tune_undo_keys] While a value is being typed in a cell or axis editor ({@code entryOpen}), Ctrl+Z
     * cancels the typing as Esc does, and Ctrl+Y / Ctrl+Shift+Z do nothing; the next Ctrl+Z undoes the tune.
     * Otherwise the keys are passed on to the tune's Undo / Redo.
     */
    public static void bindUndoCancelsEntry(JComponent component, int condition, BooleanSupplier entryOpen,
                                            Runnable cancel) {
        InputMap keys = component.getInputMap(condition);
        UNDO_KEYS.forEach(key -> keys.put(key, "undoCancelsEntry"));
        REDO_KEYS.forEach(key -> keys.put(key, "redoInEntry"));
        component.getActionMap().put("undoCancelsEntry", new EntryKeyAction(entryOpen, cancel));
        component.getActionMap().put("redoInEntry", new EntryKeyAction(entryOpen, () -> { }));
    }

    private static final class EntryKeyAction extends AbstractAction {
        private final BooleanSupplier entryOpen;
        private final Runnable run;

        EntryKeyAction(BooleanSupplier entryOpen, Runnable run) {
            this.entryOpen = entryOpen;
            this.run = run;
        }

        @Override
        public boolean isEnabled() {
            return entryOpen.getAsBoolean();
        }

        @Override
        public void actionPerformed(ActionEvent e) {
            if (isEnabled()) {
                run.run();
            }
        }
    }

    /**
     * [tag:tune_undo_keys] Ctrl+Z / Ctrl+Y press the tune's Undo / Redo while {@code host} is on screen in the
     * focused window: the Tuning toolbar and its Gauges copy. A key with nothing to do is passed on, so a
     * focused editor with its own undo keeps it. Not while a table cell is being typed in: its text would be
     * left over the replaced tune and written back when the edit ends.
     */
    /** [tag:tune_undo_keys] The same keys for another window that edits this tune, e.g. a detached page. */
    public void installUndoKeys(JComponent host) {
        installUndoKeys(host, () -> true);
    }

    private void installUndoKeys(JComponent host, BooleanSupplier active) {
        InputMap keys = host.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        UNDO_KEYS.forEach(key -> keys.put(key, UNDO_KEY_ACTION));
        REDO_KEYS.forEach(key -> keys.put(key, REDO_KEY_ACTION));
        host.getActionMap().put(UNDO_KEY_ACTION, new UndoKeyAction(true, active));
        host.getActionMap().put(REDO_KEY_ACTION, new UndoKeyAction(false, active));
        // [tag:ram_write_mode] the same windows write with Ctrl+W
        WRITE_KEYS.forEach(key -> keys.put(key, WRITE_KEY_ACTION));
        host.getActionMap().put(WRITE_KEY_ACTION, new AbstractAction() {
            @Override
            public boolean isEnabled() {
                return active.getAsBoolean() && !isTableCellBeingEdited() && writeButton.isEnabled();
            }

            @Override
            public void actionPerformed(ActionEvent e) {
                if (isEnabled()) {
                    writeButton.doClick(0);
                }
            }
        });
    }

    private final class UndoKeyAction extends AbstractAction {
        private final boolean undo;
        private final BooleanSupplier active;

        UndoKeyAction(boolean undo, BooleanSupplier active) {
            this.undo = undo;
            this.active = active;
        }

        /**
         * [tag:undo_timeline] The history with the most recent step, the tune or a gauge edit; the tune is left
         * out while a table cell is being typed in or the tune cannot be edited.
         */
        private UndoTimeline.Source target() {
            if (!active.getAsBoolean()) {
                return null;
            }
            boolean tuneAllowed = !isTableCellBeingEdited() && uiContext.getLinkManager().canEditRemoteTune();
            return uiContext.undoTimeline.next(undo, source -> source != tuneSource || tuneAllowed);
        }

        /** Swing passes the key on when this is false. */
        @Override
        public boolean isEnabled() {
            return target() != null;
        }

        @Override
        public void actionPerformed(ActionEvent e) {
            UndoTimeline.Source source = target();
            if (source == null) {
                return;
            }
            String what = undo ? source.undo() : source.redo();
            showNote((undo ? "Undid: " : "Redid: ") + what);
        }
    }

    private boolean isTableCellBeingEdited() {
        Component owner = focusOwner.get();
        JTable table = owner instanceof JTable ? (JTable) owner
            : (JTable) SwingUtilities.getAncestorOfClass(JTable.class, owner);
        return table != null && table.isEditing();
    }

    private static JButton mirrorOf(JButton original) {
        JButton mirror = new JButton(original.getText(), original.getIcon());
        mirror.getAccessibleContext().setAccessibleName(original.getAccessibleContext().getAccessibleName());
        mirror.setToolTipText(original.getToolTipText());
        mirror.putClientProperty(FlatClientProperties.STYLE_CLASS,
            original.getClientProperty(FlatClientProperties.STYLE_CLASS));
        mirror.setEnabled(original.isEnabled());
        original.addPropertyChangeListener("enabled", e -> mirror.setEnabled(original.isEnabled()));
        mirror.addActionListener(e -> {
            if (original.isEnabled()) {
                for (java.awt.event.ActionListener listener : original.getActionListeners()) {
                    listener.actionPerformed(e);
                }
            }
        });
        return mirror;
    }

    /**
     * [tag:offline_tune] Updates the toolbar state label from current offline mode + dirty state.
     * Empty (invisible) when connected with no pending edits.
     */
    public void refreshState() {
        ConfigurationImage current = sessionImage.get();
        boolean dirty = hasUnsavedChanges(current);
        IniFileModel ini = uiContext.iniFileState == null ? null : uiContext.iniFileState.getIniFileModel();
        // [tag:ram_write_mode] in Manual, what ECU RAM does not have yet comes first
        ConfigurationImage ram = manualWrite ? connectedRamImage() : null;
        boolean unwritten = ram != null && current != null && !sameImage(current, ram);
        if (noteShowing && !dirty && !unwritten) {
            // nothing pending to say: the note stays, e.g. after Discard while the ECU's RAM is restored
            updateWriteButton(false);
            updateAutosaveLabel();
            return;
        }
        noteShowing = false;
        int changedValues = dirty ? changedValueCount(ini, current, baselineImage) : 0;
        // the state replaces any note, and its link
        noteAction = null;
        stateLabel.setCursor(Cursor.getDefaultCursor());
        stateLabel.setToolTipText(null);
        int unwrittenValues = unwritten ? changedValueCount(ini, current, ram) : 0;
        String state = stateLabelText(uiContext.isOfflineMode(), dirty, changedValues, unwritten, unwrittenValues);
        if (uiContext.isOfflineMode() && !ramBeforeDisconnect.isEmpty() && needsReconnectReview()) {
            state = retryReconnectReview == null ? "Disconnected — changes kept in Tuner" : "Local changes kept in Tuner";
        }
        stateLabel.setText(state);
        stateLabel.setForeground(dirty || unwritten ? TuningStyle.dirty() : TuningStyle.muted());
        updateWriteButton(unwritten);
        updateAutosaveLabel();
    }

    /** A click opens Restore Points, where the autosave is; here and on the Gauges copy. */
    private JLabel styleAutosaveLabel(JLabel label) {
        label.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 0));
        label.setIconTextGap(4);
        label.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        label.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && !autosaveLabel.getText().isEmpty()) {
                    showRestorePoints.run();
                }
            }
        });
        return label;
    }

    /**
     * [tag:tune_autosave] "Autosave in a moment…" while the edits go on, then "Autosaved 14:32", or "Autosave failed";
     * nothing when there are no changes to keep.
     */
    private void updateAutosaveLabel() {
        ConfigurationImage current = sessionImage.get();
        boolean changes = hasChangesAtRisk(current);
        AutosaveStatus shown = !changes ? AutosaveStatus.NONE
            : autosaveTimer.isRunning() ? AutosaveStatus.PENDING : autosaveStatus;
        autosaveLabel.setText(autosaveText(shown, autosavedAt, autosavedFile));
        autosaveLabel.setIcon(shown == AutosaveStatus.SAVED ? new TickIcon(autosaveGood()) : null);
        autosaveLabel.setForeground(shown == AutosaveStatus.SAVED ? autosaveGood()
            : shown == AutosaveStatus.FAILED ? TuningStyle.color("Console.Overlay.bad", new Color(0xb42318))
            : TuningStyle.muted());
        autosaveLabel.setToolTipText(autosaveTip(shown, autosaveFailure));
    }

    private static Color autosaveGood() {
        return TuningStyle.color("Console.Overlay.good", new Color(0x1d6b3a));
    }

    static String autosaveText(AutosaveStatus status, java.time.LocalDateTime at) {
        return autosaveText(status, at, null);
    }

    /** @param file the tune file it wrote too, by name, or null */
    static String autosaveText(AutosaveStatus status, java.time.LocalDateTime at, String file) {
        switch (status) {
            case PENDING:
                return "Autosave in a moment…";
            case SAVED:
                String what = file == null ? "Autosaved" : "Saved to " + file;
                return at == null ? what
                    : what + " " + java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ROOT).format(at);
            case FAILED:
                return "Autosave failed";
            default:
                return "";
        }
    }

    static String autosaveTip(AutosaveStatus status, String failure) {
        switch (status) {
            case PENDING:
            case SAVED:
                return "Changes not burned or saved are kept as an autosave in Restore Points. Click to open them.";
            case FAILED:
                return "The changes could not be kept" + (failure == null ? "" : ": " + failure)
                    + ". Click to open Restore Points.";
            default:
                return null;
        }
    }

    String getAutosaveTextForTests() {
        return autosaveLabel.getText();
    }

    /** A small tick, in the label's colour. */
    private static final class TickIcon implements Icon {
        private final Color color;

        TickIcon(Color color) {
            this.color = color;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(color);
            g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.drawPolyline(new int[]{x + 2, x + 5, x + 11}, new int[]{y + 7, y + 10, y + 3}, 3);
            g2.dispose();
        }

        @Override
        public int getIconWidth() {
            return 13;
        }

        @Override
        public int getIconHeight() {
            return 13;
        }
    }

    /**
     * [tag:ram_write_mode] What ECU RAM holds, as far as acknowledged writes tell
     * ({@link BinaryProtocol#getControllerConfiguration()}); null while offline or not connected.
     */
    private ConfigurationImage connectedRamImage() {
        BinaryProtocol bp = uiContext.getBinaryProtocol();
        if (bp == null || bp.isClosed() || uiContext.isOfflineMode()) {
            return null;
        }
        return bp.getControllerConfiguration();
    }

    /**
     * [tag:ram_write_mode] The reference of the not-written marks: what ECU RAM holds, in Manual mode and
     * connected; null (no marks) otherwise.
     */
    public ConfigurationImage getRamImageForMarks() {
        return manualWrite ? connectedRamImage() : null;
    }

    /** [tag:ram_write_mode] Called on the EDT whenever the not-written marks may have changed. */
    public void setOnRamChanged(Runnable listener) {
        onRamChanged = listener == null ? () -> { } : listener;
    }

    /** [tag:ram_write_mode] True in Manual mode while the tune has values ECU RAM does not. */
    public boolean hasUnwrittenChanges() {
        ConfigurationImage ram = manualWrite ? connectedRamImage() : null;
        ConfigurationImage current = sessionImage.get();
        return ram != null && current != null && !sameImage(current, ram);
    }

    private void updateWriteButton(boolean unwritten) {
        writeButton.setEnabled(unwritten && !burnInProgress && !loadInProgress && !firmwareUpdateInProgress
            && uiContext.getLinkManager().canEditRemoteTune());
    }

    /** [tag:ram_write_mode] Write to ECU and Ctrl+W: sends the tune to ECU RAM, without burning. */
    private void writeToEcu() {
        writeToEcuAndThen(null);
    }

    /** As {@link #writeToEcu()}, then {@code after} on the EDT once ECU RAM has the tune; null for nothing. */
    private void writeToEcuAndThen(Runnable after) {
        acceptTypedSetting();
        if (!uiContext.getLinkManager().canEditRemoteTune()) {
            showNote(tuneEditingPausedMessage());
            return;
        }
        if (!hasUnwrittenChanges() || burnInProgress || loadInProgress || firmwareUpdateInProgress) {
            return;
        }
        uploadTimer.stop();
        // the button goes off at once, so a second click cannot queue the same write
        writeButton.setEnabled(false);
        if (!uploadSessionImage(() -> {
            onRamChanged.run();
            if (hasUnwrittenChanges()) {
                // edited again while writing: the label says what is still waiting
                refreshState();
            } else {
                showNote(WRITE_NOTE);
                updateWriteButton(false);
            }
            if (after != null) {
                after.run();
            }
        })) {
            refreshState();
        }
    }

    /** [tag:ram_write_mode] The unwritten-changes question; see {@link #unwrittenQuestion}. */
    interface UnwrittenQuestion {
        int ask(Component parent, String message, String[] options);
    }

    void setUnwrittenQuestionForUnitTest(UnwrittenQuestion question) {
        unwrittenQuestion = question;
    }

    /**
     * [tag:ram_write_mode] Before leaving the ECU ({@link UIContext#confirmUnwrittenChanges}): with values ECU
     * RAM does not have, asks to write them first, discard them, or cancel; otherwise runs {@code proceed}.
     *
     * @param action what {@code proceed} does, lower case: "disconnect" makes "Write and disconnect"
     */
    public void confirmUnwrittenThen(String action, Runnable proceed) {
        acceptTypedSetting();
        if (!hasUnwrittenChanges()) {
            proceed.run();
            return;
        }
        int values = changedValueCount(uiContext.iniFileState.getIniFileModel(), sessionImage.get(),
            connectedRamImage());
        String[] options = {"Write and " + action, "Discard", "Cancel"};
        int choice = unwrittenQuestion.ask(getDialogParent(), unwrittenQuestionText(values), options);
        if (choice == 0) {
            if (burnInProgress || loadInProgress || firmwareUpdateInProgress
                    || !uiContext.getLinkManager().canEditRemoteTune()) {
                // nothing can be written now; leaving would lose them unasked
                return;
            }
            writeToEcuAndThen(proceed);
        } else if (choice == 1) {
            discardUnwritten(dialog, shownKey);
            proceed.run();
        }
    }

    static String unwrittenQuestionText(int values) {
        String what = values > 0 ? values + (values == 1 ? " value has" : " values have") : "Some changes have";
        return what + " not been written to the ECU. It is still running the old values.";
    }

    /** [tag:ram_write_mode] Back to Auto sends what Manual held back, so the ECU runs what is shown. */
    private void onWriteModeChanged() {
        boolean manual = uiContext.tuneWriteSettings.isManual();
        if (manual == manualWrite) {
            return;
        }
        manualWrite = manual;
        if (!manual && connectedRamImage() != null && sessionImage.get() != null
                && !sameImage(sessionImage.get(), connectedRamImage())) {
            uploadTimer.stop();
            uploadSessionImage(onRamChanged);
        }
        refreshState();
        onRamChanged.run();
    }

    /**
     * [tag:unburned_marks] How many settings and table/curve cells of {@code current} differ from the
     * last burned tune; 0 without an .ini or a burned tune.
     */
    static int changedValueCount(IniFileModel ini, ConfigurationImage current, ConfigurationImage burned) {
        if (ini == null) {
            return 0;
        }
        return UnburnedChanges.of(current, burned).countChanged(ini.getAllIniFields().values());
    }

    static String stateLabelText(boolean offline, boolean dirty) {
        return stateLabelText(offline, dirty, 0);
    }

    /**
     * Pure label-text logic for the offline/dirty toolbar indicator. Package-private and static so it
     * can be unit-tested without Swing (see {@code TuningToolbarStateLabelTest}).
     *
     * @param changedValues settings and cells changed since the last burn; 0 shows no count, e.g. when
     *                      only bytes no setting covers differ
     */
    static String stateLabelText(boolean offline, boolean dirty, int changedValues) {
        return stateLabelText(offline, dirty, changedValues, false, 0);
    }

    /**
     * As {@link #stateLabelText(boolean, boolean, int)}, led by what ECU RAM does not have yet in Manual
     * mode ([tag:ram_write_mode]), e.g. "3 values not written to ECU · 5 not burned".
     */
    static String stateLabelText(boolean offline, boolean dirty, int changedValues, boolean unwritten,
                                 int unwrittenValues) {
        if (unwritten) {
            String text = unwrittenValues > 0
                ? unwrittenValues + (unwrittenValues == 1 ? " value" : " values") + " not written to ECU"
                : "Changes not written to ECU";
            if (dirty) {
                text += changedValues > 0 ? " · " + changedValues + " not burned" : " · not burned";
            }
            return text;
        }
        if (dirty) {
            String text = offline ? "Local changes not burned to ECU" : "Pending changes not burned";
            if (changedValues > 0) {
                text += " (" + changedValues + (changedValues == 1 ? " value)" : " values)");
            }
            return text;
        }
        return offline ? "Offline tune" : "";
    }

    private static JButton burnButton() {
        JButton button = TuneControlIcons.iconButton(BURN, TuneControlIcons.flame(TuneControlIcons.TOOLBAR_SIZE),
            BURN_WHAT);
        button.putClientProperty(FlatClientProperties.STYLE_CLASS, TuneControlIcons.BURN_STYLE);
        return button;
    }

    /**
     * The note after a Burn: what it wrote to RAM first in Manual mode ([tag:ram_write_mode]) and whether
     * the replaced tune was kept as a restore point; null when there is nothing to say.
     *
     * @param writtenFirst values written to RAM before burning; 0 when none of them is a setting or cell,
     *                     -1 when RAM already had the tune (always in Auto)
     */
    static String burnNoteText(int writtenFirst, boolean restorePointKept) {
        if (writtenFirst < 0) {
            return restorePointKept ? BURN_NOTE : null;
        }
        String text = "Wrote " + (writtenFirst == 0 ? "the changes"
            : writtenFirst + (writtenFirst == 1 ? " value" : " values")) + " to ECU RAM, then burned";
        return restorePointKept ? text + ". Previous tune kept as a restore point" : text;
    }

    private static JButton writeButton() {
        JButton button = TuneControlIcons.iconButton(WRITE, TuneControlIcons.pen(TuneControlIcons.TOOLBAR_SIZE),
            WRITE_WHAT);
        button.putClientProperty(FlatClientProperties.STYLE_CLASS, TuneControlIcons.WRITE_STYLE);
        return button;
    }

    private static JButton undoButton() {
        return TuneControlIcons.iconButton(UNDO, TuneControlIcons.undo(TuneControlIcons.TOOLBAR_SIZE),
            "Take back the last tune change (Ctrl+Z)");
    }

    private static JButton redoButton() {
        return TuneControlIcons.iconButton(REDO, TuneControlIcons.redo(TuneControlIcons.TOOLBAR_SIZE),
            "Put back the last undone tune change (Ctrl+Y)");
    }

    private static JButton discardButton() {
        return TuneControlIcons.iconButton(DISCARD, TuneControlIcons.revert(TuneControlIcons.TOOLBAR_SIZE),
            DISCARD_WHAT);
    }

    private @NotNull JButton getBurnToEcuButton(UIContext uiContext,
                                                CalibrationDialogWidget right,
                                                AtomicReference<ConfigurationImage> sessionImage) {
        JButton burnButton = burnButton();
        burnButton.addActionListener(e -> burnToEcuAndThen(right, null));
        return burnButton;
    }

    public void burnToEcuAndThen(CalibrationDialogWidget right, Runnable onSuccess) {
        burnToEcu(right, onSuccess, BinaryProtocol::burn, null, null);
    }

    /**
     * [tag:ve_burn] {@link #burnToEcuAndThen} for another tab, which says "Burned" on its word: the main page's burn
     * packet goes out in any case. {@link BinaryProtocol#burn} sends none, and says nothing, on a connection that took
     * no write yet, although the ECU's RAM may hold cells written before it.
     * @param tuneLink the link the working tune belongs to: nothing is sent, and {@link #NOT_TAKEN_IN} is said, while
     *                 another one is connected
     * @param notTaken gets the reason, on the EDT, when the connection changed or the console read the tune again
     *                 meanwhile, where this toolbar says nothing of its own Burn; every other failure goes to the
     *                 error handler, and a burn the ECU took to the burn listeners
     */
    public void burnForTab(CalibrationDialogWidget right, @Nullable BinaryProtocol tuneLink, Consumer<String> notTaken) {
        boolean retry = !uiContext.getLinkManager().isRemoteSupportOperator();
        burnToEcu(right, null, bp -> sendBurn(bp, retry, System::currentTimeMillis), tuneLink, notTaken);
    }

    /**
     * [tag:ve_burn] Burns the main page and fails unless the ECU took it. One more try, where
     * {@link BinaryProtocol#burn} would try again as well: not in a remote session, nor after its time is up. The link
     * stays open.
     */
    static void sendBurn(BinaryProtocol bp, boolean retry, LongSupplier millis) {
        if (bp.isClosed()) {
            throw new IllegalStateException("ECU connection is closed; cannot burn configuration");
        }
        long start = millis.getAsLong();
        boolean taken = bp.burnPage(0);
        if (!taken && retry && !bp.isClosed() && millis.getAsLong() - start < Timeouts.BINARY_IO_TIMEOUT) {
            taken = bp.burnPage(0);
        }
        if (!taken) {
            throw new IllegalStateException("the ECU did not take the burn.");
        }
    }

    /** On the link's thread: {@link BinaryProtocol#uploadChangesWithoutBurn}, noting that the ECU took a write. */
    private void uploadMain(BinaryProtocol bp, ConfigurationImage image) {
        uploadMain(bp, image, false);
    }

    private void uploadMain(BinaryProtocol bp, ConfigurationImage image, boolean exactRanges) {
        boolean writes = !sameImage(bp.getControllerConfiguration(), image);
        if (exactRanges) {
            bp.uploadChangesWithoutBurn(image, true);
        } else {
            bp.uploadChangesWithoutBurn(image);
        }
        if (writes) {
            unburnedWriteOn = bp;
        }
    }

    /** On the link's thread: the ECU took a burn packet after the last write of this main page. */
    private void burnTaken(BinaryProtocol bp, ConfigurationImage image) {
        unburnedWriteOn = null;
        burnTakenOf = image.clone();
        burnTakenOn = bp;
    }

    /**
     * @param burnMainPage sends the burn of the main page on the link's thread; throws when it failed
     * @param tabTuneLink  with {@code tabNotTaken}: the only link that may get the working tune
     * @param tabNotTaken  for another tab's Burn ({@link #burnForTab}), which never returns without the ECU having
     *                     taken a packet; null for the toolbar's own
     */
    private void burnToEcu(CalibrationDialogWidget right, Runnable onSuccess, Consumer<BinaryProtocol> burnMainPage,
                           @Nullable BinaryProtocol tabTuneLink, @Nullable Consumer<String> tabNotTaken) {
        acceptTypedSetting();
        if (!uiContext.getLinkManager().canEditRemoteTune()) {
            showNote(tuneEditingPausedMessage());
            return;
        }
        if (burnInProgress) {
            // e.g. the exit prompt's Burn while one runs: once it is done, burns what is left, if anything, then goes on
            if (onSuccess != null) {
                whenBurnDone(() -> {
                    if (hasUnsavedChanges(sessionImage.get()) || hasUnwrittenChanges()) {
                        burnToEcuAndThen(right, onSuccess);
                    } else {
                        onSuccess.run();
                    }
                });
            }
            return;
        }
        if (firmwareUpdateInProgress || loadInProgress || uiContext.isOfflineMode()) {
            return;
        }
        BinaryProtocol bp = uiContext.getBinaryProtocol();
        ConfigurationImage toBurn = right.getWorkingImage();
        if (toBurn == null) {
            toBurn = sessionImage.get();
        }
        if (bp == null || toBurn == null) {
            return;
        }
        if (tabNotTaken != null && bp != tabTuneLink) {
            tabNotTaken.accept(NOT_TAKEN_IN);
            return;
        }
        uploadTimer.stop();
        final ConfigurationImage image = toBurn.clone();
        final Map<Integer, ConfigurationImage> secondary = copyPages(workingSecondary());
        final Map<Integer, ConfigurationImage> previous = copyPages(secondaryBaseline);
        final Set<Integer> changedSecondary = changedPages(previous, secondary);
        final Map<Integer, ConfigurationImage> target = snapshotPages(image, secondary);
        final IniFileModel ini = uiContext.iniFileState.getIniFileModel();
        final RestorePointStore store = restorePoints;
        final long savedEditGeneration = editGeneration;
        final long savedConnectionGeneration = connectionGeneration;
        // [tag:ram_write_mode] in Manual, what this burn writes to RAM first, for its note; -1 for nothing
        ConfigurationImage ram = manualWrite ? connectedRamImage() : null;
        final int writtenFirst = ram == null || sameImage(image, ram) ? -1 : changedValueCount(ini, image, ram);
        burnInProgress = true;
        burnButton.setEnabled(false);
        // [tag:ram_write_mode] Burn writes the same tune to RAM first
        writeButton.setEnabled(false);
        discardButton.setEnabled(false);
        loadTuneAction.setEnabled(false);
        try {
            submit.accept(() -> {
                Set<Integer> acknowledged = new TreeSet<>();
                boolean taken = false;
                boolean previousKept;
                RuntimeException failure = null;
                try {
                    bp.setSaveProgressListener(message -> SwingUtilities.invokeLater(() -> {
                        if (sameLiveConnection(bp, savedConnectionGeneration) && burnInProgress) showNote(message);
                    }));
                    if (!sameLiveConnection(bp, savedConnectionGeneration)) {
                        throw new IllegalStateException("The ECU session changed.");
                    }
                    requireSecondaryRam(bp, secondary, changedSecondary);
                    previousKept = saveRestorePoint(store, snapshotPages(bp.getControllerConfiguration(), previous), ini,
                        RestorePointStore.Reason.BEFORE_BURN, RestorePointsWindow.vehicleNameOf(image, ini));
                    uploadMain(bp, image);
                    boolean sends = tabNotTaken != null || unburnedWriteOn == bp;
                    burnMainPage.accept(bp);
                    if (sends) {
                        burnTaken(bp, image);
                    }
                    taken = burnTakenOn == bp && sameImage(burnTakenOf, image);
                    bp.setConfigurationImage(image);
                    acknowledged.add(0);
                    burnSecondaryPages(bp, changedSecondary, acknowledged, () -> {
                        if (!sameLiveConnection(bp, savedConnectionGeneration)) {
                            throw new IllegalStateException("The ECU session changed.");
                        }
                    });
                } catch (RuntimeException ex) {
                    previousKept = false;
                    failure = ex;
                    if (ex instanceof BinaryProtocol.SavedTuneChangedException) {
                        BinaryProtocol.SavedTuneChangedException corrected = (BinaryProtocol.SavedTuneChangedException) ex;
                        acknowledged.add(corrected.page);
                        target.put(corrected.page, corrected.image);
                    }
                } finally {
                    bp.setSaveProgressListener(null);
                }
                boolean restorePointKept = previousKept;
                boolean burnTaken = taken;
                RuntimeException operationFailure = failure;
                SwingUtilities.invokeLater(() -> {
                    try {
                        burnDone(bp, image, savedConnectionGeneration, savedEditGeneration, acknowledged, target,
                            operationFailure, writtenFirst, restorePointKept, onSuccess, burnTaken, tabNotTaken);
                    } finally {
                        runAfterBurn();
                    }
                });
            });
        } catch (RuntimeException ex) {
            burnInProgress = false;
            burnButton.setEnabled(uiContext.getBinaryProtocol() != null);
            discardButton.setEnabled(baselineImage != null);
            loadTuneAction.setEnabled(!firmwareUpdateInProgress);
            errorHandler.accept("Failed to burn tune: " + ex.getMessage());
            runAfterBurn();
        }
    }

    /** On the EDT, once a burn ends: what it did to the toolbar, then {@code onSuccess} when nothing changed since. */
    private void burnDone(BinaryProtocol bp, ConfigurationImage image, long savedConnectionGeneration,
                          long savedEditGeneration, Set<Integer> acknowledged, Map<Integer, ConfigurationImage> target,
                          RuntimeException operationFailure, int writtenFirst, boolean restorePointKept,
                          Runnable onSuccess, boolean burnTaken, @Nullable Consumer<String> tabNotTaken) {
        boolean sameConnection = savedConnectionGeneration == connectionGeneration
            && uiContext.getBinaryProtocol() == bp;
        ConfigurationImage currentImage = sessionImage.get();
        boolean sameTune = currentImage != null
            && java.util.Arrays.equals(currentImage.getContent(), image.getContent());
        boolean noNewEdits = savedEditGeneration == editGeneration && sameTune;
        burnInProgress = false;
        updateLoadControls();
        if (!sameConnection) {
            if (tabNotTaken != null) {
                tellTab(bp, image, burnTaken, operationFailure, tabNotTaken);
            }
            return;
        }
        if (!acknowledged.isEmpty()) {
            adoptAcknowledgedBurns(acknowledged, target, burnTaken);
        }
        if (operationFailure != null) {
            if (operationFailure instanceof BinaryProtocol.SavedTuneChangedException && noNewEdits) {
                publishLoadedPages(dialog, shownKey, uiContext.iniFileState.getIniFileModel(), target);
            }
            refreshState();
            errorHandler.accept(operationFailure instanceof com.rusefi.binaryprotocol.TrackedSaveClient.UnconfirmedSaveException
                || operationFailure instanceof BinaryProtocol.SavedTuneChangedException
                ? operationFailure.getMessage()
                : "Failed to burn tune (some pages may already be persisted): " + operationFailure.getMessage());
            return;
        }
        lastBurnAt = java.time.LocalDateTime.now().withNano(0);
        String note = burnNoteText(writtenFirst, restorePointKept);
        if (note != null) {
            showNote(note, restorePointKept ? "Restore points" : null,
                restorePointKept ? showRestorePoints : null);
        }
        if (noNewEdits && onSuccess != null) {
            onSuccess.run();
        }
    }

    /** [tag:exit_confirm] When a burn last worked in this session, or null before one. */
    public java.time.LocalDateTime getLastBurnTime() {
        return lastBurnAt;
    }

    public boolean isBurnInProgress() {
        return burnInProgress;
    }

    /** On the EDT: runs {@code then} once the running burn ends, whether it worked or not; now when none runs. */
    public void whenBurnDone(Runnable then) {
        if (burnInProgress) {
            afterBurn.add(then);
        } else {
            then.run();
        }
    }

    private void runAfterBurn() {
        List<Runnable> waiting = new ArrayList<>(afterBurn);
        afterBurn.clear();
        waiting.forEach(Runnable::run);
    }

    /**
     * [tag:ve_burn] How another tab's Burn ended where this toolbar drops the outcome of its own: the connection
     * changed, or the console read the tune again on the same one, which changes nothing about what the ECU burned.
     */
    private void tellTab(BinaryProtocol bp, ConfigurationImage image, boolean taken,
                         @Nullable RuntimeException failure, Consumer<String> notTaken) {
        if (taken && uiContext.getBinaryProtocol() == bp) {
            uiContext.publishTuneBurn(image, true);
            if (failure == null) {
                return;
            }
        }
        notTaken.accept(failure == null ? CONNECTION_CHANGED
            : "Failed to burn tune (some pages may already be persisted): " + failure.getMessage());
    }

    /** [tag:ve_burn] Why a tab's Burn from before this connection counts as not burned. */
    public static final String CONNECTION_CHANGED = "The ECU connection changed during the burn.";

    /** [tag:ve_burn] Why a tab's Burn is not sent while the working tune is still the one of the ECU before. */
    static final String NOT_TAKEN_IN = "The connected ECU's tune is not taken in yet.";

    /** Call when ECU connects to enable the burn button. */
    public void onEcuConnected() {
        connectionGeneration++;
        burnButton.setEnabled(!burnInProgress && !loadInProgress);
        refreshState();
        onRamChanged.run();
    }

    /** On the EDT, after replacing the working image with refreshed ECU RAM. */
    public void onEcuPageRefresh() {
        // A controller-requested reload is a new load, so subsequent edits and Discard
        // compare with that page rather than the tune it replaced. Keep other pages
        // and the file-save baseline: reloading RAM does not save a tune file.
        clearEditHistory();
        setBaselineImage(sessionImage.get());
        onRamChanged.run();
    }

    public void resetTuneFileBaseline(ConfigurationImage image) {
        secondaryBaseline = copyPages(workingSecondary());
        savedPages = snapshotPages(image, secondaryBaseline);
        IniFileModel ini = uiContext.iniFileState.getIniFileModel();
        savedLayoutSignature = ini == null ? null : ini.getSignature();
    }

    public void adoptConnectedBaseline(ConfigurationImage image, boolean replacingOfflineTune) {
        // Even a clean tune can have a redo step from editing while disconnected.
        clearEditHistory();
        IniFileModel ini = uiContext.iniFileState.getIniFileModel();
        String signature = ini == null ? null : ini.getSignature();
        secondaryBaseline = Map.of();
        secondaryRam = Map.of();
        ramBeforeDisconnect = Map.of();
        if (replacingOfflineTune || savedPages.isEmpty() || !Objects.equals(signature, savedLayoutSignature)) {
            uiContext.setTuneFilePath(null);
            resetTuneFileBaseline(image);
        }
        setBaselineImage(image);
    }

    private @NotNull JButton getDiscardButton(UIContext uiContext,
                                              CalibrationDialogWidget right,
                                              AtomicReference<ConfigurationImage> sessionImage,
                                              AtomicReference<String> currentKey,
                                              Runnable updateButtons) {
        JButton discardButton = discardButton();

        // the Discard of the last load or burn, as before Manual write existed
        Runnable discardSinceBurn = () -> {
            if (burnInProgress || loadInProgress || reconnectReview != null || baselineImage == null
                    || !uiContext.getLinkManager().canEditRemoteTune()) {
                return;
            }
            uploadTimer.stop();
            // [tag:tune_autosave] Discard cannot be undone: the changes stay in Restore Points, not offered back
            keepDiscardedChanges();
            ConfigurationImage restoration = baselineImage.clone();
            Map<Integer, ConfigurationImage> secondary = copyPages(secondaryBaseline);
            Set<Integer> changedSecondary = changedPages(secondary, workingSecondary());
            ++editGeneration;
            uiContext.setWorkingSecondaryTunePages(secondary);
            sessionImage.set(restoration);
            String key = currentKey.get();
            right.update(key, uiContext.iniFileState.getIniFileModel(), restoration);
            publishReplacement();
            undoCommitTimer.stop();
            undoStack.clear();
            redoStack.clear();
            undoBaseline.set(null);
            updateButtons.run();
            refreshState();

            BinaryProtocol bp = uiContext.getBinaryProtocol();
            if (bp == null || firmwareUpdateInProgress || uiContext.isOfflineMode()) {
                return;
            }
            ConfigurationImage snapshot = restoration.clone();
            long savedConnectionGeneration = connectionGeneration;
            try {
                submit.accept(() -> {
                    if (savedConnectionGeneration != connectionGeneration
                            || uiContext.getBinaryProtocol() != bp
                            || firmwareUpdateInProgress || uiContext.isOfflineMode()) {
                        return;
                    }
                    try {
                        uploadMain(bp, snapshot);
                        restoreSecondaryToRam(bp, secondary, changedSecondary);
                        SwingUtilities.invokeLater(() -> {
                            if (sameLiveConnection(bp, savedConnectionGeneration)) {
                                rememberSecondaryRam(secondary, changedSecondary);
                            }
                            refreshState();
                            onRamChanged.run();
                        });
                    } catch (RuntimeException ex) {
                        SwingUtilities.invokeLater(() ->
                            errorHandler.accept("Failed to restore tune to ECU: " + ex.getMessage()));
                    }
                });
            } catch (RuntimeException ex) {
                SwingUtilities.invokeLater(() ->
                    errorHandler.accept("Failed to restore tune to ECU: " + ex.getMessage()));
            }
        };

        discardButton.addActionListener(e -> {
            if (discardMenuApplies()) {
                Component invoker = e.getSource() instanceof Component ? (Component) e.getSource() : discardButton;
                showDiscardMenu(invoker, discardSinceBurn, right, currentKey);
            } else {
                discardSinceBurn.run();
            }
        });

        return discardButton;
    }

    /**
     * [tag:ram_write_mode] Manual mode, with values ECU RAM does not have, and RAM itself not back at the last
     * load or burn: then Discard asks which of the two to go back to. Otherwise both are the same tune.
     */
    private boolean discardMenuApplies() {
        if (burnInProgress || loadInProgress || baselineImage == null || !hasUnwrittenChanges()
                || !uiContext.getLinkManager().canEditRemoteTune()) {
            return false;
        }
        return !sameImage(connectedRamImage(), baselineImage) || hasSecondaryEdits();
    }

    static final String DISCARD_UNWRITTEN = "Discard unwritten changes";
    static final String DISCARD_SINCE_BURN = "Discard all changes since burn";

    private void showDiscardMenu(Component invoker, Runnable discardSinceBurn, CalibrationDialogWidget right,
                                 AtomicReference<String> currentKey) {
        IniFileModel ini = uiContext.iniFileState.getIniFileModel();
        ConfigurationImage current = sessionImage.get();
        JPopupMenu menu = new JPopupMenu();
        JMenuItem unwritten = new JMenuItem(discardMenuText(DISCARD_UNWRITTEN,
            changedValueCount(ini, current, connectedRamImage()), "Back to what the ECU is running now"));
        unwritten.getAccessibleContext().setAccessibleName(DISCARD_UNWRITTEN);
        unwritten.addActionListener(e -> discardUnwritten(right, currentKey));
        JMenuItem sinceBurn = new JMenuItem(discardMenuText(DISCARD_SINCE_BURN,
            changedValueCount(ini, current, baselineImage), "Back to the last load or burn; also sent to ECU RAM"));
        sinceBurn.getAccessibleContext().setAccessibleName(DISCARD_SINCE_BURN);
        sinceBurn.addActionListener(e -> discardSinceBurn.run());
        menu.add(unwritten);
        menu.add(sinceBurn);
        lastDiscardMenu = menu;
        if (!GraphicsEnvironment.isHeadless() && invoker.isShowing()) {
            menu.show(invoker, 0, invoker.getHeight());
        }
    }

    /** "Discard unwritten changes (3)" over a muted line saying where it goes back to. */
    static String discardMenuText(String action, int values, String where) {
        return "<html><b>" + action + (values > 0 ? " (" + values + ")" : "") + "</b><br>" + where + "</html>";
    }

    /** The Discard menu last shown, for tests (headless Swing cannot show it). */
    private JPopupMenu lastDiscardMenu;

    JPopupMenu getLastDiscardMenuForUnitTest() {
        return lastDiscardMenu;
    }

    /**
     * [tag:ram_write_mode] Back to what ECU RAM holds: nothing is sent, and the edits taken back are one undo
     * step, so Ctrl+Z brings them back as unwritten values.
     */
    private void discardUnwritten(CalibrationDialogWidget right, AtomicReference<String> currentKey) {
        ConfigurationImage ram = connectedRamImage();
        ConfigurationImage current = sessionImage.get();
        if (ram == null || current == null || burnInProgress || loadInProgress
                || !uiContext.getLinkManager().canEditRemoteTune()) {
            return;
        }
        flushBeforeNavigate();
        undoStack.push(new TuneSnapshot(current, workingSecondary(), uiContext.undoTimeline.edited()));
        if (undoStack.size() > MAX_UNDO) {
            undoStack.removeLast();
        }
        redoStack.clear();
        ++editGeneration;
        ConfigurationImage restoration = ram.clone();
        sessionImage.set(restoration);
        right.update(currentKey.get(), uiContext.iniFileState.getIniFileModel(), restoration);
        publishReplacement();
        updateUndoButtons();
        refreshState();
    }

    /**
     * Tells views following the working tune ({@link UIContext#fireConfigImageChanged}: Pinout's Tune use,
     * the context's current image) that Undo, Redo or Discard replaced it. An edit notifies through the
     * dialog's change callback, but these replace the tune directly, so without this those views keep showing
     * the replaced tune (TuningUndoNotificationTest).
     */
    private void publishReplacement() {
        ConfigurationImage image = sessionImage.get();
        if (image != null) {
            uiContext.fireConfigImageChanged(image);
        }
    }

    private void scheduleUpload() {
        scheduledUploadProtocol = uiContext.isOfflineMode() ? null : uiContext.getBinaryProtocol();
        if (scheduledUploadProtocol != null) {
            uploadTimer.restart();
        }
    }

    private void uploadPendingChanges() {
        // [tag:ram_write_mode] in Manual, edits wait for Write to ECU
        if (manualWrite || scheduledUploadProtocol != uiContext.getBinaryProtocol()) {
            return;
        }
        // nothing to refresh: Auto's label never counts unwritten values, and a refresh would end a note
        uploadSessionImage(() -> { });
    }

    /**
     * Sends the session tune to ECU RAM on the link thread; {@code onWritten} then runs on the EDT.
     * False when nothing was sent.
     */
    private boolean uploadSessionImage(Runnable onWritten) {
        if (!uiContext.getLinkManager().canEditRemoteTune()) {
            return false;
        }
        if (firmwareUpdateInProgress || loadInProgress || uiContext.isOfflineMode()) {
            return false;
        }
        BinaryProtocol bp = uiContext.getBinaryProtocol();
        ConfigurationImage image = sessionImage.get();
        if (bp == null || image == null) {
            return false;
        }
        final ConfigurationImage snapshot = image.clone();
        // [tag:grouped_tune_edit] Avoid touching adjacent fields or banks on automatic VE writes.
        boolean grouped = currentGroupedStep();
        long connection = connectionGeneration;
        uploadsInProgress.incrementAndGet();
        try {
            submit.accept(() -> {
                try {
                    if (!sameLiveConnection(bp, connection) || loadInProgress) {
                        return;
                    }
                    uploadMain(bp, snapshot, grouped);
                    SwingUtilities.invokeLater(onWritten);
                } catch (RuntimeException ex) {
                    SwingUtilities.invokeLater(() -> {
                        refreshState();
                        errorHandler.accept("Failed to upload tune: " + ex.getMessage());
                    });
                } finally {
                    uploadsInProgress.decrementAndGet();
                }
            });
        } catch (RuntimeException ex) {
            uploadsInProgress.decrementAndGet();
            SwingUtilities.invokeLater(() ->
                errorHandler.accept("Failed to upload tune: " + ex.getMessage()));
            return false;
        }
        return true;
    }

    /** On the EDT: a remote tune lease is safe only when all local editing and transfer work is settled. */
    public String remoteTuningBlockReason(ConfigurationImage current) {
        if (uiContext.isOfflineMode()) {
            return "Connect to the ECU before sharing its tune.";
        }
        if (firmwareUpdateInProgress) {
            return "Wait for the firmware update to finish before sharing.";
        }
        if (loadInProgress || uiContext.isTuneReviewInProgress()) {
            return "Finish loading or reviewing the tune before sharing.";
        }
        if (burnInProgress) {
            return "Wait for the ECU to finish saving the tune before sharing.";
        }
        if (undoCommitTimer.isRunning() || uploadTimer.isRunning()) {
            return "Wait for the current tune edit to finish before sharing.";
        }
        if (uploadsInProgress.get() != 0) {
            return "Wait for the tune upload to finish before sharing.";
        }
        if (hasUnsavedChanges(current)) {
            return "Burn or discard your pending ECU changes before sharing.";
        }
        return null;
    }

    public boolean isRemoteTuneAdoptionReady(boolean replaceLocalTune, ConfigurationImage lastMirroredImage) {
        return !firmwareUpdateInProgress && !loadInProgress && !burnInProgress && !uiContext.isTuneReviewInProgress()
            && uploadsInProgress.get() == 0 && !undoCommitTimer.isRunning() && !uploadTimer.isRunning()
            && (replaceLocalTune || (lastMirroredImage == null
                ? !hasUnsavedChanges(sessionImage.get())
                : sameImage(sessionImage.get(), lastMirroredImage) && !hasSecondaryEdits()));
    }

    /** Adopts an owner-verified remote snapshot without recording an edit or scheduling an upload. */
    public void adoptRemoteTune(ConfigurationImage workingImage, ConfigurationImage burnedBaseline) {
        clearEditHistory();
        sessionImage.set(workingImage.clone());
        if (burnedBaseline != null) {
            setBaselineImage(burnedBaseline);
        } else {
            refreshState();
        }
    }

    private void clearEditHistory() {
        uploadTimer.stop();
        scheduledUploadProtocol = null;
        undoCommitTimer.stop();
        undoStack.clear();
        redoStack.clear();
        undoBaseline.set(null);
        undoButton.setEnabled(false);
        redoButton.setEnabled(false);
    }

    private boolean sameLiveConnection(BinaryProtocol bp, long connection) {
        return uiContext.getBinaryProtocol() == bp && connection == connectionGeneration
            && !bp.isClosed() && !firmwareUpdateInProgress && !uiContext.isOfflineMode();
    }

    private Map<Integer, ConfigurationImage> workingSecondary() {
        return uiContext.getWorkingSecondaryTunePages();
    }

    private void rememberSecondaryRam(Map<Integer, ConfigurationImage> pages, Set<Integer> changed) {
        Map<Integer, ConfigurationImage> updated = new TreeMap<>(secondaryRam);
        for (int page : changed) {
            ConfigurationImage image = pages.get(page);
            if (image != null) {
                updated.put(page, image.clone());
            }
        }
        secondaryRam = updated;
    }

    private static Map<Integer, ConfigurationImage> copyPages(Map<Integer, ConfigurationImage> pages) {
        Map<Integer, ConfigurationImage> result = new TreeMap<>();
        pages.forEach((id, image) -> result.put(id, image.clone()));
        return result;
    }

    private static Map<Integer, ConfigurationImage> snapshotPages(ConfigurationImage main, Map<Integer, ConfigurationImage> secondary) {
        Map<Integer, ConfigurationImage> result = copyPages(secondary);
        if (main != null) {
            result.put(0, main.clone());
        }
        return result;
    }

    private static boolean sameImage(ConfigurationImage a, ConfigurationImage b) {
        return a == b || a != null && b != null && a.getByteOrder() == b.getByteOrder()
            && Arrays.equals(a.getContent(), b.getContent());
    }

    private static Set<Integer> changedPages(Map<Integer, ConfigurationImage> previous, Map<Integer, ConfigurationImage> working) {
        Set<Integer> changed = new TreeSet<>();
        working.forEach((id, page) -> {
            if (!sameImage(previous.get(id), page)) {
                changed.add(id);
            }
        });
        changed.remove(0);
        return changed;
    }

    private void restoreHistory(TuneSnapshot snapshot) {
        Set<Integer> changed = changedPages(workingSecondary(), snapshot.secondary);
        Map<Integer, ConfigurationImage> restored = copyPages(workingSecondary());
        restored.putAll(snapshot.secondary);
        uiContext.setWorkingSecondaryTunePages(restored);
        sessionImage.set(snapshot.main);
        ++editGeneration;
        BinaryProtocol bp = uiContext.getBinaryProtocol();
        long connection = connectionGeneration;
        // [tag:ram_write_mode] in Manual, the restored main tune waits for Write to ECU like an edit; other
        // pages (the Lua script) are written by their own page as soon as they change, so they still go now
        boolean writeMain = !manualWrite;
        if (bp != null && sameLiveConnection(bp, connection) && !burnInProgress && (writeMain || !changed.isEmpty())) {
            uploadTimer.stop();
            submit.accept(() -> {
                if (!sameLiveConnection(bp, connection) || loadInProgress) {
                    return;
                }
                try {
                    if (writeMain) {
                        uploadMain(bp, snapshot.main);
                    }
                    restoreSecondaryToRam(bp, snapshot.secondary, changed);
                    SwingUtilities.invokeLater(() -> {
                        if (sameLiveConnection(bp, connection)) {
                            rememberSecondaryRam(snapshot.secondary, changed);
                        }
                    });
                } catch (RuntimeException ex) {
                    SwingUtilities.invokeLater(() -> errorHandler.accept("Failed to restore ECU RAM: " + ex.getMessage()));
                }
            });
        }
    }

    private static void restoreSecondaryToRam(BinaryProtocol bp, Map<Integer, ConfigurationImage> pages, Set<Integer> changed) {
        if (changed.isEmpty()) {
            return;
        }
        Map<Integer, ConfigurationImage> wanted = new TreeMap<>();
        Map<Integer, ConfigurationImage> actual = new TreeMap<>();
        for (int page : changed) {
            ConfigurationImage image = pages.get(page);
            if (image == null) {
                throw new IllegalStateException("Missing snapshot for calibration page " + page);
            }
            byte[] bytes = bp.readFromPage(page, 0, image.getSize());
            if (bytes == null || bytes.length != image.getSize()) {
                throw new IllegalStateException("Cannot verify current calibration page " + page);
            }
            wanted.put(page, image);
            actual.put(page, new ConfigurationImage(bytes, image.getByteOrder()));
        }
        TunePageIo.uploadSecondary(bp, actual, wanted);
    }

    private static void requireSecondaryRam(BinaryProtocol bp, Map<Integer, ConfigurationImage> snapshots, Set<Integer> pages) {
        for (int page : pages) {
            ConfigurationImage expected = snapshots.get(page);
            if (!Arrays.equals(bp.readFromPage(page, 0, expected.getSize()), expected.getContent())) {
                throw new IllegalStateException(String.format("RAM on calibration page 0x%04X changed. Reopen the tune review.", page));
            }
        }
    }

    /** Fires the pending debounce upload deterministically in unit tests. */
    void flushUploadTimerForUnitTest() {
        uploadTimer.stop();
        uploadPendingChanges();
    }

    String getStateLabelTextForUnitTest() {
        return stateLabel.getText();
    }

    boolean isUploadTimerRunningForUnitTest() {
        return uploadTimer.isRunning();
    }

    private void buildLoadTuneAction(UIContext uiContext,
                                     CalibrationDialogWidget right,
                                     AtomicReference<String> currentKey,
                                     AtomicReference<ConfigurationImage> sessionImage,
                                     UpdateOperationCallbacks callbacks,
                                     Runnable onLoadStarted,
                                     Consumer<Boolean> onLoadFinished) {
        JFileChooser chooser = createMsqFileChooser();
        loadTuneAction = new AbstractAction(LoadTuneHelper.LOAD_TUNE_TEXT) {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (!uiContext.getLinkManager().canEditRemoteTune()) {
                    showNote(tuneEditingPausedMessage());
                    return;
                }
                if (firmwareUpdateInProgress || burnInProgress || loadInProgress || saveInProgress) {
                    return;
                }
                ConfigurationImage current = currentImage(right);
                if (hasUnsavedFileChanges(current)) {
                    String[] options = {"Save", "Continue Without Saving", "Cancel"};
                    int choice = JOptionPane.showOptionDialog(getDialogParent(),
                        "The current tune has changes that have not been saved to an .msq file.",
                        "Unsaved Tune", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE,
                        null, options, options[2]);
                    if (choice == 0) {
                        long generation = editGeneration;
                        long connection = connectionGeneration;
                        saveTuneAndThen(right, () -> {
                            if (generation == editGeneration && connection == connectionGeneration) {
                                chooseTune();
                            }
                        });
                    } else if (choice == 1) {
                        chooseTune();
                    }
                    return;
                }
                chooseTune();
            }

            private void chooseTune() {
                if (firmwareUpdateInProgress || burnInProgress || loadInProgress || saveInProgress) {
                    return;
                }
                TuneFileFolder.openIn(chooser);
                if (chooser.showOpenDialog(getDialogParent()) != JFileChooser.APPROVE_OPTION) {
                    return;
                }
                TuneFileFolder.remember(chooser.getSelectedFile());
                reviewTuneFile(chooser.getSelectedFile().getAbsolutePath());
            }
        };
        startTuneLoad = (path, restoring) -> {
                if (!uiContext.getLinkManager().canEditRemoteTune()
                        || firmwareUpdateInProgress || burnInProgress || loadInProgress || reconnectReview != null || saveInProgress) {
                    return false;
                }
                final String fileName = new File(path).getName();

                final BinaryProtocol bp = uiContext.isOfflineMode() ? null : uiContext.getBinaryProtocol();
                final IniFileModel originalIni = uiContext.iniFileState.getIniFileModel();
                final ConfigurationImage current = currentImage(right);
                if (restoring && (current == null || originalIni == null)) {
                    return false;
                }
                final Map<Integer, ConfigurationImage> working = snapshotPages(current, workingSecondary());
                final long connection = connectionGeneration;
                final long edit = editGeneration;
                final boolean pendingUpload = uploadTimer.isRunning();
                uploadTimer.stop();
                loadInProgress = true;
                uiContext.setTuneReviewInProgress(true);
                updateLoadControls();

                callbacks.clear();
                onLoadStarted.run();

                AsyncJobExecutor.INSTANCE.executeJob(
                    new AsyncJob(restoring ? "Restore Point" : "Load Tune") {
                        @Override
                        public void doJob(UpdateOperationCallbacks cb, Runnable onJobFinished) {
                            JobHelper.doJob(() -> {
                                boolean[] applyAttempted = {false};
                                AtomicReference<Map<Integer, ConfigurationImage>> burnTarget = new AtomicReference<>();
                                Set<Integer> burnedPages = new TreeSet<>();
                                try {
                                    cb.logLine((restoring ? "Reading restore point " : "Loading ") + fileName + "...");
                                    boolean opening = current == null;
                                    if (bp != null && (opening || originalIni == null)) {
                                        throw new IllegalStateException("Wait for the ECU tune to finish loading.");
                                    }
                                    OfflineTuneLoader.Result result = opening
                                        ? OfflineTuneLoader.loadTuneFromFile(path, null, cb::logLine)
                                        : OfflineTuneLoader.loadConnectedTuneFromFile(
                                            path, originalIni, cb::logLine);
                                    if (result == null) {
                                        cb.error();
                                        SwingUtilities.invokeLater(() -> onLoadFinished.accept(true));
                                        return;
                                    }
                                    if (opening) {
                                        Map<Integer, ConfigurationImage> opened = TuneLoadPreparation.openOffline(result.msq, result.ini);
                                        SwingUtilities.invokeAndWait(() -> {
                                            requireCurrentReview(bp, originalIni, connection, edit);
                                            uiContext.setIniFileModelForOffline(result.ini);
                                            publishLoadedPages(right, currentKey, result.ini, opened);
                                            uiContext.setOfflineMode(true);
                                            uiContext.setTuneFilePath(path);
                                            resetTuneFileBaseline(opened.get(0));
                                            setBaselineImage(opened.get(0));
                                        });
                                        cb.done();
                                        SwingUtilities.invokeLater(() -> onLoadFinished.accept(false));
                                        return;
                                    }

                                    List<String> warnings = new ArrayList<>();
                                    Map<Integer, ConfigurationImage> base = new TreeMap<>(working);
                                    Map<Integer, ConfigurationImage> devicePages = new TreeMap<>();
                                    if (bp != null) {
                                        devicePages.putAll(onCommunicationThread(() -> {
                                            requireCurrentReview(bp, originalIni, connection, edit);
                                            Map<Integer, ConfigurationImage> pages = TunePageIo.readSecondary(bp, originalIni, warnings);
                                            pages.put(0, bp.getControllerConfiguration().clone());
                                            return pages;
                                        }));
                                        // An unread page cannot be reviewed against a stale working copy.
                                        base.keySet().removeIf(id -> id != 0);
                                        devicePages.forEach((id, page) -> {
                                            if (id != 0 && TunePageIo.isBurnable(originalIni, id)) {
                                                base.put(id, page);
                                            }
                                        });
                                    }

                                    TuneLoadPreparation prepared = TuneLoadPreparation.prepare(
                                        result.msq, result.ini, originalIni, base, cb);
                                    warnings.addAll(prepared.warnings);
                                    Map<Integer, ConfigurationImage> incoming = restoring
                                        ? RestorePointDiff.asShown(prepared.incoming, base, originalIni) : prepared.incoming;
                                    TuneLoadPlan plan = TuneLoadPlan.create(originalIni, base, incoming, warnings);
                                    TuneReviewDialog.Decision decision = reviewTune(fileName, plan, bp, originalIni, connection, edit,
                                        restoring);
                                    if (decision == null || decision.selected.isEmpty()) {
                                        SwingUtilities.invokeLater(() -> onLoadFinished.accept(null));
                                        return;
                                    }

                                    Map<Integer, ConfigurationImage> chosen = plan.select(decision.selected);
                                    Set<Integer> changed = changedPages(base, chosen);
                                    boolean reviewedMain = !sameImage(base.get(0), chosen.get(0));
                                    Map<Integer, ConfigurationImage> replacement = new TreeMap<>(working);
                                    Map<Integer, ConfigurationImage> before = copyPages(working);
                                    replacement.put(0, chosen.get(0));
                                    for (int page : changed) {
                                        replacement.put(page, chosen.get(page));
                                        before.put(page, base.get(page));
                                    }
                                    SwingUtilities.invokeAndWait(() -> requireCurrentReview(bp, originalIni, connection, edit));
                                    if (!restoring) {
                                        saveRestorePoint(restorePoints, base, originalIni, RestorePointStore.Reason.BEFORE_LOAD, null);
                                    }
                                    if (bp != null) {
                                        cb.logLine("Applying reviewed changes to ECU RAM...");
                                        onCommunicationThread(() -> {
                                            requireCurrentReview(bp, originalIni, connection, edit);
                                            if (decision.burn) {
                                                saveRestorePoint(restorePoints, devicePages, originalIni,
                                                    RestorePointStore.Reason.BEFORE_BURN,
                                                    RestorePointsWindow.vehicleNameOf(chosen.get(0), originalIni));
                                            }
                                             Map<Integer, ConfigurationImage> target = applyReviewedTuneToRam(bp, plan,
                                                 decision.selected, devicePages,
                                                 () -> {
                                                     requireCurrentReview(bp, originalIni, connection, edit);
                                                     applyAttempted[0] = true;
                                                 });
                                            if (!sameImage(devicePages.get(0), target.get(0))) {
                                                unburnedWriteOn = bp;
                                            }
                                            if (decision.burn) {
                                                requireCurrentReview(bp, originalIni, connection, edit);
                                                burnTarget.set(target);
                                                try {
                                                    burnReviewedPages(bp, devicePages, target, burnedPages, reviewedMain,
                                                        () -> requireCurrentReview(bp, originalIni, connection, edit));
                                                    if (reviewedMain) {
                                                        burnTaken(bp, target.get(0));
                                                    }
                                                } catch (RuntimeException ex) {
                                                    if (ex instanceof BinaryProtocol.SavedTuneChangedException) {
                                                        BinaryProtocol.SavedTuneChangedException corrected =
                                                            (BinaryProtocol.SavedTuneChangedException) ex;
                                                        burnedPages.add(corrected.page);
                                                        burnTarget.get().put(corrected.page, corrected.image);
                                                        replacement.put(corrected.page, corrected.image);
                                                    }
                                                    // RAM accepted the whole selection. Publish it if this is still the
                                                    // same session, even if some of the requested burns were rejected.
                                                    SwingUtilities.invokeLater(() -> {
                                                        if (sameLiveConnection(bp, connection) && edit == editGeneration
                                                                && uiContext.iniFileState.getIniFileModel() == originalIni) {
                                                            adoptReviewedTune(right, currentKey, originalIni, before, replacement);
                                                        }
                                                    });
                                                    throw ex;
                                                }
                                            }
                                            return null;
                                        });
                                    }
                                    SwingUtilities.invokeAndWait(() -> {
                                        requireCurrentReview(bp, originalIni, connection, edit);
                                        adoptReviewedTune(right, currentKey, originalIni, before, replacement, !restoring);
                                        if (restoring) {
                                            showNote("Restore point put back as unburned changes");
                                        }
                                    });
                                    cb.done();
                                    SwingUtilities.invokeLater(() -> onLoadFinished.accept(false));
                                 } catch (Exception ex) {
                                    log.error("Failed to load tune " + path, ex);
                                    if (ex instanceof InterruptedException) {
                                        Thread.currentThread().interrupt();
                                    }
                                    Throwable problem = ex instanceof java.lang.reflect.InvocationTargetException && ex.getCause() != null
                                        ? ex.getCause() : ex;
                                    cb.logLine("Tune load stopped: " + problem.getMessage());
                                     if (burnTarget.get() != null) {
                                        cb.logLine("ECU RAM was applied; flash may be only partially persisted. "
                                            + "Check the ECU before continuing.");
                                    } else if (applyAttempted[0]) {
                                        cb.logLine("ECU RAM may have changed. Nothing was burned. Check the ECU before continuing.");
                                    }
                                    cb.error();
                                    SwingUtilities.invokeLater(() -> onLoadFinished.accept(true));
                                } finally {
                                    SwingUtilities.invokeLater(() -> {
                                         if (!burnedPages.isEmpty() && sameLiveConnection(bp, connection)
                                                 && uiContext.iniFileState.getIniFileModel() == originalIni) {
                                             adoptAcknowledgedBurns(burnedPages, burnTarget.get(), true);
                                        }
                                        loadInProgress = false;
                                        uiContext.setTuneReviewInProgress(false);
                                         // A detached editor can invalidate the review while its upload is paused.
                                         if (!applyAttempted[0] && (pendingUpload || edit != editGeneration)
                                                 && bp != null && sameLiveConnection(bp, connection)
                                                 && uiContext.iniFileState.getIniFileModel() == originalIni) {
                                             scheduleUpload();
                                        }
                                        updateLoadControls();
                                    });
                                }
                            }, onJobFinished);
                        }
                    },
                    callbacks,
                    () -> { }
                );
                return true;
        };
    }

    public boolean reviewRestorePoint(RestorePointStore.RestorePoint point) {
        return startTuneLoad.test(point.file.toString(), true);
    }

    boolean reviewTuneFile(String path) {
        return startTuneLoad.test(path, false);
    }

    static void uploadLoadedTune(BinaryProtocol bp, ConfigurationImage image) {
        bp.uploadChangesWithoutBurn(image);
    }

    static Map<Integer, ConfigurationImage> applyReviewedTuneToRam(BinaryProtocol bp, TuneLoadPlan plan,
                                       Set<TuneLoadPlan.Change> selected,
                                       Map<Integer, ConfigurationImage> devicePages, Runnable beforeWrite) {
        if (selected == null || selected.isEmpty()) {
            return devicePages;
        }
        Map<Integer, ConfigurationImage> target = plan.select(selected, devicePages);
        boolean mainChanged = !sameImage(devicePages.get(0), target.get(0));
        if (!sameImage(devicePages.get(0), bp.getControllerConfiguration())) {
            throw new IllegalStateException("The ECU tune changed. Start a new review.");
        }
        Set<Integer> changed = changedPages(devicePages, target);
        if (!mainChanged && changed.isEmpty()) {
            return target;
        }
        requireSecondaryRam(bp, devicePages, changed);
        if (mainChanged) {
            beforeWrite.run();
            uploadLoadedTune(bp, target.get(0));
        }
        for (int page : changed) {
            beforeWrite.run();
            TunePageIo.uploadSecondary(bp, devicePages, Map.of(page, target.get(page)));
        }
        return target;
    }

    /** Persist only pages changed by the accepted review, recording each acknowledged burn. */
    static void burnReviewedPages(BinaryProtocol bp, Map<Integer, ConfigurationImage> before,
                                  Map<Integer, ConfigurationImage> target, Set<Integer> acknowledged) {
        burnReviewedPages(bp, before, target, acknowledged, !sameImage(before.get(0), target.get(0)), () -> { });
    }

    static void burnReviewedPages(BinaryProtocol bp, Map<Integer, ConfigurationImage> before,
                                  Map<Integer, ConfigurationImage> target, Set<Integer> acknowledged,
                                  boolean reviewedMain, Runnable beforeEachBurn) {
        boolean mainChanged = !sameImage(before.get(0), target.get(0));
        Set<Integer> secondary = changedPages(before, target);
        if (reviewedMain) {
            beforeEachBurn.run();
            if (mainChanged) {
                bp.burn();
            } else if (!bp.burnPage(0)) {
                // The selected values may already be in RAM, but Apply and Burn explicitly persists them.
                throw new IllegalStateException("Burn failed for the main calibration page.");
            }
            bp.cacheCurrentImage();
            acknowledged.add(0);
        }
        burnSecondaryPages(bp, secondary, acknowledged, beforeEachBurn);
    }

    private static void burnSecondaryPages(BinaryProtocol bp, Set<Integer> pages, Set<Integer> acknowledged,
                                           Runnable beforeEachBurn) {
        for (int page : pages) {
            beforeEachBurn.run();
            TunePageIo.burnSecondary(bp, Set.of(page));
            acknowledged.add(page);
        }
    }

    /** @param taken the ECU took a burn packet after the last write of the main page ([tag:ve_burn]) */
    private void adoptAcknowledgedBurns(Set<Integer> pages, Map<Integer, ConfigurationImage> target, boolean taken) {
        if (pages.contains(0)) {
            setBaselineImage(target.get(0));
            uiContext.publishTuneBurn(target.get(0), taken);
        }
        if (pages.stream().anyMatch(page -> page != 0)) {
            secondaryBaseline = copyPages(secondaryBaseline);
            for (int page : pages) {
                if (page != 0 && target.get(page) != null) {
                    secondaryBaseline.put(page, target.get(page).clone());
                }
            }
            refreshState();
        }
    }

    public boolean isReviewInProgress() {
        return loadInProgress || reconnectReview != null || remoteResendInProgress;
    }

    void adoptReviewedTune(CalibrationDialogWidget right, AtomicReference<String> currentKey, IniFileModel ini,
                           Map<Integer, ConfigurationImage> previous, Map<Integer, ConfigurationImage> replacement) {
        adoptReviewedTune(right, currentKey, ini, previous, replacement, true);
    }

    private void adoptReviewedTune(CalibrationDialogWidget right, AtomicReference<String> currentKey, IniFileModel ini,
                                    Map<Integer, ConfigurationImage> previous, Map<Integer, ConfigurationImage> replacement,
                                    boolean clearFilePath) {
        Map<Integer, ConfigurationImage> before = copyPages(previous);
        ConfigurationImage main = before.remove(0);
        // Newly reviewed pages get a reference snapshot, not an implicit burn or save of the result.
        secondaryBaseline = copyPages(secondaryBaseline);
        before.forEach(secondaryBaseline::putIfAbsent);
        savedPages = copyPages(savedPages);
        before.forEach(savedPages::putIfAbsent);
        flushBeforeNavigate();
        undoStack.push(new TuneSnapshot(main, before, uiContext.undoTimeline.edited()));
        if (undoStack.size() > MAX_UNDO) {
            undoStack.removeLast();
        }
        redoStack.clear();
        undoButton.setEnabled(true);
        redoButton.setEnabled(false);
        ++editGeneration;
        if (clearFilePath) {
            uiContext.setTuneFilePath(null);
        }
        publishLoadedPages(right, currentKey, ini, replacement);
    }

    private ConfigurationImage currentImage(CalibrationDialogWidget right) {
        BinaryProtocol bp = uiContext.isOfflineMode() ? null : uiContext.getBinaryProtocol();
        return imageToSave(right.getWorkingImage(), sessionImage.get(),
            bp == null ? null : bp.getControllerConfiguration(), baselineImage);
    }

    private void updateLoadControls() {
        boolean idle = !burnInProgress && !loadInProgress && reconnectReview == null && !firmwareUpdateInProgress;
        boolean available = idle
            && uiContext.getLinkManager().canEditRemoteTune();
        if (retryReconnectReview == null) {
            if (reviewReconnectButton.getParent() == panel) {
                panel.remove(reviewReconnectButton);
                panel.revalidate();
                panel.repaint();
            }
        } else if (reviewReconnectButton.getParent() == null) {
            panel.add(reviewReconnectButton, panel.getComponentZOrder(stateLabel));
            panel.revalidate();
        }
        reviewReconnectButton.setEnabled(idle && !saveInProgress);
        loadTuneAction.setEnabled(available && !saveInProgress);
        discardButton.setEnabled(available && baselineImage != null);
        burnButton.setEnabled(available && uiContext.getBinaryProtocol() != null && !uiContext.isOfflineMode());
        updateWriteButton(hasUnwrittenChanges());
    }

    private String tuneEditingPausedMessage() {
        if (uiContext.isRemoteOperator()) {
            return "Tuning isn’t available for this remote connection.";
        }
        return uiContext.getLinkManager().needsRemoteTuneReview()
            ? "Review the current ECU tune before making changes."
            : "Local editing is paused during the remote support session.";
    }

    private void requireCurrentReview(BinaryProtocol bp, IniFileModel ini, long connection, long edit) {
        BinaryProtocol active = uiContext.isOfflineMode() ? null : uiContext.getBinaryProtocol();
        if (firmwareUpdateInProgress || connectionGeneration != connection || editGeneration != edit
                || active != bp || bp != null && bp.isClosed() || uiContext.iniFileState.getIniFileModel() != ini) {
            throw new IllegalStateException("The tune or ECU connection changed. Start a new review.");
        }
    }

    private <T> T onCommunicationThread(Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        submit.accept(task);
        try {
            return task.get();
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof Exception) {
                throw (Exception) e.getCause();
            }
            throw e;
        }
    }

    private void publishLoadedPages(CalibrationDialogWidget right, AtomicReference<String> currentKey,
                                    IniFileModel ini, Map<Integer, ConfigurationImage> pages) {
        Map<Integer, ConfigurationImage> secondary = copyPages(pages);
        ConfigurationImage image = secondary.remove(0);
        if (!uiContext.isOfflineMode() && uiContext.getBinaryProtocol() != null) {
            rememberSecondaryRam(secondary, secondary.keySet());
        }
        uiContext.setWorkingSecondaryTunePages(secondary);
        sessionImage.set(image);
        right.update(currentKey.get(), ini, image);
        publishReplacement();
        refreshState();
    }

    static ConfigurationImage applyLoadedTune(Msq tune, IniFileModel sourceIni,
                                                ConfigurationImage base, IniFileModel targetIni,
                                                UpdateOperationCallbacks callbacks) {
        return TuneLoadPreparation.prepare(tune, sourceIni, targetIni, Map.of(0, base), callbacks).incoming.get(0);
    }

    public void setFirmwareUpdateInProgress(boolean inProgress) {
        firmwareUpdateInProgress = inProgress;
        if (inProgress) {
            uploadTimer.stop();
            closeReconnectReview();
        }
        updateLoadControls();
    }

    private void buildSaveTuneAction(UIContext uiContext,
                                     CalibrationDialogWidget right,
                                     AtomicReference<ConfigurationImage> sessionImage) {
        saveTuneAction = new AbstractAction(LoadTuneHelper.SAVE_TUNE_TEXT) {
            @Override
            public void actionPerformed(ActionEvent e) {
                saveTuneAndThen(right, null);
            }
        };
        saveTuneAsAction = new AbstractAction(LoadTuneHelper.SAVE_TUNE_AS_TEXT) {
            @Override
            public void actionPerformed(ActionEvent e) {
                saveTuneAsAndThen(right, null);
            }
        };
        createRestorePointAction = new AbstractAction(LoadTuneHelper.CREATE_RESTORE_POINT_TEXT) {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (firmwareUpdateInProgress) {
                    return;
                }
                String note = askRestorePointNote();
                if (note != null) {
                    createRestorePoint(right, note);
                }
            }
        };
        createRestorePointAction.putValue(Action.SHORT_DESCRIPTION,
            "Keep the tune open now, unburned changes too, to come back to later");
    }

    /** The note for a restore point made by hand: "" for none, null when cancelled. */
    private String askRestorePointNote() {
        JTextField note = new JTextField(28);
        JLabel noteLabel = new JLabel("Note (optional)");
        noteLabel.setLabelFor(note);
        JLabel hint = new JLabel("Saves the tune open now, including unburned changes.");
        hint.setForeground(TuningStyle.muted());
        JPanel form = new JPanel(new GridLayout(0, 1, 0, 6));
        form.add(noteLabel);
        form.add(note);
        form.add(hint);
        int choice = JOptionPane.showOptionDialog(getDialogParent(), form, "Create restore point",
            JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE, null, new Object[]{"Create", "Cancel"}, "Create");
        return choice == 0 ? note.getText() : null;
    }

    /**
     * [tag:restore_points] Keeps the tune open now, unburned changes included, as a restore point with a note. Made
     * by hand, it is saved even when the newest point holds the same tune. Says so in the toolbar when done.
     */
    void createRestorePoint(CalibrationDialogWidget right, String note) {
        acceptTypedSetting();
        IniFileModel ini = uiContext.iniFileState.getIniFileModel();
        BinaryProtocol bp = uiContext.getBinaryProtocol();
        ConfigurationImage image = imageToSave(
            right.getWorkingImage(),
            sessionImage.get(),
            bp == null ? null : bp.getControllerConfiguration(),
            baselineImage
        );
        if (ini == null || image == null) {
            errorHandler.accept("No tune open to keep as a restore point");
            return;
        }
        Map<Integer, ConfigurationImage> pages = snapshotPages(image, workingSecondary());
        RestorePointStore store = restorePoints;
        fileWork.execute(() -> {
            try {
                RestorePointStore.RestorePoint point = store.saveAlways(MsqFactory.valueOf(pages, ini),
                    RestorePointStore.Reason.MANUAL, note);
                log.info("Restore point " + point.file);
                SwingUtilities.invokeLater(() -> showNote("Restore point created"));
            } catch (IOException | RuntimeException ex) {
                log.error("Failed to create restore point", ex);
                SwingUtilities.invokeLater(() -> errorHandler.accept("Failed to create restore point: " + ex.getMessage()));
            }
        });
    }

    /** Leaves the shared undo order; the tab that owned this toolbar is gone. */
    public void destroy() {
        closeReconnectReview();
        uiContext.undoTimeline.unregister(tuneSource);
    }

    UndoTimeline.Source getTuneSourceForTests() {
        return tuneSource;
    }

    /** A short message in place of the toolbar state for a few seconds, e.g. "Restore point created". */
    public void showNote(String text) {
        showNote(text, null, null);
    }

    /**
     * A note with a link after it, e.g. "Burned. Previous tune kept as a restore point · Restore points": a click
     * on the label (here or on its Gauges mirror) runs {@code action} while the note shows.
     */
    public void showNote(String text, String linkText, Runnable action) {
        noteShowing = false;
        noteAction = action;
        stateLabel.setCursor(action == null ? Cursor.getDefaultCursor() : Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        stateLabel.setToolTipText(action == null ? null : "Open " + linkText);
        stateLabel.setForeground(TuningStyle.muted());
        stateLabel.setText(action == null ? text : noteHtml(text, linkText));
        noteTimer.restart();
    }

    static String noteHtml(String text, String linkText) {
        Color link = UIManager.getColor("Component.linkColor");
        String color = link == null ? "#1d4ed8" : String.format("#%06x", link.getRGB() & 0xffffff);
        return "<html>" + escapeHtml(text) + " · <u><font color=\"" + color + "\">" + escapeHtml(linkText)
            + "</font></u></html>";
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** What the Burn note's link opens: the Restore Points window. */
    public void setShowRestorePoints(Runnable showRestorePoints) {
        this.showRestorePoints = showRestorePoints;
    }

    /** The note's link for tests: what a click on the label would run, or null. */
    Runnable getNoteActionForTests() {
        return noteAction;
    }

    public Action getCreateRestorePointAction() {
        return createRestorePointAction;
    }

    void setFileWorkForTests(java.util.concurrent.Executor fileWork) {
        this.fileWork = fileWork;
        this.autosaveWork = fileWork;
    }

    /** [tag:tune_autosave] An edit was made: the changes are kept a little after the edits pause. */
    private void autosaveSoon() {
        autosaveTimer.restart();
        updateAutosaveLabel();
    }

    boolean isAutosavePendingForTests() {
        return autosaveTimer.isRunning();
    }

    /**
     * [tag:tune_autosave] Keeps the changes not burned or saved yet as the car's autosave restore point, off the EDT.
     * Nothing is written when there are none, while a tune is loaded or the firmware updated, or when the car's
     * autosave already holds this tune. It never burns and never writes the tune file.
     */
    public void autosaveNow() {
        autosaveTimer.stop();
        AutosaveTune tune = autosaveTune();
        if (tune != null) {
            RestorePointStore store = restorePoints;
            autosaveWork.execute(() -> {
                AutosaveResult result = writeAutosave(store, tune);
                if (SwingUtilities.isEventDispatchThread()) {
                    autosaveDone(result);
                } else {
                    SwingUtilities.invokeLater(() -> autosaveDone(result));
                }
            });
        }
        updateAutosaveLabel();
    }

    /**
     * [tag:tune_autosave] {@link #autosaveNow()} on this thread, for the console closing with the changes not burned
     * or saved: done before it returns.
     *
     * @return true when the car's autosave holds the changes, written now or before; false when there are none to
     * keep or they could not be written
     */
    public boolean autosaveBeforeExit() {
        autosaveTimer.stop();
        AutosaveTune tune = autosaveTune();
        if (tune == null) {
            updateAutosaveLabel();
            return false;
        }
        AutosaveResult result = writeAutosave(restorePoints, tune);
        autosaveDone(result);
        return result.failure == null;
    }

    static final String DISCARD_NOTE = "Changes discarded. Kept in Restore Points";

    /** [tag:tune_autosave] How the console marks an autosave as not to be offered back (the banner's Dismiss). */
    public void setDismissAutosave(Consumer<RestorePointStore.RestorePoint> dismissAutosave) {
        this.dismissAutosave = dismissAutosave == null ? point -> { } : dismissAutosave;
    }

    /**
     * [tag:tune_autosave] Before Discard drops the changes: they become the car's autosave, never the tune file, and
     * are marked not to be offered back; the toolbar says where they are. Nothing when there are none.
     */
    private void keepDiscardedChanges() {
        AutosaveTune open = autosaveTune();
        if (open == null) {
            return;
        }
        autosaveTimer.stop();
        // the changes are being thrown away: never into the user's tune file
        AutosaveTune tune = new AutosaveTune(open.pages, open.ini, open.car, null);
        RestorePointStore store = restorePoints;
        Consumer<RestorePointStore.RestorePoint> dismiss = dismissAutosave;
        autosaveWork.execute(() -> {
            AutosaveResult result = writeAutosave(store, tune);
            Optional<RestorePointStore.RestorePoint> kept = Optional.empty();
            if (result.failure == null) {
                try {
                    kept = store.newestAutosave(MsqFactory.valueOf(tune.pages, tune.ini), tune.car);
                } catch (IOException | RuntimeException e) {
                    log.error("Failed to find the autosave of discarded changes: " + e, e);
                }
            }
            Optional<RestorePointStore.RestorePoint> point = kept;
            Runnable done = () -> {
                point.ifPresent(dismiss);
                if (point.isPresent()) {
                    showNote(DISCARD_NOTE, "Restore Points", showRestorePoints);
                    noteShowing = true;
                }
            };
            if (SwingUtilities.isEventDispatchThread()) {
                done.run();
            } else {
                SwingUtilities.invokeLater(done);
            }
        });
    }

    /** [tag:tune_autosave] Records how an autosave went, on the EDT, for the label. */
    private void autosaveDone(AutosaveResult result) {
        autosavedFile = null;
        if (result.fileWritten && Objects.equals(result.tune.file, uiContext.getTuneFilePath())
                && uiContext.isOfflineMode() && result.tune.ini == uiContext.iniFileState.getIniFileModel()) {
            // the file holds these pages now: the exit prompt has nothing to say about the file
            savedPages = copyPages(result.tune.pages);
            savedLayoutSignature = result.tune.ini.getSignature();
            autosavedFile = new File(result.tune.file).getName();
        }
        if (result.failure != null) {
            autosaveStatus = AutosaveStatus.FAILED;
            autosaveFailure = result.failure;
        } else {
            autosaveStatus = AutosaveStatus.SAVED;
            autosaveFailure = null;
            if (result.written != null) {
                autosavedAt = result.written;
            }
        }
        updateAutosaveLabel();
    }

    /** The Vehicle Name of the tune open now, or empty. */
    public String openVehicleName() {
        IniFileModel ini = uiContext.iniFileState == null ? null : uiContext.iniFileState.getIniFileModel();
        // [tag:tune_autosave] the burned (offline: loaded) tune's name, not one being typed: the next session opens
        // that tune and looks for its car's autosave
        return RestorePointsWindow.vehicleNameOf(baselineImage != null ? baselineImage : sessionImage.get(), ini);
    }

    /**
     * [tag:tune_autosave] Changes that would be lost: not burned to the ECU (nor, offline, in the loaded file). A tune
     * that is burned but was never saved to a .msq is not at risk, the ECU holds it.
     */
    private boolean hasChangesAtRisk(ConfigurationImage current) {
        return current != null && hasUnsavedChanges(current);
    }

    /** The tune to keep as the autosave, taken on the EDT; null when there is nothing to keep. */
    private AutosaveTune autosaveTune() {
        if (firmwareUpdateInProgress || loadInProgress) {
            return null;
        }
        IniFileModel ini = uiContext.iniFileState == null ? null : uiContext.iniFileState.getIniFileModel();
        ConfigurationImage current = sessionImage.get();
        if (ini == null || !hasChangesAtRisk(current)) {
            return null;
        }
        Map<Integer, ConfigurationImage> pages = openTunePages();
        if (pages == null) {
            return null;
        }
        // [tag:tune_autosave] opt in: an offline tune goes back to the file it came from, too
        String path = uiContext.getTuneFilePath();
        boolean toFile = uiContext.tuneAutosaveSettings.isOfflineFile() && uiContext.isOfflineMode() && path != null
            && !saveInProgress && hasUnsavedFileChanges(current);
        return new AutosaveTune(pages, ini, openVehicleName(), toFile ? path : null);
    }

    /**
     * The tune open now as pages, its changes not burned yet included: the main page and the additional pages edited;
     * null with no tune.
     */
    public Map<Integer, ConfigurationImage> openTunePages() {
        BinaryProtocol bp = uiContext.getBinaryProtocol();
        ConfigurationImage image = imageToSave(dialog.getWorkingImage(), sessionImage.get(),
            bp == null ? null : bp.getControllerConfiguration(), baselineImage);
        return image == null ? null : snapshotPages(image, workingSecondary());
    }

    /** How an autosave went: written at a time, held already (both null), or failed. */
    private static final class AutosaveResult {
        final AutosaveTune tune;
        final java.time.LocalDateTime written;
        /** True when {@link AutosaveTune#file} was written too. */
        final boolean fileWritten;
        final String failure;

        AutosaveResult(AutosaveTune tune, java.time.LocalDateTime written, boolean fileWritten, String failure) {
            this.tune = tune;
            this.written = written;
            this.fileWritten = fileWritten;
            this.failure = failure;
        }
    }

    private static AutosaveResult writeAutosave(RestorePointStore store, AutosaveTune tune) {
        java.time.LocalDateTime written = null;
        try {
            Optional<RestorePointStore.RestorePoint> point =
                store.saveAutosave(MsqFactory.valueOf(tune.pages, tune.ini), tune.car);
            point.ifPresent(saved -> log.info("Autosave " + saved.file));
            written = point.map(saved -> saved.when).orElse(null);
            if (tune.file != null) {
                writeTuneFile(tune.pages, tune.ini, tune.file);
                log.info("Autosaved the tune to " + tune.file);
                return new AutosaveResult(tune, java.time.LocalDateTime.now().withNano(0), true, null);
            }
            return new AutosaveResult(tune, written, false, null);
        } catch (IOException | jakarta.xml.bind.JAXBException | RuntimeException e) {
            // an autosave that fails never gets in the way of tuning
            log.error("Failed to autosave the tune: " + e, e);
            String message = e.getMessage();
            return new AutosaveResult(tune, written, false,
                message == null || message.isEmpty() ? e.getClass().getSimpleName() : message);
        }
    }

    private static final class AutosaveTune {
        final Map<Integer, ConfigurationImage> pages;
        final IniFileModel ini;
        /** The car whose autosave it is; see {@link #openVehicleName()}. */
        final String car;
        /** The tune file to write as well, or null. */
        final String file;

        AutosaveTune(Map<Integer, ConfigurationImage> pages, IniFileModel ini, String car, String file) {
            this.pages = pages;
            this.ini = ini;
            this.car = car;
            this.file = file;
        }
    }

    /** Saves to the current tune file without asking; asks for a file when there is none yet. */
    public void saveTuneAndThen(CalibrationDialogWidget right, Runnable onSuccess) {
        acceptTypedSetting();
        String current = uiContext.getTuneFilePath();
        if (current != null) {
            saveTuneToPathAndThen(right, current, onSuccess);
        } else {
            saveTuneAsAndThen(right, onSuccess);
        }
    }

    /** Asks for a file, starting at the current tune file, and makes the chosen file the current one. */
    public void saveTuneAsAndThen(CalibrationDialogWidget right, Runnable onSuccess) {
        acceptTypedSetting();
        if (loadInProgress || saveInProgress || firmwareUpdateInProgress) {
            return;
        }
        IniFileModel ini = uiContext.iniFileState.getIniFileModel();
        BinaryProtocol bp = uiContext.getBinaryProtocol();
        ConfigurationImage image = imageToSave(
            right.getWorkingImage(),
            sessionImage.get(),
            bp == null ? null : bp.getControllerConfiguration(),
            baselineImage
        );
        if (ini == null || image == null) {
            errorHandler.accept("No configuration loaded");
            return;
        }
        String current = uiContext.getTuneFilePath();
        if (current != null) {
            saveTuneChooser.setSelectedFile(new File(current));
        } else {
            saveTuneChooser.setSelectedFile(null);
            TuneFileFolder.openIn(saveTuneChooser);
        }
        if (saveTuneChooser.showSaveDialog(getDialogParent()) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File selected = saveTuneChooser.getSelectedFile();
        TuneFileFolder.remember(selected);
        String path = selected.getAbsolutePath();
        if (!path.toLowerCase().endsWith(".msq")) {
            path += ".msq";
        }
        // JFileChooser does not ask before replacing a file; the current file is replaced by plain Save anyway
        if (new File(path).exists() && !new File(path).equals(current == null ? null : new File(current))
                && JOptionPane.showConfirmDialog(getDialogParent(), new File(path).getName() + " already exists. Replace it?",
                LoadTuneHelper.SAVE_TUNE_AS_TEXT, JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE)
                != JOptionPane.YES_OPTION) {
            return;
        }
        saveTuneToPathAndThen(ini, image, path, onSuccess);
    }

    public void saveTuneToPathAndThen(CalibrationDialogWidget right, String path, Runnable onSuccess) {
        IniFileModel ini = uiContext.iniFileState.getIniFileModel();
        BinaryProtocol bp = uiContext.getBinaryProtocol();
        ConfigurationImage image = imageToSave(
            right.getWorkingImage(),
            sessionImage.get(),
            bp == null ? null : bp.getControllerConfiguration(),
            baselineImage
        );
        if (ini == null || image == null || path == null) {
            errorHandler.accept("No configuration loaded");
            return;
        }
        saveTuneToPathAndThen(ini, image, path, onSuccess);
    }

    private void saveTuneToPathAndThen(IniFileModel ini, ConfigurationImage image, String path, Runnable onSuccess) {
        if (loadInProgress || saveInProgress || firmwareUpdateInProgress) {
            return;
        }
        saveInProgress = true;
        updateLoadControls();
        final String finalPath = path;
        final Map<Integer, ConfigurationImage> pages = snapshotPages(image, workingSecondary());
        final BinaryProtocol bp = uiContext.isOfflineMode() ? null : uiContext.getBinaryProtocol();
        final long connection = connectionGeneration;
        final long edit = editGeneration;
        new Thread(() -> {
            try {
                if (bp != null) {
                    List<String> warnings = new ArrayList<>();
                    Map<Integer, ConfigurationImage> extra = onCommunicationThread(() -> {
                        if (!sameLiveConnection(bp, connection)) {
                            throw new IllegalStateException("The ECU session changed before the tune could be saved.");
                        }
                        return TunePageIo.readSecondary(bp, ini, warnings);
                    });
                    if (!warnings.isEmpty()) {
                        throw new IllegalStateException("Could not save the complete tune: " + String.join("; ", warnings));
                    }
                    // Online pages are edited on the ECU itself; use their fresh contents.
                    pages.putAll(extra);
                }
                writeTuneFile(pages, ini, finalPath);
                SwingUtilities.invokeLater(() -> {
                    saveInProgress = false;
                    updateLoadControls();
                    if (connection != connectionGeneration || ini != uiContext.iniFileState.getIniFileModel()) {
                        return;
                    }
                    savedPages = copyPages(pages);
                    savedLayoutSignature = ini.getSignature();
                    uiContext.setTuneFilePath(finalPath);
                    if (edit == editGeneration && onSuccess != null) {
                        onSuccess.run();
                    }
                });
            } catch (Exception ex) {
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                SwingUtilities.invokeLater(() -> {
                    saveInProgress = false;
                    updateLoadControls();
                    errorHandler.accept("Failed to save tune: " + ex.getMessage());
                });
            }
        }, "save-tune").start();
    }

    /** Writes the tune to the file through a temporary one, so a failed write never leaves half a tune there. */
    static void writeTuneFile(Map<Integer, ConfigurationImage> pages, IniFileModel ini, String path)
        throws IOException, jakarta.xml.bind.JAXBException {
        Path destination = Path.of(path).toAbsolutePath();
        Path temporary = Files.createTempFile(destination.getParent(), ".tune-", ".msq");
        try {
            MsqFactory.valueOf(pages, ini).writeXmlFile(temporary.toString());
            try {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /**
     * [tag:restore_points] Keeps the tune about to be replaced as a restore point. Never throws: a point that cannot
     * be made is logged and the Burn or Load goes on.
     */
    static boolean saveRestorePoint(RestorePointStore store, ConfigurationImage image, IniFileModel ini,
                                    RestorePointStore.Reason reason) {
        return saveRestorePoint(store, image, ini, reason, null);
    }

    /**
     * @param vehicleName the car the point belongs to, when not the one named in {@code image}: before a Burn, the
     *                    tune being burned names it
     */
    static boolean saveRestorePoint(RestorePointStore store, ConfigurationImage image, IniFileModel ini,
                                    RestorePointStore.Reason reason, String vehicleName) {
        return image != null && saveRestorePoint(store, Map.of(0, image), ini, reason, vehicleName);
    }

    private static boolean saveRestorePoint(RestorePointStore store, Map<Integer, ConfigurationImage> pages,
                                            IniFileModel ini, RestorePointStore.Reason reason, String vehicleName) {
        if (store == null || !pages.containsKey(0) || ini == null) {
            return false;
        }
        try {
            Msq tune = MsqFactory.valueOf(pages, ini);
            // empty when the newest point already holds this tune: it is kept all the same
            (vehicleName == null ? store.save(tune, reason, null) : store.save(tune, vehicleName, reason, null))
                .ifPresent(point -> log.info("Restore point " + point.file));
            return true;
        } catch (IOException | RuntimeException e) {
            log.error("Failed to make a restore point (" + reason.label + "): " + e, e);
            return false;
        }
    }

    public RestorePointStore getRestorePointStore() {
        return restorePoints;
    }

    /** Headless tests have no focus owner; this stands in for it ([tag:tune_undo_keys]). */
    public void setFocusOwnerForTests(java.util.function.Supplier<Component> focusOwner) {
        this.focusOwner = focusOwner;
    }

    public void setRestorePointStoreForTests(RestorePointStore store) {
        restorePoints = store;
    }

    static ConfigurationImage imageToSave(ConfigurationImage workingImage,
                                          ConfigurationImage sessionImage,
                                          ConfigurationImage ecuImage,
                                          ConfigurationImage baselineImage) {
        if (workingImage != null) {
            return workingImage;
        }
        if (sessionImage != null) {
            return sessionImage;
        }
        return ecuImage != null ? ecuImage : baselineImage;
    }

    public AbstractAction getLoadTuneAction() {
        return loadTuneAction;
    }

    public void setErrorHandler(Consumer<String> errorHandler) {
        this.errorHandler = errorHandler;
    }

    public AbstractAction getSaveTuneAction() {
        return saveTuneAction;
    }

    public AbstractAction getSaveTuneAsAction() {
        return saveTuneAsAction;
    }

    /**
     * @return true if {@code current} differs from the loaded baseline (i.e. there are pending edits).
     * If there is no baseline yet, any non-null image counts as a change.
     */
    public boolean hasUnsavedChanges(ConfigurationImage current) {
        if (current == null) {
            return false;
        }
        if (baselineImage == null) {
            return true;
        }
        return !sameImage(current, baselineImage) || hasSecondaryEdits();
    }

    public boolean hasSecondaryEdits() {
        return !changedPages(secondaryBaseline, workingSecondary()).isEmpty()
            || !changedPages(workingSecondary(), secondaryBaseline).isEmpty();
    }

    public boolean hasUnsavedFileChanges(ConfigurationImage current) {
        if (current == null) {
            return false;
        }
        if (!sameImage(savedPages.get(0), current)) {
            return true;
        }
        return workingSecondary().entrySet().stream()
            .anyMatch(page -> !sameImage(savedPages.get(page.getKey()), page.getValue()));
    }

    /** @return the loaded baseline image (pre-edit), or null if none loaded. */
    public ConfigurationImage getBaselineImage() {
        return baselineImage;
    }

    /** Sets the baseline image for discard and enables the discard button. */
    public void setBaselineImage(ConfigurationImage image) {
        this.baselineImage = image == null ? null : image.clone();
        discardButton.setEnabled(!burnInProgress && image != null);
        refreshState();
        onBaselineChanged.run();
    }

    /** [tag:unburned_marks] Called after every burn, load or reconnect replaces the baseline. */
    public void setOnBaselineChanged(Runnable listener) {
        onBaselineChanged = listener == null ? () -> { } : listener;
    }

    private static @NotNull JFileChooser createMsqFileChooser() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        chooser.setFileFilter(new FileNameExtensionFilter("Tune files (.msq)", "msq"));
        return chooser;
    }

    public JPanel getPanel() {
        return panel;
    }

    private TuneReviewDialog.Decision reviewTune(String fileName, TuneLoadPlan plan, BinaryProtocol bp,
                                                  IniFileModel ini, long connection, long edit, boolean restoring) throws Exception {
        CompletableFuture<TuneReviewDialog.Decision> decision = new CompletableFuture<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                requireCurrentReview(bp, ini, connection, edit);
                TuneReviewDialog.show(fileName, plan, bp != null, restoring, reviewHost, decision);
            });
            // Only the load worker waits. The Console must stay responsive while the review card is open.
            return decision.get();
        } finally {
            decision.complete(null);
        }
    }

    public void setTuneReviewHost(Function<JComponent, Runnable> reviewHost) {
        this.reviewHost = reviewHost;
    }

    /** [tag:offline_tune] Retained RAM and the tune being edited offline can diverge. */
    public void rememberRamBeforeDisconnect(BinaryProtocol bp) {
        ramBeforeDisconnect = snapshotPages(bp.getControllerConfiguration(), secondaryRam);
    }

    public boolean needsReconnectReview() {
        ConfigurationImage main = ramBeforeDisconnect.get(0);
        return hasUnsavedChanges(sessionImage.get())
            || main != null && !sameImage(main, baselineImage)
            || !changedPages(secondaryBaseline, ramBeforeDisconnect).isEmpty();
    }

    /** Keep the source tune and its INI offline until the user resolves the diff. */
    public void reviewReconnect(BinaryProtocol bp, BinaryProtocol previous, Runnable onAdopted) {
        if (reconnectReview != null) {
            if (reconnectReview.bp == bp) {
                return;
            }
            closeReconnectReview();
        }
        String oldSerial = usbSerial(previous);
        retryReconnectReview = () -> beginReconnectReview(bp, oldSerial, onAdopted, true);
        refreshState();
        beginReconnectReview(bp, oldSerial, onAdopted, false);
    }

    private static String usbSerial(BinaryProtocol bp) {
        return bp.getStream() instanceof SerialIoStream ? ((SerialIoStream) bp.getStream()).getUsbSerialNumber() : null;
    }

    private void beginReconnectReview(BinaryProtocol bp, String oldSerial, Runnable onAdopted, boolean rereadMain) {
        updateLoadControls();
        if (!reviewReconnectButton.isEnabled() || !uiContext.isOfflineMode() || bp.isClosed()
                || uiContext.getBinaryProtocol() != bp) {
            return;
        }
        IniFileModel ecuIni = bp.getIniFileNullable();
        if (ecuIni == null) {
            errorHandler.accept("The ECU tune definition is not available. Your local edits are still open.");
            return;
        }
        ReconnectReview review = new ReconnectReview(bp, ecuIni, oldSerial, onAdopted);
        reconnectReview = review;
        uploadTimer.stop();
        uiContext.setTuneReviewInProgress(true);
        updateUndoButtons();
        updateLoadControls();
        review.submit(() -> review.prepare(rereadMain), "Couldn’t compare the local edits with the ECU");
    }

    private void closeReconnectReview() {
        ReconnectReview review = reconnectReview;
        if (review != null) {
            reconnectReview = null;
            uiContext.setTuneReviewInProgress(false);
            review.decision.complete(null);
            updateUndoButtons();
        }
    }

    private final class ReconnectReview {
        private final BinaryProtocol bp;
        private final IniFileModel ecuIni;
        private final String oldSerial;
        private final Runnable onAdopted;
        private final IniFileModel sourceIni = uiContext.iniFileState.getIniFileModel();
        private final long connection = connectionGeneration;
        private final long edit = editGeneration;
        private final Map<Integer, ConfigurationImage> baseline = snapshotPages(baselineImage, secondaryBaseline);
        private final Map<Integer, ConfigurationImage> edited = snapshotPages(sessionImage.get(), workingSecondary());
        private final Map<Integer, ConfigurationImage> previousRam = ramBeforeDisconnect;
        private final CompletableFuture<TuneReviewDialog.Decision> decision = new CompletableFuture<>();
        private Consumer<Boolean> setApplyAllowed;

        ReconnectReview(BinaryProtocol bp, IniFileModel ecuIni, String oldSerial, Runnable onAdopted) {
            this.bp = bp;
            this.ecuIni = ecuIni;
            this.oldSerial = oldSerial;
            this.onAdopted = onAdopted;
        }

        private void requireCurrent() {
            if (reconnectReview != this || connectionGeneration != connection || editGeneration != edit
                    || firmwareUpdateInProgress || !uiContext.isOfflineMode() || bp.isClosed()
                    || uiContext.getBinaryProtocol() != bp || bp.getIniFileNullable() != ecuIni
                    || uiContext.iniFileState.getIniFileModel() != sourceIni
                    || ConnectionStatusLogic.INSTANCE.getValue() != ConnectionStatusValue.CONNECTED) {
                throw new IllegalStateException("The tune or ECU connection changed. Reopen the tune review.");
            }
        }

        private void prepare(boolean rereadMain) {
            requireCurrent();
            ConfigurationImage main = bp.getControllerConfiguration();
            if (rereadMain) {
                ConfigurationImageWithMeta read = bp.readFullImageFromController(new ConfigurationImageMetaVersion0_0(
                    ecuIni.getMetaInfo().getPageSize(0), ecuIni.getSignature()));
                if (read.isEmpty()) {
                    throw new IllegalStateException("The ECU tune could not be read.");
                }
                requireCurrent();
                main = read.getConfigurationImage();
                bp.setConfigurationImage(main);
            }
            List<String> warnings = new ArrayList<>();
            Map<Integer, ConfigurationImage> ram = new TreeMap<>();
            Set<Integer> pages = TuneReconnectPlan.changedSecondaryPages(sourceIni, baseline, edited, ecuIni);
            if (sourceIni != null && Objects.equals(sourceIni.getSignature(), ecuIni.getSignature())) {
                pages.addAll(changedPages(baseline, previousRam));
            }
            if (!pages.isEmpty()) {
                ram.putAll(TunePageIo.readSecondary(bp, ecuIni, warnings,
                    id -> pages.contains(id) && TunePageIo.isBurnable(ecuIni, id)));
            }
            ram.put(0, Objects.requireNonNull(main, "The ECU tune is not available.").clone());
            String newSerial = usbSerial(bp);
            boolean knownSerials = oldSerial != null && newSerial != null;
            TuneReconnectPlan plan = TuneReconnectPlan.create(sourceIni, baseline, edited, ecuIni, ram, previousRam,
                warnings, knownSerials && !oldSerial.equals(newSerial));
            if (!knownSerials && !plan.differentDevice && (sourceIni == null
                    || !sourceIni.getAllIniFields().containsKey("device_uid1")
                    || !ecuIni.getAllIniFields().containsKey("device_uid1"))) {
                plan.notices.add("ECU identity is unavailable. Check that this is the intended ECU before applying.");
            }
            SwingUtilities.invokeLater(() -> show(plan, ram));
        }

        private void show(TuneReconnectPlan plan, Map<Integer, ConfigurationImage> ram) {
            try {
                requireCurrent();
                if (plan.review.changes().isEmpty() && plan.review.warnings().isEmpty()) {
                    resolve(plan, ram, TuneReviewDialog.Decision.USE_ECU);
                    return;
                }
                decision.thenAccept(choice -> SwingUtilities.invokeLater(() -> resolve(plan, ram, choice)));
                TuneReviewDialog.showReconnect(plan, reviewHost, decision, enabled -> {
                    setApplyAllowed = enabled;
                    enabled.accept(uiContext.getLinkManager().canEditRemoteTune());
                });
            } catch (RuntimeException ex) {
                fail("Couldn’t show the local tune review", ex);
            }
        }

        private void resolve(TuneReconnectPlan plan, Map<Integer, ConfigurationImage> ram, TuneReviewDialog.Decision choice) {
            if (reconnectReview != this) {
                return;
            }
            if (choice == null) {
                closeReconnectReview();
                updateLoadControls();
                dialog.update(shownKey.get(), sourceIni, sessionImage.get());
                return;
            }
            submit(() -> {
                requireCurrent();
                if (!sameImage(ram.get(0), bp.getControllerConfiguration()) || !bp.matchesEcuRam(ram.get(0))) {
                    throw new IllegalStateException("ECU RAM changed. Reopen the tune review.");
                }
                requireSecondaryRam(bp, ram, secondaryPages(ram).keySet());
                Map<Integer, ConfigurationImage> applied = ram;
                if (!choice.selected.isEmpty()) {
                    requireWriteAccess();
                    if (!plan.review.warnings().isEmpty() && !saveRestorePoint(restorePoints, edited, sourceIni,
                            RestorePointStore.Reason.BEFORE_LOAD, null)) {
                        throw new IllegalStateException("Could not keep a restore point for the skipped settings.");
                    }
                    applied = applyReviewedTuneToRam(bp, plan.review, choice.selected, ram, this::requireWriteAccess);
                    // Preset refresh can acknowledge a write while ignoring its bytes.
                    if (!bp.matchesEcuRam(applied.get(0))) {
                        throw new IllegalStateException("ECU RAM did not match the selected changes. Reopen the tune review.");
                    }
                }
                requireCurrent();
                if (!sameImage(plan.burnBaseline.get(0), ram.get(0))) {
                    // A new protocol has no pending-burn flag even if the ECU never lost its RAM.
                    bp.adoptReviewedTune(applied.get(0));
                }
                Map<Integer, ConfigurationImage> result = applied;
                SwingUtilities.invokeLater(() -> adopt(plan, ram, result, !choice.selected.isEmpty()));
            }, "Couldn’t finish the tune review. The local edits are still open; ECU RAM may have changed");
        }

        private void requireWriteAccess() {
            requireCurrent();
            if (!uiContext.getLinkManager().canEditRemoteTune()) {
                throw new IllegalStateException(tuneEditingPausedMessage());
            }
        }

        private void adopt(TuneReconnectPlan plan, Map<Integer, ConfigurationImage> ram,
                           Map<Integer, ConfigurationImage> result, boolean selected) {
            try {
                requireCurrent();
            } catch (RuntimeException ex) {
                fail("Couldn’t adopt the reviewed tune", ex);
                return;
            }
            retryReconnectReview = null;
            closeReconnectReview();
            uiContext.setOfflineMode(false);
            uiContext.setWorkingSecondaryTunePages(secondaryPages(ram));
            sessionImage.set(ram.get(0));
            adoptConnectedBaseline(ram.get(0), plan.differentDevice);
            secondaryBaseline = secondaryPages(plan.burnBaseline);
            setBaselineImage(plan.burnBaseline.get(0));
            if (selected) {
                adoptReviewedTune(dialog, shownKey, ecuIni, ram, result, false);
            } else {
                publishLoadedPages(dialog, shownKey, ecuIni, result);
            }
            onEcuConnected();
            updateLoadControls();
            onAdopted.run();
            if (selected && !plan.review.warnings().isEmpty()) {
                showNote("Local tune kept as a restore point", "Restore points", showRestorePoints);
            }
        }

        private Map<Integer, ConfigurationImage> secondaryPages(Map<Integer, ConfigurationImage> pages) {
            Map<Integer, ConfigurationImage> secondary = copyPages(pages);
            secondary.remove(0);
            return secondary;
        }

        private void submit(Runnable work, String failure) {
            try {
                TuningToolbarWidget.this.submit.accept(() -> {
                    try {
                        work.run();
                    } catch (RuntimeException ex) {
                        SwingUtilities.invokeLater(() -> fail(failure, ex));
                    }
                });
            } catch (RuntimeException ex) {
                fail(failure, ex);
            }
        }

        private void fail(String message, RuntimeException ex) {
            if (reconnectReview == this) {
                closeReconnectReview();
                updateLoadControls();
                errorHandler.accept(message + ": " + ex.getMessage());
            }
        }
    }

    public void capturePendingRemoteTune(IniFileModel previousIni) {
        ConfigurationImage edited = sessionImage.get();
        if (previousIni != null && baselineImage != null && edited != null && !sameImage(baselineImage, edited)) {
            pendingRemoteTunes.add(new PendingRemoteTune(previousIni, baselineImage, edited));
        }
    }

    public boolean hasPendingRemoteTune() {
        return !pendingRemoteTunes.isEmpty();
    }

    static TuneLoadPlan pendingRemotePlan(List<PendingRemoteTune> pending, IniFileModel ini, ConfigurationImage ecuRam) {
        Map<Integer, ConfigurationImage> base = Map.of(0, ecuRam);
        Map<Integer, ConfigurationImage> desired = base;
        List<String> warnings = new ArrayList<>();
        for (PendingRemoteTune tune : pending) {
            if (ini == tune.ini || ini.getSignature() != null && ini.getSignature().equals(tune.ini.getSignature())) {
                TuneLoadPlan edits = TuneLoadPlan.create(tune.ini, Map.of(0, tune.baseline), Map.of(0, tune.edited), List.of());
                desired = edits.select(Set.copyOf(edits.changes()), desired);
                warnings.addAll(edits.warnings());
            } else {
                OfflineEditMigration.Plan migration = OfflineEditMigration.computePlan(tune.baseline, tune.edited, tune.ini, ini);
                for (String name : migration.incompatible) {
                    warnings.add("Cannot re-send " + name + ": it is not in the connected ECU’s firmware.");
                }
                Map<String, Constant> oldValues = MsqFactory.valueOf(tune.baseline, tune.ini).getConstantsAsMap();
                ConfigurationImage before = ecuRam;
                ConfigurationImage after = ecuRam;
                for (Constant change : migration.migratable) {
                    String name = change.getName();
                    IniField field = ini.findIniField(name).orElseThrow();
                    if (field.getPageIndex() != 0 || !oldValues.containsKey(name)) {
                        warnings.add("Cannot re-send " + name + " to the connected ECU.");
                        continue;
                    }
                    ConfigurationImage previousValue = before.clone();
                    ConfigurationImage newValue = after.clone();
                    try {
                        TuneLoadPreparation.applyTuneConstant(oldValues.get(name), field, previousValue);
                        TuneLoadPreparation.applyTuneConstant(change, field, newValue);
                        before = previousValue;
                        after = newValue;
                    } catch (RuntimeException e) {
                        warnings.add("Cannot re-send " + name + ": " + e.getMessage());
                    }
                }
                // Compare the old and new values in the new layout before overlaying them;
                // untouched cells in a migrated table must retain the ECU's current values.
                TuneLoadPlan edits = TuneLoadPlan.create(ini, Map.of(0, before), Map.of(0, after), List.of());
                desired = edits.select(Set.copyOf(edits.changes()), desired);
                warnings.addAll(edits.warnings());
            }
        }
        return TuneLoadPlan.create(ini, base, desired, warnings);
    }

    public void reviewPendingRemoteTune(CalibrationDialogWidget right, AtomicReference<String> currentKey) {
        BinaryProtocol bp = uiContext.getBinaryProtocol();
        IniFileModel ini = uiContext.iniFileState.getIniFileModel();
        if (!hasPendingRemoteTune() || pendingRemoteReview != null || remoteResendInProgress || bp == null || bp.isClosed()
                || bp.getControllerConfiguration() == null || ini == null) {
            return;
        }
        ConfigurationImage ram = bp.getControllerConfiguration().clone();
        if (burnInProgress || loadInProgress || !sameImage(ram, sessionImage.get())) {
            errorHandler.accept("Finish your current tune edits before reviewing changes from the previous connection.");
            return;
        }
        TuneLoadPlan plan;
        try {
            plan = pendingRemotePlan(pendingRemoteTunes, ini, ram);
        } catch (RuntimeException e) {
            errorHandler.accept("Couldn’t compare the pending tune with the connected ECU: " + e.getMessage());
            return;
        }
        if (plan.changes().isEmpty() && plan.warnings().isEmpty()) {
            clearPendingRemoteTune();
            return;
        }
        long connection = connectionGeneration;
        long edit = editGeneration;
        CompletableFuture<TuneReviewDialog.Decision> review = new CompletableFuture<>();
        pendingRemoteReview = review;
        review.thenAccept(decision -> SwingUtilities.invokeLater(() -> {
            pendingRemoteReview = null;
            pendingResendEnabled = null;
            if (decision == null) {
                return;
            }
            if (!uiContext.isRemoteTuningAllowed()) {
                errorHandler.accept("Tuning access is required to re-send changes. You can review them again once access is restored.");
                return;
            }
            remoteResendInProgress = true;
            uiContext.setTuneReviewInProgress(true);
            submit.accept(() -> {
                try {
                    requireCurrentReview(bp, ini, connection, edit);
                    Map<Integer, ConfigurationImage> applied = applyReviewedTuneToRam(bp, plan, decision.selected,
                        Map.of(0, ram), () -> requireCurrentReview(bp, ini, connection, edit));
                    if (!sameImage(ram, applied.get(0))) {
                        unburnedWriteOn = bp;
                    }
                    SwingUtilities.invokeLater(() -> {
                        remoteResendInProgress = false;
                        uiContext.setTuneReviewInProgress(false);
                        if (sameLiveConnection(bp, connection) && editGeneration == edit) {
                            publishLoadedPages(right, currentKey, ini, applied);
                            if (decision.selected.size() == plan.changes().size() && plan.warnings().isEmpty()) {
                                clearPendingRemoteTune();
                            }
                        }
                    });
                } catch (RuntimeException ex) {
                    SwingUtilities.invokeLater(() -> {
                        remoteResendInProgress = false;
                        uiContext.setTuneReviewInProgress(false);
                        errorHandler.accept("Couldn’t re-send tune changes: " + ex.getMessage());
                    });
                }
            });
        }));
        TuneReviewDialog.showPendingRemoteTune(plan, reviewHost, review, setEnabled -> {
            pendingResendEnabled = setEnabled;
            setEnabled.accept(uiContext.isRemoteTuningAllowed());
        });
    }

    private void clearPendingRemoteTune() {
        pendingRemoteTunes.clear();
        uiContext.setRemoteSupportStatus(uiContext.getRemoteSupportStatus());
    }

    /** File menu actions can run before the lazy Tuning tab is attached to the console. */
    public void setDialogOwner(Window owner) {
        dialogOwner = owner;
    }

    private Component getDialogParent() {
        return dialogOwner != null ? dialogOwner : panel;
    }

    /**
     * Must be called on every edit event (from {@code right.setOnConfigChange}).
     * Captures the pre-edit baseline for undo and restarts the debounce + upload timers.
     */
    public void onEdit(ConfigurationImage previousSessionImage) {
        editGeneration++;
        undoBaseline.compareAndSet(null, previousSessionImage);
        // [tag:undo_timeline] the group's newest edit decides its place in the shared order
        pendingStamp = uiContext.undoTimeline.edited();
        undoCommitTimer.restart();
        updateUndoButtons();
        // [tag:ram_write_mode] in Manual, the edit waits for Write to ECU
        if (!loadInProgress && !manualWrite) {
            scheduleUpload();
        }
        refreshState();
        autosaveSoon();
    }

    /** [tag:grouped_tune_edit] Edits of this group join {@link #groupedStep} while it is the newest undo step. */
    private Object groupedStepOwner;
    private TuneSnapshot groupedStep;

    private boolean currentGroupedStep() {
        return groupedStep != null && undoStack.peek() == groupedStep && undoBaseline.get() == null;
    }

    /**
     * An edit of a group whose step is still the newest undo step joins that step: no new undo step, sent to the
     * ECU like any edit.
     * @return false when the edit needs a step of its own
     */
    public boolean joinGroupedStep(Object group) {
        if (group == null || group != groupedStepOwner || !currentGroupedStep()) {
            return false;
        }
        // A new edit, as any other: what was undone before it cannot be redone on top of it, and [tag:undo_timeline]
        // the step takes the place of the newest change.
        redoStack.clear();
        undoStack.pop();
        groupedStep = new TuneSnapshot(groupedStep.main, groupedStep.secondary, uiContext.undoTimeline.edited());
        undoStack.push(groupedStep);
        updateUndoButtons();
        editGeneration++;
        if (!loadInProgress && !manualWrite) {
            scheduleUpload();
        }
        refreshState();
        return true;
    }

    /** The undo step just made is the one later edits of this group join; null ends grouping. */
    public void startGroupedStep(Object group) {
        groupedStepOwner = group;
        groupedStep = group == null ? null : undoStack.peek();
    }

    /**
     * Returns true when a debounce window is open (i.e., the user is mid-edit).
     * Call {@link #flushBeforeNavigate()} before loading a new section.
     */
    /**
     * [tag:setting_entry_accept] A value still being typed in a setting field is accepted, as Enter would,
     * before an action that uses the tune without taking focus from the field (a menu, the exit prompt).
     */
    public void acceptTypedSetting() {
        CalibrationFieldFactory.acceptTyping(focusOwner.get());
    }

    public boolean isUndoTimerRunning() {
        return undoCommitTimer.isRunning();
    }

    /**
     * Flushes any pending debounce window to the undo stack.
     * Must be called before navigating to a different section so that the
     * in-progress edit becomes its own undo point.
     */
    public void flushBeforeNavigate() {
        undoCommitTimer.stop();
        ConfigurationImage baseline = undoBaseline.getAndSet(null);
        if (baseline != null) {
            undoStack.push(new TuneSnapshot(baseline, workingSecondary(), pendingStamp));
            if (undoStack.size() > MAX_UNDO) undoStack.removeLast();
            redoStack.clear();
            updateUndoButtons();
        }
    }

    /**
     * Must be called when the ECU disconnects so stale state is dropped.
     * [tag:offline_tune] Preserves baselineImage so discard still works in offline mode.
     */
    public void onDisconnect() {
        // [tag:tune_autosave] the changes not burned yet now live only here
        autosaveNow();
        connectionGeneration++;
        retryReconnectReview = null;
        closeReconnectReview();
        updateLoadControls();
        if (pendingRemoteReview != null) {
            pendingRemoteReview.complete(null);
        }
        clearEditHistory();
        // Disable burn button when ECU disconnects
        burnButton.setEnabled(false);
        discardButton.setEnabled(!burnInProgress && baselineImage != null);
        loadTuneAction.setEnabled(!firmwareUpdateInProgress && !burnInProgress && !loadInProgress && !saveInProgress);
        refreshState();
        // [tag:ram_write_mode] no ECU RAM to compare with
        onRamChanged.run();
    }
}
