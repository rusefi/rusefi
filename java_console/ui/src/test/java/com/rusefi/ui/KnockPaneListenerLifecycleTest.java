package com.rusefi.ui;

import com.rusefi.core.ISensorCentral;
import com.rusefi.core.SensorCentral;
import com.rusefi.io.ConnectionStatusLogic;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class KnockPaneListenerLifecycleTest {
    @Test
    void spectrumListenersFollowCaptureAndResumeWithCachedMetadata() throws Exception {
        SensorCentral sensors = SensorCentral.getInstance();
        ConnectionStatusLogic.INSTANCE.getValue();
        ISensorCentral.ListenerToken[] cachedMetadataListeners = new ISensorCentral.ListenerToken[3];
        String[] metadataNames = {
            "m_knockFrequencyStart", "m_knockFrequencyStep", "m_knockSpectrumChannelCyl"
        };
        for (int i = 0; i < metadataNames.length; i++) {
            cachedMetadataListeners[i] = sensors.addListener(metadataNames[i], value -> { });
        }
        sensors.setValue(800, metadataNames[0]);
        sensors.setValue(12.5, metadataNames[1]);
        sensors.setValue((1 << 8) | 1, metadataNames[2]);
        for (ISensorCentral.ListenerToken token : cachedMetadataListeners) {
            token.remove();
        }

        ISensorCentral.ListenerToken otherConsumer =
            sensors.addListener("m_knockSpectrum1", value -> { });
        int before = sensors.getSensorListenerCountForTests();
        KnockPane[] pane = new KnockPane[1];

        SwingUtilities.invokeAndWait(() -> pane[0] = new KnockPane(new UIContext()));
        assertEquals(before, sensors.getSensorListenerCountForTests(),
            "Stopped panes must not retain spectrum listeners");

        SwingUtilities.invokeAndWait(() -> {
            pane[0].simulateConnected(1);
            pane[0].getContent().setVisible(false);
            pane[0].setStartState(true);
        });
        double[] frequencyAxis = new double[1];
        int[] cylinder = new int[1];
        SwingUtilities.invokeAndWait(() -> {
            frequencyAxis[0] = pane[0].getFrequencyAxisForTests()[10];
            cylinder[0] = pane[0].getCurrentCylinderForTests();
        });
        assertEquals(before + 19, sensors.getSensorListenerCountForTests(),
            "Started capture retains its 16 spectrum and 3 metadata listeners while hidden");
        assertEquals(925.0, frequencyAxis[0],
            "The resumed frequency axis uses metadata cached while the pane was stopped");
        assertEquals(1, cylinder[0],
            "The resumed capture uses the cached cylinder metadata");
        sendSpectrumLine(sensors);
        String[] message = new String[1];
        SwingUtilities.invokeAndWait(() -> message[0] = pane[0].getMessageForTests());
        assertNull(message[0], "A hidden pane continues processing incoming spectrum lines");

        SwingUtilities.invokeAndWait(() -> pane[0].setStartState(false));
        assertEquals(before, sensors.getSensorListenerCountForTests(),
            "Stopped capture releases all pane-owned spectrum listeners");

        SwingUtilities.invokeAndWait(() -> {
            pane[0].setStartState(true);
            pane[0].getContent().setVisible(false);
        });
        SwingUtilities.invokeAndWait(() -> pane[0].setStartState(false));
        assertEquals(before, sensors.getSensorListenerCountForTests(),
            "The disconnect transition releases listeners from a running capture");

        SwingUtilities.invokeAndWait(() -> {
            pane[0].setStartState(true);
            pane[0].setStartState(true);
        });
        assertEquals(before + 19, sensors.getSensorListenerCountForTests(),
            "Capture resumed on reconnect owns one set of listeners");
        SwingUtilities.invokeAndWait(() -> pane[0].setStartState(false));
        assertEquals(before, sensors.getSensorListenerCountForTests(),
            "A second stop also releases pane-owned listeners");
        otherConsumer.remove();
        assertEquals(before - 1, sensors.getSensorListenerCountForTests(),
            "Stopping the pane leaves another consumer's shared-channel listener intact");
    }

    private static void sendSpectrumLine(SensorCentral sensors) throws Exception {
        for (int i = 0; i < 16; i++) {
            String name = "m_knockSpectrum" + (i + 1);
            double previous = sensors.getValue(name);
            long value = 0x10203040L + i;
            if (previous == value) {
                value ^= 0x01000000L;
            }
            sensors.setValue(value, name);
        }
        SwingUtilities.invokeAndWait(() -> { });
    }
}
