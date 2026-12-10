/*
 * 	Display.cpp
 *
 *	Version: 1.1.0
 *  Created on: Dec 14, 2018
 *  Author: Julian Stiefel
 *  License: BSD 3-Clause
 *  Description: Class providing all the display outputs.
 *  T-Display port (Dec 2026): LovyanGFX on the 135x240 ST7789V.
 *
 *  Portrait layout of the navigation screen:
 *    y   0..131  arrow, 64x64 XBM scaled 2x and centred
 *    y 134..239  street (wrapped, up to 3 lines) and distance (large)
 *  The lower part is composed in a sprite and pushed in one go, so the
 *  1 Hz refresh does not flicker. The arrow is only redrawn when the
 *  direction changes.
 */

#include "Display.h"
#include "NavFormat.h"
#include "Power.h"

// Bold efont: the only bundled LovyanGFX font with Latin-1 (ä ö ü ß é ...)
// next to ASCII. Street names are UTF-8; the original OLED fonts covered
// Latin-1 too, so this keeps umlauts working.
static const lgfx::IFont* const FONT_STREET = &fonts::efontJA_16_b;
static const lgfx::IFont* const FONT_TEXT = &fonts::FreeSansBold9pt7b;
static const lgfx::IFont* const FONT_TITLE = &fonts::FreeSansBold12pt7b;
static const lgfx::IFont* const FONT_UNIT = &fonts::FreeSansBold12pt7b;
static const lgfx::IFont* const FONT_DISTANCE = &fonts::FreeSansBold24pt7b;
static const lgfx::IFont* const FONT_DISTANCE_SMALL = &fonts::FreeSansBold18pt7b;

static const uint16_t COLOR_BG = DISPLAY_COLOR_BG;
static const uint16_t COLOR_FG = DISPLAY_COLOR_FG;
static const uint16_t COLOR_ACCENT = DISPLAY_COLOR_ACCENT;
static const uint16_t COLOR_ARROW = NAV_ARROW_COLOR;

static const int ARROW_SIZE = NAV_SYMBOL_WIDTH * NAV_ARROW_SCALE;
static const int ARROW_TOP = 2;
static const int TEXT_TOP = ARROW_TOP + ARROW_SIZE + 4;
static const int STREET_LINE_HEIGHT = 18;
static const int DISTANCE_BLOCK_HEIGHT = 48;	// bottom of the text area
static const int MARGIN = 2;


/*
 * Draws a 1-bit XBM bitmap (rows padded to whole bytes, least significant
 * bit = leftmost pixel, as SSD1306Wire::drawXbm() expects) scaled by an
 * integer factor. Each source row is unpacked into an RGB565 line buffer
 * once and pushed `scale` times.
 */
static void drawXbmScaled(lgfx::LovyanGFX* gfx, int x, int y, int w, int h,
		const uint8_t* xbm, int scale, uint16_t fg, uint16_t bg)
{
	static const int MAX_LINE = 256;
	if (w * scale > MAX_LINE) {
		return;
	}
	lgfx::rgb565_t line[MAX_LINE];
	const int stride = (w + 7) / 8;

	gfx->startWrite();
	for (int row = 0; row < h; row++) {
		const uint8_t* src = xbm + row * stride;
		int k = 0;
		for (int col = 0; col < w; col++) {
			bool on = pgm_read_byte(src + (col >> 3)) & (1 << (col & 7));
			lgfx::rgb565_t c = on ? fg : bg;
			for (int s = 0; s < scale; s++) {
				line[k++] = c;
			}
		}
		for (int s = 0; s < scale; s++) {
			gfx->pushImage(x, y + row * scale + s, w * scale, 1, line);
		}
	}
	gfx->endWrite();
}

// Bytes of the UTF-8 character starting at s[i]
static size_t utf8CharLen(const std::string& s, size_t i)
{
	size_t k = i + 1;
	while (k < s.size() && (s[k] & 0xC0) == 0x80) {
		k++;
	}
	return k - i;
}

// Longest prefix of word (whole UTF-8 characters, at least one) that fits
static size_t fitPrefix(lgfx::LovyanGFX* gfx, const std::string& token, int maxWidth)
{
	size_t fit = utf8CharLen(token, 0);
	while (fit < token.size()) {
		size_t next = fit + utf8CharLen(token, fit);
		if (gfx->textWidth(token.substr(0, next).c_str()) > maxWidth) {
			break;
		}
		fit = next;
	}
	return fit;
}

// Shortens line until line + "..." fits
static void ellipsize(lgfx::LovyanGFX* gfx, std::string& line, int maxWidth)
{
	while (!line.empty() && gfx->textWidth((line + "...").c_str()) > maxWidth) {
		size_t i = line.size() - 1;
		while (i > 0 && (line[i] & 0xC0) == 0x80) {
			i--;
		}
		line.erase(i);
	}
	line += "...";
}

/*
 * Word-wraps UTF-8 text with the current font into at most maxLines lines
 * of maxWidth pixels. A word wider than a line is split. If the text does
 * not fit, the last line ends with "...". Returns the number of lines.
 */
static int wrapText(lgfx::LovyanGFX* gfx, const char* text, int maxWidth,
		std::string* lines, int maxLines)
{
	int n = 0;
	bool truncated = false;
	std::string line;
	const char* p = text;

	if (maxLines < 1) {
		return 0;
	}
	for (;;) {
		while (*p == ' ') {
			p++;
		}
		if (!*p) {
			break;
		}
		const char* q = p;
		while (*q && *q != ' ') {
			q++;
		}
		std::string token(p, q - p);	// not "word": that is a macro in Arduino.h
		std::string candidate = line.empty() ? token : line + " " + token;
		if (gfx->textWidth(candidate.c_str()) <= maxWidth) {
			line.swap(candidate);
			p = q;
			continue;
		}
		if (line.empty()) {
			// a single word wider than the screen: break it
			size_t cut = fitPrefix(gfx, token, maxWidth);
			line = token.substr(0, cut);
			p += cut;
		}
		// line is full
		if (n == maxLines - 1) {
			truncated = (*p != '\0');
			break;
		}
		lines[n++] = line;
		line.clear();
	}
	if (!line.empty()) {
		if (truncated) {
			ellipsize(gfx, line, maxWidth);
		}
		lines[n++] = line;
	}
	return n;
}

// Centred, word-wrapped text block starting at y; returns the y below it
static int drawWrappedCentered(lgfx::LovyanGFX* gfx, const char* text, int y,
		int lineHeight, int maxLines)
{
	std::string lines[6];
	if (maxLines > 6) {
		maxLines = 6;
	}
	int n = wrapText(gfx, text, gfx->width() - 2 * MARGIN, lines, maxLines);
	gfx->setTextDatum(textdatum_t::top_center);
	for (int i = 0; i < n; i++) {
		gfx->drawString(lines[i].c_str(), gfx->width() / 2, y);
		y += lineHeight;
	}
	return y;
}


Display::Display(LGFX_TDisplay* tft_)
	: counter(0), tft(tft_), textArea(tft_), screen(SCREEN_NONE), lastDirection(-1)
{

}

Display::~Display()
{

}

void Display::init()
{
	//initialize the TFT
	tft->init();
	tft->setRotation(DISPLAY_ROTATION);
	tft->setBrightness(DISPLAY_BRIGHTNESS);
	tft->fillScreen(COLOR_BG);

	// Allocated once here, before BLE takes its share of the heap
	// (135 x 106 x 2 bytes = 28.6 kB)
	textArea.setColorDepth(16);
	if (!textArea.createSprite(tft->width(), tft->height() - TEXT_TOP)) {
		Serial.println("Display: no RAM for the text sprite, drawing directly");
	}
}

void Display::beginScreen(Screen s)
{
	if (screen != s) {
		tft->fillScreen(COLOR_BG);
		screen = s;
		lastDirection = -1;
		lastStreet.clear();
		lastDistance.clear();
	}
}

void Display::drawWelcomeScreen()
{
	beginScreen(SCREEN_WELCOME);
	displayOn();
	tft->setTextColor(COLOR_FG, COLOR_BG);
	tft->setFont(FONT_TITLE);
	tft->setTextDatum(textdatum_t::middle_center);
	tft->drawString("Welcome", tft->width() / 2, 90);

	tft->setFont(FONT_TEXT);
	drawWrappedCentered(tft, "jstiefel Komoot BLE v1.0.0", 180, 20, 2);
	tft->setTextColor(COLOR_ACCENT, COLOR_BG);
	tft->setTextDatum(textdatum_t::bottom_center);
	tft->drawString("T-Display port", tft->width() / 2, tft->height() - 4);
}

void Display::drawConnectionScreen()
{
	beginScreen(SCREEN_CONNECTION);
	const int w = tft->width();

	tft->startWrite();
	tft->fillRect(0, 0, w, tft->height(), COLOR_BG);
	tft->setTextColor(COLOR_FG, COLOR_BG);
	tft->setFont(FONT_TEXT);
	drawWrappedCentered(tft, "Please start navigation in Komoot app", 20, 22, 4);

	// progress bar, advances one step per scan like the original
	int progress = ((counter % 5) + 1) * 20;
	const int barX = 8, barY = 130, barW = w - 16, barH = 12;
	tft->drawRoundRect(barX, barY, barW, barH, 6, COLOR_FG);
	tft->fillRoundRect(barX + 2, barY + 2, (barW - 4) * progress / 100, barH - 4, 4, COLOR_ACCENT);

	// battery
	int mv = batteryMillivolts();
	int pct = batteryPercent(mv);
	char line[24];
	if (pct < 0) {
		snprintf(line, sizeof line, "USB power");
	} else {
		snprintf(line, sizeof line, "Battery %d%%", pct);
	}
	tft->setTextDatum(textdatum_t::top_center);
	tft->drawString(line, w / 2, 180);
	snprintf(line, sizeof line, "%d.%02d V", mv / 1000, (mv % 1000) / 10);
	tft->drawString(line, w / 2, 204);
	tft->endWrite();

	Serial.printf("Battery: %d mV (%d%%)\n", mv, pct);
}

void Display::drawArrow(uint8_t direction)
{
	const int x = (tft->width() - ARROW_SIZE) / 2;
	const uint8_t* bitmap = nullptr;
	if (direction < NAV_SYMBOL_COUNT) {
		bitmap = nav_symbols[direction];
	}
	if (bitmap != nullptr && bitmap != not_defined) {
		drawXbmScaled(tft, x, ARROW_TOP, NAV_SYMBOL_WIDTH, NAV_SYMBOL_HEIGHT,
				bitmap, NAV_ARROW_SCALE, COLOR_ARROW, COLOR_BG);
		return;
	}
	// Code without a bitmap (0, 13, 14 in nav_symbols[], or >= 31). The
	// original drew from the empty not_defined[] array, i.e. whatever
	// followed in flash, and read past nav_symbols[] for codes >= 31.
	tft->startWrite();
	tft->fillRect(x, ARROW_TOP, ARROW_SIZE, ARROW_SIZE, COLOR_BG);
	tft->setTextColor(COLOR_ARROW, COLOR_BG);
	tft->setFont(FONT_DISTANCE);
	tft->setTextDatum(textdatum_t::middle_center);
	tft->drawString("?", tft->width() / 2, ARROW_TOP + ARROW_SIZE / 2 - 8);
	char code[8];
	snprintf(code, sizeof code, "#%u", direction);
	tft->setFont(FONT_TEXT);
	tft->setTextDatum(textdatum_t::bottom_center);
	tft->drawString(code, tft->width() / 2, ARROW_TOP + ARROW_SIZE - 2);
	tft->endWrite();
}

void Display::drawTextArea(const char* street, const char* number, const char* unit)
{
	const bool useSprite = textArea.getBuffer() != nullptr;
	lgfx::LovyanGFX* g = useSprite ? (lgfx::LovyanGFX*)&textArea : (lgfx::LovyanGFX*)tft;
	const int top = useSprite ? 0 : TEXT_TOP;
	const int w = tft->width();
	const int h = tft->height() - TEXT_TOP;

	if (!useSprite) {
		tft->startWrite();
	}
	g->fillRect(0, top, w, h, COLOR_BG);
	g->setTextColor(COLOR_FG, COLOR_BG);

	// street, word-wrapped and centred
	g->setFont(FONT_STREET);
	int maxLines = (h - DISTANCE_BLOCK_HEIGHT) / STREET_LINE_HEIGHT;
	drawWrappedCentered(g, street, top, STREET_LINE_HEIGHT, maxLines);

	// distance: [label] number unit on one baseline, centred
	const char* label = DISPLAY_DISTANCE_LABEL;
	const lgfx::IFont* numFont = FONT_DISTANCE;
	const int gap = 4;
	int wLabel = label[0] ? g->textWidth(label, FONT_UNIT) + gap : 0;
	int wUnit = g->textWidth(unit, FONT_UNIT);
	int wNum = g->textWidth(number, numFont);
	if (wLabel + wNum + gap + wUnit > w) {
		numFont = FONT_DISTANCE_SMALL;
		wNum = g->textWidth(number, numFont);
	}
	if (wLabel + wNum + gap + wUnit > w) {
		wLabel = 0;	// no room for the label
	}
	int x = (w - (wLabel + wNum + gap + wUnit)) / 2;
	int baseline = top + h - 8;

	g->setTextDatum(textdatum_t::baseline_left);
	if (wLabel) {
		g->setFont(FONT_UNIT);
		g->drawString(label, x, baseline);
		x += wLabel;
	}
	g->setFont(numFont);
	g->drawString(number, x, baseline);
	x += wNum + gap;
	g->setTextColor(COLOR_ACCENT, COLOR_BG);
	g->setFont(FONT_UNIT);
	g->drawString(unit, x, baseline);

	if (useSprite) {
		textArea.pushSprite(0, TEXT_TOP);
	} else {
		tft->endWrite();
	}
}

void Display::drawNavigationScreen(uint8_t* direction, uint32_t* distance, const char* street)
{
	beginScreen(SCREEN_NAVIGATION);

	if (*direction != lastDirection) {
		drawArrow(*direction);
		lastDirection = *direction;
	}

	//using correct units (see formatDistance() for the rules):
	char number[12];
	const char* unit = formatDistance(*distance, number, sizeof number);
	std::string dist = std::string(number) + unit;

	if (dist != lastDistance || lastStreet != street) {
		drawTextArea(street, number, unit);
		lastDistance = dist;
		lastStreet = street;
	}
}

void Display::displayOn()
{
	tft->wakeup();
	tft->setBrightness(DISPLAY_BRIGHTNESS);
}

void Display::displayOff()
{
	tft->sleep();	// backlight 0, panel SLPIN
}

void Display::setBacklight(uint8_t level)
{
	tft->setBrightness(level);
}
