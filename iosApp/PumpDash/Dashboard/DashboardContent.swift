import Foundation

/// The single-screen dashboard, laid out like the desktop board in phone
/// form: large tiles (by default IOB, pump charge, cartridge insulin), the top
/// bar (last bolus, pump data), the glucose reading and chart, then the bottom
/// bar (site, sensor, pump mode). The user's Home layout can move, add or
/// remove board items. Every item opens its detail card in the twelve cards
/// below, except Site and Sensor, which a tap switches between since and until.
///
/// Plain Swift, built only from the other content types and DisplayModel
/// values as they come, so it can be checked against real shared-module
/// output. Nothing here measures, converts or calculates; every value, age,
/// tier and estimate mark is one the shared module or the existing content
/// rules already decided. The one rule of its own is the pump report age's
/// colour (10 and 20 minutes), which only colours an age the shared module counted.
struct DashboardContent: Equatable {

    /// Stable destination for every overview element. Raw values are view IDs; keep them stable.
    enum CardID: String, CaseIterable, Hashable {
        case glucose, timeInRange, average, iob, carbs, reservoir, bolus, events, battery, sensor, site, sync
    }

    /// How a value is drawn. Colour is never the only signal: every non-normal tone comes with words.
    enum Tone: Equatable {
        case normal
        /// Current and on time: the pump report's age while it is recent (green).
        case positive
        /// Missing, last known, or a calculation at its floor.
        case muted
        case caution
        case critical
    }

    /// One reading for the glucose card's recent list, with its clock time formatted by the view.
    struct Reading: Equatable {
        var epochSeconds: Int64
        /// Whole mg/dL as plotted.
        var value: Double
        var zoneName: String
        var timeText: String
    }

    struct Input: Equatable {
        var hero: GlucoseHeroContent
        var day: DayStatsContent
        var pump: PumpStatusContent
        var pumpInput: PumpStatusContent.Input
        var history: HistoryContent
        /// The chart window's readings, oldest first.
        var readings: [Reading]
        var lowLine: Int
        var highLine: Int
        var urgentLowLine: Int
        var urgentHighLine: Int
        var statsCoverageHours: Int
        /// The shared module's carbs text ("45 g" or "---").
        var carbsText: String
        /// The pump has reported since midnight; otherwise today's carbs are unknown.
        var carbsCoverToday: Bool
        var readingAgeText: String
        var readingClockText: String
        /// Minutes since the pump report, as the shared module counted them for its text, or -1.
        var pumpDataAgeMinutes: Int = -1
        /// "1h ago" since the last bolus, or "".
        var lastBolusAgeText: String = ""
        var glucoseSource: String
        /// Dexcom Share is set up: a CGM-sourced reading came from it.
        var cgmConfigured: Bool = false
        /// The app's check line, as the navigation bar shows it ("Checked 5 minutes ago").
        var checkLine: String
        var problems: [String]
        /// Tandem is connected: the pump chips, strip and cards are shown.
        var showsPump: Bool
        /// Show glucose figures in mmol/L.
        var showMmol: Bool = false
        /// Target band in mmol/L ("3.9–10.0"), for the time-in-range card.
        var rangeMmolText: String = ""
        /// Site and Sensor show the time until the next change instead of the time since the last (tapped to switch).
        var siteShowsDue: Bool = false
        var sensorShowsDue: Bool = false
        /// Where each board item goes (Settings > Home layout).
        var board: BoardLayout = .standard
    }

    /// A tappable element of the overview: a chip, or a fact in the pump row.
    struct OverviewItem: Equatable, Identifiable {
        /// Unique per element (two elements can open the same card).
        let id: String
        /// The card it opens.
        let destination: CardID
        let label: String
        let value: String
        let unit: String?
        let badge: String?
        let detail: String?
        let tone: Tone
        let levelWord: String?
        /// "Insulin on board, 2.35 units, estimated, pump data 26 minutes ago".
        let spoken: String
        /// Tapping switches what the item shows (Site, Sensor: since or until) instead of opening its card.
        var togglesOnTap: Bool = false
    }

    struct Row: Equatable, Identifiable {
        let id: String
        let label: String
        let value: String
        var tone: Tone = .normal
    }

    struct ListItem: Equatable, Identifiable {
        let id: String
        let symbol: String?
        let title: String
        let detail: String
        let time: String
        var tone: Tone = .normal
        let spoken: String
    }

    struct ListSection: Equatable, Identifiable {
        var id: String { title }
        let title: String
        let items: [ListItem]
        /// Said when [items] is empty.
        let empty: String
    }

    struct Card: Equatable, Identifiable {
        let id: CardID
        let title: String
        let symbol: String
        let value: String
        let unit: String?
        let badge: String?
        let tone: Tone
        let levelWord: String?
        /// Glucose only: the hero's status chip (its own word, icon and fill), and the zone for the value's colour.
        var glucoseChip: GlucoseHeroContent.Chip? = nil
        var zoneName: String? = nil
        /// Collapsed and expanded: where the value comes from, or why there is none.
        let summary: String
        /// The source time of the value ("Pump Data Timestamp: 9:30 PM"), or nil.
        let timestamp: String?
        /// Expanded only.
        let rows: [Row]
        let lists: [ListSection]
        let note: String?
        /// The collapsed card, for VoiceOver.
        let spoken: String
    }

    static let noValue = "---"

    /// Large tiles at the top of the board: by default insulin on board, pump
    /// charge and cartridge insulin (with a pump; the user's Home layout decides).
    let largeTiles: [OverviewItem]
    /// The bar above the glucose reading: by default last bolus and pump data (with a pump).
    let topBar: [OverviewItem]
    /// The bar below the chart: by default site, sensor, pump mode; without a pump,
    /// time in range. The 24-hour average is a detail card only.
    let bottomBar: [OverviewItem]
    let cards: [Card]
    /// Cards the glucose reading or a bar item opens.
    let reachable: Set<CardID>

    /// The same set, known before any data. Average glucose, time in range
    /// (with a pump) and Events are opened from their cards, and Events also
    /// from the chart.
    static func reachable(showsPump: Bool) -> Set<CardID> {
        showsPump
            ? Set(CardID.allCases).subtracting([.average, .timeInRange, .events])
            : [.glucose, .timeInRange]
    }

    /// The pump report's age in colour: green while recent, yellow ("Late")
    /// once an upload is overdue, red ("Stale") once the shared module dims
    /// pump values, until the next report arrives. With no report: grey, no word.
    ///
    /// Uploads about every 5 minutes (Sugarmate): yellow at 10 minutes, when
    /// IOB and the reservoir switch to estimates, red at 20. Hourly uploads:
    /// yellow 15 minutes after the expected upload, red at 90 minutes. While
    /// the rhythm is still being learned (interval 0), the hourly limits.
    static func pumpAgeLimits(uploadIntervalMinutes: Int) -> (late: Int, stale: Int) {
        let interval = uploadIntervalMinutes > 0 ? uploadIntervalMinutes : 60
        if interval <= 15 { return (max(10, interval * 2), max(20, interval * 4)) }
        return (interval + 15, interval + max(interval / 2, 15))
    }

    static func pumpAgeTier(minutes: Int, timeUnknown: Bool = false, uploadIntervalMinutes: Int = 5) -> (tone: Tone, word: String?) {
        let limits = pumpAgeLimits(uploadIntervalMinutes: uploadIntervalMinutes)
        if minutes < 0 { return (.muted, nil) }
        if minutes >= limits.stale { return (.critical, "Stale") }
        if minutes >= limits.late { return (.caution, "Late") }
        // Only the upload time is known: the values are at least this old, so never "on time".
        return timeUnknown ? (.caution, "Time unknown") : (.positive, nil)
    }

    func card(_ id: CardID) -> Card? { cards.first { $0.id == id } }

    init(_ i: Input) {
        let p = i.pump
        let pin = i.pumpInput
        // Never force-unwrap a lookup: a renamed id would crash Home on every
        // refresh. Fall back to an unavailable placeholder instead.
        func pumpItem(_ id: String) -> PumpStatusContent.Item {
            (p.groups.flatMap(\.items) + p.otherItems).first { $0.id == id }
                ?? PumpStatusContent.Item(id: id, symbol: "", label: "", value: Self.noValue,
                                          available: false, valueIsMuted: true, detail: nil,
                                          level: .ok, levelWord: nil, estimated: false,
                                          spoken: "Not available")
        }
        func metric(_ kind: DayStatsContent.Metric.Kind) -> DayStatsContent.Metric {
            i.day.metrics.first { $0.kind == kind }
                ?? DayStatsContent.Metric(kind: kind, label: "", value: Self.noValue, unit: nil,
                                          available: false, valueIsMuted: true, subtitle: "",
                                          subtitleIsWarning: false, badge: nil, barFraction: nil,
                                          spokenLabel: "", spokenValue: "Not available")
        }
        /// A pump value's tone: muted when missing, last known, or limited; else its tier.
        func tone(_ item: PumpStatusContent.Item) -> Tone {
            if item.valueIsMuted || (p.isStale && !item.keepsLevelWhenStale) { return .muted }
            switch item.level {
            case .ok: return .normal
            case .warn: return .caution
            case .danger: return .critical
            }
        }
        func metricTone(_ m: DayStatsContent.Metric) -> Tone {
            m.valueIsMuted ? .muted : .normal
        }
        func clockOrDash(_ s: String) -> String { s.isEmpty ? Self.noValue : s }
        // Where the glucose on screen came from: Dexcom Share, or the readings the pump uploads.
        let sourceLabel = i.cgmConfigured && i.glucoseSource == "Cgm" ? "Dexcom Share" : "CGM via pump upload"
        // Every pump card is stamped with the same time: the pump's own time for its newest data.
        let pumpAsOf: String? = pin.pumpDataTimeIsUpload
            ? "Pump Data Timestamp: unknown"
            : (pin.pumpDataClockText.isEmpty ? nil : "Pump Data Timestamp: \(pin.pumpDataClockText)")

        // MARK: the bars
        //
        // As on the desktop board: compact items, label and value on one line.
        // An item carries a short word only when something is unusual. Carbs
        // grey and say "Delayed" once the pump report is late, so an old value
        // never looks current; the report's own age is PUMP DATA. IOB is the
        // pump's own number at any age, coloured by its report's age (green,
        // yellow, red) and, once past 10 minutes, with that age beside it.

        let iobM = metric(.iob), tirM = metric(.timeInRange), avgM = metric(.average), carbsM = metric(.carbs)
        let iobItem = pumpItem("iob")
        func metricItem(_ id: CardID, _ label: String, _ m: DayStatsContent.Metric, detail: String?, spokenLabel: String) -> OverviewItem {
            var spoken = "\(spokenLabel), \(m.spokenValue)"
            if m.badge != nil { spoken += ", estimated" }
            if let detail { spoken += ", \(DayStatsContent.speakable(detail).lowercased())" }
            return OverviewItem(id: id.rawValue, destination: id, label: label, value: m.value, unit: m.unit, badge: m.badge,
                                detail: detail, tone: metricTone(m), levelWord: nil, spoken: spoken)
        }
        let pumpAge = pin.pumpDataText == Self.noValue ? nil : pin.pumpDataText
        /// An age tier's tone: the app's green, caution or critical.
        func ageTone(_ tier: AgeTier?) -> Tone {
            switch tier {
            case .fresh?: return .positive
            case .aging?: return .caution
            case .old?: return .critical
            case nil: return .muted
            }
        }
        let iobTone = ageTone(iobM.ageTier)
        let iobSpokenDetail: String
        let iobDetail: String?
        if !iobM.available {
            iobSpokenDetail = "No pump data"
            iobDetail = iobSpokenDetail
        } else {
            // The colour is never the only signal: past 10 minutes the age is written beside it.
            iobSpokenDetail = iobM.subtitle
            iobDetail = iobM.ageTier == .fresh ? nil : (pin.iobAgeText.isEmpty ? "Time unknown" : pin.iobAgeText)
        }
        // A partial day is said ("20 h"); a full one needs no word.
        let partialDay: String? = i.statsCoverageHours < DayStatsContent.fullCoverageHours ? "\(i.statsCoverageHours) h" : nil
        let timeInRange = metricItem(.timeInRange, "TIR", tirM, detail: tirM.available ? partialDay : "Not enough data",
                                     spokenLabel: "Time in range")

        let reservoir = pumpItem("reservoir"), battery = pumpItem("battery"), bolus = pumpItem("bolus")
        let sensor = pumpItem("sensor"), site = pumpItem("site")
        let sensorDue = pumpItem("sensorDue"), siteDue = pumpItem("siteDue")
        func tile(_ key: String, _ id: CardID, _ label: String, _ item: PumpStatusContent.Item, value: String? = nil, detail: String? = nil,
                  toggles: Bool = false) -> OverviewItem {
            let shown = value ?? item.value
            let split = DayStatsContent.split(shown)
            var spoken = "\(label), \(item.available ? DayStatsContent.speakable(shown) : "not available")"
            if item.estimated { spoken += ", estimated" }
            if let w = item.levelWord { spoken += ", \(w.lowercased())" }
            if let detail { spoken += ", \(DayStatsContent.speakable(detail))" }
            if p.isStale && item.available { spoken += ", last known" }
            return OverviewItem(id: key, destination: id, label: label, value: item.available ? split.value : Self.noValue,
                                unit: item.available ? split.unit : nil, badge: item.estimated ? "Est." : nil,
                                detail: detail, tone: tone(item), levelWord: item.levelWord, spoken: spoken,
                                togglesOnTap: toggles)
        }
        // "4.5 u · 45 g · 8:00 AM": the amount leads; the bar says how long ago, as the desktop does.
        let bolusParts = pin.lastBolusText.components(separatedBy: " · ")
        let bolusAmount = bolus.available ? bolusParts.first : nil
        let bolusWhen = bolus.available
            ? ([pin.lastBolusDayText == "Today" ? nil : pin.lastBolusDayText, bolusParts.last]
                .compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " "))
            : nil
        let bolusAgo = bolus.available ? (i.lastBolusAgeText.isEmpty ? bolusWhen : i.lastBolusAgeText) : nil

        var largeTiles: [OverviewItem] = []
        var topBar: [OverviewItem] = []
        var bottomBar: [OverviewItem] = []
        if i.showsPump {
            // Every item the board can show; the user's Home layout picks where each goes.
            var board: [BoardLayout.Item: OverviewItem] = [:]
            let iob = metricItem(.iob, "IOB", iobM, detail: iobDetail, spokenLabel: "Insulin on board")
            board[.iob] = OverviewItem(id: "iob", destination: .iob, label: iob.label, value: iob.value, unit: iob.unit, badge: iob.badge,
                                       detail: iobDetail, tone: iobTone, levelWord: nil,
                                       spoken: "Insulin on board, \(iobItem.available ? DayStatsContent.speakable(iobItem.value) : "not available")"
                                         + ", \(DayStatsContent.speakable(iobSpokenDetail).lowercased())")
            board[.bolus] = tile("bolus", .bolus, "Bolus", bolus, value: bolusAmount, detail: bolusAgo)
            board[.battery] = tile("battery", .battery, "Pump charge", battery)
            let age = Self.pumpAgeTier(minutes: pumpAge == nil ? -1 : i.pumpDataAgeMinutes, timeUnknown: pin.pumpDataTimeIsUpload,
                                       uploadIntervalMinutes: pin.uploadIntervalMinutes)
            board[.pumpData] = OverviewItem(
                id: "pumpdata", destination: .sync, label: "Pump data", value: pumpAge ?? Self.noValue,
                unit: nil, badge: nil, detail: nil, tone: age.tone, levelWord: age.word,
                spoken: pumpAge.map { "Pump data, \(DayStatsContent.speakable($0))\(age.word.map { ", \($0.lowercased())" } ?? "")" }
                    ?? "Pump data, not available")

            // Each switches between "2d 4h ago" and "22h left" when tapped; its card opens from a long press.
            board[.site] = tile("site", .site, "Site", i.siteShowsDue ? siteDue : site, toggles: true)
            board[.sensor] = tile("sensor", .sensor, "Sensor", i.sensorShowsDue ? sensorDue : sensor, toggles: true)
            // Carbs come from the pump's report: grey and "Delayed" with it.
            board[.carbs] = metricItem(.carbs, "Carbs", carbsM,
                                       detail: carbsM.available
                                         ? (carbsM.subtitleIsWarning ? "Delayed" : nil)
                                         : (i.carbsText != Self.noValue && !i.carbsCoverToday ? "No data today" : "No pump data"),
                                       spokenLabel: "Carbs today")
            board[.insulin] = tile("insulin", .reservoir, "Cartridge", reservoir,
                                   detail: reservoir.available && reservoir.detail != nil ? reservoir.detail : nil)
            board[.timeInRange] = timeInRange
            // Basal and the mode are on the insulin-on-board card, which carries the Control-IQ
            // row; the upload time is on the sync card.
            let basalItem = pumpItem("basal"), controlIqItem = pumpItem("controliq"), uploadItem = pumpItem("upload")
            board[.basal] = tile("basal", .iob, "Basal", basalItem)
            // The pump's mode: Sleep or Exercise while one is on, otherwise whether Control-IQ
            // is on. Suspended comes first (no insulin is going in), and Control-IQ off comes
            // before a leftover activity, which only runs with Control-IQ on.
            let modeValue: String
            if pin.controlIqText == "Suspended" {
                modeValue = "Suspended"
            } else if pin.controlIqText == "Off" {
                modeValue = "Control-IQ off"
            } else if pin.userModeText == "Sleep" {
                modeValue = "Sleep"
            } else if pin.userModeText == "Exercise" {
                modeValue = "Exercise"
            } else if pin.controlIqText == "On" {
                modeValue = "Control-IQ on"
            } else {
                modeValue = Self.noValue
            }
            let modeItem = PumpStatusContent.Item(
                id: controlIqItem.id, symbol: controlIqItem.symbol, label: "Mode", value: modeValue,
                available: modeValue != Self.noValue, valueIsMuted: modeValue == Self.noValue, detail: nil,
                level: modeValue == "Suspended" ? .warn : .ok, levelWord: nil, estimated: false,
                spoken: controlIqItem.spoken)
            board[.controlIq] = tile("controliq", .iob, "Mode", modeItem)
            board[.lastUpload] = tile("upload", .sync, "Upload", uploadItem)

            largeTiles = i.board.items(in: .large).compactMap { board[$0] }
            topBar = i.board.items(in: .top).compactMap { board[$0] }
            bottomBar = i.board.items(in: .bottom).compactMap { board[$0] }
        } else {
            bottomBar = [timeInRange]
        }
        self.largeTiles = largeTiles
        self.topBar = topBar
        self.bottomBar = bottomBar
        // Glucose opens from the hero; every other card from its board item.
        self.reachable = Set([CardID.glucose] + (largeTiles + topBar + bottomBar).map(\.destination))

        // MARK: detail cards

        var cards: [Card] = []
        /// "22h left · 10:00 AM", or "---" when the start time is not known.
        func dueValue(_ item: PumpStatusContent.Item, _ clock: String) -> String {
            item.available ? ([item.value, clock].filter { !$0.isEmpty }.joined(separator: " · ")) : Self.noValue
        }
        let h = i.hero

        // 1. Glucose
        // The value keeps its zone colour while a reading is shown (the zone wins in the
        // card); a late reading's summary turns amber.
        let glucoseTone: Tone = !h.hasReading ? .muted : (h.delayed ? .caution : .normal)
        let glucoseSummary = !h.lastReadingLine.isEmpty ? h.lastReadingLine : h.trendLine
        let recent = i.readings.suffix(6).reversed().enumerated().map { n, r -> ListItem in
            let word = ChartAccessibility.zoneWord(r.zoneName)
            let value = "\(Int(r.value.rounded())) mg/dL"
            return ListItem(id: "reading-\(r.epochSeconds)-\(n)", symbol: nil, title: value,
                            detail: word.isEmpty ? "" : word.prefix(1).uppercased() + word.dropFirst(),
                            time: r.timeText,
                            spoken: "\(ChartAccessibility.pointValue(r.value, zoneName: r.zoneName)), at \(r.timeText)")
        }
        var glucoseRows: [Row] = []
        if !h.trendLine.isEmpty && h.hasReading { glucoseRows.append(Row(id: "trend", label: "Trend", value: h.trendLine)) }
        if !i.readingAgeText.isEmpty {
            glucoseRows.append(Row(id: "age", label: "Reading age", value: i.readingAgeText,
                                   tone: h.delayed || !h.hasReading ? .caution : .normal))
        }
        if !i.readingAgeText.isEmpty {
            glucoseRows.append(Row(id: "source", label: "Source", value: sourceLabel))
        }
        if !h.summary.isEmpty { glucoseRows.append(Row(id: "pattern", label: "Recent pattern", value: h.summary)) }
        cards.append(Card(
            id: .glucose, title: CardID.glucose.title, symbol: CardID.glucose.symbol,
            value: h.value, unit: h.hasReading ? h.unit : nil, badge: nil, tone: glucoseTone, levelWord: nil,
            glucoseChip: h.hasReading ? h.chip : nil, zoneName: h.hasReading ? h.zoneName : nil,
            summary: glucoseSummary.isEmpty ? "No reading" : glucoseSummary,
            timestamp: h.clockLine.isEmpty ? nil : h.clockLine,
            rows: glucoseRows,
            lists: [ListSection(title: "Recent readings", items: Array(recent), empty: "No readings in the chart window")],
            note: "Recent readings are listed in mg/dL, as recorded.",
            spoken: [h.spokenLabel, h.spokenSummary].filter { !$0.isEmpty }.joined(separator: ", ")
        ))

        // 2. Time in range
        let zones = GlucoseZoneRows.rows(urgentLow: i.urgentLowLine, low: i.lowLine, high: i.highLine, urgentHigh: i.urgentHighLine)
        cards.append(Card(
            id: .timeInRange, title: CardID.timeInRange.title, symbol: CardID.timeInRange.symbol,
            value: tirM.value, unit: tirM.unit, badge: nil, tone: metricTone(tirM), levelWord: nil,
            summary: tirM.subtitle, timestamp: nil,
            rows: [
                Row(id: "target", label: "Target range",
                    value: i.showMmol && !i.rangeMmolText.isEmpty ? "\(i.rangeMmolText) mmol/L" : "\(i.lowLine)–\(i.highLine) mg/dL"),
                Row(id: "period", label: "Period", value: "Last 24 hours"),
                Row(id: "coverage", label: "Readings", value: "\(i.statsCoverageHours) h of the last 24"),
            ],
            lists: [ListSection(title: "Zones", items: zones.map {
                ListItem(id: "zone-\($0.id)", symbol: nil, title: $0.title, detail: "", time: "\($0.range) mg/dL",
                         spoken: "\($0.spoken) milligrams per deciliter")
            }, empty: "")],
            note: "Low and high come from your pump profile when it reports them.",
            spoken: "Time in range, \(tirM.spokenValue)"
        ))

        // 3. Average
        cards.append(Card(
            id: .average, title: CardID.average.title, symbol: CardID.average.symbol,
            value: avgM.value, unit: avgM.unit, badge: nil, tone: metricTone(avgM), levelWord: nil,
            summary: avgM.subtitle, timestamp: nil,
            rows: [
                Row(id: "period", label: "Period", value: "Last 24 hours"),
                Row(id: "coverage", label: "Readings", value: "\(i.statsCoverageHours) h of the last 24"),
                Row(id: "tir", label: "Time in range", value: tirM.available ? "\(tirM.value)%" : Self.noValue,
                    tone: tirM.available ? .normal : .muted),
            ],
            lists: [], note: nil,
            spoken: "24-hour average glucose, \(avgM.spokenValue)"
        ))

        if i.showsPump {
            // 4. IOB
            let basal = pumpItem("basal"), controlIq = pumpItem("controliq"), extended = pumpItem("extended")
            var iobRows: [Row] = [
                Row(id: "basis", label: "Basis",
                    value: iobM.available ? "Reported by the pump" : Self.noValue,
                    tone: iobM.available ? .normal : .muted),
                // The IOB card keeps basal in plain text, even at 0.
                Row(id: "basal", label: "Basal rate", value: basal.value,
                    tone: basal.valueIsMuted || p.isStale ? .muted : .normal),
                Row(id: "controliq", label: "Control-IQ",
                    value: [controlIq.value, controlIq.detail].compactMap { $0 }.joined(separator: " · "), tone: tone(controlIq)),
                Row(id: "extended", label: "Extended bolus", value: extended.value, tone: tone(extended)),
            ]
            if bolus.available {
                // With its day: the pump log covers a week, so a clock time alone could read as today.
                let day = pin.lastBolusDayText.isEmpty ? "" : "\(pin.lastBolusDayText) · "
                iobRows.append(Row(id: "bolus", label: "Last bolus", value: day + pin.lastBolusText, tone: tone(bolus)))
            }
            cards.append(Card(
                id: .iob, title: CardID.iob.title, symbol: CardID.iob.symbol,
                value: iobM.value, unit: iobM.unit, badge: iobM.badge, tone: iobTone, levelWord: nil,
                summary: iobM.subtitle,
                timestamp: iobM.available ? pumpAsOf : nil,
                rows: iobRows, lists: [], note: p.staleNotice,
                spoken: "Insulin on board, \(iobM.spokenValue)"
            ))

            // 5. Carbs
            let meals = i.history.days.first { $0.title == "Today" }?.rows.filter { $0.symbol == HistoryContent.symbol(for: "Food") } ?? []
            cards.append(Card(
                id: .carbs, title: CardID.carbs.title, symbol: CardID.carbs.symbol,
                value: carbsM.value, unit: carbsM.unit, badge: nil, tone: metricTone(carbsM), levelWord: nil,
                summary: carbsM.subtitle, timestamp: carbsM.available ? pumpAsOf : nil,
                rows: [],
                lists: [ListSection(title: "Meals logged today", items: meals.map {
                    ListItem(id: $0.id, symbol: $0.symbol, title: $0.title, detail: $0.detail, time: $0.time, spoken: $0.spoken)
                }, empty: p.hasData ? "No meal boluses in today's pump log" : "No pump data")],
                note: "Carbs entered with a bolus on the pump, up to its last report.",
                spoken: "Carbs today, \(carbsM.spokenValue)"
            ))

            // 6. Reservoir
            cards.append(Card(
                id: .reservoir, title: CardID.reservoir.title, symbol: CardID.reservoir.symbol,
                value: DayStatsContent.split(reservoir.value).value, unit: reservoir.available ? DayStatsContent.split(reservoir.value).unit : nil,
                badge: reservoir.estimated ? "Est." : nil, tone: tone(reservoir), levelWord: reservoir.levelWord,
                summary: reservoir.detail ?? p.freshness, timestamp: reservoir.available ? pumpAsOf : nil,
                rows: [
                    Row(id: "received", label: "Pump Data Received", value: clockOrDash(pin.checkedClockText)),
                ],
                lists: [],
                note: "Calculated from the cartridge fill and the delivery in the pump log; PumpDash cannot read the cartridge."
                    + (reservoir.estimated ? " Projected forward at the basal rate since the pump's last report." : ""),
                spoken: reservoir.spoken
            ))

            // 7. Bolus (the last one), then 8. Events (the pump's log of the last 24 hours)
            var logSections: [ListSection] = []
            if let running = i.history.running {
                logSections.append(ListSection(title: "Now", items: [ListItem(id: running.id, symbol: running.symbol, title: running.title,
                    detail: running.detail, time: running.time, spoken: running.spoken)], empty: ""))
            }
            for d in i.history.days {
                logSections.append(ListSection(title: d.title, items: d.rows.map {
                    ListItem(id: $0.id, symbol: $0.symbol, title: $0.title, detail: $0.detail, time: $0.time, spoken: $0.spoken)
                }, empty: ""))
            }
            if logSections.isEmpty {
                logSections.append(ListSection(title: "Pump log", items: [],
                                               empty: p.hasData ? "No events in the pump's log for the last 24 hours" : "No pump data"))
            }
            var bolusRows: [Row] = []
            if bolus.available {
                bolusRows.append(Row(id: "amount", label: "Delivered", value: pin.lastBolusText))
                if !pin.lastBolusType.isEmpty { bolusRows.append(Row(id: "type", label: "Type", value: pin.lastBolusType)) }
                if !pin.lastBolusDayText.isEmpty { bolusRows.append(Row(id: "day", label: "Day", value: pin.lastBolusDayText)) }
            }
            cards.append(Card(
                id: .bolus, title: CardID.bolus.title, symbol: CardID.bolus.symbol,
                value: bolusAmount.map { DayStatsContent.split($0).value } ?? Self.noValue,
                unit: bolusAmount.flatMap { DayStatsContent.split($0).unit },
                badge: nil, tone: tone(bolus), levelWord: nil,
                summary: bolus.available ? ([bolusWhen, i.lastBolusAgeText.isEmpty ? nil : i.lastBolusAgeText]
                    .compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")) : "No bolus in the pump log",
                timestamp: nil, rows: bolusRows, lists: [],
                note: i.history.staleNotice,
                spoken: bolus.spoken
            ))

            // 8. Events: boluses, corrections, meals, site changes and suspends, newest first.
            let eventRows = i.history.days.flatMap(\.rows)
            let newest = eventRows.first.map { "Newest: \($0.title) · \($0.time)" }
            cards.append(Card(
                id: .events, title: CardID.events.title, symbol: CardID.events.symbol,
                value: p.hasData || !eventRows.isEmpty ? "\(eventRows.count)" : Self.noValue,
                unit: p.hasData || !eventRows.isEmpty ? (eventRows.count == 1 ? "event" : "events") : nil,
                badge: nil, tone: eventRows.isEmpty ? .muted : .normal, levelWord: nil,
                summary: newest ?? (p.hasData ? "None in the last 24 hours" : "No pump data"),
                timestamp: nil, rows: [], lists: logSections,
                note: i.history.staleNotice ?? i.history.footer,
                spoken: "Events, \(eventRows.count) in the last 24 hours" + (eventRows.first.map { ", newest \($0.spoken)" } ?? "")
            ))

            // 8. Battery
            cards.append(Card(
                id: .battery, title: CardID.battery.title, symbol: CardID.battery.symbol,
                value: DayStatsContent.split(battery.value).value, unit: battery.available ? DayStatsContent.split(battery.value).unit : nil,
                badge: nil, tone: tone(battery), levelWord: battery.levelWord,
                summary: battery.detail ?? (battery.available ? p.freshness : "No pump data"),
                timestamp: battery.available ? pumpAsOf : nil,
                rows: [
                    Row(id: "charge", label: "Last charged", value: pin.lastChargeText, tone: pin.lastChargeText == Self.noValue ? .muted : .normal),
                    Row(id: "received", label: "Pump Data Received", value: clockOrDash(pin.checkedClockText)),
                ],
                lists: [], note: nil, spoken: battery.spoken
            ))

            // 9. Sensor
            cards.append(Card(
                id: .sensor, title: CardID.sensor.title, symbol: CardID.sensor.symbol,
                value: sensor.value, unit: nil, badge: nil, tone: tone(sensor), levelWord: nil,
                summary: sensor.available ? "Session started \(sensor.value)" : "No sensor session in the pump log",
                timestamp: nil,
                rows: [
                    Row(id: "reading", label: "Last CGM reading",
                        value: [i.readingAgeText, i.readingClockText].filter { !$0.isEmpty }.joined(separator: " · ").isEmpty
                            ? Self.noValue
                            : [i.readingAgeText, i.readingClockText].filter { !$0.isEmpty }.joined(separator: " · "),
                        tone: h.delayed || !h.hasReading ? .caution : .normal),
                ] + (i.readingAgeText.isEmpty ? [] : [
                    Row(id: "source", label: "Source", value: sourceLabel),
                ]) + [
                    Row(id: "due", label: "Sensor due", value: dueValue(sensorDue, pin.sensorDueClockText), tone: tone(sensorDue)),
                    Row(id: "life", label: "Sensor life", value: PumpStatusContent.days(pin.sensorDays)),
                ],
                lists: [],
                note: "The session start comes from the pump's log; \"---\" means it is not known or no session is running. Sensor life is set in Settings.",
                spoken: "Sensor started, \(sensor.available ? DayStatsContent.speakable(sensor.value) : "not available")"
            ))

            // 10. Site
            let siteChanges = i.history.days.flatMap { d in
                d.rows.filter { $0.symbol == HistoryContent.symbol(for: "SiteChange") }.map {
                    ListItem(id: $0.id, symbol: $0.symbol, title: $0.title, detail: d.title, time: $0.time, spoken: "\($0.spoken)")
                }
            }
            cards.append(Card(
                id: .site, title: CardID.site.title, symbol: CardID.site.symbol,
                value: site.value, unit: nil, badge: nil, tone: tone(site), levelWord: nil,
                summary: site.available ? "Changed \(site.value)" : "No site change in the pump log",
                timestamp: nil,
                rows: [
                    Row(id: "due", label: "Next change", value: dueValue(siteDue, pin.siteDueClockText), tone: tone(siteDue)),
                    Row(id: "interval", label: "Change every", value: PumpStatusContent.days(pin.siteChangeDays)),
                ],
                lists: [ListSection(title: "Site changes, last 24 hours", items: siteChanges, empty: "None in the last 24 hours")],
                note: "A change made since the pump's last report shows after its next upload. The interval is set in Settings.",
                spoken: "Infusion site changed, \(site.available ? DayStatsContent.speakable(site.value) : "not available")"
            ))
        }

        // 11. Data synchronization
        var syncRows: [Row] = []
        if i.showsPump {
            syncRows.append(Row(id: "upload", label: "Pump Data Timestamp", value: clockOrDash(pin.pumpDataTimeIsUpload ? "Unknown" : pin.pumpDataClockText),
                                tone: p.isStale ? .caution : .normal))
            syncRows.append(Row(id: "received", label: "Pump Data Received", value: clockOrDash(pin.checkedClockText)))
        }
        syncRows.append(Row(id: "cgm", label: "Last CGM reading",
                            value: clockOrDash([i.readingAgeText, i.readingClockText].filter { !$0.isEmpty }.joined(separator: " · ")),
                            tone: h.delayed || !h.hasReading ? .caution : .normal))
        if !i.showsPump { syncRows.append(Row(id: "app", label: "Dashboard", value: i.checkLine)) }
        let problems = ListSection(title: "Problems", items: i.problems.enumerated().map { n, text in
            ListItem(id: "problem-\(n)", symbol: "exclamationmark.triangle", title: text, detail: "", time: "", tone: .critical, spoken: text)
        }, empty: "None")
        // The same age, colour and word as PUMP DATA in the top bar.
        let syncAge = Self.pumpAgeTier(minutes: pumpAge == nil ? -1 : i.pumpDataAgeMinutes, timeUnknown: pin.pumpDataTimeIsUpload,
                                       uploadIntervalMinutes: pin.uploadIntervalMinutes)
        let ageLimits = Self.pumpAgeLimits(uploadIntervalMinutes: pin.uploadIntervalMinutes)
        cards.append(Card(
            id: .sync, title: CardID.sync.title, symbol: CardID.sync.symbol,
            value: i.showsPump ? (pumpAge ?? Self.noValue) : i.checkLine, unit: nil, badge: nil,
            tone: i.showsPump ? syncAge.tone : .normal,
            levelWord: i.showsPump ? syncAge.word : nil,
            summary: i.showsPump ? p.freshness : i.checkLine, timestamp: i.showsPump ? pumpAsOf : nil,
            rows: syncRows, lists: [problems],
            note: i.showsPump
                ? "Pump data turns yellow at \(ageLimits.late) minutes and red at \(ageLimits.stale), counted from the Pump Data Timestamp. The pump uploads to Tandem \(pin.uploadCadenceText), bringing its CGM readings with it."
                : nil,
            spoken: i.showsPump
                ? "Data synchronization, pump data \(pumpAge.map { DayStatsContent.speakable($0) } ?? "not available")\(syncAge.word.map { ", \($0.lowercased())" } ?? "")"
                : "Data synchronization, \(i.checkLine)"
        ))

        self.cards = cards
    }
}

extension DashboardContent.CardID {
    /// The card's heading, the same on Home and in Edit cards.
    var title: String {
        switch self {
        case .glucose: return "Glucose"
        case .timeInRange: return "Time in range"
        case .average: return "Average glucose"
        case .iob: return "Insulin on board"
        case .carbs: return "Carbs today"
        case .reservoir: return "Insulin remaining"
        case .bolus: return "Last bolus"
        case .events: return "Events"
        case .battery: return "Battery"
        case .sensor: return "Sensor"
        case .site: return "Infusion site"
        case .sync: return "Data synchronization"
        }
    }

    var symbol: String {
        switch self {
        case .glucose: return "drop.fill"
        case .timeInRange: return "target"
        case .average: return "chart.bar.xaxis"
        case .iob: return "drop.circle"
        case .carbs: return "fork.knife"
        case .reservoir: return "cross.vial"
        case .bolus: return "syringe"
        case .events: return "list.bullet.rectangle"
        case .battery: return "battery.75percent"
        case .sensor: return "sensor.tag.radiowaves.forward"
        case .site: return "bandage"
        case .sync: return "arrow.triangle.2.circlepath"
        }
    }

    /// Filled from the pump, so on Home only once a pump is connected.
    var needsPump: Bool {
        switch self {
        case .iob, .carbs, .reservoir, .bolus, .events, .battery, .sensor, .site: return true
        case .glucose, .timeInRange, .average, .sync: return false
        }
    }
}
