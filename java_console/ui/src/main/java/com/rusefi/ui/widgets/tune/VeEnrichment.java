package com.rusefi.ui.widgets.tune;

import java.math.BigDecimal;
import java.util.Map;

/**
 * [tag:ve_effective_target] The fuel the tune adds now for the intake air temperature (IAT correction) and for warm-up
 * (CLT correction), and the target live tuning really aims at because of it. The learning counts both coefficients as
 * intended fuel ({@link VeAutotune}'s factor), so a right VE reads the effective target = target / (IAT x CLT): with 4 %
 * added for hot intake air the mixture reads about 4 % richer than the target table, and the ECU's closed loop, which
 * aims at the plain target, corrects about 4 % out. The card, the messages, What Start does and the Details window say
 * so. This only says what is aimed at; nothing here changes what is learned or written.
 * <p>
 * What the screen says follows one latched state ({@link #next}): it shows from {@link #NEUTRAL} away from 1.00 and goes
 * only below {@link #HIDE_BELOW}, and the numbers shown move only once the coefficients moved by {@link #STEADY}, so
 * that a correction hovering at the threshold or a value near a rounding edge does not flicker.
 * <p>
 * A lean warning that compares a reading with a target uses the richer of the tune's and the effective target
 * ({@link #richerTargetFactor}) of every frame, never the latched state, so that enrichment can make it more sensitive,
 * never less.
 * <p>
 * [tag:ve_wait_for_warm] While the operator's setting "Wait for warm-up enrichment to end" is on, a frame whose CLT
 * coefficient is more than {@link #NEUTRAL} above 1.00 is learned for no table ({@link #warmUp}, which
 * {@link VeAutotuneEngine} applies as {@link VeRejectReason#WARM_UP}). The texts then say so instead of what live tuning
 * aims at ({@link #waiting()}). That state is the newest frame's, never latched, so the words say nothing is learned
 * exactly while the frames are not learned.
 */
final class VeEnrichment {
    /**
     * Corrections within this of 1.00 change nothing on screen: the card shows the tune's target as before.
     * [tag:ve_wait_for_warm] The same share is the limit above which a CLT coefficient counts as warm-up enrichment
     * that is still on ({@link #warmUp}): a correction this small says nothing about the engine.
     */
    static final double NEUTRAL = 0.005;
    /** Once shown, the screen keeps saying it until the corrections come this close to 1.00. */
    static final double HIDE_BELOW = 0.003;
    /** While shown, the numbers on screen change only once IAT x CLT moved by this much. */
    static final double STEADY = 0.0025;
    /** A single coefficient is named when it is this far from 1.00 (it shows as at least 0.1 %). */
    static final double PART = 0.0005;
    static final VeEnrichment NONE = new VeEnrichment(1, 1, false, false, false);
    /** The setting's name as the texts quote it. */
    private static final String SETTING = "\"" + VeSettingsSection.WAIT_FOR_WARM_TEXT + "\"";

    /** The IAT and CLT fuel coefficients now; 1 when the channel is missing or reads nothing usable. */
    final double iat;
    final double clt;
    /** The INI declares at least one of the two channels. */
    final boolean known;
    /** The screen says what the tool aims at; see {@link #shown()}. */
    private final boolean shown;
    /** [tag:ve_wait_for_warm] Nothing is learned now; see {@link #waiting()}. */
    private final boolean waiting;

    private VeEnrichment(double iat, double clt, boolean known) {
        this(iat, clt, known, Math.abs(iat * clt - 1) > NEUTRAL, false);
    }

    private VeEnrichment(double iat, double clt, boolean known, boolean shown, boolean waiting) {
        this.iat = iat;
        this.clt = clt;
        this.known = known;
        this.shown = shown;
        this.waiting = waiting;
    }

    /**
     * [tag:ve_wait_for_warm] The tune's warm-up enrichment is still on: the CLT coefficient is more than
     * {@link #NEUTRAL} above 1.00. A coefficient that is missing or not a usable number is not.
     */
    static boolean warmUp(double clt) {
        return Double.isFinite(clt) && clt - 1 > NEUTRAL;
    }

    /**
     * [tag:ve_wait_for_warm] These coefficients with what the operator's setting makes of them: with the setting on and
     * {@link #warmUp} true nothing is learned.
     * @param setting "Wait for warm-up enrichment to end" is on
     */
    VeEnrichment withWaitSetting(boolean setting) {
        boolean now = setting && warmUp(clt);
        return now == waiting ? this : new VeEnrichment(iat, clt, known, shown, now);
    }

    /** [tag:ve_wait_for_warm] Nothing is learned now: the setting is on and the newest frame is in warm-up. */
    boolean waiting() {
        return waiting;
    }

    /**
     * @param iatChannel the IAT coefficient's channel, null when the INI does not declare it
     * @param cltChannel the CLT coefficient's channel, null when the INI does not declare it
     */
    static VeEnrichment of(Map<String, Double> frame, String iatChannel, String cltChannel) {
        return new VeEnrichment(coefficient(frame, iatChannel), coefficient(frame, cltChannel),
            iatChannel != null || cltChannel != null);
    }

    /** For tests and for the picture of a state. */
    static VeEnrichment of(double iat, double clt) {
        return new VeEnrichment(usable(iat), usable(clt), true);
    }

    private static double coefficient(Map<String, Double> frame, String channel) {
        if (channel == null) {
            return 1;
        }
        Double value = frame.get(channel);
        return usable(value == null ? Double.NaN : value);
    }

    private static double usable(double value) {
        return value > 0 && Double.isFinite(value) ? value : 1;
    }

    /**
     * What the screen shows after this frame, given what it showed: shown from {@link #NEUTRAL}, hidden only below
     * {@link #HIDE_BELOW}; while it stays shown, the previous coefficients are kept until IAT x CLT moved by
     * {@link #STEADY}.
     * @param now this frame's coefficients
     */
    VeEnrichment next(VeEnrichment now) {
        double away = Math.abs(now.total() - 1);
        boolean show = shown ? away >= HIDE_BELOW : away > NEUTRAL;
        if (!show) {
            return new VeEnrichment(now.iat, now.clt, now.known, false, now.waiting);
        }
        // [tag:ve_wait_for_warm] Whether anything is learned is always the newest frame's: when it changes, so do the
        // numbers, so that the warm-up text never names a share below the limit.
        if (shown && known == now.known && waiting == now.waiting && Math.abs(now.total() - total()) < STEADY) {
            return this;
        }
        return new VeEnrichment(now.iat, now.clt, now.known, true, now.waiting);
    }

    /** IAT x CLT: the share of fuel the tune adds on top of the VE for temperature. */
    double total() {
        return iat * clt;
    }

    /**
     * The screen says what the tool aims at: more than {@link #NEUTRAL} away from 1.00, or after {@link #next} still at
     * least {@link #HIDE_BELOW}.
     */
    boolean shown() {
        return shown;
    }

    /** The effective target: the tune's target / (IAT x CLT), in the same unit (AFR or lambda). */
    double effective(double tuneTarget) {
        return tuneTarget / total();
    }

    /**
     * What a lean judgement multiplies "reading / tune's target" by so that it compares with the richer of the tune's
     * and the effective target: IAT x CLT when that adds fuel, else 1 (a leaner effective target never softens it).
     */
    double richerTargetFactor() {
        return Math.max(1, total());
    }

    /** "+4 %", "-3 %", "+0.6 %", "+0 %": the fuel added (or taken out), at most one decimal, signed as rounded. */
    static String percent(double factor) {
        double percent = (factor - 1) * 100;
        String number = number(Math.abs(percent));
        return (percent < 0 && !number.equals("0") ? "-" : "+") + number + " %";
    }

    /** "4", "0.6": a share in percent, one decimal at most, without the sign. */
    static String number(double percent) {
        return BigDecimal.valueOf(Math.rint(percent * 10) / 10).stripTrailingZeros().toPlainString();
    }

    /** "hot intake air", "warm-up", "hot intake air and warm-up": what the fuel is for. */
    String reasons() {
        return reasons(false);
    }

    /**
     * @param brief "hot air" for "hot intake air", for the card's narrow line. Two parts that pull opposite ways are
     *              named without "hot" or "warm-up", which would say that both add fuel.
     */
    private String reasons(boolean brief) {
        boolean air = Math.abs(iat - 1) > PART;
        boolean coolant = Math.abs(clt - 1) > PART;
        if (air && coolant && (iat > 1) != (clt > 1)) {
            return brief ? "air and coolant" : "intake air and coolant temperature";
        }
        String airText = (iat > 1 ? "hot" : "cool") + (brief ? " air" : " intake air");
        String coolantText = clt > 1 ? "warm-up" : brief ? "coolant" : "coolant temperature";
        if (air && coolant) {
            return airText + " and " + coolantText;
        }
        return coolant ? coolantText : airText;
    }

    /**
     * The card's line about where the effective target comes from, "table 14.0, +4 % fuel for hot air"; empty while
     * {@link #shown} is false.
     * @param tableTarget the target table's value as the card shows numbers
     */
    String origin(String tableTarget) {
        return shown() ? originShort(tableTarget) + " for " + reasons(true) : "";
    }

    /** The same without the reason, "table 14.0, +4 % fuel", where the card has less room; empty when not shown. */
    String originShort(String tableTarget) {
        return shown() ? "table " + tableTarget + ", " + percent(total()) + " fuel" : "";
    }

    /**
     * "The tune adds 4 % fuel now for hot intake air", or with {@code brief} "The tune adds 4 % fuel for hot air"; or
     * "takes 3 % fuel out"; no full stop.
     */
    private String what(boolean brief) {
        String amount = amount();
        String reasons = brief ? reasons(true) : "now for " + reasons();
        return total() > 1 ? "The tune adds " + amount + " fuel " + (brief ? "for " : "") + reasons
            : "The tune takes " + amount + " fuel out " + (brief ? "for " : "") + reasons;
    }

    /** "4 %": the share, without the sign. */
    private String amount() {
        return number(Math.abs(total() - 1) * 100) + " %";
    }

    /**
     * The pane's message while {@link #shown}: what the tune adds now, that live tuning keeps it, and what the tuner
     * sees because of it; empty otherwise. Short, so that it fits one line of a 1280 px screen at 150 %:
     * "The tune adds 4 % fuel for hot air. Live tuning keeps it: the mixture reads 4 % richer than the target table,
     * the ECU's correction about -4 %."
     * [tag:ve_wait_for_warm] While {@link #waiting}, instead: "The tune adds 5 % fuel for coolant temperature. No
     * readings are learned until that extra fuel ends.", also where {@link #shown} is false.
     * @param closedLoop the ECU's closed loop is on, so its own fuel correction shows the difference too
     * @param running live tuning runs now; before it starts the message says what it will do
     */
    String message(boolean closedLoop, boolean running) {
        if (waiting) {
            return coolant() + " No readings " + (running ? "are" : "will be") + " learned until that extra fuel ends.";
        }
        if (!shown()) {
            return "";
        }
        String correction = closedLoop ? ", the ECU's correction about " + (total() > 1 ? "-" : "+") + amount() : "";
        return what(true) + ". Live tuning " + (running ? "keeps" : "will keep") + (total() > 1 ? " it" : " that cut")
            + ": the mixture " + (running ? "reads " : "will read ") + amount() + " "
            + (total() > 1 ? "richer" : "leaner") + " than the target table" + correction + ".";
    }

    /**
     * [tag:ve_wait_for_warm] "The tune adds 5 % fuel for coolant temperature.": the CLT part alone, which is above
     * {@link #NEUTRAL} while {@link #waiting}.
     */
    private String coolant() {
        return "The tune adds " + number((clt - 1) * 100) + " % fuel for coolant temperature.";
    }

    /**
     * The sentence in the text of What Start does while {@link #shown}, else empty.
     * [tag:ve_wait_for_warm] While {@link #waiting}: that nothing is learned until the warm-up enrichment ends,
     * and the setting that lets a tune whose enrichment never ends learn; an IAT part that is shown on its own keeps
     * its words, for the time after warm-up.
     */
    String startSentence() {
        if (waiting) {
            String text = "The tune adds " + number((clt - 1) * 100) + " % fuel now for coolant temperature. Live "
                + "tuning learns no readings until that extra fuel ends: a cold engine needs it, and its readings do not "
                + "describe a warm engine. Until then the VE gets no fuel for a lean cell either. If the tune keeps "
                + "adding this fuel when the engine is fully warm, clear " + SETTING + " under "
                + VeSettingsSection.TITLE + ".";
            VeEnrichment air = new VeEnrichment(iat, 1, known);
            return air.shown() ? text + " " + air.startSentence() : text;
        }
        if (!shown()) {
            return "";
        }
        return what(false) + "; live tuning will keep " + (total() > 1 ? "this extra fuel" : "this cut")
            + ", so the mixture will read about " + amount() + " " + (total() > 1 ? "richer" : "leaner")
            + " than the target table.";
    }

    /**
     * [tag:ve_wait_for_warm] "1.006", or "1.0051" where three decimals would round a coefficient above the limit to
     * the limit, so that the number shown is above the limit the sentence names; where four decimals round to the
     * limit too ("1.0050" for 1.00502) three, like its neighbours on the line.
     */
    static String aboveLimit(double clt) {
        String text = String.format(java.util.Locale.ROOT, "%.3f", clt);
        if (Double.parseDouble(text) > 1 + NEUTRAL + 1e-9) {
            return text;
        }
        String finer = String.format(java.util.Locale.ROOT, "%.4f", clt);
        return Double.parseDouble(finer) > 1 + NEUTRAL + 1e-9 ? finer : text;
    }

    /**
     * The Details window's line: both coefficients and the effective target's divisor; [tag:ve_wait_for_warm] while
     * {@link #waiting}, that nothing is learned, the limit and the setting.
     */
    String details() {
        if (!known) {
            return "The INI has no IAT or CLT fuel correction channel: live tuning aims at the target table.";
        }
        if (waiting) {
            return String.format(java.util.Locale.ROOT, "IAT correction %.3f (%s), CLT correction %s (%s): no "
                + "readings are learned while the CLT correction is above %.3f (%s is on).", iat, percent(iat),
                aboveLimit(clt), percent(clt), 1 + NEUTRAL, SETTING);
        }
        return String.format(java.util.Locale.ROOT, "IAT correction %.3f (%s), CLT correction %.3f (%s): live "
            + "tuning aims at the target / %.3f.", iat, percent(iat), clt, percent(clt), total());
    }
}
