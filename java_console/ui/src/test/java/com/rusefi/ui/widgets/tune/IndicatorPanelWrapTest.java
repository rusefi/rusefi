package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IndicatorModel;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.SensorCentral;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class IndicatorPanelWrapTest {
    private static final int NARROW = 400;

    /** The Tuning strip stacks the chips in a BoxLayout; narrowing it must not cut chips off. */
    @Test
    void narrowStripWrapsEveryChipIntoView() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<IndicatorModel> indicators = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                indicators.add(new IndicatorModel("{ channel" + i + " }",
                    "Indicator " + i + " off", "Indicator " + i + " on", "white", "black", "red", "black"));
            }
            IndicatorPanel indicatorPanel = new IndicatorPanel(indicators, mock(IniFileModel.class), 0);
            JPanel strip = indicatorPanel.getPanel();
            JPanel parent = new JPanel();
            parent.setLayout(new BoxLayout(parent, BoxLayout.Y_AXIS));
            parent.add(strip);
            try {
                layOut(parent, strip, 10000);

                // the parent reserves the height the strip had at its old width
                layOut(parent, strip, NARROW);
                assertFalse(allChipsVisible(strip), "the first pass still has the wide strip's single row");

                // what the resize listener does once the strip has its new width
                indicatorPanel.fitRowsToWidth();
                // in a shown window that revalidate() invalidates the parent and its BoxLayout cache too
                parent.invalidate();
                layOut(parent, strip, NARROW);
                assertTrue(allChipsVisible(strip), "every chip lies inside the strip after wrapping");
            } finally {
                indicatorPanel.destroy();
            }
        });
    }

    /** An INI indicator with an empty off label (isTuningNow) leaves no blank pill in the strip. */
    @Test
    void blankChipIsHiddenUntilItHasText() throws Exception {
        String channel = "indicatorPanelWrapTestTuning";
        SwingUtilities.invokeAndWait(() -> {
            List<IndicatorModel> indicators = new ArrayList<>();
            indicators.add(new IndicatorModel("{ a }", "A off", "A on", "white", "black", "red", "black"));
            indicators.add(new IndicatorModel("{ " + channel + " }", "", "Tuning Detected", "white", "black", "green", "black"));
            indicators.add(new IndicatorModel("{ b }", "B off", "B on", "white", "black", "red", "black"));
            IndicatorPanel indicatorPanel = new IndicatorPanel(indicators, mock(IniFileModel.class), 0);
            JPanel strip = indicatorPanel.getPanel();
            try {
                SensorCentral.getInstance().setValue(0, channel);
                indicatorPanel.refresh(null);
                Component blank = strip.getComponent(1);
                assertTrue(blank.isVisible(), "shown as before unless the owner asks");

                indicatorPanel.setHideBlankChips(true);
                assertFalse(blank.isVisible(), "nothing to say while off");
                strip.setSize(10000, 100);
                strip.doLayout();
                Component a = strip.getComponent(0);
                Component b = strip.getComponent(2);
                assertEquals(a.getX() + a.getWidth() + 6, b.getX(), "its neighbours close the gap");

                SensorCentral.getInstance().setValue(1, channel);
                indicatorPanel.refresh(null);
                assertTrue(blank.isVisible(), "back once it has text");
                assertEquals("Tuning Detected", ((JLabel) blank).getText());
            } finally {
                indicatorPanel.destroy();
            }
        });
    }

    /** On the cell grid a chip is as wide as what it says now, so it grows only when its text does. */
    @Test
    void gridChipGrowsByWholeCellsWhenItsTextDoes() throws Exception {
        String channel = "indicatorPanelWrapTestFuelCut";
        SwingUtilities.invokeAndWait(() -> {
            List<IndicatorModel> indicators = new ArrayList<>();
            indicators.add(new IndicatorModel("{ a }", "A off", "A on", "white", "black", "red", "black"));
            indicators.add(new IndicatorModel("{ " + channel + " }", "Injection OK",
                "Fuel cut: max injector duty, limp mode", "white", "black", "yellow", "black"));
            indicators.add(new IndicatorModel("{ b }", "B off", "B on", "white", "black", "red", "black"));
            IndicatorPanel indicatorPanel = new IndicatorPanel(indicators, mock(IniFileModel.class), 0);
            indicatorPanel.useCellGrid();
            JPanel strip = indicatorPanel.getPanel();
            ChipGridLayout grid = (ChipGridLayout) strip.getLayout();
            int cell = grid.getCellWidth();
            Component a = strip.getComponent(0);
            Component chip = strip.getComponent(1);
            Component b = strip.getComponent(2);
            try {
                SensorCentral.getInstance().setValue(0, channel);
                indicatorPanel.refresh(null);
                strip.setSize(cell * 10, 100);
                strip.doLayout();
                assertEquals(a.getWidth(), chip.getWidth(), 1, "one cell while it says OK, no room kept for a fault");
                assertEquals(chip.getX() + chip.getWidth() + IndicatorPanel.CHIP_HGAP, b.getX(), 1);

                SensorCentral.getInstance().setValue(1, channel);
                indicatorPanel.refresh(null);
                strip.doLayout();
                assertTrue(chip.getWidth() > a.getWidth() * 2, "whole extra cells for the fuel cut reason");
                assertEquals(chip.getX() + chip.getWidth() + IndicatorPanel.CHIP_HGAP, b.getX(), 1,
                    "the next chip moves to the following cell");
                double cells = (b.getX() - a.getX()) / (double) (a.getWidth() + IndicatorPanel.CHIP_HGAP);
                assertEquals(Math.round(cells), cells, 0.05, "still on the grid: " + cells + " cells along");

                // a side strip narrower than the text: full width, more lines, nothing cut off
                strip.setSize(cell, 300);
                strip.doLayout();
                assertEquals(cell, chip.getWidth());
                assertTrue(chip.getHeight() > a.getHeight(), "the long reason wraps onto another line");
                assertEquals(chip.getY() + chip.getHeight() + IndicatorPanel.CHIP_VGAP, b.getY());
            } finally {
                indicatorPanel.destroy();
            }
        });
    }

    /**
     * The firmware blinks a cut reason: fuelCutReasonBlinker is the reason for 0.3 s, then 0 for 0.3 s
     * (status_loop.cpp). The chip's text blinks with it, but the chips after it stay where they are.
     */
    @Test
    void blinkingCutReasonDoesNotShiftTheChipsAfterIt() throws Exception {
        String channel = "indicatorPanelWrapTestBlinker";
        long[] now = {0};
        SwingUtilities.invokeAndWait(() -> {
            List<IndicatorModel> indicators = new ArrayList<>();
            indicators.add(new IndicatorModel("{ " + channel + " }", "Injection OK",
                "Fuel cut: the most injector duty allowed is reached", "white", "black", "yellow", "black"));
            for (int i = 0; i < 12; i++) {
                indicators.add(new IndicatorModel("{ c" + i + " }", "Chip " + i, "Chip " + i + " on",
                    "white", "black", "red", "black"));
            }
            IndicatorPanel indicatorPanel = new IndicatorPanel(indicators, mock(IniFileModel.class), 0);
            indicatorPanel.useCellGrid();
            JPanel strip = indicatorPanel.getPanel();
            ChipGridLayout grid = (ChipGridLayout) strip.getLayout();
            grid.setClockForTests(() -> now[0]);
            Component chip = strip.getComponent(0);
            Component next = strip.getComponent(1);
            Component last = strip.getComponent(12);
            try {
                strip.setSize(grid.getCellWidth() * 6, 200);
                SensorCentral.getInstance().setValue(0, channel);
                indicatorPanel.refresh(null);
                strip.doLayout();
                int nextAlone = next.getX();

                // 3 s of a fuel cut, polled every 50 ms
                Point nextDuringCut = null;
                Point lastDuringCut = null;
                for (long ms = 0; ms <= 3000; ms += 50) {
                    now[0] = ms * 1_000_000;
                    boolean shown = (ms / 300) % 2 == 0;
                    SensorCentral.getInstance().setValue(shown ? 1 : 0, channel);
                    indicatorPanel.refresh(null);
                    strip.doLayout();
                    assertEquals(shown ? "Fuel cut: the most injector duty allowed is reached" : "Injection OK", ((JLabel) chip).getText(),
                        "the text blinks as the firmware sends it");
                    if (nextDuringCut == null) {
                        nextDuringCut = next.getLocation();
                        lastDuringCut = last.getLocation();
                    }
                    assertEquals(nextDuringCut, next.getLocation(), "at " + ms + " ms");
                    assertEquals(lastDuringCut, last.getLocation(), "at " + ms + " ms");
                }
                assertTrue(nextDuringCut.x > nextAlone, "room kept for the reason");

                // the cut ends: the room goes once it has not been needed for the hold time
                SensorCentral.getInstance().setValue(0, channel);
                now[0] = 3_100_000_000L;
                indicatorPanel.refresh(null);
                strip.doLayout();
                assertEquals(nextDuringCut, next.getLocation(), "still held right after the cut");
                now[0] = 3_000_000_000L + ChipGridLayout.HOLD_NANOS + 1;
                strip.doLayout();
                assertEquals(nextAlone, next.getX(), "back to one cell");
            } finally {
                indicatorPanel.destroy();
            }
        });
    }

    /** One layout pass as BorderLayout.NORTH gives it: the full width and the preferred height. */
    private static void layOut(JPanel parent, JPanel strip, int width) {
        // validate() needs a native peer, so lay the undisplayed panels out directly
        parent.setSize(width, parent.getPreferredSize().height);
        parent.doLayout();
        strip.doLayout();
    }

    private static boolean allChipsVisible(JPanel strip) {
        for (Component chip : strip.getComponents()) {
            Rectangle bounds = chip.getBounds();
            if (bounds.x + bounds.width > strip.getWidth() || bounds.y + bounds.height > strip.getHeight()) {
                return false;
            }
        }
        return true;
    }
}
