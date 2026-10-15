package com.pumpdash.core.demo

import com.pumpdash.core.dashboard.DisplayModel
import com.pumpdash.core.dashboard.DisplayModelBuilder
import com.pumpdash.core.dashboard.UploadMode
import com.pumpdash.core.math.GlucoseMath
import com.pumpdash.core.math.Trend
import com.pumpdash.core.model.BasalPoint
import com.pumpdash.core.model.BolusEvent
import com.pumpdash.core.model.BolusType
import com.pumpdash.core.model.ChartEventMarker
import com.pumpdash.core.model.ChartEventType
import com.pumpdash.core.model.ConnectionStatus
import com.pumpdash.core.model.ControlIqState
import com.pumpdash.core.model.DashboardSnapshot
import com.pumpdash.core.model.GlucoseReading
import com.pumpdash.core.model.GlucoseSource
import com.pumpdash.core.model.PumpStatus
import com.pumpdash.core.model.UserMode
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Demo Mode's dashboard: a made-up but plausible day on a pump with a CGM,
 * so the app can be explored or shown with no account connected.
 *
 * Everything is a pure function of the clock and the time zone. The same
 * moment always gives the same values, the past never changes under the
 * user, and a new reading appears every five minutes the way a real one
 * would. Nothing here touches the network, the Keychain/Keystore or the
 * snapshot file: [com.pumpdash.core.dashboard.PumpDashStack] shows this in
 * place of the real dashboard only while Demo Mode is on, and leaves the real
 * data untouched underneath.
 *
 * None of it is anyone's data. Every [DisplayModel] built here carries
 * `isDemo = true` and a footer that says so, and each app puts DEMO on every
 * screen while the mode is on.
 */
object DemoScenario {

    /** Footer while Demo Mode is on, in place of the usual disclaimer. */
    const val DISCLAIMER: String =
        "Demo Mode: every value on this screen is sample data, not a real reading. " + DisplayModelBuilder.DISCLAIMER

    /**
     * The dashboard as Demo Mode shows it at [now], over [windowHours] of chart,
     * with the site and sensor countdowns run to the app's [siteChangeDays] and [sensorDays].
     */
    fun display(
        now: Instant,
        zone: TimeZone,
        windowHours: Int,
        siteChangeDays: Int = DisplayModelBuilder.DEFAULT_SITE_CHANGE_DAYS,
        sensorDays: Int = DisplayModelBuilder.DEFAULT_SENSOR_DAYS,
    ): DisplayModel {
        val s = snapshot(now, zone)
        val checked = s.current?.let { minOf(now, it.timestamp + CHECK_AFTER_READING) }
        return DisplayModelBuilder.build(
            snapshot = s,
            trend = Trend.compute(s.history, s.current),
            now = now,
            zone = zone,
            windowHours = windowHours,
            pumpConfigured = true,
            alert = "",
            pumpCheckedAt = checked,
            // Uploads every 5 minutes, as with Sugarmate linked: never the hourly suggestion.
            pumpCadence = UPLOAD_EVERY,
            pumpUploadMode = UploadMode.FiveMinute,
            siteChangeDays = siteChangeDays,
            sensorDays = sensorDays,
        ).copy(isDemo = true, disclaimer = DISCLAIMER)
    }

    /** The sample snapshot at [now]: 25 hours of readings and the pump as of its last 5-minute upload. */
    fun snapshot(now: Instant, zone: TimeZone): DashboardSnapshot {
        val history = readings(now, zone)
        val upload = lastUpload(now)
        val dataTime = upload - REPORT_BEFORE_UPLOAD
        val today = now.toLocalDateTime(zone).date

        // The pump only knows what it had logged by its last report.
        val known = (3 downTo 0).flatMap { boluses(today.minus(it, DateTimeUnit.DAY), zone) }
            .filter { it.at <= dataTime }
            .sortedBy { it.at }
        val site = lastOn(dataTime, zone, every = SITE_EVERY_DAYS, phase = SITE_PHASE, at = SITE_TIME)
        val sensor = lastOn(dataTime, zone, every = SENSOR_EVERY_DAYS, phase = SENSOR_PHASE, at = SENSOR_TIME)
        val charged = lastOn(dataTime, zone, every = CHARGE_EVERY_DAYS, phase = 1, at = CHARGE_TIME)

        val eventsFrom = now - 24.hours
        val markers = buildList {
            known.filter { it.at >= eventsFrom }.forEach { b ->
                add(
                    ChartEventMarker(
                        t = b.at,
                        type = if (b.auto) ChartEventType.AutoCorrection else ChartEventType.Food,
                        units = b.units,
                        carbs = b.carbs,
                    ),
                )
            }
            if (site >= eventsFrom) add(ChartEventMarker(t = site, type = ChartEventType.SiteChange))
        }.sortedBy { it.t }

        val basal = basalSeries(now - GlucoseMath.HISTORY_KEEP, dataTime, zone)
        val delivered = known.filter { it.at >= site }.sumOf { it.units } + basalUnits(site, dataTime, zone)
        val hoursCharged = (dataTime - charged).inWholeMinutes / 60.0

        val pump = PumpStatus(
            batteryPercent = (100 - BATTERY_PER_HOUR * hoursCharged).roundToInt().coerceIn(10, 100),
            insulinRemaining = round1((RESERVOIR_FILL - delivered).coerceAtLeast(0.0)),
            lastChargeTime = charged,
            lastSiteChange = site,
            lastUploadTime = upload,
            activeExtendedBolus = null,
            dataTime = dataTime,
            // Reported a few minutes ago, so shown as the pump said: no estimate.
            insulinEstimated = false,
            highThreshold = HIGH,
            lowThreshold = LOW,
            siteChangeDays = SITE_EVERY_DAYS,
            userMode = if (localHour(dataTime, zone).let { it >= 22.0 || it < 7.0 }) UserMode.Sleep else UserMode.Standard,
            controlIq = ControlIqState.On,
            currentBasalRate = basalAt(dataTime, zone),
            cgmSessionStart = sensor,
            chartEvents = markers,
            basalSeries = basal,
        )

        val last = known.lastOrNull()
        val iob = known.sumOf { b -> b.units * insulinLeft((now - b.at).inWholeMinutes.toDouble()) } + BASAL_IOB
        val carbsToday = known.filter { it.at.toLocalDateTime(zone).date == today }.sumOf { it.carbs ?: 0 }

        return DashboardSnapshot(
            current = history.lastOrNull(),
            history = history,
            source = GlucoseSource.Cgm,
            pump = pump,
            lastBolus = last?.let { BolusEvent(if (it.auto) BolusType.Automatic else BolusType.Standard, it.units, it.carbs, it.at) },
            iob = round2(iob),
            dailyCarbs = carbsToday,
            status = ConnectionStatus.Connected,
            updatedAt = now,
        )
    }

    // --- glucose ---------------------------------------------------------------------------

    /** One reading every five minutes, oldest first, the newest at or before [now]. */
    internal fun readings(now: Instant, zone: TimeZone): List<GlucoseReading> {
        val step = READING_STEP.inWholeSeconds
        val offset = READING_OFFSET.inWholeSeconds
        val newest = (now.epochSeconds - offset).floorDiv(step)
        val count = (GlucoseMath.HISTORY_KEEP.inWholeSeconds / step).toInt()
        return (count - 1 downTo 0).map { back ->
            val slot = newest - back
            val t = Instant.fromEpochSeconds(slot * step + offset)
            GlucoseReading(value = glucoseAt(t, slot, zone), timestamp = t, source = GlucoseSource.Cgm)
        }
    }

    /**
     * A day's shape: a dawn rise, a rise after each meal that settles over
     * about three hours, a dip toward the low line mid-afternoon, and a
     * little sensor noise. Meal sizes vary from day to day.
     */
    private fun glucoseAt(t: Instant, slot: Long, zone: TimeZone): Int {
        val local = t.toLocalDateTime(zone)
        val h = local.hour + local.minute / 60.0 + local.second / 3600.0
        var g = BASELINE
        g += DAWN_RISE * bump(h, 5.75, 1.4)
        g -= AFTERNOON_DIP * bump(h, 15.4, 0.55)
        for (day in listOf(local.date.minus(1, DateTimeUnit.DAY), local.date)) {
            for (meal in meals(day, zone)) {
                g += meal.rise * absorbed((t - meal.at).inWholeSeconds / 3600.0)
            }
        }
        g += (unit(slot) - 0.5) * 2 * NOISE
        return g.roundToInt().coerceIn(40, 400)
    }

    /** Meal effect [hours] after eating: peaks a little under an hour in, mostly gone by four. */
    private fun absorbed(hours: Double): Double =
        if (hours <= 0.0) 0.0 else (hours / MEAL_PEAK_HOURS) * exp(1 - hours / MEAL_PEAK_HOURS)

    private fun bump(h: Double, centre: Double, width: Double): Double {
        val x = (h - centre) / width
        return exp(-x * x)
    }

    // --- meals and boluses --------------------------------------------------------------------

    private data class Meal(val at: Instant, val carbs: Int, val rise: Double)

    private data class Bolus(val at: Instant, val units: Double, val carbs: Int?, val auto: Boolean)

    private data class MealPlan(val time: LocalTime, val carbs: Int, val rise: Double)

    private val PLAN = listOf(
        MealPlan(LocalTime(7, 30), carbs = 40, rise = 68.0),
        MealPlan(LocalTime(12, 30), carbs = 55, rise = 50.0),
        MealPlan(LocalTime(18, 45), carbs = 70, rise = 95.0),
    )

    /** The day's meals, each a little bigger or smaller than the plan (the same every time for that date). */
    private fun meals(day: LocalDate, zone: TimeZone): List<Meal> = PLAN.mapIndexed { i, p ->
        val scale = 0.85 + 0.3 * unit(day.toEpochDays() * 7 + i)
        Meal(
            at = LocalDateTime(day, p.time).toInstant(zone),
            carbs = ((p.carbs * scale) / 5).roundToInt() * 5,
            rise = p.rise * scale,
        )
    }

    /** A meal bolus five minutes before each meal at 1 u per 10 g, and Control-IQ's automatic corrections. */
    private fun boluses(day: LocalDate, zone: TimeZone): List<Bolus> {
        val meals = meals(day, zone)
        val food = meals.map { m -> Bolus(m.at - 5.minutes, round05(m.carbs / CARB_RATIO), m.carbs, auto = false) }
        val auto = listOf(
            Bolus(meals[0].at + 95.minutes, 0.45, null, auto = true),
            Bolus(meals[2].at + 85.minutes, round05(0.6 + 0.5 * (meals[2].rise / PLAN[2].rise)), null, auto = true),
        )
        return (food + auto).sortedBy { it.at }
    }

    /** Fraction of a bolus still active [minutes] after it, over a five-hour action time. */
    private fun insulinLeft(minutes: Double): Double = when {
        minutes <= 0.0 -> 1.0
        minutes >= INSULIN_ACTION_MINUTES -> 0.0
        else -> 0.5 * (1 + cos(PI * minutes / INSULIN_ACTION_MINUTES))
    }

    // --- basal ---------------------------------------------------------------------------------

    /**
     * The profile's hourly rates, with Control-IQ stopping basal ahead of the
     * afternoon dip and raising it after dinner, as it would.
     */
    private fun basalAt(t: Instant, zone: TimeZone): Double {
        val h = localHour(t, zone)
        return when {
            h >= 15.0 && h < 15.75 -> 0.0
            h >= 19.5 && h < 21.0 -> 1.6
            h < 4.0 -> 0.75
            h < 8.0 -> 0.95
            h < 12.0 -> 0.85
            h < 17.0 -> 0.8
            h < 21.0 -> 0.9
            else -> 0.75
        }
    }

    /** Rate changes from [from] to [to], one point per change, on quarter-hour steps. */
    private fun basalSeries(from: Instant, to: Instant, zone: TimeZone): List<BasalPoint> {
        val step = BASAL_STEP.inWholeSeconds
        var t = Instant.fromEpochSeconds(from.epochSeconds.floorDiv(step) * step)
        val points = ArrayList<BasalPoint>()
        while (t <= to) {
            val rate = basalAt(t, zone)
            if (points.lastOrNull()?.rate != rate) points += BasalPoint(t, rate)
            t += BASAL_STEP
        }
        return points
    }

    /** Basal insulin delivered from [from] to [to], u. */
    private fun basalUnits(from: Instant, to: Instant, zone: TimeZone): Double {
        var t = from
        var units = 0.0
        while (t < to) {
            val next = minOf(to, t + BASAL_STEP)
            units += basalAt(t, zone) * (next - t).inWholeSeconds / 3600.0
            t = next
        }
        return units
    }

    // --- devices -------------------------------------------------------------------------------

    /** The pump uploads every 5 minutes, a couple of minutes past each 5-minute mark. */
    private fun lastUpload(now: Instant): Instant {
        val offset = UPLOAD_OFFSET.inWholeSeconds
        val every = UPLOAD_EVERY.inWholeSeconds
        return Instant.fromEpochSeconds((now.epochSeconds - offset).floorDiv(every) * every + offset)
    }

    /**
     * The newest [at] o'clock at or before [t] on a day whose epoch-day number
     * is [phase] modulo [every]: a site change every three days, a sensor every ten.
     */
    private fun lastOn(t: Instant, zone: TimeZone, every: Int, phase: Int, at: LocalTime): Instant {
        val today = t.toLocalDateTime(zone).date
        for (back in 0..every) {
            val day = today.minus(back, DateTimeUnit.DAY)
            if (day.toEpochDays().mod(every.toLong()) != phase.toLong()) continue
            val moment = LocalDateTime(day, at).toInstant(zone)
            if (moment <= t) return moment
        }
        // Only reached when the matching day's moment is still ahead today: go one cycle back.
        val day = today.minus(every, DateTimeUnit.DAY)
        return LocalDateTime(day, at).toInstant(zone)
    }

    private fun localHour(t: Instant, zone: TimeZone): Double {
        val l = t.toLocalDateTime(zone)
        return l.hour + l.minute / 60.0
    }

    // --- numbers -------------------------------------------------------------------------------

    /** A fixed, evenly spread number in [0, 1) for [seed] (SplitMix64). */
    private fun unit(seed: Long): Double {
        var z = seed + 0x9E3779B97F4A7C15uL.toLong()
        z = (z xor (z ushr 30)) * 0xBF58476D1CE4E5B9uL.toLong()
        z = (z xor (z ushr 27)) * 0x94D049BB133111EBuL.toLong()
        z = z xor (z ushr 31)
        return (z ushr 11).toDouble() / (1L shl 53).toDouble()
    }

    private fun round05(v: Double): Double = (v * 20).roundToInt() / 20.0
    private fun round1(v: Double): Double = (v * 10).roundToInt() / 10.0
    private fun round2(v: Double): Double = (v * 100).roundToInt() / 100.0

    private val READING_STEP = 5.minutes
    /** Readings land 90 seconds into each five-minute slot, as a sensor's rarely fall on the minute. */
    private val READING_OFFSET = 90.seconds
    /** The app's check answers shortly after each reading. */
    private val CHECK_AFTER_READING = 20.seconds
    private val UPLOAD_EVERY = 5.minutes
    private val UPLOAD_OFFSET = 2.minutes
    private val REPORT_BEFORE_UPLOAD = 150.seconds
    private val BASAL_STEP = 15.minutes

    private const val BASELINE = 112.0
    private const val DAWN_RISE = 24.0
    private const val AFTERNOON_DIP = 60.0
    private const val NOISE = 3.0
    private const val MEAL_PEAK_HOURS = 0.9

    private const val HIGH = 180
    private const val LOW = 70
    private const val CARB_RATIO = 10.0
    private const val INSULIN_ACTION_MINUTES = 300.0
    /** Control-IQ's basal adjustments keep a little insulin on board at all times. */
    private const val BASAL_IOB = 0.3

    private const val RESERVOIR_FILL = 200.0
    /** Charged every other morning; never below about 30%, so the battery stays out of the warning tier. */
    private const val CHARGE_EVERY_DAYS = 2
    private const val BATTERY_PER_HOUR = 1.4
    private val CHARGE_TIME = LocalTime(6, 30)

    private const val SITE_EVERY_DAYS = 3
    private const val SITE_PHASE = 0
    private val SITE_TIME = LocalTime(20, 30)
    private const val SENSOR_EVERY_DAYS = 10
    private const val SENSOR_PHASE = 4
    private val SENSOR_TIME = LocalTime(21, 0)
}
