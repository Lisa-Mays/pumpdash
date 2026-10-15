package com.pumpdash.core

import com.pumpdash.core.dashboard.DashboardEngine
import com.pumpdash.core.dashboard.DisplayModel
import com.pumpdash.core.dashboard.DisplayModelBuilder
import com.pumpdash.core.dashboard.Freshness
import com.pumpdash.core.dashboard.UploadMode
import com.pumpdash.core.math.ComputedTrend
import com.pumpdash.core.math.Summary
import com.pumpdash.core.math.TrendLevel
import com.pumpdash.core.model.ConnectionStatus
import com.pumpdash.core.model.DashboardSnapshot
import com.pumpdash.core.model.GlucoseReading
import com.pumpdash.core.model.GlucoseSource
import com.pumpdash.core.model.PumpStatus
import com.pumpdash.core.provider.CgmState
import com.pumpdash.core.tandem.PumpInterpretation
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Freshness, estimates and missing values as the display model states them:
 * each source on its own cadence, estimates marked, missing never zero.
 */
class FreshnessTest {

    private val zone = TimeZone.of("UTC")

    /** A display at [now] with one reading [readingAge] old (or none) and the given pump state. */
    private fun display(
        now: Instant = T0,
        readingAge: Duration? = 3.minutes,
        status: ConnectionStatus = ConnectionStatus.Connected,
        pump: PumpStatus = PumpStatus(),
        iob: Double? = null,
        dailyCarbs: Int? = null,
        pumpCheckedAt: Instant? = null,
        history: List<GlucoseReading>? = null,
        lastBolus: com.pumpdash.core.model.BolusEvent? = null,
        pumpCadence: Duration? = null,
        pumpConfigured: Boolean = true,
        uploadMode: UploadMode = UploadMode.FiveMinute,
    ): DisplayModel {
        val current = readingAge?.let { GlucoseReading(120, now - it) }
        val snap = DashboardSnapshot(
            current = history?.lastOrNull() ?: current,
            history = history ?: listOfNotNull(current),
            pump = pump, iob = iob, dailyCarbs = dailyCarbs, status = status, updatedAt = now, lastBolus = lastBolus,
        )
        return DisplayModelBuilder.build(snap, null, now, zone, 3, pumpConfigured = pumpConfigured,
            pumpCheckedAt = pumpCheckedAt,
            pumpCadence = pumpCadence, pumpUploadMode = uploadMode)
    }

    // --- CGM reading ----------------------------------------------------------------

    @Test
    fun cgmReadingIsFreshWithinTwoMissedReadingsWhileConnected() {
        for (age in listOf(0.minutes, 3.minutes, 12.minutes)) {
            val d = display(readingAge = age)
            assertEquals(Freshness.FRESH, d.cgmFreshness, "age $age")
            assertFalse(d.readingIsStale, "age $age")
        }
    }

    @Test
    fun cgmReadingIsDelayedPastTheStaleRuleOrWithTheLinkDown() {
        assertEquals(Freshness.DELAYED, display(readingAge = 13.minutes).cgmFreshness)
        assertEquals(Freshness.DELAYED, display(readingAge = 60.minutes).cgmFreshness)
        // A reading only 3 minutes old is still not live once the link is down.
        assertEquals(Freshness.DELAYED, display(readingAge = 3.minutes, status = ConnectionStatus.Error).cgmFreshness)
        // Delayed is exactly the existing "not live" dimming, up to the unavailable cutoff.
        for (age in listOf(13.minutes, 30.minutes, 60.minutes)) {
            assertTrue(display(readingAge = age).readingIsStale, "age $age")
        }
    }

    @Test
    fun cgmReadingIsUnavailableWithNoneOrPastAnHour() {
        val none = display(readingAge = null)
        assertEquals(Freshness.UNAVAILABLE, none.cgmFreshness)
        assertEquals("---", none.glucoseText)

        val old = display(readingAge = 61.minutes)
        assertEquals(Freshness.UNAVAILABLE, old.cgmFreshness)
        // The value and its age stay in the model so the screen can say what the last reading was.
        assertEquals("120", old.glucoseText)
        assertEquals("1h 1m ago · stale", old.readingAgeText)
    }

    @Test
    fun pumpRelayedReadingKeepsItsSourceAndAge() {
        val r = GlucoseReading(130, T0 - 40.minutes, source = GlucoseSource.Pump)
        val snap = DashboardSnapshot(r, listOf(r), source = GlucoseSource.Pump, status = ConnectionStatus.Connected, updatedAt = T0)
        val d = DisplayModelBuilder.build(snap, null, T0, zone, 3, true)
        assertEquals("Pump", d.glucoseSource)
        assertEquals(Freshness.DELAYED, d.cgmFreshness)
        assertTrue(d.readingIsStale)
    }

    // --- pump data -------------------------------------------------------------------------

    @Test
    fun pumpDataIsFreshForAFiveMinuteUploadAndDelayedAfter() {
        val fresh = display(pump = PumpStatus(dataTime = T0 - 6.minutes, lastUploadTime = T0 - 4.minutes))
        assertEquals(Freshness.FRESH, fresh.pumpFreshness)
        assertEquals("6m ago", fresh.pumpDataText)
        assertEquals("11:54 AM", fresh.pumpDataClockText)
        assertEquals("11:56 AM", fresh.lastUploadClockText)
        assertFalse(fresh.pumpDataTimeIsUpload)

        val late = display(pump = PumpStatus(dataTime = T0 - 21.minutes, lastUploadTime = T0 - 19.minutes))
        assertEquals(Freshness.DELAYED, late.pumpFreshness)
        assertTrue(late.pumpIsStale)
    }

    @Test
    fun pumpDataExpectsFiveMinuteUploadsWhateverWasLearned() {
        // The pump uploads every 5 minutes (Sugarmate), so 26 minutes is late,
        // while the mode says 5-minute uploads.
        val pump = PumpStatus(dataTime = T0 - 26.minutes, lastUploadTime = T0 - 24.minutes)
        val unknown = display(pump = pump)
        assertEquals(Freshness.DELAYED, unknown.pumpFreshness)
        assertEquals("about every 5 minutes", unknown.pumpUploadCadenceText)
        assertEquals("FiveMinute", unknown.pumpUploadMode)
        assertFalse(unknown.pumpUploadsHourly)

        val fast = display(pump = pump, pumpCadence = 5.minutes)
        assertEquals(Freshness.DELAYED, fast.pumpFreshness)
        assertTrue(fast.pumpIsStale)
        assertEquals("Danger", fast.pumpDataLevel)
        assertEquals(5, fast.pumpUploadCadenceMinutes)
        assertEquals("about every 5 minutes", fast.pumpUploadCadenceText)

        val current = display(pump = PumpStatus(dataTime = T0 - 8.minutes, lastUploadTime = T0 - 6.minutes), pumpCadence = 5.minutes)
        assertEquals(Freshness.FRESH, current.pumpFreshness)
        assertFalse(current.pumpIsStale)

        val stopped = display(pump = PumpStatus(dataTime = T0 - 15.minutes, lastUploadTime = T0 - 13.minutes), pumpCadence = 5.minutes)
        assertEquals("Warn", stopped.pumpDataLevel)
        assertEquals("Warn", stopped.lastUploadLevel)
    }

    @Test
    fun tandemCheckLineIsDelayedPastTwoMissedChecks() {
        // Tandem is checked at least every 5 minutes: past 10 without an answer, checks have stopped.
        assertEquals(Freshness.FRESH, display(pumpCheckedAt = T0 - 10.minutes).checkFreshness)
        assertEquals(Freshness.DELAYED, display(pumpCheckedAt = T0 - 11.minutes).checkFreshness)
        // Hourly, Tandem is checked just after each expected upload: an hour and a quarter is normal.
        assertEquals(Freshness.FRESH, display(pumpCheckedAt = T0 - 75.minutes, pumpCadence = 60.minutes).checkFreshness)
        assertEquals(Freshness.DELAYED, display(pumpCheckedAt = T0 - 76.minutes, pumpCadence = 60.minutes).checkFreshness)
    }

    // --- upload rhythm -----------------------------------------------------------------------

    @Test
    fun hourlyUploadsGetTheHourlyLimitsAndAreFlagged() {
        // Without Sugarmate the pump uploads hourly: 26 minutes old is normal, not delayed.
        val pump = PumpStatus(dataTime = T0 - 26.minutes, lastUploadTime = T0 - 24.minutes)
        val hourly = display(pump = pump, pumpCadence = 60.minutes, uploadMode = UploadMode.Hourly)
        assertEquals(Freshness.FRESH, hourly.pumpFreshness)
        assertFalse(hourly.pumpIsStale)
        assertEquals("Ok", hourly.pumpDataLevel)
        assertFalse(hourly.tandemUpdatesMissed)
        assertEquals(60, hourly.pumpUploadCadenceMinutes)
        assertEquals("about once an hour", hourly.pumpUploadCadenceText)
        assertEquals("Hourly", hourly.pumpUploadMode)
        assertTrue(hourly.pumpUploadsHourly)
        // Three hourly uploads missed in a row: disconnected.
        val gone = display(pump = PumpStatus(dataTime = T0 - 185.minutes, lastUploadTime = T0 - 183.minutes),
            pumpCadence = 60.minutes, uploadMode = UploadMode.Hourly)
        assertTrue(gone.tandemUpdatesMissed)
    }

    @Test
    fun learningIsLenientAndNeverAsksForSugarmate() {
        val pump = PumpStatus(dataTime = T0 - 40.minutes, lastUploadTime = T0 - 38.minutes)
        val learning = display(pump = pump, pumpCadence = UploadMode.displayInterval(UploadMode.Learning, null),
            uploadMode = UploadMode.Learning)
        assertEquals(Freshness.FRESH, learning.pumpFreshness)
        assertFalse(learning.tandemUpdatesMissed)
        assertFalse(learning.pumpUploadsHourly)
        assertEquals(0, learning.pumpUploadCadenceMinutes)
        assertEquals("on a schedule PumpDash is still learning", learning.pumpUploadCadenceText)
    }

    // --- Disconnected - Stale Data ------------------------------------------------------------

    @Test
    fun disconnectedAfterMoreThanTwoMissedTandemUploads() {
        fun d(uploadAge: Duration, cadence: Duration? = null) = display(
            pump = PumpStatus(dataTime = T0 - uploadAge - 2.minutes, lastUploadTime = T0 - uploadAge),
            pumpCheckedAt = T0 - 1.minutes, pumpCadence = cadence,
        )
        // Two uploads missed (up to 15 minutes plus 2 late): still checking normally.
        assertFalse(d(4.minutes).tandemUpdatesMissed)
        assertFalse(d(17.minutes).tandemUpdatesMissed)
        // A third missed in a row.
        assertTrue(d(18.minutes).tandemUpdatesMissed)
        assertTrue(d(3.hours).tandemUpdatesMissed)
        // Hourly uploads: three missed is about three hours.
        assertFalse(d(18.minutes, cadence = 60.minutes).tandemUpdatesMissed)
        assertTrue(d(183.minutes, cadence = 60.minutes).tandemUpdatesMissed)
        // No upload time: the report time stands in.
        assertTrue(display(pump = PumpStatus(dataTime = T0 - 20.minutes)).tandemUpdatesMissed)
        // No pump data at all, or no pump set up: nothing to say yet.
        assertFalse(display().tandemUpdatesMissed)
        assertFalse(display(pump = PumpStatus(lastUploadTime = T0 - 1.hours), pumpConfigured = false).tandemUpdatesMissed)
    }

    @Test
    fun failingTandemChecksCountAsMissedUpdates() {
        // Tandem stopped answering after its last upload: the upload time stops
        // moving, so failing checks count as missed uploads too.
        val pump = PumpStatus(dataTime = T0 - 22.minutes, lastUploadTime = T0 - 20.minutes)
        val d = display(pump = pump, pumpCheckedAt = T0 - 19.minutes)
        assertTrue(d.tandemUpdatesMissed)
        assertEquals(Freshness.DELAYED, d.checkFreshness)
        assertEquals("19m ago", d.checkedText)
    }

    @Test
    fun estimateNoteNoLongerSaysHourly() {
        val d = display(pump = PumpStatus(dataTime = T0 - 3.minutes, lastUploadTime = T0 - 1.minutes, iobEstimated = true))
        assertTrue(d.pumpNoteText.startsWith("IOB estimated since the last pump upload"), d.pumpNoteText)
    }

    @Test
    fun pumpDataFromAnotherDayCarriesItsDate() {
        val d = display(pump = PumpStatus(dataTime = T0 - 20.hours, lastUploadTime = T0 - 20.hours))
        assertEquals("8/16 4:00 PM", d.pumpDataClockText)
        assertEquals("8/16 4:00 PM", d.lastUploadClockText)
    }

    @Test
    fun pumpFreshnessIgnoresTheCgmLink() {
        // The live link down, Tandem's data fine: the pump values are current. The
        // older flag dims them with the link; the per-source state does not.
        val d = display(status = ConnectionStatus.Error, pump = PumpStatus(dataTime = T0 - 6.minutes, lastUploadTime = T0 - 4.minutes))
        assertEquals(Freshness.FRESH, d.pumpFreshness)
        assertTrue(d.pumpIsStale)
    }

    @Test
    fun noPumpDataIsUnavailableAndAnUploadWithoutAReportTimeIsNeverFresh() {
        val none = display()
        assertEquals(Freshness.UNAVAILABLE, none.pumpFreshness)
        assertEquals("---", none.pumpDataText)
        assertEquals("", none.pumpDataClockText)

        val uploadOnly = display(pump = PumpStatus(lastUploadTime = T0 - 5.minutes, batteryPercent = 80))
        assertTrue(uploadOnly.pumpDataTimeIsUpload)
        assertEquals(Freshness.DELAYED, uploadOnly.pumpFreshness)
        // The age shown is the upload's, which is why the screen must say the report time is unknown.
        assertEquals("5m ago", uploadOnly.pumpDataText)
    }

    // --- app checks ----------------------------------------------------------------------

    @Test
    fun checkTimesComeFromAnsweredChecksNotTheSnapshot() {
        val never = display()
        assertEquals(Freshness.UNAVAILABLE, never.checkFreshness)
        assertEquals("", never.checkedText)
        // The snapshot was rebuilt just now regardless.
        assertEquals("Updated just now", never.updatedText)

        // The line is Tandem's last successful check.
        val d = display(pumpCheckedAt = T0 - 9.minutes)
        assertEquals(Freshness.FRESH, d.checkFreshness)
        assertEquals("9m ago", d.checkedText)
        assertEquals("11:51 AM", d.checkedClockText)
        assertEquals("9m ago", d.pumpCheckedText)

        // Tandem failing: the line must not look current.
        val tandemFailing = display(pumpCheckedAt = T0 - 40.minutes)
        assertEquals(Freshness.DELAYED, tandemFailing.checkFreshness)
        assertEquals("40m ago", tandemFailing.checkedText)
    }

    @Test
    fun lastBolusCarriesItsDay() {
        fun day(age: Duration) = display(lastBolus = com.pumpdash.core.model.BolusEvent(
            com.pumpdash.core.model.BolusType.Standard, 2.0, null, T0 - age)).lastBolusDayText
        assertEquals("Today", day(2.hours))
        assertEquals("Yesterday", day(20.hours))
        assertEquals("8/14", day(72.hours))
        assertEquals("", display().lastBolusDayText)
    }

    // --- estimated values ----------------------------------------------------------------------

    @Test
    fun estimatedIobIsMarkedAndWithheldPastTheInsulinActionWindow() {
        fun at(age: Duration, estimated: Boolean = true) =
            display(pump = PumpStatus(dataTime = T0 - age, iobEstimated = estimated), iob = 1.2)

        val recent = at(40.minutes)
        assertTrue(recent.iobIsEstimated)
        assertFalse(recent.iobWithheld)
        assertEquals("1.2 u", recent.iobText)

        assertFalse(at(6.hours).iobWithheld, "exactly at the limit")
        val old = at(6.hours + 1.minutes)
        assertTrue(old.iobWithheld)
        // The value itself is untouched; the flag tells the screen not to show it.
        assertEquals("1.2 u", old.iobText)

        // Only an estimate is withheld; a value read straight off the pump is shown with its age.
        assertFalse(at(8.hours, estimated = false).iobWithheld)
        // No IOB at all: nothing to withhold.
        assertFalse(display(pump = PumpStatus(dataTime = T0 - 8.hours, iobEstimated = true)).iobWithheld)
    }

    @Test
    fun estimatedInsulinRemainingIsMarked() {
        val d = display(pump = PumpStatus(dataTime = T0 - 30.minutes, insulinRemaining = 96.4, insulinEstimated = true))
        assertTrue(d.insulinIsEstimated)
        assertEquals("96 u", d.insulinText)
    }

    @Test
    fun summaryNamesIobOnlyFromCurrentPumpDataAndMarksItEstimated() {
        val fall = (0..6).map { GlucoseReading(240 - it * 10, T0 - 30.minutes + (it * 5).minutes) }
        val engine = DashboardEngine()
        fun summaryWith(dataAge: Duration): String {
            val pump = PumpStatus(dataTime = T0 - dataAge, iobEstimated = true)
            val snap = engine.build(CgmState(fall.last(), fall, ConnectionStatus.Connected),
                PumpInterpretation(pump, iob = 1.5), T0, cgmConfigured = true, pumpConfigured = true)
            return DisplayModelBuilder.build(snap, engine.lastTrend, T0, zone, 3, true).summaryText
        }
        val fresh = summaryWith(15.minutes)
        assertTrue(fresh.endsWith("• 1.5 u IOB (est.)"), fresh)
        val delayed = summaryWith(2.hours)
        assertFalse(delayed.contains("IOB"), delayed)
        assertTrue(delayed.startsWith("Falling"), delayed)
    }

    @Test
    fun summaryKeepsItsOldWordingWhenNotToldTheIobIsEstimated() {
        val fall = (0..6).map { GlucoseReading(240 - it * 10, T0 - 30.minutes + (it * 5).minutes) }
        val falling = ComputedTrend(TrendLevel.Falling, -2.0)
        val plain = Summary.describe(fall, fall.last(), 1.5, falling, T0)!!
        val marked = Summary.describe(fall, fall.last(), 1.5, falling, T0, iobEstimated = true)!!
        assertTrue(plain.endsWith("• 1.5 u IOB"), plain)
        assertEquals("$plain (est.)", marked)
    }

    // --- zero and missing ------------------------------------------------------------------------

    @Test
    fun insulinRemainingZeroIsTheCalculationFloorNotAMissingValue() {
        val floor = display(pump = PumpStatus(dataTime = T0 - 20.minutes, insulinRemaining = 0.0))
        assertEquals("0 u", floor.insulinText)
        assertTrue(floor.insulinAtFloor)
        assertFalse(floor.insulinRoundsToZero)

        val rounded = display(pump = PumpStatus(dataTime = T0 - 20.minutes, insulinRemaining = 0.3))
        assertEquals("0 u", rounded.insulinText)
        assertFalse(rounded.insulinAtFloor)
        assertTrue(rounded.insulinRoundsToZero)

        val half = display(pump = PumpStatus(dataTime = T0 - 20.minutes, insulinRemaining = 0.5))
        assertEquals("1 u", half.insulinText)
        assertFalse(half.insulinRoundsToZero)

        val missing = display(pump = PumpStatus(dataTime = T0 - 20.minutes))
        assertEquals("---", missing.insulinText)
        assertFalse(missing.insulinAtFloor)
        assertFalse(missing.insulinRoundsToZero)

        val real = display(pump = PumpStatus(dataTime = T0 - 20.minutes, insulinRemaining = 143.0))
        assertEquals("143 u", real.insulinText)
        assertFalse(real.insulinAtFloor)
    }

    @Test
    fun missingPumpValuesAreDashesNeverZero() {
        val d = display(pump = PumpStatus(dataTime = T0 - 20.minutes))
        assertEquals("---", d.batteryText)
        assertEquals("---", d.iobText)
        assertEquals("---", d.basalText)
        assertEquals("---", d.carbsText)
        assertEquals("---", d.lastBolusText)
        assertFalse(d.carbsCoverToday)
        // A real zero stays a value.
        assertEquals("0 u/h", display(pump = PumpStatus(dataTime = T0 - 20.minutes, currentBasalRate = 0.0)).basalText)
    }

    @Test
    fun carbsTodayAreUnknownUntilThePumpReportsToday() {
        val today = display(pump = PumpStatus(dataTime = T0 - 2.hours), dailyCarbs = 45)
        assertEquals("45 g", today.carbsText)
        assertTrue(today.carbsCoverToday)

        // 00:10 with the newest report from 23:40: the "0 g" is no data, not no carbs.
        val justAfterMidnight = Instant.parse("2026-08-18T00:10:00Z")
        val yesterday = display(now = justAfterMidnight, pump = PumpStatus(dataTime = justAfterMidnight - 30.minutes), dailyCarbs = 0)
        assertEquals("0 g", yesterday.carbsText)
        assertFalse(yesterday.carbsCoverToday)

        val zeroToday = display(pump = PumpStatus(dataTime = T0 - 20.minutes), dailyCarbs = 0)
        assertEquals("0 g", zeroToday.carbsText)
        assertTrue(zeroToday.carbsCoverToday, "a report today with no carbs logged is a real zero")
    }

    @Test
    fun statsCoverageCountsFiveMinuteReadings() {
        val fourHours = (0 until 48).map { GlucoseReading(120, T0 - 4.hours + (it * 5).minutes) }
        assertEquals(4, display(history = fourHours).statsCoverageHours)
        val day = (0 until 288).map { GlucoseReading(120, T0 - 24.hours + 1.minutes + (it * 5).minutes) }
        assertEquals(24, display(history = day).statsCoverageHours)
        assertEquals(0, display(readingAge = null).statsCoverageHours)
    }

    @Test
    fun pumpDataAgeMinutesMatchesItsTextAtTheSameMoment() {
        for (age in listOf(0.minutes, 29.minutes, 30.minutes, 44.minutes, 45.minutes, 3.hours)) {
            val d = display(pump = PumpStatus(dataTime = T0 - age))
            assertEquals(age.inWholeMinutes.toInt(), d.pumpDataAgeMinutes, "age $age")
        }
        assertEquals("29m ago", display(pump = PumpStatus(dataTime = T0 - 29.minutes)).pumpDataText)
        // Upload time stands in when the log has no status record, as the text does.
        val upload = display(pump = PumpStatus(lastUploadTime = T0 - 50.minutes))
        assertEquals("50m ago", upload.pumpDataText)
        assertEquals(50, upload.pumpDataAgeMinutes)
        // No pump data: no age, never zero.
        assertEquals(-1, display(pump = PumpStatus()).pumpDataAgeMinutes)
        assertEquals("---", display(pump = PumpStatus()).pumpDataText)
    }

    @Test
    fun lastBolusAgeIsTheTimeSinceTheBolus() {
        val bolus = com.pumpdash.core.model.BolusEvent(com.pumpdash.core.model.BolusType.Standard, 3.89, null, T0 - 70.minutes)
        assertEquals("1h ago", display(pump = PumpStatus(dataTime = T0 - 10.minutes), lastBolus = bolus).lastBolusAgeText)
        assertEquals("", display(pump = PumpStatus(dataTime = T0 - 10.minutes)).lastBolusAgeText)
    }
}
