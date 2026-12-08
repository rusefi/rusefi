package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.widgets.tune.PanelArrangement.Leaf;
import com.rusefi.ui.widgets.tune.PanelArrangement.Split;
import com.rusefi.ui.widgets.tune.PanelArrangement.Zone;

import javax.swing.*;
import java.awt.*;
import java.util.Collections;
import java.util.List;

/**
 * [tag:panel_move] Lets the user drag the panels of a Tuning page's outer row or column into
 * another arrangement: beside another panel, onto it to swap the two, or along an edge of the page.
 * The arrangement is kept per page with the panels it was made for; a page whose panels changed,
 * such as after an INI update, opens as the INI lays it out. Moving a panel resets the divider
 * positions, which belonged to the old arrangement.
 */
final class PanelMover {
    static final String NODE = "panel_layout";
    static final String PANELS = "panels";
    static final String TREE = "tree";
    /** How close to the page's edge a drop docks the panel along that edge. */
    static final int EDGE = 24;
    /** The middle of a panel, as a share of its size, where a drop swaps the two panels. */
    private static final double SWAP_FROM = 0.3;

    /** Where a drag would put the panel, and the area shown for it. */
    static final class Drop {
        final PanelArrangement.Node result;
        final Rectangle area;

        Drop(PanelArrangement.Node result, Rectangle area) {
            this.result = result;
            this.area = area;
        }
    }

    private final JComponent page;
    private final DropMarker marker = new DropMarker();
    private JComponent root;
    private List<JComponent> panels = Collections.emptyList();
    private boolean originalRow;
    private PanelArrangement.Node tree;
    private Node settings;
    private Runnable onArranged = () -> { };
    private int dragged = -1;

    /** @param page where the drop area is drawn over the panels */
    PanelMover(JComponent page) {
        this.page = page;
    }

    /** Called after a move or reset rebuilt the page, so its dividers can be wired again. */
    void setOnArranged(Runnable onArranged) {
        this.onArranged = onArranged;
    }

    /**
     * The page's outer row or column of panels, just built from the INI, with its dividers;
     * {@code settings} keeps its arrangement, or null to keep nothing. A saved arrangement for the
     * same panels is applied at once.
     */
    void setRoot(JComponent root, Node settings) {
        clear();
        this.root = root;
        this.settings = settings;
        panels = PanelSizes.blocks(root);
        originalRow = root.getLayout() instanceof FillHeight.Row;
        tree = PanelArrangement.initial(originalRow, panels.size());
        if (settings != null && identity().equals(settings.getProperty(PANELS, null))) {
            PanelArrangement.Node saved = PanelArrangement.parse(settings.getProperty(TREE, null), panels.size());
            if (saved != null && !saved.equals(tree)) {
                tree = saved;
                build();
            }
        }
    }

    void clear() {
        end();
        root = null;
        settings = null;
        panels = Collections.emptyList();
        tree = null;
    }

    boolean isMovable(Component panel) {
        return panels.size() > 1 && panels.contains(panel);
    }

    List<JComponent> getPanels() {
        return panels;
    }

    PanelArrangement.Node getTree() {
        return tree;
    }

    boolean isArranged() {
        return tree != null && !tree.equals(PanelArrangement.initial(originalRow, panels.size()));
    }

    /** Back to the INI's own arrangement. */
    void reset() {
        if (isArranged()) {
            apply(PanelArrangement.initial(originalRow, panels.size()));
        }
    }

    void begin(Component panel) {
        dragged = panels.indexOf(panel);
    }

    boolean isDragging() {
        return dragged >= 0;
    }

    /** Shows where the panel would go if dropped at {@code point}, in page coordinates. */
    void dragTo(Point point) {
        Drop drop = dropAt(point);
        if (drop == null) {
            hideMarker();
        } else {
            showMarker(drop.area);
        }
    }

    /** Moves the panel if {@code point} is a drop zone; returns whether it moved. */
    boolean drop(Point point) {
        Drop drop = dropAt(point);
        end();
        if (drop == null) {
            return false;
        }
        apply(drop.result);
        return true;
    }

    void cancel() {
        end();
    }

    private void end() {
        dragged = -1;
        hideMarker();
    }

    /** Where a drop at {@code point} would put the dragged panel; null where it changes nothing. */
    Drop dropAt(Point point) {
        if (dragged < 0 || root == null || point == null) {
            return null;
        }
        Rectangle area = bounds(root);
        if (!area.contains(point)) {
            return null;
        }
        Drop drop = dockAt(point, area);
        if (drop == null) {
            drop = besideAt(point);
        }
        return drop == null || drop.result.equals(tree) ? null : drop;
    }

    private Drop dockAt(Point point, Rectangle area) {
        int band = Math.min(EDGE, Math.min(area.width, area.height) / 6);
        int[] distances = {
            point.x - area.x, area.x + area.width - 1 - point.x,
            point.y - area.y, area.y + area.height - 1 - point.y};
        Zone[] edges = {Zone.LEFT, Zone.RIGHT, Zone.TOP, Zone.BOTTOM};
        Zone edge = null;
        int nearest = band;
        for (int i = 0; i < edges.length; i++) {
            if (distances[i] < nearest) {
                nearest = distances[i];
                edge = edges[i];
            }
        }
        if (edge == null) {
            return null;
        }
        int across = Math.max(band, (edge.horizontal() ? area.width : area.height) / 4);
        Rectangle strip = new Rectangle(area);
        if (edge.horizontal()) {
            strip.width = across;
            if (edge == Zone.RIGHT) {
                strip.x = area.x + area.width - across;
            }
        } else {
            strip.height = across;
            if (edge == Zone.BOTTOM) {
                strip.y = area.y + area.height - across;
            }
        }
        return new Drop(PanelArrangement.dock(tree, dragged, edge), strip);
    }

    private Drop besideAt(Point point) {
        for (int i = 0; i < panels.size(); i++) {
            JComponent panel = panels.get(i);
            if (i == dragged || !shown(panel)) {
                continue;
            }
            Rectangle target = bounds(panel);
            if (!target.contains(point)) {
                continue;
            }
            double fx = (point.x - target.x) / (double) Math.max(1, target.width);
            double fy = (point.y - target.y) / (double) Math.max(1, target.height);
            Zone zone = zone(fx, fy);
            Rectangle area = new Rectangle(target);
            switch (zone) {
                case LEFT:
                    area.width /= 2;
                    break;
                case RIGHT:
                    area.x += area.width / 2;
                    area.width -= area.width / 2;
                    break;
                case TOP:
                    area.height /= 2;
                    break;
                case BOTTOM:
                    area.y += area.height / 2;
                    area.height -= area.height / 2;
                    break;
                default:
                    area.grow(-6, -6);
                    break;
            }
            return new Drop(PanelArrangement.move(tree, dragged, i, zone), area);
        }
        return null;
    }

    /** The middle swaps; elsewhere the nearest side of the panel. */
    static Zone zone(double fx, double fy) {
        if (fx > SWAP_FROM && fx < 1 - SWAP_FROM && fy > SWAP_FROM && fy < 1 - SWAP_FROM) {
            return Zone.SWAP;
        }
        double left = fx;
        double right = 1 - fx;
        double top = fy;
        double bottom = 1 - fy;
        double nearest = Math.min(Math.min(left, right), Math.min(top, bottom));
        if (nearest == left) {
            return Zone.LEFT;
        }
        if (nearest == right) {
            return Zone.RIGHT;
        }
        return nearest == top ? Zone.TOP : Zone.BOTTOM;
    }

    void apply(PanelArrangement.Node arrangement) {
        tree = arrangement;
        build();
        save();
        onArranged.run();
    }

    private void save() {
        if (settings == null) {
            return;
        }
        if (isArranged()) {
            settings.setProperty(PANELS, identity());
            settings.setProperty(TREE, PanelArrangement.encode(tree));
        } else {
            settings.getConfig().remove(PANELS);
            settings.getConfig().remove(TREE);
        }
    }

    /** Which panels the arrangement was made for: whether each grows, and its name if it has one. */
    private String identity() {
        StringBuilder identity = new StringBuilder();
        for (JComponent panel : panels) {
            if (identity.length() > 0) {
                identity.append('|');
            }
            identity.append(FillHeight.grows(panel) ? 'g' : 'f');
            if (panel.getName() != null) {
                identity.append(':').append(panel.getName());
            }
        }
        return identity.toString();
    }

    /** Lays the panels out as {@link #tree} says, with new dividers and natural sizes. */
    private void build() {
        for (JComponent panel : panels) {
            // sizes dragged for the old arrangement mean nothing in the new one
            panel.putClientProperty(FillHeight.WEIGHT, null);
            panel.putClientProperty(FillHeight.SIZE, null);
        }
        root.removeAll();
        Split top = tree instanceof Split ? (Split) tree
            : new Split(originalRow, Collections.singletonList(tree));
        setLayout(root, top.row);
        fill(root, top);
        root.revalidate();
        root.repaint();
    }

    private boolean fill(JComponent container, Split split) {
        boolean grows = false;
        for (PanelArrangement.Node child : split.children) {
            JComponent component;
            if (child instanceof Leaf) {
                component = panels.get(((Leaf) child).index);
            } else {
                Split inner = (Split) child;
                JPanel group = new JPanel();
                group.setAlignmentX(Component.LEFT_ALIGNMENT);
                setLayout(group, inner.row);
                if (fill(group, inner)) {
                    FillHeight.mark(group);
                }
                component = group;
            }
            grows |= FillHeight.grows(component);
            container.add(component);
        }
        FillHeight.addDividersAndGaps(container);
        return grows;
    }

    private static void setLayout(JComponent container, boolean row) {
        container.setLayout(row ? new FillHeight.Row() : new FillHeight.Column(container));
    }

    private boolean shown(Component panel) {
        for (Component c = panel; c != null && c != root; c = c.getParent()) {
            if (!c.isVisible()) {
                return false;
            }
        }
        return true;
    }

    private Rectangle bounds(Component component) {
        return SwingUtilities.convertRectangle(component.getParent(), component.getBounds(), page);
    }

    private void showMarker(Rectangle area) {
        if (marker.getParent() != page) {
            page.add(marker, 0);
        }
        marker.setBounds(area);
        marker.setVisible(true);
        page.repaint();
    }

    private void hideMarker() {
        if (marker.getParent() != null) {
            marker.getParent().remove(marker);
            page.repaint();
        }
    }

    DropMarker getMarkerForTests() {
        return marker;
    }

    /** The translucent area a drop would give the panel. */
    static final class DropMarker extends JComponent {
        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color accent = TuningStyle.color("Component.accentColor", new Color(0x2457C5));
                g2.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 50));
                g2.fillRoundRect(1, 1, getWidth() - 2, getHeight() - 2, 10, 10);
                g2.setColor(accent);
                g2.setStroke(new BasicStroke(2f));
                g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 10, 10);
            } finally {
                g2.dispose();
            }
        }
    }

}
