package com.rusefi.ui.widgets.tune;

import java.awt.Color;

/** Theme-aware fills for the VE table and its legend. */
final class VeCellPalette {
    private VeCellPalette() {
    }

    /** Full colour of the change view at this many percent, either way. */
    static final double CHANGE_FULL = 10;
    /** Full colour of the data view at this many seconds of steady data. */
    static final double DATA_FULL = 5;

    /**
     * The colour of a value in a view; in the AFR error view a cell inside its leave-alone band is neutral, so what is
     * left to do stands out.
     */
    static Color colour(VeTableCells.View view, double value, double min, double max, boolean inBand) {
        return view == VeTableCells.View.ERROR && inBand ? CalibrationColorPalette.middle()
            : colour(view, value, min, max);
    }

    /** How strongly the To do view fills a done cell, and one with data to add to, over the plain cell colour. */
    private static final double DONE_FILL = 0.3;
    private static final double DATA_FILL = 0.25;

    /**
     * [tag:ve_cell_need] A cell's colour in the To do view: green for done, the AFR error's for a cell still off, light
     * for one with data, plain for the rest. Each look also has a sign that is no colour.
     * @param error the cell's AFR error in percent
     */
    static Color toDoColour(VeCellNeed.Look look, double error) {
        switch (look) {
            case DONE:
                return CalibrationColorPalette.mix(CalibrationColorPalette.middle(), done(), DONE_FILL);
            case STILL_OFF:
                return colour(VeTableCells.View.ERROR, error, 0, 0);
            case RIDE_MORE:
                return dataFill();
            default:
                return CalibrationColorPalette.middle();
        }
    }

    /** The To do view's light fill of a cell with data to add to. */
    static Color dataFill() {
        return CalibrationColorPalette.mix(CalibrationColorPalette.middle(), dataColour(), DATA_FILL);
    }

    /** The colour of a value in a view: the console's heat colours for VE, diverging for changes, one hue for data. */
    static Color colour(VeTableCells.View view, double value, double min, double max) {
        switch (view) {
            case CHANGE:
            case ERROR:
            case TODO:
                // AFR error: lean needs more fuel, so it takes the more-fuel colour, at the same strength.
                if (!(Math.abs(value) >= 0.05)) {
                    return CalibrationColorPalette.middle();
                }
                return CalibrationColorPalette.mix(CalibrationColorPalette.middle(), value > 0 ? richer() : leaner(),
                    Math.min(1, Math.sqrt(Math.abs(value) / CHANGE_FULL)));
            case DATA:
                if (!(value >= 0.05)) {
                    return CalibrationColorPalette.middle();
                }
                return CalibrationColorPalette.mix(CalibrationColorPalette.middle(), dataColour(),
                    Math.min(1, Math.sqrt(value / DATA_FULL)));
            default:
                return Double.isFinite(value) ? CalibrationColorPalette.background(value, min, max)
                    : CalibrationColorPalette.middle();
        }
    }

    /** More fuel: blue. */
    static Color richer() {
        return themed("Console.VeAutotune.richer", 0x4A90D9);
    }

    /** Less fuel: orange. */
    static Color leaner() {
        return themed("Console.VeAutotune.leaner", 0xF08C3A);
    }

    static Color dataColour() {
        return themed("Console.VeAutotune.data", 0x7E6BC4);
    }

    private static Color themed(String key, int lightFallback) {
        return TuningStyle.color(key, new Color(lightFallback)); // [tag:fixed_color] light fallback of a theme key
    }

    static Color done() {
        return TuningStyle.color("Console.VeAutotune.done",
            new Color(0x15803D)); // [tag:fixed_color] light fallback of a theme key
    }
}
