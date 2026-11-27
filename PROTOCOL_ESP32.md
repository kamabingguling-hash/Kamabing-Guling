# Protokol Komunikasi Android ↔ ESP32 & Firebase — SHIP WATER MONITORING

Dokumen ini mendefinisikan protokol komunikasi standar antara aplikasi Android **SHIP WATER MONITORING**, mikrokontroler **ESP32** (`firmware/esp32_ship_water_monitoring/esp32_ship_water_monitoring.ino`), dan **Firebase Realtime Database**.

---

## 1. Pemetaan Pin Perangkat Keras ESP32 (Tetap)

| Komponen | GPIO ESP32 | Logika / Fungsi |
|---|---|---|
| Sensor Tekanan MPS20N0040D (`HX711 DOUT`) | **19** | Input data ADC 24-bit |
| Sensor Tekanan MPS20N0040D (`HX711 SCK`) | **18** | Clock sinkronisasi HX711 |
| Relay Pompa Air | **33** | **ACTIVE LOW**: `LOW` = Pompa ON, `HIGH` = Pompa OFF |
| LED Merah | **25** | Air rendah (`EMPTY`/`LOW`) atau kegagalan sensor |
| LED Kuning | **26** | Air setengah / pengisian (`HALF`/`HIGH`) |
| LED Hijau | **27** | Air penuh (`FULL`) |

> **Kontrol Otonom ESP32:** Logika otomatis pompa (`AUTO MODE`) sepenuhnya dijalankan di dalam `loop()` ESP32. Meskipun aplikasi Android ditutup, Wi-Fi terputus, atau internet mati, ESP32 tetap memantau sensor HX711, mengendalikan relay, serta memutus pompa saat batas proteksi maksimum (`>= 95%`) atau kegagalan sensor.

---

## 2. Sistem Autentikasi Perangkat (HMAC-SHA256)

Untuk mencegah akses tidak sah di jaringan lokal maupun injeksi perintah jarak jauh, setiap permintaan dan paket perintah ditandatangani menggunakan kunci pasangan (`deviceAuthSecret`, tidak ditanamkan di kode sumber aplikasi).

- **Algoritma:** `HMAC-SHA256` (output 64 karakter hex huruf kecil).
- **Header HTTP REST & Handshake WebSocket:**
  - `X-Device-Id`: ID target perangkat (mis. `ESP32-SHIP-01`)
  - `X-Timestamp`: Epoch milidetik saat permintaan dibuat
  - `X-Nonce`: Nonce unik / `commandId`
  - `X-Signature`: `HMAC_SHA256(secret, "{deviceId}|{timestamp}|{nonce}|{METHOD}:{path}")`
- **Tanda Tangan Payload Perintah (WebSocket & Firebase RTDB):**
  - String kanonik: `"{deviceId}|{issuedAtMs}|{commandId}|{type}:{pumpOn}:{mode}"`
  - Disimpan di field JSON `authSignature`, `authTimestampMs`, dan `authNonce`.

---

## 3. Dokumentasi Endpoint API Lokal (ESP32 Wi-Fi)

Base URL HTTP default: `http://192.168.4.1:80/`  
URL WebSocket default: `ws://192.168.4.1:81/ws`

### A. `GET /api/status` — Membaca Level Air & Status Pompa

**Response `200 OK`:**
```json
{
  "event": "telemetry",
  "deviceId": "ESP32-SHIP-01",
  "firmwareVersion": "v2.2.0-esp32",
  "uptimeSec": 1420,
  "rssi": -54,
  "rawHx711": 2490000,
  "pressureKpa": 9.8,
  "levelPercent": 50.0,
  "waterStatus": "HALF",
  "pumpOn": true,
  "relayPinLow": true,
  "mode": "AUTO",
  "sensorFault": false,
  "emergencyStop": false,
  "lastCommandId": "cmd-9f41a2bc7e10",
  "lastCommandStatus": "ACK_EXECUTED",
  "lastCommandConfirmedAtMs": 1764247982120,
  "authVerified": true,
  "timestampMs": 1764247982500
}
```

### B. `POST /api/command` — Mengirim Perintah ON/OFF & Mode

**Request JSON:**
```json
{
  "event": "command",
  "deviceId": "ESP32-SHIP-01",
  "commandId": "cmd-9f41a2bc7e10",
  "idempotencyKey": "PUMP_ON_ON_1764247982000",
  "type": "PUMP_ON",
  "pumpOn": true,
  "mode": null,
  "emergencyStop": null,
  "issuedAtMs": 1764247982000,
  "expiresAtMs": 1764247997000,
  "ttlMs": 15000,
  "userId": "usr_chief_engineer",
  "authTimestampMs": 1764247982000,
  "authNonce": "cmd-9f41a2bc7e10",
  "authSignature": "6e1b9b8e..."
}
```

Nilai `type` yang didukung: `PUMP_ON`, `PUMP_OFF`, `SET_MODE_AUTO`, `SET_MODE_MANUAL`, `EMERGENCY_STOP`, `CLEAR_EMERGENCY`.

**Response Konfirmasi (`200 OK` / `401` / `409` / `422`):**
```json
{
  "event": "ack",
  "success": true,
  "deviceId": "ESP32-SHIP-01",
  "commandId": "cmd-9f41a2bc7e10",
  "status": "ACK_EXECUTED",
  "message": "Perintah PUMP_ON dikonfirmasi ESP32",
  "pumpOn": true,
  "relayPinLow": true,
  "mode": "MANUAL",
  "alreadyExecuted": false,
  "issuedAtMs": 1764247982000,
  "confirmedAtMs": 1764247982120
}
```

Kode status konfirmasi (`status`):
- `ACK_EXECUTED` (`200`): Perintah valid, autentikasi lolos, dan dieksekusi ESP32.
- `DUPLICATE_BLOCKED` (`409`): `commandId` sudah ada di ring-buffer 32 entri ESP32; relay tidak diubah dua kali.
- `REJECTED_SAFETY` (`422`): Ditolak proteksi level maksimum, sensor gagal, emergency stop, atau mode `AUTO`.
- `EXPIRED` (`422`): Melewati `expiresAtMs` (TTL 15 detik).
- `AUTH_FAILED` (`401`): `X-Signature` atau `authSignature` HMAC-SHA256 tidak cocok.

### C. `POST /api/config` — Sinkronisasi Ambang Batas & Kalibrasi Non-Linear

**Request JSON:**
```json
{
  "deviceId": "ESP32-SHIP-01",
  "tankCapacityLiters": 5000.0,
  "lowPercent": 25.0,
  "halfPercent": 55.0,
  "highPercent": 85.0,
  "maxProtectionPercent": 95.0,
  "calibration": {
    "zeroOffsetRaw": 835000,
    "minValidRaw": 100000,
    "maxValidRaw": 8000000,
    "points": [
      { "rawHx711": 835000,  "pressureKpa": 0.0,  "levelPercent": 0.0 },
      { "rawHx711": 1580000, "pressureKpa": 4.2,  "levelPercent": 25.0 },
      { "rawHx711": 2490000, "pressureKpa": 9.8,  "levelPercent": 50.0 },
      { "rawHx711": 3620000, "pressureKpa": 16.9, "levelPercent": 75.0 },
      { "rawHx711": 4980000, "pressureKpa": 25.4, "levelPercent": 100.0 }
    ]
  },
  "updatedAtMs": 1764248000000
}
```

---

## 4. Protokol WebSocket Real-Time (`ws://<ip>:81/ws`)

1. **ESP32 → Android (Push berkala setiap 1.5 detik & saat status berubah):** Mengirim payload JSON berfield `"event": "telemetry"` (format sama dengan `GET /api/status`).
2. **Android → ESP32 (Kirim perintah real-time):** Mengirim JSON `Esp32CommandPayload` (`"event": "command"`).
3. **ESP32 → Android (Balasan konfirmasi instan):** Mengirim JSON `Esp32CommandAck` (`"event": "ack"`) berisi `commandId`, `status`, `confirmedAtMs`, `pumpOn`, `relayPinLow`. Aplikasi Android langsung memperbarui log Room dan UI dengan latensi konfirmasi `(+X ms)`.

---

## 5. Struktur Firebase Realtime Database & Sinkronisasi Lokal–Cloud

```json
{
  "device": {
    "deviceId": "ESP32-SHIP-01",
    "firmwareVersion": "v2.2.0-esp32",
    "ipAddress": "192.168.1.50",
    "uptimeSec": 1420,
    "rssi": -54,
    "hx711DoutPin": 19,
    "hx711SckPin": 18,
    "relayPin": 33,
    "authEnabled": true,
    "updatedAtMs": 1764247982500
  },
  "tank": {
    "levelPercent": 50.0,
    "pressureKpa": 9.8,
    "rawHx711": 2490000,
    "waterStatus": "HALF",
    "sensorFault": false,
    "updatedAtMs": 1764247982500
  },
  "pump": {
    "isOn": true,
    "relayActiveLowState": "LOW",
    "mode": "AUTO",
    "emergencyStop": false,
    "maxProtectionPercent": 95.0,
    "updatedAtMs": 1764247982500
  },
  "connection": {
    "localConnected": true,
    "cloudConnected": true,
    "syncSource": "ESP32_DIRECT",
    "lastSeenMs": 1764247982500,
    "lastSyncedAtMs": 1764247982500
  },
  "commands": {
    "cmd-9f41a2bc7e10": {
      "deviceId": "ESP32-SHIP-01",
      "commandId": "cmd-9f41a2bc7e10",
      "type": "PUMP_ON",
      "pumpOn": true,
      "issuedAtMs": 1764247982000,
      "expiresAtMs": 1764247997000,
      "ttlMs": 15000,
      "userId": "uid_operator",
      "authSignature": "6e1b9b8e...",
      "status": "ACK_EXECUTED",
      "confirmedAtMs": 1764247982840,
      "ackMessage": "Perintah PUMP_ON dikonfirmasi ESP32",
      "relayPinLow": true
    }
  }
}
```

### Mekanisme Sinkronisasi Lokal ↔ Cloud
1. **Prioritas Jalur Otomatis:** Wi-Fi Lokal (WebSocket → HTTP REST) diprioritaskan. Jika ESP32 lokal tidak terjangkau dan Internet + RTDB aktif, Android otomatis beralih ke `CLOUD CONNECTED`.
2. **Cloud Mirroring dari Lokal:** Saat Android terhubung ke ESP32 lokal dan memiliki koneksi internet, snapshot terbaru (`device/`, `tank/`, `pump/`, `connection/`) disinkronkan ke RTDB setiap 5 detik atau segera saat pompa/mode berubah (`syncSource = ANDROID_LOCAL_MIRROR`).
3. **Pelacakan Konfirmasi Cloud:** Perintah yang dikirim lewat Firebase RTDB berstatus `SENT_CLOUD`, lalu Android melakukan polling `commands/{commandId}` hingga menerima status `ACK_EXECUTED` + `confirmedAtMs` dari ESP32 atau menandai `EXPIRED` bila melewati batas TTL.
4. **Sinkronisasi Konfigurasi:** Perubahan ambang batas dan titik kalibrasi dikirim bersamaan ke `POST /api/config` (lokal) dan `/config.json` (Firebase RTDB).

---

## 6. Contoh Firebase Realtime Database Security Rules

```json
{
  "rules": {
    "device":     { ".read": "auth != null", ".write": "auth.token.role == 'esp32_device' || auth != null" },
    "tank":       { ".read": "auth != null", ".write": "auth.token.role == 'esp32_device' || auth != null" },
    "pump":       { ".read": "auth != null", ".write": "auth.token.role == 'esp32_device' || auth != null" },
    "connection": { ".read": "auth != null", ".write": "auth != null" },
    "config":     { ".read": "auth != null", ".write": "auth != null" },
    "commands": {
      "$commandId": {
        ".read": "auth != null",
        ".write": "auth != null && newData.hasChildren(['commandId', 'issuedAtMs', 'expiresAtMs', 'type'])",
        ".validate": "newData.child('expiresAtMs').val() > newData.child('issuedAtMs').val()"
      }
    }
  }
}
```
