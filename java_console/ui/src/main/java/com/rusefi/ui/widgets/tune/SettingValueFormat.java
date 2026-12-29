package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.DialogModel;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.ScalarIniField;
import com.rusefi.config.FieldType;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The display radix belongs to a dialog row. Tune I/O always uses the original value. */
final class SettingValueFormat {
    private static final SettingValueFormat PLAIN = new SettingValueFormat(0, false);
    private static final Pattern HEX = Pattern.compile("(?:0[xX])?([0-9a-fA-F]+)");
    private final int bytes;
    private final boolean signed;

    private SettingValueFormat(int bytes, boolean signed) {
        this.signed = signed;
        this.bytes = bytes;
    }

    static SettingValueFormat forField(DialogModel.Field field, IniField iniField) {
        if (field.isDisplayInHex() && iniField instanceof ScalarIniField) {
            ScalarIniField scalar = (ScalarIniField) iniField;
            FieldType type = scalar.getType();
            if (type.isInteger() && scalar.getMultiplier() == 1
                && scalar.getSerializationOffset() == 0 && scalar.getScaleExpression() == null
                && scalar.getTranslateExpression() == null) {
                return new SettingValueFormat(scalar.getSize(), type != FieldType.UINT8 && type != FieldType.UINT16);
            }
        }
        return PLAIN;
    }

    int columns() {
        return bytes == 0 ? 0 : 2 + bytes * 2;
    }

    private long mask() {
        return (1L << (bytes * Byte.SIZE)) - 1;
    }

    String display(String stored) {
        if (bytes == 0 || stored.isEmpty()) {
            return stored;
        }
        // Signed values display their two's-complement bits at the field's storage width.
        long bits = (long) Double.parseDouble(stored) & mask();
        return "0x" + Long.toHexString(bits).toUpperCase(Locale.ROOT);
    }

    String parse(String text) {
        if (bytes == 0) {
            return text;
        }
        Matcher hex = HEX.matcher(text.trim());
        if (!hex.matches()) {
            throw new NumberFormatException(text);
        }
        long value = Long.parseLong(hex.group(1), 16);
        // The scalar writer narrows to the field width, so check before writing.
        if (value > mask()) {
            throw new NumberFormatException(text);
        }
        // The editor checks the parsed number against the signed value read back from the tune.
        if (signed && value > mask() / 2) {
            value -= mask() + 1;
        }
        return Long.toString(value);
    }
}
