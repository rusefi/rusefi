package com.rusefi.ui.widgets.tune;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.util.UIScale;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * [tag:ve_result_card] The card above the table after Stop: what {@link VeSessionResult} says, one text per row, with a
 * "Show" button at the left of a line that has cells. The title row with OK always shows. Given less height than
 * {@link #heightFor} asks, the texts scroll inside the card instead of being cut. Nothing on it has a tooltip.
 */
final class VeResultCard extends JPanel {
    static final String TITLE = "Session result";
    /** The spacing grid at 100 %. */
    private static final int SMALL = 4;
    private static final int GAP = 8;
    private static final int BETWEEN = 2;
    /** Far more than any text needs: the card scrolls, and without a tooltip a cut text would be lost. */
    private static final int MAX_LINES = 40;

    /** One text with the button of its line, if it has one. */
    private static final class Row {
        @Nullable
        final JButton show;
        final JLabel source = new JLabel();
        final VeMessageArea area = new VeMessageArea(0, MAX_LINES, source);

        Row(@Nullable JButton show) {
            this.show = show;
        }

        /** @return the text changed */
        boolean set(@Nullable String text) {
            String next = text == null ? "" : text;
            if (next.equals(source.getText())) {
                return false;
            }
            source.setText(next);
            // The area repeats its text as a tooltip.
            area.setToolTipText(null);
            if (show != null) {
                show.setVisible(!next.isEmpty());
                area.setVisible(!next.isEmpty());
                show.getAccessibleContext().setAccessibleName("Show: " + next);
            }
            return true;
        }
    }

    final JButton ok = new JButton("OK");
    final JButton save = new JButton("Save CSV");
    VeSessionCsv export;
    final Map<VeSessionResult.Line, JButton> showButtons = new EnumMap<>(VeSessionResult.Line.class);
    private final JLabel title = new JLabel(TITLE);
    private final JPanel header = new JPanel(new BorderLayout(UIScale.scale(GAP), 0));
    private final List<Row> rows = new ArrayList<>();
    private final Row next = new Row(null);
    private final Row blind = new Row(null);
    private final Content content = new Content();
    final JScrollPane scroll = new JScrollPane(content, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
        ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
    /** The result shown now. */
    @Nullable
    private VeSessionResult result;

    /**
     * @param closed runs when the tuner presses OK
     * @param shown  runs with the line whose Show the tuner presses
     */
    VeResultCard(Runnable closed, Consumer<VeSessionResult.Line> shown) {
        super(null);
        setLayout(new Card());
        header.setOpaque(false);
        header.add(title, BorderLayout.WEST);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, UIScale.scale(SMALL), 0));
        actions.setOpaque(false);
        save.setVisible(false);
        save.addActionListener(e -> {
            if (export != null) {
                export.saveAs(this);
            }
        });
        actions.add(save);
        actions.add(ok);
        header.add(actions, BorderLayout.EAST);
        ok.putClientProperty(FlatClientProperties.STYLE_CLASS, "veAction");
        ok.addActionListener(e -> closed.run());
        add(header);
        content.setOpaque(false);
        for (VeSessionResult.Line line : VeSessionResult.Line.values()) {
            JButton show = new JButton("Show");
            show.putClientProperty(FlatClientProperties.STYLE_CLASS, "veAction");
            show.addActionListener(e -> shown.accept(line));
            show.setVisible(false);
            showButtons.put(line, show);
            rows.add(new Row(show));
        }
        rows.add(next);
        rows.add(blind);
        for (Row row : rows) {
            if (row.show != null) {
                content.add(row.show);
            }
            content.add(row.area);
        }
        blind.set(VeSessionResult.BLIND);
        blind.area.setTextStyle(Font.PLAIN, 0.92f);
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
        if (content != null) {
            style();
        }
    }

    /** The checklist's card look; plain colours and margins, so set again when the theme or the scale changes. */
    private void style() {
        TuningStyle.styleCard(this, UIScale.scale(GAP), UIScale.scale(VeCockpit.PAD));
        Font base = UIManager.getFont("Label.font");
        if (base == null) {
            base = new JLabel().getFont();
        }
        title.setFont(base.deriveFont(Font.BOLD, base.getSize2D() * 0.92f));
        title.setForeground(TuningStyle.muted());
        blind.area.setOwnForeground(TuningStyle.muted());
        for (JButton show : showButtons.values()) {
            show.setMargin(new Insets(0, UIScale.scale(6), 0, UIScale.scale(6)));
        }
    }

    void setResult(VeSessionResult result) {
        if (this.result != result) {
            this.result = result;
            // The next step's row stays free once it showed; another result starts without one.
            next.area.setKeepsHeight(true);
        }
        boolean changed = false;
        for (VeSessionResult.Line line : VeSessionResult.Line.values()) {
            String text = line == VeSessionResult.Line.DONE ? result.doneText()
                : line == VeSessionResult.Line.MORE_TIME ? result.restText() : result.lookText();
            changed |= rows.get(line.ordinal()).set(text);
            boolean cells = false;
            for (int t = 0; t < result.tables(); t++) {
                cells |= !result.cells(line, t).isEmpty();
            }
            showButtons.get(line).setEnabled(cells);
        }
        changed |= next.set(result.nextText());
        if (changed) {
            // From the card up: the scroll pane keeps a change inside it to itself.
            revalidate();
            repaint();
        }
    }

    /** Title and visible lines, one per row. */
    String textForUnitTest() {
        StringBuilder text = new StringBuilder(title.getText()).append('\n');
        for (Row row : rows) {
            if (!row.area.text().isEmpty()) {
                text.append(row.area.text()).append('\n');
            }
        }
        return text.toString();
    }

    /** The height the card needs at this width to show everything without scrolling. */
    int heightFor(int width) {
        Insets insets = getInsets();
        return insets.top + header.getPreferredSize().height + UIScale.scale(SMALL)
            + content.heightFor(width - insets.left - insets.right) + insets.bottom;
    }

    /** The least height: the title row with OK, and one text line with its Show button (the rest scrolls). */
    @Override
    public Dimension getMinimumSize() {
        Insets insets = getInsets();
        VeMessageArea line = rows.get(0).area;
        return new Dimension(0, insets.top + header.getPreferredSize().height + UIScale.scale(SMALL)
            + Math.max(rows.get(0).show.getPreferredSize().height, line.getFontMetrics(line.getFont()).getHeight())
            + insets.bottom);
    }

    /** The title row on top, the scrolling texts below it. */
    private final class Card implements LayoutManager {
        @Override
        public void addLayoutComponent(String name, Component comp) {
        }

        @Override
        public void removeLayoutComponent(Component comp) {
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            int width = parent.getWidth() > 0 ? parent.getWidth() : UIScale.scale(700);
            return new Dimension(width, heightFor(width));
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            return getMinimumSize();
        }

        @Override
        public void layoutContainer(Container parent) {
            Insets insets = parent.getInsets();
            int width = Math.max(0, parent.getWidth() - insets.left - insets.right);
            int top = insets.top;
            int titleHeight = header.getPreferredSize().height;
            header.setBounds(insets.left, top, width, titleHeight);
            top += titleHeight + UIScale.scale(SMALL);
            int height = Math.max(0, parent.getHeight() - insets.bottom - top);
            // Whether the texts scroll follows from the room alone, not from the scroll bar shown before.
            content.wrapAt = content.heightFor(width) <= height ? width
                : width - scroll.getVerticalScrollBar().getPreferredSize().width;
            scroll.setBounds(insets.left, top, width, height);
            scroll.doLayout();
        }
    }

    /** The texts one below the other, all starting at the same x, right of the widest Show button. */
    private final class Content extends JPanel implements Scrollable {
        /** The width the card gives the texts. */
        int wrapAt = UIScale.scale(700);

        Content() {
            super(null);
        }

        private int textLeft() {
            return showButtons.get(VeSessionResult.Line.DONE).getPreferredSize().width + UIScale.scale(GAP);
        }

        /** Places the rows at this width, or only measures them; the height they take. */
        private int rows(int width, boolean place) {
            int left = textLeft();
            int textWidth = Math.max(1, width - left);
            int y = 0;
            for (Row row : rows) {
                if (!row.area.isVisible()) {
                    continue;
                }
                // The area counts its lines at the width it has; a shown one keeps its own when only measured.
                Dimension shown = row.area.getSize();
                if (shown.width != textWidth) {
                    row.area.setSize(textWidth, shown.height);
                }
                int text = row.area.getPreferredSize().height;
                if (!place && shown.width != textWidth) {
                    row.area.setSize(shown);
                }
                if (text == 0) {
                    if (place) {
                        row.area.setBounds(left, y, textWidth, 0);
                    }
                    continue;
                }
                y += y > 0 ? UIScale.scale(BETWEEN) : 0;
                int button = row.show == null ? 0 : row.show.getPreferredSize().height;
                int line = row.area.getFontMetrics(row.area.getFont()).getHeight();
                // The button stands beside the first line.
                int down = Math.max(0, (button - line) / 2);
                if (place) {
                    row.area.setBounds(left, y + down, textWidth, text);
                    if (row.show != null) {
                        row.show.setBounds(0, y + Math.max(0, (line - button) / 2), left - UIScale.scale(GAP), button);
                    }
                }
                y += Math.max(button, down + text);
            }
            return y;
        }

        int heightFor(int width) {
            return rows(width, false);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(wrapAt, heightFor(wrapAt));
        }

        @Override
        public void doLayout() {
            rows(getWidth(), true);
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
