package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Power
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.DataSourceMode
import com.example.data.model.TankThresholds
import com.example.ui.HistoryUiState
import com.example.ui.components.DataSourceBanner
import com.example.ui.components.TelemetryLineChart
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalMaritimeColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(
    historyState: HistoryUiState,
    thresholds: TankThresholds,
    onAcknowledgeAlert: (Long) -> Unit,
    onAcknowledgeAllAlerts: () -> Unit,
    onClearCurrentModeHistory: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val maritime = LocalMaritimeColors.current
    val timeFmt = remember { SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault()) }
    val sourceTag = if (historyState.isDemo) "[DEMO]" else "[LIVE]"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 840.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Riwayat & Grafik Tangki",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                OutlinedButton(
                    onClick = onClearCurrentModeHistory,
                    modifier = Modifier.testTag("btn_clear_history")
                ) {
                    Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Bersihkan")
                }
            }

            DataSourceBanner(
                mode = if (historyState.isDemo) DataSourceMode.DEMO else DataSourceMode.LIVE
            )

            // 4 Sub-tabs covering all requested history categories
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val tabs = listOf(
                    "Grafik" to Icons.AutoMirrored.Filled.ShowChart,
                    "Pengisian" to Icons.Filled.Timer,
                    "Pompa/Mode" to Icons.Filled.Power,
                    "Peringatan" to Icons.Filled.NotificationsActive
                )
                tabs.forEachIndexed { idx, (label, icon) ->
                    FilterChip(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp)) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            when (selectedTab) {
                0 -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "$sourceTag Grafik Perubahan Level Air (%)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            if (historyState.telemetryLogs.isEmpty()) {
                                EmptyHistoryCard("Belum ada sampel telemetri untuk mode ini.")
                            } else {
                                TelemetryLineChart(
                                    logs = historyState.telemetryLogs.take(60),
                                    lowPercent = thresholds.lowPercent,
                                    maxProtectionPercent = thresholds.maxProtectionPercent
                                )
                            }
                        }
                    }

                    historyState.telemetryLogs.take(15).forEach { log ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = "$sourceTag ${String.format(Locale.US, "%.1f%%", log.levelPercent)} • ${log.waterStatus}",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = String.format(
                                            Locale.US,
                                            "%.2f kPa • HX711: %d • Pompa %s • %s",
                                            log.pressureKpa,
                                            log.rawHx711,
                                            if (log.pumpOn) "ON" else "OFF",
                                            log.operatingMode
                                        ),
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = timeFmt.format(Date(log.timestampMs)),
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }

                1 -> {
                    Text(
                        text = "$sourceTag Riwayat Waktu Pengisian Tangki",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (historyState.fillingSessions.isEmpty()) {
                        EmptyHistoryCard("Belum ada sesi pengisian pompa tercatat.")
                    } else {
                        historyState.fillingSessions.forEach { session ->
                            val mins = session.durationSec / 60L
                            val secs = session.durationSec % 60L
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "$sourceTag Durasi: ${String.format(Locale.US, "%02d:%02d", mins, secs)} (${session.triggerMode})",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = if (session.endTimeMs == null) maritime.normal else MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = if (session.endTimeMs == null) "SEDANG MENGISI" else "SELESAI",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (session.endTimeMs == null) maritime.normal else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        text = String.format(
                                            Locale.US,
                                            "Level: %.1f%% → %.1f%% • Mulai: %s",
                                            session.startLevelPercent,
                                            session.endLevelPercent,
                                            timeFmt.format(Date(session.startTimeMs))
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                2 -> {
                    Text(
                        text = "$sourceTag Riwayat Pompa ON/OFF",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (historyState.commandLogs.isEmpty()) {
                        EmptyHistoryCard("Belum ada riwayat perintah pompa.")
                    } else {
                        historyState.commandLogs.forEach { cmd ->
                            val ackText = cmd.confirmedAtMs?.let { cMs ->
                                "Konfirmasi ${timeFmt.format(Date(cMs))} (${cmd.confirmationSource})"
                            } ?: "Belum dikonfirmasi"
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "$sourceTag ${cmd.commandType} (${cmd.targetValue})",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = timeFmt.format(Date(cmd.issuedAtMs)),
                                            fontFamily = JetBrainsMonoFontFamily,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                    Text(
                                        text = "${cmd.status} • $ackText • ${cmd.issuedByEmail}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (cmd.note.isNotBlank()) {
                                        Text(
                                            text = cmd.note,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        text = "$sourceTag Riwayat Perubahan Mode (AUTO / MANUAL)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (historyState.modeHistory.isEmpty()) {
                        EmptyHistoryCard("Belum ada perubahan mode tercatat.")
                    } else {
                        historyState.modeHistory.forEach { mode ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column {
                                        Text(
                                            text = "$sourceTag ${mode.previousMode} → ${mode.newMode}",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "${mode.changedBy} • ${mode.reason}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        text = timeFmt.format(Date(mode.timestampMs)),
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                    }
                }

                else -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$sourceTag Riwayat Peringatan",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        if (historyState.alertLogs.any { !it.acknowledged }) {
                            OutlinedButton(onClick = onAcknowledgeAllAlerts) {
                                Icon(Icons.Filled.DoneAll, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Tandai Semua")
                            }
                        }
                    }

                    if (historyState.alertLogs.isEmpty()) {
                        EmptyHistoryCard("Tidak ada peringatan tercatat.")
                    } else {
                        historyState.alertLogs.forEach { alert ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (alert.acknowledged) {
                                        MaterialTheme.colorScheme.surface
                                    } else {
                                        maritime.criticalContainer.copy(alpha = 0.55f)
                                    }
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = alert.title,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = alert.message,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        Text(
                                            text = "${timeFmt.format(Date(alert.timestampMs))} • Level ${String.format(Locale.US, "%.1f%%", alert.levelPercent)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (!alert.acknowledged) {
                                        IconButton(onClick = { onAcknowledgeAlert(alert.id) }) {
                                            Icon(Icons.Filled.Check, contentDescription = "Tandai dibaca")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyHistoryCard(message: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.History, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
