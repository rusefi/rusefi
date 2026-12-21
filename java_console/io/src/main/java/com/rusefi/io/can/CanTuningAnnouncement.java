package com.rusefi.io.can;

import com.devexperts.logging.Logging;
import com.rusefi.enums.bench_test_packet_ids_e;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

import static com.devexperts.logging.Logging.getLogging;
import static com.rusefi.config.generated.VariableRegistryValues.CAN_ECU_SERIAL_RX_ID;
import static com.rusefi.config.generated.VariableRegistryValues.CAN_ECU_SERIAL_TX_ID;

/**
 * Checks the ECU's periodic announcement of its tuning CAN IDs against the IDs this console uses.
 * The announced IDs are only reported: the console keeps using its compiled-in IDs.
 * Firmware side: announceCanConsole() in ts_can_channel.cpp.
 */
final class CanTuningAnnouncement {
    private static final Logging log = getLogging(CanTuningAnnouncement.class);

    /** Extended (29-bit) ID of the announcement frame. */
    static final CanAddress ADDRESS = new CanAddress(bench_test_packet_ids_e.ECU_ISO_TP_SETTINGS.get(), true);

    /** Two little-endian uint32: ECU-to-tuner ID, then tuner-to-ECU ID. */
    private static final int PAYLOAD_SIZE = 2 * Integer.BYTES;

    // The ECU repeats the frame several times per second: report each distinct payload once.
    private byte[] lastReported;

    static boolean isAnnouncement(int id, boolean extended) {
        return extended && id == ADDRESS.getId();
    }

    /**
     * @return null when the announced IDs match the console's, otherwise a description of the mismatch
     */
    static String describeMismatch(byte[] payload) {
        if (payload.length < PAYLOAD_SIZE) {
            return "ECU tuning ID announcement is " + payload.length + " byte(s), expected " + PAYLOAD_SIZE;
        }
        ByteBuffer buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN);
        long ecuToTuner = Integer.toUnsignedLong(buffer.getInt());
        long tunerToEcu = Integer.toUnsignedLong(buffer.getInt());
        if (ecuToTuner == CAN_ECU_SERIAL_TX_ID && tunerToEcu == CAN_ECU_SERIAL_RX_ID) {
            return null;
        }
        return String.format("ECU announces tuning CAN IDs tuner TX (to ECU) 0x%X, tuner RX (from ECU) 0x%X"
                + " but this console uses %s. Announced IDs are not applied.",
            tunerToEcu, ecuToTuner, CanTuningIds.describe());
    }

    /** Called from the single CAN reader thread of a stream. */
    void onFrame(byte[] payload) {
        if (Arrays.equals(payload, lastReported)) {
            return;
        }
        lastReported = payload.clone();
        String mismatch = describeMismatch(payload);
        if (mismatch == null) {
            log.info("ECU announces the expected tuning CAN IDs: " + CanTuningIds.describe());
        } else {
            log.warn(mismatch);
        }
    }
}
