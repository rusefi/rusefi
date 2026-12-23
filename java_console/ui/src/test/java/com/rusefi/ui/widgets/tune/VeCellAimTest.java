package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class VeCellAimTest {
    private static final VeCellAim.Axis RPM = VeCellAim.Axis.rpm(new Double[]{1000.0, 1500.0, 2000.0, 2500.0}, 4);
    private static final VeCellAim.Axis LOAD = VeCellAim.Axis.load(new Double[]{30.0, 40.0, 50.0}, 3, "kPa", 1);

    private static VeCellAim aim(double rpm, double load) {
        return VeCellAim.of(RPM, LOAD, rpm, load);
    }

    @Test
    public void onTheCellsOwnValuesItIsOnTheCell() {
        VeCellAim aim = aim(1500, 40);
        assertEquals(VeCellAim.State.ON_CELL, aim.state);
        assertEquals(1, aim.column());
        assertEquals(1, aim.row());
        assertEquals(0, aim.dx(), 1e-9);
        assertEquals(0, aim.dy(), 1e-9);
        assertEquals(1, aim.share, 1e-9);
        assertEquals("1500 rpm - 40 kPa", aim.caption());
        assertEquals("ON CELL", aim.stateText());
        assertEquals("0 rpm, 0 kPa", aim.offsetsText());
        assertFalse(aim.outside());
    }

    @Test
    public void shareIsTheNearestCellsInterpolationWeight() {
        VeCellAim aim = aim(1600, 38);
        assertEquals(0.2, aim.dx(), 1e-9);
        assertEquals(-0.2, aim.dy(), 1e-9);
        assertEquals(0.8 * 0.8, aim.share, 1e-9);
        assertEquals("+100 rpm, -2 kPa", aim.offsetsText());
    }

    @Test
    public void statesFollowTheThresholds() {
        assertEquals(VeCellAim.State.ON_CELL, aim(1600, 40).state);
        // Exactly three quarters is still on the cell.
        assertEquals(VeCellAim.State.ON_CELL, aim(1625, 40).state);
        assertEquals(VeCellAim.State.LEANING, aim(1650, 40).state);
        assertEquals(VeCellAim.State.LEANING, aim(1700, 40).state);
        // Half way: the higher cell is nearest, and gets exactly half.
        VeCellAim half = aim(1750, 40);
        assertEquals(2, half.column());
        assertEquals(-0.5, half.dx(), 1e-9);
        assertEquals(VeCellAim.State.LEANING, half.state);
        assertEquals(VeCellAim.State.BETWEEN, aim(1700, 44).state);
        assertEquals("BETWEEN CELLS", aim(1700, 44).stateText());
        assertEquals(VeCellAim.State.ON_CELL, VeCellAim.stateOf(VeCellAim.ON_CELL_SHARE));
        assertEquals(VeCellAim.State.LEANING, VeCellAim.stateOf(VeCellAim.LEANING_SHARE));
        assertEquals(VeCellAim.State.BETWEEN, VeCellAim.stateOf(VeCellAim.LEANING_SHARE - 1e-6));
    }

    @Test
    public void leaningNamesTheNeighbour() {
        VeCellAim higher = aim(1650, 40);
        assertEquals(1, higher.x.lean);
        assertEquals(0, higher.y.lean);
        assertEquals("TOWARD 2000 rpm", higher.stateText());
        assertEquals("+150 rpm, 0 kPa", higher.offsetsText());
        assertEquals("TOWARD 1000 rpm", aim(1350, 40).stateText());
        assertEquals("TOWARD 50 kPa", aim(1500, 43).stateText());
        assertEquals("TOWARD 30 kPa", aim(1500, 37).stateText());
        VeCellAim diagonal = aim(1600, 42);
        assertEquals(VeCellAim.State.LEANING, diagonal.state);
        assertEquals("TOWARD 2000 rpm, 50 kPa", diagonal.stateText());
        // A small offset on the other axis does not count as leaning that way.
        assertEquals("TOWARD 2000 rpm", aim(1650, 40.5).stateText());
        assertEquals(0, aim(1600, 40).x.lean);
    }

    @Test
    public void hysteresisKeepsTheStateOnABoundary() {
        VeCellAim on = aim(1625, 40);
        assertEquals(VeCellAim.State.ON_CELL, on.state);
        // Share 0.73: leaning without history, still on the cell after being on it.
        assertEquals(VeCellAim.State.LEANING, aim(1635, 40).state);
        assertEquals(VeCellAim.State.ON_CELL, VeCellAim.next(on, RPM, LOAD, 1635, 40).state);
        // Share 0.71 is past the band.
        assertEquals(VeCellAim.State.LEANING, VeCellAim.next(on, RPM, LOAD, 1645, 40).state);

        VeCellAim leaning = aim(1650, 40);
        // Share 0.76: on the cell without history, still leaning after leaning.
        assertEquals(VeCellAim.State.ON_CELL, aim(1620, 40).state);
        VeCellAim kept = VeCellAim.next(leaning, RPM, LOAD, 1620, 40);
        assertEquals(VeCellAim.State.LEANING, kept.state);
        assertEquals("TOWARD 2000 rpm", kept.stateText());
        assertEquals(VeCellAim.State.ON_CELL, VeCellAim.next(leaning, RPM, LOAD, 1605, 40).state);

        // Between and leaning at 0.5.
        VeCellAim between = aim(1700, 44);
        VeCellAim slightlyBetter = VeCellAim.next(between, RPM, LOAD, 1700, 41.5);
        assertEquals(VeCellAim.State.LEANING, aim(1700, 41.5).state);
        assertEquals(VeCellAim.State.BETWEEN, slightlyBetter.state);
    }

    @Test
    public void hysteresisKeepsTheNearestCellOnTheMidline() {
        VeCellAim left = aim(1740, 40);
        assertEquals(1, left.column());
        assertEquals(2, aim(1755, 40).column());
        VeCellAim kept = VeCellAim.next(left, RPM, LOAD, 1755, 40);
        assertEquals(1, kept.column());
        assertEquals(0.51, kept.dx(), 1e-9);
        assertEquals(2, VeCellAim.next(left, RPM, LOAD, 1770, 40).column());
        // Another table: no history.
        VeCellAim.Axis other = VeCellAim.Axis.rpm(new Double[]{1000.0, 1500.0, 2000.0, 3000.0}, 4);
        assertEquals(2, VeCellAim.next(left, other, LOAD, 1755, 40).column());
        // No point and back: no history either.
        assertEquals(2, VeCellAim.next(VeCellAim.NONE, RPM, LOAD, 1755, 40).column());
    }

    @Test
    public void descendingAxisCountsPlusAsHigherRpm() {
        VeCellAim.Axis down = VeCellAim.Axis.rpm(new Double[]{2500.0, 2000.0, 1500.0, 1000.0}, 4);
        VeCellAim aim = VeCellAim.of(down, LOAD, 1650, 40);
        assertEquals(2, aim.column());
        assertEquals(0.3, aim.dx(), 1e-9);
        assertEquals("TOWARD 2000 rpm", aim.stateText());
        assertEquals("2000", aim.neighbourText(VeCellAim.Side.RIGHT));
        assertEquals("1000", aim.neighbourText(VeCellAim.Side.LEFT));
        assertEquals("Below the table: under 1000 rpm", VeCellAim.of(down, LOAD, 500, 40).stateText());
        assertEquals("Above the table: over 2500 rpm", VeCellAim.of(down, LOAD, 3000, 40).stateText());
    }

    @Test
    public void outsideTheTableSaysSo() {
        VeCellAim below = aim(800, 40);
        assertEquals(0, below.column());
        assertEquals(0, below.dx(), 1e-9);
        assertTrue(below.outside());
        assertEquals(-1, below.x.outside);
        assertEquals("Below the table: under 1000 rpm", below.stateText());
        assertEquals("-200 rpm, 0 kPa", below.offsetsText());
        assertEquals("Above the table: over 2500 rpm", aim(3000, 40).stateText());
        assertEquals("Above the table: over 50 kPa", aim(1500, 60).stateText());
        assertEquals("Below the table: under 30 kPa", aim(1500, 20).stateText());
        assertEquals("Outside the table: under 1000 rpm, under 30 kPa", aim(800, 20).stateText());
        assertEquals("Outside the table: over 2500 rpm, over 50 kPa", aim(3000, 60).stateText());
        assertFalse(aim(2500, 50).outside());
    }

    @Test
    public void neighboursEndWithTheTable() {
        VeCellAim first = aim(1000, 30);
        assertNull(first.neighbourText(VeCellAim.Side.LEFT));
        assertNull(first.neighbourText(VeCellAim.Side.BOTTOM));
        assertEquals("1500", first.neighbourText(VeCellAim.Side.RIGHT));
        assertEquals("40", first.neighbourText(VeCellAim.Side.TOP));
        VeCellAim last = aim(2500, 50);
        assertEquals(3, last.column());
        assertEquals(2, last.row());
        assertNull(last.neighbourText(VeCellAim.Side.RIGHT));
        assertNull(last.neighbourText(VeCellAim.Side.TOP));
        assertEquals("2000", last.neighbourText(VeCellAim.Side.LEFT));
        assertEquals("40", last.neighbourText(VeCellAim.Side.BOTTOM));
        // Leaning off the edge of the table is impossible: the point clamps onto the edge cell.
        assertEquals(VeCellAim.State.ON_CELL, aim(2700, 55).state);
    }

    @Test
    public void oneRowAndOneColumn() {
        VeCellAim.Axis rpm = VeCellAim.Axis.rpm(new Double[]{1500.0}, 1);
        VeCellAim.Axis load = VeCellAim.Axis.load(new Double[]{40.0}, 1, "kPa", 1);
        VeCellAim on = VeCellAim.of(rpm, load, 1500, 40);
        assertEquals(VeCellAim.State.ON_CELL, on.state);
        assertEquals(0, on.column());
        assertEquals(0, on.row());
        for (VeCellAim.Side side : VeCellAim.Side.values()) {
            assertNull(on.neighbourText(side));
        }
        VeCellAim off = VeCellAim.of(rpm, load, 1600, 35);
        assertEquals(VeCellAim.State.ON_CELL, off.state);
        assertEquals("Outside the table: over 1500 rpm, under 40 kPa", off.stateText());
        // Bins beyond the table's size are ignored.
        VeCellAim.Axis two = VeCellAim.Axis.rpm(new Double[]{1000.0, 2000.0, 3000.0}, 2);
        assertEquals("Above the table: over 2000 rpm", VeCellAim.of(two, LOAD, 2500, 40).stateText());
    }

    @Test
    public void equalAxisValuesDoNotDivideByZero() {
        VeCellAim.Axis flat = VeCellAim.Axis.rpm(new Double[]{1000.0, 1000.0, 1000.0}, 3);
        VeCellAim aim = VeCellAim.of(flat, LOAD, 1000, 40);
        assertEquals(VeCellAim.State.ON_CELL, aim.state);
        assertEquals(0, aim.column());
        assertEquals(0, aim.dx(), 1e-9);
        assertEquals("Above the table: over 1000 rpm", VeCellAim.of(flat, LOAD, 1200, 40).stateText());
    }

    @Test
    public void aMissingLoadIsNotNamedAsAMissingEngineSpeed() {
        assertSame(VeCellAim.NO_LOAD_READING, aim(2000, Double.NaN));
        assertEquals(VeCellAim.NO_LOAD, aim(2000, Double.NaN).stateText());
        assertEquals(VeCellAim.NO_LOAD, aim(2000, Double.POSITIVE_INFINITY).stateText());
        assertFalse(aim(2000, Double.NaN).hasPoint());
        // No RPM is named first, even without a load.
        assertEquals(VeCellAim.NO_POINT, aim(Double.NaN, Double.NaN).stateText());
        // Readings, but a bin is missing.
        assertEquals(VeCellAim.NO_AXIS, VeCellAim.of(RPM, VeCellAim.Axis.load(new Double[]{30.0, null, 50.0}, 3, "kPa",
            1), 2000, 40).stateText());
        assertEquals(VeCellAim.NO_LOAD, VeCellAim.of(RPM, VeCellAim.Axis.load(new Double[]{30.0, Double.NaN, 50.0}, 3,
            "kPa", 1), 2000, Double.NaN).stateText(), "a missing reading is named before a broken load axis");
        assertEquals(VeCellAim.NO_AXIS, VeCellAim.of(VeCellAim.Axis.rpm(null, 4), LOAD, 1000, 40).stateText());
        // The box says it in words too.
        VeCellTarget.Target target = new VeCellTarget.Target("", aim(2000, Double.NaN), "", null, "", null);
        assertEquals(VeCellAim.NO_LOAD, target.text());
    }

    @Test
    public void noPointIsNone() {
        assertSame(VeCellAim.NONE, aim(Double.NaN, 40));
        assertSame(VeCellAim.NO_LOAD_READING, aim(1500, Double.NaN));
        assertSame(VeCellAim.NONE, aim(Double.POSITIVE_INFINITY, 40));
        assertSame(VeCellAim.BAD_AXIS, VeCellAim.of(VeCellAim.Axis.rpm(new Double[]{1000.0, null}, 2), LOAD, 1000, 40));
        assertSame(VeCellAim.BAD_AXIS, VeCellAim.of(VeCellAim.Axis.rpm(null, 4), LOAD, 1000, 40));
        VeCellAim none = VeCellAim.NONE;
        assertFalse(none.hasPoint());
        assertEquals(-1, none.row());
        assertEquals(-1, none.column());
        assertEquals(VeCellAim.NO_POINT, none.stateText());
        assertEquals("", none.caption());
        assertEquals("", none.offsetsText());
        assertNull(none.neighbourText(VeCellAim.Side.LEFT));
        assertFalse(none.outside());
    }

    @Test
    public void loadUnitsAndDecimals() {
        VeCellAim.Axis psi = VeCellAim.Axis.load(new Double[]{5.0, 7.5, 10.0}, 3, "psi", 0.145);
        VeCellAim aim = VeCellAim.of(RPM, psi, 1500, 7.25);
        assertEquals("1500 rpm - 7.5 psi", aim.caption());
        assertEquals("0 rpm, -0.25 psi", aim.offsetsText());
        VeCellAim.Axis bare = VeCellAim.Axis.load(new Double[]{30.0, 40.0}, 2, "", 1);
        assertEquals("1500 rpm - 40", VeCellAim.of(RPM, bare, 1500, 40).caption());
    }

    @Test
    public void theWiderBandsAreTheRawOnesAtTheirDefaults() {
        VeCellAim plain = null;
        VeCellAim banded = null;
        for (int i = 0; i < 400; i++) {
            double rpm = 1400 + 300 * Math.sin(i * 0.37);
            double load = 38 + 6 * Math.sin(i * 0.23);
            plain = VeCellAim.next(plain, RPM, LOAD, rpm, load);
            banded = VeCellAim.next(banded, RPM, LOAD, rpm, load, VeCellAim.HYSTERESIS, 0);
            assertEquals(plain, banded, "at " + i);
            assertNull(plain.wander);
        }
        // A wider band keeps the cell and a named neighbour longer, and names a new one later.
        VeCellAim left = aim(1740, 40);
        assertEquals(1, VeCellAim.next(left, RPM, LOAD, 1790, 40, 0.2, 0).column());
        assertEquals(2, VeCellAim.next(left, RPM, LOAD, 1790, 40).column());
        VeCellAim toward = aim(1650, 42);
        assertEquals("TOWARD 2000 rpm, 50 kPa", toward.stateText());
        assertEquals("TOWARD 2000 rpm, 50 kPa", VeCellAim.next(toward, RPM, LOAD, 1650, 41.2, 0.03, 0.1)
            .stateText());
        assertEquals("TOWARD 2000 rpm", VeCellAim.next(toward, RPM, LOAD, 1650, 41.2).stateText());
        VeCellAim named = aim(1650, 40);
        assertEquals("TOWARD 2000 rpm", VeCellAim.next(named, RPM, LOAD, 1650, 41.6, 0.03, 0.1).stateText());
        assertEquals("TOWARD 2000 rpm, 50 kPa", VeCellAim.next(named, RPM, LOAD, 1650, 41.6).stateText());
    }

    @Test
    public void sameInputSameAim() {
        assertEquals(aim(1620, 41), aim(1620, 41));
        assertEquals(aim(1620, 41).hashCode(), aim(1620, 41).hashCode());
        assertFalse(aim(1620, 41).equals(aim(1621, 41)));
        assertTrue(VeCellAim.LEAN_OFFSET > 0.13 && VeCellAim.LEAN_OFFSET < 0.14);
    }
}
