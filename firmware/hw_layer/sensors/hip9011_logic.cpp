/*
 * @file HIP9011_logic.cpp
 *
 *  Created on: Jan 3, 2019
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#include "pch.h"

/* getCylinderKnockBank */
#include "knock_logic.h"
#include "hip9011_logic.h"

#if EFI_HIP_9011_LOGIC || EFI_UNIT_TEST

/*==========================================================================*/
/* Local definitions.														*/
/*==========================================================================*/

/*==========================================================================*/
/* Local variables and types.												*/
/*==========================================================================*/

/**
 * These are HIP9011 magic values - integrator time constants in uS
 */
const int integratorValues[INT_LOOKUP_SIZE] = {
/* 00 */ 40,  45,  50,  55,  60,  65,  70,  75,
/* 08 */ 80,  90, 100, 110, 120, 130, 140, 150,
/* 16 */160, 180, 200, 220, 240, 260, 280, 300,
/* 24 */320, 360, 400, 440, 480, 520, 560, 600
};

const float gainLookupInReverseOrder[GAIN_LOOKUP_SIZE] = {
/* 00 */0.111f, 0.118f, 0.125f, 0.129f, 0.133f, 0.138f, 0.143f, 0.148f,
/* 08 */0.154f, 0.160f, 0.167f, 0.174f, 0.182f, 0.190f, 0.200f, 0.211f,
/* 16 */0.222f, 0.236f, 0.250f, 0.258f, 0.267f, 0.276f, 0.286f, 0.296f,
/* 24 */0.308f, 0.320f, 0.333f, 0.348f, 0.364f, 0.381f, 0.400f, 0.421f,
/* 32 */0.444f, 0.471f, 0.500f, 0.548f, 0.567f, 0.586f, 0.607f, 0.630f,
/* 40 */0.654f, 0.680f, 0.708f, 0.739f, 0.773f, 0.810f, 0.850f, 0.895f,
/* 48 */0.944f, 1.000f, 1.063f, 1.143f, 1.185f, 1.231f, 1.280f, 1.333f,
/* 56 */1.391f, 1.455f, 1.523f, 1.600f, 1.684f, 1.778f, 1.882f, 2.000f
};

const float bandFreqLookup[BAND_LOOKUP_SIZE] = {
/* 00 */ 1.22f,  1.26f,  1.31f,  1.35f,  1.40f,  1.45f,  1.51f,  1.57f,
/* 08 */ 1.63f,  1.71f,  1.78f,  1.87f,  1.96f,  2.07f,  2.18f,  2.31f,
/* 16 */ 2.46f,  2.54f,  2.62f,  2.71f,  2.81f,  2.92f,  3.03f,  3.15f,
/* 24 */ 3.28f,  3.43f,  3.59f,  3.76f,  3.95f,  4.16f,  4.39f,  4.66f,
/* 32 */ 4.95f,  5.12f,  5.29f,  5.48f,  5.68f,  5.90f,  6.12f,  6.37f,
/* 40 */ 6.64f,  6.94f,  7.27f,  7.63f,  8.02f,  8.46f,  8.95f,  9.50f,
/* 48 */10.12f, 10.46f, 10.83f, 11.22f, 11.65f, 12.10f, 12.60f, 13.14f,
/* 56 */13.72f, 14.36f, 15.07f, 15.84f, 16.71f, 17.67f, 18.76f, 19.98f
};

/*==========================================================================*/
/* Forward declarations														*/
/*==========================================================================*/

/*==========================================================================*/
/* Exported.																*/
/*==========================================================================*/

HIP9011::HIP9011(Hip9011HardwareInterface *hardware) {
	this->hw = hardware;
}

int HIP9011::sendCommand(uint8_t cmd) {
	return hw->sendSyncCommand(cmd, NULL);
}

int HIP9011::sendCommandGetReply(uint8_t cmd, uint8_t *reply) {
	return hw->sendSyncCommand(cmd, reply);
}

/**
 * @return frequency band we are interested in
 */
int HIP9011::getBandIndex(float freq) {
	int i = findIndexMsg("freq", bandFreqLookup, BAND_LOOKUP_SIZE, freq);
	if (i < 0)
		i = 0;
	if (i > BAND_LOOKUP_SIZE - 1)
		i = BAND_LOOKUP_SIZE - 1;

	return i;
}

int HIP9011::getGainIndex(float gain) {
	int i = findIndexMsg("fGain", gainLookupInReverseOrder, GAIN_LOOKUP_SIZE, gain);
	if (i < 0)
		i = 0;
	if (i > GAIN_LOOKUP_SIZE - 1)
		i = GAIN_LOOKUP_SIZE - 1;

	/* reverse order */
	return GAIN_LOOKUP_SIZE - 1 - i;
}

/**
 * 'TC is typically TINT/(2*Pi*VOUT)'
 * Knock Sensor Training TPIC8101, page 24
 */
float HIP9011::getRpmByAngleWindowAndTimeUs(int timeUs, float p_angleWindowWidth) {
	/**
	 * TINT = TC * 2 * PI * VOUT
	 */
	float integrationTimeUs = timeUs * 2 * CONST_PI * HIP9011_ANALOG_OUTPUT_MAX;
	/**
	 * rpm = 60 seconds / time
	 * '60000000' because revolutions per MINUTE in uS conversion
	 */
	float windowWidthMult = p_angleWindowWidth / 360.0f;
	return (60.0f * 1000.0f * 1000.0f) / integrationTimeUs * windowWidthMult;
}

/**
 *
 * We know the set of possible integration times, we know the knock detection window width
 */
void HIP9011::prepareRpmLookup(void) {
	/**
	 * out binary search method needs increasing order thus the reverse order here
	 */
	for (int i = 0; i < INT_LOOKUP_SIZE; i++) {
		rpmLookup[i] = getRpmByAngleWindowAndTimeUs(integratorValues[INT_LOOKUP_SIZE - i - 1], angleWindowWidth);
	}
}

int HIP9011::getIntegrationIndexByRpm(float rpm) {
	int i = findIndexMsg("getIbR", rpmLookup, INT_LOOKUP_SIZE, rpm);
	return i == -1 ? INT_LOOKUP_SIZE - 1 : INT_LOOKUP_SIZE - i - 1;
}

int HIP9011::getIntegrationTimeByIndex(int index) {
	return integratorValues[index & 0x1f];
}

void HIP9011::setAngleWindowWidth(float new_angleWindowWidth) {
	if (new_angleWindowWidth < 0) {
#if EFI_PROD_CODE
		warning(ObdCode::CUSTOM_KNOCK_WINDOW, "invalid knock window");
#endif
		new_angleWindowWidth = 0;
	}
	// float '==' is totally appropriate here
	if (angleWindowWidth == new_angleWindowWidth)
		return; // exit if value has not change
	angleWindowWidth = new_angleWindowWidth;
	prepareRpmLookup();
}

bool HIP9011::handleSettings(float rpm, float degrees, float bandKhz, float gain, uint8_t new_prescaler) {
	int ret;

	setAngleWindowWidth(degrees);

	uint8_t new_integratorIdx = getIntegrationIndexByRpm(rpm);
	uint8_t new_gainIdx = getGainIndex(gain);
	uint8_t new_bandIdx = getBandIndex(bandKhz);

	if (gainIdx != new_gainIdx) {
		ret = sendCommand(SET_GAIN_CMD(new_gainIdx));
		if (ret == 0)
			gainIdx = new_gainIdx;
	}
	if (intergratorIdx != new_integratorIdx) {
		ret = sendCommand(SET_INTEGRATOR_CMD(new_integratorIdx));
		if (ret == 0)
			intergratorIdx = new_integratorIdx;
	}
	if (bandIdx != new_bandIdx) {
		ret = sendCommand(SET_BAND_PASS_CMD(new_bandIdx));
		if (ret == 0)
			bandIdx = new_bandIdx;
	}
	if (prescaler != new_prescaler) {
		ret = sendCommand(SET_PRESCALER_CMD(new_prescaler));
		if (ret == 0)
			prescaler = new_prescaler;
	}
	return gainIdx == new_gainIdx && intergratorIdx == new_integratorIdx &&
		bandIdx == new_bandIdx && prescaler == new_prescaler;
}

int HIP9011::cylinderToChannelIdx(int cylinder) {
	/* TODO: hip9011 inputs to bank mapping? */
	return getCylinderKnockBank(cylinder);
}

int HIP9011::handleChannel() {
	int ret;

	/* we did not receive any callback from spark logic with valid cylinder yet */
	if (cylinderNumber < 0)
		return -1;

	/* find next firing cylinder */
	/* MAGIC +1 -1, couse getNextFiringCylinderId expect cylinders to start from 1 */
	expectedCylinderNumber = getNextFiringCylinderId((cylinderNumber + 1)) - 1;

	int nextChannelIdx = cylinderToChannelIdx(expectedCylinderNumber);
	if (nextChannelIdx == channelIdx)
		return 0;

	ret = sendCommand(SET_CHANNEL_CMD(nextChannelIdx));
	if (ret)
		return ret;

	channelIdx = nextChannelIdx;

	return 0;
}

int HIP9011::readValueAndHandleChannel() {

	/* we did not receive any callback from spark logic with valid cylinder yet */
	if (cylinderNumber < 0)
		return -1;

	/* find next firing cylinder */
	/* MAGIC +1 -1, couse getNextFiringCylinderId expect cylinders to start from 1 */
	expectedCylinderNumber = getNextFiringCylinderId((cylinderNumber + 1)) - 1;

	return readValueAndSelectChannel(cylinderToChannelIdx(expectedCylinderNumber));
}

int HIP9011::readValueAndSelectChannel(uint8_t nextChannelIdx) {
	int ret;
	uint8_t rx[2];

	/* use cached values, let handleSettings take care of settings update */
	/* don't care about rx'ed data now */
	ret = sendCommand(SET_PRESCALER_CMD(prescaler));
	if (ret)
		return ret;

	/* reply from Set Prescaler CMD -> D7 to D0 of the digital integrator output */
	ret = sendCommandGetReply(SET_CHANNEL_CMD(nextChannelIdx), &rx[0]);
	if (ret)
		return ret;

	/* Same connand to get reply for previous command:
	 * reply from Select the channel CMD -> D9 to D8 of difital integrator output and six zeroes */
	ret = sendCommandGetReply(SET_CHANNEL_CMD(nextChannelIdx), &rx[1]);
	if (ret)
		return ret;

	channelIdx = nextChannelIdx;

	/* D9..D8 in high bits */
	rx[1] = (rx[1] >> 6) & 0x03;

	/* return digital integrator value */
	return (rx[0] | (rx[1]  << 8));
}

int Hip9011HardwareInterface::checkResponseAdvMode(uint8_t tx, uint8_t rx) {
	int ret = 0;

	/* check reply */
	if ((rx & rep_mask) != rep_value)
		ret = -1;

	/* extract mask and value for next reply */
	if ((tx & 0xe0) == SET_PRESCALER_CMD(0)){
		/* D7 to D0 of digital integrator output */
		rep_mask  = 0x00;
		rep_value = 0x00;
	} else if ((tx & 0xfe) == SET_CHANNEL_CMD(0)) {
		/* D9 to D8 of digital integrator output and six zeroes */
		rep_mask  = 0x3f;
		rep_value = 0x00;
	} else if ((tx & 0xc0) == SET_BAND_PASS_CMD(0)) {
		rep_mask  = 0xff;
		rep_value = SET_BAND_PASS_REP;
	} else if ((tx & 0xc0) == SET_GAIN_CMD(0)) {
		rep_mask  = 0xff;
		rep_value = SET_GAIN_REP;
	} else if ((tx & 0xe0) == SET_INTEGRATOR_CMD(0)) {
		rep_mask  = 0xff;
		rep_value = SET_INTEGRATOR_REP;
	} else if ((tx & 0xff) == SET_ADVANCED_MODE_CMD) {
		rep_mask  = 0xff;
		rep_value = SET_ADVANCED_MODE_REP;
	} else {
		/* unknown */
		rep_mask  = 0x00;
		rep_value = 0x00;
	}

	return ret;
}

int HIP9011::testAdvancedMode() {
	int ret;
	uint8_t ret0, ret1, ret2;

	/* do not care about configuration values, we meed replyes only.
	 * correct values will be uploaded later */

	/* A control byte is written to the SDI and shifted with the MSB
	 * first. The response byte on the SDO is shifted out with the MSB
	 * first. The response byte corresponds to the previous command.
	 * Therefore, the SDI shifts in a control byte n and shifts out a
	 * response command byte n − 1. */
	ret = hw->sendSyncCommand(SET_BAND_PASS_CMD(0), NULL);
	if (ret)
		return ret;
	ret = hw->sendSyncCommand(SET_GAIN_CMD(0), &ret0);
	if (ret)
		return ret;
	ret = hw->sendSyncCommand(SET_INTEGRATOR_CMD(0), &ret1);
	if (ret)
		return ret;
	ret = hw->sendSyncCommand(SET_INTEGRATOR_CMD(0), &ret2);
	if (ret)
		return ret;

	/* magic reply bytes from DS Table 2 */
	if ((ret0 == SET_BAND_PASS_REP) &&
		(ret1 == SET_GAIN_REP) &&
		(ret2 == SET_INTEGRATOR_REP))
		return 0;

	return -1;
}

#endif // EFI_HIP_9011_LOGIC
