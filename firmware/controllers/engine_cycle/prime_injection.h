/*
 * @file prime_injection.h

 */

#pragma once

#include "engine_module.h"
#include "rusefi_types.h"
#include "scheduler.h"
#include "prime_injection_generated.h"

class PrimeController : public EngineModule, public prime_injection_s {
public:
	void onIgnitionStateChanged(bool ignitionOn) override;
	void onSlowCallback() override;

	floatms_t getPrimeDuration() const;

	void onPrimeStart();
	void onPrimeEnd();

	// Called for each primary trigger tooth, before decoding: no synchronization needed
	void onTriggerTooth();

	bool isPriming() const {
		return m_isPriming;
	}

private:
	CylinderMask m_primeOutputsMask = 0;

	// Teeth left before the tooth-counted pulse, 0 = not armed
	uint8_t m_teethUntilPrime = 0;

	void firePrimePulse();

	static void onPrimeStartAdapter(PrimeController* instance) {
		instance->onPrimeStart();
	}

	static void onPrimeEndAdapter(PrimeController* instance) {
		instance->onPrimeEnd();
	}

	uint32_t getKeyCycleCounter() const;
	void setKeyCycleCounter(uint32_t count);
};
