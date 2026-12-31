package com.rusefi.ui.lua;

import com.opensr5.ini.field.StringIniField;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.ShortcutsHelper;
import com.rusefi.io.LinkManager;
import com.rusefi.ui.UIContext;
import com.rusefi.ui.basic.UiHelper;
import com.rusefi.ui.util.UiUtils;
import com.rusefi.ui.widgets.ConsoleFonts;
import org.jetbrains.annotations.NotNull;
import org.fife.ui.autocomplete.AutoCompletion;
import org.fife.ui.autocomplete.BasicCompletion;
import org.fife.ui.autocomplete.CompletionProvider;
import org.fife.ui.autocomplete.DefaultCompletionProvider;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.fife.ui.rtextarea.Gutter;
import org.fife.ui.rtextarea.RTextScrollPane;

import javax.swing.*;
import javax.swing.event.CaretEvent;
import javax.swing.event.CaretListener;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.AbstractDocument;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.DocumentFilter;
import javax.swing.undo.CannotRedoException;
import javax.swing.undo.CannotUndoException;
import javax.swing.undo.UndoManager;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.concurrent.atomic.AtomicLong;

/**
 * open question how much of text editor we want
 * <p>
 * todo: Find text feature?
 */
public class LuaTextEditor {
    /** Share of the ECU's script space from which the size turns amber. */
    static final double NEAR_LIMIT = 0.9;
    static final String WAITING_FOR_CONTENT = "Reading the Lua script from the ECU…";
    private final JPanel area = new JPanel(new BorderLayout());
    private final RSyntaxTextArea textArea = new RSyntaxTextArea();
    private final JLabel sizeLabel = new JLabel();
    private final JLabel locationLabel = new JLabel();
    private final UIContext context;
    private final DefaultCompletionProvider completionProvider = new DefaultCompletionProvider();
    private String cleanText = "";
    private final JLabel waitingLabel = new JLabel(WAITING_FOR_CONTENT);
    private boolean waitingForContent;
    private Color editableBackground;
    private final AtomicLong textRevision = new AtomicLong();

    public LuaTextEditor(UIContext context) {
        this.context = context;
        // Configure RSyntaxTextArea editor
        textArea.setSyntaxEditingStyle(SyntaxConstants.SYNTAX_STYLE_LUA);
        textArea.setCodeFoldingEnabled(true);
        textArea.setAutoIndentEnabled(true);
        textArea.setBracketMatchingEnabled(true);
        textArea.setTabSize(2);
        textArea.setToolTipText("Edit Lua script; Ctrl+Z to undo, Ctrl+Y to redo, Ctrl+Space for completions");
        // the console's monospaced font; the logical Monospaced font is Courier New on Windows
        textArea.setFont(ConsoleFonts.mono(Font.PLAIN, ConsoleFonts.baseSize()));
        textArea.setCurrentLineHighlightColor(themed("Console.Lua.currentLine", new Color(0xF2F5FA)));
		textArea.requestFocusInWindow();

        AbstractDocument pDoc = (AbstractDocument) textArea.getDocument();
        pDoc.setDocumentFilter(new DocumentSizeFilter(context));
        pDoc.addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                textRevision.incrementAndGet();
                updateSize();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                textRevision.incrementAndGet();
                updateSize();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                textRevision.incrementAndGet();
                updateSize();
            }
        });

        textArea.addCaretListener(new CaretListener() {
            @Override
            public void caretUpdate(CaretEvent e) {
                updateLocation();
            }
        });

        // Install autocomplete
        installDefaultCompletions(completionProvider);
        AutoCompletion ac = new AutoCompletion(completionProvider);
        ac.setAutoActivationEnabled(true);
        ac.setAutoActivationDelay(250);
        ac.install(textArea);

        RTextScrollPane textAreaScroll = new RTextScrollPane(textArea, true);
        textAreaScroll.setBorder(BorderFactory.createEmptyBorder());
        if (UiHelper.isDarkTheme()) {
            applyDarkSyntaxTheme(textAreaScroll);
        }
        Gutter gutter = textAreaScroll.getGutter();
        gutter.setLineNumberFont(textArea.getFont());
        gutter.setLineNumberColor(muted());
        gutter.setBorderColor(separator());
        area.add(textAreaScroll, BorderLayout.CENTER);

        // shown only while the first script read from the ECU is pending
        waitingLabel.setOpaque(true);
        waitingLabel.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));
        waitingLabel.setVisible(false);
        area.add(waitingLabel, BorderLayout.NORTH);

        // status bar: caret position and script size, muted like the console's other status text
        JPanel bottomArea = new JPanel(new BorderLayout()) {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                g.setColor(separator());
                g.drawLine(0, 0, getWidth(), 0);
            }
        };
        bottomArea.setBorder(BorderFactory.createEmptyBorder(4, 12, 4, 12));
        locationLabel.setForeground(muted());
        sizeLabel.setForeground(muted());
        sizeLabel.setToolTipText("Script size and the most the ECU can store");
        area.add(bottomArea, BorderLayout.SOUTH);
        bottomArea.add(locationLabel, BorderLayout.WEST);
        bottomArea.add(sizeLabel, BorderLayout.EAST);
        updateLocation();

        installUndoRedoKeystrokes();
        UiUtils.installPopupMenu(createPopupMenu(), textArea);
    }

    @NotNull
    private JPopupMenu createPopupMenu() {
        JPopupMenu menu = new JPopupMenu();
        menu.add(UiUtils.createCopyMenu(textArea));
        return menu;
    }

    private void updateSize() {
        LinkManager linkManager = context.getLinkManager();
        BinaryProtocol bp = linkManager.getBinaryProtocol();
        if (bp == null)
            return;
        StringIniField field = LuaScriptPanel.getLuaScriptField(bp);
        // field is null when the active .ini has no luaScript field yet — e.g. during config
        // migration before the ini is wired up. Match the bp==null guard above instead of NPEing
        // on every document change (see #9709).
        if (field == null)
            return;
        showSize(textArea.getText().length(), LuaScriptPanel.maxScriptLength(field));
    }

    // Package-private so tests check the status text users see.
    void showSize(int length, int limit) {
        sizeLabel.setText(String.format("%d / %d bytes", length, limit));
        // amber once the script is close to what the ECU can store
        sizeLabel.setForeground(length >= limit * NEAR_LIMIT
            ? themed("Console.Status.pending.foreground", new Color(0xB45309)) : muted());
    }

    private void updateLocation() {
        int offset = textArea.getCaretPosition();
        try {
            int line = textArea.getLineOfOffset(offset);
            int column = offset - textArea.getLineStartOffset(line);
            locationLabel.setText("Ln " + (line + 1) + ", Col " + (column + 1));
        } catch (BadLocationException ignored) {
        }
    }

    JLabel getLocationLabel() {
        return locationLabel;
    }

    JLabel getSizeLabel() {
        return sizeLabel;
    }

    private static Color themed(String key, Color fallback) {
        Color color = UIManager.getColor(key);
        return color != null ? color : fallback;
    }

    private static Color muted() {
        Color c = UIManager.getColor("Label.disabledForeground");
        return c != null ? c : Color.GRAY;
    }

    private static Color separator() {
        Color c = UIManager.getColor("Separator.foreground");
        return c != null ? c : Color.LIGHT_GRAY;
    }

    private void installUndoRedoKeystrokes() {
        KeyStroke undoKeyStroke = KeyStroke.getKeyStroke(
                KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK);
        KeyStroke redoKeyStroke = KeyStroke.getKeyStroke(
                KeyEvent.VK_Y, InputEvent.CTRL_DOWN_MASK);

        UndoManager undoManager = new UndoManager();

        Document document = textArea.getDocument();
        document.addUndoableEditListener(e -> undoManager.addEdit(e.getEdit()));

        // These bindings work from anywhere in the window, so they must respect the read-only lock
        // (setWaitingForContent): undoing the last ECU load there would make the next script look edited.
        // Map undo action
        ShortcutsHelper.installKeyAction(undoKeyStroke, "undoKeyStroke", textArea, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (!textArea.isEditable()) {
                    return;
                }
                try {
                    undoManager.undo();
                } catch (CannotUndoException cue) {
                    // ignored
                }
            }
        });
        // Map redo action
        ShortcutsHelper.installKeyAction(redoKeyStroke, "redoKeyStroke", textArea, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (!textArea.isEditable()) {
                    return;
                }
                try {
                    undoManager.redo();
                } catch (CannotRedoException cre) {
                    // ignored
                }
            }
        });
    }

    /** The script text, e.g. for {@link com.rusefi.ui.widgets.TextZoom}. */
    public JComponent getTextArea() {
        return textArea;
    }

    public JComponent getControl() {
        return area;
    }

    public void setText(String text) {
        // note that text would be silently not-changed if it's too large to fit into control - see DocumentSizeFilter
        textArea.setText(text);
    }

    /**
     * While the first script read from the ECU is pending the editor is read-only, tinted and says so:
     * text typed now would be mistaken for an edit of a script that has not arrived yet.
     */
    void setWaitingForContent(boolean waiting) {
        if (waitingForContent == waiting) {
            return;
        }
        waitingForContent = waiting;
        textArea.setEditable(!waiting);
        textArea.setHighlightCurrentLine(!waiting);
        if (waiting) {
            editableBackground = textArea.getBackground();
            Color background = themed("Console.Lua.loadingBackground", new Color(0xEEF0F3));
            textArea.setBackground(background);
            waitingLabel.setBackground(background);
            // the muted label colour is too faint on this tint in the light theme
            waitingLabel.setForeground(themed("Label.foreground", Color.DARK_GRAY));
        } else {
            textArea.setBackground(editableBackground);
        }
        waitingLabel.setVisible(waiting);
        area.revalidate();
        area.repaint();
    }

    boolean isWaitingForContent() {
        return waitingForContent;
    }

    /** True when the text differs from the last accepted ECU read or acknowledged write. */
    boolean isModified() {
        return !cleanText.equals(textArea.getText());
    }

    long getTextRevision() {
        return textRevision.get();
    }

    /** Accept ECU text only if the document has not changed since the read began. */
    void setTextIfUnmodified(String text, long expectedRevision) {
        if (textRevision.get() != expectedRevision || !cleanText.equals(textArea.getText())) {
            return;
        }
        // The ECU's script always shows, even one that fills the field without an end marker: refusing it
        // would leave the old text here, and Write would then replace a script the user never saw.
        AbstractDocument document = (AbstractDocument) textArea.getDocument();
        DocumentFilter sizeFilter = document.getDocumentFilter();
        document.setDocumentFilter(null);
        try {
            textArea.setText(text);
        } finally {
            document.setDocumentFilter(sizeFilter);
        }
        cleanText = textArea.getText();
    }

    /** The ECU now has this acknowledged write; a later refresh must compare against it. */
    void markWrittenTextClean(String text) {
        textRevision.incrementAndGet();
        cleanText = text;
    }

    public String getText() {
        return textArea.getText();
    }

    public CompletionProvider getCompletionProvider() {
        return completionProvider;
    }

    private static void installDefaultCompletions(DefaultCompletionProvider provider) {
        // Basic Lua keywords - extend as needed
        String[] keywords = new String[]{
            "and","break","do","else","elseif","end","false","for","function","goto","if",
            "in","local","nil","not","or","repeat","return","then","true","until","while"
        };
        for (String kw : keywords) {
            provider.addCompletion(new BasicCompletion(provider, kw));
        }
        // Common global functions (subset)
        String[] funcs = new String[]{
            "assert","collectgarbage","dofile","error","getmetatable","ipairs","load","loadfile","next",
            "pairs","pcall","print","rawequal","rawget","rawlen","rawset","require","select","setmetatable",
            "tonumber","tostring","type","xpcall"
        };
        for (String f : funcs) {
            provider.addCompletion(new BasicCompletion(provider, f));
        }
    }


    /**
     * [tag:console_dark_mode] RSyntaxTextArea's bundled dark scheme for the Lua tokens, on the console's own
     * dark editor and gutter background. The theme also sets a default font, so the console font goes back.
     */
    private void applyDarkSyntaxTheme(RTextScrollPane scroll) {
        Font font = textArea.getFont();
        try (java.io.InputStream in = RSyntaxTextArea.class.getResourceAsStream("/org/fife/ui/rsyntaxtextarea/themes/dark.xml")) {
            if (in != null) {
                org.fife.ui.rsyntaxtextarea.Theme.load(in).apply(textArea);
            }
        } catch (java.io.IOException e) {
            // keep the default token colours on the dark background
        }
        textArea.setFont(font);
        Color background = themed("Console.Lua.background", textArea.getBackground());
        textArea.setBackground(background);
        textArea.setCurrentLineHighlightColor(themed("Console.Lua.currentLine", textArea.getCurrentLineHighlightColor()));
        scroll.getGutter().setBackground(background);
    }
}
