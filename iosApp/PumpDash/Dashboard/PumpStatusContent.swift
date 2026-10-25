import Foundation

/// What the pump summary and the Pump screen say, decided from DisplayModel
/// values.
///
/// Plain Swift with no SwiftUI or Kotlin types, so the rules can be checked
/// against real shared-module output without a device. Every value is the
/// shared module's text as it comes; every Ok/Warn/Danger tier is the shared
/// module's, and so is the freshness, judged from the Pump Data Timestamp (the
/// pump's own time for its newest data).
/// Missing arrives as "---" and stays "---"; a real zero ("0 u/h") is shown
/// as a value. Insulin remaining is a calculation, never a cartridge reading:
/// a zero is the calculation's floor and is said so, not shown as empty.
/// Nothing is computed.
struct PumpStatusContent: Equatable {

    struct Input: Equatable {
        var batteryText: String
        var batteryLevel: String
        var lastChargeText: String
        var insulinText: String
        var insulinLevel: String
        var insulinIsEstimated: Bool
        var iobText: String
        /// The shared module's AgeTier for IOB, by the age of the pump report it came from.
        var iobAgeTier: String
        /// "4m ago" since that report, or "" without a report time.
        var iobAgeText: String
        var basalText: String
        var controlIqText: String
        var userModeText: String
        var lastBolusText: String
        var lastBolusType: String
        var extendedBolusText: String
        var siteAgeText: String
        var cgmSessionAgeText: String
        var lastUploadText: String
        var lastUploadLevel: String
        var pumpDataText: String
        var pumpDataLevel: String
        /// The shared module's pump freshness: "Fresh", "Delayed" or "Unavailable".
        var pumpFreshness: String
        /// The Pump Data Timestamp, the pump's own time for its newest data: "9:30 PM", "10/4 9:30 PM", or "".
        var pumpDataClockText: String
        /// The log has no report time; the age shown is the upload's.
        var pumpDataTimeIsUpload: Bool
        /// "9:32 PM", "10/4 9:32 PM", or "".
        var lastUploadClockText: String
        /// "2m ago" since Tandem last answered, or "".
        var pumpCheckedText: String
        var insulinAtFloor: Bool
        var insulinRoundsToZero: Bool
        /// "Today", "Yesterday", "8/16", or "": the day of the last bolus's clock time.
        var lastBolusDayText: String
        /// "around every 5 minutes" (Sugarmate), the upload interval the shared module expects.
        var uploadCadenceText: String = "around every 5 minutes"
        /// The expected upload interval in minutes; 0 while the rhythm is still being learned.
        var uploadIntervalMinutes: Int = 5
        /// "1d 6h left", "due now", "3h overdue", or "---": the next site change, by the interval set in Settings.
        var siteDueText: String = "---"
        /// "Ok" until the site change is due, "Warn" from then on.
        var siteDueLevel: String = "Ok"
        /// "9:30 PM" or "10/17 9:30 PM" for [siteDueText], or "".
        var siteDueClockText: String = ""
        /// "7d left", "due now", "2h overdue", or "---": the sensor's end, by the sensor life set in Settings.
        var sensorDueText: String = "---"
        var sensorDueLevel: String = "Ok"
        var sensorDueClockText: String = ""
        /// The intervals those count to, in days.
        var siteChangeDays: Int = 3
        var sensorDays: Int = 10
        /// When the pump reported its IOB: "9:30 PM", "10/4 9:30 PM", or "".
        var iobClockText: String = ""
        /// The Pump Data Received time, when PumpDash last got the data from Tandem: "9:31 PM", or "".
        var checkedClockText: String = ""
        /// The shared module's AgeTier for the pump data age: the Pump screen shows its freshness only when Old (red).
        var pumpDataAgeTier: String = AgeTier.old.rawValue
        /// The pump's current basal rate is 0 u/h (suspended, or Control-IQ stopped basal).
        var basalIsZero: Bool = false
    }

    /// The shared module's StatusLevel names.
    enum Level: String, Equatable {
        case ok = "Ok", warn = "Warn", danger = "Danger"
        init(shared name: String) { self = Level(rawValue: name) ?? .ok }
    }

    struct Item: Equatable, Identifiable {
        let id: String
        let symbol: String
        let label: String
        /// The shared module's text, or "---".
        let value: String
        let available: Bool
        /// Drawn in secondary text: missing, or a value whose meaning is limited (a calculation at its floor).
        let valueIsMuted: Bool
        /// Secondary fact about the value ("Charged 3h ago", "Sleep"), or why it is not available.
        let detail: String?
        let level: Level
        /// The tier in words, so colour is never the only signal.
        let levelWord: String?
        /// Projected forward from the pump's last report rather than reported.
        let estimated: Bool
        let spoken: String
        /// How old the value's report is, as a colour that replaces the tier and
        /// the last-known grey; nil for values judged otherwise. IOB only.
        var ageTier: AgeTier? = nil
        /// Keeps its tier colour when the pump data is old, instead of the last-known grey. Basal at 0 only.
        var keepsLevelWhenStale: Bool = false
    }

    struct ItemGroup: Equatable, Identifiable {
        let id: String
        let title: String
        let items: [Item]
        let footer: String
    }

    static let noValue = "---"

    /// "1 day", "3 days".
    static func days(_ n: Int) -> String { n == 1 ? "1 day" : "\(n) days" }

    /// "Pump data 26m ago", "Delayed · pump data 2h ago", "Report time unknown · uploaded 5m ago", or "No pump data yet".
    let freshness: String
    let freshnessState: SourceFreshness
    let freshnessLevel: Level
    let hasData: Bool
    /// The pump values are last known, not current.
    let isStale: Bool
    let staleNotice: String?
    /// "Pump Data Timestamp: 9:30 PM" (the pump's own time for its newest data) and
    /// "Pump Data Received: 9:31 PM" (the app's check). One fact per line.
    let timeLines: [String]
    /// The Pump screen shows `freshness` above `timeLines` only when there is no
    /// pump data or it is red (the same rule as the line at the top of Home), or
    /// when there is no time to show.
    let showsFreshness: Bool
    /// The freshness line (when shown) and the time lines, for VoiceOver.
    let spokenFreshness: String
    /// Home's pump row under the glucose: insulin on board and when the pump last reported.
    struct Strip: Equatable {
        /// The same item the Pump screen shows (its age colour and word).
        let iob: Item
        /// "26m ago", or "---" with no pump data.
        let updatedValue: String
        /// "9:30 PM", "8/16 9:30 PM", "Report time unknown", "No pump data yet", or nil.
        let updatedDetail: String?
        /// nil while fresh; "Delayed" or "Very delayed" once the pump data is not current.
        let updatedWord: String?
        /// The very-delayed tier (the shared module's Danger).
        let updatedCritical: Bool
        let updatedSpoken: String
    }

    /// Home pump card: reservoir, battery, site changed.
    let summary: [Item]
    /// Home pump card, under the summary: "Control-IQ On · Sleep", or nil without it.
    let controlNote: String?
    /// Home's pump row in the glucose card.
    let strip: Strip
    /// Shown on Home only while an extended bolus is running.
    let summaryNote: String?
    /// Pump screen: Device, Insulin delivery, Consumables.
    let groups: [ItemGroup]
    /// Items the Pump screen does not list but cards and the board still use:
    /// the pump's upload and the app's check, which its top lines already say.
    let otherItems: [Item]
    let spokenSummary: String

    init(_ i: Input) {
        hasData = i.pumpDataText != Self.noValue
        freshnessState = hasData ? SourceFreshness(shared: i.pumpFreshness) : .unavailable
        isStale = freshnessState == .delayed
        freshnessLevel = Level(shared: i.pumpDataLevel)
        if !hasData {
            freshness = "No pump data yet"
        } else if i.pumpDataTimeIsUpload {
            freshness = "Report time unknown · uploaded \(i.pumpDataText)"
        } else if isStale {
            freshness = "Delayed · pump data \(i.pumpDataText)"
        } else {
            freshness = "Pump data \(i.pumpDataText)"
        }
        if hasData && i.pumpDataTimeIsUpload {
            staleNotice = "The pump log has no report time, so these values carry the last upload time and may be older."
        } else if isStale {
            staleNotice = "These are the last values the pump uploaded, not current readings."
        } else {
            staleNotice = nil
        }

        func item(
            _ id: String, _ symbol: String, _ label: String, _ value: String,
            detail: String? = nil, level: String = "Ok", words: (warn: String, danger: String)? = nil,
            estimated: Bool = false, spokenLabel: String? = nil,
            withheld: Bool = false, unavailableReason: String? = nil,
            noTier: Bool = false, muted: Bool = false, ageTier: AgeTier? = nil,
            keepsLevelWhenStale: Bool = false
        ) -> Item {
            let available = value != Self.noValue && !withheld
            let shownValue = available ? value : Self.noValue
            // No tier, no estimate mark and no detail on a missing value; only why it is missing.
            let tier = available && !noTier ? Level(shared: level) : .ok
            let word: String?
            switch tier {
            case .ok: word = nil
            case .warn: word = words?.warn
            case .danger: word = words?.danger
            }
            let shownDetail = available ? detail : unavailableReason
            var spoken = "\(spokenLabel ?? label), \(available ? DayStatsContent.speakable(shownValue) : "not available")"
            if available && estimated { spoken += ", estimated" }
            if let word { spoken += ", \(word.lowercased())" }
            if let shownDetail { spoken += ", \(DayStatsContent.speakable(shownDetail))" }
            return Item(id: id, symbol: symbol, label: label, value: shownValue, available: available,
                        valueIsMuted: !available || muted, detail: shownDetail, level: tier, levelWord: word,
                        estimated: available && estimated, spoken: spoken, ageTier: available ? ageTier : nil,
                        keepsLevelWhenStale: available && keepsLevelWhenStale)
        }

        let low = (warn: "Low", danger: "Very low")
        let battery = item("battery", "battery.75percent", "Battery", i.batteryText,
                           detail: i.lastChargeText == Self.noValue ? nil : "Charged \(i.lastChargeText)",
                           level: i.batteryLevel, words: low)
        // A calculation at its floor says the logged delivery reached the fill,
        // not that the cartridge is empty: no tier, muted, and said in words.
        let reservoirDetail: String?
        if i.insulinAtFloor {
            reservoirDetail = "Calculated, not measured"
        } else if i.insulinRoundsToZero {
            reservoirDetail = "Under 0.5 u, calculated"
        } else {
            reservoirDetail = nil
        }
        let reservoir = item("reservoir", "cross.vial", "Reservoir", i.insulinText,
                             detail: reservoirDetail, level: i.insulinLevel, words: low,
                             estimated: i.insulinIsEstimated, spokenLabel: "Reservoir, insulin remaining",
                             noTier: i.insulinAtFloor, muted: i.insulinAtFloor)
        let controlIq = item("controliq", "point.3.filled.connected.trianglepath.dotted", "Control-IQ", i.controlIqText,
                             detail: i.userModeText == Self.noValue ? nil : i.userModeText)
        let upload = item("upload", "icloud.and.arrow.up", "Pump Data Timestamp", i.lastUploadText,
                          detail: i.lastUploadClockText.isEmpty ? nil : "At \(i.lastUploadClockText)",
                          level: i.lastUploadLevel, words: (warn: "Delayed", danger: "Very delayed"))
        let checked = item("checked", "arrow.clockwise", "Pump Data Received",
                           i.pumpCheckedText.isEmpty ? Self.noValue : i.pumpCheckedText,
                           unavailableReason: "Not checked yet")
        // The pump's own IOB at any age, never estimated or hidden. Its colour
        // and its word say how old the report is: green to 10 minutes, yellow
        // to 15, red after (or with no report time). No clock time of its own:
        // the Pump screen names only the Pump Data Timestamp and Received times.
        let iobTier = AgeTier(shared: i.iobAgeTier)
        let iobTimeKnown = !i.iobAgeText.isEmpty
        let iobLevel: String
        switch iobTier {
        case .fresh: iobLevel = "Ok"
        case .aging: iobLevel = "Warn"
        case .old: iobLevel = "Danger"
        }
        let iob = item("iob", "drop.circle", "Insulin on board", i.iobText,
                       level: iobLevel,
                       words: (warn: "Over 10 min old", danger: iobTimeKnown ? "Over 15 min old" : "Time unknown"),
                       ageTier: iobTier)
        // No basal going in is red, however old the report.
        let basal = item("basal", "chart.line.flattrend.xyaxis", "Basal rate", i.basalText,
                         level: i.basalIsZero ? "Danger" : "Ok", words: (warn: "No basal", danger: "No basal"),
                         keepsLevelWhenStale: i.basalIsZero)
        // The pump log covers a week: the clock time alone could read as today.
        let bolusDetail = [i.lastBolusDayText, i.lastBolusType].filter { !$0.isEmpty }.joined(separator: " · ")
        let lastBolus = item("bolus", "syringe", "Last bolus", i.lastBolusText,
                             detail: bolusDetail.isEmpty ? nil : bolusDetail)
        // "" from the shared module means no running extended bolus in the pump
        // data; with no pump data at all it is unknown, not "none".
        let extendedValue = !i.extendedBolusText.isEmpty ? i.extendedBolusText : (hasData ? "None reported" : Self.noValue)
        let extended = item("extended", "timer", "Extended bolus", extendedValue)
        let site = item("site", "bandage", "Site changed", i.siteAgeText, spokenLabel: "Infusion site changed")
        let sensor = item("sensor", "sensor.tag.radiowaves.forward", "Sensor started", i.cgmSessionAgeText)
        // The countdowns: "due now" and "overdue" say the tier in words, so no extra word is added.
        let siteDue = item("siteDue", "calendar.badge.clock", "Next site change", i.siteDueText,
                           detail: i.siteDueClockText.isEmpty ? nil : "Due \(i.siteDueClockText)",
                           level: i.siteDueLevel, spokenLabel: "Next infusion site change")
        let sensorDue = item("sensorDue", "calendar.badge.clock", "Sensor due", i.sensorDueText,
                             detail: i.sensorDueClockText.isEmpty ? nil : "Due \(i.sensorDueClockText)",
                             level: i.sensorDueLevel, spokenLabel: "Sensor change due")

        // The consumables to watch, on Home; everything else is on the Pump screen.
        summary = [reservoir, battery, site]
        controlNote = controlIq.available
            ? ["Control-IQ \(controlIq.value)", controlIq.detail].compactMap { $0 }.joined(separator: " · ")
            : nil

        // The pump's report age, said in words once it is not current.
        let updatedWord: String?
        if !hasData || !isStale {
            updatedWord = nil
        } else if freshnessLevel == .danger {
            updatedWord = "Very delayed"
        } else {
            updatedWord = "Delayed"
        }
        let updatedDetail: String?
        if !hasData {
            updatedDetail = "No pump data yet"
        } else if i.pumpDataTimeIsUpload {
            updatedDetail = "Report time unknown"
        } else {
            updatedDetail = i.pumpDataClockText.isEmpty ? nil : i.pumpDataClockText
        }
        var updatedSpoken = "Pump updated, \(hasData ? DayStatsContent.speakable(i.pumpDataText) : "not available")"
        if let updatedWord { updatedSpoken += ", \(updatedWord.lowercased())" }
        if let updatedDetail {
            updatedSpoken += hasData && !i.pumpDataTimeIsUpload ? ", at \(updatedDetail)" : ", \(updatedDetail.lowercased())"
        }
        strip = Strip(iob: iob, updatedValue: hasData ? i.pumpDataText : Self.noValue,
                      updatedDetail: updatedDetail, updatedWord: updatedWord,
                      updatedCritical: hasData && isStale && freshnessLevel == .danger,
                      updatedSpoken: updatedSpoken)
        if i.extendedBolusText.isEmpty {
            summaryNote = nil
        } else {
            summaryNote = isStale ? "\(i.extendedBolusText), as of the last pump data" : i.extendedBolusText
        }

        // Two moments, each named once: the pump's own time for its newest data, and
        // when PumpDash got it from Tandem. A log with no event has no pump time.
        var lines: [String] = []
        if hasData {
            if i.pumpDataTimeIsUpload {
                lines.append("Pump Data Timestamp: unknown")
            } else if !i.pumpDataClockText.isEmpty {
                lines.append("Pump Data Timestamp: \(i.pumpDataClockText)")
            }
        }
        if !i.checkedClockText.isEmpty { lines.append("Pump Data Received: \(i.checkedClockText)") }
        timeLines = lines
        showsFreshness = !hasData || lines.isEmpty || AgeTier(shared: i.pumpDataAgeTier) == .old
        spokenFreshness = ((showsFreshness ? [freshness] : []) + lines)
            .map { DayStatsContent.speakable($0) }.joined(separator: ", ")

        let asOf: String
        if !hasData {
            asOf = "No pump data yet."
        } else if i.pumpDataTimeIsUpload {
            asOf = "Report time unknown; last upload \(i.pumpDataText)."
        } else if isStale {
            asOf = "Delayed: last pump data \(i.pumpDataText)."
        } else {
            asOf = "As of pump data \(i.pumpDataText)."
        }
        groups = [
            ItemGroup(id: "device", title: "Device", items: [battery, reservoir],
                  footer: "\(asOf) The pump uploads \(i.uploadCadenceText). The reservoir is calculated from the cartridge fill and the delivery in the pump log; PumpDash cannot read the cartridge."),
            ItemGroup(id: "delivery", title: "Insulin delivery", items: [iob, basal, controlIq, lastBolus, extended],
                  footer: asOf),
            ItemGroup(id: "consumables", title: "Consumables", items: [site, siteDue, sensor, sensorDue],
                  footer: (hasData ? "\(asOf) A change made since then shows after the next upload." : asOf)
                    + " Due times count \(Self.days(i.siteChangeDays)) from a site change and \(Self.days(i.sensorDays)) from a sensor start, as set in Settings."),
        ]
        otherItems = [upload, checked]

        // Everything Home shows, in the order it shows it.
        let note = summaryNote.map { "extended bolus running, \(DayStatsContent.speakable($0))" }
        spokenSummary = (["Pump", DayStatsContent.speakable(freshness)] + summary.map(\.spoken)
            + [controlNote, note, staleNotice].compactMap { $0 }).joined(separator: ", ")
    }
}
