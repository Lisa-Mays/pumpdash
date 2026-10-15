package com.pumpdash.core.tandem

import com.pumpdash.core.model.ActiveExtendedBolus
import com.pumpdash.core.model.BasalPoint
import com.pumpdash.core.model.BolusEvent
import com.pumpdash.core.model.BolusType
import com.pumpdash.core.model.ChartEventMarker
import com.pumpdash.core.model.ChartEventType
import com.pumpdash.core.model.ControlIqState
import com.pumpdash.core.model.GlucoseReading
import com.pumpdash.core.model.GlucoseSource
import com.pumpdash.core.model.PumpStatus
import com.pumpdash.core.model.TrendDirection
import com.pumpdash.core.model.UserMode
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** Everything the interpreter can say about the pump from its event log. */
data class PumpInterpretation(
    val status: PumpStatus,
    val lastBolus: BolusEvent? = null,
    /** Insulin on board exactly as the pump last reported it (event 81). Never projected. */
    val iob: Double? = null,
    /** Carbs logged today, by the pump's own clock. */
    val dailyCarbs: Int? = null,
    /** CGM readings as the pump recorded them, oldest first. Backup when the CGM feed is down. */
    val pumpCgm: List<GlucoseReading> = emptyList(),
)

/** What the bff pumper profile says about the chosen pump. */
data class PumpMeta(
    val lastUploadedAt: Instant? = null,
    /** Newest event time Tandem holds, verbatim (pump-local). Moves only when an upload brought events. */
    val maxDateWithEvents: String? = null,
    val highThreshold: Int? = null,
    val lowThreshold: Int? = null,
    val siteChangeDays: Int? = null,
)

/**
 * Turns pump-logs events into display state. The provider owns fetching and
 * caching; this owns meaning.
 */
fun interface PumpEventInterpreter {
    fun interpret(events: List<PumpLogEvent>, meta: PumpMeta?, zone: TimeZone, now: Instant): PumpInterpretation
}

/** An extended bolus still running. [at] is the pump clock, for the insulin-remaining estimate; [shown] is for display. */
data class RunningExtendedBolus(
    val bolusId: Long?,
    val units: Double,
    val at: LocalDateTime,
    val shown: Instant,
)

/**
 * The pump state as last reported, before any projection to now. Ported from
 * the dict tandem_client.extract_pump_state builds. Always estimate from this,
 * never from an estimate: estimating an estimate would decay it twice.
 */
data class PumpExtract(
    val batteryPercent: Int? = null,
    val insulinRemaining: Double? = null,
    val lastChargeTime: Instant? = null,
    val lastSiteChange: Instant? = null,
    val lastBolus: BolusEvent? = null,
    val iob: Double? = null,
    /** Pump-local date -> grams. The estimate re-picks today's, so the total resets at midnight. */
    val carbsByDay: Map<LocalDate, Int> = emptyMap(),
    val lastBasalRate: Double? = null,
    /** Newest daily-basal event (81) on the pump clock: when the pump last reported its own IOB. */
    val lastEventLocal: LocalDateTime? = null,
    /** The same moment in UTC, which maps the pump clock onto real time. */
    val lastEventUtc: Instant? = null,
    /** Tandem's UTC time of the newest event of any type: how current the feed is (81 only lands every 10 min). */
    val latestEventUtc: Instant? = null,
    val activeExtendedBolus: RunningExtendedBolus? = null,
    val cgmReadings: List<GlucoseReading> = emptyList(),
    val userMode: UserMode? = null,
    val controlIq: ControlIqState? = null,
    val cgmSessionStart: Instant? = null,
    val chartEvents: List<ChartEventMarker> = emptyList(),
    val basalSeries: List<BasalPoint> = emptyList(),
    /** Control-IQ commanded rate (u/h), 0 while suspended. Null when no 279 was seen. */
    val currentBasalRate: Double? = null,
    val lastUploadedAt: Instant? = null,
    val highThreshold: Int? = null,
    val lowThreshold: Int? = null,
    val siteChangeDays: Int? = null,
)

/**
 * The real interpreter: [TandemExtractor] reads the log, [PumpEstimator]
 * carries insulin remaining and carbs today forward to now. IOB is passed
 * through as the pump reported it. Estimates are labelled as estimates;
 * nothing here is a dosing input.
 */
class TandemInterpreter : PumpEventInterpreter {
    override fun interpret(events: List<PumpLogEvent>, meta: PumpMeta?, zone: TimeZone, now: Instant): PumpInterpretation {
        val raw = TandemExtractor.extract(events, meta, zone, now)
        return PumpEstimator.interpretation(raw, zone, now)
    }
}

/** Ported from tandem_client.TandemManager.extract_pump_state. */
object TandemExtractor {

    /** Control-IQ user modes. Inferred from observed transitions, not documented: flip here if the pump disagrees. */
    private val USER_MODES = mapOf(0 to UserMode.Standard, 1 to UserMode.Sleep, 2 to UserMode.Exercise)

    /** The pump's own CGM readings kept: the newest 24 hours at 5-minute cadence. */
    private const val CGM_KEEP = 288

    private const val BASAL_KEEP = 300

    private class ChartBolus(val at: LocalDateTime, val shown: Instant, val units: Double, val bolusId: Long?)

    /**
     * Walk the events (unique by sequence number) oldest to newest and keep
     * the latest value of each thing. Pump-local time drives every comparison
     * and the estimate, which runs on the pump's clock; displayed times use
     * Tandem's UTC time when there is one, so a pump clock that is off does
     * not move them.
     */
    fun extract(events: List<PumpLogEvent>, meta: PumpMeta?, zone: TimeZone, now: Instant): PumpExtract {
        val sorted = events.sortedBy { it.seq ?: 0L }

        var battery: Int? = null
        var iob: Double? = null
        var lastBasalRate: Double? = null
        var lastEventLocal: LocalDateTime? = null
        var lastEventUtc: Instant? = null
        var latestEventUtc: Instant? = null
        var lastCharge: Instant? = null
        var lastSite: Instant? = null
        var lastBolus: BolusEvent? = null
        var lastBolusAt: LocalDateTime? = null
        var lastBolusId: Long? = null
        var activeExt: RunningExtendedBolus? = null
        var userMode: UserMode? = null
        var controlIq: ControlIqState? = null

        var prevBatteryPct: Int? = null
        var latestIbc: Int? = null
        var chargeStopped: Instant? = null

        // Insulin remaining: cartridge fill amount minus all delivery since the fill.
        var fillAmount = 0.0
        var fillAt: LocalDateTime? = null
        var bolusSinceFill = 0.0
        var basalDailyPeaks = HashMap<LocalDate, Double>()
        var basalAtFill = 0.0
        var lastSeenDailyBasal = 0.0
        var lastSeenDailyBasalAt: LocalDateTime? = null
        var primeSinceFill = 0.0

        var ciqCommandedRate: Double? = null
        var pumpingSuspended = false
        var cgmStart: Instant? = null
        var cgmStartSeq = -1L
        var cgmStopSeq = -1L

        val chartBoluses = ArrayList<ChartBolus>()
        val requestCarbs = HashMap<Long, Double?>()
        val chartSuspends = ArrayList<Pair<LocalDateTime, Instant>>()
        val chartSiteChanges = ArrayList<Pair<LocalDateTime, Instant>>()
        val basalPoints = ArrayList<Triple<LocalDateTime, Instant, Double>>()
        var lastBasalUh: Double? = null
        val wizardCarbsByDay = HashMap<LocalDate, Int>()
        val enteredCarbsByDay = HashMap<LocalDate, Int>()
        var sawCarbsEntered = false
        val cgm = ArrayList<GlucoseReading>()

        for (e in sorted) {
            val at = e.pumpTime
            val shown = e.shown(zone)
            // Newest by time, not log order: a pump clock set back logs older times later.
            e.utc?.let { u -> if (latestEventUtc == null || u > latestEventUtc!!) latestEventUtc = u }

            // ibc is the pump's own displayed percent; the newest one seen wins.
            e.num("ibc")?.let { latestIbc = it.roundToInt() }

            when (e.code) {
                35 -> if (shown != null) chargeStopped = shown

                81 -> {
                    val pct = e.num("liPoMV")?.let { PumpLogEvent.batteryPercentLookup(it) }
                    battery = pct
                    iob = e.num("iob")?.let { round(it, 2) }
                    lastBasalRate = e.num("lastBasalRate")
                    lastEventLocal = at
                    lastEventUtc = e.utc

                    // A <=95 to 100 step: fallback charge time for uploads without charge events.
                    if (pct == 100 && prevBatteryPct != null && prevBatteryPct <= 95) lastCharge = shown
                    if (pct != null) prevBatteryPct = pct

                    val daily = e.num("dailyTotalBasal") ?: 0.0
                    lastSeenDailyBasal = daily
                    lastSeenDailyBasalAt = at
                    val fill = fillAt
                    if (fill != null && at != null && at >= fill) {
                        basalDailyPeaks[at.date] = max(basalDailyPeaks[at.date] ?: 0.0, daily)
                    }
                }

                20 -> {
                    val delivered = e.num("insulinDelivered") ?: 0.0
                    val bolusId = e.long("bolusId")
                    // Only record a last bolus with a real time. A completed
                    // bolus carrying neither Tandem UTC nor a pump clock would
                    // otherwise be stamped "now" and read as a bolus just given.
                    if (shown != null) {
                        lastBolus = BolusEvent(BolusType.Standard, round(delivered, 2), null, shown)
                        lastBolusAt = at
                        lastBolusId = bolusId
                    }
                    val fill = fillAt
                    if (fill != null && at != null && at >= fill) bolusSinceFill += delivered
                    if (delivered > 0 && at != null && shown != null) {
                        chartBoluses += ChartBolus(at, shown, delivered, bolusId)
                    }
                }

                59 -> if (at != null && shown != null) {
                    val size = round(e.num("bolexSize") ?: 0.0, 2)
                    activeExt = RunningExtendedBolus(e.long("bolusId"), size, at, shown)
                    // Within 120 s of the last standard bolus it is a combo: show them as one.
                    val last = lastBolus
                    val lastAt = lastBolusAt
                    if (last != null && lastAt != null && size > 0 && abs(at.since(lastAt).inWholeSeconds) < 120) {
                        lastBolus = last.copy(type = BolusType.Combo, units = round(last.units + size, 2))
                    }
                }

                21 -> {
                    val delivered = e.num("insulinDelivered") ?: 0.0
                    val bolusId = e.long("bolusId")
                    if (activeExt?.bolusId == bolusId && activeExt != null) activeExt = null
                    val fill = fillAt
                    if (fill != null && at != null && at >= fill) bolusSinceFill += delivered
                    if (delivered > 0 && at != null && shown != null) {
                        chartBoluses += ChartBolus(at, shown, delivered, bolusId)
                    }
                }

                64, 66 -> {
                    val bolusId = e.long("bolusId")
                    val carbs = e.num("carbAmount")
                    if (bolusId != null) {
                        if (carbs != null) requestCarbs[bolusId] = carbs
                        else if (bolusId !in requestCarbs) requestCarbs[bolusId] = null
                    }
                    // The Mobi never emits 48; its carbs live in the wizard's carbAmount.
                    if (e.code == 64 && carbs != null && carbs > 0 && at != null) {
                        wizardCarbsByDay[at.date] = (wizardCarbsByDay[at.date] ?: 0) + carbs.roundToInt()
                    }
                }

                48 -> {
                    sawCarbsEntered = true
                    if (at != null) {
                        val carbs = e.num("carbAmount") ?: e.num("carbs") ?: 0.0
                        enteredCarbsByDay[at.date] = (enteredCarbsByDay[at.date] ?: 0) + carbs.roundToInt()
                    }
                }

                61 -> {
                    lastSite = shown
                    if (at != null && shown != null) chartSiteChanges += at to shown
                    val fill = fillAt
                    if (fill != null && at != null && at >= fill) primeSinceFill += e.num("primeSize") ?: 0.0
                }

                229 -> userMode = USER_MODES[e.num("currentUserMode")?.roundToInt()] ?: UserMode.Standard

                279 -> e.num("commandedRate")?.let { rate ->
                    ciqCommandedRate = rate
                    val uh = round(rate / 1000.0, 3)
                    lastBasalUh = uh
                    if (at != null && shown != null) basalPoints += Triple(at, shown, uh)
                }

                11 -> {
                    pumpingSuspended = true
                    if (at != null && shown != null) {
                        chartSuspends += at to shown
                        basalPoints += Triple(at, shown, 0.0)
                    }
                }

                12 -> {
                    pumpingSuspended = false
                    val uh = lastBasalUh
                    if (at != null && shown != null && uh != null) basalPoints += Triple(at, shown, uh)
                }

                399 -> {
                    // Valid (status 0), plausible readings only; the walk is in log order, so the list stays chronological.
                    val value = e.num("currentGlucoseDisplayValue")
                    val status = e.num("glucoseValueStatus")
                    if (at != null && shown != null && value != null && value in 20.0..500.0 && status == 0.0) {
                        cgm += GlucoseReading(value.toInt(), shown, trendOf(e.num("rate")), GlucoseSource.Pump)
                    }
                }

                394 -> if (at != null && shown != null) {
                    cgmStart = shown
                    cgmStartSeq = e.seq ?: 0L
                }

                447 -> cgmStopSeq = e.seq ?: 0L

                // Suspended beats everything, then On needs closed loop preferred with sufficient params.
                230 -> controlIq = when {
                    e.flag("pumpSuspended") -> ControlIqState.Suspended
                    e.flag("closedLoopPreferred") && e.flag("sufficientClosedLoopParams") -> ControlIqState.On
                    else -> ControlIqState.Off
                }

                33 -> {
                    val vol = (e.num("insulinVolume")?.takeIf { it != 0.0 }) ?: e.num("v2Volume")
                    if (vol != null && vol > 0) {
                        fillAmount = vol
                        fillAt = at
                        // Basal before the fill came from the old cartridge. The running
                        // daily total only counts when it is from the fill's own day.
                        val seenAt = lastSeenDailyBasalAt
                        basalAtFill = if (seenAt != null && at != null && seenAt.date == at.date) lastSeenDailyBasal else 0.0
                        bolusSinceFill = 0.0
                        basalDailyPeaks = HashMap()
                        primeSinceFill = 0.0
                    }
                }
            }
        }

        // The fuel gauge beats the hand-calibrated voltage table whenever any event carried it.
        latestIbc?.let { battery = it }
        // A charge-stopped event is a direct charge-completion signal.
        chargeStopped?.let { lastCharge = it }

        // Newest session start wins unless a stop came after it.
        val sessionStart = if (cgmStart != null && cgmStartSeq > cgmStopSeq) cgmStart else null

        // No 48 events means the wizard messages are the only carb source.
        val carbsByDay: Map<LocalDate, Int> = if (sawCarbsEntered) enteredCarbsByDay else wizardCarbsByDay

        // Chart overlays, last 24 hours by pump-local time. A completed bolus is
        // classified by its wizard request: carbs means food, none means a manual
        // correction, and no request at all is a Control-IQ auto correction,
        // which skips the wizard.
        val cutoff = (now - 24.hours).toLocalDateTime(zone)
        val chart = ArrayList<Pair<LocalDateTime, ChartEventMarker>>()
        for (b in chartBoluses) {
            val marker = if (b.bolusId == null || b.bolusId !in requestCarbs) {
                ChartEventMarker(b.shown, ChartEventType.AutoCorrection, units = round(b.units, 2))
            } else {
                val carbs = requestCarbs[b.bolusId]?.takeIf { it > 0 }?.roundToInt()
                if (carbs != null) ChartEventMarker(b.shown, ChartEventType.Food, units = round(b.units, 2), carbs = carbs)
                else ChartEventMarker(b.shown, ChartEventType.Correction, units = round(b.units, 2))
            }
            chart += b.at to marker
        }
        chartSuspends.forEach { (at, shown) -> chart += at to ChartEventMarker(shown, ChartEventType.Suspend) }
        chartSiteChanges.forEach { (at, shown) -> chart += at to ChartEventMarker(shown, ChartEventType.SiteChange) }
        val chartEvents = chart.sortedBy { it.first }.filter { it.first >= cutoff }.map { it.second }
        val basalSeries = basalPoints.filter { it.first >= cutoff }.map { BasalPoint(it.second, it.third) }.takeLast(BASAL_KEEP)

        // Live commanded rate, zeroed while suspended. It only improves the
        // estimate once updates stop; the daily-total accounting stays ground truth.
        val currentBasalRate = ciqCommandedRate?.let { if (pumpingSuspended) 0.0 else round(it / 1000.0, 3) }

        val insulinRemaining = if (fillAmount > 0) {
            val fillDay = fillAt?.date
            if (fillDay != null && fillDay in basalDailyPeaks) {
                basalDailyPeaks[fillDay] = max(0.0, basalDailyPeaks.getValue(fillDay) - basalAtFill)
            }
            val used = bolusSinceFill + basalDailyPeaks.values.sum() + primeSinceFill
            round(max(0.0, fillAmount - used), 1)
        } else {
            null
        }


        // A bolus with carbs from its wizard request shows them.
        val bolus = lastBolus
        val shownBolus = bolus?.let { b ->
            val id = lastBolusId
            val carbs = id?.let { requestCarbs[it] }?.takeIf { it > 0 }?.roundToInt()
            val type = when {
                b.type == BolusType.Combo -> BolusType.Combo
                id != null && id !in requestCarbs -> BolusType.Automatic
                else -> b.type
            }
            b.copy(carbs = carbs, type = type)
        }

        return PumpExtract(
            batteryPercent = battery,
            insulinRemaining = insulinRemaining,
            lastChargeTime = lastCharge,
            lastSiteChange = lastSite,
            lastBolus = shownBolus,
            iob = iob,
            carbsByDay = carbsByDay,
            lastBasalRate = lastBasalRate,
            lastEventLocal = lastEventLocal,
            lastEventUtc = lastEventUtc,
            latestEventUtc = latestEventUtc,
            activeExtendedBolus = activeExt,
            cgmReadings = cgm.takeLast(CGM_KEEP),
            userMode = userMode,
            controlIq = controlIq,
            cgmSessionStart = sessionStart,
            chartEvents = chartEvents,
            basalSeries = basalSeries,
            currentBasalRate = currentBasalRate,
            lastUploadedAt = meta?.lastUploadedAt,
            highThreshold = meta?.highThreshold,
            lowThreshold = meta?.lowThreshold,
            siteChangeDays = meta?.siteChangeDays,
        )
    }

    private fun trendOf(rate: Double?): TrendDirection = when {
        rate == null -> TrendDirection.None
        rate >= 3 -> TrendDirection.DoubleUp
        rate >= 2 -> TrendDirection.SingleUp
        rate >= 1 -> TrendDirection.FortyFiveUp
        rate <= -3 -> TrendDirection.DoubleDown
        rate <= -2 -> TrendDirection.SingleDown
        rate <= -1 -> TrendDirection.FortyFiveDown
        else -> TrendDirection.Flat
    }
}

/**
 * Carries the drifting values forward to now. IOB is never touched: it is
 * shown exactly as the pump last reported it, dated by that report, and the
 * screens colour it by the report's age (see Freshness.ageTier). Insulin
 * remaining is a calculation either way (fill minus logged delivery); once
 * the pump's newest report is more than [ESTIMATE_AFTER_MINUTES] old it is
 * also run forward at the basal rate and marked estimated. Carbs today are
 * re-picked for the pump's current date so the total resets at midnight.
 */
object PumpEstimator {

    /**
     * The pump uploads about every 5 minutes, so its newest report is normally
     * a few minutes old. Up to this many minutes insulin remaining is shown as
     * calculated from the log; only older reports are run forward and marked
     * estimated.
     */
    const val ESTIMATE_AFTER_MINUTES = 10.0

    /** An extended bolus older than this has long finished; drop it. */
    private const val EXTENDED_MAX_MINUTES = 8 * 60.0

    data class Estimate(
        val insulinRemaining: Double?,
        val insulinEstimated: Boolean,
        val dailyCarbs: Int,
        /** Minutes since the pump's newest snapshot, or null without one. */
        val dataAgeMinutes: Double?,
    )

    /**
     * The current time on the pump's own clock, which every pump timestamp
     * uses. [PumpExtract.lastEventUtc] maps the pump clock onto real time, so
     * a pump clock that runs off or missed a DST change does not skew elapsed
     * times; without it, the phone's time in [zone].
     */
    fun pumpNow(x: PumpExtract, zone: TimeZone, now: Instant): LocalDateTime {
        val last = x.lastEventLocal
        val utc = x.lastEventUtc
        return if (last != null && utc != null) last.shift(now - utc) else now.toLocalDateTime(zone)
    }

    fun estimate(x: PumpExtract, zone: TimeZone, now: Instant): Estimate {
        val pumpNow = pumpNow(x, zone, now)
        // Carbs today were bucketed by pump-local date; re-pick the day so the total resets at midnight.
        val dailyCarbs = x.carbsByDay[pumpNow.date] ?: 0

        val last = x.lastEventLocal
            ?: return Estimate(x.insulinRemaining, false, dailyCarbs, null)
        // A pump clock ahead of the phone, with no UTC time to correct it, would make this negative.
        val elapsedMinutes = max(0.0, pumpNow.since(last).inWholeSeconds / 60.0)

        // A recent report: show the calculation as of the log, not a projection.
        if (elapsedMinutes <= ESTIMATE_AFTER_MINUTES) {
            return Estimate(x.insulinRemaining, false, dailyCarbs, round(elapsedMinutes, 1))
        }

        // Ignore a stale extended bolus: a real one would have completed long before.
        val ext = x.activeExtendedBolus?.takeIf { pumpNow.since(it.at).inWholeSeconds / 60.0 <= EXTENDED_MAX_MINUTES }

        var insulin = x.insulinRemaining
        var insulinEstimated = false
        // Control-IQ's commanded rate (0 while suspended) beats the daily-basal event's last rate.
        val basalRate = x.currentBasalRate ?: x.lastBasalRate
        val remaining = x.insulinRemaining
        if (remaining != null && basalRate != null && basalRate > 0) {
            val basalUsed = basalRate * (elapsedMinutes / 60)
            val extUsed = ext?.units ?: 0.0
            insulin = round(max(0.0, remaining - basalUsed - extUsed), 1)
            insulinEstimated = true
        }

        return Estimate(insulin, insulinEstimated, dailyCarbs, round(elapsedMinutes, 1))
    }

    /** Raw state plus the insulin-remaining projection, in the shape the dashboard consumes. */
    fun interpretation(x: PumpExtract, zone: TimeZone, now: Instant): PumpInterpretation {
        val est = estimate(x, zone, now)
        val dataTime = x.lastEventUtc ?: x.lastEventLocal?.toInstant(zone)
        val status = PumpStatus(
            batteryPercent = x.batteryPercent,
            insulinRemaining = est.insulinRemaining,
            lastChargeTime = x.lastChargeTime,
            lastSiteChange = x.lastSiteChange,
            lastUploadTime = x.lastUploadedAt,
            activeExtendedBolus = x.activeExtendedBolus?.let { ActiveExtendedBolus(it.bolusId ?: 0L, it.units, it.shown) },
            dataTime = dataTime,
            latestEventTime = x.latestEventUtc,
            insulinEstimated = est.insulinEstimated,
            highThreshold = x.highThreshold,
            lowThreshold = x.lowThreshold,
            siteChangeDays = x.siteChangeDays,
            userMode = x.userMode,
            controlIq = x.controlIq,
            currentBasalRate = x.currentBasalRate ?: x.lastBasalRate,
            cgmSessionStart = x.cgmSessionStart,
            chartEvents = x.chartEvents,
            basalSeries = x.basalSeries,
        )
        return PumpInterpretation(
            status = status,
            lastBolus = x.lastBolus,
            iob = x.iob,
            dailyCarbs = est.dailyCarbs,
            pumpCgm = x.cgmReadings,
        )
    }
}

private fun round(v: Double, places: Int): Double {
    val f = 10.0.pow(places)
    return (v * f).roundToInt() / f
}
