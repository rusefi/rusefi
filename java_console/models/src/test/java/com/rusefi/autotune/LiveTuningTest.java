package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import static com.rusefi.autotune.AutotuneTestModel.*;
import static org.junit.jupiter.api.Assertions.*;

class LiveTuningTest {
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
            java.util.Map<String, Double> values = rescueFrame(4000, 70, 1.04, 1);
            values.put("Gego", 110.0);
            values.put("egoCorrectionForVeAnalyze", 110.0);
            values.put("ltftCorrecting", 1.0);
            values.put("ltftCorrection1", -18.0);
            values.put(LtftTrims.LOAD_PENDING, 0.0);
            values.put(LtftTrims.LOAD_ERROR, 0.0);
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
