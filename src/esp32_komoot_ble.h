/*
 * 	esp32_komoot_ble.h
 *
 *	Version: 1.0.0
 *  Created on: Dec 14, 2018
 *  Author: Julian Stiefel
 *  License: BSD 3-Clause
 *  Description: Main file of esp32_komoot_ble_dev Arduino ESP32 software.
 *  Project created in Eclipse Sloeber.
 *  T-Display port (Dec 2026): PlatformIO build, LovyanGFX display, power
 *  button on GPIO35.
 */

#ifndef _esp32_komoot_ble_dev2_H_
#define _esp32_komoot_ble_dev2_H_
#include "Arduino.h"

#include "Connection.h"
#include "Display.h"
#include "NavFormat.h"
#include "Power.h"

void onPowerButtonHeld();

#endif /* _esp32_komoot_ble_dev2_H_ */
