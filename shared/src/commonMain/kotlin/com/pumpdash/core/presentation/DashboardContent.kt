package com.pumpdash.core.presentation

import com.pumpdash.core.dashboard.AgeTier
import com.pumpdash.core.dashboard.DisplayModel
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The single-screen dashboard, laid out like the desktop board in phone form:
 * large tiles (by default IOB, pump charge, cartridge insulin), the top bar
 * (last bolus, pump data), the glucose reading and chart, then the bottom bar
 * (site, sensor, pump mode). The user's Home layout can move, add or
 * remove board items. Every item opens its detail card in the twelve cards
 * below, except Site and Sensor, which a tap switches between since and until.
 *
 * Built only from the other content types and DisplayModel values as they
 * come. Nothing here measures, converts or calculates; every value, age, tier
 * and estimate mark is one the shared module or the existing content rules
 * already decided. The one rule of its own is the pump report age's colour,
 * which only colours an age the shared module counted.
 */
class DashboardContent(i: Input) {

    /** Stable destination for every overview element. [raw] is saved and used as an id; keep it stable. */
    enum class CardID(val raw: String, val title: String, val symbol: String, val needsPump: Boolean) {
        Glucose("glucose", "Glucose", "drop.fill", false),
        TimeInRange("timeInRange", "Time in range", "target", false),
        Average("average", "Average glucose", "chart.bar.xaxis", false),
        Iob("iob", "Insulin on board", "drop.circle", true),
        Carbs("carbs", "Carbs today", "fork.knife", true),
        Reservoir("reservoir", "Insulin remaining", "cross.vial", true),
        Bolus("bolus", "Last bolus", "syringe", true),
        Events("events", "Events", "list.bullet.rectangle", true),
        Battery("battery", "Battery", "battery.75percent", true),
        Sensor("sensor", "Sensor", "sensor.tag.radiowaves.forward", true),
        Site("site", "Infusion site", "bandage", true),
        Sync("sync", "Data synchronization", "arrow.triangle.2.circlepath", false);

        companion object {
            fun of(raw: String): CardID? = entries.firstOrNull { it.raw == raw }
        }
    }

    /** How a value is drawn. Colour is never the only signal: every non-normal tone comes with words. */
    enum class Tone {
        Normal,
        /** Current and on time: the pump report's age while it is recent (green). */
        Positive,
        /** Missing, last known, or a calculation at its floor. */
        Muted,
        Caution,
        Critical,
    }

    /** One reading for the glucose card's recent list, with its clock time formatted by the app. */
    data class Reading(
        val epochSeconds: Long,
        /** Whole mg/dL as plotted. */
        val value: Double,
        val zoneName: String,
        val timeText: String,
    )

    data class Input(
        val hero: GlucoseHeroContent,
        val day: DayStatsContent,
        val pump: PumpStatusContent,
        val pumpInput: PumpStatusContent.Input,
        val history: HistoryContent,
        /** The chart window's readings, oldest first. */
        val readings: List<Reading>,
        val lowLine: Int,
        val highLine: Int,
        val urgentLowLine: Int,
        val urgentHighLine: Int,
        val statsCoverageHours: Int,
        /** The shared module's carbs text ("45 g" or "---"). */
        val carbsText: String,
        /** The pump has reported since midnight; otherwise today's carbs are unknown. */
        val carbsCoverToday: Boolean,
        val readingAgeText: String,
        val readingClockText: String,
        /** Minutes since the pump report, as the shared module counted them for its text, or -1. */
        val pumpDataAgeMinutes: Int = -1,
        /** "1h ago" since the last bolus, or "". */
        val lastBolusAgeText: String = "",
        val glucoseSource: String,
        /** Dexcom Share is set up: a CGM-sourced reading came from it. */
        val cgmConfigured: Boolean = false,
        /** The app's check line, as the top bar shows it ("Checked 5 minutes ago"). */
        val checkLine: String,
        val problems: List<String>,
        /** Tandem is connected: the pump items and cards are shown. */
        val showsPump: Boolean,
        /** Show glucose figures in mmol/L. */
        val showMmol: Boolean = false,
        /** Target band in mmol/L ("3.9–10.0"), for the time-in-range card. */
        val rangeMmolText: String = "",
        /** Site and Sensor show the time until the next change instead of the time since the last (tapped to switch). */
        val siteShowsDue: Boolean = false,
        val sensorShowsDue: Boolean = false,
        /** Where each board item goes (Settings > Home layout). */
        val board: BoardLayout = BoardLayout.standard,
    ) {
        companion object {
            /**
             * Everything Home reads from one DisplayModel, the same way the
             * iPhone app builds it. [clock] formats a reading's time the way
             * the phone shows times ("9:40 PM").
             */
            fun from(
                d: DisplayModel,
                showMmol: Boolean,
                checkLine: String,
                problems: List<String>,
                showsPump: Boolean,
                siteShowsDue: Boolean,
                sensorShowsDue: Boolean,
                board: BoardLayout,
                clock: (Long) -> String,
            ): Input {
                val pumpInput = PumpStatusContent.Input.from(d)
                return Input(
                    hero = GlucoseHeroContent(GlucoseHeroContent.Input.from(d, showMmol)),
                    day = DayStatsContent(DayStatsContent.Input.from(d, showMmol)),
                    pump = PumpStatusContent(pumpInput),
                    pumpInput = pumpInput,
                    history = HistoryContent(HistoryContent.Input.from(d)),
                    readings = d.chartPoints.map { Reading(it.epochSeconds, it.value, it.zone, clock(it.epochSeconds)) },
                    lowLine = d.lowLine,
                    highLine = d.highLine,
                    urgentLowLine = d.urgentLowLine,
                    urgentHighLine = d.urgentHighLine,
                    statsCoverageHours = d.statsCoverageHours,
                    carbsText = d.carbsText,
                    carbsCoverToday = d.carbsCoverToday,
                    readingAgeText = d.readingAgeText,
                    readingClockText = d.readingClockText,
                    pumpDataAgeMinutes = d.pumpDataAgeMinutes,
                    lastBolusAgeText = d.lastBolusAgeText,
                    glucoseSource = d.glucoseSource,
                    cgmConfigured = d.cgmConfigured,
                    checkLine = checkLine,
                    problems = problems,
                    showsPump = showsPump,
                    showMmol = showMmol,
                    rangeMmolText = d.rangeMmolText,
                    siteShowsDue = siteShowsDue,
                    sensorShowsDue = sensorShowsDue,
                    board = board,
                )
            }
        }
    }

    /** A tappable element of the board: a tile or a bar item. */
    data class OverviewItem(
        /** Unique per element (two elements can open the same card). */
        val id: String,
        /** The card it opens. */
        val destination: CardID,
        val label: String,
        val value: String,
        val unit: String?,
        val badge: String?,
        val detail: String?,
        val tone: Tone,
        val levelWord: String?,
        /** "Insulin on board, 2.35 units, pump report 4 minutes ago". */
        val spoken: String,
        /** Tapping switches what the item shows (Site, Sensor: since or until) instead of opening its card. */
        val togglesOnTap: Boolean = false,
    )

    data class Row(val id: String, val label: String, val value: String, val tone: Tone = Tone.Normal)

    data class ListItem(
        val id: String,
        val symbol: String?,
        val title: String,
        val detail: String,
        val time: String,
        val tone: Tone = Tone.Normal,
        val spoken: String,
    )

    data class ListSection(
        val title: String,
        val items: List<ListItem>,
        /** Said when [items] is empty. */
        val empty: String,
    ) {
        val id: String get() = title
    }

    data class Card(
        val id: CardID,
        val title: String,
        val symbol: String,
        val value: String,
        val unit: String?,
        val badge: String?,
        val tone: Tone,
        val levelWord: String?,
        /** Glucose only: the hero's status chip, and the zone for the value's colour. */
        val glucoseChip: GlucoseHeroContent.Chip? = null,
        val zoneName: String? = null,
        /** Collapsed and expanded: where the value comes from, or why there is none. */
        val summary: String,
        /** The source time of the value ("Pump Data Timestamp: 9:30 PM"), or null. */
        val timestamp: String?,
        /** Expanded only. */
        val rows: List<Row>,
        val lists: List<ListSection>,
        val note: String?,
        /** The collapsed card, for TalkBack. */
        val spoken: String,
    )

    data class AgeLimits(val late: Int, val stale: Int)
    data class AgeLook(val tone: Tone, val word: String?)

    /** Large tiles at the top of the board (with a pump; the user's Home layout decides). */
    val largeTiles: List<OverviewItem>
    /** The bar above the glucose reading. */
    val topBar: List<OverviewItem>
    /** The bar below the chart; without a pump, time in range. The 24-hour average is a detail card only. */
    val bottomBar: List<OverviewItem>
    val cards: List<Card>
    /** Cards the glucose reading or a board item opens. */
    val reachable: Set<CardID>

    fun card(id: CardID): Card? = cards.firstOrNull { it.id == id }

    init {
        val p = i.pump
        val pin = i.pumpInput
        fun pumpItem(id: String): PumpStatusContent.Item = p.item(id)
        fun metric(kind: DayStatsContent.Kind): DayStatsContent.Metric = i.day.metric(kind)

        /** A pump value's tone: muted when missing, last known, or limited; else its tier. */
        fun tone(item: PumpStatusContent.Item): Tone {
            if (item.valueIsMuted || (p.isStale && !item.keepsLevelWhenStale)) return Tone.Muted
            return when (item.level) {
                PumpStatusContent.Level.Ok -> Tone.Normal
                PumpStatusContent.Level.Warn -> Tone.Caution
                PumpStatusContent.Level.Danger -> Tone.Critical
            }
        }
        fun metricTone(m: DayStatsContent.Metric): Tone = if (m.valueIsMuted) Tone.Muted else Tone.Normal
        fun clockOrDash(s: String): String = s.ifEmpty { NO_VALUE }
        fun joinDot(parts: List<String?>): String = parts.filterNotNull().joinToString(" · ")
        // Where the glucose on screen came from: Dexcom Share, or the readings the pump uploads.
        val sourceLabel = if (i.cgmConfigured && i.glucoseSource == "Cgm") "Dexcom Share" else "CGM via pump upload"
        // Every pump card is stamped with the same time: the pump's own time for its newest data.
        val pumpAsOf: String? = when {
            pin.pumpDataTimeIsUpload -> "Pump Data Timestamp: unknown"
            pin.pumpDataClockText.isEmpty() -> null
            else -> "Pump Data Timestamp: ${pin.pumpDataClockText}"
        }

        // The board. As on the desktop board: compact items, label and value on
        // one line, a short word only when something is unusual. Carbs grey and
        // say "Delayed" once the pump report is late; IOB is the pump's own
        // number at any age, coloured by its report's age and, once past 10
        // minutes, with that age beside it.

        val iobM = metric(DayStatsContent.Kind.Iob)
        val tirM = metric(DayStatsContent.Kind.TimeInRange)
        val avgM = metric(DayStatsContent.Kind.Average)
        val carbsM = metric(DayStatsContent.Kind.Carbs)
        val iobItem = pumpItem("iob")

        fun metricItem(id: CardID, label: String, m: DayStatsContent.Metric, detail: String?, spokenLabel: String): OverviewItem {
            var spoken = "$spokenLabel, ${m.spokenValue}"
            if (m.badge != null) spoken += ", estimated"
            if (detail != null) spoken += ", ${Words.speakable(detail).lowercase()}"
            return OverviewItem(id.raw, id, label, m.value, m.unit, m.badge, detail, metricTone(m), null, spoken)
        }
        val pumpAge: String? = if (pin.pumpDataText == NO_VALUE) null else pin.pumpDataText

        fun ageTone(tier: AgeTier?): Tone = when (tier) {
            AgeTier.Fresh -> Tone.Positive
            AgeTier.Aging -> Tone.Caution
            AgeTier.Old -> Tone.Critical
            null -> Tone.Muted
        }
        val iobTone = ageTone(iobM.ageTier)
        val iobSpokenDetail: String
        val iobDetail: String?
        if (!iobM.available) {
            iobSpokenDetail = "No pump data"
            iobDetail = iobSpokenDetail
        } else {
            // The colour is never the only signal: past 10 minutes the age is written beside it.
            iobSpokenDetail = iobM.subtitle
            iobDetail = if (iobM.ageTier == AgeTier.Fresh) null else pin.iobAgeText.ifEmpty { "Time unknown" }
        }
        // A partial day is said ("20 h"); a full one needs no word.
        val partialDay: String? = if (i.statsCoverageHours < DayStatsContent.FULL_COVERAGE_HOURS) "${i.statsCoverageHours} h" else null
        val timeInRange = metricItem(
            CardID.TimeInRange, "TIR", tirM, if (tirM.available) partialDay else "Not enough data", "Time in range",
        )

        val reservoir = pumpItem("reservoir")
        val battery = pumpItem("battery")
        val bolus = pumpItem("bolus")
        val sensor = pumpItem("sensor")
        val site = pumpItem("site")
        val sensorDue = pumpItem("sensorDue")
        val siteDue = pumpItem("siteDue")

        fun tile(
            key: String, id: CardID, label: String, item: PumpStatusContent.Item,
            value: String? = null, detail: String? = null, toggles: Boolean = false,
        ): OverviewItem {
            val shown = value ?: item.value
            val split = Words.split(shown)
            var spoken = "$label, ${if (item.available) Words.speakable(shown) else "not available"}"
            if (item.estimated) spoken += ", estimated"
            item.levelWord?.let { spoken += ", ${it.lowercase()}" }
            if (detail != null) spoken += ", ${Words.speakable(detail)}"
            if (p.isStale && item.available) spoken += ", last known"
            return OverviewItem(
                id = key, destination = id, label = label,
                value = if (item.available) split.first else NO_VALUE,
                unit = if (item.available) split.second else null,
                badge = if (item.estimated) "Est." else null,
                detail = detail, tone = tone(item), levelWord = item.levelWord, spoken = spoken,
                togglesOnTap = toggles,
            )
        }

        // "4.5 u · 45 g · 8:00 AM": the amount leads; the bar says how long ago, as the desktop does.
        val bolusParts = pin.lastBolusText.split(" · ")
        val bolusAmount: String? = if (bolus.available) bolusParts.first() else null
        val bolusWhen: String? = if (bolus.available) {
            listOf(if (pin.lastBolusDayText == "Today") null else pin.lastBolusDayText, bolusParts.last())
                .filterNotNull().filter { it.isNotEmpty() }.joinToString(" ")
        } else null
        val bolusAgo: String? = if (bolus.available) (i.lastBolusAgeText.ifEmpty { null } ?: bolusWhen) else null

        var large: List<OverviewItem> = emptyList()
        var top: List<OverviewItem> = emptyList()
        var bottom: List<OverviewItem>
        if (i.showsPump) {
            // Every item the board can show; the user's Home layout picks where each goes.
            val board = mutableMapOf<BoardLayout.Item, OverviewItem>()
            val iob = metricItem(CardID.Iob, "IOB", iobM, iobDetail, "Insulin on board")
            board[BoardLayout.Item.Iob] = OverviewItem(
                id = "iob", destination = CardID.Iob, label = iob.label, value = iob.value, unit = iob.unit, badge = iob.badge,
                detail = iobDetail, tone = iobTone, levelWord = null,
                spoken = "Insulin on board, ${if (iobItem.available) Words.speakable(iobItem.value) else "not available"}" +
                    ", ${Words.speakable(iobSpokenDetail).lowercase()}",
            )
            board[BoardLayout.Item.Bolus] = tile("bolus", CardID.Bolus, "Bolus", bolus, value = bolusAmount, detail = bolusAgo)
            board[BoardLayout.Item.Battery] = tile("battery", CardID.Battery, "Pump charge", battery)
            val age = pumpAgeTier(
                if (pumpAge == null) -1 else i.pumpDataAgeMinutes, pin.pumpDataTimeIsUpload, pin.uploadIntervalMinutes,
            )
            board[BoardLayout.Item.PumpData] = OverviewItem(
                id = "pumpdata", destination = CardID.Sync, label = "Pump data", value = pumpAge ?: NO_VALUE,
                unit = null, badge = null, detail = null, tone = age.tone, levelWord = age.word,
                spoken = pumpAge?.let { "Pump data, ${Words.speakable(it)}${age.word?.let { w -> ", ${w.lowercase()}" } ?: ""}" }
                    ?: "Pump data, not available",
            )
            // Each switches between "2d 4h ago" and "22h left" when tapped; its card opens from a long press.
            board[BoardLayout.Item.Site] = tile("site", CardID.Site, "Site", if (i.siteShowsDue) siteDue else site, toggles = true)
            board[BoardLayout.Item.Sensor] = tile("sensor", CardID.Sensor, "Sensor", if (i.sensorShowsDue) sensorDue else sensor, toggles = true)
            // Carbs come from the pump's report: grey and "Delayed" with it.
            board[BoardLayout.Item.Carbs] = metricItem(
                CardID.Carbs, "Carbs", carbsM,
                if (carbsM.available) (if (carbsM.subtitleIsWarning) "Delayed" else null)
                else (if (i.carbsText != NO_VALUE && !i.carbsCoverToday) "No data today" else "No pump data"),
                "Carbs today",
            )
            board[BoardLayout.Item.Insulin] = tile(
                "insulin", CardID.Reservoir, "Cartridge", reservoir,
                detail = if (reservoir.available && reservoir.detail != null) reservoir.detail else null,
            )
            board[BoardLayout.Item.TimeInRange] = timeInRange
            // Basal and the mode are on the insulin-on-board card, which carries the Control-IQ
            // row; the upload time is on the sync card.
            val basalItem = pumpItem("basal")
            val controlIqItem = pumpItem("controliq")
            val uploadItem = pumpItem("upload")
            board[BoardLayout.Item.Basal] = tile("basal", CardID.Iob, "Basal", basalItem)
            // The pump's mode: Sleep or Exercise while one is on, otherwise whether Control-IQ
            // is on. Suspended comes first (no insulin is going in), and Control-IQ off comes
            // before a leftover activity, which only runs with Control-IQ on.
            val modeValue = when {
                pin.controlIqText == "Suspended" -> "Suspended"
                pin.controlIqText == "Off" -> "Control-IQ off"
                pin.userModeText == "Sleep" -> "Sleep"
                pin.userModeText == "Exercise" -> "Exercise"
                pin.controlIqText == "On" -> "Control-IQ on"
                else -> NO_VALUE
            }
            val modeItem = controlIqItem.copy(
                label = "Mode", value = modeValue, available = modeValue != NO_VALUE,
                valueIsMuted = modeValue == NO_VALUE, detail = null,
                level = if (modeValue == "Suspended") PumpStatusContent.Level.Warn else PumpStatusContent.Level.Ok,
                levelWord = null, estimated = false,
            )
            board[BoardLayout.Item.ControlIq] = tile("controliq", CardID.Iob, "Mode", modeItem)
            board[BoardLayout.Item.LastUpload] = tile("upload", CardID.Sync, "Upload", uploadItem)

            large = i.board.items(BoardLayout.Place.Large).mapNotNull { board[it] }
            top = i.board.items(BoardLayout.Place.Top).mapNotNull { board[it] }
            bottom = i.board.items(BoardLayout.Place.Bottom).mapNotNull { board[it] }
        } else {
            bottom = listOf(timeInRange)
        }
        largeTiles = large
        topBar = top
        bottomBar = bottom
        // Glucose opens from the hero; every other card from its board item.
        reachable = setOf(CardID.Glucose) + (large + top + bottom).map { it.destination }

        // Detail cards.

        val out = mutableListOf<Card>()
        /** "22h left · 10:00 AM", or "---" when the start time is not known. */
        fun dueValue(item: PumpStatusContent.Item, clock: String): String =
            if (item.available) listOf(item.value, clock).filter { it.isNotEmpty() }.joinToString(" · ") else NO_VALUE
        val h = i.hero

        // 1. Glucose. The value keeps its zone colour while a reading is shown;
        // a late reading's summary turns amber.
        val glucoseTone = if (!h.hasReading) Tone.Muted else if (h.delayed) Tone.Caution else Tone.Normal
        val glucoseSummary = h.lastReadingLine.ifEmpty { h.trendLine }
        val recent = i.readings.takeLast(6).reversed().mapIndexed { n, r ->
            val word = ChartWords.zoneWord(r.zoneName)
            ListItem(
                id = "reading-${r.epochSeconds}-$n", symbol = null, title = "${r.value.roundToInt()} mg/dL",
                detail = word.replaceFirstChar { it.uppercaseChar() },
                time = r.timeText,
                spoken = "${ChartWords.pointValue(r.value, r.zoneName)}, at ${r.timeText}",
            )
        }
        val glucoseRows = mutableListOf<Row>()
        if (h.trendLine.isNotEmpty() && h.hasReading) glucoseRows += Row("trend", "Trend", h.trendLine)
        if (i.readingAgeText.isNotEmpty()) {
            glucoseRows += Row("age", "Reading age", i.readingAgeText, if (h.delayed || !h.hasReading) Tone.Caution else Tone.Normal)
            glucoseRows += Row("source", "Source", sourceLabel)
        }
        if (h.summary.isNotEmpty()) glucoseRows += Row("pattern", "Recent pattern", h.summary)
        out += Card(
            id = CardID.Glucose, title = CardID.Glucose.title, symbol = CardID.Glucose.symbol,
            value = h.value, unit = if (h.hasReading) h.unit else null, badge = null, tone = glucoseTone, levelWord = null,
            glucoseChip = if (h.hasReading) h.chip else null, zoneName = if (h.hasReading) h.zoneName else null,
            summary = glucoseSummary.ifEmpty { "No reading" },
            timestamp = h.clockLine.ifEmpty { null },
            rows = glucoseRows,
            lists = listOf(ListSection("Recent readings", recent, "No readings in the chart window")),
            note = "Recent readings are listed in mg/dL, as recorded.",
            spoken = listOf(h.spokenLabel, h.spokenSummary).filter { it.isNotEmpty() }.joinToString(", "),
        )

        // 2. Time in range
        val zones = GlucoseZoneRows.rows(i.urgentLowLine, i.lowLine, i.highLine, i.urgentHighLine)
        out += Card(
            id = CardID.TimeInRange, title = CardID.TimeInRange.title, symbol = CardID.TimeInRange.symbol,
            value = tirM.value, unit = tirM.unit, badge = null, tone = metricTone(tirM), levelWord = null,
            summary = tirM.subtitle, timestamp = null,
            rows = listOf(
                Row(
                    "target", "Target range",
                    if (i.showMmol && i.rangeMmolText.isNotEmpty()) "${i.rangeMmolText} mmol/L" else "${i.lowLine}–${i.highLine} mg/dL",
                ),
                Row("period", "Period", "Last 24 hours"),
                Row("coverage", "Readings", "${i.statsCoverageHours} h of the last 24"),
            ),
            lists = listOf(
                ListSection(
                    "Zones",
                    zones.map { ListItem("zone-${it.id}", null, it.title, "", "${it.range} mg/dL", spoken = "${it.spoken} milligrams per deciliter") },
                    "",
                ),
            ),
            note = "Low and high come from your pump profile when it reports them.",
            spoken = "Time in range, ${tirM.spokenValue}",
        )

        // 3. Average
        out += Card(
            id = CardID.Average, title = CardID.Average.title, symbol = CardID.Average.symbol,
            value = avgM.value, unit = avgM.unit, badge = null, tone = metricTone(avgM), levelWord = null,
            summary = avgM.subtitle, timestamp = null,
            rows = listOf(
                Row("period", "Period", "Last 24 hours"),
                Row("coverage", "Readings", "${i.statsCoverageHours} h of the last 24"),
                Row("tir", "Time in range", if (tirM.available) "${tirM.value}%" else NO_VALUE, if (tirM.available) Tone.Normal else Tone.Muted),
            ),
            lists = emptyList(), note = null,
            spoken = "24-hour average glucose, ${avgM.spokenValue}",
        )

        if (i.showsPump) {
            // 4. IOB
            val basal = pumpItem("basal")
            val controlIq = pumpItem("controliq")
            val extended = pumpItem("extended")
            val iobRows = mutableListOf(
                Row("basis", "Basis", if (iobM.available) "Reported by the pump" else NO_VALUE, if (iobM.available) Tone.Normal else Tone.Muted),
                // The IOB card keeps basal in plain text, even at 0.
                Row("basal", "Basal rate", basal.value, if (basal.valueIsMuted || p.isStale) Tone.Muted else Tone.Normal),
                Row("controliq", "Control-IQ", joinDot(listOf(controlIq.value, controlIq.detail)), tone(controlIq)),
                Row("extended", "Extended bolus", extended.value, tone(extended)),
            )
            if (bolus.available) {
                // With its day: the pump log covers a week, so a clock time alone could read as today.
                val day = if (pin.lastBolusDayText.isEmpty()) "" else "${pin.lastBolusDayText} · "
                iobRows += Row("bolus", "Last bolus", day + pin.lastBolusText, tone(bolus))
            }
            out += Card(
                id = CardID.Iob, title = CardID.Iob.title, symbol = CardID.Iob.symbol,
                value = iobM.value, unit = iobM.unit, badge = iobM.badge, tone = iobTone, levelWord = null,
                summary = iobM.subtitle,
                timestamp = if (iobM.available) pumpAsOf else null,
                rows = iobRows, lists = emptyList(), note = p.staleNotice,
                spoken = "Insulin on board, ${iobM.spokenValue}",
            )

            // 5. Carbs
            val meals = i.history.days.firstOrNull { it.title == "Today" }?.rows
                ?.filter { it.symbol == HistoryContent.symbol("Food") } ?: emptyList()
            out += Card(
                id = CardID.Carbs, title = CardID.Carbs.title, symbol = CardID.Carbs.symbol,
                value = carbsM.value, unit = carbsM.unit, badge = null, tone = metricTone(carbsM), levelWord = null,
                summary = carbsM.subtitle, timestamp = if (carbsM.available) pumpAsOf else null,
                rows = emptyList(),
                lists = listOf(
                    ListSection(
                        "Meals logged today",
                        meals.map { ListItem(it.id, it.symbol, it.title, it.detail, it.time, spoken = it.spoken) },
                        if (p.hasData) "No meal boluses in today's pump log" else "No pump data",
                    ),
                ),
                note = "Carbs entered with a bolus on the pump, up to its last report.",
                spoken = "Carbs today, ${carbsM.spokenValue}",
            )

            // 6. Reservoir
            val reservoirSplit = Words.split(reservoir.value)
            out += Card(
                id = CardID.Reservoir, title = CardID.Reservoir.title, symbol = CardID.Reservoir.symbol,
                value = reservoirSplit.first, unit = if (reservoir.available) reservoirSplit.second else null,
                badge = if (reservoir.estimated) "Est." else null, tone = tone(reservoir), levelWord = reservoir.levelWord,
                summary = reservoir.detail ?: p.freshness, timestamp = if (reservoir.available) pumpAsOf else null,
                rows = listOf(
                    Row("received", "Pump Data Received", clockOrDash(pin.checkedClockText)),
                ),
                lists = emptyList(),
                note = "Calculated from the cartridge fill and the delivery in the pump log; PumpDash cannot read the cartridge." +
                    (if (reservoir.estimated) " Projected forward at the basal rate since the pump's last report." else ""),
                spoken = reservoir.spoken,
            )

            // 7. Bolus (the last one), then 8. Events (the pump's log of the last 24 hours)
            val logSections = mutableListOf<ListSection>()
            i.history.running?.let { r ->
                logSections += ListSection("Now", listOf(ListItem(r.id, r.symbol, r.title, r.detail, r.time, spoken = r.spoken)), "")
            }
            for (d in i.history.days) {
                logSections += ListSection(d.title, d.rows.map { ListItem(it.id, it.symbol, it.title, it.detail, it.time, spoken = it.spoken) }, "")
            }
            if (logSections.isEmpty()) {
                logSections += ListSection(
                    "Pump log", emptyList(),
                    if (p.hasData) "No events in the pump's log for the last 24 hours" else "No pump data",
                )
            }
            val bolusRows = mutableListOf<Row>()
            if (bolus.available) {
                bolusRows += Row("amount", "Delivered", pin.lastBolusText)
                if (pin.lastBolusType.isNotEmpty()) bolusRows += Row("type", "Type", pin.lastBolusType)
                if (pin.lastBolusDayText.isNotEmpty()) bolusRows += Row("day", "Day", pin.lastBolusDayText)
            }
            out += Card(
                id = CardID.Bolus, title = CardID.Bolus.title, symbol = CardID.Bolus.symbol,
                value = bolusAmount?.let { Words.split(it).first } ?: NO_VALUE,
                unit = bolusAmount?.let { Words.split(it).second },
                badge = null, tone = tone(bolus), levelWord = null,
                summary = if (bolus.available) {
                    listOf(bolusWhen, i.lastBolusAgeText.ifEmpty { null }).filterNotNull().filter { it.isNotEmpty() }.joinToString(" · ")
                } else "No bolus in the pump log",
                timestamp = null, rows = bolusRows, lists = emptyList(),
                note = i.history.staleNotice,
                spoken = bolus.spoken,
            )

            // 8. Events: boluses, corrections, meals, site changes and suspends, newest first.
            val eventRows = i.history.days.flatMap { it.rows }
            val newest = eventRows.firstOrNull()?.let { "Newest: ${it.title} · ${it.time}" }
            val counted = p.hasData || eventRows.isNotEmpty()
            out += Card(
                id = CardID.Events, title = CardID.Events.title, symbol = CardID.Events.symbol,
                value = if (counted) "${eventRows.size}" else NO_VALUE,
                unit = if (counted) (if (eventRows.size == 1) "event" else "events") else null,
                badge = null, tone = if (eventRows.isEmpty()) Tone.Muted else Tone.Normal, levelWord = null,
                summary = newest ?: (if (p.hasData) "None in the last 24 hours" else "No pump data"),
                timestamp = null, rows = emptyList(), lists = logSections,
                note = i.history.staleNotice ?: i.history.footer,
                spoken = "Events, ${eventRows.size} in the last 24 hours" + (eventRows.firstOrNull()?.let { ", newest ${it.spoken}" } ?: ""),
            )

            // 9. Battery
            val batterySplit = Words.split(battery.value)
            out += Card(
                id = CardID.Battery, title = CardID.Battery.title, symbol = CardID.Battery.symbol,
                value = batterySplit.first, unit = if (battery.available) batterySplit.second else null,
                badge = null, tone = tone(battery), levelWord = battery.levelWord,
                summary = battery.detail ?: (if (battery.available) p.freshness else "No pump data"),
                timestamp = if (battery.available) pumpAsOf else null,
                rows = listOf(
                    Row("charge", "Last charged", pin.lastChargeText, if (pin.lastChargeText == NO_VALUE) Tone.Muted else Tone.Normal),
                    Row("received", "Pump Data Received", clockOrDash(pin.checkedClockText)),
                ),
                lists = emptyList(), note = null, spoken = battery.spoken,
            )

            // 10. Sensor
            val lastReading = listOf(i.readingAgeText, i.readingClockText).filter { it.isNotEmpty() }.joinToString(" · ")
            val sensorRows = mutableListOf(
                Row("reading", "Last CGM reading", lastReading.ifEmpty { NO_VALUE }, if (h.delayed || !h.hasReading) Tone.Caution else Tone.Normal),
            )
            if (i.readingAgeText.isNotEmpty()) sensorRows += Row("source", "Source", sourceLabel)
            sensorRows += Row("due", "Sensor due", dueValue(sensorDue, pin.sensorDueClockText), tone(sensorDue))
            sensorRows += Row("life", "Sensor life", Words.days(pin.sensorDays))
            out += Card(
                id = CardID.Sensor, title = CardID.Sensor.title, symbol = CardID.Sensor.symbol,
                value = sensor.value, unit = null, badge = null, tone = tone(sensor), levelWord = null,
                summary = if (sensor.available) "Session started ${sensor.value}" else "No sensor session in the pump log",
                timestamp = null,
                rows = sensorRows,
                lists = emptyList(),
                note = "The session start comes from the pump's log; \"---\" means it is not known or no session is running. Sensor life is set in Settings.",
                spoken = "Sensor started, ${if (sensor.available) Words.speakable(sensor.value) else "not available"}",
            )

            // 11. Site
            val siteChanges = i.history.days.flatMap { d ->
                d.rows.filter { it.symbol == HistoryContent.symbol("SiteChange") }.map {
                    ListItem(it.id, it.symbol, it.title, d.title, it.time, spoken = it.spoken)
                }
            }
            out += Card(
                id = CardID.Site, title = CardID.Site.title, symbol = CardID.Site.symbol,
                value = site.value, unit = null, badge = null, tone = tone(site), levelWord = null,
                summary = if (site.available) "Changed ${site.value}" else "No site change in the pump log",
                timestamp = null,
                rows = listOf(
                    Row("due", "Next change", dueValue(siteDue, pin.siteDueClockText), tone(siteDue)),
                    Row("interval", "Change every", Words.days(pin.siteChangeDays)),
                ),
                lists = listOf(ListSection("Site changes, last 24 hours", siteChanges, "None in the last 24 hours")),
                note = "A change made since the pump's last report shows after its next upload. The interval is set in Settings.",
                spoken = "Infusion site changed, ${if (site.available) Words.speakable(site.value) else "not available"}",
            )
        }

        // 12. Data synchronization
        val syncRows = mutableListOf<Row>()
        if (i.showsPump) {
            syncRows += Row(
                "upload", "Pump Data Timestamp", clockOrDash(if (pin.pumpDataTimeIsUpload) "Unknown" else pin.pumpDataClockText),
                if (p.isStale) Tone.Caution else Tone.Normal,
            )
            syncRows += Row("received", "Pump Data Received", clockOrDash(pin.checkedClockText))
        }
        syncRows += Row(
            "cgm", "Last CGM reading",
            clockOrDash(listOf(i.readingAgeText, i.readingClockText).filter { it.isNotEmpty() }.joinToString(" · ")),
            if (h.delayed || !h.hasReading) Tone.Caution else Tone.Normal,
        )
        if (!i.showsPump) syncRows += Row("app", "Dashboard", i.checkLine)
        val problems = ListSection(
            "Problems",
            i.problems.mapIndexed { n, text -> ListItem("problem-$n", "exclamationmark.triangle", text, "", "", Tone.Critical, text) },
            "None",
        )
        // The same age, colour and word as PUMP DATA in the top bar.
        val syncAge = pumpAgeTier(if (pumpAge == null) -1 else i.pumpDataAgeMinutes, pin.pumpDataTimeIsUpload, pin.uploadIntervalMinutes)
        val ageLimits = pumpAgeLimits(pin.uploadIntervalMinutes)
        out += Card(
            id = CardID.Sync, title = CardID.Sync.title, symbol = CardID.Sync.symbol,
            value = if (i.showsPump) (pumpAge ?: NO_VALUE) else i.checkLine, unit = null, badge = null,
            tone = if (i.showsPump) syncAge.tone else Tone.Normal,
            levelWord = if (i.showsPump) syncAge.word else null,
            summary = if (i.showsPump) p.freshness else i.checkLine, timestamp = if (i.showsPump) pumpAsOf else null,
            rows = syncRows, lists = listOf(problems),
            note = if (i.showsPump) {
                "Pump data turns yellow at ${ageLimits.late} minutes and red at ${ageLimits.stale}, counted from the Pump Data Timestamp. " +
                    "The pump uploads to Tandem ${pin.uploadCadenceText}, bringing its CGM readings with it."
            } else null,
            spoken = if (i.showsPump) {
                "Data synchronization, pump data ${pumpAge?.let { Words.speakable(it) } ?: "not available"}" +
                    (syncAge.word?.let { ", ${it.lowercase()}" } ?: "")
            } else "Data synchronization, ${i.checkLine}",
        )

        cards = out
    }

    companion object {
        const val NO_VALUE = Words.NO_VALUE

        /**
         * The same set as [reachable], known before any data. Average glucose,
         * time in range (with a pump) and Events are opened from their cards,
         * and Events also from the chart.
         */
        fun reachable(showsPump: Boolean): Set<CardID> =
            if (showsPump) CardID.entries.toSet() - setOf(CardID.Average, CardID.TimeInRange, CardID.Events)
            else setOf(CardID.Glucose, CardID.TimeInRange)

        /**
         * The pump report's age in colour: green while recent, yellow ("Late")
         * once an upload is overdue, red ("Stale") once the shared module dims
         * pump values. Uploads about every 5 minutes: yellow at 10 minutes, red
         * at 20. Hourly uploads: yellow 15 minutes after the expected upload,
         * red at 90 minutes. While the rhythm is still being learned (0), the
         * hourly limits.
         */
        fun pumpAgeLimits(uploadIntervalMinutes: Int): AgeLimits {
            val interval = if (uploadIntervalMinutes > 0) uploadIntervalMinutes else 60
            if (interval <= 15) return AgeLimits(max(10, interval * 2), max(20, interval * 4))
            return AgeLimits(interval + 15, interval + max(interval / 2, 15))
        }

        fun pumpAgeTier(minutes: Int, timeUnknown: Boolean = false, uploadIntervalMinutes: Int = 5): AgeLook {
            val limits = pumpAgeLimits(uploadIntervalMinutes)
            if (minutes < 0) return AgeLook(Tone.Muted, null)
            if (minutes >= limits.stale) return AgeLook(Tone.Critical, "Stale")
            if (minutes >= limits.late) return AgeLook(Tone.Caution, "Late")
            // Only the upload time is known: the values are at least this old, so never "on time".
            return if (timeUnknown) AgeLook(Tone.Caution, "Time unknown") else AgeLook(Tone.Positive, null)
        }
    }
}
