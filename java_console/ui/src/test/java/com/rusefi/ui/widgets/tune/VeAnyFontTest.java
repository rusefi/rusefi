package com.rusefi.ui.widgets.tune;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import javax.swing.plaf.FontUIResource;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
    private static final String[] PROBLEMS = {VeAutotunePane.LEAN_ADDING, VeAutotunePane.LEAN_NO_MORE,
        VeAutotunePane.TRIMS_CHANGED_LINE};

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
        double own = font.deriveFont(Font.BOLD, 100f).getStringBounds(VeAutotunePane.LEAN_NO_MORE,
            new java.awt.font.FontRenderContext(null, true, true)).getWidth() / 100;
        double stretch = width * CONSOLE / own;
        return font.deriveFont((float) (font.getSize2D() * scale))
            .deriveFont(AffineTransform.getScaleInstance(stretch, 1));
    }

    private static VeCockpit cockpit(boolean wide) {
        VeCockpit cockpit = new VeCockpit(new VeStatusStrip());
        cockpit.cylinders.setRows(Arrays.asList("Front", "Rear"));
        cockpit.target.show(Arrays.asList(VeAutotuneScreenTest.target("Front"), VeAutotuneScreenTest.target("Rear")));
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
            VeAutotuneScreenTest.assertWhole(strip.rows.get(0), where + problem);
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

    private static VeCellAim aim() {
        return VeCellAim.of(VeCellAim.Axis.rpm(new Double[]{1000.0, 1500.0, 2000.0, 2500.0}, 4),
            VeCellAim.Axis.load(new Double[]{30.0, 40.0, 50.0}, 3, "kPa", 1), 1650, 37);
    }

    private static void paint(VeCellTarget box) {
        BufferedImage image = new BufferedImage(box.getWidth(), box.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            box.paint(g);
        } finally {
            g.dispose();
        }
    }

    private static VeCellTarget box(String status, String line, int width, int height) {
        VeCellTarget box = new VeCellTarget();
        box.setSize(width, height);
        box.show(new VeCellTarget.Target("", aim(), "+1.0", null, status, VeStatus.Level.ACTION, line));
        paint(box);
        return box;
    }

    /** The narrowest box of the column on a 1280 pixel screen: no line and no band ends in "...", nothing else moves. */
    @Test
    void theCellBoxSaysItsLineAndItsBandWhole() throws Exception {
        // The widest leaves the smallest size of the longest band no room; DejaVu Sans's own bands fit.
        for (double width : new double[]{0.85, 1.1, 1.2}) {
            withFont(stretched(width, 1), () -> {
                float unit = VeCellTarget.unit();
                int wide = Math.round(277 * unit);
                int height = Math.round(226 * unit);
                List<Rectangle> plain = box(VeCockpit.DONE, "Wants +1.0 %", wide, height).bandsForUnitTest();
                for (String line : new String[]{"Session limit, more than 45 % lean - Stop, then Start",
                    "Session limit, still 13.7 % lean - Stop, then Start", "The tool changed this cell on 22 Dec 08:32",
                    VeLimits.DEFAULTS.withLugFilter(true, 2999.99, 74.99).lugCellLine()}) {
                    VeCellTarget box = box(VeCockpit.DONE, line, wide, height);
                    assertEquals(Collections.singletonList(line), box.detailTextsForUnitTest(), "x" + width);
                    assertEquals(plain, box.bandsForUnitTest(), "x" + width + ": nothing else moves");
                }
                for (String status : new String[]{VeCockpit.SESSION_LIMIT_STATUS, VeCockpit.TRIMS_MISMATCH,
                    VeCockpit.MORE_NEXT, VeCockpit.DONE}) {
                    assertEquals(Collections.singletonList(status),
                        box(status, "Wants +1.0 %", wide, height).statusTextsForUnitTest(), "x" + width);
                }
            });
        }
    }

    /** Fonts that need no more room than the console's on Windows, and fonts that do; checked where installed. */
    private static final String[] CONSOLE_FAMILIES = {"Segoe UI", "Calibri", "Arial Narrow"};
    private static final String[] WIDE_FAMILIES = {"DejaVu Sans", "Verdana", "Georgia"};
    private static final String LONGEST = "Session limit, more than 45 % lean - Stop, then Start";

    /**
     * Whether a cell box a little too narrow for its longest line gives it a second line in this font, or cuts it.
     * @param display    pixels of the screen per pixel of the console, as Windows' display scaling sets it
     * @param fractional fractional text widths asked for by the caller
     */
    private static boolean takesASecondLine(Font font, double display, boolean fractional) {
        Object own = UIManager.put("Label.font", new FontUIResource(font));
        BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.scale(display, display);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, fractional
                ? RenderingHints.VALUE_FRACTIONALMETRICS_ON : RenderingHints.VALUE_FRACTIONALMETRICS_OFF);
            Font line = font.deriveFont(Font.PLAIN, font.getSize2D() * VeCellTarget.LINE_SCALE);
            int needed = g.getFontMetrics(line.deriveFont(line.getSize2D() * VeCellTarget.STATUS_SMALLER))
                .stringWidth(LONGEST);
            VeCellTarget box = new VeCellTarget();
            box.setSize(needed - 2, Math.round(260 * VeCellTarget.unit()));
            box.show(new VeCellTarget.Target("", aim(), "+1.0", null, VeCockpit.DONE, VeStatus.Level.ACTION, LONGEST));
            box.paint(g);
            return box.detailTextsForUnitTest().equals(Collections.singletonList(LONGEST));
        } finally {
            g.dispose();
            UIManager.put("Label.font", own);
        }
    }

    /**
     * [tag:ve_wide_font] A font is wide or not for the cell box by itself: at every console scale, on a scaled display
     * and with fractional text widths the box answers the same.
     */
    @Test
    void theBoxCountsAFontAsWideWhateverTheScaleAndTheSmoothing() throws Exception {
        Map<Font, Boolean> fonts = new LinkedHashMap<>();
        fonts.put(stretched(0.85, 1), false);
        fonts.put(stretched(1.2, 1), true);
        for (String family : CONSOLE_FAMILIES) {
            if (VeTestFonts.installed(family)) {
                fonts.put(new Font(family, Font.PLAIN, 12), false);
            }
        }
        for (String family : WIDE_FAMILIES) {
            if (VeTestFonts.installed(family)) {
                fonts.put(new Font(family, Font.PLAIN, 12), true);
            }
        }
        SwingUtilities.invokeAndWait(() -> fonts.forEach((font, wide) -> {
            for (int step = 0; step <= 30; step++) {
                double scale = 1 + step * 0.05;
                Font scaled = font.deriveFont((float) (font.getSize2D() * scale));
                String at = font.getFamily() + " " + font.getTransform().getScaleX() + " at " + scale;
                assertEquals(wide, takesASecondLine(scaled, 1, false), at);
                assertEquals(wide, takesASecondLine(scaled, 1, true), at + ", fractional widths");
                assertEquals(wide, takesASecondLine(scaled, 1.5, false), at + ", on a display at 150 %");
            }
        }));
    }

    /**
     * [tag:ve_wide_font] [tag:ve_sentence_lines] The console's font on Windows needs no more room than the layout was
     * made for, in the cell box and in the cards; the wider fonts do.
     */
    @Test
    void theConsolesFontOnWindowsIsNeverWideAndTheWiderOnesAre() {
        for (String family : new String[]{"Segoe UI", "Arial"}) {
            if (VeTestFonts.installed(family)) {
                assertTrue(VeTestFonts.noWiderThanOnWindows(new Font(family, Font.PLAIN, 12)), family
                    + ": the tests ask in full");
            }
        }
        if (VeTestFonts.installed("Segoe UI")) {
            assertFalse(VeTestFonts.narrowerThanOnWindows(new Font("Segoe UI", Font.PLAIN, 12)),
                "Segoe UI: no test asks for less as in a narrow font");
        }
        for (float size : new float[]{9, 12, 13, 18, 30}) {
            for (String family : CONSOLE_FAMILIES) {
                if (VeTestFonts.installed(family)) {
                    for (int style : new int[]{Font.PLAIN, Font.BOLD}) {
                        Font font = new Font(family, style, 12).deriveFont(size);
                        assertFalse(VeCellTarget.wideFont(font), family + " " + size + ": the cell box");
                        assertFalse(VeStatusStrip.widerThanConsole(font), family + " " + size + ": the cards");
                    }
                }
            }
            for (String family : WIDE_FAMILIES) {
                if (VeTestFonts.installed(family)) {
                    for (int style : new int[]{Font.PLAIN, Font.BOLD}) {
                        Font font = new Font(family, style, 12).deriveFont(size);
                        assertTrue(VeCellTarget.wideFont(font), family + " " + size + ": the cell box");
                        assertTrue(VeStatusStrip.widerThanConsole(font), family + " " + size + ": the cards");
                    }
                }
            }
        }
    }

    /**
     * [tag:ve_sentence_lines] A font as wide as the console's on Windows, and that font itself where the machine has
     * it, keeps the usual lines at every width and scale: two in the column and in the strip, one over the table.
     */
    @Test
    void aFontAsWideAsTheConsolesKeepsTheUsualLines() throws Exception {
        for (double scale : new double[]{1, 1.05, 1.1, 1.25, 1.5, 2}) {
            Font own = machineFont();
            Font font = own.deriveFont((float) (own.getSize2D() * scale)).deriveFont(
                AffineTransform.getScaleInstance(CONSOLE / VeStatusStrip.problemWidth(own), 1));
            assertEquals(CONSOLE, VeStatusStrip.problemWidth(font), 0.02);
            keepsTheUsualLines(font);
            if (VeTestFonts.installed("Segoe UI")) {
                keepsTheUsualLines(new Font("Segoe UI", Font.PLAIN, 12).deriveFont((float) (12 * scale)));
            }
        }
    }

    private static void keepsTheUsualLines(Font font) throws Exception {
        withFont(font, () -> {
            float unit = VeCellTarget.unit();
            for (int room = VeCockpit.NARROWEST; room <= VeCockpit.WIDTH; room += 10) {
                VeCockpit column = cockpit(true);
                column.setRoom(Math.round(room * unit));
                column.setSize(column.columnWidth(), Math.round(900 * unit));
                column.doLayout();
                keeps(2, column.cylinders, font + " column " + room);
            }
            // From the narrowest pane where a wider font gets more lines, past the 1280 pixel screen.
            for (int width = VeCockpit.STRIP_WHOLE_FROM; width <= 1400; width += 20) {
                VeCockpit strip = cockpit(false);
                strip.setSize(Math.round(width * unit), 1);
                strip.setSize(strip.getWidth(), strip.getPreferredSize().height);
                strip.doLayout();
                assertEquals(2, strip.cylinders.stripLines(), font + " strip " + width);
                keeps(2, strip.cylinders, font + " strip " + width);
                strip.cylinders.setInline(true);
                strip.cylinders.setSize(strip.getWidth(), strip.cylinders.getPreferredSize().height);
                keeps(1, strip.cylinders, font + " over the table " + width);
            }
        });
    }

    private static void keeps(int lines, VeStatusStrip strip, String where) {
        strip.doLayout();
        for (VeStatusStrip.Row row : strip.rows) {
            assertEquals(lines, row.text.reservedLines(), where);
            assertEquals(2, row.text.maxLines(), where + ": at most");
        }
    }

    /** [tag:ve_sentence_lines] The kept lines follow the cylinders' names, also of a card renamed in place. */
    @Test
    void aCardRenamedInPlaceGetsTheLinesItsNameLeaves() throws Exception {
        withFont(stretched(1.2, 1), () -> {
            VeCockpit cockpit = cockpit(false);
            int width = Math.round(900 * VeCellTarget.unit());
            cockpit.setSize(width, cockpit.getPreferredSize().height);
            cockpit.setSize(width, cockpit.getPreferredSize().height);
            int before = cockpit.cylinders.stripLines();
            String longer = "Rear cylinder, table 2";
            VeCockpit fresh = cockpit(false);
            fresh.cylinders.setRows(Arrays.asList("Front", longer));
            fresh.setSize(width, 1);
            fresh.getPreferredSize();
            int lines = fresh.cylinders.stripLines();
            assertTrue(lines > before, "the longer name leaves the sentence less room: " + before);
            cockpit.cylinders.rows.get(1).name.setText(longer);
            assertEquals(lines, cockpit.cylinders.stripLines(), "the lines of its new name");
        });
    }

    /** A font that counts the fonts made from it and from those. */
    private static final class Counting extends FontUIResource {
        private static int made;

        Counting(Font font) {
            super(font);
        }

        private static Font count(Font font) {
            made++;
            return new Counting(font);
        }

        @Override
        public Font deriveFont(int style, float size) {
            return count(super.deriveFont(style, size));
        }

        @Override
        public Font deriveFont(int style) {
            return count(super.deriveFont(style));
        }

        @Override
        public Font deriveFont(float size) {
            return count(super.deriveFont(size));
        }
    }

    private static void moving(VeCellTarget box, int step) {
        double rpm = 1600 + step % 7 * 10;
        VeCellAim aim = VeCellAim.of(VeCellAim.Axis.rpm(new Double[]{1000.0, 1500.0, 2000.0, 2500.0}, 4),
            VeCellAim.Axis.load(new Double[]{30.0, 40.0, 50.0}, 3, "kPa", 1), rpm, 36 + step % 5 * 0.5);
        box.show(new VeCellTarget.Target("Front", aim, "+" + step % 10 + ".0", null,
            step % 2 == 0 ? VeCockpit.SESSION_LIMIT_STATUS : VeCockpit.DONE, VeStatus.Level.ACTION,
            step % 3 == 0 ? "Session limit, more than 45 % lean - Stop, then Start" : "Wants +1.0 %"));
        paint(box);
    }

    /** [tag:ve_box_fonts] Each font once: a moving box makes no font at any later paint. */
    @Test
    void aPaintedBoxMakesNoFontAgain() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Object own = UIManager.put("Label.font", new Counting(machineFont()));
            try {
                VeCellTarget box = new VeCellTarget();
                box.setSize(300, 226);
                for (int step = 0; step < 210; step++) {
                    moving(box, step);
                }
                Counting.made = 0;
                for (int step = 0; step < 210; step++) {
                    moving(box, step);
                }
                assertEquals(0, Counting.made, "fonts made by 210 paints");
            } finally {
                UIManager.put("Label.font", own);
            }
        });
    }

    /**
     * [tag:ve_box_fonts] A kept font is the one the font itself derives: Java gives another style at a whole size, so
     * between two sizes a font derived with its size written out would draw the box's words larger or smaller.
     */
    @Test
    void theKeptFontsAreThoseTheFontItselfDerives() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (float size : new float[]{12, 12.6f, 13.2f, 18, 18.6f}) {
                Font font = machineFont().deriveFont(size);
                for (int style : new int[]{Font.PLAIN, Font.BOLD}) {
                    // Asked for twice in each way: neither may answer with the other's.
                    for (int time = 0; time < 2; time++) {
                        assertEquals(font.deriveFont(style).getSize2D(), VeCellTarget.derived(font, style).getSize2D(),
                            size + ": style " + style);
                        assertEquals(size, VeCellTarget.derived(font, style, size).getSize2D(), "at a size asked for");
                    }
                }
            }
        });
    }

    /** [tag:ve_box_fonts] A window dragged through every size leaves a bounded number of fonts behind. */
    @Test
    void theFontsKeptStayFew() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            VeCellTarget box = new VeCellTarget();
            for (int size = 100; size < 700; size++) {
                box.setSize(size, size);
                moving(box, size);
                assertTrue(VeCellTarget.derivedFontsForTests() <= VeCellTarget.DERIVED_KEPT,
                    size + ": " + VeCellTarget.derivedFontsForTests());
            }
        });
    }
}
