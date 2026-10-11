package com.pumpdash.core.math

import com.pumpdash.core.model.GlucoseReading
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Relative and clock-time formatting, ported from src/utils/glucose.ts.
 *
 * The TypeScript leaned on toLocaleTimeString for the clock. There is no
 * locale-aware formatter in Kotlin common code, so these emit 12-hour US
 * format explicitly, which is what formatTimestampFull already hardcoded.
 * If locale correctness ever matters, format in the UI layer instead: both
 * SwiftUI and Compose have first-class formatters.
 *
 * Every function takes an explicit `now` rather than reading the clock, so
 * a widget rendering from a snapshot can pass the render time.
 */
object TimeFormat {

    data class Elapsed(
        val elapsed: String,
        val clock: String,
        val isStale: Boolean,
    )

    /** "11:42 PM" */
    fun clock(instant: Instant, zone: TimeZone = TimeZone.currentSystemDefault()): String {
        val dt = instant.toLocalDateTime(zone)
        return clockOf(dt.hour, dt.minute)
    }

    /** "8/17 11:42 PM" */
    fun full(instant: Instant, zone: TimeZone = TimeZone.currentSystemDefault()): String {
        val dt = instant.toLocalDateTime(zone)
        return "${dt.monthNumber}/${dt.day} ${clockOf(dt.hour, dt.minute)}"
    }

    private fun clockOf(hour: Int, minute: Int): String {
        val ampm = if (hour >= 12) "PM" else "AM"
        val h12 = hour % 12
        val h = if (h12 == 0) 12 else h12
        return "$h:${minute.toString().padStart(2, '0')} $ampm"
    }

    /** "Just now" / "1 minute ago" / "2 minutes ago" / "3h 20m ago" / "2d ago" */
    fun timeSince(instant: Instant, now: Instant): String {
        val mins = ageMinutes(instant, now)
        return when {
            mins < 1 -> "Just now"
            mins == 1L -> "1 minute ago"
            mins < 60 -> "$mins minutes ago"
            else -> {
                val hrs = mins / 60
                val rem = mins % 60
                if (hrs < 24) {
                    if (rem > 0) "${hrs}h ${rem}m ago" else "${hrs}h ago"
                } else {
                    "${hrs / 24}d ago"
                }
            }
        }
    }

    /** Compact form for status rows: "26m ago", "3h ago", "2d 4h ago". */
    fun timeSinceShort(instant: Instant, now: Instant): String {
        val mins = ageMinutes(instant, now)
        if (mins < 1) return "just now"
        if (mins < 60) return "${mins}m ago"
        val hrs = mins / 60
        if (hrs < 24) return "${hrs}h ago"
        val days = hrs / 24
        val remH = hrs % 24
        return if (days < 3 && remH > 0) "${days}d ${remH}h ago" else "${days}d ago"
    }

    fun elapsedWithClock(
        instant: Instant,
        now: Instant,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): Elapsed {
        val mins = ageMinutes(instant, now)
        val elapsed = when {
            mins < 1 -> "Just now"
            mins == 1L -> "1 minute ago"
            mins < 60 -> "$mins minutes ago"
            else -> {
                val hrs = mins / 60
                val rem = mins % 60
                if (rem > 0) "${hrs}h ${rem}m ago" else "${hrs}h ago"
            }
        }
        return Elapsed(
            elapsed = elapsed,
            clock = clock(instant, zone),
            isStale = now - instant > GlucoseReading.STALE_THRESHOLD,
        )
    }

    /** Whole minutes since [instant]; a time dated ahead of [now] (pump clock skew) is "just now". */
    private fun ageMinutes(instant: Instant, now: Instant): Long = maxOf(0L, (now - instant).inWholeMinutes)
}

/**
 * Format a Double the way the TypeScript did: no trailing ".0".
 * 1.5 -> "1.5", 2.0 -> "2".
 */
internal fun Double.trimZeros(): String {
    val asLong = this.toLong()
    return if (this == asLong.toDouble()) asLong.toString() else this.toString()
}
