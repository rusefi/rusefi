package com.rusefi.ui.basic;

import com.rusefi.autoupdate.Autoupdate;
import com.rusefi.ui.util.UiUtils;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:tuner_vs_ecu_update_wording] The top-bar rusEFI Tuner button and its window: every state names the tuner, offers
 * at most one action, and the auto-update setting lives here rather than in the ECU Firmware card.
 */
class TunerUpdateButtonTest {
    private final CompletableFuture<Autoupdate.UpdateOutcome> check = new CompletableFuture<>();
    private final AtomicInteger checks = new AtomicInteger();
    private final AtomicReference<Autoupdate.UpdateOutcome> nextCheck =
        new AtomicReference<>(Autoupdate.UpdateOutcome.UP_TO_DATE);
    private final AtomicInteger installs = new AtomicInteger();
    private final AtomicReference<Consumer<Autoupdate.UpdateOutcome>> pendingInstall = new AtomicReference<>();
    private final SoftwareUpdateCoordinator coordinator = new SoftwareUpdateCoordinator(check,
        done -> {
            installs.incrementAndGet();
            pendingInstall.set(done);
        }, Runnable::run, Runnable::run, () -> true, () -> {
            checks.incrementAndGet();
            return nextCheck.get();
        });
    private final AtomicInteger restarts = new AtomicInteger();
    private final AtomicBoolean allowed = new AtomicBoolean(true);
    private final TunerUpdateWindow window = new TunerUpdateWindow(coordinator, "20261205", "master",
        restarts::incrementAndGet, allowed::get);
    private final TunerUpdateButton button = new TunerUpdateButton(coordinator, window, "rusEFI tuner");

    @Test
    void quietWhileCheckingAndWhenThereIsNothingToDo() {
        assertEquals("rusEFI tuner", button.getText(), "reads like the plain title");
        assertNull(button.getBadge());
        assertEquals("neutral", button.getToneForTests());
        assertEquals(TunerUpdateText.WINDOW_CHECKING, window.getStatusTextForTests());
        assertFalse(window.getPrimaryButtonForTests().isVisible());

        check.complete(Autoupdate.UpdateOutcome.UP_TO_DATE);

        assertNull(button.getBadge());
        assertEquals(TunerUpdateText.WINDOW_NOTHING_TO_DO, window.getStatusTextForTests());
        assertEquals(TunerUpdateText.CHECK, window.getPrimaryButtonForTests().getText(),
            "with nothing to install, the window offers to check again");
    }

    @Test
    void availableUpdateIsABadgeAndTheWindowDownloadsIt() {
        check.complete(Autoupdate.UpdateOutcome.AVAILABLE);

        assertEquals(TunerUpdateText.BADGE_AVAILABLE, button.getBadge());
        assertEquals("accent", button.getToneForTests());
        assertEquals("rusEFI tuner: " + TunerUpdateText.BADGE_AVAILABLE, button.getText(),
            "the badge is read together with the tuner's name");
        assertEquals(TunerUpdateText.AVAILABLE, window.getStatusTextForTests());
        JButton primary = window.getPrimaryButtonForTests();
        assertTrue(primary.isVisible());
        assertEquals(TunerUpdateText.DOWNLOAD, primary.getText());

        primary.doClick();

        assertEquals(1, installs.get());
        assertEquals(TunerUpdateText.BADGE_DOWNLOADING, button.getBadge());
        assertEquals(TunerUpdateText.DOWNLOADING, window.getStatusTextForTests());
        assertFalse(primary.isVisible(), "nothing to click while it downloads");
    }

    @Test
    void installedUpdateAsksForARestartOnlyFromTheWindow() {
        check.complete(Autoupdate.UpdateOutcome.AVAILABLE);
        coordinator.install();
        pendingInstall.get().accept(Autoupdate.UpdateOutcome.UPDATED);

        assertEquals(TunerUpdateText.BADGE_RESTART, button.getBadge());
        assertEquals("connected", button.getToneForTests());
        assertEquals(TunerUpdateText.INSTALLED, window.getStatusTextForTests());
        assertEquals(0, restarts.get(), "the update alone never restarts the tuner");
        JButton primary = window.getPrimaryButtonForTests();
        assertEquals(TunerUpdateText.RESTART, primary.getText());

        primary.doClick();

        assertEquals(1, restarts.get());
    }

    @Test
    void failedUpdateOffersTryAgain() {
        check.complete(Autoupdate.UpdateOutcome.FAILED);

        assertEquals(TunerUpdateText.BADGE_FAILED, button.getBadge());
        assertEquals("pending", button.getToneForTests());
        assertEquals(TunerUpdateText.FAILED, window.getStatusTextForTests());
        JButton primary = window.getPrimaryButtonForTests();
        assertEquals(TunerUpdateText.TRY_AGAIN, primary.getText());

        primary.doClick();

        assertEquals(1, installs.get());
    }

    @Test
    void ecuOperationHoldsTheTunerActionBack() {
        check.complete(Autoupdate.UpdateOutcome.AVAILABLE);
        allowed.set(false);
        window.refreshActions();
        assertFalse(window.getPrimaryButtonForTests().isEnabled());

        allowed.set(true);
        window.refreshActions();
        assertTrue(window.getPrimaryButtonForTests().isEnabled());
    }

    @Test
    void everyBadgeAndStatusNamesTheTunerNotTheApplication() {
        for (SoftwareUpdateCoordinator.State state : SoftwareUpdateCoordinator.State.values()) {
            String status = TunerUpdateWindow.statusText(state);
            assertTrue(status.contains("rusEFI Tuner"), state + ": " + status);
            assertFalse(status.toLowerCase().contains("application"), state + ": " + status);
        }
    }

    @Test
    void windowShowsVersionChannelAndTheAutoUpdateSettingAndSaysTheEcuIsUntouched() {
        List<String> texts = new java.util.ArrayList<>();
        for (java.awt.Component c : UiUtils.getAllComponents(window.getContentForTests())) {
            if (c instanceof JLabel) {
                texts.add(((JLabel) c).getText());
            } else if (c instanceof JTextArea) {
                texts.add(((JTextArea) c).getText());
            }
        }
        assertTrue(texts.contains("20261205"), texts.toString());
        assertTrue(texts.contains("master"), texts.toString());
        assertTrue(texts.contains(TunerUpdateText.WINDOW_ABOUT), texts.toString());
        assertEquals(TunerUpdateText.AUTO_UPDATE, window.getAutoUpdateCheckBoxForTests().getText());
    }

    @Test
    void helpMenuHasOnlyAboutBecauseTheWindowHoldsTheUpdates() {
        JMenu help = button.createHelpMenu();
        assertEquals(TunerUpdateText.MENU_HELP, help.getText());
        assertEquals(1, help.getItemCount(), "a second item would open the same window");
        assertEquals(TunerUpdateText.MENU_ABOUT, help.getItem(0).getText());
    }

    @Test
    void badgeWidensTheButtonAndIsNotAWindowDragArea() {
        int plain = button.getPreferredSize().width;
        check.complete(Autoupdate.UpdateOutcome.AVAILABLE);
        assertTrue(button.getPreferredSize().width > plain);
        assertEquals(Boolean.FALSE,
            button.getClientProperty(com.formdev.flatlaf.FlatClientProperties.COMPONENT_TITLE_BAR_CAPTION));
    }

    @Test
    void checkingAgainFindsANewVersionWithoutAnotherPopup() {
        check.complete(Autoupdate.UpdateOutcome.UP_TO_DATE);
        nextCheck.set(Autoupdate.UpdateOutcome.AVAILABLE);

        window.getPrimaryButtonForTests().doClick();

        assertEquals(1, checks.get());
        assertEquals(SoftwareUpdateCoordinator.State.AVAILABLE_DEFERRED, coordinator.getState(),
            "the user is already looking at the window, so no session pop-up");
        assertEquals(TunerUpdateText.BADGE_AVAILABLE, button.getBadge());
        assertEquals(TunerUpdateText.DOWNLOAD, window.getPrimaryButtonForTests().getText());
    }

    @Test
    void checksAgainOnlyWhenThereIsNothingElseToDo() {
        coordinator.checkAgain();
        assertEquals(0, checks.get(), "not while the launch check still runs");

        check.complete(Autoupdate.UpdateOutcome.UP_TO_DATE);
        nextCheck.set(Autoupdate.UpdateOutcome.AVAILABLE);
        coordinator.checkAgain();
        assertEquals(1, checks.get());

        coordinator.checkAgain();
        assertEquals(1, checks.get(), "no new check while something else is going on");
    }

    @Test
    void windowContentIsTallEnoughForItsWrappedTextTheFirstTime() {
        JPanel content = window.getContentForTests();
        TunerUpdateWindow.settle(content);
        content.setSize(content.getPreferredSize());
        content.doLayout();
        for (java.awt.Component c : UiUtils.getAllComponents(content)) {
            if (c instanceof JTextArea && c.isVisible()) {
                assertTrue(c.getHeight() >= c.getPreferredSize().height,
                    "not squeezed: " + ((JTextArea) c).getText());
            }
        }
    }
}
