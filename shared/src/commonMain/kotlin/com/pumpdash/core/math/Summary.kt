package com.pumpdash.core.math

import com.pumpdash.core.model.GlucoseReading
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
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
 * in rather than recomputed, so the sentence can never contradict the arrow.
 * A move is measured from where it started (its turning point), never from a
 * fixed 30 minutes back, so the number can never contradict the verb either.
 */
object Summary {

    private const val MIN_READINGS = 3

    /** Window max-min within this counts as steady, mg/dL. */
    private const val STEADY_BAND = 20

    /** Scan up to ~1.5h back for steady runs. */
    private val LOOKBACK = 95.minutes

    private val MIN_STEADY_RUN = 15.minutes

    /** A move shorter than this is not a story worth a number. */
    private val MIN_RUN = 12.minutes

    /** mg/dL; below this the move is inside CGM noise. */
    private const val MIN_RUN_DELTA = 5

    /** mg/dL of wobble allowed without calling it a turn. */
    private const val TURN_TOLERANCE = 4

    /** mg/dL in 15 minutes; beyond this nothing is "steady". */
    private const val RECENT_MOVE_LIMIT = 10

    fun describe(
        history: List<GlucoseReading>,
        current: GlucoseReading?,
        iob: Double?,
        trend: ComputedTrend?,
        now: Instant,
        /** [iob] was projected forward from the pump's last report: say so beside it. */
        iobEstimated: Boolean = false,
        /** Render the glucose change and steady level in mmol/L instead of mg/dL. */
        mmol: Boolean = false,
    ): String? {
        if (current == null) return null

        // Stale data describes nothing.
        if (current.isStale(now)) return null

        // The arrow shows "?", so saying anything else would contradict it.
        if (trend == null) return null

        val at = current.timestamp
        val recent = history
            .filter { it.timestamp <= at && at - it.timestamp <= LOOKBACK }
            .sortedBy { it.timestamp }
        if (recent.size < MIN_READINGS) return null

        if (trend.level != TrendLevel.Steady) {
            return movingSentence(recent, current, iob, trend, iobEstimated, mmol)
        }
        return steadySentence(recent, current, mmol)
    }

    /** mg/dL → mmol/L, rounded to 0.1. */
    private fun toMmol(mgdl: Int): Double = ((mgdl * 0.0555) * 10).roundToInt() / 10.0

    /** A signed glucose change in the chosen unit, e.g. "+12 mg/dL" or "+0.7 mmol/L". */
    private fun changeText(change: Int, mmol: Boolean): String {
        if (!mmol) return "${if (change > 0) "+" else ""}$change mg/dL"
        val v = toMmol(change)
        return "${if (v > 0) "+" else ""}$v mmol/L"
    }

    private fun movingSentence(
        recent: List<GlucoseReading>,
        current: GlucoseReading,
        iob: Double?,
        trend: ComputedTrend,
        iobEstimated: Boolean,
        mmol: Boolean,
    ): String {
        val dir = if (trend.level.magnitude > 0) 1 else -1
        // Measure the move from where it started, not from a fixed 30 minutes
        // ago. A fixed window straddles turning points and produces a number
        // that contradicts the verb ("Rising ... -12 mg/dL"), which is exactly
        // the moment the sentence most needs to be trustworthy.
        val (turnValue, turnTime) = findTurn(recent, current, dir)
        val span = current.timestamp - turnTime
        val change = current.value - turnValue

        val deltaText = if (span >= MIN_RUN && abs(change) >= MIN_RUN_DELTA && change.sign == dir) {
            " over the last ${friendlyDuration(span.inWholeMilliseconds)} • ${changeText(change, mmol)}"
        } else {
            ""
        }

        if (dir > 0) return "${trend.description}$deltaText"

        val iobText = if (iob != null && iob >= 0.5) " • ${iob.trimZeros()} u IOB${if (iobEstimated) " (est.)" else ""}" else ""
        return "${trend.description}$deltaText$iobText"
    }

    /**
     * Walk back from the current reading while glucose keeps moving the
     * trend's way and return the turning point it started from: for a rise,
     * the low it came off; for a fall, the peak. Small counter-moves within
     * [TURN_TOLERANCE] are sensor noise, not a turn. On a tie the latest
     * reading is the turn, so a flat stretch before the move does not count
     * toward its duration.
     */
    private fun findTurn(recent: List<GlucoseReading>, current: GlucoseReading, dir: Int): Pair<Int, Instant> {
        var value = current.value
        var time = current.timestamp
        for (r in recent.asReversed()) {
            val v = r.value
            val beyondTurn = if (dir > 0) v > value + TURN_TOLERANCE else v < value - TURN_TOLERANCE
            if (beyondTurn) break
            if (if (dir > 0) v < value else v > value) {
                value = v
                time = r.timestamp
            }
        }
        return value to time
    }

    /** Longest recent stretch where readings stay inside a narrow band. */
    private fun steadySentence(recent: List<GlucoseReading>, current: GlucoseReading, mmol: Boolean = false): String? {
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
        // A run can sit inside the band while its tail climbs or drops hard:
        // the arrow has not confirmed the new direction yet, but calling that
        // "steady" over-claims. Stay quiet instead.
        val justMoved = recent.any { at - it.timestamp <= 15.minutes && abs(current.value - it.value) > RECENT_MOVE_LIMIT }
        if (!justMoved && count >= MIN_READINGS && runFor >= MIN_STEADY_RUN) {
            // Friendly rounding to the nearest 5 mg/dL.
            val around = ((sum.toDouble() / count) / 5).roundToInt() * 5
            val level = if (mmol) toMmol(around).toString() else around.toString()
            return "Steady around $level for the last ${friendlyDuration(runFor.inWholeMilliseconds)}"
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
