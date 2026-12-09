package com.rusefi.core.ui;

import javax.swing.*;
import java.awt.*;

/**
 * Opaque, centered "loading" cover painted on a frame's glassPane (#9715). Used to bridge the
 * splash → console handoff as a single indicator: shown when the user connects, kept across the
 * ConsoleUI build, and removed once the new content has painted (FrameHelper.swapContent).
 *
 * <p>Note: the bar does not animate while the EDT is building/painting the console — it reads as a
 * static cover. That's a Swing single-thread limit; lazy-loading heavy tabs keeps the freeze short.
 */
public class LoadingOverlay {
    private static final String OVERLAY_PROPERTY = LoadingOverlay.class.getName() + ".view";

    public static void show(JFrame frame, String message) {
        show(frame, message, null);
    }

    /**
     * @param logo optional logo shown above the message so it stays put across the splash → console
     *             handoff instead of vanishing mid-load (#9715). Passed in because core_ui can't see
     *             the ui-module LogoHelper.
     */
    public static void show(JFrame frame, String message, JComponent logo) {
        show(frame.getRootPane(), message, logo);
    }

    static void show(JRootPane rootPane, String message, JComponent logo) {
        LoadingPanel overlay = new LoadingPanel(message, logo);
        rootPane.putClientProperty(OVERLAY_PROPERTY, overlay);
        rootPane.setGlassPane(overlay);
        overlay.setVisible(true);
    }

    /** Keeps connection lookup progress visible across a splash-to-console frame swap. */
    public static void updateProgress(JFrame frame, String message, int completedBytes, int totalBytes,
                                      boolean determinate) {
        updateProgress(frame.getRootPane(), message, completedBytes, totalBytes, determinate);
    }

    static void updateProgress(JRootPane rootPane, String message, int completedBytes, int totalBytes,
                               boolean determinate) {
        Object view = rootPane.getClientProperty(OVERLAY_PROPERTY);
        if (view instanceof LoadingPanel) {
            ((LoadingPanel) view).updateProgress(message, completedBytes, totalBytes, determinate);
        }
    }

    /** Marks the console content ready; an active INI lookup keeps the cover visible until it finishes. */
    public static void hide(JFrame frame) {
        hide(frame.getRootPane());
    }

    static void hide(JRootPane rootPane) {
        Object view = rootPane.getClientProperty(OVERLAY_PROPERTY);
        if (view instanceof LoadingPanel) {
            ((LoadingPanel) view).contentReady();
        } else {
            rootPane.getGlassPane().setVisible(false);
        }
    }

    /** Clears the lookup hold after the INI is resolved or the fallback picker takes ownership. */
    public static void completeProgress(JFrame frame) {
        completeProgress(frame.getRootPane());
    }

    static void completeProgress(JRootPane rootPane) {
        Object view = rootPane.getClientProperty(OVERLAY_PROPERTY);
        if (view instanceof LoadingPanel) {
            ((LoadingPanel) view).completeProgress();
        }
    }

    static final class LoadingPanel extends JPanel {
        private final JLabel label;
        private final JProgressBar progressBar;
        private boolean contentReady;
        private boolean progressPending;

        LoadingPanel(String message, JComponent logo) {
            super(new GridBagLayout());
            JPanel inner = new JPanel();
            inner.setLayout(new BoxLayout(inner, BoxLayout.Y_AXIS));

            if (logo != null) {
                logo.setAlignmentX(Component.CENTER_ALIGNMENT);
                inner.add(logo);
                inner.add(Box.createVerticalStrut(24));
            }

            label = new JLabel(message);
            label.setAlignmentX(Component.CENTER_ALIGNMENT);
            label.setFont(label.getFont().deriveFont(Font.BOLD, 18f));
            inner.add(label);
            inner.add(Box.createVerticalStrut(16));

            progressBar = new JProgressBar();
            progressBar.setIndeterminate(true);
            progressBar.setPreferredSize(new Dimension(320, 28));
            progressBar.setMaximumSize(progressBar.getPreferredSize());
            progressBar.setAlignmentX(Component.CENTER_ALIGNMENT);
            inner.add(progressBar);

            setOpaque(true);
            add(inner);
        }

        void updateProgress(String message, int completedBytes, int totalBytes, boolean determinate) {
            progressPending = true;
            label.setText(message);
            if (determinate && totalBytes > 0) {
                progressBar.setMinimum(0);
                progressBar.setMaximum(totalBytes);
                progressBar.setValue(completedBytes);
                progressBar.setIndeterminate(false);
            } else {
                progressBar.setIndeterminate(true);
            }
            setVisible(true);
        }

        void contentReady() {
            contentReady = true;
            hideIfReady();
        }

        void completeProgress() {
            progressPending = false;
            progressBar.setIndeterminate(true);
            hideIfReady();
        }

        private void hideIfReady() {
            if (contentReady && !progressPending) {
                setVisible(false);
            }
        }

        JLabel getLabelForTests() {
            return label;
        }

        JProgressBar getProgressBarForTests() {
            return progressBar;
        }
    }
}
