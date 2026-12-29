package com.rusefi.autotune;

import com.opensr5.ini.ExpressionEvaluator;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.VeAnalyzeMap;
import com.opensr5.ini.field.IniField;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The output channels one VE analysis map needs beyond what the [VeAnalyze] line names. Optional
 * channels are null when the INI does not declare them; the correction then treats them as neutral.
 */
final class MapChannels {
    /** The ECU's final lambda target, including blends and enrichment. */
    static final String TARGET_LAMBDA = "targetLambda";
    static final String LTFT_ACTIVE = "ltftCorrecting";
    static final String LTFT_PREFIX = "ltftCorrection";
    static final String IAT_COEFFICIENT = "running_intakeTemperatureCoefficient";
    static final String CLT_COEFFICIENT = "running_coolantTemperatureCoefficient";
    /** The VE the ECU reports for each VE table, by the table's z constant. */
    private static final Map<String, String> ECU_VE = new HashMap<>();
    private static final Pattern TRAILING_NUMBER = Pattern.compile("(\\d+)$");
    /** Gego is 100 x the bank 1 short-term trim; stftCorrectionN is bank N. */
    private static final Pattern EGO_BANK = Pattern.compile("\\b(?:Gego|stftCorrection(\\d+))\\b");
    private static final Pattern NAME = Pattern.compile("[A-Za-z_]\\w*");
    /** {@link #egoBank} when the EGO channel mixes banks. */
    static final int MIXED_BANKS = -1;

    static {
        ECU_VE.put("veTable", "currentVe");
        ECU_VE.put("ve2Table", "ve2value");
    }

    /** As the map names it: AFR or lambda, whatever the user shows. */
    final String shownLambda;
    final String ego;
    /** The wideband reading in lambda that {@link #shownLambda} is shown from, or null. */
    @Nullable
    final String rawLambda;
    @Nullable
    final String targetLambda;
    /** Fuel correction bank of {@link #rawLambda}, counted from 1; 0 when unknown. */
    final int bank;
    /** Bank whose short-term trim {@link #ego} reads, 0 when unknown, {@link #MIXED_BANKS} when several. */
    final int egoBank;
    @Nullable
    final String ltftActive;
    @Nullable
    final String ltft;
    @Nullable
    final String iatCoefficient;
    @Nullable
    final String cltCoefficient;
    @Nullable
    final String ecuVe;

    MapChannels(IniFileModel ini, VeAnalyzeMap map, String veConstant) {
        shownLambda = map.getLambdaChannel();
        ego = map.getEgoCorrectionChannel();
        rawLambda = rawLambda(ini, map);
        targetLambda = declared(ini, TARGET_LAMBDA);
        bank = rawLambda == null ? 0 : bank(rawLambda);
        egoBank = egoBank(ini, ego);
        ltftActive = declared(ini, LTFT_ACTIVE);
        ltft = bank == 0 ? null : declared(ini, LTFT_PREFIX + bank);
        iatCoefficient = declared(ini, IAT_COEFFICIENT);
        cltCoefficient = declared(ini, CLT_COEFFICIENT);
        String ve = ECU_VE.get(veConstant);
        ecuVe = ve == null ? null : declared(ini, ve);
    }

    void addTo(Set<String> names) {
        for (String name : Arrays.asList(shownLambda, ego, rawLambda, targetLambda, ltftActive, ltft,
                iatCoefficient, cltCoefficient, ecuVe)) {
            if (name != null) {
                names.add(name);
            }
        }
    }

    /**
     * The wideband lambda channel of the map's VE table. Older INIs have one map per display mode, and the
     * AFR one names a plain AFR channel: then the table's other maps say which wideband it is.
     */
    @Nullable
    static String rawLambda(IniFileModel ini, VeAnalyzeMap map) {
        String own = rawLambda(ini, map.getLambdaChannel());
        if (own != null) {
            return own;
        }
        String found = null;
        for (VeAnalyzeMap other : ini.getVeAnalyzeMaps()) {
            if (other.getTableName().equalsIgnoreCase(map.getTableName())) {
                String raw = rawLambda(ini, other.getLambdaChannel());
                if (raw != null && found != null && !found.equals(raw)) {
                    return null;
                }
                found = raw == null ? found : raw;
            }
        }
        return found;
    }

    /**
     * The lambda channel behind the map's channel. The hd81 INI shows
     * {@code useLambdaOnInterface ? lambdaValue : afrGasolineScale}: of the plain channels it can
     * show, the one not in AFR units is the wideband lambda.
     */
    @Nullable
    static String rawLambda(IniFileModel ini, String shown) {
        List<String> candidates = new ArrayList<>();
        String expression = shown.startsWith("{") ? shown : ini.getExpressionOutputChannel(shown);
        if (expression == null) {
            candidates.add(shown);
        } else {
            ExpressionEvaluator.TernaryExpression ternary = ExpressionEvaluator.parseTernary(expression);
            if (ternary == null) {
                candidates.add(ExpressionEvaluator.extractSimpleVariableName(expression));
            } else {
                candidates.add(ExpressionEvaluator.extractSimpleVariableName(ternary.trueExpr));
                candidates.add(ExpressionEvaluator.extractSimpleVariableName(ternary.falseExpr));
            }
        }
        String found = null;
        for (String name : candidates) {
            IniField field = name == null ? null : ini.getAllOutputChannels().get(name);
            if (field != null && !"afr".equalsIgnoreCase(field.getUnits() == null ? "" : field.getUnits().trim())) {
                if (found != null) {
                    return null;
                }
                found = field.getName();
            }
        }
        return found;
    }

    /**
     * Wideband N feeds fuel correction bank N (firmware closed_loop_fuel.cpp: bank 0 reads Lambda1),
     * and the INI numbers its lambda channels the same way: lambdaValue, lambdaValue2.
     */
    static int bank(String lambdaChannel) {
        Matcher matcher = TRAILING_NUMBER.matcher(lambdaChannel);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 1;
    }

    /** The fuel correction bank whose short-term trim the EGO channel (or its expression) reads. */
    static int egoBank(IniFileModel ini, String ego) {
        String expression = ini.getExpressionOutputChannel(ego);
        Matcher matcher = EGO_BANK.matcher(expression == null ? ego : expression);
        int found = 0;
        while (matcher.find()) {
            int bank = matcher.group(1) == null ? 1 : Integer.parseInt(matcher.group(1));
            if (found != 0 && found != bank) {
                return MIXED_BANKS;
            }
            found = bank;
        }
        return found;
    }

    /** Whether the INI can supply this channel; returns the declared spelling or null. */
    @Nullable
    static String declared(IniFileModel ini, String name) {
        IniField field = ini.getAllOutputChannels().get(name);
        if (field != null) {
            return field.getName();
        }
        return ini.getExpressionOutputChannel(name) == null ? null : name;
    }

    /** Whether the channel is read straight from the ECU, so its units cannot follow an INI unit setting. */
    static boolean isPlainOutputChannel(IniFileModel ini, String name) {
        return ini.getAllOutputChannels().containsKey(name) && ini.getExpressionOutputChannel(name) == null;
    }

    /**
     * [tag:ve_joint_table] The ECU channel an expression channel shows, in whatever unit: "veTableYAxis" for the hd81
     * INI's {@code veTableYAxisDisplay = { useMetricOnInterface ? veTableYAxis : veTableYAxis * 0.145038 }}. The name
     * itself for a plain channel, and for an expression that names no ECU channel or more than one.
     */
    static String shownChannel(IniFileModel ini, String name) {
        if (name == null) {
            return null;
        }
        String expression = ini.getExpressionOutputChannel(name);
        String found = null;
        Matcher names = NAME.matcher(expression == null ? "" : expression);
        while (names.find()) {
            String channel = names.group();
            if (isPlainOutputChannel(ini, channel) && !channel.equals(found)) {
                if (found != null) {
                    return name;
                }
                found = channel;
            }
        }
        return found == null ? name : found;
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "lambda %s (raw %s, bank %d), ego %s (bank %d), target %s, ltft %s, ecu VE %s",
            shownLambda, rawLambda, bank, ego, egoBank, targetLambda, ltft, ecuVe);
    }
}
