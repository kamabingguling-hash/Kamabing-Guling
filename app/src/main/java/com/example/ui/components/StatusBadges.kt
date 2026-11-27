package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.ConnectionModeStatus
import com.example.data.model.DataSourceMode
import com.example.data.model.GpioPinMap
import com.example.data.model.HardwareIndicators
import com.example.ui.theme.LocalMaritimeColors

@Composable
fun DataSourceBanner(
    mode: DataSourceMode,
    modifier: Modifier = Modifier
) {
    val maritime = LocalMaritimeColors.current
    val isDemo = mode == DataSourceMode.DEMO
    val bg = if (isDemo) maritime.warningContainer else maritime.normalContainer
    val fg = if (isDemo) maritime.warning else maritime.normal

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, fg.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Icon(
                imageVector = if (isDemo) Icons.Filled.Science else Icons.Filled.Sensors,
                contentDescription = mode.label,
                tint = fg,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text(
                    text = if (isDemo) "DEMO MODE (DATA SIMULASI)" else "LIVE DEVICE MODE (ESP32 HARDWARE)",
                    style = MaterialTheme.typography.labelLarge,
                    color = fg,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (isDemo) {
                        "Semua nilai pada layar berlabel DEMO dan terpisah dari data perangkat asli."
                    } else {
                        "Membaca data langsung dari ESP32 melalui jalur Wi-Fi Lokal / Cloud Firebase."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun StaleDataWarningBanner(
    lastUpdatedText: String,
    modifier: Modifier = Modifier
) {
    val maritime = LocalMaritimeColors.current
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = maritime.criticalContainer),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.WarningAmber,
                contentDescription = "Data Stale",
                tint = maritime.critical
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = "DATA STALE — PERANGKAT TIDAK MENGIRIM DATA",
                    style = MaterialTheme.typography.labelLarge,
                    color = maritime.critical,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Pembaruan sensor terakhir: $lastUpdatedText. Data lama tidak dianggap real-time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
fun ConnectionStatusPill(
    status: ConnectionModeStatus,
    modifier: Modifier = Modifier
) {
    val maritime = LocalMaritimeColors.current
    val (bg, fg, icon) = when (status) {
        ConnectionModeStatus.LOCAL_CONNECTED ->
            Triple(maritime.normalContainer, maritime.normal, Icons.Filled.Wifi)
        ConnectionModeStatus.CLOUD_CONNECTED ->
            Triple(MaterialTheme.colorScheme.secondaryContainer, maritime.waterCyanDeep, Icons.Filled.CloudDone)
        ConnectionModeStatus.ESP32_OFFLINE ->
            Triple(maritime.criticalContainer, maritime.critical, Icons.Filled.WifiOff)
        ConnectionModeStatus.INTERNET_DISCONNECTED ->
            Triple(maritime.warningContainer, maritime.warning, Icons.Filled.CloudOff)
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, fg.copy(alpha = 0.4f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = status.label,
            tint = fg,
            modifier = Modifier.size(14.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = status.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = fg
        )
    }
}

@Composable
fun HardwareLedPanel(
    indicators: HardwareIndicators,
    modifier: Modifier = Modifier
) {
    val maritime = LocalMaritimeColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        LedChip(
            label = "LED Merah",
            gpio = "GPIO ${GpioPinMap.LED_RED}",
            active = indicators.redLedOn,
            activeColor = maritime.critical,
            modifier = Modifier.weight(1f)
        )
        LedChip(
            label = "LED Kuning",
            gpio = "GPIO ${GpioPinMap.LED_YELLOW}",
            active = indicators.yellowLedOn,
            activeColor = maritime.warning,
            modifier = Modifier.weight(1f)
        )
        LedChip(
            label = "LED Hijau",
            gpio = "GPIO ${GpioPinMap.LED_GREEN}",
            active = indicators.greenLedOn,
            activeColor = maritime.normal,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun LedChip(
    label: String,
    gpio: String,
    active: Boolean,
    activeColor: Color,
    modifier: Modifier = Modifier
) {
    val bg = if (active) activeColor.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant
    val border = if (active) activeColor else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(if (active) activeColor else Color.Gray.copy(alpha = 0.35f))
        )
        Spacer(modifier = Modifier.width(6.dp))
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = if (active) activeColor else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = gpio,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
