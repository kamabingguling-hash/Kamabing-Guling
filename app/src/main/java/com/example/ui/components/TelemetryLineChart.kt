package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.data.local.TelemetryLogEntity
import com.example.ui.theme.LocalMaritimeColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TelemetryLineChart(
    logs: List<TelemetryLogEntity>,
    lowPercent: Float,
    maxProtectionPercent: Float,
    modifier: Modifier = Modifier
) {
    val maritimeColors = LocalMaritimeColors.current
    val lineColor = maritimeColors.waterCyanDeep
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val gridColor = maritimeColors.gridLine

    val orderedLogs = logs.sortedBy { it.timestampMs }
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    Column(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .padding(vertical = 8.dp)
        ) {
            val w = size.width
            val h = size.height
            val padLeft = 10.dp.toPx()
            val padRight = 8.dp.toPx()
            val chartW = (w - padLeft - padRight).coerceAtLeast(1f)

            listOf(0.25f, 0.5f, 0.75f).forEach { frac ->
                val y = h * (1f - frac)
                drawLine(
                    color = gridColor.copy(alpha = 0.55f),
                    start = Offset(padLeft, y),
                    end = Offset(w - padRight, y),
                    strokeWidth = 1.dp.toPx()
                )
            }

            val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
            val lowY = h * (1f - (lowPercent / 100f).coerceIn(0f, 1f))
            val maxY = h * (1f - (maxProtectionPercent / 100f).coerceIn(0f, 1f))

            drawLine(
                color = maritimeColors.critical.copy(alpha = 0.75f),
                start = Offset(padLeft, lowY),
                end = Offset(w - padRight, lowY),
                strokeWidth = 1.4.dp.toPx(),
                pathEffect = dash
            )
            drawLine(
                color = maritimeColors.normal.copy(alpha = 0.85f),
                start = Offset(padLeft, maxY),
                end = Offset(w - padRight, maxY),
                strokeWidth = 1.4.dp.toPx(),
                pathEffect = dash
            )

            if (orderedLogs.size >= 2) {
                val linePath = Path()
                val fillPath = Path()

                orderedLogs.forEachIndexed { index, point ->
                    val x = padLeft + (index.toFloat() / (orderedLogs.size - 1)) * chartW
                    val y = h * (1f - (point.levelPercent / 100f).coerceIn(0f, 1f))
                    if (index == 0) {
                        linePath.moveTo(x, y)
                        fillPath.moveTo(x, h)
                        fillPath.lineTo(x, y)
                    } else {
                        linePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                    if (index == orderedLogs.lastIndex) {
                        fillPath.lineTo(x, h)
                        fillPath.close()
                    }
                }

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            lineColor.copy(alpha = 0.30f),
                            lineColor.copy(alpha = 0.02f)
                        ),
                        startY = 0f,
                        endY = h
                    )
                )

                drawPath(
                    path = linePath,
                    color = lineColor,
                    style = Stroke(
                        width = 2.6.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )

                val lastPoint = orderedLogs.last()
                val lastX = padLeft + chartW
                val lastY = h * (1f - (lastPoint.levelPercent / 100f).coerceIn(0f, 1f))
                drawCircle(
                    color = lineColor,
                    radius = 4.5.dp.toPx(),
                    center = Offset(lastX, lastY)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = orderedLogs.firstOrNull()?.let { timeFormatter.format(Date(it.timestampMs)) } ?: "--:--:--",
                style = MaterialTheme.typography.labelSmall,
                color = onSurfaceVariant
            )
            Text(
                text = "Low ${lowPercent.toInt()}% • Max ${maxProtectionPercent.toInt()}%",
                style = MaterialTheme.typography.labelSmall,
                color = onSurfaceVariant
            )
            Text(
                text = orderedLogs.lastOrNull()?.let { timeFormatter.format(Date(it.timestampMs)) } ?: "--:--:--",
                style = MaterialTheme.typography.labelSmall,
                color = onSurfaceVariant
            )
        }
    }
}
