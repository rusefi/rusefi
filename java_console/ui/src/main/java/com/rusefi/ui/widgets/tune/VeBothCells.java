package com.rusefi.ui.widgets.tune;

/** Text supplied to the cell target when two cylinders share a display. */
final class VeBothCells {
    /** The band and the other cylinder's line. */
    static final class Words {
        final String band;
        /** The band where the box is too narrow for {@link #band} in either of its two sizes. */
        final String shortBand;
        final VeStatus.Level level;
        /** The other cylinder's line without its name; empty for none. */
        final String line;

        Words(String band, String shortBand, VeStatus.Level level, String line) {
            this.band = band;
            this.shortBand = shortBand;
            this.level = level;
            this.line = line;
        }
    }

    static final String BOTH_DONE = "Both done - move on";
    static final String BOTH_DONE_SHORT = "Both done";
    static final String HOLD = "%s done - hold for %s";
    static final String HOLD_SHORT = "Hold for %s";
    static final String MOVE_ON = "%s done - move on";
    static final String MOVE_ON_SHORT = "Move on";
    static final String NOT_DONE = "%s done, %s not done";
    static final String NOT_DONE_SHORT = "%s not done";

    private VeBothCells() {
    }

}
