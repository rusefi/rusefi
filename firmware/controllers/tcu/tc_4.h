#pragma once

#include "tcu.h"

#if EFI_TCU
class Generic4TransmissionController: public SimpleTransmissionController {
public:
	void update(gear_e);
	void init();
	TransmissionControllerMode getMode() const {
		return TransmissionControllerMode::Generic4;
	}
protected:
	gear_e shiftingFrom = NEUTRAL;
private:
	void setTccState(gear_e gear);
	void setPcState(gear_e gear);
};

Generic4TransmissionController* getGeneric4TransmissionController();
#endif // EFI_TCU
