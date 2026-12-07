package com.rusefi.ui;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.IniFileModelMocks;
import com.opensr5.ini.field.EnumIniField;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.FieldType;
import com.rusefi.core.ISensorCentral;
import com.rusefi.core.SensorCentral;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.nio.ByteOrder;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KnockPaneListenerLifecycleTest {
    private static final String[] METADATA_NAMES = {
        "m_knockFrequencyStart", "m_knockFrequencyStep", "m_knockSpectrumChannelCyl"
    };
    private static final String[] SPECTRUM_NAMES = new String[16];

    static {
        for (int i = 0; i < SPECTRUM_NAMES.length; i++) {
            SPECTRUM_NAMES[i] = "m_knockSpectrum" + (i + 1);
        }
    }

    @Test
    void spectrumListenersFollowConnectionAndResumeWithCachedMetadata() throws Exception {
        SensorCentral sensors = SensorCentral.getInstance();
        ConnectionStatusLogic connection = ConnectionStatusLogic.INSTANCE;
        ConnectionStatusValue previousStatus = connection.getValue();
        double[] previousMetadata = readValues(sensors, METADATA_NAMES);
        double[] previousSpectrum = readValues(sensors, SPECTRUM_NAMES);
        KnockPane[] pane = new KnockPane[1];
        UIContext[] context = new UIContext[1];
        ISensorCentral.ListenerToken[] metadataListeners = new ISensorCentral.ListenerToken[3];
        ISensorCentral.ListenerToken[] otherConsumer = new ISensorCentral.ListenerToken[1];

        try {
            connection.setValue(ConnectionStatusValue.NOT_CONNECTED);
            SwingUtilities.invokeAndWait(() -> { });

            for (int i = 0; i < METADATA_NAMES.length; i++) {
                metadataListeners[i] = sensors.addListener(METADATA_NAMES[i], value -> { });
            }
            sensors.setValue(800, METADATA_NAMES[0]);
            sensors.setValue(12.5, METADATA_NAMES[1]);
            sensors.setValue((1 << 8) | 1, METADATA_NAMES[2]);
            removeAll(metadataListeners);

            otherConsumer[0] = sensors.addListener(SPECTRUM_NAMES[0], value -> { });
            int listenersBeforePane = sensors.getSensorListenerCountForTests();

            EnumIniField captureEnabled = new EnumIniField("enableKnockSpectrogram", 0, FieldType.UINT8,
                new EnumIniField.EnumKeyValueMap(Collections.emptyMap()), 0, 0);
            ConfigurationImage captureOn = new ConfigurationImage(new byte[]{1}, ByteOrder.BIG_ENDIAN);
            BinaryProtocol protocol = mock(BinaryProtocol.class);
            when(protocol.getControllerConfiguration()).thenReturn(captureOn);
            IniFileModel ini = IniFileModelMocks.empty();
            when(ini.getIniField("enableKnockSpectrogram")).thenReturn(captureEnabled);
            context[0] = new UIContext();
            context[0].iniFileState.setIniFileModelForTest(ini);
            context[0].getLinkManager().setBinaryProtocolForTests(protocol);

            SwingUtilities.invokeAndWait(() -> pane[0] = new KnockPane(context[0]));
            assertEquals(listenersBeforePane, sensors.getSensorListenerCountForTests(),
                "A stopped pane owns no spectrum listeners");

            connection.setValue(ConnectionStatusValue.CONNECTED);
            SwingUtilities.invokeAndWait(() -> pane[0].getContent().setVisible(false));
            assertEquals(listenersBeforePane + 19, sensors.getSensorListenerCountForTests(),
                "Connected ECU capture owns 16 spectrum and 3 metadata listeners while hidden");
            sendSpectrumLine(sensors);
            String[] message = new String[1];
            SwingUtilities.invokeAndWait(() -> message[0] = pane[0].getMessageForTests());
            assertNull(message[0], "A hidden pane continues processing incoming spectrum lines");

            connection.setValue(ConnectionStatusValue.NOT_CONNECTED);
            SwingUtilities.invokeAndWait(() -> { });
            assertEquals(listenersBeforePane, sensors.getSensorListenerCountForTests(),
                "Disconnect releases pane-owned listeners");

            // Changed metadata is cached while disconnected; the next ECU init must seed it before
            // spectrum listeners are installed and accept the next line.
            sensors.setValue(1000, METADATA_NAMES[0]);
            sensors.setValue(25, METADATA_NAMES[1]);
            sensors.setValue((1 << 8) | 2, METADATA_NAMES[2]);
            connection.setValue(ConnectionStatusValue.CONNECTED);
            double[] resumedAxis = new double[2];
            int[] resumedCylinder = new int[1];
            SwingUtilities.invokeAndWait(() -> {
                resumedAxis[0] = pane[0].getFrequencyAxisForTests()[10];
                resumedAxis[1] = pane[0].getMagnitudeFrequencyForTests(10);
                resumedCylinder[0] = pane[0].getCurrentCylinderForTests();
                pane[0].setStartState(true);
            });
            assertEquals(1250.0, resumedAxis[0],
                "A restarted plot recomputes its axis from changed cached frequency metadata");
            assertEquals(1250.0, resumedAxis[1],
                "The restarted magnitude plot recomputes its axis from changed cached metadata");
            assertEquals(2, resumedCylinder[0],
                "The restarted capture restores cached cylinder routing before accepting spectra");
            assertEquals(listenersBeforePane + 19, sensors.getSensorListenerCountForTests(),
                "Repeated start does not add duplicate listeners");

            connection.setValue(ConnectionStatusValue.NOT_CONNECTED);
            SwingUtilities.invokeAndWait(() -> { });
            assertEquals(listenersBeforePane, sensors.getSensorListenerCountForTests(),
                "A second disconnect also releases the pane-owned listeners");
        } finally {
            connection.setValue(ConnectionStatusValue.NOT_CONNECTED);
            SwingUtilities.invokeAndWait(() -> {
                if (pane[0] != null) {
                    pane[0].setStartState(false);
                }
            });
            if (context[0] != null) {
                context[0].getLinkManager().setBinaryProtocolForTests(null);
            }
            removeAll(metadataListeners);
            if (otherConsumer[0] != null) {
                otherConsumer[0].remove();
            }
            restoreValues(sensors, METADATA_NAMES, previousMetadata);
            restoreValues(sensors, SPECTRUM_NAMES, previousSpectrum);
            connection.setValue(previousStatus);
            SwingUtilities.invokeAndWait(() -> { });
        }
    }

    private static double[] readValues(SensorCentral sensors, String[] names) {
        double[] values = new double[names.length];
        for (int i = 0; i < names.length; i++) {
            values[i] = sensors.getValue(names[i]);
        }
        return values;
    }

    private static void restoreValues(SensorCentral sensors, String[] names, double[] values) {
        for (int i = 0; i < names.length; i++) {
            sensors.setValue(values[i], names[i]);
        }
    }

    private static void removeAll(ISensorCentral.ListenerToken[] tokens) {
        for (ISensorCentral.ListenerToken token : tokens) {
            if (token != null) {
                token.remove();
            }
        }
    }

    private static void sendSpectrumLine(SensorCentral sensors) throws Exception {
        for (int i = 0; i < SPECTRUM_NAMES.length; i++) {
            String name = SPECTRUM_NAMES[i];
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
