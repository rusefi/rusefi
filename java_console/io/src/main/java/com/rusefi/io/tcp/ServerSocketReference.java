package com.rusefi.io.tcp;

import com.rusefi.core.FileUtil;

import java.io.Closeable;
import java.net.ServerSocket;

public class ServerSocketReference implements Closeable {
    private final ServerSocket serverSocket;
    private final Thread acceptThread;

    public ServerSocketReference(ServerSocket serverSocket) {
        this(serverSocket, null);
    }

    ServerSocketReference(ServerSocket serverSocket, Thread acceptThread) {
        this.serverSocket = serverSocket;
        this.acceptThread = acceptThread;
    }

    @Override
    public void close() {
        FileUtil.close(serverSocket);
        // A blocked accept can retain the port until it unwinds, even after close returns.
        if (acceptThread == null || acceptThread == Thread.currentThread() || !serverSocket.isClosed()) {
            return;
        }
        boolean interrupted = false;
        while (acceptThread.isAlive()) {
            try {
                acceptThread.join();
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    public boolean isClosed() {
        return serverSocket.isClosed();
    }

    /**
     * @return the port actually bound, useful when the server was started on port 0 (ephemeral)
     */
    public int getLocalPort() {
        return serverSocket.getLocalPort();
    }
}
