package com.rusefi.ui.console;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;

/** User-facing shortcut legend. Keep this text in sync with Console key bindings. */
final class ShortcutsDialog extends JDialog {
    private static final String LEGEND = String.join("\n",
            "KEYBOARD SHORTCUTS",
            "",
            "Keep this window open while using the Console. Shortcuts act on the focused "
                    + "control or window; click back in the Console to use its shortcuts. Keys below "
                    + "are fixed, not configurable. Ctrl means Control, including on macOS for the "
                    + "Console's explicit Ctrl shortcuts. Standard editing and menu keys may vary "
                    + "with your operating system and keyboard layout.",
            "",
            "CONNECTION AND BINARY LOGGING",
            "Ctrl+R  Connect / reconnect to the ECU.",
            "Ctrl+D  Disconnect from the ECU.",
            "        With ECU RAM write set to Manual and values not written yet, both first ask to write or",
            "        discard them (Cancel stays connected).",
            "Ctrl+S  Start or stop recording a data log (Start Data Logging / Stop Logging in the status bar).",
            "        Starting records at once into the rusEFI logs folder and requires a",
            "        connected ECU; Logging > Start As… chooses the file instead.",
            "        If Save tune is checked, recording starts after the tune is read (\"Reading tune…\");",
            "        press Ctrl+S during that to record at once without the tune.",
            "        Press Ctrl+S while recording to stop.",
            "        This shortcut controls logging; use File > Save Tune to save a tune.",
            "",
            "SETTINGS SEARCH",
            "Ctrl+K  Search the Tuning pages and settings from any tab in the main Console: the search box",
            "        at the top right takes the typing and the menu tree drops down under it (a click in the",
            "        box does the same). In the Lua script editor Ctrl+K stays the editor's own key; click",
            "        outside the script text first.",
            "        The menu keys below choose a row; Enter or a click opens a page in its own settings",
            "        window over the current screen (at the setting, for a setting found).",
            "        Esc closes the search and empties the box.",
            "",
            "SETTINGS MENUS (Tuning and Gauges tabs, their search boxes, Ctrl+K search)",
            "Up / Down              Move to the previous / next row without opening it.",
            "Page Up / Page Down    Move a screen of rows.",
            "Right                  Expand a category or group; on an expanded one, step into it.",
            "Left                   Collapse a category or group; on a page, step out to its group.",
            "Enter                  Open the page (at the setting, for a setting found); on a category",
            "                       or group, expand or collapse it. A click opens a page too.",
            "In a search box Left / Right act on the menu only with the text cursor at the end of the",
            "text; elsewhere in the text they move the cursor.",
            "",
            "SETTING HELP (Tuning dialogs)",
            "F1      In a setting's field: open its help card, pinned. A click on a dotted-underlined",
            "        setting name does the same. Esc or a click elsewhere closes the card.",
            "",
            "PINOUT",
            "Enter   In the search box: select the first matching pin on the connector shown.",
            "",
            "LOGGING PROFILES (Logging > Profile > Edit profiles…)",
            "Delete  In the profile's signals: stop recording the selected signal.",
            "Enter   In the signals to add: record the selected signal. In the search box: record the",
            "        selected signal, or the only match.",
            "Esc     Close the window. Changes are saved as you make them.",
            "",
            "TUNING TABLES",
            "Focus the table with Tab or click a cell. Editing shortcuts operate on the selected data cells "
                    + "in an editable table, not on the axis column or a read-only comparison. "
                    + "They are off while the table's 3D view is shown; switch to Table or Both to edit.",
            "H  Interpolate horizontally between the selected endpoints in each row.",
            "V  Interpolate vertically between the selected endpoints in each column.",
            "I  Interpolate the selection: horizontal for one row, vertical for one column,",
            "   or between the four corners for a rectangular block.",
            "S  Smooth the selected cells using neighboring values.",
            "These keys have no Ctrl or Alt modifier and work only while the table has focus, "
                    + "so typing in Δ or another field never triggers them.",
            "",
            "Arrow keys    Move the selected cell; stop at the value-grid edges.",
            "Home / End    First / last value column in the current row.",
            "Ctrl+Home / Ctrl+End  First / last row, keeping the current column.",
            "+ / -         Add / subtract Δ (the field beside the + − × ÷ = buttons, 1 by default)",
            "              to the selected values.",
            "* / /         Multiply / divide the selected values by Δ; zeros stay 0, and ÷ 0 does nothing.",
            "=             Set the selected values to Δ.",
            "D             Type Δ: the cursor goes to Δ with its text selected. Enter or Esc",
            "              there goes back to the cells, keeping the selection. Example: D 3 Enter + + -.",
            "              An invalid Δ is outlined in red and the operators do nothing.",
            "              Main keyboard or numpad, with table focus and no Ctrl or Alt modifier.",
            "              While editing a number, + and - enter signs as text; * / = do nothing.",
            "Mouse wheel over the grid  Scrolls the page until you click in the table. After a click,",
            "              adjust selected values by their displayed precision, until the pointer",
            "              leaves the table or focus moves elsewhere.",
            "Shift+wheel   Adjust by three steps. Ctrl+wheel moves up/down instead.",
            "              Wheel actions are ignored while editing.",
            "Shift+arrows  Extend the selection.",
            "Ctrl+A        Select all cells.",
            "Ctrl+Space    Toggle the current cell's selection.",
            "Ctrl+C        Copy the selected values (not the axis column) as tab-separated rows.",
            "Ctrl+V        Paste copied values with their top-left value in the selected cell;",
            "              values past the table edge are dropped. A single copied value fills",
            "              the whole selection. Also pastes from spreadsheets; read-only tables",
            "              only copy.",
            "Digits        Start replacing the selected cell; changes stay pending until accepted.",
            "F2 / double-click  Edit the existing number with its text selected.",
            "Backspace / Delete  Start an empty pending edit. Space does not start editing.",
            "Enter / Shift+Enter  Accept an edit and keep the same cell selected.",
            "Esc           Cancel a pending cell edit.",
            "After typing directly: arrows accept the edit and move to the neighboring cell.",
            "After F2: left/right move the text cursor; up/down accept and move between rows.",
            "Tab / Shift+Tab  Accept an edit and move to the next / previous value cell,",
            "                 wrapping between rows and skipping the axis column.",
            "Invalid numbers block Enter and cell navigation. Leaving focus accepts valid",
            "numbers and cancels invalid or empty input.",
            "Ctrl+Tab / Ctrl+Shift+Tab  Finish the edit and move focus out of the table.",
            "With multiple cells selected, digits immediately set the entire selection.",
            "Backspace removes the last typed digit; Esc ends entry without undoing changes.",
            "Period (.) or comma (,) increments by one precision step outside numeric entry;",
            "within a number either one enters the decimal point. Bulk entry always skips axis values.",
            "Typed numbers accept . or , as the decimal separator (2,5 is 2.5): cells, axis values,",
            "and Δ, in tables and curves.",
            "The active value cell's X and Y scale labels are softly highlighted.",
            "Shift+click extends a selection; Ctrl+click toggles a cell.",
            "",
            "The + − × ÷ = toolbar buttons apply Δ like the keys. Δ is remembered for each table. "
                    + "Arrow keys select cells; they do not change values.",
            "Rebin… moves the axis breakpoints and recalculates the values so the engine sees the "
                    + "same values; tables sharing an axis are re-binned too. It has no shortcut; in the "
                    + "dialog, Enter accepts and Esc cancels.",
            "Ctrl+Z  Undo the most recent change, on the Tuning and Gauges tabs and in pages opened in their",
            "        own window (detached or from Ctrl+K): a tune change, an edit of the Tuning gauge strip",
            "        (add, remove, move, resize, type, scale), or a gauge's right-click change on the Gauges tab.",
            "        The status line says what was undone, e.g. \"Undid: gauge moved\".",
            "Ctrl+Y / Ctrl+Shift+Z  Redo, most recently undone first. A new change ends what can be redone.",
            "The Undo / Redo buttons and Edit > Undo / Redo act on the tune only.",
            "Ctrl+W  Write the changed values to ECU RAM (same as the Write to ECU button), where Ctrl+Z works.",
            "        Only with ECU RAM write set to Manual (beside Write); in Auto every change is",
            "        written as you make it. Undo and Redo stay in the console until you write.",
            "While a table, curve or axis value is being typed, Ctrl+Z drops the typing like Esc",
            "and Ctrl+Y does nothing; the next Ctrl+Z undoes the tune. Typing in a setting's field",
            "is one undo step until you leave the field.",
            "In curve tables, type to replace a cell value, Enter to accept, or Esc to cancel "
                    + "an edit. Δ and + - * / = and D work as in tables, on the selected Y values; "
                    + "X breakpoints are left alone. To type a negative value, press F2 or double-click first.",
            "",
            "LOG VIEWER",
            "Ctrl+O  Open a data log (.mlg or .msl) while the Log Viewer tab has focus.",
            "        File > Open Data Log… and Binary Logging > View Last Log also open logs;",
            "        so does dropping a log file onto the tab.",
            "In the signal list: Space adds the selected signal to the active plot or removes it,",
            "Shift+Space adds it to a new plot. Click and Shift+click do the same.",
            "Mouse on the plots: wheel zooms around the pointer, drag selects a time range to zoom "
                    + "into, right-drag or Shift+wheel pans (a right-drag goes on past the edge of the plots), "
                    + "double-click shows the whole log.",
            "Hover a legend item or a Stats row to highlight its trace with markers at its visible min "
                    + "and max (a legend item also shows a card with max, min and average); click it to keep "
                    + "the highlight, click again to release it. With the pointer off the plots the legend "
                    + "shows each signal's visible min–max. Stats (toolbar) lists every plotted signal.",
            "Measure (toolbar): click a plot to place cursor A, then B; later clicks move the nearer one "
                    + "and dragging a flag moves it. The pill above the time axis shows both times and the time "
                    + "between them, the legend each signal's change (Δ), and statistics cover A–B. "
                    + "Esc (with the plots focused) or the plot ⋯ menu clears A and B.",
            "Keys on the plots (click them first to give them focus):",
            "Left / Right       Step the cursor one sample (Shift: 10 samples); the view follows it.",
            "Ctrl+Left / Right  Pan by half the visible time.",
            "+ / -              Zoom in / out around the cursor (main keyboard or numpad).",
            "Home / End         Cursor to the first / last sample.",
            "0                  Whole log.",
            "A / B              Put measurement cursor A or B at the cursor (turns Measure on).",
            "Esc                Clear A and B; pressed again, release the highlighted trace.",
            "                   After Show on timeline: back to the histogram or scatter plot first.",
            "The cursor set by keys stays until the mouse moves over the plots.",
            "Drag a signal or legend item onto a plot or onto + Add plot; drag a legend item back "
                    + "onto the list to remove it. Drag the gap between plots to resize them; "
                    + "double-click the gap to make all plots the same height.",
            "",
            "LOG VIEWER: HISTOGRAM",
            "Timeline / Histogram (toolbar) switches views. In the Histogram view a click on a signal in the "
                    + "list puts it on the highlighted axis (X, Y or Z); dragging it onto an axis works too.",
            "Keys on the table (click it first to give it focus):",
            "Arrow keys         Move the selected cell; Up is the next higher Y bin.",
            "Shift+arrows       Extend the selection to a block; Shift+click does the same.",
            "Enter              Show the selected cell on the timeline (as does a double-click):",
            "                   its stays are shaded and Previous / Next step through them.",
            "                   On the timeline, Esc goes back to the histogram (or scatter plot).",
            "Ctrl+C             Copy the selected cells (or the whole table), tab-separated, for a",
            "                   TunerStudio table; Ctrl+Shift+C copies them with their axis values.",
            "Ctrl+A             Select all cells.",
            "Esc                Clear the selection.",
            "Right-click the table for the same actions; click the legend to change the colours.",
            "",
            "LOG VIEWER: SCATTER",
            "Scatter (toolbar) shows every record as a point by X and Y, coloured by time spent, by Z or by when it "
                    + "was logged. Signals go on the axes as in the Histogram view; Recipes set up common plots "
                    + "(knock, lambda vs target). Layout: Side by side shows two plots together: the toolbar and the signal list act "
                    + "on the one last clicked (outlined).",
            "Mouse on the plot:",
            "Hover              The point's values in the status strip.",
            "Click / drag       Pick a point / select the points in a box.",
            "Double-click       A point: show it on the timeline. An empty spot: the whole plot.",
            "Wheel              Zoom around the pointer (Shift: X only, Ctrl: Y only); right-drag pans.",
            "Right-click        Show on timeline, zoom to the box, hide its points or keep only them.",
            "Keys on the plot (click it first to give it focus):",
            "Enter              Show the picked point or the box's points on the timeline.",
            "Esc                Clear the selection.",
            "0                  The whole plot.",
            "",
            "COMMAND INPUT",
            "Ctrl+Enter  Send the command text (each line is sent separately).",
            "In a single-line command field, Enter also sends the command and Up/Down "
                    + "browse command history. In a multiline field, Enter inserts a new line.",
            "",
            "AI TROUBLESHOOTING",
            "Enter       Send the typed message while the message field is focused (Ctrl+Enter too).",
            "            Available when sending is enabled (signed in, model selected,",
            "            no request in progress). Shift+Enter inserts a new line.",
            "Ctrl+V      In the message field: a copied picture or copied files are attached to the",
            "            next message; text pastes as usual. Dropping files on the conversation attaches them too.",
            "In the saved conversations list: Enter or a click opens the selected conversation;",
            "Delete or the bin on the row deletes it, after asking.",
            "",
            "TEXT SIZE (Lua Scripting, Messages, Device, AI Troubleshooting)",
            "Ctrl+wheel        Over the text: make it bigger or smaller.",
            "Ctrl++ / Ctrl+=   Bigger, with focus anywhere in the tab.",
            "Ctrl+-            Smaller.",
            "Ctrl+0            Normal size.",
            "Each tab keeps its own size. In the Lua editor Ctrl + numpad + / - fold and unfold code instead.",
            "",
            "LUA EDITOR",
            "Ctrl+Z  Undo a script edit.",
            "Ctrl+Y  Redo a script edit.",
            "Ctrl+Space  Show completion suggestions.",
            "These undo/redo operations affect the script, not tuning tables.",
            "Text fields also support standard Ctrl+A/C/X/V for select all/copy/cut/paste "
                    + "(typically Command instead of Ctrl on macOS).",
            "",
            "GAUGES",
            "F11  Show only the gauges on the whole screen, e.g. on a tablet during runs; F11 or Esc leaves.",
            "     A tap or mouse move shows the Exit full screen button in the top right corner.",
            "",
            "GAUGES: EDIT LAYOUT (FREE LAYOUT)",
            "Available after Edit Layout in Free mode; click a gauge to select it.",
            "Arrow keys    Move the selected gauge by 1% of the gauge area.",
            "Shift+arrows  Move the selected gauge by 5%.",
            "Delete / Backspace  Remove the selected gauge.",
            "Ctrl+C        Copy the selected gauge: its channel, style, scale and size.",
            "Ctrl+V        Paste the copied gauge beside the one copied; paste again for more copies.",
            "              The copy stays available after Done, until the Console closes.",
            "Ctrl+Z        Undo the last layout change (same as the Undo button).",
            "Ctrl+Y / Ctrl+Shift+Z  Redo (same as the Redo button).",
            "Esc           Finish editing (same as the Done button).",
            "Reset returns to the grid you started from and can itself be undone; "
                    + "the history starts over each time you arrange gauges.",
            "While arranging, Ctrl+Z / Ctrl+Y undo the layout only; right-click changes made before can no "
                    + "longer be undone, since arranging renumbers the gauges.",
            "Mouse: drag to move, drag the blue corner to resize, click the red cross to remove, "
                    + "right-click to bring to front, send to back, Duplicate, Copy, Paste or Save as "
                    + "template (Add gauge then offers it under Saved; Edit dashboard > Gauge templates "
                    + "renames or deletes); right-click an empty spot to Paste here.",
            "While moving or resizing, an edge within 6 px of another gauge's edge, a 10% guide or the area's "
                    + "edge lands on it and a blue line shows what it lined up with.",
            "Alt (held while dragging)  Move or resize freely, without snapping.",
            "",
            "CHARTS AND ENGINE SNIFFER",
            "Numpad + / -  Zoom in / out where chart zoom controls are available.",
            "Alt+X         Also zooms in.",
            "Left / Right  Previous / next captured chart page where paging is available.",
            "Focused controls such as tables or text fields can use these keys themselves.",
            "Alt+P pauses Engine Sniffer or message panels.",
            "Space    Pause / resume Engine Sniffer while its tab is shown (not while typing a command).",
            "On panels with the corresponding buttons: Alt+C clears "
                    + "and Alt+S saves an image. These actions depend on the active panel.",
            "",
            "MENUS AND DIALOGS",
            "Alt+F  File menu; then L loads a tune, S saves a tune, C creates a restore point,",
            "       R opens Restore Points (Esc closes it), X exits.",
            "Alt+A  Actions menu.",
            "Alt+B  Binary Logging menu.",
            "Alt+T  Tools menu; then M opens Messages, E opens Engine Sniffer.",
            "F1     Open this Shortcuts window from the main Console.",
            "Alt reveals underlined menu/button letters on platforms using Alt mnemonics.",
            "Tab / Shift+Tab moves between controls; Space activates a focused button.",
            "Mouse: drag a main tab (Gauges, Tuning, ...) along the tab row to move it; the order is kept.",
            "       Right-click a tab > Reset tab order restores the original order.",
            "In firmware selection, rollback, update-blocked and emergency-wipe dialogs, "
                    + "Esc cancels or closes. Esc or Alt+C closes this Shortcuts window.",
            "At the connection screen, Enter activates the Connect button.",
            "",
            "UPDATER AT LAUNCH",
            "Turn Caps Lock on before launching the updater to skip the automatic update "
                    + "check and launch the installed Console.");

    ShortcutsDialog(JFrame owner) {
        super(owner, "Shortcuts", Dialog.ModalityType.MODELESS);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        JTextArea text = new JTextArea(LEGEND, 28, 86);
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, text.getFont().getSize()));
        text.setMargin(new Insets(12, 12, 12, 12));
        text.setCaretPosition(0);
        text.getAccessibleContext().setAccessibleName("Keyboard shortcut reference");
        JScrollPane scroll = new JScrollPane(text, JScrollPane.VERTICAL_SCROLLBAR_ALWAYS,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        add(scroll, BorderLayout.CENTER);

        JButton close = new JButton("Close");
        close.setMnemonic(KeyEvent.VK_C);
        close.setToolTipText("Close this window (Esc or Alt+C)");
        close.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(close);
        add(buttons, BorderLayout.SOUTH);
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        pack();
        setLocationRelativeTo(owner);
    }
}
