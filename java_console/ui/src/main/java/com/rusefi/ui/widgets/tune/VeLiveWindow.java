package com.rusefi.ui.widgets.tune;

import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The window that asks once before live tuning writes to the running engine, and its other questions. */
final class VeLiveWindow {
    static final String TITLE = "Live VE tuning";
    static final String START = "Start live tuning";
    static final String CANCEL = "Cancel";
    static final String CONTINUE = "Start anyway";
    /**
     * [tag:ve_trim_load] Stored trims that are all zero never prove their load, so the power cycle helps only when
     * some are not.
     */
    static final String UNPROVEN = "The ECU could not load its stored learned trims when it started, probably "
        + "because USB held the SD card, so the console cannot tell whether it still loads them later, when USB is "
        + "unplugged, on top of the VE. If some stored trims are not zero: unplug USB, switch the ignition off and on, "
        + "wait 10 seconds and plug USB in again; then they load and show. If they are all zero, as after cleared "
        + "trims were saved, that cannot show anything: start anyway. Starting anyway accepts that stored trims that "
        + "load later count on top of the VE until they are cleared.";
    /**
     * [tag:ve_trim_load] {@link #UNPROVEN} for a live Start that owes no move: the session counts what it reads, so a
     * late load counts only from then on.
     */
    static final String LIVE_UNPROVEN = "The ECU could not load its stored learned trims when it started, probably "
        + "because USB held the SD card, so they may still load later, when USB is unplugged. Live tuning counts the "
        + "trims it reads, so a trim that loads later counts only from then on: where live tuning took fuel out "
        + "before, that cell can then run short by that trim. If some stored trims are not zero: unplug USB, switch "
        + "the ignition off and on, wait 10 seconds and plug USB in again; then they load and show. If they are all "
        + "zero, as after cleared trims were saved, that cannot show anything: start anyway.";

    private VeLiveWindow() {
    }

    /** Asks which tables to tune live; null when the user cancels. */
    interface Chooser {
        @Nullable
        boolean[] choose(Component parent, List<String> tables, boolean[] initial, String text);
    }

    /** Asks a question whose safe answer is no; true only when the user picks the risky option. */
    interface Confirm {
        boolean confirm(Component parent, String text);
    }

    /** A lean cylinder's sentence: more fuel, and in the warning rows the advice to back off. */
    static String leanKeepsFuel(@Nullable String warningLoad) {
        return "A cylinder that runs lean keeps getting more fuel; " + VeLimits.warningFrom(warningLoad)
            + " you are told to back off the throttle.";
    }

    /** [tag:ve_warning_rows_text] With the default limits and no table. */
    static final String LEAN_KEEPS_FUEL = leanKeepsFuel(VeLimits.warningLoad(null, VeLimits.DEFAULTS));

    /**
     * [tag:ve_warning_rows_text] The Start window's text with the lean sentence naming this table's warning rows.
     */
    static String withWarningLoad(String text, @Nullable String warningLoad) {
        return text.replace(LEAN_KEEPS_FUEL, leanKeepsFuel(warningLoad));
    }

    /** The limits paragraph's last sentence. */
    static final String LOCKED_NEVER_WRITTEN = " Locked cells are never written.";

    /**
     * [tag:ve_lug_filter] The Start window's text with the lugging filter's sentence ({@link VeAutotune#lugSentence})
     * after the limits; unchanged for an empty one.
     */
    static String withLugFilter(String text, String sentence) {
        return sentence.isEmpty() ? text : text.replace(LOCKED_NEVER_WRITTEN, LOCKED_NEVER_WRITTEN + " " + sentence);
    }

    /**
     * @param limits the limits in force for the session
     * @param highLoadFrom where high load starts, such as "from 80 kPa"
     * @param hasTrims the ECU has learned trims that are not zero: they stay and are counted
     * @param finishes that is an earlier move being finished, or its VE written again after an Undo
     * @param trimsLearn the ECU keeps learning trims during the session
     * @param closedLoopOn closed loop keeps correcting during writes (the tuning detector is off)
     */
    static String text(VeLimits limits, String highLoadFrom, boolean hasTrims, boolean finishes, boolean trimsLearn,
                       boolean closedLoopOn) {
        return text(limits, highLoadFrom, hasTrims ? Trims.LEARNED : Trims.NONE, false, finishes, trimsLearn,
            closedLoopOn, "");
    }

    /** What the Start window knows about the ECU's learned trims ([tag:ve_trim_floor]). */
    enum Trims {
        /** The ECU adds none, or the ones it adds are all zero. */
        NONE,
        /** The ECU adds learned trims that are not zero. */
        LEARNED,
        /** The ECU adds its trims, but they could not be read at Start (a failed read, or still loading). */
        UNREAD
    }

    /** The Start window's sentence while the ECU has learned trims ([tag:ve_trim_floor]). */
    static final String TRIMS_STAY = "The ECU has learned trims. They stay and are counted: nothing is moved, and the "
        + "engine can keep running.";
    /** ... while the ECU learns them: it gives a trim back as the VE comes down. */
    static final String TRIMS_FOLLOW = "Where a trim already takes fuel out, live tuning takes out "
        + VeTrimFloor.MORE_TEXT + " and then waits for the ECU to give the trim back. In the top load row, the top RPM "
        + "column and on closed throttle (engine braking) the ECU does not give it back, so those cells stay up to "
        + "that much ahead of the trim.";
    /** ... while the ECU does not learn them. */
    static final String TRIMS_STUCK = "Where a trim already takes fuel out, live tuning takes out "
        + VeTrimFloor.MORE_TEXT + ". The ECU does not learn trims with this tune, so those cells stay there until the "
        + "trims are moved with the engine stopped.";
    /**
     * [tag:ve_keep_armed_learns_no_trims] ... while the tune lets the ECU learn them, but the session keeps its suspend
     * armed: it learns none during the session, and live tuning stays one step ahead by the owner's decision. After
     * Stop the firmware gives a trim back slowly (default_fuel.cpp: short-term trim at most 5 % with a 30 s time
     * constant, long-term 300 s at cruise, 3000 s at idle), so the lean or rich running lasts minutes past Stop where the
     * engine runs in those cells, longer where it does not. A trim that adds fuel stays on top of a VE live tuning
     * brought to the measured value ([tag:ve_trim_floor]: the factor counts no trim), so those cells run rich by it
     * until the long-term trim has learned it back toward the short-term trim (long_term_fuel_trim.cpp); above the
     * short-term trim's limit (5 % by default) that is the only way it goes, at 300 s at cruise and, with the default
     * trim settings, 3000 s at idle.
     */
    static final String TRIMS_KEPT = "Where a trim already takes fuel out, live tuning takes out "
        + VeTrimFloor.MORE_TEXT + ". The ECU learns no trims during the session, so those cells can run up to that "
        + "much lean until its closed loop and trims have caught up after Stop. That can take a few minutes of riding "
        + "in those cells. Where a trim adds fuel, those cells run rich by that trim until the ECU has taken it back. "
        + "Above the short-term trim limit (5 % by default) that takes longer: at idle, with the default trim settings, "
        + "up to an hour.";
    /** What to do about trims learned on the road, before any session on this connection. */
    static final String TRIMS_ROAD = "If these trims were learned on the road and not on this dyno: press Cancel, "
        + "stop the engine and use " + VeAutotunePane.MOVE_TRIMS_BUTTON + " first.";
    /** ... after a session on this connection: the trims are then mostly the ECU's answer to live tuning. */
    static final String TRIMS_LEAVE = "Leave the trims learned during live tuning where they are: live tuning counts "
        + "them.";
    /** The ECU adds trims, but they could not be read at Start. */
    static final String TRIMS_UNREAD = "The ECU's learned trims could not be read yet: live tuning only adds fuel "
        + "until they are. They stay where they are and are counted; nothing is moved.";
    /**
     * [tag:ve_lean_rescue] The same three while old trims that starve a cylinder are cleared during the session
     * ({@link #CLEARS_TRIMS} follows them in the same paragraph).
     */
    static final String TRIMS_STAY_CLEARED = "The ECU has learned trims. They are counted, and the engine can keep "
        + "running.";
    static final String TRIMS_STUCK_CLEARED = "Where a trim already takes fuel out, live tuning takes out "
        + VeTrimFloor.MORE_TEXT + ". The ECU does not learn trims with this tune, so those cells stay there until the "
        + "trims are moved with the engine stopped, or until live tuning clears them as follows.";
    static final String TRIMS_UNREAD_CLEARED = "The ECU's learned trims could not be read yet: live tuning only adds "
        + "fuel until they are. They are counted.";

    /** Where the ECU keeps its learned trims, against the VE tables' load ([tag:ve_trim_other_load]). */
    enum TrimLoad {
        /** On the VE's own load: a trim cell is the VE cell with the same index. */
        VE,
        /** On another load (a VE override); the INI reports the trim the ECU applies at each reading. */
        OTHER,
        /** On another load, and the INI does not report the trim the ECU applies: live tuning only adds fuel. */
        OTHER_UNCOUNTED
    }

    /**
     * [tag:ve_trim_other_load] {@link #TRIMS_FOLLOW} under a VE override: the rows and columns where the firmware does
     * not learn are those of the trims' own load, not of the VE table.
     */
    static final String TRIMS_FOLLOW_OTHER_LOAD = "Where a trim already takes fuel out, live tuning takes out "
        + VeTrimFloor.MORE_TEXT + " and then waits for the ECU to give the trim back. Where the ECU does not learn, as "
        + "on closed throttle (engine braking), those cells stay up to that much ahead of the trim.";
    /** [tag:ve_trim_other_load] {@link #TRIMS_STUCK} under a VE override, where Move trims refuses. */
    static final String TRIMS_STUCK_OTHER_LOAD = "Where a trim already takes fuel out, live tuning takes out "
        + VeTrimFloor.MORE_TEXT + ". The ECU does not learn trims with this tune, so those cells stay up to that much "
        + "ahead of the trim.";
    /** [tag:ve_trim_other_load] In place of {@link #TRIMS_ROAD} under a VE override, where Move trims refuses. */
    static final String TRIMS_ROAD_OTHER_LOAD = "Your tune uses a VE override, so the VE table and the learned trims use "
        + "different loads, and the trims cannot be moved into the VE. Live tuning counts the trim the ECU applies at "
        + "each reading.";
    /** [tag:ve_trim_other_load] {@link #TRIMS_UNREAD} under a VE override: no read is needed. */
    static final String TRIMS_UNREAD_OTHER_LOAD = "The ECU's learned trims could not be read. Your tune uses a VE "
        + "override, so live tuning does not need them: it counts the trim the ECU applies at each reading. They stay "
        + "where they are; nothing is moved.";
    /** [tag:ve_trim_other_load] The trims paragraph where nothing can count the trims. */
    static final String TRIMS_OTHER_LOAD_UNCOUNTED = "Your tune uses a VE override, so the VE table and the learned trims "
        + "use different loads, and this firmware does not show which trim the ECU applies. So live tuning only adds "
        + "fuel and takes none out. The trims stay where they are; nothing is moved.";

    /**
     * @param enrichment the sentence about the tune's temperature enrichment that live tuning keeps on top
     *                   ([tag:ve_effective_target]), or empty when there is none
     */
    static String text(VeLimits limits, String highLoadFrom, boolean hasTrims, boolean finishes, boolean trimsLearn,
                       boolean closedLoopOn, String enrichment) {
        return text(limits, highLoadFrom, hasTrims ? Trims.LEARNED : Trims.NONE, false, finishes, trimsLearn,
            closedLoopOn, enrichment);
    }

    /**
     * @param trims what Start read of the ECU's learned trims
     * @param sessionRan a live session ran on this connection, so the trims there may be the ECU's answer to it
     */
    static String text(VeLimits limits, String highLoadFrom, Trims trims, boolean sessionRan, boolean finishes,
                       boolean trimsLearn, boolean closedLoopOn, String enrichment) {
        return text(limits, highLoadFrom, trims, sessionRan, finishes, trimsLearn, closedLoopOn, false, enrichment);
    }

    /** Closed loop keeps correcting during writes: what is true, no advice ("Suspend corrections ..." is off). */
    static final String CLOSED_LOOP_ON = "Closed loop keeps correcting while live tuning writes (\"Suspend corrections "
        + "after VE edits\" is off). Live tuning counts the ECU's short-term and long-term corrections in what it "
        + "measures.";
    /**
     * Details, where no session keeps the suspend armed (a remote session): after "give fuel back slowly", the
     * rich-only trim clear needs 20 s without a change ([tag:ve_lean_rescue]).
     */
    static final String NOT_CLEARED = " and old trims are not cleared while changes come less than 20 s apart";
    /** Details, where no session keeps the suspend armed: the tuning detector's closed loop off after every change. */
    static final String CORRECTIONS_PAUSED = "After every change the ECU turns off closed loop and its trim learning "
        + "for 20 seconds (\"Suspend corrections after VE edits\" is on), so its trims give fuel back slowly";
    /**
     * [tag:ve_keep_armed] How live tuning keeps them off when it has nothing to write: every
     * {@link VeKeepArmed#KEEP_ARMED_SECONDS}.
     */
    static final String KEEPS_SENDING = " To keep them off, live tuning sends one rear VE cell again, unchanged, every "
        + "5 seconds when it has nothing else to send.";
    /** {@link #KEEPS_SENDING} where the setting turns off one thing in the tune. */
    static final String KEEPS_SENDING_ONE = " To keep it off, live tuning sends one rear VE cell again, unchanged, every "
        + "5 seconds when it has nothing else to send.";
    static final String GENTLE_THROTTLE = " Open the throttle gently: no snap throttle at load.";

    /**
     * [tag:ve_keep_armed] What the tune's "Suspend corrections after VE edits" turns off in this tune: only what the
     * tune has on, and only where the INI has the setting. Learning counts only with closed loop on.
     */
    static final class Suspended {
        /** The tune's accel enrichment is one the ECU suspends. */
        final boolean ae;
        final boolean closedLoop;
        /** Closed loop's trim learning ({@code ltft_enabled}). */
        final boolean learning;
        /** The overrun fuel cut ({@code coastingFuelCutEnabled}). */
        final boolean overrunCut;

        Suspended(boolean ae, boolean closedLoop, boolean learning, boolean overrunCut) {
            this.ae = ae;
            this.closedLoop = closedLoop;
            this.learning = closedLoop && learning;
            this.overrunCut = overrunCut;
        }

        /** Nothing the setting turns off is on in the tune. */
        boolean none() {
            return !ae && !closedLoop && !overrunCut;
        }

        /** What it turns off, such as "accel enrichment, closed loop and the overrun fuel cut". */
        String list() {
            List<String> names = new ArrayList<>();
            if (ae) {
                names.add("accel enrichment");
            }
            if (closedLoop) {
                names.add("closed loop");
            }
            if (learning) {
                names.add("trim learning");
            }
            if (overrunCut) {
                names.add("the overrun fuel cut");
            }
            int last = names.size() - 1;
            return last <= 0 ? String.join("", names)
                : String.join(", ", names.subList(0, last)) + " and " + names.get(last);
        }

        /** It turns off one thing in the tune. */
        boolean one() {
            return !list().contains(" and ");
        }

        /** The list as a sentence's subject, with its verb: "Accel enrichment stays" or "... and ... stay". */
        String subject(String one, String more) {
            String list = list();
            return Character.toUpperCase(list.charAt(0)) + list.substring(1) + " " + (one() ? one : more);
        }
    }

    /**
     * [tag:ve_keep_armed_learns_no_trims] Details, the trim clear's line where closed loop is off in the tune: the clear
     * needs the ECU's closed loop correcting, whatever the tuning detector does.
     */
    static final String CLEAR_OFF_NO_CLOSED_LOOP = "Off: closed loop is off in the tune. The clear needs closed loop, "
        + "so no old trim is cleared.";
    /**
     * [tag:ve_keep_armed_learns_no_trims] Details, the trim clear's line in a tune with closed loop on where a session
     * keeps the suspend armed: the clear needs closed loop, which the kept suspend holds off from Start to Stop. The
     * clear runs only while live tuning writes, so it never runs.
     */
    static final String CLEAR_OFF_KEPT = "Off: \"Suspend corrections after VE edits\" is on, so the ECU's closed loop "
        + "stays off from Start to Stop. The clear needs closed loop, so no old trim is cleared.";

    /**
     * [tag:ve_keep_armed_learns_no_trims] After the kept suspend ends the firmware's short-term trim takes up the value
     * each region had when the suspend began (closed_loop_fuel.cpp: while suspended
     * {@code ShortTermFuelTrim::getCorrection} returns 1.0 and leaves the cells as they are), at once for every cell of
     * the region, and then corrects with its 30 s time constant within the tune's limits (default_fuel.cpp: 5 % each
     * way), but only while its learning gates are open (AFR in range, no cut, no accel), so "usually". The session
     * measured and wrote every cell with no short-term trim applied. It follows {@link #GENTLE_THROTTLE}, which stays
     * next to the sentence about the re-sent cell.
     */
    static final String STFT_AFTER_STOP = " After Stop the ECU's short-term trim comes back at its old value. Until its "
        + "closed loop has corrected it, usually a minute or two, the engine can run leaner or richer by that value, at "
        + "most by the tune's short-term trim limit (5 % by default).";

    /** [tag:ve_keep_armed] The setting is on, but nothing it turns off is on in the tune. */
    static final String NOTHING_KEPT_OFF = "\"Suspend corrections after VE edits\" is on, but nothing it turns off is on "
        + "in this tune.";

    /**
     * [tag:ve_keep_armed] What the tune's "Suspend corrections after VE edits" does while live tuning keeps it armed,
     * for the Start window and Details.
     * @param clearsTrims old trims that starve a cylinder would be cleared ([tag:ve_lean_rescue])
     */
    static String keptOff(Suspended off, boolean clearsTrims) {
        if (off.none()) {
            return NOTHING_KEPT_OFF;
        }
        return "From Start until about 20 seconds after Stop, the ECU keeps " + off.list() + " off (\"Suspend "
            + "corrections after VE edits\" is on)" + (off.learning ? ", so its learned trims stay as they are" : "")
            + (off.closedLoop && clearsTrims ? (off.learning ? " and" : ", so") + " old trims are not cleared during "
            + "the session" : "") + "." + (off.one() ? KEEPS_SENDING_ONE : KEEPS_SENDING)
            + (off.ae ? GENTLE_THROTTLE : "") + (off.closedLoop ? STFT_AFTER_STOP : "");
    }

    /**
     * [tag:ve_keep_armed] The status line's part while the ECU took a write to the rear table within the last 20 s;
     * empty where nothing the setting turns off is on.
     */
    static String keptOffShort(Suspended off) {
        return off.none() ? "" : off.subject("stays", "stay") + " off until about 20 s after Stop"
            + (off.ae ? ": open the throttle gently." : ".");
    }

    /**
     * [tag:ve_keep_armed] The status line's part while the ECU took no write to the rear table for more than 20 s, or
     * none since Start; empty where nothing the setting turns off is on.
     * @param seconds since the newest write to the rear table the ECU took; NaN for none since Start
     */
    static String notReached(Suspended off, double seconds) {
        if (off.none()) {
            return "";
        }
        return "Live tuning has not reached the ECU's rear VE table " + (Double.isNaN(seconds) ? "since Start"
            : String.format(Locale.ROOT, "for %.0f s", Math.floor(seconds))) + ", so " + off.list() + " may be "
            + (Double.isNaN(seconds) ? "on." : "back on.");
    }

    /**
     * [tag:ve_keep_armed_after_stop] The status line's part while the session cannot send (a lost link, the engine
     * stopped) and the ECU took a rear-table write within the last 20 s: the suspend then ends about 20 s after that
     * write, whatever Stop does. Empty where nothing the setting turns off is on.
     */
    static String offForNow(Suspended off) {
        return off.none() ? "" : off.subject("is", "are") + " off for now" + (off.ae ? ": open the throttle gently."
            : ".");
    }

    /** [tag:ve_keep_armed] The status line's part after Stop; empty where nothing the setting turns off is on. */
    static String comeBack(Suspended off) {
        return off.none() ? "" : off.subject("comes", "come") + " back within about 20 s after Stop.";
    }

    /**
     * [tag:ve_keep_armed_after_stop] The status line's part after a Restore that wrote the rear table: that write starts
     * the ECU's 20 s anew. Empty where nothing the setting turns off is on.
     */
    static String comeBackAfterRestore(Suspended off) {
        return off.none() ? "" : off.subject("comes", "come") + " back within about 20 s after the Restore.";
    }

    /** [tag:ve_lean_rescue] The rich-only trim clear, in one sentence. */
    static final String CLEARS_TRIMS = "Where the ECU's short-term trim keeps adding fuel over an old trim that takes "
        + "fuel out, live tuning sets the old trims there to 0 and asks the ECU to save them: this only ever adds fuel.";

    /**
     * @param clearsTrims old trims that starve a cylinder are cleared during the session ([tag:ve_lean_rescue])
     */
    static String text(VeLimits limits, String highLoadFrom, Trims trims, boolean sessionRan, boolean finishes,
                       boolean trimsLearn, boolean closedLoopOn, boolean clearsTrims, String enrichment) {
        return text(limits, highLoadFrom, trims, sessionRan, finishes, trimsLearn, closedLoopOn, clearsTrims, null,
            false, enrichment);
    }

    /**
     * How often VE is written ([tag:ve_high_load_addition_now]): fuel added at high load as soon as it is due, the
     * session's other decisions one write at most every second.
     */
    static final String WRITES_SECOND_APART = "The VE tables in the ECU change while the engine runs. Whenever a cell "
        + "has enough steady data, its new VE goes to the ECU (not burned): fuel is added at high load as soon as a "
        + "cell needs it; every other change goes out at most once a second. Hold a cell or do pulls; the cells follow "
        + "by themselves.";

    /**
     * @param kept [tag:ve_keep_armed] what the session keeps off from Start to Stop; null where it keeps nothing armed
     * @param learnsAfterStop [tag:ve_keep_armed_learns_no_trims] the tune lets the ECU learn trims, and only the kept
     *                        suspend holds that off until after Stop
     */
    static String text(VeLimits limits, String highLoadFrom, Trims trims, boolean sessionRan, boolean finishes,
                       boolean trimsLearn, boolean closedLoopOn, boolean clearsTrims, @Nullable Suspended kept,
                       boolean learnsAfterStop, String enrichment) {
        return text(limits, highLoadFrom, trims, sessionRan, finishes, trimsLearn, closedLoopOn, clearsTrims, kept,
            learnsAfterStop, TrimLoad.VE, enrichment);
    }

    /** @param load [tag:ve_trim_other_load] where the ECU keeps its trims, against the VE's load */
    static String text(VeLimits limits, String highLoadFrom, Trims trims, boolean sessionRan, boolean finishes,
                       boolean trimsLearn, boolean closedLoopOn, boolean clearsTrims, @Nullable Suspended kept,
                       boolean learnsAfterStop, TrimLoad load, String enrichment) {
        boolean keptArmed = kept != null;
        // [tag:ve_keep_armed] A kept session clears no old trims: the clear needs closed loop, which stays off.
        boolean clears = clearsTrims && !keptArmed;
        boolean other = load != TrimLoad.VE;
        String follow = other ? TRIMS_FOLLOW_OTHER_LOAD : TRIMS_FOLLOW;
        String stuck = learnsAfterStop ? TRIMS_KEPT : clears ? TRIMS_STUCK_CLEARED : other ? TRIMS_STUCK_OTHER_LOAD
            : TRIMS_STUCK;
        List<String> parts = new ArrayList<>();
        parts.add(WRITES_SECOND_APART);
        // What happens to the ECU's trims comes second, so that it shows without scrolling also at 150 %.
        if (finishes) {
            parts.add("Start first finishes an earlier move of the learned trims into the VE. The engine must be "
                + "stopped meanwhile (a few seconds). Live writing begins as soon as data comes after that."
                + (trimsLearn ? " Press " + TuningToolbarWidget.BURN + " in Tuning before switching the ignition off: "
                + "the ECU may save the cleared trims by itself, and the VE burned before has no trims in it." : ""));
        } else if (load == TrimLoad.OTHER_UNCOUNTED) {
            // [tag:ve_trim_other_load] Nothing counts the trims: whatever they are, no fuel is taken out.
            parts.add(TRIMS_OTHER_LOAD_UNCOUNTED);
        } else if (trims == Trims.LEARNED) {
            String road = sessionRan ? TRIMS_LEAVE : other ? TRIMS_ROAD_OTHER_LOAD : TRIMS_ROAD;
            parts.add(clears
                ? TRIMS_STAY_CLEARED + " " + (trimsLearn ? follow : stuck) + " " + CLEARS_TRIMS + " " + road
                : TRIMS_STAY + " " + (trimsLearn ? follow : stuck) + " " + road);
        } else if (trims == Trims.UNREAD) {
            parts.add(clears
                ? TRIMS_UNREAD_CLEARED + " " + (trimsLearn ? follow : stuck) + " " + CLEARS_TRIMS
                : (other ? TRIMS_UNREAD_OTHER_LOAD : TRIMS_UNREAD) + " " + (trimsLearn ? follow : stuck));
        }
        // The clear's sentence stands once, in the paragraph about the trims where there is one.
        boolean clearsSaid = clears && !finishes && trims != Trims.NONE && load != TrimLoad.OTHER_UNCOUNTED;
        boolean highLoad = limits.namesHighLoad();
        parts.add("Limits in force (set under \"" + VeLimitsPanel.TITLE + "\"): each change of a "
            + "cell's fuel is at most " + limits.stepText() + ". Over one session a cell's fuel moves at most "
            + limits.sessionText() + " from the fuel at Start." + (highLoad ? " High load: " + highLoadFrom + "."
            : "") + LOCKED_NEVER_WRITTEN);
        // [tag:ve_reversion_adds_fuel] Exhaust reversion is no hold against adding fuel at high load. screen-5: where
        // the limits name no high load, this paragraph says where it starts.
        parts.add(String.format(Locale.ROOT, "An exhaust leak or exhaust reversion reads as false lean, so a high-load "
                + "cell %scan get up to %s "
                + "%% richer per update and %s %% richer per session from a false reading. Check the exhaust for leaks.",
            highLoad ? "" : "(" + highLoadFrom + ") ",
            VeLimits.number(limits.percent(VeLimits.Setting.STEP_RICHER_HIGH_LOAD)),
            VeLimits.number(limits.percent(VeLimits.Setting.SESSION_RICHER_HIGH_LOAD))));
        // [tag:ve_keep_armed] A kept session learns no trims: its own sentence says so.
        if (trimsLearn && !keptArmed && (finishes || trims == Trims.NONE) && load != TrimLoad.OTHER_UNCOUNTED) {
            parts.add(clears ? "The ECU keeps learning trims during the session. Live tuning counts them. "
                + CLEARS_TRIMS : "The ECU keeps learning trims during the session. Live tuning counts them and leaves "
                + "them in place.");
            clearsSaid = clears;
        }
        if (!enrichment.isEmpty()) {
            parts.add(enrichment);
        }
        parts.add(LEAN_KEEPS_FUEL);
        if (clears && !clearsSaid) {
            parts.add(CLEARS_TRIMS);
        }
        // [tag:ve_keep_armed] What the tune's "Suspend corrections after VE edits" turns off from Start until after
        // Stop; the setting is the tuner's. With the setting on, every session keeps the suspend armed: a rusEFI tune
        // always has its rear table (veTable) on the settings page, and a remote session is offered no live tuning.
        if (keptArmed) {
            parts.add(keptOff(kept, clearsTrims));
        }
        if (closedLoopOn) {
            parts.add(CLOSED_LOOP_ON);
        }
        parts.add("Nothing is burned. Burn to ECU in Tuning keeps the result; Restore starting VE puts the VE from Start "
            + "back. The whole session is one Undo step in Tuning. Stop ends writing at once. Live tuning goes on "
            + "while you work in other tabs; closing the console or this tab ends it.");
        return String.join("\n\n", parts);
    }

    static final Chooser DIALOG = (parent, tables, initial, text) -> {
        boolean[] chosen = initial.clone();
        // The title bar, the buttons and the borders take about this much of the screen's height.
        int usable = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds().height
            - com.formdev.flatlaf.util.UIScale.scale(170);
        JComponent panel = content(tables, chosen, text, usable);
        Object[] options = {START, CANCEL};
        int answer = JOptionPane.showOptionDialog(parent, panel, TITLE, JOptionPane.DEFAULT_OPTION,
            JOptionPane.WARNING_MESSAGE, null, options, CANCEL);
        return answer == 0 ? chosen : null;
    };

    /**
     * The tables to choose, then the text, which scrolls when the whole would be taller than {@code maxHeight}: the
     * check boxes and the window's buttons always stay on the screen.
     * @param chosen per table, updated as the boxes change
     */
    static JComponent content(List<String> tables, boolean[] chosen, String text, int maxHeight) {
        JPanel boxes = new JPanel();
        boxes.setLayout(new BoxLayout(boxes, BoxLayout.Y_AXIS));
        for (int i = 0; i < tables.size(); i++) {
            int index = i;
            JCheckBox box = new JCheckBox(tables.get(i), chosen[i]);
            box.addItemListener(e -> chosen[index] = box.isSelected());
            boxes.add(box);
        }
        boxes.add(Box.createVerticalStrut(8));
        JLabel label = new JLabel(html(text));
        JScrollPane scroll = new JScrollPane(label, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(label.getFontMetrics(label.getFont()).getHeight());
        Dimension size = label.getPreferredSize();
        int room = Math.max(4 * label.getFontMetrics(label.getFont()).getHeight(),
            maxHeight - boxes.getPreferredSize().height);
        if (size.height > room) {
            scroll.setPreferredSize(new Dimension(size.width + scroll.getVerticalScrollBar().getPreferredSize().width,
                room));
        }
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(boxes, BorderLayout.NORTH);
        panel.add(scroll, BorderLayout.CENTER);
        return panel;
    }

    static final String RESTORE = "Restore";

    /** Restore starting VE on a running engine that takes fuel out somewhere: Restore or Cancel, Cancel first. */
    static final Confirm RESTORE_DIALOG = (parent, text) -> {
        Object[] options = {RESTORE, CANCEL};
        return JOptionPane.showOptionDialog(parent, new JLabel(html(text)), TITLE, JOptionPane.DEFAULT_OPTION,
            JOptionPane.WARNING_MESSAGE, null, options, CANCEL) == 0;
    };

    /**
     * What Restore asks first, unless the engine is shown stopped, where it gives some cells less VE than the ECU runs.
     * @param running fresh live data shows the engine running; otherwise it is not shown stopped
     * @param trimsBack Restore writes the VE from before Start moved the learned trims, because the ECU holds them
     *                  again: they make up for the lower VE
     */
    static String restoreQuestion(int cells, double largestCut, boolean running, boolean trimsBack) {
        return String.format(Locale.ROOT, "%s Restoring gives %d %s less VE than the ECU runs now, up to %s %% less.%s "
                + "Restore?", running ? "The engine is running." : "Live data does not show the engine stopped.", cells,
            cells == 1 ? "cell" : "cells", VeLimits.number(Math.round(largestCut * 1000) / 10.0), trimsBack
                ? " The ECU holds the learned trims that Start moved into the VE again, and they make up for it." : "");
    }

    static final Confirm CONFIRM_DIALOG = (parent, text) -> {
        Object[] options = {CANCEL, CONTINUE};
        return JOptionPane.showOptionDialog(parent, new JLabel(html(text)), TITLE, JOptionPane.DEFAULT_OPTION,
            JOptionPane.WARNING_MESSAGE, null, options, CANCEL) == 1;
    };

    /** Paragraphs with space between them, 520 pixels wide; a number keeps its "%" on its line. */
    static String html(String text) {
        return "<html><div style='width:520px'><p>" + text.replace("&", "&amp;").replace("<", "&lt;")
            .replace(">", "&gt;").replace(" %", "&nbsp;%").replace("\n\n", "</p><p style='margin-top:6px'>")
            + "</p></div></html>";
    }
}
