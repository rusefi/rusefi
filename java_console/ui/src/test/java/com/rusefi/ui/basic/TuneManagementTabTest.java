package com.rusefi.ui.basic;

import com.rusefi.AvailableHardware;
import com.rusefi.ConnectivityContext;
import com.rusefi.FakePortScanner;
import com.rusefi.tune_manifest.TuneManifestExtension;
import com.rusefi.tune_manifest.TuneManifestHelper;
import com.rusefi.tune_manifest.TuneModel;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.widgets.StatusPanel;
import org.junit.jupiter.api.Test;

import javax.swing.JTable;
import javax.swing.SwingUtilities;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TuneManagementTabTest {
    private static final String MANIFEST_URL = "http://example.test/tunes/";
    private static final AvailableHardware NO_HARDWARE =
        new AvailableHardware(Collections.emptyList(), false, false, false);

    @Test
    void repeatedHardwareUpdatesPreserveLoadedTunes() throws Exception {
        ControlledDownloader downloader = new ControlledDownloader();
        AvailableHardware changedHardware = new AvailableHardware(
            Collections.singletonList(new com.rusefi.PortResult("COM1", com.rusefi.SerialPortType.Ecu)),
            false, false, false);
        AtomicReference<TuneManagementTab> tabRef = new AtomicReference<>();
        runOnEdt(() -> tabRef.set(createTab(Optional.of(new TuneManifestExtension() {}),
            new FakePortScanner(), downloader)));
        TuneManagementTab tab = tabRef.get();
        JTable table = tab.getTableForUnitTest();
        try {
            runOnEdt(() -> tab.onHardwareUpdated(NO_HARDWARE));
            Download first = downloader.take();
            first.complete();
            flushEdt();
            assertEquals(2, rowCount(table));
            AtomicInteger tableChanges = new AtomicInteger();
            runOnEdt(() -> {
                table.setRowSelectionInterval(1, 1);
                table.getModel().addTableModelListener(event -> tableChanges.incrementAndGet());
            });

            // Same notifications as the characterization test; they must no longer clear/reload.
            runOnEdt(() -> tab.onHardwareUpdated(NO_HARDWARE));
            runOnEdt(() -> tab.onHardwareUpdated(NO_HARDWARE));
            runOnEdt(() -> tab.onHardwareUpdated(changedHardware));
            runOnEdt(() -> tab.onHardwareUpdated(changedHardware));
            flushEdt();
            assertEquals(2, rowCount(table));
            assertEquals("1", valueAt(table, 1, 0));
            assertEquals(1, downloader.downloadCount.get());
            assertEquals(0, tableChanges.get(), "an unchanged selection must not reset the table");
            runOnEdt(() -> assertEquals(1, table.getSelectedRow(), "selection must survive scans"));
        } finally {
            downloader.releaseAll();
        }
    }

    @Test
    void hardwareUpdatesReselectCachedSnapshotWithoutRedownloading() throws Exception {
        ControlledDownloader downloader = new ControlledDownloader(
            java.util.Arrays.asList(model("general"), model("ecu"), model("dfu")));
        AvailableHardware changedHardware = new AvailableHardware(
            Collections.singletonList(new com.rusefi.PortResult("COM1", com.rusefi.SerialPortType.Ecu)),
            false, false, false);
        AtomicReference<TuneManagementTab> tabRef = new AtomicReference<>();
        runOnEdt(() -> tabRef.set(createTab(Optional.of(new HardwareFilteringExtension()),
            new FakePortScanner(), downloader)));
        TuneManagementTab tab = tabRef.get();
        JTable table = tab.getTableForUnitTest();

        try {
            runOnEdt(() -> tab.onHardwareUpdated(NO_HARDWARE));
            Download snapshot = downloader.take();
            runOnEdt(() -> tab.onHardwareUpdated(NO_HARDWARE));
            assertTrue(snapshot.shouldContinue.getAsBoolean(), "unchanged scans must not cancel the load");
            AvailableHardware latestHardware = new AvailableHardware(
                changedHardware.getKnownPorts(), true, false, false);
            runOnEdt(() -> tab.onHardwareUpdated(latestHardware));
            assertTrue(snapshot.shouldContinue.getAsBoolean(),
                "a hardware change while loading must not cancel the shared snapshot");
            snapshot.complete();
            flushEdt();
            assertEquals(4, rowCount(table),
                "the completed snapshot must be selected using the latest hardware");
            assertEquals(1, downloader.downloadCount.get());

            AvailableHardware unrelatedHardware = new AvailableHardware(
                latestHardware.getKnownPorts(), true, false, false, true);
            runOnEdt(() -> tab.onHardwareUpdated(unrelatedHardware));
            flushEdt();
            assertEquals(4, rowCount(table),
                "hardware changes that do not affect tune selection must preserve the list");
            assertEquals(1, downloader.downloadCount.get(),
                "hardware changes must not download the manifest again");

            AvailableHardware noDfuHardware = new AvailableHardware(
                latestHardware.getKnownPorts(), false, false, false);
            runOnEdt(() -> tab.onHardwareUpdated(noDfuHardware));
            flushEdt();
            assertEquals(3, rowCount(table),
                "a material selection change must update the visible tune list locally");
            assertEquals("general", valueAt(table, 1, 0));
            assertEquals("ecu", valueAt(table, 2, 0));
            assertEquals(1, downloader.downloadCount.get());

            runOnEdt(() -> tab.onHardwareUpdated(noDfuHardware));
            flushEdt();
            assertEquals(3, rowCount(table),
                "an unchanged update after completion must preserve the displayed list");
            assertEquals(1, downloader.downloadCount.get());
        } finally {
            downloader.releaseAll();
        }
    }

    @Test
    void initialNoHardwareSelectionRemainsSupported() throws Exception {
        ControlledDownloader downloader = new ControlledDownloader(
            java.util.Arrays.asList(model("general"), model("ecu"), model("dfu")));
        AtomicReference<TuneManagementTab> tabRef = new AtomicReference<>();
        FakePortScanner scanner = new FakePortScanner();
        runOnEdt(() -> tabRef.set(createTab(Optional.of(new HardwareFilteringExtension()),
            scanner, downloader)));

        try {
            runOnEdt(() -> tabRef.get().onHardwareUpdated(NO_HARDWARE));
            Download initial = downloader.take();
            initial.complete();
            flushEdt();
            assertEquals(2, rowCount(tabRef.get().getTableForUnitTest()),
                "the initial no-hardware selection should remain supported");
        } finally {
            downloader.releaseAll();
        }
    }

    @Test
    void staticManifestLoadsOnConstructionAndIgnoresHardwareUpdates() throws Exception {
        ControlledDownloader downloader = new ControlledDownloader();
        AtomicReference<TuneManagementTab> tabRef = new AtomicReference<>();
        FakePortScanner scanner = new FakePortScanner();
        runOnEdt(() -> tabRef.set(createTab(Optional.empty(), scanner, downloader)));

        try {
            Download initial = downloader.take();
            assertFalse(initial.extension.isPresent());
            initial.complete();
            flushEdt();
            assertEquals(2, rowCount(tabRef.get().getTableForUnitTest()));
            runOnEdt(() -> tabRef.get().onHardwareUpdated(NO_HARDWARE));
            assertEquals(2, rowCount(tabRef.get().getTableForUnitTest()),
                "a hardware notification must leave the static manifest's populated list intact");
            assertEquals(1, downloader.downloadCount.get(),
                "static manifests do not reload in response to hardware updates");
        } finally {
            downloader.releaseAll();
        }
    }

    @Test
    void failedSnapshotDoesNotRetryOnEveryScan() throws Exception {
        ControlledDownloader downloader = new ControlledDownloader();
        AtomicReference<TuneManagementTab> tabRef = new AtomicReference<>();
        runOnEdt(() -> tabRef.set(createTab(Optional.of(new TuneManifestExtension() {}),
            new FakePortScanner(), downloader)));
        try {
            runOnEdt(() -> tabRef.get().onHardwareUpdated(NO_HARDWARE));
            Download initial = downloader.take();
            initial.failure = new IOException("Expected snapshot failure");
            initial.complete();
            flushEdt();
            AtomicInteger changes = new AtomicInteger();
            runOnEdt(() -> {
                tabRef.get().getTableForUnitTest().getModel().addTableModelListener(e -> changes.incrementAndGet());
                tabRef.get().onHardwareUpdated(NO_HARDWARE);
                tabRef.get().onHardwareUpdated(new AvailableHardware(Collections.emptyList(), true, false, false));
            });
            assertEquals(1, downloader.downloadCount.get());
            assertEquals(0, changes.get(), "a failed session must not restart on scan notifications");
        } finally {
            downloader.releaseAll();
        }
    }

    @Test
    void equalHardwareIsReselectedAndSelectionErrorsRecover() throws Exception {
        ControlledDownloader downloader = new ControlledDownloader();
        AtomicBoolean failSelection = new AtomicBoolean();
        AtomicBoolean includeTune = new AtomicBoolean(true);
        TuneManifestExtension extension = new TuneManifestExtension() {
            @Override
            public boolean includeTune(TuneModel tune, AvailableHardware hardware) {
                if (failSelection.get()) {
                    throw new IllegalStateException("Expected selection failure");
                }
                return includeTune.get();
            }
        };
        AtomicReference<TuneManagementTab> tabRef = new AtomicReference<>();
        runOnEdt(() -> tabRef.set(createTab(Optional.of(extension), new FakePortScanner(), downloader)));
        TuneManagementTab tab = tabRef.get();
        JTable table = tab.getTableForUnitTest();
        try {
            runOnEdt(() -> tab.onHardwareUpdated(NO_HARDWARE));
            downloader.take().complete();
            flushEdt();
            assertEquals(2, rowCount(table));
            // Port equality does not include calibration contents used by custom selection.
            failSelection.set(true);
            runOnEdt(() -> {
                tab.onHardwareUpdated(NO_HARDWARE);
                assertFalse(SwingUtilities.isDescendingFrom(table, tab.getContent()));
            });
            failSelection.set(false);
            runOnEdt(() -> {
                tab.onHardwareUpdated(NO_HARDWARE);
                assertTrue(SwingUtilities.isDescendingFrom(table, tab.getContent()),
                    "successful selection must restore the table even when rows are unchanged");
            });
            includeTune.set(false);
            runOnEdt(() -> tab.onHardwareUpdated(NO_HARDWARE));
            assertEquals(1, rowCount(table), "equal hardware must still re-evaluate custom selection");
            includeTune.set(true);
            runOnEdt(() -> tab.onHardwareUpdated(NO_HARDWARE));
            assertEquals(2, rowCount(table));
            assertEquals(1, downloader.downloadCount.get());
        } finally {
            downloader.releaseAll();
        }
    }

    @Test
    void failedTuneCannotImportAnOlderCachedFile() throws Exception {
        String baseUrl = MANIFEST_URL + java.util.UUID.randomUUID() + "/";
        TuneModel failed = model("failed");
        failed.setError(true);
        java.nio.file.Path cache = java.nio.file.Paths.get(TuneManifestHelper.getLocalFolder(baseUrl));
        java.nio.file.Path oldTune = cache.resolve(failed.getSaferLocalFileName());
        java.nio.file.Files.write(oldTune, "old cached tune".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        ControlledDownloader downloader = new ControlledDownloader(Collections.singletonList(failed));
        AtomicReference<TuneManagementTab> tabRef = new AtomicReference<>();
        AtomicReference<StatusPanel> statusRef = new AtomicReference<>();
        runOnEdt(() -> {
            StatusPanel status = new StatusPanel(50) {
                @Override
                public void copyLogToClipboard() {
                    // Error assertions must not touch the user's clipboard on desktop runs.
                }
            };
            statusRef.set(status);
            tabRef.set(new TuneManagementTab(new ConnectivityContext(new FakePortScanner()), new UIContext(),
                new SingleAsyncJobExecutor(job -> null), status, () -> {},
                Optional.of(new TuneManifestExtension() {}), baseUrl, downloader));
        });
        try {
            runOnEdt(() -> tabRef.get().onHardwareUpdated(NO_HARDWARE));
            downloader.take().complete();
            flushEdt();
            runOnEdt(() -> {
                JTable table = tabRef.get().getTableForUnitTest();
                assertFalse(table.isCellEditable(1, 3), "failed tune rows must not be clickable");
                assertEquals("Failed to Download", table.getValueAt(1, 3));
                // Also exercise the handler guard in case editing began before the failure.
                table.setRowSelectionInterval(1, 1);
                javax.swing.JButton button = (javax.swing.JButton) table.getCellEditor(1, 3)
                    .getTableCellEditorComponent(table, table.getValueAt(1, 3), true, 1, 3);
                button.doClick();
            });
            flushEdt();
            flushEdt();
            runOnEdt(() -> assertTrue(statusRef.get().getLogText().contains("Failed to load " + failed.getUrl()),
                "an existing cached file must not bypass the failed-download guard"));
        } finally {
            downloader.releaseAll();
            java.nio.file.Files.deleteIfExists(oldTune);
            java.nio.file.Files.deleteIfExists(cache);
        }
    }

    private static TuneManagementTab createTab(Optional<TuneManifestExtension> extension,
                                               FakePortScanner scanner,
                                               ControlledDownloader downloader) {
        return new TuneManagementTab(
            new ConnectivityContext(scanner),
            new UIContext(),
            new SingleAsyncJobExecutor(job -> null),
            new StatusPanel(50),
            () -> {},
            extension,
            MANIFEST_URL,
            downloader
        );
    }

    private static void runOnEdt(Runnable action) throws Exception {
        SwingUtilities.invokeAndWait(action);
    }

    private static void flushEdt() throws Exception {
        runOnEdt(() -> {});
    }

    private static int rowCount(JTable table) throws Exception {
        AtomicInteger result = new AtomicInteger();
        runOnEdt(() -> result.set(table.getRowCount()));
        return result.get();
    }

    private static Object valueAt(JTable table, int row, int column) throws Exception {
        AtomicReference<Object> result = new AtomicReference<>();
        runOnEdt(() -> result.set(table.getValueAt(row, column)));
        return result.get();
    }

    private static final class ControlledDownloader implements TuneManagementTab.TuneManifestDownloader {
        private final BlockingQueue<Download> downloads = new ArrayBlockingQueue<>(8);
        private final CopyOnWriteArrayList<Download> allDownloads = new CopyOnWriteArrayList<>();
        private final AtomicInteger downloadCount = new AtomicInteger();
        private final List<TuneModel> snapshotTunes;

        private ControlledDownloader() {
            this(null);
        }

        private ControlledDownloader(List<TuneModel> snapshotTunes) {
            this.snapshotTunes = snapshotTunes;
        }

        @Override
        public void download(String baseUrl, Optional<TuneManifestExtension> extension,
                             AvailableHardware hardware, BooleanSupplier shouldContinue,
                             TuneManifestHelper.Callback callback) throws IOException {
            Download download = new Download(downloadCount.incrementAndGet(), extension,
                shouldContinue);
            allDownloads.add(download);
            if (!downloads.offer(download)) {
                throw new IOException("Unexpected extra tune download");
            }
            try {
                if (!shouldContinue.getAsBoolean()) {
                    return;
                }
                if (!download.release.await(10, TimeUnit.SECONDS)) {
                    throw new IOException("Timed out waiting to release controlled tune download");
                }
                if (download.failure != null) {
                    throw download.failure;
                }
                if (shouldContinue.getAsBoolean()) {
                    if (snapshotTunes != null) {
                        callback.onDownloaded(snapshotTunes);
                    } else {
                        callback.onDownloaded(Collections.singletonList(new TuneModel(
                            "test", "https://example.test/tune.msq", 1, String.valueOf(download.id), "Tune")));
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted controlled tune download", e);
            } finally {
                download.finished.countDown();
            }
        }

        private Download take() throws InterruptedException {
            Download download = downloads.poll(10, TimeUnit.SECONDS);
            assertTrue(download != null, "expected tune download did not start");
            return download;
        }

        private void releaseAll() {
            allDownloads.forEach(download -> download.release.countDown());
        }
    }

    private static final class Download {
        private final int id;
        private final Optional<TuneManifestExtension> extension;
        private final BooleanSupplier shouldContinue;
        private final CountDownLatch release = new CountDownLatch(1);
        private final CountDownLatch finished = new CountDownLatch(1);
        private volatile IOException failure;

        private Download(int id, Optional<TuneManifestExtension> extension, BooleanSupplier shouldContinue) {
            this.id = id;
            this.extension = extension;
            this.shouldContinue = shouldContinue;
        }

        private void complete() throws InterruptedException {
            release.countDown();
            assertTrue(finished.await(10, TimeUnit.SECONDS), "controlled tune download did not finish");
        }

    }

    private static TuneModel model(String mapId) {
        return new TuneModel("test", "https://example.test/" + mapId + ".msq", 1, mapId, mapId);
    }

    private static final class HardwareFilteringExtension implements TuneManifestExtension {
        @Override
        public boolean includeTune(TuneModel tune, AvailableHardware hardware) {
            if ("ecu".equals(tune.getMapId())) {
                return !hardware.getKnownPorts().isEmpty();
            }
            if ("dfu".equals(tune.getMapId())) {
                return hardware.isDfuFound();
            }
            return true;
        }
    }
}
