package com.example.data.remote

import com.example.data.domain.DeviceAuthSigner
import com.example.data.model.Esp32CommandAck
import com.example.data.model.Esp32CommandPayload
import com.example.data.model.Esp32ConfigSyncPayload
import com.example.data.model.Esp32StatusPayload
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.UUID
import java.util.concurrent.TimeUnit

sealed class WsEvent {
    data object Open : WsEvent()
    data class Telemetry(val payload: Esp32StatusPayload) : WsEvent()
    data class CommandAck(val ack: Esp32CommandAck) : WsEvent()
    data class Failure(val errorMessage: String) : WsEvent()
    data object Closed : WsEvent()
}

/**
 * Handles authenticated HTTP REST API polling/commands and WebSocket real-time streaming
 * (both telemetry frames and command confirmation ACKs) with the local ESP32 over Wi-Fi.
 */
class Esp32Client {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val telemetryAdapter = moshi.adapter(Esp32StatusPayload::class.java)
    private val commandAdapter = moshi.adapter(Esp32CommandPayload::class.java)
    private val ackAdapter = moshi.adapter(Esp32CommandAck::class.java)

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3500, TimeUnit.MILLISECONDS)
        .readTimeout(4500, TimeUnit.MILLISECONDS)
        .writeTimeout(3500, TimeUnit.MILLISECONDS)
        .pingInterval(10, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var cachedBaseUrl: String? = null

    @Volatile
    private var cachedService: Esp32ApiService? = null

    @Volatile
    private var activeWebSocket: WebSocket? = null

    private fun serviceFor(baseUrl: String): Esp32ApiService {
        val existing = cachedService
        if (existing != null && cachedBaseUrl == baseUrl) {
            return existing
        }
        val normalized = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
        val created = Retrofit.Builder()
            .baseUrl(normalized)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(Esp32ApiService::class.java)
        cachedBaseUrl = baseUrl
        cachedService = created
        return created
    }

    private fun authHeaders(
        deviceId: String,
        secret: String,
        method: String,
        path: String,
        nonce: String = UUID.randomUUID().toString().take(12)
    ): Array<String> {
        val ts = System.currentTimeMillis()
        val sig = DeviceAuthSigner.signHttpRequest(
            deviceId = deviceId,
            secret = secret,
            timestampMs = ts,
            nonce = nonce,
            method = method,
            path = path
        )
        return arrayOf(deviceId, ts.toString(), nonce, sig)
    }

    suspend fun fetchStatus(
        baseUrl: String,
        deviceId: String = "ESP32-SHIP-01",
        deviceAuthSecret: String = ""
    ): Result<Esp32StatusPayload> = runCatching {
        val (id, ts, nonce, sig) = authHeaders(deviceId, deviceAuthSecret, "GET", "/api/status")
        val resp = serviceFor(baseUrl).getStatus(id, ts, nonce, sig)
        if (!resp.isSuccessful) {
            val rawErr = resp.errorBody()?.string().orEmpty()
            val msg = runCatching { JSONObject(rawErr).optString("message") }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: "HTTP ${resp.code()}"
            error(if (resp.code() == 401) "Autentikasi ESP32 ditolak (401): $msg" else msg)
        }
        resp.body() ?: error("Payload status ESP32 kosong")
    }

    suspend fun sendCommandHttp(
        baseUrl: String,
        payload: Esp32CommandPayload,
        deviceAuthSecret: String = ""
    ): Result<Esp32CommandAck> = runCatching {
        val signedPayload = DeviceAuthSigner.signCommandPayload(payload, deviceAuthSecret)
        val (id, ts, nonce, sig) = authHeaders(
            deviceId = signedPayload.deviceId,
            secret = deviceAuthSecret,
            method = "POST",
            path = "/api/command",
            nonce = signedPayload.commandId
        )
        val resp = serviceFor(baseUrl).sendCommand(id, ts, nonce, sig, signedPayload)
        if (resp.isSuccessful) {
            val ack = resp.body() ?: error("ACK ESP32 kosong")
            if (!ack.success) {
                error(ack.message ?: "ESP32 menolak perintah (${ack.status ?: signedPayload.commandId})")
            }
            ack
        } else {
            val errRaw = resp.errorBody()?.string().orEmpty()
            val parsedAck = runCatching { ackAdapter.fromJson(errRaw) }.getOrNull()
            if (parsedAck != null) {
                parsedAck
            } else {
                error("HTTP ${resp.code()}: ${errRaw.take(120)}")
            }
        }
    }

    fun sendCommandOverWebSocket(
        payload: Esp32CommandPayload,
        deviceAuthSecret: String = ""
    ): Boolean {
        val ws = activeWebSocket ?: return false
        val signed = DeviceAuthSigner.signCommandPayload(payload, deviceAuthSecret)
        val json = commandAdapter.toJson(signed)
        return ws.send(json)
    }

    suspend fun syncConfig(
        baseUrl: String,
        payload: Esp32ConfigSyncPayload,
        deviceAuthSecret: String = ""
    ): Result<Esp32CommandAck> = runCatching {
        val (id, ts, nonce, sig) = authHeaders(payload.deviceId, deviceAuthSecret, "POST", "/api/config")
        val resp = serviceFor(baseUrl).syncConfig(id, ts, nonce, sig, payload)
        if (!resp.isSuccessful) {
            error("HTTP ${resp.code()} saat sinkronisasi konfigurasi")
        }
        val ack = resp.body() ?: error("Respons sinkronisasi kosong")
        if (!ack.success) {
            error(ack.message ?: "ESP32 gagal menyimpan konfigurasi")
        }
        ack
    }

    fun observeWebSocket(
        wsUrl: String,
        deviceId: String = "ESP32-SHIP-01",
        deviceAuthSecret: String = ""
    ): Flow<WsEvent> = callbackFlow {
        val request = try {
            val (id, ts, nonce, sig) = authHeaders(deviceId, deviceAuthSecret, "GET", "/ws")
            Request.Builder()
                .url(wsUrl)
                .header("X-Device-Id", id)
                .header("X-Timestamp", ts)
                .header("X-Nonce", nonce)
                .header("X-Signature", sig)
                .build()
        } catch (e: Exception) {
            trySend(WsEvent.Failure("URL WebSocket tidak valid: ${e.message}"))
            close()
            awaitClose { }
            return@callbackFlow
        }

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                activeWebSocket = webSocket
                trySend(WsEvent.Open)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val root = JSONObject(text)
                    val eventType = root.optString("event", "")
                    if (eventType.equals("ack", ignoreCase = true) ||
                        (root.has("commandId") && root.has("success"))
                    ) {
                        val ack = ackAdapter.fromJson(text)
                        if (ack != null) {
                            trySend(WsEvent.CommandAck(ack))
                            return
                        }
                    }
                    val payload = telemetryAdapter.fromJson(text)
                    if (payload != null) {
                        trySend(WsEvent.Telemetry(payload))
                    }
                } catch (e: Exception) {
                    trySend(WsEvent.Failure("Payload JSON WebSocket tidak valid: ${e.message}"))
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (activeWebSocket === webSocket) activeWebSocket = null
                trySend(WsEvent.Failure(t.localizedMessage ?: "WebSocket ESP32 terputus"))
                close()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (activeWebSocket === webSocket) activeWebSocket = null
                trySend(WsEvent.Closed)
                close()
            }
        }
        val socket = okHttpClient.newWebSocket(request, listener)
        awaitClose {
            if (activeWebSocket === socket) activeWebSocket = null
            socket.close(1000, "Client closed")
        }
    }
}
