package com.pumpdash.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pumpdash.core.dashboard.AgeTier
import com.pumpdash.core.presentation.DashboardContent

/**
 * Every colour PumpDash draws with, the same values as the iPhone app's
 * Palette in dark mode. Clinical futurism on OLED black: a true-black page,
 * near-black opaque surfaces with thin neutral edges, and three accents with
 * fixed jobs.
 *   data blue      things that can be tapped, and non-glucose data (basal)
 *   clinical teal  glucose in range, and data that is current
 *   caution amber  delayed or old data, a high reading, a low battery
 *   critical red   urgent low, a very low battery or reservoir, failures
 * Glucose zones keep their meaning; urgent zones also differ by shape (a
 * solid chip), never by colour alone. The app always runs dark.
 */
object Palette {
    val accent = Color(0xFF40A9F5)
    val teal = Color(0xFF35BFA4)
    val caution = Color(0xFFF0B65B)
    val critical = Color(0xFFE66C75)

    val page = Color(0xFF000000)
    /** Primary surface: every card that holds medical data. Opaque. */
    val card = Color(0xFF0B0C0F)
    /** Elevated surface: tags, badges, meter tracks, overlays on a card. */
    val elevated = Color(0xFF1A1C21)
    /** Card edge, lit from above: a little brighter at the top, fading down. */
    val edgeHighlight = Color(0xFF232428)
    val edgeShade = Color(0xFF1A1B1F)
    /** Chart grid lines and dividers. */
    val gridLine = Color(0xFF1C1F24)
    /** A surface tinted toward data blue, and its edge: the IOB pill and the selected chart window. */
    val accentSurface = Color(0xFF0B161D)
    val accentEdge = Color(0xFF1D4459)

    val textPrimary = Color(0xFFF1F5F9)
    val textSecondary = Color(0xFF95A4B7)
    /** Decorative only (chevrons, separators): never the only carrier of meaning. */
    val textTertiary = Color(0xFF6E7D90)

    val cautionSurface = Color(0xFF2B241A)
    val criticalSurface = Color(0xFF2A191D)

    val basal = accent
    /** Event markers in lists: monochrome, told apart by symbol. */
    val marker = textSecondary
    /** The glucose line between zone-coloured points. */
    val glucoseLine = Color(0xFF8C9BAE)

    /** Demo Mode: violet, a colour nothing else in the app uses. */
    val demo = Color(0xFFC4A8FF)
    val onDemo = Color(0xFF000000)

    /** The colours for one glucose zone. */
    data class Zone(val fill: Color, val ink: Color, val solid: Color, val onSolid: Color, val isUrgent: Boolean)

    private fun zoneOf(c: Long, urgent: Boolean) = Zone(Color(c), Color(c), Color(c), Color.Black, urgent)

    val urgentLow = zoneOf(0xFFE66C75, true)
    val low = zoneOf(0xFFF59AA0, false)
    val inRange = zoneOf(0xFF35BFA4, false)
    val high = zoneOf(0xFFF0B65B, false)
    val urgentHigh = zoneOf(0xFFE8792F, true)
    val unknown = Zone(textSecondary, textSecondary, elevated, textPrimary, false)

    /** Zone by the name the shared module sends ("UrgentLow" ... "UrgentHigh", or "Unknown"). */
    fun zone(name: String): Zone = when (name) {
        "UrgentLow" -> urgentLow
        "Low" -> low
        "InRange" -> inRange
        "High" -> high
        "UrgentHigh" -> urgentHigh
        else -> unknown
    }

    /** Level by the name the shared module sends ("Ok", "Warn", "Danger"). */
    fun level(name: String): Color = when (name) {
        "Danger" -> critical
        "Warn" -> caution
        else -> textPrimary
    }

    /** An AgeTier as a colour: teal while fresh, caution yellow while aging, critical red once old. */
    fun age(tier: AgeTier): Color = when (tier) {
        AgeTier.Fresh -> teal
        AgeTier.Aging -> caution
        AgeTier.Old -> critical
    }
}

/** Tones from DashboardContent as colours. Every caution and critical tone also has words. */
fun DashboardContent.Tone.color(normal: Color = Palette.textPrimary): Color = when (this) {
    DashboardContent.Tone.Normal -> normal
    DashboardContent.Tone.Positive -> Palette.teal
    DashboardContent.Tone.Muted -> Palette.textSecondary
    DashboardContent.Tone.Caution -> Palette.caution
    DashboardContent.Tone.Critical -> Palette.critical
}

val DashboardContent.Tone.isWarning: Boolean
    get() = this == DashboardContent.Tone.Caution || this == DashboardContent.Tone.Critical

/** The spacing scale: 4-point steps, as on the iPhone. */
object Spacing {
    val tight = 2.dp
    val xxs = 4.dp
    val xs = 8.dp
    val s = 12.dp
    val m = 16.dp
    val l = 20.dp
    val xl = 24.dp
    val xxl = 32.dp
}

object Metrics {
    val pageInset = Spacing.m
    val cardPadding = Spacing.m
    val cardSpacing = Spacing.s
    val tileSpacing = Spacing.xs
    val headerSpacing = Spacing.s
    val sectionSpacing = Spacing.xl

    val cardRadius = 20.dp
    val tileRadius = 16.dp
    val chipRadius = 8.dp
    val pillRadius = 10.dp
    /** Grouped list sections, as iOS draws them. */
    val listRadius = 12.dp

    val pagePadding = PaddingValues(horizontal = pageInset)
}

/**
 * The iPhone's type scale at its default size, in sp. Numbers that change use
 * tabular digits so they never shift sideways.
 */
object Type {
    const val TNUM = "tnum"

    fun style(size: Float, line: Float, weight: FontWeight = FontWeight.Normal, tnum: Boolean = false, tracking: Float = 0f) = TextStyle(
        fontSize = size.sp,
        lineHeight = line.sp,
        fontWeight = weight,
        fontFeatureSettings = if (tnum) TNUM else null,
        letterSpacing = if (tracking == 0f) TextUnit.Unspecified else tracking.sp,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )

    // iOS text styles at the default size.
    val largeTitle = 34f to 41f
    val title = 28f to 34f
    val title2 = 22f to 28f
    val title3 = 20f to 25f
    val body = 17f to 22f
    val callout = 16f to 21f
    val subheadline = 15f to 20f
    val footnote = 13f to 18f
    val caption = 12f to 16f
    val caption2 = 11f to 13f

    fun of(s: Pair<Float, Float>, weight: FontWeight = FontWeight.Normal, tnum: Boolean = false, tracking: Float = 0f) =
        style(s.first, s.second, weight, tnum, tracking)
}

/** The text roles. Each sets font, colour and case together, so a role reads the same on every screen. */
enum class TextRole(val style: TextStyle, val color: Color, val uppercase: Boolean = false) {
    /** Above a group of cards. */
    Heading(Type.of(Type.title3, FontWeight.SemiBold), Palette.textPrimary),
    /** A card or row title. */
    Title(Type.of(Type.body, FontWeight.Medium), Palette.textPrimary),
    Body(Type.of(Type.body), Palette.textPrimary),
    /** Secondary running text: a trend line, an explanation. */
    Callout(Type.of(Type.subheadline, tnum = true), Palette.textSecondary),
    /** The small uppercase label on a card or tile. */
    Label(Type.of(Type.footnote, FontWeight.Medium, tracking = 0.6f), Palette.textSecondary, uppercase = true),
    /** Notes, footers, ages. */
    Caption(Type.of(Type.footnote, tnum = true), Palette.textSecondary),
    /** A card's main number. */
    Metric(Type.of(Type.title, FontWeight.SemiBold, tnum = true), Palette.textPrimary),
    MetricCompact(Type.of(Type.title3, FontWeight.SemiBold, tnum = true), Palette.textPrimary),
    /** A number in a row. */
    MetricInline(Type.of(Type.body, tnum = true), Palette.textPrimary),
    /** The unit beside a number. */
    Unit(Type.of(Type.subheadline, FontWeight.Medium), Palette.textSecondary),
}

@Composable
fun RoleText(
    text: String,
    role: TextRole,
    modifier: Modifier = Modifier,
    color: Color? = null,
    weight: FontWeight? = null,
    align: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    Text(
        text = if (role.uppercase) text.uppercase() else text,
        modifier = modifier,
        color = color ?: role.color,
        style = if (weight != null) role.style.copy(fontWeight = weight) else role.style,
        textAlign = align,
        maxLines = maxLines,
        overflow = overflow,
        softWrap = maxLines != 1,
    )
}

/** The two surfaces medical data may sit on: both opaque, with a 1 dp edge lit from above, never shadows. */
enum class SurfaceLevel(val fill: Color) { Card(Palette.card), Elevated(Palette.elevated) }

private val edgeBrush = Brush.verticalGradient(listOf(Palette.edgeHighlight, Palette.edgeShade))

fun Modifier.surface(level: SurfaceLevel = SurfaceLevel.Card, radius: Dp = Metrics.cardRadius): Modifier {
    val shape = RoundedCornerShape(radius)
    return this.background(level.fill, shape).border(1.dp, edgeBrush, shape)
}

/** The default text style for anything not given a role: body, primary. */
val DefaultTextStyle: TextStyle get() = TextRole.Body.style.copy(color = Palette.textPrimary)
