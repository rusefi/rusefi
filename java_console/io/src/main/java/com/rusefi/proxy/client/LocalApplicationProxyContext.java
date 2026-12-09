package com.rusefi.proxy.client;

import com.rusefi.Timeouts;

import java.io.IOException;

public interface LocalApplicationProxyContext {
    String executeGet(String url) throws IOException;

    /**
     * port on which rusEFI proxy accepts authenticator connections
     */
    int serverPortForRemoteApplications();

    /**
     * local port on which authenticator accepts connections from Tuner Studio
     */
    int authenticatorPort();

    default int startUpIdle() {
        return 6 * Timeouts.MINUTE;
    }

    default int gaugePokingPeriod() {
        return 5 * Timeouts.SECOND;
    }

    /**
     * Tuning application which was silent for this long gets replaced by us as the one who pokes the controller
     */
    default int gaugePokingIdle() {
        return Timeouts.BINARY_IO_TIMEOUT / 2;
    }
}
