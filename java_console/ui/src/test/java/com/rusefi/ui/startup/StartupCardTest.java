package com.rusefi.ui.startup;

import com.rusefi.ui.basic.UiHelper;
import com.rusefi.ui.widgets.FullTextWidth;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

public class StartupCardTest {
    @Test
    public void bannerFollowsItsMessageVisibility() throws Exception {
        JLabel message = new JLabel("Failed to check for DFU devices");
        Banner[] banner = new Banner[1];
        SwingUtilities.invokeAndWait(() -> {
            message.setVisible(false);
            banner[0] = new Banner(Banner.Kind.ERROR, message, null);
            assertFalse(banner[0].isVisible(), "a hidden message starts with a hidden banner");
            // StartupFrame keeps toggling the message itself, e.g. the 15 s DFU error timer
            message.setVisible(true);
        });
        // visibility changes arrive as queued component events
        SwingUtilities.invokeAndWait(() -> assertTrue(banner[0].isVisible()));
    }

    @Test
    public void helpTipsShowOnlyWhenExpanded() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ConnectionHelpSection help = new ConnectionHelpSection(
                Arrays.asList("Check your cables.", "Check your drivers."), Collections.emptyList());
            assertFalse(help.isExpanded(), "collapsed by default");
            int collapsed = help.getPreferredSize().height;
            help.setExpanded(true);
            assertTrue(help.getPreferredSize().height > collapsed);
        });
    }

    @Test
    public void helpToolsGetTheWidthTheirWholeLabelNeeds() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // The console theme is installed for this check only: the look and feel and the window decoration flags
            // go back to what they were, so later tests in the same JVM do not run in it.
            LookAndFeel previous = UIManager.getLookAndFeel();
            boolean frameDecorated = JFrame.isDefaultLookAndFeelDecorated();
            boolean dialogDecorated = JDialog.isDefaultLookAndFeelDecorated();
            try {
                UiHelper.configureLaf(false);
                JButton deviceManager = new JButton("Open Device Manager");
                JButton quickAssist = new JButton("Open Quick Assist");
                ConnectionHelpSection help = new ConnectionHelpSection(
                    Collections.singletonList("Check your cables."), Arrays.asList(deviceManager, quickAssist));
                help.setSize(help.getPreferredSize());
                layoutRecursively(help);
                for (JButton tool : new JButton[]{deviceManager, quickAssist}) {
                    assertEquals(FullTextWidth.preferredWidth(tool), tool.getWidth(), tool.getText());
                    Rectangle inRow = tool.getBounds();
                    assertTrue(new Rectangle(tool.getParent().getSize()).contains(inRow), tool.getText() + " is clipped");
                }
                assertTrue(deviceManager.getX() + deviceManager.getWidth() < quickAssist.getX(), "kept in order, with a gap");
            } finally {
                UiHelper.unregisterThemeForUnitTest();
                JFrame.setDefaultLookAndFeelDecorated(frameDecorated);
                JDialog.setDefaultLookAndFeelDecorated(dialogDecorated);
                try {
                    UIManager.setLookAndFeel(previous);
                } catch (UnsupportedLookAndFeelException e) {
                    throw new AssertionError(e);
                }
            }
        });
    }

    private static void layoutRecursively(Container c) {
        c.doLayout();
        for (Component child : c.getComponents()) {
            if (child instanceof Container) {
                layoutRecursively((Container) child);
            }
        }
    }

    @Test
    public void illustrationHasAnAccessibleDescription() throws Exception {
        // a plain JComponent has no accessible context; the illustration must provide one
        SwingUtilities.invokeAndWait(() -> assertNotNull(
            new ConnectionIllustration().getAccessibleContext().getAccessibleDescription()));
    }
}
