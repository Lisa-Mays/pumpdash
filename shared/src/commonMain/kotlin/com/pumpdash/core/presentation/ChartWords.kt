package com.pumpdash.core.presentation

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * What a screen reader says for the glucose chart, and the words its readout
 * uses. Values are the plotted whole mg/dL numbers as they come; nothing is
 * converted or averaged.
 */
object ChartWords {

    /** The zone in words, from the shared module's zone name, or "" for one this build does not know. */
    fun zoneWord(zoneName: String): String = when (zoneName) {
        "UrgentLow" -> "urgent low"
        "Low" -> "low"
        "InRange" -> "in range"
        "High" -> "high"
        "UrgentHigh" -> "urgent high"
        else -> ""
    }

    fun unitWords(mmol: Boolean): String = if (mmol) "millimoles per liter" else "milligrams per deciliter"

    /** A reading in the chosen unit: whole mg/dL, or one decimal mmol/L. */
    fun number(value: Double, mmol: Boolean): String =
        if (mmol) Words.oneDecimal(value) else value.roundToInt().toString()

    /** One reading: "131 milligrams per deciliter, in range". */
    fun pointValue(value: Double, zoneName: String, mmol: Boolean = false): String {
        val word = zoneWord(zoneName)
        val num = "${number(value, mmol)} ${unitWords(mmol)}"
        return if (word.isEmpty()) num else "$num, $word"
    }

    /** "Glucose chart, last 3 hours". */
    fun label(hours: Int): String = "Glucose chart, last $hours ${if (hours == 1) "hour" else "hours"}"

    /** "36 readings, lowest 98, highest 142 milligrams per deciliter. Newest 131 at 9:40 PM, in range." */
    fun summary(values: List<Double>, zones: List<String>, newestTime: String, mmol: Boolean = false): String {
        val newest = values.lastOrNull() ?: return "No readings in this window"
        val lowest = values.min()
        val highest = values.max()
        val unit = unitWords(mmol)
        val count = if (values.size == 1) "1 reading" else "${values.size} readings"
        val range = if (lowest == highest) "${number(lowest, mmol)} $unit"
        else "lowest ${number(lowest, mmol)}, highest ${number(highest, mmol)} $unit"
        val word = zoneWord(zones.lastOrNull() ?: "")
        val at = if (newestTime.isEmpty()) "" else " at $newestTime"
        val latest = if (word.isEmpty()) "Newest ${number(newest, mmol)}$at" else "Newest ${number(newest, mmol)}$at, $word"
        return "$count, $range. $latest."
    }

    /** A basal rate as written on screen: "0.85 u/h". */
    fun basalText(rate: Double): String = "${Words.trimmed(rate)} u/h"

    /** One basal step: "0.85 units per hour". */
    fun basalValue(rate: Double): String = Words.speakable(basalText(rate))
}

/**
 * The glucose zones the app colours by, as ranges of whole mg/dL values, read
 * from the four thresholds in DisplayModel. Matches GlucoseMath.zoneFor: in
 * range (low..high) is checked first, so when the urgent-low threshold equals
 * the low threshold the threshold value itself is in range; and a zone with
 * no values is left out rather than shown empty.
 */
object GlucoseZoneRows {

    data class Row(
        /** Zone name as the shared module sends it ("UrgentLow" ... "UrgentHigh"). */
        val id: String,
        val title: String,
        /** "55 or below", "56–69", "70–180", "181–250", "above 250". */
        val range: String,
        val spoken: String,
    )

    fun rows(urgentLow: Int, low: Int, high: Int, urgentHigh: Int): List<Row> {
        val urgentLowTop = min(urgentLow, low - 1)
        val rows = mutableListOf(
            Row("UrgentLow", "Urgent low", "$urgentLowTop or below", "Urgent low, $urgentLowTop or below"),
        )
        if (urgentLowTop + 1 <= low - 1) {
            rows += Row("Low", "Low", "${urgentLowTop + 1}–${low - 1}", "Low, ${urgentLowTop + 1} to ${low - 1}")
        }
        rows += Row("InRange", "In range", "$low–$high", "In range, $low to $high")
        if (high + 1 <= urgentHigh) {
            rows += Row("High", "High", "${high + 1}–$urgentHigh", "High, ${high + 1} to $urgentHigh")
        }
        rows += Row("UrgentHigh", "Urgent high", "above $urgentHigh", "Urgent high, above $urgentHigh")
        return rows
    }
}

/**
 * Lays out the chart's event symbols in one row, as on the desktop board. A
 * symbol sits at its own time wherever it has room. Symbols that would touch
 * are fanned out side by side, centred on their mean time, so a cluster stays
 * where it happened and every symbol in it stays visible. The row is never
 * split into extra rows, and no label is drawn.
 */
object EventLaneLayout {

    private class Cluster(val size: Int, val sum: Double) {
        val span: Double get() = (size - 1).toDouble()
    }

    /**
     * [x]: each symbol's own centre on the plot, in any order (equal values
     * keep their input order). Returns each symbol's drawn centre, in input
     * order. Only when the row cannot hold every symbol side by side do they
     * overlap, evenly, across the full width.
     */
    fun spread(x: List<Double>, plotWidth: Double, glyphWidth: Double, gap: Double): List<Double> {
        if (x.isEmpty()) return emptyList()
        val width = max(1.0, plotWidth)
        val count = x.size.toDouble()
        // Centre-to-centre distance between neighbours; squeezed only when the row is full.
        val pitch = min(glyphWidth + gap, width / count)
        // Where a symbol's centre may go: its whole width stays on the plot.
        val lo = min(glyphWidth / 2, width / 2)
        val hi = max(width - glyphWidth / 2, lo)

        val order = x.indices.sortedWith(compareBy<Int> { x[it] }.thenBy { it })

        fun centre(c: Cluster): Double {
            val half = c.span * pitch / 2
            val low = lo + half
            val high = hi - half
            if (low > high) return (lo + hi) / 2
            return min(max(c.sum / c.size, low), high)
        }

        val clusters = mutableListOf<Cluster>()
        for (i in order) {
            clusters += Cluster(1, x[i])
            // Merge backwards while the newest cluster's first symbol would sit
            // closer than one pitch to the previous cluster's last symbol.
            while (clusters.size >= 2) {
                val last = clusters[clusters.size - 1]
                val prev = clusters[clusters.size - 2]
                val lastStart = centre(last) - last.span * pitch / 2
                val prevEnd = centre(prev) + prev.span * pitch / 2
                if (lastStart - prevEnd >= pitch - 1e-9) break
                clusters.removeAt(clusters.size - 1)
                clusters.removeAt(clusters.size - 1)
                clusters += Cluster(prev.size + last.size, prev.sum + last.sum)
            }
        }

        val out = DoubleArray(x.size)
        var k = 0
        for (c in clusters) {
            val first = centre(c) - c.span * pitch / 2
            for (j in 0 until c.size) {
                out[order[k]] = first + j * pitch
                k += 1
            }
        }
        return out.toList()
    }
}
