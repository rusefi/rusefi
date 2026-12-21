package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IndicatorModel;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.SensorCentral;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Chip on/off state and text, and which changes {@link IndicatorPanel} reports. */
class IndicatorPanelChipStateTest {
    private static final String FAN = "chipStateTestFan";
    private static final String CUT = "chipStateTestCut";
    private static final String REASON = "chipStateTestReason";

    private final List<int[]> reports = new ArrayList<>();
    private IndicatorPanel panel;

    @AfterEach
    void tearDown() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            if (panel != null) {
                panel.destroy();
            }
        });
        SensorCentral.getInstance().setValue(0, FAN);
        SensorCentral.getInstance().setValue(0, CUT);
        SensorCentral.getInstance().setValue(0, REASON);
    }

    @Test
    void firstLiveValuesAreTheBaselineNotAChange() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SensorCentral.getInstance().setValue(0, FAN);
            panel = create();
            // the ECU connects with the fan already running
            SensorCentral.getInstance().setValue(1, FAN);
            panel.onLiveData(null);
            assertTrue(panel.isChipOn(0));
            assertEquals("Fan on", panel.getChipText(0));
            assertTrue(reports.isEmpty(), "already on when the data arrived: no change");
        });
    }

    @Test
    void changesAfterTheBaselineAreReportedOnce() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SensorCentral.getInstance().setValue(0, FAN);
            panel = create();
            panel.onLiveData(null);

            SensorCentral.getInstance().setValue(1, FAN);
            panel.onLiveData(null);
            assertEquals(1, reports.size());
            assertArrayEquals(new int[]{0}, reports.get(0), "only the fan chip changed");
            assertTrue(panel.isChipOn(0));

            panel.onLiveData(null);
            assertEquals(1, reports.size(), "same values again: nothing new");

            SensorCentral.getInstance().setValue(0, FAN);
            panel.onLiveData(null);
            assertEquals(2, reports.size(), "turning off is a change too");
            assertFalse(panel.isChipOn(0));
            assertEquals("Fan off", panel.getChipText(0));
        });
    }

    @Test
    void newTextWhileStillOnIsAChange() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SensorCentral.getInstance().setValue(1, CUT);
            SensorCentral.getInstance().setValue(0, REASON);
            panel = create();
            panel.onLiveData(null);
            assertEquals("Soft cut", panel.getChipText(1));

            SensorCentral.getInstance().setValue(1, REASON);
            panel.onLiveData(null);
            assertEquals("Hard cut", panel.getChipText(1));
            assertTrue(panel.isChipOn(1));
            assertEquals(1, reports.size());
            assertArrayEquals(new int[]{1}, reports.get(0));
        });
    }

    @Test
    void reconnectTakesANewBaseline() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SensorCentral.getInstance().setValue(0, FAN);
            panel = create();
            panel.onLiveData(null);

            panel.resetBaseline();
            SensorCentral.getInstance().setValue(1, FAN);
            panel.refresh(null);
            assertTrue(reports.isEmpty(), "a config refresh before the new data is not a change");
            panel.onLiveData(null);
            assertTrue(reports.isEmpty(), "the first data after the reconnect is the baseline");

            SensorCentral.getInstance().setValue(0, FAN);
            panel.onLiveData(null);
            assertEquals(1, reports.size(), "changes count again after it");
        });
    }

    @Test
    void chipsThatReadNoChannelTakeTheirBaselineAtOnce() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            IndicatorModel constant = new IndicatorModel("{ 1 > 0 }", "Off", "Always on", "white", "black", "green", "black");
            panel = new IndicatorPanel(Arrays.asList(constant), mock(IniFileModel.class), 0);
            panel.setChipStateListener(reports::add);
            assertTrue(panel.isChipOn(0));
            panel.refresh(null);
            assertTrue(reports.isEmpty());
        });
    }

    private IndicatorPanel create() {
        IndicatorModel fan = new IndicatorModel("{ " + FAN + " > 0 }", "Fan off", "Fan on",
            "white", "black", "green", "black");
        IndicatorModel cut = new IndicatorModel("{ " + CUT + " > 0 }", "Injection OK",
            "{ " + REASON + " ? \"Hard cut\" : \"Soft cut\" }", "white", "black", "red", "black");
        IndicatorPanel created = new IndicatorPanel(Arrays.asList(fan, cut), mock(IniFileModel.class), 0);
        created.setChipStateListener(reports::add);
        return created;
    }
}
