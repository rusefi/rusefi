package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/** [tag:ve_cell_need] Which of the five looks of the To do view a cell has, for every status and state. */
class VeCellNeedTest {
    private static final boolean METRIC = true;
    /** 50 kPa, 2000 rpm: a light-load cell. */
    private static final int ROW = 1;
    private static final int COL = 1;
    /** 90 kPa: a row where lean readings are warned of. */
    private static final int WARNING_ROW = 3;
    private static final VeLimits BAND_TWO = VeOldLimits.LIMITS.withDoneWithin(2);
    private static final VeLimits BAND_FIVE = VeOldLimits.LIMITS.withDoneWithin(5);

    private static VeAutotune rear(ConfigurationImage image) {
        try {
            IniFileModel ini = VeAutotuneTestModel.ini();
            return new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0));
        } catch (IniParsingException e) {
            throw new AssertionError(e);
        }
    }

    /** One table whose every cell is the proposal given; asking it for one is an error unless a test hands it out. */
    private static class One implements VeTableCells.Source {
        final VeAutotune tune;
        VeLimits limits;
        boolean live;
        boolean notChosen;
        RuntimeException failure;

        One(VeLimits limits) {
            this(limits, VeAutotuneTestModel.image(METRIC));
        }

        One(VeLimits limits, ConfigurationImage image) {
            tune = rear(image);
            limit(limits);
        }

        void limit(VeLimits limits) {
            this.limits = limits;
            tune.setLimits(limits);
        }

        @Override
        public int count() {
            return 1;
        }

        @Override
        public VeAutotune tune(int table) {
            return tune;
        }

        @Override
        public VeCellProposal proposal(int table, int row, int col) {
            throw new AssertionError("the classifier asks for no proposal");
        }

        @Override
        public double sinceStart(int table, int row, int col) {
            return live ? 0 : Double.NaN;
        }

        @Override
        public boolean live() {
            return live;
        }

        @Override
        public VeLimits limits() {
            return limits;
        }

        @Override
        public long stamp() {
            return 0;
        }

        @Override
        public boolean notChosen(int table) {
            if (failure != null) {
                throw failure;
            }
            return notChosen;
        }

        VeCellNeed need(int row, VeCellProposal cell) {
            return VeCellNeed.of(this, 0, row, COL, cell);
        }

        VeCellNeed need(VeCellProposal cell) {
            return need(ROW, cell);
        }

        /** The look of a cell of the table as it is, with its own proposal. */
        VeCellNeed real(int row, int col) {
            return VeCellNeed.of(this, 0, row, col, tune.proposal(row, col));
        }
    }

    private static final double WEIGHT = VeAutotune.FULL_WEIGHT;
    private static final double LITTLE = VeAutotune.MIN_WEIGHT / 2;

    private static VeCellProposal cell(VeCellProposal.Status status, double weight, double need, double newVe) {
        return new VeCellProposal(status, 1 + need / 100, 0.01, weight, weight * 0.04, 0, need, 50, 0, 50, false,
            newVe, need, false);
    }

    private static VeCellProposal cell(VeCellProposal.Status status, double need) {
        return cell(status, WEIGHT, need, 50);
    }

    private static void assertLook(VeCellNeed.Look look, VeCellNeed.Why why, VeCellNeed need, String what) {
        assertEquals(look, need.look, what);
        assertEquals(why, need.why, what);
    }

    private static void assertLook(VeCellNeed.Look look, VeCellNeed need, String what) {
        assertLook(look, null, need, what);
    }

    /** The table of the looks: {@code off} a number outside the band, {@code left} a step still to go. */
    private static VeCellNeed.Look expected(VeCellProposal.Status status, boolean live, boolean notChosen, boolean off,
                                            boolean left) {
        switch (status) {
            case WITHIN_DEADBAND:
                return VeCellNeed.Look.DONE;
            case LOCKED:
                return VeCellNeed.Look.CANNOT;
            case NO_DATA:
                return live && notChosen ? VeCellNeed.Look.CANNOT : VeCellNeed.Look.NO_DATA;
            case SESSION_LIMIT:
                if (live && (notChosen || !left)) {
                    return VeCellNeed.Look.CANNOT;
                }
                return off ? VeCellNeed.Look.STILL_OFF : VeCellNeed.Look.RIDE_MORE;
            case LOW_DATA:
            case UPDATED:
            case LIMITED:
            case REVERSION_HELD:
                if (live && notChosen) {
                    return VeCellNeed.Look.CANNOT;
                }
                return off ? VeCellNeed.Look.STILL_OFF : VeCellNeed.Look.RIDE_MORE;
            default:
                throw new AssertionError("a status without a look: " + status);
        }
    }

    private static void checkEveryStatus() {
        for (VeCellProposal.Status status : VeCellProposal.Status.values()) {
            for (boolean live : new boolean[]{false, true}) {
                for (boolean notChosen : new boolean[]{false, true}) {
                    for (double need : new double[]{4, -4, 1, Double.NaN}) {
                        for (boolean left : new boolean[]{false, true}) {
                            One one = new One(BAND_TWO);
                            one.live = live;
                            one.notChosen = notChosen;
                            String what = status + " live " + live + " not chosen " + notChosen + " needs " + need
                                + " step left " + left;
                            VeCellNeed found = one.need(cell(status, WEIGHT, need, left ? 51 : 50));
                            VeCellNeed.Look look = expected(status, live, notChosen, Math.abs(need) == 4, left);
                            VeCellNeed.Why why = look != VeCellNeed.Look.CANNOT ? null
                                : status == VeCellProposal.Status.LOCKED ? VeCellNeed.Why.LOCKED
                                : notChosen ? VeCellNeed.Why.TABLE_NOT_CHOSEN : VeCellNeed.Why.SESSION_LIMIT;
                            assertLook(look, why, found, what);
                            assertSame(found, one.need(cell(status, WEIGHT, need, left ? 51 : 50)), "one object each");
                        }
                    }
                }
            }
        }
    }

    @Test
    void everyStatusHasExactlyOneLook() {
        checkEveryStatus();
    }

    /** The source of {@link #checkEveryStatus} throws an AssertionError when it is asked for a proposal. */
    @Test
    void itNeverAsksForAProposal() {
        One one = new One(BAND_TWO);
        assertThrows(AssertionError.class, () -> one.proposal(0, ROW, COL));
        checkEveryStatus();
    }

    @Test
    void doneComesFirst() {
        One one = new One(BAND_TWO);
        assertLook(VeCellNeed.Look.DONE, one.need(cell(VeCellProposal.Status.WITHIN_DEADBAND, 1)), "done");
        one.live = true;
        one.notChosen = true;
        assertLook(VeCellNeed.Look.DONE, one.need(cell(VeCellProposal.Status.WITHIN_DEADBAND, 1)),
            "done in a table the session does not write");
        assertLook(VeCellNeed.Look.DONE, one.need(cell(VeCellProposal.Status.WITHIN_DEADBAND, -2.5).heldDone()),
            "a held Done");
    }

    @Test
    void aHoldIsNeverACannot() {
        One one = new One(BAND_TWO);
        one.live = true;
        for (VeCellProposal.TrimHold hold : VeCellProposal.TrimHold.values()) {
            for (VeCellProposal.Status status : Arrays.asList(VeCellProposal.Status.LIMITED,
                VeCellProposal.Status.UPDATED)) {
                assertLook(VeCellNeed.Look.STILL_OFF, one.need(cell(status, WEIGHT, -4, 49).unread(hold)),
                    status + " " + hold);
            }
            assertLook(VeCellNeed.Look.STILL_OFF, one.need(cell(VeCellProposal.Status.UPDATED, WEIGHT, -4, 49)
                .heldByTrim(hold, 50, -0.04, true)), "held by the trim: " + hold);
        }
        One noFuelOut = new One(BAND_TWO) {
            @Override
            public boolean takesNoFuelOut(int table) {
                return true;
            }
        };
        noFuelOut.live = true;
        assertLook(VeCellNeed.Look.STILL_OFF, noFuelOut.need(cell(VeCellProposal.Status.UPDATED, WEIGHT, -4, 49)),
            "no more fuel taken out");
        assertLook(VeCellNeed.Look.STILL_OFF, one.need(cell(VeCellProposal.Status.REVERSION_HELD, -4)), "held");
    }

    @Test
    void theSessionLimitIsHatchedOnlyWhileLiveAndWithNothingLeftToSend() {
        One one = new One(BAND_TWO);
        VeCellProposal at = cell(VeCellProposal.Status.SESSION_LIMIT, WEIGHT, 12, 50);
        VeCellProposal lastStep = cell(VeCellProposal.Status.SESSION_LIMIT, WEIGHT, 12, 52);
        assertLook(VeCellNeed.Look.STILL_OFF, one.need(at), "not live");
        one.live = true;
        assertLook(VeCellNeed.Look.CANNOT, VeCellNeed.Why.SESSION_LIMIT, one.need(at), "live");
        assertLook(VeCellNeed.Look.STILL_OFF, one.need(lastStep), "the last step is still to go");
    }

    @Test
    void theBandDecidesStillOff() {
        VeCellProposal.Status low = VeCellProposal.Status.LOW_DATA;
        One two = new One(BAND_TWO);
        One five = new One(BAND_FIVE);
        assertLook(VeCellNeed.Look.STILL_OFF, two.need(cell(low, 3)), "+3.0 % at band 2");
        assertLook(VeCellNeed.Look.RIDE_MORE, five.need(cell(low, 3)), "+3.0 % at band 5");
        assertLook(VeCellNeed.Look.RIDE_MORE, five.need(cell(low, -4.9)), "-4.9 % at band 5");
        assertLook(VeCellNeed.Look.STILL_OFF, five.need(cell(low, -5)), "-5.0 % at band 5");
        for (One one : Arrays.asList(two, five)) {
            assertLook(VeCellNeed.Look.STILL_OFF, one.need(WARNING_ROW, cell(low, 1)), "lean at high load");
            assertLook(VeCellNeed.Look.RIDE_MORE, one.need(WARNING_ROW, cell(low, -1)), "rich at high load");
        }
    }

    @Test
    void tooLittleDataIsRideMore() {
        One one = new One(BAND_TWO);
        assertLook(VeCellNeed.Look.RIDE_MORE, one.need(cell(VeCellProposal.Status.LOW_DATA, LITTLE, 12, 50)),
            "no number yet");
    }

    @Test
    void aThrowGivesNoData() {
        One one = new One(BAND_TWO);
        one.live = true;
        one.failure = new IllegalStateException("no session");
        assertSame(VeCellNeed.NONE, one.need(cell(VeCellProposal.Status.UPDATED, 4)));
        assertLook(VeCellNeed.Look.NO_DATA, VeCellNeed.NONE, "none");
    }

    /** Cell 2/0's whole box lies in the lugging corner: 800 rpm (up to 1200) at 65 kPa (from 55 up to 75). */
    private static ConfigurationImage lugging() {
        return VeAutotuneTestModel.withBins(VeAutotuneTestModel.image(METRIC), new double[]{800, 1200, 2000, 3000, 4000},
            new double[]{30, 55, 65, 75});
    }

    @Test
    void theLuggingCornerIsHatchedOnlyWithoutData() {
        One empty = new One(BAND_TWO, lugging());
        assertLook(VeCellNeed.Look.CANNOT, VeCellNeed.Why.LUGGING, empty.real(2, 0), "no data, filter on");
        assertNull(empty.real(2, 0).lead(empty.tune), "today's text already names the filter");
        empty.limit(BAND_TWO.withoutLugFilter());
        assertLook(VeCellNeed.Look.NO_DATA, empty.real(2, 0), "no data, filter off");

        VeAutotuneTestModel.feed(empty.tune, frame(METRIC, 800, 65, 1.08, 1.08), VeAutotuneTestModel.FULL_FRAMES);
        assertLook(VeCellNeed.Look.STILL_OFF, empty.real(2, 0), "data, filter off");
        empty.limit(BAND_TWO);
        assertTrue(empty.tune.lugOnly(2, 0));
        assertLook(VeCellNeed.Look.STILL_OFF, empty.real(2, 0), "the filter came on after the data was taken");
    }

    @Test
    void aTableWithAStopMessageIsHatched() {
        One one = new One(BAND_TWO);
        one.tune.setLocked(0, 0, true);
        assertLook(VeCellNeed.Look.NO_DATA, one.real(1, 1), "it can learn");
        one.tune.unitsMismatch = true;
        assertLook(VeCellNeed.Look.CANNOT, VeCellNeed.Why.TABLE_NOT_LEARNED, one.real(1, 1), "it cannot");
        assertLook(VeCellNeed.Look.CANNOT, VeCellNeed.Why.LOCKED, one.real(0, 0), "locked");
        assertNotNull(one.tune.stopMessage());
        assertEquals(one.tune.stopMessage(), one.real(1, 1).lead(one.tune));
        one.live = true;
        one.notChosen = true;
        assertLook(VeCellNeed.Look.CANNOT, VeCellNeed.Why.TABLE_NOT_LEARNED, one.real(1, 1), "its own reason first");
    }

    @Test
    void theWords() {
        String[] labels = {"Done", "Still off", "Ride more", "No data yet", "Cannot be tuned now"};
        List<VeCellNeed.Look> looks = Arrays.asList(VeCellNeed.Look.values());
        for (int i = 0; i < labels.length; i++) {
            assertEquals(labels[i], looks.get(i).label);
        }
        assertEquals(labels.length, looks.size());
        assertEquals("This table is not tuned in this session.", VeCellNeed.NOT_CHOSEN);
        One one = new One(BAND_TWO);
        one.live = true;
        assertNull(one.need(cell(VeCellProposal.Status.LOCKED, 4)).lead(one.tune), "the padlock says it");
        assertNull(one.need(cell(VeCellProposal.Status.SESSION_LIMIT, 4)).lead(one.tune));
        assertNull(one.need(cell(VeCellProposal.Status.UPDATED, 4)).lead(one.tune));
        one.notChosen = true;
        assertEquals(VeCellNeed.NOT_CHOSEN, one.need(cell(VeCellProposal.Status.UPDATED, 4)).lead(one.tune));
    }
}
