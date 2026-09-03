package com.pumpdash.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.pumpdash.core.dashboard.DisplayModel
import kotlin.math.max

/**
 * Glucose line with the in-range band, event markers along the bottom and
 * the basal step trace underneath. Drawn on a Canvas: no chart library, no
 * surprises. Points arrive pre-zoned and pre-formatted from the shared module.
 */
@Composable
fun GlucoseChart(d: DisplayModel, hours: Int, onWindowChange: (Int) -> Unit) {
    val lineColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
    val gridColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
    val basalColor = Color(0xFF3B82F6)

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Glucose", style = MaterialTheme.typography.titleMedium)
                WindowPicker(hours, onWindowChange)
            }

            val nowSec = System.currentTimeMillis() / 1000
            val startSec = nowSec - hours * 3600L
            val span = (hours * 3600L).toFloat()
            val minV = 40f
            val maxV = max(300f, (d.chartPoints.maxOfOrNull { it.value.toFloat() } ?: 200f) + 20f)

            Canvas(Modifier.fillMaxWidth().height(220.dp)) {
                val w = size.width
                val h = size.height
                fun x(epoch: Long) = ((epoch - startSec) / span) * w
                fun y(v: Float) = h * (1f - (v - minV) / (maxV - minV))

                // In-range band and guide lines.
                drawRect(
                    color = Zones.inRange.copy(alpha = 0.12f),
                    topLeft = Offset(0f, y(d.highLine.toFloat())),
                    size = Size(w, y(d.lowLine.toFloat()) - y(d.highLine.toFloat())),
                )
                val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 10f))
                listOf(d.lowLine to Zones.low, d.highLine to Zones.high).forEach { (line, c) ->
                    drawLine(c.copy(alpha = 0.6f), Offset(0f, y(line.toFloat())), Offset(w, y(line.toFloat())), strokeWidth = 2f, pathEffect = dash)
                }
                listOf(100f, 200f, 300f).forEach { g ->
                    if (g < maxV) drawLine(gridColor, Offset(0f, y(g)), Offset(w, y(g)), strokeWidth = 1f)
                }

                // Line then dots.
                val pts = d.chartPoints
                if (pts.size >= 2) {
                    val path = Path()
                    pts.forEachIndexed { i, p ->
                        val px = x(p.epochSeconds); val py = y(p.value.toFloat())
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    drawPath(path, lineColor, style = Stroke(width = 4f))
                }
                pts.forEach { p ->
                    drawCircle(Zones.color(p.zone, lineColor), radius = 6f, center = Offset(x(p.epochSeconds), y(p.value.toFloat())))
                }

                // Markers along the bottom.
                d.chartMarkers.forEach { m ->
                    val mx = x(m.epochSeconds)
                    drawCircle(Zones.marker(m.type), radius = 9f, center = Offset(mx, h - 12f))
                }
            }

            if (d.chartMarkers.isNotEmpty()) {
                Text(
                    d.chartMarkers.joinToString("   ") { "${symbol(it.type)} ${it.label}" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (d.basalPoints.isNotEmpty()) {
                val steps = basalSteps(d, startSec, nowSec)
                val maxRate = max(1f, steps.maxOf { it.second } * 1.2f)
                Canvas(Modifier.fillMaxWidth().height(50.dp)) {
                    val w = size.width
                    val h = size.height
                    fun x(epoch: Long) = ((epoch - startSec) / span) * w
                    fun y(v: Float) = h * (1f - v / maxRate)
                    val path = Path()
                    path.moveTo(x(steps.first().first), h)
                    steps.forEachIndexed { i, (t, r) ->
                        if (i > 0) path.lineTo(x(t), y(steps[i - 1].second))
                        path.lineTo(x(t), y(r))
                    }
                    path.lineTo(w, y(steps.last().second))
                    path.lineTo(w, h)
                    path.close()
                    drawPath(path, basalColor.copy(alpha = 0.25f))
                    drawPath(path, basalColor, style = Stroke(width = 2f))
                }
                Text("Basal, u/h", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun symbol(type: String) = when (type) {
    "Food" -> "●"
    "Correction" -> "▲"
    "AutoCorrection" -> "△"
    "Suspend" -> "⏸"
    "SiteChange" -> "■"
    else -> "○"
}

/** Step series clipped to the window, carrying the rate in effect at the window start. */
private fun basalSteps(d: DisplayModel, startSec: Long, nowSec: Long): List<Pair<Long, Float>> {
    val out = ArrayList<Pair<Long, Float>>()
    var carried = 0f
    for (p in d.basalPoints) {
        if (p.epochSeconds < startSec) { carried = p.value.toFloat(); continue }
        if (out.isEmpty()) out += startSec to carried
        out += p.epochSeconds to p.value.toFloat()
    }
    if (out.isEmpty()) out += startSec to carried
    out += nowSec to out.last().second
    return out
}
