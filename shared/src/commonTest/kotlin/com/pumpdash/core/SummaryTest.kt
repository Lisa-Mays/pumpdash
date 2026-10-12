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

    /** Flat at 100 from 60 to 35 minutes back, then a climb to 160 over the last 30 minutes. */
    private val climb = readings(100, 100, 100, 100, 100, 100, 100, 110, 120, 130, 140, 150, 160, base = T0 - 60.minutes)

    /** The same shape mirrored: a fall from 160 to 100. */
    private val fall = climb.map { it.copy(value = 260 - it.value) }

    @Test
    fun aRiseIsMeasuredFromWhereItStartedInTheArrowsWords() {
        // Ported from summary.test.ts. The flat stretch before the climb does not count toward its duration.
        assertEquals(
            "Rising over the last 30 minutes • +60 mg/dL",
            Summary.describe(climb, climb.last(), 3.0, rising, T0),
        )
    }

    @Test
    fun iobIsAddedOnlyToAFall() {
        assertEquals(
            "Falling over the last 30 minutes • -60 mg/dL • 1.5 u IOB",
            Summary.describe(fall, fall.last(), 1.5, falling, T0),
        )
    }

    @Test
    fun wholeNumberIobDropsTheTrailingZero() {
        assertEquals(
            "Falling over the last 30 minutes • -60 mg/dL • 2 u IOB",
            Summary.describe(fall, fall.last(), 2.0, falling, T0),
        )
    }

    @Test
    fun negligibleIobIsOmitted() {
        assertEquals(
            "Falling over the last 30 minutes • -60 mg/dL",
            Summary.describe(fall, fall.last(), 0.4, falling, T0),
        )
    }

    @Test
    fun aMoveShorterThanTwelveMinutesGetsNoNumber() {
        // Flat, then one ten-minute jump: too short a run to be worth a number.
        val h = readings(100, 100, 100, 100, 112, 124)
        assertEquals("Rising", Summary.describe(h, h.last(), null, rising, h.last().timestamp))
    }

    @Test
    fun aRiseAfterADipCountsFromTheDipNotFromThirtyMinutesBack() {
        // A fixed 30-minute window here would straddle the dip and print a
        // number that contradicts the verb. The turn is the low at 90.
        val h = readings(130, 120, 110, 100, 90, 100, 110, 120)
        assertEquals(
            "Rising over the last 15 minutes • +30 mg/dL",
            Summary.describe(h, h.last(), null, rising, h.last().timestamp),
        )
    }

    @Test
    fun aSteadyArrowOverAFreshJumpSaysNothing() {
        // Inside the band overall, but the tail just moved more than 10 mg/dL:
        // calling that "steady" over-claims.
        val h = readings(100, 100, 100, 100, 100, 112)
        assertNull(Summary.describe(h, h.last(), null, steady, h.last().timestamp))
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
