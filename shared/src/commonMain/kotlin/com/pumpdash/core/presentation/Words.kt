package com.pumpdash.core.presentation

import com.pumpdash.core.dashboard.AgeTier
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * The words every screen shares: how a missing value is written, how a
 * value's trailing unit is split off, and how a screen reader says a value.
 *
 * The display rules in this package are the ones the iPhone app wrote in
 * Swift, ported so both apps say exactly the same things. Every number,
 * age and tier comes from the DisplayModel as it is; nothing here measures,
 * converts or calculates a medical value.
 */
object Words {
    /** A value that is not known. */
    const val NO_VALUE = "---"

    /** Units the shared module writes after a value. */
    val knownUnits: Set<String> = setOf("u", "g", "u/h", "%", "mg/dL")

    /**
     * "2.35 u" -> ("2.35", "u"). Only a known trailing unit is split off;
     * anything else is kept whole so it is never shown wrong.
     */
    fun split(text: String): Pair<String, String?> {
        val space = text.lastIndexOf(' ')
        if (space < 0) return text to null
        val unit = text.substring(space + 1)
        if (unit !in knownUnits) return text to null
        return text.substring(0, space) to unit
    }

    private val spokenRules: List<Pair<Regex, String>> = listOf(
        Regex("""(\d) u/h\b""") to "\$1 units per hour",
        Regex("""(\d) u\b""") to "\$1 units",
        Regex("""(\d) g\b""") to "\$1 grams",
        Regex("""(\d+)d\b""") to "\$1 days",
        Regex("""(\d+)h\b""") to "\$1 hours",
        Regex("""(\d+)m\b""") to "\$1 minutes",
        // A whole 1 is singular; 0.1 and 11 are not.
        Regex("""(?<![\d.])1 (unit|gram|day|hour|minute)s\b""") to "1 \$1",
    )

    /** For screen readers only: "2.35 u" -> "2.35 units", "26m ago" -> "26 minutes ago". */
    fun speakable(text: String): String {
        var s = text.replace(" · ", ", ")
        for ((pattern, template) in spokenRules) s = pattern.replace(s, template)
        return s
    }

    /** "1 day", "3 days". */
    fun days(n: Int): String = if (n == 1) "1 day" else "$n days"

    /** The first letter in capitals: "in range" -> "In range". */
    fun capitalized(s: String): String = if (s.isEmpty()) s else s.substring(0, 1).uppercase() + s.substring(1)

    /** One decimal place, as printf's "%.1f" writes a positive value: 7 -> "7.0", 7.86 -> "7.9". */
    fun oneDecimal(v: Double): String {
        val tenths = (v * 10).roundToLong()
        val sign = if (tenths < 0) "-" else ""
        val t = abs(tenths)
        return "$sign${t / 10}.${t % 10}"
    }

    /** 0.850 -> "0.85", 1.0 -> "1": a rate as plotted, without trailing zeros. */
    fun trimmed(v: Double): String {
        val r = (v * 1000).roundToLong() / 1000.0
        if (r == floor(r)) return r.toLong().toString()
        var s = r.toString()
        while (s.endsWith("0")) s = s.dropLast(1)
        return s
    }
}

/**
 * The shared module's per-source freshness names (Freshness.FRESH and so on)
 * as a type. A name this build does not know is Delayed, so it is never shown
 * as current.
 */
enum class SourceFreshness(val shared: String) {
    Fresh("Fresh"),
    Delayed("Delayed"),
    Unavailable("Unavailable");

    companion object {
        fun of(name: String): SourceFreshness = entries.firstOrNull { it.shared == name } ?: Delayed
    }
}

/** An AgeTier name from the DisplayModel. A name this build does not know is Old, so it is never shown as current. */
fun ageTierOf(name: String): AgeTier = AgeTier.entries.firstOrNull { it.name == name } ?: AgeTier.Old

/**
 * The line at the top of Home: when the app last heard back from Tandem. This
 * is the app's check, not the age of any reading. Once Tandem has missed more
 * than two uploads in a row it reads "Disconnected - Stale Data" in red instead.
 */
class CheckStatusContent(i: Input) {

    data class Input(
        /** "just now", "1 minute ago", "5 minutes ago" since Tandem last answered, or "". */
        val checkedText: String,
        /** "9:41 PM", or "". */
        val checkedClockText: String,
        val checkFreshness: String,
        val refreshing: Boolean,
        /** "Tandem": the source the line follows, for screen readers. */
        val sourceName: String,
        /** The shared module's flag: Tandem has missed more than two uploads in a row. */
        val tandemUpdatesMissed: Boolean = false,
        /** The shared module's AgeTier for [checkedText]: the line's colour, by the same rule as IOB. */
        val checkAgeTier: String = AgeTier.Old.name,
    )

    /** "Checked just now", "Checked 5 minutes ago", "Disconnected - Stale Data", "Not checked yet", or "Refreshing". */
    val text: String
    val freshness: SourceFreshness
    val spoken: String
    /** Drawn in the critical red: Tandem updates have stopped. */
    val critical: Boolean
    /** The colour of a "Checked ..." line: green to 10 minutes, yellow to 15, red after. Null otherwise. */
    val ageTier: AgeTier?

    init {
        val state = SourceFreshness.of(i.checkFreshness)
        when {
            // While a refresh is running Tandem may be about to answer (the app was
            // in the background), so the line waits for it before turning red.
            i.tandemUpdatesMissed && !i.refreshing -> {
                freshness = SourceFreshness.Delayed
                critical = true
                ageTier = null
                text = "Disconnected - Stale Data"
                var s = "Disconnected, stale data. Tandem has missed more than two updates in a row"
                if (i.checkedText.isNotEmpty()) {
                    s += ", last successful Tandem check ${Words.speakable(i.checkedText)}"
                    if (i.checkedClockText.isNotEmpty()) s += ", at ${i.checkedClockText}"
                }
                spoken = s
            }
            i.checkedText.isEmpty() -> {
                critical = false
                freshness = SourceFreshness.Unavailable
                ageTier = null
                text = if (i.refreshing) "Refreshing" else "Not checked yet"
                spoken = text
            }
            else -> {
                critical = false
                freshness = state
                val tier = ageTierOf(i.checkAgeTier)
                ageTier = tier
                // Always "Checked" and whole minutes; the colour says when it is getting old.
                text = "Checked ${i.checkedText}"
                val check = "successful ${i.sourceName} check ${Words.speakable(i.checkedText)}"
                var s = if (tier == AgeTier.Fresh) "Last $check" else "Checks delayed, last $check"
                if (i.checkedClockText.isNotEmpty()) s += ", at ${i.checkedClockText}"
                if (i.refreshing) s += ", refreshing"
                spoken = s
            }
        }
    }
}
