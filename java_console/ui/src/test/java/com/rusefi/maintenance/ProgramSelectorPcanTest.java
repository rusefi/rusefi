package com.rusefi.maintenance;

import com.rusefi.AvailableHardware;
import com.rusefi.ConnectivityContext;
import com.rusefi.FakePortScanner;
import com.rusefi.PortResult;
import com.rusefi.SerialPortType;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.core.io.ConnectedEcuTarget;
import com.rusefi.io.LinkManager;
import com.rusefi.maintenance.jobs.AsyncJob;
import com.rusefi.maintenance.jobs.OpenBltSwitchJob;
import com.rusefi.ui.basic.SingleAsyncJobExecutor;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import javax.swing.*;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A detected PCAN adapter must offer the same bootloader workflow as serial: command a live CAN ECU
 * into OpenBLT ("Switch to OpenBLT Mode"), then flash it over CAN ("Manual OpenBLT Update via CAN").
 */
class ProgramSelectorPcanTest {
    private final PortResult pcanEcu = new PortResult(LinkManager.PCAN, SerialPortType.Ecu);

    private static ProgramSelector.ProgrammingCapabilities windowsCapabilities() {
        return new ProgramSelector.ProgrammingCapabilities(false, false, "proteus_f7", "proteus_f7", true);
    }

    private ProgramSelector newSelector(ConnectivityContext context, JComboBox<PortResult> ports) {
        ProgramSelector selector = new ProgramSelector(context, ports, ignored -> {}, () -> {});
        selector.setCapabilityProviderForTests(ProgramSelectorPcanTest::windowsCapabilities);
        return selector;
    }

    private static ConnectivityContext contextFor(AvailableHardware hardware) {
        ConnectivityContext context = mock(ConnectivityContext.class);
        when(context.getCurrentHardware()).thenReturn(hardware);
        when(context.getConnectedEcuTarget()).thenReturn(ConnectedEcuTarget.forManualRecovery("proteus_f7"));
        when(context.getPortScanner()).thenReturn(new FakePortScanner());
        return context;
    }

    private static LinkManager liveLink(String port) {
        LinkManager linkManager = mock(LinkManager.class);
        when(linkManager.getBinaryProtocol()).thenReturn(mock(BinaryProtocol.class));
        when(linkManager.getLastTriedPort()).thenReturn(port);
        return linkManager;
    }

    @Test
    void updatesOnlyTheConnectedDeviceEvenWithAnAttachedPcan() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (String name : Arrays.asList("candleLight:demo", "SLCAN:COM7")) {
                PortResult selected = new PortResult(name, SerialPortType.Ecu);
                for (boolean pcan : new boolean[]{false, true}) {
                    AvailableHardware hardware = new AvailableHardware(Collections.singletonList(selected), false, false, pcan);
                    ProgramSelector selector = newSelector(contextFor(hardware), new JComboBox<>(new PortResult[]{selected}));
                    selector.setLinkManager(liveLink(selected.port));
                    assertTrue(selected == ProgramSelector.resolveNormalFlashPort(
                        selected, true, selected.port, hardware.getKnownPorts(), true));
                    assertTrue(UpdateMode.OPENBLT_AUTO == ProgramSelector.mainButtonModeFor(selected, true, false));
                    assertNull(ProgramSelector.resolveNormalFlashPort(selected, true, LinkManager.PCAN, hardware.getKnownPorts(), true));
                    assertNull(ProgramSelector.resolveNormalFlashPort(selected, true, name + "2", hardware.getKnownPorts(), true));
                    assertNull(ProgramSelector.resolveNormalFlashPort(selected, true, selected.port, hardware.getKnownPorts(), false));
                    List<String> labels = menuLabels(selector.apply(hardware, false, true, "gpec2a", "gpec2a"));
                    assertFalse(labels.contains(UpdateMode.OPENBLT_CAN.displayText), labels.toString());
                    assertTrue(labels.contains(UpdateMode.OPENBLT_SWITCH.displayText), labels.toString());
                    assertFalse(labels.contains(UpdateMode.OPENBLT_MANUAL.displayText), labels.toString());
                }
            }
        });
    }

    @Test
    void bootloaderDetectedOnACanAdapterOffersInstallFirmwareLikeASerialBootloader() throws Exception {
        // [tag:openblt_can_discovery]
        SwingUtilities.invokeAndWait(() -> {
            for (String port : Arrays.asList("candleLight:demo", LinkManager.PCAN, LinkManager.SOCKET_CAN, "SLCAN:COM7")) {
                PortResult bootloader = new PortResult(port, SerialPortType.OpenBlt);
                AvailableHardware hardware = new AvailableHardware(
                    Collections.singletonList(bootloader), false, false, false);
                ProgramSelector selector = newSelector(contextFor(hardware),
                    new JComboBox<>(new PortResult[]{bootloader}));

                assertTrue(bootloader == ProgramSelector.resolveNormalFlashPort(
                    bootloader, false, null, hardware.getKnownPorts(), false), port);
                List<String> labels = menuLabels(selector.apply(hardware, false, true, "gpec2a", "gpec2a"));

                JButton install = findButton(selector.getControl(), ProgramSelector.INSTALL_FIRMWARE);
                assertTrue(install != null && install.isEnabled(), port + " must offer " + ProgramSelector.INSTALL_FIRMWARE);
                assertFalse(labels.contains(UpdateMode.OPENBLT_SWITCH.displayText), "already in the bootloader");
                assertFalse(labels.contains(UpdateMode.OPENBLT_EMERGENCY_WIPE.displayText), "wipe is serial-only");
                assertFalse(ProgramSelector.isEmergencyWipeAvailable(bootloader));
            }
        });
    }

    private static JButton findButton(java.awt.Container container, String text) {
        for (java.awt.Component component : container.getComponents()) {
            if (component instanceof JButton && text.equals(((JButton) component).getText())) {
                return (JButton) component;
            }
            if (component instanceof java.awt.Container) {
                JButton found = findButton((java.awt.Container) component, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    void livePcanEcuOffersSwitchToOpenBltAndManualCanUpdate() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AvailableHardware hardware = new AvailableHardware(
                Collections.singletonList(pcanEcu), false, false, true);
            ProgramSelector selector = newSelector(contextFor(hardware),
                new JComboBox<>(new PortResult[]{pcanEcu}));
            selector.setLinkManager(liveLink(LinkManager.PCAN));

            List<String> labels = menuLabels(
                selector.apply(hardware, false, false, "proteus_f7", "proteus_f7"));

            assertTrue(labels.contains(UpdateMode.OPENBLT_SWITCH.displayText), labels.toString());
            assertTrue(labels.contains(UpdateMode.OPENBLT_CAN.displayText), labels.toString());
            assertFalse(labels.contains(UpdateMode.OPENBLT_MANUAL.displayText),
                "the serial manual flasher cannot program a CAN target");
        });
    }

    @Test
    void pcanAdapterWithoutAnEcuStillOffersManualCanUpdateButNoSwitch() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // The board sits silent in OpenBLT on the bus: no ECU port entry, only the adapter.
            AvailableHardware hardware = new AvailableHardware(
                Collections.emptyList(), false, false, true);
            ProgramSelector selector = newSelector(contextFor(hardware), new JComboBox<>());

            List<String> labels = menuLabels(
                selector.apply(hardware, false, false, "proteus_f7", "proteus_f7"));

            assertTrue(labels.contains(UpdateMode.OPENBLT_CAN.displayText), labels.toString());
            assertFalse(labels.contains(UpdateMode.OPENBLT_SWITCH.displayText),
                "there is no live ECU to command into the bootloader");
        });
    }

    @Test
    void clickingSwitchOnALivePcanConnectionStartsTheSwitchJob() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AvailableHardware hardware = new AvailableHardware(
                Collections.singletonList(pcanEcu), false, false, true);
            ConnectivityContext context = contextFor(hardware);
            ProgramSelector selector = newSelector(context, new JComboBox<>(new PortResult[]{pcanEcu}));
            selector.setLinkManager(liveLink(LinkManager.PCAN));
            SingleAsyncJobExecutor executor = mock(SingleAsyncJobExecutor.class);
            when(executor.isNotInProgress()).thenReturn(true);
            selector.setJobExecutor(executor);

            JPopupMenu menu = selector.apply(hardware, false, false, "proteus_f7", "proteus_f7");
            menuItem(menu, UpdateMode.OPENBLT_SWITCH.displayText).doClick();

            ArgumentCaptor<AsyncJob> job = ArgumentCaptor.forClass(AsyncJob.class);
            verify(executor).startJob(job.capture(), any());
            assertTrue(job.getValue() instanceof OpenBltSwitchJob, String.valueOf(job.getValue()));
        });
    }

    @Test
    void switchIsRejectedWithoutAMatchingLiveCanConnection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AvailableHardware hardware = new AvailableHardware(
                Collections.singletonList(pcanEcu), false, false, true);
            ConnectivityContext context = contextFor(hardware);
            ProgramSelector selector = newSelector(context, new JComboBox<>(new PortResult[]{pcanEcu}));
            // Scanner sees an ECU over PCAN, but the console is not connected to it.
            SingleAsyncJobExecutor executor = mock(SingleAsyncJobExecutor.class);
            when(executor.isNotInProgress()).thenReturn(true);
            selector.setJobExecutor(executor);

            JPopupMenu menu = selector.apply(hardware, false, false, "proteus_f7", "proteus_f7");
            menuItem(menu, UpdateMode.OPENBLT_SWITCH.displayText).doClick();

            verify(executor, never()).startJob(any(), any());
        });
    }

    @Test
    void liveSocketCanEcuOffersSwitchWithoutWindows() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PortResult socketCan = new PortResult(LinkManager.SOCKET_CAN, SerialPortType.Ecu);
            AvailableHardware hardware = new AvailableHardware(
                Collections.singletonList(socketCan), false, false, false, true);
            ProgramSelector selector = new ProgramSelector(contextFor(hardware),
                new JComboBox<>(new PortResult[]{socketCan}), ignored -> {}, () -> {});
            selector.setCapabilityProviderForTests(() -> new ProgramSelector.ProgrammingCapabilities(
                false, false, "proteus_f7", "proteus_f7", false));
            selector.setLinkManager(liveLink(LinkManager.SOCKET_CAN));

            List<String> labels = menuLabels(
                selector.apply(hardware, false, false, "proteus_f7", "proteus_f7"));

            assertTrue(labels.contains(UpdateMode.OPENBLT_SWITCH.displayText), labels.toString());
            assertFalse(labels.contains(UpdateMode.OPENBLT_CAN.displayText),
                "the PCAN flasher entry stays Windows-only");
        });
    }

    private static JMenuItem menuItem(JPopupMenu menu, String text) {
        return Arrays.stream(menu.getComponents())
            .filter(JMenuItem.class::isInstance)
            .map(JMenuItem.class::cast)
            .filter(item -> text.equals(item.getText()))
            .findFirst()
            .orElseThrow(() -> new AssertionError(text + " not found in " + menuLabels(menu)));
    }

    private static List<String> menuLabels(JPopupMenu menu) {
        return Arrays.stream(menu.getComponents())
            .filter(JMenuItem.class::isInstance)
            .map(component -> ((JMenuItem) component).getText())
            .collect(java.util.stream.Collectors.toList());
    }
}
