package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class MaritimeTelemetryColors(
    val normal: Color,
    val normalContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val critical: Color,
    val criticalContainer: Color,
    val waterCyan: Color,
    val waterCyanDeep: Color,
    val gridLine: Color
)

val LocalMaritimeColors = staticCompositionLocalOf {
    MaritimeTelemetryColors(
        normal = StatusNormal,
        normalContainer = StatusNormalBgLight,
        warning = StatusWarning,
        warningContainer = StatusWarningBgLight,
        critical = StatusCritical,
        criticalContainer = StatusCriticalBgLight,
        waterCyan = WaterCyanBright,
        waterCyanDeep = WaterCyan,
        gridLine = OutlineLight
    )
}

private val LightColorScheme = lightColorScheme(
    primary = MaritimeNavy,
    onPrimary = Color.White,
    primaryContainer = MaritimeNavyContainer,
    onPrimaryContainer = MaritimeNavy,
    secondary = WaterCyan,
    onSecondary = Color.White,
    secondaryContainer = WaterCyanContainer,
    onSecondaryContainer = OnWaterCyanContainer,
    tertiary = StatusWarning,
    onTertiary = Color.White,
    background = MaritimeOffWhite,
    onBackground = TextPrimaryLight,
    surface = MaritimeWhite,
    onSurface = TextPrimaryLight,
    surfaceVariant = MaritimeSurfaceVariant,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainer = MaritimeWhite,
    surfaceContainerHigh = MaritimeSurfaceVariant,
    outline = OutlineLight,
    error = StatusCritical,
    onError = Color.White,
    errorContainer = StatusCriticalBgLight,
    onErrorContainer = Color(0xFF991B1B)
)

private val DarkColorScheme = darkColorScheme(
    primary = WaterCyanBright,
    onPrimary = AbyssalNavy,
    primaryContainer = Color(0xFF0B3B4E),
    onPrimaryContainer = Color(0xFFA5F3FC),
    secondary = WaterCyan,
    onSecondary = AbyssalNavy,
    secondaryContainer = BridgeSurfaceElevated,
    onSecondaryContainer = TextPrimaryDark,
    tertiary = StatusWarning,
    onTertiary = AbyssalNavy,
    background = AbyssalNavy,
    onBackground = TextPrimaryDark,
    surface = HullSlate,
    onSurface = TextPrimaryDark,
    surfaceVariant = BridgeSurface,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainer = BridgeSurface,
    surfaceContainerHigh = BridgeSurfaceElevated,
    outline = OutlineDark,
    error = StatusCritical,
    onError = Color.White,
    errorContainer = StatusCriticalBgDark,
    onErrorContainer = Color(0xFFFECACA)
)

private val ShipWaterShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun ShipWaterTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val maritimeColors = if (darkTheme) {
        MaritimeTelemetryColors(
            normal = StatusNormal,
            normalContainer = StatusNormalBgDark,
            warning = StatusWarning,
            warningContainer = StatusWarningBgDark,
            critical = StatusCritical,
            criticalContainer = StatusCriticalBgDark,
            waterCyan = WaterCyanBright,
            waterCyanDeep = WaterCyan,
            gridLine = OutlineDark
        )
    } else {
        MaritimeTelemetryColors(
            normal = StatusNormal,
            normalContainer = StatusNormalBgLight,
            warning = StatusWarning,
            warningContainer = StatusWarningBgLight,
            critical = StatusCritical,
            criticalContainer = StatusCriticalBgLight,
            waterCyan = WaterCyanBright,
            waterCyanDeep = WaterCyan,
            gridLine = OutlineLight
        )
    }

    CompositionLocalProvider(LocalMaritimeColors provides maritimeColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AquaHelmTypography,
            shapes = ShipWaterShapes,
            content = content
        )
    }
}
