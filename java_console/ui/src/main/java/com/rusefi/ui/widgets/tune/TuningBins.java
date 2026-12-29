package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.PcVariableArrayIniField;
import com.rusefi.config.Field;

import java.util.Arrays;
import java.util.Locale;

/** Display units for one curve or table array. The unit selectors can live on a different page from the data. */
final class TuningBins {
    final ArrayIniField field;
    final double min;
    final double max;
    final int digits;
    private final double scale;
    private final double translate;
    private final boolean convertLiveValue;

    TuningBins(IniField bins, IniFileModel ini, ConfigurationImage config) {
        this(bins, ini, config, null);
    }

    TuningBins(IniField bins, IniFileModel ini, ConfigurationImage config, String channel) {
        field = bins instanceof ArrayIniField ? (ArrayIniField) bins : null;
        scale = field == null ? 1 : resolve(field.getScaleExpression(), ini, config, field.getMultiplier());
        translate = field == null ? 0 : resolve(field.getTranslateExpression(), ini, config, field.getTranslate());
        min = field == null ? Double.NEGATIVE_INFINITY : resolve(field.getMin(), ini, config, Double.NEGATIVE_INFINITY);
        max = field == null ? Double.POSITIVE_INFINITY : resolve(field.getMax(), ini, config, Double.POSITIVE_INFINITY);
        digits = digits(bins.getDigits(), ini, config);
        // Plain ECU channels report base units. Expression channels already follow the selector.
        convertLiveValue = channel != null && field != null && field.getMultiplier() != 0
            && (scale != field.getMultiplier() || translate != field.getTranslate())
            && ini.getExpressionOutputChannel(channel) == null && ini.getAllOutputChannels().containsKey(channel);
    }

    static int digits(String spec, IniFileModel ini, ConfigurationImage config) {
        return spec != null && spec.trim().startsWith("{")
            ? Math.max(0, Math.min(9, (int) resolve(spec, ini, config, 3))) : IniField.parseDigits(spec);
    }

    static double resolve(String raw, IniFileModel ini, ConfigurationImage image, double fallback) {
        if (raw == null) {
            return fallback;
        }
        Double value = ExpressionEvaluator.evaluateNumericExpression(raw, ini, image);
        if (value == null) {
            value = ExpressionEvaluator.tryEvaluate(raw);
        }
        return value != null && Double.isFinite(value) ? value : fallback;
    }

    private double display(double raw) {
        return (raw + translate) * scale;
    }

    static boolean fitsIn(IniField field, ConfigurationImage image) {
        return field instanceof PcVariableArrayIniField
            || field.getOffset() >= 0 && field.getOffset() <= image.getSize() - field.getSize();
    }

    double readCell(ConfigurationImage image, int row, int col) {
        return display(field.getType().readRawValue(image.getByteBuffer(field.getOffset(row, col),
            field.getType().getStorageSize())));
    }

    Double[][] readTable(ConfigurationImage image) {
        if (field instanceof PcVariableArrayIniField) {
            return ((PcVariableArrayIniField) field).getValues(); // defaults are already in display units
        }
        Double[][] values = new Double[field.getRows()][field.getCols()];
        for (int row = 0; row < values.length; row++) {
            for (int col = 0; col < values[row].length; col++) {
                values[row][col] = image == null ? 0.0 : readCell(image, row, col);
            }
        }
        return values;
    }

    Double[] read(ConfigurationImage image) {
        if (field == null) {
            return new Double[0];
        }
        return Arrays.stream(readTable(image)).flatMap(Arrays::stream).toArray(Double[]::new);
    }

    void writeCell(ConfigurationImage image, int row, int col, double value) {
        if (field instanceof PcVariableArrayIniField || scale == 0 || !Double.isFinite(value)) {
            return;
        }
        // setScalarValue takes an offset in display units, after scaling.
        ConfigurationImage.setScalarValue(image.getByteBuffer(field.getOffset(row, col), field.getType().getStorageSize()),
            field.getType(), Double.toString(value), Field.NO_BIT_OFFSET, scale, translate * scale);
    }

    /** The value as displayed, with more decimals only when an integer cell would otherwise store another value. */
    String copyText(double value) {
        String text = String.format(Locale.ROOT, "%." + digits + "f", value);
        if (scale == 0 || !Double.isFinite(value) || !field.getType().isInteger()) {
            return text;
        }
        for (int decimals = digits + 1; decimals <= 9 && stored(Double.parseDouble(text)) != stored(value); decimals++) {
            text = String.format(Locale.ROOT, "%." + decimals + "f", value);
        }
        return text;
    }

    private long stored(double value) {
        return Math.round((value - translate * scale) / scale);
    }

    void write(ConfigurationImage image, Double[] values) {
        if (field == null || field instanceof PcVariableArrayIniField) {
            return;
        }
        for (int i = 0; i < values.length; i++) {
            int row = i / field.getCols();
            int col = i % field.getCols();
            if (Double.compare(values[i], readCell(image, row, col)) != 0) {
                writeCell(image, row, col, values[i]);
            }
        }
    }

    void writeTable(ConfigurationImage image, Double[][] values) {
        if (field instanceof PcVariableArrayIniField) {
            return;
        }
        double low = limit(false);
        double high = limit(true);
        for (int row = 0; row < values.length; row++) {
            for (int col = 0; col < values[row].length; col++) {
                double value = values[row][col];
                // Switching units can put a stored target outside the new range. Only clamp edited cells.
                if (Double.compare(value, readCell(image, row, col)) != 0) {
                    writeCell(image, row, col, Math.max(low, Math.min(high, value)));
                }
            }
        }
    }

    /** [tag:table_cell_range] The INI limit within the field's storage range, both in display units. */
    double limit(boolean upper) {
        double low;
        double high;
        switch (field.getType()) {
            case INT8:
                low = Byte.MIN_VALUE;
                high = Byte.MAX_VALUE;
                break;
            case UINT8:
                low = 0;
                high = 0xFF;
                break;
            case INT16:
                low = Short.MIN_VALUE;
                high = Short.MAX_VALUE;
                break;
            case UINT16:
                low = 0;
                high = 0xFFFF;
                break;
            case INT:
                low = Integer.MIN_VALUE;
                high = Integer.MAX_VALUE;
                break;
            default:
                return upper ? max : min;
        }
        double a = display(low);
        double b = display(high);
        return upper ? Math.min(max, Math.max(a, b)) : Math.max(min, Math.min(a, b));
    }

    double liveValue(double value) {
        return convertLiveValue ? display(value / field.getMultiplier() - field.getTranslate()) : value;
    }
}
