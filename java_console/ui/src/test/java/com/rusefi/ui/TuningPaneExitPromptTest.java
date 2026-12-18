package com.rusefi.ui;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class TuningPaneExitPromptTest {
    @Test
    void cleanTuneDoesNotPrompt() {
        assertEquals(TuningPane.ExitPrompt.NONE, TuningPane.exitPrompt(false, true, false));
        assertEquals(TuningPane.ExitPrompt.NONE, TuningPane.exitPrompt(false, false, false));
    }

    @Test
    void dirtyTuneOffersAvailablePersistenceAction() {
        assertEquals(TuningPane.ExitPrompt.BURN, TuningPane.exitPrompt(true, true, false));
        assertEquals(TuningPane.ExitPrompt.SAVE, TuningPane.exitPrompt(true, false, false));
        assertEquals(TuningPane.ExitPrompt.SAVE, TuningPane.exitPrompt(true, true, true));
    }

    @Test
    void cancelDoesNothing() {
        AtomicInteger actions = new AtomicInteger();

        TuningPane.dispatchExitChoice(TuningPane.ExitPrompt.BURN, 2,
                callback -> actions.incrementAndGet(), callback -> actions.incrementAndGet(), actions::incrementAndGet);

        assertEquals(0, actions.get());
    }

    @Test
    void exitWithoutPersistingExitsImmediately() {
        AtomicInteger exits = new AtomicInteger();

        TuningPane.dispatchExitChoice(TuningPane.ExitPrompt.SAVE, 1,
                callback -> {}, callback -> {}, exits::incrementAndGet);

        assertEquals(1, exits.get());
    }

    @Test
    void persistenceControlsWhenExitRuns() {
        AtomicReference<Runnable> burnSuccess = new AtomicReference<>();
        AtomicReference<Runnable> saveSuccess = new AtomicReference<>();
        AtomicInteger exits = new AtomicInteger();

        TuningPane.dispatchExitChoice(TuningPane.ExitPrompt.BURN, 0,
                burnSuccess::set, callback -> {}, exits::incrementAndGet);
        TuningPane.dispatchExitChoice(TuningPane.ExitPrompt.SAVE, 0,
                callback -> {}, saveSuccess::set, exits::incrementAndGet);

        assertEquals(0, exits.get());
        burnSuccess.get().run();
        saveSuccess.get().run();
        assertEquals(2, exits.get());
    }

    /** [tag:tune_autosave] The case from user feedback: changes with no ECU and no tune file. */
    @Test
    void disconnectedChangesWithNoFileSayWhyAndThatTheyAreKept() {
        TuningPane.ExitWording wording = TuningPane.exitWording(false, false, false, false, false, null, true,
            "GT86 track car");
        assertEquals("The tune has unsaved changes.", wording.message);
        assertEquals("The ECU is not connected, so they are not burned, and the tune did not come from a file.",
            wording.detail);
        assertEquals("Kept as an autosave for GT86 track car, so you can get them back next time.", wording.note);
        assertEquals("Save Tune As… and Exit", wording.saveText, "there is no file yet: Save asks for one");
        assertEquals("Exit, Keep Changes for Next Time", wording.exitText);
    }

    @Test
    void changesNotKeptStillWarnThatExitingLosesThem() {
        TuningPane.ExitWording wording = TuningPane.exitWording(false, false, false, false, false, "C:/tunes/a.msq",
            false, "");
        assertEquals("The ECU is not connected, so they are not burned or saved.", wording.detail);
        assertNull(wording.note, "the autosave failed or there was nothing to keep");
        assertEquals("Save Tune and Exit", wording.saveText);
        assertEquals("Exit Without Saving", wording.exitText);
    }

    @Test
    void eachPromptSaysWhyTheChangesAreNotSafeYet() {
        TuningPane.ExitWording burn = TuningPane.exitWording(true, false, true, false, false, null, true, "");
        assertEquals("The tune has changes that have not been burned to the ECU.", burn.message);
        assertEquals("The ECU uses them until it is switched off, then goes back to its burned tune.", burn.detail);
        assertEquals("Burn to ECU and Exit", burn.saveText);
        assertEquals("Kept as an autosave, so you can get them back next time.", burn.note, "no Vehicle Name");

        assertEquals("Some are not written to the ECU yet either. Burn writes them first.",
            TuningPane.exitWording(true, true, true, false, false, null, true, "").detail);
        TuningPane.ExitWording offline = TuningPane.exitWording(false, false, false, false, true,
            "C:/tunes/street.msq", true, "");
        assertEquals("Save writes them back to street.msq.", offline.detail);
        assertEquals("Save and Exit", offline.saveText);
        assertEquals("They are burned to the ECU but not saved to a tune file.",
            TuningPane.exitWording(false, false, true, false, false, null, true, "").detail);
        assertEquals("A firmware update is running, so they cannot be burned now.",
            TuningPane.exitWording(false, false, false, true, false, null, true, "").detail);
    }

    /** [tag:tune_autosave] Burned but never saved to a file: nothing is at risk, so nothing is claimed as kept. */
    @Test
    void burnedButNotSavedToAFileSaysSoEvenAfterADisconnect() {
        TuningPane.ExitWording connected = TuningPane.exitWording(false, false, true, false, false, null, false, "",
            true);
        assertEquals("They are burned to the ECU but not saved to a tune file.", connected.detail);
        assertNull(connected.note);
        assertEquals("Exit Without Saving", connected.exitText);
        assertEquals("They are burned to the ECU but not saved to a tune file.",
            TuningPane.exitWording(false, false, false, false, false, null, false, "", true).detail,
            "the ECU went away, but it has them");
    }

    /** A connected tune burned to the ECU but never saved to a file: the ECU keeps it, nothing to ask. */
    @Test
    void aBurnedTuneNotInAFileExitsWithoutAsking() {
        assertEquals(TuningPane.ExitPrompt.NONE, TuningPane.exitPrompt(true, false, false, true));
        assertEquals(TuningPane.ExitPrompt.BURN, TuningPane.exitPrompt(true, true, false, true));
        assertEquals(TuningPane.ExitPrompt.BURN, TuningPane.exitPrompt(true, false, true, false));
        assertEquals(TuningPane.ExitPrompt.SAVE, TuningPane.exitPrompt(false, true, false, true), "offline or gone");
        assertEquals(TuningPane.ExitPrompt.NONE, TuningPane.exitPrompt(true, false, false, false));
    }

    /** [tag:exit_confirm] "Close rusEFI Tuner?" when nothing would be lost. */
    @Test
    void theCloseConfirmationSaysHowThingsStand() {
        java.time.LocalDate today = java.time.LocalDate.of(2026, 12, 18);
        TuningPane.CloseWording burned = TuningPane.closeWording(true,
            java.time.LocalDateTime.of(2026, 12, 18, 22, 49), false, null, today);
        assertEquals("Everything is burned to the ECU. Last burn 22:49.", burned.status);
        assertEquals("The tune is not saved to a file. The ECU keeps it, and File › Restore Points has what each "
            + "burn replaced.", burned.detail);
        assertEquals(TuningPane.SAVE_AS_AND_EXIT, burned.saveText);

        assertEquals("Everything is burned to the ECU. Last burn 17 Dec 22:49.", TuningPane.closeWording(true,
            java.time.LocalDateTime.of(2026, 12, 17, 22, 49), true, "car.msq", today).status);
        TuningPane.CloseWording inFile = TuningPane.closeWording(true, null, true, "car.msq", today);
        assertEquals("Nothing changed since the tune was read from the ECU.", inFile.status);
        assertNull(inFile.detail);
        assertNull(inFile.saveText, "a file holds it already");
        assertEquals("The tune is not saved to a file. The ECU keeps it.",
            TuningPane.closeWording(true, null, false, null, today).detail);

        TuningPane.CloseWording offline = TuningPane.closeWording(false, null, true, "C:/tunes/car.msq", today);
        assertEquals("Saved to car.msq.", offline.status);
        assertNull(offline.saveText);
    }
}
