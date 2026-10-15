package com.pumpdash.core

import com.pumpdash.core.model.BolusType
import com.pumpdash.core.model.ChartEventType
import com.pumpdash.core.model.ControlIqState
import com.pumpdash.core.model.GlucoseSource
import com.pumpdash.core.model.UserMode
import com.pumpdash.core.tandem.PumpEstimator
import com.pumpdash.core.tandem.PumpExtract
import com.pumpdash.core.tandem.PumpLogEvent
import com.pumpdash.core.tandem.PumpMeta
import com.pumpdash.core.tandem.RecentBolus
import com.pumpdash.core.tandem.TandemExtractor
import com.pumpdash.core.tandem.TandemInterpreter
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** pump-logs extraction and the between-upload estimate. Ported from test_extract.py and test_estimator.py. */
class PumpInterpreterTest {

    private val zone = TimeZone.of("America/New_York")

    /** 2026-10-03 12:00 pump-local (New York) = 16:00Z. */
    private val nowLocal = LocalDateTime(2026, 10, 3, 12, 0, 0)
    private val now: Instant = nowLocal.toInstant(zone)

    private fun local(d: Duration): LocalDateTime = (nowLocal.toInstant(TimeZone.UTC) + d).toLocalDateTime(TimeZone.UTC)

    private fun iso(t: LocalDateTime): String {
        fun p(n: Int, w: Int = 2) = n.toString().padStart(w, '0')
        return "${p(t.year, 4)}-${p(t.month.ordinal + 1)}-${p(t.day)}T${p(t.hour)}:${p(t.minute)}:${p(t.second)}"
    }

    /** One raw pump-logs event; [utc] adds estimatedDateTime. */
    private fun raw(code: Int, at: LocalDateTime, seq: Long, utc: String? = null, vararg props: Pair<String, Any>): JsonObject = buildJsonObject {
        put("eventCode", code)
        put("pumpDateTime", iso(at))
        utc?.let { put("estimatedDateTime", it) }
        put("sequenceNumber", seq)
        put("eventProperties", buildJsonObject {
            props.forEach { (k, v) ->
                when (v) {
                    is Int -> put(k, v)
                    is Long -> put(k, v)
                    is Double -> put(k, v)
                    is Boolean -> put(k, v)
                    else -> put(k, JsonPrimitive(v.toString()))
                }
            }
        })
    }

    private fun extract(vararg events: JsonObject, at: Instant = now): PumpExtract =
        TandemExtractor.extract(events.mapNotNull { PumpLogEvent.normalize(it) }, PumpMeta(lastUploadedAt = at), zone, at)

    private fun estimate(x: PumpExtract, at: Instant = now) = PumpEstimator.estimate(x, zone, at)

    private fun near(expected: Double, actual: Double?, tol: Double = 0.01) {
        assertNotNull(actual)
        assertTrue(abs(expected - actual) <= tol, "expected $expected, got $actual")
    }

    // --- normalize -----------------------------------------------------------

    @Test
    fun unknownCodesAreDropped() {
        assertNull(PumpLogEvent.normalize(raw(219, nowLocal, 1, null, "currentScannerState" to 1)))
    }

    @Test
    fun utcTimeWithoutAnOffsetIsDropped() {
        // Read as phone-local, a bare time would shift every pump time by hours.
        for ((value, kept) in listOf("2026-10-04T16:00:00Z" to true, "2026-10-04T16:00:00+00:00" to true, "2026-10-04T16:00:00" to false, "garbage" to false)) {
            val e = PumpLogEvent.normalize(raw(81, nowLocal, 1, value, "iob" to 1.0))!!
            assertEquals(kept, e.utc != null, value)
        }
    }

    // --- extraction ----------------------------------------------------------

    @Test
    fun insulinRemainingCountsFromTheNewestFill() {
        val t = LocalDateTime(2026, 10, 1, 8, 0, 0)
        fun at(d: Duration) = (t.toInstant(TimeZone.UTC) + d).toLocalDateTime(TimeZone.UTC)
        val s = extract(
            raw(33, at(-(3.days)), 1, null, "insulinVolume" to 150),
            raw(33, t, 2, null, "insulinVolume" to 200),
            raw(61, at(5.minutes), 3, null, "primeSize" to 0.3),
            raw(81, at(1.hours), 4, null, "dailyTotalBasal" to 1.0, "iob" to 0.5),
            raw(20, at(2.hours), 5, null, "bolusId" to 1, "insulinDelivered" to 3.0, "completionStatus" to 3),
            raw(81, at(3.hours), 6, null, "dailyTotalBasal" to 2.0, "iob" to 1.0),
        )
        assertEquals(200 - 0.3 - 3.0 - 2.0, s.insulinRemaining!!, 0.05)
        assertEquals(1.0, s.iob)
        assertEquals(at(3.hours), s.lastEventLocal)
    }

    @Test
    fun insulinRemainingIsACalculationThatFloorsAtZero() {
        // PumpDash never receives a reservoir reading: the number is the fill
        // minus logged delivery. When logged delivery reaches the fill, the
        // result is floored at 0.0, which is a calculation limit, not a reading.
        val t = LocalDateTime(2026, 10, 1, 8, 0, 0)
        fun at(d: Duration) = (t.toInstant(TimeZone.UTC) + d).toLocalDateTime(TimeZone.UTC)
        val over = extract(
            raw(33, t, 1, null, "insulinVolume" to 10),
            raw(81, at(1.hours), 2, null, "dailyTotalBasal" to 4.0, "iob" to 0.5),
            raw(20, at(2.hours), 3, null, "bolusId" to 1, "insulinDelivered" to 8.0, "completionStatus" to 3),
            raw(81, at(3.hours), 4, null, "dailyTotalBasal" to 5.0, "iob" to 2.0),
        )
        assertEquals(0.0, over.insulinRemaining)
    }

    @Test
    fun insulinRemainingIsMissingWithoutAFillNotZero() {
        val t = LocalDateTime(2026, 10, 1, 8, 0, 0)
        fun at(d: Duration) = (t.toInstant(TimeZone.UTC) + d).toLocalDateTime(TimeZone.UTC)
        val noFill = extract(
            raw(81, t, 1, null, "dailyTotalBasal" to 4.0, "iob" to 0.5),
            raw(20, at(1.hours), 2, null, "bolusId" to 1, "insulinDelivered" to 3.0, "completionStatus" to 3),
        )
        assertNull(noFill.insulinRemaining)
        assertNull(PumpEstimator.interpretation(noFill, zone, now).status.insulinRemaining)
    }

    @Test
    fun aMissingDeliveryFieldCountsAsNothingDeliveredNeverAsEmpty() {
        // The parse fallbacks under-count delivery, so they can only raise the result.
        val t = LocalDateTime(2026, 10, 1, 8, 0, 0)
        fun at(d: Duration) = (t.toInstant(TimeZone.UTC) + d).toLocalDateTime(TimeZone.UTC)
        val s = extract(
            raw(33, t, 1, null, "insulinVolume" to 200),
            raw(20, at(1.hours), 2, null, "bolusId" to 1, "completionStatus" to 3),
            raw(81, at(2.hours), 3, null, "iob" to 0.5),
        )
        assertEquals(200.0, s.insulinRemaining)
    }

    @Test
    fun insulinProjectionAlsoFloorsAtZeroAndIsMarkedEstimated() {
        val out = estimate(state(insulin = 2.0, basal = 1.0, lastEvent = local(-(3.hours))))
        assertEquals(0.0, out.insulinRemaining)
        assertTrue(out.insulinEstimated)
        // While suspended nothing is projected: the value is the calculation as of the report.
        val suspended = estimate(state(insulin = 2.0, basal = 0.0, lastEvent = local(-(3.hours))))
        assertEquals(2.0, suspended.insulinRemaining)
        assertFalse(suspended.insulinEstimated)
    }

    @Test
    fun iobIsAnEstimateOnlyOnceThePumpReportIsOverTenMinutesOld() {
        assertFalse(estimate(state(iob = 0.8, lastEvent = local(-(1.minutes)))).iobEstimated)
        assertFalse(estimate(state(iob = 0.8, lastEvent = local(-(10.minutes)))).iobEstimated)
        assertTrue(estimate(state(iob = 0.8, lastEvent = local(-(11.minutes)))).iobEstimated)
        val none = estimate(state(iob = null))
        assertNull(none.iob)
        assertFalse(none.iobEstimated)
    }

    @Test
    fun carbsBucketedByDayFromWizardMessages() {
        val today = LocalDateTime(2026, 10, 3, 9, 0, 0)
        fun at(d: Duration) = (today.toInstant(TimeZone.UTC) + d).toLocalDateTime(TimeZone.UTC)
        val s = extract(
            raw(64, at(-(1.days)), 1, null, "carbAmount" to 30, "bolusId" to 1),
            raw(64, today, 2, null, "carbAmount" to 45, "bolusId" to 2),
            raw(64, at(1.hours), 3, null, "carbAmount" to 10, "bolusId" to 3),
        )
        assertEquals(mapOf(LocalDate(2026, 10, 2) to 30, LocalDate(2026, 10, 3) to 55), s.carbsByDay)
        assertEquals(55, estimate(s).dailyCarbs)
    }

    @Test
    fun carbsEnteredEventsWinOverWizard() {
        val s = extract(raw(64, local(-(3.hours)), 1, null, "carbAmount" to 45, "bolusId" to 1), raw(48, local(-(3.hours)), 2, null, "carbs" to 40))
        assertEquals(40, estimate(s).dailyCarbs)
    }

    @Test
    fun missingSequenceNumberDoesNotCrash() {
        val e = buildJsonObject {
            put("eventCode", 81); put("pumpDateTime", iso(nowLocal))
            put("eventProperties", buildJsonObject { put("iob", 1.0) })
        }
        extract(e, raw(81, nowLocal, 5, null, "iob" to 2.0))
    }

    @Test
    fun sensorSessionStartClearedByLaterStop() {
        val started = extract(raw(394, local(-(2.days)), 1, null, "cgmTimestamp" to 1))
        assertEquals(local(-(2.days)).toInstant(zone), started.cgmSessionStart)
        val stopped = extract(raw(394, local(-(2.days)), 1), raw(447, local(-(1.days)), 2))
        assertNull(stopped.cgmSessionStart)
    }

    @Test
    fun batteryPrefersPumpDisplayedPercent() {
        val s = extract(raw(81, nowLocal, 1, null, "liPoMV" to 3700, "iob" to 0), raw(271, local(1.minutes), 2, null, "ibc" to 64))
        assertEquals(64, s.batteryPercent)
        assertEquals(20, PumpLogEvent.batteryPercentLookup(3700.0))
    }

    @Test
    fun chargeStoppedIsTheChargeTime() {
        val s = extract(raw(35, local(-(2.hours)), 1, "2026-10-03T14:00:00Z", "ibc" to 100))
        assertEquals(Instant.parse("2026-10-03T14:00:00Z"), s.lastChargeTime)
    }

    @Test
    fun bolusesAreClassifiedByTheirWizardRequest() {
        val s = extract(
            raw(64, local(-(60.minutes)), 1, null, "bolusId" to 1, "carbAmount" to 30),
            raw(20, local(-(59.minutes)), 2, null, "bolusId" to 1, "insulinDelivered" to 3.0, "completionStatus" to 3),
            raw(64, local(-(40.minutes)), 3, null, "bolusId" to 2, "carbAmount" to 0),
            raw(20, local(-(39.minutes)), 4, null, "bolusId" to 2, "insulinDelivered" to 1.0, "completionStatus" to 3),
            raw(20, local(-(20.minutes)), 5, null, "bolusId" to 3, "insulinDelivered" to 0.4, "completionStatus" to 3),
            raw(11, local(-(10.minutes)), 6),
            raw(61, local(-(5.minutes)), 7, null, "primeSize" to 0.3),
        )
        assertEquals(
            listOf(ChartEventType.Food, ChartEventType.Correction, ChartEventType.AutoCorrection, ChartEventType.Suspend, ChartEventType.SiteChange),
            s.chartEvents.map { it.type },
        )
        assertEquals(30, s.chartEvents[0].carbs)
        assertEquals(BolusType.Automatic, s.lastBolus?.type)
    }

    @Test
    fun comboBolusIsShownAsOne() {
        val s = extract(
            raw(64, local(-(30.minutes)), 1, null, "bolusId" to 4, "carbAmount" to 50),
            raw(20, local(-(30.minutes)), 2, null, "bolusId" to 4, "insulinDelivered" to 2.0, "completionStatus" to 3),
            raw(59, local(-(29.minutes)), 3, null, "bolusId" to 4, "bolexSize" to 1.5),
        )
        assertEquals(BolusType.Combo, s.lastBolus?.type)
        assertEquals(3.5, s.lastBolus?.units)
        assertEquals(50, s.lastBolus?.carbs)
        assertEquals(1.5, s.activeExtendedBolus?.units)
    }

    @Test
    fun controlIqModeBasalAndPumpCgm() {
        val s = extract(
            raw(229, local(-(50.minutes)), 1, null, "currentUserMode" to 1),
            raw(230, local(-(45.minutes)), 2, null, "closedLoopPreferred" to 1, "sufficientClosedLoopParams" to 1, "pumpSuspended" to 0),
            raw(279, local(-(40.minutes)), 3, null, "commandedRate" to 700),
            raw(399, local(-(10.minutes)), 4, null, "currentGlucoseDisplayValue" to 140, "glucoseValueStatus" to 0),
            raw(399, local(-(5.minutes)), 5, null, "currentGlucoseDisplayValue" to 145, "glucoseValueStatus" to 1),
        )
        assertEquals(UserMode.Sleep, s.userMode)
        assertEquals(ControlIqState.On, s.controlIq)
        assertEquals(0.7, s.currentBasalRate)
        assertEquals(listOf(140), s.cgmReadings.map { it.value })
        assertEquals(GlucoseSource.Pump, s.cgmReadings[0].source)
    }

    @Test
    fun suspendZeroesTheCommandedRateAndResumeRestoresIt() {
        val suspended = extract(raw(279, local(-(40.minutes)), 1, null, "commandedRate" to 700), raw(11, local(-(20.minutes)), 2))
        assertEquals(0.0, suspended.currentBasalRate)
        val resumed = extract(raw(279, local(-(40.minutes)), 1, null, "commandedRate" to 700), raw(11, local(-(20.minutes)), 2), raw(12, local(-(10.minutes)), 3))
        assertEquals(0.7, resumed.currentBasalRate)
        assertEquals(listOf(0.7, 0.0, 0.7), resumed.basalSeries.map { it.rate })
    }

    @Test
    fun snapshotCarriesTandemsUtcTime() {
        val s = extract(raw(81, LocalDateTime(2026, 10, 3, 11, 0, 31), 1, "2026-10-03T15:02:54Z", "iob" to 4.1, "dailyTotalBasal" to 8.0))
        assertEquals(LocalDateTime(2026, 10, 3, 11, 0, 31), s.lastEventLocal)
        assertEquals(Instant.parse("2026-10-03T15:02:54Z"), s.lastEventUtc)
    }

    @Test
    fun displayedTimesUseTandemsUtcAndMathKeepsThePumpClock() {
        // Pump clock an hour ahead of real time (a missed DST change).
        fun ev(code: Int, d: Duration, seq: Long, vararg props: Pair<String, Any>): JsonObject {
            val at = local(d)
            val utc = (at.toInstant(zone) - 1.hours).toString()
            return raw(code, at, seq, utc, *props)
        }
        val s = extract(
            ev(81, -(20.minutes), 1, "iob" to 1.0, "dailyTotalBasal" to 2.0),
            ev(399, -(15.minutes), 2, "currentGlucoseDisplayValue" to 140, "glucoseValueStatus" to 0),
            ev(279, -(15.minutes), 3, "commandedRate" to 700),
            ev(20, -(10.minutes), 4, "bolusId" to 1, "insulinDelivered" to 2.0, "completionStatus" to 3),
        )
        val shownBolus = local(-(10.minutes)).toInstant(zone) - 1.hours
        assertEquals(shownBolus, s.lastBolus?.timestamp)
        assertEquals(shownBolus, s.chartEvents[0].t)
        assertEquals(local(-(15.minutes)).toInstant(zone) - 1.hours, s.cgmReadings[0].timestamp)
        // The estimate's inputs stay on the pump clock.
        assertEquals(local(-(10.minutes)), s.recentBoluses[0].at)
        assertEquals(local(-(20.minutes)), s.lastEventLocal)
    }

    @Test
    fun bolusLoggedAfterSnapshotIsAdded() {
        val s = extract(
            raw(81, local(-(12.minutes)), 1, null, "iob" to 0.5, "dailyTotalBasal" to 1.0),
            raw(20, local(-(3.minutes)), 2, null, "bolusId" to 1, "insulinDelivered" to 4.0, "completionStatus" to 3),
        )
        assertEquals(listOf(true), s.recentBoluses.map { it.afterSnapshot })
        assertTrue(estimate(s).iob!! > 4.0)
    }

    @Test
    fun extendedBolusCompletedAfterSnapshotIsNotCountedTwice() {
        // 3 U extended over 2 h; the last 81 already holds nearly all of it.
        val s = extract(
            raw(81, local(-(135.minutes)), 1, null, "iob" to 0.3, "dailyTotalBasal" to 5.0, "lastBasalRate" to 0.0),
            raw(59, local(-(132.minutes)), 2, null, "bolusId" to 9, "bolexSize" to 3.0),
            raw(81, local(-(15.minutes)), 3, null, "iob" to 2.9, "dailyTotalBasal" to 5.5, "lastBasalRate" to 0.0),
            raw(21, local(-(12.minutes)), 4, null, "bolusId" to 9, "insulinDelivered" to 3.0),
        )
        assertTrue(estimate(s).iob!! in 2.5..2.9)
    }

    @Test
    fun snapshotOrderSurvivesAPumpClockSetBack() {
        // The clock went back an hour between the bolus and the 81 that holds it.
        val s = extract(
            raw(20, local(40.minutes), 1, null, "bolusId" to 1, "insulinDelivered" to 4.0, "completionStatus" to 3),
            raw(81, local(-(15.minutes)), 2, null, "iob" to 3.9, "dailyTotalBasal" to 1.0),
        )
        assertTrue(estimate(s).iobEstimated)
        assertTrue(estimate(s).iob!! <= 3.9)
    }

    // --- estimate ------------------------------------------------------------

    private fun state(
        iob: Double? = 0.8,
        lastEvent: LocalDateTime? = local(-(12.minutes)),
        lastUtc: Instant? = null,
        boluses: List<RecentBolus> = emptyList(),
        basal: Double? = 0.6,
        insulin: Double? = 100.0,
        carbs: Map<LocalDate, Int> = emptyMap(),
    ) = PumpExtract(
        iob = iob, lastEventLocal = lastEvent, lastEventUtc = lastUtc, recentBoluses = boluses,
        currentBasalRate = basal, insulinRemaining = insulin, carbsByDay = carbs,
    )

    @Test
    fun curveShape() {
        assertEquals(1.0, PumpEstimator.percentEffectRemaining(0.0))
        near(0.0, PumpEstimator.percentEffectRemaining(300.0), 1e-9)
        assertEquals(0.0, PumpEstimator.percentEffectRemaining(301.0))
        val values = (0..300 step 10).map { PumpEstimator.percentEffectRemaining(it.toDouble()) }
        assertEquals(values.sortedDescending(), values)
    }

    @Test
    fun recentReportIsShownAsThePumpReportedIt() {
        // Uploads every 5 minutes: up to 10 minutes old, the pump's own numbers, unprojected.
        val out = estimate(state(iob = 0.8, lastEvent = local(-(9.minutes)), insulin = 100.0, basal = 0.6,
            boluses = listOf(RecentBolus(4.0, local(-(3.minutes)), false, afterSnapshot = true))))
        assertEquals(0.8, out.iob)
        assertFalse(out.iobEstimated)
        assertEquals(100.0, out.insulinRemaining)
        assertFalse(out.insulinEstimated)
        assertEquals(9.0, out.dataAgeMinutes)
        // Past 10 minutes both are projected and marked.
        val old = estimate(state(iob = 0.8, lastEvent = local(-(11.minutes)), insulin = 100.0, basal = 0.6))
        assertTrue(old.iobEstimated)
        assertTrue(old.insulinEstimated)
        assertEquals(99.9, old.insulinRemaining)
    }

    @Test
    fun bolusAfterIobSnapshotIsCounted() {
        // Once updates stop, a bolus logged after the pump's last IOB snapshot
        // is added to the estimate rather than left out until the next upload.
        for (snapshot in listOf(0.8, 0.0)) {
            val out = estimate(state(iob = snapshot, boluses = listOf(RecentBolus(4.0, local(-(8.minutes)), false, afterSnapshot = true))))
            near(snapshot + 4.0 * PumpEstimator.percentEffectRemaining(8.0), out.iob)
            assertTrue(out.iobEstimated)
        }
    }

    @Test
    fun bolusBeforeSnapshotNeverExceedsPumpNumber() {
        val out = estimate(state(iob = 1.0, boluses = listOf(RecentBolus(5.0, local(-(60.minutes)), false))))
        assertTrue(out.iob!! <= 1.0)
    }

    @Test
    fun basalPartHeldFlatWhileRunningAndDecaysWhileSuspended() {
        near(1.5, estimate(state(iob = 1.5)).iob)
        assertTrue(estimate(state(iob = 1.5, basal = 0.0, lastEvent = local(-(90.minutes)))).iob!! < 1.5)
    }

    @Test
    fun insulinRemainingUsesBasalSinceSnapshot() {
        val out = estimate(state(lastEvent = local(-(60.minutes)), basal = 0.6))
        assertEquals(99.4, out.insulinRemaining)
        assertTrue(out.insulinEstimated)
        assertEquals(60.0, out.dataAgeMinutes)
    }

    @Test
    fun pumpClockAheadNeverAddsInsulin() {
        val out = estimate(state(lastEvent = local(30.minutes)))
        assertEquals(100.0, out.insulinRemaining)
        assertEquals(0.0, out.dataAgeMinutes)
    }

    @Test
    fun carbsTodayResetAtMidnight() {
        assertEquals(0, estimate(state(carbs = mapOf(LocalDate(2026, 10, 2) to 120))).dailyCarbs)
        assertEquals(45, estimate(state(carbs = mapOf(LocalDate(2026, 10, 3) to 45))).dailyCarbs)
    }

    @Test
    fun missingSnapshotLeavesValuesUnchanged() {
        val out = estimate(state(iob = 1.0, lastEvent = null))
        assertEquals(1.0, out.iob)
        assertFalse(out.iobEstimated)
        assertNull(out.dataAgeMinutes)
    }

    @Test
    fun utcSnapshotTimeMeasuresElapsedOnThePumpClock() {
        // Pump clock an hour ahead of the phone (a missed DST change); the
        // snapshot was really 30 minutes ago, which the UTC time shows.
        val out = estimate(
            state(
                lastEvent = local(30.minutes),
                lastUtc = now - 30.minutes,
                boluses = listOf(RecentBolus(3.0, local(40.minutes), false, afterSnapshot = true)),
            ),
        )
        assertEquals(30.0, out.dataAgeMinutes)
        assertEquals(99.7, out.insulinRemaining)
        // The bolus is 20 minutes old on the pump's clock, not "in the future".
        near(0.8 + 3.0 * PumpEstimator.percentEffectRemaining(20.0), out.iob)
    }

    @Test
    fun carbsDayFollowsThePumpClock() {
        // A pump clock set days off: "today" is the pump's day, whatever the phone's zone.
        val out = estimate(
            state(
                lastEvent = LocalDateTime(2026, 10, 1, 12, 0, 0),
                lastUtc = Instant.parse("2026-10-04T03:40:00Z"),
                carbs = mapOf(LocalDate(2026, 10, 1) to 60),
            ),
            at = Instant.parse("2026-10-04T03:50:00Z"),
        )
        assertEquals(60, out.dailyCarbs)
    }

    @Test
    fun interpretationCarriesDataTimeAndEstimateFlags() {
        val events = listOf(
            raw(81, local(-(30.minutes)), 1, (local(-(30.minutes)).toInstant(zone)).toString(), "iob" to 1.2, "dailyTotalBasal" to 3.0, "lastBasalRate" to 0.8),
            raw(33, local(-(2.days)), 0, null, "insulinVolume" to 150),
        ).mapNotNull { PumpLogEvent.normalize(it) }
        val i = TandemInterpreter().interpret(events, PumpMeta(lastUploadedAt = now - 20.minutes, highThreshold = 200), zone, now)
        assertEquals(local(-(30.minutes)).toInstant(zone), i.status.dataTime)
        assertTrue(i.status.iobEstimated)
        assertTrue(i.status.insulinEstimated)
        assertEquals(200, i.status.highThreshold)
        assertEquals(now - 20.minutes, i.status.lastUploadTime)
        assertEquals(0, i.dailyCarbs)
    }

    @Test
    fun nonFinitePumpValuesAreDroppedNotCrashed() {
        // A pump event carrying "NaN"/"Infinity" must never reach roundToInt(),
        // which throws on them; it is treated as if the value were absent.
        val x = extract(
            raw(81, local(-(5.minutes)), 1, null, "iob" to "NaN", "dailyTotalBasal" to 5.0, "lastBasalRate" to 0.8),
            raw(20, local(-(3.minutes)), 2, null, "insulinDelivered" to "Infinity", "bolusId" to 1),
        )
        assertNull(x.iob)
        val est = estimate(x)
        assertNull(est.iob)
    }
}
