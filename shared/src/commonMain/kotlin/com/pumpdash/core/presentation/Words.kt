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
 * The line at the top of Home: how old the pump data on screen is ("Pump data
 * 20 minutes ago"), in whole minutes, coloured by the IOB rule. It matches the
 * board's PUMP DATA, not the time of the app's last check. Home shows it only
 * once it is red ([showsOnHome]); it never says "Disconnected".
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
        /** The shared module's AgeTier for [checkedText]. */
        val checkAgeTier: String = AgeTier.Old.name,
        /** "just now", "1 minute ago", "3 minutes ago" since the pump data on screen, or "" without it. */
        val pumpDataWords: String = "",
        /** "9:30 PM", "10/4 9:30 PM", or "": when the pump data on screen is from. */
        val pumpDataClockText: String = "",
        /** The shared module's AgeTier for [pumpDataWords]: the line's colour, by the same rule as IOB. */
        val pumpDataAgeTier: String = AgeTier.Old.name,
    )

    /** "Pump data just now", "Pump data 3 minutes ago", "No pump data yet", "Not checked yet", or "Refreshing". */
    val text: String
    val freshness: SourceFreshness
    val spoken: String
    /** The colour of a "Pump data ..." line: green to 10 minutes, yellow to 15, red after. Null otherwise. */
    val ageTier: AgeTier?

    /**
     * Whether Home shows the line: only once the pump data on screen is red,
     * over 15 minutes old. Otherwise Home's bar shows its title.
     */
    val showsOnHome: Boolean get() = ageTier == AgeTier.Old

    init {
        val state = SourceFreshness.of(i.checkFreshness)
        if (i.pumpDataWords.isEmpty()) {
            freshness = SourceFreshness.Unavailable
            ageTier = null
            text = when {
                i.checkedText.isNotEmpty() -> "No pump data yet"
                i.refreshing -> "Refreshing"
                else -> "Not checked yet"
            }
            var s = text
            if (i.checkedText.isNotEmpty()) s += ", last successful ${i.sourceName} check ${Words.speakable(i.checkedText)}"
            if (i.refreshing && i.checkedText.isNotEmpty()) s += ", refreshing"
            spoken = s
        } else {
            freshness = state
            val tier = ageTierOf(i.pumpDataAgeTier)
            ageTier = tier
            // Whole minutes since the pump data on screen; the colour says when it is getting old.
            text = "Pump data ${i.pumpDataWords}"
            var s = (if (tier == AgeTier.Fresh) "Pump data from " else "Pump data delayed, from ") + Words.speakable(i.pumpDataWords)
            if (i.pumpDataClockText.isNotEmpty()) s += ", at ${i.pumpDataClockText}"
            if (i.refreshing) s += ", refreshing"
            spoken = s
        }
    }
}
