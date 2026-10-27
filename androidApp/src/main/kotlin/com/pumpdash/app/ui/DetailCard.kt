package com.pumpdash.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pumpdash.core.presentation.DashboardContent
import com.pumpdash.core.presentation.Words

/**
 * One detail card below the board. Collapsed, it still shows its value and
 * where the value comes from; expanded, it adds the source time, the
 * supporting rows, any lists and a note. Cards open and close independently.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DetailCard(
    card: DashboardContent.Card,
    expanded: Boolean,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    collapsible: Boolean = true,
    onToggle: () -> Unit = {},
    onLongPress: (() -> Unit)? = null,
    /** Set while Home is being edited: the header alone, with a remove button and a drag handle ([handle] starts the drag). */
    onRemove: (() -> Unit)? = null,
    handle: Modifier = Modifier,
) {
    val highlight by animateFloatAsState(if (highlighted) 1f else 0f, tween(if (highlighted) 200 else 600), label = "highlight")
    val shape = RoundedCornerShape(Metrics.cardRadius)
    val longPress by rememberUpdatedState(onLongPress)
    Column(
        modifier
            .fillMaxWidth()
            .surface()
            .border(1.5.dp, Palette.accent.copy(alpha = highlight), shape)
            // The menu opens from a long press anywhere on the card, details included, as on the iPhone.
            .then(if (onLongPress != null) Modifier.pointerInput(Unit) { detectTapGestures(onLongPress = { longPress?.invoke() }) } else Modifier)
            .padding(Metrics.cardPadding),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        val editing = onRemove != null
        val headerMod = if (collapsible && !editing) {
            Modifier
                .combinedClickable(onClick = onToggle, onLongClick = onLongPress)
                .clearAndSetSemantics {
                    heading()
                    role = Role.Button
                    contentDescription = "${card.title}, ${spokenValue(card)}"
                    stateDescription = if (expanded) "expanded" else "collapsed"
                    onClick(label = if (expanded) "Hides details" else "Shows details") { onToggle(); true }
                    if (onLongPress != null) onLongClick(label = "Card options") { onLongPress(); true }
                }
        } else Modifier
        Header(card, expanded && !editing, collapsible && !editing, headerMod, onRemove, handle)
        AnimatedVisibility(
            visible = expanded && !editing,
            enter = fadeIn(tween(250)) + expandVertically(tween(300)),
            exit = fadeOut(tween(200)) + shrinkVertically(tween(250)),
        ) {
            Details(card)
        }
    }
}

/** The card's spoken text without its title, which the label already says. */
private fun spokenValue(card: DashboardContent.Card): String {
    if (!card.spoken.startsWith(card.title)) return card.spoken
    return card.spoken.drop(card.title.length).trimStart(',', ' ').trimEnd(',', ' ')
}

@Composable
private fun Header(
    card: DashboardContent.Card, expanded: Boolean, collapsible: Boolean, modifier: Modifier,
    onRemove: (() -> Unit)? = null, handle: Modifier = Modifier,
) {
    val chevron by animateFloatAsState(if (expanded) 180f else 0f, tween(300), label = "chevron")
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            if (onRemove != null) RemoveButton(card.title, onRemove = onRemove)
            Icon(Symbols.of(card.symbol), null, Modifier.width(22.dp).size(18.dp), tint = Palette.textSecondary)
            RoleText(card.title, TextRole.Title, Modifier.weight(1f))
            if (onRemove != null) {
                DragHandle(handle)
            } else if (collapsible) {
                Icon(Symbols.of("chevron.down"), null, Modifier.size(20.dp).rotate(chevron), tint = Palette.textTertiary)
            }
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(if (card.unit == "%") 1.dp else Spacing.xxs)) {
            FitText(
                card.value,
                color = card.zoneName?.let { Palette.zone(it).ink } ?: card.tone.color(),
                size = Type.title.first, line = Type.title.second, weight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                minScale = 0.6f,
                modifier = Modifier.weight(1f, fill = false),
            )
            card.unit?.let { RoleText(it, TextRole.Unit, Modifier.padding(bottom = 5.dp)) }
            card.badge?.let { Spacer(Modifier.width(2.dp)); TagBadge(it) }
            card.levelWord?.let { LevelTag(it, card.tone == DashboardContent.Tone.Critical) }
        }
        // Glucose: the same status chip as the hero (urgent zones solid).
        card.glucoseChip?.let { GlucoseChip(it, card.zoneName ?: "Unknown") }
        RoleText(card.summary, TextRole.Callout, color = if (card.tone.isWarning) card.tone.color() else Palette.textSecondary)
    }
}

@Composable
private fun Details(card: DashboardContent.Card) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        HorizontalDivider(thickness = 0.5.dp, color = Palette.gridLine)
        card.timestamp?.let { IconLabel(it, "clock", TextRole.Caption) }
        if (card.rows.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                card.rows.forEach { DetailRow(it) }
            }
        }
        card.lists.forEach { DetailList(it) }
        card.note?.let { RoleText(it, TextRole.Caption) }
    }
}

/** A label and its value: side by side where both fit, the value under the label where not. */
@Composable
private fun DetailRow(row: DashboardContent.Row) {
    SideBySideOrStacked(
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "${row.label}, ${Words.speakable(row.value)}" },
        gap = Spacing.s,
        stackedGap = Spacing.tight,
        centerVertically = false,
        first = { RoleText(row.label, TextRole.Callout, Modifier.padding(top = 1.dp)) },
        second = { RoleText(row.value, TextRole.MetricInline, color = row.tone.color(), align = TextAlign.End) },
    )
}

/** A titled list inside a card: recent readings, today's meals, the pump log. */
@Composable
private fun DetailList(section: DashboardContent.ListSection) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        RoleText(section.title, TextRole.Label, Modifier.semantics { heading() })
        if (section.items.isEmpty()) {
            if (section.empty.isNotEmpty()) RoleText(section.empty, TextRole.Callout)
        } else {
            section.items.forEach { item ->
                Row(
                    Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = item.spoken },
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                    verticalAlignment = Alignment.Top,
                ) {
                    item.symbol?.let {
                        Icon(
                            Symbols.of(it), null, Modifier.padding(top = 2.dp).size(18.dp).width(22.dp),
                            tint = if (item.tone == DashboardContent.Tone.Critical) Palette.critical else Palette.marker,
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.tight)) {
                        RoleText(item.title, TextRole.Body, color = item.tone.color())
                        if (item.detail.isNotEmpty()) RoleText(item.detail, TextRole.Callout)
                    }
                    if (item.time.isNotEmpty()) RoleText(item.time, TextRole.MetricInline, color = Palette.textSecondary, maxLines = 1)
                }
            }
        }
    }
}

