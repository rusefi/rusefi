package com.rusefi.ui.widgets.tune;

import com.rusefi.core.SensorCentral;
import com.rusefi.core.SensorSubscription;
import org.jetbrains.annotations.Nullable;

import java.util.function.LongSupplier;

/**
 * [tag:ve_trim_move] Whether the engine is stopped, for the move: RPM from every live poll. The VE Autotune tables'
 * own feed pauses while the ECU's RAM takes a write and while the tab is hidden outside live tuning; a move writes,
 * and may run while the operator looks at another tab, so it cannot take that feed's silence for a running engine.
 */
final class VeEngineWatch {
    static final String RPM = "RPMValue";
    private final LongSupplier clock;
    private volatile double rpm = Double.NaN;
    private volatile long polledAt;
    @Nullable
    private SensorCentral.ResponseListenerToken token;

    VeEngineWatch(LongSupplier clock) {
        this.clock = clock;
    }

    /** Follows every live poll from now on; once is enough. */
    void start() {
        if (token == null) {
            SensorCentral sensors = SensorCentral.getInstance();
            token = sensors.addListener(() -> poll(sensors.getOutputChannelMap().getOrDefault(RPM, Double.NaN)),
                new SensorSubscription(RPM));
        }
    }

    boolean started() {
        return token != null;
    }

    /** A live poll, on the connection thread. */
    void poll(double rpm) {
        this.rpm = rpm;
        polledAt = clock.getAsLong();
    }

    /** The newest poll is fresh and shows RPM 0. */
    boolean stopped() {
        return rpm == 0 && clock.getAsLong() - polledAt <= LiveChannelFeed.STALE_MILLIS;
    }
}
