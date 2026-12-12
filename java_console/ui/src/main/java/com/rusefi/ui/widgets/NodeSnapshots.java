package com.rusefi.ui.widgets;

import com.rusefi.core.preferences.storage.Node;

import java.util.Map;
import java.util.Objects;

/** Whole copies of a settings node, for undo steps that put a node back as it was ([tag:undo_timeline]). */
public final class NodeSnapshots {
    private NodeSnapshots() {
    }

    /** A deep copy of {@code source}: its values and, in turn, its child nodes. */
    public static Node copy(Node source) {
        Node copy = new Node();
        copyInto(source, copy);
        return copy;
    }

    /** Makes {@code target} hold what {@code snapshot} holds, keeping {@code target} itself (its parent shares it). */
    public static void restore(Node target, Node snapshot) {
        target.getConfig().clear();
        copyInto(snapshot, target);
    }

    private static void copyInto(Node source, Node target) {
        for (Map.Entry<String, Object> entry : source.getConfig().entrySet()) {
            if (entry.getValue() instanceof Node) {
                copyInto((Node) entry.getValue(), target.getChild(entry.getKey()));
            } else {
                target.getConfig().put(entry.getKey(), entry.getValue());
            }
        }
    }

    /** Equal settings, an empty child node counting as none: reading a setting can leave one behind. */
    public static boolean same(Node a, Node b) {
        return contains(a, b) && contains(b, a);
    }

    private static boolean contains(Node outer, Node inner) {
        for (Map.Entry<String, Object> entry : inner.getConfig().entrySet()) {
            Object mine = outer.getConfig().get(entry.getKey());
            if (entry.getValue() instanceof Node) {
                Node child = (Node) entry.getValue();
                if (mine instanceof Node) {
                    if (!contains((Node) mine, child)) {
                        return false;
                    }
                } else if (mine != null || !isEmpty(child)) {
                    return false;
                }
            } else if (!Objects.equals(mine, entry.getValue())) {
                return false;
            }
        }
        return true;
    }

    private static boolean isEmpty(Node node) {
        for (Object value : node.getConfig().values()) {
            if (!(value instanceof Node) || !isEmpty((Node) value)) {
                return false;
            }
        }
        return true;
    }
}
