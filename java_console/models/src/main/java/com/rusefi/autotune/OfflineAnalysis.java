package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.VeAnalyzeFilter;
import com.rusefi.logview.CsvLogReader;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntFunction;

/** Replay with the default delay, sample gates and limits. Never modifies the supplied calibration. */
public final class OfflineAnalysis {
    private OfflineAnalysis() {
    }

    public static void writeReport(IniFileModel ini, ConfigurationImage image, CsvLogReader log, Path output)
            throws IOException {
        writeReport(ini, image, log, output, Collections.emptyMap());
    }

    /** Explicit INI output channel to log label mappings for recordings from other firmware revisions. */
    public static void writeReport(IniFileModel ini, ConfigurationImage image, CsvLogReader log, Path output,
                                   Map<String, String> labels) throws IOException {
        AutotuneSession session = new AutotuneSession(ini, image);
        Set<String> names = session.channels();
        AutotuneSession.Result result;
        Map<String, IntFunction<Double>> readers = bindChannels(ini, image, log, names, labels);
        Files.createDirectory(output);
        try (BufferedWriter trace = Files.newBufferedWriter(output.resolve("samples.csv"))) {
            trace.write("time,seconds,table,alignedLambda,verdict,reversion\n");
            session.setListener(point -> {
                try {
                    trace.write(point.time + "," + point.seconds + "," + point.table + "," + point.alignedLambda
                        + "," + (point.rejection == null ? "PASSED" : point.rejection.name())
                        + "," + point.reversion + "\n");
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
            Map<String, FilterCounts> counts = new LinkedHashMap<>();
            for (VeAnalyzeFilter rule : ini.getVeAnalyzeFilters()) {
                if (!rule.isStandard()) {
                    // A multi-bank INI can repeat the same filter definition for each table.
                    String key = rule.getName() + "," + rule.getOutputChannel() + "," + rule.getOperator() + ","
                        + rule.getDefaultValue();
                    counts.putIfAbsent(key, new FilterCounts(rule));
                }
            }
            replay(log, session, readers, counts);
            writeFilters(output, counts);
            result = session.finish();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        if (result.ignoredFrames > 0) {
            System.err.println("Ignored duplicate or out-of-order timestamps " + result.ignoredFrames);
        }
        try (BufferedWriter cells = Files.newBufferedWriter(output.resolve("cells.csv"));
             BufferedWriter rejects = Files.newBufferedWriter(output.resolve("rejections.csv"))) {
            cells.write("table,row,column,x,y,oldVe,newVe,status,hits,seconds,weight,spread,wantedPercent,offeredPercent\n");
            rejects.write("table,reason,seconds\n");
            for (AutotuneSession.Table table : result.tables) {
                report(table, cells, rejects);
            }
        }
    }

    /** Evaluate every default filter independently, even when an earlier gate rejects the row. */
    private static final class FilterCounts {
        final VeAnalyzeFilter filter;
        int passed;
        int missing;
        int rejected;

        FilterCounts(VeAnalyzeFilter filter) {
            this.filter = filter;
        }

        void observe(Map<String, Double> values) {
            double value = AutotuneFrame.value(values, filter.getOutputChannel());
            if (!Double.isFinite(value)) {
                missing++;
            } else if (AutotuneSession.passes(filter, value, filter.getDefaultValue())) {
                passed++;
            } else {
                rejected++;
            }
        }
    }

    private static void writeFilters(Path output, Map<String, FilterCounts> counts) throws IOException {
        try (BufferedWriter out = Files.newBufferedWriter(output.resolve("filters.csv"))) {
            out.write("filter,channel,rejectWhen,threshold,passed,rejected,missing\n");
            for (Map.Entry<String, FilterCounts> entry : counts.entrySet()) {
                FilterCounts count = entry.getValue();
                out.write(entry.getKey() + "," + count.passed + "," + count.rejected + "," + count.missing + "\n");
            }
        }
    }

    private static void replay(CsvLogReader log, AutotuneSession session, Map<String, IntFunction<Double>> readers,
                               Map<String, FilterCounts> counts) {
        Set<String> missing = new LinkedHashSet<>(session.channels());
        Map<String, Double> values = new HashMap<>();
        for (int i = 0; i < log.sampleCount(); i++) {
            values.clear();
            for (Map.Entry<String, IntFunction<Double>> reader : readers.entrySet()) {
                Double value = reader.getValue().apply(i);
                if (value != null && Double.isFinite(value)) {
                    values.put(reader.getKey(), value);
                    missing.remove(reader.getKey());
                }
            }
            for (FilterCounts count : counts.values()) {
                count.observe(values);
            }
            session.add(log.value(i, 0), values, true);
        }
        if (!missing.isEmpty()) {
            System.err.println("Channels without readings " + missing);
        }
    }

    /** Prefer a logged channel name to its display label. Evaluate derived channels from this row only. */
    private static Map<String, IntFunction<Double>> bindChannels(IniFileModel ini, ConfigurationImage image,
                                                                 CsvLogReader log, Set<String> names,
                                                                 Map<String, String> labels) {
        Map<String, Integer> columns = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 1; i < log.fieldCount(); i++) {
            columns.putIfAbsent(log.name(i), i);
        }
        Map<String, Integer> aliases = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        ini.getDatalogEntries().forEach(entry -> {
            Integer column = columns.get(entry.getLabel());
            if (column != null) {
                aliases.put(entry.getChannel(), column);
            }
        });
        labels.forEach((channel, label) -> {
            if (MapChannels.declared(ini, channel) == null) {
                throw new IllegalArgumentException("Unknown INI output channel " + channel);
            }
            Integer index = columns.get(label);
            if (index == null) {
                throw new IllegalArgumentException("Missing log label " + label);
            }
            aliases.put(channel, index);
        });
        aliases.forEach(columns::putIfAbsent);
        Map<String, IntFunction<Double>> readers = new LinkedHashMap<>();
        for (String name : names) {
            Integer column = columns.get(name);
            if (column != null) {
                readers.put(name, sample -> log.value(sample, column));
                continue;
            }
            String expression = name.startsWith("{") ? name : ini.getExpressionOutputChannel(name);
            if (expression != null) {
                readers.put(name, sample -> {
                    Map<String, Double> context = ExpressionEvaluator.resolveLiveVariables(expression, ini, image,
                        key -> columns.containsKey(key) ? log.value(sample, columns.get(key)) : null);
                    return ExpressionEvaluator.tryEvaluateWithContext(expression, context);
                });
            }
        }
        return readers;
    }

    private static void report(AutotuneSession.Table table, Writer cells, Writer rejects) throws IOException {
        if (table.stopMessage != null) {
            System.err.println(table.name + " " + table.stopMessage);
        }
        for (Map.Entry<RejectReason, Double> entry : table.rejectedSeconds.entrySet()) {
            rejects.write(table.name + "," + entry.getKey().name() + "," + entry.getValue() + "\n");
        }
        int changed = 0;
        for (AutotuneSession.Cell cell : table.cells) {
            CellProposal proposal = cell.proposal;
            if (proposal.oldVe != proposal.newVe) {
                changed++;
            }
            cells.write(table.name + "," + cell.row + "," + cell.column + "," + cell.x + "," + cell.y
                + "," + proposal.oldVe + "," + proposal.newVe + "," + proposal.status.name() + "," + cell.hits
                + "," + proposal.seconds + "," + proposal.weight + "," + proposal.spread + "," + proposal.wantedPercent
                + "," + proposal.offeredPercent + "\n");
        }
        System.out.println(table.name + " proposed changes in " + changed + " cells");
    }
}
