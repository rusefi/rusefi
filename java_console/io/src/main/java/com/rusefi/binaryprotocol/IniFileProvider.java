package com.rusefi.binaryprotocol;

import com.opensr5.ini.IniFileModel;
import com.rusefi.ui.StatusConsumer;
import org.jetbrains.annotations.NotNull;

import java.util.function.BooleanSupplier;

public interface IniFileProvider {
    @NotNull
    IniFileModel provide(String signature) throws IniNotFoundException;

    default IniFileModel provide(String signature, String port, long connectionGeneration)
            throws IniNotFoundException {
        return provide(signature);
    }

    default IniFileModel provide(String signature, String port, long connectionGeneration,
                                 BooleanSupplier connectionCurrent) throws IniNotFoundException {
        return provide(signature, port, connectionGeneration);
    }

    default void reportProgress(String signature, String port, long connectionGeneration,
                                BooleanSupplier connectionCurrent, com.opensr5.ini.IniLocator.LookupStage stage,
                                int completed, int total) {
    }

    default void finishProgress(String signature, String port, long connectionGeneration,
                                BooleanSupplier connectionCurrent) {
        reportProgress(signature, port, connectionGeneration, connectionCurrent,
            com.opensr5.ini.IniLocator.LookupStage.COMPLETE, 0, 0);
    }

    default void requestManualPicker(String signature, String port, long connectionGeneration,
                                     BooleanSupplier connectionCurrent) {
    }

    default void setStatusConsumer(StatusConsumer statusConsumer) {
    }

    /** The UI status sink, so the connect flow can report .ini-over-CAN download progress. */
    default StatusConsumer getStatusConsumer() {
        return StatusConsumer.VOID;
    }
}
