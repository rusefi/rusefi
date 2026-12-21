package com.rusefi.ui;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ConfigurationImageWithMeta;
import com.opensr5.ini.IniFileMetaInfoImpl;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.RawIniFile;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.SensorCentral;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import com.rusefi.io.OwnerMutationGate;
import com.rusefi.ini.reader.IniFileReaderUtil;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TuningPaneReconnectTest {
    @Test
    void controllerReloadWithoutLocalEditsIsMarkedAsPendingChanges() throws Throwable {
        // Coverage-first reproduction: a base-tune-style controller reload is shown as a local diff.
        // These assertions describe the current bad behavior, pending a separate fix.
        IniFileModel ini = ini("[OutputChannels]\nochBlockSize = 1\n"
            + "controllerReloadRequested = scalar, U08, 0, \"\", 1, 0\n"
            + "[EventTriggers]\ntriggeredPageRefresh = 1, {controllerReloadRequested}\n");
        ConfigurationImage initial = image(1);
        ConfigurationImage refreshed = image(2);
        BinaryProtocol ecu = protocol(ini, initial);
        java.util.concurrent.atomic.AtomicReference<ConfigurationImage> controllerImage =
            new java.util.concurrent.atomic.AtomicReference<>(initial);
        when(ecu.getControllerConfiguration()).thenAnswer(ignored -> controllerImage.get());
        doAnswer(call -> {
            controllerImage.set(call.getArgument(0));
            return null;
        }).when(ecu).setConfigurationImage(any());
        when(ecu.readFullImageFromController(any()))
            .thenReturn(ConfigurationImageWithMeta.valueOf(ini, refreshed));
        UIContext context = new UIContext();
        context.iniFileState.setIniFileModelForTest(ini);
        context.getLinkManager().setBinaryProtocolForTests(ecu);
        ConnectionStatusLogic status = ConnectionStatusLogic.INSTANCE;
        ConnectionStatusValue previousStatus = status.getValue();
        SensorCentral sensors = SensorCentral.getInstance();
        java.util.Map<String, Double> previousOutputs = new java.util.HashMap<>(sensors.getOutputChannelMap());
        double previousRefresh = sensors.getValue("controllerReloadRequested");
        TuningPane[] tuning = new TuningPane[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                status.setValue(ConnectionStatusValue.CONNECTED);
                tuning[0] = new TuningPane(context);
                tuning[0].setActive(true);
                tuning[0].navigateToField("fuelPage", "fuel");
                assertTrue(tuning[0].getUnburnedPageKeysForTests().isEmpty());
                assertTrue(tuning[0].getDialogForTests().getUnburnedFieldKeysForTests().isEmpty());
                assertNull(find(javax.swing.JLabel.class, tuning[0].getContent(),
                    label -> label.getText().startsWith("Pending changes not burned")));
            });
            SwingUtilities.invokeAndWait(() -> { });

            // Drive the real INI event trigger with a rising edge, without making a tuner edit.
            sensors.grabSensorValues(new byte[]{0, 0}, ini, initial);
            sensors.grabSensorValues(new byte[]{0, 1}, ini, initial);
            context.getLinkManager().COMMUNICATION_EXECUTOR.submit(() -> { }).get(5, TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(() -> {
                assertArrayEquals(refreshed.getContent(), ecu.getControllerConfiguration().getContent());
                assertArrayEquals(refreshed.getContent(), tuning[0].getTuneImage().getContent());
                assertEquals(ConnectionStatusValue.CONNECTED, status.getValue());
                assertFalse(context.isOfflineMode());
                assertNotNull(find(javax.swing.JLabel.class, tuning[0].getContent(),
                    label -> "Pending changes not burned (1 value)".equals(label.getText())),
                    "BUG: the controller-supplied value is counted as a pending tuner change");
                assertEquals(java.util.Collections.singletonList("fuel"),
                    tuning[0].getDialogForTests().getUnburnedFieldKeysForTests(),
                    "BUG: the reloaded field is marked against the stale baseline");
                assertEquals(java.util.Collections.singleton("fuelPage"), tuning[0].getUnburnedPageKeysForTests(),
                    "BUG: the menu page is dotted even though no local edit was made");
            });
            verify(ecu).readFullImageFromController(any());
            verify(ecu).setConfigurationImage(argThat(tune ->
                java.util.Arrays.equals(refreshed.getContent(), tune.getContent())));
            verify(ecu, never()).uploadChangesWithoutBurn(any());
            verify(ecu, never()).burn();
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (tuning[0] != null) {
                    tuning[0].destroy();
                }
                context.getLinkManager().setNotifyGlobalStatusOnClose(false).close();
                status.setValue(previousStatus);
            });
            sensors.setValue(previousRefresh, "controllerReloadRequested");
            sensors.getOutputChannelMap().clear();
            sensors.getOutputChannelMap().putAll(previousOutputs);
        }
    }

    @Test
    void pageRefreshKeepsBurnEnabledWithPendingChangesIssue10871() throws Throwable {
        // #10871: refreshing ECU RAM must preserve the live connection's Burn control.
        IniFileModel ini = ini("[OutputChannels]\nochBlockSize = 1\n"
            + "refreshRequested10871 = scalar, U08, 0, \"\", 1, 0\n"
            + "[EventTriggers]\ntriggeredPageRefresh = 1, {refreshRequested10871}\n");
        ConfigurationImage initial = image(1);
        ConfigurationImage refreshed = image(2);
        BinaryProtocol ecu = protocol(ini, initial);
        when(ecu.readFullImageFromController(any()))
            .thenReturn(ConfigurationImageWithMeta.valueOf(ini, refreshed));
        UIContext context = new UIContext();
        context.iniFileState.setIniFileModelForTest(ini);
        context.getLinkManager().setBinaryProtocolForTests(ecu);
        ConnectionStatusLogic status = ConnectionStatusLogic.INSTANCE;
        ConnectionStatusValue previousStatus = status.getValue();
        SensorCentral sensors = SensorCentral.getInstance();
        java.util.Map<String, Double> previousOutputs = new java.util.HashMap<>(sensors.getOutputChannelMap());
        double previousRefresh = sensors.getValue("refreshRequested10871");
        TuningPane[] tuning = new TuningPane[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                status.setValue(ConnectionStatusValue.CONNECTED);
                tuning[0] = new TuningPane(context);
                tuning[0].setActive(true);
                assertTrue(find(JButton.class, tuning[0].getContent(),
                    button -> "Burn to ECU".equals(button.getAccessibleContext().getAccessibleName())).isEnabled());
            });
            SwingUtilities.invokeAndWait(() -> { });

            // Initialize the edge detector, then request a refresh without changing connection status.
            sensors.grabSensorValues(new byte[]{0, 0}, ini, initial);
            sensors.grabSensorValues(new byte[]{0, 1}, ini, initial);
            context.getLinkManager().COMMUNICATION_EXECUTOR.submit(() -> { }).get(5, TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(() -> {
                assertArrayEquals(refreshed.getContent(), tuning[0].getTuneImage().getContent());
                assertTrue(tuning[0].applyEdit(image -> image.getContent()[0] = 42));
                assertEquals(ConnectionStatusValue.CONNECTED, status.getValue());
                assertFalse(context.isOfflineMode());
                assertSame(ecu, context.getBinaryProtocol());
                assertNotNull(find(javax.swing.JLabel.class, tuning[0].getContent(),
                    label -> label.getText().startsWith("Pending changes not burned")));
                assertTrue(find(JButton.class, tuning[0].getContent(),
                    button -> "Burn to ECU".equals(button.getAccessibleContext().getAccessibleName())).isEnabled(),
                    "#10871: Burn must stay enabled after an in-session page refresh");
            });
            verify(ecu).readFullImageFromController(any());
            verify(ecu, never()).burn();
            SwingUtilities.invokeAndWait(() -> status.setValue(ConnectionStatusValue.NOT_CONNECTED));
            SwingUtilities.invokeAndWait(() -> assertFalse(find(JButton.class, tuning[0].getContent(),
                button -> "Burn to ECU".equals(button.getAccessibleContext().getAccessibleName())).isEnabled(),
                "an actual disconnect must still disable Burn"));
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (tuning[0] != null) {
                    tuning[0].destroy();
                }
                context.getLinkManager().setNotifyGlobalStatusOnClose(false).close();
                status.setValue(previousStatus);
            });
            sensors.setValue(previousRefresh, "refreshRequested10871");
            sensors.getOutputChannelMap().clear();
            sensors.getOutputChannelMap().putAll(previousOutputs);
        }
    }

    @Test
    void reconnectReviewsConnectedSessionEditBeforeAdoptingReplacementEcuImage() throws Throwable {
        // #10283: intended behavior is to preserve/reconcile local edits after a live reconnect,
        // rather than silently adopting the replacement ECU's RAM image.
        IniFileModel ini = TuningTableTypedEntryTest.readIni();
        ConfigurationImage initialImage = ConfigurationImageTestHelper.newLittleEndian(new byte[]{50, 50, 50, 50, 1, 2, 1, 2});
        ConfigurationImage replacementImage = initialImage.clone();
        replacementImage.getContent()[1] = 53;
        UIContext context = new UIContext();
        context.iniFileState.setIniFileModelForTest(ini);
        BinaryProtocol initialProtocol = protocol(ini, initialImage);
        BinaryProtocol replacement = protocol(ini, replacementImage);
        when(replacement.matchesEcuRam(any())).thenReturn(true);
        context.getLinkManager().setBinaryProtocolForTests(initialProtocol);

        ConnectionStatusLogic status = ConnectionStatusLogic.INSTANCE;
        ConnectionStatusValue previousStatus = status.getValue();
        TuningPane[] tuning = new TuningPane[1];
        JPanel reviewHost = new JPanel();
        try {
            SwingUtilities.invokeAndWait(() -> {
                status.setValue(ConnectionStatusValue.CONNECTED);
                tuning[0] = new TuningPane(context);
                tuning[0].setTuneReviewHost(review -> {
                    reviewHost.add(review);
                    return () -> reviewHost.remove(review);
                });
                assertTrue(tuning[0].applyEdit(image -> image.getContent()[0] = 55));
                assertEquals(55, tuning[0].getTuneImage().getContent()[0]);

                status.setValue(ConnectionStatusValue.NOT_CONNECTED);
            });
            SwingUtilities.invokeAndWait(() -> { });

            assertEquals(55, tuning[0].getTuneImage().getContent()[0],
                "disconnect preserves the local working image");

            SwingUtilities.invokeAndWait(() -> {
                context.getLinkManager().setBinaryProtocolForTests(replacement);
                status.setValue(ConnectionStatusValue.LOADING);
                status.setValue(ConnectionStatusValue.CONNECTED);
            });
            SwingUtilities.invokeAndWait(() -> { });
            context.getLinkManager().COMMUNICATION_EXECUTOR.submit(() -> { }).get(5, TimeUnit.SECONDS);
            SwingUtilities.invokeAndWait(() -> { });

            SwingUtilities.invokeAndWait(() -> {
                assertEquals(55, tuning[0].getTuneImage().getContent()[0], "#10283: keep the local VE cell until reviewed");
                assertEquals(1, reviewHost.getComponentCount(), "one review per protocol, even after LOADING");
                JCheckBox ve = find(JCheckBox.class, reviewHost, box -> "VE".equals(box.getText()));
                assertNotNull(ve);
                assertTrue(ve.isSelected(), "another cell in the table is not a conflict");
            });
            verify(replacement, never()).uploadChangesWithoutBurn(any());
            verify(replacement, never()).burn();
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (tuning[0] != null) {
                    tuning[0].destroy();
                }
                context.getLinkManager().setNotifyGlobalStatusOnClose(false).close();
                status.setValue(previousStatus);
            });
        }
    }

    @Test
    void applySelectedEditsToRamWithoutBurningOrCopyingOtherValues() throws Throwable {
        try (Reconnect fixture = new Reconnect(image(1), true)) {
            SwingUtilities.invokeAndWait(() -> {
                JTable choices = find(JTable.class, fixture.host, table -> table.getColumnClass(0) == Boolean.class);
                assertNotNull(choices);
                assertEquals(2, choices.getRowCount());
                for (int row = 0; row < choices.getRowCount(); row++) {
                    choices.setValueAt("Fuel".equals(choices.getValueAt(row, 1)), row, 0);
                }
                fixture.click("Apply selected to ECU RAM");
            });
            fixture.drain();
            byte[] expected = {42, 0, 19, 0, 0, 0, 0, 0};
            verify(fixture.ecu).uploadChangesWithoutBurn(argThat(tune -> java.util.Arrays.equals(expected, tune.getContent())));
            verify(fixture.ecu, never()).burn();
            assertArrayEquals(expected, fixture.tuning.getTuneImage().getContent());
            assertFalse(fixture.context.isOfflineMode());
        }
    }

    @Test
    void keepLocalPreservesEditsAndUseEcuTuneDiscardsThemWithoutAWrite() throws Throwable {
        try (Reconnect fixture = new Reconnect(image(2), false)) {
            SwingUtilities.invokeAndWait(() -> fixture.click("Keep Local"));
            fixture.drain();
            assertTrue(fixture.context.isOfflineMode());
            assertEquals(42, fixture.tuning.getTuneImage().getContent()[0]);
            verify(fixture.ecu, never()).uploadChangesWithoutBurn(any());
            JButton reopen = find(JButton.class, fixture.tuning.getContent(), b -> "Review local edits".equals(b.getText()));
            assertTrue(reopen.isVisible() && reopen.isEnabled());
            SwingUtilities.invokeAndWait(reopen::doClick);
            fixture.drain();
            assertEquals(1, fixture.host.getComponentCount());
        }
        try (Reconnect fixture = new Reconnect(image(2), false)) {
            SwingUtilities.invokeAndWait(() -> fixture.click("Use ECU Tune"));
            fixture.drain();
            verify(fixture.ecu, never()).uploadChangesWithoutBurn(any());
            assertFalse(fixture.context.isOfflineMode());
            assertEquals(2, fixture.tuning.getTuneImage().getContent()[0]);
        }
    }

    @Test
    void conflictingEditRequiresExplicitSelection() throws Throwable {
        try (Reconnect fixture = new Reconnect(image(2), false)) {
            SwingUtilities.invokeAndWait(() -> {
                JCheckBox fuel = find(JCheckBox.class, fixture.host, box -> "Fuel".equals(box.getText()));
                assertFalse(fuel.isSelected());
                JButton apply = find(JButton.class, fixture.host, b -> "Apply selected to ECU RAM".equals(b.getText()));
                assertFalse(apply.isEnabled());
                fuel.doClick(0);
                assertTrue(apply.isEnabled());
            });
            verify(fixture.ecu, never()).uploadChangesWithoutBurn(any());
        }
    }

    @Test
    void ignoredWriteLeavesTheLocalTuneAvailableForRetry() throws Throwable {
        try (Reconnect fixture = new Reconnect(image(1), false)) {
            when(fixture.ecu.matchesEcuRam(any())).thenReturn(true, false);
            SwingUtilities.invokeAndWait(() -> fixture.click("Apply selected to ECU RAM"));
            fixture.drain();
            verify(fixture.ecu).uploadChangesWithoutBurn(any());
            verify(fixture.ecu, never()).burn();
            assertTrue(fixture.context.isOfflineMode());
            assertFalse(fixture.context.isTuneReviewInProgress());
            assertEquals(42, fixture.tuning.getTuneImage().getContent()[0]);
            assertEquals(1, fixture.errors.size());
        }
    }

    @Test
    void undoingAnOfflineEditBeforeCleanReconnectCannotReplayItOntoTheNewTune() throws Throwable {
        try (Reconnect fixture = new Reconnect(image(2), false)) {
            SwingUtilities.invokeAndWait(() -> fixture.click("Use ECU Tune"));
            fixture.drain();
            SwingUtilities.invokeAndWait(() -> fixture.status.setValue(ConnectionStatusValue.NOT_CONNECTED));
            BinaryProtocol next = protocol(fixture.ecu.getIniFileNullable(), image(3));
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(fixture.tuning.applyEdit(tune -> tune.getContent()[0] = 4));
                fixture.control("Undo").doClick(0);
                assertTrue(fixture.control("Redo").isEnabled());
                assertEquals(2, fixture.tuning.getTuneImage().getContent()[0]);
                fixture.context.getLinkManager().setBinaryProtocolForTests(next);
                fixture.status.setValue(ConnectionStatusValue.CONNECTED);
            });
            fixture.drain();
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(0, fixture.host.getComponentCount());
                assertFalse(fixture.control("Redo").isEnabled());
                fixture.control("Redo").doClick(0);
                assertEquals(3, fixture.tuning.getTuneImage().getContent()[0]);
            });
            verify(next, never()).uploadChangesWithoutBurn(any());
        }
    }

    @Test
    void aSecondDisconnectInvalidatesTheReviewAndKeepsTheEditsForTheNextEcuRead() throws Throwable {
        try (Reconnect fixture = new Reconnect(image(1), false)) {
            BinaryProtocol next = protocol(fixture.ecu.getIniFileNullable(), image(3));
            SwingUtilities.invokeAndWait(() -> {
                fixture.click("Apply selected to ECU RAM");
                fixture.status.setValue(ConnectionStatusValue.NOT_CONNECTED);
                fixture.context.getLinkManager().setBinaryProtocolForTests(next);
                fixture.status.setValue(ConnectionStatusValue.CONNECTED);
            });
            fixture.drain();
            assertEquals(1, fixture.host.getComponentCount());
            assertEquals(42, fixture.tuning.getTuneImage().getContent()[0]);
            verify(fixture.ecu, never()).uploadChangesWithoutBurn(any());
            verify(next, never()).uploadChangesWithoutBurn(any());
            assertTrue(fixture.errors.isEmpty());
        }
    }

    @Test
    void losingWriteAccessAfterOpeningReviewKeepsTheTuneOffline() throws Throwable {
        try (Reconnect fixture = new Reconnect(image(1), false);
             OwnerMutationGate.Lease lease = fixture.context.getLinkManager().acquireOwnerMutationLease(1, 1, TimeUnit.SECONDS)) {
            SwingUtilities.invokeAndWait(() -> fixture.click("Apply selected to ECU RAM"));
            fixture.drain();
            verify(fixture.ecu, never()).uploadChangesWithoutBurn(any());
            assertTrue(fixture.context.isOfflineMode());
            assertEquals(42, fixture.tuning.getTuneImage().getContent()[0]);
            assertEquals(1, fixture.errors.size());
        }
    }

    @Test
    void retainedEditIsOfferedAgainAfterEcuPowerLoss() throws Throwable {
        try (Reconnect fixture = new Reconnect(image(42), false)) {
            BinaryProtocol restarted = protocol(fixture.ecu.getIniFileNullable(), image(1));
            SwingUtilities.invokeAndWait(() -> {
                fixture.status.setValue(ConnectionStatusValue.NOT_CONNECTED);
                fixture.context.getLinkManager().setBinaryProtocolForTests(restarted);
                fixture.status.setValue(ConnectionStatusValue.CONNECTED);
            });
            fixture.drain();
            assertEquals(1, fixture.host.getComponentCount());
            assertEquals(42, fixture.tuning.getTuneImage().getContent()[0]);
            verify(restarted, never()).uploadChangesWithoutBurn(any());
            verify(restarted, never()).burn();
        }
    }

    @Test
    void staleRamCannotBeWrittenFromTheOpenReview() throws Throwable {
        try (Reconnect fixture = new Reconnect(image(1), false)) {
            when(fixture.ecu.matchesEcuRam(any())).thenReturn(false);
            SwingUtilities.invokeAndWait(() -> fixture.click("Apply selected to ECU RAM"));
            fixture.drain();
            verify(fixture.ecu, never()).uploadChangesWithoutBurn(any());
            assertTrue(fixture.context.isOfflineMode());
            assertEquals(42, fixture.tuning.getTuneImage().getContent()[0]);
            assertEquals(1, fixture.errors.size());
        }
    }

    @Test
    void editsRetainedInRamStillNeedBurningAfterReconnect() throws Throwable {
        try (Reconnect fixture = new Reconnect(image(42), false)) {
            assertEquals(0, fixture.host.getComponentCount());
            verify(fixture.ecu, never()).uploadChangesWithoutBurn(any());
            verify(fixture.ecu).adoptReviewedTune(argThat(tune -> tune.getContent()[0] == 42));
            verify(fixture.ecu, never()).burn();
            assertFalse(fixture.context.isOfflineMode());
            assertNotNull(find(javax.swing.JLabel.class, fixture.tuning.getContent(),
                label -> label.getText().startsWith("Pending changes not burned")));
        }
    }

    @Test
    void offlineDiscardIsReviewedIfEcuRamRetainedTheDiscardedValue() throws Throwable {
        try (Reconnect fixture = new Reconnect(image(42), false, 1)) {
            assertEquals(1, fixture.host.getComponentCount());
            assertEquals(1, fixture.tuning.getTuneImage().getContent()[0]);
            verify(fixture.ecu, never()).uploadChangesWithoutBurn(any());
        }
    }

    private static final class Reconnect implements AutoCloseable {
        private final ConnectionStatusLogic status = ConnectionStatusLogic.INSTANCE;
        private final ConnectionStatusValue previousStatus = status.getValue();
        private final UIContext context = new UIContext();
        private final JPanel host = new JPanel();
        private final List<String> errors = new ArrayList<>();
        private final BinaryProtocol ecu;
        private TuningPane tuning;

        private Reconnect(ConfigurationImage ram, boolean multipleEdits) throws Throwable {
            this(ram, multipleEdits, null);
        }

        private Reconnect(ConfigurationImage ram, boolean multipleEdits, Integer offlineEdit) throws Throwable {
            IniFileModel ini = ini();
            ecu = protocol(ini, ram);
            when(ecu.matchesEcuRam(any())).thenReturn(true);
            ConfigurationImageWithMeta fresh = mock(ConfigurationImageWithMeta.class);
            when(fresh.getConfigurationImage()).thenReturn(ram);
            when(ecu.readFullImageFromController(any())).thenReturn(fresh);
            BinaryProtocol previous = protocol(ini, image(1));
            SwingUtilities.invokeAndWait(() -> {
                context.getLinkManager().setBinaryProtocolForTests(previous);
                status.setValue(ConnectionStatusValue.CONNECTED);
                tuning = new TuningPane(context);
                tuning.setErrorHandler(errors::add);
                tuning.setTuneReviewHost(review -> {
                    host.add(review);
                    return () -> host.remove(review);
                });
                assertTrue(tuning.applyEdit(working -> {
                    working.getContent()[0] = 42;
                    working.getContent()[1] = multipleEdits ? (byte) 50 : 0;
                }));
                if (ram.getContent()[0] == 42) {
                    when(previous.getControllerConfiguration()).thenReturn(image(42));
                }
                status.setValue(ConnectionStatusValue.NOT_CONNECTED);
            });
            SwingUtilities.invokeAndWait(() -> {
                if (offlineEdit != null) {
                    assertTrue(tuning.applyEdit(working -> working.getContent()[0] = offlineEdit.byteValue()));
                }
                context.getLinkManager().setBinaryProtocolForTests(ecu);
                status.setValue(ConnectionStatusValue.CONNECTED);
            });
            drain();
        }

        private void drain() throws Exception {
            // The reconnect listener queues the read; an empty diff queues adoption after that read.
            for (int step = 0; step < 2; step++) {
                SwingUtilities.invokeAndWait(() -> { });
                context.getLinkManager().COMMUNICATION_EXECUTOR.submit(() -> { }).get(5, TimeUnit.SECONDS);
            }
            SwingUtilities.invokeAndWait(() -> { });
        }

        private void click(String text) {
            JButton button = find(JButton.class, host, b -> text.equals(b.getText()));
            assertNotNull(button, text);
            assertTrue(button.isEnabled(), text);
            button.doClick();
        }

        private JButton control(String name) {
            return find(JButton.class, tuning.getContent(), b -> name.equals(b.getAccessibleContext().getAccessibleName()));
        }

        @Override
        public void close() throws Exception {
            SwingUtilities.invokeAndWait(() -> {
                tuning.destroy();
                context.getLinkManager().setNotifyGlobalStatusOnClose(false).close();
                status.setValue(previousStatus);
            });
        }
    }

    private static <T extends Component> T find(Class<T> type, Container host, java.util.function.Predicate<T> matches) {
        for (Component child : host.getComponents()) {
            if (type.isInstance(child) && matches.test(type.cast(child))) {
                return type.cast(child);
            }
            if (child instanceof Container) {
                T found = find(type, (Container) child, matches);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static BinaryProtocol protocol(IniFileModel ini, ConfigurationImage image) {
        BinaryProtocol protocol = mock(BinaryProtocol.class);
        when(protocol.getIniFileNullable()).thenReturn(ini);
        when(protocol.getControllerConfiguration()).thenReturn(image);
        return protocol;
    }

    private static ConfigurationImage image(int value) {
        return ConfigurationImageTestHelper.newLittleEndian(new byte[]{(byte) value, 0, 19, 0, 0, 0, 0, 0});
    }

    private static IniFileModel ini() throws Throwable {
        return ini("");
    }

    private static IniFileModel ini(String extra) throws Throwable {
        String text = "[Constants]\n"
            + "signature = \"tuning-reconnect-test\"\nnPages = 1\npageSize = 8\n"
            + "pageReadCommand = \"r\"\nochBlockSize = 0\npage = 1\n"
            + "fuel = scalar, U08, 0, \"\", 1, 0, 0, 100, 0\n"
            + "spark = scalar, U08, 1, \"\", 1, 0, 0, 100, 0\n"
            + "[Menu]\nmenu = \"Setup\"\nsubMenu = fuelPage, \"Fuel\"\n"
            + "[UserDefined]\ndialog = fuelPage, \"Fuel\"\nfield = \"Fuel\", fuel\nfield = \"Spark\", spark\n"
            + extra;
        RawIniFile raw = IniFileReaderUtil.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        return IniFileReaderUtil.readIniFile(raw, "tuning-reconnect-test.ini", new IniFileMetaInfoImpl(raw));
    }
}
