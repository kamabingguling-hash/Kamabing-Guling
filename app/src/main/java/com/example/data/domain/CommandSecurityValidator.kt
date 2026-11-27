package com.example.data.domain

import com.example.data.model.CommandType
import com.example.data.model.OperatingMode
import com.example.data.model.PumpCommand
import com.example.data.model.ShipTankState
import com.example.data.model.WaterLevelStatus
import java.util.UUID

sealed class CommandValidationResult {
    data object Allowed : CommandValidationResult()
    data class Rejected(val reason: String, val isDuplicate: Boolean = false, val isExpired: Boolean = false) :
        CommandValidationResult()
}

/**
 * Enforces command-level safety interlocks, unique command IDs, expiration TTL,
 * and duplicate-execution protection before any command leaves the app or executes locally.
 */
class CommandSecurityValidator(
    private val commandTtlMs: Long = 15_000L,
    private val rapidActionDebounceMs: Long = 1_000L
) {
    private val processedCommandIds = LinkedHashSet<String>()
    private val processedIdempotencyKeys = LinkedHashSet<String>()
    private val recentActionTimestamps = HashMap<String, Long>()
    private val maxTrackedIds = 256

    fun createCommand(
        type: CommandType,
        targetValue: String,
        issuedByEmail: String,
        nowMs: Long = System.currentTimeMillis()
    ): PumpCommand {
        val commandId = "cmd-${UUID.randomUUID().toString().take(12)}"
        return PumpCommand(
            commandId = commandId,
            idempotencyKey = "${type.name}_${targetValue}_$nowMs",
            type = type,
            targetValue = targetValue,
            issuedByEmail = issuedByEmail,
            issuedAtMs = nowMs,
            expiresAtMs = nowMs + commandTtlMs
        )
    }

    @Synchronized
    fun validateForExecution(
        command: PumpCommand,
        tankState: ShipTankState,
        nowMs: Long = System.currentTimeMillis()
    ): CommandValidationResult {
        if (command.commandId.isBlank()) {
            return CommandValidationResult.Rejected("Command ID tidak valid")
        }
        if (processedCommandIds.contains(command.commandId) ||
            processedIdempotencyKeys.contains(command.idempotencyKey)
        ) {
            return CommandValidationResult.Rejected(
                reason = "Perintah duplikat diblokir (${command.commandId})",
                isDuplicate = true
            )
        }
        val actionKey = "${command.type.name}:${command.targetValue}"
        val lastActionMs = recentActionTimestamps[actionKey]
        if (lastActionMs != null && (nowMs - lastActionMs) in 0 until rapidActionDebounceMs) {
            return CommandValidationResult.Rejected(
                reason = "Perintah ganda dalam <${rapidActionDebounceMs}ms diblokir otomatis (${command.type.label})",
                isDuplicate = true
            )
        }
        if (nowMs > command.expiresAtMs) {
            return CommandValidationResult.Rejected(
                reason = "Perintah kedaluwarsa melewati batas waktu ${commandTtlMs / 1000} detik",
                isExpired = true
            )
        }

        // Safety interlock rules: manual commands must NEVER bypass max level, sensor fault, or emergency stop.
        if (command.type == CommandType.PUMP_ON) {
            if (tankState.emergencyStop) {
                return CommandValidationResult.Rejected(
                    "Proteksi Darurat aktif: reset EMERGENCY STOP terlebih dahulu sebelum menyalakan pompa."
                )
            }
            if (tankState.sensorFault) {
                return CommandValidationResult.Rejected(
                    "Sensor MPS20N0040D/HX711 mengalami kegagalan kritis. Pompa dikunci OFF demi keamanan."
                )
            }
            if (tankState.levelPercent >= tankState.thresholds.maxProtectionPercent ||
                tankState.waterStatus == WaterLevelStatus.FULL
            ) {
                return CommandValidationResult.Rejected(
                    "Proteksi Level Maksimum (${tankState.thresholds.maxProtectionPercent.toInt()}%): tangki sudah penuh, PUMP ON ditolak."
                )
            }
            if (tankState.operatingMode == OperatingMode.AUTO) {
                return CommandValidationResult.Rejected(
                    "Mode AUTO aktif. Pindahkan ke MANUAL MODE terlebih dahulu untuk mengontrol pompa secara manual."
                )
            }
        }

        return CommandValidationResult.Allowed
    }

    @Synchronized
    fun markProcessed(
        commandId: String,
        idempotencyKey: String? = null,
        actionKey: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (processedCommandIds.size >= maxTrackedIds) {
            processedCommandIds.firstOrNull()?.let { processedCommandIds.remove(it) }
        }
        processedCommandIds.add(commandId)
        if (!idempotencyKey.isNullOrBlank()) {
            if (processedIdempotencyKeys.size >= maxTrackedIds) {
                processedIdempotencyKeys.firstOrNull()?.let { processedIdempotencyKeys.remove(it) }
            }
            processedIdempotencyKeys.add(idempotencyKey)
        }
        if (!actionKey.isNullOrBlank()) {
            recentActionTimestamps[actionKey] = nowMs
        }
    }
}
