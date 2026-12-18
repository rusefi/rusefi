package com.rusefi.ui;

import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniFileReaderUtil;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

public final class GaugePickerFixture {
    private static final String ACTIVE = "{ isInjectionEnabled }";

    private GaugePickerFixture() {
    }

    public static UIContext createContext() throws Throwable {
        String text = "[Constants]\npage = 1\n"
            + "isInjectionEnabled = scalar, U08, 0, \"\", 1, 0, 0, 1, 0\n"
            + "[GaugeConfigurations]\ngaugeCategory = Engine\n"
            + "rpmGauge = rpm, \"Speed\", \"rpm\", 0, 8000, 0, 0, 7000, 8000, 0, 0\n"
            + "pwGauge = pulseWidth, \"Injection\", \"ms\", 0, 30, 0, 0, 25, 30, 1, 0, " + ACTIVE + "\n"
            + "gaugeCategory = Disabled\n"
            + "unusedGauge = unused, \"Unused\", \"ms\", 0, 30, 0, 0, 25, 30, 1, 0, { 0 }\n";
        IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))),
            "gauge-picker.ini", mock(IniFileMetaInfo.class));
        UIContext context = new UIContext();
        context.iniFileState.setIniFileModelForTest(ini);
        return context;
    }

    public static void setInjectionEnabled(UIContext context, boolean enabled) {
        byte[] tune = {(byte) (enabled ? 1 : 0)};
        context.fireConfigImageChanged(ConfigurationImageTestHelper.newLittleEndian(tune));
        assertEquals(enabled, ExpressionEvaluator.evaluateBooleanExpression(ACTIVE,
            context.iniFileState.getIniFileModel(), context.getCurrentConfigurationImage()));
    }
}
