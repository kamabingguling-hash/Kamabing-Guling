package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface OperatorDao {
    @Query("SELECT * FROM operators WHERE LOWER(email) = LOWER(:email) LIMIT 1")
    suspend fun findByEmail(email: String): OperatorEntity?

    @Query("SELECT * FROM operators WHERE uid = :uid LIMIT 1")
    suspend fun findByUid(uid: String): OperatorEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertOperator(operator: OperatorEntity)

    @Query("SELECT COUNT(*) FROM operators")
    suspend fun countOperators(): Int
}

@Dao
interface TelemetryLogDao {
    @Query("SELECT * FROM telemetry_logs WHERE isDemo = :isDemo ORDER BY timestampMs DESC LIMIT :limit")
    fun observeLogs(isDemo: Boolean, limit: Int = 300): Flow<List<TelemetryLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: TelemetryLogEntity)

    @Query("DELETE FROM telemetry_logs WHERE timestampMs < :cutoffMs")
    suspend fun pruneOlderThan(cutoffMs: Long)

    @Query("DELETE FROM telemetry_logs WHERE isDemo = :isDemo")
    suspend fun clearBySource(isDemo: Boolean)
}

@Dao
interface PumpFillingSessionDao {
    @Query("SELECT * FROM pump_filling_sessions WHERE isDemo = :isDemo ORDER BY startTimeMs DESC LIMIT 100")
    fun observeSessions(isDemo: Boolean): Flow<List<PumpFillingSessionEntity>>

    @Query("SELECT * FROM pump_filling_sessions WHERE isDemo = :isDemo AND endTimeMs IS NULL ORDER BY startTimeMs DESC LIMIT 1")
    suspend fun getActiveSession(isDemo: Boolean): PumpFillingSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: PumpFillingSessionEntity): Long

    @Query("DELETE FROM pump_filling_sessions WHERE isDemo = :isDemo")
    suspend fun clearBySource(isDemo: Boolean)
}

@Dao
interface CommandLogDao {
    @Query("SELECT * FROM command_logs WHERE isDemo = :isDemo ORDER BY issuedAtMs DESC LIMIT 150")
    fun observeCommands(isDemo: Boolean): Flow<List<CommandLogEntity>>

    @Query("SELECT * FROM command_logs WHERE commandId = :commandId LIMIT 1")
    suspend fun findById(commandId: String): CommandLogEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCommand(command: CommandLogEntity)

    @Query("DELETE FROM command_logs WHERE isDemo = :isDemo")
    suspend fun clearBySource(isDemo: Boolean)
}

@Dao
interface ModeHistoryDao {
    @Query("SELECT * FROM mode_history WHERE isDemo = :isDemo ORDER BY timestampMs DESC LIMIT 100")
    fun observeModeHistory(isDemo: Boolean): Flow<List<ModeHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertModeChange(entry: ModeHistoryEntity)

    @Query("DELETE FROM mode_history WHERE isDemo = :isDemo")
    suspend fun clearBySource(isDemo: Boolean)
}

@Dao
interface AlertLogDao {
    @Query("SELECT * FROM alert_logs WHERE isDemo = :isDemo ORDER BY timestampMs DESC LIMIT 200")
    fun observeAlerts(isDemo: Boolean): Flow<List<AlertLogEntity>>

    @Query("SELECT COUNT(*) FROM alert_logs WHERE isDemo = :isDemo AND acknowledged = 0")
    fun observeUnreadCount(isDemo: Boolean): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAlert(alert: AlertLogEntity): Long

    @Query("UPDATE alert_logs SET acknowledged = 1 WHERE id = :alertId")
    suspend fun acknowledgeAlert(alertId: Long)

    @Query("UPDATE alert_logs SET acknowledged = 1 WHERE isDemo = :isDemo")
    suspend fun acknowledgeAll(isDemo: Boolean)

    @Query("DELETE FROM alert_logs WHERE isDemo = :isDemo")
    suspend fun clearBySource(isDemo: Boolean)
}
