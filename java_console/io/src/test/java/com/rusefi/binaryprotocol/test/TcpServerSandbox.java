package com.rusefi.binaryprotocol.test;

import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModeSingleton;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.IniMemberNotFound;
import com.rusefi.Listener;
import com.rusefi.core.WellKnownGauges;
import com.rusefi.io.tcp.BinaryProtocolServer;
import com.rusefi.io.tcp.EcuSimulator;
import com.rusefi.io.tcp.TcpConnector;

import java.io.IOException;

/**
 * Fully self-contained fake TCP-IP 'ECU' side of TS protocol: Java ECU simulator with the pages and
 * the output channels of the generated .ini, on the port where console looks for a simulator.
 * Point TunerStudio or rusEFI console at localhost. Writes update simulated RAM; burns
 * snapshot the page in simulated flash for the lifetime of this server process.
 *
 * @see TcpClientSandbox
 * @see BinaryProtocolServerSandbox same ECU on the port of the console proxy
 * @see EcuSimulator
 */
public class TcpServerSandbox {
    public static void main(String[] args) throws IOException {
        start(TcpConnector.DEFAULT_PORT);
    }

    static void start(int port) throws IOException {
        EcuSimulator simulator = createSimulator(IniFileModeSingleton.getInstance());
        new BinaryProtocolServer().start(simulator, port,
            parameter -> System.out.println("Java ECU is listening on port " + port), new BinaryProtocolServer.Context());
    }

    /**
     * @return ECU with all zeros in every page of the given .ini, the only thing alive is the uptime gauge
     */
    public static EcuSimulator createSimulator(IniFileModel ini) {
        IniFileMetaInfo meta = ini.getMetaInfo();
        EcuSimulator simulator = new EcuSimulator(new byte[meta.getPageSize(0)], new byte[meta.getOchBlockSize()]);
        simulator.setSignature(ini.getSignature());
        for (int pageIndex = 1; pageIndex < meta.getnPages(); pageIndex++) {
            simulator.setPage(meta.getPageIdentifier(pageIndex), new byte[meta.getPageSize(pageIndex)]);
        }

        try {
            int secondsOffset = ini.getOutputChannel(WellKnownGauges.SECONDS.getOutputChannelName()).getOffset();
            simulator.setOutputsUpdater((outputs, uptimeMs) -> {
                int seconds = (int) (uptimeMs / 1000);
                for (int i = 0; i < 4; i++) {
                    outputs[secondsOffset + i] = (byte) (seconds >> (8 * i));
                }
            });
        } catch (IniMemberNotFound e) {
            System.out.println("No uptime gauge in this .ini: " + e);
        }
        return simulator;
    }
}
