@file:OptIn(ExperimentalObjCName::class)

package com.pumpdash.core.dashboard

import com.pumpdash.core.math.ChartData
import com.pumpdash.core.math.ComputedTrend
import com.pumpdash.core.math.GlucoseMath
import com.pumpdash.core.math.Summary
import com.pumpdash.core.math.TimeFormat
import com.pumpdash.core.math.Trend
import com.pumpdash.core.model.BolusType
import com.pumpdash.core.model.ChartEventType
import com.pumpdash.core.model.ConnectionStatus
import com.pumpdash.core.model.ControlIqState
import com.pumpdash.core.model.DashboardSnapshot
import com.pumpdash.core.model.GlucoseZone
import com.pumpdash.core.model.StatusLevel
import com.pumpdash.core.model.UserMode
import kotlinx.datetime.TimeZone
import kotlin.experimental.ExperimentalObjCName
import kotlin.math.roundToInt
import kotlin.native.ObjCName
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * What a screen draws, with every number already formatted and
 * every colour decision already made. Strings, ints, doubles and lists of
 * those, so it crosses into Swift and Compose without adapters and the two
 * apps cannot format the same value two different ways.
 *
 * Built by [DisplayModelBuilder] from a [DashboardSnapshot] and a clock;
 * rebuild it every minute so "x minutes ago" stays honest.
 */
data class DisplayModel(
    // --- glucose ---
    /** "142" or "---". */
    val glucoseText: String,
    /** "7.9" or "---". */
    val glucoseMmolText: String,
    val glucoseValue: Int,
    /**
     * Name of [GlucoseZone], or "Unknown". Swift sees it as `zoneName`: a
     * property called `zone` collides with NSObject's `zone` method.
     */
    @ObjCName("zoneName")
    val zone: String,
    /** "URGENT LOW" / "LOW" / "HIGH" / "URGENT HIGH", or "" when in range, stale or not live. */
    val zoneLabel: String,
    /** "↗" or "?". */
    val trendArrow: String,
    /** "Rising slightly" or "". */
    val trendText: String,
    /** "+5 mg/dL" against the previous sample (the same pair the arrow comes from), or "". */
    val deltaText: String,
    /** "3 minutes ago", "14 minutes ago · stale", "8 minutes ago · not connected", or "". */
    val readingAgeText: String,
    /** "11:42 PM" or "". */
    val readingClockText: String,
    /** Stale, or the live link is down: the reading stays on screen, marked as not live. */
    val readingIsStale: Boolean,
    /** "Cgm" or "Pump". */
    val glucoseSource: String,
    /** One-line plain-English summary, or "". */
    val summaryText: String,

    // --- stats over the last 24 hours (the chart window is [windowHours]) ---
    val windowHours: Int,
    /** "128" or "---". */
    val averageText: String,
    /** "74" or "---" (percent in range). */
    val timeInRangeText: String,
    val timeInRangePercent: Int,

    // --- chart ---
    /** X domain shared by every lane: the window start, and the newest reading or now plus a little room. */
    val chartStartEpochSeconds: Long,
    val chartEndEpochSeconds: Long,
    /** Glucose points; a new [ChartPoint.segment] starts after every gap longer than 15 minutes. */
    val chartPoints: List<ChartPoint>,
    /** Event markers at their slot's time; [ChartMarker.fan] spreads markers that share a slot. */
    val chartMarkers: List<ChartMarker>,
    /** Basal steps inside the window, ending at the pump's last report. Empty draws nothing. */
    val basalPoints: List<ChartPoint>,
    val lowLine: Int,
    val highLine: Int,
    val urgentLowLine: Int,
    val urgentHighLine: Int,

    // --- pump ---
    val pumpConfigured: Boolean,
    /** "62%" or "---". */
    val batteryText: String,
    val batteryLevel: String,
    /** "143 u" or "---". */
    val insulinText: String,
    val insulinLevel: String,
    /** "2.35 u" or "---". */
    val iobText: String,
    /** "4.5 u · 45 g · 8:00 AM" or "---". */
    val lastBolusText: String,
    /** "Standard" / "Automatic" / "Override" / "". */
    val lastBolusType: String,
    /** "72 g" or "---". */
    val carbsText: String,
    /** "0.85 u/h" or "---". */
    val basalText: String,
    /** "On" / "Off" / "Suspended" / "---". */
    val controlIqText: String,
    /** "Sleep" / "Exercise" / "Standard" / "---". */
    val userModeText: String,
    /** "26m ago" or "---": when the pump last uploaded to Tandem. */
    val lastUploadText: String,
    val lastUploadLevel: String,
    /** "26m ago" or "---": age of the pump's newest report, which every pump number comes from. */
    val pumpDataText: String,
    val pumpDataLevel: String,
    /** Pump values are last known, not current: old, or the live link is down. Dim them. */
    val pumpIsStale: Boolean,
    /** "IOB and insulin estimated between hourly pump uploads · pump data from 10/4 4:00 PM", or "". */
    val pumpNoteText: String,
    /** "2d 4h ago" or "---". */
    val siteAgeText: String,
    /** "5d 2h ago" or "---". */
    val cgmSessionAgeText: String,
    /** "3h ago" or "---". */
    val lastChargeText: String,
    val extendedBolusText: String,

    // --- connection ---
    /** Name of ConnectionStatus. */
    val connection: String,
    /** A problem only the user can fix, e.g. "Dexcom sign-in rejected", or "". */
    val alertText: String,
    /** "Updated 2 minutes ago" or "". */
    val updatedText: String,
    val snapshotIsStale: Boolean,
    val updatedEpochSeconds: Long,
    /** Health-app boilerplate, always shown somewhere. */
    val disclaimer: String,
)

/** Swift sees [zone] as `zoneName`, as on [DisplayModel]. */
data class ChartPoint(val epochSeconds: Long, val value: Double, @ObjCName("zoneName") val zone: String, val segment: Int = 0)

/** [fan] is the marker's place in its slot, centred on 0: -0.5 and 0.5 for a pair. Multiply by a glyph width. */
data class ChartMarker(val epochSeconds: Long, val type: String, val label: String, val fan: Double = 0.0)

object DisplayModelBuilder {

    const val DISCLAIMER = "Not a medical device. Values may be delayed or estimated. Never dose from this screen."

    fun build(
        snapshot: DashboardSnapshot?,
        trend: ComputedTrend?,
        now: Instant,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        windowHours: Int = 3,
        pumpConfigured: Boolean = false,
        alert: String = "",
    ): DisplayModel {
        val s = snapshot ?: DashboardSnapshot()
        val ranges = s.ranges
        val current = s.current
        val connected = s.status == ConnectionStatus.Connected
        val readingStale = current == null || current.isStale(now)
        // With the link down the last reading stays on screen, marked as not
        // live, rather than flipping to "---" and back on every reconnect attempt.
        val notLive = current != null && !connected
        val dim = readingStale || notLive
        val window = GlucoseMath.window(s.history, windowHours, now)
        val day = GlucoseMath.window(s.history, 24, now)
        val glucoseZone = current?.let { GlucoseMath.zoneFor(it.value, ranges) }
        val age = current?.let { TimeFormat.elapsedWithClock(it.timestamp, now, zone) }
        val ageText = when {
            age == null -> ""
            notLive -> "${age.elapsed} · not connected"
            readingStale -> "${age.elapsed} · stale"
            else -> age.elapsed
        }
        val summary = if (current != null && trend != null && !dim)
            Summary.describe(s.history, current, s.iob, trend, now) ?: "" else ""
        val previous = current?.let { Trend.previousReading(s.history, it) }
        val delta = if (current != null && previous != null && current.timestamp - previous.timestamp <= 15.minutes)
            current.value - previous.value else null
        val pump = s.pump
        val tir = GlucoseMath.timeInRange(day, ranges)
        val dataTime = GlucoseMath.pumpDataTime(pump)
        val pumpStale = GlucoseMath.isPumpDataStale(pump, connected, now)

        val (domainStart, domainEnd) = ChartData.xDomain(window.lastOrNull()?.timestamp, now, windowHours)
        val xMax = maxOf(now, window.lastOrNull()?.timestamp ?: now)
        val basal = ChartData.basalRows(pump.basalSeries, domainStart, ChartData.basalEnd(pump.basalSeries, dataTime, xMax))
        val slotGroup = (windowHours.hours.inWholeMilliseconds * ChartData.EVENT_SLOT_FRACTION).toLong().milliseconds
        val slots = ChartData.eventSlots(pump.chartEvents.filter { it.t >= domainStart && it.t <= xMax }, slotGroup)

        return DisplayModel(
            glucoseText = current?.value?.toString() ?: "---",
            glucoseMmolText = current?.mmolL?.toString() ?: "---",
            glucoseValue = current?.value ?: 0,
            zone = glucoseZone?.name ?: "Unknown",
            zoneLabel = if (glucoseZone != null && !dim) GlucoseMath.zoneLabel(glucoseZone) else "",
            trendArrow = if (trend != null && !readingStale) trend.arrow else "?",
            trendText = if (trend != null && !readingStale) trend.description else "",
            deltaText = if (delta != null && !readingStale) "${if (delta > 0) "+" else ""}$delta mg/dL" else "",
            readingAgeText = ageText,
            readingClockText = age?.clock ?: "",
            readingIsStale = dim,
            glucoseSource = s.source.name,
            summaryText = summary,
            windowHours = windowHours,
            averageText = GlucoseMath.averageBg(day)?.toString() ?: "---",
            timeInRangeText = tir?.toString() ?: "---",
            timeInRangePercent = tir ?: 0,
            chartStartEpochSeconds = domainStart.epochSeconds,
            chartEndEpochSeconds = domainEnd.epochSeconds,
            chartPoints = ChartData.glucoseRows(window).map {
                ChartPoint(it.time.epochSeconds, it.value.toDouble(), GlucoseMath.zoneFor(it.value, ranges).name, it.segment)
            },
            chartMarkers = slots.flatMap { slot ->
                slot.markers.mapIndexed { i, m ->
                    ChartMarker(slot.time.epochSeconds, m.type.name, markerLabel(m.type, m.units, m.carbs), i - (slot.markers.size - 1) / 2.0)
                }
            },
            basalPoints = basal.map { ChartPoint(it.time.epochSeconds, it.rate, "") },
            lowLine = ranges.low,
            highLine = ranges.high,
            urgentLowLine = ranges.urgentLow,
            urgentHighLine = ranges.urgentHigh,
            pumpConfigured = pumpConfigured,
            batteryText = pump.batteryPercent?.let { "$it%" } ?: "---",
            batteryLevel = pump.batteryPercent?.let { GlucoseMath.batteryLevel(it).name } ?: StatusLevel.Ok.name,
            insulinText = pump.insulinRemaining?.let { "${it.roundToInt()} u" } ?: "---",
            insulinLevel = pump.insulinRemaining?.let { GlucoseMath.insulinLevel(it).name } ?: StatusLevel.Ok.name,
            iobText = s.iob?.let { "${fmt2(it)} u" } ?: "---",
            lastBolusText = s.lastBolus?.let { b ->
                buildString {
                    append(fmt2(b.units)).append(" u")
                    b.carbs?.let { append(" · ").append(it).append(" g") }
                    append(" · ").append(TimeFormat.clock(b.timestamp, zone))
                }
            } ?: "---",
            lastBolusType = s.lastBolus?.type?.let { bolusTypeName(it) } ?: "",
            carbsText = s.dailyCarbs?.let { "$it g" } ?: "---",
            basalText = pump.currentBasalRate?.let { "${fmt2(it)} u/h" } ?: "---",
            controlIqText = when (pump.controlIq) {
                ControlIqState.On -> "On"
                ControlIqState.Off -> "Off"
                ControlIqState.Suspended -> "Suspended"
                null -> "---"
            },
            userModeText = when (pump.userMode) {
                UserMode.Sleep -> "Sleep"
                UserMode.Exercise -> "Exercise"
                UserMode.Standard -> "Standard"
                null -> "---"
            },
            lastUploadText = pump.lastUploadTime?.let { TimeFormat.timeSinceShort(it, now) } ?: "---",
            lastUploadLevel = pump.lastUploadTime?.let { GlucoseMath.uploadLevel(it, now).name } ?: StatusLevel.Ok.name,
            pumpDataText = dataTime?.let { TimeFormat.timeSinceShort(it, now) } ?: "---",
            pumpDataLevel = dataTime?.let { GlucoseMath.uploadLevel(it, now).name } ?: StatusLevel.Ok.name,
            pumpIsStale = pumpStale && dataTime != null,
            pumpNoteText = pumpNote(pump.iobEstimated, pump.insulinEstimated, dataTime, pumpStale, zone),
            siteAgeText = pump.lastSiteChange?.let { TimeFormat.timeSinceShort(it, now) } ?: "---",
            cgmSessionAgeText = pump.cgmSessionStart?.let { TimeFormat.timeSinceShort(it, now) } ?: "---",
            lastChargeText = pump.lastChargeTime?.let { TimeFormat.timeSinceShort(it, now) } ?: "---",
            extendedBolusText = pump.activeExtendedBolus?.let { "${fmt2(it.units)} u extended since ${TimeFormat.clock(it.timestamp, zone)}" } ?: "",
            connection = s.status.name,
            alertText = alert,
            updatedText = s.updatedAt?.let { "Updated ${TimeFormat.timeSince(it, now).replaceFirstChar { c -> c.lowercase() }}" } ?: "",
            snapshotIsStale = s.updatedAt?.let { now - it > DashboardEngine.SNAPSHOT_STALE } ?: true,
            updatedEpochSeconds = s.updatedAt?.epochSeconds ?: 0L,
            disclaimer = DISCLAIMER,
        )
    }

    /** Where the pump numbers come from, said once under the pump values. */
    private fun pumpNote(iobEstimated: Boolean, insulinEstimated: Boolean, dataTime: Instant?, stale: Boolean, zone: TimeZone): String {
        val what = when {
            iobEstimated && insulinEstimated -> "IOB and insulin estimated between hourly pump uploads"
            iobEstimated -> "IOB estimated between hourly pump uploads"
            insulinEstimated -> "Insulin estimated between hourly pump uploads"
            else -> null
        }
        val whenText = dataTime?.let { "pump data from ${TimeFormat.full(it, zone)}" }
        return listOfNotNull(what, whenText, if (stale && dataTime != null) "not current" else null).joinToString(" · ")
    }

    private fun markerLabel(type: ChartEventType, units: Double?, carbs: Int?): String = when (type) {
        ChartEventType.Food -> listOfNotNull(carbs?.let { "$it g" }, units?.let { "${fmt2(it)} u" }).joinToString(" ")
        ChartEventType.Correction -> units?.let { "${fmt2(it)} u" } ?: "correction"
        ChartEventType.AutoCorrection -> units?.let { "auto ${fmt2(it)} u" } ?: "auto"
        ChartEventType.Suspend -> "suspend"
        ChartEventType.SiteChange -> "site"
    }

    private fun bolusTypeName(t: BolusType) = when (t) {
        BolusType.Standard -> "Standard"
        BolusType.Automatic -> "Automatic"
        BolusType.Override -> "Override"
        BolusType.Combo -> "Combo"
    }

    /** Two decimals, trailing zeros trimmed: 2.5, 0.35, 4. */
    fun fmt2(v: Double): String {
        val r = (v * 100).roundToInt() / 100.0
        val whole = r.toLong()
        if (r == whole.toDouble()) return whole.toString()
        val text = r.toString()
        return if (text.endsWith("0") && text.contains('.')) text.trimEnd('0') else text
    }
}
