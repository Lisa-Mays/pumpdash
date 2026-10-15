package com.pumpdash.core.presentation

import com.pumpdash.core.dashboard.DisplayModel

/**
 * What the History screen lists. Events come from the shared event log at
 * their own times (not the chart's slot times), newest first, with every
 * time, amount and age as the shared module wrote it.
 */
class HistoryContent(i: Input) {

    data class Event(
        val epochSeconds: Long,
        /** ChartEventType name: Food, Correction, AutoCorrection, Suspend, SiteChange. */
        val type: String,
        val timeText: String,
        val dayText: String,
        val unitsText: String,
        val carbsText: String,
    )

    data class Input(
        val events: List<Event>,
        val extendedBolusText: String,
        val siteAgeText: String,
        val cgmSessionAgeText: String,
        val lastChargeText: String,
        val pumpDataText: String,
        /** The shared module's pump freshness, judged by the pump's own report time. */
        val pumpFreshness: String,
        /** "9:30 PM", "10/4 9:30 PM", or "". */
        val pumpDataClockText: String,
    ) {
        companion object {
            /** The event log and pump fields of a DisplayModel, as they come. */
            fun from(d: DisplayModel) = Input(
                events = d.eventLog.map { Event(it.epochSeconds, it.type, it.timeText, it.dayText, it.unitsText, it.carbsText) },
                extendedBolusText = d.extendedBolusText,
                siteAgeText = d.siteAgeText,
                cgmSessionAgeText = d.cgmSessionAgeText,
                lastChargeText = d.lastChargeText,
                pumpDataText = d.pumpDataText,
                pumpFreshness = d.pumpFreshness,
                pumpDataClockText = d.pumpDataClockText,
            )
        }
    }

    data class Row(
        val id: String,
        val symbol: String,
        val title: String,
        /** "30 g · 3 u", "1.25 u", or "". */
        val detail: String,
        /** "8:00 AM", or an age such as "2d 4h ago". */
        val time: String,
        val spoken: String,
    )

    data class Day(val id: String, val title: String, val rows: List<Row>)

    /** An extended bolus the pump reports as still running. */
    val running: Row?
    /** Events grouped by day, newest day first. */
    val days: List<Day>
    /** Most recent site change, sensor start and battery charge, as ages. */
    val latest: List<Row>
    val hasData: Boolean
    /** Pump data exists but the log has no events in its 24 hours. */
    val isEmpty: Boolean
    val staleNotice: String?
    val footer: String

    init {
        hasData = i.pumpDataText != NO_VALUE
        val isStale = hasData && SourceFreshness.of(i.pumpFreshness) == SourceFreshness.Delayed
        running = if (i.extendedBolusText.isEmpty()) null else Row(
            id = "running-extended", symbol = "timer",
            title = if (isStale) "Extended bolus running at last report" else "Extended bolus running",
            detail = i.extendedBolusText, time = "",
            spoken = "Extended bolus running, ${Words.speakable(i.extendedBolusText)}",
        )

        val grouped = mutableListOf<Day>()
        var currentTitle: String? = null
        var currentRows = mutableListOf<Row>()
        i.events.forEachIndexed { index, e ->
            val detail = listOf(e.carbsText, e.unitsText).filter { it.isNotEmpty() }.joinToString(" · ")
            val title = title(e.type)
            var spoken = title
            if (detail.isNotEmpty()) spoken += ", ${Words.speakable(detail)}"
            spoken += ", ${e.dayText} ${e.timeText}"
            val row = Row("${e.epochSeconds}-${e.type}-$index", symbol(e.type), title, detail, e.timeText, spoken)
            if (currentTitle == e.dayText) {
                currentRows += row
            } else {
                currentTitle?.let { grouped += Day(it, it, currentRows) }
                currentTitle = e.dayText
                currentRows = mutableListOf(row)
            }
        }
        currentTitle?.let { grouped += Day(it, it, currentRows) }
        days = grouped

        latest = listOf(
            listOf("site", "bandage", "Site changed", i.siteAgeText),
            listOf("sensor", "sensor.tag.radiowaves.forward", "Sensor started", i.cgmSessionAgeText),
            listOf("charge", "battery.100percent.bolt", "Battery charged", i.lastChargeText),
        ).filter { it[3] != NO_VALUE }.map {
            Row(it[0], it[1], it[2], "", it[3], "${it[2]}, ${Words.speakable(it[3])}")
        }

        isEmpty = hasData && i.events.isEmpty()
        staleNotice = if (isStale)
            "Only events up to the pump's last report, ${i.pumpDataText}, are listed. Anything since then appears after the next upload."
        else null
        val whenText = if (i.pumpDataClockText.isEmpty()) i.pumpDataText else "${i.pumpDataText} (${i.pumpDataClockText})"
        footer = if (!hasData) "No pump data yet." else
            "The pump's log of the last 24 hours, as of pump data $whenText. " +
                "An extended bolus is listed as a bolus once its extended part finishes."
    }

    companion object {
        const val NO_VALUE = Words.NO_VALUE

        fun title(type: String): String = when (type) {
            "Food" -> "Meal bolus"
            "Correction" -> "Correction bolus"
            "AutoCorrection" -> "Control-IQ correction"
            "Suspend" -> "Insulin suspended"
            "SiteChange" -> "Site change"
            else -> type
        }

        /** One symbol per event type, shared with the chart's markers. */
        fun symbol(type: String): String = when (type) {
            "Food" -> "fork.knife"
            "Correction" -> "syringe"
            "AutoCorrection" -> "wand.and.stars"
            "Suspend" -> "pause.circle"
            "SiteChange" -> "bandage"
            else -> "circle"
        }
    }
}
