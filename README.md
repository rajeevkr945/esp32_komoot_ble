# The Komoot BLE Navigation Device Project

The goal of this project is to create an inexpensive turn-by-turn navigation device based on ESP32 and [Komoot's BLE Connect API](https://github.com/komoot/BLEConnect).

[![DIY: The World Cheapest Turn-by-Turn Navigation Device](images/vimeo_screenshot.jpg)](https://vimeo.com/308569903 "DIY: The World Cheapest Turn-by-Turn Navigation Device - Click to Watch!")

## Overview

This repository includes all the necessary files to build your own turn-by-turn navigation device including the files for the 3D printable case.

**This branch is a port to the LILYGO (TTGO) T-Display** (ESP32 with a 1.14" 135x240 ST7789V colour TFT and two buttons) and builds with PlatformIO. The original targeted an Adafruit Huzzah ESP32 with a 128x64 SSD1306 OLED; its notes are kept further down. The Komoot BLE protocol handling and the reconnect timing are unchanged (see [Changes](#changes-compared-with-the-original)).

## Hardware (T-Display port)

- LILYGO T-Display, ESP32-D0WDQ6, 4 MB or 16 MB flash, no PSRAM
- Optional: 3.7 V single-cell LiPo **with its own protection circuit**, 2-pin JST 1.25 mm

No other parts or wiring are needed: display, buttons and battery sensing are on the board.

### Battery: read this first

The board is not a Huzzah and does not have the Huzzah's battery management.

- According to LILYGO's schematic (`ESP32-TFT(6-26).pdf`), the board has a **TP4054 linear charger** (about 500 mA, charges from USB-C). It has **no cell protection**: nothing guards against over-discharge, over-current or a short. There is only an ESD diode and a series resistor.
- **Use only a LiPo with a built-in protection circuit (PCM).** A bare cell can be discharged until it is damaged.
- The firmware has no low-battery cut-off. Deep sleep still draws current, so disconnect the battery for storage.
- Check the JST connector polarity against the `+`/`-` marking on the board before plugging in. LiPo leads are not standardised.
- Never leave a charging LiPo unattended.

## Wiring

Everything is on the T-Display; this is the pin map the firmware uses.

| Function | GPIO | Notes |
|---|---|---|
| TFT MOSI / SCLK / CS / DC / RST | 19 / 18 / 5 / 16 / 23 | ST7789V, SPI 40 MHz, `src/LGFX_TDisplay.h` |
| TFT backlight | 4 | PWM; held low in deep sleep |
| BUTTON1 (power) | 35 | 100k pull-up on board, button to GND, **active low**, RTC pin (ext0 wake-up) |
| BUTTON2 | 0 | BOOT button, active low, not used by the firmware |
| Battery voltage | 34 | ADC1, through a divider (100k/100k per schematic) |
| Battery divider enable | 14 | high while running, held low in deep sleep |

Do **not** add an external pull-down to GPIO35 (the old Huzzah build used one on GPIO32). Together with the on-board 100k pull-up it would hold the pin near 0.3 V, which reads as "pressed".

## User instructions

1. **Wake up:** press BUTTON1 (GPIO35). The welcome screen appears and the device starts searching for the Komoot BLE service.
2. Open the [Komoot app](https://www.komoot.com/), make sure Bluetooth is on and start a navigation. There is no need to pair in the phone's settings; after a few seconds the devices connect.
3. The screen shows the turn arrow (top), the street name (middle, wrapped) and the distance (bottom).
4. If the connection is lost or navigation stops, the device first tries the same phone again for 100 seconds, then scans for any phone for another 100 seconds, then goes to deep sleep (unchanged from the original).
5. **Switch off:** hold BUTTON1 for 2 seconds. The screen goes dark at once and the device enters deep sleep once the button is released. It may take a few more seconds if it was busy scanning.

The connection screen shows the battery level, or "USB power" when the voltage is above 4.35 V (USB connected, no cell or a cell on charge).

## Building and flashing

1. Install [PlatformIO Core](https://docs.platformio.org/en/latest/core/installation/index.html) (or the PlatformIO IDE for VS Code).
2. Connect the board with a **data** USB-C cable. The USB bridge is a CH9102 (`1a86:55d4`). Linux shows it as `/dev/ttyACM0` (your user must be in the `dialout` group); Windows and macOS may need the WCH CH9102/CH343 driver. If it does not show up, or the kernel log shows `error -71`, reseat the plug or try another cable or port.
3. Check the flash size, then build and flash the matching environment:

   ```sh
   pip install esptool && esptool --port /dev/ttyACM0 flash-id   # "Detected flash size: 4MB" or 16MB
   pio run -e tdisplay-4mb  -t upload    # 4 MB boards
   pio run -e tdisplay-16mb -t upload    # 16 MB boards (the default environment)
   pio device monitor                    # serial log at 115200 baud
   ```

   A 4 MB image also runs on a 16 MB board, but not the other way round.
4. Optional hardware self-test (screen, colours, arrows, fonts, buttons, battery ADC, sleep/wake), without BLE:

   ```sh
   pio run -e tdisplay-hwtest -t upload && pio device monitor
   ```

The first build downloads about 1.2 GB of toolchains. Platform 8.0.0 requires the RISC-V toolchain (~585 MB) even though the classic ESP32 does not use it. PlatformIO downloads over one connection, which some mirrors throttle to about 200 kB/s, so the first build can take a long time. Later builds use the cache.

### Configuration

Override any of these with `build_flags` in `platformio.ini`, e.g. `build_flags = -DDISPLAY_DISTANCE_LABEL=\"In\"`.

| Define | Default | Meaning |
|---|---|---|
| `NAV_ARROW_SCALE` | 2 | 64x64 arrow drawn 1x or 2x (3x does not fit 135 px) |
| `DISPLAY_DISTANCE_LABEL` | `""` | Text before the distance. The original always drew "In" |
| `DISPLAY_ROTATION` | 0 | 0 = portrait, 2 = portrait upside down |
| `DISPLAY_BRIGHTNESS` | 255 | Backlight PWM, 0..255 |
| `DISPLAY_COLOR_BG` / `_FG` / `_ACCENT`, `NAV_ARROW_COLOR` | black / white / green / white | RGB565 colours |
| `POWER_BUTTON_PIN` | 35 | Wake/sleep button. GPIO0 is also RTC-capable but is a boot strapping pin |
| `POWER_BUTTON_ACTIVE_LEVEL` | `LOW` | Level of the pressed button |
| `POWER_BUTTON_HOLD_MS` | 2000 | Hold time to switch off |
| `BATTERY_DIVIDER_RATIO` | 2.0 | VBAT / ADC pin voltage. **Unconfirmed**, see Test status |
| `BATTERY_USB_THRESHOLD_MV` | 4350 | Above this, "USB power" is shown instead of a percentage |

## Dependencies

| Component | Version | Notes |
|---|---|---|
| PlatformIO platform `platformio/espressif32` | 8.0.0 | pinned in `platformio.ini` |
| arduino-esp32 core | 3.3.12 (ESP-IDF 5.5) | selected by the platform pin |
| BLE library | the one bundled with core 3.3.12 | pinned with the core |
| [LovyanGFX](https://github.com/lovyan03/LovyanGFX) | 1.3.1 | display driver and fonts |

**The old BLE commit is no longer needed.** The original replaced the core's BLE sources with commit `11a0aa6` of nkolban/ESP32_BLE_Arduino. The BLE library inside arduino-esp32 3.x descends from that code and already has everything the firmware uses: `connect(BLEAdvertisedDevice*)`, `setCustomGattcHandler`, and a `registerForNotify` that writes the CCCD.

**Why not arduino-esp32 4.0?** Core 4.0.0 (platform 9.x, Nov 2026) replaced the classic `BLEDevice`/`BLEClient` API with a new one (value handles, lambda callbacks, `subscribe()`, a non-blocking `scan.start()`). Using it would mean rewriting every BLE call. 3.3.12 is the newest core with the classic API.

**Why LovyanGFX and not TFT_eSPI?** TFT_eSPI's last release was December 2023, and LILYGO's own T-Display README notes that it breaks on cores newer than 2.0.14. LovyanGFX is maintained and ships a bold Unicode bitmap font (efont) that covers Latin-1, so street names with ä ö ü ß é keep working as they did on the OLED.

## Changes compared with the original

Unchanged: service and characteristic UUIDs, characteristic layout (direction = byte 4, distance = bytes 5..8 little-endian, street = bytes 9..), the 3 s re-read and 5 s no-notification reconnect, 100 s same-device retry, 200 s deep-sleep timeout, scan parameters, and serial output at 115200 baud.

Changed, and why:

- **Display:** `SSD1306Wire` replaced by LovyanGFX. `Display` keeps its public methods (`init`, `drawWelcomeScreen`, `drawConnectionScreen`, `drawNavigationScreen`, `displayOn`, `displayOff`). The 1-bit XBM arrows are unpacked and scaled 2x at draw time; the 31 bitmap arrays are untouched. The street and distance area is drawn in a sprite, so the 1 Hz updates do not flicker.
- **Button and sleep:** GPIO32 with an ISR replaced by BUTTON1 (GPIO35, active low). A small task detects the 2 s hold. Deep sleep waits for the button to be released (ext0 is level triggered, so a held button would wake the board immediately) and parks the backlight and divider pins low.
- **Battery:** percentage and voltage on the connection screen (new).
- **Build:** Eclipse/Sloeber replaced by PlatformIO; the file layout in `src/` is unchanged.

Bug fixes:

1. **Parse abort:** `value.substr(9)` aborted when the value had 5 to 8 bytes. `parseNavPacket()` (`src/NavFormat.h`) checks the length first. Such values are logged and skipped. The `length() > 4` guard is kept.
2. **Rounding:** 1950..1999 m was shown as "1.10km" (also 2950 m, and so on); the km value is now rounded as a whole (1950 m gives "2.0km").
3. **"In" label:** it was always drawn; it is now `DISPLAY_DISTANCE_LABEL`, off by default.
4. **Missing arrows:** direction codes 0, 13 and 14 point to an empty `not_defined[]` array, so the OLED drew whatever followed in flash. Codes ≥ 31 read past the end of `nav_symbols[]`. Both now show "?" with the code.
5. **Header macros:** `symbols.h` defined the macros `width` and `height`, which break any library with `width()`/`height()` methods. They are now `NAV_SYMBOL_WIDTH`/`HEIGHT`/`COUNT`.
6. **Short notifications:** a notification under 4 bytes was compared past its end. It now counts as new data, which is what reading past the end most likely did before.
7. **CCCD:** the descriptor (0x2902) is null-checked before writing.
8. **Memory leaks:** each scan allocated a new callbacks object; it is now one static object. A second leak, one `BLEAdvertisedDevice` copy per scan result, is **left as in the original**: freeing it caused a use-after-free, because the scan can deliver a second result while `loop()` is connecting with the first (seen on hardware as a corrupted address in the log). It is bounded to a few hundred bytes per detected phone.
9. **Byte decode:** distance bytes are read as `uint8_t`. This changes nothing on the ESP32, where `char` is unsigned, but the decode no longer depends on it.
10. **API compatibility:** `readValue()` returns an Arduino `String` on core 3.x. It is binary-safe and NUL-terminated (checked in the core source), so the same byte offsets apply. `LOG_TAG` is defined locally because the new headers no longer provide it.

## TurnRelay: Google Maps on the T-Display (Android)

Google Maps has no BLE interface, so `android/` contains **TurnRelay**, a small Android app that reads the Google Maps navigation notification and serves it over **the same Komoot BLE protocol**. The firmware needs no change: it connects to TurnRelay exactly as it connects to the Komoot app.

How it works:

1. A `NotificationListenerService` reads the Maps notification (package `com.google.android.apps.maps`, category `navigation`): the title holds the distance ("150 m", "1.2 km"), the text holds the instruction or just the street, and the large icon (113 px) holds the turn arrow.
2. **The direction comes from the arrow picture first.** The arrow is cropped, normalised to 32x32 and compared with reference shapes taken from real Maps arrows (`ArrowShapes.kt`). Maps often shows only a street name, or "Stay on NH 544" next to a left-turn arrow, so the text is only a fallback (English phrases such as "Turn left", "Take the 2nd exit"). An unknown arrow is learned only from an explicit maneuver text.
3. A GATT server with the Komoot service and characteristic advertises while Maps navigates. Every change gets a new packet id, so the board reads at once; a 2 s keepalive notification keeps the link up. Roundabouts are drawn clockwise or counter-clockwise from the phone's network country.

Build and install (Android Studio, or the command line with its JDK):

```
cd android
JAVA_HOME=<android-studio>/jbr ./gradlew testDebugUnitTest installDebug
```

On the phone: open TurnRelay, allow **notification access**, **Nearby devices** (Bluetooth) and **no battery optimisation**. Disable Komoot's BLE Connect (or the Komoot app) while using TurnRelay: both advertise the same service and the board connects to whichever it sees first. The same can be done over adb:

```
adb shell pm grant dev.bikenav.turnrelay android.permission.BLUETOOTH_CONNECT
adb shell pm grant dev.bikenav.turnrelay android.permission.BLUETOOTH_ADVERTISE
adb shell cmd notification allow_listener dev.bikenav.turnrelay/dev.bikenav.turnrelay.MapsListener
adb shell dumpsys deviceidle whitelist +dev.bikenav.turnrelay
adb shell am start -n dev.bikenav.turnrelay/.MainActivity --es cmd demo   # demo route, no Maps needed (cmd stop ends it)
```

Logs: `adb logcat -s TurnRelay`. Every new arrow is saved with its text for adding references:

```
adb pull /sdcard/Android/data/dev.bikenav.turnrelay/files/arrows arrows
python3 tools/arrow_masks.py arrows/<hash>.png=SLIGHT_LEFT   # paste the output into ArrowShapes.REFERENCES
```

Tested on 2026-12-15 with a Nothing Phone (3a) Pro (Android 16, Nothing OS 4.0), Google Maps 26.49 and the T-Display:

- Demo route: arrows, umlauts and the distance countdown display correctly; reconnects after a drop to the same phone address within a second.
- Live Google Maps navigation (two-wheeler mode): streets and directions arrive on the board; the direction is taken from the arrow.
- 14 unit tests (parser, packet layout, arrow recognition at 56 to 150 px from real Maps icons) pass.

Limits:

- Reference arrows exist for left, right, straight, start, U-turn and destination. Slight/sharp turns, keep left/right, roundabouts, merges and ramps show "?" until learned from an explicit text or added as a reference.
- Maps leaves the distance empty while standing still; distances on a real ride are not verified yet.
- A new navigation gets a new phone address: the board first retries the old one (about 30 s), then rescans.
- Not yet tested on long rides (Android killing the app in the background) or with Android 16 "Live Updates" for Maps, which changed the notification layout on some Pixel phones in 2025.
- The text fallback understands English only.

### PC tools

- `tools/komoot_phone_sim.py`: emulates the Komoot app (BLE peripheral) on a Linux PC to test the firmware: `route`, `edge` (malformed packets) and `silence` (timeouts) scenarios. Needs `bless`: `python3 -m venv .venv-sim && .venv-sim/bin/pip install bless`.
- `tools/fake_tdisplay.py`: emulates the board (BLE central) to test a phone app. BlueZ probes the phone's other GATT services and may try to pair with it, which can drop the link; the board itself never pairs.
- `tools/arrow_masks.py`: turns labelled arrow PNGs into `ArrowShapes` references (needs Pillow).

## Test status

Tested on 2026-12-10 with a T-Display (ESP32-D0WDQ6 V3, 4 MB flash) on USB power, no battery:

- Builds without warnings for `tdisplay-4mb`, `tdisplay-16mb` and `tdisplay-hwtest` (firmware: 1.72 MB flash, 44.8 kB static RAM).
- Display: panel offsets, colour order and inversion are correct. Arrows, umlauts and other Latin-1 characters, word wrap with "...", the distance layout, and the "?" fallback all render as intended. A full navigation screen draws in about 16 ms.
- Buttons read active low (BUTTON1 and BUTTON2).
- BLE on core 3.3.12: the client starts and the scan finds nearby devices; the reconnect and rescan cycle runs.
- Automatic deep sleep after 200 s without a device works.
- Distance formatting and packet parsing were checked on a PC against a transcription of the original code: all distances from 0 to 12000 m match except the 450 values affected by fix 2.

**Komoot app:** tested in December 2026 with Komoot 2026.49.1 on a Nothing Phone (3a) Pro (Android 16): street, direction and distance arrived every 2 s. Two earlier attempts connected but hung while subscribing to notifications, until the link dropped after about 40 s; the cause is unknown (Komoot documents that Android phones need pairing for BLE Connect). A loop watchdog (`WATCHDOG_TIMEOUT_MS`, default 60 s) now restarts the board when `loop()` stalls, and goes to deep sleep after `WATCHDOG_MAX_RESTARTS` (3) restarts in a row; `env:tdisplay-wdtest` tests it. With TurnRelay (above) the board connects without this problem.

Not verified yet:

- **Battery divider ratio** (2.0, from the schematic): no cell was connected. Compare the reported voltage with a multimeter on a battery and adjust `BATTERY_DIVIDER_RATIO`.
- **Battery percentage curve:** approximate. The reading also sags under BLE and backlight load.
- **Wake-up from deep sleep:** BUTTON1 wake and the 2 s hold-to-sleep need repeated presses on battery to confirm reliability.
- **Deep sleep current:** not measured.
- **16 MB variant:** builds, but only a 4 MB board was available.
- **BLE robustness:** long rides, phone in a pocket, Android vs. iOS behaviour on the new core.
- **Readability** in sunlight.

## Status (original project)

This is a first prototype which is fully working and tested. New functionality and hardware may be added. The ESP32 is quite new and the Arduino implementation still undergoing many changes. It is recommended to use the same release as stated here because there were many issues with BLE when updating versions.

Next steps:

- improve case/ make smaller
- ~~use larger display~~ (T-Display port)
- smoothen images
- add more functionality
- ~~add battery indication~~ (T-Display port)
- continuously update used libraries

## Hints

- Device can not be completely turned off without disconnecting battery, but we can enter deep sleep by holding the button and waking up again by pushing the same button
- The T-Display charges a connected LiPo over USB-C, but has no cell protection (see [Battery](#battery-read-this-first))
- Arduino IDE: rename the main file to .ino, install LovyanGFX 1.3.1 and arduino-esp32 3.3.x, and select the "LilyGo T-Display" board with PSRAM disabled

## Original hardware (Huzzah version)

- Adafruit Huzzah ESP32 (or any other with included battery management)
- 128x64 OLED, SSD1306 Controller
- Push button, some wires and 3D printed case, screws
- 3.7V 400mAh LiPo

Display: SDA pin 27, SCL pin 33. Button: pin 32 pulled down with 10 kOhm to GND, other side to VCC. The CAD files in `CAD/` are for this version and do not fit the T-Display.

Original dependencies: ESP8266 and ESP32 Oled Driver for SSD1306 display 4.0.0, arduino-esp32 v1.0.1-rc1 with BLE sources replaced by commit 11a0aa6 of nkolban/ESP32_BLE_Arduino, built in Eclipse with Sloeber.

## Assembly (Huzzah version)

<img src="images/img2.jpg" height="250"/> <img src="images/img3.jpg" height="250"/> <br/>

<img src="images/assembly2.png" height="250"/> <img src="images/assembly4.png" height="250"/> <br/>

<img src="images/img4.jpg" width="250"/> <img src="images/img5.jpg" width="250"/>


## Credits
- @danielgard for clarifying some things about the Komoot API
- @chegewara for continuously debugging Arduino ESP32 BLE
- Axel Poidevin for carrying the bike and phone in the video
