package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.VeAnalyzeFilter;
import com.opensr5.ini.VeAnalyzeMap;
import com.rusefi.logview.CsvLogReader;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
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
        String unsupported = Autotune.unsupportedFirmware(ini);
        if (unsupported != null) {
            throw new IllegalArgumentException(unsupported);
        }
        List<Autotune> tables = new ArrayList<>();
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
        AutotuneEngine engine = new AutotuneEngine(ini, tables);
        Set<String> names = new LinkedHashSet<>();
        engine.channels(names);
        List<VeAnalyzeFilter> filters = new ArrayList<>();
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

        Map<String, IntFunction<Double>> readers = bindChannels(ini, image, log, names, labels);
        Files.createDirectory(output);
        try (BufferedWriter trace = Files.newBufferedWriter(output.resolve("samples.csv"))) {
            trace.write("time,seconds,table,alignedLambda,verdict,reversion\n");
            engine.setListener(point -> {
                try {
                    for (int i = 0; i < tables.size(); i++) {
                        RejectReason reason = point.verdict[i];
                        trace.write(point.time + "," + point.seconds + "," + tables.get(i).ve.field.getName()
                            + "," + point.lambda[i] + "," + (reason == null ? "PASSED" : reason.name())
                            + "," + point.reversion[i] + "\n");
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
            replay(log, engine, names, filters, readers);
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        try (BufferedWriter cells = Files.newBufferedWriter(output.resolve("cells.csv"));
             BufferedWriter rejects = Files.newBufferedWriter(output.resolve("rejections.csv"))) {
            cells.write("table,row,column,x,y,oldVe,newVe,status,hits,seconds,weight,spread,wantedPercent,offeredPercent\n");
            rejects.write("table,reason,seconds\n");
            for (Autotune table : tables) {
                report(table, cells, rejects);
            }
        }
    }

    private static void replay(CsvLogReader log, AutotuneEngine engine, Set<String> names,
                               List<VeAnalyzeFilter> filters, Map<String, IntFunction<Double>> readers) {
        Set<String> missing = new LinkedHashSet<>(names);
        for (int i = 0; i < log.sampleCount(); i++) {
            Map<String, Double> values = new HashMap<>();
            for (Map.Entry<String, IntFunction<Double>> reader : readers.entrySet()) {
                Double value = reader.getValue().apply(i);
                if (value != null && Double.isFinite(value)) {
                    values.put(reader.getKey(), value);
                    missing.remove(reader.getKey());
                }
            }
            boolean pass = true;
            for (VeAnalyzeFilter filter : filters) {
                double value = AutotuneFrame.value(values, filter.getOutputChannel());
                pass &= Autotune.passes(filter, value, filter.getDefaultValue());
            }
            engine.add(new AutotuneFrame(log.value(i, 0), values, true, pass));
        }
        engine.finish();
        if (!missing.isEmpty()) {
            System.err.println("Channels without readings " + missing);
        }
        if (engine.ignoredFrames > 0) {
            System.err.println("Ignored duplicate or out-of-order timestamps " + engine.ignoredFrames);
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

    private static void report(Autotune table, Writer cells, Writer rejects) throws IOException {
        String name = table.ve.field.getName();
        if (table.stopMessage() != null) {
            System.err.println(name + " " + table.stopMessage());
        }
        for (RejectReason reason : RejectReason.values()) {
            double seconds = table.rejectSeconds[reason.ordinal()];
            if (seconds > 0) {
                rejects.write(name + "," + reason.name() + "," + seconds + "\n");
            }
        }
        int changed = 0;
        for (int row = 0; row < table.ve.y.length; row++) {
            for (int col = 0; col < table.ve.x.length; col++) {
                CellProposal cell = table.proposal(row, col);
                if (cell.oldVe != cell.newVe) {
                    changed++;
                }
                cells.write(name + "," + row + "," + col + "," + table.ve.x[col] + "," + table.ve.y[row]
                    + "," + cell.oldVe + "," + cell.newVe + "," + cell.status.name() + "," + table.hits(row, col)
                    + "," + cell.seconds + "," + cell.weight + "," + cell.spread + "," + cell.wantedPercent
                    + "," + cell.offeredPercent + "\n");
            }
        }
        System.out.println(name + " proposed changes in " + changed + " cells");
    }
}
