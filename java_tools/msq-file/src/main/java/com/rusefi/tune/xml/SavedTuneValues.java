package com.rusefi.tune.xml;

import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.ArrayIniField;
import com.opensr5.ini.field.EnumIniField;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.ScalarIniField;

import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.function.BiConsumer;

/** Converts TunerStudio display values to the units used by Console snapshots and tune migrators. */
public final class SavedTuneValues {
    private final IniFileModel ini;
    private final Map<String, String> savedValues = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    public SavedTuneValues(Msq tune, IniFileModel ini) {
        this.ini = ini;
        // A scale can depend on a selector saved after the field, or in the PC-only page.
        for (Page page : tune.page) {
            for (PcVariable variable : page.pcVariable) {
                if (variable.getName() != null && ini.getPcVariableNames().contains(variable.getName())) {
                    savedValues.put(variable.getName(), variable.getValue());
                }
            }
            if (page.getSize() != null) {
                for (Constant constant : page.constant) {
                    savedValues.put(constant.getName(), constant.getValue());
                }
            }
        }
    }

    /** Keep the original tune and its page indexes intact; omit only values the caller reports as invalid. */
    public static Msq forMigration(Msq tune, IniFileModel sourceIni, BiConsumer<String, RuntimeException> onInvalid) {
        if (tune.findPage() == null) {
            return tune;
        }
        SavedTuneValues values = new SavedTuneValues(tune, sourceIni);
        Msq result = new Msq(tune.versionInfo, tune.bibliography);
        for (Page page : tune.page) {
            Page copy = new Page(page.getNumber(), page.getSize());
            copy.pcVariable.addAll(page.pcVariable);
            for (Constant constant : page.constant) {
                try {
                    IniField field = page.getSize() == null ? null : sourceIni.findIniField(constant.getName()).orElse(null);
                    copy.constant.add(field == null ? constant : values.toBaseUnits(constant, field));
                } catch (RuntimeException e) {
                    onInvalid.accept(constant.getName(), e);
                }
            }
            result.page.add(copy);
        }
        return result;
    }

    static boolean hasSavedDisplayUnits(Constant constant, IniField field) {
        // The Console already saves base-scaled values with the literal INI units expression.
        // lambdaTable has its own AFR/lambda handling in both import paths.
        String units = constant.getUnits();
        return isUnitsExpression(field.getUnits()) && units != null && !units.isEmpty()
            && !isUnitsExpression(units) && !"lambdaTable".equals(field.getName());
    }

    public Constant toBaseUnits(Constant constant, IniField field) {
        if (!hasSavedDisplayUnits(constant, field)) {
            return constant;
        }
        String scaleExpression;
        String translateExpression;
        double baseScale;
        double baseOffset;
        double iniTranslate;
        if (field instanceof ScalarIniField) {
            ScalarIniField scalar = (ScalarIniField) field;
            scaleExpression = scalar.getScaleExpression();
            translateExpression = scalar.getTranslateExpression();
            baseScale = scalar.getMultiplier();
            baseOffset = scalar.getSerializationOffset();
            iniTranslate = baseOffset;
        } else if (field instanceof ArrayIniField) {
            ArrayIniField array = (ArrayIniField) field;
            scaleExpression = array.getScaleExpression();
            translateExpression = array.getTranslateExpression();
            baseScale = array.getMultiplier();
            baseOffset = 0; // The array image writer takes raw * multiplier.
            iniTranslate = array.getTranslate();
        } else {
            return constant;
        }
        if (scaleExpression == null && translateExpression == null) {
            return constant;
        }
        double scale = savedAttribute(scaleExpression, baseScale);
        double translate = savedAttribute(translateExpression, iniTranslate);
        if (scale == 0) {
            throw new IllegalArgumentException("display scale is zero");
        }
        if (scale == baseScale && translate * scale == baseOffset) {
            return constant;
        }
        StringJoiner converted = new StringJoiner(" ");
        for (String cell : constant.getValue().trim().split("\\s+")) {
            // TS display = (raw + translate) * scale.
            double raw = Double.parseDouble(cell) / scale - translate;
            double baseValue = raw * baseScale + baseOffset;
            if (!Double.isFinite(baseValue)) {
                throw new IllegalArgumentException("value is out of range");
            }
            converted.add(Double.toString(baseValue));
        }
        Constant result = constant.cloneWithValue(converted.toString());
        result.setUnits(field.getUnits());
        return result;
    }

    public static boolean isUnitsExpression(String units) {
        return units != null && units.trim().startsWith("{");
    }

    private double savedAttribute(String expression, double fallback) {
        if (expression == null) {
            return fallback;
        }
        Double resolved = ExpressionEvaluator.tryEvaluateWithContext(expression, variables(expression));
        if (resolved == null || !Double.isFinite(resolved)) {
            throw new IllegalArgumentException("cannot resolve display expression " + expression);
        }
        return resolved;
    }

    Map<String, Double> variables(String expression) {
        return ExpressionEvaluator.resolveSavedVariables(expression, ini, name -> {
            String value = savedValues.get(name);
            if (value == null) {
                return null;
            }
            IniField selector = ini.findIniField(name).orElse(null);
            if (selector instanceof EnumIniField) {
                int ordinal = ((EnumIniField) selector).getEnums().indexOf(value);
                if (ordinal < 0) {
                    throw new IllegalArgumentException("invalid display selector " + name);
                }
                return (double) ordinal;
            }
            double numeric = Double.parseDouble(value);
            if (!Double.isFinite(numeric)) {
                throw new IllegalArgumentException("invalid display selector " + name);
            }
            // A saved ECU scalar includes its serialization offset; expression evaluation does not.
            return selector instanceof ScalarIniField ? numeric - ((ScalarIniField) selector).getSerializationOffset() : numeric;
        });
    }
}
