package com.rusefi.ui.widgets.tune;

import com.formdev.flatlaf.util.UIScale;

import javax.swing.Icon;
import javax.swing.UIManager;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.GeneralPath;

/**
 * The shapes of {@link VeTableCells.Mark}: each mark has its own shape and place, so a cell reads without colour, in a
 * printout too. A cell has one status, so it carries at most one shape, plus the done badge and the frames of a change.
 * Nothing ever covers the value: the frames stay within {@link #edge} of the cell's sides, where the value never goes,
 * and the shape and the badge take only the room the value leaves (the table keeps a band above the digits for them,
 * {@link #band}). All sizes follow the table's unit: the console's scale, or its font at 150 %.
 * <ul>
 * <li>done: a filled badge in the top right corner in {@code Console.VeAutotune.done}, with a tick and an edge in the
 * cell's text colour, so it reads at a glance on any cell colour; and a frame inside the cell in the same colour.
 * No other mark uses that corner but touched.</li>
 * <li>touched ([tag:ve_cell_marks]): the same corner as a hollow triangle, its outline in the cell's text colour: VE
 * Autotune wrote the cell and it still holds that value. Shape alone tells it from done, in grey too; on a cell
 * that is both, the done badge shows.</li>
 * <li>limited: a triangle in the top left corner pointing the way the cell wants to go, up for more fuel</li>
 * <li>session limit: the same triangle against a bar</li>
 * <li>held: two bars</li>
 * <li>locked: a padlock</li>
 * <li>changed since Start: a thin dotted frame inside the cell</li>
 * <li>just written: a solid frame twice as wide that fades out</li>
 * <li>collecting toward a change ([tag:ve_fill_mark]): an outline circle in the top left corner, where a status shape
 * would be, empty while it has less than a quarter of the data the change needs, that fills clockwise from twelve
 * o'clock with that share, full when it is due</li>
 * </ul>
 * The frames of a change go over the done frame: a done cell that changed shows the dots on it, one just written the
 * solid frame, fading back to the done colour.
 * Shapes other than the badge are drawn in the cell's text colour, which contrasts with any cell colour.
 */
final class VeCellMarks {
    /** The grid the shapes are drawn on, scaled to their size. */
    static final int SIZE = 8;
    /** The smallest shape the table keeps room for at 100 %: the rows leave this much above the digits. */
    static final int MIN_SHAPE = 6;
    /** Space between a shape and the cell's edge, and between a mark and the value, at 100 %. */
    static final int INSET = 1;
    static final int GAP = 1;
    /** Shapes and the badge grow with the cell up to these shares of its height. */
    static final double SHAPE_SHARE = 0.42;
    static final double BADGE_SHARE = 0.6;
    /** The smallest badge or shape that is still painted; with less room the cell's tooltip still names its mark. */
    static final int LEAST_PAINTED = 3;
    /**
     * Line widths at 100 %: changed one dotted line, done and just written two solid ones; the widest frame decides
     * the room the value keeps from the cell's sides.
     */
    static final int CHANGED_LINE = 1;
    static final int DONE_LINE = 2;
    static final int WRITTEN_LINE = 2;
    static final int WRITTEN_WIDTH = Math.max(DONE_LINE, WRITTEN_LINE);
    /** The badge's slanted edge at 100 %, at least. */
    static final float EDGE_LINE = 1f;
    /** The legend's icon side at 100 %. */
    static final int ICON = 12;

    private static final VeTableCells.Mark[] MARKS = VeTableCells.Mark.values();
    private static final Stroke CHECK = new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
    private static final Stroke ARC = new BasicStroke(1.2f);
    private static final Shape UP = triangle(0, 0, SIZE, false);
    private static final Shape DOWN = triangle(0, 0, SIZE, true);
    private static final Shape SESSION_UP = triangle(0, 2, SIZE - 2, false);
    private static final Shape SESSION_DOWN = triangle(0, 0, SIZE - 2, true);
    /** Line strokes by quarter pixels, made once: painting allocates none. */
    private static final Stroke[] BUTT = new Stroke[96];
    private static final Stroke[] ROUND = new Stroke[96];
    /** The badge's corner, reused: painting happens on the event thread only. */
    private static final int[] CORNER_X = new int[3];
    private static final int[] CORNER_Y = new int[3];
    private static final Polygon CORNER = new Polygon();

    static Color done() {
        return VeCellPalette.done();
    }

    static void paint(Graphics2D g, VeTableCells.Table table, int row, int col, boolean changed, double written,
                      int width, int height, Ink ink, Color text, Color background, float unit) {
        paint(g, table.marks[row][col], table.fill[row][col], table.builds[row][col], table.leaner[row][col],
            changed, written, width, height, ink, text, background, unit);
    }

    private static boolean has(int marks, VeTableCells.Mark mark) {
        return (marks & (1 << mark.ordinal())) != 0;
    }

    private VeCellMarks() {
    }

    /** A size at 100 % in pixels of this unit, at least one. */
    static int px(float unit, double size) {
        return Math.max(1, (int) Math.round(size * unit));
    }

    /** The room on every side of a cell that only frames use: the value stays inside it. */
    static int edge(float unit) {
        return px(unit, WRITTEN_WIDTH) + px(unit, GAP);
    }

    /** The band above the digits that keeps the smallest shape clear of them. */
    static int band(float unit) {
        return px(unit, INSET) + px(unit, MIN_SHAPE) + px(unit, GAP);
    }

    /** A stroke of this width, made once. */
    static Stroke stroke(float width, boolean round) {
        int index = Math.max(1, Math.min(BUTT.length - 1, Math.round(width * 4)));
        Stroke[] cache = round ? ROUND : BUTT;
        Stroke stroke = cache[index];
        if (stroke == null) {
            stroke = round ? new BasicStroke(index / 4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                : new BasicStroke(index / 4f);
            cache[index] = stroke;
        }
        return stroke;
    }

    /** Where the cell's value is drawn, so that the marks keep out of it; set again for every cell. */
    static final class Ink {
        /** Left and right edge of the value's text, from the cell's left edge; the cell's width without text. */
        int left;
        int right;
        /** Top of the digits, from the cell's top edge; the cell's height without text. */
        int top;

        Ink() {
        }

        Ink(int left, int top, int right) {
            set(left, top, right);
        }

        Ink set(int left, int top, int right) {
            this.left = left;
            this.top = top;
            this.right = right;
            return this;
        }
    }

    /**
     * The done badge's side: as large as the room right of and above the value allows (its slanted edge passes the
     * value's top right corner with a gap), up to {@link #BADGE_SHARE} of the height.
     */
    static int badge(int width, int height, Ink ink, float unit) {
        int most = (int) Math.round(height * BADGE_SHARE);
        int room = width - ink.right + ink.top - 2 * px(unit, GAP);
        return Math.max(0, Math.min(Math.min(width, height), Math.min(most, room)));
    }

    /**
     * A shape's side: as large as the room left of or above the value allows, up to {@link #SHAPE_SHARE} of the
     * height, never less than {@link #MIN_SHAPE} where the room has it.
     */
    static int shape(int width, int height, Ink ink, float unit) {
        int inset = px(unit, INSET);
        int most = Math.max(px(unit, MIN_SHAPE), (int) Math.round(height * SHAPE_SHARE));
        int room = Math.max(ink.left, ink.top) - inset - px(unit, GAP);
        return Math.max(0, Math.min(Math.min(width, height) - 2 * inset, Math.min(most, room)));
    }

    /**
     * Paints the cell's marks into a cell of this size at 0, 0, all inside it and clear of the value: the frames of a
     * change, the done badge in the top right corner, the status shape in the top left one.
     * @param changed the cell's fuel changed since Start
     * @param written how strongly a fresh write still shows, 1 right after it, 0 once faded
     * @param unit the table's unit: lines and the smallest sizes follow it
     */
    static void paint(Graphics2D g, int marks, double fill, boolean builds, boolean leaner,
                      boolean changed, double written,
                      int width, int height, Ink ink, Color text, Color background, float unit) {
        builds |= fill > 0;
        if (marks == 0 && written <= 0 && !changed && !builds) {
            return;
        }
        Object antialias = g.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
        Stroke stroke = g.getStroke();
        Shape clip = g.getClip();
        // Every mark stays inside its own cell.
        g.clipRect(0, 0, width, height);
        boolean done = has(marks, VeTableCells.Mark.DONE);
        boolean touched = !done && has(marks, VeTableCells.Mark.TOUCHED);
        if (done) {
            // A done cell is framed in the badge's colour, so finished cells stand out from across the room. The
            // frames of a change go over it, so a done cell still shows that it changed or was just written.
            g.setColor(VeCellPalette.done());
            frame(g, 0, px(unit, DONE_LINE), width, height);
        }
        if (changed) {
            // Dotted, so it differs from the solid frame of a write by its pattern, also in grey or in print. Over a
            // done frame at full strength, so the dots stand off its colour.
            g.setColor(faded(text, done ? 255 : HALF));
            dotted(g, px(unit, CHANGED_LINE), width, height);
        }
        if (written > 0) {
            // Over the dots and the done frame: fresh, it hides them; fading, it gives them back.
            g.setColor(faded(text, (int) Math.round(255 * written)));
            frame(g, 0, px(unit, WRITTEN_LINE), width, height);
        }
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int badge = done || touched ? badge(width, height, ink, unit) : 0;
        if (badge >= px(unit, LEAST_PAINTED)) {
            if (done) {
                paintBadge(g, width - badge, 0, badge, text, unit);
            } else {
                paintTouched(g, width - badge, 0, badge, text, unit);
            }
        }
        for (VeTableCells.Mark mark : MARKS) {
            if (mark == VeTableCells.Mark.DONE || mark == VeTableCells.Mark.TOUCHED || mark == VeTableCells.Mark.WRITTEN
                    || !has(marks, mark)) {
                continue;
            }
            int inset = px(unit, INSET);
            int side = shape(width, height, ink, unit);
            if (badge > 0) {
                // Clear of the badge too.
                side = Math.min(side, width - badge - inset - px(unit, GAP));
            }
            if (side >= px(unit, LEAST_PAINTED)) {
                // The shape sits on its own patch of the cell's colour, so a frame's corner does not run into it.
                g.setColor(background);
                g.fillRect(0, 0, inset + side + px(unit, GAP), inset + side + px(unit, GAP));
                g.setColor(text);
                paint(g, mark, leaner, inset, inset, side);
            }
        }
        if (builds && (marks & ~CORNER_MARKS) == 0) {
            // [tag:ve_fill_mark] Only a cell without a status shape and not done collects toward a change; under a
            // quarter of its data the outline shows empty.
            int inset = px(unit, INSET);
            int side = shape(width, height, ink, unit);
            if (side >= px(unit, LEAST_PAINTED)) {
                g.setColor(background);
                g.fillRect(0, 0, inset + side + px(unit, GAP), inset + side + px(unit, GAP));
                paintFill(g, fill, inset, inset, side, text, unit);
            }
        }
        g.setStroke(stroke);
        g.setClip(clip);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, antialias);
    }

    /**
     * [tag:ve_result_card] Takes the squares {@link #paint} gives this cell's badge and its shape or fill circle out of
     * an area in the cell's own pixels.
     */
    static void cutOut(Area area, int marks, boolean builds, int width, int height, Ink ink,
                       float unit) {
        if ((marks & CORNER_MARKS) != 0) {
            int badge = badge(width, height, ink, unit);
            if (badge >= px(unit, LEAST_PAINTED)) {
                area.subtract(new Area(new Rectangle(width - badge, 0, badge, badge)));
            }
        }
        int shapes = marks & ~CORNER_MARKS & ~(1 << VeTableCells.Mark.WRITTEN.ordinal());
        if (shapes != 0 || builds) {
            int side = shape(width, height, ink, unit);
            if (side >= px(unit, LEAST_PAINTED)) {
                int patch = px(unit, INSET) + side + px(unit, GAP);
                area.subtract(new Area(new Rectangle(0, 0, patch, patch)));
            }
        }
    }

    /** The hatch's distance between two lines at 100 %, across the cell. */
    static final int HATCH_STEP = 6;

    /**
     * [tag:ve_cell_need] Slanted lines over a cell of this size at 0, 0, half strong in the cell's text colour: it
     * cannot be tuned now. Painted before the marks, whose patches stay clear of it.
     */
    static void hatch(Graphics2D g, int width, int height, Color text, float unit) {
        Object antialias = g.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
        Stroke stroke = g.getStroke();
        Shape clip = g.getClip();
        g.clipRect(0, 0, width, height);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(faded(text, HALF));
        g.setStroke(stroke(unit, false));
        int step = px(unit, HATCH_STEP);
        for (int x = step / 2; x < width + height; x += step) {
            g.drawLine(x, 0, x - height, height);
        }
        g.setStroke(stroke);
        g.setClip(clip);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, antialias);
    }

    /**
     * [tag:ve_fill_mark] The fill mark in this square: a circle outline in the cell's text colour and a pie filled
     * clockwise from twelve o'clock with this share, all in the same colour, so it reads in grey and in print.
     */
    static void paintFill(Graphics2D g, double share, int x, int y, int side, Color text, float unit) {
        float line = Math.max(1f, Math.min(unit, side / 6f));
        int inner = Math.max(1, side - 1);
        g.setColor(text);
        int degrees = (int) Math.round(360 * Math.max(0, Math.min(1, share)));
        if (degrees >= 360) {
            g.fillOval(x, y, inner, inner);
        } else if (degrees > 0) {
            g.fillArc(x, y, inner, inner, 90, -degrees);
        }
        g.setStroke(stroke(line, false));
        g.drawOval(x, y, Math.max(1, inner - 1), Math.max(1, inner - 1));
    }

    /** A dotted frame of this line width at the cell's sides: dots as long as the line is wide, as far apart. */
    private static void dotted(Graphics2D g, int line, int width, int height) {
        int step = 2 * line;
        for (int x = 0; x < width; x += step) {
            int w = Math.min(line, width - x);
            g.fillRect(x, 0, w, line);
            g.fillRect(x, height - line, w, line);
        }
        for (int y = step; y < height - line; y += step) {
            int h = Math.min(line, height - line - y);
            g.fillRect(0, y, line, h);
            g.fillRect(width - line, y, line, h);
        }
    }

    /** A frame of this line width, this far inside the cell. */
    private static void frame(Graphics2D g, int offset, int line, int width, int height) {
        int w = width - 2 * offset;
        int h = height - 2 * offset;
        if (w <= 0 || h <= 0) {
            return;
        }
        g.fillRect(offset, offset, w, Math.min(line, h));
        g.fillRect(offset, offset + Math.max(0, h - line), w, Math.min(line, h));
        int sides = h - 2 * line;
        if (sides > 0) {
            g.fillRect(offset, offset + line, Math.min(line, w), sides);
            g.fillRect(offset + Math.max(0, w - line), offset + line, Math.min(line, w), sides);
        }
    }

    /** The marks of the top right corner, which a building cell's fill mark may share the cell with. */
    private static final int CORNER_MARKS = 1 << VeTableCells.Mark.DONE.ordinal()
        | 1 << VeTableCells.Mark.TOUCHED.ordinal();

    /**
     * [tag:ve_cell_marks] The touched badge: the done badge's triangle, hollow, its outline in the cell's text colour
     * as wide as the done frame, kept inside the triangle so it comes no nearer to the value than the done badge.
     */
    static void paintTouched(Graphics2D g, int x, int y, int side, Color edge, float unit) {
        Stroke stroke = g.getStroke();
        Shape clip = g.getClip();
        CORNER.reset();
        CORNER.addPoint(x, y);
        CORNER.addPoint(x + side, y);
        CORNER.addPoint(x + side, y + side);
        g.clip(CORNER);
        float line = Math.max(px(unit, DONE_LINE), side / 8f);
        g.setStroke(stroke(2 * line, false));
        g.setColor(edge);
        g.drawPolygon(CORNER);
        g.setClip(clip);
        g.setStroke(stroke);
    }

    /** The changed frame's strength on a cell that is not done. */
    static final int HALF = 150;
    /** Black and white, the cells' text colours, at every strength: made once, painting allocates none. */
    private static final Color[][] FADED = new Color[2][256];

    /** This colour at this strength; black and white come from {@link #FADED}. */
    static Color faded(Color c, int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        int rgb = c.getRGB() & 0xFFFFFF;
        int slot = rgb == 0 ? 0 : rgb == 0xFFFFFF ? 1 : -1;
        if (slot < 0) {
            return new Color(c.getRed(), c.getGreen(), c.getBlue(), a); // [tag:fixed_color] a theme's text colour faded
        }
        Color faded = FADED[slot][a];
        if (faded == null) {
            faded = new Color(c.getRed(), c.getGreen(), c.getBlue(), a); // [tag:fixed_color] text colour faded
            FADED[slot][a] = faded;
        }
        return faded;
    }

    /**
     * The done badge: the top right corner of this side filled in the done colour, its slanted edge in the cell's text
     * colour so it stands off any cell colour, and a tick in the colour that reads on the badge.
     */
    static void paintBadge(Graphics2D g, int x, int y, int side, Color edge, float unit) {
        Stroke stroke = g.getStroke();
        CORNER_X[0] = x;
        CORNER_Y[0] = y;
        CORNER_X[1] = x + side;
        CORNER_Y[1] = y;
        CORNER_X[2] = x + side;
        CORNER_Y[2] = y + side;
        Color fill = VeCellPalette.done();
        g.setColor(fill);
        g.fillPolygon(CORNER_X, CORNER_Y, 3);
        // The slanted edge in the cell's text colour, which stands off the cell and the badge alike: the badge reads
        // on a cell of its own lightness too, also in grey. Drawn twice as wide and kept inside the badge, so it never
        // comes nearer to the value than the badge itself.
        float line = Math.max(EDGE_LINE * unit, side / 12f);
        Shape clip = g.getClip();
        CORNER.reset();
        CORNER.addPoint(x, y);
        CORNER.addPoint(x + side, y);
        CORNER.addPoint(x + side, y + side);
        g.clip(CORNER);
        g.setStroke(stroke(2 * line, false));
        g.setColor(edge);
        g.drawLine(x, y, x + side, y + side);
        g.setClip(clip);
        g.setColor(CalibrationColorPalette.foreground(fill));
        g.setStroke(stroke(Math.max(1.4f, side * 0.11f), true));
        int x0 = x + (int) Math.round(side * 0.44);
        int y0 = y + (int) Math.round(side * 0.27);
        int x1 = x + (int) Math.round(side * 0.58);
        int y1 = y + (int) Math.round(side * 0.42);
        int x2 = x + (int) Math.round(side * 0.80);
        int y2 = y + (int) Math.round(side * 0.16);
        g.drawLine(x0, y0, x1, y1);
        g.drawLine(x1, y1, x2, y2);
        g.setStroke(stroke);
    }

    /** One shape with its top left corner at x, y, this many pixels wide and high. */
    static void paint(Graphics2D g, VeTableCells.Mark mark, boolean leaner, int x, int y, int side) {
        Stroke stroke = g.getStroke();
        AffineTransform transform = g.getTransform();
        g.translate(x, y);
        double scale = side / (double) SIZE;
        g.scale(scale, scale);
        draw(g, mark, leaner);
        g.setTransform(transform);
        g.setStroke(stroke);
    }

    private static void draw(Graphics2D g, VeTableCells.Mark mark, boolean leaner) {
        switch (mark) {
            case HELD:
                g.fillRect(1, 0, 2, SIZE);
                g.fillRect(SIZE - 3, 0, 2, SIZE);
                break;
            case LIMITED:
                g.fill(leaner ? DOWN : UP);
                break;
            case SESSION_LIMIT:
                g.fill(leaner ? SESSION_DOWN : SESSION_UP);
                g.fillRect(0, leaner ? SIZE - 1 : 0, SIZE, 1);
                break;
            case LOCKED:
                g.setStroke(ARC);
                g.drawArc(1, 0, SIZE - 3, SIZE - 2, 0, 180);
                g.fillRect(0, SIZE / 2, SIZE, SIZE - SIZE / 2);
                break;
            case WRITTEN:
                // The solid frame.
                frame(g, 0, 2, SIZE, SIZE);
                break;
            case DONE: {
                g.setStroke(CHECK);
                GeneralPath check = new GeneralPath();
                check.moveTo(0.5, SIZE * 0.55);
                check.lineTo(SIZE * 0.4, SIZE - 0.5);
                check.lineTo(SIZE - 0.5, 0.5);
                g.draw(check);
                break;
            }
            default:
                break;
        }
    }

    /** Pointing up for more fuel, down for less. */
    private static Polygon triangle(int x, int y, int size, boolean down) {
        int half = size / 2;
        return down ? new Polygon(new int[]{x, x + size, x + half}, new int[]{y, y, y + size - 1}, 3)
            : new Polygon(new int[]{x, x + size, x + half}, new int[]{y + size - 1, y + size - 1, y}, 3);
    }

    /**
     * The legend's picture of a mark: the done badge in its corner as in the table, the frames as in the table, the
     * other shapes in the label's text colour.
     */
    static Icon icon(VeTableCells.Mark mark) {
        return new MarkIcon(mark);
    }

    /** The legend's picture of a cell changed since Start: its thin frame. */
    static Icon changedIcon() {
        return new MarkIcon(null);
    }

    /** [tag:ve_cell_need] The legend's picture of a look of the To do view: a small cell as the table paints it. */
    static Icon icon(VeCellNeed.Look look) {
        return look == VeCellNeed.Look.DONE ? icon(VeTableCells.Mark.DONE) : new LookIcon(look);
    }

    private static final class LookIcon implements Icon {
        private final VeCellNeed.Look look;

        LookIcon(VeCellNeed.Look look) {
            this.look = look;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                Color ink = c != null ? c.getForeground() : UIManager.getColor("Label.foreground");
                ink = ink != null ? ink : Color.BLACK; // [tag:fixed_color] fallback without a theme
                int side = getIconWidth();
                g2.translate(x, y);
                if (look == VeCellNeed.Look.STILL_OFF) {
                    // Rich on the left with a minus, lean on the right with a plus, as the numbers and colours say it.
                    int half = side / 2;
                    int line = UIScale.scale(1);
                    int arm = Math.max(1, (half - 2 * line) / 2);
                    g2.setColor(VeCellPalette.leaner());
                    g2.fillRect(0, 0, half, side);
                    g2.setColor(CalibrationColorPalette.foreground(VeCellPalette.leaner()));
                    g2.fillRect(half / 2 - arm + line, side / 2, 2 * arm - line, line);
                    g2.setColor(VeCellPalette.richer());
                    g2.fillRect(half, 0, side - half, side);
                    g2.setColor(CalibrationColorPalette.foreground(VeCellPalette.richer()));
                    g2.fillRect(half + half / 2 - arm, side / 2, 2 * arm, line);
                    g2.fillRect(half + half / 2 - line, side / 2 - arm + line, line, 2 * arm);
                } else if (look == VeCellNeed.Look.RIDE_MORE) {
                    g2.setColor(VeCellPalette.dataFill());
                    g2.fillRect(0, 0, side, side);
                } else if (look == VeCellNeed.Look.CANNOT) {
                    hatch(g2, side, side, ink, UIScale.getUserScaleFactor());
                }
                g2.setColor(faded(ink, HALF)); // [tag:fixed_color] text colour, half strong
                frame(g2, 0, UIScale.scale(1), side, side);
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return UIScale.scale(ICON);
        }

        @Override
        public int getIconHeight() {
            return getIconWidth();
        }
    }

    private static final class MarkIcon implements Icon {
        /** Null for the changed frame. */
        private final VeTableCells.Mark mark;

        MarkIcon(VeTableCells.Mark mark) {
            this.mark = mark;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color ink = c != null ? c.getForeground() : UIManager.getColor("Label.foreground");
                ink = ink != null ? ink : Color.BLACK; // [tag:fixed_color] fallback without a theme
                int side = getIconWidth();
                if (mark == VeTableCells.Mark.DONE) {
                    // The cell's corner with its frame, as the table shows it.
                    g2.setColor(VeCellPalette.done());
                    g2.translate(x, y);
                    frame(g2, 0, UIScale.scale(DONE_LINE), side, side);
                    paintBadge(g2, (int) Math.round(side * 0.35), 0, side - (int) Math.round(side * 0.35), ink,
                        UIScale.getUserScaleFactor());
                } else if (mark == VeTableCells.Mark.TOUCHED) {
                    g2.translate(x, y);
                    paintTouched(g2, (int) Math.round(side * 0.35), 0, side - (int) Math.round(side * 0.35), ink,
                        UIScale.getUserScaleFactor());
                } else if (mark == null) {
                    g2.setColor(faded(ink, HALF)); // [tag:fixed_color] text colour, half strong, as in the table
                    g2.translate(x, y);
                    dotted(g2, UIScale.scale(CHANGED_LINE), side, side);
                } else if (mark == VeTableCells.Mark.WRITTEN) {
                    g2.setColor(ink);
                    g2.translate(x, y);
                    frame(g2, 0, UIScale.scale(WRITTEN_LINE), side, side);
                } else {
                    g2.setColor(ink);
                    int size = UIScale.scale(SIZE);
                    int margin = (side - size) / 2;
                    paint(g2, mark, false, x + margin, y + margin, size);
                }
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return UIScale.scale(ICON);
        }

        @Override
        public int getIconHeight() {
            return getIconWidth();
        }
    }
}
