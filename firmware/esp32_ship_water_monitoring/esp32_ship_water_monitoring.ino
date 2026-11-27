/*
 * ============================================================================
 * SHIP WATER MONITORING — ESP32 Arduino IDE Firmware (v2.2.0-esp32)
 * ============================================================================
 * Hardware:
 *   - Board          : ESP32 Dev Module
 *   - Sensor Tekanan : MPS20N0040D + Modul ADC 24-bit HX711
 *   - HX711 DOUT     : GPIO 19 (TIDAK BOLEH DIUBAH)
 *   - HX711 SCK      : GPIO 18 (TIDAK BOLEH DIUBAH)
 *   - Relay Pompa    : GPIO 33 (ACTIVE LOW: LOW = Pompa ON, HIGH = Pompa OFF)
 *   - LED Merah      : GPIO 25 (Air Rendah / Sensor Gagal)
 *   - LED Kuning     : GPIO 26 (Air Setengah / Pengisian)
 *   - LED Hijau      : GPIO 27 (Air Penuh)
 *
 * Library Arduino IDE yang diperlukan (Library Manager):
 *   1. HX711 Arduino Library (oleh Bogdan Necula / Bogde)
 *   2. ArduinoJson (v7.x atau v6.x)
 *   3. WebSockets (oleh Markus Sattler / Links2004)
 *
 * Fitur Utama:
 *   - Kontrol otomatis tangki kapal berjalan OTONOM di ESP32 meski Wi-Fi/Internet terputus.
 *   - Server HTTP REST lokal (Port 80): GET /api/status, POST /api/command, POST /api/config.
 *   - Server WebSocket lokal (Port 81): Push telemetri real-time & terima perintah + ACK instan.
 *   - Integrasi Firebase Realtime Database (mode jarak jauh) via HTTPS REST.
 *   - Autentikasi Perangkat HMAC-SHA256 (mbedTLS) & Anti-Duplikasi Perintah (Ring Buffer).
 * ============================================================================
 */

#include <WiFi.h>
#include <WebServer.h>
#include <WebSocketsServer.h>
#include <HTTPClient.h>
#include <WiFiClientSecure.h>
#include <Preferences.h>
#include <ArduinoJson.h>
#include <HX711.h>
#include <time.h>
#include "mbedtls/md.h"

// ============================================================================
// 1. KONFIGURASI PIN PERANGKAT KERAS (TETAP — JANGAN DIUBAH)
// ============================================================================
#define PIN_HX711_DOUT 19
#define PIN_HX711_SCK  18
#define PIN_RELAY_PUMP 33   // ACTIVE LOW: LOW = Pompa ON, HIGH = Pompa OFF
#define PIN_LED_RED    25
#define PIN_LED_YELLOW 26
#define PIN_LED_GREEN  27

// ============================================================================
// 2. KONFIGURASI JARINGAN, PERANGKAT, DAN FIREBASE (ISI SESUAI KAPAL ANDA)
// ============================================================================
const char* DEVICE_ID         = "ESP32-SHIP-01";
const char* FIRMWARE_VERSION  = "v2.2.0-esp32";

// Kredensial Wi-Fi Kapal (Mode Station); fallback ke Access Point jika gagal konek
const char* WIFI_SSID         = "YOUR_SHIP_WIFI_SSID";
const char* WIFI_PASSWORD     = "YOUR_SHIP_WIFI_PASSWORD";
const char* AP_FALLBACK_SSID  = "SHIP-WATER-ESP32";
const char* AP_FALLBACK_PASS  = "ShipWater2026"; // min 8 char

// Kunci rahasia pairing yang sama persis dengan di halaman Pengaturan aplikasi Android.
// Kosongkan ("") hanya untuk uji lokal tanpa HMAC; isi 32 karakter acak untuk produksi.
const char* DEVICE_AUTH_SECRET = "";

// Konfigurasi Firebase Realtime Database (opsional untuk mode internet jarak jauh)
// Contoh: "https://ship-water-project-default-rtdb.asia-southeast1.firebasedatabase.app"
const char* FIREBASE_RTDB_URL  = "";
// Token auth Firebase (misal Database secret / custom ID token perangkat), kosongkan jika rules dev
const char* FIREBASE_AUTH_TOKEN = "";

// Port Server Lokal
const uint16_t HTTP_PORT = 80;
const uint16_t WS_PORT   = 81;

// ============================================================================
// 3. STRUKTUR DATA KALIBRASI NON-LINEAR, AMBANG BATAS, DAN DEDUPLIKASI
// ============================================================================
struct CalPoint {
  long rawHx711;
  float pressureKpa;
  float levelPercent;
};

static const int MAX_CAL_POINTS = 8;
CalPoint calPoints[MAX_CAL_POINTS] = {
  { 835000L,  0.0f,   0.0f },
  { 1580000L, 4.2f,  25.0f },
  { 2490000L, 9.8f,  50.0f },
  { 3620000L, 16.9f, 75.0f },
  { 4980000L, 25.4f, 100.0f },
  { 0, 0, 0 }, { 0, 0, 0 }, { 0, 0, 0 }
};
int calPointCount = 5;
long minValidRaw = 100000L;
long maxValidRaw = 8000000L;

// Ambang batas level air (%)
float threshEmptyPct         = 5.0f;
float threshLowPct           = 25.0f;
float threshHalfPct          = 55.0f;
float threshHighPct          = 85.0f;
float threshMaxProtectionPct = 95.0f;
float tankCapacityLiters     = 5000.0f;

// Status sistem runtime
HX711 scale;
WebServer httpServer(HTTP_PORT);
WebSocketsServer wsServer(WS_PORT);
Preferences prefs;

enum OperatingMode { MODE_AUTO = 0, MODE_MANUAL = 1 };

long currentRawHx711          = 0;
float currentPressureKpa      = 0.0f;
float currentLevelPercent     = 0.0f;
String currentWaterStatus     = "EMPTY";
bool pumpOn                   = false;
OperatingMode operatingMode   = MODE_AUTO;
bool sensorFault              = false;
bool emergencyStop            = false;
bool lastAuthVerified         = false;

String lastCommandId          = "";
String lastCommandStatus      = "";
unsigned long long lastCommandConfirmedAtMs = 0ULL;

// Ring buffer anti-duplikasi perintah (mencegah perintah dieksekusi 2x)
static const int CMD_HISTORY_SIZE = 32;
struct ExecutedCmdEntry {
  String commandId;
  String status;
  unsigned long long confirmedAtMs;
};
ExecutedCmdEntry executedCmds[CMD_HISTORY_SIZE];
int executedCmdHead = 0;

unsigned long lastSensorMs     = 0;
unsigned long lastWsBroadcast  = 0;
unsigned long lastFirebaseSync = 0;
unsigned long lastFirebasePoll = 0;
bool prevPumpSentCloud         = false;
OperatingMode prevModeSentCloud = MODE_AUTO;

// ============================================================================
// 4. UTILITAS WAKTU, RELAY ACTIVE-LOW, DAN HMAC-SHA256
// ============================================================================
unsigned long long getEpochMs() {
  struct timeval tv;
  gettimeofday(&tv, nullptr);
  if (tv.tv_sec > 1700000000L) {
    return ((unsigned long long)tv.tv_sec * 1000ULL) + ((unsigned long long)tv.tv_usec / 1000ULL);
  }
  return (unsigned long long)millis();
}

void applyRelayOutput(bool turnOn) {
  pumpOn = turnOn;
  // LOGIKA ACTIVE LOW: LOW = Relay Aktif (Pompa ON), HIGH = Relay Mati (Pompa OFF)
  digitalWrite(PIN_RELAY_PUMP, turnOn ? LOW : HIGH);
}

String computeHmacSha256Hex(const String& secret, const String& message) {
  uint8_t hmacResult[32];
  mbedtls_md_context_t ctx;
  mbedtls_md_init(&ctx);
  mbedtls_md_setup(&ctx, mbedtls_md_info_from_type(MBEDTLS_MD_SHA256), 1);
  mbedtls_md_hmac_starts(&ctx, (const unsigned char*)secret.c_str(), secret.length());
  mbedtls_md_hmac_update(&ctx, (const unsigned char*)message.c_str(), message.length());
  mbedtls_md_hmac_finish(&ctx, hmacResult);
  mbedtls_md_free(&ctx);

  char hexBuf[65];
  for (int i = 0; i < 32; i++) {
    sprintf(hexBuf + (i * 2), "%02x", hmacResult[i]);
  }
  hexBuf[64] = '\0';
  return String(hexBuf);
}

bool constantTimeEquals(const String& a, const String& b) {
  if (a.length() != b.length()) return false;
  uint8_t diff = 0;
  for (size_t i = 0; i < a.length(); i++) {
    diff |= (uint8_t)(a[i] ^ b[i]);
  }
  return diff == 0;
}

bool verifyHttpDeviceAuth(const String& method, const String& path) {
  String devId = httpServer.header("X-Device-Id");
  if (devId.length() > 0 && devId != DEVICE_ID) {
    return false;
  }
  if (strlen(DEVICE_AUTH_SECRET) == 0) {
    lastAuthVerified = false;
    return true; // Mode dev tanpa kunci pairing
  }
  String tsStr     = httpServer.header("X-Timestamp");
  String nonce     = httpServer.header("X-Nonce");
  String signature = httpServer.header("X-Signature");
  if (tsStr.isEmpty() || nonce.isEmpty() || signature.isEmpty()) {
    lastAuthVerified = false;
    return false;
  }
  String canonical = String(DEVICE_ID) + "|" + tsStr + "|" + nonce + "|" + method + ":" + path;
  String expected  = computeHmacSha256Hex(String(DEVICE_AUTH_SECRET), canonical);
  lastAuthVerified = constantTimeEquals(signature, expected);
  return lastAuthVerified;
}

bool verifyCommandSignature(JsonObject doc) {
  String targetDev = doc["deviceId"] | String(DEVICE_ID);
  if (targetDev != DEVICE_ID) return false;
  if (strlen(DEVICE_AUTH_SECRET) == 0) {
    lastAuthVerified = false;
    return true;
  }
  String sig = doc["authSignature"] | "";
  String cmdId = doc["commandId"] | "";
  unsigned long long issuedAt = doc["issuedAtMs"] | 0ULL;
  String type = doc["type"] | "";
  String pumpVal = doc["pumpOn"].isNull() ? "-" : (doc["pumpOn"].as<bool>() ? "true" : "false");
  String modeVal = doc["mode"].isNull() ? "-" : doc["mode"].as<String>();

  String canonical = String(DEVICE_ID) + "|" + String((unsigned long long)issuedAt) + "|" +
                     cmdId + "|" + type + ":" + pumpVal + ":" + modeVal;
  String expected = computeHmacSha256Hex(String(DEVICE_AUTH_SECRET), canonical);
  lastAuthVerified = constantTimeEquals(sig, expected);
  return lastAuthVerified;
}

// ============================================================================
// 5. PEMBACAAN SENSOR HX711 + KALIBRASI NON-LINEAR MPS20N0040D
// ============================================================================
bool isRawFault(long raw) {
  return raw == 0 || raw == -1 || raw >= 8388607L || raw <= -8388608L ||
         raw < minValidRaw || raw > maxValidRaw;
}

void computeCalibratedReading(long raw) {
  currentRawHx711 = raw;
  if (isRawFault(raw) || calPointCount < 2) {
    sensorFault = true;
    currentPressureKpa = 0.0f;
    return;
  }
  sensorFault = false;

  if (raw <= calPoints[0].rawHx711) {
    currentPressureKpa = calPoints[0].pressureKpa;
    currentLevelPercent = constrain(calPoints[0].levelPercent, 0.0f, 100.0f);
    return;
  }

  int lastIdx = calPointCount - 1;
  if (raw >= calPoints[lastIdx].rawHx711) {
    long spanRaw = max(1L, calPoints[lastIdx].rawHx711 - calPoints[lastIdx - 1].rawHx711);
    float slope = (calPoints[lastIdx].pressureKpa - calPoints[lastIdx - 1].pressureKpa) / (float)spanRaw;
    currentPressureKpa = max(0.0f, calPoints[lastIdx].pressureKpa + slope * (float)(raw - calPoints[lastIdx].rawHx711));
    currentLevelPercent = constrain(calPoints[lastIdx].levelPercent, 0.0f, 100.0f);
    return;
  }

  for (int i = 0; i < lastIdx; i++) {
    if (raw >= calPoints[i].rawHx711 && raw <= calPoints[i + 1].rawHx711) {
      float span = (float)max(1L, calPoints[i + 1].rawHx711 - calPoints[i].rawHx711);
      float t = (float)(raw - calPoints[i].rawHx711) / span;
      currentPressureKpa = max(0.0f, calPoints[i].pressureKpa + t * (calPoints[i + 1].pressureKpa - calPoints[i].pressureKpa));
      currentLevelPercent = constrain(calPoints[i].levelPercent + t * (calPoints[i + 1].levelPercent - calPoints[i].levelPercent), 0.0f, 100.0f);
      return;
    }
  }
}

String classifyWaterStatus(float level) {
  if (level <= threshEmptyPct) return "EMPTY";
  if (level <= threshLowPct)   return "LOW";
  if (level <= threshHalfPct)  return "HALF";
  if (level <  threshHighPct)  return "HIGH";
  return "FULL";
}

// ============================================================================
// 6. KONTROL OTONOM POMPA & LED (BERJALAN LOKAL TANPA INTERNET/HP)
// ============================================================================
void runAutonomousPumpAndLedControl() {
  currentWaterStatus = classifyWaterStatus(currentLevelPercent);

  // Proteksi keselamatan keras tidak dapat dilewati oleh mode manual maupun perintah remote
  if (sensorFault || emergencyStop || currentLevelPercent >= threshMaxProtectionPct) {
    if (pumpOn) {
      applyRelayOutput(false);
    }
  } else if (operatingMode == MODE_AUTO) {
    // Logika histeresis otonom pada ESP32
    if (currentLevelPercent <= threshLowPct) {
      applyRelayOutput(true);
    } else if (currentLevelPercent >= threshHighPct) {
      applyRelayOutput(false);
    }
  }

  // Indikator LED sesuai spesifikasi hardware:
  // - Air rendah / sensor gagal: LED Merah (GPIO 25) ON
  // - Air setengah / pengisian: LED Kuning (GPIO 26) ON
  // - Air penuh: LED Hijau (GPIO 27) ON, Pompa OFF
  if (sensorFault || currentLevelPercent <= threshLowPct) {
    digitalWrite(PIN_LED_RED, HIGH);
    digitalWrite(PIN_LED_YELLOW, LOW);
    digitalWrite(PIN_LED_GREEN, LOW);
  } else if (currentLevelPercent >= threshHighPct) {
    digitalWrite(PIN_LED_RED, LOW);
    digitalWrite(PIN_LED_YELLOW, LOW);
    digitalWrite(PIN_LED_GREEN, HIGH);
  } else {
    digitalWrite(PIN_LED_RED, LOW);
    digitalWrite(PIN_LED_YELLOW, HIGH);
    digitalWrite(PIN_LED_GREEN, LOW);
  }
}

// ============================================================================
// 7. DEDUPLIKASI & EKSEKUSI PERINTAH AMAN
// ============================================================================
int findExecutedCommandIndex(const String& cmdId) {
  for (int i = 0; i < CMD_HISTORY_SIZE; i++) {
    if (executedCmds[i].commandId == cmdId && cmdId.length() > 0) {
      return i;
    }
  }
  return -1;
}

void recordExecutedCommand(const String& cmdId, const String& status, unsigned long long confirmedAt) {
  executedCmds[executedCmdHead].commandId = cmdId;
  executedCmds[executedCmdHead].status = status;
  executedCmds[executedCmdHead].confirmedAtMs = confirmedAt;
  executedCmdHead = (executedCmdHead + 1) % CMD_HISTORY_SIZE;

  lastCommandId = cmdId;
  lastCommandStatus = status;
  lastCommandConfirmedAtMs = confirmedAt;
}

String buildStatusJson() {
  JsonDocument doc;
  doc["event"] = "telemetry";
  doc["deviceId"] = DEVICE_ID;
  doc["firmwareVersion"] = FIRMWARE_VERSION;
  doc["uptimeSec"] = millis() / 1000UL;
  doc["rssi"] = WiFi.isConnected() ? WiFi.RSSI() : -65;
  doc["rawHx711"] = currentRawHx711;
  doc["pressureKpa"] = roundf(currentPressureKpa * 100.0f) / 100.0f;
  doc["levelPercent"] = roundf(currentLevelPercent * 10.0f) / 10.0f;
  doc["waterStatus"] = currentWaterStatus;
  doc["pumpOn"] = pumpOn;
  doc["relayPinLow"] = pumpOn; // true == GPIO 33 LOW
  doc["mode"] = (operatingMode == MODE_AUTO) ? "AUTO" : "MANUAL";
  doc["sensorFault"] = sensorFault;
  doc["emergencyStop"] = emergencyStop;
  if (lastCommandId.length() > 0) {
    doc["lastCommandId"] = lastCommandId;
    doc["lastCommandStatus"] = lastCommandStatus;
    doc["lastCommandConfirmedAtMs"] = (unsigned long long)lastCommandConfirmedAtMs;
  }
  doc["authVerified"] = lastAuthVerified;
  doc["timestampMs"] = (unsigned long long)getEpochMs();

  String out;
  serializeJson(doc, out);
  return out;
}

int processIncomingCommand(JsonObject req, String& ackJsonOut) {
  String cmdId = req["commandId"] | "";
  unsigned long long issuedAt = req["issuedAtMs"] | 0ULL;
  unsigned long long expiresAt = req["expiresAtMs"] | 0ULL;
  unsigned long long ttlMs = req["ttlMs"] | 15000ULL;
  String cmdType = req["type"] | "";

  unsigned long long nowMs = getEpochMs();
  JsonDocument ack;
  ack["event"] = "ack";
  ack["deviceId"] = DEVICE_ID;
  ack["commandId"] = cmdId;
  ack["issuedAtMs"] = (unsigned long long)issuedAt;

  // 1. Verifikasi Autentikasi Perangkat
  if (!verifyCommandSignature(req)) {
    ack["success"] = false;
    ack["status"] = "AUTH_FAILED";
    ack["message"] = "Tanda tangan HMAC-SHA256 perangkat tidak valid";
    ack["confirmedAtMs"] = (unsigned long long)nowMs;
    serializeJson(ack, ackJsonOut);
    return 401;
  }

  // 2. Cek Anti-Duplikasi (Idempotency)
  int dupIdx = findExecutedCommandIndex(cmdId);
  if (dupIdx >= 0) {
    ack["success"] = false;
    ack["status"] = "DUPLICATE_BLOCKED";
    ack["alreadyExecuted"] = true;
    ack["message"] = "Perintah duplikat ditolak oleh ESP32";
    ack["pumpOn"] = pumpOn;
    ack["relayPinLow"] = pumpOn;
    ack["mode"] = (operatingMode == MODE_AUTO) ? "AUTO" : "MANUAL";
    ack["confirmedAtMs"] = (unsigned long long)executedCmds[dupIdx].confirmedAtMs;
    serializeJson(ack, ackJsonOut);
    return 409;
  }

  // 3. Cek Batas Waktu Kedaluwarsa (jika waktu NTP tersinkron)
  if (nowMs > 1700000000000ULL && expiresAt > 1700000000000ULL && nowMs > expiresAt) {
    recordExecutedCommand(cmdId, "EXPIRED", nowMs);
    ack["success"] = false;
    ack["status"] = "EXPIRED";
    ack["message"] = "Perintah kedaluwarsa melewati batas waktu";
    ack["confirmedAtMs"] = (unsigned long long)nowMs;
    serializeJson(ack, ackJsonOut);
    return 422;
  }

  // 4. Proteksi Keamanan Keras pada ESP32
  bool rejected = false;
  String rejectReason = "";

  if (cmdType == "PUMP_ON") {
    if (emergencyStop) {
      rejected = true;
      rejectReason = "Proteksi Darurat aktif (EMERGENCY STOP)";
    } else if (sensorFault) {
      rejected = true;
      rejectReason = "Sensor MPS20N0040D / HX711 gagal kritis";
    } else if (currentLevelPercent >= threshMaxProtectionPct) {
      rejected = true;
      rejectReason = "Proteksi level maksimum tercapai";
    } else if (operatingMode == MODE_AUTO) {
      rejected = true;
      rejectReason = "Mode AUTO aktif; pindah ke MANUAL terlebih dahulu";
    } else {
      applyRelayOutput(true);
    }
  } else if (cmdType == "PUMP_OFF") {
    applyRelayOutput(false);
  } else if (cmdType == "SET_MODE_AUTO") {
    operatingMode = MODE_AUTO;
    prefs.begin("shipwater", false);
    prefs.putInt("mode", (int)operatingMode);
    prefs.end();
  } else if (cmdType == "SET_MODE_MANUAL") {
    operatingMode = MODE_MANUAL;
    prefs.begin("shipwater", false);
    prefs.putInt("mode", (int)operatingMode);
    prefs.end();
  } else if (cmdType == "EMERGENCY_STOP") {
    emergencyStop = true;
    applyRelayOutput(false);
  } else if (cmdType == "CLEAR_EMERGENCY") {
    emergencyStop = false;
  } else {
    rejected = true;
    rejectReason = "Tipe perintah tidak dikenal: " + cmdType;
  }

  runAutonomousPumpAndLedControl();

  String finalStatus = rejected ? "REJECTED_SAFETY" : "ACK_EXECUTED";
  recordExecutedCommand(cmdId, finalStatus, nowMs);

  ack["success"] = !rejected;
  ack["status"] = finalStatus;
  ack["message"] = rejected ? rejectReason : ("Perintah " + cmdType + " dikonfirmasi ESP32");
  ack["pumpOn"] = pumpOn;
  ack["relayPinLow"] = pumpOn;
  ack["mode"] = (operatingMode == MODE_AUTO) ? "AUTO" : "MANUAL";
  ack["alreadyExecuted"] = false;
  ack["confirmedAtMs"] = (unsigned long long)nowMs;
  serializeJson(ack, ackJsonOut);
  return rejected ? 422 : 200;
}

// ============================================================================
// 8. HANDLER HTTP REST & WEBSOCKET LOKAL
// ============================================================================
void handleGetStatus() {
  if (!verifyHttpDeviceAuth("GET", "/api/status")) {
    httpServer.send(401, "application/json", "{\"success\":false,\"status\":\"AUTH_FAILED\",\"message\":\"Unauthorized device header\"}");
    return;
  }
  httpServer.send(200, "application/json", buildStatusJson());
}

void handlePostCommand() {
  if (!verifyHttpDeviceAuth("POST", "/api/command")) {
    httpServer.send(401, "application/json", "{\"success\":false,\"status\":\"AUTH_FAILED\",\"message\":\"Unauthorized device header\"}");
    return;
  }
  JsonDocument doc;
  DeserializationError err = deserializeJson(doc, httpServer.arg("plain"));
  if (err) {
    httpServer.send(400, "application/json", "{\"success\":false,\"message\":\"JSON perintah tidak valid\"}");
    return;
  }
  String ackJson;
  int code = processIncomingCommand(doc.as<JsonObject>(), ackJson);
  httpServer.send(code, "application/json", ackJson);
  wsServer.broadcastTXT(buildStatusJson());
}

void handlePostConfig() {
  if (!verifyHttpDeviceAuth("POST", "/api/config")) {
    httpServer.send(401, "application/json", "{\"success\":false,\"status\":\"AUTH_FAILED\",\"message\":\"Unauthorized device header\"}");
    return;
  }
  JsonDocument doc;
  if (deserializeJson(doc, httpServer.arg("plain"))) {
    httpServer.send(400, "application/json", "{\"success\":false,\"message\":\"JSON konfigurasi tidak valid\"}");
    return;
  }

  tankCapacityLiters     = doc["tankCapacityLiters"]     | tankCapacityLiters;
  threshLowPct           = doc["lowPercent"]             | threshLowPct;
  threshHalfPct          = doc["halfPercent"]            | threshHalfPct;
  threshHighPct          = doc["highPercent"]            | threshHighPct;
  threshMaxProtectionPct = doc["maxProtectionPercent"]   | threshMaxProtectionPct;

  JsonObject cal = doc["calibration"];
  if (!cal.isNull()) {
    minValidRaw = cal["minValidRaw"] | minValidRaw;
    maxValidRaw = cal["maxValidRaw"] | maxValidRaw;
    JsonArray pts = cal["points"];
    if (!pts.isNull() && pts.size() >= 2) {
      int idx = 0;
      for (JsonObject pt : pts) {
        if (idx >= MAX_CAL_POINTS) break;
        calPoints[idx].rawHx711     = pt["rawHx711"]     | 0L;
        calPoints[idx].pressureKpa  = pt["pressureKpa"]  | 0.0f;
        calPoints[idx].levelPercent = pt["levelPercent"] | 0.0f;
        idx++;
      }
      calPointCount = idx;
    }
  }

  // Simpan konfigurasi ke NVS flash agar bertahan setelah reboot
  prefs.begin("shipwater", false);
  prefs.putFloat("lowPct", threshLowPct);
  prefs.putFloat("halfPct", threshHalfPct);
  prefs.putFloat("highPct", threshHighPct);
  prefs.putFloat("maxPct", threshMaxProtectionPct);
  prefs.end();

  httpServer.send(200, "application/json", "{\"success\":true,\"status\":\"ACK_EXECUTED\",\"message\":\"Konfigurasi & kalibrasi disimpan di ESP32\"}");
}

void onWebSocketEvent(uint8_t num, WStype_t type, uint8_t* payload, size_t length) {
  if (type == WStype_CONNECTED) {
    String status = buildStatusJson();
    wsServer.sendTXT(num, status);
  } else if (type == WStype_TEXT) {
    JsonDocument doc;
    if (deserializeJson(doc, payload, length)) return;
    String ackJson;
    processIncomingCommand(doc.as<JsonObject>(), ackJson);
    wsServer.sendTXT(num, ackJson);
    String telemetry = buildStatusJson();
    wsServer.broadcastTXT(telemetry);
  }
}

// ============================================================================
// 9. SINKRONISASI FIREBASE REALTIME DATABASE (MODE INTERNET JARAK JAUH)
// ============================================================================
String buildRtdbUrl(const String& path) {
  String base = String(FIREBASE_RTDB_URL);
  while (base.endsWith("/")) base.remove(base.length() - 1);
  String full = base + path;
  if (strlen(FIREBASE_AUTH_TOKEN) > 0) {
    full += "?auth=" + String(FIREBASE_AUTH_TOKEN);
  }
  return full;
}

void pushTelemetryToFirebase() {
  if (strlen(FIREBASE_RTDB_URL) == 0 || !WiFi.isConnected()) return;

  WiFiClientSecure client;
  client.setInsecure(); // Untuk produksi disarankan setCACert(rootCA)
  HTTPClient http;
  if (!http.begin(client, buildRtdbUrl("/.json"))) return;
  http.addHeader("Content-Type", "application/json");

  unsigned long long nowMs = getEpochMs();
  JsonDocument root;
  JsonObject dev = root["device"].to<JsonObject>();
  dev["deviceId"] = DEVICE_ID;
  dev["firmwareVersion"] = FIRMWARE_VERSION;
  dev["ipAddress"] = WiFi.localIP().toString();
  dev["uptimeSec"] = millis() / 1000UL;
  dev["rssi"] = WiFi.RSSI();
  dev["hx711DoutPin"] = PIN_HX711_DOUT;
  dev["hx711SckPin"] = PIN_HX711_SCK;
  dev["relayPin"] = PIN_RELAY_PUMP;
  dev["authEnabled"] = strlen(DEVICE_AUTH_SECRET) > 0;
  dev["updatedAtMs"] = (unsigned long long)nowMs;

  JsonObject tank = root["tank"].to<JsonObject>();
  tank["levelPercent"] = roundf(currentLevelPercent * 10.0f) / 10.0f;
  tank["pressureKpa"] = roundf(currentPressureKpa * 100.0f) / 100.0f;
  tank["rawHx711"] = currentRawHx711;
  tank["waterStatus"] = currentWaterStatus;
  tank["sensorFault"] = sensorFault;
  tank["updatedAtMs"] = (unsigned long long)nowMs;

  JsonObject pump = root["pump"].to<JsonObject>();
  pump["isOn"] = pumpOn;
  pump["relayActiveLowState"] = pumpOn ? "LOW" : "HIGH";
  pump["mode"] = (operatingMode == MODE_AUTO) ? "AUTO" : "MANUAL";
  pump["emergencyStop"] = emergencyStop;
  pump["maxProtectionPercent"] = threshMaxProtectionPct;
  pump["updatedAtMs"] = (unsigned long long)nowMs;

  JsonObject conn = root["connection"].to<JsonObject>();
  conn["localConnected"] = true;
  conn["cloudConnected"] = true;
  conn["syncSource"] = "ESP32_DIRECT";
  conn["lastSeenMs"] = (unsigned long long)nowMs;
  conn["lastSyncedAtMs"] = (unsigned long long)nowMs;

  String body;
  serializeJson(root, body);
  http.PATCH(body);
  http.end();
}

void pollCloudCommandsFromFirebase() {
  if (strlen(FIREBASE_RTDB_URL) == 0 || !WiFi.isConnected()) return;

  WiFiClientSecure client;
  client.setInsecure();
  HTTPClient http;
  if (!http.begin(client, buildRtdbUrl("/commands.json"))) return;
  int code = http.GET();
  if (code != 200) {
    http.end();
    return;
  }
  String raw = http.getString();
  http.end();
  if (raw == "null" || raw.length() < 4) return;

  JsonDocument cmdsDoc;
  if (deserializeJson(cmdsDoc, raw)) return;

  for (JsonPair kv : cmdsDoc.as<JsonObject>()) {
    String cmdKey = kv.key().c_str();
    JsonObject cmdObj = kv.value().as<JsonObject>();
    String status = cmdObj["status"] | "";
    if (status != "SENT") continue;

    String ackJson;
    processIncomingCommand(cmdObj, ackJson);

    // Kirim konfirmasi ACK kembali ke node /commands/{commandId}
    HTTPClient patchHttp;
    if (patchHttp.begin(client, buildRtdbUrl("/commands/" + cmdKey + ".json"))) {
      patchHttp.addHeader("Content-Type", "application/json");
      JsonDocument ackDoc;
      deserializeJson(ackDoc, ackJson);
      JsonDocument patchDoc;
      patchDoc["status"] = ackDoc["status"];
      patchDoc["confirmedAtMs"] = ackDoc["confirmedAtMs"];
      patchDoc["ackMessage"] = ackDoc["message"];
      patchDoc["relayPinLow"] = ackDoc["relayPinLow"];
      String patchBody;
      serializeJson(patchDoc, patchBody);
      patchHttp.PATCH(patchBody);
      patchHttp.end();
    }
  }
}

// ============================================================================
// 10. SETUP DAN LOOP UTAMA ESP32
// ============================================================================
void setup() {
  Serial.begin(115200);

  // Inisialisasi Relay ACTIVE-LOW ke kondisi OFF (HIGH) sebelum pinMode OUTPUT
  digitalWrite(PIN_RELAY_PUMP, HIGH);
  pinMode(PIN_RELAY_PUMP, OUTPUT);

  pinMode(PIN_LED_RED, OUTPUT);
  pinMode(PIN_LED_YELLOW, OUTPUT);
  pinMode(PIN_LED_GREEN, OUTPUT);
  digitalWrite(PIN_LED_RED, LOW);
  digitalWrite(PIN_LED_YELLOW, LOW);
  digitalWrite(PIN_LED_GREEN, LOW);

  // Muat preferensi terakhir dari NVS
  prefs.begin("shipwater", true);
  operatingMode          = (OperatingMode)prefs.getInt("mode", (int)MODE_AUTO);
  threshLowPct           = prefs.getFloat("lowPct", threshLowPct);
  threshHalfPct          = prefs.getFloat("halfPct", threshHalfPct);
  threshHighPct          = prefs.getFloat("highPct", threshHighPct);
  threshMaxProtectionPct = prefs.getFloat("maxPct", threshMaxProtectionPct);
  prefs.end();

  // Inisialisasi HX711 pada GPIO 19 (DOUT) & GPIO 18 (SCK)
  scale.begin(PIN_HX711_DOUT, PIN_HX711_SCK);

  // Koneksi Wi-Fi (Station mode dengan fallback AP lokal)
  WiFi.mode(WIFI_STA);
  WiFi.begin(WIFI_SSID, WIFI_PASSWORD);
  Serial.print("Menghubungkan ke Wi-Fi kapal");
  unsigned long startAttempt = millis();
  while (WiFi.status() != WL_CONNECTED && millis() - startAttempt < 10000UL) {
    delay(400);
    Serial.print(".");
  }

  if (WiFi.status() == WL_CONNECTED) {
    Serial.println("\nWi-Fi terhubung! IP: " + WiFi.localIP().toString());
    configTime(0, 0, "pool.ntp.org", "time.google.com");
  } else {
    Serial.println("\nWi-Fi STA gagal, mengaktifkan Access Point lokal...");
    WiFi.mode(WIFI_AP);
    WiFi.softAP(AP_FALLBACK_SSID, AP_FALLBACK_PASS);
    Serial.println("AP IP: " + WiFi.softAPIP().toString());
  }

  // Registrasi Header Autentikasi pada WebServer
  const char* headerKeys[] = { "X-Device-Id", "X-Timestamp", "X-Nonce", "X-Signature" };
  httpServer.collectHeaders(headerKeys, 4);
  httpServer.on("/api/status",  HTTP_GET,  handleGetStatus);
  httpServer.on("/api/command", HTTP_POST, handlePostCommand);
  httpServer.on("/api/config",  HTTP_POST, handlePostConfig);
  httpServer.begin();

  wsServer.begin();
  wsServer.onEvent(onWebSocketEvent);

  Serial.println("SHIP WATER MONITORING ESP32 Siap.");
}

void loop() {
  httpServer.handleClient();
  wsServer.loop();

  unsigned long now = millis();

  // 1. Pembacaan Sensor & Kontrol Otonom setiap 500ms (berjalan walau offline)
  if (now - lastSensorMs >= 500UL) {
    lastSensorMs = now;
    if (scale.wait_ready_timeout(200)) {
      long raw = scale.read_average(3);
      computeCalibratedReading(raw);
    } else {
      sensorFault = true;
    }
    runAutonomousPumpAndLedControl();
  }

  // 2. Push Telemetri Real-Time WebSocket setiap 1500ms
  if (now - lastWsBroadcast >= 1500UL) {
    lastWsBroadcast = now;
    wsServer.broadcastTXT(buildStatusJson());
  }

  // 3. Sinkronisasi Cloud Firebase RTDB (setiap 5 detik atau saat pompa/mode berubah)
  bool stateChanged = (pumpOn != prevPumpSentCloud) || (operatingMode != prevModeSentCloud);
  if (stateChanged || (now - lastFirebaseSync >= 5000UL)) {
    lastFirebaseSync = now;
    prevPumpSentCloud = pumpOn;
    prevModeSentCloud = operatingMode;
    pushTelemetryToFirebase();
  }

  // 4. Polling antrean perintah jarak jauh dari Firebase RTDB setiap 2.5 detik
  if (now - lastFirebasePoll >= 2500UL) {
    lastFirebasePoll = now;
    pollCloudCommandsFromFirebase();
  }
}
