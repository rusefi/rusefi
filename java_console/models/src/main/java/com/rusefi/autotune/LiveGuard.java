package com.rusefi.autotune;

import java.util.Arrays;
import java.util.List;

/**
 * Watches every live frame per cylinder for a cylinder running much leaner than its target at high load. Lean running
 * is only reported: it never stops or delays writing, since adding fuel is what cures it. A wideband that does not read
 * is no lean reading: its cylinder only waits, as the engine learns nothing from it, and nothing stops its table. The
 * warning starts at the lower of the operator's high-load start and its default ({@link Limits#warningRows}), so
 * raising the setting never hides it. Cuts, shifts and starting make the exhaust read lean or the sensor read free air
 * on purpose, so they do not count; a throttle lift leaves high load. Lean is judged against the richer of the tune's
 * target and the target live tuning aims at with the tune's temperature enrichment on top
 * ([tag:ve_effective_target]), so enrichment never hides it.
 */
final class LiveGuard {
    /** Measured lambda this much above target counts as lean. */
    static final double LEAN_SHARE = 0.15;
    /** Lean at high load for longer than this is reported. */
    static final double LEAN_SECONDS = 0.5;
    /** The report stays this long after the last lean reading, so it does not flicker. */
    static final double LEAN_SHOW_SECONDS = 1;

    private final List<Autotune> tunes;
    /** Per table, the rows where a lean reading is warned of. */
    private final boolean[][] warningRows;
    private final double[] leanSince;
    private final double[] lastLean;
    /** Per table, the operating point (rpm and load axis values) of the newest lean reading. */
    private final double[] leanX;
    private final double[] leanY;

    LiveGuard(List<Autotune> tunes, Limits limits) {
        this.tunes = tunes;
        warningRows = new boolean[tunes.size()][];
        for (int t = 0; t < tunes.size(); t++) {
            warningRows[t] = tunes.get(t).warningRows(limits);
        }
        leanSince = new double[tunes.size()];
        lastLean = new double[tunes.size()];
        leanX = new double[tunes.size()];
        leanY = new double[tunes.size()];
        Arrays.fill(leanSince, Double.NaN);
        Arrays.fill(lastLean, Double.NaN);
    }

    /** Conditions that make the exhaust read lean, or the sensor read free air, on purpose. */
    private static final int LEAN_ON_PURPOSE = SampleGates.bit(RejectReason.FUEL_CUT)
        | SampleGates.bit(RejectReason.IGNITION_CUT) | SampleGates.bit(RejectReason.GEAR_SHIFT)
        | SampleGates.bit(RejectReason.STARTING);

    /**
     * @param held the frame's conditions over {@link SampleGates#HELD}, active or held off after they ended
     * @param afterStart after-start enrichment runs
     * @param wideband per table, why this frame's wideband reading cannot be used, or null
     */
    void add(AutotuneFrame frame, int held, boolean afterStart, RejectReason[] wideband) {
        double rpm = frame.get(SampleGates.RPM);
        boolean running = rpm >= SampleGates.MIN_RPM && rpm <= SampleGates.MAX_RPM;
        boolean fuelled = running && (held & LEAN_ON_PURPOSE) == 0 && !afterStart;
        for (int c = 0; c < tunes.size(); c++) {
            Autotune tune = tunes.get(c);
            boolean lean = fuelled && wideband[c] == null && highLoad(tune, warningRows[c], frame)
                && tune.leannessForWarning(frame.values) > 1 + LEAN_SHARE;
            leanSince[c] = !lean ? Double.NaN : Double.isNaN(leanSince[c]) ? frame.time : leanSince[c];
            if (lean && frame.time - leanSince[c] >= LEAN_SECONDS) {
                lastLean[c] = frame.time;
                leanX[c] = tune.ve.xValue(frame.values);
                leanY[c] = tune.ve.yValue(frame.values);
            }
        }
    }

    private static boolean highLoad(Autotune tune, boolean[] rows, AutotuneFrame frame) {
        double y = tune.ve.yValue(frame.values);
        if (!Double.isFinite(y)) {
            return false;
        }
        TableRebin.Bin row = TableRebin.bin(y, tune.ve.y);
        int nearest = row.fraction < 0.5 ? row.index : row.index + 1;
        return rows[nearest];
    }

    /** The table's cylinder ran more than {@link #LEAN_SHARE} leaner than its target at high load just now. */
    boolean lean(int table, double now) {
        return !Double.isNaN(lastLean[table]) && now - lastLean[table] <= LEAN_SHOW_SECONDS;
    }

    /**
     * [tag:ve_locked_share] The lock rule holds readings back from the unlocked cells around where the table's cylinder
     * ran lean last, so none of them gets fuel for it.
     */
    boolean leanHeldByLocks(int table) {
        return tunes.get(table).heldByLocks(leanX[table], leanY[table]);
    }

    /** The cell nearest to where the table's cylinder ran lean last, as {row, col}. */
    int[] leanCell(int table) {
        Autotune tune = tunes.get(table);
        TableRebin.Bin row = TableRebin.bin(leanY[table], tune.ve.y);
        TableRebin.Bin column = TableRebin.bin(leanX[table], tune.ve.x);
        return new int[]{row.fraction < 0.5 ? row.index : row.index + 1,
            column.fraction < 0.5 ? column.index : column.index + 1};
    }
}
