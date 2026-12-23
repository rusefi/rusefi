package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;

/**
 * The six change limits that were the defaults before they became TunerStudio's 50 % (in {@link VeLimits.Setting}
 * order: 5, 2, 15, 6, 15, 30), with the default high-load start and the leave-alone band they were written with,
 * 0.5 % (the default before the owner's 2 %). Tests and recorded rides whose numbers were pinned under those limits
 * hand them in explicitly, so that their expectations stay as they were.
 * <p>
 * {@link VeLiveDyno} and the pane test's rig ({@code VeAutotuneLivePaneTest.Rig}) run these limits unless a test says
 * otherwise: a test about the default limits must hand in {@link VeLimits#DEFAULTS} itself. A stored set of these six
 * values needs the {@link VeLimits#LIMITS_MARKER_KEY} ("limits_chosen") marker, which {@link VeLimits#save} writes, or
 * it reads as the new defaults ([tag:ve_limits_marker]).
 */
final class VeOldLimits {
    /** The leave-alone band the learning tests were written with, in percent. */
    static final double BAND = 0.5;
    /**
     * 5 %, 2 % leaner at high load, 15 % per session, 6 % leaner per session at high load, 15 % and 30 % richer; the
     * band 0.5 %.
     */
    static final VeLimits LIMITS = VeLimits.DEFAULTS.withPercents(new double[]{5, 2, 15, 6, 15, 30})
        .withDoneWithin(BAND);

    private VeOldLimits() {
    }

    /** Settings that hold {@link #LIMITS} as the user's own choice, saved by today's code. */
    static Node node() {
        return into(new Node());
    }

    /** These settings with {@link #LIMITS} saved, unless the test stored limits of its own in them. */
    static Node into(Node settings) {
        boolean stored = false;
        for (VeLimits.Setting setting : VeLimits.Setting.values()) {
            stored |= settings.getProperty(setting.key, null) != null;
        }
        if (!stored) {
            LIMITS.save(settings);
        }
        return settings;
    }

    /** The table, working with {@link #LIMITS}. */
    static VeAutotune tune(VeAutotune tune) {
        tune.setLimits(LIMITS);
        return tune;
    }
}
