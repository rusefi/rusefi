package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.rusefi.autotune.AutotuneTestModel.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises live bank readiness, invalid polls and correction limits at extreme sensor values. */
class LiveInputSafetyTest {
    @Test
    void missingReadinessBlocksOnlyTheAffectedLiveBankAndStillAllowsLogReplay() throws IniParsingException {
        ConfigurationImage start = image(true);
        AutotuneSession replay = new AutotuneSession(ini(), start);
        AutotuneSession session = new AutotuneSession(ini(), start);
        LiveTuning live = session.beginLive(new boolean[]{true, true});
        Map<String, Double> sample = frame(true, 2000, 50, 1.08, 1.08);
        sample.remove("wb1isValid");
        for (int i = 0; i < 500; i++) {
            session.add(i * .04, sample, true);
            replay.add(i * .04, sample, true);
        }
        ConfigurationImage next = live.simulate(20, start);
        assertArrayEquals(start.getRange(18, 40), next.getRange(18, 40));
        assertFalse(java.util.Arrays.equals(start.getRange(58, 40), next.getRange(58, 40)));
        assertEquals(RejectReason.WIDEBAND_NOT_READY, session.snapshot().tables.get(0).rejection);
        assertTrue(replay.snapshot().tables.get(0).cell(1, 1).hits > 0);
    }

    @Test
    void invalidPollsCannotReachEitherBank() throws IniParsingException {
        for (double invalid : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0, -1}) {
            for (String channel : new String[]{"RPMValue", "widebands", "validity"}) {
                Map<String, Double> values = frame(true, 2000, 50, 1.15, .85);
                if (channel.equals("widebands")) {
                    values = frame(true, 2000, 50, invalid, invalid);
                } else if (channel.equals("validity")) {
                    values.put("wb1isValid", invalid);
                    values.put("wb2isValid", invalid);
                } else {
                    values.put(channel, invalid);
                }
                ConfigurationImage start = image(true);
                AutotuneSession session = new AutotuneSession(ini(), start);
                LiveTuning live = session.beginLive(new boolean[]{true, true});
                ApplySequenceTest.FakeEcu ecu = new ApplySequenceTest.FakeEcu(start, null);
                live.start(ecu, 0);
                for (int poll = 0; poll < 300; poll++) {
                    session.add(poll * .04, values, true);
                    if (poll % 3 == 2) {
                        live.tick(poll * .04, true, null);
                    }
                }
                assertEquals(0, ecu.edits, channel + " " + invalid);
                assertArrayEquals(start.getContent(), ecu.ram.getContent());
                for (AutotuneSession.Table table : session.snapshot().tables) {
                    assertNotNull(table.rejection, channel + " " + invalid);
                }
            }
        }
    }

    @Test
    void extremeFiniteInputsStayWithinTheConfiguredEnvelope() throws IniParsingException {
        for (double lambda : new double[]{Double.MIN_NORMAL, .01, 10, Double.MAX_VALUE}) {
            ConfigurationImage start = image(true);
            AutotuneSession session = new AutotuneSession(ini(), start);
            LiveTuning live = session.beginLive(new boolean[]{true, true});
            Map<String, Double> values = frame(true, 2000, 50, lambda, lambda);
            for (int poll = 0; poll < 500; poll++) {
                session.add(poll * .04, values, true);
            }
            live.simulate(20, start);
            for (int bank = 0; bank < 2; bank++) {
                CellProposal cell = live.proposal(bank, 1, 1);
                assertTrue(Double.isFinite(cell.newVe));
                assertTrue(Math.abs(cell.newVe - cell.oldVe) <= cell.oldVe * .5 + .05);
                assertTrue((cell.newVe - cell.oldVe) * Math.signum(lambda - 1) >= 0);
            }
        }
    }
}
