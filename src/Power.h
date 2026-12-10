/*
 * 	Power.h
 *
 *	Version: 1.1.0
 *  Created on: Dec 10, 2026 (LILYGO T-Display port of esp32_komoot_ble)
 *  License: BSD 3-Clause
 *  Description: Power button (hold to sleep, press to wake), deep sleep and
 *  battery voltage for the LILYGO T-Display. Replaces the GPIO 32 button
 *  and the ISR of the Huzzah version.
 */

#ifndef SRC_POWER_H_
#define SRC_POWER_H_

#include "Arduino.h"

// ---- Buttons --------------------------------------------------------------
// T-Display schematic: KEY1 (GPIO35) has a 100k pull-up to 3V3 and the switch
// pulls it to GND, so it is active LOW. Do NOT add an external pull-down:
// with the on-board 100k pull-up it would hold the pin near 0.3 V (= pressed).
// GPIO35 is RTC_GPIO5, so ext0 deep-sleep wake-up works on it.
#define BUTTON1_PIN 35
#define BUTTON2_PIN 0	// BOOT button, also active LOW; currently unused

#ifndef POWER_BUTTON_PIN
#define POWER_BUTTON_PIN BUTTON1_PIN
#endif
#ifndef POWER_BUTTON_ACTIVE_LEVEL
#define POWER_BUTTON_ACTIVE_LEVEL LOW
#endif
#ifndef POWER_BUTTON_HOLD_MS
#define POWER_BUTTON_HOLD_MS 2000	// hold this long to switch off
#endif

// ---- Battery --------------------------------------------------------------
// GPIO34 (ADC1_CH6) sees VBAT through a divider; GPIO14 enables it.
// The LILYGO schematic shows 100k/100k (ratio 2.0) and the factory test uses
// 2.0, but this has not been measured on this board: check with a meter and
// adjust.
#define BATTERY_ADC_PIN 34
#define BATTERY_ADC_EN_PIN 14
#ifndef BATTERY_DIVIDER_RATIO
#define BATTERY_DIVIDER_RATIO 2.0f
#endif
// Above this the board is assumed to be on USB (charger output, no cell or a
// cell being charged), so a percentage would be meaningless.
#ifndef BATTERY_USB_THRESHOLD_MV
#define BATTERY_USB_THRESHOLD_MV 4350
#endif

// Call first in setup(): releases pins held through deep sleep, enables the
// battery divider and prints the wake-up cause.
void powerBegin();

// Starts a small task that polls the power button every 20 ms. onHold is
// called once, from that task, when the button has been held for
// POWER_BUTTON_HOLD_MS. A press that is already held at boot (the one that
// woke the board) is ignored until the button has been released once.
void powerButtonBegin(void (*onHold)());

// Waits for the power button to be released (ext0 is level triggered, so a
// held button would wake the board straight away), parks the backlight and
// battery-divider pins low, arms ext0 wake-up on the power button and enters
// deep sleep. Does not return.
void powerDeepSleep();

// Battery voltage in mV at the cell (ADC reading x divider ratio), averaged.
int batteryMillivolts();
// 0..100 from a LiPo discharge table, or -1 if the voltage says USB power.
int batteryPercent(int millivolts);

// ---- Loop watchdog -------------------------------------------------------
// The BLE library can block forever (e.g. registerForNotify() waits for a
// reply the phone never sends, and a dropped link does not wake it), which
// freezes loop(): no reconnect, no 200 s sleep, battery drains. A monitor task
// restarts the board when loop() has not called watchdogFeed() for
// WATCHDOG_TIMEOUT_MS. A single loop() pass is at most ~40 s (connect timeout
// plus a 5 s scan). After WATCHDOG_MAX_RESTARTS consecutive watchdog restarts
// the board goes to deep sleep instead of looping (press BUTTON1 to wake).
#ifndef WATCHDOG_TIMEOUT_MS
#define WATCHDOG_TIMEOUT_MS 60000
#endif
#ifndef WATCHDOG_MAX_RESTARTS
#define WATCHDOG_MAX_RESTARTS 3
#endif
void watchdogBegin();				// start the monitor task (before the first scan)
void watchdogFeed();				// call from loop()
int  powerWatchdogRestarts();		// consecutive watchdog restarts before this boot
void watchdogClearRestarts();		// call after a successful navigation update

#endif /* SRC_POWER_H_ */
