package com.rusefi.binaryprotocol.test;

import com.rusefi.io.tcp.BinaryProtocolServer;

import java.io.IOException;

/**
 * Starts a fake device with TCP connector at {@link BinaryProtocolServer#DEFAULT_PROXY_PORT} port:
 * tuning software configured for the console proxy finds a Java ECU there, no console and no hardware needed
 *
 * @see TcpServerSandbox same ECU on the simulator port
 */
class BinaryProtocolServerSandbox {
    public static void main(String[] args) throws IOException {
        TcpServerSandbox.start(BinaryProtocolServer.DEFAULT_PROXY_PORT);
    }
}
