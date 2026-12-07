package com.rusefi.ui;

import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.IniFileModelMocks;
import com.opensr5.ini.field.EnumIniField;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.FieldType;
import com.rusefi.ui.util.UiUtils;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.nio.BufferUnderflowException;
import java.nio.ByteOrder;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * [tag:knock_view_switch_writes] Choosing All / Sensors / Cylinders only changes how the spectrum
 * is drawn. KnockPane.switchCanvasType() used to toggle capture off and on, uploading the
 * "enableKnockSpectrogram" configuration to the ECU twice per switch (both from the same image, so
 * with the same flipped value). A view switch must leave the ECU and the capture state alone.
 */
class KnockPaneViewSwitchTest {
    @Test
    void switchingViewDoesNotWriteTheEcuConfiguration() throws Throwable {
        EnumIniField enabled = new EnumIniField("enableKnockSpectrogram", 0, FieldType.INT,
            new EnumIniField.EnumKeyValueMap(Collections.emptyMap()), 0, 0);
        BinaryProtocol bp = mock(BinaryProtocol.class);
        when(bp.getControllerConfiguration()).thenReturn(ConfigurationImageTestHelper.newLittleEndian(new byte[16]));
        UIContext context = contextWithCaptureFlag(enabled, bp);

        String[] startStop = new String[2];
        SwingUtilities.invokeAndWait(() -> {
            KnockPane pane = new KnockPane(context);
            JButton button = (JButton) find(pane, KnockPane.START_CAPTURE);
            startStop[0] = button.getText();
            find(pane, KnockPane.VIEW_SENSORS).doClick(0);
            find(pane, KnockPane.VIEW_CYLINDERS).doClick(0);
            startStop[1] = button.getText();
        });

        verify(bp, after(500).never()).uploadChanges(any());
        assertEquals(startStop[0], startStop[1], "Switching view leaves capture as it was");
    }

    /**
     * TDB coverage of the current defect: the capture flag is read as a four-byte int regardless of
     * the INI field width, so a one-byte packed flag (GPEC2A style: big-endian image, U08 bit field)
     * cannot be read on connect and the capture button stays disabled.
     * The fix flips these expectations to: the button is enabled and reads Stop for 0x20, then Start
     * for 0x10.
     */
    @Test
    void failsToReadPackedCaptureFlagOnConnect() throws Exception {
        EnumIniField enabled = new EnumIniField("enableKnockSpectrogram", 0, FieldType.UINT8,
            new EnumIniField.EnumKeyValueMap(Collections.emptyMap()), 5, 0);
        // bit 5 is the capture flag: set in the first image, clear in the second
        ConfigurationImage captureOn = new ConfigurationImage(new byte[]{0x20}, ByteOrder.BIG_ENDIAN);
        ConfigurationImage captureOff = new ConfigurationImage(new byte[]{0x10}, ByteOrder.BIG_ENDIAN);
        BinaryProtocol bp = mock(BinaryProtocol.class);
        when(bp.getControllerConfiguration()).thenReturn(captureOn, captureOff);
        UIContext context = contextWithCaptureFlag(enabled, bp);

        SwingUtilities.invokeAndWait(() -> {
            // the INI-width reader sees the flag correctly...
            assertEquals(1, captureOn.readNumericValue(enabled));
            assertEquals(0, captureOff.readNumericValue(enabled));

            KnockPane pane = new KnockPane(context);
            AbstractButton captureButton = find(pane, KnockPane.START_CAPTURE);
            // ...while connect handling blows up before the capture button is updated
            assertThrows(BufferUnderflowException.class, pane::initFromEcu);
            assertEquals(KnockPane.START_CAPTURE, captureButton.getText());
            assertFalse(captureButton.isEnabled());
            assertThrows(BufferUnderflowException.class, pane::initFromEcu);
            assertFalse(captureButton.isEnabled());
        });
    }

    private static UIContext contextWithCaptureFlag(EnumIniField enabled, BinaryProtocol bp) {
        IniFileModel ini = IniFileModelMocks.empty();
        when(ini.getIniField("enableKnockSpectrogram")).thenReturn(enabled);
        UIContext context = new UIContext();
        context.iniFileState.setIniFileModelForTest(ini);
        context.getLinkManager().setBinaryProtocolForTests(bp);
        return context;
    }

    private static AbstractButton find(KnockPane pane, String text) {
        return (AbstractButton) UiUtils.getAllComponents(pane.getContent()).stream()
            .filter(c -> c instanceof AbstractButton && text.equals(((AbstractButton) c).getText()))
            .findFirst().orElseThrow(() -> new AssertionError("No button " + text));
    }
}
