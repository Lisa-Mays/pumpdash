package com.pumpdash.core

import com.pumpdash.core.model.DashboardSnapshot
import com.pumpdash.core.model.GlucoseRange
import com.pumpdash.core.model.GlucoseReading
import com.pumpdash.core.model.PumpStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class ModelTest {

    @Test
    fun mmolIsDerivedAndRoundedToOneDecimal() {
        assertEquals(5.6, GlucoseReading(100, T0).mmolL)
        assertEquals(6.7, GlucoseReading(120, T0).mmolL)
        assertEquals(10.0, GlucoseReading(180, T0).mmolL)
    }

    @Test
    fun stalenessIsEvaluatedAgainstTheSuppliedNow() {
        // Two missed 5-minute samples plus slack; a reading dated ahead of now is fresh.
        val r = GlucoseReading(100, T0)
        assertFalse(r.isStale(T0 + 11.minutes))
        assertFalse(r.isStale(T0 + 12.minutes))
        assertTrue(r.isStale(T0 + 13.minutes))
        assertFalse(GlucoseReading(100, T0 + 10.minutes).isStale(T0))
    }

    @Test
    fun snapshotFallsBackToDefaultThresholds() {
        val snap = DashboardSnapshot()
        assertEquals(GlucoseRange.Default.low, snap.ranges.low)
        assertEquals(GlucoseRange.Default.high, snap.ranges.high)
    }

    @Test
    fun pumpProfileThresholdsWinWhenReported() {
        val snap = DashboardSnapshot(pump = PumpStatus(lowThreshold = 80, highThreshold = 160))
        assertEquals(80, snap.ranges.low)
        assertEquals(160, snap.ranges.high)
        // urgent bounds are not pump-reported and stay at the defaults
        assertEquals(GlucoseRange.Default.urgentLow, snap.ranges.urgentLow)
        assertEquals(GlucoseRange.Default.urgentHigh, snap.ranges.urgentHigh)
    }

    @Test
    fun aPartialPumpProfileOnlyOverridesWhatItReports() {
        val snap = DashboardSnapshot(pump = PumpStatus(highThreshold = 160))
        assertEquals(GlucoseRange.Default.low, snap.ranges.low)
        assertEquals(160, snap.ranges.high)
    }
}
