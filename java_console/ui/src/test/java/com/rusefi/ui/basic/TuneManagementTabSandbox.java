package com.rusefi.ui.basic;

import com.rusefi.AvailableHardware;
import com.rusefi.ConnectivityContext;
import com.rusefi.FakePortScanner;
import com.rusefi.tune_manifest.TuneManifestExtension;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.widgets.StatusPanel;

import javax.swing.*;
import java.awt.BorderLayout;
import java.util.Collections;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Manual replay of the real Manage Tunes tab with fake scan notifications, never an ECU.
 * Pass a manifest base URL (ending in /); an optional service provider supplies board filtering.
 */
public class TuneManagementTabSandbox {
    public static void main(String[] args) {
        if (args.length != 1 || !args[0].endsWith("/")) {
            throw new IllegalArgumentException("Expected one manifest base URL ending in /");
        }
        SwingUtilities.invokeLater(() -> show(args[0]));
    }

    private static void show(String baseUrl) {
        UiHelper.configureLaf();
        FakePortScanner scanner = new FakePortScanner();
        Optional<TuneManifestExtension> provider = TuneManifestExtension.load();
        // Exercise the hardware-dependent path even without a custom-board provider.
        TuneManifestExtension extension = provider.orElseGet(() -> new TuneManifestExtension() {});
        TuneManagementTab tab = new TuneManagementTab(new ConnectivityContext(scanner), new UIContext(),
            new SingleAsyncJobExecutor(job -> null), new StatusPanel(50), () -> {},
            Optional.of(extension), baseUrl, null);
        scanner.addListener(tab::onHardwareUpdated);

        JFrame frame = new JFrame("Manage Tunes - local replay (NO ECU)");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.add(tab.getContent(), BorderLayout.CENTER);

        AtomicInteger scans = new AtomicInteger();
        AtomicInteger tableChanges = new AtomicInteger();
        JLabel evidence = new JLabel();
        Runnable updateEvidence = () -> {
            String text = "Scan events: " + scans.get() + " | Table changes: " + tableChanges.get()
                + " | Tune rows: " + (tab.getTableForUnitTest().getRowCount() - 1);
            evidence.setText(text);
            System.out.println(text);
        };
        tab.getTableForUnitTest().getModel().addTableModelListener(event -> {
            tableChanges.incrementAndGet();
            updateEvidence.run();
        });
        Runnable scan = () -> {
            scans.incrementAndGet();
            scanner.fireHardwareChange(scanner.getCurrentHardware());
            updateEvidence.run();
        };

        JPanel actions = new JPanel();
        JButton sendScan = new JButton("Send unchanged scan");
        sendScan.addActionListener(event -> scan.run());
        actions.add(sendScan);
        JButton toggleHardware = new JButton("Toggle unrelated hardware");
        toggleHardware.addActionListener(event -> {
            AvailableHardware current = scanner.getCurrentHardware();
            scanner.fireHardwareChange(new AvailableHardware(Collections.emptyList(),
                !current.isDfuFound(), false, false));
            scans.incrementAndGet();
            updateEvidence.run();
        });
        actions.add(toggleHardware);
        Timer timer = new Timer(1000, event -> scan.run());
        JCheckBox repeat = new JCheckBox("Repeat scans every second", true);
        repeat.addActionListener(event -> {
            if (repeat.isSelected()) {
                timer.start();
            } else {
                timer.stop();
            }
        });
        actions.add(repeat);

        JPanel footer = new JPanel(new BorderLayout());
        footer.add(actions, BorderLayout.NORTH);
        footer.add(evidence, BorderLayout.SOUTH);
        frame.add(footer, BorderLayout.SOUTH);
        frame.setSize(1100, 650);
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
        System.out.println("Manifest: " + baseUrl + "manifest.json");
        System.out.println("Extension: " + extension.getClass().getName() + "; fake scanner, no ECU access");
        scan.run();
        timer.start();
    }
}
