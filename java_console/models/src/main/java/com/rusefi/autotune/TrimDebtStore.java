package com.rusefi.autotune;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Properties;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** One caller-selected file per ECU. Only the owner of that ECU's sequence may replace its record. */
final class TrimDebtStore {
    private final Path file;
    private final String ecuId;
    private final String signature;
    private final int[][] layout;

    TrimDebtStore(Path file, String ecuId, String signature, int[][] layout) {
        if (ecuId == null || ecuId.trim().isEmpty() || signature == null || signature.trim().isEmpty()) {
            throw new IllegalArgumentException("Recovery requires an ECU identity and firmware signature");
        }
        this.file = file.toAbsolutePath();
        this.ecuId = ecuId;
        this.signature = signature;
        this.layout = layout;
    }

    /** A missing record is normal. A damaged or foreign record blocks a new move. */
    TrimDebt load() throws IOException {
        Properties props = new Properties();
        try (InputStream raw = Files.newInputStream(file); InputStream in = new GZIPInputStream(raw)) {
            props.load(in);
        } catch (NoSuchFileException missing) {
            return null;
        } catch (IllegalArgumentException malformed) {
            throw new IOException("Invalid trim record", malformed);
        }
        TrimDebt record = TrimDebt.load(props);
        if (record == null || !ecuId.equals(props.getProperty("ecu")) || !record.fits(signature, layout)) {
            throw new IOException("Invalid trim record or different ECU, firmware or VE layout");
        }
        return record;
    }

    void save(TrimDebt record) throws IOException {
        Properties props = new Properties();
        record.save(props, signature, layout);
        props.setProperty("ecu", ecuId);
        if (TrimDebt.load(props) == null) {
            throw new IOException("Cannot recover the supplied trim record");
        }
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "ltft-", ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temporary.toFile());
                 GZIPOutputStream compressed = new GZIPOutputStream(out)) {
                props.store(compressed, null);
                compressed.finish();
                out.getFD().sync();
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** Persist before the first edit, including when the fake ECU answers synchronously. */
    Move start(TrimMove.Plan plan, int cells, ApplySequence.Ecu ecu, double now) throws IOException {
        if (!plan.fits(layout)) {
            throw new IOException("VE plan does not match the recovery layout");
        }
        TrimDebt earlier = load();
        if (earlier != null && earlier.moving) {
            throw new IOException("Check the unfinished trim move before starting another");
        }
        TrimDebt record = TrimDebt.next(earlier, plan.old, plan.trims, plan.target, plan.between);
        record.moving = true;
        save(record);
        Move move = new Move(record, earlier, new ApplySequence(plan, cells, false, false, ecu).requireReviewedTrims());
        move.sequence.start(now);
        move.checkpoint();
        return move;
    }

    Move resume(TrimDebt record, TrimDebtCheck check, int[] cellSizes, ApplySequence.Ecu ecu, double now)
            throws IOException {
        TrimDebt stored = load();
        if (stored == null || !check.canResume(record, ecu) || !record.fits(signature, layout)
                || cellSizes.length != layout.length || !Arrays.deepEquals(stored.trimFreeVe, record.trimFreeVe)
                || !Arrays.deepEquals(stored.movedVe, record.movedVe) || !Arrays.deepEquals(stored.bridgeVe, record.bridgeVe)
                || !Arrays.deepEquals(stored.flashTrims, record.flashTrims)) {
            throw new IOException("No verified move to resume on this connection");
        }
        int[] offsets = new int[layout.length];
        for (int i = 0; i < offsets.length; i++) {
            offsets[i] = layout[i][0];
        }
        TrimMove.Plan plan = record.plan(offsets, cellSizes);
        if (!plan.fits(layout)) {
            throw new IOException("Invalid VE cell sizes for recovery");
        }
        record.moving = true;
        save(record);
        Move move = new Move(record, stored, new ApplySequence(plan, 0, false, false, ecu));
        move.sequence.start(now);
        move.checkpoint();
        return move;
    }

    final class Move {
        final ApplySequence sequence;
        private final TrimDebt record;
        private final TrimDebt earlier;
        private boolean finished;

        private Move(TrimDebt record, TrimDebt earlier, ApplySequence sequence) {
            this.record = record;
            this.earlier = earlier;
            this.sequence = sequence;
        }

        void tick(double now) throws IOException {
            sequence.tick(now);
            checkpoint();
        }

        private void checkpoint() throws IOException {
            if (finished || sequence.busy()) {
                return;
            }
            if (sequence.phase() == ApplySequence.Phase.APPLIED) {
                record.moving = false;
                record.saved = false;
                save(record);
            } else if (sequence.changedNothing()) {
                if (earlier == null) {
                    Files.deleteIfExists(file);
                } else {
                    save(earlier);
                }
            }
            // A partial move keeps the pre-edit record so a restart can reconstruct the bridge.
            finished = true;
        }
    }
}
