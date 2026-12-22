package com.rusefi.io.commands;

import com.devexperts.logging.Logging;
import com.rusefi.binaryprotocol.BinaryProtocol;
import com.rusefi.config.generated.Integration;

import static com.rusefi.binaryprotocol.IoHelper.checkResponseCode;
import static com.rusefi.binaryprotocol.IoHelper.putShort;
import static com.rusefi.config.generated.Integration.TS_RESPONSE_BURN_OK;

/**
 * Legacy track of [tag:legacy_burn_vs_tracked_save]: sends 'B' exactly as TunerStudio does and never
 * starts a tracked save. Success means the ECU accepted the request, not that flash was written.
 * Console code should call {@link BinaryProtocol#burn} or {@link BinaryProtocol#burnPage} instead;
 * both tracks are explained at BinaryProtocol.savePage().
 */
public class BurnCommand {
    private static final Logging log = Logging.getLogging(BurnCommand.class);

    public static boolean execute(BinaryProtocol bp) {
        return execute(bp, 0);
    }

    /**
     * Page-aware burn: firmware routes e.g. TS_PAGE_LUA to burnExtraFlashPage, so burning
     * the page the data was written to is required for secondary pages to persist.
     */
    public static boolean execute(BinaryProtocol bp, int pageIndex) {
        byte[] response = bp.executeCommand(Integration.TS_BURN_COMMAND, packPage(bp, pageIndex), "burn");
        boolean isExpectedBurnResponseCode = checkResponseCode(response, (byte) TS_RESPONSE_BURN_OK);
        if (response == null) {
            log.warn("empty BURN response on " + bp.getStream());
            return false;
        }
        boolean isExpectedBurnResponseLength = response.length == 1;
        return isExpectedBurnResponseCode && isExpectedBurnResponseLength;
    }

    /** @return the page argument, or null for single-page controllers, whose 'B' takes none */
    private static byte[] packPage(BinaryProtocol bp, int pageIndex) {
        if (bp.isSinglePageController()) {
            return null;
        }
        // same 16-bit wire encoding as ByteRange.packPageOffsetAndSize
        byte[] page = new byte[2];
        putShort(page, 0, ByteRange.toWire16(pageIndex, bp.getWireByteOrder()));
        return page;
    }
}
