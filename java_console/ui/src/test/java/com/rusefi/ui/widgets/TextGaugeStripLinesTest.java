package com.rusefi.ui.widgets;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import java.awt.Component;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** In a detached window the user puts cards on lines of their own choosing, and the window remembers them. */
class TextGaugeStripLinesTest {
    private static final int WIDE = 1300;
    private static final int TALL = 400;
    private UIContext uiContext;
    private Node config;
    private TextGaugeStrip strip;

    @BeforeEach
    void createStrip() {
        uiContext = new UIContext();
        uiContext.iniFileState.setIniFileModelForTest(mock(IniFileModel.class));
        config = new Node();
        strip = new TextGaugeStrip(uiContext, config);
        window(WIDE, TALL);
    }

    @AfterEach
    void destroyStrip() {
        strip.destroy();
    }

    private void window(int width, int height) {
        strip.fitWidth(width);
        strip.getContent().setSize(width, height);
        strip.getContent().doLayout();
    }

    private Rectangle card(int index) {
        return strip.getGaugeForTests(index).getContent().getBounds();
    }

    private String lines() {
        return config.getProperty(TextGaugeStrip.WINDOW_LINES, null);
    }

    private static void send(JComponent target, int id, Point inTarget, int modifiers) {
        target.dispatchEvent(new MouseEvent(target, id, System.currentTimeMillis(), modifiers,
            inTarget.x, inTarget.y, 1, false, id == MouseEvent.MOUSE_PRESSED || id == MouseEvent.MOUSE_RELEASED
            ? MouseEvent.BUTTON1 : MouseEvent.NOBUTTON));
    }

    /** Drags card {@code from} to {@code to} (strip coordinates); stops before letting go when asked. */
    private void drag(int from, Point to, boolean release) {
        JComponent source = strip.getGaugeForTests(from).getContent();
        Point start = new Point(source.getWidth() / 2, 20);
        send(source, MouseEvent.MOUSE_PRESSED, start, InputEvent.BUTTON1_DOWN_MASK);
        Point inSource = new Point(to.x - source.getX(), to.y - source.getY());
        send(source, MouseEvent.MOUSE_DRAGGED, inSource, InputEvent.BUTTON1_DOWN_MASK);
        if (release) {
            send(source, MouseEvent.MOUSE_RELEASED, inSource, 0);
            strip.getContent().doLayout();
        }
    }

    private void drag(int from, Point to) {
        drag(from, to, true);
    }

    @Test
    void untilACardIsMovedTheLinesFollowTheWidth() {
        assertNull(lines());
        for (int i = 0; i < 8; i++) {
            assertEquals(0, card(i).y, "a wide window has one line");
        }
    }

    @Test
    void droppingOnALinesBottomBandStartsANewLine() {
        Rectangle second = card(1);
        drag(0, new Point(second.x + 10, TALL - 8));
        assertEquals("7,1", lines());
        // the moved card is alone on the new line, as wide as the window's cards area
        JComponent moved = strip.getGaugeForTests(7).getContent();
        assertTrue(moved.getY() > card(0).y + card(0).height);
        assertTrue(moved.getWidth() > 1000);
    }

    @Test
    void aCardDroppedOnAnotherLineJoinsIt() {
        drag(0, new Point(card(1).x + 10, TALL - 8));
        assertEquals("7,1", lines());
        Rectangle alone = card(7);
        // left half of the card on line 2: before it
        drag(0, new Point(alone.x + 20, alone.y + 30));
        assertEquals("6,2", lines());
        assertEquals(card(6).y, card(7).y, "the two share line 2");
        // the second gauge, first after the earlier move, now sits before the first on line 2
        assertEquals("2,3,4,5,6,7,1,0", config.getProperty(TextGaugeStrip.SLOTS, null));
    }

    @Test
    void anEmptiedLineDisappears() {
        drag(0, new Point(card(1).x + 10, TALL - 8));
        Rectangle firstLine = card(0);
        // the lone card goes back up: line 2 is gone
        drag(7, new Point(firstLine.x + 5, firstLine.y + 30));
        assertEquals("8", lines());
        assertEquals(card(0).y, card(7).y);
    }

    @Test
    void aNarrowWindowFallsBackToAutomaticLinesAndKeepsTheUsersForLater() {
        drag(0, new Point(card(1).x + 10, TALL - 8));
        assertEquals("7,1", lines());
        // seven cards cannot share 600 px at 90 px each
        window(600, TALL);
        assertTrue(card(0).width >= TextGaugeStrip.MIN_CARD_WIDTH);
        assertEquals("7,1", lines(), "still saved");
        window(WIDE, TALL);
        assertEquals(card(0).y, card(6).y);
        assertTrue(card(7).y > card(6).y, "the user's lines again");
    }

    @Test
    void addingAndRemovingKeepTheLines() {
        drag(0, new Point(card(1).x + 10, TALL - 8));
        strip.add(8, "IATGauge");
        assertEquals("7,2", lines(), "added after the card on line 2");
        strip.add(0, "OilPressGauge");
        assertEquals("8,2", lines());
        strip.remove(9);
        strip.remove(8);
        assertEquals("8", lines(), "the emptied line is dropped");
    }

    @Test
    void automaticLinesForgetsTheUsersLines() {
        drag(0, new Point(card(1).x + 10, TALL - 8));
        JPopupMenu menu = strip.getGaugeForTests(0).createPopupMenu(uiContext, name -> { });
        JMenuItem auto = null;
        for (Component item : menu.getComponents()) {
            if (item instanceof JMenuItem && TextGaugeStrip.AUTO_LINES.equals(((JMenuItem) item).getText())) {
                auto = (JMenuItem) item;
            }
        }
        assertNotNull(auto);
        auto.doClick();
        strip.getContent().doLayout();
        assertNull(lines());
        assertEquals(card(0).y, card(7).y);
    }

    @Test
    void noMarkerWhereADropChangesNothing() {
        Rectangle first = card(0);
        drag(0, new Point(first.x + 10, first.y + 30), false);
        assertNull(strip.markerBounds(), "over its own place");
        drag(0, new Point(card(3).x + 10, card(3).y + 30), false);
        assertNotNull(strip.markerBounds());
        drag(0, new Point(card(3).x + 10, TALL - 8), false);
        Rectangle marker = strip.markerBounds();
        assertNotNull(marker);
        assertTrue(marker.width > marker.height, "a new line shows as a line across the window");
    }
}
