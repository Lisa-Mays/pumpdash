package com.pumpdash.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.activity.compose.BackHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pumpdash.app.AppViewModel
import com.pumpdash.app.Screen
import com.pumpdash.app.UiState
import com.pumpdash.core.dashboard.DisplayModel
import com.pumpdash.core.presentation.BoardLayout
import com.pumpdash.core.presentation.CardLayout
import com.pumpdash.core.presentation.CheckStatusContent
import com.pumpdash.core.presentation.DashboardContent
import com.pumpdash.core.presentation.DashboardContent.CardID
import com.pumpdash.core.presentation.ScreenLayout
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.min

private const val SOURCE_NAME = "Tandem"

/** The app's check line, from one display. */
fun checkContent(d: DisplayModel?, refreshing: Boolean): CheckStatusContent = CheckStatusContent(
    CheckStatusContent.Input(
        checkedText = d?.checkedText ?: "",
        checkedClockText = d?.checkedClockText ?: "",
        checkFreshness = d?.checkFreshness ?: "Unavailable",
        refreshing = refreshing,
        sourceName = SOURCE_NAME,
        checkAgeTier = d?.checkAgeTier ?: "Old",
        pumpDataWords = d?.pumpDataWords ?: "",
        pumpDataClockText = d?.pumpDataClockText ?: "",
        pumpDataAgeTier = d?.pumpDataAgeTier ?: "Old",
    ),
)

/**
 * The centre of Home's top bar. Once the pump data on screen is over 15
 * minutes old it says so in red ("Pump data 20 minutes ago", the same time as
 * PUMP DATA on the board); otherwise it shows the PumpDash wordmark. In Demo
 * Mode it says "Sample data".
 */
@Composable
fun FreshnessLine(state: UiState) {
    if (state.demoMode) {
        Row(
            Modifier.semantics(mergeDescendants = true) { contentDescription = "Demo Mode, sample data" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs + 2.dp),
        ) {
            Icon(Symbols.of("theatermasks.fill"), null, Modifier.size(16.dp), tint = Palette.demo)
            RoleText("Sample data", TextRole.Callout, color = Palette.demo, maxLines = 1)
        }
        return
    }
    val c = checkContent(state.display, state.refreshing)
    if (!c.showsOnHome) {
        // Recent pump data needs no line: the bar shows the PumpDash wordmark, as small as the bar's title text.
        Wordmark(capHeightOf(Type.body.first.sp), Modifier.semantics(mergeDescendants = true) { heading() })
        return
    }
    val kind = c.ageTier?.let { FreshnessKind.Age(it) } ?: FreshnessKind.of(c.freshness)
    // As the iPhone's top line: text grows to about 1.35 times its size, then
    // one line shrinks to 0.8 of that before anything is cut off.
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, min(density.fontScale, 1.35f))) {
        FreshnessLabel(
            c.text, kind,
            Modifier.semantics(mergeDescendants = true) { contentDescription = c.spoken },
            refreshing = state.refreshing, maxLines = 1, shrinkToFit = true,
        )
    }
}

private fun shortClock(epochSeconds: Long): String = DateFormatHolder.clock(epochSeconds)

/** Everything Home shows, from one display and the user's settings. */
fun dashboardContent(state: UiState, d: DisplayModel): DashboardContent {
    val check = checkContent(d, state.refreshing)
    return DashboardContent(
        DashboardContent.Input.from(
            d = d,
            showMmol = state.showMmol,
            checkLine = if (state.demoMode) "Demo Mode · not checked" else check.text,
            problems = state.problems,
            showsPump = pumpConnected(state),
            siteShowsDue = state.siteShowsDue,
            sensorShowsDue = state.sensorShowsDue,
            board = BoardLayout.parse(state.boardLayout),
            clock = ::shortClock,
        ),
    )
}

fun pumpConnected(state: UiState): Boolean = state.display?.pumpConfigured == true || state.tandemSignedIn

/**
 * Home: one scrolling dashboard laid out like the desktop board in phone
 * form. The board stays together at the top (large tiles, the top bar, the
 * glucose reading and chart, the bottom bar); the detail cards start right
 * below it. Tapping anything on the board opens its card, scrolls to it and
 * marks it briefly, except Site and Sensor: a tap switches each between the
 * time since the last change and the time until the next, and a long press
 * opens its card.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(state: UiState, vm: AppViewModel, listState: LazyListState = rememberLazyListState()) {
    val d = state.display
    if (d == null) {
        // Starting, inside the list, as on the iPhone.
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().background(Palette.page)) { item("loading") { LoadingState("Starting") } }
        return
    }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val content = remember(d, state) { dashboardContent(state, d) }
    val layout = remember(state.cardsLayout) { CardLayout.parse(state.cardsLayout) }
    val present = content.cards.map { it.id }
    val shown = layout.shown(present).mapNotNull { id -> content.cards.firstOrNull { it.id == id } }
    val hiddenCount = layout.hiddenCards(present).size
    val nothingConnected = !state.demoMode && !pumpConnected(state)

    var expanded by rememberSaveable { mutableStateOf(setOf<String>()) }
    var highlighted by remember { mutableStateOf<CardID?>(null) }
    var menuFor by remember { mutableStateOf<CardID?>(null) }
    var sheetCard by remember { mutableStateOf<CardID?>(null) }

    // Edit Home: arranging the board and the cards in place. Done (in the bar) or Back leaves it.
    val editing = state.editingHome
    BackHandler(enabled = editing) { vm.setEditingHome(false) }
    val haptics = LocalHapticFeedback.current
    val cardDrag = rememberListDrag(listState)
    val boardDrag = remember { BoardDrag() }
    val boardLayout = remember(state.boardLayout) { BoardLayout.parse(state.boardLayout) }
    val homeEdit: HomeEdit? = if (editing) HomeEdit(content, boardLayout, boardDrag) { vm.setBoardLayout(it.stored) } else null

    // Item positions, for scrolling to a card.
    val signInBanner = state.tandemNeedsSignIn && state.autoSignInFailed && !state.backgroundSignIn
    val banners = (if (signInBanner) 1 else 0) + (if (state.dexcomNeedsSignIn) 1 else 0) + state.problems.size
    val boardIndex = banners + (if (nothingConnected) 1 else 0)
    var arrangement by remember { mutableStateOf(ScreenLayout.Arrangement.Single) }
    // In two columns the cards have their own list, headed only by "Details".
    fun firstCardIndex() = if (arrangement == ScreenLayout.Arrangement.Columns) 1 else boardIndex + 2

    fun open(id: CardID) {
        if (editing) return
        // A hidden card opens in a sheet; so does every card in tabletop, where the cards are off screen.
        if (layout.isHidden(id) || arrangement == ScreenLayout.Arrangement.Tabletop) {
            sheetCard = id
            return
        }
        expanded = expanded + id.raw
        highlighted = id
        val at = shown.indexOfFirst { it.id == id }
        scope.launch {
            if (at >= 0) listState.animateScrollToItem(firstCardIndex() + at, -with(density) { Spacing.xs.roundToPx() })
            delay(1600)
            if (highlighted == id) highlighted = null
        }
    }

    fun toggleTile(id: String) = when (id) {
        "site" -> vm.toggleSiteShowsDue()
        "sensor" -> vm.toggleSensorShowsDue()
        else -> Unit
    }

    fun changeLayout(next: CardLayout) = vm.setCardsLayout(next.stored)
    cardDrag.keys = shown.map { it.id.raw }
    val moveCard: (Any, Int) -> Unit = { key, to -> CardID.of(key as String)?.let { changeLayout(layout.movingShownTo(it, to, present)) } }

    val showsReturn by remember { derivedStateOf { listState.firstVisibleItemIndex > boardIndex } }

    // The parts of the page, shared by every arrangement.
    fun LazyListScope.bannerItems() {
        // Only once the app cannot sign back in by itself; while it is trying,
        // the "Signing back in" note shows instead.
        if (signInBanner) item("signin") {
            StatusBanner(
                "person.crop.circle.badge.exclamationmark", "Your Tandem sign-in has expired.",
                actionTitle = "Sign in", action = { vm.show(Screen.TandemSignIn) },
            )
        }
        if (state.dexcomNeedsSignIn) item("dexcom-signin") {
            StatusBanner(
                "person.crop.circle.badge.exclamationmark", "Dexcom refused the saved password.",
                actionTitle = "Sign in", action = { vm.showDexcomSignIn(fromSettings = false) },
            )
        }
        state.problems.forEachIndexed { n, p ->
            item("problem-$n") { StatusBanner("exclamationmark.triangle", p, BannerKind.Critical) }
        }
        if (nothingConnected) item("setup-top") { TandemSetupCard { vm.show(Screen.TandemSignIn) } }
    }

    fun LazyListScope.detailItems() {
        item("details") {
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                RoleText("Details", TextRole.Label, Modifier.semantics { heading() })
            }
        }

        shown.forEach { card ->
            item(card.id.raw) {
                val key = card.id.raw
                val at = shown.indexOf(card)
                if (editing) {
                    // The header alone, following the finger: at once from the handle, after a long press anywhere else.
                    // A tap opens its menu.
                    Box(
                        Modifier
                            .then(if (cardDrag.key == key) Modifier else Modifier.animateItem())
                            .dragged(cardDrag, key)
                            .clickable(role = Role.Button) { menuFor = card.id }
                            .dragSource(cardDrag, key, haptics, afterLongPress = true, onMove = moveCard)
                            .editActions(
                                label = "${card.title} card, editing",
                                canUp = at > 0, canDown = at < shown.size - 1,
                                onUp = { moveCard(key, at - 1) }, onDown = { moveCard(key, at + 1) },
                                onRemove = { changeLayout(layout.withHidden(card.id, true)) },
                            ),
                    ) {
                        DetailCard(
                            card = card, expanded = false, highlighted = false,
                            onRemove = { changeLayout(layout.withHidden(card.id, true)) },
                            handle = Modifier.dragSource(cardDrag, key, haptics, afterLongPress = false, onMove = moveCard),
                        )
                        CardEditMenu(
                            open = menuFor == card.id,
                            onDismiss = { menuFor = null },
                            canUp = at > 0, canDown = at < shown.size - 1,
                            onUp = { moveCard(key, at - 1) }, onDown = { moveCard(key, at + 1) },
                            onRemove = { changeLayout(layout.withHidden(card.id, true)) },
                        )
                    }
                } else {
                    // Moving or hiding a card animates, as on the iPhone.
                    Box(Modifier.animateItem()) {
                        DetailCard(
                            card = card,
                            expanded = key in expanded,
                            highlighted = highlighted == card.id,
                            onToggle = { expanded = if (key in expanded) expanded - key else expanded + key },
                            onLongPress = { menuFor = card.id },
                        )
                        CardMenu(
                            open = menuFor == card.id,
                            onDismiss = { menuFor = null },
                            canUp = layout.canMove(card.id, -1, present),
                            canDown = layout.canMove(card.id, 1, present),
                            onUp = { changeLayout(layout.movingShown(card.id, -1, present)) },
                            onDown = { changeLayout(layout.movingShown(card.id, 1, present)) },
                            onHide = { changeLayout(layout.withHidden(card.id, true)) },
                            onEdit = { vm.setEditingHome(true) },
                        )
                    }
                }
            }
        }

        if (editing) item("add-card") {
            val choices = layout.hiddenCards(present).map { it.raw to (content.card(it)?.title ?: it.title) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                AddButton("a card", choices) { raw -> CardID.of(raw)?.let { changeLayout(layout.withHidden(it, false)) } }
            }
        }
        if (editing) item("reset-home") {
            var confirmReset by remember { mutableStateOf(false) }
            val standard = layout.isStandard && BoardLayout.parse(state.boardLayout).isStandard
            if (confirmReset) {
                ResetHomeDialog(onDismiss = { confirmReset = false }) {
                    vm.setBoardLayout(BoardLayout.standard.stored)
                    vm.setCardsLayout(CardLayout.standard.stored)
                }
            }
            Box(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(enabled = !standard, role = Role.Button) { confirmReset = true },
                contentAlignment = Alignment.Center,
            ) {
                Text("Reset to default", color = if (standard) Palette.textTertiary else Palette.accent, style = Type.of(Type.callout))
            }
        } else if (hiddenCount > 0) item("hidden") {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button) { vm.setEditingHome(true) },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconLabel(
                    if (hiddenCount == 1) "1 card hidden · Edit Home" else "$hiddenCount cards hidden · Edit Home",
                    "minus.circle", TextRole.Callout, color = Palette.accent,
                )
            }
        }
        item("disclaimer") {
            RoleText(
                d.disclaimer, TextRole.Caption,
                Modifier.fillMaxWidth().padding(horizontal = Spacing.m).padding(top = Spacing.xs),
                align = TextAlign.Center,
            )
        }
    }

    val pagePadding = PaddingValues(start = Metrics.pageInset, end = Metrics.pageInset, top = Spacing.xs, bottom = Spacing.xxl * 2)

    // Named "Home" for TalkBack, as the iPhone's navigation title.
    WithScreenLayout(Modifier.fillMaxSize().background(Palette.page).semantics { paneTitle = "Home" }) { screen ->
        SideEffect { arrangement = screen.arrangement }
        when (screen.arrangement) {
            // A phone held upright: the board, then the cards, in one list.
            ScreenLayout.Arrangement.Single -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxHeight().width(screen.readableWidth.dp).align(Alignment.TopCenter),
                contentPadding = pagePadding,
                verticalArrangement = Arrangement.spacedBy(Metrics.cardSpacing),
            ) {
                bannerItems()
                item("board") { Board(state, d, content, ::open, ::toggleTile, vm, screen.chartHeight.dp, homeEdit) }
                detailItems()
            }
            // Wide or open: the board on the left, the cards on the right.
            ScreenLayout.Arrangement.Columns -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(screen.gap.dp)) {
                LazyColumn(
                    modifier = Modifier.fillMaxHeight().width(screen.first.dp),
                    contentPadding = pagePadding,
                    verticalArrangement = Arrangement.spacedBy(Metrics.cardSpacing),
                ) {
                    bannerItems()
                    item("board") { Board(state, d, content, ::open, ::toggleTile, vm, screen.chartHeight.dp, homeEdit) }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxHeight().width(screen.second.dp),
                    contentPadding = pagePadding,
                    verticalArrangement = Arrangement.spacedBy(Metrics.cardSpacing),
                ) {
                    detailItems()
                }
            }
            // Half open like a laptop: the values above the fold, the chart below it.
            ScreenLayout.Arrangement.Tabletop -> Column(Modifier.fillMaxSize()) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(screen.first.dp),
                    contentPadding = PaddingValues(start = Metrics.pageInset, end = Metrics.pageInset, top = Spacing.xs, bottom = Spacing.xl),
                    verticalArrangement = Arrangement.spacedBy(Metrics.cardSpacing),
                ) {
                    bannerItems()
                    item("glance") {
                        Column(Modifier.fillMaxWidth()) {
                            Glance(state, d, content, ::open, ::toggleTile, homeEdit)
                            BottomBar(content, ::open, ::toggleTile, homeEdit)
                        }
                    }
                }
                Spacer(Modifier.height(screen.gap.dp))
                Box(Modifier.fillMaxWidth().height(screen.second.dp).padding(horizontal = Metrics.pageInset).padding(top = Spacing.xs)) {
                    BoardChart(state, d, content, ::open, vm, screen.chartHeight.dp)
                }
            }
        }

        AnimatedVisibility(
            visible = showsReturn && screen.arrangement == ScreenLayout.Arrangement.Single,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = Metrics.pageInset, bottom = Spacing.m),
        ) {
            Box(
                Modifier
                    .size(44.dp)
                    .background(androidx.compose.ui.graphics.Color(0xF21C1D22), CircleShape)
                    .border(0.5.dp, Palette.edgeHighlight, CircleShape)
                    .clickable(role = Role.Button, onClickLabel = "Scrolls to the glucose overview") {
                        scope.launch { listState.animateScrollToItem(boardIndex) }
                    }
                    .semantics { contentDescription = "Back to top" },
                contentAlignment = Alignment.Center,
            ) { Icon(Symbols.of("arrow.up"), null, Modifier.size(20.dp), tint = Palette.textPrimary) }
        }
    }

    sheetCard?.let { id ->
        HiddenCardSheet(
            card = content.card(id),
            demoMode = state.demoMode,
            hidden = layout.isHidden(id),
            onDismiss = { sheetCard = null },
            onShow = {
                changeLayout(layout.withHidden(id, false))
                sheetCard = null
                expanded = expanded + id.raw
                highlighted = id
                scope.launch {
                    delay(350)
                    val at = CardLayout.parse(vm.state.value.cardsLayout).shown(present).indexOf(id)
                    if (at >= 0) listState.animateScrollToItem(firstCardIndex() + at, -with(density) { Spacing.xs.roundToPx() })
                    delay(1600)
                    if (highlighted == id) highlighted = null
                }
            },
        )
    }
}

/**
 * The board, as on the desktop in phone form: the large tiles, the top bar,
 * the glucose reading and chart on black, then the bottom bar straight under
 * the graph's time axis. Thin full-width rules frame the bars.
 */
@Composable
private fun Board(
    state: UiState,
    d: DisplayModel,
    c: DashboardContent,
    open: (CardID) -> Unit,
    toggle: (String) -> Unit,
    vm: AppViewModel,
    chartHeight: Dp = 150.dp,
    edit: HomeEdit? = null,
) {
    Column(Modifier.fillMaxWidth()) {
        Glance(state, d, c, open, toggle, edit)
        BoardChart(state, d, c, open, vm, chartHeight, Modifier.padding(bottom = Spacing.s))
        BottomBar(c, open, toggle, edit)
    }
}

/**
 * Edit Home's hold on the board: the items of each place by their ids, so a
 * drag, a remove or a move can change the saved layout. The content's lists
 * follow the layout's places item for item, so the two zip together.
 */
class HomeEdit(c: DashboardContent, val layout: BoardLayout, val drag: BoardDrag, val change: (BoardLayout) -> Unit) {
    private val itemOf: Map<String, BoardLayout.Item> = buildMap {
        layout.items(BoardLayout.Place.Large).zip(c.largeTiles).forEach { (item, o) -> put(o.id, item) }
        layout.items(BoardLayout.Place.Top).zip(c.topBar).forEach { (item, o) -> put(o.id, item) }
        layout.items(BoardLayout.Place.Bottom).zip(c.bottomBar).forEach { (item, o) -> put(o.id, item) }
    }

    /** What Add offers: every item not on Home. */
    val addable: List<Pair<String, String>> get() = layout.addable().map { it.raw to it.title }

    fun add(raw: String, to: BoardLayout.Place) = BoardLayout.Item.of(raw)?.let { change(layout.moving(it, to)) }

    fun forPlace(place: BoardLayout.Place, items: List<DashboardContent.OverviewItem>) = BoardEdit(
        drag = drag,
        keys = { items.map { it.id } },
        onMove = { id, to -> itemOf[id]?.let { change(layout.movingWithinTo(it, to)) } },
        onRemove = { id -> itemOf[id]?.let { change(layout.moving(it, BoardLayout.Place.Hidden)) } },
        otherPlaces = { id ->
            BoardLayout.Place.entries.filter { it != place && it != BoardLayout.Place.Hidden }.map { it.raw to it.title.lowercase() }
        },
        onMoveTo = { id, raw -> val item = itemOf[id]; val p = BoardLayout.Place.of(raw); if (item != null && p != null) change(layout.moving(item, p)) },
        label = { id -> itemOf[id]?.title ?: id },
    )
}

/** The large tiles, the top bar and the glucose reading. */
@Composable
private fun Glance(state: UiState, d: DisplayModel, c: DashboardContent, open: (CardID) -> Unit, toggle: (String) -> Unit, edit: HomeEdit? = null) {
    Column(Modifier.fillMaxWidth()) {
        if (c.largeTiles.isNotEmpty()) {
            GlanceTiles(c.largeTiles, open, Modifier.padding(bottom = Spacing.xs), onToggle = toggle, edit = edit?.forPlace(BoardLayout.Place.Large, c.largeTiles))
        }
        if (edit != null) AddRow("Large tiles", edit, BoardLayout.Place.Large)
        if (c.topBar.isNotEmpty()) {
            BarStack(c.topBar, open, Modifier.barRule(top = false).padding(bottom = Spacing.xs), onToggle = toggle, edit = edit?.forPlace(BoardLayout.Place.Top, c.topBar))
        }
        if (edit != null) AddRow("Top bar", edit, BoardLayout.Place.Top)
        GlucoseHero(d, state.showMmol, onOpen = { open(CardID.Glucose) }, modifier = Modifier.padding(vertical = Spacing.s))
    }
}

/** A section's name and its Add button while editing, so an empty section can still be filled. */
@Composable
private fun AddRow(title: String, edit: HomeEdit, place: BoardLayout.Place) {
    Row(Modifier.fillMaxWidth().padding(bottom = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
        RoleText(title, TextRole.Label, Modifier.weight(1f))
        AddButton("to $title", edit.addable) { edit.add(it, place) }
    }
}

@Composable
private fun BoardChart(
    state: UiState, d: DisplayModel, c: DashboardContent, open: (CardID) -> Unit, vm: AppViewModel,
    chartHeight: Dp, modifier: Modifier = Modifier,
) {
    GlucoseChartPanel(
        display = d,
        hours = state.chartHours,
        showMmol = state.showMmol,
        onWindowChange = { vm.changeWindow(it) },
        modifier = modifier,
        chartHeight = chartHeight,
        showsTitle = false,
        showsKey = false,
        onOpenEvents = if (c.card(CardID.Events) == null) null else ({ open(CardID.Events) }),
    )
}

@Composable
private fun BottomBar(c: DashboardContent, open: (CardID) -> Unit, toggle: (String) -> Unit, edit: HomeEdit? = null) {
    if (c.bottomBar.isNotEmpty()) {
        BarStack(
            c.bottomBar, open,
            Modifier.barRule(top = true).barRule(top = false).padding(vertical = Spacing.xs),
            onToggle = toggle,
            edit = edit?.forPlace(BoardLayout.Place.Bottom, c.bottomBar),
        )
    }
    if (edit != null) Box(Modifier.padding(top = Spacing.xs)) { AddRow("Bottom bar", edit, BoardLayout.Place.Bottom) }
}

/** Long press on a card: move it among the shown cards, hide it, or edit Home in place. */
@Composable
private fun CardMenu(
    open: Boolean,
    onDismiss: () -> Unit,
    canUp: Boolean,
    canDown: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onHide: () -> Unit,
    onEdit: () -> Unit,
) {
    DropdownMenu(
        expanded = open,
        onDismissRequest = onDismiss,
        containerColor = Palette.elevated,
        shape = RoundedCornerShape(14.dp),
    ) {
        @Composable
        fun entry(text: String, symbol: String, enabled: Boolean = true, action: () -> Unit) = DropdownMenuItem(
            text = { Text(text, style = Type.of(Type.body)) },
            trailingIcon = { Icon(Symbols.of(symbol), null, Modifier.size(20.dp)) },
            onClick = { onDismiss(); action() },
            enabled = enabled,
            colors = MenuDefaults.itemColors(
                textColor = Palette.textPrimary, trailingIconColor = Palette.textPrimary,
                disabledTextColor = Palette.textTertiary, disabledTrailingIconColor = Palette.textTertiary,
            ),
        )
        entry("Move up", "arrow.up", canUp, onUp)
        entry("Move down", "arrow.down", canDown, onDown)
        entry("Hide from Home", "minus.circle", action = onHide)
        HorizontalDivider(color = Palette.gridLine, thickness = 6.dp)
        entry("Edit Home", "slider.horizontal.3", action = onEdit)
    }
}

/**
 * A hidden card, opened from its board item: the full card, always expanded,
 * half height first and full on a drag, scrolling when it is long. In Demo
 * Mode the DEMO bar sits under the title, as on every screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HiddenCardSheet(card: DashboardContent.Card?, demoMode: Boolean, hidden: Boolean, onDismiss: () -> Unit, onShow: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
        containerColor = Palette.page,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = Metrics.pageInset)) {
                Text(
                    if (hidden) "Hidden from Home" else "Details", color = Palette.textPrimary, style = Type.of(Type.body, FontWeight.SemiBold),
                    modifier = Modifier.align(Alignment.Center).semantics { heading() },
                )
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.CenterEnd)) {
                    Text("Done", color = Palette.accent, style = Type.of(Type.body, FontWeight.SemiBold))
                }
            }
            if (demoMode) DemoBanner()
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Metrics.pageInset)
                    .padding(top = Spacing.s),
                verticalArrangement = Arrangement.spacedBy(Metrics.cardSpacing),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (card != null) {
                    DetailCard(card, expanded = true, highlighted = false, collapsible = false)
                } else {
                    RoleText("No data for this card yet.", TextRole.Callout, Modifier.fillMaxWidth())
                }
                if (hidden) OutlinedButton(
                    onClick = onShow,
                    modifier = Modifier.heightIn(min = 50.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = Palette.accent.copy(alpha = 0.15f), contentColor = Palette.accent),
                    border = null,
                ) { Text("Show on Home", style = Type.of(Type.body, FontWeight.SemiBold)) }
                Spacer(Modifier.heightIn(min = Spacing.m))
            }
        }
    }
}
