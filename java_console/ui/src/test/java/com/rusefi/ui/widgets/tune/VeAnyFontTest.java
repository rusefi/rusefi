package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import javax.swing.plaf.FontUIResource;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The tab in fonts that run wider or narrower than the console's font on Windows: the machine's own font, stretched to a
 * known width, so the same rules are checked on every machine. [tag:ve_sentence_lines] [tag:ve_wide_font] [tag:ve_box_fonts]
 */
public class VeAnyFontTest {
    /** How wide the fonts run, the console's bold font on Windows being 1: Verdana 1.20, DejaVu Sans 1.28. */
    private static final double[] WIDTHS = {0.85, 1.1, 1.2, 1.28};
    /** The width of {@link VeAutotunePane#LEAN_NO_MORE} in that font, as a multiple of its size. */
    private static final double CONSOLE = 26.15;
    private static final String[] PROBLEMS = {VeStatusStrip.LEAN_ADDING, VeStatusStrip.LEAN_NO_MORE,
        VeStatusStrip.TRIMS_CHANGED_LINE, "Lean at high load · Reduce load · Fuel increase blocked"};

    private static Font machineFont() {
        Font font = UIManager.getFont("Label.font");
        return font == null ? new JLabel().getFont() : font;
    }

    /** Runs {@code body} on the event thread with this label font, and puts the look's own back. */
    private static void withFont(Font font, Runnable body) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // Null when the font was the look and feel's own: that value put back would stay over every later theme.
            Object own = UIManager.put("Label.font", new FontUIResource(font));
            try {
                body.run();
            } finally {
                UIManager.put("Label.font", own);
            }
        });
    }

    private static Font stretched(double width, double scale) {
        Font font = machineFont();
        double own = font.deriveFont(Font.BOLD, 100f).getStringBounds(VeStatusStrip.LEAN_NO_MORE,
            new java.awt.font.FontRenderContext(null, true, true)).getWidth() / 100;
        double stretch = width * CONSOLE / own;
        return font.deriveFont((float) (font.getSize2D() * scale))
            .deriveFont(AffineTransform.getScaleInstance(stretch, 1));
    }

    private static VeCockpit cockpit(boolean wide) {
        VeCockpit cockpit = new VeCockpit(new VeStatusStrip());
        cockpit.cylinders.setRows(Arrays.asList("Front", "Rear"));
        cockpit.target.show(Arrays.asList(VeCellTarget.Target.empty("Front"), VeCellTarget.Target.empty("Rear")));
        cockpit.setWide(wide);
        return cockpit;
    }

    private static void showsEveryProblemWhole(VeStatusStrip strip, String where) {
        strip.show(1, new VeStatus.Line(VeStatus.Level.WAITING, "Collecting"),
            new VeStatusStrip.Reading("AFR", "15.4", "12.7"));
        strip.show(0, new VeStatus.Line(VeStatus.Level.WAITING, "Collecting"),
            new VeStatusStrip.Reading("AFR", "15.4", "12.7"));
        int height = strip.getPreferredSize().height;
        for (String problem : PROBLEMS) {
            strip.show(0, new VeStatus.Line(VeStatus.Level.DANGER, problem),
                new VeStatusStrip.Reading("AFR", "15.4", "12.7"));
            assertWhole(strip.rows.get(0), where + problem);
            assertEquals(height, strip.getPreferredSize().height, where + "the cards keep their height: " + problem);
        }
    }

    @Test
    void everyProblemReadsWholeInTheColumnTheStripAndOverTheTable() throws Exception {
        for (double width : WIDTHS) {
            for (double scale : new double[]{1, 1.5}) {
                withFont(stretched(width, scale), () -> {
                    float unit = VeCellTarget.unit();
                    String at = "x" + width + " at " + scale + ", ";
                    for (int room : new int[]{VeCockpit.WIDTH, VeCockpit.NARROWEST}) {
                        VeCockpit column = cockpit(true);
                        column.setRoom(Math.round(room * unit));
                        column.setSize(column.columnWidth(), Math.round(900 * unit));
                        column.doLayout();
                        column.cylinders.doLayout();
                        showsEveryProblemWhole(column.cylinders, at + "column " + column.getWidth() + ": ");
                    }
                    // The tab on a 1280 pixel screen at 150 %.
                    int narrow = Math.round(1240 / 1.5f * unit);
                    VeCockpit strip = cockpit(false);
                    strip.setSize(narrow, 1);
                    strip.setSize(narrow, strip.getPreferredSize().height);
                    strip.doLayout();
                    strip.cylinders.doLayout();
                    showsEveryProblemWhole(strip.cylinders, at + "strip " + narrow + ": ");
                    strip.cylinders.setInline(true);
                    strip.cylinders.setSize(narrow, strip.cylinders.getPreferredSize().height);
                    strip.cylinders.doLayout();
                    showsEveryProblemWhole(strip.cylinders, at + "over the table: ");
                    assertEquals(strip.cylinders.inlineHeight(), strip.cylinders.getPreferredSize().height, at);
                });
            }
        }
    }

    private static void assertWhole(VeStatusStrip.Row row, String where) {
        row.doLayout();
        FontMetrics metrics = row.text.getFontMetrics(row.text.getFont());
        List<String> lines = row.text.wrapped(metrics, row.text.getWidth());
        assertEquals(row.sentence.getText().replaceAll(" +", " "), String.join(" ", lines), where);
        for (String line : lines) {
            assertTrue(metrics.stringWidth(line) <= row.text.getWidth(), where + " " + line);
        }
    }
}
