package com.rusefi.mcp;

import com.devexperts.logging.Logging;
import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageMetaVersion0_0;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.EnumIniField;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.sensor_logs.LoggingProfile;
import com.rusefi.sensor_logs.LoggingProfiles;
import com.rusefi.sensor_logs.SdLoggingProfile;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IniNotFoundException;
import com.rusefi.config.generated.Integration;
import com.rusefi.core.SensorCentral;
import com.rusefi.enums.SD_MODE;
import com.rusefi.core.MessagesCentral;
import com.rusefi.tune.xml.Msq;
import com.rusefi.sensor_logs.MlgTune;
import com.rusefi.ui.lua.LuaIncludeSyntax;
import com.rusefi.io.IoStream;
import com.rusefi.io.LinkManager;
import com.rusefi.io.UpdateOperationCallbacks;
import com.rusefi.util.TuneSnapshot;
import com.rusefi.io.UiLinkManagerHelper;
import com.rusefi.io.tcp.CanTcpProxy;
import com.rusefi.io.lua.LuaService;
import com.rusefi.maintenance.CalibrationsHelper;
import com.rusefi.maintenance.CalibrationsInfo;
import com.rusefi.maintenance.CalibrationsUpdater;
import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static com.devexperts.logging.Logging.getLogging;

/**
 * MCP (Model Context Protocol) server exposing rusEFI Lua tooling to an LLM client
 * (Claude Desktop, JetBrains AI Assistant, etc.) over stdio JSON-RPC.
 *
 * <p>This is a minimal hand-rolled MCP implementation (no external SDK) that covers:
 * <ul>
 *     <li><code>initialize</code></li>
 *     <li><code>tools/list</code></li>
 *     <li><code>tools/call</code> for: connect, ecu_info, set_lua, get_lua, lua_reset,
 *         send_command (alias: command), read_output_channel, read_messages,
 *         mount_to_ecu, mount_to_pc, sd_status, wait_for_sd_status, unmount_sd, sd_auto, format_sd,
 *         wait_for_message, read_tune, write_tune, start_data_logging, stop_data_logging, data_logging_status, import_ini_to_cache, download_bundle, update_firmware, reboot, reboot_to_blt — see
 *         java_console/mcp_ecu/README.md for the tool reference</li>
 *     <li><code>notifications/initialized</code></li>
 * </ul>
 *
 * <p>ECU access goes through {@link LuaService} which uses
 * {@link LinkManager#submit(Runnable)} so we never touch the wire from two threads at once.
 *
 * <p>ECU/Lua output is captured via a {@link MessagesCentral} listener — the same hook the
 * Swing {@code MessagesView} uses — into an in-memory ring buffer. Tools can pull recent
 * messages (<code>read_messages</code>) or block until a regex match
 * (<code>wait_for_message</code>) which is the typical way for an LLM to assert on
 * <code>print(...)</code> output from a candidate Lua script.
 *
 * <p>IMPORTANT: stdin/stdout are reserved for the MCP transport. All diagnostic logging
 * goes through {@link Logging} (to a file) and stderr; never to stdout.
 */
public class EcuMcpServer {
    private static final Logging log = getLogging(EcuMcpServer.class);

    private static final String PROTOCOL_VERSION = "2024-11-05";
    private static final String SERVER_NAME = "rusefi-ecu-mcp";
    private static final String SERVER_VERSION = "0.1.0";

    private final PrintStream out;
    private final BufferedReader in;
    private final JSONParser parser = new JSONParser();
    private final Object writeLock = new Object();

    /** Buffer of recent ECU messages (newest at tail). */
    private final Deque<EcuMessage> messageBuffer = new ArrayDeque<>();
    private final int messageBufferCapacity = 10_000;
    private final Object messageLock = new Object();
    /** Monotonic sequence number assigned to each message. */
    private long messageSeq = 0;

    /** Lazy-initialized link manager — created on first ECU-touching tool call. */
    private volatile LinkManager linkManager;
    private BinaryProtocol borrowedProtocol;
    private MessagesCentral.MessageListener messagesListener;
    private volatile boolean closed;
    private final Object connectLock = new Object();
    private final EcuDataLogger dataLogger = new EcuDataLogger();
    /**
     * Console output-channel polling is subscription based (#10171): the pull thread fetches only the byte ranges
     * of channels somebody subscribed to, and this headless process has no gauges. Holding a full-frame lease for
     * the lifetime of the connection restores the pre-#10171 behaviour - every channel of the .ini is polled, so
     * read_output_channel simply returns the latest value.
     */
    private SensorCentral.FullOutputLease fullOutputLease;

    /** CLI: optional fixed serial port; null => autodetect on first connect. */
    private final String forcedPort;
    private final Map<String, McpTool> extensionTools;

    public EcuMcpServer(String forcedPort) {
        this(forcedPort,
                new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)),
                new PrintStream(System.out, true, StandardCharsets.UTF_8));
    }

    /** Test-friendly constructor: caller supplies the transport streams. */
    public EcuMcpServer(String forcedPort, BufferedReader in, PrintStream out) {
        this(forcedPort, in, out, ServiceLoader.load(McpToolProvider.class));
    }

    EcuMcpServer(String forcedPort, BufferedReader in, PrintStream out,
                 Iterable<McpToolProvider> providers) {
        this.forcedPort = forcedPort;
        this.in = in;
        this.out = out;
        extensionTools = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        for (Object definition : (JSONArray) builtInToolsList().get("tools")) {
            names.add((String) ((JSONObject) definition).get("name"));
        }
        for (McpToolProvider provider : providers) {
            for (McpTool tool : provider.getTools()) {
                if (!names.add(tool.getName())) {
                    throw new IllegalArgumentException("Duplicate MCP tool name: " + tool.getName());
                }
                extensionTools.put(tool.getName(), tool);
            }
        }
    }

    /** Exposed for tests so they can drive the dispatch loop. */
    public void runForTests() throws Exception {
        run();
    }

    public static void main(String[] args) {
        String port = null;
        for (int i = 0; i < args.length; i++) {
            if ("--port".equals(args[i]) && i + 1 < args.length) {
                port = args[++i];
            } else if ("--help".equals(args[i]) || "-h".equals(args[i])) {
                System.err.println("Usage: EcuMcpServer [--port <serialPort>]");
                System.err.println("Speaks MCP (JSON-RPC 2.0) over stdio.");
                return;
            }
        }
        try {
            new EcuMcpServer(port).run();
        } catch (Throwable t) {
            log.error("MCP server fatal", t);
            System.err.println("MCP server fatal: " + t);
            System.exit(1);
        }
    }

    private void run() throws Exception {
        log.info("rusEFI ECU MCP server starting. forcedPort=" + forcedPort);
        installMessagesListener();

        try {
            String line;
            while ((line = in.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }
                try {
                    Object parsed = parser.parse(line);
                    if (parsed instanceof JSONObject) {
                        handleMessage((JSONObject) parsed);
                    }
                } catch (Throwable t) {
                    log.error("Failed to handle line: " + line, t);
                }
            }
        } finally {
            shutdown();
        }
        log.info("stdin closed, exiting");
    }

    /** Embedded mode borrows an already connected Console; it never discovers or owns a port. */
    EcuMcpServer(LinkManager linkManager, BinaryProtocol protocol) {
        // ConsoleEcuSession has its own read-only allowlist, never board extensions.
        this(null, null, null, Collections.emptyList());
        this.linkManager = linkManager;
        this.borrowedProtocol = protocol;
        installMessagesListener();
    }

    void shutdown() {
        closed = true;
        if (messagesListener != null) {
            MessagesCentral.getInstance().removeListener(messagesListener);
        }
        dataLogger.stop();
        LinkManager lm = linkManager;
        if (lm != null && borrowedProtocol == null) {
            try { lm.close(); } catch (Throwable ignored) {}
        }
        synchronized (connectLock) {
            if (fullOutputLease != null) {
                fullOutputLease.close();
                fullOutputLease = null;
            }
        }
    }

    // -----------------------------------------------------------------------------------
    // ECU message capture (mirrors what MessagesView does)
    // -----------------------------------------------------------------------------------

    private void installMessagesListener() {
        messagesListener = (clazz, message) -> {
            if (closed || (borrowedProtocol != null
                    && (linkManager.getBinaryProtocol() != borrowedProtocol || borrowedProtocol.isClosed()))) {
                return;
            }
            synchronized (messageLock) {
                long seq = ++messageSeq;
                messageBuffer.addLast(new EcuMessage(seq, System.currentTimeMillis(),
                        clazz != null ? clazz.getSimpleName() : "?", message));
                while (messageBuffer.size() > messageBufferCapacity)
                    messageBuffer.removeFirst();
                messageLock.notifyAll();
            }
        };
        MessagesCentral.getInstance().addListener(messagesListener);
    }

    private static final class EcuMessage {
        final long seq;
        final long timestamp;
        final String source;
        final String message;
        EcuMessage(long seq, long timestamp, String source, String message) {
            this.seq = seq;
            this.timestamp = timestamp;
            this.source = source;
            this.message = message;
        }
        @SuppressWarnings("unchecked")
        JSONObject toJson() {
            JSONObject o = new JSONObject();
            o.put("seq", seq);
            o.put("timestamp", timestamp);
            o.put("source", source);
            o.put("message", message);
            return o;
        }
    }

    // -----------------------------------------------------------------------------------
    // JSON-RPC dispatch
    // -----------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void handleMessage(JSONObject msg) {
        Object id = msg.get("id");
        String method = (String) msg.get("method");
        if (method == null) return; // response, ignore
        JSONObject params = (JSONObject) msg.get("params");

        try {
            switch (method) {
                case "initialize":
                    respond(id, initialize(params));
                    break;
                case "notifications/initialized":
                case "notifications/cancelled":
                    // no response for notifications
                    break;
                case "tools/list":
                    respond(id, toolsList());
                    break;
                case "tools/call":
                    respond(id, toolsCall(params));
                    break;
                case "ping":
                    respond(id, new JSONObject());
                    break;
                default:
                    if (id != null) error(id, -32601, "Method not found: " + method);
            }
        } catch (Throwable t) {
            log.error("Error handling " + method, t);
            if (id != null) error(id, -32603, t.toString());
        }
    }

    @SuppressWarnings("unchecked")
    private JSONObject initialize(JSONObject params) {
        JSONObject result = new JSONObject();
        result.put("protocolVersion", PROTOCOL_VERSION);
        JSONObject caps = new JSONObject();
        JSONObject tools = new JSONObject();
        tools.put("listChanged", false);
        caps.put("tools", tools);
        result.put("capabilities", caps);
        JSONObject info = new JSONObject();
        info.put("name", SERVER_NAME);
        info.put("version", SERVER_VERSION);
        result.put("serverInfo", info);
        return result;
    }

    // -----------------------------------------------------------------------------------
    // Tools
    // -----------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    JSONObject toolsList() {
        JSONObject result = builtInToolsList();
        JSONArray tools = (JSONArray) result.get("tools");
        for (McpTool tool : extensionTools.values()) {
            tools.add(tool.getDefinition());
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private static JSONObject builtInToolsList() {
        JSONArray tools = new JSONArray();
        tools.add(tool("connect",
                "Connect to the ECU (autodetect serial port unless --port was passed on startup). " +
                        "Most other tools call this implicitly. Returns 'connected' and the firmware 'signature'.",
                schemaObject(new String[][]{
                        {"port", "string", "Optional serial port name (e.g. /dev/ttyACM0, COM5); autodetect if omitted. " +
                                "Ignored if a connection is already active."}
                }, new String[]{}, false)));
        tools.add(tool("ecu_info",
                "Return signature + LUASCRIPT field metadata: 'luascript.offset' and 'luascript.maxSize' " +
                        "(script size budget in bytes; set_lua fails beyond it).",
                emptyObjectSchema()));
        tools.add(tool("read_dtc",
                "Read the ECU's retained diagnostic codes (past-codes.csv), oldest first, with SD persistence status.",
                emptyObjectSchema()));
        tools.add(tool("clear_dtc",
                "Clear retained diagnostic history. The ECU writes the change when it owns the SD card. " +
                        "Use read_dtc to check persistence. Active faults can recur.",
                emptyObjectSchema()));
        tools.add(tool("raise_dtc",
                "Developer test: record a numeric diagnostic code while the engine is stopped.",
                schemaObject(new String[][]{{"code", "integer", "Diagnostic code from 1 through 65535."}},
                        new String[]{"code"}, false)));
        tools.add(tool("set_lua",
                "Upload a Lua script to the ECU (write LUASCRIPT, burn flash, then luareset). " +
                        "Provide either 'script' (inline source) or 'path' (file on the MCP server host); " +
                        "'script' takes precedence if both are given. " +
                        "Returns success, bytesWritten, fieldSize, burnSucceeded and resetConfirmed. " +
                        "Success requires burn and reset acknowledgement; verify running Lua output separately.",
                schemaObject(new String[][]{
                        {"script", "string", "Inline Lua source. ASCII only — non-ASCII characters are not transmitted."},
                        {"path", "string", "Path to a .lua file on the MCP server host (not the client). " +
                                "'--include <file>' directives are expanded relative to the file's directory."},
                        {"timeoutMs", "integer", "Write, burn and reset timeout in ms. Default 120000."}
                }, new String[]{}, false)));
        tools.add(tool("get_lua",
                "Read the currently-flashed Lua script from the cached controller image. " +
                        "Returns 'script' and 'length'.",
                emptyObjectSchema()));
        tools.add(tool("lua_reset",
                "Send 'luareset' to restart the Lua VM on the ECU. " +
                        "'queued: true' means accepted into the command queue, not that the ECU executed it.",
                emptyObjectSchema()));
        tools.add(tool("send_command",
                "Send an arbitrary text command via the standard command queue " +
                        "(e.g. 'lua 1+2', 'rpm', 'help'). Fire-and-forget: any output arrives as ECU " +
                        "messages — read it back with read_messages or wait_for_message.",
                schemaObject(new String[][]{
                        {"command", "string", "Command text."}
                }, new String[]{"command"}, false)));
        tools.add(tool("command",
                "Alias for send_command. Sends arbitrary text to the standard command queue; " +
                        "output arrives as ECU messages.",
                schemaObject(new String[][]{
                        {"command", "string", "Command text."}
                }, new String[]{"command"}, false)));
        tools.add(tool("read_output_channel",
                "Read latest output-channel value by channel name from SensorCentral (this server keeps all " +
                        "output channels polled while connected). 'found: false' means unknown channel OR no " +
                        "data received yet — retry before concluding the name is wrong.",
                schemaObject(new String[][]{
                        {"name", "string", "Output-channel (gauge) name, case-insensitive, e.g. 'RPMValue'."}
                }, new String[]{"name"}, false)));
        tools.add(tool("convert_log_to_csv",
                "Convert a host-side binary MLVLG v2 or text TunerStudio MSL log to CSV. " +
                        "No ECU connection required. Stop recording before converting. " +
                        "Never overwrites an existing file. Returns success, path, inputFormat, recordCount and fieldCount.",
                schemaObject(new String[][]{
                        {"inputPath", "string", "Existing log file on the MCP server host."},
                        {"outputPath", "string", "New CSV path on the server host; parent must exist. " +
                                "Defaults to inputPath with its extension replaced by .csv."}
                }, new String[]{"inputPath"}, false)));
        tools.add(tool("extract_tune_from_log",
                "Extract the starting tune embedded in a host-side TunerStudio or rusEFI MLVLG v2 log " +
                        "to an MSQ file. No ECU connection or INI is needed. Preserves the original XML bytes. " +
                        "Fails if no tune is embedded, the information section is malformed, or output exists. " +
                        "Returns success, path and byteCount.",
                schemaObject(new String[][]{
                        {"inputPath", "string", "Existing .mlg log file on the MCP server host."},
                        {"outputPath", "string", "New MSQ path on the server host; parent must exist. " +
                                "Defaults to inputPath with its extension replaced by .msq."}
                }, new String[]{"inputPath"}, false)));
        tools.add(tool("capture_engine_sniffer",
                "Wait for the next Console Digital Sniffer chart and return parsed crank/cam, output and TDC events, " +
                        "microsecond timestamps, channel summaries and the raw chart. Uses current sniffer settings; " +
                        "does not change the tune or reset acquisition. A newly received chart may contain events " +
                        "collected before this call. This is a bounded snapshot, not continuous composite logging.",
                schemaObject(new String[][]{
                        {"timeoutMs", "integer", "Wait for a chart in ms, 1..120000. Default 10000; connection has a separate timeout."}
                }, new String[]{}, false)));
        tools.add(tool("start_data_logging",
                "Start recording ECU operating data to an MLG file on the MCP server host. " +
                        "Records all numeric/enum output channels at the connection polling rate. " +
                        "Fails if already recording or the file exists. Returns logging, path, format, " +
                        "sampleCount, channelCount, tunePath and tuneEmbedded. Embeds the starting tune " +
                        "and saves a daily MSQ snapshot by default. " +
                        "Poll data_logging_status for progress or write errors.",
                schemaObject(new String[][]{
                        {"path", "string", "New output .mlg file path; parent directory must exist. " +
                                "Omit to create a temporary rusefi_data_*.mlg file."},
                        {"saveTune", "boolean", "Default true: embed a fresh ECU tune in the log and save it beside the log as YYYY-MM-DD.msq " +
                                "(server local date). Reuse identical tunes; changed tunes get _1, _2, etc. " +
                                "False disables both embedded and separate tune snapshots."}
                }, new String[]{}, false)));
        for (String target : new String[]{"ecu", "pc"}) {
            tools.add(tool("mount_to_" + target,
                    "Mount the SD card to the " + target.toUpperCase(java.util.Locale.ROOT) +
                            " and wait for a fresh sdCardMode report. Requires firmware with sdCardMode. " +
                            "ECU mode permits logging/file access; PC mode exposes USB mass storage. " +
                            "Safely eject the PC drive before switching to ECU. A USB disconnect leaves " +
                            "completion unconfirmed; reconnect and read sdCardMode before retrying.",
                    schemaObject(new String[][]{
                            {"timeoutMs", "integer", "Command and mount confirmation timeout in ms, 1..120000. Default 20000."}
                    }, new String[]{}, false)));
        }
        tools.add(tool("get_sd_logging_profile", "Read the current SD logging tune, selected INI keys, " +
                "schema and full logging fallback. Applies to the next file. Independent of host logging.",
                emptyObjectSchema()));
        JSONObject profileSchema = schemaObject(new String[][]{
                {"profile", "string", "full, idle, trigger or custom. Full clears the selection."},
                {"channels", "array", "For custom only. INI output keys, e.g. MAPValue and VBatt. RPM and Time always log."},
                {"loggerMode", "string", "Optional mlg or off. Omit to preserve the current writer. Selecting fields alone does not start logging."},
                {"preview", "boolean", "True previews without writing. Default false applies, burns and verifies."}
        }, new String[]{"profile"}, false);
        JSONObject properties = (JSONObject) profileSchema.get("properties");
        ((JSONObject) properties.get("profile")).put("enum", Arrays.asList("full", "idle", "trigger", "custom"));
        ((JSONObject) properties.get("loggerMode")).put("enum", Arrays.asList("mlg", "off"));
        ((JSONObject) properties.get("channels")).put("minItems", 1);
        ((JSONObject) properties.get("channels")).put("items", Collections.singletonMap("type", "string"));
        tools.add(tool("set_sd_logging_profile", "Apply a Tuner preset or custom INI channel list to the SD card " +
                "logging tune. Burns to ECU unless preview=true. An open log keeps its original fields until the next file.",
                profileSchema));
        String[] sdTimeout = {"timeoutMs", "integer", "Total timeout in ms, 1..120000. Default 20000."};
        JSONObject sdSchema = schemaObject(new String[][]{sdTimeout}, new String[]{}, false);
        tools.add(tool("sd_status", "Read all nine SD channels from one fresh poll, including mode, " +
                "FatFS error and logger state names. Mode 4 persists after formatting.", sdSchema));
        String[][] filters = new String[SdCardMount.CHANNELS.size() + 2][];
        filters[0] = sdTimeout;
        filters[1] = new String[]{"mode", "string", "idle, ecu, pc, unmounted or formatting (mode 4)."};
        int index = 2;
        for (String channel : SdCardMount.CHANNELS) {
            filters[index++] = new String[]{channel, "integer", "Required raw value of " + channel + " (flags use 0 or 1)."};
        }
        tools.add(tool("wait_for_sd_status", "Wait until all supplied filters match one fresh SD report. " +
                "Supply at least one filter. Use sd_formating for active formatting.",
                schemaObject(filters, new String[]{}, false)));
        tools.add(tool("unmount_sd", "Unmount the SD card and check mode and filesystem result. " +
                "Safely eject the PC drive first. Reconnect and check sd_status on USB disconnect.", sdSchema));
        tools.add(tool("sd_auto", "Clear the SD ownership override and confirm automatic selection via sdinfo. " +
                "Safely eject the PC drive first if ownership may change.", sdSchema));
        tools.add(tool("format_sd", "Erase all data on the SD card. Safely eject the PC drive first. " +
                "Wait for format completion and check FatFS result. Never retry automatically.",
                schemaObject(new String[][]{sdTimeout, {"confirm", "boolean", "Must be true to erase the card."}},
                        new String[]{"confirm"}, false)));
        tools.add(tool("stop_data_logging",
                "Stop recording and close the MLG file. Safe to repeat; returns final recording status. " +
                        "Does not require an ECU connection.", emptyObjectSchema()));
        tools.add(tool("data_logging_status",
                "Return logging, path, tunePath, tuneEmbedded, format, sampleCount, channelCount and any recording error. " +
                        "Does not connect to the ECU. No samples arrive while disconnected; reconnecting " +
                        "stops the old recording. Server shutdown also closes the file.", emptyObjectSchema()));
        tools.add(tool("read_messages",
                "Return ECU messages from the in-memory ring buffer captured via MessagesCentral " +
                        "(this is the same stream the Swing MessagesView shows, including Lua print() output). " +
                        "Messages come oldest-first; when more than maxLines match, the newest are cut off — " +
                        "page forward by passing the last returned seq as sinceSeq. Also returns 'latestSeq', " +
                        "the newest captured sequence number.",
                schemaObject(new String[][]{
                        {"sinceSeq", "integer", "Only return messages with seq strictly greater than this. " +
                                "Use a previously returned seq/latestSeq to read incrementally."},
                        {"maxLines", "integer", "Maximum number of messages to return (oldest first). Default 200."},
                        {"sourceFilter", "string", "Optional substring filter on source class name (e.g. 'Lua')."}
                }, new String[]{}, false)));
        tools.add(tool("wait_for_message",
                "Block until an ECU message matches the given regex, or timeout. " +
                        "Returns the matching message (or success=false on timeout). " +
                        "Already-buffered messages are checked first, so a stale message can match — " +
                        "pass sinceSeq captured before triggering the action you are waiting on.",
                schemaObject(new String[][]{
                        {"regex", "string", "Java regex, find() semantics: succeeds if it matches anywhere " +
                                "inside the message text (source is not matched)."},
                        {"timeoutMs", "integer", "Wait timeout in ms. Default 10000."},
                        {"sinceSeq", "integer", "Only consider messages with seq strictly greater than this."}
                }, new String[]{"regex"}, false)));
        tools.add(tool("read_tune",
                "Read the complete tune (all calibration constants) from the ECU and save it as a " +
                        "TunerStudio-compatible .msq file on the MCP server host. The tune is built from " +
                        "the controller configuration image fetched over this connection plus the matching " +
                        ".ini definition. Returns 'path', 'constantCount', 'fileSize' and 'signature'. " +
                        "The file is XML and can be large — read it with file tools rather than inlining it.",
                schemaObject(new String[][]{
                        {"path", "string", "Output .msq file path on the MCP server host (not the client). " +
                                "Default: a temp file named rusefi_tune_*.msq."}
                }, new String[]{}, false)));
        tools.add(tool("write_tune",
                "Load a TunerStudio-compatible .msq file from the MCP server host, merge its compatible " +
                        "calibration fields into the connected ECU tune, write and burn changed pages, then " +
                        "read the ECU back and verify every resulting page. ECU-specific identity fields such " +
                        "as VIN are preserved. Returns 'changed', 'verified', 'failedFields', source/ECU " +
                        "signatures and file metadata.",
                schemaObject(new String[][]{
                        {"path", "string", "Existing input .msq file path on the MCP server host (not the client)."}
                }, new String[]{"path"}, false)));
        tools.add(tool("import_ini_to_cache",
                "Import a .ini file from the MCP server host into the rusEFI console's local .ini cache " +
                        "(~/.rusEFI/ini_database/<hash>.ini), keyed by the firmware signature hash. " +
                        "Subsequent connects for that signature resolve the .ini locally without any " +
                        "network download or user prompt — the same path the Swing manual-picker uses " +
                        "for custom boards or offline installs. The signature is read from the file's " +
                        "'signature' line unless an override is supplied. Overwrites any existing cached " +
                        "entry for the same hash. No ECU connection required. Returns success, path " +
                        "(the cached file) and signature.",
                schemaObject(new String[][]{
                        {"path", "string", "Existing .ini file path on the MCP server host (not the client)."},
                        {"signature", "string", "Optional firmware signature override " +
                                "(e.g. 'rusEFI master.2026.07.02.uaefi.2367417284'). " +
                                "By default the signature is read from the file's 'signature' line."}
                }, new String[]{"path"}, false)));
        tools.add(tool("download_bundle",
                "Download and extract a fresh autoupdate bundle on the MCP server host, without connecting " +
                        "to or flashing an ECU. Select a board, the universal updater, or both. The universal " +
                        "archive alone has no firmware; also specify board to add its SREC to the extracted " +
                        "universal bundle. Returns archive paths, bundleDirectory, srecPaths, and firmwarePath " +
                        "when there is one SREC (pass it to update_firmware). May take several minutes.",
                schemaObject(new String[][]{
                        {"board", "string", "Board target, e.g. proteus_f7 or uaefi. Required unless universal is true."},
                        {"universal", "boolean", "Download the universal updater bundle. Default false."},
                        {"branch", "string", "development (default), master (alias), or an LTS release such as lts-26."},
                        {"destination", "string", "New directory on the MCP server host; must not exist. Default: a temp directory."}
                }, new String[]{}, false)));
        tools.add(tool("update_firmware",
                "Update the connected ECU via OpenBLT and migrate its configuration using the console's " +
                        "backup/flash/restore flow. Requires running firmware over serial, PCAN, candleLight, SLCAN, or SocketCAN. " +
                        "Stops data logging. Backs up the tune before flashing; incompatible fields remain at " +
                        "firmware defaults and are reported in warnings/messages. Reconnects after the update. " +
                        "This synchronous operation may take several minutes.",
                schemaObject(new String[][]{
                        {"firmwarePath", "string", "Optional existing .srec firmware file on the MCP server host. " +
                                "Omit to use the bundle's firmware for the connected board."}
                }, new String[]{}, false)));
        tools.add(tool("reboot",
                "Reboot the ECU (send '" + Integration.CMD_REBOOT + "'). The serial link drops while the ECU " +
                        "restarts — reconnect (any ECU-touching tool reconnects implicitly) after a few seconds.",
                schemaObject(new String[][]{
                        {"port", "string", "Optional port (serial name, TCP port, SocketCAN, PCAN or slcan:<port>). " +
                                "With no active connection the command is sent straight to this port without " +
                                "reading the calibration image; ignored if a connection is already active."}
                }, new String[]{}, false)));
        tools.add(tool("reboot_to_blt",
                "Reboot the ECU into the OpenBLT bootloader (send '" + Integration.CMD_REBOOT_OPENBLT + "'). " +
                        "The firmware stops and the serial link drops; the ECU re-enumerates as an OpenBLT " +
                        "device for firmware update. Normal tools will not work until the ECU is power-cycled " +
                        "or new firmware is flashed.",
                schemaObject(new String[][]{
                        {"port", "string", "Optional port (serial name, TCP port, SocketCAN, PCAN or slcan:<port>). " +
                                "With no active connection the command is sent straight to this port without " +
                                "reading the calibration image; ignored if a connection is already active."}
                }, new String[]{}, false)));

        JSONObject result = new JSONObject();
        result.put("tools", tools);
        return result;
    }

    @SuppressWarnings("unchecked")
    JSONObject toolsCall(JSONObject params) throws Exception {
        String name = (String) params.get("name");
        JSONObject args = (JSONObject) params.getOrDefault("arguments", new JSONObject());
        JSONObject toolResult;
        try {
            switch (name) {
                case "connect":     toolResult = doConnect(args); break;
                case "ecu_info":    toolResult = doEcuInfo(); break;
                case "read_dtc":
                case "clear_dtc":
                case "raise_dtc":    toolResult = doDtc(name, args); break;
                case "set_lua":     toolResult = doSetLua(args); break;
                case "get_lua":     toolResult = doGetLua(); break;
                case "lua_reset":   toolResult = doLuaReset(); break;
                case "send_command":toolResult = doSendCommand(args); break;
                case "command":    toolResult = doSendCommand(args); break;
                case "read_output_channel": toolResult = doReadOutputChannel(args); break;
                case "get_sd_logging_profile": toolResult = sdProfile(null, null, false); break;
                case "set_sd_logging_profile":
                    if (args.containsKey("preview") && !(args.get("preview") instanceof Boolean)) {
                        return toolError("preview must be boolean");
                    }
                    if (args.containsKey("loggerMode") && !Arrays.asList("mlg", "off").contains(args.get("loggerMode"))) {
                        return toolError("loggerMode must be mlg or off");
                    }
                    toolResult = sdProfile(parseSdProfile(args), (String) args.get("loggerMode"), Boolean.TRUE.equals(args.get("preview")));
                    break;
                case "sd_status":
                case "wait_for_sd_status":
                case "unmount_sd":
                case "sd_auto":
                case "format_sd": toolResult = doSd(name, args); break;
                case "mount_to_ecu": toolResult = doMount(args, true); break;
                case "mount_to_pc": toolResult = doMount(args, false); break;
                case "convert_log_to_csv": toolResult = doConvertLogToCsv(args); break;
                case "extract_tune_from_log": toolResult = doExtractTuneFromLog(args); break;
                case "capture_engine_sniffer": toolResult = doCaptureEngineSniffer(args); break;
                case "start_data_logging": toolResult = doStartDataLogging(args); break;
                case "stop_data_logging": toolResult = dataLogger.stop(); break;
                case "data_logging_status": toolResult = dataLogger.status(); break;
                case "read_messages": toolResult = doReadMessages(args); break;
                case "wait_for_message": toolResult = doWaitForMessage(args); break;
                case "read_tune":   toolResult = doReadTune(args); break;
                case "write_tune":  toolResult = doWriteTune(args); break;
                case "import_ini_to_cache": toolResult = com.rusefi.mcp.tools.IniTools.importIniToCache(args); break;
                case "download_bundle": toolResult = new BundleDownloader().download(args); break;
                case "update_firmware": toolResult = doUpdateFirmware(args); break;
                case "reboot":      toolResult = doReboot(Integration.CMD_REBOOT, args); break;
                case "reboot_to_blt": toolResult = doReboot(Integration.CMD_REBOOT_OPENBLT, args); break;
                default:
                    McpTool extension = extensionTools.get(name);
                    if (extension == null || borrowedProtocol != null) {
                        return toolError("Unknown tool: " + name);
                    }
                    toolResult = extension.execute(this::extensionConnection, args);
                    break;
            }
        } catch (Throwable t) {
            log.error("Tool '" + name + "' failed", t);
            return toolError(t.toString());
        }
        return wrapToolResult(toolResult);
    }

    @SuppressWarnings("unchecked")
    private JSONObject doExtractTuneFromLog(JSONObject args) throws IOException {
        Object input = args.get("inputPath");
        Object output = args.get("outputPath");
        if (!(input instanceof String) || ((String) input).trim().isEmpty()) {
            throw new IllegalArgumentException("inputPath must be a non-empty string");
        }
        if (args.containsKey("outputPath") && (!(output instanceof String) || ((String) output).trim().isEmpty())) {
            throw new IllegalArgumentException("outputPath must be a non-empty string");
        }
        Path source = Paths.get((String) input);
        Path target = MlgTune.extract(source,
                output == null ? MlgTune.defaultOutput(source) : Paths.get((String) output));
        JSONObject result = new JSONObject();
        result.put("success", true);
        result.put("path", target.toString());
        result.put("byteCount", Files.size(target));
        return result;
    }

    @SuppressWarnings("unchecked")
    private JSONObject doConvertLogToCsv(JSONObject args) throws IOException {
        Object input = args.get("inputPath");
        Object output = args.get("outputPath");
        if (!(input instanceof String) || ((String) input).trim().isEmpty()) {
            throw new IllegalArgumentException("inputPath must be a non-empty string");
        }
        if (args.containsKey("outputPath") && (!(output instanceof String) || ((String) output).trim().isEmpty())) {
            throw new IllegalArgumentException("outputPath must be a non-empty string");
        }
        Path source = Paths.get((String) input);
        MslToCsv.Result conversion = MslToCsv.convert(source,
                output == null ? MslToCsv.defaultOutput(source) : Paths.get((String) output));
        JSONObject result = new JSONObject();
        result.put("success", true);
        result.put("path", conversion.path.toString());
        result.put("inputFormat", conversion.inputFormat);
        result.put("recordCount", conversion.recordCount);
        result.put("fieldCount", conversion.fieldCount);
        return result;
    }

    private JSONObject doUpdateFirmware(JSONObject args) throws Exception {
        Path firmware = args.containsKey("firmwarePath")
                ? EcuFirmwareUpdater.validateFirmwarePath(args.get("firmwarePath")) : null;
        LinkManager lm = ensureConnected(null);
        return new EcuFirmwareUpdater().update(lm, firmware, () -> dataLogger.stop());
    }

    private McpEcuConnection extensionConnection() throws Exception {
        if (closed) {
            throw new IOException("MCP server is closed");
        }
        LinkManager link = ensureConnected(null);
        return new McpEcuConnection(link, link.getBinaryProtocol(),
                () -> !closed && linkManager == link);
    }

    private LinkManager ensureConnected(String portOrNull) throws Exception {
        if (borrowedProtocol != null) {
            if (closed || linkManager.getBinaryProtocol() != borrowedProtocol || borrowedProtocol.isClosed()) {
                throw new IOException("Console connection changed. Start a new conversation.");
            }
            return linkManager;
        }
        LinkManager lm = linkManager;
        if (lm != null && lm.isActive()) return lm;
        synchronized (connectLock) {
            if (linkManager != null && linkManager.isActive()) return linkManager;
            // Never append a new connection's potentially different channel layout to an old file.
            dataLogger.stop();
            String port = portOrNull != null ? portOrNull : forcedPort;
            // subscribe to all output channels before the pull thread makes its first poll
            if (fullOutputLease == null) {
                fullOutputLease = SensorCentral.getInstance().acquireFullOutput();
            }
            linkManager = LuaService.connect(port, 60_000);
            return linkManager;
        }
    }

    @SuppressWarnings("unchecked")
    private JSONObject doConnect(JSONObject args) throws Exception {
        String port = (String) args.get("port");
        LinkManager lm = ensureConnected(port);
        JSONObject r = new JSONObject();
        r.put("connected", lm.isActive());
        BinaryProtocol bp = lm.getBinaryProtocol();
        if (bp != null) r.put("signature", String.valueOf(bp.signature));
        return r;
    }

    @SuppressWarnings("unchecked")
    private JSONObject doEcuInfo() throws Exception {
        LinkManager lm = ensureConnected(null);
        BinaryProtocol bp = lm.getBinaryProtocol();
        JSONObject r = new JSONObject();
        if (bp == null) {
            r.put("ready", false);
            return r;
        }
        r.put("ready", true);
        r.put("signature", String.valueOf(bp.signature));
        com.opensr5.ini.field.StringIniField f = LuaService.getLuaScriptField(bp);
        if (f != null) {
            JSONObject lua = new JSONObject();
            lua.put("offset", f.getOffset());
            lua.put("maxSize", f.getSize());
            r.put("luascript", lua);
        }
        return r;
    }

    @SuppressWarnings("unchecked")
    private JSONObject doSetLua(JSONObject args) throws Exception {
        String script = (String) args.get("script");
        String path = (String) args.get("path");
        long timeout = asLong(args.get("timeoutMs"), 120_000L);
        if (script == null && path == null)
            return errorBody("Provide 'script' or 'path'");
        if (script == null) {
            Path scriptPath = Paths.get(path);
            script = new String(Files.readAllBytes(scriptPath), StandardCharsets.US_ASCII);
            // If we have a path, we can support --include relative to that path
            script = LuaIncludeSyntax.reloadScript(script, name -> {
                try {
                    return new String(Files.readAllBytes(scriptPath.getParent().resolve(name)), StandardCharsets.US_ASCII);
                } catch (IOException e) {
                    throw new RuntimeException("Error reading included file [" + name + "]: " + e.getMessage());
                }
            });
        }

        LinkManager lm = ensureConnected(null);
        LuaService.LuaApplyResult r = LuaService.applyLuaScript(lm, script, timeout);
        JSONObject o = new JSONObject();
        o.put("success", r.success);
        if (!r.success) o.put("error", r.error);
        o.put("bytesWritten", r.bytesWritten);
        o.put("fieldSize", r.fieldSize);
        o.put("burnSucceeded", r.burnSucceeded);
        o.put("resetConfirmed", r.resetConfirmed);
        return o;
    }

    @SuppressWarnings("unchecked")
    private JSONObject doGetLua() throws Exception {
        LinkManager lm = ensureConnected(null);
        String script = LuaService.readLuaScript(lm);
        JSONObject o = new JSONObject();
        o.put("script", script);
        o.put("length", script.length());
        return o;
    }

    @SuppressWarnings("unchecked")
    private JSONObject doLuaReset() throws Exception {
        LinkManager lm = ensureConnected(null);
        LuaService.luaReset(lm);
        JSONObject o = new JSONObject();
        o.put("queued", true);
        return o;
    }

    @SuppressWarnings("unchecked")
    private JSONObject doSendCommand(JSONObject args) throws Exception {
        String cmd = (String) args.get("command");
        if (cmd == null) {
            return errorBody("'command' is required");
        }
        LinkManager lm = ensureConnected(null);
        LuaService.sendCommand(lm, cmd);
        JSONObject o = new JSONObject();
        o.put("queued", true);
        o.put("command", cmd);
        return o;
    }

    private JSONObject doStartDataLogging(JSONObject args) throws Exception {
        Object requestedPath = args.get("path");
        if (args.containsKey("path") && (!(requestedPath instanceof String)
                || ((String) requestedPath).trim().isEmpty())) {
            return errorBody("'path' must be a non-empty string");
        }
        Object saveTune = args.containsKey("saveTune") ? args.get("saveTune") : Boolean.TRUE;
        if (!(saveTune instanceof Boolean)) {
            return errorBody("'saveTune' must be a boolean");
        }
        LinkManager lm = ensureConnected(null);
        BinaryProtocol bp = lm.getBinaryProtocol();
        IniFileModel ini = bp == null ? null : bp.getIniFileNullable();
        if (ini == null) {
            return errorBody("No .ini model for this connection");
        }
        Msq tune = (Boolean) saveTune ? TuneSnapshot.read(lm, bp, ini) : null;
        return dataLogger.start(ini, requestedPath == null ? null : Paths.get((String) requestedPath), tune);
    }

    @SuppressWarnings("unchecked")
    private JSONObject doCaptureEngineSniffer(JSONObject args) throws Exception {
        long timeoutMs = asLong(args.get("timeoutMs"), 10_000);
        if (timeoutMs < 1 || timeoutMs > 120_000) {
            return errorBody("'timeoutMs' must be between 1 and 120000");
        }
        LinkManager lm = ensureConnected(null);
        String signature = String.valueOf(lm.getBinaryProtocol().signature);
        JSONObject result = EngineSnifferCapture.capture(lm, timeoutMs);
        result.put("signature", signature);
        return result;
    }

    private static LoggingProfile parseSdProfile(JSONObject args) {
        // Do not let a misspelled preview option turn a dry run into a burn.
        for (Object key : args.keySet()) {
            if (!Arrays.asList("profile", "channels", "loggerMode", "preview").contains(key)) {
                throw new IllegalArgumentException("Unknown SD logging profile argument: " + key);
            }
        }
        // Do not import or change the operator's local recording preferences.
        LoggingProfiles profiles = new LoggingProfiles(new Node(), null);
        Object name = args.get("profile");
        if ("custom".equals(name)) {
            Object keys = args.get("channels");
            if (!(keys instanceof List) || ((List<?>) keys).isEmpty()) {
                throw new IllegalArgumentException("custom requires a non-empty channels array");
            }
            LoggingProfile profile = profiles.create("SD");
            for (Object key : (List<?>) keys) {
                if (!(key instanceof String) || ((String) key).trim().isEmpty()) {
                    throw new IllegalArgumentException("channels must contain non-empty INI keys");
                }
                profile.add(((String) key).trim());
            }
            return profile;
        }
        LoggingProfile profile = name instanceof String ? profiles.get((String) name) : null;
        if (profile == null || args.containsKey("channels")) {
            throw new IllegalArgumentException("Choose full, idle, trigger or custom. Only custom accepts channels");
        }
        return profile;
    }

    private static ConfigurationImage readProfilePage(LinkManager link, BinaryProtocol bp, IniFileModel ini) throws Exception {
        FutureTask<ConfigurationImage> read = new FutureTask<>(() -> {
            String signature = BinaryProtocol.getSignature(bp.getStream());
            if (signature == null || !signature.equals(bp.signature)) {
                throw new IOException("Cannot confirm ECU identity. Reconnect before changing the profile.");
            }
            // All profile settings are on page zero. Keep the whole-page CRC check.
            return bp.readFullImageFromController(new ConfigurationImageMetaVersion0_0(
                    ini.getMetaInfo().getPageSize(0), signature)).getConfigurationImage();
        });
        link.submit(read);
        try {
            return read.get(60, TimeUnit.SECONDS);
        } finally {
            read.cancel(false);
        }
    }

    @SuppressWarnings("unchecked")
    private JSONObject sdProfile(LoggingProfile requested, String loggerMode, boolean preview) throws Exception {
        LinkManager link = ensureConnected(null);
        BinaryProtocol bp = link.getBinaryProtocol();
        IniFileModel ini = bp.getIniFileNullable();
        if (!SdLoggingProfile.supported(ini)) {
            return errorBody("SD logging profiles require matching firmware and INI with sdLogChannels and profile fields");
        }
        ConfigurationImage image = readProfilePage(link, bp, ini);
        if (image == null) return errorBody("Could not read or validate the main tune page.");
        EnumIniField writer = ini.getAllIniFields().get("sdLoggerMode") instanceof EnumIniField
                ? (EnumIniField) ini.getAllIniFields().get("sdLoggerMode") : null;
        SdLoggingProfile profile = new SdLoggingProfile(ini, requested == null
                ? new LoggingProfiles(new Node(), null).get(LoggingProfile.FULL_ID) : requested);
        JSONObject result = new JSONObject();
        if (requested != null) {
            ConfigurationImage target = image.clone();
            profile.apply(target);
            if (loggerMode != null) {
                String label = "mlg".equals(loggerMode) ? "Full MLG" : "Off";
                int ordinal = writer == null ? -1 : writer.getEnums().indexOf(label);
                if (ordinal < 0) {
                    return errorBody("Unsupported SD logger mode: " + label);
                }
                target.setBitValue(writer, ordinal);
            }
            boolean differs = !Arrays.equals(image.getContent(), target.getContent());
            result.put("preview", preview);
            result.put("estimate", profile.estimate());
            result.put("unavailable", profile.unavailableChannels());
            result.put("wouldChange", differs);
            if (!preview && requested.getKind() == LoggingProfile.Kind.CUSTOM && !profile.unavailableChannels().isEmpty()) {
                return errorBody("Unavailable SD channels: " + profile.unavailableChannels());
            }
            if (!preview && bp.isMainPageBurnPending()) {
                return errorBody("Changes in ECU RAM have no confirmed burn. Review the tune before applying a profile.");
            }
            if (!preview && differs) {
                if (bp.getControllerConfiguration() == null ||
                        !Arrays.equals(bp.getControllerConfiguration().getContent(), image.getContent())) {
                    return errorBody("Cached ECU tune differs from readback. Reconnect before changing the profile.");
                }
                TuneWriteCallbacks callbacks = new TuneWriteCallbacks();
                if (!CalibrationsUpdater.INSTANCE.updateCalibrations(bp, link, target, callbacks)) {
                    return errorBody("SD profile write or burn failed. " +
                            (callbacks.lastError == null ? "Check the tune before retrying." : callbacks.lastError));
                }
                ConfigurationImage actual = readProfilePage(link, bp, ini);
                if (actual == null || !Arrays.equals(target.getContent(), actual.getContent())) {
                    return errorBody("SD profile burn could not be verified. Read the tune before retrying.");
                }
            }
            result.put("changed", differs && !preview);
            result.put("verified", differs && !preview);
            image = target;
        }
        if (writer != null) {
            result.put("loggerMode", writer.getEnums().get(image.readNumericValue(writer).intValue()));
        }
        boolean enabled = profile.isEnabled(image);
        boolean mismatch = enabled && profile.storedSchemaId(image) != profile.schemaId();
        result.put("success", true);
        result.put("enabled", enabled);
        result.put("schemaId", profile.schemaId());
        result.put("storedSchemaId", profile.storedSchemaId(image));
        result.put("schemaMismatch", mismatch);
        result.put("effectiveProfile", enabled && !mismatch ? "selected" : "full");
        result.put("channels", profile.selectedChannels(image));
        return result;
    }

    private JSONObject doSd(String name, JSONObject args) throws Exception {
        Object timeout = args.containsKey("timeoutMs") ? args.get("timeoutMs") : 20_000L;
        if (!(timeout instanceof Number) || ((Number) timeout).doubleValue() != ((Number) timeout).longValue()
                || ((Number) timeout).longValue() < 1 || ((Number) timeout).longValue() > 120_000) {
            return errorBody("'timeoutMs' must be between 1 and 120000");
        }
        if ("format_sd".equals(name) && !Boolean.TRUE.equals(args.get("confirm"))) {
            return errorBody("format_sd erases the card and requires confirm=true");
        }
        if ("wait_for_sd_status".equals(name)) {
            String error = SdCardMount.validateWait(args);
            if (error != null) {
                return errorBody(error);
            }
        }
        LinkManager link = ensureConnected(null);
        SensorCentral sensors = SensorCentral.getInstance();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(((Number) timeout).longValue());
        switch (name) {
            case "sd_status": return SdCardMount.status(link, sensors, Collections.emptyMap(), deadline);
            case "wait_for_sd_status": return SdCardMount.status(link, sensors, args, deadline);
            case "unmount_sd": return SdCardMount.change(link, sensors, SD_MODE.SD_MODE_UNMOUNT, deadline);
            case "format_sd": return SdCardMount.change(link, sensors, SD_MODE.SD_MODE_FORMAT, deadline);
            case "sd_auto": return sdAuto(link, sensors, deadline);
            default: throw new IllegalArgumentException(name);
        }
    }

    @SuppressWarnings("unchecked")
    JSONObject sdAuto(LinkManager link, SensorCentral sensors, long deadline) throws Exception {
        JSONObject before = SdCardMount.status(link, sensors, Collections.emptyMap(), deadline);
        if (!Boolean.TRUE.equals(before.get("success"))) {
            return before;
        }
        if (!Double.valueOf(1).equals(before.get("sd_present"))) {
            return errorBody("No SD card present");
        }
        // Auto is an override policy. The current mode can remain unchanged.
        SdCardMount.send(link, Integration.TS_EXECUTE, BinaryProtocol.getTextCommandBytesOnlyText("sdmode auto"), deadline);
        JSONObject query = new JSONObject();
        synchronized (messageLock) {
            query.put("sinceSeq", messageSeq);
        }
        SdCardMount.send(link, Integration.TS_EXECUTE, BinaryProtocol.getTextCommandBytesOnlyText("sdinfo"), deadline);
        query.put("regex", "SD enabled=.* status=.* target mode=.* auto");
        query.put("timeoutMs", Math.max(0, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())));
        if (!Boolean.TRUE.equals(doWaitForMessage(query).get("success"))) {
            return errorBody("Automatic SD selection unconfirmed. Check the connection and sdinfo.");
        }
        JSONObject result = SdCardMount.status(link, sensors, Collections.emptyMap(), deadline);
        result.put("automatic", true);
        return result;
    }

    @SuppressWarnings("unchecked")
    private JSONObject doDtc(String tool, JSONObject args) throws Exception {
        int request = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
        String command;
        if ("raise_dtc".equals(tool)) {
            Object raw = args.get("code");
            if (args.size() != 1 || !(raw instanceof Number) || ((Number) raw).doubleValue() != ((Number) raw).intValue()
                    || ((Number) raw).intValue() < 1 || ((Number) raw).intValue() > 65535) {
                return errorBody("'code' must be an integer between 1 and 65535");
            }
            command = "dtc_raise " + ((Number) raw).intValue() + " " + request;
        } else {
            if (!args.isEmpty()) {
                return errorBody("No arguments expected");
            }
            command = ("read_dtc".equals(tool) ? "dtc_read " : "dtc_clear ") + request;
        }

        LinkManager link = ensureConnected(null);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        String prefix = "dtc " + request + " ";
        JSONObject query = new JSONObject();
        synchronized (messageLock) {
            query.put("sinceSeq", messageSeq);
        }
        boolean read = "read_dtc".equals(tool);
        query.put("regex", "^" + Pattern.quote(prefix) + (read ? "[01] [01] (?:[0-9a-fA-F]{12}){0,8}\\.$" : "(?:ok|rejected)$"));
        SdCardMount.send(link, Integration.TS_EXECUTE, BinaryProtocol.getTextCommandBytesOnlyText(command), deadline);
        query.put("timeoutMs", Math.max(0, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())));
        JSONObject response = doWaitForMessage(query);
        if (!Boolean.TRUE.equals(response.get("success"))) {
            return errorBody("No DTC response. Check that the connected firmware supports DTC commands.");
        }
        String message = (String) ((JSONObject) response.get("match")).get("message");
        String reply = message.substring(prefix.length());
        if ("rejected".equals(reply)) {
            return errorBody("ECU rejected the test code. The engine must be stopped.");
        }
        JSONObject result = new JSONObject();
        result.put("success", true);
        if (read) {
            JSONArray codes = new JSONArray();
            for (int i = 4; i < reply.length() - 1; i += 12) {
                JSONObject entry = new JSONObject();
                entry.put("code", Integer.parseInt(reply.substring(i, i + 4), 16));
                long timestamp = Long.parseLong(reply.substring(i + 4, i + 12), 16);
                entry.put("firstSeenUnixSeconds", timestamp == 0 ? null : timestamp);
                codes.add(entry);
            }
            result.put("codes", codes);
            result.put("historyReady", reply.charAt(0) == '1');
            result.put("persistencePending", reply.charAt(2) == '1');
        }
        return result;
    }

    private JSONObject doMount(JSONObject args, boolean toEcu) throws Exception {
        long timeoutMs = asLong(args.get("timeoutMs"), 20_000);
        if (timeoutMs < 1 || timeoutMs > 120_000) {
            return errorBody("'timeoutMs' must be between 1 and 120000");
        }
        return SdCardMount.mount(ensureConnected(null), SensorCentral.getInstance(), toEcu, timeoutMs);
    }

    @SuppressWarnings("unchecked")
    private JSONObject doReadTune(JSONObject args) throws Exception {
        String path = (String) args.get("path");

        LinkManager lm = ensureConnected(null);
        BinaryProtocol bp = lm.getBinaryProtocol();
        if (bp == null)
            return errorBody("Binary protocol not established yet");
        IniFileModel ini = bp.getIniFileNullable();
        if (ini == null)
            return errorBody("No .ini model for this connection");

        Msq tune = TuneSnapshot.read(lm, bp, ini);
        File outputFile = path != null ? new File(path) : File.createTempFile("rusefi_tune_", ".msq");
        tune.writeXmlFile(outputFile.getAbsolutePath());

        JSONObject o = new JSONObject();
        o.put("success", true);
        o.put("path", outputFile.getAbsolutePath());
        o.put("constantCount", (long) tune.getConstantsAsMap().size());
        o.put("fileSize", outputFile.length());
        o.put("signature", String.valueOf(bp.signature));
        return o;
    }

    @SuppressWarnings("unchecked")
    private JSONObject doWriteTune(JSONObject args) throws Exception {
        Object requestedPath = args.get("path");
        if (!(requestedPath instanceof String) || ((String) requestedPath).trim().isEmpty()) {
            return errorBody("'path' must be a non-empty string");
        }

        Path input = Paths.get((String) requestedPath).toAbsolutePath();
        if (!Files.isRegularFile(input)) {
            return errorBody("Tune path is not an existing regular file: " + input);
        }

        Msq sourceTune = Msq.readTune(input.toString());
        String sourceSignature = sourceTune.getVersionInfo() == null
                ? null : sourceTune.getVersionInfo().getSignature();
        if (sourceSignature == null || sourceSignature.trim().isEmpty()) {
            return errorBody("Tune does not contain a firmware signature: " + input);
        }

        LinkManager lm = ensureConnected(null);
        BinaryProtocol bp = lm.getBinaryProtocol();
        if (bp == null) {
            return errorBody("Binary protocol not established yet");
        }
        IniFileModel targetIni = bp.getIniFileNullable();
        if (targetIni == null) {
            return errorBody("No .ini model for this connection");
        }
        IniFileModel sourceIni;
        if (sourceSignature.equals(targetIni.getSignature())) {
            sourceIni = targetIni;
        } else {
            try {
                sourceIni = BinaryProtocol.iniFileProvider.provide(sourceSignature);
            } catch (IniNotFoundException e) {
                return errorBody("No .ini available for tune signature '" + sourceSignature + "': " + e.getMessage());
            }
        }

        TuneWriteCallbacks callbacks = new TuneWriteCallbacks();
        Optional<CalibrationsInfo> current = readCalibrations(lm, bp, callbacks);
        if (!current.isPresent()) {
            return tuneWriteFailure("Failed to read the current ECU tune", input, sourceTune,
                    sourceSignature, bp, callbacks, Collections.emptyList(), false);
        }

        CalibrationsHelper.MergeResult merge = CalibrationsHelper.mergeCalibrationsWithPartialFailure(
                sourceIni, sourceTune, current.get(), callbacks,
                Collections.singleton("vinNumber"));
        boolean changed = merge.mergedCalibrations.isPresent();
        CalibrationsInfo expected = merge.mergedCalibrations.orElse(current.get());

        if (changed && !CalibrationsUpdater.INSTANCE.updateCalibrations(
                bp, lm, expected, callbacks)) {
            return tuneWriteFailure("Failed to write or burn the merged tune", input, sourceTune,
                    sourceSignature, bp, callbacks, merge.failedFields, true);
        }

        Optional<CalibrationsInfo> reread = readCalibrations(lm, bp, callbacks);
        boolean verified = reread.isPresent() && sameCalibrationPages(expected, reread.get());
        if (!verified) {
            return tuneWriteFailure("ECU tune readback did not match the requested result", input, sourceTune,
                    sourceSignature, bp, callbacks, merge.failedFields, changed);
        }

        JSONObject result = tuneWriteBase(input, sourceTune, sourceSignature, bp, callbacks, merge.failedFields);
        result.put("success", true);
        result.put("changed", changed);
        result.put("verified", true);
        return result;
    }

    private static Optional<CalibrationsInfo> readCalibrations(
            LinkManager lm, BinaryProtocol bp, UpdateOperationCallbacks callbacks) throws Exception {
        FutureTask<Optional<CalibrationsInfo>> read = new FutureTask<>(
                () -> CalibrationsHelper.readCurrentCalibrations(bp, callbacks));
        lm.submit(read);
        try {
            return read.get(60, TimeUnit.SECONDS);
        } finally {
            // Do not interrupt an in-flight wire transaction if the caller is cancelled/times out.
            read.cancel(false);
        }
    }

    private static boolean sameCalibrationPages(CalibrationsInfo expected, CalibrationsInfo actual) {
        if (!expected.getPages().keySet().equals(actual.getPages().keySet())) {
            return false;
        }
        for (Map.Entry<Integer, com.opensr5.ConfigurationImageWithMeta> page : expected.getPages().entrySet()) {
            com.opensr5.ConfigurationImageWithMeta actualPage = actual.getPage(page.getKey());
            if (actualPage == null || !Arrays.equals(
                    page.getValue().getConfigurationImage().getContent(),
                    actualPage.getConfigurationImage().getContent())) {
                return false;
            }
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private static JSONObject tuneWriteFailure(String error, Path input, Msq tune, String sourceSignature,
                                               BinaryProtocol bp, TuneWriteCallbacks callbacks,
                                               List<String> failedFields, boolean changed) {
        JSONObject result = tuneWriteBase(input, tune, sourceSignature, bp, callbacks, failedFields);
        result.put("success", false);
        result.put("changed", changed);
        result.put("verified", false);
        result.put("error", callbacks.lastError == null ? error : error + ": " + callbacks.lastError);
        return result;
    }

    @SuppressWarnings("unchecked")
    private static JSONObject tuneWriteBase(Path input, Msq tune, String sourceSignature,
                                            BinaryProtocol bp, TuneWriteCallbacks callbacks,
                                            List<String> failedFields) {
        JSONObject result = new JSONObject();
        result.put("path", input.toString());
        result.put("constantCount", (long) tune.getConstantsAsMap().size());
        try {
            result.put("fileSize", Files.size(input));
        } catch (IOException ignored) {
            // The input was already parsed successfully; metadata failure must not hide the write result.
        }
        result.put("sourceSignature", sourceSignature);
        result.put("ecuSignature", String.valueOf(bp.signature));
        JSONArray failed = new JSONArray();
        failed.addAll(failedFields);
        result.put("failedFields", failed);
        JSONArray warnings = new JSONArray();
        warnings.addAll(callbacks.warnings);
        result.put("warnings", warnings);
        return result;
    }

    private static final class TuneWriteCallbacks implements UpdateOperationCallbacks {
        private final java.util.ArrayList<String> warnings = new java.util.ArrayList<>();
        private String lastError;

        @Override
        public void log(String message, boolean breakLineOnTextArea, boolean sendToLogger) {
            log.info("write_tune: " + message);
            String upper = message.toUpperCase(Locale.ROOT);
            if (upper.contains("WARNING")) {
                warnings.add(message);
            }
            if (upper.contains("ERROR") || (lastError == null && upper.contains("FAILED"))) {
                lastError = message;
            }
        }

        @Override public void done() { }
        @Override public void warning() { }
        @Override public void error() { }
        @Override public void clear() { }
    }

    private static void sendCommandWithoutSession(String port, String command) throws IOException {
        IoStream stream = LinkManager.isCanPort(port) ? CanTcpProxy.openCanStream(port) : UiLinkManagerHelper.open(port);
        if (stream == null) {
            throw new IOException("Error opening " + port);
        }
        try {
            // On CAN the reader thread answers ISO-TP flow control for the multi-frame command.
            stream.setInputListener(freshData -> { });
            stream.sendPacket(BinaryProtocol.getTextCommandBytes(command));
            // Let the command leave the adapter before the port closes.
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        } finally {
            stream.close();
        }
    }

    @SuppressWarnings("unchecked")
    private JSONObject doReboot(String command, JSONObject args) throws Exception {
        JSONObject o = new JSONObject();
        String port = (String) args.get("port");
        LinkManager live = linkManager;
        boolean hasSession = borrowedProtocol != null || (live != null && live.isActive());
        if (!hasSession && port != null) {
            // A reboot needs no calibration image, and a full connect that fails part way would
            // keep the reboot from ever being sent. With an explicit port and no session, send
            // the command over a bare stream, whatever the transport.
            sendCommandWithoutSession(port, command);
            o.put("withoutSession", true);
        } else {
            LuaService.sendCommand(ensureConnected(null), command);
        }
        o.put("queued", true);
        o.put("command", command);
        o.put("note", "serial link will drop while the ECU restarts");
        return o;
    }

    @SuppressWarnings("unchecked")
    private JSONObject doReadOutputChannel(JSONObject args) throws Exception {
        String name = (String) args.get("name");
        if (name == null || name.isEmpty()) {
            return errorBody("'name' is required");
        }

        // ensureConnected() holds a full-output lease, so every channel of the .ini is being polled
        ensureConnected(null);
        double value = SensorCentral.getInstance().getValue(name);
        return outputChannelResult(name, value);
    }

    @SuppressWarnings("unchecked")
    static JSONObject outputChannelResult(String name, double value) {
        JSONObject o = new JSONObject();
        o.put("name", name);
        o.put("found", !Double.isNaN(value));
        if (!Double.isNaN(value)) {
            o.put("value", value);
        } else {
            o.put("error", "Output channel not found or no data yet");
        }
        return o;
    }

    @SuppressWarnings("unchecked")
    private JSONObject doReadMessages(JSONObject args) {
        long sinceSeq = asLong(args.get("sinceSeq"), -1L);
        int maxLines = (int) asLong(args.get("maxLines"), 200L);
        String sourceFilter = (String) args.get("sourceFilter");

        JSONArray arr = new JSONArray();
        long latestSeq;
        synchronized (messageLock) {
            latestSeq = messageSeq;
            for (EcuMessage m : messageBuffer) {
                if (m.seq <= sinceSeq) continue;
                if (sourceFilter != null && !m.source.contains(sourceFilter)) continue;
                arr.add(m.toJson());
                if (arr.size() >= maxLines) break;
            }
        }
        JSONObject o = new JSONObject();
        o.put("messages", arr);
        o.put("latestSeq", latestSeq);
        return o;
    }

    @SuppressWarnings("unchecked")
    private JSONObject doWaitForMessage(JSONObject args) throws InterruptedException {
        String regex = (String) args.get("regex");
        if (regex == null) return errorBody("'regex' is required");
        long timeout = asLong(args.get("timeoutMs"), 10_000L);
        long sinceSeq = asLong(args.get("sinceSeq"), -1L);
        Pattern p = Pattern.compile(regex);

        long deadline = System.currentTimeMillis() + timeout;
        synchronized (messageLock) {
            while (true) {
                for (EcuMessage m : messageBuffer) {
                    if (m.seq <= sinceSeq) continue;
                    if (p.matcher(m.message).find()) {
                        JSONObject o = new JSONObject();
                        o.put("success", true);
                        o.put("match", m.toJson());
                        return o;
                    }
                }
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    JSONObject o = new JSONObject();
                    o.put("success", false);
                    o.put("error", "timeout");
                    o.put("latestSeq", messageSeq);
                    return o;
                }
                messageLock.wait(remaining);
            }
        }
    }

    // -----------------------------------------------------------------------------------
    // Schema + response helpers
    // -----------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static JSONObject tool(String name, String description, JSONObject inputSchema) {
        JSONObject t = new JSONObject();
        t.put("name", name);
        t.put("description", description);
        t.put("inputSchema", inputSchema);
        return t;
    }

    @SuppressWarnings("unchecked")
    private static JSONObject schemaObject(String[][] props, String[] required, boolean additional) {
        JSONObject schema = new JSONObject();
        schema.put("type", "object");
        JSONObject properties = new JSONObject();
        for (String[] p : props) {
            JSONObject ps = new JSONObject();
            ps.put("type", p[1]);
            ps.put("description", p[2]);
            properties.put(p[0], ps);
        }
        schema.put("properties", properties);
        if (required.length > 0) {
            JSONArray req = new JSONArray();
            req.addAll(Arrays.asList(required));
            schema.put("required", req);
        }
        schema.put("additionalProperties", additional);
        return schema;
    }

    private static JSONObject emptyObjectSchema() {
        return schemaObject(new String[0][], new String[0], false);
    }

    @SuppressWarnings("unchecked")
    private static JSONObject wrapToolResult(JSONObject body) {
        // MCP tools/call result envelope: { content: [ { type: "text", text: "..." } ], isError: bool }
        JSONObject envelope = new JSONObject();
        JSONArray content = new JSONArray();
        JSONObject part = new JSONObject();
        part.put("type", "text");
        part.put("text", body.toJSONString());
        content.add(part);
        envelope.put("content", content);
        envelope.put("isError", Boolean.FALSE.equals(body.get("success")) && body.containsKey("error"));
        // also include the structured body for clients that prefer it
        envelope.put("structuredContent", body);
        return envelope;
    }

    @SuppressWarnings("unchecked")
    private static JSONObject toolError(String message) {
        JSONObject body = new JSONObject();
        body.put("success", false);
        body.put("error", message);
        return wrapToolResult(body);
    }

    @SuppressWarnings("unchecked")
    private static JSONObject errorBody(String message) {
        JSONObject o = new JSONObject();
        o.put("success", false);
        o.put("error", message);
        return o;
    }

    private static long asLong(Object o, long defaultValue) {
        if (o == null) return defaultValue;
        if (o instanceof Number) return ((Number) o).longValue();
        try { return Long.parseLong(o.toString()); } catch (Exception ignored) { return defaultValue; }
    }

    @SuppressWarnings("unchecked")
    private void respond(Object id, Object result) {
        JSONObject resp = new JSONObject();
        resp.put("jsonrpc", "2.0");
        resp.put("id", id);
        resp.put("result", result);
        writeLine(resp.toJSONString());
    }

    @SuppressWarnings("unchecked")
    private void error(Object id, int code, String message) {
        JSONObject resp = new JSONObject();
        resp.put("jsonrpc", "2.0");
        resp.put("id", id);
        JSONObject err = new JSONObject();
        err.put("code", code);
        err.put("message", message);
        resp.put("error", err);
        writeLine(resp.toJSONString());
    }

    private void writeLine(String line) {
        synchronized (writeLock) {
            out.println(line);
            out.flush();
        }
    }
}
