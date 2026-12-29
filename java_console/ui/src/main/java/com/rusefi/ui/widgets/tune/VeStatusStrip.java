package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One card per cylinder in the cockpit, always at the same place and large enough to read from a step away: an icon
 * whose shape says the level, the cylinder, its measured AFR or lambda large with the target next to it, and one short
 * sentence that wraps to at most {@link #SENTENCE_LINES} lines inside the card, or as many as a problem's sentence needs
 * in a wider font ([tag:ve_sentence_lines]). The space for those lines is always kept, so nothing moves when the
 * sentence changes; a longer one ends with "…" and the tooltip, the accessible description and the Details window have
 * all of it. The level colours the whole card; a problem or something the
 * operator must do also frames it. Without cylinders the first card says what the pane waits for. It always keeps at
 * least two cards so that nothing next to it moves.
 * <p>
 * Stacked in the cockpit's column each card puts the name and the reading on its first line, the target beside the
 * value as a second number at least half its size under a small "target" caption, so AFR against target reads from two
 * metres, and the sentence below ({@link #setHorizontal} false); in the strip above the table it puts name, sentence and
 * reading side by side. A problem fills the whole card with the level's strong colour and writes on it in the light
 * one, so that it is the loudest thing of the pane in either theme.
 * <p>
 * While the tune adds fuel for hot intake air or warm-up, the target shown is the one live tuning aims at
 * ([tag:ve_effective_target]) and the card says where it comes from, "table 14.0, +4 % fuel for hot air", only in room
 * the sentence does not need, so that the card never grows for it and never takes room from a warning: in the column
 * on the sentence's second line while the sentence takes one, side by side the short "table 14.0, +4 % fuel" left of
 * the reading where the sentence keeps its lines. Where the sentence needs that room it gives way; the tooltip, the
 * accessible name and the pane's message line still have it.
 */
final class VeStatusStrip extends JPanel {
    /**
     * Sentence and name size against the console's normal font, in both arrangements: a problem reads at least as
     * large as the full-width status lines did ([tag:ve_status_sentence_scale]).
     */
    static final float SENTENCE_SCALE = 1.45f;
    static final float NAME_SCALE = SENTENCE_SCALE;
    /** The measured AFR or lambda against the console's normal font: the largest number of the pane. */
    static final float READING_SCALE = 3.0f;
    /** The same in the strip above the table, where the height is short; still larger than the live numbers there. */
    static final float READING_SCALE_STRIP = 2.0f;
    /** The same with the target beside it, in the full-width cards over the table on a low screen. */
    static final float READING_SCALE_INLINE = 1.8f;
    static final float TARGET_SCALE = 1.1f;
    /** The target's number in the column, beside the large reading: at least half its size. */
    static final float TARGET_SCALE_COLUMN = 1.6f;
    /** Lines the sentence may take; their space is always kept. A wide font keeps more ({@link #fitLines}). */
    static final int SENTENCE_LINES = 2;
    /**
     * The longest problem in the console's bold font on Windows, as a multiple of the font's size. The cards' lines were
     * laid out for it; a font that runs wider gets the lines it needs.
     */
    private static final double CONSOLE_FONT_WIDTH = 26.2;

    static final String LEAN_ADDING = "LEAN at high load: adding fuel. Back off the throttle.";
    static final String LEAN_NO_MORE = "LEAN at high load, no more fuel here: end the pull now.";
    static final String TRIMS_CHANGED_LINE = "trims changed: fuel is only added now. Check the trims.";
    /** Reserve enough space to show each warning in full. */
    private static final String[] PROBLEMS = {LEAN_ADDING, LEAN_NO_MORE,
        TRIMS_CHANGED_LINE};
    private static final String[] LEARNING = {"0.5 % lean, learning", "on target, learning"};
    private static final int MIN_ROWS = 2;
    /** Space between two cards at 100 %. */
    static final int GAP = 6;
    static final int GAP_STRIP = 4;
    final List<Row> rows = new ArrayList<>();
    private boolean horizontal;
    /** [tag:ve_grown_column] How much larger everything in the column's cards is; 1 side by side. */
    private float grown = 1;
    /** Side by side with the reading on one line: the full-width cards over the table on a low screen. */
    private boolean inline;
    /** Counts lines only; never shown. */
    private final VeMessageArea ruler = new VeMessageArea(1);
    /** The cards' widths the lines are measured at, see {@link #setWidths}; 0 while no cockpit gave them. */
    private int columnWidth;
    private int stripWidth;
    private int inlineWidth;
    /** [tag:ve_sentence_lines] The sentence lines kept in the column, in the strip and at full width. */
    private int columnLines = SENTENCE_LINES;
    private int stripLines = SENTENCE_LINES;
    private int inlineLines = 1;
    /** What the lines were measured for last. */
    private List<Object> linesFor = new ArrayList<>();

    VeStatusStrip() {
        super(new GridLayout(0, 1, 0, 0));
        setOpaque(false);
        setRows(new ArrayList<>());
    }

    /** Pixels per 100 % pixel in the strip and over the table, where nothing grows. */
    private static int px(float size) {
        return Math.round(size * VeCellTarget.unit());
    }

    /** Space between two cards: tighter in the strip above the table, where every pixel of height counts. */
    private int gap() {
        return Math.round((horizontal ? GAP_STRIP : GAP) * grown * VeCellTarget.unit());
    }

    /** One card per cylinder name; none leaves the cards for {@link #showGeneral}. */
    void setRows(List<String> names) {
        removeAll();
        rows.clear();
        ((GridLayout) getLayout()).setVgap(gap());
        for (int i = 0; i < Math.max(MIN_ROWS, names.size()); i++) {
            Row row = new Row(i < names.size() ? names.get(i) : "");
            row.setGrown(grown);
            row.setHorizontal(horizontal);
            row.setInline(inline);
            rows.add(row);
            add(row);
        }
        revalidate();
        repaint();
    }

    /** Name, sentence and reading side by side in each card (the strip above the table), or stacked (the column). */
    void setHorizontal(boolean horizontal) {
        if (this.horizontal == horizontal) {
            return;
        }
        this.horizontal = horizontal;
        ((GridLayout) getLayout()).setVgap(gap());
        for (Row row : rows) {
            row.setHorizontal(horizontal);
        }
        invalidate();
    }

    boolean isHorizontal() {
        return horizontal;
    }

    /** [tag:ve_grown_column] Every word, number and space of the cards this many times as large. */
    void setGrown(float grown) {
        if (this.grown == grown) {
            return;
        }
        this.grown = grown;
        ((GridLayout) getLayout()).setVgap(gap());
        for (Row row : rows) {
            row.setGrown(grown);
        }
        revalidate();
    }

    /**
     * Full width over the table: side by side, the reading on one line, one sentence line kept (every problem fits one
     * line at that width; a longer text still grows the card rather than being cut).
     */
    void setInline(boolean inline) {
        if (this.inline == inline) {
            return;
        }
        this.inline = inline;
        setHorizontal(horizontal || inline);
        for (Row row : rows) {
            row.setInline(inline);
        }
        invalidate();
    }

    boolean isInline() {
        return inline;
    }

    /**
     * The cards' widths in each arrangement, whichever shows now.
     * @param column in the column
     * @param strip  in the strip above the table; 0 where the pane is too narrow for more than the usual lines
     * @param inline over the table; 0 there too
     */
    void setWidths(int column, int strip, int inline) {
        columnWidth = column;
        stripWidth = strip;
        inlineWidth = inline;
        fitLines();
    }

    /** The sentence lines the strip above the table keeps in this font; the one general card has no problem to say. */
    int stripLines() {
        fitLines();
        return isGeneral() ? SENTENCE_LINES : stripLines;
    }

    /**
     * [tag:ve_sentence_lines] How many sentence lines each arrangement keeps, so that every problem, and in the column
     * what a card says while it learns, reads whole at its full size in any font. They follow the widths and the font,
     * never the sentence shown, so nothing moves when a problem comes. The console's font on Windows keeps
     * {@link #SENTENCE_LINES}, and one over the table; a wider font ({@link #widerThanConsole}) the lines it needs, in
     * a strip those from {@link VeCockpit#STRIP_WHOLE_FROM} on.
     */
    private void fitLines() {
        Font base = Row.base();
        List<Object> now = new ArrayList<>();
        now.add(base);
        now.add(VeCellTarget.unit());
        now.add(grown);
        int column = columnWidth > 0 ? columnWidth : Math.max(getWidth(), px(VeCockpit.NARROWEST)
            - 2 * px(VeCockpit.PAD));
        now.add(column);
        now.add(stripWidth);
        now.add(inlineWidth);
        now.add(isGeneral());
        now.add(horizontal);
        now.add(inline);
        int names = 0;
        for (Row row : rows) {
            now.add(row);
            names = Math.max(names, row.name.getFontMetrics(row.name.getFont()).stringWidth(row.name.getText()));
        }
        now.add(names);
        if (now.equals(linesFor)) {
            return;
        }
        linesFor = now;
        FontMetrics sentence = getFontMetrics(base.deriveFont(Font.BOLD, base.getSize2D() * SENTENCE_SCALE));
        FontMetrics unit = getFontMetrics(base.deriveFont(Font.PLAIN, base.getSize2D()));
        FontMetrics target = getFontMetrics(base.deriveFont(Font.PLAIN, base.getSize2D() * TARGET_SCALE));
        columnLines = SENTENCE_LINES;
        stripLines = SENTENCE_LINES;
        inlineLines = 1;
        if (widerThanConsole(base)) {
            FontMetrics large = getFontMetrics(base.deriveFont(Font.BOLD, base.getSize2D() * SENTENCE_SCALE * grown));
            int text = column - Math.round((12 + 10) * grown * VeCellTarget.unit());
            columnLines = lines(large, text, lines(large, text, columnLines, PROBLEMS), LEARNING);
            // Side by side: the card's margins, icon, name and reading leave the rest to the sentence.
            int taken = px(14) + px(10) + Math.round(base.getSize2D() * SENTENCE_SCALE) + 4 + px(6) + names
                + 2 * px(12);
            int targetWidth = target.stringWidth("target 88.8");
            int strip = taken + Math.max(targetWidth, numbers(base, READING_SCALE_STRIP, unit));
            if (stripWidth > 0) {
                stripLines = lines(sentence, stripWidth - strip, stripLines, PROBLEMS);
                inlineLines = lines(sentence, inlineWidth - taken - targetWidth - px(10)
                    - numbers(base, READING_SCALE_INLINE, unit), inlineLines, PROBLEMS);
            }
        }
        int kept = isGeneral() ? inline ? 1 : SENTENCE_LINES : inline ? inlineLines : horizontal ? stripLines
            : columnLines;
        for (Row row : rows) {
            row.text.setLines(kept, Math.max(SENTENCE_LINES, kept));
        }
    }

    /** Whether a font runs wider than the console's on Windows, at any size: see {@link #CONSOLE_FONT_WIDTH}. */
    static boolean widerThanConsole(Font base) {
        return problemWidth(base) > CONSOLE_FONT_WIDTH;
    }

    /** The longest problem's width in this font's bold, as a multiple of the size. */
    static double problemWidth(Font base) {
        return widthInSizes(base, Font.BOLD, PROBLEMS);
    }

    /**
     * The widest of these texts as a multiple of the font's size: a property of the font alone, measured at one size
     * and without hinting, so neither the console's scale nor the smoothing of the text changes it.
     */
    static double widthInSizes(Font base, int style, String... texts) {
        Font font = base.deriveFont(style, 100f);
        java.awt.font.FontRenderContext exact = new java.awt.font.FontRenderContext(null, true, true);
        double width = 0;
        for (String text : texts) {
            width = Math.max(width, font.getStringBounds(text, exact).getWidth() / 100);
        }
        return width;
    }

    private int numbers(Font base, float scale, FontMetrics unit) {
        return getFontMetrics(base.deriveFont(Font.BOLD, base.getSize2D() * scale)).stringWidth("88.8") + px(4)
            + unit.stringWidth("AFR");
    }

    /** The lines the longest of these takes at this width, at least this many. */
    private int lines(FontMetrics metrics, int width, int least, String... sentences) {
        int lines = least;
        for (String sentence : sentences) {
            lines = Math.max(lines, ruler.wrapped(sentence, metrics, width).size());
        }
        return lines;
    }

    @Override
    public Dimension getPreferredSize() {
        fitLines();
        return super.getPreferredSize();
    }

    @Override
    public void doLayout() {
        fitLines();
        super.doLayout();
    }

    /** The cards' height side by side as the strip shows them, their sentence lines kept, whatever they say now. */
    int stripHeight() {
        Font base = Row.base();
        FontMetrics sentence = getFontMetrics(base.deriveFont(Font.BOLD, base.getSize2D() * SENTENCE_SCALE));
        FontMetrics value = getFontMetrics(base.deriveFont(Font.BOLD, base.getSize2D() * READING_SCALE_STRIP));
        FontMetrics target = getFontMetrics(base.deriveFont(Font.PLAIN, base.getSize2D() * TARGET_SCALE));
        int reading = value.getHeight() + target.getHeight() - px(4);
        int card = Math.max(reading, stripLines() * sentence.getHeight()) + 2 * px(3);
        int n = rows.size();
        return n * card + (n - 1) * Math.round(GAP_STRIP * VeCellTarget.unit());
    }

    /** The cards' height at full width, the reading on one line and its sentence lines kept, whatever they say now. */
    int inlineHeight() {
        fitLines();
        Font base = Row.base();
        FontMetrics sentence = getFontMetrics(base.deriveFont(Font.BOLD, base.getSize2D() * SENTENCE_SCALE));
        FontMetrics value = getFontMetrics(base.deriveFont(Font.BOLD, base.getSize2D() * READING_SCALE_INLINE));
        int icon = Math.round(base.getSize2D() * SENTENCE_SCALE) + 4;
        int card = Math.max(Math.max(icon, inlineLines * sentence.getHeight()), value.getHeight()) + 2 * px(3);
        int n = rows.size();
        return n * card + (n - 1) * Math.round(GAP_STRIP * VeCellTarget.unit());
    }

    /** @param reading the measured AFR or lambda and the target; {@link Reading#NONE} without a reading */
    void show(int index, VeStatus.Line line, Reading reading) {
        showRows(rows.size());
        rows.get(index).show(line, reading);
    }

    /**
     * What the pane as a whole is waiting for, while there is no cylinder to show: one card, so the cockpit keeps no
     * empty room for cylinders it does not have yet.
     */
    void showGeneral(VeStatus.Line line) {
        rows.get(0).show(line, Reading.NONE);
        for (int i = 1; i < rows.size(); i++) {
            rows.get(i).clear();
        }
        showRows(1);
    }

    /** The first this many cards take part in the layout; the others wait outside it. */
    private void showRows(int count) {
        int shown = Math.max(1, Math.min(rows.size(), count));
        if (getComponentCount() == shown) {
            return;
        }
        removeAll();
        for (int i = 0; i < shown; i++) {
            add(rows.get(i));
        }
        revalidate();
        repaint();
    }

    /** The cards that take part in the layout now. */
    int shownRowsForUnitTest() {
        return getComponentCount();
    }

    /** One general card and no cylinder: not connected, no tables. */
    boolean isGeneral() {
        return getComponentCount() == 1 && rows.size() > 1;
    }

    String textForUnitTest(int index) {
        return rows.get(index).sentence.getText();
    }

    @Nullable
    VeStatus.Level levelForUnitTest(int index) {
        return rows.get(index).level;
    }

    /** "AFR 13.1   target 14.0", or empty without a reading. */
    String readingForUnitTest(int index) {
        return rows.get(index).reading.text();
    }

    /**
     * Where the effective target comes from as the card shows it: in the column under the sentence, or side by side
     * the short text, where it has room; empty while it shows the tune's target or the sentence needs the room.
     */
    String originForUnitTest(int index) {
        Row row = rows.get(index);
        return row.origin.isVisible() ? row.origin.getText() : row.originBeside.isVisible() ? row.originBeside.getText()
            : "";
    }

    /** The measured AFR or lambda of one cylinder and its target, as the tune shows them. */
    static final class Reading {
        static final Reading NONE = new Reading("", "", "");
        /** "AFR" or "λ". */
        final String unit;
        /** "13.1" or "0.97"; empty without a reading. */
        final String now;
        /** "14.0" or "1.00", the target live tuning aims at; empty without a target. */
        final String target;
        /**
         * Where the target comes from when it is not the target table's, "table 14.0, +4 % fuel for hot air"; empty when
         * it is ([tag:ve_effective_target]).
         */
        final String origin;
        /** The same without the reason, "table 14.0, +4 % fuel", where the card has less room. */
        final String originShort;

        Reading(String unit, String now, String target) {
            this(unit, now, target, "", "");
        }

        Reading(String unit, String now, String target, String origin, String originShort) {
            this.unit = unit;
            this.now = now;
            this.target = target;
            this.origin = origin;
            this.originShort = originShort;
        }

        /** "AFR 13.1   target 14.0", "λ 0.97", or empty. */
        String text() {
            if (now.isEmpty()) {
                return "";
            }
            return unit + " " + now + (target.isEmpty() ? "" : "   target " + target);
        }

        /**
         * [tag:ve_card_on_target] How far the reading is from the target, by these two texts: 0.05 is 5 % lean, -0.05
         * 5 % rich; NaN without one of them. With the read-out smoothing Off the card asks it of the numbers calmed as
         * in Normal, which are not the ones it prints.
         */
        double off() {
            return now.isEmpty() || target.isEmpty() ? Double.NaN
                : Double.parseDouble(now) / Double.parseDouble(target) - 1;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Reading)) {
                return false;
            }
            Reading other = (Reading) o;
            return unit.equals(other.unit) && now.equals(other.now) && target.equals(other.target)
                && origin.equals(other.origin) && originShort.equals(other.originShort);
        }

        @Override
        public int hashCode() {
            return Objects.hash(unit, now, target, origin, originShort);
        }
    }

    /** One cylinder's card. */
    static final class Row extends JPanel {
        final JLabel icon = new JLabel();
        final JLabel name = new JLabel();
        /** The sentence; the card paints it in {@link #text}, wrapped. */
        final JLabel sentence = new JLabel();
        final VeMessageArea text = new VeMessageArea(SENTENCE_LINES, SENTENCE_LINES, sentence);
        /** The measured AFR or lambda, large. */
        final JLabel measured = new JLabel("", SwingConstants.TRAILING);
        final JLabel unit = new JLabel();
        final JLabel target = new JLabel();
        /** "target" above the target's number in the column; hidden elsewhere, where the label says it. */
        final JLabel targetCaption = new JLabel("target", SwingConstants.TRAILING);
        /**
         * Where the effective target comes from, in the column on the sentence's second line while the sentence takes
         * one; whole or short, whichever fits that line, else hidden.
         */
        final JLabel origin = new JLabel();
        /** The same short, left of the reading side by side, while the sentence keeps its lines without its room. */
        final JLabel originBeside = new JLabel("", SwingConstants.TRAILING);
        /**
         * [tag:ve_label_spare] Room right of the name and of the target, inside the gap or the margin there: at the
         * screen's 125 % to 200 % the words are drawn up to this much wider than they measure.
         */
        private static final int SPARE = 6;
        /** What the card was laid out for last, so that a new reading of the same sentence lays nothing out again. */
        private String laidOutFor = "";
        Reading reading = Reading.NONE;
        @Nullable
        VeStatus.Level level;
        boolean horizontal;
        /** The reading on one line, the target beside the value; one sentence line kept. */
        boolean inline;
        private float grown = 1;

        Row(String cylinder) {
            super(null);
            setOpaque(false);
            name.setText(cylinder);
            add(icon);
            add(name);
            add(text);
            add(measured);
            add(unit);
            add(target);
            add(targetCaption);
            add(origin);
            add(originBeside);
            origin.setVisible(false);
            originBeside.setVisible(false);
            fonts();
            clear();
        }

        @Override
        public void updateUI() {
            super.updateUI();
            if (text != null) {
                fonts();
                colours();
            }
        }

        static Font base() {
            Font base = UIManager.getFont("Label.font");
            return base != null ? base : new JLabel().getFont();
        }

        private void fonts() {
            Font base = grown == 1 ? base() : base().deriveFont(base().getSize2D() * grown);
            name.setFont(base.deriveFont(Font.BOLD, base.getSize2D() * NAME_SCALE));
            measured.setFont(base.deriveFont(Font.BOLD, base.getSize2D()
                * (inline ? READING_SCALE_INLINE : horizontal ? READING_SCALE_STRIP : READING_SCALE)));
            unit.setFont(base.deriveFont(Font.PLAIN, base.getSize2D()));
            target.setFont(stacked() ? base.deriveFont(Font.BOLD, base.getSize2D() * TARGET_SCALE_COLUMN)
                : base.deriveFont(Font.PLAIN, base.getSize2D() * TARGET_SCALE));
            targetCaption.setFont(base.deriveFont(Font.PLAIN, base.getSize2D()));
            for (JLabel ended : new JLabel[]{target, targetCaption}) {
                ended.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, px(SPARE)));
            }
            targetCaption.setVisible(stacked());
            showTarget();
            text.setTextStyle(Font.BOLD, SENTENCE_SCALE * grown);
            origin.setFont(base.deriveFont(Font.PLAIN, base.getSize2D()));
            originBeside.setFont(base.deriveFont(Font.PLAIN, base.getSize2D()));
            showOrigin();
            int size = Math.round(base.getSize2D() * SENTENCE_SCALE) + 4;
            icon.setPreferredSize(new Dimension(size, size));
            if (level != null) {
                icon.setIcon(new LevelIcon(level, size - 2, strong(level)));
            }
        }

        void setGrown(float grown) {
            if (this.grown != grown) {
                this.grown = grown;
                fonts();
                invalidate();
            }
        }

        void setInline(boolean inline) {
            if (this.inline != inline) {
                this.inline = inline;
                fonts();
                invalidate();
            }
        }

        void setHorizontal(boolean horizontal) {
            if (this.horizontal != horizontal) {
                this.horizontal = horizontal;
                fonts();
                invalidate();
            }
        }

        private int px(float size) {
            return Math.round(size * grown * VeCellTarget.unit());
        }

        private Insets pad() {
            // Room on the left for the bar that marks a problem; tighter in the strip, where height is short.
            return horizontal ? new Insets(px(3), px(14), px(3), px(10)) : new Insets(px(6), px(12), px(6), px(10));
        }

        private FontMetrics metrics(JLabel label) {
            return label.getFontMetrics(label.getFont());
        }

        /** Room for the widest measured value with its unit, so that the numbers keep their place. */
        private int numberWidth() {
            return metrics(measured).stringWidth("88.8") + px(4) + metrics(unit).stringWidth("AFR");
        }

        private int targetWidth() {
            return stacked() ? Math.max(metrics(target).stringWidth("88.8"), metrics(targetCaption).stringWidth("target"))
                : metrics(target).stringWidth("target 88.8");
        }

        /** In the column: the target's number large under its caption, beside the reading. */
        private boolean stacked() {
            return !horizontal && !inline;
        }

        /**
         * The target beside the value on its baseline: in the column, where the sentence has its own lines below, and
         * in the full-width cards; under the value in the strip, where the sentence needs the width.
         */
        private boolean beside() {
            return inline || !horizontal;
        }

        /** The reading's room: the value with its unit, and the target beside or under them. */
        private int readingWidth() {
            return beside() ? numberWidth() + px(10) + targetWidth() : Math.max(numberWidth(), targetWidth());
        }

        private int readingHeight() {
            int big = metrics(measured).getHeight();
            if (stacked()) {
                return Math.max(big, metrics(targetCaption).getHeight() + metrics(target).getHeight() - px(4));
            }
            return big + (beside() ? 0 : metrics(target).getHeight() - px(4));
        }

        private int lineHeight() {
            return Math.max(icon.getPreferredSize().height, name.getPreferredSize().height);
        }

        /** Where the target comes from while it is not the table's; {@link #doLayout} decides where it has room. */
        private void showOrigin() {
            boolean any = !reading.origin.isEmpty() && !reading.now.isEmpty();
            origin.setText(any ? reading.origin : "");
            originBeside.setText(any ? reading.originShort : "");
            if (!any || horizontal) {
                origin.setVisible(false);
            }
            if (!any || !horizontal) {
                originBeside.setVisible(false);
            }
        }

        /** Everything the place of the origin depends on besides the reading's numbers. */
        private String layoutKey() {
            return sentence.getText() + '\u0000' + reading.origin + '\u0000' + reading.originShort + '\u0000'
                + getWidth() + 'x' + getHeight() + (horizontal ? "h" : "") + (inline ? "i" : "");
        }

        @Override
        public Dimension getPreferredSize() {
            Insets pad = pad();
            int sentence = text.getPreferredSize().height;
            int height = horizontal ? Math.max(Math.max(lineHeight(), readingHeight()), sentence)
                : Math.max(lineHeight(), readingHeight()) + px(2) + sentence;
            int width = icon.getPreferredSize().width + px(6) + name.getPreferredSize().width + px(12) + readingWidth();
            return new Dimension(pad.left + width + pad.right, pad.top + height + pad.bottom);
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        public void doLayout() {
            Insets pad = pad();
            int left = pad.left;
            int right = getWidth() - pad.right;
            int top = pad.top;
            laidOutFor = layoutKey();
            int bottom = getHeight() - pad.bottom;
            Dimension iconSize = icon.getPreferredSize();
            int sentence = text.getPreferredSize().height;
            int line = horizontal ? lineHeight() : Math.max(lineHeight(), readingHeight());
            // The first line, or the middle of the card side by side: icon, name, then the reading at the right.
            int lineTop = horizontal ? top + (bottom - top - line) / 2 : top;
            icon.setBounds(left, lineTop + (line - iconSize.height) / 2, iconSize.width, iconSize.height);
            int x = left + iconSize.width + px(6);
            Dimension nameSize = name.getPreferredSize();
            int readingLeft = right - readingWidth();
            int nameWidth = Math.max(0, Math.min(nameSize.width, (horizontal ? right : readingLeft) - x));
            name.setBounds(x, lineTop + (line - nameSize.height) / 2, nameWidth + px(SPARE), nameSize.height);
            placeReading(readingLeft, right, horizontal ? top + (bottom - top - readingHeight()) / 2 : lineTop);
            if (horizontal) {
                int from = x + (name.getText().isEmpty() ? 0 : nameWidth + px(12));
                int to = reading.now.isEmpty() ? right : readingLeft - px(12);
                FontMetrics metrics = text.getFontMetrics(text.getFont());
                // Where the target comes from, left of the reading, only where the sentence keeps its lines whole.
                int beside = originBeside.getText().isEmpty() ? 0 : originBeside.getPreferredSize().width + px(12);
                boolean besideShown = beside > 0 && to - beside - from > 0
                    && keepsLines(metrics, Math.max(0, to - from), to - beside - from);
                originBeside.setVisible(besideShown);
                if (besideShown) {
                    to -= beside;
                    Dimension size = originBeside.getPreferredSize();
                    originBeside.setBounds(to + px(12), top + (bottom - top - size.height) / 2, size.width,
                        size.height);
                }
                int width = Math.max(0, to - from);
                // The lines it takes, in the middle of the card; their room stays the same.
                int used = Math.max(1, Math.min(text.maxLines(), text.wrapped(metrics, width).size()))
                    * metrics.getHeight();
                text.setBounds(from, top + (bottom - top - used) / 2, width, sentence);
            } else if (name.getText().isEmpty() && reading.now.isEmpty()) {
                // What the pane waits for: the sentence beside the icon.
                text.setBounds(x, lineTop + Math.max(0, (line - text.getFontMetrics(text.getFont()).getHeight()) / 2),
                    Math.max(0, right - x), sentence);
            } else {
                // The sentence under the reading; where the target comes from on its second line while it takes one.
                int textTop = lineTop + line + px(2);
                int width = Math.max(0, right - left);
                text.setBounds(left, textTop, width, sentence);
                placeOrigin(left, width, textTop);
            }
        }

        /** In the column: the origin, whole or short, on the sentence's free second line; hidden where it has none. */
        private void placeOrigin(int left, int width, int textTop) {
            FontMetrics lineMetrics = text.getFontMetrics(text.getFont());
            String shown = "";
            if (!reading.origin.isEmpty() && !reading.now.isEmpty() && SENTENCE_LINES > 1
                && text.wrapped(lineMetrics, width).size() <= 1) {
                FontMetrics own = metrics(origin);
                shown = own.stringWidth(reading.origin) <= width ? reading.origin
                    : own.stringWidth(reading.originShort) <= width ? reading.originShort : "";
            }
            origin.setVisible(!shown.isEmpty());
            if (shown.isEmpty()) {
                return;
            }
            if (!shown.equals(origin.getText())) {
                origin.setText(shown);
            }
            int height = metrics(origin).getHeight();
            int slot = textTop + lineMetrics.getHeight();
            origin.setBounds(left, slot + Math.max(0, (lineMetrics.getHeight() - height) / 2), width, height);
        }

        /** The sentence takes no more lines at the narrower width than at the wider one, and is not cut there. */
        private boolean keepsLines(FontMetrics metrics, int wider, int narrower) {
            List<String> all = text.wrapped(metrics, wider);
            List<String> less = text.wrapped(metrics, narrower);
            boolean cut = !less.isEmpty() && less.get(less.size() - 1).endsWith(VeMessageArea.MORE);
            return less.size() <= Math.max(1, all.size()) && !cut;
        }

        /** The measured value right aligned in its room with its unit, and the target beside or right aligned below. */
        private void placeReading(int from, int right, int blockTop) {
            FontMetrics big = metrics(measured);
            FontMetrics small = metrics(unit);
            FontMetrics side = metrics(target);
            int unitWidth = small.stringWidth("AFR");
            int baseline = blockTop + big.getAscent();
            int numbersRight = beside() ? right - targetWidth() - px(10) : right;
            int unitLeft = numbersRight - unitWidth;
            measured.setBounds(from, baseline - big.getAscent(), Math.max(0, unitLeft - px(4) - from), big.getHeight());
            unit.setBounds(unitLeft, baseline - small.getAscent(), unitWidth + px(2), small.getHeight());
            int spare = px(SPARE);
            target.setHorizontalAlignment(SwingConstants.TRAILING);
            targetCaption.setHorizontalAlignment(SwingConstants.TRAILING);
            if (stacked()) {
                // The number on the reading's baseline, its caption right above it.
                FontMetrics caption = metrics(targetCaption);
                int numberTop = baseline - side.getAscent();
                target.setBounds(numbersRight, numberTop, right - numbersRight + spare, side.getHeight());
                int captionBaseline = numberTop + side.getAscent() - side.getAscent() * 3 / 4 - px(2);
                targetCaption.setBounds(numbersRight, captionBaseline - caption.getAscent(), right - numbersRight
                    + spare, caption.getHeight());
            } else if (beside()) {
                target.setBounds(numbersRight, baseline - side.getAscent(), right - numbersRight + spare,
                    side.getHeight());
            } else {
                target.setBounds(from, baseline + big.getDescent() - px(4), Math.max(0, right - from) + spare,
                    side.getHeight());
            }
        }

        void clear() {
            level = null;
            icon.setIcon(null);
            icon.setToolTipText(null);
            sentence.setText("");
            text.setToolTipText(null);
            setToolTipText(null);
            showReading(Reading.NONE);
            getAccessibleContext().setAccessibleName(name.getText());
            getAccessibleContext().setAccessibleDescription(null);
            colours();
            repaint();
        }

        void show(VeStatus.Line line, Reading reading) {
            boolean changed = level != line.level;
            level = line.level;
            sentence.setText(line.text);
            String tip = (line.detail == null ? line.text : line.detail) + (reading.origin.isEmpty() ? ""
                : "\n\nTarget " + reading.target + ": " + reading.origin + ".");
            // After the sentence: the area's own tooltip would only repeat the short text.
            text.setToolTipText(VeMessageArea.tooltipHtml(capital(tip)));
            setToolTipText(VeMessageArea.tooltipHtml(capital(tip)));
            if (!reading.equals(this.reading)) {
                showReading(reading);
            }
            if (changed || icon.getIcon() == null) {
                icon.setIcon(new LevelIcon(line.level, icon.getPreferredSize().height - 2, strong(line.level)));
            }
            icon.setToolTipText(line.level.spoken);
            if ((!reading.origin.isEmpty() || origin.isVisible() || originBeside.isVisible())
                && !layoutKey().equals(laidOutFor)) {
                // Whether the origin still has room beside the sentence, once per sentence and size, not per frame.
                doLayout();
            }
            colours();
            String cylinder = name.getText().isEmpty() ? "" : name.getText() + ": ";
            String said = reading.text() + (reading.origin.isEmpty() ? "" : " (" + reading.origin + ")");
            getAccessibleContext().setAccessibleName(cylinder + line.level.spoken + ": " + line.text
                + (said.isEmpty() ? "" : ", " + said));
            getAccessibleContext().setAccessibleDescription(tip);
            repaint();
        }

        private void showReading(Reading reading) {
            boolean moved = reading.now.isEmpty() != this.reading.now.isEmpty();
            this.reading = reading;
            measured.setText(reading.now);
            unit.setText(reading.now.isEmpty() ? "" : reading.unit);
            showTarget();
            showOrigin();
            if (moved) {
                // The sentence takes the reading's room while there is none.
                doLayout();
            }
        }

        /** "AFR 13.1   target 14.0", or empty. */
        String readingText() {
            return reading.text();
        }

        /** The target as shown, caption and number: "target 14.0", or empty. */
        String targetText() {
            return targetCaption.isVisible() && !target.getText().isEmpty() ? "target " + target.getText()
                : target.getText();
        }

        private void showTarget() {
            boolean none = reading.target.isEmpty() || reading.now.isEmpty();
            target.setText(none ? "" : stacked() ? reading.target : "target " + reading.target);
            targetCaption.setText(none ? "" : "target");
        }

        private void colours() {
            Color colour = level == null ? UIManager.getColor("Label.foreground")
                : strong(level) ? background(level) : foreground(level);
            if (colour != null) {
                name.setForeground(colour);
                measured.setForeground(colour);
                target.setForeground(colour);
                targetCaption.setForeground(colour);
                unit.setForeground(colour);
                text.setOwnForeground(colour);
                origin.setForeground(colour);
                originBeside.setForeground(colour);
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (level == null) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int arc = px(TuningStyle.ARC);
                g2.setColor(fill(level));
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), arc, arc);
                if (level == VeStatus.Level.ACTION) {
                    // A frame and a bar at the edge: cues besides the tint for a printout or a colour-blind eye.
                    float stroke = Math.max(2f, 2f * VeCellTarget.unit());
                    g2.setColor(dot(level));
                    g2.setStroke(new BasicStroke(stroke));
                    int inset = Math.round(stroke / 2);
                    g2.drawRoundRect(inset, inset, getWidth() - 2 * inset - 1, getHeight() - 2 * inset - 1, arc, arc);
                    g2.fillRoundRect(0, 0, px(6), getHeight(), arc / 2, arc / 2);
                }
            } finally {
                g2.dispose();
            }
        }
    }

    /** A problem is written light on the level's strong colour; every other level dark on its tint. */
    static boolean strong(VeStatus.Level level) {
        return level == VeStatus.Level.DANGER;
    }

    /** The card's fill: the strong colour for a problem, else the level's tint. */
    static Color fill(VeStatus.Level level) {
        return strong(level) ? foreground(level) : background(level);
    }

    static String capital(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    static Color dot(VeStatus.Level level) {
        return level == VeStatus.Level.OFF_TARGET ? foreground(level)
            : TuningStyle.color("Console.Status." + level.colours + ".dot", Color.GRAY);
    }

    static Color background(VeStatus.Level level) {
        return TuningStyle.color("Console.Status." + level.colours + ".background", Color.LIGHT_GRAY);
    }

    /** Off target is a plain card: the console's own text on it, which reads stronger than a waiting card's. */
    static Color foreground(VeStatus.Level level) {
        return level == VeStatus.Level.OFF_TARGET ? TuningStyle.text()
            : TuningStyle.color("Console.Status." + level.colours + ".foreground", Color.BLACK);
    }

    /**
     * The level by shape: a triangle with "!" for a problem, a circle with "!" when it needs the operator, an
     * hourglass while it waits, a circle with a tick while it works on target, an empty ring while it works off target,
     * a ring with a dash when nothing runs.
     */
    static final class LevelIcon implements Icon {
        private final VeStatus.Level level;
        private final int size;
        /** On a card filled with the strong colour: the shape in the light colour, its inside in the strong one. */
        private final boolean inverted;

        LevelIcon(VeStatus.Level level, int size) {
            this(level, size, false);
        }

        LevelIcon(VeStatus.Level level, int size, boolean inverted) {
            this.level = level;
            this.size = Math.max(10, size);
            this.inverted = inverted;
        }

        VeStatus.Level levelForUnitTest() {
            return level;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.translate(x, y);
                float s = size;
                Color shape = inverted ? background(level) : dot(level);
                Color inner = inverted ? foreground(level) : background(level);
                g2.setStroke(new BasicStroke(Math.max(1.5f, s / 10), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                switch (level) {
                    case DANGER: {
                        Path2D triangle = new Path2D.Float();
                        triangle.moveTo(s / 2, 0);
                        triangle.lineTo(s, s * 0.92);
                        triangle.lineTo(0, s * 0.92);
                        triangle.closePath();
                        g2.setColor(shape);
                        g2.fill(triangle);
                        exclamation(g2, inner, s, s * 0.30f, s * 0.62f, s * 0.78f);
                        break;
                    }
                    case ACTION:
                        g2.setColor(shape);
                        g2.fillOval(0, 0, size, size);
                        exclamation(g2, inner, s, s * 0.20f, s * 0.56f, s * 0.75f);
                        break;
                    case WAITING: {
                        Path2D glass = new Path2D.Float();
                        glass.moveTo(s * 0.2, s * 0.05);
                        glass.lineTo(s * 0.8, s * 0.05);
                        glass.lineTo(s * 0.2, s * 0.95);
                        glass.lineTo(s * 0.8, s * 0.95);
                        glass.closePath();
                        g2.setColor(shape);
                        g2.draw(glass);
                        break;
                    }
                    case WORKING: {
                        g2.setColor(shape);
                        g2.fillOval(0, 0, size, size);
                        Path2D tick = new Path2D.Float();
                        tick.moveTo(s * 0.26, s * 0.52);
                        tick.lineTo(s * 0.44, s * 0.70);
                        tick.lineTo(s * 0.76, s * 0.32);
                        g2.setColor(inner);
                        g2.setStroke(new BasicStroke(Math.max(2f, s / 7), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                        g2.draw(tick);
                        break;
                    }
                    case OFF_TARGET:
                        g2.setColor(shape);
                        g2.drawOval(1, 1, size - 2, size - 2);
                        break;
                    default:
                        g2.setColor(shape);
                        g2.drawOval(1, 1, size - 2, size - 2);
                        g2.drawLine(Math.round(s * 0.3f), size / 2, Math.round(s * 0.7f), size / 2);
                }
            } finally {
                g2.dispose();
            }
        }

        private static void exclamation(Graphics2D g2, Color color, float s, float top, float bottom, float dot) {
            g2.setColor(color);
            g2.setStroke(new BasicStroke(Math.max(2f, s / 8), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.drawLine(Math.round(s / 2), Math.round(top), Math.round(s / 2), Math.round(bottom));
            g2.drawLine(Math.round(s / 2), Math.round(dot), Math.round(s / 2), Math.round(dot));
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }
    }
}
