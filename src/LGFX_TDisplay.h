/*
 * 	LGFX_TDisplay.h
 *
 *	Version: 1.1.0
 *  Created on: Dec 10, 2026 (LILYGO T-Display port of esp32_komoot_ble)
 *  License: BSD 3-Clause
 *  Description: LovyanGFX configuration for the LILYGO (TTGO) T-Display:
 *  ESP32 + 1.14" ST7789V, 135x240, SPI. This is the LovyanGFX equivalent of
 *  TFT_eSPI's User_Setups/Setup25_TTGO_T_Display.h. Pins are from the
 *  LILYGO pin table. Panel offsets, inversion and the 3-wire bus match
 *  LovyanGFX's own TTGO_TDisplay autodetect entry.
 */

#ifndef SRC_LGFX_TDISPLAY_H_
#define SRC_LGFX_TDISPLAY_H_

#define LGFX_USE_V1
#include <LovyanGFX.hpp>

// T-Display pin map (LILYGO README "Pinout", board V1.1)
#define TDISPLAY_TFT_MOSI	19
#define TDISPLAY_TFT_SCLK	18
#define TDISPLAY_TFT_CS		5
#define TDISPLAY_TFT_DC		16
#define TDISPLAY_TFT_RST	23
#define TDISPLAY_TFT_BL		4

class LGFX_TDisplay : public lgfx::LGFX_Device
{
	lgfx::Panel_ST7789 _panel;
	lgfx::Bus_SPI _bus;
	lgfx::Light_PWM _light;

public:
	LGFX_TDisplay(void)
	{
		{
			auto cfg = _bus.config();
			cfg.spi_host = SPI2_HOST;		// HSPI on the classic ESP32
			cfg.spi_mode = 0;
			cfg.freq_write = 40000000;		// pins go through the GPIO matrix: 40 MHz max
			cfg.freq_read = 14000000;
			cfg.spi_3wire = true;			// no MISO; reads would use MOSI
			cfg.use_lock = true;
			cfg.dma_channel = SPI_DMA_CH_AUTO;
			cfg.pin_sclk = TDISPLAY_TFT_SCLK;
			cfg.pin_mosi = TDISPLAY_TFT_MOSI;
			cfg.pin_miso = -1;
			cfg.pin_dc = TDISPLAY_TFT_DC;
			_bus.config(cfg);
			_panel.setBus(&_bus);
		}
		{
			auto cfg = _panel.config();
			cfg.pin_cs = TDISPLAY_TFT_CS;
			cfg.pin_rst = TDISPLAY_TFT_RST;
			cfg.pin_busy = -1;
			cfg.memory_width = 240;			// ST7789 GRAM is 240x320
			cfg.memory_height = 320;
			cfg.panel_width = 135;			// visible window
			cfg.panel_height = 240;
			cfg.offset_x = 52;
			cfg.offset_y = 40;
			cfg.offset_rotation = 0;
			cfg.dummy_read_pixel = 16;
			cfg.dummy_read_bits = 1;
			cfg.readable = true;
			cfg.invert = true;				// this panel needs colour inversion
			cfg.rgb_order = false;
			cfg.dlen_16bit = false;
			cfg.bus_shared = false;
			_panel.config(cfg);
		}
		{
			auto cfg = _light.config();
			cfg.pin_bl = TDISPLAY_TFT_BL;
			cfg.invert = false;
			cfg.freq = 44100;
			cfg.pwm_channel = 7;
			_light.config(cfg);
			_panel.setLight(&_light);
		}
		setPanel(&_panel);
	}
};

#endif /* SRC_LGFX_TDISPLAY_H_ */
