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
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import kotlin.experimental.ExperimentalObjCName
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.native.ObjCName
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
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
    /** "26m ago" or "---": age of the Pump Data Timestamp, the pump's own time for its newest data. */
    val pumpDataText: String,
    val pumpDataLevel: String,
    /**
     * Legacy: true when the pump data is old OR the live link is down. New
     * screens use [pumpFreshness].
     */
    val pumpIsStale: Boolean,
    /**
     * Legacy: "Insulin estimated since the last pump upload · pump data from
     * 10/4 4:00 PM · not current", where "not current" follows [pumpIsStale]. New
     * screens build their lines from [pumpDataClockText], [lastUploadClockText] and the flags.
     */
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
    /** A problem only the user can fix, e.g. "Tandem sign-in needed", or "". */
    val alertText: String,
    /**
     * Legacy: "Updated 2 minutes ago" since the snapshot was rebuilt, which happens
     * on every refresh, answered or not. Not a data time; new screens use [checkedText].
     */
    val updatedText: String,
    val snapshotIsStale: Boolean,
    val updatedEpochSeconds: Long,
    /** Health-app boilerplate, always shown somewhere. */
    val disclaimer: String,

    // --- presentation flags (each mirrors a value above; nothing new is computed) ---
    /**
     * Name of the [AgeTier] for [iobText], by the age of the pump report it
     * came from ([iobAgeText]): "Fresh" (green) up to 10 minutes, "Aging"
     * (yellow) to 15, "Old" (red) after that or with no report time. IOB is
     * always the pump's own number and is never hidden for its age; this
     * colour is how a screen says how old it is.
     */
    val iobAgeTier: String = AgeTier.Old.name,
    /** "just now" / "4m ago" since the pump reported [iobText], or "" without one. */
    val iobAgeText: String = "",
    /** When the pump reported [iobText]: "9:30 PM", "10/4 9:30 PM" on another day, or "". */
    val iobClockText: String = "",
    /** Insulin remaining was projected forward from the pump's last report, as [pumpNoteText] says. */
    val insulinIsEstimated: Boolean = false,
    /**
     * Name of the trend level behind [trendArrow] ("RisingSlightly"), or "Unknown"
     * exactly when the arrow is "?". Lets each UI pick its own glyph without
     * matching arrow characters.
     */
    val trendLevel: String = TREND_UNKNOWN,
    /**
     * Pump events of the last 24 hours (the pump log's own window), newest
     * first, each at its own time. [chartMarkers] are grouped into slots for
     * drawing, so their times are slot means; a list must use these instead.
     */
    val eventLog: List<EventRow> = emptyList(),

    // --- freshness, per source (see Freshness). Each mirrors values above; nothing is recomputed. ---
    /** "Fresh" / "Delayed" / "Unavailable" for the current glucose reading, by CGM cadence. */
    val cgmFreshness: String = Freshness.UNAVAILABLE,
    /** "Fresh" / "Delayed" / "Unavailable" for the pump values, by the pump's own report time only. */
    val pumpFreshness: String = Freshness.UNAVAILABLE,
    /**
     * "Fresh" / "Delayed" / "Unavailable" for the app's last successful check of
     * Tandem, on its own schedule.
     */
    val checkFreshness: String = Freshness.UNAVAILABLE,
    /** The Pump Data Timestamp, the pump's own time for its newest data: "9:30 PM", "10/4 9:30 PM" on another day, or "". */
    val pumpDataClockText: String = "",
    /** No event in the pump log: the values' own time is unknown, only the upload's. */
    val pumpDataTimeIsUpload: Boolean = false,
    /** When the pump last uploaded to Tandem: "9:32 PM", "10/4 9:32 PM", or "". */
    val lastUploadClockText: String = "",
    /**
     * "just now", "1 minute ago", "5 minutes ago", "2 hours ago" since the
     * app's last successful check of Tandem, in whole units, or "" before one.
     * Screen-reader text and the "Not checked yet" state use it; the line at
     * the top of Home shows [pumpDataWords].
     */
    val checkedText: String = "",
    /** Name of the [AgeTier] for [checkedText], by the same whole minutes. */
    val checkAgeTier: String = AgeTier.Old.name,
    /**
     * When that check was, in epoch milliseconds, or 0 before one. Lets an
     * app redraw exactly when [checkedText]'s minute changes, rather than on
     * a minute timer that started at some other time.
     */
    val checkedEpochMillis: Long = 0L,
    /** The Pump Data Received time: "9:41 PM", "10/4 9:41 PM" on another day, or "". */
    val checkedClockText: String = "",
    /**
     * "just now", "1 minute ago", "5 minutes ago", "2 hours ago" since the pump
     * data on screen (the same time as [pumpDataText]), in whole units, or ""
     * without pump data. The line at the top of Home reads "Pump data " plus this.
     */
    val pumpDataWords: String = "",
    /** Name of the [AgeTier] for [pumpDataWords], by the same whole minutes (the IOB rule): the top line's colour. */
    val pumpDataAgeTier: String = AgeTier.Old.name,
    /**
     * When the pump data on screen is from, in epoch milliseconds, or 0 without
     * it. Lets an app redraw exactly when [pumpDataWords]' minute changes.
     */
    val pumpDataEpochMillis: Long = 0L,
    /** "just now" / "2m ago" since Dexcom Share last answered, or "" (no Dexcom, or not checked yet). */
    val cgmCheckedText: String = "",
    /** Dexcom Share is set up: glucose comes from it while its readings are current. */
    val cgmConfigured: Boolean = false,
    /** "just now" / "2m ago" since Tandem last answered, or "". */
    val pumpCheckedText: String = "",
    /**
     * Insulin remaining is a calculation (cartridge fill minus delivery logged
     * since, then projected forward at the basal rate), floored at zero and
     * rounded to 0.1 u, and it came out as 0.0. Not a reading of an empty
     * cartridge: PumpDash never receives one.
     */
    val insulinAtFloor: Boolean = false,
    /** The calculation is above zero but under 0.5 u, which [insulinText] rounds to "0 u". */
    val insulinRoundsToZero: Boolean = false,
    /** The pump has reported since local midnight, so [carbsText] covers today; otherwise today is unknown, not zero. */
    val carbsCoverToday: Boolean = false,
    /** Hours of the last 24 covered by glucose readings (5-minute samples), 0 to 24. */
    val statsCoverageHours: Int = 0,
    /** Day of [lastBolusText]'s time: "Today", "Yesterday", "8/16", or "". The pump log covers a week. */
    val lastBolusDayText: String = "",
    /**
     * Whole minutes from [pumpDataText]'s time to the same moment the text was
     * made, or -1 with no pump data. Lets a screen colour the age without
     * re-reading the clock, so the colour and the words always agree.
     */
    val pumpDataAgeMinutes: Int = -1,
    /** The upload interval the limits use, in whole minutes (about 5, or about 60), or 0 while still learning. */
    val pumpUploadCadenceMinutes: Int = 0,
    /** "around every 5 minutes", "about once an hour" or "on a schedule PumpDash is still learning", for "The pump uploads ..." lines. */
    val pumpUploadCadenceText: String = "around every 5 minutes",
    /** Name of the [UploadMode]: "Learning", "FiveMinute" or "Hourly". */
    val pumpUploadMode: String = UploadMode.FiveMinute.name,
    /**
     * The pump uploads about once an hour, so new data arrives hourly. The
     * apps suggest linking Sugarmate to Tandem Source, which makes it upload
     * about every 5 minutes. Never set in Demo Mode.
     */
    val pumpUploadsHourly: Boolean = false,
    /**
     * Tandem has missed more than two uploads in a row (no new upload for 17
     * minutes at 5-minute uploads), whether its checks fail or find nothing
     * new. Every value on screen is last known. The apps do not show it as a
     * message; the pump data's age turns red instead.
     */
    val tandemUpdatesMissed: Boolean = false,
    /** "1h ago" since [lastBolusText]'s time, or "". */
    val lastBolusAgeText: String = "",

    // --- consumable countdowns: the other side of [siteAgeText] and
    // [cgmSessionAgeText], so a screen can switch between "since" and "until"
    // without a rebuild. Measured from the same pump-log times. ---
    /** "1d 6h left", "due now", "3h overdue", or "---": next site change, [siteChangeDays] after the last. */
    val siteDueText: String = "---",
    /** "Ok" until the site change is due, "Warn" from then on. */
    val siteDueLevel: String = StatusLevel.Ok.name,
    /** When the site change is due: "9:30 PM" today, "10/17 9:30 PM" on another day, or "". */
    val siteDueClockText: String = "",
    /** "7d left", "due now", "2h overdue", or "---": end of the sensor's life, [sensorDays] after its session started. */
    val sensorDueText: String = "---",
    /** "Ok" until the sensor is due, "Warn" from then on. */
    val sensorDueLevel: String = StatusLevel.Ok.name,
    /** When the sensor is due, as [siteDueClockText]. */
    val sensorDueClockText: String = "",
    /** Days between site changes that [siteDueText] counts to (the app's setting). */
    val siteChangeDays: Int = DisplayModelBuilder.DEFAULT_SITE_CHANGE_DAYS,
    /** Days of sensor life that [sensorDueText] counts to (the app's setting). */
    val sensorDays: Int = DisplayModelBuilder.DEFAULT_SENSOR_DAYS,

    // --- mmol/L variants, parallel to the mg/dL fields above so the UI can
    // switch units instantly without a rebuild. Empty / "---" with no value.
    // Every glucose number a screen shows has a variant here, so a mmol user
    // never sees a stray mg/dL figure. ---
    /** The current reading in mmol/L as a number, for a numeric transition; 0 with no reading. */
    val glucoseMmolValue: Double = 0.0,
    /** "+0.3 mmol/L" against the previous sample, or "". */
    val deltaMmolText: String = "",
    /** 24-hour average in mmol/L, or "---". */
    val averageMmolText: String = "---",
    /** "3.9–10.0" target band in mmol/L, for the time-in-range subtitle. */
    val rangeMmolText: String = "",
    /** [summaryText] with its glucose change rendered in mmol/L, or "". */
    val summaryMmolText: String = "",
    /** Threshold lines in mmol/L, for a mmol chart axis. */
    val lowLineMmol: Double = 0.0,
    val highLineMmol: Double = 0.0,
    val urgentLowLineMmol: Double = 0.0,
    val urgentHighLineMmol: Double = 0.0,
    // --- The glucose lane's vertical range, the same on every platform: 40–300
    // mg/dL, widened so every reading in the window sits inside the plot rather
    // than on or past its edge (ChartData.glucoseYRange). A raised top carries its
    // own label at chartTopTick; 0 means the top is the usual one. ---
    val chartFloor: Double = ChartData.Y_FLOOR,
    val chartTop: Double = ChartData.Y_TOP,
    val chartTopTick: Double = 0.0,
    /** The same range in mmol/L. */
    val chartFloorMmol: Double = 2.2,
    val chartTopMmol: Double = 16.7,
    val chartTopTickMmol: Double = 0.0,

    // --- Demo Mode ---
    /**
     * Every value in this model is Demo Mode's sample data (DemoScenario), not
     * a reading from Tandem. A screen showing a model with this set
     * must say DEMO prominently.
     */
    val isDemo: Boolean = false,

    /** The pump's current basal rate is 0 u/h (suspended, or Control-IQ stopped basal). */
    val basalIsZero: Boolean = false,
) {
    companion object {
        const val TREND_UNKNOWN = "Unknown"
    }
}

/** Swift sees [zone] as `zoneName`, as on [DisplayModel]. [valueMmol] is the same reading in mmol/L. */
data class ChartPoint(
    val epochSeconds: Long,
    val value: Double,
    @ObjCName("zoneName") val zone: String,
    val segment: Int = 0,
    val valueMmol: Double = 0.0,
)

/**
 * One pump event for a chronological list. [type] is the ChartEventType name;
 * [timeText] is "8:05 AM"; [dayText] is "Today", "Yesterday" or "8/16";
 * [unitsText] is "3 u" or ""; [carbsText] is "30 g" or "".
 */
data class EventRow(
    val epochSeconds: Long,
    val type: String,
    val timeText: String,
    val dayText: String,
    val unitsText: String,
    val carbsText: String,
)

/** [fan] is the marker's place in its slot, centred on 0: -0.5 and 0.5 for a pair. Multiply by a glyph width. */
data class ChartMarker(val epochSeconds: Long, val type: String, val label: String, val fan: Double = 0.0)

object DisplayModelBuilder {
    /** Fills "The pump uploads ..." while the upload rhythm is still being learned. */
    const val LEARNING_CADENCE_TEXT = "on a schedule PumpDash is still learning"

    const val DISCLAIMER = "Not a medical device. Values may be delayed or estimated. Never dose from this screen."

    /** Site-change interval when the app has not set one: the usual three days. */
    const val DEFAULT_SITE_CHANGE_DAYS = 3

    /** Sensor life when the app has not set one: ten days, as a Dexcom G6 or G7. */
    const val DEFAULT_SENSOR_DAYS = 10

    fun build(
        snapshot: DashboardSnapshot?,
        trend: ComputedTrend?,
        now: Instant,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        windowHours: Int = 3,
        pumpConfigured: Boolean = false,
        alert: String = "",
        /** When Tandem last answered a check, or null. */
        pumpCheckedAt: Instant? = null,
        /** When Dexcom Share last answered a check, or null. */
        cgmCheckedAt: Instant? = null,
        /** Dexcom Share is set up. */
        cgmConfigured: Boolean = false,
        /** The upload interval the limits use ([UploadMode.displayInterval]); null is 5 minutes. */
        pumpCadence: Duration? = null,
        /** What the app has learned about the pump's uploads; FiveMinute unless told otherwise. */
        pumpUploadMode: UploadMode = UploadMode.FiveMinute,
        /** Days between site changes, for the site countdown (the app's setting). */
        siteChangeDays: Int = DEFAULT_SITE_CHANGE_DAYS,
        /** Days of sensor life, for the sensor countdown (the app's setting). */
        sensorDays: Int = DEFAULT_SENSOR_DAYS,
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
        val previous = current?.let { Trend.previousReading(s.history, it) }
        val delta = if (current != null && previous != null && current.timestamp - previous.timestamp <= 15.minutes)
            current.value - previous.value else null
        val pump = s.pump
        val tir = GlucoseMath.timeInRange(day, ranges)
        // The Pump Data Timestamp, the pump's own time for its newest data: every pump
        // data age, the staleness and the end of the chart's basal line count from it.
        val dataTime = GlucoseMath.pumpDataTime(pump)
        val pumpStale = GlucoseMath.isPumpDataStale(pump, connected, now, pumpCadence)
        // How old the IOB on screen is. The pump logs its IOB every 10 minutes while it
        // is above 0, only hourly once it is 0, and logs a fresh report the moment it
        // rises from 0 (a bolus, or Control-IQ's basal; every rise in a week of logs came
        // as its own report). So a report of 0 with no bolus since is still true while
        // the pump data is current: its age is the Pump Data Timestamp's. Otherwise it is
        // the report's own time. The number is always the pump's own, never estimated.
        val iobHeldAtZero = s.iob == 0.0 && pump.dataTime != null &&
            (s.lastBolus?.timestamp?.let { it <= pump.dataTime } ?: true)
        val iobTime = if (iobHeldAtZero) dataTime ?: pump.dataTime else pump.dataTime
        // Each source judged on its own cadence; the pump never by the CGM link. With no
        // event in the log at all the values' own time is unknown, so never fresh.
        val pumpFresh = Freshness.pump(pump.latestEventTime ?: pump.dataTime, pump.lastUploadTime, now, pumpCadence)
        // The check line is Tandem's last successful check, on its own schedule.
        val checkedAt = pumpCheckedAt
        val checkLimit = Freshness.pumpCheckDelayedAfter(pumpCadence)
        // More than two Tandem uploads missed in a row.
        val tandemMissed = pumpConfigured &&
            Freshness.tandemUploadsMissed(pump.lastUploadTime ?: pump.dataTime, now, pumpCadence)
        // The sentence names IOB only from current pump data, and says it is an estimate.
        val summaryIob = if (pumpFresh == Freshness.FRESH) s.iob else null
        val summary = if (current != null && trend != null && !dim)
            Summary.describe(s.history, current, summaryIob, trend, now) ?: "" else ""
        val summaryMmol = if (current != null && trend != null && !dim)
            Summary.describe(s.history, current, summaryIob, trend, now, mmol = true) ?: "" else ""

        val (domainStart, domainEnd) = ChartData.xDomain(window.lastOrNull()?.timestamp, now, windowHours)
        val xMax = maxOf(now, window.lastOrNull()?.timestamp ?: now)
        val basal = ChartData.basalRows(pump.basalSeries, domainStart, ChartData.basalEnd(pump.basalSeries, dataTime, xMax))
        val slotGroup = (windowHours.hours.inWholeMilliseconds * ChartData.EVENT_SLOT_FRACTION).toLong().milliseconds
        val slots = ChartData.eventSlots(pump.chartEvents.filter { it.t >= domainStart && it.t <= xMax }, slotGroup)
        val rows = ChartData.glucoseRows(window)
        val yRange = ChartData.glucoseYRange(rows.map { it.value })
        val yRangeMmol = mmolYRange(yRange)
        val siteDue = pump.lastSiteChange?.let { it + siteChangeDays.days }
        val sensorDue = pump.cgmSessionStart?.let { it + sensorDays.days }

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
            chartPoints = rows.map {
                ChartPoint(it.time.epochSeconds, it.value.toDouble(), GlucoseMath.zoneFor(it.value, ranges).name, it.segment, mmol(it.value))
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
            basalIsZero = pump.currentBasalRate?.let { it <= 0.0 } ?: false,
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
            lastUploadLevel = pump.lastUploadTime?.let { GlucoseMath.uploadLevel(it, now, pumpCadence).name } ?: StatusLevel.Ok.name,
            pumpDataText = dataTime?.let { TimeFormat.timeSinceShort(it, now) } ?: "---",
            pumpDataLevel = dataTime?.let { GlucoseMath.uploadLevel(it, now, pumpCadence).name } ?: StatusLevel.Ok.name,
            pumpIsStale = pumpStale && dataTime != null,
            pumpNoteText = pumpNote(pump.insulinEstimated, dataTime, pumpStale, zone),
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
            iobAgeTier = Freshness.ageTier(iobTime, now).name,
            iobAgeText = iobTime?.let { TimeFormat.timeSinceShort(it, now) } ?: "",
            iobClockText = iobTime?.let { clockOrDate(it, now, zone) } ?: "",
            insulinIsEstimated = pump.insulinEstimated,
            trendLevel = if (trend != null && !readingStale) trend.level.name else DisplayModel.TREND_UNKNOWN,
            eventLog = pump.chartEvents.sortedByDescending { it.t }.map { e ->
                EventRow(
                    epochSeconds = e.t.epochSeconds,
                    type = e.type.name,
                    timeText = TimeFormat.clock(e.t, zone),
                    dayText = dayLabel(e.t, now, zone),
                    unitsText = e.units?.let { "${fmt2(it)} u" } ?: "",
                    carbsText = e.carbs?.let { "$it g" } ?: "",
                )
            },
            cgmFreshness = Freshness.cgm(current?.timestamp, connected, now),
            pumpFreshness = pumpFresh,
            checkFreshness = Freshness.check(checkedAt, checkLimit, now),
            pumpDataClockText = dataTime?.let { clockOrDate(it, now, zone) } ?: "",
            pumpDataTimeIsUpload = pump.latestEventTime == null && pump.dataTime == null && pump.lastUploadTime != null,
            lastUploadClockText = pump.lastUploadTime?.let { clockOrDate(it, now, zone) } ?: "",
            checkedText = checkedAt?.let { TimeFormat.timeSinceWords(it, now) } ?: "",
            checkAgeTier = Freshness.ageTier(checkedAt, now).name,
            checkedEpochMillis = checkedAt?.toEpochMilliseconds() ?: 0L,
            checkedClockText = checkedAt?.let { clockOrDate(it, now, zone) } ?: "",
            pumpDataWords = dataTime?.let { TimeFormat.timeSinceWords(it, now) } ?: "",
            pumpDataAgeTier = Freshness.ageTier(dataTime, now).name,
            pumpDataEpochMillis = dataTime?.toEpochMilliseconds() ?: 0L,
            pumpCheckedText = pumpCheckedAt?.let { TimeFormat.timeSinceShort(it, now) } ?: "",
            cgmCheckedText = cgmCheckedAt?.let { TimeFormat.timeSinceShort(it, now) } ?: "",
            cgmConfigured = cgmConfigured,
            insulinAtFloor = pump.insulinRemaining == 0.0,
            insulinRoundsToZero = pump.insulinRemaining?.let { it > 0.0 && it.roundToInt() == 0 } ?: false,
            carbsCoverToday = s.dailyCarbs != null && pump.dataTime?.let { sameDay(it, now, zone) } == true,
            statsCoverageHours = minOf(24, day.size * 5 / 60),
            lastBolusDayText = s.lastBolus?.let { dayLabel(it.timestamp, now, zone) } ?: "",
            pumpDataAgeMinutes = dataTime?.let { maxOf(0L, (now - it).inWholeMinutes).toInt() } ?: -1,
            pumpUploadCadenceMinutes = if (pumpUploadMode == UploadMode.Learning) 0
                else pumpCadence?.let { maxOf(1L, (it.inWholeSeconds + 30) / 60).toInt() } ?: 0,
            pumpUploadCadenceText = if (pumpUploadMode == UploadMode.Learning) LEARNING_CADENCE_TEXT
                else GlucoseMath.uploadCadenceText(pumpCadence),
            pumpUploadMode = pumpUploadMode.name,
            pumpUploadsHourly = pumpUploadMode == UploadMode.Hourly,
            tandemUpdatesMissed = tandemMissed,
            lastBolusAgeText = s.lastBolus?.let { TimeFormat.timeSinceShort(it.timestamp, now) } ?: "",
            siteDueText = siteDue?.let { TimeFormat.timeUntilShort(it, now) } ?: "---",
            siteDueLevel = dueLevel(siteDue, now).name,
            siteDueClockText = siteDue?.let { clockOrDate(it, now, zone) } ?: "",
            sensorDueText = sensorDue?.let { TimeFormat.timeUntilShort(it, now) } ?: "---",
            sensorDueLevel = dueLevel(sensorDue, now).name,
            sensorDueClockText = sensorDue?.let { clockOrDate(it, now, zone) } ?: "",
            siteChangeDays = siteChangeDays,
            sensorDays = sensorDays,
            glucoseMmolValue = current?.let { mmol(it.value) } ?: 0.0,
            deltaMmolText = if (delta != null && !readingStale) {
                val dm = mmol(delta)
                "${if (dm > 0) "+" else ""}$dm mmol/L"
            } else "",
            averageMmolText = GlucoseMath.averageBg(day)?.let { mmolText(it) } ?: "---",
            rangeMmolText = "${mmolText(ranges.low)}–${mmolText(ranges.high)}",
            summaryMmolText = summaryMmol,
            lowLineMmol = mmol(ranges.low),
            highLineMmol = mmol(ranges.high),
            urgentLowLineMmol = mmol(ranges.urgentLow),
            urgentHighLineMmol = mmol(ranges.urgentHigh),
            chartFloor = yRange.floor,
            chartTop = yRange.top,
            chartTopTick = yRange.topTick,
            chartFloorMmol = yRangeMmol.floor,
            chartTopMmol = yRangeMmol.top,
            chartTopTickMmol = yRangeMmol.topTick,
        )
    }

    private const val MMOL_PER_MGDL = 0.0555

    /** mg/dL → mmol/L, rounded to 0.1. */
    fun mmol(mgdl: Double): Double = (mgdl * MMOL_PER_MGDL * 10).roundToInt() / 10.0
    fun mmol(mgdl: Int): Double = mmol(mgdl.toDouble())
    fun mmolText(mgdl: Int): String = mmol(mgdl).toString()

    /** Labels above the usual mmol/L top fall on whole multiples of this. */
    private const val MMOL_TOP_TICK_STEP = 2.0

    /**
     * [r] in mmol/L. The floor rounds down and the top up to 0.1, so a reading inside
     * the mg/dL range is inside this one too; a raised top is labelled on the highest
     * whole even number under it, when that is above the usual top's 16.7.
     */
    fun mmolYRange(r: ChartData.YRange): ChartData.YRange {
        val bottom = floor(r.floor * MMOL_PER_MGDL * 10 + 1e-9) / 10.0
        val ceiling = ceil(r.top * MMOL_PER_MGDL * 10 - 1e-9) / 10.0
        val tick = floor(ceiling / MMOL_TOP_TICK_STEP) * MMOL_TOP_TICK_STEP
        return ChartData.YRange(bottom, ceiling, if (tick > mmol(ChartData.Y_TOP)) tick else 0.0)
    }

    /** Warn once a consumable's change is due (from the minute [TimeFormat.timeUntilShort] says "due now"). */
    private fun dueLevel(due: Instant?, now: Instant): StatusLevel =
        if (due != null && (due - now).inWholeMinutes <= 0) StatusLevel.Warn else StatusLevel.Ok

    /** "9:30 PM" on the same day as [now], else "10/4 9:30 PM", in the phone's time zone. */
    private fun clockOrDate(t: Instant, now: Instant, zone: TimeZone): String =
        if (sameDay(t, now, zone)) TimeFormat.clock(t, zone) else TimeFormat.full(t, zone)

    private fun sameDay(t: Instant, now: Instant, zone: TimeZone): Boolean =
        t.toLocalDateTime(zone).date == now.toLocalDateTime(zone).date

    /** "Today", "Yesterday", or "8/16", in the phone's time zone. */
    private fun dayLabel(t: Instant, now: Instant, zone: TimeZone): String {
        val day = t.toLocalDateTime(zone).date
        val today = now.toLocalDateTime(zone).date
        return when (day) {
            today -> "Today"
            today.minus(1, DateTimeUnit.DAY) -> "Yesterday"
            else -> "${day.monthNumber}/${day.day}"
        }
    }

    /** Where the pump numbers come from, said once under the pump values. */
    private fun pumpNote(insulinEstimated: Boolean, dataTime: Instant?, stale: Boolean, zone: TimeZone): String {
        val what = if (insulinEstimated) "Insulin estimated since the last pump upload" else null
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
