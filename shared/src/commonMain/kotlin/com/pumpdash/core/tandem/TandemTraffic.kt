package com.pumpdash.core.tandem

import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/**
 * Every request PumpDash makes to Tandem Source and the size of each answer,
 * so a debug build can show how much the app actually pulls. Kept in memory
 * only and never sent anywhere. Sizes are the response text, before the
 * transport's compression.
 *
 * Callers are the client's requests, which all run under the provider's lock,
 * so no locking here.
 */
class TandemTraffic(private val clock: () -> Instant = { Clock.System.now() }) {

    data class Call(val at: Instant, val kind: String, val bytes: Long)

    private val recent = ArrayDeque<Call>()
    private val totals = LinkedHashMap<String, Pair<Int, Long>>()
    private var since: Instant? = null

    fun record(kind: String, bytes: Long) {
        val now = clock()
        if (since == null) since = now
        recent.addLast(Call(now, kind, bytes))
        while (recent.isNotEmpty() && now - recent.first().at > KEEP) recent.removeFirst()
        val (n, b) = totals[kind] ?: (0 to 0L)
        totals[kind] = (n + 1) to (b + bytes)
    }

    /** Requests and bytes in the last [window]. */
    fun within(window: Duration, now: Instant = clock()): Pair<Int, Long> {
        val calls = recent.filter { now - it.at <= window }
        return calls.size to calls.sumOf { it.bytes }
    }

    fun clear() {
        recent.clear()
        totals.clear()
        since = null
    }

    fun report(now: Instant = clock()): String {
        val lines = mutableListOf("TANDEM TRAFFIC (this run, response sizes before compression)")
        val start = since
        if (start == null) {
            lines += "No requests yet."
            return lines.joinToString("\n")
        }
        fun line(label: String, window: Duration) {
            val calls = recent.filter { now - it.at <= window }
            val byKind = calls.groupBy { it.kind }.entries.joinToString(", ") { (k, v) -> "$k ${v.size} / ${kb(v.sumOf { it.bytes })}" }
            lines += "$label: ${calls.size} requests, ${kb(calls.sumOf { it.bytes })}" + if (byKind.isEmpty()) "" else " ($byKind)"
        }
        line("Last hour", 1.hours)
        line("Last 24 hours", KEEP)
        val minutes = (now - start).inWholeMinutes
        lines += "Since this run started ($minutes min ago):"
        totals.forEach { (k, v) -> lines += "  $k: ${v.first} requests, ${kb(v.second)}" }
        return lines.joinToString("\n")
    }

    companion object {
        val KEEP: Duration = 24.hours

        const val PROFILE = "profile"
        const val EVENTS = "events"
        const val FULL_RECENT = "full, last 26 h"
        const val FULL = "full, days 2 to 7"
        const val SENSOR_LOOKBACK = "sensor lookback"
        const val MODE_LOOKBACK = "mode lookback"
        const val SENSOR_AND_MODE_LOOKBACK = "sensor and mode lookback"
        const val CLOCK_WINDOW = "clock window"
        const val WIDE = "wide check"

        fun kb(bytes: Long): String =
            if (bytes >= 1_000_000) "${(bytes / 100_000) / 10.0} MB" else "${(bytes + 500) / 1000} KB"
    }
}
