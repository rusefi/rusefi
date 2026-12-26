package com.rusefi.binaryprotocol.test;

import com.rusefi.autodetect.SerialAutoChecker;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.generated.Integration;
import com.rusefi.core.EngineState;
import com.rusefi.core.ObdCodeDictionary;
import com.rusefi.io.IoStream;
import com.rusefi.io.LinkDecoder;
import com.rusefi.io.can.CanAddress;
import com.rusefi.io.can.ClassicCanFrame;
import com.rusefi.io.can.NativeCanPorts;
import com.rusefi.io.can.RawCanPort;
import com.rusefi.io.can.isotp.IsoTpCanDecoder;
import com.rusefi.io.tcp.CanTcpProxy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads OBD-II codes over an automatically selected CAN adapter. Pass --history for rusEFI SD details. */
public final class ObdCodeReaderSandbox {
    private static final CanAddress FUNCTIONAL_REQUEST = new CanAddress(0x7DF, false);
    private static final CanAddress PHYSICAL_REQUEST = new CanAddress(0x7E0, false);
    private static final CanAddress RESPONSE = new CanAddress(0x7E8, false);

    public static void main(String[] args) throws Exception {
        if (args.length == 0 || (args.length == 1 && args[0].equals("--pending"))) {
            int mode = args.length == 0 ? 3 : 7;
            readObdFromBus(mode);
            return;
        }
        if (args.length != 1 || !args[0].equals("--history")) {
            throw new IllegalArgumentException("Usage: ObdCodeReaderSandbox [--pending|--history]");
        }
        for (String adapter : SandboxCommon.findCanAdapters()) {
            System.out.println("Trying " + adapter);
            try (IoStream stream = CanTcpProxy.openCanStream(adapter)) {
                String signature = SerialAutoChecker.checkResponse(stream, null);
                if (signature == null) {
                    System.out.println(adapter + " opened but no rusEFI ECU answered");
                    continue;
                }
                System.out.println("Connected over " + adapter + " to " + signature);
                readHistory(stream, System.out::println);
                return;
            } catch (IOException | RuntimeException | LinkageError e) {
                System.err.println(adapter + ": " + e.getMessage());
            }
        }
        throw new IOException("No CAN adapter returned a rusEFI diagnostic history");
    }

    private static void readObdFromBus(int mode) throws IOException {
        for (String adapter : SandboxCommon.findCanAdapters()) {
            System.out.println("Trying " + adapter);
            try (RawCanPort port = NativeCanPorts.rawPort(adapter)) {
                port.open(RESPONSE);
                List<String> codes = readObdCodes(port, mode);
                System.out.printf("OBD-II mode %02X on %s (ECU 0x7E8)%n", mode, adapter);
                if (codes.isEmpty()) {
                    System.out.println("No diagnostic codes");
                }
                codes.forEach(System.out::println);
                return;
            } catch (IOException | RuntimeException | LinkageError e) {
                System.err.println(adapter + ": " + e.getMessage());
            }
        }
        throw new IOException("No CAN adapter returned an OBD-II DTC response from 0x7E8");
    }

    static List<String> readObdCodes(RawCanPort port, int mode) throws IOException {
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        IsoTpCanDecoder decoder = new IsoTpCanDecoder() {
            @Override
            protected void onTpFirstFrame() {
                try {
                    port.send(new ClassicCanFrame(PHYSICAL_REQUEST, FLOW_CONTROL));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }

            @Override
            protected void onTpDecodeError(String error) {
                throw new UncheckedIOException(new IOException(error));
            }
        };
        port.send(new ClassicCanFrame(FUNCTIONAL_REQUEST, new byte[]{1, (byte) mode, 0, 0, 0, 0, 0, 0}));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        int positiveResponse = 0x40 + mode;
        while (System.nanoTime() < deadline) {
            int remainingMs = (int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
            Optional<ClassicCanFrame> frame = port.receive(remainingMs);
            if (!frame.isPresent()) {
                break;
            }
            if (!frame.get().getAddress().equals(RESPONSE)) {
                continue;
            }
            byte[] payload = frame.get().getPayload();
            // The same arbitration ID also carries PID and UDS replies.
            if (message.size() == 0 && !isObdReplyStart(payload, positiveResponse)) {
                continue;
            }
            try {
                byte[] segment = decoder.decodePacket(payload, payload.length);
                message.write(segment, 0, segment.length);
            } catch (UncheckedIOException e) {
                throw e.getCause();
            }
            if (decoder.isComplete()) {
                return decodeObdCodes(message.toByteArray());
            }
        }
        throw new IOException("Timed out waiting for OBD-II diagnostic codes");
    }

    private static boolean isObdReplyStart(byte[] payload, int positiveResponse) {
        if (payload.length < 2) {
            return false;
        }
        int frameType = (payload[0] & 0xff) >> 4;
        return (frameType == 0 && payload[1] == positiveResponse)
            || (frameType == 1 && payload.length >= 3 && payload[2] == positiveResponse);
    }

    private static List<String> decodeObdCodes(byte[] message) throws IOException {
        if (message.length < 2 || message.length != 2 + (message[1] & 0xff) * 2) {
            throw new IOException("OBD-II response length does not match its DTC count");
        }
        List<String> codes = new ArrayList<>();
        for (int i = 2; i < message.length; i += 2) {
            int high = message[i] & 0xff;
            codes.add(String.format("%c%X%X%02X", "PCBU".charAt(high >> 6),
                (high >> 4) & 3, high & 0xf, message[i + 1] & 0xff));
        }
        return codes;
    }

    static void readHistory(IoStream stream, Consumer<String> output) throws IOException, InterruptedException {
        int request = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
        Pattern reply = Pattern.compile("dtc " + request + " ([01]) ([01]) ((?:[0-9a-fA-F]{12}){0,8})\\.");
        Matcher[] history = new Matcher[1];
        EngineState text = new EngineState(new EngineState.EngineStateListenerImpl());
        text.replaceStringValueAction(Integration.PROTOCOL_MSG, value -> {
            Matcher match = reply.matcher(value);
            if (match.matches()) {
                history[0] = match;
            }
        });

        stream.sendPacket(BinaryProtocol.getTextCommandBytes("dtc_read " + request));
        byte[] ack = stream.getDataBuffer().getPacket("dtc_read");
        if (ack == null || ack.length != 1 || ack[0] != Integration.TS_RESPONSE_OK) {
            throw new IOException("ECU did not acknowledge dtc_read");
        }

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            stream.sendPacket(new byte[]{Integration.TS_GET_TEXT});
            int remainingMs = (int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
            byte[] packet = stream.getDataBuffer().getPacket(remainingMs, "dtc_read text");
            if (packet == null || packet.length == 0 || packet[0] != Integration.TS_RESPONSE_OK) {
                throw new IOException("Failed to read ECU console messages");
            }
            text.processNewData(new String(packet, 1, packet.length - 1, StandardCharsets.US_ASCII) + "\r\n", LinkDecoder.VOID);
            if (history[0] != null) {
                printHistory(history[0], output);
                return;
            }
            Thread.sleep(100);
        }
        throw new IOException("No dtc_read reply. Check that the connected firmware supports DTC commands.");
    }

    private static void printHistory(Matcher reply, Consumer<String> output) {
        output.accept("History ready: " + reply.group(1).equals("1")
            + ", persistence pending: " + reply.group(2).equals("1"));
        String entries = reply.group(3);
        if (entries.isEmpty()) {
            output.accept("No retained diagnostic codes");
            return;
        }
        ObdCodeDictionary dictionary = ObdCodeDictionary.getInstance();
        for (int offset = 0; offset < entries.length(); offset += 12) {
            int code = Integer.parseInt(entries.substring(offset, offset + 4), 16);
            long timestamp = Long.parseLong(entries.substring(offset + 4, offset + 12), 16);
            String firstSeen = timestamp == 0 ? "unknown" : Instant.ofEpochSecond(timestamp).toString();
            output.accept(String.format("%s  %s  (first seen %s)",
                ObdCodeDictionary.formatCode(code), dictionary.getDescription(code), firstSeen));
        }
    }
}
