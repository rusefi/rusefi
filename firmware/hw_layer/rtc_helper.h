/**
 * @file rtc_helper.h
 * @brief Real Time Clock helper
 *
 * @date Feb 5, 2014
 * @author Andrey Belomutskiy, (c) 2012-2020
 * @author Nathan Schulte, (c) 2022
 */

#pragma once

#include "efitime.h"

#if EFI_UNIT_TEST
inline efidatetime_t testRtcDateTime{};
#endif

#if EFI_RTC
void initRtc();
void printRtcDateTime();
uint32_t getEpochTime();
efidatetime_t getRtcDateTime();
void setRtcDateTime(const efidatetime_t * const dateTime);

efidatetime_t convertRtcDateTimeToEfi(const RTCDateTime * const timespec);
RTCDateTime convertRtcDateTimeFromEfi(const efidatetime_t * const dateTime);
#endif // EFI_RTC

// Shared SD filename, capture header and warning-history date window.
inline bool isValidSdDateTime(const efidatetime_t& utc) {
	if (utc.year < 2016 || utc.year > 2030 || utc.month < 1 || utc.month > 12 ||
		utc.hour > 23 || utc.minute > 59 || utc.second > 59) {
		return false;
	}
	constexpr uint8_t days[] = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
	// No century exceptions in the supported window.
	const bool leapDay = utc.month == 2 && utc.year % 4 == 0;
	return utc.day >= 1 && utc.day <= days[utc.month - 1] + leapDay;
}

inline uint32_t getSdCaptureEpoch() {
#if EFI_UNIT_TEST
	const auto utc = testRtcDateTime;
#elif EFI_RTC
	const auto utc = getRtcDateTime();
#else
	constexpr efidatetime_t utc{};
#endif
	return isValidSdDateTime(utc) ? dateTimeToEpochTime(utc) : 0;
}

//void dateToString(char *buffer);
bool dateToStringShort(char *lcd_str);
