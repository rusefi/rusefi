package com.rusefi.ui.widgets.tune;

import com.formdev.flatlaf.util.UIScale;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * The cell target box beside the table: the nearest cell's value large in the cell's colour in a band at the top of
 * the box (at its left in a low, wide box), and beside it the cell itself on a neutral ground with a crosshair where
 * the averaged point runs inside that cell (right is higher RPM, up is higher load, as in the table; it glides, and
 * slides to a neighbouring cell, {@link VeCalmAim}), a ring over where the engine
 * wandered lately ({@link VeCellAim.Wander}, cut by the box's edge), a faint outline of the zone where it counts as on
 * the cell, the neighbours' axis values at the edges (marked where the wander reaches into that neighbour), and below
 * the box one line that says the same in words, the offsets and the cell's own status. One target, or two side by side
 * or one above the other ({@link #setStacked}). The value has its own band, so the crosshair and the marker never
 * cross a digit; the ring is at least the marker's size and, without wander, always whole inside the cell.
 * <p>
 * It paints plain {@link Target} values only and knows nothing of the pane; {@link VeCellAim} does the arithmetic.
 */
final class VeCellTarget extends JComponent {
    /** Size of one target at 100 %. */
    static final int WIDTH = 240;
    static final int HEIGHT = 220;
    /** The narrowest size it stays readable at, at 100 %. */
    static final int MIN_WIDTH = 150;
    static final int MIN_HEIGHT = 140;
    private static final int GAP = 12;
    /** The console's normal font size at 100 %: larger fonts grow the box with them. */
    private static final float NORMAL_FONT = 12f;
    /** Where the engine is against the cell ("ON CELL", "TOWARD ..."), against the console's font. */
    static final float STATE_SCALE = 1.3f;
    /** The cell's status ("Done - move on", "Collecting"...): the largest words of the target. */
    static final float STATUS_SCALE = 1.4f;
    /**
     * Below this box height at 100 % the words that say where the engine is ("ON CELL", "TOWARD ...") move up beside
     * the caption, so that the box keeps a usable height and no line below it runs over it.
     */
    static final int TIGHT_BOX = 24;

    /** What one target shows. */
    static final class Target {
        /** "Rear", "Front", or empty for a single table. */
        final String name;
        final VeCellAim aim;
        /** The cell's value as the table shows it. */
        final String value;
        /** The cell's colour as the table shows it; null for the scale's middle colour. */
        @Nullable
        final Color fill;
        /** The cell's own status, such as "Done - move on"; empty for none. */
        final String status;
        @Nullable
        final VeStatus.Level statusLevel;
        /**
         * One more line under the offsets: the change building up ("Wants -1.2 % · data 60 %"), and in the AFR error
         * view the error's AFR difference ("(+0.29 AFR)"); empty for none ({@link VeCockpit#detail}).
         */
        final String detail;
        /**
         * The live point the crosshair is drawn at ({@link VeSteadyAim#drawn}); with it the box glides, slides to a
         * new cell and calms its words ({@link VeCalmAim}). Null for a target without live frames: drawn as given.
         */
        @Nullable
        final VeSteadyAim.Drawn drawn;

        Target(String name, VeCellAim aim, String value, @Nullable Color fill, String status,
               @Nullable VeStatus.Level statusLevel) {
            this(name, aim, value, fill, status, statusLevel, "");
        }

        Target(String name, VeCellAim aim, String value, @Nullable Color fill, String status,
               @Nullable VeStatus.Level statusLevel, String detail) {
            this(name, aim, value, fill, status, statusLevel, detail, null);
        }

        private Target(String name, VeCellAim aim, String value, @Nullable Color fill, String status,
                       @Nullable VeStatus.Level statusLevel, String detail, @Nullable VeSteadyAim.Drawn drawn) {
            this.drawn = drawn;
            this.detail = detail == null ? "" : detail;
            this.name = name == null ? "" : name;
            this.aim = aim == null ? VeCellAim.NONE : aim;
            this.value = value == null ? "" : value;
            this.fill = fill;
            this.status = status == null ? "" : status;
            this.statusLevel = statusLevel;
        }

        /** This target with the live point its crosshair is drawn at; a target without a point stays as it is. */
        Target withDrawn(@Nullable VeSteadyAim.Drawn drawn) {
            return aim.hasPoint() ? new Target(name, aim, value, fill, status, statusLevel, detail, drawn) : this;
        }

        /** No running point. */
        static Target empty(String name) {
            return new Target(name, VeCellAim.NONE, "", null, "", null);
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Target)) {
                return false;
            }
            Target other = (Target) o;
            return name.equals(other.name) && aim.equals(other.aim) && value.equals(other.value)
                && Objects.equals(fill, other.fill) && status.equals(other.status) && statusLevel == other.statusLevel
                && detail.equals(other.detail) && Objects.equals(drawn, other.drawn);
        }

        @Override
        public int hashCode() {
            return Objects.hash(name, aim, value, fill, status, statusLevel, detail, drawn);
        }

        /** What this target says in words, one part per line. */
        String text() {
            List<String> parts = new ArrayList<>();
            if (!name.isEmpty()) {
                parts.add(name);
            }
            if (aim.hasPoint()) {
                parts.add(aim.caption());
                parts.add("value " + value);
                parts.add(aim.stateText());
                parts.add(offsetsLine(aim));
                if (!detail.isEmpty()) {
                    parts.add(detail);
                }
            } else {
                parts.add(aim.stateText());
            }
            if (!status.isEmpty()) {
                parts.add(status);
            }
            return String.join("\n", parts);
        }
    }

    private List<Target> targets = Collections.singletonList(Target.empty(""));
    /** Where the last paint put each target's box, for tests. */
    private final List<Rectangle> boxes = new ArrayList<>();
    private final List<Point> markers = new ArrayList<>();
    /** Where the last paint put each target's ring (the wander), and the neighbours' labels it marked, for tests. */
    private final List<Rectangle> rings = new ArrayList<>();
    private final List<VeCellAim.Side> reachedLabels = new ArrayList<>();
    /** Where the last paint put each target's words for the engine's place and its status line, for tests. */
    private final List<Rectangle> states = new ArrayList<>();
    private final List<Rectangle> statuses = new ArrayList<>();
    private final List<Rectangle> details = new ArrayList<>();
    /** The detail text each target with one was given to draw, for tests. */
    private final List<String> detailTexts = new ArrayList<>();
    /** The offsets line of each target that drew one, for tests. */
    private final List<String> offsetTexts = new ArrayList<>();
    /** The caption and the state's words each target's last paint chose, and the box edges it marked, for tests. */
    private final List<String> captions = new ArrayList<>();
    private final List<String> stateWords = new ArrayList<>();
    private final List<VeCellAim.Side> reachedEdges = new ArrayList<>();
    /** Where the last paint put each target's value band, and the colours of the band and of the field, for tests. */
    private final List<Rectangle> bands = new ArrayList<>();
    private final List<Color> bandColours = new ArrayList<>();
    private final List<Color> fieldColours = new ArrayList<>();
    /**
     * [tag:ve_box_colour] The cell's colour fills the value's band only, so that a change of cell does not change the
     * whole box; true fills the whole box with it again, field and band.
     */
    static final boolean WHOLE_BOX_FILL = false;
    /** Repaints a second while the crosshair glides or the picture slides. */
    static final int GLIDE_PER_SECOND = 30;
    /** The display's clock in seconds; tests set their own. */
    java.util.function.DoubleSupplier clock = () -> System.nanoTime() / 1e9;
    /** The pane lets the box glide: the tab shows, live data is fresh and the tab collects or tunes live. */
    private boolean gliding;
    private final Timer glide = new Timer(1000 / GLIDE_PER_SECOND, e -> glideTick());
    /** What each target draws between the frames: glide, slide and calm words; one per target shown. */
    private final List<VeCalmAim> calms = new ArrayList<>();
    /** Repaints the box asked for itself since it was made, for tests. */
    private int repaints;
    /**
     * Low on room (the strip above the table, Settings open): the offsets line is left out, the cell's line stays; the
     * accessible text keeps both.
     */
    private boolean compact;
    /** Two targets one above the other (a tall, narrow column) instead of side by side. */
    private boolean stacked;
    /** The value's largest font size: it stays below the cylinders' AFR, the number that matters most. */
    private float largestValue = Float.MAX_VALUE;
    /** The box's data share counts the data the cell's change is decided by. */
    static final String ALL_DATA = "counting the data its change is decided by";
    static final String TIP = "The cell the engine runs in, with its value. The crosshair shows where in the cell the "
        + "engine runs, steadied over the last seconds: right is higher RPM, up is higher load. The ring covers where "
        + "it wandered lately; where it reaches into a neighbour, that edge of the box and the neighbour's value are "
        + "marked and the words say \"touching\". Inside the dashed outline it counts as on the cell. The table's own "
        + "ring follows the engine as it runs, without steadying. The line under the cell says what the cell wants and "
        + "how much of the data its change needs is there, " + ALL_DATA + ": a cell "
        + VeLimits.number(VeAutotune.FAR_NEED * 100) + " % or more off needs less data, so the share jumps there.";

    VeCellTarget() {
        setOpaque(false);
        setToolTipText(VeLiveWindow.html(TIP));
        getAccessibleContext().setAccessibleName("Cell target");
        describe();
    }

    @Override
    public javax.accessibility.AccessibleContext getAccessibleContext() {
        if (accessibleContext == null) {
            accessibleContext = new AccessibleJComponent() {
                @Override
                public javax.accessibility.AccessibleRole getAccessibleRole() {
                    return javax.accessibility.AccessibleRole.LABEL;
                }
            };
        }
        return accessibleContext;
    }

    void show(Target... shown) {
        show(Arrays.asList(shown));
    }

    /** One or two targets; repaints only when something changed. */
    void show(List<Target> shown) {
        List<Target> next = shown == null || shown.isEmpty() ? Collections.singletonList(Target.empty(""))
            : Collections.unmodifiableList(new ArrayList<>(shown));
        double now = clock.getAsDouble();
        if (next.equals(targets)) {
            // Words that waited long enough show also when no new frame came.
            if (tickCalms(now)) {
                repaintBox();
            }
            startOrStopGlide();
            return;
        }
        boolean resized = next.size() != targets.size();
        // A new frame of a point that stays where it is changes only the live point's time: nothing to repaint.
        boolean quiet = !resized && sameButDrawn(next, targets) && !moving();
        String said = calmTexts();
        for (int i = 0; i < next.size(); i++) {
            if (i >= calms.size()) {
                calms.add(new VeCalmAim());
            } else if (i >= targets.size() || !targets.get(i).name.equals(next.get(i).name)) {
                // Another table in this place: nothing to glide or slide from.
                calms.set(i, new VeCalmAim());
            }
            calms.get(i).show(next.get(i), now);
        }
        while (calms.size() > next.size()) {
            calms.remove(calms.size() - 1);
        }
        targets = next;
        if (quiet && !moving() && said.equals(calmTexts())) {
            startOrStopGlide();
            return;
        }
        describe();
        if (resized) {
            revalidate();
        }
        repaintBox();
        startOrStopGlide();
    }

    private void repaintBox() {
        repaints++;
        repaint();
    }

    /** Repaints the box asked for since it was made. */
    int repaintsForUnitTest() {
        return repaints;
    }

    /** The same targets but for their live points. */
    private static boolean sameButDrawn(List<Target> next, List<Target> before) {
        if (next.size() != before.size()) {
            return false;
        }
        for (int i = 0; i < next.size(); i++) {
            if (!next.get(i).withDrawn(null).equals(before.get(i).withDrawn(null))) {
                return false;
            }
        }
        return true;
    }

    /** The calmed words and offsets of every target, to tell whether they changed. */
    private String calmTexts() {
        StringBuilder text = new StringBuilder();
        for (VeCalmAim calm : calms) {
            text.append(calm.words().stateText()).append('\n').append(calm.offsets()).append('\n');
        }
        return text.toString();
    }

    private boolean tickCalms(double now) {
        boolean changed = false;
        for (VeCalmAim calm : calms) {
            changed |= calm.tick(now);
        }
        return changed;
    }

    List<Target> targets() {
        return targets;
    }

    /**
     * Whether the box may glide: only while the tab shows, live data is fresh and the tab collects or tunes live. Off,
     * the glide's timer stops at once; the box still shows each new point as it comes.
     */
    void setGliding(boolean gliding) {
        this.gliding = gliding;
        startOrStopGlide();
    }

    /** The glide's timer runs. */
    boolean glidesForUnitTest() {
        return glide.isRunning();
    }

    /** One tick of the glide's timer, for tests that run the clock themselves. */
    void glideTickForUnitTest() {
        glideTick();
    }

    private void glideTick() {
        tickCalms(clock.getAsDouble());
        repaintBox();
        startOrStopGlide();
    }

    private void startOrStopGlide() {
        if (gliding && moving()) {
            if (!glide.isRunning()) {
                glide.start();
            }
        } else if (glide.isRunning()) {
            glide.stop();
        }
    }

    /** Something in a box still moves toward where it goes. */
    private boolean moving() {
        double now = clock.getAsDouble();
        for (int i = 0; i < calms.size() && i < targets.size(); i++) {
            if (targets.get(i).drawn != null && calms.get(i).moving(now)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void removeNotify() {
        glide.stop();
        super.removeNotify();
    }

    /** The value band of each target with a point, as painted last. */
    List<Rectangle> bandsForUnitTest() {
        return bands;
    }

    /** The colour of each target's value band, and of the field behind its crosshair, as painted last. */
    List<Color> bandColoursForUnitTest() {
        return bandColours;
    }

    List<Color> fieldColoursForUnitTest() {
        return fieldColours;
    }

    /** Leaves the offsets line out, for the strip above the table where the height is short. */
    void setCompact(boolean compact) {
        if (this.compact != compact) {
            this.compact = compact;
            repaint();
        }
    }

    boolean isCompact() {
        return compact;
    }

    /** Two targets one above the other instead of side by side. */
    void setStacked(boolean stacked) {
        if (this.stacked != stacked) {
            this.stacked = stacked;
            revalidate();
            repaint();
        }
    }

    boolean isStacked() {
        return stacked;
    }

    /** The value's font is never larger than this, in pixels. */
    void setLargestValueSize(float size) {
        if (largestValue != size) {
            largestValue = size;
            repaint();
        }
    }

    private void describe() {
        getAccessibleContext().setAccessibleDescription(textForUnitTest().replace("\n", ". "));
    }

    String textForUnitTest() {
        List<String> texts = new ArrayList<>();
        for (Target target : targets) {
            texts.add(target.text());
        }
        return String.join("\n\n", texts);
    }

    /**
     * The cell of each target (the box below its value band) and the marker's centre, as painted last; empty markers
     * have no point.
     */
    List<Rectangle> boxesForUnitTest() {
        return boxes;
    }

    List<Point> markersForUnitTest() {
        return markers;
    }

    /** The ring of each target with a point, as painted last: its bounds before the box cuts it. */
    List<Rectangle> ringsForUnitTest() {
        return rings;
    }

    /** The neighbours' labels the last paint marked as reached by the wander, all targets together. */
    List<VeCellAim.Side> reachedLabelsForUnitTest() {
        return reachedLabels;
    }

    /** The caption row's text of each target with a point, as painted last. */
    List<String> captionsForUnitTest() {
        return captions;
    }

    /** The words for where the engine is of each target with a point, as painted last (whole or short). */
    List<String> stateWordsForUnitTest() {
        return stateWords;
    }

    /** The box edges the last paint marked because the wander reaches past them, all targets together. */
    List<VeCellAim.Side> reachedEdgesForUnitTest() {
        return reachedEdges;
    }

    /** The words for where the engine is, as painted last; empty for a target without a point. */
    List<Rectangle> statesForUnitTest() {
        return states;
    }

    /** The detail line of each target with one, as painted last. */
    List<Rectangle> detailsForUnitTest() {
        return details;
    }

    /** The detail line of each target with one, as drawn last ({@link #fitted}), with any "..." cut. */
    List<String> detailTextsForUnitTest() {
        return detailTexts;
    }

    /** The offsets line of each target that drew one, as painted last. */
    List<String> offsetsForUnitTest() {
        return offsetTexts;
    }

    /** The status line of each target with a status, as painted last. */
    List<Rectangle> statusesForUnitTest() {
        return statuses;
    }

    private static Font baseFont() {
        Font base = UIManager.getFont("Label.font");
        return base != null ? base : new Font(Font.DIALOG, Font.PLAIN, UIScale.scale(12));
    }

    /** Pixels per 100 % pixel: the console's scale, or the font's when that is larger. */
    static float unit() {
        return Math.max(UIScale.scale(1f), baseFont().getSize2D() / NORMAL_FONT);
    }

    private static int px(float size) {
        return Math.round(size * unit());
    }

    @Override
    public Dimension getPreferredSize() {
        if (isPreferredSizeSet()) {
            return super.getPreferredSize();
        }
        int n = targets.size();
        return stacked ? new Dimension(px(WIDTH), n * px(HEIGHT) + (n - 1) * px(GAP))
            : new Dimension(n * px(WIDTH) + (n - 1) * px(GAP), px(HEIGHT));
    }

    @Override
    public Dimension getMinimumSize() {
        if (isMinimumSizeSet()) {
            return super.getMinimumSize();
        }
        int n = targets.size();
        return stacked ? new Dimension(px(MIN_WIDTH), n * px(MIN_HEIGHT) + (n - 1) * px(GAP))
            : new Dimension(n * px(MIN_WIDTH) + (n - 1) * px(GAP), px(MIN_HEIGHT));
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            boxes.clear();
            markers.clear();
            rings.clear();
            reachedLabels.clear();
            states.clear();
            captions.clear();
            stateWords.clear();
            reachedEdges.clear();
            bands.clear();
            bandColours.clear();
            fieldColours.clear();
            statuses.clear();
            details.clear();
            detailTexts.clear();
            offsetTexts.clear();
            Insets insets = getInsets();
            int n = targets.size();
            int gap = px(GAP);
            int width = getWidth() - insets.left - insets.right;
            int height = getHeight() - insets.top - insets.bottom;
            double now = clock.getAsDouble();
            if (stacked) {
                int slot = Math.max(1, (height - (n - 1) * gap) / n);
                for (int i = 0; i < n; i++) {
                    paintTarget(g2, targets.get(i), calmOf(i), now, new Rectangle(insets.left,
                        insets.top + i * (slot + gap), width, slot));
                }
            } else {
                int slot = Math.max(1, (width - (n - 1) * gap) / n);
                for (int i = 0; i < n; i++) {
                    paintTarget(g2, targets.get(i), calmOf(i), now, new Rectangle(insets.left + i * (slot + gap),
                        insets.top, slot, height));
                }
            }
        } finally {
            g2.dispose();
        }
    }

    /** The glide and calm words of a target with a live point; null for one drawn as given. */
    @Nullable
    private VeCalmAim calmOf(int index) {
        return index < calms.size() && targets.get(index).drawn != null ? calms.get(index) : null;
    }

    private void paintTarget(Graphics2D g, Target target, @Nullable VeCalmAim calm, double now, Rectangle area) {
        Font base = baseFont();
        // The neighbours' axis values at the console's normal size; the cell's status the largest words here, as
        // it says whether to move on.
        Font small = base.deriveFont(Font.PLAIN);
        Font caption = base.deriveFont(Font.BOLD);
        Font stateFont = base.deriveFont(Font.BOLD, base.getSize2D() * STATE_SCALE);
        Font statusFont = base.deriveFont(Font.BOLD, base.getSize2D() * STATUS_SCALE);
        FontMetrics statusMetrics = g.getFontMetrics(statusFont);
        FontMetrics smallMetrics = g.getFontMetrics(small);
        FontMetrics captionMetrics = g.getFontMetrics(caption);
        FontMetrics stateMetrics = g.getFontMetrics(stateFont);
        // The offsets and the detail line at the size the cards give their secondary number (the target), so that
        // they read from a metre.
        Font line = base.deriveFont(Font.PLAIN, base.getSize2D() * LINE_SCALE);
        FontMetrics lineMetrics = g.getFontMetrics(line);
        VeCellAim aim = target.aim;
        // The words, their dot and the ring's colour as calmed; the cell, the caption and the value as they come.
        VeCellAim calmed = calm != null ? calm.words() : aim;
        Color text = colour("Label.foreground", Color.BLACK); // [tag:fixed_color] fallback of a theme key
        Color muted = colour("Label.disabledForeground", Color.GRAY); // [tag:fixed_color] fallback of a theme key
        int pad = px(4);

        // Lines above and below the box.
        int captionRow = captionMetrics.getHeight();
        // The status row is always reserved, so the box, the marker and the edge labels keep their place when a
        // status comes or goes, without a point, and between two targets side by side.
        int statusHeight = statusMetrics.getHeight() + pad;
        // The offsets and the detail line; both always reserved, so the box keeps its place when a detail comes or
        // goes. Low on room (compact) the offsets line is left out and the detail line kept; the accessible text keeps
        // both.
        int offsetsHeight = (compact ? 1 : 2) * lineMetrics.getHeight();
        int stateRow = stateMetrics.getHeight();
        int below = stateRow + offsetsHeight + statusHeight + pad;
        // Low on height: the state moves up beside the caption, so nothing below the box runs over it.
        boolean tight = area.height - captionRow - below < px(TIGHT_BOX);
        if (tight) {
            captionRow = Math.max(captionRow, stateRow);
            below -= stateRow;
            stateRow = 0;
        }
        int top = area.y + captionRow;
        int bottom = area.y + area.height - below;
        // The neighbours' values at the edges only while the box keeps a fair size between them.
        // Room for the bold label of a neighbour the wander reaches, so marking it never cuts it.
        int edgeWidth = g.getFontMetrics(small.deriveFont(Font.BOLD)).stringWidth("8888") + pad;
        boolean edges = bottom - top - 2 * smallMetrics.getHeight() >= 3 * smallMetrics.getHeight()
            && area.width - 2 * edgeWidth >= px(90);
        int labelWidth = edges ? edgeWidth : 0;
        int labelHeight = edges ? smallMetrics.getHeight() : 0;
        Rectangle box = new Rectangle(area.x + labelWidth, top + labelHeight,
            Math.max(px(20), area.width - 2 * labelWidth), Math.max(px(20), bottom - top - 2 * labelHeight));
        // The value's band, the same for every value, and the cell beside it: at the top of the box, or at its left
        // where the box is low and wide (the strip above the table), so that the cell keeps a usable height.
        boolean side = box.width > 2 * box.height;
        Font valueFont = side ? fitted(base, new Rectangle(0, 0, box.width / 3, box.height * 5 / 3), g, largestValue)
            : fitted(base, box, g, largestValue);
        FontMetrics valueMetrics = g.getFontMetrics(valueFont);
        Rectangle band;
        Rectangle field;
        if (side) {
            int width = Math.min(box.width / 2, valueMetrics.stringWidth("888.8") + 2 * pad);
            band = new Rectangle(box.x, box.y, width, box.height);
            field = new Rectangle(box.x + width, box.y, box.width - width, box.height);
        } else {
            int height = Math.min(box.height / 2, valueMetrics.getHeight() + pad);
            band = new Rectangle(box.x, box.y, box.width, height);
            field = new Rectangle(box.x, box.y + height, box.width, box.height - height);
        }
        boxes.add(field);

        // Caption: the table's name and the cell's own RPM and load.
        g.setFont(caption);
        g.setColor(text);
        String title = target.name.isEmpty() ? aim.caption()
            : aim.hasPoint() ? target.name + "  " + aim.caption() : target.name;
        int swatch = Math.max(px(8), stateMetrics.getAscent() * 2 / 3);
        if (tight && aim.hasPoint()) {
            // The state at the right of the caption row; the caption keeps what is left. The cell's own RPM and load
            // stay in view before the wander's words and the table's name do: the whole words, else the short ones
            // ("ON CELL" for "ON CELL - touching 1125 rpm"), with the name, then without it; only then the name
            // alone, then nothing.
            int rowBaseline = area.y + Math.max(captionMetrics.getAscent(), stateMetrics.getAscent());
            int room = Math.max(0, area.width - swatch - pad);
            String[] words = {calmed.stateText(), calmed.shortStateText()};
            String[] titles = {title, aim.caption(), target.name, ""};
            String shown = "";
            String state = words[0];
            int stateLeft = area.x;
            search:
            for (String candidate : titles) {
                for (String said : words) {
                    Font stateShown = stateMetrics.stringWidth(said) <= room ? stateFont : base.deriveFont(Font.BOLD);
                    int stateWidth = Math.min(room, g.getFontMetrics(stateShown).stringWidth(said));
                    int left = area.x + area.width - stateWidth - swatch - pad;
                    int captionWidth = left - area.x - px(8);
                    shown = candidate;
                    state = said;
                    stateLeft = left;
                    if (candidate.isEmpty() || captionMetrics.stringWidth(candidate) <= captionWidth) {
                        break search;
                    }
                }
            }
            if (!shown.isEmpty()) {
                g.drawString(shown, area.x, rowBaseline);
            }
            captions.add(shown);
            paintState(g, calmed, state, stateLeft, rowBaseline, area.x + area.width - stateLeft, swatch, pad, stateFont,
                base, stateMetrics, text);
        } else {
            if (aim.hasPoint()) {
                captions.add(title);
            }
            drawFitted(g, title, area.x, area.y + captionMetrics.getAscent(), area.width, captionMetrics);
        }

        // [tag:ve_box_colour] The cell's colour behind the value; the field keeps the scale's middle colour, so a change
        // of cell does not change the whole box.
        Color cellFill = target.fill != null && aim.hasPoint() ? target.fill : CalibrationColorPalette.middle();
        Color fill = WHOLE_BOX_FILL ? cellFill : CalibrationColorPalette.middle();
        Color ink = CalibrationColorPalette.foreground(fill);
        Color valueInk = CalibrationColorPalette.foreground(cellFill);
        float arc = px(12);
        RoundRectangle2D shape = new RoundRectangle2D.Float(box.x, box.y, box.width, box.height, arc, arc);
        g.setColor(fill);
        g.fill(shape);
        if (!fill.equals(cellFill)) {
            Shape outside = g.getClip();
            g.clip(band);
            g.setColor(cellFill);
            g.fill(shape);
            g.setClip(outside);
        }

        if (aim.hasPoint()) {
            bands.add(band);
            bandColours.add(cellFill);
            fieldColours.add(fill);
        }
        if (!aim.hasPoint()) {
            markers.add(null);
            g.setColor(muted);
            g.setStroke(new BasicStroke(UIScale.scale(1f), BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f,
                new float[]{px(4), px(3)}, 0f));
            g.draw(shape);
            g.setFont(base);
            g.setColor(ink);
            FontMetrics metrics = g.getFontMetrics(base);
            drawCentred(g, aim.stateText(), box, metrics);
            paintStatus(g, target, area, bottom + stateRow + offsetsHeight + pad, statusMetrics, statusFont);
            return;
        }

        g.setColor(mix(ink, fill, 0.6));
        g.setStroke(new BasicStroke(UIScale.scale(1f)));
        g.draw(shape);

        // [tag:fixed_color] fallback of a theme key: the colour of "TOWARD", where in the cell only
        Color mark = TuningStyle.color("Console.Status.accent.dot", Color.GRAY);
        // An edge the wander reaches past gets a bar in that colour, as wide as the box is large, so the neighbour it
        // touches shows at arm's length and also in the strip without the neighbours' labels.
        int bar = Math.max(px(3), Math.min(field.width, field.height) / 24);
        g.setColor(mark);
        for (VeCellAim.Side edge : VeCellAim.Side.values()) {
            if (!aim.reaches(edge)) {
                continue;
            }
            reachedEdges.add(edge);
            switch (edge) {
                case LEFT:
                    g.fillRect(field.x, field.y + px(4), bar, field.height - 2 * px(4));
                    break;
                case RIGHT:
                    g.fillRect(field.x + field.width - bar, field.y + px(4), bar, field.height - 2 * px(4));
                    break;
                case TOP:
                    g.fillRect(field.x + px(4), field.y, field.width - 2 * px(4), bar);
                    break;
                default:
                    g.fillRect(field.x + px(4), field.y + field.height - bar, field.width - 2 * px(4), bar);
            }
        }

        // The neighbours' axis values at the edges; nothing where the table ends.
        if (edges) {
            g.setFont(small);
            g.setColor(TuningStyle.muted());
            int middle = field.y + field.height / 2;
            Font reached = small.deriveFont(Font.BOLD);
            edgeLabel(g, aim, VeCellAim.Side.LEFT, small, reached, mark);
            label(g, aim.neighbourText(VeCellAim.Side.LEFT), area.x, middle, labelWidth - pad, g.getFontMetrics(), -1);
            edgeLabel(g, aim, VeCellAim.Side.RIGHT, small, reached, mark);
            label(g, aim.neighbourText(VeCellAim.Side.RIGHT), box.x + box.width + pad, middle, labelWidth - pad,
                g.getFontMetrics(), 1);
            String up = aim.neighbourText(VeCellAim.Side.TOP);
            if (up != null) {
                edgeLabel(g, aim, VeCellAim.Side.TOP, small, reached, mark);
                FontMetrics metrics = g.getFontMetrics();
                g.drawString(up, field.x + (field.width - metrics.stringWidth(up)) / 2, box.y - metrics.getDescent());
            }
            String down = aim.neighbourText(VeCellAim.Side.BOTTOM);
            if (down != null) {
                edgeLabel(g, aim, VeCellAim.Side.BOTTOM, small, reached, mark);
                FontMetrics metrics = g.getFontMetrics();
                g.drawString(down, field.x + (field.width - metrics.stringWidth(down)) / 2,
                    box.y + box.height + metrics.getAscent());
            }
        }

        // The value in its band, away from the crosshair and the marker, with a hairline under it.
        g.setFont(valueFont);
        g.setColor(valueInk);
        drawCentred(g, target.value, band, valueMetrics);
        g.setColor(mix(valueInk, cellFill, 0.35));
        g.setStroke(new BasicStroke(UIScale.scale(1f)));
        if (side) {
            g.drawLine(field.x, box.y + px(6), field.x, box.y + box.height - px(6));
        } else {
            g.drawLine(box.x + px(6), field.y, box.x + box.width - px(6), field.y);
        }

        Shape clip = g.getClip();
        g.clip(field);
        g.clip(shape);
        // While the picture slides to a neighbouring cell the cell's marks are drawn where the cell is against the
        // field's middle, and the cell it slides from too.
        double[] shift = calm != null ? calm.shift(now) : new double[2];
        double[] slidFrom = calm != null ? calm.previousShift(now) : null;
        // The zone where the cell gets at least ON_CELL_SHARE of each sample.
        g.setColor(withAlpha(ink, 110));
        g.setStroke(new BasicStroke(UIScale.scale(1f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10f,
            new float[]{px(3), px(3)}, 0f));
        g.draw(onCellZone(moved(field, shift)));
        if (slidFrom != null) {
            g.draw(onCellZone(moved(field, slidFrom)));
        }

        // The marker: a ring with a see-through fill, always whole inside the cell; past the cell's edge it stays at
        // the edge, and the words below say where it is.
        double rx = Math.max(px(8), field.width * 0.09);
        double ry = Math.max(px(6), field.height * 0.09);
        // Clear of the box's rounded corners too, so the ring is never cut at a corner.
        double edge = UIScale.scale(3f) + px(4);
        // A live target's crosshair at its glided averaged point, else where the aim says.
        double[] cross = calm != null ? calm.crosshair(now) : null;
        double dx = cross != null ? cross[0] : aim.dx();
        double dy = cross != null ? cross[1] : aim.dy();
        double mx = within(field.x + (0.5 + clamp(dx)) * field.width, field.x + rx + edge,
            field.x + field.width - rx - edge);
        double my = within(field.y + (0.5 - clamp(dy)) * field.height, field.y + ry + edge,
            field.y + field.height - ry - edge);
        markers.add(new Point((int) Math.round(mx), (int) Math.round(my)));
        // The crosshair where the engine runs inside the cell.
        Color dark = Color.BLACK; // [tag:fixed_color] marker edge over any cell colour, as the table's tracer
        Color light = Color.WHITE; // [tag:fixed_color] marker core over any cell colour, as the table's tracer
        g.setStroke(new BasicStroke(UIScale.scale(3f)));
        g.setColor(withAlpha(dark, 170));
        g.drawLine(field.x, (int) Math.round(my), field.x + field.width, (int) Math.round(my));
        g.drawLine((int) Math.round(mx), field.y, (int) Math.round(mx), field.y + field.height);
        g.setStroke(new BasicStroke(UIScale.scale(1f)));
        g.setColor(light);
        g.drawLine(field.x, (int) Math.round(my), field.x + field.width, (int) Math.round(my));
        g.drawLine((int) Math.round(mx), field.y, (int) Math.round(mx), field.y + field.height);

        // The ring covers the recent wander around the steadied point, at least its own size; past the cell's edge
        // the box cuts it, and the edge's label is marked.
        double left = mx - rx;
        double right = mx + rx;
        double upper = my - ry;
        double lower = my + ry;
        VeCellAim.Wander wander = aim.wander;
        if (wander != null) {
            left = Math.min(left, field.x + (0.5 + shift[0] + wander.xLow) * field.width);
            right = Math.max(right, field.x + (0.5 + shift[0] + wander.xHigh) * field.width);
            upper = Math.min(upper, field.y + (0.5 - shift[1] - wander.yHigh) * field.height);
            lower = Math.max(lower, field.y + (0.5 - shift[1] - wander.yLow) * field.height);
        }
        rings.add(new Rectangle((int) Math.round(left), (int) Math.round(upper), (int) Math.round(right - left),
            (int) Math.round(lower - upper)));
        Ellipse2D marker = new Ellipse2D.Double(left, upper, right - left, lower - upper);
        g.setColor(withAlpha(markerColour(calmed), 110));
        g.fill(marker);
        g.setStroke(new BasicStroke(UIScale.scale(4f)));
        g.setColor(dark);
        g.draw(marker);
        g.setStroke(new BasicStroke(UIScale.scale(2f)));
        g.setColor(light);
        g.draw(marker);
        g.setClip(clip);

        // The state in words (unless it went up beside the caption), then the offsets.
        int y;
        if (tight) {
            y = bottom + pad - stateMetrics.getDescent();
        } else {
            y = bottom + pad + stateMetrics.getAscent();
            // The whole words where they fit in the smaller font, else the short ones, never cut.
            Font smaller = base.deriveFont(Font.BOLD);
            String said = g.getFontMetrics(smaller).stringWidth(calmed.stateText()) <= area.width - swatch - 2 * pad
                ? calmed.stateText() : calmed.shortStateText();
            paintState(g, calmed, said, area.x, y, area.width, swatch, pad, stateFont, base, stateMetrics, text);
        }
        g.setFont(line);
        g.setColor(text);
        y += stateMetrics.getDescent() + lineMetrics.getAscent();
        if (!compact) {
            // Compact, the distances from the cell go first; the cell's line stays.
            String offsets = calm != null ? calm.offsets() : offsetsLine(aim);
            offsetTexts.add(offsets);
            drawFitted(g, offsets, area.x, y, area.width, lineMetrics);
            y += lineMetrics.getDescent() + lineMetrics.getAscent();
        }
        if (!target.detail.isEmpty()) {
            // Bold, so the change coming reads at a glance; smaller before it is cut.
            Font bold = line.deriveFont(Font.BOLD);
            g.setColor(text);
            Font smaller = line.deriveFont(Font.PLAIN, line.getSize2D() * STATUS_SMALLER);
            String detail = fitted(target.detail, g.getFontMetrics(smaller), area.width);
            detailTexts.add(drawShrunk(g, detail, area.x, y, area.width, bold, smaller));
            details.add(new Rectangle(area.x, y - lineMetrics.getAscent(), area.width, lineMetrics.getAscent()
                + lineMetrics.getDescent()));
        }
        paintStatus(g, target, area, y + lineMetrics.getDescent(), statusMetrics, statusFont);
    }

    /** The marker's colour as a dot, then where the engine is in words, from x on this baseline. */
    private void paintState(Graphics2D g, VeCellAim aim, String words, int x, int baseline, int width, int swatch,
                            int pad, Font stateFont, Font base, FontMetrics stateMetrics, Color text) {
        g.setColor(markerColour(aim));
        g.fillOval(x, baseline - stateMetrics.getAscent() + (stateMetrics.getAscent() - swatch) / 2 + 1, swatch,
            swatch);
        g.setColor(text);
        stateWords.add(words);
        drawShrunk(g, words, x + swatch + pad, baseline, width - swatch - pad, stateFont,
            base.deriveFont(Font.BOLD));
        states.add(new Rectangle(x, baseline - stateMetrics.getAscent(), width, stateMetrics.getAscent()
            + stateMetrics.getDescent()));
    }

    /** The status font against its normal size when the status is too wide for the box. */
    static final float STATUS_SMALLER = 0.8f;
    /**
     * The offsets line and the detail line against the console's font: the size the cards give their secondary number
     * ({@link VeStatusStrip#TARGET_SCALE}).
     */
    static final float LINE_SCALE = VeStatusStrip.TARGET_SCALE;

    /** The caller's status line for the cell in its level's colours, with the level's icon. */
    private void paintStatus(Graphics2D g, Target target, Rectangle area, int y, FontMetrics metrics, Font font) {
        if (target.status.isEmpty()) {
            return;
        }
        int pad = px(4);
        int height = metrics.getHeight() + pad;
        statuses.add(new Rectangle(area.x, y + pad / 2, area.width, height - pad / 2));
        Color text = colour("Label.foreground", Color.BLACK); // [tag:fixed_color] fallback of a theme key
        if (target.statusLevel != null) {
            g.setColor(VeStatusStrip.background(target.statusLevel));
            g.fillRoundRect(area.x, y + pad / 2, area.width, height - pad / 2, px(8), px(8));
            text = VeStatusStrip.foreground(target.statusLevel);
        }
        int x = area.x + pad;
        if (target.statusLevel != null) {
            int size = metrics.getAscent();
            new VeStatusStrip.LevelIcon(target.statusLevel, size).paintIcon(this, g, x,
                y + pad / 2 + (height - pad / 2 - size) / 2);
            x += size + pad;
        }
        g.setColor(text);
        // A status too wide for the box takes a smaller font before it is cut, so its action stays readable.
        int width = area.x + area.width - x - pad;
        Font shown = metrics.stringWidth(target.status) <= width ? font
            : font.deriveFont(font.getSize2D() * STATUS_SMALLER);
        FontMetrics shownMetrics = g.getFontMetrics(shown);
        g.setFont(shown);
        drawFitted(g, target.status, x, y + pad / 2 + (height - pad / 2 - metrics.getHeight()) / 2
            + metrics.getAscent(), width, shownMetrics);
    }

    /** The font and colour of a neighbour's label: bold in the colour of "TOWARD" where the wander reaches it. */
    private void edgeLabel(Graphics2D g, VeCellAim aim, VeCellAim.Side side, Font plain, Font reached, Color mark) {
        boolean marked = aim.reaches(side);
        if (marked) {
            reachedLabels.add(side);
        }
        g.setFont(marked ? reached : plain);
        g.setColor(marked ? mark : TuningStyle.muted());
    }

    /** "+60 rpm, -2 kPa from the cell". */
    static String offsetsLine(VeCellAim aim) {
        return aim.hasPoint() ? aim.offsetsText() + " from the cell" : "";
    }

    static Color markerColour(VeCellAim aim) {
        String colours;
        if (aim.outside()) {
            colours = "pending";
        } else if (aim.coversTwo()) {
            // The words say BETWEEN: the dot says the same, whatever the steadied point's own state.
            colours = "neutral";
        } else {
            switch (aim.state) {
                case ON_CELL:
                    colours = "connected";
                    break;
                case LEANING:
                    // Only where in the cell: the warning colour stays for what needs the operator.
                    colours = "accent";
                    break;
                default:
                    colours = "neutral";
            }
        }
        return TuningStyle.color("Console.Status." + colours + ".dot", Color.GRAY); // [tag:fixed_color] fallback
    }

    /** The outline where {@code (1-|dx|)(1-|dy|) >= ON_CELL_SHARE}, in the box's coordinates. */
    static Shape onCellZone(Rectangle box) {
        Path2D zone = new Path2D.Double();
        int steps = 12;
        double limit = 1 - VeCellAim.ON_CELL_SHARE;
        boolean first = true;
        for (int quadrant = 0; quadrant < 4; quadrant++) {
            int sx = quadrant == 0 || quadrant == 3 ? 1 : -1;
            int sy = quadrant < 2 ? 1 : -1;
            for (int i = 0; i <= steps; i++) {
                // Walk each quadrant from the x axis to the y axis, so the path goes round once.
                double t = (quadrant % 2 == 0 ? steps - i : i) * limit / steps;
                double dy = 1 - VeCellAim.ON_CELL_SHARE / (1 - t);
                double px = box.x + (0.5 + sx * t) * box.width;
                double py = box.y + (0.5 - sy * dy) * box.height;
                if (first) {
                    zone.moveTo(px, py);
                    first = false;
                } else {
                    zone.lineTo(px, py);
                }
            }
        }
        zone.closePath();
        return zone;
    }

    /** The field moved by this many bins toward higher RPM and load, as the cell's marks are drawn while it slides. */
    private static Rectangle moved(Rectangle field, double[] bins) {
        return new Rectangle(field.x + (int) Math.round(bins[0] * field.width),
            field.y - (int) Math.round(bins[1] * field.height), field.width, field.height);
    }

    private static double within(double value, double low, double high) {
        return high < low ? (low + high) / 2 : Math.max(low, Math.min(high, value));
    }

    private static double clamp(double offset) {
        return Math.max(-0.5, Math.min(0.5, offset));
    }

    /**
     * The value's font: as large as most of the box width allows for "888.8", at most 30 % of the box height and at
     * most the largest size given.
     */
    private static Font fitted(Font base, Rectangle box, Graphics2D g, float largest) {
        Font bold = base.deriveFont(Font.BOLD);
        int width = Math.max(1, g.getFontMetrics(bold).stringWidth("888.8"));
        float byWidth = bold.getSize2D() * box.width * 0.72f / width;
        float byHeight = box.height * 0.30f;
        return bold.deriveFont(Math.max(base.getSize2D(), Math.min(largest, Math.min(byWidth, byHeight))));
    }

    /** The text centred in the box, cut with "..." when it is wider than the box. */
    private static void drawCentred(Graphics2D g, String text, Rectangle box, FontMetrics metrics) {
        int width = Math.min(metrics.stringWidth(text), box.width);
        drawFitted(g, text, box.x + (box.width - width) / 2,
            box.y + (box.height - metrics.getHeight()) / 2 + metrics.getAscent(), box.width, metrics);
    }

    private static void label(Graphics2D g, @Nullable String text, int x, int centreY, int width, FontMetrics metrics,
                              int side) {
        if (text == null) {
            return;
        }
        int textWidth = metrics.stringWidth(text);
        int left = side < 0 ? x + width - textWidth : x;
        g.drawString(text, left, centreY - metrics.getHeight() / 2 + metrics.getAscent());
    }

    /**
     * The text in the large font, else in the smaller one, else cut with "...".
     * @return what was drawn
     */
    private static String drawShrunk(Graphics2D g, String text, int x, int baseline, int width, Font large,
                                     Font smaller) {
        FontMetrics metrics = g.getFontMetrics(large);
        Font font = metrics.stringWidth(text) <= width ? large : smaller;
        g.setFont(font);
        return drawFitted(g, text, x, baseline, width, g.getFontMetrics(font));
    }

    /**
     * The cell box's line as it fits this width in this font: a bracket after the last part ({@link VeCockpit#PARTS},
     * the AFR difference) is left out first, then the leading word ("Wants ", "Collecting · "), then the change, so a
     * narrow box never cuts the data share.
     */
    static String fitted(String detail, FontMetrics metrics, int width) {
        String shown = detail;
        int bracket = shown.lastIndexOf(VeCockpit.PARTS + "(");
        if (bracket > 0 && metrics.stringWidth(shown) > width) {
            shown = shown.substring(0, bracket);
        }
        if (metrics.stringWidth(shown) > width) {
            for (String lead : new String[]{"Wants ", "Collecting" + VeCockpit.PARTS}) {
                if (shown.startsWith(lead)) {
                    shown = shown.substring(lead.length());
                    break;
                }
            }
        }
        // Narrower still: the data share alone.
        int share = shown.lastIndexOf(VeCockpit.PARTS + "data ");
        if (share > 0 && metrics.stringWidth(shown) > width) {
            shown = shown.substring(share + VeCockpit.PARTS.length());
        }
        return shown;
    }

    /**
     * The text, cut with "..." when it does not fit.
     * @return what was drawn
     */
    private static String drawFitted(Graphics2D g, String text, int x, int baseline, int width, FontMetrics metrics) {
        String shown = text;
        if (metrics.stringWidth(shown) > width) {
            while (shown.length() > 1 && metrics.stringWidth(shown + "...") > width) {
                shown = shown.substring(0, shown.length() - 1);
            }
            shown = shown + "...";
        }
        g.drawString(shown, x, baseline);
        return shown;
    }

    private static Color colour(String key, Color fallback) {
        return TuningStyle.color(key, fallback);
    }

    private static Color withAlpha(Color colour, int alpha) {
        // [tag:fixed_color] not a written colour: a theme or marker colour made translucent
        return new Color(colour.getRed(), colour.getGreen(), colour.getBlue(), alpha);
    }

    private static Color mix(Color base, Color over, double share) {
        return CalibrationColorPalette.mix(base, over, share);
    }
}
