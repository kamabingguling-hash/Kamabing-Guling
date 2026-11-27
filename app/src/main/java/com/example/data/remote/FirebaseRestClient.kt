package com.example.data.remote

import com.example.data.domain.DeviceAuthSigner
import com.example.data.model.AuthUser
import com.example.data.model.Esp32CommandAck
import com.example.data.model.Esp32CommandPayload
import com.example.data.model.Esp32ConfigSyncPayload
import com.example.data.model.Esp32StatusPayload
import com.example.data.model.FirebaseConnectionNode
import com.example.data.model.FirebaseDeviceNode
import com.example.data.model.FirebasePumpNode
import com.example.data.model.FirebaseRtdbSnapshot
import com.example.data.model.FirebaseTankNode
import com.example.data.model.ShipTankState
import com.example.data.preferences.FirebaseSettings
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Firebase REST integration supporting:
 * - Firebase Authentication (`signInWithPassword`, `signUp`)
 * - Firebase Realtime Database (`device/`, `tank/`, `pump/`, `connection/`, `config/`, `commands/`)
 * - Local <-> Cloud telemetry mirroring & command confirmation polling
 * - Cloud Firestore archiving (`history/`, `alerts/`)
 *
 * No credentials or API keys are hardcoded; when unconfigured, methods fail gracefully and the app
 * indicates "Firebase Belum Terhubung".
 */
class FirebaseRestClient(
    private val identityToolkitBaseUrl: String = "https://identitytoolkit.googleapis.com",
    private val firestoreBaseUrl: String = "https://firestore.googleapis.com"
) {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val rtdbSnapshotAdapter = moshi.adapter(FirebaseRtdbSnapshot::class.java)
    private val commandAdapter = moshi.adapter(Esp32CommandPayload::class.java)
    private val configAdapter = moshi.adapter(Esp32ConfigSyncPayload::class.java)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5000, TimeUnit.MILLISECONDS)
        .readTimeout(6000, TimeUnit.MILLISECONDS)
        .writeTimeout(5000, TimeUnit.MILLISECONDS)
        .build()

    @Volatile
    private var idToken: String? = null

    fun setAuthToken(token: String?) {
        idToken = token
    }

    suspend fun signInWithEmailPassword(
        webApiKey: String,
        email: String,
        password: String
    ): Result<AuthUser> = withContext(Dispatchers.IO) {
        runCatching {
            require(webApiKey.isNotBlank()) { "Firebase Web API Key belum dikonfigurasi" }
            val url = "${identityToolkitBaseUrl.removeSuffix("/")}/v1/accounts:signInWithPassword?key=${webApiKey.trim()}"
            val bodyJson = JSONObject().apply {
                put("email", email.trim())
                put("password", password)
                put("returnSecureToken", true)
            }.toString()

            val request = Request.Builder()
                .url(url)
                .post(bodyJson.toRequestBody(jsonMediaType))
                .build()

            client.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val msg = runCatching {
                        JSONObject(raw).optJSONObject("error")?.optString("message")
                    }.getOrNull() ?: "HTTP ${resp.code}"
                    error("Firebase Auth gagal: $msg")
                }
                val json = JSONObject(raw)
                val token = json.optString("idToken")
                idToken = token.ifBlank { null }
                AuthUser(
                    uid = json.getString("localId"),
                    name = json.optString("displayName").ifBlank { email.substringBefore("@") },
                    email = json.optString("email", email),
                    role = "Operator Kapal",
                    authProvider = "Firebase Auth"
                )
            }
        }
    }

    suspend fun registerWithEmailPassword(
        webApiKey: String,
        name: String,
        email: String,
        password: String
    ): Result<AuthUser> = withContext(Dispatchers.IO) {
        runCatching {
            require(webApiKey.isNotBlank()) { "Firebase Web API Key belum dikonfigurasi" }
            val url = "${identityToolkitBaseUrl.removeSuffix("/")}/v1/accounts:signUp?key=${webApiKey.trim()}"
            val bodyJson = JSONObject().apply {
                put("email", email.trim())
                put("password", password)
                put("displayName", name.trim())
                put("returnSecureToken", true)
            }.toString()

            val request = Request.Builder()
                .url(url)
                .post(bodyJson.toRequestBody(jsonMediaType))
                .build()

            client.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val msg = runCatching {
                        JSONObject(raw).optJSONObject("error")?.optString("message")
                    }.getOrNull() ?: "HTTP ${resp.code}"
                    error("Registrasi Firebase gagal: $msg")
                }
                val json = JSONObject(raw)
                val token = json.optString("idToken")
                idToken = token.ifBlank { null }
                AuthUser(
                    uid = json.getString("localId"),
                    name = name.trim(),
                    email = json.optString("email", email),
                    role = "Operator Kapal",
                    authProvider = "Firebase Auth"
                )
            }
        }
    }

    suspend fun fetchRtdbTelemetry(firebase: FirebaseSettings): Result<Esp32StatusPayload> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(firebase.isRtdbConfigured) { "Firebase Realtime Database belum dikonfigurasi" }
                val base = firebase.rtdbUrl.trim().removeSuffix("/")
                val authQuery = idToken?.let { "?auth=$it" }.orEmpty()
                val request = Request.Builder()
                    .url("$base/.json$authQuery")
                    .get()
                    .build()

                client.newCall(request).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        error("Firebase RTDB HTTP ${resp.code}: ${raw.take(120)}")
                    }
                    if (raw == "null" || raw.isBlank()) {
                        error("Node data RTDB masih kosong")
                    }
                    val snap = rtdbSnapshotAdapter.fromJson(raw)
                        ?: error("Format RTDB tidak sesuai skema device/tank/pump")
                    val tank = snap.tank ?: error("Node tank/ belum tersedia di RTDB")
                    val pump = snap.pump
                    val dev = snap.device
                    Esp32StatusPayload(
                        event = "telemetry",
                        deviceId = dev?.deviceId ?: "ESP32-CLOUD",
                        firmwareVersion = dev?.firmwareVersion ?: "v2.2.0-esp32",
                        uptimeSec = dev?.uptimeSec ?: 0L,
                        rssi = dev?.rssi ?: -70,
                        rawHx711 = tank.rawHx711,
                        pressureKpa = tank.pressureKpa,
                        levelPercent = tank.levelPercent,
                        waterStatus = tank.waterStatus,
                        pumpOn = pump?.isOn ?: false,
                        relayPinLow = pump?.isOn,
                        mode = pump?.mode ?: "AUTO",
                        sensorFault = tank.sensorFault,
                        emergencyStop = pump?.emergencyStop ?: false,
                        authVerified = dev?.authEnabled,
                        timestampMs = tank.updatedAtMs
                    )
                }
            }
        }

    /**
     * Mirrors a fresh local ESP32 snapshot to Firebase RTDB so remote crew members
     * can view synced tank & pump state even when ESP32 only has local Wi-Fi.
     */
    suspend fun syncLocalSnapshotToRtdb(
        firebase: FirebaseSettings,
        state: ShipTankState,
        localIp: String,
        authEnabled: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(firebase.isRtdbConfigured) { "Firebase RTDB belum dikonfigurasi" }
            val base = firebase.rtdbUrl.trim().removeSuffix("/")
            val authQuery = idToken?.let { "?auth=$it" }.orEmpty()

            val patchBody = rtdbSnapshotAdapter.toJson(
                FirebaseRtdbSnapshot(
                    device = FirebaseDeviceNode(
                        deviceId = state.deviceId,
                        firmwareVersion = state.firmwareVersion,
                        ipAddress = localIp,
                        uptimeSec = state.uptimeSec,
                        rssi = state.rssiDbm,
                        authEnabled = authEnabled,
                        updatedAtMs = nowMs
                    ),
                    tank = FirebaseTankNode(
                        levelPercent = state.levelPercent,
                        pressureKpa = state.pressureKpa,
                        rawHx711 = state.rawHx711,
                        waterStatus = state.waterStatus.name,
                        sensorFault = state.sensorFault,
                        updatedAtMs = state.lastUpdatedMs.takeIf { it > 0L } ?: nowMs
                    ),
                    pump = FirebasePumpNode(
                        isOn = state.pumpOn,
                        relayActiveLowState = if (state.indicators.relayPinLow) "LOW" else "HIGH",
                        mode = state.operatingMode.name,
                        emergencyStop = state.emergencyStop,
                        maxProtectionPercent = state.thresholds.maxProtectionPercent,
                        updatedAtMs = nowMs
                    ),
                    connection = FirebaseConnectionNode(
                        localConnected = true,
                        cloudConnected = true,
                        syncSource = "ANDROID_LOCAL_MIRROR",
                        lastSeenMs = state.lastUpdatedMs.takeIf { it > 0L } ?: nowMs,
                        lastSyncedAtMs = nowMs
                    )
                )
            )

            val request = Request.Builder()
                .url("$base/.json$authQuery")
                .patch(patchBody.toRequestBody(jsonMediaType))
                .build()

            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("Gagal sinkronisasi lokal->cloud HTTP ${resp.code}")
                }
            }
        }
    }

    suspend fun sendCommandToRtdb(
        firebase: FirebaseSettings,
        payload: Esp32CommandPayload,
        deviceAuthSecret: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(firebase.isRtdbConfigured) { "Firebase RTDB belum dikonfigurasi" }
            val base = firebase.rtdbUrl.trim().removeSuffix("/")
            val authQuery = idToken?.let { "?auth=$it" }.orEmpty()
            val signed = DeviceAuthSigner.signCommandPayload(payload, deviceAuthSecret)
            val json = commandAdapter.toJson(signed)
            val request = Request.Builder()
                .url("$base/commands/${signed.commandId}.json$authQuery")
                .put(json.toRequestBody(jsonMediaType))
                .build()

            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("Gagal kirim perintah ke Firebase RTDB (HTTP ${resp.code})")
                }
            }
        }
    }

    suspend fun fetchCommandStatusFromRtdb(
        firebase: FirebaseSettings,
        commandId: String
    ): Result<Esp32CommandAck?> = withContext(Dispatchers.IO) {
        runCatching {
            require(firebase.isRtdbConfigured) { "Firebase RTDB belum dikonfigurasi" }
            val base = firebase.rtdbUrl.trim().removeSuffix("/")
            val authQuery = idToken?.let { "?auth=$it" }.orEmpty()
            val request = Request.Builder()
                .url("$base/commands/$commandId.json$authQuery")
                .get()
                .build()

            client.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful || raw == "null" || raw.isBlank()) {
                    return@runCatching null
                }
                val parsed = commandAdapter.fromJson(raw) ?: return@runCatching null
                Esp32CommandAck(
                    event = "ack",
                    success = parsed.status == "ACK_EXECUTED",
                    deviceId = parsed.deviceId,
                    commandId = parsed.commandId,
                    status = parsed.status,
                    message = parsed.ackMessage,
                    pumpOn = parsed.pumpOn,
                    relayPinLow = parsed.relayPinLow,
                    mode = parsed.mode,
                    issuedAtMs = parsed.issuedAtMs,
                    confirmedAtMs = parsed.confirmedAtMs
                )
            }
        }
    }

    suspend fun markCommandExpiredInRtdb(
        firebase: FirebaseSettings,
        commandId: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!firebase.isRtdbConfigured) return@runCatching
            val base = firebase.rtdbUrl.trim().removeSuffix("/")
            val authQuery = idToken?.let { "?auth=$it" }.orEmpty()
            val body = JSONObject()
                .put("status", "EXPIRED")
                .put("ackMessage", "Perintah kedaluwarsa sebelum dikonfirmasi ESP32")
                .toString()
            val req = Request.Builder()
                .url("$base/commands/$commandId.json$authQuery")
                .patch(body.toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().close()
        }
    }

    suspend fun syncConfigToRtdb(
        firebase: FirebaseSettings,
        payload: Esp32ConfigSyncPayload
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(firebase.isRtdbConfigured) { "Firebase RTDB belum dikonfigurasi" }
            val base = firebase.rtdbUrl.trim().removeSuffix("/")
            val authQuery = idToken?.let { "?auth=$it" }.orEmpty()
            val body = configAdapter.toJson(payload)
            val req = Request.Builder()
                .url("$base/config.json$authQuery")
                .put(body.toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Gagal sinkronisasi config RTDB HTTP ${resp.code}")
            }
        }
    }

    suspend fun archiveHistoryToFirestore(
        firebase: FirebaseSettings,
        collection: String,
        documentId: String,
        fields: Map<String, Any>
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(firebase.isFirestoreConfigured) { "Cloud Firestore belum dikonfigurasi" }
            val dbId = firebase.firestoreDatabaseId.ifBlank { "(default)" }
            val url = "${firestoreBaseUrl.removeSuffix("/")}/v1/projects/${firebase.projectId.trim()}" +
                "/databases/$dbId/documents/$collection/$documentId"

            val firestoreFields = JSONObject()
            fields.forEach { (k, v) ->
                val typed = JSONObject()
                when (v) {
                    is Boolean -> typed.put("booleanValue", v)
                    is Int -> typed.put("integerValue", v.toString())
                    is Long -> typed.put("integerValue", v.toString())
                    is Float -> typed.put("doubleValue", v.toDouble())
                    is Double -> typed.put("doubleValue", v)
                    else -> typed.put("stringValue", v.toString())
                }
                firestoreFields.put(k, typed)
            }
            val body = JSONObject().put("fields", firestoreFields).toString()
            val reqBuilder = Request.Builder()
                .url(url)
                .patch(body.toRequestBody(jsonMediaType))
            idToken?.let { reqBuilder.header("Authorization", "Bearer $it") }

            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("Firestore REST HTTP ${resp.code}")
                }
            }
        }
    }

    suspend fun testRtdbConnection(firebase: FirebaseSettings): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(firebase.isRtdbConfigured) { "URL Firebase RTDB belum diisi" }
                val base = firebase.rtdbUrl.trim().removeSuffix("/")
                val authQuery = idToken?.let { "?auth=$it" }.orEmpty()
                val req = Request.Builder()
                    .url("$base/connection.json$authQuery")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    "Terhubung ke RTDB (${firebase.rtdbUrl})"
                }
            }
        }
}
