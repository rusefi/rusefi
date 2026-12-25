package com.rusefi.ui.widgets.tune;

import com.opensr5.ini.*;
import com.opensr5.ini.field.IniField;
import com.rusefi.ini.reader.IniFileReaderUtil;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/**
 * Helps writers of the settings help files ({@link ExtraHelp}) find the INI names of settings:
 * <ul>
 * <li>{@code list}: every page, panel and setting of the tuner's menus with its label, INI name and
 * whether it has help yet, as a Markdown table;</li>
 * <li>{@code starter <page or panel>}: a help file with one empty section per panel and setting of
 * that page, each headed by its INI name, with its label and current INI tooltip in a comment.</li>
 * </ul>
 * Run through the {@code settingsHelpList} and {@code settingsHelpStarter} Gradle tasks of the ui project.
 */
public final class SettingsHelpTool {
    static final String DEFAULT_INI = "firmware/tunerstudio/generated/rusefi_stm32f767_nucleo.ini";
    static final String HELP_SOURCE = "java_console/ui/src/main/resources/" + ExtraHelp.FOLDER;

    private SettingsHelpTool() {
    }

    /** One line of the list: a page, panel, table, curve or setting. */
    static final class Row {
        final String menu;
        final String page;
        final String panel;
        final String kind;
        final String label;
        final String key;
        final String units;
        final String tooltip;
        /** Nesting below the page: 0 for the page itself. */
        final int depth;

        Row(String menu, String page, String panel, String kind, String label, String key,
            String units, String tooltip, int depth) {
            this.menu = menu;
            this.page = page;
            this.panel = panel;
            this.kind = kind;
            this.label = label;
            this.key = key;
            this.units = units;
            this.tooltip = tooltip;
            this.depth = depth;
        }
    }

    /** Every page of the menus with its panels and settings, in menu and screen order; each key once. */
    static List<Row> rows(IniFileModel ini) {
        List<Row> rows = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (MenuModel menu : ini.getMenus()) {
            addMenuItems(ini, plain(menu.getName()), menu.getItems(), rows, seen);
        }
        return rows;
    }

    private static void addMenuItems(IniFileModel ini, String menu, List<MenuItem> items, List<Row> rows, Set<String> seen) {
        for (MenuItem item : items) {
            if (item instanceof GroupMenuModel) {
                GroupMenuModel group = (GroupMenuModel) item;
                addMenuItems(ini, menu + " > " + plain(group.getName()), group.getItems(), rows, seen);
            } else if (item instanceof SubMenuModel) {
                SubMenuModel page = (SubMenuModel) item;
                addPart(ini, menu, plain(page.getName()), null, page.getKey(), plain(page.getName()), 0, rows, seen);
            }
        }
    }

    /** A page or panel: the dialog, table or curve {@code key}, then what it holds. */
    private static void addPart(IniFileModel ini, String menu, String page, String panel, String key, String label,
                                int depth, List<Row> rows, Set<String> seen) {
        if (key == null || !seen.add(key)) {
            return;
        }
        DialogModel dialog = ini.getDialogs().get(key);
        String kind = dialog != null ? (depth == 0 ? "page" : "panel")
            : ini.getTables().containsKey(key) ? "table"
            : ini.getCurves().containsKey(key) ? "curve" : null;
        if (kind == null) {
            return;
        }
        String title = dialog != null && !plain(dialog.getUiName()).isEmpty() ? plain(dialog.getUiName()) : label;
        rows.add(new Row(menu, page, panel, kind, title, key, "", tooltip(ini, key), depth));
        if (dialog == null) {
            return;
        }
        String shownPanel = depth == 0 ? null : title;
        for (DialogModel.DialogEntry entry : entries(dialog)) {
            if (entry.kind == DialogModel.DialogEntry.Kind.FIELD) {
                DialogModel.Field field = entry.getAs(DialogModel.Field.class);
                Optional<IniField> iniField = field.getKey() == null ? Optional.empty() : ini.findIniField(field.getKey());
                if (iniField.isPresent() && seen.add(field.getKey())) {
                    String units = plain(iniField.get().getUnits());
                    // units such as {bitStringValue(...)} depend on other settings
                    rows.add(new Row(menu, page, shownPanel, "setting", plain(field.getUiName()), field.getKey(),
                        units.contains("{") ? "" : units, tooltip(ini, field.getKey()), depth + 1));
                }
            } else if (entry.kind == DialogModel.DialogEntry.Kind.PANEL) {
                PanelModel child = entry.getAs(PanelModel.class);
                addPart(ini, menu, page, null, child.getPanelName(), child.getPanelName(), depth + 1, rows, seen);
            }
        }
    }

    private static List<DialogModel.DialogEntry> entries(DialogModel dialog) {
        if (!dialog.getOrderedEntries().isEmpty()) {
            return dialog.getOrderedEntries();
        }
        List<DialogModel.DialogEntry> entries = new ArrayList<>();
        for (DialogModel.Field field : dialog.getFields()) {
            entries.add(new DialogModel.DialogEntry(DialogModel.DialogEntry.Kind.FIELD, field));
        }
        for (PanelModel panel : dialog.getPanels()) {
            entries.add(new DialogModel.DialogEntry(DialogModel.DialogEntry.Kind.PANEL, panel));
        }
        return entries;
    }

    private static String tooltip(IniFileModel ini, String key) {
        Map<String, String> tooltips = ini.getTooltips();
        String text = tooltips == null ? null : SettingHelpCard.usefulHelp(tooltips.get(key));
        return text == null ? "" : text.replace("\\n", " ").trim();
    }

    /** INI text without HTML tags or quotes. */
    static String plain(String text) {
        return text == null ? "" : text.replaceAll("<[^>]*>", "").replace("\"", "").trim();
    }

    /** Which help file holds each key, from the help files in {@code folder}. */
    static Map<String, String> helpFileByKey(URL folder) throws IOException {
        Map<String, String> result = new HashMap<>();
        for (URL file : ExtraHelp.helpFiles(folder)) {
            String text;
            try (java.io.InputStream in = file.openStream()) {
                text = new String(readAll(in), StandardCharsets.UTF_8);
            }
            String name = file.getPath().substring(file.getPath().lastIndexOf('/') + 1);
            for (ExtraHelp.Entry entry : ExtraHelp.parse(text, file)) {
                if (!entry.blocks.isEmpty()) {
                    result.putIfAbsent(entry.key, name);
                }
            }
        }
        return result;
    }

    /** The list as Markdown: a count, then one table row per page, panel and setting. */
    static String listMarkdown(List<Row> rows, Map<String, String> helpFiles, String iniName) {
        int settings = 0;
        int withHelp = 0;
        for (Row row : rows) {
            if (row.kind.equals("setting")) {
                settings++;
                if (helpFiles.containsKey(row.key)) {
                    withHelp++;
                }
            }
        }
        StringBuilder md = new StringBuilder();
        md.append("# Settings of the rusEFI tuner\n\n");
        md.append("Generated from `").append(iniName).append("` by `./gradlew :ui:settingsHelpList`. ")
            .append(settings).append(" settings, ").append(withHelp).append(" with a help file.\n\n");
        md.append("Search this page for the label you see in the tuner; the **INI name** column is the name to use as ")
            .append("a heading in a help file. **Help** says where the setting's help comes from today.\n\n");
        md.append("| Menu | Page | Panel | Label | Kind | INI name | Units | Help |\n");
        md.append("| --- | --- | --- | --- | --- | --- | --- | --- |\n");
        for (Row row : rows) {
            String file = helpFiles.get(row.key);
            String help = file != null ? file : !row.tooltip.isEmpty() ? "INI tooltip" : "none";
            md.append("| ").append(cell(row.menu))
                .append(" | ").append(cell(row.page))
                .append(" | ").append(cell(row.panel == null ? "" : row.panel))
                .append(" | ").append(cell(row.label))
                .append(" | ").append(row.kind)
                .append(" | `").append(row.key).append('`')
                .append(" | ").append(cell(row.units))
                .append(" | ").append(cell(help))
                .append(" |\n");
        }
        return md.toString();
    }

    private static String cell(String text) {
        return text.replace("|", "\\|").replace("\n", " ");
    }

    /**
     * The pages and panels {@code name} could mean: a dialog, table or curve name, or a page or panel
     * title as the tuner shows it (case and spacing ignored).
     */
    static List<Row> findParts(List<Row> rows, String name) {
        String wanted = normalized(name);
        List<Row> byKey = new ArrayList<>();
        List<Row> byTitle = new ArrayList<>();
        for (Row row : rows) {
            if (row.kind.equals("setting")) {
                continue;
            }
            if (row.key.equalsIgnoreCase(name.trim())) {
                byKey.add(row);
            } else if (normalized(row.label).equals(wanted)) {
                byTitle.add(row);
            }
        }
        return byKey.isEmpty() ? byTitle : byKey;
    }

    private static String normalized(String text) {
        return text.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /**
     * A starter help file for the page or panel {@code part}: one section per panel and setting in it,
     * headed by its INI name, the label and current tooltip in a comment. Sections that already have
     * help in another file are left out and named in the header.
     */
    static String starter(List<Row> rows, Row part, Map<String, String> helpFiles) {
        List<Row> inside = new ArrayList<>();
        int start = rows.indexOf(part);
        inside.add(part);
        for (int i = start + 1; i < rows.size(); i++) {
            Row row = rows.get(i);
            if (row.depth <= part.depth || !row.page.equals(part.page)) {
                break;
            }
            inside.add(row);
        }
        StringBuilder md = new StringBuilder();
        md.append("<!--\n");
        md.append("  Help for \"").append(part.label).append("\" (").append(part.menu).append(" > ").append(part.page)
            .append("), started by ./gradlew :ui:settingsHelpStarter.\n");
        md.append("  Under each heading, replace the comment with the help: first a one- or two-sentence\n");
        md.append("  summary, then the details. Delete the sections you do not fill: until a section has\n");
        md.append("  text, the tuner keeps showing the INI tooltip. Format: README.md in this folder.\n");
        List<String> elsewhere = new ArrayList<>();
        for (Row row : inside) {
            if (helpFiles.containsKey(row.key)) {
                elsewhere.add(row.key + " (" + helpFiles.get(row.key) + ")");
            }
        }
        if (!elsewhere.isEmpty()) {
            md.append("  Left out, already written in another help file: ").append(String.join(", ", elsewhere)).append(".\n");
        }
        md.append("-->\n");
        for (Row row : inside) {
            if (helpFiles.containsKey(row.key)) {
                continue;
            }
            boolean section = !row.kind.equals("setting");
            md.append('\n').append(section ? "# " : "## ").append(row.key).append("\n\n");
            md.append("<!-- ").append(row.kind.substring(0, 1).toUpperCase(Locale.ROOT)).append(row.kind.substring(1))
                .append(": ").append(row.label);
            if (!row.units.isEmpty()) {
                md.append(" (").append(row.units).append(')');
            }
            // "--" inside a comment could end it early
            md.append("\n     INI tooltip: ").append(row.tooltip.isEmpty() ? "(none)" : "\"" + row.tooltip.replace("--", "- -") + "\"")
                .append(" -->\n");
        }
        return md.toString();
    }

    /** A file name for the starter: the title in lower case with dashes. */
    static String fileName(Row part) {
        String base = part.label.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        return (base.isEmpty() ? part.key : base) + ".md";
    }

    public static void main(String[] args) throws Exception {
        List<String> rest = new ArrayList<>(Arrays.asList(args));
        // the Gradle tasks give the mode as a property, since --args replaces a task's arguments
        String mode = System.getProperty("settingsHelp.mode");
        if (mode != null) {
            rest.add(0, mode);
        }
        String iniPath = option(rest, "--ini");
        String out = option(rest, "--out");
        if (rest.isEmpty() || !(rest.get(0).equals("list") || rest.get(0).equals("starter"))) {
            usage();
            return;
        }
        File root = repoRoot();
        File iniFile = iniPath != null ? new File(iniPath) : new File(root, DEFAULT_INI);
        IniFileModel ini = IniFileReaderUtil.readIniFile(iniFile.getPath());
        File helpFolder = new File(root, HELP_SOURCE);
        Map<String, String> helpFiles = helpFileByKey(helpFolder.toURI().toURL());
        List<Row> rows = rows(ini);

        if (rest.get(0).equals("list")) {
            File target = out != null ? new File(out) : new File(root, "java_console/ui/build/settings-help/settings-list.md");
            write(target, listMarkdown(rows, helpFiles, iniFile.getName()), true);
            System.out.println("Wrote " + target.getCanonicalPath());
            return;
        }
        String name = String.join(" ", rest.subList(1, rest.size()));
        if (name.trim().isEmpty()) {
            usage();
            return;
        }
        List<Row> parts = findParts(rows, name);
        if (parts.size() != 1) {
            System.out.println(parts.isEmpty()
                ? "No page or panel is called \"" + name + "\". Look it up in the list: ./gradlew :ui:settingsHelpList"
                : "\"" + name + "\" names several pages or panels; run again with one INI name:");
            for (Row part : parts) {
                System.out.println("  " + part.key + "   (" + part.menu + " > " + part.page + ")");
            }
            System.exit(1);
        }
        Row part = parts.get(0);
        File target = out != null ? new File(out) : new File(helpFolder, fileName(part));
        if (!write(target, starter(rows, part, helpFiles), false)) {
            System.out.println(target.getCanonicalPath() + " exists already; pass --out <file> for another name");
            System.exit(1);
        }
        System.out.println("Wrote " + target.getCanonicalPath());
    }

    private static void usage() {
        System.out.println("Usage:\n"
            + "  ./gradlew :ui:settingsHelpList                                  list every setting with its INI name\n"
            + "  ./gradlew :ui:settingsHelpStarter --args=\"Closed Loop Idle\"     start a help file for a page or panel\n"
            + "Options: --ini <file> (default " + DEFAULT_INI + "), --out <file>");
    }

    private static String option(List<String> args, String name) {
        int i = args.indexOf(name);
        if (i < 0 || i + 1 >= args.size()) {
            return null;
        }
        String value = args.get(i + 1);
        args.remove(i + 1);
        args.remove(i);
        return value;
    }

    private static File repoRoot() {
        for (File dir = new File("").getAbsoluteFile(); dir != null; dir = dir.getParentFile()) {
            if (new File(dir, HELP_SOURCE).isDirectory()) {
                return dir;
            }
        }
        throw new IllegalStateException("Run inside the rusefi repository: cannot find " + HELP_SOURCE);
    }

    private static boolean write(File target, String text, boolean overwrite) throws IOException {
        if (target.exists() && !overwrite) {
            return false;
        }
        File parent = target.getAbsoluteFile().getParentFile();
        if (parent != null) {
            Files.createDirectories(parent.toPath());
        }
        Files.write(target.toPath(), text.getBytes(StandardCharsets.UTF_8));
        return true;
    }

    private static byte[] readAll(java.io.InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) > 0; ) {
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }
}
