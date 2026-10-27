package com.pumpdash.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pumpdash.app.AppTab
import com.pumpdash.app.AppViewModel
import com.pumpdash.app.Screen
import com.pumpdash.app.UiState
import com.pumpdash.core.dashboard.DisplayModel
import com.pumpdash.core.presentation.DayStatsContent
import com.pumpdash.core.presentation.GlucoseZoneRows
import com.pumpdash.core.presentation.HistoryContent
import com.pumpdash.core.presentation.PumpStatusContent
import com.pumpdash.core.presentation.ScreenLayout

/**
 * A compact top bar on the page colour, as the iPhone's inline navigation bar:
 * the title centred, an optional back control and trailing action.
 */
@Composable
fun PageTopBar(
    title: @Composable () -> Unit,
    onBack: (() -> Unit)? = null,
    backLabel: String? = null,
    trailing: @Composable () -> Unit = {},
    /** At the start, where Back would be, on a page with no Back. */
    leading: @Composable () -> Unit = {},
) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(Palette.page)
            .statusBarsPadding()
            .height(48.dp),
    ) {
        if (onBack == null) Box(Modifier.align(Alignment.CenterStart).padding(start = Spacing.xxs)) { leading() }
        if (onBack != null) {
            Row(
                Modifier
                    .align(Alignment.CenterStart)
                    .sizeIn(minHeight = 44.dp, minWidth = 44.dp)
                    .clickable(role = Role.Button, onClick = onBack)
                    .padding(start = Spacing.xxs, end = Spacing.xs)
                    .semantics { contentDescription = "Back" + (backLabel?.let { " to $it" } ?: "") },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Symbols.of("chevron.left"), null, Modifier.size(30.dp), tint = Palette.accent)
                backLabel?.let { Text(it, color = Palette.accent, style = Type.of(Type.body)) }
            }
        }
        // Clear of the back control when there is one, else of the leading and trailing buttons.
        Box(Modifier.align(Alignment.Center).padding(horizontal = if (onBack != null) 96.dp else 72.dp)) { title() }
        Box(Modifier.align(Alignment.CenterEnd).padding(end = Spacing.xxs)) { trailing() }
    }
}

@Composable
fun BarTitle(text: String) {
    Text(
        text, color = Palette.textPrimary, style = Type.of(Type.body, FontWeight.SemiBold), maxLines = 1,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
fun GearButton(onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = "Settings" },
        contentAlignment = Alignment.Center,
    ) { Icon(Symbols.of("gearshape"), null, Modifier.size(24.dp), tint = Palette.textPrimary) }
}

@Composable
fun EditButton(onClick: () -> Unit) {
    Box(
        Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = Spacing.s)
            .semantics { contentDescription = "Edit Home" },
        contentAlignment = Alignment.Center,
    ) { Text("Edit", color = Palette.accent, style = Type.of(Type.body)) }
}

@Composable
fun DoneButton(label: String = "Done", onClick: () -> Unit) {
    Box(
        Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = Spacing.s),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = Palette.accent, style = Type.of(Type.body, FontWeight.SemiBold)) }
}

private data class TabSpec(val tab: AppTab, val title: String, val symbol: String)

private val tabs = listOf(
    TabSpec(AppTab.Home, "Home", "house"),
    TabSpec(AppTab.Trends, "Trends", "chart.xyaxis.line"),
    TabSpec(AppTab.Pump, "Pump", "cross.vial"),
    TabSpec(AppTab.History, "History", "clock.arrow.circlepath"),
)

@Composable
private fun TabBar(selected: AppTab, onSelect: (AppTab) -> Unit) {
    Column(Modifier.fillMaxWidth().background(Palette.card)) {
        HorizontalDivider(thickness = 0.5.dp, color = Palette.edgeHighlight)
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(56.dp)) {
            tabs.forEach { t ->
                val on = t.tab == selected
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .clickable(role = Role.Tab) { onSelect(t.tab) }
                        .semantics { this.selected = on; contentDescription = t.title },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    val color = if (on) Palette.accent else Palette.textSecondary
                    Icon(Symbols.of(t.symbol), null, Modifier.size(24.dp), tint = color)
                    Spacer(Modifier.height(2.dp))
                    Text(t.title, color = color, style = Type.style(10f, 12f, FontWeight.Medium), maxLines = 1)
                }
            }
        }
    }
}

/** The tabs down the side, for a wide screen: a phone on its side, an open foldable or a tablet. */
@Composable
private fun TabRail(selected: AppTab, onSelect: (AppTab) -> Unit) {
    Row(Modifier.fillMaxHeight().background(Palette.card)) {
        Column(
            Modifier.fillMaxHeight().statusBarsPadding().navigationBarsPadding().width(72.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            tabs.forEach { t ->
                val on = t.tab == selected
                Column(
                    Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .clickable(role = Role.Tab) { onSelect(t.tab) }
                        .semantics { this.selected = on; contentDescription = t.title },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    val color = if (on) Palette.accent else Palette.textSecondary
                    Icon(Symbols.of(t.symbol), null, Modifier.size(24.dp), tint = color)
                    Spacer(Modifier.height(2.dp))
                    Text(t.title, color = color, style = Type.style(10f, 12f, FontWeight.Medium), maxLines = 1)
                }
            }
        }
        VerticalDivider(thickness = 0.5.dp, color = Palette.edgeHighlight)
    }
}

/**
 * Root: four tabs, as on the iPhone. Each keeps its own scroll position and
 * open cards while the app runs, across tab switches and full screens such as
 * Settings; tapping the current tab again scrolls it back to the top.
 * Settings is reached from the gear on every tab. In Demo Mode every tab
 * carries the DEMO bar under its top bar.
 */
@Composable
fun TabsRoot(state: UiState, vm: AppViewModel) {
    val homeList = rememberLazyListState()
    val trendsList = rememberLazyListState()
    val pumpList = rememberLazyListState()
    val historyList = rememberLazyListState()
    fun listFor(tab: AppTab) = when (tab) {
        AppTab.Home -> homeList
        AppTab.Trends -> trendsList
        AppTab.Pump -> pumpList
        AppTab.History -> historyList
    }
    // Each tab's own remembered state (Home's open cards) survives switching away and back.
    val tabStates = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()
    val select: (AppTab) -> Unit = { tab ->
        if (tab == state.tab) scope.launch { listFor(tab).animateScrollToItem(0) } else vm.selectTab(tab)
    }
    WithScreenLayout(Modifier.fillMaxSize()) { screen ->
        // Wide: the tabs down the side and no bottom bar. Upright: the bar along the bottom.
        val rail = screen.navigation == ScreenLayout.Navigation.Rail
        Row(Modifier.fillMaxSize()) {
            if (rail) TabRail(state.tab, select)
            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = Palette.page,
                topBar = {
                    Column {
                        PageTopBar(
                            title = {
                                when (state.tab) {
                                    AppTab.Home -> if (state.editingHome) BarTitle("Edit Home") else FreshnessLine(state)
                                    AppTab.Trends -> BarTitle("Trends")
                                    AppTab.Pump -> BarTitle("Pump")
                                    AppTab.History -> BarTitle("History")
                                }
                            },
                            trailing = {
                                if (state.tab == AppTab.Home && state.editingHome) DoneButton { vm.setEditingHome(false) }
                                else GearButton { vm.show(Screen.Settings) }
                            },
                            leading = {
                                // Edit sits opposite the gear, clear of the tab bar at Home's first resting position.
                                if (state.tab == AppTab.Home && !state.editingHome && state.display != null && (state.demoMode || pumpConnected(state))) {
                                    EditButton { vm.setEditingHome(true) }
                                }
                            },
                        )
                        if (state.demoMode) DemoBanner()
                    }
                },
                bottomBar = { if (!rail) TabBar(state.tab, select) },
            ) { padding ->
                Box(Modifier.padding(padding).fillMaxSize().background(Palette.page)) {
                    tabStates.SaveableStateProvider(state.tab) {
                        when (state.tab) {
                            AppTab.Home -> HomeScreen(state, vm, homeList)
                            AppTab.Trends -> TrendsScreen(state, vm, trendsList)
                            AppTab.Pump -> PumpScreen(state, vm, pumpList)
                            AppTab.History -> HistoryScreen(state, vm, historyList)
                        }
                    }
                    // A soft edge under the bar once the list has scrolled, as on the iPhone.
                    if (listFor(state.tab).canScrollBackward) {
                        Box(
                            Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .height(18.dp)
                                .background(Brush.verticalGradient(listOf(Palette.page, Palette.page.copy(alpha = 0f)))),
                        )
                    }
                }
            }
        }
    }
}

/**
 * A tab's list on the page colour, with the page inset. PumpDash updates on
 * its own (on open and in time for each expected upload), so there is no
 * pull to refresh.
 */
@Composable
fun PageList(
    listState: LazyListState = rememberLazyListState(),
    spacing: androidx.compose.ui.unit.Dp = Metrics.cardSpacing,
    content: LazyListScope.() -> Unit,
) {
    // Rows stay at a readable width on a wide screen, centred on the page colour.
    WithScreenLayout(Modifier.fillMaxSize().background(Palette.page)) { screen ->
        LazyColumn(
            Modifier.fillMaxHeight().width(screen.readableWidth.dp).align(Alignment.TopCenter),
            state = listState,
            contentPadding = PaddingValues(start = Metrics.pageInset, end = Metrics.pageInset, top = Spacing.xs, bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(spacing),
            content = content,
        )
    }
}

// ---------- Trends ----------

/**
 * Trends: the chart large, the shared module's sentence about the recent
 * pattern, the 24-hour average and time in range, and the glucose zones the
 * colours and figures use.
 */
@Composable
fun TrendsScreen(state: UiState, vm: AppViewModel, listState: LazyListState = rememberLazyListState()) {
    val d = state.display
    if (d == null) {
        // Loading inside the list, as on the iPhone.
        PageList(listState) { item("loading") { LoadingState("Loading readings") } }
        return
    }
    val metrics = remember(d, state.showMmol) {
        DayStatsContent(DayStatsContent.Input.from(d, state.showMmol)).metrics
            .filter { it.kind == DayStatsContent.Kind.Average || it.kind == DayStatsContent.Kind.TimeInRange }
    }
    fun LazyListScope.cards() {
        item("pattern") {
            DataCard {
                RoleText("Recent pattern", TextRole.Label, Modifier.semantics { heading() })
                val summary = if (state.showMmol) d.summaryMmolText else d.summaryText
                RoleText(patternText(d, summary), TextRole.Body, color = if (summary.isEmpty()) Palette.textSecondary else Palette.textPrimary)
            }
        }
        item("metrics") {
            // Side by side where both fit, else one above the other.
            if (metrics.size == 2) {
                TwoUpOrStacked(
                    Modifier.fillMaxWidth(),
                    first = { MetricCard(metrics[0], Modifier.fillMaxSize()) },
                    second = { MetricCard(metrics[1], Modifier.fillMaxSize()) },
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(Metrics.cardSpacing)) { metrics.forEach { MetricCard(it) } }
            }
        }
        item("zones") { ZonesCard(d) }
    }
    WithScreenLayout(Modifier.fillMaxSize().background(Palette.page)) { screen ->
        if (screen.isSplit) {
            // Wide: the chart on the left, the cards on the right.
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(screen.gap.dp)) {
                Box(Modifier.fillMaxHeight().width(screen.first.dp).padding(start = Metrics.pageInset, top = Spacing.xs)) {
                    GlucoseChartPanel(d, state.chartHours, state.showMmol, { vm.changeWindow(it) }, chartHeight = 320.dp)
                }
                LazyColumn(
                    Modifier.fillMaxHeight().width(screen.second.dp),
                    state = listState,
                    contentPadding = PaddingValues(end = Metrics.pageInset, top = Spacing.xs, bottom = Spacing.xl),
                    verticalArrangement = Arrangement.spacedBy(Metrics.cardSpacing),
                ) { cards() }
            }
        } else {
            PageList(listState) {
                item("chart") {
                    GlucoseChartPanel(d, state.chartHours, state.showMmol, { vm.changeWindow(it) }, chartHeight = 300.dp)
                }
                cards()
            }
        }
    }
}

private fun patternText(d: DisplayModel, summary: String): String = when {
    summary.isNotEmpty() -> summary
    d.glucoseText == "---" -> "No readings yet."
    d.readingIsStale -> "Not described while the reading is not live."
    else -> "No clear pattern to describe right now."
}

@Composable
private fun ZonesCard(d: DisplayModel) {
    val rows = GlucoseZoneRows.rows(d.urgentLowLine, d.lowLine, d.highLine, d.urgentHighLine)
    DataCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoleText("Glucose zones", TextRole.Label, Modifier.weight(1f).semantics { heading() })
            RoleText("mg/dL", TextRole.Caption)
        }
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            rows.forEach { r ->
                Row(
                    Modifier.semantics(mergeDescendants = true) { contentDescription = r.spoken + " milligrams per deciliter" },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                ) {
                    Box(Modifier.size(10.dp).background(Palette.zone(r.id).fill, androidx.compose.foundation.shape.CircleShape))
                    RoleText(r.title, TextRole.Callout, Modifier.weight(1f), color = Palette.textPrimary)
                    RoleText(r.range, TextRole.MetricInline, color = Palette.textSecondary)
                }
            }
        }
        RoleText(
            "The chart's colours and the time-in-range figure use these. Low and high come from your pump profile when it reports them.",
            TextRole.Caption,
        )
    }
}

// ---------- Pump ----------

/** Pump: every pump value in groups, how old the report is, and what is estimated. */
@Composable
fun PumpScreen(state: UiState, vm: AppViewModel, listState: LazyListState = rememberLazyListState()) {
    val d = state.display
    when {
        d == null -> LoadingScreen("Loading pump data")
        !pumpConnected(state) -> SetupOnly(vm)
        else -> {
            val c = remember(d) { PumpStatusContent(PumpStatusContent.Input.from(d)) }
            PageList(listState, spacing = Metrics.sectionSpacing) {
                item("freshness") {
                    ListSection(rows = buildList {
                        add {
                            Column(
                                Modifier.listRow().semantics(mergeDescendants = true) { contentDescription = c.spokenFreshness },
                                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                            ) {
                                if (c.showsFreshness) FreshnessLabel(c.freshness, freshnessKind(c))
                                c.timeLines.forEach { RoleText(it, TextRole.Callout) }
                            }
                        }
                        c.staleNotice?.let { notice ->
                            add {
                                Box(Modifier.fillMaxWidth().background(Palette.cautionSurface)) {
                                    Box(Modifier.listRow()) { IconLabel(notice, "clock.badge.exclamationmark", TextRole.Callout, color = Palette.caution) }
                                }
                            }
                        }
                    })
                }
                c.groups.forEach { g ->
                    item(g.id) {
                        ListSection(header = g.title, footer = g.footer, dividerInset = IconRowInset, rows = g.items.map { item -> { PumpRow(item, c.isStale) } })
                    }
                }
                item("disclaimer") {
                    RoleText(d.disclaimer, TextRole.Caption, Modifier.fillMaxWidth().padding(horizontal = Spacing.m), align = TextAlign.Center)
                }
            }
        }
    }
}

private fun freshnessKind(c: PumpStatusContent): FreshnessKind = when {
    !c.hasData -> FreshnessKind.Unavailable
    c.freshnessLevel == PumpStatusContent.Level.Danger -> FreshnessKind.Late(true)
    c.freshnessLevel == PumpStatusContent.Level.Warn -> FreshnessKind.Late(false)
    c.isStale -> FreshnessKind.Stale
    else -> FreshnessKind.Current
}

@Composable
private fun PumpRow(item: PumpStatusContent.Item, muted: Boolean) {
    val color = when {
        item.ageTier != null -> Palette.age(item.ageTier!!)
        item.valueIsMuted || (muted && !item.keepsLevelWhenStale) -> Palette.textSecondary
        item.level == PumpStatusContent.Level.Ok -> Palette.textPrimary
        else -> Palette.level(item.level.shared)
    }
    InfoRow(
        symbol = item.symbol,
        title = item.label,
        spokenLabel = item.spoken,
        value = item.value,
        valueColor = color,
        badge = if (item.estimated) "Est." else null,
        levelWord = item.levelWord,
        levelIsCritical = item.level == PumpStatusContent.Level.Danger,
        valueDetail = item.detail,
    )
}

@Composable
private fun SetupOnly(vm: AppViewModel) {
    Column(Modifier.fillMaxSize().background(Palette.page).padding(horizontal = Metrics.pageInset).padding(top = Spacing.xs)) {
        TandemSetupCard { vm.show(Screen.TandemSignIn) }
    }
}

// ---------- History ----------

/** History: the pump's log of the last 24 hours by day, newest first, and the latest changes. */
@Composable
fun HistoryScreen(state: UiState, vm: AppViewModel, listState: LazyListState = rememberLazyListState()) {
    val d = state.display
    when {
        d == null -> LoadingScreen("Loading pump events")
        !pumpConnected(state) -> SetupOnly(vm)
        else -> {
            val c = remember(d) { HistoryContent(HistoryContent.Input.from(d)) }
            PageList(listState, spacing = Metrics.sectionSpacing) {
                c.staleNotice?.let { notice ->
                    item("stale") {
                        Box(Modifier.fillMaxWidth().background(Palette.cautionSurface, androidx.compose.foundation.shape.RoundedCornerShape(Metrics.listRadius))) {
                            Box(Modifier.listRow()) { IconLabel(notice, "clock.badge.exclamationmark", TextRole.Callout, color = Palette.caution) }
                        }
                    }
                }
                c.running?.let { r -> item("now") { ListSection(header = "Now", rows = listOf { HistoryRow(r) }) } }
                if (c.isEmpty) item("empty") {
                    EmptyState("tray", "No pump events", "Nothing in the pump's log for the last 24 hours.")
                }
                c.days.forEach { day ->
                    item("day-${day.id}") { ListSection(header = day.title, dividerInset = IconRowInset, rows = day.rows.map { r -> { HistoryRow(r) } }) }
                }
                if (c.latest.isNotEmpty()) item("latest") {
                    ListSection(header = "Latest changes", dividerInset = IconRowInset, rows = c.latest.map { r -> { HistoryRow(r) } })
                }
                item("footer") { RoleText(c.footer, TextRole.Caption, Modifier.padding(horizontal = Spacing.m)) }
            }
        }
    }
}

@Composable
private fun HistoryRow(r: HistoryContent.Row) = InfoRow(
    symbol = r.symbol,
    title = r.title,
    spokenLabel = r.spoken,
    subtitle = r.detail.ifEmpty { null },
    value = r.time.ifEmpty { null },
    valueColor = Palette.textSecondary,
)
