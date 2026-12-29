package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.nio.charset.StandardCharsets;

/** Disk-backed state of a manual move, scoped to a single identified ECU and VE layout. */
public final class TrimRecovery {
    private final TrimDebtStore store;
    private final int[] offsets;
    private final int[] sizes;
    private TrimDebtStore.Move move;
    private TrimDebt record;
    private TrimDebtCheck check;
    private boolean loaded;
    private boolean checked;
    private Object clearedOn;
    private Object operationLink;

    public enum Action {
        NONE, WAIT, RESUME, CLEAR, UNKNOWN
    }

    private TrimDebt load() throws IOException {
        if (!loaded) {
            record = store.load();
            loaded = true;
        }
        return record;
    }

    private byte[][] ve(ConfigurationImage image) {
        return record.plan(offsets, sizes).ve(image);
    }

    /** Inspect cached, verified samples only. Reconnect by itself never sends an edit or a reset. */
    public Action inspect(LiveTrims live, ConfigurationImage ram) throws IOException {
        if (load() == null) {
            return Action.NONE;
        }
        if (live == null || live.verified() == null || ram == null) {
            return Action.WAIT;
        }
        byte[][] tables = ve(ram);
        if (tables == null) {
            return Action.UNKNOWN;
        }
        TrimDebt.Check state = record.check(tables, live.verified());
        if (state == TrimDebt.Check.CLEAR) {
            return Action.CLEAR;
        }
        if (TrimDebt.resumes(state)) {
            return Action.RESUME;
        }
        if (state == TrimDebt.Check.UNKNOWN) {
            return Action.UNKNOWN;
        }
        if (record.moving) {
            if (state != TrimDebt.Check.BELONG && state != TrimDebt.Check.NEVER_BURNED) {
                return Action.UNKNOWN;
            }
            record.moving = false;
            store.save(record);
        }
        return Action.NONE;
    }

    public void reconcile(Action action, LiveTrims live, ApplySequence.Ecu ecu, double now) throws IOException {
        if (action != inspect(live, ecu.ram()) || action != Action.CLEAR && action != Action.RESUME
                || !ecu.engineStopped() || ecu.manualWrite()) {
            throw new IllegalStateException("Verify the ECU and the recovery action again.");
        }
        checked = false;
        operationLink = ecu.connection();
        check = new TrimDebtCheck(record, ecu, this::ve);
        check.requireConfirmation(ve(ecu.ram()), live.verified());
        check.start(now);
    }

    public boolean checking() {
        return check != null && check.busy();
    }

    public String message() {
        return check.message();
    }

    /** A new read must still call for the action that was confirmed. */
    public ApplySequence pollCheck(ApplySequence.Ecu ecu, double now) throws IOException {
        check.tick(now);
        if (!checked && !check.busy()) {
            checked = true;
            if (check.canResume(record, ecu)) {
                move = store.resume(record, check, sizes, ecu, now);
                loaded = false;
                return move.sequence;
            }
            if (check.phase() == TrimDebtCheck.Phase.DONE && check.result() == TrimDebt.Check.CLEAR) {
                clearedOn = operationLink;
                store.save(record);
            }
        }
        return null;
    }

    /** Only the exact result of a completed move has an unambiguous trim-free counterpart. */
    TrimDebt moveAtStart(ConfigurationImage start) {
        return loaded && record != null && !record.moving
            && java.util.Arrays.deepEquals(ve(start), record.movedVe) ? record : null;
    }

    private boolean dirty;

    /** Follow RAM-confirmed edits in memory. Avoid a synchronous disk write on every live tick. */
    public void confirmedWrite(ConfigurationImage before, ConfigurationImage after) {
        if (record == null || !loaded) {
            return;
        }
        byte[][] from = ve(before);
        byte[][] to = ve(after);
        if (from != null && to != null && !java.util.Arrays.deepEquals(from, to)) {
            record.wrote(from, to);
            dirty = true;
        }
    }

    public void checkpoint() throws IOException {
        if (dirty) {
            store.save(record);
            dirty = false;
        }
    }

    /** Record only an acknowledged main page. Saving cleared trims is valid on the original connection. */
    public boolean burned(ConfigurationImage image, Object connection) throws IOException {
        if (load() == null || connection == null) {
            return false;
        }
        byte[][] tables = ve(image);
        if (tables == null) {
            return false;
        }
        record.burned(tables);
        store.save(record);
        return connection == clearedOn && !record.saved && record.savesAfterBurn(tables);
    }

    public void saved(Object connection) throws IOException {
        if (connection != null && connection == clearedOn && record != null) {
            boolean previous = record.saved;
            record.saved = true;
            try {
                store.save(record);
            } catch (IOException failure) {
                record.saved = previous;
                throw failure;
            }
        }
    }


    TrimRecovery(Path directory, String id, String signature, List<Autotune> tables) {
        if (id == null || signature == null) {
            throw new IllegalArgumentException("Missing ECU identity or firmware signature");
        }
        int[][] layout = new int[tables.size()][2];
        offsets = new int[tables.size()];
        sizes = new int[tables.size()];
        for (int i = 0; i < tables.size(); i++) {
            Autotune tune = tables.get(i);
            offsets[i] = tune.ve.field.getOffset();
            sizes[i] = tune.ve.field.getType().getStorageSize();
            layout[i] = new int[]{offsets[i], tune.ve.field.getSize()};
        }
        String key = UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8)).toString();
        store = new TrimDebtStore(directory.resolve(key + ".gz"), id, signature, layout);
    }

    ApplySequence start(ApplyReview plan, ApplySequence.Ecu ecu, double now) throws IOException {
        if (!ecu.engineStopped() || ecu.manualWrite()) {
            throw new IllegalStateException("Moving trims requires a stopped engine and automatic RAM uploads.");
        }
        clearedOn = null;
        loaded = false;
        operationLink = ecu.connection();
        move = store.start(plan.plan.movePlan(plan.trims), plan.learnedCells(), ecu, now);
        return move.sequence;
    }

    public void tick(double now, Object connection) throws IOException {
        move.tick(now);
        if (!move.sequence.busy()) {
            loaded = false;
            load();
            if (move.sequence.appliedToRam() && connection == operationLink) {
                clearedOn = connection;
            }
        }
    }
}
