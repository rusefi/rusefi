package com.rusefi.ui;

import com.rusefi.config.generated.Integration;
import com.rusefi.core.MessagesCentral;
import com.rusefi.core.preferences.storage.Node;
import com.opensr5.ini.IniLocator;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import com.rusefi.ui.widgets.JoinedButtons;
import com.rusefi.ui.widgets.WarningIcon;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.function.Consumer;

import com.devexperts.logging.Logging;
import java.awt.datatransfer.StringSelection;

/**
 * Status strip at the bottom of the console window, under every tab (built once in ConsoleUI): the
 * latest firmware warning or error (critical errors blink) and Clear warning on the left, data logging on
 * the right. Clicking an active warning copies its text to the clipboard. The Messages tab has the on-screen log buffer size. Colours from the theme files [tag:console_theme].
 */
public class WarningPanel {

    private static final Logging log = Logging.getLogging(WarningPanel.class);

    static final String NO_WARNINGS = "No active warnings";
    static final String COPY_HINT = " (click to copy to clipboard)";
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
    /** Text of the warning on screen, null while idle: only a warning is copied on click. */
    private String activeWarning;
    private Consumer<String> clipboard = WarningPanel::setSystemClipboard;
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

    /** With the data logging button at the right end, when the console provides one. */
    public WarningPanel(Node config, UIContext uiContext) {
        this(config, trailingControls(uiContext));
    }

    private static JComponent trailingControls(UIContext uiContext) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.RIGHT, 14, 0));
        row.setOpaque(false);
        JComponent record = uiContext.recordButtonFactory.get();
        if (record != null) {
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

        label.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) {
                    copyWarningToClipboard();
                }
            }
        });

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
    }

    private void showWarning(String message) {
        activeWarning = message;
        label.setText(message);
        label.setToolTipText(message + COPY_HINT);
        label.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        label.setForeground(themed("Console.Status.disconnected.foreground", new Color(0xb91c1c)));
        label.setFont(label.getFont().deriveFont(Font.BOLD));
        reset.setEnabled(true);
    }

    private void clear() {
        activeWarning = null;
        label.setText(NO_WARNINGS);
        label.setCursor(Cursor.getDefaultCursor());
        label.setForeground(themed("Console.TitleBar.mutedForeground", Color.GRAY));
        label.setFont(UIManager.getFont("Label.font"));
        label.setToolTipText(null);
        warningPainted = true;
        label.repaint();
        reset.setEnabled(false);
        haveFatalError = false;
        criticalErrorBlinking.stop();
    }

    private void copyWarningToClipboard() {
        if (activeWarning != null) {
            clipboard.accept(activeWarning);
        }
    }

    private static void setSystemClipboard(String text) {
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
        } catch (Throwable e) {
            log.error("getSystemClipboard error " + e, e);
        }
    }

    void setClipboardForTests(Consumer<String> clipboard) {
        this.clipboard = clipboard;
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
