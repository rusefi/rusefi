package com.rusefi.ui;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * [tag:undo_timeline] One undo order for the console: Ctrl+Z takes back the most recent change, whether a tune
 * value or a gauge edit, and Ctrl+Y redoes in the same order.
 * <p>
 * Each history (the tune, the Tuning gauge strip, the Gauges tab's gauges) keeps its own steps and registers as
 * a {@link Source}. Every step carries a stamp from {@link #edited()} (a new change) or {@link #stamp()} (a step
 * moved by undo or redo), and the keys go to the source whose newest step has the highest stamp. A history
 * that clears itself or caps its length needs no notice: it simply reports what it still has.
 * <p>
 * Redo follows the usual rule: a new change anywhere ends what can be redone, so a source's undone step counts
 * only if it was undone after the latest new change.
 */
public final class UndoTimeline {
    /** No step. */
    public static final long NONE = Long.MIN_VALUE;

    /** A history the undo keys can reach. */
    public interface Source {
        /** The stamp of the step Undo would take back, or {@link #NONE}. */
        long undoStamp();

        /** The stamp of the step Redo would bring back (when it was undone), or {@link #NONE}. */
        long redoStamp();

        /** Takes back the newest step; returns what it was, for the note, e.g. "tune change". */
        String undo();

        /** Brings back the newest undone step; returns what it was. */
        String redo();

        /** Whether the keys may reach this history now, e.g. its gauges are on screen. */
        default boolean isAvailable() {
            return true;
        }
    }

    private final List<Source> sources = new CopyOnWriteArrayList<>();
    private long clock;
    private long lastEdit = NONE;

    public void register(Source source) {
        if (!sources.contains(source)) {
            sources.add(source);
        }
    }

    public void unregister(Source source) {
        sources.remove(source);
    }

    /** A stamp for a step moved by undo or redo. */
    public synchronized long stamp() {
        return ++clock;
    }

    /** A stamp for a new change: it also ends what can be redone, in every history. */
    public synchronized long edited() {
        lastEdit = ++clock;
        return lastEdit;
    }

    /**
     * The history whose step the key would undo ({@code undo}) or redo, among those {@code allowed} and
     * available; null when there is none.
     */
    public Source next(boolean undo, java.util.function.Predicate<Source> allowed) {
        Source best = null;
        long bestStamp = NONE;
        long redoFloor;
        synchronized (this) {
            redoFloor = lastEdit;
        }
        for (Source source : sources) {
            if (!source.isAvailable() || !allowed.test(source)) {
                continue;
            }
            long stamp = undo ? source.undoStamp() : source.redoStamp();
            if (stamp == NONE || !undo && stamp <= redoFloor) {
                continue;
            }
            if (best == null || stamp > bestStamp) {
                best = source;
                bestStamp = stamp;
            }
        }
        return best;
    }

    public Source next(boolean undo) {
        return next(undo, source -> true);
    }
}
