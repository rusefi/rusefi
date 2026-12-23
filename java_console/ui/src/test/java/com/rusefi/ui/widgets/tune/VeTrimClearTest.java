package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** [tag:ve_lean_rescue] The trim clear against a fake ECU: order, refusal, lost link, learning, give-way. */
class VeTrimClearTest {
    private final IniFileModel ini;
    private final ConfigurationImage image;
    private final List<VeAutotune> tunes = new ArrayList<>();
    private final VeApplySequenceTest.FakeEcu ecu;
    private boolean on = true;
    private boolean running = true;
    private boolean uploadWaits;
    private boolean learns;
    /** What the link's thread sees of the newest frame: the engine running. */
    private boolean runningOnLink = true;
    /** The session's clock. */
    private double time = 20;
    private final List<VeTrimClear.Record> ended = new ArrayList<>();
    private final List<double[][][]> readBacks = new ArrayList<>();
    private final VeTrimClear clear;

    VeTrimClearTest() throws IniParsingException {
        ini = VeAutotuneTestModel.rescueIni();
        image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(true));
        tunes.add(VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0))));
        tunes.add(VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(1))));
        ecu = new VeApplySequenceTest.FakeEcu(image, new double[][][]{trims(-0.18), trims(-0.03)});
        clear = new VeTrimClear(ecu, 2, new VeTrimClear.Facts() {
            @Override
            public boolean on() {
                return on;
            }

            @Override
            public boolean running() {
                return running;
            }

            @Override
            public boolean runningOnLink() {
                return runningOnLink;
            }

            @Override
            public boolean learns() {
                return learns;
            }

            @Override
            public boolean uploadWaits() {
                return uploadWaits;
            }
        }, () -> time, () -> 0, (read, asked) -> readBacks.add(read), ended::add);
    }

    private void tick(double at) {
        time = at;
        clear.tick();
    }

    /** At 3500 rpm and 60 kPa: the square of row 1, column 2, so the block is rows 0 to 3, columns 1 to 4. */
    private static VeLeanRescue.Sample at(double time) {
        return new VeLeanRescue.Sample(time, true, true, false, 0.12, -0.18, 1.04, 3500, 60);
    }

    private void begin(int table) {
        time = 20;
        clear.begin(table, tunes.get(table), at(20));
    }

    private List<String> trimLog() {
        List<String> log = new ArrayList<>(ecu.log);
        log.removeIf(e -> e.equals("edit"));
        return log;
    }

    @Test
    void readWriteReadBackSave() {
        begin(0);
        assertFalse(clear.busy());
        List<String> expected = new ArrayList<>();
        expected.add("read");
        // The square at the point first (rows 1 and 2, columns 2 and 3), then the rest of the block, row by row.
        expected.addAll(Arrays.asList("write 1 1 2", "write 1 1 3", "write 1 2 2", "write 1 2 3"));
        for (int row = 0; row <= 3; row++) {
            for (int col = 1; col <= 4; col++) {
                if (!((row == 1 || row == 2) && (col == 2 || col == 3))) {
                    expected.add("write 1 " + row + " " + col);
                }
            }
        }
        expected.add("read");
        expected.add("save");
        assertEquals(expected, ecu.log);
        assertEquals(1, ecu.saves);
        assertEquals(1, ended.size());
        VeTrimClear.Record record = ended.get(0);
        assertEquals(16, record.planned.size());
        assertEquals(16, record.written);
        assertEquals(16, record.cleared);
        assertTrue(record.checked);
        assertTrue(record.saveSent);
        assertEquals(Boolean.TRUE, record.saved);
        assertNull(record.ended);
        assertNull(clear.off());
        assertEquals(-0.18, record.largest(), 1e-12);
        // Outside the block and in the other bank nothing changed.
        assertEquals(-0.18, ecu.trims[0][0][0], 1e-12);
        assertEquals(0, ecu.trims[0][2][3], 0);
        assertEquals(-0.03, ecu.trims[1][2][3], 1e-12);
        // The read-back is the session's newest trim read.
        assertEquals(1, readBacks.size());
        assertEquals(0, readBacks.get(0)[0][1][1], 0);
        assertEquals(20, clear.lastBegun(0), 0);
        assertEquals(Double.NEGATIVE_INFINITY, clear.lastBegun(1), 0);
    }

    @Test
    void onlyEverZeroIntoANegativeCell() {
        double[][] bank1 = trims(0.04);
        bank1[1][2] = -0.12;
        bank1[2][3] = -0.004;
        bank1[0][0] = -0.30;
        ecu.trims = new double[][][]{bank1, trims(0)};
        ConfigurationImage veBefore = ecu.working.clone();
        begin(0);
        assertEquals(1, ecu.trimWrites.size());
        double[] write = ecu.trimWrites.get(0);
        assertEquals(1, write[0], 0);
        assertEquals(1, write[1], 0);
        assertEquals(2, write[2], 0);
        assertEquals(0, write[3], 0);
        // No VE write in the step.
        assertEquals(0, ecu.edits);
        assertTrue(Arrays.equals(veBefore.getContent(), ecu.working.getContent()));
        assertEquals(0.04, ecu.trims[0][1][1], 1e-12);
        assertEquals(-0.004, ecu.trims[0][2][3], 1e-12);
        assertEquals(-0.30, ecu.trims[0][0][0], 1e-12);
    }

    @Test
    void anEmptyBlockWritesNothingAndSendsNoSave() {
        ecu.trims = new double[][][]{trims(0.05), trims(-0.004)};
        begin(0);
        begin(1);
        assertEquals(Arrays.asList("read", "read"), ecu.log);
        assertEquals(0, ecu.saves);
        assertTrue(ended.isEmpty());
        assertTrue(clear.records().isEmpty());
        assertFalse(clear.busy());
    }

    @Test
    void aRefusedWriteTurnsItOffUntilTheNextStart() {
        ecu.trimWritesHold = false;
        begin(0);
        assertEquals(16, ecu.trimWrites.size());
        assertEquals(0, ecu.saves, "nothing was cleared, nothing is saved");
        assertNotNull(clear.off());
        assertTrue(clear.off().contains("did not take the clear"), clear.off());
        assertTrue(clear.off().contains("until the next Start"), clear.off());
        assertTrue(ended.get(0).refused);
        // No retry: a further decision does nothing.
        int reads = ecu.reads;
        time = 30;
        clear.begin(0, tunes.get(0), at(30));
        time = 30;
        clear.begin(1, tunes.get(1), at(30));
        assertEquals(reads, ecu.reads);
        assertEquals(16, ecu.trimWrites.size());
        // That the next Start tries again: VeLeanRescuePaneTest.aRefusedClearSaysSoOnceAndStopsUntilTheNextStart.
    }

    @Test
    void aLinkLostAfterKOfNOnlyAddsFuelAndIsNotResumed() {
        int[] writes = {0};
        ecu.afterTrimWrite = () -> {
            if (++writes[0] == 5) {
                ecu.connection = null;
            }
        };
        double[][][] before = VeApplySequenceTest.FakeEcu.copy(ecu.trims);
        begin(0);
        assertFalse(clear.busy());
        assertEquals(5, ecu.trimWrites.size());
        assertEquals(0, ecu.saves);
        VeTrimClear.Record record = ended.get(0);
        assertEquals(5, record.sent, "5 writes reached the ECU");
        assertEquals(4, record.written, "the 5th lost its answer with the link");
        assertFalse(record.checked);
        assertNotNull(record.ended);
        // Every cell holds what it held or 0, which is richer: the state only adds fuel.
        for (int bank = 0; bank < 2; bank++) {
            for (int row = 0; row < before[bank].length; row++) {
                for (int col = 0; col < before[bank][row].length; col++) {
                    double now = ecu.trims[bank][row][col];
                    assertTrue(now == before[bank][row][col] || now == 0 && before[bank][row][col] < 0);
                }
            }
        }
        // The link comes back: nothing is resumed.
        ecu.connection = new Object();
        for (int t = 0; t < 100; t++) {
            tick(21 + t * 0.1);
        }
        assertEquals(5, ecu.trimWrites.size());
        assertEquals(0, ecu.saves);
        assertNull(clear.off());
    }

    @Test
    void learningBetweenWriteAndReadBackIsAccepted() {
        // The ECU learns the written cell to -0.3 % before the read-back: that counts as cleared.
        ecu.afterTrimWrite = () -> {
            double[] write = ecu.trimWrites.get(ecu.trimWrites.size() - 1);
            ecu.trims[(int) write[0] - 1][(int) write[1]][(int) write[2]] = -0.003;
        };
        begin(0);
        assertEquals(16, ended.get(0).cleared);
        assertNull(clear.off());
        assertEquals(1, ecu.saves);
        // Learning it further down, but not back to the old value: neither cleared nor refused.
        ended.clear();
        ecu.trims = new double[][][]{trims(-0.18), trims(-0.03)};
        ecu.afterTrimWrite = () -> {
            double[] write = ecu.trimWrites.get(ecu.trimWrites.size() - 1);
            ecu.trims[(int) write[0] - 1][(int) write[1]][(int) write[2]] = -0.02;
        };
        time = 25;
        clear.begin(0, tunes.get(0), at(25));
        assertEquals(0, ended.get(0).cleared);
        assertFalse(ended.get(0).refused);
        assertNull(clear.off());
    }

    @Test
    void stopsWritingCellsWhenAVeUploadWaitsAndTheReadBackWaitsForIt() {
        ecu.afterTrimWrite = () -> {
            if (ecu.trimWrites.size() == 3) {
                // A richer VE write becomes due during the clear.
                uploadWaits = true;
            }
        };
        begin(0);
        assertEquals(3, ecu.trimWrites.size(), "no further cell once an upload waits");
        assertTrue(clear.busy());
        assertEquals(VeTrimClear.Step.CHECKING, clear.step());
        int reads = ecu.reads;
        tick(20.5);
        assertEquals(reads, ecu.reads, "the read-back waits while the upload waits");
        uploadWaits = false;
        tick(21);
        assertEquals(reads + 1, ecu.reads);
        assertEquals(1, ecu.saves);
        assertEquals(3, ended.get(0).cleared);
        assertEquals(3, ended.get(0).written);
        assertEquals(16, ended.get(0).planned.size());
    }

    @Test
    void aReadBackThatCannotGoOutEnds() {
        ecu.afterTrimWrite = () -> uploadWaits = true;
        begin(0);
        assertTrue(clear.busy());
        tick(24);
        tick(25.1);
        assertFalse(clear.busy());
        assertEquals(0, ecu.saves);
        assertFalse(ended.get(0).checked);
        assertNull(clear.off());
    }

    @Test
    void theReadGivesWayToAnUpload() {
        ecu.holdReads = true;
        begin(0);
        assertNotNull(ecu.heldRead);
        uploadWaits = true;
        ecu.answerHeldRead();
        assertFalse(clear.busy(), "a read that gave way plans nothing");
        assertTrue(ecu.trimWrites.isEmpty());
        assertEquals(20, clear.lastBegun(0), 0, "it counts for the cool-down");
    }

    @Test
    void settingOffEngineStoppedOrStopWritesNothing() {
        on = false;
        begin(0);
        assertTrue(ecu.trimWrites.isEmpty());
        on = true;
        running = false;
        begin(1);
        assertTrue(ecu.trimWrites.isEmpty());
        running = true;
        // Stop between the read and its answer.
        ecu.holdReads = true;
        time = 30;
        clear.begin(0, tunes.get(0), at(30));
        clear.stop();
        ecu.answerHeldRead();
        assertTrue(ecu.trimWrites.isEmpty());
        assertFalse(clear.busy());
        // The setting switched off between two cells: no further cell.
        ecu.holdReads = false;
        ecu.afterTrimWrite = () -> on = false;
        time = 40;
        clear.begin(0, tunes.get(0), at(40));
        assertEquals(1, ecu.trimWrites.size());
        assertEquals(0, ecu.saves);
    }

    @Test
    void anUnansweredRequestEndsTheClear() {
        ecu.holdReads = true;
        begin(0);
        tick(25);
        assertTrue(clear.busy());
        tick(30.1);
        assertFalse(clear.busy());
        Consumer<double[][][]> late = ecu.heldRead;
        ecu.holdReads = false;
        late.accept(VeApplySequenceTest.FakeEcu.copy(ecu.trims));
        assertTrue(ecu.trimWrites.isEmpty(), "a late answer is not acted on");
    }

    @Test
    void theTexts() {
        begin(0);
        VeTrimClear.Record record = ended.get(0);
        String line = VeTrimClear.line(record);
        assertEquals("Rear: cleared 16 old ECU trims near 3500 rpm, 60 kPa (largest -18 %); the ECU's short-term trim "
            + "was adding +12 % to make up for them. This only adds fuel; nothing to do. The ECU was asked to save "
            + "them.", line);
        record.saved = false;
        assertTrue(VeTrimClear.line(record).endsWith("nothing to do. Not saved in the ECU: a key cycle may bring them "
            + "back."), VeTrimClear.line(record));
        String detail = VeTrimClear.detail(record, null);
        assertTrue(detail.contains("Rear near 3500 rpm, 60 kPa: ECU adding +12 %; 16 trims below -0.5 % (largest "
            + "-18 %), 16 written; read back: 16 cleared; save asked for, not confirmed. Cells (rpm/kPa): 3000/50 "
            + "-18 %, 4000/50 -18 %, 3000/70 -18 %, 4000/70 -18 %, 2000/30 -18 %"),
            detail);
        assertFalse(detail.contains("Now:"), "nothing read since");
        // What the newest read shows of the cleared cells: still cleared, or back after a key cycle.
        assertTrue(VeTrimClear.detail(record, ecu.trims[0]).contains("Now: 16 of 16 still at 0 or above -0.5 %."),
            VeTrimClear.detail(record, ecu.trims[0]));
        double[][] back = trims(-0.18);
        assertTrue(VeTrimClear.detail(record, back).contains("Now: 16 of 16 back below -0.5 % (largest -18 %): the "
            + "ECU did not keep the clear."), VeTrimClear.detail(record, back));
        // Part of the block: the rest follow by themselves.
        record.cleared = 7;
        record.saved = true;
        assertTrue(VeTrimClear.line(record).contains("cleared 7 of 16 old ECU trims"), VeTrimClear.line(record));
        assertTrue(VeTrimClear.line(record).contains("The rest follow by themselves if needed."),
            VeTrimClear.line(record));
        assertEquals("-1.5 %", VeTrimClear.percent(-0.015));
        assertEquals("-18 %", VeTrimClear.percent(-0.18));
    }

    /** Bank 1 with every cell at -18 % but the given one. */
    private static double[][] allButOne(int row, int col, double value) {
        double[][] bank = trims(-0.18);
        bank[row][col] = value;
        return bank;
    }

    @Test
    void theSquareAtThePointFirstThenTheMostNegative() {
        double[][] bank = trims(0);
        bank[0][1] = -0.30;
        bank[2][3] = -0.06;
        bank[1][2] = -0.20;
        bank[3][4] = -0.01;
        ecu.trims = new double[][][]{bank, trims(0)};
        begin(0);
        // (1, 2) and (2, 3) are in the square, (0, 1) and (3, 4) are not.
        assertEquals(Arrays.asList("read", "write 1 1 2", "write 1 2 3", "write 1 0 1", "write 1 3 4", "read",
            "save"), ecu.log);
    }

    /**
     * Without trim learning the ECU cannot move a trim, so a slow link does not age the read: the whole block is
     * cleared, the square first, also when every answer comes 0.3 s after the write.
     */
    @Test
    void withoutLearningASlowLinkClearsTheWholeBlock() {
        learns = false;
        ecu.holdTrimWrites = true;
        begin(0);
        for (int i = 0; i < 16; i++) {
            assertEquals(1, ecu.heldTrimWrites.size(), "write " + i + " waits on the link");
            tick(time + 0.15);
            tick(time + 0.15);
            ecu.releaseTrimWrite();
        }
        assertEquals(16, ecu.trimWrites.size());
        assertEquals(Arrays.asList("write 1 1 2", "write 1 1 3", "write 1 2 2", "write 1 2 3"),
            ecu.log.subList(1, 5));
        assertEquals(16, ended.get(0).cleared);
        assertEquals(0, ecu.trimWritesHeldBack);
        assertNull(ended.get(0).ended);
        assertTrue(VeTrimClear.fresh(-0.006, 1e6, false));
    }

    /**
     * While the ECU learns, a cell that is only just negative needs a fresher read than a very negative one: the
     * one that is too old for it is passed over, and a more negative one still gets its 0.
     */
    @Test
    void whileLearningACellTooOldForItsReadIsPassedOver() {
        learns = true;
        double[][] bank = trims(0);
        // In the square, -1 %: the ECU could learn it to 0 within 39 ms. Outside it, -20 %.
        bank[1][2] = -0.01;
        bank[0][1] = -0.20;
        ecu.trims = new double[][][]{bank, trims(0)};
        begin(0);
        assertEquals(Arrays.asList("read", "write 1 0 1", "read", "save"), ecu.log);
        assertEquals(-0.01, ecu.trims[0][1][2], 1e-12, "not written from a read that could be too old");
        VeTrimClear.Record record = ended.get(0);
        assertEquals(1, record.sent);
        assertEquals("the trims read were too old for the other cells", record.ended);
    }

    /**
     * [tag:ve_lean_rescue] A cell write waiting on the link is decided again on the link's thread when it gets there,
     * without waiting for a tick: a read grown too old while the ECU learns, or a frame that no longer shows the
     * engine running, keeps it from going out.
     */
    @Test
    void aWriteWaitingOnTheLinkIsDecidedThereWithoutATick() {
        learns = true;
        ecu.holdTrimWrites = true;
        begin(0);
        assertEquals(1, ecu.heldTrimWrites.size());
        // -18 % may get its 0 for 0.27 s after the read; 0.3 s pass and no tick runs.
        time = 20.3;
        ecu.releaseTrimWrite();
        assertTrue(ecu.trimWrites.isEmpty(), "the read is too old for it by now");
        assertEquals(1, ecu.trimWritesHeldBack);
        tick(20.35);
        assertFalse(clear.busy());
        // The engine stops: the newest frame shows it before any tick.
        ecu.trimWritesHeldBack = 0;
        time = 30;
        clear.begin(0, tunes.get(0), at(30));
        assertEquals(1, ecu.heldTrimWrites.size());
        runningOnLink = false;
        ecu.releaseTrimWrite();
        assertTrue(ecu.trimWrites.isEmpty(), "the engine stopped: not sent");
        assertEquals(1, ecu.trimWritesHeldBack);
    }

    /**
     * The decision that a cell is negative is fresh when its 0 goes out: while the ECU learns, a slow answer to one
     * write stops the others, and a write still waiting on the link once its read is too old is not sent. Here the
     * ECU answers the first write 9 s late while it learns a planned cell up to +3 %.
     */
    @Test
    void aSlowAnswerWhileTheEcuLearnsWritesNoCellFromAnOldRead() {
        learns = true;
        // Cell (0, 2) is the second to go: -6 %.
        ecu.trims = new double[][][]{allButOne(0, 2, -0.06), trims(0)};
        for (int row = 0; row < ecu.trims[0].length; row++) {
            for (int col = 0; col < ecu.trims[0][row].length; col++) {
                if (!(row == 0 && col == 2) && !(row == 0 && col == 1)) {
                    ecu.trims[0][row][col] = 0;
                }
            }
        }
        ecu.holdTrimWrites = true;
        begin(0);
        assertEquals(1, ecu.heldTrimWrites.size(), "the first write waits on the link");
        // Meanwhile the ECU learns the second planned cell up to +3 %.
        ecu.trims[0][0][2] = 0.03;
        for (double t = 20.1; t < 29.05; t += 0.1) {
            tick(t);
        }
        ecu.releaseTrimWrite();
        assertTrue(ecu.heldTrimWrites.isEmpty());
        assertEquals(0, ecu.trimWrites.size(), "nothing is sent from a read 9 s old");
        assertEquals(1, ecu.trimWritesHeldBack);
        assertEquals(0.03, ecu.trims[0][0][2], 1e-12, "the cell the ECU learned up keeps its fuel");
        VeTrimClear.Record record = ended.get(0);
        assertEquals("the ECU did not answer a trim write", record.ended);
        assertTrue(record.checked, "the read-back decides");
        assertFalse(record.refused, "an unanswered write is not taken as refused");
        assertNull(clear.off());
        assertEquals(0, ecu.saves);
    }

    @Test
    void aSlowButAnsweredWriteStopsTheOthersOnceTheReadIsTooOld() {
        learns = true;
        ecu.holdTrimWrites = true;
        begin(0);
        // -18 % may get its 0 for 0.42 s after the read while the ECU learns: the first goes out at once.
        tick(20.1);
        ecu.releaseTrimWrite();
        assertEquals(1, ecu.trimWrites.size());
        // The second cell's write waits; by 20.3 s the read is too old for it.
        tick(20.2);
        tick(20.3);
        ecu.releaseTrimWrite();
        assertEquals(1, ecu.trimWrites.size(), "held back on the link");
        assertTrue(ecu.heldTrimWrites.isEmpty());
        // No further cell; the read-back and the save of the one cleared.
        VeTrimClear.Record record = ended.get(0);
        assertEquals("a trim write was held back: it waited on the link too long", record.ended);
        assertEquals(1, record.sent);
        assertEquals(1, record.cleared);
        assertEquals(1, ecu.saves);
        // While the ECU learns, a cell that is only just negative needs a fresher read.
        assertFalse(VeTrimClear.fresh(-0.006, 0, true), "-0.6 % can reach 0 in 23 ms while the ECU learns");
        assertTrue(VeTrimClear.fresh(-0.18, 0.26, true));
        assertFalse(VeTrimClear.fresh(-0.18, 0.28, true));
    }

    @Test
    void stopOrAnEngineStopHoldsBackAWriteStillOnTheLink() {
        ecu.holdTrimWrites = true;
        begin(0);
        clear.stop();
        ecu.releaseTrimWrite();
        assertTrue(ecu.trimWrites.isEmpty(), "Stop: not sent");
        ecu.heldTrimWrites.clear();
        ecu.trimWritesHeldBack = 0;
        time = 30;
        clear.begin(0, tunes.get(0), at(30));
        running = false;
        tick(30.1);
        ecu.releaseTrimWrite();
        assertTrue(ecu.trimWrites.isEmpty(), "the engine stopped: not sent");
        assertEquals(1, ecu.trimWritesHeldBack);
    }

    @Test
    void anUnacknowledgedWriteEndsAndTheReadBackDecides() {
        // Not acknowledged, but taken: cleared, saved, still on.
        ecu.trimWritesAnswer = false;
        begin(0);
        assertEquals(1, ecu.trimWrites.size());
        VeTrimClear.Record taken = ended.get(0);
        assertEquals("the ECU did not acknowledge a trim write", taken.ended);
        assertEquals(1, taken.cleared);
        assertEquals(1, ecu.saves);
        assertNull(clear.off());
        // Not acknowledged and not taken: off until the next Start.
        ended.clear();
        ecu.trimWritesHold = false;
        time = 30;
        clear.begin(1, tunes.get(1), at(30));
        assertTrue(ended.get(0).refused);
        assertNotNull(clear.off());
    }

    @Test
    void aSaveThatNeverAnswersEndsAndTheLineSaysNotSaved() {
        ecu.saveAnswers = false;
        begin(0);
        assertTrue(clear.busy());
        assertEquals(VeTrimClear.Step.SAVING, clear.step());
        tick(29);
        assertTrue(clear.busy());
        tick(30.1);
        assertFalse(clear.busy());
        VeTrimClear.Record record = ended.get(0);
        assertTrue(record.saveSent);
        assertNull(record.saved);
        assertEquals("the ECU did not answer", record.ended);
        assertTrue(VeTrimClear.line(record).endsWith("Not saved in the ECU: a key cycle may bring them back."));
        assertTrue(VeTrimClear.detail(record, null).contains("; save asked for, not confirmed (the ECU did not "
            + "answer)"), VeTrimClear.detail(record, null));
    }

    /**
     * [tag:ve_trim_load] Stored trims that may still land later could make a planned cell positive: a read whose load
     * is not proven plans nothing, also when the user accepted the risk for live tuning.
     */
    @Test
    void aReadWhoseLoadIsNotProvenPlansNothing() {
        for (VeLtftTrims.Load load : new VeLtftTrims.Load[]{VeLtftTrims.Load.UNPROVEN, VeLtftTrims.Load.PENDING}) {
            ecu.load = load;
            time += 10;
            clear.begin(0, tunes.get(0), at(time));
            assertFalse(clear.busy());
            assertTrue(ecu.trimWrites.isEmpty(), load.toString());
            assertTrue(clear.records().isEmpty());
        }
        assertEquals(2, ecu.reads);
    }

    /** The ECU's stored trims may still load ([tag:ve_trim_load]): old values back are no proof of a refusal. */
    @Test
    void oldValuesBackWhileTheLoadIsUnprovenDoNotTurnItOff() {
        // Proven when planned; by the read-back the fake ECU says it may load after all.
        int[] asked = {0};
        ecu.loads = read -> asked[0]++ == 0 ? VeLtftTrims.Load.LOADED : VeLtftTrims.Load.UNPROVEN;
        ecu.trimWritesHold = false;
        begin(0);
        VeTrimClear.Record record = ended.get(0);
        assertFalse(record.refused);
        assertNull(clear.off(), "the next decision reads afresh");
        assertEquals("the ECU may have loaded its stored trims meanwhile", record.ended);
        assertEquals(0, ecu.saves);
        // Once the load is proven, the same answer is a refusal.
        ecu.loads = null;
        ecu.load = VeLtftTrims.Load.LOADED;
        time = 30;
        clear.begin(0, tunes.get(0), at(30));
        assertNotNull(clear.off());
    }

    /**
     * [tag:ve_lean_rescue] The fake ECU takes what the bytes sent decode to, at the cell their offset names, as the
     * console reads the trims: a write meant for one cell lands there as exactly 0, and nowhere else.
     */
    @Test
    void theBytesSentLandAsZeroInTheirCell() {
        for (int bank = 1; bank <= 2; bank++) {
            VeLtftTrims.ZeroCell cell = ecu.zeroCell(bank, 2, 3);
            assertNotNull(cell);
            List<double[]> landed = VeApplySequenceTest.FakeEcu.landed(cell, ecu.working.getByteOrder());
            assertEquals(1, landed.size());
            assertTrue(Arrays.equals(new double[]{bank, 2, 3, 0}, landed.get(0)), Arrays.toString(landed.get(0)));
        }
        // Bytes for another value or another offset land as that value or in that cell.
        VeLtftTrims.ZeroCell zero = ecu.zeroCell(1, 2, 3);
        byte[] half = java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putFloat(0.05f).array();
        double[] wrongValue = VeApplySequenceTest.FakeEcu.landed(new VeLtftTrims.ZeroCell(1, 2, 3, zero.page,
            zero.offset, half), ecu.working.getByteOrder()).get(0);
        assertEquals(0.05, wrongValue[3], 1e-6);
        double[] wrongCell = VeApplySequenceTest.FakeEcu.landed(new VeLtftTrims.ZeroCell(1, 2, 3, zero.page,
            zero.offset + 4, zero.bytes), ecu.working.getByteOrder()).get(0);
        assertEquals(4, wrongCell[2], 0);
        assertTrue(VeApplySequenceTest.FakeEcu.landed(new VeLtftTrims.ZeroCell(1, 2, 3, zero.page + 1, zero.offset,
            zero.bytes), ecu.working.getByteOrder()).isEmpty(), "another page");
    }
}
