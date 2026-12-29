package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;
import com.opensr5.io.DataListener;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.binaryprotocol.IoHelper;
import com.rusefi.config.generated.Integration;
import com.rusefi.autotune.KeepArmed;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.io.serial.AbstractIoStream;
import com.rusefi.ui.UIContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * [tag:ve_keep_armed] The tab's own keep-armed write ({@code LiveEcu.keepArmed}) on a serial link whose ECU answers
 * when the test says: it sends one chunk write of the bytes the console's copy of the RAM holds, nothing when they
 * differ or the write is no longer wanted, and waits {@link VeKeepArmed#ANSWER_MILLIS} at most for the answer, so an
 * upload queued behind a write whose answer never comes waits at most that long plus the one read that puts the link
 * back in step ([tag:ve_keep_armed_in_step]); an answer that comes later is read then, never as another request's.
 */
class VeKeepArmedLinkTest {
    /** The answer time the product waits for a keep-armed write. */
    private static final long ANSWER_MILLIS = 500;
    /**
     * What the test's own threads may add to a wait on the link when the machine is busy. Wide on purpose: each limit
     * built from it still lies well under the next longer wait of the product (the 2 s of a link that answers
     * nothing, the link's usual 10 s), which is what these tests tell apart.
     */
    private static final long SLACK_MILLIS = 1000;
    /** A chunk write's answer is held back until the ECU has the next request, whenever that comes. */
    private static final long HELD = -2;
    /** The answer comes with a broken CRC. */
    private static final long BROKEN = 1;
    /** A stale answer to something else, longer than any answer here, comes right after the chunk write. */
    private static final long STALE_NOW = 2;
    /** ... right before the chunk write's own answer. */
    private static final long STALE_FIRST = 4;
    private static final byte[] STALE = IoHelper.makeCrc32Packet(new byte[]{(byte) Integration.TS_RESPONSE_OK, 1, 2, 3,
        4, 5});

    /**
     * The ECU's side of the link: it records every request and answers them in order, as an ECU does. A chunk write is
     * answered after {@link #answerAfter} with {@link #answer}, or as {@link #script} says while it has entries; a page
     * read after {@link #readAfter} with its bytes.
     */
    private static final class EcuStream extends AbstractIoStream {
        private DataListener listener;
        private final IncomingDataBuffer buffer = createDataBuffer();
        /** One thread delivers the answers one after the other, each at its time: in the order they were asked for. */
        private final java.util.concurrent.ExecutorService replies = Executors.newSingleThreadExecutor();
        final List<byte[]> requests = Collections.synchronizedList(new ArrayList<>());
        /** When each request went on the wire, in {@link System#nanoTime()}. */
        final List<Long> requestAt = Collections.synchronizedList(new ArrayList<>());
        /** Milliseconds after a chunk write its answer comes; negative for never. */
        volatile long answerAfter;
        /** The answer's code. */
        volatile int answer = Integration.TS_RESPONSE_OK;
        /**
         * Per chunk write, first come first used: {milliseconds after it, {@link #HELD}, or another negative for never;
         * the answer's code; optionally flags: {@link #BROKEN}, {@link #STALE_NOW}, {@link #STALE_FIRST}}.
         */
        final java.util.Deque<long[]> script = new java.util.concurrent.ConcurrentLinkedDeque<>();
        /** Milliseconds after a page read its answer comes; negative for never. */
        volatile long readAfter;
        /** The ECU sends a page read through, but the link's send of it fails. */
        volatile boolean readSendFails;
        /** The link's send of a page read throws an unexpected error. */
        volatile boolean readSendBreaks;
        /** The ECU answers a page read with this one-byte error code instead of its bytes; 0 for none. */
        volatile int readError;
        /** The link's send of a chunk write throws an unexpected error. */
        volatile boolean writeSendBreaks;
        /** The stream closes as soon as the ECU has a chunk write, or a page read. */
        volatile boolean closeOnWrite;
        volatile boolean closeOnRead;
        /** When the stream closed, in {@link System#nanoTime()}. */
        volatile long closedAt;
        /** When each answer reached the console, in {@link System#nanoTime()}, in order. */
        final List<Long> deliveredAt = Collections.synchronizedList(new ArrayList<>());
        /** When the newest answer is due: an ECU answers in order. */
        private long lastReplyAt;
        /** An answer held back until the ECU has the next request, then sent right before that one's answer. */
        private byte[] held;

        @Override
        public void setInputListener(DataListener listener) {
            this.listener = listener;
        }

        @Override
        public IncomingDataBuffer getDataBuffer() {
            return buffer;
        }

        @Override
        public synchronized void write(byte[] bytes) throws java.io.IOException {
            boolean read = (char) bytes[2] == Integration.TS_READ_COMMAND;
            if (read && readSendFails) {
                throw new java.io.IOException("the test's link: the send failed");
            }
            if (read && readSendBreaks) {
                throw new IllegalStateException("the test's link: the send of the read broke");
            }
            if (!read && writeSendBreaks) {
                throw new IllegalStateException("the test's link: the send broke");
            }
            super.write(bytes);
            long now = System.nanoTime();
            requests.add(bytes.clone());
            requestAt.add(now);
            if (held != null) {
                reply(now, held);
                held = null;
            }
            long after;
            byte[] reply;
            if (read) {
                // page, offset and size, two bytes each, after the opcode
                int count = (bytes[7] & 0xFF) | (bytes[8] & 0xFF) << 8;
                byte[] data = new byte[count + 1];
                data[0] = (byte) Integration.TS_RESPONSE_OK;
                reply = IoHelper.makeCrc32Packet(readError != 0 ? new byte[]{(byte) readError} : data);
                after = readAfter;
            } else {
                long[] next = script.poll();
                after = next != null ? next[0] : answerAfter;
                reply = IoHelper.makeCrc32Packet(new byte[]{(byte) (next != null ? next[1] : answer)});
                long flags = next != null && next.length > 2 ? next[2] : 0;
                if ((flags & BROKEN) != 0) {
                    reply[reply.length - 1]++;
                }
                if ((flags & STALE_NOW) != 0) {
                    reply(now, STALE);
                }
                if ((flags & STALE_FIRST) != 0) {
                    byte[] own = reply;
                    reply = new byte[STALE.length + own.length];
                    System.arraycopy(STALE, 0, reply, 0, STALE.length);
                    System.arraycopy(own, 0, reply, STALE.length, own.length);
                }
            }
            if (after == HELD) {
                held = reply;
            } else if (after >= 0) {
                reply(now + after * 1_000_000L, reply);
            }
            if (read ? closeOnRead : closeOnWrite) {
                replies.execute(() -> {
                    closedAt = System.nanoTime();
                    close();
                });
            }
        }

        /** Sends these bytes to the console at that time, not before any answer due earlier. */
        private void reply(long due, byte[] bytes) {
            long at = Math.max(due, lastReplyAt);
            lastReplyAt = at;
            replies.execute(() -> {
                long wait = at - System.nanoTime();
                if (wait > 0) {
                    try {
                        TimeUnit.NANOSECONDS.sleep(wait);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                listener.onDataArrived(bytes);
                deliveredAt.add(System.nanoTime());
            });
        }

        /** Requests with this opcode. */
        long count(char opcode) {
            synchronized (requests) {
                return requests.stream().filter(r -> (char) r[2] == opcode).count();
            }
        }
    }

    private UIContext context;
    private EcuStream stream;
    private ConfigurationImage ram;
    private VeLiveEcu live;
    private static final int OFFSET = 4;
    private static final int SIZE = 2;

    private void connect() throws Exception, IniParsingException {
        connect(VeAutotuneTest.model(), VeAutotuneTest.image());
    }

    private void connect(IniFileModel ini, ConfigurationImage image) throws Exception {
        ram = image.clone();
        context = new UIContext();
        stream = new EcuStream();
        context.getLinkManager().setBinaryProtocolForTests(new BinaryProtocol(context.getLinkManager(), stream) {
            @Override
            public ConfigurationImage getControllerConfiguration() {
                return ram;
            }

            @Override
            public IniFileModel getIniFileNullable() {
                return ini;
            }

            /** A controller with pages, as the rusEFI INIs have it; the link fake reads no INI of its own. */
            @Override
            public boolean isSinglePageController() {
                return false;
            }
        });
        context.iniFileState.setIniFileModelForTest(ini);
        SwingUtilities.invokeAndWait(() -> {
            context.fireConfigImageChanged(image);
            live = new VeLiveEcu(context, context.getBinaryProtocol(), null, new VeEngineWatch(System::currentTimeMillis));
            live.enableAutomaticVe();
        });
    }

    private com.rusefi.autotune.LtftTrims.ZeroCell consentToClear() throws Exception, IniParsingException {
        IniFileModel ini = VeAutotuneTest.trimModel();
        byte[] bytes = java.util.Arrays.copyOf(VeAutotuneTest.image().getContent(), 20);
        bytes[17] = 1;
        bytes[19] = 1;
        ConfigurationImage image = new ConfigurationImage(bytes, java.nio.ByteOrder.LITTLE_ENDIAN);
        connect(ini, image);
        com.rusefi.autotune.LiveTrims trims = new com.rusefi.autotune.AutotuneSession(ini, image).enableLiveTrims();
        live = new VeLiveEcu(context, context.getBinaryProtocol(), trims, new VeEngineWatch(System::currentTimeMillis));
        live.enableAutomaticVe();
        assertNull(live.zeroCell(1, 0, 0));
        live.enableClear();
        com.rusefi.autotune.LtftTrims.ZeroCell cell = live.zeroCell(1, 0, 0);
        assertNotNull(cell);
        assertEquals(512, cell.page());
        assertEquals(4, cell.offset());
        return cell;
    }

    @Test
    void newerPollOrTuneReviewCancelsRescueBeforeSerialDispatch() throws Exception, IniParsingException {
        com.rusefi.autotune.LtftTrims.ZeroCell cell = consentToClear();
        for (String reason : new String[]{"stop", "expired", "review", "reload", "error", "manual", "working", "ram"}) {
            VeSampleQueue queue = new VeSampleQueue(new String[]{"RPMValue", "ltftLoadPending", "ltftLoadError"});
            queue.offer(1, System.nanoTime(), java.util.Map.of("RPMValue", 2000.0));
            assertTrue(queue.runningOnLink());
            CompletableFuture<Boolean> gate = new CompletableFuture<>();
            CompletableFuture<Boolean> answer = new CompletableFuture<>();
            context.getLinkManager().submit(() -> gate.join());
            try {
                live.zeroTrimCell(cell, queue::runningOnLink, answer::complete);
                context.setTuneReviewInProgress(reason.equals("review"));
                context.tuneWriteSettings.setManual(reason.equals("manual"));
                if (reason.equals("working")) {
                    ConfigurationImage edited = ram.clone();
                    edited.getContent()[4]++;
                    context.fireConfigImageChanged(edited);
                } else if (reason.equals("ram")) {
                    ram.getContent()[4]++;
                    context.fireConfigImageChanged(ram.clone());
                }
                queue.offer(2, reason.equals("expired") ? 0 : System.nanoTime(), java.util.Map.of(
                    "RPMValue", reason.equals("stop") ? 0.0 : 2000.0,
                    "ltftLoadPending", reason.equals("reload") ? 1.0 : 0.0,
                    "ltftLoadError", reason.equals("error") ? 1.0 : 0.0));
            } finally {
                gate.complete(true);
            }
            assertNull(answer.get(5, TimeUnit.SECONDS), reason);
            assertTrue(stream.requests.isEmpty(), reason);
            context.setTuneReviewInProgress(false);
            context.tuneWriteSettings.setManual(false);
            context.fireConfigImageChanged(ram.clone());
        }
    }

    @Test
    void trimWriteNeedsConsentAndIsCancelledBeforeDispatch() throws Exception, IniParsingException {
        com.rusefi.autotune.LtftTrims.ZeroCell cell = consentToClear();
        CompletableFuture<Boolean> held = new CompletableFuture<>();
        live.zeroTrimCell(cell, () -> false, held::complete);
        assertNull(held.get(5, TimeUnit.SECONDS));
        assertTrue(stream.requests.isEmpty());
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        live.zeroTrimCell(cell, () -> true, answer::complete);
        assertTrue(answer.get(5, TimeUnit.SECONDS));
        assertEquals(1, stream.requests.size());
        byte[] packet = stream.requests.get(0);
        assertEquals(Integration.TS_CHUNK_WRITE_COMMAND, (char) packet[2]);
        assertArrayEquals(new byte[4], java.util.Arrays.copyOfRange(packet, packet.length - 8, packet.length - 4));
    }

    @AfterEach
    void closeLink() {
        if (stream != null) {
            stream.replies.shutdownNow();
            stream.close();
        }
        if (context != null) {
            context.getLinkManager().COMMUNICATION_EXECUTOR.shutdownNow();
        }
    }

    private byte[] cell() {
        return ram.getRange(OFFSET, SIZE);
    }

    /** The answer the pane gets for one keep-armed write, and how long it took on the wall clock. */
    private KeepArmed.Answer keepArmed(byte[] bytes, java.util.function.BooleanSupplier wanted) throws Exception {
        CompletableFuture<KeepArmed.Answer> answer = new CompletableFuture<>();
        live.keepArmed(OFFSET, bytes, wanted, answer::complete);
        return answer.get(30, TimeUnit.SECONDS);
    }

    @Test
    void itSendsOneChunkWriteOfTheBytesTheRamHolds() throws Exception, IniParsingException {
        connect();
        assertEquals(KeepArmed.Answer.TAKEN, keepArmed(cell(), () -> true));
        assertEquals(1, stream.requests.size());
        byte[] request = stream.requests.get(0);
        assertEquals(Integration.TS_CHUNK_WRITE_COMMAND, (char) request[2], "a chunk write");
        byte[] sent = java.util.Arrays.copyOfRange(request, request.length - 4 - SIZE, request.length - 4);
        assertArrayEquals(cell(), sent, "the bytes the RAM holds, at the end of the request");
    }

    @Test
    void itSendsNothingWhereTheRamHoldsOtherBytesOrTheWriteIsNoLongerWanted() throws Exception, IniParsingException {
        connect();
        byte[] other = cell();
        other[0]++;
        assertNull(keepArmed(other, () -> true), "other bytes in the RAM: not sent");
        assertNull(keepArmed(cell(), () -> false), "no longer wanted when it gets the link: not sent");
        assertTrue(stream.requests.isEmpty(), "nothing went on the link");
    }

    /**
     * A keep-armed write whose answer never comes holds the link for {@link VeKeepArmed#ANSWER_MILLIS}; an upload that
     * was asked for right after it gets the link at most that long later.
     */
    @Test
    void anUploadBehindAWriteWhoseAnswerNeverComesWaitsAtMostTheAnswerTime() throws Exception, IniParsingException {
        connect();
        stream.answerAfter = -1;
        CompletableFuture<KeepArmed.Answer> answer = new CompletableFuture<>();
        long asked = System.nanoTime();
        live.keepArmed(OFFSET, cell(), () -> true, answer::complete);
        CompletableFuture<Long> upload = new CompletableFuture<>();
        context.getLinkManager().submit(() -> upload.complete(System.nanoTime()));
        double waited = (upload.get(30, TimeUnit.SECONDS) - asked) / 1e9;
        assertEquals(KeepArmed.Answer.UNANSWERED, answer.get(30, TimeUnit.SECONDS), "no answer: not taken");
        assertTrue(waited <= (ANSWER_MILLIS + SLACK_MILLIS) / 1000.0, String.format(Locale.ROOT,
            "the upload waited %.3f s for the link, answer time %d ms", waited, KeepArmed.ANSWER_MILLIS));
    }

    /**
     * [tag:ve_keep_armed_in_step] An answer that comes after the answer time is read while the link is put back in
     * step, not as the answer to the next request: a late error counts as refused, and the next request reads its own.
     */
    @Test
    void anAnswerThatComesLateIsNotReadAsTheAnswerToTheNextRequest() throws Exception, IniParsingException {
        connect();
        // The error comes only once the ECU has the next request: later than the answer time, whatever the machine.
        stream.script.add(new long[]{HELD, Integration.TS_RESPONSE_UNRECOGNIZED_COMMAND});
        assertEquals(KeepArmed.Answer.REFUSED, keepArmed(cell(), () -> true), "late error: refused");
        stream.answerAfter = 0;
        stream.answer = Integration.TS_RESPONSE_OK;
        assertEquals(KeepArmed.Answer.TAKEN, keepArmed(cell(), () -> true), "the next request reads its own answer");
        assertEquals(2, stream.count(Integration.TS_CHUNK_WRITE_COMMAND));
        assertEquals(1, stream.count(Integration.TS_READ_COMMAND), "one read put the link back in step");
    }

    /**
     * [tag:ve_keep_armed] "Still wanted" belongs to one request, also on the real link: a request that waited for the
     * link for more than 20 s is given up, and when the link gets free only the new request goes out, once.
     */
    @Test
    void aRequestGivenUpWhileItWaitsForTheLinkIsNotSentWithTheNewOne() throws Exception, IniParsingException {
        connect();
        // Other work holds the link's thread.
        java.util.concurrent.CountDownLatch busy = new java.util.concurrent.CountDownLatch(1);
        context.getLinkManager().submit(() -> {
            try {
                busy.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        java.util.concurrent.atomic.AtomicBoolean wanted = new java.util.concurrent.atomic.AtomicBoolean(true);
        CompletableFuture<KeepArmed.Answer> first = new CompletableFuture<>();
        CompletableFuture<KeepArmed.Answer> second = new CompletableFuture<>();
        live.keepArmed(OFFSET, cell(), wanted::get, first::complete);
        wanted.set(false);
        live.keepArmed(OFFSET, cell(), () -> true, second::complete);
        busy.countDown();
        assertNull(first.get(30, TimeUnit.SECONDS));
        assertEquals(KeepArmed.Answer.TAKEN, second.get(30, TimeUnit.SECONDS));
        assertEquals(1, stream.requests.size());
    }

    /** Seconds from the keep-armed write going on the wire until the next work got the link. */
    private double linkHeldAfterLostAnswer(CompletableFuture<KeepArmed.Answer> answer) throws Exception {
        live.keepArmed(OFFSET, cell(), () -> true, answer::complete);
        CompletableFuture<Long> next = new CompletableFuture<>();
        context.getLinkManager().submit(() -> next.complete(System.nanoTime()));
        long free = next.get(30, TimeUnit.SECONDS);
        double held = (free - stream.requestAt.get(0)) / 1e9;
        System.out.println(String.format(Locale.ROOT, "keep-armed write without an answer: the link was held %.3f s",
            held));
        return held;
    }

    /**
     * A real chunk write, asked for right after a keep-armed write, of a cell next to it: the answer it reads, or
     * null where it got none.
     */
    private CompletableFuture<byte[]> realWriteBehind() {
        CompletableFuture<byte[]> real = new CompletableFuture<>();
        BinaryProtocol bp = context.getLinkManager().getBinaryProtocol();
        byte[] content = ram.getContent().clone();
        content[OFFSET + 2]++;
        context.getLinkManager().submit(() -> {
            byte[] packet = com.rusefi.io.commands.WriteCommand.getWritePacket(bp, content, OFFSET + 2,
                OFFSET + 2, 2, 0);
            real.complete(bp.executeCommand(Integration.TS_CHUNK_WRITE_COMMAND, packet, "writeImage"));
        });
        return real;
    }

    /** The real write behind read its own error answer, not the keep-armed write's OK. */
    private static void readsItsOwnError(@org.jetbrains.annotations.Nullable byte[] own) {
        assertNotNull(own, "the real write got an answer");
        assertEquals(1, own.length, "the real write reads its own one-byte answer: " + java.util.Arrays.toString(own));
        assertEquals(Integration.TS_RESPONSE_CRC_FAILURE, own[0] & 0xFF, "the real write reads its own error answer, "
            + "not the keep-armed write's late OK: " + java.util.Arrays.toString(own));
    }

    /**
     * [tag:ve_keep_armed_in_step] G1 (a): the ECU answers the keep-armed write OK only once it has the next request,
     * later than the answer time whatever the machine's speed, and the real chunk write behind it with an error. The
     * link is put back in step before it is free: the late OK counts as the keep-armed write's answer (taken), and the
     * real write reads its own error.
     */
    @Test
    void aLateOkIsTheKeepArmedWritesOwnAndTheNextWriteReadsItsOwnError() throws Exception, IniParsingException {
        connect();
        stream.script.add(new long[]{HELD, Integration.TS_RESPONSE_OK});
        stream.script.add(new long[]{100, Integration.TS_RESPONSE_CRC_FAILURE});
        CompletableFuture<KeepArmed.Answer> answer = new CompletableFuture<>();
        live.keepArmed(OFFSET, cell(), () -> true, answer::complete);
        CompletableFuture<byte[]> real = realWriteBehind();
        readsItsOwnError(real.get(30, TimeUnit.SECONDS));
        assertEquals(KeepArmed.Answer.TAKEN, answer.get(30, TimeUnit.SECONDS), "the late OK: taken");
        assertEquals(1, stream.count(Integration.TS_READ_COMMAND), "one read put the link back in step");
    }

    /**
     * [tag:ve_keep_armed_in_step] H2: the link's send of the read that puts it back in step fails. The link is closed,
     * as the console does when a request's send fails, so it reconnects: the real write behind does not read the
     * keep-armed write's OK as its own.
     */
    @Test
    void aFailedSendOfTheReadClosesTheLink() throws Exception, IniParsingException {
        connect();
        stream.readSendFails = true;
        stream.script.add(new long[]{HELD, Integration.TS_RESPONSE_OK});
        stream.script.add(new long[]{100, Integration.TS_RESPONSE_CRC_FAILURE});
        CompletableFuture<KeepArmed.Answer> answer = new CompletableFuture<>();
        live.keepArmed(OFFSET, cell(), () -> true, answer::complete);
        byte[] own = realWriteBehind().get(30, TimeUnit.SECONDS);
        assertEquals(KeepArmed.Answer.UNANSWERED, answer.get(30, TimeUnit.SECONDS), "not taken");
        assertFalse(own != null && own.length == 1 && (own[0] & 0xFF) == Integration.TS_RESPONSE_OK,
            "the real write took the keep-armed write's OK for its own: " + java.util.Arrays.toString(own));
        assertTrue(stream.isClosed(), "the link is closed and reconnects");
        assertNull(own, "a closed link sends nothing more");
    }

    /**
     * [tag:ve_keep_armed_in_step] H2: the stream closes while the read waits for its answer. The link is free at once
     * for the reconnect, not at the end of the read's 1.5 s.
     */
    @Test
    void aStreamThatClosesWhileTheReadWaitsFreesTheLinkAtOnce() throws Exception, IniParsingException {
        connect();
        stream.answerAfter = -1;
        stream.readAfter = -1;
        stream.closeOnRead = true;
        CompletableFuture<KeepArmed.Answer> answer = new CompletableFuture<>();
        live.keepArmed(OFFSET, cell(), () -> true, answer::complete);
        CompletableFuture<Long> next = new CompletableFuture<>();
        context.getLinkManager().submit(() -> next.complete(System.nanoTime()));
        long free = next.get(30, TimeUnit.SECONDS);
        assertEquals(KeepArmed.Answer.UNANSWERED, answer.get(30, TimeUnit.SECONDS), "not taken");
        assertTrue(stream.closedAt != 0, "the stream closed");
        double after = (free - stream.closedAt) / 1e9;
        // 0.75 s is wide room for a busy machine and still far from the 1.5 s the read would wait out.
        assertTrue(after <= 0.75, String.format(Locale.ROOT, "the link was free %.3f s after the stream closed", after));
    }

    /**
     * [tag:ve_keep_armed_in_step] H2: the ECU answers the keep-armed write OK late, and the read that puts the link back
     * in step never: the OK stands when the read's time is up. The try counts as taken.
     */
    @Test
    void aLateOkStandsWhenTheReadsTimeRunsOut() throws Exception, IniParsingException {
        connect();
        stream.script.add(new long[]{HELD, Integration.TS_RESPONSE_OK});
        stream.readAfter = -1;
        assertEquals(KeepArmed.Answer.TAKEN, keepArmed(cell(), () -> true), "the ECU did say it took it");
        assertEquals(1, stream.count(Integration.TS_READ_COMMAND));
    }

    /**
     * [tag:ve_keep_armed_in_step] H2: a stale answer to something else, longer than a chunk write's, comes before the
     * keep-armed write's own OK. It is no answer to the write: the link is put back in step, the OK counts, and the
     * real write behind reads its own error.
     */
    @Test
    void aStaleLongerAnswerIsNotTheKeepArmedWritesAnswer() throws Exception, IniParsingException {
        connect();
        stream.script.add(new long[]{HELD, Integration.TS_RESPONSE_OK, STALE_NOW});
        stream.script.add(new long[]{100, Integration.TS_RESPONSE_CRC_FAILURE});
        CompletableFuture<KeepArmed.Answer> answer = new CompletableFuture<>();
        live.keepArmed(OFFSET, cell(), () -> true, answer::complete);
        readsItsOwnError(realWriteBehind().get(30, TimeUnit.SECONDS));
        assertEquals(KeepArmed.Answer.TAKEN, answer.get(30, TimeUnit.SECONDS), "its own OK: taken");
        assertEquals(1, stream.count(Integration.TS_READ_COMMAND), "one read put the link back in step");
    }

    /**
     * [tag:ve_keep_armed_in_step] A late OK with a broken CRC is no answer: the read waits for its own answer, which
     * comes later, and the real write behind reads its own error, not the read's answer.
     */
    @Test
    void aLateOkWithABrokenCrcIsNoAnswerAndTheReadWaitsForItsOwn() throws Exception, IniParsingException {
        connect();
        stream.script.add(new long[]{HELD, Integration.TS_RESPONSE_OK, BROKEN});
        stream.script.add(new long[]{100, Integration.TS_RESPONSE_CRC_FAILURE});
        stream.readAfter = 300;
        CompletableFuture<KeepArmed.Answer> answer = new CompletableFuture<>();
        live.keepArmed(OFFSET, cell(), () -> true, answer::complete);
        readsItsOwnError(realWriteBehind().get(30, TimeUnit.SECONDS));
        assertEquals(KeepArmed.Answer.UNANSWERED, answer.get(30, TimeUnit.SECONDS), "a broken OK: not taken");
    }

    /**
     * [tag:ve_keep_armed_in_step] A stale longer answer that comes while the read waits is not the read's own: the read
     * waits on, the late OK behind it counts.
     */
    @Test
    void aStaleLongerAnswerDuringTheReadIsNotTheReadsOwn() throws Exception, IniParsingException {
        connect();
        stream.script.add(new long[]{HELD, Integration.TS_RESPONSE_OK, STALE_FIRST});
        stream.script.add(new long[]{100, Integration.TS_RESPONSE_CRC_FAILURE});
        CompletableFuture<KeepArmed.Answer> answer = new CompletableFuture<>();
        live.keepArmed(OFFSET, cell(), () -> true, answer::complete);
        readsItsOwnError(realWriteBehind().get(30, TimeUnit.SECONDS));
        assertEquals(KeepArmed.Answer.TAKEN, answer.get(30, TimeUnit.SECONDS), "the OK behind the stale answer");
    }

    /** [tag:ve_keep_armed_in_step] A stream closed before the read goes out: no read is sent, the try is not taken. */
    @Test
    void aClosedStreamGetsNoRead() throws Exception, IniParsingException {
        connect();
        stream.answerAfter = -1;
        stream.closeOnWrite = true;
        assertEquals(KeepArmed.Answer.UNANSWERED, keepArmed(cell(), () -> true));
        assertTrue(stream.isClosed());
        assertEquals(0, stream.count(Integration.TS_READ_COMMAND), "no read on a closed stream");
    }

    /**
     * [tag:ve_keep_armed_backs_off] An unexpected error of the link while the keep-armed write is sent: no answer of the
     * ECU, so the try counts as unanswered (toward the back-off), not as refused.
     */
    @Test
    void anErrorOfTheLinkCountsAsNoAnswer() throws Exception, IniParsingException {
        connect();
        stream.writeSendBreaks = true;
        assertEquals(KeepArmed.Answer.UNANSWERED, keepArmed(cell(), () -> true));
    }

    /**
     * [tag:ve_keep_armed_in_step] G1 (b): the keep-armed write's answer is lost on a healthy link. The link waits the
     * answer time, sends one read, and is free as soon as that read's answer is in; the try is not taken. Measured from
     * the fake ECU's own moments, so a busy machine moves both ends alike: the read goes out no sooner than the answer
     * time after the write and well before the link's usual 10 s, and the link is free within a second of the read's
     * answer, not after the read's whole 1.5 s.
     */
    @Test
    void aLostAnswerHoldsTheLinkHalfASecondAndOneRoundTrip() throws Exception, IniParsingException {
        connect();
        stream.answerAfter = -1;
        CompletableFuture<KeepArmed.Answer> answer = new CompletableFuture<>();
        live.keepArmed(OFFSET, cell(), () -> true, answer::complete);
        CompletableFuture<Long> next = new CompletableFuture<>();
        context.getLinkManager().submit(() -> next.complete(System.nanoTime()));
        long free = next.get(30, TimeUnit.SECONDS);
        assertEquals(KeepArmed.Answer.UNANSWERED, answer.get(30, TimeUnit.SECONDS), "no answer: not taken");
        assertEquals(1, stream.count(Integration.TS_READ_COMMAND), "one read put the link back in step");
        assertEquals(2, stream.requestAt.size(), "the write and the read");
        for (int i = 0; i < 100 && stream.deliveredAt.isEmpty(); i++) {
            // The fake notes the moment right after the console has the answer.
            Thread.sleep(10);
        }
        assertEquals(1, stream.deliveredAt.size(), "only the read was answered");
        double readAfter = (stream.requestAt.get(1) - stream.requestAt.get(0)) / 1e9;
        double freeAfter = (free - stream.deliveredAt.get(0)) / 1e9;
        String what = String.format(Locale.ROOT, "the read went out %.3f s after the write; the link was free %.3f s "
            + "after the read's answer came", readAfter, freeAfter);
        System.out.println("keep-armed write without an answer: " + what);
        assertTrue(readAfter >= ANSWER_MILLIS / 1000.0 - 0.01, what);
        assertTrue(readAfter <= (ANSWER_MILLIS + SLACK_MILLIS) / 1000.0, what);
        assertTrue(freeAfter <= SLACK_MILLIS / 1000.0, what);
    }

    /**
     * [tag:ve_keep_armed_in_step] The ECU answers in order: the first one-byte answer is the write's, a later one the
     * read's. The write's OK comes once the ECU has the read, and the read is answered with a one-byte error: the ECU
     * took the write, and the try counts as taken.
     */
    @Test
    void theFirstOneByteAnswerIsTheWritesAndALaterErrorIsTheReads() throws Exception, IniParsingException {
        connect();
        stream.script.add(new long[]{HELD, Integration.TS_RESPONSE_OK});
        stream.readError = Integration.TS_RESPONSE_CRC_FAILURE;
        assertEquals(KeepArmed.Answer.TAKEN, keepArmed(cell(), () -> true), "the write's own OK counts");
        assertEquals(1, stream.count(Integration.TS_READ_COMMAND));
    }

    /**
     * [tag:ve_keep_armed_in_step] The write's OK comes once the ECU has the read, and then the stream closes while the
     * read waits for its own answer: the OK stands, the try counts as taken.
     */
    @Test
    void aLateOkStandsWhenTheStreamClosesWhileTheReadWaits() throws Exception, IniParsingException {
        connect();
        stream.script.add(new long[]{HELD, Integration.TS_RESPONSE_OK});
        stream.readAfter = -1;
        stream.closeOnRead = true;
        assertEquals(KeepArmed.Answer.TAKEN, keepArmed(cell(), () -> true), "the ECU did say it took it");
        assertTrue(stream.isClosed(), "the stream closed");
    }

    /**
     * [tag:ve_keep_armed_in_step] An unexpected error of the link while the read is sent: no answer of the ECU, so the
     * try counts as unanswered, and the stream stays open (only a failed send, an IOException, closes it).
     */
    @Test
    void anErrorOfTheLinkWhileTheReadIsSentCountsAsNoAnswerAndKeepsTheStream() throws Exception, IniParsingException {
        connect();
        stream.answerAfter = -1;
        stream.readSendBreaks = true;
        assertEquals(KeepArmed.Answer.UNANSWERED, keepArmed(cell(), () -> true));
        assertFalse(stream.isClosed(), "the stream is not closed");
    }

    /**
     * [tag:ve_keep_armed_in_step] G1 (c): the ECU answers nothing for 2 s, neither the write nor the read: the link is
     * stalled. It is free again at most 2 s after the write went out (0.5 s for the answer, 1.5 s for the read); the
     * try is not taken.
     */
    @Test
    void aStalledLinkIsHeldAtMostTwoSeconds() throws Exception, IniParsingException {
        connect();
        stream.answerAfter = -1;
        stream.readAfter = -1;
        CompletableFuture<KeepArmed.Answer> answer = new CompletableFuture<>();
        double held = linkHeldAfterLostAnswer(answer);
        assertEquals(KeepArmed.Answer.UNANSWERED, answer.get(30, TimeUnit.SECONDS), "no answer: not taken");
        assertTrue(held <= (ANSWER_MILLIS + KeepArmed.IN_STEP_MILLIS + SLACK_MILLIS) / 1000.0, String.format(
            Locale.ROOT, "the link was held %.3f s", held));
        assertTrue(held >= 1.9, String.format(Locale.ROOT, "the link waits for the read's answer: held %.3f s", held));
    }

    @Test
    void theAnswerTimeIsShort() {
        assertEquals(ANSWER_MILLIS, KeepArmed.ANSWER_MILLIS, "answer time in ms");
    }
}
