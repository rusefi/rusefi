package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/** The red lean card at high load while the engine runs beside a locked cell ([tag:ve_locked_share]). */
class VeLockedNeighbourPaneTest {
    private static final boolean METRIC = true;
    private static final int REAR = 0;
    private static final int FRONT = 1;
    private static final double LOAD = 90;
    /** 90 kPa, a row where a lean reading is warned of. */
    private static final int HIGH_ROW = 3;
    /** 2000 rpm. */
    private static final int FREE = 1;
    /** 3000 rpm. */
    private static final int LOCKED = 2;

    private static VeAutotuneLivePaneTest.Rig rig(IniFileModel ini) {
        return new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC), null);
    }

    /** Live tuning runs, started at light load. */
    private static VeAutotuneLivePaneTest.Rig started(IniFileModel ini) {
        VeAutotuneLivePaneTest.Rig rig = rig(ini);
        rig.frames(frame(METRIC, 2000, 50, 1.0, 1.0), 1);
        rig.pane.start.doClick();
        assertTrue(rig.pane.liveActive());
        return rig;
    }

    private static VeAutotune table(VeAutotuneLivePaneTest.Rig rig, int t) {
        return rig.pane.writer.session.tunes.get(t);
    }

    /** At full load the rear reads 25 % lean whatever its VE, the front on target; the ECU reports the VE it runs. */
    private static void leanPull(VeAutotuneLivePaneTest.Rig rig, double rpm) {
        Map<String, Double> pull = frame(METRIC, rpm, LOAD, 1.25, 1.0);
        String[] channels = {"currentVe", "ve2value"};
        for (int t = 0; t < channels.length; t++) {
            VeAutotune ecu = new VeAutotune(rig.ini, rig.ecu.ram, rig.ini.getVeAnalyzeMaps().get(t));
            pull.put(channels[t], TableRebin.lookup(ecu.ve.x, ecu.ve.y, ecu.ve.values, rpm, LOAD));
        }
        rig.frames(pull, VeAutotunePane.TEST_FRAME_SECONDS);
    }

    /** The rear's lean card after each frame of a pull, its text and its whole message; "-" while there is none. */
    private static List<String> cards(VeAutotuneLivePaneTest.Rig rig, double rpm, double seconds) {
        List<String> cards = new ArrayList<>();
        for (double t = 0; t < seconds; t += VeAutotunePane.TEST_FRAME_SECONDS) {
            leanPull(rig, rpm);
            VeStatus.Line card = rig.pane.leanWarning(REAR);
            cards.add(card == null ? "-" : card.text + " | " + card.detail);
            if (card != null) {
                assertEquals(VeStatus.Level.DANGER, card.level);
                assertEquals(card.text, rig.pane.cylinderLine(REAR).text);
            }
        }
        return cards;
    }

    /** The card shows from its first frame to the end of the pull, always as this one. */
    private static void assertOnly(String card, List<String> cards) {
        int first = 0;
        while (first < cards.size() && cards.get(first).equals("-")) {
            first++;
        }
        assertTrue(first < 10, "the card shows within a second: " + cards);
        for (String shown : cards.subList(first, cards.size())) {
            assertEquals(card, shown, cards.toString());
        }
    }

    private static String adding() {
        VeStatus.Line line = new VeStatus.Line(VeStatus.Level.DANGER, VeAutotunePane.LEAN_ADDING);
        return line.text + " | " + line.detail;
    }

    private static String noMore(String why) {
        return VeAutotunePane.LEAN_NO_MORE + " | LEAN at high load and no more fuel here (" + why + "). End the pull now.";
    }

    private static final String ON_LOCKED_CELLS = "the reading sits on locked cells";

    /**
     * [tag:ve_locked_share] 2400 rpm: the nearest cell is free, and 40 % of the reading sits on the locked cell beside
     * it. No unlocked cell learns the reading, and the card says that there is no more fuel, and why. Once the cell is
     * unlocked, fuel is added and the card says so.
     */
    @Test
    void theCardOfALeanReadingTheLockHoldsBack() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = started(ini);
            VeAutotune rear = table(rig, REAR);
            rear.setLocked(HIGH_ROW, LOCKED, true);
            assertOnly(noMore(ON_LOCKED_CELLS), cards(rig, 2400, 6));
            assertTrue(rear.leanStats.summary(HIGH_ROW, LOCKED).weight > 0, "the readings are learned by the locked cell");
            assertEquals(0, rear.leanStats.summary(HIGH_ROW, FREE).weight, 0, "the free cell learns none of them");
            assertEquals(VeAutotuneTestModel.REAR_VE, rig.rear(HIGH_ROW, FREE), 0, "and gets no fuel");

            rear.setLocked(HIGH_ROW, LOCKED, false);
            assertOnly(adding(), cards(rig, 2400, 1));
        });
    }

    /** [tag:ve_locked_share] The edge of the lock rule is the edge of the card: a quarter on the locked cell adds fuel. */
    @Test
    void theCardSaysAddingWhileAQuarterOrLessSitsOnLockedCells() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            for (double rpm : new double[]{2100, 2250}) {
                VeAutotuneLivePaneTest.Rig rig = started(ini);
                table(rig, REAR).setLocked(HIGH_ROW, LOCKED, true);
                assertOnly(adding(), cards(rig, rpm, 2));
                assertTrue(rig.rear(HIGH_ROW, FREE) > VeAutotuneTestModel.REAR_VE, "fuel is added at " + rpm);
            }
            VeAutotuneLivePaneTest.Rig rig = started(ini);
            table(rig, REAR).setLocked(HIGH_ROW, LOCKED, true);
            assertOnly(noMore(ON_LOCKED_CELLS), cards(rig, 2260, 3));
            assertEquals(VeAutotuneTestModel.REAR_VE, rig.rear(HIGH_ROW, FREE), 0);
        });
    }

    @Test
    void theCardNamesTheLockedCellWhenTheNearestCellIsLocked() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = started(ini);
            table(rig, REAR).setLocked(HIGH_ROW, LOCKED, true);
            assertOnly(noMore("the cell is locked"), cards(rig, 2600, 3));
        });
    }

    @Test
    void aLockInTheOtherTableChangesNothingOnTheCard() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig open = started(ini);
            VeAutotuneLivePaneTest.Rig other = started(ini);
            table(other, FRONT).setLocked(HIGH_ROW, LOCKED, true);
            List<String> cards = cards(open, 2400, 2);
            assertOnly(adding(), cards);
            assertEquals(cards, cards(other, 2400, 2));
            assertTrue(open.rear(HIGH_ROW, FREE) > VeAutotuneTestModel.REAR_VE, "fuel is added");
            assertEquals(open.rear(HIGH_ROW, FREE), other.rear(HIGH_ROW, FREE), 0);
        });
    }

    /** A reason that holds for the cell itself, or for the whole session, is said before the lock beside it. */
    @Test
    void theOtherReasonsStayAheadOfTheLockBesideTheCell() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = started(ini);
            // The reading stays 25 % lean: with nothing locked the cell gets fuel up to the session limit.
            List<String> cards = cards(rig, 2400, 15);
            String limit = noMore("the cell reached the limit for one session (+30 %)");
            assertTrue(cards.contains(adding()), cards.toString());
            assertEquals(limit, cards.get(cards.size() - 1));
            table(rig, REAR).setLocked(HIGH_ROW, LOCKED, true);
            assertOnly(limit, cards(rig, 2400, 1));

            VeAutotuneLivePaneTest.Rig stopped = started(ini);
            table(stopped, REAR).setLocked(HIGH_ROW, LOCKED, true);
            assertOnly(noMore(ON_LOCKED_CELLS), cards(stopped, 2400, 2));
            stopped.pane.start.doClick();
            assertFalse(stopped.pane.liveActive());
            VeStatus.Line card = stopped.pane.leanWarning(REAR);
            assertNotNull(card);
            assertEquals(noMore("live tuning stopped"), card.text + " | " + card.detail);
        });
    }
}
