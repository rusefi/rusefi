package com.rusefi.ui;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;

import static org.junit.jupiter.api.Assertions.*;

/** [tag:undo_timeline] The undo keys take back the most recent change, whichever history holds it. */
class UndoTimelineTest {
    /** A history of named steps, stamped as the timeline asks. */
    static final class FakeSource implements UndoTimeline.Source {
        private final UndoTimeline timeline;
        private final String name;
        final Deque<long[]> undo = new ArrayDeque<>();
        final Deque<long[]> redo = new ArrayDeque<>();
        boolean available = true;

        FakeSource(UndoTimeline timeline, String name) {
            this.timeline = timeline;
            this.name = name;
            timeline.register(this);
        }

        void edit() {
            undo.push(new long[]{timeline.edited()});
            redo.clear();
        }

        @Override
        public long undoStamp() {
            return undo.isEmpty() ? UndoTimeline.NONE : undo.peek()[0];
        }

        @Override
        public long redoStamp() {
            return redo.isEmpty() ? UndoTimeline.NONE : redo.peek()[0];
        }

        @Override
        public String undo() {
            undo.pop();
            redo.push(new long[]{timeline.stamp()});
            return name;
        }

        @Override
        public String redo() {
            redo.pop();
            undo.push(new long[]{timeline.stamp()});
            return name;
        }

        @Override
        public boolean isAvailable() {
            return available;
        }
    }

    private final UndoTimeline timeline = new UndoTimeline();
    private final FakeSource tune = new FakeSource(timeline, "tune");
    private final FakeSource gauges = new FakeSource(timeline, "gauges");

    private String undo() {
        UndoTimeline.Source source = timeline.next(true);
        return source == null ? null : source.undo();
    }

    private String redo() {
        UndoTimeline.Source source = timeline.next(false);
        return source == null ? null : source.redo();
    }

    @Test
    void undoTakesBackTheMostRecentChangeAcrossHistories() {
        tune.edit();
        gauges.edit();
        tune.edit();
        assertEquals("tune", undo());
        assertEquals("gauges", undo());
        assertEquals("tune", undo());
        assertNull(undo(), "nothing left");
    }

    @Test
    void redoBringsStepsBackInTheOrderTheyWereUndone() {
        tune.edit();
        gauges.edit();
        assertEquals("gauges", undo());
        assertEquals("tune", undo());
        assertEquals("tune", redo(), "the last undone comes back first");
        assertEquals("gauges", redo());
        assertNull(redo());
        assertEquals("gauges", undo(), "and undo goes on from there");
    }

    @Test
    void aNewChangeAnywhereEndsWhatCanBeRedone() {
        gauges.edit();
        assertEquals("gauges", undo());
        tune.edit();
        assertNull(redo(), "the gauge step was undone before the new tune change");
        assertEquals("tune", undo());
        assertEquals("tune", redo(), "a step undone after the last change can come back");
    }

    @Test
    void anUnavailableHistoryIsSkipped() {
        tune.edit();
        gauges.edit();
        gauges.available = false;
        assertEquals("tune", undo(), "the gauges are not on screen");
        gauges.available = true;
        assertEquals("gauges", undo());
    }

    @Test
    void aHistoryThatClearsItselfNeedsNoNotice() {
        tune.edit();
        gauges.edit();
        gauges.undo.clear();
        assertEquals("tune", undo());
        timeline.unregister(tune);
        tune.edit();
        assertNull(undo(), "an unregistered history is not reached");
    }
}
