package com.rusefi.ui.console;

import com.rusefi.core.RusEfiSignature;
import com.rusefi.core.net.PropertiesHolder;
import com.rusefi.io.ConnectionStatusValue;
import org.junit.jupiter.api.Test;

import javax.swing.Icon;
import javax.swing.JMenuItem;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.time.Instant;
import java.util.Properties;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class MainFrameUpdateCheckTest {

    @Test
    public void ecuDateTimeIsUtcRegardlessOfSystemTimezone() {
        TimeZone previous = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"));
            assertEquals("2024-01-02T00:30:00",
                MainFrame.formatEcuDateTime(Instant.parse("2024-01-02T00:30:00Z")));
        } finally {
            TimeZone.setDefault(previous);
        }
    }

    // ECU signature: rusEFI development.2026.05.09.uaefi_pro.4226383888
    private static final RusEfiSignature ECU_SIG = new RusEfiSignature(
        "development", "2026", "05", "09", "uaefi_pro", "4226383888", false
    );

    @Test
    public void nullEcuSigReturnsFalse() {
        assertFalse(MainFrame.needsFirmwareUpdate(null, "rusefi_development_2026-05-09_uaefi_pro_4226383888_8849742d4267db6407b1400ae917a1ed39795d32_update.srec"));
    }

    @Test
    public void nullSrecNameReturnsFalse() {
        assertFalse(MainFrame.needsFirmwareUpdate(ECU_SIG, null));
    }

    @Test
    public void unparseableSrecNameReturnsFalse() {
        assertFalse(MainFrame.needsFirmwareUpdate(ECU_SIG, "garbage.srec"));
    }

    @Test
    public void checkResultDistinguishesUnavailableFromUpToDate() {
        assertEquals(MainFrame.FirmwareUpdateCheckResult.UNABLE_TO_CHECK,
            MainFrame.firmwareUpdateCheckResult(null, "firmware.srec"));
        assertEquals(MainFrame.FirmwareUpdateCheckResult.UNABLE_TO_CHECK,
            MainFrame.firmwareUpdateCheckResult(ECU_SIG, null));
        assertEquals(MainFrame.FirmwareUpdateCheckResult.UNABLE_TO_CHECK,
            MainFrame.firmwareUpdateCheckResult(ECU_SIG, "garbage.srec"));

        String matching = "rusefi_development_2026-05-09_uaefi_pro_4226383888_8849742d4267db6407b1400ae917a1ed39795d32_update.srec";
        String different = "rusefi_development_2026-05-09_uaefi_pro_9999999999_8849742d4267db6407b1400ae917a1ed39795d32_update.srec";
        assertEquals(MainFrame.FirmwareUpdateCheckResult.UP_TO_DATE,
            MainFrame.firmwareUpdateCheckResult(ECU_SIG, matching));
        assertEquals(MainFrame.FirmwareUpdateCheckResult.AVAILABLE,
            MainFrame.firmwareUpdateCheckResult(ECU_SIG, different));
    }

    @Test
    public void firmwareCheckRequiresFullyConnectedState() {
        assertFalse(MainFrame.isFirmwareUpdateConnectionReady(ConnectionStatusValue.NOT_CONNECTED));
        assertFalse(MainFrame.isFirmwareUpdateConnectionReady(ConnectionStatusValue.LOADING));
        assertTrue(MainFrame.isFirmwareUpdateConnectionReady(ConnectionStatusValue.CONNECTED));
    }

    @Test
    public void supportOwnerDoesNotSendAutomaticDateCommand() {
        Properties shared = PropertiesHolder.INSTANCE.getProperties();
        String previousUrl = shared.getProperty("support_relay_url");
        String previousOverride = System.getProperty("rusefi.supportRelayUrl");
        try {
            System.clearProperty("rusefi.supportRelayUrl");
            shared.setProperty("support_relay_url", "");
            assertTrue(MainFrame.shouldSyncEcuTime());
            shared.setProperty("support_relay_url", "http://localhost:8798");
            assertFalse(MainFrame.shouldSyncEcuTime());
        } finally {
            if (previousUrl == null) {
                shared.remove("support_relay_url");
            } else {
                shared.setProperty("support_relay_url", previousUrl);
            }
            if (previousOverride == null) {
                System.clearProperty("rusefi.supportRelayUrl");
            } else {
                System.setProperty("rusefi.supportRelayUrl", previousOverride);
            }
        }
    }

    @Test
    public void installerAnnouncementRequiresExtractedPublicWindowsBundleAndCompatibleLiveTarget() {
        String compatibility = "uaefi, proteus_f7";
        String installerUrl = "https://example.test/universal-updater.exe";

        assertTrue(MainFrame.shouldAnnounceInstaller(
            true, true, true, true, true, false, "PROTEUS_F7", compatibility, installerUrl));
        assertFalse(MainFrame.shouldAnnounceInstaller(
            false, true, true, true, true, false, "proteus_f7", compatibility, installerUrl));
        assertFalse(MainFrame.shouldAnnounceInstaller(
            true, false, true, true, true, false, "proteus_f7", compatibility, installerUrl));
        assertFalse(MainFrame.shouldAnnounceInstaller(
            true, true, false, true, true, false, "proteus_f7", compatibility, installerUrl));
        assertFalse(MainFrame.shouldAnnounceInstaller(
            true, true, true, false, true, false, "proteus_f7", compatibility, installerUrl));
        assertFalse(MainFrame.shouldAnnounceInstaller(
            true, true, true, true, false, false, "proteus_f7", compatibility, installerUrl));
        assertFalse(MainFrame.shouldAnnounceInstaller(
            true, true, true, true, true, true, "proteus_f7", compatibility, installerUrl));
        assertFalse(MainFrame.shouldAnnounceInstaller(
            true, true, true, true, true, false, "hellen121nissan", compatibility, installerUrl));
        assertFalse(MainFrame.shouldAnnounceInstaller(
            true, true, true, true, true, false, "proteus_f7", compatibility, ""));
    }

    @Test
    public void newFormatSameHashReturnsFalse() {
        // SREC numeric hash matches ECU numeric hash → no update needed
        String srec = "rusefi_development_2026-05-09_uaefi_pro_4226383888_8849742d4267db6407b1400ae917a1ed39795d32_update.srec";
        assertFalse(MainFrame.needsFirmwareUpdate(ECU_SIG, srec));
    }

    @Test
    public void newFormatDifferentHashReturnsTrue() {
        // SREC numeric hash differs from ECU numeric hash → update needed
        String srec = "rusefi_development_2026-05-09_uaefi_pro_9999999999_8849742d4267db6407b1400ae917a1ed39795d32_update.srec";
        assertTrue(MainFrame.needsFirmwareUpdate(ECU_SIG, srec));
    }

    @Test
    public void anotherBranchIsNotAnOrdinaryUpdate() {
        // An ordinary update preserves the ECU branch, regardless of the console's channel.
        String srec = "rusefi_lts-26lima_2026-05-09_uaefi_pro_9999999999_hash_update.srec";
        assertEquals(MainFrame.FirmwareUpdateCheckResult.UNABLE_TO_CHECK,
            MainFrame.firmwareUpdateCheckResult(ECU_SIG, srec));
    }

    @Test
    public void anotherBoardIsNotAnOrdinaryUpdate() {
        // A different build for another board must not enable the ordinary update action.
        String srec = "rusefi_development_2026-05-09_other_board_9999999999_hash_update.srec";
        assertEquals(MainFrame.FirmwareUpdateCheckResult.UNABLE_TO_CHECK,
            MainFrame.firmwareUpdateCheckResult(ECU_SIG, srec));
    }

    @Test
    public void branchAliasesAndObfuscatedArtifactsUseTheSameUpdateRules() {
        assertEquals(MainFrame.FirmwareUpdateCheckResult.UP_TO_DATE,
            MainFrame.firmwareUpdateCheckResult(ECU_SIG,
                "rusefi-master_2026-05-09_uaefi_pro_4226383888_hash_obfuscated.srec"));
        RusEfiSignature lima = new RusEfiSignature(
            "lts-26lima", "2026", "11", "11", "test_board", "123", false);
        assertEquals(MainFrame.FirmwareUpdateCheckResult.AVAILABLE,
            MainFrame.firmwareUpdateCheckResult(lima,
                "rusefi-lts-26lima_2026-11-11_test_board_456_hash_obfuscated.srec"));
        assertEquals(MainFrame.FirmwareUpdateCheckResult.UNABLE_TO_CHECK,
            MainFrame.firmwareUpdateCheckResult(lima,
                "rusefi-master_2026-11-11_test_board_456_hash_obfuscated.srec"));
    }

    @Test
    public void namedDfuImagesUseTheirOwnBoardAndBranch() {
        assertEquals(MainFrame.FirmwareUpdateCheckResult.AVAILABLE,
            MainFrame.firmwareUpdateCheckResult(ECU_SIG,
                "rusefi_development_2026-05-09_uaefi_pro_9999999999_hash.bin"));
        assertEquals(MainFrame.FirmwareUpdateCheckResult.UNABLE_TO_CHECK,
            MainFrame.firmwareUpdateCheckResult(ECU_SIG,
                "rusefi_lts-26lima_2026-05-09_uaefi_pro_9999999999_hash.bin"));
        assertEquals(MainFrame.FirmwareUpdateCheckResult.UNABLE_TO_CHECK,
            MainFrame.firmwareUpdateCheckResult(ECU_SIG, "rusefi.bin"));
    }

    @Test
    public void newFormatSameDateDifferentHashReturnsTrue() {
        // Even if dates match, different numeric hash means different build → update needed
        String srec = "rusefi_development_2026-05-09_uaefi_pro_1111111111_8849742d4267db6407b1400ae917a1ed39795d32_update.srec";
        assertTrue(MainFrame.needsFirmwareUpdate(ECU_SIG, srec));
    }

    @Test
    public void legacyFormatSameDateReturnsFalse() {
        // Legacy 4-part srec, same date as ECU → no update needed
        RusEfiSignature ecuSig = new RusEfiSignature(
            "development", "2026", "05", "09", "all", null, false
        );
        String srec = "rusefi_development_2026-05-09_8849742d4267db6407b1400ae917a1ed39795d32_update.srec";
        assertFalse(MainFrame.needsFirmwareUpdate(ecuSig, srec));
    }

    @Test
    public void legacyFormatDifferentDateReturnsTrue() {
        // Legacy 4-part srec, date differs from ECU → update needed
        RusEfiSignature ecuSig = new RusEfiSignature(
            "development", "2026", "05", "09", "all", null, false
        );
        String srec = "rusefi_development_2026-05-10_8849742d4267db6407b1400ae917a1ed39795d32_update.srec";
        assertTrue(MainFrame.needsFirmwareUpdate(ecuSig, srec));
    }

    @Test
    public void legacyFormatDifferentMonthReturnsTrue() {
        RusEfiSignature ecuSig = new RusEfiSignature(
            "development", "2026", "04", "09", "all", null, false
        );
        String srec = "rusefi_development_2026-05-09_8849742d4267db6407b1400ae917a1ed39795d32_update.srec";
        assertTrue(MainFrame.needsFirmwareUpdate(ecuSig, srec));
    }

    @Test
    public void newFormatWithoutUpdateSuffix() {
        // SREC name without _update suffix should still parse correctly
        String srec = "rusefi_development_2026-05-09_uaefi_pro_4226383888_8849742d4267db6407b1400ae917a1ed39795d32.srec";
        assertFalse(MainFrame.needsFirmwareUpdate(ECU_SIG, srec));
    }

    @Test
    public void menuIconsLoadAtExpectedSize() {
        String[] icons = {"folder-open", "floppy", "logout", "refresh", "controller", "player-play", "player-stop"};
        for (String name : icons) {
            Icon icon = MainFrame.loadMenuIcon(name);
            assertNotNull(icon, name + " should load");
            assertEquals(18, icon.getIconWidth(), name + " icon width");
            assertEquals(18, icon.getIconHeight(), name + " icon height");
        }
    }

    @Test
    public void firmwareCheckMessageUsesAvailableWidth() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MainFrame.FrameOverlay overlay = new MainFrame.FrameOverlay("Checking ECU firmware...", Color.DARK_GRAY,
                new MainFrame.OverlayAction("Update ECU Firmware", 'U', () -> {}),
                new MainFrame.OverlayAction("Close", 'C', () -> {}));
            overlay.setActionVisible(0, false);
            overlay.setMessage("Unable to check ECU firmware", Color.RED);
            Container content = (Container) overlay.getComponent(0);
            JTextPane message = (JTextPane) content.getComponent(0);
            for (int width : new int[]{800, 1280, 1916}) {
                overlay.setSize(width, 600);
                layoutRecursively(overlay);
                assertTrue(message.getWidth() >= width - 100, "Message should use the available window width");
                assertTrue(message.getWidth() >= message.getFontMetrics(message.getFont()).stringWidth(message.getText()),
                    "The firmware check error should fit on one line");
                assertTrue(message.getHeight() >= message.getFontMetrics(message.getFont()).getHeight());
                assertTrue(content.getY() >= 0);
                assertTrue(content.getY() + content.getHeight() <= overlay.getHeight(), "Actions should remain on screen");
            }
        });
    }

    private static void layoutRecursively(Container container) {
        container.doLayout();
        for (Component component : container.getComponents()) {
            if (component instanceof Container) {
                layoutRecursively((Container) component);
            }
        }
    }

    @Test
    public void overlayShowsExplicitResultsAndActions() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicBoolean updateClicked = new AtomicBoolean();
            AtomicBoolean closeClicked = new AtomicBoolean();
            MainFrame.FrameOverlay overlay = new MainFrame.FrameOverlay("Checking ECU firmware...", Color.DARK_GRAY,
                new MainFrame.OverlayAction("Update ECU Firmware", 'U', () -> updateClicked.set(true)),
                new MainFrame.OverlayAction("Close", 'C', () -> closeClicked.set(true)));
            overlay.setActionVisible(0, false);

            assertEquals("Checking ECU firmware...", overlay.getMessageForUnitTest());
            assertFalse(overlay.isActionVisibleForUnitTest(0));
            assertTrue(overlay.isActionVisibleForUnitTest(1));

            overlay.setMessage("ECU firmware update available", Color.GREEN);
            overlay.setActionVisible(0, true);
            assertEquals("ECU firmware update available", overlay.getMessageForUnitTest());
            assertTrue(overlay.isActionVisibleForUnitTest(0));
            assertTrue(overlay.isActionVisibleForUnitTest(1));
            overlay.actionForUnitTest(0);
            assertTrue(updateClicked.get());

            overlay.setMessage("ECU already matches the local firmware image", Color.GREEN);
            overlay.setActionVisible(0, false);
            assertEquals("ECU already matches the local firmware image", overlay.getMessageForUnitTest());
            assertFalse(overlay.isActionVisibleForUnitTest(0));
            assertTrue(overlay.isActionVisibleForUnitTest(1));

            overlay.setMessage("Unable to check ECU firmware", Color.RED);
            assertEquals("Unable to check ECU firmware", overlay.getMessageForUnitTest());
            assertFalse(overlay.isActionVisibleForUnitTest(0));
            assertTrue(overlay.isActionVisibleForUnitTest(1));
            overlay.actionForUnitTest(1);
            assertTrue(closeClicked.get());
        });
    }

    @Test
    public void connectionFailureOverlayShowsDownloadOnlyWhenAvailable() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicBoolean downloadClicked = new AtomicBoolean();
            AtomicBoolean closeClicked = new AtomicBoolean();
            MainFrame.FrameOverlay overlay = new MainFrame.FrameOverlay("Connection failed", Color.DARK_GRAY,
                new MainFrame.OverlayAction("Open Download Page", 'O', () -> downloadClicked.set(true)),
                new MainFrame.OverlayAction("Close", 'C', () -> closeClicked.set(true)));

            assertEquals("Connection failed", overlay.getMessageForUnitTest());
            assertTrue(overlay.isActionVisibleForUnitTest(0));
            overlay.actionForUnitTest(0);
            assertTrue(downloadClicked.get());
            overlay.actionForUnitTest(1);
            assertTrue(closeClicked.get());

            overlay.setActionVisible(0, false);
            assertFalse(overlay.isActionVisibleForUnitTest(0));
        });
    }

    @Test
    public void unsavedTuneOverlayOffersSaveDiscardAndCancel() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicBoolean saveClicked = new AtomicBoolean();
            AtomicBoolean discardClicked = new AtomicBoolean();
            AtomicBoolean cancelClicked = new AtomicBoolean();
            MainFrame.FrameOverlay overlay = new MainFrame.FrameOverlay("The tune has unsaved changes.", Color.DARK_GRAY,
                new MainFrame.OverlayAction("Save and Exit", 'S', () -> saveClicked.set(true)),
                new MainFrame.OverlayAction("Exit Without Saving", 'E', () -> discardClicked.set(true)),
                new MainFrame.OverlayAction("Cancel", 'C', () -> cancelClicked.set(true)));

            assertEquals("The tune has unsaved changes.", overlay.getMessageForUnitTest());
            overlay.actionForUnitTest(0);
            overlay.actionForUnitTest(1);
            overlay.actionForUnitTest(2);
            assertTrue(saveClicked.get());
            assertTrue(discardClicked.get());
            assertTrue(cancelClicked.get());
        });
    }

    /** [tag:tune_autosave] File › Auto-save Offline Tune to Its File follows the setting both ways. */
    @Test
    public void autosaveOfflineFileMenuItemFollowsTheSetting() throws Exception {
        com.rusefi.ui.widgets.tune.TuneAutosaveSettings settings =
            new com.rusefi.ui.widgets.tune.TuneAutosaveSettings(new com.rusefi.core.preferences.storage.Node());
        javax.swing.JCheckBoxMenuItem[] item = new javax.swing.JCheckBoxMenuItem[1];
        SwingUtilities.invokeAndWait(() -> {
            item[0] = MainFrame.autosaveOfflineFileItem(settings);
            assertEquals(MainFrame.AUTOSAVE_OFFLINE_FILE_TEXT, item[0].getText());
            assertFalse(item[0].isSelected());
            item[0].doClick();
            assertTrue(settings.isOfflineFile());
            settings.setOfflineFile(false);
        });
        // the menu catches up on the EDT
        SwingUtilities.invokeAndWait(() -> assertFalse(item[0].isSelected()));
    }

    /** [tag:exit_confirm] File › Ask Before Closing follows the setting both ways, e.g. after "Don't ask again". */
    @Test
    public void askBeforeClosingMenuItemFollowsTheSetting() throws Exception {
        com.rusefi.ui.widgets.tune.ExitConfirmSettings settings =
            new com.rusefi.ui.widgets.tune.ExitConfirmSettings(new com.rusefi.core.preferences.storage.Node());
        javax.swing.JCheckBoxMenuItem[] item = new javax.swing.JCheckBoxMenuItem[1];
        SwingUtilities.invokeAndWait(() -> {
            item[0] = MainFrame.askBeforeClosingItem(settings);
            assertEquals(MainFrame.ASK_BEFORE_CLOSING_TEXT, item[0].getText());
            assertTrue(item[0].isSelected(), "on by default");
            settings.setAsk(false);
        });
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(item[0].isSelected(), "the box in the confirmation unticks the menu");
            item[0].doClick();
            assertTrue(settings.isAsk(), "and the menu turns it back on");
        });
    }
}
