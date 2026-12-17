package com.rusefi.ui.widgets;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.JComponent;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Tuning strip cards share the row's width by dragging the dividers, and the grip sets every card's height. */
class TextGaugeStripResizeTest {
    private static final int WIDTH = 1600;
    private UIContext uiContext;
    private Node config;
    private TextGaugeStrip strip;

    @BeforeEach
    void createStrip() {
        uiContext = new UIContext();
        uiContext.iniFileState.setIniFileModelForTest(mock(IniFileModel.class));
        config = new Node();
        strip = new TextGaugeStrip(uiContext, config);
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

    private int width(int card) {
        return strip.getGaugeForTests(card).getContent().getWidth();
    }

    private int height(int card) {
        return strip.getGaugeForTests(card).getContent().getHeight();
    }

    /** Presses at the middle of {@code target}, drags by (dx, dy) and lets go, as the mouse would. */
    private void drag(JComponent target, int dx, int dy) {
        int x = target.getWidth() / 2;
        int y = target.getHeight() / 2;
        int screenY = 500;
        send(target, MouseEvent.MOUSE_PRESSED, x, y, screenY, InputEvent.BUTTON1_DOWN_MASK, MouseEvent.BUTTON1, 1);
        send(target, MouseEvent.MOUSE_DRAGGED, x + dx, y + dy, screenY + dy, InputEvent.BUTTON1_DOWN_MASK,
            MouseEvent.NOBUTTON, 1);
        send(target, MouseEvent.MOUSE_RELEASED, x + dx, y + dy, screenY + dy, 0, MouseEvent.BUTTON1, 1);
        layOut();
    }

    private static void doubleClick(JComponent target) {
        send(target, MouseEvent.MOUSE_CLICKED, 2, 2, 500, 0, MouseEvent.BUTTON1, 2);
    }

    private static void send(JComponent target, int id, int x, int y, int screenY, int modifiers, int button,
                             int clicks) {
        target.dispatchEvent(new MouseEvent(target, id, System.currentTimeMillis(), modifiers, x, y, x, screenY,
            clicks, false, button));
    }

    @Test
    void cardsShareTheRowEquallyAndFillIt() {
        int inner = WIDTH - strip.getContent().getInsets().left - strip.getContent().getInsets().right;
        for (int i = 1; i < 8; i++) {
            assertTrue(Math.abs(width(i) - width(0)) <= 8, "equal shares, rounding aside");
        }
        JComponent last = strip.getGaugeForTests(7).getContent();
        JComponent add = strip.getAddButtonForTests();
        assertEquals(strip.getContent().getInsets().left + inner, add.getX() + add.getWidth(), "the + ends the row");
        assertTrue(add.getX() > last.getX() + last.getWidth());
    }

    @Test
    void draggingADividerMovesWidthBetweenItsTwoCardsOnly() {
        int first = width(0);
        int second = width(1);
        int third = width(2);
        drag(strip.getDividerForTests(0), 100, 0);
        assertEquals(first + 100, width(0), 1);
        assertEquals(second - 100, width(1), 1);
        assertEquals(third, width(2), 1);
        assertNotNull(config.getChild("gauge_0").getProperty(TextGaugeStrip.WEIGHT, null));

        // a strip made again from the same settings has the same widths
        TextGaugeStrip restored = new TextGaugeStrip(uiContext, config);
        try {
            restored.getContent().setSize(WIDTH, restored.getContent().getPreferredSize().height);
            restored.getContent().doLayout();
            assertEquals(first + 100, restored.getGaugeForTests(0).getContent().getWidth(), 1);
        } finally {
            restored.destroy();
        }
    }

    @Test
    void aCardNeverGetsNarrowerThanTheMinimum() {
        int pair = width(0) + width(1);
        drag(strip.getDividerForTests(0), -1000, 0);
        assertEquals(TextGaugeStrip.MIN_CARD_WIDTH, width(0), 1);
        assertEquals(pair - TextGaugeStrip.MIN_CARD_WIDTH, width(1), 1);
    }

    @Test
    void doubleClickingADividerMakesItsCardsEqual() {
        drag(strip.getDividerForTests(2), 120, 0);
        assertNotEquals(width(2), width(3));
        doubleClick(strip.getDividerForTests(2));
        layOut();
        assertEquals(width(2), width(3), 1);
    }

    @Test
    void aMovedCardKeepsItsWidth() {
        drag(strip.getDividerForTests(0), 150, 0);
        int wide = width(0);
        strip.move(0, 5);
        layOut();
        assertEquals(wide, width(4), 1);
    }

    @Test
    void theGripSetsEveryCardsHeightAndGrowsTheNumber() {
        int usual = height(0);
        float usualFont = strip.getGaugeForTests(0).getValueFontSizeForTests();
        drag(strip.getHeightGripForTests(), 0, 40);
        assertEquals(usual + 40, height(0));
        assertEquals(usual + 40, height(7));
        assertTrue(strip.getGaugeForTests(0).getValueFontSizeForTests() > usualFont);
        assertEquals(usual + 40, config.getIntProperty(TextGaugeStrip.HEIGHT, -1));

        // never below the usual height
        drag(strip.getHeightGripForTests(), 0, -200);
        assertEquals(usual, height(0));
        assertNull(config.getProperty(TextGaugeStrip.HEIGHT, null));
        assertEquals(usualFont, strip.getGaugeForTests(0).getValueFontSizeForTests());

        // nor above the limit
        drag(strip.getHeightGripForTests(), 0, 1000);
        assertEquals(TextGaugeStrip.MAX_HEIGHT, height(0));

        doubleClick(strip.getHeightGripForTests());
        layOut();
        assertEquals(usual, height(0));
    }

    @Test
    void atTheBottomEdgeTheGripIsOnTopAndDraggingUpGrows() {
        strip.setGripOnTop(true);
        layOut();
        JComponent grip = strip.getHeightGripForTests();
        assertTrue(grip.getY() < strip.getGaugeForTests(0).getContent().getY());
        int usual = height(0);
        drag(grip, 0, -30);
        assertEquals(usual + 30, height(0));
    }

    @Test
    void aColumnKeepsTheRowHeightOutAndHasNoHeightGrip() {
        drag(strip.getHeightGripForTests(), 0, 60);
        float tall = strip.getGaugeForTests(0).getValueFontSizeForTests();
        strip.setVertical(true);
        assertTrue(strip.getGaugeForTests(0).getValueFontSizeForTests() < tall, "the row's height is not a column's");
        assertNull(strip.getHeightGripForTests().getParent());
        // back in a row the height returns
        strip.setVertical(false);
        assertEquals(tall, strip.getGaugeForTests(0).getValueFontSizeForTests());
    }

    private void layOutColumn() {
        JComponent content = strip.getContent();
        content.setSize(220, content.getPreferredSize().height);
        content.doLayout();
    }

    @Test
    void inAColumnTheGapUnderACardSetsItsOwnHeight() {
        strip.setVertical(true);
        layOutColumn();
        int usual = height(2);
        float usualFont = strip.getGaugeForTests(2).getValueFontSizeForTests();
        JComponent divider = strip.getDividerForTests(2);
        assertEquals(TextGaugeStrip.COLUMN_DIVIDER_TOOLTIP, divider.getToolTipText());
        assertTrue(divider.getY() >= strip.getGaugeForTests(2).getContent().getY() + usual, "under its card");

        drag(divider, 0, 50);
        layOutColumn();
        assertEquals(usual + 50, height(2));
        assertEquals(usual, height(1), "the others keep theirs");
        assertEquals(usual, height(3));
        assertTrue(strip.getGaugeForTests(2).getValueFontSizeForTests() > usualFont);
        assertTrue(strip.getGaugeForTests(3).getContent().getY() >= strip.getGaugeForTests(2).getContent().getY()
            + usual + 50, "the cards below move down");

        // never below the usual height, nor above the limit
        drag(strip.getDividerForTests(2), 0, -500);
        layOutColumn();
        assertEquals(usual, height(2));
        assertNull(config.getChild("gauge_2").getProperty(TextGaugeStrip.COLUMN_HEIGHT, null));
        drag(strip.getDividerForTests(2), 0, 1000);
        layOutColumn();
        assertEquals(TextGaugeStrip.MAX_HEIGHT, height(2));

        doubleClick(strip.getDividerForTests(2));
        layOutColumn();
        assertEquals(usual, height(2));
    }

    @Test
    void columnAndRowHeightsAreKeptApart() {
        strip.setVertical(true);
        layOutColumn();
        drag(strip.getDividerForTests(0), 0, 40);
        int columnHeight = strip.getColumnHeightForTests(0);
        strip.setVertical(false);
        layOut();
        assertEquals(height(1), height(0), "a row keeps one height for every card");
        strip.setVertical(true);
        layOutColumn();
        assertEquals(columnHeight, height(0));
    }

    @Test
    void theLastCardInAColumnHasAGapToo() {
        strip.setVertical(true);
        layOutColumn();
        int usual = height(7);
        drag(strip.getDividerForTests(7), 0, 30);
        layOutColumn();
        assertEquals(usual + 30, height(7));
    }

    @Test
    void aDetachedGridGrowsTheNumbersWithItsCells() throws Exception {
        float usual = strip.getGaugeForTests(0).getValueFontSizeForTests();
        strip.fitWidth(700);
        JComponent content = strip.getContent();
        content.setSize(700, 600);
        content.doLayout();
        content.dispatchEvent(new java.awt.event.ComponentEvent(content, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
        javax.swing.SwingUtilities.invokeAndWait(() -> { });
        assertTrue(strip.getGaugeForTests(0).getValueFontSizeForTests() > usual);
    }

    @Test
    void aDetachedGridsPreferredHeightDoesNotFollowItsGrownNumbers() throws Exception {
        strip.fitWidth(1800);
        JComponent content = strip.getContent();
        int before = content.getPreferredSize().height;
        // a tall window: one line of cards, each grows its number to the cell
        content.setSize(1800, 700);
        content.doLayout();
        content.dispatchEvent(new java.awt.event.ComponentEvent(content, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
        javax.swing.SwingUtilities.invokeAndWait(() -> { });
        assertTrue(strip.getGaugeForTests(0).getValueFontSizeForTests()
            > new TextGaugeStrip(uiContext, new Node()).getGaugeForTests(0).getValueFontSizeForTests(),
            "the numbers did grow");
        // otherwise a window laying the strip out at its preferred height makes the cells, and the numbers, grow on
        assertEquals(before, content.getPreferredSize().height, "the grid's preferred height ignores the grown numbers");
    }

    @Test
    void aDetachedGridKeepsThePlusInItsOwnSlimColumn() {
        // wide enough for all eight cards in one row
        strip.fitWidth(1800);
        JComponent content = strip.getContent();
        content.setSize(1800, 160);
        content.doLayout();
        JComponent add = strip.getAddButtonForTests();
        JComponent last = strip.getGaugeForTests(7).getContent();
        for (int i = 0; i < 8; i++) {
            assertEquals(0, strip.getGaugeForTests(i).getContent().getY(), "one row of cards");
            assertEquals(160, height(i), "the cards fill the height; no row is kept for the +");
        }
        assertEquals(0, add.getY());
        assertEquals(160, add.getHeight());
        assertTrue(add.getWidth() < 40, "slim, not a card-sized cell");
        assertTrue(add.getX() >= last.getX() + last.getWidth(), "after the last card");

        // two rows of four: the + still runs down the right
        strip.fitWidth(700);
        content.setSize(700, 300);
        content.doLayout();
        assertEquals(strip.getGaugeForTests(0).getContent().getY(), strip.getGaugeForTests(3).getContent().getY());
        assertTrue(strip.getGaugeForTests(4).getContent().getY() > 0, "the fifth card starts the second row");
        assertEquals(300, add.getHeight());
        assertTrue(add.getX() >= strip.getGaugeForTests(3).getContent().getX()
            + strip.getGaugeForTests(3).getContent().getWidth());
    }

    private void layOutGrid() {
        strip.fitWidth(700);
        strip.getContent().setSize(700, 300);
        strip.getContent().doLayout();
    }

    @Test
    void inADetachedGridTheDividersShareEachRowsWidth() {
        layOutGrid();
        // four to a row: no divider between the end of one row and the start of the next
        assertTrue(strip.getDividerForTests(0).isVisible());
        assertFalse(strip.getDividerForTests(3).isVisible(), "the fourth card ends its row");
        int first = width(0);
        int second = width(1);
        int third = width(2);
        int nextRow = width(4);

        // the test's drag re-lays the strip out as a docked row, so lay it out as the grid again
        JComponent divider = strip.getDividerForTests(0);
        int x = divider.getWidth() / 2;
        int y = divider.getHeight() / 2;
        send(divider, MouseEvent.MOUSE_PRESSED, x, y, 500, InputEvent.BUTTON1_DOWN_MASK, MouseEvent.BUTTON1, 1);
        send(divider, MouseEvent.MOUSE_DRAGGED, x + 40, y, 500, InputEvent.BUTTON1_DOWN_MASK, MouseEvent.NOBUTTON, 1);
        send(divider, MouseEvent.MOUSE_RELEASED, x + 40, y, 500, 0, MouseEvent.BUTTON1, 1);
        layOutGrid();

        assertEquals(first + 40, width(0), 1);
        assertEquals(second - 40, width(1), 1);
        assertEquals(third, width(2), 1);
        assertEquals(nextRow, width(4), 1, "the other row keeps its widths");
        assertEquals(TextGaugeStrip.DIVIDER_TOOLTIP, divider.getToolTipText());

        doubleClick(strip.getDividerForTests(0));
        layOutGrid();
        assertEquals(width(1), width(0), 1);
    }
}
