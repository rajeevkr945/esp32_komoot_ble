/*
 * 	HwTest.cpp
 *
 *	Version: 1.1.0
 *  Created on: Dec 10, 2026 (LILYGO T-Display port of esp32_komoot_ble)
 *  License: BSD 3-Clause
 *  Description: Hardware self-test, built only by the tdisplay-hwtest env.
 *  Uses the real Display and Power code without BLE:
 *    1. frame + colour bars: panel offsets, colour inversion, RGB order
 *    2. welcome and connection screens (battery reading)
 *    3. navigation screen for every direction code 0..31 with sample
 *       streets (umlauts, long names) and distances
 *  Serial (115200) logs every step, the raw button levels and the battery.
 *  Hold BUTTON1 for 2 s to test deep sleep; press it again to wake.
 */

#include "Arduino.h"
#include "Display.h"
#include "NavFormat.h"
#include "Power.h"

LGFX_TDisplay tft;
Display display(&tft);

static volatile bool sleepRequested = false;

static void onHold()
{
	display.setBacklight(0);
	sleepRequested = true;
}

static void drawPanelTest()
{
	const int w = tft.width(), h = tft.height();
	tft.fillScreen(0x0000);
	tft.drawRect(0, 0, w, h, 0xFFFF);			// must touch all four edges
	tft.fillRect(0, 0, 6, 6, 0xFFFF);			// corner markers
	tft.fillRect(w - 6, 0, 6, 6, 0xFFFF);
	tft.fillRect(0, h - 6, 6, 6, 0xFFFF);
	tft.fillRect(w - 6, h - 6, 6, 6, 0xFFFF);
	const int barW = (w - 20) / 3;
	tft.fillRect(10, 60, barW, 80, 0xF800);			// red
	tft.fillRect(10 + barW, 60, barW, 80, 0x07E0);	// green
	tft.fillRect(10 + 2 * barW, 60, barW, 80, 0x001F);	// blue
	tft.setFont(&fonts::FreeSansBold9pt7b);
	tft.setTextColor(0xFFFF);
	tft.setTextDatum(textdatum_t::top_center);
	tft.drawString("R   G   B", w / 2, 145);
	char size[16];
	snprintf(size, sizeof size, "%dx%d", (int)w, (int)h);
	tft.drawString(size, w / 2, 20);
	tft.drawString("black bg?", w / 2, 190);
}

struct Sample { uint32_t distance; const char* street; };
static const Sample samples[] = {
	{50, "Hauptstraße"},
	{233, "Königsallee"},
	{995, "Rue de l'Église"},
	{1260, "Kreisverkehr Süd"},
	{1960, "Am Weißen Stein"},			// 2.0 km (was "1.10km")
	{12500, "Bundesstraße 27 Richtung Göttingen über Weißenborn-Lüderode"},
	{7, ""},
	{9999, "Ærøskøbing Strandvej"},
};
static const int SAMPLE_COUNT = sizeof(samples) / sizeof(samples[0]);

void setup()
{
	Serial.begin(115200);
	delay(200);
	Serial.println("\n=== T-Display hardware test ===");
	powerBegin();
	display.init();
	Serial.printf("Panel %dx%d, rotation %d, free heap %u, largest block %u\n",
			(int)tft.width(), (int)tft.height(), DISPLAY_ROTATION,
			(unsigned)ESP.getFreeHeap(), (unsigned)ESP.getMaxAllocHeap());

	Serial.println("[1] frame + colour bars (3 s)");
	drawPanelTest();
	delay(3000);

	Serial.println("[2] welcome screen (2 s)");
	display.drawWelcomeScreen();
	delay(2000);

	Serial.println("[3] connection screen x3");
	for (int i = 0; i < 3; i++) {
		display.counter = i;
		display.drawConnectionScreen();
		delay(1000);
	}

	powerButtonBegin(onHold);
	Serial.println("[4] navigation screens; hold BUTTON1 2 s to sleep");
}

void loop()
{
	static uint8_t direction = 0;
	static int sample = 0;
	static int lastB1 = -1, lastB2 = -1;
	static uint32_t lastStep = 0, lastBattery = 0;

	if (sleepRequested) {
		Serial.println("Going to sleep now (press BUTTON1 to wake)");
		display.displayOff();
		powerDeepSleep();
	}

	int b1 = digitalRead(BUTTON1_PIN), b2 = digitalRead(BUTTON2_PIN);
	if (b1 != lastB1 || b2 != lastB2) {
		Serial.printf("BUTTON1(GPIO35)=%d BUTTON2(GPIO0)=%d  (0 = pressed)\n", b1, b2);
		lastB1 = b1;
		lastB2 = b2;
	}

	if (millis() - lastBattery > 10000) {
		int mv = batteryMillivolts();
		Serial.printf("Battery %d mV -> %d%% (-1 = USB), divider %.2f\n",
				mv, batteryPercent(mv), (double)BATTERY_DIVIDER_RATIO);
		lastBattery = millis();
	}

	if (millis() - lastStep > 2000) {
		const Sample& s = samples[sample];
		uint32_t dist = s.distance;
		char num[12];
		const char* unit = formatDistance(dist, num, sizeof num);
		uint32_t t0 = micros();
		display.drawNavigationScreen(&direction, &dist, s.street);
		Serial.printf("dir %2u  %6lu m -> \"%s%s\"  street \"%s\"  (%lu us)\n",
				direction, (unsigned long)dist, num, unit, s.street,
				(unsigned long)(micros() - t0));
		direction = (direction + 1) % (NAV_SYMBOL_COUNT + 1);	// includes 31 = out of range
		sample = (sample + 1) % SAMPLE_COUNT;
		lastStep = millis();
	}
	delay(20);
}
