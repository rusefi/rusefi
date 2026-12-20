package com.rusefi.ui.console;

import com.devexperts.logging.FileLogger;
import com.devexperts.logging.Logging;
import com.opensr5.ini.IniFileModel;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import com.rusefi.sensor_logs.LoggingProfile;
import com.rusefi.sensor_logs.LoggingProfiles;
import com.rusefi.tune.xml.Msq;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.logview.LoggingProfilesEditor;
import com.rusefi.util.TuneSnapshot;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static com.devexperts.logging.Logging.getLogging;

/** Owns the logging menu and recorder lifecycle. Menu/lifecycle methods run on the Swing event thread. */
final class BinaryLoggingMenu {
    private static final Logging log = getLogging(BinaryLoggingMenu.class);
    /** Notices are a headline, a newline, and a hint on what to do about it. */
    static final String TUNE_NOT_READ_NOTICE = "Logging without the tune — the ECU didn't send it in time.\n"
            + "Stop and start logging again to include it.";
    static final String SKIP_TUNE = "Skip Tune and Start";
    /** How long Start waits for the tune; a healthy link reads it in a second or two. */
    static final int TUNE_READ_TIMEOUT_SECONDS = 15;
    static final String NOT_STARTED_DISCONNECTED_NOTICE = "Logging not started — the ECU disconnected.\n"
            + "Reconnect, then start logging again.";

    static String tuneFileNotSavedNotice(File folder) {
        return "Logging without the tune — the .msq file couldn't be saved.\n"
                + "Check that " + folder.getAbsolutePath() + " is writable and the disk has free space.";
    }
    private static final KeyStroke TOGGLE_LOGGING = KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK);
    /** Path of the last recording, kept in the console config so View Last Log works after a restart. */
    static final String LAST_LOG = "last_log";
    /** Whether the status strips show the Start Data Logging / Stop Logging button; on unless turned off. */
    static final String SHOW_RECORD_BUTTON = "show_record_button";
    /** Child node holding the logging profiles and the one recordings use. */
    static final String PROFILES = "profiles";
    private final UIContext uiContext;
    private final Node settings;
    private final Component parent;
    private final JMenu menu;
    private final JMenuItem startItem;
    private final JMenuItem startAsItem;
    private final JMenuItem stopItem;
    private final JCheckBoxMenuItem saveTuneItem;
    private final JMenu profileMenu;
    private final LoggingProfiles profiles;
    private final JMenuItem viewLastItem;
    private final JCheckBoxMenuItem showRecordButtonItem;
    private SwingWorker<byte[], Void> startWorker;
    /** The file and link of the pending start, for skipping its tune read. */
    private File pendingFile;
    private BinaryProtocol pendingProtocol;
    private File lastLog;
    private Consumer<File> viewLogAction;
    private final List<BiConsumer<File, Double>> recordingStoppedListeners = new ArrayList<>();
    private final List<Runnable> stateListeners = new ArrayList<>();
    /** When the current recording started, for the elapsed time shown while recording. */
    private long recordingSince;
    private File logsFolder = new File(FileLogger.DIR);
    private TuneSaver tuneSaver;
    private final List<Consumer<String>> noticeListeners = new ArrayList<>();

    /**
     * @param settings       where the last recording's path is kept; saved with the console config on exit
     * @param profilesFolder where the user's own logging profiles are kept, or null to not keep them
     */
    BinaryLoggingMenu(UIContext uiContext, Component parent, Icon startIcon, Icon stopIcon, Icon viewIcon,
                      Node settings, File profilesFolder) {
        this.uiContext = uiContext;
        this.parent = parent;
        this.settings = settings;
        tuneSaver = (protocol, logFile, cancelled) -> readAndSaveTune(uiContext, protocol, logFile, cancelled);
        String lastPath = settings.getProperty(LAST_LOG, null);
        lastLog = lastPath == null || lastPath.isEmpty() ? null : new File(lastPath);
        profiles = new LoggingProfiles(settings.getChild(PROFILES), profilesFolder);
        // e.g. a profile saved from the Log Viewer appears in the menu and beside the record button
        profiles.addListener(this::refresh);
        menu = new JMenu("Logging");
        menu.setMnemonic(KeyEvent.VK_B);

        startItem = new JMenuItem("Start");
        startItem.setIcon(startIcon);
        startItem.addActionListener(e -> {
            if (isStarting()) {
                skipTune();
            } else {
                startNow();
            }
        });
        menu.add(startItem);

        startAsItem = new JMenuItem("Start As…");
        startAsItem.setToolTipText("Choose the data log's file, then record");
        startAsItem.addActionListener(e -> chooseAndStart());
        menu.add(startAsItem);

        stopItem = new JMenuItem("Stop");
        stopItem.setIcon(stopIcon);
        stopItem.setToolTipText("Stop logging or cancel a pending start (Ctrl+S)");
        stopItem.addActionListener(e -> {
            stop();
            refresh();
        });
        menu.add(stopItem);
        menu.addSeparator();
        profileMenu = new JMenu();
        profileMenu.setToolTipText("Which signals the data log records");
        menu.add(profileMenu);
        saveTuneItem = new JCheckBoxMenuItem("Save tune", true);
        saveTuneItem.setToolTipText("Embed the starting tune in each data log and save a dated MSQ beside it");
        menu.add(saveTuneItem);
        menu.addSeparator();
        viewLastItem = new JMenuItem("View Last Log");
        viewLastItem.setIcon(viewIcon);
        viewLastItem.setToolTipText("Open the log recorded last in the Log Viewer tab");
        viewLastItem.addActionListener(e -> {
            if (viewLogAction != null && lastLog != null) {
                viewLogAction.accept(lastLog);
            }
        });
        menu.add(viewLastItem);
        menu.addSeparator();
        showRecordButtonItem = new JCheckBoxMenuItem("Show Data Logging Button",
                settings.getBoolProperty(SHOW_RECORD_BUTTON, true));
        showRecordButtonItem.setToolTipText("Show the Start Data Logging / Stop Logging button in the status bar at the bottom");
        showRecordButtonItem.addActionListener(e -> {
            settings.setBoolProperty(SHOW_RECORD_BUTTON, showRecordButtonItem.isSelected());
            refresh();
        });
        menu.add(showRecordButtonItem);

        refresh();
    }

    /** Told the file and duration (seconds, NaN if unknown) of each recording that stops. */
    void addRecordingStoppedListener(BiConsumer<File, Double> listener) {
        recordingStoppedListeners.add(listener);
    }

    /** Called whenever starting, recording or the connection changes what the menu offers. */
    void addStateListener(Runnable listener) {
        stateListeners.add(listener);
    }

    /** What View Last Log does with the recorded file, e.g. open it in the Log Viewer tab. */
    void setViewLogAction(Consumer<File> viewLogAction) {
        this.viewLogAction = viewLogAction;
        refresh();
    }

    File lastLog() {
        return lastLog;
    }

    JMenuItem viewLastItem() {
        return viewLastItem;
    }

    JMenuItem startItem() {
        return startItem;
    }

    JMenuItem startAsItem() {
        return startAsItem;
    }

    JMenuItem stopItem() {
        return stopItem;
    }

    JCheckBoxMenuItem showRecordButtonItem() {
        return showRecordButtonItem;
    }

    boolean isRecordButtonShown() {
        return showRecordButtonItem.isSelected();
    }

    boolean isRecording() {
        return uiContext.sensorLogger.isLogging();
    }

    /** Reading and saving the tune before the recording starts. */
    boolean isStarting() {
        return startWorker != null;
    }

    /** Whether Start (or, while the tune is read, Skip Tune and Start) is available. */
    boolean canStart() {
        return startItem.isEnabled();
    }

    /** Milliseconds since the current recording started. */
    long recordingMillis() {
        return isRecording() ? System.currentTimeMillis() - recordingSince : 0;
    }

    /**
     * The logging button and Ctrl+S: starts recording, stops the recording, or while the tune is still being read,
     * skips it and records at once.
     */
    void toggle() {
        if (isRecording()) {
            stop();
            refresh();
        } else if (isStarting()) {
            skipTune();
        } else if (canStart()) {
            startNow();
        }
    }

    /** Gives up on the tune being read and records at once without it. */
    void skipTune() {
        SwingWorker<byte[], Void> pending = startWorker;
        if (pending == null) {
            return;
        }
        File file = pendingFile;
        BinaryProtocol protocol = pendingProtocol;
        startWorker = null;
        // interrupting the worker abandons the tune read, freeing the link for the recording
        pending.cancel(true);
        if (isLinkUp(protocol)) {
            start(file, null);
        } else {
            notice(NOT_STARTED_DISCONNECTED_NOTICE);
            refresh();
        }
    }

    /** Opens a log in the Log Viewer, e.g. from the notification after a recording stops. */
    void view(File file) {
        if (viewLogAction != null) {
            viewLogAction.accept(file);
        }
    }

    JMenu getMenu() {
        return menu;
    }

    void refresh() {
        boolean isLogging = uiContext.sensorLogger.isLogging();
        boolean isConnected = ConnectionStatusLogic.INSTANCE.getValue() == ConnectionStatusValue.CONNECTED;
        boolean isStarting = startWorker != null;
        // while the tune is read, Start becomes Skip Tune and Start; Stop cancels the whole start
        startItem.setText(isStarting ? SKIP_TUNE : "Start");
        startItem.setToolTipText(isStarting
                ? "Stop waiting for the tune and record the data log without it (Ctrl+S)"
                : "Record a data log into " + logsFolder().getPath() + " (Ctrl+S)");
        startItem.setEnabled(isStarting || (isConnected && !isLogging));
        startAsItem.setEnabled(isConnected && !isLogging && !isStarting);
        stopItem.setEnabled(isLogging || isStarting);
        // Only one item owns the accelerator at a time; like the logging button, Ctrl+S skips a pending tune read.
        startItem.setAccelerator(isLogging ? null : TOGGLE_LOGGING);
        stopItem.setAccelerator(isLogging ? TOGGLE_LOGGING : null);
        saveTuneItem.setEnabled(!isLogging && !isStarting);
        profileMenu.setText("Profile: " + profiles.selected().getName());
        profileMenu.setEnabled(!isLogging && !isStarting);
        profileMenu.removeAll();
        for (JMenuItem item : profileItems()) {
            profileMenu.add(item);
        }
        profileMenu.addSeparator();
        profileMenu.add(editProfilesItem());
        // a log still being written is not complete yet
        viewLastItem.setEnabled(viewLogAction != null && lastLog != null && lastLog.isFile()
                && !isLogging && !isStarting);
        for (Runnable listener : stateListeners) {
            listener.run();
        }
    }

    LoggingProfiles profiles() {
        return profiles;
    }

    /** Chooses the profile the next recording uses; ignored while recording, whose file is already laid out. */
    void selectProfile(String id) {
        if (!isRecording() && !isStarting()) {
            // tells the listeners, refresh() among them
            profiles.select(id);
        } else {
            refresh();
        }
    }

    /** One radio item per profile, the selected one checked: for the Logging menu and the status-strip popup. */
    List<JMenuItem> profileItems() {
        List<JMenuItem> items = new ArrayList<>();
        ButtonGroup group = new ButtonGroup();
        boolean locked = isRecording() || isStarting();
        for (LoggingProfile profile : profiles.list()) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(profile.getName(),
                    profile == profiles.selected());
            item.setToolTipText(profile.describe());
            item.setEnabled(!locked);
            item.addActionListener(e -> selectProfile(profile.getId()));
            group.add(item);
            items.add(item);
        }
        return items;
    }

    /** Opens the profile editor; also while recording, which keeps the fields it started with. */
    JMenuItem editProfilesItem() {
        JMenuItem item = new JMenuItem("Edit profiles…");
        item.setToolTipText("Add or remove signals, or make your own profiles");
        item.addActionListener(e -> editProfiles());
        return item;
    }

    static final String OPEN_LOGS_FOLDER = "Open logs folder";

    /** Opens the folder data logs and the console's own text log are saved to, e.g. to attach one to a report. */
    JMenuItem openLogsFolderItem() {
        JMenuItem item = new JMenuItem(OPEN_LOGS_FOLDER);
        item.setToolTipText(logsFolder().getPath());
        item.setEnabled(folderOpener != null
            || Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN));
        item.addActionListener(e -> openLogsFolder());
        return item;
    }

    void openLogsFolder() {
        File folder = logsFolder();
        folder.mkdirs();
        try {
            if (folderOpener != null) {
                folderOpener.accept(folder);
            } else {
                Desktop.getDesktop().open(folder);
            }
        } catch (IOException | RuntimeException failure) {
            JOptionPane.showMessageDialog(parent, "Could not open " + folder.getPath() + ": " + failure.getMessage(),
                OPEN_LOGS_FOLDER, JOptionPane.WARNING_MESSAGE);
        }
    }

    /** The logs folder as a full path, shown in tooltips so users know where recordings go. */
    File logsFolder() {
        return logsFolder.getAbsoluteFile();
    }

    interface FolderOpener {
        void accept(File folder) throws IOException;
    }

    /** Replaces the file manager in tests; null for the system one. */
    private FolderOpener folderOpener;

    void setFolderOpenerForTests(FolderOpener opener) {
        folderOpener = opener;
    }

    void editProfiles() {
        IniFileModel ini = uiContext.iniFileState == null ? null : uiContext.iniFileState.getIniFileModel();
        LoggingProfilesEditor.showDialog(parent, profiles, ini, null, uiContext);
    }

    JMenu profileMenu() {
        return profileMenu;
    }

    /** The file a quick start records into: the rusEFI logs folder, named by date and time. */
    File defaultFile() {
        return new File(logsFolder, "rusEFI_" + FileLogger.getDate() + ".mlg").getAbsoluteFile();
    }

    void setLogsFolderForTests(File folder) {
        logsFolder = folder;
    }

    JCheckBoxMenuItem saveTuneItem() {
        return saveTuneItem;
    }

    void setTuneSaverForTests(TuneSaver tuneSaver) {
        this.tuneSaver = tuneSaver;
    }

    /** Told short, non-modal messages about a recording, e.g. that it started without the tune. */
    void addNoticeListener(Consumer<String> listener) {
        noticeListeners.add(listener);
    }

    private void notice(String message) {
        for (Consumer<String> listener : noticeListeners) {
            listener.accept(message);
        }
    }

    /**
     * Whether the link the tune was read over is still live. The stream check catches a link that has
     * already closed before the connection status has caught up.
     */
    private boolean isLinkUp(BinaryProtocol protocol) {
        return uiContext.getBinaryProtocol() == protocol
                && ConnectionStatusLogic.INSTANCE.getValue() == ConnectionStatusValue.CONNECTED
                && (protocol == null || !protocol.isClosed());
    }

    private static Throwable rootCause(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        return cause;
    }

    private static boolean causedBy(Throwable failure, Class<? extends Throwable> type) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }

    /** The tune was read from the ECU but its dated MSQ could not be written next to the log. */
    static final class TuneFileNotSaved extends IOException {
        TuneFileNotSaved(Throwable cause) {
            super("Could not save the tune file", cause);
        }
    }

    /** Reads the ECU's tune and saves a dated MSQ beside the log; returns its bytes. Runs off the event thread. */
    interface TuneSaver {
        byte[] save(BinaryProtocol protocol, File logFile, BooleanSupplier cancelled) throws Exception;
    }

    private static byte[] readAndSaveTune(UIContext uiContext, BinaryProtocol protocol, File logFile,
                                          BooleanSupplier cancelled) throws Exception {
        IniFileModel ini = protocol == null ? null : protocol.getIniFileNullable();
        if (ini == null) {
            throw new IllegalStateException("No ECU tune is available");
        }
        Msq tune = TuneSnapshot.read(uiContext.getLinkManager(), protocol, ini, TUNE_READ_TIMEOUT_SECONDS);
        if (cancelled.getAsBoolean()) {
            return null;
        }
        try {
            Path saved = TuneSnapshot.save(logFile.getAbsoluteFile().getParentFile().toPath(), tune, LocalDate.now());
            return Files.readAllBytes(saved);
        } catch (IOException failure) {
            throw new TuneFileNotSaved(failure);
        }
    }

    /** Records into {@link #defaultFile()} without asking. */
    void startNow() {
        logsFolder.mkdirs();
        startFile(defaultFile());
    }

    private void chooseAndStart() {
        logsFolder.mkdirs();
        JFileChooser chooser = new JFileChooser(logsFolder);
        chooser.setDialogTitle("Save data Log");
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        chooser.setFileFilter(new FileNameExtensionFilter("Binary log files (.mlg)", "mlg"));
        chooser.setSelectedFile(defaultFile());
        if (chooser.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return;
        }

        File file = ensureMlgExtension(chooser.getSelectedFile());
        if (file.exists() && JOptionPane.showConfirmDialog(parent,
                file.getName() + " already exists. Replace it?",
                "Replace Binary Log",
                JOptionPane.YES_NO_OPTION,
                JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) {
            return;
        }
        startFile(file);
    }

    /**
     * Saves the tune first when Save tune is checked, then records into {@code file}. A tune that cannot be read
     * or saved in time does not stop the recording: it starts without the tune and a notice says so. Meanwhile
     * the logging button reads "Reading tune…" and clicking it records at once without the tune.
     */
    private void startFile(File file) {
        if (!saveTuneItem.isSelected()) {
            start(file, null);
            return;
        }

        BinaryProtocol protocol = uiContext.getBinaryProtocol();
        pendingFile = file;
        pendingProtocol = protocol;
        startWorker = new SwingWorker<byte[], Void>() {
            @Override
            protected byte[] doInBackground() throws Exception {
                return tuneSaver.save(protocol, file, this::isCancelled);
            }

            @Override
            protected void done() {
                if (startWorker != this) {
                    return;
                }
                startWorker = null;
                byte[] tune = null;
                String withoutTune = null;
                try {
                    tune = get();
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    refresh();
                    return;
                } catch (ExecutionException failure) {
                    Throwable cause = rootCause(failure);
                    log.error("Could not save the tune before logging: " + cause, cause);
                    withoutTune = causedBy(failure, TuneFileNotSaved.class)
                            ? tuneFileNotSavedNotice(file.getAbsoluteFile().getParentFile())
                            : TUNE_NOT_READ_NOTICE;
                }
                if (isLinkUp(protocol)) {
                    start(file, tune);
                    if (withoutTune != null && isRecording()) {
                        notice(withoutTune);
                    }
                } else {
                    // nothing to record: the ECU went away while its tune was being read
                    notice(NOT_STARTED_DISCONNECTED_NOTICE);
                }
                refresh();
            }
        };
        startWorker.execute();
        refresh();
    }

    void stop() {
        SwingWorker<byte[], Void> pending = startWorker;
        startWorker = null;
        if (pending != null) {
            // interrupting the worker abandons the tune read, freeing the link
            pending.cancel(true);
        }
        boolean wasLogging = uiContext.sensorLogger.isLogging();
        uiContext.sensorLogger.stop();
        if (wasLogging && lastLog != null) {
            double seconds = uiContext.sensorLogger.getLastRecordingSeconds();
            for (BiConsumer<File, Double> listener : recordingStoppedListeners) {
                listener.accept(lastLog, seconds);
            }
        }
    }

    void start(File file, byte[] tune) {
        if (uiContext.sensorLogger.start(file, tune, profiles.selected())) {
            lastLog = file;
            recordingSince = System.currentTimeMillis();
            settings.setProperty(LAST_LOG, file.getAbsolutePath());
        } else {
            JOptionPane.showMessageDialog(parent,
                    "No supported output channels are available for binary logging.",
                    "Logging",
                    JOptionPane.WARNING_MESSAGE);
        }
        refresh();
    }

    static File ensureMlgExtension(File file) {
        return file.getName().toLowerCase(Locale.ROOT).endsWith(".mlg")
                ? file
                : new File(file.getPath() + ".mlg");
    }
}
