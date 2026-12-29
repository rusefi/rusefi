package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.function.DoubleUnaryOperator;

/**
 * What one cylinder's status line says: a level the operator tells apart by its icon's shape (and colour), one short
 * sentence, and the full text behind it for the tooltip and the Details window.
 */
final class VeStatus {
    /** Ordered by priority: a line shows the first level that applies. */
    enum Level {
        /** Something is wrong now. */
        DANGER("disconnected", "Problem"),
        /** VE Autotune waits for the operator to do something. */
        ACTION("pending", "Needs you"),
        /** It waits for running it can learn from; nothing to do but ride. */
        WAITING("neutral", "Waiting"),
        /** It learns, and the reading is off target: a plain card ([tag:ve_card_on_target]). */
        OFF_TARGET("neutral", "Not on target yet"),
        /** It learns, on target. */
        WORKING("connected", "Working"),
        /** Nothing runs. */
        IDLE("neutral", "Not running");

        /** The console's status colours it uses: Console.Status.<colours>.dot, .background and .foreground. */
        final String colours;
        /** Read out before the sentence by screen readers. */
        final String spoken;

        Level(String colours, String spoken) {
            this.colours = colours;
            this.spoken = spoken;
        }
    }

    /** A waiting reason shorter than this is not shown: it would only flicker. */
    static final double STEADY_SECONDS = 0.5;
    /** A waiting text, once shown, stays this long, also over "learning": a shorter one cannot be read. */
    static final double SHOWN_SECONDS = 1;
    /** Shown when the cylinder waits for longer than that but the reason keeps changing. */
    static final String CHANGING = "waiting: conditions keep changing, hold RPM and throttle steady";

    private VeStatus() {
    }

    static final class Line {
        final Level level;
        /** One short sentence, such as "learning" or "waiting: throttle moving". */
        final String text;
        /** The whole message behind the sentence, or null when the sentence says it all. */
        @Nullable
        final String detail;

        Line(Level level, String text, @Nullable String detail) {
            this.level = level;
            this.text = text;
            this.detail = detail;
        }

        Line(Level level, String text) {
            this(level, text, null);
        }

        /**
         * [tag:ve_engine_stopped] Shown as soon as it applies, past the anti-flicker: a fact that must not wait
         * behind "learning" or {@link #CHANGING}, such as the engine stopped, a cut or an enrichment.
         */
        boolean atOnce;

        static Line atOnce(Level level, String text) {
            Line line = new Line(level, text, null);
            line.atOnce = true;
            return line;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Line)) {
                return false;
            }
            Line other = (Line) o;
            return level == other.level && text.equals(other.text) && Objects.equals(detail, other.detail);
        }

        @Override
        public int hashCode() {
            return Objects.hash(level, text, detail);
        }

        @Override
        public String toString() {
            return level + ": " + text;
        }
    }

    /**
     * Keeps a waiting reason off the screen until it held for {@link #STEADY_SECONDS}, and a waiting text on it for
     * {@link #SHOWN_SECONDS}: "learning" and another ordinary waiting reason come only after that. A problem, what the
     * operator must do, live tuning not running and every {@link Line#atOnce} line show at once.
     * Waiting for that long with a reason that keeps changing shows {@link #CHANGING}, also in place of a waiting reason
     * shown before that has not applied for that long.
     */
    static final class Steady {
        @Nullable
        private Line shown;
        @Nullable
        private Line candidate;
        private double candidateSince;
        private double waitingSince = Double.NaN;
        /** When the line shown last applied. */
        private double shownSeen = Double.NaN;
        /** When the text shown came on screen. */
        private double shownAt = Double.NaN;

        /** @param time seconds on the data's clock */
        Line update(Line next, double time) {
            Line before = shown;
            Line line = steadied(next, time);
            if (before == null || !before.text.equals(line.text)) {
                shownAt = time;
            }
            return line;
        }

        /** The text shown is a waiting one that has not been on screen for {@link #SHOWN_SECONDS} yet. */
        private boolean stays(double time) {
            return shown != null && shown.level == Level.WAITING && time >= shownAt
                && time - shownAt < SHOWN_SECONDS - 1e-9;
        }

        private Line steadied(Line next, double time) {
            if (next.level == Level.WORKING && stays(time)) {
                candidate = null;
                waitingSince = Double.NaN;
                return shown;
            }
            if (next.level != Level.WAITING || next.atOnce || !Double.isFinite(time)) {
                candidate = null;
                waitingSince = next.level == Level.WAITING ? time : Double.NaN;
                shown = next;
                shownSeen = time;
                return shown;
            }
            if (next.equals(shown)) {
                shownSeen = time;
            }
            if (Double.isNaN(waitingSince) || time < waitingSince) {
                waitingSince = time;
            }
            if (candidate == null || !candidate.text.equals(next.text) || time < candidateSince) {
                candidate = next;
                candidateSince = time;
            }
            if (stays(time) && !next.text.equals(shown.text)) {
                return shown;
            }
            if (shown == null || time - candidateSince >= STEADY_SECONDS - 1e-9) {
                shown = next;
                shownSeen = time;
            } else if (time - waitingSince >= STEADY_SECONDS - 1e-9 && (shown.level != Level.WAITING
                    || !(time - shownSeen < STEADY_SECONDS - 1e-9))) {
                shown = new Line(Level.WAITING, CHANGING, null);
            }
            return shown;
        }

        @Nullable
        Line shown() {
            return shown;
        }

        void reset() {
            shown = null;
            candidate = null;
            waitingSince = Double.NaN;
            shownSeen = Double.NaN;
            shownAt = Double.NaN;
        }
    }

    /**
     * [tag:ve_card_on_target] Whether a learning cylinder runs on its target, for the colour of its card, and how far
     * off it is, for its sentence. On target means what Done means: inside the cell deadband for the row
     * the engine is in, by the calmed reading and by the numbers printed from it ({@link #beyond}). Green has to be
     * proven: the reading was inside the band for {@link #PROVEN_SECONDS} without a break. It is lost once the reading
     * was outside for as long more than it was inside, or by more than {@link #CLEAR} beyond the band for
     * {@link #CLEAR_SECONDS} more than it was not. So a reading that wanders evenly across the band's edge does
     * neither, and the card keeps what it says, but one that is outside most of the time loses its green however often
     * it dips inside. The share changes at most once in {@link #SHARE_SECONDS}, and is what the two numbers printed give
     * once they stood that long; with the read-out smoothing Off, where those swing with every reading, what they are
     * in Normal gives. Only a line that says "learning" changes; every other one passes as it is.
     */
    static final class OnTarget {
        static final double PROVEN_SECONDS = 2;
        static final double CLEAR_SECONDS = 1;
        /** Further outside the band than this, as a fraction of the target, the reading is off without a doubt. */
        static final double CLEAR = 0.01;
        /** A share stays this long, and one less than a point away has to last as long, so that it does not flicker. */
        static final double SHARE_SECONDS = 1;
        private boolean on;
        /** Since when the reading of a plain card has been inside the band, NaN for not. */
        private double insideSince = Double.NaN;
        /** For how many seconds more the reading of a green card was outside the band than inside, 0 at the least. */
        private double outside;
        /** The same by more than {@link #CLEAR}. */
        private double clearlyOutside;
        /** How far beyond the band the reading before was, and when; NaN for none. */
        private double beforeBeyond = Double.NaN;
        private double beforeAt = Double.NaN;
        /** The share the sentence gives, in percent and rounded, + for lean. */
        private double share = Double.NaN;
        /** Since when the two numbers have given another one, NaN for not. */
        private double shareSince = Double.NaN;
        /** When the share came on screen. */
        private double shareAt = Double.NaN;
        @Nullable
        private Line shown;

        /**
         * How far beyond the band a cylinder runs, as a fraction of its target; below 0 inside it, NaN without a
         * reading or a target. The band at high load, 0.5 % for lean, is smaller than the last digit printed: what the
         * rounded numbers hide counts, and so does what they show.
         * @param exact   how far the calmed reading is from the target, neither rounded, + for lean
         * @param printed the same from the numbers as printed ({@link VeStatusStrip.Reading#off})
         * @param within  the band for being that far off
         */
        static double beyond(double exact, double printed, DoubleUnaryOperator within) {
            return Math.max(Math.abs(exact) - within.applyAsDouble(exact),
                Math.abs(printed) - within.applyAsDouble(printed));
        }

        /**
         * @param line what the card says without this
         * @param off how far the reading is from the target as printed, as a fraction, + for lean; NaN without one of
         *     them
         * @param beyond {@link #beyond}
         * @param time seconds on the readings' clock, so that a reading that stands still proves nothing
         */
        Line update(Line line, double off, double beyond, double time) {
            boolean learning = line.level == Level.WORKING;
            boolean inside = beyond < 0;
            boolean plain = shown != null && shown.level == Level.OFF_TARGET;
            if (on && !inside && (Double.isNaN(off) || learning && shown != null && shown.level != Level.WORKING)) {
                // No reading, or the card comes back from waiting with the reading off target: never green on trust.
                on = false;
            }
            // The time since the reading before counts for what that one was.
            double since = time > beforeAt ? time - beforeAt : 0;
            outside = on ? Math.max(0, outside + (beforeBeyond < 0 ? -since : since)) : 0;
            clearlyOutside = on ? Math.max(0, clearlyOutside + (beforeBeyond > CLEAR ? since : -since)) : 0;
            insideSince = on || !inside ? Double.NaN : since(insideSince, time);
            if (on ? !inside && (outside >= PROVEN_SECONDS - 1e-9 || clearlyOutside >= CLEAR_SECONDS - 1e-9)
                    : time - insideSince >= PROVEN_SECONDS - 1e-9) {
                on = inside;
                insideSince = Double.NaN;
                outside = 0;
                clearlyOutside = 0;
            }
            beforeBeyond = beyond;
            beforeAt = time;
            if (!learning) {
                shown = line;
            } else if (Double.isNaN(off)) {
                // The moment before the line says what is missing keeps the colour the card has.
                shown = plain ? new Line(Level.OFF_TARGET, line.text, line.detail) : line;
            } else if (on) {
                shown = new Line(Level.WORKING, "on target, " + line.text, line.detail);
            } else {
                share(off * 100, plain, time);
                // The numbers printed can be equal while the reading is off: then there is no share to give.
                String far = share == 0 ? "" : com.rusefi.autotune.Limits.number(Math.abs(share)) + " % " + (share < 0 ? "rich, "
                    : "lean, ");
                shown = new Line(Level.OFF_TARGET, far + line.text, line.detail);
            }
            return shown;
        }

        /** Whole numbers from 1 % up, one decimal below; at once on a card that turns plain. */
        private void share(double percent, boolean plain, double time) {
            double next = Math.abs(percent) < 0.95 ? Math.rint(percent * 10) / 10 : Math.rint(percent);
            shareSince = next == share ? Double.NaN : since(shareSince, time);
            if (!plain || !(time >= shareAt) || time - shareSince >= SHARE_SECONDS - 1e-9
                    || Math.abs(percent - share) >= 1 && time - shareAt >= SHARE_SECONDS - 1e-9) {
                share = next;
                shareSince = Double.NaN;
                shareAt = time;
            }
        }

        private static double since(double since, double time) {
            return Double.isNaN(since) || time < since ? time : since;
        }

        /** What the card says now; null before the first line. */
        @Nullable
        Line shown() {
            return shown;
        }
    }
}
