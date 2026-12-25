package com.rusefi.ui.widgets.tune;

import com.github.weisj.jsvg.SVGDocument;
import com.github.weisj.jsvg.parser.LoaderContext;
import com.github.weisj.jsvg.parser.SVGLoader;
import com.github.weisj.jsvg.view.FloatSize;
import com.github.weisj.jsvg.view.ViewBox;
import com.devexperts.logging.Logging;

import javax.swing.*;
import java.awt.*;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.devexperts.logging.Logging.getLogging;

/**
 * Loads an SVG diagram of the extra settings help with jsvg. The wiki figures declare their colours
 * as CSS custom properties ({@code svg{--ink:#252A2B}}, used as {@code var(--ink)}) and name web fonts
 * first in their font lists; jsvg supports neither, so both are rewritten before parsing: variables
 * are replaced by their values, and each font list by the first family Java has.
 * <p>
 * One file serves both themes: in dark mode the custom properties of an
 * {@code @media (prefers-color-scheme: dark)} rule override the light ones
 * ({@code bin/sync_settings_help_figures.py} writes that rule from the wiki's dark figure).
 */
final class HelpSvg {
    private static final Logging log = getLogging(HelpSvg.class);
    private static final Pattern DECLARATION = Pattern.compile("(--[A-Za-z0-9_-]+)\\s*:\\s*([^;}]+)");
    private static final Pattern VAR = Pattern.compile("var\\(\\s*(--[A-Za-z0-9_-]+)\\s*(?:,\\s*([^)]*))?\\)");
    private static final Pattern FONT_FAMILY = Pattern.compile("(font-family\\s*[:=]\\s*\"?)([^;}\"]+)");
    private static final Pattern FONT_FACE = Pattern.compile("@font-face\\s*\\{[^}]*}");
    private static final Pattern DARK_RULE = Pattern.compile(
        "@media\\s*\\(\\s*prefers-color-scheme\\s*:\\s*dark\\s*\\)\\s*\\{\\s*svg\\s*\\{([^}]*)}\\s*}");
    private static final Pattern TSPAN_THEN_SPACE = Pattern.compile("</tspan>[ \\t]+(?=[^<\\s])");
    private static Set<String> installedFamilies;

    private HelpSvg() {
    }

    /** The diagram in its {@code dark} or light colours, or null when it is missing or cannot be read. */
    static SVGDocument load(URL url, boolean dark) {
        if (url == null) {
            return null;
        }
        try (InputStream in = url.openStream()) {
            String svg = prepare(new String(readAll(in), StandardCharsets.UTF_8), dark);
            return new SVGLoader().load(new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8)),
                url.toURI(), LoaderContext.createDefault());
        } catch (IOException | URISyntaxException | RuntimeException e) {
            log.warn("Cannot load help diagram " + url + ": " + e);
            return null;
        }
    }

    /** The SVG text jsvg can draw: custom properties resolved for the theme, web fonts replaced. */
    static String prepare(String svg, boolean dark) {
        // embedded fonts are large and jsvg cannot use them
        svg = FONT_FACE.matcher(svg).replaceAll("");
        Map<String, String> values = new HashMap<>();
        StringBuilder darkDeclarations = new StringBuilder();
        Matcher darkRule = DARK_RULE.matcher(svg);
        while (darkRule.find()) {
            darkDeclarations.append(darkRule.group(1)).append(';');
        }
        // jsvg does not understand @media; only its custom properties matter here
        svg = DARK_RULE.matcher(svg).replaceAll("");
        Matcher declaration = DECLARATION.matcher(svg);
        while (declaration.find()) {
            values.putIfAbsent(declaration.group(1), declaration.group(2).trim());
        }
        if (dark) {
            Matcher override = DECLARATION.matcher(darkDeclarations);
            while (override.find()) {
                values.put(override.group(1), override.group(2).trim());
            }
        }
        svg = resolveVars(svg, values);
        // jsvg drops the space in "<tspan>Max</tspan> 10%"; a no-break space survives
        svg = TSPAN_THEN_SPACE.matcher(svg).replaceAll("</tspan>&#160;");
        return replaceFonts(svg);
    }

    private static String resolveVars(String svg, Map<String, String> values) {
        Matcher var = VAR.matcher(svg);
        StringBuffer out = new StringBuffer();
        while (var.find()) {
            String value = values.get(var.group(1));
            if (value == null) {
                value = var.group(2) == null ? "currentColor" : var.group(2).trim();
            }
            var.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        var.appendTail(out);
        return out.toString();
    }

    private static String replaceFonts(String svg) {
        Matcher family = FONT_FAMILY.matcher(svg);
        StringBuffer out = new StringBuffer();
        while (family.find()) {
            family.appendReplacement(out, Matcher.quoteReplacement(family.group(1) + firstAvailableFont(family.group(2))));
        }
        family.appendTail(out);
        return out.toString();
    }

    /** The first family of a CSS font list that Java can use; generic names map to Java's logical fonts. */
    static String firstAvailableFont(String list) {
        for (String name : list.split(",")) {
            String family = name.trim().replaceAll("^['\"]|['\"]$", "");
            String logical = logicalFont(family);
            if (logical != null) {
                return logical;
            }
            if (installed().contains(family.toLowerCase(Locale.ROOT))) {
                return family;
            }
        }
        return Font.SANS_SERIF;
    }

    private static String logicalFont(String family) {
        switch (family.toLowerCase(Locale.ROOT)) {
            case "sans-serif":
            case "system-ui":
                return Font.SANS_SERIF;
            case "serif":
                return Font.SERIF;
            case "monospace":
                return Font.MONOSPACED;
            default:
                return null;
        }
    }

    private static synchronized Set<String> installed() {
        if (installedFamilies == null) {
            installedFamilies = new HashSet<>();
            for (String family : GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()) {
                installedFamilies.add(family.toLowerCase(Locale.ROOT));
            }
        }
        return installedFamilies;
    }

    /**
     * The diagram as a component at most {@code maxWidth} wide, keeping its aspect ratio; its alt
     * text in italics when it cannot be drawn.
     */
    static JComponent view(URL url, String alt, int maxWidth, boolean dark) {
        SVGDocument document = load(url, dark);
        String text = alt == null ? "" : alt.trim();
        if (document == null) {
            JLabel missing = new JLabel("<html><i>" + text.replace("&", "&amp;").replace("<", "&lt;") + "</i></html>");
            missing.setName("settingHelpImageMissing");
            return missing;
        }
        FloatSize size = document.size();
        int width = Math.max(1, Math.min(maxWidth, Math.round(size.width)));
        int height = Math.max(1, Math.round(size.height * width / Math.max(1f, size.width)));
        JPanel view = new JPanel(null) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                try {
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                    g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                    document.render(this, g2, new ViewBox(0, 0, getWidth(), getHeight()));
                } finally {
                    g2.dispose();
                }
            }
        };
        view.setName("settingHelpImage");
        view.setOpaque(false);
        Dimension preferred = new Dimension(width, height);
        view.setPreferredSize(preferred);
        view.setMaximumSize(preferred);
        view.setAlignmentX(Component.LEFT_ALIGNMENT);
        view.getAccessibleContext().setAccessibleName(text);
        return view;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) > 0) {
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }
}
