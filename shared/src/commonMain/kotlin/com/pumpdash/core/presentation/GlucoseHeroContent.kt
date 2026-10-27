package com.pumpdash.core.presentation

import com.pumpdash.core.dashboard.DisplayModel

/**
 * Everything the glucose hero says, decided from DisplayModel values. Every
 * number, age and trend word comes from the shared module as it is; this
 * only picks which of them to show where.
 */
class GlucoseHeroContent(i: Input) {

    /** The DisplayModel fields the hero reads, plus the unit preference. */
    data class Input(
        val glucoseText: String,
        val glucoseMmolText: String,
        val zoneName: String,
        val zoneLabel: String,
        val trendLevel: String,
        val trendArrow: String,
        val trendText: String,
        val deltaText: String,
        /** "+0.3 mmol/L" against the previous sample, parallel to [deltaText]. */
        val deltaMmolText: String = "",
        val readingAgeText: String,
        val readingClockText: String,
        val readingIsStale: Boolean,
        val glucoseSource: String,
        val summaryText: String,
        /** [summaryText] with its glucose change in mmol/L. */
        val summaryMmolText: String = "",
        val showMmol: Boolean,
        /** The shared module's CGM freshness: "Fresh", "Delayed" or "Unavailable". */
        val cgmFreshness: String,
        /** "2m ago" since Tandem last answered, or "". */
        val pumpCheckedText: String,
    ) {
        companion object {
            /** The glucose fields of a DisplayModel, as they come, with the unit preference. */
            fun from(d: DisplayModel, showMmol: Boolean) = Input(
                glucoseText = d.glucoseText,
                glucoseMmolText = d.glucoseMmolText,
                zoneName = d.zone,
                zoneLabel = d.zoneLabel,
                trendLevel = d.trendLevel,
                trendArrow = d.trendArrow,
                trendText = d.trendText,
                deltaText = d.deltaText,
                deltaMmolText = d.deltaMmolText,
                readingAgeText = d.readingAgeText,
                readingClockText = d.readingClockText,
                readingIsStale = d.readingIsStale,
                glucoseSource = d.glucoseSource,
                summaryText = d.summaryText,
                summaryMmolText = d.summaryMmolText,
                showMmol = showMmol,
                cgmFreshness = d.cgmFreshness,
                pumpCheckedText = d.pumpCheckedText,
            )
        }
    }

    /** The status chip beside the trend. Never colour alone: each case has its own word, icon and fill style. */
    sealed interface Chip {
        data object None : Chip
        /** Kept for any screen that wants the word; the hero says "Delayed" on its age line instead. */
        data object NotLive : Chip
        data object InRange : Chip
        /** Out of range, with the shared module's word ("LOW", "URGENT HIGH"). */
        data class OutOfRange(val label: String, val urgent: Boolean) : Chip
    }

    val value: String
    val unit: String
    /** A current-enough reading is shown as the value. False with no reading, and with one too old to stand as current. */
    val hasReading: Boolean
    val freshness: SourceFreshness
    /** "Last reading 120 mg/dL · 1h 1m ago" when the newest reading is too old to show, or "". */
    val lastReadingLine: String
    /** Grey value and arrow: only when readings have stopped. A late reading keeps its zone colour and is [delayed]. */
    val dimmed: Boolean
    /** The reading is late or the link is down: zone colour, with "Delayed" and a warning icon on the age line. */
    val delayed: Boolean
    val zoneName: String
    val chip: Chip
    /** "Rising slightly · +5 mg/dL", "Trend unavailable", "No reading", or "". */
    val trendLine: String
    /**
     * The small line under the number, with a sensor icon: where the reading
     * came from and how old it is. "CGM · 3 minutes ago" (Dexcom Share),
     * "CGM via pump · 4 minutes ago", "Delayed · CGM via pump · 14 minutes ago", or "".
     */
    val ageLine: String
    /** [ageLine] is late: a warning icon and the caution colour. */
    val ageIsWarning: Boolean
    /** "Reading taken at 11:42 PM", or "". */
    val clockLine: String
    /** "Pump data checked 1m ago", or "". The app's check, not the reading's age. */
    val checkLine: String
    /** The shared module's longer sentence, or "". */
    val summary: String
    /** [summary] for screen readers. */
    val spokenSummary: String
    /** One sentence for screen readers with everything above, the exact time included. */
    val spokenLabel: String

    init {
        freshness = SourceFreshness.of(i.cgmFreshness)
        val anyReading = i.glucoseText != NO_VALUE
        // Past the unavailable cutoff the old value is not shown as the current one.
        hasReading = anyReading && freshness != SourceFreshness.Unavailable
        delayed = hasReading && (i.readingIsStale || freshness != SourceFreshness.Fresh)
        dimmed = !hasReading
        val shown = if (i.showMmol) i.glucoseMmolText else i.glucoseText
        value = if (hasReading) shown else NO_VALUE
        unit = if (i.showMmol) "mmol/L" else "mg/dL"
        zoneName = i.zoneName
        val source = if (i.glucoseSource == "Pump") "CGM via pump" else "CGM"
        lastReadingLine = if (anyReading && !hasReading && i.readingAgeText.isNotEmpty())
            "Last reading $shown $unit · ${ageOnly(i.readingAgeText)}" else ""

        chip = when {
            !hasReading -> Chip.None
            i.zoneName == "InRange" -> Chip.InRange
            i.zoneLabel.isNotEmpty() -> Chip.OutOfRange(i.zoneLabel, isUrgent(i.zoneName))
            else -> Chip.None
        }

        // The shared module decides when a trend exists; the hero follows that
        // decision exactly. The delta follows the chosen unit, with a true minus sign.
        val deltaShown = (if (i.showMmol) i.deltaMmolText else i.deltaText).trueMinus()
        val hasTrend = i.trendText.isNotEmpty() && i.trendLevel != UNKNOWN_TREND
        trendLine = when {
            !hasReading -> if (anyReading) "No recent reading" else "No reading"
            hasTrend -> if (deltaShown.isEmpty()) i.trendText else "${i.trendText} · $deltaShown"
            else -> "Trend unavailable"
        }

        ageLine = if (hasReading && i.readingAgeText.isNotEmpty()) {
            if (delayed) "Delayed · $source · ${ageOnly(i.readingAgeText)}" else "$source · ${i.readingAgeText}"
        } else ""
        ageIsWarning = delayed
        clockLine = if (i.readingClockText.isEmpty()) "" else "Reading taken at ${i.readingClockText}"
        checkLine = if (i.pumpCheckedText.isEmpty()) "" else "Pump data checked ${i.pumpCheckedText}"
        val summaryShown = if (i.showMmol) i.summaryMmolText else i.summaryText
        summary = if (hasReading) summaryShown.trueMinus() else ""
        spokenSummary = speakable(
            summary
                .replace(" • ", ", ")
                .replace(" u IOB (est.)", " units insulin on board, estimated")
                .replace(" u IOB", " units insulin on board"),
        )

        val unitWords = if (i.showMmol) "millimoles per liter" else "milligrams per deciliter"
        val spoken = mutableListOf<String>()
        if (hasReading) {
            spoken += "Glucose $value $unitWords"
            when (val c = chip) {
                Chip.NotLive -> spoken += "not live"
                Chip.InRange -> spoken += "in range"
                is Chip.OutOfRange -> spoken += c.label.lowercase()
                Chip.None -> Unit
            }
            if (trendLine.isNotEmpty()) spoken += speakable(trendLine)
            if (ageLine.isNotEmpty()) {
                spoken += "${if (delayed) "delayed, " else ""}$source reading ${speakable(ageOnly(i.readingAgeText))}"
            }
            if (i.readingClockText.isNotEmpty()) spoken += "taken at ${i.readingClockText}"
        } else if (lastReadingLine.isNotEmpty()) {
            spoken += "Glucose, no recent reading"
            spoken += "last reading $shown $unitWords from $source, ${speakable(ageOnly(i.readingAgeText))}"
            if (i.readingClockText.isNotEmpty()) spoken += "taken at ${i.readingClockText}"
        } else {
            spoken += "Glucose, no reading"
        }
        spokenLabel = spoken.joinToString(", ")
    }

    companion object {
        const val NO_VALUE = Words.NO_VALUE
        const val UNKNOWN_TREND = "Unknown"

        /** "1h 1m ago · stale" -> "1h 1m ago": the qualifier says what the line already says. */
        fun ageOnly(ageText: String): String = ageText.split(" · ").first()

        fun isUrgent(zoneName: String): Boolean = zoneName == "UrgentLow" || zoneName == "UrgentHigh"

        /**
         * The arrow for the shared module's trend level name. Null for
         * "Unknown" and for any level this build does not know; the screen
         * then shows the shared arrow character as it is, so a direction is
         * never guessed.
         */
        fun trendArrow(level: String): Pair<ArrowDirection, Boolean>? = when (level) {
            "RisingFast" -> ArrowDirection.Up to true
            "Rising" -> ArrowDirection.Up to false
            "RisingSlightly" -> ArrowDirection.UpRight to false
            "Steady" -> ArrowDirection.Right to false
            "FallingSlightly" -> ArrowDirection.DownRight to false
            "Falling" -> ArrowDirection.Down to false
            "FallingFast" -> ArrowDirection.Down to true
            else -> null
        }

        private fun speakable(text: String): String = Words.speakable(
            text.replace("mg/dL", "milligrams per deciliter").replace("mmol/L", "millimoles per liter"),
        )
    }
}

/** Which way a trend arrow points. Drawn once, or twice for the CGM double arrow. */
enum class ArrowDirection { Up, UpRight, Right, DownRight, Down }

/** A minus before a number as a true minus sign (−5), not a hyphen. */
private fun String.trueMinus(): String = replace(Regex("-(?=\\d)"), "\u2212")
