package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.widgets.GaugeDisplayKind;
import com.rusefi.ui.widgets.GaugeScaleOverrides;

import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Named gauge looks saved from the free layout: display style, size, scale and live-graph
 * settings. Kept in the gauges configuration, outside the layout, so they survive restarts,
 * layout loads and Reset, and are not part of layout undo or saved layout files.
 * <p>
 * The scale (min, max, danger) and the graph's range belong to the channel the template was
 * saved from; a gauge made from the template for another channel keeps only the look.
 */
final class GaugeTemplates {
    static final String NODE = "gauge_templates";
    static final String COUNT = "count";
    static final String ENTRY = "template_";
    static final String NAME = "name";
    static final int MAX_TEMPLATES = 12;
    static final int MAX_NAME = 30;
    private static final String GAUGE = "gauge";
    private static final String[] POSITION = {GaugeLayout.X, GaugeLayout.Y};
    /** Graph settings tied to the channel shown. */
    private static final String[] GRAPH_CHANNEL_KEYS = {"sensor", "auto_scale", "lower", "upper"};

    private final Node root;

    GaugeTemplates(Node gaugesConfig) {
        root = gaugesConfig.getChild(NODE);
    }

    List<Template> list() {
        int count = root.getIntProperty(COUNT, 0);
        List<Template> templates = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            templates.add(new Template(root.getChild(ENTRY + i)));
        }
        return Collections.unmodifiableList(templates);
    }

    Template find(String name) {
        for (Template template : list()) {
            if (template.getName().equalsIgnoreCase(name.trim())) {
                return template;
            }
        }
        return null;
    }

    /** True when {@code name} can be saved: it replaces a template of that name or there is room for one more. */
    boolean canSave(String name) {
        return find(name) != null || list().size() < MAX_TEMPLATES;
    }

    /** Problem with {@code name} as a template name, or null when it is fine. */
    static String checkName(String name) {
        if (name == null || name.trim().isEmpty()) {
            return "Give the template a name.";
        }
        if (name.trim().length() > MAX_NAME) {
            return "Keep the name to " + MAX_NAME + " characters.";
        }
        return null;
    }

    /** Saves {@code gauge}'s look and {@code size} as {@code name}, replacing a template of the same name. */
    void save(String name, Node gauge, Rectangle2D.Double size) {
        Template existing = find(name);
        Node node;
        if (existing != null) {
            node = existing.node;
        } else {
            int count = root.getIntProperty(COUNT, 0);
            node = root.getChild(ENTRY + count);
            root.setProperty(COUNT, count + 1);
        }
        node.getConfig().clear();
        GaugeLayout.copy(gauge, node);
        for (String key : POSITION) {
            node.getConfig().remove(key);
        }
        node.setProperty(GaugeLayout.WIDTH, size.width);
        node.setProperty(GaugeLayout.HEIGHT, size.height);
        node.setProperty(NAME, name.trim());
    }

    /** Renames {@code template}; false when another template already has {@code newName}. */
    boolean rename(Template template, String newName) {
        Template other = find(newName);
        if (other != null && other.node != template.node) {
            return false;
        }
        template.node.setProperty(NAME, newName.trim());
        return true;
    }

    void delete(Template template) {
        List<Template> kept = new ArrayList<>(list());
        kept.removeIf(t -> t.node == template.node);
        int oldCount = root.getIntProperty(COUNT, 0);
        for (int i = 0; i < kept.size(); i++) {
            Node node = kept.get(i).node;
            node.setPrefix(ENTRY + i);
            root.getConfig().put(ENTRY + i, node);
        }
        for (int i = kept.size(); i < oldCount; i++) {
            root.getConfig().remove(ENTRY + i);
        }
        root.setProperty(COUNT, kept.size());
    }

    static final class Template {
        private final Node node;

        private Template(Node node) {
            this.node = node;
        }

        String getName() {
            return node.getProperty(NAME, "");
        }

        /** The channel the template was saved from. */
        String getGaugeName() {
            return node.getProperty(GAUGE, null);
        }

        GaugeDisplayKind getDisplayKind() {
            GaugeDisplayKind kind = GaugeDisplayKind.lookup(node.getProperty(GaugesGridElement.DISPLAY, null));
            return kind == null ? GaugeDisplayKind.ROUND : kind;
        }

        double getWidth() {
            return node.getDoubleProperty(GaugeLayout.WIDTH, FreeGaugeArea.NEW_GAUGE_WIDTH);
        }

        double getHeight() {
            return node.getDoubleProperty(GaugeLayout.HEIGHT, FreeGaugeArea.NEW_GAUGE_WIDTH);
        }

        /**
         * Writes the template into a new gauge's slot showing {@code gaugeName}. For another
         * channel than the template's, the scale and graph range are left to that channel.
         */
        void applyTo(Node slot, String gaugeName) {
            GaugeLayout.copy(node, slot);
            slot.getConfig().remove(NAME);
            slot.getConfig().remove(GaugeLayout.WIDTH);
            slot.getConfig().remove(GaugeLayout.HEIGHT);
            slot.setProperty(GAUGE, gaugeName);
            if (gaugeName.equals(getGaugeName())) {
                return;
            }
            String decimals = slot.getProperty(GaugeScaleOverrides.DECIMALS, null);
            GaugeScaleOverrides.clear(slot);
            if (decimals != null) {
                slot.setProperty(GaugeScaleOverrides.DECIMALS, decimals);
            }
            for (String graph : new String[]{"top", "bottom"}) {
                Object child = slot.getConfig().get(graph);
                if (child instanceof Node) {
                    for (String key : GRAPH_CHANNEL_KEYS) {
                        ((Node) child).getConfig().remove(key);
                    }
                }
            }
        }

        @Override
        public String toString() {
            return getName();
        }
    }
}
