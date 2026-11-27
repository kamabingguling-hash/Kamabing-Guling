package com.example

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.domain.DeviceAuthSigner
import com.example.data.local.AppDatabase
import com.example.data.model.AlertSeverity
import com.example.data.model.CommandStatus
import com.example.data.model.CommandType
import com.example.data.model.ConnectionModeStatus
import com.example.data.model.DataSourceMode
import com.example.data.model.Esp32CommandPayload
import com.example.data.model.OperatingMode
import com.example.data.model.TankCalibration
import com.example.data.model.TankThresholds
import com.example.data.model.WaterLevelStatus
import com.example.data.preferences.AppSettings
import com.example.data.preferences.FirebaseSettings
import com.example.data.preferences.SettingsDataStore
import com.example.data.remote.ConnectivityStatus
import com.example.data.remote.Esp32Client
import com.example.data.remote.FirebaseRestClient
import com.example.data.remote.NetworkStateProvider
import com.example.data.repository.AuthRepository
import com.example.data.repository.ShipWaterRepository
import com.example.data.simulation.ShipTankSimulator
import com.example.notifications.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

private class FakeNetworkStateProvider(
    initial: ConnectivityStatus = ConnectivityStatus(wifiConnected = true, internetConnected = true)
) : NetworkStateProvider {
    private val _status = MutableStateFlow(initial)
    override val status: StateFlow<ConnectivityStatus> = _status.asStateFlow()

    fun set(wifiConnected: Boolean, internetConnected: Boolean) {
        _status.value = ConnectivityStatus(wifiConnected = wifiConnected, internetConnected = internetConnected)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ShipWaterIntegrationTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var dsScope: CoroutineScope
    private lateinit var settingsDataStore: SettingsDataStore
    private lateinit var networkProvider: FakeNetworkStateProvider
    private lateinit var notificationHelper: NotificationHelper
    private val fakeClockMs = AtomicLong(1_770_000_000_000L)
    private val serversToClose = mutableListOf<LocalHttpWsTestServer>()
    private val reposToClose = mutableListOf<ShipWaterRepository>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dsFile = File(context.cacheDir, "test_prefs_${UUID.randomUUID()}.preferences_pb")
        val customDs = PreferenceDataStoreFactory.create(scope = dsScope) { dsFile }
        settingsDataStore = SettingsDataStore(context, customDataStore = customDs)
        networkProvider = FakeNetworkStateProvider()
        notificationHelper = NotificationHelper(context)
        fakeClockMs.set(1_770_000_000_000L)
    }

    @After
    fun tearDown() {
        reposToClose.forEach { runCatching { it.close() } }
        reposToClose.clear()
        serversToClose.forEach { runCatching { it.close() } }
        serversToClose.clear()
        db.close()
        dsScope.cancel()
    }

    private fun newRepository(
        firebaseRestClient: FirebaseRestClient = FirebaseRestClient(),
        esp32Client: Esp32Client = Esp32Client(),
        commandTtlMs: Long = 15_000L
    ): ShipWaterRepository {
        return ShipWaterRepository(
            telemetryLogDao = db.telemetryLogDao(),
            fillingSessionDao = db.pumpFillingSessionDao(),
            commandLogDao = db.commandLogDao(),
            modeHistoryDao = db.modeHistoryDao(),
            alertLogDao = db.alertLogDao(),
            settingsDataStore = settingsDataStore,
            esp32Client = esp32Client,
            firebaseRestClient = firebaseRestClient,
            networkMonitor = networkProvider,
            notificationHelper = notificationHelper,
            ioDispatcher = Dispatchers.IO,
            clock = { fakeClockMs.get() },
            commandTtlMs = commandTtlMs
        ).also { reposToClose.add(it) }
    }

    private suspend fun awaitUntil(timeoutMs: Long = 6_000L, predicate: suspend () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!predicate()) {
                delay(25L)
            }
        }
    }

    private fun statusJson(
        rawHx711: Long,
        pumpOn: Boolean,
        mode: String = "AUTO",
        sensorFault: Boolean = false,
        emergencyStop: Boolean = false,
        timestampMs: Long = System.currentTimeMillis()
    ): String {
        return JSONObject()
            .put("event", "telemetry")
            .put("deviceId", "ESP32-SHIP-01")
            .put("firmwareVersion", "v2.2.0-esp32")
            .put("uptimeSec", 120L)
            .put("rssi", -52)
            .put("rawHx711", rawHx711)
            .put("pumpOn", pumpOn)
            .put("relayPinLow", pumpOn)
            .put("mode", mode)
            .put("sensorFault", sensorFault)
            .put("emergencyStop", emergencyStop)
            .put("authVerified", true)
            .put("timestampMs", timestampMs)
            .toString()
    }

    @Test
    fun `scenario 1 and 4 - local Wi-Fi WebSocket real-time monitoring and host sanitization`() = runBlocking {
        val secret = "ShipAuthSecretKey32BytesTest0001"
        val verifiedWsAuth = AtomicBoolean(false)

        val server = LocalHttpWsTestServer(
            wsAuthValidator = { req ->
                val ok = DeviceAuthSigner.verifyHttpRequest(
                    deviceId = req.headers["x-device-id"].orEmpty(),
                    secret = secret,
                    timestampMs = req.headers["x-timestamp"]?.toLongOrNull() ?: 0L,
                    nonce = req.headers["x-nonce"].orEmpty(),
                    method = "GET",
                    path = "/ws",
                    signatureHex = req.headers["x-signature"].orEmpty()
                )
                verifiedWsAuth.set(ok)
                ok
            },
            onWsConnected = { session ->
                // Stream real-time progressive tank levels: LOW (25%) -> HALF (50%) -> HIGH (75%)
                session.sendText(statusJson(rawHx711 = 1580000L, pumpOn = true, mode = "AUTO", timestampMs = fakeClockMs.get()))
            }
        ).also { serversToClose.add(it) }

        val repo = newRepository()
        // Include accidental "http://" scheme to prove physical-phone host sanitization works
        settingsDataStore.updateLocalConnection(
            vesselName = "KM Samudra Uji",
            tankName = "Tangki Utama",
            capacityLiters = 4000f,
            host = "http://127.0.0.1/",
            port = server.port,
            wsPort = server.port,
            wsPath = "ws",
            targetDeviceId = "ESP32-SHIP-01",
            deviceAuthSecret = secret,
            useWebSocketLocal = true,
            autoSwitchConnection = false,
            pollingIntervalMs = 500L,
            staleThresholdSec = 10L
        )
        repo.setDataSourceMode(DataSourceMode.LIVE)

        awaitUntil {
            repo.connectionState.value.status == ConnectionModeStatus.LOCAL_CONNECTED &&
                repo.tankState.value.levelPercent in 24f..26f
        }

        assertTrue(verifiedWsAuth.get())
        assertFalse(repo.tankState.value.isDemo)
        assertFalse(repo.tankState.value.isStale)
        assertEquals(WaterLevelStatus.LOW, repo.tankState.value.waterStatus)
        assertTrue(repo.tankState.value.indicators.redLedOn)
        assertTrue(repo.tankState.value.indicators.relayPinLow)

        // Push a real-time WebSocket update to 50% (HALF) and verify live telemetry update
        server.wsSessions.first().sendText(
            statusJson(rawHx711 = 2490000L, pumpOn = true, mode = "AUTO", timestampMs = fakeClockMs.get() + 100L)
        )
        awaitUntil { repo.tankState.value.waterStatus == WaterLevelStatus.HALF }

        assertEquals(50f, repo.tankState.value.levelPercent, 0.5f)
        assertEquals(2000f, repo.tankState.value.volumeLiters, 20f)
        assertTrue(repo.tankState.value.indicators.yellowLedOn)

        val liveLogs = repo.telemetryHistoryFlow.first()
        assertTrue(liveLogs.isNotEmpty())
        assertTrue(liveLogs.all { !it.isDemo })
    }

    @Test
    fun `scenario 2 and 12 - Firebase Auth REST, RTDB telemetry, commands, Firestore archiving, and local auth`() = runBlocking {
        val rtdbStore = ConcurrentHashMap<String, String>()
        val firestoreDocs = ConcurrentHashMap<String, String>()
        val authHeaderSeen = AtomicReference<String?>(null)

        val server = LocalHttpWsTestServer(
            httpHandler = { req ->
                when {
                    req.path == "/v1/accounts:signUp" -> HttpTestResponse(
                        body = """{"localId":"fb-uid-1","email":"chief@ship.id","displayName":"Kapten Uji","idToken":"tok-abc"}"""
                    )
                    req.path == "/v1/accounts:signInWithPassword" -> HttpTestResponse(
                        body = """{"localId":"fb-uid-1","email":"chief@ship.id","displayName":"Kapten Uji","idToken":"tok-xyz"}"""
                    )
                    req.path.endsWith("/.json") && req.method == "GET" -> {
                        val body = rtdbStore["root"] ?: "null"
                        HttpTestResponse(body = body)
                    }
                    req.path.endsWith("/.json") && req.method == "PATCH" -> {
                        rtdbStore["root"] = req.body
                        HttpTestResponse(body = req.body)
                    }
                    req.path.startsWith("/commands/") && req.method == "PUT" -> {
                        val id = req.path.removePrefix("/commands/").removeSuffix(".json")
                        rtdbStore["cmd:$id"] = req.body
                        HttpTestResponse(body = req.body)
                    }
                    req.path.startsWith("/commands/") && req.method == "GET" -> {
                        val id = req.path.removePrefix("/commands/").removeSuffix(".json")
                        HttpTestResponse(body = rtdbStore["cmd:$id"] ?: "null")
                    }
                    req.path.startsWith("/v1/projects/") -> {
                        authHeaderSeen.set(req.headers["authorization"])
                        firestoreDocs[req.path] = req.body
                        HttpTestResponse(body = req.body)
                    }
                    else -> HttpTestResponse(statusCode = 404, body = "{}")
                }
            }
        ).also { serversToClose.add(it) }

        val firebaseClient = FirebaseRestClient(
            identityToolkitBaseUrl = server.baseUrl,
            firestoreBaseUrl = server.baseUrl
        )
        val unconfiguredFb = FirebaseSettings()
        assertTrue(firebaseClient.fetchRtdbTelemetry(unconfiguredFb).isFailure)
        assertTrue(firebaseClient.signInWithEmailPassword("", "a@b.id", "123456").isFailure)

        // Test local operator AuthRepository first (Register, Duplicate reject, Wrong password, Valid login, Logout)
        val authRepo = AuthRepository(db.operatorDao(), settingsDataStore, firebaseClient)
        assertTrue(authRepo.register("Eng Budi", "budi@ship.id", "Marine2026!", "Chief Engineer").isSuccess)
        assertTrue(authRepo.register("Eng Budi 2", "budi@ship.id", "Marine2026!", "Chief Engineer").isFailure)
        authRepo.logout()
        assertNull(authRepo.currentUserFlow.first())
        assertTrue(authRepo.login("budi@ship.id", "WrongPass99").isFailure)
        assertTrue(authRepo.login("budi@ship.id", "Marine2026!").isSuccess)
        authRepo.logout()

        // Test Firebase Auth REST + RTDB + Firestore archiving when Firebase Settings are configured
        val fbCfg = FirebaseSettings(
            rtdbUrl = server.baseUrl.removeSuffix("/"),
            projectId = "ship-water-test",
            webApiKey = "AIzaTestWebKeyPlaceholder"
        )
        settingsDataStore.updateFirebaseSettings(fbCfg)

        val regFb = authRepo.register("Kapten Uji", "chief@ship.id", "Marine2026!", "Captain")
        assertTrue(regFb.isSuccess)
        assertEquals("Firebase Auth", regFb.getOrNull()?.authProvider)

        rtdbStore["root"] = """
            {
              "device": {"deviceId":"ESP32-SHIP-01","firmwareVersion":"v2.2.0-esp32","uptimeSec":400,"rssi":-58,"authEnabled":true},
              "tank": {"levelPercent":62.0,"pressureKpa":12.8,"rawHx711":3000000,"waterStatus":"HIGH","sensorFault":false,"updatedAtMs":${fakeClockMs.get()}},
              "pump": {"isOn":true,"mode":"MANUAL","emergencyStop":false}
            }
        """.trimIndent()

        val telemetryRes = firebaseClient.fetchRtdbTelemetry(fbCfg)
        assertTrue(telemetryRes.isSuccess)
        assertEquals(3000000L, telemetryRes.getOrThrow().rawHx711)
        assertTrue(telemetryRes.getOrThrow().pumpOn)

        val cmdPayload = Esp32CommandPayload(
            deviceId = "ESP32-SHIP-01",
            commandId = "cmd-fb-1",
            idempotencyKey = "k-1",
            type = "PUMP_OFF",
            pumpOn = false,
            issuedAtMs = fakeClockMs.get(),
            expiresAtMs = fakeClockMs.get() + 15_000L,
            userId = "fb-uid-1"
        )
        assertTrue(firebaseClient.sendCommandToRtdb(fbCfg, cmdPayload, "SecretKey").isSuccess)
        assertNotNull(rtdbStore["cmd:cmd-fb-1"])

        val fsRes = firebaseClient.archiveHistoryToFirestore(
            firebase = fbCfg,
            collection = "history",
            documentId = "tel_1",
            fields = mapOf("levelPercent" to 62.0f, "pumpOn" to true)
        )
        assertTrue(fsRes.isSuccess)
        assertEquals("Bearer tok-abc", authHeaderSeen.get())
        assertTrue(firestoreDocs.keys.any { it.endsWith("/documents/history/tel_1") })
    }

    @Test
    fun `scenario 3 and 8 - automatic failover local to cloud and immediate stale snapshot detection`() = runBlocking {
        val localAlive = AtomicBoolean(true)
        val cloudSnapshotAgeMs = AtomicLong(0L)

        val server = LocalHttpWsTestServer(
            httpHandler = { req ->
                when {
                    req.path == "/api/status" -> {
                        if (localAlive.get()) {
                            HttpTestResponse(body = statusJson(rawHx711 = 2490000L, pumpOn = false, mode = "MANUAL", timestampMs = fakeClockMs.get()))
                        } else {
                            HttpTestResponse(statusCode = 503, statusText = "Unavailable", body = """{"error":"offline"}""")
                        }
                    }
                    req.path == "/rtdb/.json" && req.method == "PATCH" -> HttpTestResponse(body = req.body)
                    req.path == "/rtdb/.json" && req.method == "GET" -> {
                        val ts = fakeClockMs.get() - cloudSnapshotAgeMs.get()
                        HttpTestResponse(
                            body = """
                                {
                                  "device": {"deviceId":"ESP32-SHIP-01","firmwareVersion":"v2.2.0-esp32"},
                                  "tank": {"levelPercent":75.0,"pressureKpa":16.9,"rawHx711":3620000,"waterStatus":"HIGH","sensorFault":false,"updatedAtMs":$ts},
                                  "pump": {"isOn":true,"mode":"AUTO","emergencyStop":false}
                                }
                            """.trimIndent()
                        )
                    }
                    else -> HttpTestResponse(statusCode = 404)
                }
            }
        ).also { serversToClose.add(it) }

        val fbClient = FirebaseRestClient(server.baseUrl, server.baseUrl)
        val repo = newRepository(firebaseRestClient = fbClient)

        settingsDataStore.updateFirebaseSettings(
            FirebaseSettings(rtdbUrl = "${server.baseUrl}rtdb")
        )
        settingsDataStore.updateLocalConnection(
            vesselName = "KM Failover",
            tankName = "Tangki 1",
            capacityLiters = 5000f,
            host = "127.0.0.1",
            port = server.port,
            wsPort = server.port,
            wsPath = "/ws",
            targetDeviceId = "ESP32-SHIP-01",
            deviceAuthSecret = "",
            useWebSocketLocal = false,
            autoSwitchConnection = true,
            pollingIntervalMs = 500L,
            staleThresholdSec = 5L
        )
        repo.setDataSourceMode(DataSourceMode.LIVE)

        awaitUntil {
            repo.connectionState.value.status == ConnectionModeStatus.LOCAL_CONNECTED &&
                !repo.tankState.value.isDemo &&
                repo.tankState.value.lastUpdatedMs > 0L
        }
        assertEquals(50f, repo.tankState.value.levelPercent, 0.5f)
        assertFalse(repo.tankState.value.isStale)

        // Local ESP32 disconnects -> auto-switch seamlessly to CLOUD_CONNECTED via Firebase RTDB
        localAlive.set(false)
        awaitUntil {
            repo.connectionState.value.status == ConnectionModeStatus.CLOUD_CONNECTED &&
                repo.tankState.value.levelPercent in 74f..76f
        }
        assertFalse(repo.connectionState.value.esp32LocalConnected)
        assertTrue(repo.connectionState.value.cloudConnected)
        assertFalse(repo.tankState.value.isStale)

        // Now Cloud RTDB only holds an OLD snapshot (60 seconds old > 5s staleThresholdSec) -> MUST immediately flag stale!
        cloudSnapshotAgeMs.set(60_000L)
        awaitUntil { repo.tankState.value.isStale }
        assertTrue(repo.tankState.value.isStale)

        // Disable Firebase & check pure ESP32_OFFLINE + watchdog stale transition
        settingsDataStore.updateFirebaseSettings(FirebaseSettings())
        awaitUntil { repo.connectionState.value.status == ConnectionModeStatus.ESP32_OFFLINE }
    }

    @Test
    fun `scenario 5, 6, 7 and 9 - manual pump control, auto mode hysteresis, EMPTY-HALF-FULL LEDs, and offline Wi-Fi control`() = runBlocking {
        // Shipboard scenario: Internet is DISCONNECTED (false), local ship Wi-Fi is CONNECTED (true)
        networkProvider.set(wifiConnected = true, internetConnected = false)

        val currentPump = AtomicBoolean(false)
        val currentMode = AtomicReference("MANUAL")
        val currentRaw = AtomicLong(835000L) // Start EMPTY

        val server = LocalHttpWsTestServer(
            httpHandler = { req ->
                when (req.path) {
                    "/api/status" -> HttpTestResponse(
                        body = statusJson(
                            rawHx711 = currentRaw.get(),
                            pumpOn = currentPump.get(),
                            mode = currentMode.get(),
                            timestampMs = fakeClockMs.get()
                        )
                    )
                    "/api/command" -> {
                        val json = JSONObject(req.body)
                        val cmdId = json.getString("commandId")
                        val type = json.getString("type")
                        when (type) {
                            "PUMP_ON" -> currentPump.set(true)
                            "PUMP_OFF" -> currentPump.set(false)
                            "SET_MODE_AUTO" -> currentMode.set("AUTO")
                            "SET_MODE_MANUAL" -> currentMode.set("MANUAL")
                        }
                        HttpTestResponse(
                            body = JSONObject()
                                .put("event", "ack")
                                .put("success", true)
                                .put("deviceId", "ESP32-SHIP-01")
                                .put("commandId", cmdId)
                                .put("status", "ACK_EXECUTED")
                                .put("message", "Dijalankan ESP32")
                                .put("pumpOn", currentPump.get())
                                .put("relayPinLow", currentPump.get())
                                .put("mode", currentMode.get())
                                .put("confirmedAtMs", fakeClockMs.get())
                                .toString()
                        )
                    }
                    else -> HttpTestResponse(statusCode = 404)
                }
            }
        ).also { serversToClose.add(it) }

        val repo = newRepository()
        settingsDataStore.updateLocalConnection(
            vesselName = "KM Offline Wi-Fi",
            tankName = "Tangki Buritan",
            capacityLiters = 5000f,
            host = "127.0.0.1",
            port = server.port,
            wsPort = server.port,
            wsPath = "/ws",
            targetDeviceId = "ESP32-SHIP-01",
            deviceAuthSecret = "",
            useWebSocketLocal = false,
            autoSwitchConnection = true,
            pollingIntervalMs = 500L,
            staleThresholdSec = 12L
        )
        repo.setDataSourceMode(DataSourceMode.LIVE)

        // EMPTY tank (0%), no internet, local Wi-Fi active
        awaitUntil {
            repo.connectionState.value.status == ConnectionModeStatus.LOCAL_CONNECTED &&
                repo.tankState.value.waterStatus == WaterLevelStatus.EMPTY &&
                repo.tankState.value.operatingMode == OperatingMode.MANUAL
        }
        assertFalse(repo.connectionState.value.internetAvailable)
        assertTrue(repo.tankState.value.indicators.redLedOn)
        assertFalse(repo.tankState.value.indicators.relayPinLow)

        // Manual PUMP_ON works over local Wi-Fi even with zero internet
        val onRes = repo.sendPumpCommand(CommandType.PUMP_ON, "chief@ship.id", "uid-1")
        assertTrue(onRes.isSuccess)
        assertEquals(CommandStatus.ACK_EXECUTED, onRes.getOrNull()?.status)
        assertEquals("LOCAL_HTTP", onRes.getOrNull()?.confirmationSource)

        // Advance tank to HALF (50%) while pump is ON -> Yellow LED ON, Active-Low Relay LOW
        currentRaw.set(2490000L)
        awaitUntil { repo.tankState.value.waterStatus == WaterLevelStatus.HALF && repo.tankState.value.pumpOn }
        assertTrue(repo.tankState.value.indicators.yellowLedOn)
        assertTrue(repo.tankState.value.indicators.relayPinLow)

        // Advance tank to FULL (100%) -> Green LED ON, Active-Low Relay forced HIGH (pump OFF), manual PUMP_ON blocked
        currentRaw.set(4980000L)
        awaitUntil { repo.tankState.value.waterStatus == WaterLevelStatus.FULL && !repo.tankState.value.pumpOn }
        assertTrue(repo.tankState.value.indicators.greenLedOn)
        assertFalse(repo.tankState.value.indicators.relayPinLow)

        fakeClockMs.addAndGet(2_000L)
        val blockedAtFull = repo.sendPumpCommand(CommandType.PUMP_ON, "chief@ship.id", "uid-1")
        assertTrue(blockedAtFull.isFailure)
        assertEquals(CommandStatus.REJECTED_SAFETY, repo.lastCommand.value?.status)

        // Test AUTO mode blocks manual PUMP_ON and simulator runs autonomous hysteresis offline
        currentRaw.set(2490000L) // back to 50%
        currentPump.set(false)
        awaitUntil { repo.tankState.value.waterStatus == WaterLevelStatus.HALF }
        fakeClockMs.addAndGet(2_000L)
        assertTrue(repo.sendPumpCommand(CommandType.SET_MODE_AUTO, "chief@ship.id", "uid-1").isSuccess)
        awaitUntil { repo.tankState.value.operatingMode == OperatingMode.AUTO }

        fakeClockMs.addAndGet(2_000L)
        val blockedInAuto = repo.sendPumpCommand(CommandType.PUMP_ON, "chief@ship.id", "uid-1")
        assertTrue(blockedInAuto.isFailure)

        // Autonomous ESP32 hysteresis verification: ON <= 25%, stays ON at 50%, OFF >= 85%
        val sim = ShipTankSimulator()
        val thresh = TankThresholds(lowPercent = 25f, highPercent = 85f, maxProtectionPercent = 95f)
        val cal = TankCalibration()
        sim.setMode(OperatingMode.AUTO)
        sim.forceLevel(18f)
        val lowStep = sim.step(1f, 5000f, thresh, cal)!!
        assertTrue(lowStep.pumpOn)
        sim.forceLevel(88f)
        val highStep = sim.step(1f, 5000f, thresh, cal)!!
        assertFalse(highStep.pumpOn)

        // Disconnect both Wi-Fi and Internet and kill ESP32 -> INTERNET_DISCONNECTED
        server.close()
        networkProvider.set(wifiConnected = false, internetConnected = false)
        awaitUntil { repo.connectionState.value.status == ConnectionModeStatus.INTERNET_DISCONNECTED }
    }

    @Test
    fun `scenario 10 - sensor fault forces pump OFF, activates Red LED, blocks PUMP ON, and logs fault alert`() = runBlocking {
        val server = LocalHttpWsTestServer(
            httpHandler = { req ->
                when (req.path) {
                    "/api/status" -> HttpTestResponse(
                        // Even if a faulty ESP32 packet says pumpOn=true while HX711 is 8388607 (rail saturation),
                        // Android safety layer MUST clamp safePumpOn=false and lock controls!
                        body = statusJson(
                            rawHx711 = 8388607L,
                            pumpOn = true,
                            mode = "MANUAL",
                            sensorFault = false,
                            timestampMs = fakeClockMs.get()
                        )
                    )
                    else -> HttpTestResponse(statusCode = 404)
                }
            }
        ).also { serversToClose.add(it) }

        val repo = newRepository()
        settingsDataStore.updateLocalConnection(
            vesselName = "KM Fault Test",
            tankName = "Tangki 1",
            capacityLiters = 5000f,
            host = "127.0.0.1",
            port = server.port,
            wsPort = server.port,
            wsPath = "/ws",
            targetDeviceId = "ESP32-SHIP-01",
            deviceAuthSecret = "",
            useWebSocketLocal = false,
            autoSwitchConnection = false,
            pollingIntervalMs = 500L,
            staleThresholdSec = 10L
        )
        repo.setDataSourceMode(DataSourceMode.LIVE)

        awaitUntil { repo.tankState.value.sensorFault }

        assertFalse(repo.tankState.value.pumpOn)
        assertFalse(repo.tankState.value.indicators.relayPinLow)
        assertTrue(repo.tankState.value.indicators.redLedOn)

        val cmdRes = repo.sendPumpCommand(CommandType.PUMP_ON, "eng@ship.id", "u1")
        assertTrue(cmdRes.isFailure)
        assertEquals(CommandStatus.REJECTED_SAFETY, repo.lastCommand.value?.status)

        val alerts = repo.alertLogsFlow.first()
        assertTrue(alerts.any { it.severity == AlertSeverity.SENSOR_FAULT.name && !it.isDemo })

        // Verify stale watchdog when ESP32 stops responding
        server.close()
        fakeClockMs.addAndGet(15_000L)
        repo.checkStaleStateNow()
        assertTrue(repo.tankState.value.isStale)
    }

    @Test
    fun `scenario 11 and 12 - expired commands, 401 HMAC rejection, duplicate block, and DEMO vs LIVE isolation`() = runBlocking {
        val correctSecret = "TopSecretVesselKey1234567890ABCD"
        val rtdbCommands = ConcurrentHashMap<String, String>()

        val server = LocalHttpWsTestServer(
            httpHandler = { req ->
                when {
                    req.path == "/api/status" -> {
                        val ok = DeviceAuthSigner.verifyHttpRequest(
                            deviceId = req.headers["x-device-id"].orEmpty(),
                            secret = correctSecret,
                            timestampMs = req.headers["x-timestamp"]?.toLongOrNull() ?: 0L,
                            nonce = req.headers["x-nonce"].orEmpty(),
                            method = "GET",
                            path = "/api/status",
                            signatureHex = req.headers["x-signature"].orEmpty()
                        )
                        if (!ok) {
                            HttpTestResponse(401, "Unauthorized", """{"success":false,"status":"AUTH_FAILED","message":"Signature invalid"}""")
                        } else {
                            HttpTestResponse(body = statusJson(rawHx711 = 1580000L, pumpOn = false, mode = "MANUAL", timestampMs = fakeClockMs.get()))
                        }
                    }
                    req.path == "/api/command" -> {
                        val json = JSONObject(req.body)
                        val cmdId = json.getString("commandId")
                        val ok = DeviceAuthSigner.verifyHttpRequest(
                            deviceId = req.headers["x-device-id"].orEmpty(),
                            secret = correctSecret,
                            timestampMs = req.headers["x-timestamp"]?.toLongOrNull() ?: 0L,
                            nonce = req.headers["x-nonce"].orEmpty(),
                            method = "POST",
                            path = "/api/command",
                            signatureHex = req.headers["x-signature"].orEmpty()
                        )
                        if (!ok) {
                            HttpTestResponse(401, "Unauthorized", """{"event":"ack","success":false,"commandId":"$cmdId","status":"AUTH_FAILED","message":"HMAC salah"}""")
                        } else {
                            HttpTestResponse(410, "Gone", """{"event":"ack","success":false,"commandId":"$cmdId","status":"EXPIRED","message":"Perintah kedaluwarsa di ESP32"}""")
                        }
                    }
                    req.path.startsWith("/rtdb/commands/") && req.method == "PUT" -> {
                        val id = req.path.removePrefix("/rtdb/commands/").removeSuffix(".json")
                        rtdbCommands[id] = req.body
                        HttpTestResponse(body = req.body)
                    }
                    req.path.startsWith("/rtdb/commands/") && req.method == "GET" -> {
                        val id = req.path.removePrefix("/rtdb/commands/").removeSuffix(".json")
                        HttpTestResponse(body = rtdbCommands[id] ?: "null")
                    }
                    req.path.startsWith("/rtdb/commands/") && req.method == "PATCH" -> {
                        val id = req.path.removePrefix("/rtdb/commands/").removeSuffix(".json")
                        val patch = JSONObject(req.body)
                        val existing = JSONObject(rtdbCommands[id] ?: "{}")
                        patch.keys().forEach { k -> existing.put(k, patch.get(k)) }
                        rtdbCommands[id] = existing.toString()
                        HttpTestResponse(body = existing.toString())
                    }
                    else -> HttpTestResponse(404)
                }
            }
        ).also { serversToClose.add(it) }

        val fbClient = FirebaseRestClient(server.baseUrl, server.baseUrl)
        val repo = newRepository(firebaseRestClient = fbClient, commandTtlMs = 2_000L)

        // Ensure DEMO mode runs and populates DEMO history first
        settingsDataStore.updateLocalConnection(
            vesselName = "KM Security",
            tankName = "Tangki 1",
            capacityLiters = 5000f,
            host = "127.0.0.1",
            port = server.port,
            wsPort = server.port,
            wsPath = "/ws",
            targetDeviceId = "ESP32-SHIP-01",
            deviceAuthSecret = "WRONG_SECRET_KEY",
            useWebSocketLocal = false,
            autoSwitchConnection = true,
            pollingIntervalMs = 500L,
            staleThresholdSec = 10L
        )
        repo.setDataSourceMode(DataSourceMode.DEMO)
        awaitUntil { repo.tankState.value.isDemo && repo.tankState.value.lastUpdatedMs > 0L }

        // Switch to LIVE with WRONG secret -> telemetry from ESP32 rejected (401), DEMO values purged immediately
        repo.setDataSourceMode(DataSourceMode.LIVE)
        awaitUntil { !repo.tankState.value.isDemo }
        assertEquals(0f, repo.tankState.value.levelPercent, 0.01f)
        assertTrue(repo.tankState.value.isStale)

        val badSecretTest = repo.testLocalEsp32Connection("127.0.0.1", server.port, "ESP32-SHIP-01", "WRONG_SECRET_KEY")
        assertTrue(badSecretTest.isFailure)
        assertTrue(badSecretTest.exceptionOrNull()?.message?.contains("401") == true)

        // Update to CORRECT secret -> connects and receives MANUAL state
        settingsDataStore.updateLocalConnection(
            vesselName = "KM Security",
            tankName = "Tangki 1",
            capacityLiters = 5000f,
            host = "127.0.0.1",
            port = server.port,
            wsPort = server.port,
            wsPath = "/ws",
            targetDeviceId = "ESP32-SHIP-01",
            deviceAuthSecret = correctSecret,
            useWebSocketLocal = false,
            autoSwitchConnection = true,
            pollingIntervalMs = 500L,
            staleThresholdSec = 10L
        )
        awaitUntil {
            repo.connectionState.value.status == ConnectionModeStatus.LOCAL_CONNECTED &&
                repo.tankState.value.operatingMode == OperatingMode.MANUAL
        }

        // Send PUMP_ON -> ESP32 returns 410 EXPIRED -> marked EXPIRED
        val expiredHttpRes = repo.sendPumpCommand(CommandType.PUMP_ON, "chief@ship.id", "u1")
        assertTrue(expiredHttpRes.isFailure)
        assertEquals(CommandStatus.EXPIRED, repo.lastCommand.value?.status)

        // Rapid duplicate within debounce window -> blocked as DUPLICATE_BLOCKED
        val dupRes = repo.sendPumpCommand(CommandType.PUMP_ON, "chief@ship.id", "u1")
        assertTrue(dupRes.isFailure)
        assertEquals(CommandStatus.DUPLICATE_BLOCKED, repo.lastCommand.value?.status)

        // Test Cloud RTDB command expiration when ESP32 fails to ACK before TTL + 1500ms
        server.close() // Local HTTP unreachable now, will fall back to RTDB
        // Re-open minimal RTDB-only server for cloud command timeout test
        val rtdbOnlyServer = LocalHttpWsTestServer(
            httpHandler = { req ->
                when {
                    req.path.startsWith("/rtdb/commands/") && req.method == "PUT" -> {
                        val id = req.path.removePrefix("/rtdb/commands/").removeSuffix(".json")
                        rtdbCommands[id] = req.body
                        HttpTestResponse(body = req.body)
                    }
                    req.path.startsWith("/rtdb/commands/") && req.method == "GET" -> {
                        val id = req.path.removePrefix("/rtdb/commands/").removeSuffix(".json")
                        HttpTestResponse(body = rtdbCommands[id] ?: "null")
                    }
                    req.path.startsWith("/rtdb/commands/") && req.method == "PATCH" -> {
                        val id = req.path.removePrefix("/rtdb/commands/").removeSuffix(".json")
                        val patch = JSONObject(req.body)
                        val existing = JSONObject(rtdbCommands[id] ?: "{}")
                        patch.keys().forEach { k -> existing.put(k, patch.get(k)) }
                        rtdbCommands[id] = existing.toString()
                        HttpTestResponse(body = existing.toString())
                    }
                    else -> HttpTestResponse(statusCode = 404)
                }
            }
        ).also { serversToClose.add(it) }

        val fbClient2 = FirebaseRestClient(rtdbOnlyServer.baseUrl, rtdbOnlyServer.baseUrl)
        val repo2 = newRepository(firebaseRestClient = fbClient2, commandTtlMs = 2_000L)
        settingsDataStore.updateFirebaseSettings(FirebaseSettings(rtdbUrl = "${rtdbOnlyServer.baseUrl}rtdb"))
        settingsDataStore.updateLocalConnection(
            vesselName = "KM Cloud Timeout",
            tankName = "Tangki 1",
            capacityLiters = 5000f,
            host = "127.0.0.1",
            port = 1, // closed port -> falls back to RTDB queue
            wsPort = 1,
            wsPath = "/ws",
            targetDeviceId = "ESP32-SHIP-01",
            deviceAuthSecret = correctSecret,
            useWebSocketLocal = false,
            autoSwitchConnection = true,
            pollingIntervalMs = 5000L,
            staleThresholdSec = 10L
        )
        repo2.setDataSourceMode(DataSourceMode.LIVE)
        awaitUntil { !repo2.tankState.value.isDemo }

        val cloudCmdRes = repo2.sendPumpCommand(CommandType.SET_MODE_MANUAL, "chief@ship.id", "u1")
        assertTrue(cloudCmdRes.isSuccess)
        val cmdId = cloudCmdRes.getOrThrow().commandId
        assertEquals(CommandStatus.SENT_CLOUD, cloudCmdRes.getOrThrow().status)

        // Advance clock past TTL (2000ms) + 1500ms grace -> poller marks command EXPIRED in DB and RTDB
        fakeClockMs.addAndGet(5_000L)
        awaitUntil(timeoutMs = 4_000L) {
            repo2.lastCommand.value?.commandId == cmdId &&
                repo2.lastCommand.value?.status == CommandStatus.EXPIRED
        }
        val patchedJson = JSONObject(rtdbCommands[cmdId] ?: "{}")
        assertEquals("EXPIRED", patchedJson.optString("status"))
    }

    @Test
    fun `scenario 13 - dropping below 20 percent triggers critical alert and notification even after LOW alert`() = runBlocking {
        org.robolectric.Shadows.shadowOf(context as android.app.Application)
            .grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)

        val cal = TankCalibration()
        val rawAt23 = com.example.data.domain.TankCalibrationEngine.estimateRawAndPressureForLevel(23f, cal).first
        val rawAt18 = com.example.data.domain.TankCalibrationEngine.estimateRawAndPressureForLevel(18f, cal).first
        val currentRaw = AtomicLong(rawAt23)

        val server = LocalHttpWsTestServer(
            httpHandler = { req ->
                when (req.path) {
                    "/api/status" -> HttpTestResponse(
                        body = statusJson(
                            rawHx711 = currentRaw.get(),
                            pumpOn = true,
                            mode = "AUTO",
                            timestampMs = fakeClockMs.get()
                        )
                    )
                    else -> HttpTestResponse(statusCode = 404)
                }
            }
        ).also { serversToClose.add(it) }

        val repo = newRepository()
        settingsDataStore.updateLocalConnection(
            vesselName = "KM Threshold Watch",
            tankName = "Tangki 1",
            capacityLiters = 5000f,
            host = "127.0.0.1",
            port = server.port,
            wsPort = server.port,
            wsPath = "/ws",
            targetDeviceId = "ESP32-SHIP-01",
            deviceAuthSecret = "",
            useWebSocketLocal = false,
            autoSwitchConnection = false,
            pollingIntervalMs = 300L,
            staleThresholdSec = 10L
        )
        repo.setDataSourceMode(DataSourceMode.LIVE)

        // Ensure no false < 20% alert exists before telemetry arrives
        assertTrue(repo.alertLogsFlow.first().isEmpty())

        // Wait for 23% LOW alert first (23% is <= 25% lowPercent, but >= 20%)
        awaitUntil {
            repo.tankState.value.levelPercent in 22f..24f &&
                repo.alertLogsFlow.first().any { it.title.contains("AIR TANGKI RENDAH") }
        }
        assertFalse(repo.alertLogsFlow.first().any { it.title.contains("DI BAWAH 20%") })

        // Now drop tank level below 20% (18%) -> must trigger CRITICAL_BELOW_20 alert + notification immediately
        currentRaw.set(rawAt18)
        awaitUntil {
            repo.tankState.value.levelPercent < 20f &&
                repo.alertLogsFlow.first().any { it.title.contains("DI BAWAH 20%") }
        }

        val below20Alert = repo.alertLogsFlow.first().first { it.title.contains("DI BAWAH 20%") }
        assertEquals(AlertSeverity.CRITICAL_LOW.name, below20Alert.severity)

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        val posted = org.robolectric.Shadows.shadowOf(nm).allNotifications
        assertTrue(
            posted.any { n ->
                val title = n.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString().orEmpty()
                title.contains("DI BAWAH 20%")
            }
        )
    }
}

