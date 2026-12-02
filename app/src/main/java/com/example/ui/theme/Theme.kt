package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val CadDarkColorScheme = darkColorScheme(
    primary = CadCyan,
    onPrimary = CadObsidian,
    primaryContainer = CadCyanDeep,
    onPrimaryContainer = CadTextPrimary,
    secondary = CadAmber,
    onSecondary = CadObsidian,
    tertiary = CadEmerald,
    onTertiary = CadObsidian,
    background = CadObsidian,
    onBackground = CadTextPrimary,
    surface = CadSlateSurface,
    onSurface = CadTextPrimary,
    surfaceVariant = CadSlateElevated,
    onSurfaceVariant = CadTextSecondary,
    outline = CadHairline,
    error = CadRose
)

private val CadLightColorScheme = lightColorScheme(
    primary = CadCyanDeep,
    onPrimary = PaperSurface,
    primaryContainer = CadCyanBright,
    onPrimaryContainer = PaperTextPrimary,
    secondary = CadAmber,
    onSecondary = PaperTextPrimary,
    tertiary = CadEmerald,
    onTertiary = PaperSurface,
    background = PaperBackground,
    onBackground = PaperTextPrimary,
    surface = PaperSurface,
    onSurface = PaperTextPrimary,
    surfaceVariant = PaperSurfaceElevated,
    onSurfaceVariant = PaperTextSecondary,
    outline = PaperHairline,
    error = CadRose
)

@Composable
fun CadQuickViewTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) CadDarkColorScheme else CadLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = CadTypography,
        content = content
    )
}
