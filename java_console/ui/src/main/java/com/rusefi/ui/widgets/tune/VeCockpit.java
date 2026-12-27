package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.util.List;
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
        counts.setFixedToolTip(VeLiveWindow.html(COUNTS_TIP));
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
        rpm.show(Double.isFinite(rpmValue) ? VeLimits.number(Math.rint(rpmValue)) : NO_VALUE, "");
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

    /** The cell's own status in a few words, with its level, for the target box. */
    static final class CellStatus {
        static final CellStatus NONE = new CellStatus("", null);
        final String text;
        @Nullable
        final VeStatus.Level level;

        CellStatus(String text, @Nullable VeStatus.Level level) {
            this.text = text;
            this.level = level;
        }
    }

    static final String DONE = "Done - move on";
    static final String COLLECTING = "Collecting";
    static final String NO_DATA = "No data yet";
    static final String LIMIT = "Limit reached - move on";
    static final String HELD = "Held";
    /**
     * A leaner write the ECU's trim holds back where the ECU gives the trim back by itself ([tag:ve_trim_floor]):
     * riding on elsewhere is all there is to do. Filled with the trim as {@link VeTableCells#amount} gives it.
     */
    static final String HELD_BY_TRIM = "Trim %s %% holds it - move on";
    /**
     * ... where the ECU does not give it back: only Move trims with the engine stopped frees it. Never on another load
     * than the VE ([tag:ve_trim_other_load]), where Move trims refuses.
     */
    static final String HELD_BY_TRIM_STUCK = "Trim %s %% holds it - Move trims";
    /** A leaner write the tune's temperature corrections alone hold back. */
    static final String HELD_BY_CORRECTION = "Held by correction - move on";
    /** A leaner write that waits for the ECU's trims to be read: fuel is only added meanwhile. */
    static final String TRIMS_UNREAD = "Trims not read - fuel only added";
    /** A leaner write the ECU's trims never let go: they do not match the table's cells. */
    static final String TRIMS_MISMATCH = "Trims do not fit - fuel only added";
    static final String LOCKED = "Locked";
    /** A cell live tuning changes at its next write: it adds fuel, or its change rounds to nothing yet. */
    static final String MORE_NEXT = "More fuel next";
    static final String LESS_NEXT = "Less fuel next";
    /** A cell live tuning takes fuel out of, while its data still comes in. */
    static final String LESS_SOON = "Less fuel soon";
    /**
     * ... with all of its data there: the removal goes out once the point holds still, or once the engine is away from
     * the cell and every cell next to it. No "move on": running in the next cell keeps it waiting.
     */
    static final String LESS_DUE = "Less fuel due";
    /** A cell Apply changes. */
    static final String CHANGING_WITH_APPLY = "Changing with Apply";
    /** [tag:ve_after_stop] After Stop: a cell the next Start changes. */
    static final String CHANGING_WITH_START = "Start would change it";
    /** A cell that wants less fuel where live tuning takes no more fuel out of its table. */
    static final String NO_FUEL_OUT_STATUS = "No fuel taken out - move on";

    /**
     * The words of {@link VeTableCells#sentence}, shortened: "Done - move on", "Collecting", "More fuel next",
     * "Limit reached - move on", "Held", "Trim -8 % holds it - move on", "Held by correction - move on",
     * "Trims not read - fuel only added", "No fuel taken out - move on", "Locked", "No data yet". The table's tooltip keeps the
     * sentence.
     */
    static CellStatus cellStatus(VeTableCells.Source source, int table, int row, int col) {
        VeCellProposal cell = source.proposal(table, row, col);
        boolean session = !Double.isNaN(source.sinceStart(table, row, col));
        if (cell.trimHold == VeCellProposal.TrimHold.UNREAD) {
            return new CellStatus(TRIMS_UNREAD, VeStatus.Level.ACTION);
        }
        if (cell.trimHold == VeCellProposal.TrimHold.MISMATCH) {
            return new CellStatus(TRIMS_MISMATCH, VeStatus.Level.ACTION);
        }
        switch (cell.status) {
            case WITHIN_DEADBAND:
                return new CellStatus(DONE, VeStatus.Level.WORKING);
            case LOW_DATA:
                return new CellStatus(COLLECTING, VeStatus.Level.WAITING);
            case SESSION_LIMIT:
                // [tag:ve_session_limit_step]
                return lastStep(cell) ? changing(source, table, row, col, cell, session)
                    : new CellStatus(SESSION_LIMIT_STATUS, VeStatus.Level.ACTION);
            case LIMITED:
                if (cell.trimHold == VeCellProposal.TrimHold.HELD) {
                    return new CellStatus(cell.heldByTrim() ? heldByTrim(cell) : HELD_BY_CORRECTION,
                        VeStatus.Level.ACTION);
                }
                if (!(Math.abs(cell.offeredPercent) >= 0.05)) {
                    return new CellStatus(LIMIT, VeStatus.Level.ACTION);
                }
                return changing(source, table, row, col, cell, session);
            case UPDATED:
                return changing(source, table, row, col, cell, session);
            case REVERSION_HELD:
                return new CellStatus(HELD, VeStatus.Level.IDLE);
            case LOCKED:
                return new CellStatus(LOCKED, VeStatus.Level.IDLE);
            default:
                return new CellStatus(NO_DATA, VeStatus.Level.IDLE);
        }
    }

    /** {@link #HELD_BY_TRIM} or {@link #HELD_BY_TRIM_STUCK} with the cell's trim, such as "Trim -8 % holds it". */
    static String heldByTrim(VeCellProposal cell) {
        // [tag:ve_keep_armed_learns_no_trims] A trim the ECU gives back after Stop needs no Move trims either.
        // [tag:ve_trim_other_load] Nor one on another load than the VE: Move trims refuses a VE override.
        return String.format(Locale.ROOT, cell.trimLearns || cell.trimBackAfterStop || cell.trimOnOtherLoad
                ? HELD_BY_TRIM : HELD_BY_TRIM_STUCK,
            "-" + VeTableCells.amount(-cell.holdingTrim * 100));
    }

    /**
     * In a live session fuel is added at the next write; fuel comes out later: once the point itself holds still,
     * which a wandering idle may not give, or once the engine is away from the cell and the cells next to it. The words
     * say which way the fuel goes, "soon" while the data comes in and "due" once it is there. No number: the box's line
     * says the change the cell wants ({@link #detail}), the tooltip what the next update or Apply writes.
     */
    private static CellStatus changing(VeTableCells.Source source, int table, int row, int col, VeCellProposal cell,
                                       boolean session) {
        if (VeTableCells.removalRefused(source, table, cell)) {
            // [tag:ve_fill_mark] The session refuses the removal: nothing changes here.
            return new CellStatus(NO_FUEL_OUT_STATUS, VeStatus.Level.ACTION);
        }
        // [tag:ve_after_stop] After Stop nothing is sent: what Start would do is named as that.
        return new CellStatus(!session ? CHANGING_WITH_APPLY : !source.live() ? CHANGING_WITH_START
            : direction(cell, source.dueShare(table, row, col)), VeStatus.Level.WAITING);
    }

    /** @param dueShare {@link VeTableCells.Source#dueShare} */
    private static String direction(VeCellProposal cell, double dueShare) {
        if (cell.offeredPercent < 0) {
            return dueShare >= 1 ? LESS_DUE : LESS_SOON;
        }
        // A step that rounds to nothing on the table's grid yet: the direction the data asks for.
        return cell.newVe == cell.oldVe && cell.wantedPercent < 0 ? LESS_NEXT : MORE_NEXT;
    }

    /**
     * The cell box's line under the cell ([tag:ve_fill_mark]): for a cell toward which a change builds what it wants
     * and how much of its data is there, "Wants -1.2 % · data 60 %", or "Collecting · data 60 %" with too little data
     * to say; where no change builds why not ({@link #INSIDE_BAND}, {@link #CHECKING}, {@link #NO_FUEL_OUT}); for a
     * just changed cell whose readings since read outside its band what they measure ({@link #MEASURED}); for a done
     * cell the average it is judged by and its band, "Average 4.4 % rich · band ± 5 %" ({@link #average}). In the
     * AFR error view the error's AFR difference at the cell's target follows in brackets, "(+0.29 AFR)": the per cent
     * is the value in the box. With nothing else to say, a touched cell's sentence ({@link VeTableCells#changedText}).
     * Parts are joined by {@link #PARTS}; empty when there is nothing to say. Display only.
     */
    static String detail(VeTableCells.Source source, int table, int row, int col, VeTableCells.View view) {
        VeCellProposal cell = source.proposal(table, row, col);
        VeAutotune tune = source.tune(table);
        List<String> parts = new java.util.ArrayList<>();
        if (cell.status == VeCellProposal.Status.SESSION_LIMIT && !lastStep(cell)) {
            // [tag:ve_session_limit_step] Nothing more this session: the line says so, and what to do.
            return VeTableCells.sessionLimitLine(source, table, row, col, cell);
        }
        String lug = tune.lugCellLine(row, col);
        if (lug != null) {
            // [tag:ve_lug_filter] The cell gets no reading at this setting: the line names the setting.
            return lug;
        }
        double error = VeTableCells.error(tune, row, col, cell);
        String progress = cell.status == VeCellProposal.Status.WITHIN_DEADBAND
            ? average(error, tune.doneWithin(row, error / 100, source.limits()))
            : progress(source, table, row, col, cell);
        if (!progress.isEmpty()) {
            parts.add(progress);
        }
        if ((view == VeTableCells.View.ERROR || view == VeTableCells.View.TODO) && !Double.isNaN(error)) {
            double target = tune.targetAt(row, col);
            // [tag:ve_range_edge] "<" or ">" where the number rests on an edge of what a reading measures.
            String afr = VeTableCells.afrText(error, target > 0 ? target : tune.desired,
                VeTableCells.errorEdge(tune, row, col, cell));
            if (!afr.isEmpty()) {
                parts.add(afr);
            }
        }
        if (parts.isEmpty()) {
            // [tag:ve_cell_marks] Never behind the cell's own words.
            return VeTableCells.changedText(source, table, row, col);
        }
        return String.join(PARTS, parts);
    }

    /** Between the parts of the cell box's line; the box leaves out a bracket after the last one first. */
    static final String PARTS = " · ";
    /** A cell that reads inside its leave-alone band. */
    static final String INSIDE_BAND = "Inside the band · no change";
    /** A cell just changed whose data since the change is being checked. */
    static final String CHECKING = "Changed · checking";
    /** A cell that wants less fuel where live tuning takes no more fuel out of the table. */
    static final String NO_FUEL_OUT = "No more fuel taken out";
    /**
     * [tag:ve_done_measured] A cell just changed whose readings since the change can be judged and read outside its
     * band, while the data it kept says it is right, or asks for fuel out that waits for them
     * ([tag:ve_removal_waits_for_since_write]): what they measure, then what comes next.
     */
    static final String MEASURED = "Measured ";
    /** {@link #MEASURED} with the error the readings since the change measure. */
    static final String MEASURED_FORMAT = MEASURED + "%+.1f %%";
    /** After {@link #MEASURED_FORMAT}: the next change waits for more data. */
    static final String MORE_DATA_FIRST = "more data first";

    /** Before the average a done cell is judged by; a narrow box leaves it out first. */
    static final String AVERAGE = "Average ";
    /** After {@link #AVERAGE}: an error that would read 0.0 %. */
    static final String ON_TARGET = "on target";
    /** The leave-alone band the cell is judged by, after the average. */
    static final String BAND = "band ± ";

    /**
     * What "Done - move on" judges, which the live reading beside it need not show: the cell's own error and the band
     * that holds for it, "Average 4.4 % rich · band ± 5 %".
     * @param error {@link VeTableCells#error(VeAutotune, int, int, VeCellProposal)}, + for lean
     * @param within the band as a fraction
     */
    private static String average(double error, double within) {
        if (Double.isNaN(error)) {
            return "";
        }
        return AVERAGE + (Math.abs(error) < 0.05 ? ON_TARGET
            : String.format(Locale.ROOT, "%.1f %% %s", Math.abs(error), error < 0 ? "rich" : "lean"))
            + PARTS + BAND + VeLimits.number(within * 100) + " %";
    }

    /** The build-up part of the cell box's line ({@link VeTableCells#buildUp}), else empty. */
    private static String progress(VeTableCells.Source source, int table, int row, int col, VeCellProposal cell) {
        switch (VeTableCells.buildUp(source, table, row, col, cell)) {
            case COLLECTING:
                return String.format(Locale.ROOT, "Collecting · data %d %%",
                    VeTableCells.dataPercent(source, table, row, col, cell));
            case BUILDING:
                // [tag:ve_session_limit_step] The last step of a session: the change it makes, as the sentence says.
                return String.format(Locale.ROOT, "Wants %+.1f %% · data %d %%",
                    lastStep(cell) ? cell.offeredPercent : VeTableCells.wants(source, table, row, cell),
                    VeTableCells.dataPercent(source, table, row, col, cell));
            case INSIDE:
                return INSIDE_BAND;
            case CHECKING:
                return CHECKING;
            case MEASURED:
                return String.format(Locale.ROOT, MEASURED_FORMAT, source.tune(table).measuredSinceWritePercent(row,
                    col, cell.trim)) + PARTS + MORE_DATA_FIRST;
            case NO_FUEL_OUT:
                return NO_FUEL_OUT;
            default:
                return "";
        }
    }

    /**
     * The cell counts as changing: the next update or Apply changes its fuel. The cockpit's count also leaves out a
     * removal the session refuses ({@link VeTableCells#removalRefused}).
     */
    static boolean changes(VeCellProposal cell) {
        return !cell.waitsForTrims() && (cell.status == VeCellProposal.Status.UPDATED
            || cell.status == VeCellProposal.Status.LIMITED && Math.abs(cell.offeredPercent) >= 0.05
            || lastStep(cell));
    }

    /**
     * [tag:ve_session_limit_step] The step that takes the cell to its session limit has not landed yet: it shows as a
     * coming change (status, line, mark and count) until it has.
     */
    static boolean lastStep(VeCellProposal cell) {
        return cell.status == VeCellProposal.Status.SESSION_LIMIT && !cell.waitsForTrims()
            && Math.abs(cell.newVe - cell.oldVe) > 1e-9;
    }

    /** [tag:ve_session_limit_step] A cell at its session limit, with nothing more to send this session. */
    static final String SESSION_LIMIT_STATUS = "Session limit - move on";

    /**
     * The cell target of one shown table, from its steadied point ({@link VeSteadyAim}), its look and its status.
     */
    static VeCellTarget.Target targetOf(VeCellGrid grid, VeTableCells.Source source, String name) {
        return targetOf(grid, source, name, null);
    }

    /**
     * @param notRunning [tag:ve_engine_stopped] the engine does not run ({@link VeCellAim#notRunning}): the box says so
     *                   where the aim line is, with no cell and no distances; null while it runs
     */
    static VeCellTarget.Target targetOf(VeCellGrid grid, VeTableCells.Source source, String name,
                                        @Nullable VeCellAim notRunning) {
        if (notRunning != null) {
            return new VeCellTarget.Target(name, notRunning, "", null, "", null);
        }
        VeCellAim aim = grid.steadyAim();
        if (!aim.hasPoint()) {
            return new VeCellTarget.Target(name, aim, "", null, "", null);
        }
        int row = aim.row();
        int col = aim.column();
        String value = grid.boxText(row, col);
        CellStatus status = cellStatus(source, grid.index, row, col);
        // A blank AFR error has too little data to say: never "0", which would read as on target. A cell with no
        // change is blank in the Change % view, in the table and here alike.
        String shown = !value.isEmpty() ? value
            : grid.view() == VeTableCells.View.ERROR || grid.view() == VeTableCells.View.TODO ? "-"
            : grid.view() == VeTableCells.View.CHANGE ? "" : "0";
        return new VeCellTarget.Target(name, aim, shown, grid.boxColour(row, col), status.text,
            status.level, detail(source, grid.index, row, col, grid.view())).withDrawn(grid.steadyDrawn());
    }

    /** The targets of the tables shown; names only when the tune has more than one table. */
    static List<VeCellTarget.Target> targets(List<VeCellGrid> shown, @Nullable VeTableCells cells) {
        return targets(shown, cells, null);
    }

    /** @param notRunning [tag:ve_engine_stopped] see {@link #targetOf(VeCellGrid, VeTableCells.Source, String, VeCellAim)} */
    static List<VeCellTarget.Target> targets(List<VeCellGrid> shown, @Nullable VeTableCells cells,
                                             @Nullable VeCellAim notRunning) {
        return targets(shown, cells, notRunning, "");
    }

    /** @param burnNow [tag:ve_burn] what the first box's band asks for while the engine is stopped; empty for nothing */
    static List<VeCellTarget.Target> targets(List<VeCellGrid> shown, @Nullable VeTableCells cells,
                                             @Nullable VeCellAim notRunning, String burnNow) {
        return targets(shown, shown, cells, notRunning, burnNow, null);
    }

    /**
     * @param all       every VE table of the tune, shown or not
     * @param cylinders [tag:ve_both_done] what the pane knows of the cylinders, so that a done cell's band speaks for
     *                  both; null for each cell's own words
     */
    static List<VeCellTarget.Target> targets(List<VeCellGrid> shown, List<VeCellGrid> all, @Nullable VeTableCells cells,
                                             @Nullable VeCellAim notRunning, String burnNow,
                                             @Nullable VeBothCells.Cylinders cylinders) {
        List<VeCellTarget.Target> targets = new java.util.ArrayList<>();
        if (cells == null) {
            return targets;
        }
        for (VeCellGrid grid : shown) {
            if (notRunning != null && targets.isEmpty() && !burnNow.isEmpty()) {
                targets.add(new VeCellTarget.Target(cells.tables.length > 1 ? grid.name : "", notRunning, "", null,
                    burnNow, VeStatus.Level.ACTION));
                continue;
            }
            targets.add(forBoth(targetOf(grid, cells.source(), cells.tables.length > 1 ? grid.name : "", notRunning),
                grid, shown, all, cells.source(), cylinders));
        }
        return targets;
    }

    /** [tag:ve_both_done] A done cell's band for both cylinders; any other target, and on an exception, as given. */
    private static VeCellTarget.Target forBoth(VeCellTarget.Target own, VeCellGrid grid, List<VeCellGrid> shown,
                                               List<VeCellGrid> all, VeTableCells.Source source,
                                               @Nullable VeBothCells.Cylinders cylinders) {
        if (cylinders == null || all.size() != 2 || !own.aim.hasPoint() || !DONE.equals(own.status)) {
            return own;
        }
        try {
            VeCellGrid other = all.get(0) == grid ? all.get(1) : all.get(0);
            return own.forBoth(VeBothCells.words(source, grid.name, grid.index, own.aim.row(), other.name, other.index,
                other.steadyAim(), shown.contains(other), cylinders), other.name);
        } catch (RuntimeException e) {
            // Display only: the cell's own words stay.
            return own;
        }
    }
}
