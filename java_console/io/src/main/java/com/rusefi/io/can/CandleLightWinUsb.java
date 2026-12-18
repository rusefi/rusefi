package com.rusefi.io.can;

import com.rusefi.core.OsUtil;
import com.rusefi.io.LinkManager;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.PointerByReference;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Windows x64 binding for the USB interface advertised by upstream candleLight firmware. */
final class CandleLightWinUsb implements GsUsbRawPort.Usb {
    // DeviceInterfaceGUIDs in candleLight_fw/src/usbd_gs_can.c, in Windows GUID byte order.
    private static final byte[] GUID = {
        0x08, 0x43, 0x5b, (byte) 0xc1, (byte) 0xd3, 0x04, (byte) 0xe6, 0x11,
        (byte) 0xb3, (byte) 0xea, 0x60, 0x57, 0x18, (byte) 0x9e, 0x64, 0x43
    };
    private static final String HARDWARE_ID = "#vid_1d50&pid_606f&mi_00#";
    private static final byte IN = (byte) 0x81;
    private static final byte OUT = 0x02;
    private static final int PIPE_TRANSFER_TIMEOUT = 3;
    private static final int ERROR_SEM_TIMEOUT = 121;

    interface Devices extends Library {
        int CM_Get_Device_Interface_List_SizeW(int[] chars, byte[] guid, Pointer device, int flags);
        int CM_Get_Device_Interface_ListW(byte[] guid, Pointer device, byte[] paths, int chars, int flags);
    }

    interface Kernel extends Library {
        Pointer CreateFileW(WString path, int access, int share, Pointer security, int mode, int flags, Pointer template);
        boolean CloseHandle(Pointer file);
    }

    interface WinUsb extends Library {
        boolean WinUsb_Initialize(Pointer file, PointerByReference handle);
        boolean WinUsb_Free(Pointer handle);
        boolean WinUsb_SetPipePolicy(Pointer handle, byte pipe, int policy, int length, int[] value);
        boolean WinUsb_ControlTransfer(Pointer handle, long setup, byte[] data, int length, int[] actual, Pointer async);
        boolean WinUsb_ReadPipe(Pointer handle, byte pipe, byte[] data, int length, int[] actual, Pointer async);
        boolean WinUsb_WritePipe(Pointer handle, byte pipe, byte[] data, int length, int[] actual, Pointer async);
    }

    // Do not resolve Windows libraries when the cross-platform tuner starts.
    private static final class Api {
        static final Devices DEVICES = Native.load("cfgmgr32", Devices.class);
        static final Kernel KERNEL = Native.load("kernel32", Kernel.class);
        static final WinUsb USB = Native.load("winusb", WinUsb.class);
    }

    private final Pointer file;
    private final Pointer handle;
    private int readTimeout;

    private CandleLightWinUsb(Pointer file, Pointer handle) {
        this.file = file;
        this.handle = handle;
    }

    static String findPath() throws IOException {
        String arch = System.getProperty("os.arch", "");
        if (!OsUtil.isWindows() || !("amd64".equalsIgnoreCase(arch) || "x86_64".equalsIgnoreCase(arch))) {
            return null;
        }
        int[] chars = new int[1];
        int status = Api.DEVICES.CM_Get_Device_Interface_List_SizeW(chars, GUID, null, 0);
        if (status != 0) {
            throw new IOException("Cannot size candleLight device list: " + status);
        }
        if (chars[0] <= 1) {
            return null;
        }
        byte[] paths = new byte[chars[0] * 2];
        status = Api.DEVICES.CM_Get_Device_Interface_ListW(GUID, null, paths, chars[0], 0);
        if (status != 0) {
            // The device list may have changed. The next discovery pass retries.
            throw new IOException("Cannot enumerate candleLight devices: " + status);
        }
        return selectPath(new String(paths, StandardCharsets.UTF_16LE));
    }

    static String selectPath(String paths) throws IOException {
        String match = null;
        for (String path : paths.split("\0")) {
            if (path.toLowerCase(Locale.ROOT).contains(HARDWARE_ID)) {
                if (match != null) {
                    throw new IOException("Connect only one candleLight adapter");
                }
                match = path;
            }
        }
        return match;
    }

    static String portName(String path) throws IOException {
        String normalized = path.toLowerCase(Locale.ROOT);
        int id = normalized.indexOf(HARDWARE_ID);
        int start = id + HARDWARE_ID.length();
        int end = normalized.indexOf('#', start);
        if (id < 0 || end <= start) {
            throw new IOException("Missing candleLight device instance");
        }
        return LinkManager.CANDLE_LIGHT + ":" + normalized.substring(start, end);
    }

    static CandleLightWinUsb open(String port) throws IOException {
        String path = findPath();
        if (path == null || !portName(path).equals(port)) {
            throw new IOException(port + " is no longer attached; check WinUSB on interface 0");
        }
        // Exclusive GENERIC_READ | GENERIC_WRITE, OPEN_EXISTING, FILE_FLAG_OVERLAPPED.
        Pointer file = Api.KERNEL.CreateFileW(new WString(path), 0xc0000000, 0, null, 3, 0x40000000, null);
        if (Pointer.nativeValue(file) == -1L) {
            int error = Native.getLastError();
            throw new IOException("Cannot open " + port + " (Windows error " + error + "); close other CAN tools");
        }
        PointerByReference ref = new PointerByReference();
        try {
            check(Api.USB.WinUsb_Initialize(file, ref), "initialize");
            CandleLightWinUsb device = new CandleLightWinUsb(file, ref.getValue());
            device.timeout(OUT, 200);
            return device;
        } catch (IOException | LinkageError | RuntimeException e) {
            if (ref.getValue() != null) {
                Api.USB.WinUsb_Free(ref.getValue());
            }
            Api.KERNEL.CloseHandle(file);
            throw e;
        }
    }

    private static void check(boolean success, String action) throws IOException {
        if (!success) {
            throw new IOException("WinUSB " + action + " failed: Windows error " + Native.getLastError());
        }
    }

    private void timeout(byte pipe, int millis) throws IOException {
        check(Api.USB.WinUsb_SetPipePolicy(handle, pipe, PIPE_TRANSFER_TIMEOUT, Integer.BYTES, new int[]{millis}),
            "set transfer timeout");
    }

    @Override
    public void control(int request, boolean input, byte[] data) throws IOException {
        // WINUSB_SETUP_PACKET is passed by value in one x64 register. Device-wide requests
        // use wValue 1; all other requests address CAN channel zero. wIndex is interface 0.
        int value = request == 0 || request == 5 ? 1 : 0;
        long setup = (input ? 0xc1L : 0x41L) | ((long) request << 8) | ((long) value << 16) | ((long) data.length << 48);
        int[] actual = new int[1];
        check(Api.USB.WinUsb_ControlTransfer(handle, setup, data, data.length, actual, null), "request " + request);
        if (actual[0] != data.length) {
            throw new IOException("Short WinUSB control transfer: request " + request);
        }
    }

    @Override
    public void write(byte[] frame) throws IOException {
        int[] actual = new int[1];
        check(Api.USB.WinUsb_WritePipe(handle, OUT, frame, frame.length, actual, null), "write");
        if (actual[0] != frame.length) {
            throw new IOException("Short candleLight write");
        }
    }

    @Override
    public int read(byte[] frame, int timeoutMs) throws IOException {
        if (readTimeout != timeoutMs) {
            timeout(IN, timeoutMs);
            readTimeout = timeoutMs;
        }
        int[] actual = new int[1];
        if (!Api.USB.WinUsb_ReadPipe(handle, IN, frame, frame.length, actual, null)) {
            int error = Native.getLastError();
            if (error == ERROR_SEM_TIMEOUT) {
                return 0;
            }
            throw new IOException("WinUSB read failed: Windows error " + error);
        }
        return actual[0];
    }

    @Override
    public void close() {
        try {
            Api.USB.WinUsb_Free(handle);
        } finally {
            Api.KERNEL.CloseHandle(file);
        }
    }
}
