package com.rusefi.ui.widgets;

import com.opensr5.ini.GaugeModel;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.IniValue;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** #10915: the number a Tuning strip card shows for a gauge without decimals, next to the Gauges tab. */
class TextGaugeValueTextTest {
    /** MAPGauge from gauge_declarations.ini (metric): no decimals. */
    private static GaugeModel map() {
        return new GaugeModel("MAPGauge", "MapPressure", IniValue.ofString("MAP"), IniValue.ofString("kPa"),
            IniValue.ofNumeric(0), IniValue.ofNumeric(300), IniValue.ofNumeric(10), IniValue.ofNumeric(10),
            IniValue.ofNumeric(200), IniValue.ofNumeric(200), IniValue.ofNumeric(0), IniValue.ofNumeric(0));
    }

    private static UIContext context(GaugeModel gauge) {
        IniFileModel ini = mock(IniFileModel.class);
        when(ini.getGauge(gauge.getName())).thenReturn(gauge);
        UIContext uiContext = new UIContext();
        uiContext.iniFileState.setIniFileModelForTest(ini);
        return uiContext;
    }

    private static String cardText(UIContext uiContext, double value) {
        TextGauge card = new TextGauge(uiContext, "MAPGauge", new Node(), name -> { });
        try {
            card.showValueForTests(value, 0);
            return card.getShownValueForTests();
        } finally {
            card.destroy();
        }
    }

    @Test
    void wholeNumberCardRoundsLikeTheGaugesTab() {
        GaugeModel map = map();
        UIContext uiContext = context(map);
        CardGauge gaugesTab = new DigitalGauge(SensorGauge.iniScale(uiContext, map), map);

        for (double value : new double[]{99.9, 99.4, -0.9, 0}) {
            assertEquals(gaugesTab.text(value), cardText(uiContext, value), "strip card against Gauges tab for " + value);
        }
        assertEquals("100", cardText(uiContext, 99.9));
        assertEquals("-1", cardText(uiContext, -0.9));
    }
}
