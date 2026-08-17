package com.pumpdash.core

import com.pumpdash.core.math.GlucoseMath
import com.pumpdash.core.model.GlucoseRange
import com.pumpdash.core.model.GlucoseZone
import com.pumpdash.core.model.StatusLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class GlucoseMathTest {

    // --- zones ---------------------------------------------------------------

    @Test
    fun zoneBoundaries() {
        assertEquals(GlucoseZone.UrgentLow, GlucoseMath.zoneFor(40))
        assertEquals(GlucoseZone.UrgentLow, GlucoseMath.zoneFor(55))
        assertEquals(GlucoseZone.Low, GlucoseMath.zoneFor(56))
        assertEquals(GlucoseZone.Low, GlucoseMath.zoneFor(69))
        assertEquals(GlucoseZone.InRange, GlucoseMath.zoneFor(70))
        assertEquals(GlucoseZone.InRange, GlucoseMath.zoneFor(180))
        assertEquals(GlucoseZone.High, GlucoseMath.zoneFor(181))
        assertEquals(GlucoseZone.High, GlucoseMath.zoneFor(249))
        assertEquals(GlucoseZone.UrgentHigh, GlucoseMath.zoneFor(250))
    }

    /**
     * The zone boundaries and the time-in-range calculation must agree, or a
     * reading gets drawn in a low or high colour while quietly counting toward
     * the in-range number. 70..180 inclusive is the standard clinical range.
     */
    @Test
    fun bothThresholdsAreThemselvesInRangeAndTimeInRangeAgrees() {
        assertEquals(GlucoseZone.Low, GlucoseMath.zoneFor(69))
        assertEquals(GlucoseZone.InRange, GlucoseMath.zoneFor(70))
        assertEquals(GlucoseZone.InRange, GlucoseMath.zoneFor(180))
        assertEquals(GlucoseZone.High, GlucoseMath.zoneFor(181))

        assertEquals(0, GlucoseMath.timeInRange(readings(69)))
        assertEquals(100, GlucoseMath.timeInRange(readings(70)))
        assertEquals(100, GlucoseMath.timeInRange(readings(180)))
        assertEquals(0, GlucoseMath.timeInRange(readings(181)))
    }

    /** Belt and braces: no value may be classified out of range and counted in it. */
    @Test
    fun noValueIsBothOutOfZoneAndInRange() {
        for (v in 20..400) {
            val inZone = GlucoseMath.zoneFor(v) == GlucoseZone.InRange
            val counted = GlucoseMath.timeInRange(readings(v)) == 100
            assertEquals(inZone, counted, "disagreement at $v mg/dL")
        }
    }

    @Test
    fun pumpProfileThresholdsOverrideTheDefaults() {
        val tight = GlucoseRange(low = 80, high = 140)
        assertEquals(GlucoseZone.Low, GlucoseMath.zoneFor(79, tight))
        assertEquals(GlucoseZone.InRange, GlucoseMath.zoneFor(80, tight))
        assertEquals(GlucoseZone.InRange, GlucoseMath.zoneFor(120, tight))
        assertEquals(GlucoseZone.InRange, GlucoseMath.zoneFor(140, tight))
        assertEquals(GlucoseZone.High, GlucoseMath.zoneFor(141, tight))
    }

    // --- aggregates ----------------------------------------------------------

    @Test
    fun averageIsNullWithNoReadings() {
        assertNull(GlucoseMath.averageBg(emptyList()))
        assertNull(GlucoseMath.timeInRange(emptyList()))
    }

    @Test
    fun averageRoundsToNearestWholeNumber() {
        assertEquals(120, GlucoseMath.averageBg(readings(100, 130, 130)))
        assertEquals(101, GlucoseMath.averageBg(readings(100, 101, 101)))
    }

    @Test
    fun timeInRangeIsAPercentage() {
        // three of four inside 70..180
        assertEquals(75, GlucoseMath.timeInRange(readings(100, 120, 150, 250)))
        assertEquals(100, GlucoseMath.timeInRange(readings(100, 120, 150)))
        assertEquals(0, GlucoseMath.timeInRange(readings(40, 300)))
    }

    @Test
    fun urgentZonesTakePrecedenceOverTheOuterZones() {
        assertEquals(GlucoseZone.UrgentLow, GlucoseMath.zoneFor(55))
        assertEquals(GlucoseZone.Low, GlucoseMath.zoneFor(56))
        assertEquals(GlucoseZone.High, GlucoseMath.zoneFor(249))
        assertEquals(GlucoseZone.UrgentHigh, GlucoseMath.zoneFor(250))
    }

    // --- device status -------------------------------------------------------

    @Test
    fun batteryLevels() {
        assertEquals(StatusLevel.Danger, GlucoseMath.batteryLevel(10))
        assertEquals(StatusLevel.Warn, GlucoseMath.batteryLevel(11))
        assertEquals(StatusLevel.Warn, GlucoseMath.batteryLevel(20))
        assertEquals(StatusLevel.Ok, GlucoseMath.batteryLevel(21))
    }

    @Test
    fun insulinLevels() {
        assertEquals(StatusLevel.Danger, GlucoseMath.insulinLevel(10.0))
        assertEquals(StatusLevel.Warn, GlucoseMath.insulinLevel(15.5))
        assertEquals(StatusLevel.Ok, GlucoseMath.insulinLevel(20.5))
    }

    @Test
    fun uploadLevelTracksHoursSinceLastUpload() {
        assertEquals(StatusLevel.Ok, GlucoseMath.uploadLevel(T0, T0 + 2.hours))
        assertEquals(StatusLevel.Warn, GlucoseMath.uploadLevel(T0, T0 + 4.hours))
        assertEquals(StatusLevel.Danger, GlucoseMath.uploadLevel(T0, T0 + 7.hours))
    }

    @Test
    fun uploadLevelBoundariesAreExclusive() {
        assertEquals(StatusLevel.Ok, GlucoseMath.uploadLevel(T0, T0 + 3.hours))
        assertEquals(StatusLevel.Warn, GlucoseMath.uploadLevel(T0, T0 + 3.hours + 1.minutes))
        assertEquals(StatusLevel.Warn, GlucoseMath.uploadLevel(T0, T0 + 6.hours))
        assertEquals(StatusLevel.Danger, GlucoseMath.uploadLevel(T0, T0 + 6.hours + 1.minutes))
    }

    // --- windowing -----------------------------------------------------------

    @Test
    fun windowKeepsOnlyRecentReadingsSortedOldestFirst() {
        // hourly readings at T0 .. T0+4h
        val all = readings(100, 110, 120, 130, 140, base = T0, stepMinutes = 60)

        // From T0+4h a three hour window reaches back to T0+1h. That bound is
        // inclusive, so the T0 reading drops out and the T0+1h one stays.
        val last3h = GlucoseMath.window(all, hours = 3, now = T0 + 4.hours)
        assertEquals(listOf(110, 120, 130, 140), last3h.map { it.value })

        // One minute later, the T0+1h reading falls out too.
        val slightlyLater = GlucoseMath.window(all, hours = 3, now = T0 + 4.hours + 1.minutes)
        assertEquals(listOf(120, 130, 140), slightlyLater.map { it.value })
    }

    @Test
    fun windowSortsOldestFirstRegardlessOfInputOrder() {
        val shuffled = readings(100, 110, 120, base = T0, stepMinutes = 5).reversed()
        val w = GlucoseMath.window(shuffled, hours = 24, now = T0 + 1.hours)
        assertEquals(listOf(100, 110, 120), w.map { it.value })
    }
}
