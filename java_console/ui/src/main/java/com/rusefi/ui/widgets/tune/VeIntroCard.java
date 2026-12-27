package com.rusefi.ui.widgets.tune;

import com.formdev.flatlaf.util.UIScale;
import com.rusefi.core.preferences.storage.Node;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Before the first session: a checklist that ticks itself and three sentences on how to ride, on a card like the
 * cockpit's, with a small caption, and below both what to know before Start ([tag:ve_start_at_once]). It never blocks:
 * there is nothing to tick by hand. "Don't show again" is remembered; "How it works" brings it back.
 * <p>
 * The caption row holds "What Start does", "Don't show again" and Hide, so they always show. Below it the checklist and
 * the ride sentences sit side by side, the sentences wrapped in the width left beside the checklist, and under them the
 * lines about Start at the full width. Given less height than that needs ({@link #heightFor}), all of it
 * scrolls inside the card instead of being cut.
 */
final class VeIntroCard extends JPanel {
    /** [tag:ve_start_at_once] Not "intro_hidden": who ticked that saw a card without the lines on Start. */
    static final String HIDDEN_KEY = "intro_hidden_2";
    static final String TITLE = "Before you start";
    static final String HOW_TO_RIDE_TITLE = "How to ride";
    static final String[] HOW_TO_RIDE = {
        "Hold RPM and load steady for a few seconds in each area; every cell learns from steady running only.",
        "Open the throttle gently: sudden changes are not learned.",
        "If a card turns red and says LEAN, back off the throttle.",
    };
    /** The checklist takes at most this share of the width; the ride sentences keep the rest. */
    static final double CHECKS_SHARE = 0.55;
    /** The spacing grid at 100 %. */
    private static final int SMALL = 4;
    private static final int GAP = 8;
    private static final int CARD_PADDING = 12;
    private static final int COLUMNS_GAP = 16;

    /** One item of the checklist. */
    static final class Item {
        final boolean ok;
        /** What is fine, or what to do. */
        final String text;

        Item(boolean ok, String text) {
            this.ok = ok;
            this.text = text;
        }

        @Override
        public String toString() {
            return (ok ? "OK " : "TO DO ") + text;
        }
    }

    final JPanel checks = new JPanel(new GridLayout(0, 1, 0, UIScale.scale(2)));
    final JCheckBox dontShow = new JCheckBox("Don't show again");
    final JButton hide = new JButton("Hide");
    /** Opens the full text on Start; shown with {@link #facts} only. */
    final JButton whatStartDoes = new JButton("What Start does");
    final JLabel caption = new JLabel(TITLE);
    private final JLabel heading = new JLabel(HOW_TO_RIDE_TITLE);
    /** The same heading in the caption row, over the ride sentences, where it fits beside the caption and the buttons. */
    final JLabel headingUp = new JLabel(HOW_TO_RIDE_TITLE);
    private final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, UIScale.scale(GAP), 0));
    private final List<VeMessageArea> ride = new ArrayList<>();
    /** [tag:ve_start_at_once] What to know before Start, one line each under both columns; spare ones are hidden. */
    private final List<VeMessageArea> facts = new ArrayList<>();
    /** The labels {@link #facts} follow, in the same order. */
    private final List<JLabel> factTexts = new ArrayList<>();
    private final List<JLabel> lines = new ArrayList<>();
    private final JPanel header = new JPanel(new BorderLayout(UIScale.scale(GAP), 0));
    private final Content content = new Content();
    final JScrollPane scroll = new JScrollPane(content, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
        ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);

    /** @param closed runs when the operator hides the card */
    VeIntroCard(Node settings, Runnable save, Runnable closed) {
        super(null);
        setLayout(new Card());
        checks.setOpaque(false);
        header.setOpaque(false);
        header.add(caption, BorderLayout.WEST);
        buttons.setOpaque(false);
        dontShow.setSelected(hidden(settings));
        dontShow.addItemListener(e -> {
            settings.setProperty(HIDDEN_KEY, Boolean.toString(dontShow.isSelected()));
            save.run();
        });
        hide.addActionListener(e -> closed.run());
        hide.getAccessibleContext().setAccessibleName("Hide the checklist");
        dontShow.setOpaque(false);
        whatStartDoes.setVisible(false);
        buttons.add(whatStartDoes);
        buttons.add(dontShow);
        buttons.add(hide);
        header.add(buttons, BorderLayout.EAST);
        add(header);
        headingUp.setVisible(false);
        add(headingUp);
        content.setOpaque(false);
        content.add(checks);
        content.add(heading);
        for (String sentence : HOW_TO_RIDE) {
            // Wraps beside the checklist instead of being cut where the card is narrow.
            VeMessageArea line = new VeMessageArea(1, 3, new JLabel(sentence));
            ride.add(line);
            content.add(line);
        }
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.getVerticalScrollBar().setUnitIncrement(UIScale.scale(16));
        add(scroll);
        getAccessibleContext().setAccessibleName(TITLE);
        style();
    }

    @Override
    public void updateUI() {
        super.updateUI();
        if (heading != null) {
            style();
        }
    }

    /** The cockpit's card look and quiet caption; plain colours, so set again when the theme changes. */
    private void style() {
        int pad = UIScale.scale(GAP);
        TuningStyle.styleCard(this, pad, UIScale.scale(CARD_PADDING));
        Font base = UIManager.getFont("Label.font");
        if (base == null) {
            base = new JLabel().getFont();
        }
        caption.setFont(base.deriveFont(Font.BOLD, base.getSize2D() * 0.92f));
        caption.setForeground(TuningStyle.muted());
        heading.setFont(base.deriveFont(Font.BOLD));
        headingUp.setFont(heading.getFont());
    }

    /** The operator chose "Don't show again"; a damaged value counts as not chosen. */
    static boolean hidden(Node settings) {
        return "true".equalsIgnoreCase(settings.getProperty(HIDDEN_KEY, "false"));
    }

    /**
     * @param items the checklist
     * @param lines what to know before Start; empty for a tab without VE tables
     */
    void show(List<Item> items, List<String> lines) {
        while (facts.size() < lines.size()) {
            JLabel text = new JLabel();
            VeMessageArea line = new VeMessageArea(1, 3, text);
            factTexts.add(text);
            facts.add(line);
            content.add(line);
        }
        for (int i = 0; i < facts.size(); i++) {
            String text = i < lines.size() ? lines.get(i) : "";
            if (!text.equals(factTexts.get(i).getText())) {
                factTexts.get(i).setText(text);
            }
            facts.get(i).setVisible(!text.isEmpty());
        }
        whatStartDoes.setVisible(!lines.isEmpty());
        show(items);
    }

    private void show(List<Item> items) {
        while (lines.size() < items.size()) {
            JLabel line = new JLabel();
            lines.add(line);
            checks.add(line);
        }
        for (int i = 0; i < lines.size(); i++) {
            JLabel line = lines.get(i);
            if (i >= items.size()) {
                line.setText("");
                line.setIcon(null);
                line.setToolTipText(null);
                continue;
            }
            Item item = items.get(i);
            if (!line.getText().equals(item.text)) {
                line.setText(item.text);
                // Where the card is narrow the line ends with "...": the tooltip has all of it.
                line.setToolTipText(VeMessageArea.tooltipHtml(item.text));
            }
            VeStatus.Level level = item.ok ? VeStatus.Level.WORKING : VeStatus.Level.ACTION;
            line.setIcon(new VeStatusStrip.LevelIcon(level, line.getFont().getSize() + 2));
            line.getAccessibleContext().setAccessibleName((item.ok ? "Done: " : "To do: ") + item.text);
        }
        revalidate();
    }

    /** The lines under the columns, each with a line end. */
    String factsForUnitTest() {
        StringBuilder text = new StringBuilder();
        for (VeMessageArea line : facts) {
            if (line.isVisible()) {
                text.append(line.text()).append('\n');
            }
        }
        return text.toString();
    }

    String textForUnitTest() {
        StringBuilder text = new StringBuilder();
        for (JLabel line : lines) {
            text.append(line.getAccessibleContext().getAccessibleName()).append('\n');
        }
        return text.toString();
    }

    /** The height the card needs at this width to show everything without scrolling. */
    int heightFor(int width) {
        Insets insets = getInsets();
        int inner = width - insets.left - insets.right;
        return insets.top + header.getPreferredSize().height + UIScale.scale(SMALL)
            + content.heightFor(inner, headingFitsUp(inner)) + insets.bottom;
    }

    /**
     * The ride sentences' heading fits in the caption row above them, between the caption and the buttons: the
     * sentences then start a line higher.
     */
    private boolean headingFitsUp(int inner) {
        int x = content.rideLeft(inner);
        return x >= caption.getPreferredSize().width + UIScale.scale(GAP)
            && x + headingUp.getPreferredSize().width + UIScale.scale(GAP) <= inner - buttons.getPreferredSize().width;
    }

    /** The least height: the caption row with Hide, and one line of the checklist (the rest scrolls). */
    @Override
    public Dimension getMinimumSize() {
        Insets insets = getInsets();
        FontMetrics metrics = heading.getFontMetrics(heading.getFont());
        return new Dimension(0, insets.top + header.getPreferredSize().height + UIScale.scale(SMALL)
            + 2 * metrics.getHeight() + insets.bottom);
    }

    /** Caption row on top, the scrolling checklist and sentences below it. */
    private final class Card implements LayoutManager {
        @Override
        public void addLayoutComponent(String name, Component comp) {
        }

        @Override
        public void removeLayoutComponent(Component comp) {
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            int width = parent.getWidth() > 0 ? parent.getWidth() : content.naturalWidth() + getInsets().left
                + getInsets().right;
            return new Dimension(width, heightFor(width));
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            return getMinimumSize();
        }

        @Override
        public void layoutContainer(Container parent) {
            Insets insets = parent.getInsets();
            int width = parent.getWidth() - insets.left - insets.right;
            int top = insets.top;
            int headerHeight = header.getPreferredSize().height;
            header.setBounds(insets.left, top, width, headerHeight);
            boolean up = headingFitsUp(width);
            content.headingUp = up;
            heading.setVisible(!up);
            headingUp.setVisible(up);
            if (up) {
                Dimension size = headingUp.getPreferredSize();
                // On the caption's baseline, over the sentences.
                int baseline = top + header.getBaseline(width, headerHeight);
                int y = header.getBaseline(width, headerHeight) < 0 ? top + (headerHeight - size.height) / 2
                    : baseline - headingUp.getBaseline(size.width, size.height);
                headingUp.setBounds(insets.left + content.rideLeft(width), y, size.width, size.height);
            }
            top += headerHeight + UIScale.scale(SMALL);
            scroll.setBounds(insets.left, top, width, Math.max(0, parent.getHeight() - insets.bottom - top));
            scroll.doLayout();
        }
    }

    /**
     * The checklist at the left (at most {@link #CHECKS_SHARE} of the width), the ride sentences wrapped beside it, and
     * {@link #facts} under both at the full width.
     */
    private final class Content extends JPanel implements Scrollable {
        Content() {
            super(null);
        }

        private int checksWidth(int width) {
            return Math.min(checks.getPreferredSize().width, (int) (width * CHECKS_SHARE));
        }

        int naturalWidth() {
            return checks.getPreferredSize().width + UIScale.scale(COLUMNS_GAP) + UIScale.scale(500);
        }

        /** The heading stands in the caption row ({@link #headingUp}), not over the sentences here. */
        boolean headingUp;

        /** Where the ride sentences start, from the content's left edge. */
        int rideLeft(int width) {
            return checksWidth(width) + UIScale.scale(COLUMNS_GAP);
        }

        int heightFor(int width, boolean up) {
            int rideWidth = Math.max(1, width - checksWidth(width) - UIScale.scale(COLUMNS_GAP));
            int rideHeight = up ? 0 : heading.getPreferredSize().height;
            for (VeMessageArea line : ride) {
                rideHeight += UIScale.scale(2) + heightOf(line, rideWidth);
            }
            int height = Math.max(checks.getPreferredSize().height, rideHeight);
            for (VeMessageArea line : facts) {
                if (line.isVisible()) {
                    height += UIScale.scale(2) + heightOf(line, Math.max(1, width));
                }
            }
            return height;
        }

        /** The height of a sentence's own lines, wrapped at this width. */
        private int heightOf(VeMessageArea line, int width) {
            FontMetrics metrics = line.getFontMetrics(line.getFont());
            return Math.max(1, Math.min(line.maxLines(), line.wrapped(metrics, width).size())) * metrics.getHeight();
        }

        @Override
        public Dimension getPreferredSize() {
            int width = getWidth() > 0 ? getWidth() : naturalWidth();
            return new Dimension(width, heightFor(width, headingUp));
        }

        @Override
        public void doLayout() {
            int width = getWidth();
            int left = checksWidth(width);
            checks.setBounds(0, 0, left, checks.getPreferredSize().height);
            int x = left + UIScale.scale(COLUMNS_GAP);
            int rideWidth = Math.max(0, width - x);
            int y = 0;
            int headingHeight = headingUp ? 0 : heading.getPreferredSize().height;
            heading.setBounds(x, y, rideWidth, headingHeight);
            y += headingHeight;
            for (VeMessageArea line : ride) {
                y += UIScale.scale(2);
                int height = heightOf(line, rideWidth);
                line.setBounds(x, y, rideWidth, height);
                y += height;
            }
            y = Math.max(y, checks.getPreferredSize().height);
            for (VeMessageArea line : facts) {
                if (line.isVisible()) {
                    y += UIScale.scale(2);
                    int height = heightOf(line, width);
                    line.setBounds(0, y, width, height);
                    y += height;
                }
            }
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return UIScale.scale(16);
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return Math.max(UIScale.scale(16), visibleRect.height - UIScale.scale(16));
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }
}
