package com.rusefi.io;

import com.devexperts.logging.Logging;
import com.rusefi.binaryprotocol.BinaryProtocol;

import java.io.IOException;

public class BootloaderCommsHelper {
    private static final Logging log = Logging.getLogging(BootloaderCommsHelper.class);

    static boolean sendBootloaderRebootCommand(IoStream stream, UpdateOperationCallbacks callbacks, String cmd) {
        byte[] command = BinaryProtocol.getTextCommandBytes(cmd);
        try {
            stream.sendPacket(command);
            log.info(String.format("Reboot command [%s] sent into %s", cmd, stream));
            callbacks.logLine("Asked the ECU to restart in update mode.");
            return true;
        } catch (IOException e) {
            callbacks.logLine("Couldn't ask the ECU to restart: " + e);
            return false;
        }
    }
}
