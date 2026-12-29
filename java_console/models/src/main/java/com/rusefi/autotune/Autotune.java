package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.TableModel;
import com.opensr5.ini.TsStringFunction;
import com.opensr5.ini.VeAnalyzeFilter;
import com.opensr5.ini.VeAnalyzeMap;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.ScalarIniField;

import com.rusefi.config.Field;
import com.rusefi.config.FieldType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Estimates VE corrections for one active INI map (one cylinder on hd81). Each accepted sample compares
 * the measured lambda with the ECU's final target and accounts for every correction that multiplied the
 * table's fuel: closed-loop (EGO), long-term trim while it corrects, and the IAT / CLT coefficients.
 * Readings beyond the table are not learned. Each point is spread over the four cells around it with the
 * ECU's own interpolation weights; {@link CellStatistics} keeps robust statistics per cell, and a cell
 * offers a bounded correction once it has enough clean data. The supplied tune image stays unchanged.
 */
final class Autotune {
    /** Clean weight (25 Hz samples) a cell needs before it may change. */
    static final double MIN_WEIGHT = 5;
    /**
     * Clean weight at which the full measured change is offered to a cell near its target (a need under
     * {@link #FAR_NEED}); less offers a share of it ({@link #fullWeight}). Also the weight a cell is written at while
     * the operating point holds ({@code VeLiveSession#due}).
     */
    static final double FULL_WEIGHT = 25;
    /**
     * The fast rule, the owner's "adjusting faster if the AFR is farther from target": a cell whose full measured need
     * is this far from its fuel or farther, either way, gets its whole change at {@link #FAST_WEIGHT} instead of
     * {@link #FULL_WEIGHT}. 3 %: 4 % gains little, and a cell nearer than that stays on the slower pace, which keeps
     * the steps near the target small. With a 2 % leave-alone band a cell can come to rest up to about 2.5 % from its
     * target.
     */
    static final double FAR_NEED = 0.03;
    /**
     * The clean weight at which a cell at least {@link #FAR_NEED} off gets its whole change and is written at a hold
     * (about 1 s of 10 Hz data). Both directions and every load, also taking fuel out at high load: the owner chose it
     * ("Fast everywhere"), knowing that after a short false rich reading at high load the engine runs lean more often.
     */
    static final double FAST_WEIGHT = 10;
    /**
     * [tag:ve_locked_share] The largest share of a reading, by interpolation weight, that may sit on locked cells for
     * the reading to change the unlocked cells around it. A locked cell cannot answer, so a reading that sits mostly on
     * locked cells stays off whatever its unlocked cells get, and each of them takes the whole error: without this limit
     * they are corrected again and again, far past what the engine needs. Rich and lean count alike; the locked cells
     * themselves take their data as ever, and with no cell locked nothing is held back ({@link #spread}).
     */
    static final double MAX_LOCKED_SHARE = 0.25;
    /**
     * The smallest change worth writing (with a narrower leave-alone band, that band) and the band a lean reading in a
     * high-load row never goes past ({@link #doneWithin}), whatever the operator's band
     * ({@link Limits#DEFAULT_DONE_WITHIN_PERCENT}).
     */
    static final double DEADBAND = 0.005;
    /**
     * [tag:ve_done_hold] A done cell stays done while it needs less fuel by less than this many times the tolerance,
     * so that the scatter of its estimate does not flip the mark and take fuel out on noise. A cell that needs more
     * fuel than the tolerance is never held ({@link #doneWithin}). Used only where the hold is switched on
     * ({@link #doneHold}).
     */
    static final double DONE_HOLD = 2;
    /**
     * The operating point holds when it stays this long within {@link #HOLD_BIN_SHARE} of a bin, at most
     * {@link #HOLD_RPM} and {@link #HOLD_LOAD} (load in stored units) from where it settled: the point itself, or its
     * average ({@link #AVERAGE_SECONDS}) within {@link #AVERAGE_TOLERANCE_SHARE} of that.
     */
    static final double HOLD_SECONDS = 1;
    static final double HOLD_BIN_SHARE = 0.25;
    static final double HOLD_RPM = 100;
    static final double HOLD_LOAD = 3;
    /**
     * [tag:ve_hold_average] Time constant of the averaged operating point that tells a held idle: its jitter (36 rpm
     * from frame to frame on the bike, a quarter of a bin there) moves the point itself out of the hold tolerance
     * within a few frames, so a tuner staying on the idle cell rarely held. Half of {@link #HOLD_SECONDS} averages
     * the jitter down as much as a mean over one second does, at any frame rate; a sweep moves the average as fast as
     * the point, only this much later. A hold that only the average shows adds fuel only ({@code VeLiveSession#due}).
     */
    static final double AVERAGE_SECONDS = HOLD_SECONDS / 2;
    /**
     * The share of the hold tolerance the averaged point may move. Averaging takes most of the jitter out, so the
     * average gets half the point's tolerance: a roll at 50 rpm/s leaves it through the bike's idle bins (25 to 31 rpm)
     * within half a second, and the residue of the jitter in the average rarely lets one hold.
     */
    static final double AVERAGE_TOLERANCE_SHARE = 0.5;
    /** Running time of one {@link #sample} call. */
    static final double NOMINAL_FRAME_SECONDS = 0.1;
    /**
     * Running time before the off-table share may stop a table whose units are not proven. Real deceleration can sit
     * below the first load breakpoint for seconds.
     */
    static final double UNITS_CHECK_SECONDS = 5;
    /** On-table time in which the ECU's own VE agreed with the table lookup that proves the load units right. */
    static final double UNITS_PROOF_SECONDS = 1;
    static final double OFF_TABLE_SHARE = 0.5;
    static final double ECU_VE_TOLERANCE = 0.02;
    static final double ECU_VE_MIN_TOLERANCE = 0.5;
    static final String UNSUPPORTED_FIRMWARE = "VE Autotune needs newer firmware. Update the ECU firmware to use it.";
    final VeAnalyzeMap map;
    final Grid ve;
    private final Grid target;
    final MapChannels inputs;
    /** The firmware reads this bank's lambda from a CAN wideband, so its ready flags mean something. */
    final boolean canWideband;
    /** Why this table can never be learned with this tune, or null. */
    final String blocked;
    private final RejectReason blockedReason;
    private final double min;
    private final double max;
    /** The clean points of each cell; flagged readings count only as weight set aside. */
    final CellStatistics stats;
    /**
     * [tag:ve_reversion_adds_fuel] At high load a lean reading is never set aside as exhaust reversion: the owner's
     * rule "always add fuel". These are {@link #stats} with every flagged point whose own correction asks for more
     * fuel learned too in the cells of the {@link #guardedRows} (the rows where the LEAN card warns), as a clean point
     * would be. Only a proposal that adds fuel comes from them ({@link #leanAddition}), so taking fuel out and the trim
     * floor still see only clean data: no reading set aside before ever decides a leaner write. Flagged readings that
     * read on target or rich (the gate widens its flag
     * to neighbours) stay set aside everywhere.
     */
    final CellStatistics leanStats;
    /** Per cell, the time of the newest point {@link #leanStats} learned there; NaN while none did. */
    private final double[][] leanLastData;
    /**
     * Running time of flagged readings learned in {@link #guardedRows} all the same ([tag:ve_reversion_adds_fuel]),
     * without the share the lock rule holds back ([tag:ve_locked_share]).
     */
    double reversionLearnedSeconds;
    /** Harness seam: false keeps the reversion hold at high load as it was before [tag:ve_reversion_adds_fuel]. */
    private boolean reversionAddsFuel = true;
    /**
     * [tag:ve_flagged_fuel_excess] Per cell, how much more fuel than its clean data asked for it got from additions of
     * flagged readings ({@link #leanAddition}), as a ratio: 1 while none. Each such write that was sent multiplies it
     * by {@code newVe / max(fuel before, what the clean proposal would have written if it adds fuel)}; each write
     * that takes fuel out of the cell shrinks it by the same ratio, never below 1 ({@link #flaggedFuelTakenOut}). It
     * lives as long as this object, through Stop, Start and cleared data (the fuel is still in the table), and the pane
     * carries it into the next object when Reset data or a setting drops the data while the table reads the same; when
     * Restore puts the VE at a session's Start back, it goes back to what it was at that Start
     * ({@link #restoreFlaggedFuel}).
     */
    private final double[][] flaggedFuel;
    /** Harness seam: false lets taking fuel out ignore {@link #flaggedFuel}, as before the rule. */
    private boolean flaggedFuelCounts = true;
    /** The operator's limits and high-load start this table works with; {@link #highLoad} follows them. */
    private Limits limits = Limits.DEFAULTS;
    /** The VE load is MAP, stored in kPa. */
    final boolean mapBased;
    /** The unit the load breakpoints are shown in. */
    final String loadUnit;
    /** The closed loop's add limits, for the reversion check. */
    final ReversionGate.Rails rails;
    /** Harness seam: one step limit both ways instead of the normal ones; infinite to see the full correction. */
    double stepLimitForHarness = Double.NaN;
    /**
     * [tag:ve_hold_average] Test seam: whether the averaged point counts for a hold in every row, with the writer's
     * extra additions between its decisions. Live tuning never switches it on: with it off a hold is the point's own,
     * except below the high-load rows, where the averaged point's hold counts all the same, and in the warning rows,
     * where it counts for adding fuel ([tag:ve_idle_average_hold]), and the writer sends the session's decisions one
     * write at most every second and, in between, clean fuel additions due in the high-load rows as soon as they are
     * due ([tag:ve_high_load_addition_now]).
     */
    boolean averageHold;
    /**
     * [tag:ve_done_hold] Whether a done cell is held ({@link #DONE_HOLD}). Off: a held cell keeps its old data, so a
     * cell that turns lean after a hold crosses the tolerance later than one whose rich need was written and whose
     * data started afresh, and adding fuel later is never allowed. Only tests switch it on
     * ({@link #holdDoneForUnitTest}); with it off nothing marks, keeps or reads the hold.
     */
    private boolean doneHold;
    /** Collected seconds per first reason not to learn. */
    final double[] rejectSeconds = new double[RejectReason.values().length];
    private double runningSeconds;
    private double offTableSeconds;
    private double provenSeconds;
    boolean unitsMismatch;
    /** The ECU's own VE matched the lookup long enough: the load reading and the table use the same units. */
    boolean unitsProven;
    /** The fuel bank whose long-term trims multiply this table's fuel (1-based), 0 when unknown. */
    final int trimBank;
    /** Rows at or above where {@link #limits} say high load starts. */
    boolean[] highLoad;
    /**
     * Rows whose points are learned without waiting for the wall film ({@link #spread}): where high load starts by
     * default, whatever the operator set, so that the setting never delays fuel for a lean cell nor lets film tails in.
     */
    final boolean[] filmFreeRows;
    /** The rows of the newest other limits asked for, and those limits. */
    private Limits otherLimits;
    private boolean[] otherRows;
    /** The guarded rows of the newest limits asked for, and those limits. */
    private Limits guardedLimits;
    private boolean[] guardedRows;
    /** The ECU's learned trim per cell as a fraction; null counts none. */
    @Nullable
    private double[][] trims;
    /** The ECU's remove limit for the preview's left-out trims, as a fraction; NaN folds every trim. */
    private double leftOutRemoveLimit = Double.NaN;
    private final boolean[][] locked;
    // Display evidence only. Store fuel so that a later verified trim can be accounted for.
    private final double[][] fitBeforeEdit;
    /** Per cell, the time of the newest clean point that reached it; NaN while none did. */
    private final double[][] lastData;
    /** Per cell, the tune's IAT x CLT enrichment at the newest clean point that reached it; NaN while none did. */
    private final double[][] cellEnrichment;
    /**
     * [tag:ve_trim_other_load] Per cell, the most negative long-term trim the ECU applied ({@link #appliedTrim}) among
     * the clean points in the cell's data, as a fraction: {@link Double#POSITIVE_INFINITY} while the data holds none,
     * NaN once a point whose applied trim was not reported reached it. It starts again where the cell's data does.
     */
    private final double[][] cellAppliedTrim;
    /** The enrichment of the point being learned, and of the newest frame. */
    private double pointEnrichment = Double.NaN;
    /** The trim the ECU applied to the point being learned ({@link #appliedTrim}). */
    private double pointAppliedTrim = Double.NaN;
    private double enrichmentNow = Double.NaN;
    private final double[][] fuelRatio;
    /** Per cell, from when on the ECU ran the cell's current VE; points before that around it are not learned. */
    private final double[][] changedAt;
    /** Cells whose data a write or a hand edit cleared since this tune was read ({@link #dataCleared}); Apply too. */
    private final boolean[][] dataCleared;
    /** Cells edited outside VE Autotune that the ECU may not run yet. */
    private final List<int[]> edited = new ArrayList<>();
    /** Where and since when the operating point holds still, and its average; NaN before the first point. */
    private final Anchor anchor = new Anchor(1);
    private final Anchor averageAnchor = new Anchor(AVERAGE_TOLERANCE_SHARE);
    /** The operating point averaged over {@link #AVERAGE_SECONDS}, and the time of the newest point in it. */
    private double averageX = Double.NaN;
    private double averageY = Double.NaN;
    private double averageTime = Double.NaN;
    /** Counts every change of the cell statistics, so views know when to redraw. */
    int updates;
    /** Last judged or previewed point, in the units the user shows (AFR or lambda). */
    double measured;
    double desired;
    double ego;
    /** The IAT and CLT fuel coefficients of the last judged or previewed point, for the effective target shown. */
    Enrichment enrichment = Enrichment.NONE;
    /** Last point's correction for the VE table, NaN when it could not be computed. */
    double factor;
    /**
     * [tag:ve_range_edge] -1 when the last previewed point reads at or past the rich edge of what one reading measures
     * and counts at that edge ({@link CellStatistics#edge}), +1 at or past the lean edge, 0 otherwise or when it is
     * not usable.
     */
    int readingEdge;
    /** [tag:ve_band_live] The leave-alone band in force in percent, NaN for the band of the limits asked with. */
    private double bandInForce = Double.NaN;
    /** Why the last point was not learned, null when it was usable. */
    RejectReason reason;

    Autotune(IniFileModel ini, ConfigurationImage image, VeAnalyzeMap map) {
        this.map = map;
        ve = new Grid(ini, image, map.getTableName());
        target = new Grid(ini, image, map.getLambdaTargetTableName());
        if (ve.field.getScaleExpression() != null) {
            throw new IllegalArgumentException("Variable VE scale is unsupported");
        }
        min = number(ve.field.getMin(), ini, image);
        max = number(ve.field.getMax(), ini, image);
        stats = new CellStatistics(ve.y.length, ve.x.length);
        leanStats = new CellStatistics(ve.y.length, ve.x.length);
        locked = new boolean[ve.y.length][ve.x.length];
        fitBeforeEdit = new double[ve.y.length][ve.x.length];
        for (double[] row : fitBeforeEdit) {
            Arrays.fill(row, Double.NaN);
        }
        lastData = new double[ve.y.length][ve.x.length];
        leanLastData = new double[ve.y.length][ve.x.length];
        flaggedFuel = new double[ve.y.length][ve.x.length];
        cellEnrichment = new double[ve.y.length][ve.x.length];
        cellAppliedTrim = new double[ve.y.length][ve.x.length];
        fuelRatio = new double[ve.y.length][ve.x.length];
        changedAt = new double[ve.y.length][ve.x.length];
        dataCleared = new boolean[ve.y.length][ve.x.length];
        for (int row = 0; row < ve.y.length; row++) {
            Arrays.fill(lastData[row], Double.NaN);
            Arrays.fill(leanLastData[row], Double.NaN);
            Arrays.fill(flaggedFuel[row], 1);
            Arrays.fill(cellEnrichment[row], Double.NaN);
            Arrays.fill(cellAppliedTrim[row], Double.POSITIVE_INFINITY);
            Arrays.fill(fuelRatio[row], Double.NaN);
            Arrays.fill(changedAt[row], Double.NEGATIVE_INFINITY);
        }
        mapBased = mapBasedLoad(ini, image);
        loadUnit = Limits.loadUnit(mapBased, ve.yRatio, ve.yUnits);
        highLoad = limits.highLoadRows(ve.y, ve.yRatio, mapBased, loadUnit);
        timeWeightHighLoad();
        filmFreeRows = Limits.DEFAULTS.highLoadRows(ve.y, ve.yRatio, mapBased, loadUnit);
        rails = ReversionGate.Rails.of(ini, image);
        inputs = new MapChannels(ini, map, ve.field.getName());
        canWideband = canWideband(ini, image, inputs.bank);
        String channelProblem = channelProblem(ve.title, inputs);
        blocked = channelProblem != null ? channelProblem : bankProblem(ini, image, map, inputs.bank);
        blockedReason = channelProblem != null ? RejectReason.CHANNELS_UNMATCHED : RejectReason.BANK_MISMATCH;
        Long cylinderBank = cylinderBank(ini, image, map);
        trimBank = cylinderBank != null ? (int) (long) cylinderBank : inputs.bank;
    }

    /** The high-load rows of these limits: the breakpoint at or above where they say high load starts. */
    boolean[] highLoadRows(Limits limits) {
        if (limits == this.limits && highLoad != null) {
            return highLoad;
        }
        if (limits != otherLimits) {
            otherRows = limits.highLoadRows(ve.y, ve.yRatio, mapBased, loadUnit);
            otherLimits = limits;
        }
        return otherRows;
    }

    /**
     * [tag:ve_autotune_guarded_rows] Rows where the rules that are no setting apply (the lean warnings, a lean reading
     * always gets fuel, a lean cell is done only within the smaller tolerance): the default high-load rows and every
     * row the setting adds, so that raising where high load starts never lifts them.
     */
    boolean[] guardedRows(Limits limits) {
        if (limits != guardedLimits) {
            guardedRows = limits.warningRows(ve.y, ve.yRatio, mapBased, loadUnit);
            guardedLimits = limits;
        }
        return guardedRows;
    }

    /** Rows where a lean reading at high load is warned of with these limits. */
    boolean[] warningRows(Limits limits) {
        return limits.warningRows(ve.y, ve.yRatio, mapBased, loadUnit);
    }

    Limits limits() {
        return limits;
    }

    /**
     * [tag:ve_warning_rows_text] "75 kPa": the load of this table's first warning row ({@link #warningRows}); null
     * without one.
     */
    @Nullable
    String warningLoad(Limits limits) {
        boolean[] rows = warningRows(limits);
        for (int row = 0; row < rows.length; row++) {
            if (rows[row]) {
                return load(row);
            }
        }
        return null;
    }

    /** "from 80 kPa": where high load starts in this table with these limits, at its first high-load row. */
    String highLoadFrom(Limits limits) {
        boolean[] rows = highLoadRows(limits);
        for (int row = 0; row < rows.length; row++) {
            if (rows[row]) {
                return "from " + load(row);
            }
        }
        return "no row";
    }

    /** "5 of 16 rows: 80 to 100 kPa", or plainly that no row or every row counts as high load. */
    String highLoadRowsText(Limits limits) {
        boolean[] rows = highLoadRows(limits);
        int count = 0;
        int first = -1;
        for (int row = 0; row < rows.length; row++) {
            if (rows[row]) {
                count++;
                first = first < 0 ? row : first;
            }
        }
        int last = rows.length - 1;
        if (count == 0) {
            return "No row counts as high load: the top row is " + load(last) + ".";
        }
        String range = first == last ? load(last) : Limits.number(ve.y[first], ve.yRatio) + " to " + load(last);
        if (count == rows.length) {
            return String.format(Locale.ROOT, "Every row counts as high load (%d of %d: %s).", count, rows.length, range);
        }
        return String.format(Locale.ROOT, "%d of %d %s: %s.", count, rows.length, rows.length == 1 ? "row" : "rows",
            range);
    }

    /** A load breakpoint as shown, with its unit. */
    private String load(int row) {
        return Limits.number(ve.y[row], ve.yRatio) + (loadUnit.isEmpty() ? "" : " " + loadUnit);
    }

    /**
     * [tag:ve_band_live] The operator's leave-alone band now in force, in percent; NaN: the band of the limits each
     * proposal is asked with. The pane sets it whenever the operator changes the band, also while live tuning writes
     * with the limits its session took at Start, so the band counts at once there too. Only the band: every other
     * limit stays the one asked with.
     */
    void setBandInForce(double percent) {
        if (!same(bandInForce, percent)) {
            bandInForce = percent;
            updates++;
        }
    }

    private static boolean same(double a, double b) {
        return a == b || Double.isNaN(a) && Double.isNaN(b);
    }

    /** The leave-alone band as a fraction: the one in force ({@link #setBandInForce}), else the limits' own. */
    double band(Limits limits) {
        return Double.isNaN(bandInForce) ? limits.doneWithin() : bandInForce / 100;
    }

    /**
     * The target the tune's target table gives at the cell's own breakpoints, in the units the screen shows (AFR or
     * lambda); NaN when the target table's load axis is in another unit than this table's, so its breakpoints are not
     * this table's loads. For display only.
     */
    double targetAt(int row, int col) {
        if (target.yUnits == null || !target.yUnits.equalsIgnoreCase(String.valueOf(ve.yUnits))) {
            return Double.NaN;
        }
        double value = TableRebin.lookup(target.x, target.y, target.values, ve.x[col], ve.y[row]);
        return value > 0 ? value : Double.NaN;
    }

    /** Takes the operator's limits and high-load start; the statistics stay. */
    void setLimits(Limits limits) {
        this.limits = limits;
        highLoad = limits.highLoadRows(ve.y, ve.yRatio, mapBased, loadUnit);
        timeWeightHighLoad();
        updates++;
    }

    /**
     * [tag:ve_high_load_real_time] In the high-load rows a reading counts the time it covers, in both statistics; the
     * rows follow "High load starts at" from the next reading on, and the data a cell holds keeps its weight.
     */
    private void timeWeightHighLoad() {
        stats.timeWeightedRows(highLoad);
        leanStats.timeWeightedRows(highLoad);
    }

    /** The VE table's load is MAP: an explicit MAP override, or speed density without an override. */
    static boolean mapBasedLoad(IniFileModel ini, ConfigurationImage image) {
        Double algorithm = setting(ini, image, "fuelAlgorithm");
        Double override = setting(ini, image, "veOverrideMode");
        if (algorithm == null) {
            return override != null && Math.round(override) == 1;
        }
        long mode = override == null ? 0 : Math.round(override);
        return mode == 1 || mode == 0 && Math.round(algorithm) == 0;
    }

    /** Null when VE Autotune can run with the firmware this INI describes. */
    static String unsupportedFirmware(IniFileModel ini) {
        String signature = ini.getSignature();
        return signature != null && signature.contains("lts-25kansas") ? UNSUPPORTED_FIRMWARE : null;
    }

    /**
     * The wideband, short-term and long-term trims must all be from one bank, or the correction mixes
     * two cylinders. Without a lambda channel the long-term trim's bank is unknown, so it cannot be counted.
     */
    private static String channelProblem(String title, MapChannels inputs) {
        if (inputs.rawLambda == null) {
            return inputs.ltftActive == null ? null : title + " is not learned: its wideband reading cannot be matched "
                + "to a fuel bank, so long-term trims cannot be counted. Update the ECU firmware to learn this table.";
        }
        if (inputs.egoBank == MapChannels.MIXED_BANKS || inputs.egoBank != 0 && inputs.egoBank != inputs.bank) {
            return String.format(Locale.ROOT, "%s is not learned: it reads the bank %d wideband but another bank's "
                + "closed-loop correction. Update the ECU firmware to learn this table.", title, inputs.bank);
        }
        return null;
    }

    /**
     * The wbNisValid / wbNfaeDetected flags come from the CAN wideband driver and stay 0 when the lambda is
     * analog or from Lua. Only a tune that clearly routes the bank elsewhere turns the flag check off.
     */
    static boolean canWideband(IniFileModel ini, ConfigurationImage image, int bank) {
        if (bank == 0) {
            return false;
        }
        Double enabled = setting(ini, image, "enableAemXSeries");
        if (enabled != null && enabled < 0.5) {
            return false;
        }
        // RusEFI 0, AEM X-series 1, Disabled/Analog 2
        Double type = setting(ini, image, "canWbo" + bank + "_type");
        return type == null || type < 1.5;
    }

    @Nullable
    static Double setting(IniFileModel ini, ConfigurationImage image, String name) {
        IniField field = ini.findIniField(name).orElse(null);
        if (field == null || !ExpressionEvaluator.containsMainPageField(image, field)) {
            return null;
        }
        return image.readNumericValue(field);
    }

    /**
     * With one VE table per cylinder (map N is cylinder N), the cylinder must be on the bank whose
     * wideband and trims this map reads, or the correction belongs to the other cylinder.
     */
    private static String bankProblem(IniFileModel ini, ConfigurationImage image, VeAnalyzeMap map, int bank) {
        List<String> tables = new ArrayList<>();
        for (VeAnalyzeMap each : ini.getVeAnalyzeMaps()) {
            if (!tables.contains(each.getTableName())) {
                tables.add(each.getTableName());
            }
        }
        Long selected = cylinderBank(ini, image, map);
        if (bank == 0 || selected == null || selected == bank) {
            return null;
        }
        int cylinder = tables.indexOf(map.getTableName()) + 1;
        return String.format(Locale.ROOT, "Cylinder %d is on fuel bank %d, but this table follows the bank %d "
            + "wideband and trims. Set Cylinder Banks so cylinder %d uses bank %d to learn this table.",
            cylinder, selected, bank, cylinder, bank);
    }

    /**
     * The 1-based fuel bank of the cylinder whose VE table this is, when the tune has one VE table per cylinder
     * (map N is cylinder N) and sets the cylinder's bank; null otherwise.
     */
    @Nullable
    static Long cylinderBank(IniFileModel ini, ConfigurationImage image, VeAnalyzeMap map) {
        List<String> tables = new ArrayList<>();
        for (VeAnalyzeMap each : ini.getVeAnalyzeMaps()) {
            if (!tables.contains(each.getTableName())) {
                tables.add(each.getTableName());
            }
        }
        if (tables.size() < 2) {
            return null;
        }
        int cylinder = tables.indexOf(map.getTableName()) + 1;
        IniField field = ini.findIniField("cylinderBankSelect" + cylinder).orElse(null);
        if (!(field instanceof ScalarIniField) || !ExpressionEvaluator.containsMainPageField(image, field)) {
            return null;
        }
        Double raw = image.readNumericValue(field);
        return raw == null ? null : Math.round(raw + ((ScalarIniField) field).getSerializationOffset());
    }

    void channels(Set<String> names) {
        names.addAll(Arrays.asList(ve.xChannel, ve.yChannel, target.xChannel, target.yChannel));
        inputs.addTo(names);
    }

    /**
     * A frame taken as an already judged operating point, its own lambda reading included (no wideband delay,
     * no engine-wide checks). The correction tests use it; live data and logs go through {@link AutotuneEngine}.
     */
    boolean sample(Map<String, Double> frame, boolean collect) {
        return sample(frame, collect, NOMINAL_FRAME_SECONDS);
    }

    /** @param seconds how much running time this frame stands for */
    boolean sample(Map<String, Double> frame, boolean collect, double seconds) {
        return learn(frame, value(frame, inputs.shownLambda), value(frame, inputs.rawLambda), null, null, false,
            collect, seconds);
    }

    /**
     * One judged operating point: every channel at its time, the wideband reading from when its exhaust
     * reached the sensor.
     * @param shown the map's lambda channel at the reading time, in the units the user shows
     * @param raw the wideband lambda at the reading time; ignored when the map has no raw lambda channel
     * @param engine the first engine-wide reason not to learn, or null
     * @param lambda why the wideband reading cannot be used, or null
     * @param reversion the reading is a false lean one from exhaust reversion
     * @param seconds how much running time this point stands for; also its statistic weight
     */
    boolean learn(Map<String, Double> at, double shown, double raw, @Nullable RejectReason engine,
                  @Nullable RejectReason lambda, boolean reversion, boolean collect, double seconds) {
        return learn(at, shown, raw, engine, lambda, reversion, collect, seconds, Double.NaN);
    }

    /** @param time when the point ran, on the clock of {@link #reloadVe}; NaN when unknown */
    boolean learn(Map<String, Double> at, double shown, double raw, @Nullable RejectReason engine,
                  @Nullable RejectReason lambda, boolean reversion, boolean collect, double seconds, double time) {
        return learn(at, shown, raw, engine, lambda, reversion, collect, seconds, time, null);
    }

    /** @param lowLoad why the point is not learned in cells outside {@link #filmFreeRows}, or null */
    boolean learn(Map<String, Double> at, double shown, double raw, @Nullable RejectReason engine,
                  @Nullable RejectReason lambda, boolean reversion, boolean collect, double seconds, double time,
                  @Nullable RejectReason lowLoad) {
        reason = evaluate(at, shown, inputs.rawLambda == null ? Double.NaN : raw, engine, lambda, collect, seconds);
        pointEnrichment = fuelEnrichment(at);
        pointAppliedTrim = appliedTrim(at);
        if (collect) {
            follow(ve.xValue(at), ve.yValue(at), time);
        }
        if ((reason == null || reason == RejectReason.ECU_VE_MISMATCH) && stale(ve.xValue(at), ve.yValue(at), time)) {
            reason = RejectReason.VE_CHANGED;
        }
        boolean passed = reason == null;
        if (passed) {
            // [tag:ve_range_edge] A reading further off than the range counts at its edge: the cell is at least
            // that far off, and is corrected in steps.
            factor = CellStatistics.limited(factor);
        }
        // [tag:ve_reversion_adds_fuel] A flagged reading that asks for more fuel is learned where lean readings are
        // warned of; one that does not stays set aside everywhere.
        boolean leanFlagged = passed && reversion && reversionAddsFuel && factor > 1;
        if (passed) {
            reason = reversion ? RejectReason.REVERSION : null;
        }
        // [tag:ve_reversion_below_warning_rows] Below the warning rows the flag holds nothing back: a flagged point
        // whose data reach no warning row is learned like any other, in both directions.
        double below = 0;
        if (reason == RejectReason.REVERSION) {
            if (reachesGuardedRow(ve.yValue(at))) {
                below = belowGuardedShare(ve.yValue(at));
            } else {
                reason = null;
                leanFlagged = false;
            }
        }
        // Clean statistics keep a flagged point set aside; a point learned in every cell it reaches counts as learned.
        RejectReason clean = reason;
        if (leanFlagged && leanEverywhere(ve.xValue(at), ve.yValue(at), lowLoad)) {
            reason = null;
        }
        if (collect) {
            // A point that straddles a warning row and the row below counts by the share each part of it got: its
            // lower part is learned as clean, its upper part as in a warning row.
            double learned = passed ? spread(ve.xValue(at), ve.yValue(at), clean, seconds, time, lowLoad, leanFlagged,
                reversion) : 0;
            // [tag:ve_locked_share] What the lock rule holds back is neither learned nor set aside for reversion.
            double held = passed ? heldBackShare(ve.xValue(at), ve.yValue(at), reason != null) : 0;
            if (reason == null) {
                reversionLearnedSeconds += leanFlagged ? seconds * (1 - held) : 0;
            } else {
                rejectSeconds[reason.ordinal()] += seconds * Math.max(0, 1 - learned - below - held);
                reversionLearnedSeconds += seconds * learned;
            }
        }
        return reason == null;
    }

    /**
     * [tag:ve_reversion_adds_fuel] A flagged reading that asks for more fuel is learned in this row: it is one where
     * lean readings are warned of, and a clean point would be learned there.
     */
    private boolean learnsLeanFlagged(int row, @Nullable RejectReason lowLoad) {
        return guardedRows(limits)[row] && (lowLoad == null || filmFreeRows[row]);
    }

    /**
     * [tag:ve_reversion_below_warning_rows] Some corner the point's data reaches lies in a warning row; true when the
     * point is off the table.
     */
    private boolean reachesGuardedRow(double y) {
        if (!Double.isFinite(y)) {
            return true;
        }
        TableRebin.Bin row = TableRebin.bin(y, ve.y);
        boolean[] guarded = guardedRows(limits);
        return guarded[row.index] && 1 - row.fraction > CellStatistics.MIN_CORNER
            || guarded[row.index + 1] && row.fraction > CellStatistics.MIN_CORNER;
    }

    /**
     * [tag:ve_reversion_below_warning_rows] The share of the point's weight in cells below the warning rows, where a
     * flagged point is learned as clean; 0 when the point is off the table.
     */
    private double belowGuardedShare(double y) {
        if (!Double.isFinite(y)) {
            return 0;
        }
        TableRebin.Bin row = TableRebin.bin(y, ve.y);
        boolean[] guarded = guardedRows(limits);
        return (guarded[row.index] ? 0 : 1 - row.fraction) + (guarded[row.index + 1] ? 0 : row.fraction);
    }

    /** Every cell the point's data reaches learns a flagged reading that asks for more fuel. */
    private boolean leanEverywhere(double x, double y, @Nullable RejectReason lowLoad) {
        if (!Double.isFinite(x) || !Double.isFinite(y)) {
            return false;
        }
        TableRebin.Bin row = TableRebin.bin(y, ve.y);
        TableRebin.Bin column = TableRebin.bin(x, ve.x);
        for (int dy = 0; dy < 2; dy++) {
            for (int dx = 0; dx < 2; dx++) {
                double corner = (dy == 0 ? 1 - row.fraction : row.fraction)
                    * (dx == 0 ? 1 - column.fraction : column.fraction);
                if (corner > CellStatistics.MIN_CORNER && !learnsLeanFlagged(row.index + dy, lowLoad)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** For tests: the reversion hold at high load as it was before [tag:ve_reversion_adds_fuel]. */
    void keepReversionHoldForUnitTest() {
        reversionAddsFuel = false;
    }

    /**
     * [tag:ve_reversion_adds_fuel] The row is one where a reversion hold never keeps fuel from being added: a held
     * cell there only keeps its fuel from being taken out.
     */
    boolean addsFuelThroughReversion(int row, Limits limits) {
        return reversionAddsFuel && guardedRows(limits)[row];
    }

    /**
     * [tag:ve_flagged_fuel_excess] A write that adds fuel from {@link #leanAddition} was sent: the cell's
     * {@link #flaggedFuel} grows by the part of the new fuel its clean data did not ask for.
     * @param before the fuel the cell got before the write, as a VE (its VE; with a trim moved in, its trim-only VE)
     * @param cleanVe what the clean proposal would have written at that moment; NaN when it adds no fuel
     */
    void flaggedFuelSent(int row, int col, double before, double newVe, double cleanVe) {
        double base = Double.isNaN(cleanVe) ? before : Math.max(before, cleanVe);
        if (base > 0 && newVe > base) {
            flaggedFuel[row][col] *= newVe / base;
        }
    }

    /**
     * [tag:ve_flagged_fuel_excess] A write that takes fuel out of the cell was sent (or applied): its
     * {@link #flaggedFuel} shrinks by the same ratio, never below 1. The cell's own rich readings take its fuel out as
     * any cell's do, and with it the hold its neighbours keep for that fuel.
     * @param before the fuel the cell got before the write, as a VE (its VE; with a trim moved in, its trim-only VE)
     */
    void flaggedFuelTakenOut(int row, int col, double before, double newVe) {
        if (before > 0 && newVe < before) {
            flaggedFuel[row][col] = Math.max(1, flaggedFuel[row][col] * newVe / before);
        }
    }

    /** A copy of every cell's {@link #flaggedFuel}, for a session's Start ([tag:ve_flagged_fuel_excess]). */
    double[][] flaggedFuel() {
        double[][] copy = new double[flaggedFuel.length][];
        for (int row = 0; row < flaggedFuel.length; row++) {
            copy[row] = flaggedFuel[row].clone();
        }
        return copy;
    }

    /**
     * The VE of a session's Start is back: the cells hold the fuel added on flagged readings they held then
     * ([tag:ve_flagged_fuel_excess]).
     * @param atStart {@link #flaggedFuel()} at that Start
     */
    void restoreFlaggedFuel(double[][] atStart) {
        for (int row = 0; row < flaggedFuel.length; row++) {
            System.arraycopy(atStart[row], 0, flaggedFuel[row], 0, flaggedFuel[row].length);
        }
        updates++;
    }

    /** The cell's own {@link #flaggedFuel} ratio, 1 while none. */
    double flaggedFuel(int row, int col) {
        return flaggedFuel[row][col];
    }

    /** For tests: taking fuel out ignores the fuel added on flagged readings ([tag:ve_flagged_fuel_excess]). */
    void ignoreFlaggedFuelForUnitTest() {
        flaggedFuelCounts = false;
    }

    /**
     * [tag:ve_flagged_fuel_excess] How much richer than its fuel the cell's data can read only because of fuel added on
     * flagged readings next to it: the largest {@link #flaggedFuel} among its up to eight neighbours, minus 1; 0 when
     * none. A point's interpolated fuel rises at most by the largest ratio among its four corners, and a cell's data
     * are points of the four squares around it, rescaled to the fuel in force ({@link CellStatistics#veChanged}).
     * The cell's own flagged fuel does not count: its own rich readings are what show that fuel is too much, so they
     * take it out as any cell's do; a neighbour's fuel reaches its readings only through interpolation, and taking that
     * out of this cell would leave it lean once the neighbour is corrected.
     */
    double flaggedExcess(int row, int col) {
        if (!flaggedFuelCounts) {
            return 0;
        }
        double largest = 1;
        for (int r = Math.max(0, row - 1); r <= Math.min(ve.y.length - 1, row + 1); r++) {
            for (int c = Math.max(0, col - 1); c <= Math.min(ve.x.length - 1, col + 1); c++) {
                if (r != row || c != col) {
                    largest = Math.max(largest, flaggedFuel[r][c]);
                }
            }
        }
        return largest - 1;
    }

    /**
     * Moves the anchors when the operating point or its average left them. A pause in the frames longer than
     * {@link AutotuneEngine#MAX_GAP} starts the average and its anchor afresh from the next point.
     */
    private void follow(double x, double y, double time) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || Double.isNaN(time)) {
            return;
        }
        anchor.follow(x, y, time);
        double since = time - averageTime;
        if (!(since <= AutotuneEngine.MAX_GAP)) {
            averageX = x;
            averageY = y;
            averageAnchor.time = Double.NaN;
        } else {
            double share = 1 - Math.exp(-Math.max(0, since) / AVERAGE_SECONDS);
            averageX += share * (x - averageX);
            averageY += share * (y - averageY);
        }
        averageTime = time;
        averageAnchor.follow(averageX, averageY, time);
    }

    /** Where and since when a point stays within the hold tolerance. */
    private final class Anchor {
        /** The share of the hold tolerance this point may move. */
        final double share;
        double x = Double.NaN;
        double y = Double.NaN;
        double time = Double.NaN;

        Anchor(double share) {
            this.share = share;
        }

        void follow(double x, double y, double time) {
            if (Double.isNaN(this.time) || Math.abs(x - this.x) > share * holdTolerance(ve.x, x, HOLD_RPM)
                    || Math.abs(y - this.y) > share * holdTolerance(ve.y, y, HOLD_LOAD * ve.yRatio)) {
                this.x = x;
                this.y = y;
                this.time = time;
            }
        }

        boolean holds(double now) {
            return now - time >= HOLD_SECONDS && Double.isFinite(x) && Double.isFinite(y);
        }

        /** It holds, and its data reaches the cell: one of the four corners around the point. */
        boolean holds(double now, int row, int col) {
            if (!holds(now)) {
                return false;
            }
            TableRebin.Bin by = TableRebin.bin(y, ve.y);
            TableRebin.Bin bx = TableRebin.bin(x, ve.x);
            return (row == by.index || row == by.index + 1) && (col == bx.index || col == bx.index + 1);
        }
    }

    private static double holdTolerance(Double[] bins, double value, double most) {
        TableRebin.Bin bin = TableRebin.bin(value, bins);
        return Math.min(most, HOLD_BIN_SHARE * (bins[bin.index + 1] - bins[bin.index]));
    }

    /** For tests: a done cell is held ({@link #doneHold}), as the owner may decide later. */
    void holdDoneForUnitTest() {
        doneHold = true;
    }

    /** Harness seam: false offers the whole change at {@link #FULL_WEIGHT} for every need, as before the fast rule. */
    private boolean fastRule = true;

    /**
     * Harness seam: the rules as they were before the fast rule and the kept data, for comparisons on the same readings:
     * {@link #FULL_WEIGHT} for every need, and a written cell drops its data.
     */
    void slowRuleForUnitTest() {
        fastRule = false;
        stats.keepShareForUnitTest(0);
        leanStats.keepShareForUnitTest(0);
    }

    /**
     * [tag:ve_fast_rule] The clean weight at which a cell with this full measured need gets its whole change, and at
     * which it is written while the operating point holds: {@link #FAST_WEIGHT} from {@link #FAR_NEED} off either way
     * and at every load, else {@link #FULL_WEIGHT}. A cell far off is corrected from fewer readings; a cell near its
     * target still averages more of them, so noise moves it less. Every reader of the blend asks this: the proposal's
     * share of the need and {@code VeLiveSession#dueWeight}. The owner's step and session limits still cap the change.
     * @param need the full measured change of fuel as a fraction, + for more fuel; NaN without data
     */
    double fullWeight(double need) {
        return fastRule && Math.abs(need) >= FAR_NEED ? FAST_WEIGHT : FULL_WEIGHT;
    }

    /**
     * The operating point, or its average over about a second ([tag:ve_hold_average]), stayed put for
     * {@link #HOLD_SECONDS} up to {@code now}: the tuner stays here, and the data around it is centred on where it
     * holds, unlike during a sweep, where a cell's data comes from one side until the engine went past.
     */
    boolean holding(double now) {
        return anchor.holds(now) || averageHold && averageAnchor.holds(now);
    }

    /** {@link #holding} at a point whose data reaches the cell: one of the four corners around the point. */
    boolean holding(double now, int row, int col) {
        return anchor.holds(now, row, col) || averageHold && averageAnchor.holds(now, row, col);
    }

    /** {@link #holding(double, int, int)} by the point itself, not only by its average. */
    boolean holdingStill(double now, int row, int col) {
        return anchor.holds(now, row, col);
    }

    /** The averaged point held for {@link #HOLD_SECONDS} up to {@code now}, whatever {@link #averageHold} says. */
    boolean averageHolds(double now) {
        return averageAnchor.holds(now);
    }

    /** {@link #averageHolds(double)} at a point whose data reaches the cell. */
    boolean averageHolds(double now, int row, int col) {
        return averageAnchor.holds(now, row, col);
    }

    /**
     * Only the averaged point holds, not the point itself: a cell may be due by the averaged hold alone. A cheap test
     * before looking at the cells.
     */
    boolean holdingByAverageOnly(double now) {
        return averageHold && averageAnchor.holds(now) && !anchor.holds(now);
    }

    /** The point ran before a cell around it got its current VE, so it describes fuel the ECU no longer delivers. */
    private boolean stale(double x, double y, double time) {
        if (!Double.isFinite(x) || !Double.isFinite(y)) {
            return false;
        }
        TableRebin.Bin row = TableRebin.bin(y, ve.y);
        TableRebin.Bin column = TableRebin.bin(x, ve.x);
        for (int dy = 0; dy < 2; dy++) {
            for (int dx = 0; dx < 2; dx++) {
                double since = changedAt[row.index + dy][column.index + dx];
                if (since > Double.NEGATIVE_INFINITY && !(time >= since)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The point's data reaches a cell in a row of {@link #filmFreeRows}. */
    boolean reachesFilmFreeRow(Map<String, Double> at) {
        double y = ve.yValue(at);
        if (!Double.isFinite(y)) {
            return false;
        }
        TableRebin.Bin row = TableRebin.bin(y, ve.y);
        return filmFreeRows[row.index] && 1 - row.fraction > CellStatistics.MIN_CORNER
            || filmFreeRows[row.index + 1] && row.fraction > CellStatistics.MIN_CORNER;
    }

    /**
     * Spreads one point over the four cells around it with the ECU's interpolation weights. A point that sits more
     * than {@link #MAX_LOCKED_SHARE} on locked cells is unused data for its unlocked cells ([tag:ve_locked_share]).
     * @param leanFlagged a flagged reading that asks for more fuel: {@link #leanStats} learn it where
     *                    {@link #learnsLeanFlagged} ([tag:ve_reversion_adds_fuel])
     * @param flagged the exhaust reversion check flagged the point: where it is learned all the same, below the warning
     *                rows, its weight counts as flagged ([tag:ve_reversion_below_warning_rows])
     * @return the share of the point's weight such a reading reached in the cells that learned it, 0 when none did
     */
    private double spread(double x, double y, @Nullable RejectReason all, double seconds, double time,
                           @Nullable RejectReason lowLoad, boolean leanFlagged, boolean flagged) {
        updates++;
        TableRebin.Bin row = TableRebin.bin(y, ve.y);
        TableRebin.Bin column = TableRebin.bin(x, ve.x);
        double[] square = square(row, column);
        boolean lockedHolds = heldByLocks(x, y);
        double learnedFlagged = 0;
        for (int dy = 0; dy < 2; dy++) {
            for (int dx = 0; dx < 2; dx++) {
                int part = dy * 2 + dx;
                double corner = square[part];
                if (lockedHolds && !locked[row.index + dy][column.index + dx]) {
                    // [tag:ve_locked_share] The reading sits too much on locked cells to say what this one needs.
                    stats.addUnused(row.index + dy, column.index + dx, part, corner, seconds, false);
                    leanStats.addUnused(row.index + dy, column.index + dx, part, corner, seconds, false);
                    continue;
                }
                // [tag:ve_reversion_below_warning_rows] Below the warning rows a flagged point is learned as clean.
                RejectReason base = all == RejectReason.REVERSION && !guardedRows(limits)[row.index + dy] ? null
                    : all;
                RejectReason reason = base != null || filmFreeRows[row.index + dy] ? base : lowLoad;
                if (reason == null) {
                    stats.add(row.index + dy, column.index + dx, part, factor, corner, seconds, square, flagged);
                    leanStats.add(row.index + dy, column.index + dx, part, factor, corner, seconds, square);
                    if (corner > CellStatistics.MIN_CORNER) {
                        // [tag:ve_trim_other_load] Math.min keeps NaN: an unreported trim makes the record unknown.
                        cellAppliedTrim[row.index + dy][column.index + dx] = Math.min(
                            cellAppliedTrim[row.index + dy][column.index + dx], pointAppliedTrim);
                    }
                    if (corner > CellStatistics.MIN_CORNER && !Double.isNaN(time)) {
                        lastData[row.index + dy][column.index + dx] = time;
                        leanLastData[row.index + dy][column.index + dx] = time;
                        cellEnrichment[row.index + dy][column.index + dx] = pointEnrichment;
                    }
                } else {
                    stats.addUnused(row.index + dy, column.index + dx, part, corner, seconds,
                        reason == RejectReason.REVERSION);
                    if (leanFlagged && reason == RejectReason.REVERSION && learnsLeanFlagged(row.index + dy, lowLoad)) {
                        // [tag:ve_reversion_adds_fuel] As a clean point, for adding fuel only.
                        leanStats.add(row.index + dy, column.index + dx, part, factor, corner, seconds, square);
                        learnedFlagged += corner;
                        if (corner > CellStatistics.MIN_CORNER && !Double.isNaN(time)) {
                            leanLastData[row.index + dy][column.index + dx] = time;
                        }
                    } else {
                        leanStats.addUnused(row.index + dy, column.index + dx, part, corner, seconds,
                            reason == RejectReason.REVERSION);
                    }
                }
            }
        }
        return learnedFlagged;
    }

    /** The interpolation weight of each of the four cells around a point, in part order. */
    private static double[] square(TableRebin.Bin row, TableRebin.Bin column) {
        double[] square = new double[CellStatistics.QUADS];
        for (int part = 0; part < square.length; part++) {
            int dy = part / 2;
            int dx = part % 2;
            square[part] = (dy == 0 ? 1 - row.fraction : row.fraction) * (dx == 0 ? 1 - column.fraction : column.fraction);
        }
        return square;
    }

    /**
     * [tag:ve_locked_share] The lock rule holds a reading at this point back from the unlocked cells around it: more
     * than {@link #MAX_LOCKED_SHARE} of its weight sits on locked cells of this table. {@link #spread} learns by it, and
     * the LEAN card says by it that no fuel is added ({@code VeLiveGuard#leanHeldByLocks}).
     */
    boolean heldByLocks(double x, double y) {
        TableRebin.Bin row = TableRebin.bin(y, ve.y);
        TableRebin.Bin column = TableRebin.bin(x, ve.x);
        double[] square = square(row, column);
        double share = 0;
        for (int part = 0; part < square.length; part++) {
            if (square[part] > 0 && locked[row.index + part / 2][column.index + part % 2]) {
                share += square[part];
            }
        }
        return share > MAX_LOCKED_SHARE;
    }

    /**
     * [tag:ve_locked_share] The share of a point's weight on the unlocked cells the lock rule holds it back from; 0 when
     * it does not hold the point back.
     * @param guardedOnly counts only cells of the {@link #guardedRows}
     */
    private double heldBackShare(double x, double y, boolean guardedOnly) {
        if (!heldByLocks(x, y)) {
            return 0;
        }
        TableRebin.Bin row = TableRebin.bin(y, ve.y);
        TableRebin.Bin column = TableRebin.bin(x, ve.x);
        double[] square = square(row, column);
        boolean[] guarded = guardedRows(limits);
        double share = 0;
        for (int part = 0; part < square.length; part++) {
            int cellRow = row.index + part / 2;
            if (!locked[cellRow][column.index + part % 2] && (!guardedOnly || guarded[cellRow])) {
                share += square[part];
            }
        }
        return share;
    }

    /**
     * Per cell, how much the newest {@link #reloadVe} changed the fuel of the points the cell had then
     * ({@link CellStatistics#fuelRatio}); NaN when it had none or never changed.
     */
    double fuelRatio(int row, int col) {
        return fuelRatio[row][col];
    }

    /** When the newest clean point reached the cell; NaN while none did. */
    double lastData(int row, int col) {
        return lastData[row][col];
    }

    /** When the newest point {@link #leanStats} learned reached the cell; NaN while none did. */
    double leanLastData(int row, int col) {
        return leanLastData[row][col];
    }

    /**
     * Takes the VE the ECU runs from now on. Every cell whose value differs keeps {@link CellStatistics#KEEP_SHARE}
     * of its points rescaled to the new fuel, and its points since this write apart, the cells next to it keep theirs
     * rescaled to the new fuel ({@link CellStatistics#veChanged}), and points around a changed cell that ran before
     * {@code since} are not learned.
     * @param since the time, on the frames' clock, from which on the ECU surely runs the new values
     * @return the changed cells as {row, col}
     */
    List<int[]> reloadVe(ConfigurationImage image, double since) {
        return reloadVe(image, since, true);
    }

    /**
     * {@link #reloadVe(ConfigurationImage, double)}; with {@code keep} false a changed cell loses all of its points,
     * as at Restore starting VE ([tag:ve_restore_drops_data]): the undone correction's data must not write it back.
     */
    List<int[]> reloadVe(ConfigurationImage image, double since, boolean keep) {
        return reloadVe(image, since, keep, null);
    }

    /**
     * {@link #reloadVe(ConfigurationImage, double, boolean)}; the cells whose VE in {@code dropped} differs from the
     * image's lose their data as changed cells do, though their VE stays ([tag:ve_restore_drops_data]: a live write that
     * Restore dropped on its way).
     * @param dropped the VE a dropped write was to give the ECU; null for none
     * @return the changed cells as {row, col}, without those of {@code dropped}
     */
    List<int[]> reloadVe(ConfigurationImage image, double since, boolean keep, @Nullable ConfigurationImage dropped) {
        Double[][] values = ConfigurationImageGetterSetter.getArrayValues(ve.field, image);
        Double[][] abandoned = dropped == null ? null : ConfigurationImageGetterSetter.getArrayValues(ve.field, dropped);
        Double[][] before = new Double[ve.y.length][];
        for (int row = 0; row < ve.y.length; row++) {
            before[row] = ve.values[row].clone();
        }
        List<int[]> changed = new ArrayList<>();
        // The changed cells and those of the dropped write: their data goes.
        List<int[]> cleared = new ArrayList<>();
        for (int row = 0; row < ve.y.length; row++) {
            for (int col = 0; col < ve.x.length; col++) {
                if (!values[row][col].equals(ve.values[row][col])) {
                    ve.values[row][col] = values[row][col];
                    changed.add(new int[]{row, col});
                    cleared.add(new int[]{row, col});
                } else if (abandoned != null && !abandoned[row][col].equals(values[row][col])) {
                    cleared.add(new int[]{row, col});
                }
            }
        }
        for (int[] cell : changed) {
            fuelRatio[cell[0]][cell[1]] = stats.fuelRatio(cell[0], cell[1], before, ve.values);
        }
        if (keep) {
            stats.veChanged(cleared, before, ve.values);
            leanStats.veChanged(cleared, before, ve.values);
        } else {
            stats.veChanged(cleared, before, ve.values, 0);
            leanStats.veChanged(cleared, before, ve.values, 0);
        }
        for (int[] cell : cleared) {
            changedAt[cell[0]][cell[1]] = since;
            dataCleared[cell[0]][cell[1]] = true;
            lastData[cell[0]][cell[1]] = Double.NaN;
            leanLastData[cell[0]][cell[1]] = Double.NaN;
            // [tag:ve_trim_other_load] The cell's data starts again, and so does its record.
            cellAppliedTrim[cell[0]][cell[1]] = Double.POSITIVE_INFINITY;
        }
        if (!changed.isEmpty()) {
            updates++;
        }
        return changed;
    }

    /**
     * Takes VE cells edited outside VE Autotune. Each changed cell and every cell next to it, whose points interpolate
     * with it, lose their data. No point around a changed cell is learned until {@link #editReached} says from when on
     * the ECU runs the edit.
     * @return how many cells lost their data
     */
    int handEdited(ConfigurationImage image) {
        Double[][] values = ConfigurationImageGetterSetter.getArrayValues(ve.field, image);
        List<int[]> changed = new ArrayList<>();
        for (int row = 0; row < ve.y.length; row++) {
            for (int col = 0; col < ve.x.length; col++) {
                if (!values[row][col].equals(ve.values[row][col])) {
                    ve.values[row][col] = values[row][col];
                    changed.add(new int[]{row, col});
                }
            }
        }
        boolean[][] clear = new boolean[ve.y.length][ve.x.length];
        for (int[] cell : changed) {
            for (int r = Math.max(0, cell[0] - 1); r <= Math.min(ve.y.length - 1, cell[0] + 1); r++) {
                for (int c = Math.max(0, cell[1] - 1); c <= Math.min(ve.x.length - 1, cell[1] + 1); c++) {
                    clear[r][c] = true;
                }
            }
            changedAt[cell[0]][cell[1]] = Double.POSITIVE_INFINITY;
            dataCleared[cell[0]][cell[1]] = true;
            edited.add(cell);
        }
        int cleared = 0;
        for (int row = 0; row < ve.y.length; row++) {
            for (int col = 0; col < ve.x.length; col++) {
                if (clear[row][col]) {
                    cleared++;
                    dataCleared[row][col] |= stats.summary(row, col).time > 0;
                    stats.clear(row, col);
                    leanStats.clear(row, col);
                    lastData[row][col] = Double.NaN;
                    leanLastData[row][col] = Double.NaN;
                    fuelRatio[row][col] = Double.NaN;
                    cellAppliedTrim[row][col] = Double.POSITIVE_INFINITY;
                }
            }
        }
        if (!changed.isEmpty()) {
            updates++;
        }
        return cleared;
    }

    /**
     * The ECU's RAM holds the edits {@link #handEdited} took.
     * @param since the time, on the frames' clock, from which on the ECU surely runs them
     */
    void editReached(double since) {
        for (int[] cell : edited) {
            changedAt[cell[0]][cell[1]] = since;
        }
        edited.clear();
    }

    /**
     * The correction a point asks for, for the reversion check: NaN when this table cannot learn or a reading is
     * missing. Checks of the operating point do not matter here.
     */
    double correction(Map<String, Double> at, double shown, double raw) {
        if (blocked != null || unitsMismatch) {
            return Double.NaN;
        }
        double ego = value(at, inputs.ego);
        double ratio = mixtureRatio(at, shown, inputs.rawLambda == null ? Double.NaN : raw, null);
        double f = ratio * ego / 100 * fuelMultipliers(at);
        return ego > 0 && f > 0 ? f : Double.NaN;
    }

    /** The cylinder's implied true VE: the VE the ECU used times the correction it needs. */
    double impliedVe(Map<String, Double> at, double correction) {
        double used = value(at, inputs.ecuVe);
        if (!Double.isFinite(used)) {
            double x = ve.xValue(at);
            double y = ve.yValue(at);
            used = Double.isFinite(x) && Double.isFinite(y) ? TableRebin.lookup(ve.x, ve.y, ve.values, x, y) : Double.NaN;
        }
        return used * correction;
    }

    /** The table's load at the point in its stored units: kPa for a MAP-based table, whatever units it is shown in. */
    double storedLoad(Map<String, Double> at) {
        return ve.yValue(at) / ve.yRatio;
    }

    /** Measured over target lambda in this frame, from its own reading (no wideband delay); NaN when unknown. */
    double leanness(Map<String, Double> at) {
        return mixtureRatio(at, value(at, inputs.shownLambda), inputs.rawLambda == null ? Double.NaN
            : value(at, inputs.rawLambda), null);
    }

    /**
     * [tag:ve_effective_target] {@link #leanness} against the richer of the tune's target and the effective target
     * (target / (IAT x CLT)): for a lean warning, which enrichment may make more sensitive, never less.
     */
    double leannessForWarning(Map<String, Double> at) {
        return leanness(at) * enrichment(at).richerTargetFactor();
    }

    /** The IAT and CLT fuel coefficients in this frame; neutral for a channel the INI does not declare. */
    Enrichment enrichment(Map<String, Double> at) {
        return Enrichment.of(at, inputs.iatCoefficient, inputs.cltCoefficient);
    }

    double stft(Map<String, Double> at) {
        return value(at, inputs.ego) / 100;
    }

    /**
     * The long-term trim the ECU applies to this cylinder in this frame, as a fraction (0 while it applies none); NaN
     * when the INI does not report it or the frame lacks it ([tag:ve_lean_rescue]).
     */
    double appliedTrim(Map<String, Double> at) {
        if (inputs.ltft == null || inputs.ltftActive == null) {
            return Double.NaN;
        }
        double active = value(at, inputs.ltftActive);
        if (!Double.isFinite(active)) {
            return Double.NaN;
        }
        return active >= 0.5 ? value(at, inputs.ltft) / 100 : 0;
    }

    /** The INI reports the long-term trim this cylinder gets and whether the ECU applies it. */
    boolean reportsAppliedTrim() {
        return inputs.ltft != null && inputs.ltftActive != null;
    }

    /**
     * [tag:ve_trim_other_load] The trim a leaner write of the cell counts on where the VE runs on another load than the
     * ECU's trims: the most negative trim the ECU applied to the clean points in the cell's data now, as a fraction. NaN
     * when the INI does not report the applied trim, the cell's data holds no point, or one of its points ran without
     * a reported trim.
     */
    double floorAppliedTrim(int row, int col) {
        double trim = cellAppliedTrim[row][col];
        return reportsAppliedTrim() && Double.isFinite(trim) ? trim : Double.NaN;
    }

    /**
     * What the latest frame looks like now, for the readings line: its own lambda, nothing counted or learned.
     * @param engine what the engine-wide checks say of this frame, or null
     * @param wideband why this frame's wideband reading cannot be used, or null
     */
    boolean preview(Map<String, Double> frame, @Nullable RejectReason engine, @Nullable RejectReason wideband) {
        reason = evaluate(frame, value(frame, inputs.shownLambda), value(frame, inputs.rawLambda), engine, wideband,
            false, 0);
        // [tag:ve_range_edge] As the learner takes it: a reading further off than the range counts at its edge.
        readingEdge = reason == null ? CellStatistics.edge(factor) : 0;
        return reason == null;
    }

    @Nullable
    private RejectReason evaluate(Map<String, Double> at, double shown, double raw, @Nullable RejectReason engine,
                                    @Nullable RejectReason lambda, boolean collect, double seconds) {
        measured = shown;
        ego = value(at, inputs.ego);
        desired = Double.NaN;
        factor = Double.NaN;
        // Read first so the readings line shows measured and target whatever the reason.
        double ratio = mixtureRatio(at, shown, raw, this);
        enrichment = enrichment(at);
        if (blocked != null) {
            return blockedReason;
        }
        double x = ve.xValue(at);
        double y = ve.yValue(at);
        if (collect) {
            proveUnits(at, x, y, seconds);
        }
        if (unitsMismatch) {
            return RejectReason.UNITS_MISMATCH;
        }
        if (engine != null) {
            return engine;
        }
        if (!Double.isFinite(x) || !Double.isFinite(y)) {
            return RejectReason.NO_POSITION;
        }
        if (lambda != null) {
            return lambda;
        }
        if (!(measured > 0)) {
            return RejectReason.NO_LAMBDA;
        }
        if (!(desired > 0)) {
            return RejectReason.NO_TARGET;
        }
        if (!(ego > 0)) {
            return RejectReason.NO_EGO;
        }
        boolean rpmOff = offTable(ve.x, x);
        boolean loadOff = offTable(ve.y, y);
        // Only the load axis can be read in other units. RPM outside the table (key on, cranking, a stall)
        // and points rejected for any other reason are not running time to judge the units by.
        if (collect && !rpmOff) {
            runningSeconds += seconds;
            if (loadOff) {
                offTableSeconds += seconds;
            }
            // The slack keeps sums of frame durations such as 20 x 0.1 s from falling just short.
            if (!unitsProven && runningSeconds >= UNITS_CHECK_SECONDS - 1e-9
                    && offTableSeconds >= OFF_TABLE_SHARE * runningSeconds - 1e-9) {
                unitsMismatch = true;
                return RejectReason.UNITS_MISMATCH;
            }
        }
        if (rpmOff || loadOff) {
            return RejectReason.OFF_TABLE;
        }
        double ecuVe = value(at, inputs.ecuVe);
        if (Double.isFinite(ecuVe) && !ecuVeAgrees(ecuVe, TableRebin.lookup(ve.x, ve.y, ve.values, x, y))) {
            return RejectReason.ECU_VE_MISMATCH;
        }
        if (lugging(x, y)) {
            // [tag:ve_lug_filter] Last: a lugging reading is one no other reason refuses. No cell learns it.
            return RejectReason.LUGGING;
        }
        // EGO is a percentage of base fuel, with 100 meaning no correction.
        factor = ratio * ego / 100 * fuelMultipliers(at);
        // [tag:ve_range_edge] The one reading the range check rejects: a factor that is not a number.
        return Double.isFinite(factor) ? null : RejectReason.FACTOR_RANGE;
    }

    /** [tag:ve_lug_filter] The sentence for these limits in What Start does; empty where the load is not MAP. */
    String lugSentence(Limits limits) {
        return mapBased ? limits.lugSentence() : "";
    }

    /** [tag:ve_lug_filter] A reading at this RPM and load, as the axes show them, is a lugging reading. */
    boolean lugging(double rpm, double load) {
        return mapBased && limits.lugging(rpm, load / ve.yRatio);
    }

    /**
     * [tag:ve_lug_filter] The cell can get no reading because of the filter: every point whose data would reach it is a
     * lugging reading. Its box is open between its neighbouring breakpoints; at an edge of the table it ends at its own
     * breakpoint, as points off the table are not learned.
     */
    boolean lugOnly(int row, int col) {
        if (!mapBased || !limits.lugZone()) {
            return false;
        }
        int lastCol = ve.x.length - 1;
        int lastRow = ve.y.length - 1;
        double rpmTop = ve.x[Math.min(col + 1, lastCol)];
        double loadBottom = ve.y[Math.max(row - 1, 0)] / ve.yRatio;
        if (!(rpmTop <= limits.lugRpm) || !(loadBottom >= limits.lugKpa)) {
            return false;
        }
        double loadTop = ve.y[Math.min(row + 1, lastRow)] / ve.yRatio;
        // Inside the table the box stops short of the breakpoint above; the top row's box includes its own.
        return row < lastRow ? loadTop <= limits.warningStartKpa() : loadTop < limits.warningStartKpa();
    }

    /** [tag:ve_lug_filter] The line of a cell that can get no reading because of the filter ({@link #lugOnly}), or null. */
    @Nullable
    String lugCellLine(int row, int col) {
        return lugOnly(row, col) ? limits.lugCellLine() : null;
    }

    private static boolean ecuVeAgrees(double ecuVe, double lookup) {
        return Math.abs(ecuVe - lookup) <= Math.max(ECU_VE_TOLERANCE * Math.abs(lookup), ECU_VE_MIN_TOLERANCE);
    }

    /**
     * The ECU's own VE matching the lookup on the table is evidence that the load reading uses the table's units.
     * Where the four cells around the point are about equal any position would match, so that is no evidence.
     * Proof also lifts a units stop.
     */
    private void proveUnits(Map<String, Double> at, double x, double y, double seconds) {
        double ecuVe = value(at, inputs.ecuVe);
        if (unitsProven || !Double.isFinite(ecuVe) || !Double.isFinite(x) || !Double.isFinite(y)
                || offTable(ve.x, x) || offTable(ve.y, y)) {
            return;
        }
        TableRebin.Bin row = TableRebin.bin(y, ve.y);
        TableRebin.Bin column = TableRebin.bin(x, ve.x);
        double low = Double.POSITIVE_INFINITY;
        double high = Double.NEGATIVE_INFINITY;
        for (int dy = 0; dy < 2; dy++) {
            for (int dx = 0; dx < 2; dx++) {
                double cell = ve.values[row.index + dy][column.index + dx];
                low = Math.min(low, cell);
                high = Math.max(high, cell);
            }
        }
        double lookup = TableRebin.lookup(ve.x, ve.y, ve.values, x, y);
        if (ecuVeAgrees(low, high) || !ecuVeAgrees(ecuVe, lookup)) {
            return;
        }
        provenSeconds += seconds;
        if (provenSeconds >= UNITS_PROOF_SECONDS - 1e-9) {
            unitsProven = true;
            unitsMismatch = false;
        }
    }

    /** The tune's IAT x CLT enrichment C in a frame, as the factor counts it: 1 for a missing coefficient. */
    double fuelEnrichment(Map<String, Double> at) {
        return coefficient(at, inputs.iatCoefficient) * coefficient(at, inputs.cltCoefficient);
    }

    /** The newest live frame: its enrichment is the present one. */
    void newestFrame(Map<String, Double> frame) {
        enrichmentNow = fuelEnrichment(frame);
    }

    /**
     * The enrichment a leaner write of the cell counts on ([tag:ve_trim_floor]): the smaller of the present one and the
     * one the cell's newest data ran at; NaN before any frame.
     */
    double floorEnrichment(int row, int col) {
        double cell = cellEnrichment[row][col];
        return Double.isNaN(cell) ? enrichmentNow : Math.min(enrichmentNow, cell);
    }

    private double fuelMultipliers(Map<String, Double> at) {
        return longTermTrim(at) * coefficient(at, inputs.iatCoefficient) * coefficient(at, inputs.cltCoefficient);
    }

    /**
     * The target table was edited and the data kept: where a frame lacks the ECU's own target, the edited table is the
     * target.
     */
    void targetEdited(IniFileModel ini, ConfigurationImage image) {
        Double[][] now = Grid.read(ini, image, target.field);
        for (int row = 0; row < target.values.length && row < now.length; row++) {
            System.arraycopy(now[row], 0, target.values[row], 0, Math.min(now[row].length, target.values[row].length));
        }
    }

    /** [tag:ve_start_at_once] The learner's own target table, [load row][RPM column] as shown; for reading only. */
    Double[][] targetValues() {
        return target.values;
    }

    /** The INI name of the target table's values: tables with the same one use one target table. */
    String targetField() {
        return target.field.getName();
    }

    /**
     * [tag:ve_readout_smoothing] The {@link #measured} that {@link #preview} would set for this frame, read only: the
     * shown lambda channel, or the raw lambda where the frame lacks it but has the ECU's final target (as
     * {@link #mixtureRatio} sets it). Changes nothing.
     */
    double shownReading(Map<String, Double> frame) {
        double shown = value(frame, inputs.shownLambda);
        double raw = value(frame, inputs.rawLambda);
        double finalTarget = value(frame, inputs.targetLambda);
        if (raw > 0 && finalTarget > 0) {
            return shown > 0 ? shown : raw;
        }
        return shown;
    }

    /**
     * Measured over target lambda, using the ECU's final target when it reports one.
     * @param show when not null, sets its {@link #measured} and {@link #desired} in the shown units so that their
     *             ratio is the one used
     */
    private double mixtureRatio(Map<String, Double> frame, double shown, double raw, @Nullable Autotune show) {
        double finalTarget = value(frame, inputs.targetLambda);
        if (raw > 0 && finalTarget > 0) {
            if (show != null) {
                show.measured = shown > 0 ? shown : raw;
                show.desired = finalTarget * show.measured / raw;
            }
            return raw / finalTarget;
        }
        double tx = target.xValue(frame);
        double ty = target.yValue(frame);
        double tableTarget = Double.isFinite(tx) && Double.isFinite(ty)
            ? TableRebin.lookup(target.x, target.y, target.values, tx, ty) : Double.NaN;
        if (show != null) {
            show.desired = tableTarget;
        }
        return shown / tableTarget;
    }

    /** {@link #appliedTrim} as a factor; 1 where it is unknown. */
    private double longTermTrim(Map<String, Double> frame) {
        double trim = appliedTrim(frame);
        return Double.isFinite(trim) ? 1 + trim : 1;
    }

    private static double coefficient(Map<String, Double> frame, String channel) {
        double value = value(frame, channel);
        return value > 0 ? value : 1;
    }

    /**
     * Within half a bin step beyond the first or last breakpoint the ECU uses the edge cell, so the
     * reading belongs there. Further out the table does not describe the engine.
     */
    static boolean offTable(Double[] bins, double value) {
        int last = bins.length - 1;
        double below = bins[0] - (bins[1] - bins[0]) / 2;
        double above = bins[last] + (bins[last] - bins[last - 1]) / 2;
        return value < below || value > above;
    }

    private static double value(Map<String, Double> frame, String channel) {
        if (channel == null) {
            return Double.NaN;
        }
        Double value = frame.get(channel);
        return value == null ? Double.NaN : value;
    }

    /** Why this table is not learning at all, or null while it can learn. */
    String stopMessage() {
        if (blocked != null) {
            return blocked;
        }
        return unitsMismatch ? "Load reading and table use different units, so " + ve.title
            + " is not learned. Check the load axis settings of this table." : null;
    }

    void rememberLockedFits(boolean trimsRequired) {
        for (int row = 0; row < ve.y.length; row++) {
            for (int col = 0; col < ve.x.length; col++) {
                if (!locked[row][col]) {
                    continue;
                }
                if (trimsRequired && !hasTrims()) {
                    fitBeforeEdit[row][col] = Double.NaN;
                    continue;
                }
                double trim = trim(row, col);
                LockedFit fit = lockedFit(row, col, trim, limits());
                if (fit != null) {
                    fitBeforeEdit[row][col] = fit.ve * (1 + trim);
                }
            }
        }
    }

    double priorFit(int row, int col) {
        double fuel = fitBeforeEdit[row][col];
        return Double.isFinite(fuel) ? inBounds(fuel / (1 + trim(row, col)), ve.values[row][col]) : Double.NaN;
    }

    boolean hasTrims() {
        return trims != null;
    }

    /** The ECU's learned trim of a cell as a fraction, 0 when none is counted. */
    double trim(int row, int col) {
        return trims == null ? 0 : trims[row][col];
    }

    /** @param trims per cell as fractions, the VE table's shape; null counts none */
    void setTrims(@Nullable double[][] trims) {
        setTrims(trims, Double.NaN);
    }

    /**
     * @param removeLimit the ECU's remove limit as a fraction, for Apply's default of leaving large negative high-load
     *                    trims out of the VE in the preview ([tag:ve_trim_left_out]); NaN folds every trim
     */
    void setTrims(@Nullable double[][] trims, double removeLimit) {
        this.trims = trims;
        leftOutRemoveLimit = removeLimit;
        updates++;
    }

    boolean isLocked(int row, int col) {
        return locked[row][col];
    }

    /** The INI's largest VE value. */
    double maxVe() {
        return max;
    }

    /** A locked cell keeps the fuel it gets now, whatever the data says. */
    void setLocked(int row, int col, boolean lock) {
        if (!lock) {
            fitBeforeEdit[row][col] = Double.NaN;
        }
        locked[row][col] = lock;
        updates++;
    }

    CellProposal proposal(int row, int col) {
        double trim = trim(row, col);
        CellProposal cell = proposal(row, col, trim, locked[row][col]);
        if (!Double.isNaN(leftOutRemoveLimit) && cell.newVe < cell.oldVe
                && ApplyPlan.isLeftOut(trim, highLoadRows(limits)[row], leftOutRemoveLimit)) {
            return cell.keptForLeftOutTrim();
        }
        return cell;
    }


    /**
     * What this table offers for one cell whose fuel today is VE x (1 + trim). The trim moves into the VE in any case;
     * a data change is relative to that fuel and limited, so a step never changes the cell's fuel by more than the
     * limit, apart from rounding to the field and the INI minimum and maximum.
     * @param trim the ECU's learned trim of the cell as a fraction
     * @param lock keep the fuel the cell gets now
     */
    CellProposal proposal(int row, int col, double trim, boolean lock) {
        return proposal(row, col, trim, lock, true);
    }

    /**
     * @param moveTrim true when the trim is cleared after this change and so moves into the VE (Apply); false when
     *                 it stays in the ECU (live tuning), so the VE alone takes the data change
     */
    CellProposal proposal(int row, int col, double trim, boolean lock, boolean moveTrim) {
        return proposal(row, col, trim, lock, moveTrim, limits);
    }

    /**
     * @param limits the limits the change keeps to, and where high load starts
     * @return the {@link #leanAddition} where there is one, else the proposal from the clean data; where lean
     *         readings are warned of, a cell held for reversion whose lean data is still too little says so
     *         ({@link CellProposal.Status#LOW_DATA}): it is collecting for fuel, not held from it
     */
    CellProposal proposal(int row, int col, double trim, boolean lock, boolean moveTrim, Limits limits) {
        return proposal(row, col, trim, lock, moveTrim, limits, freshDecides(row, col, trim, lock, moveTrim, limits));
    }

    /**
     * [tag:ve_kept_data_never_holds_fuel] The owner's rule that at high load a lean reading always gets fuel: kept
     * data never holds back or shrinks an addition there. In a row where lean readings are warned of, a written cell
     * has two proposals, clean and lean alike: from all of its data, and from its data since its last write alone
     * ({@link CellStatistics#freshSummary}), which is how it would be decided without the data it kept. Where the
     * fresh one adds fuel, the cell offers the larger addition of the two, and live tuning writes it as soon as either
     * of them is due by its own weight ({@link #otherAddition}): its fuel comes no later and in no smaller step than
     * on either. Taking fuel out, done and a cell that its new data does not add to go by all of its data.
     */
    private boolean freshDecides(int row, int col, double trim, boolean lock, boolean moveTrim, Limits limits) {
        if (!keepsWrittenDataInGuardedRow(row, col, limits)) {
            return false;
        }
        CellProposal fresh = proposal(row, col, trim, lock, moveTrim, limits, true);
        if (!addsFuel(fresh)) {
            return false;
        }
        CellProposal all = proposal(row, col, trim, lock, moveTrim, limits, false);
        return !addsFuel(all) || fresh.newVe > all.newVe;
    }

    private boolean keepsWrittenDataInGuardedRow(int row, int col, Limits limits) {
        return guardedRows(limits)[row]
            && (stats.keepsWrittenData(row, col) || leanStats.keepsWrittenData(row, col));
    }

    /**
     * [tag:ve_kept_data_never_holds_fuel] Where {@link #freshDecides} weighs two additions, the clean proposal
     * ({@link #cleanProposal}) of the data the cell does not offer, if it adds fuel: the cell is due when this one is
     * due by its own weight too, and then writes the larger addition it offers. The clean one, so that flagged
     * readings never make a cell due sooner ([tag:ve_reversion_adds_fuel]). Null where there is no such addition.
     */
    @Nullable
    CellProposal otherAddition(int row, int col, double trim, boolean lock, boolean moveTrim, Limits limits) {
        if (!keepsWrittenDataInGuardedRow(row, col, limits)) {
            return null;
        }
        boolean other = !freshDecides(row, col, trim, lock, moveTrim, limits);
        CellProposal cell = cleanProposal(row, col, trim, lock, moveTrim, limits, other);
        return addsFuel(cell) ? cell : null;
    }

    /** @param fresh from the data since each cell's last write only ({@link #freshDecides}) */
    private CellProposal proposal(int row, int col, double trim, boolean lock, boolean moveTrim, Limits limits,
                                    boolean fresh) {
        CellProposal lean = leanAddition(row, col, trim, lock, moveTrim, limits, fresh);
        if (lean != null) {
            return lean;
        }
        CellProposal clean = cleanProposal(row, col, trim, lock, moveTrim, limits, fresh);
        if (clean.status == CellProposal.Status.REVERSION_HELD && !clean.heldForFlaggedFuel()
                && addsFuelThroughReversion(row, limits)) {
            // [tag:ve_reversion_adds_fuel] Neither change is due: the cockpit shows the lean data collecting.
            CellProposal collecting = proposal(row, col, trim, lock, moveTrim, limits, true, 0, fresh);
            if (collecting.status == CellProposal.Status.LOW_DATA) {
                return collecting;
            }
        }
        return clean;
    }

    /**
     * The proposal from the clean data only, held where too much of it is set aside for exhaust reversion.
     * [tag:ve_flagged_fuel_excess] Where fuel added on flagged readings next to it ({@link #flaggedExcess} E)
     * can make the cell read rich, fuel is taken out only as far as it reads rich beyond that: a proposal that takes
     * fuel out, or calls the cell done while it reads rich, is computed again from the factor times 1 + E. What that
     * still takes out goes by all the usual rules; where it takes nothing out the cell is held
     * ({@link CellProposal#heldForFlaggedFuel}), and a done cell stays done only when it is done that way too.
     * Proposals that add fuel are as they are, and with E = 0 nothing changes.
     */
    CellProposal cleanProposal(int row, int col, double trim, boolean lock, boolean moveTrim, Limits limits) {
        return cleanProposal(row, col, trim, lock, moveTrim, limits,
            freshDecides(row, col, trim, lock, moveTrim, limits));
    }

    private CellProposal cleanProposal(int row, int col, double trim, boolean lock, boolean moveTrim,
                                         Limits limits, boolean fresh) {
        CellProposal cell = proposal(row, col, trim, lock, moveTrim, limits, false, 0, fresh);
        double excess = flaggedExcess(row, col);
        boolean done = cell.status == CellProposal.Status.WITHIN_DEADBAND && cell.wantedPercent < 0;
        if (!(excess > 0) || !cell.takesOut() && !done) {
            return cell;
        }
        CellProposal explained = proposal(row, col, trim, lock, moveTrim, limits, false, excess, fresh);
        if (explained.takesOut()) {
            return explained;
        }
        if (done && explained.status == CellProposal.Status.WITHIN_DEADBAND) {
            return cell.withFlaggedExcess(excess);
        }
        return cell.heldForFlaggedFuel(excess);
    }

    /**
     * [tag:ve_reversion_adds_fuel] In a row where lean readings are warned of, the proposal from {@link #leanStats},
     * never held for reversion, when it adds fuel and more than the clean proposal does; null otherwise. So a lean
     * cell is offered at least what its clean data offer at the same moment, and a proposal that takes fuel out is
     * always the clean one.
     */
    @Nullable
    CellProposal leanAddition(int row, int col, double trim, boolean lock, boolean moveTrim, Limits limits) {
        return leanAddition(row, col, trim, lock, moveTrim, limits,
            freshDecides(row, col, trim, lock, moveTrim, limits));
    }

    @Nullable
    private CellProposal leanAddition(int row, int col, double trim, boolean lock, boolean moveTrim,
                                        Limits limits, boolean fresh) {
        if (!addsFuelThroughReversion(row, limits)) {
            return null;
        }
        CellProposal lean = proposal(row, col, trim, lock, moveTrim, limits, true, 0, fresh);
        if (!addsFuel(lean)) {
            return null;
        }
        CellProposal clean = cleanProposal(row, col, trim, lock, moveTrim, limits, fresh);
        return addsFuel(clean) && clean.newVe >= lean.newVe ? null : lean;
    }

    /** The proposal writes more fuel than the cell gets now. */
    static boolean addsFuel(CellProposal cell) {
        return cell.learned() && cell.newVe > cell.trimOnlyVe;
    }

    /**
     * @param lean from {@link #leanStats}, without the reversion hold; else from {@link #stats}
     * @param excess E of {@link #flaggedExcess}: the data's factor counts times 1 + E, and the done hold is only read,
     *               not marked; 0 for the proposal as the data read
     * @param fresh from the cell's data since its last write only ([tag:ve_kept_data_never_holds_fuel]); the done hold
     *              is then only read, not marked
     */
    private CellProposal proposal(int row, int col, double trim, boolean lock, boolean moveTrim, Limits limits,
                                    boolean lean, double excess, boolean fresh) {
        double old = ve.values[row][col];
        CellStatistics source = lean ? leanStats : stats;
        CellStatistics.Summary data = fresh ? source.freshSummary(row, col) : source.summary(row, col);
        double share = data.reversionShare();
        double effective = old * (1 + trim);
        // The data measured against today's fuel, which already had the trim on top of the VE.
        double factor = excess == 0 ? data.factor : data.factor * (1 + excess);
        double need = factor / (1 + trim) - 1;
        double wanted = need * Math.min(1, data.weight / fullWeight(need));
        double low = Math.min(min, old);
        double high = Math.max(max, old);
        double moved = trim == 0 || !moveTrim ? old : onGrid(effective);
        boolean trimBounded = moved < low || moved > high;
        moved = Math.max(low, Math.min(high, moved));
        CellProposal.Status status;
        double value = moved;
        boolean inside = false;
        boolean checking = false;
        if (lock) {
            status = CellProposal.Status.LOCKED;
        } else if (stopMessage() != null || !(data.weightAll > 1e-6)) {
            status = CellProposal.Status.NO_DATA;
        } else if (!lean && data.weightAll >= MIN_WEIGHT && share >= ReversionGate.CELL_HOLD_SHARE) {
            status = CellProposal.Status.REVERSION_HELD;
        } else if (!(data.weight >= MIN_WEIGHT) || !Double.isFinite(factor) || !(old > 0) || !(effective > 0)) {
            status = CellProposal.Status.LOW_DATA;
        } else {
            boolean harness = !Double.isNaN(stepLimitForHarness);
            boolean highRow = highLoadRows(limits)[row];
            double up = harness ? stepLimitForHarness : limits.maxStepUp(highRow);
            double down = harness ? stepLimitForHarness : limits.maxStepDown(highRow);
            double change = Math.max(-down, Math.min(up, wanted));
            double within = doneWithin(row, need, limits);
            inside = Math.abs(need) < within;
            boolean wasDone = doneHold && source.doneHeld(row, col, trim, data.weight);
            if (done(need, within, band(limits), wasDone)) {
                // [tag:ve_autotune_done_within] Done is judged on the full measured need, not on the blended step:
                // a cell with little data must not look done while its real need is outside the tolerance. Nothing
                // inside the tolerance is written.
                // [tag:ve_autotune_own_data] Done only from data of the cell itself: next to a held point its data is
                // mostly the neighbour's.
                // [tag:ve_done_measured] And only from data taken since the cell's last write: the points it kept
                // from before are a prediction of the new fuel, not a measurement of it. They still count for "within
                // the tolerance, nothing to write"; until the new readings show it, the cell is collecting.
                CellStatistics.Summary since = source.freshSummary(row, col);
                double sinceNeed = (excess == 0 ? since.factor : since.factor * (1 + excess)) / (1 + trim) - 1;
                boolean measured = since.ownWeight >= MIN_WEIGHT && since.weight >= MIN_WEIGHT
                    && done(sinceNeed, doneWithin(row, sinceNeed, limits), band(limits), wasDone);
                status = measured ? CellProposal.Status.WITHIN_DEADBAND : CellProposal.Status.LOW_DATA;
                checking = !measured && source.keepsWrittenData(row, col);
            } else if (wanted <= -Math.min(within, DEADBAND) && down == 0) {
                // No leaner change allowed here at all. The same threshold as the smallest write below, so a cell
                // outside a tolerance tighter than the deadband never reads as still collecting.
                status = CellProposal.Status.LIMITED;
            } else if (Math.abs(change) < Math.min(within, DEADBAND)) {
                // Outside the tolerance but the blended step is still too small to write: keep collecting.
                status = CellProposal.Status.LOW_DATA;
            } else {
                value = moveTrim ? step(effective, change, up, down) : step(old, change, up, down);
                boolean bounded = value < low || value > high;
                value = Math.max(low, Math.min(high, value));
                // Rounding an off-grid value must never turn a step around.
                value = change > 0 ? Math.max(value, moved) : Math.min(value, moved);
                status = bounded || change != wanted ? CellProposal.Status.LIMITED : CellProposal.Status.UPDATED;
            }
            // [tag:ve_done_hold] Only a judgement of the need marks, keeps or ends the hold; a pause of the data (a
            // stop, a reversion hold, too little data) leaves it as it was.
            if (doneHold && excess == 0 && !fresh) {
                source.holdDone(row, col, trim, inside && status == CellProposal.Status.WITHIN_DEADBAND,
                    status == CellProposal.Status.WITHIN_DEADBAND, data.weight);
            }
        }
        CellProposal cell = new CellProposal(status, data.factor, data.spread, data.weight, data.seconds, share,
            wanted * 100, old, moveTrim ? trim : 0, moved, trimBounded, value,
            data.weight > 0 && Double.isFinite(need) ? need * 100 : Double.NaN, checking);
        if (excess != 0) {
            cell = cell.withFlaggedExcess(excess);
        }
        return status == CellProposal.Status.WITHIN_DEADBAND && !inside ? cell.heldDone() : cell;
    }

    /**
     * [tag:ve_done_hold] Whether a cell is done: its full measured need is within the tolerance, or the cell was done
     * and now needs less fuel by less than {@link #DONE_HOLD} times the tolerance, so that the scatter of its estimate
     * neither flips the mark nor takes fuel out on noise. A need for more fuel past {@code within} is never held: it
     * ends the mark at once and is written as without the hold.
     * @param need the full measured change of fuel as a fraction, + for more fuel
     * @param within the tolerance for this need ({@link #doneWithin})
     * @param tolerance the operator's tolerance as a fraction
     * @param wasDone the cell was done, and has the same data since
     */
    static boolean done(double need, double within, double tolerance, boolean wasDone) {
        return Math.abs(need) < within || wasDone && need < 0 && need > -DONE_HOLD * tolerance;
    }

    /**
     * How close to the target a cell's full measured need must be for the cell to be done, as a fraction.
     * [tag:ve_autotune_done_within] The operator's tolerance, except that a lean reading (the cell needs more fuel) in
     * a row where lean readings are warned of is done only within the smaller of that and {@link #DEADBAND}: lean
     * never hides behind a wide tolerance at high load.
     * @param need the cell's full measured change of fuel as a fraction, + for more fuel
     */
    double doneWithin(int row, double need, Limits limits) {
        double within = band(limits);
        if (need > 0 && guardedRows(limits)[row]) {
            return Math.min(within, DEADBAND);
        }
        return within;
    }

    /** Largest relative increase of one update for a cell in this row, with this table's {@link #limits}. */
    double maxStepUp(int row) {
        return limits.maxStepUp(highLoad[row]);
    }

    double maxStepDown(int row) {
        return limits.maxStepDown(highLoad[row]);
    }

    /** The grid stored values fall on; 0 for a float field. */
    double grid() {
        return ve.field.getType() == FieldType.FLOAT ? 0 : ve.field.getMultiplier();
    }



    /** Writes one VE value into the image, as the field stores it. */
    void writeVe(ConfigurationImage image, int row, int col, double value) {
        ArrayIniField field = ve.field;
        ConfigurationImage.setScalarValue(image.getByteBuffer(field.getOffset(row, col),
            field.getType().getStorageSize()), field.getType(), Double.toString(value),
            Field.NO_BIT_OFFSET, field.getMultiplier(), 0);
    }

    /** One VE value of the image, as the field stores it. */
    double readVe(ConfigurationImage image, int row, int col) {
        return ConfigurationImageGetterSetter.getArrayValues(ve.field, image)[row][col];
    }

    /**
     * [tag:ve_trim_move] The VE that gives {@code value}'s fuel with {@code trim} on top: the inverse of the move's
     * VE x (1 + trim), on the field's grid the same way.
     */
    double withoutTrim(double value, double trim) {
        return onGrid(value / (1 + trim));
    }

    /** The stored bytes of this VE table in the image. */
    byte[] veBytes(ConfigurationImage image) {
        return image.getRange(ve.field.getOffset(), ve.field.getSize());
    }

    /** A value on the field's grid, half to even. */
    private double onGrid(double value) {
        if (ve.field.getType() == FieldType.FLOAT) {
            return value;
        }
        double grid = ve.field.getMultiplier();
        return Math.rint(value / grid) * grid;
    }

    /** base x (1 + change) on the field's grid, half to even; rounding never goes past the limits. */
    private double step(double base, double change, double up, double down) {
        double value = base * (1 + change);
        if (ve.field.getType() == FieldType.FLOAT) {
            return value;
        }
        double grid = ve.field.getMultiplier();
        value = onGrid(value);
        double tolerance = 1e-9 * Math.abs(base);
        if (value > base * (1 + up) + tolerance) {
            value -= grid;
        } else if (value < base * (1 - down) - tolerance) {
            value += grid;
        }
        return value;
    }

    /** [tag:ve_locked_fit] What a locked cell reads and the VE that would fit it ({@link #lockedFit}). */
    static final class LockedFit {
        /** Below this, in percent, a reading counts as on target. */
        static final double ON_TARGET_PERCENT = 0.05;
        /** What the cell's readings are off their target with the ECU's trims as they are, in percent, + lean. */
        final double reads;
        /** [tag:ve_range_edge] {@link CellStatistics.Summary#edge} of those readings. */
        final int edge;
        /** The VE that brings the readings to the target while the trims stay as they are; NaN where none follows. */
        final double ve;

        private LockedFit(double reads, int edge, double ve) {
            this.reads = reads;
            this.edge = edge;
            this.ve = ve;
        }
    }

    /**
     * [tag:ve_locked_fit] For an operator who types the VE of a locked cell in by hand, which clears no trim: what the
     * wideband reads against the target with the trim the ECU has in the cell now, and the VE that brings it there while
     * that trim stays. With F the measured need (the true VE over the one in the table) and T the trim that is
     * F / (1 + T) - 1, and the VE x F / (1 + T) on the table's grid and inside its bounds. So the VE never leans a cell
     * that reads on target or lean, and a closed loop has nothing left to learn there. A VE with the trim counted in
     * would run off by the trim. Rounding aside, without trims it is the VE a write sets in the same cell unlocked.
     *
     * <p>The readings are those of the AFR error view's number. In a row where lean readings are warned of, the data that ask for more fuel than those, enough
     * for a write to add it, count instead: the ones learned although flagged ([tag:ve_reversion_adds_fuel]) and what a
     * written cell kept ([tag:ve_kept_data_never_holds_fuel]).
     *
     * <p>No VE where the reading is only a "more than" ([tag:ve_range_edge]), where a cell that does not read lean is
     * held for exhaust reversion, and where fuel next to it explains a rich reading ([tag:ve_flagged_fuel_excess]).
     * Display only: it asks for no proposal, so it moves no done hold.
     * @param trim the trim the ECU has in the cell now, as a fraction
     * @return null where the readings are too few to say
     */
    @Nullable
    LockedFit lockedFit(int row, int col, double trim, Limits limits) {
        boolean written = stats.keepsWrittenData(row, col);
        CellStatistics.Summary all = stats.summary(row, col);
        CellStatistics.Summary data = written ? stats.freshSummary(row, col) : all;
        if (written && !(data.weight >= MIN_WEIGHT)) {
            return null;
        }
        if (guardedRows(limits)[row]) {
            data = moreFuel(data, all, row, trim, limits);
            if (addsFuelThroughReversion(row, limits)) {
                data = moreFuel(data, leanStats.summary(row, col), row, trim, limits);
                data = moreFuel(data, leanStats.freshSummary(row, col), row, trim, limits);
            }
        }
        if (!(data.weight >= MIN_WEIGHT) || !Double.isFinite(data.factor)) {
            return null;
        }
        double need = data.factor / (1 + trim);
        double reads = (need - 1) * 100;
        double old = ve.values[row][col];
        boolean fits = data.edge() == 0 && old > 0;
        if (reads < LockedFit.ON_TARGET_PERCENT && all.reversionShare() >= ReversionGate.CELL_HOLD_SHARE) {
            fits = false;
        }
        if (reads < 0) {
            need *= 1 + flaggedExcess(row, col);
            fits &= need < 1;
        }
        return new LockedFit(reads, data.edge(), fits ? inBounds(old * need, old) : Double.NaN);
    }

    /** The other data where a write would add fuel on them and more than on these, else these. */
    private CellStatistics.Summary moreFuel(CellStatistics.Summary data, CellStatistics.Summary other, int row,
                                              double trim, Limits limits) {
        double need = other.factor / (1 + trim) - 1;
        boolean adds = other.weight >= MIN_WEIGHT && need > 0 && need >= doneWithin(row, need, limits);
        return adds && !(data.weight >= MIN_WEIGHT && data.factor >= other.factor) ? other : data;
    }

    /** A VE on the table's grid and inside its bounds, which a cell outside them widens to itself. */
    double inBounds(double value, double old) {
        return Math.max(Math.min(min, old), Math.min(Math.max(max, old), onGrid(value)));
    }

    /**
     * The ride data changes some cell, as Apply's plan has it: a removal that waits for the readings since the cell's
     * last write changes nothing ([tag:ve_removal_waits_for_since_write], {@link #shownProposal}), so a table whose
     * only change waits offers no Apply.
     */
    boolean ready() {
        for (int row = 0; row < ve.y.length; row++) {
            for (int col = 0; col < ve.x.length; col++) {
                if (shownProposal(row, col).learned()) {
                    return true;
                }
            }
        }
        return false;
    }

    int hits(int row, int col) {
        return stats.summary(row, col).hits;
    }

    /** Seconds of the steady readings the cell's data holds, a written cell's kept share included. */
    double seconds(int row, int col) {
        return stats.summary(row, col).seconds;
    }

    /**
     * [tag:ve_reversion_below_warning_rows] The smallest share of a cell's data, learned although the exhaust
     * reversion check flagged it, that the cell's tooltip and Details tell of.
     */
    static final double FLAGGED_NOTE_SHARE = 0.10;

    /**
     * [tag:ve_reversion_below_warning_rows] The share of the cell's data that was learned although the exhaust
     * reversion check flagged it (only below the warning rows, where the flag holds nothing back). Display only.
     */
    double flaggedShare(int row, int col) {
        return stats.summary(row, col).flaggedShare();
    }

    /**
     * This table is {@code before} read again because the tab itself wrote it (Apply, a move of the trims): the cells
     * it wrote and those that held data say that it was cleared, and what was cleared before still says so.
     */
    void clearedByRereading(Autotune before) {
        for (int row = 0; row < ve.y.length; row++) {
            for (int col = 0; col < ve.x.length; col++) {
                dataCleared[row][col] |= before.dataCleared[row][col] || before.stats.summary(row, col).time > 0
                    || !ve.values[row][col].equals(before.ve.values[row][col]);
            }
        }
    }

    /** The cell's VE changed since this tune was loaded, by a write or by hand: its data restarted then. */
    boolean everChanged(int row, int col) {
        return changedAt[row][col] != Double.NEGATIVE_INFINITY;
    }

    /**
     * The cell's data was cleared since this tune was read: by a write, Apply's too, or by a hand edit in the cell or,
     * where it held data, beside it. Display only.
     */
    boolean dataCleared(int row, int col) {
        return dataCleared[row][col];
    }

    /**
     * [tag:ve_done_measured] Seconds of the cell's steady readings since its last change: all of its data while it was
     * never written, never the share a written cell keeps ({@link CellStatistics#freshSummary}). Real time: each
     * reading counts its whole duration, however close to the cell it ran. Display only.
     */
    double secondsSinceChange(int row, int col) {
        return stats.freshSummary(row, col).time;
    }

    /**
     * [tag:ve_done_measured] The cell was written and its readings since then are still below {@link #MIN_WEIGHT}:
     * it is being measured again. Display only.
     */
    boolean measuredAgain(int row, int col) {
        return stats.keepsWrittenData(row, col) && !(stats.freshSummary(row, col).weight >= MIN_WEIGHT);
    }

    /**
     * [tag:ve_done_measured] What the readings since the cell's last write measure, in percent of its fuel with this
     * trim, + needs more; NaN while it was never written or they are below {@link #MIN_WEIGHT}. In a warning row a
     * removal from a written cell waits until it is below 0 ([tag:ve_removal_waits_for_since_write]).
     */
    double measuredSinceWritePercent(int row, int col, double trim) {
        CellStatistics.Summary fresh = stats.freshSummary(row, col);
        if (!stats.keepsWrittenData(row, col) || !(fresh.weight >= MIN_WEIGHT) || !Double.isFinite(fresh.factor)) {
            return Double.NaN;
        }
        return (fresh.factor / (1 + trim) - 1) * 100;
    }

    /**
     * [tag:ve_removal_waits_for_since_write] A removal in a warning row ({@link #guardedRows}) from a cell that keeps
     * data of before its last write waits until the cell's readings since that write read rich themselves
     * ({@link #measuredSinceWritePercent}, at least {@link #MIN_WEIGHT} of them). The write rescales the kept share by
     * the change; where a lean reading does not answer the fuel, that share reads rich after an addition while the
     * readings since still read lean. Below the warning rows a removal is due as before. The one rule for live tuning
     * ({@code VeLiveSession#due}, {@code VeLiveSession#shownProposal}), the screen outside it ({@link #shownProposal})
     * and Apply (the apply plan). A positive trim learned after those readings never makes them read rich: they
     * are judged against at most the VE alone, as live tuning (trim 0) judges them.
     * @param cell a proposal of this cell; it takes fuel out where it is below the fuel the cell gets now
     *             ({@link CellProposal#trimOnlyVe}, the VE itself where no trim moves in)
     */
    boolean waitsForReadingsSinceWrite(int row, int col, CellProposal cell, Limits limits) {
        return cell.newVe < cell.trimOnlyVe && guardedRows(limits)[row] && stats.keepsWrittenData(row, col)
            && !(measuredSinceWritePercent(row, col, Math.min(cell.trim, 0)) < 0);
    }

    /**
     * [tag:ve_removal_waits_for_since_write] This learned proposal, or where its removal waits for the readings since
     * the cell's last write ({@link #waitsForReadingsSinceWrite}) the cell being checked
     * ({@link CellProposal#checkingSinceWrite}): no change, as live tuning shows and holds it.
     */
    CellProposal heldForReadingsSinceWrite(int row, int col, CellProposal cell, Limits limits) {
        return cell.learned() && waitsForReadingsSinceWrite(row, col, cell, limits) ? cell.checkingSinceWrite() : cell;
    }

    /**
     * What the screen shows of a cell outside live tuning: {@link #proposal(int, int)}, with a removal that waits for
     * the readings since the cell's last write shown as live tuning shows it
     * ([tag:ve_removal_waits_for_since_write]).
     */
    CellProposal shownProposal(int row, int col) {
        return heldForReadingsSinceWrite(row, col, proposal(row, col), limits);
    }

    /**
     * [tag:ve_range_edge] Whether the data a proposal of the cell was computed from rests on an edge of what one reading
     * measures ({@link CellStatistics.Summary#edge}): -1 rich, +1 lean, 0 not. The cell is then at least as far off
     * as its need says. Display only.
     * @param cell a proposal of this cell: its factor tells which of the cell's data it was read from (the clean data,
     *             the data with flagged readings learned, or either since the cell's last write)
     */
    int dataEdge(int row, int col, CellProposal cell) {
        CellStatistics.Summary clean = stats.summary(row, col);
        for (CellStatistics.Summary data : new CellStatistics.Summary[]{clean, leanStats.summary(row, col),
                stats.freshSummary(row, col), leanStats.freshSummary(row, col)}) {
            if (data.factor == cell.factor) {
                return data.edge();
            }
        }
        return clean.edge();
    }



    static boolean passes(VeAnalyzeFilter filter, double value, double limit) {
        if (!Double.isFinite(value) || !Double.isFinite(limit)) {
            return false;
        }
        // The INI operator describes the rejection condition.
        switch (filter.getOperator()) {
            case "<": return value >= limit;
            case ">": return value <= limit;
            case "<=": return value > limit;
            case ">=": return value < limit;
            case "=":
            case "==": return value != limit;
            case "!=": return value == limit;
            default: return false;
        }
    }

    private static double number(String expression, IniFileModel ini, ConfigurationImage image) {
        Double value = ExpressionEvaluator.evaluateNumericExpression(expression, ini, image);
        if (value == null || !Double.isFinite(value)) {
            throw new IllegalArgumentException("Cannot resolve " + expression);
        }
        return value;
    }

    static final class Grid {
        final String title;
        final String xChannel;
        final String yChannel;
        /** [tag:ve_joint_table] The ECU channel {@link #yChannel} shows ({@link MapChannels#shownChannel}). */
        private final String loadChannel;
        final Double[] x;
        final Double[] y;
        final Double[][] values;
        final ArrayIniField field;
        /** Multiplies the channel reading into the units the breakpoints are shown in. */
        final double xScale;
        final double yScale;
        /** Shown over stored units of the Y breakpoints. */
        final double yRatio;
        /** The INI's units of the Y breakpoints, resolved for this tune; null when they cannot be. */
        @Nullable
        final String yUnits;

        Grid(IniFileModel ini, ConfigurationImage image, String name) {
            TableModel table = ini.getTable(name);
            if (table == null || table.getXBinsChannel() == null || table.getYBinsChannel() == null) {
                throw new IllegalArgumentException("Missing table or axes for " + name);
            }
            title = table.getTitle();
            xChannel = table.getXBinsChannel();
            yChannel = table.getYBinsChannel();
            loadChannel = MapChannels.shownChannel(ini, yChannel);
            x = axis(ini, image, table.getXBinsConstant());
            y = axis(ini, image, table.getYBinsConstant());
            xScale = channelScale(ini, image, table.getXBinsConstant(), xChannel);
            yScale = channelScale(ini, image, table.getYBinsConstant(), yChannel);
            ArrayIniField yBins = field(ini, image, table.getYBinsConstant());
            yRatio = displayRatio(ini, image, yBins);
            yUnits = units(ini, image, yBins.getUnits());
            field = field(ini, image, table.getZBinsConstant());
            values = read(ini, image, field);
            if (values.length != y.length || values[0].length != x.length) {
                throw new IllegalArgumentException("Table dimensions differ from axes for " + name);
            }
        }

        /** [tag:ve_joint_table] The same breakpoints, in the same units, of the same RPM and load channels. */
        boolean sameCells(Grid other) {
            return loadChannel != null && xChannel != null && Arrays.equals(x, other.x) && Arrays.equals(y, other.y) && yRatio == other.yRatio
                && xChannel.equals(other.xChannel) && loadChannel.equals(other.loadChannel);
        }

        double xValue(Map<String, Double> frame) {
            return value(frame, xChannel) * xScale;
        }

        double yValue(Map<String, Double> frame) {
            return value(frame, yChannel) * yScale;
        }

        /**
         * Breakpoints with a unit-dependent scale (kPa shown as psi) are shown in other units than they are
         * stored in. A plain ECU channel such as veTableYAxis has one fixed scale, so it reports the stored
         * units (the firmware writes the very load it looked the table up with); the shown value is the
         * reading times the same ratio {@link #read} applies to the breakpoints. Expression channels such
         * as veTableYAxisDisplay already follow the unit setting.
         */
        private static double channelScale(IniFileModel ini, ConfigurationImage image, String binsName, String channel) {
            ArrayIniField bins = field(ini, image, binsName);
            if (bins.getScaleExpression() == null || !MapChannels.isPlainOutputChannel(ini, channel)) {
                return 1;
            }
            return displayRatio(ini, image, bins);
        }

        @Nullable
        private static String units(IniFileModel ini, ConfigurationImage image, @Nullable String units) {
            if (units == null) {
                return null;
            }
            String text = TsStringFunction.containsStringFunction(units)
                ? TsStringFunction.resolve(units, ini, image, null) : units;
            return text == null ? null : text.replace("{", "").replace("}", "").replace("\"", "").trim();
        }

        private static double displayRatio(IniFileModel ini, ConfigurationImage image, ArrayIniField field) {
            return field.getScaleExpression() == null ? 1
                : number(field.getScaleExpression(), ini, image) / field.getMultiplier();
        }

        private static ArrayIniField field(IniFileModel ini, ConfigurationImage image, String name) {
            IniField field = ini.findIniField(name).orElse(null);
            if (!(field instanceof ArrayIniField) || !ExpressionEvaluator.containsMainPageField(image, field)) {
                throw new IllegalArgumentException("Missing main page array " + name);
            }
            return (ArrayIniField) field;
        }

        private static Double[] axis(IniFileModel ini, ConfigurationImage image, String name) {
            Double[][] data = read(ini, image, field(ini, image, name));
            Double[] bins = data.length == 1 ? data[0] : Arrays.stream(data).map(row -> row[0]).toArray(Double[]::new);
            if (bins.length < 2 || TableRebin.axisError(bins, -Double.MAX_VALUE, Double.MAX_VALUE) != null) {
                throw new IllegalArgumentException("Invalid breakpoints for " + name);
            }
            return bins;
        }

        private static Double[][] read(IniFileModel ini, ConfigurationImage image, ArrayIniField field) {
            Double[][] data = ConfigurationImageGetterSetter.getArrayValues(field, image);
            if (field.getTranslate() != 0 || field.getTranslateExpression() != null || !(field.getMultiplier() > 0)) {
                throw new IllegalArgumentException("Unsupported scaling for " + field.getName());
            }
            // Array reads use the default branch. Match the actual AFR/lambda and load display channels.
            if (field.getScaleExpression() != null) {
                double ratio = displayRatio(ini, image, field);
                for (Double[] row : data) {
                    Arrays.setAll(row, i -> row[i] * ratio);
                }
            }
            return data;
        }
    }
}
