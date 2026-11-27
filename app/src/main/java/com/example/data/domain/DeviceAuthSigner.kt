package com.example.data.domain

import com.example.data.model.Esp32CommandPayload
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Cryptographic device authentication helper shared between Android and ESP32 firmware.
 *
 * Signature canonical string:
 *   "${deviceId}|${timestampMs}|${nonce}|${canonicalAction}"
 * Algorithm:
 *   HMAC-SHA256 encoded as 64-character lowercase hexadecimal.
 *
 * Secrets are never hardcoded in source code; the operator configures or generates a
 * pairing key in Settings and flashes/enters the matching key on the ESP32.
 */
object DeviceAuthSigner {

    private const val HMAC_ALGORITHM = "HmacSHA256"

    fun computeHmacSha256Hex(secret: String, message: String): String {
        if (secret.isBlank()) return ""
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        val keySpec = SecretKeySpec(secret.toByteArray(Charsets.UTF_8), HMAC_ALGORITHM)
        mac.init(keySpec)
        val rawBytes = mac.doFinal(message.toByteArray(Charsets.UTF_8))
        return rawBytes.joinToString("") { "%02x".format(it) }
    }

    fun buildCanonicalString(
        deviceId: String,
        timestampMs: Long,
        nonce: String,
        canonicalAction: String
    ): String {
        return "${deviceId.trim()}|$timestampMs|${nonce.trim()}|${canonicalAction.trim()}"
    }

    fun signHttpRequest(
        deviceId: String,
        secret: String,
        timestampMs: Long,
        nonce: String,
        method: String,
        path: String
    ): String {
        val canonical = buildCanonicalString(
            deviceId = deviceId,
            timestampMs = timestampMs,
            nonce = nonce,
            canonicalAction = "${method.uppercase()}:$path"
        )
        return computeHmacSha256Hex(secret, canonical)
    }

    fun verifyHttpRequest(
        deviceId: String,
        secret: String,
        timestampMs: Long,
        nonce: String,
        method: String,
        path: String,
        signatureHex: String
    ): Boolean {
        if (secret.isBlank()) return true
        if (signatureHex.isBlank() || nonce.isBlank() || timestampMs <= 0L) return false
        val expected = signHttpRequest(deviceId, secret, timestampMs, nonce, method, path)
        return constantTimeEquals(signatureHex, expected)
    }

    fun signCommandPayload(
        payload: Esp32CommandPayload,
        secret: String
    ): Esp32CommandPayload {
        if (secret.isBlank()) return payload
        val canonical = buildCanonicalString(
            deviceId = payload.deviceId,
            timestampMs = payload.issuedAtMs,
            nonce = payload.commandId,
            canonicalAction = "${payload.type}:${payload.pumpOn ?: "-"}:${payload.mode ?: "-"}"
        )
        val sig = computeHmacSha256Hex(secret, canonical)
        return payload.copy(
            authTimestampMs = payload.issuedAtMs,
            authNonce = payload.commandId,
            authSignature = sig
        )
    }

    fun verifyCommandSignature(
        payload: Esp32CommandPayload,
        secret: String
    ): Boolean {
        if (secret.isBlank()) return true
        val provided = payload.authSignature ?: return false
        val expected = signCommandPayload(payload.copy(authSignature = null), secret).authSignature ?: return false
        return constantTimeEquals(provided, expected)
    }

    fun generateRandomDeviceSecret(lengthChars: Int = 32): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        val rng = SecureRandom()
        return buildString(lengthChars) {
            repeat(lengthChars) {
                append(alphabet[rng.nextInt(alphabet.length)])
            }
        }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }
}
