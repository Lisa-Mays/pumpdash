package com.pumpdash.core.math

import com.pumpdash.core.model.GlucoseRange
import com.pumpdash.core.model.GlucoseReading
import com.pumpdash.core.model.GlucoseZone
import com.pumpdash.core.model.StatusLevel
import kotlin.math.roundToInt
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
     * Both thresholds are themselves in range: at the defaults 69 is Low, 70
     * through 180 are InRange, and 181 is High. That is the standard clinical
     * time-in-range definition, and it matches [timeInRange] exactly, so a
     * reading can never be shown in an out-of-range colour while still counting
     * toward the in-range percentage.
     */
    fun zoneFor(value: Int, ranges: GlucoseRange = GlucoseRange.Default): GlucoseZone = when {
        value <= ranges.urgentLow -> GlucoseZone.UrgentLow
        value < ranges.low -> GlucoseZone.Low
        value >= ranges.urgentHigh -> GlucoseZone.UrgentHigh
        value > ranges.high -> GlucoseZone.High
        else -> GlucoseZone.InRange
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

    /** The pump uploads roughly hourly; flag when uploads have clearly stopped. */
    fun uploadLevel(lastUpload: Instant, now: Instant): StatusLevel {
        val hours = (now - lastUpload).inWholeMinutes / 60.0
        return when {
            hours > 6 -> StatusLevel.Danger
            hours > 3 -> StatusLevel.Warn
            else -> StatusLevel.Ok
        }
    }

    fun averageBg(readings: List<GlucoseReading>): Int? {
        if (readings.isEmpty()) return null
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
        if (readings.isEmpty()) return null
        val inRange = readings.count { it.value >= ranges.low && it.value <= ranges.high }
        return ((inRange.toDouble() / readings.size) * 100).roundToInt()
    }

    /** Readings within the last [hours], newest last. */
    fun window(readings: List<GlucoseReading>, hours: Int, now: Instant): List<GlucoseReading> {
        val cutoff = now - kotlin.time.Duration.parse("${hours}h")
        return readings.filter { it.timestamp >= cutoff }.sortedBy { it.timestamp }
    }
}
