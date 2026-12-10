package com.rusefi.ui;

import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import com.opensr5.ini.RawIniFile;
import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The Gauges tab shows the Tuning tab's settings menu; a page picked there opens in a settings window. */
class GaugesPanelSettingsMenuTest {
    private static IniFileModel menuIni() throws Exception {
        String text = "[Constants]\npage = 1\n[Menu]\nmenu = \"Setup\"\n"
            + "subMenu = first, \"First\"\nsubMenu = second, \"Second\"\n";
        RawIniFile lines = IniFileReaderUtil.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        IniFileMetaInfo metaInfo = new IniFileMetaInfo() {
            @Override
            public int getnPages() { return 1; }
            @Override
            public int getOchBlockSize() { return 0; }
            @Override
            public String getSignature() { return "test"; }
            @Override
            public String getPageReadCommand(int pageIndex) { return "r"; }
            @Override
            public int getPageSize(int pageIndex) { return 100; }
        };
        try {
            return IniFileReaderUtil.readIniFile(lines, "test", metaInfo);
        } catch (IniParsingException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void menuSitsLeftOfTheGaugesAndOpensPagesThroughTheOpener() throws Exception {
        UIContext context = new UIContext();
        context.iniFileState.setIniFileModelForTest(menuIni());
        Node config = new Node();
        config.setProperty("gauges_rows", 1);
        config.setProperty("gauges_cols", 1);
        GaugesPanel[] holder = new GaugesPanel[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = new GaugesPanel(context, config));
        try {
            SwingUtilities.invokeAndWait(() -> {
                GaugesPanel panel = holder[0];
                context.viewSettings.setMenuPinned(ViewSettings.Menu.GAUGES, true);
                JSplitPane split = panel.getMenuSplitForTests();
                assertSame(panel.getAutoHideMenuForTests().getComponent(),
                    ((BorderLayout) panel.getDockAreaForTests().getLayout()).getLayoutComponent(BorderLayout.CENTER),
                    "between the strips' bars");
                assertSame(panel.getAutoHideMenuForTests().getComponent(), split.getParent(), "pinned: the split pane is shown");
                assertSame(panel.getSettingsMenuForTests().getContentPane(), split.getLeftComponent());
                assertEquals(GaugesPanel.MENU_WIDTH, split.getDividerLocation());
                assertEquals(0.0, split.getResizeWeight(), "a wider window grows the gauges");

                // before the console sets an opener, picking a page does nothing
                panel.getSettingsMenuForTests().selectSubMenu("first");

                List<String> opened = new ArrayList<>();
                panel.setSettingsPageOpener((page, field) -> opened.add(page + "/" + field));
                panel.getSettingsMenuForTests().selectSubMenu("second");
                panel.getSettingsMenuForTests().selectSubMenu("second");
                assertEquals(Arrays.asList("second/null", "second/null"), opened,
                    "picking the open page again opens it again, as after its window was closed");
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> holder[0].destroy());
        }
    }

    @Test
    void menuHasItsOwnSideAndKeepsItsWidth() throws Exception {
        UIContext context = new UIContext();
        Node preferences = new Node();
        context.viewSettings.bind(preferences);
        Node config = new Node();
        config.setProperty("gauges_rows", 1);
        config.setProperty("gauges_cols", 1);
        GaugesPanel[] holder = new GaugesPanel[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = new GaugesPanel(context, config));
        try {
            SwingUtilities.invokeAndWait(() -> {
                GaugesPanel panel = holder[0];
                context.viewSettings.setMenuPinned(ViewSettings.Menu.GAUGES, true);
                JSplitPane split = panel.getMenuSplitForTests();
                JComponent menu = panel.getSettingsMenuForTests().getContentPane();
                split.setSize(1000, 600);
                split.doLayout();
                // as if the user dragged the divider
                split.setDividerLocation(300);

                context.viewSettings.setMenuSide(ViewSettings.Menu.GAUGES, ViewSettings.Edge.RIGHT);
                assertSame(menu, split.getRightComponent());
                assertEquals(1000 - split.getDividerSize() - 300, split.getDividerLocation(), "as wide as before");
                assertEquals(ViewSettings.Edge.LEFT, context.viewSettings.getMenuSide(ViewSettings.Menu.TUNING),
                    "the Tuning menu keeps its own side");
                assertEquals(ViewSettings.Edge.RIGHT,
                    new ViewSettings(preferences).getMenuSide(ViewSettings.Menu.GAUGES), "remembered");

                // the Tuning menu moving does not move this one
                context.viewSettings.setMenuSide(ViewSettings.Menu.TUNING, ViewSettings.Edge.RIGHT);
                context.viewSettings.setMenuSide(ViewSettings.Menu.TUNING, ViewSettings.Edge.LEFT);
                assertSame(menu, split.getRightComponent());

                // its grip drags it back to the left; the top is not offered
                StripDragLayer ui = panel.getDragLayerForTests();
                ui.getLayer().setSize(1200, 800);
                ui.startMenuDrag(new Point(1100, 300));
                ui.drop(new Point(600, 20));
                assertSame(menu, split.getRightComponent(), "a drop at the top leaves it");
                ui.startMenuDrag(new Point(1100, 300));
                ui.drop(new Point(10, 400));
                assertSame(menu, split.getLeftComponent());
                assertEquals(300, split.getDividerLocation());

                context.viewSettings.setMenuSide(ViewSettings.Menu.GAUGES, ViewSettings.Edge.RIGHT);
                context.viewSettings.resetLayout();
                assertFalse(context.viewSettings.isMenuPinned(ViewSettings.Menu.GAUGES), "Reset layout unpins it");
                assertSame(menu.getParent(), panel.getAutoHideMenuForTests().getFlyoutForTests(),
                    "and hides it at the left edge");
                assertEquals(ViewSettings.Edge.LEFT, context.viewSettings.getMenuSide(ViewSettings.Menu.GAUGES));
                assertTrue(preferences.getConfig().isEmpty());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> holder[0].destroy());
        }
    }

    @Test
    void hiddenByDefaultTheRailSlidesItOutAndThePinKeepsIt() throws Exception {
        UIContext context = new UIContext();
        Node preferences = new Node();
        context.viewSettings.bind(preferences);
        context.iniFileState.setIniFileModelForTest(menuIni());
        Node config = new Node();
        config.setProperty("gauges_rows", 1);
        config.setProperty("gauges_cols", 1);
        GaugesPanel[] holder = new GaugesPanel[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = new GaugesPanel(context, config));
        try {
            SwingUtilities.invokeAndWait(() -> {
                GaugesPanel panel = holder[0];
                AutoHideMenu auto = panel.getAutoHideMenuForTests();
                JComponent host = auto.getComponent();
                JComponent menu = panel.getSettingsMenuForTests().getContentPane();
                JComponent flyout = auto.getFlyoutForTests();
                JButton rail = auto.getRailForTests();
                host.setSize(1000, 600);
                host.doLayout();
                host.getComponent(host.getComponentCount() - 1).doLayout();

                assertFalse(context.viewSettings.isMenuPinned(ViewSettings.Menu.GAUGES), "unpinned by default");
                assertSame(flyout, menu.getParent());
                assertFalse(flyout.isVisible(), "hidden");
                assertTrue(rail.isShowing() || rail.getParent() != null, "the rail waits at the edge");
                assertEquals(0, rail.getX(), "on the left");
                assertEquals(AutoHideMenu.RAIL_WIDTH, rail.getWidth());

                // the mouse resting on the rail slides it out over the gauges, which do not move
                Rectangle gaugesBefore = rail.getParent().getComponent(1).getBounds();
                auto.railEntered(0);
                assertFalse(auto.isOpen(), "not on a quick pass");
                assertTrue(auto.isHoverPendingForTests());
                auto.open();
                assertTrue(auto.isOpen());
                host.doLayout();
                assertTrue(flyout.isVisible());
                assertEquals(new Rectangle(AutoHideMenu.RAIL_WIDTH, 0, GaugesPanel.MENU_WIDTH, 600), flyout.getBounds());
                assertEquals(gaugesBefore, rail.getParent().getComponent(1).getBounds(), "the gauges stay put");

                // the mouse away from it a moment hides it; over it, it stays
                auto.pointerAt(new Point(100, 100), 1_000_000);
                auto.pointerAt(new Point(700, 100), 1_000_100);
                assertTrue(auto.isOpen(), "not yet");
                auto.pointerAt(new Point(700, 100), 1_000_000 + AutoHideMenu.HIDE_DELAY_MS + 1);
                assertFalse(auto.isOpen());

                // picking a page hides it, as the page opens in its own window
                List<String> opened = new ArrayList<>();
                panel.setSettingsPageOpener((page, field) -> opened.add(page));
                rail.doClick();
                assertTrue(auto.isOpen(), "a click on the rail opens it too");
                panel.getSettingsMenuForTests().selectSubMenu("first");
                assertEquals(Arrays.asList("first"), opened);
                assertFalse(auto.isOpen());

                // the pin keeps it beside the gauges; the rail goes
                rail.doClick();
                auto.getPinButton().doClick();
                assertTrue(context.viewSettings.isMenuPinned(ViewSettings.Menu.GAUGES));
                assertTrue(new ViewSettings(preferences).isMenuPinned(ViewSettings.Menu.GAUGES), "remembered");
                assertFalse(auto.isOpen());
                assertSame(panel.getMenuSplitForTests(), menu.getParent());
                assertNull(rail.getParent().getParent(), "the rail is not in the tab");
                assertEquals(AutoHideMenu.UNPIN_TOOLTIP, auto.getPinButton().getToolTipText());

                // unpinned on the right, the rail and the slide-out are on the right
                auto.getPinButton().doClick();
                context.viewSettings.setMenuSide(ViewSettings.Menu.GAUGES, ViewSettings.Edge.RIGHT);
                host.doLayout();
                rail.getParent().doLayout();
                assertEquals(1000 - AutoHideMenu.RAIL_WIDTH, rail.getX());
                rail.doClick();
                host.doLayout();
                assertEquals(1000 - AutoHideMenu.RAIL_WIDTH - GaugesPanel.MENU_WIDTH, flyout.getX());
                assertSame(flyout, menu.getParent());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> holder[0].destroy());
        }
    }

    @Test
    void theTuningMenuIsAlwaysPinned() {
        ViewSettings view = new ViewSettings(new Node());
        assertTrue(view.isMenuPinned(ViewSettings.Menu.TUNING));
        assertFalse(view.isMenuPinned(ViewSettings.Menu.GAUGES));
        assertThrows(IllegalArgumentException.class, () -> view.setMenuPinned(ViewSettings.Menu.TUNING, false));
    }

    @Test
    void whatKeepsTheSlidOutMenuOutAndWhatHidesIt() throws Exception {
        UIContext context = new UIContext();
        context.viewSettings.bind(new Node());
        context.iniFileState.setIniFileModelForTest(menuIni());
        Node config = new Node();
        config.setProperty("gauges_rows", 1);
        config.setProperty("gauges_cols", 1);
        GaugesPanel[] holder = new GaugesPanel[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = new GaugesPanel(context, config));
        try {
            SwingUtilities.invokeAndWait(() -> {
                GaugesPanel panel = holder[0];
                AutoHideMenu auto = panel.getAutoHideMenuForTests();
                JComponent host = auto.getComponent();
                host.setSize(1000, 600);
                host.doLayout();
                Point away = new Point(800, 300);
                Point onMenu = new Point(100, 300);

                // a drag passing over the rail with a button held does not open it
                auto.railEntered(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                assertFalse(auto.isHoverPendingForTests());

                // typing in its search field keeps it out
                JTextField search = findTextField(panel.getSettingsMenuForTests().getContentPane());
                auto.setFocusOwnerForTests(() -> search);
                auto.open();
                host.doLayout();
                auto.pointerAt(onMenu, 0);
                auto.pointerAt(away, AutoHideMenu.HIDE_DELAY_MS * 3);
                assertTrue(auto.isOpen(), "the search field has the keyboard");
                auto.setFocusOwnerForTests(() -> null);
                auto.pointerAt(away, AutoHideMenu.HIDE_DELAY_MS * 3 + 50);
                auto.pointerAt(away, AutoHideMenu.HIDE_DELAY_MS * 5);
                assertFalse(auto.isOpen(), "then the mouse away hides it");

                // dragging its grip keeps it out, even past the window
                boolean[] dragging = {true};
                auto.setKeepOpen(() -> dragging[0]);
                auto.open();
                host.doLayout();
                auto.pointerAt(null, 0);
                auto.pointerAt(null, AutoHideMenu.HIDE_DELAY_MS * 3);
                auto.mousePressedAt(away);
                assertTrue(auto.isOpen(), "while its grip is dragged");
                dragging[0] = false;

                // a click on it stays; a click elsewhere hides it
                auto.mousePressedAt(onMenu);
                assertTrue(auto.isOpen());
                auto.mousePressedAt(away);
                assertFalse(auto.isOpen());

                // Esc hides it, and only while it is out
                Action hide = host.getActionMap().get(AutoHideMenu.HIDE_ACTION);
                assertFalse(hide.isEnabled(), "Esc goes elsewhere while it is hidden");
                auto.open();
                assertTrue(hide.isEnabled());
                hide.actionPerformed(null);
                assertFalse(auto.isOpen());
            });
        } finally {
            SwingUtilities.invokeAndWait(() -> holder[0].destroy());
        }
    }

    private static JTextField findTextField(Container container) {
        for (Component child : container.getComponents()) {
            if (child instanceof JTextField) {
                return (JTextField) child;
            }
            if (child instanceof Container) {
                JTextField found = findTextField((Container) child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
