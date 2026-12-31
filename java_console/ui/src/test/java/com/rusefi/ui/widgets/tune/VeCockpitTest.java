package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;

import static org.junit.jupiter.api.Assertions.*;

/** Checks that live values use the table's units and that cockpit resizing leaves room for the grid. */
class VeCockpitTest {
    private static void sized(JComponent c, int width, int height) {
        c.setSize(width, height);
        for (int i = 0; i < 3; i++) {
            layoutAll(c);
        }
    }

    private static void layoutAll(Component c) {
        c.doLayout();
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) {
                layoutAll(child);
            }
        }
    }

    @Test
    void columnGrowthRespectsAvailableTableRoom() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCockpit cockpit = new VeCockpit(new VeStatusStrip());
            cockpit.setWide(true);
            cockpit.setRoom(VeCockpit.widest(4));
            cockpit.growFor(2400, 1500, width -> width <= VeCockpit.widest(2));
            assertEquals(1.2, cockpit.grown(), .001);
            assertEquals(VeCockpit.widest(2), cockpit.columnWidth());
            cockpit.growFor(2400, 1500, width -> false);
            assertEquals(1, cockpit.grown(), .001);
            cockpit.growFor(2400, 0, width -> true);
            assertEquals(1, cockpit.grown(), .001);
        });
    }

    @Test
    void theLiveNumbersShowTheLoadInTheTablesUnitAndADashWithoutData() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCockpit cockpit = new VeCockpit(new VeStatusStrip());
            cockpit.showLive(Double.NaN, Double.NaN, "kPa", 1);
            assertEquals(VeCockpit.NO_VALUE, cockpit.rpm.value.getText());
            assertEquals(VeCockpit.NO_VALUE, cockpit.load.value.getText());
            cockpit.showLive(2480, 61.3, "kPa", 1);
            assertEquals("2480", cockpit.rpm.value.getText());
            assertEquals("61.3", cockpit.load.value.getText());
            assertEquals("kPa", cockpit.load.unit.getText());
            assertEquals("", cockpit.countsForUnitTest(), "no counts without data");
            cockpit.showCounts(new int[]{3, 4, 5}, 6);
            assertEquals("Done\u00a03 · Still\u00a0off\u00a04 · Ride\u00a0more\u00a05 · No\u00a0data\u00a0yet\u00a06",
                cockpit.countsForUnitTest());
            assertEquals(VeMessageArea.tooltipHtml(VeCockpit.COUNTS_TIP), cockpit.counts.getToolTipText(),
                "the tooltip explains the counts");
            assertEquals(cockpit.countsForUnitTest(), cockpit.counts.text());
        });
    }

    @Test
    void theLiveNumbersKeepFiveDigitsOfRpmWhole() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCockpit cockpit = new VeCockpit(new VeStatusStrip());
            cockpit.showLive(10500, 101.3, "kPa", 1);
            for (boolean wide : new boolean[]{true, false}) {
                cockpit.setWide(wide);
                cockpit.setSize(cockpit.getPreferredSize().width + 400, cockpit.getPreferredSize().height + 200);
                sized(cockpit, cockpit.getWidth(), cockpit.getHeight());
                JLabel value = cockpit.rpm.value;
                assertEquals("10500", value.getText());
                assertTrue(value.getWidth() >= value.getPreferredSize().width, value.getWidth() + " < "
                    + value.getPreferredSize().width);
            }
        });
    }

    @Test
    void theAfrIsTheLargestNumberAndTheCellValueStaysBelowIt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCockpit cockpit = new VeCockpit(new VeStatusStrip());
            cockpit.cylinders.setRows(java.util.Arrays.asList("Rear", "Front"));
            for (boolean wide : new boolean[]{true, false}) {
                cockpit.setWide(wide);
                VeStatusStrip.Row row = cockpit.cylinders.rows.get(0);
                float afr = row.measured.getFont().getSize2D();
                assertTrue(afr > cockpit.rpm.value.getFont().getSize2D(), "AFR above RPM");
                assertTrue(afr > row.text.getFont().getSize2D(), "AFR above the sentence");
            }
        });
    }

    @Test
    void theCountsNeverEndOrStartALineWithTheirSeparator() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCockpit cockpit = new VeCockpit(new VeStatusStrip());
            cockpit.showCounts(new int[]{12, 2, 121}, 249);
            VeMessageArea counts = cockpit.counts;
            FontMetrics metrics = counts.getFontMetrics(counts.getFont());
            int whole = metrics.stringWidth(counts.text());
            for (int width = whole / 4; width <= whole + 10; width += 3) {
                for (String line : counts.wrapped(metrics, width)) {
                    assertFalse(line.startsWith(VeCockpit.SEPARATOR) || line.endsWith(VeCockpit.SEPARATOR),
                        width + ": '" + line + "'");
                    assertFalse(line.matches(".*(Done|Changing|Collecting|No|data|yet)$"), "a count keeps its number: " + line);
                }
            }
            assertEquals(1, counts.wrapped(metrics, whole).size());
        });
    }
}
