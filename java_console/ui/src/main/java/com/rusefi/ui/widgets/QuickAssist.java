package com.rusefi.ui.widgets;

import com.devexperts.logging.Logging;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static com.devexperts.logging.Logging.getLogging;

/**
 * Opens Windows Quick Assist, the remote help app built into Windows 10 and 11, so someone helping
 * the user can see or control this screen. Windows only; callers check {@code OsUtil.isWindows()}.
 */
public class QuickAssist {
    private static final Logging log = getLogging(QuickAssist.class);

    public static final String TITLE = "Windows Quick Assist";
    public static final String TOOLTIP = "<html>Open Windows Quick Assist so someone helping you can see or control this screen.<br>"
        + "Only share the code with someone you trust.</html>";

    static final String URI = "ms-quick-assist:";
    static final String STORE_URI = "ms-windows-store://pdp/?productid=9P7BP5VNWKX5";

    enum Launch {
        /** current Quick Assist, a Store app registered for {@link #URI} */
        URI,
        /** the older Quick Assist shipped in System32 */
        LEGACY_EXE,
        /** not installed, for example removed on a managed or stripped-down Windows */
        NOT_INSTALLED
    }

    static Launch chooseLaunch(boolean uriRegistered, boolean legacyExeExists) {
        if (uriRegistered) {
            return Launch.URI;
        }
        return legacyExeExists ? Launch.LEGACY_EXE : Launch.NOT_INSTALLED;
    }

    public static JMenuItem createMenuItem(Component parent) {
        JMenuItem item = new JMenuItem(TITLE);
        item.setMnemonic('Q');
        item.setToolTipText(TOOLTIP);
        item.addActionListener(e -> open(parent));
        return item;
    }

    public static JButton createButton(Component parent) {
        JButton button = new JButton("Open Quick Assist");
        button.setToolTipText(TOOLTIP);
        button.addActionListener(e -> open(parent));
        return button;
    }

    /** Checks off the event thread, since the registry query starts a process. */
    public static void open(Component parent) {
        Thread thread = new Thread(() -> {
            Launch launch = chooseLaunch(isUriRegistered(), legacyExe().isFile());
            log.info("Opening Quick Assist: " + launch);
            try {
                switch (launch) {
                    case URI:
                        start(URI);
                        return;
                    case LEGACY_EXE:
                        new ProcessBuilder(legacyExe().getAbsolutePath()).start();
                        return;
                    case NOT_INSTALLED:
                        SwingUtilities.invokeLater(() -> offerStore(parent));
                        return;
                }
            } catch (IOException e) {
                log.error("Could not open Quick Assist", e);
                SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(parent,
                    "Could not open Quick Assist: " + e.getMessage(), TITLE, JOptionPane.ERROR_MESSAGE));
            }
        }, "QuickAssist");
        thread.setDaemon(true);
        thread.start();
    }

    private static void offerStore(Component parent) {
        Object[] options = {"Open Microsoft Store", "Cancel"};
        int choice = JOptionPane.showOptionDialog(parent,
            "Quick Assist is not installed on this computer.\nYou can get it free from the Microsoft Store.",
            TITLE, JOptionPane.DEFAULT_OPTION, JOptionPane.INFORMATION_MESSAGE, null, options, options[0]);
        if (choice != 0) {
            return;
        }
        try {
            start(STORE_URI);
        } catch (IOException e) {
            log.error("Could not open the Microsoft Store", e);
            JOptionPane.showMessageDialog(parent,
                "Could not open the Microsoft Store: " + e.getMessage(), TITLE, JOptionPane.ERROR_MESSAGE);
        }
    }

    static List<String> startCommand(String uri) {
        // the empty argument is start's window title; without it a quoted target would be taken as the title
        return Arrays.asList("cmd", "/c", "start", "", uri);
    }

    private static void start(String uri) throws IOException {
        new ProcessBuilder(startCommand(uri)).start();
    }

    private static boolean isUriRegistered() {
        try {
            Process process = new ProcessBuilder("reg", "query", "HKCR\\ms-quick-assist")
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start();
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroy();
                // cannot tell; the URI is how current Windows opens it
                return true;
            }
            return process.exitValue() == 0;
        } catch (IOException e) {
            log.warn("Could not query the Quick Assist registration: " + e);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return true;
        }
    }

    private static File legacyExe() {
        String systemRoot = System.getenv().getOrDefault("SystemRoot", "C:\\Windows");
        return new File(systemRoot, "System32\\quickassist.exe");
    }
}
