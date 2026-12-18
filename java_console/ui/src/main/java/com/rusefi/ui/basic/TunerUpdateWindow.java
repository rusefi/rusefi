package com.rusefi.ui.basic;

import com.formdev.flatlaf.FlatClientProperties;
import com.rusefi.AutoupdateProperty;
import com.rusefi.core.preferences.storage.PersistentConfiguration;

import javax.swing.*;
import java.awt.*;
import java.util.function.BooleanSupplier;

/**
 * [tag:tuner_vs_ecu_update_wording] The small rusEFI Tuner window: everything about the tuner updating itself, kept
 * out of the ECU Firmware card. It shows the installed version and channel, what the update state is, the one action
 * that state allows (Download, Restart tuner or Try again) and the auto-update setting. Opened by
 * {@link TunerUpdateButton}, the product name in either window's title bar, and by the Help menu.
 */
public final class TunerUpdateWindow {
    private final SoftwareUpdateCoordinator coordinator;
    private final Runnable restartTuner;
    private final BooleanSupplier actionsAllowed;
    private final JPanel content = new JPanel(new GridBagLayout());
    private final JTextArea status = wrapping();
    private final JButton primary = new JButton();
    private final JButton close = new JButton(TunerUpdateText.CLOSE);
    private final JCheckBox autoUpdate = new JCheckBox(TunerUpdateText.AUTO_UPDATE);
    private SoftwareUpdateCoordinator.State state = SoftwareUpdateCoordinator.State.CHECKING;
    private JDialog dialog;

    /**
     * @param restartTuner   closes this tuner through the window's normal guarded exit and starts the updated one
     * @param actionsAllowed false while an ECU operation runs: the tuner update waits for it
     */
    public TunerUpdateWindow(SoftwareUpdateCoordinator coordinator, String installedVersion, String channel,
                             Runnable restartTuner, BooleanSupplier actionsAllowed) {
        this.coordinator = coordinator;
        this.restartTuner = restartTuner;
        this.actionsAllowed = actionsAllowed;

        content.setBorder(BorderFactory.createEmptyBorder(20, 24, 16, 24));
        int row = 0;

        JLabel title = new JLabel(TunerUpdateText.WINDOW_TITLE);
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() * 1.4f));
        content.add(title, wide(row++, 0, 0));
        JTextArea about = muted(wrapping());
        about.setText(TunerUpdateText.WINDOW_ABOUT);
        content.add(about, wide(row++, 4, 0));

        content.add(muted(new JLabel(TunerUpdateText.INSTALLED_VERSION)), cell(row, 0, 16));
        content.add(new JLabel(orUnknown(installedVersion)), cell(row++, 1, 16));
        content.add(muted(new JLabel(TunerUpdateText.CHANNEL)), cell(row, 0, 4));
        content.add(new JLabel(orUnknown(channel)), cell(row++, 1, 4));

        status.setFont(status.getFont().deriveFont(Font.BOLD));
        content.add(status, wide(row++, 16, 0));

        autoUpdate.setOpaque(false);
        autoUpdate.addActionListener(e -> PersistentConfiguration.setBoolProperty(
            AutoupdateProperty.AUTO_UPDATE_BUNDLE_PROPERTY, autoUpdate.isSelected()));
        content.add(autoUpdate, wide(row++, 18, 0));
        JTextArea autoUpdateHint = muted(wrapping());
        autoUpdateHint.setText(TunerUpdateText.AUTO_UPDATE_HINT);
        // lined up with the checkbox text, not with the box
        int boxWidth = autoUpdate.getPreferredSize().width
            - autoUpdate.getFontMetrics(autoUpdate.getFont()).stringWidth(autoUpdate.getText());
        content.add(autoUpdateHint, wide(row++, 0, Math.max(0, boxWidth)));

        primary.putClientProperty(FlatClientProperties.STYLE_CLASS, "primary");
        primary.setToolTipText(TunerUpdateText.BUTTON_HINT);
        primary.addActionListener(e -> onPrimary());
        close.addActionListener(e -> closeWindow());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(close);
        buttons.add(primary);
        content.add(buttons, wide(row, 20, 0));

        coordinator.addListener(this::apply);
        apply(coordinator.getState());
    }

    private static GridBagConstraints wide(int row, int top, int left) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = row;
        c.gridwidth = 2;
        c.weightx = 1;
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(top, left, 0, 0);
        return c;
    }

    private static GridBagConstraints cell(int row, int column, int top) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = column;
        c.gridy = row;
        c.weightx = column;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(top, 0, 0, column == 0 ? 16 : 0);
        return c;
    }

    private static String orUnknown(String value) {
        return value == null || value.trim().isEmpty() ? "unknown" : value;
    }

    /** Shows the window over {@code parent}, or brings it to the front when it is already open. */
    public void open(Component parent) {
        autoUpdate.setSelected(AutoupdateProperty.get());
        refreshActions();
        if (dialog == null || !dialog.isDisplayable()) {
            Window owner = parent instanceof Window ? (Window) parent : SwingUtilities.getWindowAncestor(parent);
            dialog = new JDialog(owner, TunerUpdateText.WINDOW_TITLE, Dialog.ModalityType.MODELESS);
            dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            dialog.setContentPane(content);
            dialog.getRootPane().setDefaultButton(primary.isVisible() ? primary : close);
            dialog.getRootPane().registerKeyboardAction(e -> closeWindow(),
                KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
            settle(content);
            dialog.pack();
            dialog.setLocationRelativeTo(owner);
        }
        dialog.setVisible(true);
        dialog.toFront();
    }

    private void closeWindow() {
        if (dialog != null) {
            dialog.dispose();
        }
    }

    /** Re-reads whether an ECU operation blocks the tuner update; call when one starts or ends. */
    public void refreshActions() {
        primary.setEnabled(actionsAllowed.getAsBoolean());
    }

    private void onPrimary() {
        switch (state) {
            case RESTART_REQUIRED:
                closeWindow();
                restartTuner.run();
                break;
            case AVAILABLE:
            case AVAILABLE_DEFERRED:
            case FAILED:
                coordinator.install();
                break;
            case IDLE:
                coordinator.checkAgain();
                break;
            default:
                break;
        }
    }

    private void apply(SoftwareUpdateCoordinator.State newState) {
        state = newState;
        status.setForeground(UIManager.getColor(newState == SoftwareUpdateCoordinator.State.FAILED
            ? "Console.ErrorText.foreground" : "Label.foreground"));
        status.setText(statusText(newState));
        String action = actionText(newState);
        primary.setVisible(action != null);
        if (action != null) {
            primary.setText(action);
        }
        refreshActions();
        if (dialog != null && dialog.isDisplayable()) {
            dialog.getRootPane().setDefaultButton(primary.isVisible() ? primary : close);
            settle(content);
            dialog.pack();
        }
    }

    static String statusText(SoftwareUpdateCoordinator.State state) {
        switch (state) {
            case CHECKING:
                return TunerUpdateText.WINDOW_CHECKING;
            case AVAILABLE:
            case AVAILABLE_DEFERRED:
                return TunerUpdateText.AVAILABLE;
            case INSTALLING:
                return TunerUpdateText.DOWNLOADING;
            case RESTART_REQUIRED:
                return TunerUpdateText.INSTALLED;
            case FAILED:
                return TunerUpdateText.FAILED;
            default:
                return TunerUpdateText.WINDOW_NOTHING_TO_DO;
        }
    }

    /** The one action a state allows; null while checking or downloading, when there is nothing to do but wait. */
    static String actionText(SoftwareUpdateCoordinator.State state) {
        switch (state) {
            case AVAILABLE:
            case AVAILABLE_DEFERRED:
                return TunerUpdateText.DOWNLOAD;
            case RESTART_REQUIRED:
                return TunerUpdateText.RESTART;
            case FAILED:
                return TunerUpdateText.TRY_AGAIN;
            case IDLE:
                return TunerUpdateText.CHECK;
            default:
                return null;
        }
    }

    /**
     * Lays {@code content} out at its preferred size until that size stops changing. A wrapping text area reports
     * one line until it has a width, so a window packed straight away is too short the first time it opens and its
     * rows are squeezed; after one layout pass the text areas know their width and report their real height.
     */
    public static void settle(JComponent content) {
        Dimension size = content.getPreferredSize();
        for (int i = 0; i < 4; i++) {
            content.setSize(size);
            layoutTree(content);
            Dimension next = content.getPreferredSize();
            if (next.equals(size)) {
                return;
            }
            size = next;
        }
    }

    private static void layoutTree(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) {
            if (child instanceof Container) {
                layoutTree((Container) child);
            }
        }
    }

    private static JTextArea wrapping() {
        JTextArea area = new JTextArea();
        area.setEditable(false);
        area.setFocusable(false);
        area.setOpaque(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setColumns(34);
        area.setFont(UIManager.getFont("Label.font"));
        area.setBorder(null);
        return area;
    }

    private static <T extends JComponent> T muted(T component) {
        Color muted = UIManager.getColor("Console.Tuning.mutedForeground");
        if (muted != null) {
            component.setForeground(muted);
        }
        return component;
    }

    JPanel getContentForTests() {
        return content;
    }

    JButton getPrimaryButtonForTests() {
        return primary;
    }

    JCheckBox getAutoUpdateCheckBoxForTests() {
        return autoUpdate;
    }

    String getStatusTextForTests() {
        return status.getText();
    }

    JDialog getDialogForTests() {
        return dialog;
    }
}
