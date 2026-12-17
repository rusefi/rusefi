package com.rusefi.ui.laf;

import javax.swing.*;
import javax.swing.border.AbstractBorder;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.lang.ref.WeakReference;

/**
 * A titled group inside a Tuning dialog: a rounded outline with the bold title inside its top
 * edge. The outline turns accent-tinted under the mouse to show which group a field belongs to.
 * Colours: Console.Tuning.section.* theme keys [tag:console_theme].
 */
public class GradientTitleBorder extends AbstractBorder {
    private static final int ARC = 10;
    public static final int TITLE_HEIGHT = 24;
    public static final int PADDING = 8;
    /** Space kept above and below the outline. */
    public static final int VERTICAL_MARGIN = 3;
    private final String title;
    private boolean mouseOver = false;
    private String linkText;
    private Component linkGroup;
    /** [tag:panel_header] A row of the group's own laid out on the title line, right of the title. */
    private Component titleLine;

    public GradientTitleBorder(String title) {
        this.title = title;
    }

    /**
     * A link at the right end of the title line, such as "Fuel guide ↗" for a group whose INI text
     * line is only a URL. The border paints it; clicks and the hand cursor come from {@code group}.
     */
    public void setLink(JComponent group, String text, String tooltip, Runnable open) {
        linkText = text;
        linkGroup = group;
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                boolean over = isOverLink(e.getPoint());
                group.setCursor(over ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : null);
                group.setToolTipText(over ? tooltip : null);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                group.setCursor(null);
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (isOverLink(e.getPoint())) {
                    open.run();
                }
            }
        };
        group.addMouseListener(mouse);
        group.addMouseMotionListener(mouse);
        group.repaint();
    }

    /**
     * [tag:panel_header] Lets {@code row}, the group's first child, share the title line: the
     * border keeps no room of its own above the group's content and centres the title on the row.
     * The row must leave the title's width free at its left; see {@link #titleWidth}.
     */
    public void setTitleLine(Component row) {
        titleLine = row;
    }

    /** From the group's left edge to the end of the title. */
    public int titleWidth(Component c) {
        Font base = c.getFont() != null ? c.getFont() : UIManager.getFont("Label.font");
        return PADDING + 2 + c.getFontMetrics(base.deriveFont(Font.BOLD)).stringWidth(title);
    }

    public String getLinkText() {
        return linkText;
    }

    /** True when {@code point}, in the group's coordinates, is on the painted link. */
    public boolean isOverLink(Point point) {
        Rectangle link = linkGroup == null ? null : linkBounds(linkGroup, 0, 0, linkGroup.getWidth());
        return link != null && link.contains(point);
    }

    /** Where the link sits at the right end of the title line, or null without a link. */
    private Rectangle linkBounds(Component c, int x, int y, int width) {
        if (linkText == null || c.getFont() == null) {
            return null;
        }
        int linkWidth = c.getFontMetrics(c.getFont()).stringWidth(linkText);
        return new Rectangle(x + width - PADDING - 4 - linkWidth, y + VERTICAL_MARGIN, linkWidth + 4, TITLE_HEIGHT);
    }

    public static GradientTitleBorder installBorder(String uiName, JPanel panelWidget) {
        GradientTitleBorder border = new GradientTitleBorder(uiName);
        panelWidget.setBorder(border);
        border.installMouseListener(panelWidget);
        return border;
    }

    /**
     * Lights the outline of the innermost hover group under the pointer, and only that one.
     * The group is worked out from where each mouse event says the pointer is, not from the
     * group's own enter / exit events: a quick move skips a group's thin margin and lands straight
     * on one of its fields, so the group itself may never see mouseEntered.
     */
    public void installMouseListener(Component c) {
        hoverGroup = c;
        installHoverTracker();
        c.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !c.isShowing()) {
                setMouseOver(false);
            }
        });
    }

    /** The group whose outline this border lights under the mouse, or null for a plain border. */
    private Component hoverGroup;
    /** The one border lit right now; weak so a closed dialog is not kept alive. */
    private static WeakReference<GradientTitleBorder> lit = new WeakReference<>(null);
    private static boolean trackerInstalled;

    private static void installHoverTracker() {
        if (trackerInstalled) {
            return;
        }
        trackerInstalled = true;
        Toolkit.getDefaultToolkit().addAWTEventListener(event -> {
            if (event instanceof MouseEvent) {
                light(groupUnderPointer((MouseEvent) event));
            }
        }, AWTEvent.MOUSE_EVENT_MASK | AWTEvent.MOUSE_MOTION_EVENT_MASK);
    }

    /**
     * The innermost hover group under the pointer, or null when the pointer is over none or has
     * left the window. During a drag Swing keeps sending events to the pressed component, so the
     * pointer is looked up from the top of its hierarchy rather than taken as the event's source.
     */
    static GradientTitleBorder groupUnderPointer(MouseEvent e) {
        Component source = e.getComponent();
        if (source == null || e.getID() == MouseEvent.MOUSE_EXITED && source instanceof Window) {
            return null;
        }
        Component root = source;
        while (root.getParent() != null && !(root instanceof Window)) {
            root = root.getParent();
        }
        Point p = SwingUtilities.convertPoint(source, e.getPoint(), root);
        Component under = SwingUtilities.getDeepestComponentAt(root, p.x, p.y);
        for (Component c = under; c != null; c = c.getParent()) {
            if (c instanceof JComponent && ((JComponent) c).getBorder() instanceof GradientTitleBorder) {
                GradientTitleBorder border = (GradientTitleBorder) ((JComponent) c).getBorder();
                if (border.hoverGroup == c) {
                    return border;
                }
            }
        }
        return null;
    }

    private static void light(GradientTitleBorder border) {
        GradientTitleBorder previous = lit.get();
        if (previous == border) {
            return;
        }
        if (previous != null) {
            previous.setMouseOver(false);
        }
        lit = new WeakReference<>(border);
        if (border != null) {
            border.setMouseOver(true);
        }
    }

    private void setMouseOver(boolean over) {
        if (mouseOver == over) {
            return;
        }
        mouseOver = over;
        if (!over && lit.get() == this) {
            lit = new WeakReference<>(null);
        }
        hoverGroup.repaint();
    }

    public String getTitle() {
        return title;
    }

    /** True while the outline is drawn in the hover colour. */
    boolean isHighlightedForTests() {
        return mouseOver;
    }

    private static Color color(String key, Color fallback) {
        Color color = UIManager.getColor(key);
        return color != null ? color : fallback;
    }

    @Override
    public void paintBorder(Component c, Graphics g, int x, int y, int width, int height) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setColor(mouseOver
                ? color("Console.Tuning.section.hoverBorderColor", new Color(0x92b1f5))
                : color("Console.Tuning.section.borderColor", new Color(0xdfe3e9)));
            g2.drawRoundRect(x, y + VERTICAL_MARGIN, width - 1, height - 2 * VERTICAL_MARGIN - 1, ARC, ARC);

            Font base = c.getFont() != null ? c.getFont() : g2.getFont();
            g2.setFont(base.deriveFont(Font.BOLD));
            FontMetrics fm = g2.getFontMetrics();
            g2.setColor(color("Console.Tuning.section.title", color("Label.foreground", Color.DARK_GRAY)));
            int lineHeight = titleLine != null && titleLine.getHeight() > 0 ? titleLine.getHeight() : TITLE_HEIGHT;
            int baseline = y + VERTICAL_MARGIN + (lineHeight - fm.getHeight()) / 2 + fm.getAscent() + 1;
            g2.drawString(title, x + PADDING + 2, baseline);

            Rectangle link = linkBounds(c, x, y, width);
            if (link != null) {
                g2.setFont(base);
                g2.setColor(color("Console.Link.foreground", Color.BLUE));
                g2.drawString(linkText, link.x + 2, baseline);
            }
        } finally {
            g2.dispose();
        }
    }

    @Override
    public Insets getBorderInsets(Component c) {
        return getBorderInsets(c, new Insets(0, 0, 0, 0));
    }

    @Override
    public Insets getBorderInsets(Component c, Insets insets) {
        int top = titleLine != null ? VERTICAL_MARGIN : TITLE_HEIGHT + VERTICAL_MARGIN;
        insets.set(top, PADDING, PADDING - 2 + VERTICAL_MARGIN, PADDING);
        return insets;
    }
}
