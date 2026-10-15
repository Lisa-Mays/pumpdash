package com.pumpdash.app.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pumpdash.app.AppViewModel
import com.pumpdash.app.TipCatalog
import com.pumpdash.app.TipJarViewModel
import com.pumpdash.app.TipOutcome
import com.pumpdash.app.TipProduct
import com.pumpdash.app.UiState
import com.pumpdash.core.tips.TipJar

/**
 * Settings > Tip Jar: four optional tips, each a Google Play one-time product.
 * Prices are Play's, in the user's currency. The wording comes from the shared
 * module so iPhone and Android say the same thing.
 */
@Composable
fun TipJarScreen(state: UiState, vm: AppViewModel) {
    val tips: TipJarViewModel = viewModel()
    val tipState by tips.state.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    val animated = tipArtAnimates()
    val clock = rememberTipClock(animated)

    LaunchedEffect(Unit) { tips.open() }
    // The last outcome belongs to this visit; the next visit starts clean.
    DisposableEffect(Unit) { onDispose { tips.leave() } }

    Scaffold(
        containerColor = Palette.page,
        topBar = {
            Column {
                PageTopBar(title = { BarTitle(TipJar.title) }, onBack = { vm.back() }, backLabel = "Settings")
                if (state.demoMode) DemoBanner()
            }
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().background(Palette.page).verticalScroll(rememberScrollState())
                .padding(horizontal = Metrics.pageInset, vertical = Spacing.m),
            verticalArrangement = Arrangement.spacedBy(Spacing.l),
        ) {
            RoleText(TipJar.intro, TextRole.Body)

            tipState.outcome?.let { outcome ->
                OutcomeCard(outcome, clock, animated, onDismiss = tips::dismissOutcome)
            }

            when (val catalog = tipState.catalog) {
                TipCatalog.Loading -> Box(Modifier.fillMaxWidth().heightIn(min = 160.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(22.dp), color = Palette.accent, strokeWidth = 2.dp)
                }
                TipCatalog.Unavailable -> Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    RoleText(TipJar.unavailable, TextRole.Callout)
                    TextButton(onClick = tips::retry) { Text(TipJar.retry, color = Palette.accent, style = Type.of(Type.body)) }
                }
                is TipCatalog.Ready -> TipGrid(
                    products = catalog.products,
                    purchasing = tipState.purchasing,
                    clock = clock,
                    animated = animated,
                    onTip = { id -> activity?.let { tips.tip(it, id) } },
                )
            }
        }
    }
}

/** Two tips per row, smallest first. */
@Composable
private fun TipGrid(
    products: List<TipProduct>,
    purchasing: String?,
    clock: State<Float>,
    animated: Boolean,
    onTip: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.cardSpacing)) {
        products.chunked(2).forEach { row ->
            Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(Metrics.cardSpacing)) {
                row.forEach { product ->
                    TipCard(
                        product = product,
                        busy = purchasing == product.option.productId,
                        enabled = purchasing == null,
                        clock = clock,
                        animated = animated,
                        onClick = { onTip(product.option.productId) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
                // An odd last tip keeps its half width.
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TipCard(
    product: TipProduct,
    busy: Boolean,
    enabled: Boolean,
    clock: State<Float>,
    animated: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(Metrics.cardRadius))
            .surface()
            .clickable(enabled = enabled, onClick = onClick)
            .clearAndSetSemantics { contentDescription = "${product.option.title} tip, ${product.price}"; role = Role.Button }
            .padding(horizontal = Spacing.s, vertical = Spacing.m),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        TipIcon(product.option.productId, clock, animated, Modifier.size(76.dp))
        RoleText(product.option.title, TextRole.Title, align = TextAlign.Center)
        val pill = RoundedCornerShape(50)
        Box(
            Modifier
                .background(Palette.accentSurface, pill)
                .border(1.dp, Palette.accentEdge, pill)
                .padding(horizontal = Spacing.m, vertical = Spacing.xs),
            contentAlignment = Alignment.Center,
        ) {
            // Holds the pill's width while the spinner shows.
            Text(product.price, color = if (busy) Color.Transparent else Palette.accent, style = TextRole.MetricInline.style)
            if (busy) CircularProgressIndicator(Modifier.size(16.dp), color = Palette.accent, strokeWidth = 2.dp)
        }
    }
}

/** What happened to the last tip. Announced by TalkBack when it appears. */
@Composable
private fun OutcomeCard(outcome: TipOutcome, clock: State<Float>, animated: Boolean, onDismiss: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .surface(if (outcome == TipOutcome.Failed) SurfaceLevel.Elevated else SurfaceLevel.Card, Metrics.tileRadius)
            .padding(Metrics.cardPadding)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        if (outcome == TipOutcome.Thanks) TipIcon("tip_big", clock, animated, Modifier.size(56.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
            when (outcome) {
                TipOutcome.Thanks -> {
                    RoleText(TipJar.thanksTitle, TextRole.Heading, Modifier.semantics { heading() })
                    RoleText(TipJar.thanksBody, TextRole.Callout)
                }
                TipOutcome.Pending -> RoleText(TipJar.pending, TextRole.Callout)
                TipOutcome.Failed -> RoleText(TipJar.failed, TextRole.Callout, color = Palette.critical)
            }
        }
        TextButton(onClick = onDismiss) { Text("Close", color = Palette.accent, style = Type.of(Type.subheadline, FontWeight.Medium)) }
    }
}
