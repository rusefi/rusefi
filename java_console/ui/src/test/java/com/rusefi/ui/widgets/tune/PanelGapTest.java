package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.DialogModel;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.laf.GradientTitleBorder;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static com.rusefi.ui.widgets.tune.PanelDividerTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** [tag:panel_gap] Panels and command buttons keep an even distance from each other. */
class PanelGapTest {
    private static final int WIDTH = 1200;
    private static final int HEIGHT = 800;
    private static final int MARGIN = GradientTitleBorder.VERTICAL_MARGIN;

    @Test
    void panelsSideBySideAreOneGapApart() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page("xAxis", "settings", null, "settings2", null);
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            Rectangle first = onPage(widget, find(widget.getContentPane(), "Settings"));
            Rectangle second = onPage(widget, find(widget.getContentPane(), "More settings"));
            assertEquals(PanelGap.SIZE, second.x - (first.x + first.width));
        });
    }

    @Test
    void outlinesOfStackedPanelsAreOneGapApart() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page(null, "settings", null, "settings2", null);
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            Rectangle first = onPage(widget, find(widget.getContentPane(), "Settings"));
            Rectangle second = onPage(widget, find(widget.getContentPane(), "More settings"));
            int firstOutlineBottom = first.y + first.height - MARGIN;
            int secondOutlineTop = second.y + MARGIN;
            assertEquals(PanelGap.SIZE, secondOutlineTop - firstOutlineBottom);
        });
    }

    @Test
    void westAndEastPanelsWrapWithGapsBetweenOnly() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page(null, "settings", "West", "settings2", "East");
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            Component firstPanel = find(widget.getContentPane(), "Settings");
            Rectangle first = onPage(widget, firstPanel);
            Rectangle second = onPage(widget, find(widget.getContentPane(), "More settings"));
            assertEquals(PanelGap.SIZE, second.x - (first.x + first.width));
            assertEquals(0, firstPanel.getX(), "no gap before the first panel");
        });
    }

    @Test
    void aHiddenPanelLeavesNoGapBehind() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page("xAxis", "settings", null, "settings2", null);
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            PanelGap gap = find(widget.getContentPane(), PanelGap.class);
            assertTrue(gap.isActive());
            find(widget.getContentPane(), "Settings").setVisible(false);
            assertFalse(gap.isActive());
            assertEquals(0, gap.getPreferredSize().width);
        });
    }

    @Test
    void aDividerTakesThePlaceOfTheGap() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page("xAxis", "settings", null, "table1", null);
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            PanelDivider divider = find(widget.getContentPane(), PanelDivider.class);
            Container row = divider.getParent();
            assertEquals(3, row.getComponentCount(), "settings, divider, table: no gap left over");
            assertEquals(PanelGap.SIZE, divider.getWidth());
        });
    }

    @Test
    void stackedCurvesKeepTheirDivider() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page(null, "curve1", null, "curve2", null);
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            PanelDivider divider = find(widget.getContentPane(), PanelDivider.class);
            assertNotNull(divider);
            for (Component child : divider.getParent().getComponents()) {
                assertTrue(child == divider || !(child instanceof PanelGap), "the gap became the divider");
            }
        });
    }

    @Test
    void commandButtonsAreSpacedAndTheirNotesMuted() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<DialogModel.DialogEntry> entries = new ArrayList<>();
            entries.add(new DialogModel.DialogEntry(DialogModel.DialogEntry.Kind.FIELD,
                new DialogModel.Field(null, "Pick one of these")));
            entries.add(command("First"));
            entries.add(new DialogModel.DialogEntry(DialogModel.DialogEntry.Kind.FIELD,
                new DialogModel.Field(null, "What the first one does")));
            entries.add(command("Second"));
            entries.add(command("Third"));
            DialogModel dialog = new DialogModel("commands", "Commands", Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                0, Collections.emptyList(), null, null, entries);
            CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
            widget.update(dialog, ini(), image());
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);

            JButton second = button(widget, "Second");
            JButton third = button(widget, "Third");
            assertEquals(CalibrationFieldFactory.COMMAND_GAP,
                onPage(widget, third).y - (onPage(widget, second).y + second.getHeight()));

            JLabel heading = label(widget, "Pick one of these");
            JLabel note = label(widget, "What the first one does");
            assertEquals(TuningStyle.muted(), note.getForeground(), "a note under a button is muted");
            assertNotEquals(TuningStyle.muted(), heading.getForeground(), "text before any button is not");
            assertFalse(note.isOpaque(), "plain text has no background strip of its own");
        });
    }

    private static DialogModel.DialogEntry command(String name) {
        return new DialogModel.DialogEntry(DialogModel.DialogEntry.Kind.COMMAND,
            new DialogModel.Command(name, "cmd_" + name));
    }

    private static JButton button(CalibrationDialogWidget widget, String text) {
        for (JButton button : all(widget.getContentPane(), JButton.class)) {
            if (text.equals(button.getText())) {
                return button;
            }
        }
        throw new AssertionError("no button " + text);
    }

    private static JLabel label(CalibrationDialogWidget widget, String text) {
        for (JLabel label : all(widget.getContentPane(), JLabel.class)) {
            if (text.equals(label.getText())) {
                return label;
            }
        }
        throw new AssertionError("no label " + text);
    }

    private static <T> List<T> all(Container container, Class<T> type) {
        List<T> found = new ArrayList<>();
        for (Component component : container.getComponents()) {
            if (type.isInstance(component)) {
                found.add(type.cast(component));
            }
            if (component instanceof Container) {
                found.addAll(all((Container) component, type));
            }
        }
        return found;
    }

    private static Rectangle onPage(CalibrationDialogWidget widget, Component component) {
        return SwingUtilities.convertRectangle(component.getParent(), component.getBounds(), widget.getViewportPane());
    }

}
