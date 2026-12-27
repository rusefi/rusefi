package com.rusefi;

import com.opensr5.ini.IniLocator;
import com.rusefi.core.io.ConnectedEcuTarget;
import com.rusefi.AvailableHardware;
import com.rusefi.FakePortScanner;
import com.rusefi.io.LinkManager;
import com.rusefi.maintenance.ProgramSelector;
import com.rusefi.maintenance.jobs.AsyncJob;
import com.rusefi.ui.basic.SingleAsyncJobExecutor;
import com.rusefi.ui.basic.SingleAsyncJobExecutor;
import com.rusefi.ui.startup.StartupCard;
import com.rusefi.updater.OpenbltDetectorStrategy.OpenbltInfo;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.when;

/** End-to-end classification boundary for a running ECU whose calibration probe cannot load its INI. */
class NoIniProbeToSelectorTest {
    private static final String PORT = "COM_PROBE_NO_INI";
    private static final String SIGNATURE = "rusEFI master.2026.08.30.test-board.1234567890";

    @Test
    void consoleHandoffRoutesLookupProgressToItsRegisteredVisibleOwner() {
        JRootPane rootPane = new JRootPane();
        AtomicReference<IniLocator.LookupProgress> received = new AtomicReference<>();
        StartupFrame.registerConsoleIniProgressHost(rootPane, received::set);

        IniLocator.LookupProgress transfer = new IniLocator.LookupProgress(
            IniLocator.LookupStage.ECU_IMAGE_DOWNLOAD, 75, 100, 0, 1);
        StartupFrame.publishConsoleIniProgress(rootPane, transfer);
        assertEquals(transfer, received.get());

        IniLocator.LookupProgress complete = IniLocator.LookupProgress.stage(IniLocator.LookupStage.COMPLETE);
        StartupFrame.publishConsoleIniProgress(rootPane, complete);
        assertEquals(complete, received.get());
    }

    @Test
    void consoleRecoveryOwnershipFollowsRenumberedLinkManagerTarget() {
        assertTrue(StartupFrame.ownsCurrentConsoleRecoveryPort("ttyACM1", "ttyACM1"));
        assertFalse(StartupFrame.ownsCurrentConsoleRecoveryPort("ttyACM0", "ttyACM1"),
            "the startup splash port must not retain recovery ownership after LinkManager follows a renumbered ECU");
        assertFalse(StartupFrame.ownsCurrentConsoleRecoveryPort("ttyACM1", null));
    }

    @Test
    void fastAutomaticIniHitCancelsTheDelayedIndicatorWithoutShowingIt() throws Exception {
        AtomicReference<StartupFrame.IniLookupProgressDisplay> display = new AtomicReference<>();
        AtomicReference<JLabel> label = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            JLabel scanStatus = new JLabel("Scanning for ECU…");
            JProgressBar scanProgress = new JProgressBar();
            scanProgress.setIndeterminate(true);
            label.set(scanStatus);
            display.set(new StartupFrame.IniLookupProgressDisplay(
                scanStatus, scanProgress, ignored -> {}, () -> {}, () -> "Scanning for ECU…"));

            display.get().accept(IniLocator.LookupProgress.stage(IniLocator.LookupStage.BUNDLED_INI));
            display.get().accept(IniLocator.LookupProgress.stage(IniLocator.LookupStage.COMPLETE));

            assertEquals("Scanning for ECU…", scanStatus.getText());
            assertFalse(display.get().isTimerRunningForTests());
        });
        assertEquals("Scanning for ECU…", label.get().getText());
    }

    @Test
    void delayedIndicatorFollowsVisibleCardAndPreservesConnectionStatus() throws Exception {
        CountDownLatch rendered = new CountDownLatch(1);
        CountDownLatch rehosted = new CountDownLatch(1);
        AtomicReference<StartupFrame.IniLookupProgressDisplay> display = new AtomicReference<>();
        AtomicReference<JLabel> label = new AtomicReference<>();
        AtomicReference<JProgressBar> bar = new AtomicReference<>();
        AtomicReference<JPanel> progressArea = new AtomicReference<>();
        AtomicReference<JPanel> scanCard = new AtomicReference<>();
        AtomicReference<StartupCard> connectCard = new AtomicReference<>();
        AtomicReference<JComponent> connectionStatusRow = new AtomicReference<>();
        AtomicReference<JPanel> cardsReference = new AtomicReference<>();
        AtomicReference<Boolean> controlsRevealed = new AtomicReference<>(false);
        SwingUtilities.invokeAndWait(() -> {
            JPanel cards = new JPanel(new java.awt.CardLayout());
            JPanel scanning = new JPanel(new java.awt.BorderLayout());
            JPanel startup = new JPanel(new java.awt.BorderLayout());
            JPanel tabsHeader = new JPanel();
            StartupCard card = new StartupCard();
            JPanel statusRow = new JPanel();
            card.addRow(statusRow, 0);
            startup.add(tabsHeader, java.awt.BorderLayout.NORTH);
            startup.add(card, java.awt.BorderLayout.CENTER);
            JPanel area = new JPanel(new java.awt.BorderLayout());
            JLabel scanStatus = new JLabel("Scanning for ECU…");
            JProgressBar scanProgress = new JProgressBar();
            scanProgress.setIndeterminate(true);
            area.add(scanStatus, java.awt.BorderLayout.NORTH);
            area.add(scanProgress, java.awt.BorderLayout.SOUTH);
            scanning.add(area, java.awt.BorderLayout.CENTER);
            cards.add(scanning, "scanning");
            cards.add(startup, "startup");
            ((java.awt.CardLayout) cards.getLayout()).show(cards, "scanning");
            cardsReference.set(cards);
            label.set(scanStatus);
            bar.set(scanProgress);
            progressArea.set(area);
            scanCard.set(scanning);
            connectCard.set(card);
            connectionStatusRow.set(statusRow);
            display.set(new StartupFrame.IniLookupProgressDisplay(scanStatus, scanProgress,
                ignored -> {
                    if (controlsRevealed.get()) {
                        StartupFrame.moveProgressAreaToConnectCard(area, card, statusRow);
                    }
                }, () -> {
                    if (area.getParent() == card) {
                        area.setVisible(false);
                    }
                }, () -> "Connecting to ECU…"));

            display.get().accept(IniLocator.LookupProgress.stage(IniLocator.LookupStage.BUNDLED_INI));
            display.get().accept(new IniLocator.LookupProgress(
                IniLocator.LookupStage.DRIVE_ROOTS, 5, 12, 2, 2));
            assertEquals("Scanning for ECU…", scanStatus.getText(),
                "fast lookups do not replace the scanning status");
            assertTrue(display.get().isTimerRunningForTests());
            Timer watcher = new Timer(20, event -> {
                if (!"Scanning for ECU…".equals(scanStatus.getText())) {
                    ((Timer) event.getSource()).stop();
                    rendered.countDown();
                }
            });
            watcher.start();
        });

        assertTrue(rendered.await(2, TimeUnit.SECONDS));
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(progressArea.get().isVisible());
            assertEquals(scanCard.get(), progressArea.get().getParent(),
                "progress remains in the visible scanning card before controls are revealed");
            assertTrue(scanCard.get().isVisible());
            assertEquals("Searching drive roots… — 5 of 12 completed (2 active)", label.get().getText());
            assertTrue(bar.get().isIndeterminate());

            controlsRevealed.set(true);
            StartupFrame.moveProgressAreaToConnectCard(
                progressArea.get(), connectCard.get(), connectionStatusRow.get());
            ((java.awt.CardLayout) cardsReference.get().getLayout()).show(cardsReference.get(), "startup");
            assertEquals(connectCard.get(), progressArea.get().getParent());
            assertFalse(scanCard.get().isVisible());
            assertTrue(connectCard.get().isVisible());
            assertTrue(progressArea.get().isVisible(),
                "the shared indicator moves into the centered Connect card when it becomes visible");
            assertEquals(connectCard.get().getComponentZOrder(connectionStatusRow.get()) + 1,
                connectCard.get().getComponentZOrder(progressArea.get()),
                "progress sits directly below the live connection status, not above the tab header");

            display.get().accept(IniLocator.LookupProgress.stage(IniLocator.LookupStage.COMPLETE));
            assertEquals("Connecting to ECU…", label.get().getText(),
                "terminal completion restores the current connection status rather than a stale scan status");
            assertFalse(progressArea.get().isVisible(),
                "terminal completion hides the progress area in the Connect view");
            assertTrue(bar.get().isIndeterminate());

            display.get().accept(IniLocator.LookupProgress.stage(IniLocator.LookupStage.ECU_IMAGE_SIZE));
            assertTrue(display.get().isTimerRunningForTests());
            Timer watcher = new Timer(20, event -> {
                if (label.get().getText().startsWith("Querying ECU filesystem")) {
                    ((Timer) event.getSource()).stop();
                    rehosted.countDown();
                }
            });
            watcher.start();
        });

        assertTrue(rehosted.await(2, TimeUnit.SECONDS));
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(connectCard.get(), progressArea.get().getParent());
            assertTrue(progressArea.get().isVisible(),
                "a later lookup is rehosted into Connect when controls were already revealed");
            display.get().accept(IniLocator.LookupProgress.stage(IniLocator.LookupStage.COMPLETE));
        });
    }

    @Test
    void ecuImageTransferProgressIsDeterminateUntilVerificationStarts() throws Exception {
        CountDownLatch shown = new CountDownLatch(1);
        AtomicReference<JLabel> label = new AtomicReference<>();
        AtomicReference<JProgressBar> bar = new AtomicReference<>();
        AtomicReference<StartupFrame.IniLookupProgressDisplay> display = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            JLabel scanStatus = new JLabel("Scanning for ECU…");
            JProgressBar scanProgress = new JProgressBar();
            scanProgress.setIndeterminate(true);
            label.set(scanStatus);
            bar.set(scanProgress);
            display.set(new StartupFrame.IniLookupProgressDisplay(
                scanStatus, scanProgress, ignored -> {}, () -> {}, () -> "Scanning for ECU…"));
            display.get().accept(IniLocator.LookupProgress.stage(IniLocator.LookupStage.ECU_IMAGE_SIZE));
            Timer watcher = new Timer(20, event -> {
                if (!"Scanning for ECU…".equals(scanStatus.getText())) {
                    ((Timer) event.getSource()).stop();
                    shown.countDown();
                }
            });
            watcher.start();
        });

        assertTrue(shown.await(2, TimeUnit.SECONDS));
        SwingUtilities.invokeAndWait(() -> {
            display.get().accept(new IniLocator.LookupProgress(
                IniLocator.LookupStage.ECU_IMAGE_DOWNLOAD, 75, 100, 0, 2));
            assertFalse(bar.get().isIndeterminate());
            assertEquals(75, bar.get().getValue());
            assertEquals(100, bar.get().getMaximum());
            assertTrue(label.get().getText().contains("75%"));

            display.get().accept(new IniLocator.LookupProgress(
                IniLocator.LookupStage.ECU_IMAGE_VERIFY, 0, 0, 0, 3));
            assertTrue(bar.get().isIndeterminate(),
                "complete byte transfer is not the same as CRC verification or INI readiness");
            assertEquals("Verifying ECU filesystem image…", label.get().getText());
            display.get().accept(IniLocator.LookupProgress.stage(IniLocator.LookupStage.COMPLETE));
            assertEquals("Scanning for ECU…", label.get().getText());
        });
    }

    @Test
    void scannerProbeCarriesMissingIniIdentityIntoSelectorWithoutManualLinkManagerState() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            EcuHardwareProbes.PortProbe probe = new FailedCalibrationProbe();
            MissingIniRecoveryState recovery = new MissingIniRecoveryState();
            PortResult inspected = EcuHardwareProbes.inspect(PORT, probe, recovery);
            assertEquals(SerialPortType.Ecu, inspected.type);
            assertEquals(PORT, recovery.get().port);
            assertEquals(SIGNATURE, recovery.get().signature);

            FakePortScanner scanner = new FakePortScanner();
            ConnectivityContext context = new ConnectivityContext(
                scanner, ConnectedEcuTarget.forManualRecovery("test-board"), recovery);
            AvailableHardware hardware = new AvailableHardware(
                Collections.singletonList(inspected), false, false, false);
            scanner.fireHardwareChange(hardware);
            JComboBox<PortResult> ports = new JComboBox<>(new PortResult[]{inspected});
            SingleAsyncJobExecutor executor = mock(SingleAsyncJobExecutor.class);
            when(executor.isNotInProgress()).thenReturn(true);
            ProgramSelector selector = new ProgramSelector(context, ports, ignored -> {}, () -> {});
            selector.setLinkManager(new LinkManager());
            selector.setJobExecutor(executor);
            selector.apply(hardware);

            assertNotNull(findButton(selector.getControl(), "Update firmware (tune not kept)"));
            verify(executor, never()).startJob(any(AsyncJob.class), any(Component.class));
        });
    }

    @Test
    void aFreshProbeWithoutTheMissingIniFailureClearsStalePortPairing() {
        MissingIniRecoveryState recovery = new MissingIniRecoveryState();
        recovery.record(PORT, SIGNATURE);

        PortResult result = EcuHardwareProbes.inspect(PORT, new NoEcuProbe(), recovery);

        assertEquals(SerialPortType.Unknown, result.type);
        assertEquals(null, recovery.get());
    }

    @Test
    void historicalMissingIniFailureDoesNotExtendTheScannerDeadline() {
        MissingIniRecoveryState recovery = new MissingIniRecoveryState();
        recovery.record(PORT, SIGNATURE);

        assertFalse(recovery.shouldWaitForResolution(PORT),
            "only an actively running INI resolution qualifies for the extended scanner wait");
        recovery.resolutionStarted(PORT);
        assertTrue(recovery.shouldWaitForResolution(PORT));
        recovery.resolutionFinished(PORT);
        assertFalse(recovery.shouldWaitForResolution(PORT));
    }

    @Test
    void identifiedEcuIniResolutionIsVisibleToTheScannerUntilItFinishes() throws Exception {
        MissingIniRecoveryState recovery = new MissingIniRecoveryState();
        CountDownLatch resolutionStarted = new CountDownLatch(1);
        CountDownLatch releaseResolution = new CountDownLatch(1);
        EcuHardwareProbes.PortProbe probe = new SuccessfulEcuProbe() {
            @Override
            public PortResult inspectRunningEcu(String port, LinkManager.MissingIniListener listener) {
                listener.onIniResolutionStarted(port);
                resolutionStarted.countDown();
                try {
                    releaseResolution.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return new PortResult(port, SerialPortType.Ecu);
            }
        };
        FutureTask<PortResult> inspection = new FutureTask<>(
            () -> EcuHardwareProbes.inspect(PORT, probe, recovery));
        Thread worker = new Thread(inspection, "test ECU INI resolution");
        worker.setDaemon(true);
        worker.start();

        try {
            assertTrue(resolutionStarted.await(1, TimeUnit.SECONDS));
            assertTrue(recovery.shouldWaitForResolution(PORT),
                "only this identified ECU should qualify for the scanner's extended wait");
            assertFalse(recovery.shouldWaitForResolution("UNKNOWN_SIBLING"));
            releaseResolution.countDown();
            assertEquals(SerialPortType.Ecu, inspection.get(1, TimeUnit.SECONDS).type);
            assertFalse(recovery.shouldWaitForResolution(PORT));
        } finally {
            releaseResolution.countDown();
        }
    }

    @Test
    void successfulProbeClearsNoIniEligibilityDespiteStaleLinkManagerFailure() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            FakePortScanner scanner = new FakePortScanner();
            ConnectivityContext context = new ConnectivityContext(
                scanner, ConnectedEcuTarget.forManualRecovery("test-board"));
            PortResult ecu = new PortResult(PORT, SerialPortType.Ecu);
            AvailableHardware hardware = new AvailableHardware(
                Collections.singletonList(ecu), false, false, false);
            scanner.fireHardwareChange(hardware);
            JComboBox<PortResult> ports = new JComboBox<>(new PortResult[]{ecu});
            SingleAsyncJobExecutor executor = mock(SingleAsyncJobExecutor.class);
            when(executor.isNotInProgress()).thenReturn(true);
            ProgramSelector selector = new ProgramSelector(context, ports, ignored -> {}, () -> {});
            LinkManager linkManager = new LinkManager();
            linkManager.start(PORT, com.rusefi.io.ConnectionStatusLogic.Listener.VOID);
            selector.setLinkManager(linkManager);
            selector.setJobExecutor(executor);
            linkManager.recordMissingIniFailure(SIGNATURE);
            selector.apply(hardware);

            assertNotNull(findButton(selector.getControl(), "Update firmware (tune not kept)"));
            assertEquals(SerialPortType.Ecu,
                EcuHardwareProbes.inspect(PORT, new SuccessfulEcuProbe(), context.getMissingIniRecoveryState()).type);
            assertNull(context.getMissingIniRecoveryState().get());
            selector.apply(hardware);

            assertNull(findButton(selector.getControl(), "Update firmware (tune not kept)"),
                "fresh shared discovery evidence is authoritative over the stale LinkManager field");
        });
    }

    private static JButton findButton(Container container, String text) {
        for (Component component : container.getComponents()) {
            if (component instanceof JButton && text.equals(((JButton) component).getText())) {
                return (JButton) component;
            }
            if (component instanceof Container) {
                JButton found = findButton((Container) component, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static class SuccessfulEcuProbe implements EcuHardwareProbes.PortProbe {
        @Override
        public OpenbltInfo getOpenbltInfo(String port) {
            return new OpenbltInfo(false, null);
        }

        @Override
        public PortResult inspectRunningEcu(String port) {
            return new PortResult(port, SerialPortType.Ecu);
        }

        @Override
        public boolean ecuHasOpenblt(String port) {
            return false;
        }

        @Override
        public void sleepBetweenAttempts() {
        }
    }

    private static final class FailedCalibrationProbe implements EcuHardwareProbes.PortProbe {
        @Override
        public OpenbltInfo getOpenbltInfo(String port) {
            return new OpenbltInfo(false, null);
        }

        @Override
        public PortResult inspectRunningEcu(String port) {
            return null;
        }

        @Override
        public PortResult inspectRunningEcu(String port, LinkManager.MissingIniListener missingIniListener) {
            missingIniListener.onMissingIni(SIGNATURE, port);
            return null;
        }

        @Override
        public boolean ecuHasOpenblt(String port) {
            return false;
        }

        @Override
        public void sleepBetweenAttempts() {
        }
    }

    private static final class NoEcuProbe implements EcuHardwareProbes.PortProbe {
        @Override
        public OpenbltInfo getOpenbltInfo(String port) {
            return new OpenbltInfo(false, null);
        }

        @Override
        public PortResult inspectRunningEcu(String port) {
            return null;
        }

        @Override
        public boolean ecuHasOpenblt(String port) {
            return false;
        }

        @Override
        public void sleepBetweenAttempts() {
        }
    }
}
