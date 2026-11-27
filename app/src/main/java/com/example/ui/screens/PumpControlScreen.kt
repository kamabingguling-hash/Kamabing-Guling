package com.example.ui.screens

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoMode
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Power
import androidx.compose.material.icons.filled.PowerOff
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.CommandLogEntity
import com.example.data.model.CommandType
import com.example.data.model.GpioPinMap
import com.example.data.model.OperatingMode
import com.example.data.model.PumpCommand
import com.example.data.model.WaterLevelStatus
import com.example.ui.ShipMonitorUiState
import com.example.ui.components.DataSourceBanner
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalMaritimeColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun PumpControlScreen(
    uiState: ShipMonitorUiState,
    lastCommand: PumpCommand?,
    recentCommands: List<CommandLogEntity>,
    onSendCommand: (CommandType) -> Unit
) {
    val tank = uiState.tankState
    val maritime = LocalMaritimeColors.current
    var pendingConfirmation by remember { mutableStateOf<CommandType?>(null) }

    val safetyLockReason: String? = when {
        tank.emergencyStop -> "EMERGENCY STOP aktif. Reset darurat terlebih dahulu."
        tank.sensorFault -> "Sensor MPS20N0040D / HX711 gagal. Pompa dikunci OFF."
        tank.levelPercent >= tank.thresholds.maxProtectionPercent || tank.waterStatus == WaterLevelStatus.FULL ->
            "Proteksi Level Maksimum (${tank.thresholds.maxProtectionPercent.toInt()}%): tangki penuh."
        tank.operatingMode == OperatingMode.AUTO ->
            "Mode AUTO aktif: ESP32 mengontrol pompa secara otomatis."
        else -> null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 800.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Kontrol Pompa & Mode Operasi",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )

            DataSourceBanner(mode = uiState.settings.dataSourceMode)

            // Live Pump & Relay Summary Card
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
                        Column {
                            Text(
                                text = "Status Pompa Saat Ini",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (tank.pumpOn) "POMPA ON (Mengisi)" else "POMPA OFF (Siaga)",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (tank.pumpOn) maritime.normal else MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "Relay GPIO ${GpioPinMap.RELAY_PUMP}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (tank.indicators.relayPinLow) "ACTIVE LOW" else "HIGH (Non-Aktif)",
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (tank.indicators.relayPinLow) maritime.normal else maritime.critical
                            )
                        }
                    }

                    Text(
                        text = "Level: ${String.format(Locale.US, "%.1f%%", tank.levelPercent)} (${tank.waterStatus.label}) • Mode: ${tank.operatingMode.label}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Mode Selection (AUTO vs MANUAL)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Pilihan Mode Pengoperasian",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = tank.operatingMode == OperatingMode.AUTO,
                            onClick = { onSendCommand(CommandType.SET_MODE_AUTO) },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            icon = { Icon(Icons.Filled.AutoMode, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.testTag("btn_auto_mode")
                        ) {
                            Text("AUTO MODE")
                        }
                        SegmentedButton(
                            selected = tank.operatingMode == OperatingMode.MANUAL,
                            onClick = { onSendCommand(CommandType.SET_MODE_MANUAL) },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            icon = { Icon(Icons.Filled.PanTool, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.testTag("btn_manual_mode")
                        ) {
                            Text("MANUAL MODE")
                        }
                    }

                    Text(
                        text = if (tank.operatingMode == OperatingMode.AUTO) {
                            "AUTO: ESP32 mengontrol pompa secara otonom berdasarkan ambang batas (${tank.thresholds.lowPercent.toInt()}% ON → ${tank.thresholds.highPercent.toInt()}% OFF), tetap berjalan walau HP dan internet terputus."
                        } else {
                            "MANUAL: Operator mengontrol PUMP ON / OFF dari aplikasi. Proteksi level maksimum (${tank.thresholds.maxProtectionPercent.toInt()}%) dan kegagalan sensor tetap aktif."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Safety Interlock Banner
            if (safetyLockReason != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(maritime.warningContainer)
                        .border(1.dp, maritime.warning.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.Security, contentDescription = null, tint = maritime.warning)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = safetyLockReason,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // PUMP ON / PUMP OFF Buttons (with Confirmation Dialog)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = { pendingConfirmation = CommandType.PUMP_ON },
                    enabled = safetyLockReason == null && !tank.pumpOn,
                    colors = ButtonDefaults.buttonColors(containerColor = maritime.normal),
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp)
                        .testTag("btn_pump_on")
                ) {
                    Icon(Icons.Filled.Power, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("PUMP ON", fontWeight = FontWeight.Bold)
                }

                Button(
                    onClick = { pendingConfirmation = CommandType.PUMP_OFF },
                    enabled = tank.pumpOn || tank.operatingMode == OperatingMode.MANUAL,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp)
                        .testTag("btn_pump_off")
                ) {
                    Icon(Icons.Filled.PowerOff, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("PUMP OFF", fontWeight = FontWeight.Bold)
                }
            }

            // Emergency Stop Button
            if (tank.emergencyStop) {
                Button(
                    onClick = { onSendCommand(CommandType.CLEAR_EMERGENCY) },
                    colors = ButtonDefaults.buttonColors(containerColor = maritime.normal),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Reset Emergency Stop")
                }
            } else {
                OutlinedButton(
                    onClick = { pendingConfirmation = CommandType.EMERGENCY_STOP },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = maritime.critical),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("btn_emergency_stop")
                ) {
                    Icon(Icons.Filled.Block, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("EMERGENCY STOP (MATIKAN DARURAT)", fontWeight = FontWeight.Bold)
                }
            }

            // Last Command Status Card
            if (lastCommand != null) {
                val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                val confirmedStr = lastCommand.confirmedAtMs?.let { cMs ->
                    val latencyMs = (cMs - lastCommand.issuedAtMs).coerceAtLeast(0L)
                    "${timeFmt.format(Date(cMs))} (+${latencyMs} ms • ${lastCommand.confirmationSource})"
                } ?: "Menunggu konfirmasi"
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Status Perintah Terakhir",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${lastCommand.type.label} • ${lastCommand.status.label}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "ID: ${lastCommand.commandId} • Dibuat: ${timeFmt.format(Date(lastCommand.issuedAtMs))} • Exp: ${timeFmt.format(Date(lastCommand.expiresAtMs))}",
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Konfirmasi: $confirmedStr",
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (lastCommand.confirmedAtMs != null) maritime.normal else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (lastCommand.statusNote.isNotBlank()) {
                            Text(
                                text = lastCommand.statusNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Recent Commands Log
            if (recentCommands.isNotEmpty()) {
                val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                Text(
                    text = "Audit Perintah Terbaru (${if (tank.isDemo) "DEMO" else "LIVE"})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                recentCommands.take(6).forEach { cmd ->
                    val ackInfo = cmd.confirmedAtMs?.let { cMs ->
                        "ACK ${timeFmt.format(Date(cMs))} (${cmd.confirmationSource})"
                    } ?: "Belum ACK"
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
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${cmd.commandType} → ${cmd.status}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${cmd.commandId} • $ackInfo • ${cmd.note}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = timeFmt.format(Date(cmd.issuedAtMs)),
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
        }
    }

    // Confirmation Dialog before turning Pump ON, OFF, or Emergency Stop
    val actionToConfirm = pendingConfirmation
    if (actionToConfirm != null) {
        val isOn = actionToConfirm == CommandType.PUMP_ON
        val isEmergency = actionToConfirm == CommandType.EMERGENCY_STOP
        AlertDialog(
            onDismissRequest = { pendingConfirmation = null },
            icon = {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    tint = if (isEmergency) maritime.critical else MaterialTheme.colorScheme.primary
                )
            },
            title = {
                Text(
                    text = when (actionToConfirm) {
                        CommandType.PUMP_ON -> "Konfirmasi Aktifkan Pompa"
                        CommandType.PUMP_OFF -> "Konfirmasi Matikan Pompa"
                        CommandType.EMERGENCY_STOP -> "Konfirmasi Emergency Stop"
                        else -> "Konfirmasi Perintah"
                    }
                )
            },
            text = {
                Text(
                    text = when {
                        isOn -> "Aktifkan pompa air tangki sekarang? Relay GPIO ${GpioPinMap.RELAY_PUMP} akan disetel ke ACTIVE LOW. Perintah memiliki ID unik dan batas waktu 15 detik."
                        isEmergency -> "Matikan pompa secara darurat dan kunci kontrol manual hingga direset?"
                        else -> "Matikan pompa air tangki sekarang? Relay GPIO ${GpioPinMap.RELAY_PUMP} akan kembali ke HIGH."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSendCommand(actionToConfirm)
                        pendingConfirmation = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isEmergency) maritime.critical else if (isOn) maritime.normal else MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier.testTag("confirm_pump_dialog_btn")
                ) {
                    Text("Ya, Jalankan", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirmation = null }) {
                    Text("Batal")
                }
            }
        )
    }
}
