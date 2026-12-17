package com.rusefi.ui;

import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.widgets.GaugeDisplayKind;
import org.junit.jupiter.api.Test;

import java.awt.geom.Rectangle2D;

import static org.junit.jupiter.api.Assertions.*;

class GaugeTemplatesTest {
    private static final Rectangle2D.Double SIZE = new Rectangle2D.Double(0.4, 0.2, 0.3, 0.12);

    @Test
    void savesTheLookAndSizeButNotThePosition() {
        Node config = new Node();
        GaugeTemplates templates = new GaugeTemplates(config);
        templates.save(" AFR bar ", afrBar(), SIZE);

        assertEquals(1, templates.list().size());
        GaugeTemplates.Template template = templates.find("AFR bar");
        assertNotNull(template);
        assertEquals("AFR bar", template.getName(), "Trimmed");
        assertEquals("AFRGauge", template.getGaugeName());
        assertEquals(GaugeDisplayKind.HORIZONTAL_BAR, template.getDisplayKind());
        assertEquals(0.3, template.getWidth(), 1e-9);
        assertEquals(0.12, template.getHeight(), 1e-9);
        Node stored = config.getChild(GaugeTemplates.NODE).getChild("template_0");
        assertNull(stored.getProperty(GaugeLayout.X, null), "Where the gauge was is not part of its look");
        assertNull(stored.getProperty(GaugeLayout.Y, null));
        assertFalse(config.getConfig().containsKey("free_0"), "Templates stay out of the layout");
    }

    @Test
    void savingUnderAnExistingNameReplacesIt() {
        GaugeTemplates templates = new GaugeTemplates(new Node());
        templates.save("AFR bar", afrBar(), SIZE);
        Node round = afrBar();
        round.setProperty("display", "round");
        templates.save("afr BAR", round, SIZE);

        assertEquals(1, templates.list().size(), "Names are matched ignoring case");
        assertEquals(GaugeDisplayKind.ROUND, templates.find("AFR bar").getDisplayKind());
        assertEquals("afr BAR", templates.list().get(0).getName(), "The new spelling is kept");
    }

    @Test
    void theSameChannelGetsTheWholeLook() {
        GaugeTemplates templates = new GaugeTemplates(new Node());
        templates.save("AFR bar", afrBar(), SIZE);
        Node slot = new Node();
        templates.find("AFR bar").applyTo(slot, "AFRGauge");

        assertEquals("AFRGauge", slot.getProperty("gauge"));
        assertEquals("hbar", slot.getProperty("display"));
        assertEquals("10", slot.getProperty("min"));
        assertEquals("20", slot.getProperty("max"));
        assertEquals("16", slot.getProperty("danger"));
        assertEquals("1", slot.getProperty("decimals"));
        assertEquals("AFRGauge", slot.getChild("top").getProperty("sensor"));
        assertNull(slot.getProperty(GaugeTemplates.NAME, null), "The name stays with the template");
        assertNull(slot.getProperty(GaugeLayout.WIDTH, null), "The area places the gauge");
    }

    @Test
    void anotherChannelGetsTheLookButNotTheScale() {
        GaugeTemplates templates = new GaugeTemplates(new Node());
        templates.save("AFR bar", afrBar(), SIZE);
        Node slot = new Node();
        templates.find("AFR bar").applyTo(slot, "RPMGauge");

        assertEquals("RPMGauge", slot.getProperty("gauge"));
        assertEquals("hbar", slot.getProperty("display"), "Same style");
        assertEquals("1", slot.getProperty("decimals"), "Same decimals");
        assertNull(slot.getProperty("min", null), "An AFR scale makes no sense for RPM");
        assertNull(slot.getProperty("max", null));
        assertNull(slot.getProperty("danger", null));
        Node graph = slot.getChild("top");
        assertEquals("5", graph.getProperty("period"), "The graph's time span is part of the look");
        assertNull(graph.getProperty("sensor", null), "The graph follows the new channel");
        assertNull(graph.getProperty("lower", null));
        assertNull(graph.getProperty("upper", null));
    }

    @Test
    void renameAndDelete() {
        Node config = new Node();
        GaugeTemplates templates = new GaugeTemplates(config);
        templates.save("A", afrBar(), SIZE);
        templates.save("B", afrBar(), SIZE);
        templates.save("C", afrBar(), SIZE);

        assertFalse(templates.rename(templates.find("A"), "b"), "Another template has that name");
        assertTrue(templates.rename(templates.find("A"), "a"), "A new spelling of its own name is fine");
        assertTrue(templates.rename(templates.find("a"), " First "));
        assertEquals("First", templates.list().get(0).getName());

        templates.delete(templates.find("B"));
        assertEquals(2, templates.list().size());
        assertEquals("First", templates.list().get(0).getName());
        assertEquals("C", templates.list().get(1).getName(), "Later templates move up");
        assertFalse(config.getChild(GaugeTemplates.NODE).getConfig().containsKey("template_2"));
    }

    @Test
    void roomForALimitedNumberOfTemplates() {
        GaugeTemplates templates = new GaugeTemplates(new Node());
        for (int i = 0; i < GaugeTemplates.MAX_TEMPLATES; i++) {
            assertTrue(templates.canSave("T" + i));
            templates.save("T" + i, afrBar(), SIZE);
        }
        assertFalse(templates.canSave("One more"));
        assertTrue(templates.canSave("T3"), "Replacing needs no room");
    }

    @Test
    void namesMustBeGivenAndShort() {
        assertNotNull(GaugeTemplates.checkName(null));
        assertNotNull(GaugeTemplates.checkName("   "));
        assertNotNull(GaugeTemplates.checkName("x".repeat(GaugeTemplates.MAX_NAME + 1)));
        assertNull(GaugeTemplates.checkName("AFR bar"));
    }

    private static Node afrBar() {
        Node gauge = new Node();
        gauge.setProperty("gauge", "AFRGauge");
        gauge.setProperty("display", "hbar");
        gauge.setProperty("min", "10");
        gauge.setProperty("max", "20");
        gauge.setProperty("danger", "16");
        gauge.setProperty("decimals", "1");
        GaugeLayout.setBounds(gauge, new Rectangle2D.Double(0.1, 0.2, 0.3, 0.12));
        Node graph = gauge.getChild("top");
        graph.setProperty("sensor", "AFRGauge");
        graph.setProperty("period", "5");
        graph.setProperty("lower", "10");
        graph.setProperty("upper", "20");
        return gauge;
    }
}
