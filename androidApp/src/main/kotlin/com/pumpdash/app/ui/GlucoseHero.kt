package com.pumpdash.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Density
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pumpdash.core.dashboard.DisplayModel
import com.pumpdash.core.presentation.GlucoseHeroContent

/**
 * The central instrument, as on the desktop board: current glucose and its
 * trend, centred on black between the bars, then its zone in words, how old
 * the reading is, and the shared module's sentence about the recent pattern.
 * Tapping opens the Glucose detail card. A late reading keeps its zone colour
 * and says "Delayed" in amber on its age line; the value goes grey only when
 * readings stop.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GlucoseHero(display: DisplayModel, showMmol: Boolean, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val c = remember(display, showMmol) { GlucoseHeroContent(GlucoseHeroContent.Input.from(display, showMmol)) }
    val valueColor by animateColorAsState(
        if (c.dimmed) Palette.textSecondary else Palette.zone(c.zoneName).ink, tween(300), label = "glucose",
    )
    val spoken = (if (display.isDemo) "Demo, sample data. " else "") + c.spokenLabel + ", " + c.spokenSummary
    Column(
        modifier
            .fillMaxWidth()
            // The number stays perfectly still when pressed: arriving at the Glucose card is the feedback.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onOpen)
            .clearAndSetSemantics {
                contentDescription = spoken
                role = Role.Button
                onClick(label = "Shows glucose details") { onOpen(); true }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Reading(c, display, valueColor)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (display.isDemo) DemoTag()
            GlucoseChip(c.chip, c.zoneName)
            if (c.trendLine.isNotEmpty()) {
                RoleText(c.trendLine, TextRole.Callout, color = if (c.dimmed) Palette.textSecondary else Palette.textPrimary, align = TextAlign.Center)
            }
        }
        // A reading too old to show explains itself; a current one says where it came from and how old it is.
        when {
            c.lastReadingLine.isNotEmpty() -> IconLabel(c.lastReadingLine, "clock", TextRole.Caption)
            c.ageLine.isNotEmpty() -> IconLabel(
                c.ageLine,
                if (c.ageIsWarning) "exclamationmark.triangle.fill" else "sensor.tag.radiowaves.forward",
                TextRole.Caption,
                color = if (c.ageIsWarning) Palette.caution else Palette.textSecondary,
            )
        }
        if (c.summary.isNotEmpty()) RoleText(c.summary, TextRole.Callout, align = TextAlign.Center)
    }
}

/**
 * 88 where it fits, 76 on narrow widths, and smaller still rather than
 * truncating. Fixed whatever the text size, as on the iPhone, where it is
 * already larger than any text size. A new value rolls in, up when it rose
 * and down when it fell.
 */
@Composable
private fun Reading(c: GlucoseHeroContent, display: DisplayModel, valueColor: androidx.compose.ui.graphics.Color) {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val fixed = remember(density.density) { Density(density.density, 1f) }
        val available = constraints.maxWidth
        fun width(size: Float): Int {
            val number = measurer.measure(
                c.value, Type.style(size, size * 1.1f, FontWeight.SemiBold, tnum = true), maxLines = 1, softWrap = false, density = fixed,
            ).size.width
            val arrow = with(density) { (size * 0.4f * 1.7f).dp.roundToPx() + (size * 0.08f).dp.roundToPx() }
            return number + arrow
        }
        val size = when {
            width(88f) <= available -> 88f
            width(76f) <= available -> 76f
            else -> (76f * available / width(76f)).coerceAtLeast(38f)
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy((size * 0.08f).dp)) {
            CompositionLocalProvider(LocalDensity provides fixed) {
                AnimatedContent(
                    targetState = c.value,
                    transitionSpec = {
                        val rose = (targetState.toDoubleOrNull() ?: 0.0) >= (initialState.toDoubleOrNull() ?: 0.0)
                        (slideInVertically(tween(300)) { if (rose) it / 2 else -it / 2 } + fadeIn(tween(300))) togetherWith
                            (slideOutVertically(tween(300)) { if (rose) -it / 2 else it / 2 } + fadeOut(tween(300))) using
                            SizeTransform(clip = true)
                    },
                    label = "glucose value",
                ) { value ->
                    Text(
                        value,
                        color = valueColor,
                        style = Type.style(size, size * 1.1f, FontWeight.SemiBold, tnum = true),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Column(Modifier.padding(bottom = (size * 0.14f).dp), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                TrendGlyph(display.trendLevel, display.trendArrow, (size * 0.4f).dp, valueColor)
                if (c.hasReading) RoleText(c.unit, TextRole.Unit, maxLines = 1)
            }
        }
    }
}
