package com.pumpdash.core

import com.pumpdash.core.model.GlucoseReading
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Fixed reference point so nothing in the suite depends on the wall clock. */
val T0: Instant = Instant.parse("2026-08-17T12:00:00Z")

/** Readings every [stepMinutes] starting at [base], oldest first. */
fun readings(
    vararg values: Int,
    base: Instant = T0,
    stepMinutes: Int = 5,
): List<GlucoseReading> = values.mapIndexed { i, v ->
    GlucoseReading(value = v, timestamp = base + (i * stepMinutes).minutes)
}

/**
 * Arithmetic ramp of [count] readings starting at [start], stepping by [delta]
 * every 5 minutes.
 *
 * For a 5-reading window the smoothed velocity works out to delta/5 mg/dL/min:
 * the head centroid sits two steps after the tail centroid, so the rise is
 * 2*delta over 10 minutes. That makes the Dexcom level boundaries easy to
 * target exactly -- delta 5 is 1.0 (Steady), 11 is 2.2 (Rising), 16 is 3.2
 * (RisingFast).
 */
fun ramp(
    start: Int,
    delta: Int,
    count: Int = 5,
    base: Instant = T0,
    stepMinutes: Int = 5,
): List<GlucoseReading> = (0 until count).map { i ->
    GlucoseReading(value = start + i * delta, timestamp = base + (i * stepMinutes).minutes)
}
