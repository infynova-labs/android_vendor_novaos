package com.infynova.novaagent.ui.theme

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

val NovaHairline = ElectricCyan
val NovaHairlineWidth = 1.dp

private val NovaDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = ObsidianCanvas,
    primaryContainer = GraphiteSurface,
    onPrimaryContainer = AlabasterInk,
    secondary = IndigoPulse,
    onSecondary = AlabasterInk,
    secondaryContainer = CarbonElevated,
    onSecondaryContainer = AlabasterInk,
    tertiary = SensorAmber,
    onTertiary = ObsidianCanvas,
    background = ObsidianCanvas,
    onBackground = AlabasterInk,
    surface = CarbonElevated,
    onSurface = AlabasterInk,
    surfaceVariant = GraphiteSurface,
    onSurfaceVariant = SlateMuted,
    surfaceTint = ElectricCyan,
    outline = NovaHairline,
    outlineVariant = NovaHairline,
    error = LockdownCrimson,
    onError = AlabasterInk,
    scrim = Color.Black
)

private val BharatHighContrastColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = Color.Black,
    primaryContainer = Color(0xFF003B42),
    onPrimaryContainer = Color.White,
    secondary = Color.White,
    onSecondary = Color.Black,
    secondaryContainer = Color(0xFF202020),
    onSecondaryContainer = Color.White,
    tertiary = Color.White,
    onTertiary = Color.Black,
    background = Color.Black,
    onBackground = Color.White,
    surface = Color(0xFF080808),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF181818),
    onSurfaceVariant = Color.White,
    surfaceTint = ElectricCyan,
    outline = Color.White,
    outlineVariant = Color.White,
    error = Color(0xFFFF6B6B),
    onError = Color.Black,
    scrim = Color.Black
)

@Composable
fun NovaOSTheme(
    dynamicColor: Boolean = true,
    highContrast: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = if (highContrast) {
        BharatHighContrastColorScheme
    } else if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        dynamicDarkColorScheme(LocalContext.current).copy(
            primary = ElectricCyan,
            onPrimary = ObsidianCanvas,
            primaryContainer = GraphiteSurface,
            onPrimaryContainer = AlabasterInk,
            background = ObsidianCanvas,
            onBackground = AlabasterInk,
            surface = CarbonElevated,
            onSurface = AlabasterInk,
            surfaceVariant = GraphiteSurface,
            onSurfaceVariant = SlateMuted,
            surfaceTint = ElectricCyan,
            outline = NovaHairline,
            outlineVariant = NovaHairline,
            error = LockdownCrimson,
            onError = AlabasterInk,
            tertiary = SensorAmber,
            onTertiary = ObsidianCanvas
        )
    } else {
        NovaDarkColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = NovaTypography,
        content = content
    )
}
