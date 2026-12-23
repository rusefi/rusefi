package com.rusefi.ui.widgets.tune;

/**
 * Why an operating point was not learned for one VE table, with the short text the user sees. Each moment
 * counts under the first reason that applies, in this order: table stops, engine-wide checks
 * ({@link VeAutotuneEngine}), then the checks of one cylinder.
 */
enum VeRejectReason {
    BANK_MISMATCH("Cylinder is on another fuel bank"),
    CHANNELS_UNMATCHED("Wideband and trims do not match"),
    UNITS_MISMATCH("Load reading and table use different units"),
    // engine-wide
    NO_RPM("No RPM reading"),
    RPM_RANGE("RPM below 600 or above 7000"),
    FILTERED("Blocked by a sample filter"),
    SLOW_DATA("Live data too slow"),
    DATA_GAP("Live data paused or just started"),
    STARTING("Engine starting"),
    AFTER_START("After-start enrichment"),
    /** [tag:ve_wait_for_warm] The tune adds fuel for coolant temperature, and the setting waits for that to end. */
    WARM_UP("Warm-up enrichment"),
    FUEL_CUT("Fuel cut"),
    IGNITION_CUT("Ignition cut"),
    GEAR_SHIFT("Gear shift"),
    ACCEL_ENRICHMENT("Acceleration enrichment"),
    EXTRA_FUEL("Other fuel correction active"),
    TRANSIENT("RPM, load or throttle changing"),
    // one cylinder
    NO_POSITION("No RPM or load reading"),
    NO_LAMBDA("No wideband reading"),
    WIDEBAND_NOT_READY("Wideband not ready"),
    NO_TARGET("No target reading"),
    NO_EGO("No closed-loop correction reading"),
    OFF_TABLE("Outside the table"),
    ECU_VE_MISMATCH("ECU is using a different VE value"),
    VE_CHANGED("VE just changed here: waiting for readings with the new value"),
    REVERSION("Exhaust reversion: false lean reading"),
    /**
     * [tag:ve_range_edge] The mixture against its target is not a number (a reading the factor is computed from is
     * infinite). A reading only far off counts at the edge of the range ({@link VeCellStatistics#limited}).
     */
    FACTOR_RANGE("Mixture reading not a number"),
    /** [tag:ve_lug_filter] Low RPM with the load in the lugging filter's zone ({@link VeLimits#lugging}). */
    LUGGING("Engine lugging");

    final String text;

    VeRejectReason(String text) {
        this.text = text;
    }
}
