package com.rusefi.binaryprotocol;

import com.rusefi.config.generated.Integration;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TrackedSaveClientTest {
    static byte[] reply(long boot, long request, int generation, int page, int crc, int state, int result, boolean refresh) {
        return ByteBuffer.allocate(33).order(ByteOrder.BIG_ENDIAN)
            .put((byte) 0).put((byte) 1).put((byte) state).put((byte) result).put((byte) (refresh ? 1 : 0))
            .putLong(boot).putLong(request).putInt(generation).putInt(page).putInt(crc).array();
    }

    private static class Ecu implements TrackedSaveClient.Transport {
        final List<Character> commands = new ArrayList<>();
        final List<String> progress = new ArrayList<>();
        final byte[] page = {1, 2, 3, 4};
        long boot = 0x0102030405060708L, request, millis;
        int generation, pageId, expectedCrc, polls, idleCalls;
        int finishAfter = 3, terminal = TrackedSaveClient.SAVED, result;
        boolean unsupported, lostAck, neverReplies, closed, normalized;
        byte[] beginPayload;
        Runnable duringIdle = () -> { };

        @Override public byte[] exchange(char command, byte[] payload) {
            commands.add(command);
            ByteBuffer data = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN);
            if (command == TrackedSaveClient.BEGIN) {
                beginPayload = payload;
                assertEquals(28, payload.length);
                assertEquals(boot, data.getLong());
                request = data.getLong();
                assertNotEquals(0, request);
                assertEquals(generation, data.getInt());
                pageId = data.getInt();
                expectedCrc = data.getInt();
                assertEquals(TrackedSaveClient.crc(page), expectedCrc);
                generation++;
                return lostAck ? null : response(TrackedSaveClient.QUEUED, 0);
            }
            assertEquals(TrackedSaveClient.STATUS, command);
            assertEquals(16, payload.length);
            long proposedBoot = data.getLong();
            long requested = data.getLong();
            if (unsupported) return new byte[]{(byte) Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND};
            if (requested == 0) {
                assertNotEquals(0, proposedBoot);
                return response(request == 0 ? 0 : TrackedSaveClient.QUEUED, 0);
            }
            assertEquals(request, requested);
            if (proposedBoot != boot) return response(TrackedSaveClient.FAILED, 10);
            if (neverReplies) return null;
            return ++polls >= finishAfter ? response(terminal, result) : response(TrackedSaveClient.WRITING, 0);
        }

        byte[] response(int state, int result) {
            return reply(boot, request, generation, pageId, normalized ? expectedCrc + 1 : expectedCrc,
                state, result, normalized);
        }

        @Override public byte[] page(int page) { return this.page; }
        @Override public long nowMillis() { return millis; }
        @Override public boolean isClosed() { return closed; }
        @Override public void idle() { idleCalls++; millis += 5000; duringIdle.run(); }
        @Override public void progress(String message) { progress.add(message); }
        long begins() { return commands.stream().filter(c -> c == TrackedSaveClient.BEGIN).count(); }
    }

    @Test void waitsBeyondOrdinaryIoTimeoutAndServicesTelemetry() {
        Ecu ecu = new Ecu();
        TrackedSaveClient client = new TrackedSaveClient();
        ecu.duringIdle = () -> assertTrue(client.isWaiting());
        assertEquals(TrackedSaveClient.SAVED, client.save(ecu, 0x0400).state);
        assertEquals(15000, ecu.millis);
        assertEquals(3, ecu.idleCalls);
        assertEquals(1, ecu.begins());
        assertFalse(client.hasPending());
        assertTrue(ecu.progress.contains("Saving…"));
        assertEquals("Saved", ecu.progress.get(ecu.progress.size() - 1));
    }

    @Test void onlyExplicitUnrecognizedCommandEnablesLegacyFallback() {
        Ecu ecu = new Ecu();
        ecu.unsupported = true;
        assertNull(new TrackedSaveClient().save(ecu, 0));
        assertEquals(0, ecu.begins());
    }

    @Test void malformedDiscoveryDoesNotFallBackToBurn() {
        Ecu ecu = new Ecu() {
            @Override public byte[] exchange(char command, byte[] payload) { return new byte[]{0}; }
        };
        assertThrows(TrackedSaveClient.UnconfirmedSaveException.class, () -> new TrackedSaveClient().save(ecu, 0));
    }

    @Test void missingInitialDiscoveryReplyIsRetriedBeforeSubmittingBegin() {
        Ecu ecu = new Ecu() {
            int nullReplies = 2;
            @Override public byte[] exchange(char command, byte[] payload) {
                if (command == TrackedSaveClient.STATUS && nullReplies-- > 0) {
                    commands.add(command);
                    return null;
                }
                return super.exchange(command, payload);
            }
        };
        ecu.finishAfter = 1;
        TrackedSaveClient client = new TrackedSaveClient();
        assertEquals(TrackedSaveClient.SAVED, client.save(ecu, 0).state);
        assertEquals(1, ecu.begins());
        assertEquals(4, ecu.commands.stream().filter(c -> c == TrackedSaveClient.STATUS).count());
    }

    @Test void exhaustedDiscoveryRetriesSaySaveWasNeverSubmitted() {
        Ecu ecu = new Ecu() {
            @Override public byte[] exchange(char command, byte[] payload) {
                commands.add(command);
                return null;
            }
        };
        TrackedSaveClient.UnconfirmedSaveException error = assertThrows(
            TrackedSaveClient.UnconfirmedSaveException.class, () -> new TrackedSaveClient().save(ecu, 0));
        assertTrue(error.getMessage().contains("Save discovery"));
        assertTrue(error.getMessage().contains("never submitted"));
        assertEquals(0, ecu.begins());
        assertEquals(3, ecu.commands.size());
    }

    @Test void closedConnectionDoesNotRetryMissingDiscovery() {
        Ecu ecu = new Ecu() {
            @Override public byte[] exchange(char command, byte[] payload) {
                commands.add(command);
                return null;
            }
        };
        ecu.closed = true;
        assertThrows(TrackedSaveClient.UnconfirmedSaveException.class, () -> new TrackedSaveClient().save(ecu, 0));
        assertTrue(ecu.commands.isEmpty());
        assertEquals(0, ecu.begins());
    }

    @Test void malformedDiscoveryReportsPhaseAndResponseField() {
        byte[] invalidCode = reply(1, 0, 0, 0, 0, 0, 0, false);
        invalidCode[0] = 1;
        byte[] invalidVersion = reply(1, 0, 0, 0, 0, 0, 0, false);
        invalidVersion[1] = 2;
        for (byte[] invalid : new byte[][]{{0}, invalidCode, invalidVersion}) {
            Ecu ecu = new Ecu() {
                @Override public byte[] exchange(char command, byte[] payload) { return invalid; }
            };
            TrackedSaveClient.UnconfirmedSaveException error = assertThrows(
                TrackedSaveClient.UnconfirmedSaveException.class, () -> new TrackedSaveClient().save(ecu, 0));
            assertTrue(error.getMessage().contains("Save discovery"));
            assertTrue(error.getMessage().contains(invalid.length == 1 ? "length"
                : invalid[0] == 1 ? "code" : "version"));
            assertEquals(0, ecu.begins());
        }
    }

    @Test void missingAcceptanceReplyIsResolvedByQueryingTheSameRequest() {
        Ecu ecu = new Ecu();
        ecu.lostAck = true;
        assertEquals(TrackedSaveClient.SAVED, new TrackedSaveClient().save(ecu, 0).state);
        assertEquals(1, ecu.begins());
    }

    @Test void storageFailureIsTerminalAndDoesNotReplayBegin() {
        for (int failure : new int[]{2, 5, 6, 7, 8}) {
            Ecu ecu = new Ecu();
            ecu.terminal = failure == 8 ? TrackedSaveClient.CANCELLED : TrackedSaveClient.FAILED;
            ecu.result = failure;
            TrackedSaveClient client = new TrackedSaveClient();
            assertThrows(TrackedSaveClient.SaveFailedException.class, () -> client.save(ecu, 0));
            assertFalse(client.hasPending());
            assertEquals(1, ecu.begins());
        }
    }

    @Test void timeoutPreservesPendingRequestAndNextMutationQueriesIt() {
        Ecu ecu = new Ecu();
        ecu.neverReplies = true;
        TrackedSaveClient client = new TrackedSaveClient();
        TrackedSaveClient.UnconfirmedSaveException error = assertThrows(
            TrackedSaveClient.UnconfirmedSaveException.class, () -> client.save(ecu, 0));
        assertTrue(error.getMessage().contains("no result within 60 seconds for page 0x0000"), error.getMessage());
        assertTrue(client.hasPending());
        assertFalse(ecu.closed);
        assertEquals("Save completion unconfirmed", ecu.progress.get(ecu.progress.size() - 1));
        ecu.neverReplies = false;
        ecu.finishAfter = 1;
        assertEquals(TrackedSaveClient.SAVED, client.beforeMutation(ecu).state);
        assertEquals(1, ecu.begins());
        assertFalse(client.hasPending());
    }

    /** The restore deadline closed the connection while the ECU was still writing. */
    @Test void connectionClosedDuringSaveReportsWhatWasInterrupted() {
        Ecu ecu = new Ecu();
        ecu.finishAfter = Integer.MAX_VALUE;
        ecu.duringIdle = () -> ecu.closed = ecu.idleCalls == 3;
        TrackedSaveClient client = new TrackedSaveClient();
        TrackedSaveClient.UnconfirmedSaveException error = assertThrows(
            TrackedSaveClient.UnconfirmedSaveException.class, () -> client.save(ecu, 0x0400));
        assertEquals("Save completion unconfirmed: the connection closed while saving page 0x0400 (last ECU state: writing)."
            + " Keep your tune and check the ECU connection.", error.getMessage());
        assertTrue(client.hasPending());
    }

    @Test void missingDiscoveryWhileResolvingPendingSaveKeepsPendingRequest() {
        Ecu ecu = new Ecu();
        ecu.neverReplies = true;
        TrackedSaveClient client = new TrackedSaveClient();
        assertThrows(TrackedSaveClient.UnconfirmedSaveException.class, () -> client.save(ecu, 0));
        assertTrue(client.hasPending());

        Ecu disconnected = new Ecu() {
            @Override public byte[] exchange(char command, byte[] payload) { return null; }
        };
        TrackedSaveClient.UnconfirmedSaveException error = assertThrows(
            TrackedSaveClient.UnconfirmedSaveException.class, () -> client.beforeMutation(disconnected));
        assertTrue(error.getMessage().contains("previous save result is still pending"));
        assertTrue(client.hasPending());
        assertEquals(0, disconnected.begins());
    }

    @Test void reconnectQueriesPendingRequestWithoutAnotherBegin() {
        Ecu ecu = new Ecu();
        ecu.duringIdle = () -> ecu.closed = true;
        TrackedSaveClient client = new TrackedSaveClient();
        assertThrows(TrackedSaveClient.UnconfirmedSaveException.class, () -> client.save(ecu, 0));
        Ecu replacement = new Ecu();
        replacement.boot = ecu.boot;
        replacement.request = ecu.request;
        replacement.generation = ecu.generation;
        replacement.expectedCrc = ecu.expectedCrc;
        replacement.finishAfter = 1;
        assertEquals(TrackedSaveClient.SAVED, client.beforeMutation(replacement).state);
        assertEquals(0, replacement.begins());
    }

    @Test void rebootLeavesPreviousSaveUnconfirmed() {
        Ecu ecu = new Ecu();
        ecu.duringIdle = () -> ecu.closed = true;
        TrackedSaveClient client = new TrackedSaveClient();
        assertThrows(TrackedSaveClient.UnconfirmedSaveException.class, () -> client.save(ecu, 0));
        Ecu rebooted = new Ecu();
        rebooted.boot++;
        assertThrows(TrackedSaveClient.UnconfirmedSaveException.class, () -> client.beforeMutation(rebooted));
        assertEquals(0, rebooted.begins());
    }

    @Test void changedSavedCrcRequiresAnExplicitRefreshFlag() {
        Ecu ecu = new Ecu() {
            @Override byte[] response(int state, int result) {
                return reply(boot, request, generation, pageId, expectedCrc + 1, state, result, false);
            }
        };
        assertThrows(TrackedSaveClient.UnconfirmedSaveException.class, () -> new TrackedSaveClient().save(ecu, 0));
        Ecu normalized = new Ecu();
        normalized.normalized = true;
        assertTrue(new TrackedSaveClient().save(normalized, 0).refreshRequired);
    }

    @Test void anotherMutationCannotRunInsideTheSaveWait() {
        TrackedSaveClient client = new TrackedSaveClient();
        Ecu ecu = new Ecu();
        ecu.duringIdle = () -> assertThrows(IllegalStateException.class, () -> client.beforeMutation(ecu));
        assertEquals(TrackedSaveClient.SAVED, client.save(ecu, 0).state);
    }

    @Test void completionReceivedAtTheDeadlineIsStillConfirmed() {
        Ecu ecu = new Ecu();
        ecu.finishAfter = 12;
        assertEquals(TrackedSaveClient.SAVED, new TrackedSaveClient().save(ecu, 0).state);
        assertEquals(TrackedSaveClient.SAVE_TIMEOUT_MS, ecu.millis);
    }
}
