package com.rusefi.ui.widgets.tune;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * [tag:panel_move] Where a Tuning page's panels sit once the user moved them: a tree of rows and
 * columns whose leaves are the panels' indexes in the order the INI lists them. Every operation
 * returns a new, normalized tree: no row or column with a single child, and no row directly inside
 * a row (or column inside a column).
 */
final class PanelArrangement {
    /** Where a dragged panel lands: a side of another panel, onto it (swap), or an edge of the page. */
    enum Zone {
        LEFT, RIGHT, TOP, BOTTOM, SWAP;

        boolean horizontal() {
            return this == LEFT || this == RIGHT;
        }

        boolean first() {
            return this == LEFT || this == TOP;
        }
    }

    private PanelArrangement() {
    }

    abstract static class Node {
        abstract void leaves(List<Integer> into);

        final List<Integer> leaves() {
            List<Integer> leaves = new ArrayList<>();
            leaves(leaves);
            return leaves;
        }
    }

    static final class Leaf extends Node {
        final int index;

        Leaf(int index) {
            this.index = index;
        }

        @Override
        void leaves(List<Integer> into) {
            into.add(index);
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Leaf && ((Leaf) o).index == index;
        }

        @Override
        public int hashCode() {
            return index;
        }

        @Override
        public String toString() {
            return Integer.toString(index);
        }
    }

    static final class Split extends Node {
        /** Side by side when true, stacked when false. */
        final boolean row;
        final List<Node> children;

        Split(boolean row, List<Node> children) {
            this.row = row;
            this.children = Collections.unmodifiableList(new ArrayList<>(children));
        }

        @Override
        void leaves(List<Integer> into) {
            for (Node child : children) {
                child.leaves(into);
            }
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Split && ((Split) o).row == row && ((Split) o).children.equals(children);
        }

        @Override
        public int hashCode() {
            return children.hashCode() * 2 + (row ? 1 : 0);
        }

        @Override
        public String toString() {
            StringBuilder text = new StringBuilder(row ? "R(" : "C(");
            for (int i = 0; i < children.size(); i++) {
                if (i > 0) {
                    text.append(',');
                }
                text.append(children.get(i));
            }
            return text.append(')').toString();
        }
    }

    /** The INI's own arrangement: all panels in one row or one column. */
    static Node initial(boolean row, int count) {
        List<Node> leaves = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            leaves.add(new Leaf(i));
        }
        return normalize(new Split(row, leaves));
    }

    /** Puts {@code dragged} beside {@code target}, or swaps the two. */
    static Node move(Node tree, int dragged, int target, Zone zone) {
        if (dragged == target) {
            return tree;
        }
        if (zone == Zone.SWAP) {
            return swap(tree, dragged, target);
        }
        Node rest = remove(tree, dragged);
        if (rest == null) {
            return tree;
        }
        return normalize(besideTarget(rest, dragged, target, zone));
    }

    /** Puts {@code dragged} along a whole edge of the page; the others turn to run along it. */
    static Node dock(Node tree, int dragged, Zone edge) {
        if (edge == Zone.SWAP) {
            return tree;
        }
        Node rest = remove(tree, dragged);
        if (rest == null) {
            return tree;
        }
        boolean row = edge.horizontal();
        if (rest instanceof Split && ((Split) rest).row == row) {
            // three stacked panels docking one to the top leave the other two side by side
            rest = new Split(!row, ((Split) rest).children);
        }
        Leaf leaf = new Leaf(dragged);
        List<Node> children = edge.first() ? listOf(leaf, rest) : listOf(rest, leaf);
        return normalize(new Split(row, children));
    }

    private static Node swap(Node node, int a, int b) {
        if (node instanceof Leaf) {
            int index = ((Leaf) node).index;
            return index == a ? new Leaf(b) : index == b ? new Leaf(a) : node;
        }
        Split split = (Split) node;
        List<Node> children = new ArrayList<>();
        for (Node child : split.children) {
            children.add(swap(child, a, b));
        }
        return new Split(split.row, children);
    }

    /** The tree without that panel, or null when nothing else is left. */
    private static Node remove(Node node, int index) {
        if (node instanceof Leaf) {
            return ((Leaf) node).index == index ? null : node;
        }
        Split split = (Split) node;
        List<Node> children = new ArrayList<>();
        for (Node child : split.children) {
            Node kept = remove(child, index);
            if (kept != null) {
                children.add(kept);
            }
        }
        if (children.isEmpty()) {
            return null;
        }
        return normalize(new Split(split.row, children));
    }

    private static Node besideTarget(Node node, int dragged, int target, Zone zone) {
        Leaf leaf = new Leaf(dragged);
        if (node instanceof Leaf) {
            if (((Leaf) node).index != target) {
                return node;
            }
            return new Split(zone.horizontal(), zone.first() ? listOf(leaf, node) : listOf(node, leaf));
        }
        Split split = (Split) node;
        List<Node> children = new ArrayList<>();
        for (Node child : split.children) {
            boolean isTarget = child instanceof Leaf && ((Leaf) child).index == target;
            if (isTarget && split.row == zone.horizontal()) {
                // the same direction as this row or column: join it next to the target
                if (zone.first()) {
                    children.add(leaf);
                    children.add(child);
                } else {
                    children.add(child);
                    children.add(leaf);
                }
            } else {
                children.add(besideTarget(child, dragged, target, zone));
            }
        }
        return new Split(split.row, children);
    }

    static Node normalize(Node node) {
        if (node instanceof Leaf) {
            return node;
        }
        Split split = (Split) node;
        List<Node> children = new ArrayList<>();
        for (Node child : split.children) {
            Node normal = normalize(child);
            if (normal instanceof Split && ((Split) normal).row == split.row) {
                children.addAll(((Split) normal).children);
            } else {
                children.add(normal);
            }
        }
        if (children.size() == 1) {
            return children.get(0);
        }
        return new Split(split.row, children);
    }

    /** Text such as {@code R(0,C(1,2))}, as {@link #parse} reads it. */
    static String encode(Node tree) {
        return tree.toString();
    }

    /** The tree, or null unless it holds each of {@code count} panels exactly once. */
    static Node parse(String text, int count) {
        if (text == null) {
            return null;
        }
        int[] position = {0};
        Node tree;
        try {
            tree = parseNode(text, position);
        } catch (IllegalArgumentException damaged) {
            return null;
        }
        if (tree == null || position[0] != text.length()) {
            return null;
        }
        List<Integer> leaves = tree.leaves();
        if (leaves.size() != count) {
            return null;
        }
        boolean[] seen = new boolean[count];
        for (int index : leaves) {
            if (index < 0 || index >= count || seen[index]) {
                return null;
            }
            seen[index] = true;
        }
        return normalize(tree);
    }

    private static Node parseNode(String text, int[] position) {
        if (position[0] >= text.length()) {
            throw new IllegalArgumentException();
        }
        char c = text.charAt(position[0]);
        if (c == 'R' || c == 'C') {
            position[0]++;
            expect(text, position, '(');
            List<Node> children = new ArrayList<>();
            children.add(parseNode(text, position));
            while (position[0] < text.length() && text.charAt(position[0]) == ',') {
                position[0]++;
                children.add(parseNode(text, position));
            }
            expect(text, position, ')');
            return new Split(c == 'R', children);
        }
        int start = position[0];
        while (position[0] < text.length() && Character.isDigit(text.charAt(position[0]))) {
            position[0]++;
        }
        if (start == position[0] || position[0] - start > 4) {
            throw new IllegalArgumentException();
        }
        return new Leaf(Integer.parseInt(text.substring(start, position[0])));
    }

    private static void expect(String text, int[] position, char c) {
        if (position[0] >= text.length() || text.charAt(position[0]) != c) {
            throw new IllegalArgumentException();
        }
        position[0]++;
    }

    private static List<Node> listOf(Node a, Node b) {
        List<Node> list = new ArrayList<>();
        list.add(a);
        list.add(b);
        return list;
    }
}
