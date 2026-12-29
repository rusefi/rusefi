package com.rusefi.ui.widgets.tune;

import com.formdev.flatlaf.util.UIScale;
import com.rusefi.core.preferences.storage.Node;
import org.jetbrains.annotations.Nullable;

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
 * <p>
 * [tag:ve_checklist_fold] Once every check has passed for {@link #FOLD_SECONDS} the card is one line, so that the table
 * gets its room: the tick, {@link #ready} and "Show the checks", which opens all of the card until the same button folds
 * it. A check that has failed for {@link #OPEN_SECONDS} opens it, so a reading that comes and goes moves no table. A tune
 * or console setting that is wrong opens it at once, and the pane holds it open while live tuning runs.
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
    private static final int COLUMNS_GAP = 16;

    /** One item of the checklist. */
    static final class Item {
        final boolean ok;
        /** What is fine, or what to do. */
        final String text;
        /** A setting the tuner has to change: unlike a reading it does not come back by itself. */
        final boolean setting;

        Item(boolean ok, String text) {
            this(ok, text, false);
        }

        private Item(boolean ok, String text, boolean setting) {
            this.ok = ok;
            this.text = text;
            this.setting = setting;
        }

        static Item setting(String text) {
            return new Item(false, text, true);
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
    /** The folded card's text, in the caption's place. */
    final JLabel readyLine = new JLabel();
    /** Opens the folded card and folds it again; shown while the checks pass, beside Hide in both. */
    final JButton foldButton = new JButton(SHOW_CHECKS);
    static final String SHOW_CHECKS = "Show the checks";
    static final String FOLD_CHECKS = "Fold the checks";
    /** So long every check has to pass without a break before the card folds. */
    static final double FOLD_SECONDS = 2;
    /** So long a check has to fail without a break before the card opens. */
    static final double OPEN_SECONDS = 1;
    /** Looks further apart say nothing of the time between them: the card did not show, or the trims were read. */
    private static final double LOOKS_APART_SECONDS = 1;
    /** Whether the last look at the checks passed, since when, and when it was. */
    private boolean pass;
    private double since = Double.NaN;
    private double looked = Double.NaN;
    /** The checks have passed for long enough, and not failed for long enough since. */
    private boolean passed;
    /** The tuner wants the whole card. */
    private boolean opened;
    private boolean folded;
    private boolean allOk;
    private boolean wrongSetting;
    /** Runs when the card folds or opens. */
    Runnable foldChanged = () -> { };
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
        readyLine.setVisible(false);
        header.add(readyLine, BorderLayout.CENTER);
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
        foldButton.addActionListener(e -> open(!opened));
        foldButton.setVisible(false);
        buttons.add(whatStartDoes);
        buttons.add(dontShow);
        buttons.add(foldButton);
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
        TuningStyle.styleCard(this, UIScale.scale(folded ? SMALL : VeCockpit.GAP), UIScale.scale(VeCockpit.PAD));
        Font base = UIManager.getFont("Label.font");
        if (base == null) {
            base = new JLabel().getFont();
        }
        caption.setFont(base.deriveFont(Font.BOLD, base.getSize2D() * 0.92f));
        caption.setForeground(TuningStyle.muted());
        heading.setFont(base.deriveFont(Font.BOLD));
        headingUp.setFont(heading.getFont());
        readyLine.setFont(heading.getFont());
        readyLine.setIcon(new VeStatusStrip.LevelIcon(VeStatus.Level.WORKING, readyLine.getFont().getSize() + 2));
    }

    /** "Ready: all 5 checks pass. Press Start live tuning." */
    static String ready(int checks) {
        return "All " + checks + " checks pass. Choose Live tuning… to review the banks.";
    }

    /** The same while the preview runs. */
    static String previewReady(int checks) {
        return "Preview runs: all " + checks + " checks pass. It writes nothing. Press " + "Live tuning…"
            + " to tune.";
    }

    boolean isFolded() {
        return folded;
    }

    /** Shows the whole card until the tuner folds it, or lets it be one line again while the checks pass. */
    void open(boolean whole) {
        opened = whole;
        showFold();
    }

    /**
     * Decides after {@link #show} whether the card is one line.
     * @param line   what it says then; null where it may not fold: the whole card shows at once
     * @param starts Start would not refuse for a reason that is no check of the list
     * @param time   seconds, on any clock
     */
    void fold(@Nullable String line, boolean starts, double time) {
        boolean now = allOk && starts;
        boolean apart = !(time - looked <= LOOKS_APART_SECONDS);
        if (now != pass || apart) {
            since = time;
        }
        if (apart && !now) {
            // The checks may have failed for long; where they pass the line stays, so that the table does not move.
            passed = false;
        }
        pass = now;
        looked = time;
        if (line == null || wrongSetting) {
            passed = false;
        } else {
            if (now != passed && time - since >= (now ? FOLD_SECONDS : OPEN_SECONDS)) {
                passed = now;
            }
            if (!line.equals(readyLine.getText())) {
                readyLine.setText(line);
                // Where the card is narrow the line ends with "...": the tooltip has all of it.
                readyLine.setToolTipText(VeMessageArea.tooltipHtml(line));
            }
        }
        showFold();
    }

    private void showFold() {
        foldButton.setText(opened ? FOLD_CHECKS : SHOW_CHECKS);
        foldButton.setVisible(passed);
        boolean fold = passed && !opened;
        if (fold == folded) {
            return;
        }
        folded = fold;
        caption.setVisible(!fold);
        readyLine.setVisible(fold);
        dontShow.setVisible(!fold);
        whatStartDoes.setVisible(!fold && !facts.isEmpty() && facts.get(0).isVisible());
        scroll.setVisible(!fold);
        style();
        revalidate();
        repaint();
        foldChanged.run();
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
        whatStartDoes.setVisible(!lines.isEmpty() && !folded);
        allOk = items.stream().allMatch(item -> item.ok);
        wrongSetting = items.stream().anyMatch(item -> item.setting);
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

    /** The height the card needs at this width to show everything without scrolling; folded, its one line. */
    int heightFor(int width) {
        Insets insets = getInsets();
        if (folded) {
            return insets.top + header.getPreferredSize().height + insets.bottom;
        }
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

    /** The least height: the caption row with Hide, and one line of the checklist (the rest scrolls); folded, its line. */
    @Override
    public Dimension getMinimumSize() {
        if (folded) {
            return new Dimension(0, heightFor(0));
        }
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
            if (folded) {
                headingUp.setVisible(false);
                return;
            }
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
