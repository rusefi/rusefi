package com.rusefi.ui.widgets;

import com.opensr5.ini.FrontPageModel;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.UndoTimeline;
import com.rusefi.ui.widgets.tune.TuningStyle;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;

/**
 * Strip of text gauges for the Tuning view: {@value #MIN_GAUGES} to {@value #MAX_GAUGES} cards, which the user
 * adds and removes. Gives live data while tuning; View > Tuning Gauges can hide it, and it can be docked at
 * any edge or detached (see TuningPane).
 * <p>
 * Each card keeps its settings in its own slot node, {@code gauge_<id>}. The {@value #SLOTS} property lists the
 * slot ids in strip order, so removing a card never moves another card's settings; without it the strip has
 * the {@value #DEFAULT_COUNT} slots 0 to 7. The first cards' default gauges come from the INI front page.
 * <p>
 * In a row the cards share the strip's width by their {@value #WEIGHT} (1 each by default): dragging the
 * divider between two cards moves width between them, so the row always fills the strip. The grip along the
 * edge facing the work area sets the height of every card ({@value #HEIGHT}, none = the cards' usual height).
 * In a column (left or right edge, or a narrow detached window) the gap under each card sets that card's own
 * height ({@value #COLUMN_HEIGHT}); the column scrolls, so the cards do not share a fixed height. In a detached
 * grid the window's size sets the cells, and the numbers grow with them.
 * <p>
 * Every edit is undoable: the strip copies its settings node before an edit (a drag: at the press) and, if
 * the edit changed it, keeps the copy as a step on the console's undo timeline. Undo puts a copy back and
 * builds the cards afresh from it, since every setting of the strip lives in that node.
 * [tag:undo_timeline]
 */
public class TextGaugeStrip {
    private static final String GAUGE_CHANNEL = "channel";
    static final String SLOTS = "slots";
    static final int DEFAULT_COUNT = 8;
    static final int MIN_GAUGES = 1;
    static final int MAX_GAUGES = 16;
    static final String ADD_AFTER = "Add gauge after…";
    static final String REMOVE = "Remove gauge";
    private static final int GAP = 6;
    static final String WEIGHT = "weight";
    static final String HEIGHT = "height";
    static final String COLUMN_HEIGHT = "columnHeight";
    /** A detached window's lines as card counts in strip order, e.g. "7,1"; none = lines follow the width. */
    static final String WINDOW_LINES = "windowLines";
    static final String AUTO_LINES = "Automatic lines";
    /** Narrowest a card gets when a divider is dragged; its title is cut with an ellipsis before this. */
    static final int MIN_CARD_WIDTH = 90;
    static final int MAX_HEIGHT = 200;
    private static final int GRIP_HEIGHT = 6;
    static final String DIVIDER_TOOLTIP = "Drag to share width between these gauges; double-click to make them equal";
    static final String COLUMN_DIVIDER_TOOLTIP = "Drag to change this gauge's height; double-click for the usual height";
    static final String HEIGHT_TOOLTIP = "Drag to change the gauges' height; double-click for the usual height";
    /** Undo labels, as in "Undid: gauge moved"; the card's own edits are labelled in {@link TextGauge}. */
    static final String RESIZED = "gauge resized";
    static final String HEIGHT_CHANGED = "strip height changed";
    static final String MOVED = "gauge moved";
    static final String ADDED = "gauge added";
    static final String REMOVED = "gauge removed";
    static final String LINES_RESET = "automatic lines";
    /** Strip edits kept for undo; the oldest go first. */
    static final int UNDO_LIMIT = 15;

    private final UIContext uiContext;
    private final Node config;
    /** Pixels the pointer moves with the button held before a card lifts, so a click never moves it. */
    static final int DRAG_THRESHOLD = 5;
    private static final int MARKER_WIDTH = 3;
    private final JPanel content = new JPanel() {
        @Override
        protected void paintChildren(Graphics g) {
            super.paintChildren(g);
            paintDrag((Graphics2D) g);
        }
    };
    /** The card being moved, or null. */
    private Card dragged;
    /** Where the moved card would go, as an index before the move; -1 while the pointer is off the strip. */
    private int dropIndex = -1;
    /** In a detached grid: where the moved card would go, or null for nowhere (off the strip, or no change). */
    private LineDrop lineDrop;

    /**
     * A drop in a detached grid: before {@code position} on line {@code line} (the line's size = its end), or,
     * with {@code newLine}, alone on a new line right after line {@code line}.
     */
    static final class LineDrop {
        final int line;
        final int position;
        final boolean newLine;

        LineDrop(int line, int position, boolean newLine) {
            this.line = line;
            this.position = position;
            this.newLine = newLine;
        }
    }
    private final List<Card> cards = new ArrayList<>();
    private final AddTile addTile = new AddTile();
    private final List<Divider> dividers = new ArrayList<>();
    private final HeightGrip heightGrip = new HeightGrip();
    /** The grip sits above the row when the strip is docked at the bottom, so it faces the work area. */
    private boolean gripOnTop;
    private final MouseAdapter hoverTracker = new MouseAdapter() {
        @Override
        public void mouseEntered(MouseEvent e) {
            addTile.setStripHover(true);
        }

        @Override
        public void mouseExited(MouseEvent e) {
            Point p = SwingUtilities.convertPoint(e.getComponent(), e.getPoint(), content);
            addTile.setStripHover(content.contains(p));
        }
    };
    private Consumer<JPopupMenu> stripMenu = menu -> { };
    private boolean active;
    /** Column (side edge) rather than row; ignored while {@link #fitWidth} is set. */
    private boolean vertical;
    /** The detached window width the grid was fitted to, or -1 while docked. */
    private int fitWidth = -1;

    /** A copy of the strip's settings to go back to, and what changed since. */
    private static final class Step {
        final Node snapshot;
        final String label;
        final long stamp;

        Step(Node snapshot, String label, long stamp) {
            this.snapshot = snapshot;
            this.label = label;
            this.stamp = stamp;
        }
    }

    private final Deque<Step> undoSteps = new ArrayDeque<>();
    private final Deque<Step> redoSteps = new ArrayDeque<>();
    /** The settings at a drag's press, until its release records the drag; null between drags. */
    private Node dragStart;
    /** Set while an edit runs, so an edit made of other edits is recorded once. */
    private boolean recording;
    /** Null: the strip's steps count while it is on screen. */
    private Boolean undoAvailableForTests;
    private final UndoTimeline.Source undoSource = new UndoTimeline.Source() {
        @Override
        public long undoStamp() {
            return undoSteps.isEmpty() ? UndoTimeline.NONE : undoSteps.peek().stamp;
        }

        @Override
        public long redoStamp() {
            return redoSteps.isEmpty() ? UndoTimeline.NONE : redoSteps.peek().stamp;
        }

        @Override
        public String undo() {
            return step(undoSteps, redoSteps);
        }

        @Override
        public String redo() {
            return step(redoSteps, undoSteps);
        }

        @Override
        public boolean isAvailable() {
            return undoAvailableForTests != null ? undoAvailableForTests : content.isShowing();
        }
    };

    private static final class Card {
        final int id;
        final TextGauge gauge;

        Card(int id, TextGauge gauge) {
            this.id = id;
            this.gauge = gauge;
        }
    }

    public TextGaugeStrip(UIContext uiContext, Node config) {
        this.uiContext = uiContext;
        this.config = config;
        content.setOpaque(false);
        content.addMouseListener(hoverTracker);
        addTile.addMouseListener(hoverTracker);
        heightGrip.addMouseListener(hoverTracker);
        // a detached grid's cells follow the window, and the numbers follow the cells
        content.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                if (content.getLayout() instanceof GridCardsLayout) {
                    SwingUtilities.invokeLater(TextGaugeStrip.this::applyHeights);
                }
            }
        });
        addTile.addActionListener(e -> showCatalog(addTile, 0, addTile.getHeight(), cards.size()));

        createCards();
        setVertical(false);
        uiContext.undoTimeline.register(undoSource);
    }

    private void createCards() {
        List<String> defaults = getFrontPageDefaults(uiContext);
        for (int id : readSlots(config)) {
            String fallback = id < defaults.size() ? defaults.get(id) : defaults.get(defaults.size() - 1);
            cards.add(createCard(id, config.getChild(slotName(id)).getProperty(GAUGE_CHANNEL, fallback)));
        }
    }

    /** Runs {@code change} and, if it changed the strip's settings, keeps a step to undo it. */
    private void recordEdit(String label, Runnable change) {
        if (recording) {
            change.run();
            return;
        }
        Node before = NodeSnapshots.copy(config);
        recording = true;
        try {
            change.run();
        } finally {
            recording = false;
        }
        commit(before, label);
    }

    /** A drag starts: its release records it as one step. */
    private void beginDrag() {
        dragStart = NodeSnapshots.copy(config);
    }

    private void endDrag(String label) {
        if (dragStart != null) {
            commit(dragStart, label);
            dragStart = null;
        }
    }

    private void commit(Node before, String label) {
        if (NodeSnapshots.same(before, config)) {
            return;
        }
        undoSteps.push(new Step(before, label, uiContext.undoTimeline.edited()));
        while (undoSteps.size() > UNDO_LIMIT) {
            undoSteps.removeLast();
        }
        redoSteps.clear();
    }

    /** Goes back to the newest step of {@code from}, keeping the settings it leaves on {@code to}. */
    private String step(Deque<Step> from, Deque<Step> to) {
        Step step = from.poll();
        if (step == null) {
            return null;
        }
        to.push(new Step(NodeSnapshots.copy(config), step.label, uiContext.undoTimeline.stamp()));
        restore(step.snapshot);
        return step.label;
    }

    /** Puts {@code snapshot} back and builds the cards from it, as the strip would on start-up. */
    private void restore(Node snapshot) {
        dragStart = null;
        dragged = null;
        dropIndex = -1;
        lineDrop = null;
        for (Card card : cards) {
            card.gauge.destroy();
        }
        cards.clear();
        NodeSnapshots.restore(config, snapshot);
        createCards();
        relayout();
    }

    UndoTimeline.Source getUndoSourceForTests() {
        return undoSource;
    }

    void setUndoAvailableForTests(boolean available) {
        undoAvailableForTests = available;
    }

    private static String slotName(int id) {
        return "gauge_" + id;
    }

    /** The saved slot ids in strip order: 0 to 7 when none were saved, duplicates and bad entries dropped. */
    static List<Integer> readSlots(Node config) {
        List<Integer> ids = new ArrayList<>();
        String saved = config.getProperty(SLOTS, null);
        if (saved != null) {
            for (String part : saved.split(",")) {
                try {
                    int id = Integer.parseInt(part.trim());
                    if (id >= 0 && !ids.contains(id) && ids.size() < MAX_GAUGES) {
                        ids.add(id);
                    }
                } catch (NumberFormatException ignored) {
                    // skip
                }
            }
        }
        if (ids.isEmpty()) {
            for (int i = 0; i < DEFAULT_COUNT; i++) {
                ids.add(i);
            }
        }
        return ids;
    }

    private void saveSlots() {
        StringBuilder slots = new StringBuilder();
        for (Card card : cards) {
            if (slots.length() > 0) {
                slots.append(',');
            }
            slots.append(card.id);
        }
        config.setProperty(SLOTS, slots.toString());
    }

    private Card createCard(int id, String channel) {
        Node slot = config.getChild(slotName(id));
        TextGauge gauge = new TextGauge(uiContext, channel, slot, newName -> slot.setProperty(GAUGE_CHANNEL, newName));
        Card card = new Card(id, gauge);
        gauge.setStripMenu(menu -> stripMenu.accept(menu));
        gauge.setCardItems(() -> createCardItems(card));
        gauge.setEditRecorder(this::recordEdit);
        // in a detached grid the cell sets the number's size; a card built by undo or add gets its cell only
        // once laid out, after the window's own resize, so it follows its own size
        gauge.getContent().addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                if (content.getLayout() instanceof GridCardsLayout) {
                    gauge.fitHeight(gauge.getContent().getHeight());
                }
            }
        });
        gauge.getContent().addMouseListener(hoverTracker);
        MouseAdapter mover = new CardMover(card);
        gauge.getContent().addMouseListener(mover);
        gauge.getContent().addMouseMotionListener(mover);
        gauge.setActive(active);
        return card;
    }

    /** Drags a card to a new place: it lifts after {@link #DRAG_THRESHOLD} px and drops where the marker shows. */
    private double weightOf(Card card) {
        double weight = config.getChild(slotName(card.id)).getDoubleProperty(WEIGHT, 1);
        return weight > 0 && Double.isFinite(weight) ? weight : 1;
    }

    private void setWeight(Card card, double weight) {
        config.getChild(slotName(card.id)).setProperty(WEIGHT, weight);
    }

    /** The cards' height in a row: the saved height, never below their usual height. */
    int rowHeight() {
        int natural = naturalRowHeight();
        int saved = config.getIntProperty(HEIGHT, -1);
        return saved > 0 ? Math.max(natural, Math.min(MAX_HEIGHT, saved)) : natural;
    }

    /** Sets the height of every card in the row; {@code height} at or below their usual height means usual. */
    void setRowHeight(int height) {
        config.setProperty(HEIGHT, Math.min(MAX_HEIGHT, height));
        if (rowHeight() <= naturalRowHeight()) {
            config.getConfig().remove(HEIGHT);
        }
        applyHeights();
        content.revalidate();
        content.repaint();
    }

    private int naturalRowHeight() {
        int natural = 0;
        for (Card card : cards) {
            natural = Math.max(natural, card.gauge.getNaturalHeight());
        }
        return natural;
    }

    /** Grows each card's number to its height: the row's, the card's own in a column, the cell's in a grid. */
    private void applyHeights() {
        for (Card card : cards) {
            int height;
            if (isRow()) {
                height = rowHeight();
            } else if (isColumn()) {
                height = columnHeight(card);
            } else {
                height = card.gauge.getContent().getHeight();
            }
            card.gauge.fitHeight(height);
        }
    }

    /** A card's height in a column: its saved height, never below its usual height. */
    int columnHeight(Card card) {
        int natural = card.gauge.getNaturalHeight();
        int saved = config.getChild(slotName(card.id)).getIntProperty(COLUMN_HEIGHT, -1);
        return saved > 0 ? Math.max(natural, Math.min(MAX_HEIGHT, saved)) : natural;
    }

    /** Sets a card's height in a column; at or below its usual height means usual. */
    private void setColumnHeight(Card card, int height) {
        Node slot = config.getChild(slotName(card.id));
        if (height > card.gauge.getNaturalHeight()) {
            slot.setProperty(COLUMN_HEIGHT, Math.min(MAX_HEIGHT, height));
        } else {
            slot.getConfig().remove(COLUMN_HEIGHT);
        }
        card.gauge.fitHeight(columnHeight(card));
        content.revalidate();
        content.repaint();
    }

    int getColumnHeightForTests(int index) {
        return columnHeight(cards.get(index));
    }

    /**
     * Lays out a column: every card full width at its {@link #columnHeight}, a divider under each, then the
     * "+"; as tall as that adds up to, since a side strip scrolls.
     */
    private final class ColumnLayout implements LayoutManager {
        @Override
        public void addLayoutComponent(String name, Component comp) {
        }

        @Override
        public void removeLayoutComponent(Component comp) {
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            Insets in = parent.getInsets();
            int width = addTile.getPreferredSize().width;
            int height = addTile.getPreferredSize().height;
            for (Card card : cards) {
                width = Math.max(width, card.gauge.getContent().getPreferredSize().width);
                height += columnHeight(card) + GAP;
            }
            return new Dimension(in.left + in.right + width, in.top + in.bottom + height);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            return preferredLayoutSize(parent);
        }

        @Override
        public void layoutContainer(Container parent) {
            Insets in = parent.getInsets();
            int width = parent.getWidth() - in.left - in.right;
            int y = in.top;
            for (int i = 0; i < cards.size(); i++) {
                Card card = cards.get(i);
                int height = columnHeight(card);
                card.gauge.getContent().setBounds(in.left, y, width, height);
                y += height;
                if (i < dividers.size()) {
                    dividers.get(i).setBounds(in.left, y, width, GAP);
                }
                y += GAP;
            }
            addTile.setBounds(in.left, y, width, addTile.getPreferredSize().height);
        }
    }

    private boolean isRow() {
        return content.getLayout() instanceof RowLayout;
    }

    /** Places the height grip on the row's top edge (docked at the bottom) or its bottom edge. */
    public void setGripOnTop(boolean gripOnTop) {
        if (this.gripOnTop != gripOnTop) {
            this.gripOnTop = gripOnTop;
            heightGrip.repaint();
            content.revalidate();
        }
    }

    /**
     * Lays out a row: dividers, the gap before the "+" and the "+" keep their widths, the cards share the rest
     * by weight (none narrower than {@link #MIN_CARD_WIDTH} while there is room), all at {@link #rowHeight};
     * the height grip runs along the whole top or bottom edge.
     */
    private final class RowLayout implements LayoutManager {
        @Override
        public void addLayoutComponent(String name, Component comp) {
        }

        @Override
        public void removeLayoutComponent(Component comp) {
        }

        private int fixedWidth() {
            return dividers.size() * GAP + GAP + addTile.getPreferredSize().width;
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            Insets in = parent.getInsets();
            int width = fixedWidth();
            for (Card card : cards) {
                width += Math.max(MIN_CARD_WIDTH, card.gauge.getContent().getPreferredSize().width);
            }
            return new Dimension(in.left + in.right + width, in.top + in.bottom + rowHeight() + GRIP_HEIGHT);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            Insets in = parent.getInsets();
            return new Dimension(in.left + in.right + fixedWidth() + cards.size() * MIN_CARD_WIDTH / 2,
                in.top + in.bottom + rowHeight() + GRIP_HEIGHT);
        }

        @Override
        public void layoutContainer(Container parent) {
            Insets in = parent.getInsets();
            int width = parent.getWidth() - in.left - in.right;
            int height = rowHeight();
            int rowY = in.top + (gripOnTop ? GRIP_HEIGHT : 0);
            heightGrip.setBounds(in.left, gripOnTop ? in.top : rowY + height, width, GRIP_HEIGHT);
            int[] widths = shareWidths(width - fixedWidth());
            int x = in.left;
            for (int i = 0; i < cards.size(); i++) {
                cards.get(i).gauge.getContent().setBounds(x, rowY, widths[i], height);
                x += widths[i];
                if (i < dividers.size()) {
                    dividers.get(i).setBounds(x, rowY, GAP, height);
                    x += GAP;
                }
            }
            x += GAP;
            addTile.setBounds(x, rowY, addTile.getPreferredSize().width, height);
        }
    }

    /** Splits {@code space} between the cards by weight, raising any below {@link #MIN_CARD_WIDTH} while it fits. */
    int[] shareWidths(int space) {
        return shareWidths(cards, space);
    }

    /** As {@link #shareWidths(int)} for {@code row}, one row of a detached grid. */
    private int[] shareWidths(List<Card> row, int space) {
        int n = row.size();
        int[] widths = new int[n];
        boolean[] atMin = new boolean[n];
        boolean changed = true;
        while (changed) {
            changed = false;
            double weight = 0;
            int left = space;
            for (int i = 0; i < n; i++) {
                if (atMin[i]) {
                    left -= MIN_CARD_WIDTH;
                } else {
                    weight += weightOf(row.get(i));
                }
            }
            for (int i = 0; i < n; i++) {
                if (!atMin[i]) {
                    widths[i] = weight > 0 ? (int) (left * weightOf(row.get(i)) / weight) : 0;
                    if (widths[i] < MIN_CARD_WIDTH && left > 0 && (n - countOf(atMin)) * MIN_CARD_WIDTH <= left) {
                        atMin[i] = true;
                        widths[i] = MIN_CARD_WIDTH;
                        changed = true;
                    }
                }
            }
        }
        // rounding leftovers go to the last card, so the row ends flush with the "+"
        int used = 0;
        for (int w : widths) {
            used += w;
        }
        if (n > 0 && space > used) {
            widths[n - 1] += space - used;
        }
        return widths;
    }

    private static int countOf(boolean[] flags) {
        int count = 0;
        for (boolean flag : flags) {
            if (flag) {
                count++;
            }
        }
        return count;
    }

    /**
     * The gap after a card. In a row: dragging it moves width from the card to its right-hand neighbour
     * (neither below {@link #MIN_CARD_WIDTH}), double-clicking makes them equal. In a column: dragging it sets
     * the card's height, double-clicking restores the usual one. Shows a line while hovered or dragged.
     */
    private final class Divider extends JComponent {
        private final Card left;
        private final boolean column;
        private int pressY;
        private int startHeight;
        private boolean hot;
        private int pressX;
        private int leftWidth;
        private int rightWidth;
        private double leftWeight;
        private double rightWeight;

        Divider(Card left, boolean column) {
            this.left = left;
            this.column = column;
            setToolTipText(column ? COLUMN_DIVIDER_TOOLTIP : DIVIDER_TOOLTIP);
            setCursor(Cursor.getPredefinedCursor(column ? Cursor.N_RESIZE_CURSOR : Cursor.E_RESIZE_CURSOR));
            MouseAdapter mouse = new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    setHot(true);
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    if ((e.getModifiersEx() & MouseEvent.BUTTON1_DOWN_MASK) == 0) {
                        setHot(false);
                    }
                }

                @Override
                public void mousePressed(MouseEvent e) {
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        beginDrag();
                        if (column) {
                            pressY = e.getYOnScreen();
                            startHeight = columnHeight(Divider.this.left);
                        } else {
                            start(SwingUtilities.convertPoint(Divider.this, e.getPoint(), content).x);
                        }
                    }
                }

                @Override
                public void mouseDragged(MouseEvent e) {
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        if (column) {
                            setColumnHeight(Divider.this.left, startHeight + e.getYOnScreen() - pressY);
                        } else {
                            dragTo(SwingUtilities.convertPoint(Divider.this, e.getPoint(), content).x);
                        }
                    }
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    setHot(contains(e.getPoint()));
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        endDrag(RESIZED);
                    }
                }

                @Override
                public void mouseClicked(MouseEvent e) {
                    if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 2) {
                        recordEdit(RESIZED, () -> {
                            if (column) {
                                setColumnHeight(Divider.this.left, 0);
                            } else {
                                equalize();
                            }
                        });
                    }
                }
            };
            addMouseListener(mouse);
            addMouseMotionListener(mouse);
            addMouseListener(hoverTracker);
        }

        private Card right() {
            int index = cards.indexOf(left);
            return index >= 0 && index + 1 < cards.size() ? cards.get(index + 1) : null;
        }

        void start(int x) {
            Card right = right();
            if (right == null) {
                return;
            }
            pressX = x;
            leftWidth = left.gauge.getContent().getWidth();
            rightWidth = right.gauge.getContent().getWidth();
            leftWeight = weightOf(left);
            rightWeight = weightOf(right);
        }

        void dragTo(int x) {
            Card right = right();
            int pair = leftWidth + rightWidth;
            if (right == null || pair <= 2 * MIN_CARD_WIDTH) {
                return;
            }
            int newLeft = Math.max(MIN_CARD_WIDTH, Math.min(pair - MIN_CARD_WIDTH, leftWidth + x - pressX));
            double weights = leftWeight + rightWeight;
            setWeight(left, weights * newLeft / pair);
            setWeight(right, weights * (pair - newLeft) / pair);
            content.revalidate();
            content.repaint();
        }

        void equalize() {
            Card right = right();
            if (right == null) {
                return;
            }
            double half = (weightOf(left) + weightOf(right)) / 2;
            setWeight(left, half);
            setWeight(right, half);
            content.revalidate();
            content.repaint();
        }

        private void setHot(boolean hot) {
            if (this.hot != hot) {
                this.hot = hot;
                repaint();
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (!hot) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(GaugeStyle.stripHandle());
                if (column) {
                    g2.fillRoundRect(4, getHeight() / 2 - 1, Math.max(0, getWidth() - 8), 2, 2, 2);
                } else {
                    g2.fillRoundRect(getWidth() / 2 - 1, 4, 2, Math.max(0, getHeight() - 8), 2, 2);
                }
            } finally {
                g2.dispose();
            }
        }
    }

    /** The row's edge facing the work area: dragging it sets every card's height, double-click the usual one. */
    private final class HeightGrip extends JComponent {
        private boolean hot;
        private int pressY;
        private int startHeight;

        HeightGrip() {
            setToolTipText(HEIGHT_TOOLTIP);
            setCursor(Cursor.getPredefinedCursor(Cursor.N_RESIZE_CURSOR));
            MouseAdapter mouse = new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    setHot(true);
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    if ((e.getModifiersEx() & MouseEvent.BUTTON1_DOWN_MASK) == 0) {
                        setHot(false);
                    }
                }

                @Override
                public void mousePressed(MouseEvent e) {
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        beginDrag();
                        start(e.getYOnScreen());
                    }
                }

                @Override
                public void mouseDragged(MouseEvent e) {
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        dragTo(e.getYOnScreen());
                    }
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    setHot(contains(e.getPoint()));
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        endDrag(HEIGHT_CHANGED);
                    }
                }

                @Override
                public void mouseClicked(MouseEvent e) {
                    if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 2) {
                        recordEdit(HEIGHT_CHANGED, () -> setRowHeight(0));
                    }
                }
            };
            addMouseListener(mouse);
            addMouseMotionListener(mouse);
        }

        void start(int y) {
            pressY = y;
            startHeight = rowHeight();
        }

        void dragTo(int y) {
            // away from the work area shrinks: up for a top strip, down for a bottom one
            int delta = gripOnTop ? pressY - y : y - pressY;
            setRowHeight(startHeight + delta);
        }

        private void setHot(boolean hot) {
            if (this.hot != hot) {
                this.hot = hot;
                repaint();
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (!hot) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setColor(GaugeStyle.stripHandle());
                g2.fillRect(0, getHeight() / 2 - 1, getWidth(), 2);
            } finally {
                g2.dispose();
            }
        }
    }

    JComponent getDividerForTests(int index) {
        return dividers.get(index);
    }

    JComponent getHeightGripForTests() {
        return heightGrip;
    }

    private final class CardMover extends MouseAdapter {
        private final Card card;
        private Point pressed;

        CardMover(Card card) {
            this.card = card;
        }

        @Override
        public void mousePressed(MouseEvent e) {
            pressed = SwingUtilities.isLeftMouseButton(e) ? e.getPoint() : null;
        }

        @Override
        public void mouseDragged(MouseEvent e) {
            if (pressed == null) {
                return;
            }
            Point inStrip = SwingUtilities.convertPoint(e.getComponent(), e.getPoint(), content);
            if (dragged == null) {
                if (pressed.distance(e.getPoint()) < DRAG_THRESHOLD) {
                    return;
                }
                dragged = card;
                content.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
                card.gauge.getContent().setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
            }
            if (isGrid()) {
                lineDrop = lineDropAt(inStrip);
            } else {
                dropIndex = dropIndexAt(inStrip);
            }
            content.repaint();
        }

        @Override
        public void mouseReleased(MouseEvent e) {
            pressed = null;
            if (dragged != card) {
                return;
            }
            int from = cards.indexOf(card);
            int to = dropIndex;
            LineDrop drop = lineDrop;
            dragged = null;
            dropIndex = -1;
            lineDrop = null;
            content.setCursor(null);
            card.gauge.getContent().setCursor(null);
            if (drop != null) {
                recordEdit(MOVED, () -> applyLineDrop(card, drop));
            } else if (to >= 0) {
                move(from, to);
            }
            content.repaint();
        }
    }

    /**
     * The index the dragged card would be dropped before, from the pointer in strip coordinates: cards in
     * reading order, a column by height alone. -1 when the pointer is off the strip, so a drop there cancels.
     */
    int dropIndexAt(Point p) {
        if (!new Rectangle(content.getSize()).contains(p)) {
            return -1;
        }
        boolean column = isColumn();
        for (int i = 0; i < cards.size(); i++) {
            Rectangle b = cards.get(i).gauge.getContent().getBounds();
            if (column) {
                if (p.y < b.y + b.height / 2) {
                    return i;
                }
            } else if (p.y < b.y || p.y < b.y + b.height && p.x < b.x + b.width / 2) {
                return i;
            }
        }
        return cards.size();
    }

    /** Moves the card at {@code from} to sit before the card now at {@code to}; dropping in place changes nothing. */
    void move(int from, int to) {
        if (from < 0 || from >= cards.size() || to < 0 || to > cards.size() || to == from || to == from + 1) {
            return;
        }
        recordEdit(MOVED, () -> {
            Card card = cards.remove(from);
            cards.add(to > from ? to - 1 : to, card);
            saveSlots();
            relayout();
        });
    }

    /** Fades the lifted card and draws the gold line where it would drop. */
    private void paintDrag(Graphics2D graphics) {
        if (dragged == null) {
            return;
        }
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Rectangle lifted = dragged.gauge.getContent().getBounds();
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.55f));
            g.setColor(TuningStyle.barBackground());
            g.fillRoundRect(lifted.x, lifted.y, lifted.width, lifted.height, TuningStyle.ARC, TuningStyle.ARC);
            g.setComposite(AlphaComposite.SrcOver);
            Rectangle marker = markerBounds();
            if (marker != null) {
                g.setColor(GaugeStyle.stripHandle());
                g.fillRoundRect(marker.x, marker.y, marker.width, marker.height, MARKER_WIDTH, MARKER_WIDTH);
            }
        } finally {
            g.dispose();
        }
    }

    /** The drop line between two cards (or after the last), centred in the gap; null for no move. */
    Rectangle markerBounds() {
        if (isGrid()) {
            return lineMarkerBounds();
        }
        int from = cards.indexOf(dragged);
        if (dropIndex < 0 || dropIndex == from || dropIndex == from + 1) {
            return null;
        }
        boolean after = dropIndex == cards.size();
        Rectangle b = cards.get(after ? dropIndex - 1 : dropIndex).gauge.getContent().getBounds();
        if (isColumn()) {
            int y = (after ? b.y + b.height + GAP / 2 : b.y - GAP / 2) - MARKER_WIDTH / 2;
            return new Rectangle(b.x, Math.max(0, y), b.width, MARKER_WIDTH);
        }
        int x = (after ? b.x + b.width + GAP / 2 : b.x - GAP / 2) - MARKER_WIDTH / 2;
        return new Rectangle(Math.max(0, x), b.y, MARKER_WIDTH, b.height);
    }

    private boolean isGrid() {
        return content.getLayout() instanceof GridCardsLayout;
    }

    /** Width the detached grid's cards share: the strip less the "+" column. */
    private int gridWidth(int stripWidth) {
        Insets in = content.getInsets();
        return stripWidth - in.left - in.right - addTile.getPreferredSize().width - GAP;
    }

    /** The saved window lines as card counts, or null when none are saved or they no longer add up. */
    List<Integer> savedLineSizes() {
        String saved = config.getProperty(WINDOW_LINES, null);
        if (saved == null || saved.isEmpty()) {
            return null;
        }
        List<Integer> sizes = new ArrayList<>();
        int total = 0;
        for (String part : saved.split(",")) {
            try {
                int size = Integer.parseInt(part.trim());
                if (size < 1) {
                    return null;
                }
                sizes.add(size);
                total += size;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return total == cards.size() ? sizes : null;
    }

    private void saveLineSizes(List<Integer> sizes) {
        StringBuilder text = new StringBuilder();
        for (int size : sizes) {
            if (text.length() > 0) {
                text.append(',');
            }
            text.append(size);
        }
        config.setProperty(WINDOW_LINES, text.toString());
    }

    /** Whether every saved line fits {@code gridWidth} with no card under {@link #MIN_CARD_WIDTH}. */
    private static boolean linesFit(List<Integer> sizes, int gridWidth) {
        for (int size : sizes) {
            if (size * MIN_CARD_WIDTH + (size - 1) * GAP > gridWidth) {
                return false;
            }
        }
        return true;
    }

    /**
     * The detached grid's lines for {@code gridWidth}: the user's own while they fit, otherwise as many cards
     * to a line as fit, so a narrow window never cuts a card.
     */
    private List<List<Card>> lines(int gridWidth) {
        List<Integer> sizes = savedLineSizes();
        if (sizes == null || !linesFit(sizes, gridWidth)) {
            int columns = columnsFor(gridWidth, cards.size());
            sizes = new ArrayList<>();
            for (int left = cards.size(); left > 0; left -= columns) {
                sizes.add(Math.min(columns, left));
            }
        }
        List<List<Card>> lines = new ArrayList<>();
        int first = 0;
        for (int size : sizes) {
            lines.add(new ArrayList<>(cards.subList(first, first + size)));
            first += size;
        }
        return lines;
    }

    /**
     * Where a card dragged in a detached grid would drop: the line under the pointer, before the first card
     * whose middle is right of it; the bottom band of a line (a fifth of it, at most 24 px) starts a new line
     * after it. Null off the strip or when the drop changes nothing.
     */
    LineDrop lineDropAt(Point p) {
        if (dragged == null || !new Rectangle(content.getSize()).contains(p)) {
            return null;
        }
        List<List<Card>> lines = lines(gridWidth(content.getWidth()));
        LineDrop drop = null;
        for (int l = 0; l < lines.size() && drop == null; l++) {
            List<Card> line = lines.get(l);
            Rectangle first = line.get(0).gauge.getContent().getBounds();
            int bottom = first.y + first.height;
            boolean lastLine = l == lines.size() - 1;
            if (p.y > bottom + GAP / 2 && !lastLine) {
                continue;
            }
            int band = Math.min(24, first.height / 5);
            if (p.y >= bottom - band) {
                drop = new LineDrop(l, line.size(), true);
            } else {
                int position = line.size();
                for (int k = 0; k < line.size(); k++) {
                    Rectangle b = line.get(k).gauge.getContent().getBounds();
                    if (p.x < b.x + b.width / 2) {
                        position = k;
                        break;
                    }
                }
                drop = new LineDrop(l, position, false);
            }
        }
        return drop != null && arrangeAfterDrop(lines, dragged, drop) != null ? drop : null;
    }

    /** The lines after dropping {@code card}, or null when that changes nothing. */
    private static List<List<Card>> arrangeAfterDrop(List<List<Card>> lines, Card card, LineDrop drop) {
        List<List<Card>> result = new ArrayList<>();
        for (List<Card> line : lines) {
            result.add(new ArrayList<>(line));
        }
        List<Card> target = result.get(drop.line);
        Card before = !drop.newLine && drop.position < target.size() ? target.get(drop.position) : null;
        if (drop.newLine) {
            List<Card> fresh = new ArrayList<>();
            fresh.add(card);
            result.add(drop.line + 1, fresh);
            for (List<Card> line : result) {
                if (line != fresh) {
                    line.remove(card);
                }
            }
        } else if (before == card) {
            return null;
        } else {
            for (List<Card> line : result) {
                line.remove(card);
            }
            target.add(before == null ? target.size() : target.indexOf(before), card);
        }
        result.removeIf(List::isEmpty);
        return result.equals(lines) ? null : result;
    }

    /** Puts {@code card} where {@code drop} says and keeps these lines for the window. */
    private void applyLineDrop(Card card, LineDrop drop) {
        List<List<Card>> after = arrangeAfterDrop(lines(gridWidth(content.getWidth())), card, drop);
        if (after == null) {
            return;
        }
        cards.clear();
        List<Integer> sizes = new ArrayList<>();
        for (List<Card> line : after) {
            cards.addAll(line);
            sizes.add(line.size());
        }
        saveLineSizes(sizes);
        saveSlots();
        relayout();
    }

    /** The drop line in a detached grid: in the gap before a card, after a line's last card, or under a line. */
    private Rectangle lineMarkerBounds() {
        if (lineDrop == null) {
            return null;
        }
        List<List<Card>> lines = lines(gridWidth(content.getWidth()));
        if (lineDrop.line >= lines.size()) {
            return null;
        }
        List<Card> line = lines.get(lineDrop.line);
        Rectangle first = line.get(0).gauge.getContent().getBounds();
        if (lineDrop.newLine) {
            Insets in = content.getInsets();
            int y = Math.min(content.getHeight() - MARKER_WIDTH, first.y + first.height + GAP / 2 - MARKER_WIDTH / 2);
            return new Rectangle(in.left, y, gridWidth(content.getWidth()), MARKER_WIDTH);
        }
        boolean after = lineDrop.position >= line.size();
        Rectangle b = line.get(after ? line.size() - 1 : lineDrop.position).gauge.getContent().getBounds();
        int x = (after ? b.x + b.width + GAP / 2 : b.x - GAP / 2) - MARKER_WIDTH / 2;
        return new Rectangle(Math.max(0, x), b.y, MARKER_WIDTH, b.height);
    }

    /** The cards stand in one column: at a side edge or in a narrow detached window. */
    private boolean isColumn() {
        return content.getLayout() instanceof ColumnLayout;
    }

    private List<JMenuItem> createCardItems(Card card) {
        JMenuItem add = new JMenuItem(ADD_AFTER);
        add.setEnabled(cards.size() < MAX_GAUGES);
        add.setToolTipText(add.isEnabled() ? "Pick a gauge to place right after this one"
            : "The strip holds at most " + MAX_GAUGES + " gauges");
        JComponent anchor = card.gauge.getContent();
        add.addActionListener(e -> showCatalog(anchor, 0, anchor.getHeight(), cards.indexOf(card) + 1));

        JMenuItem remove = new JMenuItem(REMOVE);
        remove.setEnabled(cards.size() > MIN_GAUGES);
        remove.setToolTipText(remove.isEnabled() ? "Take this gauge out of the strip"
            : "The strip keeps at least one gauge; View > Tuning Gauges hides it");
        remove.addActionListener(e -> remove(cards.indexOf(card)));

        List<JMenuItem> items = new ArrayList<>();
        items.add(add);
        items.add(remove);
        if (isGrid() && savedLineSizes() != null) {
            JMenuItem auto = new JMenuItem(AUTO_LINES);
            auto.setToolTipText("Forget your own lines; fit as many gauges to a line as the window's width allows");
            auto.addActionListener(e -> recordEdit(LINES_RESET, () -> {
                config.getConfig().remove(WINDOW_LINES);
                relayout();
            }));
            items.add(auto);
        }
        return items;
    }

    /** The gauge catalog under {@code invoker}; the picked gauge goes in at {@code index}. */
    private void showCatalog(JComponent invoker, int x, int y, int index) {
        JPopupMenu pm = new JPopupMenu();
        TextGauge.addCatalog(pm, uiContext, gauge -> add(index, gauge.getName()));
        if (pm.getComponentCount() == 0) {
            pm.add(new JMenuItem("Gauges are listed once the ECU definition is loaded")).setEnabled(false);
        }
        pm.show(invoker, x, y);
    }

    /** Adds a card showing {@code channel} at {@code index}; does nothing once the strip is full. */
    void add(int index, String channel) {
        if (cards.size() < MAX_GAUGES) {
            recordEdit(ADDED, () -> addNow(index, channel));
        }
    }

    private void addNow(int index, String channel) {
        int id = 0;
        while (hasSlot(id)) {
            id++;
        }
        Node slot = config.getChild(slotName(id));
        // a slot used by a removed card starts afresh
        slot.getConfig().clear();
        slot.setProperty(GAUGE_CHANNEL, channel);
        int at = Math.max(0, Math.min(index, cards.size()));
        List<Integer> lines = savedLineSizes();
        cards.add(at, createCard(id, channel));
        if (lines != null) {
            // the new card joins the line of the card it follows
            int line = lineOf(lines, Math.max(0, at - 1));
            lines.set(line, lines.get(line) + 1);
            saveLineSizes(lines);
        }
        saveSlots();
        relayout();
    }

    /** Removes the card at {@code index} and forgets its settings; the last card stays. */
    void remove(int index) {
        if (cards.size() > MIN_GAUGES && index >= 0 && index < cards.size()) {
            recordEdit(REMOVED, () -> removeNow(index));
        }
    }

    private void removeNow(int index) {
        List<Integer> lines = savedLineSizes();
        Card card = cards.remove(index);
        if (lines != null) {
            int line = lineOf(lines, index);
            lines.set(line, lines.get(line) - 1);
            lines.removeIf(size -> size == 0);
            saveLineSizes(lines);
        }
        card.gauge.destroy();
        config.getChild(slotName(card.id)).getConfig().clear();
        saveSlots();
        relayout();
    }

    /** The line, of {@code sizes}, holding the card at {@code index}. */
    private static int lineOf(List<Integer> sizes, int index) {
        int end = 0;
        for (int line = 0; line < sizes.size(); line++) {
            end += sizes.get(line);
            if (index < end) {
                return line;
            }
        }
        return Math.max(0, sizes.size() - 1);
    }

    private boolean hasSlot(int id) {
        for (Card card : cards) {
            if (card.id == id) {
                return true;
            }
        }
        return false;
    }

    int getGaugeCountForTests() {
        return cards.size();
    }

    TextGauge getGaugeForTests(int index) {
        return cards.get(index).gauge;
    }

    AbstractButton getAddButtonForTests() {
        return addTile;
    }

    private void relayout() {
        if (fitWidth >= 0) {
            fitWidth(fitWidth);
        } else {
            setVertical(vertical);
        }
    }

    /**
     * Lays the gauges out in a row (top or bottom edge) or a column (left or right edge). In a column each
     * gauge keeps the height it has in the row.
     */
    public void setVertical(boolean vertical) {
        this.vertical = vertical;
        fitWidth = -1;
        content.removeAll();
        dividers.clear();
        if (vertical) {
            content.setLayout(new ColumnLayout());
            content.setBorder(BorderFactory.createEmptyBorder());
            for (Card card : cards) {
                card.gauge.getContent().setMaximumSize(null);
                content.add(card.gauge.getContent());
                Divider divider = new Divider(card, true);
                dividers.add(divider);
                content.add(divider);
            }
            applyHeights();
        } else {
            content.setLayout(new RowLayout());
            content.setBorder(BorderFactory.createEmptyBorder(4, 6, 0, 6));
            applyHeights();
            for (int i = 0; i < cards.size(); i++) {
                Card card = cards.get(i);
                card.gauge.getContent().setMaximumSize(null);
                content.add(card.gauge.getContent());
                if (i < cards.size() - 1) {
                    Divider divider = new Divider(card, false);
                    dividers.add(divider);
                    content.add(divider);
                }
            }
            content.add(heightGrip);
        }
        addTile.setVertical(vertical);
        content.add(addTile);
        content.revalidate();
        content.repaint();
    }

    private static List<String> getFrontPageDefaults(UIContext uiContext) {
        IniFileModel ini = uiContext.iniFileState.getIniFileModel();
        if (ini != null) {
            FrontPageModel frontPage = ini.getFrontPage();
            if (frontPage != null && !frontPage.getGaugeNames().isEmpty()) {
                List<String> result = new ArrayList<>(frontPage.getGaugeNames());
                while (result.size() < DEFAULT_COUNT) {
                    result.add(result.get(result.size() - 1));
                }
                return result.subList(0, DEFAULT_COUNT);
            }
        }
        return FALLBACK_GAUGES;
    }

    private static final List<String> FALLBACK_GAUGES = List.of(
        "RPMGauge", "CLTGauge", "TPSGauge", "MAPGauge",
        "afr1Gauge", "VBattGauge", "dwellGauge", "correctedIgnAdvGauge"
    );

    /** The width a gauge needs in a grid so its title and value read well. */
    static final int GRID_GAUGE_WIDTH = 150;

    /** How many of {@code count} gauges fit side by side in {@code width}: one to all of them. */
    static int columnsFor(int width, int count) {
        return Math.max(1, Math.min(count, (width + GAP) / (GRID_GAUGE_WIDTH + GAP)));
    }

    /**
     * Lays the gauges out for a detached strip's window {@code width} wide: as many columns as fit, one
     * column stacking them as at a side edge. Adding or removing a gauge refits to the same width.
     */
    public void fitWidth(int width) {
        // the "+" keeps a slim column of its own at the right, as at the end of a row
        int gridWidth = width - addTile.getPreferredSize().width - GAP;
        List<Integer> saved = savedLineSizes();
        int columns = saved != null && linesFit(saved, gridWidth) ? Math.max(2, cards.size())
            : columnsFor(gridWidth, cards.size());
        if (columns <= 1) {
            setVertical(true);
        } else {
            content.removeAll();
            dividers.clear();
            content.setLayout(new GridCardsLayout());
            content.setBorder(BorderFactory.createEmptyBorder());
            for (int i = 0; i < cards.size(); i++) {
                Card card = cards.get(i);
                card.gauge.getContent().setMaximumSize(null);
                content.add(card.gauge.getContent());
                if (i < cards.size() - 1) {
                    Divider divider = new Divider(card, false);
                    dividers.add(divider);
                    content.add(divider);
                }
            }
            addTile.setVertical(false);
            content.add(addTile);
            applyHeights();
            content.revalidate();
            content.repaint();
        }
        fitWidth = width;
    }

    /**
     * A detached window's grid: {@code columns} cards to a row, filling the space left of the "+", which runs
     * the full height at the right, so it never takes a card's cell or a row of its own. The rows share the
     * height equally; within a row the cards share its width by weight, as in a docked row, with a divider
     * between neighbours on the same row (none at a row's end).
     */
    private final class GridCardsLayout implements LayoutManager {

        @Override
        public void addLayoutComponent(String name, Component comp) {
        }

        @Override
        public void removeLayoutComponent(Component comp) {
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            Insets in = parent.getInsets();
            int cellWidth = 0;
            int cellHeight = 0;
            for (Card card : cards) {
                cellWidth = Math.max(cellWidth, card.gauge.getContent().getPreferredSize().width);
                // the usual height, not the preferred one: a number grown to its cell would otherwise raise
                // the window's strip height, the cells and the number again, without end
                cellHeight = Math.max(cellHeight, card.gauge.getNaturalHeight());
            }
            List<List<Card>> lines = lines(gridWidth(parent.getWidth()));
            int rows = Math.max(1, lines.size());
            int columns = 1;
            for (List<Card> line : lines) {
                columns = Math.max(columns, line.size());
            }
            return new Dimension(in.left + in.right + columns * cellWidth + (columns - 1) * GAP + GAP
                + addTile.getPreferredSize().width, in.top + in.bottom + rows * cellHeight + (rows - 1) * GAP);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            return preferredLayoutSize(parent);
        }

        @Override
        public void layoutContainer(Container parent) {
            Insets in = parent.getInsets();
            int width = parent.getWidth() - in.left - in.right;
            int height = parent.getHeight() - in.top - in.bottom;
            int tileWidth = addTile.getPreferredSize().width;
            int gridWidth = width - tileWidth - GAP;
            List<List<Card>> lines = lines(gridWidth);
            int rows = Math.max(1, lines.size());
            int cellHeight = Math.max(0, (height - (rows - 1) * GAP) / rows);
            int first = 0;
            for (int row = 0; row < lines.size(); row++) {
                List<Card> rowCards = lines.get(row);
                int[] widths = shareWidths(rowCards, gridWidth - (rowCards.size() - 1) * GAP);
                int x = in.left;
                int y = in.top + row * (cellHeight + GAP);
                for (int k = 0; k < rowCards.size(); k++) {
                    int i = first + k;
                    rowCards.get(k).gauge.getContent().setBounds(x, y, widths[k], cellHeight);
                    x += widths[k];
                    if (i < dividers.size()) {
                        Divider divider = dividers.get(i);
                        boolean rowEnd = k == rowCards.size() - 1;
                        divider.setVisible(!rowEnd);
                        divider.setBounds(x, y, rowEnd ? 0 : GAP, cellHeight);
                    }
                    x += GAP;
                }
                first += rowCards.size();
            }
            addTile.setBounds(in.left + width - tileWidth, in.top, tileWidth, height);
        }
    }

    public JPanel getContent() {
        return content;
    }

    /** Adds the strip's Position and Hide items to every gauge's right-click menu. */
    public void setStripMenu(Consumer<JPopupMenu> stripMenu) {
        this.stripMenu = stripMenu;
    }

    public void setActive(boolean active) {
        this.active = active;
        for (Card card : cards) {
            card.gauge.setActive(active);
        }
    }

    public void destroy() {
        uiContext.undoTimeline.unregister(undoSource);
        for (Card card : cards) {
            card.gauge.destroy();
        }
        cards.clear();
    }

    /**
     * The "+" at the end of the strip that adds a gauge: faint until the pointer is over the strip, so the
     * strip stays calm while tuning.
     */
    private static final class AddTile extends JButton {
        private static final int SIZE = 28;
        private boolean stripHover;
        private boolean vertical;

        AddTile() {
            setToolTipText("Add gauge");
            getAccessibleContext().setAccessibleName("Add gauge");
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setRolloverEnabled(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }

        void setStripHover(boolean stripHover) {
            if (this.stripHover != stripHover) {
                this.stripHover = stripHover;
                repaint();
            }
        }

        void setVertical(boolean vertical) {
            this.vertical = vertical;
            setMaximumSize(vertical ? new Dimension(Integer.MAX_VALUE, SIZE) : new Dimension(SIZE, Integer.MAX_VALUE));
            revalidate();
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(SIZE, SIZE);
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            boolean over = getModel().isRollover();
            if (!over && !stripHover) {
                // a hint of the tile, so it can still be found
                paintTile(g, 0.25f, TuningStyle.muted());
            } else {
                paintTile(g, 1f, over ? GaugeStyle.stripHandle() : TuningStyle.muted());
            }
        }

        private void paintTile(Graphics g, float alpha, Color color) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
                g2.setColor(color);
                g2.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 10f,
                    new float[]{3f, 3f}, 0f));
                g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, TuningStyle.ARC, TuningStyle.ARC);
                g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                int cx = getWidth() / 2;
                int cy = getHeight() / 2;
                int arm = 5;
                g2.drawLine(cx - arm, cy, cx + arm, cy);
                g2.drawLine(cx, cy - arm, cx, cy + arm);
            } finally {
                g2.dispose();
            }
        }
    }
}
