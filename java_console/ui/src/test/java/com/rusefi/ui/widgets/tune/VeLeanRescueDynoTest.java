package com.rusefi.ui.widgets.tune;

import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.trims;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * [tag:ve_lean_rescue] The rich-only trim clear on the closed-loop dyno: the firmware's closed loop (power, idle and
 * cruise regions with their STFT limits), its LTFT learning on or off, the bike's widebands, and a key cycle that loads
 * the trims the ECU's flash holds with closed loop off for its first 30 s. Each case runs without and with the rescue
 * from the same seed.
 */
class VeLeanRescueDynoTest {
    /** Power region: 90 kPa, 4000 rpm. */
    private static final int POWER_ROW = 3;
    private static final int POWER_COL = 3;
    /** The hd81 ECU's closed loop wakes this long after a start. */
    private static final double CLOSED_LOOP_AFTER_START = 30;

    private static final class Result {
        /** Seconds the rear ran more than 2 % lean before and after the key cycle. */
        double leanBefore;
        double leanAfter;
        /** Rear fuel at the point right after the key cycle, over what it needs, minus 1 (negative is lean). */
        double fuelAfterKey;
        /** The rear VE's own error at the cell right after the key cycle: {@link #fuelAfterKey} without any trim. */
        double veAfterKey;
        int clears;
        VeLiveDyno dyno;
    }

    /**
     * Holds a cell for 40 s of live tuning, keys off and on, and runs 10 s more with closed loop still off.
     * @param trim the rear's learned trim in every cell; the front has none
     */
    private static Result keyCycleCase(boolean rescue, double truth, double trim, boolean learning, int row, int col,
                                       long seed) throws IniParsingException {
        VeLiveDyno dyno = new VeLiveDyno(seed, (c, rpm, load) -> truth, 0.3, true);
        dyno.closedLoop = true;
        dyno.learning = learning;
        dyno.modelWidebands();
        dyno.closedLoopDelay = 0;
        dyno.rescue = rescue;
        dyno.trims = new double[][][]{trims(trim), trims(0)};
        VeLiveDyno.Scenario where = VeLiveDyno.hold(row, col);
        dyno.run(where, 5);
        dyno.startLive();
        dyno.run(where, 40);
        Result result = new Result();
        result.dyno = dyno;
        result.leanBefore = dyno.leanSeconds[0];
        result.clears = dyno.clear == null ? 0 : dyno.clear.records().size();
        dyno.keyCycle(CLOSED_LOOP_AFTER_START);
        result.fuelAfterKey = dyno.pointError(0, VeAutotuneTestModel.RPM_BINS[col], VeAutotuneTestModel.LOAD_BINS_KPA[row]);
        result.veAfterKey = dyno.cellError(0, row, col);
        dyno.leanSeconds[0] = 0;
        dyno.run(where, 10);
        result.leanAfter = dyno.leanSeconds[0];
        return result;
    }

    private static void report(String name, Result without, Result with) {
        System.out.printf(java.util.Locale.ROOT, "%s: lean s before key %.1f / %.1f, after key %.1f / %.1f, fuel after "
                + "key %+.1f %% / %+.1f %%, clears %d / %d%n", name, without.leanBefore, with.leanBefore,
            without.leanAfter, with.leanAfter, 100 * without.fuelAfterKey, 100 * with.fuelAfterKey, without.clears,
            with.clears);
    }

    /** Every trim write was 0 into a cell that held a negative trim. */
    private static void onlyZeroIntoNegative(VeLiveDyno dyno) {
        for (double[] write : dyno.trimWrites) {
            assertEquals(0, write[3], 0);
            assertTrue(write[4] < VeLeanRescue.CLEAR_BELOW, "a cell that was not negative: " + write[4]);
        }
    }

    @Test
    void aWrongTrimThatCannotUnlearnAtFullThrottle() throws IniParsingException {
        // The VE is right; an old -18 % trim the ECU does not unlearn takes fuel out; its STFT (power limit 25 %)
        // holds the cylinder up while closed loop runs.
        Result without = keyCycleCase(false, 1.0, -0.18, false, POWER_ROW, POWER_COL, 31);
        Result with = keyCycleCase(true, 1.0, -0.18, false, POWER_ROW, POWER_COL, 31);
        report("full throttle -18 %", without, with);
        // Without: the trim stays, and after the key cycle the cylinder runs 18 % short of fuel for the 10 s.
        assertEquals(0, without.clears);
        assertEquals(-0.18, without.fuelAfterKey, 0.005);
        assertTrue(without.leanAfter > 9.5, "lean after the key cycle: " + without.leanAfter);
        // With: the block is cleared once, saved, and after the key cycle the fuel is right.
        assertEquals(1, with.clears);
        VeTrimClear.Record record = with.dyno.clear.records().get(0);
        assertEquals(9, record.cleared, "rows 1 to 3, columns 2 to 4: clipped at the top and the right");
        assertEquals(Boolean.TRUE, record.saved);
        // No trim is left: what remains is the VE's own error. After the clear the cell's own readings move it a step
        // either way, as the fast rule and the kept data follow the wideband's noise ([tag:ve_fast_rule]): -0.86 %
        // here, the last removal (69.8 -> 69.4 at 42.674 s) going by the readings since the cell's write, which read
        // rich on that noise ([tag:ve_removal_waits_for_since_write]). One-sided: a key cycle that leaves the
        // full-throttle cell more than 1 % lean fails.
        assertEquals(with.veAfterKey, with.fuelAfterKey, 1e-9, "no trim after the key cycle");
        assertTrue(with.fuelAfterKey >= -0.01 && with.fuelAfterKey <= 0.02, "fuel after the key " + with.fuelAfterKey);
        assertTrue(with.leanAfter < 0.5, "lean after the key cycle: " + with.leanAfter);
        // The cleared trim lets the VE's own rich and lean readings move it by a step or two either way: a few tenths
        // of a second more than 2 % lean at most: 0.10 s here (1.318 s against 1.222 s), where the written cell's
        // additions are the larger of its two ([tag:ve_kept_data_never_holds_fuel]) and so follow its noise a little
        // further (0.28 s with the fresh data alone deciding them).
        assertTrue(with.leanBefore <= without.leanBefore + 0.410 + 1e-9, with.leanBefore + " vs "
            + without.leanBefore);
        onlyZeroIntoNegative(with.dyno);
        // The VE was right and stays right: the clear makes it read rich for a moment, not leaner.
        assertTrue(Math.abs(with.dyno.cellError(0, POWER_ROW, POWER_COL)) < 0.03,
            "VE error " + with.dyno.cellError(0, POWER_ROW, POWER_COL));
    }

    @Test
    void aWrongIdleTrimWithLearningOff() throws IniParsingException {
        // At idle the STFT may add 15 % only: a -20 % trim leaves the cylinder 8 % lean even with closed loop on.
        Result without = keyCycleCase(false, 1.0, -0.20, false, 0, 0, 32);
        Result with = keyCycleCase(true, 1.0, -0.20, false, 0, 0, 32);
        report("idle -20 %", without, with);
        assertEquals(0, without.clears);
        assertTrue(without.leanBefore > 30, "lean before: " + without.leanBefore);
        assertTrue(without.leanAfter > 9.5, "lean after: " + without.leanAfter);
        assertTrue(with.clears >= 1);
        assertTrue(with.leanBefore < without.leanBefore / 4, with.leanBefore + " vs " + without.leanBefore);
        // Not lean after the key cycle beyond the wideband's noise: over seeds 32 to 43 the fuel after the key is
        // between -0.75 % (this seed) and +1.5 %, a little rich where the session wrote the VE up while the trim
        // starved it.
        assertTrue(with.fuelAfterKey > -0.01 && with.fuelAfterKey < 0.05, "fuel after the key " + with.fuelAfterKey);
        assertTrue(with.leanAfter < 0.5, "lean after: " + with.leanAfter);
        onlyZeroIntoNegative(with.dyno);
    }

    @Test
    void aRightTrimWithLearningOn() throws IniParsingException {
        // The ECU's VE is 25 % rich and its learned -20 % trim is right. Pulls with overrun cuts move the STFT about.
        // The rescue may fire; if it does, the cell only runs richer, the ECU learns the trim back, and the VE
        // follows within the leaner limits.
        VeLiveDyno.Scenario pulls = VeLiveDyno.pulls(800, 1500, 5000, 40, 90);
        double[] worst = new double[2];
        int[] clears = new int[2];
        VeLiveDyno[] dynos = new VeLiveDyno[2];
        for (int run = 0; run < 2; run++) {
            VeLiveDyno dyno = new VeLiveDyno(33, (c, rpm, load) -> 0.8, 0.3, true);
            dyno.closedLoop = true;
            dyno.learning = true;
            dyno.modelWidebands();
            dyno.closedLoopDelay = 0;
            dyno.rescue = run == 1;
            dyno.trims = new double[][][]{trims(-0.20), trims(-0.20)};
            dyno.run(pulls, 5);
            dyno.startLive();
            dyno.run(pulls, 120);
            worst[run] = dyno.worstLean;
            clears[run] = dyno.clear == null ? 0 : dyno.clear.records().size();
            dynos[run] = dyno;
        }
        VeLiveDyno with = dynos[1];
        onlyZeroIntoNegative(with);
        assertTrue(worst[1] <= worst[0], "worst lean with " + worst[1] + " without " + worst[0]);
        // Every VE step in the session stays within the leaner limits: 5 % a step, 15 % a session.
        for (int c = 0; c < 2; c++) {
            for (int row = 0; row < VeAutotuneTestModel.LOAD_BINS_KPA.length; row++) {
                for (int col = 0; col < VeAutotuneTestModel.RPM_BINS.length; col++) {
                    List<Double> values = with.history()[c][row][col];
                    for (int i = 1; i < values.size(); i++) {
                        assertTrue(values.get(i) >= values.get(i - 1) * 0.95 - 0.1 - 1e-9, "step " + values);
                    }
                    assertTrue(values.get(values.size() - 1) >= values.get(0) * 0.85 - 0.1 - 1e-9, "session " + values);
                }
            }
        }
        assertEquals(0, clears[0]);
        System.out.println("right trim, learning on: clears with the rescue " + clears[1] + ", worst lean without "
            + worst[0] + " with " + worst[1]);
    }

    /**
     * The same right -20 % trim, learning on, the same pulls, with one clear forced 20 s into the session wherever the
     * engine is then (the trigger is left out of both runs): the clear only adds fuel, and every VE step after it
     * stays within the leaner limits while the ECU learns its trims back. The engine runs about as lean as without
     * the clear: over seeds 33 to 44 the worst lean after it is 5.7 to 7.7 % without and at most 1.9 points more with
     * it (this seed: 6.8 % and 7.0 %).
     */
    @Test
    void aForcedClearOfARightTrimOnlyAddsFuelAndTheVeFollowsByTheLeanerLimits() throws IniParsingException {
        VeLiveDyno.Scenario pulls = VeLiveDyno.pulls(800, 1500, 5000, 40, 90);
        double[] worst = new double[2];
        VeLiveDyno[] dynos = new VeLiveDyno[2];
        int cleared = 0;
        for (int run = 0; run < 2; run++) {
            VeLiveDyno dyno = new VeLiveDyno(33, (c, rpm, load) -> 0.8, 0.3, true);
            dyno.closedLoop = true;
            dyno.learning = true;
            dyno.modelWidebands();
            dyno.closedLoopDelay = 0;
            dyno.rescue = true;
            dyno.autoTrigger = false;
            dyno.trims = new double[][][]{trims(-0.20), trims(-0.20)};
            dyno.run(pulls, 5);
            dyno.startLive();
            dyno.run(pulls, 20);
            // The rescue begins a clear only while no upload waits ([tag:ve_trim_floor]): so does the forced one.
            while (dyno.uploadWaits()) {
                dyno.run(pulls, 0.1);
            }
            dyno.worstLean = 0;
            if (run == 1) {
                VeLeanRescue.Sample at = dyno.rescueFrames.newest(0);
                double before = dyno.pointError(0, at.x, at.y);
                dyno.beginClear(0);
                assertEquals(1, dyno.clear.records().size());
                cleared = dyno.clear.records().get(0).cleared;
                assertTrue(cleared > 0, "the clear wrote cells");
                assertTrue(dyno.pointError(0, at.x, at.y) >= before - 1e-9, "the clear only adds fuel: "
                    + dyno.pointError(0, at.x, at.y) + " vs " + before);
            }
            dyno.run(pulls, 100);
            worst[run] = dyno.worstLean;
            dynos[run] = dyno;
        }
        System.out.printf(java.util.Locale.ROOT, "forced clear of a right trim (%d cells): worst lean after it %.2f %% "
            + "without, %.2f %% with%n", cleared, 100 * worst[0], 100 * worst[1]);
        VeLiveDyno with = dynos[1];
        onlyZeroIntoNegative(with);
        for (int c = 0; c < 2; c++) {
            for (int row = 0; row < VeAutotuneTestModel.LOAD_BINS_KPA.length; row++) {
                for (int col = 0; col < VeAutotuneTestModel.RPM_BINS.length; col++) {
                    List<Double> values = with.history()[c][row][col];
                    for (int i = 1; i < values.size(); i++) {
                        assertTrue(values.get(i) >= values.get(i - 1) * 0.95 - 0.1 - 1e-9, "step " + values);
                    }
                    assertTrue(values.get(values.size() - 1) >= values.get(0) * 0.85 - 0.1 - 1e-9, "session " + values);
                }
            }
        }
        assertTrue(worst[1] <= worst[0] + 0.025, "worst lean with " + worst[1] + " without " + worst[0]);
    }

    /**
     * A lean VE under a wrong trim: clears and VE writes both happen in one session. That a VE write does not wait
     * for a clear is shown on a shared link by {@link VeLeanRescuePaneTest}.
     */
    @Test
    void clearsAndVeWritesBothHappenUnderALeanVe() throws IniParsingException {
        // A lean VE (8 % short) under a wrong -18 % trim: richer VE writes are due while clears run.
        VeLiveDyno dyno = new VeLiveDyno(34, (c, rpm, load) -> 1.08, 0.3, true);
        dyno.closedLoop = true;
        dyno.learning = false;
        dyno.modelWidebands();
        dyno.closedLoopDelay = 0;
        dyno.rescue = true;
        dyno.trims = new double[][][]{trims(-0.18), trims(0)};
        VeLiveDyno.Scenario where = VeLiveDyno.hold(POWER_ROW, POWER_COL);
        dyno.run(where, 5);
        dyno.startLive();
        dyno.run(where, 30);
        assertTrue(dyno.clear.records().size() >= 1);
        assertTrue(dyno.ecu.edits > 0);
        onlyZeroIntoNegative(dyno);
    }

    /** The clear runs in the session, only the setting is off: no trim is ever written. With it on, the same run clears. */
    @Test
    void offWritesNoTrim() throws IniParsingException {
        for (boolean setting : new boolean[]{false, true}) {
            VeLiveDyno dyno = new VeLiveDyno(31, (c, rpm, load) -> 1.0, 0.3, true);
            dyno.closedLoop = true;
            dyno.learning = false;
            dyno.modelWidebands();
            dyno.closedLoopDelay = 0;
            dyno.rescue = true;
            dyno.rescueSetting = setting;
            dyno.trims = new double[][][]{trims(-0.18), trims(0)};
            VeLiveDyno.Scenario where = VeLiveDyno.hold(POWER_ROW, POWER_COL);
            dyno.run(where, 5);
            dyno.startLive();
            dyno.run(where, 40);
            assertNotNull(dyno.clear);
            assertEquals(!setting, dyno.trimWrites.isEmpty(), "setting " + setting);
            assertEquals(!setting, dyno.clear.records().isEmpty(), "setting " + setting);
        }
    }
}
