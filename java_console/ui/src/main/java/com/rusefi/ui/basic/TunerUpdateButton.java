package com.rusefi.ui.basic;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.util.ColorFunctions;
import com.formdev.flatlaf.util.UIScale;

import javax.swing.*;
import java.awt.*;

/**
 * [tag:tuner_vs_ecu_update_wording] The product name in the centre of the startup and main windows' title bar, as a
 * button. It reads like the plain title while there is nothing to do (a pill shows on hover) and gets a coloured badge
 * right after the name when a rusEFI Tuner update is available, downloading, waiting for a restart or failed; next to
 * the name the badge cannot be read as an ECU update. A click opens the {@link TunerUpdateWindow}, as does Help > About
 * rusEFI Tuner; it never downloads or restarts by itself. Colours are the
 * Console.Status.* chip keys of the theme files [tag:console_theme].
 */
public final class TunerUpdateButton extends JButton {
    private static final int BADGE_GAP = 8;
    private static final int PAD_X = 8;
    private static final int BADGE_PAD_X = 9;
    private final TunerUpdateWindow window;
    private final String name;
    private String badge;
    private String tone = "neutral";

    public TunerUpdateButton(SoftwareUpdateCoordinator coordinator, TunerUpdateWindow window, String productName) {
        this.window = window;
        this.name = productName;
        setFocusable(false);
        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setRolloverEnabled(true);
        setBorder(BorderFactory.createEmptyBorder());
        // in the title bar, but a button: a click opens the window instead of starting a window drag
        putClientProperty(FlatClientProperties.COMPONENT_TITLE_BAR_CAPTION, false);
        setToolTipText(TunerUpdateText.BUTTON_TOOLTIP);
        addActionListener(e -> openWindow());
        coordinator.addListener(this::apply);
        apply(coordinator.getState());
    }

    /** On macOS there is no custom title: the button goes to the right end of {@code menuBar} instead. */
    public static void addToMenuBar(JMenuBar menuBar, TunerUpdateButton button) {
        menuBar.add(Box.createHorizontalGlue());
        menuBar.add(button);
        menuBar.add(Box.createHorizontalStrut(8));
    }

    /** Opens the rusEFI Tuner window over this button's window; also used by the Help menu. */
    public void openWindow() {
        window.open(this);
    }

    /**
     * The Help menu of both windows: one item, About rusEFI Tuner, which opens the rusEFI Tuner window. Checking for,
     * downloading and restarting into a new version all happen in that window.
     */
    public JMenu createHelpMenu() {
        JMenu help = new JMenu(TunerUpdateText.MENU_HELP);
        help.setMnemonic('H');
        JMenuItem about = new JMenuItem(TunerUpdateText.MENU_ABOUT);
        about.setToolTipText(TunerUpdateText.BUTTON_TOOLTIP);
        about.addActionListener(e -> openWindow());
        help.add(about);
        return help;
    }

    public TunerUpdateWindow getWindow() {
        return window;
    }

    /** The badge after the name; null while there is nothing to do. */
    public String getBadge() {
        return badge;
    }

    private void apply(SoftwareUpdateCoordinator.State state) {
        badge = badgeText(state);
        tone = tone(state);
        // the accessible text says both, e.g. "rusEFI tuner: ● Update available"
        setText(badge == null ? name : name + ": " + badge);
        revalidate();
        repaint();
    }

    /** Short, because it sits right after the tuner's name; null when there is nothing to do. */
    static String badgeText(SoftwareUpdateCoordinator.State state) {
        switch (state) {
            case AVAILABLE:
            case AVAILABLE_DEFERRED:
                return TunerUpdateText.BADGE_AVAILABLE;
            case INSTALLING:
                return TunerUpdateText.BADGE_DOWNLOADING;
            case RESTART_REQUIRED:
                return TunerUpdateText.BADGE_RESTART;
            case FAILED:
                return TunerUpdateText.BADGE_FAILED;
            default:
                return null;
        }
    }

    /** Console.Status.* chip colours: blue to offer, green to finish, amber when it failed. */
    static String tone(SoftwareUpdateCoordinator.State state) {
        switch (state) {
            case AVAILABLE:
            case AVAILABLE_DEFERRED:
            case INSTALLING:
                return "accent";
            case RESTART_REQUIRED:
                return "connected";
            case FAILED:
                return "pending";
            default:
                return "neutral";
        }
    }

    String getToneForTests() {
        return tone;
    }

    private Font nameFont() {
        return getFont().deriveFont(Font.BOLD);
    }

    private Font badgeFont() {
        return getFont().deriveFont(Font.BOLD, getFont().getSize2D() - 1);
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics nameMetrics = getFontMetrics(nameFont());
        int width = UIScale.scale(PAD_X) * 2 + nameMetrics.stringWidth(name);
        int height = nameMetrics.getHeight() + UIScale.scale(6);
        if (badge != null) {
            FontMetrics badgeMetrics = getFontMetrics(badgeFont());
            width += UIScale.scale(BADGE_GAP) + badgeMetrics.stringWidth(badge) + UIScale.scale(BADGE_PAD_X) * 2;
        }
        return new Dimension(width, height);
    }

    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    @Override
    public Dimension getMaximumSize() {
        return getPreferredSize();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int h = getHeight();
            if (getModel().isRollover()) {
                g2.setColor(themed("Console.TitleBar.chipBackground", UIManager.getColor("Panel.background")));
                g2.fillRoundRect(0, 0, getWidth(), h, h, h);
            }
            FontMetrics nameMetrics = g2.getFontMetrics(nameFont());
            g2.setFont(nameFont());
            g2.setColor(themed("Label.foreground", getForeground()));
            int x = UIScale.scale(PAD_X);
            g2.drawString(name, x, (h - nameMetrics.getHeight()) / 2 + nameMetrics.getAscent());
            if (badge != null) {
                x += nameMetrics.stringWidth(name) + UIScale.scale(BADGE_GAP);
                FontMetrics badgeMetrics = g2.getFontMetrics(badgeFont());
                int badgeWidth = badgeMetrics.stringWidth(badge) + UIScale.scale(BADGE_PAD_X) * 2;
                int badgeHeight = Math.min(h - 2, badgeMetrics.getHeight() + UIScale.scale(4));
                int y = (h - badgeHeight) / 2;
                Color background = themed("Console.Status." + tone + ".background",
                    UIManager.getColor("Panel.background"));
                Color foreground = themed("Console.Status." + tone + ".foreground",
                    UIManager.getColor("Label.foreground"));
                if (getModel().isRollover() && background != null && foreground != null) {
                    background = ColorFunctions.mix(foreground, background, 0.15f);
                }
                if (background != null) {
                    g2.setColor(background);
                    g2.fillRoundRect(x, y, badgeWidth, badgeHeight, badgeHeight, badgeHeight);
                }
                g2.setFont(badgeFont());
                g2.setColor(foreground);
                g2.drawString(badge, x + UIScale.scale(BADGE_PAD_X),
                    y + (badgeHeight - badgeMetrics.getHeight()) / 2 + badgeMetrics.getAscent());
            }
        } finally {
            g2.dispose();
        }
    }

    private static Color themed(String key, Color fallback) {
        Color color = UIManager.getColor(key);
        return color != null ? color : fallback;
    }
}
