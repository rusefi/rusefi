package com.rusefi.ui.console;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** [tag:tune_autosave] The small exit window: what it says, and that each button closes it before acting. */
class TuneExitDialogTest {
    @Test
    void theExitPromptSaysWhyAndThatTheChangesAreKept() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<String> ran = new ArrayList<>();
            TuneExitDialog dialog = new TuneExitDialog("The tune has unsaved changes.", "The ECU is not connected.",
                "Kept as an autosave.", "Save Tune As… and Exit", () -> ran.add("save"),
                "Exit, Keep Changes for Next Time", () -> ran.add("exit"), () -> ran.add("cancel"));
            assertEquals("The tune has unsaved changes.", dialog.getMessageForTests());
            assertEquals("The ECU is not connected.", dialog.getDetailForTests());
            assertEquals("Kept as an autosave.", dialog.getNoteForTests());
            assertEquals("Save Tune As… and Exit", dialog.getSaveButtonForTests().getText());
            assertEquals("Exit, Keep Changes for Next Time", dialog.getExitButtonForTests().getText());
            assertEquals(TuneExitDialog.CANCEL, dialog.getCancelButtonForTests().getText());

            dialog.getSaveButtonForTests().doClick();
            assertFalse(dialog.isOpen(), "closed before saving");
            assertEquals(List.of("save"), ran);
        });
    }

    @Test
    void cancelClosesAndRunsNothingElse() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<String> ran = new ArrayList<>();
            TuneExitDialog dialog = new TuneExitDialog("The tune has changes that have not been burned to the ECU.",
                "Why.", null, "Burn to ECU and Exit", () -> ran.add("burn"), "Exit Without Saving",
                () -> ran.add("exit"), () -> ran.add("cancel"));
            assertNull(dialog.getNoteForTests(), "no note when the changes are not kept");
            dialog.getCancelButtonForTests().doClick();
            assertFalse(dialog.isOpen());
            assertEquals(List.of("cancel"), ran);
        });
    }

    @Test
    void theBurnWaitHasOnlyCancel() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuneExitDialog wait = new TuneExitDialog(TuneExitDialog.BURN_WAIT_MESSAGE, TuneExitDialog.BURN_WAIT_DETAIL,
                null, null, null, null, null, () -> { });
            assertNull(wait.getSaveButtonForTests());
            assertNull(wait.getExitButtonForTests());
            assertTrue(wait.isOpen());
            wait.close();
            assertFalse(wait.isOpen(), "closed by the burn ending: Cancel's action does not run");
        });
    }

    @Test
    void theTextWrapsInsteadOfWideningTheWindow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            TuneExitDialog dialog = new TuneExitDialog("The tune has unsaved changes.",
                "The ECU is not connected, so they are not burned, and the tune did not come from a file.",
                "Kept as an autosave for a car with quite a long name, so you can get them back next time.",
                "Save Tune As… and Exit", () -> { }, "Exit, Keep Changes for Next Time", () -> { }, () -> { });
            com.rusefi.ui.basic.TunerUpdateWindow.settle(dialog.getContentForTests());
            int width = dialog.getContentForTests().getPreferredSize().width;
            assertTrue(width < 700, "a small window: " + width);
        });
    }

    /** [tag:exit_confirm] */
    @Test
    void theCloseConfirmationCarriesDontAskAgainToTheExitButton() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<String> ran = new ArrayList<>();
            TuneExitDialog[] dialog = new TuneExitDialog[1];
            dialog[0] = new TuneExitDialog(TuneExitDialog.CLOSE_MESSAGE, "The tune is not saved to a file.",
                "Everything is burned to the ECU. Last burn 22:49.", TuneExitDialog.EXIT,
                () -> ran.add("exit " + dialog[0].isDontAskSelected()), "Save Tune As… and Exit",
                () -> ran.add("save"), () -> ran.add("cancel")).noteFirst().withDontAsk();
            assertEquals(TuneExitDialog.EXIT, dialog[0].getSaveButtonForTests().getText(), "Exit is the default");
            assertEquals('E', dialog[0].getSaveButtonForTests().getMnemonic());
            assertEquals('S', dialog[0].getExitButtonForTests().getMnemonic());
            assertEquals(TuneExitDialog.DONT_ASK_TIP, dialog[0].getDontAskForTests().getToolTipText(),
                "says where to turn it back on");
            assertFalse(dialog[0].isDontAskSelected(), "not ticked unless chosen");
            dialog[0].getDontAskForTests().doClick();
            dialog[0].getSaveButtonForTests().doClick();
            assertEquals(List.of("exit true"), ran);
        });
    }
}
