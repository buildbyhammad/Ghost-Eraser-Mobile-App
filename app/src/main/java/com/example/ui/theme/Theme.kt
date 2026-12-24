package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val GhostEraserMaroonScheme = darkColorScheme(
    primary = LiquidCrimson,
    onPrimary = OnCrimson,
    primaryContainer = CrimsonContainer,
    onPrimaryContainer = RoseBlush,
    secondary = RoseBlush,
    onSecondary = ObsidianNoir,
    secondaryContainer = RoseContainer,
    onSecondaryContainer = WarmPorcelain,
    tertiary = SoftEmerald,
    onTertiary = ObsidianNoir,
    tertiaryContainer = EmeraldContainer,
    onTertiaryContainer = SoftEmerald,
    background = ObsidianNoir,
    onBackground = WarmPorcelain,
    surface = SmokedMaroon,
    onSurface = WarmPorcelain,
    surfaceVariant = VelvetOxblood,
    onSurfaceVariant = MutedMauve,
    surfaceContainerLowest = ObsidianNoir,
    surfaceContainerLow = DeepMaroonVoid,
    surfaceContainer = SmokedMaroon,
    surfaceContainerHigh = VelvetOxblood,
    surfaceContainerHighest = GlassHighlight,
    outline = MaroonHairline,
    outlineVariant = VelvetOxblood,
    error = AlertCoral,
    onError = WarmPorcelain,
    errorContainer = AlertContainer,
    onErrorContainer = AlertCoral
)

private val AppleSquircleShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun GhostEraserTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = GhostEraserMaroonScheme,
        typography = Typography,
        shapes = AppleSquircleShapes,
        content = content
    )
}
