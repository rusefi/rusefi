package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.rusefi.autotune.ApplySequenceTest.FakeEcu;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;

import static com.rusefi.autotune.AutotuneTestModel.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises interrupted trim moves, reconnects and the confirmations required to recover starting fuel. */
class TrimRecoveryTest {
    private static final double[][][] OLD = {TrimDebtTest.learned(0.08), TrimDebtTest.learned(-0.04)};

    private static LiveTrims verified(AutotuneSession session) {
        LiveTrims live = session.enableLiveTrims();
        Map<String, Double> values = frame(true, 0, 50, 1, 1);
        values.put(LtftTrims.LOAD_PENDING, 0.0);
        values.put(LtftTrims.LOAD_ERROR, 0.0);
        session.add(1, values, false);
        live.complete(live.request(10), ltftPage(OLD[0], OLD[1]), 20);
        return live;
    }

    @Test
    void restoredFuelAccountsForReturnedTrimsAndTheOperatorsEdit(@TempDir Path path)
            throws IniParsingException, IOException {
        ConfigurationImage original = ltftCorrecting(image(true));
        AutotuneSession preview = new AutotuneSession(ini(), original);
        verified(preview);
        FakeEcu ecu = new FakeEcu(original, FakeEcu.copy(OLD));
        TrimRecovery recovery = preview.recovery(path, "A");
        recovery.start(preview.review(Collections.emptyMap()), ecu, 0);
        recovery.tick(1, ecu.connection());
        ConfigurationImage moved = ecu.ram.clone();
        AutotuneSession run = new AutotuneSession(ini(), moved);
        LiveTuning live = run.beginLive(new boolean[]{true, true});
        live.rememberMove(recovery, moved);
        live.start(ecu, 0);
        ConfigurationImage edited = moved.clone();
        java.nio.ByteBuffer.wrap(edited.getContent()).order(edited.getByteOrder()).putShort(56, (short) 700);
        ecu.undoTo(edited);
        assertTrue(run.acceptEdit(moved, edited));
        Map<String, Double> sample = frame(true, 2000, 50, 1.12, 1.1);
        sample.put("currentVe", 54.0);
        sample.put("ve2value", 57.6);
        for (int i = 0; i < 200; i++) {
            run.add(i * .04, sample, true);
        }
        live.tick(8, true, null);
        live.tick(8.1, true, null);
        live.stop("Stop");
        assertTrue(live.canRestore(ecu.ram));
        LiveTrims returned = verified(new AutotuneSession(ini(), ecu.ram));
        LiveTuning.RestoreMode mode = live.restoreMode(returned, 100);
        assertEquals(LiveTuning.RestoreMode.WITHOUT_TRIMS, mode);
        assertTrue(live.restoreCut(ecu.ram, mode).cells > 0);
        assertFalse(live.restore(6000, ecu.ram, returned, mode));
        assertFalse(live.restore(100, ecu.ram, returned, LiveTuning.RestoreMode.START));
        assertTrue(live.restore(100, ecu.ram, returned, mode));
        assertArrayEquals(original.getRange(18, 38), ecu.ram.getRange(18, 38));
        assertArrayEquals(original.getRange(58, 40), ecu.ram.getRange(58, 40));
        assertEquals(648, java.nio.ByteBuffer.wrap(ecu.ram.getContent()).order(original.getByteOrder()).getShort(56));
    }

    @Test
    void failedCheckpointAndSaveCanRetryAfterLargeLiveChanges(@TempDir Path root)
            throws IniParsingException, IOException {
        Path path = root.resolve("records");
        ConfigurationImage image = ltftCorrecting(image(true));
        AutotuneSession session = new AutotuneSession(ini(), image);
        verified(session);
        FakeEcu ecu = new FakeEcu(image, FakeEcu.copy(OLD));
        TrimRecovery move = session.recovery(path, "A");
        move.start(session.review(Collections.emptyMap()), ecu, 0);
        move.tick(1, ecu.connection());
        ConfigurationImage changed = ecu.ram.clone();
        java.nio.ByteBuffer bytes = java.nio.ByteBuffer.wrap(changed.getContent()).order(image.getByteOrder());
        for (int offset = 18; offset < 98; offset += 2) {
            bytes.putShort(offset, (short) 1000);
        }
        move.confirmedWrite(ecu.ram, changed);
        Path backup = root.resolve("backup");
        Files.move(path, backup);
        Files.createFile(path);
        assertThrows(IOException.class, move::checkpoint);
        Files.delete(path);
        Files.move(backup, path);
        // A crashed console may leave an incomplete temporary file beside the last durable record.
        Files.write(path.resolve("ltft-abandoned.tmp"), new byte[]{1});
        AutotuneSession restart = new AutotuneSession(ini(), ecu.ram);
        assertEquals(TrimRecovery.Action.UNKNOWN, restart.recovery(path, "A").inspect(verified(restart), ecu.ram));
        move.checkpoint();
        TrimRecovery reopened = session.recovery(path, "A");
        assertFalse(reopened.burned(changed, new Object()));
        AutotuneSession afterBurn = new AutotuneSession(ini(), changed);
        assertEquals(TrimRecovery.Action.CLEAR, reopened.inspect(verified(afterBurn), changed));
        assertTrue(move.burned(changed, ecu.connection()));
        move.saved(new Object());
        assertTrue(move.burned(changed, ecu.connection()));
        Files.move(path, backup);
        Files.createFile(path);
        assertThrows(IOException.class, () -> move.saved(ecu.connection()));
        Files.delete(path);
        Files.move(backup, path);
        assertTrue(move.burned(changed, ecu.connection()));
        move.saved(ecu.connection());
        assertFalse(move.burned(changed, ecu.connection()));
        AutotuneSession reboot = new AutotuneSession(ini(), changed);
        assertEquals(TrimRecovery.Action.CLEAR, reboot.recovery(path, "A").inspect(verified(reboot), changed));
    }

    @Test
    void powerCycleDuringRecoveryRequiresAnotherConfirmation(@TempDir Path path)
            throws IniParsingException, IOException {
        ConfigurationImage image = ltftCorrecting(image(true));
        AutotuneSession session = new AutotuneSession(ini(), image);
        verified(session);
        FakeEcu ecu = new FakeEcu(image, FakeEcu.copy(OLD));
        TrimRecovery move = session.recovery(path, "A");
        move.start(session.review(Collections.emptyMap()), ecu, 0);
        move.tick(1, ecu.connection());
        assertTrue(move.burned(ecu.ram, ecu.connection()));

        FakeEcu reboot = new FakeEcu(ecu.ram, FakeEcu.copy(OLD));
        AutotuneSession restart = new AutotuneSession(ini(), reboot.ram);
        TrimRecovery recovery = restart.recovery(path, "A");
        assertEquals(TrimRecovery.Action.WAIT, recovery.inspect(null, reboot.ram));
        LiveTrims live = verified(restart);
        reboot.holdStartRead = true;
        recovery.reconcile(TrimRecovery.Action.CLEAR, live, reboot, 2);
        reboot.connection = new Object();
        reboot.heldStartRead.accept(FakeEcu.copy(OLD));
        assertNull(recovery.pollCheck(reboot, 3));
        assertEquals(0, reboot.resets);
        assertEquals(TrimRecovery.Action.CLEAR, recovery.inspect(live, reboot.ram));
        reboot.holdStartRead = false;
        recovery.reconcile(TrimRecovery.Action.CLEAR, live, reboot, 4);
        assertEquals(1, reboot.resets);
        reboot.connection = new Object();
        recovery.pollCheck(reboot, 5);
        assertFalse(recovery.burned(reboot.ram, reboot.connection()));
    }

    @Test
    void acknowledgedBurnAndReconnectRequireConfirmationBeforeReset(@TempDir Path path)
            throws IniParsingException, IOException {
        ConfigurationImage image = ltftCorrecting(image(true));
        AutotuneSession session = new AutotuneSession(ini(), image);
        verified(session);
        FakeEcu ecu = new FakeEcu(image, FakeEcu.copy(OLD));
        TrimRecovery move = session.recovery(path, "A");
        ApplySequence sequence = move.start(session.review(Collections.emptyMap()), ecu, 0);
        move.tick(1, ecu.connection());
        assertTrue(sequence.appliedToRam(), sequence.message());
        assertTrue(move.burned(ecu.ram, ecu.connection()));
        move.saved(ecu.connection());
        assertFalse(move.burned(ecu.ram, ecu.connection()));

        FakeEcu reboot = new FakeEcu(ecu.ram, FakeEcu.copy(OLD));
        AutotuneSession restarted = new AutotuneSession(ini(), reboot.ram);
        LiveTrims live = verified(restarted);
        TrimRecovery recovery = restarted.recovery(path, "A");
        assertEquals(TrimRecovery.Action.NONE, restarted.recovery(path, "B").inspect(live, reboot.ram));
        assertEquals(TrimRecovery.Action.CLEAR, recovery.inspect(live, reboot.ram));
        assertEquals(0, reboot.resets);
        assertThrows(IllegalStateException.class,
            () -> recovery.reconcile(TrimRecovery.Action.RESUME, live, reboot, 2));
        // The same classification can hide a newly learned trim. It must not be silently cleared.
        reboot.trims[0][0][0] += 0.01;
        recovery.reconcile(TrimRecovery.Action.CLEAR, live, reboot, 2);
        assertNull(recovery.pollCheck(reboot, 3));
        assertEquals(0, reboot.resets);
        reboot.trims = FakeEcu.copy(OLD);
        recovery.reconcile(TrimRecovery.Action.CLEAR, live, reboot, 4);
        assertNull(recovery.pollCheck(reboot, 5));
        assertEquals(1, reboot.resets);
        assertEquals(1, reboot.saves);
        assertEquals(0, reboot.edits);
    }

    @Test
    void restartAfterPartialUploadResumesOnlyAfterConfirmation(@TempDir Path path)
            throws IniParsingException, IOException {
        ConfigurationImage image = ltftCorrecting(image(true));
        AutotuneSession session = new AutotuneSession(ini(), image);
        verified(session);
        FakeEcu ecu = new FakeEcu(image, FakeEcu.copy(OLD));
        ecu.upload = false;
        ApplyReview plan = session.review(Collections.emptyMap());
        session.recovery(path, "A").start(plan, ecu, 0);
        ecu.write();
        FakeEcu reboot = new FakeEcu(ecu.ram, FakeEcu.copy(OLD));
        AutotuneSession restarted = new AutotuneSession(ini(), reboot.ram);
        LiveTrims live = verified(restarted);
        TrimRecovery recovery = restarted.recovery(path, "A");
        assertEquals(TrimRecovery.Action.RESUME, recovery.inspect(live, reboot.ram));
        assertEquals(0, reboot.edits);
        recovery.reconcile(TrimRecovery.Action.RESUME, live, reboot, 2);
        ApplySequence resumed = recovery.pollCheck(reboot, 3);
        assertTrue(resumed.appliedToRam(), resumed.message());
        assertTrue(plan.plan.holdsNew(reboot.ram));
        assertEquals(1, reboot.resets);
    }
}
