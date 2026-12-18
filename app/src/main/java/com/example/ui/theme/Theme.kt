package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val TerrariaDarkColorScheme = darkColorScheme(
    primary = ArcaneAzure,
    onPrimary = AbyssalSlate,
    primaryContainer = ArcaneAzureContainer,
    onPrimaryContainer = ArcaneAzureGlow,
    secondary = AmethystPulse,
    onSecondary = CrispIce,
    secondaryContainer = AmethystContainer,
    onSecondaryContainer = AmethystGlow,
    tertiary = EmeraldVerified,
    onTertiary = AbyssalSlate,
    tertiaryContainer = EmeraldContainer,
    onTertiaryContainer = EmeraldVerified,
    error = CoralAlert,
    onError = AbyssalSlate,
    errorContainer = CoralContainer,
    onErrorContainer = CoralAlert,
    background = AbyssalSlate,
    onBackground = CrispIce,
    surface = ObsidianSurface,
    onSurface = CrispIce,
    surfaceVariant = ObsidianElevated,
    onSurfaceVariant = MutedSteel,
    surfaceContainerLowest = AbyssalSlate,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianElevated,
    surfaceContainerHigh = ObsidianHigh,
    surfaceContainerHighest = ObsidianBorder,
    outline = ObsidianBorder,
    outlineVariant = ObsidianBorderBright
)

val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp)
)

@Composable
fun TerrariaCloudHostTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = TerrariaDarkColorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content
    )
}
