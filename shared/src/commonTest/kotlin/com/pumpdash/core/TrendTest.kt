package com.pumpdash.core

import com.pumpdash.core.math.Trend
import com.pumpdash.core.math.TrendLevel
import com.pumpdash.core.model.GlucoseReading
import com.pumpdash.core.model.GlucoseSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Ported from src/utils/trend.test.ts. */
class TrendTest {

    private fun trendOf(vararg values: Int) = readings(*values).let { Trend.compute(it, it.last()) }

    @Test
    fun tooLittleRecentHistoryGivesNoTrend() {
        assertNull(trendOf(120))
        // The only earlier reading is 20 minutes back.
        val h = listOf(GlucoseReading(120, T0), GlucoseReading(130, T0 + 20.minutes))
        assertNull(Trend.compute(h, h[1]))
        assertNull(Trend.compute(readings(100, 110), null))
    }

    @Test
    fun readsStandardCgmRates() {
        assertEquals("Rising", trendOf(100, 112, 125, 137, 150)?.description)
        assertEquals("Falling slightly", trendOf(150, 142, 134, 126)?.description)
        assertEquals("Falling quickly", trendOf(200, 180, 160, 140)?.description)
        assertEquals("Steady", trendOf(118, 120, 119, 121, 120, 119, 120, 121)?.description)
    }

    @Test
    fun followsAJumpAtOnceInsteadOfTheReadingsBeforeIt() {
        // Falling, then +15 in five minutes.
        assertEquals("Rising", trendOf(100, 95, 90, 105)?.description)
    }

    @Test
    fun neverPointsAgainstTheDeltaShownNextToIt() {
        // Falling, then +5: not "falling slightly".
        assertEquals(TrendLevel.Steady, trendOf(110, 100, 92, 85, 90)?.level)
        // Rising, then -6.
        assertEquals(TrendLevel.Steady, trendOf(90, 102, 114, 126, 120)?.level)
    }

    @Test
    fun keepsOneNoisyStepFromSwingingASteadyRun() {
        assertEquals("Steady", trendOf(120, 121, 119, 120, 124)?.description)
    }

    @Test
    fun usesTheSamePreviousReadingAsTheShownDelta() {
        val h = readings(100, 110)
        assertSame(h[0], Trend.previousReading(h, h[1]))
        assertEquals(2.0, Trend.compute(h, h[1])?.velocity)
    }

    @Test
    fun ignoresTheOtherFeedsCopyOfTheCurrentSample() {
        // The pump relays a fall of 2.5 mg/dL/min; the CGM feed stalled on its copy of the newest sample.
        val pump = readings(150, 138, 125, 113).map { it.copy(source = GlucoseSource.Pump) }
        val current = pump.last()
        val staleCgm = GlucoseReading(113, current.timestamp - 100.seconds)
        val h = pump.dropLast(1) + staleCgm + current
        assertSame(pump[2], Trend.previousReading(h, current))
        assertEquals("Falling", Trend.compute(h, current)?.description)
    }

    @Test
    fun levelBoundariesAreTheStandardCgmOnes() {
        assertEquals(TrendLevel.Steady, TrendLevel.forVelocity(1.0))
        assertEquals(TrendLevel.RisingSlightly, TrendLevel.forVelocity(1.01))
        assertEquals(TrendLevel.Rising, TrendLevel.forVelocity(2.5))
        assertEquals(TrendLevel.RisingFast, TrendLevel.forVelocity(3.2))
        assertEquals(TrendLevel.FallingFast, TrendLevel.forVelocity(-3.2))
    }
}
