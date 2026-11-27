package com.example.data.remote

import com.example.data.model.Esp32CommandAck
import com.example.data.model.Esp32CommandPayload
import com.example.data.model.Esp32ConfigSyncPayload
import com.example.data.model.Esp32StatusPayload
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST

/**
 * Retrofit contract for authenticated local Wi-Fi HTTP REST communication with ESP32.
 */
interface Esp32ApiService {
    @GET("api/status")
    suspend fun getStatus(
        @Header("X-Device-Id") deviceId: String,
        @Header("X-Timestamp") timestampMs: String,
        @Header("X-Nonce") nonce: String,
        @Header("X-Signature") signature: String
    ): Response<Esp32StatusPayload>

    @POST("api/command")
    suspend fun sendCommand(
        @Header("X-Device-Id") deviceId: String,
        @Header("X-Timestamp") timestampMs: String,
        @Header("X-Nonce") nonce: String,
        @Header("X-Signature") signature: String,
        @Body payload: Esp32CommandPayload
    ): Response<Esp32CommandAck>

    @POST("api/config")
    suspend fun syncConfig(
        @Header("X-Device-Id") deviceId: String,
        @Header("X-Timestamp") timestampMs: String,
        @Header("X-Nonce") nonce: String,
        @Header("X-Signature") signature: String,
        @Body payload: Esp32ConfigSyncPayload
    ): Response<Esp32CommandAck>
}
