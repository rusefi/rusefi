package com.rusefi.ui;

import com.opensr5.ini.GaugeModel;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.widgets.GaugeMenuLabel;
import com.rusefi.ui.widgets.GaugeDisplayKind;
import com.rusefi.ui.widgets.GaugeStyle;
import com.rusefi.ui.widgets.tune.TuningToolbarWidget;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

/**
 * The gauges of the free layout and their editor.
 * <p>
 * Gauges are kept bottom to top, matching their {@code free_N} order in the configuration.
 * While editing, a transparent overlay above every gauge takes all mouse and key input:
 * drag to move, drag the corner handle to resize, click the cross to remove. Gauges never
 * see those clicks, so editing cannot change a gauge by accident. The overlay lives inside
 * the gauge area rather than on the frame's glass pane, which other console code owns.
 * <p>
 * Each arranging session keeps an undo history of whole free-layout snapshots; a drag is one step.
 */
final class FreeGaugeArea {
    /** Edits snap to this fraction of the gauge area. */
    static final double SNAP = 0.01;
    /** Smallest size reachable by resizing, as a fraction of the gauge area. */
    static final double MIN_EDIT_SIZE = 0.05;
    /** Width of a newly added gauge, as a fraction of the gauge area. */
    static final double NEW_GAUGE_WIDTH = 0.25;
    /** How far a duplicated or pasted gauge sits from the one it copies, as a fraction of the gauge area. */
    static final double COPY_OFFSET = 0.03;
    static final int HANDLE = 14;
    static final int CLOSE = 20;
    static final int MAX_HISTORY = 100;
    static final String LAYOUT_UNDO = "layoutUndo";
    static final String LAYOUT_REDO = "layoutRedo";

    private final UIContext uiContext;
    private final Node config;
    private final FreeGaugeLayout layout = new FreeGaugeLayout(GaugesGrid.GAP / 2);
    private final JPanel panel = new JPanel(layout) {
        @Override
        public boolean isOptimizedDrawingEnabled() {
            // Free gauges may overlap: a repainting lower gauge must not draw over the ones above it.
            return false;
        }
    };
    private final Editor editor = new Editor();
    private final List<Item> items = new ArrayList<>();
    private final Deque<Node> undoHistory = new ArrayDeque<>();
    private final Deque<Node> redoHistory = new ArrayDeque<>();
    /** Called when editing starts or ends and when undo or redo becomes available. */
    private final Runnable stateChanged;
    private List<String> defaultGauges = Collections.emptyList();
    private boolean active;
    private boolean editing;
    private Item selected;
    /** Settings and bounds of the gauge last copied with Ctrl+C or Copy; kept until the console closes. */
    private Node clipboard;
    private GaugeEditHistory.Recorder recorder = GaugeEditHistory.Recorder.NONE;

    FreeGaugeArea(UIContext uiContext, Node config, Runnable stateChanged) {
        // Same spacing as the grid: half a gap around each gauge plus the rest of the outer margin.
        int margin = GaugesGrid.BORDER;
        panel.setBorder(BorderFactory.createEmptyBorder(margin, margin, margin, margin));
        this.uiContext = uiContext;
        this.config = config;
        this.stateChanged = stateChanged;
    }

    JPanel getPanel() {
        return panel;
    }

    void setEditRecorder(GaugeEditHistory.Recorder recorder) {
        this.recorder = recorder;
    }

    /** Builds again the gauge showing {@code slot}, whose settings undo put back. */
    void rebuildSlot(Node slot) {
        for (Item item : items) {
            if (item.element.shows(slot)) {
                item.element.rebuild();
            }
        }
    }

    /** Recreates the gauges from the configuration, which was replaced from outside: the history no longer applies. */
    void rebuild(List<String> defaultGauges) {
        this.defaultGauges = defaultGauges;
        undoHistory.clear();
        redoHistory.clear();
        reload();
    }

    private void reload() {
        destroy();
        if (editing) {
            panel.add(editor, FreeGaugeLayout.FILL, 0);
        }
        for (int i = 0; i < GaugeLayout.freeCount(config); i++) {
            String defaultGauge = defaultGauges.get(Math.min(i, defaultGauges.size() - 1));
            addItem(config.getChild(GaugeLayout.FREE_ELEMENT + i), defaultGauge);
        }
        refresh();
    }

    void destroy() {
        for (Item item : items) {
            item.element.destroy();
        }
        items.clear();
        selected = null;
        panel.removeAll();
    }

    void setActive(boolean active) {
        this.active = active;
        for (Item item : items) {
            item.element.setActive(active);
        }
    }

    boolean isEditing() {
        return editing;
    }

    void setEditing(boolean editing) {
        if (this.editing == editing) {
            return;
        }
        this.editing = editing;
        selected = null;
        undoHistory.clear();
        redoHistory.clear();
        if (editing) {
            panel.add(editor, FreeGaugeLayout.FILL, 0);
            editor.requestFocusInWindow();
        } else {
            panel.remove(editor);
        }
        refresh();
        stateChanged.run();
    }

    boolean canUndo() {
        return !undoHistory.isEmpty();
    }

    boolean canRedo() {
        return !redoHistory.isEmpty();
    }

    void undo() {
        step(undoHistory, redoHistory);
    }

    void redo() {
        step(redoHistory, undoHistory);
    }

    /** Returns to a fresh copy of the grid, as an undoable step. */
    void resetToGrid() {
        recordUndo();
        GaugeLayout.seedFreeFromGrid(config);
        reload();
    }

    private void step(Deque<Node> from, Deque<Node> to) {
        if (from.isEmpty()) {
            return;
        }
        to.push(GaugeLayout.copyFreeLayout(config));
        GaugeLayout.restoreFreeLayout(config, from.pop());
        reload();
        stateChanged.run();
    }

    /** Remembers the layout before a change. */
    /** Shrink trims and moves the gauges in one step: it records the undo before either. */
    void recordUndoForShrink() {
        recordUndo();
    }

    private void recordUndo() {
        pushUndo(GaugeLayout.copyFreeLayout(config));
    }

    private void pushUndo(Node snapshot) {
        undoHistory.push(snapshot);
        if (undoHistory.size() > MAX_HISTORY) {
            undoHistory.removeLast();
        }
        redoHistory.clear();
        stateChanged.run();
    }

    int getGaugeCount() {
        return items.size();
    }

    boolean canAddGauge() {
        return items.size() < GaugeLayout.MAX_FREE_GAUGES;
    }

    /** Adds a round gauge on top, in the first free spot, and selects it while editing. */
    void addGauge(String gaugeName) {
        addGauge(gaugeName, GaugeDisplayKind.ROUND);
    }

    /** Adds a gauge shown as {@code kind}, at that kind's starting size, in the first free spot. */
    void addGauge(String gaugeName, GaugeDisplayKind kind) {
        if (!canAddGauge()) {
            return;
        }
        recordUndo();
        Node node = config.getChild(GaugeLayout.FREE_ELEMENT + items.size());
        node.getConfig().clear();
        node.setProperty("gauge", gaugeName);
        GaugesGridElement.writeDisplayKind(node, kind);
        GaugeLayout.setBounds(node, findFreeSpot(kind));
        Item item = addItem(node, gaugeName);
        config.setProperty(GaugeLayout.FREE_COUNT, items.size());
        applyZOrder();
        if (editing) {
            selected = item;
        }
        refresh();
    }

    /** Adds a copy of {@code item}, settings and size included, slightly offset, and selects it while editing. */
    void duplicateGauge(Item item) {
        Node source = new Node();
        GaugeLayout.copy(item.node, source);
        addCopy(source, offset(boundsOf(item)));
    }

    /** Remembers {@code item}'s settings and size for {@link #pasteGauge}. */
    void copyGauge(Item item) {
        clipboard = new Node();
        GaugeLayout.copy(item.node, clipboard);
        GaugeLayout.setBounds(clipboard, boundsOf(item));
    }

    boolean canPaste() {
        return clipboard != null && canAddGauge();
    }

    /** Adds the copied gauge next to where it was copied from; pasting again cascades further. */
    void pasteGauge() {
        pasteGauge(null);
    }

    /** Adds the copied gauge with its top left corner at {@code at}, a fraction of the area, or offset when null. */
    void pasteGauge(Point2D.Double at) {
        if (!canPaste()) {
            return;
        }
        Rectangle2D.Double copied = GaugeLayout.getBounds(clipboard);
        Rectangle2D.Double bounds = at == null ? offset(copied)
            : new Rectangle2D.Double(clamp(snap(at.x), 0, 1 - copied.width),
            clamp(snap(at.y), 0, 1 - copied.height), copied.width, copied.height);
        addCopy(clipboard, bounds);
        GaugeLayout.setBounds(clipboard, bounds);
    }

    private void addCopy(Node source, Rectangle2D.Double bounds) {
        if (!canAddGauge()) {
            return;
        }
        recordUndo();
        Node node = config.getChild(GaugeLayout.FREE_ELEMENT + items.size());
        node.getConfig().clear();
        GaugeLayout.copy(source, node);
        GaugeLayout.setBounds(node, bounds);
        String gaugeName = node.getProperty("gauge", defaultGauges.isEmpty() ? null : defaultGauges.get(0));
        Item item = addItem(node, gaugeName);
        config.setProperty(GaugeLayout.FREE_COUNT, items.size());
        applyZOrder();
        if (editing) {
            selected = item;
            editor.requestFocusInWindow();
        }
        refresh();
    }

    /** {@code bounds} moved down and right by {@link #COPY_OFFSET}, or up / left where that would leave the area. */
    private static Rectangle2D.Double offset(Rectangle2D.Double bounds) {
        double x = bounds.x + COPY_OFFSET <= 1 - bounds.width + 1e-9 ? bounds.x + COPY_OFFSET : bounds.x - COPY_OFFSET;
        double y = bounds.y + COPY_OFFSET <= 1 - bounds.height + 1e-9 ? bounds.y + COPY_OFFSET : bounds.y - COPY_OFFSET;
        return new Rectangle2D.Double(clamp(snap(x), 0, 1 - bounds.width), clamp(snap(y), 0, 1 - bounds.height),
            bounds.width, bounds.height);
    }

    /** Adds a gauge showing {@code gaugeName} with {@code template}'s look and size, in the first free spot. */
    void addGauge(String gaugeName, GaugeTemplates.Template template) {
        if (!canAddGauge()) {
            return;
        }
        recordUndo();
        Node node = config.getChild(GaugeLayout.FREE_ELEMENT + items.size());
        node.getConfig().clear();
        template.applyTo(node, gaugeName);
        GaugeLayout.setBounds(node, findFreeSpot(template.getWidth(), template.getHeight()));
        Item item = addItem(node, gaugeName);
        config.setProperty(GaugeLayout.FREE_COUNT, items.size());
        applyZOrder();
        if (editing) {
            selected = item;
        }
        refresh();
    }

    GaugeTemplates getTemplates() {
        return new GaugeTemplates(config);
    }

    /** Saves {@code item}'s look and size as template {@code name}; false when there is no room for another. */
    boolean saveTemplate(Item item, String name) {
        GaugeTemplates templates = getTemplates();
        if (!templates.canSave(name)) {
            return false;
        }
        templates.save(name, item.node, boundsOf(item));
        return true;
    }

    /** Asks for a name and saves {@code item} as a template; asks before replacing one of the same name. */
    private void saveTemplateWithDialog(Item item) {
        GaugeTemplates templates = getTemplates();
        String name = defaultTemplateName(item);
        while (true) {
            name = (String) JOptionPane.showInputDialog(editor,
                "Name for this gauge's look (style, size and scale).\n"
                    + "It appears under Saved in Add gauge.",
                "Save as template", JOptionPane.PLAIN_MESSAGE, null, null, name);
            if (name == null) {
                return;
            }
            String problem = GaugeTemplates.checkName(name);
            if (problem != null) {
                JOptionPane.showMessageDialog(editor, problem, "Save as template", JOptionPane.WARNING_MESSAGE);
                continue;
            }
            if (templates.find(name) != null && JOptionPane.showConfirmDialog(editor,
                "Replace the template \"" + templates.find(name).getName() + "\"?", "Save as template",
                JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
                continue;
            }
            if (!saveTemplate(item, name)) {
                JOptionPane.showMessageDialog(editor, "There is room for " + GaugeTemplates.MAX_TEMPLATES
                        + " templates. Delete one first: Edit dashboard > Gauge templates.",
                    "Save as template", JOptionPane.WARNING_MESSAGE);
            }
            editor.requestFocusInWindow();
            return;
        }
    }

    /** The gauge's title and style, such as "AFR Bar". */
    String defaultTemplateName(Item item) {
        String gaugeName = item.node.getProperty("gauge", "Gauge");
        IniFileModel ini = uiContext.iniFileState.getIniFileModel();
        GaugeModel model = ini == null ? null : ini.getGauge(gaugeName);
        String title = model == null ? gaugeName : GaugeMenuLabel.getTitle(uiContext, model);
        String name = title + " " + GaugeStylePicker.shortLabel(item.element.getDisplayKind());
        return name.length() > GaugeTemplates.MAX_NAME ? name.substring(0, GaugeTemplates.MAX_NAME).trim() : name;
    }

    void removeGauge(Item item) {
        recordUndo();
        item.element.destroy();
        panel.remove(item.element.getContent());
        items.remove(item);
        if (selected == item) {
            selected = null;
        }
        renumber();
        refresh();
    }

    void bringToFront(Item item) {
        recordUndo();
        items.remove(item);
        items.add(item);
        renumber();
        applyZOrder();
        refresh();
    }

    void sendToBack(Item item) {
        recordUndo();
        items.remove(item);
        items.add(0, item);
        renumber();
        applyZOrder();
        refresh();
    }

    Item getItem(int index) {
        return items.get(index);
    }

    Item getSelected() {
        return selected;
    }

    Editor getEditor() {
        return editor;
    }

    /** The smallest rectangle holding every gauge, as fractions of the area; null without gauges. */
    Rectangle2D.Double usedBounds() {
        Rectangle2D.Double used = null;
        for (Item item : items) {
            Rectangle2D.Double b = boundsOf(item);
            if (used == null) {
                used = b;
            } else {
                used.add(b);
            }
        }
        return used;
    }

    /**
     * [tag:gauges_window] Trims each round gauge to its dial: a dial is drawn as a square of its shorter
     * side, so the rest of a long rectangle is empty. The rectangle keeps its centre and its padding around
     * the dial. Text, bars and graphs fill their rectangle and keep it. Needs the gauges laid out.
     *
     * @return whether any gauge changed
     */
    boolean trimToDials() {
        Insets insets = panel.getInsets();
        double areaWidth = panel.getWidth() - insets.left - insets.right;
        double areaHeight = panel.getHeight() - insets.top - insets.bottom;
        if (areaWidth <= 0 || areaHeight <= 0) {
            return false;
        }
        boolean changed = false;
        for (Item item : items) {
            com.rusefi.ui.widgets.CircularGauge dial = findDial(item.element.getContent());
            if (dial == null) {
                continue;
            }
            Insets dialInsets = dial.getInsets();
            int width = dial.getWidth() - dialInsets.left - dialInsets.right;
            int height = dial.getHeight() - dialInsets.top - dialInsets.bottom;
            int size = Math.min(width, height);
            if (size <= 0 || width == height) {
                continue;
            }
            double excessX = (width - size) / areaWidth;
            double excessY = (height - size) / areaHeight;
            Rectangle2D.Double b = boundsOf(item);
            Rectangle2D.Double trimmed = new Rectangle2D.Double(b.x + excessX / 2, b.y + excessY / 2,
                Math.max(GaugeLayout.MIN_FREE_SIZE, b.width - excessX), Math.max(GaugeLayout.MIN_FREE_SIZE, b.height - excessY));
            layout.setBounds(item.element.getContent(), trimmed);
            GaugeLayout.setBounds(item.node, trimmed);
            changed = true;
        }
        if (changed) {
            panel.doLayout();
            refresh();
        }
        return changed;
    }

    private static com.rusefi.ui.widgets.CircularGauge findDial(Component component) {
        if (component instanceof com.rusefi.ui.widgets.CircularGauge) {
            return (com.rusefi.ui.widgets.CircularGauge) component;
        }
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                com.rusefi.ui.widgets.CircularGauge found = findDial(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * [tag:gauges_window] Moves and scales every gauge by the same amount: what was at {@code used} goes to
     * the top left, and every fraction is multiplied by {@code scaleX} / {@code scaleY}. The window that
     * shrank to the gauges uses it to keep each gauge's size in pixels.
     *
     * @param undoStep record an undo step while arranging; false when the caller already did
     */
    void moveAndScale(Rectangle2D.Double used, double scaleX, double scaleY, boolean undoStep) {
        if (editing && undoStep) {
            recordUndo();
        }
        for (Item item : items) {
            Rectangle2D.Double b = boundsOf(item);
            double width = Math.min(1, b.width * scaleX);
            double height = Math.min(1, b.height * scaleY);
            Rectangle2D.Double moved = new Rectangle2D.Double(
                clamp((b.x - used.x) * scaleX, 0, 1 - width), clamp((b.y - used.y) * scaleY, 0, 1 - height),
                width, height);
            layout.setBounds(item.element.getContent(), moved);
            GaugeLayout.setBounds(item.node, moved);
        }
        refresh();
    }

    Rectangle2D.Double boundsOf(Item item) {
        return layout.getBounds(item.element.getContent());
    }

    private Item addItem(Node node, String defaultGauge) {
        GaugesGridElement element = GaugesGridElement.create(uiContext, node, defaultGauge);
        element.setEditRecorder(recorder);
        element.setActive(active);
        // Transparent around the dial, so an overlapped gauge shows outside the circle.
        element.getContent().setOpaque(false);
        // ...and the mouse reaches the gauge below there, so its gear stays reachable.
        element.getContent().setMouseOnlyOnChildren(true);
        Item item = new Item(node, element);
        items.add(item);
        // Index 0 is painted last, so later gauges stay on top of earlier ones.
        // While editing, the overlay stays above every gauge.
        panel.add(element.getContent(), GaugeLayout.getBounds(node), editor.getParent() == panel ? 1 : 0);
        return item;
    }

    /** Stores the gauges as free_0 (bottom) to free_N-1 (top), dropping any key left over. */
    private void renumber() {
        for (int i = 0; i < items.size(); i++) {
            Node node = items.get(i).node;
            node.setPrefix(GaugeLayout.FREE_ELEMENT + i);
            config.getConfig().put(GaugeLayout.FREE_ELEMENT + i, node);
        }
        config.getConfig().remove(GaugeLayout.FREE_ELEMENT + items.size());
        config.setProperty(GaugeLayout.FREE_COUNT, items.size());
    }

    private void applyZOrder() {
        int top = 0;
        if (editing) {
            panel.setComponentZOrder(editor, 0);
            top = 1;
        }
        for (int i = 0; i < items.size(); i++) {
            panel.setComponentZOrder(items.get(i).element.getContent(), top + items.size() - 1 - i);
        }
    }

    private void refresh() {
        panel.revalidate();
        panel.repaint();
    }

    void place(Item item, Rectangle2D.Double bounds) {
        layout.setBounds(item.element.getContent(), bounds);
        GaugeLayout.setBounds(item.node, bounds);
        refresh();
    }

    /** First spot, scanning rows from the top left, where a new gauge of {@code kind} overlaps nothing. */
    private Rectangle2D.Double findFreeSpot(GaugeDisplayKind kind) {
        double width = startingWidth(kind);
        Insets insets = panel.getInsets();
        int areaWidth = panel.getWidth() - insets.left - insets.right;
        int areaHeight = panel.getHeight() - insets.top - insets.bottom;
        double aspect = areaWidth > 0 && areaHeight > 0 ? (double) areaWidth / areaHeight : 1.5;
        // The kind's shape on screen, whatever the area's proportions: round gauges are square.
        return findFreeSpot(width, Math.min(1, width * aspect / startingShape(kind)));
    }

    /** First spot, scanning rows from the top left, where a gauge of this size overlaps nothing. */
    private Rectangle2D.Double findFreeSpot(double width, double height) {
        width = clamp(width, MIN_EDIT_SIZE, 1);
        height = clamp(height, MIN_EDIT_SIZE, 1);
        for (int row = 0; row * 0.05 <= 1 - height + 1e-9; row++) {
            for (int column = 0; column * 0.05 <= 1 - width + 1e-9; column++) {
                Rectangle2D.Double candidate = new Rectangle2D.Double(column * 0.05, row * 0.05, width, height);
                boolean empty = true;
                for (Item item : items) {
                    Rectangle2D.Double other = boundsOf(item);
                    Rectangle2D.Double inset = new Rectangle2D.Double(other.x + 1e-6, other.y + 1e-6,
                        other.width - 2e-6, other.height - 2e-6);
                    if (inset.intersects(candidate)) {
                        empty = false;
                        break;
                    }
                }
                if (empty) {
                    return candidate;
                }
            }
        }
        return new Rectangle2D.Double((1 - width) / 2, (1 - height) / 2, width, height);
    }

    /** Width of a newly added gauge of {@code kind}, as a fraction of the gauge area. */
    static double startingWidth(GaugeDisplayKind kind) {
        switch (kind) {
            case TEXT:
                return 0.15;
            case HORIZONTAL_BAR:
                return 0.30;
            case VERTICAL_BAR:
                return 0.08;
            case LIVE_GRAPH:
                return 0.40;
            default:
                return NEW_GAUGE_WIDTH;
        }
    }

    /** Width over height on screen of a newly added gauge of {@code kind}. */
    static double startingShape(GaugeDisplayKind kind) {
        switch (kind) {
            case TEXT:
                return 2;
            case HORIZONTAL_BAR:
                return 5;
            case VERTICAL_BAR:
                return 0.25;
            case LIVE_GRAPH:
                return 2.5;
            default:
                return 1;
        }
    }

    static double snap(double value) {
        return Math.round(value / SNAP) * SNAP;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    static final class Item {
        final Node node;
        final GaugesGridElement element;

        Item(Node node, GaugesGridElement element) {
            this.node = node;
            this.element = element;
        }
    }

    private enum Drag {NONE, MOVE, RESIZE}

    /** How close, in pixels, an edge must come to another gauge's edge or a guide to land on it. */
    static final int MAGNET = 6;

    /** Where an edge lands along one axis, and the line it was pulled to, or null. */
    static final class Snap {
        final double value;
        final Double guide;

        Snap(double value, Double guide) {
            this.value = value;
            this.guide = guide;
        }

        static Snap none(double value) {
            return new Snap(value, null);
        }
    }

    /** {@code edge} pulled to the nearest of {@code edges} within {@link #MAGNET} pixels, else to the {@link #SNAP} steps. */
    static Snap edgeSnap(double edge, List<Double> edges, int pixels) {
        Double target = nearest(edge, edges, (double) MAGNET / pixels);
        return target != null ? new Snap(target, target) : Snap.none(snap(edge));
    }

    /**
     * Where a gauge of {@code size} starting at {@code start} lands: whichever of its two edges is
     * nearer to one of {@code edges}, within {@link #MAGNET} pixels, lands on it; else {@link #SNAP} steps.
     */
    static Snap moveSnap(double start, double size, List<Double> edges, int pixels) {
        double reach = (double) MAGNET / pixels;
        Double near = nearest(start, edges, reach);
        Double far = nearest(start + size, edges, reach);
        if (near != null && (far == null || Math.abs(near - start) <= Math.abs(far - start - size))) {
            return new Snap(near, near);
        }
        if (far != null) {
            return new Snap(far - size, far);
        }
        return Snap.none(snap(start));
    }

    private static Double nearest(double value, List<Double> edges, double reach) {
        Double best = null;
        for (double edge : edges) {
            double distance = Math.abs(edge - value);
            if (distance <= reach + 1e-9 && (best == null || distance < Math.abs(best - value))) {
                best = edge;
            }
        }
        return best;
    }

    /** Transparent overlay that edits the gauges below it. */
    final class Editor extends JComponent {
        private Drag drag = Drag.NONE;
        private Point dragStart;
        private Rectangle2D.Double startBounds;
        /** Layout before the current drag, kept as an undo step only if the drag changed it. */
        private Node beforeDrag;
        /** Edge the dragged gauge is snapped to, shown as a guide line; null when not snapped. */
        private Double guideX;
        private Double guideY;

        Editor() {
            setOpaque(false);
            setFocusable(true);
            setToolTipText("Drag to move, drag the corner to resize; edges snap to other gauges and the guides, "
                + "hold Alt to place freely. Right-click to arrange or duplicate; Ctrl+C / Ctrl+V to copy, "
                + "Ctrl+Z to undo, Esc when done");
            MouseAdapter mouse = new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent event) {
                    pressed(event);
                }

                @Override
                public void mouseDragged(MouseEvent event) {
                    dragged(event.getPoint(), event.isAltDown());
                }

                @Override
                public void mouseReleased(MouseEvent event) {
                    released();
                }

                @Override
                public void mouseMoved(MouseEvent event) {
                    setCursor(cursorAt(event.getPoint()));
                }
            };
            addMouseListener(mouse);
            addMouseMotionListener(mouse);
            addKeyListener(new KeyAdapter() {
                @Override
                public void keyPressed(KeyEvent event) {
                    key(event);
                }
            });
            // [tag:tune_undo_keys] the same keys while anything else in the window has focus, e.g. a toolbar
            // field: the tune's own undo keys stand down while arranging, so without these nothing would happen.
            // The overlay is in the window only while arranging, popped-out gauge window included.
            InputMap keys = getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
            TuningToolbarWidget.UNDO_KEYS.forEach(key -> keys.put(key, LAYOUT_UNDO));
            TuningToolbarWidget.REDO_KEYS.forEach(key -> keys.put(key, LAYOUT_REDO));
            getActionMap().put(LAYOUT_UNDO, new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    undo();
                    requestFocusInWindow();
                }
            });
            getActionMap().put(LAYOUT_REDO, new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    redo();
                    requestFocusInWindow();
                }
            });
        }

        Rectangle pixels(Rectangle2D.Double fraction) {
            int left = (int) Math.round(fraction.x * getWidth());
            int top = (int) Math.round(fraction.y * getHeight());
            int right = (int) Math.round((fraction.x + fraction.width) * getWidth());
            int bottom = (int) Math.round((fraction.y + fraction.height) * getHeight());
            return new Rectangle(left, top, right - left, bottom - top);
        }

        Rectangle closeButton(Item item) {
            Rectangle r = pixels(boundsOf(item));
            return new Rectangle(r.x + r.width - CLOSE - 4, r.y + 4, CLOSE, CLOSE);
        }

        Rectangle resizeHandle(Item item) {
            Rectangle r = pixels(boundsOf(item));
            return new Rectangle(r.x + r.width - HANDLE, r.y + r.height - HANDLE, HANDLE, HANDLE);
        }

        /** Topmost gauge under the point. */
        private Item itemAt(Point point) {
            for (int i = items.size() - 1; i >= 0; i--) {
                if (pixels(boundsOf(items.get(i))).contains(point)) {
                    return items.get(i);
                }
            }
            return null;
        }

        private Cursor cursorAt(Point point) {
            if (selected != null && closeButton(selected).contains(point)) {
                return Cursor.getPredefinedCursor(Cursor.HAND_CURSOR);
            }
            if (selected != null && resizeHandle(selected).contains(point)) {
                return Cursor.getPredefinedCursor(Cursor.SE_RESIZE_CURSOR);
            }
            return Cursor.getPredefinedCursor(itemAt(point) == null ? Cursor.DEFAULT_CURSOR : Cursor.MOVE_CURSOR);
        }

        private void pressed(MouseEvent event) {
            requestFocusInWindow();
            Point point = event.getPoint();
            drag = Drag.NONE;
            if (SwingUtilities.isLeftMouseButton(event) && selected != null) {
                if (closeButton(selected).contains(point)) {
                    removeGauge(selected);
                    return;
                }
                if (resizeHandle(selected).contains(point)) {
                    startDrag(Drag.RESIZE, point);
                    return;
                }
            }
            selected = itemAt(point);
            repaint();
            if (selected == null) {
                if (SwingUtilities.isRightMouseButton(event)) {
                    createEmptySpotMenu(point).show(this, point.x, point.y);
                }
                return;
            }
            if (SwingUtilities.isLeftMouseButton(event)) {
                startDrag(Drag.MOVE, point);
            } else if (SwingUtilities.isRightMouseButton(event)) {
                createArrangeMenu(selected).show(this, point.x, point.y);
            }
        }

        private void startDrag(Drag mode, Point point) {
            drag = mode;
            dragStart = point;
            startBounds = boundsOf(selected);
            beforeDrag = GaugeLayout.copyFreeLayout(config);
        }

        private void released() {
            if (drag != Drag.NONE && selected != null && !boundsOf(selected).equals(startBounds)) {
                pushUndo(beforeDrag);
            }
            drag = Drag.NONE;
            beforeDrag = null;
            guideX = null;
            guideY = null;
            repaint();
        }

        void dragged(Point point) {
            dragged(point, false);
        }

        /**
         * Moves or resizes the selected gauge with the pointer. An edge within {@link #MAGNET} pixels
         * of another gauge's edge, a 10% guide or the area's edge lands on it; elsewhere edges snap
         * to {@link #SNAP}. {@code free} (Alt held) places the gauge where the pointer is, unsnapped.
         */
        void dragged(Point point, boolean free) {
            if (drag == Drag.NONE || selected == null || getWidth() <= 0 || getHeight() <= 0) {
                return;
            }
            double dx = (double) (point.x - dragStart.x) / getWidth();
            double dy = (double) (point.y - dragStart.y) / getHeight();
            Rectangle2D.Double b = (Rectangle2D.Double) startBounds.clone();
            guideX = null;
            guideY = null;
            if (drag == Drag.MOVE) {
                Snap x = free ? Snap.none(b.x + dx) : moveSnap(b.x + dx, b.width, edges(true), getWidth());
                Snap y = free ? Snap.none(b.y + dy) : moveSnap(b.y + dy, b.height, edges(false), getHeight());
                b.x = clamp(x.value, 0, 1 - b.width);
                b.y = clamp(y.value, 0, 1 - b.height);
                guideX = x.guide;
                guideY = y.guide;
            } else {
                Snap right = free ? Snap.none(b.x + b.width + dx) : edgeSnap(b.x + b.width + dx, edges(true), getWidth());
                Snap bottom = free ? Snap.none(b.y + b.height + dy) : edgeSnap(b.y + b.height + dy, edges(false), getHeight());
                b.width = clamp(right.value, b.x + MIN_EDIT_SIZE, 1) - b.x;
                b.height = clamp(bottom.value, b.y + MIN_EDIT_SIZE, 1) - b.y;
                guideX = right.guide;
                guideY = bottom.guide;
            }
            place(selected, b);
            repaint();
        }

        /** Where edges like to land along one axis: the area's edges, the 10% guides and the other gauges' edges. */
        private List<Double> edges(boolean horizontal) {
            List<Double> edges = new ArrayList<>();
            for (int i = 0; i <= 10; i++) {
                edges.add(i / 10.0);
            }
            for (Item item : items) {
                if (item == selected) {
                    continue;
                }
                Rectangle2D.Double other = boundsOf(item);
                edges.add(horizontal ? other.x : other.y);
                edges.add(horizontal ? other.x + other.width : other.y + other.height);
            }
            return edges;
        }

        /** The guide lines shown while an edge is snapped to something, as fractions of the area, or null. */
        Double getGuideX() {
            return guideX;
        }

        Double getGuideY() {
            return guideY;
        }

        private void key(KeyEvent event) {
            if (event.getKeyCode() == KeyEvent.VK_ESCAPE) {
                setEditing(false);
                return;
            }
            if (event.isControlDown() || event.isMetaDown()) {
                boolean redo = event.getKeyCode() == KeyEvent.VK_Y
                    || event.getKeyCode() == KeyEvent.VK_Z && event.isShiftDown();
                if (redo) {
                    redo();
                } else if (event.getKeyCode() == KeyEvent.VK_Z) {
                    undo();
                } else if (event.getKeyCode() == KeyEvent.VK_C && selected != null) {
                    copyGauge(selected);
                } else if (event.getKeyCode() == KeyEvent.VK_V) {
                    pasteGauge();
                }
                event.consume();
                return;
            }
            if (selected == null) {
                return;
            }
            double step = event.isShiftDown() ? 5 * SNAP : SNAP;
            Rectangle2D.Double b = boundsOf(selected);
            switch (event.getKeyCode()) {
                case KeyEvent.VK_DELETE:
                case KeyEvent.VK_BACK_SPACE:
                    removeGauge(selected);
                    return;
                case KeyEvent.VK_LEFT:
                    b.x -= step;
                    break;
                case KeyEvent.VK_RIGHT:
                    b.x += step;
                    break;
                case KeyEvent.VK_UP:
                    b.y -= step;
                    break;
                case KeyEvent.VK_DOWN:
                    b.y += step;
                    break;
                default:
                    return;
            }
            b.x = clamp(snap(b.x), 0, 1 - b.width);
            b.y = clamp(snap(b.y), 0, 1 - b.height);
            if (!b.equals(boundsOf(selected))) {
                recordUndo();
            }
            place(selected, b);
            event.consume();
        }

        JPopupMenu createArrangeMenu(Item item) {
            JPopupMenu menu = new JPopupMenu();
            JMenuItem front = new JMenuItem("Bring to front");
            front.addActionListener(e -> bringToFront(item));
            front.setEnabled(items.indexOf(item) < items.size() - 1);
            menu.add(front);
            JMenuItem back = new JMenuItem("Send to back");
            back.addActionListener(e -> sendToBack(item));
            back.setEnabled(items.indexOf(item) > 0);
            menu.add(back);
            menu.addSeparator();
            JMenuItem duplicate = new JMenuItem("Duplicate");
            duplicate.setToolTipText("Add a copy of this gauge, same style and size, next to it");
            duplicate.addActionListener(e -> duplicateGauge(item));
            duplicate.setEnabled(canAddGauge());
            menu.add(duplicate);
            JMenuItem copy = new JMenuItem("Copy");
            copy.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK));
            copy.addActionListener(e -> copyGauge(item));
            menu.add(copy);
            menu.add(pasteItem("Paste", null));
            JMenuItem template = new JMenuItem("Save as template…");
            template.setToolTipText("Keep this gauge's style, size and scale to add more like it from Add gauge");
            template.addActionListener(e -> saveTemplateWithDialog(item));
            menu.add(template);
            menu.addSeparator();
            JMenuItem remove = new JMenuItem("Remove gauge");
            remove.addActionListener(e -> removeGauge(item));
            menu.add(remove);
            return menu;
        }

        /** Right-click where there is no gauge: paste the copied gauge there. */
        JPopupMenu createEmptySpotMenu(Point point) {
            JPopupMenu menu = new JPopupMenu();
            Point2D.Double at = getWidth() > 0 && getHeight() > 0
                ? new Point2D.Double((double) point.x / getWidth(), (double) point.y / getHeight()) : null;
            menu.add(pasteItem("Paste here", at));
            return menu;
        }

        private JMenuItem pasteItem(String text, Point2D.Double at) {
            JMenuItem paste = new JMenuItem(text);
            paste.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_V, InputEvent.CTRL_DOWN_MASK));
            paste.addActionListener(e -> pasteGauge(at));
            paste.setEnabled(canPaste());
            if (clipboard == null) {
                paste.setToolTipText("Copy a gauge first: right-click it > Copy, or select it and press Ctrl+C");
            }
            return paste;
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                // Faint 10% guides show that the area is being edited.
                g.setColor(GaugeStyle.editGrid());
                for (int i = 1; i < 10; i++) {
                    int x = (int) Math.round(getWidth() * i / 10.0);
                    int y = (int) Math.round(getHeight() * i / 10.0);
                    g.drawLine(x, 0, x, getHeight());
                    g.drawLine(0, y, getWidth(), y);
                }
                // While dragging, the line an edge snapped to.
                g.setColor(GaugeStyle.editAccent());
                if (guideX != null) {
                    int x = (int) Math.round(guideX * getWidth());
                    g.drawLine(x, 0, x, getHeight());
                }
                if (guideY != null) {
                    int y = (int) Math.round(guideY * getHeight());
                    g.drawLine(0, y, getWidth(), y);
                }
                g.setStroke(new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{4, 4}, 0));
                g.setColor(GaugeStyle.editOutline());
                for (Item item : items) {
                    Rectangle r = pixels(boundsOf(item));
                    g.drawRect(r.x, r.y, r.width - 1, r.height - 1);
                }
                if (selected != null) {
                    Rectangle r = pixels(boundsOf(selected));
                    g.setColor(GaugeStyle.editAccent());
                    g.setStroke(new BasicStroke(2));
                    g.drawRect(r.x + 1, r.y + 1, r.width - 2, r.height - 2);
                    Rectangle handle = resizeHandle(selected);
                    g.fillRect(handle.x, handle.y, handle.width, handle.height);
                    g.setColor(Color.WHITE); // [tag:fixed_color] glyph on the accent or red button
                    g.drawLine(handle.x + 4, handle.y + handle.height - 3, handle.x + handle.width - 3, handle.y + 4);
                    Rectangle close = closeButton(selected);
                    g.setColor(GaugeStyle.editClose());
                    g.fill(new Ellipse2D.Double(close.x, close.y, close.width, close.height));
                    g.setColor(Color.WHITE); // [tag:fixed_color] glyph on the accent or red button
                    g.drawLine(close.x + 6, close.y + 6, close.x + close.width - 6, close.y + close.height - 6);
                    g.drawLine(close.x + close.width - 6, close.y + 6, close.x + 6, close.y + close.height - 6);
                }
            } finally {
                g.dispose();
            }
        }
    }
}
