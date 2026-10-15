package com.pumpdash.core.math

import com.pumpdash.core.model.GlucoseReading
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.time.Duration.Companion.minutes

/** Sign is direction, magnitude is tier: 1 slight, 2 single, 3 double. */
enum class TrendLevel(val magnitude: Int) {
    FallingFast(-3),
    Falling(-2),
    FallingSlightly(-1),
    Steady(0),
    RisingSlightly(1),
    Rising(2),
    RisingFast(3);

    val arrow: String
        get() = when (this) {
            RisingFast -> "⇈"       // upwards paired arrows
            Rising -> "↑"
            RisingSlightly -> "↗"
            Steady -> "→"
            FallingSlightly -> "↘"
            Falling -> "↓"
            FallingFast -> "⇊"      // downwards paired arrows
        }

    val description: String
        get() = when (this) {
            RisingFast -> "Rising quickly"
            Rising -> "Rising"
            RisingSlightly -> "Rising slightly"
            Steady -> "Steady"
            FallingSlightly -> "Falling slightly"
            Falling -> "Falling"
            FallingFast -> "Falling quickly"
        }

    companion object {
        const val UNKNOWN_ARROW = "?"
        const val UNKNOWN_DESCRIPTION = "Unable to determine"

        /** The standard CGM arrow boundaries: 1 / 2 / 3 mg/dL per minute. */
        fun forVelocity(v: Double): TrendLevel = when {
            v > 3 -> RisingFast
            v > 2 -> Rising
            v > 1 -> RisingSlightly
            v < -3 -> FallingFast
            v < -2 -> Falling
            v < -1 -> FallingSlightly
            else -> Steady
        }
    }
}

data class ComputedTrend(
    val level: TrendLevel,
    /** Blended rate, mg/dL per minute. */
    val velocity: Double,
) {
    val arrow: String get() = level.arrow
    val description: String get() = level.description
}

/**
 * Trend computed from our own reading history, so every source (pump CGM,
 * demo) goes through one pipeline instead of each source's own arrow,
 * and the arrow, the word beside it and the summary sentence always agree.
 *
 * The rate is mostly the newest step (the same pair of readings the +/- delta
 * beside the arrow comes from), blended with a straight-line fit over the
 * last 15 minutes so one wobble does not swing it. The standard CGM arrow
 * boundaries and vocabulary map the rate to an arrow: +/-1, +/-2, +/-3 mg/dL per minute.
 * The arrow never points against a delta that is bigger than sensor noise.
 *
 * Ported from src/utils/trend.ts. Stateless: the earlier hysteresis (a new
 * level had to appear twice before the arrow switched) made the arrow lag a
 * real turn by a reading and disagree with the delta printed next to it.
 */
object Trend {
    /** Share of the newest step in the rate. */
    private const val STEP_WEIGHT = 0.75

    /** A step across a longer gap says little about now. */
    private val MAX_STEP = 15.minutes

    /** The fit's look-back, as on the CGM's own arrow. */
    private val FIT_WINDOW = 15.minutes
    private const val MIN_FIT_READINGS = 3
    private val MIN_FIT_SPAN = 8.minutes

    /** A step this small (mg/dL) is within sensor noise. */
    private const val NOISE_MG = 3

    /**
     * Readings before [current], oldest first, leaving out the other feed's
     * copy of the same sample (a stale CGM reading just behind a pump relay).
     */
    private fun before(history: List<GlucoseReading>, current: GlucoseReading): List<GlucoseReading> {
        val cutoff = current.timestamp - GlucoseMath.SAME_SAMPLE
        return history.filter { it.timestamp < cutoff }.sortedBy { it.timestamp }
    }

    /** The newest earlier sample: the other half of the shown delta. */
    fun previousReading(history: List<GlucoseReading>, current: GlucoseReading): GlucoseReading? =
        before(history, current).lastOrNull()

    /**
     * Trend for [current], or null when there is too little recent data for
     * a rate, which the UI renders as "?".
     */
    fun compute(history: List<GlucoseReading>, current: GlucoseReading?): ComputedTrend? {
        if (current == null) return null
        val now = current.timestamp

        val earlier = before(history, current)
        val prev = earlier.lastOrNull() ?: return null
        val stepSpan = now - prev.timestamp
        if (stepSpan > MAX_STEP) return null
        val delta = current.value - prev.value
        val step = delta / (stepSpan.inWholeMilliseconds / 60_000.0)

        // Without a recent previous sample the fit's window is empty too, so
        // the step alone decides whether there is a trend at all.
        val fit = fitSlope(earlier.filter { now - it.timestamp <= FIT_WINDOW } + current)
        var velocity = if (fit == null) step else STEP_WEIGHT * step + (1 - STEP_WEIGHT) * fit
        // An arrow pointing against the delta printed next to it reads as a
        // bug, whatever the readings before it did.
        if (abs(delta) >= NOISE_MG && velocity.sign == -delta.toDouble().sign) velocity = 0.0

        return ComputedTrend(
            level = TrendLevel.forVelocity(velocity),
            velocity = (velocity * 100).roundToInt() / 100.0,
        )
    }

    /** Least-squares slope in mg/dL per minute; null when too few or too bunched. */
    private fun fitSlope(readings: List<GlucoseReading>): Double? {
        if (readings.size < MIN_FIT_READINGS) return null
        val t0 = readings.first().timestamp
        val times = readings.map { (it.timestamp - t0).inWholeMilliseconds / 60_000.0 }
        if (readings.last().timestamp - readings.first().timestamp < MIN_FIT_SPAN) return null
        val mt = times.average()
        val mv = readings.map { it.value.toDouble() }.average()
        var num = 0.0
        var den = 0.0
        readings.forEachIndexed { i, r ->
            num += (times[i] - mt) * (r.value - mv)
            den += (times[i] - mt) * (times[i] - mt)
        }
        return if (den > 0) num / den else null
    }
}
