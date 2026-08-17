package com.pumpdash.core.math

import com.pumpdash.core.model.GlucoseReading
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Plain-language description of what glucose has been doing recently.
 * Ported from src/utils/summary.ts.
 *
 * Deliberately DESCRIPTIVE, never prescriptive: these sentences say what is
 * happening ("Falling over the last 30 minutes"), never what to do about it.
 * No dosing, no treatment suggestions. That is the pump's job and the
 * clinician's job, and it is the line that keeps this app on the right side
 * of being a dashboard rather than a medical device.
 *
 * The verb comes from the SAME [ComputedTrend] that drives the arrow, passed
 * in rather than recomputed, so the sentence can never contradict the arrow
 * and the tracker's hysteresis is not advanced twice per reading.
 */
object Summary {

    private const val MIN_READINGS = 3

    /** Window max-min within this counts as steady, mg/dL. */
    private const val STEADY_BAND = 20

    /** Scan up to ~1.5h back for steady runs. */
    private val LOOKBACK = 95.minutes

    private val STALE = 12.minutes

    private val MIN_STEADY_RUN = 15.minutes

    fun describe(
        history: List<GlucoseReading>,
        current: GlucoseReading?,
        iob: Double?,
        trend: ComputedTrend?,
        now: Instant,
    ): String? {
        if (current == null) return null
        val at = current.timestamp

        // Stale data describes nothing.
        if (now - at > STALE) return null

        val recent = history
            .filter { it.timestamp <= at && at - it.timestamp <= LOOKBACK }
            .sortedBy { it.timestamp }
        if (recent.size < MIN_READINGS) return null

        // The arrow shows "?", so saying anything else would contradict it.
        if (trend == null) return null

        if (trend.level != TrendLevel.Steady) {
            return movingSentence(recent, current, iob, trend)
        }
        return steadySentence(recent, current)
    }

    private fun movingSentence(
        recent: List<GlucoseReading>,
        current: GlucoseReading,
        iob: Double?,
        trend: ComputedTrend,
    ): String {
        val at = current.timestamp
        val target = at - 30.minutes

        // The reading closest to 30 minutes ago.
        var ref = recent.first()
        for (r in recent) {
            val closer = abs((r.timestamp - target).inWholeMilliseconds) <
                abs((ref.timestamp - target).inWholeMilliseconds)
            if (closer) ref = r
        }

        // A reference roughly 20-45 minutes back gives a meaningful 30-minute delta.
        val refAge = at - ref.timestamp
        val delta = if (refAge >= 20.minutes && refAge <= 45.minutes) {
            current.value - ref.value
        } else {
            null
        }
        val deltaText = if (delta != null) {
            " over the last 30 minutes • ${if (delta > 0) "+" else ""}$delta mg/dL"
        } else {
            ""
        }

        if (trend.level.magnitude > 0) {
            return "${trend.description}$deltaText"
        }

        val iobText = if (iob != null && iob >= 0.5) " • ${iob.trimZeros()} U IOB" else ""
        return "${trend.description}$deltaText$iobText"
    }

    /** Longest recent stretch where readings stay inside a narrow band. */
    private fun steadySentence(recent: List<GlucoseReading>, current: GlucoseReading): String? {
        val at = current.timestamp
        var lo = current.value
        var hi = current.value
        var runStart = at
        var sum = 0
        var count = 0

        for (r in recent.asReversed()) {
            val nLo = minOf(lo, r.value)
            val nHi = maxOf(hi, r.value)
            if (nHi - nLo > STEADY_BAND) break
            lo = nLo
            hi = nHi
            runStart = r.timestamp
            sum += r.value
            count++
        }

        val runFor = at - runStart
        if (count >= MIN_READINGS && runFor >= MIN_STEADY_RUN) {
            // Friendly rounding to the nearest 5 mg/dL.
            val around = ((sum.toDouble() / count) / 5).roundToInt() * 5
            return "Steady around $around for the last ${friendlyDuration(runFor.inWholeMilliseconds)}"
        }

        // Wobbling without a clear story: say nothing rather than guess.
        return null
    }

    internal fun friendlyDuration(ms: Long): String {
        val mins = ((ms / 60000.0) / 5).roundToInt() * 5   // nearest 5 minutes
        if (mins < 60) return "$mins minutes"
        if (mins < 75) return "hour"
        val h = mins / 60
        val m = mins % 60
        return if (m != 0) "${h}h ${m}m" else if (h > 1) "$h hours" else "$h hour"
    }
}
