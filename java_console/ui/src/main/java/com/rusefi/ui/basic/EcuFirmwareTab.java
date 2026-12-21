package com.rusefi.ui.basic;

import com.rusefi.ui.widgets.JoinedButtons;
import com.rusefi.ui.widgets.ToolbarStrip;

import javax.swing.*;
import java.awt.*;

/**
 * [tag:ecu_firmware_card] The ECU Firmware tab, the same in the startup window and the main console: one tab
 * title and one card layout (status summary, then any extra sections, then the Activity log). Each window
 * used to build its own card under its own tab name ("Update ECU firmware" and "Device"), and the two drifted
 * apart. Both windows call {@link #createCard}; change the layout here, not in StartupFrame or DevicePane.
 * The card is about the ECU only: settings of the rusEFI Tuner itself do not belong in it.
 */
public final class EcuFirmwareTab {
    public static final String TITLE = "ECU Firmware";
    /** Tab titles of earlier versions, still found in saved tab selections and tab orders. */
    private static final String[] LEGACY_TITLES = {"Device", "Update ECU firmware"};
    public static final String CARD_TITLE = "ECU firmware";
    public static final String ACTIVITY = "Activity";
    public static final String COPY_LOG = "Copy log";

    private EcuFirmwareTab() {
    }

    /** The current title for a tab title saved by an earlier version, so saved selections and orders survive. */
    public static String currentTitle(String savedTitle) {
        for (String legacy : LEGACY_TITLES) {
            if (legacy.equals(savedTitle)) {
                return TITLE;
            }
        }
        return savedTitle;
    }

    /**
     * Builds the card: {@code summary} first, each of {@code extraSections} below it, then the Activity log
     * that shows while {@code statusPanel} has something to report.
     */
    public static FirmwareUpdateCard createCard(JComponent summary, StatusPanelWithProgressBar statusPanel,
                                                JComponent... extraSections) {
        FirmwareUpdateCard card = FirmwareUpdateCard.create(CARD_TITLE);
        card.add(summary);
        for (JComponent section : extraSections) {
            card.add(Box.createVerticalStrut(24));
            card.add(section);
        }
        card.add(Box.createVerticalStrut(28));

        JButton copyLog = new JButton(COPY_LOG);
        copyLog.setToolTipText("Copy the whole log, e.g. to paste into a support request");
        copyLog.addActionListener(e -> statusPanel.copyLogToClipboard());
        JPanel activity = new JPanel(new BorderLayout(0, 10));
        activity.setOpaque(false);
        activity.add(ToolbarStrip.header(ACTIVITY, new JoinedButtons(copyLog)), BorderLayout.NORTH);
        activity.add(statusPanel.getContent(), BorderLayout.CENTER);
        statusPanel.setActivityVisibilityListener(visible -> {
            activity.setVisible(visible);
            card.revalidate();
        });
        activity.setVisible(statusPanel.isActivityVisible());
        card.add(activity);
        return card;
    }
}
