package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.border.Border;
import java.awt.*;
import java.awt.geom.Path2D;

/**
 * [tag:unburned_marks] Marks table and curve cells whose value differs from the last burned tune
 * (#10671): a warning-coloured triangle in the cell's top-left corner, edged so it stays visible on
 * every gradient colour and on the orange selection, and a tooltip with the burned value. The
 * triangle is a border wrapped around the renderer's own, so the cell keeps its gradient and text.
 */
final class UnburnedCellMark {
    /** Size of the coloured triangle; the edge adds {@link #EDGE} around it. */
    static final int SIZE = 12;
    private static final int EDGE = 2;
    /**
     * Below this contrast with the cell the warning colour is replaced by the cell's text colour. The dark
     * theme's amber is nearly the orange of selected cells and of high gradient values.
     */
    static final double MIN_CONTRAST = 2.5;

    private UnburnedCellMark() {
    }

    /**
     * Wraps or unwraps the corner mark on a (reused) renderer component.
     *
     * @param burnedText the burned value for the tooltip, or null to clear the mark
     */
    static void apply(Component renderer, @Nullable String nowText, @Nullable String burnedText) {
        apply(renderer, nowText, burnedText, UnburnedWording.BURNED);
    }

    static void apply(Component renderer, @Nullable String nowText, @Nullable String burnedText,
                      UnburnedWording wording) {
        apply(renderer, nowText, burnedText, null, wording);
    }

    /**
     * As {@link #apply(Component, String, String, UnburnedWording)}, plus the [tag:ram_write_mode] outline of a
     * cell whose value ECU RAM does not have yet.
     *
     * @param ramText the value in ECU RAM for the tooltip when the cell is not written, else null
     */
    static void apply(Component renderer, @Nullable String nowText, @Nullable String burnedText,
                      @Nullable String ramText, UnburnedWording wording) {
        if (!(renderer instanceof JComponent)) {
            return;
        }
        JComponent component = (JComponent) renderer;
        Border border = component.getBorder();
        if (border instanceof Corner) {
            border = ((Corner) border).inner;
        }
        boolean burnedMark = burnedText != null;
        boolean unwrittenMark = ramText != null;
        boolean marked = burnedMark || unwrittenMark;
        component.setBorder(marked ? new Corner(border, burnedMark, unwrittenMark) : border);
        component.setToolTipText(marked ? tooltip(nowText, burnedText, ramText, wording) : null);
    }

    /** True when the cell shows the not-burned triangle. */
    static boolean isMarked(Component renderer) {
        return renderer instanceof JComponent && ((JComponent) renderer).getBorder() instanceof Corner
            && ((Corner) ((JComponent) renderer).getBorder()).burned;
    }

    /** [tag:ram_write_mode] True when the cell shows the not-written outline. */
    static boolean isUnwrittenMarked(Component renderer) {
        return renderer instanceof JComponent && ((JComponent) renderer).getBorder() instanceof Corner
            && ((Corner) ((JComponent) renderer).getBorder()).unwritten;
    }

    static String tooltip(@Nullable String nowText, String burnedText, UnburnedWording wording) {
        return tooltip(nowText, burnedText, null, wording);
    }

    static String tooltip(@Nullable String nowText, @Nullable String burnedText, @Nullable String ramText,
                          UnburnedWording wording) {
        StringBuilder text = new StringBuilder("<html>");
        if (nowText != null) {
            text.append("Now: ").append(escape(nowText)).append("<br>");
        }
        if (ramText != null) {
            text.append(UNWRITTEN_REFERENCE).append(": ").append(escape(ramText)).append("<br>");
        }
        if (burnedText != null) {
            text.append(wording.reference).append(": ").append(escape(burnedText)).append("<br>");
        }
        text.append("<i>").append(ramText != null ? UNWRITTEN_NOTE : wording.cellNote).append("</i></html>");
        return text.toString();
    }

    /** [tag:ram_write_mode] Prefix of the value ECU RAM has: "ECU RAM: 440". */
    static final String UNWRITTEN_REFERENCE = "ECU RAM";
    static final String UNWRITTEN_NOTE = "Not written to the ECU yet (Ctrl+W)";

    /** The label beside a table or curve: "3 cells not burned", hidden when nothing is changed. */
    static JLabel createCountLabel() {
        JLabel label = new JLabel();
        label.setName("unburnedCellCount");
        label.setForeground(UnburnedRowMark.foreground());
        label.setVisible(false);
        return label;
    }

    /**
     * The count's line below a table or curve. Its height is reserved while the count is hidden, so the
     * first edit moves nothing: not the plot beside it, nor a button about to be clicked again.
     */
    static JPanel createCountLine(JLabel label) {
        label.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
        JPanel line = new JPanel(new BorderLayout()) {
            @Override
            public Dimension getPreferredSize() {
                return reserveHeight(super.getPreferredSize());
            }

            @Override
            public Dimension getMinimumSize() {
                return reserveHeight(new Dimension()); // a long count does not hold a narrow panel open
            }

            @Override
            public Dimension getMaximumSize() {
                return new Dimension(super.getMaximumSize().width, getPreferredSize().height);
            }

            private Dimension reserveHeight(Dimension size) {
                Insets insets = label.getInsets();
                int height = label.getFontMetrics(label.getFont()).getHeight() + insets.top + insets.bottom;
                return new Dimension(size.width, Math.max(size.height, height));
            }
        };
        line.setOpaque(false);
        line.add(label, BorderLayout.CENTER);
        return line;
    }

    static void updateCountLabel(JLabel label, int changedCells) {
        updateCountLabel(label, changedCells, 0);
    }

    static void updateCountLabel(JLabel label, int changedCells, int unwrittenCells) {
        label.setText(countText(changedCells, unwrittenCells));
        label.setVisible(changedCells > 0 || unwrittenCells > 0);
    }

    static String countText(int changedCells) {
        return countText(changedCells, 0);
    }

    /** "2 cells not written · 3 not burned" in Manual write mode ([tag:ram_write_mode]), else as before. */
    static String countText(int changedCells, int unwrittenCells) {
        if (unwrittenCells > 0) {
            String text = unwrittenCells + (unwrittenCells == 1 ? " cell not written" : " cells not written");
            return changedCells > 0 ? text + " · " + changedCells + " not burned" : text;
        }
        if (changedCells <= 0) {
            return "";
        }
        return changedCells + (changedCells == 1 ? " cell not burned" : " cells not burned");
    }

    /** [tag:ram_write_mode] The outline of cells and setting rows ECU RAM does not have yet. */
    static Color unwrittenColor() {
        return TuningStyle.color("Console.Tuning.unwritten.border", new Color(0xc2410c));
    }

    /** Width of the not-written outline. */
    static final int UNWRITTEN_STROKE = 2;

    /**
     * The triangle's colour on a cell: the warning colour, or the cell's black or white text colour when
     * the warning colour would not stand out from the cell (selected orange, orange or dark gradient).
     */
    static Color markColor(Color cellBackground, Color warning) {
        if (cellBackground == null || contrast(warning, cellBackground) >= MIN_CONTRAST) {
            return warning;
        }
        return CalibrationColorPalette.foreground(cellBackground);
    }

    /** WCAG contrast ratio of two colours, 1 to 21. */
    static double contrast(Color a, Color b) {
        double la = luminance(a);
        double lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static double luminance(Color color) {
        return 0.2126 * channel(color.getRed()) + 0.7152 * channel(color.getGreen()) + 0.0722 * channel(color.getBlue());
    }

    private static double channel(int value) {
        double c = value / 255.0;
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /**
     * The not-burned triangle and the not-written outline ([tag:ram_write_mode]), drawn over the cell after
     * its own border. The outline is edged on the inside like the triangle, so it shows on every cell colour.
     */
    static final class Corner implements Border {
        final Border inner;
        final boolean burned;
        final boolean unwritten;

        Corner(Border inner) {
            this(inner, true, false);
        }

        Corner(Border inner, boolean burned, boolean unwritten) {
            this.inner = inner;
            this.burned = burned;
            this.unwritten = unwritten;
        }

        @Override
        public void paintBorder(Component c, Graphics g, int x, int y, int width, int height) {
            if (inner != null) {
                inner.paintBorder(c, g, x, y, width, height);
            }
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                if (unwritten) {
                    int s = UNWRITTEN_STROKE;
                    g2.setColor(edge(c));
                    g2.fillRect(x + s, y + s, width - 2 * s, 1);
                    g2.fillRect(x + s, y + height - s - 1, width - 2 * s, 1);
                    g2.fillRect(x + s, y + s, 1, height - 2 * s);
                    g2.fillRect(x + width - s - 1, y + s, 1, height - 2 * s);
                    g2.setColor(markColor(c.getBackground(), unwrittenColor()));
                    g2.fillRect(x, y, width, s);
                    g2.fillRect(x, y + height - s, width, s);
                    g2.fillRect(x, y, s, height);
                    g2.fillRect(x + width - s, y, s, height);
                }
                if (burned) {
                    g2.setColor(edge(c));
                    g2.fill(triangle(x, y, SIZE + EDGE));
                    g2.setColor(markColor(c.getBackground(), UnburnedRowMark.bar()));
                    g2.fill(triangle(x, y, SIZE));
                }
            } finally {
                g2.dispose();
            }
        }

        /** The table's background, so the edge separates the mark from any cell colour. */
        private static Color edge(Component c) {
            Container parent = c.getParent();
            while (parent != null && !(parent instanceof JTable) && !(parent instanceof JComponent && parent.isOpaque())) {
                parent = parent.getParent();
            }
            Color background = parent != null ? parent.getBackground() : null;
            return background != null ? background : UIManager.getColor("Table.background");
        }

        private static Shape triangle(int x, int y, int size) {
            Path2D.Double path = new Path2D.Double();
            path.moveTo(x, y);
            path.lineTo(x + size, y);
            path.lineTo(x, y + size);
            path.closePath();
            return path;
        }

        @Override
        public Insets getBorderInsets(Component c) {
            return inner != null ? inner.getBorderInsets(c) : new Insets(0, 0, 0, 0);
        }

        @Override
        public boolean isBorderOpaque() {
            return inner != null && inner.isBorderOpaque();
        }
    }
}
