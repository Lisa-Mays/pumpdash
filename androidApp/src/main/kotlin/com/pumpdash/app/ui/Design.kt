package com.pumpdash.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import kotlin.math.max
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
    /**
     * Increase Contrast: on while the phone's contrast setting is raised
     * (Android 14 and later), as the iPhone's Increase Contrast. Every colour
     * below is read while drawing, so screens redraw when it changes.
     */
    var highContrast by mutableStateOf(false)

    /** The dark value, or its high-contrast variant: the iPhone's dark and darkHighContrast. */
    private fun pick(normal: Long, raised: Long) = Color(if (highContrast) raised else normal)

    val accent: Color get() = pick(0xFF40A9F5, 0xFF6BBDF8)
    val teal: Color get() = pick(0xFF35BFA4, 0xFF5ED3BB)
    val caution: Color get() = pick(0xFFF0B65B, 0xFFF6C97D)
    val critical: Color get() = pick(0xFFE66C75, 0xFFF08A92)

    val page: Color get() = Color(0xFF000000)
    /** Primary surface: every card that holds medical data. Opaque. */
    val card: Color get() = pick(0xFF0B0C0F, 0xFF111317)
    /** Elevated surface: tags, badges, meter tracks, overlays on a card. */
    val elevated: Color get() = pick(0xFF1A1C21, 0xFF24272D)
    /** Card edge, lit from above: a little brighter at the top, fading down. */
    val edgeHighlight: Color get() = pick(0xFF232428, 0xFF45484F)
    val edgeShade: Color get() = pick(0xFF1A1B1F, 0xFF34363C)
    /** Chart grid lines and dividers. */
    val gridLine: Color get() = pick(0xFF1C1F24, 0xFF34373E)
    /** A surface tinted toward data blue, and its edge: the IOB pill and the selected chart window. */
    val accentSurface: Color get() = pick(0xFF0B161D, 0xFF0F1D27)
    val accentEdge: Color get() = pick(0xFF1D4459, 0xFF2E6A8A)

    val textPrimary: Color get() = pick(0xFFF1F5F9, 0xFFFFFFFF)
    val textSecondary: Color get() = pick(0xFF95A4B7, 0xFFB4C1D1)
    /** Decorative only (chevrons, separators): never the only carrier of meaning. */
    val textTertiary: Color get() = pick(0xFF6E7D90, 0xFF8D9BAE)

    val cautionSurface: Color get() = pick(0xFF2B241A, 0xFF312C25)
    val criticalSurface: Color get() = pick(0xFF2A191D, 0xFF302428)

    val basal: Color get() = accent
    /** Event markers in lists: monochrome, told apart by symbol. */
    val marker: Color get() = textSecondary
    /** The glucose line between zone-coloured points. */
    val glucoseLine: Color get() = pick(0xFF8C9BAE, 0xFFB4C1D1)

    /** Demo Mode: violet, a colour nothing else in the app uses. */
    val demo: Color get() = pick(0xFFC4A8FF, 0xFFD7C4FF)
    val onDemo: Color get() = Color(0xFF000000)

    /** The colours for one glucose zone. */
    data class Zone(val fill: Color, val ink: Color, val solid: Color, val onSolid: Color, val isUrgent: Boolean)

    private fun zoneOf(normal: Long, raised: Long, urgent: Boolean): Zone {
        val c = pick(normal, raised)
        return Zone(c, c, c, Color.Black, urgent)
    }

    val urgentLow: Zone get() = zoneOf(0xFFE66C75, 0xFFF08A92, true)
    val low: Zone get() = zoneOf(0xFFF59AA0, 0xFFF9B5B9, false)
    val inRange: Zone get() = zoneOf(0xFF35BFA4, 0xFF5ED3BB, false)
    val high: Zone get() = zoneOf(0xFFF0B65B, 0xFFF6C97D, false)
    val urgentHigh: Zone get() = zoneOf(0xFFE8792F, 0xFFF08F4C, true)
    val unknown: Zone get() = Zone(textSecondary, textSecondary, elevated, textPrimary, false)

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
enum class TextRole(val style: TextStyle, private val colorOf: () -> Color, val uppercase: Boolean = false) {
    /** Above a group of cards. */
    Heading(Type.of(Type.title3, FontWeight.SemiBold), { Palette.textPrimary }),
    /** A card or row title. */
    Title(Type.of(Type.body, FontWeight.Medium), { Palette.textPrimary }),
    Body(Type.of(Type.body), { Palette.textPrimary }),
    /** Secondary running text: a trend line, an explanation. */
    Callout(Type.of(Type.subheadline, tnum = true), { Palette.textSecondary }),
    /** The small uppercase label on a card or tile. */
    Label(Type.of(Type.footnote, FontWeight.Medium, tracking = 0.6f), { Palette.textSecondary }, uppercase = true),
    /** Notes, footers, ages. */
    Caption(Type.of(Type.footnote, tnum = true), { Palette.textSecondary }),
    /** A card's main number. */
    Metric(Type.of(Type.title, FontWeight.SemiBold, tnum = true), { Palette.textPrimary }),
    MetricCompact(Type.of(Type.title3, FontWeight.SemiBold, tnum = true), { Palette.textPrimary }),
    /** A number in a row. */
    MetricInline(Type.of(Type.body, tnum = true), { Palette.textPrimary }),
    /** The unit beside a number. */
    Unit(Type.of(Type.subheadline, FontWeight.Medium), { Palette.textSecondary }),
    ;

    /** Read while drawing, so it follows Increase Contrast. */
    val color: Color get() = colorOf()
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
enum class SurfaceLevel {
    Card, Elevated;

    val fill: Color get() = if (this == Card) Palette.card else Palette.elevated
}

fun Modifier.surface(level: SurfaceLevel = SurfaceLevel.Card, radius: Dp = Metrics.cardRadius): Modifier {
    val shape = RoundedCornerShape(radius)
    val edge = Brush.verticalGradient(listOf(Palette.edgeHighlight, Palette.edgeShade))
    return this.background(level.fill, shape).border(1.dp, edge, shape)
}

/** The default text style for anything not given a role: body, primary. */
val DefaultTextStyle: TextStyle get() = TextRole.Body.style.copy(color = Palette.textPrimary)

/**
 * The iPhone's accessibility text sizes (AX1 and up) start at about 1.6 times
 * the default; layouts that put two things side by side stack them from there.
 */
@Composable
fun isAccessibilityTextSize(): Boolean = LocalDensity.current.fontScale >= 1.6f

/** How [SideBySideOrStacked] places its two parts when they fit on one line. */
enum class SideBySide { SpaceBetween, Center }

/**
 * Two parts side by side where both fit at their natural width, the second
 * under the first where they do not: the iPhone's ViewThatFits. Side by side,
 * the second keeps its natural width and the first takes the rest.
 */
@Composable
fun SideBySideOrStacked(
    modifier: Modifier = Modifier,
    gap: Dp = Spacing.s,
    stackedGap: Dp = Spacing.xxs,
    centerVertically: Boolean = true,
    arrangement: SideBySide = SideBySide.SpaceBetween,
    stackedCentered: Boolean = false,
    forceStacked: Boolean = false,
    first: @Composable () -> Unit,
    second: @Composable () -> Unit,
) {
    Layout(
        contents = listOf({ Box { first() } }, { Box { second() } }),
        modifier = modifier,
    ) { (a, b), constraints ->
        val am = a.first()
        val bm = b.first()
        val gapPx = gap.roundToPx()
        val bounded = constraints.hasBoundedWidth
        val w = constraints.maxWidth
        val fits = !forceStacked && (!bounded ||
            am.maxIntrinsicWidth(Constraints.Infinity) + gapPx + bm.maxIntrinsicWidth(Constraints.Infinity) <= w)
        if (fits) {
            val bp = bm.measure(Constraints(maxWidth = if (bounded) w else Constraints.Infinity))
            val room = if (bounded) max(0, w - bp.width - gapPx) else Constraints.Infinity
            val ap = am.measure(Constraints(maxWidth = room))
            val h = max(max(ap.height, bp.height), constraints.minHeight)
            val width = if (bounded) w else ap.width + gapPx + bp.width
            layout(width, h) {
                fun y(p: Placeable) = if (centerVertically) (h - p.height) / 2 else 0
                when (arrangement) {
                    SideBySide.SpaceBetween -> {
                        ap.place(0, y(ap))
                        bp.place(width - bp.width, y(bp))
                    }
                    SideBySide.Center -> {
                        val x = (width - (ap.width + gapPx + bp.width)) / 2
                        ap.place(max(0, x), y(ap))
                        bp.place(max(0, x) + ap.width + gapPx, y(bp))
                    }
                }
            }
        } else {
            val ap = am.measure(Constraints(maxWidth = w))
            val bp = bm.measure(Constraints(maxWidth = w))
            val sgap = stackedGap.roundToPx()
            val h = max(ap.height + sgap + bp.height, constraints.minHeight)
            layout(w, h) {
                ap.place(if (stackedCentered) (w - ap.width) / 2 else 0, 0)
                bp.place(if (stackedCentered) (w - bp.width) / 2 else 0, ap.height + sgap)
            }
        }
    }
}

/**
 * Two cards that share the width equally where both fit at their natural
 * width, else one above the other at full width: the iPhone's ViewThatFits
 * between an HStack and a VStack.
 */
@Composable
fun TwoUpOrStacked(modifier: Modifier = Modifier, gap: Dp = Metrics.cardSpacing, first: @Composable () -> Unit, second: @Composable () -> Unit) {
    Layout(
        contents = listOf({ Box { first() } }, { Box { second() } }),
        modifier = modifier,
    ) { (a, b), constraints ->
        val am = a.first()
        val bm = b.first()
        val w = constraints.maxWidth
        val g = gap.roundToPx()
        val fits = am.maxIntrinsicWidth(Constraints.Infinity) + g + bm.maxIntrinsicWidth(Constraints.Infinity) <= w
        if (fits) {
            val half = (w - g) / 2
            val h = max(am.minIntrinsicHeight(half), bm.minIntrinsicHeight(half))
            val ap = am.measure(Constraints.fixed(half, h))
            val bp = bm.measure(Constraints.fixed(w - g - half, h))
            layout(w, h) {
                ap.place(0, 0)
                bp.place(half + g, 0)
            }
        } else {
            val ap = am.measure(Constraints(minWidth = w, maxWidth = w))
            val bp = bm.measure(Constraints(minWidth = w, maxWidth = w))
            layout(w, ap.height + g + bp.height) {
                ap.place(0, 0)
                bp.place(0, ap.height + g)
            }
        }
    }
}
