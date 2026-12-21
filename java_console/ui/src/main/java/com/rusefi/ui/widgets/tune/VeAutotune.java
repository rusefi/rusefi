package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.TableModel;
import com.opensr5.ini.VeAnalyzeFilter;
import com.opensr5.ini.VeAnalyzeMap;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.IniField;

import com.rusefi.config.Field;
import com.rusefi.config.FieldType;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;

/**
 * Estimates VE corrections for one active INI map. Each accepted sample compares the
 * measured mixture with the interpolated target and accounts for EGO correction.
 * The nearest VE cell accumulates samples until it can offer a bounded correction.
 * Only {@link #apply(ConfigurationImage)} changes the supplied tune image.
 */
final class VeAutotune {
    static final int MIN_SAMPLES = 10;
    final VeAnalyzeMap map;
    final Grid ve;
    private final Grid target;
    private final double min;
    private final double max;
    final int[][] hits;
    private final double[][] sums;
    boolean ready;
    double measured;
    double desired;
    double ego;

    VeAutotune(IniFileModel ini, ConfigurationImage image, VeAnalyzeMap map) {
        this.map = map;
        ve = new Grid(ini, image, map.getTableName());
        target = new Grid(ini, image, map.getLambdaTargetTableName());
        if (ve.field.getScaleExpression() != null) {
            throw new IllegalArgumentException("Variable VE scale is unsupported");
        }
        min = number(ve.field.getMin(), ini, image);
        max = number(ve.field.getMax(), ini, image);
        hits = new int[ve.y.length][ve.x.length];
        sums = new double[ve.y.length][ve.x.length];
    }

    void channels(Set<String> names) {
        names.addAll(Arrays.asList(ve.xChannel, ve.yChannel, target.xChannel, target.yChannel,
            map.getLambdaChannel(), map.getEgoCorrectionChannel()));
    }

    boolean sample(Map<String, Double> frame, boolean collect) {
        measured = frame.getOrDefault(map.getLambdaChannel(), Double.NaN);
        ego = frame.getOrDefault(map.getEgoCorrectionChannel(), Double.NaN);
        double tx = frame.getOrDefault(target.xChannel, Double.NaN);
        double ty = frame.getOrDefault(target.yChannel, Double.NaN);
        desired = Double.isFinite(tx) && Double.isFinite(ty)
            ? TableRebin.lookup(target.x, target.y, target.values, tx, ty) : Double.NaN;
        Double x = LiveOperatingPoint.axisPosition(ve.x, ve.x.length, frame.getOrDefault(ve.xChannel, Double.NaN));
        Double y = LiveOperatingPoint.axisPosition(ve.y, ve.y.length, frame.getOrDefault(ve.yChannel, Double.NaN));
        // EGO is a percentage of base fuel, with 100 meaning no correction.
        double factor = measured / desired * ego / 100;
        if (x == null || y == null || !(desired > 0 && measured > 0 && ego > 0 && factor >= 0.5 && factor <= 1.5)) {
            return false;
        }
        if (collect) {
            int row = (int) Math.round(y);
            int col = (int) Math.round(x);
            sums[row][col] += factor;
            hits[row][col]++;
            ready |= hits[row][col] >= MIN_SAMPLES;
        }
        return true;
    }

    double proposal(int row, int col) {
        double original = ve.values[row][col];
        if (hits[row][col] < MIN_SAMPLES || original <= 0) {
            return original;
        }
        double mean = sums[row][col] / hits[row][col];
        double value = original * Math.max(0.95, Math.min(1.05, mean));
        double step = ve.field.getMultiplier();
        if (ve.field.getType() != FieldType.FLOAT) {
            value = Math.round(value / step) * step;
        }
        return value >= min && value <= max ? value : original;
    }

    void apply(ConfigurationImage image) {
        ArrayIniField field = ve.field;
        for (int row = 0; row < hits.length; row++) {
            for (int col = 0; col < hits[row].length; col++) {
                double value = proposal(row, col);
                if (value != ve.values[row][col] && Double.isFinite(value)) {
                    ConfigurationImage.setScalarValue(image.getByteBuffer(field.getOffset(row, col),
                        field.getType().getStorageSize()), field.getType(), Double.toString(value),
                        Field.NO_BIT_OFFSET, field.getMultiplier(), 0);
                }
            }
        }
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
        final Double[] x;
        final Double[] y;
        final Double[][] values;
        final ArrayIniField field;

        Grid(IniFileModel ini, ConfigurationImage image, String name) {
            TableModel table = ini.getTable(name);
            if (table == null || table.getXBinsChannel() == null || table.getYBinsChannel() == null) {
                throw new IllegalArgumentException("Missing table or axes for " + name);
            }
            title = table.getTitle();
            xChannel = table.getXBinsChannel();
            yChannel = table.getYBinsChannel();
            x = axis(ini, image, table.getXBinsConstant(), xChannel);
            y = axis(ini, image, table.getYBinsConstant(), yChannel);
            field = field(ini, image, table.getZBinsConstant());
            values = read(ini, image, field, null);
            if (values.length != y.length || values[0].length != x.length) {
                throw new IllegalArgumentException("Table dimensions differ from axes for " + name);
            }
        }

        private static ArrayIniField field(IniFileModel ini, ConfigurationImage image, String name) {
            IniField field = ini.findIniField(name).orElse(null);
            if (!(field instanceof ArrayIniField) || !ExpressionEvaluator.containsMainPageField(image, field)) {
                throw new IllegalArgumentException("Missing main page array " + name);
            }
            return (ArrayIniField) field;
        }

        private static Double[] axis(IniFileModel ini, ConfigurationImage image, String name, String channel) {
            Double[][] data = read(ini, image, field(ini, image, name), channel);
            Double[] bins = data.length == 1 ? data[0] : Arrays.stream(data).map(row -> row[0]).toArray(Double[]::new);
            if (bins.length < 2 || TableRebin.axisError(bins, -Double.MAX_VALUE, Double.MAX_VALUE) != null) {
                throw new IllegalArgumentException("Invalid breakpoints for " + name);
            }
            return bins;
        }

        private static Double[][] read(IniFileModel ini, ConfigurationImage image, ArrayIniField field, String axisChannel) {
            Double[][] data = ConfigurationImageGetterSetter.getArrayValues(field, image);
            if (field.getTranslate() != 0 || field.getTranslateExpression() != null || !(field.getMultiplier() > 0)) {
                throw new IllegalArgumentException("Unsupported scaling for " + field.getName());
            }
            // Lima's raw load channels stay in kPa even when the UI displays psi. Keep the
            // default kPa bins for them; newer *YAxisDisplay channels follow the display scale.
            boolean rawLoad = "veTableYAxis".equalsIgnoreCase(axisChannel) || "afrTableYAxis".equalsIgnoreCase(axisChannel);
            if (field.getScaleExpression() != null && !rawLoad) {
                double ratio = number(field.getScaleExpression(), ini, image) / field.getMultiplier();
                for (Double[] row : data) {
                    Arrays.setAll(row, i -> row[i] * ratio);
                }
            }
            return data;
        }
    }
}
