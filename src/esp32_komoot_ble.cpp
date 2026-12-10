/*
 * 	esp32_komoot_ble.cpp
 *
 *	Version: 1.0.0
 *  Created on: Dec 14, 2018
 *  Author: Julian Stiefel
 *  License: BSD 3-Clause
 *  Description: Main file of esp32_komoot_ble Arduino ESP32 software.
 *  Project created in Eclipse Sloeber. Add corresponding libraries and ESP32 library.
 *  T-Display port (Dec 2026): built with PlatformIO (see platformio.ini).
 */

#include "esp32_komoot_ble.h"
//create the TFT object here and pass a pointer to Display class
LGFX_TDisplay tft; //ST7789V 135x240 on SPI, pins in LGFX_TDisplay.h
Display Display(&tft);

//Deep sleep (set from the power-button task, hence volatile):
volatile bool _sleep=false;
volatile unsigned long timedelay;

//BLE:
bool doConnect = false;
bool _update = false;
bool _initialConnect = false;
uint8_t pData_old[4];
unsigned long startTime; //Timer to read signal every 5s
unsigned long notifyTimeout; //Timer to check if no notifications anymore
unsigned long deviceTimeout; //Timer to check if we should scan again for other devices

void setup()
{
	Serial.begin(115200);
	powerBegin(); //releases pins held during deep sleep, before the display uses them
	if (powerWatchdogRestarts() >= WATCHDOG_MAX_RESTARTS){
		//the loop hung and was restarted several times in a row: stop instead of draining the battery
		Serial.println("Too many watchdog restarts: going to deep sleep");
		powerDeepSleep();
	}

	//Display setup:
	Display.init();
	Display.drawWelcomeScreen();

	delay(1000);

	//Deep sleep setup:
	_sleep = false;
	esp_sleep_disable_wakeup_source(ESP_SLEEP_WAKEUP_ALL);
	//BUTTON1 (GPIO35) replaces the button on GPIO32: active low with the
	//board's 100k pull-up. Hold it POWER_BUTTON_HOLD_MS to switch off.
	Serial.println("Wake up!");
	powerButtonBegin(onPowerButtonHeld);
	watchdogBegin(); //before the first scan: the initial connect below can hang too

	//BLE:
	Serial.println("Starting Arduino BLE Client application...");
	notifyTimeout = millis();
	startTime = millis();
	deviceTimeout = millis();

	BLEDevice::setCustomGattcHandler(my_gattc_event_handler);  // before BLEDevice::init(); to get disconnect reason output

	BLEDevice::init("");

	pClient  = BLEDevice::createClient();
	Serial.println(" - Created client");

	pClient->setClientCallbacks(new MyClientCallback());

	Display.drawConnectionScreen();
	Display.counter=1;
	scan(); //initial scan which has a callback calling connectToServer() if the service is detected
}

void loop()
{
	watchdogFeed();
#ifdef WATCHDOG_TEST_HANG_MS
	//test builds only (env tdisplay-wdtest): emulate a BLE call that never returns
	if (millis() > WATCHDOG_TEST_HANG_MS){
		Serial.println("TEST: hanging loop on purpose");
		for(;;){ delay(100); }
	}
#endif
	//Deep sleep:
	if (_sleep && millis()-timedelay>1000){
		Serial.println("Going to sleep now");
		Display.displayOff();
		powerDeepSleep(); //waits for button release, ext0 wake-up on BUTTON1 (low)
	}


	//BLE:

  if(!pClient->isConnected() || (millis()-notifyTimeout) > 5000){
	//if no connection or notifications/navigation stop, we do a proper
	//disconnect and reconnect
	Serial.println("Connection lost or navigation turned off! Reconnecting...");
	pClient->disconnect();
	delay(50);

  //first try to connect to same device (necessary if app in background and we lost connection)
  //if this fails we scan again; it fails. e.g. when there was no initial connection (=no myDevice)
  //After 100s without notifications we scan for new devices even we still have connection

	if ((millis()-deviceTimeout)<100000){
	  //it is checked that we had initial connection and therefore a valid address
	  reconnect(); //uses myDevice from before again, also works in iOS background
	}

	if(!(pClient->isConnected())){
	  Serial.println("Scan again...");
	  //if reconnect was not successful or not executed (>100s), scan again
	  Display.drawConnectionScreen();
	  Display.counter++;
	  scan();
	}

	if ((millis()-deviceTimeout)>200000){
		_sleep=true;
	}
  }

  //to avoid abort we need to check if client is connected before reading or writing characteristics

  //in the worst case we lose connection between checking and reading -> better don't use flag and directly check in if-condition

  //Read characteristic if new data via notified or more than 4s elapsed since last read (to keep connection)
  if(_update && pClient->isConnected()){
	//std::string on older cores, Arduino String on 3.x and later: both are
	//binary safe and NUL-terminated at length()
	auto value = pRemoteCharacteristic->readValue(); //this crashes sometimes
	if (value.length()>4){
	  //in case we have update flag but characteristic changed due to navigation stop between
	  //Same offsets as before: direction [4], distance [5..8] little endian,
	  //street [9..]. parseNavPacket() checks the length first: the old
	  //value.substr(9) aborted when there were fewer than 9 bytes.
	  NavPacket nav;
	  if (parseNavPacket((const uint8_t*)value.c_str(), value.length(), &nav) == NAV_OK){
	    Serial.print("Street: ");
	    Serial.println(nav.street);

	    uint8_t d=nav.direction;
	    Serial.print("Direction: ");
	    Serial.println(d);

	    uint32_t dist=nav.distance;
	    Serial.print("Distance: ");
	    Serial.println(dist);

	    //Display - show the navigation instruction:
	    Display.drawNavigationScreen(&d, &dist, nav.street);
	    watchdogClearRestarts(); //navigation is working again
	  }
	  else {
	    Serial.print("Incomplete characteristic value, bytes: ");
	    Serial.println(value.length());
	  }
	}
	else {
	  Serial.println("Update flag was set but characteristic changed between notify and reading");
	}
	_update=false; //set flag back
  }

  delay(1000); // Delay a second between loops.

}

//Functions down here:

//Deep sleep:
//Called once from the power-button task after a POWER_BUTTON_HOLD_MS hold
//(replaces the GPIO32 ISR). loop() may be busy in a 5 s BLE scan, so the
//backlight goes off here straight away as feedback; loop() does the rest.
void onPowerButtonHeld(){
  Display.setBacklight(0);
  timedelay=millis();
  _sleep=true;
}


