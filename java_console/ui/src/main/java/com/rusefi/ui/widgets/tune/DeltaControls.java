package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.widgets.JoinedButtons;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Δ and its + − × ÷ = buttons and keys, shared by tables and curves. Δ defaults to 1 and is
 * remembered per table or curve as {@link #PROPERTY} in its preferences node. D on the grid puts
 * the cursor in Δ with its text selected; Enter or Esc there goes back to the grid. An invalid Δ is
 * outlined in red and the operations do nothing.
 */
final class DeltaControls {
    static final String DEFAULT = "1";
    static final String PROPERTY = "delta";
    static final String TOOLTIP = "Δ: the amount the + − × ÷ = buttons and keys apply to the selected cells. "
        + "Key: D to type it, Enter to go back to the cells";

    final JTextField field = new JTextField(DEFAULT, 5);
    final JLabel label = new JLabel("Δ");
    final List<JButton> buttons;
    /** Moves keyboard focus; tests record the request, since headless components cannot take focus. */
    Consumer<JComponent> focusRequest = JComponent::requestFocusInWindow;
    private Node preferences;
    private boolean loading;

    DeltaControls(Consumer<DeltaOperation> apply) {
        field.setToolTipText(TOOLTIP);
        field.setHorizontalAlignment(JTextField.CENTER);
        // as tall as the joined buttons beside it, so the row lines up
        field.setPreferredSize(new Dimension(field.getPreferredSize().width, JoinedButtons.HEIGHT));
        label.setToolTipText(TOOLTIP);
        label.setLabelFor(field);
        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                changed();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                changed();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                changed();
            }
        });
        List<JButton> list = new ArrayList<>();
        for (DeltaOperation operation : DeltaOperation.values()) {
            JButton button = new JButton(operation.label);
            button.setToolTipText(operation.tooltip);
            button.addActionListener(e -> apply.accept(operation));
            list.add(button);
        }
        buttons = Collections.unmodifiableList(list);
    }

    /** The label and field, which wrap together, then the joined operator buttons. */
    List<JComponent> toolbarParts() {
        JPanel delta = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        delta.setOpaque(false);
        delta.add(label);
        delta.add(field);
        List<JComponent> parts = new ArrayList<>();
        parts.add(delta);
        parts.add(new JoinedButtons(buttons.toArray(new JButton[0])));
        return parts;
    }

    /** Every control, for enabling and disabling them together. */
    List<Component> controls() {
        List<Component> controls = new ArrayList<>();
        controls.add(label);
        controls.add(field);
        controls.addAll(buttons);
        return controls;
    }

    /** Δ as typed, or NaN when it is not a number. */
    double value() {
        try {
            double value = DecimalInput.parse(field.getText());
            return Double.isFinite(value) ? value : Double.NaN;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    /** Shows the Δ remembered in {@code preferences}, the node of one table or curve, and remembers changes there. */
    void load(Node preferences) {
        this.preferences = preferences;
        loading = true;
        try {
            field.setText(preferences == null ? DEFAULT : preferences.getProperty(PROPERTY, DEFAULT));
        } finally {
            loading = false;
        }
    }

    /**
     * The characters {@link #bindOperatorKeys} and {@link #bindFocusKey} act on. A grid that starts a
     * cell edit on any key press must not start one for these: the edit would open before the typed
     * character reaches its binding ([tag:delta_keys_no_cell_edit]).
     */
    static boolean isDeltaKey(char character) {
        if (character == 'd' || character == 'D') {
            return true;
        }
        for (DeltaOperation operation : DeltaOperation.values()) {
            if (operation.key == character) {
                return true;
            }
        }
        return false;
    }

    /**
     * The + - * / = keys on {@code grid}, bound as typed characters with and without Shift, so the
     * main keyboard and the numpad work on any layout. While a cell is being typed into, + and - go
     * into the number as its sign.
     */
    void bindOperatorKeys(JTable grid, BooleanSupplier active, Consumer<DeltaOperation> apply) {
        for (DeltaOperation operation : DeltaOperation.values()) {
            Action action = new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    if (!active.getAsBoolean()) {
                        return;
                    }
                    if (grid.isEditing()) {
                        if (operation.isSign() && grid.getEditorComponent() instanceof JTextField) {
                            ((JTextField) grid.getEditorComponent()).replaceSelection(Character.toString(operation.key));
                        }
                    } else {
                        apply.accept(operation);
                    }
                }
            };
            for (String modifier : new String[]{"", "shift "}) {
                bind(grid, modifier + "typed " + operation.key, "deltaOperation" + operation.name(), action);
            }
        }
    }

    /** D on {@code grid} types Δ; Enter or Esc in Δ goes back to {@code grid}. */
    void bindFocusKey(JTable grid, BooleanSupplier allowed) {
        bind(grid, "D", "focusDelta", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (allowed.getAsBoolean() && !grid.isEditing()) {
                    field.selectAll();
                    focusRequest.accept(field);
                }
            }
        });
        // a grid that starts editing on any key would otherwise start one with the typed "d"
        Action ignore = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
            }
        };
        for (String typed : new String[]{"typed d", "typed D", "shift typed D"}) {
            bind(grid, typed, "focusDeltaTyped", ignore);
        }
        Action back = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                focusRequest.accept(grid);
            }
        };
        for (String key : new String[]{"ENTER", "ESCAPE"}) {
            bind(field, key, "backToCells", back);
        }
    }

    private static void bind(JComponent component, String key, String name, Action action) {
        component.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key), name);
        component.getActionMap().put(name, action);
    }

    private void changed() {
        boolean valid = !Double.isNaN(value());
        // FlatLaf's error outline; other look and feels ignore it
        field.putClientProperty("JComponent.outline", valid ? null : "error");
        if (valid && !loading && preferences != null) {
            preferences.setProperty(PROPERTY, field.getText().trim());
        }
    }
}
