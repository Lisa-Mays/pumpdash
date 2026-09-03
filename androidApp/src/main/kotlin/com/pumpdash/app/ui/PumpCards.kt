package com.pumpdash.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pumpdash.core.dashboard.DisplayModel

@Composable
fun PumpCards(d: DisplayModel) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val normal = MaterialTheme.colorScheme.onSurface
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Pump", style = MaterialTheme.typography.titleMedium)
                Text("upload ${d.lastUploadText}", style = MaterialTheme.typography.labelSmall, color = Zones.level(d.lastUploadLevel, muted))
            }
            val cells = listOf(
                Triple("Insulin", d.insulinText, Zones.level(d.insulinLevel, normal)),
                Triple("Battery", d.batteryText, Zones.level(d.batteryLevel, normal)),
                Triple("IOB", d.iobText, normal),
                Triple("Basal", d.basalText, normal),
                Triple("Control-IQ", if (d.userModeText == "---") d.controlIqText else "${d.controlIqText} · ${d.userModeText}", normal),
                Triple("Last bolus", d.lastBolusText, normal),
                Triple("Site", d.siteAgeText, normal),
                Triple("Sensor", d.cgmSessionAgeText, normal),
            )
            cells.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { (label, value, color) ->
                        Column(Modifier.weight(1f)) {
                            Text(label, style = MaterialTheme.typography.labelSmall, color = muted)
                            Text(value, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
                        }
                    }
                }
            }
            if (d.extendedBolusText.isNotEmpty()) {
                Text(d.extendedBolusText, style = MaterialTheme.typography.bodySmall, color = muted)
            }
        }
    }
}
