package com.example.data.repository

import com.example.data.domain.CommandSecurityValidator
import com.example.data.domain.CommandValidationResult
import com.example.data.domain.TankCalibrationEngine
import com.example.data.local.AlertLogDao
import com.example.data.local.AlertLogEntity
import com.example.data.local.CommandLogDao
import com.example.data.local.CommandLogEntity
import com.example.data.local.ModeHistoryDao
import com.example.data.local.ModeHistoryEntity
import com.example.data.local.PumpFillingSessionDao
import com.example.data.local.PumpFillingSessionEntity
import com.example.data.local.TelemetryLogDao
import com.example.data.local.TelemetryLogEntity
import com.example.data.model.AlertSeverity
import com.example.data.model.CommandStatus
import com.example.data.model.CommandType
import com.example.data.model.ConnectionModeStatus
import com.example.data.model.DataSourceMode
import com.example.data.model.DualConnectionState
import com.example.data.model.Esp32CommandAck
import com.example.data.model.Esp32CommandPayload
import com.example.data.model.Esp32ConfigSyncPayload
import com.example.data.model.Esp32StatusPayload
import com.example.data.model.OperatingMode
import com.example.data.model.PumpCommand
import com.example.data.model.ShipTankState
import com.example.data.model.TankCalibration
import com.example.data.model.TankThresholds
import com.example.data.model.ThemePreference
import com.example.data.model.WaterLevelStatus
import com.example.data.preferences.AppSettings
import com.example.data.preferences.FirebaseSettings
import com.example.data.preferences.SettingsDataStore
import com.example.data.remote.ConnectivityStatus
import com.example.data.remote.Esp32Client
import com.example.data.remote.FirebaseRestClient
import com.example.data.remote.NetworkStateProvider
import com.example.data.remote.WsEvent
import com.example.data.simulation.ShipTankSimulator
import com.example.notifications.NotificationHelper
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

/**
 * Core MVVM repository managing:
 * - Authenticated Dual-Link ESP32 Engine (Local Wi-Fi WebSocket + HTTP REST vs Firebase RTDB)
 * - Automatic failover, Local <-> Cloud telemetry/config sync, and stale detection
 * - Non-linear MPS20N0040D / HX711 calibration
 * - Idempotent pump commands (UUID, TTL expiration, deduplication, HMAC auth, confirmation ACKs)
 * - Strict isolation between DEMO MODE and LIVE DEVICE MODE records
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ShipWaterRepository(
    private val telemetryLogDao: TelemetryLogDao,
    private val fillingSessionDao: PumpFillingSessionDao,
    private val commandLogDao: CommandLogDao,
    private val modeHistoryDao: ModeHistoryDao,
    private val alertLogDao: AlertLogDao,
    private val settingsDataStore: SettingsDataStore,
    private val esp32Client: Esp32Client,
    private val firebaseRestClient: FirebaseRestClient,
    private val networkMonitor: NetworkStateProvider,
    private val notificationHelper: NotificationHelper,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val commandTtlMs: Long = 15_000L
) {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val simulator = ShipTankSimulator()
    private val commandValidator = CommandSecurityValidator(commandTtlMs = commandTtlMs)

    private val _tankState = MutableStateFlow(ShipTankState())
    val tankState: StateFlow<ShipTankState> = _tankState.asStateFlow()

    private val _connectionState = MutableStateFlow(DualConnectionState())
    val connectionState: StateFlow<DualConnectionState> = _connectionState.asStateFlow()

    private val _lastCommand = MutableStateFlow<PumpCommand?>(null)
    val lastCommand: StateFlow<PumpCommand?> = _lastCommand.asStateFlow()

    private val _feedback = MutableStateFlow<String?>(null)
    val feedback: StateFlow<String?> = _feedback.asStateFlow()

    val settingsFlow: Flow<AppSettings> = settingsDataStore.settingsFlow

    private val isDemoFlow: Flow<Boolean> = settingsDataStore.settingsFlow.map {
        it.dataSourceMode == DataSourceMode.DEMO
    }

    val telemetryHistoryFlow: Flow<List<TelemetryLogEntity>> = isDemoFlow.flatMapLatest { demo ->
        telemetryLogDao.observeLogs(isDemo = demo)
    }

    val fillingSessionsFlow: Flow<List<PumpFillingSessionEntity>> = isDemoFlow.flatMapLatest { demo ->
        fillingSessionDao.observeSessions(isDemo = demo)
    }

    val commandLogsFlow: Flow<List<CommandLogEntity>> = isDemoFlow.flatMapLatest { demo ->
        commandLogDao.observeCommands(isDemo = demo)
    }

    val modeHistoryFlow: Flow<List<ModeHistoryEntity>> = isDemoFlow.flatMapLatest { demo ->
        modeHistoryDao.observeModeHistory(isDemo = demo)
    }

    val alertLogsFlow: Flow<List<AlertLogEntity>> = isDemoFlow.flatMapLatest { demo ->
        alertLogDao.observeAlerts(isDemo = demo)
    }

    val unreadAlertCountFlow: Flow<Int> = isDemoFlow.flatMapLatest { demo ->
        alertLogDao.observeUnreadCount(isDemo = demo)
    }

    private var streamJob: Job? = null
    private var previousPumpOn: Boolean? = null
    private var previousMode: OperatingMode? = null
    private var previousAlertKey: String? = null
    private var lastAlertTimeMs: Long = 0L
    private var lastTelemetryLoggedMs: Long = 0L
    private var lastTelemetryLoggedLevel: Float = -1f
    private var lastCloudMirrorMs: Long = 0L
    private var staleAlertSent: Boolean = false

    init {
        startTelemetryOrchestrator()
        startStaleWatchdog()
    }

    private fun startTelemetryOrchestrator() {
        scope.launch {
            combine(
                settingsDataStore.settingsFlow,
                networkMonitor.status
            ) { settings, net -> settings to net }
                .collectLatest { (settings, net) ->
                    restartStream(settings, net)
                }
        }
    }

    private fun startStaleWatchdog() {
        scope.launch {
            while (isActive) {
                delay(1000L)
                checkStaleStateNow()
            }
        }
    }

    internal suspend fun checkStaleStateNow() {
        val settings = settingsDataStore.settingsFlow.first()
        val current = _tankState.value
        val now = clock()
        if (current.lastUpdatedMs > 0L) {
            val elapsedMs = now - current.lastUpdatedMs
            val staleNow = elapsedMs > settings.staleThresholdSec * 1000L
            if (staleNow != current.isStale) {
                _tankState.value = current.copy(isStale = staleNow)
                if (staleNow && !staleAlertSent) {
                    staleAlertSent = true
                    recordAlert(
                        severity = AlertSeverity.WARNING,
                        title = "Data Sensor Stale (Tidak Real-Time)",
                        message = "Tidak ada pembaruan data dari ESP32 selama ${settings.staleThresholdSec} detik. Nilai terakhir bukan data real-time.",
                        levelPercent = current.levelPercent,
                        isDemo = current.isDemo,
                        settings = settings
                    )
                }
            }
        }
    }

    private fun restartStream(settings: AppSettings, net: ConnectivityStatus) {
        streamJob?.cancel()
        previousPumpOn = null
        previousMode = null
        previousAlertKey = null
        staleAlertSent = false

        streamJob = scope.launch {
            if (settings.dataSourceMode == DataSourceMode.DEMO) {
                runDemoLoop(settings, net)
            } else {
                runLiveDualConnectionLoop(settings, net)
            }
        }
    }

    private suspend fun CoroutineScope.runDemoLoop(settings: AppSettings, net: ConnectivityStatus) {
        while (isActive) {
            val payload = simulator.step(
                intervalSec = settings.pollingIntervalMs / 1000f,
                capacityLiters = settings.tankCapacityLiters,
                thresholds = settings.thresholds,
                calibration = settings.calibration
            )
            if (payload != null) {
                staleAlertSent = false
                val now = clock()
                handleIncomingPayload(payload, settings, net, isDemo = true, fromLocal = true)
                _connectionState.value = DualConnectionState(
                    status = ConnectionModeStatus.LOCAL_CONNECTED,
                    localWifiAvailable = net.wifiConnected,
                    internetAvailable = net.internetConnected,
                    esp32LocalConnected = true,
                    localTransportLabel = "Simulasi Demo Lokal",
                    cloudConnected = false,
                    firebaseConfigured = settings.firebase.isAnyConfigured,
                    deviceAuthEnabled = settings.isDeviceAuthConfigured,
                    activeChannelLabel = "DEMO ENGINE (Terpisah dari Live)",
                    syncStatusLabel = "Mode Simulasi Terisolasi",
                    lastPacketMs = now,
                    lastError = null
                )
            } else {
                _connectionState.value = _connectionState.value.copy(
                    status = ConnectionModeStatus.ESP32_OFFLINE,
                    esp32LocalConnected = false,
                    activeChannelLabel = "DEMO: Simulasi Timeout/Stale",
                    lastError = "Simulasi perangkat berhenti mengirim paket"
                )
            }
            delay(settings.pollingIntervalMs)
        }
    }

    private suspend fun CoroutineScope.runLiveDualConnectionLoop(
        settings: AppSettings,
        net: ConnectivityStatus
    ) {
        // Clear simulated DEMO data immediately when entering LIVE DEVICE MODE so DEMO never leaks as LIVE,
        // while preserving valid LIVE telemetry across seamless Wi-Fi <-> Cellular failovers.
        val existing = _tankState.value
        if (existing.isDemo || existing.deviceId != settings.targetDeviceId) {
            _tankState.value = ShipTankState(
                deviceId = settings.targetDeviceId,
                tankName = settings.tankName,
                capacityLiters = settings.tankCapacityLiters,
                isDemo = false,
                lastUpdatedMs = 0L,
                isStale = true,
                thresholds = settings.thresholds
            )
            _connectionState.value = DualConnectionState(
                status = if (!net.internetConnected && !net.wifiConnected) {
                    ConnectionModeStatus.INTERNET_DISCONNECTED
                } else {
                    ConnectionModeStatus.ESP32_OFFLINE
                },
                localWifiAvailable = net.wifiConnected,
                internetAvailable = net.internetConnected,
                esp32LocalConnected = false,
                localTransportLabel = "Menghubungkan ke ${settings.sanitizedHost}...",
                cloudConnected = false,
                firebaseConfigured = settings.firebase.isAnyConfigured,
                deviceAuthEnabled = settings.isDeviceAuthConfigured,
                activeChannelLabel = "Menghubungkan LIVE DEVICE...",
                syncStatusLabel = "Menunggu respons ESP32 / Cloud"
            )
        }

        while (isActive) {
            if (settings.useWebSocketLocal) {
                var wsFailed = false
                var wsReceivedPacket = false
                esp32Client.observeWebSocket(
                    wsUrl = settings.webSocketUrl,
                    deviceId = settings.targetDeviceId,
                    deviceAuthSecret = settings.deviceAuthSecret
                ).collect { event ->
                    when (event) {
                        is WsEvent.Open -> {
                            _connectionState.value = _connectionState.value.copy(
                                status = ConnectionModeStatus.LOCAL_CONNECTED,
                                localWifiAvailable = net.wifiConnected,
                                internetAvailable = net.internetConnected,
                                esp32LocalConnected = true,
                                localTransportLabel = "WebSocket (${settings.webSocketUrl})",
                                firebaseConfigured = settings.firebase.isAnyConfigured,
                                deviceAuthEnabled = settings.isDeviceAuthConfigured,
                                activeChannelLabel = "MODE LOKAL (WebSocket Wi-Fi)",
                                lastPacketMs = System.currentTimeMillis(),
                                lastError = null
                            )
                        }
                        is WsEvent.Telemetry -> {
                            wsReceivedPacket = true
                            staleAlertSent = false
                            val now = clock()
                            handleIncomingPayload(event.payload, settings, net, isDemo = false, fromLocal = true)
                            _connectionState.value = _connectionState.value.copy(
                                status = ConnectionModeStatus.LOCAL_CONNECTED,
                                localWifiAvailable = net.wifiConnected,
                                internetAvailable = net.internetConnected,
                                esp32LocalConnected = true,
                                localTransportLabel = "WebSocket (${settings.sanitizedHost}:${settings.esp32WsPort})",
                                firebaseConfigured = settings.firebase.isAnyConfigured,
                                deviceAuthEnabled = settings.isDeviceAuthConfigured,
                                activeChannelLabel = "MODE LOKAL (WebSocket Wi-Fi)",
                                lastPacketMs = now,
                                lastError = null
                            )
                        }
                        is WsEvent.CommandAck -> {
                            applyRemoteCommandAck(event.ack, source = "LOCAL_WS")
                        }
                        is WsEvent.Failure -> {
                            wsFailed = true
                            tryFallbackOrReportOffline(settings, net, event.errorMessage)
                        }
                        is WsEvent.Closed -> {
                            wsFailed = true
                        }
                    }
                }
                if (wsFailed && !wsReceivedPacket) {
                    tryFallbackOrReportOffline(settings, net, "WebSocket ESP32 lokal tidak terjangkau")
                }
            } else {
                val localResult = esp32Client.fetchStatus(
                    baseUrl = settings.baseHttpUrl,
                    deviceId = settings.targetDeviceId,
                    deviceAuthSecret = settings.deviceAuthSecret
                )
                if (localResult.isSuccess) {
                    val payload = localResult.getOrThrow()
                    staleAlertSent = false
                    handleIncomingPayload(payload, settings, net, isDemo = false, fromLocal = true)
                    _connectionState.value = _connectionState.value.copy(
                        status = ConnectionModeStatus.LOCAL_CONNECTED,
                        localWifiAvailable = net.wifiConnected,
                        internetAvailable = net.internetConnected,
                        esp32LocalConnected = true,
                        localTransportLabel = "HTTP REST (${settings.sanitizedHost}:${settings.esp32Port})",
                        firebaseConfigured = settings.firebase.isAnyConfigured,
                        deviceAuthEnabled = settings.isDeviceAuthConfigured,
                        activeChannelLabel = "MODE LOKAL (HTTP REST Wi-Fi)",
                        lastPacketMs = clock(),
                        lastError = null
                    )
                } else {
                    tryFallbackOrReportOffline(
                        settings,
                        net,
                        localResult.exceptionOrNull()?.localizedMessage ?: "ESP32 lokal timeout"
                    )
                }
            }
            delay(settings.pollingIntervalMs)
        }
    }

    private suspend fun tryFallbackOrReportOffline(
        settings: AppSettings,
        net: ConnectivityStatus,
        localError: String
    ) {
        if (settings.autoSwitchConnection && settings.firebase.isRtdbConfigured && net.internetConnected) {
            val cloudResult = firebaseRestClient.fetchRtdbTelemetry(settings.firebase)
            if (cloudResult.isSuccess) {
                val payload = cloudResult.getOrThrow()
                val now = clock()
                val payloadEpochMs = payload.timestampMs?.takeIf { it >= 1_700_000_000_000L } ?: 0L
                val cloudStale = payloadEpochMs == 0L || (now - payloadEpochMs) > settings.staleThresholdSec * 1000L
                if (!cloudStale) {
                    staleAlertSent = false
                }
                handleIncomingPayload(payload, settings, net, isDemo = false, fromLocal = false)
                _connectionState.value = _connectionState.value.copy(
                    status = ConnectionModeStatus.CLOUD_CONNECTED,
                    localWifiAvailable = net.wifiConnected,
                    internetAvailable = true,
                    esp32LocalConnected = false,
                    localTransportLabel = "Lokal tidak terjangkau ($localError)",
                    cloudConnected = true,
                    firebaseConfigured = true,
                    deviceAuthEnabled = settings.isDeviceAuthConfigured,
                    activeChannelLabel = "MODE INTERNET (Firebase RTDB)",
                    syncStatusLabel = if (cloudStale) {
                        "Data Cloud Stale (ESP32 belum mengirim pembaruan)"
                    } else {
                        "Sinkronisasi Cloud Aktif"
                    },
                    lastPacketMs = if (payloadEpochMs > 0L) payloadEpochMs else now,
                    lastCloudSyncMs = now,
                    lastError = if (cloudStale) "Data Cloud belum diperbarui perangkat" else null
                )
                return
            }
        }

        val status = if (!net.internetConnected && !net.wifiConnected) {
            ConnectionModeStatus.INTERNET_DISCONNECTED
        } else {
            ConnectionModeStatus.ESP32_OFFLINE
        }

        val channelHint = when {
            !net.internetConnected -> "Internet terputus & ESP32 lokal offline"
            !settings.firebase.isRtdbConfigured -> "ESP32 lokal offline • Firebase belum dikonfigurasi"
            else -> "ESP32 lokal & Cloud tidak merespons"
        }

        _connectionState.value = _connectionState.value.copy(
            status = status,
            localWifiAvailable = net.wifiConnected,
            internetAvailable = net.internetConnected,
            esp32LocalConnected = false,
            localTransportLabel = localError,
            cloudConnected = false,
            firebaseConfigured = settings.firebase.isAnyConfigured,
            deviceAuthEnabled = settings.isDeviceAuthConfigured,
            activeChannelLabel = channelHint,
            lastError = localError
        )
    }

    private suspend fun handleIncomingPayload(
        payload: Esp32StatusPayload,
        settings: AppSettings,
        net: ConnectivityStatus,
        isDemo: Boolean,
        fromLocal: Boolean
    ) {
        val now = clock()
        val calibrated = TankCalibrationEngine.computeFromRaw(payload.rawHx711, settings.calibration)
        val effectiveFault = payload.sensorFault || calibrated.sensorFault
        val levelPct = if (effectiveFault) {
            payload.levelPercent?.coerceIn(0f, 100f) ?: 0f
        } else {
            calibrated.levelPercent
        }
        val pressureKpa = payload.pressureKpa ?: calibrated.pressureKpa
        val waterStatus = TankCalibrationEngine.classifyWaterStatus(levelPct, settings.thresholds)
        val mode = OperatingMode.entries.firstOrNull {
            it.name.equals(payload.mode, ignoreCase = true)
        } ?: OperatingMode.AUTO

        val safePumpOn = if (effectiveFault || payload.emergencyStop || waterStatus == WaterLevelStatus.FULL) {
            false
        } else {
            payload.pumpOn
        }

        val indicators = TankCalibrationEngine.deriveHardwareIndicators(
            status = waterStatus,
            pumpOn = safePumpOn,
            sensorFault = effectiveFault
        )

        // Real Unix epoch timestamps (>= Nov 2023) are verified directly against staleThresholdSec so old Cloud
        // or cached snapshots are NEVER presented as real-time; local ESP32 millis() without NTP uses arrival time.
        val rawTs = payload.timestampMs
        val isEpochTimestamp = rawTs != null && rawTs >= 1_700_000_000_000L
        val effectiveTimestampMs = when {
            isEpochTimestamp -> rawTs
            fromLocal || isDemo -> now
            else -> 0L
        }
        val isAlreadyStale = when {
            effectiveTimestampMs == 0L -> true
            else -> (now - effectiveTimestampMs) > settings.staleThresholdSec * 1000L
        }

        val updatedState = ShipTankState(
            tankId = "main_ship_tank",
            tankName = settings.tankName,
            levelPercent = levelPct,
            volumeLiters = (levelPct / 100f) * settings.tankCapacityLiters,
            capacityLiters = settings.tankCapacityLiters,
            pressureKpa = pressureKpa,
            rawHx711 = payload.rawHx711,
            waterStatus = waterStatus,
            pumpOn = safePumpOn,
            operatingMode = mode,
            sensorFault = effectiveFault,
            emergencyStop = payload.emergencyStop,
            isDemo = isDemo,
            lastUpdatedMs = effectiveTimestampMs,
            isStale = isAlreadyStale,
            deviceId = payload.deviceId,
            rssiDbm = payload.rssi,
            uptimeSec = payload.uptimeSec,
            firmwareVersion = payload.firmwareVersion,
            thresholds = settings.thresholds,
            indicators = indicators
        )

        _tankState.value = updatedState

        if (isAlreadyStale) {
            if (!staleAlertSent) {
                staleAlertSent = true
                recordAlert(
                    severity = AlertSeverity.WARNING,
                    title = "Data Sensor Stale (Tidak Real-Time)",
                    message = "Snapshot terakhir lebih lama dari ${settings.staleThresholdSec} detik. Ditandai sebagai data lama.",
                    levelPercent = levelPct,
                    isDemo = isDemo,
                    settings = settings
                )
            }
            return
        }

        // Reconcile lastCommand confirmation embedded in ESP32 status telemetry if present
        if (!isDemo && !payload.lastCommandId.isNullOrBlank() && !payload.lastCommandStatus.isNullOrBlank()) {
            applyRemoteCommandAck(
                Esp32CommandAck(
                    success = payload.lastCommandStatus == "ACK_EXECUTED",
                    deviceId = payload.deviceId,
                    commandId = payload.lastCommandId,
                    status = payload.lastCommandStatus,
                    message = "Dikonfirmasi lewat telemetri ESP32",
                    pumpOn = safePumpOn,
                    relayPinLow = safePumpOn,
                    mode = mode.name,
                    confirmedAtMs = payload.lastCommandConfirmedAtMs ?: now
                ),
                source = if (fromLocal) "LOCAL_TELEMETRY" else "CLOUD_TELEMETRY"
            )
        }

        // Local <-> Cloud mirror sync when connected locally and internet + Firebase RTDB are available
        if (!isDemo && fromLocal && settings.autoSwitchConnection &&
            settings.firebase.isRtdbConfigured && net.internetConnected
        ) {
            val pumpChanged = previousPumpOn != null && previousPumpOn != updatedState.pumpOn
            val modeChanged = previousMode != null && previousMode != updatedState.operatingMode
            if (pumpChanged || modeChanged || (now - lastCloudMirrorMs >= 5_000L)) {
                lastCloudMirrorMs = now
                val syncRes = firebaseRestClient.syncLocalSnapshotToRtdb(
                    firebase = settings.firebase,
                    state = updatedState,
                    localIp = settings.esp32Host,
                    authEnabled = settings.isDeviceAuthConfigured,
                    nowMs = now
                )
                if (syncRes.isSuccess) {
                    _connectionState.value = _connectionState.value.copy(
                        cloudConnected = true,
                        lastCloudSyncMs = now,
                        syncStatusLabel = "Lokal ↔ Cloud Tersinkron"
                    )
                }
            }
        }

        trackFillingSession(updatedState, now)
        trackModeChange(updatedState, now)
        recordTelemetrySample(updatedState, settings, now)
        evaluateSafetyAlerts(updatedState, settings, now, calibrated.faultReason)
    }

    private suspend fun applyRemoteCommandAck(ack: Esp32CommandAck, source: String) {
        val cmdId = ack.commandId ?: return
        val existing = commandLogDao.findById(cmdId) ?: return
        val mappedStatus = mapAckStatus(ack)
        val confirmedAt = ack.confirmedAtMs ?: clock()
        val note = ack.message?.takeIf { it.isNotBlank() } ?: mappedStatus.label

        if (existing.status == mappedStatus.label && existing.confirmedAtMs != null) {
            return
        }

        commandLogDao.upsertCommand(
            existing.copy(
                status = mappedStatus.label,
                note = note,
                confirmedAtMs = confirmedAt,
                confirmationSource = source
            )
        )

        val currentLast = _lastCommand.value
        if (currentLast != null && currentLast.commandId == cmdId) {
            _lastCommand.value = currentLast.copy(
                status = mappedStatus,
                confirmedAtMs = confirmedAt,
                confirmationSource = source,
                statusNote = note
            )
        }
    }

    private fun mapAckStatus(ack: Esp32CommandAck): CommandStatus {
        return when (ack.status?.uppercase()) {
            "ACK_EXECUTED" -> CommandStatus.ACK_EXECUTED
            "RECEIVED_ESP32" -> CommandStatus.RECEIVED_ESP32
            "DUPLICATE_BLOCKED" -> CommandStatus.DUPLICATE_BLOCKED
            "EXPIRED" -> CommandStatus.EXPIRED
            "REJECTED_SAFETY" -> CommandStatus.REJECTED_SAFETY
            "AUTH_FAILED" -> CommandStatus.FAILED
            else -> if (ack.success) CommandStatus.ACK_EXECUTED else CommandStatus.FAILED
        }
    }

    private suspend fun trackFillingSession(state: ShipTankState, now: Long) {
        val wasOn = previousPumpOn
        previousPumpOn = state.pumpOn

        val active = fillingSessionDao.getActiveSession(state.isDemo)
        if (state.pumpOn) {
            if (active == null || wasOn == false) {
                fillingSessionDao.upsertSession(
                    PumpFillingSessionEntity(
                        startTimeMs = now,
                        endTimeMs = null,
                        durationSec = 0L,
                        startLevelPercent = state.levelPercent,
                        endLevelPercent = state.levelPercent,
                        triggerMode = state.operatingMode.name,
                        isDemo = state.isDemo
                    )
                )
            } else {
                fillingSessionDao.upsertSession(
                    active.copy(
                        durationSec = ((now - active.startTimeMs) / 1000L).coerceAtLeast(0L),
                        endLevelPercent = state.levelPercent
                    )
                )
            }
        } else if (active != null && active.endTimeMs == null) {
            fillingSessionDao.upsertSession(
                active.copy(
                    endTimeMs = now,
                    durationSec = ((now - active.startTimeMs) / 1000L).coerceAtLeast(1L),
                    endLevelPercent = state.levelPercent
                )
            )
        }
    }

    private suspend fun trackModeChange(state: ShipTankState, now: Long) {
        val prev = previousMode
        previousMode = state.operatingMode
        if (prev != null && prev != state.operatingMode) {
            modeHistoryDao.insertModeChange(
                ModeHistoryEntity(
                    previousMode = prev.name,
                    newMode = state.operatingMode.name,
                    changedBy = if (state.isDemo) "DEMO Operator / ESP32" else "ESP32 / Operator",
                    reason = "Perubahan mode operasi tangki",
                    timestampMs = now,
                    isDemo = state.isDemo
                )
            )
        }
    }

    private suspend fun recordTelemetrySample(
        state: ShipTankState,
        settings: AppSettings,
        now: Long
    ) {
        if (now - lastTelemetryLoggedMs >= 4000L || abs(state.levelPercent - lastTelemetryLoggedLevel) >= 1.2f) {
            lastTelemetryLoggedMs = now
            lastTelemetryLoggedLevel = state.levelPercent
            telemetryLogDao.insertLog(
                TelemetryLogEntity(
                    tankId = state.tankId,
                    levelPercent = state.levelPercent,
                    pressureKpa = state.pressureKpa,
                    rawHx711 = state.rawHx711,
                    waterStatus = state.waterStatus.name,
                    pumpOn = state.pumpOn,
                    operatingMode = state.operatingMode.name,
                    isDemo = state.isDemo,
                    timestampMs = now
                )
            )
            telemetryLogDao.pruneOlderThan(now - 24 * 60 * 60 * 1000L)

            if (!state.isDemo && settings.firebase.isFirestoreConfigured) {
                firebaseRestClient.archiveHistoryToFirestore(
                    firebase = settings.firebase,
                    collection = "history",
                    documentId = "tel_$now",
                    fields = mapOf(
                        "deviceId" to state.deviceId,
                        "levelPercent" to state.levelPercent,
                        "pressureKpa" to state.pressureKpa,
                        "rawHx711" to state.rawHx711,
                        "pumpOn" to state.pumpOn,
                        "operatingMode" to state.operatingMode.name,
                        "waterStatus" to state.waterStatus.name,
                        "timestampMs" to now
                    )
                )
            }
        }
    }

    private suspend fun evaluateSafetyAlerts(
        state: ShipTankState,
        settings: AppSettings,
        now: Long,
        faultReason: String?
    ) {
        val alertSpec: Triple<String, AlertSeverity, Pair<String, String>>? = when {
            state.sensorFault -> Triple(
                "SENSOR_FAULT",
                AlertSeverity.SENSOR_FAULT,
                "KEGAGALAN SENSOR MPS20N0040D / HX711" to
                    (faultReason ?: "Sensor gagal membaca tekanan. Pompa dihentikan otomatis.")
            )
            state.levelPercent >= state.thresholds.maxProtectionPercent -> Triple(
                "CRITICAL_MAX",
                AlertSeverity.CRITICAL_HIGH,
                "BATAS MAKSIMUM TERCAPAI (${String.format(Locale.US, "%.1f%%", state.levelPercent)})" to
                    "Pompa dihentikan otomatis (GPIO 33 = HIGH, LED Hijau GPIO 27 ON)."
            )
            !state.isStale && state.lastUpdatedMs > 0L && state.levelPercent < 20f -> Triple(
                "CRITICAL_BELOW_20",
                AlertSeverity.CRITICAL_LOW,
                "LEVEL AIR DI BAWAH 20% (${String.format(Locale.US, "%.1f%%", state.levelPercent)})" to
                    "Indikator ambang kritis 20% aktif (LED Merah GPIO 25). ${if (state.operatingMode == OperatingMode.AUTO) "Mode AUTO mengaktifkan pompa." else "Segera aktifkan pompa pengisian."}"
            )
            state.waterStatus == WaterLevelStatus.EMPTY || state.waterStatus == WaterLevelStatus.LOW -> Triple(
                "LOW_WATER",
                AlertSeverity.CRITICAL_LOW,
                "AIR TANGKI RENDAH (${state.waterStatus.label} • ${String.format(Locale.US, "%.1f%%", state.levelPercent)})" to
                    "LED Merah GPIO 25 aktif. ${if (state.operatingMode == OperatingMode.AUTO) "Mode AUTO mengaktifkan pompa." else "Segera nyalakan pompa."}"
            )
            else -> null
        }

        if (alertSpec == null) {
            previousAlertKey = null
            return
        }

        val (key, severity, titleMsg) = alertSpec
        val cooldownExpired = (now - lastAlertTimeMs) >= 45_000L
        if (previousAlertKey != key || cooldownExpired) {
            previousAlertKey = key
            lastAlertTimeMs = now
            recordAlert(
                severity = severity,
                title = titleMsg.first,
                message = titleMsg.second,
                levelPercent = state.levelPercent,
                isDemo = state.isDemo,
                settings = settings
            )
        }
    }

    private suspend fun recordAlert(
        severity: AlertSeverity,
        title: String,
        message: String,
        levelPercent: Float,
        isDemo: Boolean,
        settings: AppSettings
    ) {
        val now = clock()
        alertLogDao.insertAlert(
            AlertLogEntity(
                severity = severity.name,
                title = if (isDemo) "[DEMO] $title" else title,
                message = message,
                levelPercent = levelPercent,
                timestampMs = now,
                isDemo = isDemo
            )
        )
        if (settings.notificationsEnabled) {
            notificationHelper.showTankAlertNotification(
                notificationId = severity.ordinal + 100,
                title = if (isDemo) "[DEMO] $title" else title,
                message = message,
                severity = severity,
                playSound = settings.soundEnabled
            )
        }
        if (!isDemo && settings.firebase.isFirestoreConfigured) {
            firebaseRestClient.archiveHistoryToFirestore(
                firebase = settings.firebase,
                collection = "alerts",
                documentId = "alert_$now",
                fields = mapOf(
                    "severity" to severity.name,
                    "title" to title,
                    "message" to message,
                    "levelPercent" to levelPercent,
                    "timestampMs" to now
                )
            )
        }
    }

    suspend fun sendPumpCommand(
        type: CommandType,
        issuedByEmail: String,
        userId: String
    ): Result<PumpCommand> {
        val settings = settingsDataStore.settingsFlow.first()
        val currentState = _tankState.value
        val isDemo = settings.dataSourceMode == DataSourceMode.DEMO
        val targetValue = when (type) {
            CommandType.PUMP_ON -> "ON (GPIO 33 LOW)"
            CommandType.PUMP_OFF -> "OFF (GPIO 33 HIGH)"
            CommandType.SET_MODE_AUTO -> "AUTO"
            CommandType.SET_MODE_MANUAL -> "MANUAL"
            CommandType.EMERGENCY_STOP -> "EMERGENCY OFF"
            CommandType.CLEAR_EMERGENCY -> "EMERGENCY RESET"
            CommandType.UPDATE_CONFIG -> "CONFIG SYNC"
        }

        val now = clock()
        val cmd = commandValidator.createCommand(
            type = type,
            targetValue = targetValue,
            issuedByEmail = issuedByEmail,
            nowMs = now
        )

        return when (val validation = commandValidator.validateForExecution(cmd, currentState, nowMs = now)) {
            is CommandValidationResult.Rejected -> {
                val rejectedStatus = when {
                    validation.isDuplicate -> CommandStatus.DUPLICATE_BLOCKED
                    validation.isExpired -> CommandStatus.EXPIRED
                    else -> CommandStatus.REJECTED_SAFETY
                }
                val rejectedCmd = cmd.copy(status = rejectedStatus, statusNote = validation.reason)
                saveCommandLog(rejectedCmd, isDemo)
                _lastCommand.value = rejectedCmd
                _feedback.value = validation.reason
                Result.failure(IllegalStateException(validation.reason))
            }
            CommandValidationResult.Allowed -> {
                commandValidator.markProcessed(
                    commandId = cmd.commandId,
                    idempotencyKey = cmd.idempotencyKey,
                    actionKey = "${type.name}:$targetValue",
                    nowMs = cmd.issuedAtMs
                )
                if (isDemo) {
                    applySimulatorCommand(type)
                    val confirmedAt = System.currentTimeMillis()
                    val ackCmd = cmd.copy(
                        status = CommandStatus.ACK_EXECUTED,
                        confirmedAtMs = confirmedAt,
                        confirmationSource = "DEMO_SIM",
                        statusNote = "Dieksekusi Simulator DEMO"
                    )
                    saveCommandLog(ackCmd, isDemo = true)
                    _lastCommand.value = ackCmd
                    _feedback.value = "[DEMO] Perintah ${type.label} dikonfirmasi (${cmd.commandId})"
                    Result.success(ackCmd)
                } else {
                    sendLiveHardwareCommand(cmd, type, userId, settings)
                }
            }
        }
    }

    private fun applySimulatorCommand(type: CommandType) {
        when (type) {
            CommandType.PUMP_ON -> simulator.setPump(true)
            CommandType.PUMP_OFF -> simulator.setPump(false)
            CommandType.SET_MODE_AUTO -> simulator.setMode(OperatingMode.AUTO)
            CommandType.SET_MODE_MANUAL -> simulator.setMode(OperatingMode.MANUAL)
            CommandType.EMERGENCY_STOP -> simulator.setEmergencyStop(true)
            CommandType.CLEAR_EMERGENCY -> simulator.setEmergencyStop(false)
            CommandType.UPDATE_CONFIG -> Unit
        }
        val snapshot = _tankState.value
        val nextPump = when (type) {
            CommandType.PUMP_ON -> true
            CommandType.PUMP_OFF, CommandType.EMERGENCY_STOP -> false
            else -> snapshot.pumpOn
        }
        val nextMode = when (type) {
            CommandType.SET_MODE_AUTO -> OperatingMode.AUTO
            CommandType.SET_MODE_MANUAL -> OperatingMode.MANUAL
            else -> snapshot.operatingMode
        }
        val nextEmergency = when (type) {
            CommandType.EMERGENCY_STOP -> true
            CommandType.CLEAR_EMERGENCY -> false
            else -> snapshot.emergencyStop
        }
        _tankState.value = snapshot.copy(
            pumpOn = nextPump,
            operatingMode = nextMode,
            emergencyStop = nextEmergency,
            indicators = TankCalibrationEngine.deriveHardwareIndicators(
                status = snapshot.waterStatus,
                pumpOn = nextPump,
                sensorFault = snapshot.sensorFault
            )
        )
    }

    private suspend fun sendLiveHardwareCommand(
        cmd: PumpCommand,
        type: CommandType,
        userId: String,
        settings: AppSettings
    ): Result<PumpCommand> {
        val payload = Esp32CommandPayload(
            event = "command",
            deviceId = settings.targetDeviceId,
            commandId = cmd.commandId,
            idempotencyKey = cmd.idempotencyKey,
            type = type.name,
            pumpOn = when (type) {
                CommandType.PUMP_ON -> true
                CommandType.PUMP_OFF, CommandType.EMERGENCY_STOP -> false
                else -> null
            },
            mode = when (type) {
                CommandType.SET_MODE_AUTO -> OperatingMode.AUTO.name
                CommandType.SET_MODE_MANUAL -> OperatingMode.MANUAL.name
                else -> null
            },
            emergencyStop = when (type) {
                CommandType.EMERGENCY_STOP -> true
                CommandType.CLEAR_EMERGENCY -> false
                else -> null
            },
            issuedAtMs = cmd.issuedAtMs,
            expiresAtMs = cmd.expiresAtMs,
            ttlMs = (cmd.expiresAtMs - cmd.issuedAtMs).coerceAtLeast(1000L),
            userId = userId
        )

        // 1. WebSocket Local Wi-Fi (returns SENT_LOCAL immediately, ACK updated asynchronously by WsEvent.CommandAck)
        if (settings.useWebSocketLocal && esp32Client.sendCommandOverWebSocket(payload, settings.deviceAuthSecret)) {
            val sent = cmd.copy(
                status = CommandStatus.SENT_LOCAL,
                confirmationSource = "LOCAL_WS",
                statusNote = "Dikirim via WebSocket Wi-Fi, menunggu ACK ESP32"
            )
            saveCommandLog(sent, isDemo = false)
            _lastCommand.value = sent
            _feedback.value = "Perintah ${type.label} dikirim via WebSocket (${cmd.commandId})"
            return Result.success(sent)
        }

        // 2. HTTP REST Local Wi-Fi (synchronous ACK from ESP32)
        val httpResult = esp32Client.sendCommandHttp(
            baseUrl = settings.baseHttpUrl,
            payload = payload,
            deviceAuthSecret = settings.deviceAuthSecret
        )
        if (httpResult.isSuccess) {
            val ack = httpResult.getOrThrow()
            val mappedStatus = mapAckStatus(ack)
            val confirmedAt = ack.confirmedAtMs ?: clock()
            val updated = cmd.copy(
                status = mappedStatus,
                confirmedAtMs = confirmedAt,
                confirmationSource = "LOCAL_HTTP",
                statusNote = ack.message ?: mappedStatus.label
            )
            saveCommandLog(updated, isDemo = false)
            _lastCommand.value = updated
            if (mappedStatus == CommandStatus.ACK_EXECUTED) {
                _feedback.value = "ESP32 mengonfirmasi ${type.label} (${cmd.commandId})"
                return Result.success(updated)
            } else {
                _feedback.value = updated.statusNote
                return Result.failure(IllegalStateException(updated.statusNote))
            }
        }

        // 3. Cloud Firebase RTDB Queue + Confirmation Polling
        if (settings.autoSwitchConnection && settings.firebase.isRtdbConfigured && networkMonitor.status.value.internetConnected) {
            val cloudResult = firebaseRestClient.sendCommandToRtdb(
                firebase = settings.firebase,
                payload = payload,
                deviceAuthSecret = settings.deviceAuthSecret
            )
            if (cloudResult.isSuccess) {
                val cloudCmd = cmd.copy(
                    status = CommandStatus.SENT_CLOUD,
                    confirmationSource = "CLOUD_RTDB",
                    statusNote = "Dikirim ke Firebase RTDB, menunggu konfirmasi ESP32"
                )
                saveCommandLog(cloudCmd, isDemo = false)
                _lastCommand.value = cloudCmd
                _feedback.value = "Perintah ${type.label} dikirim via Firebase RTDB (${cmd.commandId})"
                launchCloudAckPoller(cloudCmd, settings.firebase)
                return Result.success(cloudCmd)
            }
        }

        val errMsg = httpResult.exceptionOrNull()?.localizedMessage ?: "ESP32 dan Cloud tidak terjangkau"
        val failed = cmd.copy(status = CommandStatus.FAILED, statusNote = errMsg)
        saveCommandLog(failed, isDemo = false)
        _lastCommand.value = failed
        _feedback.value = "Gagal mengirim perintah: $errMsg"
        return Result.failure(IllegalStateException(errMsg))
    }

    private fun launchCloudAckPoller(cmd: PumpCommand, firebase: FirebaseSettings) {
        scope.launch {
            while (isActive) {
                delay(1000L)
                val now = clock()
                val ackRes = firebaseRestClient.fetchCommandStatusFromRtdb(firebase, cmd.commandId)
                val ack = ackRes.getOrNull()
                if (ack != null && ack.status != null && !ack.status.equals("SENT", ignoreCase = true)) {
                    applyRemoteCommandAck(ack, source = "CLOUD_RTDB")
                    break
                }
                if (now > cmd.expiresAtMs + 1500L) {
                    val existing = commandLogDao.findById(cmd.commandId)
                    if (existing != null && existing.confirmedAtMs == null) {
                        val expired = existing.copy(
                            status = CommandStatus.EXPIRED.label,
                            note = "Timeout: tidak ada konfirmasi ESP32 dalam batas TTL"
                        )
                        commandLogDao.upsertCommand(expired)
                        if (_lastCommand.value?.commandId == cmd.commandId) {
                            _lastCommand.value = cmd.copy(
                                status = CommandStatus.EXPIRED,
                                statusNote = expired.note
                            )
                        }
                        firebaseRestClient.markCommandExpiredInRtdb(firebase, cmd.commandId)
                    }
                    break
                }
            }
        }
    }

    private suspend fun saveCommandLog(cmd: PumpCommand, isDemo: Boolean) {
        commandLogDao.upsertCommand(
            CommandLogEntity(
                commandId = cmd.commandId,
                commandType = cmd.type.label,
                targetValue = cmd.targetValue,
                status = cmd.status.label,
                note = cmd.statusNote,
                issuedByEmail = cmd.issuedByEmail,
                issuedAtMs = cmd.issuedAtMs,
                expiresAtMs = cmd.expiresAtMs,
                confirmedAtMs = cmd.confirmedAtMs,
                confirmationSource = cmd.confirmationSource,
                isDemo = isDemo
            )
        )
    }

    // --- Settings, Sync, Calibration, Demo Helpers, and History Cleanup ---

    suspend fun syncLocalAndCloudNow(): Result<String> {
        val settings = settingsDataStore.settingsFlow.first()
        val net = networkMonitor.status.value
        val state = _tankState.value
        if (settings.dataSourceMode == DataSourceMode.DEMO) {
            _feedback.value = "Sinkronisasi Cloud dinonaktifkan pada DEMO MODE"
            return Result.failure(IllegalStateException("DEMO MODE terisolasi dari perangkat asli"))
        }
        var syncedLocal = false
        var syncedCloud = false
        val configPayload = Esp32ConfigSyncPayload(
            deviceId = settings.targetDeviceId,
            tankCapacityLiters = settings.tankCapacityLiters,
            lowPercent = settings.thresholds.lowPercent,
            halfPercent = settings.thresholds.halfPercent,
            highPercent = settings.thresholds.highPercent,
            maxProtectionPercent = settings.thresholds.maxProtectionPercent,
            calibration = settings.calibration
        )
        if (esp32Client.syncConfig(settings.baseHttpUrl, configPayload, settings.deviceAuthSecret).isSuccess) {
            syncedLocal = true
        }
        if (settings.firebase.isRtdbConfigured && net.internetConnected) {
            val cloudCfg = firebaseRestClient.syncConfigToRtdb(settings.firebase, configPayload).isSuccess
            val cloudSnap = if (state.lastUpdatedMs > 0L && !state.isStale) {
                firebaseRestClient.syncLocalSnapshotToRtdb(
                    firebase = settings.firebase,
                    state = state,
                    localIp = settings.esp32Host,
                    authEnabled = settings.isDeviceAuthConfigured
                ).isSuccess
            } else {
                false
            }
            syncedCloud = cloudCfg || cloudSnap
            if (syncedCloud) {
                _connectionState.value = _connectionState.value.copy(
                    cloudConnected = true,
                    lastCloudSyncMs = System.currentTimeMillis(),
                    syncStatusLabel = if (syncedLocal) "Lokal & Cloud Tersinkron" else "Cloud RTDB Tersinkron"
                )
            }
        }
        val msg = when {
            syncedLocal && syncedCloud -> "Sinkronisasi Lokal ESP32 & Firebase RTDB berhasil"
            syncedLocal -> "Sinkronisasi Lokal ESP32 berhasil (Cloud belum dikonfigurasi/offline)"
            syncedCloud -> "Sinkronisasi Firebase RTDB berhasil (ESP32 lokal tidak terjangkau)"
            else -> "Sinkronisasi gagal: ESP32 lokal dan Firebase tidak terjangkau"
        }
        _feedback.value = msg
        return if (syncedLocal || syncedCloud) Result.success(msg) else Result.failure(IllegalStateException(msg))
    }

    suspend fun setDataSourceMode(mode: DataSourceMode) {
        settingsDataStore.setDataSourceMode(mode)
        _feedback.value = if (mode == DataSourceMode.DEMO) {
            "Beralih ke DEMO MODE (data simulasi terisolasi)"
        } else {
            "Beralih ke LIVE DEVICE MODE (menghubungkan ke ESP32/Cloud)"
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
        settingsDataStore.updateLocalConnection(
            vesselName, tankName, capacityLiters, host, port, wsPort, wsPath,
            targetDeviceId, deviceAuthSecret,
            useWebSocketLocal, autoSwitchConnection, pollingIntervalMs, staleThresholdSec
        )
        _feedback.value = "Pengaturan koneksi lokal & autentikasi ESP32 disimpan"
    }

    suspend fun updateFirebaseSettings(firebase: FirebaseSettings) {
        settingsDataStore.updateFirebaseSettings(firebase)
        _feedback.value = if (firebase.isAnyConfigured) {
            "Konfigurasi Firebase disimpan"
        } else {
            "Konfigurasi Firebase dikosongkan (status: Belum Terhubung)"
        }
    }

    suspend fun testLocalEsp32Connection(
        host: String,
        port: Int,
        deviceId: String,
        deviceAuthSecret: String
    ): Result<Esp32StatusPayload> {
        val cleanHost = AppSettings.sanitizeHost(host)
        return esp32Client.fetchStatus("http://$cleanHost:${port.coerceIn(1, 65535)}/", deviceId, deviceAuthSecret)
    }

    suspend fun testFirebaseConnection(firebase: FirebaseSettings): Result<String> {
        return firebaseRestClient.testRtdbConnection(firebase)
    }

    suspend fun updateThresholds(thresholds: TankThresholds) {
        settingsDataStore.updateThresholds(thresholds)
        val settings = settingsDataStore.settingsFlow.first()
        if (settings.dataSourceMode == DataSourceMode.LIVE) {
            val payload = Esp32ConfigSyncPayload(
                deviceId = settings.targetDeviceId,
                tankCapacityLiters = settings.tankCapacityLiters,
                lowPercent = thresholds.lowPercent,
                halfPercent = thresholds.halfPercent,
                highPercent = thresholds.highPercent,
                maxProtectionPercent = thresholds.maxProtectionPercent,
                calibration = settings.calibration
            )
            esp32Client.syncConfig(settings.baseHttpUrl, payload, settings.deviceAuthSecret)
            if (settings.firebase.isRtdbConfigured) {
                firebaseRestClient.syncConfigToRtdb(settings.firebase, payload)
            }
        }
        _feedback.value = "Ambang batas level air diperbarui & disinkronkan"
    }

    suspend fun updateCalibration(calibration: TankCalibration) {
        settingsDataStore.updateCalibration(calibration)
        val settings = settingsDataStore.settingsFlow.first()
        if (settings.dataSourceMode == DataSourceMode.LIVE) {
            val payload = Esp32ConfigSyncPayload(
                deviceId = settings.targetDeviceId,
                tankCapacityLiters = settings.tankCapacityLiters,
                lowPercent = settings.thresholds.lowPercent,
                halfPercent = settings.thresholds.halfPercent,
                highPercent = settings.thresholds.highPercent,
                maxProtectionPercent = settings.thresholds.maxProtectionPercent,
                calibration = calibration
            )
            esp32Client.syncConfig(settings.baseHttpUrl, payload, settings.deviceAuthSecret)
            if (settings.firebase.isRtdbConfigured) {
                firebaseRestClient.syncConfigToRtdb(settings.firebase, payload)
            }
        }
        _feedback.value = "Kurva kalibrasi non-linear HX711/MPS20N0040D disimpan"
    }

    suspend fun demoSetLevel(percent: Float) {
        simulator.forceLevel(percent)
        _feedback.value = "[DEMO] Level simulasi diatur ke ${percent.toInt()}%"
    }

    suspend fun demoToggleSensorFault(fault: Boolean) {
        simulator.toggleSensorFault(fault)
        _feedback.value = if (fault) {
            "[DEMO] Simulasi kegagalan sensor HX711 diaktifkan"
        } else {
            "[DEMO] Sensor simulasi dipulihkan"
        }
    }

    suspend fun demoToggleStaleTest(stale: Boolean) {
        simulator.setStaleFreeze(stale)
        _feedback.value = if (stale) {
            "[DEMO] Pengiriman paket dihentikan untuk uji status STALE"
        } else {
            "[DEMO] Pengiriman paket simulasi dilanjutkan"
        }
    }

    suspend fun demoReset() {
        simulator.resetNominal()
        _feedback.value = "[DEMO] Simulasi direset ke kondisi awal"
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) =
        settingsDataStore.setNotificationsEnabled(enabled)

    suspend fun setSoundEnabled(enabled: Boolean) =
        settingsDataStore.setSoundEnabled(enabled)

    suspend fun setThemePreference(theme: ThemePreference) =
        settingsDataStore.setThemePreference(theme)

    suspend fun acknowledgeAlert(alertId: Long) = alertLogDao.acknowledgeAlert(alertId)

    suspend fun acknowledgeAllAlerts() {
        val isDemo = settingsDataStore.settingsFlow.first().dataSourceMode == DataSourceMode.DEMO
        alertLogDao.acknowledgeAll(isDemo)
    }

    suspend fun clearHistoryForCurrentMode() {
        val isDemo = settingsDataStore.settingsFlow.first().dataSourceMode == DataSourceMode.DEMO
        telemetryLogDao.clearBySource(isDemo)
        fillingSessionDao.clearBySource(isDemo)
        commandLogDao.clearBySource(isDemo)
        modeHistoryDao.clearBySource(isDemo)
        alertLogDao.clearBySource(isDemo)
        _feedback.value = if (isDemo) "Riwayat DEMO dibersihkan" else "Riwayat LIVE dibersihkan"
    }

    fun clearFeedback() {
        _feedback.value = null
    }

    fun hasNotificationPermission(): Boolean = notificationHelper.hasNotificationPermission()

    fun close() {
        streamJob?.cancel()
        scope.coroutineContext[Job]?.cancel()
    }
}
