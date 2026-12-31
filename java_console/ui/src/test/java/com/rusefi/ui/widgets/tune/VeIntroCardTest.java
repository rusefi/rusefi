package com.rusefi.ui.widgets.tune;

import com.rusefi.core.preferences.storage.Node;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Checks readiness timing, accessible status and the difference between temporary and saved visibility. */
class VeIntroCardTest {
    @Test
    void foldsOnlyAfterContinuousReadinessAndOpensForFailures() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeIntroCard card = new VeIntroCard(new Node(), () -> {}, () -> {});
            card.show(List.of(new VeIntroCard.Item(true, "Ready")), List.of("Details"));
            for (int time = 0; time <= 2; time++) {
                card.fold("Ready", true, time);
                assertEquals(time == 2, card.isFolded());
            }
            card.open(true);
            assertFalse(card.isFolded());
            card.open(false);
            assertTrue(card.isFolded());
            card.fold("Ready", false, 3);
            assertTrue(card.isFolded());
            card.fold("Ready", false, 4);
            assertFalse(card.isFolded());
            card.fold("Ready", true, 10);
            assertFalse(card.isFolded());
        });
    }

    @Test
    void checklistUpdatesAccessibleStatusAndRemovesOldStartDetails() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeIntroCard card = new VeIntroCard(new Node(), () -> {}, () -> {});
            card.show(List.of(new VeIntroCard.Item(false, "RPM < 900")), List.of("First", "Second"));
            assertEquals("To do: RPM < 900\n", card.textForUnitTest());
            JLabel item = (JLabel) card.checks.getComponent(0);
            assertTrue(item.getToolTipText().contains("RPM &lt; 900"));
            assertNotNull(item.getIcon());
            assertTrue(card.whatStartDoes.isVisible());
            assertEquals("First\nSecond\n", card.factsForUnitTest());

            card.show(List.of(new VeIntroCard.Item(true, "RPM < 900")), List.of());
            assertEquals("Done: RPM < 900\n", card.textForUnitTest());
            assertFalse(card.whatStartDoes.isVisible());
            assertEquals("", card.factsForUnitTest());
        });
    }

    @Test
    void hidingOnceIsIndependentOfTheSavedPreference() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Node settings = new Node();
            settings.setProperty(VeIntroCard.HIDDEN_KEY, "invalid");
            AtomicInteger saved = new AtomicInteger();
            AtomicInteger closed = new AtomicInteger();
            VeIntroCard card = new VeIntroCard(settings, saved::incrementAndGet, closed::incrementAndGet);
            assertFalse(card.dontShow.isSelected());
            card.hide.doClick(0);
            assertEquals(1, closed.get());
            assertEquals(0, saved.get());
            card.dontShow.doClick(0);
            assertEquals(1, saved.get());
            VeIntroCard reopened = new VeIntroCard(settings, saved::incrementAndGet, closed::incrementAndGet);
            assertTrue(reopened.dontShow.isSelected());
            reopened.dontShow.doClick(0);
            assertFalse(VeIntroCard.hidden(settings));
            assertEquals(2, saved.get());
            assertEquals(1, closed.get());
        });
    }

    private static void layoutAll(Container parent) {
        parent.doLayout();
        for (Component child : parent.getComponents()) {
            if (child instanceof Container) {
                layoutAll((Container) child);
            }
        }
    }

    @Test
    void shortCardScrollsBelowTheControls() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeIntroCard card = new VeIntroCard(new Node(), () -> {}, () -> {});
            card.show(List.of(new VeIntroCard.Item(true, "Connected")), List.of("One", "Two", "Three"));
            int width = 1000;
            card.setSize(width, card.getMinimumSize().height);
            layoutAll(card);
            assertTrue(card.scroll.getVerticalScrollBar().isVisible());
            for (AbstractButton button : List.of(card.hide, card.dontShow, card.whatStartDoes)) {
                assertTrue(button.getWidth() > 0);
                assertTrue(SwingUtilities.convertRectangle(button.getParent(), button.getBounds(), card)
                    .getMaxY() <= card.scroll.getY());
            }
            card.setSize(width, card.heightFor(width));
            layoutAll(card);
            assertFalse(card.scroll.getVerticalScrollBar().isVisible());
        });
    }
}
