package com.rusefi.ui.widgets.tune;

import com.rusefi.ui.widgets.tune.PanelArrangement.Zone;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** [tag:panel_move] The rows and columns a page's panels are moved into. */
class PanelArrangementTest {
    @Test
    void theIniArrangementIsOneRowOrColumn() {
        assertEquals("R(0,1,2)", text(PanelArrangement.initial(true, 3)));
        assertEquals("C(0,1)", text(PanelArrangement.initial(false, 2)));
    }

    @Test
    void droppingOnTheMiddleSwaps() {
        assertEquals("R(1,0)", text(PanelArrangement.move(tree("R(0,1)"), 0, 1, Zone.SWAP)));
        assertEquals("C(2,R(1,0))", text(PanelArrangement.move(tree("C(0,R(1,2))"), 0, 2, Zone.SWAP)));
    }

    @Test
    void droppingAboveAPanelInARowStacksThem() {
        assertEquals("C(0,1)", text(PanelArrangement.move(tree("R(0,1)"), 0, 1, Zone.TOP)));
        assertEquals("R(C(1,0),2)", text(PanelArrangement.move(tree("R(0,1,2)"), 0, 1, Zone.BOTTOM)));
    }

    @Test
    void droppingBesideAPanelInARowJoinsTheRow() {
        assertEquals("R(0,2,1)", text(PanelArrangement.move(tree("R(0,1,2)"), 2, 1, Zone.LEFT)));
        assertEquals("R(1,0)", text(PanelArrangement.move(tree("C(0,1)"), 0, 1, Zone.RIGHT)));
    }

    @Test
    void aNestedPanelSplitsWhereItIsDropped() {
        assertEquals("R(1,C(2,0))", text(PanelArrangement.move(tree("C(0,R(1,2))"), 0, 2, Zone.BOTTOM)));
    }

    @Test
    void dockingRunsAlongTheWholeEdgeAndTurnsTheOthers() {
        assertEquals("C(2,R(0,1))", text(PanelArrangement.dock(tree("C(0,1,2)"), 2, Zone.TOP)),
            "three stacked panels: the other two go side by side under it");
        assertEquals("C(0,R(1,2))", text(PanelArrangement.dock(tree("R(0,1,2)"), 0, Zone.TOP)));
        assertEquals("R(C(1,2),0)", text(PanelArrangement.dock(tree("R(0,1,2)"), 0, Zone.RIGHT)));
        assertEquals("C(1,0)", text(PanelArrangement.dock(tree("R(0,1)"), 0, Zone.BOTTOM)));
    }

    @Test
    void droppingOnItselfChangesNothing() {
        PanelArrangement.Node tree = tree("R(0,1)");
        assertSame(tree, PanelArrangement.move(tree, 1, 1, Zone.LEFT));
    }

    @Test
    void parseReadsWhatEncodeWrote() {
        PanelArrangement.Node tree = tree("R(C(0,3),2,C(1,4))");
        assertEquals(tree, PanelArrangement.parse(PanelArrangement.encode(tree), 5));
    }

    @Test
    void parseRejectsDamagedOrForeignText() {
        assertNull(PanelArrangement.parse(null, 2));
        assertNull(PanelArrangement.parse("", 2));
        assertNull(PanelArrangement.parse("R(0,", 2));
        assertNull(PanelArrangement.parse("R(0,0)", 2), "a panel twice");
        assertNull(PanelArrangement.parse("R(0,1)", 3), "a panel missing");
        assertNull(PanelArrangement.parse("R(0,7)", 2), "no such panel");
        assertNull(PanelArrangement.parse("R(0,1)x", 2));
        assertNull(PanelArrangement.parse("R(0,99999999)", 2));
        assertNull(PanelArrangement.parse("X(0,1)", 2));
    }

    @Test
    void parseNormalizes() {
        assertEquals("R(0,1,2)", text(PanelArrangement.parse("R(0,R(1,C(2)))", 3)));
    }

    @Test
    void theMiddleOfAPanelSwapsAndItsSidesSplit() {
        assertEquals(Zone.SWAP, PanelMover.zone(0.5, 0.5));
        assertEquals(Zone.LEFT, PanelMover.zone(0.1, 0.5));
        assertEquals(Zone.RIGHT, PanelMover.zone(0.9, 0.4));
        assertEquals(Zone.TOP, PanelMover.zone(0.5, 0.05));
        assertEquals(Zone.BOTTOM, PanelMover.zone(0.5, 0.95));
    }

    private static PanelArrangement.Node tree(String text) {
        int count = text.replaceAll("[^0-9]+", " ").trim().split(" ").length;
        PanelArrangement.Node tree = PanelArrangement.parse(text, count);
        assertNotNull(tree, text);
        return tree;
    }

    private static String text(PanelArrangement.Node tree) {
        return PanelArrangement.encode(tree);
    }
}
