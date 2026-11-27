package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.DirectionsBoat
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.DataSourceMode
import com.example.data.model.GpioPinMap
import com.example.data.model.WaterLevelStatus
import com.example.ui.ShipMonitorUiState
import com.example.ui.components.ConnectionStatusPill
import com.example.ui.components.DataSourceBanner
import com.example.ui.components.HardwareLedPanel
import com.example.ui.components.StaleDataWarningBanner
import com.example.ui.components.TankVisualGauge
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalMaritimeColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DashboardScreen(
    uiState: ShipMonitorUiState,
    onSetDataSourceMode: (DataSourceMode) -> Unit,
    onNavigateToControl: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onDemoSetLevel: (Float) -> Unit,
    onDemoToggleSensorFault: (Boolean) -> Unit,
    onDemoToggleStale: (Boolean) -> Unit,
    onDemoReset: () -> Unit
) {
    val tank = uiState.tankState
    val conn = uiState.connectionState
    val settings = uiState.settings
    val maritime = LocalMaritimeColors.current

    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val lastUpdateStr = if (tank.lastUpdatedMs > 0L) {
        val ageSec = ((System.currentTimeMillis() - tank.lastUpdatedMs) / 1000L).coerceAtLeast(0L)
        "${timeFormat.format(Date(tank.lastUpdatedMs))} (${ageSec} dtk lalu)"
    } else {
        "Belum ada paket data"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 840.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Top Maritime Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = Icons.Filled.DirectionsBoat,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = settings.vesselName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = settings.tankName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                ConnectionStatusPill(status = conn.status)
            }

            // DEMO vs LIVE Mode Banner + Quick Switcher
            DataSourceBanner(mode = settings.dataSourceMode)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = settings.dataSourceMode == DataSourceMode.DEMO,
                    onClick = { onSetDataSourceMode(DataSourceMode.DEMO) },
                    label = { Text("DEMO MODE") },
                    leadingIcon = { Icon(Icons.Filled.Science, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chip_demo_mode")
                )
                FilterChip(
                    selected = settings.dataSourceMode == DataSourceMode.LIVE,
                    onClick = { onSetDataSourceMode(DataSourceMode.LIVE) },
                    label = { Text("LIVE DEVICE MODE") },
                    leadingIcon = { Icon(Icons.Filled.Sensors, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chip_live_mode")
                )
            }

            // Stale Data Warning (explicitly prevents showing old data as real-time)
            if (tank.isStale) {
                StaleDataWarningBanner(lastUpdatedText = lastUpdateStr)
            }

            // Sensor Fault Alert
            if (tank.sensorFault) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = maritime.criticalContainer),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = maritime.critical)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "KEGAGALAN SENSOR MPS20N0040D / HX711 — Pompa dikunci OFF untuk proteksi.",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = maritime.critical
                        )
                    }
                }
            }

            // Critical < 20% Threshold Flashing Indicator
            val isBelowCritical20 = tank.lastUpdatedMs > 0L && !tank.sensorFault && tank.levelPercent < 20f
            val criticalFlashAlpha = if (isBelowCritical20) {
                val transition = rememberInfiniteTransition(label = "dashboard_below_20_flash")
                val pulse by transition.animateFloat(
                    initialValue = 0.25f,
                    targetValue = 1.0f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 520, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "critical_20_banner_alpha"
                )
                pulse
            } else {
                0f
            }

            if (isBelowCritical20) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(maritime.critical.copy(alpha = 0.12f + 0.16f * criticalFlashAlpha))
                        .border(
                            width = 2.dp,
                            color = maritime.critical.copy(alpha = criticalFlashAlpha),
                            shape = RoundedCornerShape(14.dp)
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("critical_20_indicator"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = "Indikator Ambang 20%",
                        tint = maritime.critical.copy(alpha = criticalFlashAlpha)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "AMBANG KRITIS < 20% (${String.format(Locale.US, "%.1f%%", tank.levelPercent)})",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = maritime.critical
                        )
                        Text(
                            text = "Air tangki di bawah batas aman 20%. Notifikasi peringatan aktif.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // Main Tank Visual + Live Summary Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(22.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TankVisualGauge(
                            levelPercent = tank.levelPercent,
                            thresholds = tank.thresholds,
                            waterStatus = tank.waterStatus,
                            pumpOn = tank.pumpOn,
                            sensorFault = tank.sensorFault,
                            isStale = tank.isStale,
                            isDemo = tank.isDemo,
                            modifier = Modifier
                                .width(136.dp)
                                .height(216.dp)
                                .testTag("tank_visual_gauge")
                        )

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            StatusClassificationBadge(
                                status = tank.waterStatus,
                                isDemo = tank.isDemo
                            )

                            MetricLine(
                                label = "Level Air",
                                value = String.format(Locale.US, "%.1f%% (%.0f / %.0f L)", tank.levelPercent, tank.volumeLiters, tank.capacityLiters)
                            )
                            MetricLine(
                                label = "Tekanan MPS20N0040D",
                                value = String.format(Locale.US, "%.2f kPa", tank.pressureKpa)
                            )
                            MetricLine(
                                label = "Mentah HX711 (ADC)",
                                value = tank.rawHx711.toString()
                            )
                            MetricLine(
                                label = "Pompa (GPIO ${GpioPinMap.RELAY_PUMP})",
                                value = if (tank.pumpOn) "ON • Relay LOW" else "OFF • Relay HIGH",
                                valueColor = if (tank.pumpOn) maritime.normal else MaterialTheme.colorScheme.onSurface
                            )
                            MetricLine(
                                label = "Mode Operasi",
                                value = "${tank.operatingMode.label} MODE"
                            )
                        }
                    }

                    // Hardware LEDs GPIO 25, 26, 27
                    HardwareLedPanel(indicators = tank.indicators)

                    val tankFillButtonColor by animateColorAsState(
                        targetValue = when {
                            tank.sensorFault -> maritime.critical
                            tank.waterStatus == WaterLevelStatus.EMPTY || tank.waterStatus == WaterLevelStatus.LOW ->
                                maritime.critical
                            tank.waterStatus == WaterLevelStatus.HALF -> maritime.warning
                            tank.waterStatus == WaterLevelStatus.FULL -> maritime.normal
                            else -> maritime.waterCyanDeep
                        },
                        label = "pump_control_tank_fill_color"
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Update terakhir: $lastUpdateStr",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (tank.isStale) maritime.critical else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).padding(end = 12.dp)
                        )
                        FilledIconButton(
                            onClick = onNavigateToControl,
                            shape = CircleShape,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = tankFillButtonColor,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .size(54.dp)
                                .border(
                                    width = if (isBelowCritical20) 3.dp else if (tank.pumpOn) 2.5.dp else 1.5.dp,
                                    color = if (isBelowCritical20) {
                                        maritime.critical.copy(alpha = criticalFlashAlpha)
                                    } else {
                                        tankFillButtonColor.copy(alpha = 0.35f)
                                    },
                                    shape = CircleShape
                                )
                                .testTag("btn_goto_pump_control")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PowerSettingsNew,
                                contentDescription = "Kontrol Pompa",
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                }
            }

            // Connectivity Diagnostics Card (ESP32, Local Wi-Fi, Internet, Firebase)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Status Koneksi Ganda & Perangkat",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        OutlinedButton(onClick = onNavigateToSettings) {
                            Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Atur")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LinkDiagTile(
                            icon = Icons.Filled.DeveloperBoard,
                            title = "ESP32",
                            status = if (conn.esp32LocalConnected) "Terhubung (${tank.deviceId})" else "Offline",
                            ok = conn.esp32LocalConnected,
                            modifier = Modifier.weight(1f)
                        )
                        LinkDiagTile(
                            icon = Icons.Filled.Wifi,
                            title = "Wi-Fi Lokal",
                            status = if (conn.localWifiAvailable) "Aktif" else "Tidak Aktif",
                            ok = conn.localWifiAvailable,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LinkDiagTile(
                            icon = Icons.Filled.Speed,
                            title = "Internet",
                            status = if (conn.internetAvailable) "Terhubung" else "Terputus",
                            ok = conn.internetAvailable,
                            modifier = Modifier.weight(1f)
                        )
                        LinkDiagTile(
                            icon = Icons.Filled.Cloud,
                            title = "Firebase Cloud",
                            status = when {
                                !conn.firebaseConfigured -> "Belum Terhubung"
                                conn.cloudConnected -> "Cloud Aktif"
                                else -> "Siaga"
                            },
                            ok = conn.cloudConnected,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Text(
                        text = "Jalur aktif: ${conn.activeChannelLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Autentikasi Perangkat: ${if (conn.deviceAuthEnabled) "HMAC-SHA256 Aktif (${settings.targetDeviceId})" else "Belum Dikonfigurasi"} • Sync: ${conn.syncStatusLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (conn.deviceAuthEnabled) maritime.normal else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // DEMO MODE Test Bench (Strictly shown only in DEMO MODE)
            if (settings.dataSourceMode == DataSourceMode.DEMO) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Memory, contentDescription = null, tint = maritime.warning)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Panel Uji Simulasi [DEMO]",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onDemoSetLevel(14f) },
                                modifier = Modifier.weight(1f).testTag("demo_low_btn")
                            ) { Text("Low 14%") }
                            OutlinedButton(
                                onClick = { onDemoSetLevel(52f) },
                                modifier = Modifier.weight(1f).testTag("demo_half_btn")
                            ) { Text("Half 52%") }
                            OutlinedButton(
                                onClick = { onDemoSetLevel(96f) },
                                modifier = Modifier.weight(1f).testTag("demo_full_btn")
                            ) { Text("Full 96%") }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onDemoToggleSensorFault(!tank.sensorFault) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (tank.sensorFault) maritime.normal else maritime.critical
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(if (tank.sensorFault) "Pulihkan Sensor" else "Uji Sensor Gagal")
                            }
                            OutlinedButton(
                                onClick = { onDemoToggleStale(!tank.isStale) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(if (tank.isStale) "Lanjutkan Data" else "Uji Data Stale")
                            }
                        }
                        OutlinedButton(
                            onClick = onDemoReset,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Reset Simulasi Demo")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusClassificationBadge(
    status: WaterLevelStatus,
    isDemo: Boolean
) {
    val maritime = LocalMaritimeColors.current
    val (bg, fg) = when (status) {
        WaterLevelStatus.EMPTY, WaterLevelStatus.LOW -> maritime.criticalContainer to maritime.critical
        WaterLevelStatus.HALF -> maritime.warningContainer to maritime.warning
        WaterLevelStatus.HIGH -> MaterialTheme.colorScheme.secondaryContainer to maritime.waterCyanDeep
        WaterLevelStatus.FULL -> maritime.normalContainer to maritime.normal
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.dp, fg.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (isDemo) "DEMO • STATUS: ${status.label}" else "STATUS AIR: ${status.label}",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = fg
        )
    }
}

@Composable
private fun MetricLine(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            fontFamily = JetBrainsMonoFontFamily,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = valueColor
        )
    }
}

@Composable
private fun LinkDiagTile(
    icon: ImageVector,
    title: String,
    status: String,
    ok: Boolean,
    modifier: Modifier = Modifier
) {
    val maritime = LocalMaritimeColors.current
    val accent = if (ok) maritime.normal else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Column {
            Text(text = title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(text = status, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = accent)
        }
    }
}
