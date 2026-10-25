package com.pumpdash.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pumpdash.core.dashboard.DisplayModel
import com.pumpdash.core.presentation.ChartWords
import com.pumpdash.core.presentation.EventLaneLayout
import com.pumpdash.core.presentation.HistoryContent
import com.pumpdash.core.presentation.Words
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private val windowOptions = listOf(3, 6, 12, 24).map { SegmentOption(it, "${it}h", "$it hours") }

/** Between the plot and its labels. Every lane reserves the same label width, so a time on one lane sits above the same time on the others. */
private val axisGap = 6.dp
private val basalLaneHeight = 40.dp
private val axisLineColor: Color get() = Palette.textTertiary.copy(alpha = 0.55f)

private class Plotted(val epochSeconds: Long, val value: Double, val segment: Int, val zoneName: String)
private class Marker(val id: String, val epochSeconds: Long, val type: String, val title: String, val detail: String, val whenText: String)
private class Step(val epochSeconds: Long, val rate: Double)
private class Tick(val epochSeconds: Long, val labelled: Boolean)

private class Derived(
    val plotted: List<Plotted>,
    val start: Long,
    val end: Long,
    val yFloor: Double,
    val yTop: Double,
    val lowLine: Double,
    val highLine: Double,
    val urgentLowLine: Double,
    val yAxisValues: List<Double>,
    val topTick: Double,
    val usualTop: Double,
    val markers: List<Marker>,
    val steps: List<Step>,
    val ticks: List<Tick>,
    val unitLabel: String,
    val mmol: Boolean,
    val spoken: String,
) {
    val hasEvents get() = markers.isNotEmpty()
    /** Basal arrives bounded at the pump's last report; past it the rate is unknown, so nothing is drawn. */
    val hasBasal get() = steps.size >= 2
    val gridTimes get() = ticks.filter { it.labelled }.map { it.epochSeconds }
    fun x(epochSeconds: Long, plotW: Float): Float = ((epochSeconds - start).toDouble() / max(1L, end - start) * plotW).toFloat()
}

/** Hours between time labels: four or five labels in any window. */
private fun strideHours(hours: Int) = when {
    hours <= 3 -> 1
    hours <= 6 -> 2
    hours <= 12 -> 3
    else -> 6
}

/** Every half hour at 3 h and every hour above, labelled on whole multiples of the label interval. */
private fun timeTicks(start: Long, end: Long, hours: Int, zone: ZoneId): List<Tick> {
    val step = if (hours <= 3) 30 * 60L else 60 * 60L
    val every = strideHours(hours)
    var t = Instant.ofEpochSecond(start).atZone(zone).truncatedTo(ChronoUnit.HOURS).toEpochSecond()
    while (t < start) t += step
    val out = mutableListOf<Tick>()
    while (t <= end && out.size < 200) {
        val z = Instant.ofEpochSecond(t).atZone(zone)
        out += Tick(t, z.minute == 0 && z.hour % every == 0)
        t += step
    }
    return out
}

private fun shortTime(epochSeconds: Long): String = DateFormatHolder.clock(epochSeconds)

private fun axisNumber(v: Double, mmol: Boolean) = if (mmol) Words.oneDecimal(v) else v.toInt().toString()

private fun derive(d: DisplayModel, hours: Int, mmol: Boolean): Derived {
    val plotted = d.chartPoints.map { Plotted(it.epochSeconds, if (mmol) it.valueMmol else it.value, it.segment, it.zone) }
    val start = d.chartStartEpochSeconds
    val end = max(d.chartEndEpochSeconds, start + 60)
    val yFloor = if (mmol) d.chartFloorMmol else d.chartFloor
    val yTop = if (mmol) d.chartTopMmol else d.chartTop
    val topTick = if (mmol) d.chartTopTickMmol else d.chartTopTick
    val usualTop = if (mmol) 16.7 else 300.0
    val low = if (mmol) d.lowLineMmol else d.lowLine.toDouble()
    val high = if (mmol) d.highLineMmol else d.highLine.toDouble()
    val urgentLow = if (mmol) d.urgentLowLineMmol else d.urgentLowLine.toDouble()
    val urgentHigh = if (mmol) d.urgentHighLineMmol else d.urgentHighLine.toDouble()
    val axis = mutableListOf(urgentLow, low, high, urgentHigh, usualTop)
    if (topTick > usualTop) axis += topTick

    val events = d.eventLog
        .filter { it.epochSeconds >= d.chartStartEpochSeconds && it.epochSeconds <= d.chartEndEpochSeconds }
        .sortedBy { it.epochSeconds }
    val seen = mutableMapOf<String, Int>()
    val markers = events.map { e ->
        val key = "${e.epochSeconds}-${e.type}"
        val n = seen[key] ?: 0
        seen[key] = n + 1
        Marker(
            "$key-$n", e.epochSeconds, e.type, HistoryContent.title(e.type),
            listOf(e.carbsText, e.unitsText).filter { it.isNotEmpty() }.joinToString(" · "),
            if (e.dayText == "Today" || e.dayText.isEmpty()) e.timeText else "${e.dayText} ${e.timeText}",
        )
    }
    val steps = d.basalPoints.map { Step(it.epochSeconds, it.value) }
    val ticks = timeTicks(start, end, hours, ZoneId.systemDefault())
    val summary = ChartWords.summary(plotted.map { it.value }, plotted.map { it.zoneName }, plotted.lastOrNull()?.let { shortTime(it.epochSeconds) } ?: "", mmol)
    return Derived(
        plotted, start, end, yFloor, yTop, low, high, urgentLow, axis, topTick, usualTop, markers, steps, ticks,
        if (mmol) "mmol/L" else "mg/dL", mmol, "${ChartWords.label(hours)}: $summary",
    )
}

/**
 * The glucose graph, laid out like the desktop board: the glucose lane with
 * its range band, then a thin row of event symbols and the basal band under
 * it, split by hairlines, and a time axis across the bottom of the whole
 * graph. Every lane shares one time scale. Press and hold the glucose lane to
 * read a reading; tap an event symbol to see what it was.
 */
@Composable
fun GlucoseChartPanel(
    display: DisplayModel,
    hours: Int,
    showMmol: Boolean,
    onWindowChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    chartHeight: Dp = 220.dp,
    showsTitle: Boolean = true,
    showsKey: Boolean = true,
    onOpenEvents: (() -> Unit)? = null,
) {
    val d = remember(display, hours, showMmol) { derive(display, hours, showMmol) }
    Column(
        modifier
            .fillMaxWidth()
            .surface(radius = if (showsTitle) Metrics.cardRadius else Metrics.tileRadius)
            .padding(
                start = if (showsTitle) Metrics.cardPadding else Spacing.s,
                end = if (showsTitle) Metrics.cardPadding else Spacing.s,
                top = if (showsTitle) Spacing.xs else Spacing.tight,
                bottom = if (showsTitle) Metrics.cardPadding else Spacing.xs,
            ),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        if (showsTitle) {
            // The title and window pills side by side where they fit, stacked where not. The
            // title carries the chart's spoken overview, as the iPhone's does.
            SideBySideOrStacked(
                modifier = Modifier.fillMaxWidth(),
                gap = Spacing.xs,
                stackedGap = 0.dp,
                first = { RoleText("Glucose", TextRole.Label, Modifier.semantics { heading(); contentDescription = "Glucose. ${d.spoken}" }) },
                second = { PillPicker(windowOptions, hours, onWindowChange, title = "Chart window") },
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PillPicker(windowOptions, hours, onWindowChange, title = "Chart window")
                Spacer(Modifier.weight(1f))
            }
        }
        Graph(d, chartHeight, onOpenEvents)
        if (showsKey) {
            Column(Modifier.padding(top = Spacing.xxs), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                Legend(d.hasBasal)
                RoleText(footerText(d, display), TextRole.Caption)
            }
        }
    }
}

private fun footerText(d: Derived, display: DisplayModel): String {
    if (!d.hasBasal) return "Glucose, ${d.unitLabel}"
    val basal = if (display.pumpDataClockText.isEmpty()) "Basal, u/h" else "Basal, u/h · pump data to ${display.pumpDataClockText}"
    return "Glucose, ${d.unitLabel} · $basal"
}

/** The chart's key; wraps to a second line on a narrow screen or at a large text size. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(hasBasal: Boolean) {
    val items = listOf("In range" to Palette.inRange.fill, "High" to Palette.high.fill, "Low" to Palette.low.fill) +
        (if (hasBasal) listOf("Basal" to Palette.basal) else emptyList())
    FlowRow(
        Modifier.clearAndSetSemantics { },
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
    ) {
        items.forEach { (name, color) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                val basal = name == "Basal"
                Box(Modifier.size(7.dp).background(if (basal) color.copy(alpha = 0.45f) else color, RoundedCornerShape(if (basal) 1.5.dp else 3.5.dp)))
                RoleText(name, TextRole.Caption)
            }
        }
    }
}

@Composable
private fun Graph(d: Derived, chartHeight: Dp, onOpenEvents: (() -> Unit)?) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    // The label gutter, markers and time axis grow with the text size, as the
    // iPhone's scaled metrics; the 9-point lane captions stay 9 points and fit the gutter.
    val fontScale = density.fontScale
    val axisLabelWidth = 30.dp * fontScale
    val markerSize = min(12f * fontScale, 16f).dp
    val eventLaneHeight = markerSize + 12.dp
    val timeAxisHeight = 26.dp * fontScale
    val laneCaption = Type.style(9f / fontScale, 11f / fontScale, FontWeight.SemiBold, tracking = 0.4f / fontScale)
    var selectedPoint by remember { mutableStateOf<Long?>(null) }
    var selectedMarker by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(selectedMarker) {
        if (selectedMarker != null) {
            delay(8000)
            selectedMarker = null
        }
    }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val widthPx = constraints.maxWidth.toFloat()
        val gutterPx = with(density) { (axisLabelWidth + axisGap).toPx() }
        val plotW = max(1f, widthPx - gutterPx)
        val markerX: Map<String, Float> = remember(d, plotW) {
            if (d.markers.isEmpty()) emptyMap() else {
                val xs = d.markers.map { d.x(it.epochSeconds, plotW).toDouble() }
                val drawn = EventLaneLayout.spread(xs, plotW.toDouble(), with(density) { markerSize.toPx().toDouble() }, 0.0)
                d.markers.mapIndexed { i, m -> m.id to drawn[i].toFloat() }.toMap()
            }
        }
        val seriesH = with(density) { chartHeight.toPx() }
        val eventsTop = seriesH + with(density) { 1.dp.toPx() }

        // The hold keeps going through refreshes: it reads the newest chart, and the
        // reading under the finger is kept by its own time.
        val latest by rememberUpdatedState(d)
        val latestPlotW by rememberUpdatedState(plotW)
        Column(Modifier.fillMaxWidth()) {
            // Glucose lane, with press-and-hold inspection, and one TalkBack element per reading.
            Box(Modifier.fillMaxWidth().height(chartHeight)) {
                Canvas(
                    Modifier
                        .matchParentSize()
                        .pointerInput(Unit) {
                            fun select(pos: Offset) {
                                val now = latest
                                val t = now.start + (pos.x / latestPlotW) * (now.end - now.start)
                                val nearest = now.plotted.minByOrNull { abs(it.epochSeconds - t) }
                                val id = if (nearest != null && abs(nearest.epochSeconds - t) <= 5 * 60) nearest.epochSeconds else null
                                if (id != selectedPoint) {
                                    selectedPoint = id
                                    if (id != null) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                            }
                            val slop = 10.dp.toPx()
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                // A hold is a quarter second within 10 points, as on the iPhone; moving sooner scrolls the page.
                                if (isHold(down, 250L, slop)) {
                                    select(down.position)
                                    drag(down.id) { change ->
                                        change.consume()
                                        select(change.position)
                                    }
                                    selectedPoint = null
                                }
                            }
                        },
                ) { drawSeries(d, plotW, measurer) }
                val readings = remember(d, plotW) {
                    d.plotted.map { p -> d.x(p.epochSeconds, plotW) to "${shortTime(p.epochSeconds)}, ${ChartWords.pointValue(p.value, p.zoneName, d.mmol)}" }
                }
                AccessibleMarks(readings, Modifier.matchParentSize())
            }

            if (d.hasEvents) {
                LaneDivider(Palette.gridLine)
                Canvas(
                    Modifier
                        .fillMaxWidth()
                        .height(eventLaneHeight)
                        .then(
                            if (onOpenEvents != null) Modifier.clearAndSetSemantics {
                                contentDescription = "Events"
                                role = Role.Button
                                onClick(label = "Shows the pump's events") { onOpenEvents(); true }
                            } else Modifier.clearAndSetSemantics { },
                        )
                        .pointerInput(d, plotW) {
                            detectTapGestures { pos ->
                                val reach = 22.dp.toPx()
                                val best = d.markers.mapNotNull { m -> markerX[m.id]?.let { m.id to abs(it - pos.x) } }
                                    .filter { it.second <= reach }.minByOrNull { it.second }?.first
                                selectedMarker = if (best != null && best != selectedMarker) best else null
                                if (selectedMarker != null) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        },
                ) { drawEventGrid(d, plotW, measurer, laneCaption) }
            }
            if (d.hasBasal) {
                LaneDivider(Palette.gridLine)
                // The basal band, with one TalkBack element per rate change.
                Box(Modifier.fillMaxWidth().height(basalLaneHeight)) {
                    Canvas(Modifier.matchParentSize().clearAndSetSemantics { }) { drawBasal(d, plotW, measurer, laneCaption) }
                    val steps = remember(d, plotW) {
                        d.steps.map { st -> d.x(st.epochSeconds, plotW) to "${shortTime(st.epochSeconds)}, ${ChartWords.basalValue(st.rate)}" }
                    }
                    AccessibleMarks(steps, Modifier.matchParentSize())
                }
            }
            LaneDivider(axisLineColor)
            Canvas(Modifier.fillMaxWidth().height(timeAxisHeight).clearAndSetSemantics { }) { drawTimeAxis(d, plotW, measurer) }
        }

        // Event symbols, drawn as icons over their lane.
        if (d.hasEvents) {
            d.markers.forEach { m ->
                val cx = markerX[m.id] ?: return@forEach
                val half = with(density) { (markerSize / 2).toPx() }
                val laneMid = eventsTop + with(density) { (eventLaneHeight / 2).toPx() }
                Box(
                    Modifier
                        .offsetPx((cx - half).toInt(), (laneMid - half).toInt())
                        .size(markerSize)
                        .clearAndSetSemantics { },
                ) { EventMarkerGlyph(m.type, tinted = true, size = markerSize) }
            }
        }

        // The open event's ring and bubble.
        val open = d.markers.firstOrNull { it.id == selectedMarker }
        val openX = open?.let { markerX[it.id] }
        if (open != null && openX != null) {
            val laneMid = eventsTop + with(density) { (eventLaneHeight / 2).toPx() }
            Canvas(with(density) { Modifier.width(widthPx.toDp()).height((laneMid * 2).toDp()) }) {
                val r = (markerSize + 6.dp).toPx() / 2
                drawCircle(eventTint(open.type), r, Offset(openX, laneMid), style = Stroke(1.5.dp.toPx()))
            }
            Floating(centerX = openX, bottomY = eventsTop - with(density) { Spacing.xxs.toPx() }, widthPx = widthPx) {
                EventBubble(open, onOpenEvents != null) {
                    selectedMarker = null
                    onOpenEvents?.invoke()
                }
            }
        }

        // The press-and-hold readout above the plot.
        val point = d.plotted.firstOrNull { it.epochSeconds == selectedPoint }
        if (point != null) {
            val px = d.x(point.epochSeconds, plotW)
            Canvas(with(density) { Modifier.width(widthPx.toDp()).height(seriesH.toDp()) }) {
                drawRect(Palette.textSecondary, Offset(px - 0.5.dp.toPx(), 0f), Size(1.dp.toPx(), seriesH))
                val py = yPos(d, point.value, seriesH)
                drawCircle(Palette.zone(point.zoneName).fill, 5.dp.toPx(), Offset(px, py))
            }
            Floating(centerX = px, bottomY = 0f, widthPx = widthPx) { Readout(point, d, basalText(d, point.epochSeconds)) }
        }
    }
}

/** A child placed with its bottom at [bottomY] and centred on [centerX], kept inside the chart's width. */
@Composable
private fun Floating(centerX: Float, bottomY: Float, widthPx: Float, content: @Composable () -> Unit) {
    Layout(content, Modifier) { measurables, _ ->
        val p = measurables.first().measure(Constraints())
        layout(0, 0) {
            val x = min(max(centerX - p.width / 2f, 0f), max(0f, widthPx - p.width)).toInt()
            p.place(x, (bottomY - p.height).toInt())
        }
    }
}

/**
 * Invisible TalkBack elements, one per mark at its place across the plot: a
 * time, then what was there. The drawing itself says nothing, so each value
 * is read once, as the iPhone's chart marks are.
 */
@Composable
private fun AccessibleMarks(marks: List<Pair<Float, String>>, modifier: Modifier) {
    val width = with(LocalDensity.current) { 12.dp.roundToPx() }
    Layout(
        content = { marks.forEach { (_, label) -> Box(Modifier.semantics { contentDescription = label }) } },
        modifier = modifier,
    ) { measurables, constraints ->
        val h = constraints.maxHeight
        val placeables = measurables.map { it.measure(Constraints.fixed(width, h)) }
        layout(constraints.maxWidth, h) {
            placeables.forEachIndexed { i, p ->
                val x = (marks[i].first - width / 2f).toInt().coerceIn(0, max(0, constraints.maxWidth - width))
                p.place(x, 0)
            }
        }
    }
}

/** True once the finger has stayed down within [slop] for [ms]; false if it lifts, moves away or the page takes it first. */
private suspend fun AwaitPointerEventScope.isHold(down: PointerInputChange, ms: Long, slop: Float): Boolean {
    val ended = withTimeoutOrNull(ms) {
        var holding = true
        while (holding) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
            holding = change != null && change.pressed && !change.isConsumed && (change.position - down.position).getDistance() <= slop
        }
        true
    }
    return ended == null
}

private fun Modifier.offsetPx(x: Int, y: Int): Modifier = this.then(
    Modifier.layout { measurable, constraints ->
        val p = measurable.measure(constraints)
        layout(p.width, p.height) { p.place(x, y) }
    },
)

/** The basal rate in effect at a reading: never guessed past the pump's last report. */
private fun basalText(d: Derived, epochSeconds: Long): String? {
    if (d.steps.size < 2) return null
    if (epochSeconds < d.steps.first().epochSeconds || epochSeconds > d.steps.last().epochSeconds) return null
    val step = d.steps.lastOrNull { it.epochSeconds <= epochSeconds } ?: return null
    return "Basal ${ChartWords.basalText(step.rate)}"
}

@Composable
private fun LaneDivider(color: Color) {
    Box(Modifier.fillMaxWidth().height(1.dp).background(color))
}

private fun yPos(d: Derived, v: Double, h: Float): Float = ((d.yTop - v) / (d.yTop - d.yFloor) * h).toFloat()

private val axisText = Type.of(Type.caption2, tnum = true)

private fun DrawScope.gutterText(measurer: TextMeasurer, text: String, centerY: Float, style: androidx.compose.ui.text.TextStyle, color: Color) {
    val layout = measurer.measure(text, style.copy(color = color), maxLines = 1, softWrap = false)
    drawText(layout, topLeft = Offset(size.width - layout.size.width, centerY - layout.size.height / 2f))
}

private fun DrawScope.verticalGrid(d: Derived, plotW: Float) {
    d.gridTimes.forEach { t ->
        val x = d.x(t, plotW)
        drawLine(Palette.gridLine, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
    }
}

private fun DrawScope.drawSeries(d: Derived, plotW: Float, measurer: TextMeasurer) {
    val h = size.height
    // Range band and its dashed edges.
    val yLow = yPos(d, d.lowLine, h)
    val yHigh = yPos(d, d.highLine, h)
    drawRect(Palette.inRange.fill.copy(alpha = 0.10f), Offset(0f, yHigh), Size(plotW, yLow - yHigh))
    // Grid: the zone lines across the plot, labelled in the gutter.
    val pointsPerUnit = h / (d.yTop - d.yFloor)
    val gap = (d.lowLine - d.urgentLowLine) * pointsPerUnit
    val labelled = d.yAxisValues.filter { v ->
        when {
            v == d.urgentLowLine && gap < 16.dp.toPx() -> false
            v == d.topTick && d.topTick > d.usualTop -> (d.topTick - d.usualTop) * pointsPerUnit >= 16.dp.toPx()
            else -> true
        }
    }.toSet()
    d.yAxisValues.forEach { v ->
        val y = yPos(d, v, h)
        drawLine(Palette.gridLine, Offset(0f, y), Offset(plotW, y), strokeWidth = 1.dp.toPx())
        if (v in labelled) gutterText(measurer, axisNumber(v, d.mmol), y, axisText, Palette.textSecondary)
    }
    verticalGrid(d, plotW)
    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
    drawLine(Palette.low.fill.copy(alpha = 0.6f), Offset(0f, yLow), Offset(plotW, yLow), 1.dp.toPx(), pathEffect = dash)
    drawLine(Palette.high.fill.copy(alpha = 0.6f), Offset(0f, yHigh), Offset(plotW, yHigh), 1.dp.toPx(), pathEffect = dash)

    // The line: one per segment, so it breaks across a gap instead of drawing data that does not exist.
    d.plotted.groupBy { it.segment }.values.forEach { seg ->
        val pts = seg.map { Offset(d.x(it.epochSeconds, plotW), yPos(d, it.value, h)) }
        if (pts.size >= 2) drawPath(monotonePath(pts), Palette.glucoseLine, style = Stroke(2.dp.toPx()))
    }
    val r = 2.4.dp.toPx()
    d.plotted.forEach { p -> drawCircle(Palette.zone(p.zoneName).fill, r, Offset(d.x(p.epochSeconds, plotW), yPos(d, p.value, h))) }
}

private fun DrawScope.drawEventGrid(d: Derived, plotW: Float, measurer: TextMeasurer, laneCaption: androidx.compose.ui.text.TextStyle) {
    verticalGrid(d, plotW)
    gutterText(measurer, "EVENTS", size.height / 2, laneCaption, Palette.textSecondary)
}

private fun DrawScope.drawBasal(d: Derived, plotW: Float, measurer: TextMeasurer, laneCaption: androidx.compose.ui.text.TextStyle) {
    val h = size.height
    val top = max(d.steps.maxOf { it.rate }, 0.1) * 1.15
    fun y(rate: Double) = (h - rate / top * h).toFloat()
    verticalGrid(d, plotW)
    val line = Path()
    val area = Path()
    d.steps.forEachIndexed { i, s ->
        val x = d.x(s.epochSeconds, plotW)
        if (i == 0) {
            line.moveTo(x, y(s.rate)); area.moveTo(x, h); area.lineTo(x, y(s.rate))
        } else {
            val prev = d.steps[i - 1]
            // Step at the end: each rate holds until the next one starts.
            line.lineTo(x, y(prev.rate)); line.lineTo(x, y(s.rate))
            area.lineTo(x, y(prev.rate)); area.lineTo(x, y(s.rate))
        }
    }
    area.lineTo(d.x(d.steps.last().epochSeconds, plotW), h)
    area.close()
    drawPath(area, Palette.basal.copy(alpha = 0.22f))
    drawPath(line, Palette.basal.copy(alpha = 0.7f), style = Stroke(1.dp.toPx()))
    // No basal going in: the floor of the lane in red while the rate is 0.
    val zeroWidth = 2.dp.toPx()
    for (i in 0 until d.steps.size - 1) {
        if (d.steps[i].rate > 0.0) continue
        val y0 = h - zeroWidth / 2
        drawLine(
            Palette.critical,
            Offset(d.x(d.steps[i].epochSeconds, plotW), y0),
            Offset(d.x(d.steps[i + 1].epochSeconds, plotW), y0),
            strokeWidth = zeroWidth,
        )
    }
    gutterText(measurer, "BASAL", h / 2, laneCaption, Palette.textSecondary)
}

private fun DrawScope.drawTimeAxis(d: Derived, plotW: Float, measurer: TextMeasurer) {
    val long = 6.dp.toPx()
    val short = 3.dp.toPx()
    val pattern = if (DateFormatHolder.is24h) "HH" else "h a"
    val fmt = DateTimeFormatter.ofPattern(pattern, Locale.getDefault())
    d.ticks.forEach { t ->
        val x = d.x(t.epochSeconds, plotW)
        drawLine(if (t.labelled) Palette.textTertiary else axisLineColor, Offset(x, 0f), Offset(x, if (t.labelled) long else short), 1.dp.toPx())
        if (t.labelled) {
            val text = Instant.ofEpochSecond(t.epochSeconds).atZone(ZoneId.systemDefault()).format(fmt)
            val layout = measurer.measure(text, axisText.copy(color = Palette.textSecondary), maxLines = 1, softWrap = false)
            val left = min(max(x - layout.size.width / 2f, 0f), size.width - layout.size.width)
            drawText(layout, topLeft = Offset(left, long + 1.dp.toPx()))
        }
    }
}

/**
 * The phone's clock settings, read by the app when it starts and each time it
 * comes back: whether it shows 24-hour time, and its short time format, so
 * every clock time on screen follows the phone, as on the iPhone.
 */
object DateFormatHolder {
    var is24h: Boolean = false
    var time: DateFormat = DateFormat.getTimeInstance(DateFormat.SHORT)

    /** "9:40 PM", or "21:40" on a 24-hour phone. */
    fun clock(epochSeconds: Long): String = time.format(Date(epochSeconds * 1000))
}

/** Fritsch–Carlson monotone cubic through the points: never overshoots between readings. */
private fun monotonePath(p: List<Offset>): Path {
    val path = Path()
    val n = p.size
    path.moveTo(p[0].x, p[0].y)
    if (n == 2) {
        path.lineTo(p[1].x, p[1].y); return path
    }
    val dx = FloatArray(n - 1) { p[it + 1].x - p[it].x }
    val slope = FloatArray(n - 1) { if (dx[it] == 0f) 0f else (p[it + 1].y - p[it].y) / dx[it] }
    val m = FloatArray(n)
    m[0] = slope[0]
    m[n - 1] = slope[n - 2]
    for (k in 1 until n - 1) m[k] = if (slope[k - 1] * slope[k] <= 0f) 0f else (slope[k - 1] + slope[k]) / 2f
    for (k in 0 until n - 1) {
        if (slope[k] == 0f) {
            m[k] = 0f; m[k + 1] = 0f
        } else {
            val a = m[k] / slope[k]
            val b = m[k + 1] / slope[k]
            val s = a * a + b * b
            if (s > 9f) {
                val t = 3f / sqrt(s)
                m[k] = t * a * slope[k]; m[k + 1] = t * b * slope[k]
            }
        }
    }
    for (k in 0 until n - 1) {
        val h = dx[k]
        if (h <= 0f) {
            path.lineTo(p[k + 1].x, p[k + 1].y); continue
        }
        path.cubicTo(p[k].x + h / 3f, p[k].y + m[k] * h / 3f, p[k + 1].x - h / 3f, p[k + 1].y - m[k + 1] * h / 3f, p[k + 1].x, p[k + 1].y)
    }
    return path
}

/** "131 mg/dL", then "9:40 PM · In range", then "Basal 0.85 u/h" where the rate is known. */
@Composable
private fun Readout(p: Plotted, d: Derived, basal: String?) {
    val word = ChartWords.zoneWord(p.zoneName)
    val time = shortTime(p.epochSeconds)
    Column(
        Modifier
            .background(Palette.elevated, RoundedCornerShape(Metrics.chipRadius))
            .padding(horizontal = Spacing.xs, vertical = Spacing.xxs),
    ) {
        RoleText("${axisNumber(p.value, d.mmol)} ${d.unitLabel}", TextRole.MetricInline, weight = FontWeight.SemiBold, maxLines = 1)
        RoleText(if (word.isEmpty()) time else "$time · ${word.replaceFirstChar { it.uppercase() }}", TextRole.Caption, maxLines = 1)
        basal?.let { RoleText(it, TextRole.Caption, maxLines = 1) }
    }
}

/** What an event was: its symbol and name, the amounts, and its exact time. "All events" on Home. */
@Composable
private fun EventBubble(m: Marker, showsAllEvents: Boolean, onTap: () -> Unit) {
    val shape = RoundedCornerShape(Metrics.chipRadius)
    Column(
        Modifier
            .background(Palette.elevated, shape)
            .border(1.dp, Palette.edgeHighlight, shape)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onTap)
            .padding(Spacing.xs)
            .clearAndSetSemantics { },
        verticalArrangement = Arrangement.spacedBy(Spacing.tight),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
            EventMarkerGlyph(m.type, tinted = true, size = 13.dp)
            RoleText(m.title, TextRole.Caption, color = Palette.textPrimary, maxLines = 1)
        }
        if (m.detail.isNotEmpty()) RoleText(m.detail, TextRole.MetricInline, weight = FontWeight.SemiBold, maxLines = 1)
        RoleText(m.whenText, TextRole.Caption, maxLines = 1)
        if (showsAllEvents) {
            Row(Modifier.padding(top = Spacing.tight), verticalAlignment = Alignment.CenterVertically) {
                Text("All events", color = Palette.accent, style = TextRole.Caption.style, maxLines = 1)
                Icon(Symbols.of("chevron.right"), null, Modifier.size(14.dp), tint = Palette.accent)
            }
        }
    }
}
