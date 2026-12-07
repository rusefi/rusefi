package com.rusefi.autoupdate;

import com.rusefi.core.io.BundleInfo;

public final class FirmwareArtifactFixture {
    private FirmwareArtifactFixture() {}

    public static Autoupdate.FirmwareArtifacts checkedArtifact(String srecName, BundleInfo bundle, String signature) {
        return new Autoupdate.FirmwareArtifacts(srecName, null, bundle, signature);
    }

    public static Autoupdate.FirmwareArtifacts checkedArtifact(String srecName, BundleInfo bundle) {
        return checkedArtifact(srecName, bundle, null);
    }
}
