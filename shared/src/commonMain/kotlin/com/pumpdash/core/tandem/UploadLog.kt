package com.pumpdash.core.tandem

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Every Tandem Source upload PumpDash has seen, to measure how regularly the
 * pump uploads: when the pump uploaded, the Pump Data Received time (the
 * check that first saw it), and whether the app was
 * checking steadily since the upload before it. Only a steadily watched gap
 * is a true gap between two uploads: one that spans a closed or sleeping app
 * may hide uploads that were never seen, so those are counted apart and kept
 * out of the figures.
 *
 * Holds the newest [keep] uploads (two days at five minutes), saved with the
 * Tandem state so a relaunch keeps them; sign-out and Delete all data clear
 * it. Debug builds show [report]; store builds never show it.
 */
class UploadLog(
    private val keep: Int = KEEP,
    private val steadyCheckGap: Duration = STEADY_CHECK_GAP,
) {
    data class Entry(
        /** When the pump uploaded to Tandem Source. */
        val uploadedAt: Instant,
        /** The Pump Data Received time: the check that first saw this upload. */
        val receivedAt: Instant,
        /** Checks ran at least every [STEADY_CHECK_GAP] since the upload before this one was seen. */
        val watched: Boolean,
        /** Tandem listed events it had not listed before (an upload can bring none). */
        val newEvents: Boolean,
    )

    private val entries = ArrayDeque<Entry>()
    private var lastCheckAt: Instant? = null

    /** Every check since the newest entry came within [steadyCheckGap] of the one before. */
    private var steady = false

    /** Oldest first. */
    val all: List<Entry> get() = entries.toList()

    /**
     * A check answered at [now] with [uploadedAt] as the pump's newest upload.
     * Records the upload when it is newer than the last one logged and returns
     * that entry; otherwise null. Call only for checks Tandem answered.
     */
    fun onCheck(now: Instant, uploadedAt: Instant?, newEvents: Boolean): Entry? {
        val sinceLastCheck = lastCheckAt?.let { now - it }
        // The first check of a run, or a long pause: uploads in between were not seen.
        if (sinceLastCheck == null || sinceLastCheck > steadyCheckGap) steady = false
        lastCheckAt = now
        if (uploadedAt == null) return null
        val previous = entries.lastOrNull()
        if (previous != null && uploadedAt <= previous.uploadedAt) return null
        val entry = Entry(uploadedAt, now, watched = previous != null && steady, newEvents = newEvents)
        entries.addLast(entry)
        while (entries.size > keep) entries.removeFirst()
        steady = true
        return entry
    }

    fun clear() {
        entries.clear()
        lastCheckAt = null
        steady = false
    }

    fun toJson(): JsonArray = JsonArray(
        entries.map { e ->
            buildJsonObject {
                put("u", e.uploadedAt.epochSeconds)
                put("r", e.receivedAt.epochSeconds)
                put("w", e.watched)
                put("n", e.newEvents)
            }
        },
    )

    /** Load a saved log. Checking is taken as not steady until the next upload is seen. */
    fun restore(saved: JsonArray?) {
        entries.clear()
        saved?.forEach { el ->
            val o = el as? JsonObject ?: return@forEach
            val u = (o["u"] as? JsonPrimitive)?.content?.toLongOrNull() ?: return@forEach
            val r = (o["r"] as? JsonPrimitive)?.content?.toLongOrNull() ?: return@forEach
            entries.addLast(
                Entry(
                    uploadedAt = Instant.fromEpochSeconds(u),
                    receivedAt = Instant.fromEpochSeconds(r),
                    watched = (o["w"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    newEvents = (o["n"] as? JsonPrimitive)?.booleanOrNull ?: true,
                ),
            )
        }
        while (entries.size > keep) entries.removeFirst()
        lastCheckAt = null
        steady = false
    }

    /** Figures for the gaps between watched uploads and the delay before each was received. */
    data class Stats(
        val uploads: Int,
        val gaps: List<Duration>,
        val unwatched: Int,
        val delays: List<Duration>,
    ) {
        val median: Duration? get() = percentile(gaps, 50)
        val mean: Duration? get() = mean(gaps)
        val stdDev: Duration? get() = stdDev(gaps)
    }

    fun stats(): Stats {
        val list = entries.toList()
        val gaps = list.zipWithNext().filter { (_, b) -> b.watched }.map { (a, b) -> b.uploadedAt - a.uploadedAt }
        val unwatched = list.drop(1).count { !it.watched }
        val delays = list.filter { it.watched }.map { it.receivedAt - it.uploadedAt }
        return Stats(list.size, gaps, unwatched, delays)
    }

    /**
     * The debug report: the spread of the gaps between uploads (median, average
     * plus or minus one standard deviation, 10th to 90th percentile, range, and
     * how early or late against [nominal]), the delay from upload to received,
     * then the newest uploads. Times are the phone's clock in [zone].
     */
    fun report(now: Instant, zone: TimeZone, nominal: Duration = 5.minutes, newest: Int = 24): String {
        val list = entries.toList()
        val lines = mutableListOf<String>()
        lines += "TANDEM SOURCE UPLOADS (phone clock)"
        if (list.isEmpty()) {
            lines += "No uploads logged yet. Each new upload is logged when a check finds it."
            return lines.joinToString("\n")
        }
        val s = stats()
        val today = now.toLocalDateTime(zone).date
        fun clock(t: Instant): String {
            val l = t.toLocalDateTime(zone)
            val time = "${two(l.hour)}:${two(l.minute)}:${two(l.second)}"
            return if (l.date == today) time else "${l.date.toString().substring(5)} $time"
        }
        lines += "Logged: ${list.size} uploads, ${clock(list.first().uploadedAt)} to ${clock(list.last().uploadedAt)}"
        lines += "Gaps measured: ${s.gaps.size} (checks ran steadily); not measured: ${s.unwatched} (app closed, asleep or not checking)"
        if (s.gaps.isNotEmpty()) {
            val med = s.median!!
            lines += "Gap between uploads:"
            lines += "  median ${mmss(med)}, average ${mmss(s.mean!!)} ± ${mmss(s.stdDev ?: Duration.ZERO)} (1 std dev)"
            lines += "  10th to 90th percentile ${mmss(percentile(s.gaps, 10)!!)} to ${mmss(percentile(s.gaps, 90)!!)}"
            lines += "  shortest ${mmss(s.gaps.min())}, longest ${mmss(s.gaps.max())}"
            lines += "  against ${mmss(nominal)}: typically ${signed(percentile(s.gaps, 10)!! - nominal)} to " +
                "${signed(percentile(s.gaps, 90)!! - nominal)}, at most ${signed(s.gaps.min() - nominal)} / ${signed(s.gaps.max() - nominal)}"
            val within30 = s.gaps.count { abs((it - nominal).inWholeSeconds) <= 30 }
            val within60 = s.gaps.count { abs((it - nominal).inWholeSeconds) <= 60 }
            lines += "  within ±0:30 of ${mmss(nominal)}: ${pct(within30, s.gaps.size)}, within ±1:00: ${pct(within60, s.gaps.size)}"
            val skipped = s.gaps.count { it > med * 1.5 }
            if (skipped > 0) lines += "  over 1.5x the median (an upload likely skipped): $skipped"
        }
        if (s.delays.isNotEmpty()) {
            lines += "Upload to received: median ${mmss(percentile(s.delays, 50)!!)}, average ${mmss(mean(s.delays)!!)}, " +
                "longest ${mmss(s.delays.max())}"
        }
        lines += "Newest uploads (uploaded, received, delay, gap before):"
        val indexed = list.withIndex().toList()
        for ((i, e) in indexed.takeLast(newest).reversed()) {
            val gap = if (i == 0) "first logged"
                else if (e.watched) "gap ${mmss(e.uploadedAt - list[i - 1].uploadedAt)}"
                else "gap not measured"
            val extra = if (e.newEvents) "" else ", no new events"
            lines += "  ${clock(e.uploadedAt)}  received ${clock(e.receivedAt)}  +${mmss(e.receivedAt - e.uploadedAt)}  $gap$extra"
        }
        return lines.joinToString("\n")
    }

    companion object {
        /** Two days of uploads at five minutes. */
        const val KEEP = 576

        /**
         * Checks closer together than this are steady: the pump policy checks
         * across each expected upload's window, so a running app never waits
         * this long, and a longer wait means uploads may have gone unseen.
         */
        val STEADY_CHECK_GAP: Duration = 6.minutes + 30.seconds

        private fun two(n: Int): String = n.toString().padStart(2, '0')

        /** "5:03", "1:02:10", "-0:41", to the nearest second. */
        fun mmss(d: Duration): String {
            // To the nearest second, the same either side of zero.
            val ms = d.inWholeMilliseconds
            val total = if (ms < 0) -((-ms + 500) / 1000) else (ms + 500) / 1000
            val sign = if (total < 0) "-" else ""
            val a = abs(total)
            val h = a / 3600
            val m = (a % 3600) / 60
            val sec = a % 60
            return if (h > 0) "$sign$h:${two(m.toInt())}:${two(sec.toInt())}" else "$sign$m:${two(sec.toInt())}"
        }

        /** "+0:41", "-1:05", "+0:00". */
        fun signed(d: Duration): String = if (d.isNegative()) mmss(d) else "+${mmss(d)}"

        private fun pct(n: Int, of: Int): String = "${(n * 100.0 / of).roundToInt()}% ($n of $of)"

        /** Percentile of [values] by linear interpolation (the 50th is the median), or null when empty. */
        fun percentile(values: List<Duration>, p: Int): Duration? {
            if (values.isEmpty()) return null
            val sorted = values.map { it.inWholeMilliseconds }.sorted()
            val pos = (p.coerceIn(0, 100) / 100.0) * (sorted.size - 1)
            val lo = pos.toInt()
            val hi = minOf(lo + 1, sorted.size - 1)
            return (sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - lo)).roundToLong().milliseconds
        }

        fun mean(values: List<Duration>): Duration? =
            if (values.isEmpty()) null else values.sumOf { it.inWholeMilliseconds }.div(values.size.toDouble()).roundToLong().milliseconds

        /** Sample standard deviation, or null under two values. */
        fun stdDev(values: List<Duration>): Duration? {
            if (values.size < 2) return null
            val xs = values.map { it.inWholeMilliseconds.toDouble() }
            val m = xs.average()
            val v = xs.sumOf { (it - m) * (it - m) } / (xs.size - 1)
            return sqrt(v).roundToLong().milliseconds
        }
    }
}
