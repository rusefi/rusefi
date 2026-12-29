package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.util.Locale;
import java.util.function.IntPredicate;

/**
 * The dyno cockpit of the VE Autotune pane: RPM and load large, one card per cylinder ({@link VeStatusStrip}), the cell
 * target box ({@link VeCellTarget}) and a small count of the shown table's cells. On a wide pane it is a column at the
 * right of the table; on a narrow one ({@link #setWide} false) a strip above it with the same parts side by side, the
 * target box smaller. It only shows what the pane gives it; switching the arrangement keeps everything shown.
 */
final class VeCockpit extends JPanel {
    /** Width of the column at 100 %. */
    static final int WIDTH = 340;
    /** The column narrows down to this width at 100 % where the table needs the room, as on a 1280 px screen. */
    static final String PARTS = " · ";
    static final String ON_TARGET = "on target";
    static final int NARROWEST = 280;
    /** The pane is wide from this width at 100 %: the cockpit is a column at the right, else a strip above the table. */
    static final int WIDE_FROM = 1100;
    /**
     * [tag:ve_sentence_lines] In a font wider than the console's on Windows, the narrowest pane at 100 % whose strip, or
     * cards at full width, keep the lines every problem needs; in a narrower pane the table needs that height more.
     */
    static final int STRIP_WHOLE_FROM = 700;
    /**
     * [tag:ve_grown_column] On a larger pane the column's width and every word, number and space in it grow together
     * in steps of a tenth, so that the live numbers read from further away: from {@link #GROWS_FROM} plus a
     * {@link #GROWN_STEP} of pane height at 100 % on, one more step each, up to {@link #GROWN_MOST} tenths. The size
     * follows from the pane's size, the console's font, the tables' columns and whether the Settings are open, never
     * from the data shown, so nothing changes size by itself while the engine runs. The table and the open Settings come
     * first: whatever the table shows beside the usual column it shows beside a grown one ({@link #growFor}), and while
     * the Settings are open the column has its usual size.
     */
    static final int GROWS_FROM = 700;
    static final int GROWN_STEP = 60;
    static final int GROWN_MOST = 4;
    /** The width one step adds to the column at 100 %: less than a tenth, as the words have room to spare there. */
    static final int GROWN_WIDTH = 25;
    /** The spacing grid at 100 %. */
    static final int SMALL = 4;
    static final int GAP = 8;
    static final int PAD = 12;
    /**
     * Live numbers against the console's normal font, in the column and in the strip: below the cylinders' AFR
     * ({@link VeStatusStrip#READING_SCALE}), above everything else.
     */
    static final float LIVE_SCALE = 2.4f;
    static final float LIVE_SCALE_STRIP = 1.6f;
    /**
     * The target box's least height in the column at 100 %, its caption and status lines included: the cell itself
     * keeps about 60 px, so the crosshair still shows which way the engine leans. The column's floor keeps it, open
     * Settings scroll instead. Only a pane lower than that floor leaves the box out rather than squeeze it.
     */
    static final int MIN_TARGET_HEIGHT = 130;
    /** Beside the table on a low screen the target box shows from this share of {@link #MIN_TARGET_HEIGHT}. */
    static final double SIDE_TARGET_SHARE = 0.54;
    /** The strip gives the target box at most this share of its width. */
    static final double STRIP_TARGET_SHARE = 0.25;
    /** With room to spare the column's target box grows up to this height against its width. */
    static final double TALLEST_TARGET = 1.4;
    static final String NO_VALUE = "\u2014";
    /** The counts and the live numbers' captions against the console's normal font. */
    static final float COUNTS_SCALE = 0.92f;

    final VeStatusStrip cylinders;
    final VeCellTarget target = new VeCellTarget();
    /** Room for five digits: some engines rev past 9 999 rpm. */
    final Tile rpm = new Tile("RPM", "88888");
    final Tile load = new Tile("Load", "888.8");
    /** [tag:ve_cell_need] The cells of the table(s) shown, counted by what they still need. */
    final JLabel countsText = new JLabel();
    final VeMessageArea counts = new VeMessageArea(1, 3, countsText);
    /** Separates the counts; never left at the end or the start of a wrapped line. */
    static final String SEPARATOR = "\u00b7";
    /** The largest count the line keeps room for: the cells of a 24 x 16 table. */
    private static final int MOST_CELLS = 384;
    private static final int[] MOST = new int[VeCellNeed.Look.values().length];

    static {
        java.util.Arrays.fill(MOST, MOST_CELLS);
    }

    private boolean wide = true;
    /** [tag:ve_grown_column] The tenths the column is larger by; the strip and the cards over the table never are. */
    private int tenths;
    /** The most steps; 0 in a test that asks what the pane shows with the usual column. */
    int mostGrownForUnitTest = GROWN_MOST;
    /** See {@link #setArrangement}. */
    private boolean side;
    /** The column's card insets, also while it is a strip. */
    private Insets columnInsets = new Insets(0, 0, 0, 0);
    /** The width the table leaves for the column; see {@link #setRoom}. */
    private int room = Integer.MAX_VALUE;
    /** The width the strip or the cards over the table have; see {@link #setStripRoom}. */
    private int stripRoom;

    VeCockpit(VeStatusStrip cylinders) {
        super(null);
        this.cylinders = cylinders;
        setLayout(new Arrangement());
        add(rpm);
        add(load);
        add(cylinders);
        add(target);
        add(counts);
        counts.setSeparator(SEPARATOR);
        // [tag:ve_fixed_status_height] The height comes from this text, never from the numbers shown.
        counts.setKeepsHeight(true);
        counts.setReserveText(countsText(MOST));
        counts.setFixedToolTip(VeMessageArea.tooltipHtml(COUNTS_TIP));
        rpm.getAccessibleContext().setAccessibleName("RPM");
        load.getAccessibleContext().setAccessibleName("Load");
        getAccessibleContext().setAccessibleName("Live numbers");
        style();
        showCounts(null);
    }

    static final String COUNTS_TIP = "Cells of the table shown, both tables in the Both view, by what they still "
        + "need; where one table stands for both cylinders each cell counts once, Done where both are done. The To "
        + "do view shows which. Done: close enough to the target to be left alone; Settings says how close. Still "
        + "off: measured further from the target than that. Ride more: not enough steady data yet, or just changed "
        + "and being measured again. No data yet: little or no steady data, and riding can still fill it. Cells that "
        + "cannot be tuned now are not counted here.";

    @Override
    public void updateUI() {
        super.updateUI();
        if (target != null) {
            style();
        }
    }

    private int px(float size) {
        return Math.round(size * grown() * VeCellTarget.unit());
    }

    /** [tag:ve_grown_column] How much larger than usual everything in the column is now; 1 for the strip. */
    float grown() {
        return grown(wide ? tenths : 0);
    }

    private static float grown(int tenths) {
        return (10 + tenths) / 10f;
    }

    /** The column's width where the table leaves the room, this many tenths larger. */
    static int widest(int tenths) {
        return Math.round((WIDTH + tenths * GROWN_WIDTH) * VeCellTarget.unit());
    }

    /**
     * [tag:ve_grown_column] Takes the column's size for this pane. A step comes only with its whole width: in less the
     * larger words would run into each other.
     * @param paneHeight 0 for the usual size
     * @param holds whether the table keeps all it has beside a column this wide
     */
    void growFor(int paneWidth, int paneHeight, IntPredicate holds) {
        int next = 0;
        while (next < mostGrownForUnitTest && wideFor(paneWidth) && paneHeight >= Math.round((GROWS_FROM + (next + 1)
                * GROWN_STEP) * VeCellTarget.unit()) && holds.test(widest(next + 1))) {
            next++;
        }
        if (tenths != next) {
            tenths = next;
            style();
            revalidate();
            repaint();
        }
    }

    /**
     * The card look of the theme as a column; a flat strip above the table, where every pixel of height counts and its
     * parts have their own backgrounds. Plain colours, so set again when the theme changes.
     */
    private void style() {
        if (wide) {
            TuningStyle.styleCard(this, px(PAD), px(PAD));
            columnInsets = getInsets();
        } else {
            setBorder(BorderFactory.createEmptyBorder());
            setOpaque(false);
        }
        for (Tile tile : new Tile[]{rpm, load}) {
            TuningStyle.styleSection(tile, px(wide ? SMALL : 2), px(GAP));
            tile.fonts(wide ? LIVE_SCALE : LIVE_SCALE_STRIP, grown());
        }
        cylinders.setGrown(grown());
        target.setGrown(grown());
        counts.setTextStyle(Font.PLAIN, COUNTS_SCALE * grown());
        // Secondary text, but in the text colour: the muted one reads too faintly on the dark theme's card.
        counts.setOwnForeground(TuningStyle.text());
        // The cell's value stays below the cylinders' AFR, the number that matters most.
        Font base = UIManager.getFont("Label.font");
        float size = base != null ? base.getSize2D() : new JLabel().getFont().getSize2D();
        target.setLargestValueSize(size * grown() * (wide ? VeStatusStrip.READING_SCALE
            : side ? VeStatusStrip.READING_SCALE_INLINE : VeStatusStrip.READING_SCALE_STRIP));
    }

    /** A column at the right of the table (wide pane), or a strip above it. */
    void setWide(boolean wide) {
        setArrangement(wide, false);
    }

    /**
     * @param wide a column at the right of the table with the cards in it
     * @param side on a low screen: the cards leave for the full width over the table (the pane places them, inline)
     *             and the rest is a narrow column at the right of the table; else the strip above the table
     */
    void setArrangement(boolean wide, boolean side) {
        side = side && !wide;
        if (this.wide == wide && this.side == side) {
            return;
        }
        this.wide = wide;
        this.side = side;
        cylinders.setInline(side);
        cylinders.setHorizontal(!wide);
        target.setCompact(!wide);
        if (side) {
            if (cylinders.getParent() == this) {
                remove(cylinders);
            }
        } else if (cylinders.getParent() != this) {
            if (cylinders.getParent() != null) {
                cylinders.getParent().remove(cylinders);
            }
            add(cylinders, 2);
        }
        style();
        invalidate();
        repaint();
    }

    /** The cards are over the table and this is a narrow column beside it. */
    boolean isSide() {
        return side;
    }

    /** The narrow column's width: both live numbers side by side, and room for a readable target box. */
    int sideWidth() {
        int live = rpm.getPreferredSize().width + px(GAP) + load.getPreferredSize().width;
        return Math.max(live, px(VeCellTarget.MIN_WIDTH) + px(GAP));
    }

    /** The narrow column's least height: the live numbers and the counts. */
    int sideFloor() {
        return Math.max(rpm.getPreferredSize().height, load.getPreferredSize().height) + px(GAP)
            + counts.getPreferredSize().height;
    }

    /** The strip's height when it holds the cards with their sentence lines, whatever they say now. */
    int stripHeightWithCards() {
        ((Arrangement) getLayout()).measureCards();
        return Math.max(((Arrangement) getLayout()).liveColumnHeight(), cylinders.stripHeight());
    }

    boolean isWide() {
        return wide;
    }

    /**
     * The least height of the column: the live numbers, every cylinder card and the counts, whole, and with
     * {@code withTarget} (live tuning or a preview collects) a target box of {@link #MIN_TARGET_HEIGHT}. Open Settings
     * give way to it, so the target box stays in the column while the operator changes limits with the engine running
     * ([tag:ve_cockpit_column_floor]).
     */
    int columnFloor(boolean withTarget) {
        ((Arrangement) getLayout()).measureCards();
        Insets insets = columnInsets;
        int tiles = Math.max(rpm.getPreferredSize().height, load.getPreferredSize().height);
        return insets.top + tiles + px(GAP) + cylinders.getPreferredSize().height + px(GAP)
            + (withTarget ? px(MIN_TARGET_HEIGHT) + px(GAP) : 0) + counts.getPreferredSize().height + insets.bottom;
    }

    /**
     * The column's width: {@link #WIDTH}, narrower down to {@link #NARROWEST} when the table leaves no more room
     * ({@link #setRoom}). [tag:ve_joint_table] The same for one target as for two: a column that two targets make wider
     * can take the room that shows the second table, which takes the second target away and brings both back.
     */
    int columnWidth() {
        return ((Arrangement) getLayout()).columnWidth();
    }

    /** The width the table leaves beside it for the column, gap taken; the column is {@link #NARROWEST} below that. */
    void setRoom(int room) {
        this.room = room;
    }

    /** [tag:ve_sentence_lines] The full width, that of the strip and of the cards over the table. */
    void setStripRoom(int stripRoom) {
        this.stripRoom = stripRoom;
    }

    /** The strip's height above the table. */
    int stripHeight() {
        return ((Arrangement) getLayout()).stripHeight();
    }

    /** Whether a pane of this width shows the cockpit as a column. */
    static boolean wideFor(int paneWidth) {
        return paneWidth >= Math.round(WIDE_FROM * VeCellTarget.unit());
    }

    /**
     * RPM and load now; NaN without a reading.
     * @param loadUnit the load's unit as the table's axis shows it
     * @param loadRatio the load's display ratio, for its decimals
     */
    void showLive(double rpmValue, double loadValue, String loadUnit, double loadRatio) {
        rpm.show(Double.isFinite(rpmValue) ? Long.toString((long) Math.rint(rpmValue)) : NO_VALUE, "");
        load.show(Double.isFinite(loadValue) ? loadText(loadValue, loadRatio) : NO_VALUE, loadUnit);
    }

    /**
     * The load read-out with a fixed count of decimals, so that it never changes width as it moves: one in kPa
     * ("103.0", "49.0"), two in psi.
     */
    static String loadText(double value, double ratio) {
        boolean kpa = Math.abs(ratio - 1) < 1e-9;
        // Never "-0.0".
        double shown = Math.abs(value) < (kpa ? 0.05 : 0.005) ? 0 : value;
        return String.format(Locale.ROOT, kpa ? "%.1f" : "%.2f", shown);
    }

    void showCounts(int[] cells, int noData) {
        showCounts(cells == null ? null : new int[]{cells[0], cells[1], cells[2], noData});
    }

    static String countsText(int[] cells, int noData) {
        return countsText(new int[]{cells[0], cells[1], cells[2], noData});
    }

    /** @param cells [tag:ve_cell_need] the cells per {@link VeCellNeed.Look}, by its ordinal; null without tables */
    void showCounts(@Nullable int[] cells) {
        String text = cells == null ? "" : countsText(cells);
        if (!text.equals(countsText.getText())) {
            countsText.setText(text);
        }
    }

    /** "Done 35 · Still off 0 · Ride more 34 · No data yet 300". */
    static String countsText(int[] cells) {
        return countsFrom(cells, 0);
    }

    /** The second line of the counts, the longer one, where they take two. */
    private static String lastCounts(int[] cells) {
        return countsFrom(cells, 2);
    }

    /** From this one of {@link VeCellNeed#COUNTED}. A count keeps its number; a line breaks only between two counts. */
    private static String countsFrom(int[] cells, int from) {
        StringBuilder text = new StringBuilder();
        for (int i = from; i < VeCellNeed.COUNTED.length; i++) {
            VeCellNeed.Look look = VeCellNeed.COUNTED[i];
            text.append(i == from ? "" : " " + SEPARATOR + " ").append(look.label.replace(' ', VeMessageArea.NO_BREAK))
                .append(VeMessageArea.NO_BREAK).append(cells[look.ordinal()]);
        }
        return text.toString();
    }

    String countsForUnitTest() {
        return countsText.getText();
    }

    /** One live number: a small caption, the value large and right aligned in a fixed width, and its unit. */
    static final class Tile extends JPanel {
        /** [tag:ve_label_spare] Room right of each word, in the gap or the margin there, as on the cylinders' cards. */
        private static final int SPARE = 6;
        final JLabel caption;
        final JLabel value = new JLabel(NO_VALUE, SwingConstants.TRAILING);
        final JLabel unit = new JLabel();
        /** The widest value it keeps room for, so the digits do not move. */
        private final String widest;
        /** Caption left of the value; above it when false: a wide font or a narrow column has no room for both. */
        boolean inline = true;
        private float grown = 1;

        Tile(String caption, String widest) {
            super(null);
            this.caption = new JLabel(caption);
            this.widest = widest;
            add(this.caption);
            add(value);
            add(unit);
        }

        private int px(float size) {
            return Math.round(size * grown * VeCellTarget.unit());
        }

        void fonts(float scale, float grown) {
            this.grown = grown;
            Font base = UIManager.getFont("Label.font");
            if (base == null) {
                base = new JLabel().getFont();
            }
            base = grown == 1 ? base : base.deriveFont(base.getSize2D() * grown);
            caption.setFont(base.deriveFont(Font.PLAIN, base.getSize2D() * COUNTS_SCALE));
            value.setFont(base.deriveFont(Font.BOLD, base.getSize2D() * scale));
            unit.setFont(base.deriveFont(Font.PLAIN, base.getSize2D()));
            value.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, px(SPARE)));
            caption.setForeground(TuningStyle.muted());
            value.setForeground(TuningStyle.text());
            unit.setForeground(TuningStyle.muted());
            revalidate();
        }

        void show(String number, String unitText) {
            if (!number.equals(value.getText())) {
                value.setText(number);
            }
            if (!unitText.equals(unit.getText())) {
                unit.setText(unitText);
                revalidate();
            }
            getAccessibleContext().setAccessibleDescription(number + (unitText.isEmpty() ? "" : " " + unitText));
        }

        private int valueWidth() {
            return value.getFontMetrics(value.getFont()).stringWidth(widest);
        }

        private int unitWidth() {
            String shown = unit.getText();
            return shown.isEmpty() ? 0 : unit.getFontMetrics(unit.getFont()).stringWidth(shown) + px(SMALL);
        }

        private int numbersWidth() {
            return valueWidth() + Math.max(unitWidth(), unit.getFontMetrics(unit.getFont()).stringWidth("kPa")
                + px(SMALL));
        }

        /** Whether a tile this wide holds the caption, a gap, the widest value and the unit, if it shows one. */
        boolean holdsBoth(int width) {
            Insets insets = getInsets();
            return caption.getPreferredSize().width + px(2) + valueWidth() + unitWidth()
                <= width - insets.left - insets.right;
        }

        @Override
        public Dimension getPreferredSize() {
            Insets insets = getInsets();
            FontMetrics big = value.getFontMetrics(value.getFont());
            Dimension label = caption.getPreferredSize();
            int numbers = numbersWidth();
            int width = inline ? label.width + px(GAP) + numbers : Math.max(label.width, numbers);
            int height = inline ? big.getHeight() : label.height + big.getHeight();
            return new Dimension(insets.left + width + insets.right, insets.top + height + insets.bottom);
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        public void doLayout() {
            Insets insets = getInsets();
            int right = getWidth() - insets.right;
            FontMetrics big = value.getFontMetrics(value.getFont());
            FontMetrics small = unit.getFontMetrics(unit.getFont());
            Dimension label = caption.getPreferredSize();
            int top = insets.top + (inline ? 0 : label.height);
            int baseline = top + big.getAscent();
            int unitLeft = right - unitWidth();
            value.setBounds(Math.max(insets.left, unitLeft - valueWidth() - px(2)), top,
                Math.min(valueWidth() + px(2), Math.max(0, unitLeft - insets.left)) + px(SPARE), big.getHeight());
            unit.setBounds(unitLeft + px(SMALL), baseline - small.getAscent(), unitWidth() + px(SPARE - SMALL),
                small.getHeight());
            if (inline) {
                caption.setBounds(insets.left, baseline - caption.getFontMetrics(caption.getFont()).getAscent(),
                    label.width + px(SPARE), label.height);
            } else {
                caption.setBounds(insets.left, insets.top, Math.max(0, right - insets.left), label.height);
            }
        }
    }

    /** The column (wide) or the strip (narrow); see the class comment. */
    private final class Arrangement implements LayoutManager {
        @Override
        public void addLayoutComponent(String name, Component comp) {
        }

        @Override
        public void removeLayoutComponent(Component comp) {
        }

        int columnWidth() {
            return Math.max(px(NARROWEST), Math.min(widest(wide ? tenths : 0), room));
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            Insets insets = parent.getInsets();
            int gap = px(GAP);
            if (side) {
                return new Dimension(insets.left + sideWidth() + insets.right, insets.top + sideFloor() + gap
                    + target.getMinimumSize().height + insets.bottom);
            }
            if (wide) {
                measureCards();
                int tiles = Math.max(rpm.getPreferredSize().height, load.getPreferredSize().height);
                int inner = columnWidth() - insets.left - insets.right;
                int height = tiles + gap + cylinders.getPreferredSize().height + gap + targetHeight(inner) + gap
                    + counts.getPreferredSize().height;
                return new Dimension(columnWidth(), insets.top + height + insets.bottom);
            }
            int width = liveWidth() + gap + cylinders.getPreferredSize().width + gap + target.getMinimumSize().width;
            return new Dimension(insets.left + width + insets.right, insets.top + stripHeight() + insets.bottom);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            return preferredLayoutSize(parent);
        }

        /** The target box's height in the column, side by side: as tall as its shape wants at this width. */
        private int targetHeight(int inner) {
            int n = Math.max(1, target.targets().size());
            return shapeHeight((inner - (n - 1) * px(GAP + SMALL)) / n);
        }

        private int shapeHeight(int each) {
            return Math.max(px(VeCellTarget.MIN_HEIGHT), each * VeCellTarget.HEIGHT / VeCellTarget.WIDTH);
        }

        /** As tall as it may grow with room to spare. */
        private int tallest(int each) {
            return Math.max(shapeHeight(each), (int) Math.round(each * TALLEST_TARGET));
        }

        /**
         * Without cylinders (not connected, no tables) there are no counts, and the strip puts the live numbers side
         * by side.
         */
        private boolean flat() {
            return cylinders.isGeneral();
        }

        /** The live numbers' column in the strip, wide enough for the counts below them in two lines. */
        private int liveWidth() {
            if (flat()) {
                return rpm.getPreferredSize().width + px(GAP) + load.getPreferredSize().width;
            }
            FontMetrics metrics = counts.getFontMetrics(counts.getFont());
            return Math.max(metrics.stringWidth(lastCounts(MOST)),
                Math.max(rpm.getPreferredSize().width, load.getPreferredSize().width));
        }

        /**
         * The live numbers one above the other with two lines of counts below, as the strip shows them; without tables
         * side by side, with no room kept for counts, so the checklist under the strip gets that height.
         */
        int liveColumnHeight() {
            if (flat()) {
                return Math.max(rpm.getPreferredSize().height, load.getPreferredSize().height);
            }
            FontMetrics metrics = counts.getFontMetrics(counts.getFont());
            return rpm.getPreferredSize().height + px(SMALL) + load.getPreferredSize().height + px(SMALL)
                + 2 * metrics.getHeight();
        }

        /** The target boxes' width in a strip of this width. */
        private int stripTargetWidth(int width, int n) {
            return (int) Math.min(n * px(VeCellTarget.WIDTH) + (n - 1) * px(VeCellTarget.GAP),
                Math.max(n * px(VeCellTarget.MIN_WIDTH) * 0.75, width * STRIP_TARGET_SHARE));
        }

        /**
         * [tag:ve_sentence_lines] Tells the cards how wide each arrangement makes them, and the live numbers of the
         * column whether both have their captions beside them.
         */
        void measureCards() {
            int column = columnWidth() - columnInsets.left - columnInsets.right;
            int half = (column - px(GAP)) / 2;
            boolean beside = !wide || rpm.holdsBoth(half) && load.holdsBoth(half);
            rpm.inline = beside;
            load.inline = beside;
            int width = stripRoom > 0 ? stripRoom : getWidth();
            if (width < px(STRIP_WHOLE_FROM)) {
                cylinders.setWidths(column, 0, 0);
                return;
            }
            // As with two target boxes, so the lines stay when the second one shows or goes.
            int targets = stripTargetWidth(width, Math.max(2, target.targets().size()));
            cylinders.setWidths(column, width - liveWidth() - 2 * px(GAP) - targets, width);
        }

        /** The strip's height: the cards, or the live numbers with the counts below when those are taller. */
        int stripHeight() {
            measureCards();
            return Math.max(cylinders.getPreferredSize().height, liveColumnHeight());
        }

        @Override
        public void layoutContainer(Container parent) {
            Insets insets = parent.getInsets();
            int left = insets.left;
            int top = insets.top;
            int width = parent.getWidth() - insets.left - insets.right;
            int bottom = parent.getHeight() - insets.bottom;
            int gap = px(GAP);
            if (side) {
                // The live numbers side by side, the target box below them, the counts at the bottom.
                int tiles = Math.max(rpm.getPreferredSize().height, load.getPreferredSize().height);
                int rpmWidth = Math.min(rpm.getPreferredSize().width, width);
                rpm.setBounds(left, top, rpmWidth, tiles);
                load.setBounds(left + rpmWidth + gap, top, Math.max(0, width - rpmWidth - gap), tiles);
                int countsHeight = counts.getPreferredSize().height;
                counts.setBounds(left, Math.max(top + tiles, bottom - countsHeight), width, countsHeight);
                int y = top + tiles + gap;
                int room = counts.getY() - gap - y;
                target.setStacked(target.targets().size() > 1);
                boolean shown = room >= Math.round(px(MIN_TARGET_HEIGHT) * SIDE_TARGET_SHARE);
                target.setVisible(shown);
                target.setBounds(left, y, width, shown ? room : 0);
                return;
            }
            if (wide) {
                measureCards();
                int tiles = Math.max(rpm.getPreferredSize().height, load.getPreferredSize().height);
                int half = (width - gap) / 2;
                rpm.setBounds(left, top, half, tiles);
                load.setBounds(left + half + gap, top, width - half - gap, tiles);
                int y = top + tiles + gap;
                int cards = cylinders.getPreferredSize().height;
                cylinders.setBounds(left, y, width, cards);
                y += cards + gap;
                int countsHeight = counts.getPreferredSize().height;
                int room = bottom - y - countsHeight - gap;
                int n = Math.max(1, target.targets().size());
                // Two targets one above the other when each keeps its readable height so, else side by side.
                boolean stack = n > 1 && (room - (n - 1) * px(GAP + SMALL)) / n >= px(VeCellTarget.MIN_HEIGHT);
                target.setStacked(stack);
                int height = Math.min(room, stack ? n * tallest(width) + (n - 1) * px(GAP + SMALL)
                    : tallest((width - (n - 1) * px(GAP + SMALL)) / n));
                if (height >= px(MIN_TARGET_HEIGHT)) {
                    // Short (Settings open on a low screen): the offsets line goes, so the box keeps its height.
                    target.setCompact(height < px(VeCellTarget.MIN_HEIGHT) * n);
                    target.setVisible(true);
                    target.setBounds(left, y, width, height);
                    y += height + gap;
                } else {
                    // Too short (Settings open on a low screen): the cards and numbers keep their room.
                    target.setVisible(false);
                    target.setBounds(left, y, width, 0);
                }
                counts.setBounds(left, y, width, Math.max(0, Math.min(countsHeight, bottom - y)));
                return;
            }
            int height = bottom - top;
            int live = liveWidth();
            int n = Math.max(1, target.targets().size());
            target.setStacked(false);
            int targetWidth = stripTargetWidth(width, n);
            target.setVisible(true);
            target.setBounds(left + width - targetWidth, top, targetWidth, height);
            int tile = rpm.getPreferredSize().height;
            if (flat()) {
                int rpmWidth = rpm.getPreferredSize().width;
                rpm.setBounds(left, top, rpmWidth, tile);
                load.setBounds(left + rpmWidth + gap, top, Math.max(0, live - rpmWidth - gap),
                    load.getPreferredSize().height);
                counts.setBounds(left, top + tile, live, 0);
            } else {
                rpm.setBounds(left, top, live, tile);
                load.setBounds(left, top + tile + px(SMALL), live, load.getPreferredSize().height);
                int countsTop = load.getY() + load.getHeight() + px(SMALL);
                counts.setBounds(left, countsTop, live, Math.max(0, bottom - countsTop));
            }
            int cardsLeft = left + live + gap;
            int cardsWidth = Math.max(0, width - live - targetWidth - 2 * gap);
            int cards = Math.min(height, cylinders.getPreferredSize().height);
            cylinders.setBounds(cardsLeft, top + (height - cards) / 2, cardsWidth, cards);
        }
    }
}
