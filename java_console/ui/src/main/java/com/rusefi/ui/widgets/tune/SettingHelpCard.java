package com.rusefi.ui.widgets.tune;

import javax.swing.*;
import java.awt.*;
import java.awt.event.AWTEventListener;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.util.ArrayDeque;
import java.util.regex.Pattern;

/**
 * Help card beside a setting row: the setting's name, units and the first sentence of its INI help,
 * with "More" expanding the full text in the card. It opens after the mouse rests on any part of a
 * row that has help, when Tab moves focus into the row, or at once (expanded) on a click on the row's
 * dotted-underlined name or F1 in its field. Help appears where the user is looking: tooltips that only repeat what the row shows, and a
 * help line in the status strip, which users rarely notice, were both dropped in its favour.
 * <p>
 * The mouse must be able to reach the card, often diagonally across the rows below, while moving up
 * and down the rows should follow at once. So a card switches rows immediately unless the mouse is
 * heading for it ({@link #headingTo}, the "menu-aim" triangle); then it switches only if the mouse
 * stops on another row. Hiding waits until the mouse rests off the rows and the card. "More", the
 * name click and F1 pin the card: it then ignores the mouse and closes on its close button, Esc or a
 * click elsewhere. One card at a time. The Tuning toolbar's Help choice ({@link Mode}) can show
 * descriptions instead, or neither; the name click and F1 still open the card.
 * <p>
 * A dialog's, table's or curve's "Help" button (INI topic help) opens the same card, pinned, below
 * the button, so all help in Tuning looks alike.
 */
public final class SettingHelpCard {
    static final String KEY = "rusefi.settingHelp";
    /** The topic help a dialog's Help button opens; not a hover target like {@link #KEY}. */
    static final String TOPIC_KEY = "rusefi.topicHelp";
    static final int SHOW_DELAY_MS = 500;
    private static final int SWITCH_DELAY_MS = 300;
    private static final int TRAIL_LENGTH = 4;
    private static final int AIM_SLACK = 30;
    private static final int HIDE_DELAY_MS = 400;
    private static final int GAP = 8;
    private static final int TEXT_WIDTH = 320;
    private static final int MAX_TEXT_HEIGHT = 320;
    /** An expanded card with help-file content: wider for its diagrams, and taller before it scrolls. */
    static final int EXTRA_WIDTH = 480;
    private static final int MAX_EXTRA_HEIGHT = 560;
    private static final int BLOCK_GAP = 8;
    private static final Pattern IDENTIFIER_ONLY = Pattern.compile("[a-z][A-Za-z0-9_]*(\\s+\\d+)?");
    private static final Pattern LINK_ONLY = Pattern.compile("https?://\\S+");
    private static final int DESCRIPTION_MAX_CHARS = 140;
    static final String MORE_HINT = "(click the name for more)";
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+(?=[A-Z])");

    /** What a card shows; stored on a setting row as its {@link #KEY} client property. */
    static final class Help {
        final String name;
        final String units;
        final String text;
        /** Web help ("Read more"), or null. */
        final String link;
        /** Help from the settings help files, shown instead of {@link #text}; or null. */
        final ExtraHelp.Entry extra;

        Help(String name, String units, String text) {
            this(name, units, text, null);
        }

        Help(String name, String units, String text, String link) {
            this(name, units, text, link, null);
        }

        Help(String name, String units, String text, String link, ExtraHelp.Entry extra) {
            this.name = name;
            this.units = units;
            this.text = text;
            this.link = link;
            this.extra = extra;
        }

        String summary() {
            if (extra != null) {
                ExtraHelp.Block summary = extra.summary();
                return summary == null ? "" : summary.plain;
            }
            return firstSentence(text);
        }

        boolean hasMore() {
            if (extra != null) {
                return extra.hasMore();
            }
            return !summary().equals(text.replace("\\n", "\n").trim());
        }
    }

    /**
     * How Tuning offers setting help (the Tuning toolbar's Help choice). One way at a time: a card
     * on hover would only repeat a description already on screen. In every mode the row's help icon
     * opens the card, the only way to the full text when descriptions are shown.
     */
    public enum Mode {
        /** A card opens when the mouse rests on a setting or Tab reaches it. */
        CARDS,
        /** The first sentence of each setting's help under its name; no cards on hover. */
        DESCRIPTIONS,
        /** Neither. */
        OFF
    }

    private static Tracker tracker;
    private static Mode mode = Mode.CARDS;
    private static final Icon HELP_ICON = loadHelpIcon();

    private SettingHelpCard() {
    }

    /** Rows read the mode when built, so open dialogs are rebuilt after descriptions turn on or off. */
    public static void setMode(Mode newMode) {
        mode = newMode;
        if (mode != Mode.CARDS && tracker != null) {
            tracker.hideUnpinned();
        }
    }

    public static Mode getMode() {
        return mode;
    }

    static boolean isAutoShow() {
        return mode == Mode.CARDS;
    }

    static boolean isShowDescriptions() {
        return mode == Mode.DESCRIPTIONS;
    }

    /** Gives a setting row a help card; rows without help text get none. */
    static void attach(JComponent row, String name, String units, String helpText) {
        attach(row, name, units, helpText, null);
    }

    /** @param extra help-file help for the setting, shown instead of {@code helpText}; or null */
    static void attach(JComponent row, String name, String units, String helpText, ExtraHelp.Entry extra) {
        helpText = usefulHelp(helpText);
        if (helpText == null && extra == null) {
            return;
        }
        String plainName = name == null ? "" : name.replaceAll("<[^>]*>", "").trim();
        String plainUnits = units == null ? "" : units.trim();
        Help help;
        if (extra != null) {
            help = new Help(plainName, plainUnits, "", null, extra);
        } else if (isLinkOnly(helpText)) {
            // help that is only a link: the card offers "Read more online" instead of the bare address
            help = new Help(plainName, plainUnits, "", helpText);
        } else {
            help = new Help(plainName, plainUnits, helpText);
        }
        row.putClientProperty(KEY, help);
        tracker();
    }

    /**
     * INI help worth showing, or null: blank text and text that is only an internal field name, such
     * as "triggerInputPins 1" or "vvtMode 2", count as no help (no icon, card or description).
     */
    static String usefulHelp(String helpText) {
        if (helpText == null) {
            return null;
        }
        String text = helpText.trim();
        return text.isEmpty() || IDENTIFIER_ONLY.matcher(text).matches() ? null : text;
    }

    static boolean isLinkOnly(String helpText) {
        return LINK_ONLY.matcher(helpText.trim()).matches();
    }

    /** What a description line shows: the first sentence, cut to about two lines; none for a bare link. */
    static String description(String helpText) {
        String text = usefulHelp(helpText);
        if (text == null || isLinkOnly(text)) {
            return null;
        }
        String first = firstSentence(text);
        if (first.length() <= DESCRIPTION_MAX_CHARS) {
            return first;
        }
        int cut = first.lastIndexOf(' ', DESCRIPTION_MAX_CHARS);
        return first.substring(0, cut > 0 ? cut : DESCRIPTION_MAX_CHARS).trim() + "…";
    }

    /**
     * The description line with {@link #MORE_HINT} after it when it leaves part of the help out, so
     * users know clicking the name shows more; null for none.
     */
    static String descriptionWithHint(String helpText) {
        String description = description(helpText);
        if (description == null) {
            return null;
        }
        String full = usefulHelp(helpText).replace("\\n", "\n").trim();
        return description.equals(full) ? description : description + " " + MORE_HINT;
    }

    /** Like {@link #descriptionWithHint(String)}, from help-file help when the setting has some. */
    static String descriptionWithHint(String helpText, ExtraHelp.Entry extra) {
        if (extra == null) {
            return descriptionWithHint(helpText);
        }
        ExtraHelp.Block summary = extra.summary();
        String description = summary == null ? null : description(summary.plain);
        if (description == null) {
            return null;
        }
        return description.equals(summary.plain.trim()) && !extra.hasMore() ? description : description + " " + MORE_HINT;
    }

    /** The card tracker, started with the first help; none without a screen. */
    private static Tracker tracker() {
        if (tracker == null && !GraphicsEnvironment.isHeadless()) {
            tracker = new Tracker();
        }
        return tracker;
    }

    /** Opens a topic help card below its Help button, pinned. */
    static void showTopic(JComponent button, Help help) {
        Tracker t = tracker();
        if (t != null) {
            t.show(button, help, true, true, true);
        }
    }

    /** Closes the open card, e.g. when the dialog changes. */
    static void hideCard() {
        if (tracker != null) {
            tracker.hide();
        }
    }

    /** Opens the card of the row holding {@code component}, already expanded (the row's help icon). */
    static void showExpanded(Component component) {
        JComponent row = findRow(component);
        if (row != null && tracker() != null) {
            tracker.show(row, (Help) row.getClientProperty(KEY), true, true, false);
        }
    }

    /** The nearest ancestor row with help, or null. */
    static JComponent findRow(Component component) {
        for (Component c = component; c != null && !(c instanceof Window); c = c.getParent()) {
            if (c instanceof JComponent && ((JComponent) c).getClientProperty(KEY) instanceof Help) {
                return (JComponent) c;
            }
        }
        return null;
    }

    /** The first line or sentence of INI help text, whose line breaks are written as "\n". */
    static String firstSentence(String text) {
        String first = text.replace("\\n", "\n").trim().split("\n", 2)[0];
        return SENTENCE_END.split(first, 2)[0].trim();
    }

    /**
     * Where the card goes: right of the row's controls when it fits in {@code bounds}, else below the
     * row, right-aligned with them; always kept inside {@code bounds}.
     */
    static Point place(Rectangle controls, Dimension card, Rectangle bounds) {
        return place(controls, card, bounds, true);
    }

    /** @param besideFirst false: start at {@code controls}' top left (the topic card under its button) */
    static Point place(Rectangle controls, Dimension card, Rectangle bounds, boolean besideFirst) {
        int x;
        int y;
        if (!besideFirst) {
            x = controls.x;
            y = controls.y;
        } else if (controls.x + controls.width + GAP + card.width <= bounds.x + bounds.width) {
            x = controls.x + controls.width + GAP;
            y = controls.y;
        } else {
            x = controls.x + controls.width - card.width;
            y = controls.y + controls.height + GAP / 2;
        }
        x = Math.max(bounds.x, Math.min(x, bounds.x + bounds.width - card.width));
        y = Math.max(bounds.y, Math.min(y, bounds.y + bounds.height - card.height));
        return new Point(x, y);
    }

    /**
     * Whether a mouse moving from {@code from} to {@code to} is heading for the card: {@code to} lies in
     * the triangle between {@code from} and the card's near edge (its left edge when the card is to the
     * right, else its top edge). Moving up or down a dialog's rows is not, so the card follows at once.
     */
    static boolean headingTo(Point from, Point to, Rectangle card) {
        if (from == null || from.equals(to)) {
            return false;
        }
        Point a;
        Point b;
        // the edge is stretched by AIM_SLACK at both ends: hand movements curve a little
        if (card.x >= from.x) {
            a = new Point(card.x, card.y - AIM_SLACK);
            b = new Point(card.x, card.y + card.height + AIM_SLACK);
        } else if (card.y >= from.y) {
            a = new Point(card.x - AIM_SLACK, card.y);
            b = new Point(card.x + card.width + AIM_SLACK, card.y);
        } else {
            return false;
        }
        long d1 = cross(from, a, to);
        long d2 = cross(a, b, to);
        long d3 = cross(b, from, to);
        boolean negative = d1 < 0 || d2 < 0 || d3 < 0;
        boolean positive = d1 > 0 || d2 > 0 || d3 > 0;
        return !(negative && positive);
    }

    private static long cross(Point p, Point q, Point r) {
        return (long) (q.x - p.x) * (r.y - p.y) - (long) (q.y - p.y) * (r.x - p.x);
    }

    static JComponent createCard(Help help, boolean expanded, Runnable onToggle) {
        return createCard(help, expanded, onToggle, null);
    }

    /**
     * The card: a neutral surface with a thin accent bar on the left, the help icon and name, the
     * text, then "More" and "Read more" links. Colours from the theme files [tag:console_theme].
     *
     * @param onClose shows a close button when not null (a pinned card)
     */
    static JComponent createCard(Help help, boolean expanded, Runnable onToggle, Runnable onClose) {
        JPanel card = new JPanel(new BorderLayout(0, 6));
        card.setName("settingHelpCard");
        card.setBackground(CalibrationFieldFactory.helpBackground());
        card.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(TuningStyle.color("Console.Tuning.help.outline", Color.LIGHT_GRAY)),
            BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 3, 0, 0,
                    TuningStyle.color("Console.Tuning.help.borderColor", Color.BLUE)),
                BorderFactory.createEmptyBorder(10, 12, 10, 10))));

        JLabel title = new JLabel(help.name, HELP_ICON, SwingConstants.LEADING);
        title.setIconTextGap(6);
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() + 1));
        JPanel north = new JPanel(new BorderLayout(8, 0));
        north.setOpaque(false);
        north.add(title, BorderLayout.CENTER);
        JPanel titleEnd = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        titleEnd.setOpaque(false);
        if (!help.units.isEmpty()) {
            JLabel units = new JLabel(help.units);
            units.setName("settingHelpUnits");
            units.setForeground(TuningStyle.color("Console.Tuning.mutedForeground", Color.GRAY));
            titleEnd.add(units);
        }
        if (onClose != null) {
            JButton close = linkButton("\u00D7", "settingHelpClose", onClose);
            close.setForeground(TuningStyle.color("Console.Tuning.mutedForeground", Color.GRAY));
            close.setFont(close.getFont().deriveFont(close.getFont().getSize2D() + 4));
            close.getAccessibleContext().setAccessibleName("Close help");
            titleEnd.add(close);
        }
        north.add(titleEnd, BorderLayout.EAST);
        card.add(north, BorderLayout.NORTH);

        String shown = expanded ? help.text : help.summary();
        if (help.extra != null) {
            card.add(extraContent(help.extra, expanded, text -> styleText(text, title.getFont())), BorderLayout.CENTER);
        } else if (!shown.isEmpty()) {
            JEditorPane text = new JEditorPane("text/html", CalibrationFieldFactory.formatHelpHtml(shown));
            styleText(text, title.getFont());
            Dimension size = fitWidth(text, TEXT_WIDTH);
            if (size.height > MAX_TEXT_HEIGHT) {
                JScrollPane scroll = new JScrollPane(text);
                scroll.setBorder(BorderFactory.createEmptyBorder());
                scroll.setOpaque(false);
                scroll.getViewport().setOpaque(false);
                scroll.setPreferredSize(new Dimension(
                    TEXT_WIDTH + scroll.getVerticalScrollBar().getPreferredSize().width, MAX_TEXT_HEIGHT));
                card.add(scroll, BorderLayout.CENTER);
            } else {
                card.add(text, BorderLayout.CENTER);
            }
        } else {
            // a link-only card keeps its width
            card.add(Box.createHorizontalStrut(TEXT_WIDTH), BorderLayout.CENTER);
        }

        JPanel links = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        links.setOpaque(false);
        if (help.hasMore()) {
            links.add(linkButton(expanded ? "Show less \u25B4" : "More \u25B8", "settingHelpMore", onToggle));
        }
        if (help.link != null && !help.link.trim().isEmpty()) {
            if (links.getComponentCount() > 0) {
                links.add(Box.createHorizontalStrut(16));
            }
            links.add(linkButton("Read more online \u2197", "settingHelpLink", () -> CalibrationFieldFactory.openUrl(help.link)));
        }
        if (links.getComponentCount() > 0) {
            card.add(links, BorderLayout.SOUTH);
        }
        return card;
    }

    /** The card's text style: plain, a point smaller than the title, links open in the browser. */
    private static JEditorPane styleText(JEditorPane text, Font titleFont) {
        text.setName("settingHelpText");
        text.setEditable(false);
        text.setFocusable(false);
        text.setOpaque(false);
        text.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
        text.setFont(titleFont.deriveFont(Font.PLAIN, titleFont.getSize2D() - 1));
        text.setForeground(UIManager.getColor("Label.foreground"));
        text.setBorder(BorderFactory.createEmptyBorder());
        text.addHyperlinkListener(CalibrationFieldFactory::openHelpLink);
        if (text.getDocument() instanceof javax.swing.text.html.HTMLDocument) {
            // Swing draws <code> in a small Courier; use the console's monospaced font at text size
            Font mono = com.rusefi.ui.widgets.ConsoleFonts.mono(Font.PLAIN, text.getFont().getSize());
            ((javax.swing.text.html.HTMLDocument) text.getDocument()).getStyleSheet().addRule(
                "code { font-family: '" + mono.getFamily() + "'; font-size: " + mono.getSize() + "pt; }");
        }
        return text;
    }

    /** Wraps {@code text} at {@code width} and fixes its preferred size there; returns that size. */
    private static Dimension fitWidth(JEditorPane text, int width) {
        text.setSize(new Dimension(width, Short.MAX_VALUE));
        Dimension size = text.getPreferredSize();
        text.setPreferredSize(new Dimension(width, size.height));
        text.setMaximumSize(new Dimension(width, size.height));
        text.setAlignmentX(Component.LEFT_ALIGNMENT);
        return new Dimension(width, size.height);
    }

    /**
     * Help-file help: the summary, or when expanded every paragraph, list and diagram in order, at
     * {@link #EXTRA_WIDTH}; scrolls past {@link #MAX_EXTRA_HEIGHT}.
     */
    static JComponent extraContent(ExtraHelp.Entry entry, boolean expanded,
                                   java.util.function.UnaryOperator<JEditorPane> style) {
        int width = expanded ? EXTRA_WIDTH : TEXT_WIDTH;
        JPanel blocks = new ScrollablePanel();
        blocks.setName("settingHelpBlocks");
        blocks.setLayout(new BoxLayout(blocks, BoxLayout.Y_AXIS));
        blocks.setOpaque(false);
        ExtraHelp.Block summary = entry.summary();
        boolean dark = com.rusefi.ui.basic.UiHelper.isDarkTheme();
        for (ExtraHelp.Block block : entry.blocks) {
            if (!expanded && block != summary) {
                continue;
            }
            if (blocks.getComponentCount() > 0) {
                blocks.add(Box.createVerticalStrut(BLOCK_GAP));
            }
            if (block.image != null) {
                blocks.add(HelpSvg.view(block.imageFor(dark), block.alt, width));
            } else {
                JEditorPane text = style.apply(new JEditorPane("text/html", "<html><div>" + block.html + "</div></html>"));
                fitWidth(text, width);
                blocks.add(text);
            }
        }
        if (blocks.getComponentCount() == 0) {
            blocks.add(Box.createHorizontalStrut(width));
        }
        Dimension size = blocks.getPreferredSize();
        if (size.height <= MAX_EXTRA_HEIGHT) {
            return blocks;
        }
        JScrollPane scroll = new JScrollPane(blocks, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        scroll.setPreferredSize(new Dimension(width + scroll.getVerticalScrollBar().getPreferredSize().width, MAX_EXTRA_HEIGHT));
        return scroll;
    }

    /** Help blocks keep their width in a scroll pane, so text wraps instead of scrolling sideways. */
    private static final class ScrollablePanel extends JPanel implements Scrollable {
        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return Math.max(16, visible.height - 32);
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

    static JButton linkButton(String text, String name, Runnable action) {
        JButton button = new JButton(text);
        button.setName(name);
        button.setFocusable(false);
        button.setBorderPainted(false);
        button.setContentAreaFilled(false);
        button.setBorder(BorderFactory.createEmptyBorder());
        button.setForeground(TuningStyle.color("Console.Link.foreground", Color.BLUE));
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.addActionListener(e -> action.run());
        return button;
    }

    private static Icon loadHelpIcon() {
        ImageIcon source = com.rusefi.ui.widgets.TuningIcons.load("help");
        return source == null ? null
            : new ImageIcon(source.getImage().getScaledInstance(16, 16, Image.SCALE_SMOOTH));
    }

    /** Follows the mouse, keyboard focus and Esc for all setting rows; one card at a time. */
    private static final class Tracker implements AWTEventListener {
        private final Timer showTimer = new Timer(SHOW_DELAY_MS, e -> showPending());
        private final Timer switchTimer = new Timer(SWITCH_DELAY_MS, e -> showPending());
        private final Timer hideTimer = new Timer(HIDE_DELAY_MS, e -> hide());
        // closes the card once its row scrolls, moves or disappears
        private final Timer watch = new Timer(200, e -> checkRow());
        private JComponent pendingRow;
        private JComponent row;
        private Point rowLocation;
        private Popup popup;
        private JComponent card;
        private boolean expanded;
        private boolean pinned;
        private boolean lastInputWasKey;
        // recent mouse positions on screen; the oldest is where a movement toward the card starts
        private final ArrayDeque<Point> trail = new ArrayDeque<>();

        Tracker() {
            showTimer.setRepeats(false);
            switchTimer.setRepeats(false);
            hideTimer.setRepeats(false);
            Toolkit.getDefaultToolkit().addAWTEventListener(this,
                AWTEvent.MOUSE_EVENT_MASK | AWTEvent.MOUSE_MOTION_EVENT_MASK
                    | AWTEvent.MOUSE_WHEEL_EVENT_MASK | AWTEvent.KEY_EVENT_MASK);
            KeyboardFocusManager.getCurrentKeyboardFocusManager()
                .addPropertyChangeListener("permanentFocusOwner", e -> onFocus((Component) e.getNewValue()));
        }

        @Override
        public void eventDispatched(AWTEvent event) {
            if (event instanceof KeyEvent) {
                KeyEvent key = (KeyEvent) event;
                if (key.getID() == KeyEvent.KEY_PRESSED) {
                    lastInputWasKey = true;
                    if (key.getKeyCode() == KeyEvent.VK_ESCAPE) {
                        hide();
                    }
                }
                return;
            }
            MouseEvent mouse = (MouseEvent) event;
            int id = mouse.getID();
            Component under = componentUnder(mouse);
            boolean inCard = card != null && under != null && SwingUtilities.isDescendingFrom(under, card);
            if (id == MouseEvent.MOUSE_PRESSED) {
                lastInputWasKey = false;
                // a click elsewhere closes a pinned card; a help icon click then opens its own
                if (pinned && !inCard) {
                    hide();
                }
                return;
            }
            if (id == MouseEvent.MOUSE_WHEEL) {
                if (!inCard) {
                    hide();
                }
                return;
            }
            if (id != MouseEvent.MOUSE_MOVED && id != MouseEvent.MOUSE_ENTERED && id != MouseEvent.MOUSE_EXITED) {
                return;
            }
            Point from = trail.size() < TRAIL_LENGTH ? trail.peekFirst() : trail.pollFirst();
            trail.addLast(mouse.getLocationOnScreen());
            if (inCard) {
                stopMouseTimers();
                return;
            }
            if (!isAutoShow()) {
                return;
            }
            JComponent hovered = findRow(under);
            if (row != null) {
                if (pinned) {
                    return;
                }
                if (hovered == row) {
                    stopMouseTimers();
                } else if (hovered != null) {
                    hideTimer.stop();
                    if (card.isShowing() && headingTo(from, mouse.getLocationOnScreen(),
                        new Rectangle(card.getLocationOnScreen(), card.getSize()))) {
                        // on the way to the card: switch only if the mouse stops on this row
                        pendingRow = hovered;
                        switchTimer.restart();
                    } else {
                        show(hovered, (Help) hovered.getClientProperty(KEY), false, false, false);
                    }
                } else {
                    switchTimer.stop();
                    pendingRow = null;
                    hideTimer.restart();
                }
            } else if (hovered == null) {
                showTimer.stop();
                pendingRow = null;
            } else if (hovered != pendingRow || !showTimer.isRunning()) {
                pendingRow = hovered;
                showTimer.restart();
            }
        }

        private void stopMouseTimers() {
            showTimer.stop();
            switchTimer.stop();
            hideTimer.stop();
            pendingRow = null;
        }

        private static Component componentUnder(MouseEvent mouse) {
            Component source = mouse.getComponent();
            Window window = source instanceof Window ? (Window) source : SwingUtilities.getWindowAncestor(source);
            if (window == null) {
                return null;
            }
            Point p = SwingUtilities.convertPoint(source, mouse.getPoint(), window);
            // leaving the window reports a point outside it
            return window.contains(p) ? SwingUtilities.getDeepestComponentAt(window, p.x, p.y) : null;
        }

        private void onFocus(Component owner) {
            JComponent focused = findRow(owner);
            if (isAutoShow() && focused != null && lastInputWasKey && focused != row) {
                show(focused, (Help) focused.getClientProperty(KEY), false, false, false);
            }
        }

        private void showPending() {
            if (pendingRow != null && pendingRow.isShowing()) {
                show(pendingRow, (Help) pendingRow.getClientProperty(KEY), false, false, false);
            }
        }

        /** @param below under {@code target} (a Help button) instead of right of a row's controls */
        void show(JComponent target, Help help, boolean expand, boolean pin, boolean below) {
            if (help == null || !target.isShowing()) {
                return;
            }
            closePopup();
            row = target;
            expanded = expand;
            pinned = pin;
            stopMouseTimers();
            // asking for more pins the card, so it stays while the text is read
            card = createCard(help, expanded, () -> show(target, help, !expanded, true, below),
                pinned ? this::hide : null);
            Window window = SwingUtilities.getWindowAncestor(target);
            Rectangle bounds = window == null ? target.getGraphicsConfiguration().getBounds() : window.getBounds();
            Point at;
            if (below) {
                Point origin = target.getLocationOnScreen();
                at = place(new Rectangle(origin.x, origin.y + target.getHeight() + GAP / 2, 0, 0),
                    card.getPreferredSize(), bounds, false);
            } else {
                at = place(controlsOnScreen(target), card.getPreferredSize(), bounds);
            }
            popup = PopupFactory.getSharedInstance().getPopup(target, card, at.x, at.y);
            popup.show();
            rowLocation = target.getLocationOnScreen();
            watch.start();
        }

        /** The row's controls on screen: from its left edge to the right edge of its last visible child. */
        private static Rectangle controlsOnScreen(JComponent target) {
            int right = 0;
            for (Component child : target.getComponents()) {
                if (child.isVisible() && child.getWidth() > 0) {
                    right = Math.max(right, child.getX() + child.getWidth());
                }
            }
            Point origin = target.getLocationOnScreen();
            return new Rectangle(origin.x, origin.y, right > 0 ? right : target.getWidth(), target.getHeight());
        }

        private void checkRow() {
            if (row == null || !row.isShowing() || !row.getLocationOnScreen().equals(rowLocation)) {
                hide();
            }
        }

        void hideUnpinned() {
            if (!pinned) {
                hide();
            }
        }

        void hide() {
            closePopup();
            row = null;
            expanded = false;
            pinned = false;
            stopMouseTimers();
            watch.stop();
        }

        private void closePopup() {
            if (popup != null) {
                popup.hide();
                popup = null;
                card = null;
            }
        }
    }
}
