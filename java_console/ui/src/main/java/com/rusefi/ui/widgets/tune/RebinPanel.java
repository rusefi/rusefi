package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.TableRebin;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/**
 * The Rebin dialog: each axis's breakpoints low to high, as stored, with helpers to spread them
 * evenly or put them back. Every change is checked by the table, so OK is only enabled for
 * breakpoints the table can store.
 */
class RebinPanel extends JPanel {
    /** One axis as the dialog shows it; null bins when the table has no such axis. */
    static final class Axis {
        final String title;
        final Double[] bins;
        final int digits;
        final boolean editable;
        /** [tag:rebin_shared_axes] Other tables using this axis: re-binned too, or left as they are. */
        final List<String> rebinnedToo;
        final List<String> kept;

        Axis(String title, Double[] bins, int digits, boolean editable) {
            this(title, bins, digits, editable, Collections.emptyList(), Collections.emptyList());
        }

        Axis(String title, Double[] bins, int digits, boolean editable, List<String> rebinnedToo, List<String> kept) {
            this.title = title;
            this.bins = bins;
            this.digits = digits;
            this.editable = editable && bins != null;
            this.rebinnedToo = rebinnedToo;
            this.kept = kept;
        }
    }

    /** The shared-axis note under an axis, for tests; empty when no other table uses it. */
    String sharedNoteForTests(boolean xAxis) {
        JLabel note = (xAxis ? x : y).sharedNote;
        return note == null ? "" : note.getText().replaceAll("<[^>]+>", "");
    }

    private final AxisRow x;
    private final AxisRow y;
    private final BiFunction<Double[], Double[], String> check;
    private final JLabel status = new JLabel(" ");
    private Consumer<Boolean> onValidityChange = valid -> { };
    private boolean valid = true;

    RebinPanel(Axis xAxis, Axis yAxis, BiFunction<Double[], Double[], String> check) {
        super(new GridBagLayout());
        this.check = check;
        x = new AxisRow(xAxis);
        y = new AxisRow(yAxis);
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        c.insets = new Insets(0, 0, 8, 0);
        JLabel hint = new JLabel("<html>Breakpoints go from low to high. The values are recalculated from the "
            + "current table, so the engine sees the same values at every operating point.<br>Detail between "
            + "breakpoints that move apart is smoothed out; Undo restores it.</html>");
        add(hint, c);
        add(x.panel, c);
        add(y.panel, c);
        c.insets = new Insets(0, 0, 0, 0);
        add(status, c);
        validateInput();
    }

    /** The X breakpoints as entered, low to high; null entries are not numbers. */
    Double[] storedX() {
        return x.values();
    }

    Double[] storedY() {
        return y.values();
    }

    boolean isInputValid() {
        return valid;
    }

    String statusText() {
        return status.getText();
    }

    JTextField fieldForTests(boolean xAxis, int index) {
        return (xAxis ? x : y).fields[index];
    }

    void spreadEvenlyForTests(boolean xAxis) {
        (xAxis ? x : y).spreadEvenly();
    }

    void resetForTests(boolean xAxis) {
        (xAxis ? x : y).reset();
    }

    void setOnValidityChange(Consumer<Boolean> onValidityChange) {
        this.onValidityChange = onValidityChange;
        onValidityChange.accept(valid);
    }

    private void validateInput() {
        String error = check.apply(x.values(), y.values());
        valid = error == null;
        status.setText(valid ? " " : error);
        status.setForeground(valid ? UIManager.getColor("Label.foreground") : errorColor());
        onValidityChange.accept(valid);
    }

    private static Color errorColor() {
        Color color = UIManager.getColor("Component.error.focusedBorderColor");
        return color != null ? color : new Color(0xC62828);
    }

    /** A modal dialog with OK and Cancel; true when the user pressed OK. */
    boolean showDialog(Component parent, String title) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, title, Dialog.ModalityType.APPLICATION_MODAL);
        boolean[] accepted = {false};
        JButton ok = new JButton("OK");
        JButton cancel = new JButton("Cancel");
        ok.addActionListener(e -> {
            accepted[0] = true;
            dialog.dispose();
        });
        cancel.addActionListener(e -> dialog.dispose());
        setOnValidityChange(ok::setEnabled);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(ok);
        buttons.add(cancel);
        JPanel content = new JPanel(new BorderLayout(0, 12));
        content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        content.add(this, BorderLayout.CENTER);
        content.add(buttons, BorderLayout.SOUTH);
        dialog.setContentPane(content);
        dialog.getRootPane().setDefaultButton(ok);
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setLocationRelativeTo(parent);
        dialog.setVisible(true);
        return accepted[0];
    }

    private final class AxisRow {
        final Axis axis;
        final JTextField[] fields;
        final JPanel panel = new JPanel(new BorderLayout(0, 4));
        JLabel sharedNote;

        AxisRow(Axis axis) {
            this.axis = axis;
            int count = axis.bins == null ? 0 : axis.bins.length;
            fields = new JTextField[count];
            JPanel row = new JPanel(new GridLayout(1, Math.max(1, count), 2, 0));
            for (int i = 0; i < count; i++) {
                JTextField field = new JTextField(format(axis.bins[i]), 5);
                field.setHorizontalAlignment(JTextField.RIGHT);
                field.setEditable(axis.editable);
                field.setToolTipText("Breakpoint " + (i + 1));
                field.getDocument().addDocumentListener(new DocumentListener() {
                    @Override
                    public void insertUpdate(DocumentEvent e) {
                        validateInput();
                    }

                    @Override
                    public void removeUpdate(DocumentEvent e) {
                        validateInput();
                    }

                    @Override
                    public void changedUpdate(DocumentEvent e) {
                        validateInput();
                    }
                });
                fields[i] = field;
                row.add(field);
            }
            JLabel title = new JLabel(axis.title);
            title.setFont(title.getFont().deriveFont(Font.BOLD));
            JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            header.add(title);
            if (count == 0) {
                header.add(new JLabel("(none)"));
            } else if (!axis.editable) {
                header.add(new JLabel("(fixed by the ECU definition)"));
            } else {
                JButton spread = new JButton(new AbstractAction("Spread evenly") {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        spreadEvenly();
                    }
                });
                spread.setToolTipText("Space the breakpoints evenly between the first and the last");
                JButton reset = new JButton(new AbstractAction("Reset") {
                    @Override
                    public void actionPerformed(ActionEvent e) {
                        reset();
                    }
                });
                reset.setToolTipText("Put back the table's current breakpoints");
                header.add(spread);
                header.add(reset);
            }
            panel.add(header, BorderLayout.NORTH);
            if (count > 0) {
                JScrollPane scroll = new JScrollPane(row, ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER,
                    ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
                scroll.setBorder(BorderFactory.createEmptyBorder());
                panel.add(scroll, BorderLayout.CENTER);
            }
            if (axis.editable && (!axis.rebinnedToo.isEmpty() || !axis.kept.isEmpty())) {
                StringBuilder text = new StringBuilder("<html><div style='width:560px'>");
                if (!axis.rebinnedToo.isEmpty()) {
                    text.append("Shared with ").append(escape(String.join(", ", axis.rebinnedToo)))
                        .append(": re-binned too, so they keep their values.");
                }
                if (!axis.kept.isEmpty()) {
                    if (!axis.rebinnedToo.isEmpty()) {
                        text.append("<br>");
                    }
                    String color = String.format("#%06x", errorColor().getRGB() & 0xFFFFFF);
                    text.append("<span style='color:").append(color).append("'>Also used by ")
                        .append(escape(String.join(", ", axis.kept)))
                        .append(", which cannot be re-binned here: their values will no longer line up "
                            + "with the new breakpoints. Learned trims should be reset after re-binning.</span>");
                }
                sharedNote = new JLabel(text.append("</div></html>").toString());
                panel.add(sharedNote, BorderLayout.SOUTH);
            }
        }

        private String escape(String text) {
            return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }

        /**
         * Null when the axis is kept: none or fixed. A breakpoint still showing its current text
         * keeps its exact value, which the shown digits may round.
         */
        Double[] values() {
            if (!axis.editable) {
                return null;
            }
            Double[] values = new Double[fields.length];
            for (int i = 0; i < fields.length; i++) {
                if (fields[i].getText().trim().equals(format(axis.bins[i]))) {
                    values[i] = axis.bins[i];
                    continue;
                }
                try {
                    values[i] = DecimalInput.parse(fields[i].getText());
                } catch (NumberFormatException e) {
                    values[i] = null;
                }
            }
            return values;
        }

        void spreadEvenly() {
            Double[] values = values();
            if (values == null || values.length < 2 || values[0] == null || values[values.length - 1] == null) {
                return;
            }
            Double[] spread = TableRebin.evenlySpaced(values[0], values[values.length - 1], values.length);
            for (int i = 1; i < fields.length - 1; i++) {
                fields[i].setText(format(spread[i]));
            }
        }

        void reset() {
            for (int i = 0; i < fields.length; i++) {
                fields[i].setText(format(axis.bins[i]));
            }
        }

        /** As the table shows axis values: the axis's digits, without trailing zeros. */
        private String format(Double value) {
            if (value == null) {
                return "";
            }
            String text = String.format(Locale.ROOT, "%." + axis.digits + "f", value);
            return text.contains(".") ? text.replaceFirst("\\.?0+$", "") : text;
        }
    }
}
