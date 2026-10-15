package com.pumpdash.core.dashboard

import com.pumpdash.core.math.GlucoseMath
import com.pumpdash.core.math.TimeFormat
import com.pumpdash.core.model.GlucoseReading
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * How current each source's data is, judged against that source's own
 * cadence. A CGM reading is due every five minutes, the pump uploads to
 * Tandem about every five minutes (Sugarmate), and the app checks both on
 * its own schedule.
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
     * At 5-minute uploads Tandem is checked across the window each upload
     * lands in, so past two intervals (10 minutes) without a successful check,
     * its checks have stopped answering. Hourly, the app checks just after
     * each expected upload, so an interval plus 15 minutes is normal.
     * [PUMP_CHECK_DELAYED_AFTER] is the limit at 5-minute uploads.
     */
    val PUMP_CHECK_DELAYED_AFTER: Duration = pumpCheckDelayedAfter(null)

    fun pumpCheckDelayedAfter(cadence: Duration?): Duration {
        val interval = GlucoseMath.expectedUploadInterval(cadence)
        return if (interval <= GlucoseMath.FAST_UPLOAD_MAX) interval * 2 else interval + 15.minutes
    }

    /** Tandem updates missed in a row before the app says it is disconnected. */
    const val MISSED_UPLOADS_FOR_DISCONNECTED = 2

    /** How late an upload may land past its interval before it counts as missed. */
    val UPLOAD_LATE_SLACK: Duration = 2.minutes

    /**
     * Tandem has missed more than [MISSED_UPLOADS_FOR_DISCONNECTED] uploads in a
     * row: nothing newer than [lastUpload] for three upload intervals plus
     * [UPLOAD_LATE_SLACK] (17 minutes at 5-minute uploads, about 3 hours
     * hourly). Covers both a
     * check that keeps failing and one that answers with nothing new.
     */
    fun tandemUploadsMissed(lastUpload: Instant?, now: Instant, cadence: Duration?): Boolean {
        if (lastUpload == null) return false
        val interval = GlucoseMath.expectedUploadInterval(cadence)
        return now - lastUpload > interval * (MISSED_UPLOADS_FOR_DISCONNECTED + 1) + UPLOAD_LATE_SLACK
    }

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
     * Fresh within [GlucoseMath.pumpDataStaleAfter] of the report (20 minutes
     * at 5-minute uploads). With no report time but an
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

    /** Up to this many whole minutes old a value is [AgeTier.Fresh] (green). */
    const val AGE_FRESH_MAX_MINUTES = 10L

    /** Up to this many whole minutes old it is [AgeTier.Aging] (yellow); older is [AgeTier.Old] (red). */
    const val AGE_AGING_MAX_MINUTES = 15L

    /**
     * The colour rule IOB and the check line share, judged on the same whole
     * minutes the screen prints: "10 minutes ago" is still green, "11 minutes
     * ago" yellow, "16 minutes ago" red. No time at all is Old, so an age that
     * cannot be shown is never presented as current.
     */
    fun ageTier(at: Instant?, now: Instant): AgeTier {
        if (at == null) return AgeTier.Old
        val minutes = TimeFormat.ageMinutes(at, now)
        return when {
            minutes <= AGE_FRESH_MAX_MINUTES -> AgeTier.Fresh
            minutes <= AGE_AGING_MAX_MINUTES -> AgeTier.Aging
            else -> AgeTier.Old
        }
    }
}

/** How old a value is, as a colour: [Fresh] green, [Aging] yellow, [Old] red. */
enum class AgeTier { Fresh, Aging, Old }
