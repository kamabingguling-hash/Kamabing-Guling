package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "operators")
data class OperatorEntity(
    @PrimaryKey val uid: String,
    val name: String,
    val email: String,
    val passwordHash: String,
    val salt: String,
    val role: String = "Chief Engineer",
    val createdAtMs: Long
)

@Entity(tableName = "telemetry_logs")
data class TelemetryLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tankId: String,
    val levelPercent: Float,
    val pressureKpa: Float,
    val rawHx711: Long,
    val waterStatus: String,
    val pumpOn: Boolean,
    val operatingMode: String,
    val isDemo: Boolean,
    val timestampMs: Long
)

@Entity(tableName = "pump_filling_sessions")
data class PumpFillingSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startTimeMs: Long,
    val endTimeMs: Long?,
    val durationSec: Long,
    val startLevelPercent: Float,
    val endLevelPercent: Float,
    val triggerMode: String,
    val isDemo: Boolean
)

@Entity(tableName = "command_logs")
data class CommandLogEntity(
    @PrimaryKey val commandId: String,
    val commandType: String,
    val targetValue: String,
    val status: String,
    val note: String,
    val issuedByEmail: String,
    val issuedAtMs: Long,
    val expiresAtMs: Long,
    val confirmedAtMs: Long? = null,
    val confirmationSource: String = "",
    val isDemo: Boolean
)

@Entity(tableName = "mode_history")
data class ModeHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val previousMode: String,
    val newMode: String,
    val changedBy: String,
    val reason: String,
    val timestampMs: Long,
    val isDemo: Boolean
)

@Entity(tableName = "alert_logs")
data class AlertLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val severity: String,
    val title: String,
    val message: String,
    val levelPercent: Float,
    val timestampMs: Long,
    val acknowledged: Boolean = false,
    val isDemo: Boolean
)
