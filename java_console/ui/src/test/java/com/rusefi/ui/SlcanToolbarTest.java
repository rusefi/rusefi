package com.rusefi.ui;

import com.rusefi.io.can.slcan.SlcanClient;
import com.rusefi.ui.widgets.StatusChip;
import org.junit.jupiter.api.Test;

import javax.swing.*;

import static org.junit.jupiter.api.Assertions.*;

/** The sniffer toolbar shows scanning, recording and buffer size as theme status chips. */
class SlcanToolbarTest {
    @Test
    void chipsFollowScanningAndRecording() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SlcanTab tab = new SlcanTab(null, message -> fail(message), false);
            try {
                tab.refresh();
                assertEquals("Scanning for SLCAN port", tab.connectionChip.getText());
                assertEquals(StatusChip.Tone.WARNING, tab.connectionChip.getTone());
                assertFalse(tab.recordingChip.isVisible());
                assertEquals("0 frames in buffer", tab.bufferLabel.getText());
                assertFalse(tab.stopButton.isEnabled());
                assertEquals("Looking for the CAN sniffer adapter", tab.messageTitle.getText());
                assertTrue(tab.framesOrMessage.getComponent(1).isVisible(), "With no frames the card shows the scanning message");
                assertFalse(tab.framesOrMessage.getComponent(0).isVisible());

                tab.onFrame(new SlcanTab.FrameRecord(0, SlcanClient.Frame.parse("t1232AABB")));
                tab.refresh();
                assertTrue(tab.framesOrMessage.getComponent(0).isVisible(), "A frame replaces the message with the frame list");
                assertFalse(tab.framesOrMessage.getComponent(1).isVisible());

                tab.recordButton.doClick();
                assertTrue(tab.recordingChip.isVisible());
                assertEquals("Recording 0:00", tab.recordingChip.getText());
                assertEquals(StatusChip.Tone.BAD, tab.recordingChip.getTone());
                assertFalse(tab.recordButton.isEnabled());
                assertTrue(tab.stopButton.isEnabled());
            } finally {
                tab.close();
            }
        });
    }
}
