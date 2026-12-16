package com.rusefi.ui;

import com.devexperts.logging.Logging;
import com.rusefi.io.can.HexUtil;
import com.rusefi.io.can.slcan.SlcanClient;
import com.opensr5.ini.DialogModel;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ConfigurationImage;
import com.opensr5.ini.field.EnumIniField;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.ScalarIniField;
import com.rusefi.ui.widgets.CommandIcon;
import com.rusefi.ui.widgets.JoinedButtons;
import com.rusefi.ui.widgets.ScaledIcon;
import com.rusefi.ui.widgets.StatusChip;
import com.rusefi.ui.widgets.ToolbarStrip;

import javax.swing.*;
import javax.swing.Timer;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;

import static com.devexperts.logging.Logging.getLogging;

/**
 * CAN sniffer tab around {@link SlcanClient}: scans serial ports for the rusEFI CAN sniffer
 * SLCAN channel (skipping the TunerStudio console port) and keeps reconnecting.
 * <p>
 * The toolbar [tag:console_theme] holds Record / Stop / Reset, the Listen bus checkboxes and, on the
 * right, status chips: amber while scanning, green once an SLCAN port is connected, red while
 * recording, plus the buffer size. Each Listen toggle switches both sniffer fields of one bus; a check
 * means on, an amber dash means the two fields disagree. Below, a card shows the last {@link #VISIBLE_FRAMES}
 * frames, newest first. 'Record' collects frames into an unlimited internal buffer showing
 * recording duration and buffer size, 'Stop' ends recording and offers a 'Save file as'
 * dialog, 'Reset' clears the buffer.
 * <p>
 * "Scanning for SLCAN port" mechanics: the constructor starts a daemon reader threadt
 * ({@link #readerLoop()}) which calls {@link SlcanClient#findAndConnect(Consumer)} -- that
 * enumerates all serial ports, opens each one, skips any port answering the TunerStudio
 * HELLO with a rusEFI signature (the primary console VCP), then probes the rest with the
 * SLCAN 'V' (version) command and opens the CAN channel (C/S6/O sequence) on the first
 * port that responds. While nothing is found the loop retries every {@link #RESCAN_PERIOD_MS};
 * once connected it blocks reading frame lines, using a periodic 'F' status write as a
 * liveness probe on a silent bus, and on any IOException drops back to scanning. The
 * connection state is published via the volatile {@link #connectedPort} (null while
 * scanning); a 250 ms Swing timer ({@link #refresh()}) renders it as the status text
 * ("Scanning for SLCAN port" vs "Connected to ...") in the connection chip.
 * <p>
 * Shown when the connected INI advertises CAN sniffing, or forced by 'show_slcan_sniffer'; construct lazily (the reader
 * thread starts scanning serial ports as soon as the tab is instantiated).
 *
 * @see com.rusefi.UiProperties#isSlcanSnifferEnabled()
 */
public class SlcanTab {
    private static final Logging log = getLogging(SlcanTab.class);

    private static final int VISIBLE_FRAMES = 30;
    private static final int READ_TIMEOUT_MS = 1000;
    // if the bus is silent for this long we poke the adapter to detect an unplugged port
    private static final int LIVENESS_POLL_PERIOD_MS = 3000;
    private static final int RESCAN_PERIOD_MS = 2000;

    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss.SSS");

    private final Object lock = new Object();
    private final List<FrameRecord> buffer = new ArrayList<>(); // unlimited recording buffer
    private final ArrayDeque<FrameRecord> lastFrames = new ArrayDeque<>(); // newest first

    private volatile boolean closed;
    private final Timer refreshTimer;
    private final Thread reader;
    private volatile boolean recording;
    private volatile long recordStartMs;
    private volatile String connectedPort; // null while disconnected

    private final JPanel content = new JPanel(new BorderLayout());
    final StatusChip connectionChip = new StatusChip();
    final StatusChip recordingChip = new StatusChip();
    final JLabel bufferLabel = new JLabel();
    private final JTextArea framesArea = new JTextArea();
    private static final String FRAMES_CARD = "frames";
    private static final String EMPTY_CARD = "empty";
    final JPanel framesOrMessage = new JPanel(new CardLayout());
    final JLabel messageTitle = new JLabel();
    private final JLabel messageText = new JLabel();
    private final JButton resetButton = new JButton("Reset", CommandIcon.RESET);
    final JButton recordButton = new JButton("Record", CommandIcon.RECORD);
    final JButton stopButton = new JButton("Stop", CommandIcon.STOP);
    private final Consumer<String> messageHandler;
    private final UIContext uiContext;
    private final List<Consumer<ConfigurationImage>> configImageListeners = new ArrayList<>();

    public SlcanTab(UIContext uiContext) {
        this(uiContext, null);
    }

    public SlcanTab(UIContext uiContext, Consumer<String> messageHandler) {
        this(uiContext, messageHandler, true);
    }

    // Lifecycle tests build the real controls without scanning hardware or starting the UI timer.
    SlcanTab(UIContext uiContext, Consumer<String> messageHandler, boolean startBackgroundWork) {
        this.uiContext = uiContext;
        this.messageHandler = messageHandler != null
            ? messageHandler
            : message -> JOptionPane.showMessageDialog(content, message, "SLCAN", JOptionPane.INFORMATION_MESSAGE);
        stopButton.setEnabled(false);
        resetButton.setToolTipText("Clear the recording buffer");

        framesArea.setEditable(false);
        framesArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        framesArea.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));

        content.add(createFramesCard(), BorderLayout.CENTER);
        content.add(createToolbar(), BorderLayout.NORTH);

        resetButton.addActionListener(e -> {
            synchronized (lock) {
                buffer.clear();
            }
            recordStartMs = System.currentTimeMillis();
        });
        recordButton.addActionListener(e -> {
            recordStartMs = System.currentTimeMillis();
            recording = true;
            recordButton.setEnabled(false);
            stopButton.setEnabled(true);
            refresh();
        });
        stopButton.addActionListener(e -> {
            recording = false;
            recordButton.setEnabled(true);
            stopButton.setEnabled(false);
            refresh();
            saveBuffer();
        });

        refreshTimer = new Timer(250, e -> refresh());

        reader = new Thread(this::readerLoop, "SLCAN tab reader");
        reader.setDaemon(true);
        if (startBackgroundWork) {
            refreshTimer.start();
            reader.start();
        }
    }

    /** Buttons and bus checkboxes on the left, status chips and buffer size on the right, like Knock Analyzer's toolbar. */
    private JComponent createToolbar() {
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, JoinedButtons.ROW_GAP, 0));
        left.setOpaque(false);
        left.add(new JoinedButtons(recordButton));
        left.add(new JoinedButtons(stopButton));
        left.add(new JoinedButtons(resetButton));
        JPanel busPanel = createBusPanel();
        if (busPanel != null) {
            left.add(Box.createHorizontalStrut(JoinedButtons.ROW_GAP));
            left.add(busPanel);
        }

        // a row that centres the chips vertically on the taller buttons, where FlowLayout would top-align them
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, JoinedButtons.ROW_GAP, 0) {
            @Override
            public void layoutContainer(Container target) {
                super.layoutContainer(target);
                for (Component child : target.getComponents()) {
                    child.setLocation(child.getX(), (target.getHeight() - child.getHeight()) / 2);
                }
            }
        });
        right.setOpaque(false);
        recordingChip.setVisible(false);
        bufferLabel.setForeground(UIManager.getColor("Console.Tuning.mutedForeground"));
        right.add(recordingChip);
        right.add(connectionChip);
        right.add(bufferLabel);

        JPanel toolbar = new ToolbarStrip(new BorderLayout());
        toolbar.setBorder(BorderFactory.createEmptyBorder(8, 0, 9, JoinedButtons.ROW_END_INSET - JoinedButtons.ROW_GAP));
        toolbar.add(left, BorderLayout.CENTER);
        toolbar.add(right, BorderLayout.EAST);
        refresh();
        return toolbar;
    }

    /** The last frames, or a message while there are none, on a card with a page margin like Knock Analyzer's plots. */
    private JComponent createFramesCard() {
        JScrollPane scroll = new JScrollPane(framesArea);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        framesOrMessage.setOpaque(false);
        framesOrMessage.add(scroll, FRAMES_CARD);
        framesOrMessage.add(createMessage(), EMPTY_CARD);

        JLabel hint = new JLabel("Last " + VISIBLE_FRAMES + ", newest first");
        hint.setForeground(UIManager.getColor("Console.Tuning.mutedForeground"));
        JPanel card = new JPanel(new BorderLayout());
        Color background = UIManager.getColor("Console.Card.background");
        card.setBackground(background != null ? background : Color.WHITE);
        framesArea.setBackground(card.getBackground());
        Color border = UIManager.getColor("Console.Card.borderColor");
        card.setBorder(BorderFactory.createLineBorder(border != null ? border : Color.LIGHT_GRAY));
        card.add(ToolbarStrip.header("Frames", hint, null), BorderLayout.NORTH);
        card.add(framesOrMessage, BorderLayout.CENTER);

        JPanel page = new JPanel(new BorderLayout());
        page.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        page.add(card, BorderLayout.CENTER);
        return page;
    }

    private JComponent createMessage() {
        Font base = UIManager.getFont("Label.font");
        if (base != null) {
            messageTitle.setFont(base.deriveFont(Font.BOLD, base.getSize2D() + 2));
        }
        messageText.setForeground(UIManager.getColor("Label.disabledForeground"));
        JPanel column = new JPanel(new GridBagLayout());
        column.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.insets = new Insets(0, 0, 12, 0);
        column.add(new JLabel(new ScaledIcon(CommandIcon.PLUG, 2.5)), c);
        c.insets = new Insets(0, 0, 6, 0);
        column.add(messageTitle, c);
        c.insets = new Insets(0, 0, 0, 0);
        column.add(messageText, c);
        return column;
    }

    private void showMessage(String title, String text) {
        messageTitle.setText(title);
        messageText.setText("<html><div style='text-align:center;width:420px'>" + text + "</div></html>");
    }

    public JPanel getContent() {
        return content;
    }

    /** Called on the EDT when this board's tab is removed. The reader closes its port in finally. */
    public void close() {
        closed = true;
        recording = false;
        refreshTimer.stop();
        reader.interrupt();
        for (Consumer<ConfigurationImage> listener : configImageListeners) {
            uiContext.removeConfigImageListener(listener);
        }
        configImageListeners.clear();
    }

    private void readerLoop() {
        while (!closed) {
            SlcanClient client = SlcanClient.findAndConnect(log::info);
            if (client == null) {
                try {
                    Thread.sleep(RESCAN_PERIOD_MS);
                } catch (InterruptedException e) {
                    return;
                }
                continue;
            }
            connectedPort = client.getPort();
            try {
                long lastActivity = System.currentTimeMillis();
                while (!closed) {
                    String line = client.readLine(READ_TIMEOUT_MS);
                    if (line == null) {
                        if (System.currentTimeMillis() - lastActivity > LIVENESS_POLL_PERIOD_MS) {
                            // frames-read timeout happens on a silent bus too, so a write is the
                            // real liveness signal: it throws if the port is gone. The Fxx response
                            // comes back as a non-frame line below and gets ignored.
                            client.pollStatus();
                            lastActivity = System.currentTimeMillis();
                        }
                        continue;
                    }
                    lastActivity = System.currentTimeMillis();
                    SlcanClient.Frame frame = SlcanClient.Frame.parse(line);
                    if (frame == null) {
                        continue;
                    }
                    onFrame(new FrameRecord(System.currentTimeMillis(), frame));
                }
            } catch (IOException e) {
                log.info(client.getPort() + ": disconnected: " + e);
            } finally {
                connectedPort = null;
                client.close();
            }
        }
    }

    void onFrame(FrameRecord record) {
        synchronized (lock) {
            lastFrames.addFirst(record);
            while (lastFrames.size() > VISIBLE_FRAMES) {
                lastFrames.removeLast();
            }
            if (recording) {
                buffer.add(record);
            }
        }
    }

    /**
     * Swing timer tick: status chips, buffer size, last-frames view.
     */
    void refresh() {
        String port = connectedPort;
        if (port != null) {
            connectionChip.show("Connected to " + port, StatusChip.Tone.GOOD);
        } else {
            connectionChip.show("Scanning for SLCAN port", StatusChip.Tone.WARNING);
        }

        int bufferSize;
        StringBuilder text = new StringBuilder();
        synchronized (lock) {
            bufferSize = buffer.size();
            for (FrameRecord record : lastFrames) {
                text.append(String.format("%s %s%n",
                    timeFormat.format(new Date(record.wallClockMs)), record.frame.decode()));
            }
        }

        recordingChip.setVisible(recording);
        if (recording) {
            long elapsed = (System.currentTimeMillis() - recordStartMs) / 1000;
            recordingChip.show(String.format("Recording %d:%02d", elapsed / 60, elapsed % 60), StatusChip.Tone.BAD);
        }
        bufferLabel.setText(String.format(java.util.Locale.ROOT, "%,d %s in buffer", bufferSize, bufferSize == 1 ? "frame" : "frames"));

        boolean empty = text.length() == 0;
        if (empty && port == null) {
            showMessage("Looking for the CAN sniffer adapter",
                "Every " + RESCAN_PERIOD_MS / 1000 + " seconds the console checks each serial port except the ECU's tuning port. "
                    + "Plug in an SLCAN adapter, or an ECU with CAN sniffing on, and frames show up here.");
        } else if (empty) {
            showMessage("Connected to " + port + ", no frames yet",
                "Frames show up here as soon as the bus carries traffic. Check the CAN wiring, and that Listen is on for the bus.");
        }
        ((CardLayout) framesOrMessage.getLayout()).show(framesOrMessage, empty ? EMPTY_CARD : FRAMES_CARD);

        String newText = text.toString();
        if (!newText.equals(framesArea.getText())) {
            framesArea.setText(newText);
            framesArea.setCaretPosition(0);
        }
    }

    private JPanel createBusPanel() {
        if (uiContext == null) {
            return null;
        }
        IniFileModel ini = uiContext.iniFileState.getIniFileModel();
        if (ini == null) {
            return null;
        }

        List<JToggleButton> toggles = new ArrayList<>();
        JPanel busPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, JoinedButtons.ROW_GAP, 0));
        busPanel.setOpaque(false);
        JLabel listen = new JLabel("Listen");
        listen.setForeground(UIManager.getColor("Console.Tuning.mutedForeground"));
        busPanel.add(listen);

        for (int i = 1; i <= 3; i++) {
            String dialogKey = "canHw" + i;
            DialogModel dialog = ini.getDialogs().get(dialogKey);
            if (dialog == null) {
                continue;
            }

            String busName = dialog.getUiName();
            String fieldName1 = "canSniffer" + i + "_listenOurs";
            String fieldName2 = "canSniffer" + i + "_read";

            // Verify the fields exist
            try {
                ini.getIniField(fieldName1);
                ini.getIniField(fieldName2);
            } catch (Exception e) {
                // Skip if not found
                continue;
            }

            JToggleButton cb = new JToggleButton(busName, new BusIcon());
            cb.setIconTextGap(6);
            // light accent tint for "on", like the mockup, instead of the toolbar's grey selected fill
            cb.putClientProperty(com.formdev.flatlaf.FlatClientProperties.STYLE,
                "toolbar.selectedBackground: $Console.Status.accent.background");

            Consumer<ConfigurationImage> listener = image -> updateCheckbox(cb, fieldName1, fieldName2, ini, image);
            configImageListeners.add(listener);
            uiContext.addConfigImageListener(listener);

            // Initial state
            ConfigurationImage image = uiContext.getCurrentConfigurationImage();
            if (image != null) {
                updateCheckbox(cb, fieldName1, fieldName2, ini, image);
            }

            cb.addActionListener(e -> {
                int newValue = cb.isSelected() ? 1 : 0;
                boolean applied = uiContext.getBinaryProtocol() != null && uiContext.applyTuneEdit(edited -> {
                    applyValue(edited, ini.getIniField(fieldName1), newValue);
                    applyValue(edited, ini.getIniField(fieldName2), newValue);
                });
                if (!applied) {
                    cb.setSelected(!cb.isSelected());
                }
            });

            toggles.add(cb);
        }
        if (toggles.isEmpty()) {
            return null;
        }
        busPanel.add(new JoinedButtons(toggles.toArray(new JToggleButton[0])));
        return busPanel;
    }

    private void updateCheckbox(JToggleButton cb, String field1, String field2, IniFileModel ini, ConfigurationImage image) {
        Double v1 = image.readNumericValue(ini.getIniField(field1));
        Double v2 = image.readNumericValue(ini.getIniField(field2));
        if (v1 == null || v2 == null) return;

        boolean b1 = v1 != 0;
        boolean b2 = v2 != 0;
        boolean mixed = b1 != b2;
        // a mixed bus shows as on with a dash; clicking switches both fields off
        cb.setSelected(b1 || b2);
        cb.putClientProperty(BusIcon.MIXED, mixed);
        cb.setToolTipText(mixed ? "Partly on: only one of " + field1 + " and " + field2 + " is set. Click to switch both off." : null);
        cb.repaint();
    }

    /** Check mark while a bus is on, an amber dash while its two fields disagree, blank while off (same width). */
    static final class BusIcon implements Icon {
        static final String MIXED = "slcan.bus.mixed";
        private static final int SIZE = 12;

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            AbstractButton button = (AbstractButton) c;
            if (!button.isSelected()) {
                return;
            }
            boolean mixed = Boolean.TRUE.equals(button.getClientProperty(MIXED));
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.translate(x, y);
                if (mixed) {
                    g2.setColor(themed("Console.Status.pending.dot", new Color(0xd97706)));
                    g2.drawLine(2, 6, 10, 6);
                } else {
                    g2.setColor(themed("Console.Status.accent.dot", new Color(0x2563eb)));
                    g2.drawPolyline(new int[]{2, 5, 10}, new int[]{6, 9, 3}, 3);
                }
            } finally {
                g2.dispose();
            }
        }

        private static Color themed(String key, Color fallback) {
            Color color = UIManager.getColor(key);
            return color != null ? color : fallback;
        }

        @Override
        public int getIconWidth() {
            return SIZE;
        }

        @Override
        public int getIconHeight() {
            return SIZE;
        }
    }

    private void applyValue(ConfigurationImage image, IniField field, int newValue) {
        if (field instanceof EnumIniField) {
            image.setBitValue((EnumIniField) field, newValue);
        } else if (field instanceof ScalarIniField) {
            ScalarIniField sf = (ScalarIniField) field;
            java.nio.ByteBuffer bb = image.getByteBuffer(sf.getOffset(), sf.getSize());
            sf.getType().writeRawValue(bb, newValue);
        }
    }

    private void saveBuffer() {
        List<FrameRecord> snapshot;
        synchronized (lock) {
            snapshot = new ArrayList<>(buffer);
        }
        if (snapshot.isEmpty()) {
            messageHandler.accept("Buffer is empty, nothing to save");
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Save file as");
        chooser.setSelectedFile(new File("slcan_" + new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date()) + ".txt"));
        if (chooser.showSaveDialog(content) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File file = chooser.getSelectedFile();
        try (PrintWriter writer = new PrintWriter(Files.newBufferedWriter(file.toPath(), StandardCharsets.US_ASCII))) {
            for (FrameRecord record : snapshot) {
                writer.println(formatCandump(record.wallClockMs, record.frame));
            }
        } catch (IOException e) {
            messageHandler.accept("Failed to save: " + e);
            return;
        }
        messageHandler.accept("Saved " + snapshot.size() + " frame(s) to " + file.getAbsolutePath());
    }

    static String formatCandump(long wallClockMs, SlcanClient.Frame frame) {
        String bus = frame.busIndex == null ? "canUnknown" : "can" + frame.busIndex;
        String payload = frame.rtr ? "R" + frame.dlc : HexUtil.asString(frame.data);
        String id = String.format(frame.extended ? "%08X" : "%03X", frame.id);
        return String.format(java.util.Locale.ROOT, "(%d.%06d) %s %s#%s",
                wallClockMs / 1000, (wallClockMs % 1000) * 1000, bus, id, payload);
    }

    static class FrameRecord {
        final long wallClockMs;
        final SlcanClient.Frame frame;

        FrameRecord(long wallClockMs, SlcanClient.Frame frame) {
            this.wallClockMs = wallClockMs;
            this.frame = frame;
        }
    }
}
