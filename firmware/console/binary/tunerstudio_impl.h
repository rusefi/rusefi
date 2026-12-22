/**
 * @file tunerstudio_impl.h
 */

#pragma once

#include <cstdint>
#include <cstddef>

class TsChannelBase;

typedef enum {
	TS_PLAIN = 0,
	TS_CRC = 1
} ts_response_format_e;

class TunerStudioBase {
public:

protected:
	virtual void cmdOutputChannels(TsChannelBase* tsChannel, uint16_t offset, uint16_t count) = 0;
};

class TunerStudio : public TunerStudioBase {
public:
	int handleCrcCommand(TsChannelBase* tsChannel, char *data, int incomingPacketSize);
	bool handlePlainCommand(TsChannelBase* tsChannel, uint8_t command);

	void cmdOutputChannels(TsChannelBase* tsChannel, uint16_t offset, uint16_t count) override;
	/**
	 * this command is part of protocol initialization
	 */
	void handleQueryCommand(TsChannelBase* tsChannel, ts_response_format_e mode);
	void handleExecuteCommand(TsChannelBase* tsChannel, char *data, int incomingPacketSize);
	void handleWriteChunkCommand(TsChannelBase* tsChannel, uint16_t page, uint16_t offset, uint16_t count,
			void *content);
	// decodes a TS_CHUNK_WRITE_COMMAND frame; data points past the command byte
	void handleWriteChunkFrame(TsChannelBase* tsChannel, char *data, int payloadSize);
	void handleCrc32Check(TsChannelBase *tsChannel,  uint32_t page, uint32_t offset, uint32_t count);
	void handleBurnCommand(TsChannelBase* tsChannel, uint16_t page);
	void handleTrackedSaveCommand(TsChannelBase* tsChannel, char command, const uint8_t* data, size_t size);
	void handlePendingBurnTimeout(TsChannelBase* tsChannel);
	void handlePageReadCommand(TsChannelBase* tsChannel, uint32_t page, uint32_t offset, uint32_t count);
	void handleScatteredReadCommand(TsChannelBase* tsChannel);

private:
	void finishPendingBurn(TsChannelBase* tsChannel);
	void sendErrorCode(TsChannelBase* tsChannel, uint8_t code, /*empty line by default, use nullptr not to log*/const char *msg="");
};
