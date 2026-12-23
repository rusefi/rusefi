package com.rusefi.ui.widgets.tune;

import java.util.Map;

/**
 * One set of output channel values as the ECU reported them at {@link #time}, from live polling or a log.
 * Missing channels read NaN, never an older value.
 */
final class VeAutotuneFrame {
    /** Seconds on any clock that only moves forward. */
    final double time;
    final Map<String, Double> values;
    /** The user collects (Start); a frame that is not collected is judged for display only. */
    final boolean collecting;
    /** The INI sample filters pass. */
    final boolean filtersPass;

    VeAutotuneFrame(double time, Map<String, Double> values, boolean collecting, boolean filtersPass) {
        this.time = time;
        this.values = values;
        this.collecting = collecting;
        this.filtersPass = filtersPass;
    }

    double get(String channel) {
        return value(values, channel);
    }

    static double value(Map<String, Double> values, String channel) {
        if (channel == null) {
            return Double.NaN;
        }
        Double value = values.get(channel);
        return value == null ? Double.NaN : value;
    }
}
