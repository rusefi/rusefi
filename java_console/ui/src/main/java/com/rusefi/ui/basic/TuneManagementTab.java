package com.rusefi.ui.basic;

import com.devexperts.logging.Logging;
import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.AvailableHardware;
import com.rusefi.ConnectivityContext;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.net.PropertiesHolder;
import com.rusefi.core.ui.AutoupdateUtil;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.LinkManager;
import com.rusefi.maintenance.OfflineTuneLoader;
import com.rusefi.maintenance.jobs.ImportTuneJob;
import com.rusefi.ui.UIContext;
import com.rusefi.tune_manifest.ManifestParseException;
import com.rusefi.tune_manifest.TuneManifestExtension;
import com.rusefi.tune_manifest.TuneManifestHelper;
import com.rusefi.tune_manifest.TuneModel;
import com.rusefi.ui.table.ButtonEditor;
import com.rusefi.ui.table.ButtonRenderer;
import com.rusefi.ui.widgets.tune.TuneFileFolder;
import com.rusefi.ui.widgets.tune.TuneLoadPreparation;
import com.rusefi.ui.widgets.StatusPanel;
import org.jetbrains.annotations.Nullable;
import org.json.simple.parser.ParseException;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableColumn;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static com.devexperts.logging.Logging.getLogging;
import static com.rusefi.tune_manifest.TuneManifestHelper.getLocalFolder;

public class TuneManagementTab {
    private static final Logging log = getLogging(TuneManagementTab.class);

    private static final int MAP_ID_INDEX = 0;
    private static final int SIZE_INDEX = 2;
    private static final int BUTTON_COLUMN = 3;

    private static final String MAIN_CARD = "main";
    private static final String IMPORT_CARD = "import";

    private final JPanel totalContent = new JPanel(new CardLayout());
    private final JPanel mainContent = new JPanel(new BorderLayout());
    private final JLabel status = new JLabel("Downloading tunes...");
    private final MyTableModel tableModel = new MyTableModel();
    private final JTable table = new JTable(tableModel);
    private final JPanel centerPanel = new JPanel(new BorderLayout());
    private JScrollPane tableScroll;
    private final TuneOperationStatusPanel importStatusPanel;
    private final AtomicBoolean awaitingCompletion = new AtomicBoolean(false);
    private final AtomicInteger tuneLoadSequence = new AtomicInteger();
    private final Object tuneLoadLock = new Object();
    private AvailableHardware lastTuneHardware;
    private List<TuneModel> allTunes;
    private boolean tuneSnapshotRequested;
    private boolean tuneSelectionFailed;
    private final UIContext uiContext;
    private final Optional<TuneManifestExtension> manifestExtension;
    private final String tunesManifestUrl;
    private final TuneManifestDownloader tuneManifestDownloader;
    private List<TuneModel> tunes = new ArrayList<>();

    /** [tag:offline_tune] Hands an offline-loaded tune back to the splash so it can open the console on the shared uiContext. */
    private final java.util.function.BiConsumer<IniFileModel, ConfigurationImage> offlineConsoleLauncher;

    public TuneManagementTab(ConnectivityContext connectivityContext,
                             UIContext uiContext,
                             ImportTuneControl importTuneControl,
                             SingleAsyncJobExecutor singleAsyncJobExecutor,
                             StatusPanel statusPanelTuneTab,
                             Runnable showTuneTab,
                             java.util.function.BiConsumer<IniFileModel, ConfigurationImage> offlineConsoleLauncher) {
        this(connectivityContext, uiContext, importTuneControl, singleAsyncJobExecutor, statusPanelTuneTab,
            showTuneTab, offlineConsoleLauncher, true, null, null, null);
    }

    public TuneManagementTab(ConnectivityContext connectivityContext,
                             UIContext uiContext,
                             SingleAsyncJobExecutor singleAsyncJobExecutor,
                             StatusPanel statusPanelTuneTab,
                             Runnable showTuneTab) {
        this(connectivityContext, uiContext, null, singleAsyncJobExecutor, statusPanelTuneTab,
            showTuneTab, null, false, null, null, null);
    }

    /** Test seam for TuneManagementTabTest: control the manifest source without network access. */
    TuneManagementTab(ConnectivityContext connectivityContext,
                      UIContext uiContext,
                      SingleAsyncJobExecutor singleAsyncJobExecutor,
                      StatusPanel statusPanelTuneTab,
                      Runnable showTuneTab,
                      Optional<TuneManifestExtension> manifestExtension,
                      String tunesManifestUrl,
                      TuneManifestDownloader tuneManifestDownloader) {
        this(connectivityContext, uiContext, null, singleAsyncJobExecutor, statusPanelTuneTab,
            showTuneTab, null, false, manifestExtension, tunesManifestUrl, tuneManifestDownloader);
    }

    private TuneManagementTab(ConnectivityContext connectivityContext,
                              UIContext uiContext,
                              @Nullable ImportTuneControl importTuneControl,
                              SingleAsyncJobExecutor singleAsyncJobExecutor,
                              StatusPanel statusPanelTuneTab,
                              Runnable showTuneTab,
                              @Nullable java.util.function.BiConsumer<IniFileModel, ConfigurationImage> offlineConsoleLauncher,
                              boolean showSplashControls,
                              @Nullable Optional<TuneManifestExtension> manifestExtensionForTests,
                              @Nullable String tunesManifestUrlForTests,
                              @Nullable TuneManifestDownloader tuneManifestDownloaderForTests) {
        this.uiContext = uiContext;
        this.offlineConsoleLauncher = offlineConsoleLauncher;
        Optional<TuneManifestExtension> loadedExtension;
        RuntimeException extensionLoadError;
        if (manifestExtensionForTests != null) {
            loadedExtension = manifestExtensionForTests;
            extensionLoadError = null;
        } else {
            try {
                loadedExtension = TuneManifestExtension.load();
                extensionLoadError = null;
            } catch (RuntimeException e) {
                loadedExtension = Optional.empty();
                extensionLoadError = e;
            }
        }
        manifestExtension = loadedExtension;
        tunesManifestUrl = tunesManifestUrlForTests == null ? getTunesManifestUrl() : tunesManifestUrlForTests;
        this.tuneManifestDownloader = tuneManifestDownloaderForTests == null
            ? TuneManagementTab::downloadTunes
            : tuneManifestDownloaderForTests;
        final RuntimeException finalExtensionLoadError = extensionLoadError;

        Component importTuneButton = showSplashControls ? importTuneControl.getContent() : null;
        importStatusPanel = new TuneOperationStatusPanel(statusPanelTuneTab, this::showMainContent);

        if (importTuneControl != null) {
            importTuneControl.setImportErrorHandler(message -> showImportError(message, statusPanelTuneTab, showTuneTab));
        }

        singleAsyncJobExecutor.addOnJobAboutToStartListener(() -> {
            if (singleAsyncJobExecutor.getJobInProgress().filter(ImportTuneJob.class::isInstance).isPresent()) {
                awaitingCompletion.set(true);
                SwingUtilities.invokeLater(() -> {
                    showTuneTab.run();
                    showImportProgress();
                });
            }
        });

        singleAsyncJobExecutor.addOnJobInProgressFinishedListener(() -> {
            if (!awaitingCompletion.compareAndSet(true, false)) {
                return;
            }
            SwingUtilities.invokeLater(() -> {
                showTuneTab.run();
                showImportResult(statusPanelTuneTab.isInErrorState());
            });
        });

        if (tunesManifestUrl != null) {
            mainContent.add(status, BorderLayout.NORTH);

            tableScroll = new JScrollPane(table, JScrollPane.VERTICAL_SCROLLBAR_ALWAYS, JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED) {
                @Override
                public Dimension getPreferredSize() {
                    return new Dimension(400, 200);
                }
            };

            centerPanel.add(tableScroll, BorderLayout.CENTER);

            if (finalExtensionLoadError == null) {
                if (!manifestExtension.isPresent()) {
                    loadTunes(tunesManifestUrl, connectivityContext.getCurrentHardware());
                }
            } else {
                log.error("Failed to load tune manifest extension", finalExtensionLoadError);
                SwingUtilities.invokeLater(() -> showManifestError(finalExtensionLoadError, null));
            }
        }
        table.getColumnModel().getColumn(MAP_ID_INDEX).setPreferredWidth(50);
        table.getColumnModel().getColumn(1).setPreferredWidth(450);
        table.getColumnModel().getColumn(SIZE_INDEX).setPreferredWidth(40);

        TableColumn buttonColumn = table.getColumnModel().getColumn(BUTTON_COLUMN);
        buttonColumn.setPreferredWidth(100);

        buttonColumn.setCellRenderer(new ButtonRenderer());
        buttonColumn.setCellEditor(new ButtonEditor(new JButton(), "Import", table, new ButtonEditor.Clicked() {
            @Override
            public void clicked(int row) {
                if (row < 0 || row >= tunes.size()) {
                    return;
                }
                TuneModel model = tunes.get(row);
                String localFolderForSpecificUrl = getLocalFolder(tunesManifestUrl);
                String tuneFileName = localFolderForSpecificUrl + model.getSaferLocalFileName();
                if (model.isError() || !new File(tuneFileName).exists()) {
                    showImportError("Failed to load " + model.getUrl(), statusPanelTuneTab, showTuneTab);
                } else if (!singleAsyncJobExecutor.isNotInProgress()) {
                    showImportError("Another job is already running, please wait.", statusPanelTuneTab, showTuneTab);
                } else if (uiContext.isTuneReviewInProgress() || uiContext.isOfflineMode()) {
                    showImportError("Finish the current tune review or reconnect before importing to an ECU.",
                        statusPanelTuneTab, showTuneTab);
                } else {
                    BinaryProtocol liveBp = uiContext.getBinaryProtocol();
                    LinkManager lm = uiContext.getLinkManager();
                    if (liveBp != null && lm != null) {
                        log.info("Let's load " + tuneFileName + " via live connection");
                        ImportTuneJob.importTuneIntoDeviceViaLiveConnection(
                            liveBp, lm, status, connectivityContext, tuneFileName, singleAsyncJobExecutor,
                            message -> showImportError(message, statusPanelTuneTab, showTuneTab));
                    } else if (lm.isActive()) {
                        log.info("Let's load " + tuneFileName + " via LM");
                        ImportTuneJob.importTuneIntoDeviceViaLiveConnection(
                            lm, status, connectivityContext, tuneFileName, singleAsyncJobExecutor,
                            message -> showImportError(message, statusPanelTuneTab, showTuneTab));
                    } else {
                        showImportError("Device is not connected", statusPanelTuneTab, showTuneTab);
                    }
                }
            }
        }));

        if (showSplashControls) {
            JButton loadTuneFileButton = new JButton("Load Tune File");
            loadTuneFileButton.addActionListener(e -> loadTuneFileOffline());
            // A bit bigger so it reads as the primary offline action (#9715).
            loadTuneFileButton.setFont(loadTuneFileButton.getFont().deriveFont(Font.BOLD, 16f));
            loadTuneFileButton.setMargin(new Insets(12, 28, 12, 28));

            // [tag:offline_tune] Explain what this screen does — without it the splash is three silent
            // buttons and no hint that a tune can be edited with no ECU attached (#9730).
            JLabel offlineHint = new JLabel("<html><div style='text-align:center;'>"
                    + "No ECU connected. Load a tune file to view and edit it offline,<br>"
                    + "then connect an ECU to burn your changes.</div></html>");
            Color plain = UIManager.getColor("Console.Overlay.foreground");
            offlineHint.setForeground(plain != null ? plain : Color.DARK_GRAY);

            // [tag:offline_tune] The import pair pushes a tune to a *connected* ECU; on this pre-connection
            // splash it has nothing to talk to (clicking just prints "Not connected?"), so only show it
            // once an ECU is actually connected.
            Runnable updateImportVisibility = () ->
                    importTuneButton.setVisible(com.rusefi.io.ConnectionStatusLogic.INSTANCE.isConnected());
            updateImportVisibility.run();
            com.rusefi.io.ConnectionStatusLogic.INSTANCE.addListener(
                    c -> SwingUtilities.invokeLater(updateImportVisibility));

            JPanel buttonPanel = new JPanel();
            buttonPanel.setLayout(new BoxLayout(buttonPanel, BoxLayout.Y_AXIS));
            buttonPanel.add(centerHorizontally(offlineHint));
            buttonPanel.add(Box.createVerticalStrut(20));
            buttonPanel.add(centerHorizontally(importTuneButton));
            buttonPanel.add(Box.createVerticalStrut(28));
            buttonPanel.add(centerHorizontally(loadTuneFileButton));

            if (tunesManifestUrl != null) {
                // Keep the tune list but cap it at ~80% of the height, with the buttons in the lower 20%,
                // so they aren't pinned to the very bottom edge of the now-maximized splash (#9715).
                JPanel body = new JPanel(new GridBagLayout());
                GridBagConstraints c = new GridBagConstraints();
                c.gridx = 0;
                c.gridy = 0;
                c.weightx = 1;
                c.weighty = 0.8;
                c.fill = GridBagConstraints.BOTH;
                body.add(centerPanel, c);
                c.gridy = 1;
                c.weighty = 0.2;
                c.fill = GridBagConstraints.NONE;
                c.anchor = GridBagConstraints.CENTER;
                body.add(buttonPanel, c);
                mainContent.add(body, BorderLayout.CENTER);
            } else {
                // No tune list available — just center the buttons in the tab (#9715).
                JPanel centered = new JPanel(new GridBagLayout());
                centered.add(buttonPanel, new GridBagConstraints());
                mainContent.add(centered, BorderLayout.CENTER);
            }
        } else if (tunesManifestUrl != null) {
            mainContent.add(centerPanel, BorderLayout.CENTER);
        }

        totalContent.add(mainContent, MAIN_CARD);
        totalContent.add(importStatusPanel.getContent(), IMPORT_CARD);
        showMainContent();
    }

    private static JPanel centerHorizontally(Component c) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
        row.add(c);
        return row;
    }

    private void showImportProgress() {
        importStatusPanel.showProgress("Importing tune...");
        ((CardLayout) totalContent.getLayout()).show(totalContent, IMPORT_CARD);
    }

    private void showImportResult(boolean failed) {
        importStatusPanel.showResult("Tune imported successfully", "Tune import failed", failed);
        ((CardLayout) totalContent.getLayout()).show(totalContent, IMPORT_CARD);
    }

    private void showImportError(String message, StatusPanel statusPanelTuneTab, Runnable showTuneTab) {
        SwingUtilities.invokeLater(() -> {
            showTuneTab.run();
            statusPanelTuneTab.clear();
            statusPanelTuneTab.logLine(message);
            statusPanelTuneTab.error();
            SwingUtilities.invokeLater(() -> showImportResult(true));
        });
    }

    private void showMainContent() {
        ((CardLayout) totalContent.getLayout()).show(totalContent, MAIN_CARD);
    }

    private void loadTunes(String tunesManifestUrl, AvailableHardware hardware) {
        int loadSequence = tuneLoadSequence.incrementAndGet();
        if (manifestExtension.isPresent()) {
            tuneSnapshotRequested = true;
        }
        runOnEdt(() -> {
            if (loadSequence == tuneLoadSequence.get()) {
                if (!manifestExtension.isPresent()) {
                    tunes = new ArrayList<>();
                }
                status.setText("Downloading tunes...");
                showTuneTable();
                tableModel.fireTableDataChanged();
            }
        });

        new Thread(() -> {
            synchronized (tuneLoadLock) {
                if (loadSequence != tuneLoadSequence.get()) {
                    return;
                }
                try {
                    TuneManifestHelper.Callback callback = downloadedTunes -> SwingUtilities.invokeLater(() -> {
                        if (loadSequence == tuneLoadSequence.get()) {
                            if (manifestExtension.isPresent()) {
                                allTunes = downloadedTunes;
                                selectTunesForHardware(lastTuneHardware);
                            } else {
                                displayTunes(downloadedTunes, null);
                            }
                        }
                    });
                    tuneManifestDownloader.download(tunesManifestUrl, manifestExtension, hardware,
                        () -> loadSequence == tuneLoadSequence.get(), callback);
                } catch (IOException | ParseException | RuntimeException e) {
                    if (loadSequence != tuneLoadSequence.get()) {
                        return;
                    }
                    log.error("Failed to download tunes manifest from " + tunesManifestUrl, e);
                    String body = (e instanceof ManifestParseException) ? ((ManifestParseException) e).getBody() : null;
                    SwingUtilities.invokeLater(() -> {
                        if (loadSequence == tuneLoadSequence.get()) {
                            showManifestError(e, body);
                        }
                    });
                }
            }
        }).start();
    }

    private static void runOnEdt(Runnable action) {
        if (SwingUtilities.isEventDispatchThread()) {
            action.run();
        } else {
            SwingUtilities.invokeLater(action);
        }
    }

    private void showTuneTable() {
        centerPanel.removeAll();
        if (tableScroll != null) {
            centerPanel.add(tableScroll, BorderLayout.CENTER);
        }
        AutoupdateUtil.trueLayoutAndRepaint(centerPanel);
    }

    private void displayTunes(List<TuneModel> tunes, String warning) {
        this.tunes = tunes;
        status.setText(warning == null ? tunes.size() + " tunes downloaded!" : warning);
        showTuneTable();
        tableModel.fireTableDataChanged();
    }

    private void showManifestError(Exception e, String body) {
        // Keep the header label short: JLabel's preferred width tracks its full text, and a long
        // error message there would inflate the tab (and the splash frame on the next pack).
        status.setText("Failed to load tunes.");

        String content = (body == null || body.isEmpty()) ? e.toString() : body;
        JTextArea textArea = new JTextArea(content);
        textArea.setEditable(false);
        textArea.setLineWrap(true);
        textArea.setWrapStyleWord(true);
        textArea.setCaretPosition(0);
        JScrollPane errorScroll = new JScrollPane(textArea,
            JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED) {
            @Override
            public Dimension getPreferredSize() {
                return new Dimension(400, 200);
            }
        };
        if (tableScroll != null) {
            centerPanel.remove(tableScroll);
        }
        centerPanel.add(errorScroll, BorderLayout.CENTER);
        AutoupdateUtil.trueLayoutAndRepaint(centerPanel);
    }

    public Component getContent() {
        return totalContent;
    }

    public void onHardwareUpdated(AvailableHardware hardware) {
        if (!manifestExtension.isPresent() || tunesManifestUrl == null) {
            return;
        }
        lastTuneHardware = hardware;
        if (allTunes != null) {
            selectTunesForHardware(hardware);
        } else if (!tuneSnapshotRequested) {
            // A failed snapshot is retried when the tab is reopened, not on every scan.
            loadTunes(tunesManifestUrl, hardware);
        }
    }

    private void selectTunesForHardware(AvailableHardware hardware) {
        try {
            TuneManifestExtension extension = manifestExtension.get();
            String warning = extension.getSelectionWarning(hardware);
            List<TuneModel> selectedTunes = new ArrayList<>();
            for (TuneModel tune : allTunes) {
                if (extension.includeTune(tune, hardware)) {
                    selectedTunes.add(tune);
                }
            }
            if (selectedTunes.equals(tunes) && !tuneSelectionFailed) {
                status.setText(warning == null ? selectedTunes.size() + " tunes downloaded!" : warning);
            } else {
                displayTunes(selectedTunes, warning);
            }
            tuneSelectionFailed = false;
        } catch (RuntimeException e) {
            tuneSelectionFailed = true;
            log.error("Failed to select tunes for available hardware", e);
            showManifestError(e, null);
        }
    }

    JTable getTableForUnitTest() {
        return table;
    }

    private static void downloadTunes(String baseUrl, Optional<TuneManifestExtension> extension,
                                      AvailableHardware hardware, BooleanSupplier shouldContinue,
                                      TuneManifestHelper.Callback callback) throws IOException, ParseException {
        if (extension.isPresent()) {
            TuneManifestHelper.downloadAllTunesForSelectionSnapshot(
                baseUrl, extension.get(), shouldContinue, callback);
        } else {
            TuneManifestHelper.downloadAllTunes(baseUrl, callback);
        }
    }

    @FunctionalInterface
    interface TuneManifestDownloader {
        void download(String baseUrl, Optional<TuneManifestExtension> extension, AvailableHardware hardware,
                      BooleanSupplier shouldContinue, TuneManifestHelper.Callback callback)
            throws IOException, ParseException;
    }

    public static String getTunesManifestUrl() {
        return PropertiesHolder.getProperty("tunes_manifest");
    }

    /** [tag:offline_tune] Lets the user pick an .msq and open the console offline (no ECU connection). */
    private void loadTuneFileOffline() {
        if (offlineConsoleLauncher == null) {
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        chooser.setFileFilter(new FileNameExtensionFilter("Tune files (.msq)", "msq"));
        TuneFileFolder.openIn(chooser);
        if (chooser.showOpenDialog(totalContent) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        TuneFileFolder.remember(chooser.getSelectedFile());

        String path = chooser.getSelectedFile().getAbsolutePath();
        OfflineTuneLoader.Result result = OfflineTuneLoader.loadTuneFromFile(path, totalContent);
        if (result == null) {
            return;
        }
        Map<Integer, ConfigurationImage> pages;
        try {
            pages = new TreeMap<>(TuneLoadPreparation.openOffline(result.msq, result.ini));
        } catch (RuntimeException ex) {
            log.error("Failed to open tune " + path, ex);
            JOptionPane.showMessageDialog(totalContent, "Failed to open tune: " + ex.getMessage(),
                "Open Tune", JOptionPane.ERROR_MESSAGE);
            return;
        }
        ConfigurationImage main = pages.remove(0);
        uiContext.setWorkingSecondaryTunePages(pages);
        uiContext.setTuneFilePath(path);

        // Hand off to the splash, which disposes itself and opens the console on the shared uiContext
        // (keeping the scanner alive so a later ECU connect transitions this console online — no 2nd window).
        SwingUtilities.invokeLater(() -> offlineConsoleLauncher.accept(result.ini, main));
    }

    class MyTableModel extends AbstractTableModel {
        private final String[] columnNames = {"MapID", "Name", "Size", ""};

        public String getColumnName(int column) {
            return columnNames[column];
        }

        @Override
        public int getColumnCount() {
            return columnNames.length;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            if (rowIndex == 0)
                return columnNames[columnIndex];
            TuneModel model = tunes.get(rowIndex - 1);
            if (columnIndex == MAP_ID_INDEX) {
                return model.getMapId();
            }
            if (columnIndex == 1) {
                return model.getFileName();
            }
            if (columnIndex == SIZE_INDEX) {
                return model.getSize();
            }
            if (columnIndex == BUTTON_COLUMN) {
                return model.isError() ? "Failed to Download" : "Load Tune";
            }
            return rowIndex + " " + columnIndex;
        }

        @Override
        public int getRowCount() {
            return tunes.size() + 1 /*extra row for header */;
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            if (row == 0)
                return false;
            return column == BUTTON_COLUMN && !tunes.get(row - 1).isError();
        }

        @Override
        public Class<?> getColumnClass(int column) {
            if (column == BUTTON_COLUMN) {
                return JButton.class;
            }
            return Object.class;
        }

    }
}
