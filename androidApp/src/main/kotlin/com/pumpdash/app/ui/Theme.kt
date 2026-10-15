package com.pumpdash.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Zone and level names come from the shared module; colours are decided here, once. */
object Zones {
    val urgentLow = Color(0xFFDB2626)
    val low = Color(0xFFED7333)
    val inRange = Color(0xFF34A866)
    val high = Color(0xFFEDB333)
    val urgentHigh = Color(0xFFDB4D26)

    fun color(zone: String, fallback: Color): Color = when (zone) {
        "UrgentLow" -> urgentLow
        "Low" -> low
        "InRange" -> inRange
        "High" -> high
        "UrgentHigh" -> urgentHigh
        else -> fallback
    }

    fun level(level: String, fallback: Color): Color = when (level) {
        "Danger" -> urgentLow
        "Warn" -> high
        else -> fallback
    }

    /**
     * An age tier from the shared module (AgeTier): "Fresh" green, "Aging"
     * yellow, anything else red, so an unknown name is never shown as current.
     * IOB and the check line use it.
     */
    fun age(tier: String): Color = when (tier) {
        "Fresh" -> inRange
        "Aging" -> high
        else -> urgentLow
    }

    fun marker(type: String): Color = when (type) {
        "Food" -> Color(0xFF3B82F6)
        "Correction" -> Color(0xFF8B5CF6)
        "AutoCorrection" -> Color(0xFF14B8A6)
        "Suspend" -> Color(0xFF9CA3AF)
        "SiteChange" -> Color(0xFFF97316)
        else -> Color.Gray
    }
}

@Composable
fun PumpDashTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = if (dark) darkColorScheme(primary = Color(0xFF7CC6A0)) else lightColorScheme(primary = Color(0xFF1F7A4D))
    MaterialTheme(colorScheme = scheme, content = content)
}
