package com.rusefi.ui;

import com.opensr5.ini.FrontPageModel;
import com.opensr5.ini.IndicatorModel;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.IniFileModelMocks;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.rusefi.ui.widgets.tune.CustomIndicator;
import com.rusefi.ui.widgets.tune.IndicatorStrip;
import com.rusefi.ui.widgets.tune.IndicatorStripSettings;

import javax.swing.*;
import javax.swing.event.MenuEvent;
import javax.swing.event.MenuListener;
import java.awt.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class GaugesPanelIndicatorStripTest {
    private static final String CHANNEL = "gaugesStripFanChannel";

    @Test
    void indicatorsSitUnderTheCommandBarAndPollOnlyWhileActive() throws Exception {
        IniFileModel ini = IniFileModelMocks.empty();
        FrontPageModel frontPage = new FrontPageModel();
        frontPage.getIndicators().add(new IndicatorModel("{ " + CHANNEL + " }",
            "Fan off", "Fan on", "white", "black", "green", "black"));
        when(ini.getFrontPage()).thenReturn(frontPage);
        UIContext context = new UIContext();
        context.iniFileState.setIniFileModelForTest(ini);
        Node config = new Node();
        config.setProperty("gauges_rows", 1);
        config.setProperty("gauges_cols", 1);

        GaugesPanel[] holder = new GaugesPanel[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = new GaugesPanel(context, config));
        GaugesPanel panel = holder[0];
        try {
            SwingUtilities.invokeAndWait(() -> {
                JComponent strip = panel.getIndicatorStrip().getContent();
                assertTrue(strip.isVisible());
                Container toolbar = strip.getParent();
                JComponent content = panel.getDockAreaForTests();
                assertSame(toolbar, ((BorderLayout) content.getLayout()).getLayoutComponent(BorderLayout.NORTH),
                    "the strip is part of the toolbar above the gauges");
                assertSame(strip, toolbar.getComponent(toolbar.getComponentCount() - 1),
                    "below the command bar");

                // View > Indicators position > Bottom moves it under the gauges, and back
                context.viewSettings.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.BOTTOM);
                assertSame(panel.getSouthBarForTests(), strip.getParent());
                assertSame(panel.getSouthBarForTests(),
                    ((BorderLayout) content.getLayout()).getLayoutComponent(BorderLayout.SOUTH));
                assertTrue(panel.getSouthBarForTests().hasShownStrip());
                context.viewSettings.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.LEFT);
                assertEquals(0, panel.getSouthBarForTests().getComponentCount());
                assertSame(panel.getWestBarForTests(),
                    ((BorderLayout) content.getLayout()).getLayoutComponent(BorderLayout.WEST));
                assertSame(strip, ((com.rusefi.ui.widgets.SideStripHolder) panel.getWestBarForTests().getComponent(0))
                    .getStrip(), "beside the gauges, in a column");
                context.viewSettings.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.RIGHT);
                assertEquals(0, panel.getWestBarForTests().getComponentCount());
                assertEquals(1, panel.getEastBarForTests().getComponentCount());
                context.viewSettings.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.TOP);
                assertEquals(0, panel.getEastBarForTests().getComponentCount());
                assertSame(toolbar, strip.getParent());
                assertSame(strip, toolbar.getComponent(toolbar.getComponentCount() - 1));
                assertEquals(0, panel.getSouthBarForTests().getPreferredSize().height);

                // Edit dashboard > Indicators is the strip's right-click menu, filled when opened
                JMenu indicators = null;
                for (Component item : panel.getEditMenu().getComponents()) {
                    if (item instanceof JMenu && GaugesPanel.INDICATORS.equals(((JMenu) item).getText())) {
                        indicators = (JMenu) item;
                    }
                }
                assertNotNull(indicators);
                for (MenuListener listener : indicators.getMenuListeners()) {
                    listener.menuSelected(new MenuEvent(indicators));
                }
                assertTrue(indicators.getItemCount() > 0);
                // the strip's own menu: the filter first, then a separator, then adding indicators
                assertEquals(IndicatorStrip.ONLY_ACTIVE_AND_RECENT, indicators.getItem(0).getText());
                assertEquals(IndicatorStrip.NEW_INDICATOR, indicators.getItem(2).getText());
            });

            assertFalse(hasDemand());
            SwingUtilities.invokeAndWait(() -> panel.setActive(true));
            assertTrue(hasDemand());
            SwingUtilities.invokeAndWait(() -> panel.setActive(false));
            assertFalse(hasDemand());
            SwingUtilities.invokeAndWait(() -> panel.setActive(true));
        } finally {
            SwingUtilities.invokeAndWait(panel::destroy);
        }
        assertFalse(hasDemand(), "destroy releases the indicator channels");
    }

    /** While View > Indicators is off, Edit dashboard > Indicators explains how to turn them on. */
    @Test
    void hiddenStripLeavesAnItemThatPointsToTheViewMenu() throws Exception {
        UIContext context = new UIContext();
        context.iniFileState.setIniFileModelForTest(IniFileModelMocks.empty());
        context.indicatorStripSettings.setStripVisible(false);
        Node config = new Node();
        config.setProperty("gauges_rows", 1);
        config.setProperty("gauges_cols", 1);
        GaugesPanel[] holder = new GaugesPanel[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = new GaugesPanel(context, config));
        GaugesPanel panel = holder[0];
        try {
            SwingUtilities.invokeAndWait(() -> {
                JPopupMenu edit = panel.getEditMenu();
                JMenu indicators = null;
                for (Component item : edit.getComponents()) {
                    if (item instanceof JMenu && GaugesPanel.INDICATORS.equals(((JMenu) item).getText())) {
                        indicators = (JMenu) item;
                    }
                }
                assertNotNull(indicators);
                JMenuItem hiddenItem = panel.getIndicatorsHiddenItemForTests();
                assertFalse(indicators.isVisible());
                assertTrue(hiddenItem.isVisible());
                assertEquals(GaugesPanel.INDICATORS, hiddenItem.getText());
                assertTrue(GaugesPanel.INDICATORS_HIDDEN.contains("View > Indicators"));

                context.indicatorStripSettings.setStripVisible(true);
                for (javax.swing.event.PopupMenuListener listener : edit.getPopupMenuListeners()) {
                    listener.popupMenuWillBecomeVisible(new javax.swing.event.PopupMenuEvent(edit));
                }
                assertTrue(indicators.isVisible());
                assertFalse(hiddenItem.isVisible());
            });
        } finally {
            SwingUtilities.invokeAndWait(panel::destroy);
        }
    }

    /** Save layout… / Load layout… carry the indicator strip; a file without one leaves it alone. */
    @Test
    void layoutFilesCarryTheIndicatorStrip(@TempDir Path directory) throws Exception {
        UIContext context = new UIContext();
        context.iniFileState.setIniFileModelForTest(IniFileModelMocks.empty());
        Node config = new Node();
        config.setProperty("gauges_rows", 1);
        config.setProperty("gauges_cols", 1);
        IndicatorStripSettings strip = context.indicatorStripSettings;
        CustomIndicator hot = new CustomIndicator("hot1", "coolant > 100", "CLT normal", "CLT hot",
            CustomIndicator.Tone.NEUTRAL, CustomIndicator.Tone.RED);

        GaugesPanel[] holder = new GaugesPanel[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = new GaugesPanel(context, config));
        GaugesPanel panel = holder[0];
        try {
            Path withStrip = directory.resolve("with-strip.gauges");
            Path older = directory.resolve("older.gauges");
            SwingUtilities.invokeAndWait(() -> {
                try {
                    GaugeLayout.save(older, config);
                    strip.putCustomIndicator(hot);
                    strip.setHidden("a", true);
                    panel.saveLayout(withStrip);
                    assertTrue(new String(Files.readAllBytes(withStrip)).contains("indicators.custom_0.expression"));

                    strip.removeCustomIndicator("hot1");
                    strip.showAll();
                    panel.loadLayout(withStrip);
                    assertEquals(Collections.singletonList(hot), strip.getCustomIndicators());
                    assertEquals(Collections.singleton("a"), strip.getHidden());
                    assertFalse(config.getConfig().containsKey(IndicatorStripSettings.NODE),
                        "the strip is not stored with the gauges");

                    panel.loadLayout(older);
                    assertEquals(Collections.singletonList(hot), strip.getCustomIndicators(), "an older file keeps the strip");
                } catch (java.io.IOException e) {
                    throw new AssertionError(e);
                }
            });
        } finally {
            SwingUtilities.invokeAndWait(panel::destroy);
        }
    }

    private static boolean hasDemand() {
        return SensorCentral.getInstance().getOutputChannelDemand().getChannels()
            .contains(CHANNEL.toLowerCase());
    }
}
