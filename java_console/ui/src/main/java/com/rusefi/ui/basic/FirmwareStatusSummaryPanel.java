package com.rusefi.ui.basic;

import com.rusefi.core.io.BundleInfo;
import com.rusefi.core.RusEfiSignature;
import com.rusefi.core.SignatureHelper;
import com.rusefi.ConnectivityContext;
import com.rusefi.PortResult;
import com.rusefi.SerialPortType;
import com.rusefi.io.LinkManager;
import com.rusefi.maintenance.ProgramSelector;
import com.rusefi.UiVersion;
import com.rusefi.ui.util.ActionLinkLabel;
import com.devexperts.logging.Logging;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.HierarchyEvent;
import java.awt.geom.Rectangle2D;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.text.BadLocationException;

/** Shared live ECU identity and release status used by startup and Device firmware controls. */
public final class FirmwareStatusSummaryPanel extends JPanel {
    private static final Logging log = Logging.getLogging(FirmwareStatusSummaryPanel.class);
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy.MM.dd");
    public static final String PRIMARY_ACTION_HINT = "The main action targets the ECU's current firmware branch. "
        + "The arrow opens programming and recovery options.";
    private static final String RELEASE_STATUS_HINT = "The update check reports whether a newer build can be confirmed. "
        + "If it can't, the firmware may still be valid; try again later.";
    private final FirmwareRollbackController rollbackController;
    private final ProgramSelector selector;
    private final ConnectivityContext connectivityContext;
    private final Supplier<PortResult> selectedPort;
    private final BooleanSupplier tunePreservationBusy;
    private final JCheckBox keepTune;
    /** Plain-words headline of states that need one; the release status below carries the rest. */
    private final JTextArea headline = valueArea();
    private final JTextArea status = valueArea();
    /** Technical names (bootloader, INI, port) kept out of the headline, for support and experienced users. */
    private final JTextArea details = valueArea();
    private final IdentityRows identityRows = new IdentityRows();
    private final JTextArea ecuValue = valueArea();
    private final JLabel installedValue = new JLabel();
    private final JLabel latestValue = new JLabel();
    private final JTextArea branchValue = valueArea();
    private final JTextArea backupNote = valueArea();
    private final Component statusGap = Box.createVerticalStrut(10);
    private final Component headlineGap = Box.createVerticalStrut(4);
    private final Component rowsGap = Box.createVerticalStrut(12);
    private final Component detailsGap = Box.createVerticalStrut(10);
    private boolean wasDisplayable;
    public static final String COPY_STATUS = "Copy status to clipboard";
    private final ActionLinkLabel copyStatus = new ActionLinkLabel(COPY_STATUS, this::copyStatusToClipboard);
    private Consumer<String> clipboard = FirmwareStatusSummaryPanel::setSystemClipboard;

    public FirmwareStatusSummaryPanel(FirmwareRollbackController rollbackController, ProgramSelector selector,
                                      JButton branchSwitch, JCheckBox keepTune,
                                      ConnectivityContext connectivityContext, Supplier<PortResult> selectedPort,
                                      BooleanSupplier tunePreservationBusy) {
        this.rollbackController = rollbackController;
        this.selector = selector;
        this.connectivityContext = connectivityContext;
        this.selectedPort = selectedPort;
        this.keepTune = keepTune;
        this.tunePreservationBusy = tunePreservationBusy;
        ecuValue.setColumns(1);
        branchValue.setColumns(1);
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setBorder(BorderFactory.createEmptyBorder());
        setOpaque(false);
        setAlignmentX(LEFT_ALIGNMENT);

        status.setAlignmentX(LEFT_ALIGNMENT);
        status.setToolTipText(RELEASE_STATUS_HINT);
        branchSwitch.setToolTipText("Switch this connected ECU to another supported firmware branch");
        Font buttonFont = branchSwitch.getFont();
        branchSwitch.setFont(buttonFont);
        branchSwitch.setMargin(new Insets(com.formdev.flatlaf.util.UIScale.scale(6),
            com.formdev.flatlaf.util.UIScale.scale(10), com.formdev.flatlaf.util.UIScale.scale(6),
            com.formdev.flatlaf.util.UIScale.scale(10)));
        selector.addPrimaryFirmwareControl(branchSwitch);
        identityRows.addRow("ECU", ecuValue);
        identityRows.addRow("Branch", branchValue);
        identityRows.addRow("Installed firmware", installedValue);
        identityRows.addRow("Latest firmware", latestValue);

        selector.getControl().setAlignmentX(LEFT_ALIGNMENT);
        selector.getControl().setToolTipText(PRIMARY_ACTION_HINT);
        keepTune.setOpaque(false);
        keepTune.setToolTipText("A tune backup is attempted before updating, but can fail. If it succeeds, this option controls restoring it afterwards. Check settings before using the ECU.");
        keepTune.setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 0));
        keepTune.setAlignmentX(LEFT_ALIGNMENT);
        backupNote.setText("A tune backup is attempted first, but may fail. You’ll be told if it does.");
        backupNote.setForeground(field("Tune backup").getForeground());
        backupNote.setFont(backupNote.getFont().deriveFont(Math.max(11f, backupNote.getFont().getSize2D() - 1f)));
        backupNote.setAlignmentX(LEFT_ALIGNMENT);
        headline.setFont(headline.getFont().deriveFont(Font.BOLD, headline.getFont().getSize2D() + 1f));
        headline.setAlignmentX(LEFT_ALIGNMENT);
        details.setForeground(backupNote.getForeground());
        details.setFont(backupNote.getFont());
        details.setAlignmentX(LEFT_ALIGNMENT);

        add(headline);
        add(headlineGap);
        add(status);
        add(rowsGap);
        add(identityRows);
        add(statusGap);
        add(keepTune);
        add(backupNote);
        add(Box.createVerticalStrut(8));
        add(selector.getControl());
        copyStatus.setToolTipText("Copy everything this tab knows about the ECU and its firmware, "
            + "e.g. to paste into a support request");
        copyStatus.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        copyStatus.setAlignmentX(LEFT_ALIGNMENT);
        add(copyStatus);
        add(detailsGap);
        add(details);

        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) {
                rollbackController.setDevStatusViewActive(isShowing());
            }
            if ((event.getChangeFlags() & HierarchyEvent.DISPLAYABILITY_CHANGED) != 0) {
                if (isDisplayable()) {
                    wasDisplayable = true;
                } else if (wasDisplayable) {
                    SwingUtilities.invokeLater(() -> {
                        if (!isDisplayable()) {
                            rollbackController.dispose();
                        }
                    });
                }
            }
        });
        refresh();
    }

    private static JLabel field(String label) {
        JLabel component = new JLabel(label);
        component.setForeground(UIManager.getColor("Label.disabledForeground") != null
            ? UIManager.getColor("Label.disabledForeground") : component.getForeground());
        return component;
    }

    private static JTextArea valueArea() {
        JTextArea area = new JTextArea("", 1, 28);
        area.setEditable(false);
        area.setFocusable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setOpaque(false);
        area.setBorder(BorderFactory.createEmptyBorder());
        return area;
    }

    public void refresh() {
        BundleInfo firmware = rollbackController.getConnectedFirmware();
        FirmwareRollbackController.ReleaseDisplay release = rollbackController.getReleaseDisplay();
        MissingIniIdentity missingIni = firmware == null ? missingIniIdentity() : null;
        PortResult bootloader = selectedBootloader();
        status.setToolTipText(RELEASE_STATUS_HINT);
        String ecu;
        String branch;
        String headlineText = "";
        String statusText;
        String detailsText = "";
        String installedText;
        String latestText;
        boolean showFacts = true;
        boolean showKeepTune = true;
        if (bootloader != null) {
            // [tag:tuner_vs_ecu_update_wording] Plain words first; "OpenBLT" and "bootloader" only in details.
            com.rusefi.updater.OpenbltDetectorStrategy.OpenbltInfo info = bootloader.bootloaderInfo;
            String version = info == null || info.version == null || info.version.trim().isEmpty()
                ? "version unknown" : "v" + info.version;
            String board = info == null || info.board == null || info.board.trim().isEmpty()
                ? "board unknown" : info.board;
            ecu = board + " (" + displayPort(bootloader.port) + ")";
            branch = "—";
            headlineText = BOOTLOADER_HEADLINE;
            statusText = "It isn't running its firmware right now, so it can't run the engine. "
                + "Install firmware to get it going again.";
            status.setToolTipText(null);
            detailsText = "Details: OpenBLT bootloader " + version + " · " + board + " · "
                + displayPort(bootloader.port);
            installedText = "—";
            latestText = "—";
            showFacts = false;
            showKeepTune = false;
            keepTune.setEnabled(false);
            backupNote.setText("A tune saved earlier in this session may be put back after installing.");
        } else if (missingIni != null) {
            RusEfiSignature signature = missingIni.signature;
            ecu = signature.getBundleTarget() + " (" + displayPort(missingIni.port.port) + ")";
            branch = FirmwareBranchSwitchController.label(signature.getBranch());
            BundleInfo fallbackFirmware = signature.asBundleInfo();
            headlineText = MISSING_INI_HEADLINE;
            statusText = "Your tune can't be saved before updating, and after the update the ECU starts with "
                + "default settings. " + branchStatus(release.status, fallbackFirmware, branch);
            detailsText = "Details: no matching INI file for this firmware's signature";
            showKeepTune = false;
            installedText = format(FirmwareRollbackController.parseSignatureDate(signature));
            latestText = release.latestDate != null ? format(release.latestDate)
                : FirmwareRollbackController.isLtsBundle(fallbackFirmware)
                    || FirmwareRollbackController.isDevelopmentBundle(fallbackFirmware)
                    ? "Unknown" : "Not available for this firmware branch";
            keepTune.setEnabled(false);
            backupNote.setText("");
        } else {
            ecu = firmware == null ? "Not connected" : firmware.getTarget();
            String port = rollbackController.getConnectedPortLabel();
            if (port != null) {
                ecu += " (" + port + ")";
            }
            branch = firmware == null ? "—" : FirmwareBranchSwitchController.label(firmware.getBranchName());
            statusText = branchStatus(release.status, firmware, branch);
            installedText = format(release.installedDate);
            latestText = format(release.latestDate);
            keepTune.setEnabled(isTunePreservationAvailable());
            keepTune.setToolTipText("A tune backup is attempted before updating, but can fail. "
                + "If it succeeds, this option controls restoring it afterwards. Check settings before using the ECU.");
            backupNote.setText("A tune backup is attempted first, but may fail. You’ll be told if it does.");
        }
        ecuValue.setText(ecu);

        boolean isLts = bootloader == null && FirmwareRollbackController.isLtsBundle(
            firmware != null ? firmware : missingIni == null ? null : missingIni.signature.asBundleInfo());
        branchValue.setText(branch + (isLts ? " (LTS)" : ""));
        branchValue.setToolTipText(bootloader != null ? null : missingIni != null
            ? missingIni.signature.getBranch() : firmware == null ? null : firmware.getBranchName());
        selector.setPrimaryActionBranch(firmware == null ? null : branch);
        selector.setPrimaryActionStatus(isUpToDateReleaseStatus(release.status),
            isUpdateAvailableReleaseStatus(release.status));

        headline.setText(headlineText);
        headline.setVisible(!headlineText.isEmpty());
        headlineGap.setVisible(!headlineText.isEmpty());
        if (isLts && release.latestDate == null
            && (isUpToDateReleaseStatus(release.status) || isUpdateAvailableReleaseStatus(release.status))) {
            latestText = "Build date unavailable";
        }
        status.setText(statusText);
        installedValue.setText(installedText);
        latestValue.setText(latestText);
        identityRows.setVisible(showFacts);
        rowsGap.setVisible(showFacts);
        statusGap.setVisible(!statusText.isEmpty());
        // Hidden, not unticked: the preference still applies once the ECU can back up its tune again.
        keepTune.setVisible(showKeepTune);
        backupNote.setVisible(!backupNote.getText().isEmpty());
        details.setText(detailsText);
        details.setVisible(!detailsText.isEmpty());
        detailsGap.setVisible(!detailsText.isEmpty());
    }

    private void copyStatusToClipboard() {
        clipboard.accept(buildStatusReport());
        copyStatus.showConfirmation("Status copied");
    }

    private static void setSystemClipboard(String text) {
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
        } catch (Throwable e) {
            log.error("getSystemClipboard error " + e, e);
        }
    }

    public void setClipboardForTests(Consumer<String> clipboard) {
        this.clipboard = clipboard;
    }

    /**
     * Everything this tab shows about the ECU and its firmware, plus what a support request needs and
     * the tab leaves out: the raw signature, the detected hardware and the versions of this tuner.
     */
    String buildStatusReport() {
        StringBuilder report = new StringBuilder();
        line(report, EcuFirmwareTab.CARD_TITLE + " status");
        line(report, "Connection: " + connectionState());
        line(report, "ECU: " + ecuValue.getText());
        line(report, "Branch: " + branchValue.getText());
        line(report, "Installed firmware: " + installedValue.getText());
        line(report, "Latest firmware: " + latestValue.getText());
        String signature = rollbackController.getReleaseStatusSignature();
        line(report, "Signature: " + (signature == null ? "—" : signature));
        String statusText = (headline.getText() + " " + status.getText()).trim();
        line(report, "Status: " + (statusText.isEmpty() ? "—" : statusText));
        if (!details.getText().isEmpty()) {
            line(report, details.getText());
        }
        for (String control : selector.describeControls()) {
            line(report, control);
        }
        line(report, keepTune.getText() + ": " + (keepTune.isSelected() ? "on" : "off") + ", "
            + (!keepTune.isVisible() ? "hidden" : keepTune.isEnabled() ? "enabled" : "disabled"));
        line(report, "Operation in progress: " + (tunePreservationBusy.getAsBoolean() ? "yes" : "no"));
        PortResult selected = selectedPort.get();
        line(report, "Selected port: " + (selected == null ? "—" : selected));
        com.rusefi.AvailableHardware hardware = connectivityContext.getCurrentHardware();
        line(report, "Detected hardware: " + (hardware == null ? "—" : hardware));
        line(report, "Tuner version: " + UiVersion.CONSOLE_VERSION);
        line(report, "Java: " + System.getProperty("java.version")
            + ", OS: " + System.getProperty("os.name") + " " + System.getProperty("os.version"));
        return report.toString();
    }

    private String connectionState() {
        if (selectedBootloader() != null) {
            return "ECU is in its bootloader";
        }
        if (rollbackController.getConnectedFirmware() != null) {
            return "connected";
        }
        return missingIniIdentity() != null ? "ECU detected, no matching INI file" : "not connected";
    }

    private static void line(StringBuilder report, String text) {
        report.append(text).append(System.lineSeparator());
    }

    public static final String BOOTLOADER_HEADLINE = "Your ECU is waiting for new firmware.";
    public static final String MISSING_INI_HEADLINE = "This tuner can't read your ECU's settings.";

    public boolean isTunePreservationAvailable() {
        return !tunePreservationBusy.getAsBoolean()
            && selectedBootloader() == null
            && (rollbackController.getConnectedFirmware() != null || missingIniIdentity() == null);
    }

    static boolean isUpdateAvailableReleaseStatus(String releaseStatus) {
        return "Update available".equals(releaseStatus);
    }

    private static String branchStatus(String status, @Nullable BundleInfo firmware, String branch) {
        if (FirmwareRollbackController.isLtsBundle(firmware)) {
            if (isUpToDateReleaseStatus(status)) {
                return "Up to date on " + branch + ".";
            }
            if (isUpdateAvailableReleaseStatus(status)) {
                return "Update available on " + branch + ".";
            }
        }
        return status;
    }

    private static boolean isUpToDateReleaseStatus(String releaseStatus) {
        return "This ECU is up to date.".equals(releaseStatus);
    }

    private MissingIniIdentity missingIniIdentity() {
        PortResult selected = selectedPort.get();
        if (selected == null || (selected.type != SerialPortType.Ecu && selected.type != SerialPortType.EcuWithOpenblt)
            || LinkManager.isCanPort(selected.port)) {
            return null;
        }
        com.rusefi.AvailableHardware hardware = connectivityContext.getCurrentHardware();
        if (hardware == null) {
            return null;
        }
        List<PortResult> detected = hardware.getKnownPorts();
        boolean stillDetected = detected.stream().anyMatch(port ->
            port.type == selected.type && port.port.equals(selected.port));
        com.rusefi.MissingIniRecoveryState.Failure failure =
            connectivityContext.getMissingIniRecoveryState().get();
        if (!stillDetected || failure == null || !Objects.equals(failure.port, selected.port)) {
            return null;
        }
        RusEfiSignature signature = SignatureHelper.parse(failure.signature);
        return signature == null ? null : new MissingIniIdentity(selected, signature);
    }

    private @Nullable PortResult selectedBootloader() {
        PortResult selected = selectedPort.get();
        if (selected == null || selected.type != SerialPortType.OpenBlt) {
            return null;
        }
        com.rusefi.AvailableHardware hardware = connectivityContext.getCurrentHardware();
        if (hardware == null) {
            return null;
        }
        return hardware.getKnownPorts().stream().filter(port ->
            port.type == SerialPortType.OpenBlt && port.port.equals(selected.port)).findFirst().orElse(null);
    }

    private static String displayPort(String port) {
        return port.startsWith("/dev/") ? port.substring("/dev/".length()) : port;
    }

    private static final class MissingIniIdentity {
        private final PortResult port;
        private final RusEfiSignature signature;

        private MissingIniIdentity(PortResult port, RusEfiSignature signature) {
            this.port = port;
            this.signature = signature;
        }
    }

    private static String format(LocalDate date) {
        return date == null ? "Unknown" : DATE_FORMAT.format(date);
    }

    @Override
    public void doLayout() {
        if (getWidth() > 0) {
            updateRows(headline, getWidth());
            updateRows(status, getWidth());
            updateRows(backupNote, getWidth());
            updateRows(details, getWidth());
        }
        super.doLayout();
        if (ecuValue.getWidth() > 0) {
            updateRows(ecuValue, ecuValue.getWidth());
        }
        if (branchValue.getWidth() > 0) {
            updateRows(branchValue, branchValue.getWidth());
        }
    }

    private void updateRows(JTextArea area, int width) {
        area.setSize(width, Math.max(1, area.getHeight()));
        try {
            Rectangle2D end = area.modelToView2D(area.getDocument().getLength());
            int lineHeight = area.getFontMetrics(area.getFont()).getHeight();
            int rows = Math.max(1, (int) Math.ceil(end.getMaxY() / lineHeight));
            if (area.getRows() != rows) {
                area.setRows(rows);
                invalidate();
                revalidate();
            }
        } catch (BadLocationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class IdentityRows extends JPanel {
        private final GridBagLayout grid = new GridBagLayout();
        private final java.util.List<JLabel> labels = new java.util.ArrayList<>();
        private final java.util.List<JComponent> values = new java.util.ArrayList<>();
        private boolean stacked;

        private IdentityRows() {
            setLayout(grid);
            setOpaque(false);
            setAlignmentX(LEFT_ALIGNMENT);
        }

        private void addRow(String labelText, JComponent value) {
            JLabel label = field(labelText);
            labels.add(label);
            values.add(value);
            add(label);
            add(value);
            configureConstraints();
        }

        @Override
        public Dimension getPreferredSize() {
            return grid.preferredLayoutSize(this);
        }

        @Override
        public void doLayout() {
            boolean nextStacked = getWidth() < inlinePreferredWidth();
            if (stacked != nextStacked) {
                stacked = nextStacked;
                configureConstraints();
                if (getParent() != null) {
                    getParent().revalidate();
                }
            }
            grid.layoutContainer(this);
        }

        private void configureConstraints() {
            int gap = com.formdev.flatlaf.util.UIScale.scale(4);
            int columnGap = com.formdev.flatlaf.util.UIScale.scale(12);
            for (int i = 0; i < labels.size(); i++) {
                GridBagConstraints label = new GridBagConstraints();
                label.gridx = 0;
                label.gridy = stacked ? i * 2 : i;
                label.anchor = stacked ? GridBagConstraints.WEST : GridBagConstraints.BASELINE_LEADING;
                label.insets = new Insets(0, 0, stacked ? 0 : gap, stacked ? 0 : columnGap);
                label.gridwidth = stacked ? GridBagConstraints.REMAINDER : 1;
                grid.setConstraints(labels.get(i), label);

                GridBagConstraints value = new GridBagConstraints();
                value.gridx = stacked ? 0 : 1;
                value.gridy = stacked ? i * 2 + 1 : i;
                value.weightx = 1;
                value.fill = GridBagConstraints.HORIZONTAL;
                value.anchor = stacked ? GridBagConstraints.WEST : GridBagConstraints.BASELINE_LEADING;
                value.insets = new Insets(0, 0, gap, 0);
                value.gridwidth = GridBagConstraints.REMAINDER;
                grid.setConstraints(values.get(i), value);
            }
        }

        private int inlinePreferredWidth() {
            int labelWidth = 0;
            int valueWidth = 0;
            for (int i = 0; i < labels.size(); i++) {
                labelWidth = Math.max(labelWidth, labels.get(i).getPreferredSize().width);
                valueWidth = Math.max(valueWidth, textWidth(values.get(i)));
            }
            return labelWidth + com.formdev.flatlaf.util.UIScale.scale(12) + valueWidth;
        }

        private static int textWidth(JComponent value) {
            FontMetrics metrics = value.getFontMetrics(value.getFont());
            if (value instanceof JTextArea) {
                int width = 0;
                for (String line : ((JTextArea) value).getText().split("\\n", -1)) {
                    width = Math.max(width, metrics.stringWidth(line));
                }
                return width;
            }
            return value.getPreferredSize().width;
        }
    }

}
