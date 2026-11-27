package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Schema
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.domain.DeviceAuthSigner
import com.example.data.model.AuthUser
import com.example.data.model.CalibrationPoint
import com.example.data.model.DataSourceMode
import com.example.data.model.GpioPinMap
import com.example.data.model.TankCalibration
import com.example.data.model.TankThresholds
import com.example.data.model.ThemePreference
import com.example.data.preferences.FirebaseSettings
import com.example.ui.ConnectionTestStatus
import com.example.ui.ShipMonitorUiState
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalMaritimeColors
import java.util.Locale

@Composable
fun SettingsScreen(
    uiState: ShipMonitorUiState,
    currentUser: AuthUser?,
    localTestStatus: ConnectionTestStatus,
    firebaseTestStatus: ConnectionTestStatus,
    onSetDataSourceMode: (DataSourceMode) -> Unit,
    onSaveLocalConnection: (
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
    ) -> Unit,
    onTestLocalConnection: (String, Int, String, String) -> Unit,
    onSaveFirebase: (FirebaseSettings) -> Unit,
    onTestFirebase: (FirebaseSettings) -> Unit,
    onSyncNow: () -> Unit,
    onSaveThresholds: (TankThresholds) -> Unit,
    onSaveCalibration: (TankCalibration) -> Unit,
    onSetNotifications: (Boolean) -> Unit,
    onSetSound: (Boolean) -> Unit,
    onSelectTheme: (ThemePreference) -> Unit,
    onLogout: () -> Unit
) {
    val settings = uiState.settings
    val tank = uiState.tankState
    val maritime = LocalMaritimeColors.current

    var vesselName by remember(settings.vesselName) { mutableStateOf(settings.vesselName) }
    var tankName by remember(settings.tankName) { mutableStateOf(settings.tankName) }
    var capacityText by remember(settings.tankCapacityLiters) { mutableStateOf(settings.tankCapacityLiters.toInt().toString()) }
    var esp32Host by remember(settings.esp32Host) { mutableStateOf(settings.esp32Host) }
    var esp32Port by remember(settings.esp32Port) { mutableStateOf(settings.esp32Port.toString()) }
    var esp32WsPort by remember(settings.esp32WsPort) { mutableStateOf(settings.esp32WsPort.toString()) }
    var wsPath by remember(settings.wsPath) { mutableStateOf(settings.wsPath) }
    var targetDeviceId by remember(settings.targetDeviceId) { mutableStateOf(settings.targetDeviceId) }
    var deviceAuthSecret by remember(settings.deviceAuthSecret) { mutableStateOf(settings.deviceAuthSecret) }
    var useWs by remember(settings.useWebSocketLocal) { mutableStateOf(settings.useWebSocketLocal) }
    var autoSwitch by remember(settings.autoSwitchConnection) { mutableStateOf(settings.autoSwitchConnection) }
    var pollingMs by remember(settings.pollingIntervalMs) { mutableStateOf(settings.pollingIntervalMs.toString()) }
    var staleSec by remember(settings.staleThresholdSec) { mutableStateOf(settings.staleThresholdSec.toString()) }

    var rtdbUrl by remember(settings.firebase.rtdbUrl) { mutableStateOf(settings.firebase.rtdbUrl) }
    var fbProjectId by remember(settings.firebase.projectId) { mutableStateOf(settings.firebase.projectId) }
    var fbDbId by remember(settings.firebase.firestoreDatabaseId) { mutableStateOf(settings.firebase.firestoreDatabaseId) }
    var fbWebApiKey by remember(settings.firebase.webApiKey) { mutableStateOf(settings.firebase.webApiKey) }

    var lowPct by remember(settings.thresholds.lowPercent) { mutableFloatStateOf(settings.thresholds.lowPercent) }
    var halfPct by remember(settings.thresholds.halfPercent) { mutableFloatStateOf(settings.thresholds.halfPercent) }
    var highPct by remember(settings.thresholds.highPercent) { mutableFloatStateOf(settings.thresholds.highPercent) }
    var maxProtPct by remember(settings.thresholds.maxProtectionPercent) { mutableFloatStateOf(settings.thresholds.maxProtectionPercent) }

    var calibrationPoints by remember(settings.calibration.points) { mutableStateOf(settings.calibration.points) }
    var showSchemaDialog by remember { mutableStateOf(false) }
    var showLogoutConfirm by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 840.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Pengaturan Sistem & Kalibrasi",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )

            // 1. User Information & Logout
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Informasi Pengguna", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    Text("Nama: ${currentUser?.name ?: "-"} (${currentUser?.role ?: "-"})", style = MaterialTheme.typography.bodyMedium)
                    Text("Email: ${currentUser?.email ?: "-"}", style = MaterialTheme.typography.bodySmall)
                    Text("Autentikasi: ${currentUser?.authProvider ?: "Belum masuk"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    OutlinedButton(
                        onClick = { showLogoutConfirm = true },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = maritime.critical),
                        modifier = Modifier.fillMaxWidth().testTag("btn_logout")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Keluar (Logout)")
                    }
                }
            }

            // 2. DEMO vs LIVE Device Mode
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Sumber Data Telemetry", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.dataSourceMode == DataSourceMode.DEMO,
                            onClick = { onSetDataSourceMode(DataSourceMode.DEMO) },
                            label = { Text("DEMO MODE") },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = settings.dataSourceMode == DataSourceMode.LIVE,
                            onClick = { onSetDataSourceMode(DataSourceMode.LIVE) },
                            label = { Text("LIVE DEVICE MODE") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text(
                        text = "DEMO MODE mensimulasikan sensor MPS20N0040D/HX711 tanpa ESP32 dan memberi label DEMO pada semua data. LIVE DEVICE MODE terhubung ke perangkat keras asli.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 3. Local ESP32 Connection Settings
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Wifi, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Koneksi Lokal Wi-Fi & IP ESP32", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    OutlinedTextField(value = vesselName, onValueChange = { vesselName = it }, label = { Text("Nama Kapal") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(value = tankName, onValueChange = { tankName = it }, label = { Text("Nama Tangki") }, singleLine = true, modifier = Modifier.weight(1.5f))
                        OutlinedTextField(
                            value = capacityText,
                            onValueChange = { capacityText = it },
                            label = { Text("Kapasitas (L)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = esp32Host,
                            onValueChange = { esp32Host = it },
                            label = { Text("Alamat IP ESP32") },
                            singleLine = true,
                            modifier = Modifier.weight(1.8f).testTag("input_esp32_ip")
                        )
                        OutlinedTextField(
                            value = esp32Port,
                            onValueChange = { esp32Port = it },
                            label = { Text("HTTP") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(0.85f)
                        )
                        OutlinedTextField(
                            value = esp32WsPort,
                            onValueChange = { esp32WsPort = it },
                            label = { Text("WS Port") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(0.85f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(value = wsPath, onValueChange = { wsPath = it }, label = { Text("Path WebSocket") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(
                            value = pollingMs,
                            onValueChange = { pollingMs = it },
                            label = { Text("Interval (ms)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = staleSec,
                            onValueChange = { staleSec = it },
                            label = { Text("Stale (dtk)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Device Authentication Pairing (HMAC-SHA256)
                    OutlinedTextField(
                        value = targetDeviceId,
                        onValueChange = { targetDeviceId = it },
                        label = { Text("Device ID ESP32 (contoh: ESP32-SHIP-01)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("input_device_id")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = deviceAuthSecret,
                            onValueChange = { deviceAuthSecret = it },
                            label = { Text("Kunci Autentikasi Perangkat (HMAC-SHA256)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("input_device_secret")
                        )
                        OutlinedButton(
                            onClick = { deviceAuthSecret = DeviceAuthSigner.generateRandomDeviceSecret() },
                            modifier = Modifier.testTag("btn_generate_device_secret")
                        ) { Text("Buat Kunci") }
                    }
                    Text(
                        text = if (deviceAuthSecret.isNotBlank()) {
                            "Autentikasi Perangkat: Aktif (HMAC-SHA256 ditandatangani pada REST, WebSocket, dan Perintah)."
                        } else {
                            "Autentikasi Perangkat: Belum diisi (kosongkan jika ESP32 mode pengembangan tanpa kunci)."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (deviceAuthSecret.isNotBlank()) maritime.normal else MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Gunakan WebSocket Real-Time Lokal", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = useWs, onCheckedChange = { useWs = it })
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Auto-Switch Lokal ↔ Cloud Internet", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = autoSwitch, onCheckedChange = { autoSwitch = it })
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                onSaveLocalConnection(
                                    vesselName,
                                    tankName,
                                    capacityText.toFloatOrNull() ?: 5000f,
                                    esp32Host,
                                    esp32Port.toIntOrNull() ?: 80,
                                    esp32WsPort.toIntOrNull() ?: 81,
                                    wsPath,
                                    targetDeviceId,
                                    deviceAuthSecret,
                                    useWs,
                                    autoSwitch,
                                    pollingMs.toLongOrNull() ?: 2000L,
                                    staleSec.toLongOrNull() ?: 12L
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Simpan Lokal")
                        }
                        OutlinedButton(
                            onClick = {
                                onTestLocalConnection(
                                    esp32Host,
                                    esp32Port.toIntOrNull() ?: 80,
                                    targetDeviceId,
                                    deviceAuthSecret
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.NetworkCheck, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Uji ESP32")
                        }
                    }

                    TestStatusLabel(localTestStatus)
                }
            }

            // 4. Firebase Settings (Mode Internet)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Cloud, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Pengaturan Firebase (Internet)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            text = if (settings.firebase.isAnyConfigured) "Terkonfigurasi" else "Belum Terhubung",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (settings.firebase.isAnyConfigured) maritime.normal else maritime.warning
                        )
                    }

                    Text(
                        text = "Isi URL Firebase Realtime Database / Project ID / Web API Key proyek Anda. Tidak ada kredensial yang ditanamkan di kode aplikasi.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedTextField(
                        value = rtdbUrl,
                        onValueChange = { rtdbUrl = it },
                        label = { Text("Firebase RTDB URL (https://...-rtdb.firebaseio.com)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(value = fbProjectId, onValueChange = { fbProjectId = it }, label = { Text("Firestore Project ID") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = fbDbId, onValueChange = { fbDbId = it }, label = { Text("Firestore DB ID") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(
                        value = fbWebApiKey,
                        onValueChange = { fbWebApiKey = it },
                        label = { Text("Firebase Web API Key (Opsional untuk Auth REST)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                onSaveFirebase(
                                    FirebaseSettings(
                                        rtdbUrl = rtdbUrl,
                                        projectId = fbProjectId,
                                        webApiKey = fbWebApiKey,
                                        firestoreDatabaseId = fbDbId
                                    )
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Simpan Firebase") }
                        OutlinedButton(
                            onClick = {
                                onTestFirebase(
                                    FirebaseSettings(
                                        rtdbUrl = rtdbUrl,
                                        projectId = fbProjectId,
                                        webApiKey = fbWebApiKey,
                                        firestoreDatabaseId = fbDbId
                                    )
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Uji RTDB") }
                    }

                    OutlinedButton(
                        onClick = onSyncNow,
                        modifier = Modifier.fillMaxWidth().testTag("btn_sync_local_cloud")
                    ) {
                        Text("Sinkronkan Lokal ↔ Cloud Sekarang")
                    }

                    OutlinedButton(
                        onClick = { showSchemaDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.Schema, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Lihat Struktur Database & Security Rules")
                    }

                    TestStatusLabel(firebaseTestStatus)
                }
            }

            // 5. Water Level Thresholds
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.WaterDrop, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Ambang Batas Level Air (%)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }

                    ThresholdSlider("Batas LOW (Pompa Auto ON)", lowPct, 10f..40f) { lowPct = it }
                    ThresholdSlider("Batas HALF", halfPct, 40f..70f) { halfPct = it }
                    ThresholdSlider("Batas HIGH (Target Auto OFF)", highPct, 70f..90f) { highPct = it }
                    ThresholdSlider("Proteksi Maksimum (Cut-Off Keras)", maxProtPct, 90f..99f) { maxProtPct = it }

                    Button(
                        onClick = {
                            onSaveThresholds(
                                TankThresholds(
                                    emptyPercent = 5f,
                                    lowPercent = lowPct,
                                    halfPercent = halfPct,
                                    highPercent = highPct,
                                    maxProtectionPercent = maxProtPct
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Simpan & Sinkronkan Ambang Batas") }
                }
            }

            // 6. Non-Linear Sensor Calibration (MPS20N0040D + HX711)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Kalibrasi Non-Linear MPS20N0040D + HX711", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        text = "Setiap titik memetakan nilai mentah HX711 ke tekanan (kPa) dan persentase air (%) secara piecewise non-linear.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    calibrationPoints.forEachIndexed { idx, pt ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "${pt.levelPercent.toInt()}%",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.width(42.dp)
                            )
                            OutlinedTextField(
                                value = pt.rawHx711.toString(),
                                onValueChange = { rawStr ->
                                    val newRaw = rawStr.toLongOrNull() ?: pt.rawHx711
                                    calibrationPoints = calibrationPoints.toMutableList().apply {
                                        this[idx] = pt.copy(rawHx711 = newRaw)
                                    }
                                },
                                label = { Text("Raw HX711") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.weight(1.3f)
                            )
                            OutlinedTextField(
                                value = String.format(Locale.US, "%.1f", pt.pressureKpa),
                                onValueChange = { kpaStr ->
                                    val newKpa = kpaStr.toFloatOrNull() ?: pt.pressureKpa
                                    calibrationPoints = calibrationPoints.toMutableList().apply {
                                        this[idx] = pt.copy(pressureKpa = newKpa)
                                    }
                                },
                                label = { Text("kPa") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(0.9f)
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                onSaveCalibration(
                                    settings.calibration.copy(points = calibrationPoints)
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Simpan Kalibrasi") }
                        OutlinedButton(
                            onClick = {
                                val defaults = TankCalibration.defaultPoints()
                                calibrationPoints = defaults
                                onSaveCalibration(TankCalibration(points = defaults))
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Reset Default") }
                    }
                }
            }

            // 7. Hardware Device Information
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.DeveloperBoard, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Informasi Perangkat Keras ESP32", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    Text("Device ID: ${tank.deviceId} • Firmware: ${tank.firmwareVersion}", fontFamily = JetBrainsMonoFontFamily, style = MaterialTheme.typography.bodySmall)
                    Text("RSSI Wi-Fi: ${tank.rssiDbm} dBm • Uptime: ${tank.uptimeSec} dtk", fontFamily = JetBrainsMonoFontFamily, style = MaterialTheme.typography.bodySmall)
                    Text("HX711 DOUT: GPIO ${GpioPinMap.HX711_DOUT} • HX711 SCK: GPIO ${GpioPinMap.HX711_SCK}", fontFamily = JetBrainsMonoFontFamily, style = MaterialTheme.typography.bodySmall)
                    Text("Relay Pompa (Active LOW): GPIO ${GpioPinMap.RELAY_PUMP}", fontFamily = JetBrainsMonoFontFamily, style = MaterialTheme.typography.bodySmall)
                    Text("LED Merah/Kuning/Hijau: GPIO ${GpioPinMap.LED_RED} / ${GpioPinMap.LED_YELLOW} / ${GpioPinMap.LED_GREEN}", fontFamily = JetBrainsMonoFontFamily, style = MaterialTheme.typography.bodySmall)
                }
            }

            // 8. Theme & Notifications
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Tampilan & Notifikasi", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemePreference.entries.forEach { pref ->
                            FilterChip(
                                selected = settings.themePreference == pref,
                                onClick = { onSelectTheme(pref) },
                                label = { Text(pref.name, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Aktifkan Notifikasi Kritis", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = settings.notificationsEnabled, onCheckedChange = onSetNotifications)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Suara Alarm Peringatan", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = settings.soundEnabled, onCheckedChange = onSetSound)
                    }
                }
            }
        }
    }

    if (showSchemaDialog) {
        AlertDialog(
            onDismissRequest = { showSchemaDialog = false },
            title = { Text("Struktur Database & Security Rules") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Struktur Node Firebase:\n" +
                            "• device/ (deviceId, ip, uptime, gpioPinMap)\n" +
                            "• tank/ (levelPercent, pressureKpa, rawHx711, waterStatus, sensorFault, updatedAtMs)\n" +
                            "• pump/ (isOn, relayActiveLowState, mode, maxProtectionPercent)\n" +
                            "• connection/ (localConnected, cloudConnected, lastSeenMs)\n" +
                            "• commands/{commandId} (commandId, type, expiresAtMs, userId)\n" +
                            "• history/ & alerts/",
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Aturan Keamanan:\n" +
                            "• Semua pembacaan/perintah wajib auth != null.\n" +
                            "• Perangkat ESP32 memakai token/akun perangkat terpisah dari pengguna.\n" +
                            "• Perintah wajib memiliki commandId unik dan expiresAtMs.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showSchemaDialog = false }) { Text("Tutup") }
            }
        )
    }

    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            title = { Text("Konfirmasi Logout") },
            text = { Text("Keluar dari sesi operator ${currentUser?.email ?: ""}?") },
            confirmButton = {
                Button(
                    onClick = {
                        showLogoutConfirm = false
                        onLogout()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = maritime.critical)
                ) { Text("Ya, Keluar") }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) { Text("Batal") }
            }
        )
    }
}

@Composable
private fun ThresholdSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text("${value.toInt()}%", fontFamily = JetBrainsMonoFontFamily, fontWeight = FontWeight.Bold)
        }
        Slider(value = value, onValueChange = onValueChange, valueRange = range)
    }
}

@Composable
private fun TestStatusLabel(status: ConnectionTestStatus) {
    val maritime = LocalMaritimeColors.current
    when (status) {
        ConnectionTestStatus.Idle -> Unit
        ConnectionTestStatus.Testing -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Menguji koneksi...", style = MaterialTheme.typography.bodySmall)
            }
        }
        is ConnectionTestStatus.Success -> {
            Text(
                text = "Berhasil: ${status.message}",
                style = MaterialTheme.typography.bodySmall,
                color = maritime.normal,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(maritime.normalContainer)
                    .padding(8.dp)
            )
        }
        is ConnectionTestStatus.Failure -> {
            Text(
                text = "Gagal: ${status.reason}",
                style = MaterialTheme.typography.bodySmall,
                color = maritime.critical,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(maritime.criticalContainer)
                    .padding(8.dp)
            )
        }
    }
}
