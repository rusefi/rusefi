/**
 * @file global_mocks.cpp
 */

#include "pch.h"

#include "trigger_central.h"
#include "console_io.h"
#include "tooth_logger.h"

// Dispatcher tests do not start the console or the composite acquisition worker.
CommandHandler console_line_callback = nullptr;
CompositeBuffer* GetToothLoggerBufferNonblocking() { return nullptr; }
void ReturnToothLoggerBuffer(CompositeBuffer*) { }

bool verboseMode = false;

efitimems_t getTimeNowMs() {
	return US2MS(getTimeNowUs());
}

void initLogging(LoggingWithStorage *logging, const char *name) {
}

void onCliCaseError(const char *token) {
}

void onCliDuplicateError(const char *token) {
}

void onCliOverflowError() {
}
