package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

import java.util.Objects;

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
        /** It learns. */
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
}
