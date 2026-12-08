package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.SensorCentral;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * Pedal and ETB calibration buttons as the generated rusEFI .ini declares them:
 * <pre>
 * commandButton = "Grab Idle/Up", cmd_calibrate_pedal_up, { hasIgnitionVoltage &amp;&amp; isPpsPrimary }
 * commandButton = "Auto Calibrate ETB 1", cmd_etb_auto_calibrate, { hasIgnitionVoltage &amp;&amp; ... &amp;&amp; calibrationMode == 0 }
 * maintainConstantValue = throttlePedalUpVoltage, { (calibrationMode == 12) ? calibrationValue : throttlePedalUpVoltage }
 * </pre>
 * The ECU answers such a command by publishing {@code calibrationMode} and {@code calibrationValue}
 * output channels, see {@code tunerstudio_calibration_channel.cpp}; the tuning software copies the
 * value into the setting. These tests pin how the Console handles both halves of that contract.
 */
class CommandButtonCalibrationTest {
    private static final int CAL_MODE_NONE = 0;
    private static final int CAL_MODE_TPS1_MAX = 1;
    private static final int CAL_MODE_PEDAL_MIN = 12;
    private static final String GRAB = "Grab Idle/Up";
    private static final String AUTO_CALIBRATE = "Auto Calibrate ETB 1";

    /** Output frame layout below, without the leading response-code byte. */
    private static final int OUTPUT_SIZE = 10;
    private static final int IMAGE_SIZE = 12;
    private static final int PEDAL_UP_OFFSET = 4;
    private static final int TPS_MAX_OFFSET = 8;

    // same names as the generated .ini: SensorCentral and the expressions are keyed by them
    private static final String INI = "[Constants]\npage = 1\n"
        + "throttlePedalPositionAdcChannel = scalar, U08, 0, \"\", 1, 0, 0, 255, 0\n"
        + "tps1_1AdcChannel = scalar, U08, 1, \"\", 1, 0, 0, 255, 0\n"
        + "etbFunctions1 = scalar, U08, 2, \"\", 1, 0, 0, 255, 0\n"
        + "throttlePedalUpVoltage = scalar, F32, " + PEDAL_UP_OFFSET + ", \"volts\", 1, 0, -6, 6, 2\n"
        + "tpsMax = scalar, S16, " + TPS_MAX_OFFSET + ", \"ADC\", 1, 0, -1000, 5000, 0\n"
        + "[OutputChannels]\n"
        + "hasIgnitionVoltage = bits, U08, 0, [1:1]\n"
        + "calibrationMode = scalar, U08, 1, \"\", 1, 0\n"
        + "calibrationValue = scalar, F32, 2, \"\", 1, 0\n"
        + "calibrationValue2 = scalar, F32, 6, \"\", 1, 0\n"
        + "isEtb1Enabled = { etbFunctions1 == 1 }\n"
        + "isTps1Primary = { tps1_1AdcChannel != 0 }\n"
        + "isPpsPrimary = { throttlePedalPositionAdcChannel != 0 }\n"
        + "[ConstantsExtensions]\n"
        + "maintainConstantValue = tpsMax, { (calibrationMode == " + CAL_MODE_TPS1_MAX + " ) ? calibrationValue : tpsMax }\n"
        + "maintainConstantValue = throttlePedalUpVoltage, { (calibrationMode == " + CAL_MODE_PEDAL_MIN
        + " ) ? calibrationValue  : throttlePedalUpVoltage }\n"
        + "[ControllerCommands]\n"
        + "cmd_calibrate_pedal_up = \"Z\\x00\\x14\\x00\\x06\"\n"
        + "cmd_etb_auto_calibrate = \"Z\\x00\\x14\\x00\\x0E\"\n"
        + "[UserDefined]\n"
        + "dialog = pedalSensor, \"Accelerator pedal\"\n"
        + "field = \"Up (idle) voltage\", throttlePedalUpVoltage, 1, {isPpsPrimary}\n"
        + "commandButton = \"" + GRAB + "\", cmd_calibrate_pedal_up, { hasIgnitionVoltage && isPpsPrimary }\n"
        + "dialog = tpsCalibration, \"TPS\"\n"
        + "field = \"Primary open\", tpsMax, 1, {isTps1Primary}\n"
        + "commandButton = \"" + AUTO_CALIBRATE + "\", cmd_etb_auto_calibrate,   "
        + "{ hasIgnitionVoltage && isEtb1Enabled && isTps1Primary && calibrationMode == " + CAL_MODE_NONE + "}\n";

    /**
     * TunerStudio greys "Grab Idle/Up" out while no pedal input is assigned, and with it
     * {@code isPpsPrimary} false.
     * todo: the Console drops the commandButton enable condition, so the button stays clickable
     */
    @Test
    void commandButtonStaysEnabledWhenItsSettingConditionIsFalse() throws Throwable {
        IniFileModel ini = parse();
        publish(ini, true, CAL_MODE_NONE, 0);
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
            try {
                // no pedal input assigned: throttlePedalPositionAdcChannel == 0
                widget.update("pedalSensor", ini, ConfigurationImageTestHelper.newLittleEndian(IMAGE_SIZE));
                JButton grab = findButton(widget.getContentPane(), GRAB);
                assertNotNull(grab);
                // bad behavior: expected disabled
                assertTrue(grab.isEnabled());
            } finally {
                widget.destroy();
            }
        });
    }

    /**
     * TunerStudio greys the calibration buttons out without ignition voltage, and "Auto Calibrate"
     * also while another calibration is reported by {@code calibrationMode}.
     * todo: the Console does not follow live output channels for commandButton either
     */
    @Test
    void commandButtonStaysEnabledWhenItsLiveConditionIsFalse() throws Throwable {
        IniFileModel ini = parse();
        AtomicReference<CalibrationDialogWidget> ref = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
                ref.set(widget);
                widget.update("tpsCalibration", ini, calibratableImage());
                widget.setActive(true);
            });

            publish(ini, false, CAL_MODE_NONE, 0);
            SwingUtilities.invokeAndWait(() -> {
                JButton autoCalibrate = findButton(ref.get().getContentPane(), AUTO_CALIBRATE);
                assertNotNull(autoCalibrate);
                // bad behavior: no ignition voltage, expected disabled
                assertTrue(autoCalibrate.isEnabled());
            });

            publish(ini, true, CAL_MODE_TPS1_MAX, 870);
            SwingUtilities.invokeAndWait(() ->
                // bad behavior: calibration in progress, expected disabled
                assertTrue(findButton(ref.get().getContentPane(), AUTO_CALIBRATE).isEnabled()));
        } finally {
            destroy(ref);
        }
    }

    /**
     * "Grab Idle/Up" makes the ECU report {@code calibrationMode == PedalMin} with the measured
     * voltage; TunerStudio then stores that voltage as "Up (idle) voltage".
     * todo: the Console never applies maintainConstantValue to a setting, so the grab has no effect
     */
    @Test
    void grabbedPedalVoltageIsNotCopiedIntoTheSetting() throws Throwable {
        IniFileModel ini = parse();
        AtomicReference<CalibrationDialogWidget> ref = new AtomicReference<>();
        AtomicInteger configChanges = new AtomicInteger();
        try {
            SwingUtilities.invokeAndWait(() -> {
                CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
                ref.set(widget);
                widget.setOnConfigChange(image -> configChanges.incrementAndGet());
                widget.update("pedalSensor", ini, calibratableImage());
                widget.setActive(true);
            });

            publish(ini, true, CAL_MODE_PEDAL_MIN, 0.75f);
            SwingUtilities.invokeAndWait(() -> {
                // bad behavior: expected 0.75
                assertEquals(0f, pedalUpVoltage(ref.get().getWorkingImage()));
                assertEquals(0, configChanges.get());
            });
        } finally {
            destroy(ref);
        }
    }

    /**
     * ETB auto calibration reports its results one after another through the same channels,
     * here the primary sensor "fully open" reading.
     * todo: the Console leaves the setting untouched, so the calibration result is lost
     */
    @Test
    void etbAutoCalibrationResultIsNotCopiedIntoTheSetting() throws Throwable {
        IniFileModel ini = parse();
        AtomicReference<CalibrationDialogWidget> ref = new AtomicReference<>();
        AtomicInteger configChanges = new AtomicInteger();
        try {
            SwingUtilities.invokeAndWait(() -> {
                CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
                ref.set(widget);
                widget.setOnConfigChange(image -> configChanges.incrementAndGet());
                widget.update("tpsCalibration", ini, calibratableImage());
                widget.setActive(true);
            });

            publish(ini, true, CAL_MODE_TPS1_MAX, 870);
            SwingUtilities.invokeAndWait(() -> {
                // bad behavior: expected 870
                assertEquals(0, ByteBuffer.wrap(ref.get().getWorkingImage().getContent())
                    .order(ByteOrder.LITTLE_ENDIAN).getShort(TPS_MAX_OFFSET));
                assertEquals(0, configChanges.get());
            });
        } finally {
            destroy(ref);
        }
    }

    /**
     * todo: the .ini model keeps maintainConstantValue only for [PcVariables], the ECU settings
     * that calibration commands maintain are discarded while reading
     */
    @Test
    void maintainConstantValueOfEcuSettingIsNotKeptByTheIniModel() throws Throwable {
        IniFileModel ini = parse();
        assertTrue(ini.findIniField("throttlePedalUpVoltage").isPresent());
        // bad behavior: expected the expression to be available to the Console
        assertFalse(ini.getMaintainedPcVariableExpressions().containsKey("throttlePedalUpVoltage"));
        assertFalse(ini.getMaintainedPcVariableExpressions().containsKey("tpsMax"));
    }

    /** Pedal, TPS and ETB all configured: only live conditions remain. */
    private static ConfigurationImage calibratableImage() {
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(IMAGE_SIZE);
        image.getContent()[0] = 3;
        image.getContent()[1] = 4;
        image.getContent()[2] = 1;
        return image;
    }

    private static float pedalUpVoltage(ConfigurationImage image) {
        return ByteBuffer.wrap(image.getContent()).order(ByteOrder.LITTLE_ENDIAN).getFloat(PEDAL_UP_OFFSET);
    }

    private static IniFileModel parse() throws Throwable {
        return IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(new ByteArrayInputStream(
            INI.getBytes(StandardCharsets.US_ASCII))), "calibrationCommands.ini", mock(IniFileMetaInfo.class));
    }

    private static void publish(IniFileModel ini, boolean hasIgnitionVoltage, int calibrationMode, float calibrationValue) {
        // one response-code byte ahead of the output channels
        ByteBuffer frame = ByteBuffer.allocate(1 + OUTPUT_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        frame.put(1, (byte) (hasIgnitionVoltage ? 2 : 0));
        frame.put(2, (byte) calibrationMode);
        frame.putFloat(3, calibrationValue);
        SensorCentral.getInstance().grabSensorValues(frame.array(), ini, null);
        // the live values did arrive: what follows is about what the Console does with them
        assertEquals(hasIgnitionVoltage ? 1 : 0, SensorCentral.getInstance().getValue("hasIgnitionVoltage"));
        assertEquals(calibrationMode, SensorCentral.getInstance().getValue("calibrationMode"));
        assertEquals(calibrationValue, SensorCentral.getInstance().getValue("calibrationValue"));
    }

    private static void destroy(AtomicReference<CalibrationDialogWidget> ref) throws Throwable {
        SwingUtilities.invokeAndWait(() -> {
            if (ref.get() != null) {
                ref.get().destroy();
            }
        });
    }

    private static JButton findButton(Container container, String text) {
        for (Component component : container.getComponents()) {
            if (component instanceof JButton && text.equals(((JButton) component).getText())) {
                return (JButton) component;
            }
            if (component instanceof Container) {
                JButton nested = findButton((Container) component, text);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }
}
