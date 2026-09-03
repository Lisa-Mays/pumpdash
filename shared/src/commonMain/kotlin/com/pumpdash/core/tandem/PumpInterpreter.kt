package com.pumpdash.core.tandem

import com.pumpdash.core.model.ActiveExtendedBolus
import com.pumpdash.core.model.BasalPoint
import com.pumpdash.core.model.BolusEvent
import com.pumpdash.core.model.BolusType
import com.pumpdash.core.model.ChartEventMarker
import com.pumpdash.core.model.ChartEventType
import com.pumpdash.core.model.ControlIqState
import com.pumpdash.core.model.GlucoseReading
import com.pumpdash.core.model.PumpStatus
import com.pumpdash.core.model.TrendDirection
import com.pumpdash.core.model.UserMode
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** Everything the interpreter can say about the pump from its event log. */
data class PumpInterpretation(
    val status: PumpStatus,
    val lastBolus: BolusEvent? = null,
    /** Insulin on board, estimated forward from the last value the pump reported. */
    val iob: Double? = null,
    /** Carbs logged today, in the pump's zone. */
    val dailyCarbs: Int? = null,
    /** CGM readings as the pump recorded them, oldest first. Backup when the CGM feed is down. */
    val pumpCgm: List<GlucoseReading> = emptyList(),
)

/**
 * Turns decoded history-log events into display state. The provider owns
 * fetching and caching; this owns meaning. Kept separate so the event
 * decoders can grow without the network code changing.
 */
fun interface PumpEventInterpreter {
    fun interpret(events: List<RawEvent>, zone: TimeZone, base: PumpStatus, now: Instant): PumpInterpretation
}

/** Adds nothing beyond what the provider derives itself. */
object HeaderOnlyInterpreter : PumpEventInterpreter {
    override fun interpret(events: List<RawEvent>, zone: TimeZone, base: PumpStatus, now: Instant) =
        PumpInterpretation(base)
}

/**
 * The real one. Walks the log oldest to newest keeping the latest value of
 * each thing, then estimates forward to [now] for the values that drift
 * between uploads: IOB decays, insulin remaining falls with basal.
 *
 * Estimates are labelled as such by being estimates: nothing here is a
 * dosing input, and the UI says so.
 */
class TandemInterpreter(
    /** Duration of insulin action used to decay IOB between uploads. */
    private val insulinAction: Duration = 5.hours,
) : PumpEventInterpreter {

    override fun interpret(events: List<RawEvent>, zone: TimeZone, base: PumpStatus, now: Instant): PumpInterpretation {
        val decoded = events.sortedBy { it.seqNum }.mapNotNull { PumpEvent.decode(it) }

        var basalRate: Double? = null
        var suspendedAt: Instant? = null
        var lastCharge: Instant? = null
        var lastSite: Instant? = null
        var cgmStart: Instant? = null
        var userMode: UserMode? = null
        var controlIq: ControlIqState? = null
        var battery: Int? = null

        var iobRef: Pair<Instant, Double>? = null
        var insulinRef: Pair<Instant, Double>? = null

        val basal = ArrayList<BasalPoint>()
        val markers = ArrayList<ChartEventMarker>()
        val cgm = ArrayList<GlucoseReading>()
        val request1 = HashMap<Int, PumpEvent.BolusRequest1>()
        val request2 = HashMap<Int, PumpEvent.BolusRequest2>()
        val activatedExtended = HashMap<Int, PumpEvent.BolusActivated>()
        var lastBolus: BolusEvent? = null
        val carbsByDay = HashMap<kotlinx.datetime.LocalDate, Int>()

        fun setIob(at: Instant, iob: Double) {
            val prev = iobRef
            if (prev == null || at >= prev.first) iobRef = at to iob
        }

        for (e in decoded) {
            val t = e.at(zone)
            when (e) {
                is PumpEvent.BasalRateChange -> {
                    basalRate = e.commandedRate
                    basal += BasalPoint(t, e.commandedRate)
                }
                is PumpEvent.Suspended -> {
                    suspendedAt = t
                    basal += BasalPoint(t, 0.0)
                    markers += ChartEventMarker(t, ChartEventType.Suspend)
                    if (e.insulinLeft > 0) insulinRef = t to e.insulinLeft.toDouble()
                }
                is PumpEvent.Resumed -> {
                    suspendedAt = null
                    basalRate?.let { basal += BasalPoint(t, it) }
                    if (e.insulinLeft > 0) insulinRef = t to e.insulinLeft.toDouble()
                }
                is PumpEvent.BgReading -> setIob(t, e.iob)
                is PumpEvent.CartridgeFilled -> insulinRef = t to e.units
                is PumpEvent.ChargingStarted -> lastCharge = t
                is PumpEvent.CarbsEntered -> {
                    val day = t.toLocalDateTime(zone).date
                    carbsByDay[day] = (carbsByDay[day] ?: 0) + e.carbs.roundToInt()
                }
                is PumpEvent.CannulaFilled -> if (e.completed) {
                    lastSite = t
                    markers += ChartEventMarker(t, ChartEventType.SiteChange)
                }
                is PumpEvent.BolusRequest1 -> request1[e.bolusId] = e
                is PumpEvent.BolusRequest2 -> request2[e.bolusId] = e
                is PumpEvent.BolusRequest3 -> Unit
                is PumpEvent.BolusActivated -> {
                    setIob(t, e.iob)
                    if (e.extended) activatedExtended[e.bolusId] = e
                }
                is PumpEvent.BolusCompleted -> {
                    setIob(t, e.iob)
                    if (e.extended) activatedExtended.remove(e.bolusId)
                    if (e.delivered > 0.0) {
                        val r1 = request1[e.bolusId]
                        val r2 = request2[e.bolusId]
                        val carbs = r1?.carbs?.takeIf { it > 0 }
                        val type = when {
                            r1?.automatic == true -> BolusType.Automatic
                            r2?.userOverride == true -> BolusType.Override
                            else -> BolusType.Standard
                        }
                        val bolus = BolusEvent(type, e.delivered, carbs, t)
                        if (lastBolus == null || t >= lastBolus.timestamp) lastBolus = bolus
                        val markerType = when {
                            type == BolusType.Automatic -> ChartEventType.AutoCorrection
                            carbs != null -> ChartEventType.Food
                            else -> ChartEventType.Correction
                        }
                        markers += ChartEventMarker(t, markerType, units = e.delivered, carbs = carbs)
                        if (carbs != null) {
                            val day = t.toLocalDateTime(zone).date
                            carbsByDay[day] = (carbsByDay[day] ?: 0) + carbs
                        }
                        insulinRef?.let { (rt, units) -> if (t >= rt) insulinRef = rt to (units - e.delivered) }
                    }
                }
                is PumpEvent.DailyBasal -> {
                    setIob(t, e.iob)
                    battery = e.batteryPercent
                    if (basalRate == null) basalRate = e.lastBasalRate
                }
                is PumpEvent.CgmSessionStarted -> cgmStart = t
                is PumpEvent.CgmSessionStopped -> cgmStart = null
                is PumpEvent.UserModeChange -> userMode = when (e.currentMode) {
                    1 -> UserMode.Sleep
                    2 -> UserMode.Exercise
                    else -> UserMode.Standard
                }
                is PumpEvent.ControlModeChange -> {
                    controlIq = when {
                        e.pumpSuspended -> ControlIqState.Suspended
                        e.currentPcm == 3 -> ControlIqState.On
                        else -> ControlIqState.Off
                    }
                }
                is PumpEvent.CgmReading -> if (e.valid && e.dataType in 0..1) {
                    cgm += GlucoseReading(e.value, e.readingTime(zone), trendOf(e.rate))
                }
            }
        }

        val suspended = suspendedAt != null
        val effectiveControlIq = when {
            suspended -> ControlIqState.Suspended
            else -> controlIq
        }
        val currentRate = if (suspended) 0.0 else basalRate

        val iob = iobRef?.let { (at, value) -> decayIob(value, now - at) }
        val insulin = insulinRef?.let { (at, units) ->
            max(0.0, units - basalUnits(basal, at, now))
        }

        val today = now.toLocalDateTime(zone).date
        val dedupedCgm = cgm.groupBy { it.timestamp }.map { (_, group) -> group.last() }.sortedBy { it.timestamp }

        val status = base.copy(
            batteryPercent = battery,
            insulinRemaining = insulin,
            lastChargeTime = lastCharge,
            lastSiteChange = lastSite,
            activeExtendedBolus = activatedExtended.values.maxByOrNull { it.seqNum }?.let {
                ActiveExtendedBolus(it.bolusId.toLong(), it.units, it.at(zone))
            },
            userMode = userMode,
            controlIq = effectiveControlIq,
            currentBasalRate = currentRate,
            cgmSessionStart = cgmStart,
            chartEvents = markers.sortedBy { it.t },
            basalSeries = basal,
        )
        return PumpInterpretation(
            status = status,
            lastBolus = lastBolus,
            iob = iob,
            dailyCarbs = carbsByDay[today],
            pumpCgm = dedupedCgm,
        )
    }

    /** Units delivered as basal between two instants, integrating the piecewise-constant rate series. */
    private fun basalUnits(series: List<BasalPoint>, from: Instant, to: Instant): Double {
        if (to <= from) return 0.0
        var cursor = from
        var rate = series.lastOrNull { it.t <= from }?.rate ?: 0.0
        var total = 0.0
        for (p in series) {
            if (p.t <= from) continue
            if (p.t >= to) break
            total += rate * (p.t - cursor).inWholeSeconds / 3600.0
            cursor = p.t
            rate = p.rate
        }
        total += rate * (to - cursor).inWholeSeconds / 3600.0
        return total
    }

    /** Linear decay is what the pump itself displays between events; anything fancier would be false precision. */
    private fun decayIob(value: Double, elapsed: Duration): Double {
        if (elapsed <= Duration.ZERO) return value
        val fraction = 1.0 - elapsed.inWholeSeconds.toDouble() / insulinAction.inWholeSeconds
        return (value * fraction.coerceIn(0.0, 1.0) * 100).roundToInt() / 100.0
    }

    private fun trendOf(rate: Int?): TrendDirection = when {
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
