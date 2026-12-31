package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Checks that transient waiting messages are delayed while urgent warnings appear immediately. */
class VeStatusTest {
    private static VeStatus.Line waiting(String why) {
        return new VeStatus.Line(VeStatus.Level.WAITING, "waiting: " + why);
    }

    @Test
    void aWaitingReasonShowsOnlyOnceItHeldHalfASecond() {
        VeStatus.Steady steady = new VeStatus.Steady();
        VeStatus.Line learning = new VeStatus.Line(VeStatus.Level.WORKING, "learning");
        assertEquals(learning, steady.update(learning, 10.0));
        assertEquals(learning, steady.update(waiting("throttle moving"), 10.1));
        assertEquals(learning, steady.update(waiting("throttle moving"), 10.4), "0.3 s is a flicker");
        assertEquals(learning, steady.update(learning, 10.5));
        assertEquals(learning, steady.update(waiting("throttle moving"), 10.6), "the time starts again");
        assertEquals(learning, steady.update(waiting("throttle moving"), 11.0));
        assertEquals(waiting("throttle moving"), steady.update(waiting("throttle moving"), 11.1));
        // Once shown it stays a second, so that it can be read; then working shows again.
        assertEquals(waiting("throttle moving"), steady.update(learning, 11.2));
        assertEquals(waiting("throttle moving"), steady.update(learning, 12.0));
        assertEquals(learning, steady.update(learning, 12.1));
        // A reason shown once held; then others alternate faster than half a second: the old reason goes once it has
        // not applied for half a second.
        VeStatus.Line coolant = waiting("coolant below 60 C");
        double t = 20;
        for (; t <= 21.05; t += 0.1) {
            steady.update(coolant, t);
        }
        assertEquals(coolant, steady.shown());
        VeStatus.Line shown = coolant;
        for (int i = 0; i < 15; i++) {
            shown = steady.update(waiting(i % 2 == 0 ? "throttle moving" : "RPM changing"), t + 0.2 * i);
            if (i <= 1) {
                assertEquals(coolant, shown, "0.2 s after it last applied");
            }
        }
        assertEquals(VeStatus.CHANGING, shown.text);
        assertEquals(VeStatus.Level.WAITING, shown.level);
        // The old reason, back for good, shows once it held again.
        steady.update(coolant, 30);
        assertEquals(coolant, steady.update(coolant, 30.5));
    }

    @Test
    void dangerAndWhatToDoShowAtOnceAndAChangingReasonSaysSo() {
        VeStatus.Steady steady = new VeStatus.Steady();
        VeStatus.Line learning = new VeStatus.Line(VeStatus.Level.WORKING, "learning");
        VeStatus.Line lean = new VeStatus.Line(VeStatus.Level.DANGER, "lean mixture");
        VeStatus.Line noWideband = new VeStatus.Line(VeStatus.Level.ACTION, "no wideband reading: check the sensor");
        steady.update(learning, 0);
        assertEquals(lean, steady.update(lean, 0.05));
        assertEquals(noWideband, steady.update(noWideband, 0.1));
        assertEquals(learning, steady.update(learning, 0.15));
        // Reasons that alternate faster than half a second: none of them shows, but after half a second of waiting the
        // line says that it waits.
        double t = 1;
        steady.update(waiting("fuel cut"), t);
        steady.update(waiting("throttle moving"), t + 0.2);
        steady.update(waiting("fuel cut"), t + 0.4);
        VeStatus.Line shown = steady.update(waiting("throttle moving"), t + 0.6);
        assertEquals(VeStatus.Level.WAITING, shown.level);
        assertEquals(VeStatus.CHANGING, shown.text);
    }

    /** A waiting text stays for {@link VeStatus#SHOWN_SECONDS}, also over another wait; what must be seen passes. */
    @Test
    void aWaitingTextOnceShownStaysASecondButNothingUrgentWaitsForIt() {
        VeStatus.Line learning = new VeStatus.Line(VeStatus.Level.WORKING, "learning");
        VeStatus.Line cut = VeStatus.Line.atOnce(VeStatus.Level.WAITING, "waiting: fuel cut");
        VeStatus.Steady steady = new VeStatus.Steady();
        steady.update(learning, 1);
        assertEquals(cut, steady.update(cut, 1.1), "at once");
        assertEquals(cut, steady.update(learning, 1.2), "one short cut can still be read");
        // Another reason holds for its half second meanwhile: it shows once the first had its second.
        assertEquals(cut, steady.update(waiting("throttle moving"), 1.4));
        assertEquals(cut, steady.update(waiting("throttle moving"), 2.0));
        assertEquals(waiting("throttle moving"), steady.update(waiting("throttle moving"), 2.1));
        VeStatus.Line[] urgent = {new VeStatus.Line(VeStatus.Level.DANGER, "lean mixture"),
            new VeStatus.Line(VeStatus.Level.ACTION, "no wideband reading: check the sensor"),
            VeStatus.Line.atOnce(VeStatus.Level.WAITING, "waiting: engine stopped"),
            new VeStatus.Line(VeStatus.Level.IDLE, "stopped")};
        for (VeStatus.Line line : urgent) {
            VeStatus.Steady shown = new VeStatus.Steady();
            shown.update(cut, 5);
            assertEquals(line, shown.update(line, 5.1), line.text);
        }
        // The clock stepped back: nothing holds.
        steady.reset();
        steady.update(cut, 50);
        assertEquals(learning, steady.update(learning, 3));
    }
}
