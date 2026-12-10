/**
 * @file	can_sniffer.cpp
 *
 * Implementation of slcan protocol
 * Inspired by https://github.com/smartgauges/ucds
 *
 * we use standard SLCAN protocol with a bus prefixes extension for 't'/'T' commands:
 * for received messages: CAN1 has no prefix, CAN2 '&', CAN3 '$'.
 * for transmitted messages: no prefix - `canSnifferTxBus` setting used, CAN1 '*', CAN2 '&', CAN3 '$'.
 *
 * @date Jul 24, 2026
 * @author Andrey Gusakov
 */

#include "pch.h"

#if (EFI_PROD_CODE && EFI_CAN_SUPPORT && EFI_USB_SERIAL) || EFI_UNIT_TEST

#include "can_sniffer.h"
#include "slcan_frame.h"

#if CAN_SNIFFER

#include "can_msg_tx.h"

#if !EFI_UNIT_TEST
void CanSniffer::ThreadTask() {
	while (!chThdShouldTerminateX()) {
		size_t len = readLine();
		if (len > 0) {
			executeCommand();
		}
	}

	chThdExit((msg_t)0x0);
}
#endif

// puts one ascii hex digit (0-9, A-F) to a string for val in range
// 0-15, returns a pointer to the next position in the string
char * CanSniffer::put_hex_digit(char * str, uint8_t val){
	char c;
	val &= 0x0f;
	if(val < 10){
		c = val + '0';
	}else{
		c = val + 'A' - 10;
	}
	*str++ = c;
	return str;
}

// puts a byte as ascii hex to a string and returns a pointer
// to the nex position in the string.
char * CanSniffer::put_hex_byte(char * str, uint8_t val)
{
	str = put_hex_digit(str, val >> 4);
	str = put_hex_digit(str, val);
	return str;
}

uint32_t CanSniffer::read_hex_number(const char * str, uint8_t len)
{
	uint32_t d = 0;
	while(len--){
		d <<= 4;
		uint8_t v = 0;
		if((*str >= '0') && (*str <= '9')) v = *str - '0';
		else if((*str >= 'A') && (*str <= 'F')) v = *str - 'A' + 10;
		else if((*str >= 'a') && (*str <= 'f')) v = *str - 'a' + 10;

		d |= v;
		str++;
	}
	return d;
}

template<typename T>
void CanSniffer::handle_can_message(const size_t busIndex, const T &cmsg, efitick_t nowNt)
{
	if (!terminal_open) {
		return;
	}

	char buf[slcan::FrameBufferSize];
	if (slcan::formatFrame(buf, busIndex, includeBus, CAN_ID(cmsg), CAN_ISX(cmsg),
		CAN_ISRTR(cmsg), cmsg.DLC, cmsg.data8, ts, static_cast<uint16_t>(NT2US(nowNt)))) {
		putstr(buf);
	}
}

bool CanSniffer::can_init(slcan_can_mode_e mode) {
	// Hardware initialization is controlled by the ECU, so this is mostly a dummy
	// or for informational prints. Bit rate change and interface restart are not supported
	// here.
	switch (mode) {
	case can_mode_close:
		efiPrintf("sniffer wants to close CAN");
		break;
	case can_mode_normal:
		// TODO: return error if baud is not equal to what ECU already set?
		efiPrintf("sniffer wants to open CAN with baud %d", baud);
		break;
	case can_mode_listen:
	case can_mode_loopback:
		break;
	}

	return true;
}

uint8_t CanSniffer::slcan_get_status() {
	uint8_t s = 0;

	// TODO:
	//s |= slcan->fifo_rx_full ? 0x01 : 0;
	//s |= slcan->fifo_tx_full ? 0x02 : 0;

	return s;
}

void CanSniffer::execute_status_command() {
	uint8_t s = slcan_get_status();

	char buf[6];
	char * str = buf;

	*str++ = 'F';
	str = put_hex_byte(str, s);
	*str++ = '\r';
	*str++ = 0;

	putstr(buf);
}

bool CanSniffer::send_can_message_from_string(const char *str, can_bus_channel_e channel) {

	if (channel == CAN_BUS_NONE) {
		channel = can_bus_channel_e(engineConfiguration->canSnifferTxBus);
	}
	// Sniffer channels are one-based, so the bus count is the highest valid channel.
	if (channel == CAN_BUS_NONE || int(channel) > EFI_CAN_BUS_COUNT) {
		return false;
	}
	char cmd = *str++; // command char
	bool IDE = cmd == 'T' || cmd == 'R'; // upercase means EID
	bool RTR = cmd == 'r' || cmd == 'R'; // the upper or lowercase r means RTR

	/* TODO: support RTR */
	if (RTR)
		return false;

	uint32_t id;
	uint8_t dlc;

	if(!IDE){ //standard identifier
		id = read_hex_number(str, 3);
		str += 3;
		if(id > 0x7ff) return false;
	}else{
		id = read_hex_number(str, 8);
		str += 8;
		if(id > 0x1fffffff) return false;
	}

	dlc = read_hex_number(str, 1);
	str += 1;
	if(dlc > 8)
		return false;

	CanTxMessage cmsg(CanCategory::SNIFFER, id, dlc, (channel - CAN_BUS_CAN1), /*isExtended*/IDE);

	if (!RTR) {
		for (uint8_t i = 0; i < dlc; i++) {
			cmsg[i] = read_hex_number(str, 2);
			str += 2;
		}
	}

	return true;
}

#if !EFI_UNIT_TEST
size_t CanSniffer::readLine() {
	size_t offset = 0;

	do {
		msg_t ret = chnGetTimeout(m_channel, TIME_MS2I(100));
		if (ret == MSG_TIMEOUT) {
			return 0;
		}
		if (ret == MSG_RESET) {
			// channel not ready...
			// do not waste cpu time
			chThdSleepMilliseconds(10);
			return 0;
		}
		if (ret < 0) {
			// add delay?
			return 0;
		}

		line[offset] = ret;
		if (line[offset] == '\r') {
			line[offset + 1] = '\0';
			return offset;
		}

		offset++;
		if (offset >= sizeof(line) - 2) {
			// no space left for \r\0 - overflow
			return 0;
		}
	} while (1);

	return 0;
}
#endif

#if EFI_UNIT_TEST
const char* CanSniffer::executeCommandForUnitTest(const char* command) {
	snprintf(line, sizeof(line), "%s", command);
	response[0] = '\0';
	executeCommand();
	return response;
}
#endif

void CanSniffer::executeCommand() {
	char *str = line;

	// custom bus prefix for 't'/'T' commands
	can_bus_channel_e channel = CAN_BUS_NONE;
	switch (*str) {
		case '*':
			channel = CAN_BUS_CAN1;
			str++;
			break;
		case '&':
			channel = CAN_BUS_CAN2;
			str++;
			break;
		case '$':
			channel = CAN_BUS_CAN3;
			str++;
			break;
	}

	switch(str[0]) {
		case 't': // transmit standard ID messages
		case 'r':
			if (transmit_enabled && send_can_message_from_string(str, channel)) {
				// Ack instantly
				putstr("z\r");
			}
			else {
				putstr("\a"); // bell
			}
			break;

		case 'T': // transmit extended ID messages
		case 'R':
			if (transmit_enabled && send_can_message_from_string(str, channel)) {
				// Ack instantly
				putstr("Z\r");
			}
			else {
				putstr("\a"); // bell
			}
			break;

		case 'O': //open terminal
			// Bit rate and interface state are controlled by the ECU.
			// The sniffer just opens its logical terminal.
			if (baudrate_configured && !terminal_open && can_init(can_mode_normal)) {
				includeBus = engineConfiguration->canSnifferIncludeBus;
				terminal_open = 1;
				transmit_enabled = 1;
				putstr("\r");
			}
			else {
				putstr("\a"); // bell
			}
			break;

		case 'L': // open terminal listen only
			if (baudrate_configured && !terminal_open && can_init(can_mode_listen)) {
				includeBus = engineConfiguration->canSnifferIncludeBus;
				terminal_open = 1;
				transmit_enabled = 0;
				putstr("\r");
			}
			else {
				putstr("\a"); // bell
			}
			break;

		case 'l': // (lower case L) open terminal in loopback mode (non standard feature)
			if (baudrate_configured && !terminal_open && can_init(can_mode_loopback)) {
				includeBus = engineConfiguration->canSnifferIncludeBus;
				terminal_open = 1;
				transmit_enabled = 1;
				putstr("\r");
			}
			else {
				putstr("\a"); // bell
			}
			break;

		case 'C': //close terminal
			// Hardware is controlled by the ECU, we only close the logical terminal.
			if (terminal_open) {
				terminal_open = 0;
				transmit_enabled = 0;
				baud = 0;
				ts = 0;
				baudrate_configured = 0;
				//can_init(can_mode_close);
				putstr("\r");
			}
			else {
				putstr("\a"); // bell
			}
			break;

		case 'I': // rusEFI trace format query (read-only): I0 legacy, I1 bus prefixes
			putstr((terminal_open ? includeBus : engineConfiguration->canSnifferIncludeBus) ? "I1\r" : "I0\r");
			break;

		case 'F': // request status
			execute_status_command();
			break;

		case 'S': //select bitrate e.g. "S4" for 125kbit
			// Bit rate change is not supported, it is controlled by the ECU.
			if (terminal_open || str[1] < '0' || str[1] > '8') {
				// any other character is also error
				// or terminal is open, we cannot set a baud rate
				putstr("\a"); // bell
			}
			else {
				baudrate_configured = 1;
				baud = str[1] - '0';
				putstr("\r");
			}
			break;

		case 'U': //setup uart baudrate
			putstr("\r");
			break;

		case 'P': //single poll
			putstr("\a"); // bell
			break;

		case 'A': //auto poll
			putstr("\a"); // bell
			break;

		case 'X': //set auto poll/send
			putstr("\r");
			break;

		case 'W': //filter
			putstr("\a"); // bell
			break;

		case 'Z': //timestamp
			if (terminal_open || (str[1] != '0' && str[1] != '1')) {
				putstr("\a"); // bell
			}
			else {
				ts = str[1] - '0';
				putstr("\r");
			}
			break;

		case 'v'://version
		case 'V'://version
			putstr("V1220\r");
			break;

		case 'N'://serial number
			putstr("N1234\r");
			break;
	}
}

void CanSniffer::putstr(const char * s)
{
#if EFI_UNIT_TEST
	snprintf(response, sizeof(response), "%s", s);
#else
	size_t l = strlen(s);

	chnWriteTimeout(m_channel, (uint8_t *)s, l, TIME_MS2I(100));
#endif
}

#if !EFI_UNIT_TEST
// Explicitly instantiate the template for the required frame types
template void CanSniffer::handle_can_message<CANTxFrame>(unsigned int, const CANTxFrame&, long long);
template void CanSniffer::handle_can_message<CANRxFrame>(unsigned int, const CANRxFrame&, long long);
#endif

#endif // CAN_SNIFFER
#endif // (EFI_PROD_CODE && EFI_CAN_SUPPORT && EFI_USB_SERIAL) || EFI_UNIT_TEST
