/*
 * 	Power.cpp
 *
 *	Version: 1.1.0
 *  Created on: Dec 10, 2026 (LILYGO T-Display port of esp32_komoot_ble)
 *  License: BSD 3-Clause
 *  Description: Power button (hold to sleep, press to wake), deep sleep and
 *  battery voltage for the LILYGO T-Display.
 */

#include "Power.h"
#include "LGFX_TDisplay.h"	// TDISPLAY_TFT_BL
#include "driver/gpio.h"
#include "esp_sleep.h"

static void (*s_onHold)() = nullptr;

#include "esp_system.h"
#define WD_MAGIC 0x57444F47u	// "WDOG"
static RTC_NOINIT_ATTR uint32_t s_wdMagic;
static RTC_NOINIT_ATTR uint32_t s_wdCount;
static volatile uint32_t s_lastFeed = 0;

static bool powerButtonPressed()
{
	return digitalRead(POWER_BUTTON_PIN) == POWER_BUTTON_ACTIVE_LEVEL;
}

// Drive a pin low and keep it low through deep sleep. Both pins used here
// (GPIO4, GPIO14) are RTC pads, so the hold survives deep sleep.
static void parkPinLow(int pin)
{
	gpio_num_t gpio = (gpio_num_t)pin;
	gpio_reset_pin(gpio);	// detaches LEDC (backlight PWM) from the pad
	gpio_set_direction(gpio, GPIO_MODE_OUTPUT);
	gpio_set_level(gpio, 0);
	gpio_hold_en(gpio);
}

void powerBegin()
{
	// Release the pins powerDeepSleep() latched, otherwise the backlight
	// cannot be switched on again after wake-up.
	gpio_hold_dis((gpio_num_t)TDISPLAY_TFT_BL);
	gpio_hold_dis((gpio_num_t)BATTERY_ADC_EN_PIN);

	pinMode(POWER_BUTTON_PIN, INPUT);	// GPIO34..39 have no internal pull resistors
	pinMode(BATTERY_ADC_EN_PIN, OUTPUT);
	digitalWrite(BATTERY_ADC_EN_PIN, HIGH);

	if (esp_sleep_get_wakeup_cause() == ESP_SLEEP_WAKEUP_EXT0) {
		Serial.println("Woken by power button");
	} else {
		Serial.println("Power-on or reset");
	}

	// RTC_NOINIT survives esp_restart(); the magic tells a watchdog restart
	// from a power-on (where this memory is random).
	if (esp_reset_reason() == ESP_RST_SW && s_wdMagic == WD_MAGIC) {
		Serial.print("Restarted by loop watchdog, consecutive restarts: ");
		Serial.println((unsigned)s_wdCount);
	} else {
		s_wdMagic = 0;
		s_wdCount = 0;
	}
}

int powerWatchdogRestarts()
{
	return (s_wdMagic == WD_MAGIC) ? (int)s_wdCount : 0;
}

void watchdogClearRestarts()
{
	s_wdMagic = 0;
	s_wdCount = 0;
}

void watchdogFeed()
{
	s_lastFeed = millis();
}

static void watchdogTask(void*)
{
	for (;;) {
		vTaskDelay(pdMS_TO_TICKS(1000));
		uint32_t stalled = millis() - s_lastFeed;
		if (stalled > WATCHDOG_TIMEOUT_MS) {
			Serial.print("Loop watchdog: no progress for ");
			Serial.print(stalled);
			Serial.println(" ms, restarting");
			s_wdCount = (s_wdMagic == WD_MAGIC) ? s_wdCount + 1 : 1;
			s_wdMagic = WD_MAGIC;
			Serial.flush();
			esp_restart();
		}
	}
}

void watchdogBegin()
{
	s_lastFeed = millis();
	xTaskCreate(watchdogTask, "loopWdt", 3072, NULL, 2, NULL);
}

static void powerButtonTask(void*)
{
	bool armed = false;		// true once the button has been seen released
	bool down = false;
	uint32_t downSince = 0;

	for (;;) {
		bool pressed = powerButtonPressed();
		if (!armed) {
			armed = !pressed;
		} else if (!pressed) {
			down = false;
		} else if (!down) {
			down = true;
			downSince = millis();
		} else if (millis() - downSince >= POWER_BUTTON_HOLD_MS) {
			Serial.println("Power button held: switching off");
			if (s_onHold) {
				s_onHold();
			}
			vTaskDelete(NULL);
		}
		vTaskDelay(pdMS_TO_TICKS(20));
	}
}

void powerButtonBegin(void (*onHold)())
{
	s_onHold = onHold;
	xTaskCreate(powerButtonTask, "powerButton", 3072, nullptr, 1, nullptr);
}

void powerDeepSleep()
{
	// ext0 wakes on a level: wait for release or the board wakes immediately
	uint32_t start = millis();
	while (powerButtonPressed() && millis() - start < 10000) {
		delay(10);
	}
	delay(50);

	parkPinLow(TDISPLAY_TFT_BL);		// backlight off
	parkPinLow(BATTERY_ADC_EN_PIN);		// no current through the divider

	esp_sleep_enable_ext0_wakeup((gpio_num_t)POWER_BUTTON_PIN, POWER_BUTTON_ACTIVE_LEVEL);
	Serial.flush();
	esp_deep_sleep_start();
}

int batteryMillivolts()
{
	const int samples = 16;
	uint32_t sum = 0;
	for (int i = 0; i < samples; i++) {
		sum += analogReadMilliVolts(BATTERY_ADC_PIN);	// eFuse-calibrated
	}
	return (int)((float)sum / samples * BATTERY_DIVIDER_RATIO + 0.5f);
}

int batteryPercent(int millivolts)
{
	// Typical single-cell LiPo resting voltage vs. charge. Approximate: the
	// reading sags under load (BLE + backlight), so expect it to read low.
	static const struct { int16_t mv; uint8_t pct; } curve[] = {
		{4200, 100}, {4150, 95}, {4110, 90}, {4080, 85}, {4020, 80},
		{3980, 75}, {3950, 70}, {3910, 65}, {3870, 60}, {3850, 55},
		{3840, 50}, {3820, 45}, {3800, 40}, {3790, 35}, {3770, 30},
		{3750, 25}, {3730, 20}, {3710, 15}, {3690, 10}, {3610, 5},
		{3270, 0}
	};
	const int n = sizeof(curve) / sizeof(curve[0]);

	if (millivolts > BATTERY_USB_THRESHOLD_MV) {
		return -1;
	}
	if (millivolts >= curve[0].mv) {
		return 100;
	}
	for (int i = 1; i < n; i++) {
		if (millivolts >= curve[i].mv) {
			int dv = curve[i - 1].mv - curve[i].mv;
			int dp = curve[i - 1].pct - curve[i].pct;
			return curve[i].pct + (millivolts - curve[i].mv) * dp / dv;
		}
	}
	return 0;
}
