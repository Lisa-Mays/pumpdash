package com.pumpdash.core.dashboard

import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * How often the pump uploads to Tandem Source, as far as the app can tell
 * from the uploads it has seen. Without Sugarmate the pump uploads about once
 * an hour; with Sugarmate linked to the user's Tandem Source account, about
 * every 5 minutes. Every freshness limit on screen is judged against it.
 */
enum class UploadMode {
    /** Fewer than two uploads seen yet. Judged as hourly meanwhile, so nothing turns red early. */
    Learning,

    /** About every 5 minutes: Sugarmate is linked, or the user says it is. */
    FiveMinute,

    /** About once an hour: the pump's own schedule without Sugarmate. */
    Hourly;

    companion object {
        /** A gap at or under this is the 5-minute rhythm, with a skipped upload or two allowed for. */
        val FAST_GAP_MAX: Duration = 15.minutes

        /** Gaps judged: the newest three, so one late upload or an outage never makes it hourly. */
        const val GAPS_JUDGED = 3

        /** An upload this new when the app opens fits the 5-minute rhythm. */
        val FRESH_AT_OPEN_MAX: Duration = 8.minutes

        /** An upload this old when the app opens does not: no 5-minute upload for 20 minutes. */
        val STALE_AT_OPEN_MIN: Duration = 20.minutes

        /**
         * FiveMinute when the user says Sugarmate is linked ([fiveMinuteConfirmed]),
         * or any of the newest [GAPS_JUDGED] gaps between uploads is
         * [FAST_GAP_MAX] or less; Hourly when there are gaps and all are longer;
         * Learning with none yet. A new hourly pump shows its first gap, and so
         * is known, within about an hour of the app first checking. Without
         * gaps (only quick looks), [openAges] decide: the newest upload's age
         * each time the app opened, under 8 minutes twice running for
         * 5-minute uploads, 20 minutes or more twice running for hourly.
         */
        fun classify(gaps: List<Duration>, fiveMinuteConfirmed: Boolean, openAges: List<Duration> = emptyList()): UploadMode {
            if (fiveMinuteConfirmed) return FiveMinute
            if (gaps.isNotEmpty()) return if (gaps.takeLast(GAPS_JUDGED).any { it <= FAST_GAP_MAX }) FiveMinute else Hourly
            // No gap seen yet (the app was never open across two uploads): the
            // newest upload's age at the last two openings decides, else Learning.
            val lastTwo = openAges.takeLast(2)
            return when {
                lastTwo.size < 2 -> Learning
                lastTwo.all { it <= FRESH_AT_OPEN_MAX } -> FiveMinute
                lastTwo.all { it >= STALE_AT_OPEN_MIN } -> Hourly
                else -> Learning
            }
        }

        /**
         * The upload interval the on-screen limits use: the [observed] period
         * when it fits the mode, else 5 minutes or an hour. Learning uses the
         * hour, so a new hourly pump never reads "Disconnected" while the app
         * is still finding out.
         */
        fun displayInterval(mode: UploadMode, observed: Duration?): Duration = when (mode) {
            FiveMinute -> observed?.takeIf { it <= FAST_GAP_MAX }?.coerceAtLeast(1.minutes) ?: 5.minutes
            Hourly -> observed?.takeIf { it > FAST_GAP_MAX }?.coerceIn(30.minutes, 2.hours) ?: 60.minutes
            Learning -> 60.minutes
        }
    }
}
