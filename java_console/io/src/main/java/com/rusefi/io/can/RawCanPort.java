package com.rusefi.io.can;

import java.io.IOException;
import java.util.Optional;

/** Blocking Classic CAN port. Implementations must make close safe to call repeatedly. */
public interface RawCanPort extends AutoCloseable {
    void open(CanAddress receiveAddress) throws IOException;

    void send(ClassicCanFrame frame) throws IOException;

    Optional<ClassicCanFrame> receive(int timeoutMs) throws IOException;

    @Override
    void close() throws IOException;

    /** Transport and endpoint for log messages, for example the adapter channel or serial port. */
    default String describe() {
        return getClass().getSimpleName();
    }
}
