package com.pumpdash.core.math

import com.pumpdash.core.model.GlucoseReading
import kotlin.math.roundToInt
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

        /** Dexcom boundaries: 1 / 2 / 3 mg/dL per minute. */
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
    /** Smoothed rate, mg/dL per minute. */
    val velocity: Double,
) {
    val arrow: String get() = level.arrow
    val description: String get() = level.description
}

/**
 * Trend computed from our own reading history, so every source (Dexcom, pump
 * CGM, demo) goes through one pipeline instead of each source's own arrow.
 *
 * Method follows what the commercial CGMs and the DIY apps converged on:
 *  - velocity in mg/dL/min from 3-reading moving averages at both ends of a
 *    ~15 minute window (xDrip style), so one noisy reading cannot flip the arrow
 *  - Dexcom's boundaries and vocabulary: +/-1, +/-2, +/-3 mg/dL/min
 *  - hysteresis: a new level must appear on 2 consecutive readings before the
 *    displayed arrow switches, so it does not flap at the edges
 *  - too little data returns null, and the UI shows "?" rather than a fake
 *    steady arrow
 *
 * Ported from src/utils/trend.ts. The original kept its hysteresis state in
 * module-level mutable globals, with a timestamp cache bolted on so that
 * several React components rendering the same reading could not advance the
 * streak twice. That is a class, so this is one. Hold a single instance for
 * the lifetime of the data source and call [update] once per new reading.
 *
 * Not thread-safe by design; confine it to whichever dispatcher owns the
 * provider, the same as any other piece of mutable model state.
 */
class TrendTracker(
    private val streakToSwitch: Int = 2,
) {
    private var displayed: TrendLevel? = null
    private var candidate: TrendLevel? = null
    private var streak = 0

    fun reset() {
        displayed = null
        candidate = null
        streak = 0
    }

    /**
     * Fold a new reading into the trend. Returns null when a slope cannot be
     * computed from the available history, which the UI renders as "?".
     */
    fun update(history: List<GlucoseReading>, current: GlucoseReading?): ComputedTrend? {
        if (current == null) return null

        val velocity = rawVelocity(history, current)
        if (velocity == null) {
            // No slope: reset so the next real slope shows immediately.
            reset()
            return null
        }

        val raw = TrendLevel.forVelocity(velocity)
        val shown = displayed
        when {
            shown == null -> displayed = raw          // first computable slope shows immediately
            raw != shown -> {
                if (candidate == raw) streak += 1 else { candidate = raw; streak = 1 }
                if (streak >= streakToSwitch) {
                    displayed = raw
                    candidate = null
                    streak = 0
                }
            }
            else -> { candidate = null; streak = 0 }
        }

        return ComputedTrend(
            level = displayed!!,
            velocity = (velocity * 100).roundToInt() / 100.0,
        )
    }

    private companion object {
        /** Readings per moving-average endpoint. */
        const val SMOOTH_N = 3

        /** How far back the slope may look. */
        val WINDOW = 25.minutes

        /** Averaged endpoints closer together than this cannot give a stable slope. */
        val MIN_SPAN = 8.minutes
    }

    private class Centroid(val value: Double, val timeMs: Long)

    private fun centroid(readings: List<GlucoseReading>): Centroid {
        var v = 0.0
        var t = 0L
        for (r in readings) {
            v += r.value
            t += r.timestamp.toEpochMilliseconds()
        }
        return Centroid(v / readings.size, t / readings.size)
    }

    /** Raw smoothed velocity, or null when readings are too sparse. */
    private fun rawVelocity(history: List<GlucoseReading>, current: GlucoseReading): Double? {
        val now = current.timestamp
        val recent = history
            .filter { it.timestamp <= now && now - it.timestamp <= WINDOW }
            .toMutableList()

        if (recent.none { it.timestamp == now }) recent.add(current)
        recent.sortBy { it.timestamp }

        // Need enough points that the two averaged endpoints do not share readings.
        if (recent.size < SMOOTH_N + 2) return null

        val head = centroid(recent.takeLast(SMOOTH_N))   // newest 3
        val tail = centroid(recent.take(SMOOTH_N))       // oldest 3 in window
        val spanMs = head.timeMs - tail.timeMs
        if (spanMs < MIN_SPAN.inWholeMilliseconds) return null

        return (head.value - tail.value) / (spanMs / 60_000.0)
    }
}
