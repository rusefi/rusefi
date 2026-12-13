package com.rusefi.ui.mcp;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;

/**
 * [tag:mcp_mode] Shown in place of the tabs while the Console leaves the ECU to an MCP client: what
 * to add to that client, and the way back to tuning.
 */
public final class McpModePanel extends JPanel {
    static final String TITLE_TEXT = "MCP mode";
    static final String READY_TEXT = "The ECU is free. Add this server to your MCP client (Claude, Cursor, ...) and start it there:";
    static final String COPY_TEXT = "Copy";
    static final String BACK_TEXT = "Leave MCP mode and return to tuning";

    private final JLabel status = new JLabel(" ");
    private final JTextArea config = new JTextArea(12, 60);
    private final JButton copy = new JButton(COPY_TEXT);
    private final JButton back = new JButton(BACK_TEXT);

    public McpModePanel(String port, Runnable onBack) {
        super(new GridBagLayout());
        JPanel column = new JPanel();
        column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));
        JLabel title = new JLabel(TITLE_TEXT);
        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() * 1.6f));
        JLabel ecu = new JLabel("ECU on " + port);
        JLabel exclusive = new JLabel("Close the MCP client's connection before returning: the ECU has one owner at a time.");
        config.setEditable(false);
        config.setFont(new Font(Font.MONOSPACED, Font.PLAIN, config.getFont().getSize()));
        JScrollPane scroll = new JScrollPane(config);
        copy.setEnabled(false);
        copy.addActionListener(e ->
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(config.getText()), null));
        back.addActionListener(e -> {
            back.setEnabled(false);
            onBack.run();
        });
        for (JComponent line : new JComponent[]{title, ecu, status, scroll, copy, exclusive, back}) {
            line.setAlignmentX(Component.CENTER_ALIGNMENT);
            column.add(line);
            column.add(Box.createVerticalStrut(line == title || line == ecu || line == copy ? 16 : 6));
        }
        add(column);
    }

    public void showProgress(String message) {
        status.setText(message);
    }

    public void showReady(String clientConfig) {
        status.setText(READY_TEXT);
        config.setText(clientConfig);
        config.setCaretPosition(0);
        copy.setEnabled(true);
    }

    String getConfigTextForUnitTest() {
        return config.getText();
    }

    JButton getBackButtonForUnitTest() {
        return back;
    }
}
