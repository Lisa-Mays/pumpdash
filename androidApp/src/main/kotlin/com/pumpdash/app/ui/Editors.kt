package com.pumpdash.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pumpdash.app.AppViewModel
import com.pumpdash.app.UiState
import com.pumpdash.core.presentation.BoardLayout
import com.pumpdash.core.presentation.CardLayout

/** Up and down arrows that move a row one place: the order control on Android. */
@Composable
private fun MoveArrows(title: String, canUp: Boolean, canDown: Boolean, onUp: () -> Unit, onDown: () -> Unit) {
    Row {
        listOf(Triple("arrow.up", canUp, onUp) to "Move $title up", Triple("arrow.down", canDown, onDown) to "Move $title down").forEach { (spec, spoken) ->
            val (symbol, enabled, action) = spec
            Box(
                Modifier.size(44.dp).clickable(enabled = enabled, role = Role.Button, onClick = action).semantics { contentDescription = spoken },
                contentAlignment = Alignment.Center,
            ) { Icon(Symbols.of(symbol), null, Modifier.size(20.dp), tint = if (enabled) Palette.accent else Palette.textTertiary.copy(alpha = 0.4f)) }
        }
    }
}

/**
 * Settings > Home: everything Edit Home arranges, as lists. The board's places
 * first (large tiles, the top bar, the bottom bar, hidden), then the detail
 * cards, their order and which are on Home, then one reset for both.
 */
@Composable
fun HomeEditorScreen(state: UiState, vm: AppViewModel) {
    val board = BoardLayout.parse(state.boardLayout)
    val cards = CardLayout.parse(state.cardsLayout)
    val connected = pumpConnected(state)
    var confirmReset by remember { mutableStateOf(false) }
    fun changeBoard(next: BoardLayout) = vm.setBoardLayout(next.stored)
    fun changeCards(next: CardLayout) = vm.setCardsLayout(next.stored)

    if (confirmReset) {
        ResetHomeDialog(onDismiss = { confirmReset = false }) {
            changeBoard(BoardLayout.standard)
            changeCards(CardLayout.standard)
        }
    }

    SettingsPage(state, "Home", onBack = { vm.back() }, backLabel = "Settings") {
        BoardLayout.Place.entries.forEach { place ->
            item(place.raw) {
                val items = board.items(place)
                ListSection(
                    header = place.title,
                    footer = place.footer,
                    dividerInset = Spacing.m + 22.dp + Spacing.s,
                    rows = if (items.isEmpty()) {
                        listOf({ PlainRow { RoleText(if (place == BoardLayout.Place.Hidden) "Everything is on Home" else "Nothing here", TextRole.Caption) } })
                    } else items.mapIndexed { n, item ->
                        {
                            Row(Modifier.listRow(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                                val off = place == BoardLayout.Place.Hidden
                                Icon(Symbols.of(item.symbol), null, Modifier.width(22.dp).size(20.dp), tint = if (off) Palette.textTertiary else Palette.textSecondary)
                                RoleText(item.title, TextRole.Body, Modifier.weight(1f), color = if (off) Palette.textSecondary else Palette.textPrimary)
                                PlaceMenu(item, place) { changeBoard(board.moving(item, it)) }
                                MoveArrows(item.title, n > 0, n < items.size - 1, { changeBoard(board.movingWithin(item, -1)) }, { changeBoard(board.movingWithin(item, 1)) })
                            }
                        }
                    },
                )
            }
        }
        item("cards") {
            ListSection(
                header = "Detail cards",
                dividerInset = Spacing.m + 22.dp + Spacing.s,
                footer = "Use the arrows to change the order; a hidden card still opens from its board item.",
                rows = cards.order.mapIndexed { n, id ->
                    {
                        val hidden = cards.isHidden(id)
                        val caption = when {
                            hidden -> "Hidden from Home"
                            id.needsPump && !connected -> "Appears once your pump is connected"
                            else -> null
                        }
                        Row(
                            Modifier.listRow(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                        ) {
                            Icon(Symbols.of(id.symbol), null, Modifier.width(22.dp).size(20.dp), tint = if (hidden) Palette.textTertiary else Palette.textSecondary)
                            // The title and its switch are one control, read as the card's name and caption, as on the iPhone.
                            Row(
                                Modifier
                                    .weight(1f)
                                    .toggleable(value = !hidden, role = Role.Switch) { show -> changeCards(cards.withHidden(id, !show)) }
                                    .semantics(mergeDescendants = true) {},
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.tight)) {
                                    RoleText(id.title, TextRole.Body, color = if (hidden) Palette.textSecondary else Palette.textPrimary)
                                    caption?.let { RoleText(it, TextRole.Caption) }
                                }
                            }
                            MoveArrows(id.title, n > 0, n < cards.order.size - 1, { changeCards(cards.moving(id, -1)) }, { changeCards(cards.moving(id, 1)) })
                            Switch(
                                checked = !hidden,
                                onCheckedChange = { show -> changeCards(cards.withHidden(id, !show)) },
                                colors = switchColors(),
                                modifier = Modifier.clearAndSetSemantics { },
                            )
                        }
                    }
                },
            )
        }
        item("reset") {
            ListSection(rows = listOf({
                LinkRow("Reset to default", color = Palette.accent, chevron = false, enabled = !(board.isStandard && cards.isStandard)) { confirmReset = true }
            }))
        }
    }
}

/** Asks before putting every tile, bar item and card back where they started. */
@Composable
fun ResetHomeDialog(onDismiss: () -> Unit, onReset: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.elevated,
        shape = RoundedCornerShape(16.dp),
        title = { Text("Reset Home?", color = Palette.textPrimary, style = Type.of(Type.body, FontWeight.SemiBold)) },
        text = { RoleText("Every tile, bar item and card goes back to where it started.", TextRole.Callout) },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onReset() }) {
                Text("Reset to default", color = Palette.critical, style = Type.of(Type.body, FontWeight.SemiBold))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.accent, style = Type.of(Type.body)) }
        },
    )
}

@Composable
private fun PlaceMenu(item: BoardLayout.Item, place: BoardLayout.Place, onPick: (BoardLayout.Place) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .sizeIn(minHeight = 44.dp)
                .clickable(role = Role.DropdownList, onClickLabel = "Moves it to another place on Home") { open = true }
                .padding(horizontal = Spacing.xxs)
                .semantics { contentDescription = "${item.title}, ${place.choice}" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(place.choice, color = Palette.accent, style = Type.of(Type.subheadline))
            Icon(Symbols.of("chevron.down"), null, Modifier.size(16.dp), tint = Palette.accent)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = Palette.elevated, shape = RoundedCornerShape(14.dp)) {
            BoardLayout.Place.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.choice, style = Type.of(Type.body, if (option == place) FontWeight.SemiBold else FontWeight.Normal)) },
                    trailingIcon = if (option == place) ({ Icon(Symbols.of("checkmark.circle.fill"), null, Modifier.size(18.dp)) }) else null,
                    onClick = { open = false; if (option != place) onPick(option) },
                    colors = MenuDefaults.itemColors(textColor = Palette.textPrimary, trailingIconColor = Palette.accent),
                )
            }
        }
    }
}

@Composable
fun switchColors() = SwitchDefaults.colors(
    checkedTrackColor = Palette.accent,
    checkedThumbColor = Color.White,
    checkedBorderColor = Palette.accent,
    uncheckedTrackColor = Color(0xFF39393D),
    uncheckedThumbColor = Color.White,
    uncheckedBorderColor = Color(0xFF39393D),
)
