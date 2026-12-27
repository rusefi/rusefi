package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.field.ArrayIniField;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * [tag:ve_keep_armed] Keeps the ECU's tuning detector ("Detect Tuning And Suspend", {@code isTuningDetectorEnabled})
 * suspending for a whole live session, as TunerStudio's tune analysis does by writing every 15 s. The firmware
 * (tunerstudio.cpp {@code onCalibrationWrite}, {@code isTuningVeNow}) restarts its 20 s whenever a write chunk touches
 * the VE, whether or not a byte changes: the rear table ({@code veTable}) on every firmware, and on a board whose
 * {@code isTouchingVe} covers it the front table as well. This class counts on the rear table only. While they run it
 * has no TPS/Lua accel enrichment, no closed loop, no trim learning and no overrun fuel cut. Live tuning writes only
 * cells that change, so once its cells are done the suspend would run out in the middle of a session.
 * <p>
 * Whenever no write that touched the rear table went to the ECU for {@link #KEEP_ARMED_SECONDS}, one cell of it is sent
 * again with exactly the bytes the console's copy of the ECU's RAM holds there ({@link VeApplySequence.Ecu#keepArmed}):
 * the first as soon as the session is live. It goes out only on a tick where the writer sends nothing, has nothing on
 * its way and no fuel to add, so it never makes fuel wait; a real write that comes while it waits for the link drops it.
 * It is not a VE change: it goes past Tuning (no edit, no undo step, no upload, no Burn advice) and past the session's
 * counts. This class only decides and keeps its clock; the writer calls it, the ECU sends.
 */
final class VeKeepArmed {
    /**
     * A write that touched the rear table this long ago is due again, a quarter of the ECU's 20 s: real uploads go
     * first, so three lost answers in a row around them still leave the 20 s whole.
     */
    static final double KEEP_ARMED_SECONDS = 5;
    /** A try the ECU did not take is tried again at the first tick at least this long after its answer. */
    static final double RETRY_SECONDS = 1;
    /**
     * [tag:ve_keep_armed_backs_off] After {@link #UNANSWERED_BEFORE_BACK_OFF} tries in a row without an answer, the next
     * try waits this long instead of {@link #RETRY_SECONDS}; it does not follow {@link #KEEP_ARMED_SECONDS}.
     */
    static final double BACK_OFF_SECONDS = 10;
    /** The firmware's suspend after a write that touches the VE ({@code isTuningVeNow}). */
    static final double SUSPEND_SECONDS = 20;
    /**
     * How long the link waits for the ECU's answer to one keep-armed write, in milliseconds, instead of the link's usual
     * 10 s: a lost answer then holds an upload queued behind it for at most this long plus one round trip, far inside
     * the writer's 10 s for the ECU to take a change. The ECU answers a 2-byte chunk write within milliseconds; the rest
     * is margin for a moment it is busy (a chunk write waits while the ECU saves to flash). The link drops pending bytes
     * only before it sends a request, so an answer that comes later would be read as the next request's answer:
     * without an answer in this time the link is put back in step before it is free ([tag:ve_keep_armed_in_step]).
     */
    static final int ANSWER_MILLIS = 500;
    /**
     * [tag:ve_keep_armed_in_step] How long, after {@link #ANSWER_MILLIS}, the link waits for the answer of the one
     * read that puts it back in step. On a healthy link a lost answer holds the link 0.5 s plus one round trip; an
     * answer that comes broken or split over the time-up, or a read the ECU answers with an error, holds it up to
     * 2.0 s, and so does a stalled link. Past 2.0 s the link is stalled as for any request of the console after its
     * time: an answer that comes later is left on the link.
     */
    static final int IN_STEP_MILLIS = 1500;
    /**
     * [tag:ve_keep_armed_backs_off] After this many tries in a row without an answer the next try waits
     * {@link #BACK_OFF_SECONDS} instead of {@link #RETRY_SECONDS}: an ECU that answers no keep-armed write gets one
     * try in ten seconds, not the link half a second in every second and a half. The rule is a count and nothing else:
     * twenty tries in a row take about half a minute, so an ECU that answers now and then never reaches it. Any answer
     * of the ECU starts the count anew: a keep-armed write it answered, taken or refused, and a write of the session
     * its RAM was seen to hold ({@link #took}). Twenty tries after such an answer come more than 20 s after it, so the
     * back-off cannot shorten a suspend that a taken write still holds.
     */
    static final int UNANSWERED_BEFORE_BACK_OFF = 20;

    /** What the ECU said to one keep-armed write that went out. */
    enum Answer {
        /** It answered OK: it took it. */
        TAKEN,
        /** It answered with an error. */
        REFUSED,
        /** No answer came. */
        UNANSWERED;

        /** The answer of a chunk write. */
        static Answer of(byte[] response) {
            return com.rusefi.binaryprotocol.IoHelper.checkResponseCode(response) && response.length == 1 ? TAKEN
                : REFUSED;
        }
    }

    /** The INI name of the rear table, which every firmware's {@code isTouchingVe} covers; a board's may cover more. */
    static final String REAR_TABLE = "veTable";

    /** What the writer cannot know itself, read fresh on every tick. */
    interface Facts {
        /**
         * The tune's "Detect Tuning And Suspend" is on and turns off something the tune has on; false where the INI has
         * no such setting.
         */
        boolean detectorOn();

        /** Fresh live data shows the engine running. */
        boolean engineRunning();

        /** No trim move, trim check or trim clear is using the link now. */
        default boolean linkFree() {
            return true;
        }
    }

    final Facts facts;
    /** The session's index of the rear table. */
    final int table;
    /** Where the cell sent sits on the main page, and its size. */
    final int offset;
    final int size;
    /** When the newest write that touched the rear table went out, or the newest keep-armed write the ECU took was sent. */
    private double touchedAt = Double.NEGATIVE_INFINITY;
    /** No try before this. */
    private double retryAt = Double.NEGATIVE_INFINITY;
    /** A keep-armed write is on its way; its answer is still due. */
    private boolean onItsWay;
    /** When the keep-armed write on its way was sent. */
    private double sentAt = Double.NaN;
    /** The last try was not taken: the next tick counts {@link #RETRY_SECONDS} from itself. */
    private boolean failed;
    /**
     * [tag:ve_keep_armed_backs_off] Tries in a row that got no answer; an answer, taken or refused, and a write of the
     * session the ECU took reset it, and a try that sent nothing leaves it as it is.
     */
    private int unanswered;
    /** Bumped whenever an answer still due must be ignored. */
    private int request;
    /**
     * The request that is still wanted, 0 for none: asked on the link's thread right before a write goes out, so a
     * request given up, or one a real write took the place of, is not sent even when it gets the link late.
     */
    private volatile int wanted;
    /**
     * [tag:ve_keep_armed] When the newest write that touched the rear table and that the ECU took went out: a write of
     * the session the ECU's RAM was seen to hold, or a keep-armed write it answered; NaN before. The evidence that the
     * suspend holds ({@link #SUSPEND_SECONDS} after it).
     */
    private double tookAt = Double.NaN;
    /** When the session started ({@link #started}), or else its first tick; NaN before. */
    private double firstTick = Double.NaN;
    /**
     * [tag:ve_keep_armed_after_stop] When the session stopped writing: Stop, Restore or an end of its own; NaN while it
     * writes or pauses.
     */
    private double endedAt = Double.NaN;
    /** [tag:ve_keep_armed_after_stop] The newest Restore's upload changed bytes of the rear table. */
    private boolean restoreTouchedRear;

    VeKeepArmed(Facts facts, int table, int offset, int size) {
        this.facts = facts;
        this.table = table;
        this.offset = offset;
        this.size = size;
    }

    /** Keep-armed for these tables, on their rear table's first cell; null where they have no rear table. */
    @Nullable
    static VeKeepArmed of(List<VeAutotune> tunes, Facts facts) {
        for (int t = 0; t < tunes.size(); t++) {
            ArrayIniField field = tunes.get(t).ve.field;
            // The write goes to the settings page (page 0), where the firmware's isTouchingVe looks.
            if (REAR_TABLE.equals(field.getName()) && field.getPageIndex() == 0) {
                return new VeKeepArmed(facts, t, field.getOffset(0, 0), field.getType().getStorageSize());
            }
        }
        return null;
    }

    /**
     * [tag:ve_keep_armed_learns_no_trims] Whether the ECU learns trims in a session: the tune lets it, and the session
     * does not keep the suspend armed. While the suspend holds, the firmware learns no trims (closed_loop_fuel.cpp
     * {@code checkIfTuningVeNow}), and a kept session holds it until Stop: such a session takes the path of an ECU
     * that does not learn.
     * @param tuneLearns the tune has closed loop and its trim learning on
     * @param keepsArmed the session keeps the ECU's suspend armed from Start to Stop
     */
    static boolean learnsTrims(boolean tuneLearns, boolean keepsArmed) {
        return tuneLearns && !keepsArmed;
    }

    /**
     * [tag:ve_keep_armed_learns_no_trims] The ECU learns trims again once the session ends: the tune lets it, and only
     * the session's kept suspend holds that off. Where the trims take fuel out, live tuning goes one step ahead of them,
     * by the owner's decision ("one step ahead"), and those cells can run up to that step lean until the ECU's closed
     * loop and trims have caught up after Stop, which takes minutes (the firmware gives a trim back with time constants
     * of 30 s short-term and 300 s long-term at cruise, see {@link VeLiveWindow#TRIMS_KEPT}); where a trim adds fuel
     * they run rich by it until the long-term trim has learned it back, which above the short-term trim's limit (5 % by
     * default) takes longer (3000 s at idle with the default trim settings). The short-term trim itself comes back after
     * Stop at the value it had when the suspend began ({@link VeLiveWindow#STFT_AFTER_STOP}).
     */
    static boolean learnsAfterStop(boolean tuneLearns, boolean keepsArmed) {
        return tuneLearns && keepsArmed;
    }

    /**
     * Whether a keep-armed write goes out now.
     * @param touchedAt when the newest write that touched the rear table went out
     * @param writing the session writes, or pauses while it runs (not stopped)
     * @param nothingDue the writer sends nothing on this tick and has no fuel to add
     * @param nothingOnItsWay no write of the session and no keep-armed write is on its way
     */
    static boolean sendNow(double now, double touchedAt, double retryAt, boolean writing, boolean detectorOn,
                           boolean connected, boolean running, boolean linkFree, boolean nothingDue,
                           boolean nothingOnItsWay) {
        return writing && detectorOn && connected && running && linkFree && nothingDue && nothingOnItsWay
            && !(now < retryAt) && !(now - touchedAt < KEEP_ARMED_SECONDS);
    }

    /**
     * [tag:ve_keep_armed_rear_bytes] A write of the session that changes bytes of the rear table goes out now; the
     * writer calls {@link #writing} first.
     */
    void touched(double now) {
        touchedAt = Math.max(touchedAt, now);
    }

    /** A write of the session goes out now: a keep-armed write still waiting for the link is not sent. */
    void writing() {
        wanted = 0;
    }

    /**
     * The ECU's RAM holds a write of the session that changed the rear table and went out at {@code sentAt}: an answer
     * of the ECU, so the count of tries without an answer starts anew ([tag:ve_keep_armed_backs_off]).
     */
    void took(double sentAt) {
        tookAt = Double.isNaN(tookAt) ? sentAt : Math.max(tookAt, sentAt);
        unanswered = 0;
    }

    /** The session starts now: the status line counts "since Start" from here, also before its first tick. */
    void started(double now) {
        firstTick = now;
    }

    /** [tag:ve_keep_armed_after_stop] The session stopped writing now; a later call keeps the first time. */
    void ended(double now) {
        if (Double.isNaN(endedAt)) {
            endedAt = now;
        }
    }

    /**
     * [tag:ve_keep_armed_after_stop] A Restore goes out; {@code touchesRear}: its upload changes bytes of the rear
     * table, which starts the ECU's 20 s anew once the ECU takes it.
     */
    void restoring(boolean touchesRear) {
        restoreTouchedRear = touchesRear;
    }

    /** When the session stopped writing; NaN while it writes or pauses. */
    double endedAt() {
        return endedAt;
    }

    /** The newest Restore's upload changed bytes of the rear table. */
    boolean restoreTouchedRear() {
        return restoreTouchedRear;
    }

    /** The session ended or lost the link: nothing more is sent, and an answer still due is ignored. */
    void stop() {
        wanted = 0;
        onItsWay = false;
        request++;
    }

    /**
     * On a tick of a session that is writing or paused: sends a keep-armed write when due.
     * @param writing the session is not stopped
     * @param ram what the ECU's RAM holds as far as the console knows; nothing is sent without it
     * @param nothingDue the writer sends nothing now and has no fuel to add
     * @param inFlight a write of the session is on its way
     */
    void tick(double now, VeApplySequence.Ecu ecu, @Nullable ConfigurationImage ram, boolean writing,
              boolean nothingDue, boolean inFlight) {
        if (Double.isNaN(firstTick)) {
            firstTick = now;
        }
        if (failed) {
            failed = false;
            boolean backOff = unanswered >= UNANSWERED_BEFORE_BACK_OFF;
            retryAt = now + (backOff ? BACK_OFF_SECONDS : RETRY_SECONDS);
        }
        if (onItsWay && now - sentAt > SUSPEND_SECONDS) {
            // No answer came: the link lost it. Not counted, not sent if it still waits for the link, tried again.
            onItsWay = false;
            wanted = 0;
            request++;
        }
        boolean known = ram != null && ram.getSize() >= offset + size;
        if (!sendNow(now, touchedAt, retryAt, writing, facts.detectorOn(), ecu.connection() != null && known,
                facts.engineRunning(), facts.linkFree(), nothingDue, !inFlight && !onItsWay)) {
            return;
        }
        byte[] bytes = ram.getRange(offset, size);
        int id = ++request;
        onItsWay = true;
        sentAt = now;
        wanted = id;
        double at = now;
        ecu.keepArmed(offset, bytes, () -> wanted == id, answer -> {
            if (id != request) {
                return;
            }
            onItsWay = false;
            unanswered = answer == Answer.UNANSWERED ? unanswered + 1 : answer == null ? unanswered : 0;
            if (answer == Answer.TAKEN) {
                took(at);
                touchedAt = Math.max(touchedAt, at);
            } else {
                failed = true;
            }
        });
    }

    /** {@link #tookAt}: when the newest write to the rear table the ECU took went out; NaN before. */
    double tookAt() {
        return tookAt;
    }

    /** When the session started, or else its first tick; NaN before. */
    double firstTick() {
        return firstTick;
    }
}
