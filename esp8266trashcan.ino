eeeeeeeeeeeeeeeee// Campus Bin Alert - ESP8266 (NodeMCU / Wemos D1 mini)
// Wi-Fi is set from your phone (no password in the code).
// Board: Tools > Board > "NodeMCU 1.0 (ESP-12E Module)"
// Libraries: PubSubClient by Nick O'Leary
//            WiFiManager by tzapu
//
// HOW WI-FI SETUP WORKS
// 1. If the board can't join its saved Wi-Fi within 20 seconds, it makes
//    its own hotspot called "CampusBin-Setup" (password: binsetup123).
// 2. Join that hotspot on your phone. A setup page opens by itself
//    (if not, open a browser and go to 192.168.4.1).
// 3. Tap "Configure WiFi", pick your network, type its password, Save.
// 4. The board remembers it, even after power off. To switch networks,
//    just turn the old one off: the setup hotspot comes back.

#include <ESP8266WiFi.h>
#include <WiFiManager.h>
#include <PubSubClient.h>
#include <Servo.h>

// ======== EDIT THESE ========
const char* TOPIC        = "campusbins/gczgw7/bins/BIN01/status";  // your prefix and BIN_ID from the app
const float BIN_DEPTH_CM = 30;   // sensor to bottom of the EMPTY bin
// ============================

#define echopin D0   // header 2 - ultrasonic ECHO (through voltage divider)
#define cappin  D1   // header 3 - capacitive sensor
#define inpin   D2   // header 4 - inductive sensor
#define gaspin  A0   // header 1 - gas sensor
#define trigpin D3   // ultrasonic TRIG - NO voltage divider here (D3 must stay HIGH at boot)

Servo myservo;
WiFiClient net;
PubSubClient mqtt(net);

int distance = 0;
long duration = 0;
int gasval = 0;
int capval = 0;
int inval = 0;
unsigned long lastSend = 0;
int lastCap = LOW;   // remembers the capacitive sensor's last state
bool servoUp = false;
unsigned long servoUpAt = 0;

void setup() {
  Serial.begin(9600);
  delay(500);
  pinMode(cappin, INPUT);
  pinMode(inpin, INPUT);
  pinMode(trigpin, OUTPUT);
  pinMode(echopin, INPUT);
  myservo.attach(D5);
  myservo.write(0);   // start in the down position

  WiFi.mode(WIFI_STA);
  WiFi.setPhyMode(WIFI_PHY_MODE_11G);   // helps with phone hotspots

  WiFiManager wm;
  wm.setConnectTimeout(20);          // try saved Wi-Fi for 20 s
  wm.setConfigPortalTimeout(300);    // setup hotspot stays up 5 min, then restarts and tries again
  Serial.println();
  Serial.println("Connecting to saved WiFi (or opening CampusBin-Setup)...");
  if (!wm.autoConnect("CampusBin-Setup", "binsetup123")) {
    Serial.println("No WiFi set up, restarting");
    ESP.restart();
  }
  Serial.print("connected to ");
  Serial.print(WiFi.SSID());
  Serial.print("  IP: ");
  Serial.println(WiFi.localIP());

  mqtt.setServer("broker.hivemq.com", 1883);
}

void loop() {
  // stay connected to the app's server
  if (!mqtt.connected()) {
    mqtt.connect(("bin-" + String(ESP.getChipId())).c_str());
  }
  mqtt.loop();

  
  gasval = analogRead(gaspin);
  capval = digitalRead(cappin);
  inval = digitalRead(inpin);
  

  // capacitive sensor just turned ON -> servo up to 180 for 1 second, then back down
  if (capval == HIGH && lastCap == LOW && !servoUp) {
    Serial.println("Capacitive triggered: servo up");
    myservo.write(180);
    servoUp = true;
    servoUpAt = millis();
  }
  lastCap = capval;

  // bring the servo back down after 1 second, without stopping the rest of the code
  if (servoUp && millis() - servoUpAt >= 1500) {
    myservo.write(0);
    servoUp = false;
  }

  digitalWrite(trigpin, LOW);
  delayMicroseconds(2);
  digitalWrite(trigpin, HIGH);
  delayMicroseconds(10);
  digitalWrite(trigpin, LOW);

  duration = pulseIn(echopin, HIGH, 30000);   // timeout so it can't freeze
  distance = (duration * .0343) / 2;

  /*
  Serial.print("gasval: ");    Serial.print(gasval);
  Serial.print(" capval: ");   Serial.print(capval);
  Serial.print(" inval: ");    Serial.print(inval);
  Serial.print(" Distance: "); Serial.println(distance);
  */

  // send to the app every 10 seconds (skip if the sensor got no echo)
  if (millis() - lastSend >= 10000 && distance > 0) {
    int fill = constrain((BIN_DEPTH_CM - distance) * 100 / BIN_DEPTH_CM, 0, 100);
    char msg[100];
    snprintf(msg, sizeof msg, "{\"fill\":%d,\"distance_cm\":%d,\"gas\":%d,\"cap\":%d,\"ir\":%d}",
             fill, distance, gasval, capval, inval);
    mqtt.publish(TOPIC, msg, true);
    Serial.print("Sent: "); Serial.println(msg);
    lastSend = millis();
  }

  delay(100);
}
