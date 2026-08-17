package com.pumpdash.core

import com.pumpdash.core.math.ComputedTrend
import com.pumpdash.core.math.Summary
import com.pumpdash.core.math.TrendLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class SummaryTest {

    private val steady = ComputedTrend(TrendLevel.Steady, 0.0)
    private val rising = ComputedTrend(TrendLevel.Rising, 2.2)
    private val falling = ComputedTrend(TrendLevel.Falling, -2.2)

    // --- refusals ------------------------------------------------------------

    @Test
    fun noCurrentReadingSaysNothing() {
        assertNull(Summary.describe(readings(100, 100, 100), null, null, steady, T0))
    }

    @Test
    fun staleDataDescribesNothing() {
        val h = readings(100, 100, 100, 100, 100, 100)
        val current = h.last()
        assertNull(Summary.describe(h, current, null, steady, current.timestamp + 13.minutes))
    }

    @Test
    fun tooFewReadingsSaysNothing() {
        val h = readings(100, 100)
        assertNull(Summary.describe(h, h.last(), null, steady, h.last().timestamp))
    }

    @Test
    fun noTrendSaysNothingRatherThanContradictTheArrow() {
        val h = readings(100, 100, 100, 100, 100, 100)
        assertNull(Summary.describe(h, h.last(), null, null, h.last().timestamp))
    }

    @Test
    fun wobblingWithoutAStorySaysNothing() {
        // Steady arrow, but the readings swing well outside the 20 mg/dL band,
        // so there is no steady run to describe.
        val h = readings(100, 160, 105, 155, 110, 150)
        assertNull(Summary.describe(h, h.last(), null, steady, h.last().timestamp))
    }

    // --- steady --------------------------------------------------------------

    @Test
    fun steadyRunIsDescribedWithADurationAndAFriendlyValue() {
        val h = readings(100, 100, 100, 100, 100, 100)   // 25 minutes of flat
        val current = h.last()
        assertEquals(
            "Steady around 100 for the last 25 minutes",
            Summary.describe(h, current, null, steady, current.timestamp),
        )
    }

    @Test
    fun steadyValueRoundsToNearestFive() {
        val h = readings(102, 103, 104, 103, 102, 103)
        val current = h.last()
        assertEquals(
            "Steady around 105 for the last 25 minutes",
            Summary.describe(h, current, null, steady, current.timestamp),
        )
    }

    @Test
    fun tooShortASteadyRunSaysNothing() {
        // Three readings ten minutes apart is under the fifteen minute minimum.
        val h = readings(100, 100, 100, base = T0, stepMinutes = 5)
        val current = h.last()
        assertNull(Summary.describe(h, current, null, steady, current.timestamp))
    }

    // --- moving --------------------------------------------------------------

    @Test
    fun risingReportsTheThirtyMinuteDelta() {
        val h = ramp(start = 100, delta = 11, count = 9)   // 40 minutes
        val current = h.last()
        assertEquals(
            "Rising over the last 30 minutes • +66 mg/dL",
            Summary.describe(h, current, null, rising, current.timestamp),
        )
    }

    @Test
    fun risingDoesNotMentionIobEvenWhenItIsHigh() {
        // IOB matters when glucose is falling. On the way up it is noise.
        val h = ramp(start = 100, delta = 11, count = 9)
        val current = h.last()
        assertEquals(
            "Rising over the last 30 minutes • +66 mg/dL",
            Summary.describe(h, current, 3.5, rising, current.timestamp),
        )
    }

    @Test
    fun fallingMentionsInsulinOnBoard() {
        val h = ramp(start = 300, delta = -11, count = 9)
        val current = h.last()
        assertEquals(
            "Falling over the last 30 minutes • -66 mg/dL • 1.5 U IOB",
            Summary.describe(h, current, 1.5, falling, current.timestamp),
        )
    }

    @Test
    fun wholeNumberIobDropsTheTrailingZero() {
        val h = ramp(start = 300, delta = -11, count = 9)
        val current = h.last()
        assertEquals(
            "Falling over the last 30 minutes • -66 mg/dL • 2 U IOB",
            Summary.describe(h, current, 2.0, falling, current.timestamp),
        )
    }

    @Test
    fun negligibleIobIsOmitted() {
        val h = ramp(start = 300, delta = -11, count = 9)
        val current = h.last()
        assertEquals(
            "Falling over the last 30 minutes • -66 mg/dL",
            Summary.describe(h, current, 0.4, falling, current.timestamp),
        )
    }

    @Test
    fun withoutAReferenceThirtyMinutesBackTheDeltaIsOmitted() {
        // Only 15 minutes of history: no reading old enough to anchor a
        // thirty minute delta, so the sentence drops it rather than lying.
        val h = ramp(start = 100, delta = 11, count = 4)
        val current = h.last()
        assertEquals("Rising", Summary.describe(h, current, null, rising, current.timestamp))
    }

    @Test
    fun readingsOlderThanTheLookbackAreIgnored() {
        val old = readings(100, 100, 100, base = T0 - 5.hours)
        val recent = readings(100, 100, 100, 100, 100, 100, base = T0)
        val current = recent.last()
        // Still describes the recent flat run; the five-hour-old block is out of scope.
        assertEquals(
            "Steady around 100 for the last 25 minutes",
            Summary.describe(old + recent, current, null, steady, current.timestamp),
        )
    }

    // --- duration wording ----------------------------------------------------

    @Test
    fun durationWording() {
        assertEquals("25 minutes", Summary.friendlyDuration(25 * 60_000L))
        assertEquals("hour", Summary.friendlyDuration(60 * 60_000L))
        assertEquals("hour", Summary.friendlyDuration(70 * 60_000L))
        assertEquals("1h 15m", Summary.friendlyDuration(75 * 60_000L))
        assertEquals("2 hours", Summary.friendlyDuration(120 * 60_000L))
    }

    @Test
    fun durationRoundsToNearestFiveMinutes() {
        assertEquals("25 minutes", Summary.friendlyDuration(23 * 60_000L))
        assertEquals("30 minutes", Summary.friendlyDuration(28 * 60_000L))
    }
}
