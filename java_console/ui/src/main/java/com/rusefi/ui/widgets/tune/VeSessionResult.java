package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession;
import com.rusefi.autotune.LiveTuning;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * [tag:ve_result_card] What the card at Stop says, from plain arrays. Display only: it asks for no proposal and nothing
 * learns, writes or burns from it. A table is counted when live tuning could write it in the session and it can be
 * learned now; every other table is in no line. The cells at the session limit are those of Stop, whatever happens to
 * them later; everything else is counted again at each {@link #update}.
 */
final class VeSessionResult {
    enum Line { DONE, MORE_TIME, LOOK_FIRST }
    static final String CHECK_WHAT_ELSE_READS_LEAN = "First check what else reads lean: spark (plugs, coils), an "
        + "exhaust leak, injectors at full duty, low fuel pressure, or the wideband itself.";
    static final String CHECK_ENGINE_AND_WIDEBAND = "Check the engine and the wideband reading first.";

    /** The cells that have data and need more: what {@link Line#MORE_TIME} outlines and the next step names. */
    private static final VeCellNeed.Look[] MORE_TIME = {VeCellNeed.Look.STILL_OFF, VeCellNeed.Look.RIDE_MORE};

    static final String BLIND = "By these readings only. The tab cannot see an exhaust leak, engine knock, a wrong "
        + "wideband or a wrong target table.";

    static VeSessionResult atStop(AutotuneSession.Result snapshot, LiveTuning live) {
        int count = snapshot.tables.size();
        String[] names = new String[count];
        boolean[] chosen = new boolean[count];
        boolean[] learnable = new boolean[count];
        boolean[][][] limited = new boolean[count][][];
        double[][][] errors = new double[count][][];
        VeCellNeed.Look[][][] looks = new VeCellNeed.Look[count][][];
        for (int bank = 0; bank < count; bank++) {
            AutotuneSession.Table table = snapshot.tables.get(bank);
            names[bank] = table.title;
            chosen[bank] = live.selected(bank);
            learnable[bank] = table.stopMessage == null;
            limited[bank] = new boolean[table.rows][table.columns];
            errors[bank] = new double[table.rows][table.columns];
            looks[bank] = new VeCellNeed.Look[table.rows][table.columns];
            for (AutotuneSession.Cell cell : table.cells) {
                limited[bank][cell.row][cell.column] = VeCellNeed.atLimit(cell.proposal);
                errors[bank][cell.row][cell.column] = VeCellExplanation.remaining(cell.errorPercent);
                looks[bank][cell.row][cell.column] = VeCellNeed.of(cell, false, false, false).look;
            }
        }
        VeSessionResult result = new VeSessionResult(names, chosen, limited, errors);
        result.update(looks, learnable, true);
        return result;
    }

    private final String[] names;
    private final boolean[] chosen;
    private final boolean[][][] atLimit;
    private final double[][][] stillOff;
    private VeCellNeed.Look[][][] looks;
    private boolean[] learnable;
    private boolean connected;

    /**
     * @param names    one per VE table of the tune
     * @param chosen   per table: live tuning could write it in this session
     * @param atLimit  per table and stored cell: at the session limit at Stop
     * @param stillOff per table and stored cell, for those cells: per cent, + lean; NaN without a number
     */
    VeSessionResult(String[] names, boolean[] chosen, boolean[][][] atLimit, double[][][] stillOff) {
        this.names = names;
        this.chosen = chosen;
        this.atLimit = atLimit;
        this.stillOff = stillOff;
        looks = new VeCellNeed.Look[names.length][0][0];
        // Until the first update: a table that live tuning wrote was one it could learn.
        learnable = chosen.clone();
    }

    /** Counts again. @param connected the ECU is connected and runs this tune */
    void update(VeCellNeed.Look[][][] looks, boolean[] learnable, boolean connected) {
        this.looks = looks;
        this.learnable = learnable;
        this.connected = connected;
    }

    /** Only session-limit membership and its measured error stay fixed at Stop. */
    void refresh(List<VeCellGrid> grids) {
        for (int bank = 0; bank < grids.size(); bank++) {
            VeCellGrid grid = grids.get(bank);
            learnable[bank] = grid.tune.stopMessage == null;
            for (AutotuneSession.Cell cell : grid.tune.cells) {
                looks[bank][cell.row][cell.column] = grid.view.look(grid.view.displayed(cell));
            }
        }
    }

    /** The VE tables of the tune, counted or not. */
    int tables() {
        return names.length;
    }

    private boolean counted(int table) {
        return chosen[table] && learnable[table];
    }

    /** Some table is counted. */
    boolean shows() {
        for (int t = 0; t < names.length; t++) {
            if (counted(t)) {
                return true;
            }
        }
        return false;
    }

    private boolean allCounted() {
        for (int t = 0; t < names.length; t++) {
            if (!counted(t)) {
                return false;
            }
        }
        return true;
    }

    String doneText() {
        int[] done = count(VeCellNeed.Look.DONE);
        // A table that is left out may hold done cells of an earlier session: "none" would be untrue then.
        return "Done: " + (sum(done) == 0 && allCounted() ? "none yet" : numbers(done, true)) + ".";
    }

    @Nullable
    String restText() {
        List<String> parts = new ArrayList<>();
        for (VeCellNeed.Look look : VeCellNeed.COUNTED) {
            int[] cells = count(look);
            if (look != VeCellNeed.Look.DONE && sum(cells) > 0) {
                parts.add(look.label + ": " + numbers(cells, true) + ".");
            }
        }
        return parts.isEmpty() ? null : String.join(" ", parts);
    }

    @Nullable
    String lookText() {
        int[] lean = new int[names.length];
        int[] rich = new int[names.length];
        int[] noNumber = new int[names.length];
        for (int t = 0; t < names.length; t++) {
            for (int[] cell : cells(Line.LOOK_FIRST, t)) {
                double error = stillOff[t][cell[0]][cell[1]];
                int[] group = error > 0 ? lean : error < 0 ? rich : noNumber;
                group[t]++;
            }
        }
        List<String> parts = new ArrayList<>();
        if (sum(lean) > 0) {
            parts.add(numbers(lean, false) + " at the session limit at Stop, still lean. "
                + CHECK_WHAT_ELSE_READS_LEAN);
        }
        if (sum(rich) > 0) {
            parts.add(numbers(rich, false) + " at the session limit at Stop, still rich.");
        }
        if (sum(noNumber) > 0) {
            parts.add(numbers(noNumber, false) + " at the session limit at Stop.");
        }
        if (sum(rich) + sum(noNumber) > 0) {
            parts.add(CHECK_ENGINE_AND_WIDEBAND);
        }
        return parts.isEmpty() ? null : "Look at these first: " + String.join(" ", parts);
    }

    /** The first step that fits; none while the ECU is away or runs another tune. */
    @Nullable
    String nextText() {
        if (!connected) {
            return null;
        }
        if (lookText() != null) {
            return "Next: check those things before the next Start.";
        }
        List<String> more = new ArrayList<>();
        for (VeCellNeed.Look look : MORE_TIME) {
            if (sum(count(look)) > 0) {
                more.add('"' + look.label + '"');
            }
        }
        boolean blank = sum(count(VeCellNeed.Look.NO_DATA)) > 0;
        if (blank && more.isEmpty() && sum(count(VeCellNeed.Look.DONE)) == 0) {
            return "Next: press Start and hold one point steady until the box says to move on.";
        }
        if (!more.isEmpty()) {
            return "Next: press Start and hold the cells under " + String.join(" and ", more)
                + ". The To do view shows them.";
        }
        List<String> counted = new ArrayList<>();
        for (int t = 0; t < names.length && !allCounted(); t++) {
            if (counted(t)) {
                counted.add(names[t]);
            }
        }
        return "Next: no " + (counted.isEmpty() ? "" : String.join(" or ", counted) + " ")
            + "cell is left under \"" + VeCellNeed.Look.STILL_OFF.label + "\" or \"" + VeCellNeed.Look.RIDE_MORE.label
            + "\", by these readings."
            + (blank ? " Cells with little or no data are still open." : "");
    }

    /**
     * Stored {row, col} of the line's cells in this table, for {@link Line#MORE_TIME} only those of {@link #MORE_TIME}:
     * the cells with no data yet are most of the table, and outlining them would hide the few to go to. Empty for a
     * table that is left out.
     */
    List<int[]> cells(Line line, int table) {
        if (!counted(table)) {
            return Collections.emptyList();
        }
        List<int[]> cells = new ArrayList<>();
        if (line == Line.DONE) {
            add(cells, table, VeCellNeed.Look.DONE);
        } else if (line == Line.MORE_TIME) {
            add(cells, table, MORE_TIME);
        } else {
            for (int row = 0; row < atLimit[table].length; row++) {
                for (int col = 0; col < atLimit[table][row].length; col++) {
                    if (atLimit[table][row][col]) {
                        cells.add(new int[]{row, col});
                    }
                }
            }
        }
        return cells;
    }

    private void add(List<int[]> cells, int table, VeCellNeed.Look... wanted) {
        for (int row = 0; row < looks[table].length; row++) {
            for (int col = 0; col < looks[table][row].length; col++) {
                for (VeCellNeed.Look look : wanted) {
                    if (looks[table][row][col] == look) {
                        cells.add(new int[]{row, col});
                    }
                }
            }
        }
    }

    /** Per table; 0 for one that is left out. */
    private int[] count(VeCellNeed.Look... wanted) {
        int[] counts = new int[names.length];
        for (int t = 0; t < names.length; t++) {
            if (counted(t)) {
                List<int[]> cells = new ArrayList<>();
                add(cells, t, wanted);
                counts[t] = cells.size();
            }
        }
        return counts;
    }

    private static int sum(int[] counts) {
        int sum = 0;
        for (int count : counts) {
            sum += count;
        }
        return sum;
    }

    /** "Rear 36, Front 34" of the counted tables; "36 cells" in a tune with one table. */
    private String numbers(int[] counts, boolean zeros) {
        if (names.length == 1) {
            return counts[0] + (counts[0] == 1 ? " cell" : " cells");
        }
        List<String> parts = new ArrayList<>();
        for (int t = 0; t < names.length; t++) {
            if (counted(t) && (zeros || counts[t] > 0)) {
                parts.add(names[t] + " " + counts[t]);
            }
        }
        return String.join(", ", parts);
    }
}
