# Campus Bin Alert (Android) [CLAUDE CODED]

Shows every smart trash bin on your campus map and alerts you when one is full,
even when the app is closed (a background service keeps listening).

## Get the APK

**Option A: Android Studio**
1. Open this folder in Android Studio and wait for "Gradle sync" to finish.
2. Build > Build App Bundle(s) / APK(s) > Build APK(s).
3. Copy `app/build/outputs/apk/debug/app-debug.apk` to your phone and install it
   (allow "Install unknown apps" when asked).

**Option B: GitHub, no Android Studio needed**
1. Create a GitHub repo and upload everything in this folder (including `.github`).
2. Open the repo's Actions tab and wait for "Build APK" to finish (about 5 minutes).
3. Open the finished run, download `CampusBinAlert-apk`, unzip it, and install the APK.

## Set up the bin (ESP8266)

**Arduino IDE setup**
1. File > Preferences > Additional Boards Manager URLs, add:
   `http://arduino.esp8266.com/stable/package_esp8266com_index.json`
2. Boards Manager: install **esp8266**, then pick **NodeMCU 1.0 (ESP-12E Module)**.
3. Library Manager: install **PubSubClient** (by Nick O'Leary) and **WiFiManager** (by tzapu).
4. In `campus_bin_esp8266.ino`, set `TOPIC` to `<your prefix>/bins/BIN01/status`
   (prefix from the app's Settings) and `BIN_DEPTH_CM` to the depth of the empty bin. Upload.

**Connect the bin to Wi-Fi (from your phone)**
1. Power on the bin. If it can't find a saved network within 20 seconds, it opens a hotspot
   called **CampusBin-Setup** (password `binsetup123`).
2. Join it on your phone. The setup page opens by itself (or go to `192.168.4.1`).
3. Tap **Configure WiFi**, pick your network, enter its password, Save.
   The bin remembers it after power off. To switch, turn the old network off and repeat.
4. The network must be **2.4 GHz** and **WPA2-Personal** (phone hotspots: check both settings).

## First run of the app
1. Allow notifications and location when asked.
2. Settings: check the **topic prefix** (e.g. `campusbins/gczgw7`); it must match the `TOPIC` in the sketch.
   The campus map (`app/src/main/assets/campus-map.png`) is built in; upload a different one in Settings if needed.
3. **Calibrate GPS** (once, outdoors): tap "Calibrate GPS", then for 3 spots far apart
   (e.g. Entrance and two opposite corners): tap the spot on the map, stand on it, press "I'm standing here".
   Your blue dot then follows you on the campus map.
4. Add bins: stand next to a bin and tap **+ Add bin here**, or tap "Edit map" and tap the spot.
   Use the same ID as in that bin's sketch `TOPIC` (e.g. `BIN01`, capitals matter). Drag pins to fine-tune.
5. Keep "Alert me even when the app is closed" ticked.

GPS on phones is accurate to about 3–10 m outdoors and worse indoors, so a pin may need a small drag.

## Odor alerts
Each bin sends its gas sensor reading (`gas`). When it reaches the odor level set in Settings
(default 400; ESP8266 reads 0–1023, ESP32 reads 0–4095), the bin's pin gets a purple **Odor** badge
and you get an "Odor detected" notification, even with the app closed.
Use **Settings > Test odor alert** to try it without a real smell. To pick a good level, open a bin's
details to see its live gas reading in clean air, then set the alert somewhat above that.

## Wiring

| Header | NodeMCU pin | Part | Notes |
| --- | --- | --- | --- |
| 1 | A0 | Gas sensor | |
| 2 | D0 | Ultrasonic ECHO | through 1kΩ / 2kΩ divider |
| 3 | D1 | Capacitive sensor (LJC18A3-B-Z/BY) | brown to +12V, blue to GND, black through 4.7kΩ, then 1kΩ / 2kΩ divider |
| 4 | D2 | Inductive sensor | |
| – | D3 | Ultrasonic TRIG | **no** divider (D3 must stay HIGH at boot) |
| – | D5 | Servo | power from 5V (VIN or separate supply), not 3V3 |

All grounds (ESP8266, 12V supply, sensors, servo) must be connected together.
When the capacitive sensor triggers, the servo moves to 180° for 1 second, then back to 0°.

## If background alerts stop
Some phones (Xiaomi, Oppo, Vivo, realme, Huawei, Samsung) kill background apps to save battery.
Go to Settings > Apps > Campus Bin Alert > Battery and choose "Unrestricted" / "No restrictions",
and on Xiaomi also turn on "Autostart".

## How it fits together
ESP8266 --MQTT--> broker.hivemq.com --> this app (map view + background service)

Topic: `<prefix>/bins/<BIN_ID>/status`, sent every 10 seconds, e.g.
`{"fill":82,"distance_cm":11,"gas":312,"cap":0,"ir":1}`
(the app uses `fill`; `gas`, `cap` and `ir` are sent for later use).
