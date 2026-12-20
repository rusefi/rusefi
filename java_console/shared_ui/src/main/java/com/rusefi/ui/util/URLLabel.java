package com.rusefi.ui.util;

import com.rusefi.core.ui.ErrorMessageHelper;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;

public class URLLabel extends JLabel {
    private String text;

    public URLLabel(String text, URI uri) {
        setup(text, uri);
    }

    public URLLabel(String uri) {
        this(uri, uri);
    }

    public URLLabel(String text, String uri) {
        setup(text, createUri(uri));
    }

    public static URI createUri(String uri) {
        URI oURI;
        try {
            oURI = new URI(uri);
        } catch (URISyntaxException e) {
            // converts to runtime exception for ease of use
            // if you cannot be sure at compile time that your
            // uri is valid, construct your uri manually and
            // use the other constructor.
            throw new RuntimeException(e);
        }
        return oURI;
    }

    public static void open(String url) {
        try {
            open(new URI(url));
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    public void setup(String t, final URI u) {
        setCursor(new Cursor(Cursor.HAND_CURSOR));
        text = t;
        setText(text);
        setToolTipText(u.toString());
        addUrlAction(this, u);
        addMouseListener(new MouseAdapter() {

            public void mouseEntered(MouseEvent e) {
                setText(text, false);
            }

            public void mouseExited(MouseEvent e) {
                setText(text, true);
            }
        });
    }

    public static void addUrlAction(JComponent component, final URI u) {
        component.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) {
                open(u);
            }
        });
    }

    @Override
    public void setText(String text) {
        setText(text, true);
    }

    public void setText(String text, boolean ul) {
        super.setText(linkHtml(text, ul));
        this.text = text;
    }

    /** Label HTML that draws {@code text} as a link in the theme's link colour. */
    static String linkHtml(String text, boolean underlined) {
        String link = underlined ? "<u>" + text + "</u>" : text;
        return "<html><span style=\"color: " + linkColor() + ";\">" + link + "</span></html>";
    }

    /** The console theme's link colour [tag:console_theme], or the classic dark blue without that theme. */
    private static String linkColor() {
        Color color = UIManager.getColor("Console.Link.foreground");
        return color == null ? "#000099" : String.format("#%06x", color.getRGB() & 0xffffff);
    }

    public static void open(URI uri) {
        if (Desktop.isDesktopSupported()) {
            Desktop desktop = Desktop.getDesktop();
            try {
                desktop.browse(uri);
            } catch (IOException e) {
                ErrorMessageHelper.showErrorDialog("Failed to launch the link, " +
                                "your computer is likely misconfigured.",
                        "Cannot Launch Link");
            }
        } else {
            ErrorMessageHelper.showErrorDialog("Java is not able to launch links on your computer.",
                    "Cannot Launch Link");
        }
    }
}
