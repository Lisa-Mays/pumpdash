package com.pumpdash.core.presentation

import com.pumpdash.core.dashboard.AgeTier
import com.pumpdash.core.dashboard.DisplayModel

/**
 * What the pump summary and the Pump screen say, decided from DisplayModel
 * values. Every value is the shared module's text as it comes; every
 * Ok/Warn/Danger tier is the shared module's, and so is the freshness, judged
 * from the Pump Data Timestamp (the pump's own time for its newest data). Missing arrives as "---" and stays "---"; a
 * real zero ("0 u/h") is shown as a value. Insulin remaining is a
 * calculation, never a cartridge reading: a zero is the calculation's floor
 * and is said so, not shown as empty.
 */
class PumpStatusContent(i: Input) {

    data class Input(
        val batteryText: String,
        val batteryLevel: String,
        val lastChargeText: String,
        val insulinText: String,
        val insulinLevel: String,
        val insulinIsEstimated: Boolean,
        val iobText: String,
        /** The shared module's AgeTier for IOB, by the age of the pump report it came from. */
        val iobAgeTier: String,
        /** "4m ago" since that report, or "" without a report time. */
        val iobAgeText: String,
        val basalText: String,
        val controlIqText: String,
        val userModeText: String,
        val lastBolusText: String,
        val lastBolusType: String,
        val extendedBolusText: String,
        val siteAgeText: String,
        val cgmSessionAgeText: String,
        val lastUploadText: String,
        val lastUploadLevel: String,
        val pumpDataText: String,
        val pumpDataLevel: String,
        /** The shared module's pump freshness: "Fresh", "Delayed" or "Unavailable". */
        val pumpFreshness: String,
        /** The Pump Data Timestamp, the pump's own time for its newest data: "9:30 PM", "10/4 9:30 PM", or "". */
        val pumpDataClockText: String,
        /** The log has no report time; the age shown is the upload's. */
        val pumpDataTimeIsUpload: Boolean,
        /** "9:32 PM", "10/4 9:32 PM", or "". */
        val lastUploadClockText: String,
        /** "2m ago" since Tandem last answered, or "". */
        val pumpCheckedText: String,
        val insulinAtFloor: Boolean,
        val insulinRoundsToZero: Boolean,
        /** "Today", "Yesterday", "8/16", or "": the day of the last bolus's clock time. */
        val lastBolusDayText: String,
        /** "around every 5 minutes", the upload interval the shared module expects. */
        val uploadCadenceText: String = "around every 5 minutes",
        /** The expected upload interval in minutes; 0 while the rhythm is still being learned. */
        val uploadIntervalMinutes: Int = 5,
        val siteDueText: String = NO_VALUE,
        val siteDueLevel: String = "Ok",
        val siteDueClockText: String = "",
        val sensorDueText: String = NO_VALUE,
        val sensorDueLevel: String = "Ok",
        val sensorDueClockText: String = "",
        val siteChangeDays: Int = 3,
        val sensorDays: Int = 10,
        /** When the pump reported its IOB: "9:30 PM", "10/4 9:30 PM", or "". */
        val iobClockText: String = "",
        /** The Pump Data Received time, when PumpDash last got the data from Tandem: "9:31 PM", or "". */
        val checkedClockText: String = "",
        /** The shared module's AgeTier for the pump data age: the Pump screen shows its freshness only when Old (red). */
        val pumpDataAgeTier: String = AgeTier.Old.name,
        val basalIsZero: Boolean = false,
    ) {
        companion object {
            /** The pump fields of a DisplayModel, as they come. */
            fun from(d: DisplayModel) = Input(
                batteryText = d.batteryText,
                batteryLevel = d.batteryLevel,
                lastChargeText = d.lastChargeText,
                insulinText = d.insulinText,
                insulinLevel = d.insulinLevel,
                insulinIsEstimated = d.insulinIsEstimated,
                iobText = d.iobText,
                iobAgeTier = d.iobAgeTier,
                iobAgeText = d.iobAgeText,
                basalText = d.basalText,
                basalIsZero = d.basalIsZero,
                controlIqText = d.controlIqText,
                userModeText = d.userModeText,
                lastBolusText = d.lastBolusText,
                lastBolusType = d.lastBolusType,
                extendedBolusText = d.extendedBolusText,
                siteAgeText = d.siteAgeText,
                cgmSessionAgeText = d.cgmSessionAgeText,
                lastUploadText = d.lastUploadText,
                lastUploadLevel = d.lastUploadLevel,
                pumpDataText = d.pumpDataText,
                pumpDataLevel = d.pumpDataLevel,
                pumpFreshness = d.pumpFreshness,
                pumpDataClockText = d.pumpDataClockText,
                pumpDataTimeIsUpload = d.pumpDataTimeIsUpload,
                lastUploadClockText = d.lastUploadClockText,
                pumpCheckedText = d.pumpCheckedText,
                insulinAtFloor = d.insulinAtFloor,
                insulinRoundsToZero = d.insulinRoundsToZero,
                lastBolusDayText = d.lastBolusDayText,
                uploadCadenceText = d.pumpUploadCadenceText,
                uploadIntervalMinutes = d.pumpUploadCadenceMinutes,
                siteDueText = d.siteDueText,
                siteDueLevel = d.siteDueLevel,
                siteDueClockText = d.siteDueClockText,
                sensorDueText = d.sensorDueText,
                sensorDueLevel = d.sensorDueLevel,
                sensorDueClockText = d.sensorDueClockText,
                siteChangeDays = d.siteChangeDays,
                sensorDays = d.sensorDays,
                iobClockText = d.iobClockText,
                checkedClockText = d.checkedClockText,
                pumpDataAgeTier = d.pumpDataAgeTier,
            )
        }
    }

    /** The shared module's StatusLevel names. */
    enum class Level(val shared: String) {
        Ok("Ok"), Warn("Warn"), Danger("Danger");

        companion object {
            fun of(name: String): Level = entries.firstOrNull { it.shared == name } ?: Ok
        }
    }

    data class Item(
        val id: String,
        /** The symbol's name (the iPhone app's SF Symbol name); each app maps it to its own icon. */
        val symbol: String,
        val label: String,
        /** The shared module's text, or "---". */
        val value: String,
        val available: Boolean,
        /** Drawn in secondary text: missing, or a value whose meaning is limited (a calculation at its floor). */
        val valueIsMuted: Boolean,
        /** Secondary fact about the value ("Charged 3h ago", "Sleep"), or why it is not available. */
        val detail: String?,
        val level: Level,
        /** The tier in words, so colour is never the only signal. */
        val levelWord: String?,
        /** Projected forward from the pump's last report rather than reported. */
        val estimated: Boolean,
        val spoken: String,
        /** How old the value's report is, as a colour that replaces the tier and the last-known grey. IOB only. */
        val ageTier: AgeTier? = null,
        /** Keeps its tier colour when the pump data is old, instead of the last-known grey. Basal at 0 only. */
        val keepsLevelWhenStale: Boolean = false,
    )

    data class ItemGroup(
        val id: String,
        val title: String,
        val items: List<Item>,
        val footer: String,
    )

    /** "Pump data 26m ago", "Delayed · pump data 2h ago", "Report time unknown · uploaded 5m ago", or "No pump data yet". */
    val freshness: String
    val freshnessState: SourceFreshness
    val freshnessLevel: Level
    val hasData: Boolean
    /** The pump values are last known, not current. */
    val isStale: Boolean
    val staleNotice: String?
    /** "Pump Data Timestamp: 9:30 PM" (the pump's own time for its newest data) and "Pump Data Received: 9:31 PM" (the app's check). */
    val timeLines: List<String>
    /**
     * The Pump screen shows [freshness] above [timeLines] only when there is no
     * pump data or it is red (the same rule as the line at the top of Home), or
     * when there is no time to show.
     */
    val showsFreshness: Boolean
    val spokenFreshness: String
    /** Home pump card: reservoir, battery, site changed. */
    val summary: List<Item>
    /** "Control-IQ On · Sleep", or null without it. */
    val controlNote: String?
    /** Shown on Home only while an extended bolus is running. */
    val summaryNote: String?
    /** Pump screen: Device, Insulin delivery, Consumables. */
    val groups: List<ItemGroup>
    /**
     * Items the Pump screen does not list but cards and the board still use:
     * the pump's upload and the app's check, which its top lines already say.
     */
    val otherItems: List<Item>
    val spokenSummary: String

    /** Every item, by id: the Pump screen's groups flattened, then [otherItems]. */
    fun item(id: String): Item = (groups.flatMap { it.items } + otherItems).firstOrNull { it.id == id }
        ?: Item(id, "", "", NO_VALUE, false, true, null, Level.Ok, null, false, "Not available")

    init {
        hasData = i.pumpDataText != NO_VALUE
        freshnessState = if (hasData) SourceFreshness.of(i.pumpFreshness) else SourceFreshness.Unavailable
        isStale = freshnessState == SourceFreshness.Delayed
        freshnessLevel = Level.of(i.pumpDataLevel)
        freshness = when {
            !hasData -> "No pump data yet"
            i.pumpDataTimeIsUpload -> "Report time unknown · uploaded ${i.pumpDataText}"
            isStale -> "Delayed · pump data ${i.pumpDataText}"
            else -> "Pump data ${i.pumpDataText}"
        }
        staleNotice = when {
            hasData && i.pumpDataTimeIsUpload -> "The pump log has no report time, so these values carry the last upload time and may be older."
            isStale -> "These are the last values the pump uploaded, not current readings."
            else -> null
        }

        fun item(
            id: String, symbol: String, label: String, value: String,
            detail: String? = null, level: String = "Ok", words: Pair<String, String>? = null,
            estimated: Boolean = false, spokenLabel: String? = null,
            withheld: Boolean = false, unavailableReason: String? = null,
            noTier: Boolean = false, muted: Boolean = false, ageTier: AgeTier? = null,
            keepsLevelWhenStale: Boolean = false,
        ): Item {
            val available = value != NO_VALUE && !withheld
            val shownValue = if (available) value else NO_VALUE
            // No tier, no estimate mark and no detail on a missing value; only why it is missing.
            val tier = if (available && !noTier) Level.of(level) else Level.Ok
            val word = when (tier) {
                Level.Ok -> null
                Level.Warn -> words?.first
                Level.Danger -> words?.second
            }
            val shownDetail = if (available) detail else unavailableReason
            var spoken = "${spokenLabel ?: label}, ${if (available) Words.speakable(shownValue) else "not available"}"
            if (available && estimated) spoken += ", estimated"
            if (word != null) spoken += ", ${word.lowercase()}"
            if (shownDetail != null) spoken += ", ${Words.speakable(shownDetail)}"
            return Item(
                id = id, symbol = symbol, label = label, value = shownValue, available = available,
                valueIsMuted = !available || muted, detail = shownDetail, level = tier, levelWord = word,
                estimated = available && estimated, spoken = spoken, ageTier = if (available) ageTier else null,
                keepsLevelWhenStale = available && keepsLevelWhenStale,
            )
        }

        val low = "Low" to "Very low"
        val battery = item(
            "battery", "battery.75percent", "Battery", i.batteryText,
            detail = if (i.lastChargeText == NO_VALUE) null else "Charged ${i.lastChargeText}",
            level = i.batteryLevel, words = low,
        )
        // A calculation at its floor says the logged delivery reached the fill,
        // not that the cartridge is empty: no tier, muted, and said in words.
        val reservoirDetail = when {
            i.insulinAtFloor -> "Calculated, not measured"
            i.insulinRoundsToZero -> "Under 0.5 u, calculated"
            else -> null
        }
        val reservoir = item(
            "reservoir", "cross.vial", "Reservoir", i.insulinText,
            detail = reservoirDetail, level = i.insulinLevel, words = low,
            estimated = i.insulinIsEstimated, spokenLabel = "Reservoir, insulin remaining",
            noTier = i.insulinAtFloor, muted = i.insulinAtFloor,
        )
        val controlIq = item(
            "controliq", "point.3.filled.connected.trianglepath.dotted", "Control-IQ", i.controlIqText,
            detail = if (i.userModeText == NO_VALUE) null else i.userModeText,
        )
        val upload = item(
            "upload", "icloud.and.arrow.up", "Pump Data Timestamp", i.lastUploadText,
            detail = if (i.lastUploadClockText.isEmpty()) null else "At ${i.lastUploadClockText}",
            level = i.lastUploadLevel, words = "Delayed" to "Very delayed",
        )
        val checked = item(
            "checked", "arrow.clockwise", "Pump Data Received",
            if (i.pumpCheckedText.isEmpty()) NO_VALUE else i.pumpCheckedText,
            unavailableReason = "Not checked yet",
        )
        // The pump's own IOB at any age, never estimated or hidden. Its colour
        // and its word say how old the report is: green to 10 minutes, yellow
        // to 15, red after (or with no report time). No clock time of its own:
        // the Pump screen names only the Pump Data Timestamp and Received times.
        val iobTier = ageTierOf(i.iobAgeTier)
        val iobTimeKnown = i.iobAgeText.isNotEmpty()
        val iobLevel = when (iobTier) {
            AgeTier.Fresh -> "Ok"
            AgeTier.Aging -> "Warn"
            AgeTier.Old -> "Danger"
        }
        val iob = item(
            "iob", "drop.circle", "Insulin on board", i.iobText,
            level = iobLevel,
            words = "Over 10 min old" to (if (iobTimeKnown) "Over 15 min old" else "Time unknown"),
            ageTier = iobTier,
        )
        // No basal going in is red, however old the report.
        val basal = item(
            "basal", "chart.line.flattrend.xyaxis", "Basal rate", i.basalText,
            level = if (i.basalIsZero) "Danger" else "Ok", words = "No basal" to "No basal",
            keepsLevelWhenStale = i.basalIsZero,
        )
        // The pump log covers a week: the clock time alone could read as today.
        val bolusDetail = listOf(i.lastBolusDayText, i.lastBolusType).filter { it.isNotEmpty() }.joinToString(" · ")
        val lastBolus = item(
            "bolus", "syringe", "Last bolus", i.lastBolusText,
            detail = bolusDetail.ifEmpty { null },
        )
        // "" from the shared module means no running extended bolus in the pump
        // data; with no pump data at all it is unknown, not "none".
        val extendedValue = i.extendedBolusText.ifEmpty { if (hasData) "None reported" else NO_VALUE }
        val extended = item("extended", "timer", "Extended bolus", extendedValue)
        val site = item("site", "bandage", "Site changed", i.siteAgeText, spokenLabel = "Infusion site changed")
        val sensor = item("sensor", "sensor.tag.radiowaves.forward", "Sensor started", i.cgmSessionAgeText)
        // The countdowns: "due now" and "overdue" say the tier in words, so no extra word is added.
        val siteDue = item(
            "siteDue", "calendar.badge.clock", "Next site change", i.siteDueText,
            detail = if (i.siteDueClockText.isEmpty()) null else "Due ${i.siteDueClockText}",
            level = i.siteDueLevel, spokenLabel = "Next infusion site change",
        )
        val sensorDue = item(
            "sensorDue", "calendar.badge.clock", "Sensor due", i.sensorDueText,
            detail = if (i.sensorDueClockText.isEmpty()) null else "Due ${i.sensorDueClockText}",
            level = i.sensorDueLevel, spokenLabel = "Sensor change due",
        )

        // The consumables to watch, on Home; everything else is on the Pump screen.
        summary = listOf(reservoir, battery, site)
        controlNote = if (controlIq.available)
            listOfNotNull("Control-IQ ${controlIq.value}", controlIq.detail).joinToString(" · ") else null

        summaryNote = when {
            i.extendedBolusText.isEmpty() -> null
            isStale -> "${i.extendedBolusText}, as of the last pump data"
            else -> i.extendedBolusText
        }

        // Two moments, each named once: the pump's own time for its newest data, and
        // when PumpDash got it from Tandem. A log with no event has no pump time.
        val lines = mutableListOf<String>()
        if (hasData) {
            if (i.pumpDataTimeIsUpload) lines += "Pump Data Timestamp: unknown"
            else if (i.pumpDataClockText.isNotEmpty()) lines += "Pump Data Timestamp: ${i.pumpDataClockText}"
        }
        if (i.checkedClockText.isNotEmpty()) lines += "Pump Data Received: ${i.checkedClockText}"
        timeLines = lines
        showsFreshness = !hasData || lines.isEmpty() || ageTierOf(i.pumpDataAgeTier) == AgeTier.Old
        spokenFreshness = ((if (showsFreshness) listOf(freshness) else emptyList()) + lines)
            .joinToString(", ") { Words.speakable(it) }

        val asOf = when {
            !hasData -> "No pump data yet."
            i.pumpDataTimeIsUpload -> "Report time unknown; last upload ${i.pumpDataText}."
            isStale -> "Delayed: last pump data ${i.pumpDataText}."
            else -> "As of pump data ${i.pumpDataText}."
        }
        groups = listOf(
            ItemGroup(
                "device", "Device", listOf(battery, reservoir),
                "$asOf The pump uploads ${i.uploadCadenceText}. The reservoir is calculated from the cartridge fill and the delivery in the pump log; PumpDash cannot read the cartridge.",
            ),
            ItemGroup("delivery", "Insulin delivery", listOf(iob, basal, controlIq, lastBolus, extended), asOf),
            ItemGroup(
                "consumables", "Consumables", listOf(site, siteDue, sensor, sensorDue),
                (if (hasData) "$asOf A change made since then shows after the next upload." else asOf) +
                    " Due times count ${Words.days(i.siteChangeDays)} from a site change and ${Words.days(i.sensorDays)} from a sensor start, as set in Settings.",
            ),
        )

        otherItems = listOf(upload, checked)

        val note = summaryNote?.let { "extended bolus running, ${Words.speakable(it)}" }
        spokenSummary = (listOf("Pump", Words.speakable(freshness)) + summary.map { it.spoken } +
            listOfNotNull(controlNote, note, staleNotice)).joinToString(", ")
    }

    companion object {
        const val NO_VALUE = Words.NO_VALUE
    }
}
