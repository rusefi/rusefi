package com.rusefi.ui.widgets.tune;

/** Display categories shared by the cell legend and session summary. */
final class VeCellNeed {
    enum Look {
        /** The status is "within the band", as the done mark says it. */
        DONE("Done"),
        /** Has a number outside its band: the AFR error view's. */
        STILL_OFF("Still off"),
        /** Has data, and no number outside its band. */
        RIDE_MORE("Ride more"),
        NO_DATA("No data yet"),
        CANNOT("Cannot be tuned now");

        final String label;

        Look(String label) {
            this.label = label;
        }
    }

    private VeCellNeed() {
    }
}
