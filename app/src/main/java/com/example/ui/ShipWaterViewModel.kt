package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.AlertLogEntity
import com.example.data.local.CommandLogEntity
import com.example.data.local.ModeHistoryEntity
import com.example.data.local.PumpFillingSessionEntity
import com.example.data.local.TelemetryLogEntity
import com.example.data.model.AuthUser
import com.example.data.model.CommandType
import com.example.data.model.DataSourceMode
import com.example.data.model.DualConnectionState
import com.example.data.model.PumpCommand
import com.example.data.model.ShipTankState
import com.example.data.model.TankCalibration
import com.example.data.model.TankThresholds
import com.example.data.model.ThemePreference
import com.example.data.preferences.AppSettings
import com.example.data.preferences.FirebaseSettings
import com.example.data.repository.ShipWaterRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed class ConnectionTestStatus {
    data object Idle : ConnectionTestStatus()
    data object Testing : ConnectionTestStatus()
    data class Success(val message: String) : ConnectionTestStatus()
    data class Failure(val reason: String) : ConnectionTestStatus()
}

data class ShipMonitorUiState(
    val tankState: ShipTankState = ShipTankState(),
    val connectionState: DualConnectionState = DualConnectionState(),
    val settings: AppSettings = AppSettings(),
    val unreadAlertCount: Int = 0
)

data class HistoryUiState(
    val telemetryLogs: List<TelemetryLogEntity> = emptyList(),
    val fillingSessions: List<PumpFillingSessionEntity> = emptyList(),
    val commandLogs: List<CommandLogEntity> = emptyList(),
    val modeHistory: List<ModeHistoryEntity> = emptyList(),
    val alertLogs: List<AlertLogEntity> = emptyList(),
    val isDemo: Boolean = true
)

class ShipWaterViewModel(
    private val repository: ShipWaterRepository
) : ViewModel() {

    val monitorState: StateFlow<ShipMonitorUiState> = combine(
        repository.tankState,
        repository.connectionState,
        repository.settingsFlow,
        repository.unreadAlertCountFlow
    ) { tank, conn, settings, unread ->
        ShipMonitorUiState(
            tankState = tank,
            connectionState = conn,
            settings = settings,
            unreadAlertCount = unread
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = ShipMonitorUiState()
    )

    val historyState: StateFlow<HistoryUiState> = combine(
        repository.telemetryHistoryFlow,
        repository.fillingSessionsFlow,
        repository.commandLogsFlow,
        repository.modeHistoryFlow,
        repository.alertLogsFlow,
        repository.settingsFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val telemetry = values[0] as List<TelemetryLogEntity>
        @Suppress("UNCHECKED_CAST")
        val sessions = values[1] as List<PumpFillingSessionEntity>
        @Suppress("UNCHECKED_CAST")
        val commands = values[2] as List<CommandLogEntity>
        @Suppress("UNCHECKED_CAST")
        val modes = values[3] as List<ModeHistoryEntity>
        @Suppress("UNCHECKED_CAST")
        val alerts = values[4] as List<AlertLogEntity>
        val settings = values[5] as AppSettings
        HistoryUiState(
            telemetryLogs = telemetry,
            fillingSessions = sessions,
            commandLogs = commands,
            modeHistory = modes,
            alertLogs = alerts,
            isDemo = settings.dataSourceMode == DataSourceMode.DEMO
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = HistoryUiState()
    )

    val feedback: StateFlow<String?> = repository.feedback

    val lastCommand: StateFlow<PumpCommand?> = repository.lastCommand

    private val _localTestStatus = MutableStateFlow<ConnectionTestStatus>(ConnectionTestStatus.Idle)
    val localTestStatus: StateFlow<ConnectionTestStatus> = _localTestStatus.asStateFlow()

    private val _firebaseTestStatus = MutableStateFlow<ConnectionTestStatus>(ConnectionTestStatus.Idle)
    val firebaseTestStatus: StateFlow<ConnectionTestStatus> = _firebaseTestStatus.asStateFlow()

    fun executeCommand(type: CommandType, user: AuthUser?) {
        viewModelScope.launch {
            repository.sendPumpCommand(
                type = type,
                issuedByEmail = user?.email ?: "operator@ship.local",
                userId = user?.uid ?: "local_operator"
            )
        }
    }

    fun setDataSourceMode(mode: DataSourceMode) {
        viewModelScope.launch { repository.setDataSourceMode(mode) }
    }

    fun updateLocalConnection(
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
        viewModelScope.launch {
            repository.updateLocalConnection(
                vesselName, tankName, capacityLiters, host, port, wsPort, wsPath,
                targetDeviceId, deviceAuthSecret,
                useWebSocketLocal, autoSwitchConnection, pollingIntervalMs, staleThresholdSec
            )
        }
    }

    fun updateFirebaseSettings(firebase: FirebaseSettings) {
        viewModelScope.launch { repository.updateFirebaseSettings(firebase) }
    }

    fun syncLocalAndCloudNow() {
        viewModelScope.launch { repository.syncLocalAndCloudNow() }
    }

    fun testLocalConnection(
        host: String,
        port: Int,
        deviceId: String,
        deviceAuthSecret: String
    ) {
        viewModelScope.launch {
            _localTestStatus.value = ConnectionTestStatus.Testing
            val res = repository.testLocalEsp32Connection(host, port, deviceId, deviceAuthSecret)
            _localTestStatus.value = res.fold(
                onSuccess = {
                    ConnectionTestStatus.Success(
                        "Terhubung ke ${it.deviceId} (${it.firmwareVersion}, RSSI ${it.rssi} dBm, Auth=${it.authVerified ?: false})"
                    )
                },
                onFailure = {
                    ConnectionTestStatus.Failure(it.localizedMessage ?: "ESP32 lokal tidak merespons")
                }
            )
        }
    }

    fun testFirebaseConnection(firebase: FirebaseSettings) {
        viewModelScope.launch {
            _firebaseTestStatus.value = ConnectionTestStatus.Testing
            val res = repository.testFirebaseConnection(firebase)
            _firebaseTestStatus.value = res.fold(
                onSuccess = { ConnectionTestStatus.Success(it) },
                onFailure = { ConnectionTestStatus.Failure(it.localizedMessage ?: "Firebase belum terjangkau") }
            )
        }
    }

    fun updateThresholds(thresholds: TankThresholds) {
        viewModelScope.launch { repository.updateThresholds(thresholds) }
    }

    fun updateCalibration(calibration: TankCalibration) {
        viewModelScope.launch { repository.updateCalibration(calibration) }
    }

    fun demoSetLevel(percent: Float) {
        viewModelScope.launch { repository.demoSetLevel(percent) }
    }

    fun demoToggleSensorFault(fault: Boolean) {
        viewModelScope.launch { repository.demoToggleSensorFault(fault) }
    }

    fun demoToggleStale(stale: Boolean) {
        viewModelScope.launch { repository.demoToggleStaleTest(stale) }
    }

    fun demoReset() {
        viewModelScope.launch { repository.demoReset() }
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setNotificationsEnabled(enabled) }
    }

    fun setSoundEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setSoundEnabled(enabled) }
    }

    fun setThemePreference(theme: ThemePreference) {
        viewModelScope.launch { repository.setThemePreference(theme) }
    }

    fun acknowledgeAlert(alertId: Long) {
        viewModelScope.launch { repository.acknowledgeAlert(alertId) }
    }

    fun acknowledgeAllAlerts() {
        viewModelScope.launch { repository.acknowledgeAllAlerts() }
    }

    fun clearHistoryForCurrentMode() {
        viewModelScope.launch { repository.clearHistoryForCurrentMode() }
    }

    fun clearFeedback() {
        repository.clearFeedback()
    }

    fun hasNotificationPermission(): Boolean = repository.hasNotificationPermission()

    class Factory(private val repository: ShipWaterRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ShipWaterViewModel(repository) as T
        }
    }
}
