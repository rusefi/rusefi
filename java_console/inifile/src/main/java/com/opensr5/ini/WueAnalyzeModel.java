package com.opensr5.ini;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Content of the [WueAnalyze] section. */
public class WueAnalyzeModel {
    public static final WueAnalyzeModel EMPTY = new WueAnalyzeModel(Collections.emptyList(), Collections.emptyList(),
            Collections.emptyList(), Collections.emptyList(), 0);

    private final List<WueAnalyzeMap> maps;
    private final List<String> lambdaTargetTables;
    private final List<VeAnalyzeFilter> filters;
    private final List<String> options;
    private final double wuePercentOffset;

    public WueAnalyzeModel(List<WueAnalyzeMap> maps, List<String> lambdaTargetTables, List<VeAnalyzeFilter> filters,
                           List<String> options, double wuePercentOffset) {
        this.maps = Collections.unmodifiableList(new ArrayList<>(maps));
        this.lambdaTargetTables = Collections.unmodifiableList(new ArrayList<>(lambdaTargetTables));
        this.filters = Collections.unmodifiableList(new ArrayList<>(filters));
        this.options = Collections.unmodifiableList(new ArrayList<>(options));
        this.wuePercentOffset = wuePercentOffset;
    }

    public List<WueAnalyzeMap> getMaps() {
        return maps;
    }

    public List<String> getLambdaTargetTables() {
        return lambdaTargetTables;
    }

    public List<VeAnalyzeFilter> getFilters() {
        return filters;
    }

    /** {@code option = ...} values, for example {@code disableLiveUpdates} and {@code burnOnSend}. */
    public List<String> getOptions() {
        return options;
    }

    /** {@code wuePercentOffset}: 0 for 100-based enrichment, 100 for 0-based enrichment. */
    public double getWuePercentOffset() {
        return wuePercentOffset;
    }
}
