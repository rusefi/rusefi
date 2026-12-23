package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;

/** The cells of tables, or of a live session's tables, as the VE Autotune table shows them, for tests of its words. */
final class VeTestCells implements VeTableCells.Source {
    private final List<VeAutotune> tunes;
    private final VeLimits limits;
    @Nullable
    private final VeLiveSession session;

    private VeTestCells(List<VeAutotune> tunes, VeLimits limits, @Nullable VeLiveSession session) {
        this.tunes = tunes;
        this.limits = limits;
        this.session = session;
    }

    /** Tables outside live tuning: what Apply would do. */
    static VeTableCells of(VeLimits limits, VeAutotune... tunes) {
        return new VeTableCells(new VeTestCells(Arrays.asList(tunes), limits, null), () -> 0);
    }

    /** A live session's tables. */
    static VeTableCells of(VeLiveSession session, VeLimits limits) {
        return new VeTableCells(new VeTestCells(session.tunes, limits, session), () -> 0);
    }

    @Override
    public int count() {
        return tunes.size();
    }

    @Override
    public VeAutotune tune(int table) {
        return tunes.get(table);
    }

    @Override
    public VeCellProposal proposal(int table, int row, int col) {
        // As the pane: what the session shows, and outside it the same rule ([tag:ve_removal_waits_for_since_write]).
        return session != null ? session.shownProposal(table, row, col) : tunes.get(table).shownProposal(row, col);
    }

    @Override
    public double sinceStart(int table, int row, int col) {
        return session != null ? session.fuelChange(table, row, col) : Double.NaN;
    }

    @Override
    public boolean live() {
        return session != null;
    }

    @Override
    public VeLimits limits() {
        return limits;
    }

    @Override
    public long stamp() {
        return 0;
    }

    /** As the pane: the share of the proposal that decides the cell while the session writes. */
    @Override
    public double dueShare(int table, int row, int col) {
        return session != null ? session.dueShare(table, row, col) : Double.NaN;
    }
}
