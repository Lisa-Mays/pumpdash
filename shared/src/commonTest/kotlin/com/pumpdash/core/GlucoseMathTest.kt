package com.pumpdash.core

import com.pumpdash.core.math.GlucoseMath
import com.pumpdash.core.model.GlucoseRange
import com.pumpdash.core.model.GlucoseSource
import com.pumpdash.core.model.GlucoseZone
import com.pumpdash.core.model.PumpStatus
import com.pumpdash.core.model.StatusLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class GlucoseMathTest {

    // --- zones ---------------------------------------------------------------

    @Test
    fun pumpLimitsFollowTheUploadCadence() {
        fun pump(age: kotlin.time.Duration) = PumpStatus(dataTime = T0 - age)
        // cadence unknown: 5-minute uploads are expected
        assertEquals(20.minutes, GlucoseMath.pumpDataStaleAfter(null))
        assertEquals(GlucoseMath.PUMP_DATA_STALE, GlucoseMath.pumpDataStaleAfter(null))
        assertFalse(GlucoseMath.isPumpDataStale(pump(19.minutes), true, T0))
        assertTrue(GlucoseMath.isPumpDataStale(pump(21.minutes), true, T0))
        assertEquals(StatusLevel.Ok, GlucoseMath.uploadLevel(T0 - 10.minutes, T0))
        assertEquals(StatusLevel.Warn, GlucoseMath.uploadLevel(T0 - 11.minutes, T0))
        assertEquals(StatusLevel.Warn, GlucoseMath.uploadLevel(T0 - 20.minutes, T0))
        assertEquals(StatusLevel.Danger, GlucoseMath.uploadLevel(T0 - 21.minutes, T0))
        // hourly uploads (no Sugarmate): the hourly limits
        assertEquals(90.minutes, GlucoseMath.pumpDataStaleAfter(60.minutes))
        assertEquals(StatusLevel.Ok, GlucoseMath.uploadLevel(T0 - 119.minutes, T0, 60.minutes))
        assertEquals(StatusLevel.Warn, GlucoseMath.uploadLevel(T0 - 121.minutes, T0, 60.minutes))
        assertEquals(StatusLevel.Danger, GlucoseMath.uploadLevel(T0 - 241.minutes, T0, 60.minutes))
        assertEquals(60.minutes, GlucoseMath.expectedUploadInterval(60.minutes))
        assertEquals(2.hours, GlucoseMath.expectedUploadInterval(5.hours))
        assertEquals(6.minutes, GlucoseMath.expectedUploadInterval(6.minutes))
        // 5-minute uploads (Sugarmate)
        assertEquals(20.minutes, GlucoseMath.pumpDataStaleAfter(5.minutes))
        assertFalse(GlucoseMath.isPumpDataStale(pump(19.minutes), true, T0, 5.minutes))
        assertTrue(GlucoseMath.isPumpDataStale(pump(21.minutes), true, T0, 5.minutes))
        assertTrue(GlucoseMath.isPumpDataStale(pump(1.minutes), false, T0, 5.minutes))
        assertEquals(StatusLevel.Ok, GlucoseMath.uploadLevel(T0 - 9.minutes, T0, 5.minutes))
        assertEquals(StatusLevel.Warn, GlucoseMath.uploadLevel(T0 - 11.minutes, T0, 5.minutes))
        assertEquals(StatusLevel.Danger, GlucoseMath.uploadLevel(T0 - 21.minutes, T0, 5.minutes))
    }

    @Test
    fun uploadCadenceInWords() {
        assertEquals("around every 5 minutes", GlucoseMath.uploadCadenceText(5.minutes))
        assertEquals("around every 5 minutes", GlucoseMath.uploadCadenceText(4.minutes + 50.seconds))
        assertEquals("around every 5 minutes", GlucoseMath.uploadCadenceText(null))
        assertEquals("about once an hour", GlucoseMath.uploadCadenceText(61.minutes))
        assertEquals("around every 7 minutes", GlucoseMath.uploadCadenceText(7.minutes))
    }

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
        // Urgent high starts above 250, the consensus "very high" band.
        assertEquals(GlucoseZone.High, GlucoseMath.zoneFor(250))
        assertEquals(GlucoseZone.UrgentHigh, GlucoseMath.zoneFor(251))
    }

    /** [count] readings of [value]: enough for a 24h figure at the default. */
    private fun many(value: Int, count: Int = GlucoseMath.MIN_STATS_READINGS) = readings(*IntArray(count) { value })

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

        assertEquals(0, GlucoseMath.timeInRange(many(69)))
        assertEquals(100, GlucoseMath.timeInRange(many(70)))
        assertEquals(100, GlucoseMath.timeInRange(many(180)))
        assertEquals(0, GlucoseMath.timeInRange(many(181)))
    }

    /** Belt and braces: no value may be classified out of range and counted in it. */
    @Test
    fun noValueIsBothOutOfZoneAndInRange() {
        for (v in 20..400) {
            val inZone = GlucoseMath.zoneFor(v) == GlucoseZone.InRange
            val counted = GlucoseMath.timeInRange(many(v)) == 100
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
        assertEquals(120, GlucoseMath.averageBg(many(100, 12) + many(130, 24)))
        assertEquals(101, GlucoseMath.averageBg(many(100, 12) + many(101, 24)))
    }

    @Test
    fun timeInRangeIsAPercentage() {
        // three of four inside 70..180
        assertEquals(75, GlucoseMath.timeInRange(many(120, 27) + many(250, 9)))
        assertEquals(100, GlucoseMath.timeInRange(many(150)))
        assertEquals(0, GlucoseMath.timeInRange(many(40, 18) + many(300, 18)))
    }

    @Test
    fun noTwentyFourHourFigureFromAHandfulOfReadings() {
        assertNull(GlucoseMath.timeInRange(readings(120)))
        assertNull(GlucoseMath.averageBg(many(120, GlucoseMath.MIN_STATS_READINGS - 1)))
    }

    @Test
    fun urgentZonesTakePrecedenceOverTheOuterZones() {
        assertEquals(GlucoseZone.UrgentLow, GlucoseMath.zoneFor(55))
        assertEquals(GlucoseZone.Low, GlucoseMath.zoneFor(56))
        assertEquals(GlucoseZone.High, GlucoseMath.zoneFor(250))
        assertEquals(GlucoseZone.UrgentHigh, GlucoseMath.zoneFor(251))
    }

    @Test
    fun neverCallsAnInRangeValueUrgentWhenAPumpThresholdSitsOnAnUrgentLimit() {
        val ranges = GlucoseRange(urgentLow = 55, low = 55, high = 250, urgentHigh = 250)
        assertEquals(GlucoseZone.InRange, GlucoseMath.zoneFor(250, ranges))
        assertEquals(GlucoseZone.UrgentHigh, GlucoseMath.zoneFor(251, ranges))
        assertEquals(GlucoseZone.InRange, GlucoseMath.zoneFor(55, ranges))
        assertEquals(GlucoseZone.UrgentLow, GlucoseMath.zoneFor(54, ranges))
        assertEquals(100, GlucoseMath.timeInRange(many(70, 18) + many(180, 18)))
    }

    @Test
    fun pumpProfileRangesFallBackOnBadValues() {
        assertEquals(GlucoseRange(urgentLow = 55, low = 80, high = 200, urgentHigh = 250), GlucoseRange.forPump(80, 200))
        assertEquals(GlucoseRange(urgentLow = 55, low = 70, high = 180, urgentHigh = 250), GlucoseRange.forPump(0, 180))
        assertEquals(GlucoseRange(urgentLow = 55, low = 70, high = 180, urgentHigh = 250), GlucoseRange.forPump(150, 120))
        assertEquals(GlucoseRange(urgentLow = 55, low = 70, high = 300, urgentHigh = 300), GlucoseRange.forPump(null, 300))
    }

    @Test
    fun zoneLabelsSayOutOfRangeInWords() {
        assertEquals("URGENT LOW", GlucoseMath.zoneLabel(GlucoseZone.UrgentLow))
        assertEquals("", GlucoseMath.zoneLabel(GlucoseZone.InRange))
        assertEquals("HIGH", GlucoseMath.zoneLabel(GlucoseZone.High))
    }

    // --- merging -------------------------------------------------------------

    private fun cgm(sec: Int, value: Int = 120) = com.pumpdash.core.model.GlucoseReading(value, T0 + sec.seconds)
    private fun pump(sec: Int, value: Int = 120) = cgm(sec, value).copy(source = GlucoseSource.Pump)

    @Test
    fun mergeKeepsTwoDistinctReadingsNearAFiveMinuteBoundary() {
        assertEquals(listOf(110, 120), GlucoseMath.mergeReadings(emptyList(), listOf(cgm(151, 110), cgm(449, 120))).map { it.value })
    }

    @Test
    fun mergeDropsAPumpCopyOfACgmSampleWhicheverSideItLands() {
        assertEquals(listOf(cgm(149)), GlucoseMath.mergeReadings(listOf(cgm(149)), listOf(pump(151))))
        assertEquals(listOf(cgm(149)), GlucoseMath.mergeReadings(listOf(pump(151)), listOf(cgm(149))))
    }

    @Test
    fun mergeKeepsPumpReadingsWithNoCgmReadingNearby() {
        val out = GlucoseMath.mergeReadings(listOf(cgm(0)), listOf(pump(300), pump(600)))
        assertEquals(listOf(GlucoseSource.Cgm, GlucoseSource.Pump, GlucoseSource.Pump), out.map { it.source })
    }

    @Test
    fun mergeLetsAnIncomingReadingReplaceTheSameInstantFromTheSameSource() {
        assertEquals(listOf(cgm(0, 104)), GlucoseMath.mergeReadings(listOf(cgm(0, 100)), listOf(cgm(0, 104))))
    }

    @Test
    fun mergeSortsOldestToNewest() {
        val out = GlucoseMath.mergeReadings(listOf(cgm(600), cgm(0)), listOf(cgm(300)))
        assertEquals(listOf(0, 300, 600), out.map { (it.timestamp - T0).inWholeSeconds.toInt() })
    }

    @Test
    fun trimHistoryDropsReadingsOlderThan25Hours() {
        val out = GlucoseMath.trimHistory(listOf(cgm(0), cgm(6 * 3600)), T0 + 30.hours)
        assertEquals(listOf(cgm(6 * 3600)), out)
    }

    // --- pump data age -------------------------------------------------------

    @Test
    fun pumpDataIsStaleWhenOldOrWhenTheLinkIsDown() {
        val p = PumpStatus(dataTime = T0, lastUploadTime = T0 + 10.minutes)
        assertEquals(T0, GlucoseMath.pumpDataTime(p))
        assertEquals(T0 + 10.minutes, GlucoseMath.pumpDataTime(PumpStatus(lastUploadTime = T0 + 10.minutes)))
        // Age counts from the pump's own time for its data, never from the later upload.
        assertEquals(false, GlucoseMath.isPumpDataStale(p, connected = true, now = T0 + 20.minutes))
        assertEquals(true, GlucoseMath.isPumpDataStale(p, connected = true, now = T0 + 21.minutes))
        assertEquals(true, GlucoseMath.isPumpDataStale(p, connected = false, now = T0))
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
    fun uploadLevelTracksMinutesSinceLastUpload() {
        assertEquals(StatusLevel.Ok, GlucoseMath.uploadLevel(T0, T0 + 6.minutes))
        assertEquals(StatusLevel.Warn, GlucoseMath.uploadLevel(T0, T0 + 15.minutes))
        assertEquals(StatusLevel.Danger, GlucoseMath.uploadLevel(T0, T0 + 2.hours))
    }

    @Test
    fun uploadLevelBoundariesAreExclusive() {
        assertEquals(StatusLevel.Ok, GlucoseMath.uploadLevel(T0, T0 + 10.minutes))
        assertEquals(StatusLevel.Warn, GlucoseMath.uploadLevel(T0, T0 + 10.minutes + 1.seconds))
        assertEquals(StatusLevel.Warn, GlucoseMath.uploadLevel(T0, T0 + 20.minutes))
        assertEquals(StatusLevel.Danger, GlucoseMath.uploadLevel(T0, T0 + 20.minutes + 1.seconds))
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
