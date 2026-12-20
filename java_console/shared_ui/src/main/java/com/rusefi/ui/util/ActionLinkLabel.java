package com.rusefi.ui.util;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/** A label that looks like a {@link URLLabel} link but runs an action of this application when clicked. */
public class ActionLinkLabel extends JLabel {
    private final String text;
    private final Runnable action;
    private static final int CONFIRMATION_MS = 2000;
    private String shownText;

    public ActionLinkLabel(String text, Runnable action) {
        this.text = text;
        this.action = action;
        shownText = text;
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        showText(true);
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                click();
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                showText(false);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                showText(true);
            }
        });
    }

    /** Runs the action, as a mouse click does. */
    public void click() {
        action.run();
    }

    /** The link text without the HTML that draws it. */
    public String getLinkText() {
        return text;
    }

    /** Shows {@code confirmation} in place of the link text for a moment, e.g. "Copied". */
    public void showConfirmation(String confirmation) {
        shownText = confirmation;
        showText(true);
        Timer restore = new Timer(CONFIRMATION_MS, e -> {
            shownText = text;
            showText(true);
        });
        restore.setRepeats(false);
        restore.start();
    }

    private void showText(boolean underlined) {
        setText(URLLabel.linkHtml(shownText, underlined));
    }
}
