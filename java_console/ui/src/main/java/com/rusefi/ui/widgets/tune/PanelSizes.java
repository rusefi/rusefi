package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;

import javax.swing.JComponent;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

/**
 * [tag:panel_sizes] Remembers a Tuning page's divider positions between visits and runs. They are
 * kept per page with a signature of its rows and columns of panels: when the page changes shape,
 * such as after a firmware update with a different INI, the saved sizes no longer match and the
 * page opens with its natural sizes.
 */
final class PanelSizes {
    static final String NODE = "panel_sizes";
    static final String LAYOUT = "layout";
    static final String SIZES = "sizes";
    private static final String NONE = "-";

    private PanelSizes() {
    }

    /** The containers holding dividers under {@code root}, in component order. */
    static List<Container> groups(Container root) {
        List<Container> groups = new ArrayList<>();
        collect(root, groups);
        return groups;
    }

    private static void collect(Container container, List<Container> groups) {
        boolean holdsDivider = false;
        for (Component child : container.getComponents()) {
            holdsDivider |= child instanceof PanelDivider;
        }
        if (holdsDivider) {
            groups.add(container);
        }
        for (Component child : container.getComponents()) {
            if (child instanceof Container && !(child instanceof PanelDivider)) {
                collect((Container) child, groups);
            }
        }
    }

    private static List<JComponent> blocks(Container group) {
        List<JComponent> blocks = new ArrayList<>();
        for (Component child : group.getComponents()) {
            if (!(child instanceof PanelDivider) && child instanceof JComponent) {
                blocks.add((JComponent) child);
            }
        }
        return blocks;
    }

    /** Each row (R) or column (C) of panels, and which of them grow (g) or keep their size (f). */
    static String signature(Container root) {
        StringBuilder signature = new StringBuilder();
        for (Container group : groups(root)) {
            if (signature.length() > 0) {
                signature.append('|');
            }
            signature.append(group.getLayout() instanceof FillHeight.Row ? 'R' : 'C').append(':');
            for (JComponent block : blocks(group)) {
                signature.append(FillHeight.grows(block) ? 'g' : 'f');
            }
        }
        return signature.toString();
    }

    static boolean isCustomized(Container root) {
        for (Container group : groups(root)) {
            for (JComponent block : blocks(group)) {
                if (block.getClientProperty(FillHeight.WEIGHT) != null || block.getClientProperty(FillHeight.SIZE) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    static void save(Container root, Node page) {
        if (!isCustomized(root)) {
            page.getConfig().remove(LAYOUT);
            page.getConfig().remove(SIZES);
            return;
        }
        StringBuilder sizes = new StringBuilder();
        for (Container group : groups(root)) {
            for (JComponent block : blocks(group)) {
                if (sizes.length() > 0) {
                    sizes.append(',');
                }
                Object weight = block.getClientProperty(FillHeight.WEIGHT);
                Object size = block.getClientProperty(FillHeight.SIZE);
                if (weight instanceof Double) {
                    // whole pixels: no decimal separator to depend on the locale
                    sizes.append('w').append(Math.round((Double) weight));
                } else if (size instanceof Integer) {
                    sizes.append('s').append(size);
                } else {
                    sizes.append(NONE);
                }
            }
        }
        page.setProperty(LAYOUT, signature(root));
        page.setProperty(SIZES, sizes.toString());
    }

    /** Applies saved sizes when the page still has the shape they were saved for. */
    static boolean restore(Container root, Node page) {
        String layout = page.getProperty(LAYOUT, null);
        String saved = page.getProperty(SIZES, null);
        if (layout == null || saved == null || !layout.equals(signature(root))) {
            return false;
        }
        String[] values = saved.split(",", -1);
        List<JComponent> blocks = new ArrayList<>();
        for (Container group : groups(root)) {
            blocks.addAll(blocks(group));
        }
        if (values.length != blocks.size()) {
            return false;
        }
        for (int i = 0; i < values.length; i++) {
            JComponent block = blocks.get(i);
            String value = values[i];
            try {
                if (value.startsWith("w") && FillHeight.grows(block)) {
                    block.putClientProperty(FillHeight.WEIGHT, (double) Integer.parseInt(value.substring(1)));
                } else if (value.startsWith("s") && !FillHeight.grows(block)) {
                    block.putClientProperty(FillHeight.SIZE, Integer.parseInt(value.substring(1)));
                }
            } catch (NumberFormatException damaged) {
                clear(root);
                return false;
            }
        }
        return true;
    }

    /** Every divider back to the panels' natural sizes. */
    static void clear(Container root) {
        for (Container group : groups(root)) {
            for (JComponent block : blocks(group)) {
                block.putClientProperty(FillHeight.WEIGHT, null);
                block.putClientProperty(FillHeight.SIZE, null);
            }
            group.revalidate();
            group.repaint();
        }
    }
}
