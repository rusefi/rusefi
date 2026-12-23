package com.rusefi.ui.widgets.tune;

import javax.swing.*;
import java.awt.*;
import java.util.function.Supplier;

/**
 * For experts: where the collected time went, the channels used, the data per table and every message in full. It
 * reads the pane's text again every second while it is open and never blocks the tab.
 */
final class VeDetailsWindow {
    static final String TITLE = "VE Autotune details";
    private final Window owner;
    private final Supplier<String> text;
    private JDialog dialog;
    private JTextArea area;
    private final Timer timer;

    VeDetailsWindow(Window owner, Supplier<String> text) {
        this.owner = owner;
        this.text = text;
        timer = new Timer(1000, e -> update());
    }

    void open() {
        if (dialog != null && !dialog.isDisplayable()) {
            dialog = null;
        }
        if (dialog == null) {
            dialog = new JDialog(owner, TITLE, Dialog.ModalityType.MODELESS);
            area = new JTextArea(30, 90);
            area.setEditable(false);
            area.setLineWrap(true);
            area.setWrapStyleWord(true);
            area.getAccessibleContext().setAccessibleName(TITLE);
            dialog.add(new JScrollPane(area));
            dialog.pack();
            dialog.setLocationRelativeTo(owner);
            dialog.addWindowListener(new java.awt.event.WindowAdapter() {
                @Override
                public void windowClosed(java.awt.event.WindowEvent e) {
                    timer.stop();
                }
            });
            dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        }
        update();
        timer.start();
        dialog.setVisible(true);
        dialog.toFront();
    }

    private void update() {
        if (dialog == null || !dialog.isDisplayable()) {
            dialog = null;
            timer.stop();
            return;
        }
        int caret = area.getCaretPosition();
        area.setText(text.get());
        area.setCaretPosition(Math.min(caret, area.getDocument().getLength()));
    }
}
