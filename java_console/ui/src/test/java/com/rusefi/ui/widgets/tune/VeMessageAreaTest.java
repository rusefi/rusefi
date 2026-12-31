package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.FontMetrics;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Checks message wrapping and sizing so long warnings and units remain readable. */
class VeMessageAreaTest {
    @Test
    void messagesKeepTheirSpaceAndGrowInsteadOfCuttingALongOne() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JLabel first = new JLabel();
            JLabel second = new JLabel();
            VeMessageArea area = new VeMessageArea(2, first, second);
            FontMetrics metrics = area.getFontMetrics(area.getFont());
            area.setSize(2000, area.getPreferredSize().height);
            int height = area.getPreferredSize().height;
            assertEquals(2 * metrics.getHeight(), height, "two lines are kept free");
            second.setText("Collected data kept.");
            assertEquals(height, area.getPreferredSize().height, "a short message takes the space kept for it");
            first.setText("<html>Live tuning stopped: the ECU restarted &amp; loads its stored learned trims again, "
                + "which may come back on top of the VE they were moved into. Check the trims in Tuning.</html>");
            assertTrue(area.text().startsWith("Live tuning stopped: the ECU restarted & loads"), area.text());
            assertTrue(area.text().endsWith("Collected data kept."), area.text());
            assertEquals(area.text(), area.getAccessibleContext().getAccessibleDescription());
            // Narrow, the whole text is painted on as many lines as it needs: the space grows.
            area.setSize(200, height);
            List<String> lines = area.wrapped(metrics, 200);
            assertTrue(lines.size() > 2, lines.toString());
            assertFalse(lines.get(lines.size() - 1).endsWith(VeMessageArea.MORE), lines.toString());
            assertEquals(area.text().replaceAll(" +", " "), String.join(" ", lines));
            assertEquals(lines.size(), area.shownLines());
            assertEquals(lines.size() * metrics.getHeight(), area.getPreferredSize().height);
            // Only beyond the most lines it may take is the text cut, and the tooltip has all of it.
            List<String> cut = area.wrapped(metrics, 40);
            assertEquals(VeMessageArea.MAX_LINES, cut.size(), cut.toString());
            assertTrue(cut.get(cut.size() - 1).endsWith(VeMessageArea.MORE), cut.toString());
            assertEquals(Collections.singletonList("Collected data kept."), wrappedAlone("Collected data kept."));
        });
    }

    private static List<String> wrappedAlone(String text) {
        JLabel label = new JLabel(text);
        VeMessageArea area = new VeMessageArea(2, label);
        return area.wrapped(area.getFontMetrics(area.getFont()), 2000);
    }

    @Test
    void theMessageAreaStartsEachNoteOnALineOfItsOwn() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JLabel first = new JLabel("Accel enrichment is off while live tuning writes: open the throttle gently.");
            JLabel note = new JLabel("The tune adds 4 % fuel for hot air. Live tuning keeps it.");
            JLabel slow = new JLabel("Live data 9 a second: cells fill slowly.");
            VeMessageArea area = new VeMessageArea(1, first, note, slow);
            area.setOwnLine(note);
            area.setOwnLine(slow);
            FontMetrics metrics = area.getFontMetrics(area.getFont());
            // [tag:ve_no_break] The wrapped lines keep a number and its unit together.
            assertEquals(Arrays.asList(first.getText(), note.getText().replace("4 %", "4\u00a0%"), slow.getText()),
                area.wrapped(metrics, 4000), "wide: still a line each");
            int narrow = metrics.stringWidth("The tune adds 4 % fuel now");
            for (String line : area.wrapped(metrics, narrow)) {
                assertFalse(line.contains("gently. The") || line.contains("it. Live"), line);
            }
            first.setText("");
            assertEquals(Arrays.asList(note.getText().replace("4 %", "4\u00a0%"), slow.getText()),
                area.wrapped(metrics, 4000), "no empty line where a message is empty");
            note.setText("");
            slow.setText("");
            first.setText("One.");
            JLabel second = new JLabel("Two.");
            VeMessageArea plain = new VeMessageArea(1, first, second);
            assertEquals(Collections.singletonList("One.  Two.".replaceAll(" +", " ")), plain.wrapped(metrics, 4000),
                "other messages still share a line");
        });
    }

    @Test
    void noLineBreaksInsideANumberAndItsUnit() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JLabel note = new JLabel("Accel enrichment is off until about 20 s after Stop: open the throttle gently. "
                + "The tune adds 4 % fuel at 75 kPa and 3000 rpm.");
            VeMessageArea area = new VeMessageArea(1, note);
            FontMetrics metrics = area.getFontMetrics(area.getFont());
            for (int width = 40; width < 900; width++) {
                List<String> lines = area.wrapped(metrics, width);
                for (int i = 1; i < lines.size(); i++) {
                    String line = lines.get(i);
                    String before = lines.get(i - 1);
                    assertFalse(line.matches("^(s|%|kPa|rpm)\\b.*"), width + ": " + lines);
                    assertFalse(line.startsWith("Stop") && before.endsWith("after"), width + ": " + lines);
                }
            }
        });
    }

    @Test
    void tooltipPreservesPlainComparisonsAfterAnOverride() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JLabel label = new JLabel("First");
            VeMessageArea area = new VeMessageArea(1, label);
            area.setFixedToolTip("Override");
            label.setText("Load < 30 % & RPM > 800");
            assertEquals("Override", area.getToolTipText());
            area.setFixedToolTip(null);
            assertTrue(area.getToolTipText().contains("Load &lt; 30&nbsp;% &amp; RPM &gt; 800"));
            label.setText("");
            assertNull(area.getToolTipText());
        });
    }
}
