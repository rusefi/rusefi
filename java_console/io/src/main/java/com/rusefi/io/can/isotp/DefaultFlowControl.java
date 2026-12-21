package com.rusefi.io.can.isotp;

import com.rusefi.core.net.PropertiesHolder;

public class DefaultFlowControl {
    private static final String BLOCK_SIZE_PROPERTY = "isotp_flow_control_block_size";
    private static final String SEPARATION_TIME_PROPERTY = "isotp_flow_control_separation_time_ms";
    public static final byte[] FLOW_CONTROL = {0x30, 0, 0, 0, 0, 0, 0, 0};

    public static byte[] configuredFlowControl() {
        return configuredFlowControl(false);
    }

    public static byte[] configuredFlowControl(boolean boundBursts) {
        int blockSize = configuredBlockSize();
        // Bound long replies for adapters with limited USB or serial buffering
        // while preserving a board-specific block size or explicit JVM override.
        if (boundBursts && blockSize == 0 && System.getProperty(BLOCK_SIZE_PROPERTY) == null) {
            blockSize = 8;
        }
        int milliseconds = configuredByte(SEPARATION_TIME_PROPERTY, 0x7f);
        return new byte[]{0x30, (byte) blockSize, (byte) milliseconds, 0, 0, 0, 0, 0};
    }

    public static int configuredBlockSize() {
        return configuredByte(BLOCK_SIZE_PROPERTY, 0xff);
    }

    private static int configuredByte(String property, int maximum) {
        String value = PropertiesHolder.getOverridableProperty(property, "0").trim();
        try {
            int parsed = Integer.parseInt(value);
            if (parsed >= 0 && parsed <= maximum) {
                return parsed;
            }
        } catch (NumberFormatException ignored) {
            // Report the property name and invalid value below.
        }
        throw new IllegalArgumentException(property
                + " must be an integer from 0 through " + maximum + ": " + value);
    }
}
