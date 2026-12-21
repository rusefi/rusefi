package com.rusefi.io.can;

import com.rusefi.config.generated.VariableRegistryValues;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CanTuningAnnouncementTest {
    private static byte[] payload(int ecuToTuner, int tunerToEcu) {
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(ecuToTuner).putInt(tunerToEcu).array();
    }

    @Test
    void announcementIsExtended0x770017() {
        assertEquals(new CanAddress(0x770017, true), CanTuningAnnouncement.ADDRESS);
        assertTrue(CanTuningAnnouncement.isAnnouncement(0x770017, true));
        assertFalse(CanTuningAnnouncement.isAnnouncement(0x770017, false));
        assertFalse(CanTuningAnnouncement.isAnnouncement(0x770016, true));
    }

    @Test
    void expectedIdsAreNotAMismatch() {
        assertNull(CanTuningAnnouncement.describeMismatch(payload(
            VariableRegistryValues.CAN_ECU_SERIAL_TX_ID, VariableRegistryValues.CAN_ECU_SERIAL_RX_ID)));
    }

    @Test
    void differentIdsAreReportedWithBothSides() {
        String mismatch = CanTuningAnnouncement.describeMismatch(payload(0x300102, 0x300100));
        assertTrue(mismatch.contains("tuner TX (to ECU) 0x300100"), mismatch);
        assertTrue(mismatch.contains("tuner RX (from ECU) 0x300102"), mismatch);
        assertTrue(mismatch.contains(CanTuningIds.describe()), mismatch);
        assertTrue(mismatch.contains("not applied"), mismatch);
    }

    @Test
    void swappedIdsAreAMismatch() {
        String mismatch = CanTuningAnnouncement.describeMismatch(payload(
            VariableRegistryValues.CAN_ECU_SERIAL_RX_ID, VariableRegistryValues.CAN_ECU_SERIAL_TX_ID));
        assertTrue(mismatch != null && mismatch.contains("not applied"));
    }

    @Test
    void shortPayloadIsReported() {
        assertTrue(CanTuningAnnouncement.describeMismatch(new byte[4]).contains("4 byte(s)"));
    }
}
