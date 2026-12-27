package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.lang.reflect.InvocationTargetException;

import static org.junit.jupiter.api.Assertions.*;

/** What the window's update every second does to a text the tuner reads. */
class VeDetailsWindowTest {
    private JTextArea area;
    private JScrollPane scroll;

    private static String text(String first) {
        StringBuilder text = new StringBuilder(first);
        for (int i = 0; i < 100; i++) {
            text.append("\nLine ").append(i);
        }
        return text.toString();
    }

    private static void layoutAll(Component c) {
        c.doLayout();
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) {
                layoutAll(child);
            }
        }
    }

    /** One update, then what Swing puts off until after it: the caret scrolls the view in a later event. */
    private void update(String text) throws InterruptedException, InvocationTargetException {
        SwingUtilities.invokeAndWait(() -> VeDetailsWindow.show(area, text));
        for (int i = 0; i < 4; i++) {
            SwingUtilities.invokeAndWait(() -> layoutAll(scroll));
        }
    }

    @Test
    void anUnchangedTextStaysWhereItWasScrolledTo() throws InterruptedException, InvocationTargetException {
        SwingUtilities.invokeAndWait(() -> {
            area = new JTextArea(10, 40);
            area.setEditable(false);
            area.setLineWrap(true);
            area.setWrapStyleWord(true);
            scroll = new JScrollPane(area);
            scroll.setSize(scroll.getPreferredSize());
            layoutAll(scroll);
        });
        update(text("One"));
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(0, scroll.getViewport().getViewPosition().y, "it opens at the top");
            scroll.getViewport().setViewPosition(new Point(0, 300));
            assertEquals(300, scroll.getViewport().getViewPosition().y);
        });
        update(text("One"));
        SwingUtilities.invokeAndWait(() -> assertEquals(300, scroll.getViewport().getViewPosition().y));
        update(text("Two"));
        SwingUtilities.invokeAndWait(() -> assertEquals(text("Two"), area.getText(), "a new text shows"));
    }
}
