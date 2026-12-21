package com.rusefi.ui.startup;

import javax.swing.*;
import com.rusefi.ui.widgets.FullTextWidth;

import java.awt.*;
import java.awt.geom.Path2D;
import java.util.List;

/**
 * Collapsible "Connection help" row: a header with a chevron and optional tool buttons (Device
 * Manager, driver install), and the troubleshooting tips underneath once expanded.
 * Collapsed by default. Colours from the theme files [tag:console_theme].
 */
public class ConnectionHelpSection extends JPanel {
    private static final int ARC = 10;
    private final JPanel body;
    private final JButton toggle;

    public ConnectionHelpSection(List<String> tips, List<Component> tools) {
        super(new BorderLayout());
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));

        toggle = new JButton("Connection help", new ChevronIcon(false));
        toggle.setIconTextGap(12);
        toggle.setContentAreaFilled(false);
        toggle.setBorderPainted(false);
        toggle.setFocusPainted(false);
        toggle.setHorizontalAlignment(SwingConstants.LEFT);
        toggle.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        Font font = UIManager.getFont("Button.font");
        if (font != null) {
            toggle.setFont(font.deriveFont(Font.BOLD, font.getSize() + 1f));
        }
        toggle.getAccessibleContext().setAccessibleDescription("Show or hide connection troubleshooting tips");

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(toggle, BorderLayout.CENTER);
        JPanel toolRow = new JPanel(new ToolRowLayout());
        toolRow.setOpaque(false);
        toolRow.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
        for (Component tool : tools) {
            toolRow.add(tool);
        }
        header.add(toolRow, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setOpaque(false);
        body.setBorder(BorderFactory.createEmptyBorder(4, 40, 8, 8));
        Color muted = StartupCard.themed("Console.TitleBar.mutedForeground", Color.GRAY);
        for (String tip : tips) {
            JLabel line = new JLabel("•  " + tip);
            line.setForeground(muted);
            line.setBorder(BorderFactory.createEmptyBorder(3, 0, 3, 0));
            body.add(line);
        }
        body.setVisible(false);
        add(body, BorderLayout.CENTER);

        toggle.addActionListener(e -> setExpanded(!body.isVisible()));
    }

    public void setExpanded(boolean expanded) {
        body.setVisible(expanded);
        toggle.setIcon(new ChevronIcon(expanded));
        revalidate();
        repaint();
    }

    public boolean isExpanded() {
        return body.isVisible();
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(StartupCard.CONTENT_WIDTH, super.getPreferredSize().height);
    }

    @Override
    public Dimension getMaximumSize() {
        return getPreferredSize();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(StartupCard.themed("Console.Card.sectionBackground", new Color(0xf7f8fa)));
            g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, ARC, ARC);
            g2.setColor(StartupCard.themed("Console.Card.borderColor", new Color(0xdfe3e9)));
            g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, ARC, ARC);
        } finally {
            g2.dispose();
        }
    }

    /**
     * Right-aligned row, vertically centred, each tool as wide as its whole label needs at the
     * display scale, so a label such as "Open Quick Assist" is never shortened to "Open Quick Ass...".
     */
    static class ToolRowLayout implements LayoutManager {
        private static final int GAP = 8;

        @Override
        public void addLayoutComponent(String name, Component comp) {
        }

        @Override
        public void removeLayoutComponent(Component comp) {
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            int width = 0;
            int height = 0;
            int count = 0;
            for (Component c : parent.getComponents()) {
                if (c.isVisible()) {
                    width += FullTextWidth.preferredWidth(c);
                    height = Math.max(height, c.getPreferredSize().height);
                    count++;
                }
            }
            Insets insets = parent.getInsets();
            return new Dimension(width + Math.max(0, count - 1) * GAP + insets.left + insets.right,
                height + insets.top + insets.bottom);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            return preferredLayoutSize(parent);
        }

        @Override
        public void layoutContainer(Container parent) {
            Insets insets = parent.getInsets();
            int x = parent.getWidth() - insets.right;
            int innerHeight = parent.getHeight() - insets.top - insets.bottom;
            Component[] tools = parent.getComponents();
            for (int i = tools.length - 1; i >= 0; i--) {
                Component c = tools[i];
                if (!c.isVisible()) {
                    continue;
                }
                int width = FullTextWidth.preferredWidth(c);
                int height = Math.min(innerHeight, c.getPreferredSize().height);
                x -= width;
                c.setBounds(x, insets.top + (innerHeight - height) / 2, width, height);
                x -= GAP;
            }
        }
    }

    /** Right-pointing chevron when collapsed, down-pointing when expanded. */
    private static class ChevronIcon implements Icon {
        private final boolean expanded;

        ChevronIcon(boolean expanded) {
            this.expanded = expanded;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(c.getForeground());
                g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                Path2D p = new Path2D.Float();
                if (expanded) {
                    p.moveTo(x + 2, y + 5);
                    p.lineTo(x + 6, y + 9);
                    p.lineTo(x + 10, y + 5);
                } else {
                    p.moveTo(x + 4, y + 2);
                    p.lineTo(x + 8, y + 6);
                    p.lineTo(x + 4, y + 10);
                }
                g2.draw(p);
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return 12;
        }

        @Override
        public int getIconHeight() {
            return 12;
        }
    }
}
