# SHIP WATER MONITORING — Dokumentasi Struktur Kode & Sistem IoT

Aplikasi Android native Kotlin + Jetpack Compose (Material 3) dengan arsitektur MVVM untuk monitoring dan pengendalian pengisian air tangki kapal laut berbasis ESP32, sensor tekanan MPS20N0040D, modul ADC HX711, relay pompa active-low, dan indikator LED.

## 1. Struktur Paket (`app/src/main/java/com/example/`)

- `ShipWaterApp.kt`: Inisialisasi dependency graph aplikasi (Room Database, DataStore, NetworkMonitor, Esp32Client, FirebaseRestClient, AuthRepository, ShipWaterRepository).
- `MainActivity.kt`: Entry point edge-to-edge dengan alur `SplashScreen` → `AuthScreen` → `ShipWaterMainShell` (Dashboard, Kontrol Pompa, Riwayat, Pengaturan).
- `data/model/ShipWaterModels.kt`: Model domain (`ShipTankState`, `DualConnectionState`, `PumpCommand`, `TankCalibration`, `TankThresholds`, `GpioPinMap`, `AuthUser`) serta payload DTO untuk ESP32 REST/WebSocket dan skema Firebase RTDB.
- `data/domain/TankCalibrationEngine.kt`: Interpolasi kurva kalibrasi non-linear multi-titik (Raw HX711 → Tekanan kPa → Persentase 0–100%), deteksi kegagalan sensor, klasifikasi status (`EMPTY`, `LOW`, `HALF`, `HIGH`, `FULL`), serta derivasi logika relay Active-Low dan LED GPIO.
- `data/domain/CommandSecurityValidator.kt`: Pembuat `commandId` unik (UUID), batas waktu kedaluwarsa (`expiresAtMs`), pencegahan perintah duplikat (`commandId`, `idempotencyKey`, & debounce), dan interlock keamanan (memblokir `PUMP ON` saat level maksimum, sensor gagal, emergency stop, atau mode `AUTO`).
- `data/domain/DeviceAuthSigner.kt`: Penandatanganan dan verifikasi autentikasi perangkat **HMAC-SHA256** (`X-Device-Id`, `X-Timestamp`, `X-Nonce`, `X-Signature`, dan `authSignature` pada payload perintah).
- `data/local/`: `AppDatabase.kt`, `Entities.kt`, `Daos.kt`, `PasswordHasher.kt` (penyimpanan terisolasi `isDemo = true` vs `isDemo = false` untuk telemetri, sesi waktu pengisian, riwayat perintah pompa beserta timestamp konfirmasi, riwayat perubahan mode, peringatan, dan akun operator dengan salt SHA-256).
- `data/preferences/SettingsDataStore.kt`: Penyimpanan preferensi koneksi lokal ESP32 (`esp32Host`, `esp32Port` HTTP 80, `esp32WsPort` WS 81), kredensial pairing perangkat (`targetDeviceId`, `deviceAuthSecret`), konfigurasi Firebase opsional, ambang level, titik kalibrasi non-linear, mode sumber data (`DEMO` vs `LIVE`), dan sesi login.
- `data/remote/`:
  - `Esp32ApiService.kt` & `Esp32Client.kt`: Komunikasi lokal Wi-Fi terautentikasi HMAC-SHA256 menggunakan HTTP REST (`GET /api/status`, `POST /api/command`, `POST /api/config`) dan WebSocket (`ws://<ip>:<wsPort>/ws`) dengan dukungan ACK perintah real-time.
  - `FirebaseRestClient.kt`: Integrasi Firebase Auth, Realtime Database (mirroring Lokal ↔ Cloud, sinkronisasi konfigurasi, dan polling ACK perintah), serta Cloud Firestore berbasis REST ketika pengguna mengisi konfigurasi proyek Firebase di Pengaturan (tanpa kredensial tertanam di aplikasi).
  - `NetworkMonitor.kt`: Pemantauan status Wi-Fi lokal dan ketersediaan internet melalui `ConnectivityManager`.
- `data/simulation/ShipTankSimulator.kt`: Simulator fisika khusus **DEMO MODE** untuk pengujian tanpa perangkat keras ESP32.
- `data/repository/AuthRepository.kt` & `ShipWaterRepository.kt`: Orkestrasi jalur koneksi ganda otomatis, sinkronisasi lokal–cloud, watchdog pendeteksi data *stale*, pencatatan sesi durasi pengisian, serta manajemen perintah idempoten dengan konfirmasi ACK.
- `ui/`: `AuthViewModel.kt`, `ShipWaterViewModel.kt`, `theme/` (Maritime Navy Blue `#0B2545`, White, Cyan, Green, Yellow, Red), `components/` (`TankVisualGauge`, `TelemetryLineChart`, `StatusBadges`), dan `screens/` (`SplashScreen`, `AuthScreen`, `DashboardScreen`, `PumpControlScreen`, `HistoryScreen`, `SettingsScreen`).
- `/PROTOCOL_ESP32.md` & `/firmware/esp32_ship_water_monitoring/esp32_ship_water_monitoring.ino`: Spesifikasi endpoint API, skema JSON, aturan keamanan Firebase RTDB, serta firmware Arduino IDE lengkap untuk ESP32 + HX711 dengan kontrol otomatis otonom.

## 2. Pemetaan Pin Perangkat Keras ESP32

| Komponen | Pin ESP32 | Keterangan |
|---|---|---|
| HX711 DOUT | GPIO 19 | Data ADC 24-bit dari sensor tekanan MPS20N0040D |
| HX711 SCK | GPIO 18 | Clock sinkronisasi HX711 |
| Relay Pompa | GPIO 33 | **Active-Low**: `LOW` = Pompa ON, `HIGH` = Pompa OFF |
| LED Merah | GPIO 25 | Air rendah (`EMPTY`/`LOW`) atau kegagalan sensor |
| LED Kuning | GPIO 26 | Air setengah/pengisian (`HALF`/`HIGH`) |
| LED Hijau | GPIO 27 | Air penuh (`FULL`) |

## 3. Struktur Firebase & Keamanan

Struktur node yang didukung di Firebase Realtime Database / Firestore:
- `device/` (`deviceId`, `firmwareVersion`, `ipAddress`, `uptimeSec`, `rssi`, pin map)
- `tank/` (`levelPercent`, `pressureKpa`, `rawHx711`, `waterStatus`, `sensorFault`, `updatedAtMs`)
- `pump/` (`isOn`, `relayActiveLowState`, `mode`, `emergencyStop`, `maxProtectionPercent`)
- `connection/` (`localConnected`, `cloudConnected`, `lastSeenMs`)
- `commands/{commandId}` (`commandId`, `idempotencyKey`, `type`, `issuedAtMs`, `expiresAtMs`, `userId`)
- `history/` & `alerts/`
