package com.rusefi.ts_plugin;

import com.rusefi.core.ui.FrameHelper;
import com.rusefi.ts_plugin.ui.RemoteTab;

/**
 * Visual sandbox for the TS plugin "remote" tab.
 *
 * @see PluginBodySandbox
 */
public class RemoteTabSandbox {
    public static void main(String[] args) {
        new FrameHelper().showFrame(new RemoteTab().getContent());
    }
}
