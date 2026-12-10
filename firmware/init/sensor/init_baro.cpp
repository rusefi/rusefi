#include "pch.h"

#if EFI_LPS2X
#include "lps25.h"

static Lps25 device;

#if EFI_PROD_CODE
static Lps25Thread driver(device);
#endif

void initBaro() {
	// If there's already an external (analog) baro sensor configured,
	// don't configure the internal one.
	if (Sensor::hasSensor(SensorType::BarometricPressure)) {
		return;
	}

#if WITH_BARO_INFO
	addConsoleAction("baroinfo", [](){ device.showDiagnostics(); });
#endif // WITH_BARO_INFO

	if (device.init(engineConfiguration->lps25BaroSensorScl, engineConfiguration->lps25BaroSensorSda)) {
#if EFI_PROD_CODE
		driver.init();
#endif
		return;
	}
}
#endif // EFI_LPS2X
