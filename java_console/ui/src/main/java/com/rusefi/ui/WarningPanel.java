package com.rusefi.ui;

import com.devexperts.logging.FileLogger;
import com.rusefi.config.generated.Integration;
import com.rusefi.core.MessagesCentral;
import com.rusefi.core.preferences.storage.Node;
import com.opensr5.ini.IniLocator;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import com.rusefi.ui.startup.StatusDotIcon;
import com.rusefi.ui.widgets.JoinedButtons;
import com.rusefi.ui.widgets.WarningIcon;
import com.rusefi.ui.widgets.tune.TuneWriteSwitch;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;

/**
 * Status strip at the bottom of the console window, under every tab (built once in ConsoleUI): the
 * latest firmware warning or error (critical errors blink), Clear warning, the log folder and the
 * on-screen log buffer size. Colours from the theme files [tag:console_theme].
 */
public class WarningPanel {

    public static final String LOG_INFO_TEXT = "Writing logs to '" + FileLogger.DIR + "'";
    static final String NO_WARNINGS = "No active warnings";
    private static final String WARNING = "WARNING";
    private static final String ERROR = "firmware error";
    private final JPanel panel = new JPanel(new BorderLayout()) {
        @Override
        protected void paintComponent(Graphics g) {
            g.setColor(themed("Console.StatusBar.background", getBackground()));
            g.fillRect(0, 0, getWidth(), getHeight());
            g.setColor(themed("Separator.foreground", Color.LIGHT_GRAY));
            g.drawLine(0, 0, getWidth(), 0);
        }
    };
    private final JPanel iniProgressArea = new JPanel(new BorderLayout(12, 0));
    private final JLabel iniProgressLabel = new JLabel();
    private final JProgressBar iniProgressBar = new JProgressBar();

    private boolean warningPainted = true;
    private final JLabel label = new JLabel("", new WarningIcon(), SwingConstants.CENTER) {
        @Override
        protected void paintComponent(Graphics g) {
            if (warningPainted) {
                super.paintComponent(g);
            }
        }
    };
    private final JButton reset = new JButton("Clear warning");
    private boolean haveFatalError = false;
    private final Timer criticalErrorBlinking = new Timer(1000, new ActionListener() {
        @Override
        public void actionPerformed(ActionEvent e) {
            blinkWarning();
        }
    });

    /** Log controls on the left; warnings occupy the space before the trailing Record button. */
    private final JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 14, 0));

    public WarningPanel(Node config) {
        this(config, (JComponent) null);
    }

    /**
     * With the ECU RAM write switch ([tag:ram_write_mode]) and, when the console provides one, the data
     * logging button at the right end.
     */
    public WarningPanel(Node config, UIContext uiContext) {
        this(config, trailingControls(uiContext));
    }

    private static JComponent trailingControls(UIContext uiContext) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.RIGHT, 14, 0));
        row.setOpaque(false);
        row.add(TuneWriteSwitch.create(uiContext.tuneWriteSettings));
        JComponent record = uiContext.recordButtonFactory.get();
        if (record != null) {
            row.add(divider());
            row.add(record);
        }
        return row;
    }

    private WarningPanel(Node config, JComponent trailing) {
        iniProgressArea.setOpaque(false);
        iniProgressArea.setBorder(BorderFactory.createEmptyBorder(8, 14, 4, 14));
        iniProgressArea.add(iniProgressLabel, BorderLayout.CENTER);
        iniProgressBar.setPreferredSize(new Dimension(220, 18));
        iniProgressBar.setStringPainted(false);
        iniProgressArea.add(iniProgressBar, BorderLayout.EAST);
        iniProgressArea.setVisible(false);

        panel.setBorder(BorderFactory.createEmptyBorder(8, 2, 8, 2));
        panel.add(iniProgressArea, BorderLayout.NORTH);
        left.setOpaque(false);
        panel.add(left, BorderLayout.WEST);
        panel.add(label, BorderLayout.CENTER);
        if (trailing != null) {
            // its own column on the right: a wider button grows into free space and moves nothing else
            JPanel right = new JPanel(new GridBagLayout());
            right.setOpaque(false);
            right.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, JoinedButtons.ROW_END_INSET));
            right.add(trailing);
            panel.add(right, BorderLayout.EAST);
        }
        label.setIconTextGap(10);
        label.setBorder(BorderFactory.createEmptyBorder(0, 14, 0, 14));

        clear();

        reset.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                clear();
            }
        });

        MessagesCentral.getInstance().addListener(new MessagesCentral.MessageListener() {
            @Override
            public void onMessage(Class clazz, String message) {
                if (haveFatalError)
                    return;

                if (message.startsWith(Integration.CRITICAL_PREFIX)) {
                    haveFatalError = true;
                    criticalErrorBlinking.start();
                    showWarning(message);
                    return;
                }
                if (message.startsWith(WARNING) || message.startsWith(ERROR)) {
                    showWarning(message);
                }
            }
        });

        // reset after ecu reset, in case that the critical error is still on the ecu, we have a small blink,
        // but we need this reset to happen in the happy path of: fix config error => reboot ecu => console doesn't show any error
        ConnectionStatusLogic.INSTANCE.addListener(isConnected -> {
            if (ConnectionStatusLogic.INSTANCE.getValue() == ConnectionStatusValue.CONNECTED) {
                SwingUtilities.invokeLater(this::clear);
            }
        });

        // same outlined style as the toolbar buttons (Edit dashboard)
        left.add(new JoinedButtons(reset));
        left.add(divider());
        // todo: only display label if logs are being recorded
        // the dot is drawn in its label's colour, so it gets its own label: green dot, normal text
        JPanel logRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        logRow.setOpaque(false);
        logRow.add(new JLabel(new StatusDotIcon()) {
            {
                setForeground(themed("Console.Status.connected.dot", new Color(0x16a34a)));
                setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 8));
            }
        });
        logRow.add(new JLabel(LOG_INFO_TEXT));
        left.add(logRow);
        left.add(divider());
        Component logSize = new LogSizeControl(config).getContent();
        if (logSize instanceof JComponent) {
            ((JComponent) logSize).setOpaque(false);
        }
        left.add(logSize);
    }

    private void showWarning(String message) {
        label.setText(message);
        label.setToolTipText(message);
        label.setForeground(themed("Console.Status.disconnected.foreground", new Color(0xb91c1c)));
        label.setFont(label.getFont().deriveFont(Font.BOLD));
        reset.setEnabled(true);
    }

    private void clear() {
        label.setText(NO_WARNINGS);
        label.setForeground(themed("Console.TitleBar.mutedForeground", Color.GRAY));
        label.setFont(UIManager.getFont("Label.font"));
        label.setToolTipText(null);
        warningPainted = true;
        label.repaint();
        reset.setEnabled(false);
        haveFatalError = false;
        criticalErrorBlinking.stop();
    }

    private static JComponent divider() {
        JComponent line = new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                g.setColor(themed("Separator.foreground", Color.LIGHT_GRAY));
                g.drawLine(getWidth() / 2, 2, getWidth() / 2, getHeight() - 3);
            }
        };
        line.setPreferredSize(new Dimension(1, 24));
        return line;
    }

    private static Color themed(String key, Color fallback) {
        Color c = UIManager.getColor(key);
        return c != null ? c : fallback;
    }

    // Repaint only: hiding the component changes the layout and moves status controls.
    void blinkWarning() {
        warningPainted = !warningPainted;
        label.repaint();
    }

    // package-private so tests can read the warning text
    JLabel getWarningLabel() {
        return label;
    }

    public JPanel getPanel(Node config) {
        return panel;
    }

    JLabel getIniProgressLabelForTests() {
        return iniProgressLabel;
    }

    JProgressBar getIniProgressBarForTests() {
        return iniProgressBar;
    }

    boolean isIniProgressVisibleForTests() {
        return iniProgressArea.isVisible();
    }

    public void setIniLookupProgress(IniLocator.LookupProgress progress) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> setIniLookupProgress(progress));
            return;
        }
        if (progress.stage == IniLocator.LookupStage.COMPLETE) {
            iniProgressArea.setVisible(false);
        } else {
            iniProgressLabel.setText(iniProgressText(progress));
            boolean determinate = progress.stage == IniLocator.LookupStage.ECU_IMAGE_DOWNLOAD
                && progress.totalRoots > 0;
            if (determinate) {
                iniProgressBar.setMinimum(0);
                iniProgressBar.setMaximum(progress.totalRoots);
                iniProgressBar.setValue(progress.completedRoots);
            } else {
                iniProgressBar.setIndeterminate(true);
            }
            if (determinate) {
                iniProgressBar.setIndeterminate(false);
            }
            iniProgressArea.setVisible(true);
        }
        panel.revalidate();
        panel.repaint();
    }

    private static String iniProgressText(IniLocator.LookupProgress progress) {
        switch (progress.stage) {
            case BUNDLED_INI:
                return "Checking bundled INI…";
            case CURRENT_DIRECTORY:
                return "Checking current directory…";
            case DRIVE_ROOTS:
                return progress.totalRoots <= 0
                    ? "Searching drive roots…"
                    : "Searching drive roots… — " + progress.completedRoots + " of " + progress.totalRoots
                        + " completed (" + progress.activeWorkers + " active)";
            case CONSOLE_CACHE_DOWNLOAD:
                return "Checking console cache / downloading INI…";
            case TUNERSTUDIO_CACHE:
                return "Checking TunerStudio cache…";
            case ECU_IMAGE_SIZE:
                return "Querying ECU filesystem image size…";
            case ECU_IMAGE_DOWNLOAD:
                return progress.totalRoots > 0
                    ? "Downloading ECU filesystem image… " + progress.completedRoots * 100L / progress.totalRoots
                        + "% (" + progress.completedRoots + " / " + progress.totalRoots + " bytes)"
                    : "Downloading ECU filesystem image…";
            case ECU_IMAGE_VERIFY:
                return "Verifying ECU filesystem image…";
            case ECU_INI_EXTRACTION:
                return "Extracting ECU INI…";
            case ECU_INI_LOADING:
                return "Validating and loading ECU INI…";
            case COMPLETE:
                return "";
            default:
                throw new IllegalStateException("Unhandled INI lookup stage: " + progress.stage);
        }
    }
}
