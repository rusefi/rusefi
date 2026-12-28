package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.widgets.tune.ChipActivityTracker.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicLong;

import static com.rusefi.ui.widgets.tune.ChipActivityTracker.HOLD_MS;
import static org.junit.jupiter.api.Assertions.*;

/** The strip's chip filter: which chips show, their countdown line and outline, the quiet chip. */
class IndicatorStripFilterTest {
    private static final String FAN = "stripFilterTestFan";
    private static final String PUMP = "stripFilterTestPump";
    private static final String CUT = "stripFilterTestCut";

    private final AtomicLong now = new AtomicLong(5_000_000);
    private final IniFileModel ini = IndicatorStripTest.iniWithIndicators(FAN, PUMP, CUT);
    private final Node config = new Node();
    private final IndicatorStripSettings settings = new IndicatorStripSettings(config);
    private IndicatorStrip strip;

    @BeforeEach
    void setUp() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            values(0, 0, 0);
            strip = new IndicatorStrip(() -> ini, settings);
            strip.setClockForTests(now::get);
            strip.setActive(true);
        });
    }

    @AfterEach
    void tearDown() throws Exception {
        SwingUtilities.invokeAndWait(() -> strip.destroy());
        values(0, 0, 0);
    }

    @Test
    void allShowsEveryChip() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            data(1, 0, 0);
            data(0, 1, 0);
            assertTrue(visible(FAN) && visible(PUMP) && visible(CUT));
            assertFalse(chip(FAN).isHighlighted(), "no marks without a filter");
            assertTrue(chip(FAN).getCountdown() < 0);
            assertFalse(strip.isQuietChipShownForTests());
        });
    }

    @Test
    void activeAndRecentShowsActiveChipsAndOffChipsForAMinute() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            data(0, 1, 0);
            strip.setFilter(Filter.ACTIVE_AND_RECENT);
            assertFalse(visible(FAN), "off since connecting");
            assertTrue(visible(PUMP), "on since connecting");
            assertFalse(chip(PUMP).isHighlighted(), "connecting is not a change");

            data(1, 1, 0);
            assertTrue(visible(FAN));
            assertTrue(chip(FAN).isHighlighted(), "just changed");
            assertTrue(chip(FAN).getCountdown() < 0, "on: no countdown");

            data(0, 1, 0);
            assertTrue(visible(FAN), "just turned off: still shown");
            assertEquals(1f, chip(FAN).getCountdown(), 0.001f);
            assertTrue(strip.isCountdownRunningForTests());

            now.addAndGet(HOLD_MS / 2);
            strip.updateFilter();
            assertEquals(0.5f, chip(FAN).getCountdown(), 0.001f, "the line shrinks");
            assertFalse(chip(FAN).isHighlighted());

            now.addAndGet(HOLD_MS / 2);
            strip.updateFilter();
            assertFalse(visible(FAN), "a minute after it turned off");
            assertTrue(visible(PUMP), "an active chip never folds away");
            assertFalse(strip.isCountdownRunningForTests(), "nothing left to count down");
        });
    }

    @Test
    void quietChipStandsInWhenNothingIsLeft() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            data(0, 0, 0);
            strip.setFilter(Filter.ACTIVE_AND_RECENT);
            assertTrue(strip.isQuietChipShownForTests());
            assertEquals("All 3 indicators OK", strip.getQuietChipForTests().getText());
            assertEquals(IndicatorStrip.QUIET_TOOLTIP, strip.getQuietChipForTests().getToolTipText());

            data(0, 0, 1);
            assertFalse(strip.isQuietChipShownForTests());
            assertTrue(visible(CUT));

            strip.setFilter(Filter.ALL);
            assertFalse(strip.isQuietChipShownForTests());
        });
    }

    /**
     * #10917: on a disconnect the console purges every live value (BinaryProtocol's close listener), and
     * the strip evaluates its chips again, so a chip that was on no longer says so.
     */
    @Test
    void activeChipGoesOffWhenTheEcuIsUnplugged() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            strip.setFilter(Filter.ACTIVE_AND_RECENT);
            data(0, 0, 0);
            data(1, 0, 0);
            assertTrue(strip.getIndicatorPanel().isChipOn(index(FAN)), "precondition: the fan is on");

            // what the console does when the ECU goes away
            SensorCentral.getInstance().reset();
            strip.connectionChanged();
            assertTrue(Double.isNaN(SensorCentral.getInstance().getValue(FAN)), "precondition: value purged");
            assertFalse(strip.getIndicatorPanel().isChipOn(index(FAN)), "no value: the chip is off");
            assertFalse(visible(FAN), "and is not shown as active, nor as a recent change");
        });
    }

    /**
     * #10918: hiding or moving a chip builds a new panel and destroys the old one; live data already
     * queued for the old panel (its SensorCentral listener posts onLiveData to the EDT) is ignored, since
     * its chip numbers do not fit the new chip list.
     */
    @Test
    void dataQueuedForThePanelOfAHiddenChipIsIgnored() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            data(0, 0, 0);
            IndicatorPanel old = strip.getIndicatorPanel();
            settings.setHidden(strip.getShown().get(index(CUT)).key, true);
            assertNotSame(old, strip.getIndicatorPanel(), "precondition: hiding rebuilt the chips");
            assertEquals(2, strip.getShown().size());

            assertDoesNotThrow(() -> old.onLiveData(null));
        });
    }

    @Test
    void dataQueuedBeforeAMoveIsNotCreditedToAnotherChip() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            strip.setFilter(Filter.ACTIVE_AND_RECENT);
            data(0, 0, 0);
            data(1, 0, 0);
            IndicatorPanel old = strip.getIndicatorPanel();
            // the fan chip dropped at the end: the pump takes its place
            strip.move(index(FAN), 3);
            assertNotSame(old, strip.getIndicatorPanel(), "precondition: moving rebuilt the chips");

            values(0, 0, 0);
            old.onLiveData(null);
            assertFalse(visible(PUMP), "the pump never changed");
            assertTrue(visible(FAN), "still on: the new panel has not seen the fan turn off yet");

            strip.getIndicatorPanel().onLiveData(null);
            assertFalse(visible(PUMP), "the pump never changed");
            assertTrue(visible(FAN), "the fan just turned off");
            assertTrue(chip(FAN).isHighlighted(), "a recent change of the fan");
        });
    }

    /**
     * #10918: hiding or moving a chip builds a new panel and destroys the old one; live data already
     * queued for the old panel (its SensorCentral listener posts onLiveData to the EDT) is ignored, since
     * its chip numbers do not fit the new chip list.
     */
    @Test
    void dataQueuedForThePanelOfAHiddenChipIsIgnored() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            data(0, 0, 0);
            IndicatorPanel old = strip.getIndicatorPanel();
            settings.setHidden(strip.getShown().get(index(CUT)).key, true);
            assertNotSame(old, strip.getIndicatorPanel(), "precondition: hiding rebuilt the chips");
            assertEquals(2, strip.getShown().size());

            assertDoesNotThrow(() -> old.onLiveData(null));
        });
    }

    @Test
    void dataQueuedBeforeAMoveIsNotCreditedToAnotherChip() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            strip.setFilter(Filter.ACTIVE_AND_RECENT);
            data(0, 0, 0);
            data(1, 0, 0);
            IndicatorPanel old = strip.getIndicatorPanel();
            // the fan chip dropped at the end: the pump takes its place
            strip.move(index(FAN), 3);
            assertNotSame(old, strip.getIndicatorPanel(), "precondition: moving rebuilt the chips");

            values(0, 0, 0);
            old.onLiveData(null);
            assertFalse(visible(PUMP), "the pump never changed");
            assertTrue(visible(FAN), "still on: the new panel has not seen the fan turn off yet");

            strip.getIndicatorPanel().onLiveData(null);
            assertFalse(visible(PUMP), "the pump never changed");
            assertTrue(visible(FAN), "the fan just turned off");
            assertTrue(chip(FAN).isHighlighted(), "a recent change of the fan");
        });
    }

    @Test
    void reconnectIsNotAChange() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            data(0, 0, 0);
            strip.setFilter(Filter.ACTIVE_AND_RECENT);
            data(1, 0, 0);
            data(0, 0, 0);
            assertTrue(visible(FAN), "recent");

            strip.connectionChanged();
            assertFalse(visible(FAN), "the reconnect forgets recent changes");
            // the ECU comes back with the fan running
            data(1, 0, 0);
            assertTrue(visible(FAN), "on");
            assertFalse(chip(FAN).isHighlighted(), "but not changed");
        });
    }

    @Test
    void recentChangeOutlivesARebuildOfTheStrip() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            data(0, 0, 0);
            strip.setFilter(Filter.ACTIVE_AND_RECENT);
            data(1, 0, 0);
            data(0, 0, 0);

            settings.setHidden(key(PUMP), true);
            assertEquals(2, strip.getShown().size());
            assertTrue(visible(FAN), "still in its minute after the strip was rebuilt");
            assertFalse(visible(CUT));
        });
    }

    @Test
    void aChangeJustAfterChoosingTheFilterCounts() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            data(0, 0, 0);
            strip.setFilter(Filter.ACTIVE_AND_RECENT);
            // choosing the filter rebuilt the strip: the next data is not a new baseline
            data(1, 0, 0);
            assertTrue(chip(FAN).isHighlighted(), "the fan turning on right after is a change");
            data(0, 0, 0);
            assertTrue(visible(FAN), "and it stays its minute once off");
        });
    }

    @Test
    void filterMenuChoosesForEveryStrip() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            IndicatorStrip other = new IndicatorStrip(() -> ini, settings);
            try {
                JCheckBoxMenuItem item = filterItem(menuFor(null));
                assertFalse(item.isSelected(), "every chip by default");

                item.doClick();
                assertEquals(Filter.ACTIVE_AND_RECENT, settings.getFilter());
                assertEquals(Filter.ACTIVE_AND_RECENT, strip.getFilter());
                assertEquals(Filter.ACTIVE_AND_RECENT, other.getFilter(), "the Gauges and Tuning strips follow each other");

                JCheckBoxMenuItem again = filterItem(menuFor(null));
                assertTrue(again.isSelected(), "the next menu shows it ticked");
                again.doClick();
                assertEquals(Filter.ALL, settings.getFilter(), "one click back to every chip");
                assertEquals(Filter.ALL, other.getFilter());
            } finally {
                other.destroy();
            }
        });
    }

    @Test
    void chipMenuKeepsItsOwnItemsFirst() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPopupMenu menu = menuFor(strip.getShown().get(0));
            assertTrue(((JMenuItem) menu.getComponent(0)).getText().startsWith("Hide"));
            assertNotNull(filterItem(menu));
        });
    }

    @Test
    void clickingTheQuietChipShowsEveryChip() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            data(0, 0, 0);
            strip.setFilter(Filter.ACTIVE_AND_RECENT);
            click(strip.getQuietChipForTests());
            assertEquals(Filter.ALL, settings.getFilter());
            assertTrue(visible(FAN) && visible(PUMP) && visible(CUT));
        });
    }

    @Test
    void filterIsStoredAndTravelsWithGaugeLayouts() throws Exception {
        assertEquals(Filter.ALL, settings.getFilter());
        settings.setFilter(Filter.ACTIVE_AND_RECENT);
        assertEquals(Filter.ACTIVE_AND_RECENT, new IndicatorStripSettings(config).getFilter(), "kept in the preferences");

        Properties file = new Properties();
        settings.toFile(file, "indicators.");
        assertEquals("ACTIVE_AND_RECENT", file.getProperty("indicators." + IndicatorStripSettings.FILTER_KEY));

        IndicatorStripSettings loaded = new IndicatorStripSettings(new Node());
        loaded.replaceWith(IndicatorStripSettings.fromFile(file, "indicators."));
        assertEquals(Filter.ACTIVE_AND_RECENT, loaded.getFilter());

        // a layout saved before filters existed
        file.remove("indicators." + IndicatorStripSettings.FILTER_KEY);
        loaded.replaceWith(IndicatorStripSettings.fromFile(file, "indicators."));
        assertEquals(Filter.ALL, loaded.getFilter());

        settings.setFilter(Filter.ALL);
        Properties allFile = new Properties();
        settings.toFile(allFile, "indicators.");
        assertNull(allFile.getProperty("indicators." + IndicatorStripSettings.FILTER_KEY), "the default is not written");
    }

    @Test
    void unknownStoredFilterShowsEveryChip() {
        Node config = new Node();
        for (String stored : new String[]{"SOMETHING_NEWER", "INACTIVE_ONLY"}) {
            config.setProperty(IndicatorStripSettings.FILTER_KEY, stored);
            assertEquals(Filter.ALL, new IndicatorStripSettings(config).getFilter(), stored);
        }
    }

    @Test
    void topDockKeepsOneRowAndSeatsActiveChipsFirst() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            data(1, 1, 1);
            strip.setOneRowWhenFiltered(true);
            strip.setFilter(Filter.ACTIVE_AND_RECENT);
            // the fan turns off: still recent, but the pump and the cut are on
            data(0, 1, 1);
            fitTo(roomFor(PUMP, 3));
            assertTrue(visible(PUMP), "the first active chip gets the seat");
            assertFalse(visible(FAN), "a recent off chip gives way");
            assertFalse(visible(CUT), "no room");
            JLabel more = strip.getMoreChipForTests();
            assertTrue(strip.isMoreChipShownForTests());
            assertEquals("+2 more", more.getText());
            assertEquals(TuningStyle.indicatorColors("red", "black")[0], more.getBackground(), "it hides an active chip");
            assertTrue(more.getToolTipText().contains(FAN + " off, " + CUT + " on"), more.getToolTipText());

            fitTo(10_000);
            assertTrue(visible(FAN) && visible(PUMP) && visible(CUT), "room for all");
            assertFalse(strip.isMoreChipShownForTests());
        });
    }

    @Test
    void moreChipIsNeutralWhenItHidesOnlyOffChips() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            data(1, 1, 1);
            strip.setOneRowWhenFiltered(true);
            strip.setFilter(Filter.ACTIVE_AND_RECENT);
            data(0, 1, 0);
            fitTo(roomFor(PUMP, 3));
            assertTrue(visible(PUMP));
            assertEquals("+2 more", strip.getMoreChipForTests().getText());
            assertEquals(TuningStyle.indicatorColors("white", "black")[0], strip.getMoreChipForTests().getBackground());
        });
    }

    @Test
    void oneRowOnlyWhenFilteredAndDockedInARow() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            data(1, 1, 1);
            strip.setOneRowWhenFiltered(true);
            fitTo(roomFor(PUMP, 3));
            assertTrue(visible(FAN) && visible(PUMP) && visible(CUT), "All indicators wraps");
            assertFalse(strip.isMoreChipShownForTests());

            strip.setOneRowWhenFiltered(false);
            strip.setFilter(Filter.ACTIVE_AND_RECENT);
            fitTo(roomFor(PUMP, 3));
            assertTrue(visible(FAN) && visible(PUMP) && visible(CUT), "at a side the chips wrap");
            assertFalse(strip.isMoreChipShownForTests());
            assertEquals(BorderLayout.NORTH, strip.getSummaryRowPlaceForTests());

            strip.setOneRowWhenFiltered(true);
            assertEquals(BorderLayout.WEST, strip.getSummaryRowPlaceForTests(), "the red or quiet chip starts the row");
        });
    }

    @Test
    void clickingMoreShowsEveryChip() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            data(1, 1, 1);
            strip.setOneRowWhenFiltered(true);
            strip.setFilter(Filter.ACTIVE_AND_RECENT);
            fitTo(roomFor(PUMP, 3));
            assertTrue(strip.isMoreChipShownForTests());
            click(strip.getMoreChipForTests());
            assertEquals(Filter.ALL, settings.getFilter());
            assertTrue(visible(FAN) && visible(PUMP) && visible(CUT));
        });
    }

    /** A content width with room for {@code channel}'s chip and a "+{@code candidates} more" chip only. */
    private int roomFor(String channel, int candidates) {
        TuningStyle.Chip probe = new TuningStyle.Chip();
        probe.setFont(strip.getMoreChipForTests().getFont());
        probe.setText("+" + candidates + " more");
        Insets insets = strip.getContent().getInsets();
        return insets.left + insets.right + chip(channel).getPreferredSize().width + IndicatorPanel.CHIP_HGAP
            + probe.getPreferredSize().width;
    }

    private void fitTo(int width) {
        strip.getContent().setSize(width, 40);
        strip.updateFilter();
    }

    private static void click(JLabel chip) {
        for (java.awt.event.MouseListener listener : chip.getMouseListeners()) {
            listener.mouseClicked(new MouseEvent(chip, MouseEvent.MOUSE_CLICKED, 0, MouseEvent.BUTTON1_DOWN_MASK,
                5, 5, 1, false, MouseEvent.BUTTON1));
        }
    }

    private JPopupMenu menuFor(IndicatorStrip.Entry chip) {
        JPopupMenu menu = new JPopupMenu();
        strip.fillMenu(menu, chip);
        return menu;
    }

    private static JCheckBoxMenuItem filterItem(JPopupMenu menu) {
        for (Component item : menu.getComponents()) {
            if (item instanceof JCheckBoxMenuItem
                && IndicatorStrip.ONLY_ACTIVE_AND_RECENT.equals(((JCheckBoxMenuItem) item).getText())) {
                return (JCheckBoxMenuItem) item;
            }
        }
        throw new AssertionError("no " + IndicatorStrip.ONLY_ACTIVE_AND_RECENT + " item");
    }

    private static void values(double fan, double pump, double cut) {
        SensorCentral.getInstance().setValue(fan, FAN);
        SensorCentral.getInstance().setValue(pump, PUMP);
        SensorCentral.getInstance().setValue(cut, CUT);
    }

    /** New output channels arrive. */
    private void data(double fan, double pump, double cut) {
        values(fan, pump, cut);
        strip.getIndicatorPanel().onLiveData(null);
    }

    private int index(String channel) {
        for (int i = 0; i < strip.getShown().size(); i++) {
            if (strip.getShown().get(i).model.getExpression().contains(channel)) {
                return i;
            }
        }
        throw new AssertionError(channel + " is not on the strip");
    }

    private String key(String channel) {
        return strip.getShown().get(index(channel)).key;
    }

    private TuningStyle.Chip chip(String channel) {
        return strip.getIndicatorPanel().chipAt(index(channel));
    }

    private boolean visible(String channel) {
        return chip(channel).isVisible();
    }
}
