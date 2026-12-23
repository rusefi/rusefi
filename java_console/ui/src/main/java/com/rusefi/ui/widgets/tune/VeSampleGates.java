package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.IniField;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Engine-wide conditions under which the measured lambda does not describe the VE table: cuts, shifts,
 * starting, enrichments and fuel changes outside the table. Each condition reads the output channels the
 * INI declares; a channel the INI lacks skips its part of the check. Neutral values follow the firmware:
 * cut codes 0, flags 0, skip ratios 0, multipliers 1, adders 0, TPS accel fuel 0 in both its ms and fraction modes.
 */
final class VeSampleGates {
    static final String RPM = "RPMValue";
    static final String MAP = "MAPValue";
    static final String TPS = "TPSValue";
    static final double MIN_RPM = 600;
    static final double MAX_RPM = 7000;
    static final double POST_CRANKING_LIMIT = 1.001;
    /** Conditions held off after they end, in the order they are reported. */
    static final VeRejectReason[] HELD = {VeRejectReason.STARTING, VeRejectReason.FUEL_CUT,
        VeRejectReason.IGNITION_CUT, VeRejectReason.GEAR_SHIFT, VeRejectReason.ACCEL_ENRICHMENT,
        VeRejectReason.EXTRA_FUEL};
    /**
     * How far totalFuelCorrection may differ from baro x IAT x CLT x after-start before another correction
     * (launch, nitrous, VVL, limp) counts as active.
     */
    private static final double TOTAL_CORRECTION_TOLERANCE = 0.005;
    private static final double FLAG = 0.5;
    private static final double SMALL = 1e-3;

    private final List<Check> checks = new ArrayList<>();
    @Nullable
    final String rpm;
    /** Manifold pressure in kPa for the load rate; the VE load axis may be shown in psi. */
    @Nullable
    final String load;
    @Nullable
    final String tps;
    @Nullable
    private final String postCranking;
    @Nullable
    final String wallFuel;
    @Nullable
    final String fuelMass;
    /** Multiplies {@link #wallFuel} into mg: master reports mg, older firmware grams. */
    final double wallFuelToMg;
    @Nullable
    private final String total;
    @Nullable
    private final String baro;
    @Nullable
    private final String iat;
    @Nullable
    private final String clt;

    VeSampleGates(IniFileModel ini) {
        rpm = VeMapChannels.declared(ini, RPM);
        load = VeMapChannels.declared(ini, MAP);
        tps = VeMapChannels.declared(ini, TPS);
        postCranking = VeMapChannels.declared(ini, "running_postCrankingFuelCorrection");
        wallFuel = VeMapChannels.declared(ini, "wallFuelCorrection");
        fuelMass = VeMapChannels.declared(ini, "running_fuel");
        IniField wall = wallFuel == null ? null : ini.getAllOutputChannels().get(wallFuel);
        wallFuelToMg = wall != null && "mg".equalsIgnoreCase(String.valueOf(wall.getUnits()).trim()) ? 1 : 1000;
        total = VeMapChannels.declared(ini, "totalFuelCorrection");
        baro = VeMapChannels.declared(ini, "baroCorrection");
        iat = VeMapChannels.declared(ini, VeMapChannels.IAT_COEFFICIENT);
        clt = VeMapChannels.declared(ini, VeMapChannels.CLT_COEFFICIENT);

        add(ini, VeRejectReason.STARTING, Kind.FLAG, "isCranking", "acrActive");
        for (CutCheck cut : CUT_CHECKS) {
            add(ini, cut.reason, cut.kind, cut.name);
        }
        // Only the signals that say the ECU is reducing torque now. The shift-state signals (alphaShiftState,
        // alphaDownShiftState, engineSmIsUpshifting, engineSmIsDownshifting) are not read: firmware may keep one on
        // after the first shift, which would stop all learning and the lean warning for the rest of the ride.
        add(ini, VeRejectReason.GEAR_SHIFT, Kind.FLAG, "engineSmIsTorqueReduction", "isFlatShiftConditionSatisfied");
        add(ini, VeRejectReason.ACCEL_ENRICHMENT, Kind.NOT_ZERO, "tpsAccelFuel");
        add(ini, VeRejectReason.ACCEL_ENRICHMENT, Kind.FLAG, "isMapPredictionActive");
        add(ini, VeRejectReason.ACCEL_ENRICHMENT, Kind.POSITIVE, "luaAccelFuel");
        add(ini, VeRejectReason.EXTRA_FUEL, Kind.NOT_ONE, "lua_fuelMult");
        add(ini, VeRejectReason.EXTRA_FUEL, Kind.NOT_ZERO, "lua_fuelAdd");
        // The firmware publishes the knock fuel trim as the added fraction; 1 + it is the multiplier.
        add(ini, VeRejectReason.EXTRA_FUEL, Kind.NOT_ZERO_OR_ONE, "m_knockFuelTrimMultiplier");
    }

    /**
     * [tag:ve_lean_rescue] The checks that tell a fuel cut, an overrun cut, a spark cut or skip, or launch; the
     * rich-only trim clear ({@link VeLeanRescue}) waits for each of them too.
     */
    static final class CutCheck {
        final VeRejectReason reason;
        final Kind kind;
        final String name;

        CutCheck(VeRejectReason reason, Kind kind, String name) {
            this.reason = reason;
            this.kind = kind;
            this.name = name;
        }
    }

    static final List<CutCheck> CUT_CHECKS = Collections.unmodifiableList(Arrays.asList(
        new CutCheck(VeRejectReason.FUEL_CUT, Kind.NOT_ZERO, "fuelCutReason"),
        new CutCheck(VeRejectReason.FUEL_CUT, Kind.FLAG, "dfcoActive"),
        new CutCheck(VeRejectReason.IGNITION_CUT, Kind.NOT_ZERO, "sparkCutReason"),
        new CutCheck(VeRejectReason.IGNITION_CUT, Kind.FLAG, "luaIgnitionSkip"),
        new CutCheck(VeRejectReason.IGNITION_CUT, Kind.POSITIVE, "luaSoftSparkSkip"),
        new CutCheck(VeRejectReason.IGNITION_CUT, Kind.POSITIVE, "luaHardSparkSkip"),
        new CutCheck(VeRejectReason.IGNITION_CUT, Kind.POSITIVE, "tractionControlSparkSkip"),
        new CutCheck(VeRejectReason.IGNITION_CUT, Kind.POSITIVE, "rollingLaunchSparkSkipRatio"),
        new CutCheck(VeRejectReason.EXTRA_FUEL, Kind.FLAG, "isLaunchCondition"),
        new CutCheck(VeRejectReason.EXTRA_FUEL, Kind.FLAG, "isRollingLaunchActive")));

    private void add(IniFileModel ini, VeRejectReason reason, Kind kind, String... names) {
        for (String name : names) {
            String channel = VeMapChannels.declared(ini, name);
            if (channel != null) {
                checks.add(new Check(reason, kind, channel));
            }
        }
    }

    void channels(Set<String> names) {
        for (String name : Arrays.asList(rpm, load, tps, postCranking, wallFuel, fuelMass, total, baro, iat, clt)) {
            if (name != null) {
                names.add(name);
            }
        }
        for (Check check : checks) {
            names.add(check.channel);
        }
    }

    /** Bits over {@link #HELD} for the conditions active in this frame. */
    int activeMask(VeAutotuneFrame frame) {
        int mask = 0;
        for (Check check : checks) {
            if (check.active(frame.get(check.channel))) {
                mask |= bit(check.reason);
            }
        }
        if (extraCorrection(frame)) {
            mask |= bit(VeRejectReason.EXTRA_FUEL);
        }
        return mask;
    }

    static int bit(VeRejectReason reason) {
        for (int i = 0; i < HELD.length; i++) {
            if (HELD[i] == reason) {
                return 1 << i;
            }
        }
        throw new IllegalArgumentException(reason.name());
    }

    /** The first reason of the mask in report order, or null. */
    @Nullable
    static VeRejectReason first(int mask) {
        for (int i = 0; i < HELD.length; i++) {
            if ((mask & (1 << i)) != 0) {
                return HELD[i];
            }
        }
        return null;
    }

    boolean afterStart(VeAutotuneFrame frame) {
        return frame.get(postCranking) > POST_CRANKING_LIMIT;
    }

    /**
     * [tag:ve_wait_for_warm] The tune's warm-up enrichment is on in this frame ({@link VeEnrichment#warmUp}); false
     * where the INI has no CLT coefficient channel or the frame no usable value.
     */
    boolean warmUp(VeAutotuneFrame frame) {
        return clt != null && VeEnrichment.warmUp(frame.get(clt));
    }

    /**
     * totalFuelCorrection also multiplies launch, rolling launch, nitrous, anti-lag and limp corrections. When
     * it differs from the corrections F knows about, some other fuel change is in effect.
     */
    private boolean extraCorrection(VeAutotuneFrame frame) {
        double totalValue = frame.get(total);
        double baroValue = frame.get(baro);
        if (!(totalValue > 0) || !(baroValue > 0)) {
            return false;
        }
        double known = baroValue * neutralOne(frame.get(iat)) * neutralOne(frame.get(clt))
            * neutralOne(frame.get(postCranking));
        return Math.abs(totalValue / known - 1) > TOTAL_CORRECTION_TOLERANCE;
    }

    private static double neutralOne(double value) {
        return value > 0 ? value : 1;
    }

    /** Short names of the checks this INI cannot supply, for "not available". */
    List<String> unavailable() {
        Set<String> missing = new LinkedHashSet<>();
        if (rpm == null) {
            missing.add("RPM range");
        }
        if (load == null && tps == null) {
            missing.add("load and throttle changes");
        }
        for (VeRejectReason reason : HELD) {
            boolean any = false;
            for (Check check : checks) {
                any |= check.reason == reason;
            }
            if (!any) {
                missing.add(reason.text.toLowerCase(Locale.ROOT));
            }
        }
        return new ArrayList<>(missing);
    }

    enum Kind {
        FLAG, NOT_ZERO, POSITIVE, NOT_ONE, NOT_ZERO_OR_ONE
    }

    private static final class Check {
        final VeRejectReason reason;
        final Kind kind;
        final String channel;

        Check(VeRejectReason reason, Kind kind, String channel) {
            this.reason = reason;
            this.kind = kind;
            this.channel = channel;
        }

        boolean active(double value) {
            return VeSampleGates.active(kind, value);
        }
    }

    /** Whether a check of this kind holds for the value; a missing value is not evidence of the condition. */
    static boolean active(Kind kind, double value) {
        if (!Double.isFinite(value)) {
            return false;
        }
        switch (kind) {
            case FLAG: return value >= FLAG;
            case NOT_ZERO: return Math.abs(value) > 1e-6;
            case POSITIVE: return value > SMALL;
            case NOT_ONE: return Math.abs(value - 1) > SMALL;
            case NOT_ZERO_OR_ONE: return Math.abs(value) > SMALL && Math.abs(value - 1) > SMALL;
            default: return false;
        }
    }
}
