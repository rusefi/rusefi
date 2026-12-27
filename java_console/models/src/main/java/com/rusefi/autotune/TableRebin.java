package com.rusefi.autotune;

import java.util.Locale;

/**
 * Re-binning: new axis breakpoints for a table or curve, with every value resampled from the old
 * one so the engine sees the same value at every operating point.
 * <p>
 * [tag:rebin_firmware_lookup] The lookups follow the firmware's {@code priv::getBin} /
 * {@code interpolate2d} / {@code interpolate3d} in {@code rusefi/interpolation.h}: off-scale values
 * take the edge value, and the bin is found by the same linear search, so even a tune whose old
 * axis is not increasing resamples to what the ECU actually used.
 * <p>
 * Works on stored orientation: {@code values[y][x]}, axes as stored. Bin counts never change; the
 * INI fixes them.
 */
public final class TableRebin {
    private TableRebin() {
    }

    /** The table's values on the new axes; a null old value counts as NaN. */
    public static Double[][] resample(Double[] oldX, Double[] oldY, Double[][] values, Double[] newX, Double[] newY) {
        Double[][] result = new Double[newY.length][newX.length];
        for (int y = 0; y < newY.length; y++) {
            for (int x = 0; x < newX.length; x++) {
                result[y][x] = lookup(oldX, oldY, values, newX[x], newY[y]);
            }
        }
        return result;
    }

    /** A curve's values on new breakpoints. */
    public static Double[] resample(Double[] oldBins, Double[] values, Double[] newBins) {
        Double[] result = new Double[newBins.length];
        for (int i = 0; i < newBins.length; i++) {
            result[i] = lookup(oldBins, values, newBins[i]);
        }
        return result;
    }

    /** The firmware's 3D lookup: interpolated along X in the two rows around Y, then along Y. */
    public static double lookup(Double[] xBins, Double[] yBins, Double[][] values, double x, double y) {
        Bin row = bin(y, yBins);
        Bin column = bin(x, xBins);
        double low = interpolate(value(values, row.index, column.index), value(values, row.index, column.index + 1),
            column.fraction);
        double high = interpolate(value(values, row.index + 1, column.index),
            value(values, row.index + 1, column.index + 1), column.fraction);
        return interpolate(low, high, row.fraction);
    }

    /** The firmware's 2D lookup. */
    public static double lookup(Double[] bins, Double[] values, double x) {
        Bin bin = bin(x, bins);
        return interpolate(value(values, bin.index), value(values, bin.index + 1), bin.fraction);
    }

    /**
     * Why these breakpoints cannot be stored, or null when they can: every value must be a finite
     * number within the INI limits and each must be greater than the one before.
     */
    public static String axisError(Double[] bins, double min, double max) {
        for (int i = 0; i < bins.length; i++) {
            Double bin = bins[i];
            if (bin == null || !Double.isFinite(bin)) {
                return String.format(Locale.ROOT, "Breakpoint %d is not a number", i + 1);
            }
            if (bin < min || bin > max) {
                return String.format(Locale.ROOT, "Breakpoint %d (%s) is outside %s to %s",
                    i + 1, format(bin), format(min), format(max));
            }
            if (i > 0 && bins[i - 1] != null && bin <= bins[i - 1]) {
                return String.format(Locale.ROOT, "Breakpoint %d (%s) must be greater than breakpoint %d (%s)",
                    i + 1, format(bin), i, format(bins[i - 1]));
            }
        }
        return null;
    }

    /** Breakpoints spread evenly from {@code first} to {@code last}. */
    public static Double[] evenlySpaced(double first, double last, int count) {
        Double[] bins = new Double[count];
        for (int i = 0; i < count; i++) {
            bins[i] = count == 1 ? first : first + (last - first) * i / (count - 1);
        }
        return bins;
    }

    static final class Bin {
        final int index;
        final double fraction;

        Bin(int index, double fraction) {
            this.index = index;
            this.fraction = fraction;
        }
    }

    /** [tag:rebin_firmware_lookup] {@code priv::getBin}; a single bin is always that bin. */
    static Bin bin(double value, Double[] bins) {
        int size = bins.length;
        if (size < 2 || Double.isNaN(value) || value <= number(bins[0])) {
            return new Bin(0, 0);
        }
        if (value >= number(bins[size - 1])) {
            return new Bin(size - 2, 1);
        }
        int index;
        for (index = 0; index < size - 1; index++) {
            if (number(bins[index + 1]) > value) {
                break;
            }
        }
        double low = number(bins[index]);
        double high = number(bins[index + 1]);
        return new Bin(index, (value - low) / (high - low));
    }

    /** {@code priv::linterp}; a fraction of exactly 0 or 1 ignores the other side even when it is NaN. */
    private static double interpolate(double low, double high, double fraction) {
        if (fraction == 0) {
            return low;
        }
        if (fraction == 1) {
            return high;
        }
        return high * fraction + low * (1 - fraction);
    }

    private static double value(Double[][] values, int row, int column) {
        if (row >= values.length) {
            row = values.length - 1;
        }
        return value(values[row], column);
    }

    private static double value(Double[] values, int index) {
        return number(values[Math.min(index, values.length - 1)]);
    }

    private static double number(Double value) {
        return value == null ? Double.NaN : value;
    }

    private static String format(double value) {
        return value == Math.rint(value) && Math.abs(value) < 1e15
            ? Long.toString((long) value) : Double.toString(value);
    }
}
