package com.rusefi.binaryprotocol;

import com.devexperts.logging.Logging;
import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageWithMeta;
import com.opensr5.io.ConfigurationImageFile;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;

import static com.devexperts.logging.Logging.getLogging;

public class BinaryProtocolLocalCache {
    private static final Logging log = getLogging(BinaryProtocol.class);

    public static final String STATE_FOLDER = "state/";
    static final String CONFIGURATION_RUSEFI_XML = STATE_FOLDER + "current_configuration.msq";
    static final String CONFIGURATION_RUSEFI_BINARY = STATE_FOLDER + "current_configuration.zip";

    public static boolean DISABLE_LOCAL_CONFIGURATION_CACHE;

    static {
        new File(BinaryProtocolLocalCache.STATE_FOLDER).mkdirs();
    }

    @NotNull
    static ConfigurationImageWithMeta getAndValidateLocallyCached(BinaryProtocol binaryProtocol, int pageSize) {
        if (DISABLE_LOCAL_CONFIGURATION_CACHE)
            return ConfigurationImageWithMeta.VOID;
        ConfigurationImageWithMeta localCached;
        try {
            localCached = ConfigurationImageFile.readFromFile(CONFIGURATION_RUSEFI_BINARY, binaryProtocol.getWireByteOrder());
        } catch (IOException e) {
            log.error("Error reading " + CONFIGURATION_RUSEFI_BINARY + ": no worries " + e);
            return ConfigurationImageWithMeta.VOID;
        }

        return isValid(binaryProtocol, localCached, pageSize) ? localCached : ConfigurationImageWithMeta.VOID;
    }

    static boolean isValid(BinaryProtocol binaryProtocol, ConfigurationImageWithMeta cached, int pageSize) {
        // The ECU checks only the requested range. After a page grows, the old prefix can still match.
        ConfigurationImage image = cached.getConfigurationImage();
        if (image == null || image.getSize() != pageSize) {
            return false;
        }
        int localCrc = IoHelper.getCrc32(image.getContent());
        log.info(String.format(CONFIGURATION_RUSEFI_BINARY + " Local cache CRC %x", localCrc));
        Integer controllerCrc = binaryProtocol.getValidatedCrcFromController(pageSize);
        return controllerCrc != null && localCrc == controllerCrc;
    }
}
