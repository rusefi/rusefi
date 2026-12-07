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
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Characterization of the refresh defect: unchanged hardware notifications currently clear/reload
// the list. The corrective change should keep this stimulus and update the bad-behavior expectations.
class TuneManagementTabTest {
    private static final String MANIFEST_URL = "http://example.test/tunes/";
    private static final AvailableHardware NO_HARDWARE =
        new AvailableHardware(Collections.emptyList(), false, false, false);

    @Test
    void repeatedHardwareUpdatesClearAndSupersedeTuneLoads() throws Exception {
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

            runOnEdt(() -> tab.onHardwareUpdated(NO_HARDWARE));
            Download second = downloader.take();
            assertEquals(1, rowCount(table), "refresh immediately clears the displayed tune");

            runOnEdt(() -> tab.onHardwareUpdated(NO_HARDWARE));
            assertFalse(second.shouldContinue.getAsBoolean(),
                "an unchanged in-flight hardware notification supersedes the current load");
            second.completeEvenIfSuperseded();
            Download third = downloader.take();
            flushEdt();
            assertEquals(1, rowCount(table), "the superseded callback must not repopulate the list");
            assertSame(NO_HARDWARE, third.hardware);

            runOnEdt(() -> tab.onHardwareUpdated(changedHardware));
            assertFalse(third.shouldContinue.getAsBoolean(),
                "a changed hardware snapshot supersedes the previous selection");
            third.completeEvenIfSuperseded();
            Download fourth = downloader.take();
            flushEdt();
            assertEquals(1, rowCount(table), "the previous hardware's callback must not repopulate the list");
            assertSame(changedHardware, fourth.hardware,
                "the newest hardware snapshot is used for the tune selection");
            fourth.complete();
            flushEdt();
            assertEquals("4", valueAt(table, 1, 0),
                "a late callback from the superseded load must not replace the latest list");

            runOnEdt(() -> tab.onHardwareUpdated(changedHardware));
            Download fifth = downloader.take();
            assertEquals(1, rowCount(table), "an unchanged update after completion also clears the list");
            fifth.complete();
            flushEdt();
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

        @Override
        public void download(String baseUrl, Optional<TuneManifestExtension> extension,
                             AvailableHardware hardware, BooleanSupplier shouldContinue,
                             TuneManifestHelper.Callback callback) throws IOException {
            Download download = new Download(downloadCount.incrementAndGet(), extension, hardware,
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
                if (download.forceCallback || shouldContinue.getAsBoolean()) {
                    callback.onDownloaded(Collections.singletonList(new TuneModel(
                        "test", "https://example.test/tune.msq", 1, String.valueOf(download.id), "Tune")));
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
        private final AvailableHardware hardware;
        private final BooleanSupplier shouldContinue;
        private final CountDownLatch release = new CountDownLatch(1);
        private final CountDownLatch finished = new CountDownLatch(1);
        private volatile boolean forceCallback;

        private Download(int id, Optional<TuneManifestExtension> extension, AvailableHardware hardware,
                         BooleanSupplier shouldContinue) {
            this.id = id;
            this.extension = extension;
            this.hardware = hardware;
            this.shouldContinue = shouldContinue;
        }

        private void complete() throws InterruptedException {
            release.countDown();
            assertTrue(finished.await(10, TimeUnit.SECONDS), "controlled tune download did not finish");
        }

        private void completeEvenIfSuperseded() throws InterruptedException {
            forceCallback = true;
            complete();
        }
    }
}
