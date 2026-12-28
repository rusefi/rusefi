package com.rusefi.ui.widgets;

import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.TsStringFunction;
import com.opensr5.ini.field.IniField;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.ViewSettings;
import com.rusefi.ui.util.UiUtils;
import com.rusefi.ui.widgets.tune.CalibrationDialogWidget;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import com.rusefi.ini.reader.IniFileReaderUtil;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GaugeValidityTest {
    @Test
    void invalidReadingKeepsTheTemplateGaugeTitle() throws Throwable {
        String template = Files.readString(Path.of("../../firmware/tunerstudio/gauge_declarations.ini"));
        Matcher title = Pattern.compile("RPMGauge\\s*=\\s*RPMValue,\\s*\\\"([^\\\"]+)\\\"").matcher(template);
        assertTrue(title.find());
        for (String file : new String[]{"gauge_declarations.ini", "transient_gauges.ini", "tunerstudio.template.ini"}) {
            assertFalse(Files.readString(Path.of("../../firmware/tunerstudio", file)).contains("sensorValidityLabels"), file);
        }
        IniFileModel ini = ini("[PcVariables]\nsensorValidityLabels = bits, U08, [0:0], \"\", \"INVALID\"\n");
        assertEquals("RPM - engine speed",
            TsStringFunction.resolve(title.group(1), ini, null, Map.of("RPMValueValid", 0.0)));
    }

    @Test
    void batteryGaugeLowDangerThreshold() throws Throwable {
        String template = Files.readString(Path.of("../../firmware/tunerstudio/gauge_declarations.ini"));
        String definition = template.lines().filter(line -> line.trim().startsWith("VBattGauge"))
            .findFirst().orElseThrow();
        IniFileModel ini = ini("[GaugeConfigurations]\n" + definition + "\n");
        assertEquals(9, GaugeScale.fromIni(ini.getGauge("VBattGauge"), ini, null).getLowDanger());
    }

    @Test
    void discoversOnlyPublishedOutputChannelsByNameIncludingExpressions() throws Throwable {
        IniFileModel ini = ini("[Constants]\npage = 1\nunpublishedValid = bits, U08, 0, [0:0], \"Off\", \"On\"\n"
            + "[OutputChannels]\ncustomValid = bits, U08, 4, [0:0]\n"
            + "oilPressureValid = bits, U08, 4, [1:1]\nselectedAfrLambda1Valid = { 1 }\n"
            + "isLegacyOnlyValid = { 1 }\nRPMValueValid = { 0 }\n");
        assertTrue("customValid".equalsIgnoreCase(GaugeValidity.findChannel(ini, "CUSTOM")));
        assertTrue("oilPressureValid".equalsIgnoreCase(GaugeValidity.findChannel(ini, "OilPressure")));
        assertTrue("selectedAfrLambda1Valid".equalsIgnoreCase(GaugeValidity.findChannel(ini, "selectedAfrLambda1")));
        assertTrue("RPMValueValid".equalsIgnoreCase(GaugeValidity.findChannel(ini, "RPMValue")), "match the complete channel name");
        assertNull(GaugeValidity.findChannel(ini, "LegacyOnly"), "do not prepend is");
        assertNull(GaugeValidity.findChannel(ini, "Lambda1"), "no hardcoded sensor aliases");
        assertNull(GaugeValidity.findChannel(ini, "Unpublished"), "a tune setting is not a validity output");
        assertNull(GaugeValidity.findChannel(ini, "OilPressureTarget"));
        assertNull(GaugeValidity.findChannel(null, "OilPressure"));
    }

    @Test
    void matchesPublishedValidityFlagsToGaugeChannels() throws Exception {
        Set<String> published = new HashSet<>();
        String channels = Files.readString(Path.of("../../firmware/console/binary/output_channels.txt"));
        Matcher bits = Pattern.compile("(?m)^\\s*bit (\\w+Valid);").matcher(channels);
        while (bits.find()) {
            published.add(bits.group(1).toLowerCase(Locale.ROOT));
        }
        Matcher expressions = Pattern.compile("(?m)^\\s*(\\w+Valid)\\s*=").matcher(validityExpressions());
        while (expressions.find()) {
            published.add(expressions.group(1).toLowerCase(Locale.ROOT));
        }
        int checked = 0;
        for (String file : new String[]{"gauge_declarations.ini", "transient_gauges.ini"}) {
            String template = Files.readString(Path.of("../../firmware/tunerstudio", file));
            Matcher gauge = Pattern.compile("(?m)^\\s*\\w+\\s*=\\s*(\\w+),").matcher(template);
            while (gauge.find()) {
                String channel = gauge.group(1);
                String flag = (channel + "Valid").toLowerCase(Locale.ROOT);
                if (!published.contains(flag)) {
                    continue;
                }
                IniFileModel ini = mock(IniFileModel.class);
                when(ini.getAllOutputChannels()).thenReturn(Map.of(flag, mock(IniField.class)));
                assertEquals(flag, GaugeValidity.findChannel(ini, channel), channel);
                checked++;
            }
        }
        assertEquals(55, checked, "include every standard and transient sensor gauge, including transmission slip and CLT/IAT");
    }

    @Test
    void everyStoredValidityBitNamesItsOutputChannel() throws Exception {
        String source = Files.readString(Path.of("../../firmware/console/binary/output_channels.txt"));
        Set<String> channels = new HashSet<>();
        Set<String> arrays = new HashSet<>();
        Matcher fields = Pattern.compile("(?m)^\\s*\\w+(\\[[^\\n]+ iterate])?\\s+(?:autoscale\\s+)?(\\w+)[;\\s]").matcher(source);
        while (fields.find()) {
            (fields.group(1) == null ? channels : arrays).add(fields.group(2).toLowerCase(Locale.ROOT));
        }
        Matcher bits = Pattern.compile("(?m)^\\s*bit ((\\w+)Valid);").matcher(source);
        int checked = 0;
        while (bits.find()) {
            String channel = bits.group(2).toLowerCase(Locale.ROOT);
            assertTrue(channels.contains(channel) || arrays.contains(channel.replaceFirst("[0-9]+$", "")), bits.group(1));
            checked++;
        }
        assertEquals(47, checked);
    }

    @Test
    void derivedValidityExpressionsFollowTheirSourceBits() throws Throwable {
        // Use the real template definitions: conversions and alternate mixture views must keep
        // validity independent of the displayed units and value.
        IniFileModel ini = ini("[OutputChannels]\n"
            + "lambdaValueValid = bits, U08, 0, [0:0]\n"
            + "lambdaValue2Valid = bits, U08, 0, [1:1]\n"
            + "MAPValueValid = bits, U08, 0, [2:2]\n"
            + "vehicleSpeedKphValid = bits, U08, 0, [3:3]\n" + validityExpressions());
        SensorCentral sensors = SensorCentral.getInstance();
        for (String value : List.of("AFRValue", "afrGasolineScale", "selectedAfrLambda1", "veAnalyzeAfrLambda1",
                "AFRValue2", "afr2GasolineScale", "selectedAfrLambda2", "veAnalyzeAfrLambda2", "MapPressure", "vehicleSpeed")) {
            String flag = GaugeValidity.findChannel(ini, value);
            assertNotNull(flag, value);
            com.rusefi.core.ISensorCentral.ListenerToken token = sensors.addListener(flag, ignored -> { });
            try {
                int bit = value.equals("MapPressure") ? 2 : value.equals("vehicleSpeed") ? 3 : value.contains("2") ? 1 : 0;
                for (int bits : new int[]{0, 1, 2, 4, 8, 15, 0}) {
                    sensors.grabSensorValues(new byte[]{0, (byte) bits}, ini, null);
                    assertEquals((bits >> bit) & 1, sensors.getValue(flag), flag);
                }
            } finally {
                token.remove();
            }
        }
    }

    private static String validityExpressions() throws java.io.IOException {
        String source = Files.readString(Path.of("../../firmware/tunerstudio/tunerstudio.template.ini"));
        Matcher expressions = Pattern.compile("(?m)^\\s*\\w+Valid\\s*=\\s*\\{[^\\n]+}").matcher(source);
        StringBuilder result = new StringBuilder();
        while (expressions.find()) {
            result.append(expressions.group()).append('\n');
        }
        return result.toString();
    }

    @Test
    void temperatureErrorIndicatorsAndGaugeOverlaysAgree() throws Throwable {
        String template = Files.readString(Path.of("../../firmware/tunerstudio/tunerstudio.template.ini"));
        StringBuilder definitions = new StringBuilder("[OutputChannels]\n"
            + "coolant = scalar, F32, 0, \"deg C\", 1, 0\n"
            + "intake = scalar, F32, 0, \"deg C\", 1, 0\n"
            + "isCltError = bits, U08, 4, [0:0]\n"
            + "isIatError = bits, U08, 4, [1:1]\n"
            + "useMetricOnInterface = scalar, U08, 5, \"\", 1, 0\n");
        template.lines().filter(line -> line.matches("\\s*(coolantTemperature|intakeTemperature)\\s*=.*"))
            .forEach(line -> definitions.append(line).append('\n'));
        definitions.append(validityExpressions()).append("[GaugeConfigurations]\n");
        String gauges = Files.readString(Path.of("../../firmware/tunerstudio/gauge_declarations.ini"));
        for (String name : List.of("CLTGauge", "IATGauge")) {
            Matcher channel = Pattern.compile(name + "\\s*=\\s*(\\w+),").matcher(gauges);
            assertTrue(channel.find());
            definitions.append(name).append(" = ").append(channel.group(1))
                .append(", \"Temperature\", \"deg\", -40, 284, -15, 1, 203, 230, 1, 0\n");
        }
        IniFileModel ini = ini(definitions.toString());
        for (String channel : List.of("coolant", "coolantTemperature", "intake", "intakeTemperature")) {
            assertNotNull(GaugeValidity.findChannel(ini, channel), channel);
        }
        UIContext context = new UIContext();
        context.iniFileState.setIniFileModelForTest(ini);
        SensorCentral sensors = SensorCentral.getInstance();
        sensors.reset();
        SwingUtilities.invokeAndWait(() -> {
            JPanelWithListener coolant = new JPanelWithListener(new BorderLayout());
            JPanelWithListener intake = new JPanelWithListener(new BorderLayout());
            // These subscriptions model the working CLT and IAT error indicators.
            com.rusefi.core.ISensorCentral.ListenerToken cltIndicator = sensors.addListener("isCltError", ignored -> { });
            com.rusefi.core.ISensorCentral.ListenerToken iatIndicator = sensors.addListener("isIatError", ignored -> { });
            try {
                SensorGauge.createGaugeBody(context, "CLTGauge", coolant, name -> { }, null);
                SensorGauge.createGaugeBody(context, "IATGauge", intake, name -> { }, null);
                for (int metric : new int[]{1, 0}) {
                    for (int errors : new int[]{0, 1, 2, 3, 0}) {
                        byte[] frame = ByteBuffer.allocate(7).order(ByteOrder.LITTLE_ENDIAN)
                            .put((byte) 0).putFloat(0).put((byte) errors).put((byte) metric).array();
                        sensors.grabSensorValues(frame, ini, null);
                        assertEquals(errors & 1, sensors.getValue("isCltError"));
                        assertEquals((errors >> 1) & 1, sensors.getValue("isIatError"));
                        assertEquals(metric == 1 ? 0 : 32, sensors.getValue("coolantTemperature"));
                        assertEquals(metric == 1 ? 0 : 32, sensors.getValue("intakeTemperature"));
                        assertEquals((errors & 1) == 0 ? 1 : 0, sensors.getValue("coolantTemperatureValid"));
                        assertEquals((errors & 2) == 0 ? 1 : 0, sensors.getValue("intakeTemperatureValid"));
                        assertEquals((errors & 1) != 0, GaugeValidity.isInvalid((JComponent) coolant.getComponent(0)),
                            "CLT overlay follows its error indicator, including recovery");
                        assertEquals((errors & 2) != 0, GaugeValidity.isInvalid((JComponent) intake.getComponent(0)),
                            "IAT overlay follows its error indicator, including recovery");
                    }
                }
            } finally {
                coolant.removeAllChildrenAndListeners();
                intake.removeAllChildrenAndListeners();
                cltIndicator.remove();
                iatIndicator.remove();
            }
        });
    }

    @Test
    void framesToggleOverlayWithoutChangingTitleOrReading() throws Throwable {
        for (GaugeDisplayKind kind : List.of(GaugeDisplayKind.ROUND, GaugeDisplayKind.TEXT,
                GaugeDisplayKind.HORIZONTAL_BAR, GaugeDisplayKind.VERTICAL_BAR)) {
            checkDisplay(kind);
        }
    }

    private void checkDisplay(GaugeDisplayKind kind) throws Throwable {
        UIContext context = context(true);
        JPanelWithListener wrapper = new JPanelWithListener(new BorderLayout());
        SensorCentral.getInstance().reset();
        SwingUtilities.invokeAndWait(() -> {
            try {
                SensorGauge.createGaugeBody(context, "oilGauge", wrapper, name -> { }, List.of(), kind, GaugeScaleOverrides.NONE);
                JComponent gauge = (JComponent) wrapper.getComponent(0);
                assertFalse(GaugeValidity.isInvalid(gauge), "no validity sample yet");
                frame(context, 1);
                int[] validPixels = pixels(gauge);
                frame(context, 0);
                assertTrue(GaugeValidity.isInvalid(gauge));
                assertFalse(Arrays.equals(validPixels, pixels(gauge)), "overlay is actually painted for " + kind);
                assertEquals("Oil pressure", gauge instanceof CircularGauge
                    ? ((CircularGauge) gauge).getTitle() : ((CardGauge) gauge).getTitle());
                assertEquals("42", gauge instanceof CircularGauge
                    ? ((CircularGauge) gauge).getDisplayText() : ((CardGauge) gauge).getDisplayText());
                frame(context, 1);
                assertFalse(GaugeValidity.isInvalid(gauge));
                assertArrayEquals(validPixels, pixels(gauge), "validity recovery removes only the overlay");
            } finally {
                wrapper.removeAllChildrenAndListeners();
            }
        });
        assertFalse(hasValidityDemand());
    }

    @Test
    void optionAndVisibilityControlDemandAndReplacementRemovesTheOldBinding() throws Throwable {
        UIContext context = context(true);
        Node saved = new Node();
        context.viewSettings.bind(saved);
        assertTrue(context.viewSettings.isGaugeValidityShown());
        JPanelWithListener wrapper = new JPanelWithListener(new BorderLayout());
        SwingUtilities.invokeAndWait(() -> {
            try {
                SensorGauge.createGaugeBody(context, "oilGauge", wrapper, name -> { }, null);
                JComponent original = (JComponent) wrapper.getComponent(0);
                frame(context, 0);
                assertTrue(GaugeValidity.isInvalid(original));
                assertTrue(hasValidityDemand());
                context.viewSettings.setGaugeValidityShown(false);
                assertFalse(GaugeValidity.isInvalid(original));
                assertFalse(hasValidityDemand());
                assertFalse(new ViewSettings(saved).isGaugeValidityShown(), "option is persisted");
                context.viewSettings.setGaugeValidityShown(true);
                assertTrue(hasValidityDemand());
                frame(context, 1);
                assertFalse(GaugeValidity.isInvalid(original));
                wrapper.setActive(false);
                assertFalse(hasValidityDemand());
                wrapper.setActive(true);
                assertTrue(hasValidityDemand());
                SensorGauge.createGaugeBody(context, "otherGauge", wrapper, name -> { }, null);
                frame(context, 0);
                assertFalse(GaugeValidity.isInvalid(original));
                assertFalse(GaugeValidity.isInvalid((JComponent) wrapper.getComponent(0)));
                assertFalse(hasValidityDemand());
            } finally {
                wrapper.removeAllChildrenAndListeners();
            }
        });
        context.viewSettings.setGaugeValidityShown(false);
        context.viewSettings.setGaugeValidityShown(true);
        assertFalse(hasValidityDemand(), "destroyed gauges cannot resubscribe when the setting changes");
    }

    @Test
    void olderIniWithoutFlagKeepsNormalGaugeEvenWithAStaleCachedFlag() throws Throwable {
        UIContext context = context(false);
        SensorCentral.getInstance().setValue(0, "oilPressureValid");
        JPanelWithListener wrapper = new JPanelWithListener(new BorderLayout());
        SwingUtilities.invokeAndWait(() -> {
            try {
                SensorGauge.createGaugeBody(context, "oilGauge", wrapper, name -> { }, null);
                frame(context, 0);
                assertFalse(GaugeValidity.isInvalid((JComponent) wrapper.getComponent(0)));
                assertFalse(hasValidityDemand());
            } finally {
                wrapper.removeAllChildrenAndListeners();
            }
        });
    }

    @Test
    void tuningStripAndCalibrationDialogFollowValidityAndReleaseDemand() throws Throwable {
        UIContext context = context(true);
        ConnectionStatusValue previous = ConnectionStatusLogic.INSTANCE.getValue();
        SwingUtilities.invokeAndWait(() -> {
            ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.CONNECTED);
            TextGauge strip = new TextGauge(context, "oilGauge", new Node(), name -> { });
            CalibrationDialogWidget dialog = new CalibrationDialogWidget(context);
            try {
                strip.setActive(true);
                IniFileModel ini = context.iniFileState.getIniFileModel();
                dialog.update(ini.getDialogs().get("oilDialog"), ini, null);
                dialog.setActive(true);
                JComponent radial = (JComponent) UiUtils.getAllComponents(dialog.getContentPane()).stream()
                    .filter(c -> c instanceof CircularGauge).findFirst().orElseThrow();
                for (int valid : new int[]{0, 1, 0}) {
                    frame(context, valid);
                    assertEquals(valid == 0, GaugeValidity.isInvalid(strip.getContent()));
                    assertEquals(valid == 0, GaugeValidity.isInvalid(radial));
                }
                int[] invalidPixels = pixels(strip.getContent());
                context.viewSettings.setGaugeValidityShown(false);
                assertFalse(Arrays.equals(invalidPixels, pixels(strip.getContent())), "strip paints the overlay above its labels");
                context.viewSettings.setGaugeValidityShown(true);
                ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.NOT_CONNECTED);
                assertFalse(GaugeValidity.isInvalid(strip.getContent()));
                assertFalse(GaugeValidity.isInvalid(radial));
                // The next frame is invalid again, even if its flag equals the previous reading.
                ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.CONNECTED);
                frame(context, 0);
                assertTrue(GaugeValidity.isInvalid(strip.getContent()));
                assertTrue(GaugeValidity.isInvalid(radial));
                strip.setActive(false);
                dialog.setActive(false);
                assertFalse(hasValidityDemand());
            } finally {
                strip.destroy();
                dialog.destroy();
                ConnectionStatusLogic.INSTANCE.setValue(previous);
            }
        });
        assertFalse(hasValidityDemand());
    }

    private static UIContext context(boolean withFlag) throws Throwable {
        IniFileModel ini = ini("[OutputChannels]\nOilPressure = scalar, F32, 0, \"kPa\", 1, 0\n"
            + (withFlag ? "oilPressureValid = bits, U08, 4, [0:0]\n" : "")
            + "other = scalar, F32, 0, \"\", 1, 0\n"
            + "[GaugeConfigurations]\noilGauge = OilPressure, \"Oil pressure\", \"kPa\", 0, 100, 0, 0, 90, 100, 0, 0\n"
            + "otherGauge = other, \"Other\", \"\", 0, 100, 0, 0, 90, 100, 0, 0\n"
            + "[UserDefined]\ndialog = oilDialog, \"Oil\"\ngauge = oilGauge\n");
        UIContext context = new UIContext();
        context.iniFileState.setIniFileModelForTest(ini);
        return context;
    }

    private static void frame(UIContext context, int valid) {
        byte[] frame = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN)
            .put((byte) 0).putFloat(42).put((byte) valid).array();
        SensorCentral.getInstance().grabSensorValues(frame, context.iniFileState.getIniFileModel(), null);
    }

    private static boolean hasValidityDemand() {
        return SensorCentral.getInstance().getOutputChannelDemand().getChannels().contains("oilpressurevalid");
    }

    private static int[] pixels(JComponent component) {
        component.setSize(240, 160);
        component.doLayout();
        BufferedImage image = new BufferedImage(240, 160, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        component.paint(g);
        g.dispose();
        return image.getRGB(0, 0, 240, 160, null, 0, 240);
    }

    private static IniFileModel ini(String text) throws Throwable {
        return IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(new ByteArrayInputStream(
            text.getBytes(StandardCharsets.US_ASCII))), "validity.ini", mock(IniFileMetaInfo.class));
    }
}
