package com.rusefi.binaryprotocol.test;

import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IoHelper;
import com.rusefi.config.generated.Integration;
import com.rusefi.core.Pair;
import com.rusefi.core.SignatureHelper;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.io.LinkManager;
import com.rusefi.io.tcp.TcpConnector;
import com.rusefi.io.tcp.TcpIoStream;

import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.TimeUnit;

/**
 * Manual harness: reads every TS protocol page of the controller behind a TCP
 * bridge (see {@link CanBusToTcpSandbox}) with per-command timing, the way
 * TunerStudio reads the full controller.  Reports the CRC ('k') and chunked
 * read ('R') latency for each page and flags commands slow enough to blow
 * TunerStudio's blockReadTimeout, to localize which page stalls a slow
 * transport like CAN ISO-TP.
 * <p>
 * Usage: start CanBusToTcpSandbox (or any TS-protocol TCP server), then run
 * this against localhost:{@link TcpConnector#DEFAULT_PORT}.
 */
public class ProxyPageReadSandbox {
    /** TunerStudio default blockReadTimeout is 3000ms, rusEFI .ini ships the same value */
    private static final int SLOW_COMMAND_MS = 3000;

    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : TcpConnector.LOCALHOST;
        int port = args.length > 1 ? Integer.parseInt(args[1]) : TcpConnector.DEFAULT_PORT;

        Socket socket = new Socket(host, port);
        TcpIoStream stream = new TcpIoStream("page-read-sandbox", socket);
        String signature = BinaryProtocol.getSignature(stream);
        System.out.println("Connected to " + host + ":" + port + " [" + signature + "]");

        Pair<String, String> location = SignatureHelper.getUrl(signature);
        String iniPath = SignatureHelper.downloadMatchingIniIfNotAvailable(location, false, signature);
        if (iniPath == null) {
            throw new IllegalStateException("No cached .ini for [" + signature + "], run CanBusToTcpSandbox first");
        }
        System.out.println("Using .ini " + iniPath);
        IniFileModel ini = IniFileReaderUtil.readIniFile(iniPath);

        boolean probe = args.length > 2 && "probe".equals(args[2]);
        try (LinkManager linkManager = new LinkManager()) {
            BinaryProtocol bp = new BinaryProtocol(linkManager, stream);
            bp.setIniFileForUnitTest(ini);
            linkManager.COMMUNICATION_EXECUTOR
                .submit(probe ? () -> probeTunerStudioPageBytes(bp) : () -> readAllPages(bp, ini))
                .get(30, TimeUnit.MINUTES);
        }
        System.exit(0);
    }

    /**
     * Replays the exact wire bytes TunerStudio produces from the .ini pageIdentifier string
     * ("\x00\x01" sent verbatim), to measure how the controller handles them.
     */
    private static void probeTunerStudioPageBytes(BinaryProtocol bp) {
        // page bytes 00 01, offset 00 00, count 01 00 - verbatim TunerStudio page-1 request
        byte[] tsStylePacket = {0x00, 0x01, 0x00, 0x00, 0x01, 0x00};
        for (char opcode : new char[]{Integration.TS_CRC_CHECK_COMMAND, Integration.TS_READ_COMMAND}) {
            long start = System.currentTimeMillis();
            byte[] response = bp.executeCommand(opcode, tsStylePacket.clone(), "probe " + opcode);
            long took = System.currentTimeMillis() - start;
            System.out.printf("probe '%c' page bytes 00 01: %dms, response %s%n", opcode, took, describe(response));
        }
    }

    private static void readAllPages(BinaryProtocol bp, IniFileModel ini) {
        IniFileMetaInfo meta = ini.getMetaInfo();
        int nPages = meta.getnPages();
        int blockingFactor = ini.getBlockingFactor();
        System.out.println("Reading " + nPages + " page(s), blockingFactor " + blockingFactor);
        boolean allGood = true;
        for (int pageIndex = 0; pageIndex < nPages; pageIndex++) {
            int pageIdentifier = meta.getPageIdentifier(pageIndex);
            int pageSize = meta.getPageSize(pageIndex);
            System.out.printf("%n=== page %d identifier=0x%04X size=%d ===%n", pageIndex, pageIdentifier, pageSize);

            Integer controllerCrc = timedCrc(bp, pageIdentifier, pageSize);

            byte[] content = new byte[pageSize];
            long pageStart = System.currentTimeMillis();
            long slowestChunkMs = 0;
            boolean readOk = true;
            for (int offset = 0; offset < pageSize; offset += blockingFactor) {
                int chunk = Math.min(pageSize - offset, blockingFactor);
                long start = System.currentTimeMillis();
                byte[] response = bp.executeCommand(Integration.TS_READ_COMMAND,
                    bp.smartPacketPrefix(pageIdentifier, offset, chunk),
                    "R page=" + pageIdentifier + " offset=" + offset + " size=" + chunk);
                long took = System.currentTimeMillis() - start;
                slowestChunkMs = Math.max(slowestChunkMs, took);
                String slow = took >= SLOW_COMMAND_MS ? "  <<< exceeds TS blockReadTimeout" : "";
                if (!IoHelper.checkResponseCode(response) || response.length != chunk + 1) {
                    System.out.printf("R offset=%5d size=%4d FAILED in %dms, response %s%s%n",
                        offset, chunk, took, describe(response), slow);
                    readOk = false;
                    break;
                }
                System.arraycopy(response, 1, content, offset, chunk);
                System.out.printf("R offset=%5d size=%4d ok in %4dms%s%n", offset, chunk, took, slow);
            }
            if (!readOk) {
                allGood = false;
                continue;
            }
            long pageTook = System.currentTimeMillis() - pageStart;
            int localCrc = IoHelper.getCrc32(content);
            String crcState = controllerCrc == null ? "controller CRC unavailable"
                : controllerCrc == localCrc ? "CRC match" : String.format("CRC MISMATCH controller=0x%08X", controllerCrc);
            allGood &= controllerCrc != null && controllerCrc == localCrc;
            System.out.printf("page %d complete: %d bytes in %dms, slowest chunk %dms, local CRC 0x%08X, %s%n",
                pageIndex, pageSize, pageTook, slowestChunkMs, localCrc, crcState);
        }
        System.out.println();
        System.out.println(allGood ? "SUCCESS: full controller read, all CRCs match"
            : "FAILURE: see per-page details above");
    }

    private static Integer timedCrc(BinaryProtocol bp, int pageIdentifier, int pageSize) {
        long start = System.currentTimeMillis();
        byte[] response = bp.executeCommand(Integration.TS_CRC_CHECK_COMMAND,
            bp.smartPacketPrefix(pageIdentifier, 0, pageSize),
            "k page=" + pageIdentifier);
        long took = System.currentTimeMillis() - start;
        String slow = took >= SLOW_COMMAND_MS ? "  <<< exceeds TS blockReadTimeout" : "";
        if (IoHelper.checkResponseCode(response) && response.length == 5) {
            // CRC responses are big-endian, see BinaryProtocol#getValidatedCrcFromController
            int crc = ByteBuffer.wrap(response, 1, 4).order(ByteOrder.BIG_ENDIAN).getInt();
            System.out.printf("k CRC 0x%08X in %4dms%s%n", crc, took, slow);
            return crc;
        }
        System.out.printf("k FAILED in %dms, response %s%s%n", took, describe(response), slow);
        return null;
    }

    private static String describe(byte[] response) {
        if (response == null) {
            return "null (timeout?)";
        }
        StringBuilder sb = new StringBuilder("code=" + (response[0] & 0xff) + " length=" + response.length);
        return sb.toString();
    }
}
