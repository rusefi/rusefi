package com.rusefi.binaryprotocol;

import com.rusefi.config.generated.Integration;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.ThreadLocalRandom;
import java.util.zip.CRC32;

/**
 * Tracked track of [tag:legacy_burn_vs_tracked_save], explained at BinaryProtocol.savePage(): the
 * optional SAVE_BEGIN_V1 / SAVE_STATUS_V1 protocol. All methods run on the owning communication thread.
 */
public final class TrackedSaveClient {
    // firmware/integration/ts_protocol.txt; deliberately independent of the ECU's native ABI.
    public static final char BEGIN = 's';
    public static final char STATUS = 'v';
    public static final int QUEUED = 1, WRITING = 2, SAVED = 3, FAILED = 4, CANCELLED = 5;
    public static final long SAVE_TIMEOUT_MS = 60_000;

    public interface Transport {
        byte[] exchange(char command, byte[] payload);
        byte[] page(int page);
        long nowMillis();
        boolean isClosed();
        /** Keep telemetry/text flowing, then wait briefly before another status query. */
        void idle();
        void progress(String message);
        default void completed(Status status) { }
    }

    public static final class Status {
        public final int state, result, generation, page, crc;
        public final long bootId, requestId;
        public final boolean refreshRequired;

        private Status(byte[] response, String phase, String outcome) {
            if (response.length > 0 && response[0] != Integration.TS_RESPONSE_OK) {
                throw new UnconfirmedSaveException(phase + " returned response code 0x"
                        + Integer.toHexString(Byte.toUnsignedInt(response[0])) + "; " + outcome + ".");
            }
            if (response.length != 33) {
                throw new UnconfirmedSaveException(phase + " returned length " + response.length + ", expected 33; " + outcome + ".");
            }
            if (response[1] != 1) {
                throw new UnconfirmedSaveException(phase + " returned version " + Byte.toUnsignedInt(response[1]) + "; " + outcome + ".");
            }
            if (response[2] < 0 || response[2] > CANCELLED || response[3] < 0 || response[3] > 13
                    || (response[4] & ~1) != 0) {
                throw new UnconfirmedSaveException(phase + " returned invalid save-status fields; " + outcome + ".");
            }
            ByteBuffer data = ByteBuffer.wrap(response).order(ByteOrder.BIG_ENDIAN);
            state = Byte.toUnsignedInt(response[2]);
            result = Byte.toUnsignedInt(response[3]);
            refreshRequired = (response[4] & 1) != 0;
            bootId = data.getLong(5);
            requestId = data.getLong(13);
            generation = data.getInt(21);
            page = data.getInt(25);
            crc = data.getInt(29);
            if (bootId == 0) throw new UnconfirmedSaveException(phase + " returned no ECU save session; " + outcome + ".");
        }
    }

    public static class UnconfirmedSaveException extends IllegalStateException {
        public UnconfirmedSaveException(String message) { super(message); }
    }

    public static class SaveFailedException extends IllegalStateException {
        SaveFailedException(Status status) {
            super("The ECU did not save page " + Integer.toUnsignedString(status.page) + ": " + reason(status.result));
        }
    }

    private static final class Pending {
        final long boot, request;
        final int previous, page, crc;
        Pending(Status discovery, int page, int crc) {
            boot = discovery.bootId;
            request = nonce();
            previous = discovery.generation;
            this.page = page;
            this.crc = crc;
        }
    }

    private Transport connection;
    private Boolean supported;
    private Status discovery;
    private Pending pending;
    private boolean waiting;

    public boolean isWaiting() { return waiting; }
    public boolean hasPending() { return pending != null; }

    private boolean discover(Transport transport, String outcome) {
        if (connection != transport) {
            connection = transport;
            supported = null;
        }
        if (Boolean.FALSE.equals(supported)) return false;
        byte[] query = statusPayload(nonce(), 0);
        for (int attempt = 0; attempt < 3 && !transport.isClosed(); attempt++) {
            byte[] response = transport.exchange(STATUS, query);
            if (response != null && response.length == 1
                    && Byte.toUnsignedInt(response[0]) == Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND) {
                supported = false;
                return false;
            }
            if (response != null) {
                discovery = new Status(response, "Save discovery", outcome);
                supported = true;
                return true;
            }
        }
        throw new UnconfirmedSaveException("Save discovery returned no response; " + outcome + ".");
    }

    /** null means the ECU explicitly lacks this extension, so legacy Burn may be used. */
    public Status save(Transport transport, int page) {
        return save(transport, page, null);
    }

    /** @param verified complete page just read back from the ECU, or null to read it here */
    Status save(Transport transport, int page, byte[] verified) {
        beforeMutation(transport);
        if (!discover(transport, "this save was never submitted")) return null;
        if (discovery.state == QUEUED || discovery.state == WRITING) {
            throw new IllegalStateException("The ECU is already saving a tune. Wait for that save to finish.");
        }
        byte[] content = verified != null ? verified : transport.page(page);
        if (content == null || content.length == 0) {
            throw new IllegalStateException("Cannot verify the RAM contents of page " + page + " before saving.");
        }
        pending = new Pending(discovery, page, crc(content));
        ByteBuffer begin = ByteBuffer.allocate(28).order(ByteOrder.BIG_ENDIAN);
        begin.putLong(pending.boot).putLong(pending.request).putInt(pending.previous).putInt(page).putInt(pending.crc);
        transport.progress("Waiting to save…");
        // Set pending before sending: an absent ACK does not mean the request was rejected.
        byte[] response = transport.exchange(BEGIN, begin.array());
        return await(transport, response == null ? null
            : new Status(response, "Save BEGIN", "save completion unconfirmed"));
    }

    /** Called before any subsequent mutation, including after a reconnect. Never replays BEGIN. */
    public Status beforeMutation(Transport transport) {
        if (pending == null) return null;
        if (waiting) throw new IllegalStateException("The ECU is saving; this command must wait.");
        if (!discover(transport, "the previous save result is still pending") || discovery.bootId != pending.boot) {
            pending = null;
            throw new UnconfirmedSaveException("The ECU restarted or changed firmware; previous save completion unconfirmed.");
        }
        return await(transport, null);
    }

    private Status await(Transport transport, Status status) {
        final Pending operation = pending;
        final long start = transport.nowMillis();
        String lastState = "no reply";
        waiting = true;
        try {
            while (true) {
                if (status != null) {
                    if (status.bootId != operation.boot || status.requestId != operation.request) {
                        throw new UnconfirmedSaveException("The save response belongs to another ECU session or request.");
                    }
                    if (status.state == FAILED || status.state == CANCELLED) {
                        pending = null;
                        if (status.result == 9 || status.result == 10) {
                            throw new UnconfirmedSaveException("The ECU no longer has this save result; completion unconfirmed.");
                        }
                        throw new SaveFailedException(status);
                    }
                    if (status.generation != operation.previous + 1 || status.page != operation.page) {
                        throw new UnconfirmedSaveException("The save generation or page does not match the submitted tune.");
                    }
                    if (status.state == SAVED) {
                        if (!status.refreshRequired && status.crc != operation.crc) {
                            throw new UnconfirmedSaveException("The saved tune CRC does not match the submitted tune.");
                        }
                        pending = null;
                        transport.progress("Saved");
                        transport.completed(status);
                        return status;
                    }
                    if (status.state != QUEUED && status.state != WRITING) {
                        throw new UnconfirmedSaveException("The ECU returned an unknown save state.");
                    }
                    lastState = status.state == WRITING ? "writing" : status.result == 13 ? "waiting for engine stop" : "queued";
                    transport.progress(status.state == WRITING ? "Saving…"
                        : status.result == 13 ? "Waiting for the engine to stop before saving…" : "Waiting to save…");
                }
                if (transport.isClosed() || transport.nowMillis() - start >= SAVE_TIMEOUT_MS) break;
                transport.idle();
                if (transport.isClosed()) break;
                byte[] response = transport.exchange(STATUS, statusPayload(operation.boot, operation.request));
                status = response == null ? null
                    : new Status(response, "Save polling", "save completion unconfirmed");
            }
            throw new UnconfirmedSaveException(String.format("Save completion unconfirmed: %s page 0x%04X (last ECU state: %s)."
                    + " Keep your tune and check the ECU connection.",
                transport.isClosed() ? "the connection closed while saving"
                    : "no result within " + SAVE_TIMEOUT_MS / 1000 + " seconds for",
                operation.page, lastState));
        } catch (UnconfirmedSaveException ex) {
            transport.progress("Save completion unconfirmed");
            throw ex;
        } catch (SaveFailedException ex) {
            transport.progress("Save failed");
            throw ex;
        } finally {
            waiting = false;
        }
    }

    public static int crc(byte[] content) {
        CRC32 crc = new CRC32();
        crc.update(content);
        return (int) crc.getValue();
    }

    private static byte[] statusPayload(long boot, long request) {
        return ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).putLong(boot).putLong(request).array();
    }

    private static long nonce() {
        long value;
        do { value = ThreadLocalRandom.current().nextLong(); } while (value == 0);
        return value;
    }

    private static String reason(int result) {
        String[] reasons = {"no result", "RAM CRC mismatch", "tune validation rejected", "storage busy",
            "unsupported page", "storage unavailable", "storage queue full", "storage write failed",
            "tune changed after acceptance", "unknown request", "ECU session changed", "request ID conflict",
            "another save changed the generation", "waiting for the engine to stop"};
        return result >= 0 && result < reasons.length ? reasons[result] : "unknown result " + result;
    }
}
