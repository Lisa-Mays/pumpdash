package com.pumpdash.core.dashboard

import com.pumpdash.core.math.ComputedTrend
import com.pumpdash.core.math.GlucoseMath
import com.pumpdash.core.math.Summary
import com.pumpdash.core.math.TimeFormat
import com.pumpdash.core.model.BolusType
import com.pumpdash.core.model.ChartEventType
import com.pumpdash.core.model.ControlIqState
import com.pumpdash.core.model.DashboardSnapshot
import com.pumpdash.core.model.GlucoseZone
import com.pumpdash.core.model.StatusLevel
import com.pumpdash.core.model.UserMode
import kotlinx.datetime.TimeZone
import kotlin.math.roundToInt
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
    /** Name of [GlucoseZone], or "Unknown". */
    val zone: String,
    /** "↗" or "?". */
    val trendArrow: String,
    /** "Rising slightly" or "". */
    val trendText: String,
    /** "3 minutes ago" or "". */
    val readingAgeText: String,
    /** "11:42 PM" or "". */
    val readingClockText: String,
    val readingIsStale: Boolean,
    /** "Cgm" or "Pump". */
    val glucoseSource: String,
    /** One-line plain-English summary, or "". */
    val summaryText: String,

    // --- stats over the chart window ---
    val windowHours: Int,
    /** "128" or "---". */
    val averageText: String,
    /** "74" or "---" (percent in range). */
    val timeInRangeText: String,
    val timeInRangePercent: Int,

    // --- chart ---
    val chartPoints: List<ChartPoint>,
    val chartMarkers: List<ChartMarker>,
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
    /** "26m ago" or "---". */
    val lastUploadText: String,
    val lastUploadLevel: String,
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
    /** "Updated 2 minutes ago" or "". */
    val updatedText: String,
    val snapshotIsStale: Boolean,
    val updatedEpochSeconds: Long,
    /** Health-app boilerplate, always shown somewhere. */
    val disclaimer: String,
)

data class ChartPoint(val epochSeconds: Long, val value: Double, val zone: String)

data class ChartMarker(val epochSeconds: Long, val type: String, val label: String)

object DisplayModelBuilder {

    const val DISCLAIMER = "Not a medical device. Values may be delayed or estimated. Never dose from this screen."

    fun build(
        snapshot: DashboardSnapshot?,
        trend: ComputedTrend?,
        now: Instant,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        windowHours: Int = 3,
        pumpConfigured: Boolean = false,
    ): DisplayModel {
        val s = snapshot ?: DashboardSnapshot()
        val ranges = s.ranges
        val current = s.current
        val stale = current == null || current.isStale(now)
        val window = GlucoseMath.window(s.history, windowHours, now)
        val zoneName = current?.let { GlucoseMath.zoneFor(it.value, ranges).name } ?: "Unknown"
        val age = current?.let { TimeFormat.elapsedWithClock(it.timestamp, now, zone) }
        val summary = if (current != null && trend != null && !stale)
            Summary.describe(s.history, current, s.iob, trend, now) ?: "" else ""
        val pump = s.pump
        val tir = GlucoseMath.timeInRange(window, ranges)

        return DisplayModel(
            glucoseText = current?.value?.toString() ?: "---",
            glucoseMmolText = current?.mmolL?.toString() ?: "---",
            glucoseValue = current?.value ?: 0,
            zone = zoneName,
            trendArrow = if (trend != null && !stale) trend.arrow else "?",
            trendText = if (trend != null && !stale) trend.description else "",
            readingAgeText = age?.elapsed ?: "",
            readingClockText = age?.clock ?: "",
            readingIsStale = stale,
            glucoseSource = s.source.name,
            summaryText = summary,
            windowHours = windowHours,
            averageText = GlucoseMath.averageBg(window)?.toString() ?: "---",
            timeInRangeText = tir?.toString() ?: "---",
            timeInRangePercent = tir ?: 0,
            chartPoints = window.map { ChartPoint(it.timestamp.epochSeconds, it.value.toDouble(), GlucoseMath.zoneFor(it.value, ranges).name) },
            chartMarkers = pump.chartEvents.filter { it.t >= now - kotlin.time.Duration.parse("${windowHours}h") }.map {
                ChartMarker(it.t.epochSeconds, it.type.name, markerLabel(it.type, it.units, it.carbs))
            },
            basalPoints = pump.basalSeries.map { ChartPoint(it.t.epochSeconds, it.rate, "") },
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
            siteAgeText = pump.lastSiteChange?.let { TimeFormat.timeSinceShort(it, now) } ?: "---",
            cgmSessionAgeText = pump.cgmSessionStart?.let { TimeFormat.timeSinceShort(it, now) } ?: "---",
            lastChargeText = pump.lastChargeTime?.let { TimeFormat.timeSinceShort(it, now) } ?: "---",
            extendedBolusText = pump.activeExtendedBolus?.let { "${fmt2(it.units)} u extended since ${TimeFormat.clock(it.timestamp, zone)}" } ?: "",
            connection = s.status.name,
            updatedText = s.updatedAt?.let { "Updated ${TimeFormat.timeSince(it, now).replaceFirstChar { c -> c.lowercase() }}" } ?: "",
            snapshotIsStale = s.updatedAt?.let { now - it > DashboardEngine.SNAPSHOT_STALE } ?: true,
            updatedEpochSeconds = s.updatedAt?.epochSeconds ?: 0L,
            disclaimer = DISCLAIMER,
        )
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
