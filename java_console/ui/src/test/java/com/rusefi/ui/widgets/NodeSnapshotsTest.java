package com.rusefi.ui.widgets;

import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Undo steps copy settings nodes whole and put them back in place. */
class NodeSnapshotsTest {
    @Test
    void aCopyIsDeepAndIndependent() {
        Node source = new Node();
        source.setProperty("x", "1");
        source.getChild("top").setProperty("period", "200");
        Node copy = NodeSnapshots.copy(source);
        source.getChild("top").setProperty("period", "50");
        assertEquals("200", copy.getChild("top").getProperty("period", null));
        assertFalse(NodeSnapshots.same(source, copy));
    }

    @Test
    void restoreKeepsTheNodeItsParentHolds() {
        Node parent = new Node();
        Node slot = parent.getChild("element_0");
        slot.setProperty("gauge", "RPMGauge");
        Node snapshot = NodeSnapshots.copy(slot);
        slot.setProperty("gauge", "CLTGauge");
        slot.setProperty("display", "bar");

        NodeSnapshots.restore(slot, snapshot);
        assertSame(slot, parent.getChild("element_0"));
        assertEquals("RPMGauge", slot.getProperty("gauge", null));
        assertNull(slot.getProperty("display", null));
    }

    @Test
    void emptyChildNodesDoNotCountAsAChange() {
        Node a = new Node();
        a.setProperty("x", "1");
        Node b = NodeSnapshots.copy(a);
        b.getChild("gauge_3");
        assertTrue(NodeSnapshots.same(a, b));
        assertTrue(NodeSnapshots.same(b, a));
        b.getChild("gauge_3").setProperty("weight", "2");
        assertFalse(NodeSnapshots.same(a, b));
        assertFalse(NodeSnapshots.same(b, a));
    }
}
