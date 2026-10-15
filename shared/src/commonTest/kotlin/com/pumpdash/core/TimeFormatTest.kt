package com.pumpdash.core

import com.pumpdash.core.math.TimeFormat
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class TimeFormatTest {

    private val utc = TimeZone.UTC

    // --- clock ---------------------------------------------------------------

    @Test
    fun clockUsesTwelveHourTime() {
        assertEquals("12:00 PM", TimeFormat.clock(T0, utc))
        assertEquals("1:05 PM", TimeFormat.clock(Instant.parse("2026-08-17T13:05:00Z"), utc))
        assertEquals("9:30 AM", TimeFormat.clock(Instant.parse("2026-08-17T09:30:00Z"), utc))
    }

    @Test
    fun midnightAndNoonAreTwelveNotZero() {
        assertEquals("12:00 AM", TimeFormat.clock(Instant.parse("2026-08-17T00:00:00Z"), utc))
        assertEquals("12:01 AM", TimeFormat.clock(Instant.parse("2026-08-17T00:01:00Z"), utc))
        assertEquals("12:00 PM", TimeFormat.clock(Instant.parse("2026-08-17T12:00:00Z"), utc))
    }

    @Test
    fun fullFormatIncludesTheDate() {
        assertEquals("8/17 12:00 PM", TimeFormat.full(T0, utc))
        assertEquals("1/5 6:07 AM", TimeFormat.full(Instant.parse("2026-01-05T06:07:00Z"), utc))
    }

    // --- relative ------------------------------------------------------------

    @Test
    fun timeSinceBuckets() {
        assertEquals("Just now", TimeFormat.timeSince(T0, T0))
        assertEquals("Just now", TimeFormat.timeSince(T0, T0 + 59.seconds))
        assertEquals("1 minute ago", TimeFormat.timeSince(T0, T0 + 1.minutes))
        assertEquals("2 minutes ago", TimeFormat.timeSince(T0, T0 + 2.minutes))
        assertEquals("59 minutes ago", TimeFormat.timeSince(T0, T0 + 59.minutes))
        assertEquals("1h ago", TimeFormat.timeSince(T0, T0 + 60.minutes))
        assertEquals("1h 20m ago", TimeFormat.timeSince(T0, T0 + 80.minutes))
        assertEquals("1d ago", TimeFormat.timeSince(T0, T0 + 25.hours))
    }

    @Test
    fun timeSinceShortBuckets() {
        assertEquals("just now", TimeFormat.timeSinceShort(T0, T0))
        assertEquals("30m ago", TimeFormat.timeSinceShort(T0, T0 + 30.minutes))
        assertEquals("2h ago", TimeFormat.timeSinceShort(T0, T0 + 2.hours))
        assertEquals("2d 2h ago", TimeFormat.timeSinceShort(T0, T0 + 50.hours))
        assertEquals("3d ago", TimeFormat.timeSinceShort(T0, T0 + 72.hours))
    }

    @Test
    fun timeUntilShortCountsDownThenOverdue() {
        assertEquals("45m left", TimeFormat.timeUntilShort(T0 + 45.minutes, T0))
        // Rounded down: never more time than is left.
        assertEquals("6h left", TimeFormat.timeUntilShort(T0 + 6.hours + 59.minutes, T0))
        assertEquals("1d 6h left", TimeFormat.timeUntilShort(T0 + 30.hours, T0))
        assertEquals("9d left", TimeFormat.timeUntilShort(T0 + 239.hours, T0))
        assertEquals("due now", TimeFormat.timeUntilShort(T0, T0))
        assertEquals("due now", TimeFormat.timeUntilShort(T0, T0 + 30.seconds))
        assertEquals("3h overdue", TimeFormat.timeUntilShort(T0, T0 + 3.hours))
        assertEquals("1d 2h overdue", TimeFormat.timeUntilShort(T0, T0 + 26.hours))
    }

    // --- combined ------------------------------------------------------------

    @Test
    fun elapsedWithClockFlagsStalenessAtTwelveMinutes() {
        assertFalse(TimeFormat.elapsedWithClock(T0, T0 + 12.minutes, utc).isStale)
        assertTrue(TimeFormat.elapsedWithClock(T0, T0 + 13.minutes, utc).isStale)
    }

    @Test
    fun aTimeDatedAheadOfNowIsJustNow() {
        // Pump clock skew: never "-3 minutes ago".
        assertEquals("Just now", TimeFormat.elapsedWithClock(T0 + 3.minutes, T0, utc).elapsed)
        assertEquals("just now", TimeFormat.timeSinceShort(T0 + 3.minutes, T0))
        assertEquals("Just now", TimeFormat.timeSince(T0 + 3.minutes, T0))
    }

    @Test
    fun elapsedWithClockCarriesBothStrings() {
        val e = TimeFormat.elapsedWithClock(T0, T0 + 3.minutes, utc)
        assertEquals("3 minutes ago", e.elapsed)
        assertEquals("12:00 PM", e.clock)
    }
}
