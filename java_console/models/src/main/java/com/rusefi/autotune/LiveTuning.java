package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;

import java.util.Arrays;
import java.util.List;

/** One run, with independent bank clocks and a fixed starting image for cumulative limits. */
public final class LiveTuning {
    private final AutotuneEngine engine;
    private final LiveSession session;
    private final LiveGuard guard;
    private double latest = Double.NaN;

    LiveTuning(AutotuneEngine engine, List<Autotune> tables, boolean[] selected, IniFileModel ini,
               ConfigurationImage baseline) {
        if (selected.length != tables.size()) {
            throw new IllegalArgumentException("Select one entry per VE table");
        }
        this.engine = engine;
        Limits limits = tables.get(0).limits();
        guard = new LiveGuard(tables, limits);
        session = new LiveSession(tables, selected, baseline, limits, LtftTrims.correctionEnabled(ini, baseline));
        boolean any = false;
        for (int i = 0; i < selected.length; i++) {
            if (selected[i] && !session.writable(i)) {
                throw new IllegalArgumentException(tables.get(i).stopMessage());
            }
            any |= selected[i];
        }
        if (!any) {
            throw new IllegalArgumentException("Select at least one VE table");
        }
    }

    void sample(AutotuneFrame frame) {
        latest = frame.time;
        guard.add(frame, engine.liveHeld, engine.liveAfterStart, engine.liveWideband);
    }

    public boolean lean(int bank) {
        return guard.lean(bank, latest);
    }

    public CellProposal proposal(int bank, int row, int column) {
        return session.shownProposal(bank, row, column);
    }

    /** For replay, evaluate one decision against the current evidence without sending or confirming it. */
    public ConfigurationImage simulate(double now, ConfigurationImage image) {
        boolean[] settled = new boolean[engine.judgedTimes().length];
        Arrays.fill(settled, true);
        session.at(now);
        LiveSession.Write due = session.next(engine.judgedTimes(), null, settled, false);
        ConfigurationImage copy = image.clone();
        if (due != null) {
            due.apply(copy);
        }
        return copy;
    }
}
