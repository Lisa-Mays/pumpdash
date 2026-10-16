package com.pumpdash.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color

/**
 * Material's colours, set from the Palette so any standard control (a dialog,
 * a text field, a progress bar) matches the rest of the app. Always dark, as
 * on the iPhone: true black behind near-black surfaces. Rebuilt when
 * Increase Contrast changes.
 */
private fun scheme() = darkColorScheme(
    primary = Palette.accent,
    onPrimary = Palette.page,
    primaryContainer = Palette.accentSurface,
    onPrimaryContainer = Palette.textPrimary,
    secondary = Palette.teal,
    onSecondary = Palette.page,
    secondaryContainer = Palette.elevated,
    onSecondaryContainer = Palette.textPrimary,
    tertiary = Palette.demo,
    onTertiary = Palette.onDemo,
    background = Palette.page,
    onBackground = Palette.textPrimary,
    surface = Palette.page,
    onSurface = Palette.textPrimary,
    surfaceVariant = Palette.card,
    onSurfaceVariant = Palette.textSecondary,
    surfaceContainerLowest = Palette.page,
    surfaceContainerLow = Palette.card,
    surfaceContainer = Palette.card,
    surfaceContainerHigh = Palette.elevated,
    surfaceContainerHighest = Palette.elevated,
    outline = Palette.edgeHighlight,
    outlineVariant = Palette.gridLine,
    error = Palette.critical,
    onError = Palette.page,
    errorContainer = Palette.criticalSurface,
    onErrorContainer = Palette.textPrimary,
    scrim = Color.Black,
)

private val typography = Typography().run {
    copy(
        bodyLarge = TextRole.Body.style,
        bodyMedium = TextRole.Callout.style,
        bodySmall = TextRole.Caption.style,
        titleLarge = TextRole.Heading.style,
        titleMedium = TextRole.Title.style,
        labelLarge = Type.of(Type.body, androidx.compose.ui.text.font.FontWeight.SemiBold),
    )
}

@Composable
fun PumpDashTheme(content: @Composable () -> Unit) {
    val colors = remember(Palette.highContrast) { scheme() }
    MaterialTheme(colorScheme = colors, typography = typography, content = content)
}
