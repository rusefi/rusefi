package com.rusefi.server;

import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.binaryprotocol.RealIniFileProvider;
import com.rusefi.proxy.client.LocalApplicationProxy;
import com.rusefi.tools.online.HttpUtil;
import com.rusefi.tools.online.ProxyClient;

import java.io.IOException;

/**
 * rusEFI remote tuning proxy server: controllers and tuning applications both connect to it.
 * <p>
 * Connections are plain TCP: {@link rusEFISSLContext} does not use certificates at the moment.
 */
public class BackendLauncher {
    public static void main(String[] args) throws IOException {
        // nobody is there to pick an .ini file by hand
        BinaryProtocol.iniFileProvider = new RealIniFileProvider(false);

        UserDetailsResolver userDetailsFunction = new JsonUserDetailsResolver();

        Backend backend = new Backend(userDetailsFunction, HttpUtil.PROXY_JSON_API_HTTP_PORT);
        backend.runApplicationConnector(LocalApplicationProxy.SERVER_PORT_FOR_APPLICATIONS, parameter -> {
        });
        backend.runControllerConnector(ProxyClient.SERVER_PORT_FOR_CONTROLLERS, parameter -> {
        });
    }
}
