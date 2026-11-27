package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.AuthUser
import com.example.data.model.DataSourceMode
import com.example.data.model.TankCalibration
import com.example.data.model.TankThresholds
import com.example.data.model.ThemePreference
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.shipWaterDataStore: DataStore<Preferences> by preferencesDataStore(name = "ship_water_monitoring_prefs")

data class FirebaseSettings(
    val rtdbUrl: String = "",
    val projectId: String = "",
    val webApiKey: String = "",
    val firestoreDatabaseId: String = "(default)"
) {
    val isRtdbConfigured: Boolean
        get() {
            val trimmed = rtdbUrl.trim()
            return (trimmed.startsWith("https://") && trimmed.contains("firebase")) ||
                trimmed.startsWith("http://127.0.0.1:") ||
                trimmed.startsWith("http://localhost:")
        }

    val isFirestoreConfigured: Boolean
        get() = projectId.trim().isNotBlank()

    val isAuthConfigured: Boolean
        get() = webApiKey.trim().isNotBlank()

    val isAnyConfigured: Boolean
        get() = isRtdbConfigured || isFirestoreConfigured || isAuthConfigured
}

data class AppSettings(
    val vesselName: String = "KM Nusantara Bahari",
    val tankName: String = "Tangki Air Tawar Utama",
    val tankCapacityLiters: Float = 5000f,
    val esp32Host: String = "192.168.4.1",
    val esp32Port: Int = 80,
    val esp32WsPort: Int = 81,
    val wsPath: String = "/ws",
    val targetDeviceId: String = "ESP32-SHIP-01",
    val deviceAuthSecret: String = "",
    val useWebSocketLocal: Boolean = true,
    val autoSwitchConnection: Boolean = true,
    val pollingIntervalMs: Long = 2000L,
    val staleThresholdSec: Long = 12L,
    val dataSourceMode: DataSourceMode = DataSourceMode.DEMO,
    val thresholds: TankThresholds = TankThresholds(),
    val calibration: TankCalibration = TankCalibration(),
    val firebase: FirebaseSettings = FirebaseSettings(),
    val notificationsEnabled: Boolean = true,
    val soundEnabled: Boolean = true,
    val themePreference: ThemePreference = ThemePreference.LIGHT
) {
    val sanitizedHost: String
        get() = sanitizeHost(esp32Host)

    val baseHttpUrl: String
        get() = "http://$sanitizedHost:${esp32Port.coerceIn(1, 65535)}/"

    val webSocketUrl: String
        get() {
            val cleanPath = if (wsPath.startsWith("/")) wsPath else "/$wsPath"
            return "ws://$sanitizedHost:${esp32WsPort.coerceIn(1, 65535)}$cleanPath"
        }

    val isDeviceAuthConfigured: Boolean
        get() = deviceAuthSecret.trim().isNotBlank()

    companion object {
        fun sanitizeHost(rawHost: String): String {
            return rawHost.trim()
                .removePrefix("http://")
                .removePrefix("https://")
                .removePrefix("ws://")
                .removePrefix("wss://")
                .substringBefore("/")
                .trim()
                .ifBlank { "192.168.4.1" }
        }
    }
}

class SettingsDataStore(
    private val context: Context,
    private val customDataStore: DataStore<Preferences>? = null
) {

    private val dataStore: DataStore<Preferences>
        get() = customDataStore ?: context.shipWaterDataStore

    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val calibrationAdapter = moshi.adapter(TankCalibration::class.java)

    private object Keys {
        val VESSEL_NAME = stringPreferencesKey("vessel_name")
        val TANK_NAME = stringPreferencesKey("tank_name")
        val TANK_CAPACITY = floatPreferencesKey("tank_capacity_liters")
        val ESP32_HOST = stringPreferencesKey("esp32_host")
        val ESP32_PORT = intPreferencesKey("esp32_port")
        val ESP32_WS_PORT = intPreferencesKey("esp32_ws_port")
        val WS_PATH = stringPreferencesKey("ws_path")
        val TARGET_DEVICE_ID = stringPreferencesKey("target_device_id")
        val DEVICE_AUTH_SECRET = stringPreferencesKey("device_auth_secret")
        val USE_WS_LOCAL = booleanPreferencesKey("use_ws_local")
        val AUTO_SWITCH_CONN = booleanPreferencesKey("auto_switch_connection")
        val POLLING_MS = longPreferencesKey("polling_interval_ms")
        val STALE_SEC = longPreferencesKey("stale_threshold_sec")
        val DATA_SOURCE_MODE = stringPreferencesKey("data_source_mode")

        val THRESH_EMPTY = floatPreferencesKey("thresh_empty")
        val THRESH_LOW = floatPreferencesKey("thresh_low")
        val THRESH_HALF = floatPreferencesKey("thresh_half")
        val THRESH_HIGH = floatPreferencesKey("thresh_high")
        val THRESH_MAX = floatPreferencesKey("thresh_max_protection")

        val CALIBRATION_JSON = stringPreferencesKey("calibration_json")

        val FB_RTDB_URL = stringPreferencesKey("fb_rtdb_url")
        val FB_PROJECT_ID = stringPreferencesKey("fb_project_id")
        val FB_WEB_API_KEY = stringPreferencesKey("fb_web_api_key")
        val FB_FIRESTORE_DB = stringPreferencesKey("fb_firestore_db")

        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val SOUND_ENABLED = booleanPreferencesKey("sound_enabled")
        val THEME_PREF = stringPreferencesKey("theme_pref")

        val SESSION_UID = stringPreferencesKey("session_uid")
        val SESSION_NAME = stringPreferencesKey("session_name")
        val SESSION_EMAIL = stringPreferencesKey("session_email")
        val SESSION_ROLE = stringPreferencesKey("session_role")
        val SESSION_PROVIDER = stringPreferencesKey("session_provider")
    }

    val settingsFlow: Flow<AppSettings> = dataStore.data.map { prefs ->
        val calibration = prefs[Keys.CALIBRATION_JSON]?.let { raw ->
            runCatching { calibrationAdapter.fromJson(raw) }.getOrNull()
        } ?: TankCalibration()

        AppSettings(
            vesselName = prefs[Keys.VESSEL_NAME] ?: "KM Nusantara Bahari",
            tankName = prefs[Keys.TANK_NAME] ?: "Tangki Air Tawar Utama",
            tankCapacityLiters = prefs[Keys.TANK_CAPACITY] ?: 5000f,
            esp32Host = prefs[Keys.ESP32_HOST] ?: "192.168.4.1",
            esp32Port = prefs[Keys.ESP32_PORT] ?: 80,
            esp32WsPort = prefs[Keys.ESP32_WS_PORT] ?: 81,
            wsPath = prefs[Keys.WS_PATH] ?: "/ws",
            targetDeviceId = prefs[Keys.TARGET_DEVICE_ID] ?: "ESP32-SHIP-01",
            deviceAuthSecret = prefs[Keys.DEVICE_AUTH_SECRET] ?: "",
            useWebSocketLocal = prefs[Keys.USE_WS_LOCAL] ?: true,
            autoSwitchConnection = prefs[Keys.AUTO_SWITCH_CONN] ?: true,
            pollingIntervalMs = prefs[Keys.POLLING_MS] ?: 2000L,
            staleThresholdSec = prefs[Keys.STALE_SEC] ?: 12L,
            dataSourceMode = prefs[Keys.DATA_SOURCE_MODE]?.let { name ->
                DataSourceMode.entries.firstOrNull { it.name == name }
            } ?: DataSourceMode.DEMO,
            thresholds = TankThresholds(
                emptyPercent = prefs[Keys.THRESH_EMPTY] ?: 5f,
                lowPercent = prefs[Keys.THRESH_LOW] ?: 25f,
                halfPercent = prefs[Keys.THRESH_HALF] ?: 55f,
                highPercent = prefs[Keys.THRESH_HIGH] ?: 85f,
                maxProtectionPercent = prefs[Keys.THRESH_MAX] ?: 95f
            ),
            calibration = calibration,
            firebase = FirebaseSettings(
                rtdbUrl = prefs[Keys.FB_RTDB_URL] ?: "",
                projectId = prefs[Keys.FB_PROJECT_ID] ?: "",
                webApiKey = prefs[Keys.FB_WEB_API_KEY] ?: "",
                firestoreDatabaseId = prefs[Keys.FB_FIRESTORE_DB] ?: "(default)"
            ),
            notificationsEnabled = prefs[Keys.NOTIFICATIONS_ENABLED] ?: true,
            soundEnabled = prefs[Keys.SOUND_ENABLED] ?: true,
            themePreference = prefs[Keys.THEME_PREF]?.let { name ->
                ThemePreference.entries.firstOrNull { it.name == name }
            } ?: ThemePreference.LIGHT
        )
    }

    val sessionFlow: Flow<AuthUser?> = dataStore.data.map { prefs ->
        val uid = prefs[Keys.SESSION_UID]
        val email = prefs[Keys.SESSION_EMAIL]
        if (uid.isNullOrBlank() || email.isNullOrBlank()) {
            null
        } else {
            AuthUser(
                uid = uid,
                name = prefs[Keys.SESSION_NAME] ?: "Operator Kapal",
                email = email,
                role = prefs[Keys.SESSION_ROLE] ?: "Chief Engineer",
                authProvider = prefs[Keys.SESSION_PROVIDER] ?: "Autentikasi Lokal"
            )
        }
    }

    suspend fun saveSession(user: AuthUser?) {
        dataStore.edit { prefs ->
            if (user == null) {
                prefs.remove(Keys.SESSION_UID)
                prefs.remove(Keys.SESSION_NAME)
                prefs.remove(Keys.SESSION_EMAIL)
                prefs.remove(Keys.SESSION_ROLE)
                prefs.remove(Keys.SESSION_PROVIDER)
            } else {
                prefs[Keys.SESSION_UID] = user.uid
                prefs[Keys.SESSION_NAME] = user.name
                prefs[Keys.SESSION_EMAIL] = user.email
                prefs[Keys.SESSION_ROLE] = user.role
                prefs[Keys.SESSION_PROVIDER] = user.authProvider
            }
        }
    }

    suspend fun updateLocalConnection(
        vesselName: String,
        tankName: String,
        capacityLiters: Float,
        host: String,
        port: Int,
        wsPort: Int,
        wsPath: String,
        targetDeviceId: String,
        deviceAuthSecret: String,
        useWebSocketLocal: Boolean,
        autoSwitchConnection: Boolean,
        pollingIntervalMs: Long,
        staleThresholdSec: Long
    ) {
        dataStore.edit { prefs ->
            prefs[Keys.VESSEL_NAME] = vesselName.trim().ifBlank { "KM Nusantara Bahari" }
            prefs[Keys.TANK_NAME] = tankName.trim().ifBlank { "Tangki Air Tawar Utama" }
            prefs[Keys.TANK_CAPACITY] = capacityLiters.coerceIn(100f, 100000f)
            prefs[Keys.ESP32_HOST] = AppSettings.sanitizeHost(host)
            prefs[Keys.ESP32_PORT] = port.coerceIn(1, 65535)
            prefs[Keys.ESP32_WS_PORT] = wsPort.coerceIn(1, 65535)
            val cleanPath = wsPath.trim().let { if (it.startsWith("/")) it else "/$it" }
            prefs[Keys.WS_PATH] = cleanPath.ifBlank { "/ws" }
            prefs[Keys.TARGET_DEVICE_ID] = targetDeviceId.trim().ifBlank { "ESP32-SHIP-01" }
            prefs[Keys.DEVICE_AUTH_SECRET] = deviceAuthSecret.trim()
            prefs[Keys.USE_WS_LOCAL] = useWebSocketLocal
            prefs[Keys.AUTO_SWITCH_CONN] = autoSwitchConnection
            prefs[Keys.POLLING_MS] = pollingIntervalMs.coerceIn(500L, 30000L)
            prefs[Keys.STALE_SEC] = staleThresholdSec.coerceIn(5L, 120L)
        }
    }

    suspend fun updateFirebaseSettings(firebase: FirebaseSettings) {
        dataStore.edit { prefs ->
            prefs[Keys.FB_RTDB_URL] = firebase.rtdbUrl.trim().removeSuffix("/")
            prefs[Keys.FB_PROJECT_ID] = firebase.projectId.trim()
            prefs[Keys.FB_WEB_API_KEY] = firebase.webApiKey.trim()
            prefs[Keys.FB_FIRESTORE_DB] = firebase.firestoreDatabaseId.trim().ifBlank { "(default)" }
        }
    }

    suspend fun updateThresholds(thresholds: TankThresholds) {
        val empty = thresholds.emptyPercent.coerceIn(1f, 15f)
        val low = thresholds.lowPercent.coerceIn(empty + 2f, 45f)
        val half = thresholds.halfPercent.coerceIn(low + 5f, 75f)
        val high = thresholds.highPercent.coerceIn(half + 5f, 92f)
        val maxProt = thresholds.maxProtectionPercent.coerceIn(high + 2f, 99f)
        dataStore.edit { prefs ->
            prefs[Keys.THRESH_EMPTY] = empty
            prefs[Keys.THRESH_LOW] = low
            prefs[Keys.THRESH_HALF] = half
            prefs[Keys.THRESH_HIGH] = high
            prefs[Keys.THRESH_MAX] = maxProt
        }
    }

    suspend fun updateCalibration(calibration: TankCalibration) {
        dataStore.edit { prefs ->
            prefs[Keys.CALIBRATION_JSON] = calibrationAdapter.toJson(calibration)
        }
    }

    suspend fun setDataSourceMode(mode: DataSourceMode) {
        dataStore.edit { prefs ->
            prefs[Keys.DATA_SOURCE_MODE] = mode.name
        }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.NOTIFICATIONS_ENABLED] = enabled
        }
    }

    suspend fun setSoundEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.SOUND_ENABLED] = enabled
        }
    }

    suspend fun setThemePreference(theme: ThemePreference) {
        dataStore.edit { prefs ->
            prefs[Keys.THEME_PREF] = theme.name
        }
    }
}
