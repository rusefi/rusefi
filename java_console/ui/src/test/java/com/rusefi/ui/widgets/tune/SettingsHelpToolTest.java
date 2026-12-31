package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.IniFileModel;
import com.rusefi.ini.reader.IniFileReaderUtil;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

public class SettingsHelpToolTest {
    private static IniFileModel ini;
    private static List<SettingsHelpTool.Row> rows;

    @BeforeAll
    public static void readIni() throws Exception {
        ini = IniFileReaderUtil.readIniFile(simulatorIni().getPath());
        rows = SettingsHelpTool.rows(ini);
    }

    @Test
    public void listFollowsTheMenusWithLabelsAndIniNames() {
        SettingsHelpTool.Row panel = row("idlePidSettings");
        assertEquals("panel", panel.kind);
        assertEquals("Closed Loop Idle", panel.label);
        assertEquals("Idle settings", panel.page);

        SettingsHelpTool.Row pFactor = row("idleRpmPid_pFactor");
        assertEquals("setting", pFactor.kind);
        assertEquals("P-factor", pFactor.label);
        assertEquals("Closed Loop Idle", pFactor.panel);
        assertTrue(rows.indexOf(pFactor) > rows.indexOf(panel), "screen order: the panel, then its settings");

        Set<String> keys = new HashSet<>();
        for (SettingsHelpTool.Row row : rows) {
            assertTrue(keys.add(row.key), "each name once: " + row.key);
            assertFalse(row.units.contains("{"), "units that are expressions are left out: " + row.key);
            if (row.kind.equals("setting")) {
                assertTrue(ini.findIniField(row.key).isPresent(), row.key);
            }
        }
        assertTrue(keys.size() > 500, "the whole tuner");
    }

    @Test
    public void listShowsWhereHelpComesFrom() {
        Map<String, String> helpFiles = new HashMap<>();
        helpFiles.put("idleRpmPid_pFactor", "idle-closed-loop.md");
        String md = SettingsHelpTool.listMarkdown(rows, helpFiles, "test.ini");
        assertTrue(md.contains("| Closed Loop Idle | P-factor | setting | `idleRpmPid_pFactor` |  | idle-closed-loop.md |"), md.substring(0, 600));
        assertTrue(md.contains(" settings, 1 with a help file."));
        assertTrue(md.contains("`idlePidRpmDeadZone` | RPM | INI tooltip |"));
    }

    @Test
    public void partsAreFoundByIniNameOrTitle() {
        assertEquals("idlePidSettings", only(SettingsHelpTool.findParts(rows, "idlePidSettings")).key);
        assertEquals("idlePidSettings", only(SettingsHelpTool.findParts(rows, "  closed   loop IDLE ")).key);
        assertTrue(SettingsHelpTool.findParts(rows, "no such page").isEmpty());
        assertTrue(SettingsHelpTool.findParts(rows, "P-factor").isEmpty(), "settings are not parts");
    }

    @Test
    public void starterHasAnEmptySectionPerPanelAndSettingWithItsLabel() throws Exception {
        Map<String, String> helpFiles = new HashMap<>();
        helpFiles.put("idlePidRpmDeadZone", "idle-closed-loop.md");
        SettingsHelpTool.Row part = only(SettingsHelpTool.findParts(rows, "Idle Detection Thresholds"));
        String starter = SettingsHelpTool.starter(rows, part, helpFiles);
        assertEquals("idle-detection-thresholds.md", SettingsHelpTool.fileName(part));

        assertTrue(starter.contains("\n# idleGating\n"));
        assertTrue(starter.contains("\n## idlePidDeactivationTpsThreshold\n\n<!-- Setting: TPS threshold (%)"));
        assertTrue(starter.contains("Left out, already written in another help file: idlePidRpmDeadZone (idle-closed-loop.md)"));
        assertFalse(starter.contains("## idlePidRpmDeadZone"));

        List<ExtraHelp.Entry> entries = ExtraHelp.parse(starter, null);
        List<String> keys = new ArrayList<>();
        for (ExtraHelp.Entry entry : entries) {
            keys.add(entry.key);
            assertTrue(entry.blocks.isEmpty(), "only comments until filled: " + entry.key);
        }
        assertEquals(Arrays.asList("idleGating", "idlePidDeactivationTpsThreshold", "idlePidRpmUpperLimit", "maxIdleVss"), keys);
    }

    /** Filling in a starter gives help for each of its headings, also for names that start with a digit. */
    @Test
    public void filledStarterForNamesThatStartWithADigit() throws Exception {
        // the default INI has this page in no menu
        List<SettingsHelpTool.Row> tcuRows = SettingsHelpTool.rows(IniFileReaderUtil.readIniFile(
            repositoryFile("firmware/tunerstudio/generated/rusefi_alphax-4chan.ini").getPath()));
        SettingsHelpTool.Row part = only(SettingsHelpTool.findParts(tcuRows, "32Dialog"));
        String starter = SettingsHelpTool.starter(tcuRows, part, Collections.emptyMap());
        assertTrue(starter.contains("\n# 32Dialog\n"));
        assertTrue(starter.contains("\n# 32Curve\n"));

        String filled = starter.replaceAll("(?m)^(# .*)$", "$1\n\nHelp text.");
        List<String> keys = new ArrayList<>();
        for (ExtraHelp.Entry entry : ExtraHelp.parse(filled, null)) {
            keys.add(entry.key);
            assertEquals("Help text.", entry.summary().plain);
        }
        assertEquals(Arrays.asList("32Dialog", "32Curve"), keys);
    }

    /** A help file with unfilled sections, such as a starter, keeps the INI tooltip for those. */
    @Test
    public void unfilledSectionsAreNoHelp(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("partial.md");
        Files.write(file, ("## filled\n\nSome help.\n\n## empty\n\n<!-- Setting: Empty -->\n").getBytes(StandardCharsets.UTF_8));
        Map<String, ExtraHelp.Entry> loaded = ExtraHelp.load(Collections.singletonList(file.toUri().toURL()));
        assertEquals(Collections.singleton("filled"), loaded.keySet());
        assertEquals(Collections.singletonMap("filled", "partial.md"),
            SettingsHelpTool.helpFileByKey(dir.toUri().toURL()));
    }

    private static SettingsHelpTool.Row row(String key) {
        for (SettingsHelpTool.Row row : rows) {
            if (row.key.equals(key)) {
                return row;
            }
        }
        throw new AssertionError("not listed: " + key);
    }

    private static SettingsHelpTool.Row only(List<SettingsHelpTool.Row> found) {
        assertEquals(1, found.size(), found.toString());
        return found.get(0);
    }

    private static File simulatorIni() {
        return repositoryFile(SettingsHelpTool.DEFAULT_INI);
    }

    private static File repositoryFile(String path) {
        for (File dir = new File("").getAbsoluteFile(); dir != null; dir = dir.getParentFile()) {
            File file = new File(dir, path);
            if (file.isFile()) {
                return file;
            }
        }
        throw new IllegalStateException("cannot find " + path);
    }
}
