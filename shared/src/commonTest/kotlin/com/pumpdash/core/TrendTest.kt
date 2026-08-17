package com.pumpdash.core

import com.pumpdash.core.math.TrendLevel
import com.pumpdash.core.math.TrendTracker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TrendTest {

    private fun levelOf(values: List<com.pumpdash.core.model.GlucoseReading>): TrendLevel? =
        TrendTracker().update(values, values.last())?.level

    // --- not enough to say anything -----------------------------------------

    @Test
    fun tooFewReadingsGivesNoTrend() {
        // Needs SMOOTH_N + 2 = 5 readings before the averaged endpoints stop
        // sharing data. Four is not enough, and a fake "Steady" would be worse
        // than the "?" the UI shows for null.
        assertNull(levelOf(ramp(start = 100, delta = 10, count = 4)))
    }

    @Test
    fun readingsCrammedIntoTooShortASpanGiveNoTrend() {
        // Five readings one minute apart: the centroids are only 2 minutes
        // apart, well under the 8 minute minimum span.
        assertNull(levelOf(ramp(start = 100, delta = 2, count = 5, stepMinutes = 1)))
    }

    @Test
    fun noCurrentReadingGivesNoTrend() {
        assertNull(TrendTracker().update(ramp(100, 10), null))
    }

    // --- levels --------------------------------------------------------------

    @Test
    fun flatHistoryIsSteady() {
        assertEquals(TrendLevel.Steady, levelOf(readings(100, 100, 100, 100, 100)))
    }

    @Test
    fun dexcomVelocityBoundaries() {
        // velocity works out to delta/5 mg/dL per minute for a 5-point window
        assertEquals(TrendLevel.Steady, levelOf(ramp(100, 5)))            // 1.0, not > 1
        assertEquals(TrendLevel.RisingSlightly, levelOf(ramp(100, 6)))    // 1.2
        assertEquals(TrendLevel.Rising, levelOf(ramp(100, 11)))           // 2.2
        assertEquals(TrendLevel.RisingFast, levelOf(ramp(100, 16)))       // 3.2
    }

    @Test
    fun fallingMirrorsRising() {
        assertEquals(TrendLevel.FallingSlightly, levelOf(ramp(300, -6)))
        assertEquals(TrendLevel.Falling, levelOf(ramp(300, -11)))
        assertEquals(TrendLevel.FallingFast, levelOf(ramp(300, -16)))
    }

    @Test
    fun velocityIsRoundedToTwoDecimals() {
        val t = TrendTracker().update(ramp(100, 11), ramp(100, 11).last())
        assertNotNull(t)
        assertEquals(2.2, t.velocity)
    }

    @Test
    fun arrowAndDescriptionAgreeWithLevel() {
        val t = TrendTracker().update(ramp(100, 16), ramp(100, 16).last())
        assertNotNull(t)
        assertEquals(TrendLevel.RisingFast, t.level)
        assertEquals("⇈", t.arrow)
        assertEquals("Rising quickly", t.description)
    }

    // --- hysteresis ----------------------------------------------------------

    @Test
    fun aSingleDeviatingWindowDoesNotFlipTheArrow() {
        val tracker = TrendTracker()
        val flat = readings(100, 100, 100, 100, 100)
        val rising = ramp(100, 11)

        // First computable slope shows immediately.
        assertEquals(TrendLevel.Steady, tracker.update(flat, flat.last())?.level)

        // One rising window is not enough to switch.
        assertEquals(TrendLevel.Steady, tracker.update(rising, rising.last())?.level)

        // A second consecutive rising window is.
        assertEquals(TrendLevel.Rising, tracker.update(rising, rising.last())?.level)
    }

    @Test
    fun aStreakBrokenByADifferentLevelStartsOver() {
        val tracker = TrendTracker()
        val flat = readings(100, 100, 100, 100, 100)
        val rising = ramp(100, 11)
        val falling = ramp(300, -11)

        assertEquals(TrendLevel.Steady, tracker.update(flat, flat.last())?.level)
        assertEquals(TrendLevel.Steady, tracker.update(rising, rising.last())?.level)
        // different candidate resets the streak
        assertEquals(TrendLevel.Steady, tracker.update(falling, falling.last())?.level)
        // so this is only the second Falling, which does switch
        assertEquals(TrendLevel.Falling, tracker.update(falling, falling.last())?.level)
    }

    @Test
    fun losingTheSlopeResetsSoTheNextRealSlopeShowsImmediately() {
        val tracker = TrendTracker()
        val flat = readings(100, 100, 100, 100, 100)
        val rising = ramp(100, 11)

        assertEquals(TrendLevel.Steady, tracker.update(flat, flat.last())?.level)

        // Gap in the data: no computable slope at all.
        assertNull(tracker.update(ramp(100, 10, count = 4), ramp(100, 10, count = 4).last()))

        // Having reset, the next good slope is shown without waiting for a streak.
        assertEquals(TrendLevel.Rising, tracker.update(rising, rising.last())?.level)
    }

    @Test
    fun currentReadingNotPresentInHistoryIsStillIncluded() {
        val history = readings(100, 100, 100, 100)
        val current = com.pumpdash.core.model.GlucoseReading(
            value = 100,
            timestamp = history.last().timestamp + kotlin.time.Duration.parse("5m"),
        )
        // four in history plus the current one clears the five-reading minimum
        assertEquals(TrendLevel.Steady, TrendTracker().update(history, current)?.level)
    }
}
