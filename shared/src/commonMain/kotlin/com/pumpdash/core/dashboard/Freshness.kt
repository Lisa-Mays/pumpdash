package com.pumpdash.core.dashboard

import com.pumpdash.core.math.GlucoseMath
import com.pumpdash.core.model.GlucoseReading
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * How current each source's data is, judged against that source's own
 * cadence. There is no single threshold: a CGM reading is due every five
 * minutes, the pump uploads about once an hour (every five minutes with
 * Sugarmate connected), and the app checks both on its own schedule.
 *
 * Presentation only. Nothing here changes what is fetched, kept, calculated
 * or estimated; it only names the state a screen draws.
 */
object Freshness {
    const val FRESH = "Fresh"
    const val DELAYED = "Delayed"
    const val UNAVAILABLE = "Unavailable"

    /**
     * Past this a CGM reading is no longer shown as the current value: twelve
     * missed five-minute readings. It stays in the history and the chart.
     */
    val CGM_UNAVAILABLE_AFTER: Duration = 60.minutes

    /**
     * IOB projected further than this from the pump's last report is not
     * shown: past the 5-hour insulin-action time the projection says nothing
     * about now. Matches the "very delayed" upload tier.
     */
    val IOB_ESTIMATE_LIMIT: Duration = 6.hours

    /** Dexcom is checked about every 5 minutes: past this its checks have stopped answering. */
    val CGM_CHECK_DELAYED_AFTER: Duration = DashboardEngine.SNAPSHOT_STALE

    /**
     * Tandem is checked every 15 minutes at first, then just after each
     * expected upload once the pump's rhythm is learned: hourly uploads make an
     * hour without a check normal, 5-minute ones do not. The cadence-aware
     * limit is [pumpCheckDelayedAfter]; this is it with the cadence unknown.
     */
    val PUMP_CHECK_DELAYED_AFTER: Duration = GlucoseMath.PUMP_DATA_STALE

    fun pumpCheckDelayedAfter(cadence: Duration?): Duration = GlucoseMath.pumpDataStaleAfter(cadence)

    /**
     * Fresh within the existing stale rule (two missed readings plus slack)
     * while the CGM link is up; delayed past it or with the link down;
     * unavailable with no reading or one older than [CGM_UNAVAILABLE_AFTER].
     * A reading dated ahead of [now] (pump clock skew) counts as just taken.
     */
    fun cgm(readingTime: Instant?, connected: Boolean, now: Instant): String = when {
        readingTime == null -> UNAVAILABLE
        now - readingTime > CGM_UNAVAILABLE_AFTER -> UNAVAILABLE
        !connected || now - readingTime > GlucoseReading.STALE_THRESHOLD -> DELAYED
        else -> FRESH
    }

    /**
     * Judged by the pump's own report time only, never by the CGM link.
     * Fresh within [GlucoseMath.pumpDataStaleAfter] of the report for the
     * pump's [cadence] (hourly when unknown). With no report time but an
     * upload time (a log with no status record), the values are of unknown
     * age, so never fresh.
     */
    fun pump(dataTime: Instant?, uploadTime: Instant?, now: Instant, cadence: Duration? = null): String = when {
        dataTime == null && uploadTime == null -> UNAVAILABLE
        dataTime == null -> DELAYED
        now - dataTime > GlucoseMath.pumpDataStaleAfter(cadence) -> DELAYED
        else -> FRESH
    }

    /** The app's last successful check of a source, against that source's own schedule ([limit]). */
    fun check(checkedAt: Instant?, limit: Duration, now: Instant): String = when {
        checkedAt == null -> UNAVAILABLE
        now - checkedAt > limit -> DELAYED
        else -> FRESH
    }

    /** An estimated IOB from a report older than [IOB_ESTIMATE_LIMIT] is withheld. */
    fun withholdsIob(iobEstimated: Boolean, dataTime: Instant?, now: Instant): Boolean =
        iobEstimated && dataTime != null && now - dataTime > IOB_ESTIMATE_LIMIT
}
