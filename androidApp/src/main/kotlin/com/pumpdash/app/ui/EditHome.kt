package com.pumpdash.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/*
 * Edit Home: the pieces every section of Home shares while it is being
 * arranged in place. A remove button on each item, an Add button at the end
 * of each section, and two small drag helpers: one for the cards in the lazy
 * list, one for the tiles and bar items, which sit in ordinary layouts.
 */

/**
 * Dragging one card of a lazy list to a new place among the items with
 * [keys]. The dragged card follows the finger (its translation is kept
 * against the finger, not the list, so scrolling under it leaves it where the
 * finger is); the others animate around it. [onMove] gets the card's key and
 * the position it should take among [keys].
 */
class ListDrag(private val listState: LazyListState, private val scope: CoroutineScope) {
    var key by mutableStateOf<Any?>(null)
        private set
    /** The keys of the cards, in their current order. Set on every composition. */
    var keys: List<Any> = emptyList()
    private var fingerTop by mutableFloatStateOf(0f)
    private var onMove: ((Any, Int) -> Unit)? = null
    private var autoScroll: Job? = null

    private fun info(k: Any) = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == k }

    /** How far down from its own place the card with [itemKey] is drawn right now. */
    fun offsetFor(itemKey: Any): Float {
        if (itemKey != key) return 0f
        val i = info(itemKey) ?: return 0f
        return fingerTop - i.offset
    }

    fun start(itemKey: Any, onMove: (Any, Int) -> Unit) {
        val i = info(itemKey) ?: return
        key = itemKey
        fingerTop = i.offset.toFloat()
        this.onMove = onMove
        autoScroll?.cancel()
        autoScroll = scope.launch {
            while (isActive) {
                val step = edgeScroll()
                if (step != 0f) listState.scrollBy(step)
                delay(16)
            }
        }
    }

    fun drag(dy: Float) {
        val k = key ?: return
        fingerTop += dy
        val i = info(k) ?: return
        val top = fingerTop
        val bottom = top + i.size
        val from = keys.indexOf(k)
        val others = listState.layoutInfo.visibleItemsInfo.filter { it.key in keys && it.key != k }
        // Down: the last card below whose middle the dragged card's bottom has passed.
        // Up: the first card above whose middle its top has passed.
        val target = others.lastOrNull { keys.indexOf(it.key) > from && bottom > it.offset + it.size / 2f }
            ?: others.firstOrNull { keys.indexOf(it.key) < from && top < it.offset + it.size / 2f }
        if (target != null) onMove?.invoke(k, keys.indexOf(target.key))
    }

    fun end() {
        key = null
        autoScroll?.cancel()
        autoScroll = null
    }

    /** Near the list's top or bottom edge, the list scrolls on its own, faster the closer the card is. */
    private fun edgeScroll(): Float {
        val k = key ?: return 0f
        val i = info(k) ?: return 0f
        val li = listState.layoutInfo
        val margin = 180f
        val top = fingerTop
        val bottom = top + i.size
        return when {
            top < li.viewportStartOffset + margin -> -((li.viewportStartOffset + margin - top).coerceAtMost(margin) / 6f)
            bottom > li.viewportEndOffset - margin -> (bottom - (li.viewportEndOffset - margin)).coerceAtMost(margin) / 6f
            else -> 0f
        }
    }
}

@Composable
fun rememberListDrag(listState: LazyListState): ListDrag {
    val scope = rememberCoroutineScope()
    return remember(listState) { ListDrag(listState, scope) }
}

/** Draws the card where [drag] says it is, above the others while it moves. */
fun Modifier.dragged(drag: ListDrag, key: Any): Modifier =
    zIndex(if (drag.key == key) 1f else 0f).graphicsLayer { translationY = drag.offsetFor(key) }

/**
 * Starts a drag of the card with [key]: at once on a handle, after a long
 * press anywhere else, so a plain swipe still scrolls the list.
 */
fun Modifier.dragSource(drag: ListDrag, key: Any, haptics: HapticFeedback, afterLongPress: Boolean, onMove: (Any, Int) -> Unit): Modifier =
    pointerInput(key, afterLongPress) {
        val begin: (Offset) -> Unit = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            drag.start(key, onMove)
        }
        if (afterLongPress) {
            detectDragGesturesAfterLongPress(
                onDragStart = begin, onDragEnd = { drag.end() }, onDragCancel = { drag.end() },
                onDrag = { change, delta -> change.consume(); drag.drag(delta.y) },
            )
        } else {
            detectDragGestures(
                onDragStart = begin, onDragEnd = { drag.end() }, onDragCancel = { drag.end() },
                onDrag = { change, delta -> change.consume(); drag.drag(delta.y) },
            )
        }
    }

/**
 * Dragging a tile or bar item to a new place in its own row or bar. The
 * items report where they are; the dragged one follows the finger, and once
 * its middle is over another item it takes that item's place. [onMove] gets
 * the item's id and the position it should take among [keys].
 */
class BoardDrag {
    var key by mutableStateOf<String?>(null)
        private set
    /** Where each item is on screen, kept up to date by [placed]. */
    val bounds = mutableStateMapOf<String, Rect>()
    private var anchor = Offset.Zero
    private var offset by mutableStateOf(Offset.Zero)
    private var keys: List<String> = emptyList()
    private var onMove: ((String, Int) -> Unit)? = null

    /** How far from its own place the item with [id] is drawn right now. */
    fun offsetFor(id: String): Offset {
        if (id != key) return Offset.Zero
        val r = bounds[id] ?: return Offset.Zero
        return anchor + offset - r.topLeft
    }

    fun start(id: String, keys: List<String>, onMove: (String, Int) -> Unit) {
        val r = bounds[id] ?: return
        key = id
        anchor = r.topLeft
        offset = Offset.Zero
        this.keys = keys
        this.onMove = onMove
    }

    fun drag(delta: Offset, keysNow: List<String>) {
        val k = key ?: return
        keys = keysNow
        offset += delta
        val r = bounds[k] ?: return
        val centre = anchor + offset + Offset(r.width / 2f, r.height / 2f)
        val target = keys.firstOrNull { it != k && bounds[it]?.contains(centre) == true } ?: return
        onMove?.invoke(k, keys.indexOf(target))
    }

    fun end() {
        key = null
    }
}

/** The item with [id] reports its place and is drawn where [drag] says it is. The position is read before the shift, so it never includes it. */
fun Modifier.boardDragged(drag: BoardDrag, id: String): Modifier =
    onGloballyPositioned { drag.bounds[id] = it.boundsInRoot() }
        .zIndex(if (drag.key == id) 1f else 0f)
        .graphicsLayer {
            val o = drag.offsetFor(id)
            translationX = o.x
            translationY = o.y
        }

/** A long press on a tile or bar item starts its drag. */
fun Modifier.boardDragSource(drag: BoardDrag, id: String, haptics: HapticFeedback, keys: () -> List<String>, onMove: (String, Int) -> Unit): Modifier =
    pointerInput(id) {
        detectDragGesturesAfterLongPress(
            onDragStart = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                drag.start(id, keys(), onMove)
            },
            onDragEnd = { drag.end() },
            onDragCancel = { drag.end() },
            onDrag = { change, delta -> change.consume(); drag.drag(delta, keys()) },
        )
    }

/** What Edit Home needs from a tile or bar item: its remove button, its menu, and its drag. */
class BoardEdit(
    val drag: BoardDrag,
    /** The ids of the items in this item's own row or bar, in order. */
    val keys: () -> List<String>,
    val onMove: (String, Int) -> Unit,
    val onRemove: (String) -> Unit,
    /** The other places an item can go: saved name and title. */
    val otherPlaces: (String) -> List<Pair<String, String>>,
    val onMoveTo: (String, String) -> Unit,
    /** The item's name for TalkBack. */
    val label: (String) -> String,
)

/** The small remove button in a corner of an item while Home is being edited. */
@Composable
fun RemoveButton(label: String, modifier: Modifier = Modifier, onRemove: () -> Unit) {
    Box(
        modifier
            .size(32.dp)
            .clickable(role = Role.Button, onClick = onRemove)
            .semantics { contentDescription = "Hide $label from Home" },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(22.dp).background(Palette.page, CircleShape).border(1.dp, Palette.edgeHighlight, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Symbols.of("minus"), null, Modifier.size(14.dp), tint = Palette.textPrimary)
        }
    }
}

/** The drag handle at the end of a card's header while Home is being edited. */
@Composable
fun DragHandle(modifier: Modifier = Modifier) {
    Box(modifier.size(32.dp), contentAlignment = Alignment.Center) {
        Icon(Symbols.of("line.3.horizontal"), null, Modifier.size(22.dp), tint = Palette.textTertiary)
    }
}

/**
 * "Add" at the end of a section while Home is being edited. Opens the
 * [choices] not on Home; nothing to add says so.
 */
@Composable
fun AddButton(what: String, choices: List<Pair<String, String>>, modifier: Modifier = Modifier, onAdd: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier
                .clip(RoundedCornerShape(Metrics.pillRadius))
                .border(1.dp, Palette.accentEdge, RoundedCornerShape(Metrics.pillRadius))
                .clickable(role = Role.Button) { open = true }
                .heightIn(min = 44.dp)
                .padding(horizontal = Spacing.s)
                .semantics { contentDescription = "Add $what" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Symbols.of("plus"), null, Modifier.size(18.dp), tint = Palette.accent)
            Text("  Add", color = Palette.accent, style = Type.of(Type.callout, androidx.compose.ui.text.font.FontWeight.SemiBold))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = Palette.elevated, shape = RoundedCornerShape(14.dp)) {
            if (choices.isEmpty()) {
                DropdownMenuItem(
                    text = { Text("Everything is on Home", style = Type.of(Type.body)) }, onClick = { open = false }, enabled = false,
                    colors = MenuDefaults.itemColors(disabledTextColor = Palette.textTertiary),
                )
            }
            choices.forEach { (id, title) ->
                DropdownMenuItem(
                    text = { Text(title, style = Type.of(Type.body)) },
                    onClick = { open = false; onAdd(id) },
                    colors = MenuDefaults.itemColors(textColor = Palette.textPrimary),
                )
            }
        }
    }
}

/** One entry of an Edit Home menu, with its icon at the end; greyed out when it cannot apply. */
@Composable
private fun EditMenuEntry(text: String, symbol: String?, enabled: Boolean = true, onClick: () -> Unit) {
    val icon: (@Composable () -> Unit)? = symbol?.let { s -> @Composable { Icon(Symbols.of(s), null, Modifier.size(20.dp)) } }
    DropdownMenuItem(
        text = { Text(text, style = Type.of(Type.body)) },
        trailingIcon = icon,
        onClick = onClick,
        enabled = enabled,
        colors = MenuDefaults.itemColors(
            textColor = Palette.textPrimary, trailingIconColor = Palette.textPrimary,
            disabledTextColor = Palette.textTertiary, disabledTrailingIconColor = Palette.textTertiary,
        ),
    )
}

/** A board item's menu while editing: along its row, to the other places, and hide. */
@Composable
fun BoardItemEditMenu(
    open: Boolean,
    onDismiss: () -> Unit,
    canLeft: Boolean,
    canRight: Boolean,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    places: List<Pair<String, String>>,
    onMoveTo: (String) -> Unit,
    onRemove: () -> Unit,
) {
    DropdownMenu(expanded = open, onDismissRequest = onDismiss, containerColor = Palette.elevated, shape = RoundedCornerShape(14.dp)) {
        EditMenuEntry("Move left", "arrow.left", canLeft) { onDismiss(); onLeft() }
        EditMenuEntry("Move right", "arrow.right", canRight) { onDismiss(); onRight() }
        places.forEach { (raw, title) ->
            EditMenuEntry("Move to $title", null) { onDismiss(); onMoveTo(raw) }
        }
        EditMenuEntry("Hide from Home", "minus.circle") { onDismiss(); onRemove() }
    }
}

/** A card's menu while editing: up or down one place, and hide. */
@Composable
fun CardEditMenu(open: Boolean, onDismiss: () -> Unit, canUp: Boolean, canDown: Boolean, onUp: () -> Unit, onDown: () -> Unit, onRemove: () -> Unit) {
    DropdownMenu(expanded = open, onDismissRequest = onDismiss, containerColor = Palette.elevated, shape = RoundedCornerShape(14.dp)) {
        EditMenuEntry("Move up", "arrow.up", canUp) { onDismiss(); onUp() }
        EditMenuEntry("Move down", "arrow.down", canDown) { onDismiss(); onDown() }
        EditMenuEntry("Hide from Home", "minus.circle") { onDismiss(); onRemove() }
    }
}

/**
 * TalkBack's way to move an item without dragging: one place back or on, and
 * hide. Cards move up and down; tiles and bar items, which run across, left and right.
 */
fun Modifier.editActions(
    label: String, canUp: Boolean, canDown: Boolean, onUp: () -> Unit, onDown: () -> Unit, onRemove: () -> Unit,
    across: Boolean = false,
): Modifier =
    semantics {
        contentDescription = label
        customActions = buildList {
            if (canUp) add(CustomAccessibilityAction(if (across) "Move left" else "Move up") { onUp(); true })
            if (canDown) add(CustomAccessibilityAction(if (across) "Move right" else "Move down") { onDown(); true })
            add(CustomAccessibilityAction("Hide from Home") { onRemove(); true })
        }
    }
