package com.rusefi.ui.logview;

import com.opensr5.ini.DatalogEntry;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileModel;
import com.rusefi.logview.CsvLogReader;

import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.IntPredicate;
import java.util.function.IntToDoubleFunction;

/** Resolves validity from recorded columns, including INI log labels and derived output channels. */
final class LogValidity {
    private final IntPredicate[] invalid;

    LogValidity(CsvLogReader log, IniFileModel ini) {
        invalid = new IntPredicate[log.fieldCount()];
        Map<String, Integer> fields = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        String[] channels = new String[log.fieldCount()];
        for (int field = 0; field < channels.length; field++) {
            channels[field] = log.name(field);
            fields.putIfAbsent(channels[field], field);
        }
        Map<String, Integer> labels = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        labels.putAll(fields);
        Map<String, String> expressions = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (ini != null) {
            for (DatalogEntry entry : ini.getDatalogEntries()) {
                Integer field = labels.get(entry.getLabel());
                if (field != null) {
                    channels[field] = entry.getChannel();
                    fields.putIfAbsent(entry.getChannel(), field);
                }
            }
            expressions.putAll(ini.getExpressionOutputChannels());
        }
        for (int field = 0; field < channels.length; field++) {
            // Preserve literal <column>Valid matching even when the INI labels the value differently.
            Integer direct = fields.get(log.name(field) + "Valid");
            if (direct == null) {
                direct = fields.get(channels[field] + "Valid");
            }
            if (direct != null) {
                int column = direct;
                invalid[field] = sample -> log.value(sample, column) == 0;
            } else {
                IntToDoubleFunction value = reader(channels[field] + "Valid", log, fields, expressions,
                        new TreeSet<>(String.CASE_INSENSITIVE_ORDER));
                if (value != null) {
                    // Logs are immutable. Evaluate derived flags only once per visited sample, not per repaint.
                    BitSet evaluated = new BitSet();
                    BitSet zeros = new BitSet();
                    invalid[field] = sample -> {
                        if (!evaluated.get(sample)) {
                            zeros.set(sample, value.applyAsDouble(sample) == 0);
                            evaluated.set(sample);
                        }
                        return zeros.get(sample);
                    };
                }
            }
        }
    }

    boolean isInvalid(int sample, int field) {
        return invalid[field] != null && invalid[field].test(sample);
    }

    private static IntToDoubleFunction reader(String channel, CsvLogReader log, Map<String, Integer> fields,
                                              Map<String, String> expressions, Set<String> resolving) {
        Integer field = fields.get(channel);
        if (field != null) {
            return sample -> log.value(sample, field);
        }
        String expression = expressions.get(channel);
        if (expression == null || !resolving.add(channel)) {
            return null;
        }
        Map<String, IntToDoubleFunction> dependencies = new HashMap<>();
        try {
            for (String name : ExpressionEvaluator.extractVariables(expression)) {
                IntToDoubleFunction dependency = reader(name, log, fields, expressions, resolving);
                if (dependency == null) {
                    return null; // No live ECU values or tune/PC defaults may fill holes in recorded data.
                }
                dependencies.put(name, dependency);
            }
        } finally {
            resolving.remove(channel);
        }
        return sample -> {
            Map<String, Double> values = new HashMap<>();
            for (Map.Entry<String, IntToDoubleFunction> dependency : dependencies.entrySet()) {
                double value = dependency.getValue().applyAsDouble(sample);
                if (!Double.isFinite(value)) {
                    return Double.NaN;
                }
                values.put(dependency.getKey(), value);
            }
            Double value = ExpressionEvaluator.tryEvaluateWithContext(expression, values);
            return value == null ? Double.NaN : value;
        };
    }
}
