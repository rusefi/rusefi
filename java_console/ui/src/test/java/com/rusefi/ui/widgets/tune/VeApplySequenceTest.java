package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.*;

/** Carrying an Apply or a trim move to the ECU, against a fake ECU: the executor around {@link VeTrimMove#next}. */
class VeApplySequenceTest {
    private static final boolean METRIC = true;
    private static final VeApplySequence.Phase APPLIED = VeApplySequence.Phase.APPLIED;
    private static final VeApplySequence.Phase FAILED = VeApplySequence.Phase.FAILED;

    /** Tuning, the ECU's RAM and its trims. Answers come back at once unless held. */
    static class FakeEcu implements VeApplySequence.Ecu {
        ConfigurationImage working;
        ConfigurationImage ram;
        Object connection = new Object();
        /** Tuning sends every edit at once, as in Automatic write mode. */
        boolean upload = true;
        boolean manual;
        boolean running;
        boolean editsAllowed = true;
        double[][][] trims;
        /** The reset command clears the trims. */
        boolean resetClears = true;
        /** The ECU answers the reset command. */
        boolean resetAnswers = true;
        boolean readWorks = true;
        boolean saveWorks = true;
        /** The ECU confirms the save command; when not, nothing ever answers. */
        boolean saveAnswers = true;
        int edits;
        int resets;
        int reads;
        int saves;
        /** The undo group of every edit; null for an edit of its own. */
        final List<Object> editGroups = new ArrayList<>();
        /** What the ECU's RAM held when the last reset arrived. */
        ConfigurationImage ramAtReset;
        /** Whether the ECU has loaded its stored trims ([tag:ve_trim_load]). */
        VeLtftTrims.Load load = VeLtftTrims.Load.LOADED;
        /** When set, answers {@link #trimLoad} instead of {@link #load}, as the console does. */
        java.util.function.Function<double[][][], VeLtftTrims.Load> loads;
        /** When set, the ECU takes the tab's burn at once and this hears of the burned tune; else it has no burn. */
        Consumer<ConfigurationImage> burner;

        @Override
        public void burn(Consumer<String> failed) {
            if (burner == null) {
                VeApplySequence.Ecu.super.burn(failed);
            } else {
                burner.accept(working.clone());
            }
        }

        FakeEcu(ConfigurationImage image, double[][][] trims) {
            working = image.clone();
            ram = image.clone();
            this.trims = trims;
        }

        @Override
        public boolean edit(Consumer<ConfigurationImage> edit, Object group) {
            if (editsAllowed) {
                editGroups.add(group);
            }
            return edit(edit);
        }

        @Override
        public boolean edit(Consumer<ConfigurationImage> edit) {
            if (!editsAllowed) {
                return false;
            }
            ConfigurationImage edited = working.clone();
            edit.accept(edited);
            working = edited;
            edits++;
            log.add("edit");
            if (upload && !manual) {
                if (link != null) {
                    // Tuning's upload shares the one link with the trim work.
                    ConfigurationImage sent = edited.clone();
                    link.submit("upload", 1, null, () -> ram = sent, null);
                } else {
                    ram = edited.clone();
                }
            }
            return true;
        }

        @Override
        public ConfigurationImage working() {
            return working;
        }

        @Override
        public ConfigurationImage ram() {
            return connection == null ? null : ram;
        }

        @Override
        public Object connection() {
            return connection;
        }

        @Override
        public boolean manualWrite() {
            return manual;
        }

        @Override
        public boolean engineStopped() {
            return !running;
        }

        /**
         * [tag:ve_start_at_once] The one trim read of Start, Move trims or Apply stays on the link until the test hands
         * {@link #heldStartRead} its answer. The pane's own reads outside a session come here too, so a test sets it
         * right before the press.
         */
        boolean holdStartRead;
        Consumer<double[][][]> heldStartRead;

        @Override
        public void readTrims(Consumer<double[][][]> result) {
            reads++;
            log.add("read");
            if (holdStartRead) {
                heldStartRead = result;
                return;
            }
            if (link != null) {
                link.submit("read", Link.READ_PIECES, null, () -> result.accept(readWorks ? copy(trims) : null), null);
                return;
            }
            result.accept(readWorks ? copy(trims) : null);
        }

        /** Live trim reads stay on the link until {@link #answerHeldRead}, as a slow read does. */
        boolean holdReads;
        /** The live trim read on the link, and what tells it to give way; null when none is. */
        Consumer<double[][][]> heldRead;
        java.util.function.BooleanSupplier heldGiveWay;

        @Override
        public void readTrims(Consumer<double[][][]> result, java.util.function.BooleanSupplier giveWay) {
            if (link != null) {
                reads++;
                log.add("read");
                link.submit("read", Link.READ_PIECES, giveWay, () -> result.accept(readWorks ? copy(trims) : null),
                    () -> result.accept(GAVE_WAY));
                return;
            }
            if (!holdReads) {
                readTrims(result);
                return;
            }
            // Counted and seen as a read; its answer waits.
            readTrims(ignored -> {
            });
            heldRead = result;
            heldGiveWay = giveWay;
        }

        /**
         * The held read ends as the console's read does: it gave way when an upload waits by now, else it answers the
         * trims (or a failure).
         */
        void answerHeldRead() {
            Consumer<double[][][]> result = heldRead;
            heldRead = null;
            result.accept(heldGiveWay.getAsBoolean() ? GAVE_WAY : readWorks ? copy(trims) : null);
        }

        @Override
        public VeLtftTrims.Load trimLoad(double[][][] read) {
            return loads != null ? loads.apply(read) : load;
        }

        @Override
        public void resetTrims(Consumer<Boolean> result) {
            resets++;
            ramAtReset = ram.clone();
            if (!resetAnswers) {
                return;
            }
            if (resetClears) {
                trims = new double[][][]{trims(0), trims(0)};
            }
            result.accept(true);
        }

        /**
         * [tag:ve_lean_rescue] Every trim cell write, decoded from the bytes and the offset sent as the console reads
         * the trims ({@link #landed}): {bank, row, col, value written} per cell the bytes change.
         */
        final List<double[]> trimWrites = new ArrayList<>();
        /** Reads, edits, trim writes and saves in the order they reach the ECU. */
        final List<String> log = new ArrayList<>();
        /** The ECU takes a trim write into its RAM; when not, it acknowledges and keeps the old value. */
        boolean trimWritesHold = true;
        /** The ECU acknowledges a trim write. */
        boolean trimWritesAnswer = true;
        /** Runs after each trim write reaches the ECU, before it answers: learning, a lost link. */
        Runnable afterTrimWrite = () -> {
        };

        /** Trim cell writes wait on the link until {@link #releaseTrimWrite}, as a slow link does. */
        boolean holdTrimWrites;
        /** The trim cell writes waiting on the link, oldest first. */
        final List<Runnable> heldTrimWrites = new ArrayList<>();
        /** Trim cell writes held back on the link, as not wanted any more when their turn came. */
        int trimWritesHeldBack;
        /** The ECU answers a trim cell write; when not, nothing ever answers it. */
        boolean trimWritesReply = true;

        @Override
        public VeLtftTrims.ZeroCell zeroCell(int bank, int row, int col) {
            return layout().zeroCell(bank, row, col, working.getByteOrder());
        }

        @Override
        public void zeroTrimCell(VeLtftTrims.ZeroCell cell, java.util.function.BooleanSupplier stillWanted,
                                 Consumer<Boolean> result) {
            Runnable notSent = () -> {
                trimWritesHeldBack++;
                result.accept(null);
            };
            Runnable reaches = () -> {
                if (connection == null) {
                    result.accept(false);
                    return;
                }
                for (double[] write : landed(cell, working.getByteOrder())) {
                    trimWrites.add(write);
                    log.add("write " + (int) write[0] + " " + (int) write[1] + " " + (int) write[2]);
                    if (trimWritesHold) {
                        trims[(int) write[0] - 1][(int) write[1]][(int) write[2]] = write[3];
                    }
                }
                afterTrimWrite.run();
                if (trimWritesReply) {
                    result.accept(trimWritesAnswer && connection != null);
                }
            };
            Runnable job = () -> {
                if (stillWanted.getAsBoolean()) {
                    reaches.run();
                } else {
                    notSent.run();
                }
            };
            if (link != null) {
                link.submitWrite(stillWanted, notSent, reaches);
            } else if (holdTrimWrites) {
                heldTrimWrites.add(job);
            } else {
                job.run();
            }
        }

        /** [tag:ve_lean_rescue] Where the test tune's trims sit, as the console finds them in the INI. */
        static VeLtftTrims layout() {
            try {
                return VeLtftTrims.of(VeAutotuneTestModel.ini());
            } catch (com.rusefi.ini.reader.IniParsingException e) {
                throw new IllegalStateException(e);
            }
        }

        /**
         * [tag:ve_lean_rescue] What a trim write sets, as the console would read it back: its bytes put at its offset
         * on a trim page whose every cell holds a mark the console never writes, read as the console reads the trims;
         * {bank, row, col, value} for each cell no longer at the mark. Nothing for another page or a page the bytes do
         * not fit; NaN values when the result reads as no trims at all.
         */
        static List<double[]> landed(VeLtftTrims.ZeroCell cell, java.nio.ByteOrder order) {
            VeLtftTrims layout = layout();
            List<double[]> cells = new ArrayList<>();
            int at = cell.offset - layout.offset;
            if (cell.page != layout.page || at < 0 || at + cell.bytes.length > layout.size) {
                return cells;
            }
            double mark = 0.3125;
            double[][] marks = trims(mark);
            byte[] page = VeAutotuneTestModel.ltftPage(marks, marks);
            System.arraycopy(cell.bytes, 0, page, at, cell.bytes.length);
            double[][][] read = layout.parse(page, order);
            if (read == null) {
                cells.add(new double[]{cell.bank, cell.row, cell.col, Double.NaN});
                return cells;
            }
            for (int bank = 0; bank < read.length; bank++) {
                for (int row = 0; row < read[bank].length; row++) {
                    for (int col = 0; col < read[bank][row].length; col++) {
                        if (Math.abs(read[bank][row][col] - mark) > 1e-6) {
                            cells.add(new double[]{bank + 1, row, col, read[bank][row][col]});
                        }
                    }
                }
            }
            return cells;
        }

        /** The oldest held trim cell write gets the link now. */
        void releaseTrimWrite() {
            heldTrimWrites.remove(0).run();
        }

        @Override
        public void saveTrims(Consumer<Boolean> result) {
            saves++;
            log.add("save");
            if (link != null) {
                link.submit("save", 1, null, () -> {
                    if (saveAnswers) {
                        result.accept(saveWorks);
                    }
                }, null);
                return;
            }
            if (saveAnswers) {
                result.accept(saveWorks);
            }
        }

        /** When set, every request shares this one link, in the order sent, each piece taking its time. */
        Link link;

        /** Runs the link up to the time given; the answers come as the console's do, on this thread. */
        void pump(double now) {
            if (link != null) {
                link.pump(now);
            }
        }

        /**
         * [tag:ve_lean_rescue] One serial link: requests go out in the order sent, one at a time, each piece taking
         * {@link #piece} seconds; a read of {@link #READ_PIECES} pieces that may give way asks between its pieces and
         * then stops. A trim cell write is decided when it gets the link ({@code stillWanted}).
         */
        static final class Link {
            static final int READ_PIECES = 4;
            final double piece;
            /** What reached the ECU, with the time it finished there: "upload@1.32". */
            final List<String> done = new ArrayList<>();
            /** Per upload, {sent, reached the ECU}, the second NaN while on its way. */
            final List<double[]> uploads = new ArrayList<>();
            private final java.util.ArrayDeque<Job> queue = new java.util.ArrayDeque<>();
            private final java.util.function.DoubleSupplier clock;
            private double inside = Double.NaN;
            private double freeAt = Double.NEGATIVE_INFINITY;
            private Job current;

            Link(double piece, java.util.function.DoubleSupplier clock) {
                this.piece = piece;
                this.clock = clock;
            }

            private static final class Job {
                final String name;
                int pieces;
                final java.util.function.BooleanSupplier giveWay;
                final Runnable finish;
                final Runnable gaveWay;
                final double sent;
                double next;
                double[] upload;
                /** A trim cell write asks this when it gets the link, and is not sent when false. */
                java.util.function.BooleanSupplier wanted;
                Runnable notSent;

                Job(String name, int pieces, java.util.function.BooleanSupplier giveWay, Runnable finish,
                    Runnable gaveWay, double sent) {
                    this.name = name;
                    this.pieces = pieces;
                    this.giveWay = giveWay;
                    this.finish = finish;
                    this.gaveWay = gaveWay;
                    this.sent = sent;
                }
            }

            private double now() {
                return Double.isNaN(inside) ? clock.getAsDouble() : inside;
            }

            void submit(String name, int pieces, java.util.function.BooleanSupplier giveWay, Runnable finish,
                        Runnable gaveWay) {
                Job job = new Job(name, pieces, giveWay, finish, gaveWay, now());
                if (name.equals("upload")) {
                    job.upload = new double[]{job.sent, Double.NaN};
                    uploads.add(job.upload);
                }
                queue.add(job);
            }

            /** A trim cell write: one piece, sent only if still wanted when it gets the link. */
            void submitWrite(java.util.function.BooleanSupplier wanted, Runnable notSent, Runnable reaches) {
                submit("write", 1, null, reaches, null);
                Job job = queue.peekLast();
                job.wanted = wanted;
                job.notSent = notSent;
            }

            /** Requests still on the link. */
            int waiting() {
                return queue.size() + (current == null ? 0 : 1);
            }

            void pump(double now) {
                while (true) {
                    if (current == null) {
                        if (queue.isEmpty()) {
                            return;
                        }
                        current = queue.poll();
                        current.next = Math.max(freeAt, current.sent);
                        if (current.wanted != null) {
                            Job job = current;
                            inside = job.next;
                            try {
                                if (!job.wanted.getAsBoolean()) {
                                    current = null;
                                    done.add("held back@" + job.next);
                                    job.notSent.run();
                                    continue;
                                }
                            } finally {
                                inside = Double.NaN;
                            }
                        }
                    }
                    double end = current.next + piece;
                    if (end > now + 1e-9) {
                        return;
                    }
                    freeAt = end;
                    current.next = end;
                    current.pieces--;
                    Job job = current;
                    inside = end;
                    try {
                        if (job.pieces == 0) {
                            current = null;
                            done.add(job.name + "@" + end);
                            if (job.upload != null) {
                                job.upload[1] = end;
                            }
                            job.finish.run();
                        } else if (job.giveWay != null && job.giveWay.getAsBoolean()) {
                            current = null;
                            done.add("gave way@" + end);
                            job.gaveWay.run();
                        }
                    } finally {
                        inside = Double.NaN;
                    }
                }
            }
        }

        /** Write in Tuning, or an upload that finally arrives. */
        void write() {
            ram = working.clone();
        }

        /** Undo in Tuning: the previous working tune, sent to the ECU. */
        void undoTo(ConfigurationImage image) {
            working = image.clone();
            ram = image.clone();
        }

        static double[][][] copy(double[][][] trims) {
            double[][][] copy = new double[trims.length][][];
            for (int bank = 0; bank < trims.length; bank++) {
                copy[bank] = new double[trims[bank].length][];
                for (int row = 0; row < trims[bank].length; row++) {
                    copy[bank][row] = trims[bank][row].clone();
                }
            }
            return copy;
        }
    }

    private static final double[][][] TRIMS = {trims(0.06), trims(-0.03)};

    private final IniFileModel ini;
    private final ConfigurationImage image = VeAutotuneTestModel.ltftCorrecting(VeAutotuneTestModel.image(METRIC));

    VeApplySequenceTest() throws IniParsingException {
        ini = VeAutotuneTestModel.ini();
    }

    /** A plan with these trims that learns one rear cell from this lambda. */
    private VeApplyPlan plan(double[][][] trims, double rearLambda) {
        List<VeAutotune> tunes = new ArrayList<>();
        tunes.add(VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0))));
        tunes.add(VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(1))));
        for (int i = 0; i < VeAutotuneTestModel.FULL_FRAMES; i++) {
            tunes.get(0).sample(frame(METRIC, 2000, 50, rearLambda, 1.0), true);
        }
        return new VeApplyPlan(image, tunes, trims, new boolean[]{true, true}, VeOldLimits.LIMITS);
    }

    private VeApplySequence move(FakeEcu ecu, double[][][] trims, boolean overwrite) {
        VeApplyPlan plan = plan(trims, 1.03 / 1.06);
        VeApplySequence sequence = new VeApplySequence(plan.movePlan(trims), plan.learnedCells(), false, overwrite,
            ecu);
        sequence.start(0);
        return sequence;
    }

    private VeTrimMove.Plan movePlan(double[][][] trims) {
        return plan(trims, 1.03 / 1.06).movePlan(trims);
    }

    private static boolean zero(double[][][] trims) {
        return VeTrimMove.within(trims, 0);
    }

    @Test
    void aPlanWithoutTrimsIsWrittenAndConfirmed() {
        VeApplyPlan plan = plan(null, 1.1);
        assertFalse(plan.movesTrims);
        FakeEcu ecu = new FakeEcu(image, null);
        ecu.manual = true;
        VeApplySequence sequence = new VeApplySequence(plan, ecu);
        sequence.start(0);
        assertEquals(VeApplySequence.Phase.SENDING, sequence.phase());
        assertEquals("Manual write mode: press Write to ECU in Tuning to send the new VE to the ECU. Undo in Tuning "
            + "cancels the Apply.", sequence.message());
        ecu.write();
        sequence.tick(1);
        assertEquals(APPLIED, sequence.phase());
        assertTrue(sequence.message().startsWith("Applied 1 cell to the ECU."), sequence.message());
        assertEquals(0, ecu.reads);
        assertEquals(0, ecu.resets);
        assertTrue(sequence.wrote(ecu.working));
    }

    @Test
    void aPlanWithoutTrimsThatIsChangedBeforeItLandsStops() {
        VeApplyPlan plan = plan(null, 1.1);
        FakeEcu ecu = new FakeEcu(image, null);
        ecu.upload = false;
        VeApplySequence sequence = new VeApplySequence(plan, ecu);
        sequence.start(0);
        ecu.undoTo(image);
        sequence.tick(1);
        assertEquals(FAILED, sequence.phase());
        FakeEcu refusing = new FakeEcu(image, null);
        refusing.editsAllowed = false;
        VeApplySequence refused = new VeApplySequence(plan, refusing);
        refused.start(0);
        assertEquals(FAILED, refused.phase());
        assertTrue(refused.message().startsWith("Tuning did not take the new VE, so nothing changed."));
    }

    @Test
    void aBridgingMoveGoesInBetweenThenClearThenTarget() {
        VeTrimMove.Plan plan = movePlan(TRIMS);
        assertTrue(plan.bridges());
        FakeEcu ecu = new FakeEcu(image, FakeEcu.copy(TRIMS));
        VeApplySequence sequence = move(ecu, TRIMS, false);
        assertEquals(APPLIED, sequence.phase(), sequence.message());
        assertEquals(2, ecu.edits);
        assertEquals(1, ecu.resets);
        assertArrayEquals(plan.between, plan.ve(ecu.ramAtReset), "cleared on the in-between VE");
        assertArrayEquals(plan.target, plan.ve(ecu.ram));
        assertTrue(zero(ecu.trims));
        assertEquals(2, ecu.editGroups.size());
        assertSame(ecu.editGroups.get(0), ecu.editGroups.get(1), "one undo step");
        // Whether the engine runs yet changes after the move: the line does not ask to start it.
        assertTrue(sequence.message().startsWith("Applied 1 cell to the ECU, with the learned trims moved into the VE "
            + "and cleared. Not burned yet"), sequence.message());
    }

    @Test
    void aMoveWhoseTargetIsNowhereBelowTheOldVeWritesOnceThenClears() {
        double[][][] positive = {trims(0.06), trims(0.02)};
        assertFalse(movePlan(positive).bridges());
        FakeEcu ecu = new FakeEcu(image, FakeEcu.copy(positive));
        VeApplySequence sequence = move(ecu, positive, false);
        assertEquals(APPLIED, sequence.phase(), sequence.message());
        assertEquals(1, ecu.edits);
        assertEquals(1, ecu.resets);
        assertArrayEquals(movePlan(positive).target, movePlan(positive).ve(ecu.ramAtReset));
    }

    @Test
    void aMoveThatOnlyTakesFuelOutClearsFirstOnTheOldVe() {
        double[][][] negative = {trims(-0.04), trims(-0.02)};
        VeTrimMove.Plan plan = movePlan(negative);
        assertArrayEquals(plan.old, plan.between, "no cell goes up: the in-between VE is the old one");
        FakeEcu ecu = new FakeEcu(image, FakeEcu.copy(negative));
        VeApplySequence sequence = move(ecu, negative, false);
        assertEquals(APPLIED, sequence.phase(), sequence.message());
        assertEquals(1, ecu.edits);
        assertArrayEquals(plan.old, plan.ve(ecu.ramAtReset));
        assertArrayEquals(plan.target, plan.ve(ecu.ram));
    }

    @Test
    void theEngineRunningStopsBeforeEveryWriteAndCommand() {
        FakeEcu ecu = new FakeEcu(image, FakeEcu.copy(TRIMS));
        ecu.running = true;
        VeApplySequence sequence = move(ecu, TRIMS, false);
        assertEquals(FAILED, sequence.phase());
        assertEquals(0, ecu.edits);
        assertEquals("The engine is running, or there is no fresh live data (the ignition may be off), so moving the "
            + "learned trims stopped. The ECU runs the VE from before Apply, and the learned trims still count on top: "
            + "fuel is as before Apply. Stop the engine, leave the ignition on and press Apply to ECU again to finish.",
            sequence.message());

        // Started after the in-between VE was sent, before the trims are cleared.
        FakeEcu later = new FakeEcu(image, FakeEcu.copy(TRIMS));
        later.upload = false;
        VeApplySequence next = move(later, TRIMS, false);
        assertEquals(1, later.edits);
        later.write();
        later.running = true;
        next.tick(1);
        assertEquals(FAILED, next.phase());
        assertEquals(0, later.resets);
        assertTrue(next.message().contains("The ECU runs the in-between VE (in every cell the larger of the old and the "
            + "new value), and the learned trims still count on top: no cell gets less fuel than before Apply, some "
            + "get more."), next.message());
        assertFalse(next.message().contains("may run lean"), "nothing was cleared: a key cycle changes nothing");
    }

    /**
     * No fresh live data may be the ignition switched off: the clear was in RAM only, and after the power-up the ECU
     * runs its burned VE with its stored trims, which Tuning takes on the reconnect. Nothing about cleared trims is
     * stated as fact.
     */
    @Test
    void staleDataAfterTheClearLeavesTheTrimsUnknownAndSaysWhatAKeyCycleBrings() {
        FakeEcu ecu = new FakeEcu(image, FakeEcu.copy(TRIMS));
        ecu.upload = false;
        VeApplySequence sequence = move(ecu, TRIMS, false);
        ecu.write();
        sequence.tick(1);
        assertEquals(1, ecu.resets);
        assertEquals(VeApplySequence.Phase.SENDING, sequence.phase(), "the target VE is out");
        ecu.write();
        ecu.running = true;
        sequence.tick(2);
        assertEquals(FAILED, sequence.phase());
        assertFalse(sequence.message().contains("trims are cleared"), sequence.message());
        assertTrue(sequence.message().contains("The ECU runs the new VE, and it is not known whether the learned trims "
            + "still count: cells that had a trim may get less fuel than before Apply."), sequence.message());
        // A key cycle does not bring back the trims from before for sure: the ECU may have saved the cleared ones.
        assertTrue(sequence.message().endsWith(VeApplySequence.KEY_CYCLE), sequence.message());
        assertTrue(sequence.message().contains("unless it saved the cleared ones"), sequence.message());
    }

    /** After an Apply without trims, an Undo in Tuning brings the old VE back: the Apply line says so, and a Redo. */
    @Test
    void anApplyWithoutTrimsSaysWhenAnUndoBringsTheOldVeBack() {
        VeApplyPlan learned = plan(null, 1.03 / 1.06);
        assertFalse(learned.movesTrims);
        FakeEcu ecu = new FakeEcu(image, null);
        VeApplySequence sequence = new VeApplySequence(learned, ecu);
        sequence.start(0);
        assertEquals(APPLIED, sequence.phase(), sequence.message());
        String applied = sequence.message();
        assertTrue(applied.startsWith("Applied 1 cell to the ECU. Not burned yet"), applied);
        ConfigurationImage redo = ecu.working;
        ecu.undoTo(image);
        assertTrue(sequence.tuneChanged(ecu.working));
        assertEquals(VeApplySequence.UNDONE, sequence.message());
        ecu.undoTo(redo);
        assertTrue(sequence.tuneChanged(ecu.working));
        assertEquals(applied, sequence.message());
        assertFalse(sequence.tuneChanged(ecu.working), "nothing new");

        // Burned, then Undo and Redo: the Redo brings back the burned VE.
        sequence.burned(ecu.working);
        assertEquals(VeApplySequence.BURNED, sequence.message());
        ecu.undoTo(image);
        assertTrue(sequence.tuneChanged(ecu.working));
        ecu.undoTo(redo);
        assertTrue(sequence.tuneChanged(ecu.working));
        assertEquals(VeApplySequence.BURNED, sequence.message());
        // The old VE burned after the Undo: the Redo's VE is not burned any more.
        ecu.undoTo(image);
        sequence.tuneChanged(ecu.working);
        sequence.burned(ecu.working);
        ecu.undoTo(redo);
        sequence.tuneChanged(ecu.working);
        assertEquals(applied, sequence.message());
    }

    /** An upload that does not land within the answer time says so, and that Undo in Tuning cancels the Apply. */
    @Test
    void aSlowPlainUploadSaysWhatToCheck() {
        FakeEcu ecu = new FakeEcu(image, null);
        ecu.upload = false;
        VeApplySequence sequence = new VeApplySequence(plan(null, 1.1), ecu);
        sequence.start(0);
        assertEquals("Sending the new VE to the ECU.", sequence.message());
        sequence.tick(VeApplySequence.ANSWER_SECONDS + 1);
        assertEquals("The new VE has not reached the ECU yet. Check the connection and Tuning's upload status. Undo in "
            + "Tuning cancels the Apply.", sequence.message());
        ecu.write();
        sequence.tick(VeApplySequence.ANSWER_SECONDS + 2);
        assertEquals(APPLIED, sequence.phase());
    }

    /**
     * A mix of the in-between and the new VE with the trims cleared holds no cell below the target, and a mix of the
     * old and the in-between VE with the trims on top none below the fuel before: the stop says so, not lean.
     */
    @Test
    void aMixIsWordedByTheCellsItHolds() {
        VeTrimMove.Plan plan = movePlan(TRIMS);
        assertTrue(plan.bridges());
        // Rear cells go up (positive trim: in-between = target), front cells down (negative trim: in-between = old).
        byte[][] betweenAndTarget = {plan.between[0].clone(), halves(plan.between[1], plan.target[1])};
        byte[][] oldAndBetween = {halves(plan.old[0], plan.between[0]), plan.old[1].clone()};
        byte[][] oldAndTarget = {plan.old[0].clone(), plan.target[1].clone()};
        assertEquals(VeTrimMove.Ve.MIXED, plan.kind(betweenAndTarget));
        assertEquals(VeTrimMove.Ve.MIXED, plan.kind(oldAndBetween));
        assertEquals(VeTrimMove.Ve.MIXED, plan.kind(oldAndTarget));
        assertFalse(plan.someCell(betweenAndTarget, plan.old, plan.between));
        assertFalse(plan.someCell(oldAndBetween, plan.target, plan.between));
        assertTrue(plan.someCell(oldAndTarget, plan.old, plan.between));
        assertTrue(plan.someCell(oldAndTarget, plan.target, plan.between));

        String cleared = stoppedWith(plan, betweenAndTarget, new double[][][]{trims(0), trims(0)});
        assertTrue(cleared.contains("The ECU runs a mix of the old, in-between and new VE, and the learned trims are "
            + "cleared: no cell gets less fuel than planned, some get more."), cleared);
        String counting = stoppedWith(plan, oldAndBetween, FakeEcu.copy(TRIMS));
        assertTrue(counting.contains("The ECU runs a mix of the old, in-between and new VE, and the learned trims "
            + "still count on top: no cell gets less fuel than before Apply, some get more."), counting);
        String lean = stoppedWith(plan, oldAndTarget, new double[][][]{trims(0), trims(0)});
        assertTrue(lean.contains("cells that still hold the VE from before Apply and had a positive trim get less fuel "
            + "than planned."), lean);
        String leanCounting = stoppedWith(plan, oldAndTarget, FakeEcu.copy(TRIMS));
        assertTrue(leanCounting.contains("cells whose VE goes down and that have a negative trim get less fuel than "
            + "planned."), leanCounting);
    }

    /** The first half of the table from one, the rest from the other, as a half-landed upload. */
    private static byte[] halves(byte[] first, byte[] rest) {
        byte[] table = rest.clone();
        System.arraycopy(first, 0, table, 0, table.length / 2);
        return table;
    }

    /** The message of a move of the plan that finds this VE and these trims and is stopped by manual write mode. */
    private String stoppedWith(VeTrimMove.Plan plan, byte[][] ve, double[][][] trims) {
        ConfigurationImage mixed = image.clone();
        plan.write(mixed, ve);
        FakeEcu ecu = new FakeEcu(mixed, trims);
        ecu.manual = true;
        VeApplySequence sequence = new VeApplySequence(plan, 1, false, false, ecu);
        sequence.start(0);
        assertEquals(FAILED, sequence.phase());
        assertEquals(0, ecu.edits);
        return sequence.message();
    }

    @Test
    void manualWriteModeStops() {
        FakeEcu ecu = new FakeEcu(image, FakeEcu.copy(TRIMS));
        ecu.manual = true;
        VeApplySequence sequence = move(ecu, TRIMS, false);
        assertEquals(FAILED, sequence.phase());
        assertEquals(0, ecu.edits);
        assertTrue(sequence.message().startsWith("Tuning is in manual write mode, so moving the learned trims "
            + "stopped."), sequence.message());
        assertTrue(sequence.message().endsWith(VeApplySequence.MANUAL + ", keep the engine stopped and press Apply to "
            + "ECU again to finish."), sequence.message());
    }

    @Test
    void trimsThatCannotBeReadOrMayStillLoadStopAndChangeNothing() {
        FakeEcu failing = new FakeEcu(image, FakeEcu.copy(TRIMS));
        failing.readWorks = false;
        VeApplySequence sequence = move(failing, TRIMS, false);
        assertEquals(FAILED, sequence.phase());
        assertEquals(0, failing.edits);
        assertTrue(sequence.message().startsWith("The ECU's learned trims could not be read, so moving"),
            sequence.message());
        for (VeLtftTrims.Load load : new VeLtftTrims.Load[]{VeLtftTrims.Load.PENDING, VeLtftTrims.Load.UNPROVEN}) {
            FakeEcu loading = new FakeEcu(image, FakeEcu.copy(TRIMS));
            loading.load = load;
            VeApplySequence stopped = move(loading, TRIMS, false);
            assertEquals(FAILED, stopped.phase());
            assertEquals(0, loading.edits);
            assertTrue(stopped.message().contains(load == VeLtftTrims.Load.PENDING ? "still loading"
                : "cannot tell whether the ECU still loads its stored learned trims later"), stopped.message());
        }
    }

    @Test
    void aLostAnswerStopsAtTheOneDeadlineAndSaysTheTrimsAreUnknown() {
        FakeEcu ecu = new FakeEcu(image, FakeEcu.copy(TRIMS));
        ecu.resetAnswers = false;
        VeApplySequence sequence = move(ecu, TRIMS, false);
        assertEquals(VeApplySequence.Phase.CLEARING, sequence.phase());
        sequence.tick(VeTrimMove.SECONDS - 1);
        assertEquals(VeApplySequence.Phase.CLEARING, sequence.phase());
        sequence.tick(VeTrimMove.SECONDS + 1);
        assertEquals(FAILED, sequence.phase());
        assertEquals(1, ecu.resets);
        assertTrue(sequence.message().contains("in-between VE (in every cell the larger of the old and the new value), "
            + "and it is not known whether the learned trims still count: if they are the moved ones or cleared, no "
            + "cell gets less fuel than before Apply or than planned."), sequence.message());
    }

    @Test
    void anUploadThatNeverLandsStopsAtTheDeadline() {
        FakeEcu ecu = new FakeEcu(image, FakeEcu.copy(TRIMS));
        ecu.upload = false;
        VeApplySequence sequence = move(ecu, TRIMS, false);
        sequence.tick(5);
        assertEquals(VeApplySequence.Phase.SENDING, sequence.phase());
        sequence.tick(VeTrimMove.SECONDS + 0.5);
        assertEquals(FAILED, sequence.phase());
        assertTrue(sequence.message().startsWith("The ECU did not finish in time"), sequence.message());
        assertTrue(sequence.message().contains("The ECU runs the VE from before Apply, and the learned trims still "
            + "count on top: fuel is as before Apply."), sequence.message());
    }

    @Test
    void aResetThatDoesNotClearStopsAfterOneClearAndSaysSo() {
        FakeEcu ecu = new FakeEcu(image, FakeEcu.copy(TRIMS));
        ecu.resetClears = false;
        VeApplySequence sequence = move(ecu, TRIMS, false);
        assertEquals(FAILED, sequence.phase());
        assertEquals(1, ecu.resets, "no second clear");
        assertTrue(sequence.message().startsWith("The ECU still showed the learned trims after the command that clears "
            + "them, so moving the learned trims stopped."), sequence.message());
        assertTrue(sequence.message().contains("the learned trims still count on top: no cell gets less fuel than "
            + "before Apply, some get more."), sequence.message());
        assertTrue(sequence.message().endsWith("Pressing again would only repeat that. Check the learned trims in Tuning "
            + "(Long term fuel trim) and clear them there; then keep the engine stopped and press Apply to ECU again to "
            + "finish."), sequence.message());
    }

    /**
     * [tag:ve_trim_load] Nearly every power-up with an SD card sets ltftLoadError and loads the stored trims late. The
     * first read proves them loaded; the move's own clear zeroes trims and hits, which must not make them unproven.
     */
    @Test
    void aLateLoadProvenAtTheFirstReadStaysProvenAfterTheClear() {
        FakeEcu ecu = new FakeEcu(image, FakeEcu.copy(TRIMS));
        java.util.Map<String, Double> boot = new java.util.HashMap<>();
        boot.put(VeLtftTrims.LOAD_PENDING, 0.0);
        boot.put(VeLtftTrims.LOAD_ERROR, 1.0);
        boot.put(VeLtftTrims.SD_PRESENT, 1.0);
        boot.put(VeLtftTrims.HITS, 0.0);
        VeLtftTrims.Proof proof = new VeLtftTrims.Proof();
        ecu.loads = read -> proof.load(boot, read, ecu.connection);
        VeApplySequence sequence = move(ecu, TRIMS, false);
        assertEquals(APPLIED, sequence.phase(), sequence.message());
        assertTrue(zero(ecu.trims));
        assertEquals(1, ecu.resets);
    }

    @Test
    void theBurnOfAPlainApplyKeepsItsVe() throws IniParsingException {
        List<VeAutotune> tunes = new ArrayList<>();
        ConfigurationImage plain = VeAutotuneTestModel.image(METRIC);
        tunes.add(VeOldLimits.tune(new VeAutotune(ini, plain, ini.getVeAnalyzeMaps().get(0))));
        for (int i = 0; i < VeAutotuneTestModel.FULL_FRAMES; i++) {
            tunes.get(0).sample(frame(METRIC, 2000, 50, 1.03, 1.0), true);
        }
        VeApplyPlan noTrims = new VeApplyPlan(plain, tunes, null, new boolean[]{true}, VeOldLimits.LIMITS);
        FakeEcu ecu = new FakeEcu(plain, TRIMS);
        VeApplySequence sequence = new VeApplySequence(noTrims, ecu);
        sequence.start(0);
        assertEquals(APPLIED, sequence.phase());
        sequence.burned(plain);
        assertTrue(sequence.message().startsWith("Applied 1 cell to the ECU. Not burned yet"), "another VE was burned");
        sequence.burned(ecu.working.clone());
        assertEquals(VeApplySequence.BURNED, sequence.message());
        assertEquals(0, ecu.resets);
        assertEquals(0, ecu.saves);
    }

    @Test
    void aReconnectStopsWithTheTrimsUnknown() {
        FakeEcu ecu = new FakeEcu(image, FakeEcu.copy(TRIMS));
        ecu.upload = false;
        VeApplySequence sequence = move(ecu, TRIMS, false);
        ecu.connection = new Object();
        ecu.write();
        sequence.tick(1);
        assertEquals(FAILED, sequence.phase());
        assertEquals(0, ecu.resets);
        assertTrue(sequence.message().startsWith("The connection to the ECU was lost or changed"), sequence.message());
        assertTrue(sequence.message().contains("it is not known whether the learned trims still count"));
    }

    @Test
    void aHandEditStopsAndFinishingWritesOverItWhenChosen() {
        FakeEcu ecu = new FakeEcu(image, FakeEcu.copy(TRIMS));
        ecu.upload = false;
        VeTrimMove.Plan plan = movePlan(TRIMS);
        VeApplySequence sequence = move(ecu, TRIMS, false);
        // The operator edits a cell before the in-between VE has landed.
        int rear = VeOldLimits.tune(new VeAutotune(ini, image, ini.getVeAnalyzeMaps().get(0))).ve.field.getOffset();
        ecu.edit(edited -> edited.getContent()[rear] ^= 0x10);
        ecu.write();
        sequence.tick(1);
        assertEquals(FAILED, sequence.phase());
        assertTrue(sequence.message().startsWith("The VE tables or the learned trims were changed outside VE Autotune"),
            sequence.message());
        assertEquals(0, ecu.resets);
        ecu.upload = true;
        VeApplySequence finish = new VeApplySequence(plan, 1, false, true, ecu);
        finish.start(2);
        assertEquals(APPLIED, finish.phase(), finish.message());
        assertArrayEquals(plan.target, plan.ve(ecu.ram));
        assertTrue(zero(ecu.trims));
    }

    @Test
    void anUndoAfterDoneIsFinishedWithTheSamePlan() {
        FakeEcu ecu = new FakeEcu(image, FakeEcu.copy(TRIMS));
        VeTrimMove.Plan plan = movePlan(TRIMS);
        assertEquals(APPLIED, move(ecu, TRIMS, false).phase());
        ecu.undoTo(image);
        VeTrimDebt record = new VeTrimDebt(plan.old, TRIMS, plan.target, plan.between);
        assertEquals(VeTrimDebt.Check.LOST, record.check(plan.ve(ecu.ram), ecu.trims));
        VeApplySequence again = new VeApplySequence(plan, 0, true, false, ecu);
        again.start(10);
        assertEquals(APPLIED, again.phase(), again.message());
        assertEquals(VeApplySequence.MOVED_FOR_LIVE, again.message());
        assertArrayEquals(plan.target, plan.ve(ecu.ram));
        assertEquals(1, ecu.resets, "no second clear");
    }

    @Test
    void trimsOtherThanTheMovedOnesStopWithoutAWrite() {
        FakeEcu ecu = new FakeEcu(image, new double[][][]{trims(0.10), trims(0.02)});
        VeApplySequence sequence = move(ecu, TRIMS, false);
        assertEquals(FAILED, sequence.phase());
        assertEquals(0, ecu.edits);
        assertTrue(sequence.message().contains("with learned trims that are neither the moved ones nor cleared"),
            sequence.message());
        assertTrue(Arrays.asList(sequence.message().split("\\. ")).contains("Keep the engine stopped and press Apply "
            + "to ECU again to finish."), sequence.message());
    }
}
