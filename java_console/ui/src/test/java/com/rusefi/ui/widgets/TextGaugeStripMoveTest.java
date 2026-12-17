package com.rusefi.ui.widgets;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** A Tuning strip card is dragged to a new place in the strip, and the strip remembers the order. */
class TextGaugeStripMoveTest {
    private Node config;
    private TextGaugeStrip strip;

    @BeforeEach
    void createStrip() {
        UIContext uiContext = new UIContext();
        uiContext.iniFileState.setIniFileModelForTest(mock(IniFileModel.class));
        config = new Node();
        strip = new TextGaugeStrip(uiContext, config);
    }

    @AfterEach
    void destroyStrip() {
        strip.destroy();
    }

    private void layOut(int width, int height) {
        strip.getContent().setSize(width, height);
        strip.getContent().doLayout();
    }

    private JComponent card(int index) {
        return strip.getGaugeForTests(index).getContent();
    }

    private static void send(JComponent target, int id, Point inTarget, int modifiers) {
        target.dispatchEvent(new MouseEvent(target, id, System.currentTimeMillis(), modifiers,
            inTarget.x, inTarget.y, 1, false, id == MouseEvent.MOUSE_PRESSED || id == MouseEvent.MOUSE_RELEASED
            ? MouseEvent.BUTTON1 : MouseEvent.NOBUTTON));
    }

    /** Presses on card {@code from}, drags to {@code toInStrip} (strip coordinates) and lets go. */
    private void drag(int from, Point toInStrip) {
        JComponent source = card(from);
        Point start = new Point(source.getWidth() / 2, source.getHeight() / 2);
        send(source, MouseEvent.MOUSE_PRESSED, start, InputEvent.BUTTON1_DOWN_MASK);
        Point to = new Point(toInStrip.x - source.getX(), toInStrip.y - source.getY());
        send(source, MouseEvent.MOUSE_DRAGGED, to, InputEvent.BUTTON1_DOWN_MASK);
        send(source, MouseEvent.MOUSE_RELEASED, to, 0);
    }

    private static Point centreRightOf(Rectangle b) {
        return new Point(b.x + b.width * 3 / 4, b.y + b.height / 2);
    }

    @Test
    void draggingACardPastAnotherMovesItThere() {
        layOut(1600, 60);
        // past the middle of the third card: drop before the fourth
        drag(0, centreRightOf(card(2).getBounds()));
        assertEquals("1,2,0,3,4,5,6,7", config.getProperty(TextGaugeStrip.SLOTS, null));

        // back to the front
        layOut(1600, 60);
        drag(2, new Point(2, 30));
        assertEquals("0,1,2,3,4,5,6,7", config.getProperty(TextGaugeStrip.SLOTS, null));
    }

    @Test
    void draggingToTheEndPutsTheCardLast() {
        layOut(1600, 60);
        Rectangle last = card(7).getBounds();
        drag(1, new Point(last.x + last.width + 2, 30));
        assertEquals("0,2,3,4,5,6,7,1", config.getProperty(TextGaugeStrip.SLOTS, null));
    }

    @Test
    void aSmallJiggleIsAClickNotAMove() {
        layOut(1600, 60);
        Rectangle first = card(0).getBounds();
        drag(0, new Point(first.x + first.width / 2 + TextGaugeStrip.DRAG_THRESHOLD - 2, 30));
        assertNull(config.getProperty(TextGaugeStrip.SLOTS, null));
    }

    @Test
    void lettingGoOffTheStripCancels() {
        layOut(1600, 60);
        drag(0, new Point(400, 200));
        assertNull(config.getProperty(TextGaugeStrip.SLOTS, null));
    }

    @Test
    void theMarkerShowsOnlyWhereTheCardWouldMove() {
        layOut(1600, 60);
        JComponent source = card(3);
        Point start = new Point(source.getWidth() / 2, source.getHeight() / 2);
        send(source, MouseEvent.MOUSE_PRESSED, start, InputEvent.BUTTON1_DOWN_MASK);
        // still over itself: dropping here changes nothing
        send(source, MouseEvent.MOUSE_DRAGGED, new Point(start.x + 10, start.y), InputEvent.BUTTON1_DOWN_MASK);
        assertNull(strip.markerBounds());

        Rectangle first = card(0).getBounds();
        Point over = new Point(first.x + 2 - source.getX(), 30);
        send(source, MouseEvent.MOUSE_DRAGGED, over, InputEvent.BUTTON1_DOWN_MASK);
        Rectangle marker = strip.markerBounds();
        assertNotNull(marker);
        assertTrue(marker.x <= first.x && marker.x + marker.width >= first.x - 6, "in the gap before the first card");
        send(source, MouseEvent.MOUSE_RELEASED, over, 0);
        assertEquals("3,0,1,2,4,5,6,7", config.getProperty(TextGaugeStrip.SLOTS, null));
    }

    @Test
    void inAColumnTheHeightDecides() {
        strip.setVertical(true);
        layOut(200, 900);
        Rectangle fourth = card(3).getBounds();
        // far right of the column but low on the fourth card: drop after it
        drag(0, new Point(190, fourth.y + fourth.height * 3 / 4));
        assertEquals("1,2,3,0,4,5,6,7", config.getProperty(TextGaugeStrip.SLOTS, null));
    }

    @Test
    void theNewOrderIsKeptAfterAddingAndRemoving() {
        strip.move(0, 8);
        assertEquals("1,2,3,4,5,6,7,0", config.getProperty(TextGaugeStrip.SLOTS, null));
        strip.add(0, "IATGauge");
        strip.remove(8);
        assertEquals("8,1,2,3,4,5,6,7", config.getProperty(TextGaugeStrip.SLOTS, null));
    }
}
