package com.rusefi.io.can;

import com.devexperts.logging.Logging;
import com.rusefi.core.OsUtil;
import com.rusefi.io.IoStream;
import com.rusefi.io.LinkManager;
import peak.can.MutableInteger;
import peak.can.basic.*;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

public final class NativeCanPorts {
    private static final Logging log = Logging.getLogging(NativeCanPorts.class);

    private NativeCanPorts() {
    }

    public static List<String> listPorts() {
        return listPorts(() -> true);
    }

    public static List<String> listPorts(BooleanSupplier pcanPresent) {
        if (OsUtil.isLinux()) {
            return socketPorts(Paths.get("/sys/class/net"), System.getProperty("CAN_DEVICE_NAME"));
        }
        if (OsUtil.isWindows()) {
            return windowsPorts(() -> pcanPresent.getAsBoolean() ? detectPcanPorts() : Collections.emptyList(),
                CandleLightWinUsb::findPath);
        }
        return detectPcanPorts();
    }

    interface CandleLightDiscovery {
        String findPath() throws IOException;
    }

    static List<String> windowsPorts(Supplier<List<String>> pcan, CandleLightDiscovery candleLight) {
        List<String> ports = new ArrayList<>();
        try {
            ports.addAll(pcan.get());
        } catch (RuntimeException | LinkageError e) {
            log.debug("PCAN discovery unavailable: " + e);
        }
        try {
            String path = candleLight.findPath();
            if (path != null) {
                ports.add(CandleLightWinUsb.portName(path));
            }
        } catch (IOException | RuntimeException | LinkageError e) {
            log.info("candleLight discovery unavailable: " + e);
        }
        return ports;
    }

    private static List<String> detectPcanPorts() {
        try {
            PCANBasic api = new PCANBasic();
            if (!api.initializeAPI()) {
                return Collections.emptyList();
            }
            return pcanPorts(channel -> {
                MutableInteger condition = new MutableInteger(0);
                return api.GetValue(channel, TPCANParameter.PCAN_CHANNEL_CONDITION, condition, Integer.BYTES)
                    == TPCANStatus.PCAN_ERROR_OK && condition.getValue() != TPCANParameterValue.PCAN_CHANNEL_UNAVAILABLE.getValue();
            });
        } catch (RuntimeException | LinkageError e) {
            log.debug("PCAN channel enumeration unavailable: " + e);
            return Collections.singletonList(LinkManager.PCAN);
        }
    }

    static List<String> pcanPorts(Predicate<TPCANHandle> present) {
        List<String> ports = new ArrayList<>();
        // Keep probing the legacy default even on drivers without channel-condition support.
        ports.add(LinkManager.PCAN);
        for (TPCANHandle channel : TPCANHandle.values()) {
            if (TPCANHandle.isPCANUSBHardware(channel) && channel != PCanHelper.CHANNEL && present.test(channel)) {
                ports.add(LinkManager.PCAN + ":" + channel.name());
            }
        }
        return ports;
    }

    static List<String> socketPorts(Path interfaces, String configuredDevice) {
        List<String> ports = new ArrayList<>();
        ports.add(LinkManager.SOCKET_CAN);
        if (configuredDevice != null) {
            return ports;
        }
        try (DirectoryStream<Path> devices = Files.newDirectoryStream(interfaces)) {
            for (Path device : devices) {
                String name = device.getFileName().toString();
                try {
                    // Linux ARPHRD_CAN is 280. can0 already has the legacy SocketCAN name.
                    if (!name.equals("can0") && Files.readAllLines(device.resolve("type")).contains("280")) {
                        ports.add(LinkManager.SOCKET_CAN + ":" + name);
                    }
                } catch (IOException ignored) {
                    // An interface can disappear during enumeration.
                }
            }
        } catch (IOException e) {
            log.debug("Cannot enumerate SocketCAN interfaces: " + e);
        }
        Collections.sort(ports);
        return ports;
    }

    public static RawCanPort rawPort(String port) {
        if (LinkManager.isSlcanPort(port)) {
            return new SLCANConnector(port.substring(LinkManager.SLCAN_PREFIX.length()), 6);
        }
        if (LinkManager.isCandleLightPort(port)) {
            return new GsUsbRawPort(port, CandleLightWinUsb::open);
        }
        if (LinkManager.isSocketCan(port)) {
            return new SocketCanRawPort(socketDevice(port));
        }
        if (LinkManager.isPcanPort(port)) {
            TPCANHandle channel = port.equals(LinkManager.PCAN) ? PCanHelper.CHANNEL :
                TPCANHandle.valueOf(port.substring(LinkManager.PCAN.length() + 1));
            return new PCanRawPort(channel);
        }
        throw new IllegalArgumentException("Unknown native CAN port " + port);
    }

    public static IoStream open(String port) {
        if (LinkManager.isSocketCan(port)) {
            return SocketCANIoStream.create(socketDevice(port));
        }
        return PCanIoStream.createStream(log::info, rawPort(port));
    }

    /** Compare endpoint identity, resolving the legacy SocketCAN name exactly as open() does. */
    public static boolean isSameEndpoint(String first, String second) {
        if (first == null || second == null) {
            return false;
        }
        return first.equals(second) || (LinkManager.isSocketCan(first) && LinkManager.isSocketCan(second)
            && socketDevice(first).equals(socketDevice(second)));
    }

    static String socketDevice(String port) {
        return port.equals(LinkManager.SOCKET_CAN) ? SocketCANHelper.deviceName() :
            port.substring(LinkManager.SOCKET_CAN.length() + 1);
    }
}
