package com.rusefi.ui.basic;

/**
 * User-facing words for the rusEFI Tuner updating itself, shared by the startup window, the main window, their
 * pop-ups and the menu. [tag:tuner_vs_ecu_update_wording] Always say "rusEFI Tuner" or "tuner", never
 * "application", which users read as either program: this update never touches the ECU, and the ECU firmware
 * card names only the ECU.
 */
public final class TunerUpdateText {
    public static final String AVAILABLE = "A new rusEFI Tuner version is available. It doesn't change your ECU.";
    public static final String DOWNLOADING = "Downloading the rusEFI Tuner update…";
    public static final String INSTALLED =
        "rusEFI Tuner update installed. Restart the tuner to finish. Your ECU isn't affected.";
    public static final String FAILED = "Couldn't update the rusEFI Tuner. Check your internet connection and try again.";

    public static final String DOWNLOAD = "Download";
    public static final String LATER = "Later";
    public static final String RESTART = "Restart tuner";
    public static final String TRY_AGAIN = "Try again";
    public static final String BUTTON_HINT = "Updates the rusEFI Tuner on this computer. Your ECU isn't changed.";

    public static final String AVAILABLE_TITLE = "rusEFI Tuner update available";
    public static final String INSTALLED_TITLE = "rusEFI Tuner update installed";

    public static final String MENU_UPDATE_SOFTWARE = "Update Software";

    /** The Help menu's one item; it opens the rusEFI Tuner window, where updates are checked and installed. */
    public static final String MENU_HELP = "Help";
    public static final String MENU_ABOUT = "About rusEFI Tuner…";

    /** Badge after the tuner's name in the title bar: short, since the name already says which program. */
    public static final String BADGE_AVAILABLE = "● Update available";
    public static final String BADGE_DOWNLOADING = "Downloading update…";
    public static final String BADGE_RESTART = "↻ Restart to update";
    public static final String BADGE_FAILED = "! Update failed";
    public static final String BUTTON_TOOLTIP = "rusEFI Tuner version, updates and auto-update. Never changes your ECU.";

    /** The rusEFI Tuner window, opened by the product name in the title bar and the Help menu. */
    public static final String WINDOW_TITLE = "rusEFI Tuner";
    public static final String WINDOW_ABOUT = "This is the program on this computer. Updating it never changes your ECU.";
    public static final String WINDOW_CHECKING = "Checking for a new rusEFI Tuner version…";
    public static final String WINDOW_NOTHING_TO_DO = "No rusEFI Tuner update to install right now.";
    public static final String INSTALLED_VERSION = "Installed version";
    public static final String CHANNEL = "Channel";
    public static final String AUTO_UPDATE = "Update the rusEFI Tuner automatically when it starts";
    public static final String AUTO_UPDATE_HINT =
        "Installs a new tuner version while the tuner opens and asks about updates found later. Never changes your ECU.";
    public static final String CLOSE = "Close";
    public static final String CHECK = "Check for updates";

    private TunerUpdateText() {
    }
}
