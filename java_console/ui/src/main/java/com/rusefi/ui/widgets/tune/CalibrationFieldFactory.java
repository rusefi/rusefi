package com.rusefi.ui.widgets.tune;

import com.rusefi.ui.PinoutLookup;
import com.rusefi.ui.widgets.ConnectorIcon;
import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageGetterSetter;
import com.opensr5.ini.field.EnumIniField;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.ScalarIniField;
import com.opensr5.ini.field.StringIniField;
import com.opensr5.ini.DialogModel;
import com.opensr5.ini.ContextHelpModel;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.TsStringFunction;

import javax.swing.*;
import javax.swing.text.AbstractDocument;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.DocumentFilter;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.HyperlinkEvent;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Factory for creating individual UI widgets used in calibration dialogs.
 * Handles field rows (label and input), label-only rows, and command button rows.
 *
 * @see CalibrationDialogWidget
 */
public class CalibrationFieldFactory {
    static final int MAX_FIELD_EDITOR_WIDTH = 360;
    static final int MAX_LABEL_WIDTH = 360;
    /**
     * Room added to the measured width of the label column. Labels are measured before they are
     * shown; on screen (display scaling, text antialiasing) the text can be a pixel or two wider,
     * and a label even 1 px short is cut to "..." several letters early.
     */
    static final int LABEL_TEXT_SLACK = 6;
    private static final Pattern URL_PATTERN = Pattern.compile("https?://[^\\s<>\"']+");

    private static class CalibrationTextField extends JTextField {
        private int fieldEditorWidth;
        /** [tag:setting_entry_accept] What the field showed when its value last matched the tune. */
        private String acceptedText;

        private final SettingValueFormat format;

        CalibrationTextField(String stored, int columns, SettingValueFormat format) {
            super(format.display(stored), columns);
            this.format = format;
            acceptedText = getText();
        }

        String valueToStore() {
            return format.parse(getText());
        }

        /** Shows a value the tune already holds; nothing is written. */
        void showStored(String text) {
            acceptedText = format.display(text);
            setText(acceptedText);
        }

        boolean isTyping() {
            return !getText().equals(acceptedText);
        }

        void restoreAccepted() {
            setText(acceptedText);
        }

        void setFieldEditorWidth(int fieldEditorWidth) {
            this.fieldEditorWidth = fieldEditorWidth;
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension size = super.getPreferredSize();
            if (fieldEditorWidth > 0) {
                size.width = fieldEditorWidth;
            }
            return size;
        }
    }

    // we need to maintain this in sync with the ones used on tunerstudio.template
    private static final String[][] CheckboxPairs = {
        {"yes", "no"},
        {"enabled", "disabled"}
    };
    private static final String BLUE_PREFIX = "#";
    public static final String RED_PREFIX = "!";

    public static JPanel createFieldRow(DialogModel.Field field, IniField iniField, ConfigurationImage ci, ConfigurationImage workingImage) {
        return createFieldRow(field, iniField, ci, workingImage, null, null);
    }

    public static JPanel createFieldRow(DialogModel.Field field, IniField iniField, ConfigurationImage ci, ConfigurationImage workingImage, Runnable onChange) {
        return createFieldRow(field, iniField, ci, workingImage, onChange, null);
    }

    public static JPanel createFieldRow(DialogModel.Field field, IniField iniField, ConfigurationImage ci, ConfigurationImage workingImage, Runnable onChange, PinoutLink onShowInPinout) {
        return createFieldRow(field, iniField, ci, workingImage, onChange, onShowInPinout, 0);
    }

    static JPanel createFieldRow(DialogModel.Field field, IniField iniField, ConfigurationImage ci,
                                 ConfigurationImage workingImage, Runnable onChange,
                                 PinoutLink onShowInPinout, int labelWidth) {
        return createFieldRow(field, iniField, ci, workingImage, onChange, onShowInPinout, labelWidth, 0);
    }

    static JPanel createFieldRow(DialogModel.Field field, IniField iniField, ConfigurationImage ci,
                                 ConfigurationImage workingImage, Runnable onChange,
                                 PinoutLink onShowInPinout, int labelWidth, int fieldEditorWidth) {
        return createFieldRow(field, iniField, ci, workingImage, onChange, onShowInPinout,
            labelWidth, fieldEditorWidth, null, null);
    }

    static JPanel createFieldRow(DialogModel.Field field, IniField iniField, ConfigurationImage ci,
                                 ConfigurationImage workingImage, Runnable onChange,
                                 PinoutLink onShowInPinout, int labelWidth, int fieldEditorWidth,
                                 String helpText, IniFileModel ini) {
        JPanel row = createRowPanel();
        row.setLayout(new SettingRowLayout(row));
        // a row with help shows its help card; tooltips that only repeat the row would compete with it
        helpText = SettingHelpCard.usefulHelp(helpText);
        ExtraHelp.Entry extraHelp = ExtraHelp.forKey(field.getKey());
        boolean hasHelp = helpText != null || extraHelp != null;
        row.add(Box.createHorizontalStrut(ROW_INDENT));

        String labelText = field.getUiName();
        JLabel label = hasHelp ? new HelpNameLabel(labelText) : new JLabel(labelText);
        applyStyle(label);
        if (labelWidth > 0) {
            if (labelText != null && label.getPreferredSize().width > labelWidth && !labelText.startsWith("<html>")) {
                label.setText("<html><div style='width: " + (labelWidth - 4) + "px'>" +
                    escapeHtml(labelText) + "</div></html>");
                if (!hasHelp) {
                    label.setToolTipText(labelText);
                }
            }
            Dimension size = label.getPreferredSize();
            size.width = labelWidth;
            size.height = Math.min(size.height, label.getFontMetrics(label.getFont()).getHeight() * 2);
            label.setMinimumSize(size);
            label.setPreferredSize(size);
            label.setMaximumSize(size);
        }
        row.add(label);
        SettingRowLayout.markWrapAfter(label);
        row.add(Box.createHorizontalStrut(16));

        Supplier<String> value;
        // [tag:unburned_marks] shows a stored value (as getStringValue gives it) in the editor
        Consumer<String> showStoredValue;
        if (iniField instanceof EnumIniField) {
            EnumIniField enumField = (EnumIniField) iniField;
            String currentValue = ci == null ? "" : ConfigurationImageGetterSetter.getStringValue(iniField, ci);

            if (isCheckboxEnum(enumField)) {
                JCheckBox checkBox = createCheckBox(enumField, iniField, currentValue, workingImage, onChange);
                row.add(checkBox);
                value = () -> checkBox.isSelected() ? "enabled" : "disabled";
                showStoredValue = stored -> checkBox.setSelected(isCheckboxOn(stored));
            } else {
                JComboBox<Object> comboBox = createComboBox(
                    enumField, iniField, currentValue, workingImage, onChange, fieldEditorWidth, !hasHelp);
                row.add(comboBox);
                value = () -> String.valueOf(comboBox.getSelectedItem());
                showStoredValue = stored -> comboBox.setSelectedItem(stored.replace("\"", ""));
                JButton pinoutButton = createPinoutButton(comboBox, field.getKey(), enumField, onShowInPinout);
                if (pinoutButton != null) {
                    row.add(Box.createHorizontalStrut(4));
                    row.add(pinoutButton);
                }
            }
        } else {
            IniField editorField = displayField(iniField, ini, ci);
            String currentValue = ci == null ? "" : ConfigurationImageGetterSetter.getStringValue(editorField, ci);
            CalibrationTextField textField = createTextField(
                editorField, currentValue, workingImage, onChange, fieldEditorWidth, SettingValueFormat.forField(field, iniField));
            row.add(textField);
            value = textField::getText;
            showStoredValue = textField::showStored;
        }
        JPanel unburnedSlot = UnburnedRowMark.createSlot();
        row.add(unburnedSlot);
        installCopyListener(label, labelText, value, !hasHelp);
        fixRowHeight(row);
        String description = SettingHelpCard.isShowDescriptions()
            ? SettingHelpCard.descriptionWithHint(helpText, extraHelp) : null;
        if (description != null) {
            row = withDescription(row, description);
        }
        row.putClientProperty(UnburnedRowMark.SLOT, unburnedSlot);
        row.putClientProperty(UnburnedRowMark.EDITOR, showStoredValue);
        if (hasHelp) {
            String units = iniField.getUnits();
            if (TsStringFunction.containsStringFunction(units)) {
                units = ini == null ? null : TsStringFunction.resolve(units, ini, workingImage, null);
            }
            SettingHelpCard.attach(row, labelText, units, helpText, extraHelp);
            installHelpOpeners(row, label);
        }
        return row;
    }

    /** Resolve the editor's scale without changing the base field used by tune I/O. */
    static IniField displayField(IniField field, IniFileModel ini, ConfigurationImage config) {
        if (!(field instanceof ScalarIniField) || ini == null || config == null) {
            return field;
        }
        ScalarIniField scalar = (ScalarIniField) field;
        String digits = scalar.getDigits();
        boolean scaled = scalar.getScaleExpression() != null || scalar.getTranslateExpression() != null;
        if (!scaled && (digits == null || !digits.trim().startsWith("{"))) {
            return field;
        }
        double scale = TuningBins.resolve(scalar.getScaleExpression(), ini, config, scalar.getMultiplier());
        if (scale == 0) {
            return field;
        }
        double offset = scalar.getSerializationOffset();
        if (scaled) {
            // TS translates before scaling; the image getter/setter adds the offset afterwards.
            offset = TuningBins.resolve(scalar.getTranslateExpression(), ini, config, offset) * scale;
        }
        ScalarIniField editor = new ScalarIniField(field.getName(), field.getOffset(), field.getUnits(),
            scalar.getType(), scale, Integer.toString(TuningBins.digits(digits, ini, config)), offset);
        editor.setPageIndex(field.getPageIndex());
        return editor;
    }

    /**
     * Opens the setting's help card, expanded and pinned, on a click on its underlined name or F1 in
     * its field, in every Help mode; this replaced the ? icon in front of the name.
     */
    private static void installHelpOpeners(JPanel row, JLabel name) {
        name.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        name.getAccessibleContext().setAccessibleDescription("Click for help; F1 in the field");
        name.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 1) {
                    SettingHelpCard.showExpanded(name);
                }
            }
        });
        row.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
            .put(KeyStroke.getKeyStroke("F1"), SETTING_HELP_ACTION);
        row.getActionMap().put(SETTING_HELP_ACTION, new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                SettingHelpCard.showExpanded(name);
            }
        });
    }

    static final String SETTING_HELP_ACTION = "settingHelp";

    /**
     * A setting name that has help: a dotted underline under the text says the name opens help. A
     * name wrapped onto two lines (HTML) is not underlined but opens help all the same.
     */
    static final class HelpNameLabel extends JLabel {
        HelpNameLabel(String text) {
            super(text);
            setName("settingHelpName");
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            String text = getText();
            if (text == null || text.isEmpty() || text.startsWith("<html>")) {
                return;
            }
            FontMetrics fm = g.getFontMetrics(getFont());
            Insets insets = getInsets();
            int textHeight = fm.getAscent() + fm.getDescent();
            int baseline = insets.top + (getHeight() - insets.top - insets.bottom - textHeight) / 2 + fm.getAscent();
            int width = Math.min(fm.stringWidth(text), getWidth() - insets.left - insets.right);
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setColor(TuningStyle.color("Console.Tuning.mutedForeground", Color.GRAY));
                g2.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 1f,
                    new float[]{1.5f, 2f}, 0f));
                int y = baseline + 3;
                g2.drawLine(insets.left, y, insets.left + width, y);
            } finally {
                g2.dispose();
            }
        }
    }

    /**
     * The row with its description on a second line, under the name ("Descriptions" on the Tuning
     * toolbar). The text wraps within the width of the setting line above it, so descriptions never
     * make a dialog wider. It stays one panel, so a hidden or disabled setting hides or greys its
     * description too.
     */
    private static JPanel withDescription(JPanel line, String text) {
        int indent = 10;
        int width = Math.max(120, line.getPreferredSize().width - indent);
        JTextArea description = new JTextArea(text);
        description.setName("settingDescription");
        description.setLineWrap(true);
        description.setWrapStyleWord(true);
        description.setEditable(false);
        description.setFocusable(false);
        description.setHighlighter(null);
        description.setOpaque(false);
        description.setFont(UIManager.getFont("Label.font"));
        Color muted = TuningStyle.color("Console.Tuning.mutedForeground", Color.GRAY);
        description.setForeground(muted);
        description.setDisabledTextColor(UIManager.getColor("Label.disabledForeground"));
        description.setBorder(BorderFactory.createEmptyBorder(0, indent, 4, 0));
        // measure the wrapped height at the line's width
        description.setSize(new Dimension(width + indent, Short.MAX_VALUE));
        Dimension size = new Dimension(width + indent, description.getPreferredSize().height);
        description.setPreferredSize(size);
        description.setMaximumSize(size);
        description.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel row = new JPanel();
        row.setLayout(new BoxLayout(row, BoxLayout.Y_AXIS));
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        line.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.add(line);
        row.add(description);
        fixRowHeight(row);
        return row;
    }


    static final String ABOUT_PAGE = "About this page";
    static final String ABOUT_SECTION = "About this section";

    static JButton createTopicHelpButton(IniFileModel ini, String reference) {
        return createTopicHelpButton(ini, reference, ABOUT_PAGE);
    }

    static JButton createTopicHelpButton(IniFileModel ini, String reference, String text) {
        return createTopicHelpButton(ini, reference, text, null, null);
    }

    /**
     * INI topic help as a link-style button, "About this page" at the right of the page's header row
     * ("About this section" for a panel inside it), opening the topic card pinned below it.
     * Help-file help for {@code helpKey} (the dialog, table or curve name) is shown instead of the
     * INI topic help, and gives a page or panel without INI topic help the link too.
     *
     * @param title the card's title when the INI has no topic help title
     */
    static JButton createTopicHelpButton(IniFileModel ini, String reference, String text, String helpKey, String title) {
        ExtraHelp.Entry extra = ExtraHelp.forKey(helpKey);
        reference = reference == null ? "" : reference.trim();
        if (reference.isEmpty() && extra == null) {
            return null;
        }
        ContextHelpModel help = reference.isEmpty() ? null : ini.getContextHelp(reference);
        SettingHelpCard.Help card;
        if (extra != null) {
            String cardTitle = help != null ? help.getTitle()
                : title == null || title.trim().isEmpty() ? "Help" : title.trim();
            card = new SettingHelpCard.Help(cardTitle, "", "", help == null ? null : help.getWebHelp(), extra);
        } else if (help != null) {
            card = new SettingHelpCard.Help(help.getTitle(), "", topicText(help.getTextLines()), help.getWebHelp());
        } else if (reference.startsWith("https://") || reference.startsWith("http://")) {
            card = new SettingHelpCard.Help("Help", "", "", reference);
        } else {
            return null;
        }
        Color link = TuningStyle.color("Console.Link.foreground", Color.BLUE);
        JButton button = new JButton(text, new BookIcon(link));
        button.setName("topicHelpButton");
        button.setForeground(link);
        button.setBorderPainted(false);
        button.setContentAreaFilled(false);
        button.setFocusPainted(true);
        button.setMargin(new Insets(2, 2, 2, 2));
        button.setIconTextGap(6);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.getAccessibleContext().setAccessibleName(help == null ? "Topic help" : help.getTitle());
        button.putClientProperty(SettingHelpCard.TOPIC_KEY, card);
        button.addActionListener(event -> SettingHelpCard.showTopic(button, card));
        return button;
    }

    /** A 15 px open book in the link colour, for "About this page". */
    static final class BookIcon implements Icon {
        private final Color color;

        BookIcon(Color color) {
            this.color = color;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.setColor(color);
                g2.translate(x, y);
                java.awt.geom.Path2D.Float book = new java.awt.geom.Path2D.Float();
                book.moveTo(7.5f, 4.5f);
                book.lineTo(7.5f, 12.5f);
                book.moveTo(7.5f, 4.5f);
                book.curveTo(6, 3, 3.5f, 3, 1.5f, 3.5f);
                book.lineTo(1.5f, 11.5f);
                book.curveTo(3.5f, 11, 6, 11, 7.5f, 12.5f);
                book.curveTo(9, 11, 11.5f, 11, 13.5f, 11.5f);
                book.lineTo(13.5f, 3.5f);
                book.curveTo(11.5f, 3, 9, 3, 7.5f, 4.5f);
                g2.draw(book);
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return 15;
        }

        @Override
        public int getIconHeight() {
            return 15;
        }
    }

    /** INI topic help lines may use simple HTML such as {@code <br>}; the card shows plain text. */
    static String topicText(List<String> lines) {
        return String.join("\n", lines)
            .replaceAll("(?i)<br\\s*/?>|</p>", "\n")
            .replaceAll("<[^>]*>", "")
            .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
            .trim();
    }

    static void openHelpLink(HyperlinkEvent event) {
        if (event.getEventType() == HyperlinkEvent.EventType.ACTIVATED && event.getURL() != null) {
            openUrl(event.getURL().toString());
        }
    }

    static void openUrl(String url) {
        try {
            Desktop.getDesktop().browse(new URI(url));
        } catch (Exception ignored) {
            // Help remains useful even when the desktop cannot open links.
        }
    }

    static void closeHelpPopup() {
        SettingHelpCard.hideCard();
    }

    static String formatHelpHtml(String helpText) {
        String normalized = helpText == null ? "" : helpText.replace("\\n", "\n");
        Matcher matcher = URL_PATTERN.matcher(normalized);
        StringBuilder html = new StringBuilder("<html><div>");
        int previous = 0;
        while (matcher.find()) {
            appendEscapedHelpText(html, normalized.substring(previous, matcher.start()));
            String url = matcher.group();
            html.append("<a href='").append(escapeHtml(url)).append("'>")
                .append(escapeHtml(url)).append("</a>");
            previous = matcher.end();
        }
        appendEscapedHelpText(html, normalized.substring(previous));
        return html.append("</div></html>").toString();
    }

    private static void appendEscapedHelpText(StringBuilder html, String text) {
        html.append(escapeHtml(text).replace("\n", "<br>"));
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&#39;");
    }

    /**
     * Creates a label-only row for a field that has no matching IniField definition.
     * Applies background color and link logic based on the field's UI name.
     */
    public static JPanel createLabelRow(DialogModel.Field field) {
        String uiName = field.getUiName();
        if (isLinkOnly(uiName)) {
            // a link line is just a link: its colour markup is not a warning or a note
            return createLinkRow(uiName);
        }
        if (uiName != null && (uiName.startsWith(RED_PREFIX) || uiName.startsWith(BLUE_PREFIX))) {
            return createCalloutRow(uiName);
        }
        JLabel label = new JLabel(stripStylePrefix(uiName));
        applyStyle(label);
        // plain text sits on the card; only an INI colour gets a background of its own
        label.setOpaque(uiName != null && (uiName.startsWith(RED_PREFIX) || uiName.startsWith(BLUE_PREFIX)));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        applyBackgroundColor(label, uiName);
        applyLinkLogic(label, uiName);

        JPanel row = createRowPanel();
        row.add(Box.createHorizontalStrut(ROW_INDENT));
        row.add(label);
        fixRowHeight(row);
        row.putClientProperty(TEXT_ROW, label);
        return row;
    }

    static JPanel createPcStringRow(DialogModel.Field field, JTextField editor, int maximumLength) {
        JLabel label = new JLabel(field.getUiName());
        label.setLabelFor(editor);
        applyStyle(label);
        applyStyle(editor);
        ((AbstractDocument) editor.getDocument()).setDocumentFilter(new StringLengthFilter(maximumLength));
        editor.setMaximumSize(editor.getPreferredSize());

        JPanel row = createRowPanel();
        row.setLayout(new SettingRowLayout(row));
        row.add(Box.createHorizontalStrut(ROW_INDENT));
        row.add(label);
        SettingRowLayout.markWrapAfter(label);
        row.add(Box.createHorizontalStrut(16));
        row.add(editor);
        return row;
    }

    /**
     * Creates a button row for a dialog command. {@code onExecute} is called on the EDT when
     * the button is clicked; it is responsible for dispatching the command to the ECU on the
     * IO thread. May be null, in which case the button is rendered but does nothing.
     */
    public static JPanel createCommandRow(DialogModel.Command command, Runnable onExecute) {
        JButton button = new JButton(command.getUiName());
        applyStyle(button);
        button.setAlignmentX(Component.LEFT_ALIGNMENT);
        if (onExecute != null) {
            button.addActionListener(e -> onExecute.run());
        } else {
            // disable button since we can get the action
            button.setEnabled(false);
        }

        JPanel row = createRowPanel();
        row.add(Box.createHorizontalStrut(ROW_INDENT));
        row.add(button);
        // [tag:panel_gap] buttons one under the other stay COMMAND_GAP apart
        row.setBorder(BorderFactory.createEmptyBorder(COMMAND_GAP / 2, 0, COMMAND_GAP / 2, 0));
        fixRowHeight(row);
        row.putClientProperty(COMMAND_ROW, Boolean.TRUE);
        return row;
    }

    /** Between two command buttons one under the other. */
    static final int COMMAND_GAP = 6;
    private static final String COMMAND_ROW = "rusefi.commandRow";
    /** Client property of a plain text row: its label. */
    private static final String TEXT_ROW = "rusefi.textRow";

    /**
     * Text lines right after a command button explain it: they are shown muted, so the buttons
     * and what they do read as groups rather than one block of text.
     */
    static void muteCommandNotes(Container container) {
        boolean afterCommand = false;
        for (Component child : container.getComponents()) {
            Object note = child instanceof JComponent ? ((JComponent) child).getClientProperty(TEXT_ROW) : null;
            if (child instanceof JComponent && ((JComponent) child).getClientProperty(COMMAND_ROW) != null) {
                afterCommand = true;
            } else if (afterCommand && note instanceof JLabel) {
                if (!((JLabel) note).isOpaque()) {
                    ((JLabel) note).setForeground(TuningStyle.muted());
                }
            } else {
                afterCommand = false;
            }
        }
    }

    private static JCheckBox createCheckBox(EnumIniField enumField, IniField iniField, String currentValue, ConfigurationImage workingImage, Runnable onChange) {
        JCheckBox checkBox = new JCheckBox();
        applyStyle(checkBox);
        checkBox.setSelected(isCheckboxOn(currentValue));
        checkBox.addItemListener(e -> {
            if (workingImage == null) return;
            List<String> values = new ArrayList<>(enumField.getEnums().values());
            String v1 = values.get(0).toLowerCase();
            boolean firstIsOn = v1.equals("yes") || v1.equals("enabled");
            String selected = checkBox.isSelected()
                ? (firstIsOn ? values.get(0) : values.get(1))
                : (firstIsOn ? values.get(1) : values.get(0));
            ConfigurationImageGetterSetter.setValue2(iniField, workingImage, iniField.getName(), selected);
            if (onChange != null) onChange.run();
        });
        return checkBox;
    }

    /** @param storedValue a check-box setting's value as {@code getStringValue} gives it, quoted */
    static boolean isCheckboxOn(String storedValue) {
        return storedValue.equalsIgnoreCase("\"Enabled\"") || storedValue.equalsIgnoreCase("\"Yes\"");
    }

    private static JComboBox<Object> createComboBox(EnumIniField enumField, IniField iniField, String currentValue,
                                                     ConfigurationImage workingImage, Runnable onChange,
                                                     int fieldEditorWidth, boolean valueTooltip) {
        boolean unknownCurrentValue = !EnumIniField.isQuoted(currentValue)
            && EnumIniField.isUnknownOrdinalValue(currentValue);
        String cleanValue = currentValue.replace("\"", "");
        List<Object> comboValues = new ArrayList<>(Arrays.asList(getComboValues(enumField)));
        UnknownPinChoice unknownChoice = unknownCurrentValue
            ? new UnknownPinChoice(EnumIniField.parseUnknownOrdinal(cleanValue))
            : null;
        if (unknownChoice != null) {
            comboValues.add(unknownChoice);
        }
        JComboBox<Object> comboBox = new JComboBox<>(comboValues.toArray());
        applyStyle(comboBox);
        comboBox.setSelectedItem(unknownChoice == null ? cleanValue : unknownChoice);
        UnknownPinChoice[] currentUnknownChoice = {unknownChoice};
        String[] lastKnownValue = {unknownChoice == null ? cleanValue : null};
        boolean[] restoringSelection = {false};
        comboBox.setRenderer((list, value, index, isSelected, cellHasFocus) -> {
            JLabel label = (JLabel) new DefaultListCellRenderer()
                .getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value instanceof UnknownPinChoice) {
                label.setText(value.toString());
            }
            return label;
        });
        if (valueTooltip) {
            comboBox.setToolTipText(unknownChoice == null ? cleanValue : unknownChoice.toString());
        }
        applyBackgroundColor(comboBox, unknownChoice == null ? cleanValue : unknownChoice.toString());
        Dimension size = comboBox.getPreferredSize();
        size.width = fieldEditorWidth > 0
            ? Math.min(fieldEditorWidth, MAX_FIELD_EDITOR_WIDTH)
            : Math.min(size.width, MAX_FIELD_EDITOR_WIDTH);
        comboBox.setMinimumSize(new Dimension(0, size.height));
        comboBox.setPreferredSize(size);
        comboBox.setMaximumSize(size);
        comboBox.addActionListener(e -> {
            if (restoringSelection[0]) return;
            if (workingImage == null) return;
            Object selectedItem = comboBox.getSelectedItem();
            if (selectedItem instanceof UnknownPinChoice) {
                if (selectedItem == currentUnknownChoice[0]) return;
                if (lastKnownValue[0] != null) {
                    restoringSelection[0] = true;
                    comboBox.setSelectedItem(lastKnownValue[0]);
                    restoringSelection[0] = false;
                }
                return;
            }
            if (selectedItem instanceof String) {
                String selected = (String) selectedItem;
                if (valueTooltip) {
                    comboBox.setToolTipText(selected);
                }
                ConfigurationImageGetterSetter.setValue2(iniField, workingImage, iniField.getName(),
                    enumField.isPinEnum() ? javax.management.ObjectName.quote(selected) : selected);
                lastKnownValue[0] = selected;
                if (currentUnknownChoice[0] != null) {
                    comboBox.removeItem(currentUnknownChoice[0]);
                    currentUnknownChoice[0] = null;
                }
                if (onChange != null) onChange.run();
            }
        });
        return comboBox;
    }

    private static final class UnknownPinChoice {
        private final int ordinal;

        private UnknownPinChoice(int ordinal) {
            this.ordinal = ordinal;
        }

        @Override
        public String toString() {
            return "Unknown pin (ID " + ordinal + ")";
        }
    }

    static int getFieldEditorPreferredWidth(DialogModel.Field field, IniField iniField, String currentValue) {
        JComponent editor;
        if (iniField instanceof EnumIniField) {
            EnumIniField enumField = (EnumIniField) iniField;
            if (isCheckboxEnum(enumField)) {
                return 0;
            }
            JComboBox<String> comboBox = new JComboBox<>(getComboValues(enumField));
            applyStyle(comboBox);
            editor = comboBox;
        } else {
            editor = createTextFieldComponent(iniField, currentValue, SettingValueFormat.forField(field, iniField));
        }
        return Math.min(editor.getPreferredSize().width, MAX_FIELD_EDITOR_WIDTH);
    }

    private static String[] getComboValues(EnumIniField enumField) {
        return enumField.getDisplayValues().stream()
            .filter(value -> !value.contains("INVALID"))
            .toArray(String[]::new);
    }

    static final String SHOW_ON_CONNECTOR = "Show on connector";
    /** Written beside the connector icon: an icon alone did not read as a connector. */
    static final String PINOUT_BUTTON_TEXT = "Pinout";

    /** Tooltip of the connector button: names the chosen pin, or says that none is chosen. */
    static String pinoutButtonToolTip(String pin) {
        return pin == null ? "Choose a pin to show it on its connector"
            : "Show " + pin + " on its connector (opens Pinout)";
    }

    /**
     * For pin selectors ({@link PinoutLookup#isPinSetting}, analog inputs included), adds a connector button
     * that fires the current combo value up to the caller for cross-tab navigation.
     */
    private static JButton createPinoutButton(JComboBox<?> comboBox, String fieldKey, EnumIniField field,
                                              PinoutLink onShowInPinout) {
        if (onShowInPinout == null || fieldKey == null) {
            return null;
        }
        if (!PinoutLookup.isPinSetting(fieldKey, field)) {
            return null;
        }

        JButton button = new JButton(PINOUT_BUTTON_TEXT, new ConnectorIcon()) {
            @Override
            public void setEnabled(boolean enabled) {
                String pin = getSelectedPin(comboBox);
                super.setEnabled(enabled && pin != null);
                setToolTipText(pinoutButtonToolTip(pin));
            }

            /** As tall as the drop-down beside it, so the row reads as one control. */
            @Override
            public Dimension getPreferredSize() {
                Dimension size = super.getPreferredSize();
                return new Dimension(size.width, Math.max(size.height, comboBox.getPreferredSize().height));
            }

            @Override
            public Dimension getMaximumSize() {
                return getPreferredSize();
            }
        };
        button.getAccessibleContext().setAccessibleName(SHOW_ON_CONNECTOR);
        button.setIconTextGap(6);
        button.setMargin(new Insets(0, 6, 0, 8));
        button.setEnabled(comboBox.isEnabled());
        comboBox.addActionListener(e -> button.setEnabled(comboBox.isEnabled()));
        button.addActionListener(e -> {
            String value = getSelectedPin(comboBox);
            if (value == null) {
                return;
            }
            onShowInPinout.show(value);
        });
        HoverPreview.install(button, () -> {
            String pin = getSelectedPin(comboBox);
            return pin == null ? null : onShowInPinout.preview(pin);
        });
        return button;
    }

    private static String getSelectedPin(JComboBox<?> comboBox) {
        if (comboBox.getSelectedItem() instanceof UnknownPinChoice) {
            return null;
        }
        return PinoutLookup.pinChoice(comboBox.getSelectedItem());
    }

    /** [tag:setting_entry_accept] Marks a setting's text field; see {@link #createTextField}. */
    private static final String SETTING_TEXT_ENTRY = "rusefi.settingTextEntry";

    /** [tag:setting_entry_accept] True for a setting's text field. */
    static boolean isSettingTextEntry(Component component) {
        return component instanceof JComponent
            && Boolean.TRUE.equals(((JComponent) component).getClientProperty(SETTING_TEXT_ENTRY));
    }

    /**
     * [tag:setting_entry_accept] Accepts what is typed in {@code component}, as Enter does, when it is a
     * setting's text field; for actions that use the tune without taking focus from the field (menus).
     */
    static void acceptTyping(Component component) {
        if (isSettingTextEntry(component)) {
            ((JTextField) component).postActionEvent();
        }
    }

    /**
     * [tag:setting_entry_accept] A setting's text field. What is typed reaches the tune (and the ECU) only when
     * accepted, by Enter or by leaving the field; Esc or Ctrl+Z puts back the value shown before. A value that
     * does not fit the setting is outlined in red while typed and put back when accepted.
     */
    private static CalibrationTextField createTextField(IniField iniField, String currentValue,
                                                        ConfigurationImage workingImage, Runnable onChange,
                                                        int fieldEditorWidth, SettingValueFormat format) {
        CalibrationTextField textField = createTextFieldComponent(iniField, currentValue, format);
        textField.putClientProperty(SETTING_TEXT_ENTRY, Boolean.TRUE);
        if (fieldEditorWidth > 0) {
            textField.setFieldEditorWidth(Math.min(fieldEditorWidth, MAX_FIELD_EDITOR_WIDTH));
            Dimension size = textField.getPreferredSize();
            textField.setMinimumSize(new Dimension(0, size.height));
        }
        textField.setMaximumSize(textField.getPreferredSize());
        textField.getDocument().addDocumentListener(new DocumentListener() {
            private void validate() {
                boolean valid = workingImage == null || !textField.isTyping()
                    || tryEdit(iniField, workingImage, textField) != null;
                textField.putClientProperty("JComponent.outline", valid ? null : "error");
            }

            @Override
            public void insertUpdate(DocumentEvent e) {
                validate();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                validate();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                validate();
            }
        });
        textField.addActionListener(e -> accept(textField, iniField, workingImage, onChange));
        textField.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusLost(java.awt.event.FocusEvent e) {
                accept(textField, iniField, workingImage, onChange);
            }
        });
        Runnable restore = textField::restoreAccepted;
        textField.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ESCAPE"), "restoreSetting");
        textField.getActionMap().put("restoreSetting", new AbstractAction() {
            @Override
            public boolean isEnabled() {
                // otherwise Esc is passed on
                return textField.isTyping();
            }

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                restore.run();
            }
        });
        // [tag:tune_undo_keys] Ctrl+Z while typing puts the value back; otherwise it undoes the tune
        TuningToolbarWidget.bindUndoCancelsEntry(textField, JComponent.WHEN_FOCUSED, textField::isTyping, restore);
        return textField;
    }

    /** Try the conversion on a copy: a valid display number may overflow the stored integer. */
    private static ConfigurationImage tryEdit(IniField field, ConfigurationImage workingImage, CalibrationTextField textField) {
        try {
            String text = textField.valueToStore();
            ConfigurationImage candidate = workingImage.clone();
            ConfigurationImageGetterSetter.setValue2(field, candidate, field.getName(), text);
            if (field instanceof ScalarIniField) {
                ScalarIniField scalar = (ScalarIniField) field;
                double raw = (Double.parseDouble(text) - scalar.getSerializationOffset()) / scalar.getMultiplier();
                double stored = scalar.getType().readRawValue(candidate.getByteBuffer(field.getOffset(), field.getSize()));
                if (!Double.isFinite(raw) || !Double.isFinite(stored)
                    || (scalar.getType().isInteger() && Math.round(raw) != stored)) {
                    return null;
                }
            }
            return candidate;
        } catch (Exception e) {
            return null;
        }
    }

    /** [tag:setting_entry_accept] Writes the typed value; one that does not fit puts the shown value back. */
    private static void accept(CalibrationTextField textField, IniField iniField, ConfigurationImage workingImage,
                               Runnable onChange) {
        if (workingImage == null || !textField.isTyping()) {
            return;
        }
        ConfigurationImage candidate = tryEdit(iniField, workingImage, textField);
        if (candidate == null) {
            textField.restoreAccepted();
            return;
        }
        // Two different stored values can round to the same display text.
        UnburnedChanges edit = UnburnedChanges.onPage(workingImage, candidate, iniField.getPageIndex());
        boolean changed = edit.isChanged(iniField);
        edit.copyField(iniField);
        textField.showStored(ConfigurationImageGetterSetter.getStringValue(iniField, workingImage));
        if (changed && onChange != null) {
            onChange.run();
        }
    }

    private static CalibrationTextField createTextFieldComponent(IniField iniField, String currentValue,
                                                                  SettingValueFormat format) {
        int columns = iniField instanceof StringIniField
            ? Math.min(((StringIniField) iniField).getSize(), 32) : format.columns();
        CalibrationTextField textField = new CalibrationTextField(currentValue, columns, format);
        if (iniField instanceof StringIniField) {
            ((AbstractDocument) textField.getDocument()).setDocumentFilter(
                new StringLengthFilter(((StringIniField) iniField).getSize()));
        }
        applyStyle(textField);
        applyBackgroundColor(textField, currentValue);
        return textField;
    }

    private static final class StringLengthFilter extends DocumentFilter {
        private final int maximumLength;

        private StringLengthFilter(int maximumLength) {
            this.maximumLength = maximumLength;
        }

        @Override
        public void insertString(FilterBypass bypass, int offset, String text, AttributeSet attributes)
                throws BadLocationException {
            replace(bypass, offset, 0, text, attributes);
        }

        @Override
        public void replace(FilterBypass bypass, int offset, int length, String text, AttributeSet attributes)
                throws BadLocationException {
            String inserted = text == null ? "" : text;
            if (inserted.indexOf('\n') >= 0 || inserted.indexOf('\r') >= 0) {
                // This filter bypasses JTextField's own handling of pasted line ends, which would stay invisible.
                inserted = inserted.strip().replaceAll("[\\r\\n]+", " ");
            }
            int available = maximumLength - (bypass.getDocument().getLength() - length);
            if (available <= 0) {
                inserted = "";
            } else if (inserted.length() > available) {
                inserted = inserted.substring(0, available);
            }
            bypass.replace(offset, length, inserted, attributes);
        }
    }

    private static JPanel createRowPanel() {
        JPanel row = new JPanel();
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        return row;
    }

    static String copiedFieldText(String label, String value) {
        return label + ": " + value;
    }

    private static void installCopyListener(JLabel label, String labelText, Supplier<String> value,
                                            boolean copyTooltip) {
        if (copyTooltip && label.getToolTipText() == null) {
            label.setToolTipText("Double-click to copy");
        }
        label.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() != 2) {
                    return;
                }

                String copied = copiedFieldText(labelText, value.get());
                Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(copied), null);
                showCopiedMessage(label, copied);
            }
        });
    }

    private static void showCopiedMessage(JLabel label, String copied) {
        if (!label.isShowing()) {
            return;
        }

        JLabel message = new JLabel("Copied: " + copied);
        message.setOpaque(true);
        message.setBorder(BorderFactory.createCompoundBorder(
            // [tag:fixed_color] a dark toast with white text reads the same in every theme
            BorderFactory.createLineBorder(Color.DARK_GRAY),
            BorderFactory.createEmptyBorder(4, 8, 4, 8)));
        message.setBackground(Color.DARK_GRAY); // [tag:fixed_color] the dark toast
        message.setForeground(Color.WHITE); // [tag:fixed_color] text on the dark toast
        Point location = label.getLocationOnScreen();
        Popup popup = PopupFactory.getSharedInstance().getPopup(label, message, location.x, location.y + label.getHeight());
        popup.show();
        Timer timer = new Timer(1500, event -> popup.hide());
        timer.setRepeats(false);
        timer.start();
    }

    /** Lets a row grow in width only; its height follows its current preferred height, which changes when it wraps. */
    static void fixRowHeight(JPanel row) {
        if (!(row.getLayout() instanceof RowHeightCap)) {
            row.setLayout(new RowHeightCap(row.getLayout()));
        }
    }

    private static final class RowHeightCap implements LayoutManager2 {
        private final LayoutManager delegate;

        RowHeightCap(LayoutManager delegate) {
            this.delegate = delegate;
        }

        @Override
        public Dimension maximumLayoutSize(Container target) {
            return new Dimension(Integer.MAX_VALUE, delegate.preferredLayoutSize(target).height + 5);
        }

        @Override
        public Dimension preferredLayoutSize(Container target) {
            return delegate.preferredLayoutSize(target);
        }

        @Override
        public Dimension minimumLayoutSize(Container target) {
            return delegate.minimumLayoutSize(target);
        }

        @Override
        public void layoutContainer(Container target) {
            delegate.layoutContainer(target);
        }

        @Override
        public void addLayoutComponent(Component comp, Object constraints) {
            if (delegate instanceof LayoutManager2) {
                ((LayoutManager2) delegate).addLayoutComponent(comp, constraints);
            }
        }

        @Override
        public void addLayoutComponent(String name, Component comp) {
            delegate.addLayoutComponent(name, comp);
        }

        @Override
        public void removeLayoutComponent(Component comp) {
            delegate.removeLayoutComponent(comp);
        }

        @Override
        public float getLayoutAlignmentX(Container target) {
            return delegate instanceof LayoutManager2 ? ((LayoutManager2) delegate).getLayoutAlignmentX(target) : 0.5f;
        }

        @Override
        public float getLayoutAlignmentY(Container target) {
            return delegate instanceof LayoutManager2 ? ((LayoutManager2) delegate).getLayoutAlignmentY(target) : 0.5f;
        }

        @Override
        public void invalidateLayout(Container target) {
            if (delegate instanceof LayoutManager2) {
                ((LayoutManager2) delegate).invalidateLayout(target);
            }
        }
    }

    /** Background of the setting help popup [tag:console_theme]. */
    static Color helpBackground() {
        return TuningStyle.color("Console.Tuning.help.background", Color.WHITE);
    }

    public static void applyStyle(JComponent component) {
        Font font = component.getFont();
        if (font != null) {
            component.setFont(font.deriveFont(font.getSize() * 1.2f));
        }
    }

    /**
     * True for an INI text line that is only a link: an {@code <a href=...>} line or a bare URL, such
     * as {@code !https://rusefi.com/s/fuel}.
     */
    static boolean isLinkOnly(String text) {
        return linkUrl(text) != null;
    }

    private static final Pattern ANCHOR = Pattern.compile("<a href=([^> ]+)>([^<]+)</a>");

    private static String unwrapHtml(String text) {
        String plain = stripStylePrefix(text).trim();
        if (plain.startsWith("<html>") && plain.endsWith("</html>")) {
            plain = plain.substring("<html>".length(), plain.length() - "</html>".length()).trim();
        }
        return plain;
    }

    /** The link target of a link-only text line, else null. */
    static String linkUrl(String text) {
        if (text == null) {
            return null;
        }
        String plain = unwrapHtml(text);
        Matcher anchor = ANCHOR.matcher(plain);
        if (anchor.matches()) {
            return anchor.group(1);
        }
        return URL_PATTERN.matcher(plain).matches() ? plain : null;
    }

    /**
     * What a link-only text line says: its own anchor text when the INI gives one, else a name
     * instead of the bare URL, "Fuel guide" in the Fuel group, "Guide" outside a titled group.
     */
    static String linkName(String text, String groupTitle) {
        Matcher anchor = ANCHOR.matcher(unwrapHtml(text));
        String name;
        if (anchor.matches() && !URL_PATTERN.matcher(anchor.group(2).trim()).matches()) {
            name = anchor.group(2).trim();
        } else if (groupTitle != null && !groupTitle.trim().isEmpty()) {
            name = groupTitle.trim() + " guide";
        } else {
            name = "Guide";
        }
        return name + " ↗";
    }

    /** A link-only text line outside a titled group: the link by name, opening the URL on click. */
    static JPanel createLinkRow(String uiName) {
        JLabel label = createLinkLabel(uiName, null);
        JPanel row = createRowPanel();
        row.add(Box.createHorizontalStrut(ROW_INDENT));
        row.add(label);
        fixRowHeight(row);
        return row;
    }

    /** An INI text line that is only a link, as a link: "Fuel guide ↗" in a group titled Fuel. */
    static JLabel createLinkLabel(String uiName, String groupTitle) {
        String url = linkUrl(uiName);
        JLabel label = new JLabel(linkName(uiName, groupTitle));
        label.setForeground(TuningStyle.color("Console.Link.foreground", Color.BLUE));
        label.setToolTipText(url);
        label.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        label.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                openUrl(url);
            }
        });
        return label;
    }

    /** Where a setting row's name starts: the strut at the start of every row. */
    static final int ROW_INDENT = 10;
    /** Between two callouts one under the other. */
    static final int CALLOUT_GAP = 8;

    /** Name of the callout box drawn for a '!' or '#' INI text line, for tests. */
    static final String CALLOUT_NAME = "iniCallout";

    /**
     * An INI text line marked '!' or '#' as a soft callout across the dialog: '!' lines are warnings
     * (amber box, warning icon), '#' lines notes (blue box, info icon). The INI asks for red or blue
     * text backgrounds; the callout keeps that meaning in the console theme's banner colours.
     */
    static JPanel createCalloutRow(String uiName) {
        boolean warning = uiName.startsWith(RED_PREFIX);
        Color background = warning ? TuningStyle.color("Console.Banner.warning.background", Color.ORANGE)
            : TuningStyle.color("Console.Banner.info.background", Color.CYAN);
        Color border = warning ? TuningStyle.color("Console.Banner.warning.borderColor", Color.ORANGE)
            : TuningStyle.color("Console.Banner.info.borderColor", Color.BLUE);
        Color accent = warning ? TuningStyle.color("Console.Banner.warning.accent", Color.ORANGE)
            : TuningStyle.color("Console.Banner.info.accent", Color.BLUE);
        JLabel label = new JLabel(stripStylePrefix(uiName), new CalloutIcon(warning, accent), SwingConstants.LEADING);
        label.setIconTextGap(8);
        applyLinkLogic(label, uiName);

        JPanel box = new JPanel(new BorderLayout());
        box.setName(CALLOUT_NAME);
        box.setBackground(background);
        box.setBorder(new com.formdev.flatlaf.ui.FlatLineBorder(new Insets(6, 10, 6, 10), border, 1, 8));
        box.add(label, BorderLayout.CENTER);
        box.setMaximumSize(new Dimension(Integer.MAX_VALUE, box.getPreferredSize().height));
        box.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel row = createRowPanel();
        // [tag:panel_gap] the box starts where the setting names do and ends as far from the right
        row.setBorder(BorderFactory.createEmptyBorder(CALLOUT_GAP / 2, ROW_INDENT, CALLOUT_GAP / 2, ROW_INDENT));
        row.add(box);
        fixRowHeight(row);
        return row;
    }

    /** A 16 px info circle or warning triangle in the callout's accent colour. */
    static final class CalloutIcon implements Icon {
        private final boolean warning;
        private final Color color;

        CalloutIcon(boolean warning, Color color) {
            this.warning = warning;
            this.color = color;
        }

        boolean isWarning() {
            return warning;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.setColor(color);
                g2.translate(x, y);
                if (warning) {
                    java.awt.geom.Path2D.Float triangle = new java.awt.geom.Path2D.Float();
                    triangle.moveTo(8, 2);
                    triangle.lineTo(14.5f, 13.5f);
                    triangle.lineTo(1.5f, 13.5f);
                    triangle.closePath();
                    g2.draw(triangle);
                    g2.drawLine(8, 6, 8, 9);
                    g2.fillOval(7, 11, 2, 2);
                } else {
                    g2.drawOval(1, 1, 14, 14);
                    g2.drawLine(8, 7, 8, 11);
                    g2.fillOval(7, 4, 2, 2);
                }
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return 16;
        }

        @Override
        public int getIconHeight() {
            return 16;
        }
    }

    /**
     * A leading '!' (red) or '#' (blue) on a TS ini label is styling markup consumed by
     * {@link #applyBackgroundColor}, not visible text.
     */
    static String stripStylePrefix(String uiName) {
        if (uiName != null && (uiName.startsWith(RED_PREFIX) || uiName.startsWith(BLUE_PREFIX))) {
            return uiName.substring(1).trim();
        }
        return uiName;
    }

    static void applyBackgroundColor(JComponent component, String value) {
        if (value.startsWith(BLUE_PREFIX)) {
            component.setBackground(Color.BLUE); // [tag:fixed_color] INI '#' label markup asks for blue
            component.setForeground(Color.WHITE); // [tag:fixed_color] text on the INI colour
        } else if (value.startsWith(RED_PREFIX)) {
            component.setBackground(Color.RED); // [tag:fixed_color] INI '!' label markup asks for red
            component.setForeground(Color.WHITE); // [tag:fixed_color] text on the INI colour
        }
    }

    static void applyLinkLogic(JLabel label, String text) {
        if (text == null) {
            return;
        }
        Pattern pattern = Pattern.compile("href=([^> ]+)>([^<]+)</a>");
        Matcher matcher = pattern.matcher(text);
        if (matcher.find()) {
            String url = matcher.group(1);
            String visibleText = matcher.group(2);
            label.setText(visibleText);
            label.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            label.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    try {
                        Desktop.getDesktop().browse(new URI(url));
                    } catch (Exception ex) {
                        System.err.println("Failed to open URL: " + url);
                    }
                }
            });
        }
    }

    public static boolean isCheckboxEnum(EnumIniField enumField) {
        if (enumField.getEnums().size() == 2) {
            List<String> values = new ArrayList<>(enumField.getEnums().values());
            String v1 = values.get(0).toLowerCase();
            String v2 = values.get(1).toLowerCase();

            for (String[] pair : CheckboxPairs) {
                if ((v1.equals(pair[0]) && v2.equals(pair[1])) || (v1.equals(pair[1]) && v2.equals(pair[0]))) {
                    return true;
                }
            }
        }
        return false;
    }
}
