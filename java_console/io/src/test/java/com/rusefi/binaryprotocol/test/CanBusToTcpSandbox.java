package com.rusefi.binaryprotocol.test;

import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.PrimeTunerStudioCache;
import com.rusefi.autodetect.SerialAutoChecker;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.CanIniDownloader;
import com.rusefi.binaryprotocol.FsImageReader;
import com.rusefi.config.generated.Integration;
import com.rusefi.core.OsUtil;
import com.rusefi.core.Pair;
import com.rusefi.core.SignatureHelper;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.io.IoStream;
import com.rusefi.io.LinkManager;
import com.rusefi.io.can.PCanHelper;
import com.rusefi.io.can.PCanIoStream;
import com.rusefi.io.can.SLCANConnector;
import com.rusefi.io.can.SocketCANIoStream;
import com.rusefi.io.can.slcan.SlcanPortScanner;
import com.rusefi.io.tcp.BinaryProtocolProxy;
import com.rusefi.io.tcp.ServerSocketReference;
import com.rusefi.io.tcp.TcpConnector;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Manual harness: CAN bus ECU to TCP/IP TunerStudio bridge with adapter auto-detection.
 * <ol>
 * <li>Scans every supported CAN transport until a rusEFI ECU answers HELLO: SocketCAN interfaces
 * (Linux, this is also how a PEAK PCAN-USB shows up there through the kernel peak_usb driver),
 * PCANBasic (Windows PEAK driver, macOS MacCAN) and every serial port which identifies itself as
 * an SLCAN adapter (any OS).</li>
 * <li>Makes sure both the rusEFI console .ini cache and TunerStudio's ecuDef cache hold the .ini
 * of that ECU signature. A missing one is copied from the other cache, else downloaded from
 * rusefi.com, else pulled from the ECU filesystem image over CAN.</li>
 * <li>Binds local port {@link TcpConnector#DEFAULT_PORT} and relays the TS binary protocol between
 * TCP clients and the ECU. Point TunerStudio (or rusEFI console) at localhost.</li>
 * </ol>
 * Once the CAN stream closes the port is released and the scan starts over.
 * <p>
 * SocketCAN interfaces are enumerated from /sys/class/net; {@code -DCAN_DEVICE_NAME=can1} pins one.
 *
 * @see com.opensr5.ini.CanIniDownloadSandbox
 */
public class CanBusToTcpSandbox {
    private static final int SLCAN_BITRATE_500K = 6;
    private static final String SOCKET_CAN_DEVICE_PROPERTY = "CAN_DEVICE_NAME";
    private static final Path SYS_CLASS_NET = Paths.get("/sys/class/net");
    /** ARPHRD_CAN in linux/if_arp.h */
    private static final String ARPHRD_CAN = "280";
    private static final int RESCAN_PERIOD_MS = 2000;
    private static final int PROGRESS_STEP_PERCENT = 5;

    public static void main(String[] args) throws Exception {
        while (true) {
            Connection connection = scanUntilConnected();
            ServerSocketReference proxy = null;
            try {
                ensureIniCached(connection);
                proxy = BinaryProtocolProxy.createProxy(connection.stream, TcpConnector.DEFAULT_PORT,
                    BinaryProtocolProxy.ClientApplicationActivityListener.VOID, CanBusToTcpSandbox::status);
                status("Proxying " + connection + " on TCP port " + TcpConnector.DEFAULT_PORT);
                while (!connection.stream.isClosed()) {
                    Thread.sleep(500);
                }
                status(connection.port + " closed, scanning again");
            } finally {
                if (proxy != null) {
                    proxy.close();
                }
                connection.stream.close();
            }
        }
    }

    private static void status(String message) {
        System.out.println(message);
    }

    private static final class Connection {
        final String port;
        final IoStream stream;
        final String signature;

        Connection(String port, IoStream stream, String signature) {
            this.port = port;
            this.stream = stream;
            this.signature = signature;
        }

        @Override
        public String toString() {
            return port + " [" + signature + "]";
        }
    }

    private static Connection scanUntilConnected() throws InterruptedException {
        while (true) {
            Connection connection = scanOnce();
            if (connection != null) {
                return connection;
            }
            Thread.sleep(RESCAN_PERIOD_MS);
        }
    }

    /** @return the first transport on which a rusEFI ECU answers HELLO, or null */
    private static Connection scanOnce() {
        List<String> candidates = new ArrayList<>();
        // a SocketCAN candidate is "SocketCAN" or "SocketCAN:<interface>"
        for (String device : socketCanDevices()) {
            candidates.add(LinkManager.SOCKET_CAN + (device == null ? "" : ":" + device));
        }
        // no PCANBasic binding on Linux: PEAK adapters are SocketCAN interfaces there
        if (!OsUtil.isLinux() && PCanHelper.isNativeApiAvailable()) {
            candidates.add(LinkManager.PCAN);
        }
        for (SlcanPortScanner.Result result : SlcanPortScanner.scanOnce(SlcanPortScanner.Probes.REAL)) {
            if (result.type == SlcanPortScanner.Type.SLCAN) {
                candidates.add(LinkManager.SLCAN_PREFIX + result.port);
            }
        }
        if (candidates.isEmpty()) {
            status("No CAN adapter found");
            return null;
        }
        for (String candidate : candidates) {
            IoStream stream;
            try {
                stream = openCanStream(candidate);
            } catch (Throwable e) {
                // LinkageError for a missing native library, IOException/IllegalStateException for an unavailable adapter
                status(candidate + ": " + e);
                continue;
            }
            String signature = SerialAutoChecker.checkResponse(stream, null);
            if (signature != null && signature.startsWith(Integration.PROTOCOL_SIGNATURE_PREFIX)) {
                status(candidate + ": rusEFI ECU [" + signature + "]");
                return new Connection(candidate, stream, signature);
            }
            status(candidate + ": adapter opened, no rusEFI ECU answered");
            stream.close();
        }
        return null;
    }

    /**
     * @return SocketCAN interfaces to try; a null element stands for the SocketCANHelper default
     */
    private static List<String> socketCanDevices() {
        List<String> devices = new ArrayList<>();
        if (!OsUtil.isLinux()) {
            return devices;
        }
        if (System.getProperty(SOCKET_CAN_DEVICE_PROPERTY) != null) {
            devices.add(null);
            return devices;
        }
        try (Stream<Path> interfaces = Files.list(SYS_CLASS_NET)) {
            interfaces.sorted().forEach(netInterface -> {
                try {
                    String type = new String(Files.readAllBytes(netInterface.resolve("type")), StandardCharsets.US_ASCII).trim();
                    if (ARPHRD_CAN.equals(type)) {
                        devices.add(netInterface.getFileName().toString());
                    }
                } catch (IOException ignored) {
                    // not a network device we can classify
                }
            });
        } catch (IOException e) {
            status("Cannot list " + SYS_CLASS_NET + ": " + e);
        }
        return devices;
    }

    private static IoStream openCanStream(String port) throws IOException {
        IoStream stream;
        if (LinkManager.PCAN.equals(port)) {
            stream = PCanIoStream.createStream();
        } else if (LinkManager.isSlcanPort(port)) {
            stream = SLCANConnector.createStream(port.substring(LinkManager.SLCAN_PREFIX.length()), SLCAN_BITRATE_500K);
        } else if (port.startsWith(LinkManager.SOCKET_CAN)) {
            if (port.length() > LinkManager.SOCKET_CAN.length()) {
                // SocketCANHelper reads the interface name from this property on every open
                System.setProperty(SOCKET_CAN_DEVICE_PROPERTY, port.substring(LinkManager.SOCKET_CAN.length() + 1));
                try {
                    stream = SocketCANIoStream.createStream();
                } finally {
                    System.clearProperty(SOCKET_CAN_DEVICE_PROPERTY);
                }
            } else {
                stream = SocketCANIoStream.createStream();
            }
        } else {
            throw new IllegalArgumentException("Not a CAN port: " + port);
        }
        if (stream == null) {
            throw new IOException("Error opening " + port);
        }
        return stream;
    }

    /**
     * Never fails the bridge: TunerStudio can still be pointed at an .ini by hand.
     */
    private static void ensureIniCached(Connection connection) {
        String signature = connection.signature;
        try {
            Pair<String, String> location = SignatureHelper.getUrl(signature);
            String consoleIni = SignatureHelper.downloadMatchingIniIfNotAvailable(location, false, signature);
            String tsIni = PrimeTunerStudioCache.findInTunerStudioCache(signature);
            status("Console .ini cache: " + (consoleIni == null ? "missing" : consoleIni));
            status("TunerStudio .ini cache: " + (tsIni == null ? "missing" : tsIni));
            if (consoleIni != null && tsIni != null) {
                return;
            }
            if (consoleIni == null && tsIni != null) {
                consoleIni = SignatureHelper.importIntoCache(signature, new File(tsIni));
            }
            if (consoleIni == null) {
                status("Trying rusefi.com for the .ini");
                consoleIni = SignatureHelper.downloadMatchingIniIfNotAvailable(location, true, signature);
            }
            if (consoleIni == null) {
                consoleIni = downloadIniFromEcu(connection);
            }
            if (consoleIni == null) {
                status("Signature [" + signature + "] is not cacheable, .ini not stored");
                return;
            }
            status("Console .ini cache: " + consoleIni);
            if (tsIni == null) {
                IniFileModel iniFileModel = IniFileReaderUtil.readIniFile(consoleIni);
                PrimeTunerStudioCache.prime(iniFileModel, consoleIni);
                tsIni = PrimeTunerStudioCache.findInTunerStudioCache(signature);
                status("TunerStudio .ini cache: " + (tsIni == null ? "not available, is TunerStudio installed?" : tsIni));
            }
        } catch (Exception e) {
            status("Could not get the .ini for [" + signature + "]: " + e);
        }
    }

    /** Prints one line per {@link #PROGRESS_STEP_PERCENT} of the FS image; called on the communication thread. */
    private static final class ConsoleProgress implements FsImageReader.ProgressListener {
        private final long start = System.currentTimeMillis();
        private int lastStep = -1;

        @Override
        public void onProgress(int bytesRead, int totalBytes) {
            int step = (int) (100L * bytesRead / totalBytes) / PROGRESS_STEP_PERCENT;
            // a smaller step means the read restarted with the fallback chunk size
            if (step == lastStep) {
                return;
            }
            lastStep = step;
            long elapsedMs = System.currentTimeMillis() - start;
            String rate = bytesRead == 0 || elapsedMs == 0 ? "" : ", " + (bytesRead * 1000L / elapsedMs) + " bytes/s";
            status(".ini download: " + step * PROGRESS_STEP_PERCENT + "% " + bytesRead + "/" + totalBytes + " bytes" + rate);
        }

        @Override
        public void onVerifying() {
            status(".ini download: verifying CRC");
        }
    }

    /** @return console cache file, or null if the signature cannot be turned into a cache entry */
    private static String downloadIniFromEcu(Connection connection) throws Exception {
        status("Downloading the .ini from the ECU via " + connection.port + ", this takes a while");
        byte[] image;
        try (LinkManager linkManager = new LinkManager()) {
            BinaryProtocol bp = new BinaryProtocol(linkManager, connection.stream);
            long start = System.currentTimeMillis();
            image = (byte[]) linkManager.COMMUNICATION_EXECUTOR
                .submit(() -> FsImageReader.readImage(bp, new ConsoleProgress()))
                .get(5, TimeUnit.MINUTES);
            status("Got CRC-validated FS image, " + image.length + " bytes in " + (System.currentTimeMillis() - start) + "ms");
        }
        byte[] ini = CanIniDownloader.extractIni(image);
        // rejects an .ini whose signature differs from the ECU signature
        return SignatureHelper.importIntoCache(connection.signature, ini);
    }
}
