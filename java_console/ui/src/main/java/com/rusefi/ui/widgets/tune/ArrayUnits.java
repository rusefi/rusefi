package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.PcVariableArrayIniField;
import com.rusefi.config.Field;
import org.jetbrains.annotations.Nullable;

/**
 * An array's stored numbers in the units the tune selects: {@code (raw + translate) * scale}.
 * {@link ArrayIniField#getMultiplier()} only knows the first branch of a conditional scale such as
 * {@code { useLambdaOnInterface ? 1/147 : 1/10 }}, so it must not be used to show or store values.
 */
final class ArrayUnits {
    final ArrayIniField field;
    private final double scale;
    private final double translate;

    /** @param settings the main settings page, wherever the array itself is stored */
    ArrayUnits(ArrayIniField field, IniFileModel ini, @Nullable ConfigurationImage settings) {
        this.field = field;
        double resolved = resolveNumber(field.getScaleExpression(), ini, settings, field.getMultiplier());
        scale = resolved == 0 ? field.getMultiplier() : resolved;
        translate = resolveNumber(field.getTranslateExpression(), ini, settings, field.getTranslate());
    }

    /** An INI number or expression; {@code fallback} when it is missing or cannot be evaluated. */
    static double resolveNumber(@Nullable String raw, IniFileModel ini, @Nullable ConfigurationImage settings,
                                double fallback) {
        if (raw == null) {
            return fallback;
        }
        Double value = ExpressionEvaluator.evaluateNumericExpression(raw, ini, settings);
        if (value == null) {
            value = ExpressionEvaluator.tryEvaluate(raw);
        }
        return value != null && Double.isFinite(value) ? value : fallback;
    }

    double fromRaw(double raw) {
        return (raw + translate) * scale;
    }

    double readCell(ConfigurationImage image, int row, int column) {
        return fromRaw(field.getType().readRawValue(
            image.getByteBuffer(field.getOffset(row, column), field.getType().getStorageSize())));
    }

    Double[][] read(ConfigurationImage image) {
        if (field instanceof PcVariableArrayIniField) {
            // part of the INI, already in display units
            return ((PcVariableArrayIniField) field).getValues();
        }
        Double[][] values = new Double[field.getRows()][field.getCols()];
        for (int row = 0; row < values.length; row++) {
            for (int column = 0; column < values[row].length; column++) {
                values[row][column] = readCell(image, row, column);
            }
        }
        return values;
    }

    void writeCell(ConfigurationImage image, int row, int column, double value) {
        // setScalarValue takes the offset in display units, after scaling
        ConfigurationImage.setScalarValue(
            image.getByteBuffer(field.getOffset(row, column), field.getType().getStorageSize()),
            field.getType(), Double.toString(value), Field.NO_BIT_OFFSET, scale, translate * scale);
    }

    /** Stores the values in row-major order; the rows of {@code values} need not match the field's. */
    void write(ConfigurationImage image, Double[] values) {
        if (field instanceof PcVariableArrayIniField) {
            return;
        }
        for (int i = 0; i < values.length; i++) {
            writeCell(image, i / field.getCols(), i % field.getCols(), values[i]);
        }
    }

    void write(ConfigurationImage image, Double[][] values) {
        if (field instanceof PcVariableArrayIniField) {
            return;
        }
        for (int row = 0; row < values.length; row++) {
            for (int column = 0; column < values[row].length; column++) {
                writeCell(image, row, column, values[row][column]);
            }
        }
    }

    /** The lowest or highest value a cell may take: its INI limit within its storage. */
    double limit(IniFileModel ini, @Nullable ConfigurationImage settings, boolean upper) {
        return upper
            ? Math.min(resolveNumber(field.getMax(), ini, settings, Double.POSITIVE_INFINITY), storageLimit(true))
            : Math.max(resolveNumber(field.getMin(), ini, settings, Double.NEGATIVE_INFINITY), storageLimit(false));
    }

    /** The lowest or highest value the field's integer storage holds; floats have none. */
    private double storageLimit(boolean upper) {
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
                return upper ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
        }
        double a = fromRaw(low);
        double b = fromRaw(high);
        return upper ? Math.max(a, b) : Math.min(a, b);
    }
}
