package com.rusefi.ui.widgets.tune;

import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Remembers when each indicator chip last changed and decides which chips a filtered strip shows.
 * <p>
 * An active chip (its INI expression is true) is never hidden by "Active &amp; recent". A chip that
 * changed stays on screen for {@link #HOLD_MS} after its last change, so a chip that just turned off
 * is still seen, and a chip that blinks (a cut reason the firmware alternates with 0) stays the whole
 * time it blinks. What counts as a change comes from {@link IndicatorPanel.ChipStateListener}: the
 * values seen when the ECU connects are not changes.
 * <p>
 * Chips are known by their strip key, not their place, so a change is remembered when the strip
 * is rebuilt (a chip hidden, moved or added). No Swing here: the strip asks it on the EDT, and
 * tests drive it with their own clock.
 */
public class ChipActivityTracker {
    /** Which chips a strip shows. */
    public enum Filter {
        /** Every chip, as without a filter. */
        ALL,
        /** Active chips, and chips that changed in the last {@link #HOLD_MS}. */
        ACTIVE_AND_RECENT
    }

    /** How long a chip stays on screen after its last change once it is off. */
    public static final long HOLD_MS = 60_000;
    /** How long a chip is marked as just changed, so the eye finds the one that moved. */
    public static final long JUST_CHANGED_MS = 3_000;

    private final LongSupplier clockMs;
    /** Clock time of each chip's last change; chips that have not changed are absent. */
    private final Map<String, Long> lastChangeMs = new HashMap<>();

    /** @param clockMs a monotonic clock in milliseconds */
    public ChipActivityTracker(LongSupplier clockMs) {
        this.clockMs = clockMs;
    }

    /** Uses {@link System#nanoTime()}, which wall-clock changes cannot move. */
    public ChipActivityTracker() {
        this(() -> System.nanoTime() / 1_000_000);
    }

    /** The chip stored under {@code key} changed now. */
    public void changed(String key) {
        lastChangeMs.put(key, clockMs.getAsLong());
    }

    /** Forgets every change, e.g. after a reconnect, so no chip counts as recent. */
    public void forget() {
        lastChangeMs.clear();
    }

    /**
     * Whether chip {@code key} is on screen under {@code filter}.
     *
     * @param on whether the chip's expression is true now
     */
    public boolean isShown(String key, boolean on, Filter filter) {
        switch (filter) {
            case ACTIVE_AND_RECENT:
                return on || remainingMs(key) > 0;
            case ALL:
            default:
                return true;
        }
    }

    /**
     * How long chip {@code key}, if it is off, stays on an "Active &amp; recent" strip:
     * 0 when it has not changed in the last {@link #HOLD_MS}.
     */
    public long remainingMs(String key) {
        Long last = lastChangeMs.get(key);
        if (last == null) {
            return 0;
        }
        long elapsed = clockMs.getAsLong() - last;
        return Math.max(0, HOLD_MS - elapsed);
    }

    /** Whether chip {@code key} changed in the last {@link #JUST_CHANGED_MS}. */
    public boolean isJustChanged(String key) {
        Long last = lastChangeMs.get(key);
        return last != null && clockMs.getAsLong() - last < JUST_CHANGED_MS;
    }

    /**
     * Whether chip {@code key}, off now, is still in its {@link #HOLD_MS}: the strip has to look
     * again later even if nothing changes.
     */
    public boolean isCountingDown(String key, boolean on) {
        return !on && remainingMs(key) > 0;
    }
}
