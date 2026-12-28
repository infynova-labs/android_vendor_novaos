package com.infynova.novaagent.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val NovaDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = ObsidianCanvas,
    primaryContainer = GraphiteSurface,
    onPrimaryContainer = AlabasterInk,
    secondary = IndigoPulse,
    onSecondary = AlabasterInk,
    secondaryContainer = CarbonElevated,
    onSecondaryContainer = AlabasterInk,
    background = ObsidianCanvas,
    onBackground = AlabasterInk,
    surface = CarbonElevated,
    onSurface = AlabasterInk,
    surfaceVariant = GraphiteSurface,
    onSurfaceVariant = SlateMuted,
    outline = HairlineStroke,
    error = LockdownCrimson,
    onError = AlabasterInk
)

@Composable
fun NovaOSTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = NovaDarkColorScheme,
        typography = NovaTypography,
        content = content
    )
}
