package com.rusefi.io.can;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/** Classic CAN, channel zero. Wire format: candle-usb/candleLight_fw/include/gs_usb.h. */
final class GsUsbRawPort implements RawCanPort {
    private static final int HOST_FORMAT = 0;
    private static final int BITTIMING = 1;
    private static final int MODE = 2;
    private static final int BT_CONST = 4;
    private static final int DEVICE_CONFIG = 5;
    private static final int EXTENDED = 0x80000000;
    private static final int RTR = 0x40000000;
    private static final int ERROR = 0x20000000;
    private static final int FRAME_SIZE = 20;
    private static final int MAX_STALE_PACKETS = 512;

    interface Usb extends AutoCloseable {
        void control(int request, boolean input, byte[] data) throws IOException;
        void write(byte[] frame) throws IOException;
        int read(byte[] frame, int timeoutMs) throws IOException;
        @Override void close();
    }

    interface Opener {
        Usb open(String port) throws IOException;
    }

    private final String port;
    private final Opener opener;
    // Reads must not block writes (including ISO-TP flow control). Close waits for both
    // bounded transfers before freeing WinUSB, and a queued close takes priority over new I/O.
    private final ReentrantReadWriteLock lifetime = new ReentrantReadWriteLock(true);
    private final AtomicInteger echo = new AtomicInteger();
    private Usb usb;
    private CanAddress receiveAddress;
    private volatile CanAddress extraAddress;

    GsUsbRawPort(String port, Opener opener) {
        this.port = port;
        this.opener = opener;
    }

    @Override
    public String describe() {
        return port + " at 500 kbit/s";
    }

    @Override
    public void acceptAlso(CanAddress address) {
        extraAddress = address;
    }

    @Override
    public void open(CanAddress address) throws IOException {
        lifetime.writeLock().lock();
        try {
            if (usb != null) {
                throw new IOException(port + " is already open");
            }
            Usb device = opener.open(port);
            try {
                device.control(HOST_FORMAT, false, words(0x0000beef));
                byte[] config = new byte[12];
                device.control(DEVICE_CONFIG, true, config);
                byte[] timing = new byte[40];
                device.control(BT_CONST, true, timing);
                // icount is the highest channel index, not the count.
                if (config[3] != 0 || littleEndian(timing).getInt(4) != 48_000_000) {
                    throw new IOException("candleLight requires a single channel and a 48 MHz CAN clock");
                }
                device.control(MODE, false, words(0, 0));
                // Mode reset stops new traffic, but old USB IN packets can survive a handle change.
                drainStoppedChannel(device);
                // 48 MHz / (BRP 6 * (1 + 6 + 7 + 2)) = 500 kbit/s, sample point 87.5%.
                device.control(BITTIMING, false, words(6, 7, 2, 1, 6));
                device.control(MODE, false, words(1, 0));
                receiveAddress = address;
                usb = device;
            } finally {
                if (usb == null) {
                    device.close();
                }
            }
        } catch (LinkageError | RuntimeException e) {
            throw new IOException("Cannot initialize candleLight WinUSB", e);
        } finally {
            lifetime.writeLock().unlock();
        }
    }

    private static void drainStoppedChannel(Usb device) throws IOException {
        byte[] packet = new byte[64];
        for (int i = 0; i <= MAX_STALE_PACKETS; i++) {
            // A zero timeout would wait indefinitely in WinUSB.
            if (device.read(packet, 2) == 0) {
                return;
            }
        }
        throw new IOException("candleLight receive queue did not drain while stopped");
    }

    private static ByteBuffer littleEndian(byte[] data) {
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static byte[] words(int... values) {
        byte[] result = new byte[Integer.BYTES * values.length];
        littleEndian(result).asIntBuffer().put(values);
        return result;
    }

    private Usb current() throws IOException {
        if (usb == null) {
            throw new IOException(port + " is closed");
        }
        return usb;
    }

    @Override
    public void send(ClassicCanFrame frame) throws IOException {
        CanAddress address = frame.getAddress();
        byte[] payload = frame.getPayload();
        byte[] packet = new byte[FRAME_SIZE];
        littleEndian(packet).putInt(echo.getAndIncrement() & Integer.MAX_VALUE)
            .putInt(address.getId() | (address.isExtended() ? EXTENDED : 0))
            .put((byte) payload.length);
        System.arraycopy(payload, 0, packet, 12, payload.length);
        lifetime.readLock().lock();
        try {
            current().write(packet);
        } finally {
            lifetime.readLock().unlock();
        }
    }

    @Override
    public Optional<ClassicCanFrame> receive(int timeoutMs) throws IOException {
        if (timeoutMs < 0) {
            throw new IllegalArgumentException("timeoutMs must not be negative");
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        // Read a full USB packet so WinUSB cannot truncate a longer frame to a valid-looking 20 bytes.
        byte[] packet = new byte[64];
        int remaining = timeoutMs;
        do {
            lifetime.readLock().lock();
            try {
                // WinUSB interprets a zero pipe timeout as infinite.
                int size = current().read(packet, Math.max(1, Math.min(100, remaining)));
                if (size != 0) {
                    ClassicCanFrame frame = decode(packet, size);
                    if (frame != null) {
                        return Optional.of(frame);
                    }
                }
            } finally {
                lifetime.readLock().unlock();
            }
            remaining = (int) TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
        } while (remaining > 0);
        return Optional.empty();
    }

    private ClassicCanFrame decode(byte[] packet, int size) throws IOException {
        if (size != FRAME_SIZE || packet[9] != 0) {
            throw new IOException("Invalid candleLight packet length or channel");
        }
        ByteBuffer data = littleEndian(packet);
        int echoId = data.getInt();
        int id = data.getInt();
        int dlc = Byte.toUnsignedInt(packet[8]);
        if ((packet[10] & 1) != 0 || (id & ERROR) != 0) {
            throw new IOException("candleLight receive overflow or CAN bus error");
        }
        if (echoId != -1 || (id & RTR) != 0) {
            return null;
        }
        boolean extended = (id & EXTENDED) != 0;
        if (dlc > 8 || packet[10] != 0 || (!extended && id > 0x7ff)) {
            throw new IOException("Invalid candleLight Classic CAN frame");
        }
        CanAddress address = new CanAddress(id & ~EXTENDED, extended);
        if (!address.equals(receiveAddress) && !address.equals(extraAddress)) {
            return null;
        }
        return new ClassicCanFrame(address, Arrays.copyOfRange(packet, 12, 12 + dlc));
    }

    @Override
    public void close() throws IOException {
        lifetime.writeLock().lock();
        try {
            if (usb != null) {
                try (Usb device = usb) {
                    usb = null;
                    device.control(MODE, false, words(0, 0));
                }
            }
        } finally {
            lifetime.writeLock().unlock();
        }
    }
}
