package com.rusefi.ui.console;

import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.ViewSettings;
import org.junit.jupiter.api.Test;

import java.awt.*;

import static org.junit.jupiter.api.Assertions.*;

/** View > Reset layout: every strip shown again, docked at the top, menu on the left, places forgotten. */
class ViewMenuResetLayoutTest {
    @Test
    void resetLayoutRestoresTheDefaultWindow() {
        UIContext context = new UIContext();
        Node view = new Node();
        Node strip = new Node();
        context.viewSettings.bind(view);
        context.indicatorStripSettings.bind(strip);
        ViewSettings settings = context.viewSettings;
        settings.setEdge(ViewSettings.Strip.INDICATORS, ViewSettings.Edge.LEFT);
        settings.setWidth(ViewSettings.Strip.INDICATORS, 400);
        settings.setEdge(ViewSettings.Strip.TUNING_GAUGES, ViewSettings.Edge.FLOATING);
        settings.setWindowBounds(ViewSettings.Strip.TUNING_GAUGES, new Rectangle(10, 10, 300, 300));
        settings.setShown(ViewSettings.Part.TUNING_GAUGES, false);
        settings.setMenuSide(ViewSettings.Edge.RIGHT);
        settings.setMenuSide(ViewSettings.Menu.GAUGES, ViewSettings.Edge.RIGHT);
        context.indicatorStripSettings.setStripVisible(false);

        MainFrame.resetViewLayout(context);

        for (ViewSettings.Strip s : ViewSettings.Strip.values()) {
            assertEquals(ViewSettings.Edge.TOP, settings.getEdge(s));
            assertNull(settings.getWindowBounds(s));
        }
        for (ViewSettings.Menu menu : ViewSettings.Menu.values()) {
            assertEquals(ViewSettings.Edge.LEFT, settings.getMenuSide(menu));
        }
        assertTrue(settings.isShown(ViewSettings.Part.TUNING_GAUGES));
        assertTrue(context.indicatorStripSettings.isStripVisible());
        assertTrue(view.getConfig().isEmpty(), "nothing but defaults, so nothing stored");
    }
}
