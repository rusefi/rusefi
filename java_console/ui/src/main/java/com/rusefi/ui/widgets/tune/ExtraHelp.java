package com.rusefi.ui.widgets.tune;

import com.devexperts.logging.Logging;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.JarURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.devexperts.logging.Logging.getLogging;

/**
 * Extra settings help beyond the one-line INI tooltips: the Markdown files in the
 * {@value #FOLDER} resource folder (format in its README.md, a blank entry in TEMPLATE.md). {@code # dialogName} and
 * {@code ## fieldName} headings start an entry for that INI key. A setting or page with an entry
 * shows it in its help card instead of its INI help; TunerStudio keeps showing the INI help.
 */
final class ExtraHelp {
    private static final Logging log = getLogging(ExtraHelp.class);
    static final String FOLDER = "settings_help";
    private static final Pattern COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    /** INI names can start with a digit (32Dialog), but a number alone is text. */
    private static final Pattern KEY_HEADING = Pattern.compile("#{1,2}\\s+([0-9]*[A-Za-z_][A-Za-z0-9_]*)\\s*");
    private static final Pattern SUB_HEADING = Pattern.compile("#{3,6}\\s+(.+)");
    private static final Pattern IMAGE = Pattern.compile("!\\[([^\\]]*)]\\(([^)\\s]+)\\)");
    private static final Pattern BULLET = Pattern.compile("[-*]\\s+(.*)");
    private static final Pattern LINK = Pattern.compile("\\[([^\\]]+)]\\(([^)\\s]+)\\)");
    private static final Pattern BOLD = Pattern.compile("\\*\\*(.+?)\\*\\*");
    private static final Pattern ITALIC = Pattern.compile("(?<![*\\w])\\*(?!\\s)(.+?)(?<!\\s)\\*(?![*\\w])");

    /** Files in the folder that describe the format instead of holding help. */
    private static final Set<String> NOT_HELP = new HashSet<>(Arrays.asList("README.MD", "TEMPLATE.MD"));

    private static Map<String, Entry> entries;

    private ExtraHelp() {
    }

    /** The entry for an INI field, dialog, table or curve name, or null. */
    static Entry forKey(String key) {
        if (key == null) {
            return null;
        }
        return all().get(key);
    }

    static synchronized Map<String, Entry> all() {
        if (entries == null) {
            entries = loadAll();
        }
        return entries;
    }

    private static Map<String, Entry> loadAll() {
        return load(helpFiles(ExtraHelp.class.getResource("/" + FOLDER + "/")));
    }

    /** The entries of {@code files} that have text; the first file wins for a key in several. */
    static Map<String, Entry> load(List<URL> files) {
        Map<String, Entry> result = new LinkedHashMap<>();
        for (URL file : files) {
            try (InputStream in = file.openStream()) {
                for (Entry entry : parse(readText(in), file)) {
                    // an unfilled section, e.g. of a starter file, must not hide the INI help
                    if (entry.blocks.isEmpty()) {
                        continue;
                    }
                    if (result.putIfAbsent(entry.key, entry) != null) {
                        log.warn("Settings help for " + entry.key + " appears more than once; " + file + " ignored");
                    }
                }
            } catch (IOException e) {
                log.warn("Cannot read settings help " + file + ": " + e);
            }
        }
        return Collections.unmodifiableMap(result);
    }

    /**
     * The help files in {@code folder}, a directory or a folder inside a jar (the packaged tuner):
     * its *.md files except the README and the template, in name order.
     */
    static List<URL> helpFiles(URL folder) {
        if (folder == null) {
            return Collections.emptyList();
        }
        List<String> names = new ArrayList<>();
        try {
            if ("jar".equals(folder.getProtocol())) {
                URLConnection connection = folder.openConnection();
                connection.setUseCaches(false);
                JarFile jar = ((JarURLConnection) connection).getJarFile();
                try {
                    String prefix = ((JarURLConnection) connection).getEntryName();
                    prefix = prefix.endsWith("/") ? prefix : prefix + "/";
                    for (Enumeration<JarEntry> e = jar.entries(); e.hasMoreElements(); ) {
                        String name = e.nextElement().getName();
                        if (name.startsWith(prefix) && name.indexOf('/', prefix.length()) < 0) {
                            names.add(name.substring(prefix.length()));
                        }
                    }
                } finally {
                    jar.close();
                }
            } else {
                Path dir = Paths.get(folder.toURI());
                try (Stream<Path> files = Files.list(dir)) {
                    names.addAll(files.map(p -> p.getFileName().toString()).collect(Collectors.toList()));
                }
            }
        } catch (Exception e) {
            log.warn("Cannot list settings help in " + folder + ": " + e);
            return Collections.emptyList();
        }
        List<URL> files = new ArrayList<>();
        Collections.sort(names);
        for (String name : names) {
            if (name.toLowerCase(Locale.ROOT).endsWith(".md") && !NOT_HELP.contains(name.toUpperCase(Locale.ROOT))) {
                try {
                    files.add(new URL(folder, name));
                } catch (MalformedURLException e) {
                    log.warn("Bad settings help file name " + name);
                }
            }
        }
        return files;
    }

    private static String readText(InputStream in) throws IOException {
        StringBuilder text = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                text.append(line).append('\n');
            }
        }
        return text.toString();
    }

    /** The entries of one help file; images are resolved against {@code base}. */
    static List<Entry> parse(String markdown, URL base) {
        List<Entry> result = new ArrayList<>();
        Entry current = null;
        List<String> pending = new ArrayList<>();
        for (String raw : COMMENT.matcher(markdown).replaceAll("").split("\n", -1)) {
            String line = raw.trim();
            Matcher key = KEY_HEADING.matcher(line);
            if (key.matches()) {
                flush(current, pending, base);
                current = new Entry(key.group(1));
                result.add(current);
            } else if (line.isEmpty()) {
                flush(current, pending, base);
            } else if (current != null) {
                pending.add(line);
            }
        }
        flush(current, pending, base);
        return result;
    }

    private static void flush(Entry entry, List<String> lines, URL base) {
        if (entry == null || lines.isEmpty()) {
            lines.clear();
            return;
        }
        List<String> items = new ArrayList<>();
        StringBuilder paragraph = new StringBuilder();
        for (String line : lines) {
            Matcher image = IMAGE.matcher(line);
            Matcher bullet = BULLET.matcher(line);
            Matcher sub = SUB_HEADING.matcher(line);
            if (image.matches()) {
                flushText(entry, paragraph, items);
                entry.blocks.add(Block.image(image.group(1), resolve(base, image.group(2))));
            } else if (sub.matches()) {
                flushText(entry, paragraph, items);
                entry.blocks.add(Block.paragraph("<b>" + inlineHtml(sub.group(1)) + "</b>", plain(sub.group(1))));
            } else if (bullet.matches()) {
                if (paragraph.length() > 0) {
                    flushText(entry, paragraph, Collections.emptyList());
                }
                items.add(bullet.group(1));
            } else if (!items.isEmpty()) {
                // a wrapped bullet continues the last item
                items.set(items.size() - 1, items.get(items.size() - 1) + " " + line);
            } else {
                paragraph.append(paragraph.length() == 0 ? "" : " ").append(line);
            }
        }
        flushText(entry, paragraph, items);
        lines.clear();
    }

    private static void flushText(Entry entry, StringBuilder paragraph, List<String> items) {
        if (paragraph.length() > 0) {
            String text = paragraph.toString();
            entry.blocks.add(Block.paragraph(inlineHtml(text), plain(text)));
            paragraph.setLength(0);
        }
        if (!items.isEmpty()) {
            StringBuilder html = new StringBuilder("<ul>");
            StringBuilder plain = new StringBuilder();
            for (String item : items) {
                html.append("<li>").append(inlineHtml(item)).append("</li>");
                plain.append(plain.length() == 0 ? "" : "; ").append(plain(item));
            }
            entry.blocks.add(Block.paragraph(html.append("</ul>").toString(), plain.toString()));
            items.clear();
        }
    }

    private static URL resolve(URL base, String path) {
        try {
            return base == null ? new URL(path) : new URL(base, path);
        } catch (MalformedURLException e) {
            log.warn("Bad image path in settings help: " + path);
            return null;
        }
    }

    /** Markdown inline formatting (code, links, bold, italic) as HTML; text is escaped. */
    static String inlineHtml(String text) {
        StringBuilder html = new StringBuilder();
        String[] parts = text.split("`", -1);
        for (int i = 0; i < parts.length; i++) {
            if (i % 2 == 1 && i < parts.length - 1) {
                html.append("<code>").append(escape(parts[i])).append("</code>");
            } else {
                // an unmatched backtick stays as it is
                html.append(formatted(escape(i % 2 == 1 ? "`" + parts[i] : parts[i])));
            }
        }
        return html.toString();
    }

    private static String formatted(String escaped) {
        Matcher link = LINK.matcher(escaped);
        StringBuffer out = new StringBuffer();
        while (link.find()) {
            link.appendReplacement(out, Matcher.quoteReplacement(
                "<a href='" + link.group(2) + "'>" + link.group(1) + "</a>"));
        }
        link.appendTail(out);
        String result = BOLD.matcher(out.toString()).replaceAll("<b>$1</b>");
        return ITALIC.matcher(result).replaceAll("<i>$1</i>");
    }

    /** Text without Markdown marks, for one-line descriptions. */
    static String plain(String text) {
        String result = LINK.matcher(text).replaceAll("$1");
        result = BOLD.matcher(result).replaceAll("$1");
        result = ITALIC.matcher(result).replaceAll("$1");
        return result.replace("`", "");
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&#39;");
    }

    /** One help entry: its blocks in order; the first paragraph is the summary. */
    static final class Entry {
        final String key;
        final List<Block> blocks = new ArrayList<>();

        Entry(String key) {
            this.key = key;
        }

        /** The first paragraph, or null. */
        Block summary() {
            for (Block block : blocks) {
                if (block.image == null) {
                    return block;
                }
            }
            return null;
        }

        /** Whether expanding shows anything beyond the summary. */
        boolean hasMore() {
            return blocks.size() > (summary() == null ? 0 : 1);
        }
    }

    /** A paragraph or list (HTML and plain text) or an image (alt text and location). */
    static final class Block {
        final String html;
        final String plain;
        final String alt;
        final URL image;

        private Block(String html, String plain, String alt, URL image) {
            this.html = html;
            this.plain = plain;
            this.alt = alt;
            this.image = image;
        }

        static Block paragraph(String html, String plain) {
            return new Block(html, plain, null, null);
        }

        static Block image(String alt, URL image) {
            return new Block(null, null, alt, image);
        }
    }
}
