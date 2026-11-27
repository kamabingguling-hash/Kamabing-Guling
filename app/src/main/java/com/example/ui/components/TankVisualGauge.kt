package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.TankThresholds
import com.example.data.model.WaterLevelStatus
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalMaritimeColors
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

/**
 * Animated maritime water tank gauge showing real-time water level (0..100%),
 * wave motion, pump refill bubbles, threshold markers, and status coloring.
 */
@Composable
fun TankVisualGauge(
    levelPercent: Float,
    thresholds: TankThresholds,
    waterStatus: WaterLevelStatus,
    pumpOn: Boolean,
    sensorFault: Boolean,
    isStale: Boolean,
    isDemo: Boolean,
    modifier: Modifier = Modifier
) {
    val maritimeColors = LocalMaritimeColors.current
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val outlineColor = MaterialTheme.colorScheme.outline
    val textColor = MaterialTheme.colorScheme.onSurface

    val animatedLevel by animateFloatAsState(
        targetValue = if (sensorFault) 0f else levelPercent.coerceIn(0f, 100f),
        animationSpec = spring(stiffness = 160f, dampingRatio = 0.85f),
        label = "tank_level"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "tank_wave")
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (pumpOn && !isStale) 1400 else 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )
    val bubbleShift by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1700, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "bubble_shift"
    )
    val isBelowCritical20 = !sensorFault && levelPercent < 20f
    val flashPulse by infiniteTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 520, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "critical_20_flash"
    )

    val (liquidTop, liquidBottom) = when {
        sensorFault -> maritimeColors.critical to maritimeColors.critical.copy(alpha = 0.55f)
        waterStatus == WaterLevelStatus.EMPTY || waterStatus == WaterLevelStatus.LOW ->
            maritimeColors.critical to maritimeColors.critical.copy(alpha = 0.7f)
        waterStatus == WaterLevelStatus.HALF ->
            maritimeColors.warning to maritimeColors.waterCyanDeep
        waterStatus == WaterLevelStatus.FULL ->
            maritimeColors.normal to maritimeColors.waterCyanDeep
        else -> maritimeColors.waterCyan to maritimeColors.waterCyanDeep
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val corner = 20.dp.toPx()

            val tankPath = Path().apply {
                addRoundRect(
                    RoundRect(
                        left = 0f,
                        top = 0f,
                        right = w,
                        bottom = h,
                        cornerRadius = CornerRadius(corner, corner)
                    )
                )
            }

            drawRoundRect(
                color = surfaceVariant.copy(alpha = 0.75f),
                size = Size(w, h),
                cornerRadius = CornerRadius(corner, corner)
            )

            clipPath(tankPath) {
                val fillRatio = (animatedLevel / 100f).coerceIn(0f, 1f)
                val waterTopY = h * (1f - fillRatio)
                val amplitude = if (!isStale && animatedLevel in 2f..98f) {
                    (if (pumpOn) 5.5.dp else 3.0.dp).toPx()
                } else {
                    0f
                }

                val backWave = Path().apply {
                    moveTo(0f, h)
                    lineTo(0f, waterTopY)
                    val steps = 28
                    for (i in 0..steps) {
                        val x = (i.toFloat() / steps) * w
                        val y = waterTopY + sin((i.toFloat() / steps) * 2.2f * PI + wavePhase + 1.4f).toFloat() * amplitude * 0.7f
                        lineTo(x, y)
                    }
                    lineTo(w, h)
                    close()
                }
                drawPath(path = backWave, color = liquidTop.copy(alpha = 0.35f))

                val frontWave = Path().apply {
                    moveTo(0f, h)
                    lineTo(0f, waterTopY)
                    val steps = 32
                    for (i in 0..steps) {
                        val x = (i.toFloat() / steps) * w
                        val y = waterTopY + sin((i.toFloat() / steps) * 2.5f * PI + wavePhase).toFloat() * amplitude
                        lineTo(x, y)
                    }
                    lineTo(w, h)
                    close()
                }
                drawPath(
                    path = frontWave,
                    brush = Brush.verticalGradient(
                        colors = listOf(liquidTop, liquidBottom),
                        startY = waterTopY,
                        endY = h
                    )
                )

                if (animatedLevel > 1f) {
                    val surfaceLine = Path().apply {
                        val steps = 32
                        for (i in 0..steps) {
                            val x = (i.toFloat() / steps) * w
                            val y = waterTopY + sin((i.toFloat() / steps) * 2.5f * PI + wavePhase).toFloat() * amplitude
                            if (i == 0) moveTo(x, y) else lineTo(x, y)
                        }
                    }
                    drawPath(
                        path = surfaceLine,
                        color = Color.White.copy(alpha = 0.65f),
                        style = Stroke(width = 1.8.dp.toPx())
                    )
                }

                if (pumpOn && !isStale && animatedLevel > 8f) {
                    listOf(0.24f, 0.48f, 0.74f).forEachIndexed { idx, xFrac ->
                        val localShift = (bubbleShift + idx * 0.33f) % 1f
                        val bubbleY = h - localShift * (h - waterTopY)
                        if (bubbleY > waterTopY + 6.dp.toPx()) {
                            drawCircle(
                                color = Color.White.copy(alpha = 0.48f),
                                radius = (2.2f + idx * 0.6f).dp.toPx(),
                                center = Offset(w * xFrac, bubbleY)
                            )
                        }
                    }
                }

                val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                val maxY = h * (1f - (thresholds.maxProtectionPercent / 100f).coerceIn(0f, 1f))
                drawLine(
                    color = maritimeColors.normal.copy(alpha = 0.9f),
                    start = Offset(0f, maxY),
                    end = Offset(w, maxY),
                    strokeWidth = 1.4.dp.toPx(),
                    pathEffect = dashEffect
                )

                val lowY = h * (1f - (thresholds.lowPercent / 100f).coerceIn(0f, 1f))
                drawLine(
                    color = maritimeColors.critical.copy(alpha = 0.7f),
                    start = Offset(0f, lowY),
                    end = Offset(w, lowY),
                    strokeWidth = 1.2.dp.toPx(),
                    pathEffect = dashEffect
                )

                // Dedicated 20% visual critical threshold indicator line & flashing beacon
                val critical20Y = h * (1f - 0.20f)
                val beaconAlpha = if (isBelowCritical20) flashPulse else 0.75f
                drawLine(
                    color = maritimeColors.critical.copy(alpha = beaconAlpha),
                    start = Offset(0f, critical20Y),
                    end = Offset(w, critical20Y),
                    strokeWidth = if (isBelowCritical20) 2.2.dp.toPx() else 1.4.dp.toPx(),
                    pathEffect = if (isBelowCritical20) null else dashEffect
                )
                drawCircle(
                    color = maritimeColors.critical.copy(alpha = beaconAlpha),
                    radius = if (isBelowCritical20) 4.5.dp.toPx() else 3.dp.toPx(),
                    center = Offset(10.dp.toPx(), critical20Y)
                )

                if (isBelowCritical20) {
                    drawRoundRect(
                        color = maritimeColors.critical.copy(alpha = 0.14f * flashPulse),
                        size = Size(w, h),
                        cornerRadius = CornerRadius(corner, corner)
                    )
                }

                listOf(0.25f, 0.50f, 0.75f).forEach { mark ->
                    val tickY = h * (1f - mark)
                    drawLine(
                        color = outlineColor.copy(alpha = 0.65f),
                        start = Offset(w - 10.dp.toPx(), tickY),
                        end = Offset(w, tickY),
                        strokeWidth = 1.2.dp.toPx()
                    )
                }
            }

            drawRoundRect(
                color = when {
                    sensorFault -> maritimeColors.critical
                    isBelowCritical20 -> maritimeColors.critical.copy(alpha = flashPulse)
                    isStale -> maritimeColors.warning
                    else -> outlineColor
                },
                size = Size(w, h),
                cornerRadius = CornerRadius(corner, corner),
                style = Stroke(width = if (isBelowCritical20) 3.2.dp.toPx() else 2.dp.toPx())
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (isDemo) {
                Text(
                    text = "DEMO",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .background(maritimeColors.warning, RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            Text(
                text = if (sensorFault) "ERR" else String.format(Locale.US, "%.0f%%", animatedLevel),
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 24.sp,
                color = if (animatedLevel > 48f && !sensorFault) Color.White else textColor
            )
            Text(
                text = if (sensorFault) "FAULT" else waterStatus.label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = if (animatedLevel > 48f && !sensorFault) Color.White.copy(alpha = 0.9f) else textColor
            )
        }
    }
}
