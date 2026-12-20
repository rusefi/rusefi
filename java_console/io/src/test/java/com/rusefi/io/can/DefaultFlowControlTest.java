package com.rusefi.io.can;

import com.rusefi.core.net.PropertiesHolder;
import com.rusefi.io.can.isotp.DefaultFlowControl;
import org.junit.jupiter.api.Test;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DefaultFlowControlTest {
    private static final String BLOCK_SIZE = "isotp_flow_control_block_size";
    private static final String SEPARATION_TIME = "isotp_flow_control_separation_time_ms";

    private static void withFlowControl(String blockSize, String separationTime, Runnable test) {
        Properties properties = PropertiesHolder.INSTANCE.getProperties();
        Object oldBlockSize = properties.remove(BLOCK_SIZE);
        Object oldSeparationTime = properties.remove(SEPARATION_TIME);
        if (blockSize != null) {
            properties.setProperty(BLOCK_SIZE, blockSize);
        }
        if (separationTime != null) {
            properties.setProperty(SEPARATION_TIME, separationTime);
        }
        try {
            test.run();
        } finally {
            properties.remove(BLOCK_SIZE);
            properties.remove(SEPARATION_TIME);
            if (oldBlockSize != null) {
                properties.put(BLOCK_SIZE, oldBlockSize);
            }
            if (oldSeparationTime != null) {
                properties.put(SEPARATION_TIME, oldSeparationTime);
            }
        }
    }

    @Test
    void configuredSeparationTimeIsAdvertised() {
        withFlowControl(" 8 ", " 1 ", () -> assertArrayEquals(
                new byte[]{0x30, 8, 1, 0, 0, 0, 0, 0},
                DefaultFlowControl.configuredFlowControl()));
    }

    @Test
    void candleLightHonorsBoardPacingAndExplicitUnlimitedOverride() {
        withFlowControl("4", "2", () -> assertArrayEquals(
            new byte[]{0x30, 4, 2, 0, 0, 0, 0, 0}, DefaultFlowControl.configuredFlowControl(true)));
        String old = System.setProperty(BLOCK_SIZE, "0");
        try {
            withFlowControl("4", "0", () -> assertArrayEquals(
                DefaultFlowControl.FLOW_CONTROL, DefaultFlowControl.configuredFlowControl(true)));
        } finally {
            if (old == null) {
                System.clearProperty(BLOCK_SIZE);
            } else {
                System.setProperty(BLOCK_SIZE, old);
            }
        }
    }

    @Test
    void defaultRemainsUnpaced() {
        withFlowControl(null, null, () -> assertArrayEquals(
                DefaultFlowControl.FLOW_CONTROL,
                DefaultFlowControl.configuredFlowControl()));
    }

    @Test
    void invalidSeparationTimeIsRejected() {
        for (String value : new String[]{"-1", "128", "abc", ""}) {
            withFlowControl("0", value, () -> assertThrows(IllegalArgumentException.class,
                    DefaultFlowControl::configuredFlowControl));
        }
        withFlowControl("256", "0", () -> assertThrows(IllegalArgumentException.class,
                DefaultFlowControl::configuredFlowControl));
    }
}
