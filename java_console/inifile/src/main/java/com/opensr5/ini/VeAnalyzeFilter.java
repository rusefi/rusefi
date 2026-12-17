package com.opensr5.ini;

/**
 * One {@code filter = ...} line of the [VeAnalyze] or [WueAnalyze] section.
 * <p>
 * A custom filter has the form {@code filter = name, "DisplayName", outputChannel, operator, defaultVal, userAdjustable}.
 * A standard filter is a built-in TunerStudio filter referenced by name only, for example {@code filter = std_Custom}:
 * it has an empty display name, channel and operator, and a NaN default value.
 */
public class VeAnalyzeFilter {
    private final String name;
    private final String displayName;
    private final String outputChannel;
    private final String operator;
    private final double defaultValue;
    private final boolean userAdjustable;
    private final boolean standard;

    public VeAnalyzeFilter(String name, String displayName, String outputChannel, String operator, double defaultValue, boolean userAdjustable) {
        this(name, displayName, outputChannel, operator, defaultValue, userAdjustable, false);
    }

    private VeAnalyzeFilter(String name, String displayName, String outputChannel, String operator, double defaultValue, boolean userAdjustable, boolean standard) {
        this.name = name;
        this.displayName = displayName;
        this.outputChannel = outputChannel;
        this.operator = operator;
        this.defaultValue = defaultValue;
        this.userAdjustable = userAdjustable;
        this.standard = standard;
    }

    /** Built-in TunerStudio filter referenced by name only, such as {@code std_Custom} or {@code std_DeadLambda}. */
    public static VeAnalyzeFilter standard(String name) {
        return new VeAnalyzeFilter(name, "", "", "", Double.NaN, false, true);
    }

    public String getName() {
        return name;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getOutputChannel() {
        return outputChannel;
    }

    /** Comparison applied to the output channel: {@code <}, {@code >}, {@code =} or {@code &} (bit mask). */
    public String getOperator() {
        return operator;
    }

    public double getDefaultValue() {
        return defaultValue;
    }

    public boolean isUserAdjustable() {
        return userAdjustable;
    }

    public boolean isStandard() {
        return standard;
    }

    @Override
    public String toString() {
        return "VeAnalyzeFilter{" +
                "name='" + name + '\'' +
                ", displayName='" + displayName + '\'' +
                ", outputChannel='" + outputChannel + '\'' +
                ", operator='" + operator + '\'' +
                ", defaultValue=" + defaultValue +
                ", userAdjustable=" + userAdjustable +
                ", standard=" + standard +
                '}';
    }
}
