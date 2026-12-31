package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies poll timing and collection state across batched drains and continuity breaks after overflow. */
class VeSampleQueueTest {
    @Test
    void remoteSamplesKeepTheOwnersTiming() {
        VeSampleQueue.FrameClock clock = new VeSampleQueue.FrameClock();
        long owner = 1_765_000_000_000L;
        // Relayed samples 10 ms apart that arrive in bursts: arrival time says nothing.
        double first = clock.time(owner, 5_000_000_000L);
        assertEquals(0.010, clock.time(owner + 10, 5_000_100_000L) - first, 1e-9);
        assertEquals(0.020, clock.time(owner + 20, 5_000_200_000L) - first, 1e-9);
        assertEquals(0.030, clock.time(owner + 30, 5_090_000_000L) - first, 1e-9);
        // The owner's clock steps back: a fresh start after a pause the engine sees as a gap.
        double back = clock.time(owner - 60_000, 5_100_000_000L);
        assertTrue(back - (first + 0.030) > 0.25, "after a step back " + back);
        assertEquals(0.010, clock.time(owner - 59_990, 5_100_000_100L) - back, 1e-9);
        // A direct link has no acquisition time: arrival time, again after a gap.
        double local = clock.time(0, 7_000_000_000L);
        assertTrue(local - back > 0.25);
        assertEquals(0.005, clock.time(0, 7_005_000_000L) - local, 1e-9);
    }

    @Test
    void drainsEveryPollWithItsOwnValuesAndCollectionState() {
        VeSampleQueue queue = new VeSampleQueue(new String[]{"rpm"});
        VeSampleQueue.FrameClock clock = new VeSampleQueue.FrameClock();
        Map<String, Double> frame = new HashMap<>();
        frame.put("rpm", 1000.0);
        frame.put("unused", 10.0);
        queue.offer(0, 0, frame);
        queue.setCollecting(true);
        frame.put("rpm", 1200.0);
        queue.offer(0, 10_000_000, frame);
        queue.setCollecting(false);
        frame.clear();
        queue.offer(0, 20_000_000, frame);
        List<Double> times = new ArrayList<>();
        Map<String, Double> latest = queue.drainTo(clock, (time, values, collecting) -> {
            assertEquals(1, values.size());
            assertEquals(times.size() == 1, collecting);
            if (times.size() < 2) {
                assertEquals(1000 + 200 * times.size(), values.get("rpm"), 0);
            }
            times.add(time);
        });
        assertEquals(java.util.Arrays.asList(0.0, 0.01, 0.02), times);
        assertTrue(latest.get("rpm").isNaN());
        assertNull(queue.drainTo(clock, (time, values, collecting) -> fail()));
    }

    @Test
    void overflowKeepsNewestFramesAndBreaksContinuity() {
        VeSampleQueue queue = new VeSampleQueue(new String[]{"rpm"});
        VeSampleQueue.FrameClock clock = new VeSampleQueue.FrameClock();
        Map<String, Double> frame = new HashMap<>();
        queue.offer(0, 0, frame);
        queue.drainTo(clock, (time, values, collecting) -> assertEquals(0, time));
        for (int i = 0; i < VeSampleQueue.CAPACITY + 100; i++) {
            frame.put("rpm", (double) i);
            queue.offer(0, i * 1_000L, frame);
        }
        List<Double> times = new ArrayList<>();
        queue.drainTo(clock, (time, values, collecting) -> {
            assertEquals(100 + times.size(), values.get("rpm"), 0);
            times.add(time);
        });
        assertEquals(VeSampleQueue.CAPACITY, times.size());
        assertTrue(times.get(0) > 0.25);
        assertEquals(0.000001, times.get(1) - times.get(0), 1e-9);
    }
}
