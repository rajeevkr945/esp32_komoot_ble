/*
 * 	Display.h
 *
 *	Version: 1.1.0
 *  Created on: Dec 14, 2018
 *  Author: Julian Stiefel
 *  License: BSD 3-Clause
 *  Description: Class providing all the display outputs.
 *  T-Display port (Dec 2026): SSD1306Wire replaced by LovyanGFX on the
 *  135x240 ST7789V, portrait layout. Public methods are unchanged.
 */

#ifndef SRC_DISPLAY_H_
#define SRC_DISPLAY_H_

#include <string>

//for the ST7789V on the T-Display via SPI
#include "LGFX_TDisplay.h"

//navigation arrows
#include "symbols.h"

// ---- Configuration -------------------------------------------------------
// Arrow scale: the 64x64 bitmaps are drawn 2x (128x128). 3x (192 px) does
// not fit the 135 px wide screen.
#ifndef NAV_ARROW_SCALE
#define NAV_ARROW_SCALE 2
#endif
// Text drawn in front of the distance. The original always drew "In"; set
// e.g. -DDISPLAY_DISTANCE_LABEL=\"In\" to get it back.
#ifndef DISPLAY_DISTANCE_LABEL
#define DISPLAY_DISTANCE_LABEL ""
#endif
// 0 = portrait, 2 = portrait upside down (the original flipped its OLED)
#ifndef DISPLAY_ROTATION
#define DISPLAY_ROTATION 0
#endif
#ifndef DISPLAY_BRIGHTNESS
#define DISPLAY_BRIGHTNESS 255	// backlight PWM 0..255
#endif
// RGB565 colours
#ifndef DISPLAY_COLOR_BG
#define DISPLAY_COLOR_BG 0x0000		// black
#endif
#ifndef DISPLAY_COLOR_FG
#define DISPLAY_COLOR_FG 0xFFFF		// white
#endif
#ifndef DISPLAY_COLOR_ACCENT
#define DISPLAY_COLOR_ACCENT 0x6D04	// green (#6AA127)
#endif
#ifndef NAV_ARROW_COLOR
#define NAV_ARROW_COLOR 0xFFFF
#endif

#if NAV_ARROW_SCALE < 1 || NAV_SYMBOL_WIDTH * NAV_ARROW_SCALE > 135
#error "NAV_ARROW_SCALE must be 1 or 2 on a 135 px wide display"
#endif


class Display
{
public:
	//Constructor:
	Display(LGFX_TDisplay* tft_);

	//Destructor:
	virtual ~Display();

	int counter;

	void init();
	void drawWelcomeScreen();
	void drawConnectionScreen();
	void drawNavigationScreen(uint8_t* direction, uint32_t* distance, const char* street);
	void displayOn();
	void displayOff();

	// Backlight only (PWM, no SPI traffic), so it may be called from
	// another task, e.g. the power-button task.
	void setBacklight(uint8_t level);

private:
	enum Screen { SCREEN_NONE, SCREEN_WELCOME, SCREEN_CONNECTION, SCREEN_NAVIGATION };

	LGFX_TDisplay* tft;
	LGFX_Sprite textArea;	// street + distance, composed off-screen (no flicker)
	Screen screen;
	int lastDirection;		// -1: arrow area not drawn yet
	std::string lastStreet;
	std::string lastDistance;

	void beginScreen(Screen s);
	void drawArrow(uint8_t direction);
	void drawTextArea(const char* street, const char* number, const char* unit);
};

#endif /* SRC_DISPLAY_H_ */
