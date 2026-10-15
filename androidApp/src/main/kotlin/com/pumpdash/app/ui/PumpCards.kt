package com.pumpdash.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pumpdash.core.dashboard.DisplayModel

/** One labelled value. [onClick] set: tapping switches what the cell shows. */
private data class Cell(
    val label: String,
    val value: String,
    val color: Color,
    val onClick: (() -> Unit)? = null,
    /** Dimmed with the other last-known values; off for a value whose colour already gives its age. */
    val dims: Boolean = true,
)

/**
 * The pump at a glance: insulin on board, pump charge and the insulin left in
 * the cartridge large across the top, the rest below. Site and Sensor switch
 * between the time since the last change and the time until the next when tapped.
 */
@Composable
fun PumpCards(
    d: DisplayModel,
    siteShowsDue: Boolean = false,
    sensorShowsDue: Boolean = false,
    onToggleSite: () -> Unit = {},
    onToggleSensor: () -> Unit = {},
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val normal = MaterialTheme.colorScheme.onSurface
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Pump", style = MaterialTheme.typography.titleMedium)
                // Every pump number comes from its newest report, so its age is shown as prominently as the values.
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("PUMP DATA ", style = MaterialTheme.typography.labelSmall, color = Zones.level(d.pumpDataLevel, muted))
                    Text(d.pumpDataText, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = Zones.level(d.pumpDataLevel, normal))
                }
            }
            // Last-known values are dimmed when old or when the link is down.
            val dim = Modifier.alpha(if (d.pumpIsStale) 0.55f else 1f)
            val headline = listOf(
                // The pump's own IOB at any age, coloured by how old its report is.
                Cell("IOB", d.iobText, if (d.iobText == "---") muted else Zones.age(d.iobAgeTier), dims = false),
                Cell("Pump charge", d.batteryText, Zones.level(d.batteryLevel, normal)),
                // A calculated "0 u" is at the floor, not an empty cartridge: don't flag it red.
                Cell("Insulin", d.insulinText, if (d.insulinAtFloor) normal else Zones.level(d.insulinLevel, normal)),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                headline.forEach { cell ->
                    Column(Modifier.weight(1f).then(if (cell.dims) dim else Modifier)) {
                        Text(cell.label, style = MaterialTheme.typography.labelMedium, color = muted, maxLines = 1)
                        Text(cell.value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = cell.color, maxLines = 1)
                    }
                }
            }
            val cells = listOf(
                Cell("Basal", d.basalText, normal),
                Cell("Control-IQ", if (d.userModeText == "---") d.controlIqText else "${d.controlIqText} · ${d.userModeText}", normal),
                Cell("Last bolus", d.lastBolusText, normal),
                Cell(
                    "Site",
                    if (siteShowsDue) d.siteDueText else d.siteAgeText,
                    if (siteShowsDue) Zones.level(d.siteDueLevel, normal) else normal,
                    onToggleSite,
                ),
                Cell(
                    "Sensor",
                    if (sensorShowsDue) d.sensorDueText else d.cgmSessionAgeText,
                    if (sensorShowsDue) Zones.level(d.sensorDueLevel, normal) else normal,
                    onToggleSensor,
                ),
            )
            cells.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = dim) {
                    pair.forEach { cell ->
                        val tap = cell.onClick
                        val modifier = if (tap != null) {
                            Modifier.weight(1f).clickable(
                                onClickLabel = "switch between time since and time until",
                                role = Role.Button,
                                onClick = tap,
                            )
                        } else {
                            Modifier.weight(1f)
                        }
                        Column(modifier) {
                            Text(cell.label, style = MaterialTheme.typography.labelSmall, color = muted)
                            Text(cell.value, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = cell.color, maxLines = 1)
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            if (d.extendedBolusText.isNotEmpty()) {
                Text(d.extendedBolusText, style = MaterialTheme.typography.bodySmall, color = muted)
            }
            if (d.pumpNoteText.isNotEmpty()) {
                Text(d.pumpNoteText, style = MaterialTheme.typography.bodySmall, color = if (d.pumpIsStale) Zones.high else muted)
            }
        }
    }
}
