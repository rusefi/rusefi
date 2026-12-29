package com.rusefi.ui.widgets.tune;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Messages in a space of at least a fixed number of lines, so that nothing below moves when short ones appear, change
 * or go. Longer text makes the space grow, so that a message is never cut short, up to its most lines
 * ({@link #MAX_LINES} unless given); beyond that the text ends with "…", and the tooltip, the accessible description and
 * the Details window have all of it. It shows the texts of the labels it follows, in their order, in the label font or
 * a bolder, larger one ({@link #setTextStyle}), in the label colour or its own ({@link #setOwnForeground}). A label
 * set with {@link #setOwnLine} starts on a line of its own.
 */
final class VeMessageArea extends JComponent {
    static final String MORE = "…";
    /** The most lines the space grows to. */
    static final int MAX_LINES = 8;
    private int lines;
    /** The most lines the space grows to. */
    private int maxLines;
    /** See {@link #setFixedToolTip}. */
    private String fixedTip;
    /** See {@link #setSeparator}. */
    private String separator;
    private int fontStyle = Font.PLAIN;
    private float fontScale = 1f;
    /** The colour of the text; null for the labels' colour. */
    private Color ownForeground;
    /** The lines the space was laid out for last. */
    private int laidOut;
    private final JLabel[] sources;
    /** The labels whose text starts on a line of its own; see {@link #setOwnLine}. */
    private final java.util.Set<JLabel> ownLines = new java.util.HashSet<>();
    private String text = "";
    private final JLabel stamp = new JLabel();
    private final CellRendererPane painter = new CellRendererPane();

    VeMessageArea(int lines, JLabel... sources) {
        this(lines, MAX_LINES, sources);
    }

    /** @param maxLines the most lines the space grows to; a longer text ends with "…" */
    VeMessageArea(int lines, int maxLines, JLabel... sources) {
        this.lines = lines;
        this.maxLines = Math.max(lines, maxLines);
        this.sources = sources;
        for (JLabel source : sources) {
            source.addPropertyChangeListener("text", e -> follow());
        }
        setFocusable(false);
        add(painter);
        updateUI();
        follow();
        addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentResized(java.awt.event.ComponentEvent e) {
                fit();
            }
        });
    }

    /** Lays the space out again when the text needs another number of lines at this width. */
    private void fit() {
        if (shownLines() != laidOut) {
            revalidate();
        }
        repaint();
    }

    /**
     * The lines the text takes at the width it has, at least the fixed number and at most the most lines; with
     * {@link #setKeepsHeight} never fewer than it took before at this width.
     */
    int shownLines() {
        Font font = getFont();
        int width = getWidth() - getInsets().left - getInsets().right;
        int needed = font == null || width <= 0 || text.isEmpty() ? lines
            : Math.max(lines, wrapped(getFontMetrics(font), width).size());
        if (!keepsHeight || width <= 0) {
            return needed;
        }
        if (font != null && !reserveText.isEmpty()) {
            needed = Math.max(needed, wrapped(reserveText, getFontMetrics(font), width).size());
        }
        if (grown.size() > GROWN_WIDTHS && !grown.containsKey(width)) {
            grown.clear();
        }
        int most = Math.max(needed, grown.getOrDefault(width, 0));
        grown.put(width, most);
        return most;
    }

    /** See {@link #setReserveText}. */
    private String reserveText = "";

    /**
     * [tag:ve_fixed_status_height] With {@link #setKeepsHeight}, the space also keeps the lines this text would take,
     * the longest state coming next (what Stop shows), so that it moves nothing when it comes; empty for none.
     */
    void setReserveText(String text) {
        String next = text == null ? "" : text;
        if (!next.equals(reserveText)) {
            reserveText = next;
            fit();
        }
    }

    /** See {@link #setKeepsHeight}. */
    private boolean keepsHeight;
    /**
     * The most lines the text took at each width: per width, because the pane's layout also asks the height at the
     * widths of the arrangements it does not pick, and that must not start the present width again.
     */
    private final java.util.Map<Integer, Integer> grown = new java.util.HashMap<>();
    /** Widths remembered at most; a window dragged wider and narrower starts again past them. */
    private static final int GROWN_WIDTHS = 64;

    /**
     * [tag:ve_fixed_status_height] The space keeps the most lines its text took at a width, so that a line that goes
     * (at Stop, say) moves nothing below or above it; a width it did not have yet starts from the text it has.
     */
    void setKeepsHeight(boolean keeps) {
        keepsHeight = keeps;
        grown.clear();
        revalidate();
    }

    @Override
    public void updateUI() {
        if (stamp != null) {
            stamp.updateUI();
        }
        Font font = UIManager.getFont("Label.font");
        if (font != null) {
            setFont(fontScale == 1f && fontStyle == Font.PLAIN ? font
                : font.deriveFont(fontStyle, font.getSize2D() * fontScale));
        }
        Color foreground = ownForeground != null ? ownForeground : UIManager.getColor("Label.foreground");
        if (foreground != null) {
            setForeground(foreground);
        }
        revalidate();
    }

    /**
     * The text in this style and size against the label font, also after a change of the look. The lines it took in
     * another size say nothing about this one ([tag:ve_grown_column]).
     */
    void setTextStyle(int style, float scale) {
        fontStyle = style;
        fontScale = scale;
        grown.clear();
        updateUI();
    }

    /** The text in this colour instead of the labels' colour; null for theirs again. */
    void setOwnForeground(Color colour) {
        ownForeground = colour;
        Color foreground = colour != null ? colour : UIManager.getColor("Label.foreground");
        if (foreground != null && !foreground.equals(getForeground())) {
            setForeground(foreground);
            repaint();
        }
    }

    /** A word that only separates parts of the text: a wrapped line neither starts nor ends with it. */
    void setSeparator(String word) {
        separator = word;
        repaint();
    }

    /** The lines the space keeps at least, up to its most lines; it still grows when a text needs more. */
    void setReservedLines(int reserved) {
        int next = Math.max(1, Math.min(maxLines, reserved));
        if (next != lines) {
            lines = next;
            revalidate();
            repaint();
        }
    }

    /** The lines the space keeps at least and the most it grows to. */
    void setLines(int reserved, int most) {
        int next = Math.max(1, most);
        if (next != maxLines) {
            maxLines = next;
            revalidate();
            repaint();
        }
        setReservedLines(reserved);
    }

    int reservedLines() {
        return lines;
    }

    int maxLines() {
        return maxLines;
    }

    /** This label's text starts on a new line, so that it does not read as part of the message before it. */
    void setOwnLine(JLabel source) {
        ownLines.add(source);
        follow();
    }

    /** A tooltip that explains the text instead of repeating it; null repeats the text. */
    void setFixedToolTip(String html) {
        fixedTip = html;
        setToolTipText(html != null ? html : text.isEmpty() ? null : tooltipHtml(text));
    }

    private void follow() {
        StringBuilder joined = new StringBuilder();
        for (JLabel source : sources) {
            String plain = plain(source.getText());
            if (!plain.isEmpty()) {
                if (joined.length() > 0) {
                    joined.append(ownLines.contains(source) ? "\n" : "  ");
                }
                joined.append(plain);
            }
        }
        text = joined.toString();
        setToolTipText(fixedTip != null ? fixedTip : text.isEmpty() ? null : tooltipHtml(text));
        getAccessibleContext().setAccessibleDescription(text);
        fit();
    }

    /** A space no line breaks at: between a number and its unit, and inside "after Stop". */
    static final char NO_BREAK = '\u00A0';
    /** A number, a breaking space, and a unit the status area uses. */
    private static final java.util.regex.Pattern NUMBER_UNIT = java.util.regex.Pattern.compile(
        "(\\d) (%|s\\b|kPa\\b|rpm\\b|RPM\\b|AFR\\b|λ)");

    /**
     * [tag:ve_no_break] The text with no-break spaces where a wrapped line must not break: between a number and its
     * unit ("20 s", "5 %", "90 kPa", "3000 rpm") and inside "after Stop" / "after the Restore", so that no line starts
     * with a unit or with "Stop:" as if it were an instruction.
     */
    static String unbroken(String text) {
        String joined = NUMBER_UNIT.matcher(text).replaceAll("$1" + NO_BREAK + "$2");
        return joined.replace("after Stop", "after" + NO_BREAK + "Stop")
            .replace("after the Restore", "after" + NO_BREAK + "the" + NO_BREAK + "Restore");
    }

    /** The text without the HTML a label may carry. */
    static String plain(String text) {
        if (text == null) {
            return "";
        }
        if (!javax.swing.plaf.basic.BasicHTML.isHTMLString(text)) {
            return text.trim();
        }
        return text.replaceAll("<br\\s*/?>", " ").replaceAll("<[^>]*>", "").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&nbsp;", " ").replace("&amp;", "&").trim();
    }

    String text() {
        return text;
    }

    @Override
    public javax.accessibility.AccessibleContext getAccessibleContext() {
        if (accessibleContext == null) {
            accessibleContext = new AccessibleJComponent() {
                @Override
                public javax.accessibility.AccessibleRole getAccessibleRole() {
                    return javax.accessibility.AccessibleRole.LABEL;
                }

                @Override
                public String getAccessibleName() {
                    return text;
                }
            };
        }
        return accessibleContext;
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics metrics = getFontMetrics(getFont());
        Insets insets = getInsets();
        laidOut = shownLines();
        return new Dimension(10, laidOut * metrics.getHeight() + insets.top + insets.bottom);
    }

    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    /** As wide as it gets, never taller than its lines. */
    @Override
    public Dimension getMaximumSize() {
        return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
    }

    /**
     * The lines as painted at this width: at most the most lines, the last one ending with "…" when cut. A text that
     * starts on its own line ({@link #setOwnLine}) never shares a line with the text before it.
     */
    List<String> wrapped(FontMetrics metrics, int width) {
        return wrapped(text, metrics, width);
    }

    /** {@link #wrapped(FontMetrics, int)} of another text. */
    List<String> wrapped(String text, FontMetrics metrics, int width) {
        List<String> out = new ArrayList<>();
        if (text.isEmpty() || width <= 0) {
            return out;
        }
        // [tag:ve_no_break] Lines break only where a breaking space is left.
        String[] paragraphs = unbroken(text).split("\n");
        boolean cut = false;
        for (int p = 0; p < paragraphs.length && !cut; p++) {
            if (out.size() >= maxLines) {
                cut = true;
                break;
            }
            cut = wrap(paragraphs[p], metrics, width, out);
        }
        if (separator != null) {
            for (int k = 0; k < out.size(); k++) {
                String kept = out.get(k);
                if (kept.endsWith(" " + separator)) {
                    out.set(k, kept.substring(0, kept.length() - separator.length() - 1));
                }
            }
        }
        cut |= out.size() > maxLines;
        while (out.size() > maxLines) {
            out.remove(out.size() - 1);
        }
        if (cut && !out.isEmpty()) {
            String last = out.get(out.size() - 1);
            while (!last.isEmpty() && metrics.stringWidth(last + " " + MORE) > width) {
                last = last.substring(0, last.length() - 1);
            }
            out.set(out.size() - 1, last.trim() + " " + MORE);
        }
        return out;
    }

    /** Adds one paragraph's lines up to the most lines; true when words were left over. */
    private boolean wrap(String paragraph, FontMetrics metrics, int width, List<String> out) {
        String[] words = paragraph.trim().split(" +");
        StringBuilder line = new StringBuilder();
        int i = 0;
        while (i < words.length) {
            if (line.length() == 0 && words[i].equals(separator)) {
                // Not at the start of a line.
                i++;
                continue;
            }
            String candidate = line.length() == 0 ? words[i] : line + " " + words[i];
            if (metrics.stringWidth(candidate) <= width || line.length() == 0) {
                line.setLength(0);
                line.append(candidate);
                i++;
            } else {
                out.add(line.toString());
                line.setLength(0);
                if (out.size() == maxLines) {
                    break;
                }
            }
        }
        if (line.length() > 0 && out.size() < maxLines) {
            out.add(line.toString());
        }
        return i < words.length;
    }

    @Override
    protected void paintComponent(Graphics g) {
        // Each line is painted by a label, so that the text looks like the labels around it.
        stamp.setFont(getFont());
        stamp.setForeground(getForeground());
        FontMetrics metrics = stamp.getFontMetrics(getFont());
        Insets insets = getInsets();
        int width = getWidth() - insets.left - insets.right;
        int y = insets.top;
        for (String line : wrapped(metrics, width)) {
            stamp.setText(line);
            double fit = drawnFit(g, metrics, line, width);
            if (fit == 1) {
                painter.paintComponent(g, stamp, this, insets.left, y, width, metrics.getHeight());
            } else {
                Graphics2D narrower = (Graphics2D) g.create();
                try {
                    narrower.translate(insets.left, y);
                    narrower.scale(fit, 1);
                    painter.paintComponent(narrower, stamp, this, 0, 0, (int) Math.ceil(width / fit),
                        metrics.getHeight());
                } finally {
                    narrower.dispose();
                }
            }
            y += metrics.getHeight();
        }
    }

    static String tooltipHtml(String text) {
        return "<html><div style='width:520px'><p>" + text.replace("&", "&amp;").replace("<", "&lt;")
            .replace(">", "&gt;").replace(" %", "&nbsp;%").replace("\n\n", "</p><p style='margin-top:6px'>")
            + "</p></div></html>";
    }
    /**
     * [tag:ve_drawn_width] How much narrower a line has to be drawn to keep its last letters: on a display at 125 % to
     * 200 % Java draws it up to a tenth wider than it measures at 100 %, where the lines are broken. 1 where it fits,
     * always so at 100 %.
     */
    private static double drawnFit(Graphics g, FontMetrics metrics, String line, int width) {
        java.awt.font.FontRenderContext measured = metrics.getFontRenderContext();
        double drawn = metrics.getFont().getStringBounds(line, new java.awt.font.FontRenderContext(
            ((Graphics2D) g).getTransform(), measured.getAntiAliasingHint(), measured.getFractionalMetricsHint()))
            .getWidth();
        return drawn > width && metrics.stringWidth(line) <= width ? width / drawn : 1;
    }
}
