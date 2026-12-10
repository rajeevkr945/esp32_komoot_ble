/*
 * 	NavFormat.h
 *
 *	Version: 1.1.0
 *  Created on: Dec 10, 2026 (LILYGO T-Display port of esp32_komoot_ble)
 *  License: BSD 3-Clause
 *  Description: Hardware-independent helpers for the Komoot BLE Connect
 *  characteristic (parsing) and the distance text (formatting). They use no
 *  Arduino or ESP-IDF calls so they can be unit-tested on a PC.
 */

#ifndef SRC_NAVFORMAT_H_
#define SRC_NAVFORMAT_H_

#include <stdint.h>
#include <stddef.h>
#include <stdio.h>

/*
 * Layout of the characteristic value (unchanged from the original firmware):
 *   [0..3]  identifier (only compared in notifyCallback)
 *   [4]     direction  -> index into nav_symbols[]
 *   [5..8]  distance in metres, uint32 little-endian
 *   [9..]   street name, UTF-8, runs to the end of the value
 */
struct NavPacket {
	uint8_t direction;
	uint32_t distance;
	const char* street;		// points into the caller's buffer
	size_t streetLen;
};

enum NavParseResult {
	NAV_TOO_SHORT,	// length <= 4: same "no data" case as the original guard
	NAV_INCOMPLETE,	// 5..8 bytes: the original aborted in value.substr(9)
	NAV_OK
};

/*
 * value must stay valid while the NavPacket is used. If the buffer is
 * NUL-terminated at len (std::string / Arduino String both are), street can
 * be used as a C string, exactly like the original street.c_str().
 */
inline NavParseResult parseNavPacket(const uint8_t* value, size_t len, NavPacket* out)
{
	if (len <= 4) {
		return NAV_TOO_SHORT;
	}
	if (len < 9) {
		return NAV_INCOMPLETE;
	}
	out->direction = value[4];
	// Bytes are read as uint8_t so values >= 0x80 cannot sign-extend into
	// the higher bytes.
	out->distance = (uint32_t)value[5]
			| ((uint32_t)value[6] << 8)
			| ((uint32_t)value[7] << 16)
			| ((uint32_t)value[8] << 24);
	out->street = (const char*)(value + 9);
	out->streetLen = len - 9;
	return NAV_OK;
}

/*
 * Unit rules of the original Display::drawNavigationScreen():
 *   distance > 9999 m     -> "> km"
 *   1000 .. 9999 m        -> km with one decimal ("1.2" + "km")
 *   < 1000 m              -> metres rounded to 10 m ("990" + "m")
 * The number is written to num and the unit is returned, so the display can
 * draw them in different font sizes. Rounding is half-up, as Arduino round()
 * does for positive values.
 *
 * One deliberate fix: the original built the decimal digit separately as
 * round((d % 1000) / 100), so 1950..1999 m rendered as "1.10km". Here
 * tenths of a km are rounded first, so 1950 m -> "2.0km".
 */
inline const char* formatDistance(uint32_t metres, char* num, size_t numSize)
{
	if (metres > 9999) {
		snprintf(num, numSize, ">");
		return "km";
	}
	if (metres >= 1000) {
		unsigned long tenths = ((unsigned long)metres + 50UL) / 100UL;
		snprintf(num, numSize, "%lu.%lu", tenths / 10UL, tenths % 10UL);
		return "km";
	}
	unsigned long rounded = (((unsigned long)metres + 5UL) / 10UL) * 10UL;
	snprintf(num, numSize, "%lu", rounded);
	return "m";
}

#endif /* SRC_NAVFORMAT_H_ */
