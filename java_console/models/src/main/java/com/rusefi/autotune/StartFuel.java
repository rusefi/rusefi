package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;

import java.util.List;

/** [tag:ve_restore_after_move] Reconstruct the starting fuel after a confirmed LTFT reset.
 * Only used with verified zero current trims. An excluded negative trim must stay excluded.
 */
final class StartFuel {
    private StartFuel() {
    }

    static ConfigurationImage cleared(ConfigurationImage start, List<Autotune> tables,
                                      double[][][] initial, ApplyReview move) {
        ConfigurationImage result = start.clone();
        for (int bank = 0; bank < tables.size(); bank++) {
            Autotune tune = tables.get(bank);
            int index = tune.trimBank - 1;
            for (int row = 0; row < tune.ve.y.length; row++) {
                for (int col = 0; col < tune.ve.x.length; col++) {
                    double trim = initial[index][row][col];
                    if (trim < 0 && (move.plan.leavesOut(bank, row, col)
                            || Math.abs(move.trims[index][row][col]) <= ApplyPlan.NO_TRIM)) {
                        continue;
                    }
                    double ve = tune.readVe(start, row, col);
                    if (Math.abs(trim) > ApplyPlan.NO_TRIM) {
                        tune.writeVe(result, row, col, tune.inBounds(ve * (1 + trim), ve));
                    }
                }
            }
        }
        return result;
    }
}
