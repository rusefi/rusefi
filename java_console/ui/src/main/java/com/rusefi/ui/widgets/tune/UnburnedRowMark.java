package com.rusefi.ui.widgets.tune;

import com.formdev.flatlaf.FlatClientProperties;
import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.TsStringFunction;
import com.opensr5.ini.field.EnumIniField;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.ScalarIniField;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.border.Border;
import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * [tag:unburned_marks] Marks one setting row whose value differs from the last burned tune (#10671):
 * a light warning background with a bar in the row's empty left margin, and at the end of the row a
 * revert icon whose tooltip gives the burned value. Painted by a border that keeps the row's own
 * insets, and the icon's slot is kept on every row, so nothing moves when the mark comes and goes
 * ([tag:unburned_revert_slot]); {@link FieldHighlight} wraps this border and keeps it.
 * <p>
 * {@link CalibrationFieldFactory} leaves an empty slot at the end of every setting row and a setter
 * for the row's editor ({@link #SLOT}, {@link #EDITOR}); {@link CalibrationDialogWidget} installs the
 * mark and refreshes it after every edit on the page.
 */
final class UnburnedRowMark {
    /** Client property on a setting row: the panel at the end of the row that holds the revert icon. */
    static final String SLOT = "rusefi.unburnedSlot";
    /** Client property on a setting row: {@code Consumer<String>} showing a stored value in the editor. */
    static final String EDITOR = "rusefi.unburnedEditor";

    private static final int ARC = 10;
    /** Inside the 10 px strut that starts every setting row, like {@link FieldHighlight}'s bar. */
    private static final int BAR_WIDTH = 4;

    private final JComponent row;
    private final IniField field;
    @Nullable
    private final IniFileModel ini;
    private final JPanel slot;
    private final SettingValueFormat format;
    private final JButton revertButton = new JButton(TuneControlIcons.revert(16));
    private boolean changed;
    /** [tag:ram_write_mode] ECU RAM does not have this setting's value yet: outlined. */
    private boolean unwritten;

    private UnburnedRowMark(JComponent row, IniField field, @Nullable IniFileModel ini, JPanel slot,
                            SettingValueFormat format) {
        this.format = format;
        this.row = row;
        this.field = field;
        this.ini = ini;
        this.slot = slot;
    }

    /** Room before the revert icon. */
    static final int SLOT_GAP = 4;
    /** Width and height of the revert icon's button, as the panels' header buttons. */
    static final int BUTTON_SIZE = PanelMaximizer.BUTTON_SIZE;

    /**
     * [tag:unburned_revert_slot] The slot a setting row ends with: always there and always as wide,
     * so the row keeps its width (and does not wrap) when a change shows the revert icon in it.
     */
    static JPanel createSlot() {
        JPanel slot = new JPanel();
        slot.setName("unburnedSlot");
        slot.setLayout(new BoxLayout(slot, BoxLayout.X_AXIS));
        slot.setOpaque(false);
        Dimension size = new Dimension(SLOT_GAP + BUTTON_SIZE, BUTTON_SIZE);
        slot.setPreferredSize(size);
        slot.setMinimumSize(size);
        slot.setMaximumSize(size);
        // Centred like the label and editor whatever the slot holds: left to its BoxLayout, an empty
        // slot reports a top alignment and the row grows to fit it [tag:unburned_revert_slot].
        slot.setAlignmentY(Component.CENTER_ALIGNMENT);
        return slot;
    }

    /**
     * Installs the mark on a row made by {@link CalibrationFieldFactory#createFieldRow}; null when the row
     * has no slot (a label-only row).
     *
     * @param ini          resolves units given by an expression, such as C or F; may be null
     * @param workingImage the image the row's editor writes to
     * @param burned       the last burned tune, or null
     * @param onReverted   called after Revert put the burned value back, like an edit of the row
     */
    @Nullable
    static UnburnedRowMark install(JComponent row, IniField field, @Nullable IniFileModel ini,
                                   SettingValueFormat format, Supplier<ConfigurationImage> workingImage,
                                   Supplier<ConfigurationImage> burned, Runnable onReverted) {
        Object slot = row.getClientProperty(SLOT);
        if (!(slot instanceof JPanel)) {
            return null;
        }
        UnburnedRowMark mark = new UnburnedRowMark(row, field, ini, (JPanel) slot, format);
        mark.build(workingImage, burned, onReverted);
        row.setBorder(mark.new Mark(row.getBorder()));
        return mark;
    }

    private void build(Supplier<ConfigurationImage> workingImage, Supplier<ConfigurationImage> burned,
                       Runnable onReverted) {
        revertButton.setName("unburnedRevert");
        revertButton.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        revertButton.setForeground(foreground());
        revertButton.setMargin(new Insets(0, 0, 0, 0));
        Dimension size = new Dimension(BUTTON_SIZE, BUTTON_SIZE);
        revertButton.setPreferredSize(size);
        revertButton.setMinimumSize(size);
        revertButton.setMaximumSize(size);
        revertButton.setFocusable(false);
        revertButton.setVisible(false);
        revertButton.addActionListener(e -> revert(workingImage.get(), burned.get(), onReverted));
        slot.add(Box.createHorizontalStrut(SLOT_GAP));
        slot.add(revertButton);
    }

    /** Shows or hides the mark for {@code changes}. */
    void refresh(UnburnedChanges changes, @Nullable ConfigurationImage burned) {
        refresh(changes, burned, UnburnedWording.BURNED);
    }

    /** Shows or hides the mark for {@code changes}, naming the reference tune by {@code wording}. */
    void refresh(UnburnedChanges changes, @Nullable ConfigurationImage burned, UnburnedWording wording) {
        refresh(changes, burned, wording, UnburnedChanges.none());
    }

    /**
     * As {@link #refresh(UnburnedChanges, ConfigurationImage, UnburnedWording)}, also outlining the row while
     * {@code unwritten} (the tune against ECU RAM, in Manual write mode) reports the setting changed.
     */
    void refresh(UnburnedChanges changes, @Nullable ConfigurationImage burned, UnburnedWording wording,
                 UnburnedChanges unwritten) {
        boolean nowUnwritten = unwritten.isChanged(field);
        if (nowUnwritten != this.unwritten) {
            this.unwritten = nowUnwritten;
            row.putClientProperty(UNWRITTEN, nowUnwritten ? Boolean.TRUE : null);
            row.repaint();
        }
        boolean nowChanged = burned != null && changes.isChanged(field);
        if (nowChanged) {
            String reference = wording.reference + ": " + burnedText(burned);
            revertButton.setToolTipText("<html>" + escape(reference) + "<br>" + escape(wording.revertTooltip) + "</html>");
            revertButton.getAccessibleContext().setAccessibleName("Revert to " + reference);
            revertButton.getAccessibleContext().setAccessibleDescription(reference);
        }
        if (nowChanged == changed) {
            return;
        }
        changed = nowChanged;
        // [tag:unburned_revert_slot] the slot keeps its size: only the icon comes and goes
        revertButton.setVisible(nowChanged);
        row.repaint();
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** The reference value the revert icon names, such as "Burned: 440 cc/min"; for tests. */
    static String referenceText(JComponent row) {
        Object slot = row.getClientProperty(SLOT);
        if (slot instanceof JPanel) {
            for (Component c : ((JPanel) slot).getComponents()) {
                if (c instanceof JButton) {
                    return ((JButton) c).getAccessibleContext().getAccessibleDescription();
                }
            }
        }
        return null;
    }

    /** True when the row shows its revert icon: the slot itself stays visible on every row. */
    static boolean isMarked(JComponent row) {
        Object slot = row.getClientProperty(SLOT);
        if (slot instanceof JPanel) {
            for (Component c : ((JPanel) slot).getComponents()) {
                if (c instanceof JButton && c.isVisible()) {
                    return true;
                }
            }
        }
        return false;
    }

    boolean isChanged() {
        return changed;
    }

    /** Client property on a setting row: {@code Boolean.TRUE} while it is outlined as not written. */
    static final String UNWRITTEN = "rusefi.unwritten";

    /** [tag:ram_write_mode] True while the row is outlined as not written. */
    static boolean isUnwrittenMarked(JComponent row) {
        return Boolean.TRUE.equals(row.getClientProperty(UNWRITTEN));
    }

    /**
     * The burned value as the row shows values: units for numbers, On/Off for check boxes. Units given by
     * an expression are resolved against the burned tune, so they match the burned value.
     */
    private String burnedText(ConfigurationImage burned) {
        IniField displayField = CalibrationFieldFactory.displayField(field, ini, burned);
        String raw = format.display(ConfigurationImageGetterSetter.getStringValue(displayField, burned));
        if (field instanceof EnumIniField) {
            EnumIniField enumField = (EnumIniField) field;
            if (CalibrationFieldFactory.isCheckboxEnum(enumField)) {
                return CalibrationFieldFactory.isCheckboxOn(raw) ? "On" : "Off";
            }
            return raw.replace("\"", "");
        }
        String units = field instanceof ScalarIniField ? field.getUnits() : null;
        if (units != null) {
            units = ini != null ? CurveWidget.resolveUnits(units, ini, burned) : TsStringFunction.containsStringFunction(units) ? "" : units;
        }
        return units == null || units.trim().isEmpty() ? raw : raw + " " + units.replace("\"", "").trim();
    }

    private void revert(@Nullable ConfigurationImage working, @Nullable ConfigurationImage burned, Runnable onReverted) {
        if (working == null || burned == null) {
            return;
        }
        Object editor = row.getClientProperty(EDITOR);
        if (editor instanceof Consumer) {
            // shown first: the editor writes what it shows, which can be rounded to the displayed digits
            @SuppressWarnings("unchecked")
            Consumer<String> setter = (Consumer<String>) editor;
            IniField editorField = CalibrationFieldFactory.displayField(field, ini, working);
            setter.accept(ConfigurationImageGetterSetter.getStringValue(editorField, burned));
        }
        // then the exact burned value, bit for bit
        UnburnedChanges.restore(field, burned, working);
        onReverted.run();
    }

    static Color bar() {
        return TuningStyle.color("Console.Tuning.unburned.bar", TuningStyle.dirty());
    }

    static Color background() {
        return TuningStyle.color("Console.Tuning.unburned.background", TuningStyle.cardBackground());
    }

    static Color foreground() {
        return TuningStyle.color("Console.Tuning.unburned.foreground", TuningStyle.dirty());
    }

    /** A warning-tinted rounded box with a bar on the left, around the row's own border, while changed. */
    private final class Mark implements Border {
        private final Border inner;

        Mark(Border inner) {
            this.inner = inner;
        }

        @Override
        public void paintBorder(Component c, Graphics g, int x, int y, int width, int height) {
            if (inner != null) {
                inner.paintBorder(c, g, x, y, width, height);
            }
            if (!changed && !unwritten) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                if (changed) {
                    // painted before the row's children, so the fill sits behind the label and editors
                    g2.setColor(background());
                    g2.fill(new RoundRectangle2D.Double(x, y, width, height, ARC, ARC));
                    g2.setColor(bar());
                    g2.fill(new RoundRectangle2D.Double(x + 2, y + 2, BAR_WIDTH, height - 4, BAR_WIDTH, BAR_WIDTH));
                }
                if (unwritten) {
                    // [tag:ram_write_mode] a solid outline around the row: ECU RAM does not have it yet
                    float stroke = UnburnedCellMark.UNWRITTEN_STROKE;
                    g2.setColor(UnburnedCellMark.unwrittenColor());
                    g2.setStroke(new BasicStroke(stroke));
                    g2.draw(new RoundRectangle2D.Double(x + stroke / 2, y + stroke / 2, width - stroke,
                        height - stroke, ARC, ARC));
                }
            } finally {
                g2.dispose();
            }
        }

        @Override
        public Insets getBorderInsets(Component c) {
            return inner != null ? inner.getBorderInsets(c) : new Insets(0, 0, 0, 0);
        }

        @Override
        public boolean isBorderOpaque() {
            return false;
        }
    }
}
