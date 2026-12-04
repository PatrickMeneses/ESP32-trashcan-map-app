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

## First run
1. Allow notifications when asked.
2. Settings: upload your campus map, then tap "Copy ESP32 config" and paste it into the sketch.
3. Tap "Edit map" and tap where each bin is. Use the same ID as `BIN_ID` on that ESP32.
4. Keep "Alert me even when the app is closed" ticked.

## If background alerts stop
Some phones (Xiaomi, Oppo, Vivo, realme, Huawei, Samsung) kill background apps to save battery.
Go to Settings > Apps > Campus Bin Alert > Battery and choose "Unrestricted" / "No restrictions",
and on Xiaomi also turn on "Autostart".

## How it fits together
ESP32 --MQTT--> broker.hivemq.com --> this app (map view + background service)

Topics: `<prefix>/bins/<BIN_ID>/status` with `{"fill":82,"distance_cm":10.8,"rssi":-61}`
and `<prefix>/bins/<BIN_ID>/online` (`1` / `0`).
