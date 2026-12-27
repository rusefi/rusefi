package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.util.Locale;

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
    static final int NARROWEST = 280;
    /** The pane is wide from this width at 100 %: the cockpit is a column at the right, else a strip above the table. */
    static final int WIDE_FROM = 1100;
    /**
     * [tag:ve_sentence_lines] In a font wider than the console's on Windows, the narrowest pane at 100 % whose strip, or
     * cards at full width, keep the lines every problem needs; in a narrower pane the table needs that height more.
     */
    static final int STRIP_WHOLE_FROM = 700;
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

    final VeStatusStrip cylinders;
    final VeCellTarget target = new VeCellTarget();
    /** Room for five digits: some engines rev past 9 999 rpm. */
    final Tile rpm = new Tile("RPM", "88888");
    final Tile load = new Tile("Load", "888.8");
    /** Done, changing and collecting cells of the table(s) shown, and those with no data yet. */
    final JLabel countsText = new JLabel();
    final VeMessageArea counts = new VeMessageArea(1, 3, countsText);
    /** Separates the counts; never left at the end or the start of a wrapped line. */
    static final String SEPARATOR = "\u00b7";
    /** The largest count the line keeps room for: the cells of a 24 x 16 table. */
    private static final int MOST_CELLS = 384;
    private boolean wide = true;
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
        counts.setTextStyle(Font.PLAIN, 0.92f);
        counts.setSeparator(SEPARATOR);
        // [tag:ve_fixed_status_height] The height comes from this text, never from the numbers shown.
        counts.setKeepsHeight(true);
        counts.setReserveText(countsText(new int[]{MOST_CELLS, MOST_CELLS, MOST_CELLS}, MOST_CELLS));
        counts.setFixedToolTip(VeMessageArea.tooltipHtml(COUNTS_TIP));
        rpm.getAccessibleContext().setAccessibleName("RPM");
        load.getAccessibleContext().setAccessibleName("Load");
        getAccessibleContext().setAccessibleName("Live numbers");
        style();
        showCounts(null, 0);
    }

    static final String COUNTS_TIP = "Cells of the table shown, both tables in the Both view: done (within the target), "
        + "changing (the next update or Apply changes them) and collecting (not enough steady data yet, or just "
        + "changed and being measured again). No data yet: cells with no steady reading that riding can still fill.";

    @Override
    public void updateUI() {
        super.updateUI();
        if (target != null) {
            style();
        }
    }

    private static int px(float size) {
        return Math.round(size * VeCellTarget.unit());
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
            tile.fonts(wide ? LIVE_SCALE : LIVE_SCALE_STRIP);
        }
        // Secondary text, but in the text colour: the muted one reads too faintly on the dark theme's card.
        counts.setOwnForeground(TuningStyle.text());
        // The cell's value stays below the cylinders' AFR, the number that matters most.
        Font base = UIManager.getFont("Label.font");
        float size = base != null ? base.getSize2D() : new JLabel().getFont().getSize2D();
        target.setLargestValueSize(size * (wide ? VeStatusStrip.READING_SCALE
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
     * ({@link #setRoom}), or wider when two targets side by side need it.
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
        return paneWidth >= px(WIDE_FROM);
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

    /**
     * @param cells done, changing and collecting cells; null without tables
     * @param noData [tag:ve_cell_need] cells with no data yet that riding can fill
     */
    void showCounts(@Nullable int[] cells, int noData) {
        String text = cells == null ? "" : countsText(cells, noData);
        if (!text.equals(countsText.getText())) {
            countsText.setText(text);
        }
    }

    /** A count keeps its number on its line; a line breaks only between two counts. */
    static String countsText(int[] cells, int noData) {
        return String.format(Locale.ROOT, "Done\u00a0%d %s Changing\u00a0%d %s ", cells[0], SEPARATOR, cells[1],
            SEPARATOR) + lastCounts(cells[2], noData);
    }

    /** The second line of the counts, the longer one, where they take two. */
    private static String lastCounts(int collecting, int noData) {
        return String.format(Locale.ROOT, "Collecting\u00a0%d %s No\u00a0data\u00a0yet\u00a0%d", collecting, SEPARATOR,
            noData);
    }

    String countsForUnitTest() {
        return countsText.getText();
    }

    /** One live number: a small caption, the value large and right aligned in a fixed width, and its unit. */
    static final class Tile extends JPanel {
        final JLabel caption;
        final JLabel value = new JLabel(NO_VALUE, SwingConstants.TRAILING);
        final JLabel unit = new JLabel();
        /** The widest value it keeps room for, so the digits do not move. */
        private final String widest;
        /** Caption left of the value; above it when false. */
        boolean inline = true;

        Tile(String caption, String widest) {
            super(null);
            this.caption = new JLabel(caption);
            this.widest = widest;
            add(this.caption);
            add(value);
            add(unit);
        }

        void fonts(float scale) {
            Font base = UIManager.getFont("Label.font");
            if (base == null) {
                base = new JLabel().getFont();
            }
            caption.setFont(base.deriveFont(Font.PLAIN, base.getSize2D() * 0.92f));
            value.setFont(base.deriveFont(Font.BOLD, base.getSize2D() * scale));
            unit.setFont(base.deriveFont(Font.PLAIN, base.getSize2D()));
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

        @Override
        public Dimension getPreferredSize() {
            Insets insets = getInsets();
            FontMetrics big = value.getFontMetrics(value.getFont());
            Dimension label = caption.getPreferredSize();
            int numbers = valueWidth() + Math.max(unitWidth(), unit.getFontMetrics(unit.getFont()).stringWidth("kPa")
                + px(SMALL));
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
                Math.min(valueWidth() + px(2), Math.max(0, unitLeft - insets.left)), big.getHeight());
            unit.setBounds(unitLeft + px(SMALL), baseline - small.getAscent(), Math.max(0, right - unitLeft - px(SMALL)),
                small.getHeight());
            if (inline) {
                caption.setBounds(insets.left, baseline - caption.getFontMetrics(caption.getFont()).getAscent(),
                    label.width, label.height);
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
            int width = Math.max(px(NARROWEST), Math.min(px(WIDTH), room));
            if (target.targets().size() > 1) {
                Insets insets = getInsets();
                width = Math.max(width, target.getMinimumSize().width + insets.left + insets.right);
            }
            return width;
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
            return Math.max(metrics.stringWidth(lastCounts(MOST_CELLS, MOST_CELLS)),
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

        /** [tag:ve_sentence_lines] Tells the cards how wide each arrangement makes them. */
        void measureCards() {
            int column = columnWidth() - columnInsets.left - columnInsets.right;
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
