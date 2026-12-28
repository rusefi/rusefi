package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.DoubleSupplier;

/**
 * Carries a {@link LiveSession} to the ECU, driven by {@link #tick} on one thread (the EDT in the console). One
 * write is in flight at a time: the next is sent only after the ECU's RAM holds the last one. All writes of one
 * session share one undo step in Tuning. Nothing is burned.
 * <p>
 * The session's decisions ({@link LiveSession#next}) go out at most every {@link #WRITE_INTERVAL}, with everything
 * due then in both tables; additions wait for an upload only while it is a write of flagged readings alone
 * ([tag:ve_reversion_adds_fuel]), and the decisions' pace then counts from when they first became due. In live tuning
 * no table counts a hold of the averaged point for this ({@link Autotune#averageHold} is a test seam that nothing in
 * the console sets; the ECU's tuning detector pauses its corrections after each write). Only under that seam
 * ([tag:ve_hold_average], {@code between()}) fuel that only such a hold makes due ({@link LiveSession#averaged})
 * goes out in between, at most every {@link #WRITE_INTERVAL} per table; from the first such write on the tables stop
 * sharing the one-second wait, each table gets fuel added at most every {@link #WRITE_INTERVAL} after its own last
 * addition, fuel is taken out of a table only {@link #WRITE_INTERVAL} after the last write of any kind to it, and
 * additions due while a write is on its way go out together once the ECU holds it ({@link LiveSession#stillAdding},
 * each with the VE its data asks for then; a tick that pauses or holds writing drops them). In between, a clean
 * addition due in a high-load row goes out on the next tick with no write in flight
 * ([tag:ve_high_load_addition_now], {@link LiveSession#highLoadAdding}): such a write moves no pace, and fuel comes
 * out of the cells it changed only {@link #WRITE_INTERVAL} after it. A tick on which the decisions may go sends them
 * first, so these writes hold a decision back by at most one upload.
 * <p>
 * Writing stops for good when the working tune's VE is not what this session wrote and the caller did not hand the
 * edit over ({@link #tookEdit}), when Tuning takes no edits, or when the ECU does not confirm a write in time; that
 * time does not run while Tuning sends nothing (manual write mode, a tune review) and starts again after. It pauses
 * while the connection is lost, in manual write mode, while the ECU's RAM differs from the working tune (with
 * {@link #EDIT_IN_TRANSIT} while the caller says Tuning still sends an edit of the operator's), and while the caller
 * holds it; it goes on by itself once all of that is right again.
 * <p>
 * [tag:ve_keep_armed] With a {@link KeepArmed} set, a tick that sends nothing, has nothing on its way and no fuel to
 * add, while writing or paused, lets it re-send one unchanged rear-table cell, so that the ECU's tuning detector keeps
 * suspending until Stop. It moves no pace and no queue of this writer, and a write due while it is on its way goes out
 * as usual: Tuning's upload waits for that one small request on the link at most.
 */
final class LiveWriter {
    enum State {
        /** Writing: cells are sent when due. Whether the VE needs a Burn is the caller's to say. */
        RUNNING,
        /** A write is on its way to the ECU's RAM. */
        UPLOADING,
        /** Not writing for now; goes on by itself. */
        PAUSED,
        /** Not writing any more; Start begins a new session. */
        STOPPED,
        /** The starting VE is on its way back to the ECU. */
        RESTORING,
        RESTORED
    }

    static final String MANUAL_PAUSE = "Paused: Tuning is in Manual write mode. Switch it back to Auto to go on.";
    /** A tune review is open in Tuning: it takes no edit and sends none until the review closes. */
    static final String REVIEW_PAUSE = "Paused: a tune review is open in Tuning. Live writing goes on when it closes.";
    /**
     * Tuning still sends an edit the operator made to the ECU; given by the caller as the hold while that edit is on
     * its way, for at most {@link #CONFIRM_SECONDS}.
     */
    static final String EDIT_IN_TRANSIT = "Paused: Tuning is sending your edit to the ECU.";

    /**
     * VE cells were edited outside live tuning (by hand in Tuning, or Undo): the working tune's VE is what the ECU is to
     * hold from now on, a write in flight included, and the edited cells start from the operator's value
     * ({@link LiveSession#handEdited}).
     * @return the VE this session expected before, in {@link LiveSession#veBytes} order; null when nothing was taken
     */
    @Nullable
    byte[][] tookEdit(@Nullable ConfigurationImage working) {
        byte[][] before = expected;
        byte[][] now = session.veBytes(working);
        if (stopped || before == null || now == null) {
            return null;
        }
        session.handEdited(before, working);
        expected = now;
        return before;
    }

    /**
     * What the session's tables hold of {@code bytes}, the VE this session expects (in {@link LiveSession#veBytes}
     * order): the tables take a write once the ECU's RAM holds it, so where the write still on its way changed a byte
     * that is still as it wrote it, the byte from before that write.
     */
    byte[][] withoutFlight(byte[][] bytes) {
        if (!inFlight || flightBefore == null || flightAfter == null || flightBefore.length != bytes.length) {
            return bytes;
        }
        byte[][] held = new byte[bytes.length][];
        for (int t = 0; t < bytes.length; t++) {
            held[t] = bytes[t] == null ? null : bytes[t].clone();
            if (held[t] == null || flightBefore[t] == null || flightAfter[t] == null
                    || flightBefore[t].length != held[t].length || flightAfter[t].length != held[t].length) {
                continue;
            }
            for (int i = 0; i < held[t].length; i++) {
                if (flightAfter[t][i] != flightBefore[t][i] && held[t][i] == flightAfter[t][i]) {
                    held[t][i] = flightBefore[t][i];
                }
            }
        }
        return held;
    }

    /** Puts the VE of the session's last write that the ECU took into this image. */
    void restoreLastTaken(ConfigurationImage image) {
        if (expected != null) {
            session.restore(image, withoutFlight(expected));
        }
    }

    /** Least time between two writes. */
    static final double WRITE_INTERVAL = LiveSession.WRITE_INTERVAL;
    /** A write the ECU's RAM does not hold after this long stops live writing. */
    static final double CONFIRM_SECONDS = 10;

    final LiveSession session;
    private final ApplySequence.Ecu ecu;
    /** All edits of this session form one undo step in Tuning. */
    private final Object group = new Object();
    private State state;
    private String message;
    @Nullable
    private Object connection;
    /** The VE of every table this session last put into the working tune. */
    private byte[][] expected;
    /** A write was sent and its confirmation is still due, also after Stop. */
    private boolean inFlight;
    /**
     * [tag:ve_reversion_adds_fuel] The write in flight holds only additions the flagged readings made due
     * ({@link LiveSession.Write#flaggedOnly}): additions due meanwhile wait for it also where no table counts the
     * averaged hold.
     */
    private boolean inFlightFlaggedOnly;
    private boolean stopped;
    /** The write in flight is Restore's. */
    private boolean restoring;
    private double sentAt = Double.NEGATIVE_INFINITY;
    /** When the write in flight was sent, whatever its pace ([tag:ve_reversion_adds_fuel]). */
    private double uploadedAt = Double.NEGATIVE_INFINITY;
    /**
     * From when the ECU has {@link #CONFIRM_SECONDS} to take the write in flight: when it was sent, or the first tick
     * after Tuning sent nothing for a while (a tune review, manual write mode).
     */
    private double confirmFrom = Double.NEGATIVE_INFINITY;
    /** Tuning sent nothing on the newest tick with a write in flight, so the time to confirm it did not run. */
    private boolean confirmHeld;
    /** When the newest write {@link LiveSession#next} made was sent, while the tables share the wait. */
    private double decidedAt = Double.NEGATIVE_INFINITY;
    /** A write that only an averaged hold made due went out: from then on each table keeps its own pace. */
    private boolean apart;
    /** Per table, when the newest write that added fuel to it was sent. */
    private final double[] addedAt;
    /** Per table, when the newest write that changed it was sent. */
    private final double[] writtenAt;
    /**
     * Fuel additions that would have gone out while the write in flight was on its way, newest per cell; they go out
     * once it is confirmed. Only ticks in flight keep them: every other tick sends or drops them.
     */
    @Nullable
    private LiveSession.Write waiting;
    /**
     * When {@link #waiting} was first due: a write that sends it counts its wait from then, so an upload in flight
     * does not move a table's pace.
     */
    private double waitingSince = Double.NaN;
    /**
     * [tag:ve_reversion_adds_fuel] Without the averaged hold: per cell of {@link #waiting} ({@link #key}), when it was
     * first due on clean data; NaN while it waited on flagged readings alone. The write that sends the clean ones counts
     * its pace from the first of them.
     */
    private Map<String, Double> queuedSince = new HashMap<>();
    /** [tag:ve_keep_armed] The write in flight changes the rear table's bytes, so the ECU gets it there. */
    private boolean flightTouchesRear;
    /** The write in flight; null when none is. */
    @Nullable
    private LiveSession.Write flight;
    /** The VE expected before and after the live write in flight was sent; null for Restore's. */
    @Nullable
    private byte[][] flightBefore;
    @Nullable
    private byte[][] flightAfter;
    /**
     * [tag:ve_restore_drops_data] The VE the live write Restore dropped while it was on its way was to give the ECU;
     * null when none was.
     */
    @Nullable
    private byte[][] dropped;

    /** When the newest tick ran, on the caller's clock. */
    private double tickedAt = Double.NaN;

    /** For tests: when the newest tick ran. */
    double tickedAtForUnitTest() {
        return tickedAt;
    }

    /** For tests: the moment the decisions' pace counts from. */
    double sentAtForUnitTest() {
        return sentAt;
    }

    /** For tests: when the newest write that added fuel to the table on clean data was sent. */
    double addedAtForUnitTest(int table) {
        return addedAt[table];
    }

    /** The additions waiting for the write in flight, for tests. */
    @Nullable
    LiveSession.Write waitingForUnitTest() {
        return waiting;
    }

    /** For tests: these additions wait for the write in flight, first due at {@code since}. */
    void waitForUnitTest(LiveSession.Write write, double since) {
        waiting = write;
        waitingSince = since;
    }

    /**
     * For tests: the tables keep their own pace from Start, as after the first write that only an averaged hold made
     * due.
     */
    void apartForUnitTest() {
        apart = true;
    }

    /** For tests: the tables keep their own pace. */
    boolean tablesApartForUnitTest() {
        return apart;
    }

    private String restoredText = "";

    /** [tag:ve_keep_armed] Keeps the ECU's tuning detector suspending; null for none. */
    @Nullable
    private KeepArmed keepArmed;

    /** [tag:ve_keep_armed] Sets what keeps the ECU's tuning detector suspending in this session; before {@link #start}. */
    void keepArmed(@Nullable KeepArmed keepArmed) {
        this.keepArmed = keepArmed;
    }

    /** [tag:ve_keep_armed] What keeps the ECU's tuning detector suspending in this session; null for none. */
    @Nullable
    KeepArmed keepArmed() {
        return keepArmed;
    }

    LiveWriter(LiveSession session, ApplySequence.Ecu ecu) {
        this.session = session;
        this.ecu = ecu;
        addedAt = new double[session.tunes.size()];
        Arrays.fill(addedAt, Double.NEGATIVE_INFINITY);
        writtenAt = addedAt.clone();
    }

    void start(double now) {
        connection = ecu.connection();
        expected = session.veBytes(ecu.working());
        if (keepArmed != null) {
            keepArmed.started(now);
        }
        state = State.RUNNING;
        message = running();
        if (expected == null || connection == null) {
            stop("The ECU is not connected, so live tuning did not start.");
        }
    }

    State state() {
        return state;
    }

    String message() {
        return message;
    }

    /** A write is on its way to the ECU and not confirmed yet. */
    boolean inFlight() {
        return inFlight;
    }

    /** Only the upload being confirmed counts, even if another change is already due. */
    double pendingVe(int bank, int row, int column) {
        if (inFlight && flight != null) {
            for (LiveSession.Change change : flight.changes) {
                if (change.table == bank && change.row == row && change.col == column) {
                    return change.newVe;
                }
            }
        }
        return Double.NaN;
    }

    /** Writing may still go on, now or after a pause. */
    boolean active() {
        return !stopped;
    }

    /** The working tune holds what this session wrote last, with the rest of the tune as given. */
    boolean holdsLastWrite(@Nullable ConfigurationImage image) {
        return expected != null && Arrays.deepEquals(session.veBytes(image), expected);
    }

    /** {@link #tick(double, DoubleSupplier, double[], String)} with one judged time for every table. */
    void tick(double now, DoubleSupplier since, double judged, @Nullable String hold) {
        tick(now, since, everyTable(judged), hold);
    }

    /**
     * @param now seconds on the caller's clock
     * @param since read after the ECU's RAM: the newest frame's time, from which on points ran with what the RAM
     *              holds now
     * @param judged per table, the time of the newest point that table judged, for when the engine went past a cell:
     *               each table's cells are decided on its own clock ([tag:ve_delay_per_table])
     * @param hold why writing must wait now, or null
     */
    void tick(double now, DoubleSupplier since, double[] judged, @Nullable String hold) {
        tickedAt = now;
        session.at(now);
        LiveSession.Write waited = waiting;
        double waitedSince = waitingSince;
        Map<String, Double> waitedQueued = queuedSince;
        waiting = null;
        waitingSince = Double.NaN;
        queuedSince = new HashMap<>();
        if (stopped && !inFlight) {
            return;
        }
        ConfigurationImage working = ecu.working();
        if (!Arrays.deepEquals(session.veBytes(working), expected)) {
            abort(session.holdsStart(working)
                ? "Live tuning stopped: Undo brought the starting VE back."
                : "Live tuning stopped: the VE tables were changed outside live tuning (an edit, Undo or a loaded "
                + "tune). Check them, then press Start to tune on from there.", since.getAsDouble());
            return;
        }
        Object current = ecu.connection();
        if (current == null) {
            if (keepArmed != null) {
                keepArmed.stop();
            }
            if (!stopped) {
                pause("The connection to the ECU was lost. Live writing goes on once the ECU is back and runs the tune "
                    + "from here.");
            }
            return;
        }
        boolean reconnected = connection != null && current != connection;
        connection = current;
        // Tuning sends no edit in manual write mode: nothing goes out, a write in flight is still taken in.
        boolean manual = ecu.manualWrite();
        ConfigurationImage ram = ecu.ram();
        boolean ramHolds = Arrays.deepEquals(session.veBytes(ram), expected);
        if (inFlight) {
            if (ramHolds) {
                inFlight = false;
                if (restoring) {
                    restoring = false;
                    // The tables follow the VE the ECU runs now.
                    session.restored(ram, since.getAsDouble(), dropped);
                    dropped = null;
                    state = State.RESTORED;
                    message = restoredText;
                    return;
                }
                session.confirmed(ram, since.getAsDouble());
                if (keepArmed != null && flightTouchesRear) {
                    // [tag:ve_keep_armed] The ECU took a write to the rear table: evidence that its suspend holds.
                    keepArmed.took(uploadedAt);
                }
                if (stopped) {
                    return;
                }
                state = State.RUNNING;
                message = running();
            } else if (manual || REVIEW_PAUSE.equals(hold)) {
                // Tuning sends nothing now: the ECU's time to take the write starts again once it may.
                confirmHeld = true;
            } else if (confirmHeld) {
                confirmHeld = false;
                confirmFrom = now;
            } else if (now - confirmFrom > CONFIRM_SECONDS) {
                abort(String.format(Locale.ROOT, "Live tuning stopped: the ECU did not take the last change "
                    + "within %.0f s. Check the connection and Tuning's upload status.", CONFIRM_SECONDS),
                    since.getAsDouble());
                return;
            }
            if (inFlight) {
                // An addition due now waits only for this write: it goes out once the ECU holds it, also when its
                // cell is no longer due by then. A hold drops what waits. Where no table counts the averaged hold only
                // a write of flagged readings alone keeps additions waiting ([tag:ve_reversion_adds_fuel]): without
                // it they would have gone out now.
                if (!stopped && !manual && hold == null && between()) {
                    waiting = session.join(adding(now, judged), waited);
                    waitingSince = waiting == null ? Double.NaN : waited == null ? now : waitedSince;
                } else if (!stopped && !manual && hold == null && inFlightFlaggedOnly) {
                    // The cells of the write in flight do not wait for it, each cell keeps the most fuel it was due
                    // with, and counts its wait from when it was first due on clean data.
                    waiting = larger(outsideFlight(adding(now, judged)), waited);
                    waitingSince = waiting == null ? Double.NaN : waited == null ? now : waitedSince;
                    if (waiting != null) {
                        for (LiveSession.Change change : waiting.changes) {
                            Double first = waitedQueued.get(key(change));
                            double dueSince;
                            if (first != null && !first.isNaN()) {
                                dueSince = first;
                            } else if (change.flagged) {
                                dueSince = Double.NaN;
                            } else if (first == null && waited != null
                                    && waited.changes.stream().anyMatch(c -> sameCell(c, change))) {
                                dueSince = waitedSince;
                            } else {
                                dueSince = now;
                            }
                            queuedSince.put(key(change), dueSince);
                        }
                    }
                }
                return;
            }
        }
        if (stopped) {
            return;
        }
        if (manual) {
            // [tag:ve_keep_armed] Not even a keep-armed write: Tuning sends nothing in manual write mode.
            if (keepArmed != null) {
                keepArmed.stop();
            }
            pause(MANUAL_PAUSE);
            return;
        }
        if (!ramHolds) {
            // An edit of the operator's that Tuning is still sending is no restart of the ECU.
            pause(EDIT_IN_TRANSIT.equals(hold) ? EDIT_IN_TRANSIT : reconnected || state == State.PAUSED
                ? "Paused: the ECU no longer runs the VE live tuning wrote; it may have restarted. Press Burn to ECU, "
                + "or Write to ECU in Tuning, or press Restore starting VE."
                : "Paused: the ECU does not run the working tune.");
            // [tag:ve_keep_armed] Still armed: it sends the bytes the console's copy of the RAM holds, which the link
            // compares again before they go out, and nothing of the session can go out meanwhile.
            keepArmed(now, ram, true);
            return;
        }
        if (hold != null) {
            pause(hold);
            // [tag:ve_keep_armed] A paused session keeps the ECU's suspend too: nothing can go out while it is held, so
            // fuel that waits keeps no keep-armed write back.
            keepArmed(now, ram, true);
            return;
        }
        state = State.RUNNING;
        message = running();
        LiveSession.Write write = null;
        // The additions that waited for the upload before: they count their wait from when they were first due.
        LiveSession.Write still = null;
        // Without the averaged hold: the decisions' part of the write, and when the first clean addition of it that
        // waited for an upload was due (NaN when none did).
        LiveSession.Write decided = null;
        double firstDue = Double.NaN;
        boolean decides = false;
        boolean averaged = false;
        // [tag:ve_high_load_addition_now] A write of clean high-load additions only, sent outside the decisions' pace.
        boolean outsidePace = false;
        if (!between()) {
            // Every paced write moves sentAt and writtenAt together, so settled only holds a removal back in a table
            // that a write which moved no pace changed less than WRITE_INTERVAL ago ([tag:ve_reversion_adds_fuel]).
            // Additions that waited for a write of flagged readings alone go out with the tick that sees the ECU hold
            // it, as if sent when they were first due: the decisions wait WRITE_INTERVAL from when the first clean one
            // was due. A cell both decided again and queued goes out with its queued change, at least the VE it was
            // queued with.
            still = session.queuedAdding(waited);
            firstDue = firstCleanDue(still, waitedQueued, waitedSince, now);
            double paceFrom = Double.isNaN(firstDue) ? sentAt : Math.max(sentAt, firstDue);
            decided = now - paceFrom < WRITE_INTERVAL ? null : session.next(judged, null, settled(now), false);
            write = session.join(still, decided);
            if (write == null && now - paceFrom < WRITE_INTERVAL) {
                // [tag:ve_high_load_addition_now] Between the decisions a clean high-load addition goes out at once.
                // Such a write moves no pace, and for when fuel may come out it counts only for the cells it changed
                // (LiveSession.sentOutsidePace), so it never makes a removal elsewhere wait. A tick on which the
                // decisions may go sends them first, so a stream of these writes holds a decision back by at most one
                // upload after its pace; a cell these writes add fuel to is not due for less at the same time.
                write = session.highLoadAdding(judged);
                outsidePace = write != null;
            }
        } else if (apart) {
            boolean[] free = free(now);
            still = session.stillAdding(waited, free);
            write = session.join(session.next(judged, free, settled(now), true), still);
        } else {
            // What waited for the upload goes out with the tick that sees the ECU hold it, a decision's or not. On a
            // tick between the decisions only an averaged hold can have made it due (the decisions' own additions
            // wait only where the decisions may go), so it counts as such a write.
            still = session.stillAdding(waited, null);
            if (decides(now)) {
                write = session.join(session.next(judged, null, settled(now), false), still);
                decides = write != null;
            } else {
                write = still;
                averaged = still != null && !still.flaggedOnly();
            }
            // [tag:ve_reversion_adds_fuel] Additions of flagged readings alone that an averaged hold made due are not
            // what the clean data would have sent: they do not set the tables apart.
            LiveSession.Write extra = session.averaged(judged, free(now));
            averaged |= extra != null && !extra.flaggedOnly();
            write = session.join(write, extra);
        }
        if (write == null) {
            keepArmed(now, ram, !richerDue(now, judged));
            return;
        }
        if (keepArmed != null) {
            // A keep-armed write still waiting for the link is not sent: the upload takes its place.
            keepArmed.writing();
        }
        byte[][] before = expected;
        if (!ecu.edit(write::apply, group)) {
            stop("Live tuning stopped: Tuning takes no edits now (a tune review or a firmware update).");
            return;
        }
        if (outsidePace) {
            session.sentOutsidePace(write);
        } else {
            session.sent(write);
        }
        double dueAt = between() ? still == null ? now : Math.min(now, waitedSince)
            : Double.isNaN(firstDue) ? now : Math.min(now, firstDue);
        // [tag:ve_reversion_adds_fuel] A write of additions only the flagged readings at high load made due is one the
        // clean data would not have sent: it moves no pace of the others (both tables share the decisions' pace), so
        // it makes no other write sooner or later than without it. Its own table still waits WRITE_INTERVAL before
        // fuel is taken out (writtenAt, settled). In a write with clean changes too only those move their table's
        // addition pace.
        boolean paced = !write.flaggedOnly() && !outsidePace;
        for (LiveSession.Change change : outsidePace ? Collections.<LiveSession.Change>emptyList()
                : write.changes) {
            writtenAt[change.table] = now;
            if (paced && !change.flagged && change.newVe > change.oldVe) {
                addedAt[change.table] = still != null && still.changes.stream().anyMatch(c -> c.table == change.table)
                    ? dueAt : now;
            }
        }
        expected = session.veBytes(ecu.working());
        // [tag:ve_keep_armed_rear_bytes] Tuning sends only the bytes that differ: a write touches the ECU's rear table
        // only where its rear bytes differ, not where a change of a rear cell rounds back to the bytes it had.
        flightTouchesRear = keepArmed != null && before != null && expected != null
            && !Arrays.equals(before[keepArmed.table], expected[keepArmed.table]);
        if (flightTouchesRear) {
            keepArmed.touched(now);
        }
        uploadedAt = now;
        confirmFrom = now;
        confirmHeld = false;
        // A write of removals that were due earlier and waited only for their table to settle after a write that moved
        // no pace counts its pace from when the last of them became due, when it would have gone out without that
        // write: the wait makes no later write wait longer. With the averaged hold a table can also be unsettled after
        // a write that moved the pace, so there the pace counts from now, as it did before.
        boolean deferred = !between() && write.changes.stream().allMatch(change -> !Double.isNaN(change.deferredSince));
        double due = write.changes.stream().mapToDouble(change -> change.deferredSince).max().orElse(now);
        if (paced) {
            // Where the decisions' pace is the only one (no table counts the averaged hold), additions that waited for
            // an upload count it from when they were first due, as they would have gone out then.
            sentAt = deferred ? Math.max(sentAt, Math.min(now, due)) : between() || decided != null ? now : dueAt;
        }
        if (decides && paced) {
            decidedAt = deferred ? Math.max(decidedAt, Math.min(dueAt, due)) : dueAt;
        }
        apart |= averaged && paced;
        inFlight = true;
        inFlightFlaggedOnly = write.flaggedOnly();
        flight = write;
        flightBefore = before;
        flightAfter = expected;
        state = State.UPLOADING;
    }

    /** The changes of {@code write} for cells the write in flight does not change; null when none is left. */
    @Nullable
    private LiveSession.Write outsideFlight(@Nullable LiveSession.Write write) {
        if (write == null || flight == null) {
            return write;
        }
        List<LiveSession.Change> changes = new ArrayList<>();
        for (LiveSession.Change change : write.changes) {
            if (flight.changes.stream().noneMatch(c -> sameCell(c, change))) {
                changes.add(change);
            }
        }
        return changes.isEmpty() ? null : session.new Write(changes);
    }

    /**
     * {@link LiveSession#join} of additions due now and those that waited, where a cell in both keeps the change
     * with the larger VE of the two decided on the same VE; flagged only when both offered it on flagged readings.
     */
    @Nullable
    private LiveSession.Write larger(@Nullable LiveSession.Write fresh, @Nullable LiveSession.Write waited) {
        if (fresh == null || waited == null) {
            return session.join(fresh, waited);
        }
        List<LiveSession.Change> changes = new ArrayList<>();
        for (LiveSession.Change change : fresh.changes) {
            LiveSession.Change other = waited.changes.stream().filter(c -> sameCell(c, change)).findFirst()
                .orElse(null);
            LiveSession.Change kept = other != null && other.oldVe == change.oldVe && other.newVe > change.newVe
                ? other : change;
            changes.add(other == null || !kept.flagged || change.flagged && other.flagged ? kept : kept.clean());
        }
        for (LiveSession.Change change : waited.changes) {
            if (fresh.changes.stream().noneMatch(c -> sameCell(c, change))) {
                changes.add(change);
            }
        }
        return session.new Write(changes);
    }

    /**
     * When the first change of {@code still} that is not flagged was due on clean data, from {@code queued}: {@code now}
     * for a cell that waited only on flagged readings, {@code since} for a cell it does not know. NaN when every change
     * is flagged, or {@code still} is null.
     */
    private static double firstCleanDue(@Nullable LiveSession.Write still, Map<String, Double> queued,
                                        double since, double now) {
        double first = Double.NaN;
        if (still != null) {
            for (LiveSession.Change change : still.changes) {
                if (!change.flagged) {
                    Double queuedAt = queued.get(key(change));
                    double due = queuedAt == null ? since : queuedAt.isNaN() ? now : queuedAt;
                    first = Double.isNaN(first) ? due : Math.min(first, due);
                }
            }
        }
        return first;
    }

    private static String key(LiveSession.Change change) {
        return change.table + "/" + change.row + "/" + change.col;
    }

    private static boolean sameCell(LiveSession.Change a, LiveSession.Change b) {
        return a.table == b.table && a.row == b.row && a.col == b.col;
    }

    /**
     * The fuel additions that would go out now apart from a write in flight; null when none would.
     * @param judged per table, the time of the newest point that table judged
     */
    @Nullable
    private LiveSession.Write adding(double now, double[] judged) {
        if (!between()) {
            return now - sentAt < WRITE_INTERVAL ? null : session.adding(judged, null, false);
        }
        if (apart) {
            return session.adding(judged, free(now), true);
        }
        return session.join(decides(now) ? session.adding(judged, null, false) : null,
            session.averaged(judged, free(now)));
    }

    /** While the tables share the wait, the decisions may go out now: {@link #WRITE_INTERVAL} after the last. */
    private boolean decides(double now) {
        return !(now - decidedAt < WRITE_INTERVAL);
    }

    /**
     * Per table, whether fuel may be added to it between the decisions: {@link #WRITE_INTERVAL} after the last write
     * that added some.
     */
    private boolean[] free(double now) {
        return since(addedAt, now);
    }

    /** Per table, whether fuel may be taken out of it now: {@link #WRITE_INTERVAL} after the last write to it. */
    private boolean[] settled(double now) {
        return since(writtenAt, now);
    }

    private static boolean[] since(double[] at, double now) {
        boolean[] since = new boolean[at.length];
        for (int t = 0; t < since.length; t++) {
            since[t] = !(now - at[t] < WRITE_INTERVAL);
        }
        return since;
    }

    /**
     * Some table counts a hold of the averaged point ([tag:ve_hold_average]), so fuel goes out between decisions; only
     * under the {@link Autotune#averageHold} test seam, never in live tuning.
     */
    private boolean between() {
        for (Autotune tune : session.tunes) {
            if (tune.averageHold) {
                return true;
            }
        }
        return false;
    }

    /**
     * [tag:ve_trim_floor] A richer write is due: a trim read asked for now would queue ahead of it. Where no table
     * counts the averaged hold, every addition the session would decide counts, also one that must still wait out
     * {@link #WRITE_INTERVAL}. Where one does, only the additions this writer would send now, apart from a write in
     * flight, count; a read on the link gives way between its pieces once one may go.
     * @param judged per table, the time of the newest point that table judged
     */
    boolean richerDue(double now, double[] judged) {
        if (stopped) {
            return false;
        }
        if (!between()) {
            return session.adding(judged, null, false) != null;
        }
        return adding(now, judged) != null;
    }

    /** {@link #richerDue(double, double[])} with one judged time for every table. */
    boolean richerDue(double now, double judged) {
        return richerDue(now, everyTable(judged));
    }

    /** The same time for every table. */
    double[] everyTable(double time) {
        double[] times = new double[session.tunes.size()];
        Arrays.fill(times, time);
        return times;
    }

    /**
     * [tag:ve_keep_armed] On a tick that sends nothing, of a session writing or paused: lets {@link #keepArmed} send
     * when due. Not while a write is on its way or fuel is to be added.
     * @param nothingDue no fuel waits to go out: on a paused tick nothing can go out, so nothing is due
     */
    private void keepArmed(double now, ConfigurationImage ram, boolean nothingDue) {
        if (keepArmed != null) {
            // Every caller is past tick's returns for a stopped session and for a write on its way, so here !stopped is
            // always true and inFlight always false; KeepArmed still checks both, as its own rule.
            keepArmed.tick(now, ecu, ram, !stopped, nothingDue, inFlight);
        }
    }

    /** Writing ends at once; a write already sent is still taken in when the ECU confirms it. */
    void stop(String why) {
        if (keepArmed != null) {
            keepArmed.stop();
            // The caller may have said when already; else the newest tick.
            keepArmed.ended(tickedAt);
        }
        stopped = true;
        if (!restoring && state != State.RESTORED) {
            state = State.STOPPED;
        }
        message = why;
    }

    /**
     * Writing ends at once and a write in flight, Restore's too, is no longer waited for. [tag:ve_restore_drops_data]
     * A Restore the ECU did not take is still the operator's undo: the tables follow the VE it put in the tune, and
     * the cells it changed, and those of the live write it dropped, keep no data. Until the ECU runs that VE its
     * points do not match the tables' VE and are not learned.
     * @param since the newest frame's time
     */
    private void abort(String why, double since) {
        if (restoring) {
            session.restored(ecu.working(), since, dropped);
            dropped = null;
        }
        inFlight = false;
        restoring = false;
        state = State.STOPPED;
        stop(why);
    }

    /** Writes the VE from Start back, in the same undo step, and stops writing. */
    boolean restore(double now) {
        return restore(now, null, "The starting VE is back in the ECU. Live tuning stopped.");
    }

    /**
     * Writes these VE tables back instead of the ones from Start, in the same undo step, and stops writing.
     * @param bytes per table in {@link LiveSession#veBytes} order; null for the VE from Start
     * @param done what to say once the ECU's RAM holds them
     */
    boolean restore(double now, @Nullable byte[][] bytes, String done) {
        if (!ecu.edit(image -> {
            if (bytes == null) {
                session.restore(image);
            } else {
                session.restore(image, bytes);
            }
        }, group)) {
            return false;
        }
        if (keepArmed != null) {
            keepArmed.ended(now);
        }
        // [tag:ve_restore_drops_data] A live write still on its way is dropped and never reaches the tables, whether
        // the ECU took it or not: the cells it was changing lose their data at Restore all the same.
        dropped = inFlight && !restoring ? flightAfter : null;
        stop("Restoring the starting VE.");
        restoredText = done;
        byte[][] before = expected;
        expected = session.veBytes(ecu.working());
        if (keepArmed != null) {
            // [tag:ve_keep_armed_after_stop] Tuning sends only the bytes that differ ([tag:ve_keep_armed_rear_bytes]).
            keepArmed.restoring(before != null && expected != null
                && !Arrays.equals(before[keepArmed.table], expected[keepArmed.table]));
        }
        sentAt = now;
        uploadedAt = now;
        confirmFrom = now;
        confirmHeld = false;
        inFlight = true;
        inFlightFlaggedOnly = false;
        flight = null;
        flightBefore = null;
        flightAfter = null;
        restoring = true;
        state = State.RESTORING;
        return true;
    }

    private void pause(String why) {
        state = State.PAUSED;
        message = why;
    }

    /**
     * [tag:ve_changed_count] "Live tuning: 33 cells changed.": the cells changed are the session line's "changed"
     * summed over the tables ({@link LiveSession#changedCells}), never a count of re-writes; Details has the writes.
     */
    private String running() {
        return running(session.changedCells());
    }

    static String running(int changed) {
        return String.format(Locale.ROOT, "Live tuning: %d %s changed.", changed, changed == 1 ? "cell" : "cells");
    }
}
