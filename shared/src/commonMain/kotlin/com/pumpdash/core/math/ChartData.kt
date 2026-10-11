package com.pumpdash.core.math

import com.pumpdash.core.model.BasalPoint
import com.pumpdash.core.model.ChartEventMarker
import com.pumpdash.core.model.GlucoseReading
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Chart geometry that both UIs need identically, ported from
 * src/utils/chartData.ts and the domain rules in GlucoseChart.tsx.
 */
object ChartData {

    /**
     * Readings further apart than this are drawn as separate line segments;
     * a straight line across a sensor or connection gap would show data that
     * does not exist.
     */
    val LINE_GAP: Duration = 15.minutes

    /** Events closer than this share of the visible range (about one glyph width) share a slot. */
    const val EVENT_SLOT_FRACTION = 1.0 / 80

    /**
     * Empty room past the newest reading, as a share of the visible range,
     * so the newest dot sits the same distance off the right edge on every view.
     */
    const val RIGHT_PAD_FRACTION = 0.035

    /** A run of readings with no gap longer than [LINE_GAP]; [segment] numbers the runs from 0. */
    data class GlucoseRow(val time: Instant, val value: Int, val segment: Int)

    /** Readings in time order, numbered by line segment: a new segment starts after every long gap. */
    fun glucoseRows(readings: List<GlucoseReading>): List<GlucoseRow> {
        var segment = 0
        var prev: Instant? = null
        return readings.sortedBy { it.timestamp }.map { r ->
            val p = prev
            if (p != null && r.timestamp - p > LINE_GAP) segment += 1
            prev = r.timestamp
            GlucoseRow(r.timestamp, r.value, segment)
        }
    }

    data class BasalRow(val time: Instant, val rate: Double)

    /**
     * Basal steps at their own times from [start] to [end], the pump's last
     * report (or the chart's edge). Past the last report the delivered rate
     * is unknown, so nothing is drawn there. Fewer than two rows draw no step.
     */
    fun basalRows(series: List<BasalPoint>, start: Instant, end: Instant): List<BasalRow> {
        if (end <= start) return emptyList()
        val rows = ArrayList<BasalRow>()
        var inEffect: Double? = null
        for (p in series) {
            if (p.t <= start) inEffect = p.rate
            else if (p.t <= end) rows += BasalRow(p.t, p.rate)
        }
        inEffect?.let { rows.add(0, BasalRow(start, it)) }
        val last = rows.lastOrNull()
        if (last != null && last.time < end) rows += BasalRow(end, last.rate)
        return if (rows.size >= 2) rows else emptyList()
    }

    /**
     * Where the basal lane may run to: the pump's last report, or its last
     * basal change if that was logged after the report, never past [xMax].
     */
    fun basalEnd(series: List<BasalPoint>, pumpDataTime: Instant?, xMax: Instant): Instant {
        val lastChange = series.lastOrNull()?.t
        val known = listOfNotNull(pumpDataTime, lastChange).maxOrNull() ?: return Instant.DISTANT_PAST
        return minOf(known, xMax)
    }

    data class EventSlot(val time: Instant, val markers: List<ChartEventMarker>)

    /**
     * Events within [group] of a slot's first event share that slot, drawn
     * at the group's mean time and fanned out around it, so none lands more
     * than about half a group away from its real time.
     */
    fun eventSlots(events: List<ChartEventMarker>, group: Duration): List<EventSlot> {
        val groups = ArrayList<MutableList<ChartEventMarker>>()
        for (e in events.sortedBy { it.t }) {
            val g = groups.lastOrNull()
            if (g != null && e.t - g.first().t <= group) g += e else groups += mutableListOf(e)
        }
        return groups.map { markers ->
            val meanMs = markers.sumOf { it.t.toEpochMilliseconds() } / markers.size
            EventSlot(Instant.fromEpochMilliseconds(meanMs), markers)
        }
    }

    /**
     * X domain shared by every lane. A reading dated a little ahead of the
     * phone's clock widens it for all lanes, never for one alone.
     */
    fun xDomain(newest: Instant?, now: Instant, windowHours: Int): Pair<Instant, Instant> {
        val range = windowHours.hours
        val xMax = if (newest != null && newest > now) newest else now
        val pad = (range.inWholeMilliseconds * RIGHT_PAD_FRACTION).toLong().milliseconds
        return (now - range) to (xMax + pad)
    }
}
