package com.rusefi.io.can.isotp;

import com.rusefi.core.net.PropertiesHolder;
import org.junit.jupiter.api.Test;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FlowControlledIsoTpConnectorTest {
    private static final String PROPERTY = "isotp_flow_control_timeout_ms";

    private static void withTimeout(String value, Runnable test) {
        Properties properties = PropertiesHolder.INSTANCE.getProperties();
        Object old = properties.remove(PROPERTY);
        if (value != null) {
            properties.setProperty(PROPERTY, value);
        }
        try {
            test.run();
        } finally {
            properties.remove(PROPERTY);
            if (old != null) {
                properties.put(PROPERTY, old);
            }
        }
    }

    @Test
    void defaultAndConfiguredTimeout() {
        withTimeout(null, () -> assertEquals(200,
                FlowControlledIsoTpConnector.configuredFlowControlTimeoutMs()));
        withTimeout(" 1000 ", () -> assertEquals(1000,
                FlowControlledIsoTpConnector.configuredFlowControlTimeoutMs()));
    }

    @Test
    void rejectsInvalidTimeout() {
        for (String value : new String[]{"0", "-1", "60001", "abc", ""}) {
            withTimeout(value, () -> assertThrows(IllegalArgumentException.class,
                    FlowControlledIsoTpConnector::configuredFlowControlTimeoutMs));
        }
    }
}
