package com.pumpdash.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pumpdash.app.AppViewModel
import com.pumpdash.app.Screen
import com.pumpdash.app.UiState
import com.pumpdash.core.dashboard.DisplayModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(state: UiState, vm: AppViewModel) {
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("PumpDash") },
                    actions = {
                        if (state.refreshing) {
                            CircularProgressIndicator(modifier = Modifier.padding(12.dp).width(20.dp).height(20.dp), strokeWidth = 2.dp)
                        } else {
                            IconButton(onClick = { vm.refresh(force = true) }) { Icon(Icons.Default.Refresh, "Refresh") }
                        }
                        IconButton(onClick = { vm.show(Screen.Settings) }) { Icon(Icons.Default.Settings, "Settings") }
                    },
                )
                if (state.demoMode) DemoBar()
            }
        },
    ) { padding ->
        val d = state.display
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (d == null) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
                return@Column
            }
            Banners(state, vm)
            GlucoseHero(d, state.showMmol)
            GlucoseChart(d, state.chartHours) { vm.changeWindow(it) }
            StatsRow(d, state.showMmol)
            if (d.pumpConfigured || state.tandemSignedIn) {
                PumpCards(
                    d,
                    siteShowsDue = state.siteShowsDue,
                    sensorShowsDue = state.sensorShowsDue,
                    onToggleSite = vm::toggleSiteShowsDue,
                    onToggleSensor = vm::toggleSensorShowsDue,
                )
            } else if (!state.demoMode) {
                ConnectCard(
                    title = "Connect your Tandem pump",
                    detail = "Sign in on Tandem's own page. PumpDash never sees your password.",
                    button = "Sign in with Tandem",
                ) { vm.show(Screen.TandemSignIn) }
            }
            Text(
                d.disclaimer,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            // The app's last successful check of Tandem,
            // or "Disconnected - Stale Data" in red once Tandem has missed more than two
            // uploads in a row. A refresh in progress may be about to answer, so it waits for it.
            // "Checked just now", "Checked 1 minute ago", "Checked 5 minutes ago": whole
            // minutes from the shared module, coloured by the same rule as IOB
            // (green to 10 minutes, yellow to 15, red after).
            val missed = d.tandemUpdatesMissed && !state.demoMode && !state.refreshing
            Text(
                when {
                    state.demoMode -> "Demo Mode · not checked"
                    missed -> "Disconnected - Stale Data"
                    d.checkedText.isEmpty() -> if (state.refreshing) "Refreshing" else "Not checked yet"
                    else -> "Checked ${d.checkedText}"
                },
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (missed) FontWeight.SemiBold else null,
                color = when {
                    state.demoMode -> MaterialTheme.colorScheme.onSurfaceVariant
                    missed -> Zones.urgentLow
                    d.checkedText.isEmpty() -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> Zones.age(d.checkAgeTier)
                },
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun Banners(state: UiState, vm: AppViewModel) {
    if (state.tandemNeedsSignIn) {
        Banner("Your Tandem sign-in has expired.", "Sign in") { vm.show(Screen.TandemSignIn) }
    }
    state.problems.forEach { p ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Warning, null, tint = Zones.high)
            Spacer(Modifier.width(8.dp))
            Text(p, style = MaterialTheme.typography.bodySmall, color = Zones.high)
        }
    }
}

@Composable
private fun Banner(text: String, action: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Zones.high.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Button(onClick = onClick) { Text(action) }
    }
}

@Composable
private fun ConnectCard(title: String, detail: String, button: String, onClick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onClick) { Text(button) }
        }
    }
}

@Composable
fun GlucoseHero(d: DisplayModel, showMmol: Boolean) {
    val fallback = MaterialTheme.colorScheme.onSurfaceVariant
    val color = if (d.readingIsStale) fallback else Zones.color(d.zone, fallback)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        // The hero alone (a glance, a screenshot) still says the value is sample data.
        if (d.isDemo) DemoChip()
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (showMmol) d.glucoseMmolText else d.glucoseText, fontSize = 72.sp, fontWeight = FontWeight.Bold, color = color)
            Text(d.trendArrow, fontSize = 44.sp, fontWeight = FontWeight.SemiBold, color = color, modifier = Modifier.padding(bottom = 10.dp))
        }
        Text(if (showMmol) "mmol/L" else "mg/dL", style = MaterialTheme.typography.labelSmall, color = fallback)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (d.readingIsStale && d.glucoseText != "---") Icon(Icons.Default.Warning, null, tint = Zones.high, modifier = Modifier.height(16.dp))
            Text(d.readingAgeText.ifEmpty { "No reading" }, style = MaterialTheme.typography.bodyMedium, color = fallback)
            if (d.readingClockText.isNotEmpty()) Text("· ${d.readingClockText}", style = MaterialTheme.typography.bodyMedium, color = fallback)
            if (d.glucoseSource == "Pump") {
                Text("via pump", style = MaterialTheme.typography.labelSmall, modifier = Modifier
                    .background(fallback.copy(alpha = 0.15f), RoundedCornerShape(50))
                    .padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
        // Out of range said in words too, not by colour alone.
        if (d.zoneLabel.isNotEmpty()) {
            Text(d.zoneLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = color)
        }
        if (d.trendText.isNotEmpty()) {
            // The delta follows the chosen unit, so it never reads mg/dL beside a mmol/L number.
            val delta = if (showMmol) d.deltaMmolText else d.deltaText
            Text(
                if (delta.isEmpty()) d.trendText else "${d.trendText} · $delta",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        val summary = if (showMmol) d.summaryMmolText else d.summaryText
        if (summary.isNotEmpty()) {
            Text(summary, style = MaterialTheme.typography.bodySmall, color = fallback, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
fun StatsRow(d: DisplayModel, showMmol: Boolean) {
    // Judge the pump values by the pump's own report time, not the CGM link.
    val pumpStale = d.pumpFreshness != "Fresh"
    // Average and time in range always cover the last 24 hours, whatever the chart shows.
    val avgLabel = if (showMmol) "24h avg mmol/L" else "24h avg mg/dL"
    val avgValue = if (showMmol) d.averageMmolText else d.averageText
    // IOB is the pump's own number at any age; its colour says how old the report is.
    val iobColor = if (d.iobText == "---") null else Zones.age(d.iobAgeTier)
    val carbsValue = if (d.carbsCoverToday) d.carbsText else "---"
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Stat(avgLabel, avgValue, Modifier.weight(1f))
        Stat("24h in range %", d.timeInRangeText, Modifier.weight(1f))
        Stat("IOB", d.iobText, Modifier.weight(1f), valueColor = iobColor)
        Stat("Carbs today", carbsValue, Modifier.weight(1f), dim = pumpStale)
    }
}

/** [dim]: a last-known value that is no longer current. [valueColor]: a colour that already says how old it is. */
@Composable
private fun Stat(label: String, value: String, modifier: Modifier, dim: Boolean = false, valueColor: Color? = null) {
    Card(modifier = modifier) {
        Column(
            Modifier.padding(vertical = 10.dp).fillMaxWidth().alpha(if (dim) 0.55f else 1f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = valueColor ?: Color.Unspecified)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
fun WindowPicker(hours: Int, onChange: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(3, 6, 12, 24).forEach { h ->
            FilterChip(selected = hours == h, onClick = { onChange(h) }, label = { Text("${h}h") })
        }
    }
}
