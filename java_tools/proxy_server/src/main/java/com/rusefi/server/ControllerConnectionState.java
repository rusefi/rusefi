package com.rusefi.server;

import com.devexperts.logging.Logging;
import com.opensr5.ini.IniFileModel;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.IniNotFoundException;
import com.rusefi.binaryprotocol.IoHelper;
import com.rusefi.config.generated.Integration;
import com.rusefi.core.ISensorHolder;
import com.rusefi.core.OutputChannelSnapshot;
import com.rusefi.core.SensorNames;
import com.rusefi.core.WellKnownGauges;
import com.rusefi.proxy.client.LocalApplicationProxy;
import com.rusefi.core.SignatureHelper;
import com.rusefi.auth.AuthTokenUtil;
import com.rusefi.binaryprotocol.IncomingDataBuffer;
import com.rusefi.core.Pair;
import com.rusefi.core.SensorsHolder;
import com.rusefi.io.IoStream;
import com.rusefi.io.commands.HelloCommand;
import com.rusefi.io.tcp.TcpIoStream;
import com.rusefi.core.FileUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.net.Socket;

import static com.devexperts.logging.Logging.getLogging;

public class ControllerConnectionState {
    private static final Logging log = getLogging(ControllerConnectionState.class);
    private final Socket clientSocket;
    private final UserDetailsResolver userDetailsResolver;

    private boolean isClosed;
    private IoStream stream;
    private IncomingDataBuffer incomingData;
    /**
     * Data from controller
     */
    private SessionDetails sessionDetails;
    /**
     * user info from rusEFI database based on auth token
     */
    private UserDetails userDetails;
    private ControllerKey controllerKey;

    private final TwoKindSemaphore twoKindSemaphore = new TwoKindSemaphore();
    private final SensorsHolder sensorsHolder = new SensorsHolder();
    private final Birthday birthday = new Birthday();
    private int outputRoundAroundDuration;
    /**
     * Output channels which the controllers list shows
     */
    private static final String[] GAUGES = {WellKnownGauges.RPMGauge.getOutputChannelName(), SensorNames.COOLANT};
    @Nullable
    private IniFileModel iniFile;

    public ControllerConnectionState(Socket clientSocket, UserDetailsResolver userDetailsResolver) {
        this.clientSocket = clientSocket;
        this.userDetailsResolver = userDetailsResolver;
        try {
            stream = new TcpIoStream("[backend-controller connector] ", clientSocket);
            incomingData = stream.getDataBuffer();
        } catch (IOException e) {
            close();
        }
    }

    public Birthday getBirthday() {
        return birthday;
    }

    public int getOutputRoundAroundDuration() {
        return outputRoundAroundDuration;
    }

    public IoStream getStream() {
        return stream;
    }

    public ControllerKey getControllerKey() {
        return controllerKey;
    }

    public void close() {
        isClosed = true;
        FileUtil.close(clientSocket);
    }

    @Override
    public String toString() {
        return "ControllerConnectionState{" +
                "userDetails=" + userDetails +
                ", sessionDetails=" + sessionDetails +
                ", controllerKey=" + controllerKey +
                ", isClosed=" + isClosed +
                ", twoKindSemaphore=" + twoKindSemaphore +
                '}';
    }

    public void requestControllerInfo() throws IOException {
        HelloCommand.send(stream);
        String jsonString = HelloCommand.getHelloResponse(incomingData);
        if (jsonString == null) {
            throw new IOException("Invalid HELLO response");
        }
        sessionDetails = SessionDetails.valueOf(jsonString);
        if (!AuthTokenUtil.isToken(sessionDetails.getAuthToken())) {
            throw new IOException("Invalid token in " + jsonString);
        }

        log.info(sessionDetails.getAuthToken() + " New client: " + sessionDetails.getControllerInfo());
        userDetails = userDetailsResolver.apply(sessionDetails.getAuthToken());
        if (userDetails == null) {
            throw new IOException("Unable to resolve " + sessionDetails.getAuthToken());
        }
        Pair<String, String> p = SignatureHelper.getUrl(sessionDetails.getControllerInfo().getSignature());
        if (p == null)
            throw new IOException("Invalid signature response");
        try {
            iniFile = BinaryProtocol.iniFileProvider.provide(sessionDetails.getControllerInfo().getSignature());
        } catch (IniNotFoundException | RuntimeException e) {
            // relay does not need the .ini, only the gauges on the controllers list do
            log.info("No .ini for " + sessionDetails.getControllerInfo().getSignature() + ": " + e);
        }

        controllerKey = new ControllerKey(userDetails.getUserId(), sessionDetails.getControllerInfo());
        log.info("User " + userDetails);
    }

    public UserDetails getUserDetails() {
        return userDetails;
    }

    public SessionDetails getSessionDetails() {
        return sessionDetails;
    }

    /**
     * Requests the whole output channels frame: this works for every controller, whatever its layout is.
     * Gauges are decoded only if we know the .ini of this controller.
     */
    public void getOutputs() throws IOException {
        long start = System.currentTimeMillis();
        stream.sendPacket(LocalApplicationProxy.KEEP_ALIVE_REQUEST);

        byte[] packet = incomingData.getPacket("outputs");
        outputRoundAroundDuration = (int) (System.currentTimeMillis() - start);
        if (packet == null)
            throw new IOException("getOutputs: No response");
        if (!IoHelper.checkResponseCode(packet))
            throw new IOException("getOutputs: error code " + (packet.length == 0 ? "none" : Integer.toString(packet[0] & 0xFF)));
        if (iniFile == null)
            return;
        OutputChannelSnapshot snapshot = OutputChannelSnapshot.full(packet);
        for (String channel : GAUGES) {
            Double value = ISensorHolder.tryReadOutputChannel(snapshot, packet, channel, iniFile, channel);
            if (value != null)
                sensorsHolder.setValue(value, channel);
        }
    }

    @NotNull
    public TwoKindSemaphore getTwoKindSemaphore() {
        return twoKindSemaphore;
    }

    @NotNull
    public SensorsHolder getSensorsHolder() {
        return sensorsHolder;
    }

    public void grabOutputs(Backend backend) {
        try {
            getOutputs();
        } catch (IOException e) {
            log.error("grabOutputs " + this, e);
            backend.close(this);
        }
    }

    public void invokeOnlineCommand(byte command) throws IOException {
        byte[] packet = new byte[2];
        packet[0] = Integration.TS_ONLINE_PROTOCOL;
        packet[1] = command;
        stream.sendPacket(packet);
    }
}
