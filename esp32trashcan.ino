// Campus Bin Alert - ESP32 version (same app, same features as the ESP8266 sketch)
// Wi-Fi is set from your phone (no password in the code).
// Board: Tools > Board > "ESP32 Dev Module"
// Libraries: PubSubClient by Nick O'Leary
//            WiFiManager by tzapu
//            ESP32Servo by Kevin Harrington   (the normal Servo library doesn't work on ESP32)
//
// HOW WI-FI SETUP WORKS
// 1. If the board can't join its saved Wi-Fi within 20 seconds, it makes
//    its own hotspot called "CampusBin-Setup" (password: binsetup123).
// 2. Join that hotspot on your phone. A setup page opens by itself
//    (if not, open a browser and go to 192.168.4.1).
// 3. Tap "Configure WiFi", pick your network, type its password, Save.
// 4. The board remembers it, even after power off.

#include <WiFi.h>
#include <WiFiManager.h>
#include <PubSubClient.h>
#include <ESP32Servo.h>

// ======== EDIT THESE ========
const char* TOPIC        = "campusbins/gczgw7/bins/BIN01/status";  // your prefix and BIN_ID from the app
const float BIN_DEPTH_CM = 60;   // sensor to bottom of the EMPTY bin
// ============================

// ESP32 pins (all 3.3V: any 5V/12V signal needs a voltage divider)
#define echopin  18   // ultrasonic ECHO (through 1k/2k divider)
#define cappin   19   // capacitive sensor (through 4.7k + 1k/2k from 12V)
#define inpin    21   // inductive sensor (through divider)
#define gaspin   34   // gas sensor analog out (ADC1 pin: works while Wi-Fi is on)
#define trigpin  23   // ultrasonic TRIG (no divider needed)
#define servopin 13   // servo signal

Servo myservo;
WiFiClient net;
PubSubClient mqtt(net);

int distance = 0;
long duration = 0;
int gasval = 0;
int capval = 0;
int inval = 0;
unsigned long lastSend = 0;
int lastCap = LOW;
bool servoUp = false;
unsigned long servoUpAt = 0;

void setup() {
  Serial.begin(115200);
  delay(500);
  pinMode(cappin, INPUT);
  pinMode(inpin, INPUT);
  pinMode(trigpin, OUTPUT);
  pinMode(echopin, INPUT);
  myservo.attach(servopin);
  myservo.write(0);   // start in the down position

  WiFi.mode(WIFI_STA);
  WiFiManager wm;
  wm.setConnectTimeout(20);          // try saved Wi-Fi for 20 s
  wm.setConfigPortalTimeout(300);    // setup hotspot stays up 5 min, then restarts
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
    mqtt.connect(("bin-" + String((uint32_t)ESP.getEfuseMac(), HEX)).c_str());
  }
  mqtt.loop();

  gasval = analogRead(gaspin);   // ESP32 reads 0-4095 (ESP8266 was 0-1023)
  capval = digitalRead(cappin);
  inval = digitalRead(inpin);

  // capacitive sensor just turned ON -> servo up to 180
  if (capval == HIGH && lastCap == LOW && !servoUp) {
    Serial.println("Capacitive triggered: servo up");
    myservo.write(180);
    servoUp = true;
    servoUpAt = millis();
  }
  lastCap = capval;

  // bring the servo back down after 1 second, without stopping the rest of the code
  if (servoUp && millis() - servoUpAt >= 1000) {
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

  Serial.print("gasval: ");    Serial.print(gasval);
  Serial.print(" capval: ");   Serial.print(capval);
  Serial.print(" inval: ");    Serial.print(inval);
  Serial.print(" Distance: "); Serial.println(distance);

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
