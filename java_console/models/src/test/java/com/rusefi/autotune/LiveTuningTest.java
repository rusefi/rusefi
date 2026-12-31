package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import static com.rusefi.autotune.AutotuneTestModel.*;
import static org.junit.jupiter.api.Assertions.*;

/** Checks bank selection, detector availability and the boundary between proposed and confirmed live writes. */
class LiveTuningTest {
    @Test
    void tuningFlagNeedsAnActiveFirmwareSourceAndCurrentReading() throws IniParsingException {
        for (boolean closed : new boolean[]{false, true}) {
            ConfigurationImage image = suspendSettings(image(true), true, closed, false, 0, false);
            AutotuneSession session = new AutotuneSession(tuningNowIni(), image);
            session.beginLive(new boolean[]{true, false});
            java.util.Map<String, Double> values = frame(true, 2000, 50, 1, 1);
            values.put("isTuningNow", 1.0);
            session.add(1, values, false);
            assertEquals(closed ? Boolean.TRUE : null, session.tuningNow());
            values.remove("isTuningNow");
            session.add(1.04, values, false);
            assertNull(session.tuningNow());
        }
    }

    @Test
    void cannotRestoreWhileStoppedWriterStillAwaitsTheFirstUpload() throws IniParsingException {
        ConfigurationImage image = image(true);
        AutotuneSession session = new AutotuneSession(ini(), image);
        LiveTuning live = session.beginLive(new boolean[]{true, false});
        ApplySequenceTest.FakeEcu ecu = new ApplySequenceTest.FakeEcu(image, null);
        live.start(ecu, 0);
        for (int i = 0; i < 180; i++) {
            session.add(i * .04, frame(true, 2000, 50, 1.12, 1.1), true);
        }
        live.tick(7.2, true, null);
        live.stop("Stop");
        assertTrue(live.inFlight());
        assertFalse(live.canRestore(ecu.working()));
        assertFalse(live.restore(7.3));
        assertEquals(1, ecu.edits);
    }

    @Test
    void liveProgressOnlyAppearsForAChosenBankAndReadingItDoesNotWrite() throws IniParsingException {
        ConfigurationImage image = image(true);
        AutotuneSession session = new AutotuneSession(ini(), image);
        LiveTuning live = session.beginLive(new boolean[]{true, false});
        ApplySequenceTest.FakeEcu ecu = new ApplySequenceTest.FakeEcu(image, null);
        live.start(ecu, 0);
        for (int i = 0; i < 180; i++) {
            session.add(i * .04, frame(true, 2000, 50, 1.12, 1.1), true);
        }
        AutotuneSession.Result result = session.snapshot();
        double progress = result.tables.get(0).cell(1, 1).dueShare;
        assertTrue(progress >= 1);
        assertTrue(Double.isNaN(result.tables.get(1).cell(1, 1).dueShare));
        assertEquals(progress, session.snapshot().tables.get(0).cell(1, 1).dueShare);
        assertEquals(0, ecu.edits);
        live.stop("Stopped");
        assertTrue(Double.isNaN(session.snapshot().tables.get(0).cell(1, 1).dueShare));
    }

    @Test
    void replayChangesOnlyTheSelectedBankAndLeavesTheInputIntact() throws IniParsingException {
        ConfigurationImage base = image(true);
        byte[] original = base.getContent().clone();
        AutotuneSession analysis = new AutotuneSession(ini(), base);
        assertThrows(IllegalArgumentException.class, () -> analysis.beginLive(new boolean[2]));
        LiveTuning live = analysis.beginLive(new boolean[]{true, false});
        for (int i = 0; i < 500; i++) {
            analysis.add(i * 0.04, frame(true, 2000, 50, 1.12, 1.1), true);
        }
        ConfigurationImage result = live.simulate(20, base);
        assertArrayEquals(original, base.getContent());
        assertFalse(java.util.Arrays.equals(base.getRange(18, 40), result.getRange(18, 40)));
        assertArrayEquals(base.getRange(58, 40), result.getRange(58, 40));
    }

    @Test
    void overrideUsesAppliedFeedbackInsteadOfReadingAnotherLoadsCells() throws IniParsingException {
        ConfigurationImage base = ltftCorrecting(image(true));
        base.getContent()[138] = 2;
        AutotuneSession analysis = new AutotuneSession(percentLoadIni(), base);
        LiveTrims trims = analysis.enableLiveTrims();
        LiveTuning live = analysis.beginLive(new boolean[]{true, true});
        live.start(new ApplySequenceTest.FakeEcu(base, null), 0);
        live.tick(1, true, trims);
        assertTrue(live.trimStatus(0).contains("VE override"), live.trimStatus(0));
        assertNull(trims.request(1000));
    }

    @Test
    void lockedBankReceivesNoAutomaticCorrection() throws IniParsingException {
        ConfigurationImage base = image(true);
        AutotuneSession analysis = new AutotuneSession(ini(), base);
        for (AutotuneSession.Cell cell : analysis.snapshot().tables.get(0).cells) {
            analysis.setLocked(0, cell.row, cell.column, true);
        }
        LiveTuning live = analysis.beginLive(new boolean[]{true, true});
        for (int i = 0; i < 500; i++) {
            analysis.add(i * 0.04, frame(true, 2000, 50, 1.12, 1.1), true);
        }
        ConfigurationImage result = live.simulate(20, base);
        assertArrayEquals(base.getRange(18, 40), result.getRange(18, 40));
        assertFalse(java.util.Arrays.equals(base.getRange(58, 40), result.getRange(58, 40)));
    }

    @Test
    void detectsCompensationOnlyOnSelectedBankAndClearsOnCut() throws IniParsingException {
        ConfigurationImage image = ltftCorrecting(image(true));
        AutotuneSession session = new AutotuneSession(rescueIni(), image);
        LiveTuning live = session.beginLive(new boolean[]{true, false});
        assertTrue(session.channels().contains(LeanRescue.CORRECTION_STATE));
        java.util.Map<String, Double> values = rescueFrame(4000, 70, 1.04, 1);
        values.put("Gego", 110.0);
        values.put("egoCorrectionForVeAnalyze", 110.0);
        values.put("ltftCorrecting", 1.0);
        values.put("ltftCorrection1", -18.0);
        for (int i = 0; i < 150; i++) {
            session.add(i * 0.04, values, true);
        }
        assertTrue(live.rescueDetected(0), live.rescueStatus());
        assertFalse(live.rescueDetected(1));
        values.put("fuelCutReason", 1.0);
        session.add(6, values, true);
        assertFalse(live.rescueDetected(0));
    }

    @Test
    void onlyOptedInRunClearsVerifiedNegativeTrimsAndSavesAfterReadBack() throws IniParsingException {
        for (boolean optIn : new boolean[]{false, true}) {
            ConfigurationImage image = ltftCorrecting(image(true));
            AutotuneSession session = new AutotuneSession(rescueIni(), image);
            LiveTrims cache = session.enableLiveTrims();
            LiveTuning live = session.beginLive(new boolean[]{true, false});
            double[][][] page = {trims(-0.18), trims(0.03)};
            ApplySequenceTest.FakeEcu ecu = new ApplySequenceTest.FakeEcu(image, page);
            live.start(ecu, 0);
            if (optIn) {
                assertTrue(live.enableRescue(ecu, cache, () -> 6.0, () -> true));
            }
            java.util.Map<String, Double> values = rescueValues();
            for (int i = 0; i < 150; i++) {
                session.add(i * 0.04, values, false);
            }
            assertTrue(live.rescueDetected(0));
            cache.complete(cache.request(5900), ltftPage(page[0], page[1]), 5950);
            assertTrue(cache.readyToClear(6000), cache.status());
            live.tick(6, true, cache);
            assertEquals(optIn, !ecu.trimWrites.isEmpty(), live.rescueStatus());
            assertEquals(optIn ? 1 : 0, ecu.saves);
            assertEquals(optIn ? 2 : 0, ecu.reads);
            assertEquals(0, ecu.resets);
            assertEquals(0, ecu.edits);
            if (optIn) {
                assertEquals("read", ecu.log.get(ecu.log.size() - 2));
                assertFalse(live.clearResult().isEmpty());
            }
        }
    }

    @Test
    void refusalOnReadBackDisablesFurtherClearsForTheRun() throws IniParsingException {
        exerciseQueuedRescue(false);
    }

    @Test
    void aRicherUploadPreemptsAQueuedTrimCell() throws IniParsingException {
        exerciseQueuedRescue(true);
    }

    private static java.util.Map<String, Double> rescueValues() {
        java.util.Map<String, Double> values = rescueFrame(4000, 70, 1.04, 1);
        values.put("Gego", 110.0);
        values.put("egoCorrectionForVeAnalyze", 110.0);
        values.put("ltftCorrecting", 1.0);
        values.put("ltftCorrection1", -18.0);
        values.put(LtftTrims.LOAD_PENDING, 0.0);
        values.put(LtftTrims.LOAD_ERROR, 0.0);
        return values;
    }

    private void exerciseQueuedRescue(boolean richer) throws IniParsingException {
        ConfigurationImage image = ltftCorrecting(image(true));
        AutotuneSession session = new AutotuneSession(rescueIni(), image);
        LiveTrims cache = session.enableLiveTrims();
        LiveTuning live = session.beginLive(new boolean[]{true, false});
        double[][][] page = {trims(-0.18), trims(0.03)};
        ApplySequenceTest.FakeEcu ecu = new ApplySequenceTest.FakeEcu(image, page);
        ecu.holdTrimWrites = richer;
        ecu.trimWritesHold = richer;
        live.start(ecu, 0);
        assertTrue(live.enableRescue(ecu, cache, () -> 6.0, () -> true));
        java.util.Map<String, Double> values = rescueValues();
        for (int i = 0; i < 150; i++) {
            session.add(i * .04, values, false);
        }
        cache.complete(cache.request(5900), ltftPage(page[0], page[1]), 5950);
        live.tick(6, true, cache);
        if (richer) {
            assertEquals(1, ecu.heldTrimWrites.size());
            values.putAll(rescueFrame(4000, 70, 1.30, 1));
            for (int i = 150; i < 300; i++) {
                session.add(i * .04, values, true);
            }
            live.tick(12, true, cache);
            assertTrue(ecu.edits > 0);
            ecu.releaseTrimWrite();
            assertTrue(ecu.trimWrites.isEmpty());
        } else {
            assertTrue(live.clearResult().contains("did not take"), live.clearResult());
            int sent = ecu.trimWrites.size();
            assertTrue(sent > 0);
            for (int i = 150; i < 200; i++) {
                session.add(i * .04, values, false);
                live.tick(i * .04, true, cache);
            }
            assertEquals(sent, ecu.trimWrites.size());
        }
        assertEquals(0, ecu.saves);
    }

    @Test
    void sustainedHighLoadWarningIsPerBankAndExpires() throws IniParsingException {
        AutotuneSession analysis = new AutotuneSession(ini(), image(true));
        LiveTuning live = analysis.beginLive(new boolean[]{true, true});
        for (int i = 0; i < 250; i++) {
            analysis.add(i * 0.04, frame(true, 3000, 90, 1.23, 1), true);
        }
        assertTrue(live.lean(0));
        assertFalse(live.lean(1));
        for (int i = 250; i < 300; i++) {
            analysis.add(i * 0.04, frame(true, 3000, 50, 1, 1), true);
        }
        assertFalse(live.lean(0));
    }
}
