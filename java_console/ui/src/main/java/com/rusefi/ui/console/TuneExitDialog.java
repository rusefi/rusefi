package com.rusefi.ui.console;

import com.formdev.flatlaf.FlatClientProperties;
import com.rusefi.ui.basic.TunerUpdateWindow;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

/**
 * [tag:tune_autosave] The small window exit asks in, laid out like the rusEFI Tuner window: the unsaved tune changes
 * question, or the wait for a running burn. It blocks the console while it is up, so nothing changes under the
 * question; Esc and the window's close box are Cancel.
 */
final class TuneExitDialog {
    static final String TITLE = "Exit rusEFI Tuner";
    static final String CANCEL = "Cancel";
    static final String BURN_WAIT_MESSAGE = "Burning the tune to the ECU…";
    static final String BURN_WAIT_DETAIL = "The console closes when it is done.";
    /** [tag:exit_confirm] */
    static final String CLOSE_MESSAGE = "Close rusEFI Tuner?";
    static final String EXIT = "Exit";
    static final String DONT_ASK = "Don't ask again when nothing would be lost";
    static final String DONT_ASK_TIP = "Turn it back on in File › Ask Before Closing";
    private static final int DONT_ASK_ROW = 98;
    private static final int BUTTON_ROW = 99;

    private final JPanel content = new JPanel(new GridBagLayout());
    private final JTextArea message = wrapping();
    private final JTextArea detail;
    private final JTextArea note;
    private final JPanel noteLine;
    private JCheckBox dontAsk;
    /** The save button, the exit button, then Cancel; the first two null when left out. */
    private final JButton save;
    private final JButton exit;
    private final JButton cancel = new JButton(CANCEL);
    private JDialog dialog;
    private boolean closed;

    /**
     * @param detail   why, in plain words; null for none
     * @param note     good news in the good-news colour, e.g. that the changes are kept; null for none
     * @param saveText the default button, e.g. "Burn to ECU and Exit"; null for none
     * @param exitText the button that exits leaving the changes; null for none
     */
    TuneExitDialog(String message, String detail, String note, String saveText, Runnable onSave, String exitText,
                   Runnable onExit, Runnable onCancel) {
        content.setBorder(BorderFactory.createEmptyBorder(20, 24, 16, 24));
        int row = 0;
        this.message.setText(message);
        this.message.setFont(this.message.getFont().deriveFont(Font.BOLD, this.message.getFont().getSize2D() * 1.3f));
        content.add(this.message, wide(row++, 0, 0));
        this.detail = detail == null ? null : muted(wrapping());
        if (this.detail != null) {
            this.detail.setText(detail);
            content.add(this.detail, wide(row++, 8, 0));
        }
        this.note = note == null ? null : wrapping();
        if (this.note != null) {
            Color good = themed("Console.Overlay.good", new Color(0x1d6b3a));
            this.note.setText(note);
            this.note.setForeground(good);
            noteLine = new JPanel(new BorderLayout(6, 0));
            noteLine.setOpaque(false);
            JLabel tick = new JLabel(new CheckIcon(good));
            tick.setVerticalAlignment(SwingConstants.TOP);
            noteLine.add(tick, BorderLayout.WEST);
            noteLine.add(this.note, BorderLayout.CENTER);
            content.add(noteLine, wide(row++, 12, 0));
        } else {
            noteLine = null;
        }

        save = saveText == null ? null : button(saveText, onSave);
        exit = exitText == null ? null : button(exitText, onExit);
        cancel.setMnemonic(KeyEvent.VK_C);
        cancel.addActionListener(e -> {
            close();
            onCancel.run();
        });
        if (save != null) {
            save.putClientProperty(FlatClientProperties.STYLE_CLASS, "primary");
        }
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(cancel);
        if (exit != null) {
            buttons.add(exit);
        }
        if (save != null) {
            buttons.add(save);
        }
        content.add(buttons, wide(BUTTON_ROW, 20, 0));
        this.message.getAccessibleContext().setAccessibleName(message);
    }

    /** [tag:exit_confirm] The good-news line straight under the message, then the detail: the status comes first. */
    TuneExitDialog noteFirst() {
        if (noteLine != null && detail != null) {
            GridBagLayout layout = (GridBagLayout) content.getLayout();
            GridBagConstraints noteAt = layout.getConstraints(noteLine);
            GridBagConstraints detailAt = layout.getConstraints(detail);
            int noteRow = noteAt.gridy;
            noteAt.gridy = detailAt.gridy;
            noteAt.insets = new Insets(8, 0, 0, 0);
            detailAt.gridy = noteRow;
            detailAt.insets = new Insets(8, 0, 0, 0);
            layout.setConstraints(noteLine, noteAt);
            layout.setConstraints(detail, detailAt);
        }
        return this;
    }

    /** [tag:exit_confirm] Adds the "Don't ask again" box above the buttons, not ticked. */
    TuneExitDialog withDontAsk() {
        dontAsk = new JCheckBox(DONT_ASK);
        dontAsk.setOpaque(false);
        dontAsk.setToolTipText(DONT_ASK_TIP);
        dontAsk.setMnemonic(KeyEvent.VK_D);
        content.add(dontAsk, wide(DONT_ASK_ROW, 14, 0));
        return this;
    }

    boolean isDontAskSelected() {
        return dontAsk != null && dontAsk.isSelected();
    }

    JCheckBox getDontAskForTests() {
        return dontAsk;
    }

    /** The button, its first letter its key: B for Burn, S for Save, E for Exit. */
    private JButton button(String text, Runnable action) {
        JButton button = new JButton(text);
        button.setMnemonic(Character.toUpperCase(text.charAt(0)));
        button.addActionListener(e -> {
            close();
            action.run();
        });
        return button;
    }

    /** Shows it over {@code owner}, after this call returns: the window blocks until closed. */
    void show(Window owner) {
        dialog = new JDialog(owner, TITLE, Dialog.ModalityType.DOCUMENT_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        dialog.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                cancel.doClick();
            }
        });
        dialog.setContentPane(content);
        dialog.setResizable(false);
        JButton first = save != null ? save : exit != null ? exit : cancel;
        dialog.getRootPane().setDefaultButton(first);
        dialog.getRootPane().registerKeyboardAction(e -> cancel.doClick(),
            KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        TunerUpdateWindow.settle(content);
        dialog.pack();
        dialog.setLocationRelativeTo(owner);
        // a modal window blocks the call showing it; the caller goes on first, e.g. to hand back the closer
        SwingUtilities.invokeLater(() -> {
            if (!closed) {
                first.requestFocusInWindow();
                dialog.setVisible(true);
            }
        });
    }

    /** Closes it without running any button's action; nothing when closed already. */
    void close() {
        closed = true;
        if (dialog != null) {
            dialog.dispose();
        }
    }

    boolean isOpen() {
        return !closed;
    }

    private static GridBagConstraints wide(int row, int top, int left) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = row;
        c.weightx = 1;
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(top, left, 0, 0);
        return c;
    }

    private static JTextArea wrapping() {
        JTextArea area = new JTextArea();
        area.setEditable(false);
        area.setFocusable(false);
        area.setOpaque(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setColumns(38);
        area.setFont(UIManager.getFont("Label.font"));
        area.setBorder(null);
        return area;
    }

    private static <T extends JComponent> T muted(T component) {
        Color muted = UIManager.getColor("Console.Tuning.mutedForeground");
        if (muted != null) {
            component.setForeground(muted);
        }
        return component;
    }

    private static Color themed(String key, Color fallback) {
        Color color = UIManager.getColor(key);
        return color != null ? color : fallback;
    }

    String getMessageForTests() {
        return message.getText();
    }

    String getDetailForTests() {
        return detail == null ? null : detail.getText();
    }

    String getNoteForTests() {
        return note == null ? null : note.getText();
    }

    JButton getSaveButtonForTests() {
        return save;
    }

    JButton getExitButtonForTests() {
        return exit;
    }

    JButton getCancelButtonForTests() {
        return cancel;
    }

    JPanel getContentForTests() {
        return content;
    }

    /** A tick, drawn in the note's colour. */
    private static final class CheckIcon implements Icon {
        private final Color color;

        CheckIcon(Color color) {
            this.color = color;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(color);
            g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.drawPolyline(new int[]{x + 2, x + 6, x + 13}, new int[]{y + 8, y + 12, y + 4}, 3);
            g2.dispose();
        }

        @Override
        public int getIconWidth() {
            return 16;
        }

        @Override
        public int getIconHeight() {
            return 16;
        }
    }
}
