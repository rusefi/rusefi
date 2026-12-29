package com.rusefi.ui.widgets.tune;

import com.rusefi.ui.widgets.tune.VeCellNeed.Look;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** [tag:ve_joint_table] What one cell says for both cylinders: every pair of looks, without a table. */
class VeJointNeedTest {
    private static final double NONE = Double.NaN;

    private static String said(VeJointNeed need, String... names) {
        String letters = VeJointNeed.letters(names[0], names[1])[need.work];
        return need.look + (letters.isEmpty() ? "" : " " + letters)
            + (need.look == Look.STILL_OFF ? " in the colour of " + names[need.further] : "");
    }

    /** What the pair says, and the same with the tables in the other order, but for the order of the letters. */
    private static void says(String expected, Look rear, double rearError, Look front, double frontError) {
        assertEquals(expected, said(VeJointNeed.of(rear, rearError, front, frontError), "Rear", "Front"), rear + " and " + front);
        assertEquals(expected.replace("R F", "F R"),
            said(VeJointNeed.of(front, frontError, rear, rearError), "Front", "Rear"), front + " and " + rear);
    }

    @Test
    void everyPairOfLooks() {
        says("DONE", Look.DONE, 1, Look.DONE, -1);
        says("STILL_OFF F in the colour of Front", Look.DONE, 1, Look.STILL_OFF, 4);
        says("RIDE_MORE F", Look.DONE, 1, Look.RIDE_MORE, NONE);
        says("RIDE_MORE F", Look.DONE, 1, Look.NO_DATA, NONE);
        says("CANNOT", Look.DONE, 1, Look.CANNOT, NONE);
        says("CANNOT", Look.DONE, 1, Look.CANNOT, 12);

        says("STILL_OFF R F in the colour of Rear", Look.STILL_OFF, -6, Look.STILL_OFF, 4);
        says("STILL_OFF R F in the colour of Rear", Look.STILL_OFF, 4, Look.RIDE_MORE, 1);
        says("STILL_OFF R F in the colour of Rear", Look.STILL_OFF, 4, Look.NO_DATA, NONE);
        says("STILL_OFF R in the colour of Rear", Look.STILL_OFF, 4, Look.CANNOT, 30);

        says("RIDE_MORE R F", Look.RIDE_MORE, NONE, Look.RIDE_MORE, NONE);
        says("RIDE_MORE R F", Look.RIDE_MORE, NONE, Look.NO_DATA, NONE);
        says("RIDE_MORE R", Look.RIDE_MORE, NONE, Look.CANNOT, NONE);

        says("NO_DATA", Look.NO_DATA, NONE, Look.NO_DATA, NONE);
        says("CANNOT", Look.CANNOT, NONE, Look.CANNOT, 7);
    }

    /** No data yet beside a cell that cannot be tuned: work only where that one has a number, so the engine runs there. */
    @Test
    void noDataBesideACellThatCannotBeTuned() {
        says("NO_DATA", Look.NO_DATA, NONE, Look.CANNOT, NONE);
        says("RIDE_MORE R", Look.NO_DATA, NONE, Look.CANNOT, 5);
    }

    /** The colour is that of the cylinder further off, whichever way, and the first one's where both are as far. */
    @Test
    void theColourIsOfTheOneFurtherOff() {
        assertEquals(1, VeJointNeed.of(Look.STILL_OFF, 3, Look.STILL_OFF, -3.1).further);
        assertEquals(0, VeJointNeed.of(Look.STILL_OFF, -3.1, Look.STILL_OFF, 3).further);
        assertEquals(0, VeJointNeed.of(Look.STILL_OFF, 3, Look.STILL_OFF, -3).further);
        // The one still off gives the colour also where the other one's number is larger.
        assertEquals(1, VeJointNeed.of(Look.CANNOT, 20, Look.STILL_OFF, 4).further);
    }

    /** One shared object each, so that a refresh compares with == and makes none. */
    @Test
    void theSameAnswerIsTheSameObject() {
        for (Look a : Look.values()) {
            for (Look b : Look.values()) {
                for (double[] errors : new double[][]{{NONE, NONE}, {4, -8}, {-8, 4}}) {
                    assertSame(VeJointNeed.of(a, errors[0], b, errors[1]), VeJointNeed.of(a, errors[0], b, errors[1]));
                }
            }
        }
        // Which one is further off matters to a cell in that colour only.
        assertSame(VeJointNeed.of(Look.RIDE_MORE, 1, Look.RIDE_MORE, 2),
            VeJointNeed.of(Look.RIDE_MORE, 2, Look.RIDE_MORE, 1));
    }

    /** Each cell once, whichever cylinder says what. */
    @Test
    void everyCellIsCountedOnce() {
        VeJointNeed.Counts counts = new VeJointNeed.Counts(1, 3);
        Look[][] looks = {{Look.DONE, Look.DONE, Look.NO_DATA}, {Look.DONE, Look.STILL_OFF, Look.CANNOT}};
        for (int table = 0; table < 2; table++) {
            for (int col = 0; col < 3; col++) {
                counts.add(table, 0, col, looks[table][col], table == 1 && col == 2 ? 3 : NONE);
            }
        }
        assertArrayEquals(new int[]{1, 1, 1, 0, 0}, counts.looks, "both done, one still off, one to ride more");
    }

    @Test
    void theLettersAreTheNamesFirst() {
        assertArrayEquals(new String[]{"", "R", "F", "R F"}, VeJointNeed.letters("Rear", "Front"));
        assertArrayEquals(new String[]{"", "B", "V", "B V"}, VeJointNeed.letters("bank 1", " VE 2"));
        assertTrue(VeJointNeed.tellApart("Rear", "Front"));
        assertFalse(VeJointNeed.tellApart("VE table 1", "ve table 2"), "the same letter names neither");
        assertFalse(VeJointNeed.tellApart("", "Front"));
    }

    @Test
    void theWordsForAScreenReader() {
        assertEquals("Both done", words(Look.DONE, Look.DONE));
        assertEquals("Rear needs work, still off", words(Look.STILL_OFF, Look.DONE));
        assertEquals("Front needs work, ride more", words(Look.CANNOT, Look.RIDE_MORE));
        assertEquals("Rear and Front need work, ride more", words(Look.NO_DATA, Look.RIDE_MORE));
        assertEquals("Rear and Front need work, still off", words(Look.RIDE_MORE, Look.STILL_OFF));
        assertEquals("No data yet", words(Look.NO_DATA, Look.NO_DATA));
        assertEquals("Cannot be tuned now", words(Look.DONE, Look.CANNOT));
    }

    private static String words(Look rear, Look front) {
        return VeJointNeed.of(rear, 4, front, 4).words("Rear", "Front");
    }

    /** The cylinder the cell box shows in a cell it just came to: the first with work left, else the first. */
    @Test
    void theBoxShowsTheFirstWithWorkLeft() {
        assertEquals(0, box(Look.STILL_OFF, Look.STILL_OFF, -1));
        assertEquals(1, box(Look.DONE, Look.NO_DATA, -1));
        assertEquals(1, box(Look.CANNOT, Look.RIDE_MORE, -1));
        assertEquals(0, box(Look.DONE, Look.DONE, -1));
        assertEquals(0, box(Look.NO_DATA, Look.NO_DATA, -1));
        assertEquals(0, box(Look.DONE, Look.CANNOT, -1));
        assertEquals(0, box(Look.CANNOT, Look.DONE, -1));
    }

    /** In the same cell it stays with its cylinder while that one needs work, and else while the other needs none. */
    @Test
    void theBoxStaysUntilItsCylinderIsDone() {
        for (Look other : Look.values()) {
            for (Look own : Look.values()) {
                boolean left = (own == Look.DONE || own == Look.CANNOT) && (other == Look.STILL_OFF
                    || other == Look.RIDE_MORE || own == Look.DONE && other == Look.NO_DATA);
                assertEquals(left ? 1 : 0, box(own, other, 0), own + " shown, " + other);
                assertEquals(left ? 0 : 1, box(other, own, 1), other + ", " + own + " shown");
            }
        }
    }

    /** A cylinder that learns nothing whatever is held is passed over, so that the box of the other one names it. */
    @Test
    void theBoxPassesOverACylinderThatCannotLearn() {
        for (int shown = -1; shown < 2; shown++) {
            for (Look rear : Look.values()) {
                for (Look front : Look.values()) {
                    String cell = rear + ", " + front + ", " + shown + " shown";
                    assertEquals(0, VeJointNeed.of(rear, NONE, front, NONE).box(shown, 2), "Front waits: " + cell);
                    assertEquals(1, VeJointNeed.of(rear, NONE, front, NONE).box(shown, 1), "Rear waits: " + cell);
                    // Both wait: the one without work says so for the one with work, else it stays.
                    int work = VeJointNeed.of(rear, NONE, front, NONE).work;
                    assertEquals(work == 1 ? 1 : work == 2 ? 0 : Math.max(0, shown),
                        VeJointNeed.of(rear, NONE, front, NONE).box(shown, 3), "both wait: " + cell);
                }
            }
        }
    }

    /**
     * While what one cylinder needs comes and goes with noisy data, whichever way, and the other one's stays, the box
     * changes over once at most, whatever it showed: it does not run back and forth.
     */
    @Test
    void theBoxChangesOverOnceWhileOneCylinderComesAndGoes() {
        for (Look steady : Look.values()) {
            for (Look one : Look.values()) {
                for (Look another : Look.values()) {
                    for (int idle = 0; idle < 4; idle++) {
                        for (int from = -1; from < 2; from++) {
                            for (int moving = 0; moving < 2; moving++) {
                                int box = from;
                                int changes = 0;
                                for (int i = 0; i < 10; i++) {
                                    Look look = i % 2 == 0 ? one : another;
                                    int before = box;
                                    box = VeJointNeed.of(moving == 0 ? look : steady, NONE, moving == 0 ? steady : look,
                                        NONE).box(before, idle);
                                    changes += before >= 0 && before != box ? 1 : 0;
                                }
                                assertTrue(changes <= 1, changes + " times: " + one + " and " + another + " beside "
                                    + steady + ", " + idle + " waits, from " + from + ", table " + moving);
                            }
                        }
                    }
                }
            }
        }
    }

    private static int box(Look rear, Look front, int shown) {
        return VeJointNeed.of(rear, NONE, front, NONE).box(shown, 0);
    }
}
