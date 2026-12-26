package com.rusefi.binaryprotocol.test;

import com.rusefi.autodetect.SerialAutoChecker;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.generated.Integration;
import com.rusefi.core.EngineState;
import com.rusefi.core.ObdCodeDictionary;
import com.rusefi.io.IoStream;
import com.rusefi.io.LinkDecoder;
import com.rusefi.io.tcp.CanTcpProxy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the rusEFI ECU's retained diagnostic history over an automatically selected CAN adapter. */
public final class ObdCodeReaderSandbox {
    public static void main(String[] args) throws Exception {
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
