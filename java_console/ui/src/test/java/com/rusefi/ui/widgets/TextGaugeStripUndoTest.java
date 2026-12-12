package com.rusefi.ui.widgets;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.UndoTimeline;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import java.awt.Component;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Tuning strip edits go on the console's undo timeline and come back exactly as they were. */
class TextGaugeStripUndoTest {
    private static final int WIDTH = 1600;
    private UIContext uiContext;
    private Node config;
    private TextGaugeStrip strip;
    private UndoTimeline.Source source;

    @BeforeEach
    void createStrip() {
        uiContext = new UIContext();
        uiContext.iniFileState.setIniFileModelForTest(mock(IniFileModel.class));
        config = new Node();
        strip = new TextGaugeStrip(uiContext, config);
        strip.setUndoAvailableForTests(true);
        source = strip.getUndoSourceForTests();
        layOut();
    }

    @AfterEach
    void destroyStrip() {
        strip.destroy();
    }

    private void layOut() {
        JComponent content = strip.getContent();
        content.setSize(WIDTH, content.getPreferredSize().height);
        content.doLayout();
    }

    private void drag(JComponent target, int dx) {
        int x = target.getWidth() / 2;
        int y = target.getHeight() / 2;
        send(target, MouseEvent.MOUSE_PRESSED, x, y, InputEvent.BUTTON1_DOWN_MASK, MouseEvent.BUTTON1);
        send(target, MouseEvent.MOUSE_DRAGGED, x + dx / 2, y, InputEvent.BUTTON1_DOWN_MASK, MouseEvent.NOBUTTON);
        send(target, MouseEvent.MOUSE_DRAGGED, x + dx, y, InputEvent.BUTTON1_DOWN_MASK, MouseEvent.NOBUTTON);
        send(target, MouseEvent.MOUSE_RELEASED, x + dx, y, 0, MouseEvent.BUTTON1);
        layOut();
    }

    private static void send(JComponent target, int id, int x, int y, int modifiers, int button) {
        target.dispatchEvent(new MouseEvent(target, id, System.currentTimeMillis(), modifiers, x, y, x, y, 1,
            false, button));
    }

    private static JMenuItem item(JPopupMenu menu, String text) {
        for (Component component : menu.getComponents()) {
            if (component instanceof JMenuItem && text.equals(((JMenuItem) component).getText())) {
                return (JMenuItem) component;
            }
        }
        return fail("no " + text + " item");
    }

    private String slots() {
        return config.getProperty(TextGaugeStrip.SLOTS, null);
    }

    @Test
    void aFreshStripHasNothingToUndo() {
        assertEquals(UndoTimeline.NONE, source.undoStamp());
        assertEquals(UndoTimeline.NONE, source.redoStamp());
        assertSame(null, uiContext.undoTimeline.next(true));
    }

    @Test
    void addAndRemoveAreUndoneAndRedone() {
        strip.add(1, "IATGauge");
        strip.remove(4);
        assertEquals("0,8,1,2,4,5,6,7", slots());

        assertSame(source, uiContext.undoTimeline.next(true));
        assertEquals(TextGaugeStrip.REMOVED, source.undo());
        assertEquals("0,8,1,2,3,4,5,6,7", slots());
        assertEquals(9, strip.getGaugeCountForTests());

        assertEquals(TextGaugeStrip.ADDED, source.undo());
        assertEquals(8, strip.getGaugeCountForTests());
        assertEquals(UndoTimeline.NONE, source.undoStamp());

        assertEquals(TextGaugeStrip.ADDED, source.redo());
        assertEquals("IATGauge", config.getChild("gauge_8").getProperty("channel", null));
        assertEquals(TextGaugeStrip.REMOVED, source.redo());
        assertEquals("0,8,1,2,4,5,6,7", slots());
        assertEquals(UndoTimeline.NONE, source.redoStamp());
    }

    @Test
    void aNewEditForgetsTheUndoneSteps() {
        strip.move(0, 3);
        source.undo();
        assertNotEquals(UndoTimeline.NONE, source.redoStamp());
        strip.remove(0);
        assertEquals(UndoTimeline.NONE, source.redoStamp());
    }

    @Test
    void aMoveThatChangesNothingIsNoStep() {
        strip.move(2, 3);
        assertEquals(UndoTimeline.NONE, source.undoStamp());
    }

    @Test
    void theCardMenuEditsAreUndoneWithTheCardsRebuilt() {
        TextGauge gauge = strip.getGaugeForTests(2);
        JPopupMenu menu = gauge.createPopupMenu(uiContext, name -> { });
        item(menu, TextGaugeDisplay.CURVE.getLabel()).doClick();
        assertEquals(TextGaugeDisplay.CURVE, strip.getGaugeForTests(2).getDisplay());

        assertEquals(TextGauge.TYPE_CHANGED, source.undo());
        assertNotSame(gauge, strip.getGaugeForTests(2), "cards are built afresh from the restored settings");
        assertEquals(TextGaugeDisplay.COMBINED, strip.getGaugeForTests(2).getDisplay());

        assertEquals(TextGauge.TYPE_CHANGED, source.redo());
        assertEquals(TextGaugeDisplay.CURVE, strip.getGaugeForTests(2).getDisplay());
    }

    @Test
    void aDividerDragIsOneStep() {
        double before = config.getChild("gauge_0").getDoubleProperty(TextGaugeStrip.WEIGHT, 1);
        drag(strip.getDividerForTests(0), 60);
        assertNotEquals(before, config.getChild("gauge_0").getDoubleProperty(TextGaugeStrip.WEIGHT, 1));

        assertEquals(TextGaugeStrip.RESIZED, source.undo());
        assertEquals(UndoTimeline.NONE, source.undoStamp(), "the whole drag is undone at once");
        layOut();
        assertEquals(before, config.getChild("gauge_0").getDoubleProperty(TextGaugeStrip.WEIGHT, 1));
        // the restored divider works like the one before
        drag(strip.getDividerForTests(0), 60);
        assertEquals(TextGaugeStrip.RESIZED, source.undo());
    }

    @Test
    void theHeightGripDragIsUndone() {
        drag(strip.getHeightGripForTests(), 0);
        assertEquals(UndoTimeline.NONE, source.undoStamp(), "a press without a change is no step");
        JComponent grip = strip.getHeightGripForTests();
        int x = grip.getWidth() / 2;
        send(grip, MouseEvent.MOUSE_PRESSED, x, 0, InputEvent.BUTTON1_DOWN_MASK, MouseEvent.BUTTON1);
        grip.dispatchEvent(new MouseEvent(grip, MouseEvent.MOUSE_DRAGGED, System.currentTimeMillis(),
            InputEvent.BUTTON1_DOWN_MASK, x, 40, x, 40, 1, false, MouseEvent.NOBUTTON));
        send(grip, MouseEvent.MOUSE_RELEASED, x, 40, 0, MouseEvent.BUTTON1);
        assertNotNull(config.getProperty(TextGaugeStrip.HEIGHT, null));

        assertEquals(TextGaugeStrip.HEIGHT_CHANGED, source.undo());
        assertNull(config.getProperty(TextGaugeStrip.HEIGHT, null));
    }

    @Test
    void stepsAreCapped() {
        for (int i = 0; i < TextGaugeStrip.UNDO_LIMIT + 5; i++) {
            strip.move(0, 2);
        }
        int undone = 0;
        while (source.undoStamp() != UndoTimeline.NONE) {
            source.undo();
            undone++;
        }
        assertEquals(TextGaugeStrip.UNDO_LIMIT, undone);
    }

    @Test
    void theStripLeavesTheTimelineWhenDestroyed() {
        strip.move(0, 3);
        assertSame(source, uiContext.undoTimeline.next(true));
        strip.destroy();
        assertSame(null, uiContext.undoTimeline.next(true));
    }

    @Test
    void undoInADetachedGridKeepsTheNumbersSizedToTheirCells() throws Exception {
        float usual = strip.getGaugeForTests(0).getValueFontSizeForTests();
        strip.fitWidth(700);
        JComponent content = strip.getContent();
        content.setSize(700, 600);
        content.doLayout();
        content.dispatchEvent(new java.awt.event.ComponentEvent(content, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
        javax.swing.SwingUtilities.invokeAndWait(() -> { });
        float grown = strip.getGaugeForTests(0).getValueFontSizeForTests();
        assertTrue(grown > usual);

        strip.move(0, 3);
        source.undo();
        // the window keeps its size: the cards are laid out again, but no resize reaches the strip
        content.doLayout();
        javax.swing.SwingUtilities.invokeAndWait(() -> { });
        assertEquals(grown, strip.getGaugeForTests(0).getValueFontSizeForTests(), 0.01,
            "the rebuilt cards fit their numbers to their cells again");
    }
}
