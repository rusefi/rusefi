package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

/**
 * What one cell target box draws between the live frames, on the display's clock: the crosshair carried to each paint
 * at the box's own averaged point ({@link VeSteadyAim.Drawn}), the picture in the field sliding to a neighbouring cell
 * when the cell shown changes, and the words under the box calmed. Display only and Swing-free: the cell shown is the
 * steadied aim's ({@link VeSteadyAim}), frame for frame, and nothing that decides a reading's weight, a cell's change or
 * a write reads anything here.
 * <ul>
 * <li>The crosshair's place is kept in table positions. The frames' clock is put on the display's by the smallest
 * delay a frame came with, so the averaged point is drawn where it is now; a new frame that changes where it goes is
 * taken over within {@link #CATCH_SECONDS}, so it never jumps when a batch of frames comes.</li>
 * <li>A change of the shown cell to a neighbour (also a diagonal one) slides the field's picture there in
 * {@link #SLIDE_SECONDS}, so the crosshair crosses the field's edge in one movement; a change of more cells at once, of
 * the axes or after a pause snaps there.</li>
 * <li>The words that say where the point is against the cell change only once new words held {@link #WORDS_HOLD} and
 * at most every {@link #WORDS_GAP}; the offsets line is rounded ({@link VeCellAim.Axis#offsetStep}) and refreshed at
 * most every {@link #OFFSETS_GAP}. A new cell updates both at once, and so do words for a point past the cell's edge or
 * outside the table.</li>
 * </ul>
 */
final class VeCalmAim {
    /** Time the field's picture takes to slide to a neighbouring cell. */
    static final double SLIDE_SECONDS = 0.25;
    /** New words show once they held this long, and at most every {@link #WORDS_GAP}. */
    static final double WORDS_HOLD = 0.3;
    static final double WORDS_GAP = 0.5;
    /**
     * The offsets line is refreshed at most this often. Longer than {@link #WORDS_GAP}: the line also changes at once
     * with every new cell and every point that leaves it, and on a real dyno run those alone are about 2.5 a second.
     */
    static final double OFFSETS_GAP = 0.7;
    /** Time constant at which the crosshair takes over where a new frame says it goes. */
    static final double CATCH_SECONDS = 0.08;
    /**
     * Seconds a second the delay of the frames' clock may grow by: the smallest delay seen counts, and creeps up only
     * this slowly, so one late batch does not move the crosshair back.
     */
    static final double DELAY_CREEP = 0.02;

    @Nullable
    private VeSteadyAim.Drawn drawn;
    /** The display's time less the frames' time of the freshest frame seen. */
    private double delay;
    private double receivedAt;
    /** Where the crosshair was against where the new frame said, at {@link #receivedAt}; it fades out. */
    private double catchX;
    private double catchY;

    /** The cell shown, its axes, and the slide toward it. */
    @Nullable
    private VeCellAim cell;
    private double fromX;
    private double fromY;
    private double slideAt = Double.NaN;
    private int previousColumn;
    private int previousRow;

    /** The aim whose words show, the newest aim, and the words waiting to show. */
    private VeCellAim words = VeCellAim.NONE;
    @Nullable
    private String pending;
    private double pendingSince;
    private double wordsAt;
    private String offsets = "";
    private double offsetsAt;
    private VeCellAim latest = VeCellAim.NONE;

    /** The box shows this target now. */
    void show(VeCellTarget.Target target, double now) {
        VeCellAim aim = target.aim;
        VeSteadyAim.Drawn next = target.drawn;
        if (!aim.hasPoint() || next == null) {
            clear(aim);
            return;
        }
        boolean sameRun = drawn != null && cell != null && next.run == drawn.run && next.rpmAxis.equals(drawn.rpmAxis)
            && next.loadAxis.equals(drawn.loadAxis) && aim.xAxis.equals(cell.xAxis) && aim.yAxis.equals(cell.yAxis);
        if (!next.equals(drawn)) {
            double[] before = sameRun ? point(now) : null;
            delay = sameRun ? Math.min(delay + Math.max(0, now - receivedAt) * DELAY_CREEP, now - next.time)
                : now - next.time;
            drawn = next;
            receivedAt = now;
            catchX = 0;
            catchY = 0;
            double[] after = before == null ? null : point(now);
            if (before != null && after != null) {
                catchX = before[0] - after[0];
                catchY = before[1] - after[1];
            }
        }
        if (!sameRun) {
            slideAt = Double.NaN;
        } else if (aim.column() != cell.column() || aim.row() != cell.row()) {
            if (Math.max(Math.abs(aim.column() - cell.column()), Math.abs(aim.row() - cell.row())) == 1) {
                double[] view = view(now);
                fromX = view[0];
                fromY = view[1];
                slideAt = now;
                previousColumn = cell.column();
                previousRow = cell.row();
            } else {
                slideAt = Double.NaN;
            }
        }
        boolean newCell = cell == null || !sameRun || aim.column() != cell.column() || aim.row() != cell.row();
        cell = aim;
        latest = aim;
        calm(aim, now, newCell);
    }

    /** Words that held long enough show; true when the words or the offsets changed. */
    boolean tick(double now) {
        if (cell == null) {
            return false;
        }
        VeCellAim before = words;
        String offsetsBefore = offsets;
        calm(latest, now, false);
        return !before.stateText().equals(words.stateText()) || !offsetsBefore.equals(offsets);
    }

    /** The crosshair glides or the picture slides at this time. */
    boolean moving(double now) {
        if (drawn == null || cell == null) {
            return false;
        }
        double fade = fade(now);
        return sliding(now) || !drawn.settled(now - delay)
            || Math.abs(catchX * fade) >= VeSteadyAim.Drawn.SETTLED_BINS
            || Math.abs(catchY * fade) >= VeSteadyAim.Drawn.SETTLED_BINS;
    }

    /** The aim whose words, and whose colour, the box shows. */
    VeCellAim words() {
        return words;
    }

    /** The offsets line as the box shows it: rounded and calmed; empty without a point. */
    String offsets() {
        return offsets;
    }

    /**
     * The crosshair in bins from the middle of the field toward higher values, {RPM, load}; null without a live point.
     */
    @Nullable
    double[] crosshair(double now) {
        double[] point = point(now);
        if (point == null || cell == null) {
            return null;
        }
        double[] view = view(now);
        return new double[]{(point[0] - view[0]) * cell.xAxis.direction(),
            (point[1] - view[1]) * cell.yAxis.direction()};
    }

    /** The shown cell's centre in bins from the middle of the field toward higher values: 0 once the slide ended. */
    double[] shift(double now) {
        if (cell == null) {
            return new double[2];
        }
        double[] view = view(now);
        return new double[]{(cell.column() - view[0]) * cell.xAxis.direction(),
            (cell.row() - view[1]) * cell.yAxis.direction()};
    }

    /** While the picture slides, the centre of the cell it slides from, as {@link #shift}; else null. */
    @Nullable
    double[] previousShift(double now) {
        if (cell == null || !sliding(now)) {
            return null;
        }
        double[] view = view(now);
        return new double[]{(previousColumn - view[0]) * cell.xAxis.direction(),
            (previousRow - view[1]) * cell.yAxis.direction()};
    }

    private void clear(VeCellAim aim) {
        drawn = null;
        cell = null;
        slideAt = Double.NaN;
        words = aim;
        latest = aim;
        pending = null;
        offsets = VeCellTarget.offsetsLine(aim);
    }

    private boolean sliding(double now) {
        return !Double.isNaN(slideAt) && now - slideAt < SLIDE_SECONDS;
    }

    /** The field's middle in table positions, {column, row}. */
    private double[] view(double now) {
        if (!sliding(now)) {
            return new double[]{cell.column(), cell.row()};
        }
        double share = Math.max(0, (now - slideAt) / SLIDE_SECONDS);
        return new double[]{fromX + (cell.column() - fromX) * share, fromY + (cell.row() - fromY) * share};
    }

    private double fade(double now) {
        return Math.exp(-Math.max(0, now - receivedAt) / CATCH_SECONDS);
    }

    /** The crosshair's place in table positions, {column, row}. */
    @Nullable
    private double[] point(double now) {
        if (drawn == null) {
            return null;
        }
        double[] at = drawn.at(now - delay);
        if (at == null) {
            return null;
        }
        double fade = fade(now);
        return new double[]{at[0] + catchX * fade, at[1] + catchY * fade};
    }

    /** The point is past the cell's edge, or outside the table: such words never wait. */
    static boolean leaving(VeCellAim aim) {
        return aim.hasPoint() && (aim.outside() || Math.abs(aim.dx()) > 0.5 || Math.abs(aim.dy()) > 0.5);
    }

    private void calm(VeCellAim aim, double now, boolean newCell) {
        String want = aim.stateText();
        // Words that say where a point past the cell's edge is never wait, and the offsets come with them.
        boolean left = leaving(aim) && !want.equals(words.stateText());
        if (newCell || !words.hasPoint() || left) {
            words = aim;
            wordsAt = now;
            pending = null;
        } else if (want.equals(words.stateText())) {
            words = aim;
            pending = null;
        } else {
            if (!want.equals(pending)) {
                pending = want;
                pendingSince = now;
            }
            if (now - pendingSince >= WORDS_HOLD - 1e-9 && now - wordsAt >= WORDS_GAP - 1e-9) {
                words = aim;
                wordsAt = now;
                pending = null;
            }
        }
        if (newCell || left || offsets.isEmpty() || now - offsetsAt >= OFFSETS_GAP - 1e-9) {
            offsets = rounded(aim);
            offsetsAt = now;
        }
    }

    /** "+60 rpm, -2.5 kPa from the cell": the offsets rounded to the axes' steps, never a signed zero. */
    static String rounded(VeCellAim aim) {
        if (!aim.hasPoint()) {
            return "";
        }
        double rpm = Math.rint(aim.rpmOffset() / aim.xAxis.offsetStep()) * aim.xAxis.offsetStep();
        double load = Math.rint(aim.loadOffset() / aim.yAxis.offsetStep()) * aim.yAxis.offsetStep();
        return aim.xAxis.offset(rpm) + ", " + aim.yAxis.offset(load) + " from the cell";
    }
}
