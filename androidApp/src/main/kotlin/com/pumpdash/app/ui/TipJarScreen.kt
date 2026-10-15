package com.pumpdash.app.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pumpdash.app.AppViewModel
import com.pumpdash.app.Screen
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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TipJarScreen(state: UiState, vm: AppViewModel) {
    val tips: TipJarViewModel = viewModel()
    val tipState by tips.state.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    val animated = tipArtAnimates()
    val clock = rememberTipClock(animated)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    LaunchedEffect(Unit) { tips.open() }
    // The last outcome belongs to this visit; the next visit starts clean.
    DisposableEffect(Unit) { onDispose { tips.leave() } }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(TipJar.title) },
                    navigationIcon = { IconButton(onClick = { vm.show(Screen.Settings) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                )
                if (state.demoMode) DemoBar()
            }
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(TipJar.intro, style = MaterialTheme.typography.bodyLarge)

            tipState.outcome?.let { outcome ->
                OutcomeCard(outcome, clock, animated, onDismiss = tips::dismissOutcome)
            }

            when (val catalog = tipState.catalog) {
                TipCatalog.Loading -> Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                TipCatalog.Unavailable -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(TipJar.unavailable, style = MaterialTheme.typography.bodyMedium, color = muted)
                    OutlinedButton(onClick = tips::retry) { Text(TipJar.retry) }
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
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        products.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { product ->
                    TipCard(
                        product = product,
                        busy = purchasing == product.option.productId,
                        enabled = purchasing == null,
                        clock = clock,
                        animated = animated,
                        onClick = { onTip(product.option.productId) },
                        modifier = Modifier.weight(1f),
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
    Card(onClick = onClick, enabled = enabled, modifier = modifier) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TipIcon(product.option.productId, clock, animated, Modifier.size(76.dp))
            Text(product.option.title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Surface(
                shape = RoundedCornerShape(50),
                // The theme sets only the green primary; the stock containers would be Material's purple.
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                contentColor = MaterialTheme.colorScheme.primary,
            ) {
                Box(Modifier.heightIn(min = 36.dp).padding(horizontal = 18.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text(product.price, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/** What happened to the last tip. Announced by TalkBack when it appears. */
@Composable
private fun OutcomeCard(outcome: TipOutcome, clock: State<Float>, animated: Boolean, onDismiss: () -> Unit) {
    val colors = when (outcome) {
        TipOutcome.Thanks -> CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
        TipOutcome.Pending -> CardDefaults.cardColors()
        TipOutcome.Failed -> CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    }
    Card(colors = colors, modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
        Row(
            Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (outcome == TipOutcome.Thanks) TipIcon("tip_big", clock, animated, Modifier.size(56.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when (outcome) {
                    TipOutcome.Thanks -> {
                        Text(TipJar.thanksTitle, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        Text(TipJar.thanksBody, style = MaterialTheme.typography.bodyMedium)
                    }
                    TipOutcome.Pending -> Text(TipJar.pending, style = MaterialTheme.typography.bodyMedium)
                    TipOutcome.Failed -> Text(TipJar.failed, style = MaterialTheme.typography.bodyMedium)
                }
            }
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    }
}
