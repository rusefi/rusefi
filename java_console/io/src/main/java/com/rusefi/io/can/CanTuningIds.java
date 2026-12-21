package com.rusefi.io.can;

import static com.rusefi.config.generated.VariableRegistryValues.CAN_ECU_SERIAL_RX_ID;
import static com.rusefi.config.generated.VariableRegistryValues.CAN_ECU_SERIAL_TX_ID;

/** Human-readable description of the standard (11-bit) CAN IDs used for tuning over ISO-TP. */
final class CanTuningIds {
    private CanTuningIds() {
    }

    /** Names are from the tuner's side: the ECU receives on what the tuner transmits. */
    static String describe() {
        return String.format("tuner TX (to ECU) SID 0x%X, tuner RX (from ECU) SID 0x%X",
            CAN_ECU_SERIAL_RX_ID, CAN_ECU_SERIAL_TX_ID);
    }

    static String openedMessage(String transport) {
        return "CAN tuning stream opened on " + transport + ": " + describe();
    }
}
