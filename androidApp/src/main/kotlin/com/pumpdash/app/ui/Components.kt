package com.pumpdash.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.pumpdash.core.dashboard.AgeTier
import com.pumpdash.core.presentation.ArrowDirection
import com.pumpdash.core.presentation.DayStatsContent
import com.pumpdash.core.presentation.GlucoseHeroContent
import com.pumpdash.core.presentation.HistoryContent
import com.pumpdash.core.presentation.SourceFreshness

private val chipText = Type.of(Type.caption, FontWeight.SemiBold, tracking = 0.4f)

/** A compact status word with an icon. Colour is never the only signal. */
@Composable
fun StatusChip(text: String, symbol: String, foreground: Color, background: Color) {
    Row(
        Modifier
            .background(background, RoundedCornerShape(Metrics.chipRadius))
            .padding(horizontal = Spacing.xs, vertical = Spacing.xxs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xxs + 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Symbols.of(symbol), null, Modifier.size(13.dp), tint = foreground)
        Text(text.uppercase(), color = foreground, style = chipText, maxLines = 1, softWrap = false)
    }
}

/** The hero's chip for a decided state, or nothing when there is nothing to say. */
@Composable
fun GlucoseChip(chip: GlucoseHeroContent.Chip, zoneName: String) {
    val zone = Palette.zone(zoneName)
    when (chip) {
        GlucoseHeroContent.Chip.None -> Unit
        GlucoseHeroContent.Chip.NotLive ->
            StatusChip("Not live", "clock.badge.exclamationmark", Palette.caution, Palette.cautionSurface)
        GlucoseHeroContent.Chip.InRange ->
            StatusChip("In range", "checkmark.circle.fill", zone.ink, zone.fill.copy(alpha = 0.16f))
        is GlucoseHeroContent.Chip.OutOfRange ->
            if (chip.urgent) {
                // Urgent zones: a solid chip, so they differ by fill and not only by hue.
                StatusChip(chip.label, "exclamationmark.triangle.fill", zone.onSolid, zone.solid)
            } else {
                StatusChip(chip.label, "exclamationmark.circle.fill", zone.ink, zone.fill.copy(alpha = 0.16f))
            }
    }
}

/** The DEMO chip beside the glucose number, so the hero alone still says the value is sample data. */
@Composable
fun DemoTag() = Box(Modifier.clearAndSetSemantics { contentDescription = "Demo, sample data" }) {
    StatusChip("Demo", "theatermasks.fill", Palette.onDemo, Palette.demo)
}

/** A small neutral tag beside a value, such as "Est.". */
@Composable
fun TagBadge(text: String) {
    Text(
        text.uppercase(),
        color = Palette.textPrimary,
        style = chipText,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .background(Palette.elevated, RoundedCornerShape(Metrics.chipRadius - 2.dp))
            .padding(horizontal = Spacing.xxs + Spacing.tight, vertical = Spacing.tight),
    )
}

/** A shared Warn/Danger tier in words with an icon, never colour alone. */
@Composable
fun LevelTag(word: String, critical: Boolean) {
    val color = if (critical) Palette.critical else Palette.caution
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xxs), verticalAlignment = Alignment.CenterVertically) {
        Icon(Symbols.of(if (critical) "exclamationmark.triangle.fill" else "exclamationmark.circle.fill"), null, Modifier.size(13.dp), tint = color)
        Text(word, color = color, style = Type.of(Type.caption, FontWeight.SemiBold), maxLines = 1, softWrap = false)
    }
}

/** An icon then text, as an iPhone Label: the icon sized to the text. */
@Composable
fun IconLabel(
    text: String,
    symbol: String,
    role: TextRole,
    modifier: Modifier = Modifier,
    color: Color? = null,
    iconColor: Color? = null,
) {
    val c = color ?: role.color
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Spacing.xxs + 2.dp), verticalAlignment = Alignment.Top) {
        Icon(
            Symbols.of(symbol), null,
            Modifier.padding(top = 2.dp).size((role.style.fontSize.value).dp),
            tint = iconColor ?: c,
        )
        RoleText(text, role, color = c)
    }
}

/**
 * Demo Mode's bar: full width, solid violet, pinned under the top bar of
 * every screen while the app shows sample data. It never scrolls away and
 * cannot be dismissed; only turning Demo Mode off in Settings removes it.
 */
@Composable
fun DemoBanner() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.demo)
            .heightIn(min = 40.dp)
            .padding(horizontal = Metrics.pageInset, vertical = Spacing.xxs)
            .clearAndSetSemantics { contentDescription = "Demo Mode. Every value shown is sample data, not a real reading." },
        contentAlignment = Alignment.Center,
    ) {
        // Side by side where both fit, else stacked and centred, as on the iPhone.
        SideBySideOrStacked(
            gap = Spacing.s,
            stackedGap = Spacing.tight,
            arrangement = SideBySide.Center,
            stackedCentered = true,
            first = { Text("DEMO", color = Palette.onDemo, style = Type.of(Type.title3, FontWeight.Black, tracking = 3f), maxLines = 1, softWrap = false) },
            second = { Text("Sample data · not real readings", color = Palette.onDemo, style = Type.of(Type.subheadline, FontWeight.SemiBold), textAlign = TextAlign.Center) },
        )
    }
}

enum class BannerKind { Caution, Critical }

/** An error or warning state, on an opaque tinted surface. With an action, the whole banner is the button. */
@Composable
fun StatusBanner(
    symbol: String,
    text: String,
    kind: BannerKind = BannerKind.Caution,
    actionTitle: String? = null,
    action: (() -> Unit)? = null,
) {
    val ink = if (kind == BannerKind.Critical) Palette.critical else Palette.caution
    val fill = if (kind == BannerKind.Critical) Palette.criticalSurface else Palette.cautionSurface
    val shape = RoundedCornerShape(Metrics.tileRadius)
    var m = Modifier.fillMaxWidth().clip(shape).background(fill, shape)
    m = if (action != null && actionTitle != null) {
        // The whole banner is the button: read as the message, with the action as its hint.
        m.clickable(role = Role.Button, onClickLabel = actionTitle, onClick = action)
            .clearAndSetSemantics {
                contentDescription = text
                role = Role.Button
                onClick(label = actionTitle) { action(); true }
            }
    } else {
        m.clearAndSetSemantics { contentDescription = text }
    }
    val message: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            Icon(Symbols.of(symbol), null, Modifier.size(20.dp), tint = ink)
            RoleText(text, TextRole.Callout, Modifier.weight(1f), color = Palette.textPrimary)
        }
    }
    val pill: @Composable () -> Unit = {
        Text(
            actionTitle.orEmpty(),
            color = Palette.page,
            style = Type.of(Type.subheadline, FontWeight.SemiBold),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .background(Palette.accent, CircleShape)
                .padding(horizontal = Spacing.s, vertical = Spacing.xs),
        )
    }
    val hasAction = actionTitle != null && action != null
    if (hasAction && isAccessibilityTextSize()) {
        // The action moves under the message at accessibility text sizes.
        Column(m.heightIn(min = 44.dp).padding(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            message()
            pill()
        }
    } else {
        Row(
            m.heightIn(min = 44.dp).padding(Spacing.s),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) { message() }
            if (hasAction) pill()
        }
    }
}

/** How old a piece of data is. One look everywhere. */
sealed interface FreshnessKind {
    data object Current : FreshnessKind
    data object Stale : FreshnessKind
    data class Late(val critical: Boolean) : FreshnessKind
    data object Unavailable : FreshnessKind
    data class Age(val tier: AgeTier) : FreshnessKind

    companion object {
        fun of(f: SourceFreshness): FreshnessKind = when (f) {
            SourceFreshness.Fresh -> Current
            SourceFreshness.Delayed -> Stale
            SourceFreshness.Unavailable -> Unavailable
        }
    }
}

@Composable
fun FreshnessLabel(
    text: String,
    kind: FreshnessKind,
    modifier: Modifier = Modifier,
    refreshing: Boolean = false,
    maxLines: Int = Int.MAX_VALUE,
    /** One line that shrinks to 0.8 of its size before it is cut off, as the iPhone's top line. */
    shrinkToFit: Boolean = false,
) {
    val color = when (kind) {
        FreshnessKind.Current, FreshnessKind.Unavailable -> Palette.textSecondary
        FreshnessKind.Stale -> Palette.caution
        is FreshnessKind.Late -> if (kind.critical) Palette.critical else Palette.caution
        is FreshnessKind.Age -> Palette.age(kind.tier)
    }
    val symbol = when (kind) {
        FreshnessKind.Unavailable -> "minus.circle"
        FreshnessKind.Current -> "clock"
        FreshnessKind.Stale -> "clock.badge.exclamationmark"
        is FreshnessKind.Late -> if (kind.critical) "exclamationmark.triangle.fill" else "exclamationmark.circle.fill"
        is FreshnessKind.Age -> when (kind.tier) {
            AgeTier.Fresh -> "clock"
            AgeTier.Aging -> "clock.badge.exclamationmark"
            AgeTier.Old -> "exclamationmark.triangle.fill"
        }
    }
    val shown = if (text.isEmpty() && refreshing) "Refreshing" else text
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Spacing.xxs), verticalAlignment = Alignment.CenterVertically) {
        if (refreshing) {
            CircularProgressIndicator(Modifier.size(12.dp), color = Palette.textSecondary, strokeWidth = 1.5.dp)
        } else if (shown.isNotEmpty()) {
            Icon(Symbols.of(symbol), null, Modifier.size(13.dp), tint = color)
        }
        if (shown.isNotEmpty()) {
            if (shrinkToFit) {
                val size = TextRole.Caption.style.fontSize.value
                androidx.compose.foundation.text.BasicText(
                    shown,
                    style = TextRole.Caption.style.copy(color = color),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(
                        minFontSize = (size * 0.8f).sp,
                        maxFontSize = size.sp,
                        stepSize = 0.25.sp,
                    ),
                )
            } else {
                RoleText(shown, TextRole.Caption, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** One choice among a few. */
data class SegmentOption<T>(val value: T, val label: String, val spoken: String? = null)

/**
 * The desktop board's window pills ("3h 6h 12h 24h"): the chosen one on a
 * blue-tinted pill, each a 44 dp target. [title] names the group for
 * TalkBack; a light selection tick plays when the choice changes.
 */
@Composable
fun <T> PillPicker(options: List<SegmentOption<T>>, selection: T, onSelect: (T) -> Unit, title: String? = null) {
    val shape = RoundedCornerShape(Metrics.pillRadius - 2.dp)
    val haptic = LocalHapticFeedback.current
    Row(
        Modifier.selectableGroup().semantics { title?.let { contentDescription = it }; isTraversalGroup = true },
        horizontalArrangement = Arrangement.spacedBy(Spacing.tight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { o ->
            val chosen = o.value == selection
            Box(
                Modifier
                    .sizeIn(minWidth = 44.dp, minHeight = 44.dp)
                    .clickable(role = Role.Tab) {
                        if (!chosen) {
                            haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            onSelect(o.value)
                        }
                    }
                    .semantics { selected = chosen; contentDescription = o.spoken ?: o.label },
                contentAlignment = Alignment.Center,
            ) {
                var pill = Modifier.padding(0.dp)
                if (chosen) pill = pill.background(Palette.accentSurface, shape).border(1.dp, Palette.accentEdge, shape)
                Text(
                    o.label,
                    color = if (chosen) Palette.textPrimary else Palette.textSecondary,
                    style = Type.of(Type.footnote, if (chosen) FontWeight.SemiBold else FontWeight.Medium, tnum = true),
                    maxLines = 1,
                    softWrap = false,
                    modifier = pill.padding(horizontal = Spacing.xs + Spacing.tight, vertical = Spacing.xxs + 1.dp),
                )
            }
        }
    }
}

/**
 * A native-style segmented control sized to its content. [title] names it for
 * TalkBack ("Units", "Site change"); a light selection tick plays when the
 * user changes it, the one haptic besides the chart's, as on the iPhone.
 */
@Composable
fun <T> SegmentedPicker(options: List<SegmentOption<T>>, selection: T, onSelect: (T) -> Unit, enabled: Boolean = true, title: String? = null) {
    val track = RoundedCornerShape(9.dp)
    val thumb = RoundedCornerShape(7.dp)
    val haptic = LocalHapticFeedback.current
    Row(
        Modifier
            .background(Color(0xFF1F1F23), track)
            .padding(2.dp)
            .selectableGroup()
            .semantics { title?.let { contentDescription = it }; isTraversalGroup = true },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEach { o ->
            val chosen = o.value == selection
            Box(
                Modifier
                    .clip(thumb)
                    .background(if (chosen) Color(0xFF5A5A5F) else Color.Transparent, thumb)
                    .clickable(enabled = enabled, role = Role.Tab) {
                        if (!chosen) {
                            haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            onSelect(o.value)
                        }
                    }
                    .semantics { selected = chosen; contentDescription = o.spoken ?: o.label }
                    .weight(1f, fill = false)
                    .heightIn(min = 30.dp)
                    .widthIn(min = 56.dp)
                    .padding(horizontal = Spacing.s),
                contentAlignment = Alignment.Center,
            ) {
                // Wraps inside its segment at large text sizes rather than being cut off.
                Text(
                    o.label,
                    color = if (enabled) Palette.textPrimary else Palette.textTertiary,
                    style = Type.of(Type.footnote, if (chosen) FontWeight.SemiBold else FontWeight.Medium),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                )
            }
        }
    }
}

/** A card of related content on the primary surface. */
@Composable
fun DataCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().surface().padding(Metrics.cardPadding),
        verticalArrangement = Arrangement.spacedBy(Metrics.headerSpacing),
        content = content,
    )
}

/** A thin meter, for time in range. */
@Composable
fun MeterBar(fraction: Double, color: Color) {
    Box(Modifier.fillMaxWidth().height(6.dp).background(Palette.elevated, CircleShape)) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0.0, 1.0).toFloat())
                .height(6.dp)
                .background(color, CircleShape),
        )
    }
}

/** A daily metric: label, number with unit, an optional bar, and where it comes from. */
@Composable
fun MetricCard(metric: DayStatsContent.Metric, modifier: Modifier = Modifier) {
    Column(
        modifier
            .surface()
            .heightIn(min = 116.dp * LocalDensity.current.fontScale)
            .padding(Metrics.cardPadding)
            .clearAndSetSemantics { contentDescription = "${metric.spokenLabel}, ${metric.spokenValue}" },
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoleText(metric.label, TextRole.Label, Modifier.weight(1f))
            metric.badge?.let { TagBadge(it) }
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(if (metric.unit == "%") 1.dp else Spacing.xxs)) {
            FitText(
                metric.value,
                color = if (metric.valueIsMuted) Palette.textSecondary else Palette.textPrimary,
                size = Type.title.first, line = Type.title.second, weight = FontWeight.SemiBold,
                minScale = 0.7f,
                modifier = Modifier.weight(1f, fill = false),
            )
            metric.unit?.let { RoleText(it, TextRole.Unit, Modifier.padding(bottom = 4.dp)) }
        }
        metric.barFraction?.let { MeterBar(it, Palette.inRange.fill) }
        Spacer(Modifier.weight(1f, fill = false))
        RoleText(metric.subtitle, TextRole.Caption, color = if (metric.subtitleIsWarning) Palette.caution else Palette.textSecondary)
    }
}

/** Nothing to show yet, said plainly, with the one action that would change that. */
@Composable
fun EmptyState(symbol: String, title: String, message: String, actionTitle: String? = null, action: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().surface().padding(Metrics.cardPadding),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Box(
            Modifier.size(44.dp).background(Palette.elevated, RoundedCornerShape(Metrics.chipRadius + 4.dp)),
            contentAlignment = Alignment.Center,
        ) { Icon(Symbols.of(symbol), null, Modifier.size(22.dp), tint = Palette.accent) }
        RoleText(title, TextRole.Title)
        RoleText(message, TextRole.Callout)
        if (actionTitle != null && action != null) {
            Button(
                onClick = action,
                colors = ButtonDefaults.buttonColors(containerColor = Palette.accent, contentColor = Palette.page),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.padding(top = Spacing.xxs).heightIn(min = 50.dp),
            ) { Text(actionTitle, style = Type.of(Type.body, FontWeight.SemiBold)) }
        }
    }
}

/** The one Tandem setup card, used on Home, Pump and History. */
@Composable
fun TandemSetupCard(onSignIn: () -> Unit) = EmptyState(
    symbol = "link.badge.plus",
    title = "Connect your Tandem pump",
    message = "Sign in on Tandem's own page. Your password goes only to Tandem, and is kept in this phone's secure storage so PumpDash can sign back in for you.",
    actionTitle = "Sign in with Tandem",
    action = onSignIn,
)

/** Waiting for the first data. A spinner and one word. */
@Composable
fun LoadingState(message: String = "Loading") {
    Column(
        Modifier.fillMaxWidth().padding(vertical = Spacing.xxl * 2),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        CircularProgressIndicator(Modifier.size(22.dp), color = Palette.accent, strokeWidth = 2.dp)
        RoleText(message, TextRole.Caption)
    }
}

/** Waiting for the first data, centred on the page. */
@Composable
fun LoadingScreen(message: String) {
    Box(Modifier.fillMaxSize().background(Palette.page), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            CircularProgressIndicator(Modifier.size(22.dp), color = Palette.accent, strokeWidth = 2.dp)
            RoleText(message, TextRole.Caption)
        }
    }
}

/** One symbol per event type, the same on the chart and in History. Tinted on the chart only. */
@Composable
fun EventMarkerGlyph(type: String, tinted: Boolean, size: Dp) {
    Icon(Symbols.of(HistoryContent.symbol(type)), null, Modifier.size(size), tint = if (tinted) eventTint(type) else Palette.marker)
}

fun eventTint(type: String): Color = when (type) {
    "Suspend" -> Palette.critical
    "SiteChange" -> Palette.teal
    else -> Palette.accent
}

/** The trend arrow beside the glucose number; double arrows overlap a little, as CGM apps draw them. */
@Composable
fun TrendGlyph(level: String, fallbackArrow: String, size: Dp, color: Color) {
    val arrow = GlucoseHeroContent.trendArrow(level)
    if (arrow != null) {
        val icon = when (arrow.first) {
            ArrowDirection.Up -> Symbols.of("arrow.up")
            ArrowDirection.UpRight -> Symbols.of("arrow.up.right")
            ArrowDirection.Right -> Symbols.of("arrow.right")
            ArrowDirection.DownRight -> Symbols.of("arrow.down.right")
            ArrowDirection.Down -> Symbols.of("arrow.down")
        }
        if (arrow.second) {
            Box(Modifier.width(size * 1.68f).height(size)) {
                Icon(icon, null, Modifier.size(size), tint = color)
                Icon(icon, null, Modifier.size(size).offset(x = size * 0.68f), tint = color)
            }
        } else {
            Icon(icon, null, Modifier.size(size), tint = color)
        }
    } else if (level != GlucoseHeroContent.UNKNOWN_TREND && fallbackArrow != "?") {
        Text(fallbackArrow, color = color, style = Type.style(size.value * 0.9f, size.value, FontWeight.SemiBold))
    }
}

// ---------- grouped lists, as the iPhone's inset-grouped lists ----------

/** A list section: a label heading, rows on the card surface split by hairlines, and a caption footer. */
@Composable
fun ListSection(
    header: String? = null,
    footer: String? = null,
    /** Where the hairline between rows starts: at the text, past a row's icon. */
    dividerInset: Dp = Spacing.m,
    rows: List<@Composable () -> Unit>,
) {
    Column(Modifier.fillMaxWidth()) {
        if (header != null) {
            RoleText(
                header, TextRole.Label,
                Modifier.padding(start = Spacing.m, end = Spacing.m, bottom = 7.dp).semantics { heading() },
            )
        }
        if (rows.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Metrics.listRadius)).background(Palette.card)) {
                rows.forEachIndexed { i, row ->
                    if (i > 0) HorizontalDivider(Modifier.padding(start = dividerInset), thickness = 0.5.dp, color = Palette.gridLine)
                    row()
                }
            }
        }
        if (footer != null) {
            RoleText(footer, TextRole.Caption, Modifier.padding(start = Spacing.m, end = Spacing.m, top = 7.dp))
        }
    }
}

/** The divider inset for rows that start with a 20 dp icon: past the icon, at the text. */
val IconRowInset = Spacing.m + 20.dp + Spacing.s

/** A row's padding and minimum height inside a ListSection. */
fun Modifier.listRow(onClick: (() -> Unit)? = null, enabled: Boolean = true): Modifier {
    val base = if (onClick != null) this.clickable(enabled = enabled, role = Role.Button, onClick = onClick) else this
    return base.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = Spacing.m, vertical = 11.dp)
}

/**
 * A label with its value on the right: LabeledContent. When the two do not fit
 * on one line (a narrow screen or a large text size), the value goes under the
 * label instead of squeezing it.
 */
@Composable
fun LabeledRow(label: String, value: String, valueColor: Color = Palette.textSecondary, valueRole: TextRole = TextRole.MetricInline) {
    SideBySideOrStacked(
        modifier = Modifier.listRow().semantics(mergeDescendants = true) {},
        gap = Spacing.s,
        stackedGap = Spacing.xxs,
        first = { RoleText(label, TextRole.Body) },
        second = { RoleText(value, valueRole, color = valueColor) },
    )
}

/** A row that opens a page: its title and a chevron. */
@Composable
fun LinkRow(
    title: String, color: Color = Palette.textPrimary, chevron: Boolean = true, enabled: Boolean = true,
    /** An icon at the end instead of the chevron, such as the arrow for a link that leaves the app. */
    trailingSymbol: String? = null,
    onClick: () -> Unit,
) {
    Row(Modifier.listRow(onClick, enabled), verticalAlignment = Alignment.CenterVertically) {
        RoleText(title, TextRole.Body, Modifier.weight(1f), color = if (enabled) color else Palette.textTertiary)
        if (trailingSymbol != null) Icon(Symbols.of(trailingSymbol), null, Modifier.size(18.dp), tint = if (enabled) color else Palette.textTertiary)
        else if (chevron) Icon(Symbols.of("chevron.right"), null, Modifier.size(20.dp), tint = Palette.textTertiary)
    }
}

/** A labelled switch row. */
@Composable
fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, tint: Color = Palette.accent, enabled: Boolean = true) {
    Row(
        Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange).listRow(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        RoleText(title, TextRole.Body, Modifier.weight(1f), color = if (enabled) Palette.textPrimary else Palette.textTertiary)
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = tint,
                checkedThumbColor = Color.White,
                checkedBorderColor = tint,
                uncheckedTrackColor = Color(0xFF39393D),
                uncheckedThumbColor = Color.White,
                uncheckedBorderColor = Color(0xFF39393D),
            ),
        )
    }
}

/** One device or event fact: icon, title (and a line under it), then the value with its tag and detail. */
@Composable
fun InfoRow(
    symbol: String,
    title: String,
    spokenLabel: String,
    subtitle: String? = null,
    value: String? = null,
    valueColor: Color = Palette.textPrimary,
    badge: String? = null,
    levelWord: String? = null,
    levelIsCritical: Boolean = false,
    valueDetail: String? = null,
) {
    Row(
        Modifier.listRow().clearAndSetSemantics { contentDescription = spokenLabel },
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(Symbols.of(symbol), null, Modifier.padding(top = 1.dp).size(20.dp), tint = Palette.marker)
        val titles: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.tight)) {
                RoleText(title, TextRole.Body)
                if (!subtitle.isNullOrEmpty()) RoleText(subtitle, TextRole.Callout)
            }
        }
        if (value != null || levelWord != null || valueDetail != null) {
            // The value block beside the title where both fit, under it where not.
            SideBySideOrStacked(
                modifier = Modifier.weight(1f),
                gap = Spacing.s,
                stackedGap = Spacing.xxs,
                centerVertically = false,
                first = titles,
                second = {
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Spacing.tight)) {
                        if (value != null) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                                RoleText(value, TextRole.MetricInline, color = valueColor, align = TextAlign.End)
                                badge?.let { TagBadge(it) }
                            }
                        }
                        levelWord?.let { LevelTag(it, levelIsCritical) }
                        valueDetail?.let { RoleText(it, TextRole.Caption, align = TextAlign.End) }
                    }
                },
            )
        } else {
            Box(Modifier.weight(1f)) { titles() }
        }
    }
}

/** A row of content with the list row's padding. */
@Composable
fun PlainRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.listRow(), verticalAlignment = Alignment.CenterVertically, content = content)
}

/**
 * One line of tabular numerals that shrinks to fit its width rather than
 * truncating, down to [minScale] of its size, as the iPhone's minimumScaleFactor.
 */
@Composable
fun FitText(
    text: String,
    color: Color,
    size: Float,
    line: Float,
    weight: FontWeight,
    modifier: Modifier = Modifier,
    minScale: Float = 0.5f,
) {
    androidx.compose.foundation.text.BasicText(
        text,
        modifier = modifier,
        // Line height relative to the font, so a shrunk value is shorter as well as narrower
        // and can fit a short space too; at full size it is the same [line].
        style = Type.style(size, line, weight, tnum = true).copy(color = color, lineHeight = (line / size).em),
        maxLines = 1,
        softWrap = false,
        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(
            minFontSize = (size * minScale).sp,
            maxFontSize = size.sp,
            stepSize = 0.5.sp,
        ),
    )
}
