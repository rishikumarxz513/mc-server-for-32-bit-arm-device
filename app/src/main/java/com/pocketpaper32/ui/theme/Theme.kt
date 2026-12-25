package com.pocketpaper32.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val PocketPaperDarkScheme = darkColorScheme(
    primary = EmeraldPrimary,
    onPrimary = EmeraldOnPrimary,
    primaryContainer = EmeraldContainer,
    onPrimaryContainer = EmeraldOnContainer,
    secondary = SkySecondary,
    onSecondary = SkyOnSecondary,
    secondaryContainer = SkyContainer,
    onSecondaryContainer = SkyOnContainer,
    tertiary = AmberTertiary,
    onTertiary = AmberOnTertiary,
    background = DarkBackground,
    onBackground = TextPrimary,
    surface = DarkSurface,
    onSurface = TextPrimary,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = TextSecondary,
    outline = DarkOutline,
    error = ErrorRed,
    errorContainer = ErrorContainer,
    onError = DarkBackground,
    onErrorContainer = TextPrimary
)

@Composable
fun PocketPaper32Theme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = PocketPaperDarkScheme,
        typography = PocketPaperTypography,
        content = content
    )
}
