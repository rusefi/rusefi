package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.widgets.NodeSnapshots;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * The Gauges tab's right-click changes (which gauge, Display as, Scale…, live graph options) on the console's
 * undo order ([tag:undo_timeline]). Each step is a copy of one gauge slot's settings, kept by the slot's name in
 * the tab's settings, so it still applies after the grid or free gauges are built again. Arranging, a grid
 * size, a mode switch, a loaded or reset layout renumber or replace the slots, so they clear the history.
 */
final class GaugeEditHistory implements UndoTimeline.Source {
    /** Runs a change of one slot's settings under a label, as in "Undid: gauge type changed". */
    interface Recorder {
        Recorder NONE = (slot, label, change) -> change.run();

        void record(Node slot, String label, Runnable change);
    }

    static final String GAUGE_CHANGED = "gauge changed";
    static final String TYPE_CHANGED = "gauge type changed";
    static final String SCALE_CHANGED = "gauge scale changed";
    static final String GRAPH_PERIOD_CHANGED = "graph period changed";
    static final String GRAPH_SCALE_CHANGED = "graph scale changed";
    /** Steps kept, as the tune keeps. */
    static final int LIMIT = 15;

    private static final class Step {
        final String slotKey;
        final Node snapshot;
        final String label;
        final long stamp;

        Step(String slotKey, Node snapshot, String label, long stamp) {
            this.slotKey = slotKey;
            this.snapshot = snapshot;
            this.label = label;
            this.stamp = stamp;
        }
    }

    private final UndoTimeline timeline;
    private final Node config;
    private final Consumer<Node> restored;
    private final BooleanSupplier available;
    private final Deque<Step> undoSteps = new ArrayDeque<>();
    private final Deque<Step> redoSteps = new ArrayDeque<>();
    private boolean recording;

    /**
     * @param config   the tab's settings, holding the slots
     * @param restored rebuilds the gauge of a slot that undo or redo put back
     */
    GaugeEditHistory(UndoTimeline timeline, Node config, Consumer<Node> restored, BooleanSupplier available) {
        this.timeline = timeline;
        this.config = config;
        this.restored = restored;
        this.available = available;
    }

    final Recorder recorder = this::record;

    private void record(Node slot, String label, Runnable change) {
        String key = recording ? null : keyOf(slot);
        if (key == null) {
            change.run();
            return;
        }
        Node before = NodeSnapshots.copy(slot);
        recording = true;
        try {
            change.run();
        } finally {
            recording = false;
        }
        if (NodeSnapshots.same(before, slot)) {
            return;
        }
        undoSteps.push(new Step(key, before, label, timeline.edited()));
        while (undoSteps.size() > LIMIT) {
            undoSteps.removeLast();
        }
        redoSteps.clear();
    }

    /** The slot's name in the tab's settings, or null for a node the tab does not hold. */
    private String keyOf(Node slot) {
        for (Map.Entry<String, Object> entry : config.getConfig().entrySet()) {
            if (entry.getValue() == slot
                || entry.getValue() instanceof Node && ((Node) entry.getValue()).getConfig() == slot.getConfig()) {
                return entry.getKey();
            }
        }
        return null;
    }

    void clear() {
        undoSteps.clear();
        redoSteps.clear();
    }

    private String step(Deque<Step> from, Deque<Step> to) {
        Step step = from.poll();
        if (step == null) {
            return null;
        }
        Node slot = config.getChild(step.slotKey);
        to.push(new Step(step.slotKey, NodeSnapshots.copy(slot), step.label, timeline.stamp()));
        NodeSnapshots.restore(slot, step.snapshot);
        restored.accept(slot);
        return step.label;
    }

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
        return available.getAsBoolean();
    }
}
