package com.rusefi.ui.widgets;

import com.opensr5.ini.GaugeModel;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.IniValue;
import com.opensr5.ini.IniFileMetaInfo;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.io.ConnectionStatusValue;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.Test;

import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A Tuning strip card draws its value's bar and history using the range and limits of its gauge. */
class TextGaugeTraceTest {
    private static UIContext withAfrGauge() {
        // afr1Gauge from gauge_declarations.ini
        GaugeModel afr = new GaugeModel("afr1Gauge", "AFRValue",
            IniValue.ofString("Air/Fuel Ratio"), IniValue.ofString("AFR"),
            IniValue.ofNumeric(10), IniValue.ofNumeric(19.4),
            IniValue.ofNumeric(12), IniValue.ofNumeric(13),
            IniValue.ofNumeric(15), IniValue.ofNumeric(16),
            IniValue.ofNumeric(2), IniValue.ofNumeric(2));
        IniFileModel ini = mock(IniFileModel.class);
        when(ini.getGauge("afr1Gauge")).thenReturn(afr);
        UIContext uiContext = new UIContext();
        uiContext.iniFileState.setIniFileModelForTest(ini);
        return uiContext;
    }

    @Test
    void cardTakesRangeAndLimitsFromItsGauge() {
        UIContext uiContext = withAfrGauge();

        TextGauge gauge = new TextGauge(uiContext, "afr1Gauge", new Node(), name -> { });
        try {
            assertTrue(gauge.getTraceForTests().hasRange());
            gauge.getTraceForTests().add(16.5);
            assertEquals(CircularGauge.Zone.DANGER, gauge.getTraceForTests().zone());
        } finally {
            gauge.destroy();
        }
    }

    @Test
    void unknownChannelDrawsNothing() {
        UIContext uiContext = new UIContext();
        uiContext.iniFileState.setIniFileModelForTest(mock(IniFileModel.class));

        TextGauge gauge = new TextGauge(uiContext, "noSuchGauge", new Node(), name -> { });
        try {
            assertFalse(gauge.getTraceForTests().hasRange());
        } finally {
            gauge.destroy();
        }
    }

    @Test
    void scaleSettingsReplaceTheIniRangeAndAreKeptOnTheSlot() {
        UIContext uiContext = withAfrGauge();
        Node slot = new Node();
        TextGauge gauge = new TextGauge(uiContext, "afr1Gauge", slot, name -> { });
        try {
            // after the four display choices and their separator
            assertEquals(TextGauge.SCALE, ((JMenuItem) gauge.createPopupMenu(uiContext, name -> { })
                .getComponent(TextGaugeDisplay.values().length + 1)).getText());

            gauge.setScaleOverrides(uiContext, new GaugeScaleOverrides(10.0, 20.0, 18.0, null));
            gauge.getTraceForTests().add(15);
            assertEquals(0.5, gauge.getTraceForTests().fraction(), 1e-9);
            // the .ini warning limit still applies inside the new range
            assertEquals(CircularGauge.Zone.WARNING, gauge.getTraceForTests().zone());
            gauge.getTraceForTests().add(18);
            assertEquals(CircularGauge.Zone.DANGER, gauge.getTraceForTests().zone());
            assertEquals(20.0, GaugeScaleOverrides.read(slot).getMax());
        } finally {
            gauge.destroy();
        }

        // a card restored from the same slot keeps the setting
        TextGauge restored = new TextGauge(uiContext, "afr1Gauge", slot, name -> { });
        try {
            restored.getTraceForTests().add(15);
            assertEquals(0.5, restored.getTraceForTests().fraction(), 1e-9);
        } finally {
            restored.destroy();
        }
    }

    /**
     * Creating a card while disconnected must not queue a trace reset behind the caller's back:
     * tests feed readings from the test thread right after construction, and a reset that lands on
     * the Swing thread in between forgets the reading (seen as a 0.5-versus-NaN failure on CI).
     */
    @Test
    void constructionDoesNotForgetAReadingAddedBeforeTheSwingThreadCatchesUp() throws Exception {
        UIContext uiContext = withAfrGauge();
        CountDownLatch holdSwingThread = new CountDownLatch(1);
        SwingUtilities.invokeLater(() -> {
            try {
                holdSwingThread.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        TextGauge gauge = new TextGauge(uiContext, "afr1Gauge", new Node(), name -> { });
        try {
            gauge.getTraceForTests().add(14.7);
            holdSwingThread.countDown();
            SwingUtilities.invokeAndWait(() -> { });
            // 14.7 halfway through the 10..19.4 ini range
            assertEquals(0.5, gauge.getTraceForTests().fraction(), 1e-9);
        } finally {
            holdSwingThread.countDown();
            gauge.destroy();
        }
    }

    @Test
    void displayChoiceIsKeptOnTheSlotAndStartsAsCombined() {
        UIContext uiContext = withAfrGauge();
        Node slot = new Node();
        TextGauge gauge = new TextGauge(uiContext, "afr1Gauge", slot, name -> { });
        try {
            assertEquals(TextGaugeDisplay.COMBINED, gauge.getDisplay());
            JPopupMenu menu = gauge.createPopupMenu(uiContext, name -> { });
            JRadioButtonMenuItem combined = (JRadioButtonMenuItem) menu.getComponent(0);
            assertEquals("Combined", combined.getText());
            assertTrue(combined.isSelected());

            ((JRadioButtonMenuItem) menu.getComponent(TextGaugeDisplay.CURVE.ordinal())).doClick();
            assertEquals(TextGaugeDisplay.CURVE, gauge.getDisplay());
            assertEquals("curve", slot.getProperty(TextGauge.DISPLAY, null));
            assertTrue(((JRadioButtonMenuItem) gauge.createPopupMenu(uiContext, name -> { })
                .getComponent(TextGaugeDisplay.CURVE.ordinal())).isSelected());
        } finally {
            gauge.destroy();
        }

        TextGauge restored = new TextGauge(uiContext, "afr1Gauge", slot, name -> { });
        try {
            assertEquals(TextGaugeDisplay.CURVE, restored.getDisplay());
        } finally {
            restored.destroy();
        }
    }

    @Test
    void curveCardKeepsShowingTheNumberAndTheStripHeight() {
        UIContext uiContext = withAfrGauge();
        TextGauge gauge = new TextGauge(uiContext, "afr1Gauge", new Node(), name -> { });
        try {
            int combinedHeight = gauge.getContent().getPreferredSize().height;
            gauge.showValueForTests(14.7, 0);
            gauge.setDisplay(TextGaugeDisplay.CURVE);
            assertEquals(String.format("%.2f", 14.7), gauge.getShownValueForTests());
            gauge.showValueForTests(15.1, 100);
            String updated = String.format("%.2f", 15.1);
            assertEquals(updated, gauge.getShownValueForTests());
            assertEquals(combinedHeight, gauge.getContent().getPreferredSize().height);

            gauge.setDisplay(TextGaugeDisplay.TEXT);
            assertEquals(updated, gauge.getShownValueForTests());
        } finally {
            gauge.destroy();
        }
    }

    @Test
    void aNarrowTallCardShrinksTheNumberInsteadOfCuttingIt() {
        UIContext uiContext = withAfrGauge();
        TextGauge gauge = new TextGauge(uiContext, "afr1Gauge", new Node(), name -> { });
        try {
            gauge.showValueForTests(14.7, 0);
            javax.swing.JPanel card = gauge.getContent();
            card.setSize(300, 200);
            card.doLayout();
            gauge.fitHeight(200);
            float wide = gauge.getValueFontSizeForTests();
            assertTrue(wide > 20, "a big card grows the number");

            card.setSize(90, 200);
            card.doLayout();
            gauge.fitHeight(200);
            assertTrue(gauge.getValueFontSizeForTests() < wide, "a narrow card holds it back");
            java.awt.Insets insets = card.getInsets();
            java.awt.FontMetrics metrics = card.getFontMetrics(card.getFont().deriveFont(java.awt.Font.BOLD,
                gauge.getValueFontSizeForTests()));
            // the scale's widest end, 19.40, fits the card
            assertTrue(metrics.stringWidth("19.40") <= 90 - insets.left - insets.right,
                "fits without an ellipsis");
        } finally {
            gauge.destroy();
        }
    }

    @Test
    void unknownDisplayKeyFallsBackToCombined() {
        assertEquals(TextGaugeDisplay.COMBINED, TextGaugeDisplay.lookup("nonsense"));
        for (TextGaugeDisplay display : TextGaugeDisplay.values()) {
            assertEquals(display, TextGaugeDisplay.lookup(display.getKey()));
        }
    }

    @Test
    void noScaleItemForAGaugeTheIniDoesNotKnow() {
        UIContext uiContext = new UIContext();
        uiContext.iniFileState.setIniFileModelForTest(mock(IniFileModel.class));
        TextGauge gauge = new TextGauge(uiContext, "noSuchGauge", new Node(), name -> { });
        try {
            // only the display choices
            JPopupMenu menu = gauge.createPopupMenu(uiContext, name -> { });
            assertEquals(TextGaugeDisplay.values().length, menu.getComponentCount());
            for (Component item : menu.getComponents()) {
                assertNotEquals(TextGauge.SCALE, ((JMenuItem) item).getText());
            }
        } finally {
            gauge.destroy();
        }
    }

    @Test
    void aSteadyReadingStillFeedsTheHistory() throws Throwable {
        // an unplugged CLT sensor reads the same value in every frame
        String text = "[OutputChannels]\n"
            + "steadyChannel = scalar, F32, 0, \"C\", 1, 0\n"
            + "[GaugeConfigurations]\n"
            + "steadyGauge = steadyChannel, \"Coolant temp\", \"C\", -50, 140, -15, 1, 95, 110, 1, 1\n";
        IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))),
            "steady.ini", mock(IniFileMetaInfo.class));
        UIContext uiContext = new UIContext();
        uiContext.iniFileState.setIniFileModelForTest(ini);
        SensorCentral sensors = SensorCentral.getInstance();
        ConnectionStatusValue previous = ConnectionStatusLogic.INSTANCE.getValue();
        ConnectionStatusLogic.INSTANCE.setValue(ConnectionStatusValue.CONNECTED);
        // All three samples belong to the same history window, even if the Swing thread stalls.
        TextGauge gauge = new TextGauge(uiContext, "steadyGauge", new Node(), name -> { }, () -> 0L);
        try {
            gauge.setActive(true);
            assertTrue(sensors.getOutputChannelDemand().getChannels().contains("steadychannel"));
            SwingUtilities.invokeAndWait(() -> { });
            int before = gauge.getTraceForTests().historySize();
            for (int i = 0; i < 3; i++) {
                // output-channel offsets follow the protocol response-code byte
                byte[] frame = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN)
                    .put((byte) 0).putFloat(-41.5f).array();
                sensors.grabSensorValues(frame, ini, null);
                SwingUtilities.invokeAndWait(() -> { });
            }
            assertEquals(before + 3, gauge.getTraceForTests().historySize());
            // below the .ini range of -40 the bar would stay empty; this gauge starts at -50
            assertTrue(gauge.getTraceForTests().fraction() > 0);
        } finally {
            gauge.destroy();
            ConnectionStatusLogic.INSTANCE.setValue(previous);
        }
        assertFalse(sensors.getOutputChannelDemand().getChannels().contains("steadychannel"));
    }
}
