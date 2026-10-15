package com.pumpdash.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pumpdash.core.presentation.DashboardContent
import com.pumpdash.core.presentation.DashboardContent.CardID
import com.pumpdash.core.presentation.DashboardContent.OverviewItem
import kotlin.math.max
import kotlin.math.min

private val barSpacing = 6.dp
private const val TOGGLE_HINT = "Switches between time since the last change and time until the next"

/** The value's colour while current: IOB in data blue, time in range in the in-range ink. */
private fun accentFor(item: OverviewItem): Color = when {
    isIob(item) -> Palette.accent
    item.destination == CardID.TimeInRange -> Palette.inRange.ink
    else -> Palette.textPrimary
}

/** Insulin on board, the one item drawn blue-tinted. */
private fun isIob(item: OverviewItem) = item.id == "iob"

/** Tap opens the card; Site and Sensor switch on tap and open their card from a long press. */
@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.boardTap(item: OverviewItem, onOpen: (CardID) -> Unit, onToggle: ((String) -> Unit)?): Modifier {
    val toggle = if (item.togglesOnTap) onToggle else null
    val toggles = toggle != null
    val tap: () -> Unit = if (toggle != null) ({ toggle(item.id) }) else ({ onOpen(item.destination) })
    return this
        .combinedClickable(
            onClick = tap,
            onLongClick = if (toggles) ({ onOpen(item.destination) }) else null,
        )
        .clearAndSetSemantics {
            contentDescription = item.spoken
            role = Role.Button
            onClick(label = if (toggles) TOGGLE_HINT else "Shows details") { tap(); true }
            if (toggles) customActions = listOf(CustomAccessibilityAction("Show details") { onOpen(item.destination); true })
        }
}

/**
 * One bar of the board: compact items, label and value on one line, as on the
 * desktop. Items keep their own widths and wrap onto another row when the
 * next one doesn't fit; each row then shares what is left, so the bar runs
 * edge to edge.
 */
@Composable
fun BarStack(items: List<OverviewItem>, onOpen: (CardID) -> Unit, modifier: Modifier = Modifier, onToggle: ((String) -> Unit)? = null) {
    BarFlow(barSpacing, barSpacing, modifier) {
        items.forEach { item -> BarItem(item, onOpen, onToggle) }
    }
}

/** A desktop-board pill: "IOB 0.36 u", "BOLUS 3.89 u · 1h ago", "PUMP DATA 34m ago, Late". */
@Composable
private fun BarItem(item: OverviewItem, onOpen: (CardID) -> Unit, onToggle: ((String) -> Unit)?) {
    val shape = RoundedCornerShape(Metrics.pillRadius)
    val highlighted = isIob(item)
    Row(
        Modifier
            .clip(shape)
            .background(if (highlighted) Palette.accentSurface else Palette.card, shape)
            .border(1.dp, if (highlighted) Palette.accentEdge else Palette.edgeHighlight, shape)
            .boardTap(item, onOpen, onToggle)
            .heightIn(min = 44.dp)
            .padding(horizontal = Spacing.xs + Spacing.tight),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xxs + 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(item.label.uppercase(), color = Palette.textSecondary, style = Type.of(Type.caption, FontWeight.Medium, tracking = 0.5f), maxLines = 1, softWrap = false)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(if (item.unit == "%") 1.dp else 2.dp)) {
            Text(
                item.value,
                color = item.tone.color(accentFor(item)),
                style = Type.of(Type.callout, FontWeight.SemiBold, tnum = true),
                maxLines = 1, softWrap = false,
            )
            item.unit?.let {
                Text(it, color = Palette.textSecondary, style = Type.of(Type.caption, FontWeight.Medium), maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 1.dp))
            }
        }
        item.badge?.let { TagBadge(it) }
        item.levelWord?.let { LevelTag(it, item.tone == DashboardContent.Tone.Critical) }
        item.detail?.let {
            Text(
                "· $it",
                color = if (item.tone.isWarning) item.tone.color() else Palette.textSecondary,
                style = Type.of(Type.caption),
                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The board's large tiles: the values checked most, up to three to a row,
 * sharing the width equally; more start a new row, and a short last row keeps
 * the same tile width.
 */
@Composable
fun GlanceTiles(items: List<OverviewItem>, onOpen: (CardID) -> Unit, modifier: Modifier = Modifier, onToggle: ((String) -> Unit)? = null) {
    val columns = max(1, min(items.size, 3))
    Column(modifier, verticalArrangement = Arrangement.spacedBy(barSpacing)) {
        items.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(barSpacing)) {
                row.forEach { item -> GlanceTile(item, onOpen, onToggle, Modifier.weight(1f).fillMaxHeight()) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun GlanceTile(item: OverviewItem, onOpen: (CardID) -> Unit, onToggle: ((String) -> Unit)?, modifier: Modifier) {
    val shape = RoundedCornerShape(Metrics.tileRadius)
    val highlighted = isIob(item)
    Column(
        modifier
            .clip(shape)
            .background(if (highlighted) Palette.accentSurface else Palette.card, shape)
            .border(1.dp, if (highlighted) Palette.accentEdge else Palette.edgeHighlight, shape)
            .boardTap(item, onOpen, onToggle)
            .heightIn(min = 88.dp)
            .padding(Spacing.s),
        verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
    ) {
        Text(item.label.uppercase(), color = Palette.textSecondary, style = Type.of(Type.caption, FontWeight.Medium, tracking = 0.5f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(if (item.unit == "%") 1.dp else Spacing.tight)) {
            FitText(
                item.value,
                color = item.tone.color(accentFor(item)),
                size = Type.largeTitle.first, line = Type.largeTitle.second, weight = FontWeight.Bold,
                modifier = Modifier.weight(1f, fill = false),
            )
            item.unit?.let {
                Text(it, color = Palette.textSecondary, style = Type.of(Type.subheadline, FontWeight.Medium), maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 4.dp))
            }
        }
        if (item.badge != null || item.levelWord != null || item.detail != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xxs), verticalAlignment = Alignment.CenterVertically) {
                item.badge?.let { TagBadge(it) }
                item.levelWord?.let { LevelTag(it, item.tone == DashboardContent.Tone.Critical) }
                item.detail?.let {
                    Text(
                        it, color = if (item.tone.isWarning) item.tone.color() else Palette.textSecondary,
                        style = Type.of(Type.caption), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * A bar's rule: a thin line along one edge that runs the full width of the
 * screen, past the page inset, as the desktop board's bars do.
 */
fun Modifier.barRule(top: Boolean, inset: Dp = Metrics.pageInset): Modifier = drawBehind {
    val y = if (top) 0.5f else size.height - 0.5f
    val pad = inset.toPx()
    drawLine(Palette.gridLine, Offset(-pad, y), Offset(size.width + pad, y), strokeWidth = 1.dp.toPx())
}

/**
 * Items at their own widths, wrapping onto a new row when the next one
 * doesn't fit; each row shares its leftover space equally, and its items take
 * the row's tallest height. An item wider than the bar gets the bar.
 */
@Composable
fun BarFlow(spacing: Dp, rowSpacing: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val width = constraints.maxWidth
        val gap = spacing.roundToPx()
        val rowGap = rowSpacing.roundToPx()
        val ideal = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }

        class Line(val indices: List<Int>, val widths: List<Int>, val height: Int)

        fun line(indices: List<Int>): Line {
            val natural = indices.sumOf { ideal[it] } + gap * (indices.size - 1)
            val extra = max(0, width - natural) / indices.size
            val widths = indices.map { min(width, ideal[it] + extra) }
            val height = indices.zip(widths).maxOf { (i, w) -> measurables[i].maxIntrinsicHeight(w) }
            return Line(indices, widths, height)
        }

        val lines = mutableListOf<Line>()
        var current = mutableListOf<Int>()
        var used = 0
        ideal.forEachIndexed { i, w ->
            val needed = if (current.isEmpty()) w else used + gap + w
            if (current.isNotEmpty() && needed > width) {
                lines += line(current)
                current = mutableListOf(i)
                used = w
            } else {
                current += i
                used = needed
            }
        }
        if (current.isNotEmpty()) lines += line(current)

        val placeables = arrayOfNulls<androidx.compose.ui.layout.Placeable>(measurables.size)
        lines.forEach { l -> l.indices.zip(l.widths).forEach { (i, w) -> placeables[i] = measurables[i].measure(Constraints.fixed(w, l.height)) } }
        val total = lines.sumOf { it.height } + rowGap * max(0, lines.size - 1)
        layout(width, total) {
            var y = 0
            lines.forEach { l ->
                var x = 0
                l.indices.zip(l.widths).forEach { (i, w) ->
                    placeables[i]!!.place(x, y)
                    x += w + gap
                }
                y += l.height + rowGap
            }
        }
    }
}
