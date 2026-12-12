package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * View > Tuning Gauges (on by default) shows or hides the Tuning tab's row of text gauges, and is remembered;
 * the View menu's Position items dock it and the indicator strip at the top or bottom.
 */
class TuningGaugeStripViewTest {
    @Test
    void viewMenuSettingHidesTheGaugeRow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            Node preferences = new Node();
            context.viewSettings.bind(preferences);
            TuningPane tuning = new TuningPane(context, new Node());
            try {
                tuning.getContent();
                JComponent row = tuning.getGaugeStripContentForTests();
                assertNotNull(row);
                assertTrue(context.viewSettings.isShown(ViewSettings.Part.TUNING_GAUGES), "shown by default");
                assertTrue(row.isVisible());

                context.viewSettings.setShown(ViewSettings.Part.TUNING_GAUGES, false);
                assertFalse(row.isVisible());
                assertFalse(new ViewSettings(preferences).isShown(ViewSettings.Part.TUNING_GAUGES), "remembered");

                context.viewSettings.setShown(ViewSettings.Part.TUNING_GAUGES, true);
                assertTrue(row.isVisible());
                assertTrue(preferences.getConfig().isEmpty(), "the default is not stored");
            } finally {
                tuning.destroy();
            }
        });
    }

    @Test
    void stripsDockAtTheBottomWithTheIndicatorsOutside() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.viewSettings.bind(new Node());
            TuningPane tuning = new TuningPane(context, new Node());
            try {
                tuning.getContent();
                JComponent indicators = tuning.getIndicatorStripForTests().getContent();
                JComponent gauges = tuning.getGaugeStripContentForTests();
                JComponent north = tuning.getNorthPanelForTests();
                List<Component> top = Arrays.asList(north.getComponents());
                assertEquals(top.size() - 2, top.indexOf(indicators), "indicators right under the toolbar");
                assertEquals(top.size() - 1, top.indexOf(gauges));
                assertEquals(0, tuning.getSouthBarForTests().getComponentCount());

                context.viewSettings.setEdge(ViewSettings.Strip.TUNING_GAUGES, ViewSettings.Edge.BOTTOM);
                assertSame(tuning.getSouthBarForTests(), gauges.getParent());
                assertSame(north, indicators.getParent());

                context.viewSettings.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.BOTTOM);
                // [tag:strip_edge_order] at the bottom the indicators come last
                assertEquals(Arrays.asList(gauges, indicators),
                    Arrays.asList(tuning.getSouthBarForTests().getComponents()));
                assertEquals(1, north.getComponentCount(), "only the toolbar is left at the top");

                context.viewSettings.setShown(ViewSettings.Part.TUNING_GAUGES, false);
                assertFalse(gauges.isVisible());
                // no INI here, so the indicator strip has no chips and hides itself: the bar follows it
                assertEquals(indicators.isVisible(), tuning.getSouthBarForTests().hasShownStrip());

                context.viewSettings.resetLayout();
                assertSame(north, gauges.getParent());
                assertSame(north, indicators.getParent());
                assertTrue(gauges.isVisible());
                assertEquals(0, tuning.getSouthBarForTests().getComponentCount());
                assertEquals(0, tuning.getSouthBarForTests().getPreferredSize().height, "an empty bottom bar takes no room");
            } finally {
                tuning.destroy();
            }
        });
    }

    @Test
    void stripsDockAtTheSidesAsColumns() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            UIContext context = new UIContext();
            context.viewSettings.bind(new Node());
            TuningPane tuning = new TuningPane(context, new Node());
            try {
                tuning.getContent();
                JComponent indicators = tuning.getIndicatorStripForTests().getContent();
                JComponent gauges = tuning.getGaugeStripContentForTests();
                // the strip's own layouts: cards share a row's width, or stack in a column
                assertEquals("RowLayout", gauges.getLayout().getClass().getSimpleName(), "a row at the top");

                context.viewSettings.setEdge(ViewSettings.Strip.TUNING_GAUGES, ViewSettings.Edge.LEFT);
                SideStripHolderAccess left = new SideStripHolderAccess(tuning.getWestBarForTests(), 0);
                assertSame(gauges, left.holder.getStrip());
                assertEquals("ColumnLayout", gauges.getLayout().getClass().getSimpleName(), "a column at a side");
                assertEquals(180, left.holder.getPreferredSize().width);
                assertEquals(0, tuning.getEastBarForTests().getComponentCount());

                context.viewSettings.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.LEFT);
                // [tag:strip_edge_order] the indicators on the outside: leftmost
                assertSame(indicators, new SideStripHolderAccess(tuning.getWestBarForTests(), 0).holder.getStrip());
                assertSame(gauges, new SideStripHolderAccess(tuning.getWestBarForTests(), 1).holder.getStrip());

                context.viewSettings.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.RIGHT);
                context.viewSettings.setEdge(ViewSettings.Strip.TUNING_GAUGES, ViewSettings.Edge.RIGHT);
                // ... and rightmost on the right
                assertSame(gauges, new SideStripHolderAccess(tuning.getEastBarForTests(), 0).holder.getStrip());
                assertSame(indicators, new SideStripHolderAccess(tuning.getEastBarForTests(), 1).holder.getStrip());
                assertEquals(0, tuning.getWestBarForTests().getComponentCount());

                context.viewSettings.setShown(ViewSettings.Part.TUNING_GAUGES, false);
                assertEquals(0, new SideStripHolderAccess(tuning.getEastBarForTests(), 0).holder.getPreferredSize().width,
                    "a hidden strip leaves no empty column");

                context.viewSettings.resetLayout();
                assertSame(tuning.getNorthPanelForTests(), gauges.getParent());
                assertEquals("RowLayout", gauges.getLayout().getClass().getSimpleName(), "a row again");
                assertEquals(0, tuning.getEastBarForTests().getComponentCount());
            } finally {
                tuning.destroy();
            }
        });
    }

    private static final class SideStripHolderAccess {
        final com.rusefi.ui.widgets.SideStripHolder holder;

        SideStripHolderAccess(JComponent bar, int index) {
            holder = (com.rusefi.ui.widgets.SideStripHolder) bar.getComponent(index);
        }
    }
}
