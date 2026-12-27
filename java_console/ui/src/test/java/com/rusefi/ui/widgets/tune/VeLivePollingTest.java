package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.OutputChannelSnapshot;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.sensor_logs.LoggingProfile;
import com.rusefi.sensor_logs.LoggingProfiles;
import com.rusefi.sensor_logs.SensorLogger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import java.io.File;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static com.rusefi.ui.widgets.tune.VeAutotuneTestModel.frame;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The VE Autotune pane is polled by the channels it subscribes: every live channel it reads is among them, a hidden
 * live session keeps them, and the rate line blames the data log only while a full one records.
 */
class VeLivePollingTest {
    private static final boolean METRIC = true;

    @TempDir
    Path folder;

    /** The names of the pane's own "Channels used" line: the channels its listener subscribes. */
    private static List<String> channelsUsed(VeAutotunePane pane) {
        String details = pane.detailsText();
        String head = "\nChannels used\n  ";
        String line = details.substring(details.indexOf(head) + head.length());
        return Arrays.asList(line.substring(0, line.indexOf('\n')).split(", "));
    }

    private static Set<String> demanded() {
        return SensorCentral.getInstance().getOutputChannelDemand().getChannels();
    }

    private static Set<String> lowerCase(List<String> names) {
        Set<String> lower = new LinkedHashSet<>();
        for (String name : names) {
            lower.add(name.toLowerCase(Locale.US));
        }
        return lower;
    }

    /**
     * [tag:ve_keep_armed] The keep-armed line reads the ECU's isTuningNow: the pane subscribes it where the INI declares
     * it, so it comes with the pane's own polls; not where the INI lacks it, as an unknown name makes every poll full.
     */
    @Test
    void thePaneSubscribesTheTuningNowFlagWhereTheIniDeclaresIt() throws Exception, IniParsingException {
        IniFileModel declares = VeAutotuneTestModel.tuningNowIni();
        IniFileModel lacks = VeAutotuneTestModel.suspendSettingsIni();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(declares, VeAutotuneTestModel.image(METRIC),
                null);
            try {
                assertTrue(rig.pane.listensForTests());
                assertTrue(channelsUsed(rig.pane).contains("isTuningNow"), channelsUsed(rig.pane).toString());
                assertTrue(demanded().contains("istuningnow"), demanded().toString());
            } finally {
                rig.pane.showingChanged(false);
                rig.pane.refresh();
            }
            assertFalse(rig.pane.listensForTests());
            assertFalse(demanded().contains("istuningnow"), "the subscription went with the pane's listener");

            VeAutotuneLivePaneTest.Rig without = new VeAutotuneLivePaneTest.Rig(lacks,
                VeAutotuneTestModel.image(METRIC), null);
            try {
                assertTrue(without.pane.listensForTests());
                assertFalse(channelsUsed(without.pane).contains("isTuningNow"));
                assertFalse(demanded().contains("istuningnow"));
            } finally {
                without.pane.showingChanged(false);
                without.pane.refresh();
            }
        });
    }

    /**
     * Live tuning while the tuner works on Tuning or Gauges: those tabs are polled by name, and the hidden pane's
     * subscription stays among the names, so the session keeps its data. Idle and hidden, it goes.
     */
    @Test
    void aHiddenLiveSessionKeepsItsChannelsPolled() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                null);
            rig.pane.timer.setInitialDelay(Integer.MAX_VALUE);
            rig.pane.timer.setDelay(Integer.MAX_VALUE);
            rig.pane.showingChanged(true);
            try {
                rig.frames(frame(METRIC, 2000, 50, 1.08, 1.08), 1);
                rig.pane.start.doClick();
                assertTrue(rig.pane.liveActive(), rig.notes.toString());
                Set<String> names = lowerCase(channelsUsed(rig.pane));
                assertTrue(demanded().containsAll(names), "shown: " + names + " in " + demanded());

                rig.pane.showingChanged(false);
                rig.pane.refresh();
                assertTrue(rig.pane.liveActive());
                assertTrue(rig.pane.listensForTests(), "hidden and live: the pane listens");
                assertTrue(demanded().containsAll(names), "hidden and live: " + names + " in " + demanded());
                rig.frames(frame(METRIC, 2000, 50, 1.08, 1.08), 3);
                rig.pane.refresh();
                assertTrue(demanded().containsAll(names), "still after a while");

                rig.pane.start.doClick();
                assertFalse(rig.pane.liveActive());
                rig.pane.refresh();
                assertFalse(rig.pane.listensForTests(), "idle and hidden: the subscription goes");
            } finally {
                if (rig.pane.liveActive()) {
                    rig.pane.start.doClick();
                }
                rig.pane.showingChanged(false);
                rig.pane.refresh();
            }
        });
    }

    private static String slowLine(VeAutotuneLivePaneTest.Rig rig, double seconds) {
        rig.frames(frame(METRIC, 2000, 50, 1.08, 1.08), seconds);
        return rig.pane.slowState.getText();
    }

    private static final String SLOW = "Live data 10 a second: cells below high load fill slowly.";
    private static final String SLOW_LOG = SLOW + " The full data log slows it.";

    /**
     * The rate line names the data log only while the console records a full one (every channel, so every poll is
     * full and comes every 100 ms); a log of a profile's signals, or a full poll for another reason, gives the rate
     * alone.
     */
    @Test
    void theRateLineNamesTheDataLogOnlyWhileAFullOneRecords() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        File fullFile = folder.resolve("full.mlg").toFile();
        File profileFile = folder.resolve("profile.mlg").toFile();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                null);
            SensorLogger logger = rig.context.sensorLogger;
            try {
                rig.frames(frame(METRIC, 2000, 50, 1.08, 1.08), 1);
                rig.pane.preview.doClick();
                assertTrue(rig.pane.collect.isSelected());
                assertEquals(SLOW, slowLine(rig, 5), "no data log: the rate alone");

                assertTrue(logger.start(fullFile));
                assertEquals(SLOW_LOG, slowLine(rig, 0.3), "a full data log records");
                logger.stop();
                assertEquals(SLOW, slowLine(rig, 0.3));

                LoggingProfile profile = new LoggingProfiles(new Node(), null).create("Short");
                profile.add("coolant");
                assertTrue(logger.start(profileFile, null, profile));
                // A poll that read every channel (another window asked for all of them) while the profile records.
                SensorCentral.getInstance().grabSensorValues(OutputChannelSnapshot.full(new byte[4096]), ini, null);
                rig.pane.queue.clear();
                assertEquals(SLOW, slowLine(rig, 0.3), "a profile's log is no full data log");
            } finally {
                logger.stop();
                rig.pane.showingChanged(false);
                rig.pane.refresh();
            }
        });
    }

    /**
     * The log state is asked only when the rate line is slow and is going to show: SensorLogger's check takes the
     * monitor the connection thread holds while it writes a log row, so a refresh that shows no rate line never takes
     * it.
     */
    @Test
    void theLogStateIsAskedOnlyWhenTheRateLineShows() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTestModel.ini();
        SwingUtilities.invokeAndWait(() -> {
            VeAutotuneLivePaneTest.Rig rig = new VeAutotuneLivePaneTest.Rig(ini, VeAutotuneTestModel.image(METRIC),
                null);
            int[] asked = {0};
            rig.pane.fullLog = () -> {
                asked[0]++;
                return true;
            };
            try {
                rig.frames(frame(METRIC, 2000, 50, 1.08, 1.08), 1);
                rig.pane.preview.doClick();
                assertTrue(rig.pane.collect.isSelected());
                assertEquals("", slowLine(rig, 2), "not slow for long enough yet");
                assertEquals(0, asked[0], "no rate line: the log state is not asked");
                assertEquals(SLOW_LOG, slowLine(rig, 3), "slow: the line shows and names the full log");
                assertTrue(asked[0] > 0);
                rig.pane.preview.doClick();
                int before = asked[0];
                assertEquals("", slowLine(rig, 1), "the preview paused");
                assertEquals(before, asked[0], "not collecting: not asked");
            } finally {
                rig.pane.showingChanged(false);
                rig.pane.refresh();
            }
        });
    }
}
