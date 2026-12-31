package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniFileReaderUtil;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class ExtraHelpTest {
    private static final String SAMPLE = String.join("\n",
        "<!-- a comment",
        "  over two lines -->",
        "# idlePidSettings",
        "",
        "Closed loop idle corrects the open-loop position.",
        "It measures RPM.",
        "",
        "![The loop](img/loop-light.svg)",
        "",
        "## idleRpmPid_pFactor",
        "",
        "Reacts to the **error** now: `error = target - RPM`, see [P, I and D](https://wiki.rusefi.com/x/#p).",
        "",
        "- Too high: the idle *hunts*.",
        "- Too low: slow",
        "  recovery.",
        "### Tips",
        "Start at 0 & raise.");

    @Test
    public void headingsStartEntriesAndBlankLinesSplitBlocks() throws Exception {
        List<ExtraHelp.Entry> entries = ExtraHelp.parse(SAMPLE, new URL("file:/help/idle.md"));
        assertEquals(2, entries.size());

        ExtraHelp.Entry page = entries.get(0);
        assertEquals("idlePidSettings", page.key);
        assertEquals(2, page.blocks.size());
        // lines of one paragraph join; the comment is gone
        assertEquals("Closed loop idle corrects the open-loop position. It measures RPM.", page.summary().plain);
        ExtraHelp.Block image = page.blocks.get(1);
        assertEquals("The loop", image.alt);
        assertEquals("file:/help/img/loop-light.svg", image.image.toString(), "relative to the help file");
        assertTrue(page.hasMore());

        ExtraHelp.Entry field = entries.get(1);
        assertEquals("idleRpmPid_pFactor", field.key);
        assertEquals(4, field.blocks.size(), "paragraph, list, sub-heading, paragraph");
        assertEquals("Reacts to the <b>error</b> now: <code>error = target - RPM</code>, see "
            + "<a href='https://wiki.rusefi.com/x/#p'>P, I and D</a>.", field.blocks.get(0).html);
        assertEquals("Reacts to the error now: error = target - RPM, see P, I and D.", field.blocks.get(0).plain);
        assertEquals("<ul><li>Too high: the idle <i>hunts</i>.</li><li>Too low: slow recovery.</li></ul>",
            field.blocks.get(1).html, "a wrapped bullet continues its item");
        assertEquals("<b>Tips</b>", field.blocks.get(2).html);
        assertEquals("Start at 0 &amp; raise.", field.blocks.get(3).html, "text is escaped");
    }

    /** INI names can start with a digit, such as the 3-2 shift dialog and curve. */
    @Test
    public void headingsWithNamesThatStartWithADigit() {
        List<ExtraHelp.Entry> first = ExtraHelp.parse("# 32Dialog\n\nThe 3-2 shift.\n", null);
        assertEquals(1, first.size());
        assertEquals("32Dialog", first.get(0).key);
        assertEquals("The 3-2 shift.", first.get(0).summary().plain);

        List<ExtraHelp.Entry> entries = ExtraHelp.parse(
            "## tcu_shiftTime\n\nShift time.\n\n# 32Dialog\n\nThe 3-2 shift.\n", null);
        assertEquals(2, entries.size());
        ExtraHelp.Entry shiftTime = entries.get(0);
        assertEquals("tcu_shiftTime", shiftTime.key);
        assertEquals(1, shiftTime.blocks.size(), "holds only its own text");
        assertEquals("Shift time.", shiftTime.summary().plain);
        assertEquals("32Dialog", entries.get(1).key);
    }

    /** A number alone is no INI name. */
    @Test
    public void aHeadingWithOnlyANumberIsText() {
        List<ExtraHelp.Entry> entries = ExtraHelp.parse("## x\n\n# 32\n", null);
        assertEquals(1, entries.size());
        assertEquals("# 32", entries.get(0).summary().plain);
    }

    /** The packaged tuner reads the help from inside its jar. */
    @Test
    public void helpFilesAreListedInsideAJar(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        File jar = dir.resolve("console.jar").toFile();
        try (java.util.jar.JarOutputStream out = new java.util.jar.JarOutputStream(new java.io.FileOutputStream(jar))) {
            for (String name : new String[]{"settings_help/", "settings_help/b.md", "settings_help/README.md", "settings_help/TEMPLATE.md",
                "settings_help/a.md", "settings_help/img/", "settings_help/img/c.md", "other/d.md"}) {
                out.putNextEntry(new java.util.jar.JarEntry(name));
                if (!name.endsWith("/")) {
                    out.write(("## key_" + name.length() + "\nText.\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                out.closeEntry();
            }
        }
        URL folder = new URL("jar:" + jar.toURI() + "!/settings_help/");
        List<URL> files = ExtraHelp.helpFiles(folder);
        List<String> names = new ArrayList<>();
        for (URL file : files) {
            names.add(file.toString().substring(folder.toString().length()));
            java.net.URLConnection connection = file.openConnection();
            // a cached jar stays open, and Windows then cannot delete the temporary folder
            connection.setUseCaches(false);
            try (java.io.InputStream in = connection.getInputStream()) {
                assertTrue(in.read() > 0, "readable: " + file);
            }
        }
        assertEquals(java.util.Arrays.asList("a.md", "b.md"), names, "no README, template, sub-folders or other folders");
    }

    @Test
    public void markdownInsideCodeIsLeftAlone() {
        assertEquals("<code>a*b*c &lt; [x](y)</code> and <i>this</i>",
            ExtraHelp.inlineHtml("`a*b*c < [x](y)` and *this*"));
        assertEquals("P = P-factor × error", ExtraHelp.inlineHtml("P = P-factor × error"));
        assertEquals("one ` tick", ExtraHelp.inlineHtml("one ` tick"), "an unmatched backtick stays");
    }

    @Test
    public void onlyAParagraphCountsAsSummary() throws Exception {
        ExtraHelp.Entry onlyImage = ExtraHelp.parse("## x\n![a](b.svg)\n", new URL("file:/h/")).get(0);
        assertNull(onlyImage.summary());
        assertTrue(onlyImage.hasMore());
        ExtraHelp.Entry onlyText = ExtraHelp.parse("## x\nJust this.\n", null).get(0);
        assertFalse(onlyText.hasMore());
    }

    /** Every bundled help key names a field, dialog, table or curve of the INI. */
    @Test
    public void bundledHelpKeysExistInTheIni() throws Exception {
        Map<String, ExtraHelp.Entry> all = ExtraHelp.all();
        assertTrue(all.containsKey("idleRpmPid_pFactor"), "bundled help is found");
        IniFileModel ini = IniFileReaderUtil.readIniFile(simulatorIni().getPath());
        List<String> unknown = new ArrayList<>();
        for (String key : all.keySet()) {
            if (!ini.findIniField(key).isPresent() && !ini.getDialogs().containsKey(key)
                && !ini.getTables().containsKey(key) && !ini.getCurves().containsKey(key)) {
                unknown.add(key);
            }
        }
        assertEquals(new ArrayList<>(), unknown, "help for settings the INI does not have; renamed?");
    }

    /** One file per diagram, as bin/sync_settings_help_figures.py writes it: small, with dark colours. */
    @Test
    public void bundledDiagramsLoadInBothThemes() throws Exception {
        int images = 0;
        for (ExtraHelp.Entry entry : ExtraHelp.all().values()) {
            for (ExtraHelp.Block block : entry.blocks) {
                if (block.image != null) {
                    images++;
                    assertNotNull(HelpSvg.load(block.image, false), entry.key + " " + block.image);
                    assertNotNull(HelpSvg.load(block.image, true), entry.key + " " + block.image);
                    assertFalse(block.alt.trim().isEmpty(), "alt text for " + block.image);
                    String svg = read(block.image);
                    assertFalse(svg.contains("@font-face"), "embedded font left in " + block.image);
                    assertTrue(svg.contains("prefers-color-scheme: dark"), "dark colours in " + block.image);
                    assertNotEquals(HelpSvg.prepare(svg, false), HelpSvg.prepare(svg, true));
                }
            }
        }
        assertTrue(images > 0);
    }

    @Test
    public void cardShowsSummaryThenEverythingWhenExpanded() {
        ExtraHelp.Entry entry = ExtraHelp.forKey("idlePidSettings");
        JComponent collapsed = SettingHelpCard.extraContent(entry, false, text -> text);
        assertEquals(0, count(collapsed, "settingHelpImage"));
        assertEquals(1, count(collapsed, "settingHelpText") + countEditors(collapsed));

        JComponent expanded = SettingHelpCard.extraContent(entry, true, text -> text);
        assertEquals(1, count(expanded, "settingHelpImage"), "the diagram");
        for (Component image : find(expanded, "settingHelpImage")) {
            assertTrue(image.getPreferredSize().width <= SettingHelpCard.EXTRA_WIDTH);
        }

        JPanel row = new JPanel();
        SettingHelpCard.attach(row, "P-factor", "", null, ExtraHelp.forKey("idleRpmPid_pFactor"));
        SettingHelpCard.Help help = (SettingHelpCard.Help) row.getClientProperty(SettingHelpCard.KEY);
        assertNotNull(help, "help-file help alone gives a row its card");
        assertTrue(help.summary().startsWith("Proportional gain"));
        assertTrue(help.hasMore());
        assertTrue(SettingHelpCard.descriptionWithHint(null, help.extra).endsWith(SettingHelpCard.MORE_HINT));
    }

    @Test
    public void svgCustomPropertiesAndWebFontsAreRewritten() {
        String svg = "<svg><style>@font-face{font-family:'Raleway';src:url(data:x)}"
            + "svg{--ink:#252A2B;--mono:NoSuchFontAnywhere, monospace}"
            + "text{fill:var(--ink);font-family:'Raleway',NoSuchFont,sans-serif}"
            + ".m{font-family:var(--mono)} .f{fill:var(--missing, red)}</style>"
            + "<text><tspan>Max</tspan> 10%</text></svg>";
        String prepared = HelpSvg.prepare(svg, false);
        assertFalse(prepared.contains("@font-face"));
        assertFalse(prepared.contains("var("));
        assertTrue(prepared.contains("fill:#252A2B"));
        assertTrue(prepared.contains("fill:red"), "the fallback of an unknown variable");
        assertTrue(prepared.contains("font-family:SansSerif"));
        assertTrue(prepared.contains("font-family:Monospaced"));
        assertTrue(prepared.contains("</tspan>&#160;10%"));
    }

    @Test
    public void darkModeTakesTheDarkRuleColours() {
        String svg = "<svg><style>svg{--ink:#252A2B;--accent:#F15A24}"
            + "text{fill:var(--ink);stroke:var(--accent)}\n"
            + "@media (prefers-color-scheme: dark){svg{--ink:#E6E8EA}}\n</style></svg>";
        String light = HelpSvg.prepare(svg, false);
        String dark = HelpSvg.prepare(svg, true);
        assertTrue(light.contains("fill:#252A2B"));
        assertTrue(dark.contains("fill:#E6E8EA"));
        assertTrue(dark.contains("stroke:#F15A24"), "colours the dark rule leaves out stay");
        assertFalse(light.contains("@media") || dark.contains("@media"), "jsvg does not get the rule");
    }

    private static String read(URL url) throws java.io.IOException {
        try (java.io.InputStream in = url.openStream()) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) > 0; ) {
                out.write(buffer, 0, n);
            }
            return new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static File simulatorIni() {
        String path = "firmware/tunerstudio/generated/rusefi_stm32f767_nucleo.ini";
        for (File dir = new File("").getAbsoluteFile(); dir != null; dir = dir.getParentFile()) {
            File ini = new File(dir, path);
            if (ini.isFile()) {
                return ini;
            }
        }
        throw new IllegalStateException("cannot find " + path);
    }

    private static int count(Component root, String name) {
        return find(root, name).size();
    }

    private static int countEditors(Component root) {
        int n = 0;
        for (Component c : all(root)) {
            if (c instanceof JEditorPane && !"settingHelpText".equals(c.getName())) {
                n++;
            }
        }
        return n;
    }

    private static List<Component> find(Component root, String name) {
        List<Component> found = new ArrayList<>();
        for (Component c : all(root)) {
            if (name.equals(c.getName())) {
                found.add(c);
            }
        }
        return found;
    }

    private static List<Component> all(Component root) {
        List<Component> result = new ArrayList<>();
        result.add(root);
        if (root instanceof Container) {
            for (Component child : ((Container) root).getComponents()) {
                result.addAll(all(child));
            }
        }
        return result;
    }
}
