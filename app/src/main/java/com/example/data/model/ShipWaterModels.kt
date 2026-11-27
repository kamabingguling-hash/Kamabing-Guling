package com.example.data.model

import com.squareup.moshi.JsonClass

/**
 * Water level classification matching the maritime tank monitoring specification.
 */
enum class WaterLevelStatus(val label: String) {
    EMPTY("EMPTY"),
    LOW("LOW"),
    HALF("HALF"),
    HIGH("HIGH"),
    FULL("FULL")
}

/**
 * Pump operating mode on ESP32 and mobile controller.
 */
enum class OperatingMode(val label: String) {
    AUTO("AUTO"),
    MANUAL("MANUAL")
}

/**
 * Explicit dual-connection status required by the system specification.
 */
enum class ConnectionModeStatus(val label: String) {
    LOCAL_CONNECTED("LOCAL CONNECTED"),
    CLOUD_CONNECTED("CLOUD CONNECTED"),
    ESP32_OFFLINE("ESP32 OFFLINE"),
    INTERNET_DISCONNECTED("INTERNET DISCONNECTED")
}

/**
 * Strict separation between simulated demo telemetry and real ESP32 hardware telemetry.
 */
enum class DataSourceMode(val label: String) {
    DEMO("DEMO MODE"),
    LIVE("LIVE DEVICE MODE")
}

enum class AlertSeverity(val labelId: String) {
    INFO("Info"),
    WARNING("Peringatan"),
    CRITICAL_LOW("Kritis Rendah"),
    CRITICAL_HIGH("Kritis Luapan / Max"),
    SENSOR_FAULT("Sensor Gagal"),
    CONNECTION_LOST("Koneksi Putus")
}

enum class ThemePreference(val labelId: String) {
    LIGHT("Maritime Deck (Putih & Navy)"),
    DARK("Night Bridge (Gelap)"),
    SYSTEM("Ikuti Sistem")
}

enum class CommandType(val label: String) {
    PUMP_ON("PUMP ON"),
    PUMP_OFF("PUMP OFF"),
    SET_MODE_AUTO("AUTO MODE"),
    SET_MODE_MANUAL("MANUAL MODE"),
    EMERGENCY_STOP("EMERGENCY STOP"),
    CLEAR_EMERGENCY("RESET EMERGENCY"),
    UPDATE_CONFIG("SYNC CONFIG")
}

enum class CommandStatus(val label: String) {
    PENDING("Menunggu"),
    SENT_LOCAL("Terkirim (Lokal Wi-Fi)"),
    SENT_CLOUD("Terkirim (Cloud Firebase)"),
    RECEIVED_ESP32("Diterima ESP32"),
    ACK_EXECUTED("Dikonfirmasi & Dijalankan ESP32"),
    REJECTED_SAFETY("Ditolak Proteksi Keamanan"),
    EXPIRED("Kedaluwarsa (Timeout)"),
    DUPLICATE_BLOCKED("Duplikat Diblokir"),
    FAILED("Gagal Terkirim")
}

/**
 * Hardware GPIO mapping for the Ship Water Monitoring ESP32 controller.
 */
object GpioPinMap {
    const val HX711_DOUT = 19
    const val HX711_SCK = 18
    const val RELAY_PUMP = 33 // Active-Low: LOW = Pump ON, HIGH = Pump OFF
    const val LED_RED = 25
    const val LED_YELLOW = 26
    const val LED_GREEN = 27
}

/**
 * Single calibration anchor mapping raw 24-bit HX711 ADC count to MPS20N0040D pressure (kPa)
 * and calibrated non-linear tank water level (%).
 */
@JsonClass(generateAdapter = true)
data class CalibrationPoint(
    val rawHx711: Long,
    val pressureKpa: Float,
    val levelPercent: Float
)

/**
 * Non-linear multi-point sensor calibration configuration.
 */
@JsonClass(generateAdapter = true)
data class TankCalibration(
    val zeroOffsetRaw: Long = 835000L,
    val minValidRaw: Long = 100000L,
    val maxValidRaw: Long = 8000000L,
    val points: List<CalibrationPoint> = defaultPoints()
) {
    companion object {
        fun defaultPoints(): List<CalibrationPoint> = listOf(
            CalibrationPoint(rawHx711 = 835000L, pressureKpa = 0.0f, levelPercent = 0f),
            CalibrationPoint(rawHx711 = 1580000L, pressureKpa = 4.2f, levelPercent = 25f),
            CalibrationPoint(rawHx711 = 2490000L, pressureKpa = 9.8f, levelPercent = 50f),
            CalibrationPoint(rawHx711 = 3620000L, pressureKpa = 16.9f, levelPercent = 75f),
            CalibrationPoint(rawHx711 = 4980000L, pressureKpa = 25.4f, levelPercent = 100f)
        )
    }
}

/**
 * Configurable water level thresholds (0..100%).
 */
data class TankThresholds(
    val emptyPercent: Float = 5f,
    val lowPercent: Float = 25f,
    val halfPercent: Float = 55f,
    val highPercent: Float = 85f,
    val maxProtectionPercent: Float = 95f
)

/**
 * Physical GPIO LED & Active-Low Relay status derived from water status and pump state.
 */
data class HardwareIndicators(
    val relayPinLow: Boolean, // true when GPIO 33 == LOW (pump active)
    val redLedOn: Boolean,    // GPIO 25
    val yellowLedOn: Boolean, // GPIO 26
    val greenLedOn: Boolean   // GPIO 27
)

/**
 * Authoritative live/demo tank snapshot displayed across Dashboard and Pump Control.
 */
data class ShipTankState(
    val tankId: String = "main_ship_tank",
    val tankName: String = "Tangki Air Utama Kapal",
    val levelPercent: Float = 0f,
    val volumeLiters: Float = 0f,
    val capacityLiters: Float = 5000f,
    val pressureKpa: Float = 0f,
    val rawHx711: Long = 0L,
    val waterStatus: WaterLevelStatus = WaterLevelStatus.EMPTY,
    val pumpOn: Boolean = false,
    val operatingMode: OperatingMode = OperatingMode.AUTO,
    val sensorFault: Boolean = false,
    val emergencyStop: Boolean = false,
    val isDemo: Boolean = true,
    val lastUpdatedMs: Long = 0L,
    val isStale: Boolean = false,
    val deviceId: String = "ESP32-SHIP-01",
    val rssiDbm: Int = -55,
    val uptimeSec: Long = 0L,
    val firmwareVersion: String = "v2.1.0-esp32",
    val thresholds: TankThresholds = TankThresholds(),
    val indicators: HardwareIndicators = HardwareIndicators(
        relayPinLow = false,
        redLedOn = true,
        yellowLedOn = false,
        greenLedOn = false
    )
)

/**
 * Dual-link network and endpoint connection status.
 */
data class DualConnectionState(
    val status: ConnectionModeStatus = ConnectionModeStatus.ESP32_OFFLINE,
    val localWifiAvailable: Boolean = false,
    val internetAvailable: Boolean = false,
    val esp32LocalConnected: Boolean = false,
    val localTransportLabel: String = "Belum Terhubung",
    val cloudConnected: Boolean = false,
    val firebaseConfigured: Boolean = false,
    val deviceAuthEnabled: Boolean = false,
    val activeChannelLabel: String = "Tidak ada jalur aktif",
    val syncStatusLabel: String = "Belum Disinkronkan",
    val lastPacketMs: Long = 0L,
    val lastCloudSyncMs: Long = 0L,
    val lastError: String? = null
)

/**
 * Secured command envelope with unique ID, TTL expiration, confirmation timestamp, and idempotency tracking.
 */
data class PumpCommand(
    val commandId: String,
    val idempotencyKey: String,
    val type: CommandType,
    val targetValue: String,
    val issuedByEmail: String,
    val issuedAtMs: Long,
    val expiresAtMs: Long,
    val confirmedAtMs: Long? = null,
    val confirmationSource: String = "",
    val status: CommandStatus = CommandStatus.PENDING,
    val statusNote: String = ""
)

/**
 * Authenticated ship operator session.
 */
data class AuthUser(
    val uid: String,
    val name: String,
    val email: String,
    val role: String,
    val authProvider: String
)

// --- ESP32 HTTP REST / WebSocket JSON Payloads ---

@JsonClass(generateAdapter = true)
data class Esp32StatusPayload(
    val event: String = "telemetry",
    val deviceId: String = "ESP32-SHIP-01",
    val firmwareVersion: String = "v2.2.0-esp32",
    val uptimeSec: Long = 0L,
    val rssi: Int = -60,
    val rawHx711: Long = 0L,
    val pressureKpa: Float? = null,
    val levelPercent: Float? = null,
    val waterStatus: String? = null,
    val pumpOn: Boolean = false,
    val relayPinLow: Boolean? = null,
    val mode: String = "AUTO",
    val sensorFault: Boolean = false,
    val emergencyStop: Boolean = false,
    val lastCommandId: String? = null,
    val lastCommandStatus: String? = null,
    val lastCommandConfirmedAtMs: Long? = null,
    val authVerified: Boolean? = null,
    val timestampMs: Long? = null
)

@JsonClass(generateAdapter = true)
data class Esp32CommandPayload(
    val event: String = "command",
    val deviceId: String = "ESP32-SHIP-01",
    val commandId: String,
    val idempotencyKey: String,
    val type: String,
    val pumpOn: Boolean? = null,
    val mode: String? = null,
    val emergencyStop: Boolean? = null,
    val issuedAtMs: Long,
    val expiresAtMs: Long,
    val ttlMs: Long = 15_000L,
    val userId: String,
    val authTimestampMs: Long? = null,
    val authNonce: String? = null,
    val authSignature: String? = null,
    val status: String = "SENT",
    val confirmedAtMs: Long? = null,
    val ackMessage: String? = null,
    val relayPinLow: Boolean? = null
)

@JsonClass(generateAdapter = true)
data class Esp32CommandAck(
    val event: String = "ack",
    val success: Boolean = false,
    val deviceId: String? = null,
    val commandId: String? = null,
    val status: String? = null,
    val message: String? = null,
    val pumpOn: Boolean? = null,
    val relayPinLow: Boolean? = null,
    val mode: String? = null,
    val alreadyExecuted: Boolean = false,
    val issuedAtMs: Long? = null,
    val confirmedAtMs: Long? = null
)

@JsonClass(generateAdapter = true)
data class Esp32ConfigSyncPayload(
    val deviceId: String = "ESP32-SHIP-01",
    val tankCapacityLiters: Float,
    val lowPercent: Float,
    val halfPercent: Float,
    val highPercent: Float,
    val maxProtectionPercent: Float,
    val calibration: TankCalibration,
    val updatedAtMs: Long = System.currentTimeMillis()
)

// --- Firebase Realtime Database Schema DTOs (device/, tank/, pump/, connection/, config/, commands/) ---

@JsonClass(generateAdapter = true)
data class FirebaseRtdbSnapshot(
    val device: FirebaseDeviceNode? = null,
    val tank: FirebaseTankNode? = null,
    val pump: FirebasePumpNode? = null,
    val connection: FirebaseConnectionNode? = null,
    val config: Esp32ConfigSyncPayload? = null
)

@JsonClass(generateAdapter = true)
data class FirebaseDeviceNode(
    val deviceId: String = "ESP32-SHIP-01",
    val firmwareVersion: String = "v2.2.0-esp32",
    val ipAddress: String = "",
    val uptimeSec: Long = 0L,
    val rssi: Int = -65,
    val hx711DoutPin: Int = GpioPinMap.HX711_DOUT,
    val hx711SckPin: Int = GpioPinMap.HX711_SCK,
    val relayPin: Int = GpioPinMap.RELAY_PUMP,
    val authEnabled: Boolean = false,
    val updatedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class FirebaseTankNode(
    val levelPercent: Float = 0f,
    val pressureKpa: Float = 0f,
    val rawHx711: Long = 0L,
    val waterStatus: String = "EMPTY",
    val sensorFault: Boolean = false,
    val updatedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class FirebasePumpNode(
    val isOn: Boolean = false,
    val relayActiveLowState: String = "HIGH",
    val mode: String = "AUTO",
    val emergencyStop: Boolean = false,
    val maxProtectionPercent: Float = 95f,
    val updatedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class FirebaseConnectionNode(
    val localConnected: Boolean = false,
    val cloudConnected: Boolean = false,
    val syncSource: String = "ESP32_DIRECT",
    val lastSeenMs: Long = 0L,
    val lastSyncedAtMs: Long = 0L
)
