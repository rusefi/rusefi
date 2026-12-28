package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.VeAnalyzeFilter;
import com.opensr5.ini.VeAnalyzeMap;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * A single writer feeds one fixed calibration in time order. The session uses INI filter defaults,
 * the standard delay model and default change limits. Immutable snapshots can be passed to other threads for display.
 */
public final class AutotuneSession {
    private final List<Autotune> tables = new ArrayList<>();
    private final List<VeAnalyzeFilter> filters = new ArrayList<>();
    private final Set<String> channels;
    private final AutotuneEngine engine;
    private Result finished;

    public AutotuneSession(IniFileModel ini, ConfigurationImage image) {
        String unsupported = Autotune.unsupportedFirmware(ini);
        if (unsupported != null) {
            throw new IllegalArgumentException(unsupported);
        }
        Set<String> seen = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (VeAnalyzeMap map : ini.getVeAnalyzeMaps()) {
            if (Boolean.TRUE.equals(ExpressionEvaluator.evaluateBooleanExpression(map.getActiveCondition(), ini, image))
                    && seen.add(map.getTableName())) {
                Autotune table = new Autotune(ini, image, map);
                table.setLimits(Limits.DEFAULTS);
                table.setBandInForce(Limits.DEFAULTS.doneWithinPercent);
                tables.add(table);
            }
        }
        if (tables.isEmpty()) {
            throw new IllegalArgumentException("No active VE analysis map");
        }
        engine = new AutotuneEngine(ini, tables);
        Set<String> names = new LinkedHashSet<>();
        engine.channels(names);
        for (VeAnalyzeFilter filter : ini.getVeAnalyzeFilters()) {
            if (filter.isStandard()) {
                if ("std_Custom".equalsIgnoreCase(filter.getName())) {
                    continue;
                }
                throw new IllegalArgumentException("Unsupported filter " + filter.getName());
            }
            names.add(filter.getOutputChannel());
            filters.add(filter);
        }

        channels = Collections.unmodifiableSet(names);
    }

    /** Keys for resolved output values, including expression channels and filter inputs. */
    public Set<String> channels() {
        return channels;
    }

    /** Called synchronously once per judged point per table, possibly several frames after ingestion. */
    public void setListener(Consumer<Decision> listener) {
        Objects.requireNonNull(listener);
        engine.setListener(point -> {
            for (int i = 0; i < tables.size(); i++) {
                listener.accept(new Decision(tables.get(i).ve.field.getName(), point, i));
            }
        });
    }

    /**
     * Time is in seconds. The caller may reuse the map immediately. Missing values stay missing.
     * Feed uncollected frames during a pause to maintain sensor timing without learning from them.
     */
    public void add(double time, Map<String, Double> values, boolean collecting) {
        if (finished != null) {
            throw new IllegalStateException("Autotune session is finished");
        }
        if (!Double.isFinite(time)) {
            throw new IllegalArgumentException("Expected a finite timestamp");
        }
        Map<String, Double> frame = new HashMap<>();
        for (String channel : channels) {
            Double value = values.get(channel);
            if (value != null && Double.isFinite(value)) {
                frame.put(channel, value);
            }
        }
        boolean pass = true;
        for (VeAnalyzeFilter filter : filters) {
            double value = AutotuneFrame.value(frame, filter.getOutputChannel());
            if (!Autotune.passes(filter, value, filter.getDefaultValue())) {
                pass = false;
                break;
            }
        }
        engine.add(new AutotuneFrame(time, frame, collecting, pass));
    }

    /** Read current evidence without prematurely judging points awaiting wideband readings. */
    public Result snapshot() {
        return finished == null ? new Result(engine, tables) : finished;
    }

    /** Flush the delay buffer once and close the session to further input. */
    public Result finish() {
        if (finished == null) {
            engine.finish();
            finished = new Result(engine, tables);
        }
        return finished;
    }

    public static final class Decision {
        public final String table;
        public final double time;
        public final double seconds;
        public final double alignedLambda;
        public final boolean collecting;
        public final boolean reversion;
        /** Null when the sample passed the table checks. */
        @Nullable public final RejectReason rejection;

        private Decision(String table, AutotuneEngine.Judged point, int index) {
            this.table = table;
            time = point.time;
            seconds = point.seconds;
            alignedLambda = point.lambda[index];
            collecting = point.collecting;
            reversion = point.reversion[index];
            rejection = point.verdict[index];
        }
    }

    public static final class Result {
        public final List<Table> tables;
        public final int ignoredFrames;
        public final int pendingFrames;

        private Result(AutotuneEngine engine, List<Autotune> sources) {
            List<Table> copies = new ArrayList<>();
            for (Autotune source : sources) {
                copies.add(new Table(source));
            }
            tables = Collections.unmodifiableList(copies);
            ignoredFrames = engine.ignoredFrames;
            pendingFrames = engine.pending();
        }
    }

    public static final class Table {
        public final String name;
        @Nullable public final String stopMessage;
        public final Map<RejectReason, Double> rejectedSeconds;
        /** Row-major order in the tune's storage coordinates. */
        public final List<Cell> cells;

        private Table(Autotune source) {
            name = source.ve.field.getName();
            stopMessage = source.stopMessage();
            Map<RejectReason, Double> rejected = new EnumMap<>(RejectReason.class);
            for (RejectReason reason : RejectReason.values()) {
                double seconds = source.rejectSeconds[reason.ordinal()];
                if (seconds > 0) {
                    rejected.put(reason, seconds);
                }
            }
            rejectedSeconds = Collections.unmodifiableMap(rejected);
            List<Cell> copies = new ArrayList<>();
            for (int row = 0; row < source.ve.y.length; row++) {
                for (int col = 0; col < source.ve.x.length; col++) {
                    copies.add(new Cell(source, row, col));
                }
            }
            cells = Collections.unmodifiableList(copies);
        }
    }

    public static final class Cell {
        public final int row;
        public final int column;
        public final double x;
        public final double y;
        public final int hits;
        public final CellProposal proposal;

        private Cell(Autotune source, int row, int column) {
            this.row = row;
            this.column = column;
            x = source.ve.x[column];
            y = source.ve.y[row];
            hits = source.hits(row, column);
            proposal = source.proposal(row, column);
        }
    }
}
