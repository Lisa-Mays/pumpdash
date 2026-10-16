package com.pumpdash.core.math

import com.pumpdash.core.model.GlucoseRange
import com.pumpdash.core.model.GlucoseReading
import com.pumpdash.core.model.GlucoseSource
import com.pumpdash.core.model.GlucoseZone
import com.pumpdash.core.model.PumpStatus
import com.pumpdash.core.model.StatusLevel
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Pure glucose and device-status math, ported from src/utils/glucose.ts.
 *
 * The TypeScript original returned CSS custom-property names ("var(--glucose-low)")
 * straight out of these functions. That does not survive a move to two native
 * UIs, and it was a layering mistake regardless: this module now returns the
 * ZONE or the LEVEL, and each UI owns the mapping from zone to colour.
 *
 * Nothing here reads the clock. Anything time-dependent takes an explicit
 * `now`, which is what makes it testable without freezing a global.
 */
object GlucoseMath {

    /**
     * The CGM feed and the pump relay the same physical sample with slightly
     * different timestamps, so a pump reading this close to a CGM one is the
     * same sample.
     */
    val SAME_SAMPLE: Duration = 150.seconds

    /** Glucose history kept: the 24 hours the stats use, plus a margin. */
    val HISTORY_KEEP: Duration = 25.hours

    /**
     * The pump's upload interval when none is given: about every 5 minutes,
     * give or take, with Sugarmate linked to Tandem Source. Without Sugarmate
     * the pump uploads about once an hour; the app tells the two apart
     * ([com.pumpdash.core.dashboard.UploadMode]) and passes the interval in.
     */
    val DEFAULT_UPLOAD_CADENCE: Duration = 5.minutes

    /** An interval at or under this is the 5-minute rhythm; longer is the hourly one. */
    val FAST_UPLOAD_MAX: Duration = 15.minutes

    /**
     * The upload interval the pump limits are judged by: [cadence] (kept
     * between 1 minute and 2 hours), else [DEFAULT_UPLOAD_CADENCE].
     */
    fun expectedUploadInterval(cadence: Duration?): Duration =
        cadence?.coerceIn(1.minutes, 2.hours) ?: DEFAULT_UPLOAD_CADENCE

    /** Pump values older than this are dimmed while the cadence is unknown. */
    val PUMP_DATA_STALE: Duration = pumpDataStaleAfter(null)

    /**
     * Pump values older than this are dimmed: one upload interval plus half of
     * one, at least 15 minutes of slack. 20 minutes at 5-minute uploads, 90 hourly.
     */
    fun pumpDataStaleAfter(cadence: Duration?): Duration {
        val c = expectedUploadInterval(cadence)
        return c + maxOf(c / 2, 15.minutes)
    }

    /** Fewer readings than this (3 hours at 5-minute sampling) cannot stand for a 24h figure. */
    const val MIN_STATS_READINGS = 36

    /**
     * low <= value <= high is in range, the same rule [timeInRange] counts by,
     * so a reading can never be drawn in an out-of-range colour while still
     * counting toward the in-range percentage. Urgent low includes 55 (where
     * the CGM's urgent-low alarm sounds); urgent high starts above 250, the
     * consensus "very high" band.
     */
    fun zoneFor(value: Int, ranges: GlucoseRange = GlucoseRange.Default): GlucoseZone = when {
        value >= ranges.low && value <= ranges.high -> GlucoseZone.InRange
        value <= ranges.urgentLow -> GlucoseZone.UrgentLow
        value < ranges.low -> GlucoseZone.Low
        value > ranges.urgentHigh -> GlucoseZone.UrgentHigh
        else -> GlucoseZone.High
    }

    /** Out of range said in words too, not by colour alone. Empty when in range. */
    fun zoneLabel(zone: GlucoseZone): String = when (zone) {
        GlucoseZone.UrgentLow -> "URGENT LOW"
        GlucoseZone.Low -> "LOW"
        GlucoseZone.InRange -> ""
        GlucoseZone.High -> "HIGH"
        GlucoseZone.UrgentHigh -> "URGENT HIGH"
    }

    fun batteryLevel(percent: Int): StatusLevel = when {
        percent <= 10 -> StatusLevel.Danger
        percent <= 20 -> StatusLevel.Warn
        else -> StatusLevel.Ok
    }

    fun insulinLevel(units: Double): StatusLevel = when {
        units <= 10 -> StatusLevel.Danger
        units <= 20 -> StatusLevel.Warn
        else -> StatusLevel.Ok
    }

    /**
     * Flag when the pump's data shows uploads have stopped, judged against
     * [expectedUploadInterval]: warn past two intervals, danger past four.
     * 10 / 20 minutes at 5-minute uploads (when IOB and the reservoir turn
     * into estimates, and when pump values dim); 2 / 4 hours hourly.
     */
    fun uploadLevel(dataTime: Instant, now: Instant, cadence: Duration? = null): StatusLevel {
        val c = expectedUploadInterval(cadence)
        val age = now - dataTime
        return when {
            age > c * 4 -> StatusLevel.Danger
            age > c * 2 -> StatusLevel.Warn
            else -> StatusLevel.Ok
        }
    }

    /**
     * The Pump Data Timestamp: the pump's own time for the newest data in its log
     * (the newest event of any type, else the newest IOB snapshot, else the last
     * upload). Every pump data age and every staleness judgement counts from it
     * (PUMP DATA, the red line at the top of Home, the Pump screen, dimming), so
     * they all agree with the timestamp on screen. The upload to Tandem Source
     * comes a few minutes later and is not used for any of them.
     */
    fun pumpDataTime(pump: PumpStatus): Instant? = pump.latestEventTime ?: pump.dataTime ?: pump.lastUploadTime

    /** Pump values are shown as last known (dimmed) when old, or when the live link is down. */
    fun isPumpDataStale(pump: PumpStatus, connected: Boolean, now: Instant, cadence: Duration? = null): Boolean {
        val t = pumpDataTime(pump)
        return !connected || (t != null && now - t > pumpDataStaleAfter(cadence))
    }

    /** "around every 5 minutes" or "about once an hour": the interval [expectedUploadInterval] judges the pump by. */
    fun uploadCadenceText(cadence: Duration?): String {
        val interval = expectedUploadInterval(cadence)
        if (interval >= 45.minutes) return "about once an hour"
        val m = interval.inWholeSeconds.toDouble().div(60).roundToInt().coerceAtLeast(1)
        return if (m == 1) "around every minute" else "around every $m minutes"
    }

    fun averageBg(readings: List<GlucoseReading>): Int? {
        if (readings.size < MIN_STATS_READINGS) return null
        return (readings.sumOf { it.value }.toDouble() / readings.size).roundToInt()
    }

    /**
     * Percentage of readings between [GlucoseRange.low] and [GlucoseRange.high]
     * inclusive. 70%+ is the standard clinical goal.
     *
     * Both bounds agree with [zoneFor]. Keep them that way: if the two ever
     * disagree, a reading gets drawn in a low or high colour while quietly
     * counting toward the in-range number.
     */
    fun timeInRange(readings: List<GlucoseReading>, ranges: GlucoseRange = GlucoseRange.Default): Int? {
        if (readings.size < MIN_STATS_READINGS) return null
        val inRange = readings.count { it.value >= ranges.low && it.value <= ranges.high }
        return ((inRange.toDouble() / readings.size) * 100).roundToInt()
    }

    /** Readings within the last [hours], newest last. */
    fun window(readings: List<GlucoseReading>, hours: Int, now: Instant): List<GlucoseReading> {
        val cutoff = now - hours.hours
        return readings.filter { it.timestamp >= cutoff }.sortedBy { it.timestamp }
    }

    /**
     * Merge readings into one history series, oldest to newest.
     *
     * Within a source, a reading at the exact same instant is the same sample
     * and the incoming copy wins. Across sources the CGM feed wins: a pump
     * reading within [SAME_SAMPLE] of a CGM reading is dropped (the pump's
     * copy is a backup for outages). Distinct readings are never merged,
     * however close.
     */
    fun mergeReadings(base: List<GlucoseReading>, incoming: List<GlucoseReading>): List<GlucoseReading> {
        val byInstant = LinkedHashMap<Pair<GlucoseSource, Instant>, GlucoseReading>()
        for (r in base) byInstant[r.source to r.timestamp] = r
        for (r in incoming) byInstant[r.source to r.timestamp] = r
        val all = byInstant.values.sortedBy { it.timestamp }
        val cgmTimes = all.filter { it.source == GlucoseSource.Cgm }.map { it.timestamp.toEpochMilliseconds() }
        return all.filter { it.source == GlucoseSource.Cgm || !hasNear(cgmTimes, it.timestamp.toEpochMilliseconds()) }
    }

    /** Drop readings older than the stats window plus a margin. */
    fun trimHistory(readings: List<GlucoseReading>, now: Instant): List<GlucoseReading> {
        val cutoff = now - HISTORY_KEEP
        val first = readings.firstOrNull() ?: return readings
        return if (first.timestamp < cutoff) readings.filter { it.timestamp >= cutoff } else readings
    }

    private fun hasNear(sortedMillis: List<Long>, t: Long): Boolean {
        val tolerance = SAME_SAMPLE.inWholeMilliseconds
        var lo = 0
        var hi = sortedMillis.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val d = sortedMillis[mid] - t
            if (abs(d) <= tolerance) return true
            if (d < 0) lo = mid + 1 else hi = mid - 1
        }
        return false
    }
}
