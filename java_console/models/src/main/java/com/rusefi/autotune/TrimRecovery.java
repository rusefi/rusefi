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
        move = store.start(plan.plan.movePlan(plan.trims), plan.learnedCells(), ecu, now);
        return move.sequence;
    }

    public void tick(double now) throws IOException {
        move.tick(now);
    }
}
