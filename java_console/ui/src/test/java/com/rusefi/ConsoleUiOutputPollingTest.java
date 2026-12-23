package com.rusefi;

import org.junit.jupiter.api.Test;

import javax.swing.JPanel;
import java.awt.Component;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which tab on screen makes the main window ask for every live channel. Gauges, Tuning and VE Autotune subscribe the
 * channels they use, so they are polled by name (every 50 ms); any other tab gets every channel (every 100 ms).
 */
public class ConsoleUiOutputPollingTest {
    private final Component gauges = new JPanel();
    private final Component tuning = new JPanel();
    private final Component veAutotune = new JPanel();
    private final Component messages = new JPanel();

    private boolean everyChannel(boolean nonTabContentActive, Component selected) {
        return ConsoleUI.holdsEveryChannel(nonTabContentActive, selected, gauges, tuning, veAutotune);
    }

    @Test
    public void theVeAutotuneTabIsPolledByItsOwnChannels() {
        assertFalse(everyChannel(false, veAutotune), "VE Autotune subscribes its own channels");
    }

    @Test
    public void gaugesAndTuningArePolledByName() {
        assertFalse(everyChannel(false, gauges));
        assertFalse(everyChannel(false, tuning));
    }

    /**
     * While live tuning runs and the tuner is on Tuning or Gauges the hidden VE Autotune pane keeps its subscription,
     * and those tabs are polled by name: the pane's channels are among the names asked for. On any other tab every
     * channel is asked for, which holds the pane's too.
     */
    @Test
    public void everyOtherTabAndNonTabContentGetEveryChannel() {
        assertTrue(everyChannel(false, messages));
        assertTrue(everyChannel(false, null), "no tab selected");
        assertTrue(everyChannel(true, veAutotune), "content that is no tab covers the tabs");
        assertTrue(everyChannel(true, gauges));
        assertTrue(everyChannel(false, veAutotune) == everyChannel(false, gauges),
            "VE Autotune is classified as Gauges and Tuning are");
    }

    /** A console without the VE Autotune tab (it is built with Tuning) treats every other tab as before. */
    @Test
    public void withoutTheTabsNothingIsPolledByName() {
        assertTrue(ConsoleUI.holdsEveryChannel(false, messages, null, null, null));
        assertFalse(ConsoleUI.holdsEveryChannel(false, gauges, gauges, null, null));
    }
}
