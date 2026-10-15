package com.pumpdash.core.presentation

import com.pumpdash.core.dashboard.AgeTier
import com.pumpdash.core.dashboard.DisplayModel

/**
 * What the four daily metrics say: the 24-hour average, time in range,
 * insulin on board and carbs today. Every number is the shared module's text
 * as it comes; a trailing unit it wrote ("2.35 u") is only split off so the
 * unit can be drawn smaller. Nothing is computed.
 */
class DayStatsContent(i: Input) {

    /** The DisplayModel fields the metrics read. */
    data class Input(
        val averageText: String,
        val timeInRangeText: String,
        val timeInRangePercent: Int,
        val lowLine: Int,
        val highLine: Int,
        val iobText: String,
        /** The shared module's AgeTier for IOB, by the age of the pump report it came from. */
        val iobAgeTier: String,
        /** "4m ago" since that report, or "" without a report time. */
        val iobAgeText: String,
        val carbsText: String,
        val pumpDataText: String,
        /** The shared module's pump freshness, judged by the pump's own report time. */
        val pumpFreshness: String,
        /** The pump has reported since midnight; otherwise today's carbs are unknown. */
        val carbsCoverToday: Boolean,
        /** Hours of the last 24 with readings. */
        val statsCoverageHours: Int,
        val showMmol: Boolean = false,
        val averageMmolText: String = NO_VALUE,
        /** Target band in mmol/L, e.g. "3.9–10.0". */
        val rangeMmolText: String = "",
    ) {
        companion object {
            /** The day-metric fields of a DisplayModel, as they come. */
            fun from(d: DisplayModel, showMmol: Boolean = false) = Input(
                averageText = d.averageText,
                timeInRangeText = d.timeInRangeText,
                timeInRangePercent = d.timeInRangePercent,
                lowLine = d.lowLine,
                highLine = d.highLine,
                iobText = d.iobText,
                iobAgeTier = d.iobAgeTier,
                iobAgeText = d.iobAgeText,
                carbsText = d.carbsText,
                pumpDataText = d.pumpDataText,
                pumpFreshness = d.pumpFreshness,
                carbsCoverToday = d.carbsCoverToday,
                statsCoverageHours = d.statsCoverageHours,
                showMmol = showMmol,
                averageMmolText = d.averageMmolText,
                rangeMmolText = d.rangeMmolText,
            )
        }
    }

    enum class Kind { Average, TimeInRange, Iob, Carbs }

    data class Metric(
        val kind: Kind,
        val label: String,
        /** The number as the shared module wrote it, or "---". */
        val value: String,
        /** Drawn beside the value; null when there is no value. */
        val unit: String?,
        val available: Boolean,
        /** Grey value: unavailable, or a pump value that is no longer current. */
        val valueIsMuted: Boolean,
        /** Where the number comes from, or why there is none. */
        val subtitle: String,
        val subtitleIsWarning: Boolean,
        /** "Est." when the value was projected rather than reported. */
        val badge: String?,
        /** Share of the day in range, for the bar; time in range only. */
        val barFraction: Double?,
        val spokenLabel: String,
        val spokenValue: String,
        /** How old the value's report is, as a colour; null for values judged otherwise. IOB only. */
        val ageTier: AgeTier? = null,
    )

    val metrics: List<Metric>

    fun metric(kind: Kind): Metric = metrics.firstOrNull { it.kind == kind } ?: Metric(
        kind, "", NO_VALUE, null, false, true, "", false, null, null, "", "Not available",
    )

    init {
        val pumpAge = if (i.pumpDataText == NO_VALUE) null else i.pumpDataText
        // Anything but fresh is never presented as current.
        val pumpIsStale = SourceFreshness.of(i.pumpFreshness) != SourceFreshness.Fresh
        val partial = i.statsCoverageHours < FULL_COVERAGE_HOURS
        val coverage = "${i.statsCoverageHours} h of readings"
        val spokenCoverage = "${i.statsCoverageHours} hours of readings"

        val unit = unit(i.showMmol)
        val unitSpoken = if (i.showMmol) "millimoles per liter" else "milligrams per deciliter"

        // 24-hour average: mg/dL and mmol/L go "---" together, so either text gates availability.
        val averageAvailable = i.averageText != NO_VALUE
        val averageValue = if (i.showMmol) i.averageMmolText else i.averageText
        val average = Metric(
            kind = Kind.Average,
            label = "24-hour average",
            value = averageValue,
            unit = if (averageAvailable) unit else null,
            available = averageAvailable,
            valueIsMuted = !averageAvailable,
            subtitle = if (averageAvailable) (if (partial) "From $coverage" else "Last 24 hours") else "Not enough readings",
            subtitleIsWarning = false,
            badge = null,
            barFraction = null,
            spokenLabel = "24-hour average glucose",
            spokenValue = if (averageAvailable) "$averageValue $unitSpoken${if (partial) ", from $spokenCoverage" else ""}"
            else "Not available, not enough readings",
        )

        val tirAvailable = i.timeInRangeText != NO_VALUE
        val range = if (i.showMmol && i.rangeMmolText.isNotEmpty()) "${i.rangeMmolText} $unit" else "${i.lowLine}–${i.highLine} $unit"
        val rangeSpoken = if (i.showMmol && i.rangeMmolText.isNotEmpty())
            "${i.rangeMmolText.replace("–", " to ")} $unitSpoken"
        else "between ${i.lowLine} and ${i.highLine} $unitSpoken"
        val timeInRange = Metric(
            kind = Kind.TimeInRange,
            label = "Time in range",
            value = i.timeInRangeText,
            unit = if (tirAvailable) "%" else null,
            available = tirAvailable,
            valueIsMuted = !tirAvailable,
            subtitle = if (tirAvailable) "$range · ${if (partial) coverage else "24 h"}" else "Not enough readings",
            subtitleIsWarning = false,
            badge = null,
            // Never drawn for "---": a missing value must not show as an empty (zero) bar.
            barFraction = if (tirAvailable) (i.timeInRangePercent / 100.0).coerceIn(0.0, 1.0) else null,
            spokenLabel = "Time in range, last 24 hours",
            spokenValue = if (tirAvailable) "${i.timeInRangeText} percent, $rangeSpoken${if (partial) ", from $spokenCoverage" else ""}"
            else "Not available, not enough readings",
        )

        // IOB: always the pump's own number, at any age, never estimated or hidden.
        // Its colour (ageTier) says how old the report is; the subtitle says it in words.
        val iobAvailable = i.iobText != NO_VALUE
        val iobSplit = if (iobAvailable) Words.split(i.iobText) else NO_VALUE to null
        val iobSubtitle = when {
            !iobAvailable -> "No pump data"
            // A value with no report time: shown red, never presented as current.
            i.iobAgeText.isEmpty() -> "Pump report · time unknown"
            else -> "Pump report · ${i.iobAgeText}"
        }
        val iob = Metric(
            kind = Kind.Iob,
            label = "Insulin on board",
            value = iobSplit.first,
            unit = if (iobAvailable) iobSplit.second else null,
            available = iobAvailable,
            valueIsMuted = !iobAvailable,
            subtitle = iobSubtitle,
            subtitleIsWarning = false,
            badge = null,
            barFraction = null,
            spokenLabel = "Insulin on board",
            spokenValue = if (iobAvailable) "${Words.speakable(i.iobText)}, ${Words.speakable(iobSubtitle)}"
            else "Not available, ${iobSubtitle.lowercase()}",
            ageTier = if (iobAvailable) ageTierOf(i.iobAgeTier) else null,
        )

        // Today's carbs are known only up to the pump's last report: with no
        // report since midnight, "0 g" would mean no data, not no carbs.
        val carbsReported = i.carbsText != NO_VALUE
        val carbsAvailable = carbsReported && i.carbsCoverToday
        val carbsSplit = if (carbsAvailable) Words.split(i.carbsText) else NO_VALUE to null
        val carbsSubtitle = when {
            carbsReported && !i.carbsCoverToday -> "No pump data yet today"
            !carbsAvailable -> "No pump data"
            pumpAge != null -> if (pumpIsStale) "Last pump data · $pumpAge" else "Pump data · $pumpAge"
            else -> "From pump"
        }
        val carbs = Metric(
            kind = Kind.Carbs,
            label = "Carbs today",
            value = carbsSplit.first,
            unit = if (carbsAvailable) carbsSplit.second else null,
            available = carbsAvailable,
            valueIsMuted = !carbsAvailable || pumpIsStale,
            subtitle = carbsSubtitle,
            subtitleIsWarning = carbsAvailable && pumpIsStale,
            badge = null,
            barFraction = null,
            spokenLabel = "Carbs today",
            spokenValue = if (carbsAvailable) "${Words.speakable(i.carbsText)}, ${Words.speakable(carbsSubtitle)}"
            else "Not available, ${carbsSubtitle.lowercase()}",
        )

        metrics = listOf(average, timeInRange, iob, carbs)
    }

    companion object {
        const val NO_VALUE = Words.NO_VALUE

        /** Below this, the 24-hour figures say how many hours of readings they come from. */
        const val FULL_COVERAGE_HOURS = 20

        /** The glucose unit label for the current setting. */
        fun unit(mmol: Boolean): String = if (mmol) "mmol/L" else "mg/dL"
    }
}
