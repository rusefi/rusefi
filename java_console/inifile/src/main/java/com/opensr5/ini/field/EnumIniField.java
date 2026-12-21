package com.opensr5.ini.field;

import com.rusefi.ini.reader.EnumIniReaderHelper;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.config.FieldType;

import javax.management.ObjectName;
import java.util.*;
import java.util.regex.Pattern;

public class EnumIniField extends IniField {
    private static final String UNKNOWN_ORDINAL_PREFIX = "__rusefi_unknown_enum_ordinal_";
    private static final String UNKNOWN_ORDINAL_SUFFIX = "__";
    private final FieldType type;
    private final EnumKeyValueMap enums;
    private final int bitPosition;
    // weird format where 'one bit' width means 0 and "two bits" means "1"
    private final int bitSize0;
    private final boolean pinEnum;
    private final boolean alphabeticalOrder;

    public EnumIniField(String name, int offset, FieldType type, EnumKeyValueMap enums, int bitPosition, int bitSize0) {
        this(name, offset, type, enums, bitPosition, bitSize0, false);
    }

    public EnumIniField(String name, int offset, FieldType type, EnumKeyValueMap enums, int bitPosition, int bitSize0,
                        boolean pinEnum) {
        this(name, offset, type, enums, bitPosition, bitSize0, pinEnum, false);
    }

    public EnumIniField(String name, int offset, FieldType type, EnumKeyValueMap enums, int bitPosition, int bitSize0,
                        boolean pinEnum, boolean alphabeticalOrder) {
        super(name, offset);
        this.type = type;
        this.enums = enums;
        this.bitPosition = bitPosition;
        this.bitSize0 = bitSize0;
        this.pinEnum = pinEnum;
        this.alphabeticalOrder = alphabeticalOrder;
    }

    @Override
    public <T> T accept(IniFieldVisitor<T> visitor) {
        return visitor.visit(this);
    }

    @Override
    public int getSize() {
        return type.getStorageSize();
    }

    public int getBitPosition() {
        return bitPosition;
    }

    public int getBitSize0() {
        return bitSize0;
    }

    public boolean isSingleBitFlag() {
        return type.isInteger() && bitSize0 == 0
            && bitPosition >= 0 && bitPosition < getSize() * Byte.SIZE
            && (enums.size() == 0 || enums.isBitField());
    }

    public EnumKeyValueMap getEnums() {
        return enums;
    }

    /** Display ordering is independent of the firmware ordinals used to read and write tunes. */
    public List<String> getDisplayValues() {
        List<String> values = new ArrayList<>(enums.values());
        if (alphabeticalOrder) {
            values.sort(String.CASE_INSENSITIVE_ORDER);
        }
        return values;
    }

    public FieldType getType() {
        return type;
    }

    public boolean isPinEnum() {
        return pinEnum;
    }

    public static String unknownOrdinalValue(int ordinal) {
        return UNKNOWN_ORDINAL_PREFIX + ordinal + UNKNOWN_ORDINAL_SUFFIX;
    }

    public static boolean isUnknownOrdinalValue(String value) {
        return value.startsWith(UNKNOWN_ORDINAL_PREFIX) && value.endsWith(UNKNOWN_ORDINAL_SUFFIX);
    }

    public static int parseUnknownOrdinal(String value) {
        if (!isUnknownOrdinalValue(value)) {
            throw new IllegalArgumentException("Not an unknown enum ordinal: " + value);
        }
        try {
            return Integer.parseInt(value.substring(UNKNOWN_ORDINAL_PREFIX.length(),
                value.length() - UNKNOWN_ORDINAL_SUFFIX.length()));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Malformed unknown enum ordinal: " + value, e);
        }
    }

    public static boolean isQuoted(String q) {
        final int len = q.length();
        return (len >= 2 && q.charAt(0) == '"' && q.charAt(len - 1) == '"');
    }


    @Override
    public String toString() {
        return "EnumIniField{" +
            "name=" + getName() +
            ", offset=" + getOffset() +
            ", type=" + type +
            ", enums=" + enums +
            ", bitPosition=" + bitPosition +
            ", bitSize=" + bitSize0 +
            '}';
    }

    public static int setBitRange(int value, int ordinal, int bitPosition, int bitSize) {
        if (ordinal >= (1 << bitSize))
            throw new IllegalArgumentException("Ordinal overflow " + ordinal + " does not fit in " + bitSize + " bit(s)");
        int num = ((1 << bitSize) - 1) << bitPosition;
        int clearBitRange = value & ~num;
        return (clearBitRange + (ordinal << bitPosition));
    }

    public static class EnumKeyValueMap {

        private final Map<Integer, String> keyValues;

        public EnumKeyValueMap(Map<Integer, String> keyValues) {
            this.keyValues = keyValues;
        }

        public boolean isBitField() {
            return (keyValues.size() == 2)
                && (keyValues.keySet().stream().allMatch(ordinal -> (0 <= ordinal) && (ordinal <= 1)));
        }

        public static EnumKeyValueMap valueOf(String rawText, Map<String, List<String>> defines) {
            Map<Integer, String> keyValues = new TreeMap<>();

            boolean isKeyValueSyntax = EnumIniReaderHelper.isKeyValueSyntax(rawText);
            int offset = 5;
            String[] tokens = IniFileReaderUtil.splitTokens(rawText);

            if (isKeyValueSyntax) {
                for (int i = 0; i < tokens.length - offset; i += 2) {
                    keyValues.put(Integer.valueOf(tokens[i + offset]), tokens[i + offset + 1]);
                }


            } else {
                String firstValue = tokens[offset];
                String trimmed = firstValue.trim();
                if (trimmed.startsWith("$")) {
                    String key = trimmed.substring(1);
                    List<String> elements = defines.get(key);
                    Objects.requireNonNull(elements, "Elements for " + key);
                    if (isKeyValuePairs(elements)) {
                        for (int i = 0; i < elements.size(); i += 2) {
                            keyValues.put(Integer.valueOf(elements.get(i)), elements.get(i + 1));
                        }
                    } else {
                        for (int i = 0; i < elements.size(); i++) {
                            keyValues.put(i, elements.get(i));
                        }
                    }
                } else {
                    for (int i = 0; i < tokens.length - offset; i++) {
                        keyValues.put(i, tokens[i + offset]);
                    }
                }
            }


            return new EnumKeyValueMap(keyValues);
        }

        private static final Pattern INTEGER_KEY = Pattern.compile("\\d+");

        /**
         * A '#define name=0="NONE",10="Pin 10"' key-value define tokenizes into alternating
         * ordinal/label elements while the positional form is labels only, see PinoutLogic.enumToOptionsList()
         */
        private static boolean isKeyValuePairs(List<String> elements) {
            if (elements.isEmpty() || elements.size() % 2 != 0)
                return false;
            for (int i = 0; i < elements.size(); i += 2) {
                if (!INTEGER_KEY.matcher(elements.get(i)).matches())
                    return false;
            }
            return true;
        }

        public Collection<String> values() {
            return keyValues.values();
        }

        public int size() {
            return keyValues.size();
        }

        public String get(int ordinal) {
            return keyValues.get(ordinal);
        }

        public int maxOrdinal() {
            return keyValues.isEmpty() ? -1 : Collections.max(keyValues.keySet());
        }

        public int indexOf(String value) {
            final String valueToSearch = isQuoted(value) ? ObjectName.unquote(value) : value;
            for (Map.Entry<Integer, String> e : keyValues.entrySet()) {
                if (e.getValue().equals(valueToSearch))
                    return e.getKey();
            }
            return -1;
        }
    }

}
