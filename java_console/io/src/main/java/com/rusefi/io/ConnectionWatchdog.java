package com.rusefi.io;

import com.devexperts.logging.Logging;
import com.rusefi.Timeouts;
import com.rusefi.binaryprotocol.BinaryProtocol;

import javax.swing.*;

import java.util.concurrent.atomic.AtomicBoolean;

import static com.devexperts.logging.Logging.getLogging;

/**
 * todo: open question if it's OK to use AWT timer in headless cases?
 */
public class ConnectionWatchdog {
    private static final Logging log = getLogging(ConnectionWatchdog.class);

    private final Timer reconnectTimer;
    private final LinkManager linkManager;
    private final AtomicBoolean restartPending = new AtomicBoolean();
    private volatile boolean paused;
    private static boolean isCreated;
    private static ConnectionWatchdog instance;

    ConnectionWatchdog(int timeoutMs, LinkManager linkManager) {
        this.linkManager = linkManager;
        reconnectTimer = new Timer(timeoutMs, e -> {
            queueRestart(null);
            // mark alive right after restart attempt
            onDataArrived();
        });
    }

    public synchronized static void init(LinkManager linkManager) {
        if (isCreated)
            return; // only one instance is needed
        isCreated = true;
        instance = new ConnectionWatchdog(Timeouts.CONNECTION_RESTART_DELAY, linkManager);
        instance.start();
    }

    static synchronized void canTransportFailed(LinkManager linkManager, BinaryProtocol failed) {
        if (instance != null && instance.linkManager == linkManager) {
            instance.queueRestart(failed);
        }
    }

    void queueRestart(BinaryProtocol failed) {
        if (paused || linkManager.isDisconnectedByUser() || !restartPending.compareAndSet(false, true)) {
            return;
        }
        linkManager.execute(() -> {
            try {
                if (paused || linkManager.isDisconnectedByUser()) {
                    return;
                }
                if (failed != null) {
                    if (linkManager.getBinaryProtocol() != failed || !failed.isClosed()) {
                        return;
                    }
                    log.info("Reconnecting after CAN transport failure");
                } else {
                    log.info("ConnectionWatchdog.reconnectTimer restarting: " + Timeouts.CONNECTION_RESTART_DELAY);
                }
                linkManager.restart();
            } finally {
                restartPending.set(false);
            }
        });
    }

    /**
     * Temporarily suppress the watchdog reconnect timer. Use this when a firmware flash
     * or other operation owns the port exclusively so the watchdog does not race it. [tag:better_ux_for_flashing]
     */
    public synchronized static void pause() {
        if (instance != null) {
            instance.pauseReconnects();
            log.info("ConnectionWatchdog paused");
        }
    }

    void pauseReconnects() {
        paused = true;
        reconnectTimer.stop();
    }

    /**
     * Resume the watchdog after {@link #pause()}. The timer restarts its full delay.
     */
    public synchronized static void resume() {
        if (instance != null) {
            instance.paused = false;
            instance.reconnectTimer.restart();
            log.info("ConnectionWatchdog resumed");
        }
    }

    /** True once the console has connected and the watchdog retries a lost link (false while paused for a flash). */
    public synchronized static boolean isRunning() {
        return instance != null && !instance.paused && instance.reconnectTimer.isRunning();
    }

    void start() {
        HeartBeatListeners.INSTANCE.addListener(this::onDataArrived);
        onDataArrived();
    }

    private void onDataArrived() {
        /**
         * this timer will reconnect
         */
        if (!paused) {
            reconnectTimer.restart();
        }
    }
}
