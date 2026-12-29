package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val SpatialDarkColorScheme =
  darkColorScheme(
    primary = AtmosCyan,
    onPrimary = ObsidianCanvas,
    primaryContainer = AtmosCyanContainer,
    onPrimaryContainer = AtmosCyan,
    secondary = ObjectAmber,
    onSecondary = ObsidianCanvas,
    secondaryContainer = ObjectAmberContainer,
    onSecondaryContainer = ObjectAmber,
    tertiary = HeightViolet,
    onTertiary = ObsidianCanvas,
    tertiaryContainer = HeightVioletContainer,
    onTertiaryContainer = HeightViolet,
    background = ObsidianCanvas,
    onBackground = StudioInk,
    surface = StudioSurface,
    onSurface = StudioInk,
    surfaceVariant = StudioSurfaceHigh,
    onSurfaceVariant = StudioInkSecondary,
    surfaceContainerLowest = ObsidianCanvas,
    surfaceContainerLow = StudioSurfaceLow,
    surfaceContainer = StudioSurface,
    surfaceContainerHigh = StudioSurfaceHigh,
    surfaceContainerHighest = StudioSurfaceHighest,
    outline = StudioHairline,
    outlineVariant = StudioHairlineSubtle,
    error = MeterRed,
    onError = ObsidianCanvas,
  )

val StudioShapes =
  Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
  )

@Composable
fun SpatialJocTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = SpatialDarkColorScheme,
    typography = AppTypography,
    shapes = StudioShapes,
    content = content,
  )
}
