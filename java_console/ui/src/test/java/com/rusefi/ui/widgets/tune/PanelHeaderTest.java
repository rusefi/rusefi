package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.DialogModel;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.PanelModel;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.laf.GradientTitleBorder;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.rusefi.ui.widgets.tune.PanelDividerTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** [tag:panel_header] A titled panel's title, links and "About this section" share one line. */
class PanelHeaderTest {
    private static final int WIDTH = 1200;
    private static final int HEIGHT = 800;
    private static final int LINE_BOTTOM = GradientTitleBorder.VERTICAL_MARGIN + GradientTitleBorder.TITLE_HEIGHT;

    @Test
    void aboutThisSectionSitsOnTheTitleLine() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel panel = helpedPanel(Collections.singletonList(new DialogModel.Field("mode", "Mode")));
            JButton about = (JButton) find(panel, "topicHelpButton");
            Rectangle aboutArea = in(panel, about);
            GradientTitleBorder border = (GradientTitleBorder) panel.getBorder();
            int lineBottom = GradientTitleBorder.VERTICAL_MARGIN
                + Math.max(GradientTitleBorder.TITLE_HEIGHT, about.getPreferredSize().height);

            assertTrue(aboutArea.y + aboutArea.height <= lineBottom + 2, "on the title line, not under it");
            assertTrue(aboutArea.x > border.titleWidth(panel), "right of the title");
            assertTrue(aboutArea.x + aboutArea.width > panel.getWidth() - 30, "at the right end");

            Component field = find(panel, JComboBox.class);
            assertTrue(in(panel, field).y >= aboutArea.y + aboutArea.height, "the settings start below the line");
            assertTrue(in(panel, field).y < lineBottom + 16, "with no extra line in between");
        });
    }

    @Test
    void aGuideLinkJoinsAboutOnTheTitleLine() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel panel = helpedPanel(Arrays.asList(
                new DialogModel.Field(null, "https://wiki.rusefi.com/Fuel"),
                new DialogModel.Field("mode", "Mode")));
            GradientTitleBorder border = (GradientTitleBorder) panel.getBorder();
            assertNull(border.getLinkText(), "the border paints no link over the About button");

            JButton about = (JButton) find(panel, "topicHelpButton");
            JLabel guide = null;
            for (Component child : about.getParent().getComponents()) {
                if (child instanceof JLabel) {
                    guide = (JLabel) child;
                }
            }
            assertNotNull(guide);
            assertEquals("Helped guide ↗", guide.getText());
            assertTrue(in(panel, guide).x + in(panel, guide).width < in(panel, about).x, "left of About");
            assertEquals(in(panel, about).y + in(panel, about).height / 2,
                in(panel, guide).y + in(panel, guide).height / 2, 2, "on the same line");
        });
    }

    @Test
    void aTitledPanelWithoutHelpKeepsItsTitleLine() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CalibrationDialogWidget widget = page(null, "settings", null, "settings2", null);
            layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
            JPanel panel = (JPanel) find(widget.getContentPane(), "Settings");
            assertNull(find(panel, "topicHelpButton"));
            // the title line is a header row of its own height, so the settings start where they did
            Component field = find(panel, JComboBox.class);
            Rectangle inPanel = SwingUtilities.convertRectangle(field.getParent(), field.getBounds(), panel);
            assertTrue(inPanel.y >= LINE_BOTTOM, "below the title line");
            assertTrue(inPanel.y < LINE_BOTTOM + 16);
        });
    }

    /** A page holding one titled panel "Helped" with topic help and {@code fields}, laid out. */
    private static JPanel helpedPanel(List<DialogModel.Field> fields) {
        IniFileModel ini = ini();
        ini.getDialogs().put("helped", new DialogModel("helped", "Helped", fields, Collections.emptyList(),
            "https://wiki.rusefi.com/Helped"));
        List<PanelModel> panels = new ArrayList<>();
        panels.add(new PanelModel("helped", null, null, null));
        DialogModel page = new DialogModel("page", "Page", Collections.emptyList(),
            Collections.emptyList(), panels, (String) null, null);
        CalibrationDialogWidget widget = new CalibrationDialogWidget(new UIContext());
        widget.update(page, ini, image());
        layout(new JScrollPane(widget.getViewportPane()), WIDTH, HEIGHT);
        return (JPanel) find(widget.getContentPane(), "Helped");
    }

    private static Rectangle in(Container panel, Component component) {
        return SwingUtilities.convertRectangle(component.getParent(), component.getBounds(), panel);
    }
}
