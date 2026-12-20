package com.rusefi.mcp;

import com.opensr5.ini.IniFileModel;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.generated.Integration;
import com.rusefi.config.generated.VariableRegistryValues;
import com.rusefi.core.ISensorHolder;
import com.rusefi.core.OutputChannelSnapshot;
import com.rusefi.core.SensorCentral;
import com.rusefi.enums.SD_MODE;
import com.rusefi.enums.sd_log_state_e;
import com.rusefi.io.LinkManager;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import org.json.simple.JSONObject;

/** SD controls and coherent status reports from the ECU output poller. */
@SuppressWarnings("unchecked")
final class SdCardMount {
    private static final List<String> MODES = Arrays.asList("idle", "ecu", "pc", "unmounted", "formatting");
    private static final String MODE = VariableRegistryValues.OUTPUT_CHANNEL_SD_CARD_MODE;
    private static final String PRESENT = VariableRegistryValues.OUTPUT_CHANNEL_SD_PRESENT;
    private static final String ERROR = "sd_error";
    private static final String BUSY = "sd_formating";
    private static final List<String> OWNERSHIP = Arrays.asList(MODE, PRESENT);
    static final List<String> CHANNELS = Collections.unmodifiableList(Arrays.asList(
            MODE, PRESENT, ERROR, BUSY, VariableRegistryValues.OUTPUT_CHANNEL_SD_MSD, "sdLoggingState",
            VariableRegistryValues.OUTPUT_CHANNEL_SD_LOGGING_INTERNAL, "sd_active_wr", "sd_active_rd"));
    // FRESULT in firmware/ext/FatFS/ff.h
    private static final String[] ERRORS = {
            "FR_OK", "FR_DISK_ERR", "FR_INT_ERR", "FR_NOT_READY", "FR_NO_FILE", "FR_NO_PATH",
            "FR_INVALID_NAME", "FR_DENIED", "FR_EXIST", "FR_INVALID_OBJECT", "FR_WRITE_PROTECTED",
            "FR_INVALID_DRIVE", "FR_NOT_ENABLED", "FR_NO_FILESYSTEM", "FR_MKFS_ABORTED", "FR_TIMEOUT",
            "FR_LOCKED", "FR_NOT_ENOUGH_CORE", "FR_TOO_MANY_OPEN_FILES", "FR_INVALID_PARAMETER"
    };

    private SdCardMount() {
    }

    static String validateWait(JSONObject args) {
        boolean filtered = false;
        for (Object key : args.keySet()) {
            Object value = args.get(key);
            if ("timeoutMs".equals(key)) {
                continue;
            }
            if ("mode".equals(key)) {
                if (!MODES.contains(value)) {
                    return "mode must be one of " + MODES;
                }
            } else {
                if (!CHANNELS.contains(key)) {
                    return "Unknown SD filter: " + key;
                }
                int max = MODE.equals(key) ? 4 : ERROR.equals(key) || "sdLoggingState".equals(key) ? 255 : 1;
                if (!(value instanceof Number) || ((Number) value).doubleValue() != ((Number) value).intValue()
                        || ((Number) value).intValue() < 0 || ((Number) value).intValue() > max) {
                    return key + " must be an integer between 0 and " + max;
                }
            }
            filtered = true;
        }
        if (args.containsKey("mode") && args.containsKey(MODE)) {
            return "Specify either mode or sdCardMode";
        }
        return filtered ? null : "Provide at least one SD status filter";
    }

    static JSONObject status(LinkManager link, SensorCentral sensors, Map<?, ?> filters, long deadline) throws Exception {
        return poll(link, sensors, CHANNELS, deadline, report -> {
            for (Object key : filters.keySet()) {
                if ("timeoutMs".equals(key)) {
                    continue;
                }
                Object expected = filters.get(key);
                if (expected instanceof Number) {
                    expected = ((Number) expected).doubleValue();
                }
                if (!expected.equals(report.get(key))) {
                    return false;
                }
            }
            return true;
        });
    }

    static JSONObject mount(LinkManager link, SensorCentral sensors, boolean toEcu, long timeoutMs) throws Exception {
        return change(link, sensors, toEcu ? SD_MODE.SD_MODE_ECU : SD_MODE.SD_MODE_PC,
                System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs));
    }

    static JSONObject change(LinkManager link, SensorCentral sensors, SD_MODE target, long deadline) throws Exception {
        boolean mount = target == SD_MODE.SD_MODE_ECU || target == SD_MODE.SD_MODE_PC;
        List<String> channels = mount ? OWNERSHIP : CHANNELS;
        requireChannels(link, channels);
        int command;
        switch (target) {
            case SD_MODE_ECU: command = VariableRegistryValues.ts_14_command_TS_SD_MOUNT_ECU; break;
            case SD_MODE_PC: command = VariableRegistryValues.ts_14_command_TS_SD_MOUNT_PC; break;
            case SD_MODE_UNMOUNT: command = VariableRegistryValues.ts_14_command_TS_SD_UNMOUNT; break;
            case SD_MODE_FORMAT:
                // FORMAT persists after completion. A repeat request in that mode is a firmware no-op.
                JSONObject before = status(link, sensors, Collections.emptyMap(), deadline);
                if (!Boolean.TRUE.equals(before.get("success"))) {
                    return before;
                }
                if (!Double.valueOf(1).equals(before.get(PRESENT)) || !Double.valueOf(0).equals(before.get(BUSY))
                        || Double.valueOf(target.ordinal()).equals(before.get(MODE))) {
                    return fail(before, "Format not sent. Check presence, wait for formatting to finish and leave FORMAT mode first.");
                }
                command = VariableRegistryValues.ts_14_command_TS_SD_FORMAT;
                break;
            default: throw new IllegalArgumentException("Unsupported SD target " + target);
        }
        byte[] payload = ByteBuffer.allocate(4).putShort((short) VariableRegistryValues.ts_command_e_TS_X14)
                .putShort((short) command).array();
        send(link, Integration.TS_IO_TEST_COMMAND, payload, deadline);
        JSONObject result = poll(link, sensors, channels, deadline, report ->
                Double.valueOf(1).equals(report.get(PRESENT)) && Double.valueOf(target.ordinal()).equals(report.get(MODE))
                        && (mount || Double.valueOf(0).equals(report.get(BUSY))));
        result.put("requestedMode", MODES.get(target.ordinal()));
        if (mount) {
            result.put("mounted", result.get("success"));
        } else if (Boolean.TRUE.equals(result.get("success")) && !Double.valueOf(0).equals(result.get(ERROR))) {
            return fail(result, "SD mode reached with filesystem error: " + result.get("errorName"));
        }
        return result;
    }

    static void send(LinkManager link, char command, byte[] payload, long deadline) throws Exception {
        BinaryProtocol protocol = link.getBinaryProtocol();
        Future<?> task = link.submit(() -> {
            if (System.nanoTime() >= deadline) {
                throw new IllegalStateException("SD command expired before transmission");
            }
            byte[] response = protocol.executeCommand(command, payload, "SD control");
            if (response == null || response.length == 0 || response[0] != (byte) Integration.TS_RESPONSE_OK) {
                throw new IllegalStateException("SD request was not acknowledged; completion is unconfirmed");
            }
        });
        try {
            task.get(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } finally {
            task.cancel(false);
        }
    }

    private static IniFileModel requireChannels(LinkManager link, List<String> channels) throws IOException {
        BinaryProtocol protocol = link.getBinaryProtocol();
        IniFileModel ini = protocol == null ? null : protocol.getIniFileNullable();
        if (ini == null || !ini.getAllOutputChannels().keySet().containsAll(channels)) {
            throw new IOException("SD operation requires firmware and matching .ini with " + channels);
        }
        return ini;
    }

    private static JSONObject fail(JSONObject result, String error) {
        result.put("success", false);
        result.put("error", error);
        return result;
    }

    private static JSONObject poll(LinkManager link, SensorCentral sensors, List<String> channels, long deadline,
                                   Predicate<JSONObject> matches) throws Exception {
        IniFileModel ini = requireChannels(link, channels);
        JSONObject last = new JSONObject();
        // Register after acknowledgement so cached values cannot confirm a command.
        ArrayBlockingQueue<OutputChannelSnapshot> polls = new ArrayBlockingQueue<>(1);
        SensorCentral.SnapshotListenerToken listener = sensors.addSnapshotListener(snapshot -> {
            polls.poll();
            polls.offer(snapshot);
        });
        try {
            while (System.nanoTime() < deadline) {
                if (!link.isActive()) {
                    return fail(last, "ECU disconnected. Reconnect and check sd_status before retrying.");
                }
                long remaining = deadline - System.nanoTime();
                OutputChannelSnapshot snapshot = polls.poll(Math.max(1,
                        Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(100))), TimeUnit.NANOSECONDS);
                if (snapshot == null) {
                    continue;
                }
                byte[] response = snapshot.getResponse();
                JSONObject report = new JSONObject();
                for (String key : channels) {
                    Double value = ISensorHolder.tryReadOutputChannel(snapshot, response, key, ini, key);
                    if (value == null || !Double.isFinite(value)) {
                        break;
                    }
                    report.put(key, value);
                }
                if (report.size() != channels.size()) {
                    continue;
                }
                int mode = ((Number) report.get(MODE)).intValue();
                report.put("mode", mode >= 0 && mode < MODES.size() ? MODES.get(mode) : "unknown");
                if (report.containsKey(ERROR)) {
                    int error = ((Number) report.get(ERROR)).intValue();
                    report.put("errorName", error >= 0 && error < ERRORS.length ? ERRORS[error] : "unknown");
                    int state = ((Number) report.get("sdLoggingState")).intValue();
                    sd_log_state_e[] states = sd_log_state_e.values();
                    report.put("loggingState", state >= 0 && state < states.length ? states[state].name() : "unknown");
                }
                last = report;
                if (matches.test(report)) {
                    report.put("success", true);
                    return report;
                }
            }
            return fail(last, "Timed out waiting for fresh SD status. Completion is unconfirmed.");
        } finally {
            listener.remove();
        }
    }
}
